"""LiDio for Ubuntu – the music servers (card b1768b44): Emby, Jellyfin (the same "MediaBrowser" API) and Navidrome (Subsonic).
The same few things for all three, like the Android app's MusicServer, so the window never asks which one it talks to.
Every call blocks – the window runs them in a thread."""
import hashlib, json, random, string, urllib.parse, urllib.request, uuid
from dataclasses import dataclass, field

CLIENT, VERSION = "LiDio", "0.1"


class ServerError(Exception):
    pass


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


@dataclass
class SearchResult:
    artists: list = field(default_factory=list)
    albums: list = field(default_factory=list)
    tracks: list = field(default_factory=list)
    playlists: list = field(default_factory=list)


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
            raise ServerError("Anmeldung abgelehnt – Benutzername oder Passwort stimmen nicht.") from e
        raise ServerError(f"Der Server antwortet mit Fehler {e.code}.") from e
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        raise ServerError("Der Server ist nicht erreichbar.") from e


def normal(address):
    a = address.strip().rstrip("/")
    return a if not a or "://" in a else "http://" + a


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

    def _get(self, path, **params):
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
        cover = j["Id"] if "Primary" in (j.get("ImageTags") or {}) else (j.get("AlbumId") if j.get("AlbumPrimaryImageTag") else None)
        return Track(j["Id"], j.get("Name") or "Unbekannt", ", ".join(artists) or j.get("AlbumArtist") or "Unbekannt", j.get("Album") or "",
                     j.get("AlbumId"), int((j.get("RunTimeTicks") or 0) / 10_000_000), j.get("IndexNumber"), j.get("ParentIndexNumber"),
                     j.get("ProductionYear"), cover, bool((j.get("UserData") or {}).get("IsFavorite")))

    @staticmethod
    def _album(j):
        aa = (j.get("AlbumArtists") or [{}])[0]
        return Album(j["Id"], j.get("Name") or "Unbekanntes Album", j.get("AlbumArtist") or aa.get("Name") or "Unbekannt", aa.get("Id"),
                     j.get("ProductionYear"), j["Id"] if "Primary" in (j.get("ImageTags") or {}) else None, (j.get("Genres") or [None])[0])

    def albums(self, order="newest", size=100, offset=0):
        sort = {"newest": ("DateCreated", "Descending"), "recent": ("DatePlayed", "Descending"), "title": ("SortName", "Ascending"),
                "artist": ("AlbumArtist,SortName", "Ascending"), "year": ("ProductionYear,SortName", "Descending")}[order]
        return [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", Fields=self.ALBUM_FIELDS, SortBy=sort[0], SortOrder=sort[1],
                                                    Limit=size, StartIndex=offset)]

    def album(self, album_id):
        a = self._album(self._get(f"/Users/{self.user_id}/Items/{album_id}"))
        tracks = [self._track(j) for j in self._items(ParentId=album_id, IncludeItemTypes="Audio", Fields=self.TRACK_FIELDS,
                                                       SortBy="ParentIndexNumber,IndexNumber,SortName")]
        return a, tracks

    def artists(self):
        r = self._get("/Artists/AlbumArtists", UserId=self.user_id, Recursive="true", SortBy="SortName")
        return [Artist(j["Id"], j.get("Name") or "?", j["Id"] if "Primary" in (j.get("ImageTags") or {}) else None) for j in r.get("Items", [])]

    def artist(self, artist_id):
        a = self._get(f"/Users/{self.user_id}/Items/{artist_id}")
        albums = [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", AlbumArtistIds=artist_id, Fields=self.ALBUM_FIELDS,
                                                       SortBy="ProductionYear,SortName", SortOrder="Descending")]
        return Artist(a["Id"], a.get("Name") or "?", a["Id"] if "Primary" in (a.get("ImageTags") or {}) else None), albums

    def tracks(self, size=500, offset=0):
        return [self._track(j) for j in self._items(IncludeItemTypes="Audio", Fields=self.TRACK_FIELDS, SortBy="SortName", Limit=size, StartIndex=offset)]

    def playlists(self):
        views = self._get(f"/Users/{self.user_id}/Views").get("Items", [])
        folder = next((v["Id"] for v in views if v.get("CollectionType") == "playlists"), None)
        items = self._items(ParentId=folder, SortBy="SortName", Fields="MediaType") if folder else \
            self._items(IncludeItemTypes="Playlist", SortBy="SortName", Fields="MediaType")
        return [Playlist(j["Id"], j.get("Name") or "Playlist", 0, j["Id"] if "Primary" in (j.get("ImageTags") or {}) else None)
                for j in items if j.get("MediaType") != "Video" and j.get("Type", "Playlist") == "Playlist"]

    def playlist(self, playlist_id):
        p = self._get(f"/Users/{self.user_id}/Items/{playlist_id}")
        tracks = [self._track(j) for j in self._get(f"/Playlists/{playlist_id}/Items", UserId=self.user_id, Fields=self.TRACK_FIELDS).get("Items", [])]
        return Playlist(p["Id"], p.get("Name") or "Playlist", len(tracks), p["Id"] if "Primary" in (p.get("ImageTags") or {}) else None), tracks

    def favorites(self):
        return [self._track(j) for j in self._items(IncludeItemTypes="Audio", Filters="IsFavorite", Fields=self.TRACK_FIELDS, SortBy="SortName")]

    def set_favorite(self, track, on):
        _request(f"{self.base}/Users/{self.user_id}/FavoriteItems/{track.id}", self._auth(), b"" if on else None, "POST" if on else "DELETE")

    def similar(self, track, count=30):
        return [self._track(j) for j in self._get(f"/Items/{track.id}/InstantMix", UserId=self.user_id, Limit=count, Fields=self.TRACK_FIELDS)
                .get("Items", []) if j["Id"] != track.id]

    def search(self, query):
        artists = [Artist(j["Id"], j.get("Name") or "?", j["Id"] if "Primary" in (j.get("ImageTags") or {}) else None)
                   for j in self._get("/Artists/AlbumArtists", UserId=self.user_id, SearchTerm=query, Limit=12).get("Items", [])]
        albums = [self._album(j) for j in self._items(IncludeItemTypes="MusicAlbum", SearchTerm=query, Limit=24, Fields=self.ALBUM_FIELDS)]
        tracks = [self._track(j) for j in self._items(IncludeItemTypes="Audio", SearchTerm=query, Limit=60, Fields=self.TRACK_FIELDS)]
        playlists = [p for p in self.playlists() if query.lower() in p.name.lower()]
        return SearchResult(artists, albums, tracks, playlists)

    def stream_url(self, track):
        # The universal stream: the original file when GStreamer can play it, else the server converts.
        q = urllib.parse.urlencode({"UserId": self.user_id, "DeviceId": self.device, "api_key" if self.kind == "emby" else "ApiKey": self.token,
                                    "Container": "opus,webm|opus,mp3,aac,m4a|aac,m4a|alac,m4b|aac,flac,webma,webm|webma,wav,ogg",
                                    "TranscodingContainer": "mp3", "TranscodingProtocol": "http", "AudioCodec": "mp3", "MaxStreamingBitrate": 140000000})
        return f"{self.base}/Audio/{track.id}/universal?{q}"

    def cover_url(self, cover_id, size=300):
        return f"{self.base}/Items/{cover_id}/Images/Primary?maxHeight={size}&maxWidth={size}&quality=90&{'api_key' if self.kind == 'emby' else 'ApiKey'}={self.token}"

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
            raise ServerError("Anmeldung abgelehnt – Benutzername oder Passwort stimmen nicht." if code in (40, 41) else
                              (r.get("error") or {}).get("message") or "Der Server hat abgelehnt.")
        return r

    def check(self):
        r = self._call("ping")
        return f"Navidrome {r.get('serverVersion', '')}".strip()

    @staticmethod
    def _track(j):
        return Track(j["id"], j.get("title") or "Unbekannt", j.get("artist") or "Unbekannt", j.get("album") or "", j.get("albumId"),
                     j.get("duration") or 0, j.get("track"), j.get("discNumber"), j.get("year") or None, j.get("coverArt"), "starred" in j)

    @staticmethod
    def _album(j):
        return Album(j["id"], j.get("name") or j.get("title") or "?", j.get("artist") or "?", j.get("artistId"), j.get("year") or None,
                     j.get("coverArt"), j.get("genre"))

    def albums(self, order="newest", size=100, offset=0):
        t = {"newest": "newest", "recent": "recent", "title": "alphabeticalByName", "artist": "alphabeticalByArtist", "year": "byYear"}[order]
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

    def tracks(self, size=500, offset=0):
        return [self._track(j) for j in self._call("search3", query="", songCount=size, songOffset=offset, artistCount=0, albumCount=0)
                ["searchResult3"].get("song", [])]

    def playlists(self):
        return [Playlist(j["id"], j["name"], j.get("songCount", 0), j.get("coverArt")) for j in self._call("getPlaylists")["playlists"].get("playlist", [])]

    def playlist(self, playlist_id):
        p = self._call("getPlaylist", id=playlist_id)["playlist"]
        return Playlist(p["id"], p["name"], p.get("songCount", 0), p.get("coverArt")), [self._track(j) for j in p.get("entry", [])]

    def favorites(self):
        return [self._track(j) for j in self._call("getStarred2")["starred2"].get("song", [])]

    def set_favorite(self, track, on):
        self._call("star" if on else "unstar", id=track.id)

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
        return self._url("stream", id=track.id)

    def cover_url(self, cover_id, size=300):
        return self._url("getCoverArt", id=cover_id, size=size)

    def played(self, track):
        try:
            self._call("scrobble", id=track.id, submission="true")
        except ServerError:
            pass
