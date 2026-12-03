// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.news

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
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.ljlies.trasportami.MainActivity
import io.github.ljlies.trasportami.R
import io.github.ljlies.trasportami.Settings
import io.github.ljlies.trasportami.realtime.AlertBoard
import io.github.ljlies.trasportami.realtime.AtmAlerts
import io.github.ljlies.trasportami.realtime.MetroReport
import io.github.ljlies.trasportami.realtime.AtmHomepage
import io.github.ljlies.trasportami.realtime.ServiceChange
import io.github.ljlies.trasportami.realtime.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** A notice worth telling the user about, with a key to tell it from ones already told. */
data class NewsItem(val key: String, val text: String, val onWatchedLine: Boolean, val url: String? = null)

/**
 * What's on ATM's metro status, planned changes and notice board, for the user's choice of
 * [mode] and the lines they're travelling on or following ([watched]):
 *  - "off": only what concerns the watched lines;
 *  - "important": metro disruptions and planned changes (strikes, diversions…);
 *  - "board": that, plus the notice board without car parks;
 *  - "all": that, plus the whole notice board.
 * The watched lines always get their metro status, planned changes and board notices.
 */
object NewsCheck {
    val MODES = listOf("off", "important", "board", "all")

    /** Older versions' "metro" is now "important". */
    fun normalize(mode: String): String = if (mode == "metro") "important" else mode.takeIf { it in MODES } ?: "important"

    fun relevant(
        mode: String,
        watched: Set<String>,
        metro: MetroReport?,
        changes: List<ServiceChange>?,
        board: AlertBoard?,
    ): List<NewsItem> {
        val m = normalize(mode)
        val out = mutableListOf<NewsItem>()
        for (l in metro?.lines.orEmpty()) for (d in l.directions) {
            if (d.severity == Severity.OK) continue
            val onWatched = l.line in watched
            if (m == "off" && !onWatched) continue
            out += NewsItem("metro:${l.line}:${d.label}:${d.text}", "${l.line}${if (d.label.isEmpty()) "" else " → " + d.label}: ${d.text}" +
                (metro?.message?.let { "\n$it" } ?: ""), onWatched)
        }
        for (c in changes.orEmpty()) {
            val onWatched = watched.any { c.concerns(it) }
            if (m == "off" && !onWatched) continue
            out += NewsItem(c.key, c.text, onWatched, c.url)
        }
        for (item in board?.items.orEmpty()) {
            val onWatched = item.lines.any { it in watched }
            val wanted = onWatched || m == "all" || (m == "board" && !item.isParking)
            if (!wanted) continue
            out += NewsItem("alert:${item.key}", item.text, onWatched)
        }
        return out
    }
}

/**
 * Checks ATM's news in the background: every 15 minutes or so (settable) when the user asked for
 * news, every 2 minutes or so while a journey or a followed departure is on (for its lines).
 * Android may stretch the intervals while the phone is idle (Doze).
 * Platform JobScheduler only: no push service is involved.
 */
class NewsJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO +
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> recordError(this, e) })

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            try {
                check(this@NewsJob)
            } catch (e: Throwable) {
                recordError(this@NewsJob, e)
            } finally {
                try { jobFinished(params, false) } catch (e: Throwable) { recordError(this@NewsJob, e) }
                schedule(this@NewsJob)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val ID_PERIODIC = 4101
        private const val ID_SOON = 4102
        private const val CHANNEL = "news"
        private const val CHANNEL_LINE = "news_line"

        fun watching(s: Settings): Set<String> =
            if (System.currentTimeMillis() < s.watchUntil) s.watchLines else emptySet()

        /** Remembers what went wrong in the background, for the Diagnostics screen. */
        fun recordError(context: Context, e: Throwable) {
            try {
                context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                    .putString("news_error", "${java.time.Instant.now()}: ${e.stackTraceToString().take(1500)}").apply()
            } catch (_: Throwable) {
            }
        }

        fun lastError(context: Context): String? =
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("news_error", null)

        /**
         * Sets the checks up (or down) according to the settings and what's being watched. Never
         * throws: a problem here must not take the app down (it's called at every start).
         */
        fun schedule(context: Context) = try {
            scheduleUnsafe(context)
        } catch (e: Throwable) {
            recordError(context, e)
        }

        private fun scheduleUnsafe(context: Context) {
            val s = Settings(context)
            val js = context.getSystemService(JobScheduler::class.java)
            val service = ComponentName(context, NewsJob::class.java)
            if (watching(s).isNotEmpty()) {
                js.schedule(
                    JobInfo.Builder(ID_SOON, service)
                        .setMinimumLatency(2 * 60_000L).setOverrideDeadline(3 * 60_000L)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
                )
            } else js.cancel(ID_SOON)
            if (NewsCheck.normalize(s.newsMode) != "off" && notificationsOn(context)) {
                val period = s.newsInterval.coerceAtLeast(15) * 60_000L
                if (js.getPendingJob(ID_PERIODIC)?.intervalMillis != period) js.schedule(
                    JobInfo.Builder(ID_PERIODIC, service)
                        .setPeriodic(period, minOf(period / 3, 10 * 60_000L))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true).build(),
                )
            } else js.cancel(ID_PERIODIC)
        }

        /** Watch [line] (a followed departure's) for news until [untilMs]. */
        fun watch(context: Context, line: String, untilMs: Long) {
            val s = Settings(context)
            val current = watching(s)
            s.watchLines = current + line
            s.watchUntil = maxOf(untilMs, if (current.isEmpty()) 0 else s.watchUntil)
            schedule(context)
        }

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.channel_news), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.channel_news_desc) },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_LINE, context.getString(R.string.channel_news_line), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_news_line_desc) },
            )
        }

        private fun notificationsOn(context: Context) = NotificationManagerCompat.from(context).areNotificationsEnabled()

        /** What the sources answered at the last check, for the Diagnostics screen. */
        fun lastCheck(context: Context): String? =
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("news_last", null)

        /** One check: fetch, compare with what was already told, notify what's new. */
        fun check(context: Context) {
            val s = Settings(context)
            val watched = watching(s)
            val mode = NewsCheck.normalize(s.newsMode)
            if (mode == "off" && watched.isEmpty()) return
            // Nothing could be told: don't spend data and battery
            if (!notificationsOn(context)) return
            val home = AtmHomepage.fetch(0)
            val wantsBoard = mode == "board" || mode == "all" || watched.isNotEmpty()
            val board = if (wantsBoard) AtmAlerts.fetch(0) else null
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(
                "news_last",
                "${java.time.LocalDateTime.now().withNano(0)}: homepage ${AtmHomepage.lastOutcome}" +
                    (home?.let { " (${it.metro?.lines?.size ?: 0} metro lines, ${it.changes.size} planned changes)" } ?: "") +
                    if (wantsBoard) "; board ${AtmAlerts.lastOutcome}" + (board?.let { " (${it.items.size} notices)" } ?: "") else "",
            ).apply()
            if (home == null && board == null) return
            val items = NewsCheck.relevant(mode, watched, home?.metro, home?.changes, board)
            val seen = s.newsSeen
            // Only current items are remembered, so a notice that comes back is told again.
            // A source that failed this time keeps its items, so they aren't told again later.
            val kept = seen.filter { k ->
                (home == null && (k.startsWith("metro:") || k.startsWith("change:"))) || (board == null && k.startsWith("alert:"))
            }
            s.newsSeen = items.map { it.key }.toSet() + kept
            val fresh = items.filter { it.key !in seen }
            if (fresh.isEmpty()) return
            val onLine = fresh.filter { it.onWatchedLine }
            val other = fresh - onLine.toSet()
            if (onLine.isNotEmpty()) notify(context, 4201, CHANNEL_LINE,
                context.getString(R.string.news_on_your_line, watched.sorted().joinToString(", ")), onLine)
            if (other.isNotEmpty()) notify(context, 4202, CHANNEL,
                context.resources.getQuantityString(R.plurals.news_title, other.size, other.size), other)
        }

        private fun notify(context: Context, id: Int, channel: String, title: String, items: List<NewsItem>) {
            // A single planned change opens its page on ATM's website; anything else, the app
            val target = items.singleOrNull()?.url?.let { Intent(Intent.ACTION_VIEW, android.net.Uri.parse(it)) }
                ?: Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val open = PendingIntent.getActivity(context, id, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = items.joinToString("\n\n") { it.text }
            val n = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification))
                .setContentTitle(title)
                .setContentText(items.first().text.lineSequence().first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(id, n)
            } catch (e: SecurityException) {
            }
        }
    }
}
