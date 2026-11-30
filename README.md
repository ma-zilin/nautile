# Nautile

Nautile is a personal planning, time-tracking and review app for Android. It keeps todos, schedules, time logs and AI-assisted conversation in one local data model, so a day can be planned, recorded and reviewed without switching between several tools.

The app is intentionally small and focused. It does not run a language model locally; AI chat uses the user's own DeepSeek API key, stored in Android Keystore. The repository is the clean open-source source tree; course reports, verification archives and process evidence are not part of it.

## Features

- **Todo**: GTD lists, projects, priorities, due dates, tags, search, swipe actions and bottom-sheet editing.
- **Schedule**: day, three-day and week views, tag filtering, date strip, create/edit/delete.
- **Time log**: parallel timers, manual backfill, day/month/year/custom statistics.
- **AI chat**: streaming DeepSeek replies, stop generation, local conversation history.
- **Settings**: default page, predictive back, tag and category management, AI key and permissions.

## Build

Requirements: JDK 17, Android SDK with compileSdk 37, Gradle wrapper 9.6.0.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A release build reads signing properties from outside the repository; when absent, the release variant is skipped. The app requires Android 12 (API 31) or later.

## Configuration

Open **Settings → DeepSeek Key** in the app and enter your own API key. Do not commit real keys. Room schemas are under `app/schemas/`; database migrations are explicit and covered by tests.

## Repository layout

```text
app/        Android application and tests
gradle/     Gradle wrapper
scripts/    Static checks and verification helpers
```

## License

MIT. See [LICENSE](LICENSE).
