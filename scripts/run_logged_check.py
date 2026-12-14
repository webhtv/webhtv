#!/usr/bin/env python3
"""Run a check directly, keep its full log and report failures before cleanup status."""

from __future__ import annotations

import argparse
from collections import deque
import pathlib
import re
import subprocess
import sys

INSTRUMENT_FAILURES = (
    "FAILURES!!!", "INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED",
    "Process crashed", "shortMsg=", "SHORT MSG=",
)


def instrument_error(log_path: pathlib.Path) -> str | None:
    count = None
    with log_path.open(encoding="utf-8", errors="replace") as log:
        for line in log:
            for marker in INSTRUMENT_FAILURES:
                if marker in line:
                    return f"instrumentation failed ({marker})"
            match = re.fullmatch(r"OK \(([0-9]+) tests?\)", line.strip())
            if match:
                if count is not None:
                    return "multiple instrumentation summaries"
                count = int(match[1])
    if count is None:
        return "missing instrumentation summary OK (N tests)"
    if count == 0:
        return "instrumentation executed 0 tests"
    return None


def run_logged(cmd: list[str], log_path: pathlib.Path, *, mode: str = "generic",
               tail: int = 30, cleanup: list[str] | None = None) -> int:
    cleanup_rc = 0
    try:
        log_path.parent.mkdir(parents=True, exist_ok=True)
        with log_path.open("wb") as log:
            rc = subprocess.run(cmd, stdout=log, stderr=subprocess.STDOUT).returncode
        if tail:
            with log_path.open(encoding="utf-8", errors="replace") as log:
                sys.stdout.writelines(deque(log, maxlen=tail))
        if rc == 0 and mode == "instrument":
            error = instrument_error(log_path)
            if error:
                print(f"ERROR: {error} (full log: {log_path})", file=sys.stderr)
                rc = 1
    except OSError as error:
        print(f"ERROR: could not run or log check: {error}", file=sys.stderr)
        rc = 1
    finally:
        if cleanup:
            try:
                cleanup_rc = subprocess.run(cleanup, stdout=sys.stderr).returncode
                if cleanup_rc:
                    print(f"ERROR: cleanup exited with {cleanup_rc}", file=sys.stderr)
            except OSError as error:
                print(f"ERROR: cleanup could not run: {error}", file=sys.stderr)
                cleanup_rc = 1
    return rc or cleanup_rc


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--log", required=True, type=pathlib.Path, help="Full combined command output")
    parser.add_argument("--mode", choices=("generic", "instrument"), default="generic")
    parser.add_argument("--tail", type=int, default=30, help="Last lines to display (0 for none)")
    parser.add_argument("--cleanup", nargs=argparse.REMAINDER, help="Cleanup command before the -- separator")
    parser.add_argument("cmd", nargs=argparse.REMAINDER, help="Command to execute after --")
    args = parser.parse_args(argv)
    if args.tail < 0:
        parser.error("--tail must be nonnegative")
    if args.cleanup == []:
        parser.error("missing cleanup command")
    if args.cmd[:1] != ["--"] or len(args.cmd) < 2:
        parser.error("missing command after --")
    return run_logged(args.cmd[1:], args.log, mode=args.mode, tail=args.tail, cleanup=args.cleanup)


if __name__ == "__main__":
    raise SystemExit(main())
