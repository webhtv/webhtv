"""Historical source-set regressions for repository verification."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest
from unittest.mock import patch

from scripts import check_repo_invariants as invariants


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


if __name__ == '__main__':
    unittest.main()
