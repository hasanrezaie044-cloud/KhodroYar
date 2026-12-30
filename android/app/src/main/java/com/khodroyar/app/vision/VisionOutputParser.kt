package com.khodroyar.app.vision

/**
 * Turns the model's text answer into cell strings with a per-value confidence (pure; unit-tested).
 *
 * The answer is expected to be JSON (`{"rows":[["…","…"],…]}` or a bare array). Every JSON string literal
 * is located by character offsets, and its confidence is the LOWEST probability of the generated tokens
 * that overlap it — one doubtful digit makes the whole value doubtful. Malformed output never yields
 * invented cells: the caller gets null and flags the row for review.
 */
object VisionOutputParser {
    data class Literal(val text: String, val start: Int, val end: Int)
    data class Value(val text: String, val confidence: Float)

    /** Generated pieces → character offsets of each token in the joined text. */
    class TokenMap(pieces: List<String>, private val probs: FloatArray) {
        private val starts = IntArray(pieces.size)
        private val ends = IntArray(pieces.size)
        val text: String

        init {
            val sb = StringBuilder()
            pieces.forEachIndexed { i, p -> starts[i] = sb.length; sb.append(p); ends[i] = sb.length }
            text = sb.toString()
        }

        /** Minimum token probability over [start, end); falls back to the surrounding quote tokens for "". */
        fun minProb(start: Int, end: Int): Float {
            var m = Float.NaN
            val a = if (end > start) start else (start - 1).coerceAtLeast(0)
            val b = if (end > start) end else (end + 1).coerceAtMost(text.length)
            for (i in starts.indices) {
                if (ends[i] <= a || starts[i] >= b) continue
                val p = probs.getOrElse(i) { 0f }
                m = if (m.isNaN()) p else minOf(m, p)
            }
            return if (m.isNaN()) 0f else m
        }
    }

    /** Strips a ```json fence or chatter around the first JSON value. */
    fun jsonSpan(text: String): IntRange? {
        val start = text.indexOfFirst { it == '{' || it == '[' }
        if (start < 0) return null
        var depth = 0; var inString = false; var escape = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when { escape -> escape = false; c == '\\' -> escape = true; c == '"' -> inString = false }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{', '[' -> depth++
                '}', ']' -> { depth--; if (depth == 0) return start..i }
            }
        }
        return null
    }

    /**
     * Parses `{"rows":[[...],[...]]}`, `[[...],[...]]` or (single row) `[...]` into rows of literals.
     * Numbers/null inside the arrays are accepted as literals (`null` → empty).
     */
    fun rows(text: String): List<List<Literal>>? {
        val span = jsonSpan(text) ?: return null
        val p = Cursor(text, span.first, span.last + 1)
        return runCatching {
            p.ws()
            val out: List<List<Literal>> = if (p.peek() == '{') {
                p.expect('{')
                var found: List<List<Literal>>? = null
                while (true) {
                    p.ws()
                    if (p.peek() == '}') { p.pos++; break }
                    val key = p.string().text
                    p.ws(); p.expect(':'); p.ws()
                    if (key == "rows" || key == "cells" || key == "row" || key == "values" || key == "column") {
                        val v = p.arrayOfRows()
                        if (found == null) found = v
                    } else p.skipValue()
                    p.ws()
                    if (p.peek() == ',') p.pos++
                }
                found ?: return null
            } else p.arrayOfRows()
            out
        }.getOrNull()
    }

    /** Header answer: a flat array of titles (or {"headers":[…]}). */
    fun headers(text: String): List<String>? = rows(text.replace("\"headers\"", "\"rows\""))?.let { r ->
        if (r.size == 1) r[0].map { it.text } else null
    }

    /**
     * 7.0.3 column answer: the cells of ONE column top to bottom — `["a","b"]`, `{"cells":["a","b"]}` or, when the
     * model wraps every cell, `[["a"],["b"]]`. Anything else (e.g. several values in one inner array) is null.
     */
    fun column(text: String): List<Literal>? {
        val r = rows(text) ?: return null
        return when {
            r.size == 1 -> r[0]
            r.isNotEmpty() && r.all { it.size == 1 } -> r.map { it[0] }
            else -> null
        }
    }

    /**
     * 7.0.3 single-cell answer (header cell or a cell re-read on its own): a JSON array/object with one or more
     * strings (joined by a space, e.g. a title printed on two lines) or, if the model ignored the JSON instruction,
     * the plain text itself without quotes/fences. Offsets point into [text] so the token confidence still applies.
     */
    fun single(text: String): Literal? {
        if (jsonSpan(text) != null) {
            val cells = column(text) ?: rows(text)?.flatten() ?: return null
            if (cells.isEmpty()) return Literal("", 0, 0)
            val joined = cells.joinToString(" ") { it.text.trim() }.trim()
            return Literal(joined, cells.first().start, cells.last().end)
        }
        val trimmed = text.trim().removePrefix("```").removeSuffix("```").trim().trim('"', '«', '»', '`').trim()
        if (trimmed.isEmpty()) return Literal("", 0, 0)
        val start = text.indexOf(trimmed).coerceAtLeast(0)
        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // A title printed on two lines may come back on two lines; longer answers are chatter, not one cell.
        if (lines.size > 3 || lines.any { it.length > 40 }) return null
        return Literal(lines.joinToString(" "), start, start + trimmed.length)
    }

    fun values(literals: List<Literal>, map: TokenMap?): List<Value> =
        literals.map { Value(it.text, map?.minProb(it.start, it.end) ?: 0f) }

    private class Cursor(val s: String, var pos: Int, val end: Int) {
        fun peek(): Char = if (pos < end) s[pos] else '\u0000'
        fun ws() { while (pos < end && s[pos].isWhitespace()) pos++ }
        fun expect(c: Char) { require(peek() == c) { "expected $c at $pos" }; pos++ }

        fun string(): Literal {
            expect('"')
            val start = pos
            val sb = StringBuilder()
            while (pos < end) {
                val c = s[pos]
                if (c == '"') { val lit = Literal(sb.toString(), start, pos); pos++; return lit }
                if (c == '\\' && pos + 1 < end) {
                    val n = s[pos + 1]
                    when (n) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> Unit
                        'u' -> if (pos + 5 < end) { sb.append(s.substring(pos + 2, pos + 6).toInt(16).toChar()); pos += 4 }
                        else -> sb.append(n)
                    }
                    pos += 2
                    continue
                }
                sb.append(c); pos++
            }
            error("unterminated string")
        }

        /** A scalar as a literal: string, number, null/true/false. */
        fun scalar(): Literal {
            if (peek() == '"') return string()
            val start = pos
            while (pos < end && s[pos] !in ",]}" && !s[pos].isWhitespace()) pos++
            val raw = s.substring(start, pos)
            require(raw.isNotEmpty())
            return if (raw == "null") Literal("", start, pos) else Literal(raw, start, pos)
        }

        fun arrayOfScalars(): List<Literal> {
            expect('[')
            val out = mutableListOf<Literal>()
            while (true) {
                ws()
                if (peek() == ']') { pos++; return out }
                out += scalar()
                ws()
                if (peek() == ',') pos++ else { ws(); require(peek() == ']'); }
            }
        }

        fun arrayOfRows(): List<List<Literal>> {
            ws()
            val save = pos
            expect('[')
            ws()
            if (peek() != '[') { pos = save; return listOf(arrayOfScalars()) }
            val out = mutableListOf<List<Literal>>()
            while (true) {
                ws()
                if (peek() == ']') { pos++; return out }
                out += arrayOfScalars()
                ws()
                if (peek() == ',') pos++
            }
        }

        fun skipValue() {
            ws()
            when (peek()) {
                '"' -> string()
                '[', '{' -> {
                    var depth = 0; var inStr = false; var esc = false
                    while (pos < end) {
                        val c = s[pos++]
                        if (inStr) { when { esc -> esc = false; c == '\\' -> esc = true; c == '"' -> inStr = false }; continue }
                        when (c) { '"' -> inStr = true; '[', '{' -> depth++; ']', '}' -> { depth--; if (depth == 0) return } }
                    }
                }
                else -> scalar()
            }
        }
    }
}
