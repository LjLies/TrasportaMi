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
     * Machine or sale point where a product was loaded. The 16-bit code reads as station (first
     * three hex digits) and machine (last digit): 0x3950 and 0x3956 are both at Tre Torri. Names
     * belong to the station.
     */
    SALE("sale");

    fun key(code: Int) = if (this == SALE) "$prefix:${code ushr 4}" else "$prefix:$code"
}

/**
 * Names for the codes on tickets: the ones in assets/stibm_codes.json (collected from
 * contributions) and the user's own.
 */
class StationNames(private val known: Map<String, String>, private val user: Map<String, String>) {
    fun name(kind: CodeKind, code: Int): String? = user[kind.key(code)] ?: known[kind.key(code)]

    fun isKnown(kind: CodeKind, code: Int): Boolean = known.containsKey(kind.key(code)) || user.containsKey(kind.key(code))

    companion object {
        fun parseKnown(json: String): Map<String, String> {
            val o = JSONObject(json)
            val out = mutableMapOf<String, String>()
            for (kind in CodeKind.entries) {
                val section = o.optJSONObject(kind.prefix) ?: continue
                for (k in section.keys()) {
                    if (k.startsWith("_")) continue
                    val code = if (k.startsWith("0x")) k.substring(2).toInt(16) else k.toInt()
                    // Sale points are listed by station (three hex digits)
                    out[if (kind == CodeKind.SALE) "${kind.prefix}:$code" else kind.key(code)] = section.getString(k)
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
