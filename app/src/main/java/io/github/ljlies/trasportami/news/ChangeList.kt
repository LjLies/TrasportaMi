// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.news

import android.content.SharedPreferences
import io.github.ljlies.trasportami.realtime.InfoTraffico
import io.github.ljlies.trasportami.realtime.ServiceChange

/**
 * The planned changes on ATM's full list that are new since it was last read, for the user's own
 * lines: its homepage, read at every check, only has the latest few, whichever line they're about.
 *
 * What was on the list before is never told: neither at the first read nor when a line is starred
 * later ("My lines" shows it). So every article is remembered, whatever its lines, and none is
 * forgotten: one missing from a page that came incomplete isn't new when it's back.
 */
class ChangeList(private val prefs: SharedPreferences) {
    private fun id(c: ServiceChange) = id(c.url)
    private fun id(url: String) = url.hashCode().toUInt().toString(16)

    fun due(now: Long): Boolean = now - prefs.getLong(READ_AT, 0) !in 0 until EVERY_MS

    /**
     * What to tell of [list], just read, about [mine]; [told] are the homepage's changes that the
     * user is told about anyway (ATM shortens their titles).
     */
    fun news(list: List<ServiceChange>, mine: Set<String>, told: List<NewsItem>, now: Long): List<ServiceChange> {
        val known = prefs.getStringSet(KNOWN, null)
        // Not read for long (no lines starred for a while, or the phone off): a fresh start
        val quiet = known == null || now - prefs.getLong(READ_AT, 0) > STALE_MS && !prefs.getBoolean(AGAIN, false)
        val news = if (quiet) emptyList() else list.filter { c ->
            id(c) !in known!! && !told(c) && mine.any { c.concerns(it) } &&
                told.none { it.key == c.key || it.kind == NewsItem.Kind.CHANGE && InfoTraffico.sameTitle(it.title, c.title) }
        }
        prefs.edit().putStringSet(KNOWN, known.orEmpty() + list.map(::id)).putLong(READ_AT, now).remove(AGAIN)
            .putStringSet(TOLD, prefs.getStringSet(TOLD, emptySet()).orEmpty() + news.map(::id)).apply()
        return news
    }

    /**
     * Remembers what the user is told about from the homepage: an article can leave its short list
     * and be back when another one goes, or be missing from a page that came incomplete.
     */
    fun tell(changes: List<NewsItem>) {
        val old = prefs.getStringSet(TOLD, emptySet()).orEmpty()
        val ids = changes.filter { it.kind == NewsItem.Kind.CHANGE }.mapNotNull { it.url }.map(::id)
        if (!old.containsAll(ids)) prefs.edit().putStringSet(TOLD, old + ids).apply()
    }

    /** Whether [change] was told before, from the homepage or from the list. */
    fun told(change: ServiceChange): Boolean = id(change) in prefs.getStringSet(TOLD, emptySet()).orEmpty()

    /** The next check reads the list, and tells all that's on it about the user's lines. */
    fun forget() = prefs.edit().putStringSet(KNOWN, emptySet()).remove(TOLD).remove(READ_AT).putBoolean(AGAIN, true).apply()

    private companion object {
        const val KNOWN = "changes_known"
        const val TOLD = "changes_told"
        const val READ_AT = "changes_read_at"
        const val AGAIN = "changes_again"
        const val EVERY_MS = 3 * 60 * 60_000L
        const val STALE_MS = 7 * 24 * 60 * 60_000L
    }
}
