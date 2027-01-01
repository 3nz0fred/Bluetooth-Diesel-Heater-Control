"""Generate the Kotlin test vectors from the Python reference implementation.

Run from the android/ folder:   ..\\.venv\\Scripts\\python.exe tools\\gen_vectors.py

1. Runs the whole Python test suite in-process with record_plugin (all tests must pass);
   traces from the deterministic modules become vector cases.
2. Adds exhaustive sweeps (every command over its whole range from every distinct parsed
   state, seeded random engine walks, config coercion / loading edge cases, detect sweeps).
3. Writes the JSON files (sorted keys, compact) into core/src/test/resources/vectors.

Nothing is written outside android/ (bytecode off, pytest cache off, APPDATA in a temp dir).
"""
from __future__ import annotations

import json
import os
import random
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

sys.dont_write_bytecode = True
os.environ["PYTHONDONTWRITEBYTECODE"] = "1"

TOOLS = Path(__file__).resolve().parent
ANDROID = TOOLS.parent
ROOT = ANDROID.parent
OUT = ANDROID / "core" / "src" / "test" / "resources" / "vectors"
for p in (str(TOOLS), str(ROOT)):
    if p not in sys.path:
        sys.path.insert(0, p)

MAC = "DC:32:62:35:28:D3"
MAX_FILE_BYTES = 7_000_000


# -- sweeps ----------------------------------------------------------------------
def _spread(values, cap=150):
    values = list(values)
    if len(values) <= cap:
        return values
    stride = -(-len(values) // cap)
    return sorted(set(values[::stride]) | {values[0], values[-1]})


def _setting_values(spec):
    kind = spec["kind"]
    if kind == "choice":
        return [o[0] for o in spec["options"]]
    if kind == "bool":
        return [0, 1]
    if kind == "action":
        return [0]
    lo, hi, step = spec["min"], spec["max"], spec["step"]
    vals = _spread(range(lo, hi + 1, step))
    return [lo - 1] + vals + [hi + 1]


def sweep_codec(rp):
    from heater_app.protocols.aa import AAProtocol
    from heater_app.protocols.abba import ABBAProtocol
    from heater_app.protocols.base import c_to_f, f_to_c as _f
    from heater_app.protocols.cbff import CBFFProtocol
    from heater_app.protocols.fdik import FDIKProtocol
    from heater_app.protocols.cronus import CronusProtocol
    from heater_app.protocols.hcalory import Hcalory2Protocol, Hcalory12Protocol, HcaloryProtocol
    from heater_app.protocols.heatgenie import HeatGenieProtocol
    from heater_app.protocols.neo import NeoProtocol
    classes = {"AA": AAProtocol, "CBFF": CBFFProtocol, "NEO": NeoProtocol, "ABBA": ABBAProtocol,
               "HCALORY": HcaloryProtocol, "HCALORY2": Hcalory2Protocol, "FDIK": FDIKProtocol,
               "HCALORY12": Hcalory12Protocol, "CRONUS": CronusProtocol, "HEATGENIE": HeatGenieProtocol}

    # 1. the distinct parsed states of the corpus (each from a fresh instance + one frame)
    corpus = [(fam, {}, None) for fam in classes]
    corpus.append(("CBFF", {"mac": MAC}, None))
    seen_frames = set()
    for fam in classes:
        for case in rp.REG["codec"][fam]:
            for st in case["steps"]:
                if st["op"] == "parse" and st["ok"]:
                    key = (fam, rp._j(case["ctor"]), st["frame"])
                    if key not in seen_frames:
                        seen_frames.add(key)
                        corpus.append((fam, case["ctor"], st["frame"]))
    # synthetic Fahrenheit twins of the CBFF / ABBA corpus frames (real parser path, unit bit set)
    from heater_app.protocols.base import c_to_f as _c2f
    from heater_app.protocols.cbff import _valid_feaa, crypt
    for fam, ctor, frame in list(corpus):
        if frame is None or fam not in ("CBFF", "ABBA"):
            continue
        p = classes[fam](**ctor)
        if not p.parse(bytes.fromhex(frame)):
            continue
        if fam == "CBFF":
            raw = bytearray(p._raw)
            raw[17] = (raw[17] & 0xF0) | 1
            if p.state.mode == "temperature" and p.state.set_temp is not None:
                raw[12] = _c2f(p.state.set_temp) & 0xFF
            if raw[0] == 0xFE:
                raw[-1] = sum(raw[:-1]) & 0xFF
                assert _valid_feaa(bytes(raw))
            out = crypt(bytes(raw), p.mac) if (p.encrypt and p.mac) else bytes(raw)
        else:
            raw = bytearray(bytes.fromhex(frame))
            raw[10] = 1
            if raw[5] == 1:
                raw[6] = _c2f(raw[6]) & 0xFF
            out = bytes(raw)
        corpus.append((fam, ctor, out.hex()))
    states, seen = [], set()
    for fam, ctor, frame in corpus:
        p = classes[fam](**ctor)
        if frame is not None and not p.parse(bytes.fromhex(frame)):
            continue
        key = rp._j([fam, ctor, p.state.to_dict(), p.capabilities().to_dict()])
        if key in seen:
            continue
        seen.add(key)
        states.append((fam, ctor, frame, p.capabilities().to_dict(), p.state.temp_unit))

    # 2. every command over its whole range
    n_cases = 0
    for i, (fam, ctor, frame, caps, unit) in enumerate(states):
        lo_l, hi_l = caps["level_range"]
        lo_t, hi_t = caps["temp_range"]
        temps_c = [x / 2 for x in range(int(lo_t * 2) - 4, int(hi_t * 2) + 5)] + [-40, 100]
        calls_temp = [("cmd_temp", (t,)) for t in temps_c]
        if unit == "F":
            fs = range(c_to_f(lo_t) - 2, c_to_f(hi_t) + 3)
            calls_temp += [("cmd_temp", (_f(f),)) for f in fs]
        calls_level = [("cmd_level", (n,)) for n in
                       list(range(lo_l - 1, hi_l + 2)) + [-5, 100]]
        modes = list(dict.fromkeys(caps["modes"] + ["level", "temperature", "ventilation", "cleaning", "start_stop",
                                                    "boost", "manual", "bogus"]))
        calls_mode = [("cmd_mode", (m,)) for m in modes]
        calls_set = []
        specs = {s["key"]: s for s in caps["settings"]}
        for key in list(dict.fromkeys(list(specs) + ["sync_clock", "rf433", "high_altitude",
                                                      "bogus"])):
            vals = _setting_values(specs[key]) if key in specs else [0, 1]
            calls_set += [("cmd_setting", (key, v)) for v in vals]
        misc = [("status_request", ()), ("handshake", ()), ("take_pending", ()),
                ("capabilities", ()), ("try_pin", (4321,)), ("cmd_factory_reset", ()),
                *(("cmd_scene", a) for a in (("save", 1, 20, 3), ("run", 1, None, None), ("delete", 2, None, None)))]
        groups = [
            ("power_on", ctor, [("cmd_power", (True,))]),
            ("power_off", ctor, [("cmd_power", (False,))]),
            ("power_seq", ctor, [("cmd_power", (False,)), ("cmd_power", (True,)),
                                 ("cmd_power", (False,)), ("cmd_level", (5,)),
                                 ("cmd_temp", (22,)), ("cmd_mode", ("level",))]),
            ("mode", ctor, calls_mode),
            ("level", ctor, calls_level),
            ("temp", ctor, calls_temp),
            ("setting", ctor, calls_set),
            ("misc", ctor, misc),
        ]
        if fam == "AA":
            groups.append(("mode_vent", dict(ctor, allow_ventilation=True), calls_mode))
            groups.append(("misc_vent", dict(ctor, allow_ventilation=True), misc))
        for gname, gctor, calls in groups:
            with rp.recording("sweep", f"sweep:{fam}:{i}:{gname}"):
                p = classes[fam](**gctor)
                if frame is not None:
                    p.parse(bytes.fromhex(frame))
                for method, args in calls:
                    try:
                        getattr(p, method)(*args)
                    except Exception:
                        pass
            n_cases += 1
    fcount = {}
    for fam, _, _, _, unit in states:
        if unit == "F":
            fcount[fam] = fcount.get(fam, 0) + 1
    print("F-unit states per family:", fcount)
    return len(states), n_cases


PHASES = ("off", "standby", "self_test", "ignition", "running", "cooldown",
          "ventilation", "cleaning", "waiting", "shutting_down", "fault", "unknown")
CYCLE = ("standby", "ignition", "running", "cooldown", "standby")


def sweep_engine(rp, walks=200, steps=30):
    from heater_app.programs import ProgramEngine
    from heater_app.protocols.base import HeaterState
    for seed in range(walks):
        rng = random.Random(seed)
        cfg = {"burn_off_minutes": rng.choice([1, 2, 5, 10, 30]),
               "burn_off_on_start": rng.random() < 0.4,
               "burn_off_on_stop": rng.random() < 0.4}
        if rng.random() < 0.05:
            del cfg["burn_off_minutes"]
        phase = rng.choice(PHASES)
        mode, level = rng.choice(["level", "temperature", "start_stop", None]), rng.randint(1, 10)
        temp = float(rng.randint(8, 36)) + rng.choice([0.0, 0.5])
        now = 1_000_000.0 + rng.randint(0, 100)
        saved = []

        def state():
            on = phase in ("self_test", "ignition", "running", "ventilation", "cleaning", "waiting")
            if rng.random() < 0.05:
                on = not on
            return HeaterState(
                power_on=on, phase=phase, mode=mode, set_level=level,
                set_temp=temp if mode == "temperature" else None,
                case_temp=rng.choice([None, 35.0, 60.0, 120.0, 216.0]),
                cabin_temp=rng.choice([None, 10.0, 18.0, 22.5]))

        with rp.recording("sweep", f"sweep:walk:{seed}"):
            e = ProgramEngine(lambda: cfg)
            for _ in range(steps):
                r = rng.random()
                now += rng.choice([0.0, 0.5, 1, 1, 2, 5, 8, 10, 30, 60, 120, 200, 600, 1800])
                roll = rng.random()
                if roll < 0.6:
                    pass
                elif roll < 0.85:
                    phase = CYCLE[(CYCLE.index(phase) + 1) % 4] if phase in CYCLE else "standby"
                else:
                    phase = rng.choice(PHASES)
                if rng.random() < 0.15:
                    level = rng.choice([10, rng.randint(1, 10)])
                if rng.random() < 0.1:
                    mode = rng.choice(["level", "temperature", None])
                if rng.random() < 0.1:
                    temp = float(rng.randint(8, 36)) + rng.choice([0.0, 0.5])
                if rng.random() < 0.05:
                    cfg["burn_off_on_start"] = not cfg.get("burn_off_on_start", False)
                    cfg["burn_off_on_stop"] = rng.random() < 0.5
                s = state()
                try:
                    if r < 0.50:
                        e.tick(s, now)
                    elif r < 0.57:
                        e.start_turbo(s, now, rng.choice([None, 1, 5, 15, 30, 240]))
                    elif r < 0.63:
                        kw = {} if rng.random() < 0.5 else {"minutes": rng.choice([1, 3, 10]),
                                                            "reason": rng.choice(["manual", "start"])}
                        e.start_burn_off(s, now, **kw)
                    elif r < 0.70:
                        e.request_stop(s, now, skip_burn_off=rng.random() < 0.3)
                    elif r < 0.74:
                        e.cancel(s, now)
                    elif r < 0.78:
                        e.user_override()
                    elif r < 0.82:
                        e.emergency_stop(now)
                    elif r < 0.86:
                        e.on_exit(s, now)
                    elif r < 0.93 or not saved:
                        saved.append(e.save_state())
                    else:
                        e.load_state(rng.choice(saved))
                except ValueError:
                    pass
    return walks


def sweep_config(rp, tmp: Path):
    from heater_app import config
    values = [None, True, False, 0, 1, -1, 2, 5, 10, 29, 30, 31, 49, 50, 51, 240, 241, 9999,
              10000, 4294967295, 4294967296, 0.1, 0.25, 0.5, 1.5, 2.5, 3.5, 10.0, 10.5, 11.0,
              1e30, -1e30, float("inf"), float("-inf"), float("nan"),
              "0", "1", "1234", " 1234 ", "+5", "-0", "1_000", "12.5", "0x10", "abc", "",
              "٣", "system", "dark", "light", "purple", "simple", "colourful", "neon",
              " Name ", "x", "Infinity", "NaN", [], [1], {}, {"a": 1},
              {"A": "  Van  ", "B": "", "C": None, "D": "a\n“b”", "": "x"}, {"A": "x" * 29 + " yz", "B": "🔥" * 31},
              {f"{i:02}": "n" for i in range(60)}]
    with rp.recording("sweep", "sweep:coerce"):
        for key in list(config.DEFAULTS) + ["unknown_key"]:
            default = config.DEFAULTS.get(key, "dflt")
            currents = [default, 7 if not isinstance(default, int) or isinstance(default, bool)
                        else "cur"]
            for cur in currents:
                for v in values:
                    config.coerce(key, v, cur)
    texts = [
        "{}", "[]", "null", "42", '"text"', "", "   ", "{not json", "﻿{}",
        '{"pin": 4321, "theme": "dark"}',
        '{"pin": "4321", "neo_password": "4294967295", "poll_interval_s": "0.5"}',
        '{"pin": 10000, "neo_password": -1, "theme": "purple", "style": "neon"}',
        '{"unknown": 1, "pin": 1}',
        '{"poll_interval_s": Infinity, "burn_off_minutes": -Infinity, "low_fuel_pct": NaN}',
        '{"poll_interval_s": NaN}', '{"poll_interval_s": Infinity}',
        '{"turbo_minutes": 1e999, "burn_off_minutes": -1e999}',
        '{"poll_interval_s": 100, "burn_off_minutes": 99, "turbo_minutes": 999, "low_fuel_pct": 1}',
        '{"poll_interval_s": 0, "burn_off_minutes": 0, "turbo_minutes": -5, "low_fuel_pct": 99}',
        '{"poll_interval_s": 2.5, "burn_off_minutes": 2.5, "turbo_minutes": 3.5, "low_fuel_pct": 7.5}',
        '{"auto_connect": false, "fan_only_opt_in": true, "burn_off_on_start": 1, "burn_off_on_stop": "yes"}',
        '{"mac_override": "  aa:bb  ", "last_device": 5, "last_device_name": " Heater "}',
        '{"pin": true, "burn_off_minutes": true, "poll_interval_s": false}',
        '{"pin": null, "theme": null, "poll_interval_s": null}',
        '{"pin": [1], "theme": {}, "style": []}',
        '{"theme": "system", "style": "simple", "pin": 0, "neo_password": 0}',
        '{"pin": 1234,}', '{"pin": 1234} trailing',
        '{"pin": 1, "pin": 2}',
    ]
    with rp.recording("sweep", "sweep:load"):
        for i, text in enumerate(texts):
            path = tmp / f"settings_{i}.json"
            path.write_bytes(text.encode("utf-8"))
            config.load(path)


def sweep_detect(rp):
    from heater_app.protocols import detect
    from heater_app.protocols.base import uuid16
    frames = []
    seen = set()
    for fam in rp.REG["codec"]:
        for case in rp.REG["codec"][fam]:
            for st in case["steps"]:
                if st["op"] == "parse" and st["frame"] not in seen:
                    seen.add(st["frame"])
                    frames.append(bytes.fromhex(st["frame"]))
    props = [None, {"read"}, {"write"}, {"write-without-response"}, {"notify"},
             {"write", "notify"}, {"read", "write", "notify"}, {"indicate"}]
    with rp.recording("sweep", "sweep:detect"):
        for a in props:
            for b in props:
                for c in props:
                    chars = {}
                    for u, pr in ((0xFFE1, a), (0xFFF1, b), (0xFFF2, c)):
                        if pr is not None:
                            chars[uuid16(u)] = set(pr)
                    chars[uuid16(0x2A00)] = {"read"}
                    detect.families_for_gatt(chars)
        detect.families_for_gatt({uuid16(0xFFE1).upper(): {"notify", "write"}})
        detect.families_for_gatt({})
        for f in frames:
            for mac in (None, MAC):
                detect.classify(f, mac)
        for fam in ("AA", "CBFF", "NEO", "ABBA", "CRONUS", "XYZ"):
            for cfg in ({}, {"pin": 4321, "neo_password": 5, "fan_only_opt_in": True}):
                for mac in (None, MAC, MAC.lower(), "dc:32:62:35:28:d3"):
                    try:
                        detect.probe_frames(fam, cfg, mac)
                    except ValueError:
                        pass


# -- main ------------------------------------------------------------------------
def _start_others(files, tmp: Path, parts: int = 4) -> list:
    """The test files that record nothing, split by test into processes of their own."""
    base = [sys.executable, "-m", "pytest", "-q", "-p", "no:cacheprovider"]
    ids = [i.strip() for i in subprocess.run(
        base + ["--collect-only", *map(str, files)], cwd=ROOT, capture_output=True, text=True, check=True,
    ).stdout.splitlines() if "::" in i]
    out = []
    for n in range(parts):
        home = tmp / f"appdata{n}"
        home.mkdir()
        out.append(subprocess.Popen(base + [f"--basetemp={tmp / f'pytest{n}'}", *ids[n::parts]], cwd=ROOT, text=True,
                                    env=dict(os.environ, APPDATA=str(home)),
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT))
    return out


def main() -> int:
    if "--real-clocks" in sys.argv:
        os.environ["RECORD_REAL_CLOCKS"] = "1"
    tmp = Path(tempfile.mkdtemp(prefix="gen_vectors_"))
    os.environ["APPDATA"] = str(tmp / "appdata")
    (tmp / "appdata").mkdir()
    try:
        import pytest
        import record_plugin as rp
        recorded = set().union(*rp.ALLOWED.values())
        rest = [p for p in sorted((ROOT / "tests").glob("test_*.py")) if p.stem not in recorded]
        others = _start_others(rest, tmp)          # the tests that record nothing run alongside
        rc = pytest.main(["-q", "-p", "no:cacheprovider", "-p", "record_plugin",
                          f"--basetemp={tmp / 'pytest'}", str(ROOT / "tests"),
                          *(f"--ignore={p}" for p in rest)])
        for proc in others:
            out = proc.communicate()[0]
            print(out.strip().splitlines()[-1] if proc.returncode == 0 else out)
            rc = rc or proc.returncode
        if rc != 0:
            print(f"pytest failed (exit {rc})", file=sys.stderr)
            return 1
        print(f"{rp.STATS['passed']} passed")

        n_states, n_cases = sweep_codec(rp)
        print(f"codec sweeps: {n_states} distinct states, {n_cases} sweep cases")
        print(f"engine sweeps: {sweep_engine(rp)} walks")
        sweep_config(rp, tmp)
        sweep_detect(rp)

        outputs = rp.build_outputs()
        OUT.mkdir(parents=True, exist_ok=True)
        for name, obj in sorted(outputs.items()):
            text = json.dumps(obj, sort_keys=True, separators=(",", ":"), ensure_ascii=False,
                              allow_nan=False) + "\n"
            (OUT / name).write_bytes(text.encode("utf-8"))
            sections = {k: len(v) for k, v in obj.items()}
            extra = ""
            if name.startswith("codec_"):
                extra = f", {sum(len(c['steps']) for c in obj['cases'])} steps"
            elif name in ("engine.json", "usage.json"):
                extra = f", {sum(len(c['steps']) for c in obj['traces'])} steps"
            size = len(text.encode("utf-8"))
            print(f"{name}: {sections}{extra}, {size} bytes")
            assert all(sections.values()), f"{name} has an empty section"
            assert size < MAX_FILE_BYTES, f"{name} is {size} bytes (limit {MAX_FILE_BYTES})"
        capture = ("da077272776c726471787673f56faa6415617077f56e386470617073766e8d6470a9737313"
                   "6f726470617373776f7264")
        assert capture in (OUT / "codec_AA.json").read_text(encoding="utf-8"), \
            "real-heater capture missing from codec_AA.json"
        print("ok: all files written, real-heater capture present")
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
