# Data Preservation Rules

These rules are mandatory for every agent and every task in this repository.

## Never remove data

- Never run any operation that deletes, clears, resets, uninstalls, overwrites, or otherwise risks removing user data, application data, databases, database rows, files, backups, or device state.
- Never run `adb uninstall`, `adb shell pm uninstall`, `adb shell pm clear`, app-data reset commands, destructive database migrations, or equivalent operations on any connected device.
- Never run `connectedAndroidTest`, `connectedDebugAndroidTest`, or another test task against a physical device. Android test tooling may uninstall the target application after the test and delete its private data.
- Never delete workspace files or clean build/device state as an incidental troubleshooting step.
- Do not assume `adb install -r`, a test runner, or another tool preserves data. Verify that an operation is non-destructive before running it.
- If a requested task appears to require data removal, stop. Explain the risk and use a non-destructive alternative; do not perform the removal yourself.

## Device safeguards

- Treat every physical device as containing irreplaceable data.
- Before any ADB install or test command, identify the target serial and confirm that the exact command cannot uninstall, clear, replace, migrate, or reset existing app data.
- Run instrumentation tests only on a disposable emulator created for testing, and never when a physical device could be selected automatically.
- Prefer read-only inspection. Do not copy a current database back onto a device or replace it unless the user has supplied a verified backup and explicitly established a separate safe procedure.

These constraints take priority over convenience, test automation, cleanup, and build-tool defaults.
