# Transit Board

A fresh Kotlin + Jetpack Compose Android app for keeping favorite transit stops and routes close at hand.

## Build

```powershell
.\gradlew.bat :app:assembleDebug
```

## Local API Keys

`local.properties` is ignored by Git. Keep provider-specific keys separate:

```properties
PUBLIC_DATA_SERVICE_KEY=your-data-go-kr-key
SEOUL_BUS_SERVICE_KEY=your-seoul-bus-api-key
```

`PUBLIC_DATA_SERVICE_KEY` is for data.go.kr providers such as TAGO. The Seoul
bus sample uses `SEOUL_BUS_SERVICE_KEY`, which must have access to
`ws.bus.go.kr`.

## Development

Unless another emulator is explicitly requested, use the `Pixel_Fold_API_36` AVD
as the default emulator for running the app during development.
