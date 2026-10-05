"""LiDio for Ubuntu: what can be tested without a window – lyrics, server answers, the queue."""
import os, sys, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import lyrics
from lidio.servers import MediaBrowser, Subsonic, Track, normal


class Lyrics(unittest.TestCase):
    def test_lrc(self):
        lines = lyrics.parse("[ar:X]\n[00:26.31] Eins\n[00:30.7]Zwei\n[01:02.05][02:10.00] Refrain")
        self.assertEqual([ms for ms, _ in lines], [26310, 30700, 62050, 130000])

    def test_srt_from_emby(self):
        lines = lyrics.from_srt("﻿1\n00:00:00,030 --> 00:00:07,310\nOoh\n\n2\n00:00:07,310 --> 00:00:14,570\nNow listen\n")
        self.assertEqual(lines, [(30, "Ooh"), (7310, "Now listen")])


class Servers(unittest.TestCase):
    def test_emby_track(self):
        t = MediaBrowser._track({"Id": "1", "Name": "Lied", "Artists": ["A", "B"], "Album": "Al", "AlbumId": "9", "RunTimeTicks": 1_850_000_000,
                                  "IndexNumber": 3, "AlbumPrimaryImageTag": "x", "UserData": {"IsFavorite": True}})
        self.assertEqual((t.artist, t.duration, t.cover_id, t.favorite), ("A, B", 185, "9", True))

    def test_navidrome_track(self):
        t = Subsonic._track({"id": "5", "title": "T", "artist": "A", "album": "Al", "duration": 200, "coverArt": "al-1", "starred": "2026"})
        self.assertEqual((t.title, t.cover_id, t.favorite), ("T", "al-1", True))

    def test_urls(self):
        self.assertEqual(normal("192.0.2.2:8096/"), "http://192.0.2.2:8096")
        e = MediaBrowser("emby", "x:8096", "u", "tok", "dev")
        self.assertTrue(e.stream_url(Track("7", "t", "a")).startswith("http://x:8096/emby/Audio/7/universal?"))
        self.assertIn("api_key=tok", e.cover_url("7"))
        j = MediaBrowser("jellyfin", "x:8096", "u", "tok", "dev")
        self.assertIn("ApiKey=tok", j.cover_url("7")); self.assertTrue(j.base.endswith(":8096"))
        s = Subsonic("x:4533", "otto", "pw")
        self.assertNotIn("pw", s.stream_url(Track("1", "t", "a")))      # salted token, never the password


class Queue(unittest.TestCase):
    def test_order(self):
        from lidio.player import Player
        p = Player()
        p._load = lambda play=True: None                                 # no GStreamer playing in tests
        tracks = [Track(str(i), f"T{i}", "A") for i in range(5)]
        p.play(object(), tracks, 2)
        self.assertEqual(p.current.id, "2")
        p.play_next([Track("x", "X", "A")])
        self.assertEqual([t.id for _, t in p.upcoming()][:2], ["x", "3"])
        p.toggle_shuffle()
        self.assertEqual(p.current.id, "2")                              # shuffling keeps the playing title
        self.assertEqual(len(p.order), 6)


if __name__ == "__main__":
    unittest.main()
