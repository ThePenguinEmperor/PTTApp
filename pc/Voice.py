"""
Microphone capture and per-member playback through the Windows waveIn/waveOut API, both at once.
Frames are 40 ms of 16 kHz PCM; they travel as mu-law. There is no echo cancelling: use a headset.
Talk keeps recording TAIL_S after release so the last word is sent. Each member's Inbox decides what plays when.
"""

import math
import time
import array
import ctypes
import threading
from ctypes import wintypes

import Log
import Ulaw
from Inbox import Inbox

RATE = 16000
FRAME_BYTES = 1280
IDLE_S = 3.0
TAIL_S = 0.3
_WAVE_MAPPER = 0xFFFFFFFF
_WHDR_DONE = 1
_QUEUED = 4
_FEED_S = 0.015
_CLEAR = (25, 75)
_OLD = (3, 3)
_WHOLE = (100000, 100000)
_BEEP_TRACK = "beep"
_winmm = ctypes.WinDLL("winmm")


# region rates
def halve(pcm):
    """Half the sample rate, for apps that know only 8 kHz."""
    samples = memoryview(pcm).cast("h")
    return array.array("h", ((a + b) // 2 for a, b in zip(samples[::2], samples[1::2]))).tobytes()


def double(pcm):
    """Twice the sample rate, for sound from such apps."""
    samples = memoryview(pcm).cast("h").tolist()
    after = samples[1:] + samples[-1:]
    return array.array("h", (v for a, b in zip(samples, after) for v in (a, (a + b) // 2))).tobytes()
# endregion rates


# region win_structures
class _WaveFormat(ctypes.Structure):
    """WAVEFORMATEX."""
    _fields_ = [("format_tag", wintypes.WORD), ("channels", wintypes.WORD), ("rate", wintypes.DWORD),
                ("byte_rate", wintypes.DWORD), ("block_align", wintypes.WORD), ("bits", wintypes.WORD), ("extra", wintypes.WORD)]


class _WaveHeader(ctypes.Structure):
    """WAVEHDR."""
    _fields_ = [("data", ctypes.c_void_p), ("length", wintypes.DWORD), ("recorded", wintypes.DWORD),
                ("user", ctypes.c_size_t), ("flags", wintypes.DWORD), ("loops", wintypes.DWORD),
                ("next", ctypes.c_void_p), ("reserved", ctypes.c_size_t)]
# endregion win_structures


_FORMAT = _WaveFormat(1, 1, RATE, RATE * 2, 2, 16, 0)
_HEADER_SIZE = ctypes.sizeof(_WaveHeader)


class Voice:
    """Talks from the default microphone and plays each member on its own default output stream."""

    def __init__(self, on_frame, on_end, on_missing):
        """Both talk callbacks and on_missing(member, frame numbers to ask for again) run on voice threads."""
        self._on_frame = on_frame
        self._on_end = on_end
        self._on_missing = on_missing
        self._feeding = False
        self._recording = False
        self._stop_at = math.inf
        self._talk_lock = threading.Lock()
        self._tracks = {}
        self._lock = threading.Lock()

    # region talking
    def set_talk(self, on):
        """Starts sending microphone frames, or stops after TAIL_S."""
        with self._talk_lock:
            self._stop_at = math.inf if on else time.time() + TAIL_S
            start = on and not self._recording
            self._recording = self._recording or on
        if start:
            threading.Thread(target=self._capture_loop, daemon=True).start()

    def _keep_recording(self):
        """False once the tail has passed; then a new set_talk(True) starts a fresh capture thread."""
        with self._talk_lock:
            self._recording = time.time() < self._stop_at
            return self._recording

    def _capture_loop(self):
        handle = ctypes.c_void_p()
        if _winmm.waveInOpen(ctypes.byref(handle), _WAVE_MAPPER, ctypes.byref(_FORMAT), None, None, 0) != 0:
            Log.error("mic", "no input device")
            with self._talk_lock:
                self._recording = False
            return
        buffers = [ctypes.create_string_buffer(FRAME_BYTES) for i in range(4)]
        headers = [_WaveHeader(ctypes.cast(b, ctypes.c_void_p), FRAME_BYTES) for b in buffers]
        for header in headers:
            _winmm.waveInPrepareHeader(handle, ctypes.byref(header), _HEADER_SIZE)
            _winmm.waveInAddBuffer(handle, ctypes.byref(header), _HEADER_SIZE)
        _winmm.waveInStart(handle)
        index = 0
        while self._keep_recording():
            header = headers[index]
            if not header.flags & _WHDR_DONE:
                time.sleep(0.005)
                continue
            if header.recorded == FRAME_BYTES:
                self._on_frame(buffers[index].raw)
            header.flags &= ~_WHDR_DONE
            _winmm.waveInAddBuffer(handle, ctypes.byref(header), _HEADER_SIZE)
            index = (index + 1) % len(headers)
        _winmm.waveInReset(handle)
        for header in headers:
            _winmm.waveInUnprepareHeader(handle, ctypes.byref(header), _HEADER_SIZE)
        _winmm.waveInClose(handle)
        self._on_end()
    # endregion talking

    # region listening
    def receive(self, sender, frame, whole=False):
        """Takes one numbered frame (first, number, sound or None at the end); whole plays only a complete message."""
        with self._lock:
            track = self._tracks.get(sender) or self._open_track(sender, _WHOLE if whole else _CLEAR)
            if track is not None:
                self._put(track, frame)

    def play(self, sender, pcm):
        """Queues a frame without a number, from an older app."""
        with self._lock:
            track = self._tracks.get(sender) or self._open_track(sender, _OLD)
            if track is not None:
                self._put(track, (track["count"], track["count"], Ulaw.encode(pcm)))
                track["count"] = (track["count"] + 1) & 0xFFFF

    def drop(self, sender):
        """Drops a member's sound that has not played yet."""
        with self._lock:
            if sender in self._tracks:
                self._close_track(self._tracks.pop(sender))

    def _put(self, track, frame):
        track["last_write"] = time.time()
        track["inbox"].put(*frame, time.time())
        if not self._feeding:
            self._feeding = True
            threading.Thread(target=self._feed_loop, daemon=True).start()

    def _feed_loop(self):
        """Keeps every member's stream filled until all are closed."""
        while True:
            wanted = []
            with self._lock:
                members = {s: t for s, t in self._tracks.items() if s != _BEEP_TRACK}
                if not members:
                    self._feeding = False
                    return
                for sender, track in members.items():
                    self._fill(track)
                    wanted.append((sender, track["inbox"].missing(time.time())))
            for sender, numbers in wanted:
                if numbers:
                    self._on_missing(sender, numbers)
            time.sleep(_FEED_S)

    def _fill(self, track):
        self._free(track)
        while len(track["pending"]) < _QUEUED:
            frame = track["inbox"].take(time.time(), len(track["pending"]) < 2)
            if frame is None:
                return
            track["last_write"] = time.time()
            self._write(track, Ulaw.decode(frame))

    def beep(self, starting):
        """Plays a short high tone when talking starts and a lower one when it stops, like the phone."""
        hertz = 1200 if starting else 700
        tone = array.array("h", (int(6000 * math.sin(2 * math.pi * hertz * i / RATE)) for i in range(RATE * 12 // 100)))
        self._play_now(tone.tobytes())

    def ring(self):
        """Plays three short double tones when someone calls."""
        part = RATE // 10
        tone = [int(8000 * math.sin(2 * math.pi * (900 if i < part else 1300) * i / RATE)) for i in range(part * 2)]
        self._play_now(array.array("h", (tone + [0] * part * 3) * 3).tobytes())

    def _play_now(self, pcm):
        with self._lock:
            track = self._tracks.get(_BEEP_TRACK) or self._open_track(_BEEP_TRACK, _OLD)
            if track is not None:
                track["last_write"] = time.time()
                self._free(track)
                self._write(track, pcm)

    def cleanup(self):
        """Closes the streams of members silent for IDLE_S."""
        now = time.time()
        with self._lock:
            for sender in [s for s, t in self._tracks.items() if now - t["last_write"] > IDLE_S]:
                self._close_track(self._tracks.pop(sender))

    def close(self):
        """Stops everything."""
        self._stop_at = 0.0
        with self._lock:
            for track in self._tracks.values():
                self._close_track(track)
            self._tracks.clear()

    def _open_track(self, sender, cushion):
        handle = ctypes.c_void_p()
        if _winmm.waveOutOpen(ctypes.byref(handle), _WAVE_MAPPER, ctypes.byref(_FORMAT), None, None, 0) != 0:
            Log.error("speaker", "no output device")
            return None
        track = {"handle": handle, "last_write": time.time(), "pending": [], "count": 0, "inbox": Inbox(*cushion)}
        self._tracks[sender] = track
        return track

    def _write(self, track, pcm):
        buffer = ctypes.create_string_buffer(pcm, len(pcm))
        header = _WaveHeader(ctypes.cast(buffer, ctypes.c_void_p), len(pcm))
        _winmm.waveOutPrepareHeader(track["handle"], ctypes.byref(header), _HEADER_SIZE)
        _winmm.waveOutWrite(track["handle"], ctypes.byref(header), _HEADER_SIZE)
        track["pending"].append((header, buffer))

    def _free(self, track):
        track["pending"] = [p for p in track["pending"] if not self._release_done(track["handle"], p)]

    def _release_done(self, handle, pending):
        """Unprepares a finished buffer; returns True when it may be dropped."""
        header = pending[0]
        if not header.flags & _WHDR_DONE:
            return False
        _winmm.waveOutUnprepareHeader(handle, ctypes.byref(header), _HEADER_SIZE)
        return True

    def _close_track(self, track):
        _winmm.waveOutReset(track["handle"])
        for header, buffer in track["pending"]:
            _winmm.waveOutUnprepareHeader(track["handle"], ctypes.byref(header), _HEADER_SIZE)
        _winmm.waveOutClose(track["handle"])
    # endregion listening
