"""
Covers ordering of voice frames: start, holes, asking again, stalls and number wrap.
Run from pc/: python -m unittest tests.test_inbox -v
"""

import unittest

from Inbox import GAP_S, Inbox


class InboxTest(unittest.TestCase):
    """Frames are single bytes; the cushion is 3 frames."""

    def setUp(self):
        self.inbox = Inbox(3, 10)

    # region start
    def test_waits_for_the_cushion(self):
        self.inbox.put(0, 0, b"a", 1.0)
        self.inbox.put(0, 1, b"b", 1.0)
        self.assertIsNone(self.inbox.take(1.0, True))
        self.inbox.put(0, 2, b"c", 1.0)
        self.assertEqual(b"a", self.inbox.take(1.0, True))

    def test_complete_short_message_plays_at_once(self):
        self.inbox.put(5, 5, b"a", 1.0)
        self.inbox.put(5, 6, None, 1.0)
        self.assertEqual(b"a", self.inbox.take(1.0, False))

    def test_silence_ends_the_wait(self):
        self.inbox.put(0, 0, b"a", 1.0)
        self.assertEqual(b"a", self.inbox.take(1.1 + GAP_S, False))
    # endregion start

    # region holes
    def test_asks_for_holes_and_fills_them(self):
        self.inbox.put(0, 0, b"a", 1.0)
        self.inbox.put(0, 2, b"c", 1.0)
        self.assertEqual([1], self.inbox.missing(1.0))
        self.assertEqual([], self.inbox.missing(1.05))
        self.inbox.put(0, 1, b"b", 1.1)
        self.assertEqual([b"a", b"b", b"c"], [self.inbox.take(1.1, False) for frame in range(3)])

    def test_urgent_hole_is_replaced(self):
        self.inbox.put(0, 0, b"a", 1.0)
        self.inbox.put(0, 2, b"c", 1.0)
        self.inbox.take(1.0, False)
        self.assertIsNone(self.inbox.take(1.0, False))
        self.assertEqual([b"a", b"c"], [self.inbox.take(1.0, True) for frame in range(2)])
        self.assertEqual(1, self.inbox.lost)
    # endregion holes

    # region stalls
    def test_stall_grows_the_cushion(self):
        for number in range(3):
            self.inbox.put(0, number, b"a", 1.0)
            self.inbox.take(1.0, False)
        self.inbox.take(1.0, False)
        self.inbox.take(1.0, False)
        self.assertIsNone(self.inbox.take(1.0, True))
        self.assertEqual(5, self.inbox.cushion)

    def test_numbers_wrap_around(self):
        for number in (65535, 0, 1):
            self.inbox.put(65535, number, bytes([number & 0xFF]), 1.0)
        self.assertEqual([b"\xff", b"\x00", b"\x01"], [self.inbox.take(1.0, False) for frame in range(3)])
    # endregion stalls


if __name__ == "__main__":
    unittest.main()
