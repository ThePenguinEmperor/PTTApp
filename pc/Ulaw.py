"""G.711 mu-law codec, same as the Android app: 16 bit PCM to 8 bits per sample."""

import array

BIAS = 0x84
CLIP = 32635


# region samples
def encode_sample(value):
    """Encodes one signed 16 bit sample."""
    sign = 0x80 if value < 0 else 0
    magnitude = min(-value if value < 0 else value, CLIP) + BIAS
    exponent = 7
    while exponent > 0 and magnitude & (0x4000 >> (7 - exponent)) == 0:
        exponent -= 1
    mantissa = (magnitude >> (exponent + 3)) & 0x0F
    return ~(sign | (exponent << 4) | mantissa) & 0xFF


def decode_sample(code):
    """Decodes one mu-law byte to a signed 16 bit sample."""
    value = ~code & 0xFF
    exponent = (value >> 4) & 7
    magnitude = ((((value & 0x0F) << 3) + BIAS) << exponent) - BIAS
    return -magnitude if value & 0x80 else magnitude
# endregion samples


_ENCODE = bytes(encode_sample(v - 65536 if v > 32767 else v) for v in range(65536))
_DECODE = [decode_sample(c) for c in range(256)]


# region frames
def encode(pcm):
    """Encodes little endian 16 bit PCM bytes to mu-law, one byte per sample."""
    samples = memoryview(pcm).cast("H")
    return bytes(map(_ENCODE.__getitem__, samples))


def decode(ulaw):
    """Decodes mu-law bytes to little endian 16 bit PCM."""
    samples = array.array("h", map(_DECODE.__getitem__, ulaw))
    return samples.tobytes()
# endregion frames
