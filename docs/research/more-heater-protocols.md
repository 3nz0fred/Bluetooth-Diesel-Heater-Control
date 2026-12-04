# Additional diesel / parking heater BLE protocols (research 2026-11-30)

Scope: protocols NOT already in `docs/protocol-research.md` (AA55/AA66, CBFF/FEAA, Neo/DZ06, ABBA).
Method: web search + read of public repos/docs. No code was copied; only protocol facts are recorded.
All findings are second-hand (from other people's reverse engineering/APK analysis); nothing was verified on hardware.

Licence key: MIT = facts + attribution fine; LGPL/GPL = do not copy code, facts only; none stated = treat as all-rights-reserved, facts only.

## Source list and licences

| Tag | URL | Licence |
|---|---|---|
| SP-HA | https://github.com/Spettacolo83/homeassistant-diesel-heater (docs/protocols/*.md) | MIT |
| SP-lib | https://github.com/Spettacolo83/diesel-heater-ble (const.py, protocol.py, tests) | MIT |
| MSOFT | https://github.com/mSoftMS/AirHeater-BLE (PROTOCOL.md, hcalory-ble.yaml) | MIT |
| EF-ctl | https://github.com/evanfoster/hcalory-control (Python lib/CLI, Hcalory W1) | LGPL-3.0 (facts only) |
| EF-ha | https://github.com/evanfoster/hcalory-ble (HA integration; no protocol docs) | MIT |
| WH | https://github.com/warehog/esphome-diesel-heater-ble (AirHeaterBLE app, AA55/AA66) | none stated |
| SINISE | https://github.com/sinise/autoterm-heater-control (Autoterm UART) | none stated |
| MRJONES | https://gitlab.com/mrjones.id.au/bluetoothheater (wired 1200-baud serial protocol, "BlueWire") | GPLv3 |
| HA forum | https://community.home-assistant.io/t/hcalory-ble-control-a-hcalory-diesel-heater-from-ha/799994 ; .../esphome-working-ble-control-for-hcalory-airheater-diesel-heaters/976231 ; .../autotherm-planar-diesel-heater-app/1025196 | forum posts, no code |

Also seen but not new: bderleta/vevor-ble-bridge, zatakon/vevor_heater_control, iotmaestro/vevor-heater-ble (all AirHeaterBLE AA55/AA66 = already supported).

## Summary table

| # | Protocol | App(s) replaced | Transport | Detail level | Confidence |
|---|---|---|---|---|---|
| A | Hcalory MVP1 "0E04" (legacy, FFF0 `00 02 00 01 00 01 00` envelope) | Hcalory app (W1 etc.) | FFF0: write FFF2, notify FFF1 | commands + status offsets, real hex | Medium (EF-ctl code; SP-lib agrees on envelope) |
| B | Hcalory MVP2 / MVP1_x / MVP2_x / MVP3_x ("0A0A" query, PIN 0A0C) | Hcalory app (HBU1S...) | BD39: write BDF7, notify BDF8 (MVP1 variants may use FFF0) | commands + status map, only one real hex vector | Medium-low (SP-lib/SP-HA only, one author; checksum ambiguity) |
| C | ABBA extended "Format B" (`AA 55 0C 01 CMD V1 V2 ...` 16 B) | HeaterCC / AirHeaterCC | FFF0 (same as ABBA) | layout only, no command codes | Low (single source; code never exercised) |
| D | HeatGenie / Boygu (register report) | HeatGenie (Wenzhou Bogu) | service 181A | status map only; no UUIDs/CRC params/commands | Low |
| E | Webasto Cronus / ThermoConnect | ThermoConnect | proprietary UUIDs | UUIDs + opcodes only | Low |
| F | Warm Drive / MUDIRO | Warm Drive app | FFF0 (write FFF1, notify FFF2), name `Air Heater` | extra detail on Neo family | Medium (same family as already-implemented Neo/DZ06) |
| G | Autoterm / Planar (5D UART) | PU-27/PU-28 panel | wired UART only | not BLE | n/a |
| H | Ray Jones "BlueWire" serial (Afterburner/BlueWire) | OEM panel | wired 1200-baud only | not BLE | n/a |

---
## A. Hcalory MVP1 legacy ("0E04" family)

Aliases: Hcalory W1 and similar; SP-lib calls it MVP1, status query default `0E04`.
Source: EF-ctl (LGPL; facts only), SP-lib (MIT). Confidence: medium.

Identification: Hcalory app identifies variants (MVP1, MVP2, MVP1_2, MVP1_3, MVP2_2, MVP2_3, MVP3, MVP3_2, MVP3_3) from MANUFACTURER ADVERTISEMENT data (per SP-HA; exact manufacturer-data layout NOT documented). Service FFF0 alone is NOT enough (collides with ABBA and Neo). Distinguish from ABBA: ABBA notify starts `AB BA`, Hcalory status begins `00 02 ...`. Direction check: FFF2 write / FFF1 notify (same direction as ABBA, opposite to Neo).
The heater does not advertise state and sends nothing on notify until polled; the official app polls about once per second. Keep a persistent connection.

Transport: service `0000FFF0-...`, write `FFF2`, notify `FFF1`.

Framing (command, 22 bytes in EF-ctl's tests):
```
00 02 00 01 00 01 00 | 0E 04 | 00 00 | 09 | P0..P8 | CHK
```
= 7-byte prefix `00 02 00 01 00 01 00`, dpID `0E 04`, `00 00`, length 0x09, 9 payload bytes (8 x `00` then an argument byte), checksum.
Checksum: EMPIRICALLY (EF-ctl vectors) CHK = (0x04 + 0x09 + arg) & 0xFF = arg + 0x0D, i.e. sum from the dpID LOW byte (offset 8) through the end of the payload. SP-lib's code instead says "sum of all bytes from offset 0". The two disagree (see Unresolved). Test vectors below fit only the offset-8 rule.

Commands (all dpID 0E04; argument byte = last payload byte):
| Action | Arg | Full frame (hex) |
|---|---|---|
| status request ("pump_data") | 00 | `000200010001000e04000009000000000000000000000d` is as quoted by the fetch tool but is 23 bytes - likely a typo; build it as 8x`00`+`00` then CHK 0D (22 bytes) |
| stop heat | 01 | `000200010001000e040000090000000000000000010e` |
| start heat | 02 | `000200010001000e040000090000000000000000020f` |
| up (setpoint/gear +1) | 03 | `000200010001000e0400000900000000000000000310` |
| down | 04 | `000200010001000e0400000900000000000000000411` |
| thermostat mode | 06 | `000200010001000e0400000900000000000000000613` |
| gear (level) mode | 07 | `000200010001000e0400000900000000000000000714` |
SP-lib argument names for the same dpID: query 00, on 01/off 02 (note: EF-ctl has 01=stop, 02=start - OPPOSITE; SP-HA HCALORY.md says "01 off, 02 on"; SP-lib const says ON=0x01/OFF=0x02. 2 of 3 sources have 01=OFF per the SP-HA doc and EF-ctl; treat SP-lib const as suspect), auto start/stop 03/04 (SP-lib) vs 05 toggle (SP-HA), 0A = Celsius, 0B = Fahrenheit, 0D = query altitude, 06 temp mode, 07 level mode.
Other dpIDs (SP-lib/SP-HA): set gear `06 07` (payload 1 byte, gear 1-6; HA levels 1-10 map 1-2->1, 3-4->2, 5->3, 6->4, 7-8->5, 9-10->6), set temperature `07 06` (payload `[temp, unit]`, 8-36 C, unit 0 = C), set altitude `09 09` (payload `[sign, hi, lo, unit]`). Absolute setpoint appears possible via `07 06`, although EF-ctl/EF-ha forum say "API does not allow specifying a temperature" (W1 tested only with up/down; stale temperatures were reported).

Status (notification; EF-ctl layout, 0-based byte offsets, expected length 39):
| Off | Field |
|---|---|
| 0-19 | header echo (ignored) |
| 20 | heater_state |
| 21 | heater_mode |
| 22 | heater_setting (temp or gear) |
| 23 | unknown |
| 25 | voltage = raw/10 (single byte; SP-lib instead uses u16 BE at 24-25 /10) |
| 27-28 | body (case) temp, BE, /10 |
| 30-31 | ambient/cabin temp, BE, /10 |
SP-HA/SP-lib status map (MVP2-oriented, probably same frame family; offsets 0-based bytes):
18 altitude mode / device state (SP-HA says byte 18 = altitude mode but SP-lib parse says chars 18-19 = hex chars = byte 9; MIXED char vs byte indexing - see Unresolved), 20 state hi nibble (0 off, 4 turning off, 8 heating, C ventilation, F error) + step lo nibble (0 inactive, 1 fan, 3 igniting, 5 running, 7 standby), 21 mode (0 off, 1 temp, 2 level, 3 vent), 22 setpoint or fault value (when state F), 23 auto start/stop (1 on, 2 off), 24-25 voltage BE /10, 26 case sign, 27-28 case temp BE /10, 29 cabin sign, 30-31 cabin temp BE /10, 37 temp unit (absent in short legacy payload -> Celsius).
Where EF-ctl and SP-HA overlap (20 state, 21 mode, 22 setting, 24-25/25 voltage, 27-28 case, 30-31 cabin) they agree, which raises confidence in this map. Temperature sign byte (26, 29) is an SP-HA-only detail.
Fault codes: not documented (EF-ha reports only "E08"). Do not guess a table.

Safety/unconfirmed: start/stop argument polarity conflicts between sources; test against a real unit in a supervised setting before shipping power commands. "Up/down" are relative; polling and re-checking is required.

## B. Hcalory MVP2 and numbered variants (service BD39)

Source: SP-lib/SP-HA only (MIT). Single author, derived from APK analysis; "95% complete" per their changelog. Confidence: medium-low.

Transport: service `0000BD39-...`, write `0000BDF7-...`, notify `0000BDF8-...`.
Framing: identical envelope to A:
```
00 02 00 01 00 01 00 | CMD_HI CMD_LO | 00 00 | LEN | PAYLOAD | CHK
```
Hmm exact SP-lib layout per its docs: offsets 0-1 `00 02`, 2-3 `00 01`, 4-5 `00 01`, 6 `00`, 7 CMD_HI, 8 CMD_LO, 9 `00`, 10 `00`, 11 LEN, 12.. payload, last = CHK (SP-lib says sum of ALL preceding bytes & FF; HCALORY.md says sum from byte 8; see Unresolved).
Handshake / PIN: dpID `0A 0C`, payload `01 D1 D2 D3 D4` (each PIN digit one byte; default PIN 0000). PIN 1234 frame (SP-lib comment, using all-bytes sum): `00 02 00 01 00 01 00 0A 0C 00 00 05 01 01 02 03 04 2A`. Reply dpID `0B 0C`, checksum-validated.
Status query: dpID `0A 0A`, payload = hour, minute, second, ISO weekday, `00` (BD39) - SP-lib comments say it builds length 5 but writes 6 payload bytes (internal inconsistency). On FFF0 variant the query payload is big-endian epoch seconds plus UTC offset (SP-HA text, no bytes). Legacy MVP1 queries with `0E04`.
Command dpIDs: gear `06 07`, temp `07 06`, power `0E 04` (01 off, 02 on per SP-HA), altitude `09 09`, auto start/stop and temp-unit as in A.
Status map: see A (SP-HA list); min length 38 bytes (SP-HA) / 26 bytes accepted (SP-lib).
Gear: Hcalory has 6 gears (SP-lib MIN 1 MAX 6), not 10.
Faults: state nibble F; byte 22 = fault code; no table published. SP-lib alternatively derives error from state bits. Unmapped - do not guess.
Safety: the `0A0A` query frame in SP-lib has length/payload mismatch, so a literal copy could be rejected by the heater. Needs a real capture.

## C. ABBA "Format B" extended command (HeaterCC family, already partially supported)

Source: MSOFT PROTOCOL.md (MIT). Confidence: low.
Layout (16 bytes): `AA 55 0C 01 CMD V1 V2 00*8 CHK` with CHK = sum(bytes 0-14) & 0xFF. The ESPHome yaml defines the helper but never calls it; no command codes documented. Not usable. Same project also notes: wait >=500 ms between commands, flooding can cause errors; off sequence in app = ventilation(A4), heating(A1), ventilation(A4) with 500 ms gaps (matches our ABBA notes). Status poll every 2 s.
Extra ABBA facts to cross-check against our implementation (all consistent with our notes): status `byte4` 0/1/2/4; `byte5==FF` = error; `byte6` gear or error; ambient = byte11 - (byte10==0 ? 30 : 22); exchanger u16 BE at 12-13; power-on `baab04bba10000c5` and vent/off `baab04bba40000c8` (computed with the sum rule, not quoted). Gear up `baab04bba20000c6`, gear down `baab04bba30000c7`, poll `baab04cc00000035` (verbatim from MSOFT yaml; usable as test vectors, MIT).

## D. HeatGenie / Boygu

App publisher: Wenzhou Bogu Intelligent Technology ("Boygu"). Source: SP-HA HEATGENIE.md (MIT), derived from APK `app-service.js` of HeatGenie 1.1.1 (uni-app). Confidence: low (no wire capture, no hex).
Service `0000181A-...` (Environmental Sensing, so the UUID alone means nothing); write/notify characteristic UUIDs NOT published; need one notify/indicate + one write char.
Frame: starts `AA`, status type byte at offset 7 = `F2`, then 40 register bytes from offset 8, valid CRC16 (parameters NOT published; try CRC16/MODBUS). Commands also `AA` envelope + CRC16; byte layouts not published.
Registers (40-byte block, frame offset = 8 + reg): 0 state/step (7 = priming, 8 = ventilation), 1 flags (fuel pump bit0/1, fan bit2, glow bit3, °F bit4, mode bits 5-6), 2-3 voltage LE /10, 4-5 altitude u16 LE, 6-7 cabin temp i16 LE /10, 8-9 case temp i16 LE /10, 12-13 priming seconds remaining u16 LE, 16-17 intake temp, 18-19 outlet temp (0x7FF8 = probe absent), 20-21 error bitmask LE (lowest set bit = fault; bit0 -> E01 ... bit15 -> E16; E08 = flame-out), 32 set level, 33 set temp. Measured temps always C x10.
Confirmed on hardware (2026-12-04) with nibble-wise CRC16-CCITT (poly `0x1021`, init `0x0000`): `0x61` buttons (`1` on, `2` off, `8` °C, `10` °F, `11` pump on, `12` pump off), `0x62` manual pump (`20` s setup), `0x65` poll (`02 14 1e`), `0x66` short params (`0` mode, `1` temp, `2` gear, `3` clock). Replies: 8-byte `0x41` / `0x46` ACKs and 50/52-byte `0xF2` status.

## E. Webasto Cronus / ThermoConnect

Source: SP-HA CRONUS.md (MIT). Confidence: low. Notify `4229d528-33d0-4aa7-9af1-00b03fc128f9`, write `2ed964d9-1371-45ee-a84b-1d134d5ce7b7`, Cronus advertised name. Record protocol: opcodes `55` read records, `56` receive records, `51` fragmented write, `57` fragmented response. Modes Heating/Ventilation/Boost/Eco, air level, setpoints; air pressure; water vs air controllers. No frame layout, checksum, or hex published. Not implementable. (Likely the real Webasto BLE controller; no public full spec found.)

## F. Warm Drive / MUDIRO M-5S (extra detail for the existing Neo/DZ06 family)

Source: SP-HA WARM_DRIVE.md (MIT). Confidence: medium (same wire format as our Neo/DZ06).
Name exactly `Air Heater`, write FFF1, notify FFF2, `29 0D` envelope + CRC16/MODBUS, default controller code 100000000 = `05 F5 E1 00` (BE). Manufacturer record (16 B) byte 4: 1 = air controller, else water controller. Exchanges: `5C 16` (24 B config; reply to `5C` request), `29 0D FF` -> `A5` run settings, `5D` board info, `5A 25` 39-byte status, `A5 09 01 51` set manual level, `26 12` config write.
New facts beyond our notes:
- Level ladder via `A5 09 01 51`: level 1..10 -> target C 8, 11, 14, 17, 20, 23, 26, 29, 32, 35.
- Config bytes (`5C 16`, written back via `26 12`): b13 work mode 1 normal / 2 Max Heat; b14 auto start/stop 0/1 (only editable in temperature mode); b15 tank (5, 7, 9, 10, 15, 20 L); b16 pump flow (16/22/28/32 ml). Preserve all other bytes unchanged on write (read-modify-write).
- Status state values: 0 shutdown, 1 self-check, 2-5 running, 6-8 cooldown, 160 standby, 170 cleaning, 171 ventilation (existing notes had 7,8 shutting down; 170 is new).
- Extra telemetry (offsets unpublished): motor speed, fire temperature; water controllers: hot water temp, water temp.
- Water-controller variants exist; byte 4 of manufacturer data selects.
Safety: config write `26 12` (fuel/pump/fan/glow bytes) can damage hardware if mangled; only write the four documented bytes.

## G/H. Wired-only protocols (not BLE)

- Autoterm/Planar 5D: UART bus between heater and control panel; repo SINISE (no licence), Raspberry Pi inline. Planar/Autoterm "PU-28" BLE does not appear in any public source found; HA forum thread says no BLE details. Not implementable from public data.
- Ray Jones "BlueWire"/"Afterburner" OEM serial (GPLv3 docs "Hacking the Chinese Diesel Heater Communications Protocol", 1200 baud, 24-byte frames, CRC16/MODBUS). It is a wired protocol; relevant only if a BLE module is a transparent UART bridge (HM-10 style FFE0/FFE1). No public evidence that such a BLE bridge heater is sold with an app. Not used.

## Not found
No public protocol work located for: Lanmuu, Maxpeedingrods, Eberspacher/Webasto Thermo BLE gateways (beyond Cronus above), "Heater-Controller"/"Air Heater Remote" apps (appear to be AirHeaterBLE or ABBA/Neo), Vevor variants beyond AA55/AA66 (HA forum says several controller types exist, the AA55/AA66 families do not cover all).

## Identification quick reference
| Evidence | Likely protocol |
|---|---|
| Service BD39, chars BDF7/BDF8 | Hcalory MVP2 (B) |
| FFF0, write FFF2, notify FFF1, status header `AB BA` | ABBA (existing) |
| FFF0, write FFF2, notify FFF1, status starts `00 02 00 01 00 01 00` | Hcalory MVP1 (A) |
| FFF0, write FFF1, notify FFF2, `5A 25` status | Neo / Warm Drive (existing, F) |
| service 181A + `AA ... F2` | HeatGenie (D) |
| UUIDs 4229d528 / 2ed964d9 | Cronus (E) |

## Unresolved contradictions (must be settled by captures)
1. Hcalory checksum: EF-ctl test vectors fit sum(bytes 8..end of payload); SP-lib/SP-HA say sum of all bytes (SP-lib's PIN example `2A`), SP-HA doc text says "from byte 8". Verify on a real device before sending anything.
2. Hcalory power polarity: 01=stop, 02=start (EF-ctl, SP-HA doc) vs ON=01 (SP-lib const).
3. SP-lib parse offsets are hex-character positions; SP-HA's table is byte positions and the two do not obviously reconcile for early fields (18, 20-23).
4. SP-lib `0A0A` query: length byte 5 vs 6 payload bytes written.

## Ranked recommendation
Implementable now (real hex vectors exist):
1. Hcalory MVP1 legacy (A): full command hex (start/stop/up/down/mode/status) from EF-ctl plus status offsets confirmed by two sources. Implement status polling + read-only first; add start/stop only after confirming polarity on hardware. Use vectors: stop `...0e04000009 0000000000000000 01 0e`, start `... 02 0f`, up `... 03 10`, down `... 04 11`.
2. ABBA vector additions (C): MIT yaml gives gear up/down checksums `c6`/`c7` and poll `35` as extra test vectors. No new protocol.
3. Neo/Warm Drive deltas (F): add level ladder, config bytes, status value 170 to existing Neo implementation (low risk, read-only parts first).

Partial (needs a capture before shipping):
4. Hcalory MVP2/BD39 (B): UUIDs, PIN handshake and status map known; query frame and checksum rule unresolved.
5. HeatGenie (D): status map only; need characteristic UUIDs, CRC params, command frames.
6. Cronus (E): UUIDs/opcodes only.

Not feasible: Autoterm/Planar BLE, BlueWire BLE, Lanmuu, Maxpeedingrods, Eberspacher (no public protocol).
