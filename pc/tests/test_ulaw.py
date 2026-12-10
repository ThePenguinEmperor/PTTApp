"""
Covers the mu-law codec: silence, sign, clipping and frame sizes.
Run from pc/: python -m unittest tests.test_ulaw -v
"""

import unittest

import Ulaw


class TestUlaw(unittest.TestCase):
    """Ulaw codec cases."""

    # region cases
    def test_silence_survives(self):
        self.assertEqual(0, Ulaw.decode_sample(Ulaw.encode_sample(0)))

    def test_sign_is_kept(self):
        self.assertEqual(-Ulaw.decode_sample(Ulaw.encode_sample(1000)), Ulaw.decode_sample(Ulaw.encode_sample(-1000)))

    def test_error_stays_small(self):
        for value in (100, 1000, 10000, 30000):
            self.assertLess(abs(Ulaw.decode_sample(Ulaw.encode_sample(value)) - value), value // 16 + 8)

    def test_loud_samples_clip(self):
        self.assertEqual(Ulaw.encode_sample(32767), Ulaw.encode_sample(32635))

    def test_frame_sizes(self):
        pcm = bytes(640)
        self.assertEqual(320, len(Ulaw.encode(pcm)))
        self.assertEqual(640, len(Ulaw.decode(Ulaw.encode(pcm))))
    # endregion cases


if __name__ == "__main__":
    unittest.main()
