# Watchify ATV – IPTV Player & Jellyfin Client for Android TV, Google TV and Fire TV

**Standalone IPTV player** for M3U/M3U8 playlists with XMLTV EPG – no server, no account – plus a full
**Jellyfin client** with a set-top-box style live TV experience.

![Watchify ATV – IPTV player with M3U playlists, EPG and live TV for Android TV, Google TV and Fire TV](docs/social-preview.png)

**Download:** [latest release](https://github.com/tbreitha/watchify-atv/releases/latest) (`Watchify-ATV_<version>.apk`) ·
Sister projects: [Watchify for Android Auto](https://github.com/tbreitha/watchify-aa) ·
[Jellyfin Tuner-Tags server](https://github.com/tbreitha/jellyfin-tuner-tags)

## About (English)

### 📺 Standalone IPTV player
- Plays your own **IPTV playlists (M3U / M3U8, HLS)** directly – **no Jellyfin server, no account, no backend**.
- Playlist groups become categories; channels show logo, number, the current and next programme with progress.
- **EPG / TV guide** from the playlist's XMLTV address (`url-tvg` / `x-tvg-url`, also `.xml.gz`) or from a separate
  EPG address you enter yourself.
- Add a playlist by scanning a **QR code** with your phone (a small web page served by the TV) or type it in with the
  remote – separate fields for name, playlist address and (optional) EPG address.
- Edit playlists (name, M3U, EPG), change their order, **back up and restore** all playlists and favourites as a file.
- **Favourites and recently watched** across all sources (own playlists, Pluto TV, Samsung TV Plus, Rakuten TV) –
  hold OK on a channel to add it.
- Channel list and guide over the running picture, programme details, last-channel button (double OK).
- Free streaming channels from **Pluto TV, Samsung TV Plus and Rakuten TV** built in.
- The app ships **no channel lists** of its own – it plays what you add.

### 🎬 Jellyfin client
- Based on the official [Jellyfin for Android TV](https://github.com/jellyfin/jellyfin-androidtv) app (0.20.1).
- Live TV like a set-top box: channel list and **EPG** over the running picture, info bar, channel +/−, number keys,
  **timeshift**, **multiview**, recording from the guide.
- Works best with the [Jellyfin Tuner-Tags](https://github.com/tbreitha/jellyfin-tuner-tags) server (channel lists by
  tuner tag, fallback channels), but also with a normal Jellyfin server – and **without any server at all**.
- Installs **next to** the official app (own app id `de.koweco.jellyfin.tv`), built-in update check.

### 🗣️ Alexa voice control
- *„Alexa, sag Watchify, schalte auf ZDF“* – switch channels, play Jellyfin movies and series, pause, resume, stop,
  change the volume and turn the TV on/off with an Amazon Echo.
- Small self-hosted skill service (Docker) with step-by-step setup for the Amazon developer console:
  **[alexa/](alexa/)** – the skill stays private, no publishing or certification needed.

*Keywords: IPTV player, IPTV client, M3U player, M3U8 player, standalone IPTV app, Android TV IPTV, Google TV IPTV,
Fire TV IPTV, Fire Stick IPTV, Alexa, Echo voice control, Jellyfin client, Jellyfin Android TV, EPG, XMLTV, TV guide, live TV, HLS, Pluto TV,
Samsung TV Plus, Rakuten TV, Kotlin, Jetpack Compose.*

---

## Über die App (Deutsch)

![Obere Leiste von Watchify ATV: Startseite, Suche, Live TV, Multiview, TV-Listen (markiert), Pluto TV, Samsung TV Plus, Rakuten TV](docs/screenshots/watchify-atv-leiste.png)

**Watchify ATV** (früher Moviefy ATV bzw. Jellyfin TT) für Android TV, Google TV und Fire TV – Bedienung mit der
Fernbedienung, Live TV wie beim Sat-Receiver, ein **eigener IPTV-Player für M3U-Listen**, dazu Pluto TV, Samsung TV Plus
und Rakuten TV. Läuft auch **ganz ohne Jellyfin-Server**.

Basiert auf [Jellyfin for Android TV](https://github.com/jellyfin/jellyfin-androidtv) 0.20.1 und nutzt die
Erweiterungen des Servers [Jellyfin Tuner-Tags](https://github.com/tbreitha/jellyfin-tuner-tags). **Eine App für alle
Geräte:** auf dem Fernseher die TV-Oberfläche, auf Handy und Tablet (Touch) die Weboberfläche des Servers im Vollbild.
Wird **neben** der offiziellen App installiert (eigene App-Kennung `de.koweco.jellyfin.tv`).

### TV-Listen – eigener IPTV-Player für M3U-Listen

| | |
|---|---|
| ![TV-Listen: Gruppen der Liste als Kategorien, Sender mit Logo, laufender und nächster Sendung](docs/screenshots/watchify-atv-tv-listen.png) | ![TV-Listen verwalten: Liste per QR-Code mit dem Handy oder am Fernseher eintragen](docs/screenshots/watchify-atv-tv-listen-verwalten.png) |
| Eigene Senderliste mit Programm | Liste per QR-Code oder Fernbedienung eintragen |

- **„TV-Listen“** steht als erster Knopf in der oberen Leiste und ist beim Start der App markiert – einmal OK und das
  eigene Fernsehen läuft.
- Spielt **eigene M3U-Listen** direkt vom Stream ab, ohne Umweg über einen Server. Die Gruppen der Liste werden zu
  Kategorien, die Sender erscheinen mit Logo, Nummer, laufender Sendung, Fortschritt und nächster Sendung.
- **Programm (EPG)** aus der in der Liste angegebenen XMLTV-Adresse (`url-tvg` bzw. `x-tvg-url`, auch gepackt als `.gz`)
  – oder aus einer **eigenen EPG-Adresse**, falls die Liste keine mitbringt oder deren EPG gerade nicht geht
  (bei der Liste unter „TV-Listen verwalten“ eintragen).
- **Liste eintragen ohne Tipperei:** QR-Code mit dem Handy scannen – es öffnet sich eine kleine Seite, die direkt vom
  Fernseher kommt; dort Name, M3U-Adresse und optional die EPG-Adresse in je eine Zeile einfügen, fertig. Am Fernseher
  geht es genauso mit drei Feldern (Name, M3U, EPG).
- Mehrere Listen gleichzeitig; verwalten über „TV-Listen verwalten“ am Ende der Kategorien: **OK auf eine Liste** =
  bearbeiten (Name, M3U, EPG), **nach oben / nach unten** verschieben (bestimmt die Reihenfolge der Kategorien) oder
  löschen – am Fernseher und auf der Handy-Seite.
- **Sichern / Wiederherstellen:** Auf der Handy-Seite lassen sich alle TV-Listen samt Favoriten als Datei herunterladen
  und wieder einspielen (ergänzen oder ersetzen) – z. B. für einen zweiten Fernseher oder nach einer Neuinstallation.
- Die App bringt **keine eigenen Senderlisten** mit – sie spielt nur ab, was man selbst einträgt.

### Kostenlose Sender

![Samsung TV Plus in Watchify ATV: Kategorien und Sender mit Programm](docs/screenshots/watchify-atv-samsung.png)

- **Pluto TV**, **Samsung TV Plus** und **Rakuten TV** haben je einen eigenen Knopf in der oberen Leiste:
  Kategorien links (eigenes Symbol je Kategorie), Sender rechts mit Logo, laufender Sendung, Restzeit und Fortschritt.
  Die Streams kommen direkt vom Anbieter.

### Favoriten und zuletzt gesehen

- Eigener Knopf **„Favoriten“** (Stern) in der oberen Leiste: oben die Favoriten, darunter die zuletzt gesehenen Sender
  – gemischt aus TV-Listen, Pluto TV, Samsung TV Plus und Rakuten TV, jeweils mit laufendem Programm.
- **OK lang drücken** (oder die Menü-Taste) auf einem Sender – in der Liste oder beim Schauen – nimmt ihn in die
  Favoriten auf bzw. wieder heraus; Favoriten tragen einen ★.

### Fernsehen wie beim Receiver – auch bei TV-Listen und den kostenlosen Sendern

| | |
|---|---|
| ![Senderliste links über dem laufenden Bild, rechts das Programm des markierten Senders](docs/screenshots/watchify-atv-senderliste-programm.png) | ![Sendungsdetails mit dem ganzen Beschreibungstext](docs/screenshots/watchify-atv-sendungsdetails.png) |
| ◀ Senderliste, ▶ Programm – das Bild läuft weiter | OK auf eine Sendung: Details mit ganzem Text |

- **▲▼** bzw. Kanal +/− schaltet innerhalb der Kategorie, **OK** blendet die Info ein.
- **◀** öffnet die Senderliste über dem laufenden Bild, **▶** zeigt das Programm des markierten Senders.
- **OK auf einer Sendung** öffnet die Details mit Zeit, Titel, Episode, Fortschritt und dem ganzen Beschreibungstext;
  bei laufenden Sendungen schaltet OK direkt um.
- **2× OK schnell hintereinander** springt zum zuletzt gesehenen Sender – und wieder zurück.

### Live TV vom Jellyfin-Server
- **Kanalansicht:** Senderlogos im 5:3-Format, laufende Sendung mit Uhrzeit und Fortschritt; nach dem Schauen steht der
  Fokus wieder auf dem zuletzt gesehenen Sender.
- **Tasten beim Fernsehen:** OK = Infokasten, ▲▼ = Sender wechseln, ◀ = Senderliste, ▶ = Player-Leiste,
  Zurück = beenden. **Kanal +/−** schaltet in der gewählten Liste weiter, **0** springt zum zuletzt gesehenen Sender,
  **Zifferntasten** wählen die Sendernummer.
- **Senderliste links** über dem laufenden Bild: Logo, laufende und nächste Sendung; ▶ öffnet das **Programm (EPG)**
  des markierten Senders, OK auf einer Sendung zeigt die **Sendungsdetails**.
- Aus den Sendungsdetails: **umschalten**, **erinnern** (Hinweis kurz vor Beginn), **aufnehmen** bzw.
  **Serie aufnehmen** über den DVR des Servers.
- **Infoleiste** nach jedem Umschalten: Logo, Nummer und Name, laufende Sendung mit Fortschritt, nächste Sendung,
  gewählte Liste und Uhrzeit.
- **Timeshift:** Live TV anhalten und innerhalb der laufenden Sitzung zurückspulen.
- **Schnelles Umschalten:** Die Nachbarsender werden im Hintergrund vorbereitet.
- **Senderliste wählen** (Tuner-Tags des Servers, z. B. IPTV/SAT) – Kanäle, Guide und Übersicht zeigen nur diese Liste.
- **Multiview:** zwei Sender nebeneinander, ◀ ▶ wechselt Bild und Ton, OK öffnet die Senderauswahl mit Logo und EPG.
- **Ausweichsender** über den Server (Schalter in den Live-TV-Einstellungen des Servers).

### Sprachsteuerung mit Alexa
- **„Alexa, sag Watchify, schalte auf ZDF“** – auch Sender aus eigenen TV-Listen, Pluto TV, Samsung TV Plus und
  Rakuten TV.
- **„… spiele den Film Inception“**, **„… spiele die Serie Dark“** (nächste Folge), **„… pause“**, **„… weiter“**,
  **„… beende den Film“**.
- Mit Home Assistant (Integration „Android TV Remote“) zusätzlich **„… lauter / leiser / Lautstärke auf 20“**,
  **„… Ton aus“** und **„… schalte aus“** – ist der Fernseher aus, schaltet Alexa ihn ein, startet Watchify und
  danach den Sender oder Film.
- Eigener kleiner Skill-Dienst für Docker, der Skill bleibt privat (kein Veröffentlichen nötig). Compose-Datei,
  Sprachmodell und Schritt-für-Schritt-Anleitung für die Amazon-Entwicklerkonsole: **[alexa/](alexa/)**.
- Voraussetzung: Watchify ab tt.56, angemeldet an einem Jellyfin-Server.

### Auch ohne Jellyfin-Server
- **Kein Server eingetragen:** Die App startet direkt mit TV-Listen, Pluto TV, Samsung TV Plus und Rakuten TV.
- **Server eingetragen, aber nicht erreichbar** (z. B. unterwegs): gleicher Bereich mit kurzem Hinweis; „Erneut
  verbinden“ oben rechts meldet mit der letzten Anmeldung wieder an.
- Einen Server kann man jederzeit später eintragen – ab dem nächsten Start geht es dann wieder mit ihm los.

### Sonstiges
- Obere Leiste mit farbigen Symbolkacheln (Startseite, Suche, Live TV, Multiview, TV-Listen, Favoriten, Pluto TV,
  Samsung TV Plus, Rakuten TV); der Name erscheint beim Markieren, das gerade offene Angebot hat einen orangen Strich.
- **Leiste anordnen:** Einstellungen → „Obere Leiste“ – Häkchen = Knopf ein-/ausblenden, OK lang (oder Menü-Taste)
  hebt einen Knopf an, ▲▼ verschiebt ihn. Direkt in der Leiste: OK lang auf einen Knopf, dann ◀▶, OK legt ihn ab.
  Startseite, Suche und Einstellungen bleiben fest; „Standard wiederherstellen“ setzt alles zurück.
- Wechselnde Film- und Serien-Hintergründe, wenn ein Element kein eigenes Hintergrundbild hat.
- **Update-Funktion:** sucht beim Start (höchstens alle 12 Stunden) und unter Einstellungen → „Nach Updates suchen“
  in den [Releases](https://github.com/tbreitha/watchify-atv/releases) nach einer neueren Version.

## Installation

`Watchify-ATV_<version>.apk` aus den [Releases](https://github.com/tbreitha/watchify-atv/releases) auf den Fernseher
bringen (USB-Stick mit Dateimanager, „Downloader“-App oder `adb install Watchify-ATV_<version>.apk`) und installieren;
„Unbekannte Quellen“ muss für die installierende App erlaubt sein. Updates danach direkt aus der App.

Bis Version tt.41 lagen die Releases im Repo [jellyfin-tuner-tags](https://github.com/tbreitha/jellyfin-tuner-tags);
ab tt.42 sucht die App hier.

## Selbst bauen

```sh
git clone https://github.com/tbreitha/watchify-atv.git
cd watchify-atv
REV=<n> ABLAGE=- packaging-tt/baue-apk.sh
```

Benötigt: JDK 21, Android-SDK und einen eigenen Signierschlüssel.

## Grundlage, Marken und Lizenz

Basiert auf [Jellyfin for Android TV](https://github.com/jellyfin/jellyfin-androidtv) – vielen Dank an das
Jellyfin-Team. Dies ist keine offizielle Jellyfin-App; Fehler bitte hier melden, nicht beim Jellyfin-Projekt.

Screenshots vom Fernseher-Emulator; die TV-Listen-Bilder zeigen eine Beispielliste mit öffentlich-rechtlichen Sendern,
im Hintergrund läuft ein Testbild. Pluto TV, Samsung TV Plus und Rakuten TV sind Marken ihrer jeweiligen Inhaber;
Watchify ist kein offizieller Client dieser Dienste.

Lizenz: GPL-2.0 wie das Original, siehe [LICENSE](LICENSE).
