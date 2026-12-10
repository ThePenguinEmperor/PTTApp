"""Draws the PTT icon (white microphone on a blue disc) into Ptt.ico with PNG images, stdlib only."""

import os
import zlib
import struct

SIZES = (16, 24, 32, 48, 64, 256)
SUPERSAMPLE = 4
BLUE = (45, 108, 223)


# region drawing
def _shape(x, y):
    """Returns 'mic', 'disc' or None for a point in the unit square."""
    if (x - 0.5) ** 2 + (y - 0.5) ** 2 > 0.48 ** 2:
        return None
    capsule = abs(x - 0.5) <= 0.1 and 0.3 <= y <= 0.46 or min((x - 0.5) ** 2 + (y - c) ** 2 for c in (0.3, 0.46)) <= 0.01
    ring = abs(((x - 0.5) ** 2 + (y - 0.46) ** 2) ** 0.5 - 0.18) <= 0.025 and y >= 0.46
    stand = abs(x - 0.5) <= 0.022 and 0.64 <= y <= 0.74 or abs(x - 0.5) <= 0.12 and 0.72 <= y <= 0.76
    return "mic" if capsule or ring or stand else "disc"


def _pixel(px, py, size):
    """Averages SUPERSAMPLE squared samples into one RGBA pixel."""
    totals = [0, 0, 0, 0]
    for sy in range(SUPERSAMPLE):
        for sx in range(SUPERSAMPLE):
            shape = _shape((px + (sx + 0.5) / SUPERSAMPLE) / size, (py + (sy + 0.5) / SUPERSAMPLE) / size)
            color = (255, 255, 255, 255) if shape == "mic" else BLUE + (255,) if shape == "disc" else (0, 0, 0, 0)
            totals = [t + c for t, c in zip(totals, color)]
    count = SUPERSAMPLE * SUPERSAMPLE
    alpha = totals[3] / count
    rgb = [int(t / (totals[3] / 255)) if alpha else 0 for t in totals[:3]]
    return bytes(rgb + [int(alpha)])
# endregion drawing


# region encoding
def _png(size):
    """Encodes one size as PNG bytes."""
    rows = b"".join(b"\x00" + b"".join(_pixel(x, y, size) for x in range(size)) for y in range(size))
    chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    header = struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b"")


def main():
    """Writes Ptt.ico next to this tools folder."""
    images = [_png(size) for size in SIZES]
    offset = 6 + 16 * len(images)
    entries = b""
    for size, image in zip(SIZES, images):
        entries += struct.pack("<BBBBHHII", size % 256, size % 256, 0, 0, 1, 32, len(image), offset)
        offset += len(image)
    path = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "Ptt.ico")
    with open(path, "wb") as file:
        file.write(struct.pack("<HHH", 0, 1, len(images)) + entries + b"".join(images))
    print("Wrote " + path)
# endregion encoding


if __name__ == "__main__":
    main()
