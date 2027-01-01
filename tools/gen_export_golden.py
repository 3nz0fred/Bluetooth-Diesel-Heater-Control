"""Golden files for the Kotlin export-log test (ControllerConfigTest.export_log_text_matches_windows_format).

Run from the android/ folder:   ..\\.venv\\Scripts\\python.exe -B tools\\gen_export_golden.py

Calls the real Windows `Api.export_log` on a fixed snapshot and log (stamps in UTC so the output
does not depend on this PC's time zone) and writes the text to
core/src/test/resources/controller/export_log_{connected,idle}.txt. The export file Api writes
itself goes to a temp dir; nothing is written outside android/.
"""
from __future__ import annotations

import os
import sys
import tempfile
import time
from pathlib import Path

ANDROID = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ANDROID.parent))
sys.dont_write_bytecode = True
time.localtime = time.gmtime  # deterministic stamps

from heater_app.api import Api  # noqa: E402
from heater_app.protocols.aa import AAProtocol  # noqa: E402

p = AAProtocol()
assert p.parse(bytes.fromhex("aa5500010303e8030108007e00c800190000"))
STATE = p.state.to_dict()
STATE["settings"] = {"tank_volume": 4, "temp_offset": -2}
STATE["info"] = {"Board": "it's \"x\""}
STATE["timers"] = [{"enabled": True, "days": 31, "on": 390, "off": 450, "minutes": None, "repeat": True, "mode": "level", "value": 5}]
STATE["scenes"] = [{"id": 1, "temp": 20, "diff": 2}]
STATE.update(scene=1, pump_on=True, glow_on=False)

ENTRIES = [
    {"seq": 1, "t": 1800000000.123, "dir": "info", "hex": "", "note": "Connecting to BYD-1 (AA:BB:CC:DD:EE:FF)…"},
    {"seq": 2, "t": 1800000000.5, "dir": "tx", "hex": "aa 55 0c 22 01 00 00 2f", "note": "status request"},
    {"seq": 3, "t": 1800000001.0456, "dir": "rx",
     "hex": "aa 55 00 01 03 03 e8 03 01 08 00 7e 00 c8 00 19 00 00", "note": "status"},
    {"seq": 4, "t": 1800000002.999, "dir": "error", "hex": "", "note": "Poll failed: write failed"},
    {"seq": 5, "t": 1800003599.0, "dir": "rx", "hex": "5a 25", "note": ""},
]

SNAPSHOTS = {
    "connected": {"device": {"address": "AA:BB:CC:DD:EE:FF", "name": "BYD-1"},
                  "family_label": "AirHeaterBLE (AA55)", "state": STATE},
    "idle": {"device": None, "family_label": None, "state": None},
}


class _Ctrl:
    def __init__(self, snap):
        self._snap = snap

    def snapshot(self, since=0):
        return self._snap

    def log_entries(self):
        return ENTRIES


def main() -> None:
    out_dir = ANDROID / "core" / "src" / "test" / "resources" / "controller"
    out_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        os.environ["APPDATA"] = tmp
        for name, snap in SNAPSHOTS.items():
            res = Api(_Ctrl(snap), {}, save=lambda c: None, export_dir=Path(tmp) / name).export_log()
            assert res["ok"], res
            text = Path(res["path"]).read_text(encoding="utf-8")
            text = "Bluetooth Diesel Heater Control 2.0.0 (revision 36cab38) diagnostics log\n" + text.split("\n", 1)[1]   # fixed stamp, as in the test
            (out_dir / f"export_log_{name}.txt").write_bytes(text.encode("utf-8"))
            print(f"wrote export_log_{name}.txt ({len(text)} chars)")


if __name__ == "__main__":
    main()
