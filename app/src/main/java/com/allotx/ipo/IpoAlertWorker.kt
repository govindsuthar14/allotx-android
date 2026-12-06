package com.allotx.ipo

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

data class IpoScheduleItem(
    val id: String,
    val name: String,
    val closeAtIst: String?,       // ISO-8601 e.g. 2026-12-07T17:00:00+05:30
    val allotmentOut: Boolean,
    val listingDateIso: String,    // YYYY-MM-DD
    val gmpSummary: String,
    val registrar: String,
)

/**
 * 100% local on-device Android notification worker using WorkManager + NotificationCompat.
 * Requires ZERO Firebase, ZERO Google Play Services, and ZERO external push servers.
 */
class IpoAlertWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        checkAndNotify(applicationContext)
        return Result.success()
    }

    companion object {
        private const val CHANNEL_ID = "allotx_ipo_alerts"
        private const val WORK_NAME = "allotx_local_ipo_alerts"
        private const val PREFS = "allotx_sent_alerts"
        private val IST = ZoneId.of("Asia/Kolkata")

        private val WATCHED_IPOS = listOf(
            IpoScheduleItem("encube-ethicals", "Encube Ethicals Limited", "2026-12-07T17:00:00+05:30", false, "2026-12-10", "+₹226 (+34.4% GMP · +₹4,972/lot)", "MUFG Intime"),
            IpoScheduleItem("tmc-transformers", "TMC Transformers Limited", "2026-12-08T17:00:00+05:30", false, "2026-12-11", "+₹32.5 (+5.1% GMP)", "Exchange Portal"),
            IpoScheduleItem("vishwas-refoils", "Vishwas Refoils (SME)", "2026-12-07T17:00:00+05:30", false, "2026-12-10", "+₹3 (+3.3% GMP)", "MUFG Intime"),
            IpoScheduleItem("monomark-engineering", "Monomark Engineering", null, false, "2026-12-09", "+₹18 (+27.7% GMP · 139.8x)", "Bigshare"),
            IpoScheduleItem("matangi-rubber", "Matangi Rubber Limited", null, true, "2026-12-08", "+₹17 (+9.9% GMP · 218.2x)", "Bigshare"),
            IpoScheduleItem("aj-packaging", "A J Packaging (SME)", null, true, "2026-12-08", "+₹8 (+4.4% GMP · 28.5x)", "MUFG Intime"),
        )

        fun schedule(context: Context) {
            ensureChannel(context)
            val request = PeriodicWorkRequestBuilder<IpoAlertWorker>(30, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
            // Also run an immediate check on launch
            checkAndNotify(context)
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "AllotX IPO Alerts",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Local alerts for IPO closing cutoff, allotment out, and listing day"
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(channel)
            }
        }

        fun checkAndNotify(context: Context) {
            ensureChannel(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val nowIst = ZonedDateTime.now(IST)
            val todayIst = nowIst.toLocalDate()

            WATCHED_IPOS.forEachIndexed { idx, ipo ->
                // 1. Closing Today (< 24h remaining before 5:00 PM IST)
                ipo.closeAtIst?.let { ts ->
                    val closeDt = ZonedDateTime.parse(ts)
                    val remaining = Duration.between(nowIst, closeDt)
                    val hoursLeft = remaining.toHours()
                    val minsLeft = remaining.toMinutes() % 60
                    if (!remaining.isNegative && hoursLeft < 24) {
                        val key = "closing_${ipo.id}_${todayIst}"
                        if (!prefs.getBoolean(key, false)) {
                            send(
                                context,
                                1000 + idx,
                                "IPO Closing Today: ${ipo.name}",
                                "${hoursLeft}h ${minsLeft}m left (5:00 PM IST) · ${ipo.gmpSummary}",
                            )
                            prefs.edit().putBoolean(key, true).apply()
                        }
                    }
                }

                // 2. Allotment Out Now
                if (ipo.allotmentOut) {
                    val key = "allotment_${ipo.id}"
                    if (!prefs.getBoolean(key, false)) {
                        send(
                            context,
                            2000 + idx,
                            "Allotment Out: ${ipo.name}",
                            "Results live on ${ipo.registrar} · ${ipo.gmpSummary}. Tap to verify your saved PANs.",
                        )
                        prefs.edit().putBoolean(key, true).apply()
                    }
                }

                // 3. Listing Day Arrived
                val listDate = runCatching { LocalDate.parse(ipo.listingDateIso) }.getOrNull()
                if (listDate == todayIst) {
                    val key = "listing_${ipo.id}_${todayIst}"
                    if (!prefs.getBoolean(key, false)) {
                        send(
                            context,
                            3000 + idx,
                            "Listing Day Today: ${ipo.name}",
                            "Pre-open starts 9:45 AM IST · ${ipo.gmpSummary}. Tap to open AllotX.",
                        )
                        prefs.edit().putBoolean(key, true).apply()
                    }
                }
            }
        }

        private fun send(context: Context, id: Int, title: String, body: String) {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            NotificationManagerCompat.from(context).notify(id, notif)
        }
    }
}
