"""
Covers Packet encode and decode round trips and rejection of foreign data.
Run from pc/: python -m unittest tests.test_packet -v
"""

import unittest

import Packet


class TestPacket(unittest.TestCase):
    """Packet codec cases."""

    # region cases
    def test_round_trip_keeps_all_fields(self):
        data = Packet.Packet(Packet.AUDIO, 7, -123456, b"\x01\x02\x03\xfc").encode()
        packet = Packet.Packet.decode(data)
        self.assertEqual((packet.kind, packet.channel, packet.sender, packet.body), (Packet.AUDIO, 7, -123456, b"\x01\x02\x03\xfc"))

    def test_empty_body_decodes(self):
        data = Packet.Packet(Packet.BYE, 0, 42).encode()
        self.assertEqual(Packet.HEADER, len(data))
        self.assertEqual(b"", Packet.Packet.decode(data).body)

    def test_invite_is_accepted(self):
        data = Packet.Packet(Packet.INVITE, 0, 5, b"k|n|f").encode()
        self.assertEqual(Packet.INVITE, Packet.Packet.decode(data).kind)

    def test_probe_is_accepted(self):
        data = Packet.Packet(Packet.PROBE, 1, 5, b"Al").encode()
        self.assertEqual(Packet.PROBE, Packet.Packet.decode(data).kind)

    def test_call_is_accepted(self):
        data = Packet.Packet(Packet.CALL, 1, 5, b"Al").encode()
        self.assertEqual(Packet.CALL, Packet.Packet.decode(data).kind)

    def test_foreign_data_is_rejected(self):
        self.assertIsNone(Packet.Packet.decode(bytes(10)))
        self.assertIsNone(Packet.Packet.decode(b"\x50\x01"))
        bad = bytearray(Packet.Packet(Packet.HELLO, 1, 1).encode())
        bad[1] = 10
        self.assertIsNone(Packet.Packet.decode(bytes(bad)))
    # endregion cases


if __name__ == "__main__":
    unittest.main()
