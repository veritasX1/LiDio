"""Card 37c2cccc (R2): record a station on this computer – the stream as it comes (no re-encoding, original quality).

The titles the station sends (ICY) are noted with their time beside the file (<name>.titel.json); they become chapters and are
where card ab24312a (R3) cuts single songs. A broken connection is taken up again; the gap is noted, the part kept.
Only the Python standard library – the same steps as Android's Recorder.kt."""

import json
import os
import re
import threading
import time
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from pathlib import Path

KINDS = {"audio/mpeg": "mp3", "audio/mp3": "mp3", "audio/aac": "aac", "audio/aacp": "aac", "audio/x-aac": "aac",
         "audio/ogg": "ogg", "application/ogg": "ogg", "audio/opus": "opus", "audio/flac": "flac", "audio/x-flac": "flac",
         "video/mp2t": "ts", "audio/mp4": "m4a"}


def default_folder():
    music = os.environ.get("XDG_MUSIC_DIR") or str(Path.home() / "Musik")
    if not Path(music).exists() and (Path.home() / "Music").exists():
        music = str(Path.home() / "Music")
    return Path(music) / "LiDio Radio-Aufnahmen"


def clean(text, n=80):
    t = re.sub(r'[\\/:*?"<>|\x00-\x1f]+', " ", text or "").strip(" .")
    return re.sub(r"\s+", " ", t)[:n].strip() or "Radio"


def kind_of(content_type, url, codec=""):
    ct = (content_type or "").split(";")[0].strip().lower()
    if ct in KINDS:
        return KINDS[ct]
    ext = Path(urllib.parse.urlparse(url).path).suffix.lower().lstrip(".")
    if ext in ("mp3", "aac", "ogg", "opus", "flac", "m4a"):
        return ext
    return {"MP3": "mp3", "AAC": "aac", "AAC+": "aac", "OGG": "ogg", "OPUS": "opus", "FLAC": "flac"}.get((codec or "").upper(), "mp3")


def icy_title(block):
    m = re.search(rb"StreamTitle='(.*?)';", block, re.S)
    if not m:
        return None
    raw = m.group(1)
    for enc in ("utf-8", "latin-1"):
        try:
            return raw.decode(enc).strip()
        except UnicodeDecodeError:
            continue
    return None


def read_icy(stream, metaint, write, on_title, stop):
    """Split an ICY stream: audio goes to write(), every title to on_title(). Returns when the stream ends or stop is set."""
    while not stop.is_set():
        left = metaint
        while left > 0:
            chunk = stream.read(min(left, 16384))
            if not chunk:
                return
            write(chunk); left -= len(chunk)
        n = stream.read(1)
        if not n:
            return
        size = n[0] * 16
        block = b""
        while len(block) < size:
            more = stream.read(size - len(block))
            if not more:
                return
            block += more
        if block:
            t = icy_title(block)
            if t is not None:
                on_title(t)


def id3(artist, title, album, comment=""):
    """An ID3v2.3 tag (UTF-16 text frames) – put before MP3 or AAC (ADTS) frames, which players read like a file's own tags."""
    def text(fid, value):
        body = b"\x01" + value.encode("utf-16")
        return fid.encode() + len(body).to_bytes(4, "big") + b"\0\0" + body
    frames = text("TPE1", artist) + text("TIT2", title) + text("TALB", album) + text("TCON", "Radio")
    if comment:
        body = b"\x01" + b"deu" + "".encode("utf-16") + comment.encode("utf-16")
        frames += b"COMM" + len(body).to_bytes(4, "big") + b"\0\0" + body
    n = len(frames)
    size = bytes([(n >> 21) & 0x7F, (n >> 14) & 0x7F, (n >> 7) & 0x7F, n & 0x7F])
    return b"ID3\x03\x00\x00" + size + frames


def split_song(song):
    """„Interpret - Titel“ → (Interpret, Titel); without a dash the whole is the title."""
    for sep in (" - ", " – ", " — ", " / "):
        if sep in song:
            a, t = song.split(sep, 1)
            return a.strip(), t.strip()
    return "", song.strip()


def snippets_folder():
    return default_folder().parent / "LiDio Radio-Mitschnitte"


def song_key(artist, title):
    norm = lambda x: re.sub(r"\W+", " ", (x or "").lower()).strip()
    return norm(artist) + "|" + norm(title)


class Splitter:
    """Card ab24312a (R3): cuts the stream at the station's title changes into one file per song, in the collection
    „Radio-Mitschnitte“. Cut pieces are left out (Claude 10.12.): the first (the song had begun), the last (stopped in it),
    anything under MIN seconds (jingles, adverts) and pieces without a real title (talk, adverts – see radio.song_of).
    A song that is there already (artist + title) is not saved again."""
    MIN = 60

    def __init__(self, rec, kind, root=None, clock=time.time):
        self.rec, self.kind, self.clock = rec, kind, clock
        self.root = Path(root) if root else snippets_folder()
        self.piece = None            # [file object, path, song, began, complete-start]
        self.saved, self.dropped = [], 0
        self.n = 0

    def known(self):
        keys = set()
        if self.root.exists():
            for f in self.root.glob("*/*"):
                a, t = split_song(f.stem)
                keys.add(song_key(a, t))
        return keys

    def _open(self, song, whole):
        self.n += 1
        tmp = self.rec.path.with_name(f"{self.rec.path.stem}.stueck{self.n}.part")
        self.piece = [open(tmp, "wb"), tmp, song, self.clock(), whole]

    def write(self, b):
        if self.piece is None:
            self._open(None, False)          # before the first title: a song already running
        self.piece[0].write(b)

    def title(self, raw):
        from .radio import song_of
        song = song_of(raw, self.rec.station)
        if self.piece is not None and song == self.piece[2]:
            return
        self._finish(complete=True)
        self._open(song, True)

    def _finish(self, complete):
        if self.piece is None:
            return
        f, tmp, song, began, whole = self.piece
        self.piece = None
        f.close()
        keep = complete and whole and song and self.clock() - began >= self.MIN
        if keep:
            artist, title = split_song(song)
            if song_key(artist, title) in self.known():
                keep = False
        if not keep:
            self.dropped += 1
            tmp.unlink(missing_ok=True)
            return
        folder = self.root / clean(artist or _unknown())
        folder.mkdir(parents=True, exist_ok=True)
        ext = self.kind if self.kind in ("mp3", "aac") else self.kind
        dest = folder / f"{clean(((artist + ' - ') if artist else '') + title, 150)}.{ext}"
        with open(dest, "wb") as out:
            if self.kind in ("mp3", "aac"):
                out.write(id3(artist, title, "Radio-Mitschnitte", self.rec.station))
            with open(tmp, "rb") as src:
                while chunk := src.read(1 << 16):
                    out.write(chunk)
        tmp.unlink(missing_ok=True)
        self.saved.append(dest)

    def close(self):
        self._finish(complete=False)         # the last one was cut by the stop


def _unknown():
    from .i18n import _
    return _("Unbekannt")


@dataclass
class Recording:
    station_id: str
    station: str
    url: str
    path: Path
    started: float = field(default_factory=time.time)
    titles: list = field(default_factory=list)      # [{"s": seconds from the start, "t": title}]
    gaps: list = field(default_factory=list)        # [{"s": …, "dauer": …}]
    size: int = 0
    error: str = ""
    done: bool = False
    ends_at: float = 0
    split: bool = False             # card ab24312a: one file per song instead of the whole stream
    snippets: list = field(default_factory=list)

    def seconds(self):
        return int(time.time() - self.started)

    def sidecar(self):
        return self.path.with_name(self.path.stem + ".titel.json")

    def save_titles(self):
        self.sidecar().write_text(json.dumps({"sender": self.station, "url": self.url, "beginn": self.started,
                                              "titel": self.titles, "luecken": self.gaps}, ensure_ascii=False, indent=1),
                                  encoding="utf-8")


class Recorder:
    """Runs recordings, one thread each. listeners are told (on their own thread) when one starts, changes or ends."""

    def __init__(self, user_agent, folder=None, opener=None):
        self.user_agent = user_agent
        self.folder = Path(folder) if folder else default_folder()
        self.running = {}                # station id -> Recording
        self._stops = {}
        self.listeners = []
        self.open = opener or self._open

    def _open(self, url, icy=True):
        req = urllib.request.Request(url, headers={"User-Agent": self.user_agent, **({"Icy-MetaData": "1"} if icy else {})})
        return urllib.request.urlopen(req, timeout=10)

    def _tell(self):
        for f in list(self.listeners):
            try:
                f()
            except Exception:       # a closed page must not stop the recording
                pass

    def is_recording(self, station_id):
        return station_id in self.running

    def start(self, station_id, station_name, url, codec="", hls=False, show=None, ends_at=0, keep=0, split=False):
        """show: the folder and name (a planned show); ends_at: Unix seconds it stops by itself; keep: only the last N stay."""
        if station_id in self.running:
            return self.running[station_id]
        when = time.localtime()
        show = show or station_name
        folder = self.folder / clean(show)
        folder.mkdir(parents=True, exist_ok=True)
        if keep > 0:
            old = sorted((f for f in folder.iterdir() if f.is_file() and f.suffix not in (".part", ".json")), key=lambda f: f.stat().st_mtime, reverse=True)
            for f in old[keep - 1:]:
                f.unlink(missing_ok=True); f.with_name(f.stem + ".titel.json").unlink(missing_ok=True)
        rec = Recording(station_id, station_name, url, folder / f"{time.strftime('%Y-%m-%d %H.%M', when)} - {clean(show)}.part")
        rec.ends_at = ends_at; rec.split = split
        stop = threading.Event()
        self.running[station_id] = rec; self._stops[station_id] = stop
        if ends_at:
            threading.Thread(target=lambda: (stop.wait(max(0, ends_at - time.time())), stop.set()), daemon=True).start()
        threading.Thread(target=self._run, args=(rec, stop, codec, hls), daemon=True).start()
        self._tell()
        return rec

    def stop(self, station_id):
        s = self._stops.get(station_id)
        if s:
            s.set()

    def _run(self, rec, stop, codec, hls):
        kind = None
        out = None
        lost = None
        splitter = None
        try:
            while not stop.is_set():
                try:
                    if hls or rec.url.split("?")[0].endswith(".m3u8"):
                        kind = kind or "aac"
                        out = out or open(rec.path, "ab")
                        self._hls(rec, out, stop)
                    else:
                        with self.open(rec.url) as r:
                            if kind is None:
                                kind = kind_of(r.headers.get("Content-Type"), rec.url, codec)
                            out = out or open(rec.path, "ab")
                            if lost is not None:
                                rec.gaps.append({"s": int(lost - rec.started), "dauer": round(time.time() - lost, 1)}); lost = None
                                if splitter:
                                    splitter._finish(complete=False)     # a gap cuts the song

                            if rec.split and splitter is None:
                                splitter = Splitter(rec, kind)

                            def write(b):
                                (splitter.write if splitter else out.write)(b); rec.size += len(b)

                            def title(t):
                                if splitter:
                                    splitter.title(t)
                                if t and (not rec.titles or rec.titles[-1]["t"] != t):
                                    rec.titles.append({"s": rec.seconds(), "t": t}); rec.save_titles()      # pages redraw only at start and end
                            metaint = int(r.headers.get("icy-metaint") or 0)
                            if metaint > 0:
                                read_icy(r, metaint, write, title, stop)
                            else:
                                while not stop.is_set():
                                    b = r.read(16384)
                                    if not b:
                                        break
                                    write(b)
                except OSError as e:
                    rec.error = str(e)
                if stop.is_set():
                    break
                lost = lost or time.time()
                if time.time() - lost > 180:           # like listening: after three minutes it gives up, the part stays
                    break
                stop.wait(3)
        finally:
            if out:
                out.close()
            if splitter:
                splitter.close()
                rec.snippets = list(splitter.saved)
                rec.size = 0                    # no whole recording – the songs are in the collection
            rec.done = True
            self.running.pop(rec.station_id, None); self._stops.pop(rec.station_id, None)
            if rec.size > 0:
                final = rec.path.with_suffix("." + (kind or "mp3"))
                n = 2
                while final.exists():
                    final = rec.path.with_name(f"{rec.path.stem} ({n}).{kind or 'mp3'}"); n += 1
                os.replace(rec.path, final)
                rec.path = final
                rec.save_titles()
            else:
                try:
                    rec.path.unlink()
                except OSError:
                    pass
            self._tell()

    def _hls(self, rec, out, stop):
        """HLS: the segments one after the other, as they come (the first variant of a master list)."""
        seen = set()
        url = rec.url
        while not stop.is_set():
            with self.open(url, icy=False) as r:
                text = r.read().decode("utf-8", "replace")
            lines = [l.strip() for l in text.splitlines() if l.strip()]
            if any(l.startswith("#EXT-X-STREAM-INF") for l in lines):
                url = urllib.parse.urljoin(url, next(l for l in lines if not l.startswith("#"))); continue
            target = 6
            for l in lines:
                if l.startswith("#EXT-X-TARGETDURATION:"):
                    target = max(1, int(float(l.split(":", 1)[1])))
            for l in lines:
                if l.startswith("#") or l in seen:
                    continue
                seen.add(l)
                with self.open(urllib.parse.urljoin(url, l), icy=False) as seg:
                    b = seg.read(); out.write(b); rec.size += len(b)
            if "#EXT-X-ENDLIST" in lines:
                return
            stop.wait(target / 2)


def recordings(folder=None):
    """What lies in the recordings folder, newest first: (path, station, titles)."""
    root = Path(folder) if folder else default_folder()
    if not root.exists():
        return []
    out = []
    for p in root.glob("*/*"):
        if p.suffix in (".part", ".json") or not p.is_file():
            continue
        side = p.with_name(p.stem + ".titel.json")
        titles = []
        try:
            titles = json.loads(side.read_text(encoding="utf-8")).get("titel", [])
        except (OSError, ValueError):
            pass
        out.append((p, p.parent.name, titles))
    out.sort(key=lambda x: x[0].stat().st_mtime, reverse=True)
    return out


class Source:
    """What the player plays recordings from: the files themselves (nothing to scrobble, nothing similar)."""
    kind = "aufnahme"

    def __init__(self, paths):
        self.paths = {"aufnahme:" + str(p): Path(p) for p in paths}

    def stream_url(self, t):
        p = self.paths.get(t.id)
        return p.as_uri() if p else ""

    def played(self, _t):
        pass

    def similar(self, _t, _n):
        return []

    def cover_url(self, _cid, _size=0):
        return None

    def track_cover(self, _t):
        return None


def track_of(path, station, titles=()):
    from .servers import Track
    p = Path(path)
    when = p.stem.split(" - ")[0]
    from .i18n import _
    return Track("aufnahme:" + str(p), when, station, _("Radio-Aufnahmen"))
