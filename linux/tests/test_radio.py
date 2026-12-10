"""Card af556d77 (R1): internet radio on Ubuntu – like Android's RadioTest."""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import radio as R  # noqa: E402

CATALOG = json.dumps([
    {"stationuuid": "u1", "name": "Testwelle Nord", "url": "http://example.org/listen.pls", "url_resolved": "https://stream.example.org/nord.mp3",
     "favicon": "", "country": "Germany", "countrycode": "DE", "state": "Schleswig-Holstein", "language": "german", "tags": "pop,news",
     "codec": "MP3", "bitrate": 128, "hls": 0},
    {"stationuuid": "u2", "name": "Testwelle Nord ", "url_resolved": "https://stream.example.org/nord-aac", "codec": "AAC", "bitrate": 64},
    {"stationuuid": "u3", "name": "Kulturfunk", "url_resolved": "https://example.org/k/master.m3u8", "favicon": "https://example.org/k.png",
     "country": "Germany", "tags": "culture", "codec": "AAC", "bitrate": 96, "hls": 1},
    {"stationuuid": "u4", "name": "Kaputt", "url": "ftp://nope", "url_resolved": ""},
])


class Radio(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.asked = []

        def ask(path):
            self.asked.append(path)
            if path.startswith("/json/stations/"):
                return CATALOG
            if path.startswith("/json/tags"):
                return json.dumps([{"name": "jazz", "stationcount": 900}, {"name": "x", "stationcount": 2}])
            if path.startswith("/json/states/"):
                return json.dumps([{"name": "Schleswig-Holstein", "stationcount": 40}])
            return "[]"
        self.cat = R.Catalog(cache=os.path.join(self.dir.name, "cache"), config=os.path.join(self.dir.name, "radio.json"), ask=ask)

    def tearDown(self):
        self.dir.cleanup()

    def test_the_catalogue_gives_stations_without_clicks(self):
        stations = self.cat.stations(R.q_country("DE"))
        self.assertEqual(["Testwelle Nord", "Kulturfunk"], [s.name for s in stations])
        self.assertEqual("https://stream.example.org/nord.mp3", stations[0].url)
        self.assertTrue(stations[1].hls)
        self.assertTrue(stations[0].line().startswith("Pop · MP3 128 kbit/s · "))      # then the country in the user's language
        self.assertFalse(any("/json/url" in p or "/json/vote" in p for p in self.asked))
        self.assertTrue(all("hidebroken=true" in p for p in self.asked))
        self.asked.clear()
        self.assertEqual(2, len(self.cat.stations(R.q_country("DE"))))
        self.assertEqual([], self.asked)          # from the kept copy

    def test_the_kept_list_serves_when_the_catalogue_is_away(self):
        self.cat.stations(R.q_genre("jazz"))

        def away(_p):
            raise OSError("weg")
        self.cat.ask = away
        self.assertEqual(2, len(self.cat.stations(R.q_genre("jazz"), fresh=True)))

    def test_facets(self):
        self.assertEqual(["jazz"], [n for n, _c, _k in self.cat.facets("genre")])
        self.assertEqual("Schleswig-Holstein", self.cat.facets("region", "DE")[0][0])
        self.assertTrue(self.asked[-1].startswith("/json/states/Germany/"))

    def test_playlists(self):
        self.assertEqual(["http://a.example/1", "http://a.example/2"],
                         R.playlist_entries("[playlist]\nFile1=http://a.example/1\nTitle1=x\nFile2=http://a.example/2\n"))
        self.assertEqual(["https://b.example/live.aac"], R.playlist_entries("#EXTM3U\n#EXTINF:-1,Test\nhttps://b.example/live.aac\n"))
        self.assertEqual(["http://c.example/s"], R.playlist_entries('<asx><entry><ref href="http://c.example/s"/></entry></asx>'))

    def test_the_stations_own_name_is_no_song(self):
        self.assertIsNone(R.song_of("Deutschlandfunk", "Deutschlandfunk | DLF | MP3 128k"))
        self.assertIsNone(R.song_of("NDR 2", "NDR 2 (Hamburg)"))
        self.assertEqual("Adele - Hello", R.song_of("Adele - Hello", "Deutschlandfunk | DLF | MP3 128k"))

    def test_song(self):
        self.assertEqual("Testband - Testlied", R.song_of(" Testband - Testlied ", "Testwelle"))
        self.assertIsNone(R.song_of("Testwelle", "Testwelle"))
        self.assertIsNone(R.song_of(" - "))
        self.assertIsNone(R.song_of("Werbung"))
        self.assertIsNone(R.song_of(None))

    def test_meine_sender_and_zuletzt(self):
        a, b = self.cat.stations(R.q_country("DE"))
        self.cat.toggle_favorite(a); self.cat.toggle_favorite(b)
        self.assertEqual(["u1", "u3"], [s.id for s in self.cat.favorites()])
        self.cat.move_favorite(1, 0)
        self.assertEqual(["u3", "u1"], [s.id for s in self.cat.favorites()])
        self.cat.toggle_favorite(b)
        self.assertEqual(["u1"], [s.id for s in self.cat.favorites()])
        import dataclasses
        for i in range(12):
            self.cat.heard(dataclasses.replace(a, id=f"z{i}"))
        self.cat.heard(dataclasses.replace(a, id="z3"))
        self.assertEqual(10, len(self.cat.recent()))
        self.assertEqual("z3", self.cat.recent()[0].id)
        self.cat.forget_recent(); self.cat.heard(a, history=False)
        self.assertEqual([], self.cat.recent())
        # Kept across starts.
        again = R.Catalog(cache=self.cat.cache, config=self.cat.config, ask=self.cat.ask)
        self.assertEqual(["u1"], [s.id for s in again.favorites()])
        self.assertEqual(a, again.favorites()[0])
        # The general search looks only here (no catalogue question): by name, each station once.
        asked = []; again.ask = lambda path: asked.append(path) or []
        self.assertEqual(["u1"], [s.id for s in again.own_matching(a.name[1:4].upper())])
        self.assertEqual([], again.own_matching("gibt es nicht"))
        self.assertEqual([], asked)

    def test_the_source_plays_the_station(self):
        a, b = self.cat.stations(R.q_country("DE"))
        src = R.Source(self.cat, [a, b])
        t = R.track_of(b)
        self.assertTrue(R.is_radio(t.id))
        self.assertEqual("https://example.org/k/master.m3u8", src.stream_url(t))
        self.assertEqual("https://example.org/k.png", src.cover_url(t.cover_id, 600))
        self.assertEqual([], src.similar(t, 25))


class RadioPlayer(unittest.TestCase):
    """The player with a station (GStreamer needed – skipped without it)."""

    def setUp(self):
        try:
            import gi
            gi.require_version("Gst", "1.0")
            from gi.repository import Gst
            Gst.init(None)
            from lidio.player import Player
        except Exception as e:      # noqa: BLE001
            self.skipTest(f"GStreamer fehlt: {e}")
        self.dir = tempfile.TemporaryDirectory()
        self.cat = R.Catalog(cache=os.path.join(self.dir.name, "c"), config=os.path.join(self.dir.name, "r.json"), ask=lambda p: CATALOG)
        self.player = Player()
        # Never out to the net in tests: the stations point at a file that is not there.
        import dataclasses
        self.stations = [dataclasses.replace(s, url=f"file:///nonexistent/lidio-radio-{s.id}.mp3") for s in self.cat.stations(R.q_country("DE"))]
        self.player.play(R.Source(self.cat, self.stations), [R.track_of(s) for s in self.stations], 0)

    def tearDown(self):
        from gi.repository import Gst
        self.player.playbin.set_state(Gst.State.NULL)
        self.dir.cleanup()

    def test_pause_lets_go_and_play_is_live(self):
        from gi.repository import Gst
        p = self.player
        self.assertTrue(p.live())
        self.assertEqual("file:///nonexistent/lidio-radio-u1.mp3", p.server.stream_url(p.current))
        p.toggle()
        self.assertFalse(p.playing)
        self.assertEqual(Gst.State.NULL, p.playbin.get_state(0)[1])
        token = p._token
        p.toggle()
        self.assertTrue(p.playing)
        self.assertGreater(p._token, token)           # a new connection, live again
        p.seek(30)                                    # nothing happens: a station has no place to go to

    def test_a_lost_connection_comes_back_quietly(self):
        p = self.player
        p._radio_lost()
        self.assertTrue(p.reconnecting)
        self.assertIsNone(p.error)
        p._lost_since -= p.RADIO_GIVE_UP + 1
        p._radio_lost()
        self.assertFalse(p.reconnecting)
        self.assertEqual("Der Sender ist gerade nicht erreichbar.", p.error)

    def test_previous_changes_the_station(self):
        p = self.player
        p.next()
        self.assertEqual("Kulturfunk", p.current.title)
        p.previous()
        self.assertEqual("Testwelle Nord", p.current.title)


if __name__ == "__main__":
    unittest.main()
