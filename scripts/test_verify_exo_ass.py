#!/usr/bin/env python3
"""Exercise release checks against the shipped ARM libraries and deliberately broken APKs."""
import io
import json
from pathlib import Path
import shutil
import struct
import tempfile
import unittest
from unittest import mock
import zipfile

import verify_exo_ass as verifier
from verify_exo_ass import ABI_ELF, NATIVE, digest, verify_apk, verify_elf


class AssPublicationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data = {abi: (NATIVE / "prebuilt" / abi / "libexo_ass.so").read_bytes() for abi in ABI_ELF}
        cls.native = {abi: {"sha256": digest(data)} for abi, data in cls.data.items()}

    def apk(self, entries, compression=zipfile.ZIP_DEFLATED):
        directory = tempfile.TemporaryDirectory(prefix="exo-ass-apk-")
        self.addCleanup(directory.cleanup)
        path = Path(directory.name) / "test.apk"
        with zipfile.ZipFile(path, "w", compression=compression) as archive:
            for name, data in entries.items():
                archive.writestr(name, data)
        return path

    def test_real_elf32_and_elf64(self):
        for abi, data in self.data.items():
            with self.subTest(abi=abi):
                result = verify_elf(data, abi)
                self.assertEqual(ABI_ELF[abi][1], result["machine"])
                self.assertEqual(24, result["api"])
                self.assertTrue(result["load_alignment"])

    def test_swapped_abi_rejected(self):
        for abi, other in [("arm64-v8a", "armeabi-v7a"), ("armeabi-v7a", "arm64-v8a")]:
            with self.subTest(abi=abi), self.assertRaisesRegex(ValueError, "architecture mismatch"):
                verify_elf(self.data[other], abi)

    def test_truncated_program_headers_rejected(self):
        for abi, data in self.data.items():
            with self.subTest(abi=abi), self.assertRaisesRegex(ValueError, "program headers"):
                verify_elf(data[:64], abi)

    def test_load_alignment_and_writable_code_rejected(self):
        for abi, data in self.data.items():
            is64 = data[4] == 2
            phoff = struct.unpack_from("<Q" if is64 else "<I", data, 32 if is64 else 28)[0]
            phsize, phnum = struct.unpack_from("<HH", data, 54 if is64 else 42)
            load = next(phoff + i * phsize for i in range(phnum)
                        if struct.unpack_from("<I", data, phoff + i * phsize)[0] == 1)
            broken = bytearray(data)
            struct.pack_into("<Q" if is64 else "<I", broken, load + (48 if is64 else 28), 4096)
            with self.subTest(abi=abi, fault="alignment"), self.assertRaisesRegex(ValueError, "LOAD alignment"):
                verify_elf(broken, abi)
            broken = bytearray(data)
            struct.pack_into("<I", broken, load + (4 if is64 else 24), 7)
            with self.subTest(abi=abi, fault="writable code"), self.assertRaisesRegex(ValueError, "Writable executable"):
                verify_elf(broken, abi)

    def test_android_api_mismatch_rejected(self):
        for abi, data in self.data.items():
            with self.subTest(abi=abi), self.assertRaisesRegex(ValueError, "API 23 Android note"):
                verify_elf(data, abi, api=23)

    def test_regular_single_and_multi_abi_apks(self):
        for abis in [(abi,) for abi in self.data] + [tuple(self.data)]:
            with self.subTest(abis=abis):
                entries = {"lib/" + abi + "/libexo_ass.so": self.data[abi] for abi in abis}
                result = verify_apk(self.apk(entries), self.native)
                self.assertEqual(set(abis), set(result["libraries"]))

    def test_missing_ass_rejected(self):
        for abi in self.data:
            with self.subTest(abi=abi), self.assertRaisesRegex(ValueError, "missing ASS"):
                verify_apk(self.apk({"lib/" + abi + "/libplayer.so": b"other native library"}), self.native)

    def test_mixed_abi_package_rejected(self):
        entries = {"lib/arm64-v8a/libplayer.so": b"other native library",
                   "lib/armeabi-v7a/libexo_ass.so": self.data["armeabi-v7a"]}
        with self.assertRaisesRegex(ValueError, "mixes ABI"):
            verify_apk(self.apk(entries), self.native)

    def test_stale_or_wrong_library_rejected(self):
        for abi, other in [("arm64-v8a", "armeabi-v7a"), ("armeabi-v7a", "arm64-v8a")]:
            for payload in [self.data[abi] + b"stale", self.data[other]]:
                with self.subTest(abi=abi), self.assertRaisesRegex(ValueError, "stale or wrong-ABI"):
                    verify_apk(self.apk({"lib/" + abi + "/libexo_ass.so": payload}), self.native)

    def test_uncompressed_zip_alignment(self):
        for abi, data in self.data.items():
            name = "lib/" + abi + "/libexo_ass.so"
            with self.subTest(abi=abi, aligned=False), self.assertRaisesRegex(ValueError, "ZIP 16 KiB aligned"):
                verify_apk(self.apk({name: data}, zipfile.ZIP_STORED), self.native)
            info = zipfile.ZipInfo(name)
            padding = -(30 + len(name.encode())) % 16384
            info.extra = struct.pack("<HH", 0xFFFF, padding - 4) + bytes(padding - 4)
            with self.subTest(abi=abi, aligned=True):
                result = verify_apk(self.apk({info: data}, zipfile.ZIP_STORED), self.native)
                self.assertEqual(0, result["libraries"][abi]["data_offset"] % 16384)


class MediaPublicationTest(unittest.TestCase):
    def test_current_locked_publication(self):
        result = verifier.verify_media()
        lock = json.loads((verifier.ROOT / "third_party/media-lock.json").read_text())["fongmi_media"]
        entry = next(item for item in lock["artifact_overrides"]
                     if item["coordinate"] == "androidx.media3:media3-exoplayer:" + verifier.VERSION)
        self.assertEqual(entry["aar_sha256"], result["aar_sha256"])
        self.assertEqual(entry["sources_sha256"], result["sources_sha256"])
        self.assertGreater(result["preserved_class_entries"], 0)


class MediaPublicationTamperTest(unittest.TestCase):
    def setUp(self):
        self.repo = verifier.ROOT
        directory = tempfile.TemporaryDirectory(prefix="exo-ass-media-")
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.maven = self.root / verifier.MAVEN
        shutil.copytree(self.repo / verifier.MAVEN, self.maven)
        self.lock = self.root / "third_party/media-lock.json"
        shutil.copyfile(self.repo / "third_party/media-lock.json", self.lock)
        self.patch = self.root / "third_party/patches/media3-exo-ass-observer.patch"
        self.patch.parent.mkdir(parents=True)
        shutil.copyfile(self.repo / self.patch.relative_to(self.root), self.patch)
        self.enterContext(mock.patch.object(verifier, "ROOT", self.root))
        self.enterContext(mock.patch.object(verifier, "original", side_effect=lambda path: (self.repo / path).read_bytes()))

    def artifact(self, suffix):
        return self.maven / (verifier.NAME + suffix)

    def repack(self, entries):
        output = io.BytesIO()
        with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
            for name, data in entries.items():
                archive.writestr(name, data)
        return output.getvalue()

    def test_unrelated_class_change_rejected(self):
        path = self.artifact(".aar")
        aar = verifier.archive(path.read_bytes())
        classes = verifier.archive(aar["classes.jar"])
        classes["androidx/media3/exoplayer/DefaultMediaClock.class"] += b"tampered"
        aar["classes.jar"] = self.repack(classes)
        path.write_bytes(self.repack(aar))
        with self.assertRaisesRegex(ValueError, "Unrelated class changed:.*DefaultMediaClock"):
            verifier.verify_media()

    def test_unexpected_class_rejected(self):
        path = self.artifact(".aar")
        aar = verifier.archive(path.read_bytes())
        classes = verifier.archive(aar["classes.jar"])
        classes["androidx/media3/exoplayer/Unexpected.class"] = b"unexpected"
        aar["classes.jar"] = self.repack(classes)
        path.write_bytes(self.repack(aar))
        with self.assertRaisesRegex(ValueError, "Unexpected new class"):
            verifier.verify_media()

    def test_missing_observer_api_rejected(self):
        path = self.artifact(".aar")
        aar = verifier.archive(path.read_bytes())
        classes = verifier.archive(aar["classes.jar"])
        del classes[verifier.PREFIX + "$Observer.class"]
        aar["classes.jar"] = self.repack(classes)
        path.write_bytes(self.repack(aar))
        with self.assertRaisesRegex(ValueError, "Observer API absent"):
            verifier.verify_media()

    def test_unrelated_source_change_rejected(self):
        path = self.artifact("-sources.jar")
        sources = verifier.archive(path.read_bytes())
        name = "androidx/media3/exoplayer/DefaultMediaClock.java"
        sources[name] += b"\n// tampered\n"
        path.write_bytes(self.repack(sources))
        with self.assertRaisesRegex(ValueError, "Unrelated source changed:.*DefaultMediaClock"):
            verifier.verify_media()

    def test_checksum_change_rejected(self):
        self.artifact(".aar.sha256").write_text("0" * 64)
        with self.assertRaisesRegex(ValueError, "Maven checksum mismatch"):
            verifier.verify_media()

    def test_metadata_change_rejected_after_rehash(self):
        path = self.artifact(".module")
        metadata = json.loads(path.read_text())
        entry = next(file for variant in metadata["variants"] for file in variant.get("files", []))
        entry["size"] += 1
        path.write_text(json.dumps(metadata))
        for algorithm in ["md5", "sha1", "sha256", "sha512"]:
            self.artifact(".module." + algorithm).write_text(digest(path.read_bytes(), algorithm))
        with self.assertRaisesRegex(ValueError, "Gradle metadata mismatch"):
            verifier.verify_media()

    def test_patch_identity_change_rejected(self):
        self.patch.write_bytes(self.patch.read_bytes() + b"\n")
        with self.assertRaisesRegex(ValueError, "Observer patch identity mismatch"):
            verifier.verify_media()

    def test_lock_identity_change_rejected(self):
        lock = json.loads(self.lock.read_text())
        entry = next(item for item in lock["fongmi_media"]["artifact_overrides"]
                     if item["coordinate"] == "androidx.media3:media3-exoplayer:" + verifier.VERSION)
        entry["aar_sha256"] = "0" * 64
        self.lock.write_text(json.dumps(lock))
        with self.assertRaisesRegex(ValueError, "Media lock mismatch"):
            verifier.verify_media()


if __name__ == "__main__":
    unittest.main()
