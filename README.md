<p align="center">
  <img src="docs/app-icon.png" width="112" height="112" alt="Nautile app icon">
</p>

<h1 align="center">Nautile</h1>

<p align="center">
  <a href="https://github.com/ma-zilin/nautile/releases/latest"><strong>Download APK</strong></a> ·
  <a href="#features">Features</a> ·
  <a href="#build-from-source">Build from source</a>
</p>

<p align="center">Requires Android 12 or newer (API 31+)</p>

<p align="center">
  <img src="docs/screenshots/tasks.png" width="220" alt="Nautile task list showing priorities and due dates">
  <img src="docs/screenshots/schedule.png" width="220" alt="Nautile schedule showing events on a daily timeline">
  <img src="docs/screenshots/time-log.png" width="220" alt="Nautile time log showing recorded activities by category">
</p>

## Features

- **Tasks** — Organize tasks into GTD lists and projects. Set priorities and due dates, add tags, and find tasks through search.
- **Schedule** — Plan and edit events in day, three-day, and week views. Browse dates and filter events by tag.
- **Time tracking** — Run multiple timers, add time entries manually, and review totals by category for a day, week, month, year, or custom date range.

## Getting started

1. Open the [latest release](https://github.com/ma-zilin/nautile/releases/latest).
2. Under **Assets**, download the `.apk` file and open it on your Android device to install.

The release also includes `SHA256SUMS` for verifying the download.

## AI assistant

To use the optional AI assistant, open **Settings → DeepSeek Key** and enter your own DeepSeek API key.

Ask the assistant to find, create, edit, or delete tasks and scheduled events. Changes follow the permissions you set in the app. When a change requires confirmation, Nautile shows you the proposed action before applying it.

Nautile stores tasks, schedules, time logs, and chat history on your device. When you use the assistant, Nautile sends your message and the conversation context needed for the request to DeepSeek. If the assistant looks up tasks or events, relevant results may also be sent to DeepSeek. Your API key is encrypted on the device using a key protected by Android Keystore.

## Build from source

Install JDK 17 and Android SDK Platform 37. The repository includes the Gradle Wrapper.

```bash
./gradlew assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. To install it on a device connected through ADB, run:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

See [CONTRIBUTING.md](CONTRIBUTING.md) for verification and release instructions.

## Feedback

Report bugs or suggest improvements in [GitHub Issues](https://github.com/ma-zilin/nautile/issues). For bug reports, include your Nautile version, Android version, and steps to reproduce the issue.

Use the [security policy](SECURITY.md) to report a suspected vulnerability privately. See the [code of conduct](CODE_OF_CONDUCT.md) for community expectations and how to report behavior concerns.

## License

Nautile's source is available under the [MIT + No Claude License (MITNC-1.0)](LICENSE). Third-party components retain their respective licenses.

Version `v0.1.0` was published under the [MIT License](https://github.com/ma-zilin/nautile/blob/v0.1.0/LICENSE).
