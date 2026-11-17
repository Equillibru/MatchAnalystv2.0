package com.rk.betanalyst.v2

/** A row of the Markets list on the match detail screen. */
data class MarketRow(
    val key: String,
    val title: String,
    val probability: Double,
    val odds: Double?,
    val market: String,
    val selection: String,
    val line: Double?,
) {
    /** "67% / 33%": this outcome and the rest. */
    fun split(): String = "${Math.round(probability * 100)}% / ${Math.round((1 - probability) * 100)}%"
}
