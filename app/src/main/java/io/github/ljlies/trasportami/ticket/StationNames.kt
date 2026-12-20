// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.ticket

import android.content.Context
import io.github.ljlies.trasportami.Settings
import org.json.JSONObject

/** What a station/sale point code on a ticket refers to. */
enum class CodeKind(val prefix: String) {
    /** Where a tap-in or tap-out happened (5-bit code in the tap record). */
    TAP("tap"),

    /**
     * Machine where a product was loaded: a 16-bit number. Machines seem to be numbered in
     * sequence along a line rather than by station: 0x3950 and 0x3956 are at Tre Torri, 0x395e
     * at Portello, so the first three hex digits don't name the station. Names are kept per
     * machine.
     */
    SALE("sale");

    fun key(code: Int) = "$prefix:$code"
}

/**
 * Names for the codes on tickets: the ones in assets/stibm_codes.json (collected from
 * contributions) and the user's own.
 */
class StationNames(private val known: Map<String, String>, private val user: Map<String, String>) {
    fun name(kind: CodeKind, code: Int): String? =
        user[kind.key(code)] ?: known[kind.key(code)] ?: if (kind == CodeKind.SALE) saleBetween(code) ?: legacyUserSale(code) else null

    fun isKnown(kind: CodeKind, code: Int): Boolean = name(kind, code) != null

    /**
     * A machine not named yet but numbered between two machines of the same station (0x3953
     * between Tre Torri's 0x3950 and 0x3956) is at that station too, if machines are numbered
     * in sequence. Between two stations it could be either, so it stays unknown.
     */
    private fun saleBetween(code: Int): String? {
        val sale = (known + user).mapNotNull { (k, v) ->
            k.removePrefix("sale:").takeIf { it != k }?.toIntOrNull()?.takeIf { it >= LEGACY_SALE_LIMIT }?.let { it to v }
        }.toMap()
        val below = sale.keys.filter { it < code }.maxOrNull() ?: return null
        val above = sale.keys.filter { it > code }.minOrNull() ?: return null
        return sale[below]?.takeIf { it == sale[above] }
    }

    /**
     * Names the user gave in earlier versions were stored by the first three hex digits
     * (keys below 0x1000; real machine numbers are all above it).
     */
    private fun legacyUserSale(code: Int): String? = user["sale:${code ushr 4}"]

    companion object {
        /** Sale point keys below this are station prefixes from earlier versions (code >> 4). */
        const val LEGACY_SALE_LIMIT = 0x1000

        fun parseKnown(json: String): Map<String, String> {
            val o = JSONObject(json)
            val out = mutableMapOf<String, String>()
            for (kind in CodeKind.entries) {
                val section = o.optJSONObject(kind.prefix) ?: continue
                for (k in section.keys()) {
                    if (k.startsWith("_")) continue
                    val code = if (k.startsWith("0x")) k.substring(2).toInt(16) else k.toInt()
                    out[kind.key(code)] = section.getString(k)
                }
            }
            return out
        }

        fun load(context: Context): StationNames {
            val json = context.assets.open("stibm_codes.json").bufferedReader().use { it.readText() }
            return StationNames(parseKnown(json), Settings(context).userNames)
        }
    }
}

/** Unknown codes on a ticket that the user could help name. */
data class UnknownCode(val kind: CodeKind, val code: Int, val minuteOfDay: Int?, val tapType: TapType?, val record: String)

fun StibmTicket.unknownCodes(names: StationNames): List<UnknownCode> {
    val out = mutableListOf<UnknownCode>()
    // A bus/tram validation has no station number
    for (t in taps) if (!t.isSurface && !names.isKnown(CodeKind.TAP, t.stationCode))
        out += UnknownCode(CodeKind.TAP, t.stationCode, t.minuteOfDay, t.type, t.raw.copyOfRange(0, 12).toHex())
    for (p in products) if (!names.isKnown(CodeKind.SALE, p.salePoint))
        out += UnknownCode(CodeKind.SALE, p.salePoint, null, null, "")
    return out.distinctBy { it.kind.key(it.code) }
}
