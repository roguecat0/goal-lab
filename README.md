# Little Often

A small Android and web app for one shared goal: **talk with a stranger**. Everyone with an account logs their conversations, sees their own progress, and compares on a leaderboard. Built with Kotlin Multiplatform and Compose Multiplatform, targeting Android 8.0+ (API 26), with a small self-hosted server.

This fork of [roguecat0/goal-lab](https://github.com/roguecat0/goal-lab) turns the original personal goal tracker into a shared goal with accounts and a leaderboard.

## Download

**[⬇ Download Little Often for Android (APK)](https://github.com/AggraHub/goal-lab/releases/latest/download/little-often.apk)**, or see all [releases](https://github.com/AggraHub/goal-lab/releases).

To install, open the downloaded file on your phone and allow installing apps from your browser or file manager when Android asks. Requires Android 8.0 or newer.

**Updates:** from version 1.3.0 on, the app checks this repository's releases once a day and offers new versions itself, or tap *Settings → App updates*. You confirm the install in Android's installer; your data is kept. (Version 1.2.0 or older: install the latest version once from the link above.)

The APK connects to the Little Often server at `oftenapp.aggra.eu`.

## Web

The same app also builds for the browser (Compose Multiplatform on Kotlin/Wasm) and is published to GitHub Pages by [`.github/workflows/web.yml`](.github/workflows/web.yml) on every push to `main`.

- **Try it without a server:** add `?demo` to the address (e.g. `https://<user>.github.io/goal-lab/?demo`). The app then talks to a demo server that runs inside the page, with a few made-up people on the leaderboard. Any username and a password of 8+ characters works. Demo data stays in that browser.
- **With the real server:** the page uses the repository variable `SYNC_URL` (default `https://oftenapp.aggra.eu`). The server must allow the site's origin: set `CORS_ORIGINS=https://<user>.github.io` on it (see [`server/README.md`](server/README.md#web-app)). Until then, logging in on the web shows "Couldn't reach the sync server".
- **One-time setup:** in the repository's Settings → Pages, set Source to "GitHub Actions".

Works in current Chrome, Edge, Firefox and Safari 18.2+. The first load downloads about 13 MB (less over the wire, compressed). On the web, the session token is kept in the browser's localStorage, and there are no in-app updates (reloading the page gets the latest version).

## Using the app

Use **Settings → Edit daily points** to select today or a past day. Add a conversation or remove the most recent entry for that day. Changes save immediately and count toward the selected month.

Log in or create an account. The app has three tabs:

- **Together** (opens first): the shared goal "Talked with a stranger". After a conversation with someone you don't know, tap *I talked with a stranger*: 1 point each, with Undo and no daily limit. Below it, a leaderboard ranks everyone on the server for this month or all time; your row is highlighted and ties share a rank.
- **Progress**: your own progress on the shared goal this month, in the original Little Often design: points gathered toward the monthly target, a pace chart, days left and points per day needed, a calendar with daily scores (tap a day to see its entries and remove one), and the daily distribution. The button at the bottom logs a conversation too. Each month starts fresh.
- **Settings**: appearance (light/dark/system), week start for the calendar, haptic feedback when logging, your account (sync now, log out), app updates, and privacy.

Days use the phone's local date. The shared goal's title, description, button text and scoring are defined on the server, so they can change without an app update.

## Data and privacy

Conversations are stored on your server under your account. Everyone with an account on that server sees your username and points on the leaderboard; nothing else about your entries is shared. Passwords are stored on the server only as salted scrypt hashes; the phone keeps a session token, never the password. Settings are kept on the phone and synced to the account. Logging out removes them from the phone. No ads or analytics. Once a day the app asks GitHub whether a newer release exists.

Earlier versions also had personal goals. Those are no longer shown, but nothing was deleted: personal goals already saved stay on the phone and in the account.

## Server

Everything container-related is in [`server/`](server): the sync server in `server/sync/` (Python standard library, SQLite) and a Compose file that runs it next to `cloudflared`, so it's reachable through a Cloudflare Tunnel without opening ports. See [`server/README.md`](server/README.md) for setup, managing accounts, changing the shared goal, and the API.

## Build and run

Requires JDK 17+ and Android SDK 36 (`ANDROID_HOME`, or `sdk.dir` in `local.properties`).

```sh
./gradlew :androidApp:assembleDebug :shared:testAndroidHostTest :androidApp:lintDebug
./gradlew :androidApp:installDebug
```

Web app: `./gradlew :shared:wasmJsBrowserDevelopmentRun` serves it with live reload; open it with `?demo` to use the in-browser demo server. `./gradlew :shared:wasmJsBrowserDistribution -PsyncUrl=https://goals.example.be` builds the static site into `shared/build/dist/wasmJs/productionExecutable/` (`sync.url` in `local.properties` works too).

Code layout: everything shared by Android and the web is in `shared/src/commonMain` (screens, sync, the journal). `androidMain` has the Android pieces (DataStore storage, HTTP, date formatting, the APK updater), `wasmJsMain` the browser ones (localStorage, `fetch`, `Intl` formatting, the demo server, a bundled Noto Serif font since browsers give Compose no system fonts).

Build settings that are not committed:

- `local.properties`: `sync.url=https://goals.example.be` builds the server address into the app, so the login screen doesn't ask for it. `update.repo=owner/repo` changes where the app looks for updates (default `AggraHub/goal-lab`).
- `.env` at the project root: release signing (`SIGNING_KEY_ALIAS`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_PASSWORD`, `SIGNING_KEYSTORE_BASE64`). With it, `./gradlew :androidApp:assembleRelease` produces a signed, R8-optimized APK. Every release must use the same key, or phones can't update.

To publish a version: raise `versionCode`/`versionName` in `androidApp/build.gradle.kts`, build the release APK, and attach it to a GitHub release as `little-often.apk`. Its release notes are shown in the app's update dialog.

## Verification

Host tests cover the sync merge, version comparison, and the journal model. The end-to-end script drives the installed app through UIAutomator against a real server: sign-up, logging with Undo, the leaderboard, Progress (target, pace, calendar, day sheet, bottom log button), Settings, restart and log out.

```sh
python3 scripts/android_e2e.py https://goals.example.be
```

It needs sign-up open on the server, creates two throwaway `e2e-…` accounts (and prints how to delete them), clears only Little Often's data on the device, and saves screenshots to `screenshots/current/`. It refuses to clear a release install unless you pass `--allow-release`.

## Design

The Calm direction: a mist/sage Material color scheme, serif headings, a dot calendar, standard Material navigation and controls, 48 dp minimum touch targets, system insets, dark mode and scalable text.
