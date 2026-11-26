# Changelog

All notable changes to Sunster Heater for Android. Versions follow [Semantic Versioning](https://semver.org/).

## [1.0.3] - 2026-11-26

### Added
- Settings → **Stay connected in the background** (on by default). Turn it off to disconnect from the heater and drop the background notification when you leave the app (locking the phone counts as leaving). Coming back reconnects to your heater.
- With it off, choose what happens to a running turbo, burn-off or shutdown when you leave: **Finish it first** (default — the app sends the ending, then disconnects) or **Disconnect at once** (the heater keeps its current level until you open the app again, then the app finishes the programme). An emergency stop that is still being sent always finishes first.

### Known issues
- On some heaters the supply voltage and heat-exchanger temperature read 0, which can set off a low-voltage alert. Still being investigated.

## [1.0.2] - 2026-11-22

### Fixed
- The room-temperature dial is centred on wider phones such as the Pixel 9 Pro XL (it used to sit to the left).

### Known issues
- On some heaters the supply voltage and heat-exchanger temperature read 0, which can set off a low-voltage alert. Being investigated for the next release.

## [1.0.1] - 2026-11-22

### Fixed
- A Sunster V2.1 heater that refuses the PIN no longer drops and reconnects every 30 seconds; the PIN hint stays on screen.
- The notification no longer shows a countdown (or flickers back to the full time) while the heater is still igniting; it says "Starting…" until the programme's timer begins.
- Resuming a programme after the phone stopped the app no longer also says "Lost the heater" for its own first reconnect.
- The out-of-range programme wording now says what is true: a programme that is not due yet ends on time, and E-STOP is described as something you can press, not something already queued.
- Turning Bluetooth off no longer drops the demo heater.

## [1.0.0] - 2026-11-22

First release: a native Kotlin / Jetpack Compose port of the Sunster Heater Windows app.

### Added
- Bluetooth LE scan and connect with automatic protocol detection: AirHeaterBLE AA55/AA66
  (plain and encrypted), Sunster V2.1 (CBFF), Sunster Neo (DZ06) and HeaterCC (ABBA).
- Heater dashboard: room-temperature dial (drag to set the target), hold-to-start, Stop,
  Thermostat / Fixed level, phase tracker, readings, fault banner, fuel card with Refilled,
  cool-down progress, pending markers until the heater confirms a change.
- Programmes: Emergency stop, Turbo (15 / 30 / 60 min or until changed), Burn off (now, after
  start, before stop), shutdown sequence, experimental fan-only opt-in, fuel and run-time estimates.
- Pocket behaviour: foreground service with a status notification (Stop and Emergency stop,
  never Start), quiet reconnect when back in range, programme endings sent the moment the
  heater is back, one-off alerts (link lost during a programme, fault, low fuel, low voltage,
  high CO, programme finished or failed, emergency stop confirmed or failed).
- Resume after Android stops the app: a running programme is saved and continues on restart,
  counted on real clock time. Swiping the app away finishes programmes safely and waits while
  an ending is still owed.
- History charts (room and target, heat exchanger, supply voltage over 5 / 15 / 60 min).
- Settings: every heater setting the protocol reports (with Experimental badges and the
  unattended-timer warning), app settings, programme and fuel settings, battery-optimisation
  status with phone-maker steps (OPPO / OnePlus / realme, Samsung, vivo, Xiaomi, Honor / Huawei).
- Five themes: System, Light, Dark, Colourful and Neon, with Neon presets (Synthwave, Acid,
  Blade, Ice, Inferno), custom glow and accent colours, and Calm visuals.
- Diagnostics log with export to a text file and share.
- Demo heater that runs through the same protocol code.
- Adaptive layout for foldables, tablets and landscape.
- Signed release build (`build.ps1`), 3.86 MB.
