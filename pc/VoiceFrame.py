"""
Bodies of the numbered voice packets, shared with the Android app.
VOICE: 16 bit number of the message's first frame, 16 bit number of this one, then 40 ms of 16 kHz mu-law; no sound marks the end.
RESEND: the id of the member who talked, then the 16 bit numbers to send again.
VERSION: the sender's build (0 for a PC), then the newest build it knows of.
"""

import struct
import threading

SAMPLES = 640
KEEP = 150
_VOICE = struct.Struct(">HH")
_VERSION = struct.Struct(">ii")


# region bodies
def voice(first, number, sound):
    """Writes a VOICE body; sound is empty at the end of a message."""
    return _VOICE.pack(first, number) + sound


def read_voice(body):
    """Returns (first, number, sound or None at the end), or None when the size is wrong."""
    if len(body) not in (_VOICE.size, _VOICE.size + SAMPLES):
        return None
    first, number = _VOICE.unpack_from(body)
    return first, number, body[_VOICE.size:] or None


def resend(talker, numbers):
    """Writes a RESEND body."""
    return struct.pack(">i" + str(len(numbers)) + "H", talker, *numbers)


def read_resend(body, me):
    """Returns the numbers of a RESEND body meant for me; empty when it is for another member."""
    if len(body) < 4 or len(body) % 2 or struct.unpack_from(">i", body)[0] != me:
        return []
    return list(struct.unpack_from(">" + str(len(body) // 2 - 2) + "H", body, 4))


def version(newest):
    """Writes a PC's VERSION body."""
    return _VERSION.pack(0, newest)
# endregion bodies


class Outbox:
    """Numbers this PC's voice frames and keeps the last few seconds, to send lost ones again."""

    def __init__(self):
        self._sent = {}
        self._next = 0
        self._first = None
        self._lock = threading.Lock()

    # region numbering
    def add(self, sound):
        """Returns the VOICE body for the next frame; the first one after finish() starts a message."""
        with self._lock:
            if self._first is None:
                self._first = self._next
            body = voice(self._first, self._next, sound)
            self._sent[self._next] = body
            self._sent.pop((self._next - KEEP) & 0xFFFF, None)
            self._next = (self._next + 1) & 0xFFFF
            return body

    def finish(self):
        """Returns the body that ends the message, or None when none is open."""
        with self._lock:
            if self._first is None:
                return None
            body = voice(self._first, self._next, b"")
            self._first = None
            return body

    def again(self, numbers):
        """Returns the bodies of these frames that are still kept."""
        with self._lock:
            return [self._sent[number] for number in numbers if number in self._sent]
    # endregion numbering
