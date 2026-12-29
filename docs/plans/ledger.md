# SDD ledger — plan: android/docs/plans/2026-11-19-android-app.md
Spec: android/docs/2026-11-19-android-app-design.md (approved 2026-11-19). Execution: subagent-driven (user choice).
Setup: Ruling: no git and no worktree — the parent session owns git in this folder and the task forbids git commands; each task's review package is a `diff -ruN` of android/ against a snapshot taken before the task (scratchpad sdd-tools/snap.sh, pkg.sh) — cost if wrong: no history to roll back a bad task (snapshots kept in the scratchpad instead).
Setup: Ruling: ledger lives here (plan's Global Constraints) and the SDD workspace (briefs, reports, review packages) is android/.sdd/, ignored by android/.gitignore — cost if wrong: one extra ignored folder.

## Pre-flight scan
| Tasks | Shared file / interface | Finding |
|---|---|---|
| 1 → all | env.ps1, Gradle skeleton, .gitignore | T1 Step 1 needs the user to accept the Android SDK licence (not yet given); SDK only needed by :app. See ruling R1. |
| 1 ↔ 15 | MainActivity.kt | T1 placeholder, T15 replaces it — consistent. |
| 2 → 3,4,5,6,7,8 | vectors/*.json formats | Formats defined in T2 Interfaces; consumers replay them — consistent. |
| 3 → 4,5,6 | Protocol.frameLength (abstract) | T3 makes it abstract but only T6 tests it — R2. |
| 6 ↔ 8 | Detect.make/probeFrames(AppConfig) | Plan already stages it (interim params, T8 adds overloads) — consistent. |
| 7 ↔ 8 | AppConfigView | Defined T7, implemented by AppConfig in T8 — consistent. |
| 9 → 10,12,13 | controller/Transport.kt | Created in T9 though listed under controller/ — consistent. |
| 10 ↔ 11 | ProgramStore in HeaterController ctor | T10's ctor lists `programStore: ProgramStore?` but ProgramStore is created in T11 — R3. |
| 10 → 11,13 | Snapshot.notice / exitPending | Defined T10 (defaults), driven by T11 — consistent. |
| 13 ↔ 8,11 | FileStores implements UsageStore / ProgramStore | consistent. |
| 14 ↔ 15 | DialMath.kt | Listed in T14 files, specified and tested in T15 — R4. |
| 14 ↔ 17 | AVD | T14's connected HoldButton test needs an emulator before T17 creates AVDs — R5. |
| 12,13 ↔ 1 | SDK, :app | :app tasks need T1's SDK half — R1 ordering. |
| T1 self | steps 1–7 | Consistent apart from R1. |
| T2 self | fixed clocks vs "all 169 must pass" | Patching the AA/CBFF default clocks may change Python test outcomes — R6. |
| T3–T9 self | tests vs code | Consistent. |
| T10 self | 41 ported tests + 6 new | Consistent after R3. |
| T11 self | Modify HeaterController | Consistent after R3. |
| T12–T16 self | | Consistent. |
| T17 self | release smoke uses `--ez demo true` | Provided by T15 — consistent. |
| T18 self | | Consistent. |
No plan-mandated rubric defects found (T1 SmokeTest asserts a value; it is a toolchain check).

## Rulings
R1: Task 1 runs in two halves. 1a now: JDK, Gradle wrapper, :core skeleton + SmokeTest, env.ps1 (SDK vars may point at the not-yet-installed SDK path), .gitignore (+ `.sdd/`), ledger. 1b after the user accepts the Android SDK licence: SDK packages, emulator acceleration check, :app skeleton, `:app:assembleDebug`. Order: 1a, 2–11, 1b, 12–18 — :core needs no SDK — cost if wrong: :app build problems surface later.
R2: each codec task (3, 4, 5) implements its own `frameLength`; Task 6 tests them all through the reassembler — cost if wrong: a codec's frameLength first exercised in Task 6.
R3: Task 10 leaves `programStore` out of the HeaterController constructor; Task 11 adds it as `programStore: ProgramStore? = null` along with ProgramStore.kt — cost if wrong: none.
R4: DialMath.kt is created in Task 15, not Task 14 — cost if wrong: none.
R5: Task 14 creates the `pixel_9_pro_xl` AVD; Task 17 adds the foldable and 360 dp ones — cost if wrong: none.
R6: if fixing a default clock in Task 2 makes any Python test fail, record that clock's real readings into the step (like `mono`) instead of fixing it; all 169 must still pass — cost if wrong: replay needs the recorded clock values.
Task 1a: dispatched (sonnet), base snapshot base-1

Task 1a: complete (tests: .\gradlew.bat :core:test -> 1 passed)
Task 1a versions: JDK Temurin 17.0.21+9, Gradle 9.9.2, Kotlin 2.4.21, kotlinx-coroutines 1.11.0, kotlinx-serialization 1.13.0, JUnit 6.1.3 (Jupiter 6; pre-declared AGP 9.5.1, Compose BOM 2026.11.01)
Task 1a: implementer DONE (Temurin 17.0.21, Gradle 9.9.2, Kotlin 2.4.21); review dispatched (sonnet)
R7 (replaces R6): Task 2 records clock readings instead of fixing clocks — each codec step carries `"clock": [[h,m]…]` (AA/CBFF `_clock` calls) and `"epoch": [int…]` (Neo `_now` calls) alongside `mono`; `ctor` has no clock/now fields. Tasks 3–5 replay all three through Replay clocks — it removes any risk of changing Python test outcomes — cost if wrong: none (format decided before any consumer exists).
R8: Task 2 records traces only from the deterministic unit-test modules (test_aa, test_cbff, test_neo, test_abba, test_detect → codec/detect; test_programs → engine; test_usage → usage; test_api config parts → config). test_controller/test_simulator still run (all must pass) but are not recorded: their timing varies run to run, and the controller is covered by its Kotlin test port (Task 10). Real monotonic readings are stored relative to the trace's first reading, rounded to 0.01 s, so re-runs are byte-identical — cost if wrong: controller-path codec calls only covered by sweeps + ported tests.
R9: Task 2 runs Python with bytecode writing off and the pytest cache disabled (`-p no:cacheprovider`, PYTHONDONTWRITEBYTECODE=1) and APPDATA pointed at a temp dir, so nothing outside android/ is written — cost if wrong: none.
Task 1a: complete (no git; review clean — Approved, 0 Critical/Important). Minors carried to Task 1b: add `.kotlin/` and `.idea/` to .gitignore; make env.ps1 PATH edits idempotent; move junit-platform-launcher into the version catalog.
Task 2: dispatched (sonnet), base snapshot base-2
Task 2: complete (tests: ..\.venv\Scripts\python.exe tools\gen_vectors.py -> 169 passed)
Task 2 vectors: codec_AA 97 cases/3552 steps; codec_CBFF 118/2112; codec_NEO 50/592; codec_ABBA 41/507; detect gatt 518 + classify 145 + probe 43; engine 240 traces/3982 steps; usage 22 traces/3359 steps; config coerce 1937 + load 32
Task 2: implementer DONE_WITH_CONCERNS — Ruling: accept recorded-then-fixed default clock values (12:00, epoch 1795132800) for byte-identical output; replay uses the recorded readings either way — cost if wrong: none. Ruling R10: config.json holds Python-only int() quirks ("1_000", Unicode digits); Kotlin AppConfig rejects those (keeps current value) and ConfigVectorTest skips cases whose input string contains '_' or non-ASCII digits — safe direction, only hand-edited files affected — cost if wrong: a hand-edited Android settings value is ignored. Review dispatched (sonnet).
Task 2: review — Needs fixes (1 Important: no °F start states for CBFF/ABBA so their F paths are unswept).
Task 2: minor (deferred): _spread subsamples timer_start/timer_duration ranges to 150 values (endpoints kept).
Task 2: minor (deferred): enc() writes non-finite floats as "NaN"/"Infinity" strings, indistinguishable from string inputs in config coerce vectors.
Task 2: minor (deferred): engine args keep Python int vs float (22 vs 22.0) — Kotlin replayers must read numbers as Double.
Task 2: minor (deferred): sweeps freeze monotonic, so CBFF/ABBA timing branches are covered only by test-recorded traces.
Task 2 fix round 1: complete (F states for CBFF 10 / ABBA 3; 169 passed; two runs identical)
Task 2: fix round 1/5 (1 addressed, 0 open — F twins for CBFF/ABBA; re-review clean). Task 2: out-of-scope (deferred): CBFF F twin masks set temp with & 0xFF (harmless).
Task 2: complete (no git; review clean after 1 fix round). Vectors: codec_AA 97 cases, CBFF 198, NEO 50, ABBA 65; detect 518/171/43; engine 240 traces; usage 22; config 1937/32.
Task 3: dispatched (sonnet), base snapshot base-3
Task 3: complete (tests: .\gradlew.bat :core:test -> 116 passed (18 AaTest + 97 AaVectorTest + 1 smoke))
Task 3: implementer DONE_WITH_CONCERNS (116 passed: AaTest 18, AaVectorTest 97, smoke 1). Concerns 1,2,5 accepted (camelCase + @SerialName; FaultText.of mirrors Python describe() returning ""; reflection for allow_ventilation replay is test-only).
R11: AA plain frames (18 or 20 bytes — the parser accepts both for AA55, so the head can't tell) return null from frameLength, so the reassembler passes them through whole; they always fit one 20-byte notification. Only the 48-byte encrypted frames are reassembled. Task 6's concatenation cases apply only to frames whose frameLength is non-null — cost if wrong: two plain AA frames packed in one notification would not be split (not seen from real heaters).
Task 3: R11 applied (117 passed); review dispatched (sonnet)
Task 3: complete (no git; review clean — 0 Critical/Important).
Task 3: minor (carried to Task 4): VectorSupport parse branch assumes `frame`; failed-parse steps are {op,args,mono,error} — read args[0], compare error.
Task 3: minor (carried to Task 4): Aa.kt String.format for heater clock/part number uses default locale — use Locale.ROOT everywhere in core.
Task 3: minor (deferred): allow_ventilation replay via reflection; pyRound NaN/Infinity differs from Python ValueError (unreachable after clamps).
Task 4: dispatched (sonnet), base snapshot base-4
Task 4: complete (tests: . .\env.ps1; .\gradlew.bat :core:test -> 335 passed; Cbff: 20 ported + 198 vector)
Task 4: implementer DONE (Cbff 20 + 198 vectors, full core green); review dispatched (sonnet)
Task 4: complete (no git; review clean — Approved, 0 Critical/Important).
R12: CBFF `CB FF` status heads (plain or MAC-decrypted) have frameLength 47 — protocol-research "Status (47 B decrypted; header CB FF or FE AA 00 00 2F 00 80 00)", and every CB FF status frame in the vectors is 47 bytes; the Task 4 implementation returned null, which would leave a CB FF status split across 20-byte notifications unparsed — carried to Task 5 as a small fix — cost if wrong: a 46-byte CB FF status (Python accepts ≥46) would wait for a byte that never comes and be dropped as stale.
R13: SystemMono must never be negative (JVM nanoTime origin is arbitrary; Python monotonic is positive): define it as seconds since a process-wide origin + 1e6 — keeps every "0.0 = no window" initial value (CBFF assumeOffUntil, ABBA toggle) in the past — carried to Task 5 — cost if wrong: none.
Task 4: minor (deferred): files rewritten with LF endings show as whole-file diffs (Aa.kt, Errors.kt, VectorSupport.kt) — normalise line endings in Task 17's .gitattributes/.editorconfig.
Task 5: dispatched (sonnet), base snapshot base-5
Task 5: complete (tests: . .\env.ps1; .\gradlew.bat :core:test -> 475 passed; Neo 13 + 50 vectors, ABBA 10 + 65 vectors; R12 + R13 applied)
Task 5: implementer DONE (475 core tests green; Neo 13+50, ABBA 10+65, R12/R13 tests); review dispatched (sonnet)
Task 5: complete (no git; review clean — Approved, 0 Critical/Important). Task 5: minor (deferred): Neo frameLength trusts byte1 for any of its four heads (parser still rejects bad sizes).
R14: Task 6 adds `Detect.frameLength(head: ByteArray, mac: String?): Int?` — first non-null of AA, CBFF(mac), NEO, ABBA frameLength — for reassembly before the family is known (Task 10 uses it during detection, then the chosen protocol's) — cost if wrong: none.
R15: ReassemblerTest uses frames from `parse` steps with ok:true; frames whose frameLength is null must be ≤ 20 bytes and pass through whole (R11); split/concatenate-at-every-offset cases only for frames with a known length — cost if wrong: none.
Task 6: dispatched (sonnet), base snapshot base-6
Task 6: complete (tests: . .\env.ps1; .\gradlew.bat :core:test -> 1216 passed)
Task 6: implementer DONE (1216 core tests green); review dispatched (sonnet)
Task 6: review — Approved but 1 Important (Reassembler: no cap on declared length; staleness timed from last chunk → a garbage FE AA/Neo head can swallow real frames while chunks keep arriving < 0.3 s apart). Fix round 1 dispatched.
Task 6: minor (deferred): Detect duplicates NeoProtocol's default localEpoch.
Task 6: minor (deferred): a held 1–5-byte unknown fragment is prepended to the next chunk within 0.3 s (rare misalignment).
Task 6: minor (deferred): ReassemblerTest `known > 10` floor — add per-family counts.
Task 6: fix round 1/5 (1 addressed, 0 open — length cap 64 + staleness from partial start; re-review clean). 1218 core tests green.
Task 6: complete (no git; review clean after 1 fix round).
Task 7: dispatched (opus — safety-critical engine), base snapshot base-7
Task 7: complete (tests: . .\env.ps1; .\gradlew.bat :core:test -> 1491 passed; Engine: 31 ported + 240 traces + engine_state_round_trips_through_json + cooldown_progress_rounds_like_python)
Task 7: implementer DONE (1491 core tests green; 31 ported + 240 traces + round-trip + rounding test; mutation check reported). Review dispatched (sonnet).
R16 (for Task 11): EngineState holds monotonic seconds; a new process has a different Mono origin. SavedProgramme stores savedAtWall and savedAtMono; on resume shift every monotonic timestamp by (monoNow − savedAtMono) − (wallNow − savedAtWall) via `EngineState.shifted(by: Double)` so elapsed wall time counts (a turbo that should have ended while the app was dead ends at once) — cost if wrong: a resumed programme would end at the wrong time.
Task 7: complete (no git; review clean — Approved, 0 Critical/Important).
Task 7: minor (carried to Task 8): AppConfig must implement AppConfigView.double/int/bool with coercion (a numeric-string setting must not silently become the default).
Task 7: minor (carried to Task 11): give the persisted SavedProgramme/EngineState a schema version field before it is written to disk.
Task 7: minor (deferred): finishTick treats a null restore as done (Python would raise; unreachable); AppConfigView.int unused.
Task 8: dispatched (sonnet), base snapshot base-8
Task 8: complete (tests: . .nv.ps1; .\gradlew.bat :core:test -> 3212 passed; Usage/Config subset 1721 passed)
Task 8: implementer DONE (3212 core tests green; 297/1937 coerce vectors skipped per R10); review dispatched (sonnet)
Task 8: review — Approved but 1 Important (UsageTracker.clamp propagates NaN where Python's max(lo,min(hi,v)) yields hi → NaN in snapshot would break JSON encoding). Fix round 1 dispatched.
Task 8: minor (offered in fix round, optional): R10 quirk filter applied to all keys — restrict to numeric keys and replay the other 32 cases.
Task 8: minor (deferred): pyStrip doesn't strip U+0085; unquoted lenient literals (1d, 0x…) not FLOAT_RE-checked.
Task 8: fix round 1 complete (NaN clamp parity; tests: :core:test -> 3249 passed)
Task 8: fix round 1/5 (1 addressed, 0 open — NaN clamp mirrors Python; R10 filter narrowed to numeric keys, 265 skips; re-review clean). 3249 core tests green.
Task 8: complete (no git; review clean after 1 fix round).
Task 9: dispatched (sonnet), base snapshot base-9
Task 9: complete (tests: . .\env.ps1; .\gradlew.bat :core:test -> 3256 passed; SimulatorTest 7 passed)
Task 9: implementer DONE (3256 core tests green); review dispatched (sonnet)
Task 9: review — Approved but 1 Important (SimHeater mutated from ticker and write without synchronisation if the scope is multi-threaded). Fix round 1 dispatched.
Task 9: minor (offered in fix round, optional): onFrame set before connect's 300 ms delay; no disconnect test.
Task 9: minor (deferred): setting values > 255 silently truncated by toByte (Python bytearray would raise); a reply queued before disconnect+reconnect reaches the new callback.
Task 9: fix round 1 complete (tests: :core:test -> 3258 passed)
Task 9: fix round 1/5 (1 addressed, 0 open — SimHeater synchronized, @Volatile transport fields, onFrame after connect delay, 2 tests; re-review clean). 3258 core tests green.
Task 9: complete (no git; review clean after 1 fix round). Task 9: minor (deferred): concurrency test is a smoke test (torn-but-parseable reads not caught); SimTransport.connect replaces onFrame/ticker non-atomically.
R17: Task 10's controller also owns `suspend fun setConfig(patch: JsonObject): ConfigResult` (port of api.set_config: coerce via AppConfig, save, applyOptions, reconnect when pin/neo_password/mac_override changed with notice "Saved. Reconnecting to the heater to use the new details.") and `fun exportLogText(): String` (api.export_log's text format) — the pywebview Api layer has no Android equivalent, so the controller is their home; ported tests test_changing_pin_while_connected_reconnects + an export-format test — cost if wrong: none.
Task 10: dispatched (opus — safety-critical controller), base snapshot base-10
Task 10: complete (tests: . .\env.ps1; .\gradlew.bat :core:test --tests "*Controller*" -> 57 passed (41 ported + 6 out-of-range + 3 R17 + 7 safety), run twice with --rerun --no-build-cache; full .\gradlew.bat :core:test -> 3315 passed)
Task 10: implementer DONE (agent hit a usage limit while finishing; work, report and ledger line were complete on disk). Notes carried forward: controller.config is only safe to read on the dispatcher — UI uses ConfigResult.config (Tasks 13–16); scans call transportFactory("") = real Bluetooth (Task 13); protocols built by Detect.make use SystemMono (production-identical). Review dispatched (opus — safety-critical).
User (2026-11-20): "Accept it for me" — explicit authorisation to accept the Android SDK licence on their behalf.
Task 1b: dispatched (sonnet), base snapshot base-1b. Ruling: runs while Task 10's review is read-only; any Task 10 fix round waits until 1b is done so review diffs don't mix — cost if wrong: none.
Task 1b: complete (tests: . .\env.ps1; .\gradlew.bat :core:test :app:assembleDebug -> BUILD SUCCESSFUL, APK app\build\outputs\apk\debug\app-debug.apk 33773500 bytes; :core 3315 tests, 0 failures)
Task 1b versions: compileSdk 37.2 (platforms;android-37.2 rev 2; platforms;android-37.0 also installed), targetSdk 37, build-tools 37.0.0, system image android-37.0 google_apis x86_64, platform-tools 37.0.3, emulator 37.3.10, cmdline-tools build 15859902, AGP 9.5.1, Compose BOM 2026.11.01 (pre-declared versions worked), activity-compose 1.12.0.
Task 1b ruling: compileSdk is 37.2 (not 37.0) because Compose UI 1.13.0 requires compile against API 37.1+; no kotlin-android plugin (AGP 9 built-in Kotlin); android-application and kotlin-compose plugins declared apply-false in root build.gradle.kts (required, otherwise AGP fails with BaseVariant NoClassDefFoundError).
Task 1b accel-check: `emulator -accel-check` -> "accel: 0 / WHPX(10.0.26300) is installed and usable. / accel" (acceleration usable).
Task 1b licences: sdkmanager --licenses accepted on user's authorisation ("Accept it for me"); all SDK package licences accepted.
Task 1b: implementer DONE (SDK 37.2/37.0, build-tools 37.0.0, WHPX usable, debug APK 33.8 MB unminified); review dispatched (sonnet)
Task 1b: review — Approved. Its one Important (no release minify/shrink yet) is Task 17's job per the plan — Ruling: not a 1b defect; carried to Task 17 (isMinifyEnabled, isShrinkResources, proguard rules) — cost if wrong: none.
Task 1b: complete (no git; review clean).
Task 1b: minor (carried to Task 13): set android:allowBackup="false" (settings hold the heater PIN / Neo password).
Task 1b: minor (deferred): add kotlin { jvmToolchain(17) } to :app for symmetry; keep ui-tooling under debugImplementation if added; libs.versions.toml composeBom line-ending churn.
Task 10: review (opus) — Needs fixes: Important 1 (two concurrent kickReconnect calls start two reconnect loops → orphaned GATT holding the heater's only connection); Important 2 (caller cancellation drops a user's power(false) — Kotlin-only divergence, less safe direction).
Task 10: Ruling: review Minor 1 (userOverride runs before link/freshness checks, so a refused tap while out of range drops the pending turbo restore) and Minor 2 (a drop during the post-connect handshake while "reconnecting" is missed → link stuck "connected") are promoted into the fix round — the Android pocket use case (in and out of range) makes both load-bearing for the spec's out-of-range behaviour and Review Focus #2, even though Python shares them — cost if wrong: small extra divergence from Python, each pinned by a test.
Task 10: Ruling: review Minor 3 (Transport.connect cancellation contract unwritten; late onDisconnect from a cancelled attempt could tear down a good link) — fix round adds an attempt token filter in the controller and documents the contract on Transport.connect; Task 12 must honour it — cost if wrong: none.
Task 10: minor (deferred): reconnectNow reads device before connectGate; doScan rethrows every CancellationException; public mutable config/programs/usage confined to the dispatcher (UI must use ConfigResult/snapshot); LogExport version default "1.0.0" — app passes BuildConfig values (Task 16).
Task 10: fix round 1 dispatched (resume implementer, opus).
Task 10: fix round 1 implementer DONE (63 controller tests x2, 3321 core green; 7 failed before fixes). Deferred: link drop during first-time detection leaves link showing connected while a reconnect runs (as Python).
Task 10: fix round 1/5 (5 addressed, 1 new open — kickReconnect cancellable by its caller mid-join → no loop left running, and isActive-based join skip races t.connect against t.disconnect on the same transport).
Task 10: minor (offered in round 2): detached command failures never logged; F4 lost-link check misses a loss handled before connect returns.
Task 10: out-of-scope (carried to Task 11, which modifies HeaterController): re-check the power-reversal latch under cmdLock just before writing power frames (a Start tapped while a Stop is still queued passes the tap-time latch).
Task 10: out-of-scope (deferred to final review): commands capture p at tap time but look up transport per write — after a heater switch a queued command could reach the new heater within its 15 s window (teardown doesn't cancelCommands); builder refusals still drop the owed restore; Task 12 transport contract — connect after a cancelled disconnect must be safe, and say whether the factory returns a fresh Transport per connect.
Task 10: fix round 2 dispatched (resume implementer).
Task 10: fix round 2 implementer DONE (68 controller tests x2, 3326 core green; 5 new tests RED on round-1 code).
Task 10: fix round 2/5 (3 addressed, 1 new open — cancelConnect joins with isActive while teardown's join is now NonCancellable: a superseded connectFlow whose superseder's caller was cancelled finishes teardown late and nulls/closes a newer connection; reproduced by the reviewer's probe in the scratchpad).
Task 10: Ruling: round 3 makes the pattern systematic rather than patching one site — every public entry that changes connection state (connect, startDemo, disconnect, reconnect, kickReconnect, setConfig's reconnect) runs detached from its caller, every join is decided by !isCompleted, and teardown only clears/closes the transport it captured — the same caller-cancellation class has now produced a finding in each round — cost if wrong: connect/reconnect calls can take longer to return (UI must not await them on an interactive path).
Task 10: carried to Tasks 12/13/15: the Transport contract must say a cancelled connect() returns promptly (teardown now waits for it); the UI/service launch connect/reconnect/setConfig and never block an interactive path on them.
Task 10: fix round 3 dispatched (resume implementer).
Task 10: fix round 3 implementer DONE (70 controller tests x2, 3328 core green; 2 new tests RED on round-2 code).
Task 10: fix round 3/5 (1 addressed + ruling's 3 parts verified, 0 open; reviewer reproduced RED on round-2 code and probed pile-up: latest-wins preserved, 0 overlaps).
Task 10: complete (no git; review clean after 3 fix rounds). 70 controller tests, 3328 core green.
Task 10: minor (deferred): queued connects not coalesced (connectGatt churn on rapid taps); dead check in cancelConnect; kick during a failed-attempt release is dropped (loop backs off ≤15 s, pre-existing).
Task 10: out-of-scope (carried to Task 11): reconnectNow reads device/demo before connectGate — reconnect() during an in-flight disconnect() reconnects the heater the user just left, and reconnect() right after connect(other) supersedes the new choice; resolve the target under the gate / track the latest requested device. Also: shutdown() queued behind several begins can be cut by its 8 s limit before finishPrograms.
Task 11: dispatched (opus — resume/exit safety), base snapshot base-11
User (2026-11-21): hand simple/less complex work to less capable agents. Ruling: from here — Haiku for scoped re-reviews of small fix diffs and single-file mechanical fixes; Sonnet for Tasks 12–17 implementers and task reviews; Opus only for Task 11 (already running), safety-critical fix escalations and the Task 18 final review — cost if wrong: a cheaper reviewer misses something the final Opus review must then catch.
Task 11: complete (tests: . .\env.ps1; .\gradlew.bat :core:test --rerun --no-build-cache -> 3365 passed; Alert/Resume/Exit 32 passed; Controller 75 passed x2)
Task 11: implementer DONE_WITH_CONCERNS (3365 core green; controller 75 x2; refinements beyond brief listed in report). Carried to Task 13: service contract in task-11-report.md (call resumeSaved() first; keep the service while snapshot.exitPending). Deferred: exit intent not persisted across a kill; exit can't stop an already-started connect to another heater. Review dispatched (sonnet).
Task 11: review (sonnet) — Approved with 2 Important: (1) connected exit sends the ending once then disconnects and clears the store without waiting for the heater to match; (2) exit intent not persisted across a kill.
Task 11: Ruling on (1): the brief's "on_exit then disconnect" yields to the global safety rule "endings retried with visible failure" — after finishPrograms, a busy engine counts as owed even when connected, so exit waits (exitWatch) until matched or visibly failed — cost if wrong: an exit can take a few seconds longer.
Task 11: Ruling on (2): persist the exit intent in SavedProgramme (`exitRequested`), so a restarted service continues the exit (send the ending, then disconnect and stop) instead of lingering — cost if wrong: none.
Task 11: minor (deferred): natural-end PROGRAMME_FINISHED needs a snapshot within 5 s of the end (Doze could miss it); alert re-arm hysteresis + sticky 24 V documented; persist() does sync file IO on the dispatcher (Task 13 store must be atomic and fast); user disconnect while out of range mid-turbo drops the owed ending (UI should warn — Task 15).
Task 11: fix round 1 dispatched (resume implementer).
Task 11: fix round 1 implementer DONE (Resume+Exit 25, Controller 75 x2, core 3371 green; 4 RED before). Beyond ruling: a failed ending is kept saved and retried 5x on each app start until the user changes the setting/starts a programme/disconnects; a failed emergency is not kept.
Task 11: fix round 1/5 (2 addressed + optional minor, 0 open; re-review clean). Core 3371 green.
Task 11: complete (no git; review clean after 1 fix round).
Task 11: carried to Task 13 (core additions): (a) alerts must not depend on a conflated StateFlow collector seeing a ~250 ms snapshot — controller exposes `alerts: SharedFlow<Alert>` (buffered, replay 0) fed by AlertRules on every publish(); (b) a kept *failed* ending is retried on app start for at most 30 min (not the 12 h resume limit) so a heater the user has since changed from its panel isn't overridden or switched off hours later; (c) after leaveKeepingSaved a later normal disconnect must still clear the kept failed file.
Task 11: minor (deferred): failed emergency stop intentionally not kept for retry (EMERGENCY_FAILED alert raised) — documented trade-off.
Task 12: dispatched (sonnet), base snapshot base-12
Task 12: complete (tests: .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug -> 27 passed; 22 AndroidBleTransportTest + 5 GattQueueTest, build green)
Task 12: implementer DONE (27 app unit tests green, assembleDebug OK); review dispatched (sonnet)
Task 12: complete (no git; review clean — Approved, 0 Critical/Important).
Task 12: Ruling: NOT_FOUND is never produced (a direct connectGatt to an unseen address just times out as FAILED → controller shows CANT_REACH, which is accurate for the pocket use case) — accept the brief deviation — cost if wrong: a slightly less specific message for a mistyped/absent address.
Task 12: minor (deferred to final review): no-response write that never gets onCharacteristicWrite stalls 5 s then FAILED; ensureAlive/ready window can return a dead link (self-heals); router callbacks not try/caught (controller callbacks don't throw today); late WriteDone after an op timeout can complete the next op; scanner waits full timeout on immediate failure; mac not cleared on disconnect.
Task 13: dispatched (sonnet), base snapshot base-13
Task 13: complete (tests: :core:test --rerun -> 3375 passed; :app:testDebugUnitTest :app:assembleDebug -> 47 passed, APK builds)
Task 13: implementer DONE_WITH_CONCERNS (core 3375, app 47 green, APK builds). Carried to Task 15: start the service only via HeaterService.start() (permission-checked); battery intentHint launches must catch ActivityNotFoundException/SecurityException and fall back to appDetailsIntent. Review dispatched (sonnet).
Task 13: review (sonnet) — Approved with 2 Important: (1) refuse()/ensureForeground stopSelf without startForeground after startForegroundService → possible ForegroundServiceDidNotStartInTimeException crash; (2) after stopWhenIdle the bound service can run a later connect without foreground/wake lock/stop rule. Fix round 1 dispatched (resume implementer). Carried to Task 15: call HeaterService.start() before every connect and demo start.
Task 13: minor (offered in fix round): stopSelf without start id; updateOngoing vs stopForeground race + non-volatile lastModel; onDestroy releases wake lock before cancelling work; work.launch blocks lack an exception handler.
Task 13: minor (deferred): resumed programme after a stray-action restart runs without foreground (edge); config load on main thread in onCreate; wake lock renewal only on snapshots (6 h bound).
Task 13: fix round 1 complete (tests: :app:testDebugUnitTest :app:assembleDebug -> 50 passed)
Task 13: fix round 1 implementer DONE (app 50 green, builds).
Task 13: fix round 1/5 (Important 1 & 2 addressed; open: refuse() stopSelf can stop the service while exitPending and without start id; promotion retried every snapshot with no backoff; possible promote/stop flap on failed connect retries). Fix round 2 dispatched.
Task 13: fix round 2 complete (tests: :app:testDebugUnitTest :app:assembleDebug -> 52 passed)
Task 13: fix round 2 implementer DONE (app 52 green, builds).
Task 13: fix round 2/5 (4 addressed; open: possible never-stopping non-foreground service after refuse() with exitPending — STOP rule requires `foreground`; minor backoff/notice gaps).
Task 13: out-of-scope (deferred to final review): HeaterController failed protocol detection leaves link "connected" with proto == null, no poll, no retry (check vs Python NO_PROTOCOL behaviour).
Task 13: fix round 3 dispatched.
Task 13: fix round 3 complete (tests: :app:testDebugUnitTest :app:assembleDebug -> 53 passed)
Task 13: fix round 3 implementer DONE (app 53 green, builds).
Task 13: fix round 3/5 (finding 1 addressed; 2 minor gaps left — start() doesn't reset promotion backoff; start-path failure doesn't stamp lastPromoteAt — one extra attempt at most).
Task 13: complete (no git; Important findings all closed after 3 fix rounds; app 53 tests green).
Task 13: minor (deferred to final review): promotion backoff gaps above; confirm `armed` resets on a fresh start and doStop() is idempotent (stop fires on every idle snapshot while armed); ServicePolicyTest exit-pending assertion written indirectly. Task 17's emulator run must exercise service start → idle stop → restart.
Task 14: dispatched (sonnet), base snapshot base-14
Task 14: complete (tests: :app:testDebugUnitTest --tests *Contrast* -> 3 passed; :app:connectedDebugAndroidTest HoldButtonTest -> 5 passed; :app:assembleDebug ok)
Task 14: AVD pixel_9_pro_xl created (device definition pixel_9_pro_xl, system-images;android-37.0;google_apis;x86_64); emulator shut down.
Task 14: font payload 2,090,520 bytes in res/font (Inter var 876,576; Orbitron var 38,576; Rajdhani static x3 1,175,368), unsubsetted; OFL texts in assets/licenses. Screenshots: docs/screenshots/theme-{light,dark,colourful,neon,neon-acid,neon-blade,neon-ice,neon-inferno}.png
Task 14: implementer DONE (Contrast 3, HoldButton 5 on emulator, assembleDebug OK; fonts 2.09 MB variable Inter/Orbitron + static Rajdhani; contrast forced E-STOP red #c62a30). Controller viewed theme-neon/theme-light screenshots: faithful to the mockup; target line overlaps the dial arc ends; spark dots sit over the temperature digits. Review dispatched (sonnet).
Task 14: review (sonnet) — Needs fixes: Important (1) HoldButton fires after a mid-hold disable; (2) per-frame allocations in draw lambdas + shared-layer over-redraw during Neon animations; (3) target line overlaps the dial arc ends (screenshots). Fix round 1 dispatched (resume implementer), incl. sparks start at the flame and small cleanups.
Task 14: minor (deferred): fonts unsubsetted (Rajdhani 1.17 MB) — optional subsetting in Task 17 if the APK nears 10 MB.
Task 14: fix round 1 complete (tests: Contrast -> 3 passed; HoldButtonTest -> 6 passed; assembleDebug ok)
Task 14: fix round 1 implementer DONE (Contrast 3, HoldButton 6 on emulator, builds; 8 screenshots re-taken).
Task 14: fix round 1/5 (3 Important + minors addressed, 0 open; re-review clean, screenshots checked).
Task 14: complete (no git; review clean after 1 fix round).
Task 15: dispatched (sonnet), base snapshot base-15. Carried in: HeaterService.start() before every connect/demo; battery prompt with intentHint fallback (catch ActivityNotFound/Security → appDetailsIntent); never block on connect/reconnect/setConfig; config only via ConfigResult/suspend; "Contract for Task 15" in task-13-report.md; confirm before a user Disconnect while a programme ending is owed and the heater is out of range; move Dial's inline drag maths into DialMath; in-app alerts when notifications are denied.
Task 15: complete (tests: :app:testDebugUnitTest -> 66 passed; :app:connectedDebugAndroidTest ConnectTest+DashboardTest on pixel_9_pro_xl -> 7 passed)
Task 15: implementer DONE (app unit 66, connected Connect+Dashboard 7 on pixel_9_pro_xl, builds). Controller viewed dashboard-two-pane.png: dial says 'Level 5 / Manual' while the switch says Fixed level; phase label 'Standby' duplicated above the tracker; no cool-down card (implementer notes). Review dispatched (sonnet).
Task 15: review (sonnet) — Needs fixes, 5 Important: (1) no cool-down progress card (spec requires); (2) cancelled dial drag leaves an unsent draft shown as the target; (3) pending mode/target/level drawn as if confirmed on the dial and mode switch (anti-goal: optimistic UI); (4) Connect-screen Disconnect skips the owed-ending confirmation; (5) initial config read from disk on main, bypassing the controller. Observation "Level 5 / Manual" ruled not a defect (same mode). Fix round 1 dispatched (resume implementer).
Task 15: Ruling: Start stays allowed during cool-down, as on Windows (ledger "UI treats cool-down phase as off"); turbo/burn-off remain refused there by the engine — cost if wrong: none new.
Task 15: minor (offered in fix round): duplicate phase name by the tracker; theme-change-after-release test variant; stopHeater burn-first double tap; POST_NOTIFICATIONS on the demo path + message when BT permission denied; unused helpers in AppScaffold.
Task 15: minor (deferred): DialMath °F tie rounding half-even vs JS half-up (exact .5 only).
Task 15: fix round 1 complete (tests: :app:testDebugUnitTest -> 70 passed; connected ConnectTest+DashboardTest -> 9 passed)
Task 15: fix round 1 implementer DONE (unit 70, connected 9, builds; screenshots re-taken).
Task 15: fix round 1/5 (5 Important + minors addressed, 0 open; re-review clean). Controller viewed dashboard-dark.png (cool-down card OK).
Task 15: complete (no git; review clean after 1 fix round).
Task 15: minor (deferred to final review): Turbo/Burn off are refused in cool-down but don't look disabled enough (screenshot); brief default-theme flash at launch before config loads; cooling card needs snap.program non-null during cooldown; double-tap guard trades a <1.5 s "stop now" double tap.
Task 16: dispatched (sonnet), base snapshot base-16. Carried in: "Contract for Task 16" in task-15-report.md; exportLogText gets the real BuildConfig version/revision (Task 10 minor).
Task 16: complete (tests: :app:testDebugUnitTest -> 80 passed; :app:connectedDebugAndroidTest DashboardTest+SettingsTest+LogTest -> 14 passed (Settings/Log re-run twice, 6 passed each); :app:assembleDebug OK)
Task 16: implementer DONE_WITH_CONCERNS (unit 80, connected Dashboard+Settings+Log 14, builds; screenshots history-neon/settings-theme/log). Review dispatched (sonnet).
Task 16: review (sonnet) — Needs fixes, 3 Important (History): chart drag blocks page scroll; pointerInput keyed on nowT cancels drags every second; per-redraw allocations in drawPane. Fix round 1 dispatched (resume implementer) with cheap minors: export on VM scope + catch-all, saveNeon preview race/dispose, snackbar bottom inset, mask PIN/Neo password and keep digits only.
Task 16: minor (deferred): hex field saves per keystroke; near-black custom glow makes non-text visuals invisible (no 3:1 guard); CommitField reset wipes typing; ChoiceSheet re-sends the selected option; leading-zero Neo password loses zeros.
Task 16: fix round 1 implementer DONE (unit 83, connected Settings+Log+History 7, builds).
Task 16: fix round 1/5 (3 Important + 4 minors addressed, 0 open; Haiku re-review clean).
Task 16: complete (no git; review clean after 1 fix round).
Task 16: minor (deferred to final review): Neo field accepts 10 digits but save rejects > 0xFFFFFFFF with a misleading message; chart selection moves on press (a vertical swipe starting on a chart moves the marker); heat-series gradient still built per draw; chart cache key omits minSpan / relies on new list instances; HistoryTest has a vacuous assertion; saveNeon coroutine has no catch (an exception escapes viewModelScope → crash); possible unused imports in LogScreen.
Task 4 minor (line-ending normalisation): Ruling: not done — git's own normalisation handles it when the parent commits android/ — cost if wrong: noisy diffs.
Task 17: dispatched (sonnet), base snapshot base-17. Carried in: release minify + shrinkResources + proguard/serialization keep rules (Task 1b); E2E exercises service start → idle stop → restart (Task 13).
Task 17: complete (APK dist\BluetoothDieselHeaterControl-1.0.0.apk 4,035,147 bytes = 3.85 MB, R8 + shrinkResources; cold start TotalTime 846/914/835 ms on pixel_9_pro_xl; AVDs pixel_9_pro_xl, pixel_fold (Pixel Fold, 2208x1840@420), small_phone (720x1280@320 = 360 dp); EndToEndTest (demo_full_run + icon) passed on all three; apksigner: Verifies (v2), signer CN=Bluetooth Diesel Heater Control, SHA-256 77f8ed32...ea35f48; no git)
Task 17: implementer DONE_WITH_CONCERNS — dist\BluetoothDieselHeaterControl-1.0.0.apk 4,035,147 bytes (3.85 MB), v2 signature CN=Bluetooth Diesel Heater Control, cold start 846/914/835 ms (pixel_9_pro_xl), EndToEndTest green on pixel_9_pro_xl, pixel_fold (unfolded 2208x1840) and small_phone (360 dp); release resume verified with a planted SavedProgramme (serializers survive R8); swipe-from-Recents checked by hand. Review dispatched (sonnet).
Task 17: Controller finding: phone-colourful.png / fold-colourful.png are pixel-for-pixel the Dark theme (file sizes within 3 bytes of the dark shots; no gradient backdrop or gradient buttons) — the Colourful theme may not apply in the real app (the gallery renders it). Dispatched a separate debug-and-fix task "17b" (sonnet, systematic debugging) in parallel with the read-only Task 17 review — cost if wrong: one extra investigation.
Task 17b: dispatched (sonnet), base snapshot base-17b
Task 17: review (sonnet) — Needs fixes, 2 Important: key creation isn't scripted/idempotent in build.ps1 (and no check the .jks exists); a missing keystore.properties gives AGP's unclear error instead of a clear GradleException when a release task runs. Fix round 1 waits until Task 17b (in progress, touches build outputs) finishes — never two writers at once.
Task 17: minor (offered in fix round): hold() try/finally for autoAdvance; build.ps1 copies to dist before the size check and hard-codes the version; ThemeShotsTest tearDown leaves neon colours changed. Deferred: broad @Serializable keep rule and redundant component keeps (safe at 3.85 MB); notification-shade fallback can no-op (NotificationManager assertion is the real guard).
PAUSED (user request, 2026-11-21). State on pause:
- Tasks 1–16 complete and reviewed. Task 17 built (dist\BluetoothDieselHeaterControl-1.0.0.apk, 3.85 MB, signed) but its review left 2 Important open (scripted idempotent key creation in build.ps1 + check .jks exists; clear GradleException when keystore.properties is missing for a release task) plus offered minors — fix round 1 not yet dispatched.
- Task 17b (Colourful theme renders as Dark in the real app) was STOPPED mid-run: its last words suggest the fix was in and phone-colourful.png now renders (~1.1 MB), but no report/ledger line was written and the test/build runs may be incomplete. Base snapshot base-17b exists in the scratchpad for a diff. On resume: SendMessage the 17b agent (or a fresh sonnet implementer with android\.sdd\ brief context) to finish — state root cause, regression test RED/GREEN, re-run ThemeShotsTest, testDebugUnitTest, assembleDebug, build.ps1 — then a Haiku/Sonnet re-check.
- Then: Task 17 fix round 1 → re-check → Task 18 final whole-branch review (Opus) → fix wave → README + hand-over note to the parent session.
- Emulator shut down, Gradle daemons stopped. No git run.

Task 17b: complete (root cause: ThemeShotsTest screencap raced the first frame after a theme switch, so each shot showed the previous theme; the app itself applies Colourful correctly; tests: new SettingsTest picking_colourful_in_settings_applies_the_colourful_theme via backdrop_colourful tag, RED with tag disabled then GREEN; ThemeShotsTest now waits for a stable frame)
Task 17b: root cause — not an app bug: ThemeShotsTest captured before the new theme's frame reached the display (every shot showed the previous theme). Fixed the test (capture until two consecutive md5s match), added testTag backdrop_colourful and SettingsTest picking_colourful_in_settings_applies_the_colourful_theme (RED/GREEN). fold-*.png still stale — regenerate in the Task 17 fix round. 17b's diff will be re-checked together with the Task 17 fix round (diff vs base-17b).
Task 17: fix round 1 done (keystore guard in gradle + idempotent key step in build.ps1, version from gradle, size check before copy; hold() finally; ThemeShots neon reset; fold screenshots regenerated; APK unchanged 3.85 MB, same signer)
Task 17: fix round 1 implementer DONE (gradle missing-keystore error verified, idempotent key step, versionName read, size check before copy, hold() finally, ThemeShots tearDown; fold shots regenerated and viewed; APK unchanged 4,035,147 bytes, same signer; key + properties hashes unchanged). Combined re-check of 17b + fix round dispatched (haiku).
Task 17/17b: combined re-check (haiku) — Ruling: its one "Important" (SettingsTest uses assertDoesNotExist without an import → androidTest won't compile) is wrong: assertDoesNotExist is a member of SemanticsNodeInteraction, and `:app:compileDebugAndroidTestKotlin` succeeds (controller ran it, exit 0) — cost if wrong: none (verified). All other findings addressed.
Task 17: complete (no git; review clean after 1 fix round + 17b). Task 17b: complete.
Task 17: minor (deferred to final review): release-keystore guard keys on task names containing "release" (testReleaseUnitTest fails without keystore.properties; plain `assemble`/`build` still get AGP's error); build.ps1 key-creation path never executed (key existed) and a keytool-ok/Set-Content-fail leaves an orphan .jks; keytool passwords visible in the process list during creation; ThemeShots "two identical frames" can match a stale frame and non-convergence isn't a failure.
All 18 plan tasks implemented (17 + 17b); Task 18 final whole-tree review dispatched (opus).
Task 18: final review (opus) — "Ready: with fixes": 0 Critical, 4 Important (I1 resumed programme invisible to the UI, no in-app E-STOP, "Stop trying" silently deletes it; I2 Bluetooth off while connected can leave the link "connected" forever; I3 hold buttons never look disabled; I4 "Reconnect on launch" does nothing), 10 Minor. Review: android\.sdd\task-18-review.md.
Task 18: Ruling: M6 (lock-screen notification actions run without unlocking) stays — they are only Stop / Emergency stop / Abandon, stop-direction actions the pocket use case needs from the lock screen — cost if wrong: someone with the phone could stop the heater without unlocking.
Task 18: fix wave dispatched (one sonnet fixer, all findings except M6), base snapshot base-18f.
Task 18: fix wave complete (I1-I4, M1-M5, M7-M10 + triage items fixed; M6 left as ruled; core 3386 tests, app unit 97, connected 37 on pixel_9_pro_xl, all green; APK dist\BluetoothDieselHeaterControl-1.0.0.apk 4,051,531 bytes = 3.86 MB; report .sdd\task-18-fix-report.md)
Task 18: fix wave DONE (core 3386, app unit 97, connected 37 on pixel_9_pro_xl; APK 4,051,531 bytes; key untouched). Deviations: I1 resumed panel offers queued E-STOP but no Stop out of range; M3 notification offers only E-STOP while out of range with something owed. Scoped re-review dispatched (opus).
Task 18: fix wave re-review (opus) — all findings addressed, no new Critical/Important; "Ready to hand over: Yes". Re-review: android\.sdd\task-18f-rereview.md.
Task 18: parked — N1 CBFF heater refusing the PIN is dropped/reconnected every ~30 s by the new status watchdog (PIN hint flickers; repeated "Lost the heater" if a programme is owed) — Ruling: parked as a known issue; the user's heater is AA66, and the PIN problem is still reported — cost if wrong: a CBFF user with a wrong PIN sees a flickering hint until they fix the PIN.
Task 18: parked — N2 notification countdown restarts during ignition before the programme timer starts; N3 a resume raises "Programme resumed" and "Lost the heater" together; N4 owed-programme wording ("ends the moment it answers", "E-STOP is queued now") can mislead; N5 Bluetooth-off drops the demo heater — Ruling: parked, cosmetic/demo-only, offered to the user as an optional polish round — cost if wrong: minor confusion.
Task 18: to verify on the user's phone: M8 (keyboard over Settings fields; no adjustResize) and M10 (direct reconnects every 3rd attempt).
Task 18: complete. README written (android\README.md, 135 lines). Final APK: android\dist\BluetoothDieselHeaterControl-1.0.0.apk, 4,051,531 bytes, signed (CN=Bluetooth Diesel Heater Control).
Finish: Ruling: android/.sdd (git-ignored) is kept rather than deleted — with no git history here, its reports are the only record behind the ledger's references — cost if wrong: a few MB of ignored files.
v1.0.1 (2026-11-22): N1-N5 fixed test-first (sonnet); haiku check found 2 regressions in the first attempt (watchdog credited junk frames; resume alert suppression unbounded) - fixed: progress only on a parsed status or a protocol-reported problem; resume quiet period ends on first connect or after 60 s. Core 3392, app 99 green; APK 4,051,535 bytes. Repo: github.com/3nz0fred/Bluetooth-Diesel-Heater-Control (private), releases v1.0.0 and v1.0.1.
v1.0.2 (2026-11-22): dial centred on wide phones (connected test dial_is_centred_on_wide_screens, RED 184 vs 224 dp). OPEN (user: wait until Wednesday 2026-11-25): real heater shows 0 V / 0 deg exchanger and a low-voltage alert — only the protocol parse writes voltage, so the heater's frames decode to 0; need the phone's Log export (RX hex) + the protocol label before fixing; then also guard alerts against impossible 0 V readings (defence in depth).
OPEN for Wednesday 2026-11-25 (user, 2026-11-22): add a Settings switch to turn off keeping the Bluetooth connection in the background. Agree first: what happens when the app leaves the screen with it off (disconnect + no foreground service), and owed programme endings (must still be sent — stay connected until nothing is owed?).
2026-11-26: background-connection switch built (sonnet) — 'Stay connected in the background' + 'If a programme is running when you leave: Finish it first | Disconnect at once' (user asked for both as an option). Review (sonnet) + 2 fix rounds + haiku re-check: disconnect-at-once keeps an undelivered ending saved and resumes it on return; system flows don't count as leaving; return reconnects regardless of Reconnect on launch; emergency never abandoned. Not yet released (waiting on zero-readings log).
2026-11-29 (user): v2.0.0 started. Updater source: user first chose a public releases repo, then said make the app repo itself PUBLIC instead — done (gh repo edit --visibility public; commits use the GitHub noreply address, no personal paths in tracked files; heater BLE MAC appears in 2 docs/tests, harmless). Updater reads public releases of 3nz0fred/Bluetooth-Diesel-Heater-Control. Icon/logo redesign dispatched (sonnet) in parallel with the drop fix — Ruling: allowed because they touch disjoint files (res/drawable+branding+README vs ble/controller) — cost if wrong: an edit collision to merge.
2026-11-30: Codex review (codex-cli 0.172, bundled source via stdin because its Windows sandbox blocked all commands): 2 Important, 1 Minor. Ruling: 'level/target allowed after Stop' is by design — CBFF setpoint frames after a stop carry power-off (tests test_setpoint_frames_after_a_stop_never_say_power_on, test_nothing_powers_on_after_a_stop_in_any_family) and AA level frames don't carry power; cost if wrong: a setpoint change during cool-down restarts a heater. Fixed: updater 50 MB cap + https final URL; README first-connect wording. Gemini review not run: free tier daily quota exhausted (gemini-3.x-pro has no free quota; 3.8-flash 20/day) — retry after the quota resets.

2026-12-29 | P03, beta.8 (e31dbba). Two heaters can have identical names and readings. Include the owner in notification equality and validate the binding when a button fires. Same-name simulator tests reject stale direct actions and accept a fresh Stop. Abandon has model coverage only.
