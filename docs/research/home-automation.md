# Home automation research: Google Home, Home Assistant, Tapo plug (2026-11-30)

Scope: expose the BLE diesel heater to Google Home/Assistant (on/off, mode, target temp, room temp), and switch the Tapo Matter plug from our Android app (minSdk 31). The heater accepts one BLE connection, which the phone app holds.

Confidence note: items marked (assessment) are my reasoning, not sourced statements. Verify Google Home API requirements (hub, OAuth, certification) on the live docs before committing.

## 1. Exposing the heater to Google Home

Key constraint: the phone holds the only BLE link. Anything else that wants to talk to the heater must go through our app, or replace the phone as the BLE client (an ESP32 or HA host near the heater), in which case the phone app and the bridge fight for the one connection.

| Option | Effort | Cost | Always-on device? | Verdict |
|---|---|---|---|---|
| (a) App as Matter device/bridge on the phone | Very high | Free | Phone must stay awake, on Wi-Fi | Not recommended |
| (b) Google Home APIs for Android | Medium | Free | No (a Google hub is probably needed, see below) | Good for plug control; does NOT publish our heater as a Google Home device |
| (c) Cloud-to-cloud Action | High | Server hosting + OAuth account linking | Yes (server) | Works for voice, needs a backend; overkill |
| (d) ESP32 (ESPHome) + Matter | Medium-high | ~10 USD | Yes (ESP32) | Best native voice route, but ESP32 takes the BLE connection |
| (e) Home Assistant | Low-medium if user has HA | HA host (Pi/mini PC) | Yes | Best if user already runs HA |

**(a) Phone as Matter device.** Google's Android docs cover Matter controller/commissioner roles (Commissioning API, Home APIs), not publishing a device or bridge from a phone app. I found no supported path for an Android app to act as a Matter server/bridge. (assessment) Even if built with the open-source connectedhomeip stack, it would need mDNS and IPv6 reachability and a persistent background service that Doze/battery management would kill, plus a commissioning flow into Google Home. Rejected.

**(b) Google Home APIs for Android.** These let an app discover and control devices in the user's Google Home structure after user consent, plus an Automation API and a Commissioning API (multi-admin). The Android SDK reached GA at 1.10 on 2026-08-03; the latest in the release notes is 1.12 (2026-11-19). It needs play-services-home 17.12.0, Kotlin 2.4.0 and Play services 26.43.32 or newer. "Hubless mode" was removed (2026-03-13), so expect a Google Home hub/speaker to be needed (verify). Google has said apps adopting the Home APIs go through certification before public launch (verify whether a private personal app avoids it). This is a client API: it controls devices already in Google Home; it cannot add our BLE heater as a new Google Home device.
- https://developers.home.google.com/apis/android/release-notes
- https://developers.home.google.com/apis
- https://developers.googleblog.com/en/build-the-future-of-home-with-google-home-apis/
- https://developers.home.google.com/apis/android/commissioning/multi-admin

**(c) Cloud-to-cloud.** Google supports Thermostat and Heater device types with the TemperatureSetting trait (target temp, ambient temp, modes) plus OnOff. Requirements: a public HTTPS fulfillment server, OAuth 2.0 account linking, a Google Cloud project, and testing in private test mode (enough for one user; public launch needs review, latency <=700 ms, reliability >=97%). The server cannot reach a BLE heater, so the phone app would have to keep a cloud channel (push/websocket) open to relay commands. Possible, but it means running a backend for one user.
- https://developers.home.google.com/cloud-to-cloud/guides/thermostat
- https://developers.home.google.com/cloud-to-cloud/guides/heater
- https://developers.home.google.com/cloud-to-cloud/traits/temperaturesetting

**(d) ESP32 + ESPHome + Matter.** An ESP32 next to the heater speaks BLE to it and exposes it as a Matter thermostat (ESP-Matter) or via Home Assistant. Problems: the ESP32 now owns the single BLE connection, so the phone app cannot connect at the same time (the app would talk to the ESP32 over Wi-Fi/MQTT instead, i.e. a re-architecture). Benefits: works with the phone away, and BLE range problems vanish. Community work shows BLE heater control in ESPHome is feasible (Hcalory/AirHeater).
- https://community.home-assistant.io/t/esphome-working-ble-control-for-hcalory-airheater-diesel-heaters/976231
- https://github.com/esphome/bluetooth-proxies

**(e) Home Assistant.** Two routes: (1) an ESPHome Bluetooth proxy extends BLE range to HA, and a custom HA integration talks the heater protocol (like the Hcalory one); (2) custom ESPHome firmware as in (d). Then expose HA entities to Google Home via Home Assistant Cloud (Nabu Casa, paid subscription, easiest) or the Matter Hub add-on (free, needs a Google hub for Matter; the original t0bst4r project was archived in Jan 2026, the RiDDiX fork is maintained). Same single-connection caveat: HA or the phone, not both, unless the app is changed to talk to HA (MQTT/REST). Our heater protocol would need porting to an HA integration or ESPHome component; the app's protocol docs are the reusable asset. I found no existing HA integration for this specific heater.
- https://community.home-assistant.io/t/hcalory-ble-control-a-hcalory-diesel-heater-from-ha/799994
- https://github.com/RiDDiX/home-assistant-matter-hub
- https://esphome.io/components/bluetooth_proxy/

BLE summary: any always-on route moves the BLE client off the phone. Pick one owner of the BLE link; other clients talk to the owner over IP.

## 2. Tapo Matter plug from our app

Facts: the Tapo P125M is Matter with multi-admin; a plug can be shared to another ecosystem with a time-limited pairing code (Google Home's expires after 3 minutes). Source: https://community.tp-link.com/us/home/forum/topic/597464

| Option | Reliability | Effort | Risk |
|---|---|---|---|
| Google Home APIs (Device API, OnOff on the plug already in Google Home) | High | Low-medium | Needs Google hub, user consent, SDK version churn |
| Commissioning API / own fabric (multi-admin) | Medium | High (own Matter controller, CASE sessions, cluster commands) | Large; Play services commissioning shares to Google's fabric, our own fabric control needs the connectedhomeip controller library |
| Tapo cloud API (unofficial) | Medium | Medium | ToS/lockout risk, breaks without notice |
| Local Tapo protocol (KLAP, python-kasa style) | Medium-low | Medium | Needs TP-Link account credentials; reports of P125M local auth breaking after a firmware update (error 1003) |

Local protocol sources: https://community.tp-link.com/en/home/forum/topic/866088 , https://pypi.org/project/python-kasa

Recommended: Google Home APIs, Device API OnOff on the plug. The plug is already in Google Home, so the app needs: Google Home app plus hub, user consent in the permission flow, the `play-services-home` dependency, and a device picker that stores the plug ID. It is official, supported, can run locally via the hub, and stores no credentials. Fallback if blocked (hub or certification): local KLAP control as an optional, clearly labelled advanced feature. Avoid an own-fabric Matter controller unless the Google Home dependency is unacceptable.

### Safety (must be designed in)
A diesel heater needs its cool-down (fan purge) after stop. Cutting power while running or cooling can leave the glow plug/burner hot, overheat and damage the unit, and may be unsafe. Rules for any plug automation (assessment, standard practice for these heaters):
1. Never switch the plug off unless the heater reports a fully OFF/idle state over BLE (not just "stop commanded").
2. Sequence: send stop over BLE, poll status until cool-down has finished (ideally also chamber/exhaust temperature below a threshold), then plug off. Use a timeout plus a long fixed fallback wait. If state is unknown or BLE is lost, do NOT cut power; notify the user instead.
3. Away/asleep scheduling must run through the same sequence, owned by the app (foreground service), not a blind Google Home routine that powers the plug off at a set time. Warn that standalone Google Home routines or voice "turn off the plug" bypass this; leave plug-off to the app where possible.
4. Plug-on before heater start needs a boot wait before BLE connect.
5. Optionally use the plug's power-draw reading as a second signal: draw falls to near idle only after the fan stops.

## 3. Recommendation and phases

Use the Google Home APIs for the plug, with the safe stop-then-cut sequence in the app. For voice control of the heater, Home Assistant plus Nabu Casa is least work if the user already runs HA; otherwise a custom ESP32 is a real redesign. Phone-as-Matter-device is not viable. Cloud-to-cloud only if a backend is acceptable.

Phases:
1. Quick (days): in-app safe shutdown sequence (BLE stop, wait for cool-down state, notify on failure). No external dependencies and useful regardless.
2. Medium (1-2 weeks): Google Home APIs for the plug: consent flow, pick plug, OnOff, read state; plug-off gated by phase 1. Start with a half-day spike to confirm hub, certification and personal-use requirements.
3. Optional/big (weeks): heater voice control via (i) HA + ESPHome BLE proxy + custom integration + Nabu Casa, or (ii) ESP32 firmware owning BLE with a Wi-Fi API shared by the app and Google Home. This changes the architecture (phone no longer the sole BLE client).
