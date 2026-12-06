# aTox Modern – Technische Roadmap

Grundlage: [PHASE_A_ANALYSE.md](PHASE_A_ANALYSE.md). Jede Phase endet mit Build + Tests und einem
Abschlussbericht (implementiert / gebaut / getestet / vollständig verifiziert getrennt ausgewiesen).

## Leitentscheidungen

| # | Entscheidung | Begründung | Status |
|---|---|---|---|
| E1 | **Tox-Bindings auf Upstream `jvm-toxcore-c` (Kotlin, Gradle) umstellen**, Commit + c-toxcore-Tag pinnen | Einziger realistischer Weg zu NGC-Gruppen ohne eigene JNI-Neuentwicklung; entfernt Scala 2.11/sbt 0.13 (EOL, braucht JDK 8) und die Scala-Laufzeit aus dem APK | vorgeschlagen, wird in B2/B3 durch Builds belegt |
| E2 | **Inkrementelle Compose-Migration** (Screen für Screen, `ComposeView` in bestehenden Fragments, Navigation bleibt) | Kein Big-Bang-Rewrite; jede Stufe bleibt lauffähig | vorgeschlagen |
| E3 | **Dagger 2 beibehalten** (kein Wechsel zu Hilt/Koin) | funktioniert; Wechsel brächte Risiko ohne Nutzerwert | entschieden |
| E4 | **NGC als Gruppentyp**, Conferences nur lesend/sekundär | NGC hat Rollen, Moderation, Topic, Passwort, Beitritt per Chat-ID; Conferences haben nichts davon | vorgeschlagen |
| E5 | **minSdk 21 → 23** | Room ≥ 2.8, aktuelle AndroidX/Compose-Versionen setzen 23 voraus; Android 5.x ist praktisch nicht mehr verbreitet | **Entscheidung des Product Owners** – bis dahin bleibt 21 |
| E6 | **Bazel-Build einfrieren und mit E1 entfernen** | Bazel-BUILD-Dateien zielen auf die alten Scala-Bindings; zwei Buildsysteme verdoppeln den Pflegeaufwand | vorgeschlagen |
| E7 | **Neue `applicationId` + neuer Name für eigenständige Veröffentlichung** | `ltd.evilcorp.atox` gehört nicht uns; Signaturschlüssel des Originals ist nicht verfügbar. **Folge:** Ein „Update“ über eine bestehende aTox-Installation ist technisch unmöglich (Android verweigert fremde Signatur). Bestandsnutzer wechseln per Profil-Export/-Import (existiert bereits) – zusätzlich ist ein Import der aTox-Chat-Exporte geplant | **Entscheidung des Product Owners** vor Phase H |

## Phasen

### Phase B – Technische Grundlage
| Schritt | Inhalt | Nachweis |
|---|---|---|
| B1 | Baseline reproduzierbar: Build-Voraussetzungen dokumentieren (JDK 8 für sbt, Hosts, NDK), Original bauen, vorhandene Unit-Tests ausführen; Absturzrisiko S4 (`keyFor!!`) beheben + Test | `assembleDebug`, `testDebugUnitTest` grün |
| B2 | Neue Bindings für **Host** bauen (c-toxcore gepinnt), Upstream-Tests ausführen, **Zwei-Instanzen-Test lokal** (Freundschaft, Nachricht, NGC-Gruppe erstellen/beitreten/Nachricht) | Testprotokoll mit echten Ausgaben |
| B3 | Neue Bindings für 4 Android-ABIs (Skripte aus aTox auf NDK r29 übertragen), als Gradle-Modul/Maven-Local einbinden; `domain/tox` auf neue API migrieren; Bazel entfernen | `assembleDebug`, Unit-Tests; Lade-Test eines mit 0.2.20 erzeugten Profils (unverschlüsselt + verschlüsselt) |
| B4 | Tox-Kern kapseln: `ToxEvent`-Sealed-Hierarchie + `SharedFlow` statt Lambda-Properties; Freundesnummer→Key per `HashMap`; UI ohne tox4j-Importe | Unit-Tests für Event-Mapping |
| B5 | Teststruktur: JVM-Unit-Tests für Domain mit Fakes, Robolectric für Room/DAO, Migrationstests in CI | Testlauf |

### Phase C – Neues GUI
C1 Designsystem (M3-Theme, dynamische Farben ab Android 12, Typografie, Light/Dark) · C2 Navigation
(NavigationBar/NavigationRail für Tablets: Chats, Gruppen, Kontakte, Anrufe, Dateien, Einstellungen) ·
C3 Chat-Übersicht (Suche, Filter, Anheften, Archiv, Favoriten, Stumm – DB-Migration v6) ·
C4 Chat-Screen (Paging 3, Blasen, ehrlicher Status Wartend/Gesendet/Zugestellt, Zitieren per `>`,
Weiterleiten, Kopieren, „Für mich löschen“, Suche). Keine Reaktionen/Bearbeiten (Protokoll).

### Phase D – Gruppen (zentrale Priorität, abhängig von B3)
D1 Domain-Modell + DB (Gruppe, Mitglied, Rolle, Gruppennachricht; Migration) · D2 Erstellen
(Name, Privacy, Passwort), Beitreten per Chat-ID, Einladung an Freunde annehmen/senden · D3 Gruppenchat
(Nachrichten, Privatnachrichten, `@`-Erwähnungen lokal hervorgehoben, Ungelesen, Stumm) · D4 Verwaltung nach
echter Rolle (Founder/Moderator/User/Observer): Topic, Topic-Lock, Voice-State, Peer-Limit, Rollen setzen, Kick,
Ignorieren – UI zeigt nur erlaubte Aktionen (Rechte aus `toxGroupSelfGetRole` + Hierarchie) ·
D5 lokaler Gruppenavatar (als „nur auf diesem Gerät“ gekennzeichnet). Keine Gruppendateiübertragung (Protokoll).

### Phase E – Kontakte & Dateien
QR-Scan (CameraX + ZXing/ML-Kit-freie Lib, Lizenz prüfen), Blockieren (lokal: Nachrichten/Anfragen ignorieren),
Favoriten, lokale Kontaktgruppen; Dateiübertragung: gepufferter Schreibpfad (nach Messung P1),
Download-Übersicht, Speicherort via SAF, Galerie pro Chat, Resume nach Abbruch soweit toxcore (file_id) erlaubt.

### Phase F – Audio/Video & Hintergrund
Anrufverlauf, Audio-Routing (Bluetooth/Kopfhörer), Video (CameraX → I420 → `videoSendFrame`, Rendering),
`NetworkCallback` für sofortigen Re-Bootstrap, per-Chat-Benachrichtigungskanäle, Ruhezeiten,
Akkuoptimierungs-Hinweis. Kein zentraler Push.

### Phase G – Sicherheit & Migration
Profil standardmäßig verschlüsseln (toxencryptsave; Schlüsselmaterial über Android Keystore geschützt, falls
kein Nutzerpasswort), DB-Verschlüsselung (SQLCipher – Lizenz/Größe prüfen), Passwort als `CharArray`,
Log-Audit, verschlüsseltes Backup (Profil + DB), Wiederherstellungstest, Import aTox-JSON-Export.

### Phase H – Performance & Release
Messungen zu P1–P3 (Macrobenchmark/Microbenchmark, Perfetto), gezielte Optimierung, R8-Regeln für neue
Bindings, reproduzierbare Builds (gepinnte Toolchains, `SOURCE_DATE_EPOCH`), APK + AAB, Signierung außerhalb
des Repos, Lizenz-/Datenschutzseite in der App, Abhängigkeits-Lizenzprüfung.

## Risiken

| Risiko | Wirkung | Gegenmaßnahme |
|---|---|---|
| Neue Bindings auf Android instabil | blockiert D | B2 Host-Tests vor B3; Fallback: alte Bindings für 1:1 behalten, eigene NGC-JNI-Schicht nur für fehlende Teile |
| Profil-Inkompatibilität 0.2.20 → neueres toxcore | Identitätsverlust | Pflicht-Test in B3 mit realen Alt-Profilen; Original-Datei vor dem ersten Speichern sichern (`.tox.bak`) |
| Build-Infrastruktur (Hosts, JDK 8) | Baseline nicht reproduzierbar | dokumentiert; entfällt mit E1 |
| Kein Emulator/Gerät in der Cloud-Umgebung | UI-/Instrumentation-Tests nicht ausführbar | JVM-/Robolectric-Tests bevorzugen; Instrumentation-Tests in CI mit Emulator; ehrlich als „nicht ausgeführt“ markieren |
