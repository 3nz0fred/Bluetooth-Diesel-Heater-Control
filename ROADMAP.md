# Roadmap

## Next version (2.0.0)

A major release: new tabs and settings, a licence change and a reworked connection. Any urgent
fix before then ships as 1.0.x.

### Connection drops every few minutes
A real-heater log (v1.0.3, 2026-11-29, BYD-E04E7A8961A5, AA66 encrypted) shows the link dropping
and reconnecting about 20 times in two hours. The poll write fails with "Characteristic write could
not be started", "Characteristic write failed (status 133)", "Characteristic write timed out" or
"Not connected"; a few reconnects also hit "Service discovery timed out". Each drop recovers within
a few seconds. To investigate:
- whether the app ever starts a GATT write while another GATT operation is still in flight
  (Android refuses with "could not be started");
- the write type used for FFE1 (with or without response) and whether the heater acknowledges it;
- status 133 handling and retry/back-off around writes;
- signal strength at the time of each drop (phone near the edge of range).

### Zero voltage and heat-exchanger readings
Reported on a real heater: the voltage and exchanger tiles read 0 and a low-voltage alert fires.
Both logs received so far (2026-11-28 and 2026-11-29) decode cleanly — every heater message,
including the first after connecting, gives real values (13.1 V, 165–173°). Waiting for where and
when the zeros appear (screen, notification or alert; a screenshot and time), which may tie in with
the connection drops above. Once found: fix the cause test-first, and stop an impossible 0 V reading
from ever raising the low-voltage alert.

### Screen corners and cut-outs on every device
Phones have square or rounded display corners with different radii (and camera cut-outs). The main
window should adapt to the actual device rather than fixed padding:
- read each corner's radius at run time (Android 12+ `WindowInsets.getRoundedCorner` /
  `RoundedCorner`) together with display-cutout and system-bar insets;
- keep content clear of the curve — especially the E-STOP button (top right), the heater name
  (top left) and the bottom navigation — by padding each edge from the real radius;
- verify on emulator profiles with different corner radii and cut-outs (square, small and large
  radius, punch-hole, foldable) in portrait and landscape, with screenshots.

### Licence change to MIT
Relicense the Android app from AGPL-3.0 to MIT (the user owns the code and the Windows app it was
ported from):
- replace LICENSE, the README licence section and any AGPL notices;
- audit third-party parts for compatibility and attribution: AndroidX / Kotlin / kotlinx libraries
  (Apache-2.0 — add a third-party notices file), the bundled fonts (SIL OFL — keep their licence
  texts), and the protocol knowledge in the Windows app's research notes (check that no code was
  copied from GPL-licensed reference implementations; facts about the protocol are fine);
- check the Windows repo's AGPL licence isn't affected for code that stays there.

### Self-updater and an Info tab
A new **Info** tab with basic information (app version and build, connected heater and protocol,
licence and third-party notices, links to the repository and changelog) and a built-in updater:
- check the GitHub releases for a newer version and show its changelog;
- download the signed APK and hand it to Android's installer (the user confirms the install;
  needs the "install unknown apps" permission for this app);
- refuse an APK not signed with the app's own key, and never update while a programme or
  emergency stop is running;
- the repository is private, so decide how the app reaches the releases (make releases public,
  a public update channel, or a token the user supplies).

### Turn logging off
A Settings option to turn the diagnostics log off (no Bluetooth frames recorded or kept), with
the Log tab saying it's off. Safety alerts and the programme record that resume relies on must not
depend on it.

### README and repository information
Refresh the README for the current version (background switch, updater, Info tab, MIT licence)
and the GitHub repository's description, topics and release notes.

### Independent code reviews
Run two outside reviews of the whole Android codebase and triage their findings:
- an OpenAI Codex review;
- a Google Gemini code review.
Both need their command-line tools installed and signed in with the user's own accounts, and send
the private source to those services.
