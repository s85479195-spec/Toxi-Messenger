# Legacy profile fixtures

`make-savedata.c` writes Tox profiles exactly the way aTox 0.8.0 (c-toxcore 0.2.20), the app Toxi is derived from, stores them.
The output lives in `domain/src/test/resources/savedata/toxcore-0.2.20/`:

| File | Content |
|---|---|
| `plain.tox` | `tox_get_savedata()` of a profile with name, status message, status `AWAY`, a fixed nospam and two friends |
| `encrypted.tox` | the same bytes, encrypted like aTox did it (and Toxi still does): `tox_pass_key_derive_with_salt` (random salt) + `tox_pass_key_encrypt` |
| `expected.properties` | what a compatible loader has to read back: public key, address, nospam, name, status message, status, friends, passphrase |

The identity is a throwaway test identity created for these fixtures. Its secret key is in `plain.tox`;
never use it for anything else.

## Regenerating

The generator refuses to run against anything but c-toxcore 0.2.20, the version aTox 0.8.0 shipped,
built with libsodium 1.0.20. The committed fixtures were made from exactly those sources (at the time
with aTox's former build scripts). To regenerate them from the repository root, with `$fx` a scratch
directory:

```sh
fx=/tmp/legacy-savedata
git clone --depth 1 --branch 1.0.20-RELEASE https://github.com/jedisct1/libsodium "$fx/libsodium"
(cd "$fx/libsodium" && ./configure --prefix="$fx/prefix" --disable-shared --enable-static --with-pic &&
  make -j"$(nproc)" install)
git clone --depth 1 --branch v0.2.20 --recurse-submodules https://github.com/TokTok/c-toxcore "$fx/toxcore"
PKG_CONFIG_LIBDIR=$fx/prefix/lib/pkgconfig \
cmake -S "$fx/toxcore" -B "$fx/toxcore-build" -G Ninja -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_INSTALL_PREFIX="$fx/prefix" -DENABLE_STATIC=ON -DENABLE_SHARED=OFF \
  -DBOOTSTRAP_DAEMON=OFF -DDHT_BOOTSTRAP=OFF -DUNITTEST=OFF -DAUTOTEST=OFF -DBUILD_TOXAV=OFF \
  -DEXPERIMENTAL_API=ON
cmake --build "$fx/toxcore-build" && cmake --install "$fx/toxcore-build"
cc -o "$fx/make-savedata" scripts/fixtures/legacy-savedata/make-savedata.c -I"$fx/prefix/include" \
  "$fx/prefix/lib/libtoxcore.a" "$fx/prefix/lib/libsodium.a" -lpthread -lm
"$fx/make-savedata" domain/src/test/resources/savedata/toxcore-0.2.20
```

`domain/src/test/kotlin/tox/LegacyProfileTest.kt` loads these fixtures through Toxi's own loading
code (`ToxSaveTester`, `ToxWrapper`, `Tox`); the first check against the bare bindings is kept in
`docs/modernization/evidence/LegacySavedataCompatTest.kt`.

Every run creates a new identity, so the three files must always be committed together.
