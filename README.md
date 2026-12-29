# SQLtip

A gamified SQL course, from `SELECT` to window functions and query plans, with a data analyst track and a Power BI track, as an Android app and a web app ([sqltip.web.app](https://sqltip.web.app)). No account is needed, and there are no ads or analytics.

## Features

- SQL and Analyst: 12 units each, with a short concept card and 6 exercises. SQL: write a query, fill the gaps, fix a broken query, or multiple choice. Data analyst (metrics, cleaning, statistics, charts, trends, segments, funnels, cohorts, experiments, customer value, a case study): the same, plus exercises answered with a number and questions about charts.
- Power BI: 12 units that teach the tool in small simulations. Write DAX measures that the app evaluates, set up dialogs and visuals, and put steps in order; each unit has optional steps to repeat in Power BI Desktop (free, Windows) with the course data as CSV files. SQLtip is not affiliated with Microsoft.
- Queries run on a real SQLite database in memory and are graded on their result, not on their text.
- Feedback on mistakes: what the database error means, likely typos, and how your result differs from the expected one.
- Ten timed exams (Bronze, Silver, Gold, Pro; Analyst I, II and Pro; Power BI I, II and Pro) with an 80% pass mark and a review afterwards.
- A game-like course map: levels in colour-coded chapters, each ending in a timed boss exam; XP, levels and ranks, daily streak and quests, stars, badges and a daily review of past mistakes.
- A sandbox for free queries and a schema viewer.
- Optional login (email and password, or Google where configured) that syncs progress between Android and the web. Guests have the full course, offline on Android.
- On the web the layout follows the screen: bottom tabs on a phone, side navigation and two-pane lessons on a monitor.

Android 8.0 (API 26) or newer.

## Install

Download the APK from the [latest release](https://github.com/Aras1907/SQLtip/releases/latest) and open it on the device, or build one and run `adb install -r <apk>`.

## Build and test

Android needs JDK 21 and the Android SDK (platform 36, build-tools 36.0.0). Set `JAVA_HOME` to `<path to JDK 21>` and `ANDROID_HOME` to your SDK.

```sh
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

Release and production builds need your own Firebase values: see [local configuration](docs/FIREBASE.md#local-configuration).

`assembleRelease` produces an unsigned APK. To sign it, set `SQLTIP_KEYSTORE_PROPERTIES` to a properties file kept outside the repository:

```properties
storeFile=release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

`storeFile` is resolved relative to the properties file.

The web app needs Node 22:

```sh
cd web
npm ci
npm run dev        # local development
npm run typecheck && npm test && npm run build
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Content format](docs/CONTENT.md): adding exercises and exams
- [Testing](docs/TESTING.md)
- [Firebase](docs/FIREBASE.md): rules, emulators, deployment
- [Privacy](PRIVACY.md)
- [Changelog](CHANGELOG.md)
