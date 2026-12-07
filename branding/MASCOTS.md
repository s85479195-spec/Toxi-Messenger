<!--
SPDX-FileCopyrightText: 2026 Toxi contributors
SPDX-License-Identifier: GPL-3.0-only
-->

# The baghead mascot in the app

The paper-bag mascot reaches the app in two forms:

- **Raster cutouts** of the owner's artwork (`MascotArt` / `Mascot()` in
  `app/src/main/kotlin/ui/design/Mascot.kt`): stickers, small illustrations
  and the logo. They are small, because the concept board is small.
- **A baghead drawn in code** (`Baghead()` in
  `app/src/main/kotlin/ui/design/Baghead.kt`): vector art after the owner's
  concept, sharp at any size, with streaks in the theme's accent colours.
  This is the one for the large picture of an empty, offline, error or
  success state.

## Raster cutouts

All files are cut by `branding/make_mascots.py` from one source,
`branding/asset-pack/source/asset-board-preview.png` (concept board 1,
1536 x 1024), and written to `app/src/main/res/drawable-nodpi/` as lossless
WebP. Nothing is scaled. Every file is a cutout on real transparency with
4 px of empty padding; the neon glow of the board is cut away (the UI
draws glow itself where it wants one).

| File | Pixels | Largest size | Board box (l, t, r, b) | Meant for |
| --- | --- | --- | --- | --- |
| `logo_primary` | 337 x 291 | 168 dp | 44, 2, 400, 300 | about screen, splash, first run |
| `logo_symbol` | 238 x 207 | 119 dp | 424, 44, 684, 262 | brand mark without a tile |
| `logo_wordmark` | 314 x 120 | 157 dp | 688, 84, 1012, 226 | header of brand screens |
| `mascot_laptop` | 189 x 168 | 94 dp | 10, 806, 208, 990 | first run, creating a profile |
| `mascot_chat` | 144 x 170 | 85 dp | 208, 806, 360, 990 | empty chat list or conversation |
| `mascot_sleeping` | 158 x 166 | 83 dp | 352, 806, 516, 990 | offline |
| `mascot_box` | 122 x 166 | 83 dp | 514, 806, 642, 990 | nothing here yet |
| `mascot_search` | 132 x 138 | 69 dp | 640, 820, 782, 990 | no search result |
| `sticker_neutral`, `_happy`, `_angry`, `_cool`, `_love`, `_crying`, `_surprised`, `_thinking`, `_dizzy`, `_excited`, `_sad` | 111 to 140 | 56 to 70 dp | row at y 284 to 420 | stickers |

"Largest size" is 1.5 times the pixels on an xxhdpi screen; `Mascot()`
never draws a piece larger. In total 19 files, 411,660 bytes.

Things to know about single pieces:

- White parts that stand alone (the "zZ" of `mascot_sleeping`, the rays of
  `sticker_happy`, `mascot_box` and `mascot_search`, the white streaks of
  `logo_primary`) are white in the source and fade on a white background.
  The pieces still read without them.
- `logo_wordmark`: on the board the white letters sit on a black contour
  that cannot be told from the board's black. The script rebuilds it:
  everything within 5 px of a letter is opaque and keeps the board's own
  pixels. The contour is therefore reconstructed, not measured.
- `sticker_surprised` carries a "Z" next to its "!" in the source. It is
  the owner's drawing and was left as it is.

### What does not ship, and why

- **The pack's own PNG crops** (`branding/asset-pack/logos`,
  `mascot/stickers`, `illustrations`): each keeps a grey-black halo, most
  contain slivers of the neighbouring art, and in several stickers white parts
  were keyed out (holes in the outline, the sunglasses, the "zZ"). All
  shipped pieces are cut again from the board instead.
- **`sticker_sleepy`**: in the source the white "zZ" overlaps the bag and
  the bag's contour is missing there. On a light background the "zZ"
  disappears and leaves a bite in the bag. `Baghead(Sleeping)` and
  `mascot_sleeping` cover the state.
- **Board 2** (`branding/inspiration/board-2-overview.png`: "Something
  Went Wrong", "Music Mode", "You're All Set!", twelve more stickers):
  nothing is cut from it. Its pieces are about 100 px (at most about 50 dp),
  they are painted on a grey-violet gradient with glow instead of on black,
  so the edge cannot be un-mixed cleanly, and the three illustrations have
  no outline that separates them from that background. Error and success
  are covered by `Baghead(Dizzy)` and `Baghead(Happy)`.
- **Avatar frames, `ui/components`, `ui/icons` PNGs, the GIF spinner**:
  drawn natively elsewhere in the design system.

### How the cutting works

See the docstring of `branding/make_mascots.py`. In short: the board is
flattened on black; background is what is dark and connected to the border
of the piece's box (through gaps at least 3 px wide, so a hairline break in
a sticker outline does not leak); dark pixels enclosed by the art stay
opaque; detached parts stay unless they touch the box border, are specks
or are faint glow; a 3 px band along the outer edge is un-mixed from black
(observed = alpha x colour).

### Regenerating

```
python3 -I branding/make_mascots.py            # writes app/src/main/res/drawable-nodpi
python3 -I branding/make_mascots.py --check    # exits 1 if a file differs
```

Needs Pillow and numpy. Same source, script and WebP encoder give the same
bytes (written with Pillow 13.0 / libwebp 1.6; another encoder version may
change the bytes, not the pixels). After changing a box or adding a piece,
update the `MascotArt` enum (pixel sizes are checked by `MascotTest`) and
look at the result enlarged on #08090D, on white and on a mid grey.

`MascotTest` guards every file: nothing but transparency on its border, at
least 15 % fully transparent and 25 % fully opaque pixels, and the pixel
size named in the enum.

## The baghead drawn in code

`Baghead(expression, modifier, size, contentDescription, streaks)` draws
the bag in a 100 x 100 box. Its outline, the fold, the eye positions and
the streaks were measured on `logo_symbol` (the largest clean drawing of
the bag on the board). Colours: paper `#D99A5B` and shadow `#6F452D` from
`asset-pack/colors.json`, plus a light paper tone `#EEB47C`, an edge
highlight `#FFDFB8`, the fold `#9A623F` and a warm black `#17110E` for the
contour and the eyes. The streaks and the colour fringe behind the bag use
`MaterialTheme.colorScheme.primary` and `secondary`; the marks ("zZ", "!",
"?") use `onSurface`.

Expressions: `Neutral`, `Happy`, `Sleeping` (offline), `Dizzy` (something
went wrong), `Surprised`, `Thinking` (nothing found). Below 72 dp the
creases are left out and the contour is drawn heavier. There is no
animation.

It is original art after the owner's concept, not a trace of a single
drawing: the white sticker outline of the board was left out on purpose
(the fringe in the accent colours separates the bag from a dark
background instead).
