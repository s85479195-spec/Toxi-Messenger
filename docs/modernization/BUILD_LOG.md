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
