# Legacy profile fixtures

`make-savedata.c` writes Tox profiles exactly the way aTox 0.8.0 (c-toxcore 0.2.20) stores them.
The output lives in `domain/src/test/resources/savedata/toxcore-0.2.20/`:

| File | Content |
|---|---|
| `plain.tox` | `tox_get_savedata()` of a profile with name, status message, status `AWAY`, a fixed nospam and two friends |
| `encrypted.tox` | the same bytes, encrypted like aTox does it: `tox_pass_key_derive_with_salt` (random salt) + `tox_pass_key_encrypt` |
| `expected.properties` | what a compatible loader has to read back: public key, address, nospam, name, status message, status, friends, passphrase |

The identity is a throwaway test identity created for these fixtures. Its secret key is in `plain.tox`;
never use it for anything else.

## Regenerating

The generator refuses to run against anything but c-toxcore 0.2.20. The committed fixtures were made
from the aTox native sources (`_git/toxcore` at v0.2.20) and the host libsodium 1.0.20 that
`scripts/build-host` installs into `_install/host`:

```sh
PKG_CONFIG_LIBDIR=$PWD/_install/host/lib/pkgconfig \
cmake -S _git/toxcore -B /tmp/toxcore-0.2.20 -G Ninja -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_INSTALL_PREFIX=/tmp/toxcore-0.2.20/prefix -DENABLE_STATIC=ON -DENABLE_SHARED=OFF \
  -DBOOTSTRAP_DAEMON=OFF -DDHT_BOOTSTRAP=OFF -DUNITTEST=OFF -DAUTOTEST=OFF -DBUILD_TOXAV=OFF \
  -DEXPERIMENTAL_API=ON
cmake --build /tmp/toxcore-0.2.20 && cmake --install /tmp/toxcore-0.2.20
cc -o /tmp/make-savedata scripts/fixtures/legacy-savedata/make-savedata.c \
  -I/tmp/toxcore-0.2.20/prefix/include -I_install/host/include \
  /tmp/toxcore-0.2.20/prefix/lib/libtoxcore.a _install/host/lib/libsodium.a -lpthread -lm
/tmp/make-savedata domain/src/test/resources/savedata/toxcore-0.2.20
```

The loader test that checks these fixtures against the new bindings is
`docs/modernization/evidence/LegacySavedataCompatTest.kt` until the bindings are part of the build.

Every run creates a new identity, so the three files must always be committed together.
