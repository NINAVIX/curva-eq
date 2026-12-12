# Cuvra EQ 1.34

## Improvements

- Presets and A/B comparisons retain the full source curve across EQ band layouts and app restarts.
- EQ settings are reapplied when effect control returns.
- Temporary EQ and surround attachment failures use bounded retries.
- System-wide preference is retained during session fallback.
- Connection, output route and EQ enablement have separate status messages.
- Audio-session broadcasts are validated against recorded owners and available sender identity.
- Visible UI state is updated on events instead of the one-second native polling loop.
- Java, UI scripts and tests are formatted for maintenance.
- Release automation reads the shared version configuration and verifies prepared download checksums.

## Installation

Android 8 or newer with an updated Android System WebView.

This APK uses the same release signing key and application ID as version 1.33, so it can update that release in place. Older debug builds with a different certificate require exporting custom presets before uninstalling and reinstalling.

## Validation

Release lint, unit tests and UI/bridge regression checks are run for this release. Device acceptance tests are compiled. Physical headset recovery, browser playback and level-matched listening checks remain pending because no test phone is connected.
