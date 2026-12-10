"""Playback with GStreamer's playbin: a queue of titles from one server, next/previous like the iPhone (back within 3 s =
previous title), shuffle, repeat, Autoplay (similar titles at the end), gapless (about-to-finish), a 10-band equalizer and
the spectrum for Winamp's analyser. Listeners are told on every change (the window and MPRIS)."""
import random, re, threading, time
import gi
gi.require_version("Gst", "1.0")
from gi.repository import GLib, Gst
from .i18n import _
from . import netlog, loudness, crossfade
from collections import deque

Gst.init(None)

REPEAT_OFF, REPEAT_ALL, REPEAT_ONE = 0, 1, 2
EQ_BANDS = [60, 170, 310, 600, 1000, 3000, 6000, 12000, 14000, 16000]



# Bass, Aus · 1 · 2 · 3 (card 88a28fb0): a low shelf, gains in dB – the same in the Android app (Dsp.kt)
BASS_HZ = 100.0
BASS_DB = (0.0, 4.0, 7.0, 10.0)
TREBLE_HZ = 7000.0
TREBLE_DB = (0.0, -3.0, -6.0, -9.0)
RUMBLE_HZ, RUMBLE_DB = 38.0, -12.0      # the bass taming's rumble cut (card 437eb092): a low shelf – the same in Dsp.kt


def bass_db(level, boost_on, volume, tame):
    """The bass in dB now: full up to 200 %, and with the taming on (card 437eb092, Olaf 14.10.: „ab 200% ein bisschen
    automatisch den bass herunter regeln“) evenly down to a third at 300 %. The same as Dsp.bassDb()."""
    full = BASS_DB[level]
    if not tame or not boost_on or volume <= 2.0:
        return full
    return full * (1.0 - min(1.0, volume - 2.0) * 2.0 / 3.0)

# Winamp's equalizer bands (Hz) and a width per band from its neighbours, so the bands meet without gaps
EQ_FREQS = (60, 170, 310, 600, 1000, 3000, 6000, 12000, 14000, 16000)
EQ_WIDTHS = tuple(max(40, ((EQ_FREQS[min(i + 1, 9)] - EQ_FREQS[max(i - 1, 0)]) / (2 if 0 < i < 9 else 1))) for i in range(10))

class Player:
    def __init__(self, blend=False):
        """`blend`: the hidden second player of a blend (card cfbba4ad, point 8) – no blender of its own."""
        self.server = None
        self.gapless_pending = False     # the next title's address is in, its sound not yet (until STREAM_START)
        self.output_device = None
        self.queue, self.order, self.index = [], [], -1
        self.shuffle, self.repeat, self.autoplay = False, REPEAT_OFF, True
        self.autoplayed = set()
        self.boost = False
        self.bass = 0                                 # 0 = Aus, 1–3 (card 88a28fb0)
        self.treble = 0                               # 0 = Aus, 1–3 (card 109573d2), the treble cut
        self.meter = False                            # the level under the volume slider – a setting, off from the start
        self.bass_tame = False                        # past 200 % the bass goes down by itself (card 437eb092) – off from the start
        self.sound_check = False                      # card cfbba4ad, point 14: „Lautstärke anpassen“ – off from the start, like the iPhone
        self.peak, self.clipped_at = 0.0, 0.0        # what is heard (after the volume, 1.0 = full scale); when it last went over
        self.listeners = []
        self.spectrum = [0.0] * 75
        self.playbin = Gst.ElementFactory.make("playbin", "lidio")
        # audio + soft volume, no video; DOWNLOAD (0x80, card aebf165c): the stream is kept on disk while it plays, so a title from
        # the internet (fragmented MP4, which qtdemux cannot seek in while it streams) seeks like any other.
        self.playbin.set_property("flags", 0x02 | 0x10 | 0x80)
        # equalizer → spectrum → sink
        bin_ = Gst.Bin.new("filter")
        # Winamp's own ten bands (card 076b65bd, Richard): equalizer-10bands has fixed centres 30 Hz…15 kHz, so "12K" acted
        # near 3.8 kHz. equalizer-nbands takes each band's centre and width – peak filters at 60 Hz … 16 kHz like Winamp.
        self.eq = Gst.ElementFactory.make("equalizer-nbands", "eq")
        self.eq.set_property("num-bands", len(EQ_FREQS))
        for i, freq in enumerate(EQ_FREQS):
            band = self.eq.get_child_by_index(i)
            band.set_property("freq", float(freq))
            band.set_property("bandwidth", float(EQ_WIDTHS[i]))
            band.set_property("gain", 0.0)
        conv = Gst.ElementFactory.make("audioconvert", None)
        # Float samples from here on: Milkdrop reads them right after the spectrum (card ef3a3dfb).
        caps = Gst.ElementFactory.make("capsfilter", None)
        caps.set_property("caps", Gst.Caps.from_string("audio/x-raw,format=F32LE"))
        # Balance (Winamp's slider, card 50adb215): −1 left … +1 right.
        self.pan = Gst.ElementFactory.make("audiopanorama", "pan")
        # Bass (card 88a28fb0, like the old Sony car radios: Aus · 1 · 2 · 3): a low shelf at 100 Hz, and without the boost
        # the level goes down by as much, so it never overdrives.
        self.bass_eq = Gst.ElementFactory.make("equalizer-nbands", "bass")
        self.bass_eq.set_property("num-bands", 3)
        shelf = self.bass_eq.get_child_by_index(0)
        shelf.set_property("type", 1); shelf.set_property("freq", BASS_HZ); shelf.set_property("bandwidth", 150.0); shelf.set_property("gain", 0.0)
        # The taming's rumble cut (card 437eb092): below the speakers' reach the deep rumble only eats headroom. 0 dB = untouched.
        rumble = self.bass_eq.get_child_by_index(1)
        rumble.set_property("type", 1); rumble.set_property("freq", RUMBLE_HZ); rumble.set_property("bandwidth", 50.0); rumble.set_property("gain", 0.0)
        # The treble cut (card 109573d2): a high shelf at 7 kHz, −3 / −6 / −9 dB – only down, so it needs no headroom.
        high = self.bass_eq.get_child_by_index(2)
        # GStreamer's shelf is not RBJ's: measured with pink noise (Michelle's hoehen_messen.py, 10.11.), 6.5 kHz / 7 kHz bandwidth
        # gives what Android's RBJ shelf at 7 kHz does – about half the cut at 7 kHz, the full cut from 12 kHz, nothing below 3 kHz.
        high.set_property("type", 2); high.set_property("freq", 6500.0); high.set_property("bandwidth", 7000.0); high.set_property("gain", 0.0)
        self.bass_room = Gst.ElementFactory.make("volume", "bassraum")
        # The boost past 100 % (card 437eb092) sits here, not in playbin's volume (which comes after the filters), so that the
        # soft limiter after it can catch what would go over full scale – louder instead of scratchier, like the Android app.
        self.boost_gain = Gst.ElementFactory.make("volume", "boost")
        self.limiter = Gst.ElementFactory.make("rglimiter", "begrenzer")
        self.limiter.set_property("enabled", False)
        # The peak (card 437eb092): for the level meter under the volume slider and the glow when the sound really overdrives.
        meter = Gst.ElementFactory.make("level", "pegel")
        meter.set_property("interval", 33_333_333); meter.set_property("post-messages", False)
        self.level_el = meter
        spec = Gst.ElementFactory.make("spectrum", "spectrum")
        spec.set_property("bands", 75); spec.set_property("interval", 16_666_667)   # 60 values a second, for a smooth analyzer
        spec.set_property("threshold", -80)
        spec.set_property("post-messages", False); spec.set_property("message-magnitude", True)
        self.spectrum_el = spec
        for e in (self.eq, conv, caps, self.bass_eq, self.bass_room, self.pan, self.boost_gain, meter, self.limiter, spec):
            bin_.add(e)
        self._sound_check_branch(bin_)
        self.eq.link(conv); conv.link(caps); caps.link(self.sc_tee); self.sc_gain.link(self.fade_gain); self.fade_gain.link(self.bass_eq); self.bass_eq.link(self.bass_room)
        self.bass_room.link(self.pan); self.pan.link(self.boost_gain); self.boost_gain.link(meter); meter.link(self.limiter); self.limiter.link(spec)
        self.pcm_listeners = []          # f(bytes of interleaved float32, channels) – only while Milkdrop is open
        self.wave = [0.0] * 76           # the last samples (mono), for Winamp's oscilloscope – filled while wanted
        self.want_wave = False
        spec.get_static_pad("src").add_probe(Gst.PadProbeType.BUFFER, self._pcm)
        # Card 483109af (iOS: 1×–2× by a long press on play): the speed changes by a seek with a rate; scaletempo keeps the pitch.
        self.rate = 1.0
        # Card c16e4957: podcasts and audio books (the application sets is_spoken) jump ±15 s instead of a title, keep their own
        # speed apart from the music's, and the sleep timer can stop at the end of the episode.
        self.is_spoken = lambda track_id: False
        self.is_book = lambda track_id: False     # card 675bbc17: the sleep timer says „Buch“ for audio books
        self.music_rate, self.spoken_rate = 1.0, 1.0
        # Card 444f277b: how far ⟲ / ⟳ jump (seconds), as set (the application reads the settings).
        self.skip_back, self.skip_forward = 15, 15
        self.pause_at_end = False
        self._was_spoken = False
        tempo_conv = Gst.ElementFactory.make("audioconvert", "tempo-wandler")
        self.tempo = Gst.ElementFactory.make("scaletempo", "tempo")
        if self.tempo is not None and tempo_conv is not None:
            bin_.add(tempo_conv); bin_.add(self.tempo)
            tempo_conv.link(self.tempo); self.tempo.link(self.eq)
            first = tempo_conv
        else:
            first = self.eq
        bin_.add_pad(Gst.GhostPad.new("sink", first.get_static_pad("sink")))
        bin_.add_pad(Gst.GhostPad.new("src", spec.get_static_pad("src")))
        self.playbin.set_property("audio-filter", bin_)
        self.playbin.connect("about-to-finish", self._about_to_finish)
        self.blend_sink = None           # tests: a function giving the second player's sink
        self.blender = None if blend else crossfade.Blender(self, self._blend_player)
        bus = self.playbin.get_bus()
        bus.add_signal_watch()
        bus.connect("message", self._message)
        self.playing = False
        self.error = None
        self.offline = None          # set by the application: a title on this computer plays from its file
        self.loading = None          # card 567ef35c: the internet title being fetched (until its first sound)
        self.load_failed = None      # … and why it did not come: offline, unavailable, signin, timeout
        # Michelle 12.11. („Hörverlauf verwenden“, like Apple Music): off – the server is not told what was played.
        self.use_history = True
        self.fewer = None            # f(tracks) → tracks without the artists suggested less (set by the app)
        self._token = 0
        self.failed_run = 0          # failures in a row without a sound between (the skipping stops at two – Michelle 12.11.)
        self.failed_playing = False  # whether the failing title was meant to play (not paused by the listener)
        self.live_song = None        # card af556d77: the song a station names (ICY), None when it names none
        self.reconnecting = False    # the station's connection is lost and comes back by itself
        self._lost_since, self._radio_tries = 0, 0

    def uri(self, t):
        path = self.offline.path(t) if self.offline else None
        return GLib.filename_to_uri(path) if path else self.server.stream_url(t)

    # ---------- state ----------
    @property
    def current(self):
        return self.queue[self.order[self.index]] if 0 <= self.index < len(self.order) else None

    def position(self):
        ok, pos = self.playbin.query_position(Gst.Format.TIME)
        return pos / Gst.SECOND if ok else 0.0

    def length(self):
        ok, dur = self.playbin.query_duration(Gst.Format.TIME)
        return dur / Gst.SECOND if ok and dur > 0 else float(self.current.duration if self.current else 0)

    def _changed(self, what="state"):
        if what in ("track", "state") and self.spoken() != self._was_spoken:
            # Card c16e4957: from music to spoken word or back – that one's own speed (a new title starts at 1×, set once it runs).
            self._was_spoken = not self._was_spoken
            want = self.spoken_rate if self._was_spoken else self.music_rate
            if want != self.rate:
                self.rate = want
                GLib.timeout_add(120, lambda: (self.set_rate(want) if self.rate == want else None, False)[1])
            for f in list(self.listeners):
                f("spoken")
        for f in list(self.listeners):
            f(what)

    def live(self):
        """Card af556d77: a radio station plays – LIVE instead of the time bar, no seeking, ⏮ / ⏭ change the station."""
        t = self.current
        return t is not None and t.id.startswith("radio:")

    def spoken(self):
        """Card c16e4957: a podcast episode or an audio book plays."""
        t = self.current
        return t is not None and bool(self.is_spoken(t.id))

    def skip(self, seconds):
        """±15 s in the episode – never before its start, never past half a second before its end."""
        from .spoken import skip_to
        if self.current is not None:
            self.seek(skip_to(self.position(), self.length(), seconds))

    def forward(self):
        """⏭ / N⟳: the next title for music, as far ahead as set for spoken word."""
        self.skip(getattr(self, "skip_forward", 15)) if self.spoken() else self.next()

    def backward(self):
        """⏮ / ⟲N: the title before (or its start) for music, as far back as set for spoken word."""
        self.skip(-getattr(self, "skip_back", 15)) if self.spoken() else self.previous()

    # ---------- playing ----------
    def play(self, server, tracks, start=0, shuffled=False):
        if not tracks:
            return
        self.server, self.queue, self.autoplayed = server, list(tracks), set()
        self.shuffle = shuffled
        self._reorder(start)
        self._load()

    def _reorder(self, start):
        self.order = list(range(len(self.queue)))
        if self.shuffle:
            rest = [i for i in self.order if i != start]
            random.shuffle(rest)
            self.order = [start] + rest
            self.index = 0
        else:
            self.index = start

    def _load(self, play=True):
        t = self.current
        if not t:
            return
        self.playbin.set_state(Gst.State.NULL)
        self.playing, self.error = play, None
        self._token += 1
        token = self._token
        self.loading, self.load_failed = None, None
        if t.id.startswith("radio:"):
            # Card af556d77: a station straight from its address – past the downloads, without the server's watch.
            self.live_song, self.reconnecting, self._lost_since = None, False, 0
            self._start(token, self.server.stream_url(t), play, None)
            if play and self.use_history:
                self.server.played(t)
            self._changed("track")
            return
        self.reconnecting, self._lost_since = False, 0
        local = self.offline.path(t) if self.offline else None
        resolve = getattr(self.server, "resolve", None)
        is_web = getattr(self.server, "is_web", None)
        if (getattr(self.server, "kind", "") == "web" or (is_web and is_web(t))) and not local and resolve:
            # Card 567ef35c: an internet title is fetched off the window's thread (it took the window 3 s before), and the
            # play button spins ("Wird geladen") from the click until the first sound – or shows why it did not come.
            self.loading = t.id
            netlog.tap(t.id)

            def work():
                try:
                    uri, err = resolve(t), None
                except Exception as e:          # noqa: BLE001 – any failure becomes a reason on screen
                    uri, err = "", e
                GLib.idle_add(self._start, token, uri, play, err)
            threading.Thread(target=work, daemon=True).start()
            GLib.timeout_add(self.LOAD_LIMIT_MS, self._too_long, token)
        else:
            self._start(token, GLib.filename_to_uri(local) if local else self.server.stream_url(t), play, None)
            # Michelle 12.11.: Emby hanging gives no error, the title just never sounds – after SERVER_LIMIT_MS that is an error
            # like any other (and LiDio privat goes on from the net when the server does not answer).
            if not local and play and getattr(self.server, "kind", "") not in ("local", "web") and not (is_web and is_web(t)):
                self._sounded = None
                GLib.timeout_add(self.SERVER_LIMIT_MS, self._server_silent, token)
        if self.use_history:
            threading.Thread(target=self.server.played, args=(t,), daemon=True).start()
        self._changed("track")
        self._maybe_autoplay()

    LOAD_LIMIT_MS = 10_000
    SERVER_LIMIT_MS = 12_000

    def _server_silent(self, token):
        if token == self._token and getattr(self, "_sounded", None) != token and self.playing:
            self.error = _("Wiedergabe nicht möglich – ") + _("keine Verbindung zum Server")
            self.playing = False; self.playbin.set_state(Gst.State.NULL); self._changed("error")
        return False

    def _start(self, token, uri, play, err):
        if token != self._token:
            return False            # another title was chosen meanwhile
        if not uri:
            if self.loading:
                self.load_failed = netlog.reason(err)
                self._changed("loading")
            return False
        self._sc_queue(self.current, fresh=True)
        self.gapless_pending = False
        self.playbin.set_property("uri", uri)
        self.playbin.set_state(Gst.State.PLAYING if play else Gst.State.PAUSED)
        if self.blender:
            self.blender.wake()
        return False

    def _too_long(self, token):
        if token == self._token and self.loading and not self.load_failed:
            self.load_failed = "timeout"
            self._changed("loading")
        return False

    def retry(self):
        """ "Erneut versuchen" on a failed internet title. """
        t = self.current
        if t and getattr(self.server, "_urls", None) is not None:
            self.server._urls.pop(t.id, None)
        self._load(True)

    def toggle(self):
        if not self.current:
            return
        self.failed_run = 0
        if self.live():
            # Card af556d77: a paused station lets go of its stream; Play is live again, not where it stopped.
            if self.playing:
                self.playing = False; self.reconnecting = False
                self.playbin.set_state(Gst.State.NULL); self._changed()
            else:
                self._lost_since = 0; self._load(True)
            return
        if self.loading and self.load_failed:
            return self.retry()
        self.playing = not self.playing
        self.playbin.set_state(Gst.State.PLAYING if self.playing else Gst.State.PAUSED)
        if self.blender:
            self.blender.wake()
        self._changed()

    def pause(self):
        if self.playing:
            self.toggle()

    def resume(self):
        if not self.playing:
            self.toggle()

    def stop(self):
        self.playbin.set_state(Gst.State.NULL); self.playing = False; self._changed()

    def next(self):
        if self.index + 1 < len(self.order):
            self.index += 1
        elif self.repeat == REPEAT_ALL:
            self.index = 0
        else:
            return
        self._load(self.playing or True)

    def previous(self):
        if self.live() and self.index > 0:
            self.index -= 1; self._load(); return
        if self.position() > 3 or self.index == 0:
            self.seek(0)
        else:
            self.index -= 1; self._load()

    def jump(self, queue_index):
        self.index = self.order.index(queue_index); self._load()

    # ---------- output device (Michelle 12.11., gap 41, like Android's „Ausgabegerät“) ----------
    @staticmethod
    def outputs():
        """The sound outputs GStreamer sees (PipeWire/PulseAudio sinks): [(name shown, device)]."""
        mon = Gst.DeviceMonitor.new()
        mon.add_filter("Audio/Sink", None)
        mon.start()
        try:
            devices = mon.get_devices()
        finally:
            mon.stop()
        # Each output comes through PipeWire, PulseAudio and raw ALSA – the sound server's one counts (it mixes with the rest of
        # the desktop); raw ALSA only when there is no sound server. Each name once.
        def kind(d):
            try:
                return d.create_element(None).get_factory().get_name()
            except Exception:      # noqa: BLE001
                return ""
        found = [(d.get_display_name(), d, kind(d)) for d in devices]
        best = next((k for k in ("pipewiresink", "pulsesink") if any(x[2] == k for x in found)), None)
        out, seen = [], set()
        for name, d, k in found:
            if (best is None or k == best) and name not in seen:
                seen.add(name); out.append((name, d))
        return out

    def set_output(self, device):
        """device None: the system's choice again. Playing goes on from the same place."""
        pos, was = self.position(), self.playing
        sink = device.create_element(None) if device is not None else None
        self.output_name = device.get_display_name() if device is not None else None
        self.output_device = device
        self.playbin.set_state(Gst.State.NULL)
        self.playbin.set_property("audio-sink", sink)
        if self.current is None:
            return
        self.playbin.set_state(Gst.State.PAUSED)
        self.playbin.get_state(2 * Gst.SECOND)
        if pos:
            self.seek(pos)
        if was:
            self.playbin.set_state(Gst.State.PLAYING)
        self._changed("state")

    def seek(self, seconds):
        if self.live():
            return                  # card af556d77: a station has no place to go to
        # ACCURATE, not KEY_UNIT (card aebf165c): WebM/Opus landed about 9 s early; for audio the exact place costs nothing.
        # With the speed (card 483109af) the seek carries the rate, so spooling does not drop back to 1×.
        self.playbin.seek(self.rate, Gst.Format.TIME, Gst.SeekFlags.FLUSH | Gst.SeekFlags.ACCURATE,
                          Gst.SeekType.SET, int(seconds * Gst.SECOND), Gst.SeekType.NONE, -1)
        self._changed("position")

    def set_rate(self, rate):
        """Card 483109af: 1×, 1.25×, 1.5×, 2× – from where it is now, the pitch kept. Spoken word 0.5×–2×, kept apart (c16e4957)."""
        self.rate = rate
        if self.spoken():
            self.spoken_rate = rate
        else:
            self.music_rate = rate
        ok, pos = self.playbin.query_position(Gst.Format.TIME)
        if ok:
            self.seek(pos / Gst.SECOND)
        self._changed("rate")

    def _apply_rate(self):
        if self.rate != 1.0:
            ok, pos = self.playbin.query_position(Gst.Format.TIME)
            if ok:
                self.playbin.seek(self.rate, Gst.Format.TIME, Gst.SeekFlags.FLUSH | Gst.SeekFlags.ACCURATE,
                                  Gst.SeekType.SET, pos, Gst.SeekType.NONE, -1)
        return False

    # Card 437eb092 (Olaf 14.10.): the boost lets the volume go past 100 % – up to 300 % (≈ +9.5 dB; 200 % felt like less), off
    # from the start. What would go over full scale is caught by the soft limiter; the slider shows where it begins (red from 100 %).
    BOOST_MAX = 3.0

    @property
    def max_volume(self):
        return self.BOOST_MAX if self.boost else 1.0

    def set_boost(self, on):
        self.boost = bool(on); self._listen()
        if not self.boost and self.volume() > 1.0:
            self.boost_gain.set_property("volume", 1.0); self._changed("volume")
        self._bass_room()
        self._changed("boost")

    def set_bass(self, level):
        self.bass = max(0, min(3, int(level)))
        self._bass_room(); self._changed("bass")

    def set_treble(self, level):
        self.treble = max(0, min(3, int(level)))
        self.bass_eq.get_child_by_index(2).set_property("gain", TREBLE_DB[self.treble]); self._changed("bass")

    def set_bass_tame(self, on):
        self.bass_tame = bool(on)
        self._bass_room(); self._changed("bass")

    def _bass_room(self):
        # Without the boost the bass must not overdrive: everything goes down by the shelf's gain. With it, the limiter catches it.
        v = self.volume()
        db = bass_db(self.bass, self.boost, v, self.bass_tame)
        self.bass_eq.get_child_by_index(0).set_property("gain", db)
        self.bass_room.set_property("volume", 1.0 if self.boost else 10 ** (-db / 20))
        self.bass_eq.get_child_by_index(1).set_property("gain", RUMBLE_DB if self.boost and self.bass_tame else 0.0)
        # The limiter only where something can go over: past 100 % or with bass. At 100 % without bass the sound stays untouched.
        self.limiter.set_property("enabled", self.boost and (v > 1.0 or db > 0.0))

    def set_meter(self, on):
        self.meter = bool(on); self._listen(); self._changed("meter")

    def want_spectrum(self, on):
        """A window that draws the spectrum (Winamp's analyzer) asks for it while it is open."""
        self._spectrum_users = max(0, getattr(self, "_spectrum_users", 0) + (1 if on else -1))
        self._listen()

    def _listen(self):
        """Michelle 11.11. (card de2337ad): level and spectrum posted 90 messages a second, read through to_string() and a regex –
        ~5 % of the CPU while playing, window closed, nobody looking. They are posted only while something shows them: the level for
        the meter and the boost's glow, the spectrum for an open Winamp window."""
        if getattr(self, "level_el", None) is not None:
            self.level_el.set_property("post-messages", bool(self.meter or self.boost))
        if getattr(self, "spectrum_el", None) is not None:
            self.spectrum_el.set_property("post-messages", getattr(self, "_spectrum_users", 0) > 0)

    def set_volume(self, v):
        v = max(0.0, min(self.max_volume, v))
        self.playbin.set_property("volume", min(1.0, v)); self.boost_gain.set_property("volume", max(1.0, v))
        self._bass_room(); self._changed("volume")

    def volume(self):
        return self.playbin.get_property("volume") * self.boost_gain.get_property("volume")

    def toggle_shuffle(self):
        cur = self.order[self.index] if self.current else 0
        self.shuffle = not self.shuffle
        self._reorder(cur)
        self._changed()

    def cycle_repeat(self):
        self.repeat = (self.repeat + 1) % 3; self._changed()

    def play_next(self, tracks):
        if not self.current:
            return self.play(self.server, tracks) if self.server else None
        at = len(self.queue)
        self.queue += tracks
        for k, _ in enumerate(tracks):
            self.order.insert(self.index + 1 + k, at + k)
        self._changed("queue")

    def add(self, tracks):
        at = len(self.queue)
        self.queue += tracks; self.order += list(range(at, at + len(tracks))); self._changed("queue")

    def remove(self, position):
        """position in the play order (after the current one)."""
        if position > self.index:
            del self.order[position]; self._changed("queue")

    def move(self, src, dst):
        if src > self.index and dst > self.index:
            self.order.insert(dst, self.order.pop(src)); self._changed("queue")

    def upcoming(self):
        return [(p, self.queue[i]) for p, i in enumerate(self.order) if p > self.index]

    def history(self):
        return [(p, self.queue[i]) for p, i in enumerate(self.order) if p < self.index]

    # ---------- Winamp playlist editing (card 299f6c4b) ----------
    def remove_positions(self, positions):
        """Removes these places of the play order; the playing title stays."""
        cur = self.order[self.index] if self.current else None
        drop = {p for p in positions if p != self.index}
        self.order = [q for p, q in enumerate(self.order) if p not in drop]
        if cur is not None:
            self.index = self.order.index(cur)
        self._changed("queue")

    def keep_positions(self, positions):
        self.remove_positions([p for p in range(len(self.order)) if p not in set(positions) and p != self.index])

    def rearrange(self, key=None, reverse=False, shuffle=False):
        """Sorts (or mixes) the whole list; the playing title keeps playing at its new place."""
        cur = self.order[self.index] if self.current else None
        if shuffle:
            random.shuffle(self.order)
        else:
            self.order.sort(key=lambda q: key(self.queue[q]), reverse=reverse) if key else self.order.reverse()
        if cur is not None:
            self.index = self.order.index(cur)
        self._changed("queue")

    def set_balance(self, b):
        self.pan.set_property("panorama", max(-1.0, min(1.0, float(b)))); self._changed("balance")

    # ---------- equalizer ----------
    def set_eq(self, on, preamp, bands):
        for i, g in enumerate(bands[:len(EQ_FREQS)]):
            # equalizer-nbands allows −24 … +12 dB per band
            self.eq.get_child_by_index(i).set_property("gain", max(-24.0, min(12.0, (g + preamp) if on else 0.0)))

    # ---------- autoplay ----------
    def _maybe_autoplay(self):
        t = self.current
        if not (self.autoplay and t and self.repeat == REPEAT_OFF and self.index == len(self.order) - 1 and self.server):
            return
        # Card 444f277b (Apple Books/Podcasts): after the last chapter or an episode it is quiet – no „similar music“ after a book.
        if self.is_spoken(t.id) or t.id.startswith("radio:"):
            return
        known = {x.id for x in self.queue}

        def work():
            try:
                more = [x for x in self.server.similar(t, 25) if x.id not in known]
                if self.fewer:          # Michelle 12.11.: artists suggested less stay out of Autoplay
                    more = self.fewer(more)
            except Exception:
                return
            if more:
                GLib.idle_add(lambda: (self.add(more), self.autoplayed.update(x.id for x in more), False)[-1])
        threading.Thread(target=work, daemon=True).start()

    # ---------- GStreamer ----------
    def _pcm(self, pad, info):
        if self.want_wave:
            import struct
            buf = info.get_buffer()
            caps = pad.get_current_caps()
            ch = caps.get_structure(0).get_value("channels") if caps else 2
            ok, m = buf.map(Gst.MapFlags.READ)
            if ok:
                n = len(m.data) // 4 // max(1, ch)
                if n >= 76:
                    step = n // 76
                    floats = struct.unpack_from(f"<{n * ch}f", m.data)
                    self.wave = [max(-1.0, min(1.0, sum(floats[(i * step) * ch:(i * step) * ch + ch]) / ch)) for i in range(76)]
                buf.unmap(m)
        if self.pcm_listeners:
            buf = info.get_buffer()
            caps = pad.get_current_caps()
            ch = caps.get_structure(0).get_value("channels") if caps else 2
            ok, m = buf.map(Gst.MapFlags.READ)
            if ok:
                data = bytes(m.data); buf.unmap(m)
                for f in list(self.pcm_listeners):
                    f(data, ch)
        return Gst.PadProbeReturn.OK

    # --- „Lautstärke anpassen“ (card cfbba4ad, point 14) ---
    def _sound_check_branch(self, bin_):
        """caps → tee → [gain for the title → the rest] and → [queue → K-weighting → level every 100 ms → fakesink]. Each title's
        STREAM_START passes both ways in order with its samples: the gain changes exactly at its first one, the measuring knows
        where one title ends."""
        self.loud = loudness.Store()
        self.sc_tee = Gst.ElementFactory.make("tee", "angleich-teiler")
        self.sc_gain = Gst.ElementFactory.make("volume", "angleich")
        q = Gst.ElementFactory.make("queue", "angleich-puffer")
        self.sc_shelf = Gst.ElementFactory.make("audioiirfilter", "k-kurve")
        self.sc_high = Gst.ElementFactory.make("audioiirfilter", "k-hochpass")
        self.sc_level = Gst.ElementFactory.make("level", "lautheit")
        self.sc_level.set_property("interval", 100_000_000); self.sc_level.set_property("post-messages", True)
        sink = Gst.ElementFactory.make("fakesink", "angleich-ende")
        # At the clock's pace like the sound card: playbin asks every sink for the position and takes the furthest – an unclocked one
        # ran a second ahead of what is heard (the slider, seeking and the blend's handover were off by as much).
        sink.set_property("sync", True); sink.set_property("async", False); sink.set_property("qos", False)
        self.sc_sink = sink
        for e in (self.sc_tee, self.sc_gain, q, self.sc_shelf, self.sc_high, self.sc_level, sink):
            bin_.add(e)
        # „Überblenden“ (card cfbba4ad, point 8): the blend turns this down and up, apart from the volume slider.
        self.fade_gain = Gst.ElementFactory.make("volume", "blende")
        bin_.add(self.fade_gain)
        self.sc_tee.link(self.sc_gain)
        self.sc_tee.link(q); q.link(self.sc_shelf); self.sc_shelf.link(self.sc_high); self.sc_high.link(self.sc_level); self.sc_level.link(sink)
        self._sc_gain_keys, self._sc_meter_keys = deque(), deque()   # the titles in the order their addresses went in
        self._sc_now = None              # the title the gain is for (set on the stream's thread)
        self._sc_known = False
        self._sc_db = 0.0
        self._sc_seg = None              # the title being measured (main thread)
        self.sc_meter = loudness.Meter()
        self.sc_gain.get_static_pad("sink").add_probe(Gst.PadProbeType.EVENT_DOWNSTREAM, self._sc_gain_event)
        self.sc_shelf.get_static_pad("sink").add_probe(Gst.PadProbeType.EVENT_DOWNSTREAM, self._sc_meter_event)

    def _sc_key(self, t):
        if t is None:
            return None
        who = getattr(self.server, "user_id", None) or getattr(self.server, "address", None) or getattr(self.server, "kind", "")
        return f"{who}:{t.id}"

    def _sc_queue(self, t, fresh=False):
        if fresh:
            self._sc_gain_keys.clear(); self._sc_meter_keys.clear()
        k = self._sc_key(t)
        self._sc_gain_keys.append(k); self._sc_meter_keys.append(k)

    def _sc_target(self, key):
        lufs = self.loud.get(key)
        return lufs is not None, (loudness.sound_check_db(lufs) if self.sound_check else 0.0)

    def _sc_apply(self, db):
        self._sc_db = db
        self.sc_gain.set_property("volume", 10 ** (db / 20))

    def _sc_gain_event(self, _pad, info):
        ev = info.get_event()
        if ev.type == Gst.EventType.STREAM_START:
            # Without a new address (the output changed, or play again after the end) it is the same title once more.
            self._sc_now = self._sc_gain_keys.popleft() if self._sc_gain_keys else self._sc_key(self.current)
            self._sc_known, db = self._sc_target(self._sc_now)
            self._sc_apply(db if self._sc_known else 0.0)
            loudness.note(self._sc_now, "start", an=self.sound_check, bekannt=self._sc_known, lufs=self.loud.get(self._sc_now),
                          gain_db=self._sc_db)
        return Gst.PadProbeReturn.OK

    def _sc_meter_event(self, pad, info):
        ev = info.get_event()
        if ev.type == Gst.EventType.STREAM_START:
            key = self._sc_meter_keys.popleft() if self._sc_meter_keys else self._sc_key(self.current)
            # Posted from the measuring thread, so it comes on the bus in order with the level element's pieces.
            st = Gst.Structure.new_empty("lautheit-titel"); st.set_value("key", key or "")
            self.sc_level.post_message(Gst.Message.new_application(self.sc_level, st))
        elif ev.type == Gst.EventType.CAPS:
            rate = ev.parse_caps().get_structure(0).get_int("rate")
            if rate[0]:
                (b1, a1), (b2, a2) = loudness.k_weighting(rate[1])
                self.sc_shelf.set_property("b", b1); self.sc_shelf.set_property("a", a1)
                self.sc_high.set_property("b", b2); self.sc_high.set_property("a", a2)
        return Gst.PadProbeReturn.OK

    def _sc_title(self, key):
        old = self._sc_seg
        if old:
            loudness.note(old, "ende", lufs=self.sc_meter.integrated(), sekunden=self.sc_meter.seconds,
                          gespeichert="ja" if self.sc_meter.seconds >= 20 else "nein")
        if old and self.sc_meter.seconds >= 20:
            self.loud.measured(old, self.sc_meter.integrated(), self.sc_meter.seconds)
            try:
                self.loud.save()
            except OSError:
                pass
        self.sc_meter.reset(); self._sc_seg = key or None; self._sc_capped = False; self._sc_hold = 0

    def _sc_piece(self, rms):
        self.sc_meter.add(loudness.energy_of(rms))
        self._sc_pieces = getattr(self, "_sc_pieces", 0) + 1
        if self._sc_pieces % 50 == 0:            # every 5 s
            loudness.note(self._sc_seg, "messen", lufs=self.sc_meter.integrated(), sekunden=self.sc_meter.seconds,
                          gain_db=self._sc_db, bekannt=self._sc_known)
        # A title heard for the first time: from 3 s on towards its loudness, up slowly (0.05 dB per piece = 0.5 dB a second),
        # down fast (1 dB per piece = 10 dB a second) – as in the Android app.
        if self._sc_known or self._sc_seg != self._sc_now:
            return
        target = loudness.first_hearing_db(self.sc_meter) if self.sound_check else 0.0
        if self.sound_check and self.sc_meter.seconds >= 3:
            free = max(loudness.MAX_DOWN_DB, min(loudness.MAX_UP_DB, loudness.sound_check_db(self.sc_meter.integrated())))
            now = target < free - 0.05
            # Michelle 13.11. (GEIGIX): like a limiter's hold – after the limit held the gain down, up again only after 3 s without it.
            if now:
                self._sc_hold = 30
            elif getattr(self, "_sc_hold", 0) > 0:
                self._sc_hold -= 1
                if target > self._sc_db:
                    target = self._sc_db
            if now != getattr(self, "_sc_capped", False):
                self._sc_capped = now           # Michelle 13.11.: when the moment's limit begins and ends to hold the gain down
                loudness.note(self._sc_seg, "grenze" if now else "grenze-ende", moment=self.sc_meter.momentary(),
                              lufs=self.sc_meter.integrated(), gain_db=self._sc_db, ziel_db=target, ohne_grenze_db=free)
        if abs(target - self._sc_db) > 0.01:
            self._sc_apply(self._sc_db + max(-1.0, min(0.05, target - self._sc_db)))

    def set_sound_check(self, on):
        self.sound_check = bool(on)
        known, db = self._sc_target(self._sc_now)
        if known or not self.sound_check:
            self._sc_apply(db)
        self._changed("volume")

    # --- „Überblenden“ (card cfbba4ad, point 8) ---
    def _blend_player(self):
        p = Player(blend=True)
        if self.blend_sink:
            p.playbin.set_property("audio-sink", self.blend_sink())
        p.loud = self.loud
        return p

    def mirror(self, other):
        """The second player of a blend sounds like this one: equalizer, bass, treble, balance, boost, volume, „Lautstärke
        anpassen“, the same output."""
        for src, dst in ((self.eq, other.eq), (self.bass_eq, other.bass_eq)):
            for i in range(src.get_children_count()):
                dst.get_child_by_index(i).set_property("gain", src.get_child_by_index(i).get_property("gain"))
        for name in ("bass_room", "boost_gain"):
            getattr(other, name).set_property("volume", getattr(self, name).get_property("volume"))
        other.limiter.set_property("enabled", self.limiter.get_property("enabled"))
        other.pan.set_property("panorama", self.pan.get_property("panorama"))
        other.playbin.set_property("volume", self.playbin.get_property("volume"))
        other.sound_check = self.sound_check
        if not self.blend_sink and other.output_device is not self.output_device:
            other.playbin.set_state(Gst.State.NULL)
            other.playbin.set_property("audio-sink", self.output_device.create_element(None) if self.output_device else None)
            other.output_device = self.output_device

    def _about_to_finish(self, playbin):
        if self.pause_at_end:
            return              # card c16e4957: the sleep timer stops at the end of this episode
        # Gapless: the next title's address goes in before this one ends.
        self.gapless_pending = True
        if self.repeat == REPEAT_ONE:
            self._sc_queue(self.current)
            playbin.set_property("uri", self.uri(self.current)); return
        nxt = self.index + 1 if self.index + 1 < len(self.order) else (0 if self.repeat == REPEAT_ALL else None)
        if nxt is None:
            return
        self.index = nxt
        self._sc_queue(self.current)
        playbin.set_property("uri", self.uri(self.current))
        GLib.idle_add(self._gapless_done)

    def _gapless_done(self):
        if self.use_history:
            threading.Thread(target=self.server.played, args=(self.current,), daemon=True).start()
        self._changed("track"); self._maybe_autoplay()
        return False

    # Card af556d77: a station's lost connection comes back by itself – after a pause that grows to 15 s, three minutes long.
    RADIO_GIVE_UP = 180

    def _radio_lost(self):
        now = time.monotonic()
        if not self._lost_since:
            self._lost_since, self._radio_tries = now, 0
        if now - self._lost_since > self.RADIO_GIVE_UP:
            self.reconnecting = False
            self.error = _("Der Sender ist gerade nicht erreichbar.")
            self.playing = False; self.playbin.set_state(Gst.State.NULL); self._changed("error")
            return
        self._radio_tries += 1
        self.reconnecting = True
        self.playbin.set_state(Gst.State.NULL)
        token = self._token
        GLib.timeout_add(min(15000, 1000 << min(4, self._radio_tries - 1)),
                         lambda: (token == self._token and self.reconnecting and self.playing and self._reconnect(), False)[1])
        self._changed("loading")

    def _reconnect(self):
        t = self.current
        if t is None or not self.live():
            return
        self.playbin.set_property("uri", self.server.stream_url(t))
        self.playbin.set_state(Gst.State.PLAYING)

    def _message(self, bus, msg):
        if msg.type in (Gst.MessageType.EOS, Gst.MessageType.ERROR) and self.live() and self.playing:
            self._radio_lost()
            return
        if msg.type == Gst.MessageType.TAG and self.live():
            tags = msg.parse_tag()
            ok, title = tags.get_string("title")
            if ok:
                from .radio import song_of
                ok_a, artist = tags.get_string("artist")
                song = song_of(f"{artist} - {title}" if ok_a and artist else title, self.current.title)
                if song != getattr(self, "live_song", None):
                    self.live_song = song
                    self._changed("live")
            return
        if msg.type == Gst.MessageType.EOS:
            self._sc_title(None)            # the last title's loudness is kept too
            self.playing = False; self.playbin.set_state(Gst.State.NULL)
            if self.pause_at_end:
                # Card c16e4957: the sleep timer's „Am Ende der Folge“ is done; Play goes on with the next episode.
                self.pause_at_end = False
                if self.index + 1 < len(self.order):
                    self.index += 1; self._load(False)
                self._changed("sleep")
            self._changed()
        elif msg.type == Gst.MessageType.STREAM_START:
            self.gapless_pending = False
            if self.blender:
                self.blender.next_started()
            if self.rate != 1.0:
                # A new title (also gapless) starts at 1× – the chosen speed goes on.
                GLib.timeout_add(60, self._apply_rate)
        elif msg.type == Gst.MessageType.STATE_CHANGED and msg.src == self.playbin:
            _old, new, _pending = msg.parse_state_changed()
            if new == Gst.State.PLAYING:
                self._sounded = self._token
                self.failed_run = 0
                if self.reconnecting:
                    self.reconnecting, self._lost_since = False, 0
                    self._changed("loading")
            if new == Gst.State.PLAYING and self.loading:
                # Card 567ef35c: the indicator ends with the first sound; then the next ones are found ahead.
                netlog.first_sound(self.loading)
                self.loading, self.load_failed = None, None
                ahead = getattr(self.server, "ahead", None)
                if ahead:
                    ahead([t for _, t in self.upcoming()])
                self._changed("loading")
        elif msg.type == Gst.MessageType.ERROR:
            err, _dbg = msg.parse_error()
            self.failed_run += 1; self.failed_playing = self.playing
            if self.loading:
                self.load_failed = "offline" if "Could not" in err.message or "resolve" in err.message else "unavailable"
            self.error = _("Wiedergabe nicht möglich – ") + (_("keine Verbindung zum Server") if "Could not" in err.message or "resolve" in err.message else err.message)
            self.playing = False; self._changed("error")
        elif msg.type == Gst.MessageType.APPLICATION and msg.get_structure() and msg.get_structure().get_name() == "lautheit-titel":
            self._sc_title(msg.get_structure().get_string("key"))
        elif msg.type == Gst.MessageType.ELEMENT and msg.src == self.sc_level:
            # rms=(GValueArray)< a, b > (or { a, b } in older GStreamer)
            m = re.search(r"rms=\([^)]*\)\s*[<{]([^>}]*)[>}]", msg.get_structure().to_string())
            if m:
                self._sc_piece([float(x) for x in re.findall(r"-?\d+(?:\.\d+)?(?:e[-+]?\d+)?|-?inf", m.group(1)) if "inf" not in x] or [-300.0])
        elif msg.type == Gst.MessageType.ELEMENT and msg.get_structure() and msg.get_structure().get_name() == "level":
            text = msg.get_structure().to_string()
            part = text[text.find("peak"):]
            part = part[part.find("{") + 1:part.find("}")]
            dbs = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?(?:e[-+]?\d+)?", part)]
            # Measured after the boost and before the limiter, but before playbin's volume: times that, it is what would be heard.
            self.peak = (10 ** (max(dbs) / 20) if dbs else 0.0) * self.playbin.get_property("volume")
            if self.peak > 1.0:
                self.clipped_at = GLib.get_monotonic_time() / 1e6
        elif msg.type == Gst.MessageType.ELEMENT and msg.get_structure() and msg.get_structure().get_name() == "spectrum":
            # PyGObject can't hand out GstValueList – the numbers come from the structure's text form.
            text = msg.get_structure().to_string()
            part = text[text.find("magnitude"):]
            part = part[part.find("{") + 1:part.find("}")]
            mags = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?(?:e[-+]?\d+)?", part)]
            if mags:
                self.spectrum = [max(0.0, min(1.0, (m + 80) / 80)) for m in mags]
            self._changed("spectrum")


class Sample:
    """Card 4521aad4 (Olaf: „… soll man den song vorhören können, um zu überprüfen ob es das richtige Lied ist“): a title heard
    for a moment in "Musik hinzufügen". A playbin of its own, so the queue stays as it is; what was playing pauses and goes on
    afterwards. From a third into the song (where it is itself, not its intro), at most SECONDS, like Apple Music's previews."""
    SECONDS = 30

    def __init__(self, player):
        self.player, self.playing, self.on_change = player, None, None
        self._paused, self._timer, self._seek, self._error, self._title = False, None, 0, None, ""
        self.bin = Gst.ElementFactory.make("playbin", "lidio-vorhoeren")
        self.bin.set_property("flags", 0x02 | 0x10 | 0x80)
        bus = self.bin.get_bus(); bus.add_signal_watch(); bus.connect("message", self._message)

    def toggle(self, server, t, on_error=None):
        """A click: hear this title – or stop when it is the one being heard."""
        if self.playing == t.id:
            self.stop(); return
        if self.playing is None and self.player.playing:
            self.player.pause(); self._paused = True
        self._stop_timer()
        self.bin.set_state(Gst.State.NULL)
        path = self.player.offline.path(t) if self.player.offline else None
        self.bin.set_property("uri", GLib.filename_to_uri(path) if path else server.stream_url(t))
        self.playing, self._error, self._title = t.id, on_error, t.title
        self._seek = (t.duration or 0) // 3 if (t.duration or 0) > 90 else 0
        # Paused first: the seek to the third needs the stream ready (ASYNC_DONE), then it plays.
        self.bin.set_state(Gst.State.PAUSED)
        self._changed()

    def stop(self):
        """Ends the hearing; the music that was paused for it goes on."""
        self._stop_timer()
        self.bin.set_state(Gst.State.NULL)
        was = self.playing is not None
        self.playing, self._error = None, None
        if self._paused:
            self._paused = False; self.player.resume()
        if was:
            self._changed()

    def _stop_timer(self):
        if self._timer:
            GLib.source_remove(self._timer); self._timer = None

    def _end(self):
        self._timer = None; self.stop(); return False

    def _changed(self):
        if self.on_change:
            self.on_change()

    def _message(self, bus, msg):
        if self.playing is None:
            return
        if msg.type == Gst.MessageType.ASYNC_DONE and self._timer is None:
            if self._seek:
                seek, self._seek = self._seek, 0
                self.bin.seek_simple(Gst.Format.TIME, Gst.SeekFlags.FLUSH | Gst.SeekFlags.ACCURATE, int(seek * Gst.SECOND))
                return              # the seek ends in another ASYNC_DONE
            self.bin.set_state(Gst.State.PLAYING)
            # The 30 seconds count from the first sound, not from the click (a slow network).
            self._timer = GLib.timeout_add_seconds(self.SECONDS, self._end)
        elif msg.type == Gst.MessageType.EOS:
            self.stop()
        elif msg.type == Gst.MessageType.ERROR:
            tell, title = self._error, self._title
            self.stop()
            if tell:
                tell(_("„{title}“ lässt sich gerade nicht vorhören.", title=title))
