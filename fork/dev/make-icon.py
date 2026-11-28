#!/usr/bin/env python3
"""Draw Agent Kit's launcher icon as PNG files, for Android 7 and older.

Newer Android uses the vector in app/src/main/res/drawable/ic_kit_foreground.xml on the
colour kit_icon_background. This draws the same shapes: the numbers below are that
file's, in its 108-unit grid. Needs nothing but Python.

    python3 fork/dev/make-icon.py        (from the repository's root)
"""
import pathlib, struct, zlib

BACKGROUND = (0x1A, 0x5F, 0xD0)
WHITE = (255, 255, 255)
SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
SAMPLES = 4  # per pixel and axis, for smooth edges


def in_rounded_rect(x, y, x0, y0, x1, y1, r):
    if not (x0 <= x <= x1 and y0 <= y <= y1):
        return False
    cx = min(max(x, x0 + r), x1 - r)
    cy = min(max(y, y0 + r), y1 - r)
    return (x - cx) ** 2 + (y - cy) ** 2 <= r * r


def star_outline():
    """The spark's edge as a polygon: four curves, each from a tip to the next."""
    tips = [(54, 44), (64, 54), (54, 64), (44, 54)]
    controls = [(55.3, 52.7), (55.3, 55.3), (52.7, 55.3), (52.7, 52.7)]
    points = []
    for i in range(4):
        (ax, ay), (bx, by), (cx, cy) = tips[i], controls[i], tips[(i + 1) % 4]
        for step in range(12):
            t = step / 12
            points.append(((1 - t) ** 2 * ax + 2 * (1 - t) * t * bx + t * t * cx,
                           (1 - t) ** 2 * ay + 2 * (1 - t) * t * by + t * t * cy))
    return points


STAR = star_outline()


def in_polygon(x, y, points):
    inside = False
    for i in range(len(points)):
        (x0, y0), (x1, y1) = points[i], points[i - 1]
        if (y0 > y) != (y1 > y) and x < (x1 - x0) * (y - y0) / (y1 - y0) + x0:
            inside = not inside
    return inside


def in_foreground(x, y):
    """x, y in the vector's 108-unit grid."""
    phone = in_rounded_rect(x, y, 38, 27, 70, 81, 8) and not in_rounded_rect(x, y, 42, 31, 66, 77, 4)
    return phone or in_polygon(x, y, STAR)


def draw(size, round_shape):
    # The plate fills most of the square; the vector's middle 72 units land on it, as
    # they do in an adaptive icon.
    inset = size * 0.06
    plate = size - 2 * inset
    rows = []
    for py in range(size):
        row = bytearray([0])
        for px in range(size):
            white = blue = 0
            for sy in range(SAMPLES):
                for sx in range(SAMPLES):
                    x = px + (sx + 0.5) / SAMPLES
                    y = py + (sy + 0.5) / SAMPLES
                    if round_shape:
                        on_plate = (x - size / 2) ** 2 + (y - size / 2) ** 2 <= (plate / 2) ** 2
                    else:
                        on_plate = in_rounded_rect(x, y, inset, inset, size - inset, size - inset, plate * 0.22)
                    if not on_plate:
                        continue
                    gx = 18 + (x - inset) / plate * 72
                    gy = 18 + (y - inset) / plate * 72
                    if in_foreground(gx, gy):
                        white += 1
                    else:
                        blue += 1
            total = SAMPLES * SAMPLES
            covered = white + blue
            if covered == 0:
                row += bytes((0, 0, 0, 0))
            else:
                rgb = [round((WHITE[c] * white + BACKGROUND[c] * blue) / covered) for c in range(3)]
                row += bytes(rgb + [round(255 * covered / total)])
        rows.append(bytes(row))
    return png(size, size, b"".join(rows))


def png(width, height, raw):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def main():
    res = pathlib.Path("app/src/main/res")
    assert res.is_dir(), "run this from the repository's root"
    for density, size in SIZES.items():
        folder = res / ("mipmap-" + density)
        folder.mkdir(exist_ok=True)
        (folder / "ic_kit_launcher.png").write_bytes(draw(size, False))
        (folder / "ic_kit_launcher_round.png").write_bytes(draw(size, True))
        print(density, size)


if __name__ == "__main__":
    main()
