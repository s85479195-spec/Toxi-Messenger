# Toxi

<img src="fastlane/metadata/android/en-US/images/icon.png" alt="Toxi icon" height="128">

Toxi is a free, open-source Android messenger for the [Tox](https://tox.chat/) protocol:
end-to-end encrypted, peer-to-peer, without accounts and without central servers.

> **Status:** in development, not released yet. There are no store listings and no signed builds.

## What Toxi talks to

Toxi speaks plain Tox (c-toxcore 0.2.25), so it interoperates with other Tox clients such as
[qTox](https://github.com/TokTok/qTox/) and [toxic](https://github.com/TokTok/toxic/).
It does not run or depend on any server of its own. See [PRIVACY](PRIVACY) for what the
Tox network can and cannot see.

## Building

Toxi needs a JDK 21, the Android SDK with NDK 29.0.14206865, and `cmake`, `ninja`, `nasm` and
`git` for the native libraries. Only Linux x86_64 can build the native part.

```sh
git clone --recurse-submodules <repository-url> toxi
cd toxi
# c-toxcore, the JNI bindings and their dependencies, from the sources pinned in
# scripts/native/versions.env; "host" is the Linux build for JVM tests.
scripts/native/build-tox4j.sh arm64-v8a armeabi-v7a x86 x86_64 host
./gradlew build
```

The tests that run real Tox instances need the host library. Without it they are skipped;
`TOXI_REQUIRE_NATIVE_TESTS=1 ./gradlew test` makes a missing library an error, as in CI.

## License and origin

Toxi is licensed under the [GNU General Public License v3.0](LICENSE) only (`GPL-3.0-only`). It comes
without any warranty, to the extent permitted by law; see sections 15 and 16 of the license.

### Toxi is a modified version of aTox

Toxi is a modified version of [aTox](https://github.com/evilcorpltd/aTox) by Robin Lindén and the aTox
contributors, also GPL-3.0-only. It was forked on 2026-12-06 from aTox commit
`e99ba3be576d3611a7569c7b8c9caa3fbb1474a5` (2026-04-27), after aTox had been declared unmaintained. Toxi is
not aTox and is not endorsed by its authors.

What has been changed since then, in broad terms (the commit history has every change with its date, and
[docs/modernization](docs/modernization/ROADMAP.md) describes the work in German):

- renamed to Toxi: application ID `im.toxi.app`, packages `im.toxi.*`, module `app/`, all strings and
  store texts, new icons and artwork;
- the Tox bindings replaced by [jvm-toxcore-c](https://github.com/TokTok/jvm-toxcore-c), built from pinned
  sources together with c-toxcore, libsodium, Opus and libvpx; the Bazel and sbt builds removed;
- build tools, Android SDK levels and libraries updated; the minimum is now Android 7.0 (API 24);
- every screen rewritten in Jetpack Compose with a new design system, bundled fonts and icons;
- bug fixes and tests.

The copyright notices of aTox are kept in the source files, as the license requires. Work done since the
fork is marked `Toxi contributors`; a file of aTox that Toxi changed carries both.

### Source code

This repository is the complete corresponding source of Toxi: the app, the build scripts, and the scripts
that fetch and build the native libraries from pinned commits (`scripts/native/versions.env`). How to
build it is described under [Building](#building). Toxi has no public repository address yet; whoever
gives you a Toxi APK has to give you, or offer you, the source of exactly that version (sections 4 to 6
of the license). A distributor can have the app show the address by building with
`-Ptoxi.sourceUrl=https://...`.

### Third-party components

[NOTICE.md](NOTICE.md) lists everything that ends up in the APK with version, license, copyright line
and source: c-toxcore and jvm-toxcore-c (GPL-3.0), libsodium (ISC), Opus, libvpx and Protocol Buffers
(BSD-3-Clause), Abseil and the AndroidX, Kotlin and other Java libraries (Apache-2.0), the fonts Inter
and Space Grotesk (SIL OFL 1.1), the Lucide icons (ISC, partly MIT) and a few more. The app shows the same
list with the full license texts under Settings, About, Open-source licenses.

The repository follows the [REUSE specification](https://reuse.software/spec-3.3/): every file has a
copyright holder and a license, either in its header or in [REUSE.toml](REUSE.toml), and the license
texts are in [LICENSES/](LICENSES). `reuse lint` checks it.

One thing is not settled: the brand and mascot art was supplied without a stated author or license. It is
marked as such (`LicenseRef-Toxi-brand-art-unclarified`) and described in
[branding/asset-pack/PROVENANCE.md](branding/asset-pack/PROVENANCE.md).
