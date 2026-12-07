#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Toxi contributors
# SPDX-License-Identifier: GPL-3.0-only
"""Cuts the paper-bag mascot art out of the owner's concept board.

The source is branding/asset-pack/source/asset-board-preview.png: one
generated board with every sticker, illustration and logo painted on a
near-black background. The pack's own PNG crops are not used: they keep a
grey halo, slivers of the neighbouring art and, in places, holes where
white was keyed out. Every piece is cut again here with a real alpha matte:

1. The board is flattened on black (its own alpha channel is noise from an
   earlier automatic cutout) and the region of the piece is cropped.
2. Background is what is dark AND connected to the border of the crop.
   Dark pixels enclosed by the art (eyes, outlines, the logo's plate) are
   not reachable from the border and stay opaque.
3. Detached parts are kept ("zZ", sparkles, glitch streaks) unless they
   touch the border of the crop, lie in a listed drop box (neighbours), are
   only a few pixels large or are faint smudges of glow.
4. Along the outer edge the colour is un-mixed from the black it was
   painted on: observed = alpha * colour, with the brightness of the
   nearest solid pixels as the reference for alpha 1. The art therefore
   has no dark fringe on white and no light fringe on dark. The neon glow
   around the art is cut away; the UI draws glow natively where it wants it.
5. The result is trimmed to its content, padded by PAD transparent pixels
   and written as lossless WebP. Nothing is ever scaled.

Usage: branding/make_mascots.py [OUT_DIR] [--check]
  OUT_DIR  defaults to app/src/main/res/drawable-nodpi
  --check  writes nothing; exits 1 if a file in OUT_DIR differs
Needs Pillow and numpy. The output depends only on the source image, this
script and the WebP encoder of the installed Pillow (written with Pillow
12.x / libwebp 1.5; another encoder version may produce different bytes
for the same pixels). See branding/MASCOTS.md for what ships and why.
"""

import io
import pathlib
import sys

import numpy as np
from PIL import Image, ImageDraw

ROOT = pathlib.Path(__file__).resolve().parent.parent
BOARD = ROOT / "branding" / "asset-pack" / "source" / "asset-board-preview.png"
DEFAULT_OUT = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi"

# A pixel darker than this (largest channel, 0..255) can be background.
DARK = 64
# The level of the board's "black"; the zero point when un-mixing the edge.
FLOOR = 14
# Detached specks smaller than this many pixels are noise, not art.
MIN_AREA = 12
# Detached parts whose brightest pixel stays below this are smudges of glow.
FAINT = 170
PAD = 4
# Breaks in an outline up to 2 * GAP pixels wide do not leak (see cut()).
GAP = 1
# Width in pixels of the soft edge of the board's art that is un-mixed.
BAND = 3

# The wordmark is white letters on a black contour that cannot be told from
# the board's black. The contour is rebuilt: everything within PLATE pixels
# of a letter is opaque and keeps the board's own (black) pixels.
PLATE = 5
PLATED = {"logo_wordmark"}

# name: (box on the board (left, top, right, bottom), drop boxes in board coordinates)
ASSETS = {
    "logo_primary": ((44, 2, 400, 300), []),
    "logo_symbol": ((424, 44, 684, 262), []),
    "logo_wordmark": ((688, 84, 1012, 226), []),
    "sticker_neutral": ((14, 296, 164, 420), []),
    "sticker_happy": ((164, 286, 298, 420), []),
    "sticker_angry": ((298, 296, 428, 420), []),
    "sticker_cool": ((428, 296, 566, 420), []),
    "sticker_love": ((680, 296, 806, 420), []),
    "sticker_crying": ((806, 296, 925, 420), []),
    "sticker_surprised": ((925, 290, 1043, 420), []),
    "sticker_thinking": ((1043, 290, 1168, 420), []),
    "sticker_dizzy": ((1168, 296, 1282, 420), []),
    "sticker_excited": ((1282, 284, 1402, 420), []),
    "sticker_sad": ((1402, 290, 1524, 420), []),
    "mascot_laptop": ((10, 806, 208, 990), []),
    "mascot_chat": ((208, 806, 360, 990), []),
    "mascot_sleeping": ((352, 806, 516, 990), []),
    "mascot_box": ((514, 806, 642, 990), []),
    "mascot_search": ((640, 820, 782, 990), []),
}


def load_board():
    """The board flattened on black, as float RGB."""
    rgba = np.asarray(Image.open(BOARD).convert("RGBA")).astype(np.float64)
    return rgba[..., :3] * rgba[..., 3:] / 255.0


def flood_from_border(passable):
    """Pixels of `passable` that are 4-connected to the border of the array."""
    h, w = passable.shape
    canvas = Image.new("L", (w + 2, h + 2), 0)
    canvas.paste(Image.fromarray(np.where(passable, 0, 255).astype(np.uint8)), (1, 1))
    ImageDraw.floodfill(canvas, (0, 0), 128)
    return np.asarray(canvas)[1:-1, 1:-1] == 128


def components(mask):
    """8-connected components of `mask`: a label array and a list of pixel lists."""
    h, w = mask.shape
    todo = mask.tolist()
    labels = np.zeros((h, w), np.int32)
    found = []
    for y in range(h):
        for x in range(w):
            if not todo[y][x]:
                continue
            todo[y][x] = False
            stack = [(y, x)]
            pixels = []
            while stack:
                cy, cx = stack.pop()
                pixels.append((cy, cx))
                for ny in range(max(cy - 1, 0), min(cy + 2, h)):
                    for nx in range(max(cx - 1, 0), min(cx + 2, w)):
                        if todo[ny][nx]:
                            todo[ny][nx] = False
                            stack.append((ny, nx))
            found.append(pixels)
            ys, xs = zip(*pixels)
            labels[list(ys), list(xs)] = len(found)
    return labels, found


def grow(mask, radius=1):
    """`mask` dilated by a (2 radius + 1) square."""
    h, w = mask.shape
    padded = np.pad(mask, radius)
    out = np.zeros_like(mask)
    for dy in range(2 * radius + 1):
        for dx in range(2 * radius + 1):
            out |= padded[dy : dy + h, dx : dx + w]
    return out


def local_max(values, radius):
    h, w = values.shape
    padded = np.pad(values, radius)
    out = np.zeros_like(values)
    for dy in range(2 * radius + 1):
        for dx in range(2 * radius + 1):
            out = np.maximum(out, padded[dy : dy + h, dx : dx + w])
    return out


def blur3(values):
    h, w = values.shape
    padded = np.pad(values, 1)
    return sum(padded[dy : dy + h, dx : dx + w] for dy in range(3) for dx in range(3)) / 9.0


def cut(board, box, drops, plated=False):
    left, top, right, bottom = box
    rgb = board[top:bottom, left:right]
    h, w = rgb.shape[:2]
    lum = rgb.max(axis=2)

    # Flood only through background at least 2 * GAP + 1 pixels wide, so that a
    # hairline break in a white sticker outline does not let the flood into the
    # black contour behind it; then take back the rim that the narrowing cost.
    dark = lum < DARK
    outside = flood_from_border(~grow(~dark, GAP))
    for _ in range(GAP + 1):
        outside = grow(outside, 1) & dark
    art = ~outside
    labels, found = components(art)
    for index, pixels in enumerate(found, start=1):
        ys, xs = zip(*pixels)
        on_border = min(ys) == 0 or min(xs) == 0 or max(ys) == h - 1 or max(xs) == w - 1
        dropped = any(
            l <= left + min(xs) and left + max(xs) < r and t <= top + min(ys) and top + max(ys) < b
            for l, t, r, b in drops
        )
        faint = lum[list(ys), list(xs)].max() < FAINT
        if on_border or dropped or faint or len(pixels) < MIN_AREA:
            art[labels == index] = False

    # Un-mix a band two pixels wide on either side of the outer edge.
    band = (grow(~art, BAND) & art) | (grow(art, 2) & ~art)
    reference = local_max(np.where(art, lum, 0.0), BAND)
    alpha = np.where(art, 1.0, 0.0)
    mixed = np.clip((lum - FLOOR) / np.maximum(reference - FLOOR, 1.0), 0.0, 1.0)
    alpha = np.where(band, mixed, alpha)
    # Only pixels that touch the art may be partly transparent; no stray haze.
    alpha[~grow(art, 1)] = 0.0
    alpha[alpha < 0.1] = 0.0
    alpha[alpha > 0.94] = 1.0
    colour = np.where(
        (alpha[..., None] > 0) & (alpha[..., None] < 1),
        (rgb - FLOOR * (1 - alpha[..., None])) / np.maximum(alpha[..., None], 1e-6),
        rgb,
    )
    colour = np.clip(colour, 0, 255)

    if plated:
        # Letters are the white parts; coloured streaks get no contour.
        letters = art & (rgb.min(axis=2) > 150)
        plate = letters
        for step in range(PLATE):
            # Alternate 8- and 4-neighbour growth: an octagon, not a square.
            if step % 2:
                plate = grow(plate, 1)
            else:
                padded = np.pad(plate, 1)
                plate = padded[1:-1, 1:-1] | padded[:-2, 1:-1] | padded[2:, 1:-1] | padded[1:-1, :-2] | padded[1:-1, 2:]
        under = blur3(plate.astype(np.float64))
        under[plate & ~grow(~plate, 1)] = 1.0
        total = alpha + under * (1 - alpha)
        colour = (colour * alpha[..., None] + np.minimum(rgb, DARK) * (under * (1 - alpha))[..., None]) / np.maximum(
            total[..., None], 1e-6
        )
        alpha = total
    colour[alpha == 0] = 0

    ys, xs = np.nonzero(alpha)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    if y0 == 0 or x0 == 0 or y1 == h or x1 == w:
        raise SystemExit(f"art touches the border of its box {box}")
    out = np.zeros((y1 - y0 + 2 * PAD, x1 - x0 + 2 * PAD, 4), np.uint8)
    out[PAD:-PAD, PAD:-PAD, :3] = np.rint(colour[y0:y1, x0:x1])
    out[PAD:-PAD, PAD:-PAD, 3] = np.rint(alpha[y0:y1, x0:x1] * 255)
    return Image.fromarray(out, "RGBA")


def encode(image):
    data = io.BytesIO()
    image.save(data, "WEBP", lossless=True, quality=100, method=6, exact=False)
    return data.getvalue()


def main(argv):
    check = "--check" in argv
    paths = [a for a in argv if not a.startswith("--")]
    out_dir = pathlib.Path(paths[0]) if paths else DEFAULT_OUT
    board = load_board()
    total = 0
    stale = []
    for name, (box, drops) in ASSETS.items():
        image = cut(board, box, drops, name in PLATED)
        data = encode(image)
        total += len(data)
        target = out_dir / f"{name}.webp"
        if check:
            if not target.exists() or target.read_bytes() != data:
                stale.append(name)
        else:
            out_dir.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
        print(f"{name}.webp {image.width}x{image.height} {len(data)} bytes")
    print(f"{len(ASSETS)} files, {total} bytes")
    if stale:
        raise SystemExit("differs from the generated art: " + ", ".join(stale))


if __name__ == "__main__":
    main(sys.argv[1:])
