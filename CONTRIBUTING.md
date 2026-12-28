# Contributing to Nautile

## Make a contribution

1. Search [GitHub Issues](https://github.com/ma-zilin/nautile/issues) for an existing discussion. For a substantial feature or architecture change, open an issue to discuss the scope before writing the patch.
2. Fork the repository and create a branch from `main` in your fork. Keep the contribution focused and run the checks below.
3. Open a pull request against `ma-zilin/nautile:main`. Describe the change, link any related issue, and report which checks passed or are still pending. Explain any effect on existing data or upgrades. For UI changes, include screenshots or a recording when they help show the behavior.

Use the [security policy](SECURITY.md) to report suspected vulnerabilities privately. The [code of conduct](CODE_OF_CONDUCT.md) describes expected behavior and where to report a concern.

## Run the checks

Install JDK 17 and Android SDK Platform 37. From the repository root, run:

```bash
bash scripts/verify.sh local
```

The script builds the Debug APK and instrumentation test APK, runs JVM unit tests and Lint, and checks Room schemas. Run `VERIFY_CONNECTED=1 bash scripts/verify.sh device` with a connected device or emulator to execute instrumentation tests. Include the device and Android version in the PR when reporting a device result.

GitHub Actions runs the same verification script for pull requests to `main` and pushes to `main`. Logs and JVM test results are available under the `android-verification` artifact. `CI Gate` requires Android verification to succeed. The workflow compiles instrumentation tests. Device execution is a separate check.

## Releases

The [v0.1.0 release](https://github.com/ma-zilin/nautile/releases/tag/v0.1.0) establishes the APK and `SHA256SUMS` format for Android releases.

1. Update `versionName` and increment `versionCode` through a pull request. Use the resulting `main` commit once `CI Gate` passes.
2. From a clean checkout of that commit, run `./gradlew :app:assembleRelease` with the existing local signing setup in `~/.config/nautile/keystore.properties`.
3. Verify the APK signature with `apksigner verify --print-certs`. Check that the signing certificate matches the previous release and that the package ID, build number, and version match the intended update.
4. Name the artifact `Nautile-v<VERSION>.apk` and generate `SHA256SUMS` from that file. Use a `v<VERSION>` tag pointing to the exact commit. Attach both files to a draft GitHub Release and record the commit and changes in the release notes.
5. Before publishing, verify that the draft's tag targets the tested commit, its APK has the checked signature and version, and `sha256sum -c SHA256SUMS` succeeds for the APK. Record any applicable device or upgrade results. Immutable Releases locks the tag and assets on publication. Publish corrections as a new version with a higher `versionCode`.

## Major rewrites

Develop and verify the replacement on a separate branch in this repository. During the transition, have `CI Gate` require both Android and replacement platform checks before switching implementations on `main`. If the replacement will update existing Android installations, verify upgrade and recovery using a representative database from the old app with tasks, scheduled events, and time logs.
