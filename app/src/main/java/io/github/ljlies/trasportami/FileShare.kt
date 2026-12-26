// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Android's share sheet for a log, as an attached file or as text (which some apps can't take when long). */
object FileShare {
    /** Shared files stay this long: the app that gets one may read it late. */
    private const val KEEP_MS = 24 * 60 * 60 * 1000L

    val app: String get() = "TrasportaMi ${BuildConfig.VERSION_NAME}"
    val android: String get() = "Android ${Build.VERSION.RELEASE}"
    val phone: String get() = "${Build.MANUFACTURER} ${Build.MODEL}"

    /** What a log shared as text starts with. */
    val header: String get() = "$app\n$android\n$phone\n\n"

    /** Writes [text] to trasportami-[what]-(date and time).[extension] and returns a share sheet for the file. */
    fun file(context: Context, what: String, extension: String, type: String, text: String): Intent {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > KEEP_MS) it.delete() }
        // Where versions up to 0.4.0 left the last file of scans
        File(context.cacheDir, "exports").deleteRecursively()
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))
        val file = File(dir, "trasportami-$what-$stamp.$extension")
        file.writeText(text)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
        val send = Intent(Intent.ACTION_SEND).setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri) // what carries the permission through the chooser
        return Intent.createChooser(send, null)
    }

    fun text(text: String): Intent =
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
}
