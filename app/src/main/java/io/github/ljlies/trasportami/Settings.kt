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
}
