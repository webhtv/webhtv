#!/usr/bin/env python3
"""Verify WebHTV Python wheel provenance, dependency closure and actual assets."""

from __future__ import annotations

import argparse
import email.parser
import hashlib
import io
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
def is_native(name):
    tail = pathlib.PurePosixPath(name).name.split(".so", 1)
    if len(tail) == 1:
        return False
    suffix = tail[1]
    return not suffix or (suffix.startswith(".") and all(part.isdigit() for part in suffix[1:].split(".")))


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def canonical(name):
    return re.sub(r"[-_.]+", "-", name).lower()


def verify_relro_segments(loads, relro, page):
    for segment in relro:
        end = segment["vaddr"] + segment["memsz"]
        if end % page == 0:
            continue
        exhausted = any(
            "W" in load["flags"] and load["vaddr"] <= segment["vaddr"]
            and load["vaddr"] + load["memsz"] == end
            for load in loads
        )
        if not exhausted:
            return False
    return True


def readelf(data):
    with tempfile.NamedTemporaryFile(suffix=".so") as library:
        library.write(data)
        library.flush()
        env = dict(os.environ, LC_ALL="C")
        def run(*args):
            return subprocess.check_output(["readelf", *args, library.name], text=True, env=env)
        header = run("-h")
        program = run("-lW")
        dynamic = run("-d")
        symbols = run("--dyn-syms", "-W")
    loads = []
    relro = []
    for line in program.splitlines():
        fields = line.split()
        if fields and fields[0] == "LOAD":
            loads.append({"offset": int(fields[1], 16), "vaddr": int(fields[2], 16), "memsz": int(fields[5], 16), "flags": "".join(fields[6:-1]), "align": int(fields[-1], 16)})
        elif fields and fields[0] == "GNU_RELRO":
            relro.append({"vaddr": int(fields[2], 16), "memsz": int(fields[5], 16)})
    exports = []
    for line in symbols.splitlines():
        fields = line.split()
        if len(fields) >= 8 and fields[0].endswith(":") and fields[6] != "UND":
            exports.append(fields[7].split("@")[0])
    needed = []
    sonames = []
    for line in dynamic.splitlines():
        if "NEEDED" in line or "SONAME" in line:
            value = line.partition("[")[2].partition("]")[0]
            if "NEEDED" in line:
                needed.append(value)
            if "SONAME" in line:
                sonames.append(value)
    class_line = next(line.split(":", 1)[1].strip() for line in header.splitlines() if line.strip().startswith("Class:"))
    machine_line = next(line.split(":", 1)[1].strip() for line in header.splitlines() if line.strip().startswith("Machine:"))
    return {"elf_class": class_line, "machine": machine_line, "loads": loads, "relro": relro,
            "needed": sorted(set(needed)), "sonames": sorted(set(sonames)), "exports": exports}


def active_requirement(value):
    requirement, _, marker = value.partition(";")
    if "extra" in marker:
        return None
    allowed = {"", "platform_python_implementation != 'PyPy'", 'platform_python_implementation != "PyPy"',
               "python_full_version < '3.11'", 'implementation_name != "PyPy"'}
    require(marker.strip() in allowed, "Unreviewed dependency marker: " + value)
    requirement = requirement.strip().replace("(", "").replace(")", "")
    operators = (">=", "<=", "==", "!=", ">", "<")
    matches = [(requirement.find(op), op) for op in operators if requirement.find(op) >= 0]
    if not matches:
        name, specifier = requirement, ""
    else:
        position, operator = min(matches)
        name, specifier = requirement[:position], requirement[position:].strip()
    return canonical(name.strip()), specifier


def check_version(version, specifier):
    def parts(value):
        return tuple(int(x) for x in value.split("."))
    actual = parts(version)
    for term in specifier.split(","):
        if not term.strip():
            continue
        operator = next((op for op in (">=", "<=", "==", "!=", ">", "<") if term.startswith(op)), None)
        require(operator is not None, "Unreviewed dependency specifier: " + specifier)
        expected = parts(term[len(operator):].strip())
        checks = {">=": actual >= expected, "<=": actual <= expected, "==": actual == expected,
                  "!=": actual != expected, "<": actual < expected, ">": actual > expected}
        require(checks[operator], "Dependency version mismatch: " + version + " " + specifier)


def verify_provenance(runtime, lock):
    native_lock = json.loads((runtime / "native.lock.json").read_text())
    for field in ("repository", "tag", "commit"):
        require(lock["upstream"][field] == native_lock[field], "Upstream provenance identity mismatch: " + field)
    manifests = {}
    manifest_keys = {"wheels":"wheels_manifest_sha256", "pure-wheels":"pure_wheels_manifest_sha256",
                     "native-bundles":"native_bundles_manifest_sha256"}
    for name, record in native_lock["manifests"].items():
        raw = (runtime / "upstream" / record["file"]).read_bytes()
        require(sha256(raw) == record["sha256"] == lock["upstream"][manifest_keys[name]],
                "Upstream manifest provenance SHA-256 mismatch: " + name)
        manifests[name] = json.loads(raw)
        if "producer" in manifests[name]:
            for field in ("repository", "tag", "commit"):
                require(manifests[name]["producer"][field] == native_lock[field],
                        "Producer provenance identity mismatch: " + field)
    native_sources = json.loads((runtime / "upstream/native-sources.json").read_text())
    runtime_raw = (runtime / "upstream/runtime-sources.json").read_bytes()
    runtime_sources = json.loads(runtime_raw)
    pure_sources = json.loads((runtime / "upstream/pure-sources.json").read_text())
    require(manifests["pure-wheels"]["inputs"] == pure_sources, "Pure source provenance mismatch")
    for abi in lock["wheelhouses"]:
        require(manifests["wheels"]["abis"][abi]["inputs"] == native_sources, "Native source provenance mismatch")
        require(manifests["native-bundles"]["abis"][abi]["inputs"] == runtime_sources, "Runtime source provenance mismatch")
        require(lock["chaquopy"]["python_target_sha256"][abi] == native_sources["abis"][abi]["targetSha256"],
                "Selected Maven target provenance mismatch: " + abi)
    require(lock["chaquopy"]["runtime_sources_sha256"] == sha256(runtime_raw), "Runtime source provenance SHA-256 mismatch")
    require(lock["chaquopy"]["gradle_plugin"] == runtime_sources["chaquopyVersion"], "Selected plugin provenance version mismatch")
    require(lock["chaquopy"]["source_commit"] == runtime_sources["chaquopy"], "Selected plugin provenance commit mismatch")
    require(lock["python"]["upstream_target"] == native_sources["target"], "Selected target provenance version mismatch")
    require(lock["chaquopy"]["python_version"] == runtime_sources["sources"]["python"]["version"], "CPython source provenance mismatch")
    require(lock["chaquopy"]["openssl_version"] == runtime_sources["sources"]["openssl"]["version"], "OpenSSL source provenance mismatch")
    require(lock["chaquopy"]["gradle_plugin_sha256"] == "c2a057a7aaa8946400f75f9d3c7400ec92b9833c7101605c47c25af02799ed16",
            "Selected Maven plugin provenance SHA-256 mismatch")
    return native_lock, manifests


def verify_wheel_source(filename, record, abi, native_lock, manifests):
    source = record["source"]
    kind = source.get("kind")
    manifest_files = ({item["file"] for info in manifests["wheels"]["abis"].values() for item in info["wheels"]}
                      | {item["file"] for item in manifests["pure-wheels"]["wheels"]})
    chaquopy_files = {
        "chaquopy_libcxx-180000-0-py3-none-android_24_arm64_v8a.whl",
        "chaquopy_libcxx-180000-0-py3-none-android_24_armeabi_v7a.whl",
        "chaquopy_libffi-3.3-2-py3-none-android_16_armeabi_v7a.whl",
        "chaquopy_libffi-3.3-3-py3-none-android_24_arm64_v8a.whl",
        "chaquopy_libgfortran-4.9-0-py3-none-android_16_armeabi_v7a.whl",
        "chaquopy_openblas-0.2.20-5-py3-none-android_16_armeabi_v7a.whl",
        "chaquopy_openblas-0.2.20-5-py3-none-android_21_arm64_v8a.whl",
        "ujson-5.11.0-0-cp310-cp310-android_24_arm64_v8a.whl",
        "ujson-5.11.0-0-cp310-cp310-android_24_armeabi_v7a.whl",
    }
    if kind == "FongMi/python-android release":
        name = source["release_manifest"]
        manifest_key = next((key for key, item in native_lock["manifests"].items() if item["file"] == name), None)
        require(manifest_key in {"wheels", "pure-wheels"}, "Unknown wheel provenance manifest: " + filename)
        require(source["manifest_sha256"] == native_lock["manifests"][manifest_key]["sha256"],
                "Wheel provenance manifest SHA-256 mismatch: " + filename)
        require(source["commit"] == native_lock["commit"] and source["tag"] == native_lock["tag"],
                "Wheel provenance producer identity mismatch: " + filename)
        expected_url = "https://github.com/" + native_lock["repository"] + "/releases/download/" + native_lock["tag"] + "/" + filename
        require(source["url"] == expected_url, "Wheel provenance URL mismatch: " + filename)
        rows = manifests[manifest_key]["abis"][abi]["wheels"] if manifest_key == "wheels" else manifests[manifest_key]["wheels"]
        row = next((item for item in rows if item["file"] == filename), None)
        require(row is not None and row["sha256"] == record["sha256"] and row["size"] == record["size"],
                "Wheel provenance artifact mismatch: " + filename)
    elif kind == "Chaquopy PyPI 13.1":
        require(filename in chaquopy_files, "Unknown Chaquopy index provenance wheel: " + filename)
        require(filename not in manifest_files, "Release wheel provenance reclassified to Chaquopy index: " + filename)
        require(source.get("sha256") == record["sha256"], "Index wheel provenance SHA-256 mismatch: " + filename)
        expected_url = "https://chaquo.com/pypi-13.1/" + canonical(record["name"]) + "/" + filename
        require(source["url"] == expected_url, "Index wheel provenance URL mismatch: " + filename)
    elif kind is None:
        require(record["wheel_tags"] == ["py3-none-any"], "Non-pure wheel provenance reclassified to PyPI: " + filename)
        require(filename not in chaquopy_files, "Chaquopy index wheel provenance reclassified to PyPI: " + filename)
        require(filename not in manifest_files, "Release wheel provenance reclassified to PyPI: " + filename)
        require(source.get("sha256") == record["sha256"], "PyPI wheel provenance SHA-256 mismatch: " + filename)
        require(source["url"].startswith("https://files.pythonhosted.org/packages/") and source["url"].endswith("/" + filename),
                "PyPI wheel provenance URL mismatch: " + filename)
    else:
        require(False, "Unknown wheel provenance kind: " + filename + ": " + repr(kind))


def verify(runtime, abi_filter=None, assets=None, jni=None, maven_plugin=None, maven_target=None):
    lock = json.loads((runtime / "runtime.lock.json").read_text())
    require(lock["schema_version"] == 1, "Unsupported lock schema")
    require(lock["python"]["version"] == "3.10", "Python 3.10 contract changed")
    require(lock["chaquopy"]["gradle_plugin"] == "17.2.0", "Unexpected Chaquopy plugin")
    native_lock, manifests = verify_provenance(runtime, lock)
    maven_evidence = []
    if maven_plugin:
        require(sha256(maven_plugin.read_bytes()) == lock["chaquopy"]["gradle_plugin_sha256"],
                "Selected Maven plugin artifact SHA-256 mismatch")
        maven_evidence.append("gradle plugin archive bytes")
    if maven_target:
        require(abi_filter is not None, "Maven target verification requires --abi")
        require(sha256(maven_target.read_bytes()) == lock["chaquopy"]["python_target_sha256"][abi_filter],
                "Selected Maven target artifact SHA-256 mismatch")
        maven_evidence.append("CPython target archive bytes")
        if jni:
            prefix = "jniLibs/" + abi_filter + "/"
            with zipfile.ZipFile(maven_target) as archive:
                for name in archive.namelist():
                    if name.startswith(prefix) and is_native(name):
                        require((jni / abi_filter / pathlib.PurePosixPath(name).name).read_bytes() == archive.read(name),
                                "Selected Maven target JNI bytes mismatch: " + name)
            maven_evidence.append("packaged CPython target JNI bytes")
    summaries = {}
    counts = {}
    for abi, house in lock["wheelhouses"].items():
        if abi_filter and abi != abi_filter:
            continue
        data = (runtime / house["file"]).read_bytes()
        require(sha256(data) == house["sha256"], "Wheelhouse SHA-256 mismatch: " + abi)
        require(len(data) == house["size"], "Wheelhouse size mismatch: " + abi)
        policy = lock["elf_policy"][abi]
        packages = {}
        native = []
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            names = archive.namelist()
            require(len(names) == len(set(names)), "Duplicate wheelhouse entries")
            missing = sorted(set(house["wheels"]) - set(names))
            require(not missing, "Missing wheels: " + ", ".join(missing))
            require(set(names) == set(house["wheels"]), "Unexpected wheelhouse entries")
            for filename in names:
                record = lock["wheels"][filename]
                wheel_bytes = archive.read(filename)
                require(sha256(wheel_bytes) == record["sha256"], "Wheel SHA-256 mismatch: " + filename)
                require(len(wheel_bytes) == record["size"], "Wheel size mismatch: " + filename)
                verify_wheel_source(filename, record, abi, native_lock, manifests)
                require(record["license_files"], "Missing license evidence: " + filename)
                with zipfile.ZipFile(io.BytesIO(wheel_bytes)) as wheel:
                    require(wheel.testzip() is None, "Corrupt wheel: " + filename)
                    meta_path = next(n for n in wheel.namelist() if n.endswith(".dist-info/METADATA"))
                    meta = email.parser.Parser().parsestr(wheel.read(meta_path).decode("utf-8"))
                    require(meta["Name"] == record["name"] and meta["Version"] == record["version"], "Wheel METADATA mismatch: " + filename)
                    wheel_path = next(n for n in wheel.namelist() if n.endswith(".dist-info/WHEEL"))
                    wheel_info = email.parser.Parser().parsestr(wheel.read(wheel_path).decode("utf-8"))
                    require((wheel_info.get_all("Tag") or []) == record["wheel_tags"], "Wheel tag METADATA mismatch: " + filename)
                    license_expression = meta.get("License-Expression") or meta.get("License")
                    require(license_expression == record["license"], "License METADATA mismatch: " + filename)
                    for license_path in record["license_files"]:
                        require(license_path in wheel.namelist() and bool(wheel.read(license_path)), "Missing wheel license file: " + license_path)
                    requirements = meta.get_all("Requires-Dist") or []
                    require(requirements == record["requires_dist"], "Dependency METADATA mismatch: " + filename)
                    name = canonical(meta["Name"])
                    require(name not in packages, "Duplicate package: " + name)
                    packages[name] = record
                    tags = record["wheel_tags"]
                    require(tags == ["py3-none-any"] or all(tag.endswith(abi.replace("-", "_")) and "android_" in tag for tag in tags), "Wheel ABI mismatch: " + filename)
                    actual_native = {n for n in wheel.namelist() if is_native(n)}
                    require(actual_native == {lib["path"] for lib in record["native"]}, "Native entry mismatch: " + filename)
                    for lib in record["native"]:
                        raw = wheel.read(lib["path"])
                        require(sha256(raw) == lib["sha256"], "ELF SHA-256 mismatch: " + lib["path"])
                        elf = readelf(raw)
                        for field in ("elf_class", "machine", "loads", "relro", "needed", "sonames"):
                            require(elf[field] == lib[field], "ELF " + field + " mismatch: " + lib["path"])
                        require(elf["elf_class"] == policy["class"] and elf["machine"] == policy["machine"], "ELF ABI mismatch: " + lib["path"])
                        page = policy["minimum_load_alignment"]
                        require(elf["loads"] and all(load["align"] >= page and (load["vaddr"] - load["offset"]) % page == 0 for load in elf["loads"]), "ELF page alignment mismatch: " + lib["path"])
                        require(verify_relro_segments(elf["loads"], elf["relro"], page), "ELF RELRO layout mismatch: " + lib["path"])
                        if name in {"cryptography", "cffi", "numpy", "ujson", "lxml"}:
                            expected = "PyInit_" + pathlib.PurePosixPath(lib["path"]).name.split(".")[0]
                            require(expected in elf["exports"], "Missing extension export " + expected)
                        native.append((lib, raw))
                summaries[name] = {"version":record["version"], "requires_dist":record["requires_dist"],
                                   "needed":sorted({dep for item in record["native"] for dep in item["needed"]})}
        for name, record in packages.items():
            for value in record["requires_dist"]:
                dependency = active_requirement(value)
                if dependency is not None:
                    dep_name, specifier = dependency
                    require(dep_name in packages, "Missing dependency " + dep_name + " for " + name)
                    check_version(packages[dep_name]["version"], specifier)
        available = set(lock["runtime_needed"]) | {pathlib.PurePosixPath(lib["path"]).name for lib, raw in native}
        for lib, raw in native:
            require(set(lib["needed"]) <= available, "Unresolved DT_NEEDED for " + lib["path"])
        if assets:
            packaged = {}
            for path in assets.glob("requirements-*.imy"):
                with zipfile.ZipFile(path) as archive:
                    packaged.update({name:archive.read(name) for name in archive.namelist() if is_native(name)})
            for lib, raw in native:
                require(packaged.get(lib["path"]) == raw, "Packaged native wheel mismatch: " + lib["path"])
            for required in ("pywasm/__init__.pyc", "cryptography/__init__.pyc", "numpy/__init__.pyc"):
                with zipfile.ZipFile(assets / "requirements-common.imy") as archive:
                    require(required in archive.namelist(), "Missing packaged module: " + required)
        if jni:
            for filename in ("libpython3.10.so", "libcrypto_python.so", "libssl_python.so", "libchaquopy_java.so"):
                raw = (jni / abi / filename).read_bytes()
                elf = readelf(raw)
                require(elf["machine"] == policy["machine"], "Runtime ELF ABI mismatch: " + filename)
                page = policy["minimum_load_alignment"]
                require(elf["loads"] and all(load["align"] >= page and (load["vaddr"] - load["offset"]) % page == 0 for load in elf["loads"]), "Runtime ELF page alignment mismatch: " + filename)
                require(verify_relro_segments(elf["loads"], elf["relro"], page), "Runtime ELF RELRO layout mismatch: " + filename)
                if filename == "libcrypto_python.so":
                    require(b"OpenSSL 3.5.9" in raw, "Runtime OpenSSL version mismatch")
        counts[abi] = {"wheels":len(packages), "native_libraries":len(native), "wheelhouse_bytes":len(data)}
    return {"status":"PYTHON_RUNTIME_PASS", "abis":counts, "packages":summaries,
            "provenance_scope":{"wheels":"authenticated release manifests or pinned primary index URL/SHA-256",
                                "selected_maven_runtime":{"identities":"coordinate and source digest identities checked",
                                                          "artifact_bytes_verified":maven_evidence},
                                "rebuilt_native_bundles":"authenticated upstream build-input reference only; not the selected Maven DSOs"}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=pathlib.Path, default=ROOT / "third_party/python-runtime")
    parser.add_argument("--abi", choices=("arm64-v8a", "armeabi-v7a"))
    parser.add_argument("--assets", type=pathlib.Path)
    parser.add_argument("--jni", type=pathlib.Path)
    parser.add_argument("--maven-plugin-jar", type=pathlib.Path)
    parser.add_argument("--maven-target-zip", type=pathlib.Path)
    args = parser.parse_args()
    try:
        print(json.dumps(verify(args.root, args.abi, args.assets, args.jni, args.maven_plugin_jar, args.maven_target_zip), indent=2, sort_keys=True))
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        print("PYTHON_RUNTIME_FAIL: " + str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
