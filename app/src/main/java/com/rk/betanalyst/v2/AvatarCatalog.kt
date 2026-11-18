package com.rk.betanalyst.v2

/**
 * Preset avatars (PRD A2: preset avatars only, no uploads). Ids 1..64 are exactly profiles.avatar_id (check 1..64, default 1).
 *
 * Decision (18 Nov): id 1 is the default the database gives every new account, so "never chose one" and "chose #1" cannot be told
 * apart. Preset #1 is therefore the INITIALS avatar (the person's initials on a slate circle), which is what the title row showed
 * before avatars existed. Presets 2..64 are 63 glyphs: 16 original shapes in 4 colourways (the last colourway has 15). Anything
 * outside 1..64 or missing falls back to #1.
 *
 * Pure, so the mapping and its bounds are unit tested without Android. Drawing is in ui/profile/AvatarView.kt.
 */
object AvatarCatalog {
    const val COUNT = 64
    const val DEFAULT_ID = 1
    const val GLYPH_COUNT = 16

    /** Background and glyph colour, ARGB. Glyph on background is at least 4.5:1 in every colourway (tested). */
    data class Colourway(val name: String, val bg: Long, val fg: Long)

    val colourways: List<Colourway> = listOf(
        Colourway("green", 0xFF1F6B45, 0xFFFFFFFF),
        Colourway("blue", 0xFF2A4A9A, 0xFFFFFFFF),
        Colourway("sun", 0xFFF2C14E, 0xFF2E2200),
        Colourway("plum", 0xFF7A2E78, 0xFFFFFFFF),
    )
    val initialsColourway = Colourway("slate", 0xFF3B5568, 0xFFFFFFFF)

    /** Names of the 16 glyphs, in drawing order (also the spoken description). */
    val glyphNames: List<String> = listOf(
        "whistle", "boot", "trophy", "goal", "flag", "star", "bolt", "crown",
        "fox", "cat", "owl", "fish", "bear", "rocket", "sun", "diamond",
    )

    fun isValid(id: Int?): Boolean = id != null && id in 1..COUNT

    /** The id to draw: a valid id as it is, anything else the default. */
    fun normalise(id: Int?): Int = if (isValid(id)) id!! else DEFAULT_ID

    fun isInitials(id: Int?): Boolean = normalise(id) == DEFAULT_ID

    /** Glyph index 0..15 for presets 2..64; -1 for the initials avatar. */
    fun glyphOf(id: Int?): Int { val n = normalise(id); return if (n == DEFAULT_ID) -1 else (n - 2) % GLYPH_COUNT }

    /** Colourway index 0..3 for presets 2..64; -1 for the initials avatar. */
    fun colourwayOf(id: Int?): Int { val n = normalise(id); return if (n == DEFAULT_ID) -1 else (n - 2) / GLYPH_COUNT }

    fun colours(id: Int?): Colourway { val k = colourwayOf(id); return if (k < 0) initialsColourway else colourways[k] }

    /** Spoken description, e.g. "Avatar 7: star on green". */
    fun description(id: Int?): String {
        val n = normalise(id)
        return if (n == DEFAULT_ID) "Avatar 1: your initials" else "Avatar $n: ${glyphNames[glyphOf(n)]} on ${colours(n).name}"
    }

    /** Up to two capital letters from a display name; falls back to the e-mail's local part, then "?". */
    fun initials(displayName: String?, email: String?): String {
        fun letters(s: String?) = s.orEmpty().filter { it.isLetter() }
        val words = displayName.orEmpty().trim().split(Regex("\\s+")).map { letters(it) }.filter { it.isNotEmpty() }
        val fromName = when {
            words.size >= 2 -> "${words[0].first()}${words[1].first()}"
            words.size == 1 -> words[0].take(2)
            else -> ""
        }
        if (fromName.isNotEmpty()) return fromName.uppercase()
        val local = letters(email.orEmpty().substringBefore('@'))
        return if (local.isEmpty()) "?" else local.take(2).uppercase()
    }

    /** Ids in picker order (1..64). */
    val all: List<Int> = (1..COUNT).toList()
}

/** Reading and writing the caller's own profile row (A2: update on display_name and avatar_id only). Pure. */
object ProfileEdit {
    const val NAME_MIN = 2
    const val NAME_MAX = 24

    /** Null when the name is acceptable, otherwise the sentence to show. Mirrors the database check (2..24 after trimming). */
    fun nameProblem(raw: String): String? {
        val n = raw.trim()
        return when {
            n.length < NAME_MIN -> "Use at least $NAME_MIN characters."
            n.length > NAME_MAX -> "Use at most $NAME_MAX characters."
            n.filter { it.isLetter() }.lowercase() == "deleteduser" -> "That name is not available."
            else -> null
        }
    }

    /** PATCH body: only the fields that change. An invalid avatar id is not sent. */
    fun patchBody(displayName: String?, avatarId: Int?): String {
        val parts = mutableListOf<String>()
        if (displayName != null) parts += "\"display_name\":" + kotlinx.serialization.json.JsonPrimitive(displayName.trim()).toString()
        if (avatarId != null && AvatarCatalog.isValid(avatarId)) parts += "\"avatar_id\":$avatarId"
        return "{" + parts.joinToString(",") + "}"
    }

    /** True when the server echoed back at least one updated row (row-level security answers 200 with [] when nothing matched). */
    fun rowUpdated(body: String): Boolean = try {
        kotlinx.serialization.json.Json.parseToJsonElement(body).let { it is kotlinx.serialization.json.JsonArray && it.isNotEmpty() }
    } catch (e: Exception) { false }

    /** Plain wording for a failed save. Never shows a status code or JSON. */
    fun errorText(httpCode: Int?): String = when (httpCode) {
        null -> "No connection. Nothing was changed. Try again when you are online."
        401, 403 -> "You are signed out. Sign in and try again."
        400, 409, 422 -> "That could not be saved. Check the name and try again."
        else -> "Something went wrong. Nothing was changed. Try again."
    }
}
