# Licences and sources

## Code

TrasportaMi is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version. See [LICENSE](LICENSE).

The Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) is part of Gradle, under the
Apache License 2.0. The app's libraries (AndroidX, Jetpack Compose, Material components and icons,
Kotlin) are under the Apache License 2.0 and are fetched at build time, not included here.

## Timetable data

`app/src/main/assets/transit.db` and `app/src/main/assets/stations.txt` are derived from:

- **Orari del trasporto pubblico locale nel Comune di Milano in formato GTFS** (ATM services, GTFS
  produced by AMAT), © Comune di Milano,
  [dati.comune.milano.it](https://dati.comune.milano.it/dataset/ds929-orari-del-trasporto-pubblico-locale-nel-comune-di-milano-in-formato-gtfs),
  licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/);
- **Orario Ferroviario Regionale GTFS**, © Trenord,
  [dati.lombardia.it](https://www.dati.lombardia.it/d/3z4k-mxz9), licensed under
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

Changes: summarised by `tools/transitdb/build.py` and `stations.py` into stops, lines and their sequences
of stops, departures per hour on typical days and Trenord departures around Milan; stop names recased and metro
platforms merged into stations. The derived data is shared under the same CC BY 4.0 terms.

## Ticket data

The ticket format was reverse engineered for this project from dumps of the author's own tickets.
The test dumps in `app/src/test/resources/milan/` are anonymised (fake chip UIDs, dummy
authentication codes, no signatures); they come from the same research, also published in the
`milan-ultralight` branch of [LjLies/metrodroid](https://github.com/LjLies/metrodroid).

## Other files

- `app/src/test/resources/trenord/` holds responses captured from Trenord's public web service,
  used as test fixtures. They belong to Trenord and aren't covered by this project's licence.
- The files in `app/src/test/resources/atm/` are synthetic: ATM's formats, with made-up texts.

- `app/src/main/res/raw/hurry_toot.wav` and `alight_chime.wav` are original sounds synthesised for
  TrasportaMi (same licence as the code).

- `app/debug.keystore` is a throwaway debug signing key (password `android`), committed so that
  debug builds made anywhere can update each other. Release builds use a separate, private key.
- Names of transport operators and services (ATM, Trenord, RicaricaMi, GiroMilano, ViaggiaTreno…)
  are used only to say what the app works with; TrasportaMi isn't affiliated with any of them.
