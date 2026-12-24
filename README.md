<p align="center"><img src="branding/icon-512.png" alt="Bluetooth Diesel Heater Control" width="96"></p>

# Bluetooth Diesel Heater Control for Android

<p align="center">
<a href="https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/latest"><img src="https://img.shields.io/github/v/release/3nz0fred/Bluetooth-Diesel-Heater-Control?label=Download%20APK&color=38bdf8" alt="Latest Release"></a>
<img src="https://img.shields.io/badge/Platform-Android%2012%2B-3DDC84" alt="Android 12+">
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green.svg" alt="MIT License"></a>
<a href="https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows"><img src="https://img.shields.io/badge/Windows-Companion%20App-0078D6" alt="Windows Companion App"></a>
</p>

> **Independent, unofficial app. Not affiliated with, endorsed by or connected to Sunster or any heater manufacturer. Brand names are used only to describe compatibility.**

An open-source **Android Bluetooth Low Energy (BLE) controller** for **2 kW, 5 kW, and 8 kW Chinese diesel parking heaters** — built for campervans, vanlife, RVs, overland rigs, and workshops. Auto-detects and replaces official phone apps for **Vevor, Sunster, AirHeaterBLE, Hcalory, HeatGenie, Boygu, Mudiro, and HeaterCC / AirHeaterCC**. Requires Android 12 or newer.

- **Looking for Windows?** See the companion [Bluetooth Diesel Heater Control for Windows](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows).

<p align="center">
<img src="docs/screenshots/v30-heater.png" alt="Version 3.1.0 Heater tab: a live cutaway of the heater burning, with readings and controls on glass panels" width="32%">
<img src="docs/screenshots/v30-fuel.png" alt="Fuel section: the glass tank" width="32%">
<img src="docs/screenshots/v30-soot.png" alt="Soot section: inside the burner" width="32%">
</p>

<p align="center">
<img src="docs/screenshots/v30-light.png" alt="Light Ocean look" width="24%">
<img src="docs/screenshots/v30-black.png" alt="Black Ember look with flat panels" width="24%">
<img src="docs/screenshots/v30-calm.png" alt="Calm mode: the classic dial with a still drawing of the heater" width="24%">
<img src="docs/screenshots/v30-settings.png" alt="Look picker in Settings" width="24%">
</p>

<p align="center">
<img src="docs/screenshots/v30-fold.png" alt="Two-pane layout on a foldable" width="60%">
</p>

## Installing
1. Download the latest APK from the [Releases page](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases) on your phone.
2. Open the file on the phone. When Android asks, allow **Install unknown apps** for the app you opened it from (for example, your browser or file manager).
3. Updates install over the top only if they are signed with the same key. See [Back up your signing key](#back-up-your-signing-key).

### Updates
The **Info** tab checks this repository's public releases for a newer version, shows its notes, downloads the APK and hands it to Android's installer. You confirm the install. The first time, Android asks you to allow **Install unknown apps** for Bluetooth Diesel Heater Control. The updater never runs while a programme or emergency stop is running. Settings has an optional daily automatic check (off by default).

## First run
1. Close the heater maker's phone app and the Windows app. The heater accepts only one Bluetooth connection at a time.
2. Open Bluetooth Diesel Heater Control and grant **Nearby devices** (Bluetooth) and **Notifications** when asked. Notifications carry fault alerts, programme results and emergency-stop confirmations, so say yes.
3. Pick your heater from the list, or tap **Try the demo heater** (see below).
4. When the battery prompt appears, accept it. It matters for pocket use; see the next section.

### Stay connected in your pocket
When a heater first connects, the app asks Android to exempt it from battery optimisation.
Without this, Android can pause the app with the screen off, and a turbo or burn-off may
never finish. Settings shows the exemption state and a link to fix it, along with steps for
your phone's maker:

- **OPPO / OnePlus / realme (ColorOS):** Settings > Apps > App management > Bluetooth Diesel Heater Control > Battery usage, and turn on "Allow background activity". Turn on "Allow auto-launch" (Settings > Apps > Auto-launch). In Recents, tap the menu on the app's card and choose Lock.
- **Samsung (One UI):** Settings > Battery > Background usage limits. Turn off "Put unused apps to sleep", or make sure the app isn't in the sleeping lists. Add the app under "Never auto sleeping apps".
- **vivo (Funtouch / OriginOS):** Settings > Battery > Background power consumption management. Choose "Allow high background power use" for the app.
- **Xiaomi / Redmi / POCO (HyperOS / MIUI):** Settings > Apps > Manage apps > Bluetooth Diesel Heater Control > Battery saver, and choose "No restrictions". Turn on Autostart (Settings > Apps > Permissions > Autostart).
- **Honor / Huawei (MagicOS / EMUI):** Settings > Battery > App launch. Turn off automatic management for the app, then switch on Auto-launch, Secondary launch and Run in background manually.
- **Pixel and others:** the battery exemption is all you need.

## Trying it safely
- Start with **Try the demo heater**. It runs a simulated heater through the same code, so you can try every screen and programme without touching a real heater.
- On the real heater, connecting sends only identification and status requests. For Sunster V2.1 and Neo heaters, it also sends the PIN/password handshake those heaters require before they answer. It sends no control commands (start, stop, mode, level, temperature or any other change) until you press something.
- The first real Start or Stop is your call. Check the readings and the Log first.

## Using it
1. **Hold Start** for about half a second. A quick tap does nothing, so an accidental pocket touch can't start the heater.
2. Set the target with − and + (Thermostat mode; in Calm mode you can also drag the notch on the dial), or pick a level (Fixed level mode).
3. **Tap Stop** to shut down. The heater runs its burn-off (if enabled), cuts fuel, cools the fan, then goes to standby. Tap Stop again during the burn-off to stop now.
4. If anything looks wrong, press **Emergency stop**. It is always on the Heater screen and in the notification.

| Area | What you get |
|---|---|
| Heater | A live cutaway of the heater driven by its own readings, room temperature, hold-to-start, Stop, Thermostat / Fixed level mode, run phase (standby → self-test → ignition → heating → cool-down), heat exchanger temperature, supply voltage, fuel estimate, fault banner with plain-language fault text, pending and out-of-range states. Swipe up for the **fuel tank**, the **soot** in the burner, and CO, altitude, run time left, heater clock and run-time totals. Drag sideways to turn the heater |
| History | Room and target, heat exchanger and supply voltage over 5, 15 or 60 minutes |
| Settings | Every setting the heater reports (units, language, pump type, sensor offset, auto start/stop, backlight, timers, clock sync), programmes, unified **Tank size** (presets `5 L`–`50 L` + custom `0.5–200 L`, synced with the heater when supported), 5 fuel types & soot reset, looks, Calm mode, fuel and soot tracking, PIN, Sunster Neo password, refresh rate, reconnect on launch, an address override under Advanced, and the **Keep a diagnostics log** switch |
| Log | Collapsible **Diagnostics facts** summary plus live log of every Bluetooth frame sent and received, with decoded notes. Export as a text file or share it, and clear it. With **Keep a diagnostics log** off, no frames are recorded |
| Info | App version and build, the connected heater and its protocol, the MIT licence, third-party notices, links, and the updater (see [Updates](#updates)) |

Changes you make show as *pending* until the heater confirms them. The app never shows a
value the heater hasn't reported.

The layout keeps clear of rounded screen corners and camera cut-outs on every device, automatically.

### Looks
**Settings → Appearance** picks **System**, **Light**, **Dark** or **Black**, then a colour theme on top: Ember, Amber, Sunset, Forest, Ocean, Colourful, Slate, Graphite, High contrast, or your own colour. Panels are **Glass** or **Flat**. The picker shows the text contrast of the look you chose. New installs start with System, Slate and Glass, in Calm mode.

**Calm mode** swaps the live heater for the classic dial and a still drawing: nothing moves, and it uses the least power. It also comes on when Android's "Remove animations" setting is on, or when the phone can't draw the live picture.

**Track fuel and soot** (Settings → Fuel and run time) can be turned off. The tank then stays full and the burner clean, and nothing is estimated.

### Programmes and safety
| Control | What it does |
|---|---|
| **Emergency stop** (red, always on the Heater screen and in the notification) | Cuts the fuel at once: cancels every programme and queued command, and keeps sending stop until the heater confirms. The fan keeps running to cool it down. No heater offers a hard stop over Bluetooth, and cutting power while hot risks overheating. One tap, no confirmation. |
| **Turbo** | Full power (level 10) for 15, 30, 60 min, a custom duration (1–240 min), or until you change the setting, then back to your previous setting. Hold to start if the heater is off. |
| **Burn off soot** | Full power for 1 to 60 minutes (default 10) to clear carbon. Can also run automatically after each start and/or before each stop (Settings). Hold to start if the heater is off. |
| **Stop / shutdown sequence** | Burn-off (if enabled), fuel off, fan cool-down with approximate progress, then standby. Your previous level or target is put back so the next start isn't at full power. |
| **Fan only** | Supported on `ABBA` and on the `AA` and `CBFF` boards known to have it; experimental opt-in in Settings ("Try fan-only on this heater") for other `AA` and `CBFF` boards. Not exposed over Bluetooth on HeatGenie / Boygu, Sunster Neo, Hcalory, or FDIK. |
| **Fuel pump priming** | Supported on HeatGenie / Boygu via a confirmed two-stage handshake (standby-only, fault-free safety gate with live countdown and Stop priming). |
| **Heating time, fuel left, weight, soot & time left** | Estimates from heat output while connected (0.16 to 0.52 L/h by level, adjustable), with 5 fuel types (Diesel, Red Diesel, Winter Diesel, Kerosene, HVO), live fuel weight (`kg`), custom tank size (`0.5–200 L`), and estimated soot buildup (`0–100 %`). Tap **Refilled** (optionally with litres added) to reset and self-calibrate. Low-fuel warning at 15 % by default. |

On heaters without a Bluetooth priming command, use the heater's own panel.

## In your pocket
While connected, a silent, ongoing notification shows the phase, room temperature against
target, whether the heater is in range, and any programme countdown. It has **Stop** and
**Emergency stop** buttons. It never has a Start button.

- **Stay connected in the background** (Settings, on by default): turn it off to disconnect from the heater and drop the notification when you leave the app (locking the phone counts as leaving). Coming back reconnects. With it off, choose what happens to a running turbo, burn-off or shutdown: **Finish it first** (the app ends a shutdown or an open-ended turbo, then disconnects; a timed turbo or burn-off is left running, so the heater stays at full power until you open the app again) or **Disconnect at once** (the heater keeps its level until you open the app, then the app finishes the programme). An emergency stop always finishes first.
- **Quiet reconnect:** if the heater goes out of range, the app reconnects by itself as soon as it is seen again.
- **Endings out of range:** if a turbo or burn-off ends while the heater is out of range, the ending is sent the moment the link is back. The phone vibrates once when the link drops during a programme, so you know the heater is still at its programme level.
- **Alerts (vibrate):** a fault code appears, fuel is low, supply voltage is low, CO is high, a programme finishes or fails, or an emergency stop is confirmed or fails. Each one alerts once per occurrence.
- **Notifications** (Settings): one switch for all alerts, or a switch each for connection, faults and low voltage, fuel, and programme results. Carbon monoxide and emergency-stop results are always shown. The ongoing status notification can be made minimal, and a button opens Android's own notification settings.
- **"Why did my turbo end?"** If a turbo or burn-off was cut short (the link dropped, or you left the app with the background connection off), the app puts your previous setting back when it can and explains why in a pop-up with **OK**, **Don't show this again** and **Open settings**. Settings > **Reset hints** brings it back.
- **Swiping the app away** from Recents: a timed **Turbo** or **Burn-off** stays persisted on wall-clock time without throttling the heater down, so reconnecting later computes the exact remaining delta (or restores immediately if elapsed). Untimed programmes, shutdowns, and emergency stops still finish safely as before.
- **Android stopping the app:** if the phone kills the app, the saved programme resumes when it restarts, with a notice such as "The phone stopped the app — resumed turbo". Saved programmes older than 12 hours are discarded.

## Supported heater protocols
Diesel heaters sold under many brands (including Sunster) use different Bluetooth protocols depending on their controller board.
The app supports and auto-detects all of them:

| Protocol | Phone app it replaces | Coverage |
|---|---|---|
| AirHeaterBLE AA55 / AA66 (plain + encrypted) | AirHeaterBLE | Full |
| Sunster V2.1 "CBFF" (MAC-keyed encryption) | Sunster | Full |
| Sunster Neo / DZ06 (HTB1, TB10 Pink) | Sunster Neo | Power, mode, target/level, room temp, voltage, altitude, cleaning phase, tank/pump/work-mode settings (shown, not changed). Other readings aren't publicly documented yet; use Settings > Advanced > Export log to capture them |
| HeaterCC "ABBA" | AirHeaterCC | Full |
| Hcalory MVP1 / W1 ("0E04", service FFF0) | Hcalory | Full (readings, power, mode, level, target, auto start/stop, °C/°F unit) |
| Hcalory MVP2 (service BD39) | Hcalory | Full, as MVP1 plus PIN and clock. Built from public captures, not yet tried on a real heater |
| FDIK A5.0 | Parking Heater | Readings, faults, power, mode, level, target. Built from public captures, not yet tried on a real heater |
| HeatGenie / Boygu ("AA F2", service 181A) | HeatGenie | Full (50/52-byte `F2` status, E01–E16 faults, power, mode, level, target, °C/°F unit, clock sync, and fuel pump priming) |
| Webasto Cronus | ThermoConnect | **Recognised only:** the app says so and sends nothing. Send a diagnostics log so support can be added |

Protocol details and sources: [protocol-research.md](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows/blob/main/docs/protocol-research.md) and [docs/research/more-heater-protocols.md](docs/research/more-heater-protocols.md).
Settings marked **Experimental** are documented by the community but not confirmed on every model.

## Troubleshooting
- **Can't reach the heater:** the app says "Can't reach the heater" after three failed attempts. Either it is out of range, or another app is connected to it. Close the Sunster phone app and the Windows app, check that the heater has power, and move the phone closer.
- **Bluetooth is off:** turn it on. The app waits and reconnects once it is back.
- **Disconnects when the screen is off, or the app stops in the background:** work through the battery steps above, and on ColorOS make sure the app is locked in Recents. If the link keeps dropping, send a diagnostics log: 2.0.0 records the reason for each disconnect.
- **"Heater not recognised":** check the PIN under Settings > Advanced (factory 1234), then export the log.
- **Sunster V2.1 heaters** encrypt with their Bluetooth address. If the app shows a different address, enter the real one under Settings > Advanced.

## Building from source
Run these from the `android\` folder. The JDK and Android SDK must already be set up by
`env.ps1`. `build.ps1` installs nothing.

```powershell
.\build.ps1        # runs the tests, then builds and signs dist\BluetoothDieselHeaterControl-<version>.apk
```

The build fails if the APK is larger than 10 MB.

Development:
```powershell
.\gradlew.bat :core:test                        # protocol, engine and vector tests (JVM)
.\gradlew.bat :app:testDebugUnitTest            # app unit tests (JVM)
.\gradlew.bat :app:connectedDebugAndroidTest    # end-to-end test (needs a running emulator)
```

Design notes are in [docs/2026-11-19-android-app-design.md](docs/2026-11-19-android-app-design.md);
what changed in each version is in [CHANGELOG.md](CHANGELOG.md), and how the app was built is in
[WORKLOG.md](WORKLOG.md).

The protocol tests compare the Kotlin code with reference results recorded from the Windows app
(`core/src/test/resources/vectors/`, checked in). To regenerate them, check this repository out as
an `android` folder inside the Windows app's repository (Bluetooth-Diesel-Heater-Control-Windows) and run
`..\.venv\Scripts\python.exe tools\gen_vectors.py` from it.

## Back up your signing key
> **Back up your signing key.** Since 2.1.0 the release key is
> `%USERPROFILE%\.android-keys\bluetooth-diesel-heater-control.jks`. Keep the older key
> (`sunster-heater.jks`) and `bluetooth-diesel-heater-control.lineage` in the same folder, because
> the build signs with both so that older installs accept the update. The passwords are in
> `android\keystore.properties`. None of these files are in the repository.
> Copy them all somewhere safe, such as an encrypted drive or a password manager.
>
> Without them, a future update can't install over this app. You would have to uninstall it,
> which deletes its settings and fuel history.

## Licence
Copyright (c) 2026 3nz0fred.

This app is released under the MIT Licence; see [LICENSE](LICENSE).

- The bundled font (Inter) is licensed under the SIL Open Font License 1.1.
  Their licence texts are in `app/src/main/assets/licenses/`.
- Third-party libraries and their licences are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
