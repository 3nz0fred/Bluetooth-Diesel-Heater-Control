"""Do the two apps still agree? Fails when a shared sample no longer matches what the Windows app's code gives.

    python android/tools/check_shared.py        (from the folder of the Windows app; this repo is its android/ folder)

It makes every shared sample again and compares it with the committed one. After a change to the Windows app that is
meant, run it once, bring the Kotlin side in line until its tests pass, and commit the new samples.
"""
import shutil
import subprocess
import sys
from pathlib import Path

ANDROID = Path(__file__).resolve().parent.parent
ROOT = ANDROID.parent
TESTS = "core/src/test/resources"
SAMPLES = [TESTS, "app/src/main/assets", "app/src/androidTest/resources/heaters.json"]


def main() -> int:
    for cmd, cwd in (([sys.executable, "tools/gen_vectors.py"], ANDROID),
                     ([sys.executable, "-B", "tools/gen_export_golden.py"], ANDROID),
                     (["node", "tools/gen_looks.js"], ANDROID),
                     ([sys.executable, "-B", "android/tools/gen_heaters.py"], ROOT)):
        print("$", *map(str, cmd[1:]), flush=True)
        subprocess.run(cmd, cwd=cwd, check=True)
    for name in ("support-report.json", "support-report.txt"):
        if (ROOT / "tests/fixtures" / name).exists():          # from 3.4 on
            shutil.copyfile(ROOT / "tests/fixtures" / name, ANDROID / TESTS / "support" / name)
    changed = subprocess.run(["git", "-c", "core.safecrlf=false", "diff", "--stat", "HEAD", "--", *SAMPLES],
                             cwd=ANDROID, check=True, capture_output=True, text=True).stdout
    new = subprocess.run(["git", "ls-files", "--others", "--exclude-standard", "--", *SAMPLES],
                         cwd=ANDROID, check=True, capture_output=True, text=True).stdout
    if changed or new:
        print("The apps no longer agree. These samples differ from the committed ones:\n" + changed + new)
        for name in subprocess.run(["git", "diff", "--name-only", "HEAD", "--", *SAMPLES],
                                   cwd=ANDROID, check=True, capture_output=True, text=True).stdout.split():
            old = subprocess.run(["git", "show", f"HEAD:{name}"], cwd=ANDROID, check=True, capture_output=True).stdout.replace(b"\r\n", b"\n")
            now = (ANDROID / name).read_bytes().replace(b"\r\n", b"\n") if (ANDROID / name).exists() else b""
            at = next((i for i, (a, b) in enumerate(zip(old, now)) if a != b), min(len(old), len(now)))
            for label, text in (("committed", old), ("now", now)):
                print(f"{name}, {label}: ...{text[max(0, at - 200):at + 100].decode('utf-8', 'replace')}")
        return 1
    print("The apps agree: every shared sample is unchanged.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
