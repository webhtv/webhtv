#!/usr/bin/env python3
"""Regression tests for launcher icon variants and TV banner geometry."""

import sys
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

from PIL import Image, ImageChops

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import gen_app_icon  # noqa: E402


ANDROID = "{http://schemas.android.com/apk/res/android}"
DENSITIES = {
    "mdpi": (128, 48),
    "hdpi": (192, 72),
    "xhdpi": (256, 96),
    "xxhdpi": (384, 144),
    "xxxhdpi": (512, 192),
}


class AppIconResourceTest(unittest.TestCase):
    def assert_same_pixels(self, path, expected):
        with Image.open(path) as source:
            actual = source.convert("RGBA")
        expected = expected.convert("RGBA")
        self.assertEqual(actual.size, expected.size)
        alpha_diff = ImageChops.difference(actual.getchannel("A"), expected.getchannel("A"))
        background = Image.new("RGBA", expected.size, "black")
        diff = ImageChops.difference(
            Image.alpha_composite(background, actual).convert("RGB"),
            Image.alpha_composite(background, expected).convert("RGB"),
        )
        message = f"{path.relative_to(ROOT)} differs from the current icon generator"
        self.assertIsNone(alpha_diff.getbbox(), message)
        self.assertIsNone(diff.getbbox(), message)

    def test_legacy_launcher_icons_match_current_branding(self):
        for density, (launcher_size, round_size) in DENSITIES.items():
            with self.subTest(density=density, shape="rounded"):
                self.assert_same_pixels(
                    ROOT / f"app/src/main/res/mipmap-{density}/ic_launcher.png",
                    gen_app_icon.render(launcher_size, "rounded"),
                )
            with self.subTest(density=density, shape="round"):
                self.assert_same_pixels(
                    ROOT / f"app/src/main/res/mipmap-{density}/ic_launcher_round.webp",
                    gen_app_icon.render(round_size, "circle", fill=gen_app_icon.FILL_CIRCLE),
                )

    def test_history_banner_cube_fits_centered_in_widescreen_viewport(self):
        path = ROOT / "app/src/main/res/drawable/ic_banner_history.xml"
        root = ET.parse(path).getroot()
        group = root.find("group")
        self.assertIsNotNone(group)
        scale = float(group.attrib[f"{ANDROID}scaleY"])
        translate_y = float(group.attrib[f"{ANDROID}translateY"])
        viewport_height = float(root.attrib[f"{ANDROID}viewportHeight"])
        source_height = 512.0
        expected_y = (viewport_height - scale * source_height) / 2
        self.assertAlmostEqual(translate_y, expected_y, places=3, msg="history icon is cropped in the 16:9 banner")


if __name__ == "__main__":
    unittest.main()
