#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Toxi contributors
#
# SPDX-License-Identifier: GPL-3.0-only

"""Build the app's bundled fonts from the upstream variable fonts.

The fonts are shipped with the app instead of being downloaded (no network
request, no Google service). To keep the APK small they are:

- instanced to the static weights the design system uses (variable font
  axes only work from API 26, the app supports API 24), and
- subset to Latin, Greek and Cyrillic. Other scripts fall back to the
  system font per glyph.

The copyright and license fields of the name table are kept (SIL OFL 1.1).
Neither font declares a Reserved Font Name, so the modified versions keep
their names.

Sources (google/fonts, ofl/inter and ofl/spacegrotesk), checked by SHA-256:
  Inter[opsz,wght].ttf            Inter 4.001
  SpaceGrotesk[wght].ttf          Space Grotesk 2.000

Usage: make_fonts.py <directory with the two source files>
Needs fontTools (tested with 4.69.1). The output is deterministic.
"""

import hashlib
import pathlib
import sys

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

SOURCES = {
    "Inter[opsz,wght].ttf": "29160a80ff49ddcab2c97711247e08b1fab27a484a329ce8b813d820dc559031",
    "SpaceGrotesk[wght].ttf": "acad6de1fc93436f5c0f1f4137751ef04f1aea3063e7036535970ffcfbd79f72",
}

# (source, output name, axis locations)
INSTANCES = [
    ("Inter[opsz,wght].ttf", "inter_regular", {"opsz": 14, "wght": 400}),
    ("Inter[opsz,wght].ttf", "inter_medium", {"opsz": 14, "wght": 500}),
    ("Inter[opsz,wght].ttf", "inter_semibold", {"opsz": 14, "wght": 600}),
    ("Inter[opsz,wght].ttf", "inter_bold", {"opsz": 14, "wght": 700}),
    ("SpaceGrotesk[wght].ttf", "space_grotesk_medium", {"wght": 500}),
    ("SpaceGrotesk[wght].ttf", "space_grotesk_bold", {"wght": 700}),
]

# Covers the languages the app is translated into that use these scripts.
UNICODES = [
    (0x0020, 0x007E),  # Basic Latin
    (0x00A0, 0x017F),  # Latin-1 Supplement, Latin Extended-A
    (0x0218, 0x021B),  # Romanian comma-below letters
    (0x02C6, 0x02DD),  # Spacing modifier accents
    (0x0300, 0x0308),  # Common combining marks
    (0x0384, 0x03CE),  # Greek
    (0x0400, 0x045F),  # Cyrillic (Russian, Ukrainian, Bulgarian, Serbian, ...)
    (0x0490, 0x0491),  # Ukrainian Ghe with upturn
    (0x1E9E, 0x1E9E),  # Capital sharp s
    (0x2010, 0x2027),  # Dashes, quotes, bullets, ellipsis
    (0x2030, 0x203A),  # Per mille, primes, angle quotes
    (0x2044, 0x2044),  # Fraction slash
    (0x20AC, 0x20AC),  # Euro
    (0x20BD, 0x20BD),  # Rouble
    (0x2116, 0x2116),  # Numero
    (0x2122, 0x2122),  # Trade mark
    (0x2190, 0x2193),  # Arrows
    (0x2212, 0x2212),  # Minus
    (0xFEFF, 0xFEFF),
    (0xFFFD, 0xFFFD),
]

FEATURES = ["kern", "liga", "ccmp", "locl", "mark", "mkmk", "tnum"]

OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/font"


def main(src_dir: pathlib.Path) -> None:
    for name, digest in SOURCES.items():
        actual = hashlib.sha256((src_dir / name).read_bytes()).hexdigest()
        if actual != digest:
            sys.exit(f"{name}: SHA-256 {actual}, expected {digest}")

    OUT.mkdir(parents=True, exist_ok=True)
    options = subset.Options()
    options.layout_features = FEATURES
    options.name_IDs = ["*"]
    options.name_languages = ["*"]
    options.notdef_outline = True
    options.recalc_timestamp = False

    for source, name, location in INSTANCES:
        font = instancer.instantiateVariableFont(TTFont(src_dir / source), location, updateFontNames=True)
        subsetter = subset.Subsetter(options)
        subsetter.populate(unicodes=[c for lo, hi in UNICODES for c in range(lo, hi + 1)])
        subsetter.subset(font)
        path = OUT / f"{name}.ttf"
        font.recalcTimestamp = False  # keep the source's date: deterministic output
        font.save(path, reorderTables=True)
        print(f"{path.relative_to(OUT.parent.parent.parent.parent.parent)}: {path.stat().st_size} bytes")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(pathlib.Path(sys.argv[1]))
