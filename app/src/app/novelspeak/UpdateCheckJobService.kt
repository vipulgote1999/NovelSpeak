package app.novelspeak

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import app.novelspeak.library.LibraryStore
import app.novelspeak.library.NextLinkParser
import app.novelspeak.library.PrefsLibraryStorage
import app.novelspeak.library.SeriesGrouping
import app.novelspeak.library.UpdateChecks
import java.net.HttpURLConnection
import java.net.URL

/**
 * Periodic web-novel update checks (opt-in, default off).
 *
 * Scheduled by [UpdateChecker] as a 12-hour periodic job constrained to unmetered networks;
 * the job is not persisted across reboot (no BOOT permission) and is re-scheduled from
 * `NovelSpeakApp.onCreate` while the preference stays on. Each run checks at most
 * [MAX_SERIES] followed series: fetch the latest read chapter page (bounded), follow its
 * next-chapter chain (≤ [UpdateChecks.MAX_CHAIN_STEPS] fetches), and notify once per
 * series+first-new-url signature. Playback and foreground use are untouched.
 */
class UpdateCheckJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        Thread({
            try {
                runChecks()
            } catch (t: Throwable) {
                DiagLog.exception(this, "update check run failed", t)
            }
            jobFinished(params, false)
        }, "ns-update-check").start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true

    private fun runChecks() {
        val app = applicationContext as NovelSpeakApp
        val prefs = app.prefs
        if (!prefs.updateCheckEnabled) return
        val entries = try {
            LibraryStore(PrefsLibraryStorage(this)).listEntries()
        } catch (t: Throwable) {
            DiagLog.exception(this, "update check library read failed", t)
            emptyList()
        }
        val groups = SeriesGrouping.group(entries).take(MAX_SERIES)
        val notified = prefs.updateNotified.toMutableSet()
        var posted = 0
        for (group in groups) {
            if (posted >= MAX_NOTIFICATIONS) break
            val latest = group.latest
            val firstHtml = fetchText(latest.url) ?: continue
            val firstNext = NextLinkParser.findNextUrl(firstHtml, latest.url) ?: continue
            val urls = UpdateChecks.newChapterUrls(firstNext) { url ->
                fetchText(url)?.let { NextLinkParser.findNextUrl(it, url) }
            }
            if (urls.isEmpty()) continue
            val signature = UpdateChecks.signature(group.site + "|" + group.baseTitle, urls.first())
            if (!UpdateChecks.shouldNotify(signature, notified)) continue
            notified.add(signature)
            notifyNewChapters(group.baseTitle.ifBlank { group.latest.title }, urls.size)
            posted++
        }
        prefs.updateNotified = notified.toList().takeLast(MAX_STORED_SIGNATURES).toSet()
        prefs.updateLastCheckSec = (System.currentTimeMillis() / 1000).toInt()
        DiagLog.line(this, "update check done series=${groups.size} notified=$posted")
    }

    /** Bounded foreground GET for one chapter page; null on any failure or oversize. */
    private fun fetchText(urlText: String): String? {
        return try {
            val connection = (URL(urlText).openConnection() as? HttpURLConnection) ?: return null
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "NovelSpeak/1.8 (Android feed reader)")
            connection.setRequestProperty("Accept", "text/html,*/*")
            if (connection.responseCode !in 200..299) return null
            val protocol = connection.url.protocol
            if (protocol != "http" && protocol != "https") return null
            val out = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_PAGE_BYTES) return null
                    out.write(buffer, 0, n)
                }
            }
            String(out.toByteArray(), Charsets.UTF_8)
        } catch (t: Throwable) {
            null
        }
    }

    private fun notifyNewChapters(seriesTitle: String, newCount: Int) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "New chapters", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "New chapters in followed series" }
            )
        }
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, LibraryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (newCount == 1) "1 new chapter" else "$newCount new chapters"
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(seriesTitle)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(NOTIF_ID_BASE + postedOffset(), notification)
        } catch (t: Throwable) {
            DiagLog.exception(this, "update notification failed", t)
        }
    }

    /** Distinct notification ids per series without unbounded growth in one run. */
    private var notifySeq = 0
    private fun postedOffset(): Int = (notifySeq++ and 0xFF)

    companion object {
        const val CHANNEL_ID = "novelspeak.updates"
        private const val NOTIF_ID_BASE = 8000
        private const val MAX_SERIES = 10
        private const val MAX_NOTIFICATIONS = 5
        private const val MAX_STORED_SIGNATURES = 200
        private const val MAX_PAGE_BYTES = 1_100_000
    }
}

/** Scheduling facade for [UpdateCheckJobService] (framework JobScheduler, no WorkManager). */
object UpdateChecker {

    private const val JOB_ID = 41
    private const val INTERVAL_MS = 12L * 60L * 60L * 1000L

    fun schedule(ctx: Context) {
        try {
            val scheduler = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val info = JobInfo.Builder(JOB_ID, ComponentName(ctx, UpdateCheckJobService::class.java))
                .setPeriodic(INTERVAL_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .build()
            scheduler.schedule(info)
        } catch (t: Throwable) {
            DiagLog.exception(ctx, "update check schedule failed", t)
        }
    }

    fun cancel(ctx: Context) {
        try {
            (ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(JOB_ID)
        } catch (t: Throwable) {
            DiagLog.exception(ctx, "update check cancel failed", t)
        }
    }
}
