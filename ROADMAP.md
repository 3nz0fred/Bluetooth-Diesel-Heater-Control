# Roadmap

## Next version

### Connection drops every few minutes
A real-heater log (v1.0.3, 2026-11-29, BYD-E04E7A8961A5, AA66 encrypted) shows the link dropping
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

### Zero voltage and heat-exchanger readings
Reported on a real heater: the voltage and exchanger tiles read 0 and a low-voltage alert fires.
2.0.0 ignores an implausible 0 V reading (it shows "--") so it no longer sets off the alert. The root
cause is still unconfirmed: both logs received so far (2026-11-28 and 2026-11-29) decode cleanly, every
heater message giving real values (13.1 V, 165–173°). Waiting for where and when the zeros appear
(screen, notification or alert; a screenshot and time), which may tie in with the connection drops.
Once found: fix the cause test-first.

### Gemini code review
Run a Google Gemini code review of the whole Android codebase and triage its findings. It needs the
Gemini command-line tool signed in with the user's own account, and sends the private source to Google.
Blocked for now: the free-tier quota is used up (gemini-3.x-pro has no free quota; 3.8-flash allows
20 a day). Retry once the quota resets.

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
