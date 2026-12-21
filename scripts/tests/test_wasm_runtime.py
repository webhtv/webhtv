from pathlib import Path
import importlib.util
import json
import shutil
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
ADAPTED_JAVA_DIR = Path("catvod/src/main/java/com/github/catvod/wasm")
spec = importlib.util.spec_from_file_location("wasm_verifier", ROOT / "scripts/verify_wasm_runtime.py")
verifier = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verifier)

class WasmPublicationTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory(prefix="wasm-publication-")
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        shutil.copytree(ROOT / "third_party/wasm", self.root / "third_party/wasm")
        shutil.copytree(ROOT / ADAPTED_JAVA_DIR, self.root / ADAPTED_JAVA_DIR)

    def test_current_runtime_has_expected_interpreter_api_and_no_native_code(self):
        result = verifier.verify(self.root)
        self.assertEqual("6bc7cf8bb6c1a8284d8346c32ea32a15c526d096", result["source_commit"])
        self.assertGreater(result["classes"], 100)
        self.assertEqual(8, result["adapted_java_files"])
        lock = json.loads((self.root / "third_party/wasm/lock.json").read_text())
        self.assertNotIn("upstream_java_sha256", lock)
        self.assertIn("upstream_java_reference_sha256_manual", lock)
        self.assertEqual(8, len(lock["adapted_java_sha256"]))

    def test_changed_jar_is_rejected_before_loading(self):
        jar = self.root / "third_party/wasm/chicory-runtime-android.jar"
        jar.write_bytes(jar.read_bytes() + b"tampered")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            verifier.verify(self.root)

    def test_missing_license_is_rejected(self):
        (self.root / "third_party/wasm/LICENSE-Chicory.txt").unlink()
        with self.assertRaisesRegex(ValueError, "license"):
            verifier.verify(self.root)

    def test_forged_jar_cannot_claim_matching_api_without_interpreter(self):
        jar = self.root / "third_party/wasm/chicory-runtime-android.jar"
        with zipfile.ZipFile(jar,"w") as archive:
            archive.writestr("META-INF/MANIFEST.MF","Manifest-Version: 1.0\nChicory-Source: 6bc7cf8bb6c1a8284d8346c32ea32a15c526d096\n")
        lock_path = self.root / "third_party/wasm/lock.json"
        lock = json.loads(lock_path.read_text())
        lock["artifact"]["sha256"] = verifier.sha256(jar.read_bytes())
        lock["artifact"]["bytes"] = jar.stat().st_size
        lock_path.write_text(json.dumps(lock))
        with self.assertRaisesRegex(ValueError,"API"):
            verifier.verify(self.root)

    def test_tampered_adapted_java_source_is_rejected(self):
        runtime_java = self.root / ADAPTED_JAVA_DIR / "WasmRuntime.java"
        runtime_java.write_text(runtime_java.read_text() + "\n// tamper\n")
        with self.assertRaisesRegex(ValueError, "adapted Java"):
            verifier.verify(self.root)

    def test_missing_or_unlisted_adapted_java_source_is_rejected(self):
        missing = self.root / ADAPTED_JAVA_DIR / "WasmValues.java"
        original = missing.read_bytes()
        missing.unlink()
        with self.assertRaisesRegex(ValueError, "adapted Java"):
            verifier.verify(self.root)
        missing.write_bytes(original)
        extra = self.root / ADAPTED_JAVA_DIR / "UnexpectedWasmHelper.java"
        extra.write_text("package com.github.catvod.wasm; class UnexpectedWasmHelper {}\n")
        with self.assertRaisesRegex(ValueError, "adapted Java"):
            verifier.verify(self.root)
        extra.unlink()
        lock_path = self.root / "third_party/wasm/lock.json"
        lock = json.loads(lock_path.read_text())
        lock["adapted_java_sha256"].pop("WasmValues.java", None)
        lock_path.write_text(json.dumps(lock))
        with self.assertRaisesRegex(ValueError, "adapted Java"):
            verifier.verify(self.root)

if __name__ == "__main__":
    unittest.main()
