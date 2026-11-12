"""Card 567ef35c: one line per step and title under "LiDioNetz" on stderr, for Michelle's measurement (click → first sound).
Like the Android app: only a running number per start (n=1, 2 …) – a title's id would tell what someone listens to; the id itself
only with LIDIO_DEBUG=1. The numbers live in memory only. Times are time.monotonic()."""
import os
import sys
import threading
import time

_numbers, _taps, _lock = {}, {}, threading.Lock()


def number(key):
    with _lock:
        return _numbers.setdefault(key, len(_numbers) + 1)


def line(step, key, debug, **fields):
    out = f"{step} n={number(key)}"
    if debug:
        out += f" id={key}"
    return out + "".join(f" {k}={v}" for k, v in fields.items())


def _write(step, key, **fields):
    try:
        # Michelle 10.11.: every line with its monotonic time in ms (stderr has no time of its own, unlike logcat).
        fields = {**fields, "t": int(time.monotonic() * 1000)} if step != "tippen" else {"t": int(time.monotonic() * 1000)}
        print("LiDioNetz " + line(step, key, os.environ.get("LIDIO_DEBUG") == "1", **fields), file=sys.stderr, flush=True)
    except OSError:
        pass


def tap(key):
    _taps[key] = time.monotonic()
    _write("tippen", key, t=0)


def resolved(key, source, ms, ahead=False):
    if ahead:
        _write("aufloesen", key, quelle=source, ms=ms, vorab=1)
    else:
        _write("aufloesen", key, quelle=source, ms=ms)


def failed(key, reason, ms):
    _write("fehler", key, grund=reason, ms=ms)


def first_sound(key):
    since = _taps.pop(key, None)
    if since is not None:
        _write("ersterTon", key, ms=int((time.monotonic() - since) * 1000))


REASONS = ("offline", "unavailable", "signin", "timeout")


def closes_source(error):
    """Whether a failure leaves the whole site alone for a while: its 429 or 401. A 403 is often one title (like Android)."""
    e, text = error, ""
    while e is not None:
        text += " " + str(e).lower()
        e = e.__cause__ or e.__context__
    return any(w in text for w in ("http error 429", "too many requests", "sperrt gerade", "http error 401", "unauthorized", "lehnt ab"))


def reason(error):
    """Why an internet title did not come: offline, unavailable, signin, timeout, blocked or refused (the same six as on Android)."""
    e, text = error, ""
    while e is not None:
        text += " " + str(e).lower()
        e = e.__cause__ or e.__context__
    if "sign in" in text or "not a bot" in text or "anmeld" in text:
        return "signin"
    # Michelle 12.11.: SoundCloud's „HTTP Error 429“ is a block, not a lost network (yt-dlp says „Unable to download …“).
    # Only the HTTP status – „429“ alone also matched title numbers (soundcloud:tracks:1142950, Michelle 12.11.).
    if "http error 429" in text or "too many requests" in text or "sperrt gerade" in text:
        return "blocked"
    # Michelle 12.11.: next SoundCloud answered 401 – the source turns LiDio away; no network fault either.
    if "http error 401" in text or "unauthorized" in text or "lehnt ab" in text or "http error 403" in text or "forbidden" in text:
        return "refused"
    if "antwortet nicht" in text or "timed out" in text or "timeout" in text:
        return "timeout"
    if "resolve" in text or "unreachable" in text or "keine verbindung" in text or "kein netz" in text or "name or service" in text:
        return "offline"
    return "unavailable"
