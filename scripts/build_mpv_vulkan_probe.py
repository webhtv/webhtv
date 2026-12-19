#!/usr/bin/env python3
"""Build the standalone Vulkan probe, or run its deterministic host tests."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "build" / "mpv-vulkan-probe"
SOURCE = ROOT / "app" / "src" / "main" / "cpp" / "mpv_vulkan_probe.cpp"
TEST = SOURCE.parent / "tests" / "mpv_vulkan_probe_test.cpp"
EXPORT = "Java_is_xyz_mpv_VulkanCapabilities_probeNative"
ABIS = {
    "arm64-v8a": ("aarch64-linux-android", "arm64_v8a", "AArch64"),
    "armeabi-v7a": ("armv7a-linux-androideabi", "armeabi_v7a", "ARM"),
}


def run(command, **kwargs):
    result = subprocess.run([str(value) for value in command], cwd=ROOT,
                            text=True, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, **kwargs)
    if result.returncode:
        raise RuntimeError(f"command failed ({result.returncode}): {subprocess.list2cmdline([str(x) for x in command])}\n{result.stdout}")
    return result.stdout


def toolchain():
    lock = json.loads((ROOT / "third_party" / "mpv-native-lock.json").read_text(encoding="utf-8"))
    version = lock["android"]["ndk_version"]
    api = int(lock["android"]["api_level"])
    if version != "29.0.14206865" or api != 24:
        raise RuntimeError("probe build requires the approved NDK 29.0.14206865 / API 24 lock")
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        props = ROOT / "local.properties"
        if props.is_file():
            for line in props.read_text(encoding="utf-8").splitlines():
                if line.startswith("sdk.dir="):
                    sdk = line.split("=", 1)[1].replace("\\:", ":").replace("\\\\", "\\")
                    break
    if not sdk:
        system = platform.system()
        sdk = str(Path(os.environ.get("LOCALAPPDATA", "")) / "Android" / "Sdk") if system == "Windows" else str(Path.home() / ("Library/Android/sdk" if system == "Darwin" else "Android/Sdk"))
    ndk = Path(os.environ.get("ANDROID_NDK_HOME") or os.environ.get("ANDROID_NDK_ROOT") or Path(sdk) / "ndk" / version)
    if not (ndk / "source.properties").is_file() or not re.search(r"Pkg.Revision\s*=\s*" + re.escape(version) + r"\s*(?:$|\n)", (ndk / "source.properties").read_text(encoding="utf-8")):
        raise RuntimeError(f"expected NDK {version}: {ndk}")
    host = {"Windows": "windows-x86_64", "Linux": "linux-x86_64", "Darwin": "darwin-x86_64"}.get(platform.system())
    if not host:
        raise RuntimeError("unsupported host")
    directory = ndk / "toolchains" / "llvm" / "prebuilt" / host
    suffix = ".exe" if platform.system() == "Windows" else ""
    compiler = directory / "bin" / ("clang++" + suffix)
    readelf = directory / "bin" / ("llvm-readelf" + suffix)
    if not compiler.is_file() or not readelf.is_file():
        raise RuntimeError(f"incomplete NDK toolchain: {directory}")
    return directory, compiler, readelf, api


def host_tests(directory):
    OUTPUT.mkdir(parents=True, exist_ok=True)
    executable = OUTPUT / ("mpv_vulkan_probe_test.exe" if platform.system() == "Windows" else "mpv_vulkan_probe_test")
    if platform.system() == "Windows":
        installer = Path(os.environ.get("ProgramFiles(x86)", "C:/Program Files (x86)")) / "Microsoft Visual Studio" / "Installer" / "vswhere.exe"
        vs = Path(run([installer, "-products", "*", "-latest", "-property", "installationPath"]).strip())
        candidates = sorted((vs / "VC" / "Tools" / "MSVC").glob("*"))
        if not candidates:
            raise RuntimeError("MSVC host compiler not found")
        vc = candidates[-1]
        kits = Path(os.environ.get("WindowsSdkDir", str(Path(os.environ.get("ProgramFiles(x86)", "C:/Program Files (x86)")) / "Windows Kits" / "10")))
        versions = sorted((kits / "Include").glob("10.*"))
        if not versions:
            raise RuntimeError("Windows SDK host headers not found")
        sdk_version = versions[-1].name
        headers = OUTPUT / "host-headers"
        headers.mkdir(exist_ok=True)
        for name in ("vulkan", "vk_video"):
            shutil.copytree(directory / "sysroot" / "usr" / "include" / name,
                            headers / name, dirs_exist_ok=True)
        env = os.environ.copy()
        env["PATH"] = str(vc / "bin" / "Hostx64" / "x64") + os.pathsep + env.get("PATH", "")
        env["INCLUDE"] = ";".join(str(p) for p in [vc / "include", *[kits / "Include" / sdk_version / n for n in ("ucrt", "shared", "um")]])
        env["LIB"] = ";".join(str(p) for p in [vc / "lib" / "x64", *[kits / "Lib" / sdk_version / n / "x64" for n in ("ucrt", "um")]])
        command = [vc / "bin" / "Hostx64" / "x64" / "cl.exe", "/nologo", "/std:c++17", "/EHsc", "/W4", "/WX", f"/I{headers}", TEST, f"/Fo{OUTPUT / 'mpv_vulkan_probe_test.obj'}", f"/Fe{executable}"]
        compiled = run(command, env=env)
    else:
        compiler = os.environ.get("CXX") or shutil.which("clang++") or shutil.which("c++")
        if not compiler:
            raise RuntimeError("a host C++17 compiler is needed for --test")
        compiled = run([compiler, "-std=c++17", "-Wall", "-Wextra", "-Werror", "-idirafter", directory / "sysroot" / "usr" / "include", TEST, "-o", executable])
    (OUTPUT / "host_compile.log").write_text(compiled, encoding="utf-8")
    result = run([executable])
    (OUTPUT / "host_test.log").write_text(result, encoding="utf-8")
    print(result.strip())


def verify(readelf, library, abi):
    headers = run([readelf, "-h", library])
    dynamic = run([readelf, "-d", library])
    symbols = run([readelf, "--dyn-syms", "--wide", library])
    if not re.search(r"Machine:\s+" + re.escape(ABIS[abi][2]) + r"\b", headers):
        raise RuntimeError(f"wrong ELF machine for {abi}")
    if "Library soname: [libmpv_vulkan_probe.so]" not in dynamic:
        raise RuntimeError("probe SONAME is missing")
    needed = re.findall(r"Shared library: \[([^]]+)\]", dynamic)
    if not needed or set(needed) - {"libdl.so", "libc.so", "libm.so"}:
        raise RuntimeError(f"unexpected probe dependencies: {needed}")
    if not re.search(r"GLOBAL\s+DEFAULT\s+\d+\s+" + EXPORT + r"\b", symbols):
        raise RuntimeError("JNI export is missing")
    (library.parent / "elf.txt").write_text(headers + dynamic + symbols, encoding="utf-8")
    return needed


def build(compiler, readelf, api, abi, install):
    triple, flavor, _ = ABIS[abi]
    destination = OUTPUT / abi
    destination.mkdir(parents=True, exist_ok=True)
    temporary = destination / "libmpv_vulkan_probe.tmp.so"
    library = destination / "libmpv_vulkan_probe.so"
    command = [compiler, f"--target={triple}{api}", "-std=c++17", "-O2", "-fPIC", "-shared", "-fno-exceptions", "-fno-rtti", "-fvisibility=hidden", "-nostdlib++", "-Wall", "-Wextra", "-Werror", "-Wl,--no-undefined", "-Wl,--build-id=sha1", "-Wl,-z,max-page-size=16384", "-Wl,-soname,libmpv_vulkan_probe.so", SOURCE, "-ldl", "-o", temporary]
    log = run(command)
    temporary.replace(library)
    (destination / "compile.log").write_text(subprocess.list2cmdline([str(x) for x in command]) + "\n" + log, encoding="utf-8")
    needed = verify(readelf, library, abi)
    if install:
        target = ROOT / "app" / "src" / flavor / "jniLibs" / abi / library.name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(library, target)
    print(json.dumps({"abi": abi, "bytes": library.stat().st_size, "sha256": hashlib.sha256(library.read_bytes()).hexdigest(), "soname": library.name, "needed": needed, "jni": EXPORT, "installed": install}))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi", choices=[*ABIS, "all"], default="all")
    parser.add_argument("--install", action="store_true", help="install both/matching ABI probe into its jniLibs")
    parser.add_argument("--test", action="store_true", help="run host behavior tests; build only when --install is also present")
    args = parser.parse_args()
    directory, compiler, readelf, api = toolchain()
    if args.test:
        host_tests(directory)
    if not args.test or args.install:
        for abi in ABIS if args.abi == "all" else [args.abi]:
            build(compiler, readelf, api, abi, args.install)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        print(f"error: {error}", file=sys.stderr)
        sys.exit(1)
