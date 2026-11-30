# OpenPanel for Android

OpenPanel is a native Kotlin and Jetpack Compose kiosk launcher for Android
phones, tablets and Google TV. It provides an approved app catalog, YouTube
channels, books and audio, and managed settings.

## Build

Use JDK 21 and Android SDK 36. From `android/`:

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

Release builds require your own signing credentials through
`OPENPANEL_KEYSTORE_FILE`, `OPENPANEL_KEYSTORE_PASS`, `OPENPANEL_KEY_ALIAS` and
`OPENPANEL_KEY_PASS`. Keep signing credentials outside the checkout.

## Offline settings builder

The config builder produces a managed settings JSON file for the app. It runs
locally in a browser and requires no server. With Node.js and npm installed:

```sh
npm ci
npm run typecheck
npm test -- config-builder
npm run build:config-builder
```

Open `config-builder/dist/index.html` to create or edit a configuration.

## Downloads and security

Signed APKs and checksums are available from
[OpenPanel releases](https://github.com/orgista/openpanel-releases/releases).
See [SECURITY.md](SECURITY.md) to report vulnerabilities and
[CHANGELOG.md](CHANGELOG.md) for release information.

## License

MIT. See [LICENSE](LICENSE).
