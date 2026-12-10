"""Card af556d77 (R1, Olaf 10.12.: „radiofunktion … wie audials“) – like Android's Radio.kt: live internet radio.

The catalogue is radio-browser.info (free, no account, mirrors). Privacy (Kompass rank 1): no click counting (never /json/url),
no votes, the User-Agent only „LiDio/<version>“, nothing added to a station's address. Lists are kept on the computer
(~/.cache/lidio/radio) and shown at once; older than a day they are fetched anew behind the shown one.
„Meine Sender“, „Zuletzt gehört“ and the region live in ~/.config/lidio/radio.json."""
import dataclasses
import hashlib
import json
import locale
import os
import random
import re
import threading
import time
import urllib.parse
import urllib.request

from .i18n import _

PREFIX = "radio:"
FALLBACK = ["de1.api.radio-browser.info", "de2.api.radio-browser.info", "fi1.api.radio-browser.info"]
FRESH = 24 * 3600
USER_AGENT = "LiDio"
CACHE = os.path.join(os.environ.get("XDG_CACHE_HOME", os.path.expanduser("~/.cache")), "lidio", "radio")
CONFIG = os.path.join(os.environ.get("XDG_CONFIG_HOME", os.path.expanduser("~/.config")), "lidio", "radio.json")


def is_radio(track_id):
    return isinstance(track_id, str) and track_id.startswith(PREFIX)


@dataclasses.dataclass(frozen=True)
class Station:
    id: str
    name: str
    url: str
    favicon: str | None = None
    country: str = ""
    country_code: str = ""
    state: str = ""
    language: str = ""
    tags: tuple = ()
    codec: str = ""
    bitrate: int = 0
    hls: bool = False
    homepage: str | None = None

    def line(self):
        """„Pop · MP3 128 kbit/s · Germany“ – what a row shows under the name (as on Android)."""
        quality = " ".join(x for x in (self.codec if self.codec and self.codec != "UNKNOWN" else "",
                                       f"{self.bitrate} kbit/s" if self.bitrate > 0 else "") if x)
        first = self.tags[0][:1].upper() + self.tags[0][1:] if self.tags else ""
        shown = {"DE": _("Deutschland"), "AT": _("Österreich"), "CH": _("Schweiz")}.get(self.country_code, self.country)
        return " · ".join(x for x in (first, quality, shown) if x)

    def as_dict(self):
        d = dataclasses.asdict(self); d["tags"] = list(self.tags); return d

    @staticmethod
    def of(d):
        known = {f.name for f in dataclasses.fields(Station)}
        d = {k: v for k, v in d.items() if k in known}
        d["tags"] = tuple(d.get("tags") or ())
        return Station(**d)

    @staticmethod
    def from_catalog(j):
        url = (j.get("url_resolved") or j.get("url") or "").strip()
        uid, name = (j.get("stationuuid") or "").strip(), (j.get("name") or "").strip()
        if not url.startswith(("http://", "https://")) or not uid or not name:
            return None
        fav = (j.get("favicon") or "").strip()
        tags = tuple(t.strip() for t in (j.get("tags") or "").split(",") if t.strip() and len(t.strip()) <= 30)[:6]
        return Station(uid, name, url, fav if fav.startswith(("http://", "https://")) else None, j.get("country") or "",
                       j.get("countrycode") or "", j.get("state") or "", j.get("language") or "", tags, j.get("codec") or "",
                       int(j.get("bitrate") or 0), int(j.get("hls") or 0) == 1 or ".m3u8" in url, j.get("homepage") or None)


def track_of(s):
    """The station as a title for the player (no length: live)."""
    from .servers import Track
    return Track(PREFIX + s.id, s.name, s.line() or "Radio", "Radio", cover_id=s.favicon)


def song_of(icy, station=""):
    """„Interpret - Titel“ from the stream's metadata – None for empty ones, adverts' noise and the station's name repeated."""
    t = (icy or "").strip().strip("-| ").strip()
    if len(t) < 2 or t.lower() == (station or "").strip().lower():
        return None
    # Michelle 10.12. (af556d77): „Deutschlandfunk“ as the title of „Deutschlandfunk | DLF | MP3 128k“ – the station's own name.
    core = re.split(r"[|(\[–—]| - ", station or "")[0].strip().lower()
    if (station or "").strip().lower().startswith(t.lower()) or (len(core) >= 3 and t.lower() == core):
        return None
    if re.fullmatch(r"(?i)(unknown|n/?a|-+|\.+|advert.*|werbung)", t):
        return None
    return t


# ---------------------------------------------------------------- queries (the same paths as Android's StationQuery)
def q_country(code, limit=100):
    return f"/json/stations/search?countrycode={code}&hidebroken=true&order=clickcount&reverse=true&limit={limit}"


def q_region(code, state, limit=100):
    return (f"/json/stations/search?countrycode={code}&state={urllib.parse.quote(state)}&stateExact=true"
            f"&hidebroken=true&order=clickcount&reverse=true&limit={limit}")


def q_genre(tag, limit=100):
    return f"/json/stations/search?tag={urllib.parse.quote(tag)}&tagExact=true&hidebroken=true&order=clickcount&reverse=true&limit={limit}"


def q_language(name, limit=100):
    return f"/json/stations/search?language={urllib.parse.quote(name)}&languageExact=true&hidebroken=true&order=clickcount&reverse=true&limit={limit}"


def q_name(text, limit=60):
    return f"/json/stations/search?name={urllib.parse.quote(text.strip())}&hidebroken=true&order=clickcount&reverse=true&limit={limit}"


def q_top(limit=100):
    return f"/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit={limit}"


FACETS = {
    "genre": "/json/tags?order=stationcount&reverse=true&hidebroken=true&limit=120",
    "country": "/json/countries?order=stationcount&reverse=true&hidebroken=true",
    "language": "/json/languages?order=stationcount&reverse=true&hidebroken=true&limit=120",
}


def home_country():
    """The country of the computer's language setting (no location)."""
    for value in (os.environ.get("LC_ALL"), os.environ.get("LANG"), (locale.getlocale()[0] or "")):
        m = re.match(r"[a-z]{2,3}_([A-Z]{2})", value or "")
        if m:
            return m.group(1)
    return "DE"


COUNTRY_NAMES = {"DE": "Germany", "AT": "Austria", "CH": "Switzerland", "FR": "France", "GB": "The United Kingdom Of Great Britain And Northern Ireland",
                 "US": "The United States Of America", "NL": "The Netherlands", "IT": "Italy", "ES": "Spain", "PL": "Poland", "DK": "Denmark",
                 "BE": "Belgium", "RU": "The Russian Federation", "SE": "Sweden", "NO": "Norway"}


def country_name(code):
    """radio-browser's (English) name of a country – what /json/states/ wants."""
    return COUNTRY_NAMES.get(code, code)


# ---------------------------------------------------------------- the network
class Catalog:
    def __init__(self, cache=CACHE, config=CONFIG, ask=None):
        self.cache, self.config = cache, config
        self._mirrors = None
        self.ask = ask or self._ask
        self.lock = threading.Lock()
        self.data = self._load()
        self.listeners = []

    # ----- asking
    def _fetch(self, url, limit=4 << 20, timeout=6):
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.read(limit).decode("utf-8", "replace")

    def mirrors(self):
        if self._mirrors is None:
            try:
                found = [x.get("name") for x in json.loads(self._fetch("https://all.api.radio-browser.info/json/servers"))]
                found = sorted({n for n in found if n and n.endswith(".radio-browser.info")})
            except Exception:       # noqa: BLE001 – the known mirrors then
                found = []
            self._mirrors = found or list(FALLBACK)
            random.shuffle(self._mirrors)
        return self._mirrors

    def _ask(self, path):
        last = None
        for host in list(self.mirrors())[:3]:
            try:
                return self._fetch(f"https://{host}{path}")
            except Exception as e:  # noqa: BLE001 – the next mirror
                last = e
                self._mirrors = [h for h in self._mirrors if h != host] + [host]
        raise last or OSError("radio-browser")

    # ----- the kept copies
    def _file(self, path):
        return os.path.join(self.cache, hashlib.sha1(path.encode()).hexdigest()[:20] + ".json")

    def kept(self, path):
        try:
            f = self._file(path)
            with open(f, encoding="utf-8") as fh:
                return time.time() - os.path.getmtime(f), fh.read()
        except OSError:
            return None

    def _keep(self, path, text):
        try:
            os.makedirs(self.cache, exist_ok=True)
            tmp = self._file(path) + ".tmp"
            with open(tmp, "w", encoding="utf-8") as fh:
                fh.write(text)
            os.replace(tmp, self._file(path))
        except OSError:
            pass

    @staticmethod
    def parse(text):
        seen, out = set(), []
        for j in json.loads(text):
            s = Station.from_catalog(j) if isinstance(j, dict) else None
            key = re.sub(r"[\W_]", "", s.name.lower()) if s else None
            if s and key not in seen:       # the same station once (the first – the most liked – of a name)
                seen.add(key); out.append(s)
        return out

    def kept_stations(self, path):
        k = self.kept(path)
        return self.parse(k[1]) if k else None

    def is_stale(self, path):
        k = self.kept(path)
        return k is None or k[0] >= FRESH

    def stations(self, path, fresh=False):
        """Blocking. The kept copy when it is new enough (or fresh=False), else the catalogue; offline the kept one."""
        k = self.kept(path)
        if k and (not fresh or k[0] < FRESH):
            return self.parse(k[1])
        try:
            text = self.ask(path)
        except Exception:
            if k:
                return self.parse(k[1])
            raise
        self._keep(path, text)
        return self.parse(text)

    def facets(self, kind, country=""):
        """[(name, code, count)] – genres, countries, languages, or the regions of a country."""
        path = FACETS.get(kind) or f"/json/states/{urllib.parse.quote(country_name(country))}/?order=stationcount&reverse=true&hidebroken=true"
        k = self.kept(path)
        if k and k[0] < 7 * FRESH:
            text = k[1]
        else:
            try:
                text = self.ask(path); self._keep(path, text)
            except Exception:
                if not k:
                    raise
                text = k[1]
        out, seen = [], set()
        for j in json.loads(text):
            name, count = (j.get("name") or "").strip(), int(j.get("stationcount") or 0)
            if not name or count < (2 if kind == "region" else 5) or name.lower() in seen or (kind == "region" and name == country_name(country)):
                continue
            seen.add(name.lower())
            out.append((name, (j.get("iso_3166_1") or name) if kind == "country" else name, count))
        return out

    # ----- Meine Sender, Zuletzt gehört, region
    def _load(self):
        try:
            with open(self.config, encoding="utf-8") as fh:
                return json.load(fh)
        except (OSError, ValueError):
            return {}

    def _save(self):
        try:
            os.makedirs(os.path.dirname(self.config), exist_ok=True)
            tmp = self.config + ".tmp"
            with open(tmp, "w", encoding="utf-8") as fh:
                json.dump(self.data, fh, ensure_ascii=False, indent=1)
            os.replace(tmp, self.config)
        except OSError:
            pass
        for f in list(self.listeners):
            f()

    def favorites(self):
        return [Station.of(d) for d in self.data.get("meine", [])]

    def is_favorite(self, sid):
        return any(d.get("id") == sid for d in self.data.get("meine", []))

    def toggle_favorite(self, s):
        l = self.data.get("meine", [])
        self.data["meine"] = [d for d in l if d.get("id") != s.id] if self.is_favorite(s.id) else l + [s.as_dict()]
        self._save()

    def move_favorite(self, src, dst):
        l = list(self.data.get("meine", []))
        if 0 <= src < len(l) and 0 <= dst < len(l):
            l.insert(dst, l.pop(src)); self.data["meine"] = l; self._save()

    def recent(self):
        return [Station.of(d) for d in self.data.get("zuletzt", [])]

    def own_matching(self, text):
        """Card af556d77: Meine Sender and Zuletzt gehört whose name contains the text – the general search, without the net."""
        t, seen, out = text.strip().lower(), set(), []
        for s in self.favorites() + self.recent():
            if s.id not in seen and t in s.name.lower():
                seen.add(s.id); out.append(s)
        return out

    def heard(self, s, history=True):
        if not history:
            return
        self.data["zuletzt"] = ([s.as_dict()] + [d for d in self.data.get("zuletzt", []) if d.get("id") != s.id])[:10]
        self._save()

    def forget_recent(self):
        self.data["zuletzt"] = []; self._save()

    def region(self):
        return self.data.get("region")

    def set_region(self, name):
        self.data["region"] = name; self._save()

    def find(self, sid):
        return next((s for s in self.favorites() + self.recent() if s.id == sid), None)


# ---------------------------------------------------------------- addresses added by hand
def playlist_entries(text):
    """The stream addresses in a .pls (File1=…), .m3u (one per line) or .asx (href="…")."""
    pls = [m for m in re.findall(r"(?im)^\s*File\d+\s*=\s*(\S+)", text) if m.startswith("http")]
    if pls:
        return pls
    asx = re.findall(r'(?i)href\s*=\s*"(https?://[^"]+)"', text)
    if asx:
        return asx
    return [l.strip() for l in text.splitlines() if l.strip().startswith(("http://", "https://"))]


def resolve(url, depth=0):
    """A playlist (.pls/.m3u/.asx, by name or content type) gives its first stream; a stream stays; HLS (.m3u8) plays as such.
    Blocking; None when nothing answers."""
    path = urllib.parse.urlsplit(url).path.lower()
    if path.endswith(".m3u8"):
        return url
    try:
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Icy-MetaData": "0"})
        with urllib.request.urlopen(req, timeout=5) as r:
            ctype = (r.headers.get("Content-Type") or "").lower()
            listed = path.endswith((".pls", ".m3u", ".asx")) or any(x in ctype for x in ("scpls", "mpegurl", "x-ms-asf"))
            if not listed:
                return r.geturl()
            text = r.read(64 * 1024).decode("utf-8", "replace")
            if "#EXT-X-" in text:
                return r.geturl()
    except Exception:       # noqa: BLE001
        return None
    nxt = next(iter(playlist_entries(text)), None)
    if nxt and depth < 2 and nxt.split("?")[0].lower().endswith((".pls", ".m3u")):
        return resolve(nxt, depth + 1)
    return nxt


def own_station(address, name=""):
    given = address.strip()
    if "://" not in given:
        given = "http://" + given
    if not given.startswith(("http://", "https://")):
        return None
    url = resolve(given)
    if not url:
        return None
    sid = "eigen-" + hashlib.sha1(given.encode()).hexdigest()[:12]
    return Station(sid, name.strip() or urllib.parse.urlsplit(given).hostname or given, url, hls=".m3u8" in url)


class Source:
    """What the player plays stations from – like a server, with the stations' addresses and nothing to scrobble."""
    kind = "radio"

    def __init__(self, catalog, stations, history=lambda: True):
        self.catalog, self.history = catalog, history
        self.stations = {PREFIX + s.id: s for s in stations}

    def station(self, t):
        return self.stations.get(t.id) if t else None

    def stream_url(self, t):
        s = self.station(t)
        return s.url if s else ""

    def played(self, t):
        s = self.station(t)
        if s:
            from gi.repository import GLib
            GLib.idle_add(lambda: (self.catalog.heard(s, self.history()), False)[1])

    def similar(self, _t, _n):
        return []

    def cover_url(self, cid, _size=0):
        return cid if isinstance(cid, str) and cid.startswith("http") else None

    def track_cover(self, t):
        s = self.station(t)
        return s.favicon if s else None
