<!--
SPDX-FileCopyrightText: 2026 Toxi contributors

SPDX-License-Identifier: GPL-3.0-only
-->

# Provenance of the asset pack

This file is the only one in this directory that is not part of the pack. Everything else here is
the pack as supplied, byte for byte.

## Where it comes from

- Supplied by the product owner on 2026-12-06 as generated concept art. The pack's own `README.md`
  says:

  > This is a starter pack extracted from a generated concept-board image, not the original layered
  > design source. Some raster crops may include minor edge artifacts or approximate bounds; review
  > before shipping. App icon PNGs retain the dark rounded-square tile.

  `source/asset-board-preview.png` is that concept board (board 1).
- `branding/inspiration/board-2-overview.png` (board 2) was supplied the same day, together with
  this instruction: "Rework the icons etc so they dont have a background etc. Take these as
  inspirations".
- No author, tool or licence is stated for the pack or the boards. They are kept in the repository
  as source material from the owner.

The raster crops are not fit to ship as they are: many carry a wide grey-black halo that is
invisible on a dark background and a blob on a light one, and some have slivers of neighbouring
artwork.

## What the app uses

| Part of the pack | Use |
|---|---|
| `ui/icons/svg/*.svg` (16 line icons) | Not shipped. They set the style of the app's line icons: stroke width 1.8, round caps and joins, no tile. See below. |
| `ui/icons/*.png`, `ui/components/*.png` | Not shipped. Reference only, for which icons and components the design shows. |
| `logos/`, `app_icons/` | Not used by the line icons. The brand marks are a separate piece of work, produced by `branding/make_icons.py`; that work decides what it takes from here. |
| `mascot/stickers/`, `avatars/`, `illustrations/` | Not used by the line icons. The mascot art is a separate piece of work, produced by `branding/make_mascots.py`; that work decides what it takes from here. |
| `loading/`, `colors.json`, `source/` | Not used by the line icons. |

## The 16 SVG line icons: origin

They look like icons of the Lucide project (https://lucide.dev, ISC licence; partly derived from
Feather, https://feathericons.com, MIT licence) with the stroke width changed to 1.8. This was
checked on 2026-12-06, element by element (element type and all geometry attributes, whitespace in
path data normalised), against

- Lucide at commit `2f44fd7ca3943a86f73de4416ab316c8261eb232` (tag 1.88.0, head of `main`), and
- Feather at commit `3dc050d97405062eba78aa57115c0a15c63abdaa` (head of `main`).

Result: **none of the 16 is identical to the icon of either project.** Five single elements
coincide; everything else is different geometry. The files have the names and the general shapes of
Feather and Lucide icons but simplified coordinates, which fits the pack being generated. Only the
current heads were compared, not every historic version of the two projects. Their origin is
therefore recorded as: **origin unknown, supplied by the owner.**

| Pack file | Closest upstream (Lucide / Feather) | Compared with both | How it differs |
|---|---|---|---|
| `bell.svg` | `bell` / `bell` | differs | One path instead of two; the clapper is a straight dash below the bell, not an arc. |
| `bookmark.svg` | `bookmark` / `bookmark` | differs | Sharp corners instead of rounded ones. |
| `chat.svg` | `message-circle` / `message-circle` | differs | Another bubble outline; its arcs do not join into a clean circle. |
| `home.svg` | `house` / `home` | differs | Roof and walls are separate strokes, the roof overhangs. |
| `image.svg` | `image` / `image` | differs | The sun (`circle` 8.5, 8.5, r 1.5) is Feather's; frame and mountain line differ from both. |
| `lock.svg` | `lock` / `lock` | differs | Wider body (16 x 11 at 4, 10), another shackle. |
| `mic.svg` | `mic` / `mic` | differs | Two elements; has Feather's foot line, which Lucide dropped; other coordinates. |
| `paperclip.svg` | `paperclip` / `paperclip` | differs | Another outline; it runs past the edge of the 24 x 24 box and is cut off there. |
| `phone.svg` | `phone` / `phone` | differs | Feather's shape with rounded-off coordinates. |
| `plus.svg` | `plus` / `plus` | differs | Same cross (5 to 19), written as one path instead of two elements. |
| `search.svg` | `search` / `search` | differs | Circle at 10.8, 10.8 with r 7 instead of 11, 11 with r 8; another handle. |
| `send.svg` | `send` / `send` | differs | Feather's triangle with other end points. |
| `settings.svg` | `settings` / `settings` | differs | The centre circle (12, 12, r 3) coincides with both; the gear outline is another path and is lopsided when drawn. |
| `shield-check.svg` | `shield-check` / `shield` | differs | The check mark (`m9 12 2 2 4-4`) coincides with Lucide; the shield is another path. |
| `users.svg` | `users` / `users` | differs | The front person coincides with Lucide (body path and head circle; the head also with Feather); the second person is one path instead of two, with other coordinates. |
| `wifi.svg` | `wifi` / `wifi` | differs | Three arcs in one path with other coordinates; no dot. |

A sheet that draws each pack icon next to its Lucide and Feather counterpart was looked at on a
dark and on a white background. Four pack icons are visibly defective as drawings: `settings`
(lopsided gear), `paperclip` (cut off), `wifi` (misshapen arcs, no dot), `bell` (detached dash).

## What the app ships instead

Because the pack's SVGs are only 16, are partly defective and have no established origin, the app's
icon family is built from upstream Lucide icons, in the pack's style:

- `branding/ui-icons/lucide/*.svg`: 68 Lucide icons, exactly as fetched from the commit above
  (checksums in `SHA256SUMS` there). They include the Lucide counterpart of each of the 16 pack
  icons. Licence text and the list of icons: `third_party/lucide/`.
- `branding/make_ui_icons.py` (Python standard library only, deterministic) converts each of them
  into an Android vector drawable `app/src/main/res/drawable/ic_tx_<name>.xml`: 24 dp, viewport 24,
  no fill, no background shape, white stroke (tinted where it is used) of width 1.8 with round caps
  and joins. `python3 -I branding/make_ui_icons.py --check` tells whether the drawables are up to
  date; `--list` prints every icon with its source and whether it mirrors in right-to-left layouts.
- `branding/ui-icons/verify_renders.py` compares every drawable, as the Robolectric test
  `IconsTest` renders it, with its source SVG as headless Chrome renders it.
- `app/src/main/kotlin/ui/design/Icons.kt` (`ToxiIcons`) is how screens use them.

The pack's stroke width of 1.8 is the one thing taken from its SVGs. If the owner wants the pack's
own drawings shipped instead, their origin and licence have to be established first.
