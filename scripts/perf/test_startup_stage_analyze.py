#!/usr/bin/env python3
"""Offline contract tests; fixtures contain no device or user configuration."""

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("startup_stage_analyze.py")
SPANS = (
    "app.on_create", "home.on_create", "home.inflate", "home.init_view",
    "background.total", "background.server", "background.proxy",
    "background.sync", "background.remote", "background.nsd", "background.lab",
    "remote.reload_call", "remote.reload_body",
)
MARKER = "home.after_predraw"


def record(stage="app.on_create", pid=101, start=100000, end=200000,
           duration=100, kind="span", thread="main", outcome="ok"):
    return (f"startup-perf-v1 pid={pid} kind={kind} stage={stage} "
            f"start_ns={start} end_ns={end} duration_us={duration} "
            f"thread={thread} outcome={outcome}")


def complete_run(pid=101, duration=100):
    rows = [record(stage=stage, pid=pid, end=100000 + duration * 1000,
                   duration=duration) for stage in SPANS]
    rows.append(record(stage=MARKER, pid=pid, start=300000, end=300000,
                       duration=0, kind="marker"))
    return "\n".join(rows) + "\n"


class StartupStageAnalyzeTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix="startup-analyze-test-")
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)

    def command(self, paths, *options):
        return subprocess.run([sys.executable, "-B", str(SCRIPT), *map(str, paths),
                               *options], capture_output=True, text=True,
                              encoding="utf-8", timeout=10)

    def analyze(self, *logs):
        paths = []
        for index, log in enumerate(logs, 1):
            path = self.root / f"run{index}.log"
            path.write_text(log, encoding="utf-8")
            paths.append(path)
        process = self.command(paths)
        self.assertTrue(process.stdout.strip(), process.stderr)
        return process, json.loads(process.stdout)

    def test_three_files_produce_correct_deterministic_statistics(self):
        process, result = self.analyze(complete_run(11, 90), complete_run(22, 10),
                                       complete_run(33, 50))
        self.assertEqual(process.returncode, 0, process.stderr)
        self.assertEqual(result["status"], "ok")
        self.assertEqual(result["run_count"], 3)
        self.assertEqual(result["summary"]["spans"]["app.on_create"]["stats"],
                         {"count": 3, "min_us": 10, "median_us": 50, "max_us": 90})
        samples = result["summary"]["spans"]["app.on_create"]["samples"]
        self.assertEqual([(s["run"], s["pid"], s["duration_us"]) for s in samples],
                         [(1, 11, 90), (2, 22, 10), (3, 33, 50)])
        paths = [self.root / f"run{i}.log" for i in (1, 2, 3)]
        self.assertEqual(process.stdout, self.command(paths).stdout)
        self.assertEqual(result["summary"]["markers"][MARKER]["count"], 3)
        self.assertIn("physical presentation", " ".join(result["measurement_notes"]))
        self.assertNotIn("total_us", result["summary"])

    def test_prefixes_multiple_pids_and_duplicate_stages_are_not_merged(self):
        prefixed = "\n".join("11-29 22:00:00.001 101 101 I startup: " + line
                             for line in complete_run().splitlines())
        extra = record(pid=101, duration=101, end=201999)
        process, result = self.analyze(prefixed + "\n" + extra + "\n" +
                                       complete_run(202, 500))
        self.assertEqual(process.returncode, 0)
        groups = result["runs"][0]["processes"]
        self.assertEqual([p["pid"] for p in groups], [101, 202])
        self.assertEqual(groups[0]["spans"]["app.on_create"]["stats"],
                         {"count": 2, "min_us": 100, "median_us": 100.5, "max_us": 101})
        self.assertEqual(groups[1]["spans"]["app.on_create"]["stats"]["count"], 1)
        self.assertEqual(result["summary"]["spans"]["app.on_create"]["stats"]["count"], 3)

    def test_duplicate_markers_are_preserved_not_treated_as_spans(self):
        marker = record(stage=MARKER, kind="marker", start=400000, end=400000, duration=0)
        _, result = self.analyze(complete_run() + marker + "\n")
        group = result["runs"][0]["processes"][0]
        self.assertEqual(group["markers"][MARKER]["count"], 2)
        self.assertEqual([s["start_ns"] for s in group["markers"][MARKER]["samples"]],
                         [300000, 400000])
        self.assertNotIn(MARKER, group["spans"])

    def test_missing_stages_do_not_become_zero_duration(self):
        process, result = self.analyze(record() + "\n")
        self.assertEqual(process.returncode, 1)
        group = result["runs"][0]["processes"][0]
        self.assertEqual(group["status"], "missing")
        self.assertIn("home.inflate", group["missing"])
        self.assertIn(MARKER, group["missing"])
        self.assertEqual(group["spans"]["home.inflate"]["stats"],
                         {"count": 0, "min_us": None, "median_us": None, "max_us": None})
        self.assertEqual(result["runs"][0]["invalid_count"], 0)

    def test_empty_and_unrelated_logs_report_missing_process(self):
        process, result = self.analyze("", "I unrelated: hello\n")
        self.assertEqual(process.returncode, 1)
        for run in result["runs"]:
            self.assertEqual(run["status"], "missing")
            self.assertEqual(run["processes"], [])
            self.assertIn("app.on_create", run["missing"])
            self.assertEqual(run["invalid_count"], 0)

    def test_numeric_contract_rejects_negative_overflow_and_bad_values(self):
        cases = {
            "negative_pid": record(pid=-1), "zero_pid": record(pid=0),
            "bad_pid": record(pid="x"), "pid_overflow": record(pid=2147483648),
            "negative_start": record(start=-1), "negative_end": record(end=-1),
            "negative_duration": record(duration=-1),
            "not_decimal": record(duration="1.0"), "plus_sign": record(duration="+100"),
            "overflow": record(end=9223372036854775808),
            "unicode_digit": record(duration="１００"), "nan": record(duration="NaN"),
        }
        for name, line in cases.items():
            with self.subTest(name=name):
                process, result = self.analyze(line + "\n")
                self.assertEqual(process.returncode, 1)
                self.assertEqual(result["runs"][0]["invalid_count"], 1)
                self.assertEqual(result["summary"]["spans"]["app.on_create"]["stats"]["count"], 0)

    def test_clock_and_duration_validation(self):
        cases = [record(start=200000, end=100000), record(duration=99),
                 record(stage=MARKER, kind="marker", duration=0),
                 record(stage=MARKER, kind="marker", start=100000, end=100000, duration=1)]
        for line in cases:
            with self.subTest(line=line):
                _, result = self.analyze(line + "\n")
                self.assertEqual(result["runs"][0]["invalid_count"], 1)
                self.assertEqual(result["runs"][0]["valid_count"], 0)

    def test_fixed_fields_stage_kind_thread_and_outcome_are_validated(self):
        base = record()
        cases = [record(stage="unknown"), record(kind="marker"), record(kind="other"),
                 record(stage=MARKER), record(thread="user-thread"), record(outcome="bad"),
                 base + " url=private", base + " pid=101", base.replace(" thread=main", ""),
                 base.replace("pid=101", "pid:101"), base + " trailing"]
        for line in cases:
            with self.subTest(line=line):
                _, result = self.analyze(line + "\n")
                self.assertEqual(result["runs"][0]["invalid_count"], 1)
                self.assertEqual(result["runs"][0]["valid_count"], 0)

    def test_error_outcome_is_a_valid_measured_span(self):
        _, result = self.analyze(record(outcome="error", thread="background") + "\n")
        sample = result["runs"][0]["processes"][0]["spans"]["app.on_create"]["samples"][0]
        self.assertEqual(sample["outcome"], "error")
        self.assertEqual(sample["thread"], "background")
        self.assertEqual(result["runs"][0]["invalid_count"], 0)

    def test_unknown_versions_and_truncated_records_are_invalid(self):
        lines = [record().replace("startup-perf-v1", "startup-perf-v2"),
                 record().replace("startup-perf-v1", "startup-perf-v10"),
                 "startup-perf-v1 pid=101 kind=span stage=home.inflate", "startup-perf-v1"]
        _, result = self.analyze("\n".join(lines))
        run = result["runs"][0]
        self.assertEqual(run["invalid_count"], 4)
        self.assertEqual(run["valid_count"], 0)
        self.assertEqual(run["invalid"][0]["code"], "unsupported_version")
        self.assertEqual(run["invalid"][1]["code"], "unsupported_version")

    def test_whole_record_without_final_newline_is_not_truncation(self):
        _, result = self.analyze(complete_run().rstrip("\n"))
        self.assertEqual(result["status"], "ok")

    def test_invalid_record_with_known_pid_does_not_hide_missing_stage(self):
        _, result = self.analyze(record(stage="home.inflate", duration=-1) + "\n")
        group = result["runs"][0]["processes"][0]
        self.assertEqual(group["pid"], 101)
        self.assertEqual(group["status"], "invalid")
        self.assertIn("home.inflate", group["missing"])
        self.assertEqual(group["spans"]["home.inflate"]["stats"]["count"], 0)

    def test_pid_reused_in_separate_files_stays_in_separate_runs(self):
        _, result = self.analyze(record(duration=10, end=110000) + "\n",
                                record(duration=30, end=130000) + "\n")
        samples = result["summary"]["spans"]["app.on_create"]["samples"]
        self.assertEqual([(s["run"], s["pid"]) for s in samples], [(1, 101), (2, 101)])
        self.assertEqual(len(result["runs"]), 2)
        self.assertEqual(result["summary"]["spans"]["app.on_create"]["stats"]["median_us"], 20)

    def test_error_diagnostics_are_bounded_and_do_not_echo_raw_content(self):
        bad = record(duration="PRIVATE_CONFIG")
        _, result = self.analyze((bad + "\n") * 130)
        run = result["runs"][0]
        self.assertEqual(run["invalid_count"], 130)
        self.assertLessEqual(len(run["invalid"]), 100)
        self.assertEqual(run["invalid_omitted"], 130 - len(run["invalid"]))
        self.assertNotIn("PRIVATE_CONFIG", json.dumps(result))

    def test_oversize_line_is_rejected_and_next_record_survives(self):
        _, result = self.analyze(record() + " secret=" + "X" * 20000 + "\n" + complete_run())
        run = result["runs"][0]
        self.assertEqual(run["invalid_count"], 1)
        self.assertEqual(run["invalid"][0]["code"], "line_too_long")
        self.assertEqual(run["valid_count"], 14)
        self.assertNotIn("XXXXX", json.dumps(result))

    def test_oversized_unrelated_log_line_is_not_an_invalid_record(self):
        process, result = self.analyze("I unrelated: " + "X" * 20000 + "\n" + complete_run())
        self.assertEqual(result["runs"][0]["invalid_count"], 0)
        self.assertEqual(result["runs"][0]["valid_count"], 14)
        self.assertEqual(process.returncode, 0)

    def test_unreadable_input_still_produces_json_and_failure_exit(self):
        process = self.command([self.root / "does-not-exist.log"])
        self.assertTrue(process.stdout.strip(), process.stderr)
        result = json.loads(process.stdout)
        self.assertEqual(process.returncode, 1)
        self.assertEqual(result["runs"][0]["invalid"][0]["code"], "input_error")

    def test_cli_out_writes_same_machine_readable_document(self):
        source = self.root / "sample.log"
        source.write_text(complete_run(), encoding="utf-8")
        output = self.root / "summary.json"
        process = self.command([source], "--out", str(output))
        self.assertEqual(process.returncode, 0, process.stderr)
        self.assertEqual(process.stdout, "")
        self.assertEqual(json.loads(output.read_text(encoding="utf-8"))["status"], "ok")

    def test_explicit_files_do_not_implicitly_include_nearby_warm_run(self):
        (self.root / "warm.log").write_text(complete_run(909, 9999), encoding="utf-8")
        _, result = self.analyze(complete_run(101, 10), complete_run(202, 20), complete_run(303, 30))
        self.assertEqual(result["run_count"], 3)
        self.assertEqual(result["summary"]["spans"]["app.on_create"]["stats"]["max_us"], 30)


if __name__ == "__main__":
    unittest.main()
