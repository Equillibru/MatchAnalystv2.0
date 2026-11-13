package com.rk.betanalyst.engine.ml

import java.text.Normalizer

/**
 * Team-name normalisation + fuzzy matching. Same spec as src/normalize.py and export/team_aliases.json.
 */
object MlNames {

    private val SPECIAL: Map<Char, String> = mapOf(
        'ß' to "ss", 'ø' to "o", 'Ø' to "o", 'æ' to "ae", 'Æ' to "ae", 'œ' to "oe", 'Œ' to "oe",
        'ı' to "i", 'ł' to "l", 'Ł' to "l", 'đ' to "d", 'Đ' to "d", 'ð' to "d", 'Ð' to "d", 'þ' to "th", 'Þ' to "th",
        '\'' to "", '’' to "", '`' to "", '´' to ""
    )

    private val STOP: Set<String> = hashSetOf(
        "fc", "cf", "afc", "cfc", "sc", "ac", "as", "ss", "ssc", "sv", "fk", "sk", "bk", "kv", "krc",
        "rc", "cd", "ud", "sd", "rcd", "ca", "club", "de", "calcio", "sad", "sa", "fsv", "tsv", "vfb",
        "vfl", "tsg", "bc", "acf", "us", "pae", "gnk", "hnk", "nk", "rsc", "kaa", "jk", "if", "ff",
        "bv", "sco", "osc", "ogc", "aj", "sm", "the", "cp"
    )

    private fun isAllDigits(t: String): Boolean {
        if (t.isEmpty()) return false
        for (c in t) if (c !in '0'..'9') return false
        return true
    }

    fun normalize(name: String): String {
        val s1 = StringBuilder()
        for (ch in name) {
            val r = SPECIAL[ch]
            if (r != null) s1.append(r) else s1.append(ch)
        }
        val lower = s1.toString().lowercase(java.util.Locale.ROOT)
        val nfd = Normalizer.normalize(lower, Normalizer.Form.NFD)
        val s2 = StringBuilder()
        for (ch in nfd) {
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
            s2.append(ch)
        }
        val s3 = s2.toString().replace("&", " and ")
        val s4 = StringBuilder()
        for (ch in s3) {
            if ((ch in 'a'..'z') || (ch in '0'..'9')) s4.append(ch) else s4.append(' ')
        }
        val toks = s4.toString().split(' ').filter { it.isNotEmpty() }
        val kept = toks.filter { !STOP.contains(it) && !isAllDigits(it) }
        if (kept.isEmpty()) return toks.joinToString(" ")
        return kept.joinToString(" ")
    }

    private fun tokMatch(x: String, y: String): Boolean {
        if (x == y) return true
        if (x.length >= 3 && y.length >= 3 && (x.startsWith(y) || y.startsWith(x))) return true
        return false
    }

    fun tokenSimilarity(a: String, b: String): Double {
        val ta = a.split(' ').filter { it.isNotEmpty() }
        val tb = b.split(' ').filter { it.isNotEmpty() }
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val short: List<String>
        val long: List<String>
        if (tb.size < ta.size) {
            short = tb; long = ta
        } else {
            short = ta; long = tb
        }
        val used = BooleanArray(long.size)
        var m = 0
        for (t in short) {
            for (j in long.indices) {
                if (!used[j] && tokMatch(t, long[j])) {
                    used[j] = true
                    m++
                    break
                }
            }
        }
        return m.toDouble() / maxOf(ta.size, tb.size).toDouble()
    }
}
