"""Card b9812a3d (Olaf 26.11.): podcasts and audio books apart from the music – like Android's SpokenTest."""
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import servers, spoken as S  # noqa: E402
from lidio.servers import MediaBrowser, Track  # noqa: E402

VIEWS = {"Items": [{"Id": "m1", "Name": "Musik", "CollectionType": "music"}, {"Id": "p1", "Name": "Podcasts", "CollectionType": "audiobooks"},
                   {"Id": "h1", "Name": "Hörbücher", "CollectionType": "audiobooks"}, {"Id": "pl", "Name": "Wiedergabelisten", "CollectionType": "playlists"}]}
EPISODES = {"Items": [
    {"Id": "e1", "Name": "2026-11-20 - Erste", "ParentId": "f1", "Path": "/Podcasts/Testfunk/2026-11-20 - Erste.mp3", "RunTimeTicks": 6_000_000_000,
     "Artists": ["Redaktion"], "UserData": {"Played": True, "PlaybackPositionTicks": 0}},
    {"Id": "e2", "Name": "Zweite", "ParentId": "f1", "Path": "/Podcasts/Testfunk/2026-11-21 - Zweite.mp3", "RunTimeTicks": 6_000_000_000,
     "Artists": ["Redaktion"], "UserData": {"Played": False, "PlaybackPositionTicks": 1_200_000_000}}]}


class Spoken(unittest.TestCase):
    def setUp(self):
        MediaBrowser._libraries.clear(); MediaBrowser._missed.clear()

    def fake(self, asked):
        def request(url, headers=None, data=None, method=None, timeout=20):
            asked.append(url)
            if url.endswith("/Views"):
                return VIEWS
            if "Ids=f1" in url:
                return {"Items": [{"Id": "f1", "Name": "Testfunk", "ImageTags": {"Primary": "x"}}]}
            if "ParentId=p1" in url:
                return EPISODES
            return {"Items": [], "TotalRecordCount": 0}
        return request

    def test_music_stays_in_the_music_library(self):
        asked = []
        with mock.patch.object(servers, "_request", self.fake(asked)):
            m = MediaBrowser("emby", "x:8096", "u", "tok", "dev")
            m.tracks(50, 0); m.albums("newest", 20); m.discover(10); m.favorites()
            items = [u for u in asked if "/Users/u/Items" in u]
            self.assertTrue(items)
            for u in items:
                self.assertIn("ParentId=m1", u, u)
            asked.clear(); m.playlists()
            self.assertFalse(any("ParentId=m1" in u for u in asked))     # playlists live outside the music library
            self.assertEqual(["podcasts", "books"], [lib.kind for lib in m.spoken_libraries()])

    def test_podcasts_grouped_newest_first(self):
        with mock.patch.object(servers, "_request", self.fake([])):
            m = MediaBrowser("emby", "x:8096", "u", "tok", "dev")
            show = m.spoken(S.Library("p1", "Podcasts", "podcasts"))[0]
        self.assertEqual(("Testfunk", "Redaktion", "f1#x"), (show.title, show.author, show.cover_id))
        self.assertEqual(["Zweite", "Erste"], [e.track.title for e in show.episodes])   # newest first, the date out of the title
        self.assertTrue(show.episodes[1].played); self.assertEqual(120, show.episodes[0].position)

    def test_places_and_follow(self):
        with tempfile.TemporaryDirectory() as d:
            store = S.Store(os.path.join(d, "g.json"))
            e = S.Episode(Track("x", "Folge", "A", duration=600), position=120)
            self.assertEqual(120, store.resume_at(e))
            self.assertEqual(0, store.resume_at(S.Episode(e.track, position=595)))     # the last 15 s: from the start
            store.keep_place("x", 300); self.assertEqual(300, store.resume_at(e))          # this computer's newer place wins
            store.set_heard("x", True); self.assertEqual(0, store.resume_at(e))
            show = S.Show("s", "S", "", None, [e, S.Episode(Track("y", "Zwei", "A", duration=600))])
            self.assertEqual(1, store.next(show))

            class P:
                listeners, playing, server, queue = [], True, None, []
                current = Track("f1", "Folge", "A", duration=600)
                pos = 100

                def position(self):
                    return self.pos

                def length(self):
                    return 600
            with mock.patch.object(S.GLib, "timeout_add_seconds", lambda *a: None):
                p = P(); store.mark([p.current]); f = S.Follow(store, p)
                f.tick(); self.assertEqual(100, store.places["f1"])
                p.pos = 590; f.tick(); p.current = None; f.tick()
            self.assertTrue(store.heard["f1"])
            again = S.Store(os.path.join(d, "g.json"))
            self.assertTrue(again.is_spoken("f1")); self.assertTrue(again.heard["f1"])

    def test_titles_dates_order(self):
        self.assertEqual("#1 Dieser Fall", S.clean_title("2026-11-21 - #1 Dieser Fall"))
        self.assertEqual("Ohne Datum", S.clean_title("Ohne Datum"))
        import datetime
        self.assertEqual(datetime.date(2026, 11, 21), datetime.datetime.fromtimestamp(
            S.date_of(None, "/P/T/2026-11-21 - Folge.mp3", "2026-11-25T10:00:00Z"), datetime.timezone.utc).date())
        chapters = [S.Episode(Track(f"c{n}", f"K{n}", "", number=n)) for n in (3, 1, 2)]
        self.assertEqual(["c1", "c2", "c3"], [e.track.id for e in S.order("books", chapters)])


if __name__ == "__main__":
    unittest.main()
