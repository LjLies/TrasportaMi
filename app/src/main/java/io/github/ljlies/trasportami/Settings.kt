// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Context
import android.content.SharedPreferences
import io.github.ljlies.trasportami.ticket.JourneyClock
import org.json.JSONObject

/** User settings, in SharedPreferences. */
class Settings(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var reminderEnabled: Boolean
        get() = prefs.getBoolean("reminder_enabled", true)
        set(v) = prefs.edit().putBoolean("reminder_enabled", v).apply()

    var reminderMinutes: Int
        get() = prefs.getInt("reminder_minutes", 10)
        set(v) = prefs.edit().putInt("reminder_minutes", v).apply()

    /** Ongoing notification counting down to the end of the journey. */
    var countdownNotification: Boolean
        get() = prefs.getBoolean("countdown_notification", true)
        set(v) = prefs.edit().putBoolean("countdown_notification", v).apply()

    /** Validity of an ordinary ticket in minutes, until product types are decoded. */
    var validityMinutes: Int
        get() = prefs.getInt("validity_minutes", JourneyClock.DEFAULT_VALIDITY)
        set(v) = prefs.edit().putInt("validity_minutes", v).apply()

    /** Ask to name stations the app doesn't know yet. */
    var askStationNames: Boolean
        get() = prefs.getBoolean("ask_station_names", true)
        set(v) = prefs.edit().putBoolean("ask_station_names", v).apply()

    /** Codes already asked about (answered or skipped), so a scan doesn't ask again. */
    var askedCodes: Set<String>
        get() = prefs.getStringSet("asked_codes", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("asked_codes", v).apply()

    /** Names the user gave to codes: "tap:30" -> "Domodossola". */
    var userNames: Map<String, String>
        get() {
            val o = JSONObject(prefs.getString("user_names", "{}") ?: "{}")
            return o.keys().asSequence().associateWith { o.getString(it) }
        }
        set(v) = prefs.edit().putString("user_names", JSONObject(v).toString()).apply()

    /** Diagnostics: a file of ticket scans says where each was made. */
    var shareScanLocations: Boolean
        get() = prefs.getBoolean("share_scan_locations", false)
        set(v) = prefs.edit().putBoolean("share_scan_locations", v).apply()

    /** Diagnostics: the report has the stop tested and the lines watched. */
    var shareStopsAndLines: Boolean
        get() = prefs.getBoolean("share_stops_lines", false)
        set(v) = prefs.edit().putBoolean("share_stops_lines", v).apply()

    /** Diagnostics: tickets (by UID) the user leaves out of a file of scans. */
    var unsharedTickets: Set<String>
        get() = prefs.getStringSet("unshared_tickets", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("unshared_tickets", v).apply()

    /** Walking speed for "reachable on foot", km/h. */
    var walkingKmh: Float
        get() = prefs.getFloat("walking_kmh", 4.5f)
        set(v) = prefs.edit().putFloat("walking_kmh", v).apply()

    /** Fetch live waiting times (ATM, ViaggiaTreno). */
    var liveTimes: Boolean
        get() = prefs.getBoolean("live_times", true)
        set(v) = prefs.edit().putBoolean("live_times", v).apply()

    /** Close a tracked departure's notification on reaching the stop. */
    var dismissOnArrival: Boolean
        get() = prefs.getBoolean("dismiss_on_arrival", true)
        set(v) = prefs.edit().putBoolean("dismiss_on_arrival", v).apply()

    /** Nearby list order: true = earliest departure reachable on foot, false = closest. */
    var sortBySoonest: Boolean
        get() = prefs.getBoolean("sort_soonest", false)
        set(v) = prefs.edit().putBoolean("sort_soonest", v).apply()

    /** The user has read the note on where live waiting times come from. */
    var liveNoticeSeen: Boolean
        get() = prefs.getBoolean("live_notice_seen", false)
        set(v) = prefs.edit().putBoolean("live_notice_seen", v).apply()

    /** A sound when, at the walking pace, a followed departure would leave before reaching it. */
    var hurrySound: Boolean
        get() = prefs.getBoolean("hurry_sound", true)
        set(v) = prefs.edit().putBoolean("hurry_sound", v).apply()

    /** The alert to get off rings as an alarm, so also with the phone silenced. */
    var alightAlarm: Boolean
        get() = prefs.getBoolean("alight_alarm", false)
        set(v) = prefs.edit().putBoolean("alight_alarm", v).apply()

    /** Say the next stop after reading a ticket just validated on a bus or tram. */
    var nextStopAfterScan: Boolean
        get() = prefs.getBoolean("next_stop_after_scan", true)
        set(v) = prefs.edit().putBoolean("next_stop_after_scan", v).apply()

    /** The last validation that was done for: reading the ticket again doesn't start it again. */
    var followedTap: String?
        get() = prefs.getString("followed_tap", null)
        set(v) = prefs.edit().putString("followed_tap", v).apply()

    /** Adjust the walking pace from walks to followed stops. */
    var learnPace: Boolean
        get() = prefs.getBoolean("learn_pace", true)
        set(v) = prefs.edit().putBoolean("learn_pace", v).apply()

    /** Walks the pace has been learned from. */
    var paceSamples: Int
        get() = prefs.getInt("pace_samples", 0)
        set(v) = prefs.edit().putInt("pace_samples", v).apply()

    /** Lines being travelled on (from the ticket) or followed, for news, until [watchUntil]. */
    var watchLines: Set<String>
        get() = prefs.getStringSet("watch_lines", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("watch_lines", v).apply()

    /** Lines starred by the user: their news comes at the regular pace, in any news mode. */
    var favoriteLines: Set<String>
        get() = prefs.getStringSet("favorite_lines", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("favorite_lines", v).apply()

    /** Each route has the card that offers to follow it; closed, there's a bell in its place. */
    var routeAlertsCard: Boolean
        get() = prefs.getBoolean("route_alerts_offer", true)
        set(v) = prefs.edit().putBoolean("route_alerts_offer", v).apply()

    var watchUntil: Long
        get() = prefs.getLong("watch_until", 0)
        set(v) = prefs.edit().putLong("watch_until", v).apply()

    /** Background news about ATM's service: see [io.github.ljlies.trasportami.news.NewsCheck]. */
    var newsMode: String
        get() = io.github.ljlies.trasportami.news.NewsCheck.normalize(prefs.getString("news_mode", "important") ?: "important")
        set(v) = prefs.edit().putString("news_mode", v).apply()

    /** Background news about Trenord's service: see [io.github.ljlies.trasportami.news.TrenordCheck]. */
    var trenordNewsMode: String
        get() = io.github.ljlies.trasportami.news.TrenordCheck.normalize(prefs.getString("trenord_news_mode", "off") ?: "off")
        set(v) = prefs.edit().putString("trenord_news_mode", v).apply()

    /** News items already notified (keys), and the metro statuses last seen. */
    var newsSeen: Set<String>
        get() = prefs.getStringSet("news_seen", emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet("news_seen", v).apply()

    /** Minutes between background news checks (15 is Android's minimum). */
    var newsInterval: Int
        get() = prefs.getInt("news_interval", 15)
        set(v) = prefs.edit().putInt("news_interval", v).apply()
}
