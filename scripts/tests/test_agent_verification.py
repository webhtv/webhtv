"""Historical source-set regressions for repository verification."""

from __future__ import annotations

import contextlib
import io
import os
import pathlib
import shlex
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from scripts import check_repo_invariants as invariants
from scripts import run_logged_check as runner


class TestSourceSetDependencies(unittest.TestCase):
    def check(self, source_set: str, source: str, dependencies: str = '', catalog: str = '') -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for path in ('.codex/skills/upstream-integration-governor',
                         'webhome-devkit/skills/upstream-integration-governor'):
                (root / path).mkdir(parents=True)
            (root / '.gitignore').write_text('.cxx/' + chr(10), encoding='utf-8')
            java = root / 'app/src' / source_set / 'java/RegressionTest.java'
            java.parent.mkdir(parents=True)
            java.write_text(source, encoding='utf-8')
            (root / 'app/build.gradle').write_text(dependencies, encoding='utf-8')
            if catalog:
                toml = root / 'gradle/libs.versions.toml'
                toml.parent.mkdir(parents=True)
                toml.write_text(catalog, encoding='utf-8')
            output = io.StringIO()
            with patch.object(invariants, 'ROOT', root):
                with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                    code = invariants.main()
            return code, output.getvalue()

    def test_android_test_rejects_jdk_compiler_import(self):
        # Same direct import that broke the 2026-12-05 VOD tests.
        code, message = self.check('androidTest', 'import javax.tools.ToolProvider;')
        self.assertEqual(1, code)
        self.assertIn('Class.forName', message)

    def test_5561_activity_scenario_requires_declared_core(self):
        code, message = self.check('androidTest', 'import androidx.test.core.app.ActivityScenario;',
                                   "androidTestImplementation 'androidx.test:runner:1.7.0'")
        self.assertEqual(1, code)
        self.assertIn('androidx.test:core', message)
        self.assertIn('InstrumentationRegistry', message)

    def test_5561_android_junit4_requires_declared_ext(self):
        code, message = self.check('androidTest', 'import androidx.test.ext.junit.runners.AndroidJUnit4;')
        self.assertEqual(1, code)
        self.assertIn('androidx.test.ext:junit', message)

    def test_shared_robolectric_rejects_flavor_only_dependency(self):
        # d22a709547 moved exactly this dependency to testImplementation.
        code, message = self.check('test', 'import org.robolectric.Robolectric;',
                                   "testLeanbackImplementation 'org.robolectric:robolectric:4.16'")
        self.assertEqual(1, code)
        self.assertIn('testImplementation', message)

    def test_supported_instrumentation_registry_does_not_need_core(self):
        code, _ = self.check('androidTest', 'import androidx.test.platform.app.InstrumentationRegistry;',
                             "androidTestImplementation 'androidx.test:runner:1.7.0'")
        self.assertEqual(0, code)

    def test_explicit_dependencies_allow_framework_imports(self):
        code, _ = self.check('androidTest', chr(10).join([
            'import androidx.test.core.app.ActivityScenario;',
            'import androidx.test.ext.junit.runners.AndroidJUnit4;']), chr(10).join([
            "androidTestImplementation 'androidx.test:core:1.7.0'",
            "androidTestImplementation 'androidx.test.ext:junit:1.3.0'"]))
        self.assertEqual(0, code)

    def test_comment_is_not_a_declared_dependency(self):
        code, _ = self.check('androidTest', 'import androidx.test.core.app.ActivityScenario;',
                             "// androidTestImplementation 'androidx.test:core:1.7.0'")
        self.assertEqual(1, code)

    def test_shared_robolectric_allows_shared_dependency(self):
        code, _ = self.check('test', 'import org.robolectric.Robolectric;',
                             "testImplementation 'org.robolectric:robolectric:4.16'")
        self.assertEqual(0, code)

    def test_version_catalog_aliases_resolve_for_matching_scope_only(self):
        catalog = chr(10).join([
            '[libraries]',
            'androidx-test-core = { group = "androidx.test", name = "core", version.ref = "core" }',
            'androidx-test-ext-junit = { module = "androidx.test.ext:junit", version.ref = "ext" }',
        ])
        code, _ = self.check('androidTest', chr(10).join([
            'import androidx.test.core.app.ActivityScenario;',
            'import androidx.test.ext.junit.runners.AndroidJUnit4;',
        ]), chr(10).join([
            'androidTestImplementation libs.androidx.test.core',
            'androidTestImplementation libs.androidx.test.ext.junit',
        ]), catalog=catalog)
        self.assertEqual(0, code)
        code, _ = self.check('androidTest', 'import androidx.test.core.app.ActivityScenario;',
                             'testImplementation libs.androidx.test.core', catalog=catalog)
        self.assertEqual(1, code)
        code, _ = self.check('androidTest', 'import androidx.test.core.app.ActivityScenario;',
                             '// androidTestImplementation libs.androidx.test.core', catalog=catalog)
        self.assertEqual(1, code)


class TestFlavorTestCoverage(unittest.TestCase):
    def test_rejects_silent_flavor_return_in_all_test_source_sets(self):
        for source_set in ('test', 'testLeanback', 'testMobile', 'androidTest'):
            for condition in ('Util.isLeanback()', '!Util.isLeanback()'):
                with self.subTest(source_set=source_set, condition=condition):
                    source = '@org.junit.Test public void renders() { if (' + condition + ') { return; } }'
                    code, message = TestSourceSetDependencies().check(source_set, source)
                    self.assertEqual(1, code)
                    self.assertIn('RegressionTest.java', message)
                    self.assertIn('renders', message)
                    self.assertIn('Assume', message)
                    self.assertNotIn('RuntimeEnvironment.setQualifiers', message)

    def test_accepts_variant_aware_assertions_and_explicit_assumptions(self):
        for body in ('assertTrue(Util.isLeanback());',
                     'Assume.assumeTrue(Util.isLeanback()); assertTrue(visible);'):
            code, _ = TestSourceSetDependencies().check('test', '@Test public void renders() { ' + body + ' }')
            self.assertEqual(0, code)

    def test_ignores_helpers_comments_and_string_literals(self):
        source = chr(10).join([
            'public void helper() { if (Util.isLeanback()) return; }',
            '@Test public void renders() {',
            '// if (Util.isLeanback()) return;',
            '/* if (!Util.isLeanback()) return; */',
            'String example = "if (Util.isLeanback()) return;";',
            'assertTrue(visible);',
            '}',
        ])
        code, _ = TestSourceSetDependencies().check('test', source)
        self.assertEqual(0, code)


class TestRenderersFactorySecondaryForwarding(unittest.TestCase):
    def check_main(self, rel_path: str, source: str) -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for path in ('.codex/skills/upstream-integration-governor',
                         'webhome-devkit/skills/upstream-integration-governor'):
                (root / path).mkdir(parents=True)
            (root / '.gitignore').write_text('.cxx/' + chr(10), encoding='utf-8')
            (root / 'app/src').mkdir(parents=True)
            (root / 'app/build.gradle').write_text('', encoding='utf-8')
            java = root / 'app/src/main/java' / rel_path
            java.parent.mkdir(parents=True)
            java.write_text(source, encoding='utf-8')
            output = io.StringIO()
            with patch.object(invariants, 'ROOT', root):
                with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                    code = invariants.main()
            return code, output.getvalue()

    def test_rejects_historical_with_ass_observer_lambda(self):
        source = chr(10).join([
            'import androidx.media3.exoplayer.RenderersFactory;',
            'class ExoUtil {',
            '    private static RenderersFactory withAssObserver(RenderersFactory factory, Object session) {',
            '        if (session == null) return factory;',
            '        return (handler, video, audio, text, metadata) -> {',
            '            return factory.createRenderers(handler, video, audio, text, metadata);',
            '        };',
            '    }',
            '}',
        ])
        code, message = self.check_main('com/fongmi/android/tv/player/exo/ExoUtil.java', source)
        self.assertEqual(1, code)
        self.assertIn('createSecondaryRenderer', message)

    def test_rejects_historical_subtitle_session_lambda(self):
        source = chr(10).join([
            'import androidx.media3.exoplayer.RenderersFactory;',
            'public final class ExoSubtitleSession {',
            '    public RenderersFactory wrapRenderersFactory(RenderersFactory factory) {',
            '        return (eventHandler, video, audio, primaryText, metadata) -> {',
            '            return factory.createRenderers(eventHandler, video, audio, primaryText, metadata);',
            '        };',
            '    }',
            '}',
        ])
        code, message = self.check_main('com/fongmi/android/tv/player/exo/subtitle/ExoSubtitleSession.java', source)
        self.assertEqual(1, code)
        self.assertIn('createSecondaryRenderer', message)

    def test_rejects_anonymous_renderers_factory_without_secondary_override(self):
        source = chr(10).join([
            'import androidx.media3.exoplayer.RenderersFactory;',
            'class Wrapper {',
            '    RenderersFactory wrap(RenderersFactory factory) {',
            '        return new RenderersFactory() {',
            '            @Override public Renderer[] createRenderers(Handler h, Object v, Object a, Object t, Object m) {',
            '                return factory.createRenderers(h, v, a, t, m);',
            '            }',
            '        };',
            '    }',
            '}',
        ])
        code, message = self.check_main('com/fongmi/android/tv/player/exo/Wrapper.java', source)
        self.assertEqual(1, code)
        self.assertIn('createSecondaryRenderer', message)

    def test_accepts_anonymous_renderers_factory_forwarding_secondary(self):
        source = chr(10).join([
            'import androidx.media3.exoplayer.RenderersFactory;',
            'class Wrapper {',
            '    RenderersFactory wrap(RenderersFactory factory) {',
            '        return new RenderersFactory() {',
            '            @Override public Renderer[] createRenderers(Handler h, Object v, Object a, Object t, Object m) {',
            '                return factory.createRenderers(h, v, a, t, m);',
            '            }',
            '            @Override public Renderer createSecondaryRenderer(Renderer r, Handler h, Object v, Object a, Object t, Object m) {',
            '                return factory.createSecondaryRenderer(r, h, v, a, t, m);',
            '            }',
            '        };',
            '    }',
            '}',
        ])
        code, message = self.check_main('com/fongmi/android/tv/player/exo/Wrapper.java', source)
        self.assertEqual(0, code, message)


class TestLoggedVerificationExitStatus(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.log = pathlib.Path(directory.name) / 'check.log'

    def invoke(self, *args):
        return subprocess.run(
            [sys.executable, runner.__file__, '--log', str(self.log), *args],
            capture_output=True, text=True, check=False)

    def test_failed_build_survives_tail_and_cleanup(self):
        marker = self.log.with_suffix('.cleaned')
        result = self.invoke(
            '--tail', '1', '--cleanup', sys.executable, '-c',
            'import pathlib, sys; pathlib.Path(sys.argv[1]).touch()', str(marker),
            '--', sys.executable, '-c',
            "import sys; print('5 tests completed, 2 failed', flush=True); "
            "print('BUILD FAILED in 16s', file=sys.stderr); sys.exit(1)")
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertTrue(marker.is_file())
        self.assertEqual('BUILD FAILED in 16s', result.stdout.strip())
        self.assertEqual(['5 tests completed, 2 failed', 'BUILD FAILED in 16s'],
                         self.log.read_text(encoding='utf-8').splitlines())

    def test_cleanup_failure_is_visible_without_overwriting_build_failure(self):
        for main_rc, expected in [(0, 9), (7, 7)]:
            with self.subTest(main_rc=main_rc):
                result = self.invoke('--cleanup', sys.executable, '-c', 'raise SystemExit(9)',
                                     '--', sys.executable, '-c', f'raise SystemExit({main_rc})')
                self.assertEqual(expected, result.returncode, result.stderr)
                self.assertIn('cleanup', result.stderr)
                self.assertIn('9', result.stderr)

    def test_missing_cleanup_program_preserves_primary_exit(self):
        result = self.invoke('--cleanup', str(self.log.with_suffix('.missing')),
                             '--', sys.executable, '-c', 'raise SystemExit(7)')
        self.assertEqual(7, result.returncode, result.stderr)
        self.assertIn('cleanup', result.stderr)

    def instrument(self, output):
        result = self.invoke('--mode', 'instrument', '--tail', '0', '--', sys.executable,
                             '-c', 'import sys; sys.stdout.write(sys.argv[1])', output)
        self.assertEqual(output, self.log.read_text(encoding='utf-8'))
        self.assertEqual('', result.stdout)
        return result

    def test_instrument_rejects_zero_exit_with_failed_or_incomplete_run(self):
        for output, reason in [
            ('FAILURES!!!\nTests run: 4,  Failures: 1', 'FAILURES!!!'),
            ('Time: 3.2', 'missing'),
            ('OK (0 tests)', '0 tests'),
            ('OK (1 test)\nOK (3 tests)', 'multiple'),
            ('OK (4 tests)\nINSTRUMENTATION_RESULT: shortMsg=Process crashed.', 'crashed'),
            ('OK (4 tests)\nINSTRUMENTATION_ABORTED: runner', 'INSTRUMENTATION_ABORTED'),
        ]:
            with self.subTest(output=output):
                result = self.instrument(output)
                self.assertEqual(1, result.returncode, result.stderr)
                self.assertIn(reason, result.stderr)

    def test_instrument_accepts_positive_summary(self):
        for output in ('Time: 3.2\n\nOK (4 tests)\n', 'OK (1 test)'):
            with self.subTest(output=output):
                result = self.instrument(output)
                self.assertEqual(0, result.returncode, result.stderr)

    def test_gradle_rejects_trailing_tests_filter_with_multiple_test_tasks(self):
        # Exact historical mistake: --tests at the end left Leanback running the full suite.
        result = self.invoke(
            '--tail', '0', '--',
            'bash', './gradlew',
            ':app:compileLeanbackArm64_v8aDebugJavaWithJavac',
            ':app:testLeanbackArm64_v8aDebugUnitTest',
            ':app:testMobileArm64_v8aDebugUnitTest',
            '--tests', 'com.fongmi.android.tv.player.exo.ExoDecoderPrewarmingTest',
            '--offline')
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertIn(':app:testLeanbackArm64_v8aDebugUnitTest', result.stderr)
        self.assertIn('--tests', result.stderr)

    def test_gradle_rejects_leading_tests_filter_before_test_task(self):
        result = self.invoke(
            '--tail', '0', '--',
            './gradlew', '--tests', 'com.fongmi.FooTest', ':app:testDebugUnitTest')
        self.assertEqual(2, result.returncode, result.stderr)
        self.assertIn(':app:testDebugUnitTest', result.stderr)

    def test_gradle_allows_per_task_tests_filters_and_unfiltered_runs(self):
        self.assertIsNone(runner.gradle_test_filter_error([
            'bash', './gradlew',
            ':app:compileLeanbackArm64_v8aDebugJavaWithJavac',
            ':app:testLeanbackArm64_v8aDebugUnitTest', '--tests', 'FooTest', '--tests', 'BarTest',
            ':app:testMobileArm64_v8aDebugUnitTest', '--tests=FooTest',
            '--offline',
        ]))
        self.assertIsNone(runner.gradle_test_filter_error([
            'bash', './gradlew',
            ':app:testLeanbackArm64_v8aDebugUnitTest',
            ':app:testMobileArm64_v8aDebugUnitTest',
            '--offline',
        ]))



class TestLockfileIntegrity(unittest.TestCase):
    def check_lock(self, lock_content: str, files: dict[str, bytes] | None = None) -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for path in ('.codex/skills/upstream-integration-governor',
                         'webhome-devkit/skills/upstream-integration-governor'):
                (root / path).mkdir(parents=True)
            (root / '.gitignore').write_text('.cxx/' + chr(10), encoding='utf-8')
            (root / 'app/src').mkdir(parents=True)
            (root / 'app/build.gradle').write_text('', encoding='utf-8')
            lock_path = root / 'third_party/media-lock.json'
            lock_path.parent.mkdir(parents=True)
            lock_path.write_text(lock_content, encoding='utf-8')
            for rel, data in (files or {}).items():
                target = root / rel
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
            output = io.StringIO()
            with patch.object(invariants, 'ROOT', root):
                with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                    code = invariants.main()
            return code, output.getvalue()

    def test_rejects_missing_lockfile_patch_file(self):
        lock = '{"fongmi_media": {"commit": "' + 'a' * 40 + '", "patches": [{"path": "third_party/patches/missing.patch", "sha256": "' + '0' * 64 + '"}]}}'
        code, msg = self.check_lock(lock)
        self.assertEqual(1, code, msg)
        self.assertIn('third_party/patches/missing.patch', msg)

    def test_rejects_mismatched_lockfile_patch_sha256(self):
        lock = '{"fongmi_media": {"commit": "' + 'a' * 40 + '", "patches": [{"path": "third_party/patches/demo.patch", "sha256": "' + '0' * 64 + '"}]}}'
        code, msg = self.check_lock(lock, {'third_party/patches/demo.patch': b'diff --git a/x b/x\n'})
        self.assertEqual(1, code, msg)
        self.assertIn('sha256', msg.lower())
        self.assertIn('third_party/patches/demo.patch', msg)

    def test_rejects_abbreviated_commit_in_lockfile(self):
        lock = '{"fongmi_media": {"commit": "e3e922d5c0"}}'
        code, msg = self.check_lock(lock)
        self.assertEqual(1, code, msg)
        self.assertIn('40-character', msg)

    def test_accepts_valid_lockfile_with_matching_patch_sha256_and_full_commit(self):
        import hashlib
        payload = b'diff --git a/x b/x\n'
        digest = hashlib.sha256(payload).hexdigest()
        lock = '{"fongmi_media": {"commit": "' + 'a' * 40 + '", "patches": [{"path": "third_party/patches/demo.patch", "sha256": "' + digest + '"}]}}'
        code, msg = self.check_lock(lock, {'third_party/patches/demo.patch': payload})
        self.assertEqual(0, code, msg)


class TestGovernanceHygieneAndWebHomeScripts(unittest.TestCase):
    def run_invariants(self, root: pathlib.Path) -> tuple[int, str]:
        output = io.StringIO()
        with patch.object(invariants, 'ROOT', root):
            with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                code = invariants.main()
        return code, output.getvalue()

    def make_minimal_root(self, directory: str) -> pathlib.Path:
        root = pathlib.Path(directory)
        for path in ('.codex/skills/upstream-integration-governor',
                     'webhome-devkit/skills/upstream-integration-governor'):
            (root / path).mkdir(parents=True)
        (root / '.gitignore').write_text('.cxx/' + chr(10), encoding='utf-8')
        (root / 'app/src').mkdir(parents=True)
        (root / 'app/build.gradle').write_text('', encoding='utf-8')
        return root

    def test_rejects_trailing_whitespace_in_agents_md(self):
        with tempfile.TemporaryDirectory() as directory:
            root = self.make_minimal_root(directory)
            (root / 'AGENTS.md').write_text('# Title   \n', encoding='utf-8')
            code, msg = self.run_invariants(root)
            self.assertEqual(1, code, msg)
            self.assertIn('trailing whitespace', msg.lower())

    def test_rejects_drifted_webhome_compat_script(self):
        with tempfile.TemporaryDirectory() as directory:
            root = self.make_minimal_root(directory)
            hp = root / 'webhome-devkit/skills/webhome-homepage-builder/scripts'
            ext = root / 'webhome-devkit/skills/webhome-extension-builder/scripts'
            hp.mkdir(parents=True)
            ext.mkdir(parents=True)
            (hp / 'probe_webhome_target.py').write_text('same\n', encoding='utf-8')
            (ext / 'probe_webhome_target.py').write_text('same\n', encoding='utf-8')
            (hp / 'check_webhome_compat.py').write_text('v1\n', encoding='utf-8')
            (ext / 'check_webhome_compat.py').write_text('v2\n', encoding='utf-8')
            code, msg = self.run_invariants(root)
            self.assertEqual(1, code, msg)
            self.assertIn('check_webhome_compat.py', msg)


class TestWebHomeCompatScanner(unittest.TestCase):
    SCANNER = pathlib.Path(__file__).resolve().parents[2] / 'webhome-devkit/skills/webhome-homepage-builder/scripts/check_webhome_compat.py'

    def scan(self, filename: str, content: str) -> subprocess.CompletedProcess[str]:
        with tempfile.TemporaryDirectory() as directory:
            target = pathlib.Path(directory) / filename
            target.write_text(content, encoding='utf-8')
            return subprocess.run([sys.executable, str(self.SCANNER), str(target)],
                                  capture_output=True, text=True, check=False)

    def test_rejects_safe_area_addition_in_both_orders(self):
        for expr in (
            'padding-bottom: calc(var(--fm-safe-bottom) + env(safe-area-inset-bottom));',
            'padding-top: calc(env(safe-area-inset-top, 0px) + var(--fm-safe-top, 0px));',
        ):
            with self.subTest(expr=expr):
                res = self.scan('page.html', f'<style>.x {{ {expr} }}</style>')
                self.assertEqual(1, res.returncode, res.stdout + res.stderr)
                self.assertIn('max(var(--fm-safe-', res.stdout)
        ok = self.scan('page.html', '<style>.x { padding-top: max(var(--fm-safe-top, 0px), env(safe-area-inset-top, 0px)); }</style>')
        self.assertEqual(0, ok.returncode, ok.stdout + ok.stderr)

    def test_rejects_bigint_literal_and_focus_visible(self):
        res = self.scan('ext.js', 'var x = 1n;\nvar css = "a:focus-visible { outline: 2px solid red; }";\n')
        self.assertEqual(1, res.returncode, res.stdout + res.stderr)
        self.assertIn('BigInt', res.stdout)
        self.assertIn('focus-visible', res.stdout)

    def test_ignores_js_comments_and_skips_html_bootstrap_warnings_for_js(self):
        clean_js = '// Do NOT use optional chaining (?.), nullish coalescing (??), ||=\nvar ok = 1;\n'
        res_clean = self.scan('ext.js', clean_js)
        self.assertEqual(0, res_clean.returncode, res_clean.stdout + res_clean.stderr)
        self.assertIn('0 error(s), 0 warning(s)', res_clean.stdout)
        bad_js = 'var v = obj?.prop;\n'
        res_bad = self.scan('ext.js', bad_js)
        self.assertEqual(1, res_bad.returncode, res_bad.stdout + res_bad.stderr)
        self.assertIn('optional chaining', res_bad.stdout)


class TestUpstreamCheckpointVerifier(unittest.TestCase):
    SCRIPT = pathlib.Path(__file__).resolve().parents[2] / '.codex/skills/upstream-integration-governor/scripts/verify_upstream_checkpoint.sh'
    BASE_TOOLS = ('bash', 'git', 'grep', 'dirname', 'sed', 'sort', 'tail', 'tr', 'wc')

    @classmethod
    def _windows_git_usr_bin(cls) -> pathlib.Path | None:
        git_exe = shutil.which('git')
        if not git_exe:
            return None
        resolved = pathlib.Path(git_exe).resolve()
        for candidate in (resolved.parent.parent / 'usr' / 'bin', resolved.parent.parent.parent / 'usr' / 'bin', resolved.parent):
            if (candidate / 'bash.exe').is_file() and (candidate / 'grep.exe').is_file():
                return candidate
        return None

    def _prepare_isolated_bin(self, bin_dir: pathlib.Path) -> str:
        if os.name == 'nt':
            usr_bin = self._windows_git_usr_bin()
            self.assertIsNotNone(usr_bin, 'Missing Git Bash usr/bin required to run checkpoint verifier on Windows')
            bash_exe = usr_bin / 'bash.exe'
            for name in self.BASE_TOOLS:
                executable = shutil.which(name) if name == 'git' else str(usr_bin / f'{name}.exe')
                self.assertTrue(executable and pathlib.Path(executable).is_file(), f'Missing required command: {name}')
                target = pathlib.Path(executable).resolve().as_posix()
                wrapper = bin_dir / name
                wrapper.write_text(
                    f'#!/bin/sh\nexec {shlex.quote(target)} "$@"\n',
                    encoding='utf-8',
                    newline='\n',
                )
            return str(bash_exe)
        for name in self.BASE_TOOLS:
            executable = shutil.which(name)
            self.assertIsNotNone(executable, f'Missing required command: {name}')
            (bin_dir / name).symlink_to(pathlib.Path(executable).absolute())
        return 'bash'

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = pathlib.Path(directory.name)
        # Exercise the CLI without optional tools from the developer's PATH.
        self.bash = self._prepare_isolated_bin(self.root)

    def verify(self, action):
        doc = self.root / 'assessment.md'
        commit = 'a' * 40
        doc.write_text(f'## Checkpoint 1: test\n- Recovery anchor: {commit}\n- Next action: {action}\n',
                       encoding='utf-8')
        return subprocess.run([self.bash, str(self.SCRIPT), '--require-commit', commit, str(doc)],
                              env={**os.environ, 'PATH': str(self.root), 'LC_ALL': 'C'},
                              capture_output=True, text=True)

    def test_accepts_valid_checkpoint_with_base_tools(self):
        (self.root / 'task.md').write_text('# Task\n', encoding='utf-8')
        res = self.verify('inspect [task](task.md)')
        self.assertEqual(0, res.returncode, res.stdout + res.stderr)
        self.assertNotIn('command not found', res.stderr)

    def test_rejects_plans_reference_and_broken_doc_link(self):
        res = self.verify('inspect [missing](DOES-NOT-EXIST.md) and plans/parallel.md')
        self.assertEqual(1, res.returncode, res.stdout + res.stderr)
        self.assertIn('plans/', res.stderr)
        self.assertIn('DOES-NOT-EXIST.md', res.stderr)

    def test_runs_without_ripgrep_on_path(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            bin_dir = root / 'bin'
            bin_dir.mkdir()
            bash_cmd = self._prepare_isolated_bin(bin_dir)
            env = dict(os.environ, PATH=str(bin_dir))
            linked = root / 'linked.md'
            linked.write_text('# Linked\n', encoding='utf-8')
            good = root / 'good.md'
            good.write_text(chr(10).join([
                '# Assessment',
                '## Checkpoint 1: ok',
                '- Recovery anchor: ' + 'a' * 40,
                '- Next action: review [linked](linked.md)',
            ]) + chr(10), encoding='utf-8')
            res_ok = subprocess.run([bash_cmd, str(self.SCRIPT), '--require-commit', 'a' * 40, str(good)],
                                    env=env, capture_output=True, text=True, check=False)
            self.assertEqual(0, res_ok.returncode, res_ok.stdout + res_ok.stderr)
            self.assertNotIn('rg:', res_ok.stderr)
            bad = root / 'bad.md'
            bad.write_text(chr(10).join([
                '# Assessment',
                '## Checkpoint 1: bad',
                '- Recovery anchor: ' + 'b' * 40,
                '- Next action: inspect [missing](DOES-NOT-EXIST.md) and plans/parallel.md ',
            ]) + chr(10), encoding='utf-8')
            res_bad = subprocess.run([bash_cmd, str(self.SCRIPT), str(bad)],
                                     env=env, capture_output=True, text=True, check=False)
            self.assertEqual(1, res_bad.returncode, res_bad.stdout + res_bad.stderr)
            self.assertNotIn('rg:', res_bad.stderr)
            self.assertIn('plans/', res_bad.stderr)
            self.assertIn('DOES-NOT-EXIST.md', res_bad.stderr)
            self.assertIn('trailing whitespace', res_bad.stderr)

class TestVerificationScriptPortability(unittest.TestCase):
    def check(self, rel_path: str, source: str) -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            canonical = '.codex/skills/upstream-integration-governor'
            mirror = 'webhome-devkit/skills/upstream-integration-governor'
            for path in (canonical, mirror, 'app/src'):
                (root / path).mkdir(parents=True)
            (root / '.gitignore').write_text('.cxx/' + chr(10), encoding='utf-8')
            (root / 'app/build.gradle').write_text('', encoding='utf-8')
            targets = [rel_path]
            for original, copy in ((canonical, mirror), (mirror, canonical)):
                if rel_path.startswith(original + '/'):
                    targets.append(copy + rel_path[len(original):])
            for target in targets:
                path = root / target
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(source, encoding='utf-8')
            output = io.StringIO()
            with patch.object(invariants, 'ROOT', root):
                with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                    code = invariants.main()
            return code, output.getvalue()

    def assert_rejected(self, rel_path: str, source: str, lines: tuple[int, ...]):
        code, message = self.check(rel_path, source)
        self.assertEqual(1, code, message)
        for line in lines:
            self.assertIn(f'{rel_path}:{line}:', message)
        self.assertIn('grep -Fq', message)
        self.assertIn('grep -Eq', message)

    def test_rejects_historical_fel_ripgrep_commands(self):
        # cbb02fa4c40a2d0b1d04a43d6c5be4265129f98e:scripts/test_mpv_fel_contract.sh:96-98
        source = chr(10).join([
            '#!/usr/bin/env bash',
            r'''rg -q 'mp_android_fel_stage_output\(' "$mpv_source/video/out/hwdec/hwdec_aimagereader.c"''',
            r'''rg -q 'mp_android_fel_preserve_depth\(' "$mpv_source/video/out/hwdec/hwdec_aimagereader_vk_stable.c"''',
            r'''rg -q 'finish_output\(p, output, MP_ANDROID_FEL_COPY_WAIT_NS\)' "$mpv_source/video/out/hwdec/hwdec_aimagereader_vk_stable.c"''',
        ])
        self.assert_rejected('scripts/test_mpv_fel_contract.sh', source, (2, 3, 4))

    def test_rejects_historical_checkpoint_ripgrep_commands(self):
        # c288ff594ee122179eb95b6d9499515bb9217f43:verify_upstream_checkpoint.sh:93-112
        source = chr(10).join([
            '#!/usr/bin/env bash',
            "latest_checkpoint=\"$(rg '^## (检查点|Checkpoint) ' \"$assessment\" | tail -n 1 || true)\"",
            "if rg -q '恢复锚点|Recovery anchor|Rollback anchor' \"$assessment\"; then",
            '  :',
            'fi',
            "if rg -q '下一步|Next action' \"$assessment\"; then",
            '  :',
            'fi',
            "full_commit_count=\"$( { rg -o '[0-9a-fA-F]{40}' \"$assessment\" || true; } | tr 'A-F' 'a-f' | sort -u | wc -l | tr -d ' ')\"",
        ])
        self.assert_rejected('.codex/skills/upstream-integration-governor/scripts/verify_upstream_checkpoint.sh',
                             source, (2, 3, 6, 9))

    def test_rejects_qualified_conditional_and_piped_ripgrep(self):
        for command in (
            'if /usr/bin/rg -q marker file; then :; fi',
            'printf marker | ./rg -q marker',
            'true && rg -q marker file',
            'false || /opt/tools/rg -q marker file',
            '"$TOOLS/rg" -q marker file',
            'found="$(/usr/bin/rg -q marker file)"',
            'found=`rg -q marker file`',
            '"rg" -q marker file',
            'LC_ALL=C rg -q marker file',
            '>out rg -q marker file',
        ):
            with self.subTest(command=command):
                self.assert_rejected('scripts/verify_fixture.sh',
                                     '#!/usr/bin/env bash' + chr(10) + command, (2,))
        self.assert_rejected('scripts/verify_fixture.sh', chr(10).join([
            '#!/usr/bin/env bash', 'printf marker | ' + chr(92), 'rg -q marker',
        ]), (3,))

    def test_scans_all_maintained_verification_paths(self):
        for rel_path in (
            'scripts/test.sh', 'scripts/test_fixture.sh',
            'scripts/verify.sh', 'scripts/verify_fixture.sh',
            '.codex/scripts/check_governance.sh',
            '.codex/skills/upstream-integration-governor/scripts/verify_fixture.sh',
            'webhome-devkit/skills/upstream-integration-governor/scripts/verify_fixture.sh',
        ):
            with self.subTest(rel_path=rel_path):
                self.assert_rejected(rel_path, '#!/usr/bin/env bash' + chr(10) + 'rg -q marker file', (2,))

    def test_ignores_comments_diagnostic_strings_and_portable_grep(self):
        source = chr(10).join([
            '# rg -q marker file',
            "printf '%s\n' 'rg -q marker; if rg -q other; then :; fi'",
            'echo "Use /usr/bin/rg or ./rg for diagnostics only"',
            r'echo "\`rg -q marker file\` and \$(rg -q marker file)"',
            'note="rg -q marker file"',
            "cat <<'DOC'",
            'rg -q marker file',
            'DOC',
            'printf marker > rg',
            "printf '%s\n' 'multiline diagnostic",
            'rg -q marker file',
            "'",
            "grep -Fq -- 'rg -q marker' \"$file\" # rg -q ignored",
            "if grep -Eq 'marker|other' \"$file\"; then :; fi",
        ])
        code, message = self.check('scripts/verify_fixture.sh', source)
        self.assertEqual(0, code, message)
        code, message = self.check('scripts/build_fixture.sh', 'rg -q marker file')
        self.assertEqual(0, code, message)


class TestFelChecksWithoutRipgrep(unittest.TestCase):
    SCRIPT = pathlib.Path(__file__).resolve().parents[2] / 'scripts/test_mpv_fel_contract.sh'

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = pathlib.Path(directory.name)
        bin_dir = self.root / 'bin'
        bin_dir.mkdir()
        for tool in ('bash', 'grep'):
            resolved = shutil.which(tool)
            self.assertIsNotNone(resolved, tool)
            name = tool + ('.exe' if os.name == 'nt' else '')
            os.symlink(resolved, bin_dir / name)
        self.bash = str(bin_dir / ('bash.exe' if os.name == 'nt' else 'bash'))
        self.env = dict(os.environ, PATH=str(bin_dir), LC_ALL='C')
        self.hwdec = self.root / 'video/out/hwdec'
        self.hwdec.mkdir(parents=True)
        self.checks = self.SCRIPT.read_text(encoding='utf-8').splitlines()[-3:]

    def invoke(self, missing: str = '') -> subprocess.CompletedProcess[str]:
        stage = 'mp_android_fel_stage_output(frame);'
        preserve = 'mp_android_fel_preserve_depth(frame);'
        finish = 'finish_output(p, output, MP_ANDROID_FEL_COPY_WAIT_NS);'
        (self.hwdec / 'hwdec_aimagereader.c').write_text(
            ('' if missing == 'stage' else stage) + chr(10), encoding='utf-8')
        (self.hwdec / 'hwdec_aimagereader_vk_stable.c').write_text(chr(10).join([
            '' if missing == 'preserve' else preserve,
            '' if missing == 'finish' else finish,
        ]), encoding='utf-8')
        command = chr(10).join(['set -euo pipefail', 'mpv_source=$1', *self.checks])
        return subprocess.run([self.bash, '-c', command, 'fel-checks', str(self.root).replace(os.sep, '/')],
                              env=self.env, capture_output=True, text=True, check=False)

    def test_exact_current_fel_checks_pass_without_ripgrep(self):
        result = self.invoke()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_exact_current_fel_checks_fail_for_each_missing_marker(self):
        for missing in ('stage', 'preserve', 'finish'):
            with self.subTest(missing=missing):
                result = self.invoke(missing)
                self.assertEqual(1, result.returncode, result.stdout + result.stderr)


if __name__ == '__main__':
    unittest.main()
class TestBottomSheetWindowBounds(unittest.TestCase):
    def check(self, files: dict[str, str]) -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for path in ('.codex/skills/upstream-integration-governor',
                         'webhome-devkit/skills/upstream-integration-governor',
                         'app/src/main/java', 'app/src/mobile/java', 'app/src/leanback/java'):
                (root / path).mkdir(parents=True, exist_ok=True)
            (root / '.gitignore').write_text('.cxx/' + chr(10), encoding='utf-8')
            (root / 'app/build.gradle').write_text('', encoding='utf-8')
            for rel_path, source in files.items():
                path = root / rel_path
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(source, encoding='utf-8')
            output = io.StringIO()
            with patch.object(invariants, 'ROOT', root):
                with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                    code = invariants.main()
            return code, output.getvalue()

    def test_rejects_all_four_historical_display_height_offsets(self):
        cases = {
            "app/src/mobile/java/PlayerSettings.java": chr(10).join([
                "class PlayerSettings {",
                "  void layout() { behavior.setExpandedOffset(Math.max(0, ResUtil.getScreenHeight(context) - height)); }",
                "}",
            ]),
            "app/src/leanback/java/PlayerSettings.java": chr(10).join([
                "class PlayerSettings {",
                "  void layout() { behavior.setExpandedOffset(Math.max(0, ResUtil.getScreenHeight(context) - height)); }",
                "}",
            ]),
            "app/src/mobile/java/VideoActivity.java": chr(10).join([
                "class VideoActivity {",
                "  void drawer() { behavior.setExpandedOffset(Math.max(0, ResUtil.getScreenHeight(this) - height - bottomMargin)); }",
                "  void lyrics() { behavior.setExpandedOffset(Math.max(0, ResUtil.getScreenHeight(this) - height)); }",
                "}",
            ]),
            "app/src/leanback/java/VideoActivity.java": chr(10).join([
                "class VideoActivity {",
                "  void drawer() { behavior.setExpandedOffset(Math.max(0, ResUtil.getScreenHeight(this) - height - bottomMargin)); }",
                "  void lyrics() { behavior.setExpandedOffset(Math.max(0, ResUtil.getScreenHeight(this) - height)); }",
                "}",
            ]),
        }
        code, message = self.check(cases)
        self.assertEqual(1, code, message)
        expected = (("app/src/mobile/java/PlayerSettings.java", 2),
                    ("app/src/leanback/java/PlayerSettings.java", 2),
                    ("app/src/mobile/java/VideoActivity.java", 2),
                    ("app/src/mobile/java/VideoActivity.java", 3),
                    ("app/src/leanback/java/VideoActivity.java", 2),
                    ("app/src/leanback/java/VideoActivity.java", 3))
        for path, line in expected:
            with self.subTest(path=path, line=line):
                self.assertIn(f"{path}:{line}: direct BottomSheetBehavior.setExpandedOffset", message)
        self.assertIn("PlayerSheetLayout", message)

    def test_allows_shared_zero_offset_owner_and_comments(self):
        code, message = self.check({
            "app/src/main/java/com/fongmi/android/tv/ui/dialog/PlayerSheetLayout.java": chr(10).join([
                "class PlayerSheetLayout {",
                "  void expand() { behavior.setExpandedOffset(0); }",
                "}",
            ]),
            "app/src/mobile/java/PlayerCallSite.java": chr(10).join([
                "class PlayerCallSite {",
                "  // old behavior.setExpandedOffset(displayHeight - height)",
                "  void show() { PlayerSheetLayout.expandWithinParent(sheet, behavior, height); }",
                "}",
            ]),
            "app/src/leanback/java/PlayerCallSite.java": chr(10).join([
                "class PlayerCallSite {",
                "  void show() { PlayerSheetLayout.expandWithinParent(sheet, behavior, height); }",
                "}",
            ]),
        })
        self.assertEqual(0, code, message)
