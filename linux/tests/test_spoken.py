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
                return {"Items": [{"Id": "f1", "Name": "Testfunk", "ImageTags": {"Primary": "x"}, "Overview": "<p>Die Sendung &amp; ihr Text.</p>"}]}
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
        self.assertEqual("Die Sendung & ihr Text.", show.about)      # card 7884e0cc: the folder's description, plain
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


class FifteenSeconds(unittest.TestCase):
    """Card c16e4957: ±15 s, its own speed, the sleep timer and what is sent later – like Android's SpokenTest."""

    def test_skip_stays_inside_the_episode(self):
        self.assertEqual(115, S.skip_to(100, 600, 15))
        self.assertEqual(85, S.skip_to(100, 600, -15))
        self.assertEqual(0, S.skip_to(10, 600, -15))           # never before the start
        self.assertEqual(599.5, S.skip_to(595, 600, 15))      # never past half a second before the end
        self.assertEqual(30, S.skip_to(15, 0, 15))            # length not known yet: forward anyway

    def player(self, spoken_ids):
        from lidio.player import Player
        p = Player.__new__(Player)          # without GStreamer: only the speed and the jumps
        p.listeners, p.queue, p.order, p.index = [], [], [], -1
        p.rate, p.music_rate, p.spoken_rate, p.pause_at_end, p._was_spoken = 1.0, 1.0, 1.0, False, False
        p.is_spoken = lambda tid: tid in spoken_ids
        p.seeks, p.skipped = [], []
        p.seek = lambda sec: p.seeks.append(sec)
        p.position = lambda: 100.0
        p.length = lambda: 600.0
        p.next = lambda: p.skipped.append("next")
        p.previous = lambda: p.skipped.append("previous")

        class Pb:
            def query_position(self, fmt):
                return False, 0
        p.playbin = Pb()
        return p

    def test_forward_backward_and_speeds_apart(self):
        p = self.player({"ep"})
        p.queue, p.order, p.index = [Track("song", "Lied", "A"), Track("ep", "Folge", "B")], [0, 1], 0
        with mock.patch.object(S.GLib, "timeout_add", lambda ms, f: f()):
            p._changed("track")
            p.forward(); p.backward()
            self.assertEqual(["next", "previous"], p.skipped)          # music: the titles
            p.set_rate(1.25)
            p.index = 1; p._changed("track")
            self.assertEqual(1.0, p.rate)                              # spoken word: its own speed
            p.forward(); p.backward()
            self.assertEqual([115.0, 85.0], p.seeks)                   # ±15 s
            p.set_rate(1.75)
            self.assertEqual((1.25, 1.75), (p.music_rate, p.spoken_rate))
            p.index = 0; p._changed("track")
            self.assertEqual(1.25, p.rate)                             # back to the music's

    def test_sleep_timer(self):
        clock = [1000.0]
        fired = []

        class P:
            playing, pause_at_end = True, False
            said = []

            def pause(self):
                self.playing = False

            def _changed(self, what):
                self.said.append(what)
        p = P()
        t = S.SleepTimer(p, clock=lambda: clock[0], later=lambda sec, f: fired.append((sec, f)) or 7)
        with mock.patch.object(S.GLib, "source_remove", lambda *_a: None):
            t.minutes(15)
            self.assertTrue(t.on); self.assertEqual(15, t.left_minutes()); self.assertEqual(900, fired[0][0])
            clock[0] += 61; self.assertEqual(14, t.left_minutes())
            t.minutes(5); fired[0][1]()                            # the old one no longer counts
            self.assertTrue(p.playing)
            fired[1][1]()
            self.assertFalse(p.playing); self.assertFalse(t.on)
            t.at_end(); self.assertTrue(p.pause_at_end and t.end_of_episode)
            t.off(); self.assertFalse(p.pause_at_end or t.on)
        self.assertIn("sleep", p.said)

    def test_owed_places_are_sent_later(self):
        with tempfile.TemporaryDirectory() as d:
            store = S.Store(os.path.join(d, "g.json"))

            class Emby:
                reachable = False
                places, heard = {}, set()

                def save_position(self, track, seconds):
                    if not self.reachable:
                        raise OSError("no route")
                    self.places[track.id] = seconds
                    return True

                def set_played(self, track, on):
                    if not self.reachable:
                        raise OSError("no route")
                    self.heard.add(track.id)
                    return True
            server = Emby()

            class P:
                listeners, playing, queue = [], True, []
                current = Track("f1", "Folge", "A", duration=600)
                pos = 160

                def position(self):
                    return self.pos

                def length(self):
                    return 600
            p = P(); p.server = server; p.queue = [p.current]
            store.mark([p.current])
            ran = []
            with mock.patch.object(S.GLib, "timeout_add_seconds", lambda *a: None), \
                    mock.patch.object(S.threading, "Thread", lambda target, daemon: type("T", (), {"start": lambda self: (ran.append(1), target())})()):
                f = S.Follow(store, p)
                f.tick(); p.playing = False; f.tick()                 # paused offline: kept for later
                self.assertEqual({"p:f1": 160}, store.owed); self.assertEqual({}, server.places)
                p.pos = 590; f.tick(); p.current = None; f.tick()     # heard to the end offline
                self.assertIn("h:f1", store.owed)
                self.assertEqual(160, S.Store(os.path.join(d, "g.json")).owed["p:f1"])   # survives a restart
                server.reachable = True
                store.flush(server)
            self.assertEqual({}, store.owed)
            self.assertEqual(160, server.places["f1"]); self.assertIn("f1", server.heard)



class Chapters(unittest.TestCase):
    """Card 02e36a5c (Olaf 26.11.): chapters like Apple Books – the file's own, else a part every 15 minutes."""

    def test_real_chapters_sorted_and_named(self):
        got = S.chapter_list([("Prolog", 0), ("", 1800.0), ("Opening credit", 0.0)], 7200)
        # Two at 0 keep their order of the sort; the empty name becomes „Kapitel n“.
        self.assertEqual(["Prolog", "Opening credit", "Kapitel 3"], [c.title for c in got])
        self.assertEqual([0.0, 0.0, 1800.0], [c.start for c in got])

    def test_parts_every_fifteen_minutes(self):
        got = S.chapter_list([], 47 * 60)
        self.assertEqual(["Teil 1", "Teil 2", "Teil 3", "Teil 4"], [c.title for c in got])
        self.assertEqual([0, 900, 1800, 2700], [int(c.start) for c in got])
        # One chapter only (a whole MP3 as one) counts as none.
        self.assertEqual(4, len(S.chapter_list([("Alles", 0)], 47 * 60)))
        self.assertEqual(2, len(S.chapter_list([], 30 * 60 + 1)))   # a rest under 2 min belongs to the part before (as on Android)
        self.assertEqual(3, len(S.chapter_list([], 33 * 60)))

    def test_short_or_unknown_without_chapters(self):
        self.assertEqual([], S.chapter_list([], 14 * 60))
        self.assertEqual([], S.chapter_list([], 15 * 60))
        self.assertEqual([], S.chapter_list(None, 0))

    def test_chapter_at_position(self):
        got = S.chapter_list([], 47 * 60)
        self.assertEqual(0, S.chapter_at(got, 0))
        self.assertEqual(0, S.chapter_at(got, 899))
        self.assertEqual(1, S.chapter_at(got, 900))
        self.assertEqual(3, S.chapter_at(got, 46 * 60))
        self.assertEqual(-1, S.chapter_at([], 100))
        self.assertEqual("15:00", S.clock(900)); self.assertEqual("1:02:03", S.clock(3723))

    def test_server_asked_once_per_title(self):
        asked = []

        class Server:
            def chapters(self, track):
                asked.append(track.id); return [("A", 0), ("B", 60)]
        later = []
        c = S.Chapters(run=lambda f: f(), later=lambda f: later.append(f))
        t = Track("x1", "Buch", "A", "B")
        self.assertIsNone(c.of(Server(), t))       # being asked
        self.assertIsNone(c.of(Server(), t))       # not asked twice meanwhile
        later.pop(0)()
        self.assertEqual([("A", 0), ("B", 60)], c.of(Server(), t))
        self.assertEqual(["x1"], asked)
        # A server without chapters (Navidrome, folders): none, no question.
        self.assertEqual([], S.Chapters().of(object(), Track("x2", "T", "A", "B")))

    def test_emby_reads_chapters(self):
        mb = MediaBrowser("emby", "http://test", "u1", "token", "dev")
        with mock.patch.object(servers, "_request", return_value={"Chapters": [{"Name": "Prologue", "StartPositionTicks": 0},
                                                                           {"Name": "One", "StartPositionTicks": 6_000_000_000}]}) as r:
            got = mb.chapters(Track("b1", "Buch", "A", "B"))
        self.assertEqual([("Prologue", 0.0), ("One", 600.0)], got)
        self.assertIn("/Users/u1/Items/b1", r.call_args[0][0]); self.assertIn("Fields=Chapters", r.call_args[0][0])



class Books(unittest.TestCase):
    """Card 675bbc17 (Olaf 26.11.: „konzentriere dich auf die hörbücher“): Apple Books' hours, progress, contents, chapter end."""

    def test_hours(self):
        self.assertEqual("8 Std. 59 Min.", S.minutes(539 * 60))
        self.assertEqual("1 Std.", S.minutes(3600))
        self.assertEqual("45 Min.", S.minutes(45 * 60))
        self.assertEqual("1 Min.", S.minutes(20))

    def test_book_progress(self):
        with tempfile.TemporaryDirectory() as d:
            store = S.Store(os.path.join(d, "g.json"))
            book = S.Show("b", "Buch", "A", None, [S.Episode(Track("x1", "Buch", "A", "Buch", duration=3600))])
            self.assertEqual("Neu", store.progress_text(book))
            store.keep_place("x1", 900)
            self.assertEqual((900, 3600), store.progress(book))
            self.assertEqual("25 %", store.progress_text(book))
            store.set_heard("x1", True)
            self.assertEqual("Beendet", store.progress_text(book))
            # Several files: heard ones whole, the begun one to its place.
            two = S.Show("c", "Zwei", "A", None, [S.Episode(Track("y1", "1", "A", "B", duration=600), played=True),
                                                    S.Episode(Track("y2", "2", "A", "B", duration=600), position=300)])
            self.assertEqual((900, 1200), store.progress(two))

    def test_chapter_line_and_end(self):
        parts = S.chapter_list([], 47 * 60)
        self.assertEqual("Teil 2 · noch 5 Min.", S.chapter_line(parts, 1500, 47 * 60))
        self.assertEqual(1800, S.chapter_end(parts, 1500, 47 * 60))
        self.assertEqual(47 * 60, S.chapter_end(parts, 2800, 47 * 60))   # the last runs to the end
        self.assertEqual("", S.chapter_line([], 10, 600))
        self.assertIsNone(S.chapter_end([], 10, 600))

    def test_sleep_at_chapter_end(self):
        polls = []

        class P:
            playing, pause_at_end, at = True, False, 1500.0
            said = []

            def pause(self):
                self.playing = False

            def position(self):
                return self.at

            def _changed(self, what):
                self.said.append(what)
        p = P()
        t = S.SleepTimer(p, poll=lambda ms, f: polls.append(f) or 9)
        with mock.patch.object(S.GLib, "source_remove", lambda *_a: None):
            t.at_chapter_end(1800)
            self.assertTrue(t.on)
            self.assertTrue(polls[-1]())             # not there yet: keeps watching
            p.at = 1799.9                            # reached (a jump or the speed counts the same)
            self.assertFalse(polls[-1]())
            self.assertFalse(p.playing); self.assertFalse(t.on)
            t.at_chapter_end(2700); t.off()
            p.playing, p.at = True, 3000
            self.assertFalse(polls[-1]())            # switched off: does nothing
            self.assertTrue(p.playing)


if __name__ == "__main__":
    unittest.main()


class Card444f277b(unittest.TestCase):
    """Series in their order, the jump as set, the sleep timer's words for books."""

    def test_series_from_tags_and_order(self):
        from lidio import spoken as S
        self.assertEqual(("Gentle Giants", 2), S.series_of(["Englisch", "Reihe: Gentle Giants", "Band: 2"]))
        self.assertEqual((None, None), S.series_of(["Deutsch"]))
        b = lambda i, t, s=None, v=None: S.Show(i, t, "A", None, [], s, v)
        shows = [b("3", "Heart of a Hero", "Gentle Giants", 2), b("1", "Erika"), b("2", "Silent Hero", "Gentle Giants", 1), b("4", "Zorro")]
        self.assertEqual(["Erika", "Silent Hero", "Heart of a Hero", "Zorro"], [s.title for s in S.book_order(shows)])
        name, books = S.series_list(shows)[0]
        self.assertEqual("Gentle Giants", name)
        self.assertEqual(["Silent Hero", "Heart of a Hero"], [x.title for x in books])
        self.assertEqual("Gentle Giants, Band 2", S.series_line(shows[0]))
        self.assertIsNone(S.series_line(shows[1]))

    def test_jump_as_set(self):
        from lidio import spoken as S
        self.assertEqual(30, S.skip_seconds(30)); self.assertEqual(15, S.skip_seconds(7)); self.assertEqual(15, S.skip_seconds("x"))

        class P:
            def __init__(self): self.at, self.skip_back, self.skip_forward, self.current = 100.0, 30, 45, object()
            def spoken(self): return True
            def position(self): return self.at
            def length(self): return 1000.0
            def seek(self, s): self.at = s
            def skip(self, d): self.seek(S.skip_to(self.at, 1000.0, d))
        from lidio.player import Player
        p = P()
        Player.forward(p); self.assertEqual(145.0, p.at)
        Player.backward(p); self.assertEqual(115.0, p.at)
        import os
        icons = os.path.join(os.path.dirname(__file__), "..", "data", "icons", "hicolor", "symbolic", "apps")
        for n in S.SKIPS:
            for way in ("back", "forward"):
                self.assertTrue(os.path.exists(os.path.join(icons, f"lidio-skip-{way}-{n}-symbolic.svg")), (way, n))

    def test_sleep_words_for_books(self):
        from lidio import spoken as S, spokenui as U
        from lidio.servers import Track
        t = Track("buch", "Buch", "A"); t.duration = 3600

        class P:
            current, queue = t, [t]
            def __init__(self, book): self.is_book = lambda i: book
            def length(self): return 3600
        self.assertEqual(("Am Ende der Folge", "Am Ende des Teils"), U.end_words(P(False)))
        self.assertEqual("Am Ende des Buchs", U.end_words(P(True))[0])
        t2 = Track("buch2", "Teil 2", "A"); t2.duration = 3600
        many = P(True); many.queue = [t, t2]
        self.assertEqual("Am Ende des Kapitels", U.end_words(many)[0])
        music = P(True); music.queue = [t, t2]; music.is_book = lambda i: i == "buch"     # autoplay's music behind the book
        self.assertEqual("Am Ende des Buchs", U.end_words(music)[0])
        S.CHAPTERS.known["buch"] = [("Eins", 0), ("Zwei", 600)]
        try:
            self.assertEqual("Am Ende des Kapitels", U.end_words(P(True))[1])
        finally:
            S.CHAPTERS.known.pop("buch", None)

        class Timer:
            end_of_episode, chapter_end, until = True, 0, 0
            player = P(True)
            def left_minutes(self): return 0
        self.assertEqual("Schlaf-Timer: am Ende des Buchs", U.sleep_said(Timer()))
        store = S.Store(path=os.path.join(tempfile.mkdtemp(), "g.json"))
        store.mark([t], book=True)
        self.assertTrue(S.Store(path=store.path).is_book("buch"))



class Collections(unittest.TestCase):
    """Card 444f277b (Apple Books, like Android): „Möchte ich hören“, „Beendet“, the search for books, chapters asked again."""

    def book(self, wanted=False):
        return S.Show("f1", "Buch", "A", None, [S.Episode(Track(f"k{n}", f"K{n}", "A", "Buch", duration=600)) for n in (1, 2)], wanted=wanted)

    def test_wanted_at_once_and_back_when_refused(self):
        with tempfile.TemporaryDirectory() as d:
            store = S.Store(os.path.join(d, "g.json"))
            book = self.book(wanted=True)
            self.assertTrue(store.is_wanted(book))
            calls = []
            ok = mock.Mock(set_favorite_item=lambda kind, i, on: calls.append((kind, i, on)))
            store.set_wanted(ok, book, False, run=lambda w: w(), later=lambda f: f())
            self.assertFalse(store.is_wanted(book)); self.assertEqual([("album", "f1", False)], calls)
            refused = mock.Mock(set_favorite_item=mock.Mock(side_effect=OSError("weg")))
            store.set_wanted(refused, book, True, run=lambda w: w(), later=lambda f: f())
            self.assertFalse(store.is_wanted(book))      # back as it was

    def test_finished_marks_every_chapter_and_owes_offline(self):
        with tempfile.TemporaryDirectory() as d:
            store = S.Store(os.path.join(d, "g.json"))
            book = self.book()
            self.assertFalse(store.is_finished(book))
            away = mock.Mock(set_played=mock.Mock(side_effect=OSError("weg")))
            store.set_finished(away, book, True, run=lambda w: w())
            self.assertTrue(store.is_finished(book)); self.assertEqual({"h:k1", "h:k2"}, set(store.owed))
            here = mock.Mock(set_played=mock.Mock(return_value=True))
            store.set_finished(here, book, False, run=lambda w: w())
            self.assertFalse(store.is_finished(book))

    def test_chapters_asked_again_after_no_answer(self):
        waits, answers = [], [OSError("weg"), OSError("weg"), [("Prolog", 0), ("Eins", 600)]]

        def ask(_t):
            a = answers.pop(0)
            if isinstance(a, Exception):
                raise a
            return a
        c = S.Chapters(run=lambda f: f(), later=lambda f: f(), after=lambda s, f: (waits.append(s), f()))
        server = mock.Mock(chapters=ask)
        got = c.of(server, Track("t1", "Buch", "A", "B"))
        self.assertEqual([15, 30], waits)
        self.assertEqual([("Prolog", 0), ("Eins", 600)], c.of(server, Track("t1", "Buch", "A", "B")))

    def test_search_finds_books_by_folder(self):
        mb = MediaBrowser("emby", "http://test", "u1", "token", "dev")
        views = {"Items": [{"Id": "hb", "Name": "Hörbücher", "CollectionType": "audiobooks"}, {"Id": "m", "Name": "Musik", "CollectionType": "music"}]}
        hits = {"Items": [{"Id": "a1", "Name": "The Liar's Reckoning", "Album": "The Liar's Reckoning", "AlbumArtist": "August Jones", "ParentId": "f9", "Type": "Audio"},
                          {"Id": "a2", "Name": "Teil 2", "Album": "The Liar's Reckoning", "ParentId": "f9", "Type": "Audio"}]}
        with mock.patch.object(servers, "_request", side_effect=lambda url, *a, **k: views if "/Views" in url else hits) as r:
            got = mb.search_spoken("Reckoning")
        self.assertEqual(1, len(got))
        self.assertEqual(("f9", "The Liar's Reckoning", "books"), (got[0].id, got[0].title, got[0].kind))
        asked = [c[0][0] for c in r.call_args_list if "SearchTerm" in c[0][0]][0]
        self.assertIn("ParentId=hb", asked); self.assertIn("IncludeItemTypes=Audio", asked)

    def test_genres_authors_and_the_view_kept(self):
        """Card 0ff92dca: genres with counts, authors from the folder above the book, „Bücher | Reihen | Autoren“ remembered."""
        self.assertEqual("Mary Shelley", S.author_folder("/m/Hörbücher/Mary Shelley/Frankenstein"))
        self.assertEqual("Leo Tolstoi", S.author_folder("/m/Hörbücher/Leo_Tolstoi/Herr und Knecht"))
        self.assertIsNone(S.author_folder("/m/Hörbücher/Einzelbuch"))
        a = S.Show("a", "A", "Zoe", genres=["Fantasy", "Krimi"]); b = S.Show("b", "B", "Erika", genres=["Fantasy"]); c = S.Show("c", "C", "Zoe")
        self.assertEqual([("Fantasy", 2), ("Krimi", 1)], S.genre_list([a, b, c]))
        self.assertEqual(["Erika", "Zoe"], [n for n, _b in S.author_list([a, b, c])])
        with tempfile.TemporaryDirectory() as d:
            store = S.Store(os.path.join(d, "g.json")); self.assertEqual(0, store.view)
            store.view = 2; store.save()
            self.assertEqual(2, S.Store(os.path.join(d, "g.json")).view)

    def test_books_bring_genres_and_the_folder_author(self):
        views = {"Items": [{"Id": "hb", "Name": "Hörbücher", "CollectionType": "audiobooks"}]}
        chapters = {"Items": [{"Id": "k1", "Name": "Kapitel 1", "Album": "Frankenstein", "AlbumArtist": "Thomas Leutzbach", "Artists": ["Thomas Leutzbach"],
                               "ParentId": "f1", "Type": "Audio", "Path": "/m/Hörbücher/Mary Shelley/Frankenstein/01.mp3"}]}
        folder = {"Items": [{"Id": "f1", "Name": "Frankenstein", "Path": "/m/Hörbücher/Mary Shelley/Frankenstein",
                             "TagItems": [{"Name": "Genre: Klassiker"}, {"Name": "Lieblingsbuch"}, {"Name": "Genre: Horror"}]}]}
        answer = lambda url, *a, **k: views if "/Views" in url else (folder if "Ids=" in url else (chapters if "IncludeItemTypes=Audio" in url else {"Items": []}))
        with mock.patch.object(servers, "_request", side_effect=answer):
            book = MediaBrowser("emby", "http://test", "u1", "token", "dev").spoken(S.Library("hb", "Hörbücher", "books"))[0]
        self.assertEqual(("Mary Shelley", ["Klassiker", "Horror"]), (book.author, book.genres))

    def test_series_by_hand_on_the_folder(self):
        """Card 5b566a07: „Reihe bearbeiten“ writes the folder's tags (others stay, Tags locked); 401/403 → only an administrator;
        the folder's series comes before the album's."""
        m = MediaBrowser("emby", "http://test", "u1", "token", "dev")
        sent = []
        item = {"Id": "f1", "TagItems": [{"Name": "Genre: Science-Fiction"}, {"Name": "Reihe: Alt"}, {"Name": "Band: 9"}], "LockedFields": []}

        def answer(url, headers=None, data=None, method=None, timeout=20):
            if data is not None:
                sent.append(data); return None
            return dict(item)
        with mock.patch.object(servers, "_request", side_effect=answer):
            self.assertEqual("ok", m.set_series("f1", "Odyssee", 2))
            self.assertEqual("ok", m.set_series("f1", None, None))
        self.assertEqual([{"Name": "Genre: Science-Fiction"}, {"Name": "Reihe: Odyssee"}, {"Name": "Band: 2"}], sent[0]["TagItems"])
        self.assertEqual(["Tags"], sent[0]["LockedFields"])
        self.assertEqual([{"Name": "Genre: Science-Fiction"}], sent[1]["TagItems"])

        def refused(url, headers=None, data=None, method=None, timeout=20):
            if data is not None:
                raise servers.ServerError("nein", 403)
            return dict(item)
        with mock.patch.object(servers, "_request", side_effect=refused):
            self.assertEqual("not allowed", m.set_series("f1", "Odyssee", 1))
        views = {"Items": [{"Id": "hb", "Name": "Hörbücher", "CollectionType": "audiobooks"}]}
        chapters = {"Items": [{"Id": "k1", "Name": "Teil 1", "Album": "2001", "AlbumId": "al", "ParentId": "f1", "Type": "Audio", "Path": "/m/Hörbücher/A/2001/1.mp3"}]}
        albums = {"Items": [{"Id": "al", "TagItems": [{"Name": "Reihe: Space Odyssey"}, {"Name": "Band: 7"}]}]}
        folder = {"Items": [{"Id": "f1", "Name": "2001", "Path": "/m/Hörbücher/A/2001", "TagItems": [{"Name": "Reihe: Odyssee"}, {"Name": "Band: 1"}]}]}
        pick = lambda url, *a, **k: views if "/Views" in url else folder if "Ids=" in url else albums if "MusicAlbum" in url else chapters if "Audio" in url else {"Items": []}
        with mock.patch.object(servers, "_request", side_effect=pick):
            book = m.spoken(S.Library("hb", "Hörbücher", "books"))[0]
        self.assertEqual(("Odyssee", 1), (book.series, book.volume))

    def test_search_names_the_book_not_the_chapter(self):
        """Michelle 26.11.: „Frankenstein“ showed the chapter „13 Frankenstein“ – the hit carries the folder's name and picture."""
        mb = MediaBrowser("emby", "http://test", "u1", "token", "dev")
        views = {"Items": [{"Id": "hb", "Name": "Hörbücher", "CollectionType": "audiobooks"}]}
        hits = {"Items": [{"Id": "c13", "Name": "13 Frankenstein", "Album": "13 Frankenstein", "ParentId": "f1", "Type": "Audio"}]}
        folder = {"Items": [{"Id": "f1", "Name": "Mary Shelley - Frankenstein", "ImageTags": {"Primary": "x"}}]}
        answer = lambda url, *a, **k: views if "/Views" in url else (folder if "Ids=" in url else hits)
        with mock.patch.object(servers, "_request", side_effect=answer):
            got = mb.search_spoken("Frankenstein")
        self.assertEqual(("f1", "Mary Shelley - Frankenstein", "f1"), (got[0].id, got[0].title, got[0].cover_id))
