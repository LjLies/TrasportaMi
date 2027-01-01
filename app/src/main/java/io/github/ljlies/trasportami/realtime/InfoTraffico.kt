// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.realtime

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import io.github.ljlies.trasportami.transit.TransitDb
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The language chosen in the app, which can differ from the phone's. In the background (news
 * checks, reminders) there's no activity, and AppCompat then reports no choice, so the system's
 * own record (Android 13+) or our copy of it (older) is read instead.
 */
object AppLanguage {
    private const val PREF = "app_language"
    @Volatile private var app: Context? = null

    fun init(context: Context) { app = context.applicationContext ?: context }

    /** The chosen language's tag, "" if the phone's language is followed. */
    fun tag(context: Context? = app): String {
        AppCompatDelegate.getApplicationLocales().toLanguageTags().takeIf { it.isNotEmpty() }?.let { return it }
        context ?: return ""
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags()?.let { return it }
        }
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(PREF, "").orEmpty()
    }

    /** Keeps a copy of the choice for the background on Android before 13 (see [tag]). */
    fun remember(context: Context) {
        val t = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(PREF, t).apply()
    }

    fun locale(context: Context? = app): Locale =
        tag(context).takeIf { it.isNotEmpty() }?.let { Locale.forLanguageTag(it.substringBefore(',')) } ?: Locale.getDefault()

    fun english(): Boolean = locale().language != "it"

    /** [context] with the app's language, for notifications built in the background. */
    fun localized(context: Context): Context {
        val l = tag(context).takeIf { it.isNotEmpty() }?.let { Locale.forLanguageTag(it.substringBefore(',')) } ?: return context
        if (context.resources.configuration.locales[0] == l) return context
        val c = Configuration(context.resources.configuration).apply { setLocale(l) }
        return context.createConfigurationContext(c)
    }
}

/** An article's text: its title and body, and whether it's ATM's English version. */
data class ArticleText(val title: String, val body: String, val english: Boolean)

/**
 * ATM's planned service changes (InfoTraffico): the full list of articles, and each article's
 * text. GiroMilano gives the same articles as line notices at the stops it covers; this is for
 * the rest (metro stations, stops without live data). Plain requests to www.atm.it.
 */
object InfoTraffico {
    const val INDEX_IT = "https://www.atm.it/it/ViaggiaConNoi/InfoTraffico/Pagine/default2.aspx"
    private const val SITE = "https://www.atm.it"

    private val LINK = Regex("""<a\b[^>]*href="([^"]*InfoTraffico/Pag(?:ine|es)/[^"#]+\.aspx)"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val ENGLISH = Regex("""<a\b[^>]*href="([^"]+)"[^>]*>\s*English\s*</a>""", RegexOption.IGNORE_CASE)
    private val SCRIPT = Regex("""<script\b.*?</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val BLOCK = Regex("""<(br|p|li|div|h\d|tr)\b[^>]*>""", RegexOption.IGNORE_CASE)

    private fun absolute(href: String) = (if (href.startsWith("/")) SITE + href else href).replace(" ", "%20")

    /** The articles on an InfoTraffico list page, with the lines named before their colon. */
    fun parseIndex(html: String): List<ServiceChange> = LINK.findAll(html).mapNotNull { m ->
        val href = GiroMilano.decodeEntities(m.groupValues[1])
        if (href.substringAfterLast('/').startsWith("default", ignoreCase = true)) return@mapNotNull null
        val title = GiroMilano.plain(m.groupValues[2]).replace('\n', ' ').trim()
        if (title.isEmpty()) return@mapNotNull null
        val lines = if (':' in title) AtmAlerts.linesIn(title.substringBefore(':')) else emptySet()
        ServiceChange(title, null, absolute(href), lines)
    }.distinctBy { it.url }.toList()

    /**
     * An article page's text: the title and the body, without the page's furniture ("Tag:",
     * the "English" link, share buttons). Null if it isn't an article page.
     */
    fun parseArticle(html: String, english: Boolean = false): ArticleText? {
        val start = html.indexOf("id=\"atm-article-body\"").takeIf { it >= 0 } ?: return null
        val end = html.indexOf("article_link", start).takeIf { it > 0 } ?: html.length
        val section = SCRIPT.replace(html.substring(start, end), "")
        val text = GiroMilano.plain(BLOCK.replace(section.substringAfter('>'), "\n"))
        val all = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // The page's footer ("links open in a new page", share buttons) follows the body
        val lines = all.takeWhile { l -> FOOTER.none { l.startsWith(it) } }
        if (lines.isEmpty()) return null
        val title = lines.first()
        val body = lines.drop(1).filterNot { it == "Tag:" || it.equals("infotraffico", true) || it == "English" || it == "Italiano" }
        return ArticleText(title, body.joinToString("\n"), english)
    }

    private val FOOTER = listOf("I link seguenti", "The following links", "Segnala su", "Bookmarks")

    /**
     * The address of an article's English version, if it has one: its own "English" link, in
     * the article (the site's header has one too, to the English homepage).
     */
    fun englishUrl(html: String): String? {
        val start = html.indexOf("id=\"atm-article-body\"").takeIf { it >= 0 } ?: return null
        val end = html.indexOf("article_link", start).takeIf { it > 0 } ?: html.length
        return ENGLISH.find(html.substring(start, end))?.groupValues?.get(1)?.let { absolute(GiroMilano.decodeEntities(it)) }
    }

    private fun get(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", AtmHomepage.userAgent())
        if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) {
        null
    }

    @Volatile private var index: Pair<Long, List<ServiceChange>>? = null

    /** Every article (cached for [maxAgeMs]: the list changes a few times a day), or null. */
    fun fetchIndex(maxAgeMs: Long = 20 * 60_000L): List<ServiceChange>? {
        index?.let { (t, l) -> if (System.currentTimeMillis() - t < maxAgeMs) return l }
        val list = get(INDEX_IT)?.let { parseIndex(it) }?.takeIf { it.isNotEmpty() } ?: return index?.second
        index = System.currentTimeMillis() to list
        return list
    }

    /** Every article, asked now, or null if the page didn't come whole. */
    fun wholeIndex(): List<ServiceChange>? =
        get(INDEX_IT)?.takeIf { it.contains("</html>", ignoreCase = true) }?.let { parseIndex(it) }?.takeIf { it.isNotEmpty() }
            ?.also { index = System.currentTimeMillis() to it }

    private val articles = ConcurrentHashMap<String, ArticleText>()

    /** An article's text (Italian [url]), in English if wanted and ATM has it; or null. */
    fun article(url: String, english: Boolean = AppLanguage.english()): ArticleText? {
        val key = "$english $url"
        articles[key]?.let { return it }
        val html = get(url) ?: return null
        val it = parseArticle(html) ?: return null
        val out = if (english) englishUrl(html)?.let { get(it) }?.let { parseArticle(it, english = true) } ?: it else it
        articles[key] = out
        return out
    }

    /**
     * The newest articles from the homepage (with their dates) and the full list, as one list:
     * the homepage's first, under the full list's (untruncated) titles.
     */
    fun merge(homepage: List<ServiceChange>?, all: List<ServiceChange>?): List<ServiceChange> {
        val full = all.orEmpty()
        val recent = homepage.orEmpty().map { h -> full.firstOrNull { sameTitle(it.title, h.title) }?.copy(date = h.date) ?: h }
        return (recent + full.filter { f -> recent.none { it.url == f.url || sameTitle(it.title, f.title) } }).distinctBy { it.url }
    }

    /**
     * Whether two titles are the same article's, allowing for ATM retitling it on one side
     * ("Linee 4, 7 e 86: cambia servizio" / "Linea 86: cambia servizio"): the same lines named,
     * or overlapping lines with the same words after the colon.
     */
    fun sameArticle(a: String, b: String): Boolean {
        if (sameTitle(a, b)) return true
        if (':' !in a || ':' !in b) return false
        val la = AtmAlerts.linesIn(a.substringBefore(':'))
        val lb = AtmAlerts.linesIn(b.substringBefore(':'))
        if (la.isEmpty() || lb.isEmpty() || (la intersect lb).isEmpty()) return false
        return la == lb || TransitDb.normalize(a.substringAfter(':')) == TransitDb.normalize(b.substringAfter(':'))
    }

    /** An article's English page (from GiroMilano's link to it), or null. */
    fun englishArticle(url: String): ArticleText? {
        val key = "en-page $url"
        articles[key]?.let { return it }
        return get(url)?.let { parseArticle(it, english = true) }?.also { articles[key] = it }
    }

    /** Whether two titles are the same article's (ignoring case, accents and punctuation). */
    fun sameTitle(a: String, b: String): Boolean {
        val x = TransitDb.normalize(a)
        val y = TransitDb.normalize(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || (minOf(x.length, y.length) >= 12 && (x.contains(y) || y.contains(x))))
    }
}
