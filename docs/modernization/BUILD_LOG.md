# Build- und Testprotokoll

Alle Angaben stammen aus tatsächlich ausgeführten Läufen in der Cloud-Umgebung „atox-modern“
(Linux x86_64, 4 Kerne, 15 GB RAM, **ohne IPv6, ohne DNS ins Internet, ohne KVM**). Datum: 2026-12-06.

Legende: **gebaut** = Kompilierung/Packaging erfolgreich · **getestet** = automatisierte Tests liefen grün ·
**nicht ausgeführt** = bewusst ausgelassen, mit Grund.

## 1. Voraussetzungen (ermittelt)

| Komponente | Version | Hinweis |
|---|---|---|
| JDK | 17 (Gradle/AGP), **8 (sbt 0.13 für den alten tox4j)** | Mit JDK 17 scheitert `jvm-sbt-plugins`: Scala 2.10 kann JDK-17-Klassen nicht lesen („class file java/lang/String.class is broken“) |
| Android SDK | platforms 35, build-tools 36.1.0, platform-tools | |
| Android NDK | 29.0.14206865 | wie in der aTox-CI |
| Host-Werkzeuge | cmake, clang, autoconf, automake, libtool, pkg-config, yasm | |
| sbt-Launcher | 1.11.5 (`sbt-launch` von Maven Central) | |

Benötigte Hosts zusätzlich zu Maven Central / Google Maven / Gradle Plugin Portal / GitHub (git):
`dl.google.com`, `repo.scala-sbt.org`, `repo.typesafe.com`, **`scala.jfrog.io`** (Weiterleitungsziel von
repo.scala-sbt.org).

Der Netzwerk-Proxy der Umgebung beantwortet Lastspitzen sporadisch mit **HTTP 429**. sbt 0.13 (Ivy) wertet das
als „module not found“; Gradle bricht ab. Abhilfe, die hier funktioniert hat:

```sh
export GRADLE_OPTS="-Dorg.gradle.internal.repository.max.retries=12 -Dorg.gradle.internal.repository.initial.backoff=2000"
./gradlew --max-workers=2 ...
```

und für sbt schlicht erneutes Ausführen (der Ivy-Cache behält erfolgreiche Downloads).

## 2. Befunde zu den Build-Skripten des Originals

1. `scripts/dependencies.mk` führt `autoreconf -fi` **im gemeinsamen Quellverzeichnis** `_git/<lib>` aus und
   nutzt dieses Verzeichnis zugleich als Make-Voraussetzung. Jeder ABI-Build ändert damit die mtime und macht
   die Stamps aller anderen ABIs ungültig → jeder erneute `build-all` kompiliert alle ABIs neu.
2. `scripts/build-all` ist ein `sh`-Skript ohne `set -e`: Scheitert der Host-Build, laufen die Android-Builds
   trotzdem weiter und schlagen später fehl.
3. Die aTox-CI cached `~/.m2/repository/org/toktok` anhand eines Hashs über `scripts/**`. Solange sich die
   Skripte nicht ändern, wird der tox4j-Build in der CI **nicht ausgeführt**; Toolchain-Brüche (wie oben JDK 17)
   bleiben dadurch unbemerkt.

## 3. Baseline: unverändertes aTox (`master` @ `e99ba3be`)

| Schritt | Ergebnis |
|---|---|
| tox4j 0.2.3 + 4 Android-ABIs (Native + `publishM2`) | **gebaut** (nach den unter §1 genannten Anpassungen der Umgebung, Quelltext unverändert) |
| `./gradlew assembleDebug` | **gebaut** – `atox-debug.apk`, 37 523 713 Bytes |
| `./gradlew testDebugUnitTest` | **getestet** – 16/16 grün (core 4, domain 12) |
| `connectedCheck` (Instrumentation: DAO-, Migrations-, Tox-, UI-Tests) | **nicht ausgeführt** – kein Emulator möglich (kein `/dev/kvm`) |
| Bazel-Build | **nicht ausgeführt** – zweites Buildsystem, für die Modernisierung nicht relevant (siehe Roadmap E6) |

## 4. Phase B1: Absturzschutz Event-Dispatch (Branch `modernization/phase-a-b`)

| Schritt | Ergebnis |
|---|---|
| `./gradlew assembleDebug testDebugUnitTest` | **gebaut + getestet** – 24/24 grün (16 bestehende + 8 neue) |
| ktlint 1.7.1 auf geänderten Dateien | ohne Befund |
| `./gradlew build` (inkl. Release/R8, Lint) | **gebaut + getestet**, siehe §6 |
| Laufzeitverhalten auf Gerät/Emulator | **nicht ausgeführt** (kein Emulator) – die Korrektur ist nur per Unit-Test belegt |

## 5. Phase B2: neue Tox-Bindings auf dem Host

Quellen: `TokTok/jvm-toxcore-c` @ `7c6b9a6fffbdac95dbe803c53ff0986a06f63385`, c-toxcore **v0.2.25**
(`add0d93817cf76479aa84bfa323c9a96f1c22704`), libsodium 1.0.20-RELEASE, opus v1.4, libvpx v1.14.1,
protobuf v3.24.4 (Upstream-Vorgabe). Upstream klont c-toxcore und opus unversioniert; hier wurden die Versionen
gepinnt.

| Schritt | Ergebnis |
|---|---|
| Native Host-Bibliothek `libtox4j-c.so` gegen c-toxcore v0.2.25 | **gebaut** (4 979 080 Bytes) |
| Kotlin-Bibliothek (`./gradlew build`, Kotlin 2.3.21, Gradle 8.6) | **gebaut** |
| Testlauf 1 (Upstream-Tests unverändert) | 185 grün, 213 rot – Ursache durchgängig `ToxNewException: PORT_ALLOC`, weil die Tests `ipv6Enabled = true` nutzen und die Sandbox kein IPv6 hat |
| Testlauf 2 (Tests lokal auf `ipv6Enabled = false` gepatcht, Patch: [evidence/jvm-toxcore-c-tests-ipv4-only.patch](evidence/jvm-toxcore-c-tests-ipv4-only.patch)) | **397/398 grün** |

Einziger Fehlschlag: `ToxCoreTest.bootstrap_withCorrectHost_shouldSucceed` – benötigt DNS-Auflösung eines
öffentlichen Bootstrap-Knotens; die Sandbox hat keine DNS-Auflösung ins Internet (`getent hosts` liefert nichts).
Umgebungsbedingt, kein Binding-Fehler.

**Zwei-Instanzen-E2E** (`Tox4jIntegrationTest`, zwei Tox-Instanzen, Bootstrap über `127.0.0.1`, 10,6 s): grün für
Nachrichten, Custom Packets, Dateiübertragung, Dateiabbruch, Freundesinfo, Conferences, **NGC-Gruppen
(Einladung → Annahme → Gruppennachricht → Topic-Änderung)**, ToxAV und Persistenz.

| Testklasse | Tests | Fehlgeschlagen |
|---|---|---|
| ToxAvErrorPathTest | 14 | 0 |
| ToxAvLifecycleTest | 7 | 0 |
| AvValueClassTest | 2 | 0 |
| ToxAvEnumsTest | 2 | 0 |
| ToxCoreConferencePeerTest | 15 | 0 |
| ToxCoreConferenceTest | 14 | 0 |
| ToxCoreConstantsTest | 15 | 0 |
| ToxCoreErrorPathTest | 19 | 0 |
| ToxCoreFileMethodsTest | 4 | 0 |
| ToxCoreFriendPacketTest | 10 | 0 |
| ToxCoreFriendTest | 21 | 0 |
| ToxCoreGroupPeerAdminTest | 29 | 0 |
| ToxCoreGroupTest | 22 | 0 |
| ToxCoreIterateTest | 7 | 0 |
| ToxCoreLifecycleTest | 26 | 0 |
| ToxCoreSelfTest | 17 | 0 |
| ToxCoreTest | 3 | 1 |
| ToxByteArrayValueEqualityTest | 6 | 0 |
| ToxEnumsTest | 16 | 0 |
| ToxOptionsTest | 23 | 0 |
| ToxCryptoConcurrencyTest | 1 | 0 |
| ToxCryptoConstantsTest | 8 | 0 |
| ToxCryptoImplTest | 25 | 0 |
| Tox4jIntegrationTest | 1 | 0 |
| ToxAvEventDispatchTest | 15 | 0 |
| ToxCoreEventDispatchTest | 44 | 0 |
| ToxCryptoJniNullGuardTest | 3 | 0 |
| ToxJniEnumOrdinalsTest | 17 | 0 |
| ToxProtoEnumAlignmentTest | 12 | 0 |
| **Summe** | **398** | **1** |

Einordnung: Das belegt die Bindings **auf Linux x86_64**. Für Android (andere ABIs, Bionic, NDK-Toolchain) ist
damit noch nichts bewiesen – das ist Schritt B3.

## 6. Vollständiger Gradle-Build des Branches

`./gradlew --max-workers=2 build` (wie in der aTox-CI: Debug + Release, Unit-Tests, Lint): **BUILD SUCCESSFUL**
in 2 min 13 s.

- `atox-release-unsigned.apk` (R8 aktiv): 16 632 205 Bytes – unsigniert, da kein Release-Schlüssel existiert.
- Lint: 0 Fehler, 44 Warnungen (atox 42, core 1, domain 1). Die Warnungen wurden nicht einzeln bewertet.

## 7. Phase B3a: neue Bindings für Android (vier ABIs)

Skript: `scripts/native/build-tox4j-android.sh`, Versionen und Commit-Pins: `scripts/native/versions.env`
(jede Quelle muss exakt auf dem gepinnten Commit stehen, sonst bricht das Skript ab). Toolchain: NDK
29.0.14206865 mit dessen eigener CMake-Toolchain-Datei bzw. den NDK-Clang-Wrappern (API 21 = aktuelles
minSdk), `c++_static`. Abhängigkeiten werden pro ABI out-of-tree gebaut (der alte Make-Ablauf führte
`autoreconf` im gemeinsamen Quellbaum aus, siehe §4).

Gegenüber dem Upstream-Ablauf (`jvm-toxcore-c/scripts/android.mk`, NDK r21) geändert:

- `protobuf_generate()` braucht beim Cross-Kompilieren ein Host-`protoc`; das Skript baut es aus denselben
  gepinnten protobuf-Quellen (oder nimmt `HOST_PROTOC`) und prüft die Version (24.4).
- libvpx 1.14.1 mit `--disable-vp9`: toxav nutzt nur VP8 (`toxav/video.c`: `vpx_codec_vp8_cx/dx`), das
  Tox-Protokoll ist davon nicht berührt. armv7: `--disable-neon-asm` (wie bisher in aTox), die NEON-Intrinsics
  bleiben aktiv.
- libvpx-Patch neu gegen 1.14.1 erzeugt (`scripts/native/patches/libvpx-android.patch`); der x86_64-Hunk des
  alten Patches war in libvpx 1.14 unerreichbarer Code und entfällt.
- `-ffile-prefix-map`, damit keine absoluten Build-Pfade in den Bibliotheken landen.

| ABI | Ergebnis | Größe (gestrippt) | alt 0.2.20 (gestrippt) | LOAD-Ausrichtung | NEEDED | JNI-Funktionen (davon NGC) |
|---|---|---|---|---|---|---|
| arm64-v8a | **gebaut**, Prüfungen bestanden | 2 688 872 | 4 367 776 | 0x4000 (16 KB) | libm, liblog, libdl, libc | 121 (41) |
| armeabi-v7a | **gebaut**, Prüfungen bestanden | 2 137 464 | 3 930 620 | 0x1000 | libm, liblog, libdl, libc | 121 (41) |
| x86 | **gebaut**, Prüfungen bestanden | 3 185 412 | 5 124 976 | 0x1000 | libm, liblog, libdl, libc | 121 (41) |
| x86_64 | **gebaut**, Prüfungen bestanden | 3 007 824 | 4 758 536 | 0x4000 (16 KB) | libm, liblog, libdl, libc | 121 (41) |

Das Skript prüft jede Bibliothek mit `llvm-readelf`/`llvm-nm`: Zielarchitektur, keine Text-Relocations
(würde Android ablehnen), 16-KB-Ausrichtung für die 64-Bit-ABIs, exportierte NGC-Funktionen. Gelinkt wird mit
`-Wl,-z,defs`, nicht aufgelöste Symbole wären also schon ein Linkfehler. Die alten Bibliotheken exportieren
**keine** NGC-Funktion. Zusätzlich geprüft: keine absoluten Pfade (`/home/`, `/opt/android`) in den Binärdateien.

Zweiter Lauf für arm64-v8a ohne `HOST_PROTOC` (Skript baut `protoc` selbst, danach Neubau von libtox4j-c):
**bitidentisch** (SHA-256 `62156081…3e24f`). Das ist ein Teilnachweis der Reproduzierbarkeit (gleicher Pfad,
Abhängigkeiten nicht neu gebaut); ein Neubau in einem anderen Verzeichnis steht noch aus.

**Nicht verifiziert:** Laden und Ausführen auf einem Android-Gerät oder Emulator – in dieser Umgebung gibt es
weder KVM noch ein Gerät. Erst die Instrumentierungstests aus B3c/B4 belegen das.

## 8. Phase B3b: Kompatibilität bestehender Profile

Frage: Lädt ein von aTox 0.8.0 (c-toxcore 0.2.20) gespeichertes Profil mit den neuen Bindings (c-toxcore
0.2.25) mit derselben Identität?

- Generator `scripts/fixtures/legacy-savedata/make-savedata.c`, gelinkt gegen c-toxcore **0.2.20** (prüft die
  Version zur Laufzeit). Er schreibt ein Profil mit Name (inkl. Nicht-ASCII), Statusnachricht, Status AWAY,
  festem Nospam und zwei Freunden – unverschlüsselt und so verschlüsselt, wie aTox es tut
  (`tox_pass_key_derive_with_salt` + `tox_pass_key_encrypt`).
- Fixtures: `domain/src/test/resources/savedata/toxcore-0.2.20/` (Wegwerf-Identität, nur für Tests).
- Test: [evidence/LegacySavedataCompatTest.kt](evidence/LegacySavedataCompatTest.kt), ausgeführt in
  jvm-toxcore-c gegen die Host-Bibliothek aus §5.

| Test | Ergebnis |
|---|---|
| unverschlüsseltes Profil: Public Key, Tox-ID, Nospam, Name, Statusnachricht, Status, Freundesliste identisch | **getestet** |
| verschlüsseltes Profil: Entschlüsseln wie aTox (`getSalt` → `passKeyDeriveWithSalt` → `decrypt`) ergibt exakt `plain.tox`, Profil identisch | **getestet** |
| verschlüsseltes Profil ohne Passwort → `ToxNewException.LOAD_ENCRYPTED` (aTox fragt dann nach dem Passwort) | **getestet** |
| falsches Passwort → `ToxDecryptionException` | **getestet** |
| mit 0.2.25 neu gespeichertes Profil lädt wieder mit identischen Daten | **getestet** |

**6/6 grün** ([JUnit-Ergebnis](evidence/TEST-im.tox.tox4j.compat.LegacySavedataCompatTest.xml)). Nicht geprüft:
Rückweg (mit 0.2.25 gespeichertes Profil in aTox 0.8.0 laden) – für die Migration nicht nötig, aber relevant,
falls Nutzer zurückwechseln.
