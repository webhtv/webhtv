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

GRADLE_VALUE_OPTIONS = {
    "--tests", "-p", "--project-dir", "-b", "--build-file", "-c", "--settings-file",
    "-I", "--init-script", "-P", "--project-prop", "-D", "--system-prop",
    "-x", "--exclude-task", "-g", "--gradle-user-home", "--console", "--warning-mode",
}


def _is_gradle_test_task(token: str) -> bool:
    name = token.rsplit(":", 1)[-1]
    if name == "test":
        return True
    return name.startswith("test") and len(name) > 4 and name[4].isupper() and not name.endswith("Classes")


def gradle_test_filter_error(cmd: list[str]) -> str | None:
    gradle_idx = next((i for i, tok in enumerate(cmd) if pathlib.Path(tok).name in ("gradlew", "gradlew.bat", "gradle")), None)
    if gradle_idx is None:
        return None
    args = cmd[gradle_idx + 1:]
    has_tests_flag = any(tok == "--tests" or tok.startswith("--tests=") for tok in args)
    if not has_tests_flag:
        return None
    unfiltered: list[str] = []
    current_test_task: str | None = None
    current_has_filter = False
    saw_leading_filter = False
    idx = 0
    while idx < len(args):
        tok = args[idx]
        if tok == "--tests" or tok.startswith("--tests="):
            if current_test_task is None:
                saw_leading_filter = True
            else:
                current_has_filter = True
            idx += 2 if tok == "--tests" else 1
            continue
        if tok.startswith("-"):
            idx += 2 if tok in GRADLE_VALUE_OPTIONS else 1
            continue
        if current_test_task is not None and not current_has_filter:
            unfiltered.append(current_test_task)
        if _is_gradle_test_task(tok):
            current_test_task = tok
            current_has_filter = False
        else:
            current_test_task = None
            current_has_filter = False
        idx += 1
    if current_test_task is not None and not current_has_filter:
        unfiltered.append(current_test_task)
    if unfiltered or saw_leading_filter:
        tasks = ", ".join(unfiltered) if unfiltered else "<preceding test task missing>"
        return (
            f"Gradle binds --tests only to the immediately preceding test task; unfiltered task(s): {tasks}. "
            "Repeat --tests after each Gradle test task (e.g. :app:testA --tests Foo :app:testB --tests Foo)."
        )
    return None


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
    filter_error = gradle_test_filter_error(cmd)
    if filter_error:
        print(f"ERROR: {filter_error}", file=sys.stderr)
        return 2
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
