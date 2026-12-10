"""
Covers the STUN request and the XOR-MAPPED-ADDRESS parser.
Run from pc/: python -m unittest tests.test_stun -v
"""

import struct
import unittest

import Stun


class TestStun(unittest.TestCase):
    """STUN codec cases."""

    # region cases
    def test_request_is_binding(self):
        data = Stun.request()
        self.assertEqual(20, len(data))
        self.assertEqual((1, 0, Stun.COOKIE), struct.unpack_from(">HHI", data))

    def test_xor_mapped_address_parses(self):
        port = 5000 ^ (Stun.COOKIE >> 16)
        ip = 0x01020304 ^ Stun.COOKIE
        body = struct.pack(">HHBBHI", 0x0020, 8, 0, 1, port, ip)
        data = struct.pack(">HHI", 0x0101, len(body), Stun.COOKIE) + bytes(12) + body
        self.assertTrue(Stun.is_response(data))
        self.assertEqual("1.2.3.4 5000", Stun.parse(data))

    def test_missing_address_gives_none(self):
        data = struct.pack(">HHI", 0x0101, 0, Stun.COOKIE) + bytes(12)
        self.assertIsNone(Stun.parse(data))
    # endregion cases


if __name__ == "__main__":
    unittest.main()
