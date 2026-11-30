codex
# Code review report

## Important — Heater controls remain writable after a stop

[HeaterController.kt:348](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:348), [HeaterController.kt:1401](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:1401), [DashboardParts.kt:263](app/src/main/kotlin/com/dieselheater/app/ui/screens/DashboardParts.kt:263)

`userChange` checks that the link is connected and the status is fresh, but does not reject level, target, or mode changes when the heater is off, cooling down, or a stop is in progress. The UI likewise enables mode and level controls based on freshness alone. A user can tap Stop and then change the level while the heater is cooling; the app will send a level frame after the stop. On protocols where a setting frame carries power state, this could restart the heater or interfere with shutdown.

**Suggested fix:** Enforce this in the controller, not just the UI. Track a stop in progress and reject setpoint/mode commands until the heater is confirmed safe to accept them. Invalidate queued setpoint commands when a stop begins, and add a final safety check immediately before transmission.

## Important — Probe and handshake frames are sent before the first fresh status

[HeaterController.kt:1095](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:1095), [HeaterController.kt:1107](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:1107), [Detect.kt:92](core/src/main/kotlin/com/dieselheater/core/protocols/Detect.kt:92)

On connection, detection sends protocol probes before a fresh status is established. For Neo, the probe is a multi-frame handshake; for CBFF, it includes an authentication handshake. This differs from the README’s claim that the first real connection “only reads,” and from the design rule that no commands are sent before fresh status. A connection may therefore transmit frames even if the user expects a read-only first connection.

**Suggested fix:** Clarify which frames are required for identification/authentication and whether those count as control commands. If the rule includes all outgoing frames, redesign detection to use read-only probes or defer handshakes until the user authorizes them. Align the README with the resulting behavior.

## Minor — Update download has no size limit

[Updater.kt:173](app/src/main/kotlin/com/dieselheater/app/update/Updater.kt:173), [Updater.kt:189](app/src/main/kotlin/com/dieselheater/app/update/Updater.kt:189)

The downloader streams the response to cache without enforcing a maximum size. A malformed or compromised release response could fill the app’s cache before signature verification rejects the file.

**Suggested fix:** Enforce a reasonable APK size limit while streaming, and reject an advertised or actual size above that limit. Consider validating the final redirected host as well as requiring HTTPS.

## Overall assessment

The controller has strong safety structure: program endings restore settings before stopping, the emergency path invalidates older command epochs, stop requests can outlive their callers, and the engine retries emergency stops until confirmation. The main safety gap is that ordinary setpoint and mode changes are not guarded against an off or stopping heater, so the “no level/target after stop” guarantee is not enforced across all user actions. The connect flow also sends protocol setup frames before fresh status, which should be reconciled with the stated read-only first-connect promise.
tokens used
211,629
# Code review report

## Important — Heater controls remain writable after a stop

[HeaterController.kt:348](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:348), [HeaterController.kt:1401](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:1401), [DashboardParts.kt:263](app/src/main/kotlin/com/dieselheater/app/ui/screens/DashboardParts.kt:263)

`userChange` checks that the link is connected and the status is fresh, but does not reject level, target, or mode changes when the heater is off, cooling down, or a stop is in progress. The UI likewise enables mode and level controls based on freshness alone. A user can tap Stop and then change the level while the heater is cooling; the app will send a level frame after the stop. On protocols where a setting frame carries power state, this could restart the heater or interfere with shutdown.

**Suggested fix:** Enforce this in the controller, not just the UI. Track a stop in progress and reject setpoint/mode commands until the heater is confirmed safe to accept them. Invalidate queued setpoint commands when a stop begins, and add a final safety check immediately before transmission.

## Important — Probe and handshake frames are sent before the first fresh status

[HeaterController.kt:1095](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:1095), [HeaterController.kt:1107](core/src/main/kotlin/com/dieselheater/core/controller/HeaterController.kt:1107), [Detect.kt:92](core/src/main/kotlin/com/dieselheater/core/protocols/Detect.kt:92)

On connection, detection sends protocol probes before a fresh status is established. For Neo, the probe is a multi-frame handshake; for CBFF, it includes an authentication handshake. This differs from the README’s claim that the first real connection “only reads,” and from the design rule that no commands are sent before fresh status. A connection may therefore transmit frames even if the user expects a read-only first connection.

**Suggested fix:** Clarify which frames are required for identification/authentication and whether those count as control commands. If the rule includes all outgoing frames, redesign detection to use read-only probes or defer handshakes until the user authorizes them. Align the README with the resulting behavior.

## Minor — Update download has no size limit

[Updater.kt:173](app/src/main/kotlin/com/dieselheater/app/update/Updater.kt:173), [Updater.kt:189](app/src/main/kotlin/com/dieselheater/app/update/Updater.kt:189)

The downloader streams the response to cache without enforcing a maximum size. A malformed or compromised release response could fill the app’s cache before signature verification rejects the file.

**Suggested fix:** Enforce a reasonable APK size limit while streaming, and reject an advertised or actual size above that limit. Consider validating the final redirected host as well as requiring HTTPS.

## Overall assessment

The controller has strong safety structure: program endings restore settings before stopping, the emergency path invalidates older command epochs, stop requests can outlive their callers, and the engine retries emergency stops until confirmation. The main safety gap is that ordinary setpoint and mode changes are not guarded against an off or stopping heater, so the “no level/target after stop” guarantee is not enforced across all user actions. The connect flow also sends protocol setup frames before fresh status, which should be reconciled with the stated read-only first-connect promise.
