# Work log

How the Android app was built. The full record of every decision, review finding and fix round
is in [docs/plans/ledger.md](docs/plans/ledger.md); the design and plan are in [docs/](docs/).

## 2026-11-19 — Design
- Agreed the use case: heater in an unheated extension, phone in a pocket, in and out of
  Bluetooth range; the app must finish programmes safely in the background.
- Considered three approaches (Python on Android via Chaquopy, Capacitor + TypeScript, native
  Kotlin). The user chose a **native Kotlin / Jetpack Compose rewrite** for speed, size and a
  proper phone feel.
- Five themes designed as an HTML mockup and approved
  ([docs/mockups/themes.html](docs/mockups/themes.html)).
- Design written and approved ([docs/2026-11-19-android-app-design.md](docs/2026-11-19-android-app-design.md)),
  plan of 18 tasks written ([docs/plans/2026-11-19-android-app.md](docs/plans/2026-11-19-android-app.md)).

## 2026-11-19 to 11-20 — Toolchain and the heater core
- Installed Temurin JDK 17, Gradle 9.9, Android SDK 37 and an emulator per-user.
- Built a Python generator ([tools/gen_vectors.py](tools/gen_vectors.py)) that records what the
  Windows app's Python code sends and decodes; the Kotlin port must match it byte for byte.
- Ported the four protocol codecs, detection, frame reassembly (new: Android may split frames
  into 20-byte notifications), the programme engine, fuel / run-time tracking, settings and the
  demo heater. Every task was implemented by one agent and reviewed by another.

## 2026-11-20 to 11-21 — Controller and Android-specific safety
- Ported the heater controller; three review rounds closed a family of connect / disconnect
  races (a screen closing mid-connect could leave a stray Bluetooth link or stop reconnects).
- Added pocket alerts, programme persistence and resume after Android kills the app (clock
  shift, 12 h and 30 min limits), and a swipe-away exit that waits for the heater to confirm.
- Android Bluetooth transport (MTU 517, one GATT operation at a time, background
  `autoConnect` reconnects) and the foreground service with notifications, wake lock and
  battery-settings help.

## 2026-11-21 — Screens and release
- Themes and animated components (dial, flame, sparks, neon effects, hold-to-start).
- Connect and dashboard screens, then History, Settings and Log.
- Signed release build with R8 shrinking; end-to-end runs on Pixel 9 Pro XL, foldable and
  360 dp phone emulators; cold start about 0.85 s.

## 2026-11-22 — Final review
- Whole-app review on the most capable model: no critical issues; four important gaps fixed
  (a resumed programme was invisible on screen, Bluetooth off could leave the link looking
  connected, unusable buttons didn't look disabled, "Reconnect on launch" did nothing) plus ten
  minor items. Re-review: ready to hand over.
- Results: 3,386 core tests, 97 app unit tests, 37 connected tests, all passing; APK 3.86 MB.

## 2026-11-22 — v1.0.1 polish
- Fixed the five leftovers from the final re-review (N1-N5): the PIN-refusing CBFF watchdog cycle (any frame counts as progress), the notification countdown before the programme timer starts ("Starting…"), the double alert on resume, the owed-programme wording, and the demo ignoring Bluetooth off. Test-first; version 1.0.1 (code 2).

## 2026-11-22 — v1.0.2
- First reports from a real phone: the dial sat left of centre on the Pixel 9 Pro XL (fixed: centred in both layouts, with a test that measured it 40 dp off before the fix); voltage and heat-exchanger temperature read 0 on a real heater (waiting for the app log to find the cause; planned for the next release).

## 2026-11-26 — v1.0.3
- Added the "Stay connected in the background" switch with the user's two choices for a running programme (finish first / disconnect at once). One review and two fix rounds: an undelivered ending is kept and finished on return, app-opened system screens don't count as leaving, an emergency stop is never abandoned; checked on the release build. Zero voltage/exchanger readings still waiting for the phone log.
## 2026-11-29 to 11-30 — v2.0.0
- New flame icon and logo; the app repository made public so the updater can read its releases.
- Connection drops: diagnostics now record Android's reason for each disconnect, and a refused Bluetooth write start is retried.
- Zero-voltage readings: an implausible 0 V is ignored (shows "--") and no longer raises the low-voltage alert. Root cause still open.
- Diagnostics log switch in Settings; content kept clear of rounded corners and cut-outs on every device.
- Licence changed from AGPL-3.0 to MIT, with a third-party licence audit and `THIRD_PARTY_NOTICES.md`.
- Info tab and built-in updater (public releases, size and HTTPS limits, signature check, no update during a programme or emergency stop, optional daily check).
- Independent Codex review: updater download cap and first-connect wording fixed. Gemini review blocked by its free-tier quota; to retry later.


## 2026-11-30 — 2.1.0
- Renamed to Bluetooth Diesel Heater Control in both apps, with a note that it is not tied to any heater maker. Repositories renamed (`Bluetooth-Diesel-Heater-Control`, `Bluetooth-Diesel-Heater-Control-Windows`); older release titles and file names updated.
- Signing certificate renamed by APK key rotation (old key, new key and a lineage), checked by installing over 2.0.0; the updater accepts a key rotated forward from its own.
- Notification settings and the early-ending hint (Sonnet worker); new flame and effects animation and the Neon clean-up (Sonnet worker); Hcalory MVP1, Neo additions and recognise-only families (Sonnet worker).
- Opus review of the controller changes: the Hcalory opt-in could lock controls while a programme still owed its ending; it now waits until nothing is in progress (test added).
- Research: home automation (Google Home, Tapo Matter plug) and more heater protocols, in `docs/research/`. Roadmap gained a smart-home plan and future ideas.
- Clean-up: outdated screenshots and stray files removed; old-name design documents renamed in the Windows repository. Neither repository had GitHub Actions.

## 2026-12-29 | 3.4.0-beta.8

Published the [signed APK](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/tag/v3.4.0-beta.8) from e31dbba (build 34). All 9,362 unit tests passed. Earlier emulator tests covered stale Stop, Emergency Stop and Disconnect buttons in demo sessions. Physical verification remains open.

GitHub and local APK SHA-256 matched `14aa05b4a98d8220a2f05a9b70726f08e4e19380f740e57f7d4dd1967311f493`. Stable remains 3.3.0. See the [shared handover](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows/blob/feature/beta/docs/compatibility-handoff.md).

## 2026-12-31 | 3.4.0-beta.10

Published the [signed APK](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/tag/v3.4.0-beta.10) from 391c5d0 (build 35). There was no beta.9. All 9,473 unit tests and 76 emulator tests passed, and it installed over beta.8 on an emulator. Physical verification remains open.

GitHub and local APK SHA-256 matched `c0bb7f6908486216682fcdd2d8e15f3ca85f71fd4e8667f19e077932c7c2c2db`. Stable remains 3.3.0.

## 2027-01-01 | 3.4.0-beta.11

Published the [signed APK](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/tag/v3.4.0-beta.11) from 367864e (build 36). All 9,475 unit tests and 80 emulator tests passed. It installed over beta.10 on an emulator with its data kept, and as a fresh install. Physical verification remains open.

GitHub and local APK SHA-256 matched `8063eff464de69352df0fcae38bff3b8aaf501407d395aa8d5a215e9f46b7136`. Stable remains 3.3.0.
