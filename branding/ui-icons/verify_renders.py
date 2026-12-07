#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Toxi contributors
# SPDX-License-Identifier: GPL-3.0-only
"""Checks the icon drawables against their source SVGs with a browser as the reference.

branding/make_ui_icons.py turns every source SVG into an Android vector drawable.
This script verifies the result instead of trusting the conversion: it compares
each drawable as Android draws it with its source SVG as headless Chrome draws
it, pixel by pixel.

Usage:
    ./gradlew :app:testDebugUnitTest --tests 'im.toxi.app.ui.design.IconsTest'
    python3 -I branding/ui-icons/verify_renders.py [--chrome BINARY] [--sheet FILE]

The test writes every drawable at 192 px (8 px per unit of the 24-unit grid),
white on transparency, to app/build/outputs/screenshots/icons/. Chrome draws
the sources at the same size, white on black. The only changes made to a
source for that are the ones the converter makes too: the family's stroke
width instead of the source's, and white instead of currentColor.

An icon passes if no pixel differs by more than half its coverage and the mean
difference is below 1 % (anti-aliasing differs a little between renderers).
Prints one line per icon, writes a sheet (Android, Chrome, difference) for the
eye, and exits with 1 if an icon fails.

Needs Pillow and Chrome or Chromium; nothing is fetched from the network.
"""

import base64
import importlib.util
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

from PIL import Image, ImageChops, ImageDraw

sys.dont_write_bytecode = True
ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
RENDERS = ROOT / "app" / "build" / "outputs" / "screenshots" / "icons"
SHEET = ROOT / "app" / "build" / "outputs" / "screenshots" / "icons-compare.png"
PX = 192
COLUMNS = 10
MAX_PIXEL_DIFFERENCE = 127
MAX_MEAN_DIFFERENCE = 0.01


def load_converter():
    spec = importlib.util.spec_from_file_location("make_ui_icons", ROOT / "branding" / "make_ui_icons.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def reference_svg(text, stroke_width):
    """The source with the family's stroke width, drawn in white."""
    text, count = re.subn(r'stroke-width="[^"]*"', f'stroke-width="{stroke_width}"', text, count=1)
    if count != 1:
        raise SystemExit("source without a stroke-width")
    return text.replace('"currentColor"', '"#fff"')


def chrome_binary(arguments):
    if "--chrome" in arguments:
        return arguments[arguments.index("--chrome") + 1]
    for name in ("google-chrome", "chromium", "chromium-browser", "chrome"):
        if shutil.which(name):
            return name
    raise SystemExit("verify_renders.py: no Chrome or Chromium found; pass --chrome BINARY")


def render_references(chrome, svgs):
    """Lets Chrome draw all SVGs on one black page and returns one greyscale image per SVG."""
    cells = []
    for index, svg in enumerate(svgs):
        left, top = (index % COLUMNS) * PX, (index // COLUMNS) * PX
        uri = "data:image/svg+xml;base64," + base64.b64encode(svg.encode("utf-8")).decode("ascii")
        cells.append(f'<img src="{uri}" width="{PX}" height="{PX}" style="position:absolute;left:{left}px;top:{top}px">')
    rows = (len(svgs) + COLUMNS - 1) // COLUMNS
    page = (
        '<!DOCTYPE html><html><body style="margin:0;background:#000;overflow:hidden">' + "".join(cells) + "</body></html>"
    )
    with tempfile.TemporaryDirectory() as work:
        work = pathlib.Path(work)
        (work / "page.html").write_text(page, encoding="utf-8")
        command = [
            chrome,
            "--headless=new",
            "--disable-gpu",
            "--hide-scrollbars",
            "--force-device-scale-factor=1",
            "--no-first-run",
            "--disable-background-networking",
            "--disable-component-update",
            "--disable-extensions",
            "--disable-sync",
            f"--user-data-dir={work / 'profile'}",
            # Larger than the page: the visible area of a headless window can be smaller than its size.
            f"--window-size={COLUMNS * PX + 200},{rows * PX + 300}",
            f"--screenshot={work / 'page.png'}",
            (work / "page.html").as_uri(),
        ]
        if hasattr(os, "geteuid") and os.geteuid() == 0:
            command.insert(1, "--no-sandbox")
        subprocess.run(command, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=120)
        page_image = Image.open(work / "page.png").convert("L")
        page_image.load()
    if page_image.width < COLUMNS * PX or page_image.height < rows * PX:
        raise SystemExit(f"verify_renders.py: the screenshot is only {page_image.size}")
    return [
        page_image.crop(((i % COLUMNS) * PX, (i // COLUMNS) * PX, (i % COLUMNS + 1) * PX, (i // COLUMNS + 1) * PX))
        for i in range(len(svgs))
    ]


def main(arguments):
    converter = load_converter()
    sheet_path = pathlib.Path(arguments[arguments.index("--sheet") + 1]) if "--sheet" in arguments else SHEET
    names = [name for name, _source, _mirrored in converter.ICONS]
    svgs = [
        reference_svg((ROOT / source).read_text(encoding="utf-8"), converter.fmt(converter.STROKE_WIDTH))
        for _name, source, _mirrored in converter.ICONS
    ]
    references = render_references(chrome_binary(arguments), svgs)

    rows = (len(names) + 3) // 4
    sheet = Image.new("RGB", (4 * (3 * PX + 24), rows * (PX + 28)), (24, 24, 28))
    draw = ImageDraw.Draw(sheet)
    failed = []
    for index, (name, reference) in enumerate(zip(names, references)):
        render = RENDERS / f"{converter.PREFIX}{name}.png"
        if not render.is_file():
            raise SystemExit(f"verify_renders.py: {render} is missing; run IconsTest first")
        android = Image.open(render).convert("RGBA")
        if android.size != (PX, PX):
            raise SystemExit(f"verify_renders.py: {render} is {android.size}, expected {PX} px")
        coverage = android.getchannel("A")
        difference = ImageChops.difference(coverage, reference)
        histogram = difference.histogram()
        worst = max(value for value, count in enumerate(histogram) if count)
        mean = sum(value * count for value, count in enumerate(histogram)) / (255 * PX * PX)
        ok = worst <= MAX_PIXEL_DIFFERENCE and mean <= MAX_MEAN_DIFFERENCE
        if not ok:
            failed.append(name)
        print(f"{'ok  ' if ok else 'FAIL'} {name:15} worst pixel {worst / 255:.2f}  mean {mean:.4f}")
        left, top = (index % 4) * (3 * PX + 24), (index // 4) * (PX + 28)
        sheet.paste(coverage.convert("RGB"), (left, top))
        sheet.paste(reference.convert("RGB"), (left + PX, top))
        # The difference, amplified four times so that the eye finds it.
        sheet.paste(difference.point(lambda value: min(255, value * 4)).convert("RGB"), (left + 2 * PX, top))
        draw.text((left + 4, top + PX + 6), f"{name}: Android | Chrome | difference x4", fill=(200, 200, 210))
    sheet_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(sheet_path)
    print(f"{len(names) - len(failed)} of {len(names)} icons match their source; sheet: {sheet_path}")
    if failed:
        print("differing: " + ", ".join(failed), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
