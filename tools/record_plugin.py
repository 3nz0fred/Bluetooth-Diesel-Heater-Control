"""pytest plugin that records what the Python reference implementation does.

Every public call on the protocol codecs, the programme engine, the usage tracker,
the protocol detector and the config validator (made while an allowed test module,
or a generator sweep, is running) is appended to a trace.  gen_vectors.py turns the
traces into JSON vectors that the Kotlin tests replay and must match exactly.

Design notes
- Only the outermost public call is recorded (thread-local depth counter), so internal
  calls and objects built inside e.g. detect.classify are not recorded.
- Arguments and results are deep-copied (enc()) at call time: HeaterState objects are
  mutated later by the tests.
- Clock readings are recorded, per step: "mono" (time.monotonic, and AA _mono), "clock" (AA/CBFF _clock)
  "wall" (AA _wall) and "epoch" (Neo _now).  Instance clocks are wrapped after construction; the module
  functions are not touched.  Readings of the *default* (real-time) clocks are replaced by
  fixed values so a re-run is byte-identical, unless RECORD_REAL_CLOCKS=1 is set.  Test-
  supplied clocks are always passed through unchanged.
- os.urandom is replaced by a seeded generator while the deterministic codec/detect test
  modules run, so the random-noise frames in those tests are the same on every run.
"""
from __future__ import annotations

import contextlib
import dataclasses
import datetime
import functools
import inspect
import json
import math
import os
import random
import sys
import threading
import time
import zlib
from pathlib import Path

import pytest

TOOLS = Path(__file__).resolve().parent
ROOT = TOOLS.parents[1]                      # the repository root (parent of android/)
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))
sys.dont_write_bytecode = True

from heater_app import units  # noqa: E402
from heater_app.protocols import heatgenie  # noqa: E402

FIXED_CLOCK = (12, 0)
FIXED_DATETIME = datetime.datetime(2026, 10, 14, 12, 0)
FIXED_EPOCH = 1795132800
FIXED_MONO = 1000.0

ALLOWED = {
    "codec": {"test_aa", "test_cbff", "test_neo", "test_abba", "test_hcalory", "test_fdik",
              "test_timers_and_extras", "test_supported_only", "sweep"},
    "detect": {"test_detect", "sweep"},
    "engine": {"test_programs", "sweep"},
    "usage": {"test_usage"},
    "config": {"test_api", "sweep"},
}
URANDOM_MODULES = {"test_supported_only", "test_aa", "test_cbff", "test_neo", "test_abba", "test_hcalory", "test_fdik", "test_detect"}

_lock = threading.RLock()
_tls = threading.local()
_ctx = {"module": None, "node": None, "counter": {}}
STATS = {"passed": 0, "failed": 0, "skipped": 0}
_installed = False
_real_urandom = os.urandom
_real_monotonic = time.monotonic

REG = {
    "codec": {"AA": [], "CBFF": [], "NEO": [], "ABBA": [],
              "HCALORY": [], "HCALORY2": [], "HCALORY12": [], "FDIK": [], "HEATGENIE": [], "CRONUS": []},
    "detect": {"gatt": [], "classify": [], "probe": []},
    "engine": [],
    "usage": [],
    "config": {"coerce": [], "load": []},
}


# -- helpers -------------------------------------------------------------------
def _depth() -> int:
    return getattr(_tls, "depth", 0)


@contextlib.contextmanager
def _nested():
    _tls.depth = _depth() + 1
    try:
        yield
    finally:
        _tls.depth -= 1


@contextlib.contextmanager
def _in_step(step):
    prev = getattr(_tls, "step", None)
    _tls.step = step
    try:
        yield
    finally:
        _tls.step = prev


def _allowed(kind: str) -> bool:
    return _ctx["module"] in ALLOWED[kind]


def _case_name() -> str:
    node = _ctx["node"] or "?"
    with _lock:
        n = _ctx["counter"].get(node, 0)
        _ctx["counter"][node] = n + 1
    return f"{node}#{n}"


@contextlib.contextmanager
def recording(module: str, node: str):
    """Used by gen_vectors for the sweeps: pretend to be test module `module`."""
    prev = dict(_ctx)
    _ctx.update(module=module, node=node, counter={})
    _reseed(node)
    try:
        yield
    finally:
        _ctx.clear()
        _ctx.update(prev)


def enc(v):
    """JSON-ready deep copy: bytes -> hex, tuples -> lists, dataclasses -> dicts."""
    if v is None or isinstance(v, (bool, int, str)):
        return v
    if isinstance(v, float):
        if math.isfinite(v):
            return v
        return "NaN" if math.isnan(v) else ("Infinity" if v > 0 else "-Infinity")
    if isinstance(v, (bytes, bytearray)):
        return bytes(v).hex()
    if hasattr(v, "to_dict"):
        return enc(v.to_dict())
    if dataclasses.is_dataclass(v) and not isinstance(v, type):
        return enc(dataclasses.asdict(v))
    if isinstance(v, dict):
        return {str(k): enc(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [enc(x) for x in v]
    if isinstance(v, (set, frozenset)):
        return sorted((enc(x) for x in v), key=lambda x: json.dumps(x, sort_keys=True))
    if isinstance(v, Path):
        return str(v)
    raise TypeError(f"cannot record {type(v).__name__}")


def _j(v) -> str:
    return json.dumps(v, sort_keys=True, separators=(",", ":"))


def _read_text(path):
    if path is None:
        return None
    try:
        return Path(path).read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return None


def _strict_obj(text):
    """Parsed JSON, or None when absent / invalid / carrying Infinity or NaN."""
    if text is None:
        return None

    def bad(name):
        raise ValueError(name)

    try:
        return json.loads(text, parse_constant=bad)
    except ValueError:
        return None


# -- clocks ----------------------------------------------------------------------
class _TimeShim:
    """Stands in for `time` inside cbff / abba: records every monotonic() reading."""

    def __getattr__(self, name):
        return getattr(time, name)

    def monotonic(self):
        # nothing recorded here waits for real time: a frozen clock keeps the traces byte-stable (a test may set its own)
        v = 1000.0 if time.monotonic is _real_monotonic else time.monotonic()
        step = getattr(_tls, "step", None)
        if step is not None:
            step.setdefault("mono", []).append(v)
        return v


def _wrap_clocks(obj) -> None:
    for attr, key in (("_clock", "clock"), ("_now", "mono" if type(obj).__name__ == "CronusProtocol" else "epoch"), ("_mono", "mono"), ("_wall", "wall"), ("_next_nonce", "nonce")):
        fn = obj.__dict__.get(attr)
        if fn is None or getattr(fn, "_vec_wrapped", False):
            continue
        default = fn is time.monotonic or str(getattr(fn, "__module__", "") or "").startswith("heater_app")

        def reader(fn=fn, key=key, default=default):
            step = getattr(_tls, "step", None)
            if step is None:
                return fn()
            if default and key != "nonce" and not os.environ.get("RECORD_REAL_CLOCKS"):
                v = FIXED_MONO if key == "mono" else FIXED_EPOCH if key in ("epoch", "wall") else FIXED_CLOCK if type(obj).__name__ == "AAProtocol" else FIXED_DATETIME
            else:
                v = fn()
            dated = isinstance(v, datetime.datetime)
            step.setdefault(key, []).append([v.year, v.month, v.day, v.hour, v.minute, v.second] if dated else enc(v))
            return v

        reader._vec_wrapped = True
        setattr(obj, attr, reader)


# -- codecs ----------------------------------------------------------------------
CODEC_METHODS = ("status_request", "handshake", "take_pending", "parse", "cmd_power",
                 "cmd_mode", "cmd_level", "cmd_temp", "cmd_setting", "cmd_timers", "note_step_limit", "capabilities",
                 "try_pin", "cmd_factory_reset", "cmd_scene")
SHOW = {"units": "us"}
CTOR_KEYS = {"AA": ("pin", "allow_ventilation"), "CBFF": ("pin", "mac", "allow_ventilation"),
             "NEO": ("password",), "ABBA": (),
             "HCALORY": (), "HCALORY2": ("pin",), "HCALORY12": ("pin",), "FDIK": (), "HEATGENIE": (), "CRONUS": ()}
_ORIG_CAPS = {}


def _sync_state(obj, case) -> None:
    """Tests poke obj.state directly; replay needs to see that as a step."""
    cur = enc(obj.state)
    j = _j(cur)
    if j != case["_last"]:
        case["steps"].append({"op": "set", "attr": "state", "value": cur})
        case["_last"] = j


def _install_codec(fam, cls) -> None:
    orig_init = cls.__init__
    isig = inspect.signature(orig_init)
    _ORIG_CAPS[cls] = cls.capabilities

    @functools.wraps(orig_init)
    def init(self, *a, **k):
        outer = _depth() == 0
        with _nested():
            orig_init(self, *a, **k)
        _wrap_clocks(self)
        if outer and _allowed("codec"):
            b = isig.bind(self, *a, **k)
            b.apply_defaults()
            ctor = {n: enc(b.arguments[n]) for n in CTOR_KEYS[fam] if n in b.arguments}
            case = {"name": _case_name(), "ctor": ctor, "steps": [],
                    "_last": _j(enc(self.state))}
            self._vec_case = case
            with _lock:
                REG["codec"][fam].append(case)

    cls.__init__ = init

    for name in CODEC_METHODS:
        _wrap_codec_method(cls, name)


def _wrap_codec_method(cls, name) -> None:
    orig = getattr(cls, name)
    sig = inspect.signature(orig)

    @functools.wraps(orig)
    def w(self, *a, **k):
        case = self.__dict__.get("_vec_case")
        if case is None or _depth() > 0:
            return orig(self, *a, **k)
        try:
            b = sig.bind(self, *a, **k)
            b.apply_defaults()
        except TypeError:
            return orig(self, *a, **k)
        _sync_state(self, case)
        args = [enc(v) for v in list(b.arguments.values())[1:]]
        step = {"mono": []}
        res = err = raised = None
        extra = {}
        with _in_step(step), _nested():
            try:
                res = orig(self, *a, **k)
                if name == "parse":
                    extra = {"ok": bool(res), "family": self.family, "state": enc(self.state),
                             "caps": enc(_ORIG_CAPS[type(self)](self)),
                             "pending": [bytes(x).hex() for x in self._pending],
                             "problem": self.problem, "open": self.open_modes(), "stop_only": self.stop_only,
                             "pin_answer": self.pin_answer, "shown": units.shown(self, SHOW)}
                elif name == "capabilities":
                    extra = {"caps": enc(res)}
            except Exception as e:  # noqa: BLE001 - recorded and re-raised
                err, raised = str(e), e
        rec = {"op": name}
        if err is not None:
            rec.update(args=args, error=err)
        elif name == "parse":
            rec.update(frame=args[0], **extra)
        elif name == "capabilities":
            rec.update(args=args, **extra)
        else:
            rec.update(args=args, out=enc(res))
        rec["mono"] = step["mono"]
        for key in ("clock", "wall", "epoch", "nonce"):
            if key in step:
                rec[key] = step[key]
        case["steps"].append(rec)
        case["_last"] = _j(enc(self.state))
        if raised is not None:
            raise raised
        return res

    setattr(cls, name, w)


def _install_setattr(cls) -> None:
    orig = cls.__setattr__

    def __setattr__(self, name, value):
        orig(self, name, value)
        if name in ("allow_ventilation", "clock_set", "version") and _depth() == 0:
            case = self.__dict__.get("_vec_case")
            if case is not None:
                _sync_state(self, case)
                case["steps"].append({"op": "set", "attr": name, "value": enc(value)})

    cls.__setattr__ = __setattr__


# -- programme engine ------------------------------------------------------------
ENGINE_OPS = ("tick", "start_turbo", "start_burn_off", "request_stop", "cancel",
              "user_override", "emergency_stop", "on_exit", "save_state", "load_state")


def _install_engine(cls) -> None:
    orig_init = cls.__init__

    @functools.wraps(orig_init)
    def init(self, *a, **k):
        outer = _depth() == 0
        with _nested():
            orig_init(self, *a, **k)
        if outer and _allowed("engine"):
            case = {"name": _case_name(), "steps": [], "_slots": {}, "_keep": []}
            self._vec_case = case
            with _lock:
                REG["engine"].append(case)

    cls.__init__ = init
    for name in ENGINE_OPS:
        _wrap_engine_op(cls, name)


def _wrap_engine_op(cls, name) -> None:
    orig = getattr(cls, name)
    sig = inspect.signature(orig)

    @functools.wraps(orig)
    def w(self, *a, **k):
        case = self.__dict__.get("_vec_case")
        if case is None or _depth() > 0:
            return orig(self, *a, **k)
        try:
            b = sig.bind(self, *a, **k)
            b.apply_defaults()
        except TypeError:
            return orig(self, *a, **k)
        items = list(b.arguments.items())[1:]
        settings = enc(self._settings())
        args = {n: enc(v) for n, v in items if n != "saved"}
        rec = {"op": name, "args": args, "settings": settings, "out": None, "error": None,
               "status": None}
        res = raised = None
        with _nested():
            try:
                res = orig(self, *a, **k)
            except Exception as e:  # noqa: BLE001
                rec["error"], raised = str(e), e
            if name == "save_state" and raised is None:
                slot = len(case["_slots"])
                case["_slots"][id(res)] = slot
                case["_keep"].append(res)
                rec["slot"] = slot
            elif name == "load_state":
                slot = case["_slots"].get(id(b.arguments["saved"]))
                if slot is not None:
                    rec["slot"] = slot
            elif raised is None and res is not None:
                rec["out"] = [[kind, enc(value)] for kind, value in res]
            if "s" in b.arguments and "now" in b.arguments:
                try:
                    rec["status"] = enc(self.status(b.arguments["s"], b.arguments["now"]))
                except Exception:  # noqa: BLE001
                    rec["status"] = None
            rec["busy"] = bool(self.busy())
            rec["emergency_active"] = bool(self.emergency_active())
        case["steps"].append(rec)
        if raised is not None:
            raise raised
        return res

    setattr(cls, name, w)


# -- usage tracker ----------------------------------------------------------------
USAGE_OPS = ("update", "refill", "add_fuel", "set_tank", "set_fuel_left", "set_rates", "set_fuel_type", "reset_soot", "reset_total", "set_clock",
             "save", "snapshot")


def _install_usage(cls) -> None:
    orig_init = cls.__init__
    isig = inspect.signature(orig_init)

    @functools.wraps(orig_init)
    def init(self, *a, **k):
        outer = _depth() == 0 and _allowed("usage")
        if outer:
            b = isig.bind(self, *a, **k)
            b.apply_defaults()
            path = b.arguments["path"]
            text = _read_text(path)
        with _nested():
            orig_init(self, *a, **k)
        if outer:
            ctor = {"device_key": b.arguments["device_key"],
                    "low_pct": float(b.arguments["low_pct"]),
                    "has_path": path is not None,
                    "file": _strict_obj(text)}
            if text is not None:
                ctor["file_text"] = text
            case = {"name": _case_name(), "ctor": ctor, "steps": [], "_path": path,
                    "file_after": _strict_obj(text)}
            self._vec_case = case
            with _lock:
                REG["usage"].append(case)

    cls.__init__ = init
    for name in USAGE_OPS:
        _wrap_usage_op(cls, name)


def _wrap_usage_op(cls, name) -> None:
    orig = getattr(cls, name)
    sig = inspect.signature(orig)

    @functools.wraps(orig)
    def w(self, *a, **k):
        case = self.__dict__.get("_vec_case")
        if case is None or _depth() > 0:
            return orig(self, *a, **k)
        try:
            b = sig.bind(self, *a, **k)
            b.apply_defaults()
        except TypeError:
            return orig(self, *a, **k)
        args = {n: enc(v) for n, v in list(b.arguments.items())[1:]}
        res = raised = None
        rec = {"op": name, "args": args, "error": None}
        with _nested():
            try:
                res = orig(self, *a, **k)
            except Exception as e:  # noqa: BLE001
                rec["error"], raised = str(e), e
            rec["snapshot"] = enc(cls.snapshot.__wrapped__(self))
        case["steps"].append(rec)
        case["file_after"] = _strict_obj(_read_text(case["_path"]))
        if raised is not None:
            raise raised
        return res

    setattr(cls, name, w)


# -- detect / config ---------------------------------------------------------------
def _install_detect(detect) -> None:
    o_gatt, o_classify, o_probe = detect.families_for_gatt, detect.classify, detect.probe_frames

    @functools.wraps(o_gatt)
    def families_for_gatt(chars, *args, **kwargs):
        if _depth() > 0 or not _allowed("detect"):
            return o_gatt(chars, *args, **kwargs)
        e = {"chars": {str(k): sorted(v) for k, v in chars.items()}}
        with _nested():
            out = o_gatt(chars, *args, **kwargs)
        e["out"] = enc(out)
        with _lock:
            REG["detect"]["gatt"].append(e)
        return out

    @functools.wraps(o_classify)
    def classify(frame, mac):
        if _depth() > 0 or not _allowed("detect"):
            return o_classify(frame, mac)
        e = {"frame": enc(frame), "mac": mac}
        with _nested():
            out = o_classify(frame, mac)
        e["out"] = out
        with _lock:
            REG["detect"]["classify"].append(e)
        return out

    @functools.wraps(o_probe)
    def probe_frames(family, cfg, mac, advert=""):
        if advert or _depth() > 0 or not _allowed("detect"):
            return o_probe(family, cfg, mac, advert)
        step = {}
        e = {"family": family, "cfg": enc(cfg), "mac": mac}
        raised = None
        out = None
        with _in_step(step), _nested():
            try:
                out = o_probe(family, cfg, mac)
            except Exception as ex:  # noqa: BLE001
                e["error"], raised = str(ex), ex
        if raised is None:
            e["out"] = enc(out)
        e["epoch"] = step.get("epoch", [])
        with _lock:
            REG["detect"]["probe"].append(e)
        if raised is not None:
            raise raised
        return out

    detect.families_for_gatt, detect.classify, detect.probe_frames = \
        families_for_gatt, classify, probe_frames


def _install_config(config) -> None:
    o_coerce, o_load = config.coerce, config.load

    @functools.wraps(o_coerce)
    def coerce(key, value, current):
        if _depth() > 0 or not _allowed("config"):
            return o_coerce(key, value, current)
        e = {"key": key, "value": enc(value), "current": enc(current)}
        with _nested():
            out = o_coerce(key, value, current)
        e["out"] = enc(out)
        with _lock:
            REG["config"]["coerce"].append(e)
        return out

    @functools.wraps(o_load)
    def load(path=None):
        if _depth() > 0 or not _allowed("config"):
            return o_load(path)
        text = _read_text(path if path else config.config_path())
        with _nested():
            out = o_load(path)
        if text is not None:
            with _lock:
                REG["config"]["load"].append({"text": text, "out": enc(out)})
        return out

    config.coerce, config.load = coerce, load


# -- install / pytest hooks ----------------------------------------------------------
def install() -> None:
    global _installed
    if _installed:
        return
    _installed = True
    from heater_app import config, programs, usage
    from heater_app.protocols import aa, abba, cbff, cronus, detect, fdik, hcalory, heatgenie, neo

    cbff.time = _TimeShim()
    abba.time = _TimeShim()
    _install_setattr(aa.AAProtocol)
    _install_setattr(hcalory.HcaloryProtocol)
    for fam, cls in (("AA", aa.AAProtocol), ("CBFF", cbff.CBFFProtocol),
                     ("NEO", neo.NeoProtocol), ("ABBA", abba.ABBAProtocol),
                     ("HCALORY", hcalory.HcaloryProtocol), ("HCALORY2", hcalory.Hcalory2Protocol),
                     ("HCALORY12", hcalory.Hcalory12Protocol), ("CRONUS", cronus.CronusProtocol),
                     ("FDIK", fdik.FDIKProtocol), ("HEATGENIE", heatgenie.HeatGenieProtocol)):
        _install_codec(fam, cls)
    _install_engine(programs.ProgramEngine)
    _install_usage(usage.UsageTracker)
    _install_detect(detect)
    _install_config(config)


_nonce_rng = random.Random()


def _reseed(node: str) -> None:
    """Each test gets its own sequence: how many heaters the live connection tests make depends on timing."""
    _nonce_rng.seed(zlib.crc32(node.encode("utf-8")))


def _seeded_nonce():
    """HeatGenie numbers its messages from a random start: the same one on every run."""
    state = [_nonce_rng.randrange(255)]

    def step() -> int:
        state[0] = (state[0] + 1) % 255
        return state[0]
    return step


def pytest_configure(config):
    heatgenie._default_nonce = _seeded_nonce
    install()


@pytest.hookimpl(tryfirst=True)
def pytest_runtest_setup(item):
    mod = item.module.__name__.split(".")[-1]
    head, _, rest = item.nodeid.replace("\\", "/").partition("::")
    if "connected" in getattr(item, "fixturenames", ()):
        mod = "controller"                   # a live connection: real time, nothing to replay
    _ctx.update(module=mod, node=f"{head.split('/')[-1]}::{rest}", counter={})
    _reseed(_ctx["node"])
    if mod in URANDOM_MODULES:
        rng = random.Random(zlib.crc32(item.nodeid.encode("utf-8")))
        os.urandom = lambda n: rng.randbytes(n)


@pytest.hookimpl(trylast=True)
def pytest_runtest_teardown(item, nextitem):
    os.urandom = _real_urandom
    _ctx.update(module=None, node=None, counter={})


def pytest_runtest_logreport(report):
    if report.when == "call":
        STATS[report.outcome] = STATS.get(report.outcome, 0) + 1
    elif report.outcome == "failed":
        STATS["failed"] += 1


# -- output -----------------------------------------------------------------------
def _normalise_mono(steps):
    base = None
    for st in steps:
        for v in st.get("mono", []):
            base = v if base is None else base
    for st in steps:
        if "mono" in st:
            st["mono"] = [round(v - base, 2) + 0.0 for v in st["mono"]]


def _dedupe(rows):
    seen, out = set(), []
    for r in rows:
        k = _j(r)
        if k not in seen:
            seen.add(k)
            out.append(r)
    return out


def build_outputs() -> dict:
    """filename -> JSON-ready object."""
    out = {}
    for fam in REG["codec"]:
        cases = []
        for c in REG["codec"][fam]:
            if not c["steps"]:
                continue
            steps = [dict(s) for s in c["steps"]]
            _normalise_mono(steps)
            cases.append({"name": c["name"], "ctor": c["ctor"], "steps": steps})
        out[f"codec_{fam}.json"] = {"cases": cases}
    d = REG["detect"]
    out["detect.json"] = {"gatt": d["gatt"], "classify": d["classify"], "probe": d["probe"]}
    out["engine.json"] = {"traces": [{"name": c["name"], "steps": c["steps"]}
                                     for c in REG["engine"] if c["steps"]]}
    out["usage.json"] = {"traces": [{"name": c["name"], "ctor": c["ctor"], "steps": c["steps"],
                                     "file_after": c["file_after"]}
                                    for c in REG["usage"] if c["steps"]]}
    out["config.json"] = {"coerce": _dedupe(REG["config"]["coerce"]),
                          "load": _dedupe(REG["config"]["load"])}
    return out
