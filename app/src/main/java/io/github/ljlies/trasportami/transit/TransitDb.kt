// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.transit

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.cos

/**
 * The offline stops database built by tools/transitdb/build.py from the open GTFS timetables,
 * shipped in the app's assets and copied out on first use (or after an update).
 */
class TransitDb private constructor(private val db: SQLiteDatabase) {
    private val lines: Map<Long, Line> by lazy {
        db.rawQuery("SELECT id, source, short, long, mode, color FROM lines", null).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    put(id, Line(id, Source.entries[c.getInt(1)], c.getString(2), c.getString(3), c.getInt(4), c.getString(5)))
                }
            }
        }
    }

    val meta: Map<String, String> by lazy {
        db.rawQuery("SELECT key, value FROM meta", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }
    }

    /** Stops within [radiusM] metres of a point, nearest first. */
    fun stopsNear(lat: Double, lon: Double, radiusM: Double, limit: Int = 200): List<Stop> {
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * cos(Math.toRadians(lat)))
        return db.rawQuery(
            "SELECT id, source, code, name, lat, lon, mode FROM stops WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
            arrayOf((lat - dLat).toString(), (lat + dLat).toString(), (lon - dLon).toString(), (lon + dLon).toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    Stop(c.getLong(0), Source.entries[c.getInt(1)], c.getString(2), c.getString(3), c.getDouble(4), c.getDouble(5), c.getInt(6)),
                )
            }
        }.map { it to Geo.distance(lat, lon, it.lat, it.lon) }
            .filter { it.second <= radiusM }
            .sortedBy { it.second }
            .take(limit)
            .map { it.first }
    }

    /** The [count] stops nearest a point, widening the search as needed (up to [maxM] metres). */
    fun nearest(lat: Double, lon: Double, count: Int, maxM: Double = 20_000.0): List<Stop> {
        var r = 800.0
        while (true) {
            val found = stopsNear(lat, lon, r, limit = count)
            if (found.size >= count || r >= maxM) return found
            r = minOf(r * 2, maxM)
        }
    }

    private val searchIndex: List<Pair<Stop, String>> by lazy {
        db.rawQuery("SELECT id, source, code, name, lat, lon, mode FROM stops", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val st = Stop(c.getLong(0), Source.entries[c.getInt(1)], c.getString(2), c.getString(3), c.getDouble(4), c.getDouble(5), c.getInt(6))
                    add(st to normalize(st.name))
                }
            }
        }
    }

    /**
     * Stops and stations whose name contains every word of [query] (ignoring case, accents and
     * punctuation); names starting with it first, then stations, then the nearest to [lat]/[lon].
     */
    fun search(query: String, lat: Double?, lon: Double?, limit: Int = 40): List<Stop> {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val q = words.joinToString(" ")
        return searchIndex.filter { (_, n) -> words.all { n.contains(it) } }
            .sortedWith(compareBy(
                { (_, n) -> if (n.startsWith(q) || n.contains(" $q")) 0 else 1 },
                { (st, _) -> if (st.mode and (Mode.METRO or Mode.TRAIN) != 0) 0 else 1 },
                { (st, _) -> if (lat != null && lon != null) Geo.distance(lat, lon, st.lat, st.lon) else 0.0 },
            ))
            .take(limit)
            .map { it.first }
    }

    /**
     * What the search box finds: lines, stops, or one narrowed by the other. "14" is the line, and
     * its stops nearest to [lat]/[lon]; "14 cantore" the stops of the 14 with that name. Stops whose
     * own name matches come after them, as [search] gives them.
     */
    fun find(query: String, lat: Double?, lon: Double?, limit: Int = 40): Found {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return Found(emptyList(), emptyList(), emptyMap())
        val byName = lines.values.filter { it.short.isNotEmpty() }.groupBy { it.short.lowercase() }
        val asked = words.filter { it in byName }.toSet()
        // "linea 14": the word before a line's name isn't part of a stop's
        val rest = words.filterIndexed { i, w -> w !in asked && !(w in LINE_WORDS && words.getOrNull(i + 1) in asked) }
        val narrowed = LinkedHashMap<Stop, Set<String>>()
        if (asked.isNotEmpty() && (rest.isNotEmpty() || (lat != null && lon != null))) {
            val named = searchIndex.filter { (_, n) -> rest.all { n.contains(it) } }
            val served = stopsOf(asked.flatMap { byName.getValue(it) })
            val order = compareBy<Pair<Stop, String>>(
                { (_, n) -> if (rest.isEmpty() || n.startsWith(rest.joinToString(" "))) 0 else 1 },
                { (st, _) -> if (lat != null && lon != null) Geo.distance(lat, lon, st.lat, st.lon) else 0.0 },
            )
            for ((st, _) in named.filter { it.first.id in served }.sortedWith(order).take(if (rest.isEmpty()) NEAREST_OF_LINE else limit)) {
                narrowed[st] = served.getValue(st.id)
            }
        }
        val exact = asked.flatMap { byName.getValue(it) }
        val starting = if (words.size > 1) emptyList() else lines.values.filter { it.short.startsWith(words[0], ignoreCase = true) }
            .sortedWith(compareBy({ lineOrder(it.short) }, { it.short }))
        return Found(
            (exact + starting).filter(::hasStopOrder).distinctBy { it.short }.take(MAX_LINES),
            (narrowed.keys + search(query, lat, lon, limit)).distinctBy { it.id }.take(limit),
            narrowed.entries.associate { (st, l) -> st.id to l },
        )
    }

    /** The stops these lines call at, the ones they end at included, and which of them do. */
    private fun stopsOf(wanted: List<Line>): Map<Long, Set<String>> {
        val short = wanted.associate { it.id to it.short }
        val out = HashMap<Long, MutableSet<String>>()
        db.rawQuery("SELECT DISTINCT stop, line FROM stop_lines WHERE line IN (${short.keys.joinToString(",")})", null).use { c ->
            while (c.moveToNext()) out.getOrPut(c.getLong(0)) { mutableSetOf() } += short.getValue(c.getLong(1))
        }
        for (p in allPatterns) short[p.line.id]?.let { name -> for (s in p.stops) out.getOrPut(s) { mutableSetOf() } += name }
        return out
    }

    fun stop(id: Long): Stop? = db.rawQuery("SELECT id, source, code, name, lat, lon, mode FROM stops WHERE id = ?", arrayOf(id.toString())).use { c ->
        if (c.moveToNext()) Stop(c.getLong(0), Source.entries[c.getInt(1)], c.getString(2), c.getString(3), c.getDouble(4), c.getDouble(5), c.getInt(6))
        else null
    }

    fun linesAt(stop: Stop): List<StopLine> =
        db.rawQuery("SELECT line, headsign, trips FROM stop_lines WHERE stop = ?", arrayOf(stop.id.toString())).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val line = lines[c.getLong(0)] ?: continue
                    add(StopLine(line, c.getString(1), if (c.isNull(2)) null else c.getBlob(2)))
                }
            }
        }

    /** ATM's lines' sequences of stops, the metro's included. */
    private val allPatterns: List<Pattern> by lazy {
        db.rawQuery("SELECT line, headsign, trips, stops, hops FROM patterns", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val line = lines[c.getLong(0)] ?: continue
                    val ids = c.getBlob(3)
                    val stops = LongArray(ids.size / 2) { (ids[it * 2].toLong() and 0xff) or ((ids[it * 2 + 1].toLong() and 0xff) shl 8) }
                    add(Pattern(line, c.getString(1), c.getInt(2), stops, c.getBlob(4).map { (it.toInt() and 0xff) * 5 }.toIntArray()))
                }
            }
        }
    }

    private fun isSurface(line: Line) = line.mode == Mode.BUS || line.mode == Mode.TRAM

    /** The bus and tram lines' ones, under each stop they reach (all but their first). */
    private val surfacePatterns: Map<Long, List<Pattern>> by lazy {
        buildMap<Long, MutableList<Pattern>> {
            for (p in allPatterns) if (isSurface(p.line)) for (s in p.stops.drop(1).distinct()) getOrPut(s) { mutableListOf() } += p
        }
    }

    /** The ways the bus or tram [short] runs, both directions, the most usual first; empty for other lines. */
    fun patternsOf(short: String): List<Pattern> =
        allPatterns.filter { isSurface(it.line) && it.line.short.equals(short, ignoreCase = true) }.sortedByDescending { it.trips }

    /** The directions and branches to list the stops of [short] by, a metro line too; empty for trains. */
    fun directionsOf(short: String): List<Pattern> =
        LineStops.directions(allPatterns.filter { it.line.short.equals(short, ignoreCase = true) })

    /** Whether the stops of [line] can be listed in order. */
    fun hasStopOrder(line: Line): Boolean = line.source == Source.ATM && allPatterns.any { it.line.short == line.short }

    /** How the bus or tram [short] gets to [stop], the most usual way first; empty if one can't get off there. */
    fun patternsTo(stop: Long, short: String): List<Pattern> =
        surfacePatterns[stop].orEmpty().filter { it.line.short.equals(short, ignoreCase = true) }.sortedByDescending { it.trips }

    /** The bus and tram lines one can get off at [stop] from. */
    fun linesReaching(stop: Stop): List<Line> =
        surfacePatterns[stop.id].orEmpty().map { it.line }.distinctBy { it.short }.sortedBy { lineOrder(it.short) }

    /** ATM's line with this number ("19", "M2"), if there's one. */
    fun atmLine(short: String): Line? = lines.values.firstOrNull { it.source == Source.ATM && it.short.equals(short, ignoreCase = true) }

    /** Trenord's line with this name ("S5", "RE5"), if there's one. */
    fun trenordLine(short: String): Line? =
        lines.values.firstOrNull { it.source == Source.TRENORD && it.short.isNotEmpty() && it.short.equals(short, ignoreCase = true) }

    /**
     * The named Trenord lines calling at the station [name] ("MILANO BOVISA" is "Milano Bovisa
     * Politecnico"): an exact name first, else names starting with it (of two words or more, not
     * just "Milano"). Null if no station has that name.
     */
    fun trenordLinesAt(name: String): Set<String>? {
        val q = normalize(name).trim()
        if (q.isEmpty()) return null
        val stations = searchIndex.filter { (st, _) -> st.source == Source.TRENORD }
        val exact = stations.filter { (_, n) -> n == q }
        val found = exact.ifEmpty { if (q.contains(' ')) stations.filter { (_, n) -> n.startsWith("$q ") } else emptyList() }
        if (found.isEmpty()) return null
        return found.flatMap { (st, _) -> linesAt(st).map { it.line.short.uppercase() } }.filter { it.isNotEmpty() }.toSet()
    }

    /** ATM's or Trenord's line with this name: no name is used by both. */
    fun line(short: String): Line? = atmLine(short) ?: trenordLine(short)

    /**
     * Trenord's lines that call at a station in Milan: news about the others (the Valtellina's,
     * Mantua's) only matter to those who follow those lines.
     */
    val trenordMilanLines: Set<String> by lazy {
        db.rawQuery(
            "SELECT DISTINCT l.short FROM lines l JOIN stop_lines sl ON sl.line = l.id JOIN stops s ON s.id = sl.stop " +
                "WHERE l.source = ? AND s.name LIKE 'Milano%'",
            arrayOf(Source.TRENORD.ordinal.toString()),
        ).use { c -> buildSet { while (c.moveToNext()) c.getString(0).takeIf { it.isNotEmpty() }?.let { add(it.uppercase()) } } }
    }

    /** Lines (ATM's, and Trenord's named ones) whose name starts with [query] or whose route has its words. */
    fun searchLines(query: String, limit: Int = 40): List<Line> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val words = normalize(q).split(' ').filter { it.isNotEmpty() }
        return lines.values.asSequence()
            .filter { (it.source == Source.ATM && it.mode != Mode.TRAIN) || (it.source == Source.TRENORD && it.short.isNotEmpty()) }
            .filter { it.short.startsWith(q, ignoreCase = true) || words.all { w -> normalize(it.long).contains(w) } }
            .distinctBy { it.short }
            .sortedWith(compareBy({ !it.short.equals(q, ignoreCase = true) }, { lineOrder(it.short) }, { it.short }))
            .take(limit).toList()
    }

    /**
     * ATM stop codes that between them serve every ATM bus and tram line (greedily, busiest
     * first), with the lines each one serves: a small set of stops for surveying all lines.
     */
    fun stopsCoveringSurfaceLines(): List<Pair<String, Set<String>>> {
        val by = HashMap<String, MutableSet<String>>()
        db.rawQuery(
            "SELECT DISTINCT s.code, l.short FROM stops s JOIN stop_lines sl ON sl.stop = s.id JOIN lines l ON l.id = sl.line " +
                "WHERE l.source = ? AND l.mode IN (?, ?) AND s.code IS NOT NULL",
            arrayOf(Source.ATM.ordinal.toString(), Mode.BUS.toString(), Mode.TRAM.toString()),
        ).use { c -> while (c.moveToNext()) by.getOrPut(c.getString(0)) { mutableSetOf() } += c.getString(1) }
        val uncovered = by.values.flatten().toMutableSet()
        val out = mutableListOf<Pair<String, Set<String>>>()
        while (uncovered.isNotEmpty()) {
            val (code, lines) = by.maxBy { (it.value intersect uncovered).size }
            if ((lines intersect uncovered).isEmpty()) break
            out += code to lines.toSet()
            uncovered -= lines
        }
        return out
    }

    /** Scheduled train departures from [stop] between [fromSec] and [toSec] on [date]. */
    fun trainsFrom(stop: Stop, date: LocalDate, fromSec: Int, toSec: Int): List<TrainDeparture> {
        val start = meta["trenord_service_start"]?.let { LocalDate.parse(it, DateTimeFormatter.BASIC_ISO_DATE) } ?: return emptyList()
        val day = (date.toEpochDay() - start.toEpochDay()).toInt()
        if (day < 0) return emptyList()
        return db.rawQuery(
            """SELECT d.line, d.dep, d.headsign, d.train, s.days FROM train_deps d JOIN services s ON s.id = d.service
               WHERE d.stop = ? AND d.dep BETWEEN ? AND ? ORDER BY d.dep""",
            arrayOf(stop.id.toString(), fromSec.toString(), toSec.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val days = c.getBlob(4)
                    if (day / 8 >= days.size || (days[day / 8].toInt() shr (day % 8)) and 1 == 0) continue
                    val line = lines[c.getLong(0)] ?: continue
                    add(TrainDeparture(line, c.getInt(1), c.getString(2), c.getString(3), 0))
                }
            }
        }.distinctBy { it.train to it.departureSec }
    }

    /** Everything the search for routes needs, but the trains. */
    val network: io.github.ljlies.trasportami.routes.Network by lazy {
        val stops = db.rawQuery("SELECT id, source, code, name, lat, lon, mode FROM stops", null).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    Stop(c.getLong(0), Source.entries[c.getInt(1)], c.getString(2), c.getString(3), c.getDouble(4), c.getDouble(5), c.getInt(6)),
                )
            }
        }
        val index = stops.indices.associateBy { stops[it].id }
        val runs = db.rawQuery("SELECT line, headsign, stops, hops, starts FROM patterns", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val ids = c.getBlob(2)
                    val hops = c.getBlob(3)
                    val at = IntArray(hops.size + 1)
                    for (i in hops.indices) at[i + 1] = at[i] + (hops[i].toInt() and 0xff) * 5
                    add(io.github.ljlies.trasportami.routes.Run(
                        lines.getValue(c.getLong(0)), c.getString(1),
                        IntArray(ids.size / 2) { index.getValue((ids[it * 2].toLong() and 0xff) or ((ids[it * 2 + 1].toLong() and 0xff) shl 8)) },
                        at, c.getBlob(4),
                    ))
                }
            }
        }
        io.github.ljlies.trasportami.routes.Network(stops, runs)
    }

    /**
     * The trains running between [fromSec] and [toSec] of [date], with the stops around Milan each
     * calls at in that time (seconds from its midnight; the day before's trains can run past it).
     */
    fun trainsRunning(date: LocalDate, fromSec: Int, toSec: Int): List<io.github.ljlies.trasportami.routes.Train> {
        val start = meta["trenord_service_start"]?.let { LocalDate.parse(it, DateTimeFormatter.BASIC_ISO_DATE) } ?: return emptyList()
        val services = db.rawQuery("SELECT id, days FROM services", null).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to c.getBlob(1)) } }
        val index = network.index
        val out = mutableListOf<io.github.ljlies.trasportami.routes.Train>()
        for (back in 0L..1L) {
            val day = (date.toEpochDay() - back - start.toEpochDay()).toInt()
            if (day < 0) continue
            val running = services.filter { (_, d) -> day / 8 < d.size && (d[day / 8].toInt() shr (day % 8)) and 1 == 1 }.map { it.first }
            if (running.isEmpty()) continue
            val shift = (back * 86_400).toInt()
            val which = "service IN (${running.joinToString(",")}) AND "
            val range = arrayOf((fromSec + shift).toString(), (toSec + shift).toString())
            data class Call(val stop: Int, val time: Int, val headsign: String?)
            val calls = LinkedHashMap<Triple<Long, String, Long>, MutableList<Call>>()
            for (sql in listOf(
                "SELECT line, train, service, stop, dep, headsign FROM train_deps WHERE ${which}dep BETWEEN ? AND ?",
                "SELECT line, train, service, stop, arr, NULL FROM train_ends WHERE ${which}arr BETWEEN ? AND ?",
            )) db.rawQuery(sql, range).use { c ->
                while (c.moveToNext()) calls.getOrPut(Triple(c.getLong(0), c.getString(1), c.getLong(2))) { mutableListOf() } +=
                    Call(index[c.getLong(3)] ?: continue, c.getInt(4) - shift, c.getString(5))
            }
            for ((k, list) in calls) {
                if (list.size < 2) continue
                list.sortBy { it.time }
                out += io.github.ljlies.trasportami.routes.Train(
                    lines[k.first] ?: continue, list.firstNotNullOfOrNull { it.headsign } ?: "", k.second,
                    IntArray(list.size) { list[it].stop }, IntArray(list.size) { list[it].time },
                )
            }
        }
        return out
    }

    companion object {
        /** Lower case, no accents, punctuation as spaces: "P.ta Romana" -> "p ta romana". */
        /** Lines in a natural order: M1…M5, then by number (2 before 10), then the rest. */
        fun lineOrder(short: String): Int {
            if (short.matches(Regex("M\\d"))) return short[1].digitToInt()
            // Trains after ATM's lines, suburban (S) first, then regional (R), then express (RE)
            Regex("""(S|RE|R)(\d+)""").matchEntire(short.uppercase())?.let { m ->
                return 20_000 + listOf("S", "R", "RE").indexOf(m.groupValues[1]) * 1000 + m.groupValues[2].toInt()
            }
            return 100 + (short.filter(Char::isDigit).take(4).toIntOrNull() ?: 9999)
        }

        fun normalize(s: String): String =
            java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), " ")
                .trim()

        private val LINE_WORDS = setOf("linea", "line", "tram", "bus", "autobus", "filobus")
        /** With just a line searched for, how many of its nearest stops to show. */
        private const val NEAREST_OF_LINE = 6
        private const val MAX_LINES = 6

        private const val ASSET = "transit.db"
        @Volatile private var instance: TransitDb? = null

        fun get(context: Context): TransitDb = instance ?: synchronized(this) {
            instance ?: open(context).also { instance = it }
        }

        private fun open(context: Context): TransitDb {
            val file = File(context.noBackupFilesDir, ASSET)
            val stamp = File(context.noBackupFilesDir, "$ASSET.version")
            val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
            if (!file.exists() || !stamp.exists() || stamp.readText() != version) {
                context.assets.open(ASSET).use { input -> file.outputStream().use { input.copyTo(it) } }
                stamp.writeText(version)
            }
            return TransitDb(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY))
        }
    }
}
