"""LiDio for Ubuntu: what can be tested without a window – lyrics, server answers, the queue."""
import os, re, sys, unittest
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
    def test_search_means_the_artist(self):
        """Card bc1257a8 (Olaf: „oasis“ brought 1 of 9 by Oasis): the artist's titles first, then titles only named so."""
        from lidio.servers import best_artist, rank_tracks, Artist, Track
        artists = [Artist("a2", "Oasis Of Calm"), Artist("a1", "Oasis")]
        self.assertEqual("a1", best_artist("oasis", artists).id)
        self.assertEqual("a2", best_artist("oasis of", [Artist("a2", "Oasis Of Calm")]).id)
        self.assertIsNone(best_artist("blur", artists))
        tracks = [Track("t1", "Oasis", "Desert Band"), Track("t2", "Wonderwall", "Oasis"), Track("t3", "Oasis Wonderwall", "Oasis")]
        self.assertEqual(["t3", "t2", "t1"], [t.id for t in rank_tracks("oasis", tracks)])   # Oasis by Oasis, Oasis, then the namesake
        self.assertEqual({"t2", "t3"}, {t.id for t in rank_tracks("oasis wonderwall", tracks)[:2]})   # both by Oasis with Wonderwall

    def test_emby_track(self):
        t = MediaBrowser._track({"Id": "1", "Name": "Lied", "Artists": ["A", "B"], "Album": "Al", "AlbumId": "9", "RunTimeTicks": 1_850_000_000,
                                  "IndexNumber": 3, "AlbumPrimaryImageTag": "x", "UserData": {"IsFavorite": True}})
        # Michelle 12.11. (06f9b5f1, like Android): the picture's tag rides along – a replaced picture gets a new address.
        self.assertEqual((t.artist, t.duration, t.cover_id, t.favorite), ("A, B", 185, "9#x", True))
        mb = MediaBrowser.__new__(MediaBrowser); mb.base, mb.kind, mb.token = "http://emby", "emby", "k"
        self.assertIn("/Items/9/Images/Primary?", mb.cover_url(t.cover_id)); self.assertIn("&tag=x&", mb.cover_url(t.cover_id))
        self.assertNotIn("tag=", mb.cover_url("9"))

    def test_emby_artist_taken_for_various_artists(self):
        # Card e05d2e1f: Emby gave an artist the ids and picture of "Various Artists" – no picture, the namesake's on the page.
        va = {"MusicBrainzArtist": "89ad4ac3-39f7-470e-963a-56509c546377", "DiscogsArtist": "194"}
        wrong = {"Id": "ar1", "Name": "Die Testtöne", "ImageTags": {"Primary": "x"}, "ProviderIds": va}
        right = {"Id": "ar2", "Name": "Die Testtöne", "ImageTags": {"Primary": "y"}, "ProviderIds": {"MusicBrainzArtist": "0000"}}
        various = {"Id": "ar3", "Name": "Various Artists", "ImageTags": {"Primary": "z"}, "ProviderIds": va}
        self.assertEqual([MediaBrowser._artist(j).cover_id for j in (wrong, right, various)], [None, "ar2#y", "ar3#z"])
        m = MediaBrowser("emby", "x:8096", "u", "tok", "dev")
        m._get = lambda path, **q: wrong if path.endswith("/ar1") else {"Items": [wrong, right, various]}
        m._items = lambda **q: []
        self.assertEqual(m.artist("ar1")[0].cover_id, "ar2#y")

    def test_emby_add_music_finds_by_artist_and_album(self):
        # Card a6ffa818: "Stranglers" found nothing in „Musik hinzufügen“ – Emby's title search looks at the names only.
        m = MediaBrowser("emby", "x:8096", "u", "tok", "dev")
        song = {"Id": "t1", "Name": "Golden Brown", "Artists": ["The Stranglers"], "AlbumId": "al9"}
        asked = []
        m._get = lambda path, **q: {"Items": [{"Id": "ar9", "Name": "The Stranglers"}]} if path == "/Artists" else {}
        m._items = lambda **q: (asked.append(q), [] if q.get("SearchTerm") and q["IncludeItemTypes"] == "Audio"
                                else [{"Id": "al9"}] if q["IncludeItemTypes"] == "MusicAlbum" else [song])[1]
        self.assertEqual([t.title for t in m.add_music_search("Stranglers")], ["Golden Brown"])   # once, though two answers name it
        self.assertTrue(any(q.get("ArtistIds") == "ar9" for q in asked) and any(q.get("ParentId") == "al9" for q in asked))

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


class LyricsStreamsTest(unittest.TestCase):
    """Card 75f13efd on Ubuntu: an embedded text with every time 00:00 and an .lrc beside the file – the .lrc's times win."""
    def test_timed_lrc_wins_over_zero_embedded(self):
        import io, os, tempfile, urllib.request
        from unittest import mock
        from lidio import lyrics
        from lidio.servers import Track
        zero = "1\n00:00:00,000 --> 00:00:00,000\nWell, it's burning\n\n2\n00:00:00,000 --> 00:00:00,000\nLove\n"
        real = "1\n00:00:07,310 --> 00:00:14,570\nWell, it's burning\n\n2\n00:00:15,000 --> 00:00:18,000\nLove\n"
        class S:
            kind, user_id, base = "emby", "u1", "http://test/emby"
            def _auth(self): return {}
            def _get(self, path, **_p):
                return {"MediaSources": [{"Id": "src", "MediaStreams": [
                    {"Type": "Subtitle", "Index": 2, "IsExternal": False, "Codec": "subrip"},
                    {"Type": "Subtitle", "Index": 3, "IsExternal": True, "Codec": "lrc"}]}]}
        asked = []
        def opener(req, timeout=10):
            asked.append(req.full_url)
            return io.BytesIO((real if "/Subtitles/3/" in req.full_url else zero).encode())
        with tempfile.TemporaryDirectory() as d, mock.patch.object(lyrics, "CACHE", d), mock.patch.object(urllib.request, "urlopen", opener):
            lines = lyrics.load(S(), Track("t1", "Burning Love", "Testband"), internet=False)
        self.assertEqual([(7310, "Well, it's burning"), (15000, "Love")], lines)
        self.assertIn("/Subtitles/3/", asked[0])             # the external .lrc is asked first
        self.assertEqual([(None, "a"), (None, "b")], lyrics.parse("[00:00.00] a\n[00:00.00] b"))   # all 00:00 → plain lines


class GenresKeptTest(unittest.TestCase):
    """Card f2c5617f on Ubuntu (Olaf: „nicht jedes mal neu“): the genres are kept and fresh for a day, per server."""
    def test_kept_for_a_day(self):
        import os, json, tempfile, time
        from unittest import mock
        from lidio.more import GenresKept
        from lidio.servers import Genre
        class S: base, user_id = "http://test/emby", "u1"
        class T: base, user_id = "http://other/emby", "u1"
        with tempfile.TemporaryDirectory() as d, mock.patch.dict(os.environ, {"XDG_CACHE_HOME": d}):
            self.assertEqual((None, False), GenresKept.read(S()))
            GenresKept.write(S(), [Genre("g1", "Rock"), Genre("g2", "Pop")])
            got, fresh = GenresKept.read(S())
            self.assertEqual(["Rock", "Pop"], [g.name for g in got]); self.assertTrue(fresh)
            self.assertEqual((None, False), GenresKept.read(T()))          # another server keeps its own
            p = GenresKept._path(S()); data = json.load(open(p)); data["at"] = time.time() - 25 * 3600; json.dump(data, open(p, "w"))
            self.assertFalse(GenresKept.read(S())[1])                       # older than a day: shown, but asked again


class PluralTest(unittest.TestCase):
    """Michelle 11.11.: „1 tracks, 0 minutes“ – the count by CLDR plural in every language, under a minute „1 Minute“."""
    def test_one_and_many(self):
        import os, subprocess, sys
        code = ("import sys; sys.path.insert(0, '.'); from lidio.window import summary; from lidio.share import SharedList; "
                "print(summary(1, 20)); print(summary(2, 3000)); print(SharedList('s', 'p', 'Testliste', [('Testband', 'Testlied')]).text().splitlines()[0])")
        def run(lang):
            env = dict(os.environ, LIDIO_LANGUAGE=lang)
            out = subprocess.run([sys.executable, "-c", code], cwd=os.path.join(os.path.dirname(__file__), ".."), env=env,
                                 capture_output=True, text=True, timeout=60)
            return [l for l in out.stdout.splitlines() if l.strip()]
        self.assertEqual(["1 Titel, 1 Minute", "2 Titel, 50 Minuten"], run("de")[:2])
        en = run("en")
        self.assertEqual(["1 song, 1 minute", "2 songs, 50 minutes"], en[:2])
        self.assertIn("1 song,", en[2])
        self.assertEqual(["1 titre, 1 minute", "2 titres, 50 minutes"], run("fr")[:2])
        from lidio.window import summary
        self.assertEqual("Keine Titel", summary(0, 0))       # an empty playlist (Michelle 11.11.)


class PrivacyTest(unittest.TestCase):
    """Card f9abf103: lyrics from the internet are on from the start only in LiDio privat – as on Android."""
    def test_lyrics_online_follows_the_variant(self):
        from lidio import application
        self.assertEqual(application.PRIVATE, application.LYRICS_ONLINE_DEFAULT)


class CatalogTest(unittest.TestCase):
    """Michelle 11.11. (card 1b315610): every German text that is shown through _()/ngettext (Ubuntu) or tr()/trn() (Android) has
    its English and French entry – 26 were missing. Checked on every run, so a new text without translation fails here."""
    KT = __import__("re").compile(r'\b(tr|trn)\(\s*"((?:[^"\\$]|\\.|\$(?![{a-zA-Z]))*)"(\s*,\s*"((?:[^"\\$]|\\.)*)")?')

    def keys(self):
        import ast, os, re
        root = os.path.join(os.path.dirname(__file__), "..", "..")
        out = {}
        for dp, _d, fs in os.walk(os.path.join(root, "linux", "lidio")):
            for f in fs:
                if f.endswith(".py"):
                    p = os.path.join(dp, f)
                    for n in ast.walk(ast.parse(open(p, encoding="utf-8").read())):
                        if (isinstance(n, ast.Call) and getattr(n.func, "id", None) == "pgettext" and len(n.args) >= 2
                                and all(isinstance(a, ast.Constant) for a in n.args[:2])):
                            out.setdefault(f"{n.args[0].value}|{n.args[1].value}", f"{f}:{n.lineno}")
                        if isinstance(n, ast.Call) and getattr(n.func, "id", None) in ("_", "ngettext"):
                            for arg in n.args[:2 if n.func.id == "ngettext" else 1]:
                                if isinstance(arg, ast.Constant) and isinstance(arg.value, str):
                                    out.setdefault(arg.value, f"{f}:{n.lineno}")
        unesc = lambda t: re.sub(r"\\(.)", lambda m: {"n": "\n", "t": "\t"}.get(m.group(1), m.group(1)), t)
        # Michelle 11.11. (card a7862b1b): the variants' own code (privat, oeffentlich) shows texts, too.
        for dp, _d, fs in os.walk(os.path.join(root, "android", "app", "src")):
            part = os.path.relpath(dp, os.path.join(root, "android", "app", "src")).split(os.sep)[0]
            if part in ("test", "androidTest"):
                continue
            for f in fs:
                if f.endswith(".kt"):
                    src = open(os.path.join(dp, f), encoding="utf-8").read()
                    for m in re.finditer(r'\btrc\(\s*"([^"]*)"\s*,\s*"([^"]*)"', src):
                        out.setdefault(f"{m.group(1)}|{m.group(2)}", f"{f}:{src.count(chr(10), 0, m.start()) + 1}")
                    for m in self.KT.finditer(src):
                        line = src.count("\n", 0, m.start()) + 1
                        for g in [m.group(2)] + ([m.group(4)] if m.group(1) == "trn" and m.group(4) is not None else []):
                            out.setdefault(unesc(g), f"{f}:{line}")
        return {k: w for k, w in out.items() if re.search(r"[A-Za-zÄÖÜäöüß]", k)}

    def test_every_text_is_translated(self):
        import json, os
        keys = self.keys()
        self.assertGreater(len(keys), 500)            # the scan itself works
        for lang in ("en", "fr"):
            with open(os.path.join(os.path.dirname(__file__), "..", "lidio", "locale", f"{lang}.json"), encoding="utf-8") as f:
                cat = json.load(f)
            gaps = sorted(f"{w}: {k[:60]!r}" for k, w in keys.items() if k not in cat)
            self.assertEqual([], gaps, f"{lang}: {len(gaps)} ohne Übersetzung")

    def test_refused_sign_in_is_recognised_in_every_language(self):
        """window.toast() checks the start of the message – its translation must begin with the short one's."""
        import json, os
        for lang in ("en", "fr"):
            with open(os.path.join(os.path.dirname(__file__), "..", "lidio", "locale", f"{lang}.json"), encoding="utf-8") as f:
                cat = json.load(f)
            self.assertTrue(cat["Anmeldung abgelehnt – Benutzername oder Passwort stimmen nicht."].startswith(cat["Anmeldung abgelehnt"]))


class VersionTest(unittest.TestCase):
    """Michelle 11.11.: „Über LiDio“ names the state it runs from, not a number fixed in the code."""
    def test_from_git(self):
        import re
        from lidio.application import installed_version
        self.assertRegex(installed_version(), r"^\d{4}-\d{2}-\d{2} \([0-9a-f]{7,}\)$|^unbekannt$")


class QuietPlayerTest(unittest.TestCase):
    """Michelle 11.11. (card de2337ad): level and spectrum messages cost ~5 % CPU while playing – only while something shows them."""
    def test_messages_only_when_wanted(self):
        from lidio.player import Player
        p = Player()
        posts = lambda: (p.level_el.get_property("post-messages"), p.spectrum_el.get_property("post-messages"))
        self.assertEqual((False, False), posts())               # from the start nobody looks
        p.set_meter(True); self.assertEqual((True, False), posts())
        p.set_meter(False); p.set_boost(True); self.assertEqual((True, False), posts())   # the boost's glow needs the peak
        p.set_boost(False)
        p.want_spectrum(True); p.want_spectrum(True); p.want_spectrum(False)
        self.assertEqual((False, True), posts())                # one Winamp window still open
        p.want_spectrum(False); self.assertEqual((False, False), posts())


class ForeignPlaylistTest(unittest.TestCase):
    """Card 7efa5c90 (Olaf 11.11.): Emby's 403 on /Users/ItemAccess means another account made the playlist – LiDio offers a copy."""
    def test_403_is_not_yours(self):
        from lidio import servers
        s = servers.MediaBrowser("emby", "http://127.0.0.1:9", "u1", "tok")
        def no(path, **_p):
            raise servers.ServerError("Anmeldung abgelehnt", 403)
        s._get = no
        r = s.sharing("pl9")
        self.assertTrue(r.foreign); self.assertFalse(r.can_manage)
        s._get = lambda path, **_p: {"Items": [{"Id": "u1", "UserItemShareLevel": "ManageDelete"}, {"Id": "u2", "Name": "Testperson", "UserItemShareLevel": "Read"}]}
        r = s.sharing("pl1")
        self.assertFalse(r.foreign); self.assertTrue(r.can_manage); self.assertEqual(["read"], [u.level for u in r.users])
        def other(path, **_p):
            raise servers.ServerError("Fehler 500", 500)
        s._get = other
        with self.assertRaises(servers.ServerError):
            s.sharing("pl2")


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



class MoreTest(unittest.TestCase):
    def test_missing_note_roundtrip(self):
        from lidio.servers import MissingNote
        text = MissingNote.write("Meine Liste", ["3 · 2Pac – California Love", "Nena – 99 Luftballons"])
        self.assertTrue(text.startswith("Meine Liste"))
        self.assertEqual(MissingNote.read(text), ["3 · 2Pac – California Love", "Nena – 99 Luftballons"])
        self.assertEqual(MissingNote.write(text, []), "Meine Liste")
        o = MissingNote.with_origin(text, "https://www.deezer.com/playlist/1")
        self.assertEqual(MissingNote.origin(o), "https://www.deezer.com/playlist/1")

    def test_offline_index(self):
        import tempfile
        from lidio import offline
        from lidio.servers import Track
        with tempfile.TemporaryDirectory() as d:
            offline.ROOT = d
            o = offline.Offline(); o.use({"id": "konto-1"}, None)
            t = Track("x1", "Titel", "Interpret", "Album")
            self.assertIsNone(o.state(t))
            os.makedirs(o.folder); open(os.path.join(o.folder, "x1.flac"), "wb").write(b"abc")
            from dataclasses import asdict
            o.index["x1"] = {"file": "x1.flac", "size": 3, "track": asdict(t)}; o._write()
            o2 = offline.Offline(); o2.use({"id": "konto-1"}, None)
            self.assertEqual(o2.state(t), "local")
            self.assertEqual(o2.tracks()[0].title, "Titel")
            o2.remove([t])
            self.assertIsNone(o2.state(t))

    def test_genre_names(self):
        from lidio import genres
        genres._lang = lambda: "de"
        self.assertEqual(genres.local("Classical"), "Klassik")
        self.assertEqual(genres.local("Synthwave"), "Synthwave")


class ImportTest(unittest.TestCase):
    def test_formats(self):
        from lidio import importing as I
        m = I.read("#EXTM3U\n#EXTINF:215,2Pac - California Love\nx.mp3\n/a/03 Nena - 99 Luftballons.flac\n", "a.m3u")
        self.assertEqual([(w.artist, w.title, w.seconds) for w in m], [("2Pac", "California Love", 215), ("Nena", "99 Luftballons", 0)])
        c = I.read('Track Name,Artist Name(s),Album Name,Duration (ms)\n"Hey, Jude",The Beatles,1,431000\n', "x.csv")
        self.assertEqual((c[0].title, c[0].seconds), ("Hey, Jude", 431))
        self.assertEqual(I.read("1. Kraftwerk – Das Model")[0].artist, "Kraftwerk")
        self.assertEqual(I.parse_link("https://open.spotify.com/intl-de/playlist/37i9dQZF1DXcBWIGoYBM5M"), ("Spotify", "37i9dQZF1DXcBWIGoYBM5M"))

    def test_judge(self):
        from lidio import importing as I
        t = Track("1", "California Love", "2Pac, Dr. Dre", duration=284)
        self.assertEqual(I.judge(I.Wanted("California Love (feat. Roger Troutman) - 2011 Remaster", "2Pac"), [t]).match, I.FOUND)
        self.assertEqual(I.judge(I.Wanted("Changes", "2Pac"), [t]).match, I.MISSING)
        self.assertEqual(len(I.without_duplicates([t, t, Track("2", "California love", "2pac, Dr. Dre", duration=285)])), 1)


class HeardLimitTest(unittest.TestCase):
    """Michelle 11.11.: „Gehörtes behalten“ without a limit fills the disk – like Android 2 GB, the oldest played go first, a title
    loaded on purpose stays."""
    def test_oldest_played_go(self):
        import os, tempfile
        from unittest import mock
        from lidio import offline
        with tempfile.TemporaryDirectory() as d, mock.patch.object(offline, "ROOT", d):
            o = offline.Offline(); o.use({"id": "konto-h"}, None)
            os.makedirs(o.folder, exist_ok=True)
            for i, (heard, at) in enumerate(((True, 1), (True, 2), (False, 0), (True, 3))):
                name = f"t{i}.mp3"; open(os.path.join(o.folder, name), "wb").close()
                o.index[f"t{i}"] = {"file": name, "size": 400, "track": {}, "at": at, **({"heard": True} if heard else {})}
            with mock.patch.object(offline.Offline, "heard_limit", 900), mock.patch.object(offline.GLib, "idle_add", lambda *a: None):
                o._trim_heard()
            self.assertEqual({"t1", "t2", "t3"}, set(o.index))          # the oldest played one went, the one loaded on purpose stays
            self.assertFalse(os.path.exists(os.path.join(o.folder, "t0.mp3")))


class LocalTest(unittest.TestCase):
    def test_scan_and_play(self):
        import tempfile, subprocess, shutil
        if not shutil.which("gst-launch-1.0"):
            self.skipTest("gst-launch fehlt")
        from lidio import local
        with tempfile.TemporaryDirectory() as d:
            local.ROOT = os.path.join(d, "index")
            music = os.path.join(d, "Musik", "Testtöne"); os.makedirs(music)
            f = os.path.join(music, "01 Quinte.ogg")
            subprocess.run(["gst-launch-1.0", "-q", "audiotestsrc", "num-buffers=50", "!", "audioconvert", "!", "vorbisenc", "!", "oggmux", "!",
                            "filesink", f"location={f}"], check=True)
            import mutagen
            m = mutagen.File(f); m["title"] = "Quinte"; m["artist"] = "Die Testtöne"; m["album"] = "Testtöne"; m["tracknumber"] = "1"; m["genre"] = "Electronic"; m.save()
            lib = local.LocalLibrary("k1", [os.path.join(d, "Musik")])
            self.assertEqual(lib.scan(), 1)
            al = lib.albums("title")[0]
            self.assertEqual((al.title, al.artist), ("Testtöne", "Die Testtöne"))
            a, tracks = lib.album(al.id)
            self.assertEqual(tracks[0].title, "Quinte")
            self.assertTrue(lib.stream_url(tracks[0]).startswith("file://"))
            p = lib.create_playlist("Meine", tracks); self.assertEqual(lib.playlist(p.id)[1][0].title, "Quinte")
            lib.set_favorite(tracks[0], True); self.assertEqual(len(lib.favorites()), 1)
            self.assertEqual(lib.search("quin").tracks[0].title, "Quinte")
            self.assertEqual(lib.genres()[0].name, "Electronic")


class ShareTest(unittest.TestCase):
    def test_round_trip_matches_android(self):
        from lidio.share import Shared
        s = Shared("ae0c2c1c", "t42", "Weißes Rauschen & mehr", "Erika Analog", "Rauschen #1")
        self.assertTrue(s.link().startswith("https://lisoftware.de/lidio/t#s=ae0c2c1c&t=t42&n=Wei%C3%9Fes%20Rauschen%20%26%20mehr"))
        self.assertEqual(Shared.parse(s.link()), s)
        self.assertEqual(Shared.parse("lidio://t#n=Quinte&a=Die%20Testt%C3%B6ne").artist, "Die Testtöne")
        self.assertIsNone(Shared.parse("https://example.com/t#n=x"))


class WinampModeTest(unittest.TestCase):
    """Card f9a9581e (Olaf 08.10.): Winamp off from the start; who had the Winamp mini-player or settings keeps it."""
    def mode(self, before):
        import json, tempfile, types
        from lidio.application import Application
        d = tempfile.mkdtemp()
        app = types.SimpleNamespace(settings_file=os.path.join(d, "einstellungen.json"))
        if before is not None:
            with open(app.settings_file, "w") as f:
                json.dump(before, f)
        app._setting = lambda key, default: Application._setting(app, key, default)
        app._set = lambda key, value: Application._set(app, key, value)
        first = Application.winamp_mode(app)
        return first, app._setting("winampModus", None)

    def test_off_from_the_start_and_kept(self):
        self.assertEqual(self.mode(None), (False, False))
        self.assertEqual(self.mode({"sprache": "en"}), (False, False))

    def test_who_used_it_keeps_it(self):
        self.assertEqual(self.mode({"klein": "winamp"}), (True, True))
        self.assertEqual(self.mode({"klein": "apple", "winampSkin": "x.wsz"}), (True, True))

    def test_a_saved_choice_wins(self):
        self.assertEqual(self.mode({"klein": "winamp", "winampModus": False}), (False, False))



class LicensesTest(unittest.TestCase):
    """Card 93f6a101 (Michelle): LiDio ships LGPL/GPL parts (FFmpeg, projectM) – each must be named with its full text,
    on both platforms; the private parts never appear in the public list."""
    def test_list_is_complete_and_public(self):
        from lidio.application import load_licenses
        data = load_licenses()
        self.assertIsNotNone(data)
        names = " ".join(lib["name"] for lib in data["android"] + data["ubuntu"])
        for wanted in ("FFmpeg", "projectM", "Sonivox", "Media3", "Haze", "Caveat", "Inter"):
            self.assertIn(wanted, names)
        for lib in data["android"] + data["ubuntu"]:
            if lib["text"]:
                self.assertGreater(len(data["texts"][lib["text"]]), 200, lib["name"])
        self.assertIn("GNU LESSER GENERAL PUBLIC LICENSE", data["texts"]["FFmpeg"])
        # Nothing of the private variant may be named (Olaf 08.10.: decision A): checked against the publishing mirror's own
        # word list, so the public source names none of those words itself. Without that script on this computer: skipped.
        whole = open(os.path.join(os.path.dirname(__file__), "..", "..", "shared", "lizenzen", "lizenzen.json"), encoding="utf-8").read()
        for pattern in forbidden_words():
            self.assertIsNone(re.search(pattern, whole), pattern)


def forbidden_words():
    """The patterns ~/Projekte/veroeffentlichen/publish.py refuses for LiDio (empty without that script)."""
    path = os.path.expanduser("~/Projekte/veroeffentlichen/publish.py")
    if not os.path.exists(path):
        return []
    import importlib.util
    spec = importlib.util.spec_from_file_location("publish", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.APPS["LiDio"]["forbidden"]


class MilkPresetsTest(unittest.TestCase):
    """Card 93611f35 (Olaf's choice): no presets shipped; on request a fixed ZIP, checked as a whole and file by file, only
    the selection kept; anything off – nothing kept. Invented data, a server only on 127.0.0.1."""
    def setUp(self):
        import tempfile
        from lidio import milk
        self.milk = milk
        self.old = milk.PRESETS
        milk.PRESETS = os.path.join(tempfile.mkdtemp(), "milkdrop")

    def tearDown(self):
        self.milk.PRESETS = self.old

    def serve(self, data):
        import http.server, threading
        class H(http.server.BaseHTTPRequestHandler):
            def do_GET(h):
                h.send_response(200); h.send_header("Content-Length", str(len(data))); h.end_headers(); h.wfile.write(data)
            def log_message(h, *a): pass
        server = http.server.HTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.shutdown)
        return f"http://127.0.0.1:{server.server_port}/p.zip"

    def zipped(self, files):
        import io, zipfile
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as z:
            for name, data in files.items():
                z.writestr(name, data)
        return buf.getvalue()

    def choice(self, data, one=b"[preset00]\nzoom=1.01\n", **override):
        import hashlib
        c = {"zip_sha256": hashlib.sha256(data).hexdigest(), "zip_bytes": len(data),
             "presets": [{"path": "pack/A/eins.milk", "target": "A/eins.milk", "sha256": hashlib.sha256(one).hexdigest()}]}
        c.update(override)
        return c

    def test_repository_ships_none_and_the_list_is_fixed(self):
        root = os.path.join(os.path.dirname(__file__), "..", "..")
        self.assertFalse(os.path.exists(os.path.join(root, "linux", "data", "milkdrop")))
        self.assertFalse(os.path.exists(os.path.join(root, "android", "app", "src", "main", "assets", "milkdrop")))
        c = self.milk.choice()
        self.assertEqual(len(c["presets"]), 240)
        self.assertIn(c["commit"], c["url"])
        self.assertTrue(c["url"].startswith("https://github.com/projectM-visualizer/presets-cream-of-the-crop/archive/"))
        self.assertEqual(len({p["target"] for p in c["presets"]}), 240)
        self.assertIn("public domain", c["notice"])

    def test_only_the_checked_selection_stays(self):
        one = b"[preset00]\nzoom=1.01\n"
        data = self.zipped({"pack/A/eins.milk": one, "pack/B/fremd.milk": b"x"})
        self.milk.install(url=self.serve(data), c=self.choice(data))
        kept = sorted(os.path.relpath(os.path.join(r, f), self.milk.PRESETS) for r, _, fs in os.walk(self.milk.PRESETS) for f in fs if f.endswith(".milk"))
        self.assertEqual(kept, ["A/eins.milk"])

    def test_anything_off_keeps_nothing(self):
        data = self.zipped({"pack/A/eins.milk": b"[preset00]\nzoom=1.01\n"})
        for wrong in (self.choice(data, zip_sha256="0" * 64), self.choice(data, one=b"anders")):
            with self.assertRaises(self.milk.Mismatch):
                self.milk.install(url=self.serve(data), c=wrong)
            self.assertFalse(os.path.exists(self.milk.PRESETS))

class BoostTest(unittest.TestCase):
    """Card 437eb092: the volume goes past 100 % only with the boost on – and then really louder, up to 300 %; what would go
    over full scale is caught by the soft limiter (Olaf 14.10.: louder instead of scratchier), and the glow still knows it."""

    def test_limits(self):
        from lidio.player import Player
        p = Player()
        p.set_volume(1.7); self.assertAlmostEqual(p.volume(), 1.0)         # off from the start: ends at 100 %
        p.set_boost(True); p.set_volume(1.7); self.assertAlmostEqual(p.volume(), 1.7)
        p.set_volume(9); self.assertAlmostEqual(p.volume(), 3.0)
        p.set_boost(False); self.assertAlmostEqual(p.volume(), 1.0)       # switched off: back to 100 %

    def peak(self, volume, amplitude=16384, hz=440, bass=0, boost=True, tame=False):
        """A sine (half scale unless told) through LiDio's playbin (with its filters) at this volume; the loudest 16-bit sample heard."""
        import math, struct, tempfile, wave
        from gi.repository import Gst
        from lidio.player import Player
        path = os.path.join(tempfile.mkdtemp(), "sinus.wav")
        with wave.open(path, "wb") as w:
            w.setnchannels(2); w.setsampwidth(2); w.setframerate(44100)
            w.writeframes(b"".join(struct.pack("<h", int(amplitude * math.sin(2 * math.pi * hz * i / 44100))) * 2 for i in range(44100)))
        p = Player(); p.set_boost(boost); p.set_bass(bass); p.set_bass_tame(tame); p.set_volume(volume)
        sink = Gst.parse_bin_from_description("audioconvert ! audio/x-raw,format=S16LE ! appsink name=out sync=false emit-signals=true", True)
        top = [0]

        def sample(s):
            buf = s.emit("pull-sample").get_buffer()
            data = buf.extract_dup(0, buf.get_size())
            top[0] = max([top[0]] + [abs(v) for v in struct.unpack(f"<{len(data) // 2}h", data)])
            return Gst.FlowReturn.OK
        sink.get_by_name("out").connect("new-sample", sample)
        p.playbin.set_property("audio-sink", sink)
        p.playbin.set_property("uri", Gst.filename_to_uri(path))
        p.playbin.set_state(Gst.State.PLAYING)
        peaks = []
        while True:
            msg = p.playbin.get_bus().timed_pop_filtered(10 * Gst.SECOND, Gst.MessageType.EOS | Gst.MessageType.ERROR | Gst.MessageType.ELEMENT)
            if msg is None or msg.type != Gst.MessageType.ELEMENT:
                break
            p._message(None, msg)                     # the level meter's peaks, as the bus watch hands them over
            peaks.append(p.peak)
        p.playbin.set_state(Gst.State.NULL)
        self.assertEqual(msg.type, Gst.MessageType.EOS, msg)
        self.last = p, max(peaks or [0.0])
        return top[0]

    def test_louder_and_overdriven(self):
        self.assertAlmostEqual(self.peak(1.0), 16384, delta=200)
        self.assertAlmostEqual(self.peak(1.5, 8192), 12288, delta=200)     # quiet title: the limiter leaves it alone
        self.assertAlmostEqual(self.peak(3.0, 4096), 12288, delta=200)     # 300 %
        self.assertTrue(22000 < self.peak(1.5) < 24576)                     # past −6 dB it starts to hold back, softly
        p, heard = self.last                                                # the level meter: what would be heard, no glow yet
        self.assertAlmostEqual(heard, 0.75, delta=0.02); self.assertEqual(p.clipped_at, 0.0)
        self.assertTrue(29000 < self.peak(3.0, 20000) < 32767)              # far over full scale: held back, never cut off …
        p, heard = self.last
        self.assertGreater(heard, 1.7); self.assertGreater(p.clipped_at, 0.0)   # … and the slider knows it


class BassTest(BoostTest):
    """Card 88a28fb0: bass Aus · 1 · 2 · 3 – the lows rise; without the boost nothing overdrives, with it the meter counts the bass."""
    test_limits = test_louder_and_overdriven = None

    def test_steps(self):
        lows = [self.peak(1.0, hz=30, bass=b, boost=False) for b in range(4)]
        highs = [self.peak(1.0, hz=1000, bass=b, boost=False) for b in range(4)]
        ratio = [lo / hi for lo, hi in zip(lows, highs)]
        for b in range(1, 4):                                              # the lows against the mids: +4 / +7 / +10 dB, roughly
            self.assertAlmostEqual(20 * __import__("math").log10(ratio[b] / ratio[0]), (0, 4, 7, 10)[b], delta=1.0)
        self.assertTrue(all(lo <= 16384 * 1.03 for lo in lows), lows)      # without the boost: never louder than the title
        self.assertLess(self.peak(2.0, hz=50, bass=3), 32767)               # with it: the bass goes over, the limiter catches it …
        p, heard = self.last
        self.assertGreater(heard, 1.0); self.assertGreater(p.clipped_at, 0.0)   # … and glow and meter know it

    def test_tame(self):
        """Card 437eb092 (Olaf 14.10.): the bass taming – up to 200 % nothing changes, at 300 % bass 3 is about a third (+3.3 dB),
        and below the speakers the high-pass takes the rumble away. Quiet sines, so the limiter stays out of it."""
        import math
        db = lambda v, **k: 20 * math.log10(self.peak(v, 1500, hz=80, bass=3, **k) / self.peak(v, 1500, hz=1000, bass=3, **k))
        self.assertAlmostEqual(db(2.0, tame=True), db(2.0), delta=0.5)     # up to 200 %: the full bass
        self.assertTrue(4.0 < db(3.0) - db(3.0, tame=True) < 8.0)           # at 300 %: about 6.7 dB less
        self.assertLess(self.peak(2.0, 3000, hz=25, tame=True), self.peak(2.0, 3000, hz=25) * 0.55)   # the rumble




class CreditsTest(unittest.TestCase):
    """Card a2888dc6 (Olaf 13.10.2026): a title by several artists belongs to each of them – made-up artists, like Android."""
    def server(self):
        from lidio.servers import Artist, Album, SearchResult
        arts = [Artist("x1", "Alma Nord"), Artist("x2", "Bert Süd"), Artist("x6", "Cleo West"), Artist("x3", "Alma Nord & Bert Süd"),
                Artist("x5", "Funk & Funke"), Artist("x7", "Erde, Wind & Feuer"), Artist("x8", "Zora Ost, Bert Süd")]
        albums = {"x1": [Album("xa1", "Nordlicht", "Alma Nord", "x1", 2020)], "x2": [], "x6": [], "x5": [], "x7": [],
                  "x3": [Album("xa3", "Zusammen", "Alma Nord & Bert Süd", "x3", 2022)],
                  "x8": [Album("xa8", "Raumfahrer", "Zora Ost, Bert Süd", "x8", 2024)]}

        class Fake:
            def search(self, q):   # like Emby: artists by the start of their name
                return SearchResult([a for a in arts if a.name.lower().startswith(q.lower())], [], [], [])

            def artists(self):
                return list(arts)

            def artist(self, i):
                return next(a for a in arts if a.id == i), list(albums[i])
        return Fake()

    def test_names(self):
        from lidio.credits import names
        self.assertEqual(names("A & B"), ["A", "B"])
        self.assertEqual(names("A, B & C"), ["A", "B", "C"])
        self.assertEqual(names("A ft. B"), ["A", "B"])
        self.assertEqual(names("A featuring B"), ["A", "B"])
        self.assertEqual(names("AC/DC"), ["AC/DC"])

    def test_choice_and_bands(self):
        from lidio.credits import credited_artists
        s = self.server()
        self.assertEqual([a.id for a in credited_artists(s, "Alma Nord & Bert Süd")], ["x1", "x2"])
        self.assertEqual([a.id for a in credited_artists(s, "Alma Nord, Bert Süd & Cleo West")], ["x1", "x2", "x6"])
        self.assertEqual([a.id for a in credited_artists(s, "Alma Nord ft. Cleo West")], ["x1", "x6"])
        self.assertEqual(credited_artists(s, "Funk & Funke"), [])
        self.assertEqual(credited_artists(s, "Erde, Wind & Feuer"), [])
        # Michelle 13.10.2026 ("Electric Callboy, FiNCH"): one part known – it is offered.
        self.assertEqual([a.id for a in credited_artists(s, "Zora Ost, Bert Süd")], ["x2"])

    def test_shared_albums_at_each_artist(self):
        from lidio.credits import artist_with_shared
        s = self.server()
        self.assertEqual([a.id for a in artist_with_shared(s, "x1")[1]], ["xa3", "xa1"])
        self.assertEqual([a.id for a in artist_with_shared(s, "x2")[1]], ["xa8", "xa3"])
        self.assertEqual([a.id for a in artist_with_shared(s, "x6")[1]], [])



class MarkupTest(unittest.TestCase):
    """Michelle 11.11. (card a687f885): „&“ or <…> in a title emptied the toast – toasts are plain text."""
    def test_toast_is_plain_text(self):
        import gi; gi.require_version("Adw", "1"); from gi.repository import Adw
        t = Adw.Toast(title="Spielt als Nächstes: <b>Fett</b> & Co", use_markup=False)
        self.assertFalse(t.get_use_markup())
        src = open(os.path.join(os.path.dirname(__file__), "..", "lidio", "window.py")).read()
        self.assertIn("Adw.Toast(title=str(text), timeout=3, use_markup=False)", src)


class LicenceCatalogTest(unittest.TestCase):
    """Michelle 11.11. (card 0020b3ff): names, licences and uses from lizenzen.json are shown through tr()/_() – CatalogTest cannot
    see them (they are not literals), so every one must be in each catalogue here."""
    def test_every_licence_text_is_translated(self):
        import json
        here = os.path.dirname(__file__)
        data = json.load(open(os.path.join(here, "..", "..", "shared", "lizenzen", "lizenzen.json"), encoding="utf-8"))
        wanted = {v for k in ("android", "ubuntu") for lib in data[k] for v in (lib["name"], lib["license"], lib["use"]) if v}
        for lang in ("en", "fr"):
            catalog = json.load(open(os.path.join(here, "..", "lidio", "locale", lang + ".json"), encoding="utf-8"))
            self.assertEqual([], sorted(wanted - set(catalog)), lang)


class ShadowedTranslationTest(unittest.TestCase):
    """12.11. (card 7e9ca90d): a parameter called „_“ (lambda _: …, def f(*_)) hides the translation – _("Umbenannt") inside it
    called the result instead and the rename's answer broke. No function may have „_“ as a parameter and call _() inside."""
    def test_no_parameter_hides_the_translation(self):
        import ast, glob
        here = os.path.join(os.path.dirname(__file__), "..", "lidio")
        bad = []
        for f in glob.glob(os.path.join(here, "**", "*.py"), recursive=True):
            for fn in ast.walk(ast.parse(open(f, encoding="utf-8").read())):
                if isinstance(fn, (ast.FunctionDef, ast.Lambda)):
                    a = fn.args
                    if "_" in [x.arg for x in a.args + a.kwonlyargs] + ([a.vararg.arg] if a.vararg else []):
                        if any(isinstance(n, ast.Call) and getattr(n.func, "id", None) == "_" for n in ast.walk(fn)):
                            bad.append(f"{os.path.basename(f)}:{fn.lineno}")
        self.assertEqual([], bad)

    def test_no_loop_or_assignment_hides_the_translation(self):
        """Michelle 12.11. („Musik hochladen“ broke: for _ in range(400) made „_“ local – UnboundLocalError at the _() above it).
        No function may bind „_“ anywhere in its own body (for, =, with … as, except … as) and call _() as well."""
        import ast, glob
        here = os.path.join(os.path.dirname(__file__), "..", "lidio")
        bad = []

        def own(node):
            """The nodes of this function's own body – not of functions, lambdas or comprehensions inside it."""
            for child in ast.iter_child_nodes(node):
                if isinstance(child, (ast.FunctionDef, ast.AsyncFunctionDef, ast.Lambda, ast.ClassDef, ast.ListComp, ast.SetComp,
                                      ast.DictComp, ast.GeneratorExp)):
                    continue
                yield child
                yield from own(child)
        for f in glob.glob(os.path.join(here, "**", "*.py"), recursive=True):
            for fn in ast.walk(ast.parse(open(f, encoding="utf-8").read())):
                if not isinstance(fn, (ast.FunctionDef, ast.AsyncFunctionDef)):
                    continue
                nodes = list(own(fn))
                binds = any(isinstance(n, ast.Name) and n.id == "_" and isinstance(n.ctx, ast.Store) for n in nodes) or \
                    any(isinstance(n, ast.ExceptHandler) and n.name == "_" for n in nodes)
                calls = any(isinstance(n, ast.Call) and getattr(n.func, "id", None) == "_" for n in nodes)
                if binds and calls:
                    bad.append(f"{os.path.relpath(f, here)}:{fn.lineno} {fn.name}")
        self.assertEqual([], bad)


class LaderFollowTest(unittest.TestCase):
    """Card 2cdb3715 (Olaf 12.11.: the hint must match the button): a title handed to the LiDio-Lader is followed until it is on
    the server; a Lader that is not there or fails is an error with its reason, not a silent "done"."""

    def _lader(self, states, refuse=False):
        import http.server, json, threading
        seen = {"bodies": [], "asked": 0}

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, code, obj):
                b = json.dumps(obj).encode(); self.send_response(code); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

            def do_POST(self):
                seen["bodies"].append(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
                self._send(500, {"error": "yt-dlp: Video nicht verfügbar"}) if refuse else self._send(200, {"id": "j1"})

            def do_GET(self):
                if not states:
                    return self._send(200, {})          # a Lader that knows none of the jobs (restarted)
                i = min(seen["asked"], len(states) - 1); seen["asked"] += 1
                self._send(200, {"j1": {"state": states[i][0], "note": states[i][1]}})
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.shutdown)
        return {"kind": "emby", "address": f"http://127.0.0.1:{srv.server_port}", "id": "x", "user_id": "u"}, seen

    def _privat(self):
        import time
        from unittest import mock
        from lidio import privat as P
        self.addCleanup(mock.patch.stopall)
        mock.patch("lidio.accounts.secret", return_value="t").start()
        mock.patch.object(P.Queue, "_tell", lambda self: None).start()
        P.ServerJobs.STEP = 0.05
        P.SERVER = P.ServerJobs()
        return P, time

    def test_followed_until_on_the_server(self):
        P, time = self._privat()
        account, seen = self._lader([("laden", "Lädt …"), ("einlesen", "Emby liest ein …"), ("fertig", "/musik/a.m4a")])
        t = Track("https://music.youtube.com/watch?v=1", "Asereje", "Las Ketchup", "")
        self.assertTrue(P.lader(account, t, "pl", "3 · Las Ketchup – Asereje", 3))
        self.assertTrue(P.SERVER.running(t))
        for _i in range(100):
            if P.SERVER.state(t)[0] == "fertig":
                break
            time.sleep(0.05)
        self.assertEqual(P.SERVER.state(t), ("fertig", "/musik/a.m4a"))
        self.assertEqual(seen["bodies"][0]["position"], 3)

    def test_the_lines_artist_wins_unless_it_is_the_title(self):
        from lidio import privat as P
        t = Track("u", "Asereje (Spanglish)", "Las Ketchup", "")
        self.assertEqual(P.wanted_of("3 · Las Ketchup – Asereje", t), ("Las Ketchup", "Asereje"))
        self.assertEqual(P.wanted_of("Asereje – Asereje", t), ("Las Ketchup", "Asereje"))
        self.assertEqual(P.wanted_of(None, t), ("Las Ketchup", "Asereje (Spanglish)"))

    def test_a_forgotten_job_is_said(self):
        """Michelle 12.11.: after a restart the Lader answers {} – that is „kennt den Auftrag nicht mehr“, not a ring for 15 minutes."""
        P, time = self._privat()
        account, _seen = self._lader([])
        t = Track("u9", "X", "Y", "")
        P.SERVER.sent(account, t, "vergessen")
        for _i in range(100):
            if P.SERVER.state(t)[0] == "fehler":
                break
            time.sleep(0.05)
        self.assertEqual(P.SERVER.state(t)[0], "fehler")

    def test_a_refusal_is_an_error_with_its_reason(self):
        P, _time = self._privat()
        account, _seen = self._lader([], refuse=True)
        t = Track("u2", "X", "Y", "")
        from lidio.servers import ServerError
        with self.assertRaises(ServerError) as e:
            P.lader(account, t)
        self.assertIn("yt-dlp", str(e.exception))

    def test_no_lader_is_said_not_swallowed(self):
        P, _time = self._privat()
        q = P.Queue()
        t = Track("u3", "X", "Y", "")
        P.Library.download = lambda self, track, progress=None: None
        account = {"kind": "emby", "address": "http://127.0.0.1:9", "id": "x"}
        q.add(t, after=lambda tr: P.lader(account, tr))
        import time
        for _i in range(100):
            if P.SERVER.state(t):
                break
            time.sleep(0.05)
        self.assertEqual(P.SERVER.state(t)[0], "fehler")
        self.assertIsNone(q.state(t))          # the file part itself went through

    def test_no_server_promised_without_a_lader(self):
        from lidio import privat as P
        self.assertFalse(P.lader_kind({"kind": "local"}))
        self.assertFalse(P.lader({"kind": "subsonic"}, Track("u", "X", "Y", "")))


class NewFromTheNetTest(unittest.TestCase):
    """Olaf 12.11. („unter android sehe ich bei "neu" auch die neuen sachen verschiedener genres, unter ubuntu nicht“): YouTube Music's
    albums, playlists and categories are read like on Android."""

    def test_tiles_and_categories_are_read(self):
        from lidio import privat as P
        album = {"title": {"runs": [{"text": "Photosynthesis"}]}, "navigationEndpoint": {"browseEndpoint": {"browseId": "MPREb_x"}},
                 "subtitle": {"runs": [{"text": "Album"}, {"text": " • "}, {"text": "Leaf Dog", "navigationEndpoint": {"browseEndpoint": {
                     "browseId": "UC1", "browseEndpointContextSupportedConfigs": {"browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_ARTIST"}}}}},
                     {"text": " • "}, {"text": "2026"}]},
                 "thumbnailRenderer": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/a=w120-h120"}]}}}}
        playlist = {"title": {"runs": [{"text": "Top 20"}]}, "navigationEndpoint": {"browseEndpoint": {"browseId": "VLPLx"}}, "subtitle": {"runs": [{"text": "Playlist"}]}}
        artist = {"title": {"runs": [{"text": "Jemand"}]}, "navigationEndpoint": {"browseEndpoint": {"browseId": "UCx"}}}
        items = P._items({"a": [{"musicTwoRowItemRenderer": album}, {"musicTwoRowItemRenderer": playlist}, {"musicTwoRowItemRenderer": artist}]})
        self.assertEqual([(i.kind, i.title) for i in items], [("album", "Photosynthesis"), ("playlist", "Top 20")])
        self.assertEqual((items[0].sub, items[0].year), ("Leaf Dog", 2026))
        self.assertIn("w544-h544", items[0].cover)

    def test_a_row_without_its_own_artist_takes_the_albums(self):
        from lidio import privat as P
        row = {"playlistItemData": {"videoId": "abc"}, "flexColumns": [
            {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Erstes Blatt"}]}}}],
            "fixedColumns": [{"musicResponsiveListItemFixedColumnRenderer": {"text": {"runs": [{"text": "3:21"}]}}}]}
        t = P._song(row, "Photosynthesis", "Leaf Dog", "https://x/c.jpg")
        self.assertEqual((t.title, t.artist, t.album, t.duration, t.cover_id), ("Erstes Blatt", "Leaf Dog", "Photosynthesis", 201, "https://x/c.jpg"))


class SharedLineTest(unittest.TestCase):
    """Card c3186684 (Olaf 12.11.): a shared playlist says so – with whom, for all, or made by another account."""

    def test_words(self):
        code = ("import sys; sys.path.insert(0, '.'); from lidio.window import shared_line; from lidio.servers import Sharing, ShareUser; "
                "print(shared_line(Sharing([ShareUser('a','Erika','read'), ShareUser('b','Bea','none')], False, True))); "
                "print(shared_line(Sharing([], True, False))); print(shared_line(Sharing([], False, True, False, foreign=True))); "
                "print(shared_line(Sharing([ShareUser('b','Bea','none')], False, True)))")
        import subprocess
        out = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, cwd=os.path.join(os.path.dirname(__file__), ".."),
                             env={**os.environ, "LANGUAGE": "de"}).stdout.splitlines()
        self.assertEqual(out, ["Geteilt mit Erika", "Geteilt mit allen auf diesem Server", "Von einem anderen Konto geteilt", "None"])


class HiddenPlaylistsTest(unittest.TestCase):
    """Olaf 12.11.: „wenn wir playlists löschen, sollen sie nur dem konto nicht mehr zugeordnet sein“ – taken out of one's own
    library, kept per user on the server, left out of the list, and back again."""

    def test_hide_and_bring_back(self):
        import http.server, json, threading
        prefs = {"Id": "lidio-ausgeblendet", "CustomPrefs": {}}
        posted = []

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, obj):
                b = json.dumps(obj).encode(); self.send_response(200); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

            def do_GET(self):
                if self.path.startswith("/emby/DisplayPreferences/lidio-ausgeblendet"):
                    return self._send(prefs)
                if "/Views" in self.path:
                    return self._send({"Items": [{"Id": "f", "CollectionType": "playlists"}]})
                return self._send({"Items": [{"Id": "p1", "Name": "Solarpunk", "Type": "Playlist"}, {"Id": "p2", "Name": "Mando Flow", "Type": "Playlist"}]})

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                posted.append(self.path); prefs.clear(); prefs.update(body); self._send({})
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.shutdown)
        m = MediaBrowser("emby", f"127.0.0.1:{srv.server_port}", "u", "tok", "dev")
        self.assertEqual([p.name for p in m.playlists()], ["Solarpunk", "Mando Flow"])
        m.hide_playlist("p2", "Mando Flow")
        self.assertEqual([p.name for p in m.playlists()], ["Solarpunk"])
        self.assertEqual(m.hidden_playlists(), {"p2": "Mando Flow"})
        self.assertTrue(posted[0].startswith("/emby/DisplayPreferences/lidio-ausgeblendet?userId=u&client=lidio"))
        m.hide_playlist("p2", "Mando Flow", hidden=False)
        self.assertEqual(len(m.playlists()), 2)


class EveryPageOpensTest(unittest.TestCase):
    """Michelle 12.11. (2d19e58 broke „Neu“ in the public version): every page of the sidebar opens, in both versions – headless
    (Broadway when there is one), with a test folder account, nothing of the user's."""

    def _run(self, private):
        import subprocess, tempfile, shutil
        if not shutil.which("gtk4-broadwayd"):
            self.skipTest("kein gtk4-broadwayd")
        tmp = tempfile.mkdtemp(prefix="lidio-seiten-")
        self.addCleanup(shutil.rmtree, tmp, True)
        run_dir = tempfile.mkdtemp(prefix="bw", dir="/tmp"); self.addCleanup(shutil.rmtree, run_dir, True)
        disp = ":" + str(40 + (os.getpid() % 40))
        bw = subprocess.Popen(["gtk4-broadwayd", disp], env={**os.environ, "XDG_RUNTIME_DIR": run_dir}, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(bw.kill)
        import time; time.sleep(0.8)
        music = os.path.join(tmp, "musik"); os.makedirs(music)
        code = (
            "import sys, os; sys.path.insert(0, '.')\n"
            "from lidio import accounts\n"
            "a = accounts.add('local', os.environ['MUSIK'], '', '', '', 'Testordner')\n"
            "from gi.repository import GLib, Gio\n"
            "from lidio.application import Application\n"
            "app = Application(); app.set_flags(app.get_flags() | Gio.ApplicationFlags.NON_UNIQUE)\n"
            "keys = ['start', 'new', 'playlists', 'mixtapes', 'web-lists', 'genres', 'downloaded', 'recent', 'albums', 'artists', 'tracks', 'favorites']\n"
            "def go(i=0):\n"
            "    w = app.window\n"
            "    if w is None or w.server is None: GLib.timeout_add(200, go, i); return False\n"
            "    if i == len(keys): app.activate_action('settings', None); print('EINSTELLUNGEN', flush=True); GLib.timeout_add(300, go, i + 1); return False\n"
            "    if i > len(keys): print('ALLE', flush=True); app.quit(); return False\n"
            "    w.show_page(keys[i]); print('SEITE', keys[i], flush=True); GLib.timeout_add(150, go, i + 1); return False\n"
            "GLib.timeout_add(500, go)\n"
            "GLib.timeout_add(30000, lambda: (print('ZEIT', flush=True), app.quit()))\n"
            "app.run([])\n")
        env = {k: v for k, v in os.environ.items() if k not in ("DISPLAY", "WAYLAND_DISPLAY", "LIDIO_PRIVAT")}
        env.update(XDG_RUNTIME_DIR=run_dir, GDK_BACKEND="broadway", BROADWAY_DISPLAY=disp, XDG_CONFIG_HOME=os.path.join(tmp, "cfg"),
                   XDG_CACHE_HOME=os.path.join(tmp, "cache"), XDG_DATA_HOME=os.path.join(tmp, "data"), MUSIK=music,
                   GSETTINGS_BACKEND="memory", NO_AT_BRIDGE="1", LIDIO_TESTSCHLUESSEL="1")      # never the user's keyring
        if private:
            env["LIDIO_PRIVAT"] = "1"
        r = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, timeout=60, env=env,
                           cwd=os.path.join(os.path.dirname(__file__), ".."))
        self.assertIn("ALLE", r.stdout, r.stdout[-500:] + r.stderr[-1500:])
        self.assertNotIn("Traceback", r.stderr, r.stderr[-1500:])

    def test_public(self):
        self._run(False)


class HeardHistoryTest(unittest.TestCase):
    """Olaf 12.11. („Zuletzt gehört“ stimmt nicht – on Ubuntu there was none): every title as it starts, last on top, once, per account."""

    def test_order_once_and_per_account(self):
        import tempfile
        from unittest import mock
        with tempfile.TemporaryDirectory() as d, mock.patch.dict(os.environ, {"XDG_DATA_HOME": d}):
            from lidio import history
            for i in ("a", "b", "c", "a"):
                history.note("otto", Track(i, "Titel " + i, "X"))
            web = Track("https://music.youtube.com/watch?v=1", "Netz", "Y"); web.source = "music"
            history.note("otto", web); history.note("erika", Track("z", "Z", "Z"))
            got = history.tracks("otto")
            self.assertEqual([t.id for t in got], ["https://music.youtube.com/watch?v=1", "a", "c", "b"])
            self.assertTrue(history.from_net(got[0])); self.assertEqual(got[0].source, "music")
            self.assertEqual([t.id for t in history.tracks("erika")], ["z"])
            history.clear("otto"); self.assertEqual(history.tracks("otto"), [])

    def test_one_queue_from_both_places(self):
        """Michelle 12.11.: one list – each title plays from where it is."""
        from lidio import history

        class Own:
            def stream_url(self, t): return "own:" + t.id
            def cover_url(self, c, size=300): return "owncover:" + c

        class Web:
            _urls = {}
            def stream_url(self, t): return "web:" + t.id
            def resolve(self, t): return "web:" + t.id
        m = history.Mixed(Own(), Web())
        net = Track("https://music.youtube.com/watch?v=1", "N", "X", cover_id="https://i.ytimg.com/x.jpg")
        mine = Track("42", "M", "Y", cover_id="c42")
        self.assertEqual((m.stream_url(net), m.stream_url(mine)), ("web:" + net.id, "own:42"))
        self.assertTrue(m.is_web(net)); self.assertFalse(m.is_web(mine))
        self.assertEqual((m.cover_url(net.cover_id), m.cover_url("c42")), ("https://i.ytimg.com/x.jpg", "owncover:c42"))


class SharedSeenTest(unittest.TestCase):
    """Card c3186684 (Michelle 12.11.): the list learns every playlist's sharing by itself, slowly, and keeps it a day."""

    def test_learns_once_and_keeps(self):
        import tempfile, threading
        from unittest import mock
        from lidio.servers import Playlist, Sharing, ShareUser
        with tempfile.TemporaryDirectory() as d, mock.patch.dict(os.environ, {"XDG_CACHE_HOME": d}):
            from lidio import shared_seen
            from lidio.window import shared_line
            asked, done = [], threading.Event()

            class S:
                def sharing(self, pid):
                    asked.append(pid)
                    return Sharing([ShareUser("a", "erikamusik", "read" if pid == "q1" else "none")], False, True)
            told = []
            lists = [Playlist("q1", "City Pop", 3), Playlist("q2", "Nur meins", 2)]
            shared_seen.learn(S(), "otto", lists, shared_line, lambda pid, line: (told.append((pid, line)), len(told) == 2 and done.set()), pause=0)
            self.assertTrue(done.wait(5))
            self.assertEqual(shared_seen.get("otto", "q1"), "Geteilt mit erikamusik")
            self.assertIsNone(shared_seen.get("otto", "q2"))
            shared_seen.learn(S(), "otto", lists, shared_line, lambda *_a: None, pause=0)
            import time; time.sleep(0.3)
            self.assertEqual(asked, ["q1", "q2"])        # fresh for a day: not asked again


class ServerAwayTest(unittest.TestCase):
    """Michelle 12.11. (like Android): LiDio knows whether the server answers – away, it plays on from the net and says when it is back."""

    def test_answers(self):
        import http.server, threading
        from lidio import accounts

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                self.send_response(404); self.end_headers()
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.shutdown)
        self.assertTrue(accounts.answers({"kind": "emby", "address": f"127.0.0.1:{srv.server_port}"}))
        self.assertFalse(accounts.answers({"kind": "emby", "address": "127.0.0.1:9", "external": ""}))
        self.assertTrue(accounts.answers({"kind": "local", "address": "/x"}))

    def test_a_hanging_emby_is_away(self):
        """Michelle 12.11.: Emby starting anew answers 503 – away for the music, too."""
        import http.server, threading
        from lidio import accounts

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                self.send_response(503); self.end_headers()
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.shutdown)
        self.assertFalse(accounts.answers({"kind": "emby", "address": f"127.0.0.1:{srv.server_port}", "external": ""}))


class KeepHeardTest(unittest.TestCase):
    """Michelle 12.11. (gap 3, like Android): how much is kept, how long, what is in use, and the heard copies go on request."""

    def test_usage_clear_and_tidy(self):
        import tempfile, time
        from unittest import mock
        from lidio import offline as O
        with tempfile.TemporaryDirectory() as d, mock.patch.object(O, "ROOT", d):
            off = O.Offline(); off.use({"id": "otto"}, None)
            os.makedirs(off.folder, exist_ok=True)
            now = time.time()
            for tid, heard, age in (("a", False, 0), ("b", True, 0), ("c", False, 40), ("lieb", False, 40)):
                open(os.path.join(off.folder, tid + ".m4a"), "wb").write(b"x" * 1000)
                off.index[tid] = {"file": tid + ".m4a", "size": 1000, "track": {"id": tid, "title": tid, "artist": "X"}, "at": now - age * 86400}
                if heard:
                    off.index[tid]["heard"] = True
            self.assertEqual(off.usage(), (3000, 1000))
            off.clear_heard()
            self.assertEqual(sorted(off.index), ["a", "c", "lieb"])
            off.heard_now(Track("c", "c", "X"))                       # heard today: stays
            self.assertEqual(off.tidy(30, {"lieb"}), 0)
            off.index["c"]["played"] = now - 40 * 86400
            self.assertEqual(off.tidy(30, {"lieb"}), 1)               # not heard for 40 days → only on the server; the favourite stays
            self.assertEqual(sorted(off.index), ["a", "lieb"])
            self.assertEqual(off.tidy(0, set()), 0)                   # „Immer“


class QualityTest(unittest.TestCase):
    """Michelle 12.11. (gap 4, like Android): the chosen audio quality goes into the stream address; 0 is the original file."""

    def test_bitrate_in_the_address(self):
        from lidio import servers
        m = MediaBrowser("emby", "x:8096", "u", "tok", "dev"); t = Track("7", "T", "A")
        self.addCleanup(lambda: servers.MAX_KBIT.__setitem__(0, 0))
        servers.MAX_KBIT[0] = 0; self.assertIn("MaxStreamingBitrate=140000000", m.stream_url(t))
        servers.MAX_KBIT[0] = 192; self.assertIn("MaxStreamingBitrate=192000", m.stream_url(t))
        n = Subsonic("x:4533", "u", "p")
        self.assertIn("maxBitRate=192", n.stream_url(t)); self.assertIn("format=mp3", n.stream_url(t))


class MeteredTest(unittest.TestCase):
    """Michelle 12.11. (gaps 60/62, like Android's WLAN / mobile): on a metered connection loading waits until it is free."""

    def test_loading_waits_on_metered(self):
        from unittest import mock
        from lidio.offline import Offline
        off = Offline.__new__(Offline)
        import threading, collections
        off._stop = threading.Event(); off._lock = threading.Lock(); off.waiting = collections.OrderedDict(); off.live = {}
        off.only_unmetered = True
        fetched = []
        off._fetch = lambda t: fetched.append(t.id)
        off._changed_idle = lambda: False
        off.waiting["a"] = Track("a", "T", "A")
        state = {"metered": True}
        with mock.patch.object(Offline, "metered", staticmethod(lambda: state["metered"])), mock.patch("time.sleep", lambda s: state.update(metered=False)):
            off._work()
        self.assertEqual(fetched, ["a"])


class PutBackTest(unittest.TestCase):
    """Michelle 12.11. (gap 5, like Android): a title taken out of a playlist comes back at its place with „Widerrufen“."""

    def test_back_at_its_place(self):
        import http.server, json, threading
        seen = []

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, obj):
                b = json.dumps(obj).encode(); self.send_response(200); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

            def do_GET(self):
                if "/Playlists/p1/Items" in self.path:
                    return self._send({"Items": [{"Id": "a", "Name": "A", "PlaylistItemId": "e1", "Type": "Audio"},
                                                 {"Id": "c", "Name": "C", "PlaylistItemId": "e3", "Type": "Audio"},
                                                 {"Id": "b", "Name": "B", "PlaylistItemId": "e9", "Type": "Audio"}]})
                return self._send({"Id": "p1", "Name": "Liste", "Items": []})

            def do_POST(self):
                seen.append(self.path.split("?")[0]); self._send({})
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.shutdown)
        m = MediaBrowser("emby", f"127.0.0.1:{srv.server_port}", "u", "tok", "dev")
        m.put_back("p1", [(1, Track("b", "B", "X"))])
        self.assertEqual(seen, ["/emby/Playlists/p1/Items", "/emby/Playlists/p1/Items/e9/Move/1"])


class LaderNoteTest(unittest.TestCase):
    """Michelle 12.11. (f5344b63): the Lader's German reasons in the app's language; yt-dlp's own words after „Laden ging nicht:“ stay."""

    def test_english(self):
        import subprocess
        code = ("import sys; sys.path.insert(0, '.'); from lidio.privat import lader_note; "
                "print(lader_note('Laden dauerte über 10 Minuten – abgebrochen.')); print(lader_note('Laden ging nicht: HTTP Error 403')); "
                "print(lader_note('Laden ging nicht: yt-dlp hat keine Datei geliefert und keinen Grund genannt.')); print(lader_note('irgendwas'))")
        out = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, cwd=os.path.join(os.path.dirname(__file__), ".."),
                             env={**os.environ, "LANGUAGE": "en", "LANG": "en_US.UTF-8", "LC_ALL": "en_US.UTF-8"}).stdout.splitlines()
        self.assertEqual(out, ["Downloading took over 10 minutes – stopped.", "Download failed: HTTP Error 403",
                               "Download failed: yt-dlp delivered no file and gave no reason.", "irgendwas"])


class RecentByTitlesTest(unittest.TestCase):
    """Olaf 12.11. (card 3c35d35b, „lickety jams … seit wochen nicht gehört“): Emby keeps no play state for albums – „Zuletzt
    gespielt“ comes from the titles played last, each album once, in that order."""

    def test_albums_of_the_titles_played_last(self):
        import http.server, json, threading, urllib.parse
        asked = []

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, obj):
                b = json.dumps(obj).encode(); self.send_response(200); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

            def do_GET(self):
                if urllib.parse.urlparse(self.path).path.endswith("/Views"):     # card b9812a3d: the music library is asked first
                    return self._send({"Items": []})
                q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
                asked.append(q)
                if q.get("IncludeItemTypes") == ["Audio"]:
                    return self._send({"Items": [{"Id": "t1", "AlbumId": "B"}, {"Id": "t2", "AlbumId": "B"}, {"Id": "t3", "AlbumId": "A"}, {"Id": "t4", "AlbumId": "C"}]})
                ids = q.get("Ids", [""])[0].split(",")
                return self._send({"Items": [{"Id": i, "Name": "Album " + i, "Type": "MusicAlbum"} for i in reversed(ids)]})
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.shutdown)
        m = MediaBrowser("emby", f"127.0.0.1:{srv.server_port}", "u", "tok", "dev")
        self.assertEqual([a.id for a in m.albums("recent", 2)], ["B", "A"])
        self.assertEqual(asked[0]["SortBy"], ["DatePlayed"]); self.assertEqual(asked[0]["Filters"], ["IsPlayed"])
        self.assertEqual([a.id for a in m.albums("frequent", 5)], ["B", "A", "C"])

class AlbumGapsTest(unittest.TestCase):
    """Card d46a54bc (Olaf 12.11.: „ubuntu soll mir genau wie android die möglichkeit geben das album zu vervollständigen“): the
    album at YouTube Music – the titles the server lacks with their place, the server's titles in the album's order."""

    def test_missing_titles_at_their_place(self):
        from unittest import mock
        from lidio import privat as P
        from lidio.servers import Album
        web = [Track("w1", "Intro", "Band"), Track("w2", "Zwei", "Band"), Track("w3", "Drei (Remastered)", "Band"), Track("w4", "Vier", "Band")]
        own = [Track("a", "Vier", "Band"), Track("b", "Drei", "Band")]
        album = Album("X", "Das Album", "Band")
        with mock.patch.object(P, "album_search", return_value=[P.WebItem("MPREb_x", "Das Album", "Band", kind="album")]), \
             mock.patch.object(P, "web_list", return_value=("Das Album", "Band", web)):
            missing, order, total = P.album_gaps(album, own)
        self.assertEqual(missing, ["1 · Band – Intro", "2 · Band – Zwei"])
        self.assertEqual(total, 4)
        self.assertEqual([t.title for t in P.album_sorted(own, order)], ["Drei", "Vier"])
        self.assertIs(P.Hits.known("1 · Band – Intro"), web[0])

    def test_titles_without_number_get_theirs(self):
        from unittest import mock
        from lidio import privat as P
        sent = []
        own = [Track("e1", "Drei (Live)", "Band"), Track("e2", "Vier", "Band", number=4), Track("e3", "Fremd", "Band")]
        with mock.patch.object(P, "lader_kind", return_value="emby"), \
             mock.patch.object(P, "_lader", side_effect=lambda a, path, data=None, **k: sent.append((path, data)) or {"ok": True}):
            self.assertEqual(P.number_titles({}, own, {"drei": 3, "vier": 4}), 1)
            self.assertEqual(P.number_titles({}, own, {"drei": 3, "vier": 4}), 0)      # once per run
        self.assertEqual(sent[0][0], "/nummern")
        import json
        self.assertEqual(json.loads(sent[0][1])["items"], [{"id": "e1", "track": 3}])

    def test_another_album_is_not_taken(self):
        from unittest import mock
        from lidio import privat as P
        from lidio.servers import Album
        with mock.patch.object(P, "album_search", return_value=[P.WebItem("MPREb_y", "Ganz anders", "Fremde", kind="album")]), \
             mock.patch.object(P, "web_list") as wl:
            self.assertEqual(P.album_gaps(Album("Y", "Mein Album", "Band"), []), ([], {}, 0))
        wl.assert_not_called()


class MoveInPlaylistTest(unittest.TestCase):
    """Michelle 12.11. (gap 22, like Android's „Bearbeiten“): a title dragged to another place – Emby's Move with its entry id."""

    def test_move_uses_the_entry(self):
        import http.server, threading
        asked = []

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_POST(self):
                asked.append(self.path); self.send_response(204); self.end_headers()
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.shutdown)
        m = MediaBrowser("emby", f"127.0.0.1:{srv.server_port}", "u", "tok", "dev")
        t = Track("a", "Eins", "Band"); t.entry_id = "E7"
        m.move_in_playlist("P1", t, 3)
        self.assertTrue(asked[0].endswith("/Playlists/P1/Items/E7/Move/3"), asked)
        with self.assertRaises(Exception):
            m.move_in_playlist("P1", Track("b", "Zwei", "Band"), 0)


class AlbumDuplicatesTest(unittest.TestCase):
    """Michelle 12.11. (gap 3): the same album twice on Start shows once – the fuller one, at the first one's place."""

    def test_once(self):
        from lidio.importing import albums_without_duplicates
        from lidio.servers import Album
        a = [Album("1", "Platte", "Band", track_count=3), Album("2", "Andere", "Band"), Album("3", "Platte ", "band", track_count=12)]
        self.assertEqual([x.id for x in albums_without_duplicates(a)], ["3", "2"])


if __name__ == "__main__":   # at the end – in the middle it ran only the classes above it (6 of 16)
    unittest.main()
