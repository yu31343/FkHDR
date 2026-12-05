#!/usr/bin/env python3
"""Run host regressions without installing or changing an Android device."""

from pathlib import Path
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
SUITES = {
    "hdr-core": [sys.executable, "tests/hdr-core/run.py"],
    "hdr-boundary": ["sh", "tests/hdr-boundary/run.sh"],
    "legacy": [sys.executable, "tests/legacy/run_regressions.py"],
    "player": [sys.executable, "tests/player/run.py"],
}


def main():
    names = sys.argv[1:] or list(SUITES)
    unknown = set(names) - SUITES.keys()
    if unknown:
        raise SystemExit("Unknown suite(s): " + ", ".join(sorted(unknown)))
    failures = []
    for name in names:
        print("\nRunning " + name, flush=True)
        result = subprocess.run(SUITES[name], cwd=ROOT)
        if result.returncode:
            failures.append(name)
    if failures:
        print("\nFailed suites: " + ", ".join(failures), file=sys.stderr)
        return 1
    print("\nAll selected regression suites passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
