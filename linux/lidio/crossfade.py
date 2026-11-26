"""Card cfbba4ad, point 8 (Apple Music „Überblenden“, 1–12 s): the end of one title and the beginning of the next sound together –
as in the Android app (Crossfade.kt).

One playbin cannot overlap two titles, so a second, hidden Player (the same filters: equalizer, bass, boost, „Lautstärke
anpassen“) plays the next title's beginning. The main player plays its title to the end without a break and turns down; when its
next title starts (STREAM_START, gapless) it jumps to where the second one is and takes over with a short blend while the second
one still sounds – the jump is never heard.

Not blended: titles that follow each other on the same album (live albums, classical music – as in Apple's Musik), Wiederholen
„Titel“, another speed than 1×, titles shorter than twice the time plus 5 s."""
import math, sys, traceback
import gi
gi.require_version("Gst", "1.0")
from gi.repository import GLib, Gst  # noqa: E402

IDLE, READY, FADING, HANDING = range(4)


def follows(x, y):
    """Two titles of one album, the second straight after the first (same disc, next number, or the first of the next disc)."""
    if not x or not y or not x.album_id or x.album_id != y.album_id or x.number is None:
        return False
    dx, dy = x.disc or 1, y.disc or 1
    return (dy == dx and y.number == x.number + 1) or (dy == dx + 1 and y.number == 1)


class Blender:
    HAND_S = 0.25

    def __init__(self, main, make_player):
        self.main, self.make_player = main, make_player
        self.on, self.seconds = False, 6
        self.phase = IDLE
        self.other = None
        self.for_index = self.next_index = None
        self.skip_index = None
        self.fade_start = self.fade_length = self.hand_start = 0.0
        self.target = 0.0
        self._timer = None

    # ---------- settings ----------
    def set(self, on, seconds):
        self.on, self.seconds = bool(on), max(1, min(12, int(seconds)))
        if not self.on:
            self.cancel()
        self.wake()

    def wake(self):
        """Ticks only while the main player plays or a blend is under way."""
        if self._timer is None and (self.main.playing or self.phase != IDLE):
            self._timer = GLib.timeout_add(40 if self.phase != IDLE else 250, self._tick)

    def _tick(self):
        self._timer = None
        try:
            self.step()
        except Exception:                 # noqa: BLE001 – a blend never stops the music
            traceback.print_exc(file=sys.stderr)
            self.cancel()
        self.wake()
        return False

    # ---------- the steps ----------
    @staticmethod
    def now():
        return GLib.get_monotonic_time() / 1e6

    def _next_index(self):
        m = self.main
        if m.index + 1 < len(m.order):
            return m.index + 1
        return 0 if m.repeat == 1 and m.order else None      # REPEAT_ALL

    def remaining(self):
        m = self.main
        ok, dur = m.playbin.query_duration(Gst.Format.TIME)
        if not ok or dur <= 0:
            return None
        return dur / Gst.SECOND - m.position()

    def eligible(self):
        m = self.main
        if not self.on or not m.playing or m.repeat == 2 or m.rate != 1.0 or m.gapless_pending or getattr(m, "pause_at_end", False) or (hasattr(m, "spoken") and m.spoken()):   # 2: REPEAT_ONE
            return False
        nxt = self._next_index()
        if nxt is None or m.index == self.skip_index:
            return False
        ok, dur = m.playbin.query_duration(Gst.Format.TIME)
        if not ok or dur / Gst.SECOND < self.seconds * 2 + 5:
            return False
        return not follows(m.current, m.queue[m.order[nxt]])

    def step(self):
        m = self.main
        if self.phase == IDLE:
            if self.skip_index is not None and m.index != self.skip_index:
                self.skip_index = None                        # the next title may blend again
            if not self.eligible():
                return
            rem = self.remaining()
            if rem is not None and self.seconds + 0.3 < rem <= self.seconds + 5:
                self.prepare()
        elif self.phase == READY:
            if m.index != self.for_index or self._next_index() != self.next_index or not self.eligible():
                return self.give_up()
            rem = self.remaining()
            if rem is None or rem > self.seconds + 6:
                return self.cancel()                          # went back in the title: later again
            if rem <= self.seconds:
                self.other.playbin.set_state(Gst.State.PLAYING); self.other.playing = True
                self.fade_start, self.fade_length = self.now(), max(0.3, rem)
                self.phase = FADING
        elif self.phase == FADING:
            if not m.playing:
                return self.give_up()
            if m.index not in (self.for_index, self.next_index):
                return self.give_up()
            t = max(0.0, min(1.0, (self.now() - self.fade_start) / self.fade_length))
            m.fade_gain.set_property("volume", math.cos(t * math.pi / 2))      # equal power
            self.other.fade_gain.set_property("volume", math.sin(t * math.pi / 2))
        elif self.phase == HANDING:
            if not m.playing or m.index != self.next_index:
                return self.give_up()
            if m.position() < self.target + 0.05:
                return                                         # the main player is not there yet – the second one goes on
            if not self.hand_start:
                self.hand_start = self.now()
            t = max(0.0, min(1.0, (self.now() - self.hand_start) / self.HAND_S))
            m.fade_gain.set_property("volume", t); self.other.fade_gain.set_property("volume", 1.0 - t)
            if t >= 1.0:
                self.finish()

    def next_started(self):
        """The main player's next title began (STREAM_START): to where the second one is now."""
        if self.phase != FADING or self.other is None:
            return
        m = self.main
        m.fade_gain.set_property("volume", 0.0); self.other.fade_gain.set_property("volume", 1.0)
        self.target = self.other.position() + 0.08            # the seek takes a moment
        GLib.idle_add(lambda: (m.seek(self.target), False)[1])
        self.hand_start = 0.0
        self.phase = HANDING
        self.wake()

    def prepare(self):
        m = self.main
        nxt = self._next_index()
        t = m.queue[m.order[nxt]]
        if self.other is None:
            self.other = self.make_player()
        o = self.other
        o.server = m.server; o.offline = m.offline
        m.mirror(o)
        o.fade_gain.set_property("volume", 0.0)
        o._sc_queue(t, fresh=True)
        o.playbin.set_property("uri", m.uri(t))
        o.playbin.set_state(Gst.State.PAUSED)
        self.for_index, self.next_index = m.index, nxt
        self.phase = READY

    def give_up(self):
        """Paused or jumped elsewhere: the second player goes, the main one is full again – this title is not blended again."""
        self.skip_index = self.for_index
        self.cancel()

    def cancel(self):
        if self.other is not None:
            self.other.playbin.set_state(Gst.State.NULL); self.other.playing = False
        self.main.fade_gain.set_property("volume", 1.0)
        self.phase = IDLE

    def finish(self):
        self.cancel()
        self.skip_index = None
