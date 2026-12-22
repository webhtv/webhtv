#!/usr/bin/env python3
"""Rebuild just DanmakuView from the locked pre-layer-fix publication."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile

from build_media3_predecessor_eos import digest, entries, repack

ROOT = Path(__file__).resolve().parents[1]
BASE = "66f9951496bad74a1133552f0d0f1c2ec859fb2c"
LOCK = Path("third_party/media-lock.json")
PATCH = Path("third_party/patches/media3-danmaku-layer-type.patch")
NAME = "media3-ui-danmaku"
VERSION = "1.11.0-alpha01-fongmi"
SOURCE = "androidx/media3/ui/danmaku/DanmakuView.java"
VIEW = SOURCE.removesuffix(".java") + ".class"
ALGORITHMS = ("md5", "sha1", "sha256", "sha512")


def baseline(path):
    return subprocess.check_output(["git", "show", f"{BASE}:{path.as_posix()}"], cwd=ROOT)


def artifact(name, suffix):
    return Path("third_party/maven/androidx/media3") / name / VERSION / f"{name}-{VERSION}{suffix}"


def override(media):
    coordinate = f"androidx.media3:{NAME}:{VERSION}"
    return next(item for item in media["artifact_overrides"] if item["coordinate"] == coordinate)


def compile_view(work, original, classes, cache, android_jar):
    source = work / "libraries/ui_danmaku/src/main/java" / SOURCE
    source.parent.mkdir(parents=True)
    source.write_bytes(original)
    # A work directory under the checkout must not inherit its git apply path prefix.
    env = dict(os.environ, GIT_CEILING_DIRECTORIES=str(work.parent))
    subprocess.run(["git", "apply", "--no-index", str(ROOT / PATCH)], cwd=work, env=env, check=True)
    if source.read_bytes() == original:
        raise ValueError("DanmakuView patch was not applied")
    classpath = [android_jar]
    common = entries(baseline(artifact("media3-common", ".aar")))["classes.jar"]
    for name, data in (("common.jar", common), ("danmaku.jar", classes)):
        jar = work / name
        jar.write_bytes(data)
        classpath.append(jar)
    for name in ("annotation-jvm-1.9.1.jar", "kotlin-stdlib-2.2.10.jar"):
        jar, = cache.glob("*/*/*/*/" + name)
        classpath.append(jar)
    output = work / "classes"
    subprocess.run([
        str(Path(os.environ["JAVA_HOME"]) / "bin/javac"), "--release", "8", "-g",
        "-proc:none", "-Xlint:-options", "-encoding", "UTF-8", "-classpath", os.pathsep.join(map(str, classpath)),
        "-d", str(output), str(source),
    ], check=True)
    return source.read_bytes(), (output / VIEW).read_bytes()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work-dir", required=True, type=Path)
    parser.add_argument("--install", action="store_true")
    args = parser.parse_args()
    work = args.work_dir.resolve()
    work.mkdir(parents=True, exist_ok=True)
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
    platforms = Path(os.environ["ANDROID_HOME"]) / "platforms"
    android_jar = next(platforms.glob("android-37.0/android.jar"), platforms / "android-37/android.jar")
    aar, sources, module = (artifact(NAME, s) for s in (".aar", "-sources.jar", ".module"))
    original = {path: baseline(path) for path in (aar, sources, module)}
    base = override(json.loads(baseline(LOCK))["fongmi_media"])
    if digest(original[aar]) != base["aar_sha256"] or digest(original[sources]) != base["sources_sha256"]:
        raise ValueError("Baseline does not match its Media3 lock")
    classes = entries(original[aar])["classes.jar"]
    with tempfile.TemporaryDirectory(dir=work) as directory:
        java, bytecode = compile_view(Path(directory), entries(original[sources])[SOURCE], classes, cache, android_jar)
    if bytecode == entries(classes)[VIEW]:
        raise ValueError("Expected a replacement for DanmakuView.class")
    # Leave nested classes, the controller and all other entries byte-identical.
    updated = {
        aar: repack(original[aar], {"classes.jar": repack(classes, {VIEW: bytecode})}),
        sources: repack(original[sources], {SOURCE: java}),
    }
    metadata = json.loads(original[module])
    recorded = set()
    for variant in metadata["variants"]:
        for item in variant.get("files", []):
            path = module.with_name(item["name"])
            if path in updated:
                recorded.add(path)
                data = updated[path]
                item["size"] = len(data)
                item.update({alg: digest(data, alg) for alg in ALGORITHMS})
    if recorded != updated.keys():
        raise ValueError("Incomplete Maven file metadata")
    updated[module] = (json.dumps(metadata, indent=2) + "\n").encode()

    lock = json.loads((ROOT / LOCK).read_bytes())
    media = lock["fongmi_media"]
    target = override(media)
    patches = media["patches"]
    patches[:] = [item for item in patches if item["path"] != PATCH.as_posix()]
    live = next(i for i, item in enumerate(patches) if item["path"] == "third_party/patches/media3-danmaku-live.patch")
    patches.insert(live + 1, {"path": PATCH.as_posix(), "sha256": digest((ROOT / PATCH).read_bytes())})
    target.update(aar_sha256=digest(updated[aar]), sources_sha256=digest(updated[sources]),
                  reason="C-TV-DANMAKU-COMPLETE: immutable controller snapshots and source-clear generations; "
                         "C-DANMAKU-LAYER-TYPE: draw non-shadow text without an offscreen layer")
    if args.install:
        for path in original:
            if (ROOT / path).read_bytes() not in (original[path], updated[path]):
                raise ValueError(f"Refusing to overwrite a different publication: {path}")
    root = ROOT if args.install else work / "artifacts"
    for path, data in updated.items():
        dest = root / path
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(data)
        for alg in ALGORITHMS:
            dest.with_name(f"{dest.name}.{alg}").write_text(digest(data, alg), encoding="ascii")
    (root / LOCK).write_text(json.dumps(lock, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps(target, indent=2))


if __name__ == "__main__":
    main()
