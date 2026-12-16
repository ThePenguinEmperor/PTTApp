"""Wire format shared with the Android app: 7 byte header (magic, type, channel, sender id) and a body."""

import struct

HELLO = 1
AUDIO = 2
BYE = 3
INVITE = 4
PROBE = 5
CALL = 6
VERSION = 7
VOICE = 8
RESEND = 9
HEADER = 7
MAGIC = 0x50
_FORMAT = ">Bbbi"


class Packet:
    """One UDP datagram. Body: sender name for HELLO and PROBE (which asks for a HELLO back) and CALL (which rings everyone), mu-law audio for AUDIO, empty for BYE, "key|channel name|sender name" for INVITE. VoiceFrame has the bodies of VERSION, VOICE and RESEND; AUDIO is the older 8 kHz voice."""

    def __init__(self, kind, channel, sender, body=b""):
        self.kind = kind
        self.channel = channel
        self.sender = sender
        self.body = body

    # region codec
    def encode(self):
        """Writes the datagram bytes."""
        header = struct.pack(_FORMAT, MAGIC, self.kind, self.channel, self.sender)
        return header + self.body

    @staticmethod
    def decode(data):
        """Reads a datagram; returns None when it is not one of ours."""
        if len(data) < HEADER or data[0] != MAGIC:
            return None
        magic, kind, channel, sender = struct.unpack_from(_FORMAT, data)
        if kind not in range(HELLO, RESEND + 1):
            return None
        return Packet(kind, channel, sender, bytes(data[HEADER:]))
    # endregion codec
