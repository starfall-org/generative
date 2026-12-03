#!/usr/bin/env python3
"""Run the existing toolchain-independent maintenance checks from any directory."""

from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def main() -> int:
    checks = (
        ("Architecture", [sys.executable, "scripts/check_architecture.py"]),
        ("Extensions", [sys.executable, "scripts/check_extensions.py"]),
        ("Script tests", [sys.executable, "-m", "unittest", "discover", "-s", "scripts/tests"]),
        ("Tracked diff whitespace", ["git", "diff", "--check", "HEAD"]),
    )
    failed = []
    for name, command in checks:
        print(f"\n=== {name} ===", flush=True)
        if subprocess.run(command, cwd=ROOT, check=False).returncode:
            failed.append(name)
    if failed:
        print("Failed: " + ", ".join(failed), file=sys.stderr)
        return 1
    print("\nAll static maintenance checks passed. Android lint and tests are separate.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
