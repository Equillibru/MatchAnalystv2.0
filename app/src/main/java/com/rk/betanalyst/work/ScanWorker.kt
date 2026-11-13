package com.rk.betanalyst.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.rk.betanalyst.BetAnalystApp
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.ScanSchedule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Runs one scan in the background.
 *  - MODE_SCHEDULE: loads the ScanSchedule by id and builds a ScanRequest for now .. now + daysAhead.
 *  - MODE_NOW: decodes the ScanRequest JSON passed by WorkManagerScanScheduler.runNow.
 */
class ScanWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container: AppContainer = (applicationContext as BetAnalystApp).container
        val mode = inputData.getString(KEY_MODE) ?: MODE_SCHEDULE
        val notifyAllowed = container.settings.notificationsEnabled

        return try {
            if (mode == MODE_NOW) runNow(container, notifyAllowed) else runSchedule(container, notifyAllowed)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "ScanWorker failed", t)
            Result.failure()
        }
    }

    private suspend fun runNow(container: AppContainer, notifyAllowed: Boolean): Result {
        val text = inputData.getString(KEY_REQUEST_JSON) ?: return Result.failure()
        val request = WorkManagerScanScheduler.decode(text)
        val result = runScan(container, request, notifyAllowed, DefaultScanRunner.DEFAULT_ALERT_THRESHOLD, null)
        if (notifyAllowed) {
            when (result) {
                is DataResult.Ok -> {
                    val set = result.value
                    val best = DefaultScanRunner.bestProbability(set)
                    // The runner only alerts above the threshold; for a manual scan always confirm completion.
                    if (best == null || best < DefaultScanRunner.DEFAULT_ALERT_THRESHOLD) {
                        val body = (listOf("Scan finished.") + Notifications.summaryLines(set)).joinToString("\n")
                        Notifications.showResults(applicationContext, "Scan ready", body, set.id)
                    }
                }
                is DataResult.Err -> Notifications.showResults(applicationContext, "Scan failed", result.message, null)
            }
        }
        return when (result) {
            is DataResult.Ok -> Result.success()
            is DataResult.Err -> retryOrFail(result)
        }
    }

    private suspend fun runSchedule(container: AppContainer, notifyAllowed: Boolean): Result {
        val scheduleId = inputData.getLong(KEY_SCHEDULE_ID, -1L)
        if (scheduleId <= 0L) return Result.failure()
        val schedule = container.scans.schedules().first().firstOrNull { it.id == scheduleId }
        if (schedule == null || !schedule.enabled) {
            // Schedule removed/disabled: stop this periodic job.
            container.scheduler.syncSchedules(container.scans.schedules().first())
            return Result.success()
        }
        val request = buildRequest(container, schedule, System.currentTimeMillis())
        val title = "${schedule.name}: pick above ${DefaultScanRunner.pct(schedule.alertThreshold)}"
        val result = runScan(container, request, notifyAllowed, schedule.alertThreshold, title)
        return when (result) {
            is DataResult.Ok -> Result.success()
            is DataResult.Err -> {
                val r = retryOrFail(result)
                // Tell the user only when we are giving up (or a key is missing), not on every retry.
                if (notifyAllowed && (result.missingKey != null || runAttemptCount >= MAX_RETRIES)) {
                    Notifications.showResults(applicationContext, "Scheduled scan \"${schedule.name}\" failed", result.message, null)
                }
                r
            }
        }
    }

    private suspend fun runScan(
        container: AppContainer,
        request: ScanRequest,
        notify: Boolean,
        threshold: Double,
        title: String?,
    ): DataResult<com.rk.betanalyst.core.SuggestionSet> {
        val runner = container.runner
        return if (runner is DefaultScanRunner) {
            runner.run(request, notify, threshold, title)
        } else {
            runner.run(request, notify)
        }
    }

    private fun retryOrFail(err: DataResult.Err): Result =
        if (err.missingKey == null && runAttemptCount < MAX_RETRIES && looksTransient(err.message)) Result.retry()
        else Result.failure()

    private fun looksTransient(message: String): Boolean {
        val m = message.lowercase()
        return listOf("timeout", "timed out", "network", "unable to resolve", "connect", "429", "rate", "503", "502", "500")
            .any { m.contains(it) }
    }

    private suspend fun buildRequest(container: AppContainer, schedule: ScanSchedule, now: Long): ScanRequest {
        val rules = container.tracker.tournament(schedule.tournamentId)?.rules
            ?: com.rk.betanalyst.core.TournamentRules()
        val to = now + schedule.daysAhead.coerceIn(1, 14) * DAY_MS
        val parsed: ScanRequest? = try {
            container.parser.parse(schedule.instructionTemplate, schedule.tournamentId, now, rules)
        } catch (t: Throwable) {
            Log.w(TAG, "parser failed for schedule ${schedule.id}", t)
            null
        }
        val competitions = schedule.competitions.ifEmpty { parsed?.competitions ?: emptyList() }
            .ifEmpty { rules.allowedCompetitions }
        return ScanRequest(
            tournamentId = schedule.tournamentId,
            instruction = schedule.instructionTemplate,
            competitions = competitions,
            fromTime = now,
            toTime = to,
            wantSingle = parsed?.wantSingle ?: true,
            wantSameGameBuilder = parsed?.wantSameGameBuilder ?: true,
            wantMultiBuilders = parsed?.wantMultiBuilders ?: true,
            useAi = parsed?.useAi ?: true,
        )
    }

    companion object {
        private const val TAG = "ScanWorker"
        const val KEY_MODE = "mode"
        const val KEY_SCHEDULE_ID = "scheduleId"
        const val KEY_REQUEST_JSON = "requestJson"
        const val MODE_SCHEDULE = "schedule"
        const val MODE_NOW = "now"
        private const val MAX_RETRIES = 2
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
