"""
PTT for Windows, the companion of the Android app: a pywebview window built with jinker.
Run the built PTT.exe, or from source: pythonw PttPc.py. Closing the window hides it in the tray; --tray starts it there.
"""

import os
import sys
import time
import ctypes
import threading

import webview

import Autostart
import OtaServer
from Tray import Tray
from Link import LAN, NET
from Radio import Radio, TICK_S

POLL_S = 0.05
MUTEX_NAME = "Local\\PttPcSingleInstance"
_ERROR_ALREADY_EXISTS = 183
WIFI_COUNT = 1


def resource_path(name):
    """Path of a bundled file, inside the exe's unpack folder when frozen."""
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, name)


class PttApi:
    """Bridge for the page (only native types cross it), plus the talk key and timer thread."""

    def __init__(self):
        self.radio = Radio()
        self._choosing_key = False
        self._mouse_down = False
        self._quitting = False
        self._window = None
        self._tray = None

    # region page_calls
    def get_state(self):
        """Snapshot of everything the page shows."""
        radio = self.radio
        current = radio.current_channel()
        selected = WIFI_COUNT + radio.channels.index(current) if current else radio.channel - 1
        members = [{"id": m["id"], "name": m["name"], "talking": m["talking"], "muted": m["muted"], "me": m["id"] == radio.my_id}
                   for m in radio.members.list(time.time())]
        return {"online": radio.online, "talking": radio.talking, "selected": selected, "saved": current is not None,
                "choices": ["WiFi - everyone here"] + ["# " + c["name"] for c in radio.channels],
                "where": self._where(), "notice": radio.notice(), "inviting": time.time() < radio.invite_until, "members": members,
                "key_name": radio.settings["key_name"], "choosing_key": self._choosing_key,
                "name": radio.settings["name"], "shown_name": radio.my_name, "hear_self": radio.settings["hear_self"],
                "autostart": Autostart.is_on(),
                "invite": dict(radio.invites[0]) if radio.invites else None}

    def choose(self, index):
        """Joins WiFi channel index + 1, or the saved channel after the WiFi ones."""
        if index < WIFI_COUNT:
            self.radio.connect(LAN, index + 1, "")
        elif index < WIFI_COUNT + len(self.radio.channels):
            self.radio.connect(NET, 0, self.radio.channels[index - WIFI_COUNT]["key"])

    def create_channel(self, name):
        """Saves a new private channel and joins it."""
        self.radio.create_channel(name)

    def call(self):
        """Rings everyone on the channel."""
        self.radio.call()

    def invite(self):
        """Broadcasts invites to the current private channel for 60 s."""
        self.radio.invite()

    def leave(self):
        """Forgets the current private channel."""
        self.radio.leave()

    def answer_invite(self, key, accept):
        """Answers the invite with this channel key."""
        found = [c for c in self.radio.invites if c["key"] == key]
        self.radio.invites = [c for c in self.radio.invites if c["key"] != key]
        if found:
            self.radio.answer(found[0], accept)

    def toggle_mute(self, member_id):
        """Mutes or unmutes a member for this session."""
        self.radio.members.toggle_mute(member_id)

    def set_mouse(self, down):
        """True while the page's talk button is held."""
        self._mouse_down = down
        self._poll_talk()

    def toggle_online(self, index):
        """Disconnects, or connects to the picked channel."""
        if self.radio.online:
            self.radio.go_offline()
        else:
            self.choose(index)

    def start_key_choice(self):
        """The next key pressed in the window becomes the talk key."""
        self._choosing_key = True
        self._mouse_down = False

    def cancel_key_choice(self):
        """Stops waiting for a new talk key."""
        self._choosing_key = False
        self._mouse_down = False

    def set_key(self, code, name):
        """Sets and saves the talk key from a Windows virtual key code."""
        settings = self.radio.settings
        self.radio.update_settings(settings["name"], settings["hear_self"], int(code), str(name))
        self._choosing_key = False

    def save_settings(self, name, hear_self):
        """Saves this PC's name and the hear yourself option."""
        settings = self.radio.settings
        self.radio.update_settings(str(name), bool(hear_self), settings["key_code"], settings["key_name"])

    def set_autostart(self, on):
        """Starts PTT with Windows, or no longer."""
        Autostart.set_on(bool(on))
    # endregion page_calls

    # region app
    def run(self):
        """Opens the window and the tray, then blocks until Quit."""
        hidden = Autostart.TRAY in sys.argv
        self.radio.set_watched(not hidden)
        self._window = webview.create_window("PTT", resource_path(os.path.join("web", "index.html")), js_api=self,
                                             width=380, height=560, min_size=(320, 420), hidden=hidden)
        self._window.events.closing += self._on_closing
        self._window.events.minimized += lambda: self.radio.set_watched(False)
        self._window.events.restored += lambda: self.radio.set_watched(True)
        self._tray = Tray("PTT", resource_path("Ptt.ico"), self._tray_menu, self._on_tray)
        threading.Thread(target=self._timer_loop, daemon=True).start()
        webview.start()
        self._quit()

    def _where(self):
        current = self.radio.current_channel()
        return "# " + current["name"] if current else "WiFi"

    def _poll_talk(self):
        """Talks while the button is held or the talk key is down anywhere in Windows."""
        key_down = not self._choosing_key and ctypes.windll.user32.GetAsyncKeyState(self.radio.settings["key_code"]) & 0x8000
        if self._mouse_down or key_down:
            self.radio.start_talk()
        else:
            self.radio.stop_talk()

    def _timer_loop(self):
        last_tick = 0.0
        while not self._quitting:
            self._poll_talk()
            if time.time() - last_tick >= TICK_S:
                last_tick = time.time()
                self.radio.tick()
                status = self._where() if self.radio.online else "Offline"
                self._tray.set_tip("PTT: " + status)
            time.sleep(POLL_S)

    def _on_closing(self):
        """Hides to the tray instead of closing, unless quitting; False cancels the close."""
        if self._quitting:
            return True
        self._window.hide()
        self.radio.set_watched(False)
        return False

    def _tray_menu(self):
        return [("show", "Show"), ("online", "Disconnect" if self.radio.online else "Connect"), ("quit", "Quit")]

    def _on_tray(self, command):
        if command == "show":
            self._window.show()
            self._window.restore()
            self.radio.set_watched(True)
        elif command == "online":
            self.toggle_online(self.get_state()["selected"])
        elif command == "quit":
            self._quitting = True
            self._window.destroy()

    def _quit(self):
        self._quitting = True
        self.radio.close()
        self._tray.close()
    # endregion app


def acquire_instance():
    """Returns a named mutex handle to keep while running, or None when another instance holds it."""
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel32.CreateMutexW.restype = ctypes.c_void_p
    handle = kernel32.CreateMutexW(None, False, MUTEX_NAME)
    return None if ctypes.get_last_error() == _ERROR_ALREADY_EXISTS else handle


def show_first_instance():
    """Brings back the running instance's window, retrying while it is still starting up."""
    for attempt in range(20):
        if Tray.show_running():
            return
        time.sleep(0.25)


if __name__ == "__main__":
    instance = acquire_instance()
    if instance is None:
        show_first_instance()
    else:
        OtaServer.start()
        PttApi().run()
