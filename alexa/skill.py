#!/usr/bin/env python3
"""
alexa-watchify – eigener Alexa-Skill „Watchify“: steuert die Watchify-ATV-App auf dem Fernseher per Sprache.

  „Alexa, sag Watchify, schalte auf ZDF“        „Alexa, sag Watchify, spiele den Film Inception“
  „Alexa, sag Watchify, pause / weiter / beende den Film“
  „Alexa, sag Watchify, lauter / leiser / Lautstärke auf 20 / Ton aus / Ton an / schalte aus“

Ablauf: Alexa schickt die Anfrage (HTTPS, signiert) an diesen Dienst. Er prüft Signatur, Zeitstempel und Skill-ID,
sucht im Jellyfin-Server die Sitzung der Watchify-ATV-App und schickt ihr den Befehl – zum Umschalten „SendString“
mit „watchify:sender:<Name>“ (die App sucht den Sender selbst: Jellyfin, eigene TV-Listen, Pluto/Samsung/Rakuten),
für Filme/Serien „Play“, für Pause/Weiter/Beenden „Playstate“. Ein/Aus und Lautstärke laufen über Home Assistant.

Umgebung:
  SKILL_ID        Skill-ID aus der Alexa-Entwicklerkonsole (amzn1.ask.skill.…) – Pflicht
  JF_URL          Jellyfin-Adresse, z. B. http://192.168.1.10:8096
  JF_API_KEY      API-Schlüssel (Dashboard → API-Schlüssel)
  JF_DEVICE       optional: Gerätename der TV-Sitzung (sonst die zuletzt aktive Watchify-ATV-Sitzung)
  PORT            Standard 8795
  HA_URL, HA_TOKEN, HA_REMOTE, HA_PLAYER
                  optional (Integration „Android TV Remote“): schaltet den Fernseher ein/aus, regelt die Lautstärke
                  und startet Watchify über den Startlink watchify://, wenn der TV aus ist oder eine andere App vorne läuft
  RAUM            optional: Name des Raums für JF_DEVICE/HA_REMOTE/HA_PLAYER (Standard „Fernseher“)
  RAUM_<NAME>     optional, weitere Fernseher: jf=<Jellyfin-Gerätename>,remote=<remote.…>,player=<media_player.…>
                  Welcher Echo welchen Fernseher steuert, legt man per Sprache fest („sag Watchify, das ist das
                  Wohnzimmer“) – gespeichert in DATA_DIR/echos.json (Standard /data). Echos ohne Zuordnung steuern RAUM.
  HA_APP          Paketname der App (Standard de.koweco.jellyfin.tv)
  VERIFY          1 (Standard) = Alexa-Signatur prüfen; 0 nur für lokale Tests
"""
import base64
import contextvars
import threading
import json
import os
import sys
import time
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SKILL_ID = os.environ.get("SKILL_ID", "").strip()
JF_URL = os.environ.get("JF_URL", "").rstrip("/")
JF_API_KEY = os.environ.get("JF_API_KEY", "").strip()
PORT = int(os.environ.get("PORT", "8795"))
VERIFY = os.environ.get("VERIFY", "1") != "0"
CA_FILE = os.environ.get("CA_FILE", "/etc/ssl/certs/ca-certificates.crt")
MAX_SKEW_S = 150
HA_URL = os.environ.get("HA_URL", "").rstrip("/")
HA_TOKEN = os.environ.get("HA_TOKEN", "").strip()
DATA_DIR = os.environ.get("DATA_DIR", "/data")


def _parse_rooms():
    """Standard-Raum aus JF_DEVICE/HA_REMOTE/HA_PLAYER (Name: RAUM, Standard „Fernseher“), weitere Räume aus
    RAUM_<NAME>=jf=<Jellyfin-Gerätename>,remote=<remote.…>,player=<media_player.…>"""
    rooms = {}
    default = os.environ.get("RAUM", "").strip() or "Fernseher"
    rooms[default] = {"name": default, "jf_device": os.environ.get("JF_DEVICE", "").strip(),
                      "remote": os.environ.get("HA_REMOTE", "").strip(), "player": os.environ.get("HA_PLAYER", "").strip()}
    for key, val in sorted(os.environ.items()):
        if not key.startswith("RAUM_") or not val.strip():
            continue
        name = key[5:].replace("_", " ").title()
        parts = dict(p.split("=", 1) for p in val.split(",") if "=" in p)
        rooms[name] = {"name": name, "jf_device": parts.get("jf", "").strip(),
                       "remote": parts.get("remote", "").strip(), "player": parts.get("player", "").strip()}
    return rooms, default


ROOMS, DEFAULT_ROOM = _parse_rooms()
_room = contextvars.ContextVar("room", default=None)
_echo_lock = threading.Lock()


def room():
    return ROOMS[_room.get() or DEFAULT_ROOM]


def spawn(fn, *args):
    """Hintergrund-Thread, der den Raum der Anfrage behält."""
    ctx = contextvars.copy_context()
    threading.Thread(target=ctx.run, args=(fn, *args), daemon=True).start()


def _echos_file():
    return os.path.join(DATA_DIR, "echos.json")


def load_echos():
    try:
        with open(_echos_file()) as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def save_echo(device_id, room_name):
    with _echo_lock:
        echos = load_echos()
        echos[device_id] = room_name
        tmp = _echos_file() + ".tmp"
        with open(tmp, "w") as f:
            json.dump(echos, f, indent=1)
        os.replace(tmp, _echos_file())


def room_for_device(device_id):
    name = load_echos().get(device_id or "")
    return name if name in ROOMS else DEFAULT_ROOM
HA_APP = os.environ.get("HA_APP", "de.koweco.jellyfin.tv").strip()
WAKE_WAIT_S = 60
SESSION_ACTIVE_S = 1800


def log(*args):
    print(datetime.now().strftime("%Y-%m-%d %H:%M:%S"), *args, flush=True)


# ---------------------------------------------------------------- Signaturprüfung (Alexa-Vorgaben für eigene Endpunkte)

_cert_cache = {}  # URL -> (Zeit, Leaf-Zertifikat)


def _cert_url_ok(url):
    u = urllib.parse.urlsplit(url)
    path = os.path.normpath(u.path)
    return (u.scheme.lower() == "https" and (u.hostname or "").lower() == "s3.amazonaws.com"
            and (u.port in (None, 443)) and path.startswith("/echo.api/"))


def _leaf_for(url):
    from cryptography import x509
    from cryptography.x509.verification import PolicyBuilder, Store
    hit = _cert_cache.get(url)
    if hit and time.time() - hit[0] < 3600:
        return hit[1]
    with urllib.request.urlopen(url, timeout=5) as r:
        pem = r.read()
    certs = x509.load_pem_x509_certificates(pem)
    with open(CA_FILE, "rb") as f:
        store = Store(x509.load_pem_x509_certificates(f.read()))
    # prüft Kette bis zu einer vertrauenswürdigen Wurzel, Gültigkeit und den Namen echo-api.amazon.com (SAN)
    verifier = PolicyBuilder().store(store).build_server_verifier(x509.DNSName("echo-api.amazon.com"))
    verifier.verify(certs[0], certs[1:])
    _cert_cache[url] = (time.time(), certs[0])
    return certs[0]


def verify_request(headers, body):
    from cryptography.hazmat.primitives import hashes
    from cryptography.hazmat.primitives.asymmetric import padding
    url = headers.get("SignatureCertChainUrl", "")
    sig = headers.get("Signature-256", "")
    if not url or not sig or not _cert_url_ok(url):
        raise ValueError("Signatur-Header fehlen oder Zertifikatsadresse ungültig")
    leaf = _leaf_for(url)
    leaf.public_key().verify(base64.b64decode(sig), body, padding.PKCS1v15(), hashes.SHA256())


# ---------------------------------------------------------------- Jellyfin

def jf(method, path, data=None):
    req = urllib.request.Request(JF_URL + path, method=method,
                                 data=json.dumps(data).encode() if data is not None else None)
    req.add_header("Authorization", f'MediaBrowser Token="{JF_API_KEY}"')
    if data is not None:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=4) as r:
        raw = r.read()
        return json.loads(raw) if raw else None


def tv_session():
    sessions = jf("GET", f"/Sessions?ActiveWithinSeconds={SESSION_ACTIVE_S}") or []
    tv = [s for s in sessions
          if "Android TV" in (s.get("Client") or "") and "-tt." in (s.get("ApplicationVersion") or "")
          and (not room()["jf_device"] or (s.get("DeviceName") or "").lower() == room()["jf_device"].lower())]
    tv.sort(key=lambda s: s.get("LastActivityDate") or "", reverse=True)
    return tv[0] if tv else None


def ha(method, path, data=None):
    req = urllib.request.Request(f"{HA_URL}/api/{path}", method=method,
                                 data=json.dumps(data).encode() if data is not None else None)
    req.add_header("Authorization", f"Bearer {HA_TOKEN}")
    req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=5) as r:
        return json.loads(r.read() or b"null")


def watchify_in_front():
    """True/False laut Home Assistant; None = unbekannt (kein HA eingerichtet oder Fehler)."""
    if not (HA_URL and HA_TOKEN and room()["player"]):
        return None
    try:
        st = ha("GET", f"states/{room()["player"]}")
        return st.get("state") not in ("off", "unavailable", "standby") and (st.get("attributes") or {}).get("app_id") == HA_APP
    except Exception as e:
        log("HA-Fehler:", e)
        return None


_wake_locks = {name: threading.Lock() for name in ROOMS}


def jf_time(text):
    """Jellyfin-Zeit („2026-12-22T16:01:13.4915365Z“) als UTC-datetime; ungültig = 1970."""
    import re
    m = re.match(r"(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(?:\.(\d+))?", text or "")
    if not m:
        return datetime.fromtimestamp(0, timezone.utc)
    frac = (m.group(2) or "0")[:6].ljust(6, "0")
    return datetime.fromisoformat(f"{m.group(1)}.{frac}+00:00")


def wake_and_send(command, arg):
    """Fernseher einschalten (falls aus) und Watchify per Startlink watchify://<befehl>/<arg> öffnen – die App schaltet
    dann selbst auf den gesagten Sender. Wiederholt, bis HA Watchify vorne meldet (beim Hochfahren geht der erste
    Befehl oft verloren). Der Play-Store-Weg (activity = Paketname) startet selbst installierte Apps nicht."""
    lock = _wake_locks[room()["name"]]
    if not lock.acquire(blocking=False):
        log("Einschalten läuft schon – Befehl verworfen:", arg)
        return
    try:
        link = f"watchify://{command}/{urllib.parse.quote(arg)}"
        st = ha("GET", f"states/{room()["player"]}")
        if st.get("state") in ("off", "unavailable", "standby"):
            ha("POST", "services/remote/turn_on", {"entity_id": room()["remote"]})
            log("HA: Fernseher wird eingeschaltet")
        deadline = time.time() + WAKE_WAIT_S
        last_launch = 0.0
        while time.time() < deadline:
            time.sleep(2)
            st = ha("GET", f"states/{room()["player"]}")
            on = st.get("state") not in ("off", "unavailable", "standby")
            app = (st.get("attributes") or {}).get("app_id")
            if app == HA_APP and last_launch:
                log("Watchify ist vorne – schaltet selbst auf", arg)
                return
            if on and time.time() - last_launch > 8:
                ha("POST", "services/remote/turn_on", {"entity_id": room()["remote"], "activity": link})
                last_launch = time.time()
                log("HA: öffne", link, "(vorne war", app, ")")
        log("Watchify kam nach dem Einschalten nicht nach vorne")
    except Exception as e:
        log("Einschalten fehlgeschlagen:", e)
    finally:
        lock.release()


def send(command, arg, check_front=True):
    """True = gesendet; "wake" = Fernseher wird eingeschaltet (Befehl folgt); False = nicht erreichbar."""
    if check_front and watchify_in_front() is False and room()["remote"]:
        spawn(wake_and_send, command, arg)
        return "wake"
    s = tv_session()
    if not s:
        if room()["remote"] and HA_TOKEN:
            spawn(wake_and_send, command, arg)
            return "wake"
        return False
    jf("POST", f"/Sessions/{s['Id']}/Command",
       {"Name": "SendString", "Arguments": {"String": f"watchify:{command}:{arg}"}})
    log("Befehl an", s.get("DeviceName"), ":", command, arg)
    return True


# ---------------------------------------------------------------- Filme/Serien, Wiedergabe, Lautstärke

def fold(text):
    """Vergleichsform: klein, ohne Akzente/Umlaut-Punkte, ohne Klammerzusätze und Satzzeichen."""
    import re
    import unicodedata
    t = re.sub(r"[(\[][^)\]]*[)\]]", " ", (text or "").lower()).replace("ß", "ss").replace("&", " und ")
    t = "".join(c for c in unicodedata.normalize("NFD", t) if unicodedata.category(c) != "Mn")
    return " ".join(re.sub(r"[^\w]+", " ", t).split())


def title_score(query, name):
    q, n = fold(query), fold(name)
    qc, nc = q.replace(" ", ""), n.replace(" ", "")
    if not qc or not nc:
        return 0
    for art in ("der ", "die ", "das ", "the "):
        q2 = q[len(art):] if q.startswith(art) else q
        n2 = n[len(art):] if n.startswith(art) else n
        if q2.replace(" ", "") == n2.replace(" ", ""):
            return 100
    if nc.startswith(qc):
        return 85 - min(20, len(nc) - len(qc))
    if f" {q} " in f" {n} ":
        return 72
    if len(qc) >= 4 and qc in nc:
        return 60
    return 0


def find_media(user_id, query, series_only=False):
    """Bester Film bzw. beste Serie zum Titel (Jellyfin-Suche + eigener Vergleich); None = nichts Passendes."""
    types = "Series" if series_only else "Movie,Series"
    items = (jf("GET", f"/Users/{user_id}/Items?Recursive=true&IncludeItemTypes={types}&Limit=40"
                       f"&Fields=UserData&SearchTerm={urllib.parse.quote(query)}") or {}).get("Items") or []
    if not items and " " in query:  # Spracherkennung trennt manchmal falsch – nur das längste Wort suchen
        word = max(query.split(), key=len)
        items = (jf("GET", f"/Users/{user_id}/Items?Recursive=true&IncludeItemTypes={types}&Limit=60"
                           f"&Fields=UserData&SearchTerm={urllib.parse.quote(word)}") or {}).get("Items") or []
    scored = sorted(((title_score(query, i.get("Name")), i) for i in items), key=lambda x: -x[0])
    return scored[0][1] if scored and scored[0][0] >= 55 else None


def play_media(session, item):
    """Film ab der gemerkten Stelle bzw. Serie mit der nächsten ungesehenen Folge auf dem Fernseher starten."""
    uid = session["UserId"]
    target, ticks = item, (item.get("UserData") or {}).get("PlaybackPositionTicks") or 0
    if item.get("Type") == "Series":
        nxt = (jf("GET", f"/Shows/NextUp?UserId={uid}&SeriesId={item['Id']}&Limit=1&Fields=UserData") or {}).get("Items") or []
        if not nxt:
            nxt = (jf("GET", f"/Shows/{item['Id']}/Episodes?UserId={uid}&Limit=1&Fields=UserData") or {}).get("Items") or []
        if not nxt:
            return False
        target = nxt[0]
        ticks = (target.get("UserData") or {}).get("PlaybackPositionTicks") or 0
    if (target.get("UserData") or {}).get("Played"):
        ticks = 0
    jf("POST", f"/Sessions/{session['Id']}/Playing?PlayCommand=PlayNow&ItemIds={target['Id']}&StartPositionTicks={ticks}")
    log("Abspielen:", target.get("SeriesName") or "", target.get("Name"), "ab", ticks // 10_000_000, "s")
    return True


def wake_then(job, label):
    """Fernseher einschalten + Watchify öffnen (Startlink ohne Sender), auf die frische Jellyfin-Verbindung warten,
    dann job(session) ausführen."""
    lock = _wake_locks[room()["name"]]
    if not lock.acquire(blocking=False):
        log("Einschalten läuft schon – verworfen:", label)
        return
    try:
        start = datetime.now(timezone.utc)
        st = ha("GET", f"states/{room()["player"]}")
        if st.get("state") in ("off", "unavailable", "standby"):
            ha("POST", "services/remote/turn_on", {"entity_id": room()["remote"]})
            log("HA: Fernseher wird eingeschaltet")
        deadline = time.time() + WAKE_WAIT_S
        last_launch = 0.0
        while time.time() < deadline:
            time.sleep(2)
            st = ha("GET", f"states/{room()["player"]}")
            on = st.get("state") not in ("off", "unavailable", "standby")
            app = (st.get("attributes") or {}).get("app_id")
            if app == HA_APP:
                s = tv_session()
                if s and jf_time(s.get("LastActivityDate")) >= start:
                    time.sleep(3)
                    job(s)
                    return
            elif on and time.time() - last_launch > 8:
                ha("POST", "services/remote/turn_on", {"entity_id": room()["remote"], "activity": "watchify://start"})
                last_launch = time.time()
                log("HA: öffne Watchify für", label, "(vorne war", app, ")")
        log("Watchify kam nicht nach vorne / meldete sich nicht:", label)
    except Exception as e:
        log("Einschalten fehlgeschlagen:", e)
    finally:
        lock.release()


def playstate(command):
    """Pause / Unpause / Stop an die laufende Wiedergabe in Watchify."""
    s = tv_session()
    if not s:
        return False
    jf("POST", f"/Sessions/{s['Id']}/Playing/{command}")
    log("Wiedergabe:", command)
    return True


def volume(direction=None, steps=None, level=None, mute=None):
    if mute is not None:
        ha("POST", "services/media_player/volume_mute", {"entity_id": room()["player"], "is_volume_muted": mute})
        return
    if level is not None:
        # androidtv_remote kann kein volume_set – Differenz in Tastendrücke umrechnen (1 Druck = 1 %).
        # Der erste Druck blendet am TV oft nur die Anzeige ein, darum nachmessen und nachregeln.
        spawn(_volume_to, max(0, min(100, level)))
        return
    cmd = "VOLUME_UP" if direction == "up" else "VOLUME_DOWN"
    ha("POST", "services/remote/send_command", {"entity_id": room()["remote"], "command": cmd,
       "num_repeats": max(1, min(20, steps or 5)), "delay_secs": 0.1})


def _volume_to(target):
    try:
        for _ in range(4):
            cur = ((ha("GET", "states/" + room()["player"]) or {}).get("attributes") or {}).get("volume_level")
            if cur is None:
                return
            diff = target - round(cur * 100)
            if not diff:
                return
            _ha_quiet("services/remote/send_command", {"entity_id": room()["remote"],
                      "command": "VOLUME_UP" if diff > 0 else "VOLUME_DOWN",
                      "num_repeats": min(100, abs(diff)), "delay_secs": 0.1})
            time.sleep(1.5)
    except Exception as e:
        log(f"HA-Fehler Lautstärke: {e}")


def _ha_quiet(path, body):
    try:
        req = urllib.request.Request(f"{HA_URL}/api/{path}", method="POST", data=json.dumps(body).encode())
        req.add_header("Authorization", f"Bearer {HA_TOKEN}")
        req.add_header("Content-Type", "application/json")
        urllib.request.urlopen(req, timeout=60).read()
    except Exception as e:
        log(f"HA-Fehler {path}: {e}")


# ---------------------------------------------------------------- Alexa-Antworten

def speak(text, end=True, reprompt=None):
    resp = {"outputSpeech": {"type": "PlainText", "text": text}, "shouldEndSession": end}
    if reprompt:
        resp["reprompt"] = {"outputSpeech": {"type": "PlainText", "text": reprompt}}
    return {"version": "1.0", "response": resp}


NOT_READY = "Watchify ist auf dem Fernseher gerade nicht geöffnet."


def slot(intent, name):
    s = (intent.get("slots") or {}).get(name) or {}
    # Werte aus einem eigenen Slot-Typ (Synonym aufgelöst) bevorzugen, sonst das Gesprochene
    for res in ((s.get("resolutions") or {}).get("resolutionsPerAuthority") or []):
        if (res.get("status") or {}).get("code") == "ER_SUCCESS_MATCH":
            return res["values"][0]["value"]["name"]
    return (s.get("value") or "").strip()


def room_phrase(name):
    return name if name == "Fernseher" else f"im Raum {name}"


def assign_room(req, spoken):
    """„Das ist das Wohnzimmer“ – diesen Echo dem Raum zuordnen (gespeichert in DATA_DIR/echos.json)."""
    device = (((req.get("context") or {}).get("System") or {}).get("device") or {}).get("deviceId") or ""
    if not device:
        return speak("Ich kann dieses Gerät nicht erkennen.")
    if len(ROOMS) == 1:
        return speak("Es ist nur ein Fernseher eingerichtet. Weitere Räume trägt man im Dienst ein.")
    words = [w for w in fold(spoken).split() if w not in ("das", "der", "die", "im", "in", "dem", "den", "raum", "zimmer")]
    want = " ".join(words)
    match = [n for n in ROOMS if fold(n) == want] or [n for n in ROOMS if want and (want in fold(n) or fold(n) in want)]
    if not match:
        return speak(f"Einen Raum {spoken} kenne ich nicht. Eingerichtet sind: {', '.join(ROOMS)}.")
    try:
        save_echo(device, match[0])
    except OSError as e:
        log("Zuordnung nicht gespeichert:", e)
        return speak("Ich konnte mir das nicht merken. Der Datenordner des Dienstes ist nicht beschreibbar.")
    log(f"Echo …{device[-6:]} → {match[0]}")
    return speak(f"Okay, dieses Gerät steuert jetzt den Fernseher {room_phrase(match[0])}.")


def handle(req):
    r = req.get("request") or {}
    kind = r.get("type")
    if kind == "LaunchRequest":
        return speak("Was soll ich tun?", end=False, reprompt="Sag zum Beispiel: schalte auf ZDF, oder: spiele den Film Inception.")
    if kind == "SessionEndedRequest":
        return {"version": "1.0", "response": {}}
    if kind != "IntentRequest":
        return speak("Das kann ich nicht.")
    intent = r.get("intent") or {}
    name = intent.get("name")
    if name == "RaumIntent":
        return assign_room(req, slot(intent, "raum"))
    if name == "WelcherRaumIntent":
        if len(ROOMS) == 1:
            return speak("Es ist nur ein Fernseher eingerichtet, alle Geräte steuern ihn.")
        return speak(f"Dieses Gerät steuert den Fernseher {room_phrase(room()['name'])}. "
                     f"Eingerichtet sind: {', '.join(ROOMS)}.")
    if name == "SenderIntent":
        sender = slot(intent, "sender")
        if not sender:
            return speak("Welcher Sender?", end=False, reprompt="Sag zum Beispiel: schalte auf ZDF.")
        try:
            ok = send("sender", sender)
        except Exception as e:  # Jellyfin nicht erreichbar
            log("Jellyfin-Fehler:", e)
            return speak("Der Jellyfin-Server antwortet gerade nicht.")
        if ok == "wake":
            return speak(f"Ich schalte den Fernseher ein und dann auf {sender}.")
        return speak(f"{sender}." if ok else NOT_READY)
    if name in ("FilmIntent", "SerieIntent"):
        title = slot(intent, "titel")
        if not title:
            return speak("Welcher Film?", end=False, reprompt="Sag zum Beispiel: spiele den Film Inception.")
        try:
            sess = tv_session()
            # Benutzer für die Suche: der der TV-Sitzung (auch wenn sie gerade nicht aktiv ist)
            uid = (sess or {}).get("UserId") or os.environ.get("JF_USER_ID", "")
            if not uid:
                return speak(NOT_READY)
            item = find_media(uid, title, series_only=(name == "SerieIntent"))
            if not item:
                return speak(f"Ich habe {title} nicht gefunden.")
            label = item.get("Name")
            if watchify_in_front() is False and room()["remote"]:
                spawn(wake_then, lambda s, it=item: play_media(s, it), label)
                return speak(f"Ich schalte den Fernseher ein und starte {label}.")
            if not sess:
                return speak(NOT_READY)
            return speak(f"{label}." if play_media(sess, item) else f"Zu {label} habe ich keine Folge gefunden.")
        except Exception as e:
            log("Jellyfin-Fehler:", e)
            return speak("Der Jellyfin-Server antwortet gerade nicht.")
    if name in ("PausierenIntent", "AMAZON.PauseIntent", "WeiterIntent", "AMAZON.ResumeIntent", "BeendenIntent"):
        cmd = {"PausierenIntent": "Pause", "AMAZON.PauseIntent": "Pause", "WeiterIntent": "Unpause",
               "AMAZON.ResumeIntent": "Unpause", "BeendenIntent": "Stop"}[name]
        try:
            ok = playstate(cmd)
        except Exception as e:
            log("Jellyfin-Fehler:", e)
            return speak("Der Jellyfin-Server antwortet gerade nicht.")
        return speak({"Pause": "Pause.", "Unpause": "Weiter.", "Stop": "Beendet."}[cmd] if ok else NOT_READY)
    if name in ("LauterIntent", "LeiserIntent", "LautstaerkeIntent", "StummIntent", "TonAnIntent"):
        if not (HA_URL and HA_TOKEN):
            return speak("Die Lautstärke ist nicht eingerichtet.")
        try:
            num = slot(intent, "wert") or slot(intent, "stufen")
            n = int(num) if num.isdigit() else None
            if name == "LauterIntent":
                volume("up", n)
            elif name == "LeiserIntent":
                volume("down", n)
            elif name == "LautstaerkeIntent":
                if n is None:
                    return speak("Auf welche Lautstärke?", end=False, reprompt="Sag zum Beispiel: Lautstärke auf zwanzig.")
                volume(level=n)
            else:
                volume(mute=(name == "StummIntent"))
            log("Lautstärke:", name, num)
        except Exception as e:
            log("HA-Fehler Lautstärke:", e)
            return speak("Home Assistant antwortet gerade nicht.")
        return speak("Okay.")
    if name == "AusIntent":
        if not (HA_URL and HA_TOKEN and room()["remote"]):
            return speak("Ausschalten ist nicht eingerichtet.")
        try:
            ha("POST", "services/remote/turn_off", {"entity_id": room()["remote"]})
            log("HA: Fernseher aus")
        except Exception as e:
            log("HA-Fehler beim Ausschalten:", e)
            return speak("Home Assistant antwortet gerade nicht.")
        return speak("Fernseher aus.")
    if name == "AMAZON.HelpIntent":
        return speak("Sag zum Beispiel: schalte auf ZDF, spiele den Film Inception, pause, weiter, lauter, oder: schalte aus.",
                     end=False, reprompt="Was soll ich tun?")
    if name in ("AMAZON.StopIntent", "AMAZON.CancelIntent", "AMAZON.NoIntent"):
        return speak("Okay.")
    return speak("Das habe ich nicht verstanden. Sag zum Beispiel: schalte auf ZDF.", end=False, reprompt="Welcher Sender?")


# ---------------------------------------------------------------- HTTP

class Handler(BaseHTTPRequestHandler):
    server_version = "alexa-watchify"

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json;charset=UTF-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.rstrip("/") in ("", "/status"):
            return self._send(200, {"ok": True, "skill_id_gesetzt": bool(SKILL_ID), "jellyfin": bool(JF_URL and JF_API_KEY)})
        self._send(404, {"error": "not found"})

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        try:
            if VERIFY:
                verify_request(self.headers, body)
            req = json.loads(body)
            ts = datetime.strptime(req["request"]["timestamp"], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
            if VERIFY and abs((datetime.now(timezone.utc) - ts).total_seconds()) > MAX_SKEW_S:
                raise ValueError("Zeitstempel zu alt")
            app = ((req.get("session") or {}).get("application") or {}).get("applicationId") \
                or (((req.get("context") or {}).get("System") or {}).get("application") or {}).get("applicationId")
            if SKILL_ID and app != SKILL_ID:
                raise ValueError(f"fremde Skill-ID {app}")
        except Exception as e:
            log("Abgelehnt:", e, "von", self.headers.get("X-Real-IP") or self.client_address[0])
            return self._send(400, {"error": "bad request"})
        r = req.get("request") or {}
        device = (((req.get("context") or {}).get("System") or {}).get("device") or {}).get("deviceId") or ""
        _room.set(room_for_device(device))
        log("Anfrage:", r.get("type"), (r.get("intent") or {}).get("name") or "",
            f"(Echo …{device[-6:]} → {room()['name']})" if len(ROOMS) > 1 or device else "")
        self._send(200, handle(req))


def main():
    if not SKILL_ID and VERIFY:
        log("WARNUNG: SKILL_ID nicht gesetzt – jede signierte Alexa-Anfrage wird angenommen")
    log("Räume:", ", ".join(f"{n} (Standard)" if n == DEFAULT_ROOM else n for n in ROOMS),
        "– Zuordnungen:", len(load_echos()))
    log(f"alexa-watchify auf Port {PORT}, Jellyfin {JF_URL or '(nicht gesetzt)'}, Prüfung {'an' if VERIFY else 'AUS'}")
    ThreadingHTTPServer(("", PORT), Handler).serve_forever()


if __name__ == "__main__":
    sys.exit(main())
