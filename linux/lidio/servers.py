"""LiDio for Ubuntu – the music servers (card b1768b44): Emby, Jellyfin (the same "MediaBrowser" API) and Navidrome (Subsonic).
The same few things for all three, like the Android app's MusicServer, so the window never asks which one it talks to.
Every call blocks – the window runs them in a thread."""
import base64, hashlib, json, random, re, string, urllib.parse, urllib.request, uuid
from dataclasses import dataclass, field
from .i18n import _

CLIENT, VERSION = "LiDio", "0.1"
# „Audioqualität“ (kbit/s, 0 = the original file) – set by the app from its settings, read when a title starts.
MAX_KBIT = [0]
BITRATES = (0, 320, 256, 192, 128)


class ServerError(Exception):
    """status: the HTTP status when the server said no (card 7efa5c90: 403 on a playlist means "not yours")."""
    def __init__(self, message="", status=0):
        super().__init__(message)
        self.status = status


@dataclass
class Track:
    id: str
    title: str
    artist: str
    album: str = ""
    album_id: str | None = None
    duration: int = 0
    number: int | None = None
    disc: int | None = None
    year: int | None = None
    cover_id: str | None = None
    favorite: bool = False


@dataclass
class Album:
    id: str
    title: str
    artist: str
    artist_id: str | None = None
    year: int | None = None
    cover_id: str | None = None
    genre: str | None = None
    track_count: int = 0      # 1–3: a single or EP on the artist's page (like Android), 0 = not known


@dataclass
class Artist:
    id: str
    name: str
    cover_id: str | None = None


@dataclass
class Playlist:
    id: str
    name: str
    count: int = 0
    cover_id: str | None = None
    missing: list = field(default_factory=list)   # "Interpret – Titel" the server lacks, from the description (like Android)
    origin: str | None = None                     # Deezer/Spotify link the playlist came from
    mixtape: bool = False                         # card c9b15c67: marked as a Mixtape on the server
    own_cover: bool = False                       # card 5d1ab4c8: the user chose its cover
    kassette: str | None = None                   # card dd6a3d1c: „LiDio: Kassette 60 30 7 1“ (see kassette.py)


@dataclass
class Genre:
    id: str
    name: str


@dataclass
class ShareUser:
    id: str
    name: str
    level: str          # none | read | write


@dataclass
class Sharing:
    users: list
    everyone: bool
    per_user: bool
    can_manage: bool = True
    foreign: bool = False   # card 7efa5c90: another account made it – only its maker may share it (Emby: 403)


class MissingNote:
    """What a playlist lacks lives in its description on the server (Emby/Jellyfin "Overview", Navidrome "comment") – the same
    block the Android app writes: a heading line, then one "♪ " line each."""
    HEADING = "Fehlt auf dem Server (LiDio):"
    ORIGIN = "Quelle: "

    @classmethod
    def read(cls, text):
        if not text or cls.HEADING not in text:
            return []
        return [l.strip()[2:].strip() for l in text.split(cls.HEADING, 1)[1].splitlines() if l.strip().startswith("♪ ") and l.strip()[2:].strip()]

    @classmethod
    def write(cls, text, missing):
        rest = (text or "").split(cls.HEADING, 1)[0].strip()
        return rest if not missing else (rest + "\n\n" + cls.HEADING + "\n" + "\n".join("♪ " + m for m in missing)).strip()

    @classmethod
    def origin(cls, text):
        return next((l.strip()[len(cls.ORIGIN):].strip() for l in (text or "").splitlines() if l.strip().startswith(cls.ORIGIN)), None)

    @classmethod
    def with_origin(cls, text, origin):
        lines = [l for l in (text or "").splitlines() if not l.strip().startswith(cls.ORIGIN)]
        return "\n".join([cls.ORIGIN + origin] + lines).strip()


@dataclass
class SearchResult:
    artists: list = field(default_factory=list)
    albums: list = field(default_factory=list)
    tracks: list = field(default_factory=list)
    playlists: list = field(default_factory=list)
    top: object = None          # card bc1257a8: the artist the search means („oasis“ → Oasis), for „Top-Treffer“


def _words(text):
    import re as _re, unicodedata
    t = unicodedata.normalize("NFKD", text or "").encode("ascii", "ignore").decode().lower()
    return [w for w in _re.split(r"[^a-z0-9]+", t) if w]


def best_artist(query, artists):
    """The artist the search means: the name equals the query, or starts with it (word by word)."""
    q = _words(query)
    if not q:
        return None
    for a in artists:
        if _words(a.name) == q:
            return a
    for a in artists:
        n = _words(a.name)
        if n[:len(q)] == q:
            return a
    return None


def rank_tracks(query, tracks):
    """Like Android's SearchRank (card 2957450e): every query word in artist or title first, artist and title together at the
    very top; otherwise the server's order stays."""
    q = set(_words(query))
    if not q:
        return tracks

    def score(t):
        artist, title = set(_words(t.artist)), set(_words(t.title))
        both = q <= (artist | title) and bool(q & artist) and bool(q & title)
        return 0 if both else 1 if q <= artist else 2 if q <= (artist | title) else 3
    return sorted(tracks, key=score)


def _request(url, headers=None, data=None, method=None, timeout=20):
    body = json.dumps(data).encode() if isinstance(data, (dict, list)) else data
    req = urllib.request.Request(url, data=body, method=method or ("POST" if body is not None else "GET"),
                                 headers={"Accept": "application/json", "Content-Type": "application/json", **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read()
            return json.loads(raw) if raw[:1] in (b"{", b"[") else raw
    except urllib.error.HTTPError as e:
        if e.code in (401, 403):
            raise ServerError(_("Anmeldung abgelehnt – Benutzername oder Passwort stimmen nicht."), e.code) from e
        raise ServerError(_("Der Server antwortet mit Fehler {code}.", code=e.code), e.code) from e
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise ServerError(_("Der Server ist nicht erreichbar.")) from e


def normal(address):
    a = address.strip().rstrip("/")
    return a if not a or "://" in a else "http://" + a


MIXTAPE, OWN_COVER = "LiDio: Mixtape", "LiDio: eigenes Cover"
KASSETTE = "LiDio: Kassette "                     # card dd6a3d1c, same prefix as kassette.PREFIX and Android


def _tags_of(j):
    return {t.get("Name") for t in j.get("TagItems") or []} | set(j.get("Tags") or [])


VARIOUS_MBID, VARIOUS_DISCOGS = "89ad4ac3-39f7-470e-963a-56509c546377", "194"   # MusicBrainz's and Discogs' "Various Artists"
VARIOUS_NAMES = {"various artists", "various", "va", "verschiedene interpreten", "varios artistas", "diverse interpreten", "artistes divers"}


def mistaken(j):
    """Card e05d2e1f: carries the ids of "Various Artists" but is someone else – Emby took ten of Olaf's artists (Janet Jackson,
    Billie Eilish, Calexico …) for it and gave them its picture and text."""
    ids = j.get("ProviderIds") or {}
    return (ids.get("MusicBrainzArtist") == VARIOUS_MBID or ids.get("DiscogsArtist") == VARIOUS_DISCOGS) and \
        (j.get("Name") or "").strip().lower() not in VARIOUS_NAMES


def _primary(j, fallback=True):
    """Michelle 12.11. (card 06f9b5f1, like Android's "id#tag"): the picture's tag in the cover id – a picture replaced (here, on
    the server, on the phone) gets a new address, so this computer's cover store loads it again instead of the old one forever."""
    tag = (j.get("ImageTags") or {}).get("Primary")
    if tag:
        return f"{j['Id']}#{tag}"
    if fallback and j.get("AlbumPrimaryImageTag") and j.get("AlbumId"):
        return f"{j['AlbumId']}#{j['AlbumPrimaryImageTag']}"
    return None


class MediaBrowser:
    """Emby and Jellyfin. Emby lives under /emby and takes X-Emby-Token; Jellyfin under / with "Authorization: MediaBrowser …"."""
    # Lists stay light: title counts, paths and media data cost Emby seconds (measured on Olaf's server, 05.10.2026).
    TRACK_FIELDS = "ParentIndexNumber,IndexNumber,ProductionYear,AlbumArtist"
    ALBUM_FIELDS = "ProductionYear,Genres,AlbumArtist,AlbumArtists"

    def __init__(self, kind, address, user_id="", token="", device=""):
        self.kind, self.address, self.user_id, self.token = kind, normal(address), user_id, token
        self.device = device or str(uuid.uuid4())
        self.base = self.address + ("/emby" if kind == "emby" and not self.address.endswith("/emby") else "")

    def _auth(self):
        info = f'MediaBrowser Client="{CLIENT}", Device="Ubuntu", DeviceId="{self.device}", Version="{VERSION}"'
        if self.token:
            info += f', Token="{self.token}"'
        h = {"X-Emby-Authorization": info, "Authorization": info}
        if self.token:
            h["X-Emby-Token"] = self.token
        return h

    # Card b9812a3d: params that already name what is asked for – no library on top.
    NARROWED = {"ParentId", "Ids", "AlbumIds", "ArtistIds", "AlbumArtistIds"}
    _libraries = {}         # (base, user) → the music library's id ("" = not narrowed)
    _missed = {}            # (base, user) → when Views last failed

    def music_library(self):
        """Card b9812a3d (Olaf 26.11.: „das ist aber eine musik app“, like Android): podcasts and audio books are libraries of their
        own (type audiobooks), their episodes are Audio like songs – every music question stays inside the music library. Several
        music libraries (or none): not narrowed. Asked once per server and user; a failure is asked again after a minute."""
        key = (self.base, self.user_id)
        if key in MediaBrowser._libraries:
            return MediaBrowser._libraries[key] or None
        import time as _t
        if _t.time() - MediaBrowser._missed.get(key, 0) < 60:
            return None
        try:
            music = [v["Id"] for v in self._views() if v.get("CollectionType") == "music" and v.get("Id")]
        except Exception:       # noqa: BLE001 – offline: asked again later
            MediaBrowser._missed[key] = _t.time()
            return None
        MediaBrowser._libraries[key] = music[0] if len(music) == 1 else ""
        return MediaBrowser._libraries[key] or None

    def _views(self):
        return _request(f"{self.base}/Users/{self.user_id}/Views", self._auth()).get("Items", [])

    def _in_music(self, path, params):
        music = path == f"/Users/{self.user_id}/Items" or (path.startswith("/Artists") and "/Similar" not in path) or path in ("/Genres", "/MusicGenres")
        if not music or any(k in params for k in self.NARROWED):
            return params
        types = str(params.get("IncludeItemTypes") or "")
        if "Playlist" in types or "Folder" in types or str(params.get("Recursive", "true")).lower() == "false":
            return params
        lib = self.music_library()
        return {**params, "ParentId": lib} if lib else params

    def _get(self, path, **params):
        params = self._in_music(path, params)
        q = urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
        return _request(f"{self.base}{path}{'?' + q if q else ''}", self._auth())

    def login(self, user, password):
        r = _request(f"{self.base}/Users/AuthenticateByName", self._auth(), {"Username": user, "Pw": password})
        self.token, self.user_id = r["AccessToken"], r["User"]["Id"]
        return self.token, self.user_id

    def check(self):
        info = self._get("/System/Info")
        return f"{'Emby' if self.kind == 'emby' else 'Jellyfin'} {info.get('Version', '')}".strip()

    def _items(self, **params):
        return self._get(f"/Users/{self.user_id}/Items", Recursive="true", **params).get("Items", [])

    @staticmethod
    def _track(j):
        artists = j.get("Artists") or []
        cover = _primary(j)
        return Track(j["Id"], j.get("Name") or _("Unbekannt"), ", ".join(artists) or j.get("AlbumArtist") or _("Unbekannt"), j.get("Album") or "",
                     j.get("AlbumId"), int((j.get("RunTimeTicks") or 0) / 10_000_000), j.get("IndexNumber"), j.get("ParentIndexNumber"),
                     j.get("ProductionYear"), cover, bool((j.get("UserData") or {}).get("IsFavorite")))

    @staticmethod
    def _artist(j):
        """Card e05d2e1f: no picture for an artist Emby mistook for "Various Artists" (the "VA – Compilations" word cloud)."""
        return Artist(j["Id"], j.get("Name") or "?", _primary(j, fallback=False) if not mistaken(j) else None)

    @staticmethod
    def _album(j):
        aa = (j.get("AlbumArtists") or [{}])[0]
        return Album(j["Id"], j.get("Name") or _("Unbekanntes Album"), j.get("AlbumArtist") or aa.get("Name") or _("Unbekannt"), aa.get("Id"),
                     j.get("ProductionYear"), _primary(j, fallback=False), (j.get("Genres") or [None])[0],
                     j.get("ChildCount") or 0)

    def albums(self, order="newest", size=100, offset=0):
        # Olaf 12.11. (card 3c35d35b): Emby keeps no play state for albums – recent and frequent come from the titles.
        if order in ("recent", "frequent"):
            return self._albums_by_titles(order == "recent", size, offset)
        sort = {"newest": ("DateCreated", "Descending"), "recent": ("DatePlayed", "Descending"), "title": ("SortName", "Ascending"),
                "frequent": ("PlayCount", "Descending"), "artist": ("AlbumArtist,SortName", "Ascending"), "year": ("ProductionYear,SortName", "Descending")}[order]
        return [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", Fields=self.ALBUM_FIELDS, SortBy=sort[0], SortOrder=sort[1],
                                                    Limit=size, StartIndex=offset)]

    def _albums_by_titles(self, recent, size, offset):
        ids, start = [], 0
        while len(ids) < offset + size and start < 1000:
            page = self._items(IncludeItemTypes="Audio", Filters="IsPlayed", SortBy="DatePlayed" if recent else "PlayCount,DatePlayed",
                               SortOrder="Descending", Fields="AlbumId", Limit=200, StartIndex=start)
            for j in page:
                if j.get("AlbumId") and j["AlbumId"] not in ids:
                    ids.append(j["AlbumId"])
            if len(page) < 200:
                break
            start += 200
        wanted = ids[offset:offset + size]
        if not wanted:
            return []
        # Michelle 12.11.: Emby 4.9 answers „Ids=…“ only with the type given (else 0 for a single id).
        by_id = {a.id: a for a in (self._album(j) for j in self._items(Ids=",".join(wanted), IncludeItemTypes="MusicAlbum", Fields=self.ALBUM_FIELDS))}
        return [by_id[i] for i in wanted if i in by_id]

    def album(self, album_id):
        a = self._album(self._get(f"/Users/{self.user_id}/Items/{album_id}"))
        tracks = [self._track(j) for j in self._items(ParentId=album_id, IncludeItemTypes="Audio", Fields=self.TRACK_FIELDS,
                                                       SortBy="ParentIndexNumber,IndexNumber,SortName")]
        return a, tracks

    def artists(self, first=None):
        """first: only that many, from "A" on – the top of the page at once (Michelle 11.11.: 7,709 took 9 s, the page stood empty)."""
        extra = {"Limit": first, "NameStartsWithOrGreater": "A"} if first else {}
        r = self._get("/Artists/AlbumArtists", UserId=self.user_id, Recursive="true", SortBy="SortName", Fields="ProviderIds", **extra)
        return [self._artist(j) for j in r.get("Items", [])]

    def artist(self, artist_id):
        a = self._get(f"/Users/{self.user_id}/Items/{artist_id}")
        albums = [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", AlbumArtistIds=artist_id, Fields=self.ALBUM_FIELDS + ",ChildCount",
                                                       SortBy="ProductionYear,SortName", SortOrder="Descending")]
        artist = self._artist(a)
        if mistaken(a):   # Janet Jackson twice, the second one right: its picture
            namesakes = self._get("/Artists/AlbumArtists", UserId=self.user_id, SearchTerm=artist.name, Fields="ProviderIds", Limit=10).get("Items", [])
            twin = next((self._artist(j) for j in namesakes if j["Id"] != artist.id and (j.get("Name") or "").lower() == artist.name.lower()
                         and not mistaken(j)), None)
            if twin:
                artist.cover_id = twin.cover_id
        return artist, albums

    def artist_extras(self, artist_id):
        """Michelle 11.11. (card da6a91d1): the rest of the artist's page like Android – the picture (own, else the backdrop), the
        text about them, the most played titles and similar artists (not "Various Artists", not themselves). Each part on its own:
        what fails stays empty."""
        out = {"picture": None, "about": None, "top": [], "similar": []}
        try:
            a = self._get(f"/Users/{self.user_id}/Items/{artist_id}", Fields="Overview,BackdropImageTags")
            key = "api_key" if self.kind == "emby" else "ApiKey"
            if "Primary" in (a.get("ImageTags") or {}) and not mistaken(a):
                out["picture"] = self.cover_url(_primary(a, fallback=False) or artist_id, 1200)    # the tag: a new picture shows
            elif a.get("BackdropImageTags") and not mistaken(a):
                out["picture"] = f"{self.base}/Items/{artist_id}/Images/Backdrop/0?maxWidth=1200&quality=90&{key}={self.token}"
            if not mistaken(a):
                out["about"] = re.sub(r"<[^>]+>", "", a.get("Overview") or "").strip() or None
            name = (a.get("Name") or "").lower()
        except ServerError:
            name = ""
        try:
            out["top"] = [self._track(j) for j in self._items(IncludeItemTypes="Audio", ArtistIds=artist_id, Fields=self.TRACK_FIELDS,
                                                              SortBy="PlayCount,SortName", SortOrder="Descending", Limit=10)]
        except ServerError:
            pass
        try:
            items = self._get(f"/Artists/{artist_id}/Similar", UserId=self.user_id, Limit=14).get("Items", [])
            out["similar"] = [self._artist(j) for j in items if not mistaken(j) and (j.get("Name") or "").lower() != name][:12]
        except ServerError:
            pass
        return out

    def tracks(self, size=500, offset=0):
        return [self._track(j) for j in self._items(IncludeItemTypes="Audio", Fields=self.TRACK_FIELDS, SortBy="SortName", Limit=size, StartIndex=offset)]

    # Olaf 12.11.2026: „wenn wir playlists löschen, sollen sie nur dem konto nicht mehr zugeordnet sein“ – the playlists this user
    # took out of their library, per user on the server (DisplayPreferences, shared with LiDio on Android: "lidio-ausgeblendet").
    HIDDEN = "/DisplayPreferences/lidio-ausgeblendet"

    def _hidden_prefs(self):
        try:
            return self._get(self.HIDDEN, userId=self.user_id, client="lidio") or {}
        except ServerError:
            return {}

    def hidden_playlists(self):
        cp = self._hidden_prefs().get("CustomPrefs") or {}
        return {k[4:]: v for k, v in cp.items() if k.startswith("aus:")}

    def hide_playlist(self, playlist_id, name, hidden=True):
        p = self._hidden_prefs(); p["Id"] = "lidio-ausgeblendet"; p["Client"] = "lidio"
        cp = p.setdefault("CustomPrefs", {}) or {}
        p["CustomPrefs"] = cp
        if hidden:
            cp["aus:" + playlist_id] = name
        else:
            cp.pop("aus:" + playlist_id, None)
        _request(f"{self.base}{self.HIDDEN}?userId={self.user_id}&client=lidio", self._auth(), p)
        if (playlist_id in self.hidden_playlists()) != hidden:
            raise ServerError(_("Der Server hat es nicht behalten."))

    def playlists(self):
        try:
            hidden = set(self.hidden_playlists())
        except Exception:      # noqa: BLE001
            hidden = set()
        return [p for p in self._all_playlists() if p.id not in hidden]

    def _all_playlists(self):
        views = self._get(f"/Users/{self.user_id}/Views").get("Items", [])
        folder = next((v["Id"] for v in views if v.get("CollectionType") == "playlists"), None)
        items = self._items(ParentId=folder, SortBy="SortName", Fields="MediaType,Overview,Tags") if folder else \
            self._items(IncludeItemTypes="Playlist", SortBy="SortName", Fields="MediaType,Overview,Tags")
        return [self._playlist(j) for j in items if j.get("MediaType") != "Video" and j.get("Type", "Playlist") == "Playlist"]

    @staticmethod
    def _playlist(j, count=0):
        return Playlist(j["Id"], j.get("Name") or "Playlist", count, _primary(j, fallback=False),
                        MissingNote.read(j.get("Overview")), MissingNote.origin(j.get("Overview")), MIXTAPE in _tags_of(j), OWN_COVER in _tags_of(j),
                        next((x for x in _tags_of(j) if x and x.startswith(KASSETTE)), None))

    def playlist(self, playlist_id):
        p = self._get(f"/Users/{self.user_id}/Items/{playlist_id}")
        items = self._get(f"/Playlists/{playlist_id}/Items", UserId=self.user_id, Fields=self.TRACK_FIELDS).get("Items", [])
        tracks = []
        for j in items:
            t = self._track(j); t.entry_id = j.get("PlaylistItemId"); tracks.append(t)
        return self._playlist(p, len(tracks)), tracks

    # ---------- playlists: create, add, remove, rename, delete, share ----------
    def create_playlist(self, name, tracks):
        ids = [t.id for t in tracks]
        first, rest = ids[:100], [ids[i:i + 100] for i in range(100, len(ids), 100)]
        # An empty "Ids" makes Emby fail ("Unrecognized Guid format") – a new, empty Mixtape leaves it out.
        params = {"Name": name, "UserId": self.user_id, "MediaType": "Audio", **({"Ids": ",".join(first)} if first else {})}
        body = {"Name": name, "UserId": self.user_id, "MediaType": "Audio", **({"Ids": first} if first else {})}
        r = _request(f"{self.base}/Playlists?{urllib.parse.urlencode(params)}", self._auth(), body)
        pid = (r or {}).get("Id") if isinstance(r, dict) else None
        if not pid:
            raise ServerError(_("Die Playlist wurde nicht angelegt."))
        for chunk in rest:
            self.add_to_playlist(pid, [], chunk)
        return Playlist(pid, name, len(ids))

    def add_to_playlist(self, playlist_id, tracks, ids=None):
        ids = ids or [t.id for t in tracks]
        for i in range(0, len(ids), 100):
            _request(f"{self.base}/Playlists/{playlist_id}/Items?Ids={','.join(ids[i:i + 100])}&UserId={self.user_id}", self._auth(), b"{}")

    def place_of(self, kind, letter):
        """Card 121e96f0 (like Android's guess): where a letter starts in the server's sorted list – one counting question
        (NameLessThan, Limit 0). kind: "Audio" or "MusicAlbum"; „#“ is the start."""
        if letter == "#":
            return 0
        j = self._get(f"/Users/{self.user_id}/Items", Recursive="true", IncludeItemTypes=kind, NameLessThan=letter, Limit=0,
                      EnableImages="false", EnableUserData="false")
        return int(j.get("TotalRecordCount", 0))

    def move_in_playlist(self, playlist_id, track, index):
        """Michelle 12.11. (gap 22, like Android's „Bearbeiten“): one title of the playlist to another place (0 = first)."""
        if not getattr(track, "entry_id", None):
            raise ServerError(_("Dieser Titel lässt sich hier nicht verschieben."))
        _request(f"{self.base}/Playlists/{playlist_id}/Items/{track.entry_id}/Move/{index}", self._auth(), b"")

    def put_back(self, playlist_id, placed):
        """Michelle 12.11. (gap 5, like Android's „Widerrufen“): removed titles back at their places – [(index, track), …]."""
        self.add_to_playlist(playlist_id, [t for _i, t in placed])
        entries = self.playlist(playlist_id)[1]
        tail = entries[len(entries) - len(placed):]
        for (index, _t), e in sorted(zip(placed, tail), key=lambda x: x[0][0]):
            if getattr(e, "entry_id", None):
                _request(f"{self.base}/Playlists/{playlist_id}/Items/{e.entry_id}/Move/{index}", self._auth(), b"")

    def remove_from_playlist(self, playlist_id, tracks):
        # Emby/Jellyfin remove by the entry id – the same title twice stays once (card 29c6affc).
        entries = [t.entry_id for t in tracks if getattr(t, "entry_id", None)]
        if entries:
            _request(f"{self.base}/Playlists/{playlist_id}/Items?EntryIds={','.join(entries)}", self._auth(), None, "DELETE")

    def set_series(self, book_id, name, volume):
        """Card 5b566a07 (Olaf 26.11.: the Odyssee, in the app): the book folder's tags „Reihe: …“, „Band: n“ (name None: none),
        the other tags stay, „Tags“ locked; one item by its id, never a scan. → "ok", "not allowed" (no administrator) or "failed"."""
        try:
            item = self._get(f"/Users/{self.user_id}/Items/{book_id}")
            mine = lambda t: t.startswith("Reihe: ") or t.startswith("Band: ")
            add = [f"Reihe: {name.strip()}"] + ([f"Band: {volume}"] if volume else []) if name and name.strip() else []
            if "TagItems" in item or "Tags" not in item:
                item["TagItems"] = [t for t in item.get("TagItems") or [] if not mine(t.get("Name", ""))] + [{"Name": t} for t in add]
            if "Tags" in item:
                item["Tags"] = [t for t in item.get("Tags") or [] if not mine(t)] + add
            locked = item.get("LockedFields") or []
            item["LockedFields"] = locked + ([] if "Tags" in locked else ["Tags"])
            _request(f"{self.base}/Items/{book_id}", self._auth(), item)
            return "ok"
        except ServerError as e:
            return "not allowed" if e.status in (401, 403) else "failed"
        except Exception:       # noqa: BLE001
            return "failed"

    def rename_playlist(self, playlist_id, name):
        # Emby writes its own playlist files from the database – only ever change them through the API (lesson of 05.10.2026).
        item = self._get(f"/Users/{self.user_id}/Items/{playlist_id}")
        item["Name"] = name
        _request(f"{self.base}/Items/{playlist_id}", self._auth(), item)

    def delete_playlist(self, playlist_id):
        _request(f"{self.base}/Items/{playlist_id}", self._auth(), None, "DELETE")

    def track(self, track_id):
        try:
            return self._track(self._get(f"/Users/{self.user_id}/Items/{track_id}", Fields=self.TRACK_FIELDS))
        except (ServerError, KeyError):
            return None

    def wait_filled(self, playlist_id, count, seconds=40):
        """Emby writes a playlist's file from its database whenever the item is saved – save description or picture only once
        it has all titles, or it writes the playlist back empty (lesson of 05.10.2026)."""
        import time
        end = time.time() + seconds
        while time.time() < end:
            n = (self._get(f"/Users/{self.user_id}/Items/{playlist_id}", Fields="ChildCount").get("ChildCount") or 0)
            if n >= count:
                return True
            time.sleep(1.5)
        return False

    def set_playlist_cover(self, playlist_id, jpeg, own=False):
        """own = chosen by the user (card 5d1ab4c8): marked on the server; automatic pictures never replace a marked one
        (Olaf 06.10.2026: „selbst gewählte Playlist-Cover haben immer Vorrang“)."""
        marked = OWN_COVER in _tags_of(self._get(f"/Users/{self.user_id}/Items/{playlist_id}"))
        if marked and not own:
            return False
        _request(f"{self.base}/Items/{playlist_id}/Images/Primary", {**self._auth(), "Content-Type": "image/jpeg"}, base64.b64encode(jpeg))
        if own and not marked:
            self._tag(playlist_id, OWN_COVER, True)
        return True

    def set_cover(self, item_id, jpeg):
        """Olaf 12.11. (card 06f9b5f1): any item's picture – album, artist, playlist – marked as LiDio's own; an account that may not
        set pictures is told so plainly."""
        try:
            _request(f"{self.base}/Items/{item_id}/Images/Primary", {**self._auth(), "Content-Type": "image/jpeg"}, base64.b64encode(jpeg))
        except ServerError as e:
            if e.status in (401, 403):
                raise ServerError(_("Dein Konto darf auf dem Server keine Bilder setzen – das kann nur ein Konto mit Verwaltungsrechten.")) from e
            raise
        try:
            if OWN_COVER not in _tags_of(self._get(f"/Users/{self.user_id}/Items/{item_id}")):
                self._tag(item_id, OWN_COVER, True)
        except ServerError:
            pass
        return True

    def mark_mixtape(self, playlist_id, on=True):
        self._tag(playlist_id, MIXTAPE, on)

    def set_kassette(self, playlist_id, tag):
        """Card dd6a3d1c: the playlist's cassette plan as one tag (None = no cassette any more); the old one goes."""
        item = self._get(f"/Users/{self.user_id}/Items/{playlist_id}")
        if self.kind == "emby":
            items = [x for x in item.get("TagItems") or [] if not (x.get("Name") or "").startswith(KASSETTE)]
            item["TagItems"] = items + ([{"Name": tag}] if tag else [])
        else:
            item["Tags"] = [x for x in item.get("Tags") or [] if not x.startswith(KASSETTE)] + ([tag] if tag else [])
        _request(f"{self.base}/Items/{playlist_id}", self._auth(), item)

    def _tag(self, item_id, tag, on):
        """Tags: Emby keeps them as "TagItems" ({Name}), Jellyfin as "Tags" (strings)."""
        item = self._get(f"/Users/{self.user_id}/Items/{item_id}")
        if (tag in _tags_of(item)) == on:
            return
        if self.kind == "emby":
            items = [t for t in item.get("TagItems") or [] if t.get("Name") != tag]
            item["TagItems"] = items + ([{"Name": tag}] if on else [])
        else:
            item["Tags"] = [t for t in item.get("Tags") or [] if t != tag] + ([tag] if on else [])
        _request(f"{self.base}/Items/{item_id}", self._auth(), item)

    def note_missing(self, playlist_id, missing):
        item = self._get(f"/Users/{self.user_id}/Items/{playlist_id}")
        item["Overview"] = MissingNote.write(item.get("Overview"), missing)
        locked = item.get("LockedFields") or []
        if "Overview" not in locked:
            locked.append("Overview")
        item["LockedFields"] = locked
        _request(f"{self.base}/Items/{playlist_id}", self._auth(), item)

    def sharing(self, playlist_id):
        """Emby 4.9: access per item; Jellyfin 10.9: the playlist's Shares + OpenAccess."""
        if self.kind == "emby":
            # Olaf 11.11. ("an Erika … nicht möglich"): Emby answers 403 when another account made the playlist, even to an admin.
            try:
                everyone = self._get("/Users/ItemAccess", ItemId=playlist_id).get("Items", [])
            except ServerError as e:
                if e.status == 403:
                    return Sharing([], False, True, False, foreign=True)
                raise
            me = next((u.get("UserItemShareLevel") for u in everyone if u.get("Id") == self.user_id), "None") or "None"
            users = [ShareUser(u["Id"], u.get("Name") or "?", {"Read": "read", "None": "none", "": "none"}.get(u.get("UserItemShareLevel") or "", "write"))
                     for u in everyone if u.get("Id") != self.user_id]
            return Sharing(users, bool(users) and all(u.level != "none" for u in users), True, me.startswith("Manage"))
        p = self._get(f"/Playlists/{playlist_id}")
        shares = {s.get("UserId"): ("write" if s.get("CanEdit") else "read") for s in p.get("Shares") or []}
        try:
            people = _request(f"{self.base}/Users", self._auth())
        except ServerError:
            people = _request(f"{self.base}/Users/Public", self._auth())
        return Sharing([ShareUser(u["Id"], u.get("Name") or "?", shares.get(u["Id"], "none")) for u in people if u["Id"] != self.user_id],
                       bool(p.get("OpenAccess")), True)

    def share(self, playlist_id, users, everyone):
        """users: {user id: none|read|write}."""
        if self.kind == "emby":
            wanted = {k: ("read" if everyone and v == "none" else v) for k, v in users.items()}
            for level in set(wanted.values()):
                ids = [k for k, v in wanted.items() if v == level]
                _request(f"{self.base}/Items/Access", self._auth(), {"ItemIds": [playlist_id], "UserIds": ids,
                                                                      "ItemAccess": {"read": "Read", "write": "Write"}.get(level, "None")})
        else:
            _request(f"{self.base}/Playlists/{playlist_id}", self._auth(),
                     {"OpenAccess": everyone, "Users": [{"UserId": k, "CanEdit": v == "write"} for k, v in users.items() if v != "none"]})

    # ---------- start page ----------
    def discover(self, count=50):
        return [self._track(j) for j in self._items(IncludeItemTypes="Audio", Filters="IsUnplayed", SortBy="Random", Limit=count, Fields=self.TRACK_FIELDS)]

    def genres(self):
        return [Genre(j["Id"], j.get("Name") or "") for j in self._get("/MusicGenres", UserId=self.user_id, Recursive="true", Limit=24).get("Items", [])]

    def genre_albums(self, genre):
        return [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", Fields=self.ALBUM_FIELDS, GenreIds=genre.id, SortBy="DateCreated",
                                                    SortOrder="Descending", Limit=200)]

    def download_url(self, track):
        """The original file, for keeping it on this computer."""
        return f"{self.base}/Items/{track.id}/Download?{'api_key' if self.kind == 'emby' else 'ApiKey'}={self.token}"

    def server_id(self):
        try:
            return _request(f"{self.base}/System/Info/Public").get("Id", "")
        except ServerError:
            return ""

    def favorites(self):
        return [self._track(j) for j in self._items(IncludeItemTypes="Audio", Filters="IsFavorite", Fields=self.TRACK_FIELDS, SortBy="SortName")]

    def set_favorite(self, track, on):
        _request(f"{self.base}/Users/{self.user_id}/FavoriteItems/{track.id}", self._auth(), b"" if on else None, "POST" if on else "DELETE")

    # Card cfbba4ad (Apple Music, point 7, like Android): ★ on albums, playlists and artists – kind is "album", "playlist", "artist".
    favorite_kinds = ("album", "playlist", "artist")

    def set_favorite_item(self, kind, item_id, on):
        _request(f"{self.base}/Users/{self.user_id}/FavoriteItems/{item_id}", self._auth(), b"" if on else None, "POST" if on else "DELETE")

    def favorite_items(self):
        """The ids of the favourite albums, playlists and album artists (Emby keeps artists apart)."""
        items = [j["Id"] for j in self._items(IncludeItemTypes="MusicAlbum,Playlist", Filters="IsFavorite", Fields="", EnableImages="false")]
        artists = [j["Id"] for j in self._get("/Artists/AlbumArtists", UserId=self.user_id, Recursive="true", Filters="IsFavorite",
                                              EnableImages="false", EnableUserData="false").get("Items", [])]
        return set(items + artists)

    def favorite_albums(self, order="newest"):
        sort = {"title": ("SortName", "Ascending"), "artist": ("AlbumArtist,SortName", "Ascending"),
                "year": ("ProductionYear,SortName", "Descending")}.get(order, ("DateCreated", "Descending"))
        return [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", Filters="IsFavorite", Fields=self.ALBUM_FIELDS,
                                                    SortBy=sort[0], SortOrder=sort[1])]

    def spoken_libraries(self):
        """Card b9812a3d: the libraries of type audiobooks – with „Podcast“ in the name podcasts, else audio books."""
        from .spoken import Library
        return [Library(v["Id"], v.get("Name") or "", "podcasts" if "podcast" in (v.get("Name") or "").lower() else "books")
                for v in self._views() if v.get("CollectionType") == "audiobooks" and v.get("Id")]

    def spoken(self, library):
        """All episodes of a library in one question, grouped by their folder (a show, a book); a second asks the folders."""
        from . import spoken as S
        items = self._get(f"/Users/{self.user_id}/Items", ParentId=library.id, Recursive="true", IncludeItemTypes="Audio",
                          Fields=self.TRACK_FIELDS + ",Path,ParentId,PremiereDate,DateCreated,SortName", SortBy="SortName", Limit=5000).get("Items", [])
        groups = {}
        for j in items:
            groups.setdefault(j.get("ParentId") or j.get("AlbumId") or "", []).append(j)
        # Card 444f277b: the albums' tags („Reihe: Gentle Giants“, „Band: 2“) – one question for the whole library.
        albums = {}
        if library.kind == "books":
            try:
                for a in self._get(f"/Users/{self.user_id}/Items", ParentId=library.id, Recursive="true", IncludeItemTypes="MusicAlbum",
                                   Fields="Tags", EnableUserData="false", EnableImages="false", Limit=5000).get("Items", []):
                    albums[a.get("Id")] = sorted(t for t in _tags_of(a) if t)   # Emby: TagItems, Jellyfin: Tags (Michelle 26.11.)
            except Exception:       # noqa: BLE001 – no series then
                pass
        folders = {}
        ids = [i for i in groups if i]
        for n in range(0, len(ids), 100):
            try:
                # UserData for „Möchte ich hören“ (card 444f277b: the favourite mark on the book's folder).
                for f in self._get(f"/Users/{self.user_id}/Items", Ids=",".join(ids[n:n + 100]), Fields="Overview,Tags,Path").get("Items", []):
                    folders[f["Id"]] = f
            except Exception:       # noqa: BLE001 – names then come from the titles' album
                pass
        shows = []
        for fid, js in groups.items():
            eps = []
            for j in js:
                t = self._track(j)
                t.path = j.get("Path")
                if library.kind == "podcasts":
                    t.title = S.clean_title(t.title)
                ud = j.get("UserData") or {}
                eps.append(S.Episode(t, bool(ud.get("Played")), int((ud.get("PlaybackPositionTicks") or 0) / 10_000_000),
                                     S.date_of(j.get("PremiereDate"), j.get("Path"), j.get("DateCreated"))))
            folder = folders.get(fid) or {}
            artists = [e.track.artist for e in eps if e.track.artist and e.track.artist != _("Unbekannt")]
            author = max(set(artists), key=artists.count) if artists else ""
            if library.kind == "books":
                author = S.author_folder(folder.get("Path"), library.name) or author
            cover = _primary(folder, fallback=False) if folder else None
            cover = cover or next((e.track.cover_id for e in eps if e.track.cover_id), None)
            title = folder.get("Name") or next((j.get("Album") for j in js if j.get("Album")), None) or _("Unbekannt")
            # Card 5b566a07: the folder's own tags (set by hand, „Reihe bearbeiten“) come before the album's.
            folder_tags = [t.get("Name", "") for t in folder.get("TagItems") or []] + [t for t in folder.get("Tags") or [] if isinstance(t, str)]
            tags = folder_tags if any(t.startswith("Reihe: ") for t in folder_tags) else \
                next((albums[e.track.album_id] for e in eps if e.track.album_id in albums), [])
            series, volume = S.series_of(tags)
            wanted = bool((folder.get("UserData") or {}).get("IsFavorite"))
            about = S.plain_text(folder.get("Overview"))
            # Emby keeps no genres on a plain folder – the LiDio-Lader sets them as its tags „Genre: …“ (Emby TagItems, Jellyfin Tags).
            genres = S.genre_tags(folder_tags)
            shows.append(S.Show(fid, title, author, cover, S.order(library.kind, eps), series, volume, wanted, about, genres))
        return sorted(shows, key=lambda s: -s.newest) if library.kind == "podcasts" else S.book_order(shows)

    def search_spoken(self, query):
        """Michelle 26.11. („Reckoning“ found only music): titles of the spoken-word libraries by name, each as its book or show
        (the folder it lies in) – one question per library; as (folder id, title, author, cover id, kind)."""
        from . import spoken as S
        hits, seen = [], set()
        for lib in self.spoken_libraries():
            try:
                items = self._get(f"/Users/{self.user_id}/Items", ParentId=lib.id, Recursive="true", IncludeItemTypes="Audio", SearchTerm=query,
                                  Fields=self.TRACK_FIELDS + ",ParentId", Limit=30).get("Items", [])
            except ServerError:
                continue
            for j in items:
                folder = j.get("ParentId")
                if not folder or folder in seen:
                    continue
                seen.add(folder)
                t = self._track(j)
                hits.append(S.SpokenHit(folder, S.clean_title(t.album or t.title), t.artist or "", t.cover_id, lib.kind))
        hits = hits[:12]
        # Michelle 26.11. („Frankenstein“ showed „13 Frankenstein“): the book or show by its folder's name, as on its page – one question.
        if hits:
            try:
                folders = {j.get("Id"): j for j in self._get(f"/Users/{self.user_id}/Items", Ids=",".join(h.id for h in hits),
                                                              Fields="SortName", EnableUserData="false").get("Items", [])}
            except ServerError:
                folders = {}
            for h in hits:
                j = folders.get(h.id)
                if j:
                    h.title = j.get("Name") or h.title
                    if "Primary" in (j.get("ImageTags") or {}):
                        h.cover_id = h.id
        return hits

    def chapters(self, track):
        """Card 02e36a5c: the chapters the file brings (m4b), as (name, start in seconds) – Emby/Jellyfin read them themselves."""
        j = self._get(f"/Users/{self.user_id}/Items/{track.id}", Fields="Chapters")
        return [(c.get("Name") or "", (c.get("StartPositionTicks") or 0) / 10_000_000) for c in j.get("Chapters") or []]

    # Card fa7c0a73: the bookmarks per user on the server (DisplayPreferences „lidio-lesezeichen“, shared with Android).
    BOOKMARKS = "/DisplayPreferences/lidio-lesezeichen"

    def bookmarks(self):
        """{title id: JSON list} as the server keeps them – None when it does not answer."""
        try:
            j = self._get(self.BOOKMARKS, userId=self.user_id, client="lidio") or {}
        except ServerError:
            return None
        return {k: v for k, v in (j.get("CustomPrefs") or {}).items() if isinstance(v, str)}

    def save_bookmarks(self, all_marks):
        body = {"Id": "lidio-lesezeichen", "Client": "lidio", "SortOrder": "Ascending", "CustomPrefs": dict(all_marks)}
        try:
            _request(f"{self.base}{self.BOOKMARKS}?userId={self.user_id}&client=lidio", self._auth(), body)
            return True
        except ServerError:
            return False

    def set_played(self, track, played):
        url = f"{self.base}/Users/{self.user_id}/PlayedItems/{track.id}"
        _request(url, self._auth(), {} if played else None, method="POST" if played else "DELETE")
        return True

    def save_position(self, track, seconds):
        """Like any Emby player: „playing“ and „stopped“ at this place – the server keeps it for every device. True when the
        server has it (c16e4957: otherwise it is kept and sent later)."""
        body = {"ItemId": track.id, "PositionTicks": int(seconds * 10_000_000), "CanSeek": True, "PlayMethod": "DirectStream",
                "PlaySessionId": f"lidio-spoken-{track.id}"}
        ok = False
        for path in ("/Sessions/Playing", "/Sessions/Playing/Stopped"):
            try:
                _request(f"{self.base}{path}", self._auth(), body); ok = True
            except Exception:       # noqa: BLE001 – best effort
                ok = False
        return ok

    def similar(self, track, count=30):
        mix = self._similar(track, count)
        # Card b9812a3d: the mix may reach into podcasts and audio books – only the music library's titles go on.
        lib = self.music_library()
        if not lib or not mix:
            return mix
        try:
            ok = {j["Id"] for j in self._get(f"/Users/{self.user_id}/Items", Ids=",".join(t.id for t in mix), ParentId=lib, Recursive="true",
                                             Fields="", EnableImages="false", EnableUserData="false").get("Items", [])}
        except Exception:       # noqa: BLE001
            return mix
        return [t for t in mix if t.id in ok]

    def _similar(self, track, count=30):
        return [self._track(j) for j in self._get(f"/Items/{track.id}/InstantMix", UserId=self.user_id, Limit=count, Fields=self.TRACK_FIELDS)
                .get("Items", []) if j["Id"] != track.id]

    def add_music_search(self, query):
        """Card a6ffa818: Emby's SearchTerm on titles looks at their names only ("Stranglers" found nothing). Like iOS
        „Musik hinzufügen“ the titles of the artists and albums the search finds come after the own hits, asked at once."""
        from concurrent.futures import ThreadPoolExecutor

        def quiet(f):
            try:
                return f()
            except Exception:      # noqa: BLE001
                return []
        with ThreadPoolExecutor(6) as pool:
            artists = pool.submit(quiet, lambda: [j["Id"] for j in self._get("/Artists", UserId=self.user_id, SearchTerm=query, Limit=3,
                                                                              EnableImages="false", EnableUserData="false").get("Items", [])])
            albums = pool.submit(quiet, lambda: [j["Id"] for j in self._items(IncludeItemTypes="MusicAlbum", SearchTerm=query, Limit=3)])
            titles = [self._track(j) for j in self._items(IncludeItemTypes="Audio", SearchTerm=query, Limit=60, Fields=self.TRACK_FIELDS)]
            more = [pool.submit(quiet, lambda i=i: self._items(IncludeItemTypes="Audio", ArtistIds=i, SortBy="PlayCount,SortName",
                                                               SortOrder="Descending", Limit=50, Fields=self.TRACK_FIELDS)) for i in artists.result()]
            more += [pool.submit(quiet, lambda i=i: self._items(ParentId=i, IncludeItemTypes="Audio", SortBy="ParentIndexNumber,IndexNumber,SortName",
                                                                Fields=self.TRACK_FIELDS)) for i in albums.result()]
            seen, out = set(), []
            for t in titles + [self._track(j) for f in more for j in f.result()]:
                if t.id not in seen:
                    seen.add(t.id); out.append(t)
        return out[:150]

    def search(self, query):
        """Card bc1257a8 (Olaf: the search is slow, „oasis“ brought hardly any Oasis): the four questions go out at once (they took
        0.12–0.22 s each, one after the other), the playlists are kept for a minute instead of loaded per letter, and – Emby's
        SearchTerm looks at names only – the titles of an artist whose name fits come first, ordered by fit like Android (2957450e)."""
        from concurrent.futures import ThreadPoolExecutor

        def quiet(f):
            try:
                return f()
            except Exception:      # noqa: BLE001 – one part missing is better than no result
                return []
        with ThreadPoolExecutor(4) as pool:
            fa = pool.submit(quiet, lambda: [self._artist(j) for j in self._get("/Artists/AlbumArtists", UserId=self.user_id, SearchTerm=query,
                                                                               Limit=12, Fields="ProviderIds").get("Items", [])])
            fb = pool.submit(quiet, lambda: [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", SearchTerm=query, Limit=24,
                                                                                   Fields=self.ALBUM_FIELDS)])
            ft = pool.submit(quiet, lambda: [self._track(j) for j in self._items(IncludeItemTypes="Audio", SearchTerm=query, Limit=60,
                                                                                   Fields=self.TRACK_FIELDS)])
            fp = pool.submit(quiet, lambda: [p for p in self._playlists_kept() if query.lower() in p.name.lower()])
            artists = fa.result()
            top = best_artist(query, artists)
            own = quiet(lambda: [self._track(j) for j in self._items(IncludeItemTypes="Audio", ArtistIds=top.id, SortBy="PlayCount,SortName",
                                                                       SortOrder="Descending", Limit=40, Fields=self.TRACK_FIELDS)]) if top else []
            tracks = rank_tracks(query, own + [t for t in ft.result() if t.id not in {o.id for o in own}])
            result = SearchResult(artists, fb.result(), tracks, fp.result())
        result.top = top
        return result

    def _playlists_kept(self):
        import time
        kept = getattr(self, "_kept_playlists", None)
        if kept and time.monotonic() - kept[0] < 60:
            return kept[1]
        lists = self.playlists()
        self._kept_playlists = (time.monotonic(), lists)
        return lists

    def stream_url(self, track):
        # The universal stream: the original file when GStreamer can play it, else the server converts.
        q = urllib.parse.urlencode({"UserId": self.user_id, "DeviceId": self.device, "api_key" if self.kind == "emby" else "ApiKey": self.token,
                                    "Container": "opus,webm|opus,mp3,aac,m4a|aac,m4a|alac,m4b|aac,mp4|aac,flac,webma,webm|webma,wav,ogg",
                                    "TranscodingContainer": "mp3", "TranscodingProtocol": "http", "AudioCodec": "mp3",
                                    # Michelle 12.11. (gap 4, like Android): the chosen quality – 0 is the original file.
                                    "MaxStreamingBitrate": MAX_KBIT[0] * 1000 if MAX_KBIT[0] else 140000000})
        return f"{self.base}/Audio/{track.id}/universal?{q}"

    def cover_url(self, cover_id, size=300):
        item, _sep, tag = str(cover_id).partition("#")
        return (f"{self.base}/Items/{item}/Images/Primary?maxHeight={size}&maxWidth={size}&quality=90" + (f"&tag={tag}" if tag else "") +
                f"&{'api_key' if self.kind == 'emby' else 'ApiKey'}={self.token}")

    def album_cover(self, album_id, size=300):
        """An album without its own picture: the embedded cover of one of its titles."""
        items = self._items(ParentId=album_id, IncludeItemTypes="Audio", Limit=1, Fields="ParentIndexNumber", SortBy="IndexNumber")
        return self.cover_url(items[0]["Id"], size) if items and "Primary" in (items[0].get("ImageTags") or {}) else None

    def played(self, track):
        try:
            _request(f"{self.base}/Users/{self.user_id}/PlayedItems/{track.id}", self._auth(), b"")
        except ServerError:
            pass


class Subsonic:
    """Navidrome over the Subsonic API (salted token, JSON)."""

    def __init__(self, address, user, password):
        self.kind, self.address, self.user, self.password = "navidrome", normal(address), user, password

    def _params(self, **extra):
        salt = "".join(random.choices(string.ascii_lowercase + string.digits, k=12))
        token = hashlib.md5((self.password + salt).encode()).hexdigest()
        return {"u": self.user, "t": token, "s": salt, "v": "1.16.1", "c": CLIENT, "f": "json", **{k: v for k, v in extra.items() if v is not None}}

    def _url(self, method, **params):
        return f"{self.address}/rest/{method}.view?" + urllib.parse.urlencode(self._params(**params), doseq=True)

    def _call(self, method, **params):
        r = _request(self._url(method, **params))["subsonic-response"]
        if r.get("status") != "ok":
            code = (r.get("error") or {}).get("code")
            raise ServerError(_("Anmeldung abgelehnt – Benutzername oder Passwort stimmen nicht.") if code in (40, 41) else
                              (r.get("error") or {}).get("message") or _("Der Server hat abgelehnt."))
        return r

    def check(self):
        r = self._call("ping")
        return f"Navidrome {r.get('serverVersion', '')}".strip()

    @staticmethod
    def _track(j):
        return Track(j["id"], j.get("title") or _("Unbekannt"), j.get("artist") or _("Unbekannt"), j.get("album") or "", j.get("albumId"),
                     j.get("duration") or 0, j.get("track"), j.get("discNumber"), j.get("year") or None, j.get("coverArt"), "starred" in j)

    @staticmethod
    def _album(j):
        return Album(j["id"], j.get("name") or j.get("title") or "?", j.get("artist") or "?", j.get("artistId"), j.get("year") or None,
                     j.get("coverArt"), j.get("genre"), j.get("songCount") or 0)

    def albums(self, order="newest", size=100, offset=0):
        t = {"newest": "newest", "recent": "recent", "frequent": "frequent", "title": "alphabeticalByName", "artist": "alphabeticalByArtist", "year": "byYear"}[order]
        extra = {"fromYear": 3000, "toYear": 0} if order == "year" else {}
        return [self._album(j) for j in self._call("getAlbumList2", type=t, size=size, offset=offset, **extra)["albumList2"].get("album", [])]

    def album(self, album_id):
        a = self._call("getAlbum", id=album_id)["album"]
        return self._album(a), [self._track(j) for j in a.get("song", [])]

    def artists(self):
        out = []
        for idx in self._call("getArtists")["artists"].get("index", []):
            out += [Artist(j["id"], j["name"], j.get("coverArt")) for j in idx.get("artist", [])]
        return out

    def artist(self, artist_id):
        a = self._call("getArtist", id=artist_id)["artist"]
        return Artist(a["id"], a["name"], a.get("coverArt")), [self._album(j) for j in a.get("album", [])]

    def artist_extras(self, artist_id):
        """Like Android: biography, picture and similar artists (getArtistInfo2), top titles (getTopSongs) – each may be missing."""
        out = {"picture": None, "about": None, "top": [], "similar": []}
        name = ""
        try:
            info = self._call("getArtistInfo2", id=artist_id, count=12).get("artistInfo2", {})
            out["about"] = re.sub(r"<[^>]+>", "", info.get("biography") or "").strip() or None
            out["picture"] = info.get("largeImageUrl") or None
            out["similar"] = [Artist(j["id"], j["name"], j.get("coverArt")) for j in info.get("similarArtist", []) if j.get("id")]
            name = self._call("getArtist", id=artist_id)["artist"]["name"]
            out["top"] = [self._track(j) for j in self._call("getTopSongs", artist=name, count=10).get("topSongs", {}).get("song", [])]
        except (ServerError, KeyError):
            pass
        return out

    def tracks(self, size=500, offset=0):
        return [self._track(j) for j in self._call("search3", query="", songCount=size, songOffset=offset, artistCount=0, albumCount=0)
                ["searchResult3"].get("song", [])]

    @staticmethod
    def _playlist(j):
        return Playlist(j["id"], j["name"], j.get("songCount", 0), j.get("coverArt"), MissingNote.read(j.get("comment")), MissingNote.origin(j.get("comment")))

    def playlists(self):
        return [self._playlist(j) for j in self._call("getPlaylists")["playlists"].get("playlist", [])]

    def playlist(self, playlist_id):
        p = self._call("getPlaylist", id=playlist_id)["playlist"]
        tracks = []
        for i, j in enumerate(p.get("entry", [])):
            t = self._track(j); t.entry_id = str(i); tracks.append(t)
        return self._playlist(p), tracks

    def create_playlist(self, name, tracks):
        ids = [t.id for t in tracks]
        r = self._call("createPlaylist", name=name, songId=ids[:100])
        pid = (r.get("playlist") or {}).get("id") or next((p.id for p in reversed(self.playlists()) if p.name == name), None)
        if not pid:
            raise ServerError(_("Die Playlist wurde nicht angelegt."))
        for i in range(100, len(ids), 100):
            self._call("updatePlaylist", playlistId=pid, songIdToAdd=ids[i:i + 100])
        return Playlist(pid, name, len(ids))

    def add_to_playlist(self, playlist_id, tracks, ids=None):
        ids = ids or [t.id for t in tracks]
        for i in range(0, len(ids), 100):
            self._call("updatePlaylist", playlistId=playlist_id, songIdToAdd=ids[i:i + 100])

    def remove_from_playlist(self, playlist_id, tracks):
        idx = sorted({int(t.entry_id) for t in tracks if getattr(t, "entry_id", None) is not None})
        if idx:
            self._call("updatePlaylist", playlistId=playlist_id, songIndexToRemove=idx)

    def rename_playlist(self, playlist_id, name):
        self._call("updatePlaylist", playlistId=playlist_id, name=name)

    def delete_playlist(self, playlist_id):
        self._call("deletePlaylist", id=playlist_id)

    def note_missing(self, playlist_id, missing):
        old = self._call("getPlaylist", id=playlist_id)["playlist"].get("comment")
        self._call("updatePlaylist", playlistId=playlist_id, comment=MissingNote.write(old, missing))

    def wait_filled(self, playlist_id, count, seconds=0):
        return True

    def track(self, track_id):
        try:
            return self._track(self._call("getSong", id=track_id)["song"])
        except (ServerError, KeyError):
            return None

    def set_playlist_cover(self, playlist_id, jpeg):
        pass       # Subsonic has no way to set a playlist picture

    def sharing(self, playlist_id):
        """Navidrome knows only "public" (everyone on this server may listen)."""
        return Sharing([], bool(self._call("getPlaylist", id=playlist_id)["playlist"].get("public")), False)

    def share(self, playlist_id, users, everyone):
        self._call("updatePlaylist", playlistId=playlist_id, public="true" if everyone else "false")

    def discover(self, count=50):
        return [self._track(j) for j in self._call("getRandomSongs", size=count)["randomSongs"].get("song", [])]

    def genres(self):
        g = sorted(self._call("getGenres")["genres"].get("genre", []), key=lambda x: -x.get("albumCount", 0))[:24]
        return [Genre(x["value"], x["value"]) for x in g]

    def genre_albums(self, genre):
        return [self._album(j) for j in self._call("getAlbumList2", type="byGenre", genre=genre.id, size=200)["albumList2"].get("album", [])]

    def download_url(self, track):
        return self._url("download", id=track.id)

    def server_id(self):
        return "nd-" + hashlib.md5(self.address.encode()).hexdigest()[:16]

    def favorites(self):
        return [self._track(j) for j in self._call("getStarred2")["starred2"].get("song", [])]

    def set_favorite(self, track, on):
        self._call("star" if on else "unstar", id=track.id)

    # Subsonic stars albums and artists, not playlists (like Android).
    favorite_kinds = ("album", "artist")

    def set_favorite_item(self, kind, item_id, on):
        self._call("star" if on else "unstar", **({"albumId": item_id} if kind == "album" else {"artistId": item_id}))

    def favorite_items(self):
        s = self._call("getStarred2")["starred2"]
        return {j["id"] for j in s.get("album", []) + s.get("artist", [])}

    def favorite_albums(self, order="newest"):
        albums = [self._album(j) for j in self._call("getStarred2")["starred2"].get("album", [])]
        if order == "title":
            albums.sort(key=lambda a: a.title.lower())
        elif order == "artist":
            albums.sort(key=lambda a: (a.artist.lower(), a.title.lower()))
        elif order == "year":
            albums.sort(key=lambda a: -(a.year or 0))
        return albums

    def similar(self, track, count=30):
        try:
            return [self._track(j) for j in self._call("getSimilarSongs2", id=track.id, count=count)["similarSongs2"].get("song", [])]
        except ServerError:
            return []

    def search(self, query):
        r = self._call("search3", query=query, artistCount=12, albumCount=24, songCount=60)["searchResult3"]
        return SearchResult([Artist(j["id"], j["name"], j.get("coverArt")) for j in r.get("artist", [])],
                            [self._album(j) for j in r.get("album", [])], [self._track(j) for j in r.get("song", [])],
                            [p for p in self.playlists() if query.lower() in p.name.lower()])

    def album_cover(self, album_id, size=300):
        return self.cover_url(album_id, size)

    def stream_url(self, track):
        if MAX_KBIT[0]:
            return self._url("stream", id=track.id, maxBitRate=MAX_KBIT[0], format="mp3")
        return self._url("stream", id=track.id)

    def cover_url(self, cover_id, size=300):
        return self._url("getCoverArt", id=cover_id, size=size)

    def played(self, track):
        try:
            self._call("scrobble", id=track.id, submission="true")
        except ServerError:
            pass
