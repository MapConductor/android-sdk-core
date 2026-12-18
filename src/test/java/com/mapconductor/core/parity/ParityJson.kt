package com.mapconductor.core.parity

/**
 * A small JSON reader for the parity vectors: unit tests get only a stub of
 * Android's org.json, and the vectors need nothing more than this.
 * Objects become Map<String, Any?>, arrays List<Any?>, numbers Double.
 */
internal object ParityJson {
    fun parse(text: String): Any? =
        Reader(text).run {
            value().also {
                skipWs()
                require(i == s.length) { "trailing input at $i" }
            }
        }

    private class Reader(
        val s: String,
    ) {
        var i = 0

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            skipWs()
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) num() else error("unexpected '$c' at $i")
            }
        }

        fun literal(
            word: String,
            v: Any?,
        ): Any? {
            require(s.startsWith(word, i)) { "bad literal at $i" }
            i += word.length
            return v
        }

        fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }

        fun str(): String {
            val sb = StringBuilder()
            i++
            while (s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (val e = s[i]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            sb.append(s.substring(i + 1, i + 5).toInt(16).toChar())
                            i += 4
                        }
                        else -> sb.append(e)
                    }
                } else {
                    sb.append(s[i])
                }
                i++
            }
            i++
            return sb.toString()
        }

        fun arr(): List<Any?> {
            val out = mutableListOf<Any?>()
            i++
            skipWs()
            if (s[i] == ']') return out.also { i++ }
            while (true) {
                out += value()
                skipWs()
                if (s[i++] == ']') return out
            }
        }

        fun obj(): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            i++
            skipWs()
            if (s[i] == '}') return out.also { i++ }
            while (true) {
                skipWs()
                val k = str()
                skipWs()
                require(s[i++] == ':') { "expected ':' at ${i - 1}" }
                out[k] = value()
                skipWs()
                if (s[i++] == '}') return out
            }
        }
    }
}
