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


if __name__ == "__main__":
    unittest.main()
