# Changelog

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
