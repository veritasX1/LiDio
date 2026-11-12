"""Card c3186684 on Ubuntu (like Android's SharedSeen): with whom each playlist is shared, kept in a file – asked once a day in the
background, one playlist a second, so Emby on the Pi stays free; the sidebar shows it with a people symbol."""
import json, os, threading, time

DAY = 24 * 3600
_lock = threading.Lock()


def _file():
    base = os.environ.get("XDG_CACHE_HOME") or os.path.expanduser("~/.cache")
    return os.path.join(base, "lidio", "geteilt.json")


def _read():
    try:
        with open(_file()) as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def get(account, playlist_id):
    return (_read().get(f"{account}:{playlist_id}") or {}).get("line")


def fresh(account, playlist_id):
    return time.time() - (_read().get(f"{account}:{playlist_id}") or {}).get("at", 0) < DAY


def put(account, playlist_id, line):
    with _lock:
        d = _read(); d[f"{account}:{playlist_id}"] = {"line": line, "at": time.time()}
        os.makedirs(os.path.dirname(_file()), exist_ok=True)
        with open(_file() + ".neu", "w") as f:
            json.dump(d, f)
        os.replace(_file() + ".neu", _file())


_running = set()


def learn(server, account, playlists, line_of, told, pause=1.0):
    """Blocking-free: a thread that asks the stale ones, one a second; told(playlist_id, line) in the caller's thread is up to it."""
    if account in _running:
        return
    _running.add(account)

    def work():
        try:
            for p in playlists:
                if fresh(account, p.id):
                    continue
                time.sleep(pause)
                try:
                    s = server.sharing(p.id)
                except Exception:      # noqa: BLE001 – an error says nothing about the sharing
                    continue
                line = line_of(s)
                put(account, p.id, line); told(p.id, line)
        finally:
            _running.discard(account)
    threading.Thread(target=work, daemon=True).start()
