// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.diag

import android.content.Context
import android.content.Intent
import io.github.ljlies.trasportami.FileShare
import io.github.ljlies.trasportami.realtime.AlertBoard
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ATM's notice boards as the background news checks got them, raw, to share from Diagnostics: for
 * checking from time to time that the app still reads them right ([AlertBoard] says how it tells
 * what introduces what, which ATM doesn't mark). One JSON object a line, oldest first: a board is
 * added when it differs from the last one, kept for [KEEP_MS], and within [maxBytes] in all.
 */
class BoardLog(private val file: File, private val maxBytes: Long = MAX_BYTES) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "atm_boards.jsonl"))

    fun add(board: AlertBoard, english: Boolean, now: Long = System.currentTimeMillis()): Unit = synchronized(LOCK) {
        if (board.html.isEmpty()) return
        val old = lines()
        val last = old.lastOrNull()?.let(::parse)
        val lang = if (english) "en" else "it"
        if (last != null && last.optString("alert_text") == board.html && last.optString("alert_title") == board.title && last.optString("lang") == lang) return
        val line = JSONObject().put("seenAt", now).put("lang", lang).put("id", board.id)
            .put("alert_title", board.title).put("alert_text", board.html).toString()
        val current = old.filter { l -> parse(l)?.let { now - it.optLong("seenAt") < KEEP_MS } == true }
        if (current.size == old.size && file.length() + line.length <= maxBytes) file.appendText(line + "\n")
        else {
            // Past the limit: down to three quarters of it, so as not to rewrite it every time
            var room = maxBytes * 3 / 4 - line.length
            val kept = current.asReversed().takeWhile { room -= it.toByteArray().size + 1; room >= 0 }.asReversed()
            val temp = File(file.path + ".tmp")
            temp.writeText((kept + line).joinToString("\n", postfix = "\n"))
            temp.renameTo(file)
        }
    }

    fun count(): Int = synchronized(LOCK) { lines().size }

    fun json(): JSONObject = JSONObject()
        .put("app", FileShare.app).put("android", FileShare.android).put("phone", FileShare.phone)
        .put("exportedAt", System.currentTimeMillis())
        .put("boards", JSONArray(synchronized(LOCK) { lines() }.mapNotNull(::parse)))

    private fun lines(): List<String> = if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList()

    // A line cut short (the phone switched off while writing) is passed over
    private fun parse(line: String): JSONObject? = try { JSONObject(line) } catch (_: Exception) { null }

    companion object {
        private val LOCK = Any()
        private const val KEEP_MS = 60L * 24 * 60 * 60 * 1000
        private const val MAX_BYTES = 4_000_000L

        fun shareIntent(context: Context): Intent? {
            val log = BoardLog(context)
            if (log.count() == 0) return null
            return FileShare.file(context, "boards", "json", "application/json", log.json().toString(1))
        }
    }
}
