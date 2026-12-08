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

Skript: `scripts/native/build-tox4j-android.sh` (seit B3c `scripts/native/build-tox4j.sh`, siehe §9),
Versionen und Commit-Pins: `scripts/native/versions.env`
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

## 9. Phase B3c: neue Bindings im App-Build

- Die Bindings kommen als Git-Submodul `third_party/jvm-toxcore-c` (Commit `7c6b9a6f`, vom Skript gegen
  `TOX4J_COMMIT` geprüft). Das neue Gradle-Modul `:tox4j` kompiliert daraus die Kotlin-/Java-Quellen und die
  protobuf-lite-Klassen und packt die von `scripts/native/build-tox4j.sh` gebauten Bibliotheken ein. Das
  Skript baut zusätzlich `host` (Linux x86_64) für JVM-Tests. `mavenLocal()` ist entfernt.
- `domain/tox` und die App sind auf die neue API portiert (Wertklassen, Anrufstatus als Bitmaske, PassKey als
  native Ressource mit `close()`). R8 behält Exception-Klassen, deren `Code`-Enums und JNI-Methoden, die der
  native Code per Name sucht.
- Bazel-Build und die alten make/sbt-Skripte sind entfernt (Roadmap E6). Die Anleitung zum Neuerzeugen der
  Altprofil-Fixtures baut c-toxcore 0.2.20 jetzt direkt aus den Upstream-Quellen; die Befehle wurden
  ausgeführt und erzeugen einen gültigen Profilsatz.
- CI: neuer Job `native` (vier ABIs + Host, Cache über `scripts/native/**`), Gradle-Jobs mit Submodul und
  heruntergeladenen Bibliotheken; unter Linux sind die nativen Tests Pflicht.

| Schritt | Ergebnis |
|---|---|
| `./gradlew build` (Debug + Release/R8, Unit-Tests, Lint) | **gebaut + getestet** |
| Unit-Tests | **34/34 grün** (core 4, domain 30) |
| davon `LegacyProfileTest`: 0.2.20-Profile (unverschlüsselt/verschlüsselt/falsches Passwort/ohne Passwort) über aTox' eigenen Ladecode (`ToxSaveTester`, `ToxWrapper`), Identität, Name, Status, Freunde, Neuspeichern | **7/7 grün** |
| davon `ToxWrapperIntegrationTest`: zwei echte Tox-Instanzen über 127.0.0.1 – Freundschaftsanfrage, Annahme, Verbindung, normale und Aktions-Nachricht, Lesebestätigungen, Namensänderung, Kontakte nach Neuladen | **3/3 grün** (32 s) |
| `assembleDebug` | 15 573 539 Bytes (Baseline 37 523 713) |
| `assembleRelease` (unsigniert) | 8 269 042 Bytes (Baseline 16 632 205); R8-Mapping: 133 Exception-Klassen erhalten, keine umbenannt |
| Lint | 0 Fehler, 45 Warnungen |
| ktlint 1.7.1 (ohne `third_party/`; Kopien unter `docs/modernization/evidence/` ausgenommen) | ohne Befund |
| `connectedCheck` | **nicht ausgeführt** – kein Emulator (kein KVM) |

**Nicht verifiziert:** Start der App und Laden von `libtox4j-c.so` auf einem Gerät/Emulator.

## 10. T1: native Abhängigkeiten auf aktuelle Releases

Geprüft per `git ls-remote` gegen die Upstream-Repositories (2026-12-06):

| Quelle | vorher | jetzt | Bemerkung |
|---|---|---|---|
| c-toxcore | 0.2.25 | 0.2.25 | bereits aktuell |
| jvm-toxcore-c | `7c6b9a6f` | `7c6b9a6f` | = `master` |
| libsodium | 1.0.20 | **1.0.22** | |
| Opus | 1.4 | **1.6.1** | DRED/OSCE (ML-Modelle) bleiben aus (Upstream-Standard) |
| libvpx | 1.14.1 | **1.17.0** | Android-Patch neu erzeugt (Upstream behandelt jetzt einen Clang-Assembler selbst) |
| protobuf (C++) | 3.24.4 | **36.2** | Java-Seite ebenfalls 4.36.2 (`protobuf-javalite` + `protoc`) |
| Abseil | Submodul von protobuf | **20250512.1**, eigener Pin | protobuf ≥ 30 lädt Abseil sonst zur Konfigurationszeit aus dem Netz; jetzt fest gepinnt, Download abgeschaltet (`FETCHCONTENT_FULLY_DISCONNECTED`) |

Neubau aller fünf Ziele (frisches `build/native`, inkl. Host-`protoc` 36.2): **gebaut**, alle Prüfungen
bestanden, 13 min 07 s.

| Ziel | B3c (Submodul-Stand) | jetzt | LOAD-Ausrichtung | JNI (NGC) |
|---|---|---|---|---|
| arm64-v8a | 2 688 680 | 2 682 920 | 0x4000 | 121 (41) |
| armeabi-v7a | 2 137 272 | 2 120 728 | 0x1000 | 121 (41) |
| x86 | 3 185 156 | 3 177 212 | 0x1000 | 121 (41) |
| x86_64 | 3 007 632 | 2 996 160 | 0x4000 | 121 (41) |
| host | 4 453 712 | 4 759 336 | 0x1000 | 121 (41) |

Mit den neuen Bibliotheken: `./gradlew build` **gebaut + getestet**, 34/34 Unit-Tests grün (inkl. Altprofil- und
Zwei-Instanzen-Tests gegen die neue Host-Bibliothek). Nicht verifiziert: Lauf auf Gerät/Emulator.

Die Gradle-Abhängigkeiten (AndroidX, Room, Coroutines, Dagger, SDK 36) sind noch nicht aktualisiert; Lint meldet
dafür neuere Versionen. Room ≥ 2.8 setzt minSdk 23 voraus (Roadmap E5).

## 11. T2: Umbenennung in Toxi, neues Icon

- App-Name „Toxi“, `applicationId`/Namespace `im.toxi.app`, Module `im.toxi.core`/`im.toxi.domain`,
  Modulverzeichnis `atox/` → `app/`, `versionCode` 1 / `versionName` 0.1.0 (Roadmap E7). Alle sichtbaren
  Texte in allen Sprachen angepasst (Beugungsformen je Sprache von Hand). Hinweise auf aTox bleiben dort, wo sie
  Herkunft oder Lizenz belegen (Copyright-Zeilen, README „License and origin“, Altprofil-Fixtures).
- Icon aus der Vorlage des Nutzers (`branding/toxi-icon-variants.png`), erzeugt mit `branding/make_icons.py`
  (deterministisch): neun Varianten als adaptive Icons (API 26+, mit Monochrom-Ebene für API 33) und als
  Bitmap für ältere Geräte; Standard Cyan-Magenta. WebP verlustbehaftet q90: 140 Dateien, 610 882 Bytes
  (verlustfrei wären es 1,84 MB gewesen).

| Schritt | Ergebnis |
|---|---|
| `./gradlew build` | **gebaut + getestet**, 34/34 Unit-Tests grün |
| `assembleRelease` (unsigniert) | 8 858 402 Bytes (vorher 8 269 042; Zuwachs = Icons) |
| Lint | 0 Fehler, 65 Warnungen (24 `UnusedResources` = noch nicht angebundene Icon-Varianten, 17 `GradleDependency`, 7 `NewerVersionAvailable`) |

**Fehler im Repository gefunden und behoben:** Die geerbte `.gitattributes` erklärte mit `* text eol=lf`
jede nicht ausdrücklich ausgenommene Datei zu Text. Git hat dadurch im Commit `16a0c12e` CRLF-Bytefolgen in
12 WebP-Icons zu LF umgeschrieben; diese Dateien ließen sich danach nicht mehr dekodieren (geprüft mit Pillow:
„could not create decoder object“). Der Build war nicht betroffen, weil er die korrekten Dateien der
Arbeitskopie nutzte – ein frischer Clone hätte kaputte Icons gebaut. Commit `7a5e4900` erklärt alle binären
Formate (WebP, GIF, ICO, Keystore, `.so`, ZIP, Tox-Profile, Medien/Dokumente) zu `binary` und stellt die
12 Dateien wieder her. Prüfung danach: Für **jede** versionierte Datei ist der Blob gleich
`git hash-object --no-filters` der Arbeitskopie; alle 140 Icons dekodieren. Die beiden `.tox`-Fixtures und der
Debug-Keystore waren nicht beschädigt (enthielten kein CRLF).

### 11.1 Akzentfarbe und App-Symbol wählbar

- Neun Akzentfarben als Theme-Overlays (`ThemeOverlay.Toxi.Accent.*`), angewendet in `MainActivity` vor
  `super.onCreate`. Tag-Werte sind die Neonfarben der Vorlage, Richtung Schwarz abgedunkelt bis mindestens 4,5:1
  auf Weiß; Nacht-Werte sind die gemessenen Neonfarben (Violett/Rot leicht aufgehellt für 4,5:1 auf der dunklen
  Kartenfarbe). Text auf Akzent: Weiß bei Tag, Schwarz bei Nacht (jeweils ≥ 4,5:1).
- Neun Launcher-Einträge als `<activity-alias>`, genau einer aktiv; `Settings.appIcon` liest und schreibt deren
  Zustand über den `PackageManager` (erst den neuen aktivieren, dann die übrigen deaktivieren).
- Gestaltung: Leisten schwarz, Nachtfarben fast schwarz, Karten eigene Fläche; gesendete Nachrichten, Senden-Knopf,
  Ungelesen-Punkt usw. in der Akzentfarbe; Proxy-Warnung in eigener Warnfarbe statt Akzent. Profil-Erstellung mit
  Logo (Variante der Akzentfarbe) und Akzent-Knopf. **Dunkel ist Standard** für neue Installationen.
- Nachtmodus wird jetzt in `App.onCreate` gesetzt statt nach `super.onCreate` der Activity: vorher wurde die erste
  Activity bei jedem Kaltstart, dessen Modus vom System abwich, einmal neu erzeugt (sichtbares Flackern).

Neue JVM-Tests mit Robolectric 4.18.1 (nur Test-Abhängigkeit, nicht in der APK):

| Test | prüft | Ergebnis |
|---|---|---|
| `ToxiVariantTest` (8) | Schlüssel eindeutig/Fallback, Overlays setzen Primär-/Akzentfarbe, Kontrast ≥ 4,5:1 für alle 9 Varianten bei Tag und Nacht, nach Installation genau ein Launcher-Eintrag, Umschalten durch alle 9 Varianten lässt genau den gewählten übrig (Icon-Ressource geprüft) | **8/8 grün** |
| `AppearanceTest` (5) | echte `MainActivity` mit Dagger, Navigation, Room: Erststart dunkel + Cyan-Magenta auf Profil-Erstellung; heller Modus; Akzent im Einstellungs-Spinner wählen → Activity neu erzeugt, Farbe gewechselt, bleibt auf Einstellungen; App-Symbol wählen → genau `LauncherViolet` aktiv, Akzent unverändert; alle 9 Akzente anwendbar | **5/5 grün** |

Die Bildschirme werden dabei mit Robolectrics nativer Grafik gerendert (`app/build/outputs/screenshots`), drei
davon verkleinert unter `docs/modernization/evidence/t2/`. Das ist die echte Android-Zeichenlogik, aber kein Gerät:
Schriften und Darstellung können auf Geräten abweichen.

| Schritt | Ergebnis |
|---|---|
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 47/47 Unit-Tests (app 13, core 4, domain 30) |
| `assembleRelease` (unsigniert) | 8 870 666 Bytes; Manifest der Release-APK geprüft: 9 Aliase, nur `LauncherCyanMagenta` aktiv, Ziel `im.toxi.app.MainActivity` |
| Lint | 0 Fehler, 41 Warnungen (die 24 `UnusedResources` der Icon-Varianten sind weg) |

Umgebungshinweis: Maven Central begrenzt Downloads großer Robolectric-Dateien pro IP. Hier wurde
`nativeruntime-dist-compat-1.0.20.jar` einmal per curl geladen (SHA-1 gegen Central geprüft) und über ein lokales
Gradle-Init-Skript außerhalb des Repositories bereitgestellt. CI cacht dafür jetzt `~/.m2/repository/org/robolectric`.

**Nicht verifiziert:** Verhalten echter Launcher beim Umschalten des Symbols (Verzögerung, entfernte
Startbildschirm-Verknüpfungen – die App weist darauf hin), Darstellung auf Geräten, CI unter macOS/Windows mit
Robolectric-Nativgrafik.

## 12. T1 (Gradle-Seite): Werkzeuge, SDK und AndroidX aktualisiert

| Bereich | vorher | jetzt |
|---|---|---|
| Gradle | 9.4.0 | 9.9.3 (Prüfsumme der Distribution gegen gradle.org/release-checksums geprüft) |
| Android Gradle Plugin | 9.0.1 | 9.5.3 (eingebautes Kotlin, Kotlin Gradle Plugin 2.2.10) |
| KSP | 2.3.6 | 2.3.15 |
| Java-Toolchain (Build und CI) | 17 | 21 (Robolectric braucht für SDK 36 Java 21) |
| minSdk / compileSdk / targetSdk | 21 / 35 / 35 | **24** / 37 / 36 (Roadmap E5) |
| AndroidX | activity 1.10.1, appcompat 1.7.1, constraintlayout 2.2.1, core-ktx 1.16.0, fragment 1.8.9, lifecycle 2.9.3, navigation 2.9.4, room 2.7.2 | activity 1.13.0, appcompat 1.8.0, constraintlayout 2.2.2, core-ktx 1.19.1, fragment 1.9.1, lifecycle 2.11.1, navigation 2.10.2, room 2.8.5 |
| Sonstiges | coroutines 1.10.2, material 1.13.0, protobuf-Plugin 0.10.0 | coroutines 1.11.0, material 1.14.0, protobuf-Plugin 0.10.1 |

Begründungen und Folgen:
- **compileSdk 37, targetSdk 36:** core-ktx 1.19 setzt compileSdk 37 voraus. Das Zielverhalten bleibt bei 36,
  weil die Verhaltensänderungen von Android 17 nur auf einem Gerät geprüft werden können (Lint-Hinweis
  `OldTargetApi` bleibt bewusst stehen).
- **minSdk 24:** Navigation 2.10 und Compose Material 3 1.5 setzen API 24 voraus. Toxi läuft damit nicht mehr auf
  Android 5.x/6.x. Sieben dadurch tote Versionsabfragen wurden entfernt (`PendingIntentCompat`, Benachrichtigungen,
  Anrufdauer im Chat, Passwortdialog); ihr Verhalten ab API 24 ist unverändert.
- **Native Bibliotheken bleiben komprimiert** (`jniLibs.useLegacyPackaging = true`): Ab minSdk 23 legt AGP sie
  sonst unkomprimiert ab. Bei einer APK mit vier ABIs wuchs die Release-APK dadurch von 8,9 auf 15,2 MB – gemessen,
  danach zurückgestellt.
- `settings.gradle.kts`: Google-Repository zuerst für AGP (das Plugin-Portal leitet sonst auf Maven Central um, das
  hier wiederholt mit 429 antwortete). `./gradlew clean` löscht `build/native` nicht mehr – das hatte die
  13 Minuten dauernden nativen Bibliotheken gelöscht.
- Dagger bleibt 2.55 (2.56+ scheitert zur Laufzeit, bekannter Fehler im Projekt).

| Schritt | Ergebnis |
|---|---|
| Native Bibliotheken | nach dem versehentlichen `clean` neu gebaut: 4 ABIs + Host, Größen und JNI-Funktionen identisch mit §10 |
| `./gradlew build --no-build-cache --rerun-tasks` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 47/47 Unit-Tests (app 13, core 4, domain 30) |
| `assembleRelease` (unsigniert) | 9 065 422 Bytes (vorher 8 870 666) |
| Lint (app) | 0 Fehler, 19 Warnungen (vorher 41; `GradleDependency` erledigt, übrig u. a. 3 `NewerVersionAvailable`: Dagger gesperrt, Picasso 2.71828 ist ein älterer Versionsname) |
| Kotlin-Compiler | 40 Warnungen (Debug + Release), davon 24 neue Veraltungshinweise auf `bundleOf` aus core-ktx 1.19 – offen |

**Nicht verifiziert:** Lauf auf Gerät/Emulator (insbesondere Benachrichtigungen mit Antworten), CI unter macOS/Windows mit Java 21.

## 13. C1: Designsystem „Neon Noir“ in Compose

- **Compose eingeführt** (Roadmap E2): BOM 2026.12.00 (ui/foundation 1.13.1, material3 1.5.0), Compose-Compiler-Plugin
  2.2.10 (muss zur Kotlin-Version von AGP passen; Lint meldet 2.5.0 als verfügbar – das wäre ein eigener
  Kotlin-Schritt). **compileSdk 37.0 → 37.2**, weil Compose 1.13 mindestens 37.1 verlangt; 37.2 ist die neueste
  stabile Plattform. targetSdk bleibt 36.
- **Schriften** mitgeliefert statt nachgeladen (keine Netzwerkanfrage): Inter 4.001 (4 Schnitte) und Space
  Grotesk 2.000 (2 Schnitte), SIL OFL 1.1. `branding/make_fonts.py` prüft die SHA-256 der Quellen, schneidet feste
  Schnitte aus den variablen Schriften und beschränkt sie auf Latein, Griechisch, Kyrillisch; zwei Läufe ergeben
  bitgleiche Dateien. 384 104 Bytes roh, 190 525 Bytes in der APK. Lizenztexte und Herkunft: `third_party/fonts/`.
- **Tokens** (`ui/theme`): Farben aus denselben Ressourcen wie die XML-Ansichten (beide Welten bleiben gleich),
  Schrift, Abstände (4-dp-Raster), Radien, Bewegung; „Animationen aus“ des Systems wird beachtet.
- **Bausteine** (`ui/design`): Knöpfe (primär mit Ladezustand, sekundär, leise), Textfeld, Passwortfeld,
  Avatar mit Status, Nachrichtenblase mit Gruppierung und Zustelltext, Abschnitt/Zeile, leerer Zustand,
  Lade-Platzhalter, Logo und Marken-Verlauf.

| Test (`DesignSystemTest`, 10) | prüft |
|---|---|
| Initialen, Avatarfarbe | bis zu zwei Initialen (auch Emoji/Umlaute); Farbe hängt nur vom Schlüssel ab; Weiß auf jeder Avatarfarbe ≥ 4,5:1 |
| Blasen | enge Ecke nur auf der Seite des Absenders, je Position in der Gruppe |
| Knöpfe | Aktion löst genau einmal aus; im Ladezustand nicht drückbar |
| Zustellung/Status | „09:42 · Delivered“ bzw. „Sending…“ als Text; eingehende Nachrichten ohne Zustelltext; Status in der Vorlesebeschreibung |
| Passwortfeld | als Passwort gekennzeichnet, kein Kopieren/Ausschneiden |
| Katalog dunkel, hell, Violett | alle Bausteine werden mit Robolectrics nativer Grafik gerendert (`docs/modernization/evidence/c1/`) |

Beim Ansehen der gerenderten Bilder gefunden und behoben: Avatarfarben der ersten Fassung hatten mit weißer
Schrift nur 1,7–4,1:1 (jetzt ≥ 5,1:1, per Test abgesichert); der Knopf im Ladezustand sah deaktiviert aus;
die Launcher-Icons (adaptive Icons) lassen sich nicht mit `painterResource` laden; Text außerhalb einer `Surface`
bekam Schwarz statt der Themenfarbe.

| Schritt | Ergebnis |
|---|---|
| `./gradlew build --no-build-cache --rerun-tasks` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 57/57 Unit-Tests (app 23, core 4, domain 30) |
| `assembleRelease` (unsigniert) | 9 690 984 Bytes (vorher 9 065 422) |
| Lint (app) | 0 Fehler, 20 Warnungen (neu: Hinweis auf Compose-Plugin 2.5.0) |
| ktlint | sauber; Composable-Funktionen dürfen groß geschrieben werden (`.editorconfig`) |

**Offen / nicht verifiziert:** Noch kein Bildschirm nutzt das Designsystem – R8 entfernt den ungenutzten
Compose-Code deshalb fast vollständig, die APK wächst erst mit den Bildschirmen (C2 ff.). Dialoge, Sheets und
Haptik sind noch nicht gebaut; sie entstehen mit dem ersten Bildschirm, der sie braucht. Darstellung der Schriften,
Animationen und TalkBack auf einem echten Gerät sind nicht geprüft.

## 14. C2 (Teil 1): Erststart-Bildschirm in Compose

Der Bildschirm „Profil erstellen / importieren“ ist der erste auf dem Designsystem (Commit `bd9d6995`). Das
Fragment bleibt und hält eine `ComposeView`; Navigation, ViewModel-Fabrik und Dagger sind unverändert. Neue
gemeinsame Teile: `composeScreen { }` für Fragmente, `ToxiScaffold` (Kopfzeile, Systemleisten-Abstände),
`ToxiDialog`, `maxUtf8Bytes()` für die Längengrenzen von Tox.

Was sich für Nutzer ändert:
- kurze, zutreffende Einleitung: keine Telefonnummer, keine E-Mail, kein Konto – das Profil ist ein Schlüssel
  auf diesem Gerät;
- sichtbarer Ladezustand, solange Tox startet; Importfehler stehen auf dem Bildschirm (live vorgelesen) statt
  als Toast; ein falsches Passwort beim Import kann erneut eingegeben werden, ohne die Datei neu zu wählen;
- der Zustand liegt im ViewModel und übersteht Drehen; „Erstellen“ blockiert den Hauptthread nicht mehr
  (`runBlocking` entfernt);
- der Name ist auf 128 **Bytes** begrenzt (die Einheit des Protokolls); das alte Feld zählte Zeichen und ließ
  mit Umlauten oder Emoji zu lange Namen zu;
- der Zurück-Pfeil wird in Rechts-nach-links-Sprachen gespiegelt.

Nebenbefund: Die Unit-Tests der App bekommen jetzt die native Host-Bibliothek (`java.library.path`). Die
Proxy-Prüfung des Einstellungsbildschirms lädt sie; der `UnsatisfiedLinkError` erschien sonst als Fehler im
jeweils nächsten Compose-Test.

| Test (`CreateProfileScreenTest`, 8) | prüft |
|---|---|
| Name | wird getrimmt übergeben; Grenze 128 Bytes auch bei Mehrbyte-Zeichen (64 × „é“) |
| Laden | während des Starts sind Name, „Erstellen“ und „Importieren“ gesperrt, nichts wird ausgelöst |
| Import | öffnet die Dateiauswahl genau einmal, Fehlertext auf dem Bildschirm; Passwortdialog bei verschlüsseltem Profil, „OK“ erst mit Eingabe, falsches Passwort wird gemeldet, Abbrechen schließt |
| Darstellung | dunkel, hell, Entsperrdialog gerendert; kleiner Bildschirm (320×480 dp) mit Schriftgröße 200 %: beide Knöpfe vorhanden |

| Schritt | Ergebnis |
|---|---|
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 65/65 Unit-Tests (app 31, core 4, domain 30) |
| `assembleRelease` (unsigniert) | 10 525 360 Bytes (vorher 9 690 984) – Compose wird jetzt genutzt und von R8 nicht mehr entfernt |
| Lint (app) | 0 Fehler, 20 Warnungen |
| ktlint | sauber |

Bilder: `docs/modernization/evidence/c2/`.

**Nicht verifiziert:** Erstellen und Importieren gegen eine echte Tox-Instanz sind durch JVM-Tests nicht
abgedeckt; nichts wurde auf einem Gerät oder Emulator ausgeführt (TalkBack, Tastatur, Systemleisten).

## 15. Asset-Pack des Product Owners, Designsystem v2

Anlass: Asset-Pack und zwei Konzept-Boards des Product Owners mit der Vorgabe „Icons usw. ohne Hintergrund“.
Pack und Board 2 liegen unverändert (byte-gleich geprüft) unter `branding/asset-pack/` und
`branding/inspiration/`. Vier Arbeitspakete wurden in getrennten Arbeitskopien gebaut, jeweils von einem
unabhängigen Prüfer nachgerechnet und angesehen (alle ohne blockierende Befunde) und dann zusammengeführt.

| Paket | Inhalt |
|---|---|
| Farben und Bausteine (`ui/theme`, `ui/design`) | Nachtfarben aus `colors.json`; je Variante eine **Füllfarbe mit Inhaltsfarbe** und ein getrennter, lesbarer **Textakzent** (Standard: Füllung `#A020F0` unter Weiß, Akzent `#BB5FF4` nachts / `#961EE2` tags, Cyan als Zweitakzent). Bausteine nach Board 2: Primär-, Sekundär-, Ghost- und leiser Knopf, Icon-Knöpfe, Schalter, Checkbox, Radio, Zähler- und Textplaketten, Verlaufs-Fortschritt, Lade-Ring, Status mit eigener Form je Zustand, Avatar-Ring, Tipp-Anzeige (Tox liefert sie: `Contact.typing`), Datumstrenner, Suchfeld, Banner, Schalter-/Auswahlzeilen, Snackbar, Bottom-Sheet, Haptik. XML: neue Attribute `toxiFill`/`toxiOnFill` in allen neun Overlays, `toxiOnAccent` entfällt. |
| Markenzeichen (`branding/make_icons.py`) | Die neun Varianten als echte Alpha-Ausschnitte (`drawable-nodpi/brand_<variante>.webp`, zusammen 509 996 Bytes): Augen bleiben deckend, der fleckige Glow der Vorlage entfällt, eine 3 px dunkle Kontur hält den weißen Schriftzug auf hellem Grund sichtbar. In der App (`BrandMark`, Auswahl in den Einstellungen, Anruf) keine Kachel mehr. Launcher: transparenter Vordergrund, Hintergrund Nachtfarbe mit Glow in der Variantenfarbe statt schwarzer Fläche (ab Android 8 verlangt das System eine deckende Hintergrundebene); Android 7 quadratisch als freier Ausschnitt. |
| Linien-Icons (`branding/make_ui_icons.py`) | 68 Icons aus **Lucide 1.88.0** (ISC, Teile Feather/MIT), Quellen unverändert unter `branding/ui-icons/lucide/`, Lizenz wörtlich unter `third_party/lucide/`. Vektor-Drawables `ic_tx_*` (24 dp, nur Kontur, Strichstärke 1,8, kein Hintergrund), Zugriff über `ToxiIcons`. Jedes Rendering wurde mit dem der Quelle verglichen (größte mittlere Abweichung 0,11 %). |
| Maskottchen (`branding/make_mascots.py`, `Baghead.kt`) | 19 Rasterausschnitte aus Board 1 (11 Sticker, 5 Illustrationen, 3 Logos; 411 660 Bytes) und ein **in Code gezeichneter Baghead** mit sechs Ausdrücken, der in jeder Größe scharf bleibt und die Farben der Variante übernimmt. |

Befunde und bewusste Abweichungen:
- Die alte Farbfassung fiel beim Nachrechnen durch: Akzentschrift am Tag in allen Varianten 3,6–4,4:1, Statusfarben
  der XML-Ansichten teils unter 3:1. Die neuen Werte sind für alle neun Varianten, Tag und Nacht, per Test belegt.
- **Die 16 SVG-Icons des Packs werden nicht verwendet:** Herkunft nicht belegbar (weder mit Lucide noch mit Feather
  identisch), vier fehlerhaft. Übernommen wurden nur Strichstärke und runde Enden.
- Die Rasterausschnitte des Packs selbst waren nicht brauchbar (Halo, Reste von Nachbargrafiken); alles ist neu aus
  Board 1 geschnitten. Von Board 2 wurde kein Raster übernommen (Motive nur etwa 100 px auf Verlauf mit Glow);
  Fehler- und Erfolgszustand deckt der gezeichnete Baghead ab. Sticker „sleepy“ fehlt (Lücke in der Tüte auf Weiß).
- Rastergrafiken sind klein: Sticker bis 56–70 dp, Illustrationen bis 69–94 dp, Markenzeichen bis 120 dp.

| Schritt (Stand `d8d04d34`) | Ergebnis |
|---|---|
| `./gradlew build --no-build-cache --rerun-tasks` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 125/125 Unit-Tests (app 91, core 4, domain 30) |
| `assembleRelease` (unsigniert) | 11 991 371 Bytes (vorher 10 525 360) |
| Lint (app) | 0 Fehler, 20 Warnungen |
| ktlint | sauber |

Bilder (verkleinert): `docs/modernization/evidence/c1b/`.

**Offen / nicht verifiziert:** Kein Lauf auf Gerät oder Emulator (Launcher-Masken, Haptik, Wischen am
Bottom-Sheet, TalkBack). Die alten XML-Bildschirme zeigen Schalter und Sende-Icon vorerst im helleren Textakzent;
Status- und Teilen-Dialog zeigen immer das Standard-Lila. Der Lucide-Hinweis liegt im Repository, wird in der App
aber noch nicht angezeigt (T8, vor einer Veröffentlichung nötig). `make_icons.py` und `make_mascots.py` brauchen
Pillow und numpy; bytegleiche Ausgabe nur mit den im Skript genannten Versionen. Ein helles Rendering des
XML-Einstellungsbildschirms fehlt. In der Variantenauswahl (32 dp) ist der Schriftzug des Markenzeichens kaum lesbar.

## 16. C2–C5 (Teil 2): alle Bildschirme in Compose, unabhängige Prüfung

Alle Bildschirme der App laufen jetzt in Compose auf dem Designsystem: Startseite mit Seitenleiste, Entsperren und
Teilen-Auswahl, Freundschaftsanfrage, Kontakt hinzufügen, eigenes Profil, Kontaktprofil, Einstellungen, Chat und
Anruf. Navigation (`nav_graph`), ViewModels und Dagger sind geblieben; jedes Fragment trägt eine `ComposeView`. Als
XML-Layout existiert nur noch `activity_main.xml` (der Navigations-Host). Umfang war die Übernahme **aller
bisherigen Funktionen**, keine neuen; was neu dazukommt, steht in der ROADMAP unter C3–C5 als offen.

Der Anruf-Bildschirm zeigt nur, was die App weiß: Kontakt, ob das eigene Mikrofon gesendet wird, Lautsprecher. Kein
„klingelt“, „verbunden“ oder Timer, weil toxav dem Client hier nicht meldet, dass die Gegenseite abgenommen hat.

**Unabhängige Prüfung.** Zwei Prüfer, die den Code nicht geschrieben hatten, haben die vier Pakete gegen den alten
Stand (`d8d04d34`) gelesen (nichts ausgeführt). Ergebnis: 3 blockierend, 22 „sollte behoben werden“, 25 Kleinigkeiten.

| Befund | Herkunft | Stand |
|---|---|---|
| Absturz bei „Kontakt löschen“ im Kontaktprofil | neu durch die Migration | **behoben**, Test |
| Absturz bei Annehmen/Ablehnen auf der Anfrage-Detailseite | seit dem Room-Upgrade (`a2b0e9d0`) | **behoben**, Test |
| Absturz bei `tox:`-Link für einen Nicht-Kontakt | seit dem Room-Upgrade | **behoben**, Test |
| Passwort-Hinweis „Profil wird verschlüsselt gespeichert“ (verschlüsselt ist nur die Tox-Profildatei) | neu | **behoben**: Texte nennen die Profildatei und sagen, dass Nachrichten und Dateien nicht verschlüsselt sind |
| „Gespeichert“ nach NoSpam-Änderung ohne Schreiben des Profils | alt | **behoben**, Test |
| Bedienelemente aktiv während Tox neu startet; Banner außerhalb des Sichtbereichs | neu | **behoben**, Tests |
| Teilen-Auswahl ohne Schlüssel-Fingerabdruck | neu | **behoben**, Test |
| Doppeltes Annehmen einer Anfrage | neu | **behoben**, Test |
| Entsperren meldet jeden Fehler als falsches Passwort | alt | **behoben**: nur fehlgeschlagene Entschlüsselung heißt so |
| Kontakt hinzufügen blockiert den Haupt-Thread, Fehler ungefangen | alt | **behoben** (ViewModel-Pfad ohne Test) |
| Löschen einer Übertragung ohne Datensatz stürzt ab; gelöschter Entwurf kehrt zurück; Bildvorschau wird bei jedem Scrollen neu dekodiert | alt / alt / neu | **behoben**, Tests |
| `startSendingAudio` wirft nach Anrufende (`ClassCastException`) | alt | **behoben** (ohne Test) |

Gemeinsame Ursache der drei Abstürze: Die von Room 2.8 erzeugten Einzelzeilen-Abfragen (`Flow<Contact>` usw.) werfen
bei fehlender Zeile. Alle vier betroffenen Abfragen sind jetzt nullbar, alle Aufrufer behandeln `null`;
`SingleRowQueryTest` schlug vorher in 5 von 5 Fällen mit genau dieser Ausnahme fehl.

Aufgeräumt: `BaseFragment`, `AvatarImageView`, 22 von Lint als ungenutzt gemeldete Ressourcen (alle Sprachen).

| Schritt (Stand `b2fbfba9`) | Ergebnis |
|---|---|
| `./gradlew build --no-build-cache --rerun-tasks` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 325/325 Unit-Tests (app 290, core 4, domain 31) |
| `assembleRelease` (unsigniert) | 12 205 214 Bytes |
| Lint (app) | 0 Fehler, 13 Warnungen, keine ungenutzten Ressourcen |
| ktlint | sauber |

Bilder (verkleinert, Robolectric-Render): `docs/modernization/evidence/c2-c5/`.

**Offen / nicht verifiziert:**
- Kein Lauf auf Gerät oder Emulator. Die Tests treiben die Composables, ViewModels und die Datenbank; die
  **Fragment-Verdrahtung** (Navigation, Intents, Berechtigungen, Lebenszyklus) ist nur kompiliert und gegengelesen.
- Ob die Seitenleiste nach der Rückkehr aus Profil/Einstellungen wieder aufklappt, ist aus dem Code nicht zu belegen.
- Tox-Neustart aus den Einstellungen: Warten ohne Zeitlimit; `Tox.stop()` setzt `started = false`, bevor gespeichert
  und geschlossen ist, ein Neustart kann also zu früh beginnen (alt).
- Chat ohne Paging (wie zuvor die ListView). `contactAdded` nutzt weiter `runBlocking` auf dem Haupt-Thread.
- Proxy-Fehler erscheinen auf der Startseite nur als Toast.
- Neue Texte gibt es nur auf Englisch und Deutsch; die übrigen Sprachen zeigen dort Englisch.
- Nicht behobene Kleinigkeiten der Prüfung (u. a. Chat-Blase lokal statt gemeinsamer `MessageBubble`).

## 17. T3: Nachrichtendatenbank verschlüsselt (SQLCipher, Schlüssel im Android Keystore)

Die Room-Datenbank (Kontakte, Nachrichten, Freundschaftsanfragen, Dateiübertragungen, eigenes Profil) wird auf dem
Gerät verschlüsselt gespeichert. Verschlüsselt wird mit **SQLCipher for Android 4.21.0**
(`net.zetetic:sqlcipher-android`, Community-Edition, über dessen `SupportOpenHelperFactory`); eigene Kryptografie
gibt es nicht. Die Tox-Profildatei ist **nicht** Teil dieses Schritts (siehe „Entscheidungen“).

**Schlüssel.** 32 Zufallsbytes aus `SecureRandom`. Auf dem Datenträger liegt der Schlüssel nur eingepackt
(AES-256-GCM der Plattform, Format: Version, Nonce-Länge, 12-Byte-Nonce, Chiffrat + 128-Bit-Tag) in
`no_backup/core_db.key`. Der einpackende Schlüssel liegt nicht exportierbar im Android Keystore (StrongBox, wo das
Gerät eine meldet **und sie einen Schlüssel liefert, der sich benutzen lässt**; sonst die Standard-Implementierung –
auf den meisten Geräten ein TEE, auf Geräten ohne Hardware-Keystore Software, deren Schlüsseldatei ein vollständiges
Abbild des Geräts enthält). SQLCipher erhält den Schlüssel in der dokumentierten
Rohschlüssel-Form `x'<64 Hex>'`, also ohne Passwort-Ableitung; alle Cipher-Einstellungen bleiben SQLCipher-Standard.
Die Rohbytes werden nach Gebrauch überschrieben; SQLCipher selbst behält seine Kopie, solange die Datenbank offen ist.

**Was der Schlüssel schützt – und was nicht.** Der Keystore-Schlüssel verlangt **keine** Nutzer-Authentifizierung,
weil der Tox-Dienst die Datenbank nach einem Neustart und im Hintergrund öffnen muss. Geschützt ist damit, wer nur
an die Dateien kommt (Kopie des Speichers, Backup, anderes Gerät). **Nicht** geschützt ist, wer auf dem entsperrten
Gerät als diese App Code ausführen kann (Root, Debugger) – der kann den Keystore den Schlüssel auspacken lassen.
Empfangene Dateien und Avatare liegen weiter unverschlüsselt im App-Verzeichnis. Genau das steht seit der Prüfung
auch in den Einstellungen (Deutsch und Englisch): schützt die Datenbankdatei davor, aus einer Kopie des Speichers oder
einem Backup gelesen zu werden; Schlüssel im Schlüsselspeicher des Geräts, hardwaregestützt, sofern das Gerät das
unterstützt; kein Schutz vor jemandem, der das entsperrte Telefon benutzen kann, vor Schadsoftware, die als Toxi
läuft, und auf einem gerooteten Gerät.

**Umstellung bestehender Installationen** (`DatabaseEncryption`, vor dem ersten Öffnen der Datenbank):
verschlüsselte Kopie per `sqlcipher_export` nach `core_db_enc.tmp` → `fsync` → Vergleich mit dem Original
(`user_version`, Zahl der Schema-Objekte, Zeilenzahl jeder Tabelle; `PRAGMA cipher_integrity_check` ohne Befund und
`PRAGMA integrity_check` = `ok`; Kopie beginnt nicht mit „SQLite format 3“; kein Inhalt in `-wal`/`-journal` der
Kopie; Original unverändert) → SHA-256 jeder Klartext-Datei nach `core_db_enc.source` (`fsync`) → atomares `rename`
nach `core_db_enc` → `fsync` des Verzeichnisses → erst dann Löschen von `core_db` samt `-wal`/`-shm`/`-journal`.
Jeder Schritt ist wiederholbar. Das Original wird dabei über SQLite geöffnet (ein vorhandenes WAL wird eingespielt,
der Journal-Modus wechselt); „unangetastet“ heißt: kein Inhalt geht verloren, nicht: die Datei bleibt byte-gleich.

**Der Zustand auf dem Datenträger entscheidet.** Sobald `core_db_enc` Inhalt hat, ist sie die Datenbank: Das Ergebnis
ist dann „verschlüsselt“ oder „unlesbar“, nie „nicht verschlüsselt“, und die Klartext-Datenbank wird weder geöffnet
noch angeboten. Klartext-Dateien neben der verschlüsselten Datenbank werden nur gelöscht, wenn sie Byte für Byte die
sind, aus denen sie erzeugt wurde (Vergleich mit `core_db_enc.source`); alles andere bleibt liegen, wird nicht benutzt
und in den Einstellungen genannt. Ein normaler Start prüft nur, ob der Schlüssel passt (eine Seite), nicht mehr jede
Zeile jeder Tabelle.

**Entscheidungen**

| Thema | Entscheidung | Grund |
|---|---|---|
| Dateiname | Die verschlüsselte Datenbank heißt `core_db_enc` und ersetzt `core_db` nicht unter gleichem Namen (**Abweichung vom Auftrag**) | Nach einem Absturz ließe sich ein übrig gebliebenes Klartext-`core_db-wal` nicht vom WAL der neuen Datenbank unterscheiden; mit eigenem Namen heißt „`core_db_enc` existiert“ eindeutig „Umstellung fertig“ |
| Umstellung scheitert | Klartext-Datenbank bleibt die gültige; ein Bildschirm sagt das und bietet „Erneut versuchen“ und „Ohne Verschlüsselung fortfahren“. Die Wahl „ohne Verschlüsselung“ wird gemerkt (`SharedPreferences`, kein Nutzerinhalt) und gilt auch für Starts im Hintergrund, bis die Verschlüsselung gelingt; jeder Start mit Bildschirm versucht es erneut. Solange nicht gewählt wurde, startet Toxi nicht im Hintergrund und meldet das per Benachrichtigung | Niemand soll wegen eines Migrationsfehlers ausgesperrt sein oder Verlauf verlieren. Die Einstellungen zeigen dann „unverschlüsselt“ |
| Schlüssel verloren / DB nicht lesbar | Kein Absturz, kein stilles Löschen: Bildschirm mit Ursache-Kürzel, „Erneut versuchen“ und „Nachrichtenverlauf löschen“ (mit zweiter Bestätigung). Dienst und Receiver starten in diesem Zustand nicht | Der Verlauf ist ohne Schlüssel endgültig verloren, das Tox-Profil nicht; ein Keystore-Fehler kann vorübergehend sein |
| Backup / Gerätewechsel | Datenbank ist von Cloud-Backup und Gerät-zu-Gerät-Übertragung ausgenommen (`data_extraction_rules.xml`, `backup_rules.xml`); der eingepackte Schlüssel liegt in `no_backup` | Der Keystore-Schlüssel verlässt das Gerät nie, eine übertragene Datenbank wäre unlesbar. Profildatei und Einstellungen werden wie bisher behandelt (`allowBackup="false"`). **Folge: Der Verlauf lässt sich nicht auf ein neues Gerät mitnehmen** (verschlüsseltes Backup: Phase G) |
| Start-Prüfung | `DatabaseStartup` entscheidet einmal pro Prozess; Activity, Dienst und Receiver fragen dort, bevor sie den Dagger-Graphen anfassen. **Entschieden wird nie auf dem Haupt-Thread**: `App.onCreate` stößt die Entscheidung auf einem eigenen Thread an, die Activity zeigt bis dahin den Startbildschirm (die ersten 500 ms nur den Hintergrund) und stellt danach den gespeicherten Zustand wieder her, der Dienst entscheidet in einer Coroutine, die Receiver über `goAsync`. Die Umstellung läuft nur aus der Activity; ein Start ohne Bildschirm, der an der Datenbank scheitert (Gerätestart, vom System neu gestarteter Dienst, Antwort aus einer Benachrichtigung), meldet „Toxi wurde nicht gestartet“ | Eine nicht öffnbare Datenbank darf nicht bei jedem Start abstürzen |
| Korruptions-Handler | Eigene Öffnungen laufen mit einem Handler, der nie löscht; SQLCiphers Standard-Handler löscht bei Codec-Builds ebenfalls nicht (im Quelltext nachgelesen) | Ein falscher Schlüssel sieht für SQLite wie eine defekte Datei aus |
| **Profil ohne Passwort (zweiter Teil der Roadmap-Zeile)** | **Nicht umgesetzt**, Profildatei unverändert | Eine Keystore-Schicht um die Profildatei würde die Identität an dieses Gerät binden: Keystore-Reset oder Gerätewechsel ohne vorherigen Export = Tox-ID unwiederbringlich verloren. Das ist schwerer als der heutige Zustand (Datei im privaten App-Verzeichnis) und braucht zuerst einen geführten, getesteten Export-/Wiederherstellungsweg (Phase G). Die Einstellungen sagen weiterhin, dass die Profildatei ohne Passwort unverschlüsselt ist |

Nebenbefund: Die Tabelle `users` hat eine Spalte `password`, die der Code nicht verwendet (immer leer).

Lizenz: SQLCipher for Android und SQLCipher sind BSD-3-Clause (Zetetic LLC), die übernommenen AOSP-Klassen
Apache-2.0, LibTomCrypt und SQLite gemeinfrei – alles mit GPL-3.0-only vereinbar. Texte und Herkunft:
`third_party/sqlcipher/`. R8: Die Regeln liefert die Bibliothek selbst mit (in `configuration.txt` des Release-Builds
nachgesehen), eigene sind nicht nötig.

| Schritt | Ergebnis |
|---|---|
| `./gradlew build --rerun-tasks` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 407/407 Unit-Tests (app 313, core 63, domain 31); davon neu 82 (core 59, app 23) |
| Lint (app) | 0 Fehler, 11 Warnungen (vorher 13; `DataExtractionRules` erledigt) |
| ktlint | sauber |
| `assembleRelease` (unsigniert) | 16 210 315 Bytes, vorher 12 205 214 (**+4 005 101**); `libsqlcipher.so` für arm64-v8a, armeabi-v7a, x86, x86_64 enthalten (zusammen 3 924 767 Bytes komprimiert, 7 684 608 entpackt) |
| `assembleDebug` | 32 816 708 Bytes, vorher 28 499 702 |
| `:core:assembleDebugAndroidTest`, `:domain:assembleDebugAndroidTest` | **kompiliert** (6 neue instrumentierte Tests in `EncryptedDatabaseTest`), **nicht ausgeführt** |
| `:app:assembleDebugAndroidTest` | **schlägt fehl, schon vor T3**: `IntegrationTest` verweist auf View-IDs der entfernten XML-Bildschirme |
| SQL-Ablauf der Umstellung (ATTACH mit Rohschlüssel als gebundene Bytes, `sqlcipher_export`, `user_version`) | auf dem Build-Rechner mit SQLCipher 4.12.0 (Python-Paket `sqlcipher3-wheels`) nachgestellt: Zeilen, Index, `user_version` übernommen, `cipher_integrity_check` leer, falscher Schlüssel und Klartext-SQLite scheitern. **Nicht** dieselbe Version und nicht die Android-Bindung |

Was die JVM-Tests belegen: Ein-/Auspacken des Schlüssels mit einem JCA-AES-Schlüssel an Stelle des Keystore-Schlüssels
(jedes veränderte Byte, gekürzte Blobs, fremder Schlüssel werden abgewiesen); die Entscheidungslogik mit Attrappen für
SQLCipher, Keystore und Dateioperationen, darunter **ein simulierter Absturz an jedem der Haltepunkte der Umstellung**
(danach ist entweder die alte oder die neue Datenbank vollständig lesbar, der nächste Start beendet die Arbeit) sowie
Doppelabstürze; alle Fälle „Schlüssel weg“ (Datenbank und Schlüsseldatei bleiben byte-gleich, jeder weitere Start
endet im selben Zustand); Bildschirm, Activity-Sperre, Dienst und Receiver unter Robolectric. Gegenprobe: Mit
vertauschter Reihenfolge (Klartext vor dem `rename` löschen) schlagen 5 dieser Tests fehl.

Bilder (Robolectric-Render): `docs/modernization/evidence/t3/screens.jpg`.

### Unabhängige Prüfung und Korrekturen (Zweig `ui/t3fix`)

Die Verschlüsselung wurde unabhängig geprüft (nur gelesen, nichts ausgeführt): 2 blockierende Befunde, 9 „sollte
behoben werden“, 7 Anmerkungen. Jeder Befund wurde zuerst am Quelltext nachvollzogen; keiner war falsch, N6 war durch
T8 bereits erledigt (SQLCipher steht in der Lizenzseite der App).

| Befund | Was war | Was jetzt gilt |
|---|---|---|
| **B1** (blockierend) | `rename` und Verzeichnis-`fsync` waren ein Schritt. Scheiterte der `fsync` nach gelungenem `rename`, galt die Umstellung als gescheitert, obwohl `core_db_enc` schon da war; „Ohne Verschlüsselung fortfahren“ schrieb in `core_db`, der nächste Start löschte `core_db` als Rest – stiller Verlust des neueren Verlaufs | Siehe „Der Zustand auf dem Datenträger entscheidet“. Ein gescheiterter `fsync` verschiebt nur das Löschen des Klartexts. „Ohne Verschlüsselung fortfahren“ fragt den Datenträger erneut und wird abgelehnt, sobald `core_db_enc` existiert. `ReplaceFailureTest` setzt den Fehler genau an dieser Stelle und macht den Folgestart; **beide Tests schlagen auf dem alten Stand fehl** (dort ausgeführt: 2 von 2 rot) |
| **B2** (blockierend) | Der echte Pfad lief nie | **Unverändert offen**, siehe unten (Freigabe-Bedingung) |
| S1 | Keystore-Zugriff und `count(*)` über alle Tabellen bei jedem Kaltstart auf dem Haupt-Thread, auch in den Receivern | Start prüft nur den Schlüssel (`probe`, eine Seite), und nie auf dem Haupt-Thread (Tabelle „Entscheidungen“, Zeile Start-Prüfung) |
| S2 | Scheiterte die Verschlüsselung dauerhaft, startete Toxi im Hintergrund nie wieder und sagte nichts | Wahl wird gemerkt; bis dahin Benachrichtigung aus Dienst und beiden Receivern; der Bildschirm nennt beides |
| S3 | StrongBox-Rückfall nur, wenn die Schlüsselerzeugung scheiterte | Ein-/Auspack-Probe gehört zu jedem Versuch; scheitert sie, wird der Schlüssel entfernt und der Standard-Keystore benutzt |
| S4 | „Schützt vor jemandem, der eine Kopie der Dateien bekommt“ war stärker als das, was der Code sicherstellt, und schwieg zu Root und Schadsoftware | Wortlaut wie oben, DE und EN. `KeyInfo` wird **nicht** abgefragt: Der Text sagt „hardwaregestützt, sofern das Gerät das unterstützt“ und behauptet damit auf keinem Gerät mehr, als gilt |
| S5 | Lösch-Dialog nannte offene Freundschaftsanfragen nicht und nicht, was bleibt; nach halb gescheitertem Löschen stand weiter „nichts gelöscht“; eine alte Klartext-Kopie konnte den gelöschten Verlauf zurückbringen | Dialog zählt auf, was gelöscht wird (Nachrichten, Entwürfe, Liste der Dateiübertragungen, offene Freundschaftsanfragen, zu Kontakten gespeicherte Namen/Statustexte/Markierungen, eine alte Klartext-Kopie) und was bleibt (Tox-Identität und Profil mit Kontaktliste; empfangene Dateien und Bilder bleiben auf dem Gerät). Löschen entfernt zuerst die Klartext-Reste. Nach gescheitertem Löschen heißt es „nicht vollständig gelöscht, Teile können fehlen“, der Satz „nichts verändert“ entfällt; ist die Datenbank selbst schon weg, entscheidet ein normaler Start |
| S6 | Kopie wurde nur an Zählungen gemessen | zusätzlich `cipher_integrity_check` und `integrity_check` vor dem `rename` |
| S7 | Der „Rohschlüssel“-Test konnte nicht scheitern | Neuer Test entschlüsselt die erste Seite außerhalb von SQLCipher (AES-256-CBC der Plattform, die 32 Schlüsselbytes als AES-Schlüssel) und erwartet den SQLite-Header; Gegenprobe mit denselben Bytes als Passwort. Der Ansatz ist auf dem Build-Rechner mit SQLCipher 4.12.0 (Python) nachgestellt: Rohschlüssel → `10 00 01 01 50 40 20 20`, Passwort → Rauschen; ein gekipptes Bit in Seite 2 meldet `cipher_integrity_check`. Der Android-Test selbst ist **nicht ausgeführt** |
| S8 | Gerätetests für die wichtigsten Fälle fehlten | Neu (kompiliert, nicht ausgeführt): (a) verschlüsselte Datenbank mit offenem WAL, (b) Klartext-Datenbank mit Zeilen nur im WAL, dazu Start-/Integritätsprüfung gegen eine beschädigte Seite und „Klartext nach der Umstellung verändert“. **Offen:** (c) Weg über `DatabaseStartup`/Dagger auf dem Gerät, (d) StrongBox, (e) große Datenbank/ENOSPC, (f) „ohne Verschlüsselung“ → Neustart → Umstellung auf dem Gerät |
| S9 | `LinkageError` (Bibliothek lädt, erster nativer Aufruf fehlt) beendete den Prozess bei jedem Start | endet im Startbildschirm. `OutOfMemoryError` wird bewusst nicht abgefangen |
| N1 | „Klartext bleibt unangetastet“ stimmte nicht wörtlich | oben berichtigt |
| N2 | Test-Schalter in `App` öffentlich | `internal` |
| N5 | zwei Definitionen von „verschlüsselte Datenbank existiert“ | eine (`DatabaseEncryption.encryptedDatabaseExists`) |
| N3, N4, N7 | Schlüssel im Java-Heap, Klartext wird nicht überschrieben, APK-Größe | unverändert, siehe unten |

Weitere Arbeiten in diesem Zweig:

- **Flackernder Test.** `TestGraph.close` brach den App-Scope ab und schloss sofort die Datenbank. Die Flows hinter
  `ChatViewModel.items` leben aber im `viewModelScope` (`stateIn`) und wurden nie beendet; eine laufende Abfrage warf
  dann `IllegalStateException: attempt to re-open an already-closed object`. Landet sie auf dem Haupt-Looper, scheitert
  der nächste Compose-Test (`HomeScreenTest`): beobachtet in 2 von 7 vollständigen Läufen des T3-Zweigs und in einem
  Gesamt-Build nach dem Zusammenführen von T6. Jetzt wartet `close`, bis alle Leser (App-Scope, Sammler des Tests,
  `viewModelScope`) beendet sind. Danach 6 vollständige Läufe von `:app:testDebugUnitTest --rerun-tasks`: die Ausnahme
  in keinem (Fehlerströme der Test-Ergebnisse durchsucht), `HomeScreenTest` in keinem gescheitert. Lauf 6 scheiterte an
  einem neuen Test dieses Zweigs (`DatabaseGateTest`, „decides off the main thread“): Er prüfte direkt nach `onCreate`,
  dass noch nichts entschieden war, und verlor das Rennen gegen den Hintergrund-Thread, der korrekt entscheidet. Der
  Test prüft jetzt, dass nichts auf dem Haupt-Thread entschieden wurde.
- **Beim Zusammenführen mit T6 gefunden:** `OutgoingFilesTest` (T6) schloss die Datenbank noch nach der alten Regel
  und ließ so `ContactProfileScreenTest` scheitern; er übergibt jetzt seine Leser an `close`. Derselbe Test fand einen
  aus aTox geerbten Fehler: `ChatManager.setTyping` startete jede Tipp-Benachrichtigung einzeln auf
  `Dispatchers.Default`, ein „tippt nicht mehr“ konnte das „tippt“ davor überholen, und der Kontakt sah einen weiter
  tippen. Jetzt nimmt höchstens eine Coroutine die Warteschlange der Reihe nach ab und endet, wenn sie leer ist (ein
  erster Entwurf mit dauerhaft laufendem Abnehmer ließ Test-Hilfen, die auf alle Kinder des App-Scopes warten, ewig
  warten). Danach 5 von 5 Läufen von `OutgoingFilesTest` + `ChatViewModelTest` grün.
- **`IntegrationTest` der App** verwies auf View-IDs der entfernten XML-Bildschirme. Neu gegen die Compose-Bildschirme
  geschrieben (Profil anlegen, Name erscheint auf dem Startbildschirm); Espresso ist keine direkte Abhängigkeit mehr.

| Schritt | Ergebnis |
|---|---|
| `./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`, Stand `25bdcbe7`, zusammen mit T6 und T8) | **gebaut + getestet**: 509/509 Unit-Tests (app 370, core 80, domain 59); Lint 0 Fehler, 14 Warnungen; Release-APK 16 317 354 Bytes; `reuse lint` konform |
| ktlint | sauber |
| `./gradlew assembleDebugAndroidTest` (alle Module) | **kompiliert** (app, core, domain, tox4j); **nicht ausgeführt** – kein Gerät, kein Emulator |
| `EncryptedDatabaseTest` | 13 instrumentierte Tests (vorher 6), **nicht ausgeführt** |

**Offen / nicht verifiziert:**
- **Freigabe-Bedingung (B2): Kein Lauf auf Gerät oder Emulator** (kein Emulator, kein `/dev/kvm`). Der echte Pfad –
  SQLCipher-Bibliothek laden, Android Keystore inkl. StrongBox-Rückfall, `sqlcipher_export` über die Android-Bindung,
  `ATTACH … KEY ?` mit gebundenem Schlüssel, Rohschlüssel-Form, `cipher_integrity_check`, Room auf SQLCipher,
  Room-Migrationen 1→5 auf verschlüsselter Datenbank, Öffnen mit offenem WAL, `fsync`/`rename` – ist nur kompiliert,
  gegen den Quelltext der Bibliothek gelesen und teils mit einer anderen SQLCipher-Version nachgestellt.
  `EncryptedDatabaseTest` und `IntegrationTest` müssen vor einer Veröffentlichung auf Geräten laufen (mindestens
  API 24, eine aktuelle Version, ein Gerät mit StrongBox). **Bis dahin ist T3 nicht verifiziert und nicht
  freigegeben.**
- Fehlende Gerätetests: S8 (c) bis (f), siehe Tabelle.
- Der Kaltstart zeigt jetzt kurz den Startbildschirm der Datenbank (bis 500 ms nur den Hintergrund) und baut die
  Activity danach neu auf. Wie lange das auf Geräten dauert (StrongBox ist langsam), ist nicht gemessen.
- Hat der Nutzer „ohne Verschlüsselung“ gewählt und startet Toxi beim Gerätestart im Hintergrund, wird die
  Verschlüsselung erst wieder versucht, wenn Toxi geöffnet wird, nachdem der Prozess beendet war.
- Eine Klartext-Datenbank, die nicht als bloße Kopie erkennbar ist, bleibt auf Dauer liegen (unbenutzt, in den
  Einstellungen genannt). Einen Weg, sie zusammenzuführen oder gezielt zu löschen, gibt es nicht. Im normalen Betrieb
  entsteht dieser Zustand nicht mehr.
- Empfangene Dateien und Avatare bleiben nach „Nachrichtenverlauf löschen“ auf dem Gerät (der Dialog sagt das); eine
  Funktion, sie zu löschen, gibt es an dieser Stelle nicht.
- Profildatei ohne Passwort ist weiter unverschlüsselt (siehe Entscheidung); empfangene Dateien und Avatare ebenso.
- Die gelöschte Klartext-Datenbank wird nicht überschrieben; auf Flash-Speicher können Reste bleiben, bis der Platz
  neu vergeben wird (N4, steht nicht in der App). Der Schlüssel liegt, solange die Datenbank offen ist, im Java-Heap
  (N3).
- Dauer der Umstellung bei großem Verlauf und Speicherbedarf (vorübergehend doppelte Datenbankgröße) sind nicht
  gemessen. Einfluss von SQLCipher auf Start- und Abfragezeiten ebenfalls nicht.
- Beim Gerätestart läuft das Laden von Tox weiter auf dem Haupt-Thread (wie vor T3); der Keystore-Zugriff nicht mehr.
- Die Bilder in `docs/modernization/evidence/t3/screens.jpg` zeigen die Texte vor dieser Überarbeitung.
- Neue Texte nur auf Englisch und Deutsch.

## 18. T8: Urheberrecht und Lizenzen (REUSE, NOTICE, Lizenzseite)

(§17 ist für einen parallel laufenden Arbeitsschritt reserviert.)

Entscheidung E8 ist umgesetzt: Die Hinweise des Ursprungsprojekts (Robin Lindén, „aTox contributors“) sind
unverändert, neue Arbeit heißt „Toxi contributors“, die Lizenz bleibt GPL-3.0-only. Die Prüfung war **technisch,
nicht juristisch**: Sie wurde von keinem Juristen durchgeführt und ersetzt keine Rechtsberatung.

**Bestandsaufnahme** (`git ls-files`, 855 Dateien vor T8): 186 mit Urheberangabe, 184 mit Lizenzangabe
(`reuse lint` 6.3.0, das 852 davon als abzudeckende Dateien zählt), 668 ohne Lizenzangabe: alle Ressourcen, Bilder, Schriften, Gradle-Dateien, Store-Texte, Doku.
`build/native` ist nicht im Repo; `third_party/jvm-toxcore-c` ist ein Submodul und zählt nach REUSE als eigenes
Projekt.

**Repository.**
- `LICENSES/` mit 8 Texten, 7 davon mit `reuse download` geholt (GPL-3.0-only, Apache-2.0, BSD-3-Clause, ISC, MIT,
  OFL-1.1, LLVM-exception), dazu ein Platzhalter (siehe „Offen“). `REUSE.toml` deckt die Dateien ohne Kopf ab.
- Herkunft je Dateigruppe ermittelt statt angenommen: aus aTox übernommen und unverändert (aTox), übernommen und
  geändert (aTox + Toxi), neu (Toxi); Maßstab ist der Vergleich mit `e99ba3be`. Schriften: Urheberzeile aus der
  `name`-Tabelle der Schriftdateien und aus der OFL-Datei (Inter nennt dort 2016, in `OFL.txt` 2020; beide
  stehen drin). Lucide: 18 der 68 Icons stammen laut Lucides `LICENSE` aus Feather und tragen `ISC AND MIT`.
- **Fund:** Sieben von aTox übernommene Vektor-Icons (`ic_attach_file`, `ic_back`, `ic_call`, `ic_call_end`,
  `ic_not_interested`, `ic_qr_code`, `ic_send`) sind Material-Design-Icons von Google (Apache-2.0). Die Pfaddaten
  stimmen mit `google/material-design-icons` überein (alle 7 verglichen). aTox hatte dazu keinen Hinweis; jetzt
  stehen sie in `REUSE.toml` und in der Komponentenliste.
- 20 aTox-Dateien, deren Code Toxi geändert hat, tragen zusätzlich `2026 Toxi contributors`. Rund 40 Dateien, in denen
  sich nur Paketname und Importe geändert haben, bleiben wie sie sind. Keine Zeile wurde entfernt.
- `third_party/notices/`: 11 unveränderte Lizenz- und Hinweisdateien aus den gepinnten Quellen (libsodium, Opus,
  libvpx mit PATENTS, protobuf, utf8_range, cmp, libc++/libc++abi aus dem NDK-NOTICE, qrcodegen, Jakarta Inject).
- README: Abschnitt „Toxi is a modified version of aTox“ mit Datum des Forks (2026-12-06, von `e99ba3be`), den
  Änderungen im Überblick, dem Ort des Quelltexts und dem Verweis auf die Bauanleitung (GPL-3.0 §5a, §6).
  Korrigiert: Das README verlangte JDK 17, gebaut wird mit 21.

**Eine Quelle für Repo und App.** `app/src/main/assets/licenses/components.json` nennt jede Komponente im APK:
82 Einträge (10 nativ, 4 Schriften/Icons, 68 Java/Kotlin-Bibliotheken, die für 153 Maven-Artefakte stehen) mit
Name, Version, SPDX-Lizenz, Urheberzeilen, Quelle und den Lizenzdateien. Daraus entstehen
- `NOTICE.md` (`./gradlew :app:generateNotice`),
- die Lizenztexte in den Assets des APK (kopiert aus `LICENSES/` und `third_party/`, 16 Dateien, keine Kopie im
  Repo),
- die Lizenzseite der App.

Zwei Aufgaben hängen an `check` und damit an `./gradlew build`:

| Aufgabe | schlägt fehl, wenn | gegengeprüft |
|---|---|---|
| `checkLicenseInventory` | ein Artefakt des `releaseRuntimeClasspath` in der Liste fehlt oder zu viel ist, eine Version nicht passt, eine Lizenzdatei fehlt oder die Version einer nativen Komponente nicht zu `scripts/native/versions.env` passt | ja: okio auf 1.13.0 und Opus auf 1.6.2 gesetzt, 4 Meldungen, Build bricht ab |
| `checkNotice` | `NOTICE.md` nicht dem entspricht, was aus der Liste folgt | ja: Zeile angehängt, Build bricht ab |

Gewählt wurde die Prüfung gegen den aufgelösten Klassenpfad (nicht nur gegen `libs.versions.toml`), weil die
meisten Artefakte transitiv sind: 153 im APK gegenüber rund 30 im Katalog. Die Lizenzen der 153 Artefakte stammen
aus ihren POMs (151 Apache-2.0, protobuf-javalite BSD-3-Clause über das Eltern-POM, qrcodegen MIT; nur
`jakarta.inject-api` bringt eine NOTICE-Datei mit, sie ist übernommen).

**Lizenzseite.** Einstellungen → Über → „Open-Source-Lizenzen“ (neues Ziel `licensesFragment` im `nav_graph`).
Oben Toxis eigener Hinweis: GPL-3.0-only, veränderte Fassung von aTox seit 2026-12-06, keine Gewährleistung
(§15/§16 in Kurzform), Anspruch auf den Quelltext. Darunter die Komponenten in drei Gruppen; jede öffnet sich mit
Version, Lizenz, Urheberzeilen, Quelle und den vollständigen Lizenztexten. Die Texte werden außerhalb des
Haupt-Threads gelesen, sind markier- und kopierbar und folgen der Schriftgröße; Zeilenumbrüche der Dateien werden
für schmale Bildschirme aufgehoben, wobei sich nur Leerraum ändert (per Test über alle 16 Dateien geprüft).
Welche Komponente offen ist und die Lesestelle überstehen eine Neuerstellung der Activity.

| Schritt (Stand `cda2169a`) | Ergebnis |
|---|---|
| `reuse lint` | **konform** mit REUSE 3.3: 879/879 Dateien mit Urheber- und Lizenzangabe, keine fehlende oder ungenutzte Lizenz |
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 353/353 Unit-Tests (app 318, core 4, domain 31), davon 28 neu |
| `assembleRelease` (unsigniert) | 12 272 838 Bytes (+67 624 gegenüber §16); die 16 Lizenzdateien und die Liste liegen unter `assets/licenses/` |
| Lint (app) | 0 Fehler, 11 Warnungen |
| ktlint | sauber |

Neue Tests: Liste und Texte aus den echten Assets (6), Bildschirm mit Verhalten und Renderings hell, dunkel, größte
Schrift, rechts-nach-links (18), echte `MainActivity` von den Einstellungen bis zum Lizenztext mit Neuerstellung
und zurück, dazu das ViewModel (3), Zeile in den Einstellungen (1). Bilder: `docs/modernization/evidence/t8/`.

**Offen / nicht verifiziert:**
- **Marken- und Maskottchen-Grafik:** vom Product Owner als generierte Entwürfe geliefert, ohne Urheber, Werkzeug
  oder Lizenz (`branding/asset-pack/PROVENANCE.md`). 254 Dateien (Vorlagen, Launcher-Icons, Maskottchen-Ausschnitte,
  Store-Icon) tragen deshalb den Platzhalter `LicenseRef-Toxi-brand-art-unclarified`. Der Platzhalter macht
  `reuse lint` grün, **klärt aber nichts**: Ob diese Grafik unter der GPL mit der App verteilt werden kann, muss
  der Product Owner entscheiden und belegen. Die Bilder unter `docs/modernization/evidence/` zeigen diese Grafik
  und sind als Toxi/GPL markiert; das hängt an derselben Frage.
- **Keine Quelltext-Adresse:** Das Projekt hat kein öffentliches Repository. README und App sagen deshalb nur,
  dass der Weitergebende den Quelltext liefern muss; eine Adresse zeigt die App erst, wenn mit
  `-Ptoxi.sourceUrl=https://…` gebaut wird. Vor der ersten Weitergabe eines APK muss das geklärt sein (GPL §6).
- `jvm-toxcore-c` hat keine Urheberzeilen in den Quellen und nennt in `LICENSE` die GPL-3.0 ohne „or later“;
  eingetragen als GPL-3.0-only mit diesem Vermerk.
- Urheberzeilen der Maven-Bibliotheken nennen den Rechteinhaber, wie ihn das jeweilige Projekt angibt, meist ohne
  Jahr; sie wurden nicht Datei für Datei aus den Quellen gelesen. Die Version der sieben Material-Icons ist nicht
  feststellbar.
- libc++/libc++abi: Text aus dem NOTICE des NDK 29.0.14206865. Ob auf einzelnen ABIs zusätzlich `libunwind` oder
  Teile von `compiler-rt` in `libtox4j-c.so` gelinkt sind, wurde nicht an den Binärdateien geprüft (gleiche Lizenz).
- Abhängigkeiten, die R8 vollständig entfernt, stehen trotzdem in der Liste (Maßstab ist der Klassenpfad).
- `reuse lint` läuft nicht in der CI; die beiden Gradle-Prüfungen schon (über `build`).
- SQLCipher (T3, anderer Arbeitsschritt) ist in `components.json` unter `reserved` und in `NOTICE.md` unter
  „Not merged yet“ vorgemerkt. Sobald die Abhängigkeit da ist, schlägt `checkLicenseInventory` fehl, bis der
  Eintrag ergänzt ist.
- Kein Lauf auf Gerät oder Emulator. Die neuen Texte gibt es auf Englisch und Deutsch.

## 19. T6: Metadaten vor dem Senden entfernen, Tipp-Anzeige abschaltbar

**Sendeweg vorher (gelesen, nicht geändert im Protokoll):** `ChatFragment` holt über den Dokument-Auswähler
`content://`-URIs und nimmt eine dauerhafte Leseberechtigung, `ChatViewModel.createFt` reicht die URI an
`FileTransferManager.create`. Der liest Name und Größe vom Provider, kündigt beides mit `tox_file_send` an (der Name
geht verschlüsselt an genau diesen Kontakt, an niemanden sonst) und liefert die Bytes stückweise aus dem geöffneten
Stream, wenn toxcore danach fragt. Die Tipp-Anzeige sendet `ChatViewModel.setTyping` über
`ChatManager` → `tox_self_set_typing`, solange Text im Eingabefeld steht. **Ein eigenes Profilbild kann Toxi weder
setzen noch senden** (nur empfangen); der Punkt „Avatare“ hat deshalb keinen Code, den man bereinigen könnte.

**Aufbau.** `domain/metadata`: `ScrubEngine` (reines JVM, erkennt das Format an den ersten Bytes, nicht an Name
oder MIME-Typ) mit je einem Scrubber pro Format; `MetadataScrubber` (Android) öffnet die URI, arbeitet auf
`Dispatchers.IO`, bricht mit der aufrufenden Coroutine ab und prüft die Kopie eines Bildes mit
`BitmapFactory` (nur Kopf und Größe). Ergebnis: `Cleaned(Datei im App-Cache, Name, was entfernt wurde)`,
`Unchanged` (bekanntes Format, nichts zu entfernen: das Original wird gesendet) oder `CannotClean(Grund)`. Die Datei
des Nutzers wird nur gelesen. `FileTransferManager.create` sendet bei `Cleaned` die Kopie und kündigt **deren**
Größe an; die Kopie wird gelöscht, wenn die Übertragung endet (fertig, abgelehnt, abgebrochen, gelöscht, Reset) und
beim nächsten App-Start (`cacheDir/outgoing`). Keine Schema-Änderung: die drei Schalter liegen in den
`SharedPreferences`, der Hinweis „Metadaten entfernt“ nur im Speicher. Keine neue Abhängigkeit.

**Was genau passiert** (alles byteweises Umschreiben des Containers, nichts wird dekodiert oder neu kodiert):

| Format | entfernt | bleibt |
|---|---|---|
| JPEG | APP1 (Exif, XMP, erweitertes XMP), APP13 (IPTC/Photoshop), alle übrigen APPn (MPF, FlashPix, JUMBF, Herstellerblöcke), JFXX- und JFIF-Vorschaubild, COM, alles nach EOI (Motion-Photo-Video, MPF-Zweitbilder, HDR-Gain-Map) | SOF/DHT/DQT/DRI/DAC/DNL/SOS und die Scan-Daten Byte für Byte, JFIF-Kopf, APP2 „ICC_PROFILE“, APP14 „Adobe“; **Ausrichtung**: ist das Bild laut Exif gedreht (2–8), tritt ein Exif-Block mit nur diesem einen Tag an die Stelle (36 Bytes), sonst gar keiner |
| PNG | tEXt, zTXt, iTXt (auch XMP), eXIf, tIME, private und alle übrigen Hilfs-Chunks, alles nach IEND | IHDR, PLTE, IDAT, IEND, APNG (acTL/fcTL/fdAT), tRNS, gAMA, cHRM, sRGB, iCCP, sBIT, bKGD, pHYs, sPLT, hIST, cICP, mDCV, cLLI, sTER; Prüfsummen unverändert und geprüft |
| WebP | EXIF, XMP, unbekannte Chunks, alles nach dem RIFF-Container; EXIF/XMP-Bits in VP8X gelöscht, RIFF-Größe neu | VP8X, ICCP, ANIM, ANMF, ALPH, VP8, VP8L |
| GIF | Kommentar-Blöcke, Anwendungs-Blöcke außer NETSCAPE2.0, ANIMEXTS1.0, ICCRGBG1012 (also auch XMP), alles nach dem Trailer | Farbtabellen, Bilddaten, Graphic-Control- und Plain-Text-Blöcke |
| OOXML (docx, xlsx, pptx, auch Makro-/Vorlagenvarianten) | `docProps/core.xml`, `app.xml`, `custom.xml` (gefunden über `_rels/.rels`), ihre Einträge in `_rels/.rels` und `[Content_Types].xml`, Datum/Extra-Felder/Kommentar der ZIP-Einträge, Metadaten enthaltener JPEG/PNG/WebP/GIF | alle anderen Teile inhaltsgleich (neu komprimiert) |
| ODF (odt, ods, odp …) | Inhalt von `meta.xml` (ersetzt durch leeres `office:meta`, Manifest bleibt gültig), ZIP-Daten wie oben, enthaltene Bilder wie oben | `mimetype` als erster Eintrag, unkomprimiert, ohne Extra-Feld; alles andere inhaltsgleich |

Jeder Parser ist streng: unbekannter Marker oder kritischer Chunk, falsche Prüfsumme, falsche Länge, fehlendes
Ende, DOCTYPE/CDATA oder Nicht-UTF-8 in den Teilelisten, ein beschädigtes Bild im Dokument → `CannotClean`, keine
Ausgabedatei. Signierte OOXML-/ODF-Dateien und verschlüsselte ODF-Dateien werden abgelehnt (`Protected`), weil die
Änderung sie brechen würde.

**Nicht bereinigt, es wird vorher gefragt:** Video (MP4/MOV/MKV …), PDF, HEIC/HEIF, AVIF, TIFF/RAW, SVG, Audio,
alte Office-Formate (doc/xls/ppt), gewöhnliche ZIP-Archive, EPUB, Text und jedes andere Format. Mit eingeschaltetem
Schalter geht keine solche Datei ohne die Rückfrage „Mit Metadaten senden?“ (Dateinamen, „Trotzdem senden“ /
„Abbrechen“) hinaus; mehrere Dateien einer Auswahl werden in einem Dialog gesammelt. **Video-Remux ist nicht
gebaut:** `MediaMuxer` lässt sich unter Robolectric nicht sinnvoll prüfen und ein Gerät gibt es hier nicht;
ungetesteter Mux-Code wurde nicht ausgeliefert.

**Entscheidungen.**
- *Ausrichtung behalten* (ein Tag) statt verwerfen: sonst lägen Hochkant-Fotos beim Empfänger auf der Seite; die
  Angabe ist im angezeigten Bild ohnehin sichtbar. Bei PNG und WebP entfällt sie mit dem Exif-Block (Androids
  Decoder dreht dort nicht danach).
- *„Metadaten entfernen“ standardmäßig an*, *„Dateinamen anonymisieren“ standardmäßig aus*: Den Namen sieht nur der
  Kontakt, der auch die Datei bekommt, und bei Dokumenten ist er meist Teil der Mitteilung; eingeschaltet wird
  jeder Name zu acht Zufallszeichen (`SecureRandom`) plus Endung (klein, nur Buchstaben/Ziffern, höchstens 8).
  Auch Verlauf und Chat-Zeile zeigen dann den Namen, den der Kontakt sieht.
- *„Tipp-Benachrichtigungen senden“ standardmäßig an* (bisheriges Verhalten). Aus heißt: `tox_self_set_typing`
  wird nicht aufgerufen; nur ein bereits gesendetes „tippt“ wird einmal zurückgenommen.
- ZIP-Einträge erhalten das feste Datum 1980-02-01 statt 1980-01-01: Für Letzteres schreibt `java.util.zip` ein
  Extra-Feld mit UTC-Zeit, aus dem die Zeitzone des Geräts ablesbar wäre.
- `Tox` ist jetzt `open` (vier Methoden), damit Tests sehen, was an toxcore ginge; `FileTransferManager` fängt
  beim Freigeben einer nicht gehaltenen Berechtigung die `SecurityException`.

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 400/400 Unit-Tests (app 337, core 4, domain 59), 0 übersprungen |
| `assembleRelease` (unsigniert) | 12 298 270 Bytes |
| Lint (app) | 0 Fehler, 11 Warnungen |
| ktlint | sauber |

Neue Tests (47): `ScrubEngineTest` (28, JVM, Bilder vom JDK kodiert und wieder dekodiert): Geheim-Zeichenketten
(GPS, Autor, Gerät, Kommentar) sind weg; Scan-Daten, IDAT-Chunks, VP8L-Chunk und die GIF-Bilddaten sind
byteidentisch, die Pixel gleich; ICC bleibt; alle Ausrichtungen 2–8; jede der vier Bilddateien an **jeder**
Byteposition abgeschnitten und docx/odt an jeder siebten → immer abgelehnt, nie eine Datei im Arbeitsverzeichnis;
1 200 zufällig beschädigte Bilder → keine Ausnahme, und was angenommen wird, dekodiert zum selben Bild wie vorher;
Abbruch an jedem Prüfpunkt hinterlässt nichts; ein PNG mit **603 979 882 Bytes** läuft durch eine Test-JVM mit
**536 870 912 Bytes** Heap (0,7 s auf der Baumaschine), ginge also nicht, wenn irgendwo die Datei im Speicher
läge; docx/odt: Teile, Verweise, `mimetype`-Kopf auf Byte-Ebene, gleiche Ausgabe in drei Zeitzonen; signiert,
verschlüsselt, DOCTYPE, UTF-16 → abgelehnt. `OutgoingFilesTest` (12, Robolectric, echtes ViewModel, echter
Scrubber, echter `FileTransferManager`, Bilder von den Plattform-Codecs): angekündigte Größe = Größe der Kopie,
gesendete Bytes ohne Geheimnis und pixelgleich (`Bitmap.sameAs`), Original unverändert, Kopie nach Ende/Abbruch/
Löschen/Neustart weg; Schalter aus → gesendete Bytes identisch mit der Datei; nicht bereinigbar → nichts gesendet
bis zur Antwort, „Abbrechen“ gibt die Berechtigung zurück; anonyme Namen; Tippen aus → kein Aufruf. Dazu
Bildschirm- und Modelltests (7). Bilder: `docs/modernization/evidence/t6/`.

**Offen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator.** Fragment-Verdrahtung (Auswähler, Dialog) ist kompiliert und gelesen;
  echte Dokument-Provider (Cloud, langsame Streams) und Dateien echter Kameras/Office-Programme wurden nicht
  geprüft, nur selbst gebaute Testdateien nach den Formatbeschreibungen.
- **Video-Remux fehlt**, ebenso PDF, HEIC/AVIF, TIFF, Audio: dort nur die Rückfrage. Die Rückfrage kommt auch bei
  harmlosen Formaten (Textdatei), weil Toxi nicht wissen kann, dass nichts darin steht.
- **Avatare:** nicht anwendbar, solange Toxi kein eigenes Profilbild sendet; wer das baut, muss den Scrubber dort
  einhängen.
- **In Office-Dateien bleibt**, was im Dokument selbst steht: Namen an Kommentaren und nachverfolgten Änderungen,
  ausgeblendeter Text, Revisions-IDs, Druckername in den ODF-Einstellungen, Vorschaubilder, eingebettete Objekte
  und Bilder anderer Formate (TIFF, EMF). Der Einstellungstext sagt das für Kommentare/Änderungen ausdrücklich.
- **In Bildern bleibt:** die Ausrichtung (JPEG), das ICC-Profil samt seinem Beschreibungstext (kann auf Gerät oder
  Bildschirm hindeuten), Pixeldichte, Quantisierungstabellen (lassen auf den Encoder schließen) und natürlich der
  sichtbare Bildinhalt.
- Die Prüfung der Kopie liest nur Kopf und Größe (`inJustDecodeBounds`). Formate, die der Decoder des Geräts
  nicht kennt, führen zur Rückfrage statt zur Kopie; welche das auf alten Geräten sind, ist ungeprüft.
- Der Hinweis „Metadaten entfernt“ in der Chat-Zeile gilt bis zum App-Neustart (kein Datenbankfeld). Die Vorschau
  im eigenen Chat zeigt weiter die Originaldatei.
- Office-Dateien liegen während der Bereinigung zweimal im Cache (Eingangskopie + Ergebnis); Grenzen: 20 000
  Einträge, 2 GiB entpackt, sonst Rückfrage.
- Empfangene Dateien werden nicht angefasst. Alt und unverändert: `FileTransferManager` ist nicht threadsicher.
- Neue Texte nur auf Englisch und Deutsch.

## 20. T4: „Tox nur über ein VPN“ und Übergabe an „OpenVPN for Android“

Begonnen von einem Bearbeiter, der vor dem Abschluss abbrechen musste (Commits `b14f47f9` bis `7d5cd0b1`), danach
geprüft, korrigiert und fertiggestellt. Was beim Prüfen geändert wurde, steht unter „Nachgeprüft“.

**Lizenz (E10), geprüft an den Dateien, die wirklich im Repo liegen.** Toxi enthält kein OpenVPN und keinen Code der
App „OpenVPN for Android“ (GPL-2.0). Übernommen sind genau vier Dateien aus dem Modul `remoteExample` von
`github.com/schwabe/ics-openvpn`, Commit `406ca60e28a6a927064539c32f97a0b6839f8d3f` (2026-12-05, App-Version
0.7.69), unverändert (SHA-256 der Kopien gleich denen des Klons, CRLF inklusive, daher `-text` in `.gitattributes`):

| Datei in Toxi | Kopf der Datei | Lizenz |
|---|---|---|
| `app/src/main/aidl/de/blinkt/openvpn/api/IOpenVPNAPIService.aidl` | keiner | Apache-2.0 |
| `app/src/main/aidl/de/blinkt/openvpn/api/IOpenVPNStatusCallback.aidl` | keiner | Apache-2.0 |
| `app/src/main/aidl/de/blinkt/openvpn/api/APIVpnProfile.aidl` | keiner | Apache-2.0 |
| `app/src/main/java/de/blinkt/openvpn/api/APIVpnProfile.java` | „Copyright (c) 2012-2016 Arne Schwabe / This file is used for implementing the external API and this file like the AIDL and is exempted from the GPLv2.“ | Apache-2.0 |

Belege für Apache-2.0: `remoteExample/LICENSE.remoteExample` („Copyright 2013-2014 Arne Schwabe / Licensed under the
Apache License, Version 2.0“, als `third_party/notices/ics-openvpn-remoteExample-LICENSE.txt` mitgeliefert);
`doc/LICENSE.txt`: „The source code needed to control OpenVPN for Android from another app (the remoteExample) is
licensed under the Apache v2 license.“; `doc/README.txt`: „The use of the AIDL API to control OpenVPN for Android
from an external app is not subject to the license. The remoteExample project is licensed under the Apache 2.0
license.“ **Nicht** übernommen: die übrigen Java-Dateien des Beispiels (`MainActivity`, `MainFragment`,
`RemoteExampleApplication`: „Distributed under the GNU GPL v2 with additional terms“) und alles aus `main/`.
Apache-2.0 darf in ein GPL-3.0-Werk. Eingetragen in `REUSE.toml` (Annotation mit Herkunft und Commit),
`components.json` (Eintrag `ics-openvpn-remote-api`) und `NOTICE.md` (neu erzeugt mit `:app:generateNotice`). Eine
Spannung bleibt: `doc/LICENSE.txt` sagt für die GPL-Teile auch, jede Verwendung der Klassenhierarchie
`de.blinkt.openvpn` sei ein abgeleitetes Werk; die Dateien müssen aber in `de.blinkt.openvpn.api` liegen (Binder-
Deskriptor, `DO_NOT_RENAME` im Original). Die ausdrückliche Freigabe genau dieser Dateien geht nach unserer Lesart
vor. Technische, keine juristische Prüfung. Keine neue Gradle-Abhängigkeit.

**Aufbau.**
- `AndroidVpnGuard` folgt dem Standardnetz der App (`registerDefaultNetworkCallback`) und meldet `VpnState`:
  `VpnActive` nur, wenn das Netz `TRANSPORT_VPN` hat **und** seine Routen (`LinkProperties`) jede öffentliche
  Adresse ins VPN schicken oder verwerfen (`carriesAllPublicTraffic`, längstes Präfix entscheidet, ab Android 13 mit
  ausgeschlossenen Routen `RTN_THROW`); sonst `PartialVpn`, `NoVpn` oder `Unknown` (Routen nicht lesbar).
- `VpnPolicy` + `underVpnRule`: Schalter aus → Optionen unverändert. An und kein volles VPN → die toxcore-Instanz
  ist **offline**: kein UDP-Socket, kein Proxy, keine LAN-Erkennung, sie wird weder gebootstrappt noch iteriert
  (toxcore baut TCP-Verbindungen nur in der Iteration auf). An mit VPN → `local_discovery_enabled` und
  `ipv6_enabled` aus (die zwei Optionen, die es in den Bindings gibt), UDP und Proxy wie eingestellt.
- Jeder Start geht durch `ToxStarter.startTox`, das die Optionen von `VpnPolicy` nimmt: App-Start, Start nach dem
  Booten (`BootReceiver` → `tryLoadTox`), Neustart des Dienstes, Neustart nach Proxy-Änderung in den Einstellungen.
- `VpnEnforcer.keepEnforced` läuft im `ToxService` und ruft bei jeder Änderung `Tox.switchNetwork`: Schleifen
  anhalten, neue Instanz aus dem Profil der alten mit den neuen Netzoptionen, alte schließen (Sockets zu), Anruf
  beenden, Dateiübertragungen zurücksetzen. Das Profil bleibt offen, die Oberfläche arbeitet weiter. Scheitert die
  neue Instanz (z. B. Proxy), bleibt die alte, neuer Versuch nach 30 s.
- Pausiert: Benachrichtigung des Dienstes und Banner der Startseite „Pausiert: kein VPN aktiv“; Knopf „Verbinden“,
  wenn OpenVPN for Android installiert und ein Profil gewählt ist (scheitert das, öffnet er die VPN-Seite), sonst
  „VPN-Einstellungen“.
- `OpenVpnForAndroid` bindet `de.blinkt.openvpn.api.IOpenVPNAPIService` mit `setPackage("de.blinkt.openvpn")`
  (F-Droid und Google Play: derselbe Paketname; `<queries>` im Manifest), fragt `prepare(Paketname)` und startet
  dessen Zustimmungsfenster nur, wenn die Komponente zu `de.blinkt.openvpn` gehört; dann `addNewVPNProfile`,
  `getProfiles`, `startProfile`, `disconnect`, Status-Callback.
- `.ovpn`: Auswahl per SAF, gelesen höchstens 256 KiB + 1 Byte, `OvpnConfig.read` (UTF-8 ohne Steuerzeichen, Blöcke
  geschlossen, `remote` vorhanden, kein Server, keine Verweise auf weitere Dateien). Entfernt und im Dialog mit
  Zeilennummer genannt: `script-security`, `up`, `down`, `route-up`, `tls-verify`, `auth-user-pass-verify`,
  `plugin`, `config`, `cd`, `chroot`, `management*` u. a. Erst „Übergeben“ schickt den Text an OpenVPN for Android.
  Toxi speichert nur Kennung und Namen des Profils; Benutzername und Passwort fragt OpenVPN for Android selbst ab.
  Weder der Inhalt noch Zugangsdaten noch Servernamen werden geloggt (Tests lesen `ShadowLog` und die Prefs aus).
- Seite Einstellungen → Netzwerk → VPN (`VpnScreen`): Schalter, aktueller Zustand, OpenVPN-Teil (ohne die App
  ersetzt eine Erklärung die Zeilen), Knopf zu `Settings.ACTION_VPN_SETTINGS` mit dem Hinweis auf „Durchgehend
  aktives VPN“ + „Verbindungen ohne VPN blockieren“, und was das alles schützt und was nicht.

**Nachgeprüft und geändert (dieser Abschnitt):**
- **Split-Tunnel zählte als VPN.** netd schickt Pakete, für die das VPN keine Route hat, über das normale Netz
  („If a packet with a VPN's netId doesn't find a route in the VPN's routing table, it's allowed to go over the
  default network“, AOSP `RouteController.cpp`, `modifyVpnFallthroughRule`). Ein VPN, das nur das Firmennetz
  trägt, hätte Tox als „geschützt“ starten lassen. Jetzt `PartialVpn` → pausiert. Nicht geprüft werden private,
  CGNAT-, Loopback-, Link-local- und Multicast-Adressen und IPv6 außerhalb `2000::/3`, weil VPN-Apps das lokale Netz
  üblicherweise vorbeilassen (OpenVPN for Android standardmäßig). **IPv6 zählt mit**, obwohl Tox IPv6 im Modus
  abschaltet: toxcore öffnet TCP-Verbindungen zu IPv6-Relays auch mit `ipv6_enabled = false`
  (`TCP_client.c`, `new_tcp_connection` nimmt die Adressfamilie des Ziels).
- **Überzogene Texte korrigiert:** „benutzt kein IPv6“ → „UDP nur über IPv4“; Abschnitt „Schutz“ →
  „Verbindungsregel“, Schild-Symbol → Link-Symbol; „was es nicht verbirgt“ nennt jetzt Tox-ID, Name/Status,
  Kontakte und Online-Zeiten; neu: Toxi erkennt nicht, wessen VPN es ist; eine Firewall oder ein Werbeblocker als
  lokales VPN zählt ebenfalls. Kein „sicher“, „anonym“, „dicht“/„leak-proof“ in EN/DE.
- **Snackbar verschwand sofort:** sie lief im `LaunchedEffect`, dessen Schlüssel `onNoticeShown` selbst änderte.
- **Banner veraltete:** „Verbinden“/„VPN-Einstellungen“ wird bei jeder Rückkehr zur Startseite neu bestimmt.
- **Banner bei Schrift ×2 auf 320 dp:** Der Knopf ließ dem Text eine Spalte zerbrochener Wörter („Pau“/„sed:“,
  sichtbar im Bild ×2/RTL). `Banner` (Designsystem; der VPN-Banner ist im Code der erste mit Knopf) setzt den Knopf
  jetzt ans Ende unter den Text, wenn daneben weder der ganze Text noch die halbe Breite Platz hat; der Test prüft
  beide Lagen. Im Prüfdialog bei Schrift ×2 wird zusätzlich geprüft, dass die letzte Zeile erreichbar ist.
- `VpnViewModelTest` kompilierte nicht (Robolectric verlangt einen `BaseCursor`), eine Erwartung war falsch.
- `VpnEnforcementTest` lief nur allein grün: im Gesamtlauf lädt ein Test im NATIVE-Sandkasten `libtox4j-c` zuerst,
  und die JVM lädt eine native Bibliothek nur in einen Class-Loader. Jetzt `@GraphicsMode(NATIVE)` wie die anderen
  Tests auf echtem toxcore.
- Kein Coroutine-Dauerläufer im App-Scope: `VpnEnforcer.keepEnforced` läuft im `lifecycleScope` des `ToxService`
  und endet mit ihm; `AndroidVpnGuard` ist ein System-Callback ohne Coroutine. Tests starten `keepEnforced` selbst
  im Scope des Testgraphen und brechen den Job im `finally` ab, bevor der Graph geschlossen wird.
- Das Feld mit der toxcore-Instanz ist `@Volatile`, weil `switchNetwork` es aus einem anderen Thread ersetzt.
- **Rennen beim Start, im Gesamtlauf gefunden:** `VpnEnforcementTest` (Neustart nach Proxy-Änderung) bekam eine
  `ToxKilledException`. Das Laden der Kontakte, das `start()` anstößt, las die Freundesliste erst nach der
  Datenbank; ein `stop()` direkt nach dem Start hatte die Instanz da schon beendet (im Programm ein Absturz im
  App-Scope). Die Liste wird jetzt sofort aus der gerade erzeugten Instanz gelesen. Neuer Test hält die Datenbank
  fest, damit das Fenster sicher offen ist: mit dem alten Code rot (dieselbe Ausnahme), mit dem neuen grün.
- **Chat-Tests ließen eine Abfrage weiterlaufen:** `OutgoingFilesTest`/`ChatViewModelTest` brachen ihren Collector
  nur ab, statt auf ihn zu warten; die Abfrage scheiterte nach `TestGraph.close()`, und `HomeScreenTest` meldete
  das als „uncaught exceptions before the test started“. Jetzt `cancelAndJoin()` vor dem Schließen.

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`, App-Tests mit `--rerun`) | **gebaut + getestet**: 565 Unit-Tests (app 420, core 63, domain 82), 0 übersprungen, 0 fehlgeschlagen |
| frühere Gesamtläufe desselben Abschnitts | rot, dann behoben: Rennen beim Start und Chat-Collector (oben); einmal `OutgoingFilesTest` „typing is told to the contact once per change“ (Reihenfolge von `setTyping`, auf `main` mit einer Warteschlange behoben, hier nicht übernommen) |
| `assembleRelease` (unsigniert) | 16 376 837 Bytes |
| Lint | app 0 Fehler, 11 Warnungen (dieselben wie vor T4); domain 0 Fehler, 1 Warnung (alt); core keine |
| ktlint | sauber |
| `reuse lint` | konform (959 Dateien mit Urheber- und Lizenzangabe) |

Neue bzw. fertiggestellte Tests (83): `VpnRoutesTest` (7, JVM: voller Tunnel, `def1`-Hälften, blockierte und
durchgelassene Familie, Split-Tunnel, alle Adressen bis auf eine, „lokales Netz umgehen“ von OpenVPN for Android,
„private IPs ausschließen“ von WireGuard mit und ohne IPv6, ausgeschlossene Routen); `AndroidVpnGuardTest` (10,
Robolectric-`ConnectivityManager` mit Routen); `VpnRuleTest` (5); `OvpnConfigTest` (10); `OfflineInstanceTest` (1,
echtes toxcore: offline kein Socket, online ein Socket); `VpnEnforcementTest` (10, echtes toxcore: Wechsel mit
demselben Profil, Sockets zu bei VPN-Verlust und wieder auf, Boot-Start, Neustart nach Proxy-Änderung, Proxy bleibt,
Scheitern bleibt offline, Stopp direkt nach dem Start); `OpenVpnForAndroidTest` (8, gegen einen nachgebauten
Binder-Dienst); `VpnViewModelTest` (10); `VpnScreenTest` (19, mit Bildern hell, dunkel, Schrift ×2 auf kleinem
Schirm, rechts-nach-links, Prüfdialog); `HomeScreenTest` (+2, Banner, Lage des Knopfs, Bild ×2/RTL/klein);
`SettingsScreenTest` (+1, Weg zur VPN-Seite). Bilder in `docs/modernization/evidence/t4/`: `vpn-screen.jpg` (hell,
dunkel, RTL, ohne OpenVPN for Android), `vpn-screen-small-font2.jpg` (320 dp, Schrift ×2, in drei Spalten
geschnitten), `review-and-home-banner.jpg` (Prüfdialog, Banner hell/dunkel/×2-RTL).

**Stand auf `main` nach dem Zusammenführen (Merge `b3294f61` + Korrektur `eb7b150f`):** Der erste ungecachte
Build nach dem Merge war bei den Unit-Tests grün, scheiterte aber an `:app:kspDebugAndroidTestKotlin`: Die eigene
Dagger-Komponente des instrumentierten `IntegrationTest` kannte `VpnGuard` und `OpenVpnController` nicht (T4 hatte
sie nur in `AppModule` eingetragen). Nach der Ergänzung im `TestModule`:
`./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks` → BUILD SUCCESSFUL (13 min 30 s,
523 Tasks ausgeführt); Unit-Tests **592/592** (app 430, core 80, domain 82, 0 übersprungen); Lint 0 Fehler,
13 Warnungen; Release-APK (unsigniert) 16 384 449 Bytes, Test-APK 1 182 397 Bytes; ktlint sauber; `reuse lint`
konform. Instrumentierte Tests weiterhin nur kompiliert, **nicht ausgeführt** (kein Emulator).

**Offen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator.** Die AIDL-Bindung an das echte „OpenVPN for Android“ ist **NICHT
  GELAUFEN**, nur gegen einen Stand-in im Robolectric-Prozess. Ungeprüft: Zustimmungsdialog, VPN-Rückfrage von
  Android, Passwortabfrage, Verhalten von Versionen vor 0.6.30 (kennen `addNewVPNProfile` nicht).
- Die Reihenfolge der Netz-Callbacks und die Routen, die echte VPN-Apps setzen, sind aus Doku, AOSP- und
  WireGuard-Quellen gelesen, nicht beobachtet. Ein lokales Netz mit öffentlichem IPv6-Präfix, das ein VPN
  vorbeilässt, gilt als „teilweise“ (Tox bleibt pausiert, sicherer Fehler).
- **Grenze:** Zwischen dem Wegfall des VPN und dem Callback kann Tox noch über das normale Netz senden. Dieses
  Fenster schließt nur Androids „Verbindungen ohne VPN blockieren“; Toxi kann nicht abfragen, ob es an ist.
  `bindProcessToNetwork` (Sockets, die ohne das VPN gar nicht mehr senden) ist nicht gebaut: braucht Verfolgung
  der Netz-Identität und lässt sich hier nicht prüfen.
- Toxi erkennt nicht, wessen VPN es ist; lokale Firewalls/DNS-Filter mit `VpnService` zählen als VPN (Text sagt das).
- Rennen: Ein Aufruf aus einem anderen Thread, der die alte Instanz gerade in der Hand hat, kann nach dem Wechsel
  eine `ToxKilledException` bekommen (gleiches Fenster wie bisher bei `stop()`).
- Ein Wechsel beendet laufende Anrufe und Dateiübertragungen. Startet Tox genau zwischen dem Lesen der Optionen und
  `started = true` und ändert sich das VPN in diesem Moment, gleicht erst der Durchlauf beim Start des Dienstes aus.
- Neue Texte nur auf Englisch und Deutsch.
- Für die Zusammenführung mit `main` (dort geänderte `App.kt`, `ToxService`, `BootReceiver`, `DatabaseStartup`):
  T4 ändert `BootReceiver` und `App.kt` nicht; in `ToxService.kt` vier Stellen (Importe `VpnEnforcer`/`VpnPolicy`,
  zwei `@Inject`-Felder + `vpnPaused`, Text der Benachrichtigung, zwei `launch`-Blöcke nach dem Verbindungs-Collector
  in `onCreate`), in `ToxStarter.kt` den Konstruktor (`Settings` → `VpnPolicy`) und die Zeile mit den Optionen.
  Außerdem `domain/…/Tox.kt` (Start/Stopp, `switchNetwork`, Laden der Kontakte) und das `tearDown` von
  `OutgoingFilesTest`/`ChatViewModelTest`; dort bei Konflikt die Fassung von `main` nehmen, wenn sie den Collector
  ebenfalls vor dem Schließen der Datenbank beendet. `ChatManager.setTyping` (auf `main` mit Warteschlange) berührt
  T4 nicht.

## 21. T5 Teil 1: Hintergrund und Aufwecken von Kontakten (GEMP, Paket 181)

Ziel (E9): erreichbar sein ohne zentralen Push-Dienst. Teil 1 umfasst zweierlei: (a) Toxi selbst bleibt wie bisher
über seinen Vordergrunddienst erreichbar, und die Einstellungen sagen, ob Androids Akku-Optimierung für Toxi gilt;
(b) Toxi weckt Kontakte, deren Client (TRIfA) eine Push-URL nach dem GEMP-Vorschlag geschickt hat, bevor es ihnen
schreibt oder sie anzurufen versucht. **Teil 2 ist offen:** Toxi selbst per UnifiedPush wecken lassen und eine eigene
Push-URL an Kontakte schicken. `ToxService` ist unverändert (läuft immer im Vordergrund); kein UnifiedPush, keine neue
Abhängigkeit.

**Grundlage.** „GEMP – GEneric Mobile Push (proposal)“, `doc/generic_mobile_wakeup_proposal_spec.md` im Repository
`zoff99/ToxAndroidRefImpl` (Zweig `zoff99/dev003`), gelesen am 2026-12-07: verlustfreies Paket mit erstem Byte 181,
danach die Push-URL (0 bis 1000 Bytes, „an HTTPS: URL“, leer = entfernen); vor einer Nachricht oder einem Anruf an
einen Freund, der nicht online ist, ein POST mit einem beliebigen Formularparameter an die URL, User-Agent immer
`Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0`; Zustimmung des Nutzers mit sichtbarer URL. Keine
eigene Protokollerweiterung: Toxi liest ein Paket, das TRIfA schon schickt, und ruft eine URL auf.

**Aufbau.**
- **Empfang:** `readPushUrlPacket` (domain, `wake/PushUrl.kt`, reine Funktion) beachtet nur Pakete mit erstem Byte
  181; alle anderen IDs bleiben unbeachtet wie bisher. Abgelehnt werden: mehr als 1000 Bytes, ungültiges UTF-8
  (strikter Decoder), Leerraum-, Steuer- und Formatzeichen, nicht lesbare URIs, ein anderes Schema als `https`
  (Groß-/Kleinschreibung egal), kein Host, Benutzerangaben (`user@`), Port außerhalb 1–65535. Ein Hostname mit
  Nicht-ASCII-Zeichen hat für `java.net.URI` keinen Host und wird daher abgelehnt (in Punycode geht er).
  Nicht-ASCII-Zeichen im Pfad werden beim Senden UTF-8-prozentkodiert. Leer = zurückgezogen.
  `EventListenerCallbacks.friendLosslessPacketHandler` speichert das Ergebnis; Abgelehntes wird mit dem
  Fingerabdruck des Kontakts und dem Grund geloggt, nie mit der URL.
- **Speicher:** drei Spalten in `contacts`, `push_url_offered`, `push_url_approved` und `push_url_declined`,
  Migration 5 → 6 (`ALTER TABLE … ADD COLUMN`, alle NULL), Schema `core/schemas/im.toxi.core.db.Database/6.json`
  (von Room erzeugt). TRIfA schickt seine Push-URL bei jeder Verbindung, daher muss ein „Nein“ halten:
  - Eine neue oder andere URL wird angeboten und hebt eine frühere Zustimmung auf; dieselbe URL wie die
    zugestimmte ändert nichts.
  - Ablehnen: `offered` → `declined`. Entfernen nach Zustimmung: `approved` → `declined`. Schickt der Kontakt
    genau die abgelehnte URL erneut, wird nichts angeboten (eine frühere Zustimmung zu einer anderen URL endet
    trotzdem: Der Kontakt nennt sie nicht mehr). Eine andere URL ist ein neues Angebot; die abgelehnte bleibt
    abgelehnt.
  - Zustimmen, Ablehnen, Entfernen und „Wieder fragen“ nennen die URL, die der Nutzer gesehen hat (`WHERE … =
    :shownUrl`): Hat der Kontakt sie inzwischen geändert, ändert die Antwort nichts.
  - Kontakt löschen löscht die Zeile mit allen drei URLs.
- **Abweichung vom Vorschlag:** Ein leeres Paket löscht Angebot und Zustimmung **ohne Rückfrage** (GEMP: „show some
  UI to get user consent, before deleting“); eine Ablehnung bleibt stehen. Begründung: Das Löschen verringert nur,
  wohin Toxi Daten schickt. Der Kontakt hat die Adresse zurückgezogen und will darüber nicht mehr geweckt werden; ein
  „Nein“ auf eine Rückfrage hieße, eine zurückgezogene Adresse, die inzwischen jemand anderem gehören kann, weiter
  aufzurufen.
- **Zustimmung im Kontaktprofil:** Abschnitt „Aufweck-Adresse“, nur wenn eine URL angeboten, zugestimmt oder
  abgelehnt ist. Er zeigt die ganze URL (auswählbar, Festbreitenschrift) und die Folgen: Toxi ruft sie auf, wenn der Nutzer dem
  Kontakt schreibt oder ihn anruft, während er offline ist; wer den Server betreibt, sieht die IP-Adresse (außer Tox
  läuft über ein VPN oder einen Proxy) und wann der Nutzer den Kontakt zu erreichen versucht; kein
  Nachrichteninhalt; Toxi kann nicht erkennen, wer den Server betreibt. Knöpfe „Zustimmen“/„Ablehnen“, nach der
  Zustimmung „Entfernen“ (der Text sagt, dass Toxi danach für diese Adresse nicht wieder fragt). GEMP spricht von
  einem Dialog; hier steht dasselbe im Profil.
- **Abgelehnte Adresse:** Gibt es weder ein Angebot noch eine Zustimmung, zeigt der Abschnitt die abgelehnte URL:
  Toxi ruft sie nicht auf und fragt nicht wieder. „Wieder fragen“ löscht nur die Ablehnung; angeboten oder
  aufgerufen wird dadurch nichts. Schickt der Kontakt die URL das nächste Mal (bei TRIfA: bei der nächsten
  Verbindung), steht sie wieder als Angebot im Profil. Eine neuere URL verdrängt die Anzeige der alten Ablehnung.
- **Hinweis im Chat:** Steht ein Angebot offen, zeigt der Chat mit diesem Kontakt ein Banner (vorhandene
  `Banner`-Komponente) „<Name> bietet eine Aufweck-Adresse an – prüfe sie im Profil.“ mit „Prüfen“, das das Profil
  öffnet. Im Chat selbst wird nichts entschieden. Nach Ablehnen oder Zustimmen verschwindet das Banner; eine
  abgelehnte URL, die erneut kommt, bringt es nicht zurück.
- **Senden:** `FriendWaker` (app, `wake/FriendWaker.kt`) entscheidet in `decideWake` (reine Funktion): Kontakt
  vorhanden, Verbindungsstatus `None`, zugestimmte URL, „Tox nur über ein VPN“ nicht pausiert, URL beim Senden erneut
  geprüft, Proxy-Einstellung vollständig, höchstens ein Aufruf je Kontakt in 60 s (Uhr `elapsedRealtime`). Auslöser:
  Nachricht senden (Chat und Antwort aus der Benachrichtigung), Datei senden (`ChatViewModel.createFt`), Anruf-Knopf.
  Der Aufruf läuft auf `Dispatchers.IO` im App-Scope; nichts wartet darauf.
- **Transport:** `HttpsWakeTransport`, nur Mittel der Plattform, keine Bibliothek. Für alle Wege: nur `https` (vor
  dem Öffnen geprüft), POST `ping=1` als `application/x-www-form-urlencoded`, fester User-Agent, keine
  Weiterleitungen, je 15 s Verbindungs- und Lesezeitlimit, höchstens 45 s insgesamt, von der Antwort höchstens
  16 KiB gelesen und verworfen. Proxy: Toxis Einstellung (SOCKS5 → `Proxy.Type.SOCKS`, HTTP → `Proxy.Type.HTTP`);
  ohne Proxy ausdrücklich `Proxy.NO_PROXY`, also auch kein System-Proxy: Der Aufruf nimmt denselben Weg wie Tox. Die
  URL wird nie geloggt (`WakeDecision.Send.toString()` lässt sie weg); geloggt werden Fingerabdruck, Proxy-Typ und
  HTTP-Status bzw. der Name der Ausnahme.
  - **Direkt und über HTTP-Proxy:** `HttpsURLConnection` der Plattform (Typ der Verbindung noch einmal geprüft),
    keine Caches. Der HTTP-Proxy bekommt `CONNECT <Hostname>:<Port>` und löst den Namen selbst auf.
  - **Über SOCKS5:** Hier löst das Gerät den Namen der Push-URL **nicht** auf (sonst ginge die DNS-Anfrage am Proxy,
    etwa Tor, vorbei; ob Androids `HttpURLConnection` das täte, war nicht zu prüfen). Toxi baut die Verbindung
    selbst: `Socket(proxy)` und `connect(InetSocketAddress.createUnresolved(host, port))`, dann schickt
    `java.net.SocksSocketImpl` den Hostnamen an den Proxy (SOCKS5-Adresstyp 3). Darüber TLS mit der
    Standard-`SSLSocketFactory` von `HttpsURLConnection` (die der Plattform), `createSocket(socket, host, port,
    true)`, SNI aus dem Hostnamen (bei einer IP-Adresse keins, RFC 6066), `endpointIdentificationAlgorithm =
    "HTTPS"` (Zertifikat wird im Handshake gegen den Hostnamen geprüft), Handshake ausdrücklich. Auf Android prüft
    zusätzlich der Standard-`HostnameVerifier` der Plattform; auf der JVM der Tests nicht, weil dessen Standard
    dort jeden Namen ablehnt (die Prüfung im Handshake ist dort die eine). Danach eine minimale HTTP/1.1-Anfrage
    (Ziel = Pfad und Query der URL unverändert, `Host` mit Port nur, wenn nicht 443, dieselben Header, `Connection:
    close`). Pfad und Host-Header dürfen nur druckbares ASCII ohne Leerzeichen enthalten, sonst wird nicht
    aufgerufen. Von der Antwort wird nur die Statuszeile ausgewertet (`HTTP/1.0` oder `1.1`, dreistelliger
    Status; anderes → `ProtocolException`, Zeilen höchstens 1024 Zeichen). Kopf und Body werden bis
    `Content-Length` (höchstens 16 KiB, bis zur Frist) verworfen, damit ein Server, der die Verbindung offen hält,
    den Aufruf nicht bis zum Lesezeitlimit festhält. Frist wie oben: Ein Wächter schließt den Socket.
- **Anruf:** toxcore kann keinen Freund anrufen, der offline ist; bisher war der Knopf dann gesperrt. Mit
  zugestimmter URL ist er aktiv („<Name> aufwecken“), ruft die URL auf und sagt per Toast, was geschah (aufgerufen,
  vor weniger als einer Minute schon, Tox pausiert, Proxy unvollständig, inzwischen online). Es wird **kein** Anruf
  gestartet. Den Wartebildschirm des Vorschlags, der automatisch anruft, sobald der Freund online ist, gibt es nicht;
  der Nutzer ruft selbst an. Die Rückfrage „Anruf bestätigen“ gilt dem Anrufen und wird beim Aufwecken nicht gestellt.
- **Datei:** Solange der Kontakt offline ist, lässt sich keine Datei anhängen (Knopf gesperrt, unverändert). Das
  Aufwecken in `createFt` greift daher nur, wenn der Kontakt zwischen Auswahl und Senden offline geht.
- **Einstellungen → Hintergrund** (nach „Allgemein“): `PowerManager.isIgnoringBatteryOptimizations(packageName)` →
  „Akku-Optimierung ist für Toxi aus/an“ (bzw. „Android sagt nicht …“, wenn es keinen `PowerManager` gibt), neu
  gelesen in `onResume`. Die Zeile darunter öffnet `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`;
  `ActivityNotFoundException`/`SecurityException` → Snackbar „Android konnte die Einstellungen … nicht öffnen“.
  **Keine** Berechtigung `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, kein Direktdialog. Text: Toxi bleibt über seinen
  Vordergrunddienst erreichbar (dauerhafte Benachrichtigung); mit Akku-Optimierung können Android oder der Hersteller
  ihn trotzdem beenden, dann ist Toxi offline, bis es wieder läuft; es ist kein Push-Server beteiligt.

**Tests (84 neue Unit-Tests).**
- `PushUrlTest` (domain, 13): Paket-ID, 0/1000/1001 Bytes, UTF-8, Schemata, Steuer-, Leer- und Formatzeichen,
  Host (auch Nicht-ASCII), Benutzerangabe, Port.
- `ToxWrapperIntegrationTest` (+1, echtes toxcore): Alice schickt Bob Paket 181 mit einer 1000-Byte-URL und danach
  ein leeres; beides kommt unverändert an.
- `SchemaMigrationTest` (2, Robolectric): Datenbank v5 aus `5.json` gebaut und mit Room und allen Migrationen
  geöffnet (Room vergleicht das Ergebnis mit den Entities); Hash in `6.json` gleich dem einer frischen Datenbank.
  Gegenprobe: Migration ohne eine der Spalten → Test rot.
- `PushUrlStoreTest` (13, Semantik der drei Spalten): u. a. abgelehnt bleibt abgelehnt, wenn dieselbe URL wieder
  kommt; danach ist eine andere URL ein neues Angebot; Entfernen zählt als Ablehnung und nennt die gezeigte URL;
  „Wieder fragen“ bietet selbst nichts an; leeres Paket lässt die Ablehnung stehen. `PushUrlReceiveTest` (5, vom
  `ToxEventListener` bis in die Datenbank, Logs ohne URL).
- `HttpsWakeTransportTest` (19): echte Netzwerkwege des JDK gegen lokale HTTPS-Server mit zur Testzeit erzeugten
  Zertifikaten (eins für `localhost`/`127.0.0.1`, eins für `wrong.example`), denen nur die Test-JVM vertraut.
  - Direkt: Methode, Header, Body, Pfad, keine Cookies und keine Anmeldedaten; 302 wird nicht verfolgt; 500 und eine
    1-MiB-Antwort; http/ftp/file abgewiesen (auch mit SOCKS-Proxy), ohne dass Server oder Proxy etwas sehen; fremdes
    Zertifikat und Zertifikat für einen anderen Host scheitern; niemand hört zu; tröpfelnde Antwort endet an der
    Frist.
  - HTTP-Proxy: Der Mitschnitt zeigt `CONNECT localhost:<Port> HTTP/1.1`, also den Hostnamen, keine IP.
  - SOCKS5-Proxy (mitgeschnitten, Adresstyp wird protokolliert): Der Proxy bekommt den Namen `localhost`
    (Adresstyp 3), eine IP-Adresse als Host geht als Text an den Proxy und wird gegen das Zertifikat geprüft; der
    Kopf der Anfrage Zeile für Zeile (Ziel mit Prozentkodierung und Query unverändert, `Host`, `Connection:
    close`); 302/500/1 MiB; fremdes Zertifikat und Zertifikat für einen anderen Host scheitern; kaputte
    Statuszeilen (`HELLO`, `HTTP/1.1 OK`, `HTTP/2 200`, leer) → `ProtocolException`; ein Server, der die
    Verbindung offen hält, hält den Aufruf nicht fest; ein stummer Server endet an der Frist (`deadline`);
    tröpfelnde Antwort; toter Proxy.
  - Gegenprobe: mit aufgelöster Adresse (`InetSocketAddress(host, port)`) statt unaufgelöster wurden die beiden
    Tests zum Hostnamen am SOCKS-Proxy rot.
  Einen http-Weg für Tests gibt es im Programm nicht: Die Tests nehmen den Produktionsweg über TLS.
- `FriendWakerTest` (13): offline + zugestimmt, online, nicht zugestimmt/abgelehnt/entfernt, Antworten aus dem
  Profil gelten nur für die gezeigte URL (Ablehnen, erneut geschickt und nicht angeboten, „Wieder fragen“, erneut
  angeboten, Zustimmen, Entfernen), kein Kontakt, 60 s je Kontakt, VPN pausiert/aktiv, SOCKS- und HTTP-Proxy,
  unvollständiger Proxy, nicht-https beim Senden, Prozentkodierung, keine URL im Log.
- `ChatViewModelTest` (+3: Zustand des Anruf-Knopfs, Aufwecken ohne Anruf, Nachricht weckt auch in der
  Warteschlange), `ChatScreenTest` (+4: Anruf-Knopf weckt ohne Anruf; Hinweis auf ein Angebot mit „Prüfen“ →
  Profil, Bilder EN hell und DE dunkel; ohne Angebot kein Hinweis), `ContactProfileScreenTest` (+8: ohne URL kein
  Abschnitt, Angebot, Zustimmung, Ablehnung mit „Wieder fragen“, ältere Ablehnung neben neuerer URL nicht gezeigt;
  Bilder EN/DE), `SettingsScreenTest` (+2, Bilder EN/DE),
  `SettingsViewModelTest` (+1, `PowerManager` von Robolectric, Wert ändert sich nach Rückkehr).
- Gerätetests `DatabaseMigrationTest.migrate_5_to_6` (alle drei Spalten NULL) und `EncryptedDatabaseTest` (bis v6):
  **nur kompiliert**, nicht gelaufen.

Bilder in `docs/modernization/evidence/t5/`: `contact-profile-push-url.jpg` (Angebot EN, Angebot DE, zugestimmt DE
dunkel), `settings-background.jpg` (EN hell „an“, DE dunkel „aus“), `chat-wake-offer-and-declined.jpg` (Hinweis
im Chat EN hell und DE dunkel, abgelehnte Adresse mit „Wieder fragen“ im Profil EN).

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: 676 Unit-Tests (app 500, core 80, domain 96), 0 übersprungen, 0 fehlgeschlagen |
| `assembleRelease` (unsigniert) | 16 418 777 Bytes |
| Lint | app 0 Fehler, 13 Warnungen (keine in den Dateien dieses Abschnitts außer der alten `StaticFieldLeak`-Meldung zum `Context` von `ChatViewModel`/`SettingsViewModel`); domain 0 Fehler, 1 Warnung (alt); core keine |
| ktlint | sauber |
| `reuse lint` | konform (983 Dateien mit Urheber- und Lizenzangabe) |
| Gerätetests | kompiliert (`:app:` und `:core:compileDebugAndroidTestKotlin`), **nicht gelaufen** (kein Gerät/Emulator) |

**Offen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator, kein Test gegen TRIfA.** Ob und wann TRIfA Paket 181 an Toxi schickt und ob
  ein echter Push-Dienst auf den Aufruf reagiert, ist nicht beobachtet; geprüft ist der Empfang zwischen zwei
  toxcore-Instanzen und der Aufruf gegen lokale Server.
- Androids `HttpURLConnection` (OkHttp-basiert) ist **nicht gelaufen**, nur das des JDK. Die Frist für den Kopf der
  Antwort beruht dort auf `disconnect()` aus einem anderen Thread; auf Android nicht geprüft.
- Der SOCKS-Weg ist **auf Android nicht gelaufen**: Androids `SocksSocketImpl` (aus OpenJDK übernommen) und
  Conscrypt (SNI, `endpointIdentificationAlgorithm`, Standard-`HostnameVerifier`) sind nur auf der JVM mit deren
  Gegenstücken geprüft.
- Eine Zwischenantwort `1xx` (Toxi schickt kein `Expect`) würde über SOCKS als Antwort gewertet, nicht übersprungen.
- Die Push-URL kann auf jede HTTPS-Adresse zeigen, auch auf eine IP-Adresse oder ein Gerät im lokalen Netz. Toxi
  zeigt sie vor der Zustimmung vollständig an, kann aber nicht prüfen, wem sie gehört.
- Gemerkt wird nur die zuletzt abgelehnte URL je Kontakt: Lehnt der Nutzer A und danach B ab, wird A wieder
  angeboten, wenn der Kontakt sie schickt.
- Kein Wartebildschirm beim Anruf (siehe oben). Das 60-s-Limit lebt im Speicher; nach einem Neustart des Prozesses
  ist ein sofortiger Aufruf wieder möglich.
- **Teil 2 offen:** Toxi selbst per UnifiedPush wecken lassen und eine eigene Push-URL (Paket 181) an Kontakte
  schicken.
- Für die Zusammenführung: Die Datenbank geht auf Version 6 (Migration 5 → 6, `6.json`). Hat ein anderer Zweig
  inzwischen eine eigene Version 6, muss eine der beiden Migrationen umnummeriert werden. `TestGraph` erzeugt
  `EventListenerCallbacks` jetzt als eigenes Feld und hat `wakeTransport`/`friendWaker`; `ChatViewModel` hat einen
  Konstruktorparameter mehr.

**Stand auf `main` nach dem Zusammenführen von T5 Teil 1 (§21), C2 (§22) und der Statusleisten-Korrektur
(Merge `7b69ab73`):** `./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks` → BUILD SUCCESSFUL
(17 min 38 s, 523 Tasks ausgeführt); Unit-Tests **702/702** (app 526, core 80, domain 96, 0 übersprungen); Lint
0 Fehler, 13 Warnungen; Release-APK (unsigniert) 16 457 011 Bytes, Test-APK 1 182 641 Bytes; ktlint sauber;
`reuse lint` konform. Instrumentierte Tests (u. a. Migration 5→6) nur kompiliert, **nicht ausgeführt**.
Statusleiste: Sie ist durchsichtig über dem App-Hintergrund; ihre Symbole waren immer hell, bei Tag also hell auf
hell. Jetzt folgen sie dem Hell/Dunkel-Modus (`android:windowLightStatusBar`, Nachtwert `false`; `StatusBarTest`,
2 Tests). Nicht auf einem Gerät angesehen.

## 22. C2: Startbildschirm (SplashScreen-API)

**Bibliothek.** `androidx.core:core-splashscreen` **1.2.0**, das aktuelle stabile Release (laut `maven-metadata.xml`
auf Google Maven; 1.1.0 kam nie über `rc01` hinaus), Apache-2.0. Sie bringt nichts Neues mit: ihre Abhängigkeiten
`appcompat-resources` und `annotation` sind in höheren Versionen schon da (`:app:checkLicenseInventory` grün).
Eingetragen in `components.json` (`androidx-core-splashscreen`), `NOTICE.md` mit `:app:generateNotice` neu erzeugt.
Attribute und Aufrufe stammen aus den Quellen und Ressourcen des AAR (`SplashScreen.kt`, `res/values*`), das
Verhalten des Systems ab Android 12 aus den AOSP-Quellen (`SplashscreenContentDrawer`, `SplashscreenWindowCreator`,
`Task.getStartingWindowInfo`, `ActivityRecord`, `android.window.SplashScreen`).

**Aufbau.**
- `Theme.Toxi.Starting` (`res/values/splash.xml`) ist im Manifest das Theme von `MainActivity`; die neun
  Launcher-Aliase erben es, denn ein `<activity-alias>` hat kein eigenes Theme. Hintergrund `#08090D`, die
  Nachtfläche der App (Neon Noir), `postSplashScreenTheme = @style/AppTheme`. `MainActivity.onCreate` ruft als
  Erstes `installSplashScreen()` und wechselt damit vor `super.onCreate` auf das App-Theme.
- **Symbol ab Android 12:** Das Theme nennt **keins** (`android:windowSplashScreenAnimatedIcon = @null`,
  `values-v31`). Dann nimmt das System das Symbol der gestarteten Komponente (`SplashscreenContentDrawer`:
  `mHighResIconProvider.getIcon(mActivityInfo, …)`, `mActivityInfo` = `targetActivityInfo` = `activity.info` des
  `ActivityRecord`, beim Alias dessen `ActivityInfo` mit eigenem `icon`). Vom Launcher aus ist das der Alias der
  gewählten Variante (`Settings.appIcon`): der Startbildschirm zeigt die Variante, ohne Code.
- **Grenze ab Android 12:** Startet `MainActivity` nicht über den Launcher (Link `tox:`, Teilen aus einer anderen
  App), ist es `MainActivity` selbst; die hat kein eigenes Symbol, also das der Anwendung, die Standardvariante
  Cyan-Magenta. Aus einer Benachrichtigung zeigt Android 12+ ohnehin kein Symbol, nur die Fläche
  (`ActivityRecord.shouldUseSolidColorSplashScreen`, Start aus SystemUI).
- **Unter Android 12 (7.0–11)** zeichnet das System den Fensterhintergrund des Themes, den die Bibliothek aus
  Hintergrund und `windowSplashScreenAnimatedIcon` baut (`compat_splash_screen_no_icon_background`), bevor Code der
  App läuft. Ein Theme ist für alle Aliase dasselbe, die gewählte Variante kann dort **nicht** erscheinen. Ehrlicher
  Ersatz: das Zeichen in seiner einfarbigen Form (`ic_launcher_monochrome`, die Form, die Android für Designsymbole
  nimmt), weiß auf `#08090D`, statt einer Farbe, die der Nutzer womöglich nicht gewählt hat.
- **Hell/Dunkel.** Das System zeichnet den Startbildschirm, bevor `App.onCreate` die Einstellung an AppCompat
  gibt, und AppCompat 1.8.0 reicht sie nicht an das System weiter (kein Aufruf von
  `UiModeManager.setApplicationNightMode` in den Klassen des AAR). Darum:
  - Das Theme im Manifest ist dunkel, wie die App nach der Installation (Standard „dunkel“).
  - **Android 13+:** `SplashScreen.setSplashScreenTheme` – das System merkt sich den Namen eines Themes und nimmt
    es ab dem nächsten Start. `MainActivity.onStop` (auch beim Neuaufbau nach einem Wechsel der Einstellung) gibt
    `Theme.Toxi.Starting.Light` (Fläche `#FAFAFD` = Tageshintergrund), `Theme.Toxi.Starting.DayNight` („System
    folgen“: `toxiBackground` im Modus des Geräts) oder `ID_NULL` (dunkel = Manifest) weiter, und nur, wenn es sich
    geändert hat (`ui/splash/StartScreen.kt`; gemerkt in den SharedPreferences `start_screen`, die nur diesen Namen
    enthalten). Die Namen der Themes dürfen sich nicht mehr ändern (`values-v33/splash.xml` sagt das).
  - **Android 7.0–12L:** immer dunkel. Wer „hell“ (oder „System folgen“ bei hellem Gerät) eingestellt hat, sieht
    dort dunkel, dann die helle App.
  - Bewusst **nicht** genommen: `UiModeManager.setApplicationNightMode` (ab 12). Es ändert die Konfiguration des
    ganzen Prozesses (auch Application-Context, Benachrichtigungen), weit über den Startbildschirm hinaus.
- **Wie lange.** `keepStartScreen` (`ui/splash/StartScreen.kt`) ist die ganze Regel; `MainActivity` fragt sie vor
  jedem Bild, das sie zeichnen würde (`setKeepOnScreenCondition`, nichts blockiert den Hauptthread). Der
  Startbildschirm bleibt nur, solange über die Datenbank noch entschieden wird (`DatabaseStartup.decided == null`,
  das Entscheiden läuft auf seinem Thread) und die Activity nichts zu zeigen hat als die leere Fläche, die sie bisher
  dafür hatte. Er geht, sobald die Entscheidung da ist (App oder der Bildschirm, der sagt, warum nicht), sofort bei
  einer Umwandlung der alten Datenbank (die erklärt ihr eigener Bildschirm) und spätestens nach
  `OPENING_NOTICE_DELAY_MS` (500 ms), wenn die Activity „Datenbank wird geöffnet …“ anzeigt; die Konstante ist
  dafür `internal` statt `private`. Ist die Datenbank beim Start schon entschieden (Normalfall), gibt es keine
  Bedingung: der Startbildschirm geht mit dem ersten Bild der App. Keine feste Zeit, nichts zur Zierde.
- **Keine Animation.** Kein `setOnExitAnimationListener`, kein animiertes Symbol, kein Fortschritt. Was Android
  12+ beim Entfernen selbst tut, kommt vom System; Toxi fügt nichts hinzu (also auch nichts, was „Animationen
  entfernen“ übergehen könnte).
- **Nichts bleibt zurück.** `MainActivity` startet im Startbildschirm-Theme und legt `AppTheme` darüber. Was
  `Theme.SplashScreen` setzt und AppCompat offen lässt, bliebe sonst im Fenster der App stehen; der Test hat es
  gefunden: unter Android 12 `android:opacity = opaque` (wirkt auf **jede** `layer-list` ohne eigene Angabe) und
  `android:fitsSystemWindows`, mit SDK 36 bei Tag `android:windowLightNavigationBar = true`, je nach Version
  `windowLayoutInDisplayCutoutMode` und `enforce…BarContrast`. Neu: `Platform.AppTheme` (Elter von
  `Base.AppTheme`, `values*/themes_window.xml`) setzt genau diese auf `@null` („nicht gesetzt“), das App-Theme
  verhält sich also wie vorher.

**Tests (Robolectric, 24 Läufe in zwei Klassen, alle grün):**
- `StartScreenTest` (10 Tests, 14 Läufe): die Regel `keepStartScreen` (0 und 499 ms bleiben, ab 500 ms nicht mehr;
  Umwandlung, bereite, unlesbare und unverschlüsselte Datenbank nie); welche Einstellung welches Theme gibt; dass
  `StartScreenTheme` nur bei einer Änderung übergibt (auch nach gelöschten Daten noch einmal); dass die Flächen die
  Hintergründe der App sind; Android 36: Hintergrund `#08090D` im Attribut der Plattform und der Bibliothek, **kein**
  Symbol im Theme, `postSplashScreenTheme = AppTheme`; Android 13+: helles Theme `#FAFAFD`, „System folgen“ bei Tag
  `#FAFAFD` und bei Nacht `#08090D`; Android 11 (SDK 30): Symbol `ic_launcher_monochrome`, Fensterhintergrund der
  Bibliothek, als Bild gezeichnet und Pixel geprüft (Ecken `#08090D`, weißes Zeichen nur im sichtbaren Kreis von
  192 dp); „nichts bleibt zurück“: jedes Attribut aus `android.R.attr` und der Bibliothek in `AppTheme` allein und
  in Startbildschirm + `AppTheme` gleich, mit SDK 28, 30, 31, 36 und nachts 30, 36 (ohne die Attribute, die nur
  den Startbildschirm betreffen).
- `StartScreenLaunchTest` (7 Tests, 10 Läufe): `MainActivity` und alle Aliase haben das Startbildschirm-Theme,
  jeder Alias das Symbol seiner Variante, die Anwendung Cyan-Magenta; mit SDK 30 und 36 echter Start von
  `MainActivity` (mit `FakeDatabaseStartup`): bereite Datenbank → App sofort, Theme danach `AppTheme`;
  Entscheidung offen → Startbildschirm bleibt (das Bild wird abgesagt), Entscheidung da → App; Entscheidung dauert
  → nach 500 ms (Uhr von Robolectric) „Opening the message database…“; Umwandlung und unlesbare Datenbank sofort
  sichtbar; Verlassen der App merkt sich für hell, „System folgen“ und dunkel den richtigen Namen (ob das System
  das Theme beim nächsten Start nimmt, kann Robolectric nicht zeigen).
- Bilder (in `app/build/outputs/screenshots`, verkleinert in `docs/modernization/evidence/c2/`):
  `start-screen-before-android-12.jpg` (so, wie die Bibliothek den Fensterhintergrund unter Android 12 baut,
  411×891 dp) und `start-screen-android-12-variants.jpg`. Das zweite ist eine **Näherung**: Ab Android 12 zeichnet
  das System, nicht die App; der Test legt die neun Launcher-Symbole in einen Kreis von 160 dp (die Größe eines
  Symbols mit Hintergrund laut Android-Doku) auf die Fläche.

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (14 min 30 s); 616 Unit-Tests (app 454, core 80, domain 82), 0 übersprungen, 0 fehlgeschlagen. Danach die Lint-Korrektur unten; zweiter `build` grün (1 min 24 s, gleicher Bytecode, Tests daher aktuell) |
| `assembleRelease` (unsigniert) | 16 421 547 Bytes (+37 098 gegenüber §20) |
| Lint | app 0 Fehler, 13 Warnungen (dieselben wie in §20; der erste Lauf meldete zusätzlich `InlinedApi` für `Resources.ID_NULL`, jetzt `ResourcesCompat.ID_NULL`); domain 1 Warnung (alt); core, tox4j keine |
| ktlint | sauber |
| `reuse lint` | konform (975 Dateien mit Urheber- und Lizenzangabe) |

**Offen / nicht verifiziert:**
- **Beschnittener Schriftzug (Frage an den Product Owner):** In der Nachbildung für Android 12+
  (`evidence/c2/start-screen-android-12-variants.jpg`) schneidet die Kreismaske den Schriftzug „TOXI“ des
  Vordergrunds ab: Die Grafik reicht über die sichere Zone adaptiver Symbole (die inneren 66 von 108 dp) hinaus.
  Dasselbe gilt für runde Launcher-Masken. Abhilfe wäre ein Vordergrund mit dem Zeichen ohne Schriftzug oder
  verkleinert in der sicheren Zone; ein eigenes Startbild würde auf Android 12+ die gewählte Variante verlieren.
- **Kein Lauf auf Gerät oder Emulator.** Wie Android 12+ den Startbildschirm wirklich zeichnet (Symbol des Alias,
  Größe, Maske des Herstellers, hell/dunkel nach `setSplashScreenTheme`), ist aus den AOSP-Quellen gelesen, nicht
  beobachtet; Hersteller-Launcher können anders starten. Auch ob ein Launcher nach dem Wechsel der Variante den
  neuen Alias startet, ist ungeprüft (gilt für das Symbol im Launcher genauso).
- Android 7.0–11: immer das einfarbige Zeichen; Android 7.0–12L: immer dunkel (siehe oben).
- Ein Verlauf (PRODUCT_VISION: Verläufe „an Marken-Momenten (Splash, …)“) geht nicht: `windowSplashScreenBackground`
  ist ab Android 12 eine einzelne Farbe; unter 12 wäre ein Verlauf möglich, sähe dann aber anders aus als ab 12.
- Das Merken für `setSplashScreenTheme` liest beim ersten `onStop` eine kleine Datei (`start_screen`) auf dem
  Hauptthread, wie die Einstellungen beim Start der App; das Schreiben geht mit `apply()` im Hintergrund.
- Nebenbefund, nicht geändert: `AppTheme` setzt `windowLightStatusBar` nicht und die Statusleiste ist durchsichtig.
  Bei Tag stehen die (hellen) Symbole der Statusleiste damit überall dort auf hellem Grund, wo keine dunkle Leiste
  dahinter liegt. Kein Code der App setzt sie anders; nicht auf einem Gerät angesehen.
- Navigation (Leiste unten oder Seitenleiste) bleibt offen: Frage an den Product Owner. Onboarding als eigene
  Seiten gibt es nicht.

## 23. T5 Teil 2: Toxi per UnifiedPush weckbar

Ziel (E9, T5 Teil 2): Toxi selbst lässt sich **auf Wunsch** über UnifiedPush wecken. Standard bleibt „Immer online
(Vordergrunddienst)“; wer nichts ändert, merkt nichts davon. Im Modus „Aufwecken per UnifiedPush“ läuft `ToxService`
(und damit Tox) nur, solange Toxi gebraucht wird, und danach etwa 3 Minuten; dazwischen ist Toxi offline. Kontakte
bekommen die Push-Adresse in Paket 181 (GEMP), wie TRIfA sie schickt. Toxi selbst kontaktiert dafür keinen Server:
Die Verteiler-App (etwa ntfy) hält die Verbindung zu ihrem Push-Server, liefert die Adresse und stellt Push-Nachrichten
zu.

**Grundlage.** GEMP wie in §21. Jeder Aufruf des Connectors stammt aus seinen Quellen (Sources-JAR 3.3.6) und dem AAR
(Manifest, `classes.jar`, POM): `UnifiedPush.getDistributors`, `getSavedDistributor`,
`tryUseCurrentOrDefaultDistributor`, `register(context, instance, messageForDistributor)`, `unregister(context,
instance)` und `PushService` mit `onNewEndpoint`, `onMessage`, `onRegistrationFailed`, `onUnregistered`,
`onTempUnavailable`. Wie TRIfA Paket 181 schickt und liest, aus seinen Quellen (Zweig `zoff99/dev003`:
`MainActivity.java`, `HelperRelay.java`, `TRIFAGlobals.java`, gelesen am 2026-12-08).

**Abhängigkeiten** (in `components.json`; `NOTICE.md` mit `:app:generateNotice` neu erzeugt; `checkLicenseInventory`
und `checkNotice` grün):
- `org.unifiedpush.android:connector` **3.3.6**, Apache-2.0. Das AAR enthält auch Web-Push-Code aus Tink
  (`com.google.crypto.tink.apps.fixed_webpush`, „Copyright 2017 Google Inc.“, Apache-2.0); der Eintrag nennt ihn. Das
  Manifest des AAR bringt `WAKE_LOCK` (hatte Toxi schon), `<queries>` für die Aktionen `LINK`, `REGISTER` und
  `UNREGISTER` der Verteiler-Apps, die nicht exportierte `LinkActivity` und zwei **exportierte** Komponenten (siehe
  Härtung).
- Der POM des Connectors verlangt zur Laufzeit `com.google.crypto.tink:tink` 1.24.0, die JVM-Variante; deren POM zieht
  `protobuf-java`, `google-http-client`, `conscrypt-openjdk-uber`, `gson`, `jsr305` und `error_prone_annotations`
  nach. Toxi schließt sie aus (`exclude(group = "com.google.crypto.tink", module = "tink")`) und nimmt
  **`com.google.crypto.tink:tink-android` 1.24.0**, dieselbe Version als Android-Variante. Sie enthält protobuf-javalite
  4.33.6 unter `com.google.crypto.tink.shaded.protobuf` (BSD-3-Clause), daher im Eintrag „Apache-2.0 AND
  BSD-3-Clause“ mit dem Lizenztext von protobuf.
- Neu im Release-Graphen (`:app:dependencies`, `releaseRuntimeClasspath`) außerdem, über `tink-android`: `gson` 2.13.2
  und `jsr305` 3.0.2 (beide Apache-2.0); `error_prone_annotations` steigt von 2.15.0 auf 2.41.0 (Apache-2.0). Kein
  `protobuf-java`, kein zweites Tink. `checkReleaseDuplicateClasses` grün, R8 (`minifyReleaseWithR8`) ohne „Missing
  class“.

**Aufbau** (`app/src/main/kotlin/wake/`).
- **Speicher:** `WakeUpStore`, eigene SharedPreferences `wake_up`, **keine** Datenbank-Migration: die Wahl
  (`AlwaysOnline`, Standard, oder `UnifiedPush`), die Push-Adresse (nur eine, die `pushUrlProblem` aus §21 annimmt:
  https, Host, höchstens 1000 Bytes UTF-8 …), der Stand der Registrierung mit dem Grund eines Fehlschlags und die
  öffentlichen Schlüssel der Kontakte, die eine Adresse bekommen und noch nicht zurückgezogen bekommen haben.
  Push-Dienst und Vordergrunddienst lesen ihn, bevor die Datenbank offen ist. Die Adresse wird nie geloggt (wer sie
  hat, kann das Gerät wecken).
- **Einstellungen → Hintergrund → Erreichbarkeit:** zwei Optionen, „Immer online (Vordergrunddienst)“ (Standard) und
  „Aufwecken per UnifiedPush“. Ohne Verteiler-App (`getDistributors`, ohne Toxi selbst) ist die zweite gesperrt, und
  ein Text sagt, was fehlt: eine UnifiedPush-Verteiler-App wie ntfy; Toxi betreibt keinen eigenen Server. Vor dem
  Einschalten ein Dialog mit den Folgen: wann Toxi läuft und dass die dauerhafte Benachrichtigung dazwischen
  verschwindet; dass jeder Kontakt, der online kommt, die Adresse bekommt und daran den Push-Server sieht; dass jeder,
  der sie hat, das Telefon wecken, darüber aber nichts lesen kann (Toxi beachtet den Inhalt nicht); dass der Push-Server
  sieht, wann geweckt wird, Nachrichten aber nie über ihn laufen; dass Kontakte ohne Unterstützung (fast alle außer
  TRIfA und Toxi) Toxi nur erreichen, solange es online ist, und TRIfA nur Adressen einiger Push-Server aufruft; dass
  Toxi selbst keinen Server kontaktiert; was geschieht, wenn Android den Start verweigert; mit Passwort, dass ein
  Aufwecken Toxi nicht entsperren kann; dass Android nach der Verteiler-App fragen kann. Erst „Einschalten“ ändert
  etwas. Danach zeigt der Abschnitt die Verteiler-App und den Stand (wartet; registriert, mit dem Host des
  Push-Servers; fehlgeschlagen, mit Grund; Adresse wird nicht weitergegeben; beendet; Server vorübergehend nicht
  erreichbar), bei „fehlgeschlagen“, „nicht weitergegeben“ und „beendet“ mit „Erneut registrieren“ (ohne zweiten
  Dialog). Die drei Hinweise zur Akku-Optimierung haben je eine Fassung für den Weckmodus. Neu gelesen in `onResume`
  und bei jeder Änderung im Speicher.
- **Einschalten** (`WakeUpSwitch.turnOn`): Komponenten des Connectors einschalten, Stand „wartet“,
  `tryUseCurrentOrDefaultDistributor` (gespeicherte oder Standard-Verteiler-App; bei mehreren ohne Standard zeigt der
  Connector seine eigene Auswahl), dann `register(context, INSTANCE_DEFAULT, "Toxi")`. Wird keine gewählt, bleibt
  alles wie vorher (Snackbar). Endet Toxi während der Auswahl, fällt es beim nächsten Start des Dienstes auf „Immer
  online“ zurück. Bis eine https-Adresse da ist, bleibt Toxi online: Offline gehen darf es nur mit Wahl **und**
  Adresse (`WakeUpStore.wakesUp`), damit das Einschalten Toxi nie stillschweigend unerreichbar macht.
- **Ereignisse der Verteiler-App** (`ToxiPushService` erbt `PushService` des Connectors, nicht exportiert; die Logik
  in `PushEvents`): beachtet nur für die Standard-Instanz und nur, solange der Weckmodus gewählt ist. Neue Adresse:
  https → gespeichert, „registriert“, an alle Kontakte, die online sind; sonst nicht gespeichert, eine frühere Adresse
  verworfen, Stand „wird nicht weitergegeben“, und Kontakte, die eine hatten, werden gebeten, sie zu vergessen.
  Registrierung beendet (auch: Verteiler-App deinstalliert) → ebenso zurückgezogen. Fehlschlag → Grund in den
  Einstellungen, eine Adresse von vorher bleibt. Server vorübergehend nicht erreichbar → nur Anzeige.
- **Weitergabe** (`PushAddressSharer`): `decideShare` (reine Funktion): Weckmodus und https-Adresse → Paket 181 mit der
  Adresse; sonst, falls der Kontakt eine Adresse haben kann → das leere Paket 181; sonst nichts. `pushAddressPacket`:
  Byte 181, dann die Adresse in UTF-8, höchstens 1000 Bytes. Gesendet, sobald toxcore einen Kontakt als online meldet
  (wie TRIfA; auch beim Wechsel zwischen UDP und TCP), und nach jeder Änderung der Adresse an alle, die online sind,
  über `tox_friend_send_lossless_packet`
  (`Tox.sendLosslessPacket`, neu offen für Tests). Nur bei `Success` gilt der Kontakt als „hat die Adresse“; nach dem
  leeren Paket mit `Success` (oder wenn es den Freund nicht mehr gibt) wird er vergessen. Im Log nur Fingerabdruck und
  Ergebnis.
- **Ausschalten** (`turnOff`): `UnifiedPush.unregister`, Wahl zurück auf „Immer online“, Adresse und Stand gelöscht,
  Komponenten aus, das leere Paket an alle, die die Adresse haben können und online sind; die übrigen bekommen es,
  wenn sie das nächste Mal online sind, während Toxi läuft.
- **Laufzeit** (`decideLifetime`, reine Funktion; Zustand in `WakeKeeper`, Schleife in
  `ToxService.keepOnlineWhileNeeded`): Ohne Weckmodus oder ohne Adresse bleibt der Dienst immer, wie bisher. Im
  Weckmodus bleibt er, solange die App auf dem Bildschirm ist (gestartete Activities, `ActivityLifecycleCallbacks`),
  ein Anruf läuft oder klingelt oder eine Dateiübertragung läuft (`FileTransferDao.countRunning`, alle 15 s gefragt,
  solange nur sie Toxi hält), und danach `WAKE_WINDOW_MS` = 3 min nach dem letzten Anlass: App verlässt den
  Bildschirm, Anruf oder Übertragung endet, Push-Nachricht, Start des Dienstes, eingehende Nachricht,
  Freundschaftsanfrage, Datei oder Anruf. Dann `tox.stop()` und `stopSelf()`; Uhr `elapsedRealtime`. Kommt die App
  zurück, nachdem der Dienst für das Fenster gestoppt hat, wartet `MainActivity.onStart`, bis Tox gestoppt ist, und
  startet es wieder (mit Passwort oder unvollständigem Proxy übernimmt die Kontaktliste, die danach fragt).
- **Push-Nachricht** (`WakeKeeper.onPush`): Ihr Inhalt wird nicht beachtet. Höchstens alle 30 s beginnt eine Nachricht
  ein neues Fenster, die anderen werden ignoriert. Läuft der Dienst, verlängert sie nur das Fenster; sonst
  `startForegroundService`. Verweigert Android das (`ForegroundServiceStartNotAllowedException` ab Android 12, oder
  `SecurityException`), kommt eine Benachrichtigung „Toxi wurde geweckt und ist noch offline“ – „Vielleicht will dich
  jemand erreichen …“ (Kanal „Verpasstes Aufwecken“), die Toxi öffnet. Sie sagt nicht, dass ein Kontakt geschrieben
  hat: Wecken kann jeder, der die Adresse hat. Ebenso, wenn der Dienst für eine Push-Nachricht startet und Tox nicht
  von selbst starten kann; mit Passwort mit eigenem Text. `notifyToOpenToxi` (§17) zeigt den Text aufgeklappt jetzt
  ganz (`BigTextStyle`), auch bei den Benachrichtigungen zur Datenbank.
- **Registrierung erneuern:** Jeder Start des Dienstes, der nicht von einer Push-Nachricht kommt, ruft `register`
  erneut auf, wie der Connector es empfiehlt; `getSavedDistributor` bemerkt dabei auch eine deinstallierte
  Verteiler-App (der Connector meldet dann „beendet“).
- **Härtung:** Der Connector bringt zwei exportierte Komponenten mit: `MessagingReceiverImpl` (der Empfänger für die
  Verteiler-App) und `RaiseToForegroundService` (an den eine Verteiler-App bindet, um Toxi für die Zustellung kurz in
  den Vordergrund zu heben). Toxis Manifest setzt beide auf `android:enabled="false"` (beim Empfänger mit
  `tools:replace`, weil die Bibliothek `true` setzt). `PushComponents.setEnabled` schaltet sie mit
  `setComponentEnabledSetting` nur ein, solange der Weckmodus gewählt ist, und gleicht sie bei jedem Start des Dienstes
  der Wahl an. Im Release-Manifest (aapt2) nachgesehen: beide `enabled=false`, `ToxiPushService` `exported=false`. Aus
  den Quellen: Der Empfänger beachtet nur Ereignisse mit einem Token, das der Connector bei der Registrierung vergeben
  hat; `PushService.PushBinder` nimmt nur Aufrufe aus der eigenen UID an.
- **Unverändert:** der Start beim Hochfahren (`BootReceiver` startet `ToxService`; im Weckmodus zählt der Start als
  Anlass, nach 3 min geht Toxi offline), die Entscheidung über die Datenbank beim Start des Dienstes (§17) und „Tox nur
  über ein VPN“ (§20, `VpnEnforcer` läuft, solange der Dienst läuft). Standard „Immer online“: Verhalten wie vorher.

**Befunde zu TRIfA** (aus den Quellen, nicht gegen eine laufende TRIfA geprüft):
- TRIfA schickt seine Adresse, wenn ein Freund online kommt, und allen bei einer neuen Adresse; Toxi tut dasselbe.
- TRIfA übernimmt eine empfangene Adresse nur, wenn sie länger als `"https://".length() + 1` ist, und löscht sie nur
  bei Länge 0. Das Paket kommt mit dem ID-Byte an; das leere Paket 181 hat Länge 1 und wird von TRIfA **nicht** als
  Rückzug behandelt. Toxi schickt es trotzdem (GEMP sagt „leer = entfernen“, Toxi selbst versteht es, §21); bei
  TRIfA-Kontakten bleibt eine zurückgezogene Adresse stehen, bis TRIfA eine neue bekommt.
- TRIfA ruft nur Adressen bestimmter Push-Server auf (`HelperRelay.is_valid_pushurl_for_friend_with_whitelist`): seine
  eigenen FCM-Gateways, `https://gotify1.unifiedpush.org/UP?token=`, `https://ntfy.sh/` nur, wenn sein Nutzer es
  erlaubt, und einen Mozilla-Server nur mit eigener Einstellung. Eine Adresse eines selbst betriebenen ntfy weckt
  Toxi über TRIfA also nicht. Der Dialog sagt das.

**Tests (59 neue Unit-Tests, Robolectric/JVM).**
- `WakeRulesTest` (10): `decideLifetime` (immer online wie bisher; beschäftigt; Fenster; genau 3 min),
  `isNewPushWindow` (30 s), `decideShare`, Paket 181 (ID + UTF-8, ID allein, 1000/1001 Bytes), Adresse nicht in
  `toString`.
- `WakeKeeperTest` (10): Push startet Toxis Vordergrunddienst, höchstens einmal je 30 s; bei laufendem Dienst nur
  Verlängerung; `ForegroundServiceStartNotAllowedException` und `SecurityException` → Benachrichtigung (Text
  geprüft), eigener Text mit Passwort; Fenster beginnt, wenn die letzte Activity geht, und wandert nie zurück.
- `PushEventsTest` (9): https-Adresse gespeichert und weitergegeben, nicht-https verworfen (auch eine frühere),
  Adresse nicht im Log, Fehlschlag, Ende der Registrierung, vorübergehend nicht erreichbar, Push weckt, fremde
  Instanz und ausgeschalteter Weckmodus ändern nichts.
- `WakeUpSwitchTest` (7): Zustand der beiden Connector-Komponenten im `PackageManager` (aus bis zur Wahl, an beim
  Einschalten, aus beim Ausschalten und ohne gewählte Verteiler-App), Angebot nur mit Verteiler-App, Erneuern beim
  Start, Rückfall nach abgebrochener Auswahl. Die Verteiler-App spielt dabei `FakeUnifiedPush`.
- `PushAddressSharerTest` (8, auf echtem toxcore über die Callbacks der App; die Pakete schreibt `RecordingTox`
  mit, statt sie zu senden): wer online ist, bekommt Byte 181 + Adresse und gilt als Halter; bei jedem
  Online-Kommen erneut; offline nichts; Rückzug an jeden Halter beim nächsten Online-Sein, dann vergessen; kommt
  `FriendNotConnected` zurück (vorgegeben), wird niemand Halter, und ein Halter bleibt einer, bis der Rückzug
  angekommen ist; nicht-https nie; Adresse nicht im Log; ohne laufendes Tox nichts. Dass toxcore Paket 181
  überträgt, zeigt §21 (`ToxWrapperIntegrationTest`).
- `ConnectorRoundTripTest` (1, echtes toxcore): eine nachgestellte Verteiler-App (im `ShadowPackageManager`
  installiert) bekommt vom echten `UnifiedPush.register` den `REGISTER`-Broadcast (Paket, Name „Toxi“, Token) und
  schickt mit diesem Token `NEW_ENDPOINT`, `MESSAGE` und `UNREGISTERED` an den **echten** `MessagingReceiverImpl` des
  Connectors, der `ToxiPushService` bindet: Die Adresse geht als Paket 181 an den Kontakt, der online ist; die
  Nachricht fordert den Start von `ToxService` an; ein unbekanntes Token ändert nichts; das Ende der Registrierung
  zieht die Adresse zurück. `register` läuft mit einem `KeyManager` ohne Schlüssel (der Android-Keystore fehlt in
  Robolectric).
- `ToxServiceWakeTest` (6, echter `ToxService` mit echtem toxcore, Robolectric-Uhr): offline etwa 3 min nach dem
  Start; bleibt, solange die App sichtbar ist, Fenster ab dem Verlassen; laufende Übertragung hält online, Fenster ab
  ihrem Ende; ohne Adresse und mit „Immer online“ bleibt er; Ausschalten während des Fensters hält ihn.
- `ReachabilitySettingsTest` (8): Standard „Immer online“, ohne Verteiler-App gesperrt mit Erklärung; Einschalten nur
  über den Dialog („Abbrechen“ ändert nichts); Passwort-Absatz; Stände in den Einstellungen; zurück zu „Immer online“
  sofort. Bilder EN hell und DE dunkel.
- Angepasst: `TestGraph`, `SettingsViewModelTest`, `VpnEnforcementTest` (neue Konstruktorparameter),
  `SettingsScreenTest` (höhere Bildfläche für die längere Seite). Neu in `TestGraph`:
  `startToxAndAwaitContactsOffline`. Tox setzt nach jedem Start im Hintergrund alle Kontakte offline
  (`Tox.loadContacts`); ein Kontakt, den ein Test gleich nach dem Start online setzt, konnte dadurch wieder offline
  werden. So war `ConnectorRoundTripTest` im ersten Gesamtlauf rot (im Einzellauf grün); jetzt warten er und
  `PushAddressSharerTest`, bis das geschehen ist.

Bilder in `docs/modernization/evidence/t5/` (aus `app/build/outputs/screenshots`, verkleinert):
`reachability-settings.jpg` (registriert, EN hell und DE dunkel), `reachability-dialog.jpg` (Dialog EN hell und DE
dunkel, beide mit Passwort-Absatz), `reachability-no-distributor.jpg` (ohne Verteiler-App, EN und DE hell).

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (12 min 1 s); 761 Unit-Tests (app 585, core 80, domain 96), davon 59 neu, 0 übersprungen, 0 fehlgeschlagen. Der erste Gesamtlauf war rot: `LicenseInventoryTest` (Adresse von FindBugs mit `http://`, jetzt `https://`) und `ConnectorRoundTripTest` (Rennen beim Start von Tox, siehe Tests). In einem Teillauf danach war einmal `OutgoingFilesTest` „the orientation of a jpeg is all that is left of its Exif“ rot (Test aus §19, hier nicht geändert; in beiden folgenden Gesamtläufen grün) |
| Abhängigkeiten | `:app:dependencies` wie oben; `checkReleaseDuplicateClasses`, `checkLicenseInventory` und `checkNotice` grün; `minifyReleaseWithR8` ohne „Missing class“ |
| `assembleRelease` (unsigniert) | 16 549 960 Bytes, +92 949 gegenüber 16 457 011 Bytes (Stand vor diesem Abschnitt, `7b69ab73`, gleich gebaut) |
| Release-Manifest (`aapt2`) | `MessagingReceiverImpl` und `RaiseToForegroundService` `enabled=false`, `ToxiPushService` `exported=false`; Berechtigungen unverändert |
| Lint | app 0 Fehler, 13 Warnungen (dieselben wie in §22; ein Lauf meldete zusätzlich `UseKtx` für `Uri.parse` in `SettingsViewModel`, jetzt `toUri()`); domain 1 Warnung (alt); core, tox4j keine |
| ktlint | sauber |
| `reuse lint` | konform (1017 Dateien mit Urheber- und Lizenzangabe) |
| Gerätetests | kompiliert (`:app:` und `:core:compileDebugAndroidTestKotlin`), **nicht gelaufen** (kein Gerät/Emulator); eigene für Teil 2 gibt es keine |

**Offen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator, keine echte Verteiler-App, kein Test gegen TRIfA.** Ob ntfy (oder eine andere
  Verteiler-App) Toxi registriert, eine Adresse liefert und Toxi mit einer Push-Nachricht startet, ist nicht
  beobachtet. Geprüft sind der Connector mit einer nachgestellten Verteiler-App in Robolectric und, in §21, Paket 181
  zwischen zwei toxcore-Instanzen.
- **Start aus dem Hintergrund ab Android 12** nicht geprüft: ob Android den Start des Vordergrunddienstes nach einer
  Push-Nachricht erlaubt (der Connector setzt dafür auf `RaiseToForegroundService`, an den die Verteiler-App bindet),
  hängt von Verteiler-App, Android-Version und Hersteller ab. Die Benachrichtigung bei einer Weigerung ist nur in
  Robolectric geprüft.
- Nicht gelaufen: `ConnectorUnifiedPush.register`/`unregister` mit dem `DefaultKeyManager` des Connectors (Schlüssel
  für Web Push im Android-Keystore), die Auswahl der Verteiler-App (`LinkActivity`), das Verhalten bei einer
  Verteiler-App, die deinstalliert wird.
- Dass Android einem abgeschalteten Empfänger nichts zustellt und an einen abgeschalteten Dienst nicht binden lässt,
  ist Android-Verhalten; geprüft ist nur der Zustand im `PackageManager`.
- „Etwa 3 Minuten“: Das Fenster misst `elapsedRealtime`, aber die Verzögerung läuft über den Handler des
  Hauptthreads; im Tiefschlaf kann sie länger dauern. Die Zeitpunkte leben im Speicher.
- Eine Übertragung, die begonnen hat und dann hängt, hält Toxi online, bis Tox sie beim Offline-Gehen des Kontakts
  zurücksetzt.
- TRIfA: Rückzug wirkt dort nicht, nur bestimmte Push-Server (siehe oben).
- Der Connector führt eine eigene SQLite-Datenbank (`unifiedpush-connector`, Registrierung und Schlüssel), außerhalb
  von Toxis verschlüsselter Datenbank; sie enthält keine Nachrichten.
- „Tox nur über ein VPN“ ohne VPN: Ein Aufwecken startet Tox pausiert, Toxi geht also nicht online, bis das VPN da ist.
- „Beenden“ im Weckmodus beendet Toxi bis zur nächsten Push-Nachricht, die es wieder startet (der Dialog sagt das).
- Tox speichert nichts für Kontakte, die offline sind: Eine Nachricht, vor der ein Kontakt Toxi weckt, kommt nur an,
  wenn sein Client sie sendet, sobald Toxi online ist. Ob TRIfA das tut, ist nicht geprüft.

### Nachtrag zu §23: geprüfter Stand auf `main` nach dem Zusammenführen

Zusammengeführt mit `git merge --no-ff ui/t5b` (Merge `49c3db04`, dazu `5a0c83ab`: KDoc der Benachrichtigung sagt
nicht mehr, ein Kontakt habe geweckt, denn jeder mit der Adresse kann das). Danach auf `main`, KSP-Caches gelöscht:
`./gradlew --max-workers=2 build assembleDebugAndroidTest --no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in
15m 27s**, 523 Tasks ausgeführt.

| Prüfung | Ergebnis |
|---|---|
| Unit-Tests | **761/761** grün (app 585, core 80, domain 96), 0 übersprungen |
| Lint (`lint-results-debug.xml`) | 0 Fehler, 13 Warnungen (wie vorher) |
| ktlint | sauber |
| `reuse lint` | konform (REUSE 3.3) |
| Release-APK (unsigniert) | 16 549 956 Bytes |
| Test-APK (`assembleDebugAndroidTest`) | 1 180 097 Bytes, kompiliert; nicht ausgeführt (kein Emulator) |

Nicht geprüft bleibt, was §23 aufzählt: echte Verteiler-App, Start aus dem Hintergrund auf Android 12+, Schlüssel des
Connectors, Auswahl der Verteiler-App, Zusammenspiel mit TRIfA.

## 24. D1: Gruppen – Datenmodell, Datenbank, Tox-Anbindung

**Zur Nummer.** D1 entstand parallel zu T5 Teil 2 (§23). T5 Teil 2 bringt keine Migration mit (sein Zustand liegt
in eigenen Einstellungen), daher bleibt es beim Zusammenführen bei **Version 7** der Nachrichtendatenbank
(Migration 6 → 7, nur neue Tabellen).

**Was.** NGC-Gruppen von toxcore (hier c-toxcore 0.2.25) **ohne Oberfläche**: Datenmodell, Tabellen, Anbindung an
toxcore und ein `GroupManager`, der die Datenbank mit toxcore im Gleichklang hält. Nur die öffentliche API aus
`tox.h` über die vorhandenen Bindings: keine Protokolländerung, keine eigenen Gruppenpakete (`custom packets`),
keine neue Abhängigkeit. Konferenzen (die alten Gruppen) unterstützt Toxi weiterhin nicht. Entwurf und Begründungen:
`GROUPS_DESIGN.md`.
- **Datenmodell (core):** `vo/Group.kt` mit `ChatId` (32 Byte, als 64 Hex-Ziffern gespeichert), `GroupChat`,
  `GroupPeer`, `GroupMessage` (auch Privatnachrichten), `GroupInvite` und Enums mit festen gespeicherten Werten
  (`Converters`). Tabellen `group_chats`, `group_peers`, `group_messages`, `group_invites`; Peers und Nachrichten
  hängen mit `ON DELETE CASCADE` an ihrer Gruppe. DAOs `GroupDao`, `GroupMessageDao`, `GroupInviteDao`,
  Repositories gleichen Namens. Migration 6 → 7 mit den Anweisungen, die Room für Version 7 exportiert hat
  (`core/schemas/…/7.json`, in `REUSE.toml` eingetragen).
- **Schlüssel ist die Chat-ID.** Gruppen- und Peer-Nummern von toxcore gelten nur für die laufende Instanz und
  werden nie gespeichert; Peers stehen mit ihrem Gruppenschlüssel in der Tabelle (nicht mit der Tox-ID).
- **Tox-Anbindung (domain):** `ToxGroups` (die Gruppenaufrufe, die der `GroupManager` braucht; `Tox` setzt sie um
  und schreibt danach das Profil), `ToxWrapper` (Aufrufe und Zustandsabfragen über die Bindings),
  `ToxEventListener` mit Handlern für die 16 Gruppen-Events von toxcore (alle außer den eigenen Paketen) und
  `groupListHandler`, den `Tox` bei jedem Start einer Instanz vor der ersten Iteration mit der Aufzählung der Gruppen
  ruft.
- **Gruppen im Profil:** `experimental_groups_persistence = true` (`ToxUtil`). Ohne diese Option vergisst toxcore
  beim Beenden jede Gruppe samt Schlüsseln und Gründerrechten.
- **`GroupManager` (domain/feature):** Aktionen (`create`, `join`, `acceptInvite`, `declineInvite`, `invite`,
  `leave`, `delete`, `sendMessage`, `sendPrivateMessage`, `setTopic`, `setSelfName`) mit Ergebnis `GroupResult`
  (Fehler als `GroupFailure`, abgebildet aus den Fehlercodes von toxcore); Abgleich beim Start per Chat-ID
  (vorhandene Zeilen werden `Member`, unbekannte angelegt, fehlende `Missing`, verlassene erneut verlassen);
  die Events schreiben in die Tabellen. `GroupPermissions` sagt nach `group_chats.c`, welche Rolle was darf (für
  D4). Das Aufteilen zu langer Nachrichten (`splitUtf8`) ist unverändert aus `ChatManager` nach
  `feature/MessageSplit.kt` gezogen und gilt für Gruppen mit `GROUP_MAX_MESSAGE_LENGTH`.
- **Verdrahtung (app):** `ToxStarter` hängt den `GroupManager` an den Event-Listener, bevor Tox startet;
  `AppModule` gibt `Tox` als `ToxGroups` heraus. `EventListenerCallbacks.kt` und `ToxService.kt` sind unverändert.

**Entscheidungen.**
- **Experimentelle Persistenz eingeschaltet.** Ohne sie hätte ein Gründer nach jedem Neustart seine Rechte
  verloren. Risiko: `tox.h` nennt die Option experimentell, das Format im Profil kann sich mit späteren
  toxcore-Versionen ändern. toxcore speichert nur Gruppen, die schon einmal synchronisiert haben
  (`gc_group_is_valid`: `shared_state.version > 0`), und zählt nur diese auf.
- **Abgleich über die Aufzählung**, weil die Bindings `tox_group_by_id` nicht haben: `ToxWrapper` sucht die Nummer
  über `groupList` und die Chat-ID; Gruppen, die noch nicht synchronisiert haben und deshalb nicht aufgezählt werden,
  merkt er sich für die laufende Instanz.
- **Reihenfolge:** Event-Handler (auf dem Thread, der toxcore iteriert) und Aktionen fragen toxcore unter einer
  Sperre und reihen nur das Schreiben in die Datenbank ein; je eine Koroutine schreibt die Warteschlange der Reihe
  nach, solange sie nicht leer ist. So sieht die Datenbank Events und Aktionen in der Reihenfolge, in der toxcore
  sie sah, und Peer-IDs, die toxcore nach einem Abgang neu vergibt, werden nicht verwechselt.
- **Profil schreiben:** nach jeder eigenen Gruppenaktion, 2 s nach `self_join`/`peer_join` (Folgendes in diesen 2 s
  fasst dasselbe Schreiben zusammen) und beim Beenden. Das verzögerte Schreiben nimmt die Sperre von Start und
  Beenden und schreibt nur, solange die Instanz läuft.
- **Eigenheiten von toxcore 0.2.25, in `ToxWrapper` bzw. im Abgleich abgefangen** (aus den Quellen gelesen; die
  ersten beiden und `INIT` auch in `ToxWrapperGroupTest` beobachtet):
  - `tox_group_join` für eine vorhandene Gruppe verbindet neu, gibt aber 0 statt ihrer Nummer zurück; Toxi nimmt
    die gesuchte Nummer.
  - `tox_group_invite_accept` für eine Gruppe, die toxcore schon hat, legte eine zweite an. Toxi liest die
    Chat-ID aus den ersten 32 Byte der Einladungsdaten (`gc_invite_friend`, `m_handle_packet_invite_groupchat`) und
    gibt die vorhandene Gruppe zurück.
  - `tox_group_leave` mit `FAIL_SEND` hat die Gruppe trotzdem verlassen (`tox.h`) und zählt als verlassen.
  - Eine Chat-ID, die kein gültiger Schlüssel ist, lehnt `tox_group_join` mit `INIT` ab (`GroupFailure.Failed`).
  - Eine verlassene Gruppe entfernt toxcore erst in der nächsten Iteration; ein Profil von dem Moment davor enthält
    sie noch. Der Abgleich verlässt sie dann erneut.
- **Keine Oberfläche, keine toten Knöpfe.** D2–D5 bleiben offen (ROADMAP).

**Zwei Befunde vor dem grünen Lauf, behoben:** (1) Im vollen Lauf scheiterte der Test mit zwei Instanzen. Er
lief in der Standard-Sandbox von Robolectric; die JVM lädt `libtox4j-c` aber nur in einen Class Loader, und ein
früherer Test hatte sie in der `NATIVE`-Sandbox geladen. Er läuft jetzt wie alle Tests auf echtem toxcore mit
`@GraphicsMode(NATIVE)`. (2) Der `GroupManager` hatte für das Schreiben eine Koroutine, die so lange lief wie der
Scope der App; `VpnEnforcementTest` verlangt zu Recht, dass nach dem Beenden von Tox nichts mehr läuft. Jetzt läuft
die schreibende Koroutine nur, solange etwas zu schreiben ist. Das verzögerte Schreiben des Profils nimmt seitdem
die Sperre von Start und Beenden (siehe oben).

**Tests (neu):**
- core: `GroupConvertersTest` (6: die gespeicherten Werte der Enums und des Trennungsgrunds), `ChatIdTest` (3: Bytes
  und Hex in beide Richtungen, Eingabe in beiden Schreibweisen, alles andere ist keine Chat-ID).
- domain (JVM): `GroupPermissionsTest` (6), `MessageSplitTest` (3), `ToxGroupEventsTest` (6: die Events der
  Bindings kommen mit Toxis Typen bei den Handlern an, Einladungen unbekannter Freunde werden verworfen),
  `ToxGroupTypesTest` (2: Enums eins zu eins, eine Einladung beginnt mit der Chat-ID), `ToxWrapperGroupTest` (6,
  **zwei echte toxcore-Instanzen** über 127.0.0.1: neue Gruppe mit uns als Gründer; Einladen, Annehmen,
  Nachrichten, Privatnachrichten, falscher Schlüssel → `PEER_NOT_FOUND`, Topic und Namen; Annehmen/Beitreten einer
  vorhandenen Gruppe gibt ihre Nummer; das Profil behält eine Gruppe und verliert sie nach dem Verlassen; ein nicht
  synchronisierter Beitritt steht nicht im Profil und lässt sich verlassen; ungültige Chat-ID → `INIT`).
- app (Robolectric): `GroupManagerTest` (24, mit einem Ersatz für toxcore: Aktionen, Fehler, Events, Abgleich
  beim Start, Kick, neu vergebene Peer-IDs, Aktionen ohne laufendes Tox, verzögertes Speichern), `GroupDaoTest` (8:
  Ersetzen und Löschen mit Peers und Nachrichten, Fremdschlüssel, Zustand beim Start, `Missing`, Setter, Reihenfolge
  der Nachrichten, Einladungen nur einmal), `SchemaMigrationTest` (Version 5 und 6 öffnen als 7, die
  Gruppentabellen funktionieren und löschen mit; das exportierte Schema 7 ist das, das der Build anlegt),
  `GroupIntegrationTest` (1, **zwei echte
  Instanzen mit `Tox`, `GroupManager` und je einer Datenbank** wie in der App: befreunden, Gruppe anlegen,
  einladen, Einladung annehmen, beide sehen einander mit Rolle und Namen, Nachricht mit derselben Nachrichten-ID auf
  beiden Seiten, Privatnachricht, Topic, Neustart der einen Seite aus dem gespeicherten Profil und Abgleich per
  Chat-ID, danach wieder verbunden).
- Instrumentiert (core, `androidTest`): `DatabaseMigrationTest.migrate_6_to_7`, `EncryptedDatabaseTest` auf
  Version 7 angepasst – **nur kompiliert**, nicht ausgeführt (kein Gerät, kein Emulator).

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build :core:compileDebugAndroidTestKotlin` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (12 min 18 s); 768 Unit-Tests (app 560, core 89, domain 119), 0 übersprungen, 0 fehlgeschlagen. Neu in D1: 66 (core 9, domain 23, app 34). core und domain meldete Gradle als aktuell (gleiche Eingaben); ihre Ergebnisse stammen aus Läufen auf demselben Stand |
| Laufzeit der Tests auf echtem toxcore | `ToxWrapperGroupTest` 27 s (6 Tests), `GroupIntegrationTest` 16 s |
| Instrumentierte Tests (core) | **nur kompiliert** (`compileDebugAndroidTestKotlin`; zwei alte Warnungen in `DatabaseMigrationTest`, Zeilen von 2019) |
| Lint | app 0 Fehler, 13 Warnungen, domain 1 Warnung (alt), core und tox4j keine; keine davon in einer Datei von D1 |
| ktlint | sauber |
| `reuse lint` | konform (1020 Dateien mit Urheber- und Lizenzangabe) |
| Neue Abhängigkeiten | keine |

**Grenzen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator**, keine Oberfläche. Die Migration ist auf SQLite unter Robolectric
  geprüft, nicht auf SQLCipher auf einem Gerät.
- **Kein anderer Client als Gegenstelle** (qTox, toxic, TRIfA …): beide Seiten waren Toxi bzw. dieselben Bindings
  mit c-toxcore 0.2.25, auf demselben Rechner über 127.0.0.1, ohne DHT im Internet.
- **Profile mit Gruppen aus anderen toxcore-Versionen** (oder Toxi-Profile mit Gruppen in anderen Clients) sind
  nicht geprüft.
- Ein Beitritt, der noch nicht synchronisiert hat, steht nicht im Profil (toxcore); nach einem Neustart ist die
  Zeile `Missing`, eine private Gruppe braucht dann eine neue Einladung.
- Keine Zustellung später: NGC kennt keine Offline-Nachrichten, und Toxi reiht keine ein. Senden an eine getrennte
  Gruppe scheitert mit Grund, gespeichert wird nichts.
- Peers kennt Toxi nur aus Events; nach einem Start gelten alle als nicht da, bis sie wieder beitreten. Ein Peer,
  der innerhalb einer Iteration kommt und wieder geht, kann fehlen.
- Die Chat-ID am Anfang der Einladungsdaten ist aus den Quellen von 0.2.25 gelesen, `tox.h` sichert das Format
  nicht zu. Passt sie nicht, legt toxcore beim Annehmen höchstens wieder eine zweite Gruppe an (wie ohne die Prüfung).
- Konferenz-Einladungen bleiben unbeachtet.

### Nachtrag zu §24: geprüfter Stand auf `main` nach dem Zusammenführen

Zusammengeführt mit `git merge --no-ff ui/d1` (Merge `9a71bc21`; Konflikt nur in diesem Protokoll, beide Abschnitte
behalten). Der erste vollständige Build danach **schlug fehl**: `:app:kspDebugAndroidTestKotlin` meldete
`[Dagger/MissingBinding] im.toxi.domain.tox.ToxGroups` für die Komponente der instrumentierten Tests
(`IntegrationTest.kt`). Der Zweig war nur mit `build` geprüft worden, das die instrumentierten Tests nicht
kompiliert. Behoben in `c7570476` (`provideToxGroups` im `TestModule`). Die Unit-Tests dieses Laufs waren bereits alle
grün (827/827).

Danach auf `main`, KSP-Caches gelöscht: `./gradlew --max-workers=2 build assembleDebugAndroidTest --no-build-cache
--rerun-tasks` → **BUILD SUCCESSFUL in 16m 43s**.

| Prüfung | Ergebnis |
|---|---|
| Unit-Tests | **827/827** grün (app 619, core 89, domain 119), 0 übersprungen; darin die Tests mit zwei echten toxcore-Instanzen |
| Lint | 0 Fehler, 13 Warnungen (wie vorher) |
| ktlint | sauber |
| `reuse lint` | konform (REUSE 3.3) |
| Release-APK (unsigniert) | 16 562 420 Bytes |
| Test-APK | 1 180 913 Bytes, kompiliert; nicht ausgeführt (kein Emulator), also auch die Migration 6 → 7 nicht auf Android |

Für weitere Zweige gilt ab jetzt: `build assembleDebugAndroidTest`, damit fehlende Bindungen der Testkomponente vor dem
Zusammenführen auffallen.

## 25. D2/D3: Gruppen-Oberfläche und Gruppenchat

**Zur Nummer.** D2/D3 entstand parallel zu D4 (Verwaltung, §26 in `main`). D2/D3 bringt Migration 7 → 8 mit;
D4 hat keine. Die Aufrufe von D4 (Rollen, Kick, Passwort ändern, Trennen …) nutzt diese Oberfläche nicht: es gibt
**keine Moderation** in D2/D3. `failureRes` in `ui/group/GroupFailures.kt` deckt die `GroupFailure`-Werte dieses
Stands ab; `SameRole` und `BadPeerLimit` aus D4 fehlen dort und müssen beim Zusammenführen ergänzt werden (der
`when` ist erschöpfend, der Build sagt es).

**Was.** Die Oberfläche für NGC-Gruppen auf dem `GroupManager` von D1, ohne neue Abhängigkeit, nur über die
öffentliche API von toxcore. Entwurf und Begründungen: `GROUPS_DESIGN.md` §10.
- **Datenbank v8** (core): `group_chats` bekommt `muted` und `last_read_id`. Ungelesen = empfangene Nachrichten mit
  größerer ID, per Abfrage gezählt; `markRead` setzt nie zurück. Eine Abfrage liefert die neueste Nachricht je
  Gruppe für die Liste. Migration 7 → 8 (Spalten mit Standardwerten), Schema 8 exportiert und in `REUSE.toml`.
- **Passwort beim Anlegen** (domain): `createGroup(…, password)` setzt es als Gründer gleich nach `tox_group_new`
  (`tox_group_set_password`); nimmt toxcore es nicht, verlässt Toxi die neue Gruppe wieder und meldet den Fehler.
- **Startbildschirm:** Gruppen stehen zwischen den Kontakten (Name mit Gruppenzeichen, letzte Nachricht oder Topic,
  Zustand wie von toxcore gemeldet, stumm, Ungelesen); lange drücken → Infos, stumm schalten. Einladungen von
  Freunden stehen über den Chats: annehmen (eigener Name, optional Passwort) oder ablehnen (nur hier vergessen: NGC
  schickt keine Antwort). Neue Gruppe über die Kopfzeile, den leeren Zustand und das Menü.
- **Anlegen / Beitreten:** Name, eigener Name, privat/öffentlich, optionales Passwort; Beitreten per Chat-ID
  (64 Hex-Zeichen, beim Tippen gezählt, Leerzeichen entfernt, falsche Zeichen benannt). Beide Formulare erklären:
  öffentlich = jeder mit der Chat-ID kann es versuchen, die Gruppe steht im DHT (mit Chat-ID und IP-Adressen);
  privat = nur per Einladung eines Freundes; das Passwort prüfen die Apps der Mitglieder, es verschlüsselt nichts
  zusätzlich; Nachrichten erreichen nur, wer beim Senden verbunden ist.
- **Gruppenchat:** Nachrichten und Aktionen (lange auf Senden drücken), geteilt an der Grenze von toxcore
  (`MessageSplit` über den `GroupManager`). Privatnachrichten auf beiden Seiten gekennzeichnet (Zeile über der
  Blase, Rahmen, Streifen in der Eingabe mit dem Weg zurück an alle); „Privat antworten“ nur bei empfangenen
  Nachrichten, wenn die Rolle es erlaubt. `@Name` des eigenen Gruppennamens wird nur lokal hervorgehoben und
  Bildschirmlesern als „Erwähnt dich“ gesagt. Kopieren, auf diesem Gerät löschen (mit Rückfrage).
- **Ehrlich getrennt:** Senden geht nur im Zustand „verbunden“. Beim Verbinden meldet toxcore Erfolg, obwohl niemand
  etwas bekommt; deshalb sperrt die Eingabe dann ebenso, mit Grund, und das ViewModel prüft vor dem Senden noch
  einmal. Scheitert das Senden, steht der Text wieder im Feld und eine Meldung sagt den Grund; nichts wird
  eingereiht. Das Banner sagt, was toxcore gemeldet hat (getrennt, falsches Passwort, voll, nicht gefunden,
  entfernt, verlassen, fehlt im Profil) und bietet nur an, was gehen kann (siehe Entscheidungen). Allein in der
  Gruppe: Hinweis, dass die Nachricht niemanden erreicht, mit dem Weg zu den Einladungen.
- **Gruppeninfo:** Chat-ID (kopieren, teilen), Privacy, Passwort ja/nein und Voice-State nur lesend, eigener Name
  (ändern), Rolle, stumm; Mitglieder mit Rolle und da/nicht da, nur lesend. Wer da ist, kann privat angeschrieben
  werden, wenn die eigene Rolle es erlaubt. Einladen zeigt nur Freunde, die online sind; scheitert es, sagt eine
  Meldung das. Verlassen fragt nach (optionaler Abschiedstext, höchstens 128 Byte); ein verlassener Chat lässt sich
  löschen.
- **Benachrichtigungen:** eigener Kanal „Gruppennachrichten“; `GroupManager.onReceived` meldet jede gespeicherte
  empfangene Nachricht an `GroupNotifier` (in `ToxStarter` verbunden). Nie für eine stumme Gruppe, nicht für die
  Gruppe, deren Chat sichtbar ist, still bei „Beschäftigt“; eine Privatnachricht steht als „Privat: …“ darin.
- **Verdrahtung:** drei ViewModels in `ViewModelModule` (das Test-Component von `IntegrationTest` bindet es mit ein;
  neue Schnittstellen-Bindungen gibt es nicht), vier Ziele im Navigationsgraphen. Texte englisch in
  `values/strings_groups.xml`, deutsch in `values-de/`.

**Entscheidungen.**
- **Kein Neu-Verbinden, wo es nicht gehen kann.** Neu verbinden ist `tox_group_join` auf die vorhandene Gruppe
  (`gc_rejoin_group`), auf Wunsch mit neuem Passwort. Für eine öffentliche Gruppe funktioniert das (DHT, Test mit
  zwei Instanzen). Eine private Gruppe erreicht toxcore nur über gespeicherte Peers; nach einem abgelehnten Passwort
  kam der Versuch im Test in 90 s nicht zustande. Die Oberfläche bietet ihn dort deshalb nicht an und sagt:
  verlassen, dann eine neue Einladung mit dem richtigen Passwort annehmen (so im Test geprüft). Dasselbe gilt für
  „voll“ und „nicht gefunden“ bei privaten Gruppen (kein Knopf) und für das Entfernen: toxcore behält die Gruppe
  nach einem Kick und verwirft Einladungen zu ihr, bis sie verlassen ist; das Banner sagt das und führt zu den
  Gruppeninfos. Bei „nicht verbunden“ ohne gemeldeten Grund bleibt „Neu verbinden“ für beide (war die Gruppe
  schon einmal verbunden, hat toxcore gespeicherte Peers; für private Gruppen nicht mit zwei Instanzen geprüft).
- **Eine Einladung, die ankommt, solange toxcore die verlassene Gruppe noch hat, verwirft toxcore**
  (`group_not_added`; entfernt wird sie in der nächsten Iteration). Im Test wartet der Ablauf darauf; ein Mensch
  braucht länger, um neu einladen zu lassen.
- **Senden der Reihe nach:** zwei schnelle Sends konnten sich überholen (jeder liest erst den Zustand); ein fairer
  Mutex im ViewModel hält die Reihenfolge.
- **Keine Moderation, keine Topic-Bearbeitung** in D2/D3: das gehört zu D4 (Rolle, Topic-Lock).
- **Kein Entwurf je Gruppe** (nicht verlangt; keine Spalte dafür).

**Tests (neu):**
- app (Robolectric, Oberfläche): `GroupModelTest` (11: Zustand wie von toxcore gemeldet, Senden nur verbunden und nach den
  Rollenregeln von toxcore, Zeile mit letzter Nachricht oder Topic, Ungelesen und stumm, Einordnung zwischen den
  Kontakten, Erwähnung nur als ganzes Wort nach `@`, Tageszeilen, Reihenfolge der Mitglieder, nur Freunde online
  einladbar, Chat-ID beim Tippen geprüft),
  `GroupScreensTest` (21: Anlegen und Beitreten mit Prüfung und Erklärungen, Chat mit Privat-Kennzeichnung,
  Erwähnung für Bildschirmleser, Senden und Aktion, gesperrte Eingabe mit Grund, Banner je Zustand und Privacy –
  privat „voll“ ohne Knopf –, „Privat antworten“ nur wo erlaubt, Löschen mit Rückfrage, Gruppeninfo mit
  Mitgliedern nur lesend und ohne Moderationswörter, Einladen nur online, Verlassen mit Rückfrage, Umbenennen,
  stumm; hell und dunkel mit Bildern), `GroupViewModelsTest` (9, echtes toxcore in einer Instanz: Anlegen mit
  Privacy und Passwort, abgelehntes Passwort → keine Gruppe und ein Grund, Beitreten nur mit gültiger Chat-ID,
  Nachricht und Aktion nacheinander gesendet und gespeichert, beim Verbinden wird nichts gesendet und der Text kommt
  zurück, Privatnachricht an ein Mitglied, das nicht da ist, scheitert sichtbar, gelesen beim Anzeigen,
  Benachrichtigung nur, wenn nicht stumm und nicht sichtbar, Info: stumm, umbenennen, verlassen, löschen),
  `HomeScreenTest` (+5, jetzt 26: Gruppen zwischen den Kontakten mit Zustand, lange drücken → Infos und
  stumm, Einladung annehmen mit Name und optionalem Passwort oder ablehnen, Anlegen und Beitreten über die
  Kopfzeile und den leeren Zustand).
- app (Robolectric, **zwei echte toxcore-Instanzen** über 127.0.0.1, je mit `Tox`, `GroupManager`, Datenbank und
  den ViewModels der App): `GroupFlowTest` (2). Privat: Gruppe mit Passwort anlegen, Freund einladen, Annehmen mit
  falschem Passwort → „falsches Passwort“, verlassen, neue Einladung, Annehmen mit dem richtigen → verbunden,
  Erwähnung hervorgehoben, Benachrichtigung mit Gruppenname, private Antwort auf beiden Seiten gekennzeichnet.
  Öffentlich: Beitreten per Chat-ID mit falschem Passwort → „falsches Passwort“, neu verbinden mit dem richtigen →
  verbunden.
- app (Daten): `GroupManagerTest` (+2: Meldung jeder gespeicherten empfangenen Nachricht; Passwort beim Anlegen geht
  an toxcore, bei Ablehnung bleibt keine Gruppe), `GroupDaoTest` (+1: Ungelesen ab der zuletzt gesehenen, neueste
  Nachricht je Gruppe), `SchemaMigrationTest` (+1: Version 7 öffnet als 8 mit Gruppen, nicht stumm, Nachrichten
  ungelesen; Version 6 öffnet jetzt als die neueste).
- domain (JVM, zwei echte Instanzen): `ToxWrapperGroupTest` (+2, jetzt 8: ein beim Anlegen gesetztes Passwort prüft
  der Client des Gründers, wenn ein Freund die Einladung annimmt; ein Passwort, das toxcore nicht nimmt, lässt keine
  neue Gruppe zurück).
- Instrumentiert (core, `androidTest`): `DatabaseMigrationTest.migrate_7_to_8`, `EncryptedDatabaseTest` auf
  Version 8 – **nur kompiliert**, nicht ausgeführt (kein Gerät, kein Emulator).

Bilder (aus `app/build/outputs/screenshots`, Robolectric mit `NATIVE`-Grafik, verkleinert und zusammengesetzt):
`docs/modernization/evidence/d2/` (`home-groups-and-invite.jpg`, `create-and-join.jpg`, `invite-and-leave.jpg`)
und `docs/modernization/evidence/d3/` (`group-chat.jpg`, `group-chat-not-connected.jpg`,
`group-info-members.jpg`). Es sind Darstellungen unter Robolectric, keine Bilder von einem Gerät.

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build assembleDebugAndroidTest` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`), Stand `3c5c785f` | **gebaut + getestet**: BUILD SUCCESSFUL (13 min 42 s); 881 Unit-Tests (app 671, core 89, domain 121), 0 übersprungen, 0 fehlgeschlagen. Neu in D2/D3: 54 (app 52, domain 2). core und domain meldete Gradle als aktuell (gleiche Eingaben); ihre Ergebnisse stammen aus Läufen auf demselben Stand |
| Danach (nur Texte und Lint-Hinweise geändert) | `:app:lintDebug` und die Gruppen- und Startbildschirm-Tests erneut: 69 Tests, 0 fehlgeschlagen |
| Laufzeit der Tests auf echtem toxcore | `GroupFlowTest` 25 s (2 Tests), `GroupViewModelsTest` 9 s (9), `ToxWrapperGroupTest` 40 s (8) |
| Instrumentierte Tests | **nur kompiliert** (`assembleDebugAndroidTest`) |
| Lint | app 0 Fehler, 13 Warnungen (alle älter, keine in einer Datei von D2/D3; vier neue zu Gruppentexten wurden behoben), domain 1 Warnung (alt), core und tox4j keine |
| ktlint | sauber |
| `reuse lint` | konform (1067 Dateien mit Urheber- und Lizenzangabe) |
| Neue Abhängigkeiten | keine |

**Befunde aus den vollen Läufen vor dem grünen:**
- `GroupViewModelsTest` (Senden) lief einmal in eine Zeitüberschreitung. Ursache ist ein Wettlauf aus D1: `Tox`
  ruft `groupListHandler` aus einer Koroutine auf, nachdem `start()` schon zurückgekehrt ist; der Abgleich im
  `GroupManager` setzt dann gespeicherte Gruppen auf „nicht verbunden“ bzw. `Missing`. Eine Gruppe, die in
  derselben Millisekunde angelegt wird, kann davon erfasst werden. Die Tests warten jetzt, bis Tox seine Gruppen
  gemeldet hat. In der App braucht ein Mensch länger als diese Spanne; **behoben ist der Wettlauf im D1-Code nicht**.
  Der fair geordnete Mutex beim Senden (siehe Entscheidungen) entstand bei dieser Suche und bleibt, weil die
  Reihenfolge sonst nicht gesichert ist.
- `FriendWakerTest` (T5, nicht von D2/D3 berührt) scheiterte einmal an der Reihenfolge; in zwei weiteren Läufen und
  im grünen vollen Lauf bestand er. Als gelegentlich wackelnder Test notiert, nicht untersucht.

**Grenzen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator.** Oberfläche, Benachrichtigungen (Kanal, Stummschalten, „nicht während
  sichtbar“) und Bildschirmleser-Texte sind nur unter Robolectric geprüft. Die Migration 7 → 8 ist auf SQLite unter
  Robolectric geprüft, nicht auf SQLCipher auf einem Gerät.
- **Kein anderer Client als Gegenstelle**; beide Seiten waren Toxi mit c-toxcore 0.2.25 auf demselben Rechner über
  127.0.0.1, ohne DHT im Internet. Ob eine öffentliche Gruppe im echten DHT gefunden wird, ist nicht geprüft.
- „Neu verbinden“ einer **privaten** Gruppe nach „nicht verbunden“ ohne Grund (z. B. nach einem Neustart) ist nicht
  mit zwei Instanzen geprüft.
- Scheitert beim Senden eines geteilten langen Textes erst ein späterer Teil, steht der ganze Text wieder im Feld,
  obwohl frühere Teile angekommen sein können.
- Keine Topic-Bearbeitung, keine Moderation, kein Entwurf je Gruppe (siehe oben).
- Mitglieder kennt Toxi nur aus Events seit dem Start (D1); die Liste sagt das.
- Beim Zusammenführen mit D4: `failureRes` braucht `SameRole` und `BadPeerLimit`; „Neu verbinden“ ruft hier
  `GroupManager.join` mit der vorhandenen Chat-ID, D4 bringt dafür `reconnect`; das Passwort beim Anlegen sollte
  auf `changeGroupPassword` von D4 umgestellt werden.

## 26. D4 (Domäne): Gruppenverwaltung nach Rolle

**Zur Nummer.** §25 gehört zu den Gruppenbildschirmen, die parallel entstehen. D4 bringt keine Migration mit; die
Nachrichtendatenbank bleibt auf Version 7.

**Was.** Verwaltung von NGC-Gruppen nach der Rolle, die toxcore einem gibt, **nur in der Domäne, ohne
Oberfläche**. Nur die öffentliche API aus `tox.h` über die vorhandenen Bindings, keine Protokolländerung, keine
neue Abhängigkeit. Entwurf und Regeln: `GROUPS_DESIGN.md` (Abschnitte 2, 5–8).
- **Tox-Anbindung (domain/tox):** ein eigener Block in `ToxGroups`, `ToxWrapper` und `Tox` mit Rolle setzen
  (`tox_group_set_role`), Kick (`tox_group_kick_peer`), Ignorieren (`tox_group_set_ignore`), Topic-Lock,
  Voice-State, Privacy, Peer-Limit, Passwort ändern/entfernen (`changeGroupPassword`) und lesen, Trennen
  (`tox_group_disconnect`), dazu Zustand von Gruppe und Peer per Chat-ID. Aufrufe für einen Peer prüfen vorher, dass
  die Peer-ID noch zu dem Schlüssel gehört, den Toxi meint (sonst `PEER_NOT_FOUND` wie bei toxcore). `Tox` schreibt
  danach das Profil, außer beim Ignorieren (toxcore speichert es nicht).
- **`GroupManager` (domain/feature):** `setRole`, `kick`, `setIgnored` und `ignored`, `setTopicLock`, `setVoice`,
  `setPrivacy`, `setPeerLimit`, `setPassword` (ändern, mit `null` oder leer entfernen), `password`, `disconnect`,
  `reconnect`. Jede prüft zuerst `GroupPermissions` gegen die Rollen, die toxcore in dem Moment hat; lehnt toxcore
  trotzdem ab, kommt sein Fehlercode als `GroupFailure` zurück (neu: `SameRole` für `ASSIGNMENT`, `BadPeerLimit`).
  Nichts wird verschluckt, nichts gespeichert, was toxcore nicht getan hat.
- **Was die Oberfläche anbieten darf:** `GroupCapabilities.of(gruppe)` (schreiben, Topic, einladen,
  Einstellungen, trennen, wieder verbinden) und `GroupPeerCapabilities.of(gruppe, peer)` (Privatnachricht, Kick,
  welche Rollen, ignorieren) aus eigener Rolle, Voice-State, Topic-Lock, Mitgliedschaft, Verbindung und ob der Peer
  da ist. `GroupPermissions.assignableRoles` liefert die Rollen, die man einem Peer geben darf.
- **Events (aus D1) geprüft:** `moderation` schreibt die eigene Rolle und die Rollen aller bekannten Peers neu,
  ein Kick gegen uns setzt die Gruppe auf getrennt (Grund `Kicked`); Topic-Lock, Voice-State, Peer-Limit, Privacy
  und Passwort (nur ja/nein) landen in `group_chats`. Beides im Test mit drei echten Instanzen auf der jeweils
  anderen Seite beobachtet.

**Entscheidungen.**
- **Prüfen gegen toxcore, nicht gegen die Datenbank.** Die Datenbank wird über eine Warteschlange geschrieben und
  kann einen Moment hinterher sein; die Rollen fragt der `GroupManager` unter seiner Sperre bei toxcore ab.
  toxcore prüft danach selbst noch einmal.
- **Eigene Aktionen schreibt die Aktion.** toxcore meldet Rolle, Kick und Einstellungen nur den anderen (siehe
  Befunde). Nach einem erfolgreichen Kick ist der Peer bei uns nicht mehr da, ein Moderator oder Beobachter steht
  als User in der Tabelle (toxcore stuft vor dem Kick herab).
- **Ignorieren im Speicher.** toxcore vergisst es bei jedem neuen Beitritt des Peers und beim Neustart. Toxi hält
  die Ignorierten je Gruppe im Speicher, setzt den Merker bei jedem `peer_join` neu und verwirft deren Nachrichten
  selbst, falls in derselben Iteration noch eine durchkam. Einen Peer, der gerade nicht da ist, kann man ignorieren;
  es gilt ab seinem Beitritt. Sich selbst nicht (`NoPermission`). Dauerhaft speichern braucht eine Spalte
  (Migration 7 → 8) – offen.
- **Peer-Limit 1 bis 65 535**, sonst `BadPeerLimit`, bevor toxcore gefragt wird: toxcore speichert 16 Bit, die
  Bindings reichen ein `int` durch, und ein Limit 0 lehnen die anderen Mitglieder ab.
- **Passwort:** heißt `changeGroupPassword`, damit es nicht mit dem Passwort beim Anlegen (D2, paralleler Track)
  kollidiert. Es steht nirgends in Toxis Datenbank oder Log; gespeichert wird nur, ob es eines gibt.
- **Trennen und wieder verbinden** sind dazugekommen: `tox.c` verweigert in einer getrennten Gruppe Nachrichten,
  Topic, Einladungen und die Einstellungen des Gründers, und nach einem Kick braucht es einen Weg zurück.
  `reconnect` nutzt `tox_group_join` mit der vorhandenen Chat-ID (die Bindings haben `tox_group_reconnect` nicht)
  und behält Schlüssel und Rolle; `join` würde ein neues Mitglied anlegen. Ist die Gruppe schon getrennt, meldet
  `disconnect` Erfolg ohne zu schreiben.
- **Eigener Status in der Gruppe** (`groupSelfSetStatus`) ist nicht angebunden: Toxi hat dafür weder Modell noch
  Spalte.

**Befunde aus toxcore 0.2.25** (aus `group_chats.c`, `group_pack.c`, `tox.c` gelesen; was beobachtet ist, steht
dabei):
- Wer eine Rolle setzt, kickt oder eine Einstellung ändert, bekommt dafür kein Event; der Kickende auch kein
  `peer_exit` (`GC_EXIT_TYPE_NO_CALLBACK`) – **beobachtet**.
- `gc_kick_peer` stuft einen Moderator oder Beobachter vor dem Kick zum User herab, die anderen nehmen einen Kick
  nur gegen einen User an. Dass der Kick eines Beobachters bei Gründer und Gekicktem ankommt, ist **beobachtet**.
- Der Ignorieren-Merker hängt an toxcores Eintrag des Peers; `peer_add` legt ihn bei jedem Beitritt neu ohne
  Merker an, `group_pack.c` speichert ihn nicht. Er verwirft Nachrichten und Privatnachrichten des Peers. Dass
  eine ignorierte Nachricht nicht ankommt und nach dem Aufheben wieder, ist **beobachtet**; der Verlust beim
  Neustart ist nur gelesen.
- Ein Peer-Limit 0 lehnen die anderen als ungültigen geteilten Zustand ab (`validate_gc_shared_state`) – gelesen.
- „Getrennt“ steht im Profil (`manually_disconnected`) – **beobachtet**; nach einem Kick setzt toxcore denselben
  Zustand (gelesen).
- Eine private Gruppe steht nicht im DHT; solange sie allein ist, versucht toxcore höchstens alle 22 s
  (`LOAD_PEERS_TIMEOUT`) die Peers, deren Adressen es gespeichert hat – gelesen. Ob man nach einem Kick oder
  Neustart so wieder hineinfindet, hängt von diesen Adressen ab.

**Tests (neu):**
- domain (JVM): `GroupPermissionsTest` (+1, jetzt 7: die Rollen, die man geben darf), `GroupCapabilitiesTest` (5:
  Gründer, Beobachter, Voice-State und Topic-Lock, getrennte Gruppe nur „wieder verbinden“, keine Gruppe nichts;
  für einen Peer Kick und Rollen nach Rolle, Privatnachricht außer an Beobachter, ignorieren immer; ein Peer, der
  nicht da ist, nur ignorieren; für sich selbst und fremde Gruppen nichts), `ToxWrapperGroupModerationTest` (3,
  **drei echte toxcore-Instanzen** über 127.0.0.1, Gründerin Alice, Bob, Carol in einer privaten Gruppe: was toxcore
  jeder Rolle erlaubt und mit welchem Fehlercode es ablehnt – User setzt keine Rolle und kickt nicht
  (`PERMISSIONS`), niemand wird Gründer (`ASSIGNMENT`), falscher Schlüssel `PEER_NOT_FOUND`, ein Beobachter schreibt
  weder an alle noch privat, Voice-State und Passwort setzt nur die Gründerin, unter Voice-State „Moderatoren“
  schreibt kein User; Rollen erfahren die anderen per `moderation`, die Gründerin selbst nicht; Kick: Carol
  getrennt, Alice sieht den Abgang mit Grund `Kicked`, Bob als Kickender sieht keinen; ohne Topic-Lock setzt ein
  User das Topic, mit nicht mehr; Passwort (zu lang `TOO_LONG`), Peer-Limit 7 und Privacy kommen bei Bob an, er liest
  das Passwort aus dem geteilten Zustand, auch dass es entfernt ist; Ignorieren mit falscher Peer-ID
  `PEER_NOT_FOUND`, eine ignorierte Nachricht kommt nicht an, nach dem Aufheben die nächste schon; Trennen steht im
  Profil, Wiederbeitritt mit demselben Schlüssel, den Alice wieder sieht).
- app (Robolectric): `GroupModerationTest` (9, mit dem Ersatz für toxcore: Rollen vom Gründer, Grenzen von
  Moderator, User und Beobachter vor toxcore; Kick nimmt den Peer sofort weg und speichert einen Moderator als
  User; Ablehnungen von toxcore typisiert (`PERMISSIONS`, `ASSIGNMENT`, `FAIL_SEND`, `DISCONNECTED`, `TOO_LONG`) und
  nichts gespeichert; Einstellungen des Gründers in toxcore und Datenbank, Passwort nur als ja/nein; nur der Gründer,
  Peer-Limit außerhalb 1…65 535 abgelehnt; macht uns jemand zum Moderator, folgen gespeicherte Rolle und
  `GroupCapabilities`; Ignorieren bei jedem Beitritt neu gesetzt, nichts vom Ignorierten gespeichert, auch für einen
  Peer, der nicht da ist, nicht für uns selbst; Trennen und Wiederverbinden), `GroupModerationIntegrationTest` (1,
  **drei echte Instanzen mit `Tox`, `GroupManager` und je einer Datenbank**: Alice macht Bob zum Moderator, Bob und
  Carol sehen es in ihrer Datenbank; Voice-State „Moderatoren“: Carol darf nicht schreiben, Bobs Nachricht kommt bei
  beiden an; Bob macht Carol zur Beobachterin, ihre Privatnachricht wird abgelehnt; Bob kickt Alice nicht, aber Carol
  – Carol getrennt mit Grund `Kicked`, Alice sieht sie gehen, Bob speichert sie als User, nicht da; Topic-Lock aus,
  Passwort und Peer-Limit 5 in Bobs Datenbank, Bob liest das Passwort, ändert das Limit aber nicht; Bob ignoriert
  Alice – ihre Nachricht wird nicht gespeichert, nach dem Aufheben die nächste schon).
- `FakeToxGroups` (der Ersatz für toxcore) kann die neuen Aufrufe, zeichnet sie auf und lässt sie mit
  Fehlercodes scheitern.

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build assembleDebugAndroidTest` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (15 min 50 s); 846 Unit-Tests (app 629, core 89, domain 128), 0 übersprungen, 0 fehlgeschlagen; alle drei Testaufgaben liefen in diesem Lauf. Neu in D4: 19 (domain 9, app 10) |
| Laufzeit der Tests auf echtem toxcore | `ToxWrapperGroupModerationTest` 38 s (3 Tests), `GroupModerationIntegrationTest` 19 s; `ToxWrapperGroupTest` (24 s) und `GroupIntegrationTest` (12 s) aus D1 weiter grün, ebenso `GroupManagerTest` (24) |
| Instrumentierte Tests | **nur gebaut** (`assembleDebugAndroidTest` für app, core, domain), nicht ausgeführt; D4 bringt keine neuen und keine neue Bindung für Dagger mit |
| Lint | app 0 Fehler, 13 Warnungen, domain 1 Warnung, core und tox4j keine – keine davon in einer Datei von D4 |
| ktlint | sauber |
| `reuse lint` | konform (1045 Dateien mit Urheber- und Lizenzangabe) |
| Neue Abhängigkeiten | keine |

**Grenzen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator, keine Oberfläche.** Ob die Oberfläche später nur anbietet, was
  `GroupCapabilities` erlaubt, prüft erst deren Track.
- **Kein anderer Client als Gegenstelle:** alle drei Seiten nutzten dieselben Bindings mit c-toxcore 0.2.25 auf
  demselben Rechner über 127.0.0.1, ohne DHT im Internet.
- **Wiederverbinden** ist mit echtem toxcore nur für eine von Hand getrennte private Gruppe in derselben laufenden
  Instanz geprüft (über `ToxWrapper`); nach einem Kick, nach einem Neustart und über `GroupManager.reconnect`
  nur mit dem Ersatz für toxcore.
- Nicht geprüft: Beitritt mit falschem oder fehlendem Passwort (gehört zu D2), dass ein volles Peer-Limit einen
  Beitritt abweist, was „privat“ an der Ankündigung im DHT ändert (nur, dass die anderen den neuen Zustand sehen),
  der Verlust des Ignorierens bei einem Neustart (aus den Quellen).
- **Ignorieren** gilt nur, solange die App läuft; danach empfängt Toxi den Peer wieder, bis der Nutzer ihn erneut
  ignoriert. Das muss die Oberfläche so sagen, bis es gespeichert wird.
- **Kick mit `FAIL_SEND`:** toxcore hat den Peer dann schon herabgestuft, aber den Kick nicht verschickt. Toxi meldet
  `SendFailed` und speichert nichts; die gespeicherte Rolle stimmt bis zum nächsten `moderation`-Event nicht.
- Wie in D1 sind Prüfung „Peer-ID gehört zum Schlüssel“ und Aufruf zwei Aufrufe der Bindings; toxcore kann
  dazwischen auf seinem Thread iterieren und die Peer-ID neu vergeben (sehr kurzes Fenster, nicht beobachtet).

**Offene Punkte:** Ignorierte Peers dauerhaft speichern (Spalte in `group_peers`, Migration 7 → 8);
`changeGroupPassword` beim Zusammenführen mit dem Passwort beim Anlegen (D2) abgleichen; eigener Status in der
Gruppe (`tox_group_self_set_status`) nicht angebunden; die Oberfläche für D4.

### Nachtrag zu §26: geprüfter Stand auf `main` nach dem Zusammenführen

Zusammengeführt mit `git merge --no-ff ui/d4` (Merge `c10fdada`; Konflikt nur in diesem Protokoll, beide Abschnitte
behalten). Danach auf `main`, KSP-Caches gelöscht: `./gradlew --max-workers=2 build assembleDebugAndroidTest
--no-build-cache --rerun-tasks` → **BUILD SUCCESSFUL in 18m 18s**.

| Prüfung | Ergebnis |
|---|---|
| Unit-Tests | **846/846** grün (app 629, core 89, domain 128), 0 übersprungen; darin die Tests mit drei echten toxcore-Instanzen |
| Lint | 0 Fehler, 13 Warnungen (wie vorher) |
| ktlint | sauber |
| `reuse lint` | konform (REUSE 3.3) |
| Release-APK (unsigniert) | 16 562 604 Bytes |
| Test-APK | 1 180 913 Bytes, kompiliert; nicht ausgeführt (kein Emulator) |

Nicht geprüft bleibt, was §26 aufzählt (Gerät, andere Clients, falsches Passwort beim Beitritt, volles Peer-Limit).

## 27. T6 Teil 2: Metadaten aus MP4/MOV entfernen

**Was.** Videos und Audio im ISO-Basismedienformat (ISO/IEC 14496-12) und im QuickTime-Format – MP4, MOV,
M4A/M4V, 3GP/3G2 – gehen mit eingeschaltetem „Metadaten entfernen“ jetzt als bereinigte Kopie hinaus, statt nur die
Rückfrage aus §19 zu bekommen. Reines JVM in `domain/metadata/IsoMediaScrubber.kt`, eingehängt in `ScrubEngine`
(neues `ScrubFormat.IsoMedia`); `ChatViewModel`, `FileTransferManager` und die Rückfrage bleiben, wie sie sind.
Nichts wird dekodiert, kodiert oder neu gemuxt, keine neue Abhängigkeit, keine Schema-Änderung.

**Erkennung am Inhalt**, nicht an Name oder MIME-Typ: erster Kasten `ftyp`, dessen Hauptmarke kein Standbild ist,
oder – bei alten QuickTime-Dateien ohne `ftyp` – `moov`, `mdat`, `wide`, `free`, `skip` oder `pnot`. MKV/WebM
(EBML), DASH-Segmente (`styp`), HEIC und AVIF zählen nicht dazu und bekommen weiter die Rückfrage.

**Entscheidung: an Ort und Stelle überschreiben, nicht herausschneiden.** Jeder Kasten, der weg muss, wird ein
`free`-Kasten derselben Größe, mit demselben Größenfeld (32 oder 64 Bit) und nur Nullen dahinter; kein Byte
verschiebt sich. Damit bleiben alle Positionsangaben der Datei richtig, ohne dass Toxi eine davon anfasst:
`stco`/`co64` (Lage der Chunks), in fragmentierten Dateien `base_data_offset` in `tfhd`, `data_offset` in `trun`, die
Referenzen in `sidx` und die `moof`-Positionen in `mfra`/`tfra`. Herausschneiden hätte verlangt, all diese Tabellen
umzurechnen, für 64-Bit-Positionen und Fragmente jeweils eigens; ein Rechenfehler zeigt falsche Bilder oder bricht
die Datei, und hier läuft kein echter Player, der das merken würde. Überschreiben dagegen lässt sich im Test Byte für
Byte nachprüfen (jedes geänderte Byte liegt in einem entfernten Kasten, einem Zeitfeld oder in ungenutzten Bytes von
`mdat`). `free` darf nach ISO/IEC 14496-12 in jedem Container stehen und wird von Lesern übersprungen. **Preis:** die
Kopie ist genauso groß wie das Original, und dass und wie viel entfernt wurde, sieht man an den `free`-Kästen. Nur
Samsungs Anhang am Dateiende wird abgeschnitten (auf ihn zeigt nichts).

**Ablauf.** Das Video wird einmal ganz in den App-Cache kopiert (der Index `moov` darf hinter den Mediendaten
liegen) und dann mit `RandomAccessFile` gelesen: Kastenköpfe, `moov` und die Kästen der Fragmente, nie die
Mediendaten selbst. Erst entsteht der ganze Plan, dann wird geschrieben; danach liest Toxi die Kopie mit denselben
Regeln noch einmal – sie muss gültig sein und darf nichts mehr zu entfernen haben, sonst `CannotClean`. Das ersetzt
für Videos die Prüfung mit `BitmapFactory`. Ist nichts zu entfernen, geht das Original hinaus (`Unchanged`).

**Regel je Kasten:**

| Kasten | Regel | Grund |
|---|---|---|
| `ftyp` | bleibt; muss der erste Kasten sein; eine Standbild-Marke (`mif1`, `msf1`, `heic`, `avif`, `crx ` …) unter Haupt- oder kompatiblen Marken → Rückfrage | HEIF, AVIF, Canon CR3 nutzen dasselbe Format (siehe unten) |
| `mvhd`, `tkhd`, `mdhd` | bleiben; Erstellungs- und Änderungszeit werden 0, Version und Größe bleiben (die Größe je Version wird geprüft) | Aufnahmezeit |
| in `moov`: `iods`, `mvex` (`mehd`, `trex`, `leva`, `trep`), QuickTime `ctab`, `clip`; in `trak`: `tref`, `edts` (Schnittliste), `trgr`, QuickTime `load`, `imap`, `matt`, `txas`, `tapt`, `clip`; in `mdia`: `hdlr`, `elng`; in `minf`: `vmhd`, `smhd`, `hmhd`, `nmhd`, `sthd`, `gmhd`, `hdlr`, `dinf`/`dref`; `stbl` mit `stsd` (Codecs), `stts`, `ctts`, `cslg`, `stss`, `stps`, `sdtp`, `stsh`, `padb`, `stdp`, `sbgp`, `sgpd`, `subs`, `csgp`, `stsc`, `stsz`/`stz2`, `stco`/`co64` | bleiben Byte für Byte | für die Wiedergabe nötig; die Drehung (Matrix in `tkhd`) bleibt |
| `mdat` | bleibt; in Dateien ohne Fragmente wird jedes Byte genullt, das keine behaltene Spur als Sample benutzt | Samples entfernter Spuren, liegengebliebene Reste |
| `udta` und `meta`, auf jeder Ebene | → `free` | Titel, Interpret, Kommentar, Cover (`covr`), Ort (`©xyz`, `loci`), `XMP_`, Apples `keys`/`ilst` (Ort, Hersteller, Modell, Software, Datum), Samsungs `smta`, Androids `com.android.*`, GoPros Kameradaten, 3GPP `titl`/`auth`/…, Nero-Kapitel `chpl`, jeder `©…`-Eintrag |
| `uuid`, auf jeder Ebene | → `free`; die drei PIFF-Schutzkästen → geschützt | XMP (`be7acfcb-…`), C2PA, Herstellerdaten |
| `pnot`, `PICT` | → `free` | QuickTime-Vorschaubild |
| `prft` | → `free` | Uhrzeit des Erzeugers (NTP) |
| `free`, `skip`, `wide` | Inhalt genullt | kann Reste alter Metadaten enthalten |
| Spur mit Handler `meta` (zeitgesteuerte Metadaten: iPhone `mebx`, GoPro `gpmd` …) oder `tmcd` (Timecode) | ganze Spur → `free`, ihre Samples nach der `mdat`-Regel genullt; Verweise (`tref`) behaltener Spuren, die nur auf entfernte zeigen → `free`; ein Verweis auf behaltene **und** entfernte Spuren → Rückfrage | Positionen, Gesichter, Sensordaten; Timecode ist oft die Uhrzeit der Aufnahme |
| Spur mit anderem Handler als `vide`, `soun`, `meta`, `tmcd` (Untertitel `text`/`sbtl`/`subt`, `clcp`, Hint, Bildfolgen `pict` …) | Rückfrage | Inhalt nicht beurteilbar; Drohnen schreiben z. B. GPS-Daten in Untertitel |
| `moof` (`mfhd`, `traf` mit `tfhd`, `tfdt`, `trun`, `sbgp`, `sgpd`, `subs`, `saiz`, `saio`, `sdtp`), `sidx`, `ssix`, `styp`, `pdin`, `mfra` (`tfra`, `mfro`) | bleiben | Fragmente; `meta`, `udta`, `uuid` und Unbekanntes darin → `free` |
| Samsungs Anhang (Blöcke, Verzeichnis `SEFH`, Länge, `SEFT`) hinter dem letzten Kasten | abgeschnitten, wenn das Verzeichnis stimmig ist und die Kästen genau dort enden; sonst Rückfrage | Aufnahmezeit, Ländercode u. a. |
| unbekannter Kasten, auf jeder Ebene | → `free` | ISO/IEC 14496-12 verlangt, dass Leser unbekannte Kästen überspringen; was ein Player braucht, steht oben. Konservativ im Sinn des Datenschutzes: nichts Unbekanntes geht unbesehen hinaus |
| Strukturkasten an falscher Stelle (`moov` in `moov`, `trak` in `trak`, `mdat` in `moov` …) | beschädigt → Rückfrage | |
| `cmov` (komprimiertes `moov`), `rmra` (Referenzfilm), Datenreferenz auf eine andere Datei oder mit Pfad, `saiz`/`saio` außerhalb von Fragmenten | Rückfrage | Toxi kann nicht hineinsehen bzw. nicht prüfen, worauf sie zeigen |
| Beschreibungen `encv`, `enca`, `enct`, `encs`, `encf`, `encm`, `drms`, `drmi`, `aavd`; `sinf` in einer Beschreibung; `pssh`; `senc`; PIFF-UUIDs | geschützt → Rückfrage | verschlüsselt oder DRM |

**Streng:** falsche oder abgeschnittene Größen, Größe 0 unterhalb der obersten Ebene (oben heißt 0 „bis zum
Dateiende“, ist also immer der letzte Kasten), 64-Bit-Größe unter 16, Bytes nach dem letzten Kasten, fehlendes `moov`
oder `mdat`, zwei `moov`, `ftyp` nicht vorn, Pflichtkästen nicht genau einmal (`mvhd`, `tkhd`, `mdia`, `mdhd`, `hdlr`,
`minf`, `dinf`, `dref`, `stbl`, `stsd`, `stsc`, `stsz`/`stz2`, `stco`/`co64`, `mfhd`, `tfhd`), unbekannte Versionen,
Probentabellen, die nicht zusammenpassen, Samples außerhalb von `mdat`, doppelte Track-IDs, Fragmente ohne `mvex`
→ `CannotClean`, keine Ausgabedatei. **Tiefe:** Toxi steigt nur in die Container der Tabelle ab (am tiefsten
`moov/trak/mdia/minf/stbl/stsd` und `…/dinf/dref`); ein Strukturkasten anderswo ist ein Fehler, und was überschrieben
wird, liest Toxi gar nicht – beliebig tiefe Verschachtelung kann weder durchrutschen noch den Parser in die Tiefe
treiben. **Grenzen:** `stsd` 1 MiB, je Probentabelle 8 MiB, 16 Mio. Samples je Spur, 1 Mio. Chunks je Datei,
darüber Rückfrage (reicht für viele Stunden Video).

**Fragmentierte Dateien** (`moof`) gehen, weil sich keine Position ändert. Dort wird `mdat` aber nicht nach
ungenutzten Bytes durchsucht (die Samples stehen in den Fragmenten, deren `trun`-Tabellen Toxi nicht nachrechnet),
und eine Spur, die entfernt werden müsste, führt zur Rückfrage. **64-Bit-Größen** (`mdat` über 4 GiB) und `co64`
gehen ebenfalls.

**HEIC/HEIF/AVIF: weiter Rückfrage.** Dort liegen Exif und XMP als eigene Items im obersten `meta`, gefunden über
`iinf`, `iloc` und `iref`. Sie sauber zu entfernen hieße, `iinf`, `iloc`, `iref` und `ipma` gemeinsam
umzuschreiben (mit Gitterbildern, Vorschaubildern, Alpha- und Tiefenbildern und den drei Lageverfahren von `iloc`)
und die Item-Daten in `mdat` oder `idat` zu nullen. Mit derselben Strenge prüfen ließe sich das hier nicht: es gibt
keine echte HEIC-Datei (kein Gerät; FFmpeg 6.1 schreibt kein HEIC, `libheif`/`heif-enc` fehlen), und Robolectrics
`BitmapFactory` dekodiert kein HEIF – kein Beleg also, dass das Bild danach noch angezeigt wird. Eine Standbild-Marke
oder ein oberstes `meta` mit Handler `pict` führt deshalb zur Rückfrage, nie zu einem Bild ohne Bilddaten.

**Sichtbare Texte** (EN/DE, `strings_privacy.xml`): neuer Absatz „Videos und Audio (MP4, MOV, M4A, 3GP)“ – was
entfernt wird, dass Bild und Ton nicht neu komprimiert werden und dass Toxi bei Untertiteln und anderen Spuren
nachfragt; der Satz zu den Formaten mit Rückfrage nennt jetzt „MKV, WebM, PDF, HEIC, AVIF und alle anderen
Dateien“. Die Rückfrage selbst nennt keine Formate und bleibt.

**Tests.** `IsoMediaScrubberTest` (18, JVM) mit zwei Arten von Dateien:
- **Selbst gebaute Filme** (`IsoFixtures.kt`, nach ISO/IEC 14496-12 und den QuickTime-Beschreibungen): Video-, Ton-,
  Positions- (`mebx`, Samples mit GPS) und Timecode-Spur, `udta` mit `©xyz`, `©mak`, `loci`, `XMP_`, `smta`, `meta`
  mit `keys`/`ilst`, XMP-`uuid`, `pnot`/`PICT`, `free` mit Geheimnis, liegengebliebene Bytes in `mdat`; Index vorn
  oder hinten, 32- und 64-Bit-Größen mit `stco` bzw. `co64`, Samsung-Anhang, fragmentierte Filme mit `sidx`,
  `moof`, `mfra`. Ein **eigener, unabhängiger Leser im Test** prüft danach: kein Geheimnis mehr in der Datei, Größe
  gleich, jedes geänderte Byte liegt in einem entfernten Kasten, einem Zeitfeld oder ungenutzten `mdat`-Bytes; die
  Samples jeder behaltenen Spur, über `stsc`/`stsz`/`stco` der **Kopie** aufgesucht, sind dieselben Bytes wie im
  Original; Zeiten 0; ungenutzte `mdat`-Bytes 0; in fragmentierten Filmen alles außerhalb von `moov` gleich.
- **Echte kleine Dateien aus FFmpeg 6.1.1** (`domain/src/test/resources/metadata/iso/`, 2,5–12 KiB, aus Testbild und
  Sinuston erzeugt mit `scripts/fixtures/iso-media/make-fixtures.sh`, nichts heruntergeladen): MP4 mit Index vorn,
  QuickTime mit Apples `keys` und Timecode-Spur, fragmentiertes MP4 mit `sidx`/`mfra`, M4A mit Cover, 3GP mit
  `titl`/`auth`/`loci`. Gleiche Prüfungen.
- **Ablehnung:** 23 Arten beschädigter Filme (Größen, Größe 0, 64-Bit-Größe, Müll am Ende, fehlendes oder doppeltes
  `moov`, `ftyp` nicht vorn, Strukturkästen an falscher Stelle, zu tiefe Verschachtelung, Tabellen, die nicht
  passen, Chunks außerhalb von `mdat` …), der Film an **jeder** Byteposition abgeschnitten, 1 500 zufällig
  veränderte Filme (nie eine Ausnahme; was angenommen wird, behält seine Samples), Abbruch an jedem Prüfpunkt →
  nie eine Datei im Arbeitsverzeichnis; verschlüsselt (`encv`, `sinf`, `pssh`, `senc`, PIFF) → geschützt; HEIF,
  AVIF, CR3, Untertitel- und Hint-Spuren, externe Datenreferenzen, `cmov`, gemischte `tref` → Rückfrage.
- **Größer als der Heap:** ein Film mit **603 980 426 Bytes** läuft in einer Test-JVM mit **536 870 912 Bytes** Heap
  durch (0,6 s).

`ScrubEngineTest`: MKV, WebM, AVIF und ein DASH-Segment bleiben unberührt (statt MP4). `OutgoingFilesTest` (+1,
Robolectric, echtes ViewModel, echter `FileTransferManager`): ein MP4 wird als Kopie gleicher Größe angeboten,
gesendet ohne Geheimnis, `ftyp` und Bilddaten byteidentisch, Original unverändert, Kopie danach gelöscht.
`SettingsScreenTest`: die neuen Sätze stehen im Einstellungstext.

**Wiedergabe, geprüft mit FFmpeg** (`scripts/fixtures/iso-media/check-with-ffprobe.sh`, nur für Tests; Bericht:
`docs/modernization/evidence/t6/iso-media-ffprobe.txt`): Für alle fünf FFmpeg-Dateien liest `ffprobe` 6.1.1 die
bereinigte Kopie ohne Warnung, Bild- und Tonspuren sind dieselben, alle Pakete sind gleich (Größe, Zeitstempel,
MD5 per `framemd5`: m4a 5, faststart 10, fragmented 19, mov 10, 3gp 10), und `ffmpeg -f null` dekodiert die Kopie
ohne Fehler bis zum Ende. Titel, Interpret, Kommentar, Ort, Gerät und Datum fehlen danach; die Timecode-Spur der
MOV ist weg (1 Datenspur vorher, 0 nachher).

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build assembleDebugAndroidTest` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (17 min 51 s); 865 Unit-Tests (app 630, core 89, domain 146), 0 übersprungen, 0 fehlgeschlagen. Neu: 19 (domain 18, app 1). Die app-Tests liefen in diesem Lauf; die domain-Tests (alle 146, mit nativen Tests) liefen unmittelbar davor auf demselben Stand und waren deshalb „up to date“; core kam aus dem Build-Cache (in §27 unverändert) |
| Prüfung mit FFmpeg 6.1.1 | 5/5 Dateien: ffprobe ohne Warnung, alle Pakete gleich, Kopie dekodiert bis zum Ende (Bericht in `evidence/t6/`) |
| Instrumentierte Tests | **nur gebaut** (Test-APK 1 180 913 Bytes), nicht ausgeführt (kein Emulator); keine neuen, keine neue Dagger-Bindung |
| Lint | app 0 Fehler, 12 Warnungen, domain 1 Warnung, core und tox4j keine – keine davon in einer Datei von §27 |
| ktlint | sauber |
| `reuse lint` | konform (1056 Dateien mit Urheber- und Lizenzangabe) |
| Release-APK (unsigniert) | 16 570 652 Bytes (8 048 mehr als auf `main`) |
| Neue Abhängigkeiten | keine; FFmpeg nur auf der Baumaschine, um die Testdateien zu erzeugen und die Kopien zu prüfen |

**Nicht verifiziert:**
- **Kein Gerät, kein Emulator, keine echte Kamera-Datei.** Keine Datei von iPhone, Samsung, Pixel, GoPro oder DJI
  wurde bereinigt; deren Kästen (`mebx`-Spuren, `keys`, `smta`, `SEFT`, GoPro-`udta`) sind nach öffentlichen
  Beschreibungen nachgebaut. Samsungs Anhang folgt allein dem Leser von ExifTool (`Samsung.pm`); weicht ein Gerät
  davon ab, kommt die Rückfrage, nicht eine halbe Bereinigung.
- **Wiedergabe nur mit FFmpeg 6.1.1 geprüft.** Ob Androids `MediaExtractor`/ExoPlayer, die Galerie-Apps,
  QuickTime, VLC oder Browser `free` mitten in `moov`, `trak`, `tref` oder `stbl` ebenso überspringen, ist nicht
  ausprobiert (die Norm verlangt es). Die Prüfung in der App liest die Kopie nur mit Toxis eigenem Leser.
- Große echte Videos (Gigabytes, Stunden) liefen nicht; belegt ist nur, dass die Datei nie im Speicher liegt.

**Bleibt in der Datei:** Name der Handler (`VideoHandler`, bei Apple `Core Media Video`), Kompressorname und
Hersteller-Kennung in der Codec-Beschreibung (`stsd`, z. B. „Lavc60.31.102 libx264“), Marken in `ftyp`, Dauer,
Zeitskala, Bildgröße, Drehung, Sprache, Schnittliste; alles in den Samples selbst – etwa die Einstellungen des
Encoders, die x264 in jedes Video schreibt, oder ins Bild eingeblendete Angaben wie Datum und Ort bei Dashcams;
in fragmentierten Dateien Bytes in `mdat`, die kein Sample benutzt. Wie groß die entfernten Daten waren, verraten
die `free`-Kästen.

**Geht verloren, obwohl harmlos:** Titel und Cover von M4A-Musik, Nero-Kapitel, Androids
`com.android.capture.fps` (eine Galerie erkennt Zeitlupe dann womöglich nicht mehr), Timecode-Spuren und Apples
`mebx`-Spuren (z. B. Fokusdaten des Kinomodus). Wer das behalten will, schaltet „Metadaten entfernen“ aus.

**Kosten:** Das Video liegt während der Bereinigung einmal ganz im App-Cache (so groß wie das Original); reicht
der Platz nicht, schlägt das Kopieren fehl und es kommt die Rückfrage wie bei jedem anderen Fehler.

### Nachtrag zu §25 und §27: geprüfter Stand auf `main` nach dem Zusammenführen

D2/D3 (§25) und T6 Teil 2 (§27) sind auf `main` zusammengeführt und gemeinsam mit einem Build ohne Cache geprüft.

**Beim Zusammenführen von D2/D3 mit D4 geändert** (was §25 unter „Beim Zusammenführen mit D4“ verlangt):
- `failureRes` in `ui/group/GroupFailures.kt` kennt `SameRole` und `BadPeerLimit` (Texte EN/DE).
- „Neu verbinden“ im Gruppenchat ruft `GroupManager.reconnect` aus D4 statt `join`: unter dem Namen, den toxcore
  für uns in der Gruppe hat, nicht unter dem aus der Datenbank.
- Das Passwort beim Anlegen bleibt in `ToxWrapper.createGroup` (setzen gleich nach `tox_group_new`, bei Ablehnung
  die neue Gruppe wieder verlassen); es auf `changeGroupPassword` umzustellen, brächte nichts außer einem zweiten
  Weg zum selben Aufruf. Der D4-Test `ToxWrapperGroupModerationTest` legt seine Gruppe mit dem neuen Parameter an.

**Behoben, von D2/D3 gemeldet:** Scheiterte bei einer langen Gruppennachricht ein späterer Teil, kam der ganze Text
zurück ins Feld, obwohl die ersten Teile angekommen und gespeichert waren; erneutes Senden hätte sie wiederholt.
`GroupResult.Failed` trägt jetzt den Rest (`unsent`), der nicht hinausging, und nur der kommt zurück ins Feld
(Test in `GroupManagerTest`).

**Ein unzuverlässiger Test aus T5 (§23), nicht gelöst.** Der erste vollständige Build nach D2/D3 scheiterte an
einem einzigen Test, `HttpsWakeTransportTest` „a proxy that does not answer …“: Statt abgewiesen zu werden, bekam
der Aufruf über einen eben geschlossenen SOCKS-Port eine Antwort (`Answered`). Drei Einzelläufe der Klasse danach:
einer hing über 14 Minuten in `testDebugUnitTest` und wurde abgebrochen (keine Ergebnisse), zwei liefen grün
(19/19, je rund 10 s).
- **Kein Fehler der App, soweit geprüft:** Ein Socket mit ausdrücklich angegebenem SOCKS-Proxy fällt im JDK nie auf
  eine direkte Verbindung zurück (Quelltext von `SocksSocketImpl`); ein Versuch mit Java 21 auf dieser Maschine,
  20 000 Verbindungen über einen geschlossenen Proxy-Port, wurde jedes Mal abgewiesen, keine erreichte das Ziel
  direkt. Auf Android ist das nicht geprüft.
- **Geändert:** Die beiden Tests, die einen Port schließen und dann Abweisung erwarten, halten ihn jetzt mit einem
  gebundenen, nicht lauschenden Socket (abgewiesen und für andere belegt, auf dieser Maschine geprüft).
- **Offen:** woher die Antwort kam und warum der eine Lauf hing. Meine erste Vermutung im Commit (Debug- und
  Release-Tests liefen gleichzeitig) war falsch: `build` führt nur `testDebugUnitTest` aus. Die Ursache wird
  gesondert untersucht.

**Bekannte Grenze aus D1, nicht behoben:** Nach dem Start meldet Tox seine Gruppen aus einer Koroutine; eine
Gruppe, die in diesen Millisekunden angelegt wird, steht nicht in der Liste und würde als „nicht im Profil“
markiert. In der App liegen zwischen Start und Anlegen Sekunden; die Tests warten auf die Meldung. Eine saubere
Lösung müsste toxcore beim Abgleich erneut fragen, und der läuft im Schreib-Thread der Datenbank.
(Inzwischen behoben, siehe „Nachtrag zu §24: Gruppen, die beim Start angelegt werden“ unten.)

| Prüfung | Ergebnis |
|---|---|
| Build | `./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks`, **BUILD SUCCESSFUL** in 20 min 3 s |
| Unit-Tests | **919 von 919 bestanden** (app 682, core 89, domain 148), 0 übersprungen |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), alle schon vorher vorhanden |
| ktlint | sauber |
| `reuse lint` | konform (1083 Dateien) |
| Release-APK (unsigniert) | 16 716 608 Bytes |
| Test-APK | 1 181 329 Bytes, kompiliert; nicht ausgeführt (kein Emulator) |

Danach nur noch ein Kommentar im Wake-Test korrigiert (die falsche Vermutung oben); die Klasse lief danach erneut
grün (19/19). Nicht geprüft bleibt, was §25 und §27 aufzählen: Gerät, andere Tox-Clients als Gegenstelle,
Migration 7 → 8 auf SQLCipher am Gerät, echte Kamera-Videos, Wiedergabe außerhalb von FFmpeg.

## 28. D4 (Oberfläche): Verwaltung in den Gruppeninfos, Ignorieren gespeichert

**Zur Nummer.** §27 gehört T6 Teil 2. Dieser Abschnitt bringt die Migration 8 → 9 der Nachrichtendatenbank.

**Was.** Die Verwaltung aus §26 bekommt ihre Oberfläche, in den Gruppeninfos von D2/D3. Nur die öffentliche API aus
`tox.h` über die vorhandenen Bindings, keine Protokolländerung, keine neue Abhängigkeit. Regeln:
`GROUPS_DESIGN.md` Abschnitte 2, 7, 10 und neu 11.
- **Einstellungen** (Topic, wer es ändern darf, wer an alle schreiben darf, Privacy, Passwort, Peer-Limit) sieht
  jeder; Bedienelemente nur, wo `GroupCapabilities` es erlaubt: das Topic nach Rolle und Topic-Lock (Dialog, höchstens
  512 Byte, leer entfernt es), alles andere nur der Gründer und nur, solange die Gruppe nicht getrennt ist – sonst ein
  Hinweis, warum nicht. Topic-Lock als Schalter, Voice-State als Auswahl, Peer-Limit 1 bis 65 535, Passwort setzen,
  ändern oder entfernen (höchstens 32 Byte, „verschlüsselt nichts zusätzlich“).
- **Mitglieder:** Zeile mit Rolle, da/nicht da, ignoriert. Antippen öffnet ein Blatt mit genau dem, was
  `GroupPeerCapabilities` erlaubt – privat schreiben, Moderator/Mitglied/Beobachter (je mit einem Satz, was die Rolle
  darf), aus der Gruppe entfernen, ignorieren oder nicht mehr. Ein Mitglied ohne erlaubte Aktion ist kein Knopf;
  ausgegraute Knöpfe gibt es nicht.
- **Rückfragen:** Entfernen, öffentlich machen, privat machen, Passwort entfernen, Trennen (Texte in GROUPS_DESIGN
  Abschnitt 11). „Öffentlich machen“ ist als destruktiv markiert und sagt, dass die Gruppe dann im DHT steht und wer
  den Eintrag speichert oder abfragt, Chat-ID und IP-Adressen von Mitgliedern sieht – nicht zurückzunehmen.
- **Verbindung:** „Trennen“ und „Erneut verbinden“ (`GroupManager.disconnect`/`reconnect`) in einem eigenen Abschnitt
  der Gruppeninfos, mit dem Hinweis, dass eine private Gruppe nur über Mitglieder gefunden wird, die die App kannte
  (der optionale Punkt 3 des Auftrags).
- **Ignorieren gespeichert:** neue Tabelle `group_ignored_peers` (Chat-ID, Gruppenschlüssel des Peers; löscht mit der
  Gruppe), Migration 8 → 9, `core/schemas/…/9.json`. Der `GroupManager` liest sie einmal, wenn er sie zum ersten Mal
  braucht, hält Speicher und Datenbank danach gleich und setzt toxcores Merker bei jedem Beitritt des Peers neu –
  nach Wiederverbinden und jetzt auch nach einem Neustart der App. Der Text bleibt „nur auf diesem Gerät“.
- **Fehler:** jeder `GroupFailure`, den die neuen Aktionen liefern können (`SameRole`, `BadPeerLimit`, `NoPermission`,
  `PeerNotThere`, `Disconnected`, `TooLong`, `NotMember`, `SendFailed`, `Failed` und neu `NotPassedOn`), als Satz
  auf Englisch und Deutsch; ein zu langes Passwort nennt die 32 Byte.
- **Chat-Banner nach dem Entfernen aus einer privaten Gruppe** (D3) bietet jetzt „Erneut verbinden“ an (Befund
  unten).

**Entscheidungen.**
- **Eigene Tabelle statt Spalte in `group_peers`.** `putPeer` schreibt Peers als `@Upsert`, wie toxcore sie meldet;
  eine Spalte dort hätte jedes Melden zurückgesetzt. Außerdem lässt sich ein Peer ignorieren, zu dem Toxi noch keine
  Zeile hat. Das Einfügen prüft, dass die Gruppe existiert (sonst nichts), damit eine Aktion für einen gerade
  gelöschten Chat nicht an der Fremdschlüsselprüfung scheitert.
- **Der Text zum Entfernen weicht vom Auftrag ab.** Der Auftrag nennt für private Gruppen „mit neuer Einladung“. Der
  Test mit zwei echten Instanzen zeigt: ein entfernter Peer kommt durch bloßes Neu-Verbinden zurück. Ein Text, der
  nur die Einladung nennt, hätte dem Gründer eine Sperre versprochen, die es nicht gibt. Der Dialog sagt deshalb: kein
  Bann, zurück in eine öffentliche Gruppe per Chat-ID, in eine private per Einladung oder durch Neu-Verbinden,
  solange die App noch ein Mitglied erreicht.
- **`GroupFailure.NotPassedOn`.** Meldet `tox.c` für eine Einstellung des Gründers `FAIL_SEND`, hat toxcore sie in der
  Regel schon übernommen. Vorher speicherte Toxi dann nichts und hätte „nicht geändert“ gesagt. Jetzt fragt der
  `GroupManager` toxcore, speichert die Einstellung, wenn toxcore sie hat, und die Oberfläche sagt „Geändert. … noch
  nicht weitergegeben“. Hat toxcore sie nicht (Topic-Lock einschalten), bleibt es `SendFailed` und „Nicht geändert“.
- **Erneut verbinden in den Infos** nur in einer getrennten Gruppe ohne Grund von toxcore; nach falschem Passwort,
  voller Gruppe, nicht gefundener Gruppe oder dem Entfernen bleibt es beim Banner im Chat (D3), der je nach Privacy
  das Richtige anbietet.
- **Blatt eines Mitglieds** ganz geöffnet und scrollbar, damit jede Aktion samt Erklärung sichtbar ist.
- **Bestehendes Passwort wird nicht angezeigt;** der Dialog setzt nur ein neues oder entfernt es.

**Befunde aus toxcore 0.2.25:**
- **Kick ist auch in privaten Gruppen kein Hindernis zur Rückkehr – beobachtet** (`GroupModerationFlowTest`, zwei
  Instanzen): Alice entfernt Bob, Bob ruft `reconnect`, beide sehen sich wieder, Bob ist User und schreibt. Aus den
  Quellen: nur die anderen streichen den Gekickten aus ihren gespeicherten Peers (`saved_peers_remove_entry` bei
  `GC_EXIT_TYPE_KICKED`); seine Seite behält ihre, und `handle_gc_handshake_request` lehnt nur die Beitrittsart
  „öffentlich“ in einer privaten Gruppe ab, prüft aber keine Einladung. Bisher hatte die Oberfläche (D3) gesagt, es
  brauche eine neue Einladung.
- `gc_founder_set_*` signiert den neuen geteilten Zustand und behält ihn, auch wenn das Senden scheitert; die anderen
  holen ihn beim Abgleich, den die Pings anstoßen (`do_gc_peer_state_sync`). `gc_founder_set_topic_lock` signiert
  beim Einschalten zuerst das Topic neu und nimmt bei einem Fehler alles zurück – gelesen, `FAIL_SEND` selbst wurde
  nicht ausgelöst (nur mit dem Ersatz für toxcore nachgestellt).
- Trennen und Erneut verbinden einer privaten Gruppe mit bestätigten Peers über die Gruppeninfos – **beobachtet**.
- Ignorieren nach einem Neustart der App: Alices Nachricht kommt nicht in Bobs Datenbank, nach dem Aufheben die
  nächste schon – **beobachtet**. Toxi verwirft Nachrichten eines Ignorierten auch selbst (§26); der Test zeigt also
  die Wirkung im Ganzen, nicht toxcores Merker allein.

**Tests (neu oder geändert):**
- app (Robolectric): `GroupScreensTest` (21 → 31; Gruppeninfos als Mitglied, Moderator, Gründer und Beobachter: nur
  erlaubte Aktionen, Gründer gibt Rollen, Entfernen fragt nach und sagt „kein Bann“, ein Moderator erreicht den
  Gründer nicht, Ignorieren-Texte, Einstellungen nur lesend außer für wen sie gelten, getrennt mit Hinweis,
  öffentlich/privat mit Rückfrage, Passwort setzen/ändern/entfernen mit 32-Byte-Grenze, Peer-Limit 0/65536/„zehn“
  abgelehnt, Trennen mit Rückfrage, Erneut verbinden, verlassener Chat ohne Aktionen; Banner nach dem Entfernen;
  Screenshots hell und dunkel), `GroupModelTest` (11 → 13; Aktionen je Rolle, abwesend nur ignorieren, Zustand der
  Infos je Rolle, Verbindung und Mitgliedschaft), `GroupFailuresTest` (neu, 4; jeder `GroupFailure` mit eigenem Satz
  auf Englisch und Deutsch, die Texte der Änderungen, `NotPassedOn`, Passwort zu lang), `GroupModerationTest` (9 → 11;
  Ignorieren gespeichert, nach einem Neustart mit neuem `GroupManager` über derselben Datenbank neu gesetzt, mit dem
  Chat gelöscht; `FAIL_SEND` bei Einstellungen übernommen oder nicht), `SchemaMigrationTest` (4 → 5; Version 8 öffnet
  als 9 mit allen Gruppen, Peers, Stumm und Gelesen, die Tabelle ist leer und funktioniert, Fremdschlüssel greift).
- app, **echtes toxcore über 127.0.0.1:** `GroupModerationFlowTest` (neu, 3): (1) drei Instanzen, Rollen und
  Einstellungen über das ViewModel der Gruppeninfos, die anderen sehen Rolle und Wirkung (Moderator setzt das
  gesperrte Topic, Mitglied darf nicht – auch toxcore lehnt ab, Beobachterin sendet nichts, `SameRole`, Einstellungen
  kommen an, Moderator ändert das Limit nicht, `BadPeerLimit`); (2) Ignorieren über Trennen, Erneut verbinden und
  Neustart der App (toxcore aus dem gespeicherten Profil, neuer `GroupManager`); (3) Rückkehr nach Kick in eine
  private Gruppe.
- core (instrumentiert, nur gebaut): `DatabaseMigrationTest.migrate_8_to_9` (neu) und alle Migrationen bis 9;
  `EncryptedDatabaseTest` migriert die SQLCipher-Datenbank jetzt bis 9.
- `FakeToxGroups` übernimmt eine Einstellung bei `FAIL_SEND` wie toxcore (außer Topic-Lock einschalten).

**Belege:** `docs/modernization/evidence/d4/` – `group-info-founder.jpg` (Einstellungen mit Bedienelementen,
Mitglieder mit Pfeil, ignoriert), `group-info-member.jpg` (dieselben Einstellungen als Mitglied nur lesend),
`group-member-and-confirmations.jpg` (Blatt eines Mitglieds für den Gründer, Rückfragen zu Entfernen und Öffentlich),
aus den Robolectric-Screenshots (`app/build/outputs/screenshots`).

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build assembleDebugAndroidTest` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (23 min 49 s); 941 Unit-Tests (app 704, core 89, domain 148), 0 übersprungen, 0 fehlgeschlagen. Neu in diesem Abschnitt: 22, alle in app (`GroupScreensTest` +10, `GroupModelTest` +2, `GroupFailuresTest` 4, `GroupModerationTest` +2, `SchemaMigrationTest` +1, `GroupModerationFlowTest` 3 – dieser 67 s) |
| Danach (nur einen unbenutzten Text entfernt, den der Umbau der Mitgliederzeile übrig ließ) | `:app:lintDebug` und alle Gruppen-Tests der app samt `SchemaMigrationTest` erneut: 106 Tests, 0 fehlgeschlagen |
| Instrumentierte Tests | **nur gebaut** (Test-APK 1 181 329 Bytes), nicht ausgeführt (kein Emulator); neu `DatabaseMigrationTest.migrate_8_to_9`, keine neue Dagger-Bindung |
| Lint | app 0 Fehler, 13 Warnungen, domain 1 Warnung, core und tox4j keine – keine davon in einer Datei von §28 (eine neue, `UnusedResources`, wurde behoben) |
| ktlint | sauber |
| `reuse lint` | konform (1089 Dateien mit Urheber- und Lizenzangabe) |
| Release-APK (unsigniert) | 16 771 636 Bytes (mit `main` nicht verglichen) |
| Neue Abhängigkeiten | keine |

**Grenzen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator.** Die Oberfläche ist nur unter Robolectric gelaufen (Bildschirm 411 × 891 dp,
  hell und dunkel); TalkBack, kleine Bildschirme und große Schrift sind nicht geprüft.
- **Migration 8 → 9 am Gerät** (auch mit SQLCipher) nur kompiliert, nicht ausgeführt; auf der JVM aus dem
  exportierten Schema geprüft.
- **Kein anderer Client als Gegenstelle;** alle Instanzen nutzten dieselben Bindings mit c-toxcore 0.2.25 über
  127.0.0.1, ohne DHT im Internet. Ob „öffentlich machen“ die Gruppe wirklich im DHT ankündigt und „privat machen“ die
  Ankündigung beendet, ist nur gelesen.
- Rückkehr nach Kick nur nach kurzer Zeit geprüft, solange der Gekickte die Adresse der Gründerin kannte; wie lange
  das trägt (andere Adressen, NAT, nur TCP), nicht.
- `NotPassedOn` nie mit echtem toxcore ausgelöst (es bräuchte Mitglieder, an die kein Paket rausgeht).
- Ein Kick mit `FAIL_SEND` (toxcore hat einen Moderator oder Beobachter dann schon herabgestuft) speichert weiter
  nichts; die Rolle in der Liste stimmt bis zum nächsten `moderation`-Event nicht (wie in §26).

**Offene Punkte:** Ein ignorierter Peer, der die Gruppe verlässt und neu beitritt, hat einen neuen Schlüssel und ist
nicht mehr ignoriert (so gesagt, nicht zu ändern ohne Protokoll). Eigener Status in der Gruppe weiter nicht
angebunden. D5 (lokaler Gruppenavatar) offen.

### Nachtrag zu §28: geprüfter Stand auf `main` nach dem Zusammenführen

D4 (Oberfläche) ist auf `main` zusammengeführt (Konflikt nur im BUILD_LOG: §28 steht nach dem Nachtrag zu §25/§27).
Geprüft mit einem Build ohne Cache:

| Prüfung | Ergebnis |
|---|---|
| Build | `./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks`, **BUILD SUCCESSFUL** in 24 min 12 s |
| Unit-Tests | **941 von 941 bestanden** (app 704, core 89, domain 148), 0 übersprungen; darunter `GroupModerationFlowTest` mit zwei bis drei echten toxcore-Instanzen und der Wake-Test aus §23 (diesmal grün) |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), alle schon vorher vorhanden |
| ktlint | sauber |
| `reuse lint` | konform (1089 Dateien) |
| Release-APK (unsigniert) | 16 771 128 Bytes |
| Test-APK | 1 181 329 Bytes, kompiliert; nicht ausgeführt (kein Emulator), also auch nicht der neue Migrationstest 8 → 9 |

Nicht geprüft bleibt, was §28 aufzählt: Gerät, andere Clients als Gegenstelle, das DHT im Internet (ob „öffentlich“
die Gruppe dort ankündigt, ist aus den Quellen von toxcore gelesen), `NotPassedOn` mit echtem toxcore.

### Nachtrag zu §23: Ursache des unzuverlässigen `HttpsWakeTransportTest`

Offen war (Nachtrag zu §25 und §27), woher im vollständigen Build die Antwort über den geschlossenen SOCKS-Port kam
und warum einer der Einzelläufe hing. Beides ist gefunden und liegt im Testgerüst bzw. in Javas eigener
`HttpURLConnection`, die nur die Tests benutzen. Der Produktcode ist unverändert (Zweig `ui/wakeflake`, Commits
`949308bd` und `ccb4e1e6`, nur Testcode).

**(a) `Answered` statt `Failed`: Der „geschlossene“ Test-Proxy hat den Aufruf noch angenommen.** Der alte Test
schloss den `TunnelProxy` gleich nach dem Start. Wartet dessen Thread dann schon in `accept()`, ersetzt JDK 21 unter
Linux beim `close()` nur den Dateideskriptor (`dup2`) und weckt den Thread mit einem Signal; der lauschende Socket
lebt weiter, bis der wartende `accept`-Aufruf zurückkehrt. Eine Verbindung, die in dieser Lücke ankommt, bekommt der
Thread noch (der Kernel sieht zuerst in die Warteschlange, und `NioSocketImpl.endAccept` wirft bei angenommener
Verbindung nicht), und der Proxy tunnelte sie zum Server. Unter Last kommt der geweckte Thread spät dran, die Lücke
wird groß. Der Aufruf ging also **durch** den Proxy, nicht an ihm vorbei.
- Reines JDK (Thread wartet in `accept()`, schließen, sofort verbinden): 40 von 2000 Verbindungen kamen nach
  `close()` noch zustande, 25 davon nahm der Thread an. Ohne wartenden Thread: 0 von 2000.
- Ablauf des alten Tests mit dem echten Transport: ruhige Maschine 0 von je 2000. Unter Last (8 Endlosschleifen auf
  4 Kernen) genau wie im alten Test 2 von 1200 `Answered(200)`; wartete der Proxy-Thread schon in `accept()`, 522 von
  1500. In einer gezählten Messung 266 von 600 beantwortet, davon **0** ohne Eintrag im Mitschnitt des Proxys.
- Der Test seit `072d9677` (Port von einem gebundenen, nicht lauschenden Socket gehalten): unter Last 0 von 1200.
- **Geändert:** `TunnelProxy` und `RawTlsServer` schließen eine Verbindung, die `accept()` nach `close()` noch
  liefert, statt sie zu bedienen (gleiche Last: vorher 266 von 600 beantwortet, nachher 0 von 600). Der Kommentar an
  `refusingPort()` nennt jetzt den wirklichen Grund.

**(b) Der hängende Lauf: Javas Keep-Alive-Aufräumer.** Die Thread-Dumps (`jstack`) aller hängenden Läufe zeigen
dasselbe: Der Fristwächter des Transports steht in `HttpURLConnection.disconnect()` → `KeepAliveStream.close()` und
wartet auf das Lock des Antwortstroms. Das hält der JDK-Thread „Keep-Alive-SocketCleaner“, der in
`KeepAliveStreamCleaner.run` den Rest des Bodys liest. Betroffen ist nur „a body that trickles in ever so slowly …“
(direkter Weg): Der Transport hört an der Frist auf zu lesen und schließt den Strom; das JDK gibt einen Body mit
höchstens 512 KiB Rest (`http.KeepAlive.remainingData`) an diesen Thread, der ihn unter dem Lock ausliest, hier
100 000 Bytes mit 10 Bytes je Sekunde, also fast drei Stunden (sein Zeitlimit von 5 s greift nicht, alle 100 ms
kommt ein Byte). Im selben Augenblick (gleiche Frist) ruft der Wächter `disconnect()`; `KeepAliveStream.close()`
prüft „schon weitergegeben“ ohne Lock, sieht noch `false` und wartet dann hinter dem Aufräumer.
- Frische JVM je Lauf, JUnit direkt: dieser Test allein hing in 2 von 3 und in 2 von 30 Läufen, die ganze Klasse in
  2 von 2 (nach 400 s abgebrochen). 40 Durchläufe der Klasse in **einer** JVM: kein Hänger, weil der Aufräumer dort
  seit dem ersten Durchlauf mit dessen Strom beschäftigt ist und spätere nicht mehr anfasst.
- **Geändert:** Der tröpfelnde Testserver antwortet mit `Connection: close`. Dann hält das JDK die Verbindung nicht
  offen, das Schließen des Stroms schließt den Socket, kein Aufräumer ist beteiligt. Die Prüfung im Test (Status
  200, Dauer 1,5–5 s) ist unverändert.
- **In der App nicht möglich, soweit am Quelltext prüfbar:** Androids `HttpURLConnection` ist OkHttp 2 (AOSP
  `external/okhttp`). Dort schließt `disconnect()` den Socket, ohne den Strom anzufassen, und das Schließen eines
  Bodys wartet höchstens 100 ms auf den Rest; einen Aufräum-Thread gibt es nicht. Geprüft am Quelltext von OkHttp
  2.7.5 (Maven Central); AOSP selbst war von hier aus nicht erreichbar, auf einem Gerät nicht geprüft. Auf einer
  Desktop-JVM könnte der Transport so über seine Frist hinaus hängen (Server kündigt höchstens 512 KiB an und
  tröpfelt); dort läuft Toxi nicht.

**`JAVA_TOOL_OPTIONS` (System-Proxy der Build-Maschine) spielt keine Rolle:** Alle drei Wege geben dem JDK den
`Proxy` ausdrücklich (`NO_PROXY`, HTTP, SOCKS). Dann fragen weder `HttpURLConnection` noch `Socket(Proxy)` den
`ProxySelector`, und nur der wertet `https.proxyHost` und `http.nonProxyHosts` aus. Die Testproxys verbinden sich mit
`Socket(host, port)`; dafür zählt nur `socksProxyHost`, und das ist nicht gesetzt.

| Prüfung | Ergebnis |
|---|---|
| tröpfelnder Test allein, je frische JVM | vorher 4 von 33 Läufen hängend; nachher **100 von 100** grün |
| ganze Klasse, je frische JVM | vorher 2 von 2 hängend; nachher **30 von 30** grün (19/19), unter Last **12 von 12** |
| ganze Klasse über Gradle (`:app:testDebugUnitTest --tests '*HttpsWakeTransportTest*' --rerun`) | **8 von 8** grün (19/19, 10–18 s je Lauf) |
| Build | `./gradlew --max-workers=2 build assembleDebugAndroidTest` (mit Build-Cache): **BUILD SUCCESSFUL** in 18 min 21 s |
| Unit-Tests | **919 von 919** bestanden (app 682 und domain 148 ausgeführt, core 89 aus dem Cache), 0 übersprungen |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), wie vorher |
| Test-APK | 1 181 329 Bytes, kompiliert; nicht ausgeführt (kein Emulator) |
| ktlint | sauber |

Nicht geprüft: Androids `HttpURLConnection` an der Frist und Androids `SocksSocketImpl` an einem geschlossenen
Proxy auf einem Gerät; beurteilt nur am Quelltext von OkHttp 2.7.5 bzw. von JDK 21, nicht an dem von Android.

### Nachtrag zu §23: Weckruf über SOCKS ohne den Benutzernamen des Geräts

Gefunden bei der Ursachensuche oben, im Quelltext von Android 36.1 nachgelesen (`java/lang/System.java`,
`java/net/SocksSocketImpl.java` aus dem SDK-Paket `sources;android-36.1`): Java bietet einem SOCKS5-Proxy neben
„ohne Anmeldung“ auch die Anmeldung mit Benutzername und Passwort an (RFC 1929). Wählt der Proxy diese – Tor kann
das, um Verbindungen verschiedener Anmeldungen auf verschiedene Circuits zu legen – und ist kein
`java.net.Authenticator` gesetzt, schickt Java die Systemeigenschaft `user.name` mit leerem Passwort. Auf Android ist
das der Linux-Benutzer der App (etwa `u0_a123`). Betroffen war nur der Weckruf (§23) über einen SOCKS-Proxy;
Tox selbst verbindet sich über den SOCKS-Client von toxcore, der sich nicht anmeldet.

**Geändert:** `wake/SocksLogin.kt` beantwortet eine solche Anfrage mit einem zufälligen Benutzernamen und Passwort
(je 16 Bytes aus `SecureRandom`, hexadezimal), für jeden Aufruf neu; mit Tor bekommt so jeder Weckruf einen
eigenen Circuit. Jede andere Anfrage beantwortet es mit `null`, wie ohne `Authenticator`; Toxi setzt sonst keinen.
Der Weckruf setzt ihn vor dem ersten Aufruf über SOCKS.

**Geprüft:** neuer Test mit einem SOCKS5-Testproxy, der die Anmeldung wählt und mitschreibt. Ohne die Änderung
schlug er fehl (der Proxy bekam `root`, den Benutzer dieser Maschine), mit ihr bekam der Proxy zwei
verschiedene Zufallsanmeldungen, und beide Aufrufe erreichten den Server. Alle Wake-Tests danach: 102 von 102
grün. **Nicht geprüft:** auf einem Gerät mit Orbot; ob Orbot die Anmeldung tatsächlich wählt, hängt von seiner
Tor-Konfiguration ab.

## 29. C3: Chatliste – Ungelesen-Zähler, Vorschau, Stumm, Anheften, Suche und Filter

**Was.** Die Startseite aus §16 und D2 bekommt, was ROADMAP C3 offen ließ. Migration 9 → 10 der
Nachrichtendatenbank, keine Protokolländerung, keine neue Abhängigkeit; alles bleibt auf dem Gerät.
- **Ungelesen-Zähler für Kontakte** wie bei Gruppen (§25): neue Spalte `contacts.last_read_id`, die ID der letzten
  gesehenen Nachricht. Gezählt werden empfangene Nachrichten (auch Dateien) mit größerer ID. Die IDs vergibt SQLite
  mit `AUTOINCREMENT` und nie zweimal; Löschen einzelner Nachrichten oder des ganzen Verlaufs hält den Zähler deshalb
  richtig. Gelesen wird beim Öffnen des Chats, bei jeder Nachricht, die in den offenen Chat kommt, über „Als gelesen
  markieren“ in der Liste und aus der Benachrichtigung (Antworten, Als gelesen markieren).
- **Vorschau der letzten Nachricht** in der zweiten Zeile: eigene mit „Du: …“, Aktionen als „* …“, Dateien als
  „Datei: Name“ bzw. „Du hast eine Datei gesendet: Name“ mit Büroklammer – nie eine rohe ID. Vorrang wie bisher:
  tippt gerade, dann Entwurf, dann die letzte Nachricht, dann der Statustext.
- **Stumm je Kontakt** (`contacts.muted`): keine Benachrichtigung für Nachrichten und Dateien dieses Kontakts; der
  Zähler läuft weiter, die Zeile zeigt eine durchgestrichene Glocke. Nur auf diesem Gerät, der Kontakt erfährt nichts.
- **Anheften** von Kontakten und Gruppen (`contacts.pinned`, `group_chats.pinned`): angeheftete Chats stehen oben,
  untereinander in der Reihenfolge von D2 (GROUPS_DESIGN Abschnitt 10, „Liste“), ebenso alle anderen darunter.
- **Suche** über der Liste: Namen von Kontakten und Gruppen, Statustexte von Kontakten und der Anfang des
  öffentlichen Schlüssels (ab vier Hex-Zeichen, Leerzeichen egal); ohne Rücksicht auf Groß-/Kleinschreibung und
  Akzente. Nachrichteninhalte werden nicht durchsucht, und das leere Ergebnis sagt genau das. „Zurück“ leert die Suche.
- **Filter** als Chips: Alle, Ungelesen, Kontakte, Gruppen. Freundschaftsanfragen und Gruppeneinladungen stehen nur
  bei „Alle“ ohne Suchbegriff über den Chats; ein Filter ohne Treffer sagt das („Keine ungelesenen Chats.“).
- **Schnellaktionen:** Das Blatt nach langem Drücken bietet bei Kontakten und Gruppen „Als gelesen markieren“ (nur,
  wenn etwas ungelesen ist), Anheften/Nicht mehr anheften und Stumm/Ton an, jeweils mit „Nur auf diesem Gerät“; bei
  Kontakten danach wie bisher Profil und Kontakt löschen, bei Gruppen die Gruppeninfos.
- **Barrierefreiheit:** Der Zustand jeder Zeile sagt Anwesenheit bzw. Verbindung, „Angeheftet“, „Stumm“ und die
  Anzahl („3 ungelesene Nachrichten“, ohne Zahl „Ungelesene Nachrichten“); das Abzeichen wird nicht noch einmal
  vorgelesen. Die Schnellaktionen sind auch Bedienhilfen-Aktionen der Zeile. Die Filter sind eine Auswahlgruppe aus
  Optionsfeldern. Texte Englisch und Deutsch.
- **Migration 9 → 10:** drei Spalten in `contacts`, eine in `group_chats` (alle `INTEGER NOT NULL DEFAULT 0`), ein
  Index `index_messages_conversation`; `core/schemas/…/10.json`.
- Der Text vor dem Löschen einer unlesbaren Datenbank nennt jetzt Lesepositionen und die Einstellungen zu Stumm und
  Anheften statt „Ungelesen-Markierungen“.

**Entscheidungen.**
- **Leseposition statt Zähler-Spalte.** Ein mitgezählter Wert müsste bei jedem Löschen nachgeführt werden; die
  Position nicht. Dasselbe Verfahren wie bei Gruppen seit Version 8.
- **Was vor Version 10 ungelesen war.** Die alte Spalte `has_unread_messages` kennt keine Anzahl. Die Migration setzt
  die Leseposition jedes Kontakts auf seine letzte Nachricht, zählt also nichts nach, was niemand gezählt hat. Ein
  gesetzter alter Merker bleibt als Punkt ohne Zahl, bis der Chat gelesen ist; gesetzt wird die Spalte nicht mehr
  (entfernt auch nicht: SQLite müsste dafür die Tabelle neu anlegen).
- **Index auf `messages.conversation`.** Vorschau und Zähler fragen je Unterhaltung; der Chat selbst lädt ebenfalls
  nach Unterhaltung. Vorher gab es keinen Index.
- **Anrufe in der Vorschau: keine.** Toxi speichert Anrufe nicht als Nachrichten (`MessageType` kennt nur Text,
  Aktion, Datei). Eine Anrufzeile in der Liste hätte erfunden werden müssen.
- **Stumm wirkt nicht auf Anrufe und Freundschaftsanfragen.** Die Benachrichtigung eines Anrufs ist der einzige Weg,
  ihn anzunehmen; Stumm würde Anrufe nicht leiser, sondern unerreichbar machen. Das Blatt sagt „Anrufe klingeln
  weiter“. Freundschaftsanfragen kommen von Schlüsseln, die noch kein Kontakt sind, also auch kein stummer.
- **Favoriten** (ROADMAP, PRODUCT_VISION 3.2) sind durch Anheften abgedeckt; ein zweites, ähnliches Merkmal mit
  eigenem Filter hätte nur verwechselt werden können.
- **Keine Suche in Nachrichten.** Effizient ginge das nur mit einem Volltextindex in der verschlüsselten Datenbank
  (eigene Migration, eigene Fragen zur Größe); ein `LIKE` über alle Nachrichten bei jedem Tastendruck nicht. Die
  Oberfläche sagt, was durchsucht wird.
- **Schlüssel erst ab vier Zeichen,** damit ein kurzes Wort nicht zufällig auf einen Schlüssel passt.
- **Keine Wischgesten.** Langes Drücken und die Bedienhilfen-Aktionen erreichen dieselben Aktionen; eine Wischgeste
  wäre eine zweite, unsichtbare Bedienung, die ohne Gerät nicht zu prüfen war.
- **Stumm nur über die Liste,** nicht zusätzlich im Kontaktprofil (offen).

**Tests (neu oder geändert):**
- app (Robolectric): `HomeScreenTest` (26 → 35; Vorschau, Zähler und Zeichen samt dem, was die Zeile sagt; angeheftet
  oben; Blatt mit „Als gelesen markieren“ nur bei Ungelesenem, Anheften, Stumm; Bedienhilfen-Aktionen der Zeile;
  Suche nach Name und Statustext, leeres Ergebnis, „Zurück“; Filter einzeln und ohne Treffer; Screenshots hell, dunkel
  und klein mit doppelter Schrift von rechts nach links), `HomeModelTest` (neu, 6; Vorrang der zweiten Zeile,
  Vorschau nach Art, Zähler und alter Merker, Reihenfolge mit Angehefteten, Filter, Suche mit Akzenten und Schlüssel),
  `ChatListDaoTest` (neu, 5; zählt nur Empfangenes nach der Leseposition, Löschen und Verlauf leeren, letzte
  Nachricht je Unterhaltung, Lesen löscht den alten Merker, Stumm und Anheften nur für den einen Chat und von
  `GroupDao.put` nicht überschrieben), `ContactListViewModelTest` (neu, 3; Zeilen aus der Datenbank, Schnellaktionen
  bis in die Datenbank; mit echtem toxcore und den Event-Callbacks: ein stummer Kontakt wird nicht benachrichtigt, ein
  anderer schon, der offene Chat ist sofort gelesen), `SchemaMigrationTest` (5 → 6; Version 9 öffnet als 10, alles
  bisher gilt als gelesen, alter Merker bleibt, nichts stumm oder angeheftet, Index vorhanden, neue Nachrichten
  zählen).
- core (instrumentiert, nur gebaut): `DatabaseMigrationTest.migrate_9_to_10` (neu) und alle Migrationen bis 10;
  `EncryptedDatabaseTest` migriert die SQLCipher-Datenbank bis 10 und prüft die neuen Spalten und den Index;
  `ContactDaoTest` mit Stumm und Anheften.

**Belege:** `docs/modernization/evidence/c3/` – `chat-list.jpg` (Liste hell und dunkel mit Vorschau, Zähler, „99+“,
Punkt ohne Zahl, angeheftet, stumm; Filter „Ungelesen“), `search-and-quick-actions.jpg` (Suche mit Treffer, ohne
Treffer mit dem Hinweis, was durchsucht wird; Blatt eines Kontakts), `small-screen-rtl.jpg` (kleiner Bildschirm,
doppelte Schrift, von rechts nach links), aus den Robolectric-Screenshots (`app/build/outputs/screenshots`).

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build assembleDebugAndroidTest` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (19 min 1 s); 965 Unit-Tests (app 728, core 89, domain 148), 0 übersprungen, 0 fehlgeschlagen. Neu in diesem Abschnitt: 24, alle in app (`HomeScreenTest` +9, `HomeModelTest` 6, `ChatListDaoTest` 5, `ContactListViewModelTest` 3, `SchemaMigrationTest` +1) |
| Instrumentierte Tests | **nur gebaut** (Test-APK app 1 181 329 Bytes, core 10 786 117 Bytes), nicht ausgeführt (kein Emulator); neu `DatabaseMigrationTest.migrate_9_to_10`, geändert `EncryptedDatabaseTest` und `ContactDaoTest`; keine neue Dagger-Bindung |
| Lint | 0 Fehler; app 12 Warnungen, domain 1, core und tox4j keine – alle schon vorher vorhanden (darunter `StaticFieldLeak` für den `Context` im `ContactListViewModel`, den es vor §29 schon gab) |
| ktlint | sauber |
| `reuse lint` | konform (1097 Dateien mit Urheber- und Lizenzangabe) |
| Release-APK (unsigniert) | 16 793 176 Bytes (Nachtrag zu §28 auf `main`: 16 771 128) |
| Neue Abhängigkeiten | keine |

**Grenzen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator.** Die Liste ist nur unter Robolectric gelaufen (411 × 891 dp hell und dunkel,
  320 × 640 dp mit doppelter Schrift von rechts nach links). TalkBack selbst ist nicht geprüft, nur die Semantik, die
  die Tests lesen (Zustand, Aktionen, Auswahl).
- **Migration 9 → 10 am Gerät** (auch mit SQLCipher) nur kompiliert, nicht ausgeführt; auf der JVM mit Room aus dem
  exportierten Schema 9 geprüft (`SchemaMigrationTest`), ohne SQLCipher.
- **Benachrichtigungen** nur unter Robolectric beobachtet (stummer Kontakt keine, anderer eine); ob ein Gerät
  bestehende Benachrichtigungen beim Stummschalten stehen lässt (sie bleiben, bis sie gelesen oder weggewischt
  werden), nicht geprüft.
- Die Suche vergleicht nach Unicode-Zerlegung ohne Akzente; Zeichen ohne solche Zerlegung (z. B. „ß“ gegen „ss“)
  werden nicht gleichgesetzt.
- Wie sich ein sehr langer Verlauf auf Vorschau und Zähler auswirkt (eine Abfrage je Änderung an `messages`, mit
  Index), ist nicht gemessen.

**Offene Punkte:** Stumm und Anheften im Kontaktprofil; Wischgesten; Suche in Nachrichteninhalten (bräuchte einen
Volltextindex); eine Anruf-Vorschau setzt voraus, dass Anrufe gespeichert werden.

### Nachtrag zu §29: geprüfter Stand auf `main` nach dem Zusammenführen

C3 ist auf `main` zusammengeführt (Konflikt nur im BUILD_LOG), zusammen mit der SOCKS-Anmeldung des Weckrufs
(Nachtrag zu §23 oben). Geprüft mit einem Build ohne Cache:

| Prüfung | Ergebnis |
|---|---|
| Build | `./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks`, **BUILD SUCCESSFUL** in 23 min 9 s |
| Unit-Tests | **966 von 966 bestanden** (app 729, core 89, domain 148), 0 übersprungen |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), alle schon vorher vorhanden |
| ktlint | sauber |
| `reuse lint` | konform (1098 Dateien) |
| Release-APK (unsigniert) | 16 792 828 Bytes |
| Test-APK | 1 181 329 Bytes, kompiliert; nicht ausgeführt (kein Emulator), also auch nicht `migrate_9_to_10` |

Nicht geprüft bleibt, was §29 aufzählt: Gerät, TalkBack selbst, die Migration 9 → 10 auf SQLCipher am Gerät,
Benachrichtigungen am Gerät.

### Nachtrag zu §24: Gruppen, die beim Start angelegt werden

Die im Nachtrag zu §25 und §27 genannte Grenze aus D1 (§24) ist behoben. Tox liest seine Gruppenliste beim Start und übergibt sie aus einer
Koroutine vor der ersten Iteration; eine Gruppe, die dazwischen angelegt oder betreten wurde, fehlte in der Liste und
wurde beim Abgleich auf „nicht verbunden“ und „nicht im Profil“ gesetzt, obwohl toxcore sie hatte.

- **Geändert:** Der Abgleich (`GroupManager.onGroupList`) sucht vorher die gespeicherten Gruppen, in denen man
  Mitglied ist und die nicht in der Liste stehen, und fragt toxcore nach jeder (`groupStateOf`, im Schreib-Thread wie
  schon das erneute Verlassen). Hat toxcore sie, behalten sie Mitgliedschaft und Verbindungsstand; der Stand ist
  neuer als die Liste. Ereignisse der Instanz kommen erst nach dem Abgleich, nur eigene Aktionen können ihm
  zuvorkommen. Eine gespeicherte Gruppe, die toxcore nicht hat, wird weiter als „nicht im Profil“ markiert.
- **Neu:** `GroupDao.getMembers()` / `GroupRepository.findMembers()` (Abfrage, kein Schemawechsel).
- **Test:** `GroupManagerTest` „a group made after toxcore's list was read keeps its state when the list arrives“:
  eine angelegte, verbundene Gruppe und danach eine leere (alte) Liste; die Gruppe bleibt Mitglied und verbunden,
  eine gespeicherte Gruppe ohne toxcore-Gegenstück wird „nicht im Profil“. Die Gruppen-Tests mit echtem toxcore
  warten weiter auf die Meldung, damit jeder vom gleichen Stand ausgeht.

## 30. T3 Teil 2: Tox-Profil ohne Passwort geschützt (toxencryptsave, Schlüssel im Android Keystore)

**Zur Nummer.** §29 ist C3 (Chatliste, Migration 9 → 10) vorbehalten. Dieser Abschnitt braucht keine Migration der
Nachrichtendatenbank.

**Was.** Der zweite Teil der Roadmap-Zeile T3, den §17 bewusst offen ließ, weil zuerst ein Export- und
Wiederherstellungsweg nötig war. Beides kommt jetzt zusammen. Eigene Kryptografie gibt es nicht, das Profilformat
bleibt das von toxcore.
- **Format:** Ein Profil ohne Passwort wird genauso verschlüsselt wie eines mit Passwort: toxencryptsave
  (`tox_pass_encrypt` über `ToxCryptoImpl`, Schlüsselableitung von toxcore, Datei beginnt mit `toxEsave`, Salz im
  Klartext). Die Passphrase sind 32 Zufallsbytes aus `SecureRandom`, mit eigenem Zufallssalz. Jedes Tox-Programm
  könnte die Datei mit dieser Passphrase öffnen; die Passphrase liegt aber nur eingepackt auf dem Gerät.
- **Eingepackte Passphrase:** `<öffentlicher Schlüssel>.devicekey` neben der Profildatei: Formatversion, 16
  Zufallsbytes, die den Keystore-Schlüssel benennen (`im.toxi.profile.wrap.v1.<hex>`), das Salz der Profildatei und
  das AES-256-GCM-Chiffrat der Passphrase. Zusatzdaten des GCM: Zweck `im.toxi.profile.device-secret.v1`, öffentlicher
  Schlüssel des Profils und Kopf des Eintrags – ein Eintrag lässt sich weder einem anderen Profil unterschieben noch
  mit dem Datenbankschlüssel verwechseln. Wiederverwendet aus `core/db/encryption`: `AndroidKeystoreWrappingKey`
  (StrongBox, wenn sie einen benutzbaren Schlüssel liefert, sonst die Standard-Implementierung), das Blob-Format von
  `AesGcmKeyWrapper` (jetzt `AesGcmWrapper` mit eigenem Zweck), `WrappedKeyFile`, `DurableFiles`. Für die Datenbank
  ändert sich nichts: gleicher Alias, gleiche Schlüsseldatei, gleiches Format (ein neuer Test entschlüsselt einen so
  eingepackten Schlüssel mit der Plattform-API nach).
- **Warum das Salz im Eintrag steht:** Es sagt ohne Keystore, ob eine verschlüsselte Profildatei die des Geräts ist
  (gleiches Salz) oder eine mit Passwort (eigenes Salz). Damit ist „Keystore-Schlüssel weg“ von „Passwort nötig“
  unterscheidbar, auch nach einem Absturz mitten im Wechsel.
- **Ein Keystore-Schlüssel je Eintrag.** Ein neuer Eintrag berührt nie den Schlüssel eines anderen. Hängt die
  Profildatei an einem Eintrag, wird er nie ersetzt, auch wenn er sich nicht laden lässt. Einer, der sich nicht laden
  lässt und an dem die Datei nicht hängt, wird samt Keystore-Schlüssel beiseitegelegt (`.unusable-<Zeit>`), nicht
  gelöscht.

**Umstellung bestehender Profile** beim ersten Schreiben nach dem nächsten Start (Tox schreibt das Profil gleich nach
dem Start): (1) Eintrag anlegen: Keystore-Schlüssel erzeugen, einpacken, wieder auspacken und vergleichen,
`.tmp` schreiben, `fsync`, `rename`, `fsync` des Verzeichnisses, zurücklesen und vergleichen. (2) Profil verschlüsseln,
nach `<pk>.tox.tmp` schreiben, `fsync`, zurücklesen: Die Datei muss toxEsave sein, ihr Salz das des Eintrags und des
Schlüssels, und mit dem Schlüssel entschlüsselt Byte für Byte das Profil ergeben. (3) Erst dann `rename` über
`<pk>.tox`, `fsync` des Verzeichnisses (scheitert nur dieses, gilt das Schreiben als gelungen – die Datei ist
ersetzt). Jede Prüfung, die scheitert, lässt die alte Datei stehen. Ein Absturz an jeder Stelle hinterlässt die alte
oder die neue Datei, beide öffnen (Test: an jedem Punkt, auch zweimal hintereinander am selben). Reste des früheren
`AtomicFile` (`.bak` von API < 30 ist die vollständige alte Fassung, `.new` von API ≥ 30 eine unfertige) werden vor dem
ersten Lesen oder Schreiben aufgelöst.

**Was die Umstellung nicht kann.** Toxi überschreibt die alte Klartext-Datei nicht gezielt. Auf Flash-Speicher
(Wear-Leveling, Journale des Dateisystems) können Blöcke mit dem alten, unverschlüsselten Profil erhalten bleiben,
bis sie überschrieben werden. Ein sicheres Löschen behauptet Toxi nirgends. Wer davon ausgehen muss, dass das Gerät
vor der Umstellung kopiert wurde, braucht eine neue Identität.

**Passwort.** Setzen: neuer Schlüssel mit neuem Salz, Profil damit schreiben und prüfen, erst dann wird der Schlüssel
benutzt; danach werden Eintrag und Keystore-Schlüssel gelöscht (ein übrig gebliebener Eintrag ist harmlos, sein Salz
passt nicht). Entfernen: zurück zum Geräteschutz – ein vorhandener, ladbarer Eintrag wird wiederverwendet –, **nie
Klartext**; lässt sich der Geräteschutz nicht einrichten, bleibt das Passwort, und die Einstellungen sagen das.
`Tox.changePassword` meldet sein Ergebnis erst, wenn die Datei geschrieben ist; „Passwort aktualisiert“ steht erst
dann da. Profile mit Passwort fragen beim Start wie bisher.

**Kein Keystore.** Lässt sich bei einem Profil ohne Passwort der Geräteschutz nicht einrichten (Keystore-Fehler),
schreibt Toxi es wie bisher unverschlüsselt, sagt in den Einstellungen genau das samt Kürzel und versucht es bei jedem
Start erneut. Vor dem ersten Schreiben behaupten die Einstellungen nichts.

**Schlüssel verloren.** Kann das Gerät ein Profil ohne Passwort nicht öffnen (Keystore-Schlüssel fehlt oder passt
nicht, Eintrag unlesbar, Keystore-Fehler, Datei beschädigt), zeigt Toxi statt der Passwortabfrage einen eigenen
Bildschirm: was der Fall ist (drei Fassungen: Schlüssel weg oder passt nicht / Keystore hat diesmal versagt / Datei
beschädigt), dass es nicht um ein Passwort geht, dass die Datei nicht verändert wurde, wie man aus einem Export
wiederherstellt, und das Kürzel. Knöpfe: „Erneut versuchen“, „Beiseitelegen und wiederherstellen …“ (zweite
Bestätigung; benennt Profil- und Schlüsseldatei in `.unopenable-<Zeit>` um, löscht nichts; danach Import oder neues
Profil), „Beenden“. Ein Start im Hintergrund (Gerätestart, Aufwecken) meldet das per Benachrichtigung. Ein Passwort
ändert daran nichts und wird nicht abgefragt.

**Export.** Vor der Dateiauswahl fragt ein Dialog nach einem Passwort für die Datei (zweimal). Die Datei ist dann
toxencryptsave mit diesem Passwort und neuem Salz – unabhängig vom Gerät und vom Profilpasswort, so wie qTox und
andere Clients sie lesen. „Ohne Passwort exportieren …“ führt zu einer zweiten, ausdrücklichen Warnung. Nach dem
Schreiben wird die Datei zurückgelesen, muss Byte für Byte stimmen und von toxcore (ohne Netz) mit dem Passwort
geöffnet werden. Beendet Android die App, während die Datei ausgewählt wird, schreibt Toxi nichts und löscht die
leere Datei, wo der Anbieter das erlaubt. Der Import von Profilen mit und ohne Passwort ist unverändert; ein
importiertes Profil ohne Passwort wird beim ersten Schreiben durch das Gerät geschützt.

**Mehrere Profile.** Toxi öffnet wie bisher das erste Profil im Verzeichnis; eine Oberfläche zum Wechseln gibt es
nicht und kam nicht hinzu. Einträge gelten je öffentlichem Schlüssel; Profile beeinflussen sich nicht.

**Bedrohungsmodell.** Geschützt ist die Profildatei (geheimer Tox-Schlüssel, Name, Kontaktliste) gegen jemanden,
der eine Kopie der Dateien hat, aber nicht diesen Keystore: Abbild des Speichers, App-Daten auf einem anderen
Gerät. **Nicht** geschützt ist sie gegen
jemanden, der das entsperrte Telefon benutzen kann (Toxi startet ohne Abfrage), gegen Schadsoftware, die als Toxi
läuft, und auf einem gerooteten Gerät – dort kann der Keystore die Passphrase auspacken lassen. Auf Geräten ohne
Hardware-Keystore liegt der Keystore-Schlüssel selbst in Software; eine vollständige Kopie des Geräts enthält ihn
dann. Ein Passwort schützt mehr: Ohne es lässt sich die Datei nicht öffnen, auch nicht auf diesem Gerät. Die Texte
in den Einstellungen sagen genau das (Englisch und Deutsch) und nicht mehr. **Kehrseite:** Wird der Keystore
zurückgesetzt oder werden die App-Daten auf ein anderes Gerät übertragen, lässt sich ein Profil ohne Passwort nur aus
einem Export wiederherstellen. Die Einstellungen sagen das und raten zum Export.

**Entscheidungen.**

| Thema | Entscheidung | Grund |
|---|---|---|
| Format | toxencryptsave mit zufälliger Passphrase statt einer eigenen AES-Schicht um die Datei | Kein eigenes Format, keine eigene Kryptografie; die Datei bleibt ein Tox-Profil, das jeder Client mit der Passphrase liest |
| Zeitpunkt der Umstellung | beim ersten Schreiben durch Tox, nicht vor dem Start | Tox schreibt ohnehin sofort nach dem Start; so geht jede Umstellung durch denselben geprüften Schreibweg |
| Gerät-zu-Gerät-Übertragung (Android 12+) | Profil und Eintrag werden weiter übertragen (wie bisher, `data_extraction_rules.xml` nur kommentiert); auf dem neuen Gerät öffnet das Profil nicht, Toxi zeigt den Bildschirm oben | Den Schlüssel kann keine Übertragung mitnehmen. Ausnehmen hieße, dass das neue Gerät gar kein Profil sieht und still ein neues anbietet; so sieht der Nutzer, was los ist, und hat die Datei. **Das ist eine Verschlechterung gegenüber vorher, wo ein Profil ohne Passwort mitkam** – nur mit Passwort oder per Export geht es weiter |
| Export | eigenes Passwort für die Datei statt der bisherigen stillen Kopie (mit Profilpasswort bzw. im Klartext) | Eine Kopie, die nur dieses Gerät öffnen kann, wäre kein Backup; Klartext nur nach ausdrücklicher Warnung |
| Fehler beim Schreiben | Die Schreib-Coroutine endet abgebrochen statt mit einer Ausnahme im App-Scope; die alte Datei bleibt, das nächste Schreiben versucht es erneut | Vorher endete eine `IOException` dort unbehandelt im Scope der App, also mit einem Absturz |
| Unbrauchbarer Eintrag, an dem die Datei nicht hängt | beiseitelegen, Schlüssel behalten | Nichts beweist, dass keine Kopie des Profils ihn braucht |
| Schlüsselableitung | läuft wie bisher beim Passwort auf dem aufrufenden Thread, beim Start also auf dem Haupt-Thread, jetzt auch ohne Passwort | toxencryptsave bietet nur `tox_pass_key_derive*` (scrypt) an; die Zeit am Gerät ist **nicht gemessen** |

**Tests.** Alle mit dem echten toxencryptsave aus toxcore (JNI, `TOXI_REQUIRE_NATIVE_TESTS=1`); auf der JVM steht
statt des Android Keystore ein Ersatz mit echtem AES-GCM, der Schlüssel verlieren, vertauschen, ablehnen und Fehler
werfen kann, und ein Dateisystem-Ersatz, der an jeder Datei- und Keystore-Operation einen Absturz simuliert.
- `ProfileStoreTest` (domain, 22): Umstellung aus Klartext mit Absturz an jeder Stelle, auch zweimal hintereinander
  an derselben (danach öffnet das Profil mit den gleichen Daten, der nächste Start beendet die Umstellung); Passwort
  setzen und entfernen mit denselben Absturzpunkten; verlorener, fremder und abgelehnter Keystore-Schlüssel;
  unlesbarer Eintrag; beschädigte Profildatei; Eintrag von vor dem Passwort; abweichendes Zurücklesen; Keystore ohne
  Schlüssel; Export mit und ohne Passwort (von toxcore gelesen); Import fremder Profile; Profil mit Passwort aus einer
  älteren Version; Beiseitelegen.
- `DeviceProfileKeysTest` (14) und `AndroidSaveManagerTest` (11): Eintrag enthält die Passphrase nicht, jedes
  geänderte Byte fällt auf, kein Eintrag für ein anderes Profil; Schreiben mit Zurücklesen von der Platte, Absturz an
  jeder Stelle, Reste von `AtomicFile` vor und ab Android 11.
- `ProfileProtectionTest` (app, 8): `Tox` und `ToxStarter` über echtem toxcore: neues Profil, Passwort setzen und
  entfernen, Geräteschutz nicht einrichtbar (Passwort bleibt bzw. Klartext wie bisher, gemeldet, erneuter Versuch),
  Schlüssel verloren (gemeldet, nichts verändert, Beiseitelegen nur auf Wunsch), Export.
- Robolectric: `ProfileKeyLostScreenTest` (6), `ExportProfileDialogTest` (4), `SettingsScreenTest` (40, darunter die
  neuen Texte englisch und deutsch), `SettingsViewModelTest` (13, Ergebnis erst nach dem Schreiben).
- Instrumentiert, **nur kompiliert**: `DeviceProtectionTest` (domain) mit dem echten `AndroidKeystoreWrappingKey`.

**Ergebnisse** (Zweig `ui/t3b`, Basis `79f17097`):

| Prüfung | Ergebnis |
|---|---|
| Build | `./gradlew --max-workers=2 build assembleDebugAndroidTest` (mit Build-Cache): **BUILD SUCCESSFUL** in 12 min 10 s. Der Lauf davor scheiterte an einem Test, der noch den entfernten Text „A password would encrypt that file only“ erwartete; nur dieser Test wurde angepasst |
| Unit-Tests | **1014 von 1014 bestanden** (app 728, core 91, domain 195), 0 übersprungen, gezählt aus den XML-Berichten. core und domain liefen im ersten vollständigen Build mit denselben Eingaben und waren im zweiten aktuell |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), wie vorher |
| ktlint | sauber |
| `reuse lint` | konform (1103 Dateien) |
| Release-APK (unsigniert) | 16 802 212 Bytes |
| Test-APK | 1 182 013 Bytes, kompiliert; nicht ausgeführt (kein Emulator) |

**Grenzen / nicht verifiziert.**
- Kein Lauf auf einem Gerät oder Emulator. Der echte Android Keystore (TEE, StrongBox) ist nur über
  `DeviceProtectionTest` angesprochen, und der ist nur kompiliert. Wie sich Keystores einzelner Hersteller bei
  Updates, Zurücksetzen oder Wechsel der Displaysperre verhalten, ist nicht geprüft.
- Gerät-zu-Gerät-Übertragung und Sicherung nicht ausprobiert; dass das Profil danach nicht öffnet und der Bildschirm
  erscheint, folgt aus dem Code und den Tests mit vertauschtem Schlüssel.
- Export und Import über das Storage Access Framework (`ContactListViewModel`, Dateiauswahl, Löschen der leeren
  Datei) sind nicht getestet; getestet sind der Dialog und das, was `Tox`/`ProfileStore` exportieren. Ob qTox oder
  andere Clients die Datei öffnen, ist nicht ausprobiert; sie ist toxencryptsave, wie toxcore es schreibt und liest.
- Dauer der Schlüsselableitung (scrypt) beim Start auf dem Haupt-Thread nicht gemessen; auf langsamen Geräten droht
  ein ANR-Dialog, wie bisher schon mit Passwort.
- Reste des alten Klartext-Profils auf dem Flash: weder geprüft noch beseitigt (siehe oben).
- Die Commits auf `ui/t3b` sind nur zusammen gebaut, nicht einzeln.

**Risiken für bestehende Identitäten.** Ein Profil ohne Passwort wird beim ersten Start nach dem Update ohne
Rückfrage umgestellt und hängt danach am Keystore dieses Geräts. Wer nicht exportiert, verliert es mit einem
zurückgesetzten Keystore oder beim Gerätewechsel per Übertragung der App-Daten; vorher kam es mit. Toxi löscht die
Datei in keinem dieser Fälle, aber ohne den Schlüssel ist sie nicht zu öffnen. Die Einstellungen raten zum Export;
einen eigenen Hinweis beim ersten Start gibt es nicht (offen).

### Nachtrag zu §30: Prüfung, eine Korrektur und geprüfter Stand auf `main`

T3b ist auf `main` zusammengeführt (Konflikt nur im BUILD_LOG), zusammen mit der Korrektur aus dem Nachtrag zu §24
(Gruppen beim Start). Beim Durchsehen fiel ein Fall auf, den ich korrigiert habe:

- **Unlesbare Schlüsseldatei.** Lässt sich der Eintrag `<pk>.devicekey` nicht lesen, kann Toxi nicht sagen, ob die
  verschlüsselte Profildatei die des Geräts ist oder ein Benutzerpasswort hat (etwa ein beschädigter Eintrag von vor
  dem Setzen des Passworts). `ProfileStore.open` probiert in diesem Fall ein angegebenes Passwort schon, der
  Bildschirm sagte aber „Dein Profil hat keins“ und bot keine Eingabe an. Jetzt hat dieser Fall einen eigenen Text
  (die Schlüsseldatei ist nicht lesbar; wer ein Passwort gesetzt hat, gibt es ein) und den Knopf „Passwort eingeben“,
  der zur gewohnten Passwortabfrage führt. Die anderen Fälle (Schlüssel weg, Keystore-Fehler, Datei beschädigt)
  bleiben, wie §30 sie beschreibt: Dort ist sicher, dass die Datei die des Geräts ist.
- **Tests:** `ProfileStoreTest` „a profile with a password opens with it when a record left over from before is
  unreadable“ (echtes toxencryptsave: ohne Passwort der Bildschirm, falsches Passwort abgelehnt, richtiges öffnet);
  `ProfileKeyLostScreenTest` „an unreadable key file does not say the profile has no password, and offers the
  password“; im bestehenden Test für einen verlorenen Schlüssel wird geprüft, dass dort kein Passwort-Knopf erscheint.

| Prüfung | Ergebnis |
|---|---|
| Build | `./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks`, **BUILD SUCCESSFUL** in 21 min 11 s |
| Unit-Tests | **1042 von 1042 bestanden** (app 755, core 91, domain 196), 0 übersprungen |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), alle schon vorher vorhanden |
| ktlint | sauber |
| `reuse lint` | konform (1112 Dateien) |
| Release-APK (unsigniert) | 16 827 888 Bytes |
| Test-APK | 1 182 013 Bytes, kompiliert; nicht ausgeführt (kein Emulator), also auch nicht `DeviceProtectionTest` |

Nicht geprüft bleibt, was §30 aufzählt, vor allem der echte Android Keystore auf einem Gerät, die Übertragung auf ein
anderes Gerät und die Dauer der Schlüsselableitung beim Start. Der Hinweis zum Export beim ersten Start, den §30 als
offen nennt, folgt gesondert.

### Nachtrag zu §30: Hinweis zum Export auf der Startseite

Der in §30 offene Punkt „Hinweis zum Export“ ist umgesetzt. Solange nur dieses Gerät das Profil öffnen kann
(`Tox.protection` ist `Device`: kein Passwort, Geräteschutz eingerichtet), zeigt die Startseite über den Chats einen
Hinweis: Nur dieses Gerät kann das Profil öffnen; nach einem Gerätewechsel oder einem zurückgesetzten Keystore bringt
nur ein Export die Identität zurück. Knöpfe: „Export…“ (der Export-Dialog aus §30) und ein Schließen-Knopf
(„Export-Hinweis ausblenden“). Ein erfolgreicher, zurückgelesener Export oder das Schließen beendet den Hinweis
dauerhaft (`Settings.profileExportReminded`). Mit Passwort oder ungeschütztem Profil erscheint er nicht – beide
kommen mit den App-Daten mit. Kein Dialog, der den Start blockiert: Der Hinweis lässt die Chats benutzbar.

- **Design-System:** `Banner` hat einen optionalen Schließen-Knopf (`dismiss`: Beschriftung für Screenreader und
  Aktion), 48 dp groß; die übrigen Banner sind unverändert.
- **Tests:** `HomeScreenTest` (Text, beide Knöpfe, deutsche Fassung, Screenshot `home-export-reminder`),
  `ComponentsTest` (Schließen-Knopf nur, wo gesetzt, Zielgröße, Aktion), `ContactListViewModelTest` mit echtem
  toxcore: ein neues Profil ohne Passwort bekommt den Hinweis, Schließen beendet ihn und speichert das; nach dem
  Setzen eines Passworts verschwindet er, ohne als erledigt gespeichert zu werden.
- **Geprüft bisher:** die betroffenen Testklassen (122 Tests, alle bestanden), ktlint. Der vollständige Build ohne
  Cache folgt mit dem nächsten Zusammenführen (C4).
- **Nicht geprüft:** Gerät; dass der Export über die Dateiauswahl den Hinweis beendet, folgt aus dem Code
  (`writeAndCheck` nach erfolgreicher Prüfung), ist aber wie der ganze Weg über das Storage Access Framework nicht
  getestet.

## 31. C4: Chat – ehrlicher Status, Paging, Zitat, Weiterleiten, Suche im Chat

**Was.** Der 1:1-Chat aus §16 bekommt, was ROADMAP C4 offen ließ. Keine Protokolländerung, keine
Datenbankmigration (Version bleibt 10; Paging und Suche laufen über den Index `index_messages_conversation` aus §29).
- **Ehrlicher Status eigener Nachrichten**, nur aus dem, was Toxi weiß:
  - *Wartet*: noch nicht an toxcore übergeben (Kontakt offline, oder toxcore hat sie abgelehnt). Sie bleibt auf dem
    Gerät und geht raus, sobald der Kontakt online ist, in der Reihenfolge, in der sie geschrieben wurde.
  - *Gesendet*: toxcore hat sie übernommen, während der Kontakt online war; noch keine Bestätigung.
  - *Zugestellt*: der Client des Kontakts hat den Empfang bestätigt. Der toxcore-Rückruf heißt zwar
    `friend_read_receipt`, meldet aber nur den Empfang durch die App, nicht das Lesen. „Gelesen“ zeigt Toxi nie. Eine
    lange Nachricht, die in mehreren Teilen rausgeht, gilt mit der Bestätigung ihres letzten Teils als zugestellt.
  - Der Text einer Kontaktanfrage steht als „Mit der Kontaktanfrage gesendet“ da: Tox bestätigt Anfragen nicht.
  - Bestätigungen werden im Speicher je Kontakt und toxcore-Nachrichtennummer zugeordnet und vergessen, wenn der
    Kontakt offline oder wieder online geht: toxcore verwirft dann seine offenen Bestätigungen und zählt in jeder
    Instanz neu, eine späte oder alte Nummer kann so keine falsche Zeile markieren. Nachrichten werden gespeichert,
    bevor sie übergeben werden. Was beim Abbruch der Verbindung noch unbestätigt war, sendet Toxi erneut; die
    Erklärung sagt, dass es dann doppelt ankommen kann.
  - Das Blatt einer eigenen Nachricht erklärt ihren Zustand, „Nachrichtenstatus“ im Menü alle Zustände und dass Tox
    kein Lesen meldet. Bildschirmleser hören je Zustand einen Satz („Wartet, geht raus, sobald Robin online ist“).
    Das alte „Sending…“ aus aTox (samt Übersetzungen) entfällt.
- **Paging** (androidx.paging 3.5.3, room-paging 2.8.5): Room liest die Unterhaltung neueste zuerst über den Index,
  in Seiten zu 50, höchstens 400 Nachrichten im Speicher, Platzhalter für den Rest. Wer weit springt (über 200
  Zeilen), lädt die Zielseite direkt statt alles dazwischen. Die Zeilen (Datumstrenner, Gruppierung, Blasenform)
  entstehen in der Liste aus der Nachricht und ihren geladenen Nachbarn. Das View-Model behält die Seiten
  (`cachedIn`), eine zurückkehrende Liste findet ihre Stelle wieder. Die Liste folgt neuen Nachrichten nur, wenn ihr
  Ende geladen und zu sehen ist; Senden bringt sie von überall ans Ende. „Zur neuesten Nachricht“ springt aus großer
  Entfernung und gleitet das letzte Stück.
- **Antworten als `>`-Zitat:** „Antworten“ im Blatt einer Textnachricht setzt sie mit „> “ vor jeder Zeile vor das,
  was gerade geschrieben wird, und setzt den Cursor ins Feld; höchstens vier Zeilen oder 280 Zeichen, mit „…“ an
  einer ganzen Zeichengrenze gekürzt. Ein Zitat, mit dem die Nachricht selbst beginnt, wird nicht mitzitiert; erneutes
  Antworten ersetzt das Zitat. Es bleibt reiner Text, den jeder Tox-Client so zeigt. Lokal wird eine Nachricht, die
  mit solchen Zeilen beginnt, mit Balken, kleiner und auf vier Zeilen begrenzt dargestellt; Bildschirmleser hören
  „Zitat:“ davor.
- **Weiterleiten:** „Weiterleiten“ im Blatt einer Nachricht öffnet die anderen Kontakte und die Gruppen, in denen
  man ist, und sagt: „Sie kommt als neue Nachricht von dir an. Dass sie weitergeleitet wurde, sieht der Empfänger
  nicht.“ Text geht wie im Zielchat geschrieben (an Offline-Kontakte wartend, an Gruppen nur, wenn die Gruppe gerade
  Nachrichten annimmt; sonst steht dort, warum nicht). Dateien nur, wenn sie empfangen wurden und noch auf dem Gerät
  sind, nur an Kontakte, die online sind, unter ihrem Namen und durch dieselbe Metadaten-Entfernung und
  Dateinamen-Einstellung wie eine ausgewählte Datei (T6). Gruppen können keine Dateien empfangen (NGC hat keine
  Dateiübertragung). Eine Meldung sagt, ob es ging.
- **Suche im Chat:** „Im Chat suchen“ im Menü ersetzt die Kopfzeile durch ein Suchfeld und die Schreibleiste durch
  „3 von 12“ mit Pfeilen zum älteren und neueren Treffer. Gesucht wird nach 250 ms Tipppause, ohne Rücksicht auf
  Groß-/Kleinschreibung und Akzente, in den Texten dieses Chats auf diesem Gerät, neueste zuerst. Treffer sind in
  den Nachrichten und Zitaten markiert, der gezeigte stärker; die Liste springt zu ihm, ohne das Dazwischen zu laden.
  Vor der Eingabe steht dort, was durchsucht wird: „Durchsucht die auf diesem Gerät gespeicherten Nachrichten, keine
  Dateinamen.“ Ohne Treffer: „Keine Nachricht enthält „…““. Die Anzahl wird vorgelesen, wenn sie sich ändert;
  „Zurück“ schließt die Suche. Solange gesucht wird, ist „Zur neuesten Nachricht“ ausgeblendet, die Pfeile der Suche
  stehen an seiner Stelle.
- Zwei Symbole von Lucide („forward“, „chevron-up“, unverändert, mit Prüfsummen); „forward“ wird von rechts nach links
  gespiegelt.

**Entscheidungen.**
- **Status ohne neue Spalte.** Die Nummer, unter der toxcore eine Nachricht führt, gilt nur in einer Instanz und
  bis zum nächsten Verbindungswechsel; sie in die Datenbank zu schreiben, hätte nach einem Neustart falsche Zeilen
  bestätigen können. „Zugestellt“ steht weiter in der vorhandenen Spalte `timestamp`.
- **Reihenfolge der Seiten nach `id`,** nicht nach Zeitstempel: Die IDs vergibt SQLite aufsteigend in der Reihenfolge
  des Speicherns, der Index auf `conversation` liefert sie damit ohne Sortierung (`EXPLAIN QUERY PLAN` im Test: Index,
  kein `TEMP B-TREE`, kein `SCAN`).
- **Platzhalter fester Höhe** (56 dp) statt Messen: Eine Liste von 30 000 Nachrichten öffnet so ohne die Zeilen
  darüber. Am ältesten Ende stellt die Liste sich nach den Platzhaltern ein; ein Sprung zu einem Suchtreffer scrollt
  deshalb ein zweites Mal, sobald die Zeile gelesen ist.
- **Zitat als Schreibweise, nicht als Verweis.** Ein Verweis auf die zitierte Nachricht ginge nur mit einer
  Protokollerweiterung (E12). Dass andere Clients „>“ sehen, ist gewollt.
- **Weiterleiten ohne Kennzeichnung im Protokoll;** die Oberfläche sagt das, statt ein Etikett vorzutäuschen, das
  beim Empfänger nicht ankommt. Dateien an Offline-Kontakte würden eine eigene Warteschlange brauchen (offen).
- **Suche ohne Volltextindex.** In §29 wurde die Suche in Nachrichten für die Chatliste verworfen, weil sie dort
  über alle Unterhaltungen ginge. Im Chat ist sie auf eine Unterhaltung begrenzt: Toxi liest deren Texte in Teilen zu
  2000 über den Index (`id < letzte` absteigend, nur `id` und Text, Dateien ausgenommen) und vergleicht in Kotlin
  (Kleinschreibung, Unicode-Zerlegung ohne Akzentzeichen). Die Stelle eines Treffers ist die Anzahl neuerer
  Nachrichten (`COUNT(*)` über den Index). Keine Migration, keine Kopie des Verlaufs im Speicher, eine neue Eingabe
  bricht die laufende Suche ab.
- **Markierungsfarben fest** (Gelb `#FFE58A`, Orange `#FFA726` für den gezeigten Treffer, Text `#1A1A1A`), in hell und
  dunkel gleich, damit der Kontrast in eigenen und fremden Blasen hält.
- **Kein Anhang-Blatt** (Punkt 6, optional). Die Büroklammer öffnet weiterhin die Dateiauswahl des Systems, die auch
  Fotos enthält. Ein Blatt mit eigenem Eintrag „Foto“ hätte die Fotoauswahl gebraucht; ob deren Adressen eine
  dauerhafte Leseberechtigung erlauben (Toxi braucht sie, weil eine Datei erst geht, wenn der Kontakt online ist), auch
  im Ersatz für ältere Android-Versionen, lässt sich ohne Gerät nicht prüfen. Eine Kamera bräuchte eine neue
  Berechtigung oder eigenen Speicher für die Aufnahme. Sprachnachrichten sind eine eigene Aufgabe.

**Tests (neu oder geändert):**
- app (Robolectric): `MessageDeliveryTest` (neu, 10; wartet bei Offline-Kontakt ohne toxcore, gesendet und mit der
  Bestätigung zugestellt, Bestätigung nur für Kontakt und Nachricht, die sie nennt, lange Nachricht mit ihrem letzten
  Teil, offline vor der Bestätigung wartet wieder und geht erneut, Reihenfolge, abgelehnte Nachricht wartet samt
  allem danach, neue Instanz zeigt nichts Altes als gesendet, Kontaktanfrage nie zugestellt), `DeliveryFlowTest`
  (neu, 1; **zwei echte toxcore-Instanzen über 127.0.0.1**: online zugestellt durch die Bestätigung von Bobs Client,
  offline wartend, ohne dass toxcore sie sieht, nach Bobs Rückkehr mit neuer Instanz genau einmal zugestellt),
  `MessagePagingTest` (neu, 6;
  Seiten neueste zuerst, von überall bis zur ältesten lesbar, Suche in Teilen ohne Dateien und andere Chats, Stelle
  eines Treffers, Abfragepläne von Seite, Zählung, Suche und Stelle: Index, keine Sortierung), `LongHistoryTest`
  (neu, 5; **30 000 Nachrichten** in Room, echtes View-Model und echter Bildschirm: öffnet an der neuesten mit
  höchstens 400 geladenen, erreicht die älteste mit ihrem Datum und springt zurück, eine neue Nachricht verschiebt
  nicht, was jemand in der Mitte liest, die Stelle überdauert die Liste, die Suche findet 1111 Treffer und bringt den
  22 000 Nachrichten entfernten ersten und den nächsten ins Bild), `QuoteTest` (neu, 6; was ein Zitat ist und was
  nicht, Antwort auf eine Antwort, Kürzen, erneutes Antworten), `ForwardTest` (neu, 2; Reihenfolge der Ziele, was
  wohin gehen kann), `ChatSearchTest` (neu, 5; Groß-/Kleinschreibung und Akzente, Fundstellen im Originaltext,
  Markierung), `ChatScreenTest` (53 → 64; Blatt und Erklärung der Zustände ohne „gelesen“, Zitat setzen und zeigen,
  Weiterleiten-Blatt mit Hinweis, Dateien nur an Online-Kontakte, nicht mehr vorhandene Datei, Suche öffnen und
  schließen, Treffer zählen und markieren, Treffer ins Bild), `ChatViewModelTest` (10 → 13; Text an einen anderen
  Kontakt weitergeleitet, gelöschte Nachricht nicht, Suche), `OutgoingFilesTest` (13 → 15; empfangenes Bild unter
  seinem Namen ohne Metadaten weitergeleitet, nicht an einen Kontakt, der offline ging), `ChatModelTest` (13 → 16;
  Zeilen aus geladenen Nachbarn, Status), `IconsTest` (Spiegelung von „forward“).
- Test-Hilfen und -Korrekturen:
  - Paging-Listen zeigen ihre Seiten über Composes `AndroidUiDispatcher`. Der schickt einen Auftrag an die
    Hauptschleife und wartet, bis er läuft, bevor er den nächsten schickt; Robolectric wirft die Aufträge nach jedem
    Test weg. Ein so verlorener Auftrag ließ den Dispatcher für alle späteren Tests desselben Prozesses stehen. Im
    vollständigen Lauf hatte das schon ein vorher getesteter Bildschirm getan (am Zustand des Dispatchers abgelesen:
    Auftrag als ausstehend markiert, Warteschlange wächst mit jedem Test), und sieben Chat-Tests bekamen keine neuen
    Seiten. Einzeln liefen sie durch, weil Gradle fehlgeschlagene Testklassen zuerst ausführt. `DrainMainLooper`
    führt deshalb vor jedem Test den Rückruf des Dispatchers aus (per Reflexion, Compose bietet dafür nichts) und
    lässt nach dem Test den Rest der Hauptschleife laufen.
  - `DeliveryFlowTest` läuft wie die anderen Tests mit echtem toxcore in Robolectrics NATIVE-Sandbox: libtox4j-c
    lässt sich je Prozess nur in einen Klassenlader laden.
  - Wartende Tests bringen den Bildschirm zwischen ihren Prüfungen auf Stand (sonst kam eine Liste, die erst mit dem
    nächsten Bild weiterlädt, nie an). Die View-Model-Tests öffnen den Chat, bevor sie schreiben (siehe Grenzen).

**Belege:** `docs/modernization/evidence/c4/` – `status-and-quote.jpg` (Chat hell und dunkel, englisch:
„Waiting“ und „Delivered“ mit Symbol, eine Antwort mit Zitat; Erklärung aller Zustände), `forward-and-search.jpg`
(Weiterleiten-Blatt mit dem Hinweis, einem Offline-Kontakt, für den die Nachricht wartet, und einer Gruppe, die gerade
nichts annimmt; Suche nach „cafe“ mit zwei Treffern, der gezeigte stärker markiert, auch im Zitat),
`long-history.jpg` (älteste von 30 000 Nachrichten mit Datum; Suche „MESSAGE 7“, Treffer 1 von 1111, 22 000
Nachrichten weiter oben), aus den Robolectric-Screenshots (`app/build/outputs/screenshots`).

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew build assembleDebugAndroidTest` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`) | **gebaut + getestet**: BUILD SUCCESSFUL (12 min 15 s); 1020 Unit-Tests (app 783, core 89, domain 148), 0 übersprungen, 0 fehlgeschlagen. Neu in diesem Abschnitt: 54, alle in app (`MessageDeliveryTest` 10, `DeliveryFlowTest` 1, `MessagePagingTest` 6, `LongHistoryTest` 5, `QuoteTest` 6, `ForwardTest` 2, `ChatSearchTest` 5, `ChatScreenTest` +11, `ChatViewModelTest` +3, `OutgoingFilesTest` +2, `ChatModelTest` +3). core und domain unverändert seit ihrem letzten Lauf in diesem Arbeitsbereich (Gradle: UP-TO-DATE) |
| Instrumentierte Tests | **nur gebaut** (Test-APK app 1 181 333 Bytes, core 11 048 605 Bytes), nicht ausgeführt (kein Emulator); keine neue Dagger-Bindung (`GroupManager` im `ChatViewModel` hat einen `@Inject`-Konstruktor) |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), so viele wie auf `main` (Nachtrag zu §29) |
| ktlint | sauber |
| `reuse lint` | konform (1118 Dateien mit Urheber- und Lizenzangabe) |
| Release-APK (unsigniert) | 16 869 305 Bytes (`main` nach §29: 16 792 828; der Zuwachs ist vor allem Paging) |
| Neue Abhängigkeiten | `androidx.paging:paging-common` und `paging-compose` 3.5.3, `androidx.room:room-paging` 2.8.5, alle Apache-2.0, in NOTICE.md und `components.json`; Symbole „forward“ und „chevron-up“ von Lucide (ISC; „chevron-up“ aus Feather, MIT) |

**Grenzen / nicht verifiziert:**
- **Kein Lauf auf Gerät oder Emulator.** Alles ist nur unter Robolectric gelaufen (411 × 891 dp), TalkBack selbst ist
  nicht geprüft, nur die Semantik, die die Tests lesen.
- **Andere Clients als Gegenseite** (qTox, uTox, Toxic, aTox) sind nicht geprüft: ob und wann sie Empfangsbestätigungen
  schicken, wie sie „>“-Zitate und weitergeleitete Dateien zeigen. Geprüft ist toxcore gegen toxcore mit Toxis eigener
  Verdrahtung (`DeliveryFlowTest`).
- **Zeiten nur auf dieser JVM** mit Room im Speicher ohne SQLCipher: in den Läufen dieses Abschnitts die neueste von
  30 000 Nachrichten nach 52 bis 107 ms sichtbar, die Suche durch 30 000 nach 234 bis 543 ms fertig. Am Telefon und
  mit SQLCipher nicht gemessen.
- **room-paging 2.8.5** gibt eine Änderung an eine Seite erst weiter, wenn deren erstes Laden fertig ist (im Bytecode:
  `refreshComplete`). In `OutgoingFilesTest` warteten drei Tests gelegentlich vergeblich auf eine neue Zeile;
  vermutete Ursache ist das, denn sie schrieben, bevor die Liste offen war. Seit die Tests zuerst öffnen, liefen sie
  in allen neun späteren Läufen durch. Ob am Gerät eine Nachricht, die genau während des ersten Ladens eintrifft,
  bis zur nächsten Änderung fehlt, ist nicht geprüft.
- Das zweite Scrollen zu einem Suchtreffer am ältesten Ende ist nur über denselben Weg in `LongHistoryTest` (Scrollen
  zur ältesten Nachricht) abgedeckt, nicht mit einem Treffer dort.
- Die Suche setzt wie in §29 Zeichen ohne Unicode-Zerlegung nicht gleich („ß“ gegen „ss“), und sie gilt nur für
  1:1-Chats, nicht für Gruppenchats.
- Die Zwischenstände (ein Commit je Punkt) sind nicht einzeln gebaut; gebaut und getestet ist der Stand am Ende.

**Offene Punkte:** Sprachnachrichten (eigene Aufgabe); Anhang-Blatt (siehe Entscheidungen); „Markieren“ aus der
ROADMAP-Zeile; Suche und Zitat im Gruppenchat; Weiterleiten von Dateien an Kontakte, die offline sind.

## 32. C5: Kontaktverifizierung und App-Sperre

**Was.** Die zwei offenen Punkte von ROADMAP C5, in getrennten Commits auf `ui/c5` (Basis `7d0f6813`):
`8455f083` (Datenbank), `bf63bd8d` (Verifizierung im Kontaktprofil), `392df758` (Abhängigkeit), `101c1878`
(App-Sperre). Keine Protokolländerung; nichts davon verlässt das Gerät.

*Kontaktverifizierung.* Ein Tox-Kontakt *ist* sein öffentlicher Schlüssel; es gibt keinen Schlüsselwechsel und keinen
Server. Verifizieren beantwortet nur: „Ist der Schlüssel, den ich hinzugefügt habe, wirklich der dieser Person?“
- Das Kontaktprofil hat einen Abschnitt „Schlüssel prüfen“: den Zustand („Nicht verifiziert“ bzw. „Verifiziert“ mit
  Datum und Art), den Schlüssel des Kontakts (mit Kopieren) und den eigenen, beide in 16 Vierergruppen auf vier
  Zeilen zum Vorlesen (`keyLines`). Der Text sagt: Tox verschlüsselt mit diesem Schlüssel so oder so; der Vergleich
  zeigt, ob der hinzugefügte Schlüssel wirklich der der Person ist – stimmt jede Gruppe, hat niemand dazwischen eine
  falsche Tox-ID untergeschoben. Verglichen wird persönlich oder über einen anderen Weg, dem man vertraut (etwa ein
  Anruf, in dem man die Stimme erkennt); auf dem anderen Telefon stehen die beiden Schlüssel vertauscht, andere
  Tox-Apps zeigen den Schlüssel als die ersten 64 Zeichen der Tox-ID.
- Zwei Wege zum Markieren: (a) „Als verifiziert markieren…“ öffnet einen Dialog („Stimmen die Schlüssel überein?“),
  erst „Sie stimmen überein“ markiert; (b) „QR-Code des Kontakts scannen“ mit demselben Scanner wie beim Hinzufügen
  (ZXing „Barcode Scanner“ per Intent, jetzt in `ui/addcontact/QrScanner.kt` für beide) und derselben Prüfung der
  Tox-ID (`normalizeToxId`, `ToxIdValidator`). Markiert wird nur, wenn der öffentliche Schlüssel im Code gleich dem des
  Kontakts ist. Sonst sagt ein Hinweis genau, was vorliegt, und markiert nichts: Schlüssel stimmt **nicht** überein
  (Fehlerfarbe), eigene Tox-ID gescannt, Prüfsummenfehler, keine Tox-ID. Ohne Kamera gibt es den Knopf nicht.
- Gespeichert in der Nachrichtendatenbank: `contacts.verified` (0 nicht, 1 verglichen, 2 gescannt) und
  `contacts.verified_at` (Millisekunden); Migration 10 → 11 (`ALTER TABLE … ADD COLUMN`, Schema `11.json`).
  „Verifizierung entfernen“ setzt beides zurück. Der Kontakt erfährt nichts.
- Die Texte sagen, was verglichen wurde, nicht mehr: kein „sicher“, kein „unsicher“ (Tests prüfen das).

*App-Sperre.* Eine Einstellung „App-Sperre“ unter „Privatsphäre und Sicherheit“.
- Ist sie an, fragt Toxi über `BiometricPrompt` (androidx.biometric 1.4.0) nach der Displaysperre (PIN, Muster,
  Passwort) oder Biometrie, bevor es etwas zeigt: bei jedem Start eines Prozesses und wenn es mindestens die gewählte
  Zeit nicht auf dem Bildschirm war (sofort, 1, 5, 15 Minuten; Vorgabe 1 Minute). Erlaubt ist
  `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`; auf Android 9 und 10, wo die Bibliothek diese Kombination ablehnt, die dort
  dokumentierte Ausweichlösung `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`. Keine eigene PIN, kein eigenes Passwort; Toxi
  sieht nicht, was eingegeben wird, nur ob Android es bestätigt.
- Gesperrt steht ein Sperrbildschirm vor dem Fenster („Toxi ist gesperrt“, „Entsperren“), und der Navigations-Host
  wird auf `CREATED` gehalten (`setMaxLifecycle`): Kein Bildschirm hat eine View, nichts vom Inhalt wird erzeugt, auch
  keine Dialoge. „Zurück“ legt Toxi in den Hintergrund, statt hinter der Sperre zu navigieren.
- „Zuletzt verwendet“ zeigt keine Inhalte, solange die Sperre an ist: ab Android 13 `setRecentsScreenshotEnabled(false)`,
  darunter `FLAG_SECURE` (blockiert dort auch Screenshots; beide betroffenen Einstellungen sagen das).
- Einstiegspunkte: Launcher, angetippte Benachrichtigungen (Deep Links), Teilen nach Toxi, `tox:`-Links und die
  Anruf- und Chatbildschirme laufen alle durch `MainActivity` und damit durch die Sperre. Ein geteilter Text oder Link
  wird hinter der Sperre angenommen und nach dem Entsperren gezeigt.
- Ohne sichere Displaysperre lässt sich die Einstellung nicht einschalten und sagt, warum. Beim Einschalten fragt
  Toxi einmal, damit feststeht, dass die Abfrage auf diesem Gerät funktioniert; Ausschalten fragt nicht.

**Entscheidungen.**
- **Art der Verifizierung statt nur ja/nein.** Gespeichert ist „verglichen“ oder „gescannt“ samt Zeitpunkt; das
  Profil sagt, was getan wurde („Am … hast du den QR-Code von … gescannt, und sein Schlüssel stimmte“).
- **Prüfsummenfehler markieren nie,** auch wenn der Schlüsselteil passt: ein falsch gelesener Code ist keine
  Bestätigung. Die eigene Tox-ID wird eigens erkannt, weil das Scannen des eigenen Codes der naheliegende Irrtum ist.
- **Niemand wird benachrichtigt.** Tox hat dafür keine Nachricht; eine eigene wäre eine proprietäre Erweiterung.
- **Nicht in der Startseitenzeile.** Die Zeile trägt schon Anwesenheit, Angeheftet, Stumm, Zähler und Vorschau
  (§29); ein weiteres Zeichen wäre Gedränge, und eine Zeile *ohne* Zeichen könnte wie eine Warnung gelesen werden.
  Nicht im Chat (wird parallel in C4 geändert).
- **Halten statt nur Abdecken.** Eine bloß überdeckte App hätte ihre Inhalte weiter erzeugt, und ein Chat hinter der
  Sperre hätte als offen gegolten (`ChatFragment.onResume` setzt `activeChat`): Neue Nachrichten wären sofort als
  gelesen markiert und nicht benachrichtigt worden. Auf `CREATED` gehalten, wird kein Bildschirm fortgesetzt und
  keine View erzeugt; der Zustand der Bildschirme bleibt wie beim Zurückgehen im Stapel erhalten. Folge: Läuft Tox
  beim Öffnen noch nicht (die Startseite startet es in `onStart`), startet es erst nach dem Entsperren; ein schon
  laufendes Tox (Dienst, Start beim Booten, Wecken) läuft weiter.
- **Vorschaubild in „Zuletzt verwendet“.** Android nimmt es auf, wenn Toxi den Bildschirm verlässt – also noch
  entsperrt. `FLAG_SECURE` „nur während gesperrt“ (Vorschlag im Auftrag) hätte daher nichts verborgen. Ab Android 13
  gibt es dafür eine eigene Schaltung ohne Folgen für Screenshots; darunter nur `FLAG_SECURE`, solange die Sperre an
  ist. Die bestehende Einstellung „Screenshots blockieren“ bleibt unverändert; beide gehen durch eine Funktion
  (`lock/WindowProtection.kt`).
- **Zeitmessung:** ab `onStop` (nicht bei Konfigurationswechseln wie Drehen) mit `SystemClock.elapsedRealtime`, das
  im Tiefschlaf weiterläuft; ausgeschalteter Bildschirm zählt als weg. Eine rückwärts laufende Uhr sperrt.
- **Die Abfrage kommt von selbst** einmal je Sperre und nach jeder Rückkehr, nicht in Schleife nach „Abbrechen“; unter
  Android 10 ist die Displaysperre eine eigene Activity, die Toxi stoppt und wieder startet – solange die Abfrage
  offen ist, wird deshalb nicht erneut gefragt. „Entsperren“ zeigt sie immer.
- **„Sofort“ sperrt auch nach der Dateiauswahl, der Kamera oder dem QR-Scanner** (Toxi verlässt dabei den
  Bildschirm); das Auswahlblatt sagt das. Eigene Aufrufe auszunehmen hätte eine Lücke geöffnet (aus der Dateiauswahl
  zum Startbildschirm und später zurück).
- **Nie dauerhaft ausgesperrt.** Die Displaysperre ist immer erlaubt. Wird sie entfernt, während die App-Sperre an
  ist, kann Android nicht mehr fragen; der Sperrbildschirm bietet dann „App-Sperre ausschalten und Toxi öffnen“ – nur,
  solange Android beim Tippen bestätigt, dass keine Displaysperre besteht. Das öffnet keinen Weg: Android verlangt
  zum Entfernen der Displaysperre die Displaysperre selbst.
- **Eingehender Anruf bei gesperrter App:** Klingeln und Benachrichtigung wie bisher (sie zeigt wie bisher den Namen
  des Anrufers); „Annehmen“/„Ablehnen“ in der Benachrichtigung laufen über `ActionReceiver` ohne Oberfläche und
  funktionieren ohne Entsperren, das Gespräch läuft dann. Der Vollbild-Aufruf (Deep Link in den Chat) und der
  Anrufbildschirm zeigen erst die Sperre. Antworten und „Als gelesen markieren“ in Nachrichten-Benachrichtigungen
  bleiben ebenso, wie sie sind: Benachrichtigungen zeigen weiter, was sie ohne Sperre zeigen.
- **Ausschalten fragt nicht:** Wer die entsperrte App in der Hand hat, sieht ohnehin alles.

**Tests (neu oder geändert):**
- app (JVM): `AppLockTest` (neu, 13; Kaltstart gesperrt, jede Zeit auf die Millisekunde mit gestellter Uhr, Abwesenheiten
  addieren sich nicht, „sofort“, rückwärts laufende Uhr, neue Zeit gilt ab der nächsten Rückkehr, Ein/Aus gespeichert,
  automatische Abfrage einmal und nicht in Schleife, auch nicht während eine offene Abfrage Toxi stoppt).
- app (Robolectric): `AppLockActivityTest` (neu, 9 Methoden, 10 Läufe; `MainActivity` mit nachgespielter Abfrage und
  gestellter Uhr: beim Start existiert kein Bildschirm, erst nach erfolgreicher Antwort; Abbrechen lässt gesperrt;
  nach einer Minute weniger einer Millisekunde offen, nach einer Minute gesperrt, Bildschirme weg, Abfrage erneut;
  Drehen öffnet nicht und fragt nicht doppelt; „Zurück“ erreicht nichts dahinter; Android-Fehlertext; ohne
  Displaysperre ausschaltbar, mit nicht; `FLAG_SECURE` auf Android 11 ja, 16 nein; aus = wie bisher; Deutsch dunkel),
  `DeviceAuthenticationTest` (neu, 11 Läufe; Kombination je API, `PromptInfo` baut auf 9/11/12/16, die starke
  Kombination wird auf 9 abgelehnt, Fehlercodes, ohne Displaysperre „nicht verfügbar“), `WindowProtectionTest` (neu, 3),
  `AppLockSettingsTest` (neu, 6; Texte, ohne Displaysperre gesperrt mit Grund, Code, eingeschaltet immer ausschaltbar,
  Zeit im Blatt, Hinweis auf Screenshots nur unter Android 13, Deutsch), `SettingsViewModelTest` (+1),
  `SettingsScreenTest` (der Test mit doppelter Schrift rendert 18 000 statt 16 000 dp hoch, weil die Seite länger
  ist), `KeyVerificationTest` (neu, 5), `ContactProfileViewModelTest` (neu, 2; echtes toxcore, Markieren und
  Entfernen bis in die Datenbank, nicht passender Code markiert nicht), `ContactProfileScreenTest` (23 → 29),
  `SchemaMigrationTest` (6 → 7; Version 10 öffnet als 11, alle Kontakte da, keiner verifiziert).
- core (instrumentiert, nur gebaut): `DatabaseMigrationTest.migrate_10_to_11` (neu) und alle Migrationen bis 11,
  `EncryptedDatabaseTest` bis 11, `ContactDaoTest` mit Verifizierung.

**Belege:** `docs/modernization/evidence/c5/` – `verification.jpg` (Kontaktprofil ohne Verifizierung, Dialog,
gescannt verifiziert, „stimmt NICHT überein“, Deutsch dunkel), `app-lock.jpg` (Sperrbildschirm, Deutsch,
ohne Displaysperre), `app-lock-settings.jpg` (Einstellung aus, ohne Displaysperre, Zeit, Deutsch an), aus den
Robolectric-Screenshots.

**Nebenbei.**
- `app/build.gradle.kts`: Die JVM der App-Unit-Tests bekommt 1 GB Heap (`maxHeapSize = "1g"`). Der erste vollständige
  Build dieses Abschnitts brach in `ComponentsTest` mit `OutOfMemoryError` ab: Alle Robolectric-Tests der App laufen
  in einer JVM, die für jede verwendete API-Stufe eine eigene Android-Umgebung hält. Mit den neuen Robolectric-Tests
  (mehrere davon auf Android 9, 11, 12 und 16) reichte Gradles Vorgabe von 512 MB nicht mehr; mit 1 GB lief der
  zweite Build durch. Welcher Test wie viel Speicher braucht, ist nicht gemessen. Kein Test wurde dafür geändert.
- Der Screenshot `profile-contact-verify-dialog` war schwarz, weil er direkt nach dem Klick entstand, bevor Compose
  den Dialog gezeichnet hatte. Der Test wartet jetzt wie die übrigen Dialog-Screenshots erst auf einen Knopf des
  Dialogs; die Prüfungen sind unverändert.

**Ergebnisse.**

| Schritt (Stand dieses Abschnitts) | Ergebnis |
|---|---|
| `./gradlew --max-workers=2 build assembleDebugAndroidTest` (mit `TOXI_REQUIRE_NATIVE_TESTS=1`, mit Build-Cache) | **gebaut + getestet**: BUILD SUCCESSFUL (13 min 22 s). Der Lauf davor scheiterte am `OutOfMemoryError` oben |
| Unit-Tests | **1104 von 1104 bestanden** (app 817, core 91, domain 196), 0 übersprungen, gezählt aus den XML-Berichten. Neu in diesem Abschnitt: 58 Läufe (51 Testmethoden), alle in app: `AppLockTest` 13, `AppLockActivityTest` 10, `DeviceAuthenticationTest` 11, `WindowProtectionTest` 3, `AppLockSettingsTest` 6, `KeyVerificationTest` 5, `ContactProfileViewModelTest` 2, `ContactProfileScreenTest` +6, `SettingsViewModelTest` +1, `SchemaMigrationTest` +1 |
| `ContactProfileScreenTest` nach der Screenshot-Korrektur | einzeln erneut ausgeführt: 29 von 29 bestanden |
| Instrumentierte Tests | **nur gebaut** (Test-APK app 1 182 129 Bytes, core 10 805 358 Bytes), nicht ausgeführt (kein Emulator), also auch nicht `migrate_10_to_11`. Neue Dagger-Bindungen (`AppLock`, `DeviceAuthentication`) liegen im gemeinsamen `AndroidModule` und gelten damit auch für das `TestModule` |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), dieselben wie vorher |
| ktlint | sauber |
| `reuse lint` | konform (1134 Dateien) |
| Release-APK (unsigniert) | 17 103 896 Bytes (Basis `7d0f6813` nicht eigens gemessen; zuletzt gemessen auf `main` nach §30: 16 827 888) |
| Neue Abhängigkeiten | `androidx.biometric:biometric` 1.4.0, Apache-2.0 (GPL-3.0-only-verträglich), eingetragen in `components.json` und `NOTICE.md`. Sonst ändert sich nichts auf dem Release-Klassenpfad (`checkLicenseInventory` im Build gleicht beides ab und lief grün) |

**Grenzen / nicht verifiziert.**
- **Kein Gerät, kein Emulator.** Die echte `BiometricPrompt` (Biometrie, PIN/Muster/Passwort, unter Android 10 die
  Displaysperre als eigene Activity) ist nicht gelaufen; die Tests spielen ihre Antworten nach. Dass Android 9/10 die
  Ausweichkombination annimmt, ist nur über `PromptInfo.build()` der Bibliothek geprüft.
- **Vorschaubild in „Zuletzt verwendet“:** dass `FLAG_SECURE` bzw. `setRecentsScreenshotEnabled(false)` gesetzt
  wird, ist getestet; was Android daraus macht (graues Vorschaubild, auch bei Herstellern mit eigenem Launcher),
  nicht.
- **Ausgeschalteter Bildschirm:** Dass er als „weg“ zählt, folgt daraus, dass Android die Activity dabei stoppt; bei
  einzelnen Herstellern nicht geprüft.
- **Einstiegspunkte:** Teilen nach Toxi, `tox:`-Links und Deep Links aus Benachrichtigungen (Chat, Anruf) hinter der
  Sperre sind aus dem Code abgeleitet (alle laufen durch `MainActivity`), nicht eigens getestet. Getestet sind Start,
  Rückkehr, Drehen und „Zurück“.
- **Anrufe:** „Annehmen“/„Ablehnen“ aus der Benachrichtigung bei gesperrter App nicht ausgeführt, nur aus dem Code
  (`ActionReceiver`) abgeleitet.
- **QR-Scan:** Der ZXing-Scanner selbst lief nicht; getestet ist die Auswertung seines Ergebnisses.
- **Migration 10 → 11** auf der verschlüsselten Datenbank (SQLCipher) nur kompiliert; auf JVM-SQLite geprüft
  (`SchemaMigrationTest`).
- **TalkBack** nicht geprüft; geprüft sind Beschriftungen, Zielgrößen und Texte in den Robolectric-Tests.

**Offene Punkte.**
- Kein Verifizierungszeichen in der Startseitenzeile (bewusst, siehe oben) und im Chat (C4 arbeitet dort); ob der
  Chatkopf eines bekommt, entscheidet sich nach C4.
- Beim Kaltstart mit Sperre startet Tox erst nach dem Entsperren, wenn kein Dienst es schon gestartet hat. Tox vor
  dem Entsperren zu starten, ginge ohne Inhalte zu zeigen, wäre aber ein Eingriff in den Startablauf der Startseite.
- Benachrichtigungen zeigen bei gesperrter App weiter Absender und Text (wie die Texte sagen). Eine Einstellung,
  Inhalte dann zu verbergen, wäre ein eigener Punkt.
- Die instrumentierten Tests (`migrate_10_to_11`, `EncryptedDatabaseTest`) und ein Durchgang auf Geräten mit
  Android 9/10, 11 und 13+ stehen aus.

### Nachtrag zu §31 und §32: Zusammenführen, zwei Korrekturen, geprüfter Stand auf `main`

C5 und danach C4 sind auf `main` zusammengeführt (Konflikte nur in BUILD_LOG und ROADMAP; §31 steht vor §32). Die
vollständigen Builds dazwischen haben zwei Fehler gezeigt, die keiner der beiden Zweige allein hatte:

- **Ausgehende Datei, die hängen bleibt (Produktionscode, seit aTox).** Nach dem C5-Merge scheiterte
  `OutgoingFilesTest` „a picture without metadata is sent as it is and nothing is claimed“ mit einem leeren
  Download. Ursache in `FileTransferManager.create`: Die Datei wurde toxcore angeboten (`tox.sendFile`), dann wurden
  Zeile und Nachricht in die Datenbank geschrieben, und erst danach war die Übertragung in `fileTransfers` und
  `outgoingFiles` bekannt. Fragt der Client des Kontakts den ersten Block in dieser Lücke an (auf Tox' Thread), fand
  `sendChunk` nichts: Die Anfrage verfiel, die Übertragung stand. Im Test genügte dafür ein langsamer Lauf; am Gerät
  braucht es einen Kontakt, der das Angebot sehr schnell annimmt. **Korrektur:** Die gewählte Datei wird vor dem
  Angebot geöffnet (eine unlesbare wird gar nicht erst angeboten, statt angeboten und dann abgelehnt zu werden), und
  die Übertragung ist direkt nach dem Angebot registriert; ihre Datenbank-ID folgt, sobald die Zeile geschrieben ist.
  Ein Block, der davor angefordert wird, schreibt seinen Fortschritt nicht in die Datenbank; der nächste holt das nach.
  Geprüft mit den Testklassen `OutgoingFilesTest` und `DeliveryFlowTest` (frisch ausgeführt) und im Build unten.
  Einen Test, der die Lücke gezielt trifft, gibt es nicht: Sie liegt zwischen zwei Threads ohne Haken dazwischen.
- **`DeliveryFlowTest` nach T3b.** Der Zustelltest aus C4 (auf einem Stand vor T3b geschrieben) startete Bob mit der
  Profildatei, wie sie auf der Platte liegt. Seit §30 ist sie verschlüsselt (`LOAD_ENCRYPTED`). Er nimmt jetzt das
  Profil im Klartext über `TestGraph.savedProfile()`, wie die Tests aus §30.

| Prüfung | Ergebnis |
|---|---|
| Build | `./gradlew build assembleDebugAndroidTest --no-build-cache --rerun-tasks`, **BUILD SUCCESSFUL** in 18 min 50 s (der Lauf davor scheiterte nur an `DeliveryFlowTest`, siehe oben; ein weiterer wurde durch einen Neustart der Umgebung abgebrochen) |
| Unit-Tests | **1158 von 1158 bestanden** (app 871, core 91, domain 196), 0 übersprungen |
| Lint | 0 Fehler; 14 Warnungen (app 13, domain 1), alle schon vorher vorhanden |
| ktlint | sauber |
| `reuse lint` | konform (1154 Dateien) |
| Release-APK (unsigniert) | 17 184 989 Bytes |
| Test-APK | 1 182 113 Bytes, kompiliert; nicht ausgeführt (kein Emulator), also auch nicht die Migration 10 → 11 auf SQLCipher und `DeviceProtectionTest` |

Nicht geprüft bleibt, was §31 und §32 aufzählen: Gerät und Emulator, echte Entsperr-Abfrage und Biometrie, das Bild in
der Liste der zuletzt benutzten Apps, TalkBack, andere Tox-Clients als Gegenseite, Zeiten am Telefon.

## 33. G: Log-Audit – keine Schlüssel, Tox-IDs, Texte oder Dateinamen in Logs

**Was.** Ein Punkt aus Phase G („Log-Audit“) und eine Regel des Projekts: keine Schlüssel oder Zugangsdaten in
Logs. Der Release-Build entfernt `android.util.Log`-Aufrufe nicht (keine ProGuard-Regel dafür); jede Zeile landet im
Logcat, den auf aktuellen Android-Versionen nur die App selbst, `adb` und Systemkomponenten lesen, bei Fehlerberichten
aber auch Dritte. Durchgesehen: alle 168 `Log.*`-Aufrufe in `app`, `core` und `domain` (124 mit eingesetzten Werten),
dazu `toString`-Ausgaben der geloggten Objekte. `println`/`printStackTrace` kommen nicht vor; toxcores eigenes Log
wird nicht weitergeleitet.

**Gefunden und behoben:**

| Stelle | Was im Log stand | Jetzt |
|---|---|---|
| `MainActivity` (tox:-Link) | der ganze Link mit der Tox-ID, auch wenn er fehlerhaft war | nur „Got a tox: link“ bzw. die Länge |
| `MainActivity` (Teilen) | **der ganze geteilte Text** | nur die Länge |
| `ToxWrapper.acceptFriendRequest`, `ChatFragment` | voller öffentlicher Schlüssel des Kontakts (`PublicKey` hat kein eigenes `toString`) | Fingerabdruck (8 Zeichen) bzw. Fehlercode |
| `FileTransferManager` | Dokument-URIs (können Dateiname und Ordner enthalten), ganze `FileTransfer`-Zeilen mit Dateiname und Ziel, Schlüssel bei zu großem Avatar | ohne URI, nur die Dateiart, Fingerabdruck |
| `ChatFragment`, `ChatViewModel`, `GroupChatFragment` | Ausnahmetexte mit dem angetippten Link oder der URI bzw. dem Pfad einer gewählten Datei | nur die Klasse der Ausnahme |

**Geprüft und unverändert:** `ToxOptions` im Start-Log enthält das Profil, `SavedataOptions.ToxSave`/`SecretKey`
geben in `toString` aber nur die Länge aus (seit B3c); der geheime Schlüssel kam also nicht ins Log. Gruppen-IDs,
Kontakte und Peers werden schon überall als Fingerabdruck geloggt; Push-Adressen nur als „https“ oder Fehlerart (§23);
Intent-Ausgaben zeigen keine Extras. Proxy-Host und -Port stehen im Start-Log; das ist Konfiguration, kein Geheimnis
(Tox-Proxys haben keine Zugangsdaten), bleibt aber ein Hinweis auf den Aufbau des Geräts.

**Grenzen.** Eine Durchsicht, kein Werkzeug: Neue Log-Zeilen können wieder etwas ausgeben. Ein automatischer Test
dafür wäre ein Textmuster über den Quellcode und würde mehr übersehen als finden; offen bleibt, Logs im Release-Build
über R8 auf Warnungen und Fehler zu beschränken (`-assumenosideeffects` für `Log.v/d/i`), was die Ausgabe im
Fehlerfall aber nicht ändert. Geprüft: kompiliert, domain-Tests, ktlint, und im Build oben.

## 34. G: Was Benachrichtigungen zeigen

**Was.** Die App-Sperre (§32) sagt ehrlich, dass Benachrichtigungen weiter Absender und Text zeigen. Diese Lücke
schließt eine neue Einstellung unter Datenschutz und Sicherheit → „Benachrichtigungen zeigen“ mit drei Stufen. Die
Voreinstellung ist die erste, so wie es bisher war.

| Stufe | Nachricht | Gruppennachricht | Freundschaftsanfrage | Anruf |
|---|---|---|---|---|
| Name und Nachricht | Name, Unterhaltung mit Text, „Antworten“, „Als gelesen markieren“ (unverändert) | Gruppe, Absender, Text (unverändert) | öffentlicher Schlüssel und Text (unverändert) | Name (unverändert) |
| Nur Name | Name, „2 neue Nachrichten“, „Antworten“, „Als gelesen markieren“ | Gruppenname, Anzahl | öffentlicher Schlüssel, ohne Text | Name |
| Weder Name noch Nachricht | „2 neue Nachrichten“, nur „Als gelesen markieren“ | nur Anzahl | „Neue Freundschaftsanfrage“ | „Eingehender Anruf“ bzw. „Laufendes Gespräch“ ohne Namen |

**Wie.**
- Was eine Stufe weglässt, schreibt Toxi gar nicht erst in die Benachrichtigung. Es wird also nicht bloß über
  Androids Sichtbarkeit verborgen. Sperrbildschirm, Benachrichtigungsleiste, Uhren und Apps mit
  Benachrichtigungszugriff bekommen es deshalb nicht.
- **Keine Übernahme alter Inhalte.** Ohne Text übernimmt Toxi die Unterhaltung der angezeigten Benachrichtigung
  nicht. Sie könnte Text aus der Zeit vor der Umstellung enthalten. Gezählt wird über ein eigenes Extra; bei
  einer älteren Benachrichtigung über die Zahl ihrer empfangenen Nachrichten.
- **Kein Gruppenschlüssel mehr.** Reduzierte Benachrichtigungen haben keinen. Bisher war das der öffentliche
  Schlüssel des Kontakts bzw. die Chat-ID der Gruppe. Apps mit Benachrichtigungszugriff können ihn lesen.
- **Umstellen auf weniger.** Toxi schließt dann die angezeigten Benachrichtigungen zu Nachrichten,
  Gruppennachrichten und Anfragen. Es erkennt sie an einem eigenen Extra, weil es Kanäle erst ab Android 8 gibt.
  Ungelesenes bleibt in Toxi ungelesen. Ein laufender Anruf behält seine Benachrichtigung bis zur nächsten. Das
  sagt der Text der Einstellung.
- **Antworten.** Eine Antwort aus einer Benachrichtigung ohne Text schließt sie: Der Chat ist dann gelesen, und
  Android erwartet nach einer Antwort eine Aktualisierung oder das Schließen. In „Weder Name noch Nachricht“ bietet
  die Benachrichtigung keine Antwort an, weil sie nicht sagt, an wen diese ginge.
- **Auswahlblatt.** Es öffnet ganz und scrollt. Halb geöffnet und ohne Scrollen war die letzte Wahl nicht zu sehen;
  das hat der Test gefunden.
- **Texte der App-Sperre** (Einstellung und Sperrbildschirm) verweisen jetzt auf die neue Einstellung.

**Nebenbei berichtigt:**
- Android fügt die Zeilen einer String-Ressource zu einer zusammen. Die vier Absätze zur Metadaten-Entfernung
  (§19, §27) standen deshalb als ein Block da. Sie stehen jetzt als `\n\n` in der Ressource, und ein Test prüft
  die Absätze.
- `@Immutable` und die Doku von `SettingsState` standen versehentlich an `BatteryOptimization`.
- `ContactListViewModelTest` schlug im ersten vollständigen Build dieses Abschnitts einmal fehl (Vorschau noch
  „on my way“ statt der Datei). Die Ursache liegt im Test, nicht in dieser Änderung: Die Chatliste kombiniert zwei
  Room-Abfragen (letzte Nachrichten, Ungelesen-Zähler), die unabhängig voneinander neu liefern. Der Test wartete nur
  auf den Zähler und las dann die Vorschau. Er wartet jetzt auf beides. In der App ist das nur ein kurzer
  Zwischenstand.

**Grenzen.**
- Jeder Kontakt und jede Gruppe hat weiter eine eigene Benachrichtigung. Man sieht also, wie viele verschiedene
  geschrieben haben, aber nicht wer.
- Die Benachrichtigungs-ID ist wie bisher ein 32-Bit-Hash des Schlüssels.
- Tippen öffnet den richtigen Chat. Die Extras des PendingIntent sind für andere Apps nicht lesbar.
- Androids eigene Einstellung für sensible Inhalte auf dem Sperrbildschirm setzt Toxi nicht. Die Stufen wirken
  unabhängig davon.
- **Nicht auf Gerät oder Emulator geprüft:**
  - wie Sperrbildschirm und Leiste die Benachrichtigungen ohne `MessagingStyle` darstellen;
  - Antworten aus der Benachrichtigung samt Schließen;
  - Wear OS;
  - Android 7 (ohne Kanäle).

**Tests.**
- `NotificationContentTest` (Robolectric, 10 Tests) sucht in jeder Stufe den gesamten Inhalt der Benachrichtigung
  nach Name, Text und Schlüssel ab. Das umfasst alle Extras samt verschachtelter Unterhaltung und Personen,
  Gruppenschlüssel und Aktionen. Weitere Fälle:
  - Zählen;
  - keine Übernahme alter Texte;
  - Schließen beim Umstellen, aber nicht beim Anruf;
  - Antwort schließt;
  - Gruppen, Anfragen und Anrufe;
  - unbekannter gespeicherter Wert.
- `NotificationContentSettingsTest` (3 Tests, mit Screenshots englisch hell und deutsch dunkel) prüft Zeile,
  Blatt, Texte und Auswahl.
- Angepasst bzw. erweitert: `SettingsViewModelTest`, `AppLockSettingsTest`, `SettingsScreenTest`.
- Lint meldete im zweiten vollständigen Build `MissingPermission`: Die ausgelagerte Funktion, die die
  Benachrichtigung ohne Text zeigt, prüft die Berechtigung nicht selbst, das tut ihr Aufrufer. Sie trägt jetzt
  `@RequiresPermission(POST_NOTIFICATIONS)`.

**Geprüfter Stand** (vollständiger Build ohne Cache, `build assembleDebugAndroidTest --no-build-cache --rerun-tasks`):

| Prüfung | Ergebnis |
|---|---|
| Dauer | 20 min 43 s, 523 Tasks |
| Unit-Tests | 1171 von 1171 (app 884, core 91, domain 196), vorher 1158, +13 neue |
| Lint | 0 Fehler, 14 Warnungen (app 13, domain 1; dieselben wie vorher) |
| ktlint | sauber |
| REUSE | konform, 1159 Dateien |
| `assembleRelease` (unsigniert) | 17 193 173 Bytes (+8 184 gegenüber §33) |
| Test-APK | 1 182 121 Bytes |
