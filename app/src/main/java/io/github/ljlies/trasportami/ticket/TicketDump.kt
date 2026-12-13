// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything read from a paper ticket (MIFARE Ultralight EV1): the pages, the three one-way
 * counters (null where the phone couldn't read them) and when it was read. This is what the
 * scan history keeps, so a decoding fix applies to old scans too.
 *
 * The chip's version, originality signature and tearing flags aren't used by the decoder: they
 * are kept so a scan exported from Diagnostics holds what UL Dumper would have read. [location]
 * is where the phone last knew it was when the ticket was scanned, to help remember which ride
 * a scan was about; it stays on the phone unless chosen when exporting.
 */
class TicketDump(
    val pages: List<ByteArray>,
    val counters: List<Int?>,
    val scannedAt: Long,
    val version: ByteArray? = null,
    val signature: ByteArray? = null,
    val tearing: List<Int?> = listOf(null, null, null),
    val location: ScanLocation? = null,
) {
    fun withLocation(l: ScanLocation?) = TicketDump(pages, counters, scannedAt, version, signature, tearing, l)

    /** The 7-byte chip UID (pages 0-1 without the check byte). */
    val uid: ByteArray get() = pages[0].copyOfRange(0, 3) + pages[1]

    val uidHex: String get() = uid.toHex()

    fun page(i: Int): ByteArray = pages.getOrNull(i) ?: ByteArray(4)

    /** Pages [first, first + count) joined. */
    fun range(first: Int, count: Int): ByteArray {
        val out = ByteArray(count * 4)
        for (i in 0 until count) page(first + i).copyInto(out, i * 4)
        return out
    }

    /** Same pages and counters (the scan time and chip extras aside). */
    fun sameContent(o: TicketDump): Boolean =
        counters == o.counters && pages.size == o.pages.size && pages.indices.all { pages[it].contentEquals(o.pages[it]) }

    fun toJson(): JSONObject = JSONObject()
        .put("pages", JSONArray(pages.map { it.toHex() }))
        .put("counters", JSONArray(counters.map { it ?: JSONObject.NULL }))
        .put("scannedAt", scannedAt)
        .apply {
            version?.let { put("version", it.toHex()) }
            signature?.let { put("signature", it.toHex()) }
            if (tearing.any { it != null }) put("tearing", JSONArray(tearing.map { it ?: JSONObject.NULL }))
            location?.let { put("location", it.toJson()) }
        }

    /**
     * The scan in the JSON layout UL Dumper writes (and Metrodroid reads), so an exported scan
     * can go straight into the research dumps. [app] names who read it.
     */
    fun toUlDumperJson(
        app: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), withLocation: Boolean = false,
    ): JSONObject {
        val local = java.time.Instant.ofEpochMilli(scannedAt).atZone(zone)
        return JSONObject()
            .put("tagId", uidHex)
            .put("scannedAt", JSONObject().put("timeInMillis", scannedAt).put("tz", zone.id))
            .put("mifareUltralight", JSONObject()
                .put("cardModel", if (pages.size == 41) "EV1_MF0UL21" else if (pages.size == 20) "EV1_MF0UL11" else JSONObject.NULL)
                .put("pages", JSONArray(pages.map { JSONObject().put("data", it.toHex()) }))
                .apply { version?.let { put("cardRawModel", JSONObject().put("versionCmd", it.toHex())) } })
            .put("ulDumper", JSONObject()
                .put("app", app)
                .put("localTime", java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx").format(local))
                .put("counters", JSONArray(counters.map { it ?: JSONObject.NULL }))
                .put("tearingFlags", JSONArray(tearing.map { it ?: JSONObject.NULL }))
                .put("signature", signature?.toHex() ?: JSONObject.NULL)
                .put("errors", JSONArray()))
            .apply { if (withLocation) location?.let { put("location", it.toJson()) } }
    }

    companion object {
        fun fromJson(o: JSONObject): TicketDump {
            val p = o.getJSONArray("pages")
            val c = o.optJSONArray("counters") ?: JSONArray()
            return TicketDump(
                pages = (0 until p.length()).map { p.getString(it).hexToBytes() },
                counters = (0 until 3).map { i -> if (i < c.length() && !c.isNull(i)) c.getInt(i) else null },
                scannedAt = o.getLong("scannedAt"),
                version = o.optString("version").takeIf { it.isNotEmpty() }?.hexToBytes(),
                signature = o.optString("signature").takeIf { it.isNotEmpty() }?.hexToBytes(),
                tearing = o.optJSONArray("tearing").let { t ->
                    (0 until 3).map { i -> if (t != null && i < t.length() && !t.isNull(i)) t.getInt(i) else null }
                },
                location = o.optJSONObject("location")?.let(ScanLocation::fromJson),
            )
        }

        /**
         * Reads the JSON exported by Metrodroid and by UL Dumper (the stibm-dumper helper in the
         * Metrodroid fork), so research dumps can be checked against the app's decoder.
         */
        fun fromMetrodroidJson(o: JSONObject): TicketDump {
            val pages = o.getJSONObject("mifareUltralight").getJSONArray("pages")
            val ul = o.optJSONObject("ulDumper")
            val counters = ul?.optJSONArray("counters")
            val tearing = ul?.optJSONArray("tearingFlags")
            return TicketDump(
                pages = (0 until pages.length()).map { pages.getJSONObject(it).getString("data").hexToBytes() },
                counters = (0 until 3).map { i ->
                    if (counters != null && i < counters.length() && !counters.isNull(i)) counters.getInt(i) else null
                },
                scannedAt = o.optJSONObject("scannedAt")?.optLong("timeInMillis") ?: 0L,
                version = o.getJSONObject("mifareUltralight").optJSONObject("cardRawModel")
                    ?.optString("versionCmd")?.takeIf { it.isNotEmpty() }?.hexToBytes(),
                signature = ul?.optString("signature")?.takeIf { it.isNotEmpty() && it != "null" }?.hexToBytes(),
                tearing = (0 until 3).map { i -> if (tearing != null && i < tearing.length() && !tearing.isNull(i)) tearing.getInt(i) else null },
                location = o.optJSONObject("location")?.let(ScanLocation::fromJson),
            )
        }
    }
}

/** A position fix: degrees, metres ([accuracy], if known) and when the phone got it. */
class ScanLocation(val latitude: Double, val longitude: Double, val accuracy: Float?, val fixedAt: Long) {
    fun toJson(): JSONObject = JSONObject()
        .put("latitude", latitude).put("longitude", longitude)
        .put("accuracyM", accuracy?.toDouble() ?: JSONObject.NULL)
        .put("fixedAt", fixedAt)

    companion object {
        fun fromJson(o: JSONObject) = ScanLocation(
            o.getDouble("latitude"), o.getDouble("longitude"),
            if (o.isNull("accuracyM")) null else o.getDouble("accuracyM").toFloat(), o.getLong("fixedAt"),
        )
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

fun String.hexToBytes(): ByteArray = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

/** [length] bits from [start], counting from the most significant bit of the first byte. */
fun ByteArray.bits(start: Int, length: Int): Int {
    var v = 0
    for (i in start until start + length) {
        val b = (this[i / 8].toInt() shr (7 - i % 8)) and 1
        v = (v shl 1) or b
    }
    return v
}

fun ByteArray.isAllZero(): Boolean = all { it.toInt() == 0 }
