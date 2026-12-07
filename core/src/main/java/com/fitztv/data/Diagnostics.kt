package com.fitztv.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.time.Instant
import java.util.ArrayDeque

/**
 * Settings › Diagnostics. Off by default: while off, [log] returns at once (no memory, disk or CPU use).
 * While on, keeps the last [MAX] events in memory only. Nothing is sent anywhere; "Export" writes one
 * .txt file to Downloads that the user can share. Credentials are redacted by [sanitize].
 */
object Diagnostics {
    private const val MAX = 400
    @Volatile var enabled = false
    private val events = ArrayDeque<String>()

    fun log(tag: String, msg: String) {
        if (!enabled) return
        val line = "${Instant.now()} [$tag] ${sanitize(msg)}"
        synchronized(events) { if (events.size >= MAX) events.removeFirst(); events.addLast(line) }
    }

    fun clear() = synchronized(events) { events.clear() }
    fun count(): Int = synchronized(events) { events.size }

    private val rules: List<Pair<Regex, String>> = listOf(
        // user:pass@host
        Regex("(?i)(https?://)[^/@\\s]+:[^/@\\s]*@") to "$1[REDACTED]@",
        // Xtream paths: /live/USER/PASS/ID.ts, /movie/..., /series/..., /timeshift/USER/PASS/...
        Regex("(?i)/(live|movie|series|timeshift)/[^/\\s]+/[^/\\s]+/") to "/$1/[REDACTED]/[REDACTED]/",
        // key=value in query strings or headers
        Regex("(?i)\\b(username|password|pass|pwd|token|api[_-]?key|key|auth|authorization|swid|espn_s2|secret|sig|signature)=[^&\\s;\"]+") to "$1=[REDACTED]",
        // header style "Name: value"
        Regex("(?i)\\b(authorization|cookie|set-cookie|x-api-key)\\s*:\\s*[^\\r\\n]+") to "$1: [REDACTED]",
        Regex("(?i)\\b(SWID|ESPN_S2)\\b\\s*[:=]\\s*\\S+") to "$1=[REDACTED]",
        // GitHub tokens
        Regex("\\bgh[pousr]_[A-Za-z0-9]{20,}\\b|\\bgithub_pat_[A-Za-z0-9_]{20,}\\b") to "[REDACTED]",
    )

    fun sanitize(s: String): String = rules.fold(s) { acc, (re, to) -> re.replace(acc, to) }

    /** Source host only (no path or credentials), for the report. */
    private fun hostOf(url: String) = runCatching { java.net.URI(url).host }.getOrNull() ?: "?"

    fun report(context: Context, s: AppSettings, channelCount: Int): String = buildString {
        appendLine("Fitz TV diagnostic report")
        appendLine("Created: ${Instant.now()}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()?.let {
            appendLine("App: ${context.packageName} ${it.versionName}")
        }
        appendLine("Channels loaded: $channelCount")
        appendLine("Sources: " + s.sources.joinToString { "${it.type}@${hostOf(it.url)}" }.ifBlank { "none" })
        appendLine("Engine=${s.engine} format=${s.xtreamFormat} buffer=${s.bufferSeconds}s tunnelling=${s.tunneling} selfHeal=${s.selfHeal} frameRateMatch=${s.matchFrameRate}")
        appendLine("Audio boost=${s.audioBoostDb} dB, score cards=${s.scoreAnimations} (delay ${s.scoreDelaySeconds}s), theme=${s.theme}")
        appendLine("Priority groups: ${s.priorityGroups.size}; favourite teams: ${s.favoriteTeams.size}")
        appendLine("Secrets in settings (UA, tokens, keys): [REDACTED]")
        appendLine()
        appendLine("Events (oldest first, last $MAX max):")
        val copy = synchronized(events) { events.toList() }
        if (copy.isEmpty()) appendLine("(none recorded; turn Diagnostics on, reproduce the problem, then export)") else copy.forEach { appendLine(it) }
    }

    /** Writes the report to Downloads (API 29+) or the app's files folder. Returns a place the user can find. */
    fun export(context: Context, s: AppSettings, channelCount: Int): String {
        val name = "FitzTV-diagnostic-${System.currentTimeMillis() / 1000}.txt"
        val text = sanitize(report(context, s, channelCount))
        return runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
                "Saved to Downloads/$name"
            } else {
                val f = File(context.getExternalFilesDir(null) ?: context.filesDir, name)
                f.writeText(text)
                "Saved to ${f.absolutePath}"
            }
        }.getOrElse { "Export failed: ${it.javaClass.simpleName}" }
    }
}
