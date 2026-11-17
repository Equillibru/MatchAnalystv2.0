package com.rk.betanalyst.ui.redesign

/** Letters shown in the fallback circle: two for a short name part, never more than three; "?" when there is no letter. */
fun badgeLetters(name: String): String {
    val words = name.split(' ', '-', '.').map { w -> w.filter { it.isLetter() } }.filter { it.isNotEmpty() }
    val letters = when {
        words.isEmpty() -> ""
        words.size == 1 -> words[0].take(3)
        else -> (words[0].take(1) + words[1].take(1))
    }
    return letters.uppercase().ifEmpty { "?" }
}
