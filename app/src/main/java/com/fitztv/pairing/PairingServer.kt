package com.fitztv.pairing

import com.fitztv.ui.components.Palette
import com.fitztv.ui.components.Palettes
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/**
 * Tiny LAN-only web server that runs while the QR dialog is open, so a phone on the same
 * network can type in Xtream / M3U details. A random token in the URL stops anyone else on
 * the network from using it. Nothing goes via the internet.
 */
class PairingServer(
    private val exportCode: () -> String = { "" },
    private val palette: Palette = Palettes.ESPORTS,
    /** The app's own typeface files ("text" / "title"), so the page matches without fetching anything from the internet. */
    private val font: (String) -> ByteArray? = { null },
    private val onSubmit: (Map<String, String>) -> String?,
) {
    val token: String = SecureRandom().let { r -> (1..10).map { "abcdefghjkmnpqrstuvwxyz23456789"[r.nextInt(31)] }.joinToString("") }
    private var server: ServerSocket? = null
    @Volatile private var running = false

    /** Starts listening and returns the URL to encode in the QR code, or null if offline. */
    fun start(): String? {
        val ip = localIp() ?: return null
        val ss = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(8686)) } }
            .getOrElse { ServerSocket(0) }
        server = ss
        running = true
        val slots = Semaphore(4) // one phone needs one or two; more is someone hammering the port
        thread(name = "pairing", isDaemon = true) {
            while (running) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) { runCatching { client.close() }; continue }
                thread(isDaemon = true) { runCatching { handle(client) }; runCatching { client.close() }; slots.release() }
            }
        }
        return "http://$ip:${ss.localPort}/?t=$token"
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 15_000
        val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
        val requestLine = reader.boundedLine() ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val method = parts[0]
        val target = parts[1]
        var length = 0
        for (i in 1..100) {
            val h = reader.boundedLine() ?: break
            if (h.isEmpty()) break
            if (h.startsWith("Content-Length:", true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val query = parse(target.substringAfter('?', ""))
        val out = sock.getOutputStream()
        // Fonts need no token: the "Link expired" page uses them too, and must never contain the token.
        if (method == "GET" && target.startsWith("/font/")) {
            val bytes = font(target.removePrefix("/font/")) ?: return respond(out, 404, "")
            return respond(out, 200, bytes, "font/ttf")
        }
        if (query["t"] != token) return respond(out, 403, page("Link expired", "<p>Open the QR code on the TV again and rescan it.</p>"))

        if (method == "GET" && target.startsWith("/export")) {
            // TV -> phone: show this TV's settings as a sync code to copy into the phone app.
            val code = esc(exportCode())
            return respond(out, 200, page("Copy TV settings to your phone", """
<p>Tap <b>Copy</b>, then in the Fitz TV phone app go to Settings › Sources › <b>Import from clipboard</b>.</p>
<textarea id=c rows=6 readonly>$code</textarea>
<button onclick="var t=document.getElementById('c');t.select();document.execCommand('copy');this.textContent='Copied ✓'">Copy</button>
<p class=sub>Contains your sources, logins and tokens — only paste it into your own Fitz TV app.</p></body></html>"""))
        }

        if (method == "POST") {
            // A sync code with many favourites is long: refuse an oversized form rather than cut it short.
            if (length > MAX_BODY) {
                var left = length.toLong() // read it all first, or the phone gets a reset instead of this page
                while (left > 0) { val n = reader.skip(left); if (n <= 0) break; left -= n }
                return respond(out, 413, page("Couldn't add that", "<p class=err>That's too long to send.</p>") + form(token))
            }
            val buf = CharArray(length.coerceAtLeast(0))
            var read = 0
            while (read < buf.size) { val n = reader.read(buf, read, buf.size - read); if (n < 0) break; read += n }
            val form = parse(String(buf, 0, read))
            val error = onSubmit(form)
            return if (error == null) respond(out, 200, page("Sent to the TV ✓", "<p>Done. The TV has saved what you sent (sources load in the background; a token triggers an update check).</p><p><a href=\"/?t=$token\">Add another</a></p>"))
            else respond(out, 200, page("Couldn't add that", "<p class=err>${esc(error)}</p>") + form(token))
        }
        respond(out, 200, page("Add your IPTV login", "") + form(token))
    }

    /** readLine() with a cap: an endless line from someone on the LAN would otherwise fill the heap. */
    private fun BufferedReader.boundedLine(max: Int = 4_096): String? {
        val line = StringBuilder()
        while (true) {
            val c = read()
            if (c < 0) return line.toString().takeIf { it.isNotEmpty() }
            if (c == '\n'.code) return line.toString().removeSuffix("\r")
            if (line.length >= max) throw IOException("line too long")
            line.append(c.toChar())
        }
    }

    private fun respond(out: OutputStream, code: Int, body: String) = respond(out, code, body.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8")

    private fun respond(out: OutputStream, code: Int, bytes: ByteArray, type: String) {
        val head = "HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray()); out.write(bytes); out.flush()
    }

    private fun parse(s: String): Map<String, String> = s.split('&').filter { '=' in it }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** ARGB to a CSS colour. */
    private fun css(argb: Long) = "#%06x".format(argb and 0xFFFFFF)

    private fun page(title: String, body: String) = """<!doctype html><html><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1"><title>Fitz TV</title><style>
@font-face{font-family:Saira;src:url("/font/text");font-weight:400 700}
@font-face{font-family:"Saira Condensed";src:url("/font/title");font-weight:600}
*{box-sizing:border-box}
body{margin:0 auto;max-width:560px;background:${css(palette.bg)};color:${css(palette.text)};font:16px Saira,system-ui,sans-serif;padding:24px 20px}
h1{font:600 30px "Saira Condensed",Saira,sans-serif;margin:0 0 4px}h1 b{color:${css(palette.accent)};font-weight:600}
.sub{color:${css(palette.textDim)};margin:0 0 20px}
label{display:block;margin:16px 0 6px;color:${css(palette.textDim)};font-size:14px}
input,textarea{width:100%;min-height:48px;padding:12px;border-radius:8px;border:1px solid ${css(palette.line)};background:${css(palette.surface)};color:${css(palette.text)};font:16px Saira,system-ui,sans-serif}
input:focus,textarea:focus{outline:2px solid ${css(palette.accent)}}
.tabs{display:flex;gap:8px;margin-top:8px}
.tabs label{flex:1;margin:0;text-align:center;padding:13px 8px;border:1px solid ${css(palette.line)};border-radius:8px;color:${css(palette.text)};font-weight:600}
.tabs input{position:absolute;opacity:0;width:0;min-height:0;padding:0}
.tabs label:has(input:checked){background:${css(palette.accent)};border-color:${css(palette.accent)};color:${css(palette.bg)}}
.tabs label:has(input:focus-visible){outline:2px solid ${css(palette.text)}}
button+.sub{margin-top:12px}
button{margin-top:24px;width:100%;min-height:52px;border:0;border-radius:8px;background:${css(palette.accent)};color:${css(palette.bg)};font:700 17px Saira,system-ui,sans-serif}
.err{color:${css(palette.live)}}a{color:${css(palette.accent)}}</style></head><body><h1>FITZ <b>TV</b></h1><p class=sub>${esc(title)}</p>$body"""

    private fun form(t: String) = """<form method=post action="/?t=$t">
<div class=tabs><label><input type=radio name=type value=xtream checked onchange=sw()> Xtream Codes</label>
<label><input type=radio name=type value=m3u onchange=sw()> M3U playlist</label></div>
<label>Name</label><input name=name value="My IPTV">
<div id=x><label>Server URL</label><input name=url placeholder="http://host:port" autocapitalize=off autocorrect=off>
<label>Username</label><input name=username autocapitalize=off autocorrect=off>
<label>Password</label><input name=password type=password></div>
<div id=m style=display:none><label>Playlist URL</label><input name=m3u placeholder="http://…/get.php?…" autocapitalize=off autocorrect=off></div>
<label>EPG / XMLTV guide URL (optional)</label><input name=epg placeholder="http://…/xmltv.php" autocapitalize=off autocorrect=off>
<label>Sync code from the Fitz TV phone app (optional — Settings › Sources › Copy settings for TV; brings everything across)</label>
<input name=sync autocapitalize=off autocorrect=off placeholder="FITZTV1:…">
<label>GitHub token for app updates (optional — paste <b>github_pat_…</b>; you can leave the source fields empty)</label>
<input name=github_token type=password autocapitalize=off autocorrect=off placeholder="github_pat_…">
<button>Send to TV</button></form>
<p><a href="/export?t=$t">Copy this TV's settings to your phone →</a></p>
<script>function sw(){var x=document.querySelector('input[value=xtream]').checked;
document.getElementById('x').style.display=x?'':'none';document.getElementById('m').style.display=x?'none':''}</script></body></html>"""

    companion object {
        private const val MAX_BODY = 131_072
        fun localIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { if (it.name.startsWith("eth")) 0 else 1 }   // prefer wired Shield connections
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
