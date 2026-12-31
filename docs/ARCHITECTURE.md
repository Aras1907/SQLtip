# Architecture

One Gradle module, one Activity. The UI is Compose; everything that decides something is plain Kotlin.

| Package | Role | Android classes |
|---|---|---|
| `content` | JSON model and `Content.load(read)` | no |
| `engine` | `Database`, `Sql`, `Grader`, `ErrorExplainer`, `Numbers`, `Charts`, `Steps` (build and order) | no |
| `engine/dax` | DAX lexer, parser, evaluator, matrix and grading | no |
| `progress` | `Progress`, `merge`, `Rules`, exam scoring, repository | no |
| `sync` | `SyncEngine` and the `AuthGateway` / `CloudStore` interfaces | no |
| `data` | SharedPreferences store, asset reader, Firebase implementations | yes |
| `ui`, `AppViewModel` | screens and state | yes |

## Screens

Four tabs: Learn (the map), Practice (review, quests, sandbox), Trophies and Profile. Lessons, exams, the sandbox and the privacy page are full screen with a close button. On Android the back stack is `["home"]`, plus the open tab, plus full-screen routes, so Back from a tab returns to Learn. Wide landscape screens have a side rail instead of the bottom bar. On the web the tabs are links (`#/`, `#/practice`, `#/trophies`, `#/profile`).

The map, the chapter colours, quests, ranks and the reason a level is locked come from pure functions in `Rules`. The combo count and the XP pop are display state and are not stored.

## Data flow

Screens read state from `AppViewModel` and call it. The view model grades on `Dispatchers.Default`, records the outcome through `ProgressRepository`, and publishes the `Grade` back to the screen. Navigation is a list of route strings kept in `SavedStateHandle`, so it survives process death, as do editor drafts.

## Grading and feedback

1. `Sql.split` removes comments and empty statements. Query tasks accept one read-only statement; data-changing and index tasks accept a script.
2. The script runs on a new in-memory database. An SQLite error goes to `ErrorExplainer`, which names the bad table or column, suggests the closest real name and spots likely keyword typos.
3. The result is compared with the reference solution's result: rows as a multiset (order only if the task says so), numbers with a tolerance, column names only if the task asks for them. Data-changing tasks compare the listed tables; index tasks check `EXPLAIN QUERY PLAN`.
4. A difference is classified (too many rows, duplicates, wrong order, `= NULL`, and so on) and any matching exercise-specific tip is attached.
5. A correct answer is run again on each dataset variant; failing there gives `HARDCODED`.

The codes are listed in [CONTENT.md](CONTENT.md#feedback-codes).

A number answer needs no database: it is parsed, compared with `answer` within `tolerance`, then with the exercise's traps.

## Tracks and charts

Units and exams carry a `track`; unlocking follows the order inside a track, while XP, level, streak and review span both. The chosen track is stored on the device only, so progress keeps its format and `VERSION`; older clients keep analyst records through a sync, because merge takes the union of unknown ids too.

`Charts` turns a query result into points, axis ticks and a text description; `ui/Figures.kt` draws it on a Compose Canvas and `ui/figures.ts` as SVG. There is no chart library.

## DAX

`engine/dax` (and `web/src/engine/dax`) is a small interpreter for the subset the course uses. The data model is read once from SQLite into memory. A measure is parsed, every name is checked, then it is evaluated once per matrix row and once for the total, on the base data and every variant. It bounds its own work (length, tokens, depth and a step budget), so no input hangs the app; the web allows 12 s for such a grading.

Anything outside the subset gives `UNSUPPORTED`, never a value. Differences from real DAX that a learner can meet:

- one true/false `CALCULATE` filter may test one column only, and of the aggregations it takes only those over a column or a table, not iterators such as `SUMX`;
- time intelligence works on the date column of the date table, needs dates without gaps, takes no third `TOTALYTD` argument, and refuses a row context;
- `RANKX` takes no value argument;
- no `&`, no `MIN`/`MAX` of text, and `NOT` needs brackets around a comparison;
- numbers are compared with a relative tolerance of one millionth.

## Runaway queries

Each `Database` has:

- an SQLite progress handler that aborts a statement after 2.5 s
- a cap of 500 result rows
- limits on value length (100 kB), database pages, and SQLite's heap (128 MB)
- `ATTACH` disabled

A database is discarded after each attempt, so the next one starts clean.

## Progress and merge

`Progress` holds only facts: solved exercises (with the XP earned and a mistake penalty), help used, mistakes, exam records, active days and reviewed items. XP, level, streak, stars, badges and medals are computed from it, so nothing can be counted twice.

A hint costs 5 XP and a revealed solution earns 0. Opening a finished level starts a new round with empty answers; each exercise keeps the higher XP and the lower penalty of the two results, the same choice `merge` makes, so a worse round loses nothing and XP never exceeds the base. The round itself is screen state and is not synced. A review earns 5 XP once per exercise. Each exam's XP is earned once.

`merge(a, b)` takes the union of the records and the better value of each field. A profile reset stores `resetAt`; a merge drops every record not newer than the latest reset, while newer work from either side survives. The function is tested for idempotence and commutativity. It is what account sync uses. The stored JSON carries a `version`.

## Accounts and sync

The same logic exists in `sync/SyncEngine.kt` and `web/src/sync/engine.ts`.

- Storage is one document, `users/{uid}`: `progress` (the JSON above), `schemaVersion`, `updatedAt`. No email address is stored in it.
- A sync is a transaction: read, `merge` with the local copy, write if different. It runs on login, app start and resume, and 1.5 s after a change; a failed one retries every 20 s. Local progress is never lost by a failure.
- A document with a newer `schemaVersion`, or one that cannot be read, is left alone.
- The device remembers which account its data belongs to (`owner`). A guest's progress merges into the account that logs in (the guest's own reset marker is dropped, so it cannot wipe the account). Data owned by one account is discarded, never merged, when another logs in.
- Logging out syncs first, warns if that fails, then empties the device. An expired session keeps the data until the same user returns or removes it.
- Before each sync the login is re-checked, so a device does not recreate data of an account deleted elsewhere.
- A reset is a `resetAt` time that reaches the cloud through the same merge.
- Login is optional: email and password, or Google where configured. Email and password are entered on their own screen (`#/login`); the password is never kept in state or storage.
- Deleting an account asks for the password again (or for Google, before anything else, while the browser still allows the popup), deletes the document, then the login, then the local data.
- Firestore runs without a disk cache, and Android cloud backup is off, so no second copy can come back under another account.

Known limits: reset and merge compare device clocks, so a badly wrong clock can keep or drop records wrongly; guest work older than a reset made on the account is dropped on login.

## Web app

`web/src` mirrors the Kotlin packages and reads `content/` at build time. SQLite is the official WASM build in a Web Worker, in memory, with the same row, value, page and heap limits; a request running over 2.5 s terminates the worker and starts a new one. Routes are in the URL hash, so back and reload work without server rewrites. All text is inserted as text nodes. The layout is one DOM tree arranged by CSS: bottom tabs on phones, a side rail from 700 px, and from 1100 px a labelled side navigation, a side column beside the map and two panes for lessons, exams and the sandbox; large monitors scale the root font size. Drawings are inline SVG and layout uses classes, because the policy allows no inline style.

## Exam timer

Starting an exam stores a session with a wall-clock deadline and the answers so far. The screen only displays `deadline - now`, so rotation, backgrounding and restarts do not pause or reset it. If the deadline has passed when the session is next shown, it is submitted automatically. Changing the device clock changes the remaining time.
