"""„Zuletzt gehört“ (Olaf 12.11.2026, like Android's History): every title as it starts playing, from every source, the last one on
top, once each, per account – kept in a file of its own, so it is there after a restart. Whether a copy is here only the place
symbols tell."""
import json, os, threading, time
from dataclasses import asdict, fields

from .servers import Track

MAX = 200
_lock = threading.Lock()
_FIELDS = {f.name for f in fields(Track)}


def _file(account_id):
    base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    return os.path.join(base, "lidio", f"verlauf-{account_id or 'ohne'}.json")


def _read(account_id):
    try:
        with open(_file(account_id)) as f:
            return json.load(f)
    except (OSError, ValueError):
        return []


def note(account_id, track):
    if not track or not getattr(track, "title", ""):
        return
    with _lock:
        items = [e for e in _read(account_id) if e.get("id") != track.id]
        entry = {k: v for k, v in asdict(track).items() if k in _FIELDS}
        entry["at"] = time.time()
        if getattr(track, "source", None):
            entry["source"] = track.source
        items.insert(0, entry)
        path = _file(account_id)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path + ".neu", "w") as f:
            json.dump(items[:MAX], f)
        os.replace(path + ".neu", path)


def tracks(account_id):
    """Last heard first."""
    out = []
    for e in _read(account_id):
        t = Track(**{k: v for k, v in e.items() if k in _FIELDS})
        if e.get("source"):
            t.source = e["source"]
        out.append(t)
    return out


def clear(account_id):
    with _lock:
        try:
            os.remove(_file(account_id))
        except OSError:
            pass


def from_net(track):
    return str(track.id).startswith("http")
