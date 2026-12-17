"""
Covers the VOICE, RESEND and VERSION bodies and the kept frames.
Run from pc/: python -m unittest tests.test_voice_frame -v
"""

import unittest

import VoiceFrame


class VoiceFrameTest(unittest.TestCase):
    """Bodies read back, and the outbox numbers messages."""

    # region cases
    def test_voice_reads_back(self):
        sound = bytes(VoiceFrame.SAMPLES)
        self.assertEqual((65000, 65535, sound), VoiceFrame.read_voice(VoiceFrame.voice(65000, 65535, sound)))
        self.assertEqual((1, 2, None), VoiceFrame.read_voice(VoiceFrame.voice(1, 2, b"")))
        self.assertIsNone(VoiceFrame.read_voice(bytes(20)))

    def test_resend_is_only_for_the_talker(self):
        body = VoiceFrame.resend(-5, [1, 65535])
        self.assertEqual([1, 65535], VoiceFrame.read_resend(body, -5))
        self.assertEqual([], VoiceFrame.read_resend(body, 5))

    def test_outbox_numbers_messages_and_keeps_frames(self):
        outbox = VoiceFrame.Outbox()
        sound = bytes(VoiceFrame.SAMPLES)
        outbox.add(sound)
        self.assertEqual(1, VoiceFrame.read_voice(outbox.add(sound))[1])
        self.assertEqual((0, 2, None), VoiceFrame.read_voice(outbox.finish()))
        self.assertIsNone(outbox.finish())
        self.assertEqual(2, VoiceFrame.read_voice(outbox.add(sound))[0])
        self.assertEqual(1, len(outbox.again([1, 500])))
    # endregion cases


if __name__ == "__main__":
    unittest.main()
