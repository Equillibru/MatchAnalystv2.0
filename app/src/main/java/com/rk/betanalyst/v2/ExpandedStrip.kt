package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import kotlin.math.roundToInt

/** What the My model line of the opened row holds: three numbers, or a short muted note (the full sentence is only spoken). */
sealed interface MyCells {
    data class Numbers(val home: String, val draw: String, val away: String) : MyCells
    data class Note(val short: String, val spoken: String) : MyCells
}

/**
 * Wording of the opened compact row (docs/v2/mobile/DENSITY.md, COPY C31): a strip with two lines, `Shared` and `My model`,
 * Home / Draw / Away printed once as column labels. Pure Kotlin so it is unit tested.
 */
object ExpandedStrip {
    const val SHARED = "Shared"
    const val MY_MODEL = "My model"
    const val HOME = "Home"
    const val DRAW = "Draw"
    const val AWAY = "Away"
    const val INFO = "About these forecasts"
    const val NA = "n/a"
    const val OPEN = "Open match"

    private fun pct(p: Double?): String = if (p == null || p.isNaN()) "-" else "${(p * 100).roundToInt()}%"

    fun sharedCells(fc: SharedForecast): Triple<String, String, String> = Triple(pct(fc.home), pct(fc.draw), pct(fc.away))

    /** The phone's own numbers for a match, or null (loading, not covered, not matched, error). */
    fun myProbs(phase: MyModelPhase, id: Long): MlProbs? =
        ((phase as? MyModelPhase.Ready)?.results?.get(id) as? MyModelResult.Ready)?.probs

    /** The My model line. Short notes in the row; the approved C27 sentences are kept for TalkBack and match detail. */
    fun myCells(phase: MyModelPhase, id: Long): MyCells = when (phase) {
        MyModelPhase.Loading -> MyCells.Note("loading...", "My model: loading")
        is MyModelPhase.CatchingUp -> MyCells.Note("catching up", MyModelText.catchingUp(phase.n))
        MyModelPhase.Error -> MyCells.Note(NA, MyModelText.NOT_AVAILABLE)
        is MyModelPhase.Ready -> when (val r = phase.results[id]) {
            is MyModelResult.Ready -> MyCells.Numbers(pct(r.probs.home), pct(r.probs.draw), pct(r.probs.away))
            MyModelResult.NotCovered -> MyCells.Note(NA, MyModelText.NOT_COVERED)
            MyModelResult.TeamNotMatched -> MyCells.Note(NA, MyModelText.TEAM_NOT_MATCHED)
            MyModelResult.Unavailable, null -> MyCells.Note(NA, MyModelText.NOT_AVAILABLE_FOR_MATCH)
        }
    }

    /** One TalkBack sentence for the whole strip. */
    fun spoken(competition: String, fc: SharedForecast, my: MyCells, odds: String? = null): String {
        val (h, d, a) = sharedCells(fc)
        fun say(x: String) = x.replace("%", " percent")
        val shared = "Shared forecast: home ${say(h)}, draw ${say(d)}, away ${say(a)}"
        val mine = when (my) {
            is MyCells.Numbers -> "My model: home ${say(my.home)}, draw ${say(my.draw)}, away ${say(my.away)}"
            is MyCells.Note -> my.spoken
        }
        return com.rk.betanalyst.ui.common.Speak.join(competition, shared, mine, odds)
    }

    /** Every fixed string of the strip, for the wording scan. */
    val allStrings: List<String> get() = listOf(SHARED, MY_MODEL, HOME, DRAW, AWAY, INFO, NA, OPEN, "loading...", "catching up")
}
