"""
Covers the relay's length prefix.
Run from pc/: python -m unittest tests.test_relay -v
"""

import io
import unittest

import Relay


class RelayFrameTest(unittest.TestCase):
    """Frames written and read back."""

    # region frames
    def test_frames_read_back_in_order(self):
        """Two frames and an empty one come back as sent."""
        stream = io.BytesIO(Relay.frame(b"abc") + Relay.frame(b"") + Relay.frame(b"x" * 700))
        self.assertEqual([b"abc", b"", b"x" * 700], [Relay.read_frame(stream) for part in range(3)])

    def test_cut_frame_ends_the_stream(self):
        """A missing or cut frame reads as None."""
        self.assertIsNone(Relay.read_frame(io.BytesIO(b"")))
        self.assertIsNone(Relay.read_frame(io.BytesIO(Relay.frame(b"abc")[:-1])))
    # endregion frames
