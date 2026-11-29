// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything read from a paper ticket (MIFARE Ultralight EV1): the pages, the three one-way
 * counters (null where the phone couldn't read them) and when it was read. This is what the
 * scan history keeps, so a decoding fix applies to old scans too.
 */
class TicketDump(
    val pages: List<ByteArray>,
    val counters: List<Int?>,
    val scannedAt: Long,
) {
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

    fun toJson(): JSONObject = JSONObject()
        .put("pages", JSONArray(pages.map { it.toHex() }))
        .put("counters", JSONArray(counters.map { it ?: JSONObject.NULL }))
        .put("scannedAt", scannedAt)

    companion object {
        fun fromJson(o: JSONObject): TicketDump {
            val p = o.getJSONArray("pages")
            val c = o.optJSONArray("counters") ?: JSONArray()
            return TicketDump(
                pages = (0 until p.length()).map { p.getString(it).hexToBytes() },
                counters = (0 until 3).map { i -> if (i < c.length() && !c.isNull(i)) c.getInt(i) else null },
                scannedAt = o.getLong("scannedAt"),
            )
        }

        /**
         * Reads the JSON exported by Metrodroid and by UL Dumper (the stibm-dumper helper in the
         * Metrodroid fork), so research dumps can be checked against the app's decoder.
         */
        fun fromMetrodroidJson(o: JSONObject): TicketDump {
            val pages = o.getJSONObject("mifareUltralight").getJSONArray("pages")
            val counters = o.optJSONObject("ulDumper")?.optJSONArray("counters")
            return TicketDump(
                pages = (0 until pages.length()).map { pages.getJSONObject(it).getString("data").hexToBytes() },
                counters = (0 until 3).map { i ->
                    if (counters != null && i < counters.length() && !counters.isNull(i)) counters.getInt(i) else null
                },
                scannedAt = o.optJSONObject("scannedAt")?.optLong("timeInMillis") ?: 0L,
            )
        }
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
