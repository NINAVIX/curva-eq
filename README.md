# Cuvra EQ

[Download the signed APK](https://github.com/NINAVIX/cuvra-eq/releases/download/v1.34/Cuvra-EQ-v1.34-release.apk) · [HTML preview](https://github.com/NINAVIX/cuvra-eq/releases/download/v1.34/Cuvra-EQ-v1.34-Preview.html) · [Release notes and source](https://github.com/NINAVIX/cuvra-eq/releases/tag/v1.34)

Cuvra EQ is an independent Android equalizer with music, movie and speech presets, custom curves, and a headphone status card. It uses Android audio effects. Shared-output EQ, surround and Bluetooth battery reporting depend on the phone, output and playback app.

The status card recognizes select Noise Airwave Max models by their Bluetooth names. Noise and Airwave Max identify compatible hardware. Cuvra EQ has no affiliation, sponsorship or endorsement from Noise or the phone manufacturers. The headphone illustrations are generic.

## Build

Use JDK 17, Gradle 8.11.1 and Android SDK Platform 35 with Build Tools 35.0.0. Set ANDROID_HOME to your local Android SDK directory.

```sh
gradle :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is under app/build/outputs/apk/debug. It installs as studio.headphonecurvelab.eq. The app requires Android 8 or newer. For a signed release build, configure the signing environment variables described below.

Open app/src/main/assets/index.html for a browser preview. Android audio and Bluetooth controls require the installed app. Run the preview tests with npm ci followed by npm test from qa.

## Privacy

Cuvra EQ has no accounts, ads, analytics, or developer-operated server. Presets, preferences and headphone status are processed on the device. Android grants access to the audio files and preset backups you select in its file picker. If you choose a cloud-backed file provider, that provider handles the file under its own terms.

Fetch presets makes HTTPS requests to GitHub. GitHub receives standard request information such as your IP address. The app does not include your audio, headphone status or custom presets in these requests. Remove local settings by clearing app storage or uninstalling the app. Backup files you explicitly exported are managed separately through your selected file provider.

## License

The project code and original artwork use the MIT license in [LICENSE](LICENSE). Third-party preset data and fixtures retain their upstream copyright and license notices. See [SOURCES.md](SOURCES.md) and the [bundled notices](app/src/main/assets/notices). This project was developed with AI assistance.

## Release signing

Version 1.34 uses version code 37 and application ID studio.headphonecurvelab.eq.

Set CUVRA_KEYSTORE to the absolute path of your private keystore, CUVRA_STORE_PASSWORD to its password, CUVRA_KEY_ALIAS to its alias, and CUVRA_KEY_PASSWORD to its key password. Then run the release checks and build.

```sh
gradle :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease
```

With these variables absent, Gradle produces an unsigned release APK for local development. Distribute a signed release APK. Keep the same signing key for future updates. Store the keystore and passwords privately.

Earlier APKs shared during development were debug signed. Export custom presets before uninstalling a debug build to install this release. Import that backup after installing.

## Appearance

Choose Noise Audio, Black AMOLED, Glass Effect or Solar. Solar draws visual inspiration from Nea Studio's Suno Brand and Product Design project on Behance. The app uses its own name and icon. Original generic headphone artwork is bundled for all supported model names.

## Playback compatibility

The graphic EQ uses the bands exposed by Android. Browser YouTube presets are available for music and speech. Shared-output processing, external audio sessions, surround and battery reporting vary by device and browser. Presets are tonal preferences without measured headphone calibration. Physical device playback checks for this release are pending.

The bundled presets and offline UI work without a network connection. The optional Fetch presets button retrieves reviewed source snapshots.
## Audio reliability

Presets retain their original frequencies and gains. Android bands are derived from that source each time a device layout changes. Editing a displayed band creates a custom curve on the displayed frequencies. Existing preset backups still import, and new custom backups retain the full source curve.

The System-wide EQ switch records the requested mode. If the device rejects shared-output processing, the effective session fallback is displayed separately. Transient attachment errors have three bounded retries, and route changes permit a fresh attempt. Returning EQ control triggers reapplication of the saved curve.

Audio, headphone and display updates are delivered to the WebView on changes while the activity is visible. Connected headphones, Android's reported output route and effect enablement are displayed separately. Browser signal processing still requires an audible device check.

Audio-session broadcasts require a valid session ID and package name. Close requests must match the recorded owner. Sender identity is checked when Android provides it. Older broadcasts provide declared ownership only.

## Versioning and CI

The app version and version code are defined in version.properties. GitHub Actions runs the UI checks, release lint, release unit tests and APK compilation. After those checks pass on main, the publish job verifies the prepared signed download checksums and publishes the version named in version.properties. An already published version is retained.

Generate the signed APK and matching source archive locally before updating the prepared downloads for a new version. Keep the release signing key outside the repository.
