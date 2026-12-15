#!/usr/bin/env python3
"""Repository-wide invariant checks run identically locally and in CI."""

from __future__ import annotations

import filecmp
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent


def check_skill_mirror(errors: list[str]) -> None:
    canonical = ROOT / ".codex/skills/upstream-integration-governor"
    mirror = ROOT / "webhome-devkit/skills/upstream-integration-governor"
    if not canonical.is_dir() or not mirror.is_dir():
        errors.append("Skill mirror check failed: missing canonical or mirror directory.")
        return
    c_files = sorted(p.relative_to(canonical) for p in canonical.rglob("*") if p.is_file())
    m_files = sorted(p.relative_to(mirror) for p in mirror.rglob("*") if p.is_file())
    if c_files != m_files:
        missing = sorted(set(c_files) - set(m_files))
        extra = sorted(set(m_files) - set(c_files))
        errors.append(
            f"Skill mirror drift between {canonical.relative_to(ROOT)} and {mirror.relative_to(ROOT)}: "
            f"missing={[str(p) for p in missing]} extra={[str(p) for p in extra]}. "
            "Sync via: rsync -a --delete .codex/skills/upstream-integration-governor/ webhome-devkit/skills/upstream-integration-governor/"
        )
        return
    for rel in c_files:
        if not filecmp.cmp(canonical / rel, mirror / rel, shallow=False):
            errors.append(
                f"Skill mirror byte mismatch: {rel}. "
                "Copy from canonical .codex/skills/upstream-integration-governor/ to webhome-devkit/skills/upstream-integration-governor/."
            )


def check_duplicate_flavor_tests(errors: list[str]) -> None:
    leanback = ROOT / "app/src/testLeanback"
    mobile = ROOT / "app/src/testMobile"
    if not leanback.is_dir() or not mobile.is_dir():
        return
    for lb_file in sorted(leanback.rglob("*.java")):
        rel = lb_file.relative_to(leanback)
        mb_file = mobile / rel
        if mb_file.is_file() and filecmp.cmp(lb_file, mb_file, shallow=False):
            errors.append(
                f"Byte-identical test duplicated in testLeanback and testMobile: {rel}. "
                f"Move to shared app/src/test/{rel} (single source of truth)."
            )


def test_source_sets() -> list[pathlib.Path]:
    return sorted(path for path in (ROOT / 'app/src').iterdir()
                  if path.is_dir() and path.name.startswith(('test', 'androidTest')))


def load_version_catalog_libraries() -> dict[str, str]:
    catalog_path = ROOT / 'gradle/libs.versions.toml'
    if not catalog_path.is_file():
        return {}
    libraries: dict[str, str] = {}
    in_libraries = False
    for raw_line in catalog_path.read_text(encoding='utf-8').splitlines():
        line = raw_line.split('#', 1)[0].strip()
        if not line:
            continue
        if line.startswith('['):
            in_libraries = (line == '[libraries]')
            continue
        if not in_libraries:
            continue
        m = re.match(r'^([A-Za-z0-9_-]+)\s*=\s*(.+)$', line)
        if not m:
            continue
        alias = 'libs.' + re.sub(r'[-_]+', '.', m.group(1))
        rhs = m.group(2).strip()
        module_match = re.search(r'module\s*=\s*["\']([^"\']+)["\']', rhs)
        if module_match:
            libraries[alias] = module_match.group(1)
            continue
        group_match = re.search(r'group\s*=\s*["\']([^"\']+)["\']', rhs)
        name_match = re.search(r'name\s*=\s*["\']([^"\']+)["\']', rhs)
        if group_match and name_match:
            libraries[alias] = f'{group_match.group(1)}:{name_match.group(1)}'
            continue
        str_match = re.match(r'^["\']([^"\']+)["\']$', rhs)
        if str_match:
            libraries[alias] = str_match.group(1)
    return libraries


def check_test_framework_dependencies(errors: list[str]) -> None:
    gradle = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')
    gradle = re.sub(r"/\*.*?\*/", "", gradle, flags=re.DOTALL)
    gradle = re.sub(r"^\s*//.*$", "", gradle, flags=re.MULTILINE)
    declarations = re.findall(
        r"""^\s*(\w+Implementation)\s+(?:\(\s*)?["']([^"']+)["']""",
        gradle, flags=re.MULTILINE)
    catalog = load_version_catalog_libraries()
    for scope, alias in re.findall(
            r"^\s*(\w+Implementation)\s+(?:\(\s*)?(libs\.[A-Za-z0-9_.]+)",
            gradle, flags=re.MULTILINE):
        coordinate = catalog.get(alias)
        if coordinate:
            declarations.append((scope, coordinate))
    for source_set in test_source_sets():
        for java in sorted(source_set.rglob('*.java')):
            text = java.read_text(encoding='utf-8')
            requirements = []
            if source_set.name.startswith('androidTest'):
                requirements = [
                    ('androidx.test.core.', 'androidx.test:core'),
                    ('androidx.test.ext.junit.', 'androidx.test.ext:junit'),
                ]
                scopes = {'androidTestImplementation', source_set.name + 'Implementation'}
            else:
                requirements = [('org.robolectric.', 'org.robolectric:robolectric')]
                scopes = {'testImplementation', source_set.name + 'Implementation'}
            for package, artifact in requirements:
                match = re.search(r"^\s*import\s+(?:static\s+)?" + re.escape(package),
                                  text, flags=re.MULTILINE)
                if match and not any(scope in scopes and (coordinate == artifact or coordinate.startswith(artifact + ':'))
                                     for scope, coordinate in declarations):
                    line = text.count(chr(10), 0, match.start()) + 1
                    guidance = ('Use the existing InstrumentationRegistry/startActivitySync fixture or '
                                if source_set.name.startswith('androidTest') else '')
                    target_scope = "androidTestImplementation" if source_set.name.startswith("androidTest") else "testImplementation"
                    errors.append(
                        f"{java.relative_to(ROOT)}:{line}: `{package}` requires `{artifact}` on "
                        f"`{target_scope}` (or `{source_set.name}Implementation`). "
                        f"{guidance}declare that dependency in app/build.gradle; another flavor is not enough.")



def check_javax_tools_imports(errors: list[str]) -> None:
    pattern = re.compile(r"^\s*import\s+javax\.tools\.", re.MULTILINE)
    for src_dir in test_source_sets():
        for java_file in sorted(src_dir.rglob("*.java")):
            text = java_file.read_text(encoding="utf-8", errors="ignore")
            if pattern.search(text):
                errors.append(
                    f"Direct `import javax.tools.*` in {java_file.relative_to(ROOT)} breaks Android compile classpath. "
                    "Load via Class.forName(\"javax.tools.ToolProvider\") at JVM test runtime instead."
                )


def check_gitignore_cxx(errors: list[str]) -> None:
    gi = (ROOT / ".gitignore").read_text(encoding="utf-8").splitlines()
    if ".cxx/" not in [line.strip() for line in gi]:
        errors.append(".gitignore must include `.cxx/` so AGP/CMake caches do not pollute git status or task_guard.")


def main() -> int:
    errors: list[str] = []
    check_skill_mirror(errors)
    check_duplicate_flavor_tests(errors)
    check_javax_tools_imports(errors)
    check_test_framework_dependencies(errors)
    check_gitignore_cxx(errors)
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print("PASS: all repository invariants satisfied (skill mirror, flavor test dedup, test classpaths, .cxx gitignore).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
