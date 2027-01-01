# Roadmap

## 3.4 compatibility

Published [Windows beta.11](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows/releases/tag/v3.4.0-beta.11) (22b6ae7) and [Android beta.11](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/tag/v3.4.0-beta.11) (367864e, build 36). It corrects the emergency stop wording, sends only Stop to heaters that can only be stopped, and keeps Emergency stop in reach and words whole in small windows, on small screens and with large text. Beta.10 added the picture of a real burner and heating time that carries on across reconnects.

**P03 is done in simulations, after beta.11.** Questions on Windows take the keyboard, Android's hold buttons work from one, and Stop stays in reach while a restore is pending. What is left before a stable release is R01 and R03, which need physical controllers. See the [shared handover](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows/blob/feature/beta/docs/compatibility-handoff.md).

## Next version

### Connection drops every few minutes
A real-heater log (v1.0.3, 2026-11-29, AA66 encrypted) shows the link dropping
and reconnecting about 20 times in two hours. The poll write fails with "Characteristic write could
not be started", "Characteristic write failed (status 133)", "Characteristic write timed out" or
"Not connected"; a few reconnects also hit "Service discovery timed out". Each drop recovers within
a few seconds. 2.0.0 logs Android's reason for each disconnect and retries a write the phone refuses
to start; a real-phone log with those reasons is needed to find the root cause. To investigate:
- whether the app ever starts a GATT write while another GATT operation is still in flight
  (Android refuses with "could not be started");
- the write type used for FFE1 (with or without response) and whether the heater acknowledges it;
- status 133 handling and retry/back-off around writes;
- signal strength at the time of each drop (phone near the edge of range).

2.6.5 fixes one confirmed cause: after a write that Android never finished, every later one failed on the
same dead link. A log from a real phone on 2.6.5 will show whether drops remain.

### Known gaps against the makers' apps
From the check on 2026-12-24 (`docs/2026-12-24-public-data-check.md` in the Windows repository):
- Webasto Cronus and Belief/JP: no message from a real heater is public. MaXpeedingRods: needs keys from the owner's cloud account.
- Hcalory models numbered after MVP2 that use service FFF0.
- Verify Turbo and burn-off step confirmations on physical HeaterCC, Hcalory MVP1 and FDIK devices, including delayed status updates and interrupted restores.

### Needs a capture from a real heater
Found while reading the protocol code, but not changed because a wrong guess could be worse:
- HeaterCC, Hcalory (MVP1) and FDIK: that levels changed one confirmed step at a time work.
- Hcalory MVP2 and FDIK A5.0: everything (built from public captures only).
- Max Heat, Boost, the 4 and 5 level limits, and Sunster V2.1 fan-only by board.
- Sunster Neo: that the new level and fault readings are right (they follow the maker's app).
- Sunster V2.1: that the new clock and settings messages work (they follow the maker's app).
- HeatGenie: that the weekday sent with the clock is right (Monday is 0, as in the maker's app).
- AA66: whether the heater wants acknowledged writes.

### Zero voltage and heat-exchanger readings
Reported on a real heater: the voltage and exchanger tiles read 0 and a low-voltage alert fires.
2.0.0 ignores an implausible 0 V reading (it shows "--") so it no longer sets off the alert. The root
cause is still unconfirmed: both logs received so far (2026-11-28 and 2026-11-29) decode cleanly, every
heater message giving real values (13.1 V, 165–173°). Waiting for where and when the zeros appear
(screen, notification or alert; a screenshot and time), which may tie in with the connection drops.
A later HeatGenie log (237 messages) has no zeros either. After beta.11 the exchanger tile shows "--" too,
and a reading that drops out no longer repeats an alert.
Once found: fix the cause test-first.

### Gemini code review
Run a Google Gemini code review of the whole Android codebase and triage its findings. It needs the
Gemini command-line tool signed in with the user's own account, and sends the private source to Google.
Blocked for now: the free-tier quota is used up (gemini-3.x-pro has no free quota; 3.8-flash allows
20 a day). Retry once the quota resets.

## Smart home plan (Google Home and the Tapo plug)
Details in `docs/research/home-automation.md`. The one fixed rule: power is never cut while the heater
is cooling down, because that can damage it.
1. **Safe plug-off:** when you stop the heater, the app waits for the cool-down to finish, then turns
   the Tapo plug off (and can turn it on before a start).
2. **Plug control through Google Home:** use Google's Home APIs for Android so the app can see and
   switch the Tapo Matter plug you already have in Google Home, including its power readings. Likely
   needs a Google hub; local control of the plug is the fallback.
3. **Voice and routines:** "Hey Google, warm the extension" needs a small always-on bridge (an ESP32
   or Home Assistant) next to the heater, because a phone in your pocket cannot be reached by Google
   Home and the heater takes only one Bluetooth connection.

## Future ideas (proposals, not yet planned)

Ideas for where the app could go next, roughly from quick wins to big projects. None of these are
scheduled; pick the ones that are worth it.

### Everyday use
- **Home-screen widget and quick-settings tile:** room temperature, phase and a Stop button on the
  home screen; a tile in the pull-down shade. (No Start from a widget, same pocket-safety rule.)
- **Schedules on the phone:** "warm the extension to 18° at 7:00 on weekdays", run by the app,
  with the heater's own timer left alone. Includes a safe "stop by" time.
- **Geofence warm-up:** start heating when you're heading home (with a confirm notification), stop
  when you leave. Needs the background connection on.
- **Comfort mode:** hold a target temperature using level steps when the heater's own thermostat
  is too coarse, with limits.
- **Wear OS companion:** see the temperature and press Stop / Emergency stop from a watch.

### Safety and care
- **Maintenance reminders:** run-hour based reminders for burn-off, glow-plug check and fuel-filter
  change; a "carbon build-up" hint after many short low-level runs.
- **CO and fault history:** a timeline of faults and CO readings with plain-English causes and
  what to check.
- **Fuel log:** refills with litres and price; cost per hour and per month; low-fuel prediction
  ("about 9 hours left at level 3").
- **Altitude and voltage advice:** spot sagging battery voltage during ignition and warn before it
  causes a failed start.

### Smart home and power
- **Google Home / Matter:** see the home-automation write-up — a small always-on bridge (ESP32)
  is the reliable route; voice "Hey Google, warm the extension".
- **Smart-plug coordination:** the app (or bridge) switches the Tapo plug on before a start and
  off only after the heater has finished cooling down — never cutting power mid-cool-down.
- **Energy view:** combine the plug's power readings with the heater's state for a real
  electricity + diesel running cost.

### Data and sharing
- **Export and backup:** settings, fuel log and history to a file; restore on a new phone.
- **Longer history:** keep days or weeks of temperature history (on the phone, opt-in) with
  daily summaries.
- **Shared access:** let a second phone see status (read-only) through the bridge, since the
  heater takes only one Bluetooth connection.

### Platform
- **More heater families:** keep adding protocols as the community documents them; an in-app
  "capture unknown heater" mode that records frames to help add support.
- **Translations:** start with the languages the heaters' own panels offer.
- **Accessibility pass:** TalkBack labels for every control, large-text layouts.
- **Desktop parity:** *(Shipped in v2.5.0)* The Windows app now matches Android's 9 themes (including Glass Dark/Light), animations, programmes, diagnostics facts, and integrated GitHub Releases updater. Moving both apps to a shared Kotlin core (Compose for Desktop) remains an optional long-term idea.

## Done in 3.0.1
- Live glass heater, theme engine (four modes, ten colours, glass or flat), Calm mode with a still drawing, and a switch for fuel and soot tracking, the same on Windows and Android. Both apps run the same shaders: edit `heater_app/web/scene.js` or `looks.js` in the Windows repository, then run `node tools/gen_looks.js` here.

## Done in 2.1.0 – 2.5.0
- Native support for **Hcalory MVP1 / W1** (`0E04`) and **HeatGenie / Boygu** (`AA F2`, including `0x62` fuel pump priming and E01–E16 fault bitmask).
- BLE scan hints ("likely a heater") for all supported and recognised-only heater families.
- **9 Dark & Light themes** (`System`, `Dark`, `Colourful`, `Neon`, `Glass Dark`, `Light`, `Colourful Light`, `Neon Light`, `Glass Light`), 5 Neon presets + custom colour pickers, and `Calm visuals` — WCAG AA `4.5:1` contrast verified across all themes.
- Full feature & visual parity between Android and Windows v2.5.0, including Windows integrated GitHub Releases updater, tank volume / fuel sync, and collapsible **More readings** + **Diagnostics facts** panels.

## Done in 2.0.0
- New flame app icon and logo (`branding/`).
- Info tab with version, connected heater, licence, third-party notices and links.
- Built-in updater: public GitHub releases, release notes, 50 MB HTTPS-only download, signature check, Android installer; never during a programme or emergency stop; optional daily check.
- Diagnostics log switch in Settings.
- Content clear of rounded screen corners and camera cut-outs on every device.
- Connection log records Android's reason for each disconnect; a refused Bluetooth write start is retried.
- Implausible 0 V readings ignored and shown as "--".
- Licence changed from AGPL-3.0 to MIT; `THIRD_PARTY_NOTICES.md` added.
- Independent Codex code review: updater download cap and first-connect wording.
- README refreshed for the Info tab, updater, logging switch, background switch and MIT licence.
- Public repository and public releases for the updater.
