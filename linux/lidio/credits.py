"""LiDio for Ubuntu – titles by several artists (card a2888dc6, Olaf 13.10.2026), like the Android app's Credits: a title by
"Michael Jackson & Janet Jackson" belongs to each of them, and a tap on the artist offers both. A band like "Simon & Garfunkel"
or "Earth, Wind & Fire" stays whole – its parts aren't artists in the library."""
import re, time, weakref
from .importing import normal

_SEPARATORS = re.compile(r"\s*(?:,|;|\s/\s|\s&\s|\s(?:feat\.?|ft\.?|featuring|x)\s)\s*", re.I)


def names(credit):
    """The single names of a credit ("A & B", "A feat. B", "A, B", "A x B"), in order."""
    out = []
    for n in (p.strip() for p in _SEPARATORS.split(credit or "")):
        if n and n.lower() not in (o.lower() for o in out):
            out.append(n)
    return out


_libraries = weakref.WeakKeyDictionary()


def library(server):
    """All artists of [server], asked once per server connection (Olaf 13.10.2026: the app stays quick) – a server's search may not find "Electric Callboy, FiNCH"
    for "FiNCH" (Emby finds names by their start)."""
    at, found = _libraries.get(server, (0, None))
    if found is None:
        try:
            found = list(server.artists())
        except Exception:
            found = []
        _libraries[server] = (time.time(), found)
    return found


def _candidates(server, name):
    """The whole list when the server gives it (card 76af351b: a search per name took seconds), else its search."""
    found = library(server)
    if found:
        return found
    try:
        return list(server.search(name).artists)
    except Exception:
        return []


def _exact(server, name):
    return [a for a in _candidates(server, name) if normal(a.name) == normal(name)]


def credited_artists(server, credit):
    """The single artists of a shared credit the library knows by exactly that name (blocks – run it in a thread). Some may be
    missing ("Electric Callboy" only as part of "Electric Callboy, FiNCH") – then the dialog offers the credit as well."""
    parts = names(credit)
    if len(parts) < 2:
        return []
    out = []
    for p in parts:
        a = next(iter(_exact(server, p)), None)
        if a and a.id not in (o.id for o in out):
            out.append(a)
    return out


def shared_credits(server, artist):
    """Shared credits naming [artist] ("Michael Jackson & Janet Jackson" for Michael Jackson)."""
    return [a for a in _candidates(server, artist.name) if a.id != artist.id and len(names(a.name)) > 1 and any(normal(n) == normal(artist.name) for n in names(a.name))]


def artist_with_shared(server, artist_id):
    """The artist and their albums, together with the albums of the shared credits naming them (blocks)."""
    artist, albums = server.artist(artist_id)
    shared = shared_credits(server, artist)[:6]
    extra = []
    if shared:
        # Side by side (card 76af351b: one after the other they held up the page).
        from concurrent.futures import ThreadPoolExecutor

        def albums_of(c):
            try:
                return server.artist(c.id)[1]
            except Exception:
                return []
        with ThreadPoolExecutor(len(shared)) as pool:
            for found in pool.map(albums_of, shared):
                extra += found
    if not extra:
        return artist, albums
    seen, out = set(), []
    for a in albums + extra:
        if a.id not in seen:
            seen.add(a.id); out.append(a)
    return artist, sorted(out, key=lambda a: -(a.year or 0))
