package com.rk.betanalyst.engine.ml

/**
 * Minimal, dependency-free JSON reader/writer (so the engine also runs in plain JVM unit tests,
 * where Android's org.json is only a stub).
 *
 * Parsed types: JSON object -> LinkedHashMap<String, Any?> (keeps key order), array -> ArrayList<Any?>,
 * number -> Double, string -> String, true/false -> Boolean, null -> null.
 */
internal object MlJson {

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val v = p.readValue()
        p.skipWs()
        if (p.pos != text.length) throw IllegalArgumentException("Trailing characters at ${p.pos}")
        return v
    }

    private class Parser(val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length) {
                val c = s[pos]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++ else break
            }
        }

        fun readValue(): Any? {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
            val c = s[pos]
            return when {
                c == '{' -> readObject()
                c == '[' -> readArray()
                c == '"' -> readString()
                c == 't' -> { expect("true"); true }
                c == 'f' -> { expect("false"); false }
                c == 'n' -> { expect("null"); null }
                else -> readNumber()
            }
        }

        fun expect(word: String) {
            if (!s.startsWith(word, pos)) throw IllegalArgumentException("Expected $word at $pos")
            pos += word.length
        }

        fun readObject(): LinkedHashMap<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            pos++ // {
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return m }
            while (true) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected key at $pos")
                val k = readString()
                skipWs()
                if (pos >= s.length || s[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val v = readValue()
                m[k] = v
                skipWs()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated object")
                val c = s[pos]
                pos++
                if (c == '}') return m
                if (c != ',') throw IllegalArgumentException("Expected ',' or '}' at ${pos - 1}")
            }
        }

        fun readArray(): ArrayList<Any?> {
            val a = ArrayList<Any?>()
            pos++ // [
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return a }
            while (true) {
                a.add(readValue())
                skipWs()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated array")
                val c = s[pos]
                pos++
                if (c == ']') return a
                if (c != ',') throw IllegalArgumentException("Expected ',' or ']' at ${pos - 1}")
            }
        }

        fun readString(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (pos >= s.length) throw IllegalArgumentException("Unterminated string")
                val c = s[pos]
                pos++
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (pos >= s.length) throw IllegalArgumentException("Bad escape")
                    val e = s[pos]
                    pos++
                    when (e) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > s.length) throw IllegalArgumentException("Bad unicode escape")
                            val code = s.substring(pos, pos + 4).toInt(16)
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Bad escape \\$e")
                    }
                } else {
                    sb.append(c)
                }
            }
        }

        fun readNumber(): Double {
            val start = pos
            while (pos < s.length) {
                val c = s[pos]
                if ((c in '0'..'9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') pos++ else break
            }
            if (start == pos) throw IllegalArgumentException("Unexpected character '${s[pos]}' at $pos")
            return s.substring(start, pos).toDouble()
        }
    }

    // ------------------------------------------------------------------ writer
    fun write(v: Any?): String {
        val sb = StringBuilder()
        writeTo(sb, v)
        return sb.toString()
    }

    private fun writeTo(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> writeString(sb, v)
            is Boolean -> sb.append(if (v) "true" else "false")
            is Int -> sb.append(v.toString())
            is Long -> sb.append(v.toString())
            is Double -> {
                if (v.isNaN() || v.isInfinite()) sb.append("0") else sb.append(v.toString())
            }
            is Float -> writeTo(sb, v.toDouble())
            is Number -> writeTo(sb, v.toDouble())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k.toString())
                    sb.append(':')
                    writeTo(sb, value)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                for (i in v.indices) {
                    if (i > 0) sb.append(',')
                    writeTo(sb, v[i])
                }
                sb.append(']')
            }
            is DoubleArray -> writeTo(sb, v.toList())
            else -> writeString(sb, v.toString())
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c.code < 0x20 -> {
                    sb.append("\\u")
                    val h = Integer.toHexString(c.code)
                    for (i in h.length until 4) sb.append('0')
                    sb.append(h)
                }
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }

    // ------------------------------------------------------------------ typed accessors
    @Suppress("UNCHECKED_CAST")
    fun obj(v: Any?): Map<String, Any?> =
        v as? Map<String, Any?> ?: throw IllegalArgumentException("JSON object expected")

    @Suppress("UNCHECKED_CAST")
    fun arr(v: Any?): List<Any?> = v as? List<Any?> ?: throw IllegalArgumentException("JSON array expected")

    fun num(v: Any?): Double = (v as? Number)?.toDouble() ?: throw IllegalArgumentException("JSON number expected")

    fun str(v: Any?): String = v as? String ?: throw IllegalArgumentException("JSON string expected")

    fun doubles(v: Any?): DoubleArray {
        val a = arr(v)
        val out = DoubleArray(a.size)
        for (i in a.indices) out[i] = num(a[i])
        return out
    }
}
