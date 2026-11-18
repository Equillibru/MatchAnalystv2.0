package com.rk.betanalyst.work

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.ui.MainActivity
import java.util.Locale

/** Notification channels and helpers. The UI is responsible for requesting POST_NOTIFICATIONS on Android 13+. */
object Notifications {
    const val CHANNEL_ALERTS = "alerts"
    const val CHANNEL_RESULTS = "results"
    const val EXTRA_SUGGESTION_ID = "suggestionId"

    private const val TAG = "Notifications"
    private const val RESULTS_ID_BASE = 200_000

    fun createChannels(context: Context) {
        // minSdk is 26, so NotificationChannel is always available.
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val alerts = NotificationChannel(CHANNEL_ALERTS, "Pick alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "A scan found a pick above your alert threshold"
        }
        val results = NotificationChannel(CHANNEL_RESULTS, "Results", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Scan summaries and settled bets"
        }
        nm.createNotificationChannel(alerts)
        nm.createNotificationChannel(results)
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun showSuggestionAlert(context: Context, set: SuggestionSet, title: String) {
        val lines = summaryLines(set)
        val text = lines.firstOrNull() ?: "New suggestions are ready"
        val builder = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n").ifEmpty { text }))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context, set.id))
        post(context, notificationIdFor(set.id), builder)
    }

    fun showResults(context: Context, text: String) {
        showResults(context, "Match Analyst", text, null)
    }

    fun showResults(context: Context, title: String, text: String, suggestionId: Long?) {
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val builder = NotificationCompat.Builder(context, CHANNEL_RESULTS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(firstLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context, suggestionId ?: 0L))
        val id = RESULTS_ID_BASE + ((System.currentTimeMillis() / 1000L) % 100_000L).toInt()
        post(context, id, builder)
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, builder: NotificationCompat.Builder) {
        if (!canNotify(context)) {
            Log.i(TAG, "Notifications not permitted; skipping notification $id")
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission revoked", e)
        }
    }

    private fun openAppIntent(context: Context, suggestionId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (suggestionId > 0L) putExtra(EXTRA_SUGGESTION_ID, suggestionId)
        }
        return PendingIntent.getActivity(
            context,
            notificationIdFor(suggestionId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notificationIdFor(suggestionId: Long): Int = (suggestionId % 100_000L).toInt() + 1

    /** Short phone-readable lines describing the set's best pieces. */
    fun summaryLines(set: SuggestionSet): List<String> {
        val out = ArrayList<String>()
        set.single?.let { out.add("Single: " + selLine(it)) }
        set.sameGameBuilder?.let { out.add("Same-game: " + builderLine(it)) }
        for (b in set.multiBuilders) {
            out.add((b.tier?.name?.lowercase(Locale.ROOT) ?: "multi") + ": " + builderLine(b))
        }
        if (set.stakeSuggestion > 0.0) out.add("Suggested stake: " + money(set.stakeSuggestion))
        return out
    }

    private fun selLine(s: Selection): String {
        val odds = s.odds?.let { " @ " + fmt(it) } ?: " (fair " + fmt(s.fairOdds) + ")"
        return "${s.matchLabel} ${s.pick}$odds, ${pct(s.modelProbability)}"
    }

    private fun builderLine(b: Builder): String =
        "${b.legs.size} legs @ ${fmt(b.combinedOdds)}, ${pct(b.combinedProbability)}"

    fun pct(p: Double): String = String.format(Locale.US, "%.0f%%", p * 100.0)
    fun fmt(d: Double): String = String.format(Locale.US, "%.2f", d)
    fun money(d: Double): String = String.format(Locale.US, "\$%.2f", d)
}
