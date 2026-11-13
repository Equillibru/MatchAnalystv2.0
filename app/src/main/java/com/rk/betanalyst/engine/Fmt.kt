package com.rk.betanalyst.engine

import kotlin.math.abs

/** Locale-independent number formatting for reason/risk sentences (no String.format, so no "0,72"). */
internal object Fmt {
    fun pct(p: Double): String = "${Math.round(p * 100.0)}%"

    fun dec(x: Double, places: Int): String {
        if (places <= 0) return Math.round(x).toString()
        var factor = 1L
        for (i in 0 until places) factor *= 10L
        val scaled: Long = Math.round(x * factor.toDouble())
        val sign = if (scaled < 0L) "-" else ""
        val a: Long = abs(scaled)
        val whole: Long = a / factor
        val frac: String = (a % factor).toString().padStart(places, '0')
        return "$sign$whole.$frac"
    }

    fun odds(x: Double): String = dec(x, 2)

    fun line(x: Double): String = dec(x, 1)

    fun round2(x: Double): Double = Math.round(x * 100.0) / 100.0
}
