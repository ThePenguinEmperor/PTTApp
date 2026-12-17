"""
Covers the phone app server: picking the newest build, its description and which clients are allowed.
Run from pc/: python -m unittest tests.test_ota_server -v
"""

import os
import hashlib
import tempfile
import unittest
from unittest import mock

import OtaServer


class TestOtaServer(unittest.TestCase):
    """Phone app server cases."""

    # region cases
    def test_newest_build_wins_and_other_files_are_ignored(self):
        with tempfile.TemporaryDirectory() as folder:
            for name in ("PTT-999.apk", "PTT-1030.apk", "PTT-2000.apk.part", "other.apk"):
                open(os.path.join(folder, name), "wb").close()
            self.assertEqual((1030, os.path.join(folder, "PTT-1030.apk")), OtaServer.newest(folder))

    def test_missing_folder_offers_nothing(self):
        with mock.patch("NetInfo.ipv4_addresses", return_value=[("100.64.0.2", "100.64.0.2")]):
            found = OtaServer.describe("no_such_folder")
        self.assertEqual({"available": False, "hosts": ["100.64.0.2"]}, found)

    def test_description_matches_the_file(self):
        with tempfile.TemporaryDirectory() as folder, mock.patch("NetInfo.ipv4_addresses", return_value=[]):
            with open(os.path.join(folder, "PTT-7.apk"), "wb") as file:
                file.write(b"app")
            found = OtaServer.describe(folder)
        self.assertEqual((7, 3, hashlib.sha256(b"app").hexdigest()), (found["version_code"], found["size"], found["sha256"]))

    def test_only_private_and_tailscale_clients(self):
        for address in ("127.0.0.1", "192.168.1.9", "100.126.1.1", "fd7a:115c:a1e0::5", "::ffff:10.0.0.4"):
            self.assertTrue(OtaServer.is_allowed(address), address)
        for address in ("8.8.8.8", "100.128.0.1", "2001:4860::1"):
            self.assertFalse(OtaServer.is_allowed(address), address)
    # endregion cases


if __name__ == "__main__":
    unittest.main()
