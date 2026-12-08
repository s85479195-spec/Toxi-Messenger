<!--
SPDX-FileCopyrightText: 2026 Toxi contributors

SPDX-License-Identifier: GPL-3.0-only
-->

# Toxi – Produktvision und Machbarkeitsabgleich

Stand: 2026-12-06. Grundlage: das Vision-Dokument des Product Owners („TOXI must become the most beautiful,
intuitive, powerful, and enjoyable messaging app in the world“). Dieses Dokument hält fest, **wie** jede
Anforderung in Toxi umgesetzt wird – oder warum nicht. Es ergänzt [ROADMAP.md](ROADMAP.md).

## 1. Leitplanken, die weiter gelten

Die Vision erweitert den Auftrag, hebt aber die verbindlichen Regeln nicht auf:

- **Tox-kompatibel.** Toxi bleibt ein Tox-Client. Keine Protokolländerung, keine proprietären Erweiterungen, die
  andere Tox-Clients ausschließen.
- **Dezentral.** Tox hat keine Server und keine Konten. Toxi bekommt deshalb kein Backend, keine Registrierung
  per Telefonnummer/E-Mail und keine Cloud-Abhängigkeit.
- **Nichts vortäuschen.** Jede sichtbare Funktion funktioniert wirklich. Was nur auf dem eigenen Gerät wirkt
  (z. B. „Für mich löschen“), wird in der Oberfläche genau so benannt. Die Vision fordert das selbst: „No placeholder
  functionality disguised as finished features“, „Never claim that a feature is encrypted or secure unless the
  underlying implementation actually guarantees it“.
- **Privatsphäre zuerst.** Keine Telemetrie, keine Inhalte an Dritte. Daraus folgt: keine Cloud-KI.

## 2. Designsprache „Neon Noir“

Abgeleitet aus den Icon-Entwürfen (Papiertüten-Glitch auf Schwarz, neun Neonfarben):

| Element | Festlegung |
|---|---|
| Fläche | Schwarz und fast schwarz als Leinwand (dunkel ist Standard), heller Modus gleichwertig gepflegt |
| Farbe | **eine** Akzentfarbe zur Zeit (wählbar, 9 Varianten); bei Tag abgedunkelt auf ≥ 4,5:1 Kontrast (umgesetzt in T2) |
| Verläufe | sparsam: nur Akzent → Zweitfarbe der Variante (z. B. Cyan → Magenta), nur an Marken-Momenten (Splash, Onboarding, Anruf, leere Zustände) |
| Glitch-Motiv | nur an Marken-Momenten, nie in Bedienelementen; respektiert „Animationen reduzieren“ |
| Schrift | eine Open-Source-Familie (SIL OFL), mitgeliefert statt nachgeladen (kein Netzabruf, kein Google-Dienst) |
| Raster | 4-dp-Raster, Abstände 4/8/12/16/24/32/48 |
| Formen | Radien 8 (klein), 16 (Karten, Blasen), 28 (Sheets), voll rund (Avatare, FAB) |
| Bewegung | kurze, physikbasierte Übergänge (150–300 ms), gemeinsame Elemente zwischen Liste und Chat; Haptik bei Senden, Langdruck, Anrufannahme |
| Barrierefreiheit | Kontrast ≥ 4,5:1, Touch-Ziele ≥ 48 dp, TalkBack-Beschriftungen, Schriftgröße bis 200 %, „Animationen reduzieren“ |

Technische Umsetzung: Material 3 mit eigenen Toxi-Tokens, neue und überarbeitete Screens in Jetpack Compose,
Screen für Screen (Roadmap E2/E12). Jeder Screen wird mit JVM-Tests (Robolectric) geprüft und gerendert.

## 3. Abgleich der Anforderungen

Legende: **vorhanden** – funktioniert heute · **geplant** – mit Tox-Standardmitteln umsetzbar, kompatibel zu
anderen Clients · **lokal** – wirkt nur auf diesem Gerät und wird so gekennzeichnet · **nein** – nicht ehrlich
umsetzbar, mit Begründung.

### 3.1 Nachrichten (Vision Abschnitt 3)

| Anforderung | Umsetzung in Toxi | Status |
|---|---|---|
| Einzelchats, Echtzeit, Lesebestätigungen, Tippen-Anzeige, Online-Status | Tox-Standard | vorhanden (Oberfläche wird neu gestaltet) |
| Gruppenchats | Tox-NGC-Gruppen (Rollen Gründer/Moderator/Nutzer/Beobachter) | geplant (Phase D) |
| Bilder, Videos, Dateien | Tox-Dateiübertragung; Metadaten werden entfernt (T6) | vorhanden, wird ausgebaut |
| Sprachnachrichten | Aufnahme als Opus-Datei, Versand als normale Datei: andere Clients erhalten eine abspielbare Audiodatei | geplant |
| Audio-/Videoanrufe | ToxAV; Audio vorhanden, Video (CameraX → ToxAV) | Audio vorhanden, Video geplant (Phase F) |
| Antworten | Zitat als Textzeile mit „>“, wie andere Tox-Clients es anzeigen; Toxi stellt es als Zitatblase dar | geplant |
| Threads | kein Protokollkonzept | nein |
| Reaktionen | kein Protokollkonzept; eine eigene Erweiterung sähen andere Clients nicht oder als Datenmüll | nein (wieder prüfen, falls ein clientübergreifender Standard entsteht) |
| Bearbeiten | kein Protokollkonzept, gesendete Nachrichten sind beim Empfänger nicht änderbar | nein |
| Löschen | nur die eigene Kopie | lokal („Für mich löschen“) |
| Weiterleiten | Inhalt wird als neue Nachricht/Datei gesendet | geplant |
| Nachrichtensuche | Volltextsuche in der lokalen (verschlüsselten, T3) Datenbank | geplant |
| Angeheftete und markierte Nachrichten | lokale Markierung | lokal |
| Verschwindende Nachrichten | nur eigene Kopie nach Ablauf löschen; beim Gegenüber nicht erzwingbar | lokal, mit klarem Hinweis |
| Entwürfe | pro Chat | vorhanden |
| Eigene Chat-Hintergründe | lokale Einstellung | lokal |
| Link-Vorschauen | Abruf der Seite verrät der Gegenseite die IP → nie automatisch, nur auf Tippen (und über VPN, T4) | geplant, aus als Standard |

### 3.2 Startbildschirm (Abschnitt 4)

Chatliste mit Avataren, Online-Punkt, Vorschau, Ungelesen-Zähler, Suche, angehefteten Chats, Favoriten,
Filtern (Ungelesen/Favoriten/Gruppen) und Schnellaktionen (Wischen/Langdruck: Anheften, Stumm, Gelesen, Löschen
für mich) – alles lokal. **Umgesetzt** in Phase C3 (BUILD_LOG §29): Vorschau, Zähler, Suche (ohne
Nachrichteninhalte), Anheften, Filter Alle/Ungelesen/Kontakte/Gruppen, Schnellaktionen per Langdruck (Gelesen,
Anheften, Stumm; Kontakt löschen wie bisher). Favoriten sind das Anheften; Wischgesten gibt es nicht.

### 3.3 Erweiterte Funktionen (Abschnitt 5)

| Anforderung | Umsetzung | Status |
|---|---|---|
| Themes, Personalisierung | 9 Akzentfarben + App-Symbol, hell/dunkel | vorhanden (T2), wird ausgebaut |
| Communities | öffentliche NGC-Gruppen | geplant (Phase D) |
| Kanäle | NGC-Gruppe, in der Mitglieder Beobachter sind (nur Moderatoren schreiben) | geplant (Phase D) |
| Gruppenverwaltung | nach **echter** NGC-Rolle; die Oberfläche zeigt nur erlaubte Aktionen | geplant (Phase D) |
| Datenschutz-Einstellungen | Tippen-Anzeige, Lesebestätigungen, Online-Status, Bildschirmsperre, Screenshots, VPN-Pflicht | teils vorhanden, geplant |
| Synchronisation mehrerer Geräte | Tox bindet eine Identität an ein Gerät; eine Synchronisation bräuchte einen Server oder eine Protokollerweiterung | nein |
| KI-Assistent, Smart Replies, KI-Suche | Cloud-KI würde Nachrichteninhalte an Dritte geben | nein |
| Übersetzung, Sprach-Transkription | nur **auf dem Gerät** und nur auf Wunsch: offene Modelle (z. B. Firefox Translations/Bergamot, whisper.cpp) als optionaler Download | später, zuerst Designdokument |

### 3.4 Sicherheit (Abschnitt 6)

| Anforderung | Umsetzung | Status |
|---|---|---|
| Ende-zu-Ende-Verschlüsselung | Tox verschlüsselt jede Verbindung Ende zu Ende (NaCl/libsodium); keine eigene Krypto | vorhanden |
| Lokale Verschlüsselung | Profil per Passwort (toxencryptsave), Nachrichten-DB mit SQLCipher + Android Keystore | Profil vorhanden, DB: T3 |
| Anmeldung / Konto-Schutz | „Profil entsperren“ mit Passwort; App-Sperre per Gerätesperre/Biometrie | Passwort vorhanden, App-Sperre geplant |
| Zwei-Faktor-Authentifizierung | es gibt keinen Server, an dem man sich anmeldet | nein |
| Sitzungsverwaltung | keine Server-Sitzungen | nein |
| Kontakt-Verifizierung | Tox-ID/Schlüssel per QR-Code oder Vergleich des Fingerabdrucks prüfen und als „verifiziert“ markieren | geplant |
| Blockieren | Freund entfernen und künftige Anfragen dieses Schlüssels verwerfen | lokal, geplant |
| Melden | keine zentrale Stelle, die Meldungen bearbeiten könnte | nein |
| Transparente Berechtigungen | Berechtigung erst bei Bedarf, mit Erklärung | geplant (Überarbeitung) |
| Sichere Medien | Metadaten entfernen (T6), Dateien in App-Speicher, verschlüsselte DB | T6/T3 |

### 3.5 Screens (Abschnitt 7)

| Screen der Vision | Entsprechung in Toxi |
|---|---|
| Splash | SplashScreen-API mit Logo der gewählten Variante |
| Welcome, Onboarding | 3 kurze Seiten: Was ist Tox (keine Nummer, kein Server) → Identität erstellen oder importieren → Schutz (Passwort, App-Sperre) |
| Registrierung | „Profil erstellen“ (Name, optional Avatar, optional Passwort) |
| Login | „Profil entsperren“ (Passwort) |
| Verifizierung | Kontakt-Verifizierung per QR/Fingerabdruck (nicht per SMS) |
| Profil-Setup, Startseite, Chatliste, Einzel-/Gruppenchat, Neue Unterhaltung, Kontakte finden (QR, Tox-ID, Einladungslink `tox:`), Profile, Anrufe, Mediengalerie, Benachrichtigungen, Suche, Communities, Einstellungen, Datenschutz & Sicherheit, Design anpassen, Profilverwaltung (Export/Backup) | umsetzbar, siehe Phasen |
| KI-Assistent | entfällt (siehe 3.3) |

## 4. Reihenfolge

1. **T1** Grundlage aktualisieren: minSdk 24, compileSdk 37.2 / targetSdk 36, Java 21, aktuelle AndroidX/Material.
2. **C1** Designsystem in Code: Compose + Material 3, Tokens (Farbe, Schrift, Abstände, Formen, Bewegung) und
   Bausteine (Knöpfe, Eingaben, Karten, Avatare, Blasen, Dialoge, Sheets, leere Zustände) – mit gerenderten
   Tests in hell/dunkel.
3. **C2** Splash + Onboarding + Profil erstellen/entsperren.
4. **T3** Nachrichten-DB verschlüsseln – vor den neuen Nachrichtenfunktionen, damit deren Schema-Änderungen
   bereits auf der verschlüsselten DB laufen.
5. **C3** Startseite/Chatliste, **C4** Chat (Antworten, Weiterleiten, Suche, Sprachnachrichten, Markieren).
6. **T6** Metadaten, **T4** VPN, **T5** Push-Alternative, **T8** Lizenzen (inkl. Schrift-Lizenz).
7. **Phase D** Gruppen/Communities/Kanäle, **Phase E/F** Kontakte, Dateien, Video, **T7** Wallet-Design.

Jeder Schritt endet gebaut, getestet und dokumentiert. Was ohne Gerät nicht prüfbar ist (Haptik, echte
Animationen, Launcher-Verhalten, Anrufe), wird ausdrücklich als „nicht auf Gerät verifiziert“ geführt.
