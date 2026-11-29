#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 LjL
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes the station names suggested when naming a ticket's station (app/src/main/assets/stations.txt).

Usage: stations.py ATM_GTFS.zip TRENORD_GTFS.zip OUT.txt

Metro stations from the ATM/AMAT feed (one name per station, with its lines: "Loreto M1 M2")
and Trenord stations around Milan.
"""
import collections
import csv
import io
import os
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from build import TRAIN_BOX, metro_station_name, read_csv  # noqa: E402


def main(atm, trenord, out):
    names = set()
    with zipfile.ZipFile(atm) as z:
        metro_routes = {r["route_id"]: "M" + r["route_short_name"].strip().lstrip("Mm")
                        for r in read_csv(z, "routes.txt") if r["route_type"] == "1"}
        metro_trips = {r["trip_id"]: metro_routes[r["route_id"]] for r in read_csv(z, "trips.txt")
                       if r["route_id"] in metro_routes}
        stops = {r["stop_id"]: r["stop_name"] for r in read_csv(z, "stops.txt")}
        lines = collections.defaultdict(set)
        for r in read_csv(z, "stop_times.txt"):
            line = metro_trips.get(r["trip_id"])
            if line:
                lines[metro_station_name(stops[r["stop_id"]])].add(line)
        for name, ls in lines.items():
            names.add(name + " " + " ".join(sorted(ls)))
    with zipfile.ZipFile(trenord) as z:
        for r in read_csv(z, "stops.txt"):
            lat, lon = float(r["stop_lat"]), float(r["stop_lon"])
            if TRAIN_BOX[0] <= lat <= TRAIN_BOX[2] and TRAIN_BOX[1] <= lon <= TRAIN_BOX[3]:
                names.add(r["stop_name"].strip())
    with open(out, "w", encoding="utf-8") as f:
        for n in sorted(names, key=str.casefold):
            f.write(n + "\n")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(*sys.argv[1:])
