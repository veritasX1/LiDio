"""Card b9812a3d (like Android's SpokenScreen/ShowScreen): the pages „Podcasts“ and „Hörbücher“ in the sidebar – what was begun on
top, the shows or books as tiles, for podcasts the newest episodes; a show's page with „Fortsetzen“, the download and its episodes."""
import datetime
import os

import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gio, GLib, Gtk, Gdk, Pango

from .covers import Cover
from .i18n import _, ngettext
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
            return self._with_hand(shows)
        return work, self._with_hand(cache.get(kind))

    def _with_hand(self, shows):
        """Card 5b566a07 (Michelle: the old series line stayed 5.4 s): a series set by hand counts at once; the server follows."""
        hand = getattr(self, "_hand_series", None)
        if not hand or shows is None:
            return shows
        import dataclasses
        return [dataclasses.replace(s, series=hand[s.id][0], volume=hand[s.id][1] if hand[s.id][0] else None) if s.id in hand else s for s in shows]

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
            self._spoken_redraw = lambda: body.get_root() is not None and show(shows)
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
            # Card 444f277b (Apple Books „Möchte ich lesen“): what one wants to hear next, not finished yet.
            wanted = [] if podcasts else [s for s in shows if store.is_wanted(s) and not store.is_finished(s)]
            if wanted:
                body.append(self._spoken_heading(_("Möchte ich hören")))
                lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
                for s in wanted:
                    lst.append(self._book_row(s, store.next(s) or 0))
                body.append(lst)
            # Card 0ff92dca (Olaf 26.11.: „man muss ganz schön lang scrollen, bis man bei den büchern ist“): genre capsules, then
            # „Bücher | Reihen | Autoren“ – only the chosen one below (Apple Books' library); the choice is kept.
            genres = [] if podcasts else S.genre_list(shows)
            chosen = getattr(self, "_book_genre", None)
            chosen = chosen if any(g == chosen for g, _n in genres) else None
            shown = shows if chosen is None else [s for s in shows if chosen in (s.genres or [])]
            view = 0 if podcasts else store.view
            if genres:
                body.append(self._genre_bar(genres, len(shows), chosen, lambda g: (setattr(self, "_book_genre", g), show(shows))))
            if not podcasts:
                tabs = Gtk.Box(css_classes=["linked"], margin_start=28, margin_top=10, margin_bottom=4, halign=Gtk.Align.START)
                first = None
                for i, text in enumerate((_("Bücher"), _("Reihen"), _("Autoren"))):
                    b = Gtk.ToggleButton(label=text, active=view == i, group=first)
                    first = first or b
                    b.connect("toggled", lambda b, i=i: b.get_active() and store.view != i and (setattr(store, "view", i), store.save(), show(shows)))
                    tabs.append(b)
                body.append(tabs)
            if view == 1:
                # Card 444f277b (Apple Books „Reihen“): each series once, its books in order behind a click.
                series = S.series_list(shown)
                if not series:
                    body.append(Gtk.Label(label=_("Keine Reihen"), xalign=0, css_classes=["dim"], margin_start=28, margin_top=12))
                else:
                    lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=10, selection_mode=Gtk.SelectionMode.NONE)
                    for name, books in series:
                        lst.append(self._series_row(name, books))
                    lst.connect("row-activated", lambda _lb, r: self.push(self.show_series(r.series_name)))
                    body.append(lst)
            elif view == 2:
                lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=10, margin_bottom=28, selection_mode=Gtk.SelectionMode.NONE)
                for name, books in S.author_list(shown):
                    lst.append(self._series_row(name, books, author=True))
                lst.connect("row-activated", lambda _lb, r: self.push(self.show_author(r.series_name)))
                body.append(lst)
            else:
                if podcasts:
                    body.append(self._spoken_heading(_("Sendungen")))
                grid = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, min_children_per_line=2, max_children_per_line=12,
                                   column_spacing=22, row_spacing=22, margin_start=28, margin_end=28, margin_top=10, margin_bottom=10, valign=Gtk.Align.START)
                for s in shown:
                    grid.append(self._show_tile(s, kind))
                body.append(grid)
            # Card 444f277b (Apple Books „Beendet“): the books heard to the end, at the bottom.
            finished = [] if podcasts or view != 0 else [s for s in shown if store.is_finished(s)]
            if finished:
                body.append(self._spoken_heading(_("Beendet")))
                lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_bottom=28, selection_mode=Gtk.SelectionMode.NONE)
                for s in finished:
                    lst.append(self._book_row(s, 0))
                body.append(lst)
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
            # The bar's room is there for every book, so the titles of a row stand level (it shows only while begun).
            bar = Gtk.ProgressBar(fraction=max(0.02, heard / total) if total else 0, css_classes=["book-progress"], margin_top=2)
            bar.set_opacity(1 if 0 < heard < total else 0)
            box.append(bar)
        series = S.series_line(show) if kind == "books" else None
        for text, css in ((show.title, "tile-title"), (series, "dim caption"), (line, "dim")):
            if not text:
                continue
            l = label(text, css); l.set_max_width_chars(1); l.set_hexpand(True); box.append(l)
        click = Gtk.GestureClick(); click.connect("released", lambda *_a: self.push(self.show_spoken(show.id, show.title, kind)))
        box.add_controller(click)
        if kind == "books":
            # Card 444f277b: right click – „Möchte ich hören“, „Beendet“ (Apple Books' menu on a book).
            right = Gtk.GestureClick(button=3)
            right.connect("pressed", lambda g, n, x, y: self._book_popup(box, show, x, y))
            box.add_controller(right)
        box.set_cursor(Gdk.Cursor.new_from_name("pointer"))
        return box

    # ---- card 444f277b (Apple Books): „Möchte ich hören“, „Beendet“, booklets ----

    def _book_actions(self, show, close):
        """The two actions on a book, as flat buttons in a column; close() after one is chosen."""
        store = self.app.spoken
        wanted, finished = store.is_wanted(show), store.is_finished(show)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)

        def redraw():
            f = getattr(self, "_spoken_redraw", None)
            if f:
                f()
            g = getattr(self, "_book_redraw", None)
            if g:
                g()

        def want():
            close(); store.set_wanted(self.server, show, not wanted)
            self.toast(_("Zu „Möchte ich hören“ hinzugefügt") if not wanted else _("Aus „Möchte ich hören“ entfernt")); redraw()

        def finish():
            close(); store.set_finished(self.server, show, not finished); redraw()
        def series():
            close(); self._series_dialog(show)
        actions = [(_("Aus „Möchte ich hören“ entfernen") if wanted else _("Zu „Möchte ich hören“ hinzufügen"), want),
                   (_("Als nicht beendet markieren") if finished else _("Als beendet markieren"), finish)]
        if hasattr(self.server, "set_series"):
            actions.insert(0, (_("Reihe bearbeiten"), series))      # card 5b566a07
        for text, act in actions:
            b = Gtk.Button(label=text, css_classes=["flat"]); b.get_child().set_xalign(0)
            b.connect("clicked", lambda *_a, act=act: act()); col.append(b)
        return col

    def _series_dialog(self, show):
        """Card 5b566a07: „Reihe bearbeiten“ – the series' name (the series there are as suggestions) and the volume; „Sichern“
        writes the book folder's tags, „Reihe entfernen“ takes them away."""
        from .window import run
        dlg = Adw.AlertDialog(heading=_("Reihe bearbeiten"), body=show.title)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        name = Gtk.Entry(text=show.series or "", placeholder_text=_("Name der Reihe"), activates_default=True)
        known = [n for n, _b in S.series_list((getattr(self, "_spoken_cache", {}) or {}).get("books") or [])]
        if known:
            store = Gtk.ListStore(str)
            for n in known:
                store.append([n])
            completion = Gtk.EntryCompletion(model=store, text_column=0, inline_completion=True, minimum_key_length=1)
            name.set_completion(completion)
        volume = Gtk.SpinButton.new_with_range(0, 999, 1)
        volume.set_value(show.volume or 0)
        row = Gtk.Box(spacing=8)
        row.append(Gtk.Label(label=_("Band"), css_classes=["dim"])); row.append(volume)
        box.append(name); box.append(row)
        others = [n for n in known if n != (show.series or "")][:6]
        if others:
            hints = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=False, max_children_per_line=6, column_spacing=6, row_spacing=6)
            for n in others:
                b = Gtk.Button(label=n, css_classes=["flat", "series-link"], halign=Gtk.Align.START)
                b.connect("clicked", lambda _b, n=n: name.set_text(n)); hints.append(b)
            box.append(hints)
        dlg.set_extra_child(box)
        dlg.add_response("cancel", _("Abbrechen"))
        if show.series:
            dlg.add_response("remove", _("Reihe entfernen")); dlg.set_response_appearance("remove", Adw.ResponseAppearance.DESTRUCTIVE)
        dlg.add_response("save", _("Sichern")); dlg.set_response_appearance("save", Adw.ResponseAppearance.SUGGESTED)
        dlg.set_default_response("save"); dlg.set_close_response("cancel")
        name.connect("changed", lambda e: dlg.set_response_enabled("save", bool(e.get_text().strip())))
        dlg.set_response_enabled("save", bool(name.get_text().strip()))

        def answered(_d, response):
            if response not in ("save", "remove"):
                return
            new = name.get_text().strip() if response == "save" else None
            vol = int(volume.get_value()) or None if new else None

            # At once (Michelle 26.11.): the page shows the new series from what is kept here; the server learns it behind.
            if getattr(self, "_hand_series", None) is None:
                self._hand_series = {}
            self._hand_series[show.id] = (new, vol)

            def again():
                # the book page anew from what is kept – only the top page, the way back stays
                self.nav.pop(); self.push(self.show_spoken(show.id, show.title, "books"))
            again()

            def done(result):
                if result == "ok":
                    self.toast(_("„{book}“ steht jetzt in der Reihe „{series}“.", book=show.title, series=new) if new
                               else _("„{book}“ gehört zu keiner Reihe mehr.", book=show.title))
                    return
                self._hand_series.pop(show.id, None); again()
                self.toast(_("Reihen kann nur ein Verwalter des Servers ändern.") if result == "not allowed"
                           else _("Die Reihe ließ sich nicht sichern. Ist der Server erreichbar?"))
            run(lambda: self.server.set_series(show.id, new, vol), done, lambda m: (self._hand_series.pop(show.id, None), again(), self.toast(m)))
        dlg.connect("response", answered)
        dlg.present(self)

    def _book_popup(self, widget, show, x, y):
        pop = Gtk.Popover(has_arrow=True)
        pop.set_child(self._book_actions(show, pop.popdown)); pop.set_parent(widget)
        rect = Gdk.Rectangle(); rect.x, rect.y, rect.width, rect.height = int(x), int(y), 1, 1
        pop.set_pointing_to(rect); pop.popup()

    def _book_more(self, show):
        """„•••“ on the book's page – the same actions."""
        more = Gtk.MenuButton(icon_name="view-more-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Mehr"))
        pop = Gtk.Popover()
        pop.connect("show", lambda p: p.set_child(self._book_actions(show, p.popdown)))
        more.set_popover(pop)
        return more

    def _blurb(self, text):
        """Card 7884e0cc (Olaf 26.11.): the blurb under the head – four lines, „Mehr“ shows all, „Weniger“ folds it again."""
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, margin_start=28, margin_end=28, margin_top=18)
        text_label = Gtk.Label(label=text, xalign=0, wrap=True, css_classes=["dim"], selectable=True)
        long = len(text) > 320 or text.count("\n") >= 4
        if long:
            text_label.set_lines(4); text_label.set_ellipsize(Pango.EllipsizeMode.END)
        box.append(text_label)
        if long:
            more = Gtk.Button(label=_("Mehr"), css_classes=["flat", "series-link"], halign=Gtk.Align.START)

            def toggle(*_a):
                closed = text_label.get_lines() == 4
                text_label.set_lines(-1 if closed else 4)
                text_label.set_ellipsize(Pango.EllipsizeMode.NONE if closed else Pango.EllipsizeMode.END)
                more.set_label(_("Weniger") if closed else _("Mehr"))
            more.connect("clicked", toggle)
            box.append(more)
        return box

    def _companions(self, show):
        """Card 444f277b (Apple Books „PDF ansehen“): the PDFs and EPUBs beside the book on the server (through the LiDio-Lader) –
        a click fetches one and opens it in the computer's viewer. Nothing shows when there are none or the Lader cannot tell."""
        from .window import run, PRIVAT
        holder = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        account = getattr(self, "account", None)
        if PRIVAT is None or not account or getattr(self.server, "kind", "") not in ("emby", "jellyfin"):
            return holder

        def show_list(files):
            if not files or holder.get_root() is None:
                return
            lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=16, selection_mode=Gtk.SelectionMode.NONE)
            for name, size in files:
                pdf = name.lower().endswith(".pdf")
                kind = _("Begleitheft") if pdf else _("Buch zum Mitlesen")
                row = Adw.ActionRow(title=GLib.markup_escape_text(os.path.splitext(name)[0]), activatable=True,
                                    subtitle=" · ".join((kind, "PDF" if pdf else "EPUB", GLib.format_size(size))))
                row.add_prefix(Gtk.Image(icon_name="accessories-dictionary-symbolic"))
                row.connect("activated", lambda _r, name=name, size=size: self._open_companion(show, name, size))
                lst.append(row)
            holder.append(lst)
        run(lambda: PRIVAT.companions(account, show.id), show_list, lambda _m: None)
        return holder

    def _open_companion(self, show, name, size):
        from .window import run, PRIVAT
        folder = os.path.join(GLib.get_user_cache_dir(), "lidio", "beilagen", show.id)
        os.makedirs(folder, exist_ok=True)
        target = os.path.join(folder, name.replace("/", "_"))

        def fetch():
            if os.path.isfile(target) and os.path.getsize(target) == size:
                return True
            return PRIVAT.fetch_companion(self.account, show.id, name, target)

        def opened(ok):
            if not ok:
                self.toast(_("Die Datei ließ sich nicht holen.")); return
            Gtk.FileLauncher.new(Gio.File.new_for_path(target)).launch(self, None, None, None)
        self.toast(_("Wird geöffnet …"))
        run(fetch, opened, lambda _m: self.toast(_("Die Datei ließ sich nicht holen.")))

    def show_spoken(self, show_id, title, kind):
        from .window import run, label, summary
        from .widgets import DownloadButton
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        work, kept = self._spoken_load(kind)

        def fill(shows):
            while (c := box.get_first_child()) is not None:
                box.remove(c)
            self._book_redraw = lambda: box.get_root() is not None and fill(shows)
            show = next((s for s in shows or [] if s.id == show_id), None)
            if show is None:
                box.append(Adw.StatusPage(icon_name="dialog-question-symbolic", title=_("Nicht mehr da"),
                                          description=_("Diese Sendung liegt nicht mehr auf dem Server.")))
                return
            store = self.app.spoken
            store.mark([e.track for e in show.episodes], book=kind == "books")
            head = Gtk.Box(spacing=24, margin_start=28, margin_end=28, margin_top=20)
            cover = Cover(200, 12)
            cid = show.cover_id or next((e.track.cover_id for e in show.episodes if e.track.cover_id), None)
            cover.show(self.server.cover_url(cid, 400) if cid else None)
            head.append(cover)
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, valign=Gtk.Align.END, hexpand=True)
            col.append(label(show.title, "large-title", wrap=True, lines=3))
            if show.author:
                col.append(label(show.author, "dim"))
            # Card 444f277b: the series, a click shows its books in order.
            line = S.series_line(show) if kind == "books" else None
            if line:
                link = Gtk.Button(label=line, css_classes=["flat", "series-link"], halign=Gtk.Align.START, tooltip_text=_("Reihe zeigen"))
                link.get_child().set_xalign(0)
                link.connect("clicked", lambda *_a, name=show.series: self.push(self.show_series(name)))
                col.append(link)
            row = Gtk.Box(spacing=12, margin_top=14)
            nxt = store.next(show)
            begun = nxt is not None and store.started(show.episodes[nxt])
            play = Gtk.Button(css_classes=["red-button"]); play.set_child(Gtk.Label(label=("▶  " + (_("Fortsetzen") if begun else _("Wiedergabe")))))
            play.connect("clicked", lambda *_a: self.play_spoken(show, nxt or 0, kind))
            play.set_sensitive(bool(show.episodes))
            row.append(play); row.append(Gtk.Box(hexpand=True))
            if getattr(self.server, "kind", "") != "local":
                d = DownloadButton(self, [e.track for e in show.episodes]); self._downloads.append(d); row.append(d)
            if kind == "books":
                row.append(self._book_more(show))
            col.append(row); head.append(col); box.append(head)
            if show.about:
                box.append(self._blurb(show.about))
            if kind == "books":
                # Card 444f277b: the booklet / the book to read along, when the book's folder has one.
                box.append(self._companions(show))
            single = show.episodes[0] if kind == "books" and len(show.episodes) == 1 else None
            if single is not None:
                # Card 675bbc17 (Olaf 26.11.: „damit man nicht ewig scrollen muss“): a book in one file shows its contents.
                contents = self._book_contents(show, single)
            else:
                contents = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=20, selection_mode=Gtk.SelectionMode.NONE)
                for i, e in enumerate(show.episodes):
                    contents.append(self._episode_row(show, i, e, kind, False))
            if kind == "books":
                # Card fa7c0a73: „Inhalt | Lesezeichen“ side by side, like the phone.
                stack = Gtk.Stack(transition_type=Gtk.StackTransitionType.CROSSFADE, vhomogeneous=False)
                stack.add_named(contents, "inhalt"); stack.add_named(self._bookmark_list(show), "lesezeichen")
                switch = Gtk.Box(css_classes=["linked"], halign=Gtk.Align.START, margin_start=28, margin_top=20)
                first = Gtk.ToggleButton(label=_("Inhalt"), active=True)
                second = Gtk.ToggleButton(label=_("Lesezeichen"), group=first)
                first.connect("toggled", lambda b: b.get_active() and stack.set_visible_child_name("inhalt"))
                second.connect("toggled", lambda b: b.get_active() and stack.set_visible_child_name("lesezeichen"))
                switch.append(first); switch.append(second)
                box.append(switch); box.append(stack)
                self.book_switch = (first, second)
            else:
                box.append(contents)
            total = sum(e.track.duration or 0 for e in show.episodes)
            box.append(label(S.minutes(total) if kind == "books" else summary(len(show.episodes), total), "dim caption"))
            box.get_last_child().set_margin_start(28); box.get_last_child().set_margin_top(10); box.get_last_child().set_margin_bottom(28)

        if kept is not None:
            fill(kept)
        else:
            box.append(Gtk.Spinner(spinning=True, margin_top=40, halign=Gtk.Align.CENTER))
        run(work, fill, lambda m: fill(kept) if kept is not None else (self.toast(m), fill([]))[0])
        return self._page(title, self._scroll(box))

    def _genre_bar(self, genres, total, chosen, choose):
        """Card 0ff92dca: „Alle“ and each genre with how many books; a click filters, a second click shows all again."""
        bar = Gtk.Box(spacing=8, margin_start=28, margin_end=28, margin_top=14)
        for g, n in [(None, total)] + genres:
            on = g == chosen
            b = Gtk.ToggleButton(active=on, css_classes=["pill", "genre-pill"] + (["suggested-action"] if on else []))
            inner = Gtk.Box(spacing=6)
            inner.append(Gtk.Label(label=g or _("Alle"))); inner.append(Gtk.Label(label=str(n), css_classes=["dim", "numeric"]))
            b.set_child(inner)
            b.update_property([Gtk.AccessibleProperty.LABEL], [ngettext("{genre}, {n} Buch", "{genre}, {n} Bücher", n, genre=g or _("Alle"))])
            b.connect("clicked", lambda _b, g=g, on=on: choose(None if on else g))
            bar.append(b)
            if on:
                chosen_button = b
        scroller = Gtk.ScrolledWindow(vscrollbar_policy=Gtk.PolicyType.NEVER, hscrollbar_policy=Gtk.PolicyType.AUTOMATIC, propagate_natural_height=True)
        scroller.set_child(bar)
        # Michelle 26.11.: the chosen capsule fully in view (once it is laid out).
        if chosen is not None:
            GLib.timeout_add(60, lambda: (self._show_capsule(scroller, bar, chosen_button), False)[1])
        return scroller

    @staticmethod
    def _show_capsule(scroller, bar, button, edge=16):
        """The chosen capsule fully in view, with room to the edge (Michelle 26.11.)."""
        if scroller.get_root() is None:
            return
        from gi.repository import Graphene
        ok, p = button.compute_point(bar, Graphene.Point())
        if not ok:
            return
        adj, width = scroller.get_hadjustment(), button.get_width()
        start, page = adj.get_value(), adj.get_page_size()
        if p.x - edge < start:
            adj.set_value(max(0, p.x - edge))
        elif p.x + width + edge > start + page:
            adj.set_value(min(adj.get_upper() - page, p.x + width + edge - page))

    def show_author(self, name):
        """Card 0ff92dca: the books of one author – the same list as a series' page."""
        return self.show_series(name, author=True)

    def _series_row(self, name, books, author=False):
        """Card 444f277b: a series in the list – the first book's cover, the name, how many books (card 0ff92dca: one book of a
        series says its volume; an author's row the same way)."""
        from .window import label
        count = _("1 Buch") if len(books) == 1 else _("{n} Bücher", n=len(books))
        if len(books) == 1 and not author and books[0].volume is not None:
            count = _("Band {n}", n=books[0].volume)
        h = Gtk.Box(spacing=12, margin_start=12, margin_end=12, margin_top=8, margin_bottom=8)
        c = Cover(56, 8)
        first = books[0]
        cid = first.cover_id or next((e.track.cover_id for e in first.episodes if e.track.cover_id), None)
        c.show(self.server.cover_url(cid, 112) if cid else None); h.append(c)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER, spacing=2)
        col.append(label(name, "title", wrap=True, lines=2)); col.append(label(count, "dim"))
        h.append(col)
        h.append(Gtk.Image(icon_name="go-next-symbolic", css_classes=["dim"]))
        row = Gtk.ListBoxRow(child=h, activatable=True)
        row.series_name = name
        row.update_property([Gtk.AccessibleProperty.LABEL], [f"{name}, {count}"])
        return row

    def show_series(self, name, author=False):
        """Card 444f277b (Apple Books „Reihen“): the books of a series in their order – „BAND n“, title, author · how far.
        Card 0ff92dca: with author=True the books of that author."""
        from .window import run, label
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        box.append(label(name, "large-title"))
        box.get_last_child().set_margin_start(28); box.get_last_child().set_margin_top(20); box.get_last_child().set_margin_bottom(8)
        body = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(body)
        work, kept = self._spoken_load("books")
        store = self.app.spoken

        def fill(shows):
            while (c := body.get_first_child()) is not None:
                body.remove(c)
            books = next((b for n, b in (S.author_list if author else S.series_list)(shows or []) if n == name), [])
            if not books:
                body.append(Adw.StatusPage(icon_name="dialog-question-symbolic", title=_("Nicht mehr da"),
                                           description=_("Von diesem Autor liegt nichts mehr auf dem Server.") if author else _("Diese Reihe liegt nicht mehr auf dem Server.")))
                return
            lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_bottom=28, selection_mode=Gtk.SelectionMode.NONE)
            for show in books:
                h = Gtk.Box(spacing=12, margin_start=12, margin_end=12, margin_top=8, margin_bottom=8)
                c = Cover(72, 8)
                cid = show.cover_id or next((e.track.cover_id for e in show.episodes if e.track.cover_id), None)
                c.show(self.server.cover_url(cid, 144) if cid else None); h.append(c)
                col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER, spacing=2)
                if author and show.series:
                    col.append(label(S.series_line(show).upper(), "dim caption-heading"))
                elif show.volume is not None:
                    col.append(label(_("Band {n}", n=show.volume).upper(), "dim caption-heading"))
                col.append(label(show.title, "title", wrap=True, lines=2))
                col.append(label(" · ".join(x for x in (show.author, store.progress_text(show)) if x), "dim"))
                h.append(col)
                row = Gtk.ListBoxRow(child=h, activatable=True)
                row.show_ = show
                lst.append(row)
            lst.connect("row-activated", lambda _lb, r: self.push(self.show_spoken(r.show_.id, r.show_.title, "books")))
            body.append(lst)

        if kept is not None:
            fill(kept)
        else:
            body.append(Gtk.Spinner(spinning=True, margin_top=40, halign=Gtk.Align.CENTER))
        run(work, fill, lambda m: fill(kept) if kept is not None else (self.toast(m), fill([]))[0])
        return self._page(name, self._scroll(box))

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
                store.mark([e.track], book=True); self.player.play(self.server, [e.track]); S.start_at(self.player, start)
            GLib.timeout_add(400, lambda: (build(), False)[1])
        lst.connect("row-activated", go)

        def arrived(track_id):
            if track_id == e.track.id and lst.get_root() is not None:
                build()
        S.CHAPTERS.listeners.append(arrived)
        build()
        return lst

    def _account_id(self):
        return (getattr(self, "account", None) or {}).get("id") or "-"

    def set_bookmark(self):
        """Card fa7c0a73: a bookmark at the place playing, at once – the text for the toast (None when nothing spoken plays)."""
        from .bookmarks import said
        t = self.player.current
        if t is None or not self.player.spoken():
            return None
        b = self.app.bookmarks.add(self._account_id(), self.server, t.id, int(self.player.position() * 1000))
        return _("{what} gesetzt", what=said(b))

    def _bookmark_list(self, show):
        """Card fa7c0a73: the book's bookmarks – where (and in which chapter), the note, the day; a click plays from there, the menu
        (right click or •••) writes the note or removes it. Synced with the server once when the page opens."""
        from .window import label
        from .bookmarks import clock, said
        marks_of = self.app.bookmarks
        acc, server = self._account_id(), self.server
        ids = [e.track.id for e in show.episodes]
        single = show.episodes[0] if len(show.episodes) == 1 else None
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)

        def where(b):
            if single is not None:
                chapters = S.chapter_list(S.CHAPTERS.of(server, single.track) or [], single.track.duration or 0)
                i = S.chapter_at(chapters, b.at / 1000)
                return chapters[i].title if 0 <= i < len(chapters) else None
            return next((e.track.title for e in show.episodes if e.track.id == b.track), None)

        def play(b):
            if self.player.current is not None and self.player.current.id == b.track:
                self.player.seek(b.at / 1000); return
            i = ids.index(b.track) if b.track in ids else -1
            if i < 0:
                return
            tracks = [e.track for e in show.episodes[i:]]
            self.app.spoken.mark(tracks, book=True); self.player.play(server, tracks); S.start_at(self.player, b.at / 1000)

        def build():
            while (c := box.get_first_child()) is not None:
                box.remove(c)
            marks = marks_of.of(acc, ids)
            if not marks:
                box.append(Adw.StatusPage(icon_name="user-bookmarks-symbolic", title=_("Keine Lesezeichen"),
                                          description=_("Im Player setzt das Lesezeichen-Symbol eins an der Stelle, die gerade läuft."),
                                          css_classes=["compact"]))
                return
            lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, margin_top=12, selection_mode=Gtk.SelectionMode.NONE)
            for b in marks:
                h = Gtk.Box(spacing=12, margin_start=12, margin_end=6, margin_top=8, margin_bottom=8)
                h.append(Gtk.Image(icon_name="user-bookmarks-symbolic", pixel_size=16, css_classes=["accent"], valign=Gtk.Align.CENTER))
                col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, spacing=2)
                w = where(b)
                col.append(label(" · ".join(x for x in (clock(b.at), w) if x), "title", wrap=True, lines=2))
                if b.note:
                    col.append(label(b.note, None, wrap=True, lines=3))
                col.append(label(datetime.date.fromtimestamp(b.made / 1000).strftime("%x") if b.made else "", "dim caption"))
                h.append(col)
                more = Gtk.MenuButton(icon_name="view-more-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Mehr"))
                more.set_popover(self._bookmark_menu(b, build))
                h.append(more)
                row = Gtk.ListBoxRow(child=h, activatable=True)
                row.bookmark = b
                row.update_property([Gtk.AccessibleProperty.LABEL], [", ".join(x for x in (said(b), w, b.note) if x)])
                right = Gtk.GestureClick(button=3)
                right.connect("pressed", lambda g, n, x, y, b=b, row=row: self._bookmark_popup(row, b, build, x, y))
                row.add_controller(right)
                lst.append(row)
            lst.connect("row-activated", lambda _l, r: play(r.bookmark))
            box.append(lst)

        def changed():
            if box.get_root() is not None:
                build()
        marks_of.listeners.append(changed)
        S.CHAPTERS.listeners.append(lambda _tid: changed())
        build()
        if hasattr(server, "bookmarks"):
            marks_of.run(lambda: marks_of.sync(acc, server))
        return box

    def _bookmark_menu(self, b, rebuild):
        pop = Gtk.Popover()
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        note = Gtk.Button(label=_("Notiz bearbeiten"), css_classes=["flat"]); note.get_child().set_xalign(0)
        note.connect("clicked", lambda *_a: (pop.popdown(), self._bookmark_note(b)))
        out = Gtk.Button(label=_("Entfernen"), css_classes=["flat", "destructive-text"]); out.get_child().set_xalign(0)
        out.connect("clicked", lambda *_a: (pop.popdown(), self.app.bookmarks.remove(self._account_id(), self.server, b)))
        col.append(note); col.append(out)
        pop.set_child(col)
        return pop

    def _bookmark_popup(self, row, b, rebuild, x, y):
        pop = self._bookmark_menu(b, rebuild)
        pop.set_parent(row)
        rect = Gdk.Rectangle(); rect.x, rect.y, rect.width, rect.height = int(x), int(y), 1, 1
        pop.set_pointing_to(rect); pop.popup()

    def _bookmark_note(self, b):
        """The note of a bookmark – „Notiz“, „Sichern“."""
        entry = Gtk.Entry(text=b.note, placeholder_text=_("Was hier passiert …"), activates_default=True)
        q = Adw.AlertDialog(heading=_("Notiz"))
        q.set_extra_child(entry)
        q.add_response("cancel", _("Abbrechen")); q.add_response("ok", _("Sichern"))
        q.set_response_appearance("ok", Adw.ResponseAppearance.SUGGESTED); q.set_default_response("ok"); q.set_close_response("cancel")
        q.connect("response", lambda _q, r: r == "ok" and self.app.bookmarks.set_note(self._account_id(), self.server, b, entry.get_text()))
        q.present(self)

    def play_spoken(self, show, index, kind):
        """An episode alone (podcasts) or the book from this chapter on – at the kept place."""
        if not show.episodes:
            return
        store = self.app.spoken
        e = show.episodes[index]
        tracks = [x.track for x in (show.episodes[index:] if kind == "books" else [e])]
        store.mark(tracks, book=kind == "books")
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
        # Card 444f277b: the jump as set – the symbol carries its number (lidio-skip-*-10/15/30/45/60-symbolic).
        from .spoken import skip_seconds
        b, f = skip_seconds(getattr(player, "skip_back", 15)), skip_seconds(getattr(player, "skip_forward", 15))
        return ((f"lidio-skip-back-{b}-symbolic", _("{n} Sekunden zurück", n=b)),
                (f"lidio-skip-forward-{f}-symbolic", _("{n} Sekunden vor", n=f)))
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


def bookmark_button(on_click, css=("flat",), size=16):
    """Card fa7c0a73: „Lesezeichen setzen“ – the ribbon; one click sets a bookmark at the place playing."""
    b = Gtk.Button(css_classes=list(css), valign=Gtk.Align.CENTER, tooltip_text=_("Lesezeichen setzen"))
    b.set_child(Gtk.Image(icon_name="bookmark-new-symbolic", pixel_size=size))
    b.update_property([Gtk.AccessibleProperty.LABEL], [_("Lesezeichen setzen")])
    b.connect("clicked", lambda *_a: on_click())
    return b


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


def end_words(player):
    """Michelle 26.11. (675bbc17): what the two „end“ rows are called – a book in one file ends as „des Buchs“, in many files each
    file is a chapter; made-up 15-min parts end as „des Teils“. (file end, chapter end)."""
    t = getattr(player, "current", None)
    book = t is not None and bool(getattr(player, "is_book", lambda _i: False)(t.id))
    if not book:
        file_end = _("Am Ende der Folge")
    else:
        # Other files of a book in the queue (not music autoplay put behind it): each file is a chapter.
        is_book = getattr(player, "is_book", lambda _i: False)
        more = any(x.id != t.id and is_book(x.id) for x in getattr(player, "queue", []) or [])
        file_end = _("Am Ende des Kapitels") if more else _("Am Ende des Buchs")
    chapters = []
    if t is not None:
        try:
            length = player.length() or t.duration or 0
        except Exception:       # noqa: BLE001 – no stream yet
            length = t.duration or 0
        chapters = S.chapter_list(S.CHAPTERS.known.get(t.id) or [], length)
    part_end = _("Am Ende des Teils") if chapters and chapters[0].part else _("Am Ende des Kapitels")
    return file_end, part_end


def _small(text):
    return text[:1].lower() + text[1:]


def sleep_said(timer):
    file_end, part_end = end_words(getattr(timer, "player", None))
    if timer.end_of_episode:
        return _("Schlaf-Timer: {when}", when=_small(file_end))
    if getattr(timer, "chapter_end", 0) > 0:
        return _("Schlaf-Timer: {when}", when=_small(part_end))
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
        self.file_row = row(_("Am Ende der Folge"), timer.at_end, lambda: timer.end_of_episode)
        pop.set_child(col); self.set_popover(pop)

        def showing(*_a):
            self.chapter_row.set_visible(bool(self.chapter_end and self.chapter_end()))
            # Card 675bbc17: „des Buchs“ / „des Kapitels“ / „des Teils“ for what plays now.
            file_end, part_end = end_words(getattr(timer, "player", None))
            self.file_row.get_child().get_last_child().set_label(file_end)
            self.chapter_row.get_child().get_last_child().set_label(part_end)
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
