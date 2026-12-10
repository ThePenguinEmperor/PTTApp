"""Minimal STUN binding request and response parser, to learn the public UDP address."""

import os
import struct

HOST = "stun.l.google.com"
PORT = 19302
COOKIE = 0x2112A442
_XOR_MAPPED = 0x0020
_MAPPED = 0x0001


# region codec
def request():
    """Builds a 20 byte binding request."""
    header = struct.pack(">HHI", 1, 0, COOKIE)
    return header + os.urandom(12)


def is_response(data):
    """True when the datagram is a STUN binding success response."""
    return len(data) >= 20 and data[0] == 1 and data[1] == 1


def parse(data):
    """Returns the public IPv4 address as "ip port", or None when the response has none."""
    position = 20
    while len(data) - position >= 4:
        kind, size = struct.unpack_from(">HH", data, position)
        start = position + 4
        if size > len(data) - start:
            return None
        if kind in (_XOR_MAPPED, _MAPPED) and size >= 8 and data[start + 1] == 1:
            xor = kind == _XOR_MAPPED
            port, ip = struct.unpack_from(">HI", data, start + 2)
            port ^= (COOKIE >> 16) if xor else 0
            ip ^= COOKIE if xor else 0
            return ".".join(str((ip >> s) & 255) for s in (24, 16, 8, 0)) + " " + str(port)
        position = start + ((size + 3) & ~3)
    return None
# endregion codec
