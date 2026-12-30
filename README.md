# Transit Board

Transit Board is a Kotlin and Jetpack Compose app for tracking arrivals at
favorite stops and checking bus and rail disruptions along saved journeys.

The release APK uses credentials already configured on the device. A fresh
installation has no provider keys. In-app key entry is still in development,
so live data is unavailable on a new installation without provisioned keys.

## Build

`com.hsk.transitboard` is the release app. The independently installed
`com.hsk.transitboard.debug` is labeled **Transit Board Debug**. It has
its own app data and Keystore entries. Only the release checks GitHub.

![Launcher icon and themed previews](docs/transit-board-launcher.png)

```powershell
.\gradlew.bat :app:assembleDebug
```

## App updates

Open **도착 정보 → 설정** to see the installed version beside **앱 정보**.
Tap **앱 정보** for the build number. On a release build, **업데이트 확인**
checks GitHub immediately, even during the automatic check interval.
Installation requires a separate tap. **GitHub 릴리스 노트** opens the
installed version's notes or those of a newly offered update.

Transit Board checks the latest public GitHub Release when the main screen
opens. After a successful check with no update or a dismissal, hsk-updater
waits six hours before checking again on a subsequent launch. The preview
APKs have no network or package installation permissions.

Keep the bundled `hsk-maven/` directory with the project. The plugin reads
the GitHub repository from `GITHUB_REPOSITORY` or the Git remote `origin`.
For a source archive or a separate release repository, set
`hskUpdater.repository=owner/repo` in `gradle.properties`.

For a normal update on the Windows signing workstation, increase
`versionCode` first, then build an unsigned release and sign it under
the Windows account that created the release key.

```powershell
.\gradlew.bat :app:assembleRelease
.\scripts\Sign-TransitBoardRelease.ps1
```

For an isolated Gradle output directory, pass the unsigned APK to
`-UnsignedApk`. Use a fresh `-OutputDirectory` for a local rebuild of
the same version. The signing helper checks the application ID, manifest
and signing certificate. It refuses to replace an existing artifact.
The private signing material lives outside the repository under
`$HOME/.android/transitboard-release`. Protect the keystore and an
independent secure recovery copy of its password. The DPAPI file alone
is tied to the originating Windows account and computer.

Release builds use R8 to shrink, optimize and obfuscate code. Keep
`app/build/outputs/mapping/release/mapping.txt` privately with the matching
version code and APK checksum so you can retrace crash reports. Verify
startup, saved stops, live arrivals and update checks on the optimized build.

For each public release, attach only
`app/build/outputs/hsk/release/com.hsk.transitboard-<versionCode>.apk`
to the latest stable GitHub Release. The tag and release notes appear in
the confirmation dialog. Neither command uploads any files. Never publish
debug builds, one-time signing transition artifacts, or private signing material.

## Local API keys

The build does not embed provider keys. The app loads them on startup from
`ApiKeyRepository`, which encrypts them with Android Keystore and stores the
ciphertext outside automatic backups. Existing keys in `local.properties` are
left in place and are no longer a source of credentials.

Key entry in Settings is pending. Before updating an installation that used
keys embedded in the APK, check whether the device has encrypted credentials.
An update preserves app data but cannot import a key from the prior APK.
Without a configured key, the corresponding live service is unavailable.

### Credential checks on a debug device

The debug build includes a shell-only provider. Replace the serial and Android
user below with the verified target. The status check reads the encrypted
store locally and returns no key material.

```text
adb -s <serial> shell content call --uri content://com.hsk.transitboard.debug.credentials/seoul --user <user> --method status
```

If the result is `missing`, obtain explicit permission before importing the
Seoul key. The provider accepts a single raw key via the standard input of
`adb shell -T content write` on the same URI, serial and user. Use a private
pipe without a trailing newline. Never put the key in command arguments,
logs or the APK. The import only initializes an empty store. Wait for
`configured` before opening the app.

With the user's permission, a device that has only the Seoul bus key can
receive the remaining four keys together. Use the same shell-only input
pipe with the URI `content://com.hsk.transitboard.debug.credentials/additional`.
Send a UTF-8 JSON object with the following fields through standard input.

| Field | Local property |
| --- | --- |
| `publicData` | `PUBLIC_DATA_SERVICE_KEY` |
| `seoulOpenData` | `SEOUL_OPEN_DATA_SERVICE_KEY` |
| `seoulSubway` | `SEOUL_SUBWAY_SERVICE_KEY` |
| `its` | `ITS_API_KEY` |

The importer rejects incomplete sets and existing values. It preserves the
Seoul bus file, encrypts the new set separately and compares all five values
after reading them back. Use `--method keyStatus` to check the five presence
flags locally without contacting a provider. The app reads the combined set
on startup. Registration does not validate subscriptions or service access.
The Seoul open data and subway endpoints use HTTP, which exposes those keys
in transit when querying these services.

With permission to send the Seoul bus key over HTTP to `ws.bus.go.kr`, use
`--method verify470` in the command above to check the public route, stops
and arrivals. HTTP exposes the key to network observers. Redirects are
disabled. The check uses no saved stops or device location. Only
`live_arrivals` confirms an actual vehicle response. The release build
does not include this provider.

For an authorized live check, replace `status` in the command above with
one of the following methods. Each uses the key loaded on the device and
a fixed public example. Obtain permission for the specific destination and
protocol before running a check. No saved routes or device location are used.

| Method | Destination and example | Successful response |
| --- | --- | --- |
| `verifyGbis` | HTTPS `apis.data.go.kr`, Gyeonggi 1000 | Code 0, route counts including exact matches |
| `verifyTago` | HTTPS `apis.data.go.kr`, Incheon 8 | Code 00, route counts including exact matches |
| `verifyNotices` | HTTP `openapi.seoul.go.kr:8088`, first page only | Code 00, first page size and reported total |
| `verifySubway` | HTTP `swopenapi.seoul.go.kr`, Seoul Line 2 | Code INFO-000, position rows and distinct trains |
| `verifyIts` | HTTPS `openapi.its.go.kr:9443`, City Hall to Gwanghwamun | Code 0, parsed incidents and local request count |

The two HTTP checks expose keys in transit. Each method above makes at most
one request. ITS uses the app's existing quota journal. An empty successful
response is valid. A cached response or a blocked request returns
`no_live_result_...` and does not verify the key against the server.

## Development

Unless another emulator is explicitly requested, use the `Pixel_Fold_API_36` AVD
as the default emulator for running the app during development.
