# Toxi – Technische Roadmap

Grundlage: [PHASE_A_ANALYSE.md](PHASE_A_ANALYSE.md) (Analyse des Ausgangsprojekts aTox). Jede Phase endet mit
Build + Tests und einem Abschlussbericht (implementiert / gebaut / getestet / vollständig verifiziert getrennt
ausgewiesen). Nachweise: [BUILD_LOG.md](BUILD_LOG.md).

Stand: 2026-12-08.

## Leitentscheidungen

| # | Entscheidung | Begründung | Status |
|---|---|---|---|
| E1 | **Tox-Bindings auf Upstream `jvm-toxcore-c` (Kotlin, Gradle) umstellen**, Commit + c-toxcore-Tag pinnen | Einziger realistischer Weg zu NGC-Gruppen ohne eigene JNI-Neuentwicklung; entfernt Scala 2.11/sbt 0.13 und die Scala-Laufzeit aus dem APK | **umgesetzt** (B3c) |
| E2 | **Inkrementelle Compose-Migration** (Screen für Screen, `ComposeView` in bestehenden Fragments, Navigation bleibt) mit Material 3 und eigenen Toxi-Tokens | Kein Big-Bang-Rewrite; jede Stufe bleibt lauffähig; Animationen, Sheets und ein durchgängiges Designsystem sind mit Compose deutlich wartbarer als mit XML-Views | **entschieden** (Vision des Product Owners, 2026-12-06), ab C1 |
| E3 | **Dagger 2 beibehalten** (kein Wechsel zu Hilt/Koin) | funktioniert; Wechsel brächte Risiko ohne Nutzerwert | entschieden |
| E4 | **NGC als Gruppentyp**, Conferences nur lesend/sekundär | NGC hat Rollen, Moderation, Topic, Passwort, Beitritt per Chat-ID; Conferences haben nichts davon | vorgeschlagen; D1 baut auf NGC auf (BUILD_LOG §24). Conferences unterstützt Toxi weiterhin gar nicht (Einladungen bleiben unbeachtet) |
| E5 | **minSdk 21 → 24** | Android-Keystore-AES (für T3) gibt es erst ab API 23; Room ≥ 2.8 setzt 23 voraus, Navigation 2.10 und Compose Material 3 1.5 setzen 24 voraus. Folge: Geräte mit Android 5.x und 6.x können Toxi nicht mehr installieren | **umgesetzt** (T1) |
| E6 | **Bazel-Build und sbt/Make-Skripte entfernen** | zielten auf die alten Scala-Bindings, keiner der beiden Wege baute das Release-APK | **umgesetzt** (B3c) |
| E7 | **Eigenständige App „Toxi“, `applicationId` `im.toxi.app`** | `ltd.evilcorp.atox` gehört dem Ursprungsprojekt; dessen Signaturschlüssel ist nicht verfügbar. **Folge:** kein In-place-Update über eine aTox-Installation; Bestandsnutzer wechseln per Profil-Export/-Import (Identität + Freunde), der Chatverlauf wird nicht übernommen | **entschieden** (Product Owner, 2026-12-06), umgesetzt in T2 |
| E8 | **Urheberrecht:** Hinweise des Ursprungsprojekts bleiben unverändert, neue Arbeit als „Toxi contributors“, Lizenz bleibt GPL-3.0-only | GPL-3.0 §4/§5 verlangen den Erhalt der Hinweise; der übernommene Code darf nicht umlizenziert werden | **entschieden** (Product Owner, 2026-12-06), T8 |
| E9 | **Kein zentraler Push.** Standard: Vordergrunddienst; Kontakte mit einer Push-URL nach TRIfAs GEMP (Paket 181) weckt Toxi nach Zustimmung des Nutzers; optional (aus): Toxi selbst per UnifiedPush wecken lassen | Projektregel „kein zentraler Push-Dienst, keine Cloud“; die Push-URL gibt der Kontakt vor, UnifiedPush lässt den Nutzer den Verteiler (z. B. selbst gehostetes ntfy) wählen | **umgesetzt, nicht auf Gerät verifiziert** (T5): Teil 1 (BUILD_LOG §21) Vordergrunddienst unverändert, Akku-Optimierung in den Einstellungen, Aufwecken von Kontakten; Teil 2 (BUILD_LOG §23) Aufwecken per UnifiedPush als Option, Standard bleibt „Immer online“; Toxi selbst kontaktiert dafür keinen Server, das tut die Verteiler-App |
| E10 | **VPN: „OpenVPN for Android“ über dessen Fernsteuer-API ansteuern + Kill-Switch in Toxi**; kein eingebettetes OpenVPN | OpenVPN 2.x und die App „OpenVPN for Android“ sind GPL-2.0-only und damit nicht mit GPL-3.0 kombinierbar. Übernommen sind nur die vier Schnittstellendateien des `remoteExample` (3 × AIDL, `APIVpnProfile.java`, Commit `406ca60e`, byteidentisch): Apache-2.0 laut `remoteExample/LICENSE.remoteExample` und `doc/LICENSE.txt`/`doc/README.txt` des Projekts; die GPL-2.0-Dateien des Beispiels (`MainActivity` usw.) und alles aus `main/` sind nicht übernommen (BUILD_LOG §20) | **umgesetzt** (T4; technische, keine juristische Prüfung) |
| E12 | **Produktvision ohne Vortäuschung** (siehe [PRODUCT_VISION.md](PRODUCT_VISION.md)): keine Konten/Server/2FA/Mehrgeräte-Sync, keine Reaktionen/Bearbeiten/Threads (nicht im Protokoll), lokale Funktionen als „nur auf diesem Gerät“ gekennzeichnet | Tox ist server- und kontolos; eigene Protokollerweiterungen würden andere Clients ausschließen | **entschieden** |
| E13 | **Keine Cloud-KI.** Übersetzung/Transkription höchstens später als optionale On-Device-Module | Nachrichteninhalte dürfen das Gerät nicht verlassen | **entschieden**, Designdokument vor jeder Umsetzung |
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
| T1 | Protokolle aktualisieren; native Abhängigkeiten auf aktuelle Releases (libsodium 1.0.22, Opus 1.6.1, libvpx 1.17.0, protobuf 36.2 + Abseil 20250512.1; c-toxcore 0.2.25 und jvm-toxcore-c waren bereits aktuell); Gradle/AGP/AndroidX, minSdk 24 (E5), compileSdk 37.2 / targetSdk 36, Java 21 | **erledigt** (nicht auf Gerät verifiziert) |
| T2 | Umbenennung in Toxi (Name, `im.toxi.*`, Modul `app/`, Strings aller Sprachen, Store-Texte), neues Icon aus den Entwürfen des Product Owners, 9 wählbare Icon-/Akzentvarianten, dunkles Standard-Theme | **erledigt** (nicht auf Gerät verifiziert) |
| T3 | Nachrichten-DB verschlüsselt (SQLCipher 4.21.0, Schlüssel per Android Keystore eingepackt, Umstellung bestehender Klartext-Datenbanken, Verhalten bei verlorenem Schlüssel); Profil ohne Passwort ebenfalls geschützt | **teilweise**: Datenbank umgesetzt, gebaut und auf der JVM getestet, **nicht auf Gerät verifiziert** (instrumentierte Tests nur kompiliert). „Profil ohne Passwort geschützt“ **offen** – bewusst nicht umgesetzt, braucht zuerst Export/Wiederherstellung (Phase G), siehe BUILD_LOG §17 |
| T4 | IP-Schutz: `.ovpn` + Zugangsdaten an „OpenVPN for Android“ übergeben, Tox startet nur über aktives VPN (Kill-Switch), LAN-Erkennung/IPv6 in diesem Modus aus | **erledigt, nicht auf Gerät verifiziert** (BUILD_LOG §20): Schalter „Tox nur über ein VPN“ (Standard aus) mit jeder VPN-App, auch beim Start nach dem Booten und beim Neustart nach Proxy-Änderung; VPN zählt nur, wenn seine Routen keine öffentliche Adresse vorbeilassen; `.ovpn`-Import mit Prüfung, Übergabe und Verbinden über die AIDL-Schnittstelle (E10), Zugangsdaten bleiben in „OpenVPN for Android“; LAN-Erkennung aus, IPv6 nur für UDP aus. **Nicht gelaufen:** die echte AIDL-Bindung (nur gegen einen Stand-in getestet). Grenze: kurzes Fenster zwischen VPN-Verlust und Pause; das schließt nur Androids „Verbindungen ohne VPN blockieren“, das Toxi nicht abfragen kann |
| T5 | Push-Alternative ohne zentralen Dienst (siehe E9) | **Teil 1 erledigt, nicht auf Gerät verifiziert** (BUILD_LOG §21): Einstellungen → Hintergrund zeigt, ob Akku-Optimierung für Toxi gilt, und öffnet Androids Liste (keine Sonderberechtigung); Toxi liest TRIfAs Paket 181 (Push-URL, geprüft: HTTPS, ≤ 1000 Bytes), fragt im Kontaktprofil mit ganzer URL und Folgen nach Zustimmung (der Chat weist auf ein offenes Angebot hin; abgelehnt oder entfernt bleibt abgelehnt, auch wenn TRIfA die URL bei jeder Verbindung neu schickt, „Wieder fragen“ hebt das auf) und ruft die URL vor Nachricht, Datei oder Anrufversuch an einen Offline-Kontakt auf (POST, fester User-Agent, über Toxis Proxy, über SOCKS5 löst der Proxy den Hostnamen auf, nicht das Gerät; nicht bei pausiertem VPN-Modus, höchstens 1/min). Abweichungen: leeres Paket löscht ohne Rückfrage, kein Anruf-Wartebildschirm. **Nicht gelaufen:** Androids HTTP-, SOCKS- und TLS-Stack, TRIfA als Gegenstelle. **Teil 2 erledigt, nicht auf Gerät verifiziert** (BUILD_LOG §23): Einstellungen → Hintergrund → Erreichbarkeit: „Immer online (Vordergrunddienst)“ (Standard) oder „Aufwecken per UnifiedPush“ (nur mit installierter Verteiler-App, vorher Dialog mit den Folgen); UnifiedPush-Connector 3.3.6 (Apache-2.0) mit Tink für Android; nur https-Adressen werden als Paket 181 an Kontakte geschickt (bei jedem Online-Kommen), beim Ausschalten zurückgenommen (leeres Paket 181); **laut seinen Quellen wertet TRIfA das leere Paket nicht aus und ruft nur Adressen einiger ihm bekannter Push-Server auf**; im Weckmodus läuft der Dienst, solange die App sichtbar ist, bei Anrufen und Dateiübertragungen und etwa 3 Minuten danach bzw. nach einem Push (höchstens ein neues Fenster je 30 s), verweigert Android den Start, kommt eine Benachrichtigung; die exportierten Komponenten des Connectors sind aus, solange der Weckmodus aus ist. **Nicht gelaufen:** echter Verteiler (z. B. ntfy), Start des Vordergrunddienstes aus dem Hintergrund auf Android 12+, TRIfA als Gegenstelle |
| T6 | Metadaten entfernen: Bilder (EXIF/XMP/GPS), Videos (Remux), Office (OOXML/ODF), Avatare; Dateinamen anonymisieren; Tipp-Anzeige abschaltbar; Warnung bei nicht bereinigbaren Formaten | **teilweise** (BUILD_LOG §19, §27): erledigt und getestet sind Bilder (JPEG, PNG, WebP, GIF, verlustfrei), Videos und Audio im MP4-/QuickTime-Format (MP4, MOV, M4A/M4V, 3GP: `udta`/`meta`/`uuid` und unbekannte Kästen, Metadaten- und Timecode-Spuren samt Samples, Zeiten in `mvhd`/`tkhd`/`mdhd`, Samsung-Anhang; an Ort und Stelle durch `free` ersetzt, Bild und Ton Byte für Byte, mit FFmpeg 6.1 gegengeprüft; Untertitel und andere Spuren, verschlüsselte und beschädigte Dateien → Rückfrage), Office (OOXML/ODF: Dokumenteigenschaften und enthaltene Bilder), Dateinamen, Tipp-Anzeige, Rückfrage vor jedem nicht bereinigbaren Format. **Fehlt:** MKV/WebM, HEIC/HEIF/AVIF (bewusst Rückfrage, §27), PDF; Avatare entfallen, solange Toxi kein eigenes Profilbild sendet; kein Lauf auf einem Gerät, keine Dateien echter Handys/Kameras |
| T7 | Wallet-Design (siehe E11) | **Design liegt vor** ([WALLET_DESIGN.md](WALLET_DESIGN.md)), **Umsetzung offen**; vorher Entscheidungen des Product Owners (dort §12) und rechtliche Prüfung |
| T8 | Copyright/Lizenz: REUSE-konform, NOTICE, Lizenzseite in der App | **erledigt** (BUILD_LOG §18; technische, keine juristische Prüfung; nicht auf Gerät verifiziert). Offen für den Product Owner: Herkunft und Lizenz der Marken-/Maskottchen-Grafik, öffentliche Quelltext-Adresse |

### Phase C – Neues GUI (Designsprache „Neon Noir“, siehe PRODUCT_VISION.md)
Reihenfolge: T1 → C1 → C2 → T3 → C3 → C4, danach T6/T4/T5/T8 und Phase D. T3 steht vor C3/C4, weil diese
Schritte das DB-Schema ändern; C1/C2 berühren die DB nicht.

| Schritt | Inhalt | Stand |
|---|---|---|
| C1 | Designsystem in Code: Compose + Material 3, Tokens (Farbe aus `ToxiVariant`, Schrift (OFL, mitgeliefert), Abstände, Formen, Bewegung, Haptik), Bausteine (Knöpfe, Eingaben, Karten, Avatare, Blasen, Dialoge, Sheets, leere/Lade-/Fehlerzustände); gerenderte Tests hell/dunkel | **Grundstock erledigt** (Tokens, Schriften, Knöpfe, Felder, Avatar, Blasen, Zeilen, leerer/Lade-Zustand; gerendert getestet). Seit BUILD_LOG §15 auch Dialog, Sheet, Snackbar, Haptik, Icons, Maskottchen und die Farben nach den Boards des Product Owners (**erledigt**, gerendert getestet; nicht auf einem Gerät) |
| C2 | Splash (SplashScreen-API), Onboarding, Profil erstellen/importieren/entsperren, Navigation (Chats, Kontakte, Anrufe, Einstellungen; NavigationRail auf Tablets) | **teilweise**: Profil erstellen/importieren (BUILD_LOG §14) und Entsperren als Bildschirm (§16) in Compose. Startbildschirm mit der SplashScreen-API (BUILD_LOG §22): dunkle Neon-Noir-Fläche, ab Android 12 das Symbol der gewählten Variante, davor (Android 7–11) das einfarbige Zeichen; bleibt nur, solange über die Datenbank noch entschieden wird; ab Android 13 hell/dunkel nach Einstellung (**gebaut, mit Robolectric getestet; nicht auf einem Gerät**). Offen: Navigation (Leiste unten statt Seitenleiste ist eine offene Frage an den Product Owner); Onboarding als eigene Seiten (PRODUCT_VISION 3.5) gibt es nicht, nur die Einleitung auf „Profil erstellen“ (§14) |
| C3 | Startseite/Chatliste: Suche, Filter, Anheften, Favoriten, Stumm, Schnellaktionen, Ungelesen-Zähler (DB-Migration) | **erledigt** (BUILD_LOG §29): Startseite in Compose (§16); seit §29 für Kontakte Ungelesen-Zähler (Leseposition, bleibt beim Löschen richtig), Vorschau der letzten Nachricht (eigene, Aktionen, Dateien), Stumm je Kontakt (nicht für Anrufe und Anfragen); Anheften von Kontakten und Gruppen; Suche (Namen, Statustexte, Schlüsselanfang, keine Nachrichten) und Filter Alle/Ungelesen/Kontakte/Gruppen; Schnellaktionen per Langdruck und als Bedienhilfen-Aktionen (Gelesen, Anheften, Stumm); Migration 9 → 10. Favoriten = Anheften. Gebaut, auf der JVM getestet (Robolectric mit Screenshots, Stumm mit echtem toxcore). **Nicht verifiziert:** Gerät/Emulator, TalkBack, Migration 9 → 10 auf SQLCipher am Gerät (nur kompiliert). Offen: keine Wischgesten, keine Suche in Nachrichten, Stumm nicht im Kontaktprofil |
| C4 | Chat: Paging, Blasen mit Gruppierung und Datumstrennern, ehrlicher Status (wartend/gesendet/gelesen), Antworten als `>`-Zitat, Weiterleiten, Kopieren, „Für mich löschen“, Markieren, Suche, Sprachnachrichten, Anhang-Sheet. Keine Reaktionen/Bearbeiten (E12) | **teilweise**: Chat und Anruf mit allen bisherigen Funktionen in Compose, Datumstrenner, Gruppierung (§16). Offen: Paging, Zitat, Weiterleiten, Suche, Sprachnachrichten |
| C5 | Kontaktprofil mit Verifizierung (QR/Fingerabdruck), eigenes Profil, Einstellungen neu gegliedert (Darstellung, Datenschutz & Sicherheit, Netzwerk/VPN, Benachrichtigungen, Speicher, Über/Lizenzen), App-Sperre | **teilweise**: beide Profile, Kontakt hinzufügen, Freundschaftsanfrage und Einstellungen in Compose (§16). Lizenzen-Seite seit §18. Offen: Verifizierung, App-Sperre |

### Phase D – Gruppen (zentrale Priorität)
NGC-Gruppen von toxcore (≥ 0.2.17), nur über die öffentliche API in `tox.h`. Design: [GROUPS_DESIGN.md](GROUPS_DESIGN.md).
Keine Gruppendateiübertragung (Protokoll).

| Schritt | Inhalt | Stand |
|---|---|---|
| D1 | Domain-Modell + DB (Gruppe, Mitglied, Rolle, Gruppennachricht inkl. Privatnachricht, Einladung; Migration 6 → 7), Tox-Anbindung (Gruppenaufrufe und -Events), `GroupManager` hält die DB mit toxcore im Gleichklang, Abgleich beim Start per Chat-ID; Gruppen im Profil (`experimental_groups_persistence`) | **erledigt, ohne Oberfläche** (BUILD_LOG §24): gebaut, auf der JVM getestet, auch mit zwei echten toxcore-Instanzen auf dem Rechner. **Nicht verifiziert:** Gerät/Emulator, ein anderer Client als Gegenstelle, Profile mit Gruppen aus anderen toxcore-Versionen; die instrumentierten Migrationstests sind nur kompiliert |
| D2 | Erstellen (Name, Privacy, Passwort), Beitreten per Chat-ID, Einladung an Freunde annehmen/senden | **erledigt** (BUILD_LOG §25): Gruppen und Einladungen in der Chatliste, Anlegen mit Passwort als Gründer, Beitreten per Chat-ID mit Prüfung, Annehmen/Ablehnen, Einladen nur an Freunde online, eigener Name, Verlassen mit Rückfrage; ehrliche Erklärung von öffentlich/privat/Passwort. Gebaut, auf der JVM getestet (Robolectric mit Screenshots, zwei echte toxcore-Instanzen). **Nicht verifiziert:** Gerät/Emulator, anderer Client als Gegenstelle, DHT im Internet |
| D3 | Gruppenchat (Nachrichten, Privatnachrichten, `@`-Erwähnungen lokal hervorgehoben, Ungelesen, Stumm) | **erledigt** (BUILD_LOG §25): Nachrichten und Aktionen (geteilt an der toxcore-Grenze), Privatnachrichten auf beiden Seiten gekennzeichnet, Mitgliederliste nur lesend, `@`-Erwähnungen lokal, Ungelesen und Stumm (Migration 7 → 8), Benachrichtigungen, Senden nur verbunden (nichts wird eingereiht). Kein Entwurf je Gruppe. **Nicht verifiziert:** Gerät/Emulator (auch die Benachrichtigungen), Migration auf SQLCipher am Gerät (nur kompiliert), anderer Client |
| D4 | Verwaltung nach echter Rolle (Founder/Moderator/User/Observer): Topic, Topic-Lock, Voice-State, Peer-Limit, Rollen setzen, Kick, Ignorieren – UI zeigt nur erlaubte Aktionen | **erledigt** (Domäne BUILD_LOG §26, Oberfläche §28): In den Gruppeninfos sieht jeder die Einstellungen; Bedienelemente nur, wo toxcore sie der eigenen Rolle erlaubt (`GroupCapabilities`/`GroupPeerCapabilities`) – Topic nach Rolle und Topic-Lock, Topic-Lock, Voice-State, Privacy, Passwort (setzen/ändern/entfernen, höchstens 32 Byte, „verschlüsselt nichts“) und Peer-Limit für den Gründer, solange die Gruppe nicht getrennt ist. Je Mitglied nur, was die Rolle erlaubt: Privatnachricht, Moderator/Mitglied/Beobachter, Entfernen (mit Rückfrage: kein Bann), Ignorieren. Rückfragen bei „öffentlich machen“ (DHT mit Chat-ID und IP-Adressen), Passwort entfernen, Trennen. Ignorieren dauerhaft gespeichert (Migration 8 → 9), nach Wiederverbinden und Neustart neu gesetzt. Gebaut, auf der JVM getestet (Robolectric mit Screenshots, bis zu drei echte toxcore-Instanzen). **Nicht verifiziert:** Gerät/Emulator, Migration 8 → 9 am Gerät (nur kompiliert), anderer Client als Gegenstelle, DHT im Internet |
| D5 | lokaler Gruppenavatar (als „nur auf diesem Gerät“ gekennzeichnet) | **offen** |

### Phase E – Kontakte & Dateien
QR-Scan, Blockieren (lokal), Favoriten, lokale Kontaktgruppen; Dateiübertragung: gepufferter Schreibpfad
(nach Messung), Download-Übersicht, Speicherort via SAF, Galerie pro Chat, Resume soweit toxcore (file_id)
erlaubt. Metadaten-Entfernung siehe T6.

### Phase F – Audio/Video & Hintergrund
Anrufverlauf, Audio-Routing, Video (CameraX → I420 → `videoSendFrame`), `NetworkCallback` für sofortigen
Re-Bootstrap, per-Chat-Benachrichtigungskanäle, Ruhezeiten. Akkuoptimierungs-Hinweis und Push siehe T5.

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
