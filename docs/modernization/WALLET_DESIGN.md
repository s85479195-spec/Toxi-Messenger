<!--
SPDX-FileCopyrightText: 2026 Toxi contributors
SPDX-License-Identifier: GPL-3.0-only
-->

# Toxi – Wallet-Design (T7)

Stand: 2026-12-07. **Nur Design, kein Code.** Dieses Dokument beschreibt, wie eine Wallet in Toxi aussehen
könnte, was sie ausdrücklich nicht ist und was der Product Owner entscheiden muss, bevor eine Zeile geschrieben
wird. Grundlage ist Leitentscheidung E11 der [ROADMAP](ROADMAP.md): eigene Phase nach dem Messenger-Kern,
nicht-verwahrend, Monero zuerst, kein Mixing-Dienst.

Wie die Angaben belegt sind:

- **[geprüft]**: am 2026-12-07 an der Quelle nachgelesen (Lizenzdatei, README, Spezifikation im jeweiligen
  Repository).
- **[nicht geprüft]**: aus allgemeinem Wissen, hier nicht nachgelesen; vor einer Umsetzung zu belegen.

Rechtliche Aussagen in diesem Dokument sind **Hinweise auf Risiken, keine Rechtsberatung**; sie stammen von
keinem Juristen.

## 1. Ziel und Nicht-Ziele

**Ziel:** Ein Nutzer kann in Toxi eine eigene Monero-Wallet (später zusätzlich Bitcoin) führen: empfangen, senden,
Kontostand und Verlauf sehen, und einem Kontakt im Chat eine Zahlungsaufforderung schicken. Die Schlüssel liegen
nur auf dem Gerät des Nutzers.

**Ausdrückliche Nicht-Ziele** (sie werden nicht „später vielleicht“ gebaut, sondern sind ausgeschlossen):

| Nicht-Ziel | Grund |
|---|---|
| Verwahrung (Custody): Toxi oder ein Server hält Schlüssel oder Guthaben | Projektregel „kein zentraler Dienst“; Verwahrung ist in vielen Rechtsordnungen erlaubnispflichtig |
| Mixer, Tumbler, CoinJoin-Koordinator, „Anonymisierungsdienst“ | würde Toxi bzw. den Betreiber zum Geldübermittler machen; Sanktions- und Strafbarkeitsrisiko |
| Tausch (Exchange, Swap), Kauf/Verkauf gegen Fiat, eingebettete Drittanbieter-Swaps | Erlaubnispflicht, KYC, zentraler Dienst; widerspricht „kein Tracking“ |
| „Alle Coins“, Token, NFTs, Smart Contracts | jede Währung ist eigener sicherheitskritischer Code; seriös prüfbar sind höchstens zwei |
| Zahlungen als Tox-Protokollerweiterung (eigene Pakettypen, automatische Zahlungen, „Bezahlen-Knopf“, der ohne Zutun des Empfängers Adressen abruft) | Projektregel „keine proprietären Erweiterungen“; andere Tox-Clients müssen alles lesen können |
| Kurse, Portfolio-Wert in Fiat, Preisalarme | bräuchte einen Kursdienst (zentral, verrät Interesse); Toxi zeigt Beträge nur in XMR/BTC |
| Cloud-Backup des Seeds, Seed per Chat verschicken, Seed im Screenshot | der Seed verlässt das Gerät nur über die Augen des Nutzers |
| Lightning, Hardware-Wallets, Multisig, Händlerfunktionen | spätere, eigene Entscheidung; nicht Teil dieses Designs |

## 2. Bedrohungsmodell

Was geschützt wird: der **Seed** (wer ihn hat, hat das Geld), die **Zuordnung Wallet ↔ Tox-Identität ↔ IP-Adresse**
und die **Zahlungshistorie**.

| Angreifer | Was er kann | Gegenmaßnahme im Design | Was bleibt |
|---|---|---|---|
| Dieb mit gesperrtem Gerät | Speicher auslesen, soweit die Geräteverschlüsselung es zulässt | Seed nur verschlüsselt gespeichert, Schlüssel im Android Keystore, an Gerätesperre gebunden (§3) | Geräte ohne sichere Hardware; schwache Geräte-PIN |
| Jemand mit entsperrtem Gerät in der Hand | App öffnen | eigene Wallet-Sperre (Passphrase oder Biometrie) vor Anzeige des Seeds und vor jedem Senden; Bestätigungsbildschirm mit Adresse und Betrag | wer Gerät **und** Sperre kennt, kann senden |
| Schadsoftware auf dem Gerät (Root, bösartige Tastatur, Bildschirmaufzeichnung, Zwischenablage-Leser) | Seed bei Anzeige/Eingabe abgreifen, Adresse in der Zwischenablage austauschen | `FLAG_SECURE` auf allen Wallet-Bildschirmen, Seed nie in die Zwischenablage, eingefügte Adressen werden vollständig angezeigt und müssen bestätigt werden | **nicht lösbar**: Ein kompromittiertes Gerät kompromittiert die Wallet. Das sagt die App vor dem Anlegen |
| Remote-Node-Betreiber | siehe §5: IP-Adresse, Zeitpunkte, bei Monero keine Beträge/Adressen, bei Bitcoin (Electrum/Esplora) die Adressen | eigener Node als empfohlene Einstellung, sonst Tor/VPN; ehrliche Anzeige, was der Node sieht | Zeitkorrelation; böswilliger Node kann Daten vorenthalten oder falsche Gebühren melden |
| Netzbeobachter (WLAN, Provider) | sehen, dass das Gerät mit einem Node spricht | TLS zum Node bzw. Tor/VPN (T4) | Verkehrsanalyse |
| Chat-Kontakt | schickt eine falsche oder manipulierte Zahlungs-URI; gibt sich als jemand anderes aus | URI wird nie automatisch ausgeführt; Empfängeradresse und Betrag werden vor dem Senden angezeigt; Hinweis, wenn der Kontakt nicht verifiziert ist (C5) | Sozialbetrug („schick mir Geld“) kann Software nicht verhindern |
| Wer den Chatverlauf liest (Gerät des Kontakts, unverschlüsselte Sicherung) | sieht die verschickten Adressen und verknüpft sie mit der Tox-ID | Monero: je Anfrage eine neue Unteradresse; Bitcoin: je Anfrage eine neue Adresse; Hinweis im Dialog | bei Bitcoin ist jede Adresse öffentlich nachverfolgbar |
| Fehler in Toxi selbst | falscher Betrag, falsche Adresse, verlorener Seed | so wenig eigener Wallet-Code wie möglich (§4), Tests auf Stagenet/Testnet (§9), externes Audit vor Freigabe | Restrisiko; steht in der App |
| Lieferkette (manipulierte Bibliothek, manipulierter Build) | Schlüssel abgreifen | gepinnte Commits und Prüfsummen wie bei `scripts/native/versions.env`, Bau aus Quellen, reproduzierbarer Build (Phase H) | Vertrauen in die Upstream-Projekte |

Außerhalb des Modells: staatliche Akteure mit Zugriff auf Baseband oder Secure Element; Analyse der Blockchain
selbst (bei Bitcoin grundsätzlich möglich, bei Monero erschwert, aber nicht ausgeschlossen).

## 3. Schlüssel: Erzeugung, Speicherung, Sicherung

**Keine eigene Kryptografie.** Seed-Erzeugung, Ableitung, Signaturen und Adressformate kommen ausschließlich aus
der gewählten Wallet-Bibliothek; Toxi ruft sie auf. Für die Speicherung werden nur Android-Plattformfunktionen in
ihrer Standardkonstruktion benutzt.

1. **Erzeugung.** Die Bibliothek erzeugt den Seed aus dem Zufallsgenerator des Systems. Monero: 25-Wörter-Seed der
   Referenz-Wallet oder Polyseed (16 Wörter, enthält das Erstellungsdatum; Monero führt `polyseed` als Submodul
   **[geprüft]**; welche Variante, ist eine offene Entscheidung, §12). Bitcoin: BIP39 (MIT-lizenzierte
   Spezifikation **[geprüft]**) mit BIP84-Ableitung (native SegWit) **[nicht geprüft]**.
2. **Speicherung auf dem Gerät.** Die Wallet-Datei der Bibliothek ist mit einem zufälligen Wallet-Passwort
   verschlüsselt (Funktion der Bibliothek). Dieses Passwort wird mit einem AES-256-GCM-Schlüssel aus dem
   **Android Keystore** umhüllt (nicht exportierbar, wenn vorhanden StrongBox, sonst TEE; Nutzung an eine
   Nutzer-Authentifizierung gebunden). Das ist dieselbe Konstruktion, die T3 für den Datenbankschlüssel einführt;
   die Wallet bekommt einen **eigenen** Keystore-Schlüssel mit strengeren Bedingungen (Authentifizierung pro
   Nutzung statt pro Entsperren).
   - Nicht im Keystore selbst: Der Keystore kann weder Ed25519/Monero-Schlüssel noch secp256k1 so verwalten, dass
     die Wallet-Bibliotheken damit arbeiten könnten **[nicht geprüft für aktuelle Android-Versionen]**. Der Seed
     liegt beim Signieren deshalb kurz im Speicher des Prozesses.
   - Folge einer Keystore-Bindung: Nach Zurücksetzen der Gerätesperre oder auf einem neuen Gerät ist die
     Wallet-Datei nicht mehr lesbar. **Die Wiederherstellung läuft immer über die Wörter.**
3. **Sicherung.** Einmal beim Anlegen: Wörter anzeigen (`FLAG_SECURE`, kein Kopieren, kein Teilen), Abfrage
   einiger Wörter zur Kontrolle, deutlicher Text: „Wer diese Wörter hat, hat dein Geld. Toxi kann sie nicht
   wiederherstellen.“ Später nur nach erneuter Authentifizierung einsehbar.
   - **Nicht** in Toxis Profil-Export, nicht in ein künftiges verschlüsseltes Backup (Phase G), nicht in
     Android-Auto-Backup (`allowBackup` bleibt aus bzw. die Wallet-Dateien sind ausgeschlossen). Ob das
     verschlüsselte Backup der Phase G die Wallet optional einschließen darf, ist offen (§12).
   - Bei Monero zusätzlich die **Wiederherstellungshöhe** (Blockhöhe/Datum), sonst dauert die Wiederherstellung
     sehr lange; Polyseed bringt sie mit.
4. **Löschen.** „Wallet von diesem Gerät entfernen“ löscht Datei und Keystore-Schlüssel und sagt vorher, dass das
   Geld nur mit den Wörtern erreichbar bleibt.
5. **Nur-Lese-Wallet** (View-Key bei Monero, xpub bei Bitcoin) ist möglich, aber kein Bestandteil der ersten Phase.

## 4. Bibliotheken

Auswahlregeln: gepflegtes Upstream-Projekt, von bestehenden Wallets im Einsatz, Lizenz mit GPL-3.0-only
vereinbar, aus Quellen baubar mit gepinnten Commits, kein Dienst des Anbieters im Pfad.

### 4.1 Monero

| Kandidat | Was es ist | Lizenz | Mit GPL-3.0-only vereinbar? | Einschätzung |
|---|---|---|---|---|
| `monero-project/monero`, `wallet2` / `wallet_api` (C++) | die Referenz-Wallet; alles, was eine Wallet braucht | BSD-3-Clause, Copyright The Monero Project; Teile The Cryptonote developers, Teile Boolberry unter MIT **[geprüft: LICENSE]** | ja (BSD-3-Clause und MIT sind GPL-verträglich) | **Kandidat der Wahl.** Einzige vollständig geprüfte Implementierung |
| Monerujo (`m2049r/xmrwallet`) | Android-Wallet, bindet `wallet2` über eigenes JNI an | Apache-2.0 **[geprüft: LICENSE]**; dass es `wallet2` per JNI nutzt **[nicht geprüft]** | ja (Apache-2.0 → GPL-3.0 ist verträglich) | JNI-Schicht als Vorlage oder Übernahme denkbar; Umfang und Zustand vor einer Entscheidung prüfen |
| `monero_c` (MrCyjaneK) | C-Schnittstelle um `wallet2_api`, von Flutter-Wallets genutzt | LGPL-3.0 **[geprüft: LICENSE]**; Nutzung durch Cake Wallet **[nicht geprüft]** | ja | Alternative zur eigenen JNI-Schicht; zusätzliche Abhängigkeit von einem kleinen Projekt |
| Cake Wallet | Android/iOS-Wallet | MIT, Copyright Cake Labs LLC **[geprüft: LICENSE.md]** | ja | nur als Referenz; enthält Tausch-Anbindungen, die Toxi nicht will |
| `monero-java` (woodser) | Java-Bindings, u. a. über `monero-wallet-rpc` oder eine native Bibliothek | MIT **[geprüft: README]** | ja | für Android nicht vorgesehen **[nicht geprüft]**; eher für Tests auf dem Build-Rechner interessant |
| Light-Wallet-Server (MyMonero-Protokoll, `monero-lws`) | Server scannt mit dem View-Key | **[nicht geprüft]** | – | **abgelehnt** als Standard: Der Server kennt mit dem View-Key alle Eingänge. Höchstens mit eigenem Server des Nutzers |

Was `wallet2` mitbringt und mitgebaut werden muss (aus `CMakeLists.txt` und `.gitmodules` von Monero
**[geprüft]**; Lizenzen der einzelnen Abhängigkeiten **[nicht geprüft]**, vor Umsetzung je Version zu belegen):
Boost, OpenSSL (Monero verlangt ≥ 1.1.1), libsodium (ist in Toxi schon vorhanden), libunbound, optional
ZeroMQ und HIDAPI, dazu die Submodule rapidjson, RandomX, supercop, mx25519, polyseed, utf8proc.

Lizenz-Fallstricke:

- **OpenSSL:** Erst ab Version 3.0 unter Apache-2.0; 1.1.1 steht unter der alten OpenSSL/SSLeay-Lizenz, die als
  nicht GPL-verträglich gilt **[nicht geprüft, verbreitete Einschätzung]**. Also OpenSSL ≥ 3.0 pinnen.
- **BSD-3-Clause:** Der Binärvertrieb muss Urheberzeile, Bedingungen und Haftungsausschluss mitliefern. Der
  Mechanismus dafür existiert seit T8 (`components.json`, `third_party/notices/`, Lizenzseite): Jede neue
  Komponente braucht dort einen Eintrag, sonst schlägt der Build fehl.
- **Größe:** `wallet2` mit Abhängigkeiten vergrößert das APK je ABI um mehrere MB **[nicht gemessen]**. Messen,
  bevor entschieden wird, ob die Wallet im Haupt-APK liegt.

### 4.2 Bitcoin

| Kandidat | Was es ist | Lizenz | Mit GPL-3.0-only vereinbar? | Einschätzung |
|---|---|---|---|---|
| BDK (`bitcoindevkit`, Rust; `bdk-android` über `bdk-ffi`) | Wallet-Bibliothek auf Deskriptor-Basis, Anbindung an Electrum/Esplora | „MIT OR Apache-2.0“ **[geprüft: LICENSE, Cargo.toml von bdk_wallet, README von bdk-ffi]** | ja | **Kandidat der Wahl**, mit zwei belegten Haken: `bdk-android` unterstützt laut eigenem README **keine 32-Bit-Architekturen** und braucht JNA zur Laufzeit **[geprüft]**. Toxi liefert heute `armeabi-v7a` und `x86` aus; JNA ist „LGPL-2.1-or-later OR Apache-2.0“ **[nicht geprüft]** |
| bitcoinj | Java-Bibliothek mit eigenem SPV-Client | Apache-2.0 **[geprüft: COPYING]** | ja | reines Java, läuft auf allen ABIs. SPV über Bloom-Filter verrät Adressen an die Peers; Stand der Taproot-Unterstützung **[nicht geprüft]** |
| Bitcoin Core als Bibliothek | – | MIT **[nicht geprüft]** | ja | kein Wallet-API für Android; nicht geeignet |

Folge für die Planung: Bitcoin entweder nur auf 64-Bit-Geräten anbieten (und das in der App sagen) oder bitcoinj
nehmen. Das ist eine Entscheidung für den Product Owner (§12), keine technische Nebensache.

### 4.3 Was Toxi selbst schreibt

Nur Verdrahtung: JNI-/FFI-Aufrufe, Speicherung des umhüllten Wallet-Passworts, Bildschirme, Parsen und Erzeugen der
Zahlungs-URIs (§6). **Nicht:** Schlüsselableitung, Signieren, Adressprüfung, Gebührenberechnung, Münzauswahl,
Seed-Wortlisten.

## 5. Netzwerk und Privatsphäre

Eine Wallet auf dem Telefon führt keine vollständige Blockchain; sie fragt einen Node. **Wen** sie fragt und
**worüber** sie ihn erreicht, bestimmt, wer was erfährt.

**Monero (Wallet mit `wallet2` gegen einen Node, `monerod`-RPC):**

| | Eigener Node | Fremder Remote-Node |
|---|---|---|
| IP-Adresse des Geräts | sieht nur der eigene Node | sieht der Betreiber (ohne Tor/VPN) |
| Zeitpunkte der Nutzung | eigener Node | Betreiber |
| eigene Adressen, Kontostand, eingehende Beträge | nein | nein: Die Wallet lädt Blöcke und sucht lokal mit dem View-Key **[nicht geprüft im Detail]** |
| gesendete Transaktion | wird weitergeleitet | Betreiber weiß, dass diese Transaktion von dieser IP eingereicht wurde |
| Manipulation | – | kann Blöcke vorenthalten, falsche Gebührenschätzung oder präparierte Decoy-Ausgaben liefern; bekannte Angriffsfläche böswilliger Nodes **[nicht geprüft im Detail]** |

**Bitcoin:** Bei Electrum- oder Esplora-Servern fragt die Wallet nach **ihren Adressen**; der Betreiber kann alle
Adressen der Wallet einander und der IP zuordnen **[nicht geprüft im Detail, Eigenschaft des Protokolls]**. Ein
eigener Server ist hier noch wichtiger als bei Monero. Kompakte Blockfilter (BIP157/158) vermeiden das, ihre
Unterstützung in der gewählten Bibliothek ist zu prüfen **[nicht geprüft]**.

Design:

1. **Kein voreingestellter Node von Toxi.** Es gibt keinen Toxi-Server, und eine fest eingebaute Liste fremder
   Nodes wäre eine stille Abhängigkeit. Beim Einrichten trägt der Nutzer einen Node ein (Adresse, Port, optional
   Zugangsdaten und `.onion`), mit einer Erklärung der Tabelle oben. Ob zusätzlich eine kleine, klar als „fremd“
   gekennzeichnete Auswahl öffentlicher Nodes angeboten wird, ist offen (§12).
2. **Tor/VPN.** Toxi hat bereits eine SOCKS5-Proxy-Einstellung für Tox und plant den VPN-Zwang (T4). Die Wallet
   nutzt denselben Weg: Ist ein Proxy gesetzt, geht der Node-Verkehr nur darüber; ist der VPN-Zwang aktiv, gilt er
   auch für die Wallet. **Kein eingebettetes Tor** (eigene Entscheidung, eigene Lizenz- und Wartungsfrage).
   `wallet2` unterstützt einen SOCKS-Proxy **[nicht geprüft]**.
3. **Kein Verkehr ohne Wallet.** Solange keine Wallet angelegt ist, baut Toxi keine Verbindung zu irgendeinem
   Node auf. Die Wallet synchronisiert nur, wenn der Nutzer sie öffnet (kein Hintergrunddienst in Phase 1).
4. **Trennung von Tox.** Wallet-Verkehr läuft nie über Tox-Verbindungen und umgekehrt. Tox-ID und Wallet-Adressen
   werden nirgends gemeinsam an Dritte gegeben, außer der Nutzer schickt selbst eine Adresse in einen Chat.
5. **Anzeige.** Der Wallet-Bildschirm zeigt dauerhaft, mit welchem Node er spricht und ob über Proxy/VPN.

## 6. Adressen im Chat austauschen – ohne Protokollerweiterung

Eine Zahlungsaufforderung ist **eine gewöhnliche Tox-Textnachricht**, deren Inhalt eine Standard-URI ist. Jeder
andere Tox-Client zeigt sie als Text; der Nutzer dort kann sie kopieren oder, wenn sein System eine Wallet für das
Schema registriert hat, antippen.

- **Monero:** `monero:<Adresse>?tx_amount=<Betrag>&tx_description=<Text>` nach `docs/URI_SCHEME.md` im
  Monero-Repository **[geprüft]**: Parameter `tx_amount` (dezimal, in XMR), `recipient_name`, `tx_description`;
  `tx_payment_id` ist abgekündigt und wird weder erzeugt noch akzeptiert. Toxi erzeugt genau eine Adresse pro
  URI (das Schema erlaubt mehrere; die nimmt Toxi beim Lesen nicht an).
- **Bitcoin:** `bitcoin:<Adresse>?amount=<Betrag>&label=<Text>&message=<Text>` nach BIP21 **[geprüft]**:
  `amount` dezimal in BTC mit Punkt; eine URI mit einem unbekannten `req-`-Parameter ist insgesamt ungültig und
  wird abgelehnt.

Ablauf:

1. **Anfordern:** Im Chat „Zahlung anfordern“ → Betrag (optional), Notiz (optional) → Toxi lässt die Wallet eine
   **neue** Empfangsadresse erzeugen (Monero: Unteradresse) und fügt die URI als Text in das Eingabefeld ein. Der
   Nutzer sieht, was er sendet, und schickt es selbst ab. Hinweis: „Die Adresse steht danach im Chatverlauf
   deines Kontakts.“
2. **Empfangen:** Toxi erkennt eine Nachricht, die **vollständig** aus einer gültigen URI besteht, und stellt sie
   als Karte dar (Währung, Betrag, Adresse gekürzt mit Möglichkeit zur Vollanzeige, Notiz). Die Karte ist
   Darstellung; der gespeicherte und kopierbare Inhalt bleibt der Text. Es passiert **nichts automatisch**.
3. **Bezahlen:** Tippen öffnet den Sende-Bildschirm der eigenen Wallet mit vorausgefüllten Feldern, oder, wenn
   keine Toxi-Wallet existiert, den System-Dialog für das URI-Schema (fremde Wallet-App). Vor dem Senden: volle
   Adresse, Betrag, Gebühr, Authentifizierung.
4. **Kein Rückkanal.** Toxi schickt keine automatische „bezahlt“-Nachricht und markiert die Karte nicht als
   bezahlt, weil der Chat das nicht belegen kann. Der Zahler kann selbst schreiben; der Empfänger sieht den
   Eingang in seiner Wallet.

Gruppen (Phase D): gleiche Regel, aber mit Warnung, dass alle Mitglieder die Adresse sehen. Monero-Zahlungsbelege
(`tx_proof`) per Chat sind möglich, aber nicht Teil der ersten Phase.

## 7. Rechtliche und regulatorische Risiken (für den Product Owner)

Keine Rechtsberatung; die Punkte sind Fragen, die **vor** einer Umsetzung ein Jurist beantworten sollte.

1. **Einordnung nicht-verwahrender Wallets.** In der EU erfasst MiCA Dienstleister; reine Software ohne Zugriff
   auf Schlüssel gilt nach verbreiteter Lesart nicht als Krypto-Dienstleistung, die Geldtransfer-Verordnung
   (Travel Rule) und nationale Regeln behandeln „selbst gehostete“ Wallets aber gesondert **[nicht geprüft]**.
   Maßgeblich ist das Recht am Sitz des Herausgebers und in den Vertriebsländern.
2. **Monero im Besonderen.** Mehrere Handelsplätze haben Monero ausgelistet; die EU-Geldwäscheverordnung
   beschränkt ab 2027 den Umgang verpflichteter Dienstleister mit „anonymitätsverstärkenden“ Kryptowerten
   **[nicht geprüft]**. Das trifft nach heutigem Verständnis Dienstleister, nicht Software – die Richtung ist
   aber eindeutig und kann App-Store-Regeln und Zahlungsanbieter beeinflussen.
3. **App-Stores.** Google Play und Apple haben eigene Regeln für Krypto-Wallets (teils Nachweis einer Lizenz,
   teils Länderbeschränkungen) **[nicht geprüft]**. F-Droid hat andere Kriterien. Eine Wallet kann die
   Store-Zulassung des **Messengers** gefährden; ein getrennter Build („Toxi“ ohne, „Toxi mit Wallet“) ist eine
   Option (§12).
4. **Sanktionen und Mixer.** Der Fall Tornado Cash zeigt, dass Entwickler und Betreiber von
   Anonymisierungsdiensten persönlich belangt werden können **[nicht geprüft im Detail]**. Deshalb sind Mixer und
   Koordinatoren Nicht-Ziele; Toxi betreibt keinerlei Infrastruktur für Zahlungen.
5. **Haftung.** Die GPL schließt Gewährleistung aus, soweit das Recht es zulässt; im Verbraucherrecht mancher
   Länder ist das begrenzt. Wer Toxi als Produkt vertreibt, sollte das Verlustrisiko ausdrücklich benennen (§8).
6. **Steuern.** Toxi liefert keine Steuerauswertung; ein Export der Transaktionsliste (CSV) hilft dem Nutzer und
   ist unkritisch.
7. **Exportkontrolle/Kryptografie.** Keine neue Kryptografie über das hinaus, was Toxi schon ausliefert
   (libsodium); trotzdem beim Store-Formular prüfen.

## 8. Ehrlichkeitsregeln für die Oberfläche

Sie gelten zusätzlich zu E12 („Produktvision ohne Vortäuschung“).

- **Nie „anonym“, „unverfolgbar“ oder „sicher“** ohne Einschränkung. Erlaubt sind überprüfbare Sätze:
  „Die Schlüssel liegen nur auf diesem Gerät.“ „Der Node `x` sieht deine IP-Adresse.“ „Bitcoin-Zahlungen sind
  öffentlich einsehbar.“
- **Kein Kontostand ohne Stand.** Jede Zahl trägt, bis zu welchem Block synchronisiert ist; ist die Wallet nicht
  synchron, steht das groß da, und Senden ist gesperrt statt „vermutlich möglich“.
- **Zustände einer Zahlung wie die Kette sie kennt:** „wird gesendet“, „im Mempool“, „n Bestätigungen“,
  „fehlgeschlagen: <Grund der Bibliothek>“. Kein „gesendet“, bevor der Node die Transaktion angenommen hat.
  Monero: gesperrtes Guthaben (10 Blöcke) wird als gesperrt gezeigt.
- **Gebühr vor dem Senden**, in derselben Währung, nicht versteckt.
- **Kein Fiat-Wert**, solange es keinen Kursdienst gibt (Nicht-Ziel).
- **Testnetz sichtbar.** Stagenet/Testnet-Wallets sind farblich und per Text unverwechselbar („Spielgeld“).
- **Vor dem Anlegen** ein Bildschirm, der nicht übersprungen werden kann: Verlust des Seeds = Verlust des Geldes;
  ein kompromittiertes Gerät = Verlust des Geldes; Toxi wird ohne Gewährleistung geliefert; die Wallet ist nicht
  extern geprüft, **solange das so ist**.
- **Keine toten Knöpfe:** Was die gewählte Bibliothek oder der Node nicht kann, wird nicht angezeigt.
- **Zahlungskarte im Chat** sagt nie „bezahlt“ (§6).

## 9. Teststrategie

| Ebene | Was | Womit |
|---|---|---|
| Reine Logik | URI erzeugen/lesen (gültig, ungültig, `req-`, mehrere Adressen, Betragsformate, Sonderzeichen), Betragsformatierung ohne Gleitkomma, Zustandsautomat einer Zahlung | JVM-Unit-Tests, Testvektoren aus BIP21 und `URI_SCHEME.md` |
| Bindung an die Bibliothek | Wallet anlegen, aus Wörtern wiederherstellen (bekannte Testvektoren der Upstream-Projekte), Adresse erzeugen, Transaktion bauen | Host-Build der nativen Bibliothek wie heute `libtox4j-c` für JVM-Tests |
| Ende zu Ende ohne echtes Geld | zwei Wallets, Senden/Empfangen, Bestätigungen, Reorg, Node nicht erreichbar, Node lügt (falsche Höhe) | **Monero:** private Regtest-/Stagenet-Kette mit lokalem `monerod` im CI-Container; **Bitcoin:** `bitcoind -regtest` plus lokaler Electrum-/Esplora-Server |
| Speicherung | Keystore-Umhüllung, Verhalten nach Sperren-Wechsel, Löschen | Instrumentierte Tests auf Emulator **und** echtem Gerät mit StrongBox (in dieser Umgebung nicht ausführbar) |
| Oberfläche | Render-Tests wie bei den übrigen Bildschirmen; Tests, dass Senden ohne Synchronisation gesperrt ist und dass keine Karte „bezahlt“ sagt | Robolectric |
| Öffentliche Testnetze | manuelle Abnahme mit Stagenet-XMR und Testnet-/Signet-BTC | vor jedem Release |
| Mainnet | erst nach externem Audit; zuerst mit Kleinstbeträgen der Entwickler | – |

Abbruchkriterien für eine Freigabe: jeder Test der Ende-zu-Ende-Stufe grün; Wiederherstellung aus Wörtern auf einem
zweiten Gerät belegt; Audit-Befunde der Stufe „hoch“ behoben.

## 10. Aufwand und Phasen

Grobe Schätzung in Personenwochen (PW) für eine Person, die das Projekt kennt; **ohne** Audit und ohne Rechtsprüfung.
Unsicherheit ±50 %, vor allem beim nativen Build.

| Phase | Inhalt | Aufwand | Voraussetzung |
|---|---|---|---|
| W0 | Entscheidungen aus §12, Rechtsprüfung, Auswahl der Bibliotheksversionen, APK-Größenmessung | 1 PW + extern | – |
| W1 | Monero nativ bauen (4 ABIs + Host) mit gepinnten Quellen, JNI-Schicht (eigene oder übernommene), Lizenzeinträge | 4–6 PW | W0; T3 (Keystore-Baustein) |
| W2 | Monero-Wallet Stagenet: anlegen, sichern, wiederherstellen, empfangen, senden, Node-Einstellung, Proxy | 5–7 PW | W1 |
| W3 | Zahlungs-URIs im Chat (Monero), Karte, Sende-Bildschirm aus dem Chat | 2 PW | W2; C4 |
| W4 | Härtung, externe Prüfung, Behebung, Mainnet-Freigabe Monero | 3 PW + Audit (extern, Wochen bis Monate) | W3 |
| W5 | Bitcoin (BDK oder bitcoinj), Testnet, URIs | 5–7 PW | W4; Entscheidung 32-Bit |
| W6 | Härtung und Prüfung Bitcoin, Mainnet | 2 PW + Audit | W5 |

Summe bis Monero-Mainnet: etwa 15–19 PW plus Audit. Die Wallet beginnt frühestens nach T3 (verschlüsselte
Datenbank, Keystore) und nach dem Chat-Umbau C4; Gruppen (Phase D) haben laut ROADMAP Vorrang.

## 11. Einordnung in die Architektur (ohne Code)

- Eigenes Gradle-Modul `:wallet` neben `:domain`, damit der Messenger ohne Wallet baubar bleibt (Voraussetzung für
  einen Build ohne Wallet, §7.3). `:app` hängt nur über eine schmale Schnittstelle daran.
- Native Bibliotheken über dasselbe Verfahren wie `scripts/native/build-tox4j.sh`: gepinnte Tags **und** Commits,
  Abbruch bei Abweichung.
- Wallet-Daten in einem eigenen Verzeichnis, nicht in der Nachrichten-Datenbank; keine Wallet-Daten in Logs
  (Projektregel), auch keine Adressen oder Beträge.
- Jede neue Komponente in `app/src/main/assets/licenses/components.json`; `checkLicenseInventory` erzwingt das für
  Maven-Artefakte, für native Komponenten über die Pins.

## 12. Offene Entscheidungen für den Product Owner

1. **Überhaupt?** Rechtliche Einschätzung (§7) einholen und danach entscheiden, ob Toxi eine Wallet bekommt.
2. **Ein Build oder zwei?** Wallet im normalen Toxi oder als getrennte Variante, um die Store-Zulassung des
   Messengers nicht zu gefährden.
3. **Monero-Seed:** klassische 25 Wörter (überall wiederherstellbar) oder Polyseed (kürzer, mit Datum, nicht von
   jeder Wallet unterstützt)?
4. **Node:** nur selbst eingetragene Nodes, oder zusätzlich eine gekennzeichnete Auswahl öffentlicher Nodes?
   Letzteres ist bequemer und verrät mehr.
5. **JNI-Schicht für Monero:** selbst schreiben, aus Monerujo übernehmen (Apache-2.0) oder `monero_c` (LGPL-3.0)?
6. **Bitcoin-Bibliothek und 32-Bit:** BDK (dann Bitcoin nur auf 64-Bit-Geräten) oder bitcoinj (alle Geräte,
   schwächere Privatsphäre gegenüber Peers)? Oder 32-Bit-ABIs insgesamt aufgeben?
7. **Bitcoin überhaupt?** Bitcoin-Zahlungen sind öffentlich nachverfolgbar; passt das zum Anspruch von Toxi, oder
   bleibt es bei Monero?
8. **Wallet im verschlüsselten Backup (Phase G)** – ja (bequemer, ein weiterer Ort für den Seed) oder nie?
9. **Externes Audit:** Budget und Prüfer. Ohne Audit keine Mainnet-Freigabe (Risikotabelle der ROADMAP).
10. **Wallet-Sperre:** Biometrie zulassen oder nur Passphrase?
11. **Hintergrund-Synchronisation** (Benachrichtigung bei Zahlungseingang) – später ja/nein; kostet Akku und
    erzeugt regelmäßigen Node-Verkehr.

## 13. Quellen (abgerufen am 2026-12-07)

- Monero: `LICENSE`, `.gitmodules`, `CMakeLists.txt`, `docs/URI_SCHEME.md` in https://github.com/monero-project/monero
- Monerujo: `LICENSE` in https://github.com/m2049r/xmrwallet
- monero_c: `LICENSE` in https://github.com/MrCyjaneK/monero_c
- Cake Wallet: `LICENSE.md` in https://github.com/cake-tech/cake_wallet
- monero-java: `README.md` in https://github.com/woodser/monero-java
- BDK: `LICENSE` in https://github.com/bitcoindevkit/bdk, `Cargo.toml` in https://github.com/bitcoindevkit/bdk_wallet,
  `README.md` und `bdk-android/README.md` in https://github.com/bitcoindevkit/bdk-ffi
- bitcoinj: `COPYING` in https://github.com/bitcoinj/bitcoinj
- BIP21, BIP39: https://github.com/bitcoin/bips

Nicht abrufbar bzw. nicht nachgelesen und deshalb oben als **[nicht geprüft]** markiert: Gesetzestexte und
Store-Richtlinien, Lizenzen der Abhängigkeiten von `wallet2` (Boost, OpenSSL, libunbound, ZeroMQ, RandomX,
polyseed u. a.), JNA, Details der Node-Protokolle, der Funktionsumfang von bitcoinj.
