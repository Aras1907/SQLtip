# SQLtip

Gamified SQL, data analyst and Power BI course: an Android app (Kotlin, Jetpack Compose, one `app` module, package `com.sqltip.app`) and a web app (`web/`, Vite + TypeScript, no framework) over the same content and rules. Offline and guest-first; optional Firebase accounts sync progress. Project `sqltip` (free Spark plan), site https://sqltip.web.app.

## Folders

- `content/` course data for the tracks (`sql`, `analyst`, `powerbi`) and the shared test fixtures (JSON)
- `app/src/main/kotlin/com/sqltip/app/`
  - `content/` JSON model and loader
  - `engine/` SQLite wrapper, statement splitter, grader, error explainer; `engine/dax/` the DAX interpreter
  - `progress/` progress model, merge, XP/streak/unlock rules, exam scoring
  - `sync/` account sync logic and the interfaces Firebase implements
  - `data/` Android storage, assets, Firebase
  - `ui/` Compose screens
- `app/src/debug/`, `app/src/release/` test shortcuts and the emulator switch (debug) and their no-ops
- `app/src/test/` JVM tests; `app/src/androidTest/` device tests
- `web/src/` `engine/`, `progress/`, `sync/` mirror the Kotlin packages; `ui/` screens and `style.css`. `web/test/` unit and rules tests, `web/e2e/` browser tests
- `firestore.rules`, `firebase.json`, `.firebaserc`
- `docs/` [architecture](docs/ARCHITECTURE.md), [content format](docs/CONTENT.md), [testing](docs/TESTING.md), [Firebase](docs/FIREBASE.md); [PRIVACY.md](PRIVACY.md), [CHANGELOG.md](CHANGELOG.md)

## Commands

`JAVA_HOME` must be `<path to JDK 21>` for Gradle. The Android SDK comes from `$ANDROID_HOME` or `local.properties` (not committed).

Never commit API keys or app ids. They live in `firebase.properties` and `web/.env.local`, both ignored by git ([setup](docs/FIREBASE.md#local-configuration)).

```sh
./gradlew testDebugUnitTest      # unit, content and parity tests
./gradlew lintDebug assembleDebug
./gradlew assembleRelease        # unsigned unless SQLTIP_KEYSTORE_PROPERTIES is set
ANDROID_SERIAL=<serial> ./gradlew connectedDebugAndroidTest -Psqltip.emulator=true

cd web && npm ci
npm run typecheck && npm test && npm run build
npm run test:rules               # needs the Firebase CLI and its Java version
npm run test:e2e                 # same, plus: npx playwright install --only-shell chromium
```

`-Psqltip.emulator=true` points a debug build at the local Firebase emulators; without it a debug build uses the real project. Debug builds are a separate app, `com.sqltip.app.debug`, so they and the device tests (which reset progress and uninstall it when done) leave an installed release alone.

## Rules

- Course content lives only in `content/`. No exercise text or SQL in Kotlin or TypeScript.
- Kotlin and TypeScript must behave the same. Change both, and keep `content/grading-cases.json` and `content/progress-cases.json` passing on both. Feedback texts are duplicated on purpose; keep them identical.
- `content/`, `engine/`, `progress/` and `sync/` stay free of Android classes (and `engine/`, `progress/`, `sync/engine.ts` of DOM ones) so they are testable.
- Grading is by result (or resulting table state), never by comparing query text. Category codes are stable: add, never rename.
- Unlocking is per track. The chosen track is a device setting, not part of synced progress.
- Numbers stated in analyst prompts, options and explanations must match the data: check them when a dataset or exercise changes. Do not claim more than the data shows (no causes from observed data, no "no effect" from a non-significant test).
- `merge(a, b)` must stay idempotent and commutative. Store facts; derive XP, stars, streaks and badges.
- A change to the stored progress format bumps `VERSION` on both platforms; older clients must never overwrite newer data.
- DAX: anything not modelled like real DAX answers `UNSUPPORTED`, never a value. Expected values in `content/dax-cases.json` come from SQL or by hand. Power BI names and claims are checked on Microsoft Learn (`docs/POWERBI-SOURCES.md`); no Microsoft logos; keep "not affiliated with Microsoft".
- Accounts stay optional. One account's data must never reach another account.
- Say "Log in", "Log out" and "Create account", not "Sign in". Google login is off unless configured (`googleWebClientId`, `VITE_GOOGLE_SIGN_IN`).
- Web: no `innerHTML` with dynamic data (build nodes with `h()`); the CSP in `firebase.json` allows no inline script or style.
- The look is shared: colours in `ui/Theme.kt` and `style.css`, icons and the mascot in `ui/Art.kt` and `ui/art.ts`. Change both. Text must meet WCAG AA on every chapter colour (tested).
- Animations are short, never delay input and are skipped when the system asks for reduced motion. State is never shown by colour alone.
- Quests, ranks, chapters and lock reasons are pure functions in `Rules` (both platforms); they store nothing.
- No analytics, no secrets or keystores in the repository. The Firebase client config ships inside the builds, so it is not a secret there, but it is still never committed (see above); the rules protect the data.
- Never test against the live Firebase project; use the emulators with a `demo-` project id.

## Adding an exercise or exam

1. Edit `content/units/*.json` or `content/exams.json` ([format](docs/CONTENT.md)). Never reuse or change an id: saved progress is keyed on it.
2. Run `./gradlew testDebugUnitTest` and `npm test` in `web/`. Both run every solution on every dataset variant.
3. If you add a grading behaviour, add a case to `content/grading-cases.json`.

## Memory

`gradle.properties` caps Gradle at 1536 MB and 3 workers, compiles Kotlin in-process and lets the daemon exit after 5 idle minutes; tests are capped at 640 MB and 2 forks. Run one heavy job at a time (Gradle build, or emulators with a browser) and `./gradlew --stop` when done. For the Firebase emulators set `JAVA_TOOL_OPTIONS=-Xmx384m`.

## Gotchas

- Android uses xerial `sqlite-jdbc`, not `androidx.sqlite`: the latter has no interrupt or progress handler. The `unpackSqlite` task copies its Android libraries into `jniLibs`.
- The web stops a runaway query by terminating the SQL worker (`engine/runner.ts`); Node tests use a progress handler instead.
- xerial's SQLite accepts `UPDATE/DELETE ... LIMIT`; the official WASM build does not, so such an answer gets a syntax error on the web only.
- SQLite accepts a bare column next to an aggregate, so the missing-GROUP-BY feedback is a heuristic in the grader.
- Each dataset variant adds rows (the `edge` variant also changes some stock). Data-changing tasks must use ids the variants do not use (50 and up is safe).
- kotlinx.serialization leaves default values out of the stored JSON; the TypeScript parser fills them in.
- `buildToolsVersion` is pinned; without it the Android Gradle plugin downloads an older one.
- On short screens with the keyboard open, `Page` drops the top bar (`cramped()`), or the editor is hidden. With the keyboard open in an SQL field the Check bar is hidden too: the quick-insert row has the run button.
- Web layouts are CSS only (43.75rem rail, 68.75rem two panes); `ui/game.ts` `twoPanes` must match the CSS breakpoint.
- The web feedback panel closes when the answer changes. Text fields also fire `change` when focus moves to the panel, so only radios are listened to for it.
