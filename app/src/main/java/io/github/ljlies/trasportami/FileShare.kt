// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Shares text as an attached file: long text shared as such is cut or refused by some apps. */
object FileShare {
    /** Shared files stay this long: the app that gets one may read it late. */
    private const val KEEP_MS = 24 * 60 * 60 * 1000L

    val app: String get() = "TrasportaMi ${BuildConfig.VERSION_NAME}"

    /** What reports say about the phone: Android's version and the model. */
    val phone: String get() = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}"

    /** The first line of a report shared as text. */
    fun header(what: String): String = "$app · $phone · $what · ${LocalDateTime.now().withNano(0)}"

    /**
     * Writes [text] to trasportami-[name]-(date and time).[extension] and returns a share sheet
     * for the file. Files shared more than a day before are deleted.
     */
    fun intent(context: Context, name: String, extension: String, type: String, text: String): Intent {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > KEEP_MS) it.delete() }
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))
        val file = File(dir, "trasportami-$name-$stamp.$extension")
        file.writeText(text)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
        val send = Intent(Intent.ACTION_SEND).setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, null)
    }
}
