# Firebase

Project `sqltip`, free Spark plan: Authentication, Cloud Firestore (eur3) and Hosting. No Cloud Functions, no Analytics.

## Console setup

- Authentication: Email/Password enabled. Keep "email enumeration protection" on, so that responses do not reveal whether an address is registered.
- Firestore: created in eur3. Its rules come from `firestore.rules`.
- Hosting: the default site, https://sqltip.web.app.

## Local configuration

API keys and app ids are not in the repository. Copy the templates and fill them in from the Firebase console (Project settings):

```sh
cp firebase.properties.example firebase.properties   # Android
cp web/.env.example web/.env.local                   # web
```

Git ignores both files. Release and production builds stop if a value is missing; tests and emulator builds work without them. The built site and APK still contain these values, because a Firebase client cannot work without them. They are not passwords: access is controlled by the rules, and the keys should be restricted as described under "API keys".

## Rules

`users/{uid}` can be read, written and deleted only by that signed-in, non-anonymous user. It holds exactly `progress` (text, at most 200,000 characters), `schemaVersion` (1 to 1000, never decreasing) and `updatedAt` (server time). Listing and every other path are denied. Test with `npm run test:rules` in `web/`.

## Emulators

```sh
export JAVA_TOOL_OPTIONS=-Xmx384m
firebase emulators:start --project demo-sqltip --only auth,firestore
```

Ports: Auth 9099, Firestore 8080, Hosting 5000. A `demo-` project id cannot reach any real service.

- Android: build with `-Psqltip.emulator=true`. The app then uses `10.0.2.2` (the host seen from the Android emulator). Cleartext traffic is allowed to that address in debug builds only.
- Web: `npm run build:e2e` makes a build in `web/dist-e2e` that uses `127.0.0.1`. `npm run test:e2e` does all of it.

## Deploy

```sh
npm ci --prefix web
firebase deploy --only firestore:rules --project sqltip
firebase deploy --only hosting --project sqltip     # builds web/ first
```

Deploy the rules before the site. After deploying, open the site, check the browser console for policy errors, and try creating and deleting a test account.

## API keys

Optional hardening in Google Cloud console, Credentials. It has not been tried with this project, so test sign-in and sync after each change.

- Web key: HTTP referrers `https://sqltip.web.app/*` and `https://sqltip.firebaseapp.com/*`.
- Android key: Android apps, package `com.sqltip.app` with the SHA-1 of the release certificate (for debug builds, add `com.sqltip.app.debug` with the debug certificate). A debug build made without the emulators cannot sign in until that package is allowed.
- Both: restrict to Identity Toolkit API, Token Service API and Cloud Firestore API.

## Google login (optional)

"Continue with Google" appears only when it is configured. The client id is not committed.

1. Enable the Google provider in Authentication.
2. Android: add the SHA-1 and SHA-256 of the signing certificates (debug and release) to the Android apps in project settings. In `firebase.properties` set `googleWebClientId=` to the web client id that Firebase created for the provider.
3. Web: in `web/.env.local` set `VITE_GOOGLE_SIGN_IN=true`. The content security policy in `firebase.json` already allows what the popup needs: `https://apis.google.com` in `script-src` and `frame-src https://sqltip.firebaseapp.com`.
4. Test login, log out and account deletion (it asks Google again) on both platforms.

The web flow is tested against the Auth emulator only, and the Android flow has not been run against Google. With the real service, a Google login for a Gmail address whose password account never verified its email can replace the password login; the account and its progress stay the same.
