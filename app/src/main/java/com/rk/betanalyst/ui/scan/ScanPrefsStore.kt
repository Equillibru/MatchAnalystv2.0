package com.rk.betanalyst.ui.scan

import android.content.Context
import com.rk.betanalyst.core.BuilderPreferences

/** Last-used scan options per tournament (plain SharedPreferences, UI-owned). */
data class ScanOptions(
    val builder: BuilderPreferences = BuilderPreferences(),
    val useAiResearch: Boolean? = null, // null = never chosen -> default from Claude key
)

class ScanPrefsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ui_scan_options", Context.MODE_PRIVATE)

    fun load(tournamentId: Long): ScanOptions {
        val d = BuilderPreferences()
        val p = "t${tournamentId}_"
        return try {
            ScanOptions(
                builder = BuilderPreferences(
                    lowTargetOdds = prefs.getFloat(p + "low", d.lowTargetOdds.toFloat()).toDouble(),
                    mediumTargetOdds = prefs.getFloat(p + "medium", d.mediumTargetOdds.toFloat()).toDouble(),
                    highTargetOdds = prefs.getFloat(p + "high", d.highTargetOdds.toFloat()).toDouble(),
                    maxLegs = prefs.getInt(p + "maxLegs", d.maxLegs),
                    allowCornersAndProps = prefs.getBoolean(p + "props", d.allowCornersAndProps),
                    onePerMatchInMulti = prefs.getBoolean(p + "onePerMatch", d.onePerMatchInMulti),
                ),
                useAiResearch = if (prefs.contains(p + "research")) prefs.getBoolean(p + "research", true) else null,
            )
        } catch (e: Exception) {
            ScanOptions()
        }
    }

    fun save(tournamentId: Long, b: BuilderPreferences, useAiResearch: Boolean) {
        val p = "t${tournamentId}_"
        prefs.edit()
            .putFloat(p + "low", b.lowTargetOdds.toFloat())
            .putFloat(p + "medium", b.mediumTargetOdds.toFloat())
            .putFloat(p + "high", b.highTargetOdds.toFloat())
            .putInt(p + "maxLegs", b.maxLegs)
            .putBoolean(p + "props", b.allowCornersAndProps)
            .putBoolean(p + "onePerMatch", b.onePerMatchInMulti)
            .putBoolean(p + "research", useAiResearch)
            .apply()
    }
}
