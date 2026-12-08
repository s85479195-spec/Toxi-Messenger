<!--
SPDX-FileCopyrightText: 2026 Toxi contributors

SPDX-License-Identifier: GPL-3.0-only
-->

# Lucide icons

| | |
|---|---|
| Project | Lucide, https://lucide.dev, source: https://github.com/lucide-icons/lucide |
| Licence | ISC. Icons that Lucide took over from Feather (https://feathericons.com) are additionally under the MIT licence of Feather. Both texts and the list of those icons: [LICENSE](LICENSE) |
| Version | commit `2f44fd7ca3943a86f73de4416ab316c8261eb232` (tag `1.88.0`, committed 2026-12-04), the head of `main` when fetched on 2026-12-06 |

`LICENSE` is the unchanged file `LICENSE` of that commit
(sha256 `b495047bd93a9b06913511076f504daba17d5bbeb3e0650f3bb53a4220329c57`).

## What is taken

70 icons, each the unchanged file `icons/<name>.svg` of that commit, stored in
`branding/ui-icons/lucide/` (checksums: `branding/ui-icons/lucide/SHA256SUMS`). They were fetched with

    curl -sL https://raw.githubusercontent.com/lucide-icons/lucide/2f44fd7ca3943a86f73de4416ab316c8261eb232/icons/<name>.svg

and compared byte for byte with a git checkout of the same commit.

The app does not ship the SVG files. `branding/make_ui_icons.py` converts them into the Android vector
drawables `app/src/main/res/drawable/ic_tx_*.xml`. These are modified versions: the stroke width is 1.8
instead of 2, the colour is white (to be tinted) instead of `currentColor`, basic shapes are written as
paths, and the four filled dots of `palette` are drawn with strokes only. The geometry is unchanged;
`branding/ui-icons/verify_renders.py` checks that against a browser's rendering of the sources. Every
generated file names its source and this licence in a comment.

Lucide renamed several icons over time. The names below are the file names at the fetched commit; the
list of Feather-derived icons in `LICENSE` still uses older names, given in brackets.

| Upstream file | Drawable in the app | Derived from Feather (MIT) |
|---|---|---|
| `triangle-exclamation-point.svg` | `ic_tx_alert.xml` | yes (listed as alert-triangle) |
| `arrow-left.svg` | `ic_tx_back.xml` | yes |
| `ban.svg` | `ic_tx_ban.xml` |  |
| `bell.svg` | `ic_tx_bell.xml` |  |
| `bell-off.svg` | `ic_tx_bell_off.xml` |  |
| `bookmark.svg` | `ic_tx_bookmark.xml` |  |
| `camera.svg` | `ic_tx_camera.xml` |  |
| `message-circle.svg` | `ic_tx_chat.xml` |  |
| `check.svg` | `ic_tx_check.xml` | yes |
| `check-check.svg` | `ic_tx_check_double.xml` |  |
| `chevron-down.svg` | `ic_tx_chevron_down.xml` | yes |
| `chevron-right.svg` | `ic_tx_chevron_right.xml` | yes |
| `chevron-up.svg` | `ic_tx_chevron_up.xml` | yes |
| `circle-check.svg` | `ic_tx_circle_check.xml` |  |
| `circle-minus.svg` | `ic_tx_circle_minus.xml` | yes (listed as minus-circle) |
| `circle-x.svg` | `ic_tx_circle_x.xml` | yes (listed as x-circle) |
| `clock.svg` | `ic_tx_clock.xml` | yes |
| `x.svg` | `ic_tx_close.xml` | yes |
| `copy.svg` | `ic_tx_copy.xml` |  |
| `download.svg` | `ic_tx_download.xml` | yes |
| `pencil.svg` | `ic_tx_edit.xml` |  |
| `eye.svg` | `ic_tx_eye.xml` |  |
| `eye-off.svg` | `ic_tx_eye_off.xml` |  |
| `file-text.svg` | `ic_tx_file.xml` |  |
| `folder.svg` | `ic_tx_folder.xml` |  |
| `forward.svg` | `ic_tx_forward.xml` |  |
| `globe.svg` | `ic_tx_globe.xml` |  |
| `house.svg` | `ic_tx_home.xml` |  |
| `image.svg` | `ic_tx_image.xml` |  |
| `info.svg` | `ic_tx_info.xml` | yes |
| `key.svg` | `ic_tx_key.xml` | yes |
| `link.svg` | `ic_tx_link.xml` | yes |
| `lock.svg` | `ic_tx_lock.xml` | yes |
| `log-out.svg` | `ic_tx_log_out.xml` | yes |
| `menu.svg` | `ic_tx_menu.xml` |  |
| `mic.svg` | `ic_tx_mic.xml` |  |
| `mic-off.svg` | `ic_tx_mic_off.xml` |  |
| `moon.svg` | `ic_tx_moon.xml` | yes |
| `ellipsis-vertical.svg` | `ic_tx_more_vertical.xml` | yes (listed as more-vertical) |
| `eighth-notes.svg` | `ic_tx_music.xml` | yes (listed as music) |
| `palette.svg` | `ic_tx_palette.xml` |  |
| `paperclip.svg` | `ic_tx_paperclip.xml` |  |
| `pause.svg` | `ic_tx_pause.xml` |  |
| `phone.svg` | `ic_tx_phone.xml` |  |
| `phone-off.svg` | `ic_tx_phone_off.xml` |  |
| `pin.svg` | `ic_tx_pin.xml` |  |
| `play.svg` | `ic_tx_play.xml` |  |
| `plus.svg` | `ic_tx_plus.xml` | yes |
| `qr-code.svg` | `ic_tx_qr_code.xml` |  |
| `scan-qr-code.svg` | `ic_tx_qr_scan.xml` |  |
| `refresh-cw.svg` | `ic_tx_refresh.xml` |  |
| `reply.svg` | `ic_tx_reply.xml` |  |
| `search.svg` | `ic_tx_search.xml` | yes |
| `send.svg` | `ic_tx_send.xml` |  |
| `server.svg` | `ic_tx_server.xml` | yes |
| `settings.svg` | `ic_tx_settings.xml` |  |
| `share-2.svg` | `ic_tx_share.xml` |  |
| `shield-check.svg` | `ic_tx_shield_check.xml` |  |
| `volume-2.svg` | `ic_tx_speaker.xml` |  |
| `volume-off.svg` | `ic_tx_speaker_off.xml` |  |
| `star.svg` | `ic_tx_star.xml` |  |
| `trash.svg` | `ic_tx_trash.xml` | yes (listed as trash, trash-2) |
| `upload.svg` | `ic_tx_upload.xml` | yes |
| `user.svg` | `ic_tx_user.xml` |  |
| `user-plus.svg` | `ic_tx_user_plus.xml` |  |
| `users.svg` | `ic_tx_users.xml` |  |
| `video.svg` | `ic_tx_video.xml` |  |
| `video-off.svg` | `ic_tx_video_off.xml` |  |
| `wifi.svg` | `ic_tx_wifi.xml` |  |
| `wifi-off.svg` | `ic_tx_wifi_off.xml` |  |

The licence asks that its copyright and permission notice appear in all copies. The repository carries
it here; a release build must show it to the user as well (in-app licence screen, not built yet).
