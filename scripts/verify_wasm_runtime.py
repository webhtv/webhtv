#!/usr/bin/env python3
"""Verify the pinned pure-Java WASM runtime publication before using it."""
from pathlib import Path
import argparse
import hashlib
import json
import re
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PINNED_SOURCE = "6bc7cf8bb6c1a8284d8346c32ea32a15c526d096"
ADAPTED_JAVA_DIR = Path("catvod/src/main/java/com/github/catvod/wasm")
EXPECTED_ADAPTED_JAVA = {
    "WasmMemory.java",
    "WasmModuleInfo.java",
    "WasmLimitException.java",
    "WasmStore.java",
    "WasmRuntime.java",
    "WasmValues.java",
    "WasmReferences.java",
    "WasmMemoryBudget.java",
}
EXPECTED_API = {
    "com/dylibso/chicory/runtime/Instance.class",
    "com/dylibso/chicory/runtime/InterpreterMachine.class",
    "com/dylibso/chicory/runtime/ImportFunction.class",
    "com/dylibso/chicory/runtime/Memory.class",
    "com/dylibso/chicory/wasm/Parser.class",
}

def sha256(data):
    return hashlib.sha256(data).hexdigest()

def require(condition, message):
    if not condition:
        raise ValueError(message)

def verify(root=ROOT):
    root = Path(root)
    folder = root / "third_party/wasm"
    lock = json.loads((folder / "lock.json").read_text())
    require(lock["sources"]["chicory"]["commit"] == PINNED_SOURCE,"Unpinned WASM source")
    for source in lock["sources"].values():
        require(re.fullmatch(r"[0-9a-f]{40}",source["commit"]),"Incomplete source commit")
    for name, expected in lock["licenses"].items():
        path = folder / name
        require(path.is_file(),"Missing WASM license: " + name)
        require(sha256(path.read_bytes()) == expected,"WASM license mismatch: " + name)
    require("upstream_java_sha256" not in lock,"Ambiguous upstream_java_sha256 field is disallowed")
    adapted = lock.get("adapted_java_sha256")
    require(isinstance(adapted, dict) and set(adapted.keys()) == EXPECTED_ADAPTED_JAVA,"Unexpected adapted Java lock inventory")
    java_dir = root / ADAPTED_JAVA_DIR
    require(java_dir.is_dir(),"Missing adapted Java source directory")
    actual_java = {entry.name for entry in java_dir.iterdir() if entry.is_file() and entry.suffix == ".java"}
    require(actual_java == EXPECTED_ADAPTED_JAVA,"Unexpected adapted Java source set")
    for name, expected in adapted.items():
        require(isinstance(expected, str) and re.fullmatch(r"[0-9a-f]{64}", expected),"Malformed adapted Java SHA-256: " + name)
        source_path = java_dir / name
        require(source_path.is_file(),"Missing adapted Java source: " + name)
        require(sha256(source_path.read_bytes()) == expected,"Mismatched adapted Java SHA-256: " + name)
    path = root / lock["artifact"]["path"]
    data = path.read_bytes()
    require(sha256(data) == lock["artifact"]["sha256"],"WASM artifact SHA-256 mismatch")
    require(len(data) == lock["artifact"]["bytes"],"WASM artifact size mismatch")
    with zipfile.ZipFile(path) as archive:
        names = set(archive.namelist())
        require(EXPECTED_API <= names,"WASM runtime API is missing")
        require(not any(name.endswith((".so",".dll",".dylib")) for name in names),"Unexpected native WASM library")
        require(not any(name.startswith("com/fongmi/quickjs/") for name in names),"Unexpected replacement QuickJS engine")
        manifest = archive.read("META-INF/MANIFEST.MF").decode().replace("\r\n ","").replace("\n ","")
        require("Chicory-Source: " + PINNED_SOURCE in manifest,"WASM manifest source mismatch")
        require(archive.read("META-INF/licenses/chicory/LICENSE") == (folder / "LICENSE-Chicory.txt").read_bytes(),"Embedded WASM license mismatch")
        classes = [name for name in names if name.endswith(".class")]
        for name in classes:
            content = archive.read(name)
            require(content[:4] == bytes.fromhex("cafebabe"),"Malformed Java class: " + name)
            require(int.from_bytes(content[6:8],"big") <= 61,"WASM class requires newer than Java17: " + name)
    return {"source_commit":PINNED_SOURCE,"sha256":sha256(data),"bytes":len(data),"classes":len(classes),"native_libraries":0,"adapted_java_files":len(adapted)}

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root",type=Path,default=ROOT)
    args = parser.parse_args()
    print(json.dumps(verify(args.root),indent=2))
