# Changelog

## 1.4.2

- Tasks, hints, lesson cards and the explanations after an answer are written in plainer English. More tasks name the table to use and the columns to show.
- Clearer feedback on wrong SQL and DAX answers, and clearer exam warnings.
- Web: line breaks in longer tasks are kept.

## 1.4.1

- "Practise again" on a finished level now starts a new round with empty answers. A better result raises its stars and XP; a worse one changes nothing.

## 1.4.0

- Power BI course, chosen with the course switch beside SQL and Analyst: 12 units and three exams (Power BI I, II and Pro, 80% to pass) on a new retail star schema. It unlocks on its own; XP, level, streak and daily review are shared. SQLtip is not affiliated with Microsoft.
- Three new exercise types: write a DAX measure (checked by the values it gives, on every variant of the data), fill the boxes of a dialog or visual with a live preview, and put steps in order. Feedback on every mistake.
- A data model view with relationships, measures and every table with its row count.
- "Try it in Power BI Desktop" steps in each unit, with the course data as CSV files on the website.
- Two badges: Report builder and Power BI Pro.
- The "Data analyst" switch is now labelled "Analyst".

## 1.3.1

- A wrong answer now has a "Show answer" button. It shows your answer beside the right one, your result beside the expected result with the first differing row marked, and the explanation. It costs the XP, as before, and the button says so. The exam review shows the same for every question you got wrong or left empty.
- When only the sort order is wrong, the feedback now says what is wrong with it, for example which column ORDER BY must list first.
- Tasks, hints and some messages were rewritten in plainer words. Each task now says which columns to show, in which order, and how to sort.
- The schema now shows every row of every table. Before, it showed only the first 4 rows without saying so, which made some choice questions impossible to answer correctly. Each table states its row count, tables open and close, and a table with more than 50 rows has a "Show all" button.
- In tables, NULL and empty text look different, and long values are no longer cut off.
- Answers that were wrongly accepted are now rejected. SQL exercises are also checked on a second set of changed data with ties, values exactly on a limit, repeated names and NULLs.
- A change task now also fails if it changes a table it was not asked to change. The upsert task needs `INSERT`, the order cancellation needs a transaction, and the date range task no longer accepts functions on the date or `GLOB`.
- Web: text in "double quotes" is read as text when no column has that name, as it already was on Android.
- A transaction with `SAVEPOINT` and `RELEASE` is accepted.
- Clearer feedback: no tip when a query did not run, no "missing GROUP BY" advice where it did not apply, and a hint about column order.
- Clearer wording in the units on outer joins, common table expressions and streaks of visit days.

## 1.3.0

- Log in is easy to find: a button in the header of every tab while logged out, an avatar with an account menu and "Log out" while logged in. The account card is at the top of the profile.
- A full login screen with "Log in" and "Create account", a show-password button and "Continue as guest". "Sign in" is now called "Log in".
- "Continue with Google", shown only in builds that configure it.
- The web app uses the whole monitor: side navigation, a column for level, quests and review beside the map, and lessons, exams and the sandbox in two panes.
- Fixed: stray and cut-off dots on the level map, squashed round nodes on Android, a dot on the empty level ring, "Skip" alone on its own line, and the feedback panel covering the lesson on large screens.

## 1.2.0

- New game-like interface on Android and the web: four tabs (Learn, Practice, Trophies, Profile), a winding level map in chapters with their own colours, and a mascot.
- Lessons start with a briefing, show progress in segments and answer each check in a panel with the full explanation, XP earned and a combo count. A finished unit gets its own screen with stars and level-ups.
- Exams are boss fights: the boss's health drains by your score. Pass marks, grading and XP are unchanged.
- Three daily quests, derived from today's progress. Rank titles by level.
- Short animations and haptic feedback, both following the system settings.
- New app icon. Progress, sync and content are unchanged.

## 1.1.0

- Data analyst track: 12 units and three exams on a new product analytics dataset, chosen with a switch on the home screen. It unlocks on its own; XP, level, streak and daily review are shared.
- New exercise type answered with a number, with feedback for typical mistakes.
- Bar, line, scatter and histogram charts in questions, with a text description for screen readers.
- Two badges: Analyst and Analyst Pro.
- Android: debug builds install as `com.sqltip.app.debug`, beside the release app.

## 1.0.1

- Android: the sandbox refuses the database driver's `backup` and `restore` commands, which could read and write files in the app's own storage.
- Web: signing out in one tab also clears unsaved query text in other tabs.
- Firebase keys and app ids moved out of the source into local files.

## 1.0.0

- SQL course: 12 units, four timed exams, XP, streaks, stars, badges, daily review, sandbox and schema viewer.
- Android app (8.0 and newer) and web app.
- Optional email and password accounts that sync progress between devices; password reset and account deletion.
