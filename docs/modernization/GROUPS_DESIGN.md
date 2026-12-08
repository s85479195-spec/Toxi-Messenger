<!--
SPDX-FileCopyrightText: 2026 Toxi contributors
SPDX-License-Identifier: GPL-3.0-only
-->

# Toxi – Gruppen (NGC): Design für D1–D5

Stand: 2026-12-08. Grundlage ist Phase D der [ROADMAP](ROADMAP.md) und Leitentscheidung E4 (NGC als Gruppentyp).
Gelesen wurden: `tox.h`, `tox_options.h`, `group_chats.c`, `group_pack.c`, `Messenger.c` und `state.c` von c-toxcore
0.2.25 (`build/native/src/c-toxcore`, die Version, gegen die Toxi baut), die Bindings
(`third_party/jvm-toxcore-c`: `ToxCore.kt`, `callbacks/Group*`, `ToxCoreImpl.kt`, `ToxCoreEventDispatch.kt`) und
deren Tests (`ToxCoreGroup*Test.kt`, `e2e/SubtestGroup.kt`). Alles unten ohne Quellenangabe stammt aus diesen
Dateien; Annahmen sind als solche markiert.

## 1. Grundsatz

- Gruppen sind die **NGC-Gruppen von toxcore** („new group chats“, seit 0.2.17 in Standard-toxcore). Toxi nutzt
  nur die öffentliche API in `tox.h`: keine eigenen Pakete (auch keine `custom packets`), keine Änderung am
  Protokoll. Jeder Client, der dieselbe API nutzt, kann mit Toxi in einer Gruppe sein; ein Test gegen einen
  anderen Client (Toxic, TRIfA, qTox) ist **nicht** gelaufen.
- Die alten „Conferences“ unterstützt Toxi nicht; Einladungen dazu bleiben wie bisher unbeachtet.
- Was NGC nicht kann, zeigt die Oberfläche nicht an (Abschnitt 7).

## 2. Wer speichert was

### toxcore (Profil, `savedata`)

toxcore schreibt Gruppen nur dann ins Profil, wenn die Option `experimental_groups_persistence` gesetzt ist
(Standard: aus; `Messenger.c` registriert den Abschnitt `STATE_TYPE_GROUPS` sonst gar nicht). Mit der Option
steht je Gruppe im Profil (`group_pack.c`, `gc_save_pack_group`): Zustand und geteilter Zustand (Name, Privacy,
Passwort, Peer-Limit, Voice-State, Topic-Lock), Topic, Moderatoren- und Beobachterliste, die Schlüssel (beim
Gründer auch der geheime Schlüssel der Gruppe, an dem die Gründerrechte hängen), der eigene Name, Status und die
eigene Rolle sowie bis zu 100 zuletzt bekannte Peers mit Adresse (zum Wiederverbinden privater Gruppen). Nicht
im Profil: Gruppennummern, Peer-IDs, Nachrichten – und Gruppen, die noch nie synchronisiert haben (Beitritt per
Chat-ID oder Einladung, auf den die Gruppe noch nicht geantwortet hat): toxcore schreibt nur Gruppen mit geteiltem
Zustand (`gc_group_is_valid`, Version > 0). Nach einem Neustart sind sie in Toxi `Missing` (Abschnitt 6).

**Entscheidung: Toxi setzt `experimental_groups_persistence = true`** (`SaveOptions.toToxOptions`, gilt damit
auch für die Profilprüfung `testToxSave`).

- Ohne die Option verlöre Toxi bei jedem Neustart jede Gruppe samt Schlüsseln; ein Gründer verlöre seine
  Gründerrechte endgültig. Ein erneuter Beitritt per Chat-ID ginge nur bei öffentlichen Gruppen und gäbe einen
  neuen Gruppenschlüssel, also für die anderen einen neuen Peer. Private Gruppen bräuchten jedes Mal eine neue
  Einladung.
- Ein Profil aus einem Client, der die Option setzt (Toxic tut das, `src/main.c`, gelesen), verlöre ohne sie seine
  Gruppen beim nächsten Speichern: toxcore überspringt den unbekannten Abschnitt beim Laden (`state_load_callback`
  in `tox.c`) und schreibt ihn nicht zurück.
- **Risiko:** `tox_options.h` warnt: „This format will change in the future, so don't rely on it.“ Kann ein
  späteres toxcore den Gruppenabschnitt nicht lesen, bricht das Laden des ganzen Profils ab (`state.c`: Fehler in
  einem Abschnitt → `tox_new` scheitert mit `LOAD_BAD_FORMAT`). Gegenmaßnahmen: toxcore ist gepinnt (T1); vor
  jedem toxcore-Update muss der Speichern-und-Laden-Test mit Gruppe (D1, Abschnitt 9) mit der neuen Version grün
  sein; Toxis Datenbank behält die Chat-IDs, öffentliche Gruppen lassen sich damit wieder betreten.
- Der Profil-Export enthält damit auch die Gruppen (Schlüssel, Passwort der Gruppe, Adressen von Peers).

### Toxi (Nachrichtendatenbank, mit SQLCipher verschlüsselt, Schema 9)

| Tabelle | Inhalt | Schlüssel |
|---|---|---|
| `group_chats` | Chat-ID, Name, Topic, Privacy, Voice-State, Topic-Lock, Peer-Limit, „hat Passwort“ (nur ja/nein), eigener Gruppenschlüssel, eigener Name, eigene Rolle; Mitgliedschaft (`Member`/`Left`/`Missing`), Verbindung (`Disconnected`/`Connecting`/`Connected`), Grund der Trennung (Peer-Limit, falsches Passwort, Beitritt gescheitert, entfernt); seit Schema 8 (D3) „stumm“ (`muted`) und die ID der zuletzt gelesenen Nachricht (`last_read_id`, nur auf diesem Gerät) | `chat_id` |
| `group_peers` | Gruppenschlüssel des Peers, Name, Rolle, Status, ob er gerade da ist (`online`) | (`chat_id`, `public_key`), löscht mit der Gruppe |
| `group_messages` | gesendet/empfangen, Peer (Autor bzw. Empfänger einer Privatnachricht) mit Namen zum Zeitpunkt der Nachricht, privat ja/nein, Typ (normal/Aktion), Text, Nachrichten-ID von toxcore, Zeit | `id`, löscht mit der Gruppe |
| `group_invites` | Einladungen von Freunden: Schlüssel des Freundes, Einladungsdaten (unverändert, wie toxcore sie liefert), Gruppenname, Empfangszeit | `id`, eindeutig je (Freund, Daten) |
| `group_ignored_peers` | seit Schema 9 (D4): wen der Nutzer in der Gruppe ignoriert, als Gruppenschlüssel des Peers; nur auf diesem Gerät | (`chat_id`, `public_key`), löscht mit der Gruppe |

Bewusst **nicht** in Toxis Datenbank: das Passwort einer Gruppe (toxcore hat es; `GroupManager.password` liest es
bei Bedarf über toxcore), Gruppennummern und Peer-IDs (nur für die laufende Instanz gültig, Abschnitt 3). Kein
Event-Handler bekommt das Passwort: das Passwort-Event wird zu „hat Passwort ja/nein“.

**Ignorieren** speichert Toxi seit Schema 9 selbst (Migration 8 → 9, Tabelle `group_ignored_peers`): toxcore hält
es nur an der laufenden Verbindung zum Peer und nicht im Profil (Abschnitt 5). Eine eigene Tabelle statt einer
Spalte in `group_peers`, damit das Schreiben eines Peers, wie toxcore ihn meldet, den Merker nicht zurücksetzt und
man auch einen Peer ignorieren kann, zu dem Toxi noch keine Zeile hat. Es gilt für den Gruppenschlüssel: wer die
Gruppe verlässt und neu beitritt, hat einen neuen und ist nicht mehr ignoriert.

## 3. Identität

| Was | Gilt | Toxi |
|---|---|---|
| **Chat-ID** (32 Byte) | dauerhaft; Identität der Gruppe | Primärschlüssel von `group_chats` |
| Gruppennummer | nur für eine toxcore-Instanz; beim Laden neu vergeben, kann nach Neustart oder Netzwechsel (`switchNetwork` baut eine neue Instanz) anders sein; toxcore vergibt frei gewordene Nummern neu | nie gespeichert. Aufrufe nennen die Chat-ID; `ToxWrapper` sucht die Nummer bei jedem Aufruf über `groupList` + `groupGetChatId` (die Bindings haben kein `tox_group_by_id`). `groupList` enthält nur Gruppen mit geteiltem Zustand, darum merkt sich `ToxWrapper` zusätzlich die Nummern, die seine Instanz bei Anlegen, Beitritt und Annahme vergeben hat, und prüft sie vor Gebrauch über die Chat-ID. Ein Event nennt eine Nummer; `GroupManager` fragt toxcore beim Event nach der Chat-ID |
| **Gruppenschlüssel eines Peers** (32 Byte) | dauerhaft, bis der Peer die Gruppe ausdrücklich verlässt; **nicht** sein Tox-Schlüssel | Identität in `group_peers` |
| Peer-ID | nur für eine Instanz; toxcore vergibt die kleinste freie Zahl und **vergibt sie neu**, sobald ein Peer geht (`get_new_peer_id`) | nur im Speicher: je Gruppe Peer-ID → Schlüssel, gefüllt beim Beitritt, gelöscht beim Austritt, geleert bei jeder neuen Instanz. Vor einer Privatnachricht prüft `ToxWrapper`, dass die Peer-ID noch zu diesem Schlüssel gehört |
| eigener Gruppenschlüssel | dauerhaft je Gruppe, bis zum Verlassen | `group_chats.self_public_key` (der eigene Peer steht nicht in `group_peers`) |

- Ob ein Peer ein Freund ist, verrät NGC nicht (Gruppenschlüssel ≠ Tox-Schlüssel). Toxi rät nicht.
- Wer ein Topic gesetzt hat, speichert Toxi nicht: toxcore meldet 0, wenn der Setzer unbekannt ist, und 0 ist auch
  die übliche eigene Peer-ID.
- Die Einladungsdaten reicht Toxi unverändert an toxcore zurück. Gelesen wird nur ihr Anfang, die Chat-ID (so
  beginnt das Einladungspaket des Protokolls, `gc_invite_friend`): `tox_group_invite_accept` legte für eine
  Gruppe, die toxcore schon hat, eine zweite mit derselben Chat-ID an (`gc_accept_invite` prüft das nicht). Toxi
  gibt in dem Fall die vorhandene Gruppe zurück.
- toxcore hat **keine Funktion, die die Peers einer Gruppe aufzählt**. Die Liste entsteht aus den Events
  (`peer_join`, `peer_exit`); nach einem Neustart sind alle Peers „nicht da“, bis toxcore sie wieder meldet. Nach
  `group_new` meldet toxcore für den Gründer kein Event für sich selbst.

## 4. Nachrichten

- Eine Zeile je Nachricht. Empfangen: Autor (Schlüssel + Name zum Zeitpunkt). Gesendet an alle: ohne Peer.
  Privatnachricht: `is_private`, Peer = Autor bzw. Empfänger.
- `message_id` ist die Nachrichten-ID von toxcore: eine Zufallszahl (32 Bit), die der Absender wählt und mitschickt,
  bei allen Empfängern gleich, aber **nicht eindeutig**. Toxi speichert sie, nutzt sie aber nicht als Schlüssel.
- Zeit = Empfangs- bzw. Sendezeit auf diesem Gerät; NGC überträgt keine Sendezeit.
- **Keine Zustellbestätigung:** „gesendet“ heißt nur, dass toxcore die Nachricht für die gerade verbundenen Peers
  angenommen hat (`send_gc_lossless_packet_all_peers` meldet auch dann Erfolg, wenn niemand verbunden ist).
- **Keine Zustellung an Abwesende und kein Verlauf:** Wer beim Senden nicht verbunden ist, bekommt die Nachricht nie;
  wer neu beitritt, sieht nichts von vorher. Anders als im Einzelchat legt Toxi Gruppennachrichten **nicht** in
  eine Warteschlange: Scheitert das Senden (getrennt, keine Berechtigung …), wird nichts gespeichert und der Grund
  zurückgegeben.
- Längere Nachrichten als 1372 Byte teilt Toxi an UTF-8-Grenzen wie im Einzelchat; gespeichert wird eine Zeile mit
  der ID des letzten Teils. Scheitert ein späterer Teil, wird der gesendete Anfang gespeichert und der Fehler
  gemeldet.
- Nachrichten von ignorierten Peers und von Beobachtern liefert toxcore nicht aus.

## 5. Rollen: wer darf was

Aus `tox.h` und den Prüfungen in `group_chats.c` (`gc_send_message`, `gc_send_private_message`, `gc_set_topic`,
`gc_set_peer_role`, `gc_kick_peer`, `gc_founder_set_*`, `gc_invite_friend`, `gc_set_ignore`). Umgesetzt als
`GroupPermissions` (domain), getestet.

| Aktion | Founder | Moderator | User | Observer |
|---|---|---|---|---|
| Nachricht an alle, Voice-State „alle“ | ja | ja | ja | nein |
| … Voice-State „Moderatoren“ | ja | ja | nein | nein |
| … Voice-State „Gründer“ | ja | nein | nein | nein |
| Privatnachricht (Voice-State egal) | ja | ja | ja | nein |
| Topic setzen, Topic-Lock an | ja | ja | nein | nein |
| Topic setzen, Topic-Lock aus | ja | ja | ja | nein |
| eigenen Namen/Status setzen, Freund einladen, Peer ignorieren (nur lokal) | ja | ja | ja | ja |
| Peer entfernen (Kick) | jeden außer sich | nur User und Observer | nein | nein |
| Rolle setzen | jeden außer sich auf Moderator/User/Observer | nur User ↔ Observer | nein | nein |
| Passwort, Privacy, Peer-Limit, Voice-State, Topic-Lock | ja | nein | nein | nein |

Niemand kann jemanden zum Gründer machen; die Gründerrolle lässt sich nicht übergeben. Den Gruppennamen kann nach
dem Anlegen niemand ändern (keine Funktion in `tox.h`). Niemand kann sich selbst kicken, ignorieren oder seine
eigene Rolle setzen (`SELF`).

Weitere Regeln aus den Quellen (D4):

- **Kick:** toxcore macht einen Moderator oder Beobachter vor dem Kick zum User (`gc_kick_peer` ruft
  `gc_set_peer_role(…, GR_USER)`; die anderen nehmen den Kick nur gegen einen User an, `handle_gc_kick_peer`). Wer
  zurückkommt, ist User – ein gekickter Beobachter darf danach wieder schreiben. Der Kickende bekommt kein
  `peer_exit` (`GC_EXIT_TYPE_NO_CALLBACK`).
- **Ignorieren** ist ein Merker an toxcores Eintrag des Peers (`GC_Peer.ignore`); er verwirft dessen Nachrichten und
  Privatnachrichten (`handle_gc_message`, `handle_gc_private_message`). Jeder neue Beitritt des Peers legt einen
  neuen Eintrag ohne Merker an (`peer_add`), und `group_pack.c` speichert ihn nicht: **er überlebt weder einen
  Neustart noch ein Wiederverbinden des Peers.** Toxi speichert die Ignorierten deshalb selbst (seit D4-Oberfläche
  in der Datenbank, Abschnitt 2), setzt den Merker bei jedem Beitritt neu – auch nach einem Neustart der App – und
  verwirft, was in derselben Iteration noch durchkam.
- **Peer-Limit:** 1 bis 65 535. toxcore speichert 16 Bit (die Bindings geben ein `int` weiter, das abgeschnitten
  würde), und ein Limit 0 lehnen die anderen als ungültigen geteilten Zustand ab (`validate_gc_shared_state`). Wer
  schon drin ist, bleibt, wenn das Limit sinkt.
- Für die Einstellungen des Gründers, Nachrichten, Topic und Einladungen verlangt `tox.c` eine nicht getrennte
  Gruppe (`DISCONNECTED`); Rolle und Kick verlangen, dass toxcore den Peer gerade kennt.

Umgesetzt als `GroupPermissions` (Rollen) und `GroupCapabilities`/`GroupPeerCapabilities` (was die Oberfläche
anbietet: Rolle, Mitgliedschaft, Verbindung, ob der Peer da ist), beide getestet.

## 6. Abgleich mit toxcore (`GroupManager`)

- **Start jeder Instanz** (auch nach Netzwechsel): `Tox` liest die Gruppen der neuen Instanz, bevor sie das erste Mal
  iteriert, und gibt sie über `ToxEventListener.groupListHandler` weiter. `GroupManager` gleicht per Chat-ID ab:
  vorhandene Zeilen bekommen den Zustand von toxcore und `Member`, unbekannte werden angelegt (etwa aus einem
  importierten Profil), Zeilen mit `Member`, die toxcore nicht hat, werden `Missing`. Alle Peers gelten als nicht
  da; Verbindung `Connecting` bzw. `Disconnected` nach `tox_group_is_connected` (ein gespeicherter Grund wie
  „entfernt“ bleibt bei `Disconnected`). Hat toxcore eine Gruppe, deren Zeile `Left` ist, verlässt Toxi sie erneut:
  Das Profil wurde geschrieben, bevor toxcore die Gruppe entfernt hatte (toxcore löscht eine verlassene Gruppe erst
  in der nächsten Iteration, und ein Profil vom Moment davor enthält sie noch). Die Entscheidung des Nutzers gilt.
- **Events:**

| Event | Wirkung |
|---|---|
| `group_invite` | Einladung in `group_invites` (gleiche Einladung desselben Freundes nur einmal) |
| `self_join` | Verbindung `Connected`, Grund gelöscht, Zustand (Name, Topic, Rolle …) neu von toxcore |
| `join_fail` | `Disconnected` mit Grund (Peer-Limit, falsches Passwort, unbekannt) |
| `peer_join` | Peer mit Name, Rolle, Status von toxcore, `online`; Verbindung `Connected` |
| `peer_exit` | Peer nicht mehr da (die Zeile bleibt für alte Nachrichten); bei `SELF_DISCONNECTED` Verbindung neu von toxcore |
| `peer_name`, `peer_status` | Name bzw. Status |
| `moderation` | alle Rollen (eigene und die bekannter Peers) neu von toxcore, wie `tox.h` es bei unbekannten IDs verlangt; Kick gegen sich selbst → `Disconnected`, Grund „entfernt“ |
| `topic`, `privacy_state`, `voice_state`, `topic_lock`, `peer_limit`, `password` | jeweilige Spalte (Passwort nur ja/nein) |
| `message`, `private_message` | Zeile in `group_messages` |

- Events kommen gesammelt nach `tox_iterate` (die Bindings verteilen sie danach), in Reihenfolge. Deshalb gilt für
  Peers zuerst die Zuordnung im Speicher, erst dann eine Abfrage bei toxcore.
- **Eigene Verwaltungsaktionen** (Rolle setzen, Kick, Einstellungen des Gründers) meldet toxcore nur den anderen
  Mitgliedern als Event, nicht dem, der sie ausführt. Der `GroupManager` schreibt deshalb nach dem erfolgreichen
  Aufruf selbst, was sich geändert hat (gekickter Peer: nicht mehr da, ein Moderator oder Beobachter als User).
  Ändert jemand anderes unsere Rolle, kommt sie über `moderation` (siehe Tabelle).
- **Reihenfolge:** Die Handler fragen toxcore, solange das Event aktuell ist (auf dem Thread, der toxcore
  iteriert), und reihen nur das Schreiben in die Datenbank ein. Aktionen tun dasselbe unter derselben Sperre. Je
  eine Koroutine schreibt die Warteschlange der Reihe nach, solange sie nicht leer ist (keine läuft auf Dauer im
  Scope der App mit); die Datenbank sieht Events und Aktionen so in der Reihenfolge, in der toxcore sie sah.
  Aktionen warten, bis ihr Schreiben erledigt ist.
- **Speichern des Profils:** nach jeder eigenen Gruppenaktion (Anlegen, Beitreten, Annehmen, Verlassen, Topic,
  eigener Name), 2 s nach einem `self_join`/`peer_join` (was in diesen 2 s folgt, fasst dasselbe Speichern
  zusammen; damit sind die gespeicherten Adressen der Peers aktuell) und beim Beenden. Das verzögerte Speichern
  nimmt die Sperre von Start und Beenden und schreibt nur, solange die Instanz läuft.
- **Lücken der Bindings:** `tox_group_by_id` fehlt (Ersatz: Aufzählung, s. o.), `tox_group_reconnect` fehlt (in
  `tox.h` veraltet; `tox_group_join` mit der Chat-ID einer vorhandenen Gruppe verbindet laut `tox.h` neu – so
  arbeitet `GroupManager.reconnect`, mit dem eigenen Namen aus toxcore). Die Aufzählung selbst gibt es
  (`groupList`).
- **Trennen** (`tox_group_disconnect`, `GroupManager.disconnect`) behält Gruppe, Schlüssel und Rolle; toxcore
  speichert „getrennt“ im Profil (`group_pack.c`: `manually_disconnected`, geprüft) – laut Quellen auch für eine
  Gruppe, aus der wir gekickt wurden (`handle_gc_kick_peer` setzt denselben Zustand); sie bleibt nach einem
  Neustart getrennt, bis `reconnect`.
- **Eigenheiten von toxcore 0.2.25, abgefangen in `ToxWrapper`:** `tox_group_join` für eine vorhandene Gruppe
  verbindet neu, gibt aber 0 statt ihrer Nummer zurück (`gc_group_join`) – Toxi nimmt die gesuchte Nummer.
  `tox_group_leave` meldet `FAIL_SEND`, wenn die Abschiedsnachricht nicht rausging, hat die Gruppe aber verlassen
  (`tox.h`) – zählt als verlassen. Eine Chat-ID, die kein gültiger Schlüssel ist, lehnt `tox_group_join` mit
  `INIT` ab (`expand_chat_id`); das wird `GroupFailure.Failed`.

## 7. Was NGC nicht kann – die Oberfläche tut nicht so

- keine Dateien, Bilder oder Sprachnachrichten in Gruppen (keine API; nur `custom packets`, die Toxi nicht nutzt)
- keine Gruppenanrufe (toxav kennt nur die alten Conferences)
- keine Lese- oder Zustellbestätigung, keine Tipp-Anzeige
- keine Zustellung an Abwesende, kein Verlauf für Neue (Abschnitt 4)
- keine Profilbilder von Peers oder der Gruppe (D5 zeigt ein lokales Bild, gekennzeichnet „nur auf diesem Gerät“)
- kein Bearbeiten/Löschen für andere, keine Reaktionen, keine Threads (E12)
- Gruppenname nach dem Anlegen nicht änderbar; Gründerrolle nicht übertragbar
- **Kick ist kein Bann:** `tox.h` hat keine Sperrliste; wer entfernt wurde, kann einer öffentlichen Gruppe per
  Chat-ID wieder beitreten – als User, auch wenn er vorher Beobachter war (Abschnitt 5). **Auch in eine private
  Gruppe** kommt er ohne neue Einladung zurück, wenn sein Client neu verbindet: toxcore behält auf seiner Seite die
  gespeicherten Peers (nur die anderen streichen ihn, `saved_peers_remove_entry` bei `GC_EXIT_TYPE_KICKED`), und
  ein Handshake mit Beitrittsart „privat“ wird ohne Prüfung einer Einladung angenommen
  (`handle_gc_handshake_request`). Mit zwei echten Instanzen beobachtet (`GroupModerationFlowTest`).
- **Ignorieren** wirkt nur auf diesem Gerät; niemand erfährt davon. Toxi speichert es, bis der Nutzer es aufhebt
  oder den Chat löscht (Abschnitt 2)
- **Einstellungen, die nicht weitergegeben werden konnten:** meldet `tox.c` für eine Einstellung des Gründers
  `FAIL_SEND`, hat toxcore sie meist schon übernommen (`gc_founder_set_*`: erst signiert, dann gesendet); die
  anderen bekommen sie beim nächsten Abgleich. Toxi fragt danach toxcore, speichert sie dann und sagt „geändert,
  noch nicht weitergegeben“ (`GroupFailure.NotPassedOn`). Ausnahme: Topic-Lock einschalten signiert erst das Topic
  neu und nimmt alles zurück, wenn das nicht rausgeht – dann „nicht geändert“.
- **Passwort** schützt nur den Beitritt; es ist Teil des geteilten Zustands, den jedes Mitglied hat
- **„Privat“ heißt nur:** die Gruppe steht nicht im DHT, Beitritt nur per Einladung. Bei öffentlichen Gruppen sind
  laut `tox.h` Chat-ID, IP-Adressen und Peer-IDs für jeden sichtbar, der einen DHT-Knoten mit dem Eintrag betreibt.
  Eine stärkere Verschlüsselung bedeutet „privat“ nicht.
- Einladen geht nur, solange der Freund online ist (das Paket geht über die Freundesverbindung); eine Einladung
  gilt nur, solange der Einladende in der Gruppe ist. Ablehnen schickt nichts: der Freund erfährt es nicht.
- Verlassen löscht in toxcore alles (Schlüssel, Rolle) endgültig; Toxi behält die Zeile (`Left`) und die
  Nachrichten, bis der Nutzer den Chat löscht.
- Peer-Limit: Standard 100 (`MAX_GC_PEERS_DEFAULT`).

## 8. Worauf D2–D5 aufbauen

- **D2 (Anlegen, Beitreten, Einladen):** `GroupManager.create`, `join` (Chat-ID, optional Passwort), `invite`,
  `acceptInvite`, `declineInvite`, `leave`, `delete`; Fehler als `GroupFailure` (zu lang, leer, getrennt, keine
  Berechtigung, Freund nicht da …). Grenzen aus `tox.h`: Gruppenname 48 Byte, eigener Name 128, Passwort 32,
  Abschiedstext 128. Einladungen stehen in `group_invites`. Für `Missing`: öffentliche Gruppe → erneut beitreten,
  private → neue Einladung nötig. `ChatId.parse` prüft nur die Form (64 Hex-Ziffern); ob die Chat-ID ein gültiger
  Schlüssel ist, weiß erst toxcore. Ein Passwort beim Anlegen braucht `tox_group_set_password` nach dem Anlegen:
  seit D2 nimmt `createGroup` ein Passwort und setzt es als Gründer gleich danach; lehnt toxcore es ab, verlässt
  Toxi die neue Gruppe wieder und meldet den Fehler (keine Gruppe ohne das gewünschte Passwort).
- **D3 (Gruppenchat):** `messages`, `sendMessage`, `sendPrivateMessage`, `peers`, `setTopic`, `setSelfName`;
  `@`-Erwähnungen nur lokal (Text gegen den eigenen Gruppennamen). Ungelesen und Stumm: Migration 7 → 8 (D3,
  Spalten `muted` und `last_read_id`). Einen Entwurf je Gruppe gibt es nicht.
- **D4 (Verwaltung), Domäne erledigt (BUILD_LOG §26):** `GroupManager.setRole`, `kick`, `setIgnored`/`ignored`,
  `setTopicLock`, `setVoice`, `setPrivacy`, `setPeerLimit`, `setPassword` (ändern/entfernen), `password`,
  `disconnect`, `reconnect`; jede prüft zuerst `GroupPermissions` gegen die Rollen, die toxcore gerade hat, Fehler
  kommen als `GroupFailure` (neu: `SameRole`, `BadPeerLimit`). Für die Oberfläche: `GroupCapabilities.of(gruppe)`
  und `GroupPeerCapabilities.of(gruppe, peer)` – sie zeigt nur, was dort erlaubt ist.
- **D4 (Verwaltung), Oberfläche erledigt (BUILD_LOG §28):** in den Gruppeninfos (Abschnitt 11). Ignorieren
  dauerhaft (Migration 8 → 9, Tabelle `group_ignored_peers`); neu `GroupFailure.NotPassedOn` (Abschnitt 7).
- **D5 (lokaler Gruppenavatar):** eigene Spalte oder Datei, gekennzeichnet „nur auf diesem Gerät“.

## 9. Prüfung von D1

Siehe BUILD_LOG §24: Einheitentests des `GroupManager` mit einem Ersatz für toxcore, DAO-/Repository-Tests
(Robolectric), Migration 6 → 7 auf SQLite, zwei echte toxcore-Instanzen auf dem Rechner (anlegen, einladen,
annehmen, Nachrichten, Privatnachricht, Neustart mit Abgleich per Chat-ID). Nicht geprüft: Gerät/Emulator, ein
anderer Client als Gegenstelle, Profile mit Gruppen aus anderen toxcore-Versionen.

D4 (Verwaltung): siehe BUILD_LOG §26 – Einheitentests mit dem Ersatz für toxcore, drei echte toxcore-Instanzen
über `ToxWrapper` (was toxcore jeder Rolle erlaubt, Fehlercodes, was die anderen sehen) und drei Instanzen mit
`GroupManager` und je einer Datenbank. Gleiche Grenzen wie oben.

D4 (Oberfläche): siehe BUILD_LOG §28 – Robolectric-Tests der Gruppeninfos je Rolle mit Screenshots, Modell und
Fehlertexte (Englisch und Deutsch), Migration 8 → 9 auf der JVM, und `GroupModerationFlowTest` mit bis zu drei
echten toxcore-Instanzen über das ViewModel der Gruppeninfos (Rollen und Einstellungen, Ignorieren über Trennen,
Wiederverbinden und Neustart, Rückkehr nach Kick in eine private Gruppe). Gleiche Grenzen wie oben.

## 10. Oberfläche (D2/D3)

Was die Oberfläche aus den Grenzen von NGC macht (BUILD_LOG §25):

- **Liste:** Gruppen stehen zwischen den Kontakten, nach der letzten Nachricht; ohne Nachricht steht eine verbundene
  Gruppe bei den Kontakten online, eine andere bei denen offline. Zweite Zeile: letzte Nachricht (privat als
  „Privat: …“) oder Topic; solange die Gruppe nicht verbunden ist, davor der Zustand, wie toxcore ihn gemeldet hat
  („Falsches Passwort“, „Gruppe nicht gefunden“ …). Einladungen von Freunden stehen über den Chats.
  Seit C3 (BUILD_LOG §29) stehen angeheftete Kontakte und Gruppen ganz oben; untereinander wie darunter gilt die
  Reihenfolge von eben. Einladungen und Anfragen erscheinen nur ohne Filter und ohne Suchbegriff.
- **Zustand statt Versprechen:** Senden geht nur im Zustand „verbunden“. Beim Verbinden meldet toxcore Erfolg, ohne
  dass jemand die Nachricht bekommt; deshalb sperrt die Eingabe dann ebenso wie getrennt, und das ViewModel prüft
  den Zustand vor dem Senden noch einmal. Scheitert das Senden, steht der Text wieder im Feld und eine Meldung sagt
  den Grund; gespeichert und eingereiht wird nichts. Ist niemand sonst da, sagt ein Hinweis, dass die Nachricht
  niemanden erreicht.
- **Neu verbinden** ist `tox_group_join` auf die vorhandene Gruppe (`gc_rejoin_group`) über `GroupManager.reconnect`
  aus D4, unter dem Namen, den toxcore für uns in der Gruppe hat, auf Wunsch mit neuem Passwort. Eine öffentliche Gruppe findet toxcore so im DHT wieder (mit zwei Instanzen geprüft). Eine private
  Gruppe kann toxcore nur über gespeicherte Peers wieder erreichen (`saved_peers`, nur bestätigte Peers oder
  solche, deren TCP-Relays ausgetauscht wurden). Nach einem abgelehnten Passwort war die Verbindung zum
  Einladenden nie bestätigt; im Test mit zwei Instanzen kam das Neu-Verbinden in 90 s nicht zustande. Deshalb
  bietet die Oberfläche bei einer privaten Gruppe nach falschem Passwort kein Neu-Verbinden an, sondern sagt:
  verlassen, dann eine neue Einladung mit dem richtigen Passwort annehmen (mit zwei Instanzen geprüft). **Nach dem
  Entfernen** dagegen waren die Peers bestätigt und bleiben gespeichert: dort bietet der Chat seit D4 „Erneut
  verbinden“ an und sagt, dass es klappen kann, solange die App noch ein Mitglied erreicht, sonst braucht es eine
  neue Einladung nach dem Verlassen (mit zwei Instanzen geprüft, Abschnitt 7). Eine Einladung zu einer Gruppe, die toxcore noch hat, verwirft toxcore (`group_not_added`);
  eine verlassene entfernt es erst in der nächsten Iteration.
- **Erklärt, nicht beschönigt:** öffentlich = jeder mit der Chat-ID kann es versuchen, die Gruppe steht im DHT (mit
  Chat-ID und IP-Adressen der Mitglieder); privat = nur per Einladung eines Freundes; das Passwort prüfen die Apps
  der anderen Mitglieder, es verschlüsselt nichts zusätzlich. Gruppennachrichten erreichen nur, wer beim Senden
  verbunden ist.
- **Privatnachrichten** sind auf beiden Seiten gekennzeichnet: Zeile über der Blase („Privat an Ada“ / „Ada, privat
  an dich“) mit Personen-Symbol und Rahmen in der Hervorhebungsfarbe; in der Eingabe ein Streifen „Privat an …“ mit
  dem Weg zurück an alle. Angeboten wird das Schreiben nur, wenn die eigene Rolle es erlaubt (`GroupPermissions`)
  und der Peer gerade da ist.
- **Mitgliederliste:** Name, Rolle, da/nicht da, ignoriert. Was man mit einem Mitglied tun kann, steht seit D4 in
  den Gruppeninfos (Abschnitt 11).
- **Ungelesen:** empfangene Nachrichten mit einer ID über `last_read_id`. Solange der Chat sichtbar ist, rückt
  `last_read_id` mit der neuesten Nachricht vor, nie zurück.
- **Benachrichtigungen:** eigener Kanal „Gruppennachrichten“, je Gruppe eine (MessagingStyle mit Gruppenname); nicht
  für die Gruppe, deren Chat gerade sichtbar ist, nie für eine stumme Gruppe; still bei „Beschäftigt“ wie bei
  Kontakten; eine Privatnachricht steht als „Privat: …“ darin.
- **`@`-Erwähnungen** des eigenen Gruppennamens (ohne Rücksicht auf Groß-/Kleinschreibung, nicht als Anfang eines
  längeren Namens) werden nur auf diesem Gerät hervorgehoben und Bildschirmlesern als „Erwähnt dich“ gesagt.
- **Einladen** zeigt nur Freunde, die gerade online sind; scheitert es, sagt eine Meldung das. **Verlassen** fragt
  nach, mit optionalem Abschiedstext (höchstens 128 Byte).

## 11. Verwaltung in den Gruppeninfos (D4)

Was die Gruppeninfos aus den Rollen von NGC machen (BUILD_LOG §28):

- **Einstellungen sieht jeder,** bedienen kann sie nur, wem toxcore es gerade erlaubt (`GroupCapabilities`): das
  Topic nach Rolle und Topic-Lock; Topic-Lock (Schalter), Voice-State, Privacy, Passwort und Peer-Limit nur der
  Gründer. In einer getrennten Gruppe weist `tox.c` diese Einstellungen ab; der Gründer sieht dann einen Hinweis
  statt der Bedienelemente. Es gibt keine ausgegrauten Knöpfe: was nicht geht, ist eine Zeile ohne Aktion.
- **Ein Mitglied antippen** öffnet nur, was die eigene Rolle mit ihm erlaubt (`GroupPeerCapabilities`): privat
  schreiben, zum Moderator, Mitglied oder Beobachter machen (je mit einem Satz, was die Rolle darf), entfernen,
  ignorieren oder nicht mehr ignorieren. Der Gründer gibt jede Rolle außer Gründer und entfernt jeden; ein Moderator
  macht Mitglieder zu Beobachtern und zurück und entfernt nur Mitglieder und Beobachter; Mitglieder und Beobachter
  bekommen keine Verwaltung. Rollen und Entfernen nur bei Mitgliedern, die gerade da sind (toxcore handelt nur an
  Peers, die es kennt); ignorieren geht auch bei Abwesenden. Ein Mitglied ohne Aktion ist kein Knopf.
- **Rückfragen, wo die Wirkung schwer rückgängig zu machen ist:** Entfernen (kein Bann; zurück in eine öffentliche
  Gruppe per Chat-ID, in eine private per Einladung oder durch Neu-Verbinden, solange die App ein Mitglied erreicht;
  wer zurückkommt, ist Mitglied), öffentlich machen (die Gruppe steht dann im DHT, wer den Eintrag speichert oder
  abfragt, sieht Chat-ID und IP-Adressen von Mitgliedern, das lässt sich nicht zurücknehmen), privat machen (was
  gleich bleibt), Passwort entfernen, Trennen (was in der Zeit gesendet wird, kommt nie an). Rollen, Topic,
  Topic-Lock, Voice-State, Peer-Limit und ein neues Passwort lassen sich ebenso zurückstellen und fragen nicht nach.
- **Passwort:** höchstens 32 Byte wie in `tox.h`; der Dialog sagt, dass die Apps der Mitglieder es prüfen, auch bei
  einer Einladung, dass die App jedes Mitglieds es hat und dass es nichts zusätzlich verschlüsselt. Toxi zeigt das
  bestehende Passwort nicht an.
- **Peer-Limit:** 1 bis 65 535; wer schon drin ist, bleibt, wenn es sinkt.
- **Ignorieren:** nur auf diesem Gerät, niemand erfährt davon, die eigenen Nachrichten bekommt der Ignorierte
  weiter; es gilt auch nach einem Neustart, bis man es aufhebt oder den Chat löscht; wer die Gruppe verlässt und neu
  beitritt, hat einen neuen Schlüssel und ist nicht mehr ignoriert. Was in der Zeit kam, kommt nicht wieder.
- **Verbindung:** „Trennen“ (mit Rückfrage), solange die Gruppe erreichbar ist; „Erneut verbinden“ in einer
  getrennten Gruppe, für die toxcore keinen Grund gemeldet hat. Nach falschem Passwort, voller Gruppe, nicht
  gefundener Gruppe oder dem Entfernen sagt das Banner im Chat, was geht, weil es dort auf die Privacy ankommt
  (Abschnitt 10). Der Text sagt, dass eine private Gruppe nur über Mitglieder gefunden wird, die die App kannte.
- **Fehler:** jeder `GroupFailure`, den die neuen Aktionen liefern können, als Satz („Nicht geändert: …“) auf
  Englisch und Deutsch. `FAIL_SEND` heißt hier „konnte es nicht an die Gruppe weitergeben“, nicht „Freund offline“
  wie beim Einladen; eine Einstellung, die toxcore übernommen, aber noch niemandem geschickt hat, „Geändert. …“
  (Abschnitt 7).
