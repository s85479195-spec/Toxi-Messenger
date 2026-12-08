#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Toxi contributors
# SPDX-License-Identifier: GPL-3.0-only
"""Generates Toxi's line icons (Android vector drawables) from source SVGs.

Every icon of the family is a plain line drawing on a 24 x 24 grid: no tile,
no background, no fill, stroke width 1.8 with round caps and joins (the stroke
of the owner's asset pack). The stroke is white so that a tint decides the
colour. ICONS below is the list: the app's name of the icon, the SVG it is
made from and whether it is mirrored in right-to-left layouts.

The sources are read as data and never changed:

- branding/ui-icons/lucide/*.svg: icons of the Lucide project, exactly as
  fetched (see third_party/lucide/README.md for the commit and the licence);
- branding/asset-pack/ui/icons/svg/*.svg: the line icons of the owner's asset
  pack (see branding/asset-pack/PROVENANCE.md for which of them are used).

Usage:
    python3 -I branding/make_ui_icons.py           write app/src/main/res/drawable/ic_tx_*.xml
    python3 -I branding/make_ui_icons.py --check   change nothing; exit 1 if the files are not up to date
    python3 -I branding/make_ui_icons.py --list    print name, source and mirroring of every icon
    python3 -I branding/make_ui_icons.py --out DIR write to DIR instead (with any of the above)

To add an icon: put its SVG into branding/ui-icons/lucide/ unchanged (and list
it in third_party/lucide/README.md), add a line to ICONS, run this script, add
an accessor to app/src/main/kotlin/ui/design/Icons.kt and to the list in
app/src/test/kotlin/ui/design/IconsTest.kt, then look at the rendered sheet.

Needs only the Python standard library. The output depends on nothing but the
sources and this script. The script stops with an error on anything in an SVG
it does not understand (groups, transforms, styles, filled shapes, units ...).
branding/ui-icons/verify_renders.py compares the result with a browser's
rendering of the sources.
"""

import pathlib
import re
import sys
import xml.etree.ElementTree as ElementTree
from decimal import Decimal, InvalidOperation

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES_DRAWABLE = ROOT / "app" / "src" / "main" / "res" / "drawable"
LUCIDE = "branding/ui-icons/lucide"
PACK = "branding/asset-pack/ui/icons/svg"
PREFIX = "ic_tx_"

# The family's stroke: the width of the asset pack's line icons. Lucide draws with 2.
STROKE_WIDTH = Decimal("1.8")
SOURCE_STROKE_WIDTHS = ("1.8", "2")
STROKE_COLOR = "#FFFFFFFF"

# Mirrored in right-to-left layouts (android:autoMirrored): only icons that point in the reading
# direction or show text or a speech bubble. Media controls, clocks, check marks, slashes of "off"
# icons and everything symmetric are not mirrored.
MIRRORED = True

# (name, source SVG, mirrored). Sorted by name.
ICONS = (
    ("alert", f"{LUCIDE}/triangle-exclamation-point.svg", False),
    ("back", f"{LUCIDE}/arrow-left.svg", MIRRORED),
    ("ban", f"{LUCIDE}/ban.svg", False),
    ("bell", f"{LUCIDE}/bell.svg", False),
    ("bell_off", f"{LUCIDE}/bell-off.svg", False),
    ("bookmark", f"{LUCIDE}/bookmark.svg", False),
    ("camera", f"{LUCIDE}/camera.svg", False),
    ("chat", f"{LUCIDE}/message-circle.svg", MIRRORED),
    ("check", f"{LUCIDE}/check.svg", False),
    ("check_double", f"{LUCIDE}/check-check.svg", False),
    ("chevron_down", f"{LUCIDE}/chevron-down.svg", False),
    ("chevron_right", f"{LUCIDE}/chevron-right.svg", MIRRORED),
    ("chevron_up", f"{LUCIDE}/chevron-up.svg", False),
    ("circle_check", f"{LUCIDE}/circle-check.svg", False),
    ("circle_minus", f"{LUCIDE}/circle-minus.svg", False),
    ("circle_x", f"{LUCIDE}/circle-x.svg", False),
    ("clock", f"{LUCIDE}/clock.svg", False),
    ("close", f"{LUCIDE}/x.svg", False),
    ("copy", f"{LUCIDE}/copy.svg", False),
    ("download", f"{LUCIDE}/download.svg", False),
    ("edit", f"{LUCIDE}/pencil.svg", False),
    ("eye", f"{LUCIDE}/eye.svg", False),
    ("eye_off", f"{LUCIDE}/eye-off.svg", False),
    ("file", f"{LUCIDE}/file-text.svg", MIRRORED),
    ("folder", f"{LUCIDE}/folder.svg", False),
    ("forward", f"{LUCIDE}/forward.svg", MIRRORED),
    ("globe", f"{LUCIDE}/globe.svg", False),
    ("home", f"{LUCIDE}/house.svg", False),
    ("image", f"{LUCIDE}/image.svg", False),
    ("info", f"{LUCIDE}/info.svg", False),
    ("key", f"{LUCIDE}/key.svg", False),
    ("link", f"{LUCIDE}/link.svg", False),
    ("lock", f"{LUCIDE}/lock.svg", False),
    ("log_out", f"{LUCIDE}/log-out.svg", MIRRORED),
    ("menu", f"{LUCIDE}/menu.svg", False),
    ("mic", f"{LUCIDE}/mic.svg", False),
    ("mic_off", f"{LUCIDE}/mic-off.svg", False),
    ("moon", f"{LUCIDE}/moon.svg", False),
    ("more_vertical", f"{LUCIDE}/ellipsis-vertical.svg", False),
    ("music", f"{LUCIDE}/eighth-notes.svg", False),
    ("palette", f"{LUCIDE}/palette.svg", False),
    ("paperclip", f"{LUCIDE}/paperclip.svg", False),
    ("pause", f"{LUCIDE}/pause.svg", False),
    ("phone", f"{LUCIDE}/phone.svg", False),
    ("phone_off", f"{LUCIDE}/phone-off.svg", False),
    ("pin", f"{LUCIDE}/pin.svg", False),
    ("play", f"{LUCIDE}/play.svg", False),
    ("plus", f"{LUCIDE}/plus.svg", False),
    ("qr_code", f"{LUCIDE}/qr-code.svg", False),
    ("qr_scan", f"{LUCIDE}/scan-qr-code.svg", False),
    ("refresh", f"{LUCIDE}/refresh-cw.svg", False),
    ("reply", f"{LUCIDE}/reply.svg", MIRRORED),
    ("search", f"{LUCIDE}/search.svg", False),
    ("send", f"{LUCIDE}/send.svg", MIRRORED),
    ("server", f"{LUCIDE}/server.svg", False),
    ("settings", f"{LUCIDE}/settings.svg", False),
    ("share", f"{LUCIDE}/share-2.svg", False),
    ("shield_check", f"{LUCIDE}/shield-check.svg", False),
    ("speaker", f"{LUCIDE}/volume-2.svg", MIRRORED),
    ("speaker_off", f"{LUCIDE}/volume-off.svg", MIRRORED),
    ("star", f"{LUCIDE}/star.svg", False),
    ("trash", f"{LUCIDE}/trash.svg", False),
    ("upload", f"{LUCIDE}/upload.svg", False),
    ("user", f"{LUCIDE}/user.svg", False),
    ("user_plus", f"{LUCIDE}/user-plus.svg", False),
    ("users", f"{LUCIDE}/users.svg", False),
    ("video", f"{LUCIDE}/video.svg", False),
    ("video_off", f"{LUCIDE}/video-off.svg", False),
    ("wifi", f"{LUCIDE}/wifi.svg", False),
    ("wifi_off", f"{LUCIDE}/wifi-off.svg", False),
)

# Lucide icons that its LICENSE lists as derived from Feather (MIT), by their file names at the
# fetched commit. The list there uses older names for some: alert-triangle, minus-circle, x-circle,
# more-vertical, music, trash-2.
FEATHER_DERIVED = frozenset(
    (
        "arrow-left",
        "check",
        "chevron-down",
        "chevron-right",
        "chevron-up",
        "circle-minus",
        "circle-x",
        "clock",
        "download",
        "eighth-notes",
        "ellipsis-vertical",
        "info",
        "key",
        "link",
        "lock",
        "log-out",
        "moon",
        "plus",
        "search",
        "server",
        "trash",
        "triangle-exclamation-point",
        "upload",
        "x",
    )
)

SVG_NS = "{http://www.w3.org/2000/svg}"
ROOT_REQUIRED = {
    "viewBox": ("0 0 24 24",),
    "fill": ("none",),
    "stroke": ("currentColor",),
    "stroke-width": SOURCE_STROKE_WIDTHS,
    "stroke-linecap": ("round",),
    "stroke-linejoin": ("round",),
}
ROOT_OPTIONAL = {"width": ("24",), "height": ("24",)}
# Geometry attributes per element; "fill" is handled separately.
ELEMENTS = {
    "path": ("d",),
    "circle": ("cx", "cy", "r"),
    "ellipse": ("cx", "cy", "rx", "ry"),
    "rect": ("x", "y", "width", "height", "rx", "ry"),
    "line": ("x1", "y1", "x2", "y2"),
    "polyline": ("points",),
    "polygon": ("points",),
}
# Number of arguments of each path command.
COMMANDS = {"M": 2, "L": 2, "H": 1, "V": 1, "C": 6, "S": 4, "Q": 4, "T": 2, "A": 7, "Z": 0}
NUMBER = re.compile(r"[+-]?(?:[0-9]+\.?[0-9]*|\.[0-9]+)(?:[eE][+-]?[0-9]+)?")
SEPARATOR = re.compile(r"[ \t\r\n]*,?[ \t\r\n]*")


class IconError(Exception):
    """Something in a source SVG that this script does not understand."""


def number(text, what):
    """A plain SVG number (no unit, no percentage) as a Decimal."""
    if not NUMBER.fullmatch(text.strip()):
        raise IconError(f"{what}: {text!r} is not a plain number")
    try:
        return Decimal(text.strip())
    except InvalidOperation as error:
        raise IconError(f"{what}: {text!r} is not a number") from error


def fmt(value):
    """Shortest exact decimal notation: no exponent, no trailing zeros, no negative zero."""
    text = format(value, "f")
    if "." in text:
        text = text.rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


def parse_path(data):
    """Splits SVG path data into [(command letter, [Decimal, ...]), ...], one entry per segment.

    Follows the SVG grammar: numbers may touch ("1-2", ".5.5"), arc flags are single characters that
    may touch the next number ("a1 1 0 011 1"), and a command repeats while arguments follow (after a
    moveto as lineto).
    """
    segments = []
    position = SEPARATOR.match(data, 0).end()
    while position < len(data):
        letter = data[position]
        if letter.upper() not in COMMANDS:
            raise IconError(f"path data {data!r}: unexpected {letter!r} at offset {position}")
        if not segments and letter.upper() != "M":
            raise IconError(f"path data {data!r}: does not start with a moveto")
        position = SEPARATOR.match(data, position + 1).end()
        count = COMMANDS[letter.upper()]
        if count == 0:
            segments.append((letter, []))
            continue
        groups = 0
        while position < len(data) and data[position].upper() not in COMMANDS:
            arguments = []
            for index in range(count):
                if letter.upper() == "A" and index in (3, 4):
                    if data[position : position + 1] not in ("0", "1"):
                        raise IconError(f"path data {data!r}: bad arc flag at offset {position}")
                    end = position + 1
                else:
                    match = NUMBER.match(data, position)
                    if not match:
                        raise IconError(f"path data {data!r}: number expected at offset {position}")
                    end = match.end()
                arguments.append(Decimal(data[position:end]))
                position = SEPARATOR.match(data, end).end()
            if letter.upper() == "A" and (arguments[0] < 0 or arguments[1] < 0):
                raise IconError(f"path data {data!r}: negative arc radius")
            repeated = {"M": "L", "m": "l"}.get(letter, letter) if groups else letter
            segments.append((repeated, arguments))
            groups += 1
        if groups == 0:
            raise IconError(f"path data {data!r}: {letter!r} without arguments")
    if not segments:
        raise IconError("empty path data")
    return segments


def path_data(segments):
    """Android path data: every segment with its own letter and all numbers separated by spaces."""
    return " ".join(letter + " ".join(fmt(value) for value in values) for letter, values in segments)


def ellipse_segments(cx, cy, rx, ry):
    if rx <= 0 or ry <= 0:
        raise IconError("circle or ellipse without a positive radius")
    return [
        ("M", [cx - rx, cy]),
        ("a", [rx, ry, Decimal(0), Decimal(1), Decimal(0), 2 * rx, Decimal(0)]),
        ("a", [rx, ry, Decimal(0), Decimal(1), Decimal(0), -2 * rx, Decimal(0)]),
        ("Z", []),
    ]


def rect_segments(x, y, width, height, rx, ry):
    if width <= 0 or height <= 0:
        raise IconError("rect without a positive size")
    # SVG: one missing radius takes the value of the other; both are limited to half the side.
    if rx is None and ry is None:
        rx = ry = Decimal(0)
    elif rx is None:
        rx = ry
    elif ry is None:
        ry = rx
    if rx < 0 or ry < 0:
        raise IconError("rect with a negative corner radius")
    rx, ry = min(rx, width / 2), min(ry, height / 2)
    if rx == 0 or ry == 0:
        return [("M", [x, y]), ("h", [width]), ("v", [height]), ("h", [-width]), ("Z", [])]
    zero, one = Decimal(0), Decimal(1)
    segments = [("M", [x + rx, y])]
    for letter, length, corner in (
        ("h", width - 2 * rx, [rx, ry]),
        ("v", height - 2 * ry, [-rx, ry]),
        ("h", -(width - 2 * rx), [-rx, -ry]),
        ("v", -(height - 2 * ry), [rx, -ry]),
    ):
        if length != 0:
            segments.append((letter, [length]))
        segments.append(("a", [rx, ry, zero, zero, one, *corner]))
    segments.append(("Z", []))
    return segments


def points_segments(text, close):
    values = [number(part, "points") for part in re.split(r"[ \t\r\n,]+", text.strip()) if part]
    if len(values) < 4 or len(values) % 2:
        raise IconError(f"points {text!r}: need at least two pairs of numbers")
    segments = [("M", values[:2])]
    segments += [("L", values[index : index + 2]) for index in range(2, len(values), 2)]
    if close:
        segments.append(("Z", []))
    return segments


def element_segments(tag, attributes):
    def value(name, default=None):
        if name not in attributes:
            if default is None:
                raise IconError(f"<{tag}> without {name}")
            return default
        return number(attributes[name], f"<{tag}> {name}")

    zero = Decimal(0)
    if tag == "path":
        if "d" not in attributes:
            raise IconError("<path> without d")
        return parse_path(attributes["d"])
    if tag == "circle":
        radius = value("r")
        return ellipse_segments(value("cx", zero), value("cy", zero), radius, radius)
    if tag == "ellipse":
        return ellipse_segments(value("cx", zero), value("cy", zero), value("rx"), value("ry"))
    if tag == "rect":
        rx = value("rx") if "rx" in attributes else None
        ry = value("ry") if "ry" in attributes else None
        return rect_segments(value("x", zero), value("y", zero), value("width"), value("height"), rx, ry)
    if tag == "line":
        return [("M", [value("x1", zero), value("y1", zero)]), ("L", [value("x2", zero), value("y2", zero)])]
    return points_segments(attributes.get("points", ""), close=tag == "polygon")


def filled_dot(tag, attributes):
    """Whether the element is a filled dot: a circle that is not larger than the stroke is wide.

    The family has no fills, with this one exception in the sources: Lucide draws large dots (as on the
    palette) as a tiny filled and stroked circle. Any other fill stops the script.
    """
    fill = attributes.get("fill", "none")
    if fill == "none":
        return False
    if fill != "currentColor" or tag != "circle" or number(attributes.get("r", ""), "r") > STROKE_WIDTH / 2:
        raise IconError(f"<{tag}> has a fill; only dots that the stroke covers may be filled")
    return True


def dot_segments(attributes):
    """A dot as wide as the stroke in the centre of a filled dot.

    Renderers stroke a circle that is smaller than the stroke as a ring with a hole of up to half the
    stroke width in the middle. Drawn as a path of its own, this dot closes the hole, so the drawable
    needs no fill to show the same disc as the source.
    """
    cx = number(attributes.get("cx", "0"), "cx")
    cy = number(attributes.get("cy", "0"), "cy")
    return [("M", [cx - Decimal("0.005"), cy]), ("h", [Decimal("0.01")])]


def read_svg(path):
    """The paths to draw for a source SVG as [(tag, attributes, segments), ...] after checking the root.

    One entry per element, in the order of the source; a filled dot has a second entry, tagged "dot".
    """
    text = path.read_text(encoding="utf-8")
    if "<!DOCTYPE" in text or "<!ENTITY" in text or "<?xml-stylesheet" in text:
        raise IconError(f"{path}: document type declarations and stylesheets are not accepted")
    root = ElementTree.fromstring(text)
    if root.tag != SVG_NS + "svg":
        raise IconError(f"{path}: the root element is not an SVG <svg>")
    for name, value in root.attrib.items():
        allowed = ROOT_REQUIRED.get(name) or ROOT_OPTIONAL.get(name)
        if allowed is None or value not in allowed:
            raise IconError(f'{path}: unexpected root attribute {name}="{value}"')
    for name in ROOT_REQUIRED:
        if name not in root.attrib:
            raise IconError(f"{path}: the root element has no {name}")
    if (root.text or "").strip():
        raise IconError(f"{path}: unexpected text")
    elements = []
    for child in root:
        tag = child.tag[len(SVG_NS) :] if child.tag.startswith(SVG_NS) else child.tag
        if tag not in ELEMENTS:
            raise IconError(f"{path}: unsupported element <{tag}>")
        if len(child) or (child.text or "").strip() or (child.tail or "").strip():
            raise IconError(f"{path}: <{tag}> has content")
        for name in child.attrib:
            if name not in ELEMENTS[tag] and name != "fill":
                raise IconError(f"{path}: unsupported attribute {name} on <{tag}>")
        try:
            dot = filled_dot(tag, child.attrib)
            elements.append((tag, dict(child.attrib), element_segments(tag, child.attrib)))
            if dot:
                elements.append(("dot", dict(child.attrib), dot_segments(child.attrib)))
        except IconError as error:
            raise IconError(f"{path}: {error}") from error
    if not elements:
        raise IconError(f"{path}: nothing to draw")
    return elements


def credit(source):
    if source.startswith(LUCIDE + "/"):
        name = pathlib.PurePosixPath(source).stem
        licence = "ISC licence, derived from Feather (MIT)" if name in FEATHER_DERIVED else "ISC licence"
        return f'Lucide icon "{name}" (https://lucide.dev), {licence}: third_party/lucide/LICENSE.'
    return "Line icon of the owner's asset pack: branding/asset-pack/PROVENANCE.md."


def drawable(source, mirrored):
    """The vector drawable for one source SVG, as text."""
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        "<!--",
        f"Generated by branding/make_ui_icons.py from {source}. Do not edit.",
        credit(source),
        "-->",
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        '        android:width="24dp"',
        '        android:height="24dp"',
        '        android:viewportWidth="24"',
        '        android:viewportHeight="24"' + ("" if mirrored else ">"),
    ]
    if mirrored:
        lines.append('        android:autoMirrored="true">')
    for _tag, _attributes, segments in read_svg(ROOT / source):
        lines += [
            "    <path",
            f'            android:pathData="{path_data(segments)}"',
            f'            android:strokeColor="{STROKE_COLOR}"',
            f'            android:strokeWidth="{fmt(STROKE_WIDTH)}"',
            '            android:strokeLineCap="round"',
            '            android:strokeLineJoin="round"/>',
        ]
    lines.append("</vector>")
    # No newline at the end of XML files (.editorconfig).
    return "\n".join(lines)


def check_list():
    names = [name for name, _source, _mirrored in ICONS]
    if names != sorted(names) or len(set(names)) != len(names):
        raise IconError("ICONS must be sorted by name without duplicates")
    for name, source, mirrored in ICONS:
        if not re.fullmatch(r"[a-z][a-z0-9_]*", name):
            raise IconError(f"{name!r} is not a resource name")
        if not source.startswith((LUCIDE + "/", PACK + "/")) or not isinstance(mirrored, bool):
            raise IconError(f"{name}: bad entry")


def main(arguments):
    out = RES_DRAWABLE
    if "--out" in arguments:
        index = arguments.index("--out")
        if index + 1 >= len(arguments):
            raise IconError("--out needs a directory")
        out = pathlib.Path(arguments[index + 1])
        arguments = arguments[:index] + arguments[index + 2 :]
    unknown = [argument for argument in arguments if argument not in ("--check", "--list")]
    if unknown:
        print(__doc__, file=sys.stderr)
        raise IconError(f"unknown argument {unknown[0]!r}")
    check_list()
    if "--list" in arguments:
        for name, source, mirrored in ICONS:
            print(f"{PREFIX}{name}\t{source}\t{'mirrored' if mirrored else '-'}")
        return 0
    wanted = {f"{PREFIX}{name}.xml": drawable(source, mirrored) for name, source, mirrored in ICONS}
    present = {path.name for path in out.glob(f"{PREFIX}*.xml")} if out.is_dir() else set()
    stale = sorted(present - set(wanted))
    if "--check" in arguments:
        differing = [
            name
            for name, text in sorted(wanted.items())
            if name not in present or (out / name).read_text(encoding="utf-8") != text
        ]
        for name in differing:
            print(f"not up to date: {out / name}", file=sys.stderr)
        for name in stale:
            print(f"not in ICONS: {out / name}", file=sys.stderr)
        if differing or stale:
            return 1
        print(f"{len(wanted)} icons are up to date")
        return 0
    out.mkdir(parents=True, exist_ok=True)
    for name, text in sorted(wanted.items()):
        (out / name).write_text(text, encoding="utf-8", newline="\n")
    for name in stale:
        (out / name).unlink()
        print(f"removed {out / name}: not in ICONS")
    print(f"wrote {len(wanted)} icons to {out}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except IconError as error:
        print(f"make_ui_icons.py: {error}", file=sys.stderr)
        sys.exit(2)
