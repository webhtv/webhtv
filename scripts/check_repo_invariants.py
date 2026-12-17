#!/usr/bin/env python3
"""Repository-wide invariant checks run identically locally and in CI."""

from __future__ import annotations

import filecmp
import hashlib
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
FULL_HASH_RE = re.compile(r"^[0-9a-fA-F]{40}$")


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


def check_webhome_shared_scripts(errors: list[str]) -> None:
    hp = ROOT / "webhome-devkit/skills/webhome-homepage-builder/scripts"
    ext = ROOT / "webhome-devkit/skills/webhome-extension-builder/scripts"
    if not hp.is_dir() or not ext.is_dir():
        return
    for name in ("check_webhome_compat.py", "probe_webhome_target.py"):
        a = hp / name
        b = ext / name
        if not a.is_file() or not b.is_file():
            errors.append(
                f"WebHome shared script missing: {name} must exist in both "
                "webhome-homepage-builder/scripts and webhome-extension-builder/scripts."
            )
        elif not filecmp.cmp(a, b, shallow=False):
            errors.append(
                f"WebHome shared script drift: {name} differs between homepage and extension skills. "
                f"Copy {a.relative_to(ROOT)} to {b.relative_to(ROOT)}."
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


def _strip_java_comments(source: str) -> str:
    def blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    return re.sub(r"/\*.*?\*/|//[^\n]*", blank, source, flags=re.DOTALL)


def _strip_java_comments_and_strings(source: str) -> str:
    def blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    return re.sub(
        r"""/\*.*?\*/|//[^\n]*|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'""",
        blank,
        source,
        flags=re.DOTALL,
    )


def check_no_silent_flavor_test_returns(errors: list[str]) -> None:
    test_method_re = re.compile(
        r"@(?:org\.junit\.)?Test\b(?:\s*@[A-Za-z_][\w.]*(?:\([^)]*\))?|\s+(?:public|protected|private|final|static|synchronized))*\s+void\s+([A-Za-z_]\w*)\s*\([^)]*\)(?:\s+throws\s+[\w.,\s]+)?\s*\{",
        re.DOTALL,
    )
    silent_return_re = re.compile(
        r"\bif\s*\(\s*!?\s*(?:[A-Za-z_][\w.]*\.)?Util\.isLeanback\s*\(\s*\)\s*\)\s*(?:\{\s*return\s*;\s*\}|return\s*;)"
    )
    for src_dir in test_source_sets():
        for java_file in sorted(src_dir.rglob("*.java")):
            raw = java_file.read_text(encoding="utf-8", errors="ignore")
            if "isLeanback" not in raw or "Test" not in raw:
                continue
            text = _strip_java_comments_and_strings(raw)
            rel = java_file.relative_to(ROOT)
            for match in test_method_re.finditer(text):
                method_name = match.group(1)
                open_idx = match.end() - 1
                body = _extract_brace_block(text, open_idx)
                for hit in silent_return_re.finditer(body):
                    line = text.count("\n", 0, open_idx + hit.start()) + 1
                    errors.append(
                        f"{rel}:{line}: @Test `{method_name}` silently returns on Util.isLeanback() and reports a false pass. "
                        "Use org.junit.Assume.assumeTrue/assumeFalse so an inapplicable flavor is reported as skipped."
                    )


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


def check_lockfile_integrity(errors: list[str]) -> None:
    third_party = ROOT / "third_party"
    if not third_party.is_dir():
        return
    for lock_file in sorted(third_party.glob("*lock*.json")):
        rel_lock = lock_file.relative_to(ROOT)
        try:
            data = json.loads(lock_file.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            errors.append(f"{rel_lock}: invalid JSON lockfile ({exc}).")
            continue

        def walk(obj: object, prefix: str = "") -> None:
            if isinstance(obj, dict):
                local_key = next((k for k in ("path", "archive", "header") if isinstance(obj.get(k), str) and obj[k].startswith("third_party/")), None)
                if local_key is not None:
                    rel_target = obj[local_key]
                    target = ROOT / rel_target
                    if not target.is_file():
                        errors.append(f"{rel_lock}{prefix}: referenced local artifact missing: {rel_target}.")
                    elif isinstance(obj.get("sha256"), str):
                        actual = hashlib.sha256(target.read_bytes()).hexdigest()
                        expected = obj["sha256"].lower()
                        if actual != expected:
                            errors.append(
                                f"{rel_lock}{prefix}: sha256 mismatch for {rel_target} "
                                f"(expected {expected}, actual {actual}). Update the lockfile or restore the artifact."
                            )
                for key, val in obj.items():
                    if isinstance(val, str) and (key in ("commit", "revision") or key.endswith("_commit") or key.endswith("_revision")):
                        if key == "ffmpeg4_config_revision":
                            continue
                        if not FULL_HASH_RE.fullmatch(val):
                            errors.append(
                                f"{rel_lock}{prefix}.{key}: expected full 40-character commit hash, got {val!r}."
                            )
                    else:
                        walk(val, f"{prefix}.{key}")
            elif isinstance(obj, list):
                for idx, item in enumerate(obj):
                    if isinstance(item, str) and item.startswith("third_party/"):
                        if not (ROOT / item).is_file():
                            errors.append(f"{rel_lock}{prefix}[{idx}]: referenced local artifact missing: {item}.")
                    else:
                        walk(item, f"{prefix}[{idx}]")

        walk(data)


def check_verification_script_portability(errors: list[str]) -> None:
    patterns = (
        'scripts/test*.sh', 'scripts/verify*.sh', '.codex/scripts/*.sh',
        '.codex/skills/upstream-integration-governor/scripts/*.sh',
        'webhome-devkit/skills/upstream-integration-governor/scripts/*.sh',
    )
    token_re = re.compile(r'''\\\n|#[^\n]*|\n|<<<|<<-?|[;&|(){}<>]|(?:"(?:\\.|[^"\\])*"|'[^']*'|`[^`]*`|\\[^\n]|[^\s;&|(){}<>'"`\\])+''')
    substitution_re = re.compile(r'''\$\((.*?)\)|`([^`]*)`''', re.DOTALL)
    atom_re = re.compile(r'''"(?:\\.|[^"\\])*"|'[^']*'|`[^`]*`|[^'"`]+''')

    def scan(source: str, path: pathlib.Path, first_line: int = 1) -> None:
        command = True
        redirect = ''
        heredocs: list[tuple[str, bool]] = []
        position = 0
        line = first_line
        while match := token_re.search(source, position):
            line += source.count(chr(10), position, match.start())
            token = match.group()
            token_line = line
            line += token.count(chr(10))
            position = match.end()
            if token == '\\' + chr(10) or token.startswith('#'):
                continue
            if token == chr(10):
                for delimiter, strip_tabs in heredocs:
                    while position < len(source):
                        end = source.find(chr(10), position)
                        end = len(source) if end < 0 else end + 1
                        body_line = source[position:end].rstrip(chr(10))
                        position = end
                        line += 1
                        if (body_line.lstrip(chr(9)) if strip_tabs else body_line) == delimiter:
                            break
                heredocs.clear()
                command = True
                continue
            if token in ('<', '>', '<<', '<<-', '<<<'):
                redirect = token
                continue
            if token in (';', '&', '|', '(', ')', '{', '}'):
                command = True
                continue
            atoms = list(atom_re.finditer(token))
            executable = ''.join(' ' * len(atom.group()) if atom.group().startswith("'") else
                                 re.sub(r'\\.', lambda m: ' ' * len(m.group()), atom.group())
                                 if atom.group().startswith('"') else atom.group()
                                 for atom in atoms)
            for substitution in substitution_re.finditer(executable):
                offset = substitution.start() + (2 if substitution[1] is not None else 1)
                scan(substitution[1] if substitution[1] is not None else substitution[2], path,
                     token_line + token.count(chr(10), 0, offset))
            word = ''.join(atom.group()[1:-1] if atom.group().startswith(('"', "'")) else atom.group()
                           for atom in atoms)
            if redirect:
                if redirect in ('<<', '<<-'):
                    heredocs.append((word, redirect == '<<-'))
                redirect = ''
                continue
            if not command:
                continue
            if word in ('if', 'then', 'elif', 'else', 'while', 'until', 'do', '!'):
                continue
            if re.match(r'^[A-Za-z_]\w*=', word):
                continue
            command = False
            if pathlib.PurePosixPath(word).name == 'rg':
                errors.append(
                    f'{path.relative_to(ROOT).as_posix()}:{token_line}: mandatory verification depends on unprovisioned rg. '
                    'Use grep -Fq for literal searches or grep -Eq for regular expressions instead.')

    for path in sorted({path for pattern in patterns for path in ROOT.glob(pattern) if path.is_file()}):
        scan(path.read_text(encoding='utf-8'), path)


def check_player_sheet_parent_bounds(errors: list[str]) -> None:
    owner = pathlib.Path("app/src/main/java/com/fongmi/android/tv/ui/dialog/PlayerSheetLayout.java")
    invocation = re.compile(r"\bsetExpandedOffset\s*\(")
    for flavor in ("main", "mobile", "leanback"):
        java_root = ROOT / "app/src" / flavor / "java"
        if not java_root.is_dir():
            continue
        for java_file in sorted(java_root.rglob("*.java")):
            if java_file.relative_to(ROOT) == owner:
                continue
            source = java_file.read_text(encoding="utf-8", errors="ignore")
            if "setExpandedOffset" not in source:
                continue
            source_without_comments = _strip_java_comments(source)
            for match in invocation.finditer(source_without_comments):
                line = source_without_comments.count("\n", 0, match.start()) + 1
                errors.append(
                    f"{java_file.relative_to(ROOT).as_posix()}:{line}: direct BottomSheetBehavior.setExpandedOffset bypasses the measured parent window. "
                    "Use PlayerSheetLayout.expandWithinParent(...) from the shared dialog module.")


def check_governance_trailing_whitespace(errors: list[str]) -> None:
    targets: list[pathlib.Path] = []
    agents = ROOT / "AGENTS.md"
    if agents.is_file():
        targets.append(agents)
    skill_dir = ROOT / ".codex/skills/upstream-integration-governor"
    if skill_dir.is_dir():
        targets.extend(sorted(p for p in skill_dir.rglob("*") if p.is_file()))
    for path in targets:
        for lineno, line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
            if line.endswith((" ", "\t")):
                errors.append(
                    f"{path.relative_to(ROOT)}:{lineno}: trailing whitespace in governance file. Strip trailing spaces/tabs."
                )
                break


def main() -> int:
    errors: list[str] = []
    check_skill_mirror(errors)
    check_webhome_shared_scripts(errors)
    check_duplicate_flavor_tests(errors)
    check_javax_tools_imports(errors)
    check_test_framework_dependencies(errors)
    check_no_silent_flavor_test_returns(errors)
    check_renderers_factory_secondary_forwarding(errors)
    check_lockfile_integrity(errors)
    check_governance_trailing_whitespace(errors)
    check_verification_script_portability(errors)
    check_player_sheet_parent_bounds(errors)
    check_gitignore_cxx(errors)
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print("PASS: all repository invariants satisfied (skill mirror, webhome scripts, flavor test dedup, test classpaths, RenderersFactory, lockfiles, governance hygiene, verification portability, parent-bounded player sheets, .cxx gitignore).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
