# Testing

## JVM tests

```sh
./gradlew testDebugUnitTest
```

| Class | Covers |
|---|---|
| `PaletteTest` | contrast of every chapter colour, light and dark |
| `ContentTest` | every exercise and exam question on every dataset variant: solutions pass, broken starters fail, ordered results are stable, multiple-choice and number answers match the database, traps do not overlap answers, every DAX solution passes and starter fails, every combination of every build task is graded and explained, order tasks are reachable, charts and data tables have sane data, ids are unique |
| `GradingCasesTest` | `content/grading-cases.json`, with every feedback code covered, and chart layout and descriptions |
| `DaxCasesTest` | `content/dax-cases.json` |
| `EngineTest` | splitting and tokenizing, runaway and memory guards, error explanations |
| `ProgressTest` | XP, levels, streaks, stars, unlocking, exam scoring and deadline, persistence, merge and reset |
| `ProgressCasesTest` | `content/progress-cases.json` |
| `GoogleSignInTest` | messages for Credential Manager failures; account messages identical to the web |
| `SyncEngineTest` | sync with fake auth and cloud: guest merge, account switching, offline, expiry, newer data, reset, deletion |

The report is in `app/build/reports/tests/`.

## Web tests

In `web/`:

```sh
npm run typecheck
npm test              # shared grading, DAX and progress cases, CSV files, every solution on every variant, limits, sync, worker timeout
npm run test:rules    # firestore.rules against the Firestore emulator
npm run test:e2e      # builds the site and drives it in headless Chromium
```

The last two need the Firebase CLI on `PATH` with the Java version it requires, and `npx playwright install --only-shell chromium`.

`test:e2e` serves the build through the hosting emulator with the headers from `firebase.json` (the policy additionally allows the local emulators) and fails on any console or policy error. It covers lessons and feedback, the tabs and the map, keyboard-only play, combo, level complete and level-up, replaying a finished level, quests, boss results, reduced motion, colour contrast, the sandbox timeout, the data analyst track, the Power BI track (data model, CSV links, a unit with all new types by keyboard, an exam, 320 to 2560 px in light and dark), exams, accounts and sync between two browser contexts, the login screen and header button, Google login against the Auth emulator's popup (cancelled, blocked, success, deletion), the layout from 320 to 2560 px, and takes screenshots at 320 px, 390 px and desktop width in light and dark into `web/e2e/output/screenshots/`.

## Device tests

```sh
ANDROID_SERIAL=<serial> ./gradlew connectedDebugAndroidTest -Psqltip.emulator=true
```

`MainFlowTest` covers a wrong then right answer, combo, level complete and level-up, replaying a finished level, tabs, Back and close, a locked node, quests, a failed and a passed boss fight, reduced motion, a runaway query in the sandbox, activity recreation, the reset dialog, a number exercise and a chart of the analyst track, the login screen and the header button. It runs on the debug app (`com.sqltip.app.debug`), resets its progress and uninstalls it afterwards; an installed release is not touched.

## Debug shortcuts

Debug builds only:

```sh
# complete everything needed to open an exam: bronze, silver, gold, pro, analyst-1, analyst-2, analyst-pro, bi-1, bi-2 or bi-pro
adb shell am start -n com.sqltip.app.debug/com.sqltip.app.MainActivity --es debug_unlock silver
# leave 20 seconds on the running exam
adb shell am start -n com.sqltip.app.debug/com.sqltip.app.MainActivity --ei debug_exam_seconds 20
```

`debug_unlock` records the earlier exams of the same track as passed with 100%.

## Manual checklist

1. First launch: the map shows level 1 as START, everything else locked; a locked node says what opens it.
2. A correct answer, a wrong one and a typo (`FORM`) each give the right feedback.
3. A hint costs 5 XP; after 3 failures the solution is offered.
4. Finish a unit: the level-complete screen appears, stars land and the next node opens.
5. Sandbox: run an endless recursive `count(*)`, then a normal query.
6. With the keyboard open: the quick-insert row and run button are reachable, in portrait and landscape.
7. Rotate, use a large font (up to 2x), switch dark and light, turn animations off.
8. Force-stop and relaunch: progress is kept. With the app in the background, `adb shell am kill com.sqltip.app.debug`, reopen: screen and draft are restored.
9. Exam: pass, fail and retry, let the timer expire, leave midway, restart the app during an attempt.
10. Profile: reset asks first and clears everything.
11. Accounts, on a debug build made with `-Psqltip.emulator=true` and `firebase emulators:start --project demo-sqltip --only auth,firestore` running: create an account with guest progress, see it in the web client and back, log out, use it offline as a guest, airplane mode then reconnect, delete the account.
12. Power BI track: the course switch at 2x font and in landscape; a measure, a build and an order task with the keyboard and a screen reader; the data model.
13. Analyst track: switch tracks and restart the app; each chart kind in light, dark and a large font; a number question with the keyboard open.
14. Google login, where configured, against the real project (the Auth emulator does not test Credential Manager): log in, cancel, a device without a Google account, log out, delete the account.

When scripting with `adb`, note that Back (`keyevent 4`) leaves the screen if the keyboard is already hidden.
