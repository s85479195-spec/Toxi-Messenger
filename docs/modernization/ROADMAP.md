# Toxi – Technische Roadmap

Grundlage: [PHASE_A_ANALYSE.md](PHASE_A_ANALYSE.md) (Analyse des Ausgangsprojekts aTox). Jede Phase endet mit
Build + Tests und einem Abschlussbericht (implementiert / gebaut / getestet / vollständig verifiziert getrennt
ausgewiesen). Nachweise: [BUILD_LOG.md](BUILD_LOG.md).

Stand: 2026-12-06.

## Leitentscheidungen

| # | Entscheidung | Begründung | Status |
|---|---|---|---|
| E1 | **Tox-Bindings auf Upstream `jvm-toxcore-c` (Kotlin, Gradle) umstellen**, Commit + c-toxcore-Tag pinnen | Einziger realistischer Weg zu NGC-Gruppen ohne eigene JNI-Neuentwicklung; entfernt Scala 2.11/sbt 0.13 und die Scala-Laufzeit aus dem APK | **umgesetzt** (B3c) |
| E2 | **Inkrementelle Compose-Migration** (Screen für Screen, `ComposeView` in bestehenden Fragments, Navigation bleibt) | Kein Big-Bang-Rewrite; jede Stufe bleibt lauffähig | vorgeschlagen |
| E3 | **Dagger 2 beibehalten** (kein Wechsel zu Hilt/Koin) | funktioniert; Wechsel brächte Risiko ohne Nutzerwert | entschieden |
| E4 | **NGC als Gruppentyp**, Conferences nur lesend/sekundär | NGC hat Rollen, Moderation, Topic, Passwort, Beitritt per Chat-ID; Conferences haben nichts davon | vorgeschlagen |
| E5 | **minSdk 21 → 23** | Android-Keystore-AES (für T3) gibt es erst ab API 23; Room ≥ 2.8 und aktuelle AndroidX setzen 23 voraus | wird mit T3 umgesetzt |
| E6 | **Bazel-Build und sbt/Make-Skripte entfernen** | zielten auf die alten Scala-Bindings, keiner der beiden Wege baute das Release-APK | **umgesetzt** (B3c) |
| E7 | **Eigenständige App „Toxi“, `applicationId` `im.toxi.app`** | `ltd.evilcorp.atox` gehört dem Ursprungsprojekt; dessen Signaturschlüssel ist nicht verfügbar. **Folge:** kein In-place-Update über eine aTox-Installation; Bestandsnutzer wechseln per Profil-Export/-Import (Identität + Freunde), der Chatverlauf wird nicht übernommen | **entschieden** (Product Owner, 2026-12-06), umgesetzt in T2 |
| E8 | **Urheberrecht:** Hinweise des Ursprungsprojekts bleiben unverändert, neue Arbeit als „Toxi contributors“, Lizenz bleibt GPL-3.0-only | GPL-3.0 §4/§5 verlangen den Erhalt der Hinweise; der übernommene Code darf nicht umlizenziert werden | **entschieden** (Product Owner, 2026-12-06), T8 |
| E9 | **Kein zentraler Push.** Standard: Vordergrunddienst; optional (aus): UnifiedPush-Weckruf, kompatibel zu TRIfAs Paket 181 | Projektregel „kein zentraler Push-Dienst, keine Cloud“; UnifiedPush lässt den Nutzer den Verteiler (z. B. selbst gehostetes ntfy) wählen | vorgeschlagen, T5 |
| E10 | **VPN: „OpenVPN for Android“ über dessen Fernsteuer-API ansteuern + Kill-Switch in Toxi**; kein eingebettetes OpenVPN | OpenVPN 2.x und die App „OpenVPN for Android“ sind GPL-2.0-only und damit nicht mit GPL-3.0 kombinierbar; die AIDL-Schnittstelle ist ausdrücklich Apache-2.0 | vorgeschlagen, T4 |
| E11 | **Wallet als eigene Phase nach dem Messenger-Kern**, nicht-verwahrend, Monero zuerst; kein Mixing-/Tumbler-Dienst | sicherheitskritisch (echtes Geld), „alle Coins“ nicht seriös umsetzbar; ein Mixing-Dienst würde Toxi zum Geldübermittler machen | vorgeschlagen, T7 (zunächst nur Design) |

## Phasen

### Phase B – Technische Grundlage
| Schritt | Inhalt | Stand |
|---|---|---|
| B1 | Baseline reproduzierbar, Absturzrisiko S4 (`keyFor!!`) behoben + Test | erledigt |
| B2 | Neue Bindings für den Host, Zwei-Instanzen-Test inkl. NGC | erledigt |
| B3 | Neue Bindings für 4 Android-ABIs, Gradle-Modul `:tox4j`, `domain/tox` migriert, Altprofil-Test, Bazel/sbt entfernt | erledigt (B3a–c), nicht auf Gerät verifiziert |
| B4 | Tox-Kern kapseln: `ToxEvent`-Sealed-Hierarchie + `SharedFlow` statt Lambda-Properties; UI ohne tox4j-Importe | offen |
| B5 | Teststruktur: Robolectric für Room/DAO, Migrationstests in CI | offen |

### Auftrag vom 2026-12-06 (T-Schritte)
| Schritt | Inhalt | Stand |
|---|---|---|
| T1 | Protokolle aktualisieren; native Abhängigkeiten auf aktuelle Releases (libsodium 1.0.22, Opus 1.6.1, libvpx 1.17.0, protobuf 36.2 + Abseil 20250512.1; c-toxcore 0.2.25 und jvm-toxcore-c waren bereits aktuell) | in Arbeit |
| T2 | Umbenennung in Toxi (Name, `im.toxi.*`, Modul `app/`, Strings aller Sprachen, Store-Texte), neues Icon aus den Entwürfen des Product Owners, 9 wählbare Icon-/Akzentvarianten | in Arbeit |
| T3 | Nachrichten-DB verschlüsselt (SQLCipher, Schlüssel per Android Keystore geschützt), Profil ohne Passwort ebenfalls geschützt | offen |
| T4 | IP-Schutz: `.ovpn` + Zugangsdaten an „OpenVPN for Android“ übergeben, Tox startet nur über aktives VPN (Kill-Switch), LAN-Erkennung/IPv6 in diesem Modus aus | offen |
| T5 | Push-Alternative ohne zentralen Dienst (siehe E9) | offen |
| T6 | Metadaten entfernen: Bilder (EXIF/XMP/GPS), Videos (Remux), Office (OOXML/ODF), Avatare; Dateinamen anonymisieren; Tipp-Anzeige abschaltbar; Warnung bei nicht bereinigbaren Formaten | offen |
| T7 | Wallet-Design (siehe E11) | offen |
| T8 | Copyright/Lizenz: REUSE-konform, NOTICE, Lizenzseite in der App | offen |

### Phase C – Neues GUI
C1 Designsystem (M3-Theme im Toxi-Stil: Schwarz + Neon-Akzent, Light/Dark) · C2 Navigation
(NavigationBar/NavigationRail für Tablets: Chats, Gruppen, Kontakte, Anrufe, Dateien, Einstellungen) ·
C3 Chat-Übersicht (Suche, Filter, Anheften, Archiv, Favoriten, Stumm – DB-Migration) ·
C4 Chat-Screen (Paging 3, Blasen, ehrlicher Status Wartend/Gesendet/Zugestellt, Zitieren per `>`,
Weiterleiten, Kopieren, „Für mich löschen“, Suche). Keine Reaktionen/Bearbeiten (Protokoll).

### Phase D – Gruppen (zentrale Priorität)
D1 Domain-Modell + DB (Gruppe, Mitglied, Rolle, Gruppennachricht; Migration) · D2 Erstellen
(Name, Privacy, Passwort), Beitreten per Chat-ID, Einladung an Freunde annehmen/senden · D3 Gruppenchat
(Nachrichten, Privatnachrichten, `@`-Erwähnungen lokal hervorgehoben, Ungelesen, Stumm) · D4 Verwaltung nach
echter Rolle (Founder/Moderator/User/Observer): Topic, Topic-Lock, Voice-State, Peer-Limit, Rollen setzen, Kick,
Ignorieren – UI zeigt nur erlaubte Aktionen · D5 lokaler Gruppenavatar (als „nur auf diesem Gerät“
gekennzeichnet). Keine Gruppendateiübertragung (Protokoll).

### Phase E – Kontakte & Dateien
QR-Scan, Blockieren (lokal), Favoriten, lokale Kontaktgruppen; Dateiübertragung: gepufferter Schreibpfad
(nach Messung), Download-Übersicht, Speicherort via SAF, Galerie pro Chat, Resume soweit toxcore (file_id)
erlaubt. Metadaten-Entfernung siehe T6.

### Phase F – Audio/Video & Hintergrund
Anrufverlauf, Audio-Routing, Video (CameraX → I420 → `videoSendFrame`), `NetworkCallback` für sofortigen
Re-Bootstrap, per-Chat-Benachrichtigungskanäle, Ruhezeiten, Akkuoptimierungs-Hinweis. Push siehe T5.

### Phase G – Sicherheit & Migration
Ergänzend zu T3: Passwort als `CharArray`, Log-Audit, verschlüsseltes Backup (Profil + DB),
Wiederherstellungstest, Profil-Import aus aTox (Export-Datei) mit Anleitung.

### Phase H – Performance & Release
Messungen (Macrobenchmark/Microbenchmark, Perfetto), gezielte Optimierung, reproduzierbare Builds
(`SOURCE_DATE_EPOCH`, zweiter Build in anderem Pfad), APK + AAB, Signierung außerhalb des Repos,
Abhängigkeits-Lizenzprüfung.

## Risiken

| Risiko | Wirkung | Gegenmaßnahme |
|---|---|---|
| Neue Bindings auf Android instabil | blockiert D | Host-Tests grün (B2/B3c); Geräte-/Emulatortest in CI (`connectedCheck`) |
| Profil-Inkompatibilität 0.2.20 → 0.2.25 | Identitätsverlust | Altprofil-Tests (B3b, B3c) grün; Rückweg ungetestet |
| Kein Emulator/Gerät in der Cloud-Umgebung | UI-/Instrumentation-Tests nicht ausführbar | JVM-Tests bevorzugen; Instrumentation-Tests in CI mit Emulator; ehrlich als „nicht ausgeführt“ markieren |
| Wechsel von aTox zu Toxi verliert den Chatverlauf | Nutzerfrust | klar kommunizieren; Profil-Import erhält Identität und Freunde |
| VPN-Kill-Switch hängt von Android-Netzwerk-APIs ab, die hier nicht testbar sind | Leck der echten IP bei Fehlern | Logik als reine, getestete Funktionen; Gerätetest vor Release Pflicht |
| Wallet: Verlust von Geldern durch Fehler | hoch | eigene Phase, geprüfte Bibliotheken, externes Audit vor Freigabe |
