# TrasportaMi

An open-source companion for Milan's public transport: the stops and stations around you with live
waiting times and departures, and your paper ticket read over NFC.

> Independent project: not affiliated with, endorsed by or connected to ATM, Trenord, the Comune
> di Milano, AMAT or any other operator or authority. Service and product names are used only to
> say what the app works with.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="24%" alt="Nearby stops by distance, with a metro line slowed at the top">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="24%" alt="A train line unfolded, with its next departures and Follow">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="24%" alt="A paper ticket: the journey in progress, with a countdown">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="24%" alt="Nearby stops by departure, in the dark theme">
</p>

## Installing

- **F-Droid:** add the [LjL-Droid](https://github.com/LjLies/LjL-Droid) repository by opening
  [this link](https://fdroid.link/#https://ljlies.github.io/LjL-Droid/repo?fingerprint=A54E24739F3816E0BDD8DCBF87FB3B72E744462E4E4E8DE1A5914713F6190DE0)
  on the phone. Beta versions, with features still being tested, are only offered with F-Droid's
  "unstable updates" setting on (or the app's own "include unstable versions" option in its
  F-Droid page).
- **APK:** download `TrasportaMi-<version>.apk` from the
  [releases](https://github.com/LjLies/TrasportaMi/releases).

Both are the same APK, signed with the same key, so you can switch between them. Android 8.0 or
later is needed. A debug build installed earlier has a different signature: uninstall it once.

## Features

### Paper tickets (RicaricaMi)

Hold a Milan paper ticket to the phone (NFC) to see:

- **the journey in progress**, with a countdown ring and "valid until", where it started and the
  taps of the last journey (in/out, time, station, or the line and vehicle number on buses and
  trams);
- **rides still to use** and how many times it was topped up (from the chip's counters, where the
  phone can read them), where and when each product was loaded, and when it expires (4 years
  later);
- the ticket is shown while its journey is valid, and for 10 minutes after it expires with a red
  warning; otherwise the tab shows the scan prompt and the tickets read before;
- **news for your line** during the journey: the metro and train lines of the stations you tapped
  at, with ATM's status and notices for them, and Trenord's disruptions and strikes;
- an **expiry reminder** a few minutes before the end (5–30, default 10) and an optional ongoing
  **countdown notification**.

Holding a ticket to the phone opens the app even when it's closed. Scans stay on the phone (with where the phone was, if it already knew); Diagnostics (in Settings) can share them, raw, to help work out what tickets record. You choose which tickets go in the file, and whether it says where you scanned them.

The ticket format isn't public. The decoding comes from reverse engineering of Milan paper
tickets done for this project (the layout is also documented in the `milan-ultralight` branch of
[LjLies/metrodroid](https://github.com/LjLies/metrodroid/tree/milan-ultralight)) and is
**experimental**. Known limits:

- The ticket records a journey's date only in relation to its top-ups. The app can nearly always
  work it out. When it can't, which can happen on phones that can't read the chip's counters, it
  assumes the last 24 hours and says so.
- The product type isn't decoded: the validity (Mi1–Mi3 90 min, +20 min per extra zone) is a
  setting.
- Many stations and sale points aren't known yet, and show as codes.

**Unknown stations.** When a ticket shows a code the app doesn't know, it asks whether you know
the place. You can keep the name on the phone only, or send it: **privately by email** to the
project's address (trasportami@ljlies.anonaddy.com, an alias only the maintainer reads), or as a
**public GitHub issue** (label `station-data`). By email you can choose to add the time of the
tap and its raw record, which never go to GitHub.
"Don't ask again" turns the question off (it can be turned back on in Settings).

### Stops and stations nearby

The stops and stations around you, with a small arrow turning with the phone (GPS and compass)
towards each one:

- **sorted by distance**, as an endless list (more stops load as you scroll; live data is fetched
  only for the stops on screen, and kept up to date while they're visible),
- or **by the earliest departure you can still reach on foot**: the stops within a quarter of an
  hour's walk (straight-line distance with a detour allowance, at your walking pace; no routing),
  each ranked by its first departure you'd make in time;
- **search** for a stop or station by name, for a line ("14"), or for a stop on a line
  ("14 cantore"), which shows only that line there;
- **a line's stops** in order, in either direction: tap the line in the search or in My lines, or
  **stops** under an unfolded line. Tap a stop for its waits, the route there or, on buses and trams, to **get off
  here**. **I'm on this line** follows it before you've chosen a stop;
- **metro trouble**, as on ATM's website, at the top of the list only when a line isn't running
  normally (with ATM's message), and on the nearby stations of that line, whose average wait is
  doubled while it's slowed;
- **ATM's notices** (from its notice board, and those attached to stops) marked on the lines
  they name and shown when a line is unfolded;
- **Trenord's news** at train stations: a line not running normally marked on its departures with
  Trenord's words, strikes and notices naming a departing train under the line, and the lines'
  other notices (works, timetable changes, replacement buses) folded under the station;
- **live waiting times** for buses and trams (ATM's GiroMilano website) and live departures and
  delays for trains (ViaggiaTreno, which covers Trenord and Ferrovienord too);
- **average waits** where there's no live time (the metro, or when live data is unavailable),
  worked out from the official timetables' departures per hour on weekdays, Saturdays and
  Sundays/holidays; trains fall back to their timetable;
- tap a line to unfold its next departures, how often it runs and when to leave, and to
  follow that departure (**get on here**) in an ongoing notification with a countdown and the
  distance left, with a sound if, at your walking pace, it would now leave before you reach the
  stop (it's early, or you're slower than planned), closing by itself when you reach the stop (both optional);
- on a bus or tram, **get off here** (on the stop you're going to, in the line's list of stops or with the line unfolded there): a chime once
  you're past the stop before it, also with the screen off, and the stops left in a notification.
  If you aren't on that line yet, it also shows how to get to the stop. After **get on here** on the same line, there's one notification for both: the departure, then
  the ride once you're aboard. It closes by itself shortly after your stop. It needs the precise location, and uses GPS only when the stop could be near. Without a position it goes by the timetable, and says
  so. It's new and little tested: keep an eye on the stops. A diverted line can mislead it;
- after you read a ticket just validated on a bus or tram, a notification says the next stop,
  once you've moved enough to tell the direction, and pops up without a sound when it changes. Tap it to pick
  the stop to get off at. It ends some minutes
  after you've left the line, or from **stop**; Settings can switch it off.

**My lines**: star a line (bus, tram, metro or train), from its details or the search, to keep its news together, and get it in
the background whatever the news settings. Its menu also opens ATM's whole notice board and all of
Trenord's news.

**Background news** (Settings, optional), for ATM and Trenord separately: ATM's notices for the
metro or for every line; Trenord's disruptions and strikes, or all its notices, for the lines
calling in Milan (starred train lines get theirs wherever the trouble is). How often they're
checked is a setting (Android may wait longer while the phone is idle), and the line of a journey
in progress or of a followed departure is checked more often. New planned changes to your own
lines can take a few hours to be told.

The walking pace adjusts itself from the walks to followed stops (optional), and the list keeps
still while you scroll or have a line unfolded. Tapping a notification opens its stop.

### Routes

The directions sign at the top of the nearby stops finds ways to get to a stop or station, from where you are
or from another stop, leaving now or at a time you choose. There's no map and no addresses. Tapping
the top of a stop's card, or **route** in a line's list of stops, finds the way there.

- Each way is a column of cards, one for each stop where you get on, change or get off; swipe
  sideways for the other ways. Tap the dots between two cards to see the stops on the way.
- Buses, trams and the metro go by how often the timetables say they run at that hour, trains by
  their times. When leaving now, the first bus or tram uses ATM's live wait. So the arrival is an
  estimate: traffic, strikes, diversions and train delays aren't counted.
- Time on foot goes by your walking pace over the straight-line distance, with an allowance for
  the streets' detours. A walk that has to go around something can take longer.
- **Alerts along the way** follow the route from one step to the next in a single notification: when
  to get on, with a sound if you're about to miss it, and a sound when to get off a bus or tram. On
  the metro and trains it can't tell where you are, so it says how many stops to count, without a
  sound. The cards show where you are. If it gets the step
  wrong, you can move it back or on, from there or from the notification.
- They start only with **alert me along the way**, for the route on screen. The arrows go to the
  next or previous step, and the X stops them. If you don't set off, they stop 45 minutes after the
  first departure. Swipe the card that offers them away and a small bell takes its place; a tap
  on it brings the card back.
- The last places searched for stay on the phone, and aren't in its backups. Swipe one away to
  remove it.

## Good to know

- **Permissions:** location, for the stops nearby and for following a departure (also while the
  app isn't on screen, with a notification showing); NFC, for tickets; notifications and exact
  alarms, for the reminders and countdowns; starting after a reboot, for background news.
- **What is sent where:** your location stays on the phone. ATM's website (GiroMilano) is asked
  for the waiting times of the stops on screen, ViaggiaTreno for the departures of the stations on
  screen, and ATM's and Trenord's websites for line status and notices. Those sites see your IP
  address and which stops you look at. Ticket scans stay on the phone unless you share them.
- Waiting times and notices come from public websites that aren't official services for apps,
  so they can be late, or stop working until the app is updated.

## Building

See [docs/BUILDING.md](docs/BUILDING.md): building, tests, screenshots, transit data, releases and
F-Droid. Timetables: ATM/AMAT GTFS from the
[Comune di Milano open data portal](https://dati.comune.milano.it/dataset/ds929-orari-del-trasporto-pubblico-locale-nel-comune-di-milano-in-formato-gtfs)
(CC BY 4.0) and Trenord's GTFS from [Regione Lombardia's open data](https://www.dati.lombardia.it/),
both via the [Mobility Database](https://mobilitydatabase.org/).

## Licence

GNU General Public License v3.0 or later. The timetable data shipped with the app is derived from
the Comune di Milano's and Trenord's open data under CC BY 4.0: see [NOTICE.md](NOTICE.md).
