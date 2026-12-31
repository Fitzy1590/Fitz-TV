package com.fitztv.data

import com.fitztv.platform.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
data class StreamInfo(
    val height: Int = 0,
    val fps: Float = 0f,
    val checkedAt: Long = 0,
    val bitrateKbps: Int = 0,
    val codec: String = "",
    /** Playback history on this device: times watched and stalls (rebuffers / freezes). */
    val plays: Int = 0,
    val stalls: Int = 0,
    /** Channel name the record belongs to: event slots are renamed and then show something else. */
    val name: String = "",
    /** Last time a check or the player got real video from it. */
    val okAt: Long = 0,
    /** Checks in a row that got no video, and when the last one was. */
    val fails: Int = 0,
    val failedAt: Long = 0,
    /** The player saw no picture or a black one. A check can't see that, so only playing clears it. */
    val blackAt: Long = 0,
    /** Sends video too slowly to play, or so little data that the picture is a still / black card. */
    val poor: Boolean = false,
    /** Languages its audio tracks are tagged with ("eng,spa"). */
    val audio: String = "",
)

/** Result of checking one stream. BUSY = the provider refused (too many open), says nothing about it. */
enum class StreamHealth { OK, POOR, DEAD, BUSY, UNKNOWN }

/**
 * Works out each stream's real resolution and frame rate so the best one is tried first:
 *  - HLS master playlists are read directly (RESOLUTION / FRAME-RATE tags, a few KB),
 *  - anything that has played before is remembered from the decoder's actual output,
 *  - otherwise the channel name's quality tags (4K / FHD / 50fps …) are used.
 * Results stay on the device.
 */
class StreamProbe(platform: Platform) {
    private val file = File(platform.filesDir, "cache/streams.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val known = ConcurrentHashMap<String, StreamInfo>()
    /** channel id -> time it last failed to play. */
    private val failures = ConcurrentHashMap<String, Long>()
    private val probeClient = Http.client.newBuilder()
        .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).build()

    init {
        runCatching { known.putAll(json.decodeFromString<Map<String, StreamInfo>>(file.readText())) }
    }

    private fun info(c: Channel): StreamInfo? = known[c.id]?.takeIf { it.name.isEmpty() || it.name == c.name }

    private inline fun update(c: Channel, f: (StreamInfo) -> StreamInfo) {
        known[c.id] = f(info(c) ?: StreamInfo()).copy(name = c.name)
    }

    fun save() {
        runCatching { file.writeAtomic(json.encodeToString(known.toMap())) }
    }

    fun record(channel: Channel, height: Int, fps: Float) {
        if (height <= 0) return
        val now = System.currentTimeMillis()
        update(channel) { old ->
            // Keep the stream's ceiling: adaptive HLS starts low and steps down when the network dips,
            // so a recent higher reading is the truer one.
            val h = if (now - old.checkedAt < 12 * 3_600_000L) maxOf(old.height, height) else height
            old.copy(height = h, fps = if (fps > 0) maxOf(fps, if (h == old.height) old.fps else 0f) else old.fps, checkedAt = now, okAt = now, fails = 0)
        }
        failures.remove(channel.id)
    }

    /** It has been playing with a picture: whatever was wrong before is over. */
    fun markPlayed(channel: Channel) {
        update(channel) { it.copy(okAt = System.currentTimeMillis(), fails = 0, blackAt = 0, poor = false) }
        failures.remove(channel.id)
    }

    /** Bitrate reported by the player (e.g. the HLS rendition actually playing). */
    fun recordBitrate(channel: Channel, kbps: Int) {
        if (kbps <= 0) return
        update(channel) { it.copy(bitrateKbps = kbps) }
    }

    fun recordPlay(channel: Channel) = update(channel) { it.copy(plays = it.plays + 1) }
    fun recordStall(channel: Channel) = update(channel) { it.copy(stalls = it.stalls + 1) }

    /** 0 = reliable, 1 = some stalls, 2 = stalls a lot (per time watched on this device). */
    fun stallClass(c: Channel): Int {
        val k = info(c) ?: return 0
        if (k.plays < 2) return 0
        val rate = k.stalls.toFloat() / k.plays
        return when { rate >= 3f -> 2; rate >= 1f -> 1; else -> 0 }
    }

    /** Bitrate weighted by codec efficiency (HEVC ≈ 1.6× H.264, MPEG-2 ≈ 0.5×). */
    fun effectiveKbps(c: Channel): Int {
        val k = info(c) ?: return 0
        val factor = when (k.codec) { "hevc" -> 1.6; "mpeg2" -> 0.5; else -> 1.0 }
        return (k.bitrateKbps * factor).toInt()
    }

    /** It gave up during playback (stalls, errors): skip it for the next 10 minutes. */
    fun markFailed(channel: Channel) { failures[channel.id] = System.currentTimeMillis() }

    /** It showed a black picture: remembered for a day, across restarts. */
    fun markBlack(channel: Channel) {
        markFailed(channel)
        update(channel) { it.copy(blackAt = System.currentTimeMillis(), okAt = 0) }
        save()
    }

    /** No video from it: skipped for 2 hours (12 if it happens again) unless a check sees video. */
    fun markDead(channel: Channel) {
        update(channel) { it.copy(okAt = 0, fails = it.fails + 1, failedAt = System.currentTimeMillis()) }
        save()
    }

    /** Known not to work: left out of a game's streams while there are others. */
    fun isBad(c: Channel): Boolean {
        val k = info(c) ?: return false
        val now = System.currentTimeMillis()
        // One failed check may be a passing problem; two in a row mean the slot is empty.
        val deadFor = (if (k.fails > 1) 12 else 2) * 3_600_000L
        return now - k.blackAt < 24 * 3_600_000L || (k.fails > 0 && deadFor > now - k.failedAt)
    }

    /** Its audio tracks are tagged, and only with languages other than English. */
    fun foreignAudio(c: Channel): Boolean {
        val tags = info(c)?.audio.orEmpty().split(',').filter { it.isNotBlank() }
        return tags.isNotEmpty() && tags.all { t -> t.length == 3 && t.all { it in 'a'..'z' } && t !in setOf("eng", "und", "mul", "mis", "zxx", "qaa", "nar", "unk") }
    }

    /** Video was seen from it in the last 20 minutes. */
    fun verifiedRecently(c: Channel) = info(c)?.let { System.currentTimeMillis() - it.okAt < 20 * 60_000 } ?: false

    /** Failed in the last 10 minutes, or known bad. */
    fun recentlyFailed(channel: Channel) =
        failures[channel.id]?.let { System.currentTimeMillis() - it < 10 * 60_000 } ?: false || isBad(channel)

    /** Measured height, else the name's quality tag, else 0 (unknown — no tag, never played). */
    fun height(c: Channel): Int = info(c)?.height?.takeIf { it > 0 }
        ?: (com.fitztv.sports.Text.qualityTag(c.name) ?: com.fitztv.sports.Text.qualityTag(c.group))?.let { when (it) { 4 -> 2160; 3 -> 1080; 2 -> 720; else -> 480 } }
        ?: 0

    /** 3 = 4K, 2 = 1080p, 1 = 720p, 0 = SD. Measured height when we have it, else the name's tag. */
    fun resClass(c: Channel): Int = height(c).let { h -> when { h == 0 -> -1; h >= 2000 -> 3; h >= 1000 -> 2; h >= 700 -> 1; else -> 0 } }

    /**
     * Sort key for resolution: 4K 6, 1080p 4, 720p and unknown 2, SD 0. Tagged / measured
     * HD always beats an untagged stream; within a tier, known quality sorts first.
     */
    fun rank(c: Channel): Int = if (info(c)?.poor == true) 0 else when (resClass(c)) { 3 -> 6; 2 -> 4; 1 -> 2; 0 -> 0; else -> 2 }

    /** Unknown frame rate counts as 30 so a confirmed 50/60 fps stream beats it. */
    fun fps(c: Channel): Float = info(c)?.fps?.takeIf { it > 0 } ?: fpsHint(c.name) ?: fpsHint(c.group) ?: 30f

    private val metaGood = Regex("""\b(hevc|h\.?265|raw|50\s?fps|60\s?fps|source|uncompressed)\b""", RegexOption.IGNORE_CASE)
    private val metaBad = Regex("""\b(backup|back-up|alt|low|lq|mobile|3g|sd|multi\s?audio|slow)\b""", RegexOption.IGNORE_CASE)

    /** Metadata from the channel name and category: +1 per good marker (HEVC, RAW, 50/60fps), -1 per bad one (backup, low, mobile). */
    fun metaScore(c: Channel): Int {
        val t = c.name + " " + c.group
        val codecBonus = if (info(c)?.codec == "hevc") 1 else 0
        return metaGood.findAll(t).map { it.value.lowercase() }.distinct().count() + codecBonus - metaBad.findAll(t).map { it.value.lowercase() }.distinct().count()
    }

    private val fpsRegex = Regex("""(\d{2,3})\s?fps|\b(50|60)p\b""", RegexOption.IGNORE_CASE)
    private fun fpsHint(name: String): Float? =
        fpsRegex.find(name)?.let { m -> (m.groupValues[1].ifBlank { m.groupValues[2] }).toFloatOrNull() }

    /** Reads HLS master playlists for streams we know nothing about (in parallel, ~2.5s max). */
    /** Quick check at selection time: HLS master playlists only (a few KB, no video). */
    suspend fun probe(channels: List<Channel>, userAgent: String) = withContext(Dispatchers.IO) {
        val todo = channels.filter { needsProbe(it) && it.streamUrl.substringBefore('?').endsWith(".m3u8", true) && !it.streamUrl.contains("/live/") }.take(6)
        if (todo.isEmpty()) return@withContext
        withTimeoutOrNull(2_000) { coroutineScope { todo.map { c -> async { masterOnly(c, userAgent) } }.awaitAll() } }
    }

    private fun masterOnly(c: Channel, ua: String) {
        runCatching {
            probeClient.newCall(Request.Builder().url(c.streamUrl).header("User-Agent", ua).build()).execute().use { resp ->
                if (!resp.isSuccessful) return
                val text = resp.body?.string()?.take(65_536) ?: return
                var bestH = 0; var bestFps = 0f
                text.lineSequence().filter { it.startsWith("#EXT-X-STREAM-INF") }.forEach { line ->
                    val h = Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val f = Regex("""FRAME-RATE=([\d.]+)""").find(line)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
                    if (h > bestH || (h == bestH && f > bestFps)) { bestH = h; bestFps = f }
                }
                if (bestH > 0) store(c, bestH, bestFps)
            }
        }
    }

    /** True if this stream's resolution was actually measured (not guessed from its name). */
    fun isMeasured(c: Channel) = (info(c)?.height ?: 0) > 0

    /** "1080p • 50fps", or "~720p" when only estimated from the channel name. */
    fun label(c: Channel): String {
        val h = height(c)
        val f = fps(c)
        val res = com.fitztv.ui.components.Fmt.resolution(h)
        val k = info(c)
        val mbps = k?.bitrateKbps?.takeIf { it > 0 }?.let { " • %.1f Mbps".format(it / 1000f) } ?: ""
        val codec = if (k?.codec == "hevc") " • HEVC" else ""
        return if (isMeasured(c)) res + (if (k!!.fps > 0) " • ${f.roundToIntSafe()}fps" else "") + mbps + codec
        else if (h == 0) "Not checked" else "~$res"
    }

    private fun Float.roundToIntSafe() = kotlin.math.round(this).toInt()

    fun needsProbe(c: Channel): Boolean {
        // A stream that gave no answer is left alone for 30 minutes (not re-measured every minute).
        if (misses[c.id]?.let { System.currentTimeMillis() - it < 30 * 60_000 } == true) return false
        val k = info(c) ?: return true
        // Providers re-use and break slots through the day: a result is only good for a few hours.
        return k.checkedAt < System.currentTimeMillis() - TimeUnit.HOURS.toMillis(6)
    }

    /**
     * Measures one stream: HLS master playlists give RESOLUTION / FRAME-RATE directly;
     * otherwise (MPEG-TS, or an HLS media playlist) the first part of the video is read and
     * its real resolution / frame rate decoded. Uses one provider connection for ~2 s.
     */
    /** Quick liveness test: does [c] send data within 3 s? */
    private fun alive(c: Channel, ua: String, calls: MutableList<okhttp3.Call>): Boolean = runCatching {
        val call = probeClient.newBuilder().callTimeout(3, java.util.concurrent.TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(c.streamUrl).header("User-Agent", ua).build())
        synchronized(calls) { calls += call }
        call.execute().use { r -> r.isSuccessful && !isPage(r.header("Content-Type")) && (r.body?.source()?.let { it.request(1_024) } == true) }
    }.getOrDefault(false)

    /**
     * Of the first few replacement streams, the highest-ranked one that actually sends data (checked at
     * the same time, for at most 3 s). Null if none answers: the caller then takes the next in order.
     */
    suspend fun firstAlive(candidates: List<Channel>, ua: String): Channel? = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) return@withContext null
        val calls = mutableListOf<okhttp3.Call>()
        val jobs = candidates.map { c -> async { alive(c, ua, calls) } }
        // In ranking order: a faster, lower-quality stream never jumps ahead of a better one that answers.
        val w = withTimeoutOrNull(3_500) { candidates.indices.firstOrNull { jobs[it].await() }?.let(candidates::get) }
        synchronized(calls) { calls.forEach { runCatching { it.cancel() } } }
        jobs.forEach { it.cancel() }
        w
    }

    /** The measuring request in progress (cancelled the moment a player starts). */
    @Volatile private var inFlight: okhttp3.Call? = null

    /** Free the provider connection immediately (a stream is about to play). */
    fun cancelInFlight() { inFlight?.let { cancels.incrementAndGet() }; inFlight?.cancel(); inFlight = null }

    /** channel id -> time a measurement got no answer (not counting ones we cancelled). */
    private val misses = ConcurrentHashMap<String, Long>()
    private val cancels = java.util.concurrent.atomic.AtomicInteger()

    /** Channel ids being measured right now (stream lists show "Checking…"). */
    val checking = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    fun probeOne(c: Channel, ua: String): StreamHealth {
        checking.update { it + c.id }
        val gen = cancels.get()
        val health = try { check(c, ua) } finally { checking.update { it - c.id } }
        // A check we cancelled (a player started) says nothing about the stream.
        if (cancels.get() != gen) return StreamHealth.UNKNOWN
        val now = System.currentTimeMillis()
        when (health) {
            StreamHealth.OK, StreamHealth.POOR -> { update(c) { it.copy(checkedAt = now, okAt = now, fails = 0, poor = health == StreamHealth.POOR) }; misses.remove(c.id) }
            StreamHealth.DEAD -> { update(c) { it.copy(checkedAt = now, okAt = 0, fails = it.fails + 1, failedAt = now) }; misses[c.id] = now }
            StreamHealth.BUSY, StreamHealth.UNKNOWN -> misses[c.id] = now
        }
        return health
    }

    /**
     * "Re-check streams": measure [channels] again now, one at a time, on one provider connection.
     * The background scout pauses meanwhile; stops as soon as a player starts.
     */
    suspend fun recheck(channels: List<Channel>, ua: String) = withContext(Dispatchers.IO) {
        QualityScout.activePlayers.incrementAndGet()
        try {
            for (c in channels) {
                if (QualityScout.activePlayers.get() > 1) break
                misses.remove(c.id)
                probeOne(c, ua)
                cancelInFlight()
            }
        } finally { QualityScout.activePlayers.decrementAndGet(); save() }
    }

    private fun isPage(type: String?) = type.orEmpty().let { it.startsWith("text/html") || it.startsWith("application/json") }

    private fun fetch(url: String, ua: String) =
        sniffClient.newCall(Request.Builder().url(url).header("User-Agent", ua).build()).also { inFlight = it }.execute()

    /** Statuses a provider answers with when the account has too many streams open. */
    private fun failed(code: Int) = if (code in setOf(403, 429, 458, 509, 511) || code >= 500) StreamHealth.BUSY else StreamHealth.DEAD

    /** Follows the stream (HLS playlists down to a video segment) until real video is seen or not. */
    private fun check(c: Channel, ua: String): StreamHealth = try {
        var url = c.streamUrl
        var listed: StreamInfo? = null
        var result: StreamHealth? = null
        var hops = 0
        while (result == null && hops++ < 3) fetch(url, ua).use { resp ->
            val type = resp.header("Content-Type").orEmpty()
            val body = resp.body
            if (!resp.isSuccessful) result = failed(resp.code)
            else if (body == null || isPage(type)) result = StreamHealth.DEAD
            else if (body.source().let { it.request(7) && it.peek().readUtf8(7) == "#EXTM3U" }) {
                val text = body.source().let { src -> src.request(65_536); src.buffer.readUtf8(minOf(src.buffer.size, 65_536)) }
                val variant = bestVariant(text)
                val next = variant?.second ?: text.lines().lastOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (variant != null) listed = variant.first
                if (next == null) result = StreamHealth.DEAD
                else url = java.net.URI(resp.request.url.toString()).resolve(next.trim()).toString()
            } else result = sniffed(c, body.byteStream(), listed)
        }
        result ?: StreamHealth.UNKNOWN
    } catch (e: java.net.UnknownHostException) {
        StreamHealth.UNKNOWN   // our network, not the stream
    } catch (e: java.net.ConnectException) {
        StreamHealth.UNKNOWN
    } catch (e: java.io.IOException) {
        StreamHealth.DEAD      // opened, then sent nothing
    } catch (e: RuntimeException) {
        StreamHealth.UNKNOWN
    } finally { inFlight = null }

    /** The sharpest rendition of an HLS master playlist: what it says about itself, and its address. */
    private fun bestVariant(text: String): Pair<StreamInfo, String>? {
        val lines = text.lines()
        return lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF") }.mapNotNull { i ->
            val url = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return@mapNotNull null
            fun num(r: String) = Regex(r).find(lines[i])?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
            StreamInfo(
                height = num("""RESOLUTION=\d+x(\d+)""").toInt(), fps = num("""FRAME-RATE=([\d.]+)"""),
                bitrateKbps = (num("""[^-]BANDWIDTH=(\d+)""") / 1000).toInt(),
                codec = if (lines[i].contains("hvc1") || lines[i].contains("hev1")) "hevc" else "h264",
            ) to url
        }.maxWithOrNull(compareBy<Pair<StreamInfo, String>> { it.first.height }.thenBy { it.first.fps }.thenBy { it.first.bitrateKbps })
    }

    private fun sniffed(c: Channel, input: java.io.InputStream, listed: StreamInfo?): StreamHealth {
        val source = java.io.PushbackInputStream(input, 1)
        val first = source.read()
        if (first < 0) return StreamHealth.DEAD
        source.unread(first)
        val started = System.currentTimeMillis()
        val r = TsSniffer.sniff(source)
        val seconds = (System.currentTimeMillis() - started) / 1000f
        // Not MPEG-TS (fMP4 and the like): data is arriving, so go by what the playlist says.
        if (r == null) {
            listed?.let { store(c, it.height, it.fps, it.bitrateKbps, it.codec) }
            // A transport stream with no video in it (audio only) is no good for a game.
            return if (first == 0x47 && listed == null) StreamHealth.DEAD else StreamHealth.UNKNOWN
        }
        val height = if (r.height > 0) r.height else listed?.height ?: 0
        store(c, height, if (r.fps > 0) r.fps else listed?.fps ?: 0f, r.bitrateKbps, r.codec)
        update(c) { it.copy(audio = r.audio.joinToString(",")) }
        // Less video than the time it took to arrive: it can't keep up.
        val slow = seconds > 2.5f && r.mediaSeconds > 0f && r.mediaSeconds < seconds * 0.7f
        // An HD picture under 300 kbit/s is a frozen or black card, not a game.
        val empty = height >= 700 && r.bitrateKbps in 1..299
        return if (slow || empty) StreamHealth.POOR else StreamHealth.OK
    }

    private fun store(c: Channel, h: Int, fps: Float, kbps: Int = 0, codec: String = "") {
        update(c) { old ->
            old.copy(
                height = if (h > 0) h else old.height, fps = if (fps > 0) fps else old.fps, checkedAt = System.currentTimeMillis(),
                bitrateKbps = if (kbps > 0) kbps else old.bitrateKbps, codec = codec.ifBlank { old.codec },
            )
        }
    }

    private val sniffClient = Http.client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).callTimeout(7, TimeUnit.SECONDS).build()
}
