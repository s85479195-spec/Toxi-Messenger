# Phase A – Technische Bestandsaufnahme aTox

Stand: 2026-12-06 · Basis: `evilcorpltd/aTox` `master` @ `e99ba3be` (2026-04-27, „Add notice about aTox being unmaintained“)

Dieser Bericht beschreibt den **tatsächlich vorgefundenen** Zustand. Wo etwas nur gelesen, aber nicht gebaut
oder ausgeführt wurde, steht das ausdrücklich dabei.

## 0. Umfang der Analyse

| Bereich | Tiefe |
|---|---|
| `domain/` (Tox-Wrapper, Feature-Manager, AV) | vollständig gelesen |
| `core/` (Room-DB, DAOs, Repositories, Value Objects, Schemas 1–5) | vollständig gelesen |
| `atox/` App-Modul | Service, Starter, Event-Callbacks, Settings, Manifest, DI, Build gelesen; Fragments/Adapter (≈3 000 Zeilen UI) nur überflogen |
| Build (Gradle, Version Catalog, CI, tox4j-Skripte, Bazel) | gelesen; Gradle-/Native-Build **ausgeführt** (Ergebnis siehe §7) |
| Upstream `TokTok/jvm-toxcore-c` `master` @ `7c6b9a6f` (2026-11-23) | API-Oberfläche (JNI-Natives, Callbacks, Build-Skripte) gelesen, **nicht** gebaut |
| Übersetzungen (47 `values-*`), Fastlane-Metadaten, Bazel-BUILD-Dateien | nur gesichtet |

## 1. Repository-Fakten

- 1 572 Commits, Tags bis `v0.8.0`, Status laut README: **unmaintained**.
- Lizenz: **GPL-3.0-only** (LICENSE + SPDX-Header in jeder Quelldatei).
- Zwei parallele Buildsysteme: **Gradle** (primär, CI) und **Bazel 7.6.1** mit `WORKSPACE` (`--noenable_bzlmod`).
- Kotlin-Umfang (Zeilen): `atox` 5 235 (+148 androidTest), `domain` 1 824 (+176 Unit, +114 androidTest),
  `core` 717 (+46 Unit, +609 androidTest). 22 XML-Layouts, 47 Übersetzungen.

## 2. Architektur (Ist)

```
atox  (App)      Fragments + ViewBinding + XML, ViewModels (LiveData/Flow), Dagger 2, Navigation (XML),
                  ToxService (Foreground), NotificationHelper, EventListenerCallbacks, Settings (SharedPreferences)
  │
domain           Tox (Lebenszyklus, Iteration, Speichern), ToxWrapper (dünne Hülle um tox4j),
                  ToxEventListener/ToxAvEventListener, *Manager (Chat, Contact, FileTransfer, Call, User, ...)
  │
core             Room-DB v5 (contacts, messages, file_transfers, friend_requests, users), DAOs, Repositories
```

Bewertung:

- **Positiv:** Klare Modultrennung, Repository-Pattern, Coroutines/Flow im Datenzugriff, DI über Dagger,
  vorhandene Migrations-Tests (1→5), `FakeSaveManager`/`FakeBootstrapNodeRegistry` als Test-Doubles.
- **Kopplung UI ↔ Tox-Natives:** `atox` importiert tox4j-Typen direkt
  (`EventListenerCallbacks` → `ToxavFriendCallState`, `ToxFileControl`); `domain` ist kein reiner
  Domain-Layer, sondern enthält Android-Abhängigkeiten (`Context`, `ContentResolver`, `AudioRecord`) und
  tox4j-Typen in öffentlichen Signaturen (`FileTransferManager.setStatus(..., ToxFileControl)`).
- **Event-Verarbeitung:** Callbacks sind veränderliche Lambda-Properties; `keyFor(friendNo)` sucht linear und
  wirft bei unbekannter Nummer per `!!` eine `NullPointerException` im Tox-Iterationsthread (Absturzrisiko).
- **Nebenläufigkeit:** Tox-Iteration in `scope.launch` + `delay` (Dispatcher abhängig vom injizierten Scope);
  `FileTransferManager` hält unsynchronisierte `MutableList`/`MutableMap`, die aus Tox-Callbacks und UI-Pfaden
  verändert werden.
- **UI:** View-System, keine Compose-Nutzung, Material Components 1.13 (MDC, nicht M3-Komponenten durchgängig).

## 3. Tox-Integration (Ist)

| Komponente | Version / Herkunft | Bemerkung |
|---|---|---|
| c-toxcore | **v0.2.20** (aus Quelle gebaut) | aktuell upstream: v0.2.25 |
| tox4j (`jvm-toxcore-c`) | Commit `f697eef` (2023-12-29), Artefakt `tox4j-c_2.11:0.2.3` | **Scala 2.11**, Build mit **sbt 0.13.18** |
| jvm-toxcore-api / jvm-macros / jvm-sbt-plugins | Commits von 2022-01-13 | Scala-Toolchain, End-of-Life |
| Native Deps | libsodium 1.0.20, opus 1.4, libvpx 1.14.1, protobuf 21.12 | per Makefile-Skripten je ABI |

tox4j wird **nirgends veröffentlicht** (Issue #730): Jeder Build muss Toolchain + 4 Android-ABIs + Host selbst
kompilieren. Die Scala-Laufzeit landet dadurch im APK (`scala-library`, ProGuard-Regeln dafür vorhanden).

Genutzte API-Oberfläche: Freunde (hinzufügen/annehmen/löschen), 1:1-Nachrichten inkl. Action-Typ,
Lesebestätigungen (Receipts), Tippen-Status, Status/Statusnachricht/Name, Dateiübertragung inkl. Avatare,
Lossless-Packets, ToxAV-Audio (senden/empfangen), Profilverschlüsselung (toxencryptsave), Proxy/UDP-Optionen.

**Nicht genutzt bzw. von dieser tox4j-Version nicht angeboten:** Conferences (alte Gruppen), **NGC-Gruppen**,
Video senden/anzeigen (empfangene Frames werden nur geloggt), Gruppen-AV.

### 3.1 Schlüsselbefund: Upstream-Bindings mit NGC-Gruppen

`TokTok/jvm-toxcore-c` wurde seit dem aTox-Stand umgebaut: **Kotlin statt Scala, Gradle statt sbt**
(`lib/build.gradle.kts`, Kotlin 2.3.21, protobuf-java 4.35, Version `0.3.0`) und enthält seit Commit `3efb7f8f`
(„align bindings with current c-toxcore“) vollständige JNI-Bindings für:

- **NGC-Gruppen** (`tox_group_*`): new/join/leave/disconnect, invite friend / accept invite, Nachrichten,
  Privatnachrichten, Custom Packets, Topic, Name, Chat-ID, Privacy State, Voice State, Topic Lock, Peer Limit,
  Passwort, Rollen setzen, Kick, Ignore, Peer-Abfragen (Name, Status, Rolle, Public Key, Verbindung),
  sowie 18 Group-Callbacks (u. a. Moderation, Self-Join, Join-Fail, Peer Join/Exit).
- **Conferences** (`tox_conference_*`) inkl. Callbacks.

Einschränkungen dieses Befunds:

- Die Android-Build-Skripte im Upstream sind veraltet (NDK r21, Bintray, sbt-Reste); gepflegt ist nur der
  Host-Build (Dockerfile). Für Android müssen die aTox-Skripte (NDK r29) angepasst werden.
- Upstream klont c-toxcore **unversioniert (HEAD)**; für reproduzierbare Builds muss ein Tag (Kandidat v0.2.25)
  gepinnt und die Kompatibilität durch Kompilieren nachgewiesen werden.
- Die API ist **nicht quellkompatibel** zur in aTox genutzten Scala-API (andere Paketnamen in AV,
  `ToxavCallControl` → `ToxAvCallControl`, keine `scala.Option`, neue Dispatcher). Die Migration betrifft
  im Wesentlichen `domain/tox/*`, `CallManager`, `FileTransferManager`, `EventListenerCallbacks`.
- Die Bindings sind ca. zwei Wochen alt; Reife auf Android ist **unbelegt**.
- Alle 155 von den Bindings referenzierten toxcore-Symbole existieren in c-toxcore **v0.2.25**
  (2026-11-15; geprüft per Header-Abgleich, die übrigen 7 Treffer sind binding-interne Hilfsfunktionen).
  Signaturkompatibilität ist erst durch Kompilieren belegt (Phase B2).
- **NGC-Persistenz ist in toxcore experimentell:** Gruppen werden nur mit `experimentalGroupsPersistence = true`
  im Profil gespeichert. Ohne diese Option ist nach jedem Neustart ein erneuter Beitritt nötig (bei privaten
  Gruppen nur per Einladung möglich). Das ist eine Kernentscheidung für Phase D (Risiko: Formatänderung einer
  experimentellen Funktion vs. Verlust der Gruppenmitgliedschaft).
- Upstream enthält einen lokalen Zwei-Instanzen-E2E-Test (Bootstrap über `127.0.0.1`) u. a. für NGC-Einladung,
  -Nachricht und -Topic (`lib/src/test/java/im/tox/tox4j/e2e/SubtestGroup.kt`).

## 4. Protokoll-Fähigkeiten vs. gewünschte Funktionen

Maßstab: Was ein anderer Tox-Client (z. B. Toxic, qTox) korrekt empfangen bzw. darstellen kann.

| Gewünschte Funktion | Tox-Protokoll | Umsetzungsweg ohne Protokollbruch |
|---|---|---|
| Nachrichtenstatus | 1:1: „gesendet“ + **Zustell-/Lesebestätigung des Clients** (Receipt); kein echtes „vom Menschen gelesen“. NGC: **keine** Receipts | Status ehrlich benennen: Wartend / Gesendet / Zugestellt; in Gruppen nur Wartend/Gesendet |
| Antworten / Zitieren | nicht im Protokoll | Textkonvention `> Zitat` (wird von allen Clients als Text angezeigt) |
| Weiterleiten, Kopieren | lokal | voll möglich |
| Löschen | keine Fern-Löschung | nur „Für mich löschen“ – klar so beschriften |
| Bearbeiten | nicht vorhanden | **nicht** umsetzen |
| Reaktionen | nicht vorhanden | **nicht** umsetzen (Custom Packets wären proprietär) |
| Linkvorschau | nicht im Protokoll; Abruf leakt IP an Dritte | standardmäßig aus; höchstens Opt-in, Abruf nur über konfigurierten Proxy |
| Sprachnachrichten | kein eigener Typ | Audio-Datei (z. B. Opus/OGG oder AAC/M4A) per normaler Dateiübertragung – interoperabel |
| Bilder/Videos/Dokumente | Dateiübertragung (1:1) | vorhanden, ausbaufähig |
| Datei in Gruppen | **NGC hat keine Dateiübertragung** | nicht anbieten (Alternative: 1:1 an einzelne Mitglieder, sofern Freund) |
| Gruppen erstellen/beitreten | NGC: Chat-ID (öffentlich), Passwort, Einladung über Freund | umsetzbar über neue Bindings |
| Gruppenbeschreibung | NGC **Topic** | Topic = Beschreibung |
| Gruppenavatar | nicht im Protokoll | nur **lokal** (eigenes Bild, nicht synchronisiert – in der UI so kennzeichnen) |
| Rollen | NGC: **Founder, Moderator, User, Observer** (kein „Administrator“) | UI-Rollen 1:1 auf diese vier abbilden; Aktionen nur bei tatsächlicher Berechtigung zeigen |
| Mitglieder entfernen | NGC: Kick (Moderator/Founder, gemäß Rollenhierarchie) | umsetzbar |
| Erwähnungen | nicht im Protokoll | Text `@Name`, lokale Hervorhebung + Benachrichtigung – interoperabel |
| Conferences (alte Gruppen) | text + AV, keine Rollen | **sekundär**; nur falls Kompatibilität mit älteren Clients nötig |
| Video-Anrufe | ToxAV unterstützt VP8-Video | umsetzbar (Kamera-Capture + YUV-Rendering), aufwendig |
| Gruppenanrufe | nur für Conferences (`toxav_*_groupchat`), nicht NGC | vorerst nicht |
| Push | nicht vorgesehen (dezentral) | Foreground-Service; kein zentraler Push-Dienst |

## 5. Funktionsinventar aTox (Ist)

| Bereich | Vorhanden | Lücken (bezogen auf die Zielvorgabe) |
|---|---|---|
| Chat-Liste | Kontakte sortiert nach letzter Nachricht, Ungelesen-Flag, Tippen, Online-Status, Avatar | Suche, Filter, Anheften, Archiv, Favoriten, Stummschalten, Gruppen |
| Chat | Text/Action, Chunking >1372 B, Offline-Warteschlange, Receipts, Entwurf, Kopieren/Löschen (lokal), Export als JSON, Dateien, Bildvorschau (Picasso) | Zitieren, Weiterleiten, Suche, Medien-Galerie, Paging |
| Kontakte | Tox-ID/QR anzeigen (qrcodegen), `tox:`-Links, Anfragen annehmen/ablehnen, Löschen, Profil | QR **scannen**, Blockieren, Favoriten, lokale Kontaktgruppen |
| Dateien | Senden/Empfangen, Auto-Accept (Bilder/alle), Abbrechen, Avatare | Fortsetzen nach Abbruch, Download-Übersicht, Speicherort wählen |
| Anrufe | 1:1-Audio, Lautsprecher, Mikro an/aus, Näherungssensor, Anruf-Benachrichtigung | Video, Anrufverlauf, Bluetooth-Routing |
| Hintergrund | Foreground-Service (`specialUse`), Autostart, Auto-Away, Re-Bootstrap nach 60 s offline | Netzwerkwechsel-Erkennung, per-Chat-Kanäle, Ruhezeiten |
| Sicherheit | optionales Profilpasswort (toxencryptsave), `allowBackup=false`, FLAG_SECURE-Option, Freundschaftsanfrage-Limit (32) | DB unverschlüsselt, Profil ohne Passwort im Klartext, App-Sperre |
| Einstellungen | Theme, UDP, Proxy, Bootstrap-Knoten-Import, Nospam, Bestätigungen | Benachrichtigungs-/Privatsphäre-Einstellungen |

## 6. Abhängigkeiten und Wartungsstatus

| Bibliothek | Version | Status / Problem |
|---|---|---|
| Gradle / AGP / KSP | 9.4.0 / 9.0.1 / 2.3.6 | aktuell |
| minSdk / targetSdk / compileSdk | 21 / 35 / 35 | minSdk 21 blockiert Room ≥ 2.8, Activity ≥ 1.11, Core ≥ 1.17 (compileSdk 36) |
| Dagger | 2.55 (gepinnt) | 2.56 verursacht dokumentierten Laufzeitfehler |
| Room | 2.7.2 (gepinnt) | ≥ 2.8 braucht minSdk 23 |
| Picasso | 2.8 | von Square nicht mehr aktiv entwickelt |
| LeakCanary | 2.14 | nur Debug |
| qrcodegen (Nayuki) | 1.8.0 | stabil, MIT |
| tox4j (Scala) | 0.2.3 | **End-of-Life-Toolchain** (Scala 2.11, sbt 0.13), unveröffentlicht |
| Bazel-Build | 7.6.1, `WORKSPACE` | doppelter Pflegeaufwand; `WORKSPACE` ist in neueren Bazel-Versionen abgekündigt |

## 7. Build-Umgebung (ausgeführt)

Umgebung: Linux x86_64, 4 Kerne, 15 GB RAM, JDK 17 + 21, Android SDK (platforms 35/36, build-tools 36.1.0),
NDK 29.0.14206865 – in dieser Sitzung installiert.

Netzwerkbefunde: Der Build benötigt neben Maven Central/Google Maven auch `dl.google.com` (SDK/NDK),
`repo.scala-sbt.org` **und dessen Weiterleitungsziel `scala.jfrog.io`** (sbt 0.13.18). Ohne diese Hosts ist das
Original nicht baubar. Die Hosts wurden für die Umgebung „atox-modern“ freigegeben.

Ergebnisse: siehe `BUILD_LOG.md` (wird mit den echten Resultaten des Baseline-Builds gepflegt).

## 8. Lizenzlage

- aTox: GPL-3.0-only. toxcore, tox4j: GPL-3.0. libsodium (ISC), opus (BSD-3), libvpx (BSD-3), protobuf (BSD-3),
  qrcodegen (MIT), AndroidX/Dagger/Picasso/LeakCanary (Apache-2.0): **mit GPL-3.0 kompatibel**
  (Apache-2.0 → GPL-3.0 ist kompatibel, nicht umgekehrt).
- Pflichten bei Veröffentlichung: vollständiger korrespondierender Quellcode (inkl. Build-Skripte für die
  nativen Bibliotheken), Erhalt aller Copyright-/SPDX-Hinweise, Kennzeichnung der Änderungen, Weitergabe unter
  GPL-3.0, Lizenztext in der App zugänglich.
- Eigenständige Veröffentlichung: eigene `applicationId` und eigener Name nötig (F-Droid/Play kollidieren sonst
  mit `ltd.evilcorp.atox`); Herkunft „basiert auf aTox“ sichtbar halten. **Achtung:** Eine neue `applicationId`
  ist für Android eine *andere App* – bestehende Nutzer erhalten dann **kein Update**, sondern müssen ihr Profil
  exportieren/importieren. Diese Produktentscheidung muss vor Phase H getroffen werden (siehe Roadmap).

## 9. Sicherheitsbefunde

| # | Befund | Schwere | Ort |
|---|---|---|---|
| S1 | Ohne gesetztes Passwort liegt das Tox-Profil (privater Schlüssel) unverschlüsselt in `filesDir/<pk>.tox` | mittel (App-Sandbox schützt; Root/Forensik nicht) | `AndroidSaveManager` |
| S2 | Room-DB (Nachrichten, Kontakte) unverschlüsselt | mittel | `core` |
| S3 | Profilpasswort wird als `String` dauerhaft im Speicher gehalten und im Klartext verglichen | niedrig | `Tox.password`, `SettingsViewModel.isCurrentPassword` |
| S4 | `keyFor(...)!!` im Event-Thread → Absturz bei inkonsistentem Mapping (z. B. nach Löschen) | mittel (Stabilität) | `ToxEventListener`, `ToxAvEventListener` |
| S5 | Logs enthalten vollständige Public Keys an einzelnen Stellen (Metadaten, keine Geheimnisse) | niedrig | `FileTransferManager`, `ChatAdapter` |
| S6 | Spalte `users.password` existiert, wird nicht beschrieben (immer leer) | info | `User` |

Positiv: `allowBackup=false`, Profilverschlüsselung über toxencryptsave (keine Eigenbau-Kryptografie),
Avatar-Dateinamen werden aus dem Public Key gebildet (kein Path-Traversal durch fremde Dateinamen),
eingehende Dateien bekommen zufällige Namen.

## 10. Performance-Hypothesen (noch **nicht gemessen**)

| # | Hypothese | Begründung im Code |
|---|---|---|
| P1 | Empfang großer Dateien ist I/O-gebunden | pro Chunk (≤1 371 B) neues `RandomAccessFile(..., "rwd")` (synchroner Sync) **und** ein DB-Update |
| P2 | Chat-Öffnen skaliert linear mit Gesamtzahl aller Nachrichten | kein Index auf `messages.conversation`; Laden ohne Paging |
| P3 | Event-Dispatch O(Anzahl Kontakte) | lineare Suche in `contactMapping` pro Event |

Gemäß Vorgabe werden diese erst nach Messung (Benchmark/Profiling) optimiert.

## 11. Hintergrundbetrieb

Foreground-Service `specialUse` (Android 14+ erfordert Begründung bei Play-Veröffentlichung, für F-Droid
unkritisch), `START_STICKY`, Bootstrap-Timer bei Offline. Es gibt keinen `ConnectivityManager.NetworkCallback`;
Netzwechsel werden erst über den 60-s-Timer erkannt. Drei globale Benachrichtigungskanäle (Nachricht,
Anfrage, Anruf), `MessagingStyle` mit Direktantwort.
