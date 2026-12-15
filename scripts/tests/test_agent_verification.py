"""Historical source-set regressions for repository verification."""

from __future__ import annotations

import contextlib
import io
import pathlib
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from scripts import check_repo_invariants as invariants
from scripts import run_logged_check as runner


class TestSourceSetDependencies(unittest.TestCase):
    def check(self, source_set: str, source: str, dependencies: str = '') -> tuple[int, str]:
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


if __name__ == '__main__':
    unittest.main()
