#!/usr/bin/env python3
"""Analyze frozen startup-perf-v1 records, not startup performance improvements.

Each positional file is one independently captured run. Only those files are read:
    python scripts/perf/startup_stage_analyze.py run1.log run2.log run3.log --out summary.json

JSON schema startup-stage-analysis-v1:
  runs[]: run (1-based input order), source, status, invalid_count, invalid[],
    invalid_omitted, missing[], processes[] (pid, status, missing, spans, markers).
  spans[stage]: stats {count, min_us, median_us, max_us}, samples[].
  markers[stage]: count, samples[]; timestamps are observations, not durations.
  summary: same stage maps across all runs, with run/pid on every sample.
Empty statistics use null, never a fabricated zero. Count means valid records,
not launches: repeated stages and markers are retained, not deduplicated. Invalid
records never contribute timing samples. Each PID is kept separate within a run;
no launch boundaries or main process are guessed from repeated spans or PIDs.
Exit 0: complete valid evidence; 1: missing/invalid evidence; 2: CLI/output error.
"""

import argparse
import json
from pathlib import Path
import re
import statistics
import sys


SCHEMA = "startup-stage-analysis-v1"
PROTOCOL = "startup-perf-v1"
SPAN_STAGES = (
    "app.on_create", "home.on_create", "home.inflate", "home.init_view",
    "background.total", "background.server", "background.proxy",
    "background.sync", "background.remote", "background.nsd", "background.lab",
    "remote.reload_call", "remote.reload_body",
)
MARKER_STAGE = "home.after_predraw"
STAGES = SPAN_STAGES + (MARKER_STAGE,)
FIELDS = frozenset(("pid", "kind", "stage", "start_ns", "end_ns", "duration_us",
                    "thread", "outcome"))
NUMERIC_FIELDS = ("pid", "start_ns", "end_ns", "duration_us")
MAX_LINE_CHARS = 16384
MAX_INVALID_DETAILS = 100
MAX_LONG = (1 << 63) - 1
MAX_PID = (1 << 31) - 1
VERSION = re.compile(r"(?<![\w-])startup-perf-[^\s]*")
DECIMAL = re.compile(r"[0-9]{1,19}\Z")
MEASUREMENT_NOTES = [
    "Each explicitly supplied file is one independently captured run; PIDs are not merged into a launch.",
    "Counts describe valid records, not launches. Repeated spans and markers remain separate observations.",
    "Cross-run statistics pool valid records with run/PID provenance; repetitions can weight the median.",
    "Missing stages are unobserved, not zero or proof of a runtime fault; conditional paths may omit stages.",
    "Durations use monotonic elapsed time, not CPU time. Nested spans are never summed.",
    "home.after_predraw is an observation marker, not proof of physical presentation, TTID or TTFD.",
    "Instrumentation perturbs timing. Compare only the same instrumented build and controlled conditions.",
    "No bottleneck or optimization benefit is inferred; emulator/debug data cannot prove low-end device gains.",
]


def decimal(value, maximum=MAX_LONG, minimum=0):
    if not DECIMAL.fullmatch(value):
        return None
    number = int(value)
    return number if minimum <= number <= maximum else None


def parse_record(line):
    """Return (record, issue); neither is set for unrelated log lines."""
    match = VERSION.search(line)
    if match is None:
        return None, None
    if match.group() != PROTOCOL:
        return None, {"code": "unsupported_version"}
    tokens = line[match.end():].split()
    values = {}
    malformed = False
    duplicates = set()
    for token in tokens:
        key, separator, value = token.partition("=")
        if not separator or not value:
            malformed = True
        if key in values:
            duplicates.add(key)
        values[key] = value
    pid = decimal(values.get("pid", ""), MAX_PID, 1) if "pid" not in duplicates else None
    issue = {"code": "invalid_fields"}
    if pid is not None:
        issue["pid"] = pid
    if malformed or duplicates or values.keys() != FIELDS:
        return None, issue
    for field in NUMERIC_FIELDS:
        number = decimal(values[field], MAX_PID if field == "pid" else MAX_LONG,
                         1 if field == "pid" else 0)
        if number is None:
            return None, dict(issue, code="invalid_number", field=field)
        values[field] = number
    stage = values["stage"]
    if stage not in STAGES:
        return None, dict(issue, code="invalid_stage")
    expected_kind = "marker" if stage == MARKER_STAGE else "span"
    if values["kind"] != expected_kind:
        return None, dict(issue, code="invalid_kind")
    if values["thread"] not in ("main", "background"):
        return None, dict(issue, code="invalid_thread")
    if values["outcome"] not in ("ok", "error"):
        return None, dict(issue, code="invalid_outcome")
    start, end, duration = values["start_ns"], values["end_ns"], values["duration_us"]
    if end < start:
        return None, dict(issue, code="reversed_clock")
    if duration != (end - start) // 1000:
        return None, dict(issue, code="duration_mismatch")
    if expected_kind == "marker" and (start != end or duration != 0):
        return None, dict(issue, code="invalid_marker")
    return values, None


def bounded_lines(stream):
    """Bound per-line memory, draining oversized lines before the next record."""
    line_number = 0
    while True:
        line = stream.readline(MAX_LINE_CHARS + 1)
        if not line:
            return
        line_number += 1
        oversized = len(line) > MAX_LINE_CHARS
        if oversized:
            tail = line
            while tail and not tail.endswith("\n"):
                tail = stream.readline(MAX_LINE_CHARS + 1)
        yield line_number, line, oversized


def stats(samples):
    values = [sample["duration_us"] for sample in samples]
    return {"count": len(values), "min_us": min(values) if values else None,
            "median_us": statistics.median(values) if values else None,
            "max_us": max(values) if values else None}


def stage_maps(records):
    spans = {}
    for stage in SPAN_STAGES:
        samples = [sample for sample in records if sample["stage"] == stage]
        spans[stage] = {"stats": stats(samples), "samples": samples}
    markers = [sample for sample in records if sample["stage"] == MARKER_STAGE]
    return spans, {MARKER_STAGE: {"count": len(markers), "samples": markers}}


def evidence_status(invalid_count, missing):
    return "invalid" if invalid_count else "missing" if missing else "ok"


def analyze_run(path, run_number):
    result = {"run": run_number, "source": str(path), "status": "missing",
              "valid_count": 0, "invalid_count": 0, "invalid": [],
              "invalid_omitted": 0, "missing": [], "processes": []}
    groups = {}

    def group(pid):
        return groups.setdefault(pid, {"records": [], "invalid_count": 0})

    def invalid(issue, line_number=None):
        result["invalid_count"] += 1
        if line_number is not None:
            issue["line"] = line_number
        if "pid" in issue:
            group(issue["pid"])["invalid_count"] += 1
        if len(result["invalid"]) < MAX_INVALID_DETAILS:
            result["invalid"].append(issue)
        else:
            result["invalid_omitted"] += 1

    try:
        with Path(path).open(encoding="utf-8-sig", errors="replace") as stream:
            for line_number, line, oversized in bounded_lines(stream):
                if oversized:
                    if VERSION.search(line):
                        invalid({"code": "line_too_long"}, line_number)
                    continue
                record, issue = parse_record(line)
                if issue is not None:
                    invalid(issue, line_number)
                elif record is not None:
                    record["line"] = line_number
                    record["run"] = run_number
                    group(record["pid"])["records"].append(record)
                    result["valid_count"] += 1
    except OSError:
        invalid({"code": "input_error"})

    missing_stages = set(STAGES) if not groups else set()
    for pid, data in sorted(groups.items()):
        observed = {sample["stage"] for sample in data["records"]}
        missing = [stage for stage in STAGES if stage not in observed]
        missing_stages.update(missing)
        spans, markers = stage_maps(data["records"])
        result["processes"].append({
            "pid": pid, "status": evidence_status(data["invalid_count"], missing),
            "invalid_count": data["invalid_count"], "missing": missing,
            "spans": spans, "markers": markers,
        })
    result["missing"] = [stage for stage in STAGES if stage in missing_stages]
    result["status"] = evidence_status(result["invalid_count"], result["missing"])
    return result


def analyze(paths):
    runs = [analyze_run(path, index) for index, path in enumerate(paths, 1)]
    records = []
    for run in runs:
        samples = []
        for process in run["processes"]:
            for span in process["spans"].values():
                samples.extend(span["samples"])
            for marker in process["markers"].values():
                samples.extend(marker["samples"])
        records.extend(sorted(samples, key=lambda sample: sample["line"]))
    spans, markers = stage_maps(records)
    invalid_count = sum(run["invalid_count"] for run in runs)
    return {
        "schema": SCHEMA, "protocol": PROTOCOL,
        "status": evidence_status(invalid_count, not runs or any(run["missing"] for run in runs)),
        "run_count": len(runs), "invalid_count": invalid_count,
        "measurement_notes": MEASUREMENT_NOTES, "runs": runs,
        "summary": {"sample_unit": "valid_record", "spans": spans, "markers": markers},
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("logs", nargs="+", help="one explicit log file per independently captured run")
    parser.add_argument("--out", type=Path, help="write JSON to this file instead of stdout")
    args = parser.parse_args(argv)
    if args.out and args.out.resolve() in {Path(path).resolve() for path in args.logs}:
        parser.error("--out must not overwrite an input log")
    result = analyze(args.logs)
    payload = json.dumps(result, ensure_ascii=True, indent=2, sort_keys=True, allow_nan=False) + "\n"
    if args.out:
        try:
            args.out.write_text(payload, encoding="utf-8")
        except OSError:
            print("startup_stage_analyze: cannot write JSON output", file=sys.stderr)
            return 2
    else:
        sys.stdout.write(payload)
    return 0 if result["status"] == "ok" else 1


if __name__ == "__main__":
    sys.exit(main())
