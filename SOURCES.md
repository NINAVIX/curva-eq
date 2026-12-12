# Sound library and artwork

The generic headphone illustration and launcher icon were created for Curva EQ. The public distribution uses original generic artwork for all recognized headphone models.

## All ten EasyEQ built-in curves

Movie, Music, Voice, Voice Plus, Podcast, Night, Less Bass, Bass Boost, Treble Boost and Flat.

- Preset definitions: https://github.com/gzldc/EasyEQ/blob/5a969a8311a8ddfd62e715fd19d2af3127db5642/Sources/EasyEQCore/Preset.swift
- Frequency layout: https://github.com/gzldc/EasyEQ/blob/5a969a8311a8ddfd62e715fd19d2af3127db5642/Sources/EasyEQCore/BandLayout.swift
- License: MIT, copyright 2026 shishuai; full notice bundled in app assets/notices/EasyEQ-MIT.txt.

These ten published curves are included for different film-listening preferences. Only Movie is explicitly named a movie preset upstream; the others are speech or tonal choices suitable for trying with movies. The ten source frequencies are retained, with positive gains shifted down uniformly so the largest sampled gain is zero. Curves are interpolated to Android's available bands.

## Complete APO Editor voicing catalogue

- Definition: https://github.com/Eustakius/equalizer-apo-editor/tree/57378642104098aa094bd09f1d62ce21d2dceba3/presets/voicing
- License: MIT, copyright 2026 Eustakius; full notice bundled in app assets/notices/APO-Editor-LICENSE.txt.

The published parametric filters are evaluated using biquad response equations at ten sample frequencies, including the published preamp. This sampled curve is mapped onto Android's EQ bands. The original filters are not recreated exactly by the Android graphic equalizer.

## EasyEffects Movie Dialogue Boost

- Definition: https://github.com/M0Rf30/easyeffects-presets/blob/654f94b780183c2fa5c78ed002b288e15ffca20f/Movie%20Dialogue%20Boost.json
- License: MIT, copyright 2018 Matteo Iervasi; full notice bundled in app assets/notices/EasyEffects-MIT.txt.

Only the equalizer section is adapted, using its left-channel filter response at ten sample frequencies as a mono tonal shape. The upstream dynamics and other plugins are omitted. Positive sampled gain is shifted down uniformly. This is not equivalent to the complete EasyEffects processing chain.

## Refresh behavior

Fetch presets retrieves the MIT-licensed source snapshots linked above. All three sources are pinned to reviewed Git commits. To update a source, review its license and attribution at the new commit, update its bundled notice if needed, and update its pinned URLs in the Android and browser fetch paths. Each raw download path is checked against the same repository directory. Users can refresh all three sources or choose one. Data is parsed and validated; remote code is never evaluated. New identities discovered from the catalogue are added, cached and shown in the relevant categories. Cached or bundled values remain for any failed source. Presets already applied to the sliders stay unchanged until the user selects a refreshed preset. Restore bundled presets resets the library without changing the current EQ curve.

Native downloads use a background thread, TLS, connection/read timeouts, a 512 KiB catalogue/source limit and 64 KiB per APO entry and disabled redirects. Browser preview uses CORS fetch requests with a 15-second timeout. No arbitrary URL importer, account, analytics or upload is implemented. First installation works with bundled presets and the original headphone illustration even without internet.

Android's EQ range may further limit cuts. These changes preserve an approximate relative tonal balance and do not implement a true preamp, limiter, loudness normalization, surround decoder or dynamic range compression.

The current APO snapshot includes Bass Boost, Cinematic, Gaming - Positional, Music - Balanced, Music - Warm, Nahimic - Balanced, Night - Low Volume, Reference, and Vocal and Podcast. Supported biquads: PK, LSC, HSC and HPQ. Thirty-three Curva EQ tonal defaults are authored locally, including twelve additional bass variants. The locally authored presets use cuts up to 3 dB and boosts up to 1.5 dB. They are listening presets and have no measured headphone calibration.
