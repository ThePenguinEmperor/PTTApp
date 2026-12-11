"""Draws the PTT icon (white walkie-talkie on green, as on the phone) into Ptt.ico with PNG images, stdlib only."""

import os
import zlib
import struct

SIZES = (16, 24, 32, 48, 64, 256)
SUPERSAMPLE = 4
GREEN = (38, 120, 90)
RECTS_WHITE = ((60, 24, 64, 38),)
RECTS_GREEN = ((45, 44, 63, 56), (45, 62, 63, 65), (45, 68, 63, 71), (45, 74, 63, 77))


# region drawing
def _in_round_rect(x, y, left, top, right, bottom, radius):
    """True when a point is inside a rectangle with rounded corners."""
    nearest_x = min(max(x, left + radius), right - radius)
    nearest_y = min(max(y, top + radius), bottom - radius)
    return left <= x <= right and top <= y <= bottom and (x - nearest_x) ** 2 + (y - nearest_y) ** 2 <= radius ** 2


def _shape(x, y):
    """
    Returns 'radio', 'back' or None for a point in the unit square.
    The walkie-talkie matches the phone's 108 unit adaptive icon (icon_front.xml), mapped so 14..94 fills the square.
    """
    if not _in_round_rect(x, y, 0.02, 0.02, 0.98, 0.98, 0.2):
        return None
    vx, vy = 14 + 80 * x, 14 + 80 * y
    if any(l <= vx <= r and t <= vy <= b for l, t, r, b in RECTS_GREEN):
        return "back"
    if _in_round_rect(vx, vy, 38, 36, 70, 84, 6) or any(l <= vx <= r and t <= vy <= b for l, t, r, b in RECTS_WHITE):
        return "radio"
    return "back"


def _pixel(px, py, size):
    """Averages SUPERSAMPLE squared samples into one RGBA pixel."""
    totals = [0, 0, 0, 0]
    for sy in range(SUPERSAMPLE):
        for sx in range(SUPERSAMPLE):
            shape = _shape((px + (sx + 0.5) / SUPERSAMPLE) / size, (py + (sy + 0.5) / SUPERSAMPLE) / size)
            color = (255, 255, 255, 255) if shape == "radio" else GREEN + (255,) if shape == "back" else (0, 0, 0, 0)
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
