# Bluetooth Diesel Heater Control — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A native Kotlin/Compose Android app with the Windows heater app's features, pocket-safe background behaviour and five themes, delivered as a signed release APK.

**Architecture:** `:core` is a pure-Kotlin JVM port of `../heater_app` (codecs, detection, programme engine, usage, simulator, controller), proven equal to the Python by JSON vectors the Python generates. `:app` adds the Android BLE transport, a foreground service that owns the controller, notifications/alerts, and the Compose UI with the approved themes.

**Tech Stack:** Kotlin, Jetpack Compose (Material 3 restyled), kotlinx-coroutines, kotlinx-serialization-json, JUnit 5 + kotlinx-coroutines-test (core), Compose UI tests on the emulator (app), Gradle wrapper + version catalog, Temurin JDK 17, Android SDK command-line tools.

**Spec:** `android/docs/2026-11-19-android-app-design.md` (approved). Visual reference: `android/docs/mockups/themes.html` (approved). Python reference: `../heater_app/`, `../tests/`, ledger `../.superpowers/sdd/2026-11-18-sunster-heater-app/progress.md`.

## Global Constraints

- Create and edit files **only under `android/`**. Never edit `../heater_app`, `../tests`, or anything else outside `android/`. Run **no git commands**. Instead of commits, append one line per finished task to `android/docs/plans/ledger.md` (`Task N: complete (tests: <command> -> <n> passed)`; rulings as `Task N: Ruling: … — cost if wrong: …`).
- Every shell command runs from `android/` in PowerShell after `. .\env.ps1` (Task 1), e.g. `. .\env.ps1; .\gradlew.bat :core:test`.
- `:core` has **no `android.*` imports**.
- Bytes sent and programme actions must equal the Python reference for the same inputs (vectors, Task 2). Python `ValueError` → Kotlin `IllegalArgumentException` with the **same message text**.
- Safety rules (ledger): no level/target frame after a stop; restore-before-stop; emergency stop cancels queued commands, bypasses latch and freshness gate, re-sends until confirmed with the 8 s watch window; no commands before a fresh status; power-reversal latch `POWER_REVERSAL_S = 3.0`; frames from projected state (`_frames_for`); endings retried with visible failure; no priming.
- minSdk **31**; targetSdk/compileSdk = latest stable platform at setup; app id **`com.dieselheater.app`**; label **"Bluetooth Diesel Heater Control"**; version **1.0.0** (versionCode 1).
- APK ≤ **10 MB**; cold start to dashboard < 1 s on a mid-range phone; animations 60 fps.
- Themes: `system | light | dark | colourful | neon`; neon presets Synthwave `#ff2bd6/#00f0ff`, Acid `#b6ff00/#ff00a0`, Blade `#ff7a00/#00ffd0`, Ice `#00b3ff/#a855ff`, Inferno `#ff1f3d/#ffd400` (glow/accent). Text contrast ≥ 4.5:1 in every theme. Fonts bundled (SIL OFL): Inter, Rajdhani, Orbitron.
- Hold-to-start **0.6 s** (Start; Turbo and Burn off when the heater is off). No Start action in any notification.
- English only. No chart or colour-picker libraries.

## Review Focus

1. **One BLE notification carrying a partial frame, or two frames back to back** (MTU stays 23, or the heater bursts) → every frame is parsed exactly once, none dropped or duplicated. Test: `ReassemblerTest.splits_and_concatenations_parse_like_whole_frames` (Task 6).
2. **Link lost mid-turbo, back in range after the end time** → the restore is sent within one status of reconnecting, exactly once, and the "lost during turbo" alert fired once. Test: `ControllerOutOfRangeTest.turbo_end_while_out_of_range_is_sent_on_return` (Task 10).
3. **Process killed mid-turbo, service restarted while the heater is still out of range** → saved programme survives, resumes on reconnect, the ending is sent; a deliberate clean exit leaves nothing saved. Test: `ProgramResumeTest.killed_mid_turbo_resumes_and_ends` (Task 11).
4. **Heater displays °F** → dial and nudges step in whole °F and send exactly what Python's `f_to_c` path sends. Test: `DialMathTest.fahrenheit_targets_step_whole_degrees` (Task 15).
5. **Rotation / fold / theme change during a hold or a pending command** → no second command. Test: `HoldButtonTest.recomposition_mid_hold_fires_once` (Task 14) and `DashboardTest.theme_change_while_pending_sends_nothing` (Task 15).

---

## File Structure

```
android/
  env.ps1  build.ps1  .gitignore  settings.gradle.kts  build.gradle.kts  gradle.properties
  gradle/libs.versions.toml  gradlew.bat  gradle/wrapper/*
  keystore.properties            (Task 17, ignored)
  tools/gen_vectors.py  tools/record_plugin.py          (Task 2)
  docs/plans/ledger.md
  core/build.gradle.kts
  core/src/main/kotlin/com/dieselheater/core/
    model/   Hex.kt HeaterState.kt Capabilities.kt Protocol.kt Clocks.kt
    protocols/ Errors.kt Aa.kt Cbff.kt Neo.kt Abba.kt Detect.kt Reassembler.kt
    programs/ ProgramEngine.kt
    usage/   UsageTracker.kt UsageStore.kt
    config/  AppConfig.kt
    sim/     SimHeater.kt SimTransport.kt
    controller/ Transport.kt Snapshot.kt Messages.kt HeaterController.kt ProgramStore.kt
    alerts/  AlertRules.kt
  core/src/test/kotlin/com/dieselheater/core/...       (one test file per Python test file + *VectorTest)
  core/src/test/resources/vectors/*.json               (Task 2, generated, checked in)
  app/build.gradle.kts  app/src/main/AndroidManifest.xml  app/src/main/res/{font,mipmap-*,values}
  app/src/main/kotlin/com/dieselheater/app/
    MainActivity.kt  HeaterApp.kt
    ble/      GattPort.kt GattQueue.kt AndroidGattPort.kt AndroidBleTransport.kt
    data/     FileStores.kt
    service/  HeaterService.kt Notifications.kt NotificationModel.kt WakePolicy.kt BatteryHelp.kt
    ui/       HeaterViewModel.kt AppScaffold.kt
    ui/theme/ Themes.kt Contrast.kt Fonts.kt
    ui/components/ Dial.kt DialMath.kt Flame.kt Sparks.kt NeonEffects.kt HoldButton.kt Tiles.kt
                   PhaseTracker.kt ProgramCard.kt FaultBanner.kt ColourPicker.kt
    ui/screens/ ConnectScreen.kt DashboardScreen.kt HistoryScreen.kt SettingsScreen.kt LogScreen.kt
  app/src/test/kotlin/...         (JVM tests of pure app logic)
  app/src/androidTest/kotlin/...  (Compose/UI tests on the emulator)
  dist/BluetoothDieselHeaterControl-1.0.0.apk    (Task 17)
```

---

### Task 1: Toolchain and Gradle skeleton

**Files:**
- Create: `android/env.ps1`, `android/.gitignore`, `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/gradle.properties`, `android/gradle/libs.versions.toml`, Gradle wrapper files, `android/core/build.gradle.kts`, `android/app/build.gradle.kts`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/kotlin/com/dieselheater/app/MainActivity.kt` (placeholder Compose "Hello"), `android/docs/plans/ledger.md`
- Test: `android/core/src/test/kotlin/com/dieselheater/core/SmokeTest.kt`

**Interfaces:**
- Produces: `. .\env.ps1` sets `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_SDK_ROOT` and prepends `jdk\bin`, `platform-tools`, `cmdline-tools\latest\bin`, `emulator` to `PATH`. Modules `:core` (Kotlin JVM, toolchain 17, kotlinx-serialization plugin, deps: coroutines-core, serialization-json; test: junit-jupiter, coroutines-test) and `:app` (Android application, Compose enabled, depends on `:core`).

- [ ] **Step 1: User step — Android SDK licence.** Installing SDK packages requires accepting Google's Android SDK License Agreement. Ask the user to accept it (they run `sdkmanager --licenses` themselves, or explicitly tell you to accept it for them). Do not accept it on your own.
- [ ] **Step 2: Install the JDK** — Temurin 17 (x64 zip) from `api.adoptium.net` into `%LOCALAPPDATA%\Programs\Temurin\jdk-17`. (Use 21 instead only if the chosen AGP requires it; record a Ruling.) Verify: `java -version` shows 17.
- [ ] **Step 3: Install the SDK** — command-line tools zip from `dl.google.com/android/repository/` (current build from developer.android.com) into `%LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest`; then `sdkmanager "platform-tools" "platforms;android-<latest>" "build-tools;<latest>" "emulator" "system-images;android-<latest>;google_apis;x86_64"`. Verify: `sdkmanager --list_installed` lists all five.
- [ ] **Step 4: Check emulator acceleration** — `emulator -accel-check`. Expected: `WHPX(...) is installed and usable` (or AEHD). If not usable: stop and tell the user Windows Hypervisor Platform must be turned on by them (Windows Features), or that the fallback is their phone over USB debugging. Record the outcome in the ledger.
- [ ] **Step 5: Write the Gradle skeleton and `SmokeTest`** (`assertEquals(4, 2 + 2)`). Versions in `libs.versions.toml`: latest stable AGP, Kotlin, Compose BOM, coroutines, serialization, JUnit 5 at setup time. `.gitignore`: `build/ .gradle/ local.properties keystore.properties dist/ *.jks captures/`.
- [ ] **Step 6: Verify** — `.\gradlew.bat :core:test :app:assembleDebug`. Expected: `BUILD SUCCESSFUL`, `app\build\outputs\apk\debug\app-debug.apk` exists.
- [ ] **Step 7: Ledger** — `Task 1: complete (…)` plus the chosen versions.

---

### Task 2: Python vector generator

**Files:**
- Create: `android/tools/record_plugin.py`, `android/tools/gen_vectors.py`
- Output (checked in): `android/core/src/test/resources/vectors/codec_AA.json`, `codec_CBFF.json`, `codec_NEO.json`, `codec_ABBA.json`, `detect.json`, `engine.json`, `usage.json`, `config.json`

**Interfaces:**
- Consumes: `../heater_app` (import only, after inserting the repo root on `sys.path`), `../tests` (run, never edited).
- Produces (formats every `*VectorTest` reads; bytes as lowercase hex strings; states/caps as Python's `to_dict()` output):
  - `codec_<FAM>.json`: `{"cases":[{"name":str,"ctor":{"pin"?,"mac"?,"password"?,"allow_ventilation"?,"clock"?:[h,m],"now"?:int},"steps":[Step…]}]}` where `Step` = `{"op":"parse","frame":hex,"mono":[float…],"ok":bool,"family":str,"state":{…},"caps":{…},"pending":[hex…],"problem":str|null}` or `{"op":"<method>","args":[…],"mono":[…],"out":[hex…]|hex}` or `{"op":"<method>","args":[…],"mono":[…],"error":str}` or `{"op":"set","attr":"allow_ventilation","value":bool}`. `mono` = the `time.monotonic()` readings the op consumed, in order.
  - `detect.json`: `{"gatt":[{"chars":{uuid:[prop…]},"out":[[fam,write,notify]…]}],"classify":[{"frame":hex,"mac":str|null,"out":str|null}],"probe":[{"family":str,"cfg":{…},"mac":str|null,"now":int,"out":[hex…]}]}`
  - `engine.json`: `{"traces":[{"name":str,"steps":[{"op":str,"args":{name:value},"settings":{…},"out":[[kind,value]…]|null,"error":str|null,"status":{…}|null,"busy":bool,"emergency_active":bool,"slot"?:int}]}]}`; `args.s` is a state dict, `args.now` a float; ops `tick start_turbo start_burn_off request_stop cancel user_override emergency_stop on_exit save_state load_state`.
  - `usage.json`: `{"traces":[{"name":str,"ctor":{"device_key":str,"low_pct":float,"file":obj|null},"steps":[{"op":str,"args":{…},"snapshot":{…},"error":str|null}],"file_after":obj|null}]}`
  - `config.json`: `{"coerce":[{"key":str,"value":any,"current":any,"out":any}],"load":[{"text":str,"out":{…}}]}` (Infinity/NaN cases included as raw text).

- [ ] **Step 1: Write `record_plugin.py`** — a pytest plugin that wraps the public methods of `AAProtocol, CBFFProtocol, NeoProtocol, ABBAProtocol, ProgramEngine, UsageTracker` and `detect.families_for_gatt/classify/probe_frames` to append each call (bound args via `inspect.signature`, result or exception message, state/caps/status after) to per-instance traces; replaces `time` inside `cbff` and `abba` with a shim whose `monotonic()` returns the real value and records it on the current step; patches `neo._local_epoch` and the AA/CBFF default clocks to fixed values (`now = 1795132800`, clock `(12, 0)`).
- [ ] **Step 2: Write `gen_vectors.py`** — runs `pytest -q -p record_plugin ../tests` in-process (all 169 must pass), then adds sweeps: for each family, from every distinct parsed state in the corpus, every command over its whole range (power on/off; each mode in caps; every level in `level_range`; every target in `temp_range` in °C and every whole °F; every setting value from `min..max` step `step` or every option); 200 seeded random engine walks (`random.Random(seed)`) mixing ticks with phases from `PHASES` and every request; `config.coerce` over every key × good/bad/edge values, and `config.load` on hand-written texts including `Infinity`/`NaN`. Writes the eight files with sorted keys.
- [ ] **Step 3: Run it** — `..\.venv\Scripts\python.exe tools\gen_vectors.py`. Expected: prints `169 passed` and a count per file; every file non-empty; `codec_AA.json` contains the real-heater capture from `../tests/test_aa.py`.
- [ ] **Step 4: Prove it is deterministic** — run again; Expected: byte-identical files (compare SHA-256 before/after).
- [ ] **Step 5: Ledger.**

---

### Task 3: Core model, hex helpers, AA codec

**Files:**
- Create: `core/.../model/Hex.kt`, `HeaterState.kt`, `Capabilities.kt`, `Protocol.kt`, `Clocks.kt`; `core/.../protocols/Errors.kt`, `Aa.kt`
- Test: `core/src/test/kotlin/com/dieselheater/core/protocols/AaTest.kt` (port of `../tests/test_aa.py`, same test names in snake_case backticks), `VectorSupport.kt` (shared loader + JSON comparison), `AaVectorTest.kt`

**Interfaces:**
- Produces:
  - `fun ByteArray.hex(): String`, `fun String.unhex(): ByteArray`, `fun uuid16(x: Int): String`, `fun cToF(c: Double): Int`, `fun fToC(f: Double): Double` (Python rounding: `round()` is banker's rounding — use `Math.rint` semantics where Python uses `round`).
  - `@Serializable class HeaterState` — mutable `var` fields, `@SerialName` = Python names (`power_on, phase, phase_raw, mode, set_level, set_temp, gear, cabin_temp, case_temp, voltage, altitude, altitude_unit, temp_unit, error_code, error_text, co_ppm, remaining_min, settings: MutableMap<String,Int>, info: MutableMap<String,String>`), strings as in Python (`PHASES`, modes `level|temperature|ventilation|boost|manual`); `fun copyDeep(): HeaterState`.
  - `@Serializable data class SettingSpec(key, label, kind, options: List<Pair<Int,String>>?, min: Int?, max: Int?, experimental: Boolean, help: String, step: Int = 1)`; `@Serializable data class Capabilities(modes: List<String>, level_range: Pair<Int,Int>, temp_range: Pair<Int,Int>, absolute_level: Boolean, settings: List<SettingSpec>)` serialised exactly like Python's `asdict` (tuples → JSON arrays).
  - `abstract class Protocol { var family: String; var writeUuid: String; var notifyUuid: String; open val serviceUuid: String; val state: HeaterState; var problem: String?; open fun handshake(): List<ByteArray>; fun takePending(): List<ByteArray>; protected fun queue(f: ByteArray); abstract fun statusRequest(): ByteArray; abstract fun parse(frame: ByteArray): Boolean; abstract fun cmdPower(on: Boolean): List<ByteArray>; abstract fun cmdMode(mode: String): List<ByteArray>; abstract fun cmdLevel(n: Int): List<ByteArray>; abstract fun cmdTemp(c: Double): List<ByteArray>; open fun cmdSetting(key: String, value: Int): List<ByteArray>; abstract fun capabilities(): Capabilities; abstract fun frameLength(head: ByteArray): Int? }` — `frameLength` returns the full frame length from its first bytes, or null if `head` is too short to tell (used by Task 6).
  - `fun interface Mono { fun now(): Double }` (monotonic seconds) with `object SystemMono : Mono` (`System.nanoTime() / 1e9`), and `fun interface WallClock { fun hm(): Pair<Int,Int> }` with `object SystemWallClock`.
  - `class AaProtocol(pin: Int = 1234, clock: WallClock = …, allowVentilation: Boolean = false) : Protocol`; `fun xorPassword(…)` and `fun build(cmd: Int, arg: Int, pin: Int): ByteArray` as in `aa.py`; `object FaultText { fun of(table: String, code: Int): String? }` from `errors.py`.
  - `VectorSupport`: `fun loadVectors(name: String): JsonObject`; `fun assertJsonEquals(expected: JsonElement, actual: JsonElement, path: String)` (numbers equal within 1e-9; reports the JSON path of the first difference); `class ReplayMono(values: List<Double>) : Mono`.

- [ ] **Step 1: Port `test_aa.py` to `AaTest.kt`** (all 18, same assertions and byte values).
- [ ] **Step 2: Write `AaVectorTest`** — one dynamic test per case in `codec_AA.json`: build `AaProtocol` from `ctor`, replay steps (parse → compare `ok`, `family`, `state`, `caps`, `pending`, `problem`; command → compare `out` hex or `error` message).
- [ ] **Step 3: Run** `.\gradlew.bat :core:test --tests "*Aa*"` — Expected: FAIL (classes missing).
- [ ] **Step 4: Implement** `model/*`, `Errors.kt`, `Aa.kt` by porting `base.py`, `errors.py`, `aa.py` line by line.
- [ ] **Step 5: Run** the same command — Expected: PASS, 18 + all AA vector cases.
- [ ] **Step 6: Ledger.**

---

### Task 4: CBFF codec

**Files:** Create `core/.../protocols/Cbff.kt`; Test `CbffTest.kt` (port of `test_cbff.py`, 20), `CbffVectorTest.kt`

**Interfaces:**
- Consumes: Task 3 model, `VectorSupport`.
- Produces: `class CbffProtocol(pin: Int = 1234, mac: String? = null, clock: WallClock = …, mono: Mono = SystemMono) : Protocol`; top-level `fun crypt(frame: ByteArray, mac: String): ByteArray`, `fun validFeaa(frame: ByteArray): Boolean`, `fun normalizeMac(mac: String): String` (used by Detect).

- [ ] **Step 1:** Port the 20 tests. **Step 2:** Vector test (replays `mono` through `ReplayMono`). **Step 3:** Run `--tests "*Cbff*"` → FAIL. **Step 4:** Port `cbff.py` (including the 10 s "assume off" window, locked-beacon rate limit, PIN-rejected problem). **Step 5:** Run → PASS. **Step 6:** Ledger.

---

### Task 5: Neo and ABBA codecs

**Files:** Create `Neo.kt`, `Abba.kt`; Test `NeoTest.kt` (12), `AbbaTest.kt` (9), `NeoVectorTest.kt`, `AbbaVectorTest.kt`

**Interfaces:**
- Produces: `class NeoProtocol(password: Long = 100000000, now: () -> Long = …) : Protocol` (CRC16/MODBUS framing); `class AbbaProtocol(mono: Mono = SystemMono) : Protocol`.

- [ ] Steps as Task 4: port tests → vector tests → FAIL → port `neo.py`, `abba.py` → PASS (`--tests "*Neo*" --tests "*Abba*"`) → ledger.

---

### Task 6: Detection and frame reassembly

**Files:** Create `Detect.kt`, `Reassembler.kt`; Test `DetectTest.kt` (port of `test_detect.py`, 5), `DetectVectorTest.kt`, `ReassemblerTest.kt`

**Interfaces:**
- Produces:
  - `data class Candidate(val family: String, val writeUuid: String, val notifyUuid: String)`; `object Detect { val LABELS: Map<String,String>; fun familiesForGatt(chars: Map<String, Set<String>>): List<Candidate>; fun classify(frame: ByteArray, mac: String?): String?; fun make(family: String, cfg: AppConfig, mac: String?, uuids: Pair<String,String>? = null, now: () -> Long = …): Protocol; fun probeFrames(family: String, cfg: AppConfig, mac: String?, now: () -> Long = …): List<ByteArray> }` (`AppConfig` from Task 8 — until then `make`/`probeFrames` take `pin: Int, neoPassword: Long, fanOnlyOptIn: Boolean`; Task 8 adds the `AppConfig` overloads).
  - `class Reassembler(private val lengthOf: (ByteArray) -> Int?, private val mono: Mono, private val staleAfterS: Double = 0.3) { fun push(chunk: ByteArray): List<ByteArray> }` — returns whole frames in order; a buffered partial frame older than 300 ms is dropped when the next chunk arrives; a chunk whose start has no known length while the buffer is empty passes through unchanged (detection still sees it).

- [ ] **Step 1:** Port `test_detect.py`; write `DetectVectorTest` over `detect.json`.
- [ ] **Step 2:** Write `ReassemblerTest`: `splits_and_concatenations_parse_like_whole_frames` (for every parse frame in the four codec vector files: split into 20-byte chunks, and also concatenated with the next frame, then re-chunked at every offset 1..len — `push` output equals the original frame list); `stale_partial_frame_is_dropped` (first 20 bytes, advance mono 0.31 s, a new whole frame → only the new frame); `unknown_header_passes_through`.
- [ ] **Step 3:** Run `--tests "*Detect*" --tests "*Reassembler*"` → FAIL. **Step 4:** Implement (`frameLength` for each codec derived from its parser). **Step 5:** → PASS. **Step 6:** Ledger.

---

### Task 7: Programme engine

**Files:** Create `core/.../programs/ProgramEngine.kt`; Test `ProgramEngineTest.kt` (port of `test_programs.py`, 31), `EngineVectorTest.kt`

**Interfaces:**
- Produces: `sealed interface Action { data class Power(val on: Boolean); data class Level(val n: Int); data class Temp(val c: Double); data class Mode(val mode: String) }`; `fun isHeating(s: HeaterState): Boolean`; `@Serializable data class EngineState(...)` (everything `save_state()` holds); `class ProgramEngine(settings: () -> AppConfigView) { fun startTurbo(s, now, minutes: Double?): List<Action>; fun startBurnOff(s, now, minutes: Double? = null, reason: String = "manual"); fun requestStop(s, now, skipBurnOff: Boolean = false); fun cancel(s, now); fun userOverride(); fun emergencyStop(now); fun onExit(s, now); fun tick(s, now); fun saveState(): EngineState; fun loadState(e: EngineState); fun emergencyActive(): Boolean; fun busy(): Boolean; fun status(s, now): ProgramStatus }` with all constants of `programs.py` (`EMERGENCY_RETRY_S = 1.0`, `EMERGENCY_MAX_ATTEMPTS = 10`, `EMERGENCY_WATCH_S = 8.0`, `FINISH_RETRY_S = 5.0`, `FINISH_MAX_ATTEMPTS = 5`, `START_TIMEOUT_S = 180.0`, …). `@Serializable data class ProgramStatus(program, reason, then, remaining_s, total_s, emergency, finishing, cooldown)` with Python field names. `AppConfigView` = read-only map view of settings (`burn_off_minutes`, `burn_off_on_start`, `burn_off_on_stop`, …).

- [ ] **Step 1:** Port the 31 tests. **Step 2:** `EngineVectorTest`: per trace, replay each step with its `settings` and `args`; compare `out` (as `[kind,value]`), `error`, `status`, `busy`, `emergency_active`; `save_state`/`load_state` use `slot`. **Step 3:** Run `--tests "*Engine*"` → FAIL. **Step 4:** Port `programs.py`. **Step 5:** → PASS (31 + every trace, including the 200 random walks). **Step 6:** Ledger.

---

### Task 8: Usage tracker and app config

**Files:** Create `usage/UsageTracker.kt`, `usage/UsageStore.kt`, `config/AppConfig.kt`; Test `UsageTrackerTest.kt` (port of `test_usage.py`, 14), `UsageVectorTest.kt`, `AppConfigTest.kt`, `ConfigVectorTest.kt`

**Interfaces:**
- Produces:
  - `interface UsageStore { fun read(): JsonObject?; fun write(all: JsonObject) }` (same file layout as Python `usage.json`); `class UsageTracker(store: UsageStore?, deviceKey: String, lowPct: Double = 15.0) { fun update(s: HeaterState, now: Double); fun refill(litresAdded: Double?); fun setTank(l: Double); fun setFuelLeft(l: Double); fun setRates(min: Double, max: Double); fun resetTotal(); val factor: Double; var lowPct: Double; fun snapshot(): UsageSnapshot }` — `UsageSnapshot` fields named as Python `snapshot()`.
  - `class AppConfig(values: MutableMap<String, JsonElement>)` with typed getters for every key in `config.py DEFAULTS` **except** `style`, plus new keys: `theme` (`system|light|dark|colourful|neon`, default `system`), `neon_glow` (`#rrggbb`, default `#ff2bd6`), `neon_accent` (default `#00f0ff`), `calm_visuals` (false), `battery_prompt_shown` (false); `companion object { val DEFAULTS; fun coerce(key: String, value: JsonElement, current: JsonElement): JsonElement; fun load(text: String?): AppConfig }`; `fun toJson(): String`. `AppConfigView` (Task 7) is implemented by it. Adds the `Detect.make/probeFrames(AppConfig)` overloads.
- [ ] **Step 1:** Port the 14 usage tests and the still-applicable `test_api.py` tests (`test_config_roundtrip`, `test_corrupt_config_falls_back_to_defaults`, `test_load_coerces_hand_edited_values`, `test_programme_and_style_settings_are_validated` minus `style`, `test_infinity_in_settings_file_does_not_crash`, `test_set_config_rejects_bad_values`). Add `theme_accepts_the_five_themes_only`, `neon_colours_must_be_hex`.
- [ ] **Step 2:** Vector tests over `usage.json` and `config.json` (skip vector cases for keys `theme` and `style`; record that as a ruling).
- [ ] **Step 3:** Run `--tests "*Usage*" --tests "*Config*"` → FAIL. **Step 4:** Port `usage.py`, `config.py`. **Step 5:** → PASS. **Step 6:** Ledger.

---

### Task 9: Demo heater (simulator)

**Files:** Create `sim/SimHeater.kt`, `sim/SimTransport.kt` (after `controller/Transport.kt` exists — create `Transport.kt` here); Test `SimulatorTest.kt` (port of `test_simulator.py`, 5)

**Interfaces:**
- Produces: `interface Transport { val mac: String?; suspend fun scan(timeoutS: Double): List<DeviceInfo>; suspend fun connect(address: String, onFrame: (ByteArray) -> Unit, onDisconnect: () -> Unit, background: Boolean = false): Map<String, Set<String>>; suspend fun startNotify(uuid: String); suspend fun write(uuid: String, data: ByteArray); suspend fun disconnect() }`; `data class DeviceInfo(address, name, rssi: Int?, heaterHint: Boolean)`; `class TransportException(val kind: Kind, message: String) : Exception(message) { enum class Kind { BLUETOOTH_OFF, NOT_FOUND, FAILED } }`; `class SimHeater(cabin: Double = 11.5, pin: Int = 1234, random: kotlin.random.Random = Random.Default) { fun handle(frame: ByteArray): List<ByteArray>; fun advance(seconds: Double); fun frame(): ByteArray }`; `class SimTransport(timeScale: Double = 1.0, heater: SimHeater = SimHeater(), scope: CoroutineScope) : Transport` (address `"DEMO"`, name `"Demo heater 8 kW"`, chars `{uuid16(0xFFE1): {"read","write","notify"}}`, replies after 40 ms, ticks every 100 ms).
- [ ] Port the 5 tests → FAIL → port `simulator.py` → PASS (`--tests "*Simulator*"`) → also `sim_frames_parse_with_aa_codec_across_a_full_run` (start → running → stop → standby, every frame parses) → ledger.

---

### Task 10: Heater controller

**Files:** Create `controller/Snapshot.kt`, `controller/Messages.kt`, `controller/HeaterController.kt`; Test `ControllerTest.kt` (port of `test_controller.py`, 41, with `FakeTransport` ported), `ControllerOutOfRangeTest.kt`

**Interfaces:**
- Consumes: Tasks 3–9.
- Produces:
  - `@Serializable data class Snapshot(seq, link: String /* idle|scanning|connecting|connected|reconnecting */, demo, device: DeviceRef?, family, familyLabel, state: HeaterState?, caps: Capabilities?, statusAge: Double?, fresh, program: ProgramStatus?, usage: UsageSnapshot?, devices: List<DeviceInfo>, scanning, error: String?, notice: String?, exitPending: Boolean)`; `data class HistoryPoint(seq, t, cabin, target, case, voltage)`; `data class LogEntry(seq, t, dir, hex, note)`; `data class CmdResult(ok: Boolean, error: String? = null, queued: Boolean = false, factor: Double? = null)`.
  - `interface PlatformHooks { fun keepAwake(on: Boolean) {} }`.
  - `class HeaterController(config: AppConfig, transportFactory: (String) -> Transport, saveConfig: ((AppConfig) -> Unit)?, usageStoreFor: ((String) -> UsageStore)?, programStore: ProgramStore?, hooks: PlatformHooks, mono: Mono, wall: () -> Double, dispatcher: CoroutineDispatcher)` with `val snapshot: StateFlow<Snapshot>`, `val history: StateFlow<List<HistoryPoint>>` (max 3600), `val log: StateFlow<List<LogEntry>>` (max 2000), and `suspend fun` versions of every Python public method: `scan, connect(address, name), startDemo, disconnect, power(on), setMode, setLevel, setTemp(c), setSetting(key, value), turbo(minutes), burnOffNow(minutes), stopHeater(skipBurnOff), cancelProgram, emergencyStop, refill(litres), setTank, setFuelLeft, setRates, resetRunTotal, clearError, clearLog, applyOptions, reconnect(): Boolean, shutdown`. All state lives on `dispatcher` (single thread); constants and strings from `controller.py` (`DETECT_WAIT_S`, `FRAME_GAP_S`, `POWER_REVERSAL_S`, `RECONNECT_HINT_AFTER`, `NOT_FRESH`, `STILL_RESPONDING`, `EMERGENCY_BUSY`, `NO_PROTOCOL`, family labels).
  - `Messages`: Android wording — `BT_OFF = "Bluetooth is turned off. Turn it on, then try again."`; `NOT_FOUND = "{name} wasn't found. Make sure the heater has power and is within a few metres, then search again."`; `CANT_REACH = "Can't reach the heater — out of range, or the PC app / Sunster app is connected to it."` (used for connect failure and as the reconnect hint after 3 failures).
  - Frames received go through one `Reassembler` per connection (lengths from the current/candidate protocol) before `onFrame`. Reconnect attempts call `connect(…, background = true)` wrapped in a 60 s timeout, then cancelled and re-issued (foreground connects: 25 s). `suspend fun kickReconnect()` cancels the current wait and starts a new attempt at once (Bluetooth switched back on, service restart).
- [ ] **Step 1:** Port the 41 tests using `kotlinx-coroutines-test` (`StandardTestDispatcher`, virtual time; `mono`/`wall` from the test scheduler). Keep names.
- [ ] **Step 2:** Write `ControllerOutOfRangeTest`: `turbo_end_while_out_of_range_is_sent_on_return` (turbo 15 min → disconnect at 5 min → advance to 20 min → reconnect → within one status the restore frame is written, exactly once); `emergency_while_out_of_range_is_sent_first_on_return`; `reconnect_hint_after_three_failed_attempts_says_cant_reach`; `background_attempt_is_reissued_after_60_s`; `kick_reconnect_retries_immediately`; `split_notifications_are_reassembled` (FakeTransport delivers each status in 20-byte chunks).
- [ ] **Step 3:** Run `--tests "*Controller*"` → FAIL. **Step 4:** Port `controller.py` method by method, keeping every ledger fix (freshness gate, latch, epoch, `_frames_for` projected state, single-flight connect, write timeout 5 s, finish/exit paths). **Step 5:** Run twice → PASS both times. **Step 6:** Ledger.

---

### Task 11: Alerts, programme persistence, safe exit

**Files:** Create `alerts/AlertRules.kt`, `controller/ProgramStore.kt`; Modify `HeaterController.kt` (persistence + `exit`); Test `AlertRulesTest.kt`, `ProgramResumeTest.kt`, `ExitTest.kt`

**Interfaces:**
- Produces:
  - `enum class AlertKind { LINK_LOST_DURING_PROGRAMME, ENDING_SENT_AFTER_RETURN, FAULT, LOW_FUEL, LOW_VOLTAGE, CO_HIGH, PROGRAMME_FINISHED, PROGRAMME_FAILED, EMERGENCY_CONFIRMED, EMERGENCY_FAILED, RESUMED_AFTER_KILL }`; `data class Alert(kind, title: String, text: String)`; `class AlertRules { fun next(prev: Snapshot?, now: Snapshot): List<Alert> }` (keeps its own memo so each occurrence alerts once; low voltage: heater low-voltage fault, or `< 11.8 V` when voltage ≤ 16 V, `< 23.6 V` when > 16 V; CO `≥ 50 ppm`). Example text: `"Lost the heater during turbo — it stays at level 10 until you're back in range."`, `"Couldn't set turbo back — heater still at level 10."`
  - `interface ProgramStore { fun save(saved: SavedProgramme?); fun load(): SavedProgramme? }`; `@Serializable data class SavedProgramme(address: String, name: String, savedAtWall: Double, engine: EngineState)`.
  - Controller: saves whenever `engine.busy()` or the engine state changes (null when idle); `suspend fun resumeSaved(): Boolean` (discard with notice if older than 12 h; else connect and load the engine state once the first status arrives, then notice `"The phone stopped the app — resumed turbo"`); `suspend fun exit(): ExitOutcome` where `enum class ExitOutcome { DONE, WAITING_FOR_HEATER }` — connected: `on_exit` path then disconnect and clear the store → `DONE`; link down with an owed ending → keep reconnecting, `snapshot.exitPending = true`, disconnect automatically once the ending matches → `WAITING_FOR_HEATER`; `suspend fun abandonExit()` disconnects and clears.
- [ ] **Step 1:** Tests: `AlertRulesTest` — one test per `AlertKind` firing once and not repeating on the next identical snapshot, plus `no_alerts_for_demo_disconnect_by_user`. `ProgramResumeTest.killed_mid_turbo_resumes_and_ends` (controller A starts turbo and saves; discard A; controller B from the same store with heater out of range → `resumeSaved()`; heater returns after the end time → restore sent once; store cleared); `stale_saved_programme_is_discarded_with_notice`. `ExitTest`: `exit_while_connected_finishes_then_disconnects`, `exit_out_of_range_waits_then_sends_ending_then_disconnects`, `abandon_exit_disconnects_and_clears`, `clean_exit_leaves_nothing_saved`.
- [ ] **Step 2:** Run `--tests "*Alert*" --tests "*Resume*" --tests "*Exit*"` → FAIL. **Step 3:** Implement. **Step 4:** → PASS; full `:core:test` → PASS. **Step 5:** Ledger.

---

### Task 12: Android BLE transport

**Files:** Create `app/.../ble/GattPort.kt`, `GattQueue.kt`, `AndroidGattPort.kt`, `AndroidBleTransport.kt`; Test `app/src/test/.../ble/GattQueueTest.kt`, `AndroidBleTransportTest.kt` (JVM, fake `GattPort`)

**Interfaces:**
- Consumes: `Transport`, `DeviceInfo`, `TransportException` (Task 9).
- Produces:
  - `interface GattPort` — thin wrapper over one `BluetoothGatt` + callback: `connect(autoConnect: Boolean)`, `discoverServices()`, `requestMtu(n)`, `writeDescriptor(cccd)`, `write(uuid, data, withResponse)`, `close()`, and a `Flow<GattEvent>` (`Connected`, `Disconnected(status)`, `ServicesDiscovered(chars)`, `MtuChanged(mtu)`, `WriteDone(status)`, `DescriptorDone(status)`, `Notification(uuid, bytes)`).
  - `class GattQueue(port: GattPort)` — at most one operation in flight; each op awaits its matching event (5 s timeout).
  - `class AndroidBleTransport(context: Context, portFactory: (address: String) -> GattPort) : Transport` — connect sequence: connect (direct, 20 s; or `autoConnect = true` when `background`, no own timeout) → discover services → `requestMtu(517)` (log the result; continue on failure) → return chars with props (`read`, `write`, `write-without-response`, `notify`). `startNotify` writes the CCCD. Status 133 on a direct connect → close, wait 600 ms, retry once. Every disconnect → `close()`. Scan 6 s with the `NAME_HINTS`/`SERVICE_HINTS` and sort of `transport.py`; Bluetooth off → `TransportException(BLUETOOTH_OFF)`; address not seen → `NOT_FOUND`.
- [ ] **Step 1:** Tests: `operations_never_overlap`, `op_times_out_after_5_s`, `mtu_requested_before_notify`, `mtu_failure_is_not_fatal`, `status_133_retries_once_then_fails`, `background_connect_uses_auto_connect`, `disconnect_always_closes`, `write_type_follows_properties`, `scan_sorts_heaters_first`.
- [ ] **Step 2:** Run `.\gradlew.bat :app:testDebugUnitTest --tests "*Gatt*" --tests "*AndroidBle*"` → FAIL. **Step 3:** Implement (`AndroidGattPort` is the only class touching `BluetoothGatt`). **Step 4:** → PASS. **Step 5:** Ledger.

---

### Task 13: Foreground service, notifications, wake lock, battery help

**Files:** Create `app/.../service/HeaterService.kt`, `Notifications.kt`, `NotificationModel.kt`, `WakePolicy.kt`, `BatteryHelp.kt`; `app/.../data/FileStores.kt`; `HeaterApp.kt`; Modify `AndroidManifest.xml`; Test `app/src/test/.../service/NotificationModelTest.kt`, `WakePolicyTest.kt`, `BatteryHelpTest.kt`, `FileStoresTest.kt`

**Interfaces:**
- Consumes: `HeaterController`, `AlertRules`, `ExitOutcome`, stores (Tasks 10–11), `AndroidBleTransport`, `SimTransport`.
- Produces:
  - `fun notificationModel(s: Snapshot): NotificationModel` (`title`, `text`, `progress: Pair<Int,Int>?`, `actions: List<NotifAction>` with `NotifAction { STOP, EMERGENCY_STOP, DISCONNECT, ABANDON }` — never a start action). Text examples: `"Heating · 21.4° → 22°"`, `"Out of range — reconnecting"`, `"Finishing turbo when the heater is back in range"`.
  - `fun shouldHoldWakeLock(s: Snapshot): Boolean` — true while connected/reconnecting and (heater not confirmed off **or** `program.program != null` **or** emergency sending **or** finishing running **or** `exitPending`).
  - `data class MakerSteps(maker: String, steps: List<String>, intentHint: String?)`; `fun makerSteps(manufacturer: String): MakerSteps?` — OPPO/OnePlus/realme, Samsung, vivo, Xiaomi/Redmi/POCO, Honor/Huawei per spec; Google/others → null.
  - `FileStores`: `ConfigFile`, `UsageFile : UsageStore`, `ProgramFile : ProgramStore` (atomic write via temp + rename in `filesDir`).
  - `HeaterService` (type `connectedDevice`, `START_STICKY`): owns one `HeaterController` (dispatcher = single thread); exposes it to the activity through a bound `LocalBinder`; posts the ongoing notification from `notificationModel`, alerts from `AlertRules` on channel `alerts` (one vibration); holds/releases a partial wake lock from `shouldHoldWakeLock`; `onStartCommand` handles notification actions and calls `resumeSaved()` when restarted; a receiver for `BluetoothAdapter.ACTION_STATE_CHANGED` calls `kickReconnect()` when Bluetooth turns back on; `onTaskRemoved` → `exit()`; stops itself on `DONE` / disconnect.
  - Manifest: permissions from the spec, service declaration, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
- [ ] **Step 1:** Tests: `NotificationModelTest` (`no_start_action_ever` over a set of snapshots incl. heater off; `out_of_range_text`; `exit_pending_shows_abandon`); `WakePolicyTest` (`held_while_heating`, `held_while_programme_or_exit_pending_even_out_of_range`, `released_when_off_and_idle`); `BatteryHelpTest` (`oppo_family_gets_colorOS_steps`, `samsung_gets_never_sleeping`, `pixel_needs_nothing_extra`); `FileStoresTest` (`atomic_write_survives_partial_temp_file`).
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "*service*" --tests "*FileStores*"` → FAIL. **Step 3:** Implement. **Step 4:** → PASS; `:app:assembleDebug` → SUCCESS. **Step 5:** Ledger.

---

### Task 14: Theme system and shared visual components

**Files:** Create `ui/theme/Themes.kt`, `Contrast.kt`, `Fonts.kt`, `res/font/*` (Inter, Rajdhani, Orbitron — subset Latin), `ui/components/Dial.kt`, `DialMath.kt`, `Flame.kt`, `Sparks.kt`, `NeonEffects.kt`, `HoldButton.kt`, `Tiles.kt`, `PhaseTracker.kt`, `ProgramCard.kt`, `FaultBanner.kt`; Test `app/src/test/.../ui/ContrastTest.kt`, `app/src/androidTest/.../HoldButtonTest.kt` (`DialMath` is tested in Task 15)

**Interfaces:**
- Produces:
  - `enum class ThemeChoice { SYSTEM, LIGHT, DARK, COLOURFUL, NEON }`; `data class HeaterTokens(bg, surface, line, text, muted, accent, accent2, cold, ok, danger, neonGlow, neonAccent, isNeon, isColourful, fonts)` with values from the mockup's CSS (`.ph`, `.ph.light`, `.ph.colour`, `.ph.neon`); `enum class NeonPreset(glow: Color, accent: Color)` (the five pairs); `@Composable fun HeaterTheme(choice, neonGlow, neonAccent, calm: Boolean, content)` providing `LocalHeaterTokens` and `LocalCalm` (true if `calm_visuals` or the system animator scale is 0).
  - `fun contrast(a: Color, b: Color): Double` (WCAG).
  - Components (all read `LocalHeaterTokens`, all animation off when `LocalCalm`): `Dial(room: Double?, target: Double?, range: IntRange, mode, levelRange, level, phase, onTargetDrag: ((Double) -> Unit)?)` — 270° arc, gradient value arc (cold→amber→ember; colourful gradient; neon glow arc + tick ring turning + dashed ring), target notch, centre temperature (neon: glitch layers), phase animation inside (flame flicker / glowing plug / spinning fan), sparks while burning, colourful conic halo; `HoldButton(label, holdMs = 600, enabled, onConfirmed)` with fill animation and haptic on confirm; `PhaseTracker(phase)`; `ReadingTile(key, value, stale: Boolean)`; `ProgramCard(status: ProgramStatus, …)` with countdown ring; `FaultBanner(code, text)`.
- [ ] **Step 1:** Tests: `ContrastTest.every_theme_text_pairs_meet_4_5` (text/bg, text/surface, muted/bg ≥ 4.5 for Light, Dark, Colourful, every NeonPreset; danger label on E-stop ≥ 4.5); `HoldButtonTest`: `tap_does_not_fire`, `hold_600ms_fires_once`, `release_early_cancels`, `recomposition_mid_hold_fires_once` (theme swapped at 300 ms, still exactly one call at 600 ms).
- [ ] **Step 2:** Run `:app:testDebugUnitTest --tests "*Contrast*"` → FAIL; tune token values (keep the mockup's look) until PASS.
- [ ] **Step 3:** Implement components. Visual check: a `@Preview`-equivalent debug screen `ThemeGalleryScreen` (debug builds only) showing the dashboard parts in all five themes; screenshot each on the emulator (Task 17 has the AVD; if not yet created, create it here) and compare against `docs/mockups/themes.html`.
- [ ] **Step 4:** Run `:app:connectedDebugAndroidTest --tests "*HoldButton*"` → PASS. **Step 5:** Ledger (with screenshot paths).

---

### Task 15: View model, adaptive scaffold, Connect and Dashboard screens

**Files:** Create `ui/HeaterViewModel.kt`, `ui/AppScaffold.kt`, `ui/screens/ConnectScreen.kt`, `DashboardScreen.kt`, `MainActivity.kt` (replace placeholder); Test `app/src/test/.../ui/DialMathTest.kt`, `app/src/androidTest/.../DashboardTest.kt`, `ConnectTest.kt`

**Interfaces:**
- Consumes: service binder (Task 13), components (Task 14).
- Produces: `MainActivity` accepts intent extra `demo` (Boolean) to start straight into the demo heater, like Windows `--demo`. `class HeaterViewModel(app) : AndroidViewModel` — binds `HeaterService`, exposes `snapshot`, `history`, `log`, `config` flows and one suspend-wrapping function per controller action, plus `pendingFor(control)` (pending until the heater reports the value, as Windows `S.pending`); results with `ok=false` surface as a snackbar with `error`. `DialMath`: `fun targetFromAngle(deg: Float, range: IntRange, unit: String): Double` and `fun nudge(target: Double, dir: Int, unit: String): Double` — in °F step whole °F and convert with `fToC` exactly as `app.js` does (`#17` fix). `AppScaffold`: window size class compact → bottom bar (Heater, History, Settings, Log); medium/expanded → navigation rail and two-pane dashboard (dial + phase left; actions, programme card, readings right).
- Connect screen: permission flow (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, then `POST_NOTIFICATIONS`), Bluetooth-off prompt (`ACTION_REQUEST_ENABLE`), scan list (heaters first, signal bars), last heater one-tap, "Try the demo heater"; first heater connect → battery-optimisation explanation + `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (once, `battery_prompt_shown`).
- Dashboard: as the mockup and spec (E-STOP top right while connected, dial, phase tracker, tiles + "More readings", mode switch incl. Fan only when caps allow, Start (HoldButton) / Stop (tap; second tap during shutdown burn-off = stop now), Turbo (sheet 15/30/60/until changed; HoldButton when off), Burn off (HoldButton when off), programme card, fault banner, stale/out-of-range dimming, fuel card with Refilled sheet). Haptics per spec.
- [ ] **Step 1:** Tests: `DialMathTest.fahrenheit_targets_step_whole_degrees` (from 22 °C shown as 72 °F, nudge +1 → value whose `cToF` is 73, equal to `fToC(73.0)`), `celsius_nudges_by_0_5_or_1_as_windows`; `DashboardTest` (demo heater through the real service): `start_requires_hold`, `stop_runs_shutdown_sequence_to_standby`, `turbo_then_stop_restores_previous_level`, `emergency_stop_confirms`, `theme_change_while_pending_sends_nothing` (log shows one frame), `two_pane_on_expanded_width` (test rule sets 900 dp width); `ConnectTest.demo_button_connects_and_shows_dashboard`.
- [ ] **Step 2:** Run → FAIL. **Step 3:** Implement. **Step 4:** Run `:app:testDebugUnitTest --tests "*DialMath*"` and `:app:connectedDebugAndroidTest --tests "*Dashboard*" --tests "*Connect*"` → PASS. **Step 5:** Ledger.

---

### Task 16: History, Settings, Log screens

**Files:** Create `ui/screens/HistoryScreen.kt`, `SettingsScreen.kt`, `LogScreen.kt`, `ui/components/ColourPicker.kt`; Test `app/src/test/.../ui/ChartMathTest.kt`, `app/src/androidTest/.../SettingsTest.kt`, `LogTest.kt`

**Interfaces:**
- Produces:
  - History: three stacked Canvas charts (room + target, heat exchanger, voltage) over 5/15/60 min; `fun chartPoints(points: List<HistoryPoint>, windowS: Int, nowT: Double, width: Float, height: Float, pick: (HistoryPoint) -> Double?): List<Offset>` (gaps where null); neon draws glowing strokes.
  - Settings: heater settings from `caps.settings` by kind (`choice`, `int` with step, `bool`, `time` HH:MM / 15-min durations, `action` e.g. Sync clock), "Experimental" badge, timer warning text from the spec; app settings: theme picker with live mini-previews, Neon presets + `ColourPicker` (hue ring + saturation/value square + hex field) for glow and accent, Calm visuals, refresh rate, reconnect on launch; Programmes (burn-off minutes/on start/on stop, turbo minutes, fan-only opt-in); Fuel (tank, rates, set fuel left, reset run total, low-fuel %); Battery (exemption state + `makerSteps`); Advanced (PIN, Neo password, address override; changing them reconnects with the controller's notice).
  - Log: live list (monospace, TX/RX colours from tokens) with notes; Export → `ActivityResultContracts.CreateDocument("text/plain")` writing the same text format as `api.py export_log` (`heater-log-YYYYMMDD-HHMMSS.txt`); Share; Clear.
- [ ] **Step 1:** Tests: `ChartMathTest` (`window_clips_old_points`, `null_values_make_gaps`); `SettingsTest` (`changing_tank_volume_sends_and_confirms` on the demo heater, `neon_preset_applies_both_colours`, `custom_colour_persists_across_restart`, `pin_change_reconnects_with_notice`); `LogTest.export_writes_frames_in_windows_format`.
- [ ] **Step 2:** Run → FAIL. **Step 3:** Implement. **Step 4:** → PASS. **Step 5:** Ledger.

---

### Task 17: Release build, end-to-end on emulators, size and speed

**Files:** Create `android/build.ps1`, `keystore.properties` (ignored), adaptive icon `res/mipmap-*` (flame); Modify `app/build.gradle.kts` (release signing from `keystore.properties`, R8 + resource shrinking); Test `app/src/androidTest/.../EndToEndTest.kt`

**Interfaces:**
- Produces: `.\build.ps1 [-SkipTests]` → runs `:core:test :app:testDebugUnitTest`, then `:app:assembleRelease`, copies to `android\dist\BluetoothDieselHeaterControl-1.0.0.apk`, prints size. Key: `%USERPROFILE%\.android-keys\sunster-heater.jks` created with `keytool` (RSA 4096, 10 000 days); passwords random, stored only in `keystore.properties`.
- [ ] **Step 1:** Create AVDs: `pixel_9_pro_xl`, a foldable profile (`pixel_fold`), and a 360 dp phone; all on the installed system image.
- [ ] **Step 2:** Write `EndToEndTest.demo_full_run` (runs as `connectedDebugAndroidTest`): demo connect → Start hold → heating → Turbo 15 → Stop → shutdown sequence → standby → Emergency stop path → switch to Neon (Acid) → ongoing notification present with Stop and Emergency stop and no Start (UiAutomator) → swipe app from Recents → service stops after a clean exit.
- [ ] **Step 3:** Run it on all three AVDs → PASS. Then smoke-test the **release** APK on `pixel_9_pro_xl`: `adb install -r dist\BluetoothDieselHeaterControl-1.0.0.apk`, `adb shell am start -n com.dieselheater.app/.MainActivity --ez demo true`, wait 5 s, `adb exec-out screencap -p > docs\screenshots\release-demo.png` — Expected: dashboard with a room-temperature reading (R8 broke nothing). Screenshot the dashboard in every theme on `pixel_9_pro_xl` and unfolded on `pixel_fold` into `android/docs/screenshots/`.
- [ ] **Step 4:** Check size and start-up: APK ≤ 10 MB (fail the build script otherwise); `adb shell am start -W` cold start `TotalTime` on `pixel_9_pro_xl` recorded (target < 1000 ms).
- [ ] **Step 5:** `apksigner verify --print-certs dist\BluetoothDieselHeaterControl-1.0.0.apk` → verified, signer = the new key. Ledger.

---

### Task 18: Independent review and fixes

**Files:** Modify whatever the review finds; append findings and fixes to the ledger.

- [ ] **Step 1:** Dispatch a fresh reviewer (most capable model) with: the spec, the ledger, `../heater_app/controller.py` + `programs.py` + codecs, and `core/` + `app/ble` + `app/service`. Brief: find any divergence from the Python in bytes sent or programme actions, any safety rule from Global Constraints that the Kotlin breaks, Android lifecycle holes (service death, swipe-away, Doze, Bluetooth off), and UI states that hide safety information.
- [ ] **Step 2:** Fix each Critical/Important finding test-first (RED → GREEN), as the Windows rounds did.
- [ ] **Step 3:** Full verification: `.\build.ps1` → all tests PASS, APK built; `EndToEndTest` on `pixel_9_pro_xl` → PASS.
- [ ] **Step 4:** Write `android/README.md` (install by sideloading, permissions, battery steps per maker, the key back-up warning, building with `build.ps1`) and a hand-over note in the shared notes folder for the parent session (what's in `android/`, what to ignore, that the key lives outside the repo). Ledger: `Final: …`.
