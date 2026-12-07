<!--
SPDX-FileCopyrightText: 2026 Toxi contributors

SPDX-License-Identifier: GPL-3.0-only
-->

# SQLCipher for Android

Encrypts the Room database (`core_db_enc`). Toxi uses the library unchanged, as the binary artifact from Maven
Central; no source of it is in this repository.

| | |
|---|---|
| Artifact | `net.zetetic:sqlcipher-android:4.21.0` (community edition), sha256 of the `.aar` `ad958083ba8b8151a5323cea38ebe965537264fe86de744320760910dda4cc9a` |
| Project | Zetetic LLC, https://www.zetetic.net/sqlcipher, source: https://github.com/sqlcipher/sqlcipher-android (tag `v4.21.0`) |
| Used in | `:core` (`gradle/libs.versions.toml`: `zetetic-sqlcipher-android`) |
| Ships in the APK | `classes.jar` (package `net.zetetic.database`) and `libsqlcipher.so` for arm64-v8a, armeabi-v7a, x86 and x86_64 |

## What the artifact contains, and under which licence

| Part | Licence | Text |
|---|---|---|
| SQLCipher for Android (Java and JNI code by Zetetic) | BSD 3-Clause, © 2008-2023 Zetetic LLC | [LICENSE](LICENSE), section 1 |
| Java classes taken over from the Android Open Source Project (`SQLiteDatabase` and others; their file headers say so) | Apache License 2.0, © The Android Open Source Project | [LICENSE](LICENSE), section 4 |
| SQLCipher core in `libsqlcipher.so` | BSD 3-Clause, © 2025 Zetetic LLC | [LICENSE](LICENSE), section 2 |
| SQLite 3.54.1 inside SQLCipher core | public domain (https://www.sqlite.org/copyright.html) | — |
| LibTomCrypt, the crypto provider of the community build | public domain / "The LibTom license" (Unlicense) | [LICENSE](LICENSE), section 3 |

All of these are compatible with GPL-3.0-only. The BSD licences require that their text accompanies binary
distributions: an APK of Toxi therefore has to carry or show sections 1 and 2 (open point of T8, together with the
other third-party notices).

## How the texts and facts were obtained (2026-12-07)

- Licence of the artifact: its `.pom` names only `https://www.zetetic.net/sqlcipher/license/` (not reachable from the
  build environment). The texts here are the files `LICENSE` of `sqlcipher/sqlcipher-android` at tag `v4.21.0`
  (sha256 `09e4af56…cc14`), `LICENSE.md` of `sqlcipher/sqlcipher` at tag `v4.21.0` (sha256 `2a2826f6…f48e`) and
  `LICENSE` of `sqlcipher/libtomcrypt`, branch `develop` (sha256 `2fa64b16…955a`), unchanged.
- LibTomCrypt as crypto provider: README of `sqlcipher-android` ("By default, SQLCipher for Android uses
  LibTomCrypt") and the LibTomCrypt source paths in the strings of `libsqlcipher.so`. Which commit of LibTomCrypt
  the binary was built from is not recorded in the artifact.
- SQLite version: version string in `libsqlcipher.so`.
