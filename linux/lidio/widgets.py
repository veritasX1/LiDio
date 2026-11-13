"""Small pieces the pages share: where a title is (computer, server, waiting, loading – like the Android app, card 2aaf09ce),
the download button of albums and playlists, horizontal rows of tiles."""
import math
import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Gdk", "4.0"); gi.require_version("Gsk", "4.0"); gi.require_version("Graphene", "1.0")
from gi.repository import GLib, Gdk, Graphene, Gsk, Gtk, Pango
from .i18n import _


class Ring(Gtk.DrawingArea):
    """A filling circle for the title that loads; a calm dotted one for those that wait."""

    def __init__(self, size=18):
        super().__init__(content_width=size, content_height=size, valign=Gtk.Align.CENTER)
        self.progress, self.waiting = 0.0, False
        self.set_draw_func(self._draw)

    def set(self, progress=None, waiting=False):
        self.progress, self.waiting = progress or 0.0, waiting
        self.queue_draw()

    def _draw(self, area, cr, w, h):
        color = self.get_color()
        r = min(w, h) / 2 - 1.5
        cr.set_line_width(2)
        if self.waiting:
            cr.set_source_rgba(color.red, color.green, color.blue, 0.45)
            for i in range(12):
                a = i * math.pi / 6
                cr.arc(w / 2 + r * math.cos(a), h / 2 + r * math.sin(a), 0.9, 0, 2 * math.pi); cr.fill()
            return
        cr.set_source_rgba(color.red, color.green, color.blue, 0.2)
        cr.arc(w / 2, h / 2, r, 0, 2 * math.pi); cr.stroke()
        cr.set_source_rgba(0.98, 0.18, 0.28, 1)        # LiDio red
        cr.arc(w / 2, h / 2, r, -math.pi / 2, -math.pi / 2 + 2 * math.pi * max(0.02, self.progress)); cr.stroke()


def _luminance(rgb):
    def lin(c):
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = (lin(c) for c in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = sorted((_luminance(a), _luminance(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def saturate(rgb, sat=1.5):
    """The glass's own colour boost (saturation 1.5), so the measurement sees what the glass shows."""
    r, g, b = rgb
    y = 0.2126 * r + 0.7152 * g + 0.0722 * b
    return tuple(min(1.0, max(0.0, y + (c - y) * sat)) for c in (r, g, b))


def glass_tint_alpha(behind, dark, need=4.5):
    """Michelle 11.11. (card e10b7a49): „LiDio“ had 4.37:1 over a pink cover with the fixed tint. The tint is made just strong
    enough that the capsule's text (white on dark glass, black on light) keeps [need]:1 over what is behind – at least the
    Android's tint (0.30 dark, 0.35 light), at most 0.92 so the glass stays glass."""
    tint, text = ((44 / 255, 44 / 255, 46 / 255), (1, 1, 1)) if dark else ((1, 1, 1), (0, 0, 0))
    # Olaf 11.11. („ist ein bisschen wenig glas unter ubuntu“, card a9a752f0): from Android's light tint (0.30/0.35) up, only as
    # far as the writing needs – the fixed 0.62/0.66 made the capsule look nearly solid.
    a = 0.30 if dark else 0.35
    while a < 0.92:
        mixed = tuple(a * t + (1 - a) * c for t, c in zip(tint, behind))
        if contrast(text, mixed) >= need:
            return a
        a += 0.02
    return 0.92


def places_sentence(computer, server, net="absent", loading=False):
    """Card 5f02495f: the three places in words – "Auf diesem Computer und im Netz, nicht auf dem Server" (True/False/None = not
    checked; net None and no net at all are told apart by the caller passing net="absent")."""
    names = ([] if loading else [(computer, _("auf diesem Computer"))]) + [(server, _("auf dem Server"))] + ([] if net == "absent" else [(net, _("im Netz"))])

    def join(items):
        return items[0] if len(items) == 1 else ", ".join(items[:-1]) + _(" und ") + items[-1]
    yes = [n for h, n in names if h is True]; no = [n for h, n in names if h is False]; unknown = [n for h, n in names if h is None]
    # Michelle 11.11.: several missing ones read "weder … noch …" – "nicht auf diesem Computer und auf dem Server" was misleading.
    neither = [_("nicht {places}", places=no[0])] if len(no) == 1 else [_("weder {first}", first=no[0]) + "".join(_(" noch {place}", place=n) for n in no[1:])] if no else []
    # Michelle 11.11.: the unknown ones apart („nicht geprüft: Server und Netz“), not to be read as part of „auf …“.
    shorts = {_("auf diesem Computer"): _("Computer"), _("auf dem Server"): _("Server"), _("im Netz"): _("Netz")}
    parts = ([_("wird auf diesen Computer geladen")] if loading else []) + ([join(yes)] if yes else []) + neither + \
        ([_("nicht geprüft: {places}", places=join([shorts.get(n, n) for n in unknown]))] if unknown else [])
    text = ", ".join(parts)
    return text[:1].upper() + text[1:]


def load_icon():
    """Olaf 12.11. („ich muss … immer die möglichkeit haben die lieder herunterzuladen“ – the grey computer was not seen as a
    button): an unmistakable ↓ in LiDio's red, like Android's, where a title can be loaded."""
    img = Gtk.Image(icon_name="folder-download-symbolic", valign=Gtk.Align.CENTER)
    img.add_css_class("place"); img.add_css_class("have")
    return img


def place_icon(icon, have):
    """One of the three: red when the title is there, grey when not (or not known)."""
    img = Gtk.Image(icon_name=icon, valign=Gtk.Align.CENTER)
    img.add_css_class("place"); img.add_css_class("have" if have is True else "lacks")
    return img


class Places(Gtk.Box):
    """Olaf 11.11.2026 (card 5f02495f), like the Android app: always three symbols at the end of a title's row – computer · server ·
    net. Red = there, grey = not. The first slot is given by the caller (it may be a button that loads, or a ring)."""

    def __init__(self, computer, server, net="absent"):
        super().__init__(spacing=2, valign=Gtk.Align.CENTER, css_classes=["places"])
        self.slot = Gtk.Box(valign=Gtk.Align.CENTER); self.append(self.slot)
        self.server_icon = place_icon("lidio-server-symbolic", server); self.append(self.server_icon)
        self.net_icon = None if net == "absent" else place_icon("lidio-cloud-symbolic", net)
        if self.net_icon is not None:
            self.append(self.net_icon)
        self.computer, self.server, self.net = computer, server, net
        self.say()

    def set_server(self, have):
        """Card b226dc81: once the server has answered – red when it has the title, grey when not."""
        new = place_icon("lidio-server-symbolic", have)
        self.insert_child_after(new, self.server_icon); self.remove(self.server_icon); self.server_icon = new
        self.server = have; self.say()

    def set_server_widget(self, widget, have):
        """Card 2cdb3715: the server's place as a widget of its own – a ring while the Lader loads it, a button after a failure."""
        self.insert_child_after(widget, self.server_icon); self.remove(self.server_icon); self.server_icon = widget
        self.server = have; self.say()

    def set_first(self, widget, have):
        while (c := self.slot.get_first_child()) is not None:
            self.slot.remove(c)
        self.slot.append(widget); self.computer = have; self.say()

    def say(self):
        text = places_sentence(self.computer, self.server, self.net, getattr(self, "loading", False))
        # Card 2cdb3715: what the LiDio-Lader is doing with it, said too (not only shown by a ring).
        if getattr(self, "server_note", ""):
            text += ", " + self.server_note
        self.set_tooltip_text(text)
        self.update_property([Gtk.AccessibleProperty.LABEL], [text])


class Where(Places):
    """A title from the own server: computer (red when here, grey button that loads it, ring while it loads or waits) ·
    server (red) · net (not checked, LiDio privat only)."""

    def __init__(self, offline, track, server_getter, net="absent"):
        server = server_getter()
        on_server = None if getattr(server, "kind", "") == "local" else True
        super().__init__(False, on_server, net)
        self.offline, self.track = offline, track
        self.stack = Gtk.Stack(valign=Gtk.Align.CENTER, transition_type=Gtk.StackTransitionType.CROSSFADE)
        self.stack.add_named(place_icon("lidio-computer-symbolic", True), "local")
        load = Gtk.Button(css_classes=["flat", "place-button"], tooltip_text=_("Auf diesen Computer laden"))
        load.set_child(load_icon())
        load.update_property([Gtk.AccessibleProperty.LABEL], [_("Auf diesen Computer laden")])
        load.connect("clicked", lambda *_: offline.download([track]))
        self.stack.add_named(load, "server")
        self.ring = Ring(16); self.stack.add_named(self.ring, "ring")
        self.set_first(self.stack, False)
        self.update()

    def update(self):
        s = self.offline.state(self.track)
        if s == "local":
            self.stack.set_visible_child_name("local")
        elif s in ("loading", "waiting"):
            self.ring.set(self.offline.live.get(self.track.id), waiting=s == "waiting")
            self.stack.set_visible_child_name("ring")
        else:
            self.stack.set_visible_child_name("server")
        self.computer, self.loading = s == "local", s in ("loading", "waiting")
        self.say()


class DownloadButton(Gtk.Button):
    """Album and playlist: load everything onto this computer. Shows how many are there; while loading a click asks to stop."""

    def __init__(self, window, tracks):
        super().__init__(css_classes=["flat", "circular", "download-button"], valign=Gtk.Align.CENTER)
        self.window, self.tracks = window, tracks
        self.ring = Ring(22)
        self.connect("clicked", self._clicked)
        self.update()

    def update(self):
        off = self.window.app.offline
        ids = {t.id for t in self.tracks}
        there = sum(1 for i in ids if i in off.index)
        busy = any(i in off.waiting or i in off.live for i in ids)
        total = len(ids)
        if busy:
            done = there + sum(off.live.get(i, 0) for i in ids)
            self.ring.set(done / max(1, total)); self.set_child(self.ring)
            tip = _("Wird geladen – {there} von {total}. Klicken zum Stoppen.", there=there, total=total)
        elif total and there == total:
            self.set_icon_name("object-select-symbolic"); tip = _("Alle {total} Titel auf diesem Computer", total=total)
        else:
            self.set_icon_name("folder-download-symbolic"); tip = _("Auf diesem Computer laden") + (_(" ({there} von {total} schon da)", there=there, total=total) if there else "")
        self.set_tooltip_text(tip)
        self.update_property([Gtk.AccessibleProperty.LABEL], [tip])

    def _clicked(self, *_a):
        import gi
        gi.require_version("Adw", "1")
        from gi.repository import Adw
        off = self.window.app.offline
        ids = {t.id for t in self.tracks}
        if any(i in off.waiting or i in off.live for i in ids):
            d = Adw.AlertDialog(heading=_("Laden abbrechen?"), body=_("Was schon da ist, bleibt auf diesem Computer."))
            d.add_response("weiter", _("Weiter laden")); d.add_response("stop", _("Laden stoppen"))
            d.set_response_appearance("stop", Adw.ResponseAppearance.DESTRUCTIVE)
            d.connect("response", lambda d, r: off.cancel() if r == "stop" else None)
            d.present(self.window)
        elif all(i in off.index for i in ids):
            # Olaf 12.11.: „ein haken ist eine "entfernen" funktion. sowas darf nicht sein.“ – the tick only shows; removing is in
            # the menu („Download entfernen“, with a question).
            return
        else:
            off.download(self.tracks)


_LAST_SCROLL = [0]


_DIAG = [0, None]
_SCROLLS = []          # (time, |delta| px) of real scrolling, the last half second


def scrolling_on(now):
    """Lasting scrolling only: at least 120 px within 0.5 s. Olaf 13.11. (journal): the MacBook's touchpad, brushed while moving
    the pointer, scrolled the page by single ~25 px steps every few seconds – each switched the glass off for a second."""
    while _SCROLLS and now - _SCROLLS[0][0] > 500_000:
        _SCROLLS.pop(0)
    return sum(d for _t, d in _SCROLLS) >= 120      # how many glass lines were written; what moved last (for them)


def glass_note(text):
    """Olaf 13.11. („es wird noch immer umgeschaltet“, after the scrollbar fix): one line on stderr (the journal) when the glass
    switches or its tint jumps – what caused it, so the next fix is not a guess. At most 200 lines per start."""
    if _DIAG[0] < 200:
        _DIAG[0] += 1
        print("LiDioGlas", text, flush=True)


def note_scroll(adj=None, *_a):
    """A scroller moved (its adjustment's value) – the glass's only sign of real movement (Michelle 12.11., fb4f362e: the overlay
    scrollbar fading out redrew the page ≥ 6 times in 0.25 s and switched the glass off for 1.4 s, though nothing moved).
    Olaf 13.11. („ständig der glas effekt aus und ein …, wenn man die maus bewegt“): with the pointer over a page the overlay
    scrollbars come and the layout changes, and an adjustment reports a „change“ of value that is only the old one kept within the
    new size. It counts only when the value moved while the size stayed (Michelle's guess, made stricter)."""
    if adj is None:
        _LAST_SCROLL[0] = GLib.get_monotonic_time(); return
    now = (adj.get_value(), adj.get_upper(), adj.get_page_size())
    old = getattr(adj, "_lidio_seen", None)
    adj._lidio_seen = now
    if old is None or abs(now[0] - old[0]) < 0.5 or now[1] != old[1] or now[2] != old[2]:
        return
    _LAST_SCROLL[0] = GLib.get_monotonic_time()
    _SCROLLS.append((_LAST_SCROLL[0], abs(now[0] - old[0])))
    _DIAG[1] = (getattr(adj, "_lidio_name", "?"), round(now[0] - old[0], 1), round(now[1]), round(now[2]))


def follow_scroll(scrolled):
    """Lets the glass know when this scroller moves."""
    for which, adj in (("v", scrolled.get_vadjustment()), ("h", scrolled.get_hadjustment())):
        adj._lidio_seen = (adj.get_value(), adj.get_upper(), adj.get_page_size())
        adj._lidio_name = f"{which}:{scrolled.get_name() or type(scrolled.get_child()).__name__ if scrolled.get_child() else '-'}"
        adj.connect("value-changed", note_scroll)
        # a new size alone is no scrolling – but what is seen afterwards starts from it
        for sig in ("notify::upper", "notify::page-size"):
            adj.connect(sig, lambda a, _p: setattr(a, "_lidio_seen", (a.get_value(), a.get_upper(), a.get_page_size())))
    return scrolled


def shelf(children):
    """A horizontal row of tiles that scrolls sideways (Start page, like Music's "Home")."""
    # Michelle 12.11.: a few tiles spread over the whole width – they stand from the left with the same gap, like Music.
    box = Gtk.Box(spacing=18, margin_start=28, margin_end=28, halign=Gtk.Align.START)
    for c in children:
        c.set_hexpand(False)
        box.append(c)
    s = Gtk.ScrolledWindow(vscrollbar_policy=Gtk.PolicyType.NEVER, hscrollbar_policy=Gtk.PolicyType.AUTOMATIC)
    s.set_child(box); s.set_propagate_natural_height(True)
    return follow_scroll(s)


GLOW_SECONDS = 0.7      # how long the red part glows after the sound went over full scale (card 437eb092, Olaf: variant C)


def _rgba(text, alpha=1.0):
    c = Gdk.RGBA(); c.parse(text); c.alpha = alpha
    return c


class VolumeScale(Gtk.Scale):
    """The volume slider (card 437eb092). With the boost on it reaches 300 %: a mark at 100 % and red from there on show where
    overdriving can begin (Olaf: „man soll wissen, ab wann man übersteuert“, like VLC); when the sound really goes over full
    scale, the red part glows for a moment. While it is moved, the value shows in %, and it holds briefly at 100 %."""

    def __init__(self, player, label100=False, **kw):
        super().__init__(orientation=Gtk.Orientation.HORIZONTAL, draw_value=False, **kw)
        self.set_range(0, player.max_volume); self.set_increments(0.01, 0.1)
        self.player, self.label100, self._sync, self._hide, self._hold, self._lit = player, label100, False, 0, 0.0, False
        self.tip = Gtk.Popover(autohide=False, position=Gtk.PositionType.TOP, can_focus=False, has_arrow=False, css_classes=["boost-pct"])
        self.tip_label = Gtk.Label(); self.tip.set_child(self.tip_label); self.tip.set_parent(self)
        self.connect("value-changed", lambda s: None if self._sync else self.player.set_volume(s.get_value()))
        self.connect("change-value", self._moved)          # only what the user does (drag, click, keys, wheel)
        self.connect("destroy", lambda *_: self.tip.unparent())
        self.add_tick_callback(self._tick)
        player.listeners.append(self._changed)
        self._changed("boost")

    def _changed(self, what):
        if what not in ("volume", "boost"):
            return
        self._sync = True
        self.set_range(0, self.player.max_volume); self.set_value(self.player.volume())
        self._sync = False
        self.queue_draw()

    def _tick(self, _w, _clock):
        lit = self.player.boost and GLib.get_monotonic_time() / 1e6 - self.player.clipped_at < GLOW_SECONDS
        if lit != self._lit:
            self._lit = lit; self.queue_draw()
        return GLib.SOURCE_CONTINUE

    def _moved(self, _s, _scroll, value):
        value = max(0.0, min(self.player.max_volume, value))
        now, before = GLib.get_monotonic_time() / 1e6, self.get_value()
        if self.player.boost:
            # Over the mark: it holds at 100 % for a moment, so one feels where the boost begins.
            if (before < 1.0 <= value or before > 1.0 >= value) and abs(value - 1.0) <= 0.08:
                self._hold = now + 0.25
            if now < self._hold and abs(value - 1.0) <= 0.08:
                value = 1.0
        self.tip_label.set_text(f"{round(value * 100)} %")
        (self.tip.add_css_class if value > 1.0 else self.tip.remove_css_class)("over")
        x = self._x(value)
        if x is not None:
            r = Gdk.Rectangle(); r.x, r.y, r.width, r.height = int(x), 0, 1, self.get_height() // 2
            self.tip.set_pointing_to(r)
        self.tip.popup()
        if self._hide:
            GLib.source_remove(self._hide)
        self._hide = GLib.timeout_add(900, self._hide_tip)
        self.set_value(value)
        return True

    def _hide_tip(self):
        self._hide = 0; self.tip.popdown(); return False

    def _track(self):
        rect = self.get_range_rect()
        if rect.width <= 0:
            return None
        s0, s1 = self.get_slider_range()
        knob = max(0, s1 - s0)
        return rect, rect.x + knob / 2, rect.width - knob, (s0, s1)

    def _x(self, value):
        t = self._track()
        if not t:
            return None
        _rect, left, width, _s = t
        return left + width * value / max(0.01, self.player.max_volume)

    def do_snapshot(self, snapshot):
        Gtk.Scale.do_snapshot(self, snapshot)
        if not self.player.boost:
            return
        t = self._track()
        if not t:
            return
        rect, left, width, (s0, s1) = t
        x100, xv, right = self._x(1.0), self._x(self.get_value()), left + width
        y, h = rect.y + rect.height / 2, 5
        red = _rgba("#ff3b30") if self._lit else _rgba("#ff6b6b")
        if self._lit and xv > x100:
            # The glow: a soft red halo round the red part of the track.
            box = Gsk.RoundedRect(); box.init_from_rect(Graphene.Rect().init(x100, y - h / 2, xv - x100, h), h / 2)
            snapshot.append_outset_shadow(box, _rgba("#ff3b30", 0.75), 0, 0, 2, 10)

        def bar(a, b, color):
            # Not over the knob: it stays on top.
            for lo, hi in ((a, min(b, s0)), (max(a, s1), b)):
                if hi > lo:
                    snapshot.append_color(color, Graphene.Rect().init(lo, y - h / 2, hi - lo, h))
        bar(x100, right, _rgba("#ff6b6b", 0.32))
        bar(x100, xv, red)
        fg = self.get_color(); fg.alpha *= 0.85
        if not (s0 <= x100 <= s1):
            snapshot.append_color(fg, Graphene.Rect().init(x100 - 1, y - 8.5, 2, 17))
        if self.label100:
            layout = self.create_pango_layout("100 %")
            layout.set_font_description(Pango.FontDescription.from_string("9"))
            w, _h = layout.get_pixel_size()
            dim = self.get_color(); dim.alpha *= 0.55
            snapshot.save(); snapshot.translate(Graphene.Point().init(x100 - w / 2, y + 9))
            snapshot.append_layout(layout, dim); snapshot.restore()


class LevelMeter(Gtk.DrawingArea):
    """The level under the volume slider (card 437eb092, switchable – Olaf: „sowas gefällt nicht jedem“): what is heard,
    red while it goes over full scale."""

    def __init__(self, player, **kw):
        super().__init__(content_height=4, valign=Gtk.Align.CENTER, hexpand=True, **kw)
        self.player = player
        self.set_draw_func(self._draw)
        self.add_tick_callback(lambda *_: (self.queue_draw(), GLib.SOURCE_CONTINUE)[1])

    def _draw(self, _a, cr, w, h):
        c = self.get_color()
        peak = self.player.peak if self.player.playing else 0.0
        hot = self.player.playing and GLib.get_monotonic_time() / 1e6 - self.player.clipped_at < 0.1
        cr.set_source_rgba(c.red, c.green, c.blue, 0.22); _round(cr, 0, 0, w, h); cr.fill()
        if hot:
            cr.set_source_rgba(1.0, 0.231, 0.188, 1.0)
        else:
            cr.set_source_rgba(c.red, c.green, c.blue, 0.55)
        _round(cr, 0, 0, w * min(1.0, peak), h); cr.fill()


def _round(cr, x, y, w, h):
    r = min(h / 2, w / 2)
    if w <= 0:
        return
    cr.new_sub_path()
    cr.arc(x + w - r, y + r, r, -math.pi / 2, 0); cr.arc(x + w - r, y + h - r, r, 0, math.pi / 2)
    cr.arc(x + r, y + h - r, r, math.pi / 2, math.pi); cr.arc(x + r, y + r, r, math.pi, 3 * math.pi / 2)
    cr.close_path()


_REASON_TEXT = {"offline": "Kein Netz", "unavailable": "Titel nicht verfügbar", "signin": "YouTube verlangt Anmeldung",
                "timeout": "Zeitüberschreitung", "blocked": "Quelle sperrt gerade (zu viele Anfragen)",
                "refused": "Quelle lehnt ab"}


def reason_text(code):
    return _(_REASON_TEXT.get(code, "Titel nicht verfügbar"))


def show_play_state(button, player):
    """Card 567ef35c: the play button while an internet title is fetched – Apple's activity indicator ("Wird geladen"), or,
    when it failed or took too long, a round arrow with the reason ("… – Erneut versuchen"; a click tries again)."""
    if player.loading and not player.load_failed:
        child = button.get_child()
        if not isinstance(child, Gtk.Spinner):
            child = Gtk.Spinner(spinning=True)
            child.update_property([Gtk.AccessibleProperty.LABEL], [_("Wird geladen")])
            button.set_child(child)
        button.set_tooltip_text(_("Wird geladen"))
        button.update_property([Gtk.AccessibleProperty.LABEL], [_("Wird geladen")])
        return
    if player.loading and player.load_failed:
        icon, tip = "view-refresh-symbolic", _("{why} – Erneut versuchen", why=reason_text(player.load_failed))
    elif player.playing:
        icon, tip = "lidio-pause-symbolic", _("Pause")      # filled, like macOS (Michelle 11.11.: the theme's play was hollow)
    else:
        icon, tip = "lidio-play-symbolic", _("Wiedergabe")
    # Olaf 11.11. („das pause symbol springt nach oben links, sobald man abspielt“): set_icon_name made a new image each time, which
    # stood a moment without its size and centring – one image stays, centred, only its symbol changes.
    image = getattr(button, "play_image", None)
    if image is None:
        # The button's own image is kept with its size (the big player's play is 44 px – a new image fell back to 16, Michelle 11.11.).
        child = button.get_child()
        image = child if isinstance(child, Gtk.Image) else Gtk.Image()
        image.set_halign(Gtk.Align.CENTER); image.set_valign(Gtk.Align.CENTER)
        button.play_image = image
    image.set_from_icon_name(icon)
    if button.get_child() is not image:
        button.set_child(image)
    button.set_tooltip_text(tip)
    button.update_property([Gtk.AccessibleProperty.LABEL], [tip])


class GlassBox(Gtk.Box):
    """Liquid Glass like the home screen (Olaf 11.11.2026: „glas effekte wie auf dem home screen … sowohl unter ubuntu als auch
    unter android“): the box shows what lies behind it – [source], a sibling under it, never its own parent – nearly sharp (iOS 27:
    σ 1–2 pt), a little more saturated, under a tint, with a sheen from above and a 0.5 pt light edge. Michelle 11.11. (card
    e10b7a49): the middle stays where it is, only a band along the edge is bent (the lens); the tint follows what is behind, so the
    capsule's text keeps 4.5:1; no second rim from the stylesheet. Any trouble: the old solid colour."""

    LENS = 1.12        # how strongly the edge band bends
    BAND = 0.32        # the band's depth, as a share of the half height
    # Michelle 11.11. (headless, hell/dunkel): σ 2.5 let cover edges run through like a clear window – Kit 27: large 16, small 6.
    BLUR = 10.0

    def __init__(self, source, radius=None, lens=True, blur=None, least_tint=None, **kw):
        super().__init__(**kw)
        # Olaf 11.11. („Seitenleiste durchlaufen: ja“): the sidebar has shelves passing beneath it – their writing must not cross
        # the sidebar's own, so it is blurred more and tinted at least [least_tint] (the capsule stays nearly clear).
        if blur is not None:
            self.BLUR = blur
        self.least_tint = least_tint
        self.radius = radius           # None = a capsule (half the height)
        # Olaf 11.11. („der inhalt hängt beim scrollen hinterher“): the bent band draws the whole content again per frame – only where
        # it shows (the capsule, top and bottom); the tall sidebar goes without.
        self.lens = lens
        self.dark = False
        self.failed = False
        self.source = self.paint = None
        if source is not None:
            self.set_source(source)
        self.tint_alpha = None         # measured from what is behind (None: not yet – the fixed value)
        self._measure_pending = False

    busy = False

    def _calm(self):
        self._calm_timer = None
        self.busy = False
        self._start_fade()
        self.queue_draw()
        return False

    level = 0.0        # 0 = full glass, 1 = the plain tint while scrolling – moved there softly

    def _start_fade(self):
        if getattr(self, "_fade_id", None) is None:
            self._fade_last = None
            self._fade_id = self.add_tick_callback(self._fade)

    def _fade(self, _w, clock):
        now = clock.get_frame_time() / 1e6
        dt = 1 / 60 if self._fade_last is None else min(0.1, now - self._fade_last)
        self._fade_last = now
        target = 1.0 if self.busy else 0.0
        step = dt / (0.15 if target > self.level else 0.35)       # in quickly, back slowly
        self.level = min(target, self.level + step) if target > self.level else max(target, self.level - step)
        self.queue_draw()
        if self.level == target:
            self._fade_id = None
            return False
        return True

    def _tint_step(self, _w, clock):
        now = clock.get_frame_time() / 1e6
        dt = 1 / 60 if self._tint_last is None else min(0.1, now - self._tint_last)
        self._tint_last = now
        target, a = self._tint_target, self.tint_alpha
        step = dt / 0.35
        self.tint_alpha = min(target, a + step) if target > a else max(target, a - step)
        self.queue_draw()
        if self.tint_alpha == target:
            self._tint_id = None
            return False
        return True

    def set_source(self, source):
        """What the glass shows – may come later than the glass (the sidebar is made before the content, card a9a752f0)."""
        self.source = source
        self.paint = Gtk.WidgetPaintable.new(source)
        self.paint.connect("invalidate-contents", self._behind_changed)
        self.tint_alpha = None
        self.queue_draw()

    # ---- what is behind: its mean colour, a few times a second at most, only when it changed ----
    def _behind_changed(self, *_a):
        # Michelle 11.11. (Olaf: „der inhalt hängt beim scrollen hinterher“): with glass 48–55 frames/s while scrolling, without 60.
        # While the content behind changes frame by frame, the glass draws no content – only its denser tint, sheen and edge – and
        # comes back in full 0.18 s after the last change.
        # Olaf 12.11.: „unter ubuntu springt der glas effekt von aus zu an immer hin und her. das nervt tierisch“ – any small
        # change behind (a ring, a cover coming in) flipped it for 0.18 s. Now only lasting movement counts (scrolling: at least
        # 6 changes within 0.25 s), it stays calm for 0.6 s after, and the change is a soft fade (see _fade), never a jump.
        now = GLib.get_monotonic_time()
        recent = [t for t in getattr(self, "_changes", []) if now - t < 250_000] + [now]
        self._changes = recent[-12:]
        # Only while something really scrolls (an adjustment moved in the last 0.25 s) – a redraw alone (a scrollbar fading,
        # a cover arriving) is no movement.
        if len(recent) >= 6 and now - _LAST_SCROLL[0] < 250_000 and scrolling_on(now):
            if not self.busy:
                glass_note(f"einfach glas={self.get_name() or type(self).__name__}/{self.get_css_classes()} scroll={_DIAG[1]}")
            self.busy = True
            if getattr(self, "_calm_timer", None):
                GLib.source_remove(self._calm_timer)
            self._calm_timer = GLib.timeout_add(600, self._calm)
            self._start_fade()
        self._last_change = now
        self.queue_draw()
        if self.busy:
            return
        if not self._measure_pending:
            self._measure_pending = True
            GLib.timeout_add(400, self._measure)

    def _measure(self):
        self._measure_pending = False
        try:
            x, y, w, h = self._box()
            ok, at = self.compute_point(self.source, Graphene.Point().init(x, y))
            native = self.get_native()
            if not ok or w <= 0 or h <= 0 or native is None:
                return False
            s = Gtk.Snapshot()
            s.push_clip(Graphene.Rect().init(0, 0, w, h))
            s.translate(Graphene.Point().init(-at.x, -at.y))
            self.paint.snapshot(s, self.source.get_width(), self.source.get_height())
            s.pop()
            node = s.to_node()
            if node is None:
                return False
            tex = native.get_renderer().render_texture(node, Graphene.Rect().init(0, 0, w, h))
            d = Gdk.TextureDownloader.new(tex); d.set_format(Gdk.MemoryFormat.R8G8B8A8)
            data, stride = d.download_bytes()
            px = data.get_data()
            step = max(4, (len(px) // 4 // 400) * 4)      # about 400 samples
            samples = [saturate((px[i] / 255, px[i + 1] / 255, px[i + 2] / 255)) for i in range(0, len(px) - 3, step)]
            if samples:
                # The worst fifth counts, not the mean: white text fails over the brightest parts, black over the darkest.
                samples.sort(key=_luminance, reverse=self.dark)
                worst = samples[:max(1, len(samples) // 5)]
                mean = tuple(sum(c[k] for c in worst) / len(worst) for k in range(3))
                # Michelle 11.11.: measured 4.5:1 left 4.27:1 on screen – the sheen and the bent edge brighten what the mean
                # does not see; 5:1 as the aim leaves that room.
                new = max(glass_tint_alpha(mean, self.dark, need=5.0), self.least_tint or 0)
                old = self.tint_alpha
                # Olaf 13.11.: the pointer over rows behind the glass changes their highlight – measured anew, the tint jumped, which
                # looks like the glass switching. Small changes are let be; bigger ones glide over 0.35 s (see _tint_step).
                if old is None:
                    self.tint_alpha = new; self.queue_draw()
                elif abs(new - old) >= 0.04:
                    glass_note(f"toenung glas={self.get_css_classes()} {round(old, 2)}→{round(new, 2)}")
                    self._tint_target = new
                    if getattr(self, "_tint_id", None) is None:
                        self._tint_last = None
                        self._tint_id = self.add_tick_callback(self._tint_step)
        except Exception as e:  # noqa: BLE001 – measuring is a nicety; the fixed tint stays
            print("LiDio: Glas-Messung –", e, flush=True)
        return False

    def _behind(self, s, w, h, at, scale):
        """The content behind, scaled by [scale] about the box's middle."""
        s.save()
        s.translate(Graphene.Point().init(w / 2, h / 2)); s.scale(scale, scale)
        s.translate(Graphene.Point().init(-w / 2 - at.x, -h / 2 - at.y))
        self.paint.snapshot(s, self.source.get_width(), self.source.get_height())
        s.restore()

    def _glass(self, s, w, h):
        x, y, _w, _h = self._box()
        ok, at = self.compute_point(self.source, Graphene.Point().init(x, y))
        if not ok:
            raise RuntimeError("no common ancestor")
        rect = Graphene.Rect().init(0, 0, w, h)
        r = h / 2 if self.radius is None else self.radius
        rr = Gsk.RoundedRect(); rr.init_from_rect(rect, r)
        s.push_rounded_clip(rr)
        if self.level >= 0.999:
            # Scrolling: no content behind, the tint alone (dense enough to read), sheen and edge below as usual.
            a = max(0.82, self.tint_alpha or 0)
            tint = Gdk.RGBA(); tint.parse(f"rgba(44,44,46,{a:.3f})" if self.dark else f"rgba(250,250,252,{a:.3f})")
            s.append_color(tint, rect)
            self._sheen_and_edge(s, rect, rr, h)
            return
        if self.level > 0.001:
            # On the way: the glass as usual, the scrolling tint laid over it in part (drawn after the content, see _glass_end).
            self._fading = self.level
        else:
            self._fading = 0.0
        # More colour, like Kyant's glass (saturation 1.5): standard luminance weights.
        sat, lr, lg, lb = 1.5, 0.2126, 0.7152, 0.0722
        m = [lr * (1 - sat) + sat, lr * (1 - sat), lr * (1 - sat), 0,
             lg * (1 - sat), lg * (1 - sat) + sat, lg * (1 - sat), 0,
             lb * (1 - sat), lb * (1 - sat), lb * (1 - sat) + sat, 0,
             0, 0, 0, 1]
        s.push_color_matrix(Graphene.Matrix().init_from_float(m), Graphene.Vec4().init(0, 0, 0, 0))
        s.push_blur(self.BLUR)
        # The middle unshifted …
        self._behind(s, w, h, at, 1.0)
        # … and only the band along the edge bent: the same content, magnified, shown through a mask that is opaque at the
        # edge and clear inside (vertical for top and bottom, horizontal for the round ends).
        band = max(4.0, (h / 2) * self.BAND * 2)
        # Michelle 11.11.: the bent band stretched black/white edges into hard stripes and cost a second drawing of the content – the
        # lens is now a fine glossy edge inside (below, _sheen_and_edge), the content is drawn once.
        for vertical in ():
            length = h if vertical else w
            edge = min(0.49, band / length)
            stops = [Gsk.ColorStop() for _ in range(4)]
            white, none = Gdk.RGBA(), Gdk.RGBA(); white.parse("white"); none.parse("rgba(255,255,255,0)")
            for st, (off, col) in zip(stops, ((0.0, white), (edge, none), (1 - edge, none), (1.0, white))):
                st.offset, st.color = off, col
            s.push_mask(Gsk.MaskMode.ALPHA)
            end = Graphene.Point().init(0, h) if vertical else Graphene.Point().init(w, 0)
            s.append_linear_gradient(rect, Graphene.Point().init(0, 0), end, stops)
            s.pop()
            self._behind(s, w, h, at, self.LENS)
            s.pop()
        s.pop(); s.pop()
        # The tint: as light/dark as needed for 4.5:1 over what is behind (measured), else the old fixed value.
        a = max(self.tint_alpha if self.tint_alpha is not None else (0.55 if self.dark else 0.6), self.least_tint or 0)   # until the first measurement
        tint = Gdk.RGBA(); tint.parse(f"rgba(44,44,46,{a:.3f})" if self.dark else f"rgba(255,255,255,{a:.3f})")
        s.append_color(tint, rect)
        if getattr(self, "_fading", 0.0) > 0:
            # Fading towards the scrolling tint: it covers the content in part, by how far the fade has come.
            b = max(0.82, self.tint_alpha or 0) * self._fading
            over = Gdk.RGBA(); over.parse(f"rgba(44,44,46,{b:.3f})" if self.dark else f"rgba(250,250,252,{b:.3f})")
            s.append_color(over, rect)
        self._sheen_and_edge(s, rect, rr, h)

    def _sheen_and_edge(self, s, rect, rr, h):
        top, clear = Gdk.RGBA(), Gdk.RGBA()
        top.parse("rgba(255,255,255,0.16)" if self.dark else "rgba(255,255,255,0.45)"); clear.parse("rgba(255,255,255,0)")
        stops = [Gsk.ColorStop(), Gsk.ColorStop()]
        stops[0].offset, stops[0].color = 0.0, top
        stops[1].offset, stops[1].color = 0.5, clear
        s.append_linear_gradient(rect, Graphene.Point().init(0, 0), Graphene.Point().init(0, h), stops)
        s.pop()
        # The light edge: 0.5 pt, brightest at the top where the light falls in, faint at the bottom.
        rims = ["rgba(255,255,255,0.42)", "rgba(255,255,255,0.16)", "rgba(255,255,255,0.08)", "rgba(255,255,255,0.16)"] if self.dark else \
               ["rgba(255,255,255,0.95)", "rgba(255,255,255,0.55)", "rgba(255,255,255,0.30)", "rgba(255,255,255,0.55)"]
        colours = []
        for c in rims:
            g = Gdk.RGBA(); g.parse(c); colours.append(g)
        s.append_border(rr, [0.5, 0.5, 0.5, 0.5], colours)
        # The glossy edge instead of a stretched band: a soft light just inside the rim, strongest at the top (iOS 27's lens edge).
        glow = Gdk.RGBA(); glow.parse("rgba(255,255,255,0.22)" if self.dark else "rgba(255,255,255,0.65)")
        s.append_inset_shadow(rr, glow, 0, 1.2, 0, 3.0)

    def _box(self):
        """The whole capsule, padding included – get_width()/do_snapshot() mean the content only (GTK 4), and the glass painted
        just that left the padding as a second, unglassed ring (Michelle 11.11.)."""
        ok, b = self.compute_bounds(self)
        if not ok:
            return 0, 0, self.get_width(), self.get_height()
        return b.get_x(), b.get_y(), b.get_width(), b.get_height()

    def do_snapshot(self, s):
        x, y, w, h = self._box()
        if self.paint is not None and not self.failed and w > 0 and h > 0:
            s.save()
            s.translate(Graphene.Point().init(x, y))
            try:
                self._glass(s, w, h)
            except Exception as e:      # noqa: BLE001 – keep the solid look rather than an empty capsule
                self.failed = True
                print("LiDio: Glas ausgeschaltet –", e, flush=True)
                self.add_css_class("no-glass")
            s.restore()
        Gtk.Box.do_snapshot(self, s)
