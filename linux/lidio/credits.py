"""LiDio for Ubuntu – titles by several artists (card a2888dc6, Olaf 13.10.2026), like the Android app's Credits: a title by
"Michael Jackson & Janet Jackson" belongs to each of them, and a tap on the artist offers both. A band like "Simon & Garfunkel"
or "Earth, Wind & Fire" stays whole – its parts aren't artists in the library."""
import re
from .importing import normal

_SEPARATORS = re.compile(r"\s*(?:,|;|\s/\s|\s&\s|\s(?:feat\.?|ft\.?|featuring|x)\s)\s*", re.I)


def names(credit):
    """The single names of a credit ("A & B", "A feat. B", "A, B", "A x B"), in order."""
    out = []
    for n in (p.strip() for p in _SEPARATORS.split(credit or "")):
        if n and n.lower() not in (o.lower() for o in out):
            out.append(n)
    return out


def _exact(server, name):
    try:
        found = server.search(name).artists
    except Exception:
        return []
    return [a for a in found if normal(a.name) == normal(name)]


def credited_artists(server, credit):
    """The single artists of a shared credit the library knows by exactly that name (blocks – run it in a thread)."""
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
    try:
        found = server.search(artist.name).artists
    except Exception:
        return []
    return [a for a in found if a.id != artist.id and len(names(a.name)) > 1 and any(normal(n) == normal(artist.name) for n in names(a.name))]


def artist_with_shared(server, artist_id):
    """The artist and their albums, together with the albums of the shared credits naming them (blocks)."""
    artist, albums = server.artist(artist_id)
    extra = []
    for c in shared_credits(server, artist)[:6]:
        try:
            extra += server.artist(c.id)[1]
        except Exception:
            pass
    if not extra:
        return artist, albums
    seen, out = set(), []
    for a in albums + extra:
        if a.id not in seen:
            seen.add(a.id); out.append(a)
    return artist, sorted(out, key=lambda a: -(a.year or 0))
