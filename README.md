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

Toxi needs a JDK 17, the Android SDK with NDK 29.0.14206865, and `cmake`, `ninja`, `nasm` and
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

Toxi is licensed under the [GNU General Public License v3.0](LICENSE) only.

Toxi is a modified version of [aTox](https://github.com/evilcorpltd/aTox) by Robin Lindén and the
aTox contributors, also GPL-3.0. Their copyright notices are kept in the source files, as the
license requires; changes since the fork are marked with `Toxi contributors`.

Toxi bundles [c-toxcore](https://github.com/TokTok/c-toxcore) and
[jvm-toxcore-c](https://github.com/TokTok/jvm-toxcore-c) (GPL-3.0),
[libsodium](https://github.com/jedisct1/libsodium) (ISC), [Opus](https://opus-codec.org/) (BSD-3-Clause),
[libvpx](https://chromium.googlesource.com/webm/libvpx) (BSD-3-Clause),
[Protocol Buffers](https://github.com/protocolbuffers/protobuf) (BSD-3-Clause) and
[Abseil](https://github.com/abseil/abseil-cpp) (Apache-2.0).
