# Bluetooth Diesel Heater Control — design (approved 2026-11-19)

## Intent and why
The user wants the Windows heater app (`../heater_app`, see `../README.md`) as a real Android
app on their phone. Their heater sits in an **unheated extension**. The phone lives **in their
pocket**, drifts **in and out of Bluetooth range** as they move about, and comes out to check in,
start, or shut down. They chose a **native rewrite** because they want it **faster, smaller, and
feeling like a proper phone app**, and they asked to "really go all out" on visuals: themes
including a wild neon/cyberpunk one with a colour picker.

## Goals
1. **Feature parity with the Windows app**: BLE scan/connect, protocol auto-detection
   (AirHeaterBLE AA55/AA66 plain+encrypted, Sunster V2.1 CBFF, Sunster Neo DZ06, HeaterCC ABBA),
   dashboard (room-temp dial, start/stop, thermostat/fixed level, phase tracker, readings,
   fault banner, pending/stale indicators), History charts, Settings (every heater setting the
   protocol reports + app settings), Diagnostics log with export, demo heater, and the programmes:
   emergency stop, turbo, burn-off on start/stop/now, shutdown sequence, fuel and run-time
   estimates, fan-only opt-in. Behaviour as described in `../README.md` and
   `../docs/2026-11-18-features-v2-design.md`.
2. **Pocket behaviour** (agreed with the user):
   - A persistent notification while connected: phase, room temp → target, in range / out of
     range, programme countdown; buttons **Stop** and **Emergency stop**. Programmes keep their
     timing with the phone locked.
   - Out of range: the app reconnects quietly when the heater is seen again (Android's own
     background reconnect, not repeated scanning). An ending that falls due while out of range
     (turbo end, burn-off end) is sent the moment the link is back — the engine already retries
     endings. The phone **vibrates once** when the link drops during a programme, e.g. "Lost the
     heater during turbo — it stays at level 10 until you're back in range."
   - Pocket alerts (new): fault code appears, low fuel, low supply voltage, CO high, programme
     finished / failed, emergency stop confirmed / failed. One notification per occurrence.
   - Swiping the app away from Recents = closing the Windows app: if connected, finish
     programmes safely (`on_exit`: restore first, stop now — a shutdown burn-off is skipped,
     as on Windows), then disconnect and end the service. **If a programme ending is still
     owed and the heater is out of range, the service does not end**: the notification changes
     to "Finishing turbo when the heater is back in range" (with an "Abandon" action), it
     reconnects, sends the ending, then disconnects. (Better than Windows, where closing while
     out of range leaves the programme in place.) A deliberate exit that finished cleanly clears
     the saved programme state; anything else leaves it to be resumed.
   - The heater takes one connection. Android cannot tell "out of range" from "another app is
     connected" (a connected heater stops advertising, and the failure code is the same), so
     the message is honest about both: after 3 failed attempts, "Can't reach the heater — out of
     range, or the PC app / Sunster app is connected to it." (Mirrors Windows'
     `RECONNECT_HINT_AFTER`.)
3. **Look**: five themes — **System** (follows the phone's Light/Dark), **Light**, **Dark**,
   **Colourful**, **Neon** — exactly as in the approved mockup
   [`mockups/themes.html`](mockups/themes.html) (user: "absolutely nailed all of them").
   Neon has colour presets (Synthwave, Acid, Blade, Ice, Inferno) and a custom pair
   (glow + accent) chosen with a colour picker. Animated flame, rising sparks, glowing plug
   during ignition, spinning fan in cool-down/fan-only, countdown rings; Neon adds glowing
   grid, scanlines, turning HUD tick ring, glitching numbers, cut-corner panels.
4. **Fast and small**: APK ≤ 10 MB; cold start to dashboard under 1 s on a mid-range phone;
   animations at 60 fps.

## Non-goals
iOS, Wear OS, home-screen widgets, Google Play publishing,
internet/remote access, firmware updates, fuel priming (no protocol supports it), Hcalory
protocol, translations (English only, as on Windows).

## Anti-goals (failure even if it "works")
- Any divergence between the Kotlin port and the Python reference in the **bytes sent** or the
  **programme actions** for the same inputs.
- Optimistic UI: showing a value the heater hasn't reported (pending until confirmed, as now).
- Starting the heater by an accidental pocket touch.
- Visuals that hide safety information: emergency stop, fault banner, stale/out-of-range state
  must stay obvious and legible in every theme, including Neon (text contrast ≥ 4.5:1).
- Draining the battery while the heater is off and nothing is running.

## Constraints
- **Work only inside `android/`** and run no git commands until the parent session integrates
  it into the repository (private repo "Diesel-Heater-BL-App", AGPL-3.0 when written; now MIT). Nothing outside
  `android/` is edited; the Python app is read, never changed.
- Safety rules that must survive the port (from the ledger
  `../.superpowers/sdd/2026-11-18-sunster-heater-app/progress.md`): never send a level/target
  frame after a stop (Sunster V2.1 frames carry power state); restore-before-stop ordering;
  emergency stop cancels queued commands, bypasses the latch and freshness gate, re-sends until
  confirmed with the 8 s watch window; no commands before a fresh status; power-reversal latch;
  frames built from projected state (`_frames_for`); endings retried with visible failure;
  no priming.
- **The user's phones**: an OPPO Find X9 Ultra (ColorOS), a Samsung Galaxy S24 Ultra (One UI)
  and a Google Pixel 9 Pro XL (stock Android) — all large phones on Android 14 or newer.
  ColorOS and One UI are both known for stopping background apps, so the pocket behaviour must
  be checked on them, not only on the Pixel. No foldables, but the user
  asked how they'd be handled: the layout adapts to the space available (see Screens).
- The user's heater: `BYD-E04E7A8961A5` (E0:4E:7A:89:61:A5), AA66 encrypted, read but **never
  sent a control command**. The heater accepts one BLE connection at a time.
- Build PC: Windows 11, no JDK / Android SDK yet; Node and Python 3.10 (+ project `.venv`)
  present; 336 GB free, 64 GB RAM, CPU virtualisation on, a hypervisor running.
- The user is cost-conscious: reuse over rewrite where possible, cheaper models for mechanical
  porting.

## Approaches considered
| | Approach | Trade-off |
|---|---|---|
| a | Python backend on Android via Chaquopy + WebView running the existing UI | Maximum reuse of the reviewed safety code; 20–30 MB app, slower start, web feel |
| b | Capacitor: existing web UI + backend ported to TypeScript | Rewrite safety code in TS, keep web UI; ~5 MB |
| **c (chosen by user)** | **Native Kotlin + Jetpack Compose rewrite** | Most work; safety code rewritten — mitigated by differential testing against the Python (below). Fastest, smallest, most phone-like |

The user picked **c** for speed, size and a proper phone feel. I had recommended (a) for reuse.

## Architecture
Gradle project in `android/` with two modules:

- **`:core`** — pure Kotlin/JVM library, **no `android.*` imports**, unit-tested on the PC JVM.
  One-to-one port of the Python modules:

  | Python (`../heater_app/`) | Kotlin (`core`) |
  |---|---|
  | `protocols/base.py` | `model/` HeaterState, SettingSpec, Capabilities, Protocol |
  | `protocols/aa.py, cbff.py, neo.py, abba.py, errors.py, detect.py` | `protocols/` same names |
  | `programs.py` | `ProgramEngine` (time passed in, as now) |
  | `usage.py` | `UsageTracker` (storage behind an interface) |
  | `simulator.py` | `SimHeater` + `SimTransport` (demo heater, AA66 encrypted) |
  | `controller.py` | `HeaterController` |
  | `config.py` | `AppConfig` (same keys + coercion, plus new theme keys) |
  | `transport.py` interface | `Transport` interface: `scan`, `connect(address, onFrame, onDisconnect) → chars`, `startNotify`, `write`, `disconnect`, `mac` |

  **Concurrency**: Python runs everything on one asyncio loop thread. Kotlin mirrors that with
  one single-threaded coroutine dispatcher that owns all controller state; public calls hop onto
  it. State is published as `StateFlow<Snapshot>` (same fields as Python's `snapshot()`) and the
  frame log as a flow, replacing the UI's 250 ms polling.

- **`:app`** — Android-specific:
  - `AndroidBleTransport`: GATT operations strictly one at a time (queue); **request MTU 517**
    right after connecting and before enabling notifications; CCCD write to enable notify;
    write type from the characteristic's properties (as `transport.py`); `gatt.close()` on every
    disconnect; retry the common status-133 failures. First connect is direct with a 20 s
    timeout. **Reconnects keep the Python loop's shape** (`_reconnect`: attempts with backoff,
    failure count, hint after 3) but each attempt is an `autoConnect = true` connect, so
    Android connects the moment the heater is back in range without scanning; an attempt is
    cancelled and re-issued after 60 s so the count and hint still work. Bluetooth being
    switched off/on and a service restart re-issue the attempt at once. Scan: 6 s, same name/service hints and sorting as
    `transport.py`. Android reports the real Bluetooth address, which CBFF encryption needs.
  - **Frame reassembly** (new, in `core`): the Windows app relied on WinRT's large MTU and does
    no reassembly (ledger ruling). Android may keep the 23-byte MTU, splitting the 48-byte AA66
    frames. Each codec exposes its frame length from the header; a reassembler buffers chunks
    (drops a partial frame after 300 ms) and is tested by feeding every parse vector split into
    20-byte chunks.
  - `HeaterService`: foreground service (type `connectedDevice`) that **owns the controller**;
    lives from connect/demo to disconnect, independent of the screen. `START_STICKY`.
  - Notifications: channel "Heater" (ongoing, silent) and channel "Alerts" (high importance,
    one vibration). The ongoing notification has **no Start action** (pocket safety).
  - Wake lock: partial, held while the heater is not confirmed off or a programme / emergency
    stop is pending (Android's version of the Windows keep-awake); released otherwise.
  - Settings, usage and programme-state files as JSON in app storage.
  - Compose UI + theme system, permission flow, log export through Android's save/share sheet.

## Behaviour details beyond the Windows app
- **Alert rules** are a pure function from (previous snapshot, new snapshot) → alerts, in
  `core`, JVM-tested. Fire once per occurrence:
  link lost while a programme or emergency is active; link back and a pending ending sent;
  fault code changes to non-zero (plain-language text); fuel crosses the low threshold;
  supply voltage low (heater's own low-voltage fault, or below 11.8 V on a 12 V system /
  23.6 V on a 24 V system — 24 V assumed when voltage > 16 V); CO ≥ 50 ppm; programme
  finished; programme ending failed ("Couldn't set turbo back — heater still at level 10");
  emergency stop confirmed / failed.
- **Process death**: Android can kill even a foreground service (rarely). The engine's
  `save_state()` is persisted on every change; when the service restarts (`START_STICKY`) or
  the app next opens, it reconnects to the same heater and the engine resumes, so a turbo is
  still ended and a shutdown still completes, with a notice "The phone stopped the app —
  resumed turbo". A stale saved programme (> 12 h old) is discarded with a notice.
- **Battery optimisation**: the first time a heater connects, the app explains why and asks
  Android to exempt it from battery optimisation (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`;
  fine for a sideloaded app). Settings shows the exemption state with a link to fix it, plus
  phone-maker-specific steps chosen from the phone's maker at run time: **OPPO / OnePlus /
  realme** (ColorOS: allow background activity and auto-launch — the user's Find X9 Ultra),
  **Samsung** (add to "Never auto sleeping apps" — the S24 Ultra), vivo (allow high background
  power use), Xiaomi / Redmi / POCO (no restrictions + autostart), Honor / Huawei (manage
  manually); Pixel and others need only the exemption.
- **Start needs a press-and-hold** (about 0.6 s, with a fill animation); Stop is a tap, a second
  tap during the shutdown burn-off = stop now (as Windows). Emergency stop is one tap, no
  confirm (as Windows). Turbo and burn-off pressed while off start the heater (existing ruling),
  so they also need the hold when the heater is off.
- **Haptics**: tick per dial step, confirm on start/stop, strong buzz on emergency stop.
- **Calm visuals**: follows Android's "Remove animations" setting, plus an in-app switch.

## Screens (look per the approved mockup)
**Adaptive layout** (Compose window size classes): on a phone — or a folded foldable — one
column with bottom navigation, as in the mockup. With more width (an unfolded foldable, a
tablet, a phone in landscape) the navigation becomes a side rail and the dashboard splits into
two panes: dial and phase on the left, controls, programme card and readings on the right;
History charts and the Log use the extra width. Folding/unfolding or rotating never loses state
(state lives in the service). Checked on emulator profiles for the Pixel 9 Pro XL, a foldable,
and a small 360 dp phone.

Bottom navigation: **Heater · History · Settings · Log**. When no heater is connected the Heater
tab shows the **Connect** screen: scan list (heater hints first, signal bars), last heater as a
one-tap reconnect, "Try the demo heater", and the permission / Bluetooth-off prompts.

- **Heater (dashboard)** — as mockup: header (name, link state, protocol), E-STOP top right
  whenever connected; dial (drag the notch for the target in Thermostat; in Fixed level the ring
  shows level 1–10); phase animation (flame / glowing plug / spinning fan); phase tracker;
  reading tiles (exchanger, supply, fuel estimate) with a "More readings" expansion (CO,
  altitude, run time left, heater clock, session/total run time); mode switch Thermostat /
  Fixed level (+ Fan only when available); Start-hold / Stop, Turbo (15/30/60/until changed),
  Burn off; programme card with countdown ring, cool-down progress, finishing / failed states;
  fault banner; pending and stale/out-of-range states; fuel card with Refilled.
- **History** — three stacked charts (room + target, heat exchanger, voltage) over 5/15/60 min,
  as Windows; drawn with Compose Canvas (no chart library), themed (glowing lines in Neon).
- **Settings** — heater settings from the protocol's capabilities (choice / int / bool / time /
  action; "Experimental" labels; timer warning); app settings: theme picker with live
  previews, Neon presets + glow/accent colour picker, Calm visuals, refresh rate, reconnect on
  launch; programmes (burn-off minutes / on start / on stop, turbo minutes, fan-only opt-in);
  fuel (tank, rates, set fuel left, reset run total, low-fuel %); Advanced (PIN, Neo password,
  address override).
- **Log** — live TX/RX frames (monospace, coloured by direction) with decoded notes; Export
  (save as text file or share), Clear.

Themes: tokens per mockup. Fonts bundled (all SIL OFL): Inter (UI), Rajdhani and Orbitron
(Neon). The style setting of the Windows app (Simple/Colourful) is replaced by the five-theme
choice; Colourful is a single (dark-based) look as in the mockup.

## Correctness strategy (the core of the rewrite's safety)
1. **Python is the reference.** `android/tools/gen_vectors.py`, run with the project's
   `.venv` Python, imports `../heater_app` read-only and writes JSON fixtures into
   `core/src/test/resources/vectors/` (checked in, so Android builds don't need Python):
   - **Codec vectors**: for every family, every command builder over its whole input range
     (power, each mode, every level, every target in °C and °F, every setting value in range,
     handshake, status request), from relevant prior states; parse vectors (the real heater
     capture, frames from the Python tests, simulator frames across a full run) → expected
     `HeaterState`; handshake/locked/PIN-rejected sequences.
   - **Detection vectors**: GATT layouts and first frames → family and characteristic pair.
   - **Engine traces**: every `tests/test_programs.py` scenario plus seeded random sequences of
     (time, call or status tick) → actions and `status()` output.
   - **Usage traces** and **config coercion** vectors (including Infinity/NaN cases).
   Kotlin must match byte-for-byte and value-for-value.
2. **Port the Python tests** to Kotlin (JUnit 5), keeping their names so the ledger maps
   across; `test_controller.py`'s FakeTransport becomes a Kotlin fake. `test_api.py` tests the
   pywebview bridge, which doesn't exist on Android; its behaviours that still apply
   (credential change reconnects, config coercion, log export) become settings/controller
   tests. Frame lengths for the reassembler are derived from each codec. The controller is ported
   from `controller.py` method by method, including every ledger fix.
3. **Android-only tests**: reassembler, GATT queue (with a fake GATT), alert rules, settings
   migration, theme contrast check.
4. **End-to-end on an emulator**: Compose UI test that connects the demo heater and runs
   Start-hold → heating → turbo → Stop → shutdown sequence → standby, emergency stop, and a
   theme switch; checks the notification exists.
5. **Independent review** of the controller and engine port against the Python (as the three
   Windows review rounds), before calling it done.

## Build, signing, delivery
- Toolchain installed per-user, no admin rights: Temurin JDK 17 (Adoptium), Android
  command-line tools + platform-tools, latest stable SDK platform and build-tools, emulator and
  an x86_64 system image (Google); Gradle via the wrapper. Roughly 3–4 GB of downloads, into
  `%LOCALAPPDATA%`.
- Emulator acceleration uses Windows Hypervisor Platform. If it is off, turning it on is the
  user's call (a Windows feature); the fallback is the user's phone with USB debugging.
- `android/build.ps1`: runs the JVM tests (vectors included) and builds the signed release APK
  into `android/dist/BluetoothDieselHeaterControl-<version>.apk`.
- **Release signing** with a dedicated key at `%USERPROFILE%\.android-keys\sunster-heater.jks`
  (outside the repo); passwords in `android/keystore.properties`, ignored by `android/.gitignore`.
  The user must back the key up: without it a future update needs an uninstall (losing settings).
- minSdk 31 (Android 12: every phone the user has is on 14+, and 12+ has the modern
  Bluetooth permissions, so no location-permission path); targetSdk = latest stable at build
  time; app id `com.dieselheater.app`; label "Bluetooth Diesel Heater Control"; version 1.0.0.
- Permissions: `BLUETOOTH_SCAN` (neverForLocation) + `BLUETOOTH_CONNECT`;
  `POST_NOTIFICATIONS` (13+);
  `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_CONNECTED_DEVICE` (14+); `WAKE_LOCK`; `VIBRATE`.

## Done (this session)
Signed release APK in `android/dist/`; all JVM tests green (ported tests + vectors); the
emulator end-to-end demo test passes; review findings fixed. Then hand back to the parent
session to add `android/` to the repository.

**After that, with the user and their phone** (not part of this session's done): install,
demo run, then a **read-only** connect to their heater (PC app closed) to check readings and
frame sizes in the Log; the first real Start/Stop is the user's own decision.

## My calls (the user can override)
Hold-to-start (also Turbo/Burn-off when off); no Start in the notification; Colourful as one
dark-based look; programme state persisted and resumed after process death (12 h limit);
swipe-away = exit with safe finish, but the service stays until an owed ending is sent when
out of range; one honest "out of range or another app is connected" message instead of a
"busy" detector; battery-optimisation exemption prompt with maker-specific steps; adaptive
two-pane layout on wide screens; wake-lock policy above; alert thresholds above; minSdk 31;
app id and label; release signing with a local key; fonts bundled; English only; History kept
in memory only (as Windows).

## Left to the builder
Exact Compose structure and libraries (Compose BOM + Material 3 as a restyled base, kotlinx
coroutines/serialization; no chart or colour-picker library needed), the layouts of screens
the mockup doesn't show (follow its visual language per theme), animation details in the
mockup's spirit, adaptive app icon (flame), the AGP/Kotlin/Gradle versions current at build
time.
