"""Card 33f6d44c point 10/12: a project – content that holds for every medium (title, artist, the track list per side, the
cover, notes) and per part its format and design. Saved as JSON in ~/.local/share/lidio/einleger/, nothing in the net."""

import copy
import json
import os
import time
import uuid

ORDNER = os.path.join(os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share"), "lidio", "einleger")

GESTALTUNG = {
    "papier": "#ffffff",
    "schrift": "Sans",
    "schriftfarbe": "#1d1d1f",
    "cover": {"titel": "unten", "ueberlagerung": "verlauf", "stereo": True, "x": 0.0, "y": 0.0, "zoom": 1.0},
    "ruecken": {"text": "", "position": "mitte", "farbe": "#1d1d1f", "hintergrund": "#ffffff"},
    "klappe": {"layout": "spalten", "zeiten": True, "inhalt": "titel"},
    "etikett": {"liste": True, "cover": False, "buchstabe": True, "notiz": True},     # cassette labels (card points 15–17)
    "felder": [],          # free text fields and own pictures: {"art": "text"|"bild", "x", "y" (mm), "drehen", …}
}


def neu(titel="", interpret="", seiten=None, cover=None, band=""):
    return {
        "version": 1,
        "id": uuid.uuid4().hex[:12],
        "geaendert": time.time(),
        "inhalt": {
            "titel": titel, "interpret": interpret, "band": band, "notiz": "", "datum": "",
            # {"A": [{"titel", "interpret", "dauer"}], "B": […]} – a CD or a free list uses side "A" only
            "seiten": seiten or {"A": [], "B": []},
            "cover": cover,          # path of a picture on this computer (copied from the server or chosen by the user)
        },
        "teile": [{"format": {"id": "jcard-lang-0"}, "gestaltung": copy.deepcopy(GESTALTUNG)}],
    }


def pfad(p):
    return os.path.join(ORDNER, f"{p['id']}.json")


def sichern(p, ziel=None):
    p["geaendert"] = time.time()
    ziel = ziel or pfad(p)
    os.makedirs(os.path.dirname(ziel), exist_ok=True)
    with open(ziel + ".teil", "w", encoding="utf-8") as f:
        json.dump(p, f, ensure_ascii=False, indent=1)
    os.replace(ziel + ".teil", ziel)
    return ziel


def laden(datei):
    with open(datei, encoding="utf-8") as f:
        p = json.load(f)
    if not isinstance(p, dict) or "inhalt" not in p or "teile" not in p:
        raise ValueError("Das ist kein LiDio-Einleger.")
    # Fill in what a newer version added, so old drafts still open
    for t in p["teile"]:
        g = t.setdefault("gestaltung", {})
        for k, v in GESTALTUNG.items():
            if isinstance(v, dict):
                g.setdefault(k, {})
                for k2, v2 in v.items():
                    g[k].setdefault(k2, v2)
            else:
                g.setdefault(k, copy.deepcopy(v))
    return p


def entwuerfe():
    """[(path, title, changed)] newest first."""
    aus = []
    try:
        for n in os.listdir(ORDNER):
            if n.endswith(".json"):
                try:
                    p = laden(os.path.join(ORDNER, n))
                    aus.append((os.path.join(ORDNER, n), p["inhalt"].get("titel") or "–", p.get("geaendert", 0)))
                except (OSError, ValueError, KeyError):
                    continue
    except OSError:
        pass
    return sorted(aus, key=lambda x: -x[2])


def mmss(s):
    s = int(s or 0)
    return f"{s // 60}:{s % 60:02d}"


def seitenlaenge(titel):
    return sum(int(t.get("dauer") or 0) for t in titel)
