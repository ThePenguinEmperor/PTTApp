"""
Covers the addresses a sweep visits and which addresses need no NAT keepalive.
Run from pc/: python -m unittest tests.test_net_info -v
"""

import unittest
from unittest import mock

import NetInfo


class TestNetInfo(unittest.TestCase):
    """Address rule cases."""

    # region cases
    def test_sweep_skips_own_address_and_tailscale(self):
        own = [("192.168.1.5", "192.168.1.255"), ("100.126.1.1", "100.126.1.1")]
        with mock.patch("NetInfo.ipv4_addresses", return_value=own):
            found = NetInfo.lan_hosts()
        self.assertEqual(253, len(found))
        self.assertNotIn("192.168.1.5", found)
        self.assertTrue(all(host.startswith("192.168.1.") for host in found))

    def test_near_addresses(self):
        for address in ("192.168.1.9", "::ffff:10.0.0.4", "fe80::1%3", "127.0.0.1"):
            self.assertTrue(NetInfo.is_near(address), address)
        for address in ("8.8.8.8", "::ffff:8.8.8.8", "2001:4860::1"):
            self.assertFalse(NetInfo.is_near(address), address)
    # endregion cases


if __name__ == "__main__":
    unittest.main()
