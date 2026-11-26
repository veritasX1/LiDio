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
    # Card 444f277b: the series and the volume (server tags „Reihe: …“, „Band: n“).
    series: str | None = None
    volume: int | None = None
    # Card 444f277b: on „Möchte ich hören“ (the server's favourite mark on the book's folder).
    wanted: bool = False
    # Card 7884e0cc: the blurb – the server's description of the book's folder (the LiDio-Lader fills it in).
    about: str | None = None
    # Card 0ff92dca: the book's genres (German, set on the book's folder by the LiDio-Lader).
    genres: list = field(default_factory=list)

    @property
    def newest(self):
        return max((e.date or 0 for e in self.episodes), default=0)


@dataclass
class SpokenHit:
    """Michelle 26.11.: an audio book or podcast found by the search – it opens the book's or show's page."""
    id: str
    title: str
    author: str
    cover_id: str | None
    kind: str


def plain_text(text):
    """Card 7884e0cc: a server description as plain text – HTML tags and entities out, paragraphs kept."""
    import html
    if not text:
        return None
    t = re.sub(r"(?i)<br\s*/?>|</p>", "\n", text)
    t = html.unescape(re.sub(r"<[^>]+>", "", t))
    return re.sub(r"\n{3,}", "\n\n", t).strip() or None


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


def series_of(tags):
    """Card 444f277b: („Gentle Giants“, 2) from an album's tags „Reihe: Gentle Giants“, „Band: 2“ – (None, None) without."""
    series = volume = None
    for t in tags or []:
        if t.startswith("Reihe: ") and series is None:
            series = t[len("Reihe: "):].strip() or None
        elif t.startswith("Band: ") and volume is None:
            try:
                volume = int(t[len("Band: "):].strip())
            except ValueError:
                pass
    return series, volume


def book_order(shows):
    """Books of a series together and in their order, the others by title among them."""
    return sorted(shows, key=lambda s: ((s.series or s.title).lower(), s.volume or 0, s.title.lower()))


def author_folder(path, library="Hörbücher"):
    """Card 0ff92dca: „Hörbücher/<Autor>/<Buch>“ – the author is the folder above the book's (the tags often name the reader,
    Frankenstein); None when the book lies right in the library."""
    parts = [p for p in (path or "").replace("\\", "/").rstrip("/").split("/") if p]
    if len(parts) < 2:
        return None
    above = parts[-2]
    return None if above.lower() in (library.lower(), "hörbücher") else above.replace("_", " ")


def genre_tags(tags):
    """Card 0ff92dca: „Genre: Fantasy“ → „Fantasy“ (the folder's tags set by the LiDio-Lader)."""
    return list(dict.fromkeys(t[7:].strip() for t in tags if t.startswith("Genre: ") and t[7:].strip()))


def genre_list(shows):
    """Card 0ff92dca: [(genre, how many books)], most first."""
    counts = {}
    for s in shows:
        for g in dict.fromkeys(s.genres or []):
            counts[g] = counts.get(g, 0) + 1
    return sorted(counts.items(), key=lambda x: (-x[1], x[0]))


def author_list(shows):
    """Card 0ff92dca: [(author, books in book order)] by name."""
    groups = {}
    for s in shows:
        if s.author:
            groups.setdefault(s.author, []).append(s)
    return sorted(((a, book_order(b)) for a, b in groups.items()), key=lambda x: x[0].lower())


def series_list(shows):
    """[(name, books in volume order)] by name – the series of these books."""
    groups = {}
    for s in shows:
        if s.series:
            groups.setdefault(s.series, []).append(s)
    return sorted(((name, sorted(books, key=lambda b: (b.volume if b.volume is not None else 1 << 30, b.title.lower())))
                   for name, books in groups.items()), key=lambda x: x[0].lower())


def series_line(show):
    """„Gentle Giants, Band 2“ (or the series alone), None outside a series."""
    from .i18n import _
    if not show.series:
        return None
    return _("{series}, Band {n}", series=show.series, n=show.volume) if show.volume is not None else show.series


def minutes(seconds):
    """Card 675bbc17 (Apple Books): „45 Min.“, „1 Std.“, „8 Std. 59 Min.“ – a book of 9 hours is not „539 Min.“."""
    from .i18n import _
    total = max(1, int(seconds // 60))
    h, m = divmod(total, 60)
    if not h:
        return _("{n} Min.", n=m)
    return _("{h} Std.", h=h) if not m else _("{h} Std. {m} Min.", h=h, m=m)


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
        # Michelle 26.11. (675bbc17): which of them belong to an audio book – the sleep timer says „Buch“, not „Folge“.
        self.books = set(d.get("buecher", []))
        self.places = dict(d.get("orte", {}))
        self.heard = dict(d.get("gehoert", {}))
        self.kinds = {k: set(v) for k, v in d.get("arten", {}).items()}
        # Michelle 26.11. (c16e4957): what did not reach the server while it was out of reach – „p:<id>“ place, „h:<id>“ heard.
        self.owed = dict(d.get("offen", {}))
        # Card 0ff92dca: „Bücher | Reihen | Autoren“ – the last choice (0, 1, 2).
        self.view = d.get("ansicht") if d.get("ansicht") in (0, 1, 2) else 0
        # Card 444f277b: „Möchte ich hören“ changed here, shown at once – the server's mark follows (back when it fails).
        self.wanted = {}
        self._lock = threading.Lock()

    def save(self):
        with self._lock:
            d = {"ids": sorted(self.ids), "buecher": sorted(self.books), "orte": self.places, "gehoert": self.heard, "arten": {k: sorted(v) for k, v in self.kinds.items()},
                 "offen": self.owed, "ansicht": self.view}
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            tmp = self.path + ".neu"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(d, f)
            os.replace(tmp, self.path)

    def mark(self, tracks, book=False):
        ids = {t.id for t in tracks}
        new, new_books = ids - self.ids, (ids - self.books if book else set())
        if new or new_books:
            self.ids |= new
            self.books |= new_books
            self.save()

    def is_spoken(self, track_id):
        return track_id in self.ids

    def is_book(self, track_id):
        return track_id in self.books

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

    def owe(self, key, value):
        """Kept until the server is reached again; the newest place of an episode wins."""
        with self._lock:
            self.owed[key] = value
        self.save()

    def flush(self, server):
        """Sends what was owed (places and heard marks from while the server was out of reach). Off the main thread."""
        if not self.owed or server is None:
            return
        from .servers import Track
        done = []
        for key, value in list(self.owed.items()):
            kind, _sep, tid = key.partition(":")
            if kind == "h":
                ok = _tried(getattr(server, "set_played", None), Track(tid, "", ""), True)
            else:
                ok = _tried(getattr(server, "save_position", None), Track(tid, "", ""), value)
            if ok:
                done.append(key)
        if done:
            with self._lock:
                for key in done:
                    if self.owed.get(key) is not None:
                        self.owed.pop(key, None)
            self.save()

    # ---- card 444f277b (Apple Books): the collections „Möchte ich hören“ and „Beendet“ ----

    def is_wanted(self, show):
        return self.wanted.get(show.id, show.wanted)

    def set_wanted(self, server, show, on, run=None, later=None):
        """At once here; then the favourite mark on the book's folder on the server – taken back when the server refuses."""
        self.wanted[show.id] = bool(on)
        f = getattr(server, "set_favorite_item", None)

        def work():
            if not _tried(f, "album", show.id, bool(on)):
                (later or GLib.idle_add)(lambda: (self.wanted.__setitem__(show.id, not on), False)[1])
        (run or (lambda w: threading.Thread(target=w, daemon=True).start()))(work)

    def is_finished(self, show):
        """Beendet: every chapter heard (Apple Books puts a book there by itself at its end, or by hand)."""
        return bool(show.episodes) and all(self.is_heard(e) for e in show.episodes)

    def set_finished(self, server, show, on, run=None):
        for e in show.episodes:
            self.heard[e.track.id] = bool(on)
            self.places[e.track.id] = 0
        self.save()
        f = getattr(server, "set_played", None)

        def work():
            for e in show.episodes:
                if not _tried(f, e.track, bool(on)) and on:
                    self.owe(f"h:{e.track.id}", 1)
        (run or (lambda w: threading.Thread(target=w, daemon=True).start()))(work)

    def progress(self, show):
        """Card 675bbc17: how far a book is – heard chapters whole, the begun one to its place – as (heard, length) in seconds."""
        total = sum(e.track.duration or 0 for e in show.episodes)
        heard = sum((e.track.duration or 0) if self.is_heard(e) else min(self.resume_at(e), e.track.duration or 0) for e in show.episodes)
        return heard, total

    def progress_text(self, show):
        """„Neu“, „23 %“ or „Beendet“, like the books in Apple Books."""
        from .i18n import _
        if show.episodes and all(self.is_heard(e) for e in show.episodes):
            return _("Beendet")
        heard, total = self.progress(show)
        if heard <= 0 or total <= 0:
            return _("Neu")
        return _("{p} %", p=max(1, min(99, int(heard * 100 // total))))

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
            if track is not None:
                def mark():
                    if _tried(getattr(server, "set_played", None), track, True):
                        self.store.flush(server)
                    else:
                        self.store.owe(f"h:{tid}", 1)
                threading.Thread(target=mark, daemon=True).start()
        elif self.place > 0:
            self.store.keep_place(tid, self.place); self.store.save()
        self.current = None

    def _send(self, track, seconds):
        server = self.player.server

        def send():
            if _tried(getattr(server, "save_position", None), track, seconds):
                self.store.flush(server)
            else:
                self.store.owe(f"p:{track.id}", int(seconds))
        threading.Thread(target=send, daemon=True).start()


def _tried(f, *a):
    """True when the server took it (a missing call or an error: not)."""
    if f is None:
        return False
    try:
        return f(*a) is not False
    except Exception:       # noqa: BLE001 – out of reach
        return False


# ---- card c16e4957 (Olaf 26.11.: „für hörbücher und podcasts die buttons mit 15 sekunden vor oder zurück“) ----

SKIP = 15
# Card 444f277b (Apple: Einstellungen → Bücher): how far ⟲ / ⟳ jump, set apart for back and ahead.
SKIPS = (10, 15, 30, 45, 60)


def skip_seconds(value):
    """A kept setting as one of SKIPS (15 for anything else)."""
    try:
        v = int(value)
    except (TypeError, ValueError):
        return SKIP
    return v if v in SKIPS else SKIP


SPOKEN_RATES = (0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0)
MUSIC_RATES = (1.0, 1.25, 1.5, 2.0)


def skip_to(position, length, delta):
    """Where ±15 s lands: never before the start, never past half a second before the end."""
    end = max(0.0, length - 0.5) if length and length > 0 else float("inf")
    return min(max(0.0, position + delta), end)


# ---- Card 02e36a5c (Olaf 26.11.: long single files): chapters like Apple Books ----

PART = 15 * 60      # seconds: the made-up parts of a file without chapters


@dataclass
class Chapter:
    title: str
    start: float        # seconds
    part: bool = False  # made up every 15 minutes, not the file's own


def chapter_list(real, length):
    """The file's own chapters when it has at least two (by start, an empty name → „Kapitel n“), else a part every 15 minutes
    („Teil n“ at 0:00, 15:00 …) – none for a file shorter than that."""
    from .i18n import _
    real = sorted(real or [], key=lambda c: c[1])
    if len(real) >= 2:
        return [Chapter(name.strip() or _("Kapitel {n}", n=i + 1), max(0.0, float(start))) for i, (name, start) in enumerate(real)]
    if not length or length <= PART:
        return []
    n = int((length - 1) // PART) + 1
    if n > 1 and length - (n - 1) * PART < 120:    # a rest under 2 min belongs to the part before (30:01 → 2 parts, not 3)
        n -= 1
    return [Chapter(_("Teil {n}", n=i + 1), float(i * PART), part=True) for i in range(n)]


def chapter_at(chapters, position):
    """The index of the chapter playing at this place (-1 without chapters)."""
    at = -1
    for i, c in enumerate(chapters):
        if c.start <= position + 0.5:
            at = i
        else:
            break
    return at


def chapter_line(chapters, position, length):
    """Card 675bbc17 (Apple Books): „Kapitel 3 · noch 12 Min.“ – the chapter playing and what is left of it; "" without chapters."""
    from .i18n import _
    at = chapter_at(chapters, position)
    if at < 0:
        return ""
    end = chapters[at + 1].start if at + 1 < len(chapters) else length
    return _("{chapter} · noch {left}", chapter=chapters[at].title, left=minutes(max(0, end - position)))


def chapter_end(chapters, position, length):
    """Where the chapter playing ends (seconds), None without chapters."""
    at = chapter_at(chapters, position)
    if at < 0:
        return None
    return chapters[at + 1].start if at + 1 < len(chapters) else length


def clock(seconds):
    """1:02:03 or 15:00."""
    seconds = int(max(0, seconds))
    h, m, s = seconds // 3600, seconds // 60 % 60, seconds % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"


class Chapters:
    """What the server says about a title's chapters – asked once per title, in the background (Emby is spared)."""

    RETRY_FIRST, RETRY_MOST = 15, 120

    def __init__(self, run=None, later=None, after=None):
        self.known, self.asking = {}, set()
        # Michelle 26.11.: a question the server did not answer is asked again after 15 s, 30 s, 60 s … (at most every 2 minutes) –
        # meanwhile the 15-min parts stand in; only an answer is kept.
        self.failed = {}
        self.run = run or (lambda f: threading.Thread(target=f, daemon=True).start())
        self.later = later or GLib.idle_add
        self.after = after or (lambda seconds, f: GLib.timeout_add_seconds(seconds, f))
        self.listeners = []

    def of(self, server, track):
        """The server's chapters as (name, start) – None while still asked."""
        if track is None:
            return []
        if track.id in self.known:
            return self.known[track.id]
        ask = getattr(server, "chapters", None)
        if ask is None:
            self.known[track.id] = []
            return []
        if track.id in self.failed:
            return []                   # the parts, until the next try answers
        self._ask(ask, track)
        return None

    def _ask(self, ask, track):
        if track.id in self.asking:
            return
        self.asking.add(track.id)

        def fetch():
            try:
                got = ask(track)
            except Exception:       # noqa: BLE001 – not answered: asked again later
                got = None

            def done():
                self.asking.discard(track.id)
                if got is not None:
                    self.known[track.id] = got; self.failed.pop(track.id, None)
                else:
                    wait = self.failed.get(track.id, 0)
                    wait = self.RETRY_FIRST if not wait else min(wait * 2, self.RETRY_MOST)
                    self.failed[track.id] = wait
                    self.after(wait, lambda: (self._ask(ask, track), False)[1])
                for f in list(self.listeners):
                    f(track.id)
                return False
            self.later(done)
        self.run(fetch)


CHAPTERS = Chapters()


class SleepTimer:
    """Apple Podcasts' sleep timer: pauses after some minutes, or at the end of the episode (the player stops there instead
    of going on)."""

    def __init__(self, player, clock=time.time, later=None, poll=None):
        self.player, self.clock = player, clock
        self.later = later or (lambda seconds, f: GLib.timeout_add_seconds(seconds, f))
        self.poll = poll or (lambda ms, f: GLib.timeout_add(ms, f))
        self.until = 0.0
        # Card 675bbc17 (Apple Books „Ende des Kapitels“): the place where it pauses (0 = not set).
        self.chapter_end = 0.0
        self._watch = None
        self._source = None
        self._token = 0

    @property
    def end_of_episode(self):
        return bool(getattr(self.player, "pause_at_end", False))

    @property
    def on(self):
        return self.until > 0 or self.end_of_episode or self.chapter_end > 0

    def at_chapter_end(self, end):
        """Pauses when the place reaches the chapter's end – watched, so jumps and the speed are counted in."""
        self.off()
        self.chapter_end = float(end)
        self._token += 1
        token = self._token
        self._watch = self.poll(400, lambda: self._check(token))
        self._changed()

    def _check(self, token):
        if token != self._token or self.chapter_end <= 0:
            return False
        if self.player.position() >= self.chapter_end - 0.25:
            self.chapter_end, self._watch = 0.0, None
            if self.player.playing:
                self.player.pause()
            self._changed()
            return False
        return True

    def minutes(self, n):
        self.off()
        self.until = self.clock() + n * 60
        self._token += 1
        token = self._token
        self._source = self.later(n * 60, lambda: self._fire(token))
        self._changed()

    def at_end(self):
        self.off()
        self.player.pause_at_end = True
        self._changed()

    def off(self):
        if self._source:
            try:
                GLib.source_remove(self._source)
            except Exception:       # noqa: BLE001 – already gone
                pass
        if self._watch:
            try:
                GLib.source_remove(self._watch)
            except Exception:       # noqa: BLE001 – already gone
                pass
        self._source, self.until, self._watch, self.chapter_end = None, 0.0, None, 0.0
        self._token += 1
        self.player.pause_at_end = False
        self._changed()

    def left_minutes(self):
        """The minutes left, rounded up (0 when off or at the end of the episode)."""
        if self.until <= 0:
            return 0
        return max(1, int((self.until - self.clock() + 59) // 60))

    def _fire(self, token):
        if token == self._token:
            self._source, self.until = None, 0.0
            if self.player.playing:
                self.player.pause()
            self._changed()
        return False

    def _changed(self):
        f = getattr(self.player, "_changed", None)
        if f:
            f("sleep")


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
