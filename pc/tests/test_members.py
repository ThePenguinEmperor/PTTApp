"""
Covers the member table: ordering by last talker, talking flag, timeout and muting.
Run from pc/: python -m unittest tests.test_members -v
"""

import unittest

from Members import Members


class TestMembers(unittest.TestCase):
    """Members table cases."""

    # region cases
    def test_last_talker_comes_first(self):
        members = Members()
        members.seen(1, "Bob", 10.0)
        members.seen(2, "Al", 10.0)
        members.heard(1, 11.0)
        self.assertEqual([1, 2], [m["id"] for m in members.list(11.1)])

    def test_talking_ends_after_silence(self):
        members = Members()
        members.heard(1, 10.0)
        self.assertTrue(members.list(10.1)[0]["talking"])
        self.assertFalse(members.list(11.0)[0]["talking"])

    def test_unknown_talker_gets_placeholder(self):
        members = Members()
        members.heard(0x1234, 1.0)
        self.assertEqual("Member 564", members.list(1.0)[0]["name"])

    def test_timeout_drops_member(self):
        members = Members()
        members.seen(1, "Bob", 0.0)
        self.assertEqual([], members.list(7.0))

    def test_grace_lets_stale_members_answer(self):
        members = Members()
        members.seen(1, "Bob", 0.0)
        members.grace(100.0, 2.0)
        self.assertEqual(1, len(members.list(101.0)))
        self.assertEqual([], members.list(103.0))

    def test_mute_toggles_and_clears(self):
        members = Members()
        members.seen(1, "Bob", 0.0)
        self.assertTrue(members.toggle_mute(1))
        self.assertTrue(members.list(0.0)[0]["muted"])
        self.assertFalse(members.toggle_mute(1))
        members.toggle_mute(1)
        members.clear()
        self.assertFalse(members.is_muted(1))
    # endregion cases


if __name__ == "__main__":
    unittest.main()
