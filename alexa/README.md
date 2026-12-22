# Watchify mit Alexa steuern

Ein kleiner, selbst gehosteter Alexa-Skill für Watchify ATV:

| Sag zu Alexa | Was passiert |
|---|---|
| „Alexa, sag Watchify, schalte auf ZDF“ | schaltet auf den Sender (Jellyfin-Live-TV, eigene TV-Listen, Pluto TV, Samsung TV Plus, Rakuten TV) |
| „Alexa, sag Watchify, spiele den Film Inception“ | sucht den Film in Jellyfin und spielt ihn ab (ab der gemerkten Stelle) |
| „Alexa, sag Watchify, spiele die Serie Dark“ | nächste Folge der Serie |
| „Alexa, sag Watchify, pause“ · „… weiter“ · „… beende den Film“ | Wiedergabe steuern |
| „Alexa, sag Watchify, lauter“ · „… drei Stufen leiser“ · „… Lautstärke auf 20“ | Lautstärke¹ |
| „Alexa, sag Watchify, Ton aus“ · „… Ton an“ | Stummschalten¹ |
| „Alexa, sag Watchify, schalte aus“ | Fernseher aus¹ |
| „Alexa, sag Watchify, das ist das Wohnzimmer“ · „… welcher Raum ist das?“ | diesen Echo einem Fernseher zuordnen (siehe [Mehrere Fernseher](#7-mehrere-fernseher--räume)) |

¹ nur mit Home Assistant (siehe unten). Ist der Fernseher aus oder läuft eine andere App, schaltet Home Assistant
ihn ein, startet Watchify und führt den Befehl danach aus.

**English:** a self-hosted Alexa skill (German voice model) that switches channels, plays Jellyfin movies, pauses,
stops, changes the volume and turns the TV on/off. The setup below works the same for other languages – translate
the samples in `interaction-model-de-DE.json` and create the skill in your language.

## So funktioniert es

```
Echo ──► Amazon ──HTTPS──► Reverse-Proxy ──► alexa-watchify (Docker) ──► Jellyfin ──► Watchify ATV
                                                         └──────────────► Home Assistant (Ein/Aus, Lautstärke)
```

Der Dienst prüft bei jeder Anfrage die Signatur von Amazon, den Zeitstempel und die Skill-ID – fremde Anfragen
werden abgewiesen. Den Fernseher erreicht er über die Jellyfin-Sitzung der App, deshalb braucht es:

- **Watchify ATV ab tt.56**, angemeldet an einem **Jellyfin-Server** (auch Sender aus eigenen TV-Listen werden so
  umgeschaltet),
- einen Docker-Host im selben Netz wie Jellyfin,
- eine öffentlich erreichbare **HTTPS-Adresse** (Port 443, gültiges Zertifikat), z. B. `https://alexa.example.com`,
- ein kostenloses **Amazon-Entwicklerkonto mit demselben Amazon-Konto, mit dem dein Echo angemeldet ist**.
  Der Skill bleibt privat (Entwicklungsmodus) – er muss nicht veröffentlicht oder zertifiziert werden.

## 1. Jellyfin-API-Schlüssel

Jellyfin → Dashboard → **API-Schlüssel** → **+** → Name z. B. `alexa-watchify` → Schlüssel kopieren.

## 2. Skill in der Amazon-Entwicklerkonsole anlegen

1. <https://developer.amazon.com/alexa/console/ask> öffnen und mit dem Amazon-Konto deines Echos anmelden.
2. **Create Skill**
   - *Skill name:* `Watchify`
   - *Primary locale:* **German (DE)**
   - *Type of experience:* **Other** → *Model:* **Custom** → *Hosting:* **Provision your own**
   - *Template:* **Start from Scratch** → **Create Skill**
3. Links **Build → Interaction Model → JSON Editor**: den Inhalt von
   [`interaction-model-de-DE.json`](interaction-model-de-DE.json) komplett einfügen (vorhandenen Text ersetzen)
   → **Save**.
   Der Aufrufname ist `watchify` („Alexa, sag Watchify …“, „Alexa, öffne Watchify“). Wer ihn ändern will, passt
   `invocationName` an (nur Kleinbuchstaben, mindestens zwei Wörter oder ein Fantasiewort).
4. Links **Endpoint**:
   - **HTTPS** wählen,
   - *Default Region:* deine Adresse, z. B. `https://alexa.example.com/`,
   - Zertifikat: *„My development endpoint has a certificate from a trusted certificate authority“* (Let's Encrypt
     zählt dazu) bzw. *„… is a sub-domain of a domain that has a wildcard certificate …“* bei einem
     Wildcard-Zertifikat,
   - **Save Endpoints**.
5. Oben **Build skill** (bzw. **Build Model**) klicken und warten, bis *„Build successful“* erscheint.
6. **Skill-ID kopieren:** steht auf der Endpoint-Seite oben (`amzn1.ask.skill.…`) oder in der Skill-Liste unter
   *Copy Skill ID*.

## 3. Dienst starten

```sh
mkdir alexa-watchify && cd alexa-watchify
curl -LO https://raw.githubusercontent.com/tbreitha/watchify-atv/main/alexa/compose.yaml
curl -L -o .env https://raw.githubusercontent.com/tbreitha/watchify-atv/main/alexa/env.beispiel
chmod 600 .env
nano .env            # SKILL_ID, JF_URL, JF_API_KEY (und optional Home Assistant) eintragen
docker compose up -d --build
docker compose logs -f
```

[`compose.yaml`](compose.yaml) baut das Image direkt aus diesem Ordner auf GitHub; [`env.beispiel`](env.beispiel)
erklärt alle Einstellungen. Wer lieber lokal baut: Ordner klonen und in `compose.yaml` `build: .` eintragen.

## 4. HTTPS-Weiterleitung

Im Reverse-Proxy eine (Sub-)Domain auf `http://<docker-host>:8795` weiterleiten, zum Beispiel mit Caddy:

```
alexa.example.com {
    reverse_proxy 192.168.1.5:8795
}
```

Nginx Proxy Manager, Traefik oder ein Cloudflare Tunnel funktionieren genauso. Wichtig:

- Amazon schickt die Anfragen aus **AWS-Rechenzentren** (u. a. Irland und USA). Geo-Sperren, AWS-/Bot-Sperrlisten
  oder ein „Bot-Schutz“ mit Captcha-Seite müssen für diese Adresse aus sein – sonst bekommt Alexa eine Sperrseite
  statt der Antwort und sagt nur „Beim Antworten des Skills ist ein Problem aufgetreten“.
- Nur `POST /` wird gebraucht; ein Aufruf im Browser zeigt absichtlich nichts Sinnvolles.

## 5. Testen

1. In der Konsole Reiter **Test** → oben *Skill testing is enabled in:* **Development**.
2. In das Feld links tippen: `sag watchify schalte auf das erste` (Watchify muss auf dem Fernseher laufen).
3. Unten erscheinen *JSON Input* und *JSON Output*. Bleiben sie leer, kommt Amazon nicht bis zum Dienst
   (Adresse, Zertifikat, Sperren prüfen); `docker compose logs` zeigt jede angekommene Anfrage.
4. Danach am Echo: **„Alexa, sag Watchify, schalte auf ZDF“**. Der Skill ist auf allen Echos des Kontos sofort
   verfügbar, auf dem Smartphone in der Alexa-App unter *Skills → Deine Skills → Entwickler*.

## 6. Optional: Home Assistant (Ein/Aus, Lautstärke, Einschalten)

1. In Home Assistant die Integration **Android TV Remote** für den Fernseher einrichten. Sie legt
   `remote.<name>` und `media_player.<name>` an.
2. Profil → Sicherheit → **Langlebiges Zugriffstoken** erstellen.
3. In `.env` `HA_URL`, `HA_TOKEN`, `HA_REMOTE`, `HA_PLAYER` eintragen und `docker compose up -d` ausführen.

Ist der Fernseher aus oder eine andere App vorne, schaltet der Dienst ihn ein und öffnet Watchify über den Startlink
`watchify://sender/<Name>` bzw. `watchify://start`; Alexa sagt dann „Ich schalte den Fernseher ein …“. Den Startlink
kann man auch selbst in Home Assistant nutzen, z. B. als Skript:

```yaml
action: remote.turn_on
target:
  entity_id: remote.wohnzimmer_tv
data:
  activity: watchify://sender/Das Erste
```

## 7. Mehrere Fernseher / Räume

Jeder Echo (auch Dot, Show, Fire TV Cube) schickt Alexa eine feste Geräte-ID mit. Der Dienst merkt sich, welcher Echo
welchen Fernseher steuert – so schaltet der Echo im Wohnzimmer den Wohnzimmer-Fernseher um und der Dot im
Schlafzimmer den im Schlafzimmer.

1. In `.env` den ersten Fernseher benennen und eindeutig machen: `RAUM=Wohnzimmer`, `JF_DEVICE=<Gerätename>`
   (Jellyfin → Dashboard → Aktivität), dazu wie gehabt `HA_REMOTE`/`HA_PLAYER`.
2. Jeden weiteren Fernseher als eigene Zeile eintragen:
   `RAUM_SCHLAFZIMMER=jf=<Gerätename>,remote=remote.<…>,player=media_player.<…>` – dann `docker compose up -d`.
   Im Log steht beim Start z. B. `Räume: Wohnzimmer (Standard), Schlafzimmer`.
3. An jedem Echo einmal sagen: **„Alexa, sag Watchify, das ist das Schlafzimmer“**. Prüfen mit
   „Alexa, sag Watchify, welcher Raum ist das?“

Die Zuordnung liegt im Docker-Volume `daten` (`/data/echos.json`) und überlebt Updates. Echos ohne Zuordnung steuern
den Standard-Raum (`RAUM`).

## Fehlersuche

| Problem | Lösung |
|---|---|
| Alexa: „Watchify ist auf dem Fernseher gerade nicht geöffnet“ | Watchify starten (oder Home Assistant einrichten); in Jellyfin muss unter *Aktivität* eine Sitzung „Watchify ATV“ zu sehen sein |
| Falscher Fernseher reagiert | Echo zuordnen („das ist das Wohnzimmer“), `JF_DEVICE` bzw. `jf=` muss genau dem Gerätenamen in Jellyfin entsprechen |
| „Ich konnte mir das nicht merken“ | Das Volume für `/data` fehlt oder ist nicht beschreibbar (der Dienst läuft als Benutzer 65532) |
| „Ich habe … nicht gefunden“ | Titel so sagen, wie er in Jellyfin heißt; der Jellyfin-Benutzer der TV-Sitzung muss den Film sehen dürfen |
| Log: „Abgelehnt: Zeitstempel zu alt“ | Uhrzeit des Docker-Hosts prüfen (NTP) |
| Log: „Abgelehnt: …“ mit Signatur-/Zertifikatsfehler | Der Proxy darf den Anfrage-Body nicht verändern; `VERIFY=0` nur kurz zum lokalen Testen |
| Log: „Abgelehnt: fremde Skill-ID …“ | `SKILL_ID` in `.env` mit der Konsole vergleichen |
