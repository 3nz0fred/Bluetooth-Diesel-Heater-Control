<p align="center"><img src="branding/icon-512.png" alt="Bluetooth Diesel Heater Control" width="96"></p>

# Bluetooth Diesel Heater Control for Android

<p align="center">
<a href="https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/latest"><img src="https://img.shields.io/github/v/release/3nz0fred/Bluetooth-Diesel-Heater-Control?label=Download%20APK&color=38bdf8" alt="Latest Release"></a>
<img src="https://img.shields.io/badge/Platform-Android%2012%2B-3DDC84" alt="Android 12+">
<a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-green.svg" alt="MIT License"></a>
<a href="https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows"><img src="https://img.shields.io/badge/Windows-Companion%20App-0078D6" alt="Windows Companion App"></a>
</p>

A free, open-source **Android app that controls Chinese diesel heaters over Bluetooth**. It works with 2 kW, 5 kW and 8 kW parking heaters that use the **Vevor, Sunster, AirHeaterBLE, Hcalory, HeatGenie, Boygu, Mudiro, HeaterCC / AirHeaterCC or FDIK** boards and apps, and takes the place of the maker's phone app. Made for campervans, motorhomes, boats, garages and workshops. Needs Android 12 or newer.

**[Download the APK](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/latest)** · [Supported heaters](#supported-heaters) · [What's new](CHANGELOG.md) · [Windows app](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows)

## Screenshots
The pictures show the built-in demo heater, which has the features of every supported make. Your own heater may show fewer.

**Calm mode** (left) is the look a new install starts with: the classic dial and a still drawing, using the least power.
**Standard mode** (middle) shows a live 3D cutaway of the heater, driven by its own readings. Swipe up for the **fuel tank** (right).

<p align="center">
<img src="docs/screenshots/android-calm-mode.webp" alt="Calm mode in the Android diesel heater app: temperature dial, level 5 and a still drawing of the heater" width="32%">
<img src="docs/screenshots/android-standard-mode.webp" alt="Standard mode: live 3D cutaway of a diesel heater burning at level 5, with readings and controls" width="32%">
<img src="docs/screenshots/android-fuel-tank.webp" alt="Fuel tank view: litres left, time left and fuel used per hour" width="32%">
</p>

**Themes:** pick light, dark or black, a colour, and glass or flat panels.

<p align="center">
<img src="docs/screenshots/android-theme-picker.webp" alt="Theme picker in Settings with nine colour themes, custom colour, glass or flat panels and the Calm mode switch" width="24%">
<img src="docs/screenshots/android-theme-light-ocean.webp" alt="Ocean theme in light mode" width="24%">
<img src="docs/screenshots/android-theme-black-forest.webp" alt="Forest theme in black mode" width="24%">
<img src="docs/screenshots/android-theme-colourful.webp" alt="Colourful theme in dark mode" width="24%">
</p>

**Heater timers** (left) are stored in the heater itself and run with the app closed. **Tablets and foldables** (right) get a two-pane layout.

<p align="center">
<img src="docs/screenshots/android-timers.webp" alt="Heater timers in Settings: start and stop times, thermostat or fixed level, and the days of the week" width="27%">
<img src="docs/screenshots/android-foldable.webp" alt="Two-pane layout on an unfolded foldable phone: heater cutaway on the left, controls on the right" width="60%">
</p>

## Features
- **Start, stop, thermostat or fixed level**, with the run phase shown from self-test to cool-down
- **Every reading your heater sends, on the main screen:** room and exchanger temperature, voltage, altitude, CO, fan speed, fuel pump and more, with history graphs
- **Fault codes in plain language**, matched to your heater's own list
- **Emergency stop**, **Turbo** and **Burn off soot**, with timers and an automatic return to your previous setting
- **Fuel left, time left and soot** estimates for five fuel types
- **Heater timers:** set the start times stored in the heater itself, so it warms up with the app closed
- **Clock sync:** the heater's clock is set when you connect and every hour (you can turn this off)
- **Units and clock:** metric, imperial or US, and 12-hour or 24-hour times, for everything the app shows
- **Heater settings:** units, language, pump type, sensor offset and more, where the heater supports them
- **Nine colour themes** plus your own colour, in light, dark or black, with a power-saving **Calm mode**
- **Pocket use:** stays connected in the background, with Stop and Emergency stop in the notification
- **Works offline:** no account, no cloud, no ads. The app goes online only to check for updates
- **Demo heater** built in, with the features of every supported make, so you can try everything without one. Your own heater may show fewer

## Installing
1. Download the latest APK from the [Releases page](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/releases) on your phone.
2. Open the file on the phone. When Android asks, allow **Install unknown apps** for the app you opened it from (for example, your browser or file manager).
3. Later versions from the same page install over the top and keep your settings.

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
- On the real heater, connecting sends identification and status requests, the PIN or password handshake some heaters need before they answer, and a clock sync. The clock sync only sets the heater's time; turn off **Sync heater clock automatically** in Settings to stop it (Hcalory heaters with a PIN and Sunster Neo are always sent the time, as in their own apps). It never starts, stops or changes the heater until you press something.
- The first real Start or Stop is your call. Check the readings and the Log first.

## Using it
1. **Hold Start** for about half a second. A quick tap does nothing, so an accidental pocket touch can't start the heater.
2. Set the target with − and + (Thermostat mode; in Calm mode you can also drag the notch on the dial), or pick a level (Fixed level mode).
3. **Tap Stop** to shut down. The heater runs its burn-off (if enabled), cuts fuel, cools the fan, then goes to standby. Tap Stop again during the burn-off to stop now.
4. If anything looks wrong, press **Emergency stop**. It is always on the Heater screen and in the notification.

| Area | What you get |
|---|---|
| Heater | A live cutaway of the heater driven by its own readings (a part the heater says nothing about is marked "Not reported"), room temperature, hold-to-start, Stop, Thermostat / Fixed level mode, run phase (standby → self-test → ignition → heating → cool-down), heat exchanger temperature, supply voltage, fuel estimate, every other reading the heater sends (CO, altitude, fan speed, run time left, heater clock and more), run-time totals, fault banner with plain-language fault text, pending and out-of-range states. Swipe up for the **fuel tank**, the **soot** in the burner and the last 15 minutes. Drag sideways to turn the heater |
| History | Room and target, heat exchanger and supply voltage over 5, 15 or 60 minutes |
| Settings | Every setting the heater reports (units, language, pump type, sensor offset, auto start/stop, backlight, clock sync), the heater's own **weekly timers**, programmes, fuel added, **tank size** (the heater's own sizes, or any from `0.5` to `200 L`) and fuel type. Appearance, units, 12- or 24-hour clock, reconnect on launch, clock sync, background connection, notifications and battery. **Advanced:** PIN, Sunster Neo password, address, refresh rate and fuel use |
| Log | Collapsible **Diagnostics facts** summary plus live log of every Bluetooth frame sent and received, with decoded notes. Export as a text file or share it, and clear it. **Support report** makes a short summary to share, without names, addresses, serial numbers or PINs. Untick **Keep a log** to record nothing |
| Info | App version and build, the connected heater and its protocol, the MIT licence, third-party notices, links, and the updater with its automatic check (see [Updates](#updates)) |

Changes you make show as *pending* until the heater confirms them. The app never shows a
value the heater hasn't reported.

The layout keeps clear of rounded screen corners and camera cut-outs on every device, automatically.

### Looks
**Settings → Appearance** picks **System**, **Light**, **Dark** or **Black**, then a colour theme on top: Ember, Amber, Sunset, Forest, Ocean, Colourful, Slate, Graphite, High contrast, or your own colour. Panels are **Glass** or **Flat**. The picker shows the text contrast of the look you chose. New installs start with System, Slate and Glass, in Calm mode.

**Calm mode** swaps the live heater for the classic dial and a still drawing: nothing moves, and it uses the least power. It also comes on when Android's "Remove animations" setting is on, or when the phone can't draw the live picture.

**Track fuel and soot** (Settings → Fuel and run time) can be turned off. The tank then stays full and the burner clean, and nothing is estimated. While it is on, the fuel and soot labels on the heater picture each have their own switch under Appearance. Soot is a rough guide: no heater measures it.

### Programmes and safety
| Control | What it does |
|---|---|
| **Emergency stop** (red, always on the Heater screen and in the notification) | Cuts the fuel at once: cancels every programme and queued command, and keeps sending stop until the heater confirms. The fan keeps running to cool it down. No heater offers a hard stop over Bluetooth, and cutting power while hot risks overheating. One tap, no confirmation. |
| **Turbo** | Full power (your heater's highest level) for 15, 30, 60 min, a custom duration (1–240 min), or until you change the setting, then back to your previous setting. Hold to start if the heater is off. |
| **Burn off soot** | Full power for 1 to 60 minutes (default 10) to clear carbon. Can also run automatically after each start and/or before each stop (Settings). Hold to start if the heater is off. |
| **Stop / shutdown sequence** | Burn-off (if enabled), fuel off, fan cool-down with approximate progress, then standby. Your previous level or target is put back so the next start isn't at full power. |
| **Fan only** | Supported on HeaterCC, HeatGenie / Boygu, Sunster Neo and Hcalory, and on the `AA` and `CBFF` boards known to have it; experimental opt-in in Settings ("Try fan-only on this heater") for other `AA` and `CBFF` boards. Not available on FDIK. |
| **Clean-out** | Sunster Neo and the Hcalory models that have it: the heater's own clean-out programme. Starts only while the heater is off and has cooled down. |
| **Auto start/stop** | HeatGenie boards that have it: the heater stops when the room is warm and lights by itself when it cools. Elsewhere it is a switch in the heater's settings. |
| **Heater timers** | Sunster V2.1, HeaterCC, HeatGenie, Sunster Neo and Hcalory: the start times stored in the heater itself. They run even with the app closed. Nothing is sent until you save. AirHeaterBLE heaters hold one timer that repeats every day; give it a run time, because some never start without one. A Neo heater can't report its timers, so the app shows the ones it sent. |
| **Fuel pump priming** | Supported on HeatGenie / Boygu via a confirmed two-stage handshake (standby only, with a live countdown and Stop priming). Any fault other than a flame-out or failed ignition must be cleared first. |
| **Heating time, fuel left, weight, soot & time left** | Estimates while connected, from the pump's own speed where the heater sends it, otherwise from heat output (0.13 to 0.40 L/h by level, adjustable), with 5 fuel types (Diesel, Red Diesel, Winter Diesel, Kerosene, HVO), live fuel weight (`kg`), custom tank size (`0.5–200 L`), and estimated soot buildup (`0–100 %`). **Add fuel** has two buttons: "Filled to the top" (the amount is optional and calibrates the estimate) and "Added this much". Low-fuel warning at 15 % by default. |

On heaters without a Bluetooth priming command, use the heater's own panel.

## In your pocket
While connected, a silent, ongoing notification shows the phase, room temperature against
target, whether the heater is in range, and any programme countdown. It has **Stop** and
**Emergency stop** buttons. It never has a Start button.

- **Stay connected in the background** (Settings, on by default): turn it off to disconnect from the heater and drop the notification when you leave the app (locking the phone counts as leaving). Coming back reconnects. With it off, choose what happens to a running turbo, burn-off or shutdown: **Finish it first** (the app ends a shutdown or an open-ended turbo, then disconnects; a timed turbo or burn-off is left running, so the heater stays at full power until you open the app again) or **Disconnect at once** (the heater keeps its level until you open the app, then the app finishes the programme). An emergency stop always finishes first.
- **Quiet reconnect:** if the heater goes out of range, the app reconnects by itself as soon as it is seen again.
- **Endings out of range:** if a turbo or burn-off ends while the heater is out of range, the ending is sent the moment the link is back. The phone vibrates once when the link drops during a programme, so you know the heater is still at its programme level.
- **Alerts (vibrate):** a fault code appears, fuel is low, supply voltage is low, CO is high, a programme finishes or fails, or an emergency stop is confirmed or fails. Each one alerts once per occurrence.
- **Notifications** (Settings): one switch for all alerts, or a choice each for connection, faults and low voltage, low fuel (off, or at 10 to 25 %), and programme results. Carbon monoxide and emergency-stop results are always shown. The ongoing status notification can be made minimal, and a button opens Android's own notification settings.
- **"Why did my turbo end?"** If a turbo or burn-off was cut short (the link dropped, or you left the app with the background connection off), the app puts your previous setting back when it can and explains why in a pop-up with **OK**, **Don't show this again** and **Open settings**.
- **Swiping the app away** from Recents: a timed **Turbo** or **Burn-off** stays persisted on wall-clock time without throttling the heater down, so reconnecting later computes the exact remaining delta (or restores immediately if elapsed). Untimed programmes, shutdowns, and emergency stops still finish safely as before.
- **Android stopping the app:** if the phone kills the app, the saved programme resumes when it restarts, with a notice such as "The phone stopped the app — resumed turbo". Saved programmes older than 12 hours are discarded.

## Supported heaters
Diesel heaters sold under many brands use different Bluetooth protocols, depending on their controller board.
The app works out which one yours uses when it connects.

The app shows only what the connected heater supports, so the controls and settings differ from one heater to the next.

| Protocol | Phone app it replaces | What works |
|---|---|---|
| AirHeaterBLE AA55 / AA66 (plain and encrypted) | AirHeaterBLE | Everything the heater reports, and the settings it reports. Older unencrypted heaters report no settings: power, mode, level, target and PIN only. One timer that repeats daily, clock sync, and an estimated running clock for boards that only report when theirs was set. Boards with 4 or 5 levels show the right number. **Fan only** and **Boost** (Max Heat) appear on boards that have them |
| Sunster V2.1 "CBFF" (encrypted) | Sunster, AirHeaterBLE | Everything the heater reports, and the settings it reports. PIN change, factory reset, timers, clock sync, CO, remaining run time. **Fan only** and **Boost** appear on boards that have them, and only your heater's own languages are listed |
| Sunster Neo / DZ06 (HTB1, TB10 Pink) | Sunster Neo | Power, thermostat, level, fan only, clean-out, weekly timers. Units, voice, max heat, auto start/stop, tank and pump size, installer settings. Voltage (12 V and 24 V), altitude, exchanger temperature, fan and pump speed, fuel level, run time, serial number |
| HeaterCC "ABBA" | AirHeaterCC | Power, thermostat, level, fan only, weekly timers, clock sync. Units, auto start/stop with its restart and stop limits, high-altitude mode. Voltage, altitude, faults |
| HeatGenie / Boygu (service 181A) | HeatGenie | Power, thermostat, level, fan only, weekly timers, clock sync, °C/°F, **fuel pump priming**, and auto start/stop on boards that have it. Fan speed, pump, glow plug, intake and outlet readings, firmware, rated power, and altitude where a sensor is fitted |
| Hcalory MVP1 / W1 (service FFF0) | Hcalory | Power, thermostat, level 1 to 6, fan only, timers, auto start/stop, units, high-altitude mode. Voltage, faults |
| Hcalory MVP1.2 and 1.3 (service FFF0) | Hcalory | As MVP1, with a PIN and level 1 to 10 |
| Hcalory MVP2 (service BD39) | Hcalory | As MVP1, plus PIN, clock, scenes, fan speed, clean-out where the model has it, level 1 to 10, timers by weekday, CO reading and limit, fuel used, firmware |
| FDIK A5.0 | Parking Heater | Power, thermostat, level 1 to 6, fuel pump button. Room temperature, voltage, faults |
| Webasto Cronus | ThermoConnect | **Readings only.** Temperature, voltage, target, level and run time, where the heater reports them. This app can't start or stop these heaters |

Support is built from public captures and the makers' own apps. Tell us how yours does,
working or not, with the [heater report form](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control/issues/new?template=heater-report.yml).

HeaterCC, Hcalory MVP1 and FDIK heaters only have up and down steps for the level (Hcalory MVP1 and FDIK for the target too). The app
sends one step at a time and waits for the heater to show it, so a big change takes a few seconds.

Protocol details and sources: [protocol-research.md](https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control-Windows/blob/main/docs/protocol-research.md) and [docs/research/more-heater-protocols.md](docs/research/more-heater-protocols.md).

Settings marked **Experimental** are documented by the community but not confirmed on every model.

## Troubleshooting
- **Can't reach the heater:** the app says "Can't reach the heater" after three failed attempts. Either it is out of range, or another app is connected to it. Close the Sunster phone app and the Windows app, check that the heater has power, and move the phone closer.
- **Bluetooth is off:** turn it on. The app waits and reconnects once it is back.
- **Disconnects when the screen is off, or the app stops in the background:** work through the battery steps above, and on ColorOS make sure the app is locked in Recents. If the link keeps dropping, send a diagnostics log: it records the reason for each disconnect.
- **"Heater not recognised":** check the PIN under Settings > Advanced (factory 1234), then make a **Support report** in the Log tab or export the log.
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
Copyright (c) 2026 3nz0fred. Not affiliated with any heater manufacturer. Brand names are used only to describe compatibility.

This app is released under the MIT Licence; see [LICENSE](LICENSE).

- The bundled font (Inter) is licensed under the SIL Open Font License 1.1.
  Their licence texts are in `app/src/main/assets/licenses/`.
- Third-party libraries and their licences are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
