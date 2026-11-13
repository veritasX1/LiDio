"""Card cfbba4ad, point 8 („Überblenden“): which changes of title blend, and a real blend through two playbins in real time."""
import math
import os
import struct
import sys
import tempfile
import unittest
import wave

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio import crossfade  # noqa: E402
from lidio.servers import Track  # noqa: E402


def t(album, number, disc=None, i="x"):
    return Track(id=i, title="T", artist="A", album="Al", album_id=album, number=number, disc=disc)


class FollowsTest(unittest.TestCase):
    def test_the_next_title_of_the_album_stays_gapless(self):
        self.assertTrue(crossfade.follows(t("a", 3), t("a", 4)))
        self.assertTrue(crossfade.follows(t("a", 12, 1), t("a", 1, 2)))

    def test_everything_else_blends(self):
        self.assertFalse(crossfade.follows(t("a", 3), t("a", 5)))
        self.assertFalse(crossfade.follows(t("a", 4), t("a", 3)))
        self.assertFalse(crossfade.follows(t("a", 3), t("b", 4)))
        self.assertFalse(crossfade.follows(t(None, 3), t(None, 4)))
        self.assertFalse(crossfade.follows(t("a", None), t("a", 1)))


def tone(path, hz, seconds, rate=44100):
    with wave.open(path, "wb") as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(rate)
        frames = bytearray()
        for i in range(int(seconds * rate)):
            v = int(0.2 * math.sin(2 * math.pi * hz * i / rate) * 32767)
            frames += struct.pack("<hh", v, v)
        w.writeframes(bytes(frames))


class BlendTest(unittest.TestCase):
    def test_a_real_blend(self):
        import gi
        gi.require_version("Gst", "1.0")
        from gi.repository import Gst, GLib
        Gst.init(None)
        from lidio import player as P

        with tempfile.TemporaryDirectory() as d:
            class Server:
                kind = "local"
                def played(self, _t): pass
                def stream_url(self, tr): return GLib.filename_to_uri(os.path.join(d, tr.id + ".wav"))

            os.environ["XDG_DATA_HOME"] = d
            tone(os.path.join(d, "a.wav"), 440, 12); tone(os.path.join(d, "b.wav"), 997, 12)
            p = P.Player()
            p.server = Server()
            def realtime():                                             # a fakesink at the clock's pace, like a sound card
                f = Gst.ElementFactory.make("fakesink"); f.set_property("sync", True); return f
            p.playbin.set_property("audio-sink", realtime())
            p.blend_sink = realtime
            a, b = Track(id="a", title="A", artist="X", album_id="1", number=1), Track(id="b", title="B", artist="Y", album_id="2", number=1)
            p.play(p.server, [a, b])
            p.blender.set(True, 2)
            phases, seen = [], {}
            loop = GLib.MainLoop()

            def watch():
                bl = p.blender
                if not phases or phases[-1] != bl.phase:
                    phases.append(bl.phase)
                    seen[bl.phase] = (p.index, round(p.position(), 2), round(bl.other.position(), 2) if bl.other else None)
                if len(phases) > 1 and bl.phase == crossfade.IDLE:
                    GLib.timeout_add(500, loop.quit); return False
                return True
            GLib.timeout_add(20, watch)
            GLib.timeout_add_seconds(30, loop.quit)
            loop.run()
            pos, idx, fade = p.position(), p.index, p.fade_gain.get_property("volume")
            other_state = p.blender.other.playbin.get_state(0)[1] if p.blender.other else None
            p.playbin.set_state(Gst.State.NULL)
        print("\nBlende:", {k: v for k, v in seen.items()}, "Ende: Titel", idx, "bei", round(pos, 2), "s", file=sys.stderr)
        self.assertEqual(phases, [crossfade.IDLE, crossfade.READY, crossfade.FADING, crossfade.HANDING, crossfade.IDLE], seen)
        self.assertEqual(seen[crossfade.FADING][0], 0)                  # the blend begins in the first title …
        self.assertGreater(seen[crossfade.FADING][1], 9.5)               # … 2 s before its end
        self.assertEqual(idx, 1)
        self.assertGreater(pos, 2.0)                                     # the main player went on from where the second one was
        self.assertEqual(fade, 1.0)
        self.assertEqual(other_state, Gst.State.NULL)


if __name__ == "__main__":
    unittest.main()
