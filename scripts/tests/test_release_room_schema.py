import unittest

from scripts.check_release_room_schema import check_compatibility, latest_releases


class ReleaseRoomSchemaTest(unittest.TestCase):
    def test_both_channels_count_even_when_newer_beta_is_behind(self):
        tags = ["v5.6.0-202612261028", "v5.6.0-beta-202612290030",
                "v5.6.0-202612200000", "update-channel", "recovery-202612301212"]
        self.assertCountEqual(latest_releases(tags), tags[:2])

    def test_beta_fails_against_newer_stable_schema(self):
        with self.assertRaisesRegex(ValueError, "51.*50"):
            check_compatibility((50, "a"), (51, "b"), "stable")

    def test_same_number_different_identity_is_not_compatible(self):
        with self.assertRaisesRegex(ValueError, "identity"):
            check_compatibility((51, "other"), (51, "published"), "beta")

    def test_same_identity_or_upgrade_is_allowed(self):
        check_compatibility((51, "b"), (51, "b"), "stable")
        check_compatibility((51, "b"), (50, "a"), "beta")
