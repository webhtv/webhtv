#!/usr/bin/env python3
"""Apply the rich-danmaku patch to the locked live/snapshot baseline. No native rebuild."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BASE = "1c459371521ff7e771bf527377aa5264c074fcfc"
LAYER_PATCH = "third_party/patches/media3-danmaku-layer-type.patch"
PATCH = "third_party/patches/media3-danmaku-rich-styles.patch"
PATCHES = (LAYER_PATCH, PATCH)
VERSION = "1.11.0-alpha01-fongmi"
NAME = "media3-ui-danmaku-" + VERSION
MAVEN = Path("third_party/maven/androidx/media3")
REL = MAVEN / "media3-ui-danmaku" / VERSION
PREFIX = "androidx/media3/ui/danmaku/"
EXISTING = ("Danmaku", "DanmakuConfig", "DanmakuController", "DanmakuView")
TYPES = EXISTING + ("RichDanmakuStyle", "RichDanmakuRenderer")
HASHES = ("md5", "sha1", "sha256", "sha512")


def digest(data, algo="sha256"):
    return hashlib.new(algo, data).hexdigest()


def baseline(suffix):
    path = REL / (NAME + suffix)
    return subprocess.check_output(["git", "show", f"{BASE}:{path.as_posix()}"], cwd=ROOT)


def repack(data, updates):
    out = io.BytesIO()
    extra = updates.copy()
    with zipfile.ZipFile(io.BytesIO(data)) as src, zipfile.ZipFile(out, "w") as dest:
        for entry in src.infolist():
            dest.writestr(entry, extra.pop(entry.filename, src.read(entry)))
        for name, content in sorted(extra.items()):
            dest.writestr(zipfile.ZipInfo(name), content, zipfile.ZIP_DEFLATED)
    return out.getvalue()


def jar(aar):
    with zipfile.ZipFile(io.BytesIO(aar)) as archive:
        return archive.read("classes.jar")


def build(work, cache, patches, sdk):
    aar = baseline(".aar")
    sources = baseline("-sources.jar")
    if (digest(aar) != "86ea836add7d093aa4d12f54ffbf09ec57df8fc5c808210a6080802947fb5b7e"
            or digest(sources) != "17a1fdaa50f9205e1285c08e328ee40974fabd5e43d421201f9aecd108797a66"):
        raise ValueError("Unexpected baseline: use the reviewed live/snapshot artifact pair")
    root = work / "libraries/ui_danmaku/src/main/java"
    with zipfile.ZipFile(io.BytesIO(sources)) as archive:
        for name in EXISTING:
            archive.extract(PREFIX + name + ".java", root)
    env = dict(os.environ, GIT_CEILING_DIRECTORIES=str(work.parent))
    for patch in patches:
        subprocess.run(["git", "apply", "--whitespace=error", "-"], cwd=work, env=env, input=patch, check=True)
    java = [PREFIX + name + ".java" for name in TYPES]
    if {p.relative_to(root).as_posix() for p in root.rglob("*.java")} != set(java):
        raise ValueError("Patch escaped the reviewed danmaku sources")
    cp = [sdk]
    for module in ("common", "datasource", "datasource-okhttp", "ui-danmaku"):
        artifact = "media3-" + module
        path = ROOT / MAVEN / artifact / VERSION / f"{artifact}-{VERSION}.aar"
        library = work / (module + ".jar")
        library.write_bytes(jar(aar if module == "ui-danmaku" else path.read_bytes()))
        cp.append(library)
    okhttp, = cache.glob("com.squareup.okhttp3/okhttp-android/5.4.0/*/okhttp.aar")
    (work / "okhttp.jar").write_bytes(jar(okhttp.read_bytes()))
    cp.append(work / "okhttp.jar")
    for name in ("annotation-jvm-1.9.1.jar", "kotlin-stdlib-2.2.10.jar", "guava-33.6.0-android.jar"):
        dep, = cache.glob("*/*/*/*/" + name)
        cp.append(dep)
    classes = work / "classes"
    classes.mkdir()
    subprocess.run([str(Path(os.environ["JAVA_HOME"]) / "bin/javac"), "--release", "8",
                    "-g", "-encoding", "UTF-8", "-proc:none", "-Xlint:-options", "-classpath",
                    os.pathsep.join(map(str, cp)), "-d", str(classes),
                    *[str(root / name) for name in java]], check=True)
    compiled = {p.relative_to(classes).as_posix(): p.read_bytes() for p in classes.rglob("*.class")}
    if {p[:-6].split("$")[0] for p in compiled} != {PREFIX + name for name in TYPES}:
        raise ValueError("Unexpected compiler output")
    old = jar(aar)
    new = repack(old, compiled)
    with zipfile.ZipFile(io.BytesIO(old)) as src, zipfile.ZipFile(io.BytesIO(new)) as dest:
        preserved = set(src.namelist()) - compiled.keys()
        if any(src.read(n) != dest.read(n) for n in preserved):
            raise ValueError("Unrelated danmaku class changed")
    print(f"{len(compiled)} class files compiled; {len(preserved)} unrelated entries preserved")
    return {NAME + ".aar": repack(aar, {"classes.jar": new}),
            NAME + "-sources.jar": repack(sources, {name: (root / name).read_bytes() for name in java})}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--install", action="store_true", help="Update local Maven and media-lock")
    parser.add_argument("--android-jar", type=Path)
    args = parser.parse_args()
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
    sdk = args.android_jar or Path(os.environ["ANDROID_HOME"]) / "platforms/android-37.0/android.jar"
    patch_blobs = [(rel, (ROOT / rel).read_bytes()) for rel in PATCHES]
    with tempfile.TemporaryDirectory(prefix="rich-danmaku-") as tmp:
        outputs = build(Path(tmp), cache, [blob for _, blob in patch_blobs], sdk)
    metadata = json.loads(baseline(".module"))
    for variant in metadata["variants"]:
        for entry in variant.get("files", []):
            if entry["name"] in outputs:
                blob = outputs[entry["name"]]
                entry.update(size=len(blob), **{algo: digest(blob, algo) for algo in HASHES})
    outputs[NAME + ".module"] = (json.dumps(metadata, indent=2) + "\n").encode()
    lock_file = ROOT / "third_party/media-lock.json"
    lock = json.loads(lock_file.read_text())
    media = lock["fongmi_media"]
    managed = set(PATCHES)
    patches = [p for p in media["patches"] if p["path"] not in managed]
    live = next(i for i, p in enumerate(patches) if p["path"].endswith("/media3-danmaku-live.patch"))
    for offset, (rel, blob) in enumerate(patch_blobs, start=1):
        patches.insert(live + offset, {"path": rel, "sha256": digest(blob)})
    media["patches"] = patches
    override, = [o for o in media["artifact_overrides"]
                 if o["coordinate"] == "androidx.media3:media3-ui-danmaku:" + VERSION]
    override.update(aar_sha256=digest(outputs[NAME + ".aar"]),
                    sources_sha256=digest(outputs[NAME + "-sources.jar"]),
                    reason="C-DANMAKU-LAYER-TYPE + C-DANMAKU-RICH-STYLES-IMPL: retain live/snapshot baseline; draw non-shadow text without offscreen layer; native styled scroll layout and motion")
    files = {lock_file: (json.dumps(lock, indent=2, ensure_ascii=False) + "\n").encode()}
    for name, blob in outputs.items():
        files[ROOT / REL / name] = blob
        for algo in HASHES:
            files[ROOT / REL / (name + "." + algo)] = digest(blob, algo).encode()
    for path, content in files.items():
        if args.install:
            path.write_bytes(content)
        elif path.read_bytes() != content:
            raise ValueError(f"Stale output: {path}; use --install to update")
    print(override)


if __name__ == "__main__":
    main()
