# TrasportaMi

A friendly, open-source companion for Milan's public transport (Android, English and Italian).

> Independent project: not affiliated with, endorsed by or connected to ATM, Trenord, the Comune
> di Milano, AMAT or any other operator or authority. Service and product names are used only to
> say what the app works with.

## Features

### Paper tickets (RicaricaMi)

Hold a Milan paper ticket to the phone (NFC) to see:

- **the journey in progress**, with a countdown ring and "valid until", where it started and the
  taps of the last journey (in/out, time, station);
- **rides still to use** and how many times it was topped up (from the chip's counters, where the
  phone can read them), and where each product was loaded;
- an **expiry reminder** a few minutes before the end (5–30, default 10) and an optional ongoing
  **countdown notification**.

Holding a ticket to the phone opens the app even when it's closed. Scans stay on the phone.

The ticket format isn't public. Decoding comes from the reverse engineering in the
[`milan-ultralight` branch of LjLies/metrodroid](https://github.com/LjLies/metrodroid/tree/milan-ultralight)
and is **experimental**. Known limits:

- The ticket stores the time of day of the journey, not (as far as is known) the date. The app
  assumes the last 24 hours, and is certain when an earlier scan of the same ticket (less than a
  day before) didn't have the journey yet: scanning before tapping in makes the countdown exact.
- The product type isn't decoded: the validity (Mi1–Mi3 90 min, +20 min per extra zone) is a
  setting.
- Station codes in tap records (5 bits) and sale point codes in product records are known only
  for a few places (`app/src/main/assets/stibm_codes.json`).

**Unknown stations.** When a ticket shows a code the app doesn't know, it asks whether you know
the place. You can keep the name on the phone only, or send it: that opens a prefilled, public
GitHub issue (label `station-data`) that you check and submit yourself. It contains the code,
the tap record (no UID, ticket number or authentication codes), the time of day and the name.
"Don't ask again" turns the question off (it can be turned back on in Settings).

### Waiting times (in progress)

Nearest stops with compass arrows and waiting times are the next step. ATM's waiting times come
from the public service behind its GiroMilano website, which is not an official API and only
answers web browsers. **Settings → Waiting times test** checks, from the phone, which way works:
Android's ordinary connection, or the system WebView (Android's built-in Chromium engine), on its
own or from inside GiroMilano's page.

> **About access to ATM's services.** TrasportaMi reads waiting times the way a web browser does.
> ATM's own terms of use for its website and services apply to how you use them (they may limit,
> for example, non-personal or commercial use), so please be aware of them. ATM may change or
> block this access at any time.

## Building

Standard Gradle build (`./gradlew assembleDebug`), Android 8.0 or newer; compiles against SDK
platform 37.2. Tests: `./gradlew testDebugUnitTest`. The ticket decoder is tested against the
anonymised dumps from the Metrodroid fork (`app/src/test/resources/milan/`).
`-Pscreenshots=DIR` renders the screens to PNGs.

GitHub Actions (`.github/workflows/build.yml`) builds as F-Droid's build server does, uploads the
debug APK, and publishes a release for each new `versionName` on the default branch when the
signing secrets are set (see the comments in the workflow).

`tools/transitdb/` holds the scripts that turn the open GTFS timetables into app data: the
station names suggested when naming a station (`stations.py`), and the start of the offline
stops database for the nearby view (`build.py`). Timetables: ATM/AMAT GTFS from the
[Comune di Milano open data portal](https://dati.comune.milano.it/dataset/ds929-orari-del-trasporto-pubblico-locale-nel-comune-di-milano-in-formato-gtfs)
(CC BY 4.0) and Trenord's GTFS from [Regione Lombardia's open data](https://www.dati.lombardia.it/),
both via the [Mobility Database](https://mobilitydatabase.org/).

## Licence

GNU General Public License v3.0 or later.
