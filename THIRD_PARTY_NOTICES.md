# Third-party notices

The Diesel Heater BL app (MIT, see [LICENSE](LICENSE)) includes or depends on the third-party
components below. Their licence texts apply to those components only.

## Runtime libraries (shipped in the APK)

| Component | Version | Licence |
|---|---|---|
| Kotlin standard library (`kotlin-stdlib`) | 2.4.21 | Apache-2.0 |
| kotlinx-coroutines-core | 1.11.0 | Apache-2.0 |
| kotlinx-serialization-json | 1.13.0 | Apache-2.0 |
| AndroidX Activity Compose (`activity-compose`) | 1.12.0 | Apache-2.0 |
| AndroidX Lifecycle Process (`lifecycle-process`) | 2.10.0 | Apache-2.0 |
| Jetpack Compose BOM (`compose-bom`) 2026.11.01, which sets the versions of: | 2026.11.01 | Apache-2.0 |
| - Compose UI (`ui`) | BOM | Apache-2.0 |
| - Compose Material3 (`material3`) | BOM | Apache-2.0 |
| - Compose UI tooling preview (`ui-tooling-preview`) | BOM | Apache-2.0 |
| AndroidX libraries pulled in transitively (Core, Lifecycle, Savedstate, Collection, Annotation, and similar) | as resolved | Apache-2.0 |

The Apache-2.0 licence text is at <https://www.apache.org/licenses/LICENSE-2.0.txt>.

## Bundled fonts (shipped in the APK)

| Font | Source | Licence | Licence text in the app |
|---|---|---|---|
| Inter (`inter_var.ttf`) | <https://github.com/rsms/inter> | SIL Open Font License 1.1 | `app/src/main/assets/licenses/OFL-inter.txt` |
| Rajdhani (`rajdhani_*.ttf`) | Indian Type Foundry, (c) 2014 | SIL Open Font License 1.1 | `app/src/main/assets/licenses/OFL-rajdhani.txt` |
| Orbitron (`orbitron_var.ttf`) | The Orbitron Project Authors, (c) 2018 | SIL Open Font License 1.1 | `app/src/main/assets/licenses/OFL-orbitron.txt` |

Copyright holders are as stated in each licence file. The SIL OFL 1.1 text is at <https://openfontlicense.org>.

## Test-only dependencies (not shipped in the APK)

| Component | Version | Licence |
|---|---|---|
| JUnit Jupiter (`junit-jupiter`) and JUnit Platform Launcher | 6.1.3 | EPL-2.0 |
| kotlinx-coroutines-test | 1.11.0 | Apache-2.0 |
| AndroidX test: `ext:junit` 1.3.0, `runner` 1.7.0, `rules` 1.7.0, `core` 1.7.0, `uiautomator` 2.3.0 | as listed | Apache-2.0 |
| Compose UI test (`ui-test-junit4`, `ui-test-manifest`) | BOM | Apache-2.0 |

## Build tools (not shipped)

Android Gradle Plugin 9.5.1 and the Kotlin Gradle plugins (Kotlin 2.4.21) are used only to build
the app. They are Apache-2.0.

## NOTICE files

Apache-2.0 asks for any NOTICE file a dependency ships to be reproduced. The libraries above
were checked for this, and none of the sampled ones ships a NOTICE file in its library jar.
Re-check if a dependency is added or upgraded.

## Protocol references

The app's BLE protocol knowledge is based on the research notes in the Windows app's
`docs/protocol-research.md`, which cite the open-source projects listed there. Protocol facts are
not copyrightable. Copied code would carry its own licence; see the compliance notes in the
controller's report.
