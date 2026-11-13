package com.rk.betanalyst.data

import android.content.Context
import com.rk.betanalyst.engine.ml.MlStateStore
import java.io.File

/**
 * v1.3: persists the learning model's state (team ratings + calibration, a few hundred KB of JSON) as a private file.
 * Writes go to a temp file first and are then renamed, so a crash mid-write never leaves a half-written state.
 */
class MlFileStateStore(context: Context) : MlStateStore {
    private val file = File(context.applicationContext.filesDir, "ml_state.json")
    private val tmp = File(context.applicationContext.filesDir, "ml_state.json.tmp")

    override fun load(): String? = try {
        if (file.exists()) file.readText(Charsets.UTF_8) else null
    } catch (e: Exception) {
        null
    }

    @Synchronized
    override fun save(json: String) {
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(json, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** Forget everything learned on the phone (the shipped seed is used again on next start). */
    fun clear() {
        file.delete()
        tmp.delete()
    }
}
