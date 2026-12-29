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
import io.github.ljlies.trasportami.realtime.MetroStatus
import io.github.ljlies.trasportami.realtime.AtmHomepage
import io.github.ljlies.trasportami.realtime.ServiceChange
import io.github.ljlies.trasportami.realtime.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** A notice worth telling the user about, with a key to tell it from ones already told. */
data class NewsItem(
    val key: String,
    val text: String,
    val onWatchedLine: Boolean,
    val url: String? = null,
    val kind: Kind = Kind.BOARD,
    /** The article's own title, for opening it in the app. */
    val title: String = "",
    /** ATM's introduction to the list a board notice is in, and the notice as told under it. */
    val intro: String? = null,
    val textUnderIntro: String = text,
) {
    enum class Kind {
        METRO, CHANGE, BOARD,

        /** Trenord: a line not running normally, or a strike: one notification each. */
        TRAIN,

        /** Trenord's other notices (works, timetable changes): one notification for all. */
        TRAIN_NOTICE,
    }
}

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

    /**
     * Whether a closed line is just the nightly closure: between midnight and 06:30 in Milan,
     * ATM says "Chiusa" with no explanation, while a real closure comes with a message giving
     * the reason. A message about other lines only doesn't explain this one. If a line is still
     * closed at 06:30, that is told then.
     */
    fun routineClosure(line: String, text: String, message: String?, now: java.time.ZonedDateTime): Boolean {
        val night = now.withZoneSameInstant(java.time.ZoneId.of("Europe/Rome")).toLocalTime() < java.time.LocalTime.of(6, 30)
        if (!night || !MetroStatus.closed(text)) return false
        val named = message?.let { m -> Regex("""\bM[1-5]\b""", RegexOption.IGNORE_CASE).findAll(m).map { it.value.uppercase() }.toSet() }
        return message.isNullOrBlank() || (named!!.isNotEmpty() && line.uppercase() !in named)
    }

    fun relevant(
        mode: String,
        watched: Set<String>,
        metro: MetroReport?,
        changes: List<ServiceChange>?,
        board: AlertBoard?,
        favorites: Set<String> = emptySet(),
        now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
    ): List<NewsItem> {
        val m = normalize(mode)
        // The user's lines: travelled on or followed (told as "on your line"), or starred
        val mine = watched + favorites
        val out = mutableListOf<NewsItem>()
        for (l in metro?.lines.orEmpty()) for (d in l.directions) {
            if (d.severity == Severity.OK || routineClosure(l.line, d.text, metro?.message, now)) continue
            val onWatched = l.line in watched
            if (m == "off" && l.line !in mine) continue
            out += NewsItem("metro:${l.line}:${d.label}:${d.text}", "Ⓜ️ ${l.line}${if (d.label.isEmpty()) "" else " → " + d.label}: ${d.text}" +
                (metro?.message?.let { "\n$it" } ?: ""), onWatched, kind = NewsItem.Kind.METRO)
        }
        for (c in changes.orEmpty()) {
            if (m == "off" && mine.none { c.concerns(it) }) continue
            out += item(c, watched)
        }
        val metroNotices = board?.metro.orEmpty()
        for (item in board?.items.orEmpty()) {
            // Told with the notices it introduces, never by itself
            if (item.isIntro) continue
            val onWatched = item.lines.any { it in watched }
            // "Important" also has the board's notices on how the metro runs (closures often
            // come there before the status table has them)
            val wanted = item.lines.any { it in mine } || m == "all" || (m == "board" && !item.isParking) ||
                (m == "important" && item in metroNotices)
            if (!wanted) continue
            out += NewsItem("alert:${item.key}", item.text, onWatched, intro = item.intro, textUnderIntro = item.textUnderIntro)
        }
        return out
    }

    fun item(c: ServiceChange, watched: Set<String>) =
        NewsItem(c.key, "📅 " + c.text, watched.any { c.concerns(it) }, c.url, NewsItem.Kind.CHANGE, c.title)

    /**
     * The [seen] keys whose source couldn't be read this time. The homepage can also come without
     * the status table or the planned changes in it (a maintenance page, say): ATM always lists
     * some of both, so that isn't them being over.
     */
    fun unread(
        seen: Set<String>,
        home: io.github.ljlies.trasportami.realtime.AtmHomepageData?,
        board: AlertBoard?,
        trenord: io.github.ljlies.trasportami.realtime.TrenordReport?,
    ): List<String> = seen.filter { k ->
        (home?.metro == null && k.startsWith("metro:")) || (home?.changes.isNullOrEmpty() && k.startsWith("change:")) ||
            (board == null && k.startsWith("alert:")) || (trenord == null && k.startsWith("trenord:"))
    }

    /** The notices as one text, those of the same list together under its introduction. */
    fun text(items: List<NewsItem>): String = items.groupBy { it.intro ?: it.key }.values.joinToString("\n\n") { group ->
        (listOfNotNull(group.first().intro) + group.map { it.textUnderIntro }).joinToString("\n")
    }
}

/**
 * What's in Trenord's news, for the user's choice of [mode] (set apart from ATM's: some only take
 * the metro, some only the train) and their lines:
 *  - "off": only what concerns the user's train lines (starred, travelled on or followed);
 *  - "important": also any line not running normally, and strikes;
 *  - "all": also every other notice (works, timetable changes, replacement buses).
 * Beyond the user's lines, only the lines calling in Milan ([milanLines]): news from the
 * Valtellina or Mantua are for those who star those lines. The user's lines get all their news,
 * wherever the trouble is: works at Varese still concern a starred S5.
 */
object TrenordCheck {
    val MODES = listOf("off", "important", "all")

    fun normalize(mode: String): String = mode.takeIf { it in MODES } ?: "off"

    fun relevant(
        mode: String,
        watched: Set<String>,
        report: io.github.ljlies.trasportami.realtime.TrenordReport?,
        milanLines: Set<String>,
        favorites: Set<String> = emptySet(),
    ): List<NewsItem> {
        val m = normalize(mode)
        val mine = (watched + favorites).map { it.uppercase() }.toSet()
        return report?.notices.orEmpty().mapNotNull { n ->
            val ours = n.lines.filter { it in mine }
            val important = n.disruption || n.strike
            val wanted = ours.isNotEmpty() ||
                m != "off" && (important || m == "all") && io.github.ljlies.trasportami.realtime.TrenordNews.inMilanArea(n, milanLines)
            if (!wanted) return@mapNotNull null
            NewsItem(
                n.key, "🚆 ${label(n, ours, report)}\n${n.text}", n.lines.any { l -> watched.any { it.equals(l, ignoreCase = true) } },
                n.link, if (important) NewsItem.Kind.TRAIN else NewsItem.Kind.TRAIN_NOTICE,
            )
        }
    }

    /**
     * What a notice is about, in a few words: the user's lines among its own, else its lines,
     * else (when there are many) its corridors ("Treviglio-Milano-Varese"), else its lines if
     * not too many, else Trenord (the whole network).
     */
    fun label(n: io.github.ljlies.trasportami.realtime.TrenordNotice, ours: List<String>, report: io.github.ljlies.trasportami.realtime.TrenordReport?): String {
        val order = io.github.ljlies.trasportami.transit.TransitDb.Companion::lineOrder
        if (ours.isNotEmpty()) return ours.sortedBy(order).joinToString(", ")
        if (n.lines.size <= 5) return n.lines.sortedBy(order).joinToString(", ")
        if (n.corridors.size <= 2) n.corridors.mapNotNull { report?.corridorNames?.get(it) }
            .joinToString(" · ") { io.github.ljlies.trasportami.nearby.Departures.titleCase(it) }.takeIf { it.isNotEmpty() }?.let { return it }
        if (n.lines.size <= 10) return n.lines.sortedBy(order).joinToString(", ")
        return "Trenord"
    }
}

/**
 * Checks ATM's and Trenord's news in the background: every 15 minutes or so (settable) when the user asked for
 * news, every 2 minutes or so while a journey or a followed departure is on (for its lines).
 * Android may stretch the intervals while the phone is idle (Doze).
 * Platform JobScheduler only: no push service is involved.
 */
class NewsJob : JobService() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(io.github.ljlies.trasportami.realtime.AppLanguage.localized(base))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO +
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> recordError(this, e) })

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            try {
                check(this@NewsJob, quickWanted = params.jobId == ID_SOON)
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

        fun clearError(context: Context) {
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("news_error").apply()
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
            val anyNews = NewsCheck.normalize(s.newsMode) != "off" || TrenordCheck.normalize(s.trenordNewsMode) != "off" || s.favoriteLines.isNotEmpty()
            if (anyNews && notificationsOn(context)) {
                val period = s.newsInterval.coerceAtLeast(15) * 60_000L
                if (js.getPendingJob(ID_PERIODIC)?.intervalMillis != period) js.schedule(
                    JobInfo.Builder(ID_PERIODIC, service)
                        .setPeriodic(period, minOf(period / 3, 10 * 60_000L))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true).build(),
                )
            } else js.cancel(ID_PERIODIC)
        }

        /**
         * Watch [line] (a followed departure's) for news until [untilMs]. Following a line means
         * the user is moving to it: it replaces whatever was watched before.
         */
        fun watch(context: Context, line: String, untilMs: Long) {
            val s = Settings(context)
            s.watchLines = setOf(line)
            s.watchUntil = untilMs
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

        /**
         * The emoji ATM starts its board notices with, as met over time: Diagnostics lists them,
         * to tell which ones the app has no icon for yet.
         */
        fun recordEmoji(context: Context, board: io.github.ljlies.trasportami.realtime.AlertBoard) {
            val seen = board.items.mapNotNull { i ->
                if (i.original.startsWith(AtmAlerts.DEFAULT_EMOJI)) AtmAlerts.DEFAULT_EMOJI else AtmAlerts.leadingEmoji(i.original)
            }.toSet()
            if (seen.isEmpty()) return
            val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val old = prefs.getStringSet("board_emoji_seen", emptySet()).orEmpty()
            if (!old.containsAll(seen)) prefs.edit().putStringSet("board_emoji_seen", old + seen).apply()
        }

        fun emojiSeen(context: Context): Set<String> =
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).getStringSet("board_emoji_seen", emptySet()).orEmpty()

        /**
         * One check: fetch, compare with what was already told, notify what's new. A [quick]
         * one (every couple of minutes, for the watched lines) only asks what changes by the
         * minute: the notice board, and the metro status if a watched line is a metro line.
         */
        fun check(context: Context, quickWanted: Boolean = false) {
            val s = Settings(context)
            val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            // The regular, full check still happens at its interval (the 2-minute checks take
            // its place when no regular checks are scheduled, i.e. "only my lines")
            val now = System.currentTimeMillis()
            val quick = quickWanted && now - prefs.getLong("news_full_at", 0) < s.newsInterval.coerceAtLeast(15) * 60_000L
            if (!quick) prefs.edit().putLong("news_full_at", now).apply()
            val watched = watching(s)
            val favorites = s.favoriteLines
            val mode = NewsCheck.normalize(s.newsMode)
            val trainMode = TrenordCheck.normalize(s.trenordNewsMode)
            if (mode == "off" && trainMode == "off" && watched.isEmpty() && favorites.isEmpty()) return
            // Nothing could be told: don't spend data and battery
            if (!notificationsOn(context)) return
            // Each source only when something of it is wanted
            val isTrain = io.github.ljlies.trasportami.realtime.TrenordNews::isLine
            val mine = watched + favorites
            val wantsAtm = mode != "off" || mine.any { !isTrain(it) }
            val wantsTrenord = (trainMode != "off" || mine.any(isTrain)) && (!quick || watched.any(isTrain))
            val needsHome = wantsAtm && (!quick || watched.any { it.matches(Regex("M[1-5]")) })
            val home = if (needsHome) AtmHomepage.fetch(0) else null
            // Small; "important" looks in it for the metro too
            val wantsBoard = wantsAtm && (!quick || watched.any { !isTrain(it) })
            val board = if (wantsBoard) AtmAlerts.fetch(0) else null
            val trenord = if (wantsTrenord) io.github.ljlies.trasportami.realtime.TrenordNews.fetch(0, context.cacheDir) else null
            // ATM's full list of planned changes now and then, for the user's lines only
            val list = ChangeList(prefs)
            val wantsList = !quick && mine.any { !isTrain(it) } && list.due(now)
            val allChanges = if (wantsList) io.github.ljlies.trasportami.realtime.InfoTraffico.wholeIndex() else null
            board?.let {
                recordEmoji(context, it)
                try {
                    io.github.ljlies.trasportami.diag.BoardLog(context).add(it, io.github.ljlies.trasportami.realtime.AppLanguage.english())
                } catch (e: Exception) {
                    recordError(context, e)
                }
            }
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(
                "news_last",
                "${java.time.LocalDateTime.now().withNano(0)}${if (quick) " (quick, ${watched.sorted().joinToString(" ")})" else ""}: " +
                    (if (needsHome) "homepage ${AtmHomepage.lastOutcome}" else "homepage not needed") +
                    (home?.let { " (${it.metro?.lines?.size ?: 0} metro lines, ${it.changes.size} planned changes)" } ?: "") +
                    (if (wantsBoard) "; board ${AtmAlerts.lastOutcome}" + (board?.let { " (${it.items.size} notices)" } ?: "") else "") +
                    (if (wantsList) "; change list ${allChanges?.let { "read (${it.size} changes)" } ?: "not read"}" else "") +
                    if (wantsTrenord) "; Trenord ${io.github.ljlies.trasportami.realtime.TrenordNews.lastOutcome}" +
                        (trenord?.let { " (${it.notices.size} notices)" } ?: "") else "",
            ).apply()
            if (home == null && board == null && trenord == null && allChanges == null) return
            val milan = if (trenord != null) io.github.ljlies.trasportami.transit.TransitDb.get(context).trenordMilanLines else emptySet()
            // A quick check only speaks for the watched lines; the rest waits for the regular one
            val current = ((if (home != null || board != null) NewsCheck.relevant(mode, watched, home?.metro, home?.changes, board, favorites) else emptyList()) +
                TrenordCheck.relevant(trainMode, watched, trenord, milan, favorites))
                .filter { !quick || it.onWatchedLine }
            val toldBefore = home?.changes.orEmpty().filter { list.told(it) }.map { it.key }.toSet()
            list.tell(current)
            val items = current + allChanges?.let { list.news(it, mine, current, now) }.orEmpty().map { NewsCheck.item(it, watched) }
            val seen = s.newsSeen + toldBefore
            // Only current items are remembered, so a notice that comes back is told again.
            // A source that failed this time keeps its items, so they aren't told again later.
            val kept = if (quick) seen.toList() else NewsCheck.unread(seen, home, board, trenord)
            s.newsSeen = items.map { it.key }.toSet() + kept
            val fresh = items.filter { it.key !in seen }
            // The board: one notification showing it as it is now (see showBoard)
            if (board != null) {
                val onBoard = items.filter { it.kind == NewsItem.Kind.BOARD }
                val onLine = onBoard.filter { it.onWatchedLine }
                showBoard(context, 4201, CHANNEL_LINE, context.getString(R.string.news_on_your_line, watched.sorted().joinToString(", ")), onLine, seen)
                // A quick check only knows about the watched lines: the rest stays as it was
                if (!quick) showBoard(context, 4202, CHANNEL, null, onBoard - onLine.toSet(), seen)
            }
            // Trenord's notices likewise: one notification with them all
            if (trenord != null) {
                val notices = items.filter { it.kind == NewsItem.Kind.TRAIN_NOTICE }
                val onLine = notices.filter { it.onWatchedLine }
                showBoard(context, 4203, CHANNEL_LINE, context.getString(R.string.news_on_your_line, watched.sorted().joinToString(", ")), onLine, seen, trains = true)
                if (!quick) showBoard(context, 4204, CHANNEL, null, notices - onLine.toSet(), seen, trains = true)
            }
            if (fresh.isEmpty()) return
            // Metro disruptions and planned changes: one notification each (grouped), so each
            // can be opened on its own. The board's notices change often: one for all of them.
            val single = fresh.filter { it.kind != NewsItem.Kind.BOARD && it.kind != NewsItem.Kind.TRAIN_NOTICE }
            for (item in single) {
                // A planned change gets its article's text: the homepage only has a shortened title
                val article = if (item.kind == NewsItem.Kind.CHANGE && item.url != null)
                    io.github.ljlies.trasportami.realtime.InfoTraffico.article(item.url) else null
                val told = if (article == null) item
                else item.copy(text = "📅 ${article.title}\n${article.body}", title = article.title)
                notifyOne(context, if (item.onWatchedLine) CHANNEL_LINE else CHANNEL, told)
            }
            if (single.size > 1) notifySummary(context, single)
        }

        /** Forgets what was told, so that the next check tells everything current again. */
        fun forgetTold(context: Context) {
            Settings(context).newsSeen = emptySet()
            ChangeList(context.getSharedPreferences("settings", Context.MODE_PRIVATE)).forget()
            // The boards too: showBoard passes over one that's the same as it last showed
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().apply {
                for (id in 4201..4204) remove("board_shown_$id")
            }.apply()
        }

        /**
         * The board's notices for the user, as one notification showing the board as it is now
         * (new ones first). Something new: it alerts. Only some gone: it's updated silently, if
         * it's still showing (dismissed, it stays dismissed). Nothing left: it goes away.
         */
        internal fun showBoard(context: Context, id: Int, channel: String, title: String?, items: List<NewsItem>, seen: Set<String>, trains: Boolean = false) {
            val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val shownKey = "board_shown_$id"
            val shown = prefs.getStringSet(shownKey, emptySet()) ?: emptySet()
            val keys = items.map { it.key }.toSet()
            val nm = NotificationManagerCompat.from(context)
            if (items.isEmpty()) {
                nm.cancel(id)
                prefs.edit().remove(shownKey).apply()
                return
            }
            if (keys == shown) return
            val hasNew = items.any { it.key !in seen }
            val showing = try {
                context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == id }
            } catch (e: Exception) {
                false
            }
            if (!hasNew && !showing) {
                prefs.edit().putStringSet(shownKey, keys).apply()
                return
            }
            val sorted = items.sortedBy { if (it.key in seen) 1 else 0 }
            notify(
                context, id, channel,
                title ?: context.resources.getQuantityString(if (trains) R.plurals.news_trenord_title else R.plurals.news_board_title, items.size, items.size),
                sorted, silent = !hasNew, trains = trains,
            )
            prefs.edit().putStringSet(shownKey, keys).apply()
        }

        private const val GROUP = "atm_news"

        /** The "My lines" action of news notifications: starred and watched lines are there. */
        private fun NotificationCompat.Builder.settingsAction(context: Context): NotificationCompat.Builder = addAction(
            0, context.getString(R.string.tab_lines),
            PendingIntent.getActivity(
                context, 4298,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_LINES, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )

        /** One metro disruption or planned change; a planned change opens its article in the app. */
        private fun notifyOne(context: Context, channel: String, item: NewsItem) {
            val id = 4300 + (item.key.hashCode() and 0x3FF)
            val target = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            // Trenord's: its news in the app (the link is a PDF); ATM's articles: the article
            if (item.kind == NewsItem.Kind.TRAIN) target.putExtra(MainActivity.EXTRA_TRENORD, true)
            else if (item.url != null) target.putExtra(MainActivity.EXTRA_NOTICE_URL, item.url).putExtra(MainActivity.EXTRA_NOTICE_TITLE, item.title)
            val open = PendingIntent.getActivity(context, id, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val first = item.text.lineSequence().first()
            val rest = item.text.lineSequence().drop(1).joinToString("\n").trim()
            val n = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification))
                .setContentTitle(first)
                .setContentText(rest.ifEmpty {
                    context.getString(when (item.kind) {
                        NewsItem.Kind.CHANGE -> R.string.news_change_tap
                        NewsItem.Kind.TRAIN -> R.string.news_trenord_tap
                        else -> R.string.news_metro_tap
                    })
                })
                // Expanded: as much of the text as fits (Android shows about ten lines)
                .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(first).bigText(rest.take(1200).ifEmpty { null }))
                .setGroup(GROUP)
                .setContentIntent(open)
                .settingsAction(context)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(id, n)
            } catch (e: SecurityException) {
            }
        }

        /** The group's summary, for when several arrive together. */
        private fun notifySummary(context: Context, items: List<NewsItem>) {
            val open = PendingIntent.getActivity(
                context, 4299, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
            )
            val title = context.resources.getQuantityString(R.plurals.news_summary_title, items.size, items.size)
            val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
            for (i in items) style.addLine(i.text.lineSequence().first())
            val n = NotificationCompat.Builder(context, if (items.any { it.onWatchedLine }) CHANNEL_LINE else CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification))
                .setContentTitle(title)
                .setStyle(style)
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                .setContentIntent(open)
                .settingsAction(context)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(4299, n)
            } catch (e: SecurityException) {
            }
        }

        private fun notify(context: Context, id: Int, channel: String, title: String, items: List<NewsItem>, silent: Boolean = false, trains: Boolean = false) {
            // Android shows only so many lines: a tap shows the whole board in the app
            val open = PendingIntent.getActivity(
                context, id,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(if (trains) MainActivity.EXTRA_TRENORD else MainActivity.EXTRA_BOARD, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val text = NewsCheck.text(items)
            val n = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification))
                .setContentTitle(title)
                .setContentText(items.first().text.lineSequence().first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(text).setSummaryText(context.getString(if (trains) R.string.news_trenord_tap else R.string.news_board_tap)))
                // Something new sounds even if the notification is still showing
                .setOnlyAlertOnce(silent)
                .setSilent(silent)
                .setContentIntent(open)
                .settingsAction(context)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(id, n)
            } catch (e: SecurityException) {
            }
        }
    }
}
