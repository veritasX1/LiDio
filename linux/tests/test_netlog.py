"""Card 567ef35c: the "LiDioNetz" lines tell no title (Michelle: the id shows what someone listens to)."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import netlog  # noqa: E402


class NetLogTest(unittest.TestCase):
    def test_release_line_tells_nothing(self):
        line = netlog.line("aufloesen", "dQw4w9WgXcQ", False, quelle="ytdlp", ms=1234)
        self.assertNotIn("dQw4w9WgXcQ", line)
        self.assertNotIn("id=", line)
        self.assertRegex(line, r"^aufloesen n=\d+ quelle=ytdlp ms=1234$")

    def test_same_title_same_number(self):
        self.assertEqual(netlog.number("a1"), netlog.number("a1"))
        self.assertNotEqual(netlog.number("a1"), netlog.number("b2"))
        self.assertIn(" id=a1", netlog.line("tippen", "a1", True, t=0))

    def test_reasons(self):
        try:
            try:
                raise OSError("ERROR: [youtube] x: Sign in to confirm you're not a bot")
            except OSError as e:
                raise RuntimeError("„x“ lässt sich nicht abspielen.") from e
        except RuntimeError as e:
            self.assertEqual("signin", netlog.reason(e))
        self.assertEqual("timeout", netlog.reason(Exception("yt-dlp antwortet nicht.")))
        self.assertEqual("offline", netlog.reason(Exception("Unable to resolve host")))
        self.assertEqual("unavailable", netlog.reason(Exception("Video unavailable")))
        # Michelle 12.11.: SoundCloud's block is no lost network, though yt-dlp says „Unable to download“.
        self.assertEqual("blocked", netlog.reason(Exception("ERROR: [soundcloud:tracks] 1: Unable to download JSON metadata: HTTP Error 429: Too Many Requests")))


class BlockTest(unittest.TestCase):
    def test_a_blocking_source_is_left_alone_for_a_while(self):
        # Michelle 12.11. (like Android): after SoundCloud's 429 the next titles must not ask again at once.
        from lidio import privat
        self.assertEqual("soundcloud.com", privat.host_of("https://m.soundcloud.com/artist/title"))
        host = "test-sperre.example"
        self.assertFalse(privat.blocked(host, now=1000))
        privat.block(host, now=1000)
        self.assertTrue(privat.blocked(host, now=1000 + privat.BLOCK_SECONDS - 1))
        self.assertFalse(privat.blocked(host, now=1000 + privat.BLOCK_SECONDS))
        self.assertEqual("blocked", netlog.reason(Exception("Quelle sperrt gerade (zu viele Anfragen): soundcloud.com")))
        self.assertEqual("refused", netlog.reason(Exception("ERROR: [soundcloud:tracks] 1: Unable to download JSON metadata: HTTP Error 401: Unauthorized")))
        # Michelle 12.11.: a title number with 429 in it is no block.
        self.assertEqual("offline", netlog.reason(Exception("ERROR: [soundcloud:tracks:1142950] x: Temporary failure in name resolution (keine verbindung)")))
        self.assertFalse(netlog.closes_source(Exception("ERROR: [soundcloud:tracks:1142950] x: Temporary failure in name resolution")))
        self.assertEqual("refused", netlog.reason(Exception("ERROR: [youtube] x: HTTP Error 403: Forbidden")))
        self.assertFalse(netlog.closes_source(Exception("ERROR: [youtube] x: HTTP Error 403: Forbidden")))


if __name__ == "__main__":
    unittest.main()
