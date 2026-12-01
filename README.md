# TrasportaMi

A friendly, open-source companion for Milan's public transport (Android, English and Italian).

> Independent project: not affiliated with, endorsed by or connected to ATM, Trenord, the Comune
> di Milano, AMAT or any other operator or authority. Service and product names are used only to
> say what the app works with.

## Installing

TrasportaMi is in testing: releases are **pre-releases** for now.

- **F-Droid:** add the [LjL-Droid](https://github.com/LjLies/LjL-Droid) repository by opening
  [this link](https://fdroid.link/#https://ljlies.github.io/LjL-Droid/repo?fingerprint=A54E24739F3816E0BDD8DCBF87FB3B72E744462E4E4E8DE1A5914713F6190DE0)
  on the phone. Pre-releases are only offered with F-Droid's "unstable updates" setting on (or the
  app's own "include unstable versions" option in its F-Droid page).
- **APK:** download `TrasportaMi-<version>.apk` from the
  [releases](https://github.com/LjLies/TrasportaMi/releases).

Both are the same APK, signed with the same key, so you can switch between them. Android 8.0 or
later is needed. A debug build installed earlier has a different signature: uninstall it once.

## Features

### Paper tickets (RicaricaMi)

Hold a Milan paper ticket to the phone (NFC) to see:

- **the journey in progress**, with a countdown ring and "valid until", where it started and the
  taps of the last journey (in/out, time, station);
- **rides still to use** and how many times it was topped up (from the chip's counters, where the
  phone can read them), and where each product was loaded;
- the ticket is shown while its journey is valid, and for 10 minutes after it expires with a red
  warning; otherwise the tab shows the scan prompt and the tickets read before;
- **news for your line** during the journey: the metro lines of the stations you tapped at, with
  ATM's status and notices for them;
- an **expiry reminder** a few minutes before the end (5–30, default 10) and an optional ongoing
  **countdown notification**.

Holding a ticket to the phone opens the app even when it's closed. Scans stay on the phone.

The ticket format isn't public. The decoding comes from reverse engineering of Milan paper
tickets done for this project (the layout is also documented in the `milan-ultralight` branch of
[LjLies/metrodroid](https://github.com/LjLies/metrodroid/tree/milan-ultralight)) and is
**experimental**. Known limits:

- The ticket stores the time of day of the journey, not (as far as is known) the date. The app
  assumes the last 24 hours, and is certain when an earlier scan of the same ticket (less than a
  day before) didn't have the journey yet: scanning before tapping in makes the countdown exact.
- The product type isn't decoded: the validity (Mi1–Mi3 90 min, +20 min per extra zone) is a
  setting.
- Station codes in tap records (5 bits) and sale point codes in product records are known only
  for a few places (`app/src/main/assets/stibm_codes.json`).

**Unknown stations.** When a ticket shows a code the app doesn't know, it asks whether you know
the place. You can keep the name on the phone only, or send it: **privately by email** to the
project's address (trasportami@ljlies.anonaddy.com, an alias only the maintainer reads), or as a
**public GitHub issue** (label `station-data`). Either way the report holds the code and the name
you give, never the ticket number; by email you can choose to add the time of the tap and its raw
record (useful for decoding, but it says when you were there), which never go to GitHub.
"Don't ask again" turns the question off (it can be turned back on in Settings).

### Stops and stations nearby

The stops and stations around you, with a small arrow turning with the phone (GPS and compass)
towards each one:

- **sorted by distance**, as an endless list (more stops load as you scroll; live data is fetched
  only for the stops on screen, refreshed every 30 s while they're visible),
- or **by the earliest departure you can still reach on foot**: the stops within a quarter of an
  hour's walk (straight-line distance with a detour allowance, at your walking pace; no routing),
  each ranked by its first departure you'd make in time;
- **search** for a stop or station by name;
- **metro trouble**, as on ATM's website, at the top of the list only when a line isn't running
  normally (with ATM's message), and on the nearby stations of that line, whose average wait is
  doubled while it's slowed;
- **ATM's notices** (from its notice board, and those attached to stops) marked on the lines
  they name and shown when a line is unfolded;
- **live waiting times** for buses and trams (ATM's GiroMilano website) and live departures and
  delays for trains (ViaggiaTreno, which covers Trenord and Ferrovienord too);
- **average waits** where there's no live time (the metro, or when live data is unavailable),
  worked out from the official timetables' departures per hour on weekdays, Saturdays and
  Sundays/holidays; trains fall back to their timetable;
- tap a line to unfold its next departures, how often it runs and when to leave, and to
  **follow that departure** in an ongoing notification with a countdown and the distance left,
  with a sound if, at your walking pace, it would now leave before you reach the stop (it's early,
  or you're slower than planned), closing by itself when you reach the stop (both optional).

The first time, a short screen explains where live waiting times come from, with an
"Understood" button (or "Continue without live times"). GiroMilano, ATM's homepage and
ViaggiaTreno aren't official services for apps: their own terms of use apply, and they may change or stop working at
any time. ATM's waiting times are requested from inside GiroMilano's page in Android's system
WebView, which is how they're available to a phone; **Settings → Waiting times test** checks this
on a given phone.

**Background news** (Settings, optional): ATM's notices for the metro or for every line, checked
every 15 minutes or so (settable; Android may wait longer while the phone is idle), and every
2 minutes for the line of a journey in progress or of a followed departure. There is no push
service: the app asks ATM's website (platform JobScheduler).

The walking pace adjusts itself from the walks to followed stops (optional), and the list keeps
still while you scroll or have a line unfolded. Tapping a notification opens its stop.

Everything works without Google Play Services (platform location and sensors only).

## Building

See [docs/BUILDING.md](docs/BUILDING.md): building, tests, screenshots, transit data, releases and
F-Droid. Timetables: ATM/AMAT GTFS from the
[Comune di Milano open data portal](https://dati.comune.milano.it/dataset/ds929-orari-del-trasporto-pubblico-locale-nel-comune-di-milano-in-formato-gtfs)
(CC BY 4.0) and Trenord's GTFS from [Regione Lombardia's open data](https://www.dati.lombardia.it/),
both via the [Mobility Database](https://mobilitydatabase.org/).

## Licence

GNU General Public License v3.0 or later. The timetable data shipped with the app is derived from
the Comune di Milano's and Trenord's open data under CC BY 4.0: see [NOTICE.md](NOTICE.md).
