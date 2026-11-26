"""Card b9812a3d (Olaf 26.11.: „lidio listet die podcasts auf. das ist aber eine musik app … ein podcast reiter … hörbücher auch
in einen eigenen reiter“, like Android's Spoken.kt): podcasts and audio books apart from the music. Kept on this computer: which
titles are spoken word (they stay out of the history), where listening stopped and what was heard – so „Fortsetzen“ works
without the network; the server gets the place too (every device goes on from there)."""
import datetime
import json
import os
import re
import threading
import time
from dataclasses import dataclass, field

from gi.repository import GLib


@dataclass
class Library:
    id: str
    name: str
    kind: str               # "podcasts" | "books"


@dataclass
class Episode:
    track: object
    played: bool = False
    position: int = 0       # seconds
    date: float | None = None   # epoch seconds (podcasts)


@dataclass
class Show:
    id: str
    title: str
    author: str
    cover_id: str | None = None
    episodes: list = field(default_factory=list)

    @property
    def newest(self):
        return max((e.date or 0 for e in self.episodes), default=0)


def clean_title(title):
    """„2026-11-21 - #1 Dieser Fall“ → „#1 Dieser Fall“ (the date stands above the title)."""
    return re.sub(r"^\d{4}-\d{2}-\d{2}\s*[-–_]\s*", "", title or "") or title


def date_of(premiere, path, created):
    """The server's premiere date, else the date in the file name, else when it came on the server (epoch seconds, UTC)."""
    for text in (premiere, os.path.basename(path or ""), created):
        m = re.search(r"(\d{4})-(\d{2})-(\d{2})", text or "")
        if m:
            try:
                return datetime.datetime(int(m[1]), int(m[2]), int(m[3]), tzinfo=datetime.timezone.utc).timestamp()
            except ValueError:
                pass
    return None


def order(kind, episodes):
    """Podcasts newest first; books by part, chapter number, then path."""
    if kind == "podcasts":
        return sorted(episodes, key=lambda e: (-(e.date or 0), e.track.title))
    return sorted(episodes, key=lambda e: (e.track.disc or 1, e.track.number if e.track.number is not None else 1 << 30,
                                           getattr(e.track, "path", None) or e.track.title))


def minutes(seconds):
    from .i18n import _
    return _("{n} Min.", n=max(1, int(seconds // 60)))


class Store:
    """The places and heard marks on this computer, a small JSON file (written at most every few seconds)."""

    def __init__(self, path=None):
        self.path = path or os.path.join(GLib.get_user_data_dir(), "lidio", "gesprochen.json")
        try:
            with open(self.path, encoding="utf-8") as f:
                d = json.load(f)
        except (OSError, ValueError):
            d = {}
        self.ids = set(d.get("ids", []))
        self.places = dict(d.get("orte", {}))
        self.heard = dict(d.get("gehoert", {}))
        self.kinds = {k: set(v) for k, v in d.get("arten", {}).items()}
        self._lock = threading.Lock()

    def save(self):
        with self._lock:
            d = {"ids": sorted(self.ids), "orte": self.places, "gehoert": self.heard, "arten": {k: sorted(v) for k, v in self.kinds.items()}}
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            tmp = self.path + ".neu"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(d, f)
            os.replace(tmp, self.path)

    def mark(self, tracks):
        new = {t.id for t in tracks} - self.ids
        if new:
            self.ids |= new
            self.save()

    def is_spoken(self, track_id):
        return track_id in self.ids

    def is_heard(self, e):
        return self.heard.get(e.track.id, e.played)

    def place(self, e):
        return self.places.get(e.track.id, e.position)

    def resume_at(self, e):
        """From the kept place – from the start when heard, or when only the last 15 s were left."""
        if self.is_heard(e):
            return 0
        at = self.place(e)
        length = e.track.duration or 0
        return 0 if at < 5 or (length and at > length - 15) else at

    def started(self, e):
        return not self.is_heard(e) and self.resume_at(e) > 0

    def set_heard(self, track_id, on):
        self.heard[track_id] = bool(on)
        self.places[track_id] = 0
        self.save()

    def keep_place(self, track_id, seconds):
        self.places[track_id] = int(seconds)

    def next(self, show):
        """„Fortsetzen“: the one begun – else the first not heard (newest for podcasts, first chapter for books)."""
        for i, e in enumerate(show.episodes):
            if self.started(e):
                return i
        for i, e in enumerate(show.episodes):
            if not self.is_heard(e):
                return i
        return None


class Follow:
    """Follows the player: the place kept every 5 s (written every 30 s), sent to the server every minute, at a pause and when the
    title changes; heard once it ran to its last 30 s."""

    def __init__(self, store, player):
        self.store, self.player = store, player
        self.current, self.place, self.length = None, 0, 0
        self.sent, self.written, self.was_playing = 0.0, 0.0, False
        player.listeners.append(lambda what: self.tick())
        GLib.timeout_add_seconds(5, lambda: (self.tick(), True)[1])

    def tick(self, now=None):
        now = now or time.time()
        p = self.player
        t = p.current
        tid = t.id if t else None
        if self.current and self.current != tid:
            self._leave(self.current)
        if not tid or not self.store.is_spoken(tid):
            self.current, self.was_playing = None, False
            return
        if self.current != tid:
            self.current, self.sent = tid, now
        try:
            self.place, self.length = p.position(), p.length()
        except Exception:       # noqa: BLE001 – a player without a stream yet
            return
        if self.place > 0:
            self.store.keep_place(tid, self.place)
        if now - self.written > 30:
            self.store.save(); self.written = now
        if (p.playing and now - self.sent > 60) or (self.was_playing and not p.playing):
            self._send(t, self.place); self.sent = now
            self.store.save(); self.written = now
        self.was_playing = p.playing

    def _leave(self, tid):
        if self.length and self.place > self.length - 30:
            self.store.set_heard(tid, True)
            server = self.player.server
            track = next((t for t in self.player.queue if t.id == tid), None)
            if server is not None and track is not None and hasattr(server, "set_played"):
                threading.Thread(target=lambda: _quiet(server.set_played, track, True), daemon=True).start()
        elif self.place > 0:
            self.store.keep_place(tid, self.place); self.store.save()
        self.current = None

    def _send(self, track, seconds):
        server = self.player.server
        if server is not None and hasattr(server, "save_position"):
            threading.Thread(target=lambda: _quiet(server.save_position, track, seconds), daemon=True).start()


def _quiet(f, *a):
    try:
        f(*a)
    except Exception:       # noqa: BLE001 – best effort
        pass


def start_at(player, seconds, tries=25):
    """Goes to the kept place once the stream knows its length (GStreamer seeks only then)."""
    if seconds <= 0:
        return

    def attempt():
        nonlocal tries
        tries -= 1
        from gi.repository import Gst
        ok, _dur = player.playbin.query_duration(Gst.Format.TIME)
        if ok:
            player.seek(seconds)
            return False
        return tries > 0
    GLib.timeout_add(200, attempt)
