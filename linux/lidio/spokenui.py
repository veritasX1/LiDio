"""Card b9812a3d (like Android's SpokenScreen/ShowScreen): the pages „Podcasts“ and „Hörbücher“ in the sidebar – what was begun on
top, the shows or books as tiles, for podcasts the newest episodes; a show's page with „Fortsetzen“, the download and its episodes."""
import datetime

import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, GLib, Gtk, Gdk

from .covers import Cover
from .i18n import _
from . import spoken as S


class SpokenMixin:
    # The sidebar's entries, only where the server has such a library.
    SPOKEN = [("podcasts", _("Podcasts"), "audio-input-microphone-symbolic"), ("books", _("Hörbücher"), "accessories-dictionary-symbolic")]

    def spoken_kinds(self):
        acc = (self.account or {}).get("id", "")
        return self.app.spoken.kinds.get(acc, set())

    def find_spoken(self, server):
        """Asked once after connecting: which spoken-word libraries are there; the sidebar follows (kept for the next start)."""
        from .window import run
        if not hasattr(server, "spoken_libraries"):
            return
        acc = (self.account or {}).get("id", "")

        def done(libs):
            kinds = {lib.kind for lib in libs}
            if kinds != self.app.spoken.kinds.get(acc, set()):
                self.app.spoken.kinds[acc] = kinds; self.app.spoken.save()
                self._fill_sidebar(getattr(self, "_playlists", []))
        run(server.spoken_libraries, done, lambda _m: None)

    def _spoken_load(self, kind):
        server = self.server
        cache = getattr(self, "_spoken_cache", None)
        if cache is None:
            cache = self._spoken_cache = {}

        def work():
            shows = [s for lib in server.spoken_libraries() if lib.kind == kind for s in server.spoken(lib)]
            cache[kind] = shows
            return shows
        return work, cache.get(kind)

    def spoken_page(self, kind):
        from .window import run, label
        podcasts = kind == "podcasts"
        title = _("Podcasts") if podcasts else _("Hörbücher")
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        box.append(label(title, "large-title"))
        box.get_last_child().set_margin_start(28); box.get_last_child().set_margin_top(20); box.get_last_child().set_margin_bottom(8)
        body = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(body)
        work, kept = self._spoken_load(kind)

        def show(shows):
            while (c := body.get_first_child()) is not None:
                body.remove(c)
            store = self.app.spoken
            if not shows:
                body.append(Adw.StatusPage(icon_name="audio-input-microphone-symbolic" if podcasts else "accessories-dictionary-symbolic",
                                           title=_("Keine Podcasts") if podcasts else _("Keine Hörbücher"),
                                           description=_("Auf dem Server liegen noch keine Podcast-Folgen.") if podcasts else _("Auf dem Server liegen noch keine Hörbücher.")))
                return
            begun = sorted([(s, i, e) for s in shows for i, e in enumerate(s.episodes) if store.started(e)], key=lambda x: -(x[2].date or 0))[:5]
            if begun:
                body.append(self._spoken_heading(_("Weiterhören")))
                lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
                if podcasts:
                    for s, i, e in begun:
                        lst.append(self._episode_row(s, i, e, kind, True))
                else:
                    # Card 675bbc17: books once each with cover and how far (Apple Books).
                    seen = set()
                    for s, i, _e in begun:
                        if s.id not in seen:
                            seen.add(s.id); lst.append(self._book_row(s, i))
                body.append(lst)
            body.append(self._spoken_heading(_("Sendungen") if podcasts else _("Bücher")))
            grid = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, min_children_per_line=2, max_children_per_line=12,
                               column_spacing=22, row_spacing=22, margin_start=28, margin_end=28, margin_bottom=10, valign=Gtk.Align.START)
            for s in shows:
                grid.append(self._show_tile(s, kind))
            body.append(grid)
            if podcasts:
                newest = sorted([(s, i, e) for s in shows for i, e in enumerate(s.episodes)], key=lambda x: -(x[2].date or 0))[:20]
                body.append(self._spoken_heading(_("Neueste Folgen")))
                lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_bottom=28, selection_mode=Gtk.SelectionMode.NONE)
                for s, i, e in newest:
                    lst.append(self._episode_row(s, i, e, kind, True))
                body.append(lst)

        # What was there last time shows at once, the fresh answer replaces it (card 5902afb5, „Laden verschleiern“).
        if kept is not None:
            show(kept)
        else:
            body.append(Gtk.Spinner(spinning=True, margin_top=40, halign=Gtk.Align.CENTER))
        run(work, show, lambda m: show(kept) if kept is not None else (self.toast(m), show([]))[0])
        return self._page(title, self._scroll(box))

    def _spoken_heading(self, text):
        from .window import label
        h = label(text, "title-2"); h.set_margin_start(28); h.set_margin_top(18); h.set_margin_bottom(8)
        return h

    def _show_tile(self, show, kind):
        from .window import label
        store = self.app.spoken
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, width_request=180)
        cover = Cover(180, 10)
        cid = show.cover_id or next((e.track.cover_id for e in show.episodes if e.track.cover_id), None)
        cover.show(self.server.cover_url(cid, 360) if cid else None)
        box.append(cover)
        left = sum(1 for e in show.episodes if not store.is_heard(e))
        # Card 675bbc17: a book says how far it is – „Neu“, „23 %“, „Beendet“ (Apple Books), not „0 von 1 Kapiteln“.
        line = (_("{n} ungespielt", n=left) if left else _("Alles gehört")) if kind == "podcasts" else store.progress_text(show)
        if kind == "books":
            heard, total = store.progress(show)
            if 0 < heard < total:
                box.append(Gtk.ProgressBar(fraction=max(0.02, heard / total), css_classes=["book-progress"], margin_top=2))
        for text, css in ((show.title, "tile-title"), (line, "dim")):
            l = label(text, css); l.set_max_width_chars(1); l.set_hexpand(True); box.append(l)
        click = Gtk.GestureClick(); click.connect("released", lambda *_a: self.push(self.show_spoken(show.id, show.title, kind)))
        box.add_controller(click)
        box.set_cursor(Gdk.Cursor.new_from_name("pointer"))
        return box

    def show_spoken(self, show_id, title, kind):
        from .window import run, label, summary
        from .widgets import DownloadButton
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        work, kept = self._spoken_load(kind)

        def fill(shows):
            while (c := box.get_first_child()) is not None:
                box.remove(c)
            show = next((s for s in shows or [] if s.id == show_id), None)
            if show is None:
                box.append(Adw.StatusPage(icon_name="dialog-question-symbolic", title=_("Nicht mehr da"),
                                          description=_("Diese Sendung liegt nicht mehr auf dem Server.")))
                return
            store = self.app.spoken
            store.mark([e.track for e in show.episodes])
            head = Gtk.Box(spacing=24, margin_start=28, margin_end=28, margin_top=20)
            cover = Cover(200, 12)
            cid = show.cover_id or next((e.track.cover_id for e in show.episodes if e.track.cover_id), None)
            cover.show(self.server.cover_url(cid, 400) if cid else None)
            head.append(cover)
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, valign=Gtk.Align.END, hexpand=True)
            col.append(label(show.title, "large-title", wrap=True, lines=3))
            if show.author:
                col.append(label(show.author, "dim"))
            row = Gtk.Box(spacing=12, margin_top=14)
            nxt = store.next(show)
            begun = nxt is not None and store.started(show.episodes[nxt])
            play = Gtk.Button(css_classes=["red-button"]); play.set_child(Gtk.Label(label=("▶  " + (_("Fortsetzen") if begun else _("Wiedergabe")))))
            play.connect("clicked", lambda *_a: self.play_spoken(show, nxt or 0, kind))
            play.set_sensitive(bool(show.episodes))
            row.append(play); row.append(Gtk.Box(hexpand=True))
            if getattr(self.server, "kind", "") != "local":
                d = DownloadButton(self, [e.track for e in show.episodes]); self._downloads.append(d); row.append(d)
            col.append(row); head.append(col); box.append(head)
            single = show.episodes[0] if kind == "books" and len(show.episodes) == 1 else None
            if single is not None:
                # Card 675bbc17 (Olaf 26.11.: „damit man nicht ewig scrollen muss“): a book in one file shows its contents.
                box.append(self._spoken_heading(_("Inhalt")))
                box.append(self._book_contents(show, single))
            else:
                lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=20, selection_mode=Gtk.SelectionMode.NONE)
                for i, e in enumerate(show.episodes):
                    lst.append(self._episode_row(show, i, e, kind, False))
                box.append(lst)
            total = sum(e.track.duration or 0 for e in show.episodes)
            box.append(label(S.minutes(total) if kind == "books" else summary(len(show.episodes), total), "dim caption"))
            box.get_last_child().set_margin_start(28); box.get_last_child().set_margin_top(10); box.get_last_child().set_margin_bottom(28)

        if kept is not None:
            fill(kept)
        else:
            box.append(Gtk.Spinner(spinning=True, margin_top=40, halign=Gtk.Align.CENTER))
        run(work, fill, lambda m: fill(kept) if kept is not None else (self.toast(m), fill([]))[0])
        return self._page(title, self._scroll(box))

    def _book_row(self, show, index):
        """Card 675bbc17: a begun book in „Weiterhören“ – cover, title, author, how far and what is left; a click goes on listening."""
        from .window import label
        store = self.app.spoken
        heard, total = store.progress(show)
        left = max(0, total - heard)
        line = " · ".join(x for x in (store.progress_text(show), _("noch {left}", left=S.minutes(left)) if left else "") if x)
        h = Gtk.Box(spacing=12, margin_start=12, margin_end=12, margin_top=8, margin_bottom=8)
        c = Cover(64, 8)
        cid = show.cover_id or next((e.track.cover_id for e in show.episodes if e.track.cover_id), None)
        c.show(self.server.cover_url(cid, 128) if cid else None); h.append(c)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER, spacing=2)
        col.append(label(show.title, "title", wrap=True, lines=2))
        if show.author:
            col.append(label(show.author, "dim"))
        if total:
            col.append(Gtk.ProgressBar(fraction=max(0.02, min(1.0, heard / total)), css_classes=["book-progress"], margin_top=4, width_request=160, halign=Gtk.Align.START))
        col.append(label(line, "accent caption"))
        h.append(col)
        play = Gtk.Button(icon_name="media-playback-start-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Fortsetzen"))
        play.connect("clicked", lambda *_a: self.play_spoken(show, index, "books"))
        h.append(play)
        row = Gtk.ListBoxRow(child=h, activatable=True)
        row.update_property([Gtk.AccessibleProperty.LABEL], [f"{show.title}, {line}"])
        click = Gtk.GestureClick(); click.connect("released", lambda g, n, x, y: self.play_spoken(show, index, "books") if n == 2 else None)
        row.add_controller(click)
        return row

    def _book_contents(self, show, e):
        """Card 675bbc17: the contents of a book that is one file (Apple Books' „Inhalt“) – each chapter with its length, the one
        heard now marked; a click plays the book from there (it only jumps when the book plays already)."""
        from .window import label
        store = self.app.spoken
        lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=4, selection_mode=Gtk.SelectionMode.NONE)
        length = e.track.duration or 0
        state = {"chapters": []}

        def build():
            while (c := lst.get_first_child()) is not None:
                lst.remove(c)
            real = S.CHAPTERS.of(self.server, e.track)
            chapters = state["chapters"] = S.chapter_list(real or [], length)
            if not chapters:
                lst.append(self._episode_row(show, 0, e, "books", False)); return
            playing = self.player.current is not None and self.player.current.id == e.track.id
            place = self.player.position() if playing else store.resume_at(e)
            now = S.chapter_at(chapters, place) if (place > 0 or playing) else -1
            for i, c in enumerate(chapters):
                end = chapters[i + 1].start if i + 1 < len(chapters) else length
                h = Gtk.Box(spacing=10, margin_start=12, margin_end=12, margin_top=10, margin_bottom=10)
                mark = Gtk.Image(icon_name="media-playback-start-symbolic", pixel_size=12, opacity=1 if i == now else 0, css_classes=["accent"])
                h.append(mark)
                css = "accent" if i == now else ("dim" if place > 0 and end <= place else None)
                name = label(c.title, css, wrap=True, lines=2); name.set_hexpand(True); h.append(name)
                h.append(label(S.minutes(end - c.start), "dim numeric"))
                row = Gtk.ListBoxRow(child=h, activatable=True)
                row.chapter_start = c.start
                if i == now:
                    row.update_property([Gtk.AccessibleProperty.DESCRIPTION], [_("Wird gerade gehört")])
                lst.append(row)

        def go(_lb, row):
            start = getattr(row, "chapter_start", None)
            if start is None:
                return
            if self.player.current is not None and self.player.current.id == e.track.id:
                self.player.seek(start)
            else:
                store.mark([e.track]); self.player.play(self.server, [e.track]); S.start_at(self.player, start)
            GLib.timeout_add(400, lambda: (build(), False)[1])
        lst.connect("row-activated", go)

        def arrived(track_id):
            if track_id == e.track.id and lst.get_root() is not None:
                build()
        S.CHAPTERS.listeners.append(arrived)
        build()
        return lst

    def play_spoken(self, show, index, kind):
        """An episode alone (podcasts) or the book from this chapter on – at the kept place."""
        if not show.episodes:
            return
        store = self.app.spoken
        e = show.episodes[index]
        tracks = [x.track for x in (show.episodes[index:] if kind == "books" else [e])]
        store.mark(tracks)
        self.player.play(self.server, tracks)
        S.start_at(self.player, store.resume_at(e))

    def _episode_row(self, show, index, e, kind, show_name):
        from .window import label
        store = self.app.spoken
        heard = store.is_heard(e)
        at = store.resume_at(e)
        length = e.track.duration or 0
        h = Gtk.Box(spacing=12, margin_start=12, margin_end=12, margin_top=8, margin_bottom=8)
        dot = Gtk.Box(width_request=8, height_request=8, valign=Gtk.Align.CENTER)
        if not heard and kind == "podcasts":
            dot.add_css_class("unplayed-dot")
        h.append(dot)
        if show_name:
            c = Cover(48, 8)
            cid = show.cover_id or e.track.cover_id
            c.show(self.server.cover_url(cid, 96) if cid else None); h.append(c)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER, spacing=2)
        top = []
        if kind == "podcasts" and e.date:
            top.append(datetime.datetime.fromtimestamp(e.date, datetime.timezone.utc).strftime("%x"))
        elif e.track.number and str(e.track.number) not in e.track.title:      # „Kapitel 1“ not twice
            top.append(_("Kapitel {n}", n=e.track.number))
        if show_name:
            top.append(show.title)
        if top:
            col.append(label(" · ".join(top).upper(), "dim caption"))
        col.append(label(e.track.title, "title", wrap=True, lines=2))
        status = _("Gespielt") if heard else (_("noch {left}", left=S.minutes(length - at)) if at and length else (S.minutes(length) if length else ""))
        line = Gtk.Box(spacing=8)
        if at and length and not heard:
            bar = Gtk.ProgressBar(fraction=max(0.05, min(1.0, at / length)), valign=Gtk.Align.CENTER, width_request=36)
            line.append(bar)
        line.append(label(status, "dim caption" if heard else "accent caption"))
        if self.app.offline.has(e.track):
            line.append(Gtk.Image(icon_name="folder-download-symbolic", css_classes=["dim"]))
        col.append(line); h.append(col)
        play = Gtk.Button(icon_name="media-playback-start-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Wiedergabe"))
        play.connect("clicked", lambda *_a: self.play_spoken(show, index, kind))
        h.append(play)
        row = Gtk.ListBoxRow(child=h, activatable=True)
        click = Gtk.GestureClick(); click.connect("released", lambda g, n, x, y: self.play_spoken(show, index, kind) if n == 2 else None)
        row.add_controller(click)
        right = Gtk.GestureClick(button=3)
        right.connect("pressed", lambda g, n, x, y: self._episode_menu(row, e, x, y))
        row.add_controller(right)
        return row

    def _episode_menu(self, row, e, x, y):
        store = self.app.spoken
        heard = store.is_heard(e)
        pop = Gtk.Popover(has_arrow=True)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)

        def mark():
            store.set_heard(e.track.id, not heard)
            server = self.server
            if hasattr(server, "set_played"):
                from .window import run
                run(lambda: server.set_played(e.track, not heard), lambda _r: None, lambda _m: None)
            pop.popdown(); self.toast(_("Als gespielt markiert") if not heard else _("Als ungespielt markiert"))
        b = Gtk.Button(label=_("Als ungespielt markieren") if heard else _("Als gespielt markieren"), css_classes=["flat"]); b.get_child().set_xalign(0)
        b.connect("clicked", lambda *_a: mark()); col.append(b)
        if not self.app.offline.has(e.track):
            d = Gtk.Button(label=_("Laden"), css_classes=["flat"]); d.get_child().set_xalign(0)
            d.connect("clicked", lambda *_a: (pop.popdown(), store.mark([e.track]), self.app.offline.download([e.track])))
            col.append(d)
        pop.set_child(col); pop.set_parent(row)
        rect = Gdk.Rectangle(); rect.x, rect.y, rect.width, rect.height = int(x), int(y), 1, 1
        pop.set_pointing_to(rect); pop.popup()


# ---- card c16e4957 (Olaf 26.11.: „für hörbücher und podcasts die buttons mit 15 sekunden vor oder zurück“) ----

def jump_look(player):
    """(icon, label) for ⏮ and ⏭: ⟲15 / 15⟳ while a podcast episode or audio book plays, the titles' for music."""
    if player.spoken():
        return ("lidio-skip-back-15-symbolic", _("15 Sekunden zurück")), ("lidio-skip-forward-15-symbolic", _("15 Sekunden vor"))
    return ("media-skip-backward-symbolic", _("Zurück")), ("media-skip-forward-symbolic", _("Weiter"))


def show_jump(button, look, image=None):
    """Gives a transport button its symbol and label (image: the button's own Gtk.Image, kept at its size)."""
    icon, tip = look
    if image is not None:
        image.set_from_icon_name(icon)
    else:
        button.set_icon_name(icon)
    button.set_tooltip_text(tip)
    button.update_property([Gtk.AccessibleProperty.LABEL], [tip])


def rate_text(v):
    """„1×“, „1,25×“ – the decimal comma in German (like the Android app's speedLabel)."""
    text = f"{v:g}×"
    return text.replace(".", ",") if _("Geschwindigkeit") == "Geschwindigkeit" else text


def current_chapter_end(player):
    """Card 675bbc17: where the chapter playing ends (seconds), None without chapters or for music."""
    t = player.current
    if t is None or not player.spoken():
        return None
    chapters = S.chapter_list(S.CHAPTERS.known.get(t.id) or [], player.length() or t.duration or 0)
    return S.chapter_end(chapters, player.position(), player.length() or t.duration or 0)


def current_chapter_line(player):
    """„Kapitel 3 · noch 12 Min.“ for „Jetzt läuft“, "" without chapters."""
    t = player.current
    if t is None or not player.spoken():
        return ""
    length = player.length() or t.duration or 0
    return S.chapter_line(S.chapter_list(S.CHAPTERS.known.get(t.id) or [], length), player.position(), length)


def sleep_said(timer):
    if timer.end_of_episode:
        return _("Schlaf-Timer: am Ende der Folge")
    if getattr(timer, "chapter_end", 0) > 0:
        return _("Schlaf-Timer: am Ende des Kapitels")
    n = timer.left_minutes()
    return _("Schlaf-Timer: noch {n} Min.", n=n) if n else _("Schlaf-Timer aus")


class SleepButton(Gtk.MenuButton):
    """The moon of Apple Podcasts: Aus · In 5 … 45 Minuten · In 1 Stunde · Am Ende der Folge; lit while on, the minutes left beside it."""

    def __init__(self, timer, css=("flat",), size=16, chapter_end=None):
        super().__init__(css_classes=list(css), valign=Gtk.Align.CENTER)
        self.timer = timer
        # Card 675bbc17: a callable giving the end of the chapter playing (None without chapters) – „Am Ende des Kapitels“.
        self.chapter_end = chapter_end
        box = Gtk.Box(spacing=4)
        box.append(Gtk.Image(icon_name="weather-clear-night-symbolic", pixel_size=size))
        self.left = Gtk.Label(css_classes=["caption", "numeric"], visible=False)
        box.append(self.left)
        self.set_child(box)
        pop = Gtk.Popover()
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2, margin_top=6, margin_bottom=6, margin_start=6, margin_end=6)
        col.append(Gtk.Label(label=_("Schlaf-Timer"), css_classes=["dim", "caption"], margin_bottom=4))
        self.marks = []

        def row(text, act, chosen):
            b = Gtk.Button(css_classes=["flat"]); r = Gtk.Box(spacing=8)
            mark = Gtk.Image(icon_name="object-select-symbolic"); self.marks.append((mark, chosen))
            r.append(mark); r.append(Gtk.Label(label=text, xalign=0)); b.set_child(r)
            b.connect("clicked", lambda *_a: (act(), pop.popdown()))
            col.append(b)
            return b
        row(_("Aus"), timer.off, lambda: not timer.on)
        for n in (5, 10, 15, 30, 45, 60):
            row(_("In 1 Stunde") if n == 60 else _("In {n} Minuten", n=n), lambda n=n: timer.minutes(n), lambda: False)
        def chapter():
            end = self.chapter_end() if self.chapter_end else None
            if end:
                timer.at_chapter_end(end)
        self.chapter_row = row(_("Am Ende des Kapitels"), chapter, lambda: getattr(timer, "chapter_end", 0) > 0)
        row(_("Am Ende der Folge"), timer.at_end, lambda: timer.end_of_episode)
        pop.set_child(col); self.set_popover(pop)

        def showing(*_a):
            self.chapter_row.set_visible(bool(self.chapter_end and self.chapter_end()))
            for m, chosen in self.marks:
                m.set_opacity(1 if chosen() else 0)
        pop.connect("show", showing)
        self._tick = 0
        self.refresh()

    def refresh(self):
        t = self.timer
        said = sleep_said(t)
        self.set_tooltip_text(said); self.update_property([Gtk.AccessibleProperty.LABEL], [said])
        (self.add_css_class if t.on else self.remove_css_class)("np-on")
        n = t.left_minutes()
        self.left.set_visible(n > 0)
        if n:
            self.left.set_label(_("{n} Min.", n=n))
        if t.until > 0 and not self._tick:
            self._tick = GLib.timeout_add_seconds(15, self._count)

    def _count(self):
        if self.timer.until <= 0:
            self._tick = 0; self.refresh(); return False
        self.refresh(); return True


class SpeedButton(Gtk.MenuButton):
    """Spoken word's speed in „Jetzt läuft“: 0,5× – 2× (Apple Podcasts)."""

    def __init__(self, player, css=("flat",)):
        super().__init__(label=rate_text(player.rate), css_classes=list(css), valign=Gtk.Align.CENTER, tooltip_text=_("Geschwindigkeit"))
        self.player = player
        pop = Gtk.Popover()
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2, margin_top=6, margin_bottom=6, margin_start=6, margin_end=6)
        col.append(Gtk.Label(label=_("Geschwindigkeit"), css_classes=["dim", "caption"], margin_bottom=4))
        self.marks = {}
        for v in S.SPOKEN_RATES:
            b = Gtk.Button(css_classes=["flat"]); r = Gtk.Box(spacing=8)
            mark = Gtk.Image(icon_name="object-select-symbolic"); self.marks[v] = mark
            r.append(mark); r.append(Gtk.Label(label=rate_text(v), xalign=0)); b.set_child(r)
            b.connect("clicked", lambda _b, v=v: (player.set_rate(v), pop.popdown()))
            col.append(b)
        pop.set_child(col); self.set_popover(pop)
        pop.connect("show", lambda *_a: [m.set_opacity(1 if abs(player.rate - v) < 0.01 else 0) for v, m in self.marks.items()])
        self.refresh()

    def refresh(self):
        r = self.player.rate
        self.set_label(rate_text(r))
        said = _("Geschwindigkeit: {v}", v=rate_text(r))
        self.update_property([Gtk.AccessibleProperty.LABEL], [said])
        (self.add_css_class if r != 1.0 else self.remove_css_class)("np-on")


class ChapterButton(Gtk.MenuButton):
    """Card 02e36a5c (Apple Books „Kapitel“): the list of the episode's or book's chapters – the file's own, else a part every
    15 minutes; the one playing is marked, a click jumps there (the speed stays). Only for spoken word, only with chapters."""

    def __init__(self, player, css=("flat",), size=16):
        super().__init__(css_classes=list(css), valign=Gtk.Align.CENTER, visible=False)
        self.player = player
        self.set_child(Gtk.Image(icon_name="view-list-ordered-symbolic", pixel_size=size))   # numbered – the queue has the bullets
        self.pop = Gtk.Popover()
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2, margin_top=6, margin_bottom=6, margin_start=6, margin_end=6)
        box.append(Gtk.Label(label=_("Kapitel"), css_classes=["dim", "caption"], margin_bottom=4))
        self.scroll = Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER, propagate_natural_height=True, max_content_height=420,
                                         min_content_width=300)
        self.rows = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        self.scroll.set_child(self.rows)
        box.append(self.scroll)
        self.pop.set_child(box); self.set_popover(self.pop)
        self.pop.connect("show", lambda *_a: self._mark(scroll=True))
        self.chapters, self.buttons, self._for = [], [], None
        S.CHAPTERS.listeners.append(lambda _id: self.refresh())
        self.refresh()

    def refresh(self):
        """A new title (or its chapters arrived): the list anew; else only the mark."""
        p, t = self.player, self.player.current
        if t is None or not p.spoken():
            self.set_visible(False); self._for = None; return
        real = S.CHAPTERS.of(getattr(p, "server", None), t)
        key = (t.id, real is None)
        if key != self._for:
            self._for = key
            self.chapters = S.chapter_list(real or [], p.length() or t.duration)
            child = self.rows.get_first_child()
            while child:
                nxt = child.get_next_sibling(); self.rows.remove(child); child = nxt
            self.buttons = []
            for c in self.chapters:
                b = Gtk.Button(css_classes=["flat"]); r = Gtk.Box(spacing=8)
                mark = Gtk.Image(icon_name="object-select-symbolic", opacity=0)
                name = Gtk.Label(label=c.title, xalign=0, hexpand=True, ellipsize=3, width_chars=22, max_width_chars=34)
                r.append(mark); r.append(name); r.append(Gtk.Label(label=S.clock(c.start), css_classes=["dim", "numeric"]))
                b.set_child(r)
                b.connect("clicked", lambda _b, c=c: (self.player.seek(c.start), self.pop.popdown(), GLib.timeout_add(300, self._later)))
                self.rows.append(b); self.buttons.append((b, mark, name))
        self.set_visible(bool(self.chapters))
        self._mark()

    def _later(self):
        self._mark(); return False

    def tick(self):
        """Twice a second from the window: the mark follows the playing (only when the chapter changed)."""
        if self.chapters and self.get_visible():
            at = S.chapter_at(self.chapters, self.player.position())
            if at != getattr(self, "_at", None):
                self._at = at; self._mark()

    def _mark(self, scroll=False):
        if not self.chapters:
            return
        at = S.chapter_at(self.chapters, self.player.position())
        for i, (b, mark, name) in enumerate(self.buttons):
            on = i == at
            mark.set_opacity(1 if on else 0)
            (name.add_css_class if on else name.remove_css_class)("accent")
        said = _("Kapitel: {name}", name=self.chapters[at].title) if at >= 0 else _("Kapitel")
        self.set_tooltip_text(said); self.update_property([Gtk.AccessibleProperty.LABEL], [said])
        if scroll and at >= 0:
            b = self.buttons[at][0]

            def place():
                ok, rect = b.compute_bounds(self.rows)
                if ok:
                    adj = self.scroll.get_vadjustment()
                    adj.set_value(max(0, rect.get_y() - adj.get_page_size() / 2 + rect.get_height() / 2))
                return False
            GLib.idle_add(place)
