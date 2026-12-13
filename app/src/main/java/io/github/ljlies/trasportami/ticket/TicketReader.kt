// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.nfc.Tag
import android.nfc.tech.NfcA
import java.io.IOException

/**
 * Reads a whole MIFARE Ultralight EV1 ticket: 41 pages, the three one-way counters and, for the
 * record, the chip's version, signature and tearing flags.
 */
object TicketReader {
    private const val LAST_PAGE = 40
    private const val READ: Byte = 0x30
    private const val FAST_READ: Byte = 0x3a
    private const val READ_CNT: Byte = 0x39
    private const val GET_VERSION: Byte = 0x60
    private const val READ_SIG: Byte = 0x3c
    private const val CHECK_TEARING_EVENT: Byte = 0x3e

    class NotATicket : IOException("Not a MIFARE Ultralight tag")

    fun read(tag: Tag, now: Long = System.currentTimeMillis()): TicketDump {
        val nfc = NfcA.get(tag) ?: throw NotATicket()
        nfc.use {
            it.connect()
            it.timeout = 600
            val pages = try {
                fastRead(it)
            } catch (e: IOException) {
                // A failed command puts the chip back in IDLE: reconnect and read 4 pages at a time
                reconnect(it)
                slowRead(it)
            }
            val counters = (0..2).map { n -> readCounter(it, n) }
            // Not needed to decode the ticket: any of these may fail without losing the scan
            val version = optional(it) { n -> n.transceive(byteArrayOf(GET_VERSION)).takeIf { r -> r.size >= 8 }?.copyOf(8) }
            val signature = optional(it) { n -> n.transceive(byteArrayOf(READ_SIG, 0)).takeIf { r -> r.size >= 32 }?.copyOf(32) }
            val tearing = (0..2).map { c ->
                optional(it) { n -> n.transceive(byteArrayOf(CHECK_TEARING_EVENT, c.toByte())).firstOrNull()?.let { b -> b.toInt() and 0xff } }
            }
            return TicketDump(pages, counters, now, version, signature, tearing)
        }
    }

    private fun fastRead(nfc: NfcA): List<ByteArray> {
        val data = nfc.transceive(byteArrayOf(FAST_READ, 0, LAST_PAGE.toByte()))
        if (data.size < (LAST_PAGE + 1) * 4) throw IOException("Short FAST_READ: ${data.size}")
        return (0..LAST_PAGE).map { data.copyOfRange(it * 4, it * 4 + 4) }
    }

    private fun slowRead(nfc: NfcA): List<ByteArray> {
        val pages = mutableListOf<ByteArray>()
        var p = 0
        while (p <= LAST_PAGE) {
            val data = nfc.transceive(byteArrayOf(READ, p.toByte()))
            if (data.size < 16) throw IOException("Short READ at page $p")
            for (i in 0 until 4) if (p + i <= LAST_PAGE) pages += data.copyOfRange(i * 4, i * 4 + 4)
            p += 4
        }
        return pages
    }

    /** A counter is 24-bit little-endian. Some phones can't send READ_CNT: then it's null. */
    private fun readCounter(nfc: NfcA, n: Int): Int? = try {
        val r = nfc.transceive(byteArrayOf(READ_CNT, n.toByte()))
        if (r.size >= 3) (r[0].toInt() and 0xff) or ((r[1].toInt() and 0xff) shl 8) or ((r[2].toInt() and 0xff) shl 16)
        else null
    } catch (e: IOException) {
        try { reconnect(nfc) } catch (_: IOException) {}
        null
    }

    private fun <T> optional(nfc: NfcA, command: (NfcA) -> T?): T? = try {
        command(nfc)
    } catch (e: IOException) {
        try { reconnect(nfc) } catch (_: IOException) {}
        null
    }

    private fun reconnect(nfc: NfcA) {
        nfc.close()
        nfc.connect()
    }
}
