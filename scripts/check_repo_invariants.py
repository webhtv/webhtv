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


def check_test_framework_dependencies(errors: list[str]) -> None:
    gradle = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')
    gradle = re.sub(r"/\*.*?\*/", "", gradle, flags=re.DOTALL)
    gradle = re.sub(r"^\s*//.*$", "", gradle, flags=re.MULTILINE)
    declarations = re.findall(
        r"""^\s*(\w+Implementation)\s+(?:\(\s*)?["']([^"']+)["']""",
        gradle, flags=re.MULTILINE)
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
                if match and not any(scope in scopes and coordinate.startswith(artifact + ':')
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


def _strip_java_comments(source: str) -> str:
    def blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    return re.sub(r"/\*.*?\*/|//[^\n]*", blank, source, flags=re.DOTALL)


def _extract_brace_block(source: str, open_idx: int) -> str:
    depth = 0
    in_str = None
    escaped = False
    for idx in range(open_idx, len(source)):
        ch = source[idx]
        if in_str:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == in_str:
                in_str = None
            continue
        if ch in ('"', "'"):
            in_str = ch
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return source[open_idx:idx + 1]
    return source[open_idx:]


def check_renderers_factory_secondary_forwarding(errors: list[str]) -> None:
    main_java = ROOT / "app/src/main/java"
    if not main_java.is_dir():
        return
    method_re = re.compile(r"\bRenderersFactory\s+[A-Za-z_]\w*\s*\([^)]*\)\s*\{", re.DOTALL)
    assign_lambda_re = re.compile(r"\bRenderersFactory\s+[A-Za-z_]\w*\s*=\s*\([^)]*\)\s*->")
    return_lambda_re = re.compile(r"\breturn\s*\([^)]*\)\s*->")
    anon_re = re.compile(r"\bnew\s+RenderersFactory\s*\(\s*\)\s*\{")
    secondary_re = re.compile(r"\bcreateSecondaryRenderer\s*\(")
    for java_file in sorted(main_java.rglob("*.java")):
        raw = java_file.read_text(encoding="utf-8", errors="ignore")
        if "RenderersFactory" not in raw:
            continue
        text = _strip_java_comments(raw)
        rel = java_file.relative_to(ROOT)
        for match in assign_lambda_re.finditer(text):
            line = text.count("\n", 0, match.start()) + 1
            errors.append(
                f"{rel}:{line}: RenderersFactory lambda silently drops default createSecondaryRenderer(). "
                "Use an explicit `new RenderersFactory()` overriding createSecondaryRenderer(...) or extend DefaultRenderersFactory."
            )
        for match in method_re.finditer(text):
            body = _extract_brace_block(text, match.end() - 1)
            for lam in return_lambda_re.finditer(body):
                line = text.count("\n", 0, match.end() - 1 + lam.start()) + 1
                errors.append(
                    f"{rel}:{line}: RenderersFactory method returns a lambda, silently dropping createSecondaryRenderer(). "
                    "Use an explicit `new RenderersFactory()` overriding createSecondaryRenderer(...) to forward to the wrapped factory."
                )
        for match in anon_re.finditer(text):
            body = _extract_brace_block(text, match.end() - 1)
            if not secondary_re.search(body):
                line = text.count("\n", 0, match.start()) + 1
                errors.append(
                    f"{rel}:{line}: anonymous `new RenderersFactory()` omits createSecondaryRenderer(...). "
                    "Override createSecondaryRenderer(...) and forward it to the wrapped RenderersFactory so Exo prewarming stays intact."
                )


def main() -> int:
    errors: list[str] = []
    check_skill_mirror(errors)
    check_duplicate_flavor_tests(errors)
    check_javax_tools_imports(errors)
    check_test_framework_dependencies(errors)
    check_renderers_factory_secondary_forwarding(errors)
    check_gitignore_cxx(errors)
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print("PASS: all repository invariants satisfied (skill mirror, flavor test dedup, test classpaths, .cxx gitignore).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
