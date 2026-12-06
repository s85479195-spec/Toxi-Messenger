# Bundled fonts

| Font | Version | Upstream | Licence |
|---|---|---|---|
| Inter | 4.001 | https://github.com/rsms/inter (via google/fonts `ofl/inter`) | SIL OFL 1.1, [Inter-OFL.txt](Inter-OFL.txt) |
| Space Grotesk | 2.000 | https://github.com/floriankarsten/space-grotesk (via google/fonts `ofl/spacegrotesk`) | SIL OFL 1.1, [SpaceGrotesk-OFL.txt](SpaceGrotesk-OFL.txt) |

The files in `app/src/main/res/font/` are modified versions: static weights cut from the variable fonts and
subset to Latin, Greek and Cyrillic by `branding/make_fonts.py`, which also checks the SHA-256 of the
upstream files. Neither font declares a Reserved Font Name. The copyright and licence fields of each font's
name table are kept.

The fonts are part of the app, not downloaded at runtime: there is no network request for them.
