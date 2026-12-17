"""
Covers the command Windows runs, and that running from source adds nothing.
Run from pc/: python -m unittest tests.test_autostart -v
"""

import unittest
from unittest import mock

import Autostart


class AutostartTest(unittest.TestCase):
    """The registry itself is never touched."""

    # region cases
    def test_command_quotes_the_path_and_starts_hidden(self):
        self.assertEqual('"C:\\My Apps\\PTT.exe" --tray', Autostart.command("C:\\My Apps\\PTT.exe"))

    def test_source_run_adds_nothing(self):
        with mock.patch.object(Autostart.winreg, "OpenKey") as opened:
            Autostart.set_on(True)
        opened.assert_not_called()
    # endregion cases


if __name__ == "__main__":
    unittest.main()
