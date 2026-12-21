import hashlib
import importlib.util
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
VERIFY = ROOT / "scripts" / "verify_python_runtime.py"
RUNTIME = ROOT / "third_party/python-runtime"
TEMP_ROOT = os.environ.get("WEBHTV_RUNTIME_TEST_TMPDIR")


class PythonRuntimeVerifierTest(unittest.TestCase):
    def test_relro_page_policy_accepts_aligned_full_load_and_absent_relro(self):
        spec = importlib.util.spec_from_file_location("python_runtime_verifier", VERIFY)
        verifier = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(verifier)
        self.assertTrue(verifier.verify_relro_segments([], [], 16384))
        self.assertTrue(verifier.verify_relro_segments(
            [{"vaddr":0x1000,"memsz":0x4000,"flags":"RW"}],
            [{"vaddr":0x2000,"memsz":0x2000}], 0x4000))
        self.assertTrue(verifier.verify_relro_segments(
            [{"vaddr":0x1000,"memsz":0x1300,"flags":"RW"}],
            [{"vaddr":0x1800,"memsz":0x0b00}], 0x4000))

    def test_relro_page_policy_rejects_unaligned_relro_with_writable_tail(self):
        spec = importlib.util.spec_from_file_location("python_runtime_verifier", VERIFY)
        verifier = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(verifier)
        self.assertFalse(verifier.verify_relro_segments(
            [{"vaddr":0x1000,"memsz":0x1800,"flags":"RW"}],
            [{"vaddr":0x1800,"memsz":0x0800}], 0x4000))

    def test_falsified_release_wheel_source_provenance_is_rejected(self):
        mutations = {"manifest_sha256":"0" * 64, "commit":"0" * 40,
                     "url":"https://invalid.example/unknown.whl"}
        for field, value in mutations.items():
            with self.subTest(field=field), tempfile.TemporaryDirectory(dir=TEMP_ROOT) as directory:
                copy = pathlib.Path(directory) / "runtime"
                shutil.copytree(RUNTIME, copy)
                lock_path = copy / "runtime.lock.json"
                lock = json.loads(lock_path.read_text())
                record = lock["wheels"]["cryptography-50.0.2-2-cp310-cp310-android_24_arm64_v8a.whl"]
                record["source"][field] = value
                lock_path.write_text(json.dumps(lock, indent=2) + chr(10))
                result = self.run_verify(copy)
                self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
                self.assertIn("provenance", result.stderr.lower())

    def test_unknown_source_kind_and_release_reclassification_are_rejected(self):
        crypto = "cryptography-50.0.2-2-cp310-cp310-android_24_arm64_v8a.whl"
        pywasm = "pywasm-1.0.8-py3-none-any.whl"
        cases = [
            ("unknown_kind", crypto, lambda sha: {"kind": "custom-mirror", "sha256": sha,
             "url": "https://files.pythonhosted.org/packages/fake/" + crypto}),
            ("reclassify_cryptography_to_pypi", crypto, lambda sha: {"sha256": sha,
             "url": "https://files.pythonhosted.org/packages/fake/" + crypto}),
            ("reclassify_pywasm_to_pypi", pywasm, lambda sha: {"sha256": sha,
             "url": "https://files.pythonhosted.org/packages/fake/" + pywasm}),
            ("reclassify_cryptography_to_chaquopy", crypto, lambda sha: {"kind": "Chaquopy PyPI 13.1",
             "sha256": sha, "url": "https://chaquo.com/pypi-13.1/cryptography/" + crypto}),
            ("reclassify_urllib3_to_chaquopy", "urllib3-2.8.1-py3-none-any.whl",
             lambda sha: {"kind": "Chaquopy PyPI 13.1", "sha256": sha,
             "url": "https://chaquo.com/pypi-13.1/urllib3/urllib3-2.8.1-py3-none-any.whl"}),
        ]
        for case, filename, make_source in cases:
            with self.subTest(case=case), tempfile.TemporaryDirectory(dir=TEMP_ROOT) as directory:
                copy = pathlib.Path(directory) / "runtime"
                shutil.copytree(RUNTIME, copy)
                lock_path = copy / "runtime.lock.json"
                lock = json.loads(lock_path.read_text())
                record = lock["wheels"][filename]
                record["source"] = make_source(record["sha256"])
                lock_path.write_text(json.dumps(lock, indent=2) + chr(10))
                result = self.run_verify(copy)
                self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
                self.assertIn("provenance", result.stderr.lower())

    def test_wheelhouse_size_mismatch_is_rejected(self):
        with tempfile.TemporaryDirectory(dir=TEMP_ROOT) as directory:
            copy = pathlib.Path(directory) / "runtime"
            shutil.copytree(RUNTIME, copy)
            lock_path = copy / "runtime.lock.json"
            lock = json.loads(lock_path.read_text())
            lock["wheelhouses"]["arm64-v8a"]["size"] += 1
            lock_path.write_text(json.dumps(lock, indent=2) + chr(10))
            result = self.run_verify(copy)
        self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("size", result.stderr.lower())

    def test_falsified_selected_runtime_digests_are_rejected(self):
        for field in ("gradle_plugin_sha256", "runtime_sources_sha256", "python_target_sha256"):
            with self.subTest(field=field), tempfile.TemporaryDirectory(dir=TEMP_ROOT) as directory:
                copy = pathlib.Path(directory) / "runtime"
                shutil.copytree(RUNTIME, copy)
                lock_path = copy / "runtime.lock.json"
                lock = json.loads(lock_path.read_text())
                if field == "python_target_sha256":
                    lock["chaquopy"][field] = {abi:"0" * 64 for abi in lock["wheelhouses"]}
                else:
                    lock["chaquopy"][field] = "0" * 64
                lock_path.write_text(json.dumps(lock, indent=2) + chr(10))
                result = self.run_verify(copy)
                self.assertNotEqual(0, result.returncode, result.stdout + result.stderr)
                self.assertIn("provenance", result.stderr.lower())

    def run_verify(self, runtime=RUNTIME):
        return subprocess.run(
            [sys.executable, str(VERIFY), "--root", str(runtime)],
            cwd=ROOT, capture_output=True, text=True, check=False,
        )

    def test_real_lock_and_wheel_closure_passes(self):
        result = self.run_verify()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        report = json.loads(result.stdout)
        self.assertEqual("PYTHON_RUNTIME_PASS", report["status"])
        self.assertIn("numpy", report["packages"]["pywasm"]["requires_dist"])
        self.assertIn("libcrypto_chaquopy.so", report["packages"]["cryptography"]["needed"])

    def test_hash_mismatch_is_rejected(self):
        with tempfile.TemporaryDirectory(dir=TEMP_ROOT) as directory:
            copy = pathlib.Path(directory) / "runtime"
            shutil.copytree(RUNTIME, copy)
            lock_path = copy / "runtime.lock.json"
            lock = json.loads(lock_path.read_text())
            lock["wheelhouses"]["arm64-v8a"]["sha256"] = "0" * 64
            lock_path.write_text(json.dumps(lock, indent=2) + chr(10))
            result = self.run_verify(copy)
        self.assertNotEqual(0, result.returncode)
        self.assertIn("SHA-256", result.stderr)

    def test_missing_numpy_is_rejected_even_after_archive_hash_is_updated(self):
        with tempfile.TemporaryDirectory(dir=TEMP_ROOT) as directory:
            copy = pathlib.Path(directory) / "runtime"
            shutil.copytree(RUNTIME, copy)
            lock_path = copy / "runtime.lock.json"
            lock = json.loads(lock_path.read_text())
            record = lock["wheelhouses"]["arm64-v8a"]
            archive = copy / record["file"]
            with zipfile.ZipFile(archive) as original:
                contents = {name: original.read(name) for name in original.namelist() if not name.startswith("numpy-")}
            with zipfile.ZipFile(archive, "w") as replacement:
                for name, data in contents.items():
                    replacement.writestr(name, data)
            record["sha256"] = hashlib.sha256(archive.read_bytes()).hexdigest()
            record["size"] = archive.stat().st_size
            lock_path.write_text(json.dumps(lock, indent=2) + chr(10))
            result = self.run_verify(copy)
        self.assertNotEqual(0, result.returncode)
        self.assertIn("numpy", result.stderr.lower())


if __name__ == "__main__":
    unittest.main()
