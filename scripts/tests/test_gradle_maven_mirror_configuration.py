"""Keep Gradle and Robolectric off the rate-limited Maven Central endpoint."""

from __future__ import annotations

import pathlib
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
MIRROR = "https://maven-central.storage-download.googleapis.com/maven2/"


class MavenMirrorConfigurationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.settings = (ROOT / "settings.gradle").read_text(encoding="utf-8")
        cls.app = (ROOT / "app/build.gradle").read_text(encoding="utf-8")

    def test_plugin_mirror_precedes_central_and_plugin_portal(self):
        repositories = self.settings.split("pluginManagement {", 1)[1].split("plugins {", 1)[0]
        self.assertIn(MIRROR, repositories)
        self.assertLess(repositories.index(MIRROR), repositories.index("gradlePluginPortal()"))
        self.assertLess(repositories.index(MIRROR), repositories.index("mavenCentral()"))

    def test_dependency_mirror_preserves_local_repository_priority(self):
        repositories = self.settings.split("dependencyResolutionManagement {", 1)[1]
        self.assertIn(MIRROR, repositories)
        self.assertLess(repositories.index("$rootDir/third_party/maven"), repositories.index(MIRROR))
        self.assertLess(repositories.index(MIRROR), repositories.index("mavenCentral()"))
        self.assertIn("RepositoriesMode.FAIL_ON_PROJECT_REPOS", repositories)

    def test_robolectric_test_jvm_gets_mirror_with_explicit_override(self):
        options = self.app.split("unitTests.all {", 1)[1].split("        }", 1)[0]
        self.assertIn("systemProperty 'robolectric.dependency.repo.url',", options)
        self.assertIn("System.getProperty('robolectric.dependency.repo.url',", options)
        self.assertIn(MIRROR, options)
        self.assertIn("robolectric.conscryptMode", options)
        self.assertIn("unitTests.includeAndroidResources = true", self.app)


if __name__ == "__main__":
    unittest.main()
