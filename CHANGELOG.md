# Changelog

All notable changes to Bluetooth Diesel Heater Control. Versions follow [Semantic Versioning](https://semver.org/).

## [3.4.0] - 2027-01-02

Everything from the 3.4.0 previews, listed in full under each beta below.

### Added
- **Include beta updates** in the Info tab, for anyone who wants to try new versions early. It is off unless you turn on both switches and confirm. Turning either off waits for a newer stable version.
- **Support report** in the Log tab: a short text to send to whoever is helping you. You see it before you share it, and it leaves out names, Bluetooth addresses, serial numbers, PINs and passwords.

### Changed
- The heater picture follows a real burner, with an air intake and exhaust port, the burner fan in its own housing and air winding into the flame.

### Fixed
- **Turbo and burn-off on HeaterCC, FDIK and older Hcalory heaters** could leave the heater on a high level if one step was missed.
- **Emergency stop** on heaters with one start/stop button makes up to five real attempts if Bluetooth fails to send the press. It no longer says the fuel is off before the heater confirms it.
- A stop or a setting still to be put back stays with its own heater if you disconnect or switch heaters, and a command meant for one heater can't reach another.
- Heating time follows the burn instead of the connection, so it carries on after you close the app or lose the link.
- The fuel estimate was too high, by about a fifth to a half at full power on ordinary heaters. Rates you set yourself, or that your refills have corrected, stay as they are. Soot builds up the same on every fuel.
- False low-voltage alerts on HeaterCC and FDIK heaters, and after an impossible voltage reading.
- Modes, levels and readings your heater doesn't have are no longer offered or shown.
- Large text and small screens no longer cut off words, and the hold buttons work with a keyboard, remote or D-pad.
- An exported or shared log no longer shows a Sunster Neo's serial number. It also lists the heater's timers and saved targets.
- The demo heater works when you have set a PIN of your own. Before, it never answered.

## [3.4.0-beta.13] - 2027-01-01

### Fixed
- **HeaterCC and FDIK heaters, which have one start/stop button: pressing Stop twice can no longer start the heater again.** If the first press worked but the heater's readings then stopped arriving, a second press more than 6 seconds later went out as well and switched it back on. The app now waits until the heater has reported its state after a press before it sends another.
- The exported log says whether the heater reports its pump and glow plug as on, and lists its timers and saved targets, as on Windows.

## [3.4.0-beta.12] - 2027-01-01

### Added
- Support report in the Log tab: a short text to send to whoever is helping you. It says which heater type it is, what the app offers for it, its readings and how often each was missing, and what happened. You see it before you share it, and it leaves out names, Bluetooth addresses, serial numbers, PINs, passwords and raw messages.

### Fixed
- An exported or shared log no longer shows a Sunster Neo's serial number.
- HeaterCC and FDIK heaters send the supply voltage in whole volts, so 11.9 V arrives as 11 and could set off a false low-voltage alert. They now alert at 10 V or less, or 22 V or less on 24 V systems, and show 12 V instead of 12.0 V.
- An impossible voltage above 36 V shows as -- and is ignored. Before, one such reading made the app take a 12 V supply for a 24 V one and warn that it was low.
- The heat exchanger shows -- instead of 0 when the heater is measuring nothing. A real 0 degrees still shows.
- A voltage reading that drops out for a moment no longer repeats the low-voltage alert.
- When a programme's time runs out while the heater is out of range, the card says it isn't over: the heater may still be at full power until the app reconnects and ends it. Before, it said 0:00 left, as if it had finished.
- The Back in range notification says the heater is being set back or stopped, not that it has been, as it may not have confirmed it yet.
- The fuel estimate was too high, by about a fifth to a half at full power on ordinary heaters. Level 1 to the highest level now counts as 0.13 to 0.40 litres an hour instead of 0.16 to 0.52, after published tests that measured the fuel. Rates you set yourself, or that your refills have corrected, stay as they are.
- Where the heater reports its pump speed (HeatGenie and some Neo), fuel is worked out from that and the pump's size, ignition included. A Neo that hides its pump speed is judged by its fan speed. Refills correct this separately.
- In temperature mode, fuel and soot no longer follow the last level you chose by hand, which could count full power while the heater idled. Unless the heater reports its level, they follow how far the room is from the set temperature.
- The fuel type no longer adds up to 4 % to the litres: the pump delivers the same volume of any fuel. It still sets the weight.
- Soot builds up the same on every fuel. Before, kerosene counted as a quarter of diesel's soot and HVO as a tenth, and no heater test backs those figures.
- The fuel pump's label on the live picture shows at every angle. Before, it vanished whenever there was no room for it under the pump, which on many phones was the normal view. It now goes beside the pump instead.
- Emergency stop on heaters with one start/stop button (HeaterCC and FDIK): if Bluetooth fails to send the press, the app now makes up to five real attempts, six seconds apart. Before, waiting between presses used up its tries, so it could give up after two and leave the heater on. Ordinary and programme stops that have to be repeated wait the same way.
- Hold to start, Turbo, Burn off and the fuel pump can be used with a keyboard, remote or D-pad: hold Enter, Space or the centre key as long as you would hold a finger. Before, these buttons could not be reached that way.

## [3.4.0-beta.11] - 2027-01-01

### Fixed
- The emergency stop no longer says the fuel is off before the heater confirms it. Out of range, it says the heater may still be heating and that the stop goes out as soon as it reconnects.
- A heater that can only be stopped (a Neo with another password or of another type, or a HeatGenie with a fault to clear) no longer gets any other command. Filling the tank or changing its size in the app used to send one to these Neos. The app's own fuel records still work.
- Large text and small screens: words are no longer cut off or broken in two in the menu, the heater's name, the heater phases, readings, buttons, modes, settings, History and Info. Things that don't fit side by side go under each other. Labels in the menu, dial and heater picture stop growing at 1.3 to 1.5 times.
- A phone on its side shows the name of the Info tab again.
- The STALE mark goes under a reading's value, so the reading's name keeps its room.
- The fuel pump's label on the live picture keeps clear of the fuel estimate on wide screens.

## [3.4.0-beta.10] - 2026-12-31

### Changed
- The heater picture follows a real burner: an air intake and an exhaust port at the bottom, the burner fan in its own glass housing, air winding from the fan into the burner, a slotted flame plate, and a closed end on the exchanger. The still drawing in Calm mode shows the same parts.

### Fixed
- Heating time follows the burn instead of the connection. It carries on after closing the app, disconnecting or losing the link, and starts again at the next ignition. Time the app did not see is marked (est.). Total run time and the fuel estimate still count only what the app saw.
- The fuel pump reading always has a tile. It was missing on phones where the drawing had no room for its label.
- Neo boards that send no pump speed show Not reported while heating instead of an idle pump.
- The log says why a connection was closed: Disconnect was pressed, the app was closed, or it left the screen.
- Fuel, soot, tank, timer, scene, PIN and factory reset actions check that the heater they were meant for is still the one connected. An open question about one heater closes when another takes its place.
- The air in the live heater picture no longer runs backwards, jumps or tears when the fan changes speed.
- Webasto: parts of the picture say Not reported instead of Off, as this heater never says what it is doing.
- Hcalory: fuel used and heating time are labelled as this run's, and are read again about once a minute while it heats.
- Sunster V2.1 timers: trying fan only by hand no longer offers it for timers. Smart stays with the timers that have it, and a timer mode this app doesn't know is kept as it is.

## [3.4.0-beta.8] - 2026-12-29

### Fixed
- Ongoing notification buttons now belong to the heater that displayed them. Outdated actions are refused, including when two heaters have the same name.
- Switching heaters cancels pending temperature edits and button holds. Dashboard commands check the intended heater again when dispatched.

## [3.4.0-beta.7] - 2026-12-29

### Fixed
- Identifying a different heater turns off automatic burn-off at startup and shutdown. Reconnecting to the same heater keeps both settings. Switching back requires enabling them again.
- Turbo duration choices are tied to the current heater and expire when control becomes unavailable. Programme settings stay hidden during reconnection.

## [3.4.0-beta.6] - 2026-12-29

### Fixed
- Automatic burn-off rechecks heating controls before sending. If the heater withdraws level control, Stop skips the optional level restore.
- Cancelling a stepped programme waits for an outstanding level change before treating the old setting as restored.
- Switching heaters waits for an unconfirmed restore on the original heater. Reconnect to that heater to finish the restore, even if another heater has the same name.

## [3.4.0-beta.5] - 2026-12-27

### Fixed
- Reconnecting to an FDIK heater now waits for a fresh power reading before sending a power toggle. Previously a queued emergency stop could restart a heater switched off at its panel while disconnected.
- A pending stop stays with the original heater across a disconnect or app restart. Switching heaters is blocked while that stop is outstanding, even when the heaters share a name.
- An emergency stop requested while switching heaters stays with the original heater.

### Testing
- Simulated interrupted shutdown on FDIK and Hcalory MVP1.

## [3.4.0-beta.4] - 2026-12-27

### Changed
- To keep receiving previews after installing beta.4, open Info and turn on both **Include beta updates** and **I accept the beta risks**. Existing users need to enable the new second switch. Turning either off waits for a newer stable release without downgrading.
- Info picks one of ten remarks at random each time you open the tab.

### Fixed
- FDIK programme retries now count valid setting reports separately. In simulated tests, running-state messages alone could cause a second level increase when the first change had already taken effect.

### Testing
- Simulated FDIK and Hcalory MVP1 heaters completed Turbo from level 3 to 6 and back. If setting reports stop, check the actual level at the heater.

## [3.4.0-beta.3] - 2026-12-27

### Fixed
- Turbo and burn-off now check further readings after retrying a level change. This corrects a simulated case where cancelling Turbo reported level 9 while the heater reached 8.
- Fuel charts and consumption estimates use the heater's lowest selectable heating level, including ranges starting above 1.

### Testing
- Added simulated checks for late V2.1 device details and recovery from a falsely learned HeaterCC maximum. Long delays and stale readings remain possible.

## [3.4.0-beta.2] - 2026-12-27

### Fixed
- **Garbled characters** on the main screen and in History, such as in the temperatures and the Turbo button.
- **Turbo and burn-off on HeaterCC, FDIK and older Hcalory heaters** could leave the heater on a high level. If one level step was missed, or the heater's highest level was below 10, the app never set your own level back. It now sends a missed step once more, learns the highest level, and keeps trying to set your level back.

## [3.4.0-beta.1] - 2026-12-27

Compatibility preview. Tested with simulated devices and unit tests.

### Added
- **Include beta updates** in the Info tab. Stable is the default. Enabling previews requires confirmation. Beta builds can have Bluetooth or control bugs. Turning previews off waits for a newer stable release without downgrading the installed app.

### Fixed
- **Turbo and burn-off** wait for the heater to report each expected level change before sending another up or down command. Automatic retries no longer repeat a restore command against the same unchanged reading. If a pre-shutdown burn stalls, the app skips the burn and requests Stop. Restoring the previous setting before Stop is limited to one second and may be incomplete.
- **Heater-specific controls** now follow the reported heating modes and level range. Sunster V2.1 waits for device details. Automatic burns skip heaters without a usable level, and power-on commands keep the selected level within the heater's range.
- **Readings and charts** hide unsupported exchanger readings on FDIK and Cronus. Heating charts use the device's level scale and hide during ventilation.
- **Hcalory BD39 timers** require enabled start and stop times to end later on the same day. Existing schedules are left untouched until edited. FFF0 models keep their previous rules.
- **Android alerts** no longer assume level 10 when the heater's level is unknown.

## [3.3.1] - 2027-01-01

### Fixed
- **Pressing Stop twice could start the heater again** on HeaterCC and FDIK heaters, which use one button for both start and stop. If no readings came back after the first Stop, a second Stop or an emergency stop a few seconds later was sent as well. The app now waits for a reading from the heater before it presses that button again.

## [3.3.0] - 2026-12-26

### Fixed
- **"Refilled" always marked the tank full**, however little you added. There are now three choices: **Filled to the top**, **Added this much** and **Set to this much**. The amount you add on the way still counts towards the fuel-use calibration at the next full tank.
- **Sunster Neo tank size** is now linked with the app's own, as on the other heaters. Before, a Neo set to 15 L started at 5 L in the app.
- **A tank size the heater doesn't have** (12 L, for example) no longer leaves the two different without telling you. **Tank size** says what the heater itself is set to.
- The demo heater listed the 433 MHz remote twice.

### Changed
- **Settings are easier to find.** Settings that belong together sit together, and nothing is listed twice:
  - The temperature differences come right after **Auto start / stop**, the CO limit after **Stop when CO is too high**, and the altitude after **High-altitude mode**. The differences and the CO limit hide while their switch is off.
  - Units, language, voice and backlight of the heater are grouped as **Heater's own display**. The pump type moved to **Installer settings** and asks before it is changed.
  - One fuel section: amount, tank size and fuel type. The tank sizes offered are the heater's own, where it has any.
  - **Low fuel** is one setting under **Notifications**: off, 10, 15, 20 or 25 %.
  - The heater clock has one row: sync automatically, or sync now.
  - AirHeaterBLE's daily timer has its own card.
  - Calm mode and the fuel and soot labels are together under **Appearance**. Refresh rate and fuel use are under **Advanced**.
  - **Battery** folds away once Android allows the app to run in the background.
- **Filling the tank also sets the heater's own fuel level**, on heaters that keep one.
- **Automatic update check** moved to the **Info** tab, and **Keep a log** to the **Log** tab.
- **FDIK's fuel pump button** moved from Settings to the main screen.

### Removed
- **Reset hints**, and the second box for the burn-off minutes.

## [3.2.0] - 2026-12-25

### Changed
- **Only what your heater supports is shown.** Modes, buttons and settings the connected heater doesn't have are gone, including the app's own settings that belong to another make. A mode the heater has but can't take right now is dimmed.
- **Older AirHeaterBLE heaters (unencrypted AA55 and AA66)** no longer show language, units, tank, offset, timer or clock settings. These heaters don't report any of them, and changes had no effect.
- **Automatic start/stop** is a setting only in thermostat mode on AirHeaterBLE and Sunster V2.1, and only while an Hcalory heater is on or already using it.
- **Sunster V2.1:** only the modes the heater lists, and no Wi-Fi switch. **Gear compensation** on AirHeaterBLE is gone: no heater offers it over Bluetooth.
- **Hcalory:** the app now reads which model it is and leaves out what that model lacks, such as clean-out, the CO limit or a PIN.
- **HeatGenie and Sunster Neo:** a fault, or a Neo heater with another password, now says what to do and leaves only Stop.

### Added
- **Units:** show everything in metric, imperial (°F, feet, UK gallons) or US (°F, feet, US gallons), or leave it as the heater has it. This covers temperatures, altitude, fuel, fuel weight and the heater's own settings. Only this app changes; nothing is sent to the heater.
- **12-hour or 24-hour clock** for timers, charts, the heater's clock and the log on screen. Timers still start at the same moment, and exported logs keep 24-hour times.
- **Estimated fuel and soot on the heater picture**, in the standard view and in Calm mode. Each has its own switch under **Fuel and run time**.
- **Emergency stop on every tab** while a heater is connected.
- **Last 15 minutes** chart in Calm mode, **hours left at each level** in the fuel view, and the soot estimate among the readings.
- **Change the heater's PIN** on AirHeaterBLE, Sunster V2.1 and Hcalory. The new PIN is saved only once the heater has answered to it; otherwise the old one stays in use. The heater must be off. AirHeaterBLE and Sunster V2.1 need their own controller in Bluetooth pairing mode first.
- **Factory reset** on Sunster V2.1, while the heater is off. The PIN goes back to 1234.
- **433 MHz remote** switch on Sunster V2.1 heaters that report it, and its "Smart" timer mode is kept as it is.
- **Hcalory scenes:** save, use and delete the two targets stored in the heater, and choose the fan speed in Fan only.
- **FDIK fuel pump button**, only while the heater is off. The heater doesn't report whether its pump is running, so the app asks first.
- **Sunster Neo installer settings:** fuel, glow plug power, and pump and fan speed limits, each with a warning before it is sent.
- **Webasto Cronus (ThermoConnect):** readings only. This app can't start or stop these heaters.
- **Sharper picture in standard mode:** smooth outlines instead of stepped ones, and a redrawn fan with full and short blades, a turned hub and a ribbed motor.

### Fixed
- **HeatGenie:** fan only, priming and automatic start/stop are offered only when the heater can take them.
- **Sunster Neo:** a heater that is on but resting is no longer sent a start.
- **Fuel pump during ignition:** the picture showed it running from the start, when only the glow plug is on. It now follows the pump on HeatGenie, Sunster Neo and Hcalory heaters. Other makes don't report it, so the pump stays still until the heater says it is heating, and the label says "Not reported".
- **Fan on the picture:** at higher levels it seemed to turn backwards or jerk. It now turns smoothly one way at every level.
- **Fuel in the pipe** only lights up while the pump runs.
- **Soot estimate:** full power now clears it as fast as **Burn off**, which is the same flame. It counted 72 times slower.
- **Fuel and soot estimates on heaters with fewer than ten levels:** the highest level now counts as full power. Fuel use there was shown too low, and soot as building up.
- **Fan only** on some AirHeaterBLE heaters was counted as heating and as using fuel.
- **Faults** show one number. Some showed the heater's own number next to a different one from its maker.
- **Long readings** such as "212 h 0 min" were cut off on foldables.
- **The notification** shows temperatures in the unit you chose.
- **A setting the heater hasn't sent yet** says "Not reported yet" instead of "Unknown".
- **Turbo, Burn off and Emergency stop** now say what is happening, what comes next, and what to do if the heater doesn't confirm.
- **Fan speed on HeatGenie** is numbered 1, 2, 3.
- **Low supply voltage** is recognised on a 24 V system whose battery has run right down.

## [3.1.2] - 2026-12-25

### Added
- **Heater timers:** see, set and switch off the start times stored in the heater itself, on Sunster V2.1, HeaterCC, HeatGenie, Sunster Neo and Hcalory heaters. They run even with this app closed, so nothing is sent until you press Save.
- **Fan only** on HeatGenie, Sunster Neo and Hcalory heaters, and **Clean-out** on Sunster Neo and Hcalory.
- **HeatGenie:** automatic start/stop on boards that have it, fan speed, fuel pump and glow plug readings, firmware and rated power.
- **Sunster Neo:** units, voice, max heat, auto start/stop, tank and pump size can now be changed. New readings include exchanger temperature, fan and pump speed, fuel level, run time and serial number.
- **Hcalory:** names for its faults, altitude with unit and correction, and high-altitude mode. MVP2 heaters also show CO, its limit and automatic stop, fuel used and firmware.
- **HeaterCC:** how far the room may cool or warm before automatic start/stop acts.
- **All readings on the main screen:** everything the heater sends is now under the room temperature in standard mode, and around the drawing in Calm mode, with no "More readings" to open. Fan speed, fuel pump and glow plug readings sit beside their parts on the picture.
- **Demo heater:** now has the features of every supported make: all modes, priming, timers, settings and readings. Its timers really start and stop it.
- **One swipe, one stage** in the standard view: a swipe glides to the next part (heater, fuel, soot, last 15 minutes). When the controls are taller than the screen, the first swipe shows the rest of them, and the heater picture scrolls away with them.
- **Sync heater clock automatically** (Settings, on by default): sets the heater's clock from this phone on connecting and every hour.
- **AirHeaterBLE:** gear compensation on heaters that report it, and Turkish and Korean voices.
- **Sunster V2.1:** self-test, ignition and fault stages, the part number, and the modes the heater itself lists.

### Fixed
- **AirHeaterBLE timer:** a new start time could be ignored until something else was sent. The clock, start time and run time now go out together, as in the maker's app. The run time goes up to 600 minutes in steps of 30, and the app says so when none is set, because some heaters then never start. The timer repeats every day.
- **A heater that is on but resting** (automatic start/stop) was shown as off or as heating on AirHeaterBLE, HeaterCC, Sunster V2.1 and Neo heaters. It now says "Waiting" and can be stopped.
- **Sunster V2.1:** starting no longer sets level 5 on a heater that hasn't named its mode. Settings and clock syncs now send units the way the maker's app does. Changing the unit converts the offset and the restart and stop limits.
- **HeaterCC:** Stop during fan only uses the fan's own button. Targets go from 5 to 40 °C.
- **HeatGenie:** 5 kW and 8 kW heaters showed the wrong power, and heaters without an altitude sensor showed 800 m. Fuel pump priming is now possible after a flame-out or failed ignition, for 20 to 120 seconds. Faults say whether it is a short or an open circuit.
- **Sunster Neo:** the altitude setting is no longer overwritten with the measured altitude, the target stays when you change mode, units show as set on the heater, and the timers you saved are remembered.
- **FDIK:** the level is read from the right byte.
- **Later Hcalory heaters** and **older Neo units** that never answered are now asked in their own way.
- **Exported logs** could show the password of a Sunster Neo heater. It is now hidden. If you exported a log from an earlier version with one of these heaters, don't share it.
- **Demo heater:** changing the level in fan only changed the target temperature instead.
- **HeatGenie** targets now cover 10 to 40 °C, and an altitude sensor fault is no longer shown as a height.
- **HeaterCC** heaters set to °F: the exchanger temperature was read as °C.
- **Hcalory** ignition, cool-down, fan and fault stages now follow the maker's own app.
- **CO on Sunster V2.1 heaters:** readings above 655 ppm were hidden as if there were no sensor. They are now shown and trigger the warning.
- **Sunster V2.1 heaters set to °F:** room and heat exchanger temperatures were read as °C. Sensor offset and restart limits now use the heater's own unit and range.
- **AirHeaterBLE heaters with a fixed °F display** were read as °C.
- **Emergency stop message:** it now shows at once instead of waiting behind an earlier message.
- **Backlight:** now uses the levels each AirHeaterBLE heater really has, including off.
- **Heater clock:** some AirHeaterBLE heaters only report the time their clock was last set, not the running time. After about 1½ minutes the app now shows it as **Clock last set** instead of the current time. Once you sync the clock from this app, it counts on from there and shows **Heater clock (est.)**.
- **Heat exchanger:** shows "--" instead of a false 0 °C on AirHeaterBLE heaters that only measure it while running.
- Tank size is hidden on AirHeaterBLE heaters that use that value for something else.
- Exported logs also hide half of the Bluetooth address when it is part of the heater's name, such as BYD-AABBCCDDEEFF.

## [3.1.1] - 2026-12-24

### Fixed
- **Exported logs no longer show the PIN of Hcalory MVP2 heaters.** If you exported a log from 3.1.0 with one of these heaters, don't share it.
- Exported logs hide half of the Bluetooth address everywhere, and the checksums that gave clues to a PIN or password. The Windows app already did this.

### Changed
- Shorter wording about heater brands on the Info tab.

## [3.1.0] - 2026-12-24

### Added
- **Hcalory MVP2 heaters** (Bluetooth service BD39): readings, power, mode, level 1-10, target, clock and PIN. If your PIN setting is still 1234, the app tries Hcalory's factory PIN 0000 first.
- **FDIK A5.0 heaters:** readings, faults, power, mode, level 1-6 and target.
- **Max Heat** (AirHeaterBLE) and **Boost** (Sunster V2.1), shown as the Boost mode on the boards that have it, while the heater is running.
- **Fan only** on Sunster V2.1 boards that support it, without the experimental switch.
- **Level limits:** heaters with only 4 or 5 levels no longer offer 10 (AirHeaterBLE and Sunster V2.1).
- **Sunster V2.1 languages:** only the languages your heater has are listed, once it reports them.
- **HeaterCC clock sync.**
- **Hcalory:** auto start / stop and the temperature unit.

### Changed
- **HeaterCC, Hcalory (MVP1) and FDIK levels:** these heaters only have up and down steps. The app now sends one step at a time and waits for the heater to show it. If it won't go higher, the app says so and remembers the limit on HeaterCC. Turbo and burn-off still send their steps in one go.

### Fixed
- **Hcalory (MVP1):** replies from real heaters were not recognised, so these heaters probably never connected.
- **Sunster Neo:** a supply above 25.5 V (24 V systems) is now read correctly.

## [3.0.4] - 2026-12-24

### Fixed
- **Sunster V2.1 clock sync:** now sends the date and weekday with the time. It used to send four other settings where the date belongs.
- **Sunster V2.1 settings:** changing a setting no longer also marks the message as a clock change, which could make the heater misread it. Units are sent back in the form the heater expects.
- **HeatGenie clock sync:** now sends the weekday. It always said Monday before.
- **Voice language:** German and Russian were swapped on AirHeaterBLE heaters. Sunster V2.1 now has its own list; it used to show the wrong name for every language.
- **Sunster V2.1 faults:** a fault that the heater reports only by its display number is no longer missed. The fan level is read in fan-only mode, and the remote-control setting is no longer shown as a pump type.
- **AirHeaterBLE "AA66" faults:** a second family of fault codes now gets its proper name.
- **HeaterCC:** the buttons for level mode and temperature mode sent each other's code. A target in °F is now marked as °F.
- **Sunster Neo:** levels 1-10 are sent and read as the temperatures the heater uses for them (8-35 °C). Faults are now shown, two more running states are known, and tank size and pump type are read correctly.
- **Hcalory:** a heater set to °F is now read and adjusted in °F.

## [3.0.3] - 2026-12-24

### Fixed
- **Heater timer:** a start time of 04:15 or a run time of 4 h 15 min no longer makes that timer setting disappear.
- **Heater timer:** a run time the heater reports as unlimited now shows **No limit** instead of 65535, and an unset clock is no longer shown as a time.

## [3.0.2] - 2026-12-23

### Fixed
- **Live 3D Cutaway Viewport Clipping:** Fixed black top/right bars and a misaligned frosted-glass navigation bar on high-resolution (>2400 px) displays by querying the real `EGLSurface` dimensions in `SceneRenderer` while keeping the ray-march FBO resolution cap for battery efficiency.

### Changed
- **Default Theme & Calm Mode:** New installs now default to **System**, **Slate**, **Glass** with **Calm mode** enabled. Existing users keep their saved theme and calm setting on update.
- **Clockwise Fan Animation:** Flipped the live 3D cutaway fan vanes to spin clockwise.

## [3.0.1] - 2026-12-23

### Added
- **Live glass heater:** the dashboard is now the heater itself, seen through a glass case: the fan turns, the glow plug glows, the flame grows with the level, the exchanger heats up and fuel pulses along the pipe, all from the heater's own readings. Swipe up for the fuel tank, the soot in the burner, and more readings; drag sideways to turn it. On tablets, foldables and in landscape it sits beside the controls.
- **Theme engine:** pick **System**, **Light**, **Dark** or **Black**, then a colour theme on top: Ember, Amber, Sunset, Forest, Ocean, Colourful, Slate, Graphite, High contrast, or your own colour (with **Surprise me**). Panels can be **Glass** or **Flat**. Every combination is kept readable, and the picker shows the text contrast.
- **Track fuel and soot** switch (Settings → Fuel and run time). Off: the tank stays full and the burner clean, nothing is estimated and there are no low fuel warnings. Your saved figures are kept for when you turn it back on.

### Changed
- **Calm mode** (was Calm visuals): the classic dial with a still drawing of the heater. Nothing moves, and it uses the least power. Also used by itself when the phone can't draw the live picture or "Remove animations" is on.
- The old themes, including Neon and Glass, are replaced. Your current theme moves to the nearest new look.
- The live picture draws nothing while the heater is off and still or the app is in the background, and lowers its own detail if the graphics chip can't keep up.
- In Calm mode, Start and Stop sit straight under the dial, so a small phone shows them without scrolling.
- The Rajdhani and Orbitron fonts are gone; the app uses Inter throughout.

### Fixed
- **Leaving during a timed turbo or burn-off:** Settings and a hint said the app finishes it first. It doesn't: the heater stays at full power until you open the app again, even after the time has run out. The app now says so.

## [2.6.5] - 2026-12-23

### Fixed
- **Connection drops:** when Android never finished a Bluetooth write, the app kept using the dead link and every later command failed. It now drops that link and reconnects at once. The old connection is also given up to a second to close before a new one is opened, and reading the heater's services on a weak signal gets 20 seconds instead of 5.
- **Finding the heater:** a slow or late first reply no longer ends in "didn't answer in any supported protocol", and a link lost while identifying the heater can't end up shown as connected but dead.
- **Emergency stop:** can be pressed while the app is still connecting, on screen and in the notification (it is sent first, once the heater answers), and is repeated even when the heater stops replying.
- **Timed Turbo and Burn-off:** swiping the app away, or a failed reconnect, no longer deletes the saved programme, so your setting is put back as planned.
- **HeaterCC:** an emergency stop pressed while a normal stop was still being sent now sends the stop at once instead of waiting six seconds, and never sends the on/off toggle twice.
- **Sunster V2.1:** changing the level straight after a start no longer cancels the start.
- **Encrypted AA55/AA66:** a blank reply is no longer read as "switched off" (which ended running programmes), and a reply with a lost packet no longer spoils the next one.
- **HeatGenie / Boygu:** the quick reply to a button press is now used instead of being thrown away.
- **Hcalory:** temperatures below zero show as below zero.
- **Stop straight after start:** the stop is repeated until the heater has really stayed off.
- **History graph:** a missing voltage reading is a gap, not 0 V.

## [2.6.4] - 2026-12-19

### Changed
- **New App & Adaptive Launcher Icon:** Replaced the icon with a detailed layered neon-ribbon flame flanked by dual cyan Bluetooth signal arcs (`branding/icon-512.png`, `branding/icon.ico`, full-bleed `drawable-nodpi/ic_launcher_foreground.png`, matching `#070C20` → `#16122B` → `#260F39` gradient background, and updated Android 13+ monochrome themed icon).

### Fixed
- **HeatGenie / Boygu Connection & Priming Reliability:** Widened 8-byte ACK framing to `0x40..0x4F`, enumerated all `(write, notify/indicate)` pairs in `0x181A` (preferring `notify` over `indicate`), added 2-attempt probe retry, raised `Reassembler` `staleAfterS` to `0.8 s`, and added active `0.5 s` status polling + Stage 1 exit cleanup during priming.
- **CBFF Standby Ventilation:** `cmdMode("ventilation")` from standby now sends power-on (`true`) instead of power-off. Refreshed cross-platform golden test vectors.

## [2.6.3] - 2026-12-15

### Fixed
- **HeatGenie / Boygu Fuel Pump Priming:** Confirmed two-stage priming handshake (`0x62` setup → wait for `0x57` manual pump state + countdown → `0x61 0x0B` start + confirm `pumpActive`, clean `0x61 0x0C` → `0x61 0x02` stop/exit), `0x42` 8-byte ACK framing, and component flag decoding (`pumpActive`, `fanActive`, `glowPlugActive`).
- **Fan-Only Mode Handling & Settings Availability:** Preserved `"ventilation"` mode in `AaProtocol` and `CbffProtocol` `cmdLevel()`, exposed `LevelPicker` during `"ventilation"` on `AA*`/`CBFF`, and disabled **Try fan-only on this heater** in Settings with clear help text on protocols without a Bluetooth fan-only command (`HEATGENIE`, `NEO`, `HCALORY`, `ABBA`).
- **Shutdown Safety Parity:** Added `shutting_down` phase guard alongside `cooldown` in `ProgramEngine` and refreshed cross-platform golden test vectors.

## [2.6.2] - 2026-12-15

### Changed
- **Unified Tank Size Setting:** Merged duplicate Heater `Fuel tank volume` and Fuel `Tank size` into one **Tank size** control under **Fuel and run time** with preset chips (`5 L`–`50 L`) plus custom `0.5–200 L` input that automatically syncs `tank_volume` to the heater when supported.

## [2.6.0] - 2026-12-14

### Added
- **Wall-Clock Timer Delta Across Disconnect & Swipe-Away:** Disconnecting or swiping the app away during a timed **Turbo** or **Burn-off** programme now keeps the programme saved without throttling the heater down, and subtracts elapsed wall-clock time on reconnect (restoring the previous setting immediately if already elapsed). Emergency stop, shutdown, and untimed "Until changed" turbo keep their safety-first exit paths.
- **Custom Timers & Tank Capacity:** Expanded **Burn-off length** to `1–60` minutes with a direct numeric input alongside the stepper, added a custom **Turbo** duration input (`1–240` minutes), and supports custom decimal tank capacities (`0.5–200 L`).
- **Fuel Type Profiles & Weight:** Added 5 fuel profiles (`Standard Diesel`, `Red Diesel`, `Winter Diesel`, `Kerosene / Paraffin`, `HVO Renewable`) with energy-density burn-rate multipliers (`1.00×–1.04×`), live fuel weight (`kg`), and soot accumulation factors (`0.10×–1.05×`).
- **Animated Fuel Tank & Soot Buildup Cards:** Added speed-reactive `AnimatedFuelTank` (3D-style translucent glass tank with dual-phase sloshing waves, rising micro-bubbles, pump pulse indicator, fuel-type tint, low-fuel red pulse) and `AnimatedSootGauge` (glow-plug wire mesh with progressive carbon specks, ember burn-off glow, and `Cleaned` reset; respects **Calm visuals**).

## [2.5.0] - 2026-12-11

### Added
- **9-Theme System with Dark & Light Editions:** Expanded themes to **System**, Dark editions (**Dark**, **Colourful**, **Neon**, **Glass**), and Light editions (**Light**, **Colourful Light**, **Neon Light**, **Glass Light**), with drifting aurora/bokeh orbits, diagonal crystal prism streaks, luminous Glass specular bevels & sheen sweeps, crystal dial lens rim, delicate **Colourful Light** pastel-white cast, and full WCAG AA `4.5:1` `ContrastTest` coverage across all 9 themes and 10 Neon Dark/Light presets.
- **UI Parity with Windows:** Added low-voltage / high-CO / low-fuel warning highlights on `ReadingTile`, per-mode help text on Dashboard, 4-step `ShutdownSequence` in `ProgramCard`, and collapsible **Diagnostics facts** panel on the Log screen.

### Fixed
- **Tank Volume & Settings Sync:** Changing Heater Settings `tank_volume` or Fuel `setTank` now updates `fuelLeftL` cleanly (scaling full tanks or preserving unmodified burn while keeping manual overrides), `setRates` recalculates `rateLph` immediately, and `HeaterViewModel` refreshes `last_device` live on connect.

## [2.4.0] - 2026-12-11

### Added
- **Frosted Glass theme (`theme = "glass"`):** Ambient blurred glacier/indigo/amber orb backdrop (`Modifier.blur(36.dp)`), frosted translucent panels with diagonal specular highlight borders, live miniature theme preview in Settings, and full WCAG AA contrast test coverage (`ContrastTest`).

## [2.3.0] - 2026-12-04

### Changed
- Aligned release version with Windows **v2.3.0** parity release.

## [2.2.1] - 2026-12-04

### Added
- **Native support for Hcalory (MVP1) & HeatGenie / Boygu:** Removed the read-only locks and Settings experimental opt-in toggles so both protocols work natively out of the box (legacy `settings.json` keys are ignored cleanly).
- **HeatGenie fuel pump priming:** Added standby-only, fault-free safety-gated fuel pump priming (`0x62` setup + `0x61` `11`/`12`/`2`, live remaining seconds from `registers[12..13]` LE, and Hold-to-prime / Stop-priming UI).
- **Expanded `"Likely a heater"` BLE scan detection:** Added `0x181A` and `0xBD39` service UUIDs plus `"vevor"`, `"mudiro"`, `"warm drive"`, `"booyood"`, `"s-a2"`, and `"tb10"` name prefixes.

### Fixed
- **HeatGenie `0x46` ACK framing:** Added 8-byte `0x46` ACK frame length recognition in `HeatGenieProtocol` alongside `0x41` (verified against real hardware BLE capture).
- **Fan-only mode & PhaseTracker:** Wired `fan_only_opt_in` to `CbffProtocol`, fixed `PhaseTracker` to highlight the active Heating step (`"Fan only"`) instead of Cool-down during `"ventilation"`, and added `"Priming"` step/label support.

## [2.2.0] - 2026-12-04

### Added
- **HeatGenie / Boygu (`AA F2`, service `0x181A`) support:**
  - Always-on telemetry decoding (50-byte and 52-byte `F2` register reports with nibble-wise CRC16-CCITT validation, sub-zero °C/°F target handling, intake/outlet probe readings, `E01`–`E16` lowest-set-bit fault descriptions, and 8-byte ACK + status reassembly).
  - Read-only by default with an **Experimental controls for HeatGenie** opt-in toggle in Settings (`heatgenie_controls_opt_in`) for power, mode, level, target temperature, °C/°F unit, and clock sync.
- Service-scoped `0x181A` characteristic discovery (`Transport.serviceChars`) so generic `0x1800`/`0x1801` characteristics are ignored during HeatGenie detection.

### Fixed
- Classified HeatGenie `E01 - Undervoltage fault` under `LOW_VOLTAGE_FAULTS` in `AlertRules`, mapped HeatGenie `ventilation` (`rawState == 8`) as `powerOn = true`, and refreshed `Reassembler` `minHeadLength` immediately after protocol detection.

## [2.1.1] - 2026-12-03

### Fixed
- **Protocol & Reassembler Safety:** Fixed `CBFF` 46-byte `0xCB 0xFF` status frame reassembly (`isCompleteOnStale`), `Hcalory` 6–11 byte and `FEAA` 2–5 byte fragmented header buffering, `Hcalory` mode-mismatch programme wedging, `CBFF` `temp_offset = -1` lockout, cooldown start bypass, non-finite (`NaN`) setpoint/duration inputs, and `JW` fault code `0` alert suppression.
- **BLE & Lifecycle Reliability:** Fixed Android 12/12L (`API 31–32`) shared `BluetoothGattCharacteristic.value` concurrency race, added MTU-aware >20-byte write chunking, serialized launch vs. return reconnects (`connectMutex`), hardened `HeaterService` foreground flag & `CancellationException` handling, and added scanner fail-fast + Android scan-throttle error messaging.
- **Protocol Bounds & Clamping:** Clamped `ABBA` and `Hcalory` relative step counts, rejected non-12-hex `CBFF` MAC identifiers, capped emergency polling to 1 s, and updated the power-reversal latch on automatic programme stops.

### Security
- Redacted `AA` PINs, `Sunster Neo` passwords, `CBFF` plain handshake PINs, and BLE MAC prefixes in exported diagnostics logs.
- Hardened the self-updater with a GitHub download host allowlist, forward-only key rotation order, Android 12–13 `GET_SIGNATURES` fallback, and version downgrade rejection.
- Gated `MainActivity` `demo` intent extra in release builds when a real heater link is active, and required lock-screen authentication for notification `Disconnect` and `Abandon` actions.

### Added
- Static `golden_packets.json` protocol vector suite covering all 5 codecs and `Reassembler`, plus Kotlin Multiplatform `commonMain` stdlib purifications in `:core`.

## [2.1.0] - 2026-11-30

The app is now called **Bluetooth Diesel Heater Control**. It is an independent app with no ties to any heater maker.

**Install this version by hand once.** 2.0.0's updater looks for the old file name, so it won't find 2.1.0. Download the APK from the Releases page and install it over 2.0.0 (settings are kept). From 2.1.0 on, the updater works again.

### Added
- New animated flame, glow plug, fan and heat effects that follow the heater level, with a different look in each theme.
- Notification settings: a master switch, a switch for each kind of alert, a minimal status notification and a link to Android's notification settings. Carbon monoxide and emergency-stop results always show.
- A pop-up that explains why a turbo or burn-off ended early and your previous setting came back, with OK, "Don't show this again" and "Open settings". Settings > Reset hints brings it back.
- Hcalory MVP1 heaters: readings, with controls behind an Experimental opt-in (the commands come from unconfirmed community research). The opt-in is never switched off half-way through a programme.
- Sunster Neo: "cleaning" phase, level-to-target info and extra configuration readings.
- Hcalory MVP2, HeatGenie / Boygu and Webasto Cronus heaters are recognised. The app says they are not supported yet and sends them nothing.

### Changed
- Renamed from Sunster Heater, with a disclaimer in the app and README. The repository and older releases are renamed to match.
- Calm visuals now makes a real difference: still icons, no sparks, shimmer, glitch or scanlines.
- Neon theme cleaned up: one panel shape, corner brackets, a finer dial and smaller, calmer glows.
- Signing certificate renamed through Android key rotation, so updates keep installing over older versions. The updater accepts the rotated key.
- Roadmap: smart-home plan (Google Home and the Tapo plug) and future ideas.

## [2.0.0] - 2026-11-30

### Added
- New flame app icon and logo.
- **Info** tab: app version and build, the connected heater and its protocol, the MIT licence, third-party notices, and links to the repository and changelog.
- Built-in updater (Info tab). It checks this repository's public GitHub releases, shows the release notes, and downloads the APK (up to 50 MB, HTTPS only). It verifies the package is signed with the app's own key, then hands it to Android's installer. It never updates while a programme or emergency stop is running. An optional daily automatic check is in Settings (off by default).
- Settings → **Keep a diagnostics log** switch.
- `THIRD_PARTY_NOTICES.md`, listing the bundled libraries and fonts with their licences.

### Changed
- Licence changed from AGPL-3.0 to **MIT**.
- Content stays clear of rounded screen corners and camera cut-outs on every device.
- The connection log now records Android's reason for each disconnect.
- Independent (Codex) code review: the updater caps downloads at 50 MB and accepts only HTTPS; first-connect wording clarified.

### Fixed
- A Bluetooth write that the phone refuses to start is retried.
- An implausible 0 V reading no longer sets off the low-voltage alert; the reading shows "--".

### Known issues
- The cause of frequent connection drops is still being diagnosed. 2.0.0 logs the reason for each drop, so please send a diagnostics log from a drop.
- The cause of reported 0 V readings is unconfirmed. Such readings are now ignored.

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

First release: a native Kotlin / Jetpack Compose port of the Windows app.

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
