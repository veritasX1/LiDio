"""Card fa7c0a73: bookmarks in audio books – the same format as Android, kept on the server, synced after being away."""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio.bookmarks import Bookmark, Bookmarks, decode_list, encode_list, clock  # noqa: E402


class FakeServer:
    """As Emby's DisplayPreferences „lidio-lesezeichen“: {title id: JSON list}."""
    def __init__(self):
        self.kept, self.reachable = {}, True

    def bookmarks(self):
        return dict(self.kept) if self.reachable else None

    def save_bookmarks(self, all_marks):
        if not self.reachable:
            return False
        self.kept = dict(all_marks)
        return True


class BookmarksTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.server = FakeServer()
        self.later = []
        # Nothing runs by itself: the test says when (sync) – like the paused looper on Android.
        self.b = Bookmarks(os.path.join(self.dir.name, "l.json"), run=lambda f: self.later.append(f), later=lambda f: f())

    def tearDown(self):
        self.dir.cleanup()

    def test_same_format_as_android(self):
        # What Android's Bookmarks.encodeList writes.
        text = '[{"track":"lang","at":1860000,"note":"Der Brief","made":5}]'
        self.assertEqual([Bookmark("lang", 1860000, "Der Brief", 5)], decode_list(text))
        self.assertEqual(decode_list(text), decode_list(encode_list(decode_list(text))))
        self.assertEqual("31:00", clock(1860000)); self.assertEqual("1:23:45", clock(5025000))

    def test_away_then_back(self):
        other = Bookmark("lang", 60000, "vom Handy", 1)
        self.server.kept["lang"] = encode_list([other])
        self.assertTrue(self.b.sync("test", self.server))
        self.assertEqual([other], self.b.of("test", ["lang"]))
        self.server.reachable = False
        mine = self.b.add("test", self.server, "lang", 1234000)
        self.assertFalse(self.b.sync("test", self.server))
        self.assertEqual(1, len(decode_list(self.server.kept["lang"])))       # not there yet
        self.server.reachable = True
        self.b.remove("test", self.server, other)                             # removed here: stays removed
        self.assertTrue(self.b.sync("test", self.server))
        self.assertEqual([mine], decode_list(self.server.kept["lang"]))
        # Kept on this computer – a new start knows them.
        again = Bookmarks(self.b.path, run=lambda f: None, later=lambda f: f())
        self.assertEqual([mine], again.of("test", ["lang"]))

    def test_note_here_wins(self):
        b = self.b.add("test", self.server, "lang", 5000)
        self.b.sync("test", self.server)
        self.server.kept["lang"] = encode_list([b.__class__(b.track, b.at, "vom Handy", b.made)])
        self.b.set_note("test", self.server, b, "  von hier ")
        self.b.sync("test", self.server)
        self.assertEqual("von hier", decode_list(self.server.kept["lang"])[0].note)

    def test_a_change_during_sync_is_not_lost(self):
        """The race the Android test found: a sync that read before a change must not mark that change as sent."""
        first = self.b.add("test", self.server, "lang", 1000)
        real = self.server.save_bookmarks

        def save_and_change_meanwhile(all_marks):
            ok = real(all_marks)
            self.b.add("test", None, "lang", 2000)       # a click while the first sync is on its way
            return ok
        self.server.save_bookmarks = save_and_change_meanwhile
        self.b.sync("test", self.server)
        self.server.save_bookmarks = real
        self.assertTrue(self.b._acc("test")["d"])        # still to send
        self.b.sync("test", self.server)
        self.assertEqual([1000, 2000], [x.at for x in decode_list(self.server.kept["lang"])])
        self.assertIn(first, decode_list(self.server.kept["lang"]))

    def test_without_server_support(self):
        self.b.add("test", None, "x", 1)
        self.assertFalse(self.b.sync("test", object()))
        self.assertEqual(1, len(self.b.of("test", ["x"])))

    def test_emby_display_preferences(self):
        """The record Android writes: DisplayPreferences „lidio-lesezeichen“, client „lidio“, per user."""
        from unittest import mock
        from lidio import servers
        mb = servers.MediaBrowser("emby", "http://test", "u1", "token", "dev")
        with mock.patch.object(servers, "_request", return_value={"Id": "lidio-lesezeichen", "CustomPrefs": {"lang": "[]"}}) as r:
            self.assertEqual({"lang": "[]"}, mb.bookmarks())
        self.assertIn("/emby/DisplayPreferences/lidio-lesezeichen?", r.call_args[0][0])
        self.assertIn("userId=u1", r.call_args[0][0]); self.assertIn("client=lidio", r.call_args[0][0])
        with mock.patch.object(servers, "_request", return_value=b"") as r:
            self.assertTrue(mb.save_bookmarks({"lang": "[]"}))
        body = r.call_args[0][2]
        self.assertEqual({"Id": "lidio-lesezeichen", "Client": "lidio", "SortOrder": "Ascending", "CustomPrefs": {"lang": "[]"}}, body)
        with mock.patch.object(servers, "_request", side_effect=servers.ServerError("weg")):
            self.assertIsNone(mb.bookmarks()); self.assertFalse(mb.save_bookmarks({}))

    def test_accounts_apart(self):
        self.b.add("a", None, "x", 1)
        self.assertEqual([], self.b.of("b", ["x"]))


if __name__ == "__main__":
    unittest.main()
