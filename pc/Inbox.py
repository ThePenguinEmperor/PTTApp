"""
Puts one member's voice frames back in order before they play, with the same rules as the Android app.
Playback starts once a cushion has arrived, or a short message is complete, so lost frames can be asked for again.
"""

GAP_S = 0.4
ASK_S = 0.12
MAX_ASK = 40
MAX_JUMP = 200
SAMPLES = 640
_START = 1 << 20
_SILENCE = b"\xff" * SAMPLES


class Inbox:
    """Each stall makes the cushion larger, up to most; calm messages shrink it back toward least."""

    def __init__(self, least, most):
        self.cushion = least
        self.lost = 0
        self.playing = False
        self._least = least
        self._most = most
        self._frames = {}
        self._asked = {}
        self._expected = -1
        self._highest = -1
        self._end = -1
        self._last_at = 0.0
        self._last = None

    # region arriving
    def put(self, first, number, frame, now):
        """Adds a frame, or the end of a message when frame is None; numbers are 16 bit, first starts the message."""
        at = self._place(number)
        start = at - ((number - first) & 0xFFFF)
        if self._expected < 0 or not self._frames and start > self._expected or at - self._highest > MAX_JUMP:
            self._frames.clear()
            self._expected = start if at - start <= MAX_JUMP else at
            self._highest = self._expected
        if at < self._expected:
            return
        self._last_at = now
        if frame is None:
            self._end = at
            self._highest = max(self._highest, at)
            return
        self._frames[at] = frame
        self._highest = max(self._highest, at + 1)

    def missing(self, now):
        """Numbers to ask the sender for again now, each at most every ASK_S."""
        self._asked = {at: when for at, when in self._asked.items() if at >= self._expected}
        found = [at for at in range(self._expected, self._highest)
                 if at not in self._frames and now - self._asked.get(at, 0.0) >= ASK_S][:MAX_ASK]
        self._asked.update((at, now) for at in found)
        return [at & 0xFFFF for at in found]

    def _place(self, number):
        base = _START if self._expected < 0 else self._expected
        return base + ((number - base + 0x8000) & 0xFFFF) - 0x8000
    # endregion arriving

    # region playing
    def take(self, now, urgent):
        """The next frame to play, or None to wait; when urgent, a missing frame is replaced instead of waited for."""
        self.playing = self.playing or self._is_ready(now)
        if not self.playing:
            return None
        frame = self._frames.pop(self._expected, None)
        if frame is not None:
            self._expected += 1
            self._last = frame
            return frame
        if self._expected < self._highest:
            return self._replace() if urgent else None
        if urgent:
            self.playing = False
            calm = self._end == self._highest
            self.cushion = max(self.cushion - 1, self._least) if calm else min(self.cushion + self.cushion // 2 + 1, self._most)
        return None

    def _is_ready(self, now):
        waiting = self._highest - self._expected
        complete = waiting > 0 and self._end == self._highest and all(at in self._frames for at in range(self._expected, self._highest))
        return waiting > 0 and (waiting >= self.cushion or complete or now - self._last_at > GAP_S)

    def _replace(self):
        """Repeats the frame before a short hole, then falls silent."""
        before = self._last
        self._expected += 1
        self.lost += 1
        self._last = None
        return before or _SILENCE
    # endregion playing
