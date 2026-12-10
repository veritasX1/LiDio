"""Card 37c2cccc (R2): planned radio recordings – the same fields and the same counting as limby-aufnahme's liveradio.py on the Pi
and Android's RadioPlans.kt. With the own server (LiDio privat + LiDio-Lader) the plans live there and run with this computer off;
otherwise they live here (~/.config/lidio/radio-plaene.json) and run while LiDio runs."""

import datetime as dt
import json
import os
import time
import uuid
from pathlib import Path


def config_file():
    base = os.environ.get("XDG_CONFIG_HOME") or str(Path.home() / ".config")
    return Path(base) / "lidio" / "radio-plaene.json"


def starts(p, ab, bis):
    """The starts (Unix seconds) of a plan between ab and bis; a running show counts from its start (catching up)."""
    hh, mm = (int(x) for x in p["start"].split(":"))
    dauer = int(p["dauer"]) * 60
    tage = p.get("tage") or []
    grenze = p.get("bis") or {"art": "nie"}
    if not tage:
        try:
            d = dt.date.fromisoformat(p.get("datum") or "")
        except ValueError:
            return []
        t = dt.datetime(d.year, d.month, d.day, hh, mm).timestamp()
        return [t] if ab - dauer < t < bis else []
    out = []
    tag = dt.date.fromtimestamp(ab - dauer) - dt.timedelta(days=1)
    while True:
        t = dt.datetime(tag.year, tag.month, tag.day, hh, mm).timestamp()
        if t >= bis:
            break
        if tag.weekday() in tage and t > ab - dauer:
            if grenze.get("art") == "datum" and tag > dt.date.fromisoformat(grenze["wert"]):
                break
            out.append(t)
        tag += dt.timedelta(days=1)
    if grenze.get("art") == "anzahl":
        out = out[:max(0, int(grenze["wert"]) - int(p.get("erledigt", 0)))]
    return out


def next_start(p, now=None):
    now = now or time.time()
    if p.get("pausiert"):
        return None
    t = starts(p, now, now + 400 * 86400)
    return t[0] if t else None


WEEKDAYS = ("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")


def rhythm(p, _=lambda s, **k: s.format(**k) if k else s):
    tage = p.get("tage") or []
    if not tage:
        try:
            d = dt.date.fromisoformat(p.get("datum") or "")
            wann = f"{_(WEEKDAYS[d.weekday()])} {d:%d.%m.}"
        except ValueError:
            wann = _("einmalig")
    elif len(tage) == 7:
        wann = _("täglich")
    elif tage == [0, 1, 2, 3, 4]:
        wann = _("werktags")
    else:
        wann = ", ".join(_(WEEKDAYS[i]) for i in tage)
    return _("{wann} · {start}, {min} Min.", wann=wann, start=p["start"], min=p["dauer"])


class LocalPlans:
    """The plans on this computer; check() begins what is due (called every 30 s while LiDio runs)."""

    def __init__(self, recorder, path=None):
        self.recorder = recorder
        self.path = Path(path) if path else config_file()
        self.listeners = []
        try:
            self.data = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            self.data = {"plaene": [], "laeufe": []}

    def _save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(".tmp")
        tmp.write_text(json.dumps(self.data, ensure_ascii=False, indent=1), encoding="utf-8")
        os.replace(tmp, self.path)
        for f in list(self.listeners):
            f()

    def plans(self):
        out = []
        for p in self.data["plaene"]:
            q = dict(p); q["naechster"] = next_start(p); q["hier"] = True
            out.append(q)
        return out

    def save(self, p):
        """Saves a plan; returns how many other plans would record at the same time (shown, not refused)."""
        p = dict(p)
        if not p.get("id"):
            p["id"] = uuid.uuid4().hex[:10]
        p.pop("naechster", None); p.pop("hier", None)
        others = [o for o in self.data["plaene"] if o["id"] != p["id"]]
        self.data["plaene"] = others + [p]
        self._save()
        n = next_start(p)
        if not n:
            return 0
        end = n + int(p["dauer"]) * 60
        return sum(1 for o in others if any(t < end for t in starts(o, n, end)))

    def delete(self, pid):
        self.data["plaene"] = [p for p in self.data["plaene"] if p["id"] != pid]
        self._save()

    def check(self, now=None):
        now = now or time.time()
        begun = []
        for p in self.data["plaene"]:
            if p.get("pausiert"):
                continue
            for t in starts(p, now - 60, now + 31):
                end = t + int(p["dauer"]) * 60
                key = f"{p['id']}-{int(t)}"
                if not (t - 30 <= now < end - 30) or key in self.data["laeufe"]:
                    continue
                self.data["laeufe"] = (self.data["laeufe"] + [key])[-200:]
                p["erledigt"] = int(p.get("erledigt", 0)) + 1
                s = p.get("station") or {}
                self.recorder.start(s.get("id") or p["id"], p["sender"], p["url"], p.get("codec") or "", bool(p.get("hls")),
                                    show=p.get("sendung") or p["sender"], ends_at=end, keep=int(p.get("behalten") or 0))
                begun.append(key)
        if begun:
            self._save()
        return begun
