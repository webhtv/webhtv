#!/usr/bin/env python3
"""Rebuild the locked ExoPlayer fallback-clock native-boundary resync without touching native code."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import shutil
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BASE = "f62b04aade34129633f38d647778ca5df4621177"
VERSION = "1.11.0-alpha01-fongmi"
NAME = "media3-exoplayer-" + VERSION
REL = Path("third_party/maven/androidx/media3/media3-exoplayer") / VERSION
PATCH = "third_party/patches/media3-exo-period-clock-boundary.patch"
PREFIX = "libraries/exoplayer/src/main/java/"
JAVA = ["androidx/media3/exoplayer/DefaultMediaClock.java", "androidx/media3/exoplayer/ExoPlayerImplInternal.java"]

def digest(data, algorithm="sha256"):
    return hashlib.new(algorithm, data).hexdigest()

def baseline(path):
    return subprocess.check_output(["git", "show", BASE + ":" + path.as_posix()], cwd=ROOT)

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
    parser.add_argument("--work-dir", type=Path, default=ROOT / "build/media3-period-clock")
    parser.add_argument("--gradle-cache", type=Path, default=Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "caches/modules-2/files-2.1")
    args = parser.parse_args()
    work = args.work_dir.resolve()
    work.mkdir(parents=True, exist_ok=True)
    original_aar = baseline(REL / (NAME + ".aar"))
    original_sources = baseline(REL / (NAME + "-sources.jar"))
    if digest(original_aar) != "47f90bd4fc52567738847ceb59c435ddeb6d35b987866d6899de87de3170bdf6" or digest(original_sources) != "4d158d63ab0a99688880d6acfdc73ed340f09fa9ac9dd1934fbaa0babfcad086":
        raise ValueError("Unexpected locked baseline")
    source_root = work / "source"
    with zipfile.ZipFile(io.BytesIO(original_sources)) as archive:
        for name in JAVA:
            path = source_root / PREFIX / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(archive.read(name))
    patch_bytes = (ROOT / PATCH).read_bytes().replace(b"\r\n", b"\n")
    subprocess.run([shutil.which("patch") or "patch", "--batch", "-p1"], cwd=source_root, input=patch_bytes, check=True)
    classpath = []
    for module in ["common", "container", "datasource", "database", "decoder", "extractor", "exoplayer"]:
        artifact = "media3-" + module
        aar = original_aar if module == "exoplayer" else (ROOT / "third_party/maven/androidx/media3" / artifact / VERSION / (artifact + "-" + VERSION + ".aar")).read_bytes()
        with zipfile.ZipFile(io.BytesIO(aar)) as archive:
            jar = work / (artifact + ".jar")
            jar.write_bytes(archive.read("classes.jar"))
            classpath.append(jar)
    for name in ["guava-33.6.0-android.jar", "checker-qual-3.43.0.jar", "annotation-jvm-1.9.1.jar", "error_prone_annotations-2.48.0.jar", "kotlin-stdlib-2.2.10.jar", "j2objc-annotations-3.0.0.jar"]:
        matches = list(args.gradle_cache.glob("**/" + name))
        if len(matches) != 1:
            raise ValueError("Resolve exact compiler dependency: " + name)
        classpath.append(matches[0])
    classpath.append(Path(os.environ["ANDROID_HOME"]) / "platforms/android-36/android.jar")
    compiler_sources = []
    for name in JAVA:
        content = (source_root / PREFIX / name).read_text()
        if name.endswith("ExoPlayerImplInternal.java"):
            if content.count("@MediaPeriodQueue.UpdatePeriodQueueResult") != 4:
                raise ValueError("Unexpected source-only annotation count")
            content = content.replace("@MediaPeriodQueue.UpdatePeriodQueueResult", "")
        path = work / "compiler" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)
        compiler_sources.append(str(path))
    classes = work / "classes"
    classes.mkdir(exist_ok=True)
    javac = Path(os.environ["JAVA_HOME"]) / "bin/javac"
    subprocess.run([str(javac), "-J-Duser.language=en", "-encoding", "UTF-8", "-g", "--release", "8", "-proc:none", "-Xlint:-classfile,-options", "-classpath", os.pathsep.join(map(str, classpath)), "-d", str(classes)] + compiler_sources, check=True)
    updates = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob("*.class")}
    prefixes = [name[:-5] for name in JAVA]
    if any(not any(name == prefix + ".class" or name.startswith(prefix + "$") for prefix in prefixes) for name in updates):
        raise ValueError("Compiler escaped two-class boundary")
    with zipfile.ZipFile(io.BytesIO(original_aar)) as archive:
        old_classes = archive.read("classes.jar")
    new_classes = repack(old_classes, updates.copy())
    preserved = 0
    with zipfile.ZipFile(io.BytesIO(old_classes)) as old, zipfile.ZipFile(io.BytesIO(new_classes)) as new:
        for name in old.namelist():
            if name not in updates:
                if old.read(name) != new.read(name):
                    raise ValueError("Unrelated class changed: " + name)
                preserved += 1
    aar = repack(original_aar, {"classes.jar": new_classes})
    sources = repack(original_sources, {name: (source_root / PREFIX / name).read_bytes() for name in JAVA})
    outputs = {NAME + ".aar": aar, NAME + "-sources.jar": sources}
    metadata = json.loads(baseline(REL / (NAME + ".module")))
    for variant in metadata["variants"]:
        for entry in variant.get("files", []):
            if entry["name"] in outputs:
                data = outputs[entry["name"]]
                entry["size"] = len(data)
                for algorithm in ["md5", "sha1", "sha256", "sha512"]:
                    entry[algorithm] = digest(data, algorithm)
    outputs[NAME + ".module"] = (json.dumps(metadata, indent=2) + "\n").encode()
    destination = ROOT / REL if args.install else work / "artifacts"
    destination.mkdir(parents=True, exist_ok=True)
    for name, content in outputs.items():
        (destination / name).write_bytes(content)
        for algorithm in ["md5", "sha1", "sha256", "sha512"]:
            (destination / (name + "." + algorithm)).write_text(digest(content, algorithm))
    if args.install:
        lock_path = ROOT / "third_party/media-lock.json"
        lock = json.loads(lock_path.read_text())
        patches = lock["fongmi_media"]["patches"]
        patches[:] = [p for p in patches if p["path"] != PATCH]
        patches.append({"path": PATCH, "sha256": digest(patch_bytes)})
        for override in lock["fongmi_media"]["artifact_overrides"]:
            if override["coordinate"] == "androidx.media3:media3-exoplayer:" + VERSION:
                override["aar_sha256"] = digest(aar)
                override["sources_sha256"] = digest(sources)
                override["reason"] = "Committed local baseline including ASS and AV-DIAG-01; E-SP8 finite cross-window VOD native-transition fallback-clock resync; all unrelated classes preserved"
        lock_path.write_text(json.dumps(lock, indent=2, ensure_ascii=False) + "\n")
    print(json.dumps({"baseline": BASE, "classes": sorted(updates), "preserved_classes": preserved, "aar_sha256": digest(aar), "sources_sha256": digest(sources)}, indent=2))

if __name__ == "__main__":
    main()
