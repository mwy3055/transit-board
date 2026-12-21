# Data Preservation Rules

These rules are mandatory for every agent and every task in this repository.

## Never remove data

- Never run any operation that deletes, clears, resets, uninstalls, overwrites, or otherwise risks removing user data, application data, databases, database rows, files, backups, or device state.
- Never run `adb uninstall`, `adb shell pm uninstall`, `adb shell pm clear`, app-data reset commands, destructive database migrations, or equivalent operations on any connected device.
- Never run `connectedAndroidTest`, `connectedDebugAndroidTest`, or another test task against a physical device. Android test tooling may uninstall the target application after the test and delete its private data.
- Never delete workspace files or clean build/device state as an incidental troubleshooting step.
- Do not assume `adb install -r`, a test runner, or another tool preserves data. Verify that an operation is non-destructive before running it.
- If a requested task appears to require data removal, stop. Explain the risk and use a non-destructive alternative; do not perform the removal yourself.

## Explicitly authorized APK updates

- As a narrow exception to the overwrite restriction above, an agent may replace the installed APK on a physical device when the user explicitly requests or approves that installation or update. A direct request to install the latest APK on the only connected device counts as approval for that update. Do not ask again for the same action. A build request alone grants no installation permission.
- Scope approval to the requested build, device and Android user. Identify the serial and profile, verify the package ID and signing certificate match, rule out a downgrade, and confirm the update requires no app-data migration or reset. Stop if the target is ambiguous or a check fails.
- Use a data-preserving in-place update such as `adb -s <serial> install --no-incremental --user <user-id> -r <apk>`. Verify the installed APK against the requested build afterward.
- Approval covers only the APK replacement. All safeguards for user and app data remain in force. Never fall back to uninstalling, clearing data, or resetting the device if the update fails.

## Device safeguards

- Treat every physical device as containing irreplaceable data.
- Before any ADB install or test command, identify the target serial and confirm that the exact command cannot uninstall, clear, replace, migrate, or reset existing app data.
- Run instrumentation tests only on a disposable emulator created for testing, and never when a physical device could be selected automatically.
- Prefer read-only inspection. Do not copy a current database back onto a device or replace it unless the user has supplied a verified backup and explicitly established a separate safe procedure.

These constraints take priority over convenience, test automation, cleanup, and build-tool defaults.

## Codex builds on Windows

Build directly from this repository root. Keep the following overrides local to the build process so Android Studio and other projects retain their settings.

- Run Gradle with **Eclipse Temurin 21**. Set `JAVA_HOME` and pass `"-Dorg.gradle.java.home=$env:JAVA_HOME"`. The tested runtime is under `$HOME/.vscode/extensions/redhat.java-*/jre/21.*-win32-x86_64`. Resolve the installed path at runtime. The Android Studio JBR reported `File.canWrite() == false` here even though Windows allowed writes.
- Compile with **Zulu JDK 17** at `C:/Program Files/Zulu/zulu-17`. Pass `"-Porg.gradle.java.installations.paths=C:/Program Files/Zulu/zulu-17"` and select `java.toolchain.languageVersion.set(JavaLanguageVersion.of(17))` for the app in a session-only Gradle init script. The Gradle daemon requires Java 21.
- Use a writable Gradle user home and project cache. Reuse cached dependencies with `GRADLE_RO_DEP_CACHE=$HOME/.gradle/caches` and `--offline` when available. Keep generated sources and isolated build outputs on the same drive as the checkout for KSP. Avoid copying the project or creating a new Gradle cache per build.
- If `$HOME/.android` is read-only, set a writable `ANDROID_USER_HOME` and use `androidComponents.finalizeDsl` in the same init script to point the debug signing config's `storeFile` at the existing `$HOME/.android/debug.keystore`. Preserve the signing identity. Never generate a replacement key.
- Verified with `.\gradlew.bat :app:prepareDebugUpdate` using these overrides. Use a fresh output path if the target APK already exists.
