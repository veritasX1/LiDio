"""Card 37c2cccc (R2): the recorder against a made-up station in this process (no net, nothing played)."""
import json
import os
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import recorder as R  # noqa: E402

METAINT = 1000


def meta(title):
    raw = f"StreamTitle='{title}';".encode()
    n = (len(raw) + 15) // 16
    return bytes([n]) + raw.ljust(n * 16, b"\0")


class Station(BaseHTTPRequestHandler):
    calls = 0
    agents = []

    def log_message(self, *a):
        pass

    def do_GET(self):
        Station.calls += 1; Station.agents.append(self.headers.get("User-Agent"))
        icy = self.headers.get("Icy-MetaData") == "1"
        self.send_response(200); self.send_header("Content-Type", "audio/mpeg")
        if icy:
            self.send_header("icy-metaint", str(METAINT))
        self.end_headers()
        try:
            for i, title in enumerate(("Erster – Titel", "Erster – Titel", "Zweiter – Titel")):
                self.wfile.write(b"A" * METAINT)
                if icy:
                    self.wfile.write(meta(title) if i != 1 else b"\0")     # a block without a title in between
                self.wfile.flush(); time.sleep(0.05)
        except OSError:          # the recorder stopped listening
            pass
        # then the connection breaks – the recorder has to come back


class Songs(BaseHTTPRequestHandler):
    """Card ab24312a: a station that names its songs – a song already running, A, B, an advert, C (cut by the end)."""
    def log_message(self, *a):
        pass

    def do_GET(self):
        self.send_response(200); self.send_header("Content-Type", "audio/mpeg"); self.send_header("icy-metaint", str(METAINT)); self.end_headers()
        try:
            for title in ["Band A - Eins"] * 4 + ["Band B - Zwei"] * 4 + ["Werbung"] * 2 + ["Band C - Drei"] * 3:
                self.wfile.write(b"A" * METAINT); self.wfile.write(meta(title)); self.wfile.flush(); time.sleep(0.05)
        except OSError:
            pass


class RecorderTest(unittest.TestCase):
    def setUp(self):
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Station)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.server.server_port}/stream"
        self.dir = tempfile.mkdtemp(prefix="lidio-rec-")
        Station.calls = 0; Station.agents = []

    def tearDown(self):
        self.server.shutdown()

    def test_records_the_stream_as_it_comes_and_notes_the_titles(self):
        rec = R.Recorder("LiDio/test", folder=self.dir)
        r = rec.start("s1", "Testwelle: Nord", self.url)
        self.assertTrue(rec.is_recording("s1"))
        deadline = time.time() + 10
        while Station.calls < 2 and time.time() < deadline:       # broke once and came back
            time.sleep(0.05)
        rec.stop("s1")
        while not r.done and time.time() < deadline:
            time.sleep(0.05)
        self.assertTrue(r.done); self.assertFalse(rec.is_recording("s1"))
        self.assertEqual(".mp3", r.path.suffix)
        self.assertEqual("Testwelle Nord", r.path.parent.name)
        data = r.path.read_bytes()
        self.assertTrue(len(data) >= 3 * METAINT and set(data) == {ord("A")})     # only sound, no title blocks inside
        side = json.loads(r.sidecar().read_text(encoding="utf-8"))
        self.assertEqual(["Erster – Titel", "Zweiter – Titel"], [t["t"] for t in side["titel"]][:2])
        self.assertTrue(side["luecken"])
        self.assertEqual({"LiDio/test"}, set(Station.agents))
        found = R.recordings(self.dir)
        self.assertEqual(r.path, found[0][0]); self.assertEqual("Testwelle Nord", found[0][1])

    def test_nothing_heard_leaves_no_file(self):
        rec = R.Recorder("LiDio/test", folder=self.dir)
        r = rec.start("s2", "Stumm", "http://127.0.0.1:9/nichts")
        time.sleep(0.3); rec.stop("s2")
        deadline = time.time() + 10
        while not r.done and time.time() < deadline:
            time.sleep(0.05)
        self.assertEqual([], list(Path(self.dir).glob("*/*")))

    def test_songs_one_by_one(self):
        srv = ThreadingHTTPServer(("127.0.0.1", 0), Songs); threading.Thread(target=srv.serve_forever, daemon=True).start()
        os.environ["XDG_MUSIC_DIR"] = self.dir
        R.Splitter.MIN = 0.1
        try:
            for run in range(2):
                rec = R.Recorder("LiDio/test", folder=self.dir)
                r = rec.start(f"s{run}", "Testwelle", f"http://127.0.0.1:{srv.server_port}/", split=True)
                time.sleep(1.2); rec.stop(f"s{run}")
                deadline = time.time() + 10
                while not r.done and time.time() < deadline:
                    time.sleep(0.05)
                if run == 0:
                    self.assertEqual(["Band A - Eins.mp3", "Band B - Zwei.mp3"], sorted(p.name for p in r.snippets))
                    data = r.snippets[0].read_bytes()
                    self.assertTrue(data.startswith(b"ID3")); self.assertIn("Band A".encode("utf-16-le"), data)
                    self.assertEqual("Band A", r.snippets[0].parent.name)
                else:
                    self.assertEqual([], r.snippets)          # the same songs are not saved twice
            self.assertEqual([], [p for p in Path(self.dir).rglob("*.part")])
            self.assertEqual([], list((Path(self.dir) / "LiDio Radio-Aufnahmen").rglob("*.mp3")))   # no whole recording beside
        finally:
            R.Splitter.MIN = 60; srv.shutdown(); os.environ.pop("XDG_MUSIC_DIR", None)

    def test_kinds(self):
        self.assertEqual("aac", R.kind_of("audio/aacp", "http://x/y"))
        self.assertEqual("ogg", R.kind_of("application/ogg; charset=x", "http://x/y"))
        self.assertEqual("flac", R.kind_of("", "http://x/a.flac"))
        self.assertEqual("opus", R.kind_of(None, "http://x/live", "OPUS"))


if __name__ == "__main__":
    unittest.main()
