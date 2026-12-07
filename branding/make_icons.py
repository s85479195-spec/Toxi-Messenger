#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Toxi contributors
# SPDX-License-Identifier: GPL-3.0-only
"""Cuts Toxi's brand mark out of branding/toxi-icon-variants.png and builds the icons.

The source is a 3x3 sheet of the same artwork (a paper-bag mask with glitch
streaks and the TOXI wordmark) in nine accent colours, each painted on a
near-black rounded tile. Nothing the app shows may carry that tile, so every
variant is first cut out to a real alpha matte:

1. Outside. Everything darker than T_OUT that is connected to the border of
   the tile is background. Dark areas enclosed by the artwork stay opaque (the
   eyes, creases and glitch cuts of the bag); only large enclosed areas that
   are not surrounded by the bag (the counter of the "O") are background too.
2. Un-mixing. The artwork was painted on black, so along its edge
   observed = alpha * colour + (1 - alpha) * tile black. Alpha is the pixel's
   brightness relative to the brightest artwork next to it, the colour is the
   observed one divided by alpha. That leaves no dark fringe on a light
   background. The faint, blotchy glow of the source is cut off: the UI draws
   glow itself.
3. Contour. The wordmark and many streaks are white, the cuts through the bag
   are black: neither survives on both a white and a dark background as a bare
   cutout. The artwork therefore gets a CONTOUR px wide outline in the night
   colour, as on the logos of the second concept board. On the night
   background it is invisible, on a light one it carries the shape. Set
   CONTOUR to 0 to get the bare cutout.
4. Registration. The nine tiles are separate renderings whose layout differs
   by a few pixels. Each cutout is placed with the midpoint of the bag's eyes
   on the same spot of one shared square canvas (the union of all nine plus
   PADDING), without resampling.

From the cutouts it writes, into RES_DIR (default app/src/main/res):

- drawable-nodpi/brand_<variant>.webp: the brand mark for use inside the app,
  at the source's resolution;
- mipmap-anydpi-v26/ic_launcher_<variant>[_round].xml: adaptive icons whose
  foreground (mipmap-<density>/ic_launcher_<variant>_foreground.webp) is the
  cutout inside the 66 dp safe zone, whose background
  (drawable/ic_launcher_background_<variant>.xml) is the night colour with a
  soft glow in the variant's colours, and whose monochrome layer
  (mipmap-<density>/ic_launcher_monochrome.webp) is the silhouette for themed
  icons;
- mipmap-<density>/ic_launcher_<variant>.webp: the legacy square icon (API 24
  and 25), the cutout without any tile;
- mipmap-<density>/ic_launcher_<variant>_round.webp: the legacy round icon,
  what the adaptive icon looks like behind a circular mask;

and the 512 px store icon STORE_ICON (default
fastlane/metadata/android/en-US/images/icon.png): the default variant's
adaptive icon as a full-bleed square.

Usage: branding/make_icons.py [RES_DIR [STORE_ICON]]
       branding/make_icons.py --check    (regenerate into a temporary directory
                                          and compare with the committed files)
Needs Pillow and numpy (written with Pillow 13.0.0, libwebp 1.6.0, numpy 2.5.3).
The output only depends on the source image, this script and those versions:
running it twice gives the same bytes.
"""

import collections
import filecmp
import pathlib
import sys
import tempfile

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = ROOT / "branding" / "toxi-icon-variants.png"
DEFAULT_RES = ROOT / "app" / "src" / "main" / "res"
DEFAULT_STORE_ICON = ROOT / "fastlane" / "metadata" / "android" / "en-US" / "images" / "icon.png"

# Tile borders on the sheet (left, top, right, bottom), measured on the source.
TILES = {
    "cyan": (48, 48, 422, 427),
    "violet": (439, 48, 812, 427),
    "green": (832, 49, 1206, 427),
    "blue": (48, 446, 422, 809),
    "magenta": (440, 445, 812, 808),
    "red": (832, 446, 1206, 808),
    "yellow": (48, 828, 422, 1201),
    "cyanmagenta": (440, 826, 812, 1201),
    "white": (832, 828, 1206, 1201),
}
DEFAULT = "cyanmagenta"
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

# Corner radius of the tiles relative to their width, and how far inside the
# tile's border line the cutting starts. The artwork keeps at least 20 px distance.
TILE_CORNER = 0.25
TILE_INSET = 12
# Brightness (largest channel, 0..255) of the tile's black, which is noisy, and
# the level below which a pixel counts as that black.
TILE_BLACK = 6.0
T_OUT = 28
# Enclosed dark areas of at least this many pixels that the bag does not
# surround are holes in the wordmark.
COUNTER_MIN = 200
# Pieces of the bag lying up to this many pixels above each other are joined (a
# glitch cut and the streak along it are 22 px high), smaller scraps in its tan
# do not count.
BAG_GAP = 24
BAG_PIECE_MIN = 150
# Detached specks smaller than this are noise, not glitch streaks.
SPECK_MAX = 12
# The night background of the app, used for the contour and the icon backgrounds.
NIGHT = (0x08, 0x09, 0x0D)
CONTOUR = 3.0
PADDING = 8

# Adaptive icon geometry in dp: the layers, what a launcher shows at least, and
# the circle that no mask may cut.
LAYER = 108
VIEWPORT = 72
SAFE = 66
LEGACY = 48

# The glow of the icon background: (colour at the top start, colour at the
# bottom end, strongest opacity). The default variant uses the brand's purple
# and cyan, the others the accent colour the app uses for them at night.
GLOW = {
    "cyanmagenta": ("#A020F0", "#20DDF5", 0.80),
    "cyan": ("#05EFF5", "#05EFF5", 0.60),
    "violet": ("#AC55F8", "#AC55F8", 0.75),
    "green": ("#A0F705", "#A0F705", 0.55),
    "blue": ("#0EB2F8", "#0EB2F8", 0.70),
    "magenta": ("#FA28DD", "#FA28DD", 0.70),
    "red": ("#F92A35", "#F92A35", 0.70),
    "yellow": ("#FADD07", "#FADD07", 0.50),
    "white": ("#FFFFFF", "#FFFFFF", 0.35),
}
# Centres (fraction of the layer) and radius (fraction of its size) of the two glows.
GLOW_CENTRES = ((0.24, 0.22), (0.76, 0.78))
GLOW_RADIUS = 0.46


# --- small image helpers -------------------------------------------------------------


def components(mask, diagonal=False):
    """Labels the connected areas of a boolean array; returns (labels, count), 0 = unset."""
    height, width = mask.shape
    todo = mask.tolist()
    labels = [[0] * width for _ in range(height)]
    steps = [(1, 0), (-1, 0), (0, 1), (0, -1)]
    if diagonal:
        steps += [(1, 1), (1, -1), (-1, 1), (-1, -1)]
    count = 0
    for y in range(height):
        for x in range(width):
            if not todo[y][x] or labels[y][x]:
                continue
            count += 1
            labels[y][x] = count
            queue = collections.deque([(y, x)])
            while queue:
                cy, cx = queue.popleft()
                for dy, dx in steps:
                    ny, nx = cy + dy, cx + dx
                    if 0 <= ny < height and 0 <= nx < width and todo[ny][nx] and not labels[ny][nx]:
                        labels[ny][nx] = count
                        queue.append((ny, nx))
    return np.array(labels, np.int32), count


def grow(mask, size):
    """Boolean dilation by a size x size square."""
    return np.asarray(Image.fromarray(mask.astype(np.uint8) * 255).filter(ImageFilter.MaxFilter(size))) > 0


def local_max(values, size):
    return np.asarray(Image.fromarray(values.astype(np.uint8)).filter(ImageFilter.MaxFilter(size))).astype(float)


def dilate(alpha, radius):
    """Anti-aliased dilation of a 0..1 array by a disc."""
    height, width = alpha.shape
    reach = int(np.ceil(radius + 0.5))
    padded = np.pad(alpha, reach)
    out = alpha.copy()
    for dy in range(-reach, reach + 1):
        for dx in range(-reach, reach + 1):
            weight = min(1.0, radius + 0.5 - (dx * dx + dy * dy) ** 0.5)
            if weight > 0:
                shifted = padded[reach + dy : reach + dy + height, reach + dx : reach + dx + width]
                out = np.maximum(out, weight * shifted)
    return out


def is_bag(rgb):
    """Pixels in the tan of the paper bag: a muted orange, unlike the saturated streaks."""
    r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    top = rgb.max(axis=2)
    saturation = (top - rgb.min(axis=2)) / np.maximum(top, 1)
    hue = 60.0 * (g - b) / np.maximum(r - b, 1)
    return (r >= g) & (g >= b) & (saturation > 0.2) & (saturation < 0.8) & (hue > 8) & (hue < 45) & (top > 60)


def bag_hull(bag):
    """The body of the bag including the black cuts through it.

    The glitch cuts and the shadow between the bag's front and side are painted
    in the tile's black and run out into it, but they belong to the bag: on a
    light background the bag would otherwise fall apart. The body is every pixel
    that has bag on both sides in its row and in its column, after joining
    pieces of the bag that lie up to BAG_GAP px above each other.
    """
    labels, count = components(bag, diagonal=True)
    sizes = np.bincount(labels.ravel(), minlength=count + 1)
    bag = bag & (sizes[labels] >= BAG_PIECE_MIN)
    rows = np.arange(bag.shape[0])[:, None]
    above = np.maximum.accumulate(np.where(bag, rows, -10**6), axis=0)
    below = np.minimum.accumulate(np.where(bag, rows, 10**6)[::-1], axis=0)[::-1]
    joined = bag | (below - above - 1 <= BAG_GAP)
    in_row = np.logical_or.accumulate(joined, axis=1) & np.logical_or.accumulate(joined[:, ::-1], axis=1)[:, ::-1]
    in_column = np.logical_or.accumulate(joined, axis=0) & np.logical_or.accumulate(joined[::-1], axis=0)[::-1]
    return in_row & in_column


def eye_midpoint(dark):
    """The point between the bag's eyes: the two largest round dark areas of its body."""
    labels, count = components(dark)
    eyes = []
    for index in range(1, count + 1):
        ys, xs = np.nonzero(labels == index)
        width, height = xs.max() - xs.min() + 1, ys.max() - ys.min() + 1
        if len(xs) >= 500 and 0.8 < width / height < 1.25 and len(xs) > 0.7 * width * height:
            eyes.append((len(xs), xs.mean(), ys.mean()))
    if len(eyes) != 2:
        sys.exit(f"expected the bag's two eyes, found {len(eyes)} candidates")
    return (eyes[0][1] + eyes[1][1]) / 2, (eyes[0][2] + eyes[1][2]) / 2


def to_image(rgb, alpha):
    """Float RGB (0..255) and alpha (0..1) to an RGBA image; transparent pixels get no colour."""
    rgba = np.dstack([rgb, alpha * 255.0]).round().clip(0, 255).astype(np.uint8)
    rgba[rgba[..., 3] == 0] = 0
    return Image.fromarray(rgba, "RGBA")


# --- cutting out ---------------------------------------------------------------------


def cut_out(tile):
    """Returns (RGBA cutout, monochrome alpha, eye midpoint) of one tile, at the tile's size."""
    observed = np.asarray(tile).astype(float)
    height, width = observed.shape[:2]
    inside = Image.new("L", (width, height), 0)
    ImageDraw.Draw(inside).rounded_rectangle(
        (TILE_INSET, TILE_INSET, width - 1 - TILE_INSET, height - 1 - TILE_INSET),
        radius=TILE_CORNER * width - TILE_INSET,
        fill=255,
    )
    observed = observed * (np.asarray(inside)[..., None] > 0)
    level = observed.max(axis=2)

    # 1. Outside: dark and connected to the border, plus the counters of the wordmark.
    bag = is_bag(observed)
    body = bag_hull(bag)
    dark = (level < T_OUT) & ~body
    labels, count = components(dark)
    border = set(labels[0]) | set(labels[-1]) | set(labels[:, 0]) | set(labels[:, -1])
    transparent = np.isin(labels, list(border - {0}))
    for index in range(1, count + 1):
        area = labels == index
        if index in border or area.sum() < COUNTER_MIN:
            continue
        around = grow(area, 5) & ~dark
        if bag[around].mean() < 0.5:
            transparent |= area
    art = ~transparent
    anchor = eye_midpoint((level < T_OUT) & body)

    # 2. Un-mix the two pixels along the edge from the tile's black.
    edge = art & grow(transparent, 5)
    brightest = local_max(np.where(art, level, 0), 7)
    mixed = np.clip((level - TILE_BLACK) / np.maximum(brightest - TILE_BLACK, 1), 0, 1)
    alpha = np.where(edge, mixed, art.astype(float))
    colour = np.clip((observed - (1 - alpha[..., None]) * TILE_BLACK) / np.maximum(alpha[..., None], 1e-3), 0, 255)

    # The silhouette: what is at least half there, without specks.
    solid = art & (alpha >= 0.5)
    labels, count = components(solid, diagonal=True)
    sizes = np.bincount(labels.ravel(), minlength=count + 1)
    solid &= sizes[labels] >= SPECK_MAX
    near = grow(solid, 3)
    silhouette = np.where(near, np.clip((alpha - 0.4) / 0.2, 0, 1), 0.0)

    # 3. The contour.
    if CONTOUR > 0:
        shape = dilate(silhouette, CONTOUR)
        colour = alpha[..., None] * colour + (1 - alpha[..., None]) * np.array(NIGHT, float)
    else:
        shape = np.where(near, alpha, 0.0)
    cutout = to_image(colour, shape)

    # The silhouette for themed icons: one flat colour, the dark details left out.
    flat = silhouette * np.clip((level - 40.0) / 50.0, 0, 1)
    return cutout, flat, anchor


def register(cutouts):
    """Puts the cutouts on one square canvas each, the anchors on the same spot."""
    reach = max(max(image.size) for image, _, _ in cutouts.values())
    boxes = {}
    for name, (image, _, anchor) in cutouts.items():
        left, top, right, bottom = image.getbbox()
        ax, ay = round(anchor[0]), round(anchor[1])
        boxes[name] = (left - ax, top - ay, right - ax, bottom - ay)
    left = min(box[0] for box in boxes.values())
    top = min(box[1] for box in boxes.values())
    right = max(box[2] for box in boxes.values())
    bottom = max(box[3] for box in boxes.values())
    side = max(right - left, bottom - top) + 2 * PADDING
    assert side < 2 * reach
    origin_x = left - (side - (right - left)) // 2
    origin_y = top - (side - (bottom - top)) // 2
    marks, flats = {}, {}
    for name, (image, flat, anchor) in cutouts.items():
        offset = (-round(anchor[0]) - origin_x, -round(anchor[1]) - origin_y)
        canvas = Image.new("RGBA", (side, side), (0, 0, 0, 0))
        canvas.paste(image, offset)
        marks[name] = canvas
        mono = Image.new("L", (side, side), 0)
        mono.paste(Image.fromarray((flat * 255).round().astype(np.uint8), "L"), offset)
        flats[name] = mono
    return marks, flats


def enclosing_circle(marks):
    """Centre and radius of a (near) smallest circle around all the marks' pixels."""
    covered = np.zeros(next(iter(marks.values())).size[::-1], bool)
    for mark in marks.values():
        covered |= np.asarray(mark)[..., 3] > 0
    ys, xs = np.nonzero(covered & ~np.asarray(Image.fromarray(covered).filter(ImageFilter.MinFilter(3))))
    points = np.stack([xs + 0.5, ys + 0.5], axis=1)
    centre = points.mean(axis=0)
    for step in range(1, 2001):
        distance = np.hypot(*(points - centre).T)
        centre += (points[distance.argmax()] - centre) / (step + 1)
    radius = np.hypot(*(points - centre).T).max() + 0.75
    return (round(float(centre[0]), 1), round(float(centre[1]), 1)), round(float(radius), 1)


# --- drawing the icons ---------------------------------------------------------------


def hex_rgb(colour):
    return tuple(int(colour[i : i + 2], 16) for i in (1, 3, 5))


def background(name, size, span=LAYER):
    """The icon background of a variant: the centre `span` dp of the layer, `size` px wide."""
    start, end, strength = GLOW[name]
    scale = size / span
    offset = (LAYER - span) / 2
    ys, xs = np.mgrid[0:size, 0:size]
    # Pixel centres in layer coordinates (dp).
    x = (xs + 0.5) / scale + offset
    y = (ys + 0.5) / scale + offset
    out = np.empty((size, size, 3))
    out[:] = NIGHT
    for colour, (cx, cy) in zip((start, end), GLOW_CENTRES):
        distance = np.hypot(x - cx * LAYER, y - cy * LAYER)
        opacity = strength * np.clip(1 - distance / (GLOW_RADIUS * LAYER), 0, 1)
        out = out + (np.array(hex_rgb(colour), float) - out) * opacity[..., None]
    return Image.fromarray(out.round().astype(np.uint8), "RGB")


BACKGROUND_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by branding/make_icons.py, do not edit. -->
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:drawable="@color/ic_launcher_background" />
{glows}</layer-list>
"""

GLOW_XML = """    <item>
        <shape android:shape="rectangle">
            <gradient
                    android:type="radial"
                    android:centerX="{x}"
                    android:centerY="{y}"
                    android:gradientRadius="{radius}%"
                    android:startColor="#{opacity:02X}{colour}"
                    android:endColor="#00{colour}" />
        </shape>
    </item>
"""

COLOUR_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by branding/make_icons.py, do not edit. -->
<resources>
    <!-- The night background; the launcher icons add a glow in the variant's colours on top. -->
    <color name="ic_launcher_background">#{:02X}{:02X}{:02X}</color>
</resources>
"""

ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by branding/make_icons.py, do not edit. -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background_{name}" />
    <foreground android:drawable="@mipmap/ic_launcher_{name}_foreground" />
    <monochrome android:drawable="@mipmap/ic_launcher_monochrome" />
</adaptive-icon>
"""


def background_xml(name):
    start, end, strength = GLOW[name]
    glows = "".join(
        GLOW_XML.format(
            x=cx, y=cy, radius=round(GLOW_RADIUS * 100), opacity=round(strength * 255), colour=colour[1:].upper()
        )
        for colour, (cx, cy) in zip((start, end), GLOW_CENTRES)
    )
    return BACKGROUND_XML.format(glows=glows)


def layer(image, circle, size, span=LAYER):
    """Scales a mark so that `circle` becomes the safe zone of a layer; returns the centre `span` dp."""
    (cx, cy), radius = circle
    half = radius * span / SAFE
    margin = int(np.ceil(half)) + 2
    padded = Image.new(image.mode, (image.width + 2 * margin, image.height + 2 * margin), 0)
    padded.paste(image, (margin, margin))
    box = (cx + margin - half, cy + margin - half, cx + margin + half, cy + margin + half)
    out = padded.resize((size, size), Image.LANCZOS, box=box)
    return clean(out)


def clean(image):
    """Removes the faint ripples that resampling leaves around hard edges."""
    if image.mode == "L":
        return image.point(lambda v: 0 if v < 4 else v)
    data = np.asarray(image).copy()
    data[data[..., 3] < 4] = 0
    return Image.fromarray(data, "RGBA")


def circle_mask(size):
    """An anti-aliased disc that fills the square."""
    big = Image.new("L", (size * 4, size * 4), 0)
    ImageDraw.Draw(big).ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
    return big.resize((size, size), Image.LANCZOS)


def save_lossless(image, path, even=False):
    """Lossless WebP. With `even`, colours are first rounded to even values: off by at
    most 1 of 255, which nobody can see, and the noise in the lowest bit of the paper
    texture is a seventh of the file."""
    path.parent.mkdir(parents=True, exist_ok=True)
    if even:
        data = np.asarray(image).astype(np.int32)
        data[..., :3] = np.minimum((data[..., :3] + 1) // 2 * 2, 254)
        image = Image.fromarray(data.astype(np.uint8), image.mode)
    image.save(path, "WEBP", lossless=True, quality=90, method=6)


def save_lossy(image, path):
    """Lossy WebP with a lossless alpha channel, for the small launcher icons: less
    than half the lossless size and no visible difference at twice their size."""
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, "WEBP", quality=90, alpha_quality=100, method=4)


# --- checks --------------------------------------------------------------------------


def check_cutout(path):
    """A shipped cutout has transparent corners, no opaque border and enough transparency."""
    alpha = np.asarray(Image.open(path).convert("RGBA"))[..., 3]
    frame = np.concatenate([alpha[0], alpha[-1], alpha[:, 0], alpha[:, -1]])
    if frame.max() != 0:
        sys.exit(f"{path}: the border is not transparent")
    if (alpha == 0).mean() < 0.25:
        sys.exit(f"{path}: less than a quarter of it is transparent")
    if (alpha == 255).mean() < 0.05:
        sys.exit(f"{path}: the artwork is missing")


def generate(res, store_icon):
    sheet = Image.open(SOURCE).convert("RGB")
    marks, flats = register({name: cut_out(sheet.crop(box)) for name, box in TILES.items()})
    circle = enclosing_circle(marks)

    (res / "values").mkdir(parents=True, exist_ok=True)
    (res / "values" / "ic_launcher_background.xml").write_text(COLOUR_XML.format(*NIGHT))
    for name, mark in marks.items():
        save_lossless(mark, res / "drawable-nodpi" / f"brand_{name}.webp", even=True)
        check_cutout(res / "drawable-nodpi" / f"brand_{name}.webp")
        (res / "drawable").mkdir(parents=True, exist_ok=True)
        (res / "drawable" / f"ic_launcher_background_{name}.xml").write_text(background_xml(name))
        anydpi = res / "mipmap-anydpi-v26"
        anydpi.mkdir(parents=True, exist_ok=True)
        # The round variant is the same adaptive icon: the launcher applies its mask.
        for suffix in ("", "_round"):
            (anydpi / f"ic_launcher_{name}{suffix}.xml").write_text(ADAPTIVE_XML.format(name=name))
        for density, scale in DENSITIES.items():
            folder = res / f"mipmap-{density}"
            size = round(LAYER * scale)
            save_lossy(layer(mark, circle, size), folder / f"ic_launcher_{name}_foreground.webp")
            check_cutout(folder / f"ic_launcher_{name}_foreground.webp")
            if name == DEFAULT:
                mono = Image.new("RGBA", (size, size), (255, 255, 255, 0))
                mono.putalpha(layer(flats[name], circle, size))
                save_lossless(mono, folder / "ic_launcher_monochrome.webp")
                check_cutout(folder / "ic_launcher_monochrome.webp")
            size = round(LEGACY * scale)
            save_lossy(clean(mark.resize((size, size), Image.LANCZOS)), folder / f"ic_launcher_{name}.webp")
            round_icon = background(name, size, VIEWPORT).convert("RGBA")
            round_icon.alpha_composite(layer(mark, circle, size, VIEWPORT))
            round_icon.putalpha(circle_mask(size))
            save_lossy(round_icon, folder / f"ic_launcher_{name}_round.webp")
        if name == DEFAULT:
            store = background(name, 512, VIEWPORT).convert("RGBA")
            store.alpha_composite(layer(mark, circle, 512, VIEWPORT))
            store_icon.parent.mkdir(parents=True, exist_ok=True)
            store.convert("RGB").save(store_icon, "PNG", optimize=True)
    return marks, circle


def main():
    if sys.argv[1:] == ["--check"]:
        with tempfile.TemporaryDirectory() as directory:
            res = pathlib.Path(directory) / "res"
            store_icon = pathlib.Path(directory) / "icon.png"
            generate(res, store_icon)
            stale = [
                str(path.relative_to(res))
                for path in sorted(res.rglob("*"))
                if path.is_file()
                and not (
                    (DEFAULT_RES / path.relative_to(res)).is_file()
                    and filecmp.cmp(path, DEFAULT_RES / path.relative_to(res), shallow=False)
                )
            ]
            if not filecmp.cmp(store_icon, DEFAULT_STORE_ICON, shallow=False):
                stale.append(str(DEFAULT_STORE_ICON.relative_to(ROOT)))
        if stale:
            sys.exit("not what this script generates:\n  " + "\n  ".join(stale))
        print("the committed icons are what this script generates")
        return
    res = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_RES
    store_icon = pathlib.Path(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT_STORE_ICON
    marks, circle = generate(res, store_icon)
    side = next(iter(marks.values())).width
    print(f"brand marks: {side} x {side} px, artwork inside a circle of radius {circle[1]} px around {circle[0]}")


if __name__ == "__main__":
    main()
