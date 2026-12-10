"""
Address exchange through ntfy.sh, same as the Android app; no voice passes through it.
Announcements go to a topic hashed from the channel name, sealed with AES-GCM under a key from the name.
"""

import os
import json
import time
import base64
import hashlib
import binascii
import threading
import urllib.request

import Log
import AesGcm

BASE = "https://ntfy.sh/"


# region sealing
def _digest(prefix, channel_name):
    """SHA-256 of the prefix and the trimmed, lower case channel name."""
    text = prefix + channel_name.strip().lower()
    return hashlib.sha256(text.encode("utf-8")).digest()


def topic(channel_name):
    """Topic for a channel name; the name itself never leaves the PC."""
    digest = _digest("pttapp:", channel_name)
    return "ptt" + digest[:12].hex()


def seal(channel_name, text):
    """Encrypts text for the channel as base64 of IV and AES-GCM cipher text."""
    iv = os.urandom(12)
    sealed = AesGcm.encrypt(_digest("pttapp-key:", channel_name), iv, text.encode("utf-8"))
    return base64.b64encode(iv + sealed).decode("ascii")


def open_sealed(channel_name, sealed):
    """Decrypts a sealed message; None when it is not from this channel or was changed."""
    try:
        data = base64.b64decode(sealed, validate=True)
    except (binascii.Error, ValueError):
        return None
    plain = AesGcm.decrypt(_digest("pttapp-key:", channel_name), data[:12], data[12:]) if len(data) > 12 else None
    return None if plain is None else plain.decode("utf-8", "replace")
# endregion sealing


class Rendezvous:
    """Listens on the channel topic and posts this PC's announcements."""

    def __init__(self, channel_name, on_message):
        self._name = channel_name
        self._topic = topic(channel_name)
        self._on_message = on_message
        self._running = True
        threading.Thread(target=self._listen_loop, daemon=True).start()

    # region api
    def publish(self, text):
        """Posts one announcement in the background."""
        sealed = seal(self._name, text)
        threading.Thread(target=self._post, args=(sealed,), daemon=True).start()

    def close(self):
        """Stops listening; the open stream ends at its next event or timeout, and its lines are ignored."""
        self._running = False
    # endregion api

    # region network
    def _post(self, sealed):
        request = urllib.request.Request(BASE + self._topic, data=sealed.encode("ascii"), headers={"Cache": "no"}, method="POST")
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                response.read()
        except OSError as e:
            Log.error("publish", e)

    def _listen_loop(self):
        while self._running:
            try:
                with urllib.request.urlopen(BASE + self._topic + "/json", timeout=120) as response:
                    for line in response:
                        if not self._running:
                            return
                        self._on_line(line)
            except (OSError, ValueError) as e:
                if self._running:
                    Log.error("listen", e)
            if self._running:
                time.sleep(5)

    def _on_line(self, line):
        try:
            event = json.loads(line)
        except ValueError:
            return
        text = open_sealed(self._name, event.get("message", "")) if event.get("event") == "message" else None
        if text is not None and self._running:
            self._on_message(text)
    # endregion network
