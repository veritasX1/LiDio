"""The main window, after Music on the Mac (card b1768b44): sidebar (search, library, playlists), transport and a central
"now playing" display in the toolbar, album grids and detail pages in the middle, the queue on the right."""
import os, re, threading
import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import GObject, Adw, GLib, Gtk, Gdk, Graphene, Pango

from gi.repository import Gio

from . import accounts
from .covers import Cover
from .servers import ServerError
from .player import REPEAT_OFF, REPEAT_ONE
from .widgets import Where, Places, place_icon, DownloadButton, LevelMeter, VolumeScale, show_play_state, GlassBox, follow_scroll
from .more import MoreMixin
from .importui import ImportMixin
from .spokenui import SpokenMixin
from .radioui import RadioMixin
from .i18n import _, ngettext, pgettext

try:       # optional extension package – not part of the published source
    if os.environ.get("LIDIO_PRIVAT") != "1":
        raise ImportError(_("öffentliche Fassung"))
    from . import privat as PRIVAT
    from .privat import ui as PRIVAT_UI
    if not PRIVAT.available():
        PRIVAT = None
except ImportError:
    # Michelle 12.11.: PRIVAT_UI was only set in the private branch – „Neu“ of the public version broke on importing it.
    PRIVAT = PRIVAT_UI = None


# Michelle 10.11.: pages that pass no fail (albums, Start …) stayed empty when the server refused – the window hears it instead.
FALLBACK = [None]


def run(work, done, fail=None):
    """work() in a thread, done(result) on the main loop; a ServerError goes to fail (or is shown)."""
    def go():
        try:
            r = work()
        except Exception as e:      # noqa: BLE001 – every failure ends up as a German message
            # Michelle 10.11.: the message is made here – Python clears `e` when the except ends, the lambda saw a NameError.
            msg = str(e) if isinstance(e, ServerError) else _("Unerwartete Antwort vom Server.")
            GLib.idle_add(lambda m=msg: ((fail or FALLBACK[0] or (lambda _m: None))(m), False)[1])
            return
        GLib.idle_add(lambda: (done(r), False)[1])
    threading.Thread(target=go, daemon=True).start()


def clock(seconds):
    s = int(max(0, seconds)); h, m = divmod(s, 3600); m, s = divmod(m, 60)
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"


def summary(n, seconds):
    """„12 Titel, 48 Minuten“ like Music. Michelle 11.11.: English said „1 tracks“ and short lists „0 Minuten“ – the count by CLDR
    plural, and under a minute it is „1 Minute“ (Music rounds up), the same text as on Android."""
    if n == 0:
        return _("Keine Titel")          # not „0 Titel, 0 Minuten“ (Michelle 11.11.)
    minutes = round(seconds / 60)
    if seconds > 0 and minutes == 0:
        minutes = 1
    time = (_("{value} Std. {value2} Min.", value=minutes // 60, value2=minutes % 60) if minutes >= 60
            else _("1 Minute") if minutes == 1 else _("{minutes} Minuten", minutes=minutes))
    return ngettext("{n} Titel, {time}", "{n} Titel, {time}", n, time=time)


def label(text, css=None, xalign=0, ellipsize=True, wrap=False, lines=1):
    l = Gtk.Label(label=text, xalign=xalign)
    if ellipsize and not wrap:
        l.set_ellipsize(Pango.EllipsizeMode.END)
    if wrap:
        l.set_wrap(True); l.set_wrap_mode(Pango.WrapMode.WORD_CHAR); l.set_lines(lines); l.set_ellipsize(Pango.EllipsizeMode.END)
    for c in (css or "").split():
        l.add_css_class(c)
    return l





def shared_line(s):
    """Card c3186684, like Android's sharedLine: who else has the playlist, in words."""
    if s is None:
        return None
    if getattr(s, "foreign", False):
        return _("Von einem anderen Konto geteilt")
    if s.everyone:
        return _("Geteilt mit allen auf diesem Server")
    names = [u.name for u in s.users if u.level != "none"]
    return _("Geteilt mit {names}", names=", ".join(names)) if names else None

class TrackItem(GObject.Object):
    """One title in a Gio.ListStore (card da6a91d1: the virtual title list)."""
    def __init__(self, track):
        super().__init__()
        self.track = track

class ArtistItem(GObject.Object):
    """One row of the artist list: an Artist or a section letter (Michelle 11.11.: virtual like the titles)."""
    def __init__(self, x):
        super().__init__()
        self.x = x


def alpha_key(name):
    import unicodedata
    plain = "".join(c for c in unicodedata.normalize("NFD", name or "") if unicodedata.category(c) != "Mn")
    i = 0
    while i < len(plain) and not plain[i].isalnum():
        i += 1
    return plain[i:].lower()


def alpha_order(name):
    """The sort key of Android's Alpha.kt: A–Z by alpha_key (accents as their letter, signs in front passed over), „#“ last."""
    k = alpha_key(name)
    first = k[:1].upper()
    return (not (first.isalpha() and first in "ABCDEFGHIJKLMNOPQRSTUVWXYZ"), k)


def alpha_section(name):
    k = alpha_key(name)[:1].upper()
    return k if k and k in "ABCDEFGHIJKLMNOPQRSTUVWXYZ" else "#"


SECTION_ORDER = ["#"] + [chr(c) for c in range(ord("A"), ord("Z") + 1)]


def server_section(name):
    """Android's Alpha.serverSection: in the server's own order the first character as it stands – a letter, else „#“ (first)."""
    import unicodedata
    c = unicodedata.normalize("NFD", name or "")[:1].upper()
    return c if c and c in "ABCDEFGHIJKLMNOPQRSTUVWXYZ" else "#"


def alpha_sections(items, name):
    """Card 121e96f0 – Apple Music's order: sections A–Z, then „#“ for digits and signs."""
    keyed = []
    for it in items:
        k = alpha_key(name(it))
        letter = k[:1].upper() if k[:1].isalpha() and k[:1].upper() in "ABCDEFGHIJKLMNOPQRSTUVWXYZ" else "#"
        keyed.append((letter == "#", k, letter, it))
    keyed.sort(key=lambda x: (x[0], x[1]))
    out = []
    for _o, _k, letter, it in keyed:
        if not out or out[-1][0] != letter:
            out.append((letter, []))
        out[-1][1].append(it)
    return out

class Window(MoreMixin, ImportMixin, SpokenMixin, RadioMixin, Adw.ApplicationWindow):
    def __init__(self, app):
        super().__init__(application=app, title=__import__("lidio.application", fromlist=["APP_NAME"]).APP_NAME)
        self.app, self.player = app, app.player
        self.server, self.account = None, None
        self.set_default_size(1240, 800)
        self.set_size_request(760, 520)
        self._playlists, self._downloads = [], []
        self.search_scope, self.web_source = "mine", "all"      # like Android: „Alle Quellen“ first
        if PRIVAT:
            PRIVAT_UI.follow(app.player)
            app.offline.extra = PRIVAT.copy_of
        self._install_actions()

        # ---- the toolbar: transport | now playing | volume, lyrics, queue ----
        header = Adw.HeaderBar(css_classes=["main-toolbar"]); self.header = header
        transport = Gtk.Box(spacing=2, css_classes=["transport"]); self.transport = transport
        self.shuffle_btn = self._button("media-playlist-shuffle-symbolic", _("Zufall"), lambda *_: self.player.toggle_shuffle(), toggle=True)
        # Card c16e4957: ⏮ / ⏭ become ⟲15 / 15⟳ while a podcast episode or audio book plays.
        self.prev_btn = self._button("media-skip-backward-symbolic", _("Zurück"), lambda *_: self.player.backward())
        self.play_btn = self._button("lidio-play-symbolic", _("Wiedergabe"), lambda *_: self.player.toggle()); self.play_btn.add_css_class("play")
        # Card 483109af (iOS: a long press on play chooses 1×–2×): right click or long press on play – the speed.
        self._speed_menu(self.play_btn)
        self.next_btn = self._button("media-skip-forward-symbolic", _("Weiter"), lambda *_: self.player.forward())
        self.repeat_btn = self._button("media-playlist-repeat-symbolic", _("Wiederholen"), lambda *_: self.player.cycle_repeat(), toggle=True)
        # Michelle 11.11. (483109af): like Android, the chosen speed shows beside play; a click goes back to 1×.
        self.speed_btn = Gtk.Button(label="1×", css_classes=["flat", "speed-chip"], valign=Gtk.Align.CENTER, tooltip_text=_("Normale Geschwindigkeit"))
        # Michelle 11.11.: invisible at 1× it left a gap between Weiter and Wiederholen; hidden, the neighbours jumped. A revealer
        # opens its room smoothly (200 ms) – no gap at 1×, no jump when the speed changes.
        self.speed_slot = Gtk.Revealer(child=self.speed_btn, reveal_child=False, transition_type=Gtk.RevealerTransitionType.SLIDE_RIGHT,
                                       transition_duration=200, valign=Gtk.Align.CENTER, visible=False)
        # A 0-wide revealer still gets the box's spacing on both sides – once closed it leaves the box altogether.
        self.speed_slot.connect("notify::child-revealed", lambda r, _p: r.set_visible(r.get_reveal_child()))
        self.speed_btn.connect("clicked", lambda *_: self.player.set_rate(1.0))
        # Card c16e4957: the sleep timer (moon) beside the speed, only for spoken word.
        from .spokenui import SleepButton
        from .spokenui import current_chapter_end
        self.sleep_btn = SleepButton(app.sleep, chapter_end=lambda: current_chapter_end(self.player)); self.sleep_btn.set_visible(False)
        # Card 02e36a5c: the chapters (Apple Books) beside the moon – the file's own or a part every 15 minutes.
        from .spokenui import ChapterButton
        self.chapter_btn = ChapterButton(self.player)
        # Card fa7c0a73: a bookmark at the place playing, at once (only for spoken word).
        from .spokenui import bookmark_button
        self.bookmark_btn = bookmark_button(lambda: self.toast(self.set_bookmark() or ""))
        self.bookmark_btn.set_visible(False)
        for b in (self.shuffle_btn, self.prev_btn, self.play_btn, self.next_btn, self.speed_slot, self.sleep_btn, self.chapter_btn, self.bookmark_btn, self.repeat_btn):   # speed after next: no gap in the middle
            transport.append(b)
        # Card fb44cb2d: the pages have no header bar of their own (the toolbar is the player), so Adw's back button never
        # showed and an album was a dead end. Like the ‹ in Music on the Mac: a back button at the very left of the toolbar,
        # only while there is a page to go back to (Alt+← and the mouse's back button work, too – Adw.NavigationView).
        self.back_btn = self._button("go-previous-symbolic", _("Zurück zur vorigen Seite"), lambda *_: self.nav.pop())
        self.back_btn.set_visible(False)
        header.pack_start(self.back_btn)
        header.pack_start(transport)

        lcd = Gtk.Box(css_classes=["lcd"], width_request=430); self.lcd = lcd
        self.lcd_cover = Cover(46, 7); self.lcd_cover.set_valign(Gtk.Align.CENTER)
        lcd.append(self.lcd_cover)
        mid = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER, margin_start=10, margin_end=10)
        self.lcd_title = label("LiDio", "lcd-title", xalign=0.5)
        self.lcd_artist = label("", "lcd-artist", xalign=0.5)
        times = Gtk.Box(spacing=6)
        # Olaf 11.11.: the times changed width every second, and with them the bar – the playing position jumped to and fro.
        # Figures of one width ("tnum") and a width fixed by the title's length keep the bar still.
        self.lcd_pos = label("", "caption dim lcd-time", xalign=0); self.lcd_left = label("", "caption dim lcd-time", xalign=1)
        self.progress = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 0, 1, 0.001); self.progress.set_draw_value(False); self.progress.set_hexpand(True)
        self.progress.connect("change-value", self._seek)
        times.append(self.lcd_pos); times.append(self.progress); times.append(self.lcd_left)
        mid.append(self.lcd_title); mid.append(self.lcd_artist); mid.append(times)
        lcd.append(mid)
        self.lcd_star = Gtk.Button(icon_name="non-starred-symbolic", css_classes=["flat", "circular", "lcd-star"], valign=Gtk.Align.CENTER,
                                   action_name="win.lcd-fav", visible=False, margin_end=6)
        lcd.append(self.lcd_star)
        # Card 37c2cccc (R2): record the station that plays – only for stations, red while it records.
        self.lcd_rec = Gtk.Button(icon_name="media-record-symbolic", css_classes=["flat", "circular", "lcd-rec"], valign=Gtk.Align.CENTER,
                                  tooltip_text=_("Aufnehmen"), visible=False)
        self.lcd_rec.update_property([Gtk.AccessibleProperty.LABEL], [_("Aufnehmen")])
        self.lcd_rec.connect("clicked", lambda *_a: self.toggle_recording())
        plan_click = Gtk.GestureClick(button=3)      # right click: plan a recording of this station
        plan_click.connect("pressed", lambda *_a: self._playing_station() and self._plan_dialog(self._playing_station()))
        self.lcd_rec.add_controller(plan_click)
        lcd.append(self.lcd_rec)
        header.set_title_widget(lcd)

        self.queue_btn = self._button("view-list-bullet-symbolic", _("Als Nächstes"), self._toggle_queue, toggle=True)
        self.lyrics_btn = self._button("chat-bubble-text-symbolic", _("Liedtext"), self._toggle_lyrics, toggle=True)
        self.volume = VolumeScale(self.player); self.volume.set_size_request(110, -1)
        menu = Gtk.MenuButton(icon_name="open-menu-symbolic", tooltip_text=_("Menü"))
        m = Gtk.PopoverMenu.new_from_model(self.app.menu_model())
        menu.set_popover(m)
        header.pack_end(menu); header.pack_end(self.queue_btn); header.pack_end(self.lyrics_btn)
        vol_box = Gtk.Box(spacing=2, valign=Gtk.Align.CENTER); self.vol_box = vol_box
        vol_box.append(Gtk.Image.new_from_icon_name("audio-volume-low-symbolic"))
        # Card 437eb092: the level (switchable) right under the slider.
        slider = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, valign=Gtk.Align.CENTER); slider.append(self.volume)
        self.meter = LevelMeter(self.player, margin_start=10, margin_end=10, visible=self.player.meter); slider.append(self.meter)
        vol_box.append(slider)
        header.pack_end(vol_box)

        # ---- sidebar ----
        # Card a9a752f0 (Olaf: too little glass): in the Modern look the sidebar floats as glass over the content (macOS 27).
        side = GlassBox(None, radius=18, lens=False, blur=24.0, least_tint=0.62, orientation=Gtk.Orientation.VERTICAL); self.side = side
        self.search = Gtk.SearchEntry(placeholder_text=_("Suchen"), margin_start=10, margin_end=10, margin_top=10, margin_bottom=4)
        self.search.connect("search-changed", self._search_changed)
        # Card bc1257a8: Enter searches at once (typing waits for a pause).
        self.search.connect("activate", lambda e: (self._keep_search(e.get_text().strip()), self._search_now(e.get_text().strip())))
        # Michelle 12.11. (gap 33, like Android): the empty, focused field shows „Zuletzt gesucht“.
        # A click, not the focus – the window gives the field the focus by itself when it opens.
        focus = Gtk.GestureClick(propagation_phase=Gtk.PropagationPhase.CAPTURE)
        focus.connect("pressed", lambda *_a: self._recent_searches() if not self.search.get_text().strip() else None)
        self.search.add_controller(focus)
        side.append(self.search)
        scroll = Gtk.ScrolledWindow(vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER)
        self.sidebar = Gtk.ListBox(css_classes=["navigation-sidebar"])
        self.sidebar.set_header_func(self._side_header)
        self.sidebar.connect("row-selected", self._side_selected)
        scroll.set_child(self.sidebar)
        side.append(scroll)
        self.server_btn = Gtk.Button(css_classes=["flat"], margin_start=6, margin_end=6, margin_bottom=6)
        self.server_btn.connect("clicked", lambda *_: self.app.activate_action("servers"))
        side.append(self.server_btn)

        # ---- content: a navigation stack ----
        self.nav = Adw.NavigationView()
        self.nav.connect("notify::visible-page", lambda n, *_: self.back_btn.set_visible(
            n.get_visible_page() is not None and n.get_previous_page(n.get_visible_page()) is not None))
        self.queue_panel = self._queue_panel()
        self.inner = Adw.OverlaySplitView(sidebar_position=Gtk.PackType.END, show_sidebar=False, sidebar_width_fraction=0.28,
                                          min_sidebar_width=280, max_sidebar_width=380)
        self.inner.set_content(self.nav); self.inner.set_sidebar(self.queue_panel)
        FALLBACK[0] = self.toast
        split = Adw.OverlaySplitView(min_sidebar_width=220, max_sidebar_width=260, sidebar_width_fraction=0.2)
        # Card bb728258 (Olaf: "Apple Music wirkt anders auf dem Desktop"): in Music on macOS 26 the player floats as a glass capsule
        # at the bottom of the content – the Modern look puts transport, display and buttons there (apply_look moves them).
        # Olaf 11.11.: Liquid Glass like the home screen – the capsule shows the content behind it (GlassBox).
        # Michelle 11.11. (card e10b7a49, list item 14): text behind the capsule ran through nearly sharp – like iOS's scroll edge
        # effect the content fades out towards the bottom edge where the capsule floats. The fade is part of what the glass shows.
        self.edge = Gtk.Box(css_classes=["scroll-edge"], valign=Gtk.Align.END, height_request=96, can_target=False, visible=False)
        self.faded = Gtk.Overlay(child=self.inner); self.faded.add_overlay(self.edge)
        self.capsule = GlassBox(self.faded, spacing=14, css_classes=["player-capsule", "glass"], halign=Gtk.Align.CENTER, valign=Gtk.Align.END, margin_bottom=14)
        # Its own solid colour per theme – the named colours come out transparent in this stylesheet, and the content must not
        # show through the controls.
        sm = Adw.StyleManager.get_default()
        tone = lambda *_a: (self.capsule.remove_css_class("dark" if not sm.get_dark() else "light"),
                            self.capsule.add_css_class("dark" if sm.get_dark() else "light"),
                            setattr(self.capsule, "dark", sm.get_dark()), self.capsule.queue_draw(),
                            setattr(self.side, "dark", sm.get_dark()), self.side.queue_draw())
        sm.connect("notify::dark", tone); tone()
        self.content_over = Gtk.Overlay(child=self.faded); self.content_over.add_overlay(self.capsule)
        self.capsule.bind_property("visible", self.edge, "visible", GObject.BindingFlags.SYNC_CREATE)
        # Michelle 11.11. (card b1ebba39): the toasts lay under the glass capsule and were blurred unreadable – the toast layer goes
        # around the capsule, and while the capsule floats the toast stands above it (style.css .over-capsule).
        self.toasts = Adw.ToastOverlay(child=self.content_over)
        keep_clear = lambda *_a: (self.toasts.add_css_class if self.capsule.get_visible() else self.toasts.remove_css_class)("over-capsule")
        self.capsule.connect("notify::visible", keep_clear); keep_clear()
        GLib.idle_add(lambda: self._keep_clear_of_capsule() and False)
        # Michelle 11.11.: at 1024 px the progress bar stayed ~80 px – narrow windows leave shuffle and repeat out of the capsule (they
        # stay in the menu and on the keyboard), so the bar gets its room, like Apple's compact player.
        try:
            # In sp, not px: with big text (Michelle 11.11., 200 % at 1366 px the content wanted 1617) the panel lies over the page
            # in wider windows, too – sp grows with the text scaling, at 100 % it is the 1150 px it was.
            bp = Adw.Breakpoint.new(Adw.BreakpointCondition.parse("max-width: 1150sp"))
            bp.add_setter(self.shuffle_btn, "visible", False)
            bp.add_setter(self.repeat_btn, "visible", False)
            # The queue/lyrics panel beside a page needed more than 1024 px (album page ~860 + panel 280) – the window's content was
            # pushed out to the right, capsule included. Narrow, it lies over the page instead, like Music on the Mac.
            bp.add_setter(self.inner, "collapsed", True)
            # Michelle 11.11.: lying over the page it had no edge – a fine line and a soft shadow towards the page, only then.
            self.inner.connect("notify::collapsed", lambda v, _p: (self.panel_stack.add_css_class if v.get_collapsed() else self.panel_stack.remove_css_class)("over-page"))
            self.inner.connect("notify::collapsed", self._side_for_panel)
            self.inner.connect("notify::show-sidebar", self._side_for_panel)
            self.add_breakpoint(bp)
            # Michelle 11.11. (card 80ec836d): below ~1000 px the capsule beside the sidebar had less room than its own minimum – the
            # progress bar shrank to 10 px. Narrower still, the capsule takes the whole width and the sidebar ends above it (Music's
            # compact layout). Adw uses the last matching breakpoint, so this one carries the wider one's setters, too.
            narrow = Adw.Breakpoint.new(Adw.BreakpointCondition.parse("max-width: 1000sp"))
            narrow.add_setter(self.shuffle_btn, "visible", False)
            narrow.add_setter(self.repeat_btn, "visible", False)
            narrow.add_setter(self.inner, "collapsed", True)
            narrow.connect("apply", lambda *_a: (setattr(self, "_narrow", True), self._place_capsule()))
            narrow.connect("unapply", lambda *_a: (setattr(self, "_narrow", False), self._place_capsule()))
            self.add_breakpoint(narrow)
        except Exception as e:      # noqa: BLE001 – without breakpoints everything simply stays
            print("LiDio: Breakpoint –", e, flush=True)
        split.set_sidebar(side); split.set_content(self.toasts); self.split = split
        side.add_css_class("side-panel"); side.set_source(self.faded)
        tv = Adw.ToolbarView(); tv.add_top_bar(header); tv.set_content(split); self.toolbar_view = tv
        # Main view and the full-screen player (click the cover in the middle of the toolbar, Ctrl+Shift+F).
        self.top = Gtk.Stack(transition_type=Gtk.StackTransitionType.SLIDE_UP_DOWN, transition_duration=280)
        self.top.add_named(tv, "main")
        self.now = None
        self.set_content(self.top)
        click = Gtk.GestureClick(); click.connect("released", lambda *_: self.open_now_playing()); self.lcd_cover.add_controller(click)
        self.lcd_cover.set_cursor(Gdk.Cursor.new_from_name("pointer")); self.lcd_cover.set_tooltip_text(_("Vollbild-Player"))

        self.player.listeners.append(self._player_changed)
        self.app.offline.listeners.append(self._offline_changed)
        GLib.timeout_add(500, self._tick)
        keys = Gtk.EventControllerKey(); keys.connect("key-pressed", self._key); self.add_controller(keys)
        self.connect("close-request", self._close)
        self.SIDE_ROOM = int(232 * min(self._text_scale(), 1.4)) + 12       # the glass sidebar grows with big text (card eb40c659)
        self.set_size_request(int(760 + 140 * (min(self._text_scale(), 2.0) - 1)), 520)
        Gtk.Settings.get_default().connect("notify::gtk-xft-dpi", self._fit_side_to_text)
        self.apply_look()
        self.connect_account()

    def apply_look(self):
        """Modern (default, like Music in macOS 26) or Klassisch – a class on the window, the stylesheet does the rest; Modern also
        moves the player from the toolbar into the floating capsule at the bottom (card bb728258)."""
        modern = self.app._setting("modern", True)
        (self.add_css_class if modern else self.remove_css_class)("modern")
        # The volume may sit in the capsule's popover (Modern) – out of it first, so it can move like the others.
        if getattr(self, "vol_popover", None) is not None and self.vol_popover.get_child() is self.vol_box:   # (a popover wraps its child – get_parent() is not the popover)
            self.vol_popover.set_child(None)
        if getattr(self, "vol_button", None) is not None and self.vol_button.get_parent() is self.capsule:
            self.capsule.remove(self.vol_button)
        movable = [self.transport, self.lcd, self.lyrics_btn, self.queue_btn, self.vol_box]
        for w in movable:
            parent = w.get_parent()
            if parent is None:
                continue
            if parent is self.capsule:
                self.capsule.remove(w)
            elif w is self.lcd and self.header.get_title_widget() is w:
                self.header.set_title_widget(None)
            elif w.is_ancestor(self.header):
                self.header.remove(w)
            elif hasattr(parent, "remove"):
                parent.remove(w)        # wherever else it sits (popover, box) – out of it, so it can move
        # Card a9a752f0 (Olaf: „ist ein bisschen wenig glas unter ubuntu“): like macOS 27 the content runs on under the toolbar,
        # whose buttons float as glass capsules; each page keeps room at the top (_scroll).
        if hasattr(self, "toolbar_view"):
            self.toolbar_view.set_extend_content_to_top_edge(modern)
        # The queue/lyrics panel starts below the floating window buttons, like the pages (its "Verlauf" sat under them).
        if hasattr(self, "panel_stack"):
            self.panel_stack.set_margin_top(46 if modern else 0)
        # Card a9a752f0: Modern – the sidebar leaves the split and floats over the content as glass (the pages keep room on the
        # left, _scroll); it starts below the toolbar, so the window's buttons never cover its search field (Michelle 11.11.).
        side = getattr(self, "side", None)
        if side is not None:
            if side.get_parent() is self.content_over:
                self.content_over.remove_overlay(side)
            elif side.get_parent() is not None:
                self.split.set_sidebar(None)
            # The player capsule centres in the content beside the sidebar, not under it.
            self._place_capsule()
            if modern:
                side.set_halign(Gtk.Align.START); side.set_size_request(self.SIDE_ROOM - 12, -1)
                side.add_css_class("glass")
                self.content_over.add_overlay(side); self.split.set_show_sidebar(False); self.split.set_collapsed(True)
            else:
                side.set_halign(Gtk.Align.FILL); side.set_size_request(-1, -1)
                side.remove_css_class("glass")
                self.split.set_sidebar(side); self.split.set_collapsed(False); self.split.set_show_sidebar(True)
        # Michelle 11.11.: in the capsule the progress bar had shrunk to ~40 px (display 140 px) – spooling hardly worked. Now the
        # capsule fills the content's width beside the sidebar, the display stretches, and the volume is a symbol with its slider in
        # a popover, like the macOS Mini Player.
        vol_pop = getattr(self, "vol_popover", None)
        if vol_pop is None:
            self.vol_popover = vol_pop = Gtk.Popover()
            self.vol_button = Gtk.MenuButton(icon_name="audio-volume-high-symbolic", popover=vol_pop, css_classes=["flat"],
                                             valign=Gtk.Align.CENTER, tooltip_text=_("Lautstärke"))
            self.vol_button.update_property([Gtk.AccessibleProperty.LABEL], [_("Lautstärke")])
        if vol_pop.get_child() is self.vol_box:
            vol_pop.set_child(None)
        if self.vol_button.get_parent() is self.capsule:
            self.capsule.remove(self.vol_button)
        if modern:
            for w in movable:
                if w is self.vol_box:
                    vol_pop.set_child(self.vol_box); self.capsule.append(self.vol_button)
                else:
                    self.capsule.append(w)
            self.lcd.set_size_request(180, -1); self.lcd.set_hexpand(True); self.volume.set_size_request(160, -1)   # 180 min, grows with the window (fits 1024 px)
            self.capsule.set_halign(Gtk.Align.FILL); self.capsule.set_margin_end(16)
            self.capsule.set_visible(True)
        else:
            self.lcd.set_hexpand(False)
            self.header.pack_start(self.transport); self.header.set_title_widget(self.lcd); self.lcd.set_size_request(430, -1)
            for w in (self.queue_btn, self.lyrics_btn, self.vol_box):
                self.header.pack_end(w)
            self.volume.set_size_request(110, -1)
            self.capsule.set_visible(False)

    # ---------- small helpers ----------
        # The pages that are open take the look's margins, too (Michelle 11.11.); in a narrow window the sidebar may step aside.
        if getattr(self, "side", None) is not None:
            self.side.set_visible(True)        # back first – stepping aside is worked out anew for this look
        self._side_aside = False
        if hasattr(self, "inner"):
            self._side_for_panel()
        self._relook_pages()

    def _open_page_children(self):
        nav = getattr(self, "nav", None)
        stack = nav.get_navigation_stack() if nav is not None else None
        for i in range(stack.get_n_items() if stack is not None else 0):
            child = stack.get_item(i).get_child()
            if isinstance(child, Gtk.ScrolledWindow):
                child = child.get_child()
                if isinstance(child, Gtk.Viewport):
                    child = child.get_child()
            if child is not None and hasattr(child, "lidio_look"):
                yield child

    def _relook_pages(self):
        for child in self._open_page_children():
            self._look_margins(child)

    def _button(self, icon, tip, cb, toggle=False):
        b = (Gtk.ToggleButton if toggle else Gtk.Button)(icon_name=icon, tooltip_text=tip, css_classes=["flat"], valign=Gtk.Align.CENTER)
        b.update_property([Gtk.AccessibleProperty.LABEL], [tip])
        b.connect("toggled" if toggle else "clicked", lambda w: None if getattr(self, "_syncing", False) else cb(w))
        return b

    def toast(self, text):
        # A refused sign-in (expired token, changed password) stays on screen with a way to sign in again, once.
        if str(text).startswith(_("Anmeldung abgelehnt")):
            if getattr(self, "_login_toast", None):
                return
            t = Adw.Toast(title=_("Anmeldung beim Server abgelaufen – bitte neu anmelden."), timeout=0, button_label=_("Neu anmelden"))
            t.connect("button-clicked", lambda *_: self.app.settings_dialog())
            t.connect("dismissed", lambda *_: setattr(self, "_login_toast", None))
            self._login_toast = t
            self.toasts.add_toast(t)
            return
        # Michelle 11.11. (card a687f885): titles, names and server errors with „&“ or <…> emptied the toast – plain text, no markup.
        self.toasts.add_toast(Adw.Toast(title=str(text), timeout=3, use_markup=False))

    def open_now_playing(self):
        if not self.player.current:
            return
        from .nowplaying import NowPlaying
        if not self.now:
            self.now = NowPlaying(self); self.top.add_named(self.now, "now")
        self.top.set_visible_child_name("now")
        self.app.load_lyrics()

    def close_now_playing(self):
        self.top.set_visible_child_name("main")

    def _key(self, ctrl, keyval, code, state):
        if keyval == Gdk.KEY_Escape and self.top.get_visible_child_name() == "now":
            self.close_now_playing(); return True
        if state & Gdk.ModifierType.CONTROL_MASK and state & Gdk.ModifierType.SHIFT_MASK and keyval in (Gdk.KEY_F, Gdk.KEY_f):
            self.close_now_playing() if self.top.get_visible_child_name() == "now" else self.open_now_playing(); return True
        if keyval == Gdk.KEY_space and not isinstance(self.get_focus(), Gtk.Editable):
            self.player.toggle(); return True
        if state & Gdk.ModifierType.CONTROL_MASK and keyval == Gdk.KEY_f:
            self.search.grab_focus(); return True
        if state & Gdk.ModifierType.CONTROL_MASK and keyval == Gdk.KEY_Right:
            self.player.next(); return True
        if state & Gdk.ModifierType.CONTROL_MASK and keyval == Gdk.KEY_Left:
            self.player.previous(); return True
        return False

    def show_current(self):
        """Ctrl+L like Music's „Zum aktuellen Titel“: the album of the title that plays, opened in the window."""
        t = self.player.current
        if t is None:
            return
        self.set_visible(True); self.present()
        if getattr(self, "now", None) is not None and self.top.get_visible_child_name() == "now":
            self.close_now_playing()
        if getattr(t, "album_id", None):
            self.push(self.album_page(t.album_id))
        else:
            self.toast(_("„{title}“ gehört zu keinem Album auf dem Server.", title=t.title))

    def _close(self, *_):
        # Like Music: closing the window keeps the music playing – LiDio stays in the top bar's media controls.
        if self.player.playing:
            self.set_visible(False)
            self.app.notify_background()
            return True
        return False

    # ---------- account ----------
    def connect_account(self):
        self.account = accounts.active()
        if not self.account:
            self.server = None
            self._fill_sidebar([])
            btn = Gtk.Button(label=_("Server verbinden …"), css_classes=["red-button"], halign=Gtk.Align.CENTER)
            btn.connect("clicked", lambda *_: self.app.server_dialog())
            empty = Adw.StatusPage(icon_name="io.github.veritasx1.LiDio", title=_("Willkommen bei LiDio"),
                                   description=_("Deine Musik von deinem eigenen Server – Emby, Jellyfin oder Navidrome. Ohne Abo, ohne Werbung."), child=btn)
            self.nav.replace([self._page("LiDio", empty)])
            # after the window exists – the dialog needs it as parent
            GLib.idle_add(lambda: (self.app.server_dialog(), False)[1])
            return
        acc = self.account
        self.server_btn.set_child(label(acc["name"], "dim caption"))
        if acc["kind"] == "local":
            self._connected(accounts.server_for(acc)); return

        def work():
            address = accounts.reachable(acc)
            return accounts.server_for(acc, address), accounts.answers(acc, address)

        def done(answer):
            server, there = answer
            self._connected(server)
            # Michelle 12.11. (like Android in LiDio privat): the server away – „Neu“ from the net plays on, and LiDio says
            # when the server is back.
            if not there and PRIVAT:
                self.show_page("new")
                self.toast(_("Dein Server antwortet gerade nicht – Musik aus dem Netz spielt weiter."))
                self._watch_server_back()
        run(work, done, lambda msg: self.toast(msg))

    def _connected(self, server):
        if not self.app._setting("rundgang", False):
            # The first time with a server: the short tour (card 5ef5e3c8).
            self.app._set("rundgang", True)
            from .help import tour
            GLib.idle_add(lambda: (tour(self), False)[1])
        self.server = server
        self.player.server = self.player.server or server
        self.app.offline.use(self.account, server)
        if getattr(server, "kind", "") != "local":
            self.app.tidy_offline(server)
            # Gap 10: pins kept on this computer catch up a little later, so the start is not slowed.
            GLib.timeout_add_seconds(20, lambda: (self.sync_auto_pins() if self.server is server else None, False)[1])
        self._fill_sidebar([])
        run(server.playlists, self._fill_sidebar, lambda m: self.toast(m))
        self.find_spoken(server)
        self.show_page("start")
        # Card 76af351b: the artist list for shared credits once in the background, so "A & B" answers at once.
        from .credits import library
        GLib.timeout_add_seconds(8, lambda: (threading.Thread(target=library, args=(server,), daemon=True).start(), False)[1])
        if server.kind == "local":
            # Folders: read what changed since last time, then show it.
            run(server.scan, lambda n: (self.toast(_("{n} Titel in deinen Ordnern", n=n)), self.show_page("start")), self.toast)

    # ---------- sidebar ----------
    TOP = [("start", _("Start"), "go-home-symbolic"), ("new", _("Neu"), "view-app-grid-symbolic"),
           ("web-lists", _("Playlists im Netz"), "network-workgroup-symbolic")]
    ENTRIES = [("recent", _("Zuletzt hinzugefügt"), "document-open-recent-symbolic"), ("artists", _("Interpreten"), "avatar-default-symbolic"),
               ("albums", _("Alben"), "media-optical-symbolic"), ("tracks", _("Titel"), "audio-x-generic-symbolic"),
               ("genres", _("Genres"), "view-grid-symbolic"), ("favorites", _("Lieblingstitel"), "starred-symbolic"),
               ("downloaded", _("Geladen"), "folder-download-symbolic"), ("playlists", _("Playlists"), "view-list-symbolic"),
               ("mixtapes", _("Mixtapes"), "lidio-cassette-symbolic")]

    def _fill_sidebar(self, playlists):
        selected = getattr(self.sidebar.get_selected_row(), "key", None)
        self._playlists = list(playlists)
        while (row := self.sidebar.get_row_at_index(0)) is not None:
            self.sidebar.remove(row)
        self._sel_guard = True
        for key, text, icon in self.TOP:
            self._side_row(key, text, icon, "LiDio")
        # Card b9812a3d: podcasts and audio books apart from the music – only where the server has them.
        kinds = self.spoken_kinds()
        for key, text, icon in self.SPOKEN:
            if key in kinds:
                self._side_row(key, text, icon, "LiDio")
        # Card af556d77: live radio – always there, it needs no server.
        self._side_row("radio", _("Radio"), "lidio-radio-symbolic", "LiDio")
        # Like Music: what is pinned stands at the top of the library.
        for kind, pid, name in self.pins():
            prow = self._side_row(("pin", kind, pid, name), name, "view-pin-symbolic", _("Angeheftet"))
            pm = Gtk.GestureClick(button=3)
            pm.connect("pressed", lambda g, n, x, y, prow=prow, pin=(kind, pid, name): self._pin_menu(prow, pin, x, y))
            prow.add_controller(pm)
        hidden = set(self.app._setting("mediathek-aus", []))
        for key, text, icon in self.ENTRIES:
            if key in hidden:
                continue
            r = self._side_row(key, text, icon, _("Mediathek"))
            # Michelle 12.11. (gap 7, like Android's „Bearbeiten“): a right click on the library's entries chooses which show.
            eg = Gtk.GestureClick(button=3)
            eg.connect("pressed", lambda *_a: self.library_edit_dialog())
            r.add_controller(eg)
        if PRIVAT:
            self._side_row("netz", _("Aus dem Netz"), "weather-overcast-symbolic", _("Mediathek"))
            self._side_row("upload", _("Musik hochladen"), "lidio-computer-upload-symbolic", _("Mediathek"))
        from . import shared_seen
        acc = (self.account or {}).get("id", "")
        for p in playlists:
            row = self._side_row(("playlist", p.id, p.name), p.name, "lidio-cassette-symbolic" if getattr(p, "mixtape", False) else "view-list-symbolic", _("Playlists"))
            self._mark_shared(row, shared_seen.get(acc, p.id))
            # Michelle 12.11. (gap 9, like Android's long press): a right click on a playlist or Mixtape gives its menu.
            menu = Gtk.GestureClick(button=3)
            menu.connect("pressed", lambda g, n, x, y, row=row, p=p: self._side_menu(row, p, x, y))
            row.add_controller(menu)
        # Card c3186684: which ones are shared – learnt in the background, one a second, once a day.
        if hasattr(self.server, "sharing") and getattr(self.server, "kind", "") != "local":
            def told(pid, line):
                GLib.idle_add(lambda: (self._mark_shared(self._side_row_for(pid), line), False)[1])
            shared_seen.learn(self.server, acc, list(playlists), shared_line, told)
        if self.server:
            self._side_row("new-playlist", _("Neue Playlist …"), "list-add-symbolic", _("Playlists"))
            # Olaf 12.11.: what one took out of one's library comes back from here (it stayed on the server for the others).
            if hasattr(self.server, "hidden_playlists"):
                self._side_row("hidden-playlists", _("Entfernte Playlists …"), "edit-undo-symbolic", _("Playlists"))
        for i in range(400):
            row = self.sidebar.get_row_at_index(i)
            if row is None:
                break
            if selected is not None and row.key == selected:
                self.sidebar.select_row(row); break
        self._sel_guard = False

    def _side_menu(self, row, p, x, y):
        def show(r):
            _p, tracks = r
            if row.get_parent() is None:
                return
            btn = self.playlist_menu(p, tracks)
            pop = btn.get_popover(); btn.set_popover(None)
            pop.set_parent(row); pop.set_has_arrow(True)
            rect = Gdk.Rectangle(); rect.x, rect.y, rect.width, rect.height = int(x), int(y), 1, 1
            pop.set_pointing_to(rect)
            pop.connect("closed", lambda q: GLib.idle_add(lambda: (q.get_parent() is not None and q.unparent(), False)[1]))
            pop.popup()
        run(lambda: self.server.playlist(p.id), show, self.toast)

    def library_edit_dialog(self):
        d = Adw.AlertDialog(heading=_("Mediathek bearbeiten"), body=_("Was in der Seitenleiste unter „Mediathek“ steht."))
        lst = Gtk.ListBox(css_classes=["boxed-list"], selection_mode=Gtk.SelectionMode.NONE)
        hidden = set(self.app._setting("mediathek-aus", []))
        for key, text, _icon in self.ENTRIES:
            row = Adw.SwitchRow(title=text, active=key not in hidden)

            def flip(r, _p, key=key):
                h = set(self.app._setting("mediathek-aus", []))
                (h.discard if r.get_active() else h.add)(key)
                self.app._set("mediathek-aus", sorted(h))
                self._fill_sidebar(self._playlists)
            row.connect("notify::active", flip)
            lst.append(row)
        d.set_extra_child(lst)
        d.add_response("ok", _("Fertig")); d.set_close_response("ok")
        d.present(self)

    def _pin_tracks(self, kind, pid, then):
        run(lambda: (self.server.album(pid) if kind == "album" else self.server.playlist(pid))[1], then, self.toast)

    def _pin_menu(self, row, pin, x, y):
        """Gap 10 (like Android's pin menu): what a click does – open, play, shuffle – and „Automatisch laden“ (what is in it, and
        what comes into it later, kept on this computer)."""
        kind, pid, name = pin
        k = f"{kind}:{pid}"
        actions = self.app._setting("pin-aktion", {})
        auto = self.app._setting("pin-automatisch", [])
        pop = Gtk.Popover(has_arrow=True); col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        col.append(Gtk.Label(label=_("Beim Klicken"), xalign=0, css_classes=["dim", "caption"], margin_start=8, margin_top=4))
        first = None
        for value, text in (("open", _("Öffnen")), ("play", _("Wiedergabe")), ("shuffle", _("Zufall"))):
            b = Gtk.CheckButton(label=text, active=actions.get(k, "open") == value, group=first, margin_start=4)
            first = first or b

            def chosen(btn, value=value):
                if btn.get_active():
                    a = self.app._setting("pin-aktion", {}); a[k] = value; self.app._set("pin-aktion", a)
            b.connect("toggled", chosen); col.append(b)
        col.append(Gtk.Separator(margin_top=4, margin_bottom=4))
        keep = Gtk.CheckButton(label=_("Automatisch laden"), active=k in auto, margin_start=4)
        keep.set_tooltip_text(_("Was darin ist und später dazukommt, liegt auch auf diesem Computer."))

        def keep_changed(btn):
            a = [x for x in self.app._setting("pin-automatisch", []) if x != k]
            if btn.get_active():
                a.append(k)
                self._pin_tracks(kind, pid, lambda t: self.app.offline.download([x for x in t if not self.app.offline.has(x)]))
            self.app._set("pin-automatisch", a)
        keep.connect("toggled", keep_changed); col.append(keep)
        col.append(Gtk.Separator(margin_top=4, margin_bottom=4))
        unpin = Gtk.Button(label=_("Nicht mehr anheften"), css_classes=["flat"]); unpin.get_child().set_xalign(0)
        unpin.connect("clicked", lambda *_a: (pop.popdown(), self.toggle_pin(pin)))
        col.append(unpin)
        pop.set_child(col); pop.set_parent(row)
        rect = Gdk.Rectangle(); rect.x, rect.y, rect.width, rect.height = int(x), int(y), 1, 1
        pop.set_pointing_to(rect)
        pop.connect("closed", lambda q: GLib.idle_add(lambda: (q.get_parent() is not None and q.unparent(), False)[1]))
        pop.popup()

    def sync_auto_pins(self):
        """Gap 10: the pins kept on this computer – what came into them since is loaded (after connecting, quietly)."""
        server = self.server
        if server is None or getattr(server, "kind", "") == "local":
            return
        for k in self.app._setting("pin-automatisch", []):
            kind, _sep, pid = k.partition(":")
            self._pin_tracks(kind, pid, lambda t: self.app.offline.download([x for x in t if not self.app.offline.has(x)]) if self.server is server else None)

    def _side_row(self, key, text, icon, section):
        box = Gtk.Box(spacing=10)
        box.append(Gtk.Image.new_from_icon_name(icon)); box.append(label(text))
        row = Gtk.ListBoxRow(child=box); row.key, row.section = key, section
        self.sidebar.append(row)
        return row

    def _side_row_for(self, playlist_id):
        for i in range(400):
            row = self.sidebar.get_row_at_index(i)
            if row is None:
                return None
            if isinstance(row.key, tuple) and row.key[0] == "playlist" and row.key[1] == playlist_id:
                return row

    def _mark_shared(self, row, line):
        """A small people symbol at the end of a shared playlist's row, the words as its tooltip (card c3186684)."""
        if row is None:
            return
        box = row.get_child(); old = getattr(row, "shared_icon", None)
        if old is not None:
            box.remove(old); row.shared_icon = None
        if line:
            icon = Gtk.Image(icon_name="system-users-symbolic", css_classes=["dim"], hexpand=True, halign=Gtk.Align.END)
            box.append(icon); row.shared_icon = icon
        row.set_tooltip_text(line)

    def _side_header(self, row, before):
        if before is None or before.section != row.section:
            row.set_header(label(row.section.upper(), "sidebar-heading"))
        else:
            row.set_header(None)

    def _side_selected(self, box, row):
        if row is None or getattr(self, "_sel_guard", False):
            return
        self.show_page(row.key, from_sidebar=True)

    # ---------- pages ----------
    def upload_dialog(self):
        if PRIVAT:
            PRIVAT_UI.upload_dialog(self)

    def _page(self, title, child, tag=None):
        # Card a9a752f0: a page without its own scrolling (welcome, status pages) also keeps room beside the glass sidebar.
        if not isinstance(child, Gtk.ScrolledWindow):
            self._keep_look(child, bleed=False, scroll=False)
        page = Adw.NavigationPage(title=title, child=child)
        if tag:
            page.set_tag(tag)
        return page

    def show_page(self, key, from_sidebar=False):
        if key == "radio":
            # Card af556d77: the radio needs no server.
            self.nav.replace([self.radio_page()]); return
        if not self.server:
            return
        if key == "new-playlist":
            self.sidebar.unselect_all(); self.new_playlist(); return
        if key == "upload":
            self.sidebar.unselect_all(); self.upload_dialog(); return
        if key == "hidden-playlists":
            self.sidebar.unselect_all(); self.hidden_playlists_dialog(); return
        if isinstance(key, tuple) and key[0] == "pin":
            # Michelle 12.11. (gap 10, like Android's Pins.action): a pin may play or shuffle at a click instead of opening.
            act = self.app._setting("pin-aktion", {}).get(f"{key[1]}:{key[2]}", "open")
            if act in ("play", "shuffle") and from_sidebar:
                self._pin_tracks(key[1], key[2], lambda t: self.player.play(self.server, t, shuffled=act == "shuffle"))
            page = self.album_page(key[2]) if key[1] == "album" else self.playlist_page(key[2], key[3])
        elif isinstance(key, tuple) and key[0] == "playlist":
            page = self.playlist_page(key[1], key[2])
        elif key == "start":
            page = self.start_page()
        elif key == "new":
            page = self.new_page()
        elif key in ("podcasts", "books"):
            page = self.spoken_page(key)
        elif key == "mixtapes":
            page = self.mixtapes_page()
        elif key == "playlists":
            page = self.playlists_page()
        elif key == "netz" and PRIVAT:
            page = PRIVAT_UI.library_page(self)
        elif key == "web-lists":
            page = self.web_lists_page()
        elif key == "genres":
            page = self.genres_page()
        elif key == "downloaded":
            page = self.downloaded_page()
        elif key == "recent":
            page = self.albums_page(_("Zuletzt hinzugefügt"), "newest")
        elif key == "albums":
            page = self.albums_page(_("Alben"), "title", sortable=True)
        elif key == "artists":
            page = self.artists_page()
        elif key == "tracks":
            page = self.all_tracks_page()
        elif key == "favorites":
            page = self.tracks_page(_("Lieblingstitel"), self.server.favorites,
                                    ("starred-symbolic", _("Noch keine Lieblingstitel"),
                                     _("Klicke bei einem Titel auf den Stern ☆ – deine Lieblingstitel sammeln sich hier und im Lieblings-Mix.")))
        else:
            return
        self.nav.replace([page])

    def push(self, page):
        self.nav.push(page)

    def neue_kassette(self):
        """Card dd6a3d1c point 1: „Neue Kassette …“ – an empty playlist planned for a C-60 (changeable right away)."""
        from . import kassette as K
        from .kassetteui import einrichten
        if not hasattr(self.server, "create_playlist"):
            self.toast(_("Diese Quelle kann keine Playlists anlegen.")); return

        def angelegt(p):
            k = K.Kassette()
            if hasattr(self.server, "set_kassette"):
                self.server.set_kassette(p.id, k.tag())
            p.kassette = k.tag()
            return p

        def offen(p):
            if not hasattr(self.server, "set_kassette"):
                d = dict(self.app._setting("kassetten", {})); d[p.id] = p.kassette; self.app._set("kassetten", d)
            self.reload_playlists(select=p.id)
            self.nav.replace([self.playlist_page(p.id, p.name)])
            einrichten(self, p, [], lambda: self._reload_playlist_page(p))
        self._ask_name(_("Neue Kassette"), _("Kassette"), _("Anlegen"),
                       lambda name: run(lambda: angelegt(self.server.create_playlist(name, [])), offen, self.toast))

    def einleger_aus_playlist(self, p, tracks):
        """Card 33f6d44c point 1: a design with everything filled in – title, artist, tape, the sides with times, the cover
        from the own server (copied into the draft's folder; nothing from the net)."""
        from .einleger import editor, projekt as EP
        from .kassetteui import kassette_von, _pause
        from . import kassette as K
        k = kassette_von(self, p)
        zeile = lambda t: {"titel": t.title, "interpret": t.artist, "dauer": t.duration or 0}
        if k:
            a, b = K.seiten(tracks, k, _pause(self))
            seiten = {"A": [zeile(t) for i, t in a.titel if i not in a.ueber], "B": [zeile(t) for i, t in b.titel if i not in b.ueber]}
        else:
            seiten = {"A": [zeile(t) for t in tracks], "B": []}
        artists = {t.artist for t in tracks if t.artist}
        pr = EP.neu(p.name, artists.pop() if len(artists) == 1 else _("Verschiedene Interpreten"), seiten, None, k.name if k else "")
        pr["inhalt"]["datum"] = __import__("time").strftime("%d.%m.%Y")     # card 33f6d44c point 17: the date of the tape
        server = self.server

        def cover():
            import urllib.request
            url = server.cover_url(p.cover_id, 1200) if getattr(p, "cover_id", None) else \
                (server.cover_url(tracks[0].cover_id, 1200) if tracks and tracks[0].cover_id else None)
            if not url:
                return None
            ziel = os.path.join(EP.ORDNER, "bilder", f"{pr['id']}-cover.jpg")
            os.makedirs(os.path.dirname(ziel), exist_ok=True)
            if url.startswith("file://"):
                from urllib.parse import unquote, urlparse
                import shutil
                shutil.copyfile(unquote(urlparse(url).path), ziel)
            else:
                with urllib.request.urlopen(url, timeout=20) as r, open(ziel, "wb") as f:
                    f.write(r.read())
            return ziel

        def fertig(pfad):
            pr["inhalt"]["cover"] = pfad
            editor.oeffnen(self, pr)
        run(cover, fertig, lambda _m: fertig(None))

    def einleger_menue(self):
        """Menu bar „Einleger gestalten …“: the playlist opened last, else an empty design or a saved draft."""
        from .einleger import editor
        b = getattr(self, "_brennbar", None)
        if b and len(b) > 3 and b[3] is not None:
            self.einleger_aus_playlist(b[3], b[0]); return
        editor.oeffnen(self)

    def _reload_playlist_page(self, p):
        self.nav.replace([self.playlist_page(p.id, p.name)])

    def _scroll(self, child, bleed=False):
        """bleed: the page's sideways shelves run on under the glass sidebar (Olaf 11.11.: „ja“) – see glass_inset."""
        s = follow_scroll(Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True))
        # Modern: room below the last row (floating player), under the toolbar and beside the glass sidebar – see _keep_look.
        self._keep_look(child, bleed=bleed, scroll=True)
        s.set_child(child)
        return s

    SIDE_ROOM = 244

    def _text_scale(self):
        try:
            return max(1.0, Gtk.Settings.get_default().get_property("gtk-xft-dpi") / (96 * 1024))
        except Exception:      # noqa: BLE001
            return 1.0

    def _fit_side_to_text(self, *_a):
        """Michelle 11.11. (card eb40c659): at 200 % the glass sidebar cut its entries („Playlists i…“) – it grows with the text,
        at most 1.4×, so the pages keep their room. The pages' margins and the shelves under it follow."""
        # Michelle 11.11. (card 80ec836d): at 760 px with 200 % text the capsule needed 749 + 16 px and the menu button fell off –
        # the smallest window grows with the text, too (900 px at 200 % was measured fine).
        self.set_size_request(int(760 + 140 * (min(self._text_scale(), 2.0) - 1)), 520)
        room = int(232 * min(self._text_scale(), 1.4)) + 12
        if room == self.SIDE_ROOM:
            return
        for child in self._open_page_children():
            if child.lidio_look.get("bleed"):
                self._glass_uninset(child)          # with the old width, before it changes
        self.SIDE_ROOM = room
        self.apply_look()

    def _keep_look(self, child, bleed, scroll):
        """Michelle 11.11.: a page keeps the margins of the look it was made in – switched to Modern, an album page from the Classic
        look lay under the glass sidebar (and Classic kept a 244 px gap). Its own margins are noted once and set for the look now;
        apply_look sets them again for every page that is still there."""
        if not hasattr(child, "lidio_look"):
            child.lidio_look = {"start": child.get_margin_start(), "top": child.get_margin_top(), "bottom": child.get_margin_bottom(),
                                "bleed": bleed, "scroll": scroll}
        self._look_margins(child)

    def _side_shown(self):
        """The glass sidebar floats over the pages (Modern) and is not stepped aside for the queue (narrow window)."""
        return self.app._setting("modern", True) and not getattr(self, "_side_aside", False)

    def _place_capsule(self):
        """Beside the floating sidebar, or – in a narrow window (card 80ec836d) or with the sidebar stepped aside – across the whole
        width, the sidebar then ending above it."""
        modern = self.app._setting("modern", True)
        narrow = getattr(self, "_narrow", False)
        beside = modern and not narrow and not getattr(self, "_side_aside", False)
        self.capsule.set_margin_start(self._side_edge() if beside else (16 if modern else 0))
        side = getattr(self, "side", None)
        if side is not None:
            (side.add_css_class if modern and narrow else side.remove_css_class)("above-capsule")

    def _side_edge(self):
        """Where the capsule may begin beside the floating sidebar. Olaf 13.11. (card 40e347d5): its left edge lay on the sidebar –
        the sidebar takes its natural width (long playlist names, big text), which can be more than SIDE_ROOM. So its real right
        edge counts, measured once it is laid out, plus the same 12 px gap."""
        side = getattr(self, "side", None)
        if side is not None and side.get_visible() and side.get_parent() is self.content_over:
            ok, b = side.compute_bounds(self.content_over)
            if ok and b.get_width() > 0:
                return max(self.SIDE_ROOM, int(b.get_x() + b.get_width() + 0.5) + 12)
        return self.SIDE_ROOM

    def _follow_side_edge(self):
        """The sidebar's width can change after it is laid out (playlists loaded, text size) – the capsule follows."""
        if not self.app._setting("modern", True) or getattr(self, "_narrow", False) or getattr(self, "_side_aside", False):
            return
        edge = self._side_edge()
        if edge != self.capsule.get_margin_start():
            self.capsule.set_margin_start(edge)

    def _side_for_panel(self, *_a):
        """Like Music on the Mac: in a narrow window the sidebar steps aside while the queue or the lyrics are open (Michelle 11.11.:
        sidebar and queue both over the page left ~400 px of it), and comes back when they close."""
        aside = self.app._setting("modern", True) and self.inner.get_collapsed() and self.inner.get_show_sidebar()
        if aside == getattr(self, "_side_aside", False):
            return
        self._side_aside = aside
        self.side.set_visible(not aside)
        self._place_capsule()
        self._relook_pages()

    def _look_margins(self, child):
        modern = self.app._setting("modern", True)
        side = self._side_shown()
        o = child.lidio_look
        if o["scroll"] or getattr(child, "lidio_top", False):
            child.set_margin_top(max(o["top"], 46) if modern else o["top"])          # card a9a752f0: under the floating toolbar
        if o["scroll"]:
            child.set_margin_bottom(max(o["bottom"], 96) if modern else o["bottom"])  # room for the floating player
        if o["bleed"]:
            if side:
                child.set_margin_start(o["start"]); self.glass_inset(child)
            else:
                self._glass_uninset(child)
        else:
            child.set_margin_start(max(o["start"], self.SIDE_ROOM) if side else o["start"])   # beside the floating glass sidebar

    def _glass_uninset(self, w):
        """Undoes glass_inset (Classic look: the sidebar is beside the page, nothing runs under it)."""
        if getattr(w, "glass_inset_done", False):
            w.glass_inset_done = False
            if isinstance(w, Gtk.ScrolledWindow) and w.get_policy()[1] == Gtk.PolicyType.NEVER:
                inner = w.get_child()
                if isinstance(inner, Gtk.Viewport):
                    inner = inner.get_child()
                if inner is not None:
                    inner.set_margin_start(max(0, inner.get_margin_start() - self.SIDE_ROOM))
            else:
                w.set_margin_start(max(0, w.get_margin_start() - self.SIDE_ROOM))
            return
        c = w.get_first_child()
        while c is not None:
            self._glass_uninset(c); c = c.get_next_sibling()

    def glass_inset(self, w):
        """Olaf 11.11. („Seitenleiste durchlaufen: ja“), like Music on macOS 27: a shelf that scrolls sideways reaches under the glass
        sidebar – its first tile starts beside it, the next ones pass beneath the glass; headings and text keep their room beside it.
        Called again for what a page adds later (each widget is moved once)."""
        if not self._side_shown() or getattr(w, "glass_inset_done", False):
            return
        if isinstance(w, Gtk.Box) and w.get_orientation() == Gtk.Orientation.VERTICAL and set(w.get_css_classes()) <= {"vertical"}:
            c = w.get_first_child()
            while c is not None:
                self.glass_inset(c); c = c.get_next_sibling()
            return          # a plain column: what comes into it later is moved when the page asks again
        w.glass_inset_done = True
        if isinstance(w, Gtk.ScrolledWindow) and w.get_policy()[1] == Gtk.PolicyType.NEVER:
            inner = w.get_child()
            if isinstance(inner, Gtk.Viewport):
                inner = inner.get_child()
            if inner is not None:
                inner.set_margin_start(inner.get_margin_start() + self.SIDE_ROOM)
            return
        w.set_margin_start(w.get_margin_start() + self.SIDE_ROOM)

    def _loading(self):
        return Adw.StatusPage(title=_("Wird geladen …"))

    def problem_banner(self, text):
        """The compact form of problem_status for a page with shelves: one line with its button."""
        auth = str(text).startswith(_("Anmeldung abgelehnt"))
        b = Adw.Banner(title=_("Anmeldung abgelaufen – melde dich in den Einstellungen neu an.") if auth else str(text), revealed=True)
        if auth:
            b.set_button_label(_("Neu anmelden"))
            b.connect("button-clicked", lambda *_: self.app.settings_dialog())
        return b

    def problem_status(self, text, retry=None):
        """Michelle 10.11.: a page that cannot load says so itself (like Android's „Der Server antwortet nicht“) – a refused
        sign-in with „Neu anmelden“, anything else with its reason and „Erneut versuchen“. Reliable also without the toast layer."""
        auth = str(text).startswith(_("Anmeldung abgelehnt"))
        page = Adw.StatusPage(icon_name="dialog-password-symbolic" if auth else "network-error-symbolic",
                              title=_("Anmeldung abgelaufen") if auth else _("Der Server antwortet nicht."),
                              description=_("Dein Server hat die Anmeldung abgelehnt. Melde dich in den Einstellungen neu an.") if auth else GLib.markup_escape_text(str(text)))
        if auth or retry:
            b = Gtk.Button(label=_("Neu anmelden") if auth else _("Erneut versuchen"), css_classes=["pill", "suggested-action"], halign=Gtk.Align.CENTER)
            b.connect("clicked", lambda *_: self.app.settings_dialog() if auth else retry())
            page.set_child(b)
        return page

    def albums_page(self, title, order, sortable=False):
        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        top = Gtk.Box(margin_start=28, margin_end=28, margin_top=20, margin_bottom=8)
        top.append(label(title, "large-title"))
        grid = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, min_children_per_line=2, max_children_per_line=12,
                           column_spacing=22, row_spacing=22, margin_start=28, margin_end=28, margin_bottom=28, valign=Gtk.Align.START)
        # Michelle 12.11. (gap 26, like Android): the albums' order chosen last stays.
        if sortable:
            order = self.app._setting("alben-sortierung", order)
        state = {"order": order, "offset": 0, "busy": False, "done": False, "start": 0,
                 "fav": sortable and self.can_favorite("album") and bool(self.app._setting("alben-nur-favoriten", False))}

        def more():
            if state["busy"] or state["done"]:
                return
            state["busy"] = True
            if state["fav"]:
                # Card cfbba4ad: the favourite albums are few – one question, no pages.
                def got(albums):
                    added(albums); state["done"] = True
                    if not albums:
                        grid.append(Gtk.Label(label=_("Noch keine Lieblingsalben") + " – " + _("Tippe oben auf einer Albumseite auf ★."), css_classes=["dim"]))
                run(lambda: self.server.favorite_albums(state["order"]), got, failed)
                return
            run(lambda: self.server.albums(state["order"], 120, state["offset"]), added, failed)

        def less():
            """After a jump (A–Z): scrolled back to the top, the albums before go in above."""
            if state["busy"] or state["start"] <= 0:
                return
            state["busy"] = True
            begin = max(0, state["start"] - 120); size = state["start"] - begin

            def put(albums):
                state["busy"] = False; state["start"] = begin if albums else 0
                adj = scroll.get_vadjustment(); before = adj.get_upper()
                for i, a in enumerate(albums):
                    grid.insert(self.album_tile(a), i)
                GLib.idle_add(lambda: (adj.set_value(adj.get_value() + adj.get_upper() - before), False)[1])
            run(lambda: self.server.albums(state["order"], size, begin), put, failed)

        def failed(text):
            state["busy"] = False
            if state["offset"] == 0 and not getattr(outer, "problem", None):
                outer.problem = self.problem_status(text, lambda: (outer.remove(outer.problem), setattr(outer, "problem", None), more()))
                outer.insert_child_after(outer.problem, top)
            self.toast(text)

        index = None
        if sortable and hasattr(self.server, "place_of"):
            # Michelle 12.11. (gap 24/20, like Android): in the order by title an A–Z index – one counting question, loaded from there.
            index = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, valign=Gtk.Align.CENTER, margin_end=6, css_classes=["az-index"],
                            visible=state["order"] == "title" and not state["fav"])
            server = self.server

            def jump(letter):
                def landed(n):
                    while (c := grid.get_first_child()) is not None:
                        grid.remove(c)
                    state.update(offset=n, start=n, done=False, busy=False)
                    scroll.get_vadjustment().set_value(0)
                    more()
                run(lambda: server.place_of("MusicAlbum", letter), landed, self.toast)
            for letter in ["#"] + [chr(c) for c in range(ord("A"), ord("Z") + 1)]:
                b = Gtk.Button(label=letter, css_classes=["flat", "az-letter"]); b.connect("clicked", lambda *_a, l=letter: jump(l))
                b.update_property([Gtk.AccessibleProperty.LABEL], [_("Zu {letter}", letter=letter)])
                index.append(b)

        def added(albums):
            if getattr(outer, "problem", None):
                outer.remove(outer.problem); outer.problem = None
            state["busy"] = False; state["offset"] += len(albums); state["done"] = len(albums) < 120
            for a in albums:
                grid.append(self.album_tile(a))

        if sortable:
            spacer = Gtk.Box(hexpand=True); top.append(spacer)
            choices = [("title", pgettext("Sortierung", "Titel")), ("artist", _("Interpret")), ("year", _("Erscheinungsjahr")), ("newest", _("Zuletzt hinzugefügt")), ("recent", _("Zuletzt gespielt"))]
            drop = Gtk.DropDown.new_from_strings([c[1] for c in choices]); drop.set_tooltip_text(_("Sortieren nach"))
            drop.add_css_class("glass-chip")      # card a9a752f0: like the toolbar's buttons
            drop.set_valign(Gtk.Align.CENTER)
            keys = [c[0] for c in choices]
            if order in keys:
                drop.set_selected(keys.index(order))

            def resort(d, _):
                state.update(order=choices[d.get_selected()][0], offset=0, done=False, start=0)
                if index is not None:
                    index.set_visible(state["order"] == "title")
                self.app._set("alben-sortierung", state["order"])
                while (c := grid.get_first_child()) is not None:
                    grid.remove(c)
                more()
            drop.connect("notify::selected", resort)
            if self.can_favorite("album"):
                def refilter(on):
                    state.update(fav=on, offset=0, done=False, start=0, busy=False)
                    if index is not None:
                        index.set_visible(not on and state["order"] == "title")
                    while (c := grid.get_first_child()) is not None:
                        grid.remove(c)
                    more()
                fav = self._fav_filter("alben-nur-favoriten", refilter); fav.set_margin_end(8)
                top.append(fav)
            top.append(drop)
        outer.append(top); outer.append(grid)
        scroll = self._scroll(outer)
        scroll.get_vadjustment().connect("value-changed", lambda adj: more() if adj.get_value() + adj.get_page_size() > adj.get_upper() - 600 else
                                         (less() if adj.get_value() < 300 and state["start"] > 0 else None))
        more()
        if index is None:
            return self._page(title, scroll)
        body = Gtk.Box(); scroll.set_hexpand(True); body.append(scroll); body.append(index)
        return self._page(title, body)

    def album_tile(self, album):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, width_request=180)
        cover = Cover(180, 8)
        server = self.server
        cover.show(server.cover_url(album.cover_id or album.id, 360), fallback=lambda: server.album_cover(album.id, 360))
        box.append(cover)
        # Labels must not ask for their full text width, or the grid puts only two albums in a line.
        for text, css in ((album.title, "tile-title"), (album.artist, "dim")):
            l = label(text, css); l.set_max_width_chars(1); l.set_hexpand(True); box.append(l)
        click = Gtk.GestureClick(); click.connect("released", lambda *_: self.push(self.album_page(album.id)))
        box.add_controller(click)
        box.set_cursor(Gdk.Cursor.new_from_name("pointer"))
        menu = self._collection_menu(lambda: self.server.album(album.id)[1], ("album", album.id, album.title))
        right = Gtk.GestureClick(button=3); right.connect("pressed", lambda g, n, x, y: (menu.set_parent(box) if not menu.get_parent() else None, menu.popup()))
        box.add_controller(right)
        return box

    def _collection_menu(self, tracks_of, pin=None):
        pop = Gtk.Popover(has_arrow=True)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        if pin:
            pinned = self.is_pinned(pin)
            b = Gtk.Button(label=_("Nicht mehr anheften") if pinned else _("Anheften"), css_classes=["flat"]); b.get_child().set_xalign(0)
            b.connect("clicked", lambda *_: (pop.popdown(), self.toggle_pin(pin)))
            col.append(b)
        for text, act in [(_("Wiedergabe"), lambda t: self.player.play(self.server, t)), (_("Zufall"), lambda t: self.player.play(self.server, t, shuffled=True)),
                          (_("Als Nächstes spielen"), lambda t: self.player.play_next(t)), (_("Zuletzt spielen"), lambda t: self.player.add(t))]:
            b = Gtk.Button(label=text, css_classes=["flat"]); b.get_child().set_xalign(0)
            b.connect("clicked", lambda w, a=act: (pop.popdown(), run(tracks_of, a)))
            col.append(b)
        if pin and pin[0] == "album":
            # Michelle 12.11. (gap 55, like Android's album menu): into a playlist or Mixtape, and an own cover.
            source = type("Item", (), {"id": pin[1], "name": pin[2], "item_kind": "album"})()
            if hasattr(self.server, "add_to_playlist"):
                b = Gtk.Button(label=_("Zur Playlist hinzufügen …"), css_classes=["flat"]); b.get_child().set_xalign(0)
                b.connect("clicked", lambda *_a: (pop.popdown(), run(tracks_of, lambda t: self._choose_playlist(t, source))))
                col.append(b)
            if hasattr(self.server, "set_cover"):
                b = Gtk.Button(label=_("Cover wählen …"), css_classes=["flat"]); b.get_child().set_xalign(0)
                b.connect("clicked", lambda *_a: (pop.popdown(), self.cover_dialog(source)))
                col.append(b)
            # Michelle 12.11. (gap 55, like Android's album menu): „Teilen“ – the album's titles as a LiDio link.
            share = Gtk.Button(label=_("Teilen (Link kopieren)"), css_classes=["flat"]); share.get_child().set_xalign(0)
            server, account = self.server, self.account

            def shared(tracks, name=pin[2]):
                from .share import SharedList
                items = [(t.artist, t.title) for t in tracks if t.title]
                if not items:
                    self.toast(_("Noch keine Titel zum Teilen.")); return
                run(lambda: SharedList(self.app.share_id(account, server), "", name, items).text(),
                    lambda text: (self.get_clipboard().set(text), self.toast(_("Link kopiert – z. B. in Signal einfügen."))), self.toast)
            share.connect("clicked", lambda *_a: (pop.popdown(), run(tracks_of, shared)))
            col.append(share)
            # Like Android: „Automatisch laden“ for an album pinned to Start – what is in it stays on this computer.
            if self.is_pinned(pin) and getattr(self.server, "kind", "") != "local":
                k = f"{pin[0]}:{pin[1]}"
                auto = k in self.app._setting("pin-automatisch", [])
                b = Gtk.Button(label=_("Nicht mehr automatisch laden") if auto else _("Automatisch laden"), css_classes=["flat"]); b.get_child().set_xalign(0)

                def flip(*_a, k=k, auto=auto):
                    pop.popdown()
                    a = [x for x in self.app._setting("pin-automatisch", []) if x != k]
                    if not auto:
                        a.append(k)
                        run(tracks_of, lambda t: self.app.offline.download([x for x in t if not self.app.offline.has(x)]))
                    self.app._set("pin-automatisch", a)
                    self.toast(_("„{name}“ wird nicht mehr automatisch geladen.", name=pin[2]) if auto else
                               _("„{name}“ bleibt auf diesem Computer – auch was später dazukommt.", name=pin[2]))
                b.connect("clicked", flip); col.append(b)
        # Card 7a5f8454 (Olaf 18.11.): the album onto a CD, like Music's „Playlist auf Disc brennen“
        if pin and pin[0] == "album":
            b = Gtk.Button(label=_("Auf CD brennen …"), css_classes=["flat"]); b.get_child().set_xalign(0)
            b.connect("clicked", lambda *_a: (pop.popdown(), run(tracks_of, lambda t: self.brennen(t, pin[2]))))
            col.append(b)
        if getattr(self.server, "kind", "") != "local":
            # Olaf 12.11.: a list's downloads go from its menu, after a question – the tick on ↓ only shows.
            gone = Gtk.Button(label=_("Downloads entfernen"), css_classes=["flat", "destructive-text"]); gone.get_child().set_xalign(0)
            gone.connect("clicked", lambda *_a: (pop.popdown(), run(tracks_of, lambda t: self.ask_unload([x for x in t if self.app.offline.has(x)], pin[2] if pin else None))))
            col.append(gone)
        pop.set_child(col)
        return pop

    def brennen(self, tracks, titel, interpret=None, playlist=None):
        from .brennenui import oeffnen
        # Card dd6a3d1c: a cassette playlist burns side A and B (CD-Text A1/B1, silence to the end of side A)
        k = None
        if playlist is not None:
            from .kassetteui import kassette_von, brenn_posten
            k = kassette_von(self, playlist)
        if k:
            plan = lambda pause_s: brenn_posten(list(tracks), k, pause_s)
            plan.synchron = k.stille == 1          # the sheet reminds of DIRECTION on the deck
            oeffnen(self, list(tracks), f"{titel} ({k.name})", interpret, plan)
        else:
            oeffnen(self, list(tracks), titel, interpret)

    def brennen_aktuell(self):
        """Menu bar „Auf CD brennen …“: the playlist or album opened last."""
        b = getattr(self, "_brennbar", None)
        if not b or not b[0]:
            self.toast(_("Erst eine Playlist oder ein Album öffnen."))
            return
        self.brennen(*b[:3], playlist=b[3] if len(b) > 3 else None)

    def album_page(self, album_id):
        page_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        page = self._page(_("Album"), self._scroll(page_box))

        def show(r):
            album, tracks = r
            page.set_title(album.title)
            self._brennbar = (tracks, album.title, album.artist)      # card 7a5f8454: „Ablage → Auf CD brennen …“
            head = Gtk.Box(spacing=28, margin_start=36, margin_end=36, margin_top=30, margin_bottom=10)
            cover = Cover(260, 10); cover.show(self.server.cover_url(album.cover_id, 600) if album.cover_id else
                                                 (self.server.cover_url(tracks[0].cover_id, 600) if tracks and tracks[0].cover_id else None))
            head.append(cover)
            info = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, valign=Gtk.Align.END, hexpand=True)
            info.append(label(album.title, "album-title", wrap=True, lines=2))
            # Michelle 12.11.: the flat button's own padding moved the name ~17 px in from the title – flush now.
            artist = Gtk.Button(css_classes=["flat", "flush-link"], halign=Gtk.Align.START); artist.set_child(label(album.artist, "album-artist"))
            # Michelle 12.11. (gap 21): without the server's artist id the name still leads to the artist (looked up by name).
            if album.artist:
                artist.connect("clicked", lambda *_: self.open_credit(album.artist, album.artist_id))
            info.append(artist)
            info.append(label(" · ".join(x for x in [self.genre_name(album.genre) if album.genre else "", str(album.year or "")] if x).upper(), "dim caption"))
            info.append(self._play_buttons(tracks, self._fav_button("album", album.id)))
            head.append(info)
            page_box.append(head)
            # Card 8a7dfec3: the same title twice (two files of one song) – hidden on album pages, too, like on Android.
            tracks = self._dedup(tracks)
            lst = self.track_list(tracks, numbers=True)
            page_box.append(lst)
            # Like Android: an album on several CDs shows its CD heads, the gaps only on a single CD (their place is one count).
            if PRIVAT and getattr(self.server, "kind", "") != "local" and len({t.disc or 1 for t in tracks}) <= 1:
                # Card d46a54bc (Olaf 12.11.: „ubuntu soll mir genau wie android die möglichkeit geben das album zu vervollständigen“):
                # the album at YouTube Music – what the server lacks greyed at its place, above it how many and "Alle laden".
                at = page_box.get_last_child()

                def gaps(r, tracks=tracks):
                    missing, order, total = r
                    if not missing or lst.get_parent() is None:
                        return
                    import types
                    lack = types.SimpleNamespace(id=None, name=album.title, missing=missing, total=total,
                                                 album_artist=album.artist or (tracks[0].artist if tracks else "") or "Various Artists")
                    new = self.track_list(PRIVAT.album_sorted(tracks, order), numbers=True)
                    rows = PRIVAT_UI.missing_rows(self, lack, tracks)
                    for row in sorted((x for x in rows if x.position), key=lambda x: x.position):
                        new.insert(row, row.position - 1)
                    for row in rows:
                        if not row.position:
                            new.append(row)
                    page_box.insert_child_after(PRIVAT_UI.missing_tools(self, lack, None), head)
                    page_box.insert_child_after(new, lst); page_box.remove(lst)
                account = self.account

                def look(tracks=tracks):
                    r = PRIVAT.album_gaps(album, tracks)
                    # Titles without a number get the album's in their files (the Lader), so every app sorts them the same.
                    PRIVAT.number_titles(account, tracks, r[1])
                    return r
                run(look, gaps, lambda e: None)
            foot = label((_("Erschienen {year}\n", year=album.year) if album.year else "") + summary(len(tracks), sum(t.duration for t in tracks)),
                         "dim caption", ellipsize=False)
            foot.set_margin_start(40); foot.set_margin_top(12); foot.set_margin_bottom(30)
            page_box.append(foot)
        run(lambda: self.server.album(album_id), show, self.toast)
        return page

    # ---------- ★ on albums, playlists, artists (card cfbba4ad, Apple Music point 7, like Android) ----------

    def favorite_ids(self, done=None):
        """The server's favourite albums/playlists/artists, asked once per server; done(ids) when they are there."""
        server = self.server
        known = getattr(self, "_fav", None)
        if known and known["server"] is server:
            if done:
                if known["ids"] is None:
                    known["waiting"].append(done)
                else:
                    done(known["ids"])
            return
        self._fav = known = {"server": server, "ids": None, "waiting": [done] if done else []}

        def got(ids):
            if self._fav is known:
                known["ids"] = set(ids or ())
                for w in known.pop("waiting", []):
                    w(known["ids"])
                known["waiting"] = []
        run(lambda: server.favorite_items(), got, lambda _m: got(set()))

    def can_favorite(self, kind):
        return kind in getattr(self.server, "favorite_kinds", ())

    def _fav_button(self, kind, item_id):
        """★ beside Wiedergabe/Zufall: on the server, at once on screen; back if the server says no."""
        if not item_id or not self.can_favorite(kind):
            return None
        b = Gtk.ToggleButton(icon_name="non-starred-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER)
        b.busy = True

        def show(on):
            b.busy = True; b.set_active(on); b.busy = False
            b.set_icon_name("starred-symbolic" if on else "non-starred-symbolic")
            text = _("Aus Favoriten entfernen") if on else _("Favorit")
            b.set_tooltip_text(text); b.update_property([Gtk.AccessibleProperty.LABEL], [text])
        show(False)
        b.touched = False
        # Like Android: a click before the server's list came wins over that list.
        self.favorite_ids(lambda ids: None if b.touched else show(item_id in ids))
        server = self.server

        def toggled(btn):
            if btn.busy:
                return
            on = btn.get_active(); show(on); btn.touched = True
            ids = (self._fav or {}).get("ids")
            if ids is not None:
                (ids.add if on else ids.discard)(item_id)

            def failed(m):
                show(not on)
                if ids is not None:
                    (ids.discard if on else ids.add)(item_id)
                self.toast(m)
            run(lambda: server.set_favorite_item(kind, item_id, on), lambda _r: None, failed)
        b.connect("toggled", toggled)
        return b

    def _fav_filter(self, setting, changed):
        """„Nur Favoriten“ at the top of a list, remembered (like Android)."""
        b = Gtk.ToggleButton(css_classes=["glass-chip"], valign=Gtk.Align.CENTER, active=bool(self.app._setting(setting, False)))
        inner = Gtk.Box(spacing=6); inner.append(Gtk.Image.new_from_icon_name("starred-symbolic")); inner.append(Gtk.Label(label=_("Nur Favoriten")))
        b.set_child(inner); b.update_property([Gtk.AccessibleProperty.LABEL], [_("Nur Favoriten")])
        b.connect("toggled", lambda btn: (self.app._set(setting, btn.get_active()), changed(btn.get_active())))
        return b

    def _play_buttons(self, tracks, extra=None, dedup=True):
        tracks = self._dedup(tracks) if dedup else tracks
        row = Gtk.Box(spacing=12, margin_top=14)
        play = Gtk.Button(css_classes=["red-button"]); play.set_child(Gtk.Label(label=_("▶  Wiedergabe")))
        play.connect("clicked", lambda *_: self.player.play(self.server, tracks))
        shuf = Gtk.Button(css_classes=["red-button"]); shuf.set_child(Gtk.Label(label=_("⤮  Zufall")))
        shuf.connect("clicked", lambda *_: self.player.play(self.server, tracks, shuffled=True))
        row.append(play); row.append(shuf)
        # Michelle 11.11. (card 77d30692): an empty playlist had „Wiedergabe“/„Zufall“ live with nothing to play – greyed, like Music.
        if not tracks:
            play.set_sensitive(False); shuf.set_sensitive(False)
        row.append(Gtk.Box(hexpand=True))
        if tracks and getattr(self.server, "kind", "") != "local":
            d = DownloadButton(self, tracks); self._downloads.append(d); row.append(d)
        if extra:
            row.append(extra)
        return row

    # ---------- pins (Android: "Anheften") ----------
    def pins(self):
        acc = (self.account or {}).get("id", "")
        return [tuple(p) for p in self.app._setting("angeheftet", {}).get(acc, [])]

    def is_pinned(self, pin):
        return any(p[0] == pin[0] and p[1] == pin[1] for p in self.pins())

    def toggle_pin(self, pin):
        acc = (self.account or {}).get("id", "")
        allp = self.app._setting("angeheftet", {})
        mine = [p for p in allp.get(acc, []) if not (p[0] == pin[0] and p[1] == pin[1])]
        if not self.is_pinned(pin):
            mine.insert(0, list(pin))
        allp[acc] = mine[:12]
        self.app._set("angeheftet", allp)
        self._fill_sidebar(self._playlists)
        self.toast(_("Angeheftet – steht jetzt oben in der Seitenleiste") if self.is_pinned(pin) else _("Nicht mehr angeheftet"))

    def _dedup(self, tracks):
        """Setting "Doppelte ausblenden" (card 29c6affc): the same title by the same artist only once – album pages too (8a7dfec3)."""
        from .importing import without_duplicates
        return without_duplicates(tracks) if self.app._setting("doppelte", True) else tracks

    def track_list(self, tracks, numbers=False, show_art=False, playlist=None):
        everything = list(tracks)       # the playlist's own order (its places), before doubles are hidden
        if not numbers:
            tracks = self._dedup(tracks)
        box = Gtk.ListBox(css_classes=["tracklist"], selection_mode=Gtk.SelectionMode.MULTIPLE, margin_start=28, margin_end=28)
        box.set_activate_on_single_click(False)
        self._rows = getattr(self, "_rows", [])
        # Michelle 12.11. (gap 19, like Android): an album on several CDs gets a head "CD 1", "CD 2" … before each.
        discs = numbers and len({t.disc or 1 for t in tracks}) > 1
        for i, t in enumerate(tracks):
            if discs and (i == 0 or (tracks[i - 1].disc or 1) != (t.disc or 1)):
                head = Gtk.ListBoxRow(activatable=False, selectable=False, css_classes=["disc-head"])
                head.set_child(label(f"CD {t.disc or 1}", "section-title")); head.get_child().set_margin_top(12 if i else 0)
                box.append(head)
            row = Gtk.ListBoxRow(); row.track = t
            if i % 2:
                row.add_css_class("odd")
            h = Gtk.Box(spacing=12)
            if show_art:
                c = Cover(36, 4); c.show(self.server.cover_url(t.cover_id, 80) if t.cover_id else None); h.append(c)
            elif numbers:
                h.append(label(str(t.number or i + 1), "track-number", xalign=1))
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
            col.append(label(t.title, "title"))
            row.where = Where(self.app.offline, t, lambda: self.server, net=None if PRIVAT else "absent")
            # Card cb121663 (Olaf: titles cut off too much): in lists with covers the three symbols go small in front of the
            # artist line and the length is left out, like Apple Music; album pages keep both at the end.
            inline = show_art or not numbers
            if inline:
                sub = Gtk.Box(spacing=6); row.where.add_css_class("compact"); sub.append(row.where)
                sub.append(label(t.artist + (f" · {t.album}" if show_art and t.album else ""), "dim caption")); col.append(sub)
            h.append(col)
            row.star = self._make_star(row); h.append(row.star); self._sync_star(row)
            if not inline:
                h.append(label(clock(t.duration) if t.duration else "", "track-time", xalign=1))
                h.append(row.where)
            row.set_child(h)
            right = Gtk.GestureClick(button=3)
            right.connect("pressed", lambda g, n, x, y, row=row, box=box: self._row_menu(box, row, x, y, playlist))
            row.add_controller(right)
            if playlist is not None and not isinstance(playlist, str) and hasattr(self.server, "move_in_playlist") and getattr(t, "entry_id", None):
                # Michelle 12.11. (gap 22, like Android's „Bearbeiten“): drag a title to another place in the playlist.
                drag = Gtk.DragSource(actions=Gdk.DragAction.MOVE)
                drag.connect("prepare", lambda _s, _x, _y, t=t: Gdk.ContentProvider.new_for_value(t.entry_id))
                row.add_controller(drag)
                drop = Gtk.DropTarget.new(GObject.TYPE_STRING, Gdk.DragAction.MOVE)
                drop.connect("drop", lambda _t, value, _x, _y, t=t: self._move_in_playlist(playlist, everything, str(value), t))
                row.add_controller(drop)
            box.append(row)
            self._rows.append(row)
        # Like Music: a click selects, a double click (or Enter) plays.
        box.connect("row-activated", lambda b, r: self.player.play(self.server, tracks, tracks.index(r.track)) if hasattr(r, "track")
                    else (PRIVAT_UI.missing_play(self, r.line) if PRIVAT and hasattr(r, "line") else None))
        self._mark_playing()
        return box

    def _make_star(self, holder):
        """Michelle 12.11. (a769029b, „Klicke bei einem Titel auf den Stern ☆“ – it was only a picture): the row's star is a button –
        filled for a favourite, appearing on hover for the others, like the heart in Music on the Mac."""
        b = Gtk.Button(css_classes=["flat", "circular", "row-star"], valign=Gtk.Align.CENTER)
        b.set_child(Gtk.Image(icon_name="non-starred-symbolic"))
        b.connect("clicked", lambda *_a: getattr(holder, "track", None) is not None and self._toggle_favorite([holder.track]))
        motion = Gtk.EventControllerMotion()
        motion.connect("enter", lambda *_a: (setattr(holder, "hover", True), self._sync_star(holder)))
        motion.connect("leave", lambda *_a: (setattr(holder, "hover", False), self._sync_star(holder)))
        holder.add_controller(motion)
        return b

    def _sync_star(self, holder):
        star, t = getattr(holder, "star", None), getattr(holder, "track", None)
        if star is None:
            return
        fav = bool(t is not None and t.favorite)
        shown = t is not None and (fav or getattr(holder, "hover", False))
        # Opacity, not visibility – the row keeps its width when the star comes and goes.
        star.set_opacity(1 if shown else 0); star.set_can_target(shown)
        star.get_child().set_from_icon_name("starred-symbolic" if fav else "non-starred-symbolic")
        (star.add_css_class if fav else star.remove_css_class)("favorite")
        tip = _("Aus Lieblingstiteln entfernen") if fav else _("Zu Lieblingstiteln")
        star.set_tooltip_text(tip); star.update_property([Gtk.AccessibleProperty.LABEL], [tip])

    def _move_in_playlist(self, playlist, everything, entry_id, onto):
        moving = next((x for x in everything if getattr(x, "entry_id", None) == entry_id), None)
        if moving is None or moving is onto:
            return False
        to = everything.index(onto)
        run(lambda: self.server.move_in_playlist(playlist.id, moving, to),
            lambda _r: self.nav.replace([self.playlist_page(playlist.id, playlist.name)]), self.toast)
        return True

    def _missing_rows_public(self, playlist):
        """The public LiDio loads nothing from the net: missing titles grey at their place, the crossed-out cloud."""
        rows = []
        for line in playlist.missing:
            m = re.match(r"^(\d+) · ", line)
            text = re.sub(r"^\d+ · ", "", line)
            artist, _sep, title = text.partition(" – ")
            if not title:
                artist, title = "", text
            h = Gtk.Box(spacing=12, css_classes=["missing"])
            h.append(Cover(36, 4))
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
            col.append(label(title, "title")); col.append(label(artist, "dim caption")); h.append(col)
            places = Places(False, False); places.set_first(place_icon("lidio-computer-symbolic", False), False); h.append(places)
            row = Gtk.ListBoxRow(child=h, activatable=False); row.set_tooltip_text(_("Fehlt auf dem Server"))
            row.position = int(m.group(1)) if m else None
            rows.append(row)
        return rows

    def _row_menu(self, box, row, x, y, playlist):
        chosen = [r.track for r in box.get_selected_rows() if hasattr(r, "track")]
        if row.track not in chosen:
            box.unselect_all(); box.select_row(row); chosen = [row.track]
        p = next((q for q in self._playlists if q.id == playlist), None) if isinstance(playlist, str) else playlist
        ok, pt = row.compute_point(box, Graphene.Point().init(x, y))
        self.track_menu(box, pt.x if ok else x, pt.y if ok else y, chosen, p)

    def _refresh_rows(self):
        for r in list(getattr(self, "_rows", [])):
            if r.get_parent() is None:
                self._rows.remove(r); continue
            self._sync_star(r)

    def _offline_changed(self):
        for r in list(getattr(self, "_rows", [])):
            if r.get_parent() is None:
                continue
            r.where.update()
        for b in list(self._downloads):
            if b.get_root() is None:
                self._downloads.remove(b)
            else:
                b.update()

    def artists_page(self):
        """Card da6a91d1 / Michelle 11.11.: 7,709 artists – as a ListBox the page stood empty for 9 s and every row added laid out all
        of them again. Now like the title page a Gtk.ListView over a Gio.ListStore (only the rows on screen are built): at once a
        moving "Lädt …", the first 200 from "A" on from a small query, the whole list put in where it belongs when it is there."""
        modern = self.app._setting("modern", True)
        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        outer.lidio_top = True          # below the floating toolbar in the Modern look (see _page / _look_margins)
        head = Gtk.Box(margin_start=28, margin_end=28, margin_top=20, margin_bottom=8)
        head.append(Gtk.Label(label=_("Interpreten"), xalign=0, hexpand=True, css_classes=["large-title"]))
        outer.append(head)
        waiting = Gtk.Box(spacing=10, halign=Gtk.Align.START, margin_start=36, margin_top=4, margin_bottom=8)
        waiting.append(Gtk.Spinner(spinning=True)); waiting.append(Gtk.Label(label=_("Lädt Interpreten …"), css_classes=["dim"]))
        outer.append(waiting); outer.waiting = waiting
        store = Gio.ListStore(item_type=ArtistItem)

        server = self.server
        pictures = getattr(server, "kind", "") != "local"

        def setup(_f, item):
            # Michelle 12.11. (gap 25, like Android): a small round picture before each artist.
            row = Gtk.Box(spacing=12, margin_start=36, margin_end=28)
            row.cover = Cover(32, 16); row.append(row.cover)
            row.lab = Gtk.Label(xalign=0, hexpand=True); row.append(row.lab)
            item.set_child(row)

        def bind(_f, item):
            row, x = item.get_child(), item.get_item().x
            lab = row.lab
            if isinstance(x, str):
                row.cover.set_visible(False); row.cover.want = None
                lab.set_label(x); lab.set_css_classes(["dim", "caption"]); row.set_margin_top(10); row.set_margin_bottom(2)
                item.set_activatable(False)
            else:
                lab.set_label(x.name); lab.set_css_classes([]); row.set_margin_top(4); row.set_margin_bottom(4)
                row.cover.set_visible(True); row.cover.show(None)
                # Asked only for rows that stay a moment – flinging through 7,000 artists must not queue 7,000 pictures on the Pi.
                url = server.cover_url(getattr(x, "cover_id", None) or x.id, 80) if pictures else None
                row.cover.want = url
                if url:
                    GLib.timeout_add(180, lambda c=row.cover, u=url: (c.want == u and c.show(u), False)[1])
                item.set_activatable(True)

        factory = Gtk.SignalListItemFactory(); factory.connect("setup", setup); factory.connect("bind", bind)
        view = Gtk.ListView(model=Gtk.NoSelection(model=store), factory=factory, single_click_activate=True, css_classes=["navigation-sidebar"])

        def open_row(_v, pos):
            x = store.get_item(pos).x
            if not isinstance(x, str):
                self.push(self.artist_page(x.id))
        view.connect("activate", open_row)
        if modern:
            view.set_margin_bottom(96)
        # Michelle 12.11. (gap 24, like Android and Music): an A–Z index at the right edge – a click jumps to the letter.
        body = Gtk.Box(vexpand=True)
        scroller = follow_scroll(Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True, hexpand=True, child=view))
        body.append(scroller)
        index = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, valign=Gtk.Align.CENTER, margin_end=6, css_classes=["az-index"])

        def jump(letter):
            for i in range(store.get_n_items()):
                x = store.get_item(i).x
                # „#“ (digits, signs) stands at the end, like Music.
                if isinstance(x, str) and (x == "#" if letter == "#" else (x != "#" and x >= letter)):
                    # scroll_to only makes the row visible (at the bottom, coming from above) – first the place by its share of the
                    # list, so the letter stands at the top as the index promises; then made sure it is in view.
                    adj = scroller.get_vadjustment()
                    adj.set_value(adj.get_upper() * i / max(1, store.get_n_items()))
                    GLib.timeout_add(60, lambda i=i: (view.scroll_to(i, Gtk.ListScrollFlags.NONE, None), False)[1]); return
        for letter in [chr(c) for c in range(ord("A"), ord("Z") + 1)] + ["#"]:
            b = Gtk.Button(label=letter, css_classes=["flat", "az-letter"]); b.connect("clicked", lambda *_a, l=letter: jump(l))
            b.update_property([Gtk.AccessibleProperty.LABEL], [_("Zu {letter}", letter=letter)])
            index.append(b)
        body.append(index)
        outer.append(body)
        state = {"all": False, "items": [], "fav": self.can_favorite("artist") and bool(self.app._setting("interpreten-nur-favoriten", False)), "ids": None}

        def rows(items):
            state["items"] = items
            # Card cfbba4ad (like Android): „Nur Favoriten“ – only the artists with a ★.
            if state["fav"]:
                items = [a for a in items if a.id in (state["ids"] or ())]
            out = []
            for letter, group in alpha_sections(items, lambda a: a.name):
                out.append(letter); out.extend(group)
            return out

        def key(x):
            return ("L", x) if isinstance(x, str) else ("A", x.id)

        def merge(todo):
            """What the list shows stays where it is (it is a part of [todo] in the same order); the missing ones go in between – one
            splice per gap, so the 7,700 cost a few calls, not one each."""
            have = [key(store.get_item(i).x) for i in range(store.get_n_items())]
            wanted = {key(x) for x in todo}
            for i in reversed(range(len(have))):           # rarely gone from the whole list meanwhile
                if have[i] not in wanted:
                    store.remove(i); del have[i]
            pos, h, gap = 0, 0, []
            for x in todo:
                if h < len(have) and have[h] == key(x):
                    if gap:
                        store.splice(pos, 0, gap); pos += len(gap); gap = []
                    pos += 1; h += 1
                else:
                    gap.append(ArtistItem(x))
            if gap:
                store.splice(pos, 0, gap)

        def first(artists):
            if not state["all"]:
                merge(rows(artists))

        def whole(artists):
            state["all"] = True
            merge(rows(artists))
            waiting.set_visible(False)

        try:
            import inspect
            if "first" in inspect.signature(self.server.artists).parameters:
                run(lambda: self.server.artists(first=200), first, lambda _m: None)
        except (TypeError, ValueError):
            pass
        run(self.server.artists, whole, lambda m: (waiting.set_visible(False), self.toast(m)))
        if self.can_favorite("artist"):
            def known(ids):
                state["ids"] = ids
                if state["fav"] and state["items"]:
                    merge(rows(state["items"]))
            self.favorite_ids(known)

            def refilter(on):
                state["fav"] = on
                merge(rows(state["items"]))
            head.append(self._fav_filter("interpreten-nur-favoriten", refilter))
        return self._page(_("Interpreten"), outer)

    def artist_page(self, artist_id):
        """Michelle 11.11. (card da6a91d1): like Android and Music – the picture with the name, Wiedergabe/Zufall, the top titles,
        albums, singles & EPs, similar artists and the text about them (before: the name and an album grid). The albums come first,
        the rest (server.artist_extras) after; shelves run under the glass sidebar like on Start."""
        from .widgets import shelf
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        page = self._page(_("Interpret"), self._scroll(box, bleed=True))
        head, buttons, top, rest, net, similar, about = (Gtk.Box(orientation=Gtk.Orientation.VERTICAL) for _i in range(7))
        for b in (head, buttons, top, rest, net, similar, about):
            box.append(b)
        own = {"albums": None, "top": []}
        server = self.server
        # Michelle 12.11. (gap 18, like Android): until the albums are there, a moving "Lädt …" holds their place; if in the end
        # there is nothing at all (no albums, titles, text, nothing from the net), a line says so instead of an empty page.
        holding = Gtk.Box(spacing=10, margin_start=36, margin_top=24)
        holding.append(Gtk.Spinner(spinning=True)); holding.append(Gtk.Label(label=_("Lädt …"), css_classes=["dim"]))
        rest.append(holding)
        waiting = {"extras": hasattr(server, "artist_extras"), "net": bool(PRIVAT), "albums": True}

        def net_fill():
            """Gap 17: once the server's own extras are in – the source's picture and „Über …“ where the server had none."""
            info = own.get("net_info")
            if not info or waiting["extras"] or own.get("net_filled") or box.get_parent() is None:
                return
            own["net_filled"] = True
            if info.get("picture") and not own.get("picture"):
                pic = Gtk.Picture(content_fit=Gtk.ContentFit.COVER, can_shrink=True, height_request=260, css_classes=["artist-picture"],
                                  margin_start=28, margin_end=28, margin_top=16)
                from .covers import load
                load(info["picture"], lambda tex: pic.set_paintable(tex))
                head.prepend(pic)
            if info.get("about") and not own.get("about"):
                # Before the note "Nur für den privaten Gebrauch", which may stand there already.
                about.prepend(Gtk.Label(label=info["about"], xalign=0, wrap=True, css_classes=["dim"], margin_start=28, margin_end=28,
                                        margin_bottom=30, max_width_chars=90))
                about.prepend(Gtk.Label(label=_("Über {name}", name=page.get_title()), xalign=0, css_classes=["section-title"],
                                        margin_start=28, margin_top=18, margin_bottom=8))
                self.glass_inset(about)

        def settled(part):
            waiting[part] = False
            if part == "extras":
                net_fill()
            if any(waiting.values()) or box.get_parent() is None:
                return
            if not own["albums"] and not own["top"] and not any(b.get_first_child() for b in (net, similar, about)):
                rest.append(Gtk.Label(label=_("Zu diesem Interpreten gibt es hier noch nichts."), xalign=0, css_classes=["dim"],
                                      margin_start=28, margin_top=16))

        def heading(holder, text):
            holder.append(Gtk.Label(label=text, xalign=0, css_classes=["section-title"], margin_start=28, margin_top=18, margin_bottom=8))

        def show(r):
            artist, albums = r
            if holding.get_parent() is not None:
                rest.remove(holding)
            page.set_title(artist.name)
            name_row = Gtk.Box(spacing=12, margin_start=28, margin_end=28, margin_top=20, margin_bottom=8)
            name_row.append(Gtk.Label(label=artist.name, xalign=0, css_classes=["large-title"], wrap=True, hexpand=True))
            if getattr(server, "kind", "") != "local":
                # Michelle 12.11. (gaps 15/16, like Android): share the top titles as a list link, an own picture for the artist.
                menu = Gtk.MenuButton(icon_name="view-more-horizontal-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER,
                                      tooltip_text=_("Mehr"))
                menu.update_property([Gtk.AccessibleProperty.LABEL], [_("Mehr")])
                pop = Gtk.Popover(); col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
                share = Gtk.Button(label=_("Teilen (Link kopieren)"), css_classes=["flat"]); share.get_child().set_xalign(0)

                def share_top(*_a, name=artist.name):
                    pop.popdown()
                    top_titles = [t for t in own["top"] if t.title]
                    if not top_titles:
                        self.toast(_("Noch keine Titel zum Teilen.")); return
                    from .share import SharedList
                    account = self.account
                    run(lambda: SharedList(self.app.share_id(account, server), "", name, [(t.artist, t.title) for t in top_titles]).text(),
                        lambda text: (self.get_clipboard().set(text), self.toast(_("Link kopiert – z. B. in Signal einfügen."))), self.toast)
                share.connect("clicked", share_top); col.append(share)
                if hasattr(server, "set_cover"):
                    pick = Gtk.Button(label=_("Bild wählen …"), css_classes=["flat"]); pick.get_child().set_xalign(0)
                    target = type("Item", (), {"id": artist.id, "name": artist.name, "item_kind": "artist"})()
                    pick.connect("clicked", lambda *_a: (pop.popdown(), self.cover_dialog(target)))
                    col.append(pick)
                pop.set_child(col); menu.set_popover(pop)
                name_row.append(menu)
            head.append(name_row)
            full = [a for a in albums if not 1 <= a.track_count <= 3]
            singles = [a for a in albums if 1 <= a.track_count <= 3]
            for title, items in ((_("Alben"), full), (_("Singles & EPs"), singles)):
                if items:
                    heading(rest, title)
                    rest.append(shelf([self.album_tile(a) for a in items]))
            self.glass_inset(head); self.glass_inset(rest)
            own["albums"] = albums
            # Michelle 12.11. (like Android in LiDio privat): what the artist has in the net and the own server not.
            if PRIVAT:
                run(lambda: (lambda b: PRIVAT.artist_web(b, with_similar=True) if b else None)(PRIVAT.find_artist(artist.name)), from_net,
                    lambda _m: settled("net"))
            settled("albums")

        def from_net(answer):
            GLib.idle_add(lambda: (settled("net"), False)[1])
            if not answer:
                return
            from .importing import normal
            web_top, web_albums, web_singles, web_similar, web_info = answer
            own["net_info"] = web_info; net_fill()
            # Olaf 12.11. (like Android): no similar artists from the own server – the music source's, opening as its list.
            if web_similar and not own.get("similar"):
                heading(similar, _("Ähnliche Künstler:innen"))
                similar.append(shelf([PRIVAT_UI.web_tile(self, a) for a in web_similar[:12]]))
                self.glass_inset(similar)
            have = {normal(a.title) for a in own["albums"] or []}
            have_songs = {normal(t.title) for t in own["top"]}
            songs = [t for t in web_top if normal(t.title) not in have_songs]
            albums = [a for a in web_albums if normal(a.title) not in have]
            singles = [a for a in web_singles if normal(a.title) not in have]
            if songs:
                heading(net, _("Weitere Titel im Netz") if own["top"] else _("Top-Titel"))
                holder = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); net.append(holder)
                PRIVAT_UI.track_list(self, songs, holder, ahead=False, note=False)
            # Like Android: "Weitere …" only when the server has some of its own; else they are simply "Alben" / "Singles & EPs".
            mine = own["albums"] or []
            has_full = any(not 1 <= a.track_count <= 3 for a in mine); has_singles = any(1 <= a.track_count <= 3 for a in mine)
            for title, items in ((_("Weitere Alben im Netz") if has_full else _("Alben"), albums),
                                 (_("Weitere Singles & EPs im Netz") if has_singles else _("Singles & EPs"), singles)):
                if items:
                    heading(net, title)
                    net.append(shelf([PRIVAT_UI.web_tile(self, a) for a in items]))
            if songs or albums or singles:
                about.append(PRIVAT_UI.private_note())
            self.glass_inset(net)

        def extras(x):
            own["picture"], own["about"] = bool(x.get("picture")), bool(x.get("about"))
            if x.get("picture"):
                pic = Gtk.Picture(content_fit=Gtk.ContentFit.COVER, can_shrink=True, height_request=260, css_classes=["artist-picture"],
                                  margin_start=28, margin_end=28, margin_top=16)
                from .covers import load
                load(x["picture"], lambda tex: pic.set_paintable(tex))
                head.prepend(pic)
            if x.get("top"):
                own["top"] = x["top"]
                buttons.append(self._wrap(self._play_buttons(x["top"], self._fav_button("artist", artist_id))))
                heading(top, _("Top-Titel"))
                top.append(self.track_list(x["top"], show_art=True))
            if x.get("similar"):
                own["similar"] = x["similar"]
                heading(similar, _("Ähnliche Künstler:innen"))
                similar.append(shelf([self._artist_tile(a) for a in x["similar"]]))
            if x.get("about"):
                heading(about, _("Über {name}", name=page.get_title()))
                about.append(Gtk.Label(label=x["about"], xalign=0, wrap=True, css_classes=["dim"], margin_start=28, margin_end=28,
                                       margin_bottom=30, max_width_chars=90))
            for b in (head, buttons, top, similar, about):
                self.glass_inset(b)

        from .credits import artist_with_shared
        run(lambda: artist_with_shared(server, artist_id), show,
            lambda m: (holding.get_parent() is not None and rest.remove(holding), self.toast(m)))
        if hasattr(server, "artist_extras"):
            run(lambda: server.artist_extras(artist_id), lambda x: (extras(x), settled("extras")), lambda _m: settled("extras"))
        return page

    def _artist_tile(self, artist):
        """A round picture with the name under it (similar artists), a click opens their page."""
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6, width_request=140)
        c = Cover(140, 70)
        c.placeholder.set_from_icon_name("avatar-default-symbolic")      # a person, like Music – not a note
        c.show(self.server.cover_url(artist.cover_id, 300) if artist.cover_id else None)
        box.append(c)
        box.append(label(artist.name, "title", xalign=0.5))
        click = Gtk.GestureClick(); click.connect("released", lambda *_a: self.push(self.artist_page(artist.id)))
        box.add_controller(click); box.set_cursor(Gdk.Cursor.new_from_name("pointer"))
        box.update_property([Gtk.AccessibleProperty.LABEL], [artist.name])
        return box

    def tracks_page(self, title, load, empty=None):
        """empty: (icon, heading, text) for a page without titles – Michelle 11.11. (card 77d30692): „Lieblingstitel“ showed only
        „Wiedergabe“ and „Zufall“ that could play nothing; like „Geladen“ it says what belongs here and how it gets there."""
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        box.append(Gtk.Label(label=title, xalign=0, css_classes=["large-title"], margin_start=28, margin_top=20, margin_bottom=8))

        def show(tracks):
            if not tracks and empty:
                icon, heading, text = empty
                box.append(Adw.StatusPage(icon_name=icon, title=heading, description=GLib.markup_escape_text(text)))
                return
            box.append(self._wrap(self._play_buttons(tracks)))
            box.append(self.track_list(tracks, show_art=True))
        run(load, show, self.toast)
        return self._page(title, self._scroll(box))

    def all_tracks_page(self):
        """Card da6a91d1: all titles. Michelle 11.11.: as a ListBox each loaded row stayed built – 118 MB per 1 000 rows, 4.4 GB for
        37 322, the MacBook would fall over. A Gtk.ListView builds only the rows on screen and reuses them while scrolling (like
        NSTableView); the titles themselves are kept in a Gio.ListStore, 500 more whenever the end comes near. Covers load only
        for the rows on screen."""
        modern = self.app._setting("modern", True)
        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        outer.lidio_top = True          # below the floating toolbar in the Modern look (see _page / _look_margins)
        outer.append(Gtk.Label(label=_("Titel"), xalign=0, css_classes=["large-title"], margin_start=28, margin_top=20, margin_bottom=8))
        head = Gtk.Box(margin_start=28); outer.append(head)
        store = Gio.ListStore(item_type=TrackItem)
        tracks = []
        server = self.server
        state = {"offset": 0, "busy": False, "done": False, "start": 0}

        def setup(_f, item):
            h = Gtk.Box(spacing=12, margin_start=28, margin_end=28, margin_top=4, margin_bottom=4)
            c = Cover(36, 4); h.append(c)
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
            title = label("", "title"); col.append(title)
            sub = Gtk.Box(spacing=6); slot = Gtk.Box(valign=Gtk.Align.CENTER); sub.append(slot)
            artist = label("", "dim caption"); sub.append(artist); col.append(sub); h.append(col)
            h.parts = (c, title, slot, artist)
            # What _refresh_rows/_offline_changed expect of a row: a favourite star (shown beside the title) and the places.
            h.track = None; h.star = self._make_star(h); h.append(h.star)
            right = Gtk.GestureClick(button=3)
            right.connect("pressed", lambda g, n, x, y, h=h: self.track_menu(h, x, y, [h.track], None) if getattr(h, "track", None) else None)
            h.add_controller(right)
            item.set_child(h)

        def bind(_f, item):
            h = item.get_child(); t = item.get_item().track; h.track = t
            c, title, slot, artist = h.parts
            letter = getattr(item.get_item(), "letter", None)
            # Michelle 12.11. (gap 24, like Android's sectionRows): a heading per letter between the titles.
            for w_ in (c, slot.get_parent()):
                w_.set_visible(letter is None)
            item.set_activatable(letter is None)
            if letter is not None:
                rows = getattr(self, "_rows", None)
                if rows is not None and h in rows:
                    rows.remove(h)          # a heading is no title for the star and the playing mark
                title.set_label(letter); title.set_css_classes(["dim", "caption"]); self._sync_star(h)
                h.remove_css_class("playing"); h.set_margin_top(10); h.set_margin_bottom(2)
                return
            title.set_css_classes(["title"]); h.set_margin_top(4); h.set_margin_bottom(4)
            c.show(server.cover_url(t.cover_id, 80) if t.cover_id else None)
            title.set_label(t.title); artist.set_label(t.artist + (f" · {t.album}" if t.album else ""))
            while (x := slot.get_first_child()) is not None:
                slot.remove(x)
            w = Where(self.app.offline, t, lambda: server, net=None if PRIVAT else "absent"); w.add_css_class("compact"); slot.append(w)
            h.where = w; self._sync_star(h)
            # The playing title in red like the other lists – the bound rows join the ones _mark_playing looks after.
            cur = self.player.current
            (h.add_css_class if cur and cur.id == t.id else h.remove_css_class)("playing")
            rows = getattr(self, "_rows", None)
            if rows is not None and h not in rows:
                rows.append(h)

        factory = Gtk.SignalListItemFactory(); factory.connect("setup", setup); factory.connect("bind", bind)
        view = Gtk.ListView(model=Gtk.NoSelection(model=store), factory=factory, single_click_activate=False, css_classes=["tracklist"])
        view.connect("activate", lambda v, pos: store.get_item(pos).track is not None and
                     self.player.play(server, tracks, tracks.index(store.get_item(pos).track)))
        self._rows = getattr(self, "_rows", [])
        scroll = Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True, hexpand=True, child=view)
        if modern:
            view.set_margin_bottom(96)
        body = Gtk.Box(vexpand=True); body.append(scroll); outer.append(body)

        def items_for(page, letter):
            """The rows of a page, a heading wherever a new letter starts (forwards only, like Android's sectionRows)."""
            local = getattr(server, "kind", "") == "local"
            order = SECTION_ORDER[1:] + ["#"] if local else SECTION_ORDER
            out = []
            for t in page:
                l = alpha_section(t.title) if local else server_section(getattr(t, "sort_name", None) or t.title)
                if letter is None or (l != letter and order.index(l) > order.index(letter)):
                    hi = TrackItem(None); hi.letter = l; out.append(hi); letter = l
                out.append(TrackItem(t))
            return out, letter

        if hasattr(server, "place_of"):
            # Michelle 12.11. (gap 24, like Android): an A–Z index – one counting question finds where the letter starts; the list
            # is loaded from there (and further up when one scrolls back).
            index = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, valign=Gtk.Align.CENTER, margin_end=6, css_classes=["az-index"])

            def jump(letter):
                def landed(n):
                    tracks.clear(); store.remove_all()
                    state.update(offset=n, start=n, done=False, busy=False, letter=None, last=0)
                    scroll.get_vadjustment().set_value(0)
                    more()
                run(lambda: server.place_of("Audio", letter), landed, self.toast)
            for letter in ["#"] + [chr(c) for c in range(ord("A"), ord("Z") + 1)]:
                b = Gtk.Button(label=letter, css_classes=["flat", "az-letter"]); b.connect("clicked", lambda *_a, l=letter: jump(l))
                b.update_property([Gtk.AccessibleProperty.LABEL], [_("Zu {letter}", letter=letter)])
                index.append(b)
            body.append(index)

        def earlier(page):
            """Scrolled back to the top after a jump: the page before goes in above, the view stays where it was."""
            state["busy"] = False
            if not page:
                state["start"] = 0; return
            state["start"] -= len(page)
            items, last = items_for(page, None)
            first = store.get_item(0) if store.get_n_items() else None
            if first is not None and getattr(first, "letter", None) == last:
                store.remove(0)          # the same letter goes on – no second heading
            adj = scroll.get_vadjustment(); before = adj.get_upper()
            tracks[0:0] = page
            store.splice(0, 0, items)
            GLib.idle_add(lambda: (adj.set_value(adj.get_value() + adj.get_upper() - before), False)[1])

        def show(page):
            state["busy"] = False
            if self.server is not server:
                return
            if not tracks and page:
                head.append(self._play_buttons(page))
            tracks.extend(page)
            # The local folders sort like Alpha.kt; a server in its own order – a heading only forwards (Android's serverSection).
            items, state["letter"] = items_for(page, state.get("letter"))
            store.splice(store.get_n_items(), 0, items)
            state["offset"] += len(page); state["done"] = len(page) < PAGE

        def near_end():
            # Michelle 11.11.: before the first layout the height is 0 – „end in sight“ was true and all 75 parts were asked one after
            # the other until Olaf's Emby on the Pi gave up. Only a real scroll near the end counts now.
            adj = scroll.get_vadjustment()
            return adj.get_upper() > adj.get_page_size() > 0 and adj.get_value() + adj.get_page_size() >= adj.get_upper() - 1500

        import time

        def more(*_a):
            # One question at a time, 200 titles, at most one a second – the server is a small Pi.
            if state["busy"] or state["done"] or time.monotonic() - state.get("last", 0) < 1.0:
                return
            state["busy"] = True; state["last"] = time.monotonic()
            off = state["offset"]
            run(lambda: server.tracks(PAGE, off), show, lambda e: (state.update(busy=False), self.toast(e)))
        PAGE = 200
        def near_top():
            adj = scroll.get_vadjustment()
            return state["start"] > 0 and adj.get_upper() > adj.get_page_size() > 0 and adj.get_value() < 400

        def less():
            if state["busy"] or time.monotonic() - state.get("last", 0) < 1.0:
                return
            state["busy"] = True; state["last"] = time.monotonic()
            begin = max(0, state["start"] - PAGE); size = state["start"] - begin
            run(lambda: server.tracks(size, begin), earlier, lambda e: (state.update(busy=False), self.toast(e)))
        scroll.get_vadjustment().connect("value-changed", lambda *_a: more() if near_end() else (less() if near_top() else None))
        more()
        return self._page(_("Titel"), outer)

    def _wrap(self, w):
        b = Gtk.Box(margin_start=28, margin_bottom=14); b.append(w); return b

    def playlist_page(self, playlist_id, name):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        page = self._page(name, self._scroll(box))

        def show(r):
            p, tracks = r
            self._brennbar = (tracks, p.name, None, p)               # card 7a5f8454: „Ablage → Auf CD brennen …“
            head = Gtk.Box(spacing=28, margin_start=36, margin_end=36, margin_top=30, margin_bottom=10)
            cover = Cover(220, 10); cover.show("mixtape:" + p.name if getattr(p, "mixtape", False) and not getattr(p, "own_cover", False) else
                                                self.server.cover_url(p.cover_id, 500) if p.cover_id else
                                                (self.server.cover_url(tracks[0].cover_id, 500) if tracks and tracks[0].cover_id else None))
            head.append(cover)
            info = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, valign=Gtk.Align.END, hexpand=True)
            info.append(label(p.name, "album-title", wrap=True, lines=2))
            if getattr(p, "mixtape", False):
                # Card c9b15c67: a Mixtape shows the cassette under its name.
                mt = Gtk.Box(spacing=4); mt.append(Gtk.Image.new_from_icon_name("lidio-cassette-symbolic")); mt.append(label(_("Mixtape"), "dim"))
                info.append(mt)
            info.append(label(summary(len(tracks), sum(t.duration for t in tracks)), "dim"))
            # Card c3186684 (Olaf 12.11.: „wenn eine playlist geteilt ist, sollte man es sehen können“): with whom, asked once per opening.
            shared = Gtk.Box(spacing=6, visible=False); shared.append(Gtk.Image.new_from_icon_name("system-users-symbolic"))
            shared_text = label("", "dim"); shared.append(shared_text); info.append(shared)
            if hasattr(self.server, "sharing") and getattr(self.server, "kind", "") != "local":
                def told(s, shared=shared, shared_text=shared_text):
                    line = shared_line(s)
                    from . import shared_seen
                    shared_seen.put((self.account or {}).get("id", ""), p.id, line)
                    self._mark_shared(self._side_row_for(p.id), line)
                    if line:
                        shared_text.set_label(line); shared.set_visible(True)
                run(lambda: self.server.sharing(p.id), told, lambda _m: None)
            extra = self.playlist_menu(p, tracks)
            star = self._fav_button("playlist", p.id)
            if star is not None:
                both = Gtk.Box(spacing=12); both.append(star)
                if extra is not None:
                    both.append(extra)
                extra = both
            info.append(self._play_buttons(tracks, extra))
            head.append(info)
            box.append(head)
            # Card eea4ee65: "Musik hinzufügen" right in the playlist (also an empty Mixtape), like Music.
            if hasattr(self.server, "add_to_playlist"):
                add = Gtk.Button(css_classes=["flat", "add-music"], halign=Gtk.Align.START, margin_start=28)
                ab = Gtk.Box(spacing=10)
                ab.append(Gtk.Image.new_from_icon_name("lidio-cassette-add-symbolic" if getattr(p, "mixtape", False) else "list-add-symbolic"))
                ab.append(Gtk.Label(label=_("Musik hinzufügen"))); add.set_child(ab)
                add.connect("clicked", lambda *_a: self.add_music_dialog(p))
                box.append(add)
            # Card dd6a3d1c: a cassette playlist shows side A and B instead of the plain list
            from .kassetteui import kassette_von, ansicht as kassetten_ansicht
            k = kassette_von(self, p)
            if k:
                box.append(kassetten_ansicht(self, p, tracks, k, lambda: self._reload_playlist_page(p)))
                box.append(Gtk.Box(height_request=30))
                return
            lst = self.track_list(tracks, show_art=True, playlist=p)
            if p.missing:
                # Card f436a1f7: like Android – what the server lacks stands greyed at its place in the list (cover and length
                # from the net in LiDio privat, with the cloud to load it), above it how many and "Alle laden".
                if PRIVAT:
                    box.append(PRIVAT_UI.missing_tools(self, p, None))
                    rows = PRIVAT_UI.missing_rows(self, p, tracks)
                else:
                    box.append(label(_("{count} Titel fehlen auf dem Server – Server grau", count=len(p.missing)), "dim"))
                    box.get_last_child().set_margin_start(28)
                    rows = self._missing_rows_public(p)
                for r in sorted((r for r in rows if r.position), key=lambda r: r.position):
                    lst.insert(r, r.position - 1)
                for r in rows:
                    if not r.position:
                        lst.append(r)
            box.append(lst)
            box.append(Gtk.Box(height_request=30))
        run(lambda: self.server.playlist(playlist_id), show, self.toast)
        return page

    # ---------- search ----------
    def _search_changed(self, entry):
        # Card bc1257a8 (Olaf: the search is slow while typing): a full search after a pause of 600 ms (was 350 – each letter
        # of a slower typist started one), or at once with Enter.
        q = entry.get_text().strip()
        if getattr(self, "_search_timer", None):
            GLib.source_remove(self._search_timer)
        if not q and self.search.has_focus():
            self._searched = None; self._recent_searches()
        self._search_timer = GLib.timeout_add(600, lambda: (setattr(self, "_search_timer", None), self._search_now(q), False)[-1]) if len(q) >= 2 else None

    def _open_link(self, q):
        """Michelle 12.11. (gap 32, like Android): a link pasted into the search field opens what it points to – a Deezer or
        Spotify playlist (compared with the server), in LiDio privat a YouTube (Music) list, album or title. True when it was one."""
        from .importing import parse_link, RemoteList
        link = parse_link(q)
        if link:
            self.push(self.remote_page(RemoteList(link[0], link[1], ""))); return True
        if PRIVAT and re.search(r"(youtube\.com|youtu\.be)/", q):
            m = re.search(r"/browse/(MPRE[\w-]+)", q)
            if m:
                self.push(PRIVAT_UI.web_list_page(self, PRIVAT.WebItem(m.group(1), "", "", None, "album"))); return True
            m = re.search(r"[?&]list=([\w-]+)", q)
            if m:
                lid = m.group(1)
                self.push(PRIVAT_UI.web_list_page(self, PRIVAT.WebItem(lid if lid.startswith(("PL", "OLAK", "RD", "VL")) else lid, "", "", None,
                                                                                "album" if lid.startswith("OLAK") else "playlist")))
                return True
            m = re.search(r"(?:v=|youtu\.be/)([\w-]{11})", q)
            if m:
                PRIVAT_UI.play_web(self, [PRIVAT.web_track("https://music.youtube.com/watch?v=" + m.group(1), _("Aus dem Link"), "")])
                return True
        return False

    def _search_now(self, q):
        if getattr(self, "_search_timer", None):
            GLib.source_remove(self._search_timer); self._search_timer = None
        if q.startswith(("http://", "https://", "spotify:")) and self._open_link(q):
            self.search.set_text(""); return
        showing = getattr(self, "_search_pg", None) is not None and self.nav.get_visible_page() is self._search_pg
        if len(q) >= 2 and (q != getattr(self, "_searched", None) or not showing):
            self._searched = q
            self._search(q)

    def _keep_search(self, q):
        """Like Android: what was searched for and then played (or sent with Enter) – last on top, ten at most."""
        if len(q or "") < 3:
            return
        # Michelle 12.11. (059d9e4a, like Android): the beginnings of the new term go too („solarpu“ before „solarpunk“).
        recent = [x for x in self.app._setting("zuletzt-gesucht", []) if x.casefold() != q.casefold() and not q.casefold().startswith(x.casefold())]
        self.app._set("zuletzt-gesucht", ([q] + recent)[:10])

    def _recent_searches(self):
        recent = self.app._setting("zuletzt-gesucht", [])
        # Michelle 12.11. (gap 34, like Android): below them „Kategorien entdecken“ – the genres known already (no question to the
        # server for it).
        from .more import GenresKept
        kept = (GenresKept.read(self.server)[0] or []) if self.server else []
        if not recent and not kept:
            return
        box = self._search_page()
        if not recent:
            self._genre_shelf(box, kept); return
        head = Gtk.Box(spacing=12, margin_start=28, margin_end=28, margin_top=20, margin_bottom=6)
        head.append(Gtk.Label(label=_("Zuletzt gesucht"), xalign=0, hexpand=True, css_classes=["section-title"]))
        clear = Gtk.Button(label=_("Löschen"), css_classes=["flat", "red-text"])

        def wipe(*_a):
            self.app._set("zuletzt-gesucht", [])
            while (c := box.get_first_child()) is not None:
                box.remove(c)
            self._recent_searches()
        clear.connect("clicked", wipe); head.append(clear); box.append(head)
        lst = Gtk.ListBox(css_classes=["tracklist"], margin_start=28, margin_end=28)
        for q in recent:
            row = Gtk.ListBoxRow(); row.query = q
            h = Gtk.Box(spacing=10); h.append(Gtk.Image.new_from_icon_name("system-search-symbolic")); h.append(label(q, "title"))
            row.set_child(h); lst.append(row)
        lst.connect("row-activated", lambda l, r: (self.search.set_text(r.query), self._keep_search(r.query), self._search_now(r.query)))
        box.append(lst)
        if kept:
            self._genre_shelf(box, kept)

    def _genre_shelf(self, box, genres):
        box.append(Gtk.Label(label=_("Kategorien entdecken"), xalign=0, css_classes=["section-title"], margin_start=28, margin_top=20, margin_bottom=8))
        grid = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, max_children_per_line=6, min_children_per_line=2,
                           column_spacing=12, row_spacing=12, margin_start=28, margin_end=28, margin_bottom=28, valign=Gtk.Align.START)
        for i, g in enumerate(genres[:12]):
            tile = Gtk.Box(width_request=160, height_request=80, css_classes=["genre-tile"])
            prov = Gtk.CssProvider(); prov.load_from_string(f"* {{ background: {self.GENRE_COLORS[i % len(self.GENRE_COLORS)]}; }}")
            tile.get_style_context().add_provider(prov, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION)
            tile.append(Gtk.Label(label=self.genre_name(g.name), xalign=0, valign=Gtk.Align.END, vexpand=True, wrap=True, css_classes=["genre-title"],
                                  margin_start=12, margin_bottom=8))
            click = Gtk.GestureClick(); click.connect("released", lambda *_a, g=g: self.push(self.genre_page(g)))
            tile.add_controller(click); tile.set_cursor(Gdk.Cursor.new_from_name("pointer"))
            grid.append(tile)
        box.append(grid)

    def _search_page(self):
        """The one search page – filled anew for each search instead of replacing the whole page (card bc1257a8)."""
        page = getattr(self, "_search_pg", None)
        if page is None or page.get_parent() is None or self.nav.get_visible_page() is not page:
            self._search_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
            page = self._search_pg = self._page(_("Suchen"), self._scroll(self._search_box))
            self.sidebar.unselect_all()
            self.nav.replace([page])
        box = self._search_box
        while (c := box.get_first_child()) is not None:
            box.remove(c)
        return box

    def _search(self, q):
        if not self.server:
            return
        # Card bc1257a8: an answer that comes after a newer search started is thrown away.
        self._search_token = token = getattr(self, "_search_token", 0) + 1
        box = self._search_page()
        box.append(Gtk.Label(label=_("Suchergebnisse für „{q}“", q=q), xalign=0, css_classes=["large-title"], margin_start=28, margin_top=20, margin_bottom=8))
        if PRIVAT:
            box.append(PRIVAT_UI.scope_bar(self, q))
            if self.search_scope == "net":
                PRIVAT_UI.search_page(self, q, box)
                return
        wait = Gtk.Spinner(spinning=True, halign=Gtk.Align.START, margin_start=28, margin_top=10); box.append(wait)

        def show(r):
            if token != self._search_token:
                return
            box.remove(wait)
            top = getattr(r, "top", None)
            if top is not None:
                # Like Apple Music: „Top-Treffer“ – the artist the search means, one click to the artist's page.
                box.append(Gtk.Label(label=_("Top-Treffer"), xalign=0, css_classes=["section-title"], margin_start=28, margin_top=6, margin_bottom=6))
                hit = Gtk.Button(css_classes=["flat"], halign=Gtk.Align.START, margin_start=22)
                row = Gtk.Box(spacing=14); c = Cover(64, 32); c.show(self.server.cover_url(top.cover_id or top.id, 160)); row.append(c)
                col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, valign=Gtk.Align.CENTER)
                col.append(label(top.name, "title")); col.append(label(_("Interpret"), "dim caption")); row.append(col)
                hit.set_child(row); hit.connect("clicked", lambda w, a=top: self.push(self.artist_page(a.id))); box.append(hit)
            nothing = []        # the „nothing found“ line – it goes when audio books or podcasts are found
            if not (r.artists or r.albums or r.tracks or r.playlists):
                # Michelle 11.11.: a magnifier like the other empty pages (Music too); a folder is not „dein Server“.
                where = (_("In deinen Ordnern nichts zu „{q}“.", q=q) if getattr(self.server, "kind", "") == "local"
                         else _("Auf deinem Server nichts zu „{q}“.", q=q))
                if PRIVAT:
                    # Michelle 12.11. (gap 28/29): with the internet's hits below, the big status page was squeezed to a cut-off
                    # magnifier – one quiet line instead, like Music above its other sections.
                    nothing.append(Gtk.Label(label=where, xalign=0, wrap=True, css_classes=["dim"], margin_start=28, margin_end=28, margin_top=6, margin_bottom=10))
                else:
                    nothing.append(Adw.StatusPage(icon_name="system-search-symbolic", title=_("Keine Treffer"), description=GLib.markup_escape_text(where)))
                box.append(nothing[0])
            # Michelle 11.11. (card bc1257a8): in Music the artists come first, round, then albums, then titles.
            from .widgets import shelf
            if r.artists:
                box.append(Gtk.Label(label=_("Interpreten"), xalign=0, css_classes=["section-title"], margin_start=28, margin_top=10, margin_bottom=6))
                box.append(shelf([self._artist_tile(a) for a in r.artists[:12]]))
            if r.albums:
                box.append(Gtk.Label(label=_("Alben"), xalign=0, css_classes=["section-title"], margin_start=28, margin_top=18, margin_bottom=6))
                box.append(shelf([self.album_tile(a) for a in r.albums]))
            if r.tracks:
                head = Gtk.Box(margin_start=28, margin_end=28, margin_top=18, margin_bottom=6)
                head.append(Gtk.Label(label=_("Titel"), xalign=0, hexpand=True, css_classes=["section-title"]))
                holder = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
                holder.append(self.track_list(r.tracks[:12], show_art=True))
                if len(r.tracks) > 12:
                    # Michelle 12.11. (gap 28, like Android): „Alle anzeigen“ – the whole list of hits.
                    every = Gtk.Button(label=_("Alle anzeigen"), css_classes=["flat", "red-text"])

                    def show_all(b, holder=holder, tracks=r.tracks):
                        b.set_visible(False)
                        holder.remove(holder.get_first_child()); holder.append(self.track_list(tracks, show_art=True))
                    every.connect("clicked", show_all); head.append(every)
                box.append(head); box.append(holder)
            # Card af556d77 (like Android): the own stations by name – on this computer only; what one searches for in the music
            # goes to the station directory only on a click on „… im Senderverzeichnis suchen“.
            if len(q) >= 3 and "://" not in q:
                from . import radio as R
                box.append(Gtk.Label(label=_("Radiosender"), xalign=0, css_classes=["section-title"], margin_start=28, margin_top=18, margin_bottom=6))
                own = self._radio().own_matching(q)[:3]
                if own:
                    box.append(self._station_list(own))
                more = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=6 if own else 0, selection_mode=Gtk.SelectionMode.NONE)
                ask = Adw.ActionRow(title=GLib.markup_escape_text(_("„{asked}“ im Senderverzeichnis suchen", asked=q)), activatable=True)
                ask.add_prefix(Gtk.Image(icon_name="lidio-radio-symbolic")); ask.add_suffix(Gtk.Image(icon_name="go-next-symbolic"))
                ask.connect("activated", lambda _r: self.push(self._radio_list_page("„" + q + "“", R.q_name(q))))
                more.append(ask); box.append(more)
            # Michelle 26.11. (like Android): audio books and podcasts have a section of their own – they are kept out of the music.
            if hasattr(self.server, "search_spoken"):
                spokenbox = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(spokenbox)
                server = self.server

                def spoken_show(hits):
                    if token != self._search_token or spokenbox.get_parent() is None or not hits:
                        return
                    for n in nothing:
                        if n.get_parent() is box:
                            box.remove(n)
                    spokenbox.append(Gtk.Label(label=_("Hörbücher und Podcasts"), xalign=0, css_classes=["section-title"], margin_start=28, margin_top=18, margin_bottom=6))
                    lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
                    for h in hits[:6]:
                        row = Adw.ActionRow(title=GLib.markup_escape_text(h.title), activatable=True,
                                            subtitle=GLib.markup_escape_text(" · ".join(x for x in (_("Hörbuch") if h.kind == "books" else _("Podcast"), h.author) if x)))
                        c = Cover(48, 6); c.show(server.cover_url(h.cover_id, 96) if h.cover_id else None); row.add_prefix(c)
                        row.connect("activated", lambda _r, h=h: self.push(self.show_spoken(h.id, h.title, h.kind)))
                        lst.append(row)
                    spokenbox.append(lst)
                run(lambda: server.search_spoken(q), spoken_show, lambda _m: None)
            if PRIVAT and getattr(self.server, "kind", "") != "local":
                # Gap 29 (like Android's one list): below the own hits what the net has and the server not – one click plays,
                # ↓ loads it; „Alle anzeigen“ leads to „Im Netz“.
                netbox = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(netbox)
                own = r

                def net_part():
                    from .importing import normal
                    tracks = PRIVAT.search("music", q)
                    have = {(normal(t.title), normal(t.artist)) for t in own.tracks}
                    tracks = [t for t in tracks if (normal(t.title), normal(t.artist)) not in have]
                    try:
                        albums = PRIVAT.album_search(q, 8)
                    except Exception:      # noqa: BLE001
                        albums = []
                    have_albums = {normal(a.title) for a in own.albums}
                    return tracks, [a for a in albums if normal(a.title) not in have_albums]

                def net_show(res):
                    if token != self._search_token or netbox.get_parent() is None:
                        return
                    tracks, albums = res
                    if not tracks and not albums:
                        return
                    nh = Gtk.Box(margin_start=28, margin_end=28, margin_top=22, margin_bottom=6)
                    nh.append(Gtk.Label(label=_("Im Netz"), xalign=0, hexpand=True, css_classes=["section-title"]))
                    more_btn = Gtk.Button(label=_("Alle anzeigen"), css_classes=["flat", "red-text"])
                    more_btn.connect("clicked", lambda *_a: (setattr(self, "search_scope", "net"), self._search(q)))
                    nh.append(more_btn); netbox.append(nh)
                    if albums:
                        netbox.append(shelf([PRIVAT_UI.web_tile(self, a) for a in albums]))
                    holder = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); netbox.append(holder)
                    PRIVAT_UI.track_list(self, tracks[:6], holder, ahead=False)
                run(net_part, net_show, lambda _m: None)
            if r.playlists:
                box.append(Gtk.Label(label=_("Playlists"), xalign=0, css_classes=["section-title"], margin_start=28, margin_top=18, margin_bottom=6))
                for p in r.playlists[:12]:
                    b = Gtk.Button(label=p.name, css_classes=["flat"], halign=Gtk.Align.START, margin_start=22)
                    b.connect("clicked", lambda w, p=p: self.push(self.playlist_page(p.id, p.name)))
                    box.append(b)
            box.append(Gtk.Box(height_request=30))
        run(lambda: self.server.search(q), show, self.toast)

    # ---------- queue & lyrics panel ----------
    def _queue_panel(self):
        self.panel_stack = Gtk.Stack()
        q = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        # Like the Android queue (QueueCapsule) and Music on the Mac: "Als Nächstes · Verlauf" on top, then shuffle, repeat and
        # Autoplay – in narrow windows the capsule leaves shuffle and repeat out, here they always are.
        # Two rows, so the panel keeps its width (one row was wider than the sidebar and pushed the window's content out).
        head = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6, margin_start=10, margin_end=10, margin_top=10)
        top = Gtk.Box(spacing=6, halign=Gtk.Align.CENTER)
        self.queue_mode = Gtk.Box(css_classes=["linked"], hexpand=True, homogeneous=True)
        self.next_tab = Gtk.ToggleButton(label=_("Als Nächstes"), active=True)
        self.history_tab = Gtk.ToggleButton(label=_("Verlauf"), group=self.next_tab)
        for b in (self.next_tab, self.history_tab):
            self.queue_mode.append(b)
        self.next_tab.connect("toggled", lambda *_: self._fill_queue())
        head.append(self.queue_mode)
        self.q_shuffle_btn = self._button("media-playlist-shuffle-symbolic", _("Zufall"), lambda *_: self.player.toggle_shuffle(), toggle=True)
        self.q_repeat_btn = self._button("media-playlist-repeat-symbolic", _("Wiederholen"), lambda *_: self.player.cycle_repeat(), toggle=True)
        self.autoplay_btn = Gtk.ToggleButton(icon_name="media-playlist-consecutive-symbolic", tooltip_text=_("Autoplay – danach ähnliche Musik"),
                                             active=self.app._setting("autoplay", True), css_classes=["flat"])
        self.autoplay_btn.update_property([Gtk.AccessibleProperty.LABEL], [_("Autoplay")])
        self.autoplay_btn.connect("toggled", lambda b: (setattr(self.player, "autoplay", b.get_active()),
                                                        self.app._setting("autoplay", True) != b.get_active() and self.app._set("autoplay", b.get_active())))
        for b in (self.q_shuffle_btn, self.q_repeat_btn, self.autoplay_btn):
            top.append(b)
        head.append(top)
        q.append(head)
        self.queue_list = Gtk.ListBox(css_classes=["tracklist"], selection_mode=Gtk.SelectionMode.NONE)
        self.queue_list.connect("row-activated", lambda l, r: (self.player.jump(self.player.order[r.position]) if hasattr(r, "position") else
                                                                (self._play_saved(r.saved) if hasattr(r, "saved") else None)))
        s = Gtk.ScrolledWindow(vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER); s.set_child(self.queue_list)
        q.append(s)
        self.panel_stack.add_named(q, "queue")
        self.lyrics_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10, margin_start=16, margin_end=16, margin_top=16)
        ls = Gtk.ScrolledWindow(vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER); ls.set_child(self.lyrics_box)
        self.lyrics_scroll = ls
        self.panel_stack.add_named(ls, "lyrics")
        return self.panel_stack

    def _toggle_queue(self, btn):
        if btn.get_active():
            self._syncing = True; self.lyrics_btn.set_active(False); self._syncing = False
            self.panel_stack.set_visible_child_name("queue"); self._fill_queue()
        self.inner.set_show_sidebar(btn.get_active() or self.lyrics_btn.get_active())

    def _toggle_lyrics(self, btn):
        if btn.get_active():
            self._syncing = True; self.queue_btn.set_active(False); self._syncing = False
            self.panel_stack.set_visible_child_name("lyrics"); self.app.load_lyrics()
        self.inner.set_show_sidebar(btn.get_active() or self.queue_btn.get_active())

    def _play_saved(self, t):
        from . import history
        source = history.Mixed(self.server, PRIVAT.WEB) if PRIVAT else self.server
        self.player.play(source, [t])

    def _fill_queue(self):
        while (r := self.queue_list.get_row_at_index(0)) is not None:
            self.queue_list.remove(r)
        if getattr(self, "history_tab", None) is not None and self.history_tab.get_active():
            # "Verlauf": what was played before in this queue, the latest on top; a click plays it again from there.
            past = list(reversed(self.player.history()))
            if not past and self.app._setting("hoerverlauf", True):
                # Michelle 12.11. (gap 46, like Android): a fresh queue has no past yet – then the saved history ("Zuletzt gehört");
                # a click plays that title.
                from . import history
                # Michelle 12.11.: the title playing now is already in it (kept when it started) – it is no past, so not listed.
                now = self.player.current
                saved = [t for t in history.tracks((self.account or {}).get("id", "")) if not (now and t.id == now.id)][:30]
                for t in saved:
                    row = Gtk.ListBoxRow(); row.saved = t
                    h = Gtk.Box(spacing=10, margin_start=8, margin_end=8)
                    c = Cover(36, 4); c.show(self.server.cover_url(t.cover_id, 80) if t.cover_id and self.server and not history.from_net(t) else
                                             (t.cover_id if history.from_net(t) else None)); h.append(c)
                    col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
                    col.append(label(t.title)); col.append(label(t.artist, "dim caption"))
                    h.append(col); row.set_child(h)
                    self.queue_list.append(row)
                if saved:
                    return
            for p, t in past:
                row = Gtk.ListBoxRow(); row.position = p
                h = Gtk.Box(spacing=10, margin_start=8, margin_end=8)
                c = Cover(36, 4); c.show(self.player.server.cover_url(t.cover_id, 80) if t.cover_id and self.player.server else None); h.append(c)
                col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
                col.append(label(t.title)); col.append(label(t.artist, "dim caption"))
                h.append(col); row.set_child(h)
                self.queue_list.append(row)
            if not past:
                self.queue_list.append(Gtk.ListBoxRow(child=label(_("Noch nichts gehört."), "dim", wrap=True, lines=2), activatable=False))
            return
        up = self.player.upcoming()
        if up:
            # Michelle 12.11. (gap 45, like Android): how many and how long, and „Löschen“ up here – at the end of a long queue
            # nobody would reach it.
            head = Gtk.Box(spacing=8, margin_start=8, margin_end=8, margin_top=2, margin_bottom=2)
            head.append(label(summary(len(up), sum(t.duration or 0 for _p, t in up)), "dim caption")); head.get_first_child().set_hexpand(True)
            clear = Gtk.Button(label=_("Löschen"), css_classes=["flat", "red-text"], tooltip_text=_("Warteschlange leeren"))
            clear.connect("clicked", lambda *_a: self.player.remove_positions([p for p, _t in self.player.upcoming()]))
            head.append(clear)
            self.queue_list.append(Gtk.ListBoxRow(child=head, activatable=False, selectable=False))
        normal = [(p, t) for p, t in up if t.id not in self.player.autoplayed]
        auto = [(p, t) for p, t in up if t.id in self.player.autoplayed]
        for title, items in (("", normal), (_("Autoplay"), auto)):
            if title and items:
                hr = Gtk.ListBoxRow(activatable=False, selectable=False); hr.set_child(label(title, "queue-heading")); self.queue_list.append(hr)
            for p, t in items:
                row = Gtk.ListBoxRow(); row.position = p
                h = Gtk.Box(spacing=10, margin_start=8, margin_end=8)
                c = Cover(36, 4); c.show(self.player.server.cover_url(t.cover_id, 80) if t.cover_id and self.player.server else None); h.append(c)
                col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
                col.append(label(t.title)); col.append(label(t.artist, "dim caption"))
                h.append(col)
                rm = Gtk.Button(icon_name="window-close-symbolic", css_classes=["flat", "circular"], tooltip_text=_("Entfernen"), valign=Gtk.Align.CENTER)
                rm.connect("clicked", lambda w, p=p: self.player.remove(p))
                h.append(rm)
                row.set_child(h)
                # Gap 44 (like Android): drag a title to another place in the queue.
                drag = Gtk.DragSource(actions=Gdk.DragAction.MOVE)
                drag.connect("prepare", lambda _s, _x, _y, p=p: Gdk.ContentProvider.new_for_value(str(p)))
                row.add_controller(drag)
                drop = Gtk.DropTarget.new(GObject.TYPE_STRING, Gdk.DragAction.MOVE)
                drop.connect("drop", lambda _t, value, _x, _y, p=p: (self.player.move(int(value), p), True)[1])
                row.add_controller(drop)
                self.queue_list.append(row)
        if not up:
            self.queue_list.append(Gtk.ListBoxRow(child=label(_("Danach geht es mit Ähnlichem weiter.") if self.player.autoplay else _("Nichts mehr in der Warteschlange."),
                                                              "dim", wrap=True, lines=3), activatable=False))

    def show_lyrics(self, lines):
        if self.now:
            self.now.show_lyrics(lines)
        while (c := self.lyrics_box.get_first_child()) is not None:
            self.lyrics_box.remove(c)
        self._lyric_labels = []
        if not lines:
            self.lyrics_box.append(label(_("Für diesen Titel gibt es keinen Liedtext."), "dim", wrap=True, lines=3))
            return
        for ms, text in lines:
            l = label(text or "♪", "lyrics-line", wrap=True, lines=4)
            if ms is not None:
                click = Gtk.GestureClick(); click.connect("released", lambda *_, ms=ms: self.player.seek(ms / 1000)); l.add_controller(click)
            self.lyrics_box.append(l); self._lyric_labels.append((ms, l))

    # ---------- player → window ----------
    def _speed_menu(self, button):
        pop = Gtk.Popover(has_arrow=True); pop.set_parent(button)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2, margin_top=6, margin_bottom=6, margin_start=6, margin_end=6)
        box.append(Gtk.Label(label=_("Geschwindigkeit"), css_classes=["dim", "caption"], margin_bottom=4))
        checks, rows = {}, {}
        from . import spoken as S
        # Card c16e4957: spoken word 0,5×–2× (Apple Podcasts), the music its four steps.
        for v in S.SPOKEN_RATES:
            text = (f"{v:g}".replace(".", ",") if _("Geschwindigkeit") == "Geschwindigkeit" else f"{v:g}") + "×"
            b = Gtk.Button(css_classes=["flat"]); row = Gtk.Box(spacing=8)
            mark = Gtk.Image(icon_name="object-select-symbolic"); checks[v] = mark; rows[v] = b
            row.append(mark); row.append(Gtk.Label(label=text, xalign=0)); b.set_child(row)
            b.connect("clicked", lambda _b, v=v: (self.player.set_rate(v), pop.popdown()))
            box.append(b)
        pop.set_child(box)

        def show(*_a):
            steps = S.SPOKEN_RATES if self.player.spoken() else S.MUSIC_RATES
            for v, m in checks.items():
                m.set_opacity(1 if abs(self.player.rate - v) < 0.01 else 0)
                rows[v].set_visible(v in steps)
            pop.popup()
        right = Gtk.GestureClick(button=3); right.connect("pressed", lambda *_a: show()); button.add_controller(right)
        hold = Gtk.GestureLongPress(); hold.connect("pressed", lambda *_a: show()); button.add_controller(hold)

    def _player_changed(self, what):
        # Like Android: a search that led to something playing is kept for „Zuletzt gesucht“.
        if what == "track" and getattr(self, "_searched", None) and getattr(self, "_search_pg", None) is not None \
                and self.nav.get_visible_page() is self._search_pg:
            self._keep_search(self._searched)
        if what == "rate":
            r = self.player.rate
            self.speed_btn.set_label(f"{r:g}×".replace(".", ",") if _("Geschwindigkeit") == "Geschwindigkeit" else f"{r:g}×")
            if r != 1.0:
                self.speed_slot.set_visible(True)
            self.speed_slot.set_reveal_child(r != 1.0)
            self.play_btn.set_tooltip_text(_("Wiedergabe") + ("" if r == 1.0 else f" · {r:g}×".replace(".", ",")) + " – " + _("Rechtsklick: Geschwindigkeit"))
            return
        if what == "spectrum":
            return
        if what == "meter":
            self.meter.set_visible(self.player.meter); return
        if what == "sleep":
            self.sleep_btn.refresh(); return
        if what in ("spoken", "track"):
            from .spokenui import jump_look, show_jump
            back, ahead = jump_look(self.player)
            show_jump(self.prev_btn, back); show_jump(self.next_btn, ahead)
            self.sleep_btn.set_visible(self.player.spoken()); self.sleep_btn.refresh()
            self.chapter_btn.refresh()
            self.bookmark_btn.set_visible(self.player.spoken())
            if what == "spoken":
                return
        t = self.player.current
        self._syncing = True
        show_play_state(self.play_btn, self.player)
        for sb, rb in ((self.shuffle_btn, self.repeat_btn), (getattr(self, "q_shuffle_btn", None), getattr(self, "q_repeat_btn", None))):
            if sb is None:
                continue
            sb.set_active(self.player.shuffle)
            rb.set_active(self.player.repeat != REPEAT_OFF)
            rb.set_icon_name("media-playlist-repeat-song-symbolic" if self.player.repeat == REPEAT_ONE else "media-playlist-repeat-symbolic")
        self._syncing = False
        if what in ("track", "state", "queue", "live", "loading") and t is not None and self.player.live():
            # Card af556d77: the song the station names, under it the station (or „Live-Radio“ / „Verbinde neu …“).
            from .radioui import live_lines
            title, line = live_lines(self.player)
            self.lcd_title.set_text(title); self.lcd_artist.set_text(line)
            if what in ("live", "loading"):
                return
        elif what in ("track", "state", "queue"):
            self.lcd_title.set_text(t.title if t else "LiDio")
            self.lcd_artist.set_text(f"{t.artist} — {t.album}" if t and t.album else (t.artist if t else ""))
        if what in ("track", "state", "queue"):
            self.lcd_cover.show(self.player.server.cover_url(t.cover_id, 120) if t and t.cover_id and self.player.server else None)
            self._mark_playing(); self._sync_lcd_star()
            if self.queue_btn.get_active():
                self._fill_queue()
            if what == "track" and not self.player.live() and (self.lyrics_btn.get_active() or self.top.get_visible_child_name() == "now"):
                self.app.load_lyrics()
        if what == "error" and self.player.error:
            if not self._play_on_from_net():
                self.toast(self.player.error)

    def _play_on_from_net(self):
        """Michelle 12.11. (like Android in LiDio privat): a title from the own server cannot be had because the server is away – the
        same title and the next ones play on from the net, and LiDio says when the server is back."""
        p = self.player
        if not PRIVAT or p.server is PRIVAT.WEB or p.current is None or p.live() or getattr(p.server, "kind", "") == "local" or not self.account:
            return False
        # Michelle 12.11.: not the error's words decide (Emby hanging, starting anew, a timeout look different) – the server itself
        # is asked: answers it, the error stands; else the music goes on from the net.
        rest = [p.current] + [t for _i, t in p.upcoming()][:15]
        error, acc = p.error, self.account

        def decided(there):
            if there:
                self.toast(error)
            else:
                self._continue_from_net(rest)
        run(lambda: accounts.answers(acc), decided, lambda _m: self.toast(error))
        return True

    def _continue_from_net(self, rest):
        p = self.player
        self.toast(_("Dein Server antwortet gerade nicht – LiDio spielt aus dem Netz weiter."))

        def first():
            return PRIVAT.find_on_web(f"{rest[0].artist} – {rest[0].title}")

        def more():
            found = []
            for t in rest[1:]:
                try:
                    w = PRIVAT.find_on_web(f"{t.artist} – {t.title}")
                except Exception:      # noqa: BLE001
                    w = None
                if w:
                    found.append(w)
            return found

        def go(w):
            if not w:
                self.toast(_("Im Netz nichts Passendes gefunden.")); return
            PRIVAT_UI.play_web(self, [w])
            run(more, lambda ws: ws and p.server is PRIVAT.WEB and p.add(ws), lambda _m: None)
            self._watch_server_back()
        run(first, go, lambda _m: self.toast(p.error))
        return True

    def _watch_server_back(self):
        if getattr(self, "_watching_server", False) or not self.account:
            return
        self._watching_server = True
        acc = self.account

        def check():
            if self.account is not acc:
                self._watching_server = False; return False

            def back(there):
                if there:
                    self._watching_server = False
                    self.toast(_("Dein Server ist wieder da."))
                    self.reload_playlists()
                else:
                    GLib.timeout_add_seconds(30, check)
            run(lambda: accounts.answers(acc), back, lambda _m: GLib.timeout_add_seconds(30, check))
            return False
        GLib.timeout_add_seconds(30, check)

    def _mark_playing(self):
        t = self.player.current
        for r in list(getattr(self, "_rows", [])):
            if r.get_parent() is None:
                self._rows.remove(r); continue
            if t and r.track.id == t.id:
                r.add_css_class("playing")
            else:
                r.remove_css_class("playing")

    def _keep_clear_of_capsule(self):
        """Toasts and the narrow sidebar end 8 px above the capsule, whatever its height (big text, 200 %) – measured, not guessed
        (Michelle 11.11.: with a fixed rem the toast left 3 px; GTK's rem is 13⅓ px)."""
        h = 0
        if self.capsule.get_visible() and self.capsule.get_mapped():
            # get_height() leaves out padding and border – the capsule's drawn top, as the toast layer sees it, counts.
            ok, b = self.capsule.compute_bounds(self.toasts)
            if ok and b.get_height() > 0:
                h = round(self.toasts.get_height() - b.get_y()) + 8
        if h and h != getattr(self, "_clear_h", 0):
            self._clear_h = h
            if getattr(self, "_clear_css", None) is None:
                self._clear_css = Gtk.CssProvider()
                Gtk.StyleContext.add_provider_for_display(self.get_display(), self._clear_css, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION + 1)
            self._clear_css.load_from_string(f"toastoverlay.over-capsule > toast {{ margin-bottom: {h}px; }}\n"
                                             f"window.modern .side-panel.glass.above-capsule {{ margin-bottom: {h}px; }}")

    def _tick(self):
        self._follow_side_edge()
        self._keep_clear_of_capsule()
        p = self.player
        if self.now and self.top.get_visible_child_name() == "now":
            self.now.tick()
            self.now.chapter_btn.tick()
        self.chapter_btn.tick()
        if p.current and p.live():
            # Card af556d77: a station has no time – the bar full, LIVE instead of the times.
            self.progress.set_range(0, 1); self.progress.set_value(1); self.progress.set_sensitive(False)
            # Michelle 10.12. (af556d77, like iOS Music's live radio): no ⏮/⏭ and no order for a station.
            for b in (self.prev_btn, self.next_btn, self.shuffle_btn, self.repeat_btn):
                b.set_sensitive(False)
            rec = self.recording_now()
            self.lcd_pos.set_text(_("● {zeit}", zeit=f"{rec.seconds() // 60}:{rec.seconds() % 60:02d}") if rec else _("LIVE"))
            self.lcd_left.set_text("")
        elif p.current:
            self.progress.set_sensitive(True)
            for b in (self.prev_btn, self.next_btn, self.shuffle_btn, self.repeat_btn):
                b.set_sensitive(True)
            pos, length = p.position(), p.length()
            if not getattr(self, "_dragging", False):
                self.progress.set_range(0, max(1, length)); self.progress.set_value(pos)
            chars = len("-" + clock(length))
            if self.lcd_left.get_width_chars() != chars:
                for t in (self.lcd_pos, self.lcd_left): t.set_width_chars(chars); t.set_max_width_chars(chars)
            self.lcd_pos.set_text(clock(pos)); self.lcd_left.set_text("-" + clock(length - pos))
            for i, (ms, l) in enumerate(getattr(self, "_lyric_labels", [])):
                nxt = self._lyric_labels[i + 1][0] if i + 1 < len(self._lyric_labels) else None
                now = ms is not None and ms <= pos * 1000 + 250 and (nxt is None or nxt > pos * 1000 + 250)
                if now and not l.has_css_class("now"):
                    l.add_css_class("now")
                    adj = self.lyrics_scroll.get_vadjustment()
                    ok, rect = l.compute_bounds(self.lyrics_box)
                    if ok:
                        adj.set_value(max(0, rect.get_y() - adj.get_page_size() / 3))
                elif not now:
                    l.remove_css_class("now")
        else:
            self.lcd_pos.set_text(""); self.lcd_left.set_text("")
        return True

    def _seek(self, scale, scroll, value):
        self.player.seek(value)
        return False
