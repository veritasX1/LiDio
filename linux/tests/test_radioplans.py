"""Card 37c2cccc (R2): plans count their starts like the Pi's liveradio.py and Android's RadioPlans.kt; plans here begin on time."""
import datetime as dt
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import radioplans as P  # noqa: E402


class FakeRecorder:
    def __init__(self):
        self.started = []

    def start(self, *a, **k):
        self.started.append((a, k))


class PlansTest(unittest.TestCase):
    def test_starts(self):
        mo = dt.datetime(2026, 12, 14).timestamp()
        p = {"start": "06:00", "dauer": 60, "tage": [0, 1, 2, 3, 4], "bis": {"art": "nie"}}
        self.assertEqual(5, len(P.starts(p, mo, mo + 7 * 86400)))
        self.assertEqual(2, len(P.starts(dict(p, bis={"art": "anzahl", "wert": 3}, erledigt=1), mo, mo + 7 * 86400)))
        self.assertEqual(2, len(P.starts(dict(p, bis={"art": "datum", "wert": "2026-12-15"}), mo, mo + 7 * 86400)))
        self.assertEqual(1, len(P.starts({"start": "20:00", "dauer": 30, "tage": [], "datum": "2026-12-16"}, mo, mo + 7 * 86400)))
        self.assertIsNone(P.next_start(dict(p, pausiert=True)))
        self.assertIn("werktags", P.rhythm(p)); self.assertIn("06:00", P.rhythm(p))

    def test_local_plans_begin_once_and_catch_up(self):
        rec = FakeRecorder()
        lp = P.LocalPlans(rec, Path(tempfile.mkdtemp()) / "plaene.json")
        running_since = dt.datetime.now() - dt.timedelta(minutes=10)
        tomorrow = (dt.date.today() + dt.timedelta(days=1)).isoformat()
        self.assertEqual(0, lp.save({"sender": "Testwelle", "url": "http://127.0.0.1:9/x", "sendung": "Forum",
                                     "start": running_since.strftime("%H:%M"), "dauer": 60, "tage": list(range(7)), "behalten": 3}))
        self.assertEqual(0, lp.save({"sender": "Zwei", "url": "http://127.0.0.1:9/y", "start": "10:00", "dauer": 60, "tage": [], "datum": tomorrow}))
        self.assertEqual(1, lp.save({"sender": "Drei", "url": "http://127.0.0.1:9/z", "start": "10:30", "dauer": 60, "tage": [], "datum": tomorrow}))
        begun = lp.check()
        self.assertEqual(1, len(begun)); self.assertEqual([], lp.check())          # once only
        args, kw = rec.started[0]
        self.assertEqual("Forum", kw["show"]); self.assertEqual(3, kw["keep"]); self.assertGreater(kw["ends_at"], time.time())
        again = P.LocalPlans(rec, lp.path)
        self.assertEqual(3, len(again.plans())); self.assertEqual([], again.check())   # kept across starts, not begun twice
        again.delete(again.plans()[0]["id"]); self.assertEqual(2, len(again.plans()))


if __name__ == "__main__":
    unittest.main()
