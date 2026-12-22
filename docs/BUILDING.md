# Building TrasportaMi

The build requires JDK 17+ and the Android SDK with platform 37.2 (`platforms;android-37.2`).

## Commands

```bash
./gradlew assembleDebug
```

```bash
./gradlew testDebugUnitTest
```

Render the screens to PNG files (ScreenshotTest):

```bash
./gradlew testDebugUnitTest --tests '*ScreenshotTest*' -Pscreenshots=/tmp/shots
```

The store screenshots come out in `/tmp/shots/store/<locale>/`; copy them to
`fastlane/metadata/android/<locale>/images/phoneScreenshots/`:

```bash
./gradlew testDebugUnitTest --tests '*ScreenshotTest.store*' -Pscreenshots=/tmp/shots
```

Rebuild the offline transit data from the current GTFS timetables (ATM/AMAT from the Comune di
Milano, Trenord from Regione Lombardia; both also on the Mobility Database as `mdb-2666` and
`mdb-855`):

```bash
python3 tools/transitdb/build.py ATM.zip TRENORD.zip app/src/main/assets/transit.db
```

```bash
python3 tools/transitdb/stations.py ATM.zip TRENORD.zip app/src/main/assets/stations.txt
```

## Continuous integration and releases

[`.github/workflows/build.yml`](../.github/workflows/build.yml) builds the way F-Droid's build
server does (Google's SDK packages installed with F-Droid's `sdkmanager`, JDK 21), so F-Droid can
reproduce the release APK.

- Every push and pull request is built, tested and linted. The debug APK, and the release APK
  when the signing secrets are available, are kept as workflow artifacts.
- Debug builds are signed with the throwaway key in `app/debug.keystore`, so debug APKs from
  anywhere update each other.
- Release builds are signed with the release key from the repository secrets `RELEASE_KEYSTORE`
  (base64) and `RELEASE_STORE_PASSWORD` (guide: LjLies/Android-Development).
- A release `v<versionName>` is published in one of two ways:
  - Actions → Build → Run workflow with "Publish a release" ticked (it creates the tag);
  - pushing a tag `v<versionName>`.

  Either way the version needs a changelog in
  `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, which becomes the release notes
  (add the Italian one in `it-IT` too).
- **Pre-releases:** a `versionName` with a hyphen (`0.4.0-beta1`) is published as a GitHub
  pre-release, and can come from any branch. Normal releases only come from the default branch.
- **Branches:** `main` holds the stable version and its fixes; `beta` holds the features still being
  tested, and gets `main` merged into it.
- **Version codes:** 0.4.0 is 40099, 0.4.1 is 40199, 0.5.0-beta1 is 50001 and 0.5.0 is 50099, so a
  fix to the stable version stays below the betas, and F-Droid can offer both.
- The [LjL-Droid](https://github.com/LjLies/LjL-Droid) F-Droid repository picks up new releases
  within the hour. Pre-releases go to its Beta channel: F-Droid clients only offer them with
  "unstable updates" turned on, and never as the suggested version.

## F-Droid notes

- No Google Play Services, Firebase or proprietary libraries; location and compass come from the
  platform's own providers and sensors.
- `dependenciesInfo` is disabled, so the APK carries no Google-encrypted dependency metadata.
- Store metadata (English and Italian) is in `fastlane/metadata/android`.
- Anti-feature: **NonFreeNet**, because live waiting times come from ATM's GiroMilano website and
  ViaggiaTreno, and news from ATM's and Trenord's websites (optional: the app works without them,
  from the timetables).
