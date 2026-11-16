package com.rk.betanalyst.ui.common

/**
 * Display filter for engine text saved by v1.3 (risks, notes, reasons). The engine still writes words such as
 * "value", "break-even" and "edge"; v2 wording rules (FORECAST_LABELS section 4) do not allow them on screen, so every
 * engine line is passed through [clean] before it is shown. Stored data is not changed.
 */
object NeutralText {
    private val belowBreakEven = Regex(
        """BELOW_BREAK_EVEN:\s*odds\s+([\d.]+)\s+need\s+([\d.]+)%\s+to break even;\s*model gives\s+([\d.]+)%.*""",
    )
    private val noValueSingle = Regex("""^No value single:.*""", RegexOption.DOT_MATCHES_ALL)

    fun clean(line: String): String {
        var s = line
        s = belowBreakEven.replace(s) { m ->
            val implied = m.groupValues[2].toDouble().let { Math.round(it).toInt() }
            val model = m.groupValues[3].toDouble().let { Math.round(it).toInt() }
            "The bookmaker's price implies $implied% and the model gives $model%."
        }
        s = noValueSingle.replace(s,
            "The model's estimate is below the bookmaker's price for every single in range. The single shown has the smallest gap.")
        s = s.replace(Regex("""(?i)best[- ]value"""), "smallest gap")
        s = s.replace(Regex("""(?i)below break-even"""), "below the bookmaker's price")
        s = s.replace(Regex("""(?i)break[- ]even"""), "bookmaker-implied chance")
        s = s.replace(Regex("""\bEDGE\b"""), "Gap")
        s = s.replace(Regex("""(?i)expected value"""), "expected return")
        s = s.replace(Regex("""(?i)value & rationale"""), "Rationale")
        s = s.replace(Regex("""(?i)\bvalue\b"""), "gap")
        s = s.replace(Regex("""(?i)\bedge\b"""), "gap")
        return s
    }
}
