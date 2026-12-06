# Third-party notices

Ntfy Phone is licensed under the GNU General Public License, version 3 or later (see
[`LICENSE`](LICENSE)). It bundles or links the components below. The names and licences
are reproduced for attribution; the full licence texts are in each project's repository
and, where AndroidX or Material is distributed through Maven, in the artifact's
`META-INF` metadata.

## Runtime libraries

| Component | Version | Licence | Project |
| --- | --- | --- | --- |
| AndroidX Core KTX | 1.15.0 | Apache License 2.0 | https://github.com/androidx/androidx |
| AndroidX AppCompat | 1.7.0 | Apache License 2.0 | https://github.com/androidx/androidx |
| AndroidX Activity KTX | 1.9.3 | Apache License 2.0 | https://github.com/androidx/androidx |
| Material Components for Android | 1.12.0 | Apache License 2.0 | https://github.com/material-components/material-components-android |
| sherpa-onnx | 1.13.8 | Apache License 2.0 | https://github.com/k2-fsa/sherpa-onnx |
| ONNX Runtime (inside the sherpa-onnx AAR) | bundled | MIT License | https://github.com/microsoft/onnxruntime |
| espeak-ng data (used by the Piper voice) | bundled | GPL-3.0-or-later | https://github.com/espeak-ng/espeak-ng |

The sherpa-onnx AAR (`android/app/libs/sherpa-onnx-1.13.8.aar`) is downloaded by
`scripts/fetch-assets.sh`; it is not committed. The espeak-ng data ships inside the
Piper voice archive (`espeak-ng-data`), which is also downloaded and not committed.

## Voice

**Piper `en_US-kristin-medium`**, converted to ONNX for sherpa-onnx and used as the
bundled on-device voice. The Piper engine is MIT (rhasspy/piper) and the current
Piper 1.x engine is GPL-3.0-or-later; only the voice model, tokens and espeak-ng data
are bundled here, not the Piper executable. The voice's model card
(`rhasspy/piper-voices/en/en_US/kristin/medium/MODEL_CARD`) states the training data is
LibriVox audio in the public domain, and the model repository is tagged MIT. The voice
is redistributed here under those terms. The app does not connect to any Piper or
Rhasspy service.

## Test-only dependencies

These are not part of a release build:

| Component | Version | Licence |
| --- | --- | --- |
| JUnit 4 | 4.13.2 | Eclipse Public License 1.0 |
| org.json (JVM implementation) | 20240303 | Public Domain / JSON License |

## Build tools

Gradle 8.11.1 (Apache License 2.0) is downloaded at build time and pinned by SHA-256.
The Android Gradle Plugin and Kotlin compiler are obtained by Gradle from Google's and
JetBrains' repositories under their respective licences. None of these are distributed
inside the app.

## Icons and artwork

App icons, widgets and other drawables are part of this repository, created for Ntfy
Phone, unless a file says otherwise. Material icons, where used, come from Google's
Material Design Icons under the Apache License 2.0.

## Reporting

If you believe a component is missing attribution or is included under the wrong
licence, open an issue at https://github.com/XPDevs/ntfy-phone/issues. This file is a
good-faith inventory, not legal advice.
