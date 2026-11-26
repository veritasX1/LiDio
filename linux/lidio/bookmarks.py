"""Card fa7c0a73 (Olaf 26.11.: „man soll sich auch lesezeichen in hörbüchern setzen können“) – like Android's Bookmarks.kt.

A bookmark is a place in a title with a note; `made` (when it was set, ms) names it – the same bookmark on the phone and here.
They are kept per user on the own server: Emby/Jellyfin keep a small record per user and app („DisplayPreferences“
„lidio-lesezeichen“, client „lidio“), one entry per title id holding a JSON list [{"track", "at" (ms), "note", "made"}] – exactly
what Android writes. Away from the server they are kept on this computer and sent when it answers again: what was changed here wins,
what was removed here stays removed. A change counter keeps a sync that read before a change from marking that change as sent."""
import json
import os
import threading
import time
from dataclasses import dataclass, replace

from .i18n import _


@dataclass(frozen=True)
class Bookmark:
    track: str
    at: int             # ms, as on Android
    note: str = ""
    made: int = 0       # ms since 1970 – the bookmark's name


def decode_list(text):
    try:
        a = json.loads(text or "[]")
    except ValueError:
        return []
    out = []
    for o in a if isinstance(a, list) else []:
        if isinstance(o, dict) and o.get("track"):
            out.append(Bookmark(str(o["track"]), int(o.get("at") or 0), str(o.get("note") or ""), int(o.get("made") or 0)))
    return out


def encode_list(marks):
    return json.dumps([{"track": b.track, "at": b.at, "note": b.note, "made": b.made} for b in marks], ensure_ascii=False,
                      separators=(",", ":"))


def clock(ms):
    """„1:23:45“ / „31:00“ – where the bookmark is."""
    s = int(ms // 1000)
    h, m, s = s // 3600, s % 3600 // 60, s % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"


def said(b):
    return _("Lesezeichen bei {at}", at=clock(b.at))


class Bookmarks:
    """The bookmarks of the accounts on this computer (one small JSON file), and the sync with the server."""

    def __init__(self, path=None, run=None, later=None):
        from gi.repository import GLib
        self.path = path or os.path.join(GLib.get_user_data_dir(), "lidio", "lesezeichen.json")
        self.run = run or (lambda f: threading.Thread(target=f, daemon=True).start())
        self.later = later or (lambda f: GLib.idle_add(lambda: (f(), False)[1]))
        self.listeners = []
        self._lock = threading.RLock()
        self._sync_lock = threading.Lock()
        try:
            with open(self.path, encoding="utf-8") as f:
                self.d = json.load(f)
        except (OSError, ValueError):
            self.d = {}

    # ---- the file: per account {"l": {track: [..]}, "d": dirty, "g": [made removed here], "v": counter} ----

    def _acc(self, account):
        return self.d.setdefault(account or "-", {"l": {}, "d": False, "g": [], "v": 0})

    def _save(self):
        with self._lock:
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            tmp = self.path + ".neu"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(self.d, f, ensure_ascii=False)
            os.replace(tmp, self.path)

    def by_track(self, account):
        a = self._acc(account)
        return {k: decode_list(v) for k, v in a["l"].items()}

    def of(self, account, track_ids):
        mine = self.by_track(account)
        return [b for t in track_ids for b in mine.get(t, [])]

    # ---- changes (never wait for the network) ----

    def _change(self, account, server, block):
        with self._lock:
            a = self._acc(account)
            marks = self.by_track(account)
            block(a, marks)
            a["l"] = {k: encode_list(v) for k, v in marks.items() if v}
            a["d"] = True
            a["v"] = a.get("v", 0) + 1
            self._save()
        self._tell()
        if server is not None:
            self.run(lambda: self.sync(account, server))

    def add(self, account, server, track_id, at_ms, note=""):
        # `made` names the bookmark – two set in the same millisecond must not become one.
        with self._lock:
            known = [m.made for marks in self.by_track(account).values() for m in marks]
            b = Bookmark(track_id, int(at_ms), note, max(int(time.time() * 1000), max(known, default=0) + 1))

        def block(_a, marks):
            marks[track_id] = sorted(marks.get(track_id, []) + [b], key=lambda x: x.at)
        self._change(account, server, block)
        return b

    def remove(self, account, server, b):
        def block(a, marks):
            marks[b.track] = [x for x in marks.get(b.track, []) if x.made != b.made]
            a["g"] = sorted(set(a.get("g", [])) | {str(b.made)})
        self._change(account, server, block)

    def set_note(self, account, server, b, note):
        def block(_a, marks):
            marks[b.track] = [replace(x, note=note.strip()) if x.made == b.made else x for x in marks.get(b.track, [])]
        self._change(account, server, block)

    # ---- with the server ----

    def sync(self, account, server):
        """Unchanged here → the server's are taken; changed here → both together (this computer's version wins, the removed stay
        out), sent back. Off the main thread; nothing happens when the server does not answer."""
        ask = getattr(server, "bookmarks", None)
        if ask is None:
            return False
        with self._sync_lock:
            try:
                there = ask()
            except Exception:       # noqa: BLE001 – out of reach: kept here
                there = None
            if there is None:
                return False
            server_list = {k: decode_list(v) for k, v in there.items()}
            with self._lock:
                a = self._acc(account)
                version, dirty = a.get("v", 0), a.get("d", False)
                gone, here = set(a.get("g", [])), self.by_track(account)
            if not dirty:
                result = server_list
            else:
                result = {}
                for tid in set(server_list) | set(here):
                    mine = {b.made: b for b in here.get(tid, [])}
                    merged = [b for b in server_list.get(tid, []) if b.made not in mine] + list(mine.values())
                    merged = sorted((b for b in merged if str(b.made) not in gone), key=lambda x: x.at)
                    if merged:
                        result[tid] = merged
                try:
                    ok = bool(server.save_bookmarks({k: encode_list(v) for k, v in result.items()}))
                except Exception:   # noqa: BLE001
                    ok = False
                if not ok:
                    return False
            with self._lock:
                a = self._acc(account)
                if a.get("v", 0) != version:
                    return False        # changed meanwhile – stays „to send“, the next sync takes it along
                a["l"] = {k: encode_list(v) for k, v in result.items() if v}
                a["d"], a["g"] = False, []
                self._save()
        self.later(self._tell)
        return True

    def _tell(self):
        for f in list(self.listeners):
            try:
                f()
            except Exception:       # noqa: BLE001
                pass
