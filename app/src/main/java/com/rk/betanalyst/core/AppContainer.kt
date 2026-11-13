package com.rk.betanalyst.core

import android.content.Context
import com.rk.betanalyst.ai.ClaudeAnalyst
import com.rk.betanalyst.data.AppDatabase
import com.rk.betanalyst.data.EncryptedSettingsStore
import com.rk.betanalyst.data.MlFileStateStore
import com.rk.betanalyst.data.RoomScanRepository
import com.rk.betanalyst.data.RoomTrackerRepository
import com.rk.betanalyst.data.remote.CompositeFootballGateway
import com.rk.betanalyst.engine.DefaultInstructionParser
import com.rk.betanalyst.engine.DefaultLearner
import com.rk.betanalyst.engine.DefaultPredictionEngine
import com.rk.betanalyst.engine.ml.LearningPredictionEngine
import com.rk.betanalyst.engine.ml.MlEngine
import com.rk.betanalyst.work.DefaultScanRunner
import com.rk.betanalyst.work.WorkManagerScanScheduler
import android.util.Log

/**
 * Manual dependency container (no DI framework). Constructor signatures below are part of
 * the contract: each agent must provide exactly these constructors.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settings: SettingsStore = EncryptedSettingsStore(appContext)
    private val db: AppDatabase = AppDatabase.get(appContext)

    val tracker: TrackerRepository = RoomTrackerRepository(db)
    val scans: ScanRepository = RoomScanRepository(db)
    val football: FootballDataGateway = CompositeFootballGateway(settings)

    val parser: InstructionParser = DefaultInstructionParser()
    /** v1.3: on-phone learned state of the ratings model. */
    val mlStore: MlFileStateStore = MlFileStateStore(appContext)

    /**
     * v1.3: the learning ratings model, loaded on first use (off the main thread: scans and settlement run on IO).
     * Seed = assets/ml/model_weights.json (+ team_aliases.json); learned state from [mlStore]. Null if loading failed.
     */
    val ml: MlEngine? by lazy {
        try {
            val seed = appContext.assets.open("ml/model_weights.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val aliases = try {
                appContext.assets.open("ml/team_aliases.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: Exception) {
                null
            }
            MlEngine(seed, aliases, mlStore)
        } catch (t: Throwable) {
            Log.e("AppContainer", "learning model failed to load", t)
            null
        }
    }

    val engine: PredictionEngine = LearningPredictionEngine(DefaultPredictionEngine()) { ml }
    val learner: Learner = DefaultLearner()
    val ai: AiAnalyst = ClaudeAnalyst(settings, appContext)

    val runner: ScanRunner = DefaultScanRunner(appContext, football, engine, learner, ai, tracker, scans)
    val scheduler: ScanScheduler = WorkManagerScanScheduler(appContext)
}
