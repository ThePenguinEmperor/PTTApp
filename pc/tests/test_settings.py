"""
Covers settings defaults, type checking of stored values and the device name fallback.
Run from pc/: python -m unittest tests.test_settings -v
"""

import os
import socket
import tempfile
import unittest
from unittest import mock

import Settings


class TestSettings(unittest.TestCase):
    """Settings storage cases."""

    # region cases
    def test_missing_file_gives_defaults(self):
        with tempfile.TemporaryDirectory() as folder, mock.patch.dict(os.environ, {"APPDATA": folder}):
            self.assertEqual(Settings.DEFAULTS, Settings.load())

    def test_round_trip_and_bad_types(self):
        with tempfile.TemporaryDirectory() as folder, mock.patch.dict(os.environ, {"APPDATA": folder}):
            Settings.save({"name": "Desk", "hear_self": "yes", "key_code": 0x78, "key_name": "F9"})
            values = Settings.load()
        self.assertEqual(("Desk", False, 0x78), (values["name"], values["hear_self"], values["key_code"]))

    def test_device_name_falls_back_and_cleans(self):
        self.assertEqual(socket.gethostname(), Settings.device_name({"name": "  "}))
        self.assertEqual("A B", Settings.device_name({"name": "A|B"}))
    # endregion cases


if __name__ == "__main__":
    unittest.main()
