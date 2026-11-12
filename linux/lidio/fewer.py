"""„Weniger vorschlagen“ (Michelle 12.11., like Android's Fewer): artists one does not want suggested – left out of Autoplay, stations
and the mixes, never out of the library or a search. Per account, in a small file."""
import json, os, threading

from .importing import normal

_lock = threading.Lock()


def _file(account_id):
    base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    return os.path.join(base, "lidio", f"weniger-{account_id or 'ohne'}.json")


def _read(account_id):
    try:
        with open(_file(account_id)) as f:
            return set(json.load(f))
    except (OSError, ValueError):
        return set()


def has(account_id, track):
    return normal(track.artist) in _read(account_id)


def set_(account_id, track, on):
    with _lock:
        names = _read(account_id)
        (names.add if on else names.discard)(normal(track.artist))
        os.makedirs(os.path.dirname(_file(account_id)), exist_ok=True)
        with open(_file(account_id), "w") as f:
            json.dump(sorted(names), f)


def filter_(account_id, tracks):
    names = _read(account_id)
    return [t for t in tracks if normal(t.artist) not in names]
