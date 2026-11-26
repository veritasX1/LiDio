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
                for s, i, e in begun:
                    lst.append(self._episode_row(s, i, e, kind, True))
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
        line = (_("{n} ungespielt", n=left) if left else _("Alles gehört")) if kind == "podcasts" else \
            _("{done} von {total} Kapiteln", done=len(show.episodes) - left, total=len(show.episodes))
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
            lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=20, selection_mode=Gtk.SelectionMode.NONE)
            for i, e in enumerate(show.episodes):
                lst.append(self._episode_row(show, i, e, kind, False))
            box.append(lst)
            box.append(label(summary(len(show.episodes), sum(e.track.duration or 0 for e in show.episodes)), "dim caption"))
            box.get_last_child().set_margin_start(28); box.get_last_child().set_margin_top(10); box.get_last_child().set_margin_bottom(28)

        if kept is not None:
            fill(kept)
        else:
            box.append(Gtk.Spinner(spinning=True, margin_top=40, halign=Gtk.Align.CENTER))
        run(work, fill, lambda m: fill(kept) if kept is not None else (self.toast(m), fill([]))[0])
        return self._page(title, self._scroll(box))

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
