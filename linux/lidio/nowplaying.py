"""The full-screen player, like Music on the Mac (View → Full Screen Player): the cover large, its colours blurred behind
everything, title, position and controls below; the lyrics beside it when there are some. Esc or the round button closes."""
import gi
gi.require_version("Gtk", "4.0")
import time
from gi.repository import GLib, Gtk, Gdk, Pango

from .covers import Cover, load
from .player import REPEAT_OFF, REPEAT_ONE
from .i18n import _
from .widgets import LevelMeter, VolumeScale, reason_text, show_play_state


def bass_said(level):
    return _("Bassverstärkung aus") if level == 0 else _("Bassverstärkung, Stufe {n}").format(n=level)


class BassKnob(Gtk.DrawingArea):
    """Card 88a28fb0: the car radio's bass knob – a round knob with its pointer and four detents (the same as Symbol.Bass)."""

    def __init__(self):
        super().__init__(content_width=20, content_height=20)      # drawn edge to edge – 20 looks like the themed 28 px minus their padding (Michelle 11.11.)
        self.set_draw_func(self._draw)

    def _draw(self, _area, cr, w, _h):
        import cairo, math
        c = self.get_color(); cr.set_source_rgba(c.red, c.green, c.blue, c.alpha)
        u = w / 24
        cr.set_line_width(1.8 * u); cr.set_line_cap(cairo.LINE_CAP_ROUND)
        cr.arc(12 * u, 13.5 * u, 6.6 * u, 0, 2 * math.pi); cr.stroke()
        for x0, y0, x1, y1 in ((12, 13.5, 15.2, 10.3), (4.2, 8.3, 3.2, 7.6), (8.6, 4.6, 8.1, 3.4), (15.4, 4.6, 15.9, 3.4), (19.8, 8.3, 20.8, 7.6)):
            cr.move_to(x0 * u, y0 * u); cr.line_to(x1 * u, y1 * u)
        cr.stroke()


def treble_said(level):
    return _("Höhen absenken aus") if level == 0 else _("Höhen absenken, Stufe {n}").format(n=level)


class TrebleKnob(BassKnob):
    """Card 109573d2: the treble cut – a fast wave at the top, an arrow pointing down under it (the same as Symbol.Treble)."""

    def _draw(self, _area, cr, w, _h):
        import cairo
        c = self.get_color(); cr.set_source_rgba(c.red, c.green, c.blue, c.alpha)
        u = w / 24
        cr.set_line_width(1.8 * u); cr.set_line_cap(cairo.LINE_CAP_ROUND); cr.set_line_join(cairo.LINE_JOIN_ROUND)
        pts = [(3, 7), (5, 4.5), (7, 7), (9, 4.5), (11, 7), (13, 4.5), (15, 7), (17, 4.5), (19, 7), (21, 4.5)]
        cr.move_to(pts[0][0] * u, pts[0][1] * u)
        for x, y in pts[1:]:
            cr.line_to(x * u, y * u)
        cr.stroke()
        cr.move_to(12 * u, 10 * u); cr.line_to(12 * u, 20 * u); cr.move_to(8 * u, 16 * u); cr.line_to(12 * u, 20 * u); cr.line_to(16 * u, 16 * u)
        cr.stroke()


class BassButton(Gtk.Button):
    """Card 88a28fb0 (Olaf 14.10.: „den bassboost sollte man irgendwie noch im player drinnen haben“): a click turns it on –
    Aus → 1 → 2 → 3 → Aus –, a right click or long press opens Aus · 1 · 2 · 3. The step small at the knob, lit while on.
    The same value as in the settings."""

    KIND, TITLE, SAID, KNOB = "bass", "Bassverstärkung", staticmethod(bass_said), BassKnob

    def __init__(self, player, save, flash):
        super().__init__(css_classes=["flat", "circular", "np-button", "np-bass"], tooltip_text=_(self.TITLE))
        self.player, self.save, self.flash = player, save, flash
        over = Gtk.Overlay(); self.knob = self.KNOB(); over.set_child(self.knob)
        self.step = Gtk.Label(css_classes=["np-bass-step"], halign=Gtk.Align.END, valign=Gtk.Align.END)
        over.add_overlay(self.step); self.set_child(over)
        self.connect("clicked", lambda *_: self.choose((self.level() + 1) % 4, True))
        right = Gtk.GestureClick(button=3); right.connect("pressed", lambda *_: self.menu())
        hold = Gtk.GestureLongPress(); hold.connect("pressed", lambda *_: self.menu())
        self.add_controller(right); self.add_controller(hold)
        self.show_level()

    def level(self):
        return getattr(self.player, self.KIND)

    def choose(self, level, flash=False):
        getattr(self.player, "set_" + self.KIND)(level); self.save(level)
        if flash:
            self.flash(self.SAID(level))

    def menu(self):
        pop = Gtk.Popover(); box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2, margin_top=6, margin_bottom=6, margin_start=6, margin_end=6)
        box.append(Gtk.Label(label=_(self.TITLE), css_classes=["caption", "dim-label"], xalign=0, margin_start=6, margin_bottom=4))
        first = None
        for i, text in enumerate((_("Aus"), "1", "2", "3")):
            b = Gtk.CheckButton(label=text, active=self.level() == i, group=first)
            first = first or b
            b.connect("toggled", lambda b, i=i: b.get_active() and (self.choose(i), pop.popdown()))
            box.append(b)
        pop.set_child(box); pop.set_parent(self); pop.connect("closed", lambda p: GLib.idle_add(p.unparent)); pop.popup()

    def show_level(self):
        level = self.level()
        self.step.set_label(str(level) if level else "")
        (self.add_css_class if level else self.remove_css_class)("np-on")
        self.knob.set_opacity(1.0 if level else 0.85); self.knob.queue_draw()
        self.update_property([Gtk.AccessibleProperty.LABEL], [self.SAID(level)])


class TrebleButton(BassButton):
    """Card 109573d2: the treble cut beside the bass knob, the same behaviour."""
    KIND, TITLE, SAID, KNOB = "treble", "Höhen absenken", staticmethod(treble_said), TrebleKnob


class NowPlaying(Gtk.Overlay):
    def sync_star(self):
        t = self.player.current
        from .window import PRIVAT
        web = PRIVAT is not None and PRIVAT and self.player.server is getattr(PRIVAT, "WEB", None)
        self.to_server.set_visible(bool(t) and bool(web))
        on = bool(t and t.favorite)
        self.star.set_visible(bool(t) and hasattr(getattr(self.player, "server", None), "set_favorite"))
        self.star.get_child().set_from_icon_name("starred-symbolic" if on else "non-starred-symbolic")
        tip = _("Aus Lieblingstiteln entfernen") if on else _("Zu Lieblingstiteln")
        self.star.set_tooltip_text(tip); self.star.update_property([Gtk.AccessibleProperty.LABEL], [tip])
        (self.star.add_css_class if on else self.star.remove_css_class)("favorite")

    def _open_artist(self):
        t = self.player.current
        if not t or not t.artist or getattr(self.player, "loading", False):
            return
        self.window.close_now_playing()
        self.window.open_credit(t.artist)

    def __init__(self, window):
        super().__init__(css_classes=["now-playing"])
        self.window, self.player = window, window.player
        self.backdrop = Gtk.Picture(content_fit=Gtk.ContentFit.COVER, can_shrink=True, css_classes=["np-backdrop"])
        self.set_child(self.backdrop)
        shade = Gtk.Box(css_classes=["np-shade"], hexpand=True, vexpand=True)
        self.add_overlay(shade)

        body = Gtk.Box(spacing=60, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, margin_start=60, margin_end=60)
        left = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10, valign=Gtk.Align.CENTER); self._left = left
        # Centred over the controls – smaller in low windows, it stood flush left over the wider row (Michelle 11.11.).
        self.cover = Cover(420, 14); self.cover.add_css_class("np-cover"); self.cover.set_halign(Gtk.Align.CENTER); left.append(self.cover)
        self.title = Gtk.Label(xalign=0, css_classes=["np-title"], ellipsize=Pango.EllipsizeMode.END, max_width_chars=30, margin_top=18)
        self.artist = Gtk.Label(xalign=0, css_classes=["np-artist"], ellipsize=Pango.EllipsizeMode.END, max_width_chars=40)
        left.append(self.title); left.append(self.artist)
        # Card 675bbc17 (Apple Books): the chapter playing and what is left of it, under the author.
        self.chapter_line = Gtk.Label(xalign=0, css_classes=["np-chapter"], ellipsize=Pango.EllipsizeMode.END, max_width_chars=40, visible=False)
        left.append(self.chapter_line)
        # Michelle 12.11. (gap 36, like Android): the artist opens the artist's page.
        go = Gtk.GestureClick(); go.connect("released", lambda *_a: self._open_artist()); self.artist.add_controller(go)
        self.artist.set_cursor(Gdk.Cursor.new_from_name("pointer")); self.artist.set_tooltip_text(_("Zum Interpreten"))
        self.progress = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 0, 1, 0.001)
        self.progress.set_draw_value(False); self.progress.add_css_class("np-progress")
        self.progress.connect("change-value", lambda s, sc, v: (self.player.seek(v), False)[1])
        left.append(self.progress)
        times = Gtk.Box()
        self.pos = Gtk.Label(css_classes=["np-time"], xalign=0, hexpand=True); self.left = Gtk.Label(css_classes=["np-time"], xalign=1)
        times.append(self.pos); times.append(self.left); left.append(times)
        controls = Gtk.Box(spacing=26, halign=Gtk.Align.CENTER, margin_top=8)

        def button(icon, tip, cb, css="np-button"):
            # Michelle 11.11. (b1768b44): the theme drew the transport small (~12–16 px) beside the 24 px bass knob – sizes now set:
            # transport 28, play 44, the knobs 24 (Music: the transport is the strongest, play the biggest).
            b = Gtk.Button(child=Gtk.Image(icon_name=icon, pixel_size=44 if css == "np-play" else 28), tooltip_text=tip,
                           css_classes=["flat", "circular", css], valign=Gtk.Align.CENTER)
            # After holding to scrub (gap 38) the release is no skip.
            b.connect("clicked", lambda *_: None if getattr(b, "held", False) or time.monotonic() < getattr(b, "held_until", 0) else cb())
            b.update_property([Gtk.AccessibleProperty.LABEL], [tip])
            controls.append(b); return b
        self.shuffle = button("media-playlist-shuffle-symbolic", _("Zufall"), self.player.toggle_shuffle)
        # Card c16e4957: ⟲15 / 15⟳ for podcasts and audio books (the symbols follow in _changed).
        back = button("media-skip-backward-symbolic", _("Zurück"), self.player.backward)
        self.play = button("media-playback-start-symbolic", _("Wiedergabe"), self.player.toggle, "np-play")
        ahead = button("media-skip-forward-symbolic", _("Weiter"), self.player.forward)
        self.back, self.ahead = back, ahead
        # Michelle 12.11. (gap 38, like Android and Music): held down, ⏮ / ⏭ scrub through the title instead of skipping.
        for b, step in ((back, -1), (ahead, 1)):
            self._scrub_on(b, step)
        self.repeat = button("media-playlist-repeat-symbolic", _("Wiederholen"), self.player.cycle_repeat)
        self.bass = BassButton(self.player, lambda level: window.app._set("bass", level), self._flash)
        controls.append(self.bass)
        self.treble = TrebleButton(self.player, lambda level: window.app._set("hoehen", level), self._flash)
        controls.append(self.treble)
        # Michelle 12.11.: the knobs sat higher than ⏮ ▶ ⏭ – every control centred on the row's middle.
        for knob in (self.bass, self.treble):
            knob.set_valign(Gtk.Align.CENTER)
        left.append(controls)
        vol = Gtk.Box(spacing=8, margin_top=10)
        vol.append(Gtk.Image.new_from_icon_name("audio-volume-low-symbolic"))
        self.volume = VolumeScale(self.player, label100=True, hexpand=True)
        self.volume.set_margin_bottom(8)        # room for "100 %" under the mark
        vol.append(self.volume); vol.append(Gtk.Image.new_from_icon_name("audio-volume-high-symbolic"))
        left.append(vol)
        # Card 437eb092: the level, when switched on in the settings.
        self.meter = Gtk.Box(spacing=8, margin_start=26, margin_end=26, css_classes=["np-meter"], visible=self.player.meter)
        self.meter.append(Gtk.Label(label=_("Pegel"), css_classes=["caption"])); self.meter.append(LevelMeter(self.player))
        left.append(self.meter)
        # Like Music's full-screen player: lyrics, queue and the title's menu at hand (Michelle 11.11., b1768b44).
        extras = Gtk.Box(spacing=18, halign=Gtk.Align.CENTER, margin_top=6)
        self.lyrics_on = True
        self.lyrics_btn = Gtk.ToggleButton(child=Gtk.Image(icon_name="chat-bubble-text-symbolic", pixel_size=20),
                                           active=False, sensitive=False, tooltip_text=_("Liedtext"), css_classes=["flat", "circular", "np-extra"])
        self.lyrics_btn.update_property([Gtk.AccessibleProperty.LABEL], [_("Liedtext")])
        self.lyrics_btn.connect("toggled", self._toggle_lyrics)
        queue = Gtk.Button(child=Gtk.Image(icon_name="view-list-bullet-symbolic", pixel_size=20), tooltip_text=_("Als Nächstes"),
                           css_classes=["flat", "circular", "np-extra"])
        queue.update_property([Gtk.AccessibleProperty.LABEL], [_("Als Nächstes")])
        queue.connect("clicked", lambda *_: (window.close_now_playing(), window.queue_btn.set_active(True)))
        more = Gtk.Button(child=Gtk.Image(icon_name="view-more-horizontal-symbolic", pixel_size=20), tooltip_text=_("Mehr"),
                          css_classes=["flat", "circular", "np-extra"])
        more.update_property([Gtk.AccessibleProperty.LABEL], [_("Mehr")])
        more.connect("clicked", lambda b: self.player.current and window.track_menu(b, b.get_width() / 2, b.get_height(), [self.player.current], None))
        # Gap 37 (like Android's full player): ★ for the playing title.
        self.star = Gtk.Button(child=Gtk.Image(icon_name="non-starred-symbolic", pixel_size=20), tooltip_text=_("Zu Lieblingstiteln"),
                               css_classes=["flat", "circular", "np-extra"])
        self.star.update_property([Gtk.AccessibleProperty.LABEL], [_("Zu Lieblingstiteln")])
        self.star.connect("clicked", lambda *_a: self.player.current and window._toggle_favorite([self.player.current]))
        # Gap 39 (like Android's „Aa“): the lyrics larger – kept.
        self.big_btn = Gtk.ToggleButton(label="Aa", active=bool(window.app._setting("liedtext-gross", False)), sensitive=False,
                                        tooltip_text=_("Größerer Liedtext"), css_classes=["flat", "circular", "np-extra"])
        self.big_btn.update_property([Gtk.AccessibleProperty.LABEL], [_("Größerer Liedtext")])
        self.big_btn.connect("toggled", self._toggle_big)
        # Gap 41 (like Android): where the sound goes – the system's choice or one of the outputs.
        out = Gtk.MenuButton(child=Gtk.Image(icon_name="audio-speakers-symbolic", pixel_size=20), tooltip_text=_("Ausgabegerät"),
                             css_classes=["flat", "circular", "np-extra"])
        out.update_property([Gtk.AccessibleProperty.LABEL], [_("Ausgabegerät")])
        out_pop = Gtk.Popover(); out.set_popover(out_pop)
        out_pop.connect("show", lambda *_a: self._fill_outputs(out_pop))
        # Gap 42 (like Android): a title from the net that plays – onto this computer and, with the LiDio-Lader, the server.
        self.to_server = Gtk.Button(child=Gtk.Image(icon_name="lidio-computer-upload-symbolic", pixel_size=20), visible=False,
                                    tooltip_text=_("Auf den Server übertragen"), css_classes=["flat", "circular", "np-extra"])
        self.to_server.update_property([Gtk.AccessibleProperty.LABEL], [_("Auf den Server übertragen")])

        def send(*_a):
            from .window import PRIVAT_UI
            if self.player.current is not None and PRIVAT_UI is not None:
                PRIVAT_UI.load_all(window, [self.player.current])
        self.to_server.connect("clicked", send)
        # Card c16e4957: Apple Podcasts' speed and sleep timer – only for spoken word.
        from .spokenui import SleepButton, SpeedButton
        self.speed_btn = SpeedButton(self.player, css=("flat", "circular", "np-extra"))
        from .spokenui import current_chapter_end
        self.sleep_btn = SleepButton(window.app.sleep, css=("flat", "circular", "np-extra"), size=20, chapter_end=lambda: current_chapter_end(self.player))
        # Card 02e36a5c: the chapters, like Apple Books.
        from .spokenui import ChapterButton
        self.chapter_btn = ChapterButton(self.player, css=("flat", "circular", "np-extra"), size=20)
        # Card fa7c0a73: the bookmark at the place playing.
        from .spokenui import bookmark_button
        self.bookmark_btn = bookmark_button(lambda: (lambda t: t and self._flash(t))(window.set_bookmark()), css=("flat", "circular", "np-extra"), size=20)
        for b in (self.speed_btn, self.sleep_btn, self.chapter_btn, self.bookmark_btn, self.star, self.lyrics_btn, self.big_btn, out, self.to_server, queue, more):
            extras.append(b)
        left.append(extras)
        body.append(left)

        self.lyrics = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=14, width_request=460, margin_top=200, margin_bottom=260)
        self.lyrics_scroll = Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER, min_content_width=460, min_content_height=520,
                                                css_classes=["np-lyrics"], visible=False)
        self.lyrics_scroll.set_child(self.lyrics)
        if window.app._setting("liedtext-gross", False):
            self.lyrics_scroll.add_css_class("big")
        body.append(self.lyrics_scroll)
        self.add_overlay(body)

        from .window import PRIVAT
        if PRIVAT:
            # Optional extension: a music video for the title.
            vid = Gtk.Button(icon_name="video-display-symbolic", tooltip_text=_("Musikvideo"), css_classes=["circular", "np-close"],
                             halign=Gtk.Align.END, valign=Gtk.Align.START, margin_end=18, margin_top=18)
            from .window import PRIVAT_UI
            vid.connect("clicked", lambda *_: self.player.current and PRIVAT_UI.VideoWindow(window, self.player.current).present())
            self.add_overlay(vid)
        # The bass step, shown for a moment when it changes (the window's toasts sit under this view).
        self.notice = Gtk.Label(css_classes=["osd", "np-notice"], halign=Gtk.Align.CENTER, valign=Gtk.Align.START, margin_top=24, visible=False)
        self.add_overlay(self.notice); self._notice_off = 0
        close = Gtk.Button(icon_name="go-down-symbolic", tooltip_text=_("Schließen (Esc)"), css_classes=["circular", "np-close"],
                           halign=Gtk.Align.START, valign=Gtk.Align.START, margin_start=18, margin_top=18)
        close.connect("clicked", lambda *_: window.close_now_playing())
        self.add_overlay(close)
        self._sync = False
        self._labels = []
        self.add_tick_callback(self._fit_cover)
        self.player.listeners.append(self._changed)
        self._changed("track")

    def _spoken_look(self):
        """Card c16e4957: spoken word has ⟲15 / 15⟳, speed and sleep timer; order, the sound knobs and lyrics belong to the music."""
        from .spokenui import jump_look, show_jump
        spoken = self.player.spoken()
        back, ahead = jump_look(self.player)
        show_jump(self.back, back, self.back.get_child()); show_jump(self.ahead, ahead, self.ahead.get_child())
        for w in (self.shuffle, self.repeat, self.bass, self.treble, self.lyrics_btn, self.big_btn):
            w.set_visible(not spoken)
        if spoken and self.lyrics_scroll.get_visible():
            self.lyrics_btn.set_active(False)
        self.speed_btn.set_visible(spoken); self.sleep_btn.set_visible(spoken); self.bookmark_btn.set_visible(spoken)
        self.speed_btn.refresh(); self.sleep_btn.refresh(); self.chapter_btn.refresh()

    def _flash(self, text):
        self.notice.set_label(text); self.notice.set_visible(True)
        if self._notice_off:
            GLib.source_remove(self._notice_off)
        self._notice_off = GLib.timeout_add(1500, self._unflash)

    def _unflash(self):
        self.notice.set_visible(False); self._notice_off = 0
        return False

    def _changed(self, what):
        if what == "spectrum":
            return
        if what == "bass":
            self.bass.show_level(); self.treble.show_level(); return
        if what == "meter":
            self.meter.set_visible(self.player.meter); return
        if what == "sleep":
            self.sleep_btn.refresh(); return
        if what == "rate":
            self.speed_btn.refresh(); return
        if what in ("track", "spoken"):
            self._spoken_look()
        p, t = self.player, self.player.current
        self._sync = True
        show_play_state(self.play, p)
        for b, on in ((self.shuffle, p.shuffle), (self.repeat, p.repeat != REPEAT_OFF)):
            (b.add_css_class if on else b.remove_css_class)("np-on")
        # The image itself changes its symbol – set_icon_name made a new, small one (Michelle 11.11.).
        self.repeat.get_child().set_from_icon_name("media-playlist-repeat-song-symbolic" if p.repeat == REPEAT_ONE else "media-playlist-repeat-symbolic")
        self._sync = False
        if what == "loading" and t:
            failed = p.load_failed if p.loading else None
            self.artist.set_text(reason_text(failed) if failed else " — ".join(x for x in (t.artist, t.album) if x))
        if what in ("track", "state", "live", "loading") and t and p.live():
            from .radioui import live_lines
            title, line = live_lines(p)
            self.title.set_text(title); self.artist.set_text(line)
            if what in ("live", "loading"):
                return
        if what in ("track", "state") and t:
            self.sync_star()
            if not p.live():
                self.title.set_text(t.title); self.artist.set_text(" — ".join(x for x in (t.artist, t.album) if x))
            url = p.server.cover_url(t.cover_id, 900) if t.cover_id and p.server else None
            self.cover.show(url)
            self.backdrop.set_paintable(None)
            if url:
                load(url, lambda tex: self.backdrop.set_paintable(tex) if self.player.current is t else None)

    COVER_MAX, COVER_MIN = 420, 160

    def _fit_cover(self, *_a):
        """Michelle 11.11. (b1768b44): the cover stood at 420 px – at 768 px window height it was cut at the top and the new row
        below stuck to the edge, at 720 the row was gone. The cover takes what the rest leaves (measured, so big text counts).
        A tick while shown: only when the size changed does anything happen."""
        width, height = self.get_width(), self.get_height()
        if (width, height) == getattr(self, "_fitted", None) or height <= 0:
            return True
        self._fitted = (width, height)
        rest = self._left.measure(Gtk.Orientation.VERTICAL, -1)[0] - self.cover.get_size_request()[1]
        size = int(max(self.COVER_MIN, min(self.COVER_MAX, height - rest - 48, width * 0.42)))
        if abs(size - self.cover.get_size_request()[1]) > 2:
            self.cover.resize(size)
            self._fitted = None          # measure again once the new size is laid out
        return True

    def _toggle_lyrics(self, btn):
        if getattr(self, "_lyrics_sync", False):
            return
        self.lyrics_on = btn.get_active()
        self.lyrics_scroll.set_visible(getattr(self, "_lines", False) and self.lyrics_on)

    def _scrub_on(self, b, step):
        hold = Gtk.GestureLongPress(delay_factor=1.0)
        state = {"timer": 0}

        def tick():
            p = self.player
            if not p.current:
                return False
            state["n"] = state.get("n", 0) + 1
            # Faster the longer it is held: 3 s, later 8 s of music every 0.2 s.
            jump = 3 if state["n"] < 10 else 8
            p.seek(max(0, min(p.length() - 1, p.position() + step * jump)))
            return True

        def pressed(*_a):
            state.update(n=0); b.held = True
            b.add_css_class("np-on")
            state["timer"] = GLib.timeout_add(200, tick); tick()

        def stop(*_a):
            if state["timer"]:
                GLib.source_remove(state["timer"]); state["timer"] = 0
            b.remove_css_class("np-on")
            # The release that ends a hold is no skip – whether GTK reports it before or after this.
            b.held = False; b.held_until = time.monotonic() + 0.4
        hold.connect("pressed", pressed); hold.connect("end", stop); hold.connect("cancelled", stop)
        b.add_controller(hold)

    def _fill_outputs(self, pop):
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        col.append(Gtk.Label(label=_("Ausgabegerät"), xalign=0, css_classes=["dim", "caption"], margin_start=8, margin_top=4, margin_bottom=4))
        current = getattr(self.player, "output_name", None)
        first = None
        try:
            outs = self.player.outputs()
        except Exception:      # noqa: BLE001 – then only the system's choice
            outs = []
        for name, dev in [(_("Wie im System eingestellt"), None)] + outs:
            b = Gtk.CheckButton(label=name, group=first, active=(name == current) if dev is not None else current is None, margin_start=4)
            first = first or b
            b.connect("toggled", lambda btn, dev=dev: btn.get_active() and (pop.popdown(), self.player.set_output(dev)))
            col.append(b)
        pop.set_child(col)

    def _toggle_big(self, b):
        on = b.get_active()
        self.window.app._set("liedtext-gross", on)
        (self.lyrics_scroll.add_css_class if on else self.lyrics_scroll.remove_css_class)("big")

    def _share_line(self, text):
        """Gap 40 (like Android): a line held / right-clicked – copied with artist and title, ready to paste."""
        t = self.player.current
        body = f"„{text}“" + (f"\n— {t.artist}, „{t.title}“" if t else "")
        self.window.get_clipboard().set(body)
        self._flash(_("Zeile kopiert"))

    def show_lyrics(self, lines):
        while (c := self.lyrics.get_first_child()) is not None:
            self.lyrics.remove(c)
        self._labels = []
        self._lines = bool(lines)
        self.lyrics_scroll.set_visible(bool(lines) and self.lyrics_on)
        # Michelle 11.11.: „Liedtext“ stood lit with no text to see – lit only while it shows, dim without a text (like Music).
        self._lyrics_sync = True
        self.lyrics_btn.set_active(bool(lines) and self.lyrics_on)
        self.lyrics_btn.set_sensitive(bool(lines)); self.big_btn.set_sensitive(bool(lines))
        self._lyrics_sync = False
        for ms, text in lines or []:
            l = Gtk.Label(label=text or "♪", xalign=0, wrap=True, css_classes=["np-line"], max_width_chars=22, width_chars=22, hexpand=True)
            if ms is not None:
                click = Gtk.GestureClick(); click.connect("released", lambda *_, ms=ms: self.player.seek(ms / 1000)); l.add_controller(click)
            if text:
                share = Gtk.GestureClick(button=3); share.connect("pressed", lambda *_a, text=text: self._share_line(text)); l.add_controller(share)
                hold = Gtk.GestureLongPress(); hold.connect("pressed", lambda *_a, text=text: self._share_line(text)); l.add_controller(hold)
            self.lyrics.append(l); self._labels.append((ms, l))

    def tick(self):
        p = self.player
        if not p.current:
            return
        if p.live():
            # Card af556d77: a station has no time – the bar full, LIVE instead of the times.
            self.progress.set_range(0, 1); self.progress.set_value(1)
            self.pos.set_text(_("LIVE")); self.left.set_text(""); self.chapter_line.set_visible(False)
            return
        pos, length = p.position(), p.length()
        from .spokenui import current_chapter_line
        line = current_chapter_line(p)
        if line != self.chapter_line.get_label():
            self.chapter_line.set_label(line)
        self.chapter_line.set_visible(bool(line))
        self.progress.set_range(0, max(1, length)); self.progress.set_value(pos)
        from .window import clock
        self.pos.set_text(clock(pos)); self.left.set_text("-" + clock(length - pos))
        for i, (ms, l) in enumerate(self._labels):
            nxt = self._labels[i + 1][0] if i + 1 < len(self._labels) else None
            now = ms is not None and ms <= pos * 1000 + 250 and (nxt is None or nxt > pos * 1000 + 250)
            if now and not l.has_css_class("now"):
                l.add_css_class("now")
                ok, rect = l.compute_bounds(self.lyrics)
                if ok:
                    adj = self.lyrics_scroll.get_vadjustment(); adj.set_value(max(0, rect.get_y() - adj.get_page_size() / 3))
            elif not now:
                l.remove_css_class("now")
