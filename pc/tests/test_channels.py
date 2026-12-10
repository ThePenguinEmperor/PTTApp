"""
Covers saved channel creation and the "key|name" form.
Run from pc/: python -m unittest tests.test_channels -v
"""

import unittest

import Channels


class TestChannels(unittest.TestCase):
    """Channels codec cases."""

    # region cases
    def test_create_makes_valid_key(self):
        channel = Channels.create(" Fam|ily ")
        self.assertEqual("Fam ily", channel["name"])
        self.assertEqual(channel, Channels.decode(channel["key"] + "|" + channel["name"]))

    def test_bad_text_is_rejected(self):
        self.assertIsNone(Channels.decode("xyz|Family"))
        self.assertIsNone(Channels.decode("0123456789abcdef0123456789abcdef| "))
        self.assertIsNone(Channels.decode("no separator"))
    # endregion cases


if __name__ == "__main__":
    unittest.main()
