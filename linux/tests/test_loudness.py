"""Card cfbba4ad, point 14 („Lautstärke anpassen“): the loudness measured as BS.1770 says, and the gain changing exactly where
the next title begins – the second time a title plays."""
import math
import os
import struct
import sys
import tempfile
import unittest
import wave

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import loudness  # noqa: E402


def tone(path, dbfs, seconds, rate=48000):
    """997 Hz in both channels: −20 dBFS peak is −20 LUFS (the norm's own check)."""
    a = 10 ** (dbfs / 20)
    with wave.open(path, "wb") as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(rate)
        frames = bytearray()
        for i in range(int(seconds * rate)):
            v = int(a * math.sin(2 * math.pi * 997 * i / rate) * 32767)
            frames += struct.pack("<hh", v, v)
        w.writeframes(bytes(frames))


class MeterTest(unittest.TestCase):
    def test_k_weighting_at_997_hz(self):
        import cmath
        (b1, a1), (b2, a2) = loudness.k_weighting(48000)
        z = cmath.exp(-1j * 2 * math.pi * 997 / 48000)
        h = lambda b, a: (b[0] + b[1] * z + b[2] * z * z) / (a[0] + a[1] * z + a[2] * z * z)
        self.assertAlmostEqual(20 * math.log10(abs(h(b1, a1) * h(b2, a2))), 0.69, places=1)

    def test_gates(self):
        m = loudness.Meter()
        loud = 10 ** ((-20 + 0.691) / 10)
        for _ in range(300):
            m.add(loud)
        for _ in range(300):
            m.add(1e-9)                  # silence below −70 LUFS does not count
        self.assertAlmostEqual(m.integrated(), -20.0, places=1)
        self.assertTrue(29.6 <= m.seconds <= 30.1, m.seconds)   # the blocks reaching into the silence still count

    def test_a_loud_part_after_a_quiet_beginning_is_not_boosted(self):
        m = loudness.Meter()
        quiet, loud = 10 ** ((-30 + 0.691) / 10), 10 ** ((-10 + 0.691) / 10)
        for _ in range(120):
            m.add(quiet)
        self.assertEqual(loudness.first_hearing_db(m), loudness.MAX_UP_DB)
        for _ in range(4):
            m.add(loud)
        self.assertLessEqual(loudness.first_hearing_db(m), -1.0)  # its first 400 ms block: −14 + 3 − (−10), no boost any more

    def test_target(self):
        self.assertEqual(loudness.sound_check_db(-8), -6)
        self.assertEqual(loudness.sound_check_db(-30), loudness.MAX_UP_DB)
        self.assertEqual(loudness.sound_check_db(float("nan")), 0)

    def test_store_keeps_the_longer_hearing(self):
        with tempfile.TemporaryDirectory() as d:
            s = loudness.Store(os.path.join(d, "l.json"))
            s.measured("a", -10.0, 200); s.measured("a", -20.0, 30)
            self.assertEqual(s.get("a"), -10.0)
            s.save()
            self.assertEqual(loudness.Store(os.path.join(d, "l.json")).get("a"), -10.0)


class PlayerTest(unittest.TestCase):
    """Two titles gapless through the real playbin (into a fakesink, as fast as it goes)."""

    def run_twice(self, d):
        import gi
        gi.require_version("Gst", "1.0")
        from gi.repository import Gst, GLib
        Gst.init(None)
        from lidio import player as P

        class T:
            def __init__(self, i): self.id = i

        class Server:
            kind = "local"
            def played(self, _t): pass

        results = []
        for _ in range(2):
            p = P.Player()
            p.server = Server()
            fake = Gst.ElementFactory.make("fakesink"); fake.set_property("sync", False)
            p.playbin.set_property("audio-sink", fake)
            p.sc_sink.set_property("sync", False)                  # as fast as it goes – both sinks unclocked
            a, b = T("laut"), T("leise")
            p.uri = lambda t: GLib.filename_to_uri(os.path.join(d, t.id + ".wav"))
            p.queue, p.order, p.index = [a, b], [0, 1], 0
            gains = []
            apply = p._sc_apply
            p._sc_apply = lambda db: (gains.append((p._sc_now, round(db, 2))), apply(db))
            p.set_sound_check(True)
            p._sc_queue(a, fresh=True)
            p.playbin.set_property("uri", p.uri(a)); p.playbin.set_state(Gst.State.PLAYING)
            loop = GLib.MainLoop()
            p.playbin.get_bus().connect("message::eos", lambda *_: GLib.timeout_add(200, loop.quit))
            GLib.timeout_add_seconds(60, loop.quit)
            loop.run()
            p.playbin.set_state(Gst.State.NULL)
            results.append((gains, dict(p.loud.titles)))
        return results

    def test_measured_then_right_from_the_start(self):
        with tempfile.TemporaryDirectory() as d:
            os.environ["XDG_DATA_HOME"] = d
            tone(os.path.join(d, "laut.wav"), -8, 22); tone(os.path.join(d, "leise.wav"), -30, 22)
            (first, stored), (second, _) = self.run_twice(d)
        self.assertAlmostEqual(stored["local:laut"][0], -8.0, places=1)
        self.assertAlmostEqual(stored["local:leise"][0], -30.0, places=1)
        # The first time: from 0 dB slowly towards the target. The second: the target at once, exactly at the title's first sample.
        laut = [db for k, db in first if k == "local:laut"]
        self.assertEqual((laut[0], laut[-1]), (0.0, -6.0))
        leise = [db for k, db in first if k == "local:leise"]
        self.assertTrue(all(b - a <= 0.051 for a, b in zip(leise, leise[1:])), "up at most 0.5 dB a second")
        self.assertEqual([g for g in second if g[0] is not None][-2:], [("local:laut", -6.0), ("local:leise", 6.0)])


if __name__ == "__main__":
    unittest.main()
