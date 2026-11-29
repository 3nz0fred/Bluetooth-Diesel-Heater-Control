# Roadmap

## Next version (1.0.4)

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
