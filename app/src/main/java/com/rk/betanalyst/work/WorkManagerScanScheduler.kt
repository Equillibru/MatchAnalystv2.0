package com.rk.betanalyst.work

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.ScanSchedule
import com.rk.betanalyst.core.ScanScheduler
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * WorkManager-backed scheduler.
 * - One unique periodic (24 h) job per enabled schedule, named "scan-<id>", first run at the next hh:mm local time.
 * - Periodic settlement check every 6 h ("settlement-check").
 * - Run-now: one-time job carrying the ScanRequest as JSON in input Data (kept under the 10 KB Data limit).
 * The set of enqueued schedule ids is remembered in a private SharedPreferences file so removed schedules
 * can be cancelled without a blocking WorkManager query.
 */
class WorkManagerScanScheduler(context: Context) : ScanScheduler {

    private val appContext = context.applicationContext

    /** Application context (used by ScanDiagnostics for device checks). */
    val context: Context get() = appContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun wm(): WorkManager = WorkManager.getInstance(appContext)

    private fun networkConstraints(): Constraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    override fun syncSchedules(schedules: List<ScanSchedule>) {
        try {
            val previous: Set<String> = prefs.getStringSet(KEY_IDS, emptySet())?.toSet() ?: emptySet()
            val active = schedules.filter { it.enabled && it.id > 0L }
            val activeIds = active.map { it.id.toString() }.toSet()

            for (s in active) {
                val delayMs = millisUntilNext(s.hourLocal, s.minuteLocal, System.currentTimeMillis(), ZoneId.systemDefault())
                val data = Data.Builder()
                    .putString(ScanWorker.KEY_MODE, ScanWorker.MODE_SCHEDULE)
                    .putLong(ScanWorker.KEY_SCHEDULE_ID, s.id)
                    .build()
                val req = PeriodicWorkRequestBuilder<ScanWorker>(24, TimeUnit.HOURS)
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .setConstraints(networkConstraints())
                    .setInputData(data)
                    .addTag(TAG_SCHEDULE)
                    .build()
                // Re-enqueue so a changed time takes effect; the delay always points at the next occurrence.
                wm().enqueueUniquePeriodicWork(uniqueName(s.id), ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, req)
            }

            // Cancel schedules that were removed or disabled.
            val toCancel = HashSet<String>(previous)
            toCancel.removeAll(activeIds)
            schedules.filter { !it.enabled }.forEach { toCancel.add(it.id.toString()) }
            for (id in toCancel) {
                wm().cancelUniqueWork("scan-$id")
            }
            prefs.edit().putStringSet(KEY_IDS, HashSet(activeIds)).apply()
        } catch (t: Throwable) {
            Log.e(LOG, "syncSchedules failed", t)
        }
    }

    override fun scheduleSettlementCheck() {
        try {
            val req = PeriodicWorkRequestBuilder<SettlementWorker>(6, TimeUnit.HOURS)
                .setConstraints(networkConstraints())
                .setInitialDelay(15, TimeUnit.MINUTES)
                .build()
            wm().enqueueUniquePeriodicWork(SETTLEMENT_WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        } catch (t: Throwable) {
            Log.e(LOG, "scheduleSettlementCheck failed", t)
        }
    }

    override fun runNow(request: ScanRequest) {
        try {
            val data = Data.Builder()
                .putString(ScanWorker.KEY_MODE, ScanWorker.MODE_NOW)
                .putString(ScanWorker.KEY_REQUEST_JSON, encodeSmall(request))
                .build()
            val req = OneTimeWorkRequestBuilder<ScanWorker>()
                .setConstraints(networkConstraints())
                .setInputData(data)
                .addTag(TAG_NOW)
                .build()
            wm().enqueue(req)
        } catch (t: Throwable) {
            Log.e(LOG, "runNow failed", t)
        }
    }

    companion object {
        private const val LOG = "ScanScheduler"
        private const val PREFS = "work_scheduler"
        private const val KEY_IDS = "schedule_ids"
        const val TAG_SCHEDULE = "scan-schedule"
        const val TAG_NOW = "scan-now"
        const val SETTLEMENT_WORK = "settlement-check"

        /** Data allows 10 240 bytes in total; keep the JSON well under that. */
        private const val MAX_JSON_BYTES = 8000

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun uniqueName(scheduleId: Long): String = "scan-$scheduleId"

        fun encodeSmall(request: ScanRequest): String {
            var r = request
            var s = json.encodeToString(ScanRequest.serializer(), r)
            if (s.toByteArray(Charsets.UTF_8).size > MAX_JSON_BYTES) {
                r = r.copy(instruction = r.instruction.take(1500))
                s = json.encodeToString(ScanRequest.serializer(), r)
            }
            if (s.toByteArray(Charsets.UTF_8).size > MAX_JSON_BYTES) {
                r = r.copy(instruction = r.instruction.take(300), competitions = r.competitions.take(30))
                s = json.encodeToString(ScanRequest.serializer(), r)
            }
            return s
        }

        fun decode(text: String): ScanRequest = json.decodeFromString(ScanRequest.serializer(), text)

        /** Milliseconds from [nowMs] to the next [hour]:[minute] in [zone] (strictly in the future). */
        fun millisUntilNext(hour: Int, minute: Int, nowMs: Long, zone: ZoneId): Long {
            val now = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zone)
            var target = now
                .withHour(hour.coerceIn(0, 23))
                .withMinute(minute.coerceIn(0, 59))
                .withSecond(0)
                .withNano(0)
            if (!target.isAfter(now)) target = target.plusDays(1)
            return Duration.between(now, target).toMillis().coerceAtLeast(0L)
        }
    }
}
