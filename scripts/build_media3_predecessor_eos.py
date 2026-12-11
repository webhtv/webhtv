#!/usr/bin/env python3
"""Rebuild and lock the Exo VOD predecessor tail-progress watchdog patch."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BASE = "327045d3b920a1d3d672020933e52eecdd008f49"
VERSION = "1.11.0-alpha01-fongmi"
PATCH = Path("third_party/patches/media3-exo-predecessor-eos-progress.patch")
PREFIX = "libraries/"
MODULES = {
    "common": ["androidx/media3/common/util/StuckPlayerDetector.java"],
    "exoplayer": [
        "androidx/media3/exoplayer/ExoPlayerImplInternal.java",
        "androidx/media3/exoplayer/ExoPlayerImpl.java",
    ],
}
DEPENDENCIES = [
    "common", "container", "datasource", "database", "decoder", "extractor", "exoplayer"
]
BASE_HASHES = {
    "common": (
        "4826fe94891fb584951c813a8e67a63aafe0816d6adf836317ed895c7eee9cfd",
        "dc9aefdcf38b0b8a2a55a467476c67ac51094fe6a32995bd5e61bce079140bcc",
    ),
    "exoplayer": (
        "e10d7b59e6797d4dcc22cea97cedda089d38d076405c1803aecb013f00327b7c",
        "d93063f4f8c4b67d206bbfe7c5c670a3be034b8ac4108f4a6d7c8425a44bca42",
    ),
}


def digest(data, algorithm="sha256"):
    return hashlib.new(algorithm, data).hexdigest()


def baseline(path):
    return subprocess.check_output(["git", "show", BASE + ":" + path.as_posix()], cwd=ROOT)


def rel(module, suffix):
    name = f"media3-{module}"
    return Path("third_party/maven/androidx/media3") / name / VERSION / f"{name}-{VERSION}{suffix}"


def entries(data):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        return {item.filename: archive.read(item.filename) for item in archive.infolist()}


def repack(data, updates):
    output = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as source, zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as target:
        for info in source.infolist():
            target.writestr(info, updates.pop(info.filename, source.read(info.filename)))
        for name, content in sorted(updates.items()):
            info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            target.writestr(info, content)
    return output.getvalue()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--install", action="store_true")
    parser.add_argument("--work-dir", type=Path, required=True)
    parser.add_argument("--gradle-cache", type=Path, default=Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "caches/modules-2/files-2.1")
    args = parser.parse_args()
    work = args.work_dir.resolve()
    work.mkdir(parents=True, exist_ok=True)

    java_sources = {}
    originals = {}
    source_root = work / "source"
    for module, names in MODULES.items():
        originals[module] = {suffix: baseline(rel(module, suffix)) for suffix in (".aar", "-sources.jar", ".module")}
        if tuple(digest(originals[module][suffix]) for suffix in (".aar", "-sources.jar")) != BASE_HASHES[module]:
            raise ValueError("Unexpected Media3 task baseline for " + module)
        with zipfile.ZipFile(io.BytesIO(originals[module]["-sources.jar"])) as archive:
            for name in names:
                path = source_root / "libraries" / module / "src/main/java" / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(archive.read(name))
                java_sources[name] = (module, path)

    patch_bytes = (ROOT / PATCH).read_bytes().replace(b"\r\n", b"\n")
    subprocess.run(
        [shutil.which("patch") or "patch", "--batch", "-p1"],
        cwd=source_root,
        input=patch_bytes,
        check=True,
    )

    classpath = []
    for module in DEPENDENCIES:
        artifact = "media3-" + module
        archive_data = originals["exoplayer"][".aar"] if module == "exoplayer" else baseline(rel(module, ".aar"))
        with zipfile.ZipFile(io.BytesIO(archive_data)) as archive:
            jar = work / (artifact + ".jar")
            jar.write_bytes(archive.read("classes.jar"))
            classpath.append(jar)
    for name in [
        "guava-33.6.0-android.jar", "checker-qual-3.43.0.jar",
        "annotation-jvm-1.9.1.jar", "error_prone_annotations-2.48.0.jar",
        "kotlin-stdlib-2.2.10.jar", "j2objc-annotations-3.0.0.jar",
    ]:
        matches = list(args.gradle_cache.glob("**/" + name))
        if len(matches) != 1:
            raise ValueError("Resolve exact compiler dependency: " + name)
        classpath.append(matches[0])
    classpath.append(Path(os.environ["ANDROID_HOME"]) / "platforms/android-36/android.jar")

    compiler_sources = []
    for name in java_sources:
        module, source_path = java_sources[name]
        content = source_path.read_text(encoding="utf-8")
        if name.endswith("ExoPlayerImplInternal.java"):
            source_lines = content.splitlines()
            annotation_lines = [
                i for i, line in enumerate(source_lines)
                if line.strip() == "@MediaPeriodQueue.UpdatePeriodQueueResult"
            ]
            if len(annotation_lines) != 4:
                raise ValueError("Unexpected source-only annotation count")
            for index in annotation_lines:
                following = next(
                    (line.strip() for line in source_lines[index + 1:] if line.strip()), ""
                )
                if not following.startswith("int "):
                    raise ValueError("Local MediaPeriodQueue result annotation is detached from its declaration")
            content = content.replace("@MediaPeriodQueue.UpdatePeriodQueueResult", "")
        output = work / "compiler" / name
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(content, encoding="utf-8")
        compiler_sources.append(str(output))

    classes = work / "classes"
    classes.mkdir(exist_ok=True)
    javac = Path(os.environ["JAVA_HOME"]) / "bin/javac"
    subprocess.run([
        str(javac), "-J-Duser.language=en", "-encoding", "UTF-8", "-g", "--release", "8",
        "-proc:none", "-Xlint:-classfile,-options", "-classpath", os.pathsep.join(map(str, classpath)),
        "-d", str(classes), *compiler_sources,
    ], check=True)

    outputs = {}
    report = {}
    for module, names in MODULES.items():
        prefixes = [name[:-5] for name in names]
        updates = {
            path.relative_to(classes).as_posix(): path.read_bytes()
            for path in classes.rglob("*.class")
            if any(path.relative_to(classes).as_posix() == prefix + ".class"
                   or path.relative_to(classes).as_posix().startswith(prefix + "$") for prefix in prefixes)
        }
        if not updates:
            raise ValueError("No compiled classes for " + module)
        archive_data = originals[module][".aar"]
        with zipfile.ZipFile(io.BytesIO(archive_data)) as archive:
            before = archive.read("classes.jar")
        after = repack(before, updates.copy())
        before_entries, after_entries = entries(before), entries(after)
        if not before_entries.keys() <= after_entries.keys():
            raise ValueError("Existing class entry removed in " + module)
        added = after_entries.keys() - before_entries.keys()
        allowed_added = {
            "androidx/media3/exoplayer/ExoPlayerImplInternal$VideoTailProgress.class"
        } if module == "exoplayer" else set()
        if added != allowed_added:
            raise ValueError("Unexpected class entry added in " + module + ": " + repr(added))
        preserved = 0
        for name, content in before_entries.items():
            if name in updates:
                continue
            if after_entries[name] != content:
                raise ValueError("Unrelated class changed: " + name)
            preserved += 1

        aar = repack(archive_data, {"classes.jar": after})
        source_updates = {
            entry: source_path.read_bytes()
            for entry, (owner, source_path) in java_sources.items() if owner == module
        }
        sources = repack(originals[module]["-sources.jar"], source_updates)
        metadata = json.loads(originals[module][".module"])
        names_out = {".aar": f"media3-{module}-{VERSION}.aar", "-sources.jar": f"media3-{module}-{VERSION}-sources.jar"}
        outputs[names_out[".aar"]] = (module, aar)
        outputs[names_out["-sources.jar"]] = (module, sources)
        for variant in metadata["variants"]:
            for item in variant.get("files", []):
                if item["name"] in {names_out[".aar"], names_out["-sources.jar"]}:
                    data = aar if item["name"].endswith(".aar") else sources
                    item["size"] = len(data)
                    for algorithm in ("md5", "sha1", "sha256", "sha512"):
                        item[algorithm] = digest(data, algorithm)
        metadata_data = (json.dumps(metadata, indent=2) + "\n").encode()
        outputs[f"media3-{module}-{VERSION}.module"] = (module, metadata_data)
        report[module] = {
            "changed_class_entries": sorted(updates),
            "preserved_class_entries": preserved,
            "aar_sha256": digest(aar),
            "sources_sha256": digest(sources),
        }

    for name, (module, data) in outputs.items():
        destination = (
            ROOT / "third_party/maven/androidx/media3" / ("media3-" + module) / VERSION
            if args.install else work / "artifacts" / ("media3-" + module)
        )
        destination.mkdir(parents=True, exist_ok=True)
        (destination / name).write_bytes(data)
        for algorithm in ("md5", "sha1", "sha256", "sha512"):
            (destination / (name + "." + algorithm)).write_text(digest(data, algorithm))

    if args.install:
        lock_path = ROOT / "third_party/media-lock.json"
        lock = json.loads(lock_path.read_text(encoding="utf-8"))
        patches = lock["fongmi_media"]["patches"]
        patch_rel = PATCH.as_posix()
        patches[:] = [item for item in patches if item["path"] != patch_rel]
        clock_rel = "third_party/patches/media3-exo-period-clock-boundary.patch"
        clock_index = next(i for i, item in enumerate(patches) if item["path"] == clock_rel)
        patches.insert(clock_index + 1, {"path": patch_rel, "sha256": digest(patch_bytes)})
        for item in lock["fongmi_media"]["artifact_overrides"]:
            if item["coordinate"] in ("androidx.media3:media3-common:" + VERSION,
                                       "androidx.media3:media3-exoplayer:" + VERSION):
                module = "common" if item["coordinate"].endswith(":media3-common:" + VERSION) else "exoplayer"
                item["aar_sha256"] = report[module]["aar_sha256"]
                item["sources_sha256"] = report[module]["sources_sha256"]
                reason_suffix = "E-SP8 video tail advancement preserves 60s watchdog and waits for real sample progress"
                reasons = [reason for reason in item["reason"].split("; ") if reason != reason_suffix]
                reasons.append(reason_suffix)
                item["reason"] = "; ".join(reasons)
        lock_path.write_text(json.dumps(lock, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print(json.dumps({"base": BASE, "patch_sha256": digest(patch_bytes), "modules": report}, indent=2))


if __name__ == "__main__":
    main()
