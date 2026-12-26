#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 LjL
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build TrasportaMi's offline transit database from public GTFS feeds.

Usage: build.py ATM_GTFS.zip TRENORD_GTFS.zip OUT.db

Only the Python standard library is used, so the build runs anywhere (including GitHub Actions).

What goes in (see app/src/main/java/.../data/TransitDb.kt for the reader):

- stops: every ATM/AMAT surface stop pole (its GTFS stop_id is the stop code printed at the stop
  and used for realtime waiting times), every metro station (platforms of the same line merged,
  M1/M2 etc. of the same interchange merged into one station), and the Trenord stations around
  Milan.
- stop_lines: which lines call at a stop, towards which headsign, and how many departures there
  are in each hour of a typical weekday, Saturday and Sunday. The app turns these into an average
  waiting time where there is no realtime data (metro) or as a fallback.
- patterns: the sequences of stops ATM's lines run through on those days (a line has several: short
  runs, variants), with the typical time between stops. The last stop is in them, unlike in
  stop_lines, where nobody boards. starts: how many trips leave the first stop in each hour of
  the three typical days, to tell how often each sequence runs.
- train_deps + services: scheduled Trenord departures from the stations around Milan, with the
  days each one runs, for stations whose realtime board can't be fetched.
- train_ends: when each of those trains gets to its last stop, where it doesn't depart from.
"""
import collections
import csv
import datetime as dt
import io
import math
import re
import sqlite3
import statistics
import struct
import sys
import zipfile

# Area around Milan kept for Trenord stations (ATM's network is kept whole).
TRAIN_BOX = (45.20, 8.75, 45.80, 9.60)  # lat min, lon min, lat max, lon max

MODE_BUS, MODE_TRAM, MODE_METRO, MODE_TRAIN = 1, 2, 4, 8
SRC_ATM, SRC_TRENORD = 0, 1

# Italian public holidays that fall on weekdays are served with the Sunday timetable; skip them
# when picking a "typical" day.
HOLIDAYS_MMDD = {"0101", "0106", "0425", "0501", "0602", "0815", "1101", "1207", "1208", "1225", "1226"}


def read_csv(z, name):
    with z.open(name) as f:
        yield from csv.DictReader(io.TextIOWrapper(f, encoding="utf-8-sig"))


def secs(hms):
    h, m, s = hms.strip().split(":")
    return int(h) * 3600 + int(m) * 60 + int(s)


KEEP_UPPER = {"FS", "FN", "M1", "M2", "M3", "M4", "M5", "MM", "QT8", "S.G.", "RFI", "II", "III", "IV", "XX",
              "XXV", "XXIV", "XXII", "VI", "VII", "VIII", "IX", "XI", "XII", "ATM", "H", "MXP", "T1", "T2", "F.S.", "F.N."}
LOWER_WORDS = {"di", "de", "del", "della", "dei", "degli", "delle", "da", "dal", "e", "in", "a", "al", "alla",
               "per", "su", "lo", "la", "le", "il", "via", "viale", "piazza", "corso", "largo", "piazzale",
               "porta", "san", "santa", "sant'",
               "str.", "strada", "vicolo", "ponte", "parco", "stazione", "staz."}


def fix_accents(s):
    """Undo UTF-8 that the feed's maker read as Latin-1: "Cefal\u00c3\u00b9" is "Cefal\u00f9"."""
    def decode(m):
        try:
            return m.group().encode("latin-1").decode("utf-8")
        except UnicodeDecodeError:
            return m.group()
    return re.sub("[\u00c2-\u00f4][\u0080-\u00bf]+", decode, s)


def nice_name(raw):
    """ATM's GTFS names are often all lower or all upper case: make them readable."""
    raw = fix_accents(raw)
    s = " ".join(raw.split())
    if s != s.lower() and s != s.upper():
        return s
    out = []
    for i, w in enumerate(s.split(" ")):
        up = w.upper()
        if up in KEEP_UPPER or re.fullmatch(r"M[1-5]", up):
            out.append(up)
        elif i > 0 and w.lower() in LOWER_WORDS and w.lower() not in {"via", "viale", "piazza", "corso", "largo",
                                                                     "piazzale", "porta", "san", "santa",
                                                                     "stazione", "parco", "strada", "ponte",
                                                                     "vicolo"}:
            out.append(w.lower())
        else:
            # Capitalise the word, and after apostrophes, brackets, slashes and hyphens; after a
            # dot only when a whole word follows ("S.Leonardo"), not an abbreviation ("P.za")
            w2 = re.sub(r"(^|['(/-])([a-zà-ù])", lambda m: m.group(1) + m.group(2).upper(), w.lower())
            out.append(re.sub(r"(\.)([a-zà-ù])(?=[a-zà-ù]{2})", lambda m: m.group(1) + m.group(2).upper(), w2))
    return " ".join(out)


def metro_station_name(raw):
    s = re.sub(r"\s+M[1-5]$", "", raw.strip(), flags=re.I)
    return nice_name(s)


def haversine(a, b):
    lat1, lon1 = map(math.radians, a)
    lat2, lon2 = map(math.radians, b)
    d = math.sin((lat2 - lat1) / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
    return 6371000 * 2 * math.asin(math.sqrt(d))


def service_dates(z):
    """service_id -> set of yyyymmdd strings, from calendar.txt and calendar_dates.txt."""
    dates = collections.defaultdict(set)
    names = set(z.namelist())
    if "calendar.txt" in names:
        for r in read_csv(z, "calendar.txt"):
            d = dt.datetime.strptime(r["start_date"], "%Y%m%d").date()
            end = dt.datetime.strptime(r["end_date"], "%Y%m%d").date()
            days = [r[k] == "1" for k in ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")]
            while d <= end:
                if days[d.weekday()]:
                    dates[r["service_id"]].add(d.strftime("%Y%m%d"))
                d += dt.timedelta(days=1)
    if "calendar_dates.txt" in names:
        for r in read_csv(z, "calendar_dates.txt"):
            if r["exception_type"] == "1":
                dates[r["service_id"]].add(r["date"])
            else:
                dates[r["service_id"]].discard(r["date"])
    return dates


def day_type(yyyymmdd):
    d = dt.datetime.strptime(yyyymmdd, "%Y%m%d").date()
    if yyyymmdd[4:] in HOLIDAYS_MMDD or d.weekday() == 6:
        return 2
    return 1 if d.weekday() == 5 else 0


def typical_dates(service_days, trips_by_service):
    """For weekday/Saturday/Sunday, the date with the median number of trips among those days."""
    trips_per_date = collections.Counter()
    for sid, ds in service_days.items():
        n = trips_by_service.get(sid, 0)
        for d in ds:
            trips_per_date[d] += n
    by_type = collections.defaultdict(list)
    for d, n in trips_per_date.items():
        if n and d[4:] not in HOLIDAYS_MMDD:
            by_type[day_type(d)].append((n, d))
    out = {}
    for t, lst in by_type.items():
        lst.sort()
        out[t] = lst[len(lst) // 2][1]
    return out


def build_atm(z, db):
    routes = {}
    for r in read_csv(z, "routes.txt"):
        rt = int(r["route_type"])
        mode = {0: MODE_TRAM, 1: MODE_METRO}.get(rt, MODE_BUS)
        short = r["route_short_name"].strip()
        if mode == MODE_METRO and not short.upper().startswith("M"):
            short = "M" + short
        routes[r["route_id"]] = dict(short=short, long=nice_name(r["route_long_name"]), mode=mode,
                                     color=(r.get("route_color") or "").strip())
    trips = {}
    trips_by_service = collections.Counter()
    for r in read_csv(z, "trips.txt"):
        trips[r["trip_id"]] = (r["route_id"], r["service_id"], fix_accents(r.get("trip_headsign", "")).strip())
        trips_by_service[r["service_id"]] += 1
    sdays = service_dates(z)
    typical = typical_dates(sdays, trips_by_service)
    print("ATM typical days:", typical, file=sys.stderr)
    # service_id -> list of day types (0/1/2) for which it runs on the typical date
    svc_types = collections.defaultdict(list)
    for t, d in typical.items():
        for sid, ds in sdays.items():
            if d in ds:
                svc_types[sid].append(t)

    stops = {r["stop_id"]: r for r in read_csv(z, "stops.txt")}
    # (stop_id, route_id, headsign) -> 72 hourly departure counts (weekday, Saturday, Sunday)
    heads = set()
    counts = collections.defaultdict(lambda: [0] * 72)
    last_stop = {}
    # Departures only: skip a trip's final stop (nobody boards there). stop_times is sorted by trip
    # in ATM's feed, but don't rely on it: remember the max sequence per trip first.
    max_seq = {}
    calls = collections.defaultdict(list)  # trip on a typical day -> (sequence, stop_id, seconds)
    for r in read_csv(z, "stop_times.txt"):
        seq = int(r["stop_sequence"])
        if seq > max_seq.get(r["trip_id"], -1):
            max_seq[r["trip_id"]] = seq
        if trips[r["trip_id"]][1] in svc_types:
            calls[r["trip_id"]].append((seq, r["stop_id"], secs(r["arrival_time"])))
    for r in read_csv(z, "stop_times.txt"):
        tid = r["trip_id"]
        if int(r["stop_sequence"]) == max_seq[tid]:
            continue
        route_id, sid, head = trips[tid]
        key = (r["stop_id"], route_id, head)
        heads.add(key)
        types = svc_types.get(sid)
        if types:
            h = (secs(r["departure_time"]) // 3600) % 24
            c = counts[key]
            for t in types:
                c[t * 24 + h] += 1

    # Metro: merge per-line platforms into stations by name, and interchanges within 400 m
    stop_row = {}  # GTFS stop_id -> db stop id
    cur = db.cursor()
    metro_ids = {sid for (sid, rid, _) in heads if routes[rid]["mode"] == MODE_METRO}
    metro_ids |= {sid for tid, c in calls.items() if routes[trips[tid][0]]["mode"] == MODE_METRO for (_, sid, _) in c}
    stations = []  # [name, lat, lon, [gtfs ids]]
    for sid in sorted(metro_ids):
        s = stops[sid]
        name = metro_station_name(s["stop_name"])
        pos = (float(s["stop_lat"]), float(s["stop_lon"]))
        for st in stations:
            if st[0] == name and haversine(pos, (st[1], st[2])) < 400:
                st[3].append(sid)
                break
        else:
            stations.append([name, pos[0], pos[1], [sid]])
    for name, lat, lon, ids in stations:
        cur.execute("INSERT INTO stops(source, code, name, lat, lon, mode) VALUES (?,?,?,?,?,?)",
                    (SRC_ATM, None, name, lat, lon, MODE_METRO))
        for sid in ids:
            stop_row[sid] = cur.lastrowid
    # With the stops where lines only end
    called = {sid for c in calls.values() for (_, sid, _) in c}
    for sid in sorted(({sid for (sid, rid, _) in heads} | called) - metro_ids):
        s = stops[sid]
        cur.execute("INSERT INTO stops(source, code, name, lat, lon, mode) VALUES (?,?,?,?,?,?)",
                    (SRC_ATM, sid if sid.isdigit() else None, nice_name(s["stop_name"]),
                     float(s["stop_lat"]), float(s["stop_lon"]), 0))
        stop_row[sid] = cur.lastrowid

    line_row = {}
    for rid, r in routes.items():
        cur.execute("INSERT INTO lines(source, route_id, short, long, mode, color) VALUES (?,?,?,?,?,?)",
                    (SRC_ATM, rid, r["short"], r["long"], r["mode"], r["color"]))
        line_row[rid] = cur.lastrowid

    merged = collections.defaultdict(lambda: [0] * 72)
    for (sid, rid, head) in heads:
        key = (stop_row[sid], line_row[rid], nice_name(head))
        c = counts.get((sid, rid, head))
        if c:
            merged[key] = [a + b for a, b in zip(merged[key], c)]
        else:
            merged[key]
    modes = collections.defaultdict(int)
    row_mode = {line_row[rid]: r["mode"] for rid, r in routes.items()}
    runs = collections.defaultdict(list)  # (line, headsign, stops) -> seconds between stops, per trip
    starts = collections.defaultdict(lambda: [0] * 72)  # same key -> trips by day type and hour
    for tid, c in calls.items():
        c.sort()
        rid, _, head = trips[tid]
        key = (line_row[rid], nice_name(head), tuple(stop_row[sid] for (_, sid, _) in c))
        runs[key].append([b[2] - a[2] for a, b in zip(c, c[1:])])
        for t in svc_types[trips[tid][1]]:
            starts[key][t * 24 + c[0][2] // 3600 % 24] += 1
    for (lrow, head, seq), times in sorted(runs.items()):
        if len(seq) < 2:
            continue
        # Two bytes per stop, one per hop (in units of 5 seconds)
        hops = bytes(min(255, max(1, round(statistics.median(t) / 5))) for t in zip(*times))
        cur.execute("INSERT INTO patterns(line, headsign, trips, stops, hops, starts) VALUES (?,?,?,?,?,?)",
                    (lrow, head, len(times), struct.pack(f"<{len(seq)}H", *seq), hops,
                     bytes(min(v, 255) for v in starts[(lrow, head, seq)])))
        for srow in seq:
            modes[srow] |= row_mode[lrow]
    for (srow, lrow, head), c in merged.items():
        cur.execute("INSERT INTO stop_lines(stop, line, headsign, trips) VALUES (?,?,?,?)",
                    (srow, lrow, head, bytes(min(v, 255) for v in c)))
        modes[srow] |= row_mode[lrow]
    for srow, m in modes.items():
        cur.execute("UPDATE stops SET mode = ? WHERE id = ?", (m, srow))
    feed = dict(next(read_csv(z, "feed_info.txt"))) if "feed_info.txt" in z.namelist() else {}
    return feed, typical


def build_trenord(z, db):
    cur = db.cursor()
    routes = {}
    for r in read_csv(z, "routes.txt"):
        if r["route_id"] == "TN_Bus":
            continue
        routes[r["route_id"]] = r
    stops = {}
    all_names = {}
    for r in read_csv(z, "stops.txt"):
        all_names[r["stop_id"]] = r["stop_name"].strip()
        lat, lon = float(r["stop_lat"]), float(r["stop_lon"])
        if TRAIN_BOX[0] <= lat <= TRAIN_BOX[2] and TRAIN_BOX[1] <= lon <= TRAIN_BOX[3]:
            stops[r["stop_id"]] = r
    trips = {}
    for r in read_csv(z, "trips.txt"):
        if r["route_id"] in routes:
            trips[r["trip_id"]] = r
    by_trip = collections.defaultdict(list)
    for r in read_csv(z, "stop_times.txt"):
        if r["trip_id"] in trips:
            by_trip[r["trip_id"]].append((int(r["stop_sequence"]), r["stop_id"], r["departure_time"]))
    sdays = service_dates(z)

    # Services as day bitmaps from a common start date
    all_dates = sorted({d for sid in {t["service_id"] for t in trips.values()} for d in sdays.get(sid, ())})
    if not all_dates:
        return {}
    start = dt.datetime.strptime(all_dates[0], "%Y%m%d").date()
    end = dt.datetime.strptime(all_dates[-1], "%Y%m%d").date()
    ndays = (end - start).days + 1
    svc_row = {}
    bitmap_row = {}
    for sid in sorted({t["service_id"] for t in trips.values()}):
        bits = bytearray((ndays + 7) // 8)
        for d in sdays.get(sid, ()):
            i = (dt.datetime.strptime(d, "%Y%m%d").date() - start).days
            bits[i // 8] |= 1 << (i % 8)
        key = bytes(bits)
        if key not in bitmap_row:
            cur.execute("INSERT INTO services(days) VALUES (?)", (key,))
            bitmap_row[key] = cur.lastrowid
        svc_row[sid] = bitmap_row[key]

    stop_row = {}
    used = {sid for st in by_trip.values() for (_, sid, _) in st[:-1]}
    for sid in sorted(used & set(stops)):
        s = stops[sid]
        cur.execute("INSERT INTO stops(source, code, name, lat, lon, mode) VALUES (?,?,?,?,?,?)",
                    (SRC_TRENORD, sid, s["stop_name"].strip(), float(s["stop_lat"]), float(s["stop_lon"]),
                     MODE_TRAIN))
        stop_row[sid] = cur.lastrowid
    line_row = {}
    for rid, r in routes.items():
        short = r["route_short_name"].strip()
        if rid in ("TN_Unspecified_Line", "TN_Ext"):
            short = ""
        cur.execute("INSERT INTO lines(source, route_id, short, long, mode, color) VALUES (?,?,?,?,?,?)",
                    (SRC_TRENORD, rid, short, r["route_long_name"].strip(), MODE_TRAIN,
                     (r.get("route_color") or "").strip()))
        line_row[rid] = cur.lastrowid
    pairs = collections.defaultdict(collections.Counter)
    for tid, st in by_trip.items():
        st.sort()
        t = trips[tid]
        dest = all_names.get(st[-1][1], st[-1][1])
        # trip_short_name is like "S3 - 801": the train number is the last part
        number = (t.get("trip_short_name", "").split() or [""])[-1]
        for seq, sid, dep in st[:-1]:
            if sid not in stop_row:
                continue
            cur.execute("INSERT INTO train_deps(stop, line, dep, headsign, train, service) VALUES (?,?,?,?,?,?)",
                        (stop_row[sid], line_row[t["route_id"]], secs(dep), dest, number,
                         svc_row[t["service_id"]]))
            pairs[(stop_row[sid], line_row[t["route_id"]])][dest] += 1
        if st[-1][1] in stop_row:
            # Its departure time there is its arrival
            cur.execute("INSERT INTO train_ends(stop, line, arr, train, service) VALUES (?,?,?,?,?)",
                        (stop_row[st[-1][1]], line_row[t["route_id"]], secs(st[-1][2]), number, svc_row[t["service_id"]]))
    for (srow, lrow), dests in pairs.items():
        cur.execute("INSERT INTO stop_lines(stop, line, headsign, trips) VALUES (?,?,?,NULL)",
                    (srow, lrow, ""))
    return {"trenord_service_start": start.strftime("%Y%m%d"), "trenord_service_days": str(ndays)}


SCHEMA = """
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE stops(id INTEGER PRIMARY KEY, source INTEGER NOT NULL, code TEXT, name TEXT NOT NULL,
                   lat REAL NOT NULL, lon REAL NOT NULL, mode INTEGER NOT NULL);
CREATE TABLE lines(id INTEGER PRIMARY KEY, source INTEGER NOT NULL, route_id TEXT NOT NULL, short TEXT NOT NULL,
                   long TEXT NOT NULL, mode INTEGER NOT NULL, color TEXT);
CREATE TABLE stop_lines(stop INTEGER NOT NULL, line INTEGER NOT NULL, headsign TEXT NOT NULL, trips BLOB);
CREATE TABLE patterns(line INTEGER NOT NULL, headsign TEXT NOT NULL, trips INTEGER NOT NULL,
                      stops BLOB NOT NULL, hops BLOB NOT NULL, starts BLOB NOT NULL);
CREATE TABLE services(id INTEGER PRIMARY KEY, days BLOB NOT NULL);
CREATE TABLE train_deps(stop INTEGER NOT NULL, line INTEGER NOT NULL, dep INTEGER NOT NULL,
                        headsign TEXT NOT NULL, train TEXT NOT NULL, service INTEGER NOT NULL);
CREATE TABLE train_ends(stop INTEGER NOT NULL, line INTEGER NOT NULL, arr INTEGER NOT NULL,
                        train TEXT NOT NULL, service INTEGER NOT NULL);
"""
INDEXES = """
CREATE INDEX stops_lat ON stops(lat);
CREATE INDEX stop_lines_stop ON stop_lines(stop);
CREATE INDEX train_deps_stop ON train_deps(stop, dep);
"""


def main(atm_zip, trenord_zip, out):
    import os
    if os.path.exists(out):
        os.remove(out)
    db = sqlite3.connect(out)
    db.executescript(SCHEMA)
    meta = {"schema": "3", "built": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")}
    with zipfile.ZipFile(atm_zip) as z:
        feed, typical = build_atm(z, db)
        meta["atm_feed_version"] = feed.get("feed_version", "")
        meta["atm_feed_start"] = feed.get("feed_start_date", "")
        for t, d in typical.items():
            meta[f"atm_typical_{t}"] = d
    with zipfile.ZipFile(trenord_zip) as z:
        meta.update(build_trenord(z, db))
    db.executemany("INSERT INTO meta VALUES (?,?)", sorted(meta.items()))
    db.executescript(INDEXES)
    db.commit()
    db.execute("VACUUM")
    db.close()


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(*sys.argv[1:])
