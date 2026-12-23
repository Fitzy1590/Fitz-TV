package com.fitztv.sources

import java.io.Reader

/**
 * Minimal streaming XML tokenizer for XMLTV: start and end tags with attributes, and element text.
 * Skips the prolog, DOCTYPE, comments and processing instructions; decodes the five named entities,
 * numeric entities and CDATA. Not a validating parser: it is lenient with malformed input.
 */
class TinyXml(private val r: Reader) {
    class Tag(val name: String, val attrs: Map<String, String>, val end: Boolean)

    private var peeked = -2
    private fun read(): Int { if (peeked != -2) { val c = peeked; peeked = -2; return c }; return r.read() }
    private fun peek(): Int { if (peeked == -2) peeked = r.read(); return peeked }

    /** Next start or end tag, or null at the end of the document. A self-closing tag yields a start then an end. */
    private var pendingEnd: String? = null

    fun next(): Tag? {
        pendingEnd?.let { pendingEnd = null; return Tag(it, emptyMap(), true) }
        while (true) {
            var c = read()
            while (c != -1 && c != '<'.code) c = read()
            if (c == -1) return null
            when (peek()) {
                '?'.code -> skipUntil("?>")
                '!'.code -> { read(); if (peek() == '-'.code) skipUntil("-->") else skipDoctype() }
                '/'.code -> { read(); val n = readName(); skipUntil(">"); return Tag(n, emptyMap(), true) }
                else -> return readStart()
            }
        }
    }

    /** Text up to the next tag, entities decoded. Call right after a start tag whose text you want. */
    fun text(): String {
        if (pendingEnd != null) return "" // self-closing element has no text
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c == -1) break
            if (c == '<'.code) {
                read()
                if (peek() == '!'.code) {
                    read()
                    if (peek() == '['.code) { skipN(7); sb.append(readUntil("]]>")); continue } // <![CDATA[
                    skipUntilAfterBang(); continue
                }
                // end tag (or a nested element, which we don't expect): leave it for next()
                if (peek() == '/'.code) { read(); val n = readName(); skipUntil(">"); pendingEnd = n; break }
                readStart(); pendingEnd = null // unexpected nested element: ignore its tag, keep its text
                continue
            }
            read()
            if (c == '&'.code) sb.append(entity()) else sb.append(c.toChar())
        }
        return sb.toString()
    }

    private fun readStart(): Tag {
        val name = readName()
        val attrs = LinkedHashMap<String, String>()
        var selfClose = false
        while (true) {
            var c = peek()
            while (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) { read(); c = peek() }
            if (c == -1) break
            if (c == '>'.code) { read(); break }
            if (c == '/'.code) { read(); selfClose = true; continue }
            val k = readName()
            if (k.isEmpty()) { read(); continue }
            var v = ""
            while (peek() == ' '.code) read()
            if (peek() == '='.code) {
                read()
                while (peek() == ' '.code) read()
                val q = peek()
                if (q == '"'.code || q == '\''.code) {
                    read(); val sb = StringBuilder()
                    while (true) { val d = read(); if (d == -1 || d == q) break; if (d == '&'.code) sb.append(entity()) else sb.append(d.toChar()) }
                    v = sb.toString()
                }
            }
            attrs[k] = v
        }
        if (selfClose) pendingEnd = name
        return Tag(name, attrs, false)
    }

    private fun readName(): String {
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c == -1 || c == ' '.code || c == '>'.code || c == '/'.code || c == '='.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) break
            sb.append(read().toChar())
        }
        return sb.toString()
    }

    private fun entity(): String {
        val sb = StringBuilder()
        // A bare "&" ("Tom & Jerry") is kept as text: never read past the name, or the closing tag is lost.
        while (sb.length < 10 && peek().let { it == '#'.code || (it != -1 && Character.isLetterOrDigit(it)) }) sb.append(read().toChar())
        val e = sb.toString()
        if (peek() != ';'.code) return "&$e"
        read()
        return when {
            e == "amp" -> "&"; e == "lt" -> "<"; e == "gt" -> ">"; e == "quot" -> "\""; e == "apos" -> "'"
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: ""
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: ""
            else -> ""
        }
    }

    private fun skipN(n: Int) { repeat(n) { read() } }

    private fun skipUntil(end: String) { readUntil(end) }

    private fun readUntil(end: String): String {
        val sb = StringBuilder()
        while (true) {
            val c = read()
            if (c == -1) break
            sb.append(c.toChar())
            if (sb.endsWith(end)) { sb.setLength(sb.length - end.length); break }
        }
        return sb.toString()
    }

    /** `<!DOCTYPE …>` may hold a bracketed internal subset with its own `>` characters. */
    private fun skipDoctype() {
        var depth = 0
        while (true) {
            val c = read()
            if (c == -1) return
            if (c == '['.code) depth++
            if (c == ']'.code) depth--
            if (c == '>'.code && depth <= 0) return
        }
    }

    private fun skipUntilAfterBang() {
        if (peek() == '-'.code) skipUntil("-->") else skipDoctype()
    }
}
