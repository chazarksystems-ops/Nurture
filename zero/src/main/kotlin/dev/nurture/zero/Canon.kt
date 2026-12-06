package dev.nurture.zero

import java.security.MessageDigest

/**
 * Canonical JSON for the event log, and SHA-256 over it.
 *
 * Canonical means one value has exactly one spelling: object keys sorted by
 * code unit, no whitespace, whole numbers only. Events carry no fractions
 * (times are milliseconds, amounts are thousandths), so a hash never depends
 * on how a platform prints a float.
 *
 * Values are: Map<String, Any?>, List<Any?>, String, Long/Int, Boolean, null.
 */
object Canon {
    fun encode(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int -> sb.append(v.toLong())
            is Long -> sb.append(v)
            is String -> writeString(sb, v)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for (k in v.keys.map { it as String }.sorted()) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k); sb.append(':'); write(sb, v[k])
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, x)
                }
                sb.append(']')
            }
            else -> throw IllegalArgumentException("Not a canonical value: ${v::class.simpleName} (fractions are not allowed in events)")
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        sb.append('"')
    }

    fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    // ---------------------------------------------------------------- parsing

    /** Parses what [encode] writes (and ordinary JSON without fractions). Throws on anything else. */
    fun parse(s: String): Any? {
        val p = Parser(s)
        val v = p.value()
        p.skipSpace()
        if (p.i != s.length) p.fail("text after the value")
        return v
    }

    private class Parser(val s: String) {
        var i = 0
        fun fail(why: String): Nothing = throw IllegalArgumentException("Bad JSON at $i: $why")
        fun skipSpace() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            skipSpace()
            if (i >= s.length) fail("ended early")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) num() else fail("unexpected '$c'")
            }
        }
        fun word(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) fail("expected $w"); i += w.length; return v }
        fun num(): Long {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            if (i < s.length && (s[i] == '.' || s[i] == 'e' || s[i] == 'E')) fail("fractions are not allowed")
            return s.substring(start, i).toLongOrNull() ?: fail("bad number")
        }
        fun str(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) fail("string not closed")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) fail("bad escape")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'u' -> {
                                if (i + 4 > s.length) fail("bad \\u escape")
                                sb.append((s.substring(i, i + 4).toIntOrNull(16) ?: fail("bad \\u escape")).toChar()); i += 4
                            }
                            else -> fail("bad escape")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun arr(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            skipSpace()
            if (i < s.length && s[i] == ']') { i++; return out }
            while (true) {
                out += value()
                skipSpace()
                if (i >= s.length) fail("list not closed")
                when (s[i++]) { ',' -> {}; ']' -> return out; else -> fail("expected , or ]") }
            }
        }
        fun obj(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            skipSpace()
            if (i < s.length && s[i] == '}') { i++; return out }
            while (true) {
                skipSpace()
                if (i >= s.length || s[i] != '"') fail("expected a key")
                val k = str()
                skipSpace()
                if (i >= s.length || s[i++] != ':') fail("expected :")
                out[k] = value()
                skipSpace()
                if (i >= s.length) fail("object not closed")
                when (s[i++]) { ',' -> {}; '}' -> return out; else -> fail("expected , or }") }
            }
        }
    }
}
