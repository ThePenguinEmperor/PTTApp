"""
Covers the rendezvous topic and AES-GCM sealing (Windows only, it uses CNG).
Run from pc/: python -m unittest tests.test_rendezvous -v
"""

import unittest

import AesGcm
import Rendezvous


class TestRendezvous(unittest.TestCase):
    """Rendezvous and AesGcm cases."""

    # region cases
    def test_same_name_gives_same_topic(self):
        self.assertEqual(Rendezvous.topic("Family"), Rendezvous.topic("  family "))

    def test_topic_hides_the_name(self):
        topic = Rendezvous.topic("family")
        self.assertEqual(27, len(topic))
        self.assertTrue(topic.startswith("ptt") and "family" not in topic)

    def test_sealed_text_opens_only_with_the_same_name(self):
        sealed = Rendezvous.seal("family", "1|1.2.3.4 5|Bob")
        self.assertNotIn("Bob", sealed)
        self.assertEqual("1|1.2.3.4 5|Bob", Rendezvous.open_sealed(" Family", sealed))
        self.assertIsNone(Rendezvous.open_sealed("friends", sealed))
        self.assertIsNone(Rendezvous.open_sealed("family", "not base64!"))

    def test_gcm_matches_nist_vector(self):
        sealed = AesGcm.encrypt(bytes(32), bytes(12), bytes(16))
        self.assertEqual("cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919", sealed.hex())
    # endregion cases


if __name__ == "__main__":
    unittest.main()
