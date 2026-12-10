"""The rest of the Android app's functions for the window (card da6a91d1): Start with mixes, genres, music on this computer,
the title context menu (like Music on the Mac), favourites, and playlists – new, add, remove, rename, delete, share."""
import os
import re
import random
import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gio, GLib, Gtk, Gdk

from .covers import Cover
from .widgets import shelf
from .i18n import _, ngettext, pgettext


def _label(text, css=None):
    from .window import label
    return label(text, css)


class GenresKept:
    """The genre tiles of a server, kept on disk (card f2c5617f): ~/.cache/lidio/genres-<server>.json, fresh for a day."""
    DAY = 24 * 3600

    @staticmethod
    def _path(server):
        import hashlib, os
        who = f"{type(server).__name__}|{getattr(server, 'base', getattr(server, 'address', ''))}|{getattr(server, 'user_id', '')}"
        base = os.path.join(os.environ.get("XDG_CACHE_HOME") or os.path.expanduser("~/.cache"), "lidio")
        return os.path.join(base, "genres-" + hashlib.md5(who.encode()).hexdigest()[:12] + ".json")

    @classmethod
    def read(cls, server):
        """(genres or None, fresh)."""
        import json, os, time
        from .servers import Genre
        try:
            with open(cls._path(server), encoding="utf-8") as f:
                d = json.load(f)
            return [Genre(g["id"], g["name"]) for g in d["genres"]], time.time() - d["at"] < cls.DAY
        except (OSError, ValueError, KeyError, TypeError):
            return None, False

    @classmethod
    def write(cls, server, genres):
        import json, os, time
        p = cls._path(server)
        try:
            os.makedirs(os.path.dirname(p), exist_ok=True)
            with open(p + ".teil", "w", encoding="utf-8") as f:
                json.dump({"at": time.time(), "genres": [{"id": g.id, "name": g.name} for g in genres]}, f, ensure_ascii=False)
            os.replace(p + ".teil", p)
        except OSError:
            pass


class MoreMixin:
    # ---------- actions for the context menus ----------
    def _install_actions(self):
        self._ctx = {"tracks": [], "playlist": None}
        for name, cb in [("t-play", lambda: self.player.play(self.server, self._ctx["tracks"])),
                         ("t-next", lambda: self._queue(self._ctx["tracks"], next_=True)),
                         ("t-last", lambda: self._queue(self._ctx["tracks"], next_=False)),
                         ("t-fav", self._toggle_favorite), ("t-album", self._go_album), ("t-artist", self._go_artist),
                         ("t-load", lambda: self.app.offline.download(self._ctx["tracks"])),
                         ("t-unload", lambda: self.ask_unload(self._ctx["tracks"])),
                         ("t-remove", self._remove_from_playlist), ("lcd-fav", self._lcd_favorite),
                         ("t-share", self._share), ("t-addmix", lambda: self.new_mixtape(self._ctx["tracks"])),
                         ("t-station", self._station), ("t-fewer", self._toggle_fewer), ("t-info", self._track_info),
                         ("t-cover", self._track_cover), ("t-savefile", self._save_file)]:
            a = Gio.SimpleAction.new(name, None); a.connect("activate", lambda a, p, cb=cb: cb()); self.add_action(a)
        add = Gio.SimpleAction.new("t-add", GLib.VariantType.new("s"))
        add.connect("activate", lambda a, p: self._add_to_playlist(p.get_string()))
        self.add_action(add)

    def _queue(self, tracks, next_):
        if not self.player.current:
            self.player.play(self.server, tracks); return
        (self.player.play_next if next_ else self.player.add)(list(tracks))
        self.toast((_("Spielt als Nächstes: ") if next_ else _("Spielt zuletzt: ")) + (tracks[0].title if len(tracks) == 1 else _("{count} Titel", count=len(tracks))))

    def track_menu(self, widget, x, y, tracks, playlist=None):
        """Right click on a title (or several): Music's context menu."""
        self._ctx = {"tracks": tracks, "playlist": playlist}
        t = tracks[0]
        off = self.app.offline
        m = Gio.Menu()
        s1 = Gio.Menu()
        s1.append(_("Als Nächstes spielen"), "win.t-next"); s1.append(_("Zuletzt spielen"), "win.t-last")
        m.append_section(None, s1)
        s2 = Gio.Menu()
        s2.append(_("Aus Lieblingstiteln entfernen") if t.favorite else _("Zu Lieblingstiteln"), "win.t-fav")
        add = Gio.Menu()
        new = Gio.Menu(); new.append(_("Neue Playlist …"), "win.t-add::"); add.append_section(None, new)
        mine = Gio.Menu()
        # Card 6088ff17: Mixtapes have their own entry below.
        for p in [p for p in getattr(self, "_playlists", []) if not getattr(p, "mixtape", False)][:60]:
            if not playlist or p.id != playlist.id:
                mine.append(p.name, f"win.t-add::{p.id}")
        add.append_section(None, mine)
        s2.append_submenu(_("Zur Playlist hinzufügen"), add)
        # Card b83d7561 (Olaf 13.10.2026): single titles onto a Mixtape, too – only the playlists led as Mixtapes, or a new one.
        if hasattr(self.server, "mark_mixtape"):
            mix = Gio.Menu()
            new = Gio.Menu(); new.append(_("Neues Mixtape …"), "win.t-addmix"); mix.append_section(None, new)
            mine = Gio.Menu()
            for p in [p for p in getattr(self, "_playlists", []) if getattr(p, "mixtape", False)][:60]:
                if not playlist or p.id != playlist.id:
                    mine.append(p.name, f"win.t-add::{p.id}")
            mix.append_section(None, mine)
            s2.append_submenu(_("Zum Mixtape hinzufügen"), mix)
        if playlist:
            s2.append(_("Aus Playlist entfernen"), "win.t-remove")
        m.append_section(None, s2)
        s3 = Gio.Menu()
        if getattr(self.server, "kind", "") == "local":
            pass
        elif all(off.has(x) for x in tracks):
            # Michelle 12.11.: say which copy goes – one kept because it was heard, or one loaded on purpose.
            heard = all(off.index.get(x.id, {}).get("heard") for x in tracks)
            s3.append(_("Gehörte Kopie entfernen") if heard else _("Von diesem Computer entfernen"), "win.t-unload")
        else:
            s3.append(_("Auf diesem Computer laden"), "win.t-load")
        m.append_section(None, s3)
        if len(tracks) == 1 and getattr(self.server, "kind", "") != "local":
            # Michelle 12.11. (second check, like Android's title menu): a station from here, this artist less, the album's cover,
            # what the title is.
            from . import fewer
            acc = (self.account or {}).get("id", "")
            s5 = Gio.Menu()
            s5.append(_("Sender starten"), "win.t-station")
            if t.artist:
                s5.append(_("{artist} wieder vorschlagen", artist=t.artist) if fewer.has(acc, t) else _("{artist} weniger vorschlagen", artist=t.artist), "win.t-fewer")
            if t.album_id and hasattr(self.server, "set_cover"):
                s5.append(_("Cover wählen …"), "win.t-cover")
            s5.append(_("Titelinfos"), "win.t-info")
            m.append_section(None, s5)
        if len(tracks) == 1:
            s4 = Gio.Menu()
            if t.album_id:
                s4.append(_("Zum Album"), "win.t-album")
            s4.append(_("Zum Interpreten"), "win.t-artist")
            if getattr(self.server, "kind", "") != "local":
                s4.append(_("Teilen – Link kopieren"), "win.t-share")
            # Michelle 12.11. (gap 43, Android's „Als Datei teilen“): the song itself as „Interpret - Titel.mp3“.
            s4.append(_("Als Datei speichern …"), "win.t-savefile")
            m.append_section(None, s4)
        pop = Gtk.PopoverMenu.new_from_model(m)
        pop.set_has_arrow(False); pop.set_parent(widget)
        r = Gdk.Rectangle(); r.x, r.y, r.width, r.height = int(x), int(y), 1, 1
        pop.set_pointing_to(r)
        pop.connect("closed", lambda p: GLib.idle_add(lambda: (p.unparent(), False)[1]))
        pop.popup()

    def _share(self):
        """Card 287d55cf: the link goes to the clipboard – paste it into Signal & Co.; there it opens LiDio and plays."""
        from .share import Shared
        from .window import run
        t, acc, server = self._ctx["tracks"][0], self.account, self.server
        run(lambda: self.app.share_id(acc, server), lambda sid: (self.get_clipboard().set(Shared(sid, t.id, t.title, t.artist, t.album).text()),
                                                                 self.toast(_("Link kopiert – zum Beispiel in Signal einfügen"))), self.toast)

    def _toggle_favorite(self, tracks=None):
        tracks = tracks or self._ctx["tracks"]
        on = not tracks[0].favorite
        server = self.server

        def work():
            for t in tracks:
                server.set_favorite(t, on)

        def done(_a):
            for t in tracks:
                t.favorite = on
            cur = self.player.current
            if cur and any(t.id == cur.id for t in tracks):
                cur.favorite = on
            self._refresh_rows(); self._sync_lcd_star()
            self.toast(_("Zu Lieblingstiteln hinzugefügt") if on else _("Aus Lieblingstiteln entfernt"))
        from .window import run
        run(work, done, self.toast)

    def _lcd_favorite(self):
        if self.player.current:
            self._toggle_favorite([self.player.current])

    def _sync_lcd_star(self):
        t = self.player.current
        # Card af556d77: a station has no ★ (its heart is on the radio page).
        self.lcd_star.set_visible(bool(t) and not self.player.live())
        if hasattr(self, "lcd_rec"):
            self.sync_rec_button()
        on = bool(t and t.favorite)
        self.lcd_star.set_icon_name("starred-symbolic" if on else "non-starred-symbolic")
        self.lcd_star.set_tooltip_text(_("Aus Lieblingstiteln entfernen") if on else _("Zu Lieblingstiteln"))
        (self.lcd_star.add_css_class if on else self.lcd_star.remove_css_class)("favorite")
        if getattr(self, "now", None) is not None:
            self.now.sync_star()

    def _go_album(self):
        t = self._ctx["tracks"][0]
        if t.album_id:
            self.push(self.album_page(t.album_id))

    def _go_artist(self):
        self.open_credit(self._ctx["tracks"][0].artist)

    def open_credit(self, credit, artist_id=None):
        """Card a2888dc6: a credit with several artists ("Michael Jackson & Janet Jackson") asks which of them, like Apple Music;
        otherwise (one artist, or a band whose parts aren't artists here) the credit's own page as before."""
        from .window import run
        from . import credits
        credit = (credit or "").strip()

        def single():
            if artist_id:
                self.push(self.artist_page(artist_id))
                return
            parts = credits.names(credit)

            def found(r):
                a = next((a for a in r.artists if a.name.lower() == credit.lower()), None)
                if a is None and len(parts) > 1:
                    run(lambda: self.server.search(parts[0]), lambda r2: show(r2, parts[0]), self.toast)
                else:
                    show(r, credit, a)

            def show(r, name, a=None):
                a = a or next((a for a in r.artists if a.name.lower() == name.lower()), (r.artists or [None])[0])
                if a:
                    self.push(self.artist_page(a.id))
                else:
                    self.toast(_("„{name}“ nicht als Interpret gefunden.", name=name))
            run(lambda: self.server.search(credit), found, self.toast)

        def choose(found):
            if not found:
                single()
                return
            d = Adw.AlertDialog(heading=credit)
            for i, a in enumerate(found):
                d.add_response(str(i), a.name)
            # Only some parts are artists of their own (Michelle 13.10.2026: "Electric Callboy, FiNCH"): the credit, too.
            if len(found) < len(credits.names(credit)):
                d.add_response("whole", credit)
            d.add_response("cancel", _("Abbrechen")); d.set_close_response("cancel")
            d.connect("response", lambda d, r: single() if r == "whole" else
                      self.push(self.artist_page(found[int(r)].id)) if r != "cancel" else None)
            d.present(self)
        if len(credits.names(credit)) > 1:
            run(lambda: credits.credited_artists(self.server, credit), choose, self.toast)
        else:
            single()

    # ---------- playlists ----------
    def _ask_name(self, heading, initial, button, then):
        d = Adw.AlertDialog(heading=heading)
        entry = Gtk.Entry(text=initial, activates_default=True, placeholder_text=_("Name der Playlist"))
        d.set_extra_child(entry)
        d.add_response("cancel", _("Abbrechen")); d.add_response("ok", button)
        d.set_default_response("ok"); d.set_close_response("cancel")
        d.set_response_appearance("ok", Adw.ResponseAppearance.SUGGESTED)
        entry.connect("changed", lambda e: d.set_response_enabled("ok", bool(e.get_text().strip())))
        d.set_response_enabled("ok", bool(initial.strip()))
        d.connect("response", lambda d, r: then(entry.get_text().strip()) if r == "ok" and entry.get_text().strip() else None)
        d.present(self)
        entry.grab_focus()

    def new_playlist(self, tracks=None):
        from .window import run
        tracks = tracks or []

        def make(name):
            def done(p):
                self.toast(_("Playlist „{name}“ angelegt", name=name) + (_(" mit {count} Titeln", count=len(tracks)) if tracks else ""))
                self.reload_playlists(select=p.id)
            run(lambda: self.server.create_playlist(name, tracks), done, self.toast)
        self._ask_name(_("Neue Playlist"), "", _("Anlegen"), make)

    def new_mixtape(self, tracks):
        """Card b83d7561: a new Mixtape with these titles – a playlist, marked as Mixtape on the server."""
        from .window import run

        def make(name):
            def done(p):
                self.toast(_("Mixtape „{name}“ angelegt", name=name) + (_(" mit {count} Titeln", count=len(tracks)) if tracks else ""))
                self.reload_playlists(select=p.id)
            run(lambda: (lambda made: (self.server.mark_mixtape(made.id), made)[1])(self.server.create_playlist(name, tracks)), done, self.toast)
        self._ask_name(_("Neues Mixtape"), "", _("Anlegen"), make)

    def _add_to_playlist(self, playlist_id):
        tracks = self._ctx["tracks"]
        if not playlist_id:
            self.new_playlist(tracks); return
        from .window import run
        name = next((p.name for p in self._playlists if p.id == playlist_id), "Playlist")
        server = self.server

        def add(these):
            run(lambda: server.add_to_playlist(playlist_id, these),
                lambda _a: self.toast(_("Zu „{name}“ hinzugefügt", name=name) + (_(" ({count} Titel)", count=len(these)) if len(these) > 1 else "")), self.toast)

        def check(have):
            # Michelle 12.11. (like Android): already in it – asked first, „Trotzdem hinzufügen“ or only the new ones.
            def same(a, b):
                return a.id == b.id or (a.title.lower() == b.title.lower() and a.artist.lower() == b.artist.lower())
            dup = [t for t in tracks if any(same(t, h) for h in have)]
            if not dup:
                return add(tracks)
            d = Adw.AlertDialog(heading=_("Bereits vorhanden"),
                                body=(_("„{title}“ ist bereits in dieser Playlist.", title=dup[0].title) if len(tracks) == 1
                                      else _("{n} der Titel sind bereits in „{name}“.", n=len(dup), name=name)))
            d.add_response("nein", _("Nicht hinzufügen")); d.add_response("ja", _("Trotzdem hinzufügen")); d.set_close_response("nein")
            rest = [t for t in tracks if t not in dup]
            d.connect("response", lambda _d, r: add(tracks) if r == "ja" else (add(rest) if rest else None))
            d.present(self)
        run(lambda: server.playlist(playlist_id)[1], check, lambda _m: add(tracks))

    def _station(self):
        """„Sender starten“: this title, then similar music without end (Autoplay on)."""
        from .window import run
        from . import fewer
        t, server, acc = self._ctx["tracks"][0], self.server, (self.account or {}).get("id", "")
        run(lambda: fewer.filter_(acc, [x for x in server.similar(t, 30) if x.id != t.id]),
            lambda more: (self.player.play(server, [t] + more), setattr(self.player, "autoplay", True), self.toast(_("Sender zu „{title}“", title=t.title))),
            self.toast)

    def _toggle_fewer(self):
        from . import fewer
        t, acc = self._ctx["tracks"][0], (self.account or {}).get("id", "")
        on = not fewer.has(acc, t)
        fewer.set_(acc, t, on)
        self.toast(_("{artist} kommt nicht mehr in Mixen, Sendern und Autoplay.", artist=t.artist) if on
                   else _("{artist} kommt wieder in Mixen und Autoplay.", artist=t.artist))

    def _track_cover(self):
        t = self._ctx["tracks"][0]
        target = type("Item", (), {"id": t.album_id, "name": t.album or t.title, "item_kind": "album"})()
        self.cover_dialog(target)

    def _save_file(self):
        """The title as a file wherever one wants it – the copy on this computer if there is one, else the server's file."""
        import shutil
        from .window import run
        t = self._ctx["tracks"][0]
        local = self.app.offline.path(t)
        ext = os.path.splitext(local)[1] if local else ""
        name = re.sub(r'[\\/:*?"<>|]+', "_", f"{t.artist} - {t.title}").strip(" .") + ext
        server = self.server

        def chosen(d, res):
            try:
                target = d.save_finish(res).get_path()
            except Exception:      # noqa: BLE001 – cancelled
                return

            def work():
                if local and os.path.exists(local):
                    shutil.copyfile(local, target); return target
                import urllib.request
                with urllib.request.urlopen(urllib.request.Request(server.download_url(t)), timeout=30) as r, open(target + ".teil", "wb") as f:
                    shutil.copyfileobj(r, f, 1024 * 1024)
                    kind = (r.headers.get("Content-Type") or "").split(";")[0].strip()
                final = target
                if not os.path.splitext(target)[1]:
                    final = target + {"audio/mpeg": ".mp3", "audio/flac": ".flac", "audio/x-flac": ".flac", "audio/mp4": ".m4a",
                                      "audio/ogg": ".ogg", "audio/opus": ".opus"}.get(kind, "")
                os.replace(target + ".teil", final)
                return final
            run(work, lambda path: self.toast(_("Gespeichert: {name}", name=os.path.basename(path))), self.toast)
        Gtk.FileDialog(title=_("Als Datei speichern"), initial_name=name).save(self, None, chosen)

    def _track_info(self):
        """„Titelinfos“ like Android: name, artist, album, number, year, length, format, size, where it is."""
        t = self._ctx["tracks"][0]
        off = self.app.offline
        here = off.has(t)
        rows = [(pgettext("Titelinfo", "Titel"), t.title), (_("Interpret"), t.artist)]
        if t.album:
            rows.append((_("Album"), t.album))
        if t.number:
            rows.append((_("Nummer"), f"{t.disc}-{t.number}" if (t.disc or 1) > 1 else str(t.number)))
        if t.year:
            rows.append((_("Jahr"), str(t.year)))
        if t.duration:
            from .window import clock
            rows.append((_("Dauer"), clock(t.duration)))
        e = off.index.get(t.id)
        if e and e.get("file"):
            rows.append((_("Format"), os.path.splitext(e["file"])[1].lstrip(".").upper()))
            if e.get("size"):
                rows.append((_("Größe"), _("{value:.0f} MB", value=e["size"] / 1e6)))
        where = [_("auf diesem Computer")] if here else []
        if getattr(self.server, "kind", "") not in ("local", "web"):
            where.append(_("auf dem Server"))
        if str(t.id).startswith("http"):
            where.append(_("im Netz"))
        rows.append((_("Liegt"), ", ".join(where)))
        d = Adw.Dialog(title=_("Titelinfos"), content_width=420)
        tv = Adw.ToolbarView(); tv.add_top_bar(Adw.HeaderBar())
        page = Adw.PreferencesPage(); g = Adw.PreferencesGroup(); page.add(g)
        for k, v in rows:
            g.add(Adw.ActionRow(title=k, subtitle=v or "–", use_markup=False, subtitle_selectable=True, css_classes=["property"]))
        tv.set_content(page); d.set_child(tv); d.present(self)

    def ask_unload(self, tracks, name=None):
        """Olaf 12.11.: taking titles off this computer only after a question (the tick no longer does it)."""
        d = Adw.AlertDialog(heading=_("Von diesem Computer entfernen?"),
                            body=(_("„{name}“ bleibt auf dem Server und lässt sich jederzeit wieder laden.", name=name) if name
                                  else _("Die Titel bleiben auf dem Server und lassen sich jederzeit wieder laden.")))
        d.add_response("nein", _("Abbrechen")); d.add_response("weg", _("Entfernen"))
        d.set_response_appearance("weg", Adw.ResponseAppearance.DESTRUCTIVE); d.set_close_response("nein")
        d.connect("response", lambda _d, r: self.app.offline.remove(tracks) if r == "weg" else None)
        d.present(self)

    def _remove_from_playlist(self):
        from .window import run
        p, tracks = self._ctx["playlist"], self._ctx["tracks"]
        if not p:
            return
        server = self.server

        def work():
            # Where they stood, for „Widerrufen“ (Michelle 12.11., gap 5).
            try:
                whole = server.playlist(p.id)[1]
                ids = {getattr(t, "entry_id", None) or t.id for t in tracks}
                placed = [(i, t) for i, t in enumerate(whole) if (getattr(t, "entry_id", None) or t.id) in ids]
            except Exception:      # noqa: BLE001
                placed = [(10 ** 6, t) for t in tracks]
            server.remove_from_playlist(p.id, tracks)
            return placed

        def again(placed):
            back = getattr(server, "put_back", None)
            run(lambda: back(p.id, placed) if back else server.add_to_playlist(p.id, [t for _i, t in placed]),
                lambda _a: (self.toast(_("Wieder in der Playlist")), self.nav.replace([self.playlist_page(p.id, p.name)])), self.toast)

        def done(placed):
            t = Adw.Toast(title=ngettext("{n} Titel aus der Playlist entfernt", "{n} Titel aus der Playlist entfernt", len(placed)),
                          button_label=_("Widerrufen"), timeout=6, use_markup=False)
            t.connect("button-clicked", lambda *_a: again(placed))
            self.toasts.add_toast(t)
            self.nav.replace([self.playlist_page(p.id, p.name)])
        run(work, done, self.toast)

    def reload_playlists(self, select=None):
        from .window import run

        def done(lists):
            self._fill_sidebar(lists)
            if select:
                for i in range(200):
                    row = self.sidebar.get_row_at_index(i)
                    if row is None:
                        break
                    if isinstance(row.key, tuple) and row.key[1] == select:
                        self.sidebar.select_row(row); break
        run(self.server.playlists, done, self.toast)

    def _heard_page(self, box):
        from . import history
        from .window import PRIVAT, PRIVAT_UI
        acc = (self.account or {}).get("id", "")
        items = history.tracks(acc)
        if not items:
            box.append(Adw.StatusPage(icon_name="document-open-recent-symbolic", title=_("Noch nichts gehört"),
                                      description=_("Hier steht, was du zuletzt gehört hast – das Neueste oben.")))
            return self._page(_("Geladen"), self._scroll(box))
        clear = Gtk.Button(label=_("Verlauf löschen"), css_classes=["flat", "destructive-text"], halign=Gtk.Align.START, margin_start=22)

        def ask(*_a):
            d = Adw.AlertDialog(heading=_("Verlauf löschen?"), body=_("„Zuletzt gehört“ wird leer. Geladene Titel bleiben auf diesem Computer."))
            d.add_response("cancel", _("Abbrechen")); d.add_response("del", _("Verlauf löschen"))
            d.set_response_appearance("del", Adw.ResponseAppearance.DESTRUCTIVE); d.set_close_response("cancel")
            d.connect("response", lambda d, r: (history.clear(acc), self.nav.replace([self.downloaded_page(True)])) if r == "del" else None)
            d.present(self)
        clear.connect("clicked", ask)
        # Michelle 12.11.: ONE list, newest on top – a title from the net only told apart by its place symbols, like Android.
        shown = [t for t in items if PRIVAT or not history.from_net(t)]
        source = history.Mixed(self.server, PRIVAT.WEB) if PRIVAT else self.server
        row = Gtk.Box(spacing=12, margin_top=14)
        for text, shuffled in ((_("▶  Wiedergabe"), False), (_("⤮  Zufall"), True)):
            b = Gtk.Button(css_classes=["red-button"], sensitive=bool(shown)); b.set_child(Gtk.Label(label=text))
            b.connect("clicked", lambda *_a, s=shuffled: self.player.play(source, shown, shuffled=s)); row.append(b)
        box.append(self._wrap(row))
        lst = Gtk.ListBox(css_classes=["tracklist"], selection_mode=Gtk.SelectionMode.SINGLE, margin_start=28, margin_end=28)
        lst.set_activate_on_single_click(False)
        from .widgets import Where
        for i, t in enumerate(shown):
            r = Gtk.ListBoxRow(); r.index = i; r.track = t
            h = Gtk.Box(spacing=12)
            c = Cover(40, 4); c.show(source.cover_url(t.cover_id, 80) if t.cover_id else None); h.append(c)
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
            col.append(_label(t.title, "title"))
            sub = Gtk.Box(spacing=6); col.append(sub); h.append(col)
            if history.from_net(t):
                places = PRIVAT_UI.load_button(self, t)
            else:
                places = Where(self.app.offline, t, lambda: self.server, net=None if PRIVAT else "absent")
            places.add_css_class("compact"); sub.append(places)
            sub.append(_label(t.artist + (f" · {t.album}" if t.album else ""), "dim caption"))
            r.set_child(h); lst.append(r)
        lst.connect("row-activated", lambda _l, r: self.player.play(source, shown, r.index))
        box.append(lst)
        box.append(clear)
        box.append(Gtk.Box(height_request=30))
        return self._page(_("Geladen"), self._scroll(box))

    def hidden_playlists_dialog(self):
        """Olaf 12.11.: the playlists taken out of this user's library – still there for the others; a click brings one back."""
        from .window import run
        d = Adw.Dialog(title=_("Aus der Mediathek entfernt"), content_width=420)
        tv = Adw.ToolbarView(); tv.add_top_bar(Adw.HeaderBar())
        page = Adw.PreferencesPage(); tv.set_content(page); d.set_child(tv)
        group = Adw.PreferencesGroup(description=_("Für andere sind sie weiter da. Antippen holt sie zurück.")); page.add(group)
        d.present(self)

        def show(hidden):
            if not hidden:
                group.set_description(_("Du hast keine Playlist aus deiner Mediathek entfernt.")); return
            for pid, name in hidden.items():
                row = Adw.ActionRow(title=name, use_markup=False, activatable=True)
                back = Gtk.Button(label=_("Zurückholen"), valign=Gtk.Align.CENTER, css_classes=["flat"])
                row.add_suffix(back)

                def again(*_a, pid=pid, name=name, row=row):
                    run(lambda: self.server.hide_playlist(pid, name, hidden=False),
                        lambda _r: (group.remove(row), self.toast(_("„{name}“ ist wieder in deiner Mediathek.", name=name)), self.reload_playlists()), self.toast)
                back.connect("clicked", again); row.connect("activated", again)
                group.add(row)
        run(self.server.hidden_playlists, show, self.toast)

    def playlists_page(self):
        """Michelle 12.11. (gap 8, like Android's playlist page): all playlists as tiles – cover, name, count – with „+“ for a new
        one; a right click gives the playlist's menu."""
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        top = Gtk.Box(margin_start=28, margin_end=28, margin_top=20, margin_bottom=8)
        top.append(_label(_("Playlists"), "large-title")); top.append(Gtk.Box(hexpand=True))
        new = Gtk.Button(icon_name="list-add-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Neue Playlist …"))
        new.update_property([Gtk.AccessibleProperty.LABEL], [_("Neue Playlist …")])
        new.connect("clicked", lambda *_a: self.new_playlist())
        top.append(new); box.append(top)
        lists = sorted(self._playlists, key=lambda p: p.name.casefold())
        # Card cfbba4ad (like Android): „Nur Favoriten“ – the playlists with a ★; the page is built anew when it changes.
        if self.can_favorite("playlist"):
            fav = self._fav_filter("playlists-nur-favoriten", lambda _on: self.show_page("playlists"))
            fav.set_margin_end(8); top.insert_child_after(fav, top.get_first_child().get_next_sibling())
            if fav.get_active():
                ids = (getattr(self, "_fav", None) or {}).get("ids")
                if ids is None or self._fav.get("server") is not self.server:
                    # Built anew only while this page is still the one shown.
                    self.favorite_ids(lambda _ids: box.get_root() is not None and self.show_page("playlists"))
                    ids = set()
                lists = [p for p in lists if p.id in ids]
                if not lists:
                    box.append(Adw.StatusPage(icon_name="starred-symbolic", title=_("Noch keine Lieblingsplaylists"),
                                              description=_("Tippe oben auf der Seite einer Playlist auf ★.")))
        if not lists and not (self.can_favorite("playlist") and self.app._setting("playlists-nur-favoriten", False)):
            box.append(Adw.StatusPage(icon_name="view-list-symbolic", title=_("Noch keine Playlists"),
                                      description=_("„+“ oben legt eine an, oder ein Titel per Rechtsklick → „Zur Playlist hinzufügen“.")))
        grid = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, max_children_per_line=8, min_children_per_line=2,
                           column_spacing=16, row_spacing=16, margin_start=28, margin_end=28, margin_bottom=28, valign=Gtk.Align.START)
        for p in lists:
            tile = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, width_request=170)
            c = Cover(170, 8)
            c.show("mixtape:" + p.name if getattr(p, "mixtape", False) and not getattr(p, "own_cover", False) else
                   self.server.cover_url(p.cover_id, 360) if p.cover_id else None)
            tile.append(c)
            name = _label(p.name, "tile-title"); name.set_max_width_chars(1); name.set_hexpand(True); name.set_ellipsize(3); tile.append(name)
            tile.append(_label(ngettext("{n} Titel", "{n} Titel", p.count or 0) if p.count else (_("Mixtape") if getattr(p, "mixtape", False) else ""), "dim"))
            click = Gtk.GestureClick(); click.connect("released", lambda *_a, p=p: self.push(self.playlist_page(p.id, p.name)))
            tile.add_controller(click); tile.set_cursor(Gdk.Cursor.new_from_name("pointer"))
            menu = Gtk.GestureClick(button=3)
            menu.connect("pressed", lambda g, n, x, y, tile=tile, p=p: self._side_menu(tile, p, x, y))
            tile.add_controller(menu)
            grid.append(tile)
        box.append(grid)
        return self._page(_("Playlists"), self._scroll(box))

    def mixtapes_page(self):
        """Card c9b15c67: the playlists led as Mixtapes – shared or just for oneself; "+" makes a new one."""
        from .window import run
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        top = Gtk.Box(margin_start=28, margin_end=28, margin_top=20, margin_bottom=8)
        top.append(_label(_("Mixtapes"), "large-title")); top.append(Gtk.Box(hexpand=True))
        new = Gtk.Button(icon_name="list-add-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Neues Mixtape"))
        new.connect("clicked", lambda *_a: self._ask_name(_("Neues Mixtape"), "", _("Anlegen"), lambda n: run(
            lambda: (lambda made: (self.server.mark_mixtape(made.id), made)[1])(self.server.create_playlist(n, [])),
            lambda made: (self.toast(_("Mixtape „{name}“ angelegt – Titel per Rechtsklick → Zur Playlist hinzufügen.", name=n)),
                          self.reload_playlists(select=made.id), self.show_page("mixtapes")), self.toast)))
        top.append(new)
        box.append(top)
        lst = Gtk.ListBox(css_classes=["tracklist"], selection_mode=Gtk.SelectionMode.NONE, margin_start=28, margin_end=28)
        box.append(lst)
        mixtapes = [p for p in self._playlists if getattr(p, "mixtape", False)]
        if not mixtapes:
            # Card 77d30692: like „Geladen“ – symbol, heading, how one comes about.
            box.append(Adw.StatusPage(icon_name="lidio-cassette-symbolic", title=_("Noch keine Mixtapes"),
                                      description=_("„+“ oben legt eins an, oder eine Playlist über ••• → „Als Mixtape führen“.")))
        for p in mixtapes:
            row = Gtk.ListBoxRow(); row.p = p
            h = Gtk.Box(spacing=12, margin_top=6, margin_bottom=6)
            c = Cover(48, 6); c.show("mixtape:" + p.name if not getattr(p, "own_cover", False) else self.server.cover_url(p.cover_id, 120) if p.cover_id else None); h.append(c)
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, valign=Gtk.Align.CENTER, hexpand=True)
            col.append(_label(p.name, "title"))
            sub = Gtk.Box(spacing=4)
            sub.append(Gtk.Image.new_from_icon_name("lidio-cassette-symbolic")); sub.append(_label(_("Mixtape"), "dim caption"))
            col.append(sub); h.append(col)
            row.set_child(h); lst.append(row)
        lst.set_activate_on_single_click(True)
        lst.connect("row-activated", lambda l, r: self.push(self.playlist_page(r.p.id, r.p.name)))
        return self._page(_("Mixtapes"), self._scroll(box))

    def _add_music_search(self, q):
        """Card a6ffa818: titles by title, artist or album – a server that has no own way answers with its search."""
        f = getattr(self.server, "add_music_search", None)
        return f(q) if f else self.server.search(q).tracks

    def add_music_dialog(self, p):
        """Card eea4ee65 (desktop too – Olaf: „am Desktop sehe ich nicht, wie ich Musik dem Mixtape hinzufüge“): search the own
        library, without a word the favourites and what came in lately; the button adds at once and turns into a tick."""
        from .window import run, clock
        dlg = Adw.Dialog(title=_("Musik hinzufügen"), content_width=560, content_height=640)
        tv = Adw.ToolbarView(); tv.add_top_bar(Adw.HeaderBar())
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10, margin_start=18, margin_end=18, margin_bottom=14)
        col.append(_label(_("zu „{name}“", name=p.name), "dim"))
        entry = Gtk.SearchEntry(placeholder_text=_("Interpreten, Alben, Titel")); col.append(entry)
        lst = Gtk.ListBox(css_classes=["tracklist"], selection_mode=Gtk.SelectionMode.NONE)
        sc = Gtk.ScrolledWindow(vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER); sc.set_child(lst); col.append(sc)
        tv.set_content(col); dlg.set_child(tv)
        icon = "lidio-cassette-add-symbolic" if getattr(p, "mixtape", False) else "list-add-symbolic"
        added = set()
        from .importing import without_duplicates
        from .player import Sample
        # Card 4521aad4: a click on the row hears the title for a moment (once more: stop); the button adds it.
        sample = Sample(self.player)
        signs = {}

        def shown():
            for tid, sign in signs.items():
                sign.set_visible(tid == sample.playing)
        sample.on_change = shown

        def fill(tracks):
            while (r := lst.get_first_child()) is not None:
                lst.remove(r)
            signs.clear()
            if not tracks and entry.get_text().strip():
                # Card a6ffa818: an empty search says so, like the search page.
                lst.append(Gtk.ListBoxRow(child=_label(_("Auf deinem Server nichts zu „{q}“.", q=entry.get_text().strip()), "dim"), activatable=False))
            for t in without_duplicates(tracks)[:80]:
                h = Gtk.Box(spacing=10, margin_top=4, margin_bottom=4)
                c = Cover(40, 4); c.show(self.server.cover_url(t.cover_id, 80) if t.cover_id else None)
                ov = Gtk.Overlay(child=c, valign=Gtk.Align.CENTER)
                sign = Gtk.Image(icon_name="media-playback-pause-symbolic", css_classes=["sample-sign"], visible=t.id == sample.playing)
                ov.add_overlay(sign); signs[t.id] = sign; h.append(ov)
                info = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
                info.append(_label(t.title, "title")); info.append(_label(t.artist, "dim caption")); h.append(info)
                b = Gtk.Button(icon_name="object-select-symbolic" if t.id in added else icon, css_classes=["flat", "circular"],
                               valign=Gtk.Align.CENTER, sensitive=t.id not in added, tooltip_text=_("Hinzufügen"))

                def add(w, t=t):
                    w.set_sensitive(False); added.add(t.id)
                    run(lambda: self.server.add_to_playlist(p.id, [t]),
                        lambda _r: w.set_icon_name("object-select-symbolic"),
                        lambda m: (added.discard(t.id), w.set_sensitive(True), self.toast(_("„{title}“ ließ sich nicht hinzufügen.", title=t.title))))
                b.connect("clicked", add); h.append(b)
                row = Gtk.ListBoxRow(child=h, tooltip_text=_("Klicken zum Vorhören")); row.t = t
                lst.append(row)

        def start():
            def work():
                out = []
                for f in (lambda: self.server.favorites(), lambda: self.server.tracks(40)):
                    try:
                        out += f()
                    except Exception:      # noqa: BLE001
                        pass
                return out
            run(work, fill, self.toast)
        timer = {"id": None}

        def changed(e):
            if timer["id"]:
                GLib.source_remove(timer["id"])
            q = e.get_text().strip()
            timer["id"] = GLib.timeout_add(300, lambda: (timer.update(id=None), run(lambda: self._add_music_search(q), fill, self.toast) if q else start(), False)[2])
        entry.connect("search-changed", changed)
        lst.set_activate_on_single_click(True)
        lst.connect("row-activated", lambda _l, r: sample.toggle(self.server, r.t, self.toast))

        def closed(*_a):
            sample.on_change = None; sample.stop()
            if added:
                self.push(self.playlist_page(p.id, p.name))
        dlg.connect("closed", closed)
        start()
        dlg.present(self)

    def share_mixtape(self, p, tracks):
        """Card c9b15c67: the playlist as a link – copied, ready to paste into Signal & Co. Everyone on this server may add to it
        (Olaf: „alle Nutzer sollen dem Mixtape beitragen können“), and it is led as a Mixtape."""
        from .window import run
        from .share import SharedList

        def work():
            try:
                s = self.server.sharing(p.id)
                if s:
                    self.server.share(p.id, {u.id: "write" for u in s.users}, True)
            except Exception:      # noqa: BLE001 – the link works without it
                pass
            if hasattr(self.server, "mark_mixtape"):
                self.server.mark_mixtape(p.id)
            return SharedList(self.app.share_id(self.account, self.server), p.id, p.name, [(t.artist, t.title) for t in tracks]).text()

        run(work, lambda text: (self.get_clipboard().set(text), self.toast(_("Mixtape-Link kopiert – z. B. in Signal einfügen.")),
                                self.reload_playlists(select=p.id)), self.toast)

    def cover_dialog(self, p):
        """Card 5d1ab4c8: an own cover from a picture – the photo always fills the square (never bars); drag moves it, the wheel
        or two fingers zoom; "Übernehmen" cuts exactly that square at 1000 × 1000. It wins over every automatic picture."""
        from .window import run
        from gi.repository import GdkPixbuf
        f = Gtk.FileFilter(); f.set_name(_("Bilder")); f.add_mime_type("image/*")
        filters = Gio.ListStore.new(Gtk.FileFilter); filters.append(f)

        def chosen(d, res):
            try:
                path = d.open_finish(res).get_path()
                pix = GdkPixbuf.Pixbuf.new_from_file(path)
                pix = pix.apply_embedded_orientation() or pix
            except Exception:      # noqa: BLE001
                return
            side = 420
            st = {"scale": max(side / pix.get_width(), side / pix.get_height()), "x": 0.0, "y": 0.0}
            st["x"] = (side - pix.get_width() * st["scale"]) / 2; st["y"] = (side - pix.get_height() * st["scale"]) / 2

            def clamp():
                low = max(side / pix.get_width(), side / pix.get_height())
                st["scale"] = min(max(st["scale"], low), low * 6)
                w, h = pix.get_width() * st["scale"], pix.get_height() * st["scale"]
                st["x"] = min(0, max(side - w, st["x"])); st["y"] = min(0, max(side - h, st["y"]))

            area = Gtk.DrawingArea(content_width=side, content_height=side, halign=Gtk.Align.CENTER, css_classes=["crop-area"])

            def draw(a, cr, w, h):
                cr.save(); cr.translate(st["x"], st["y"]); cr.scale(st["scale"], st["scale"])
                Gdk.cairo_set_source_pixbuf(cr, pix, 0, 0); cr.paint(); cr.restore()
            area.set_draw_func(draw)
            drag = Gtk.GestureDrag(); start = {}
            drag.connect("drag-begin", lambda g, x, y: start.update(x=st["x"], y=st["y"]))
            drag.connect("drag-update", lambda g, dx, dy: (st.update(x=start["x"] + dx, y=start["y"] + dy), clamp(), area.queue_draw()))
            area.add_controller(drag)

            def zoom_at(factor, cx, cy):
                old = st["scale"]; st["scale"] *= factor; clamp()
                k = st["scale"] / old
                st["x"] = cx - (cx - st["x"]) * k; st["y"] = cy - (cy - st["y"]) * k; clamp(); area.queue_draw()
            scroll = Gtk.EventControllerScroll(flags=Gtk.EventControllerScrollFlags.VERTICAL)
            scroll.connect("scroll", lambda c, dx, dy: (zoom_at(0.9 if dy > 0 else 1.1, side / 2, side / 2), True)[1])
            area.add_controller(scroll)
            pinch = Gtk.GestureZoom(); last = {"s": 1.0}
            pinch.connect("begin", lambda *_a: last.update(s=1.0))
            pinch.connect("scale-changed", lambda g, sc: (zoom_at(sc / last["s"], side / 2, side / 2), last.update(s=sc)))
            area.add_controller(pinch)

            dlg = Adw.Dialog(title=_("Cover"), content_width=500)
            tv = Adw.ToolbarView(); tv.add_top_bar(Adw.HeaderBar())
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12, margin_top=8, margin_bottom=20, margin_start=24, margin_end=24)
            col.append(_label(p.name, "title"))
            col.append(Gtk.Label(label=_("Ziehen verschiebt, Mausrad oder zwei Finger zoomen – das Quadrat wird das Cover."), wrap=True, css_classes=["dim"]))
            col.append(area)
            ok = Gtk.Button(label=_("Übernehmen"), css_classes=["suggested-action", "pill"], halign=Gtk.Align.CENTER)
            col.append(ok)
            tv.set_content(col); dlg.set_child(tv)

            def apply(*_a):
                ok.set_sensitive(False)
                left, top = -st["x"] / st["scale"], -st["y"] / st["scale"]
                size = side / st["scale"]
                sub = pix.new_subpixbuf(int(left), int(top), int(min(size, pix.get_width() - left)), int(min(size, pix.get_height() - top)))
                jpeg = sub.scale_simple(1000, 1000, GdkPixbuf.InterpType.HYPER).save_to_bufferv("jpeg", ["quality"], ["90"])[1]
                setter = (lambda: self.server.set_cover(p.id, jpeg)) if getattr(p, "item_kind", "playlist") != "playlist" and hasattr(self.server, "set_cover") \
                    else (lambda: self.server.set_playlist_cover(p.id, jpeg, own=True))
                run(setter,
                    lambda _r: (dlg.close(), self.toast(_("Bild von „{name}“ gesetzt.", name=p.name) if getattr(p, "item_kind", "") == "artist"
                                                     else _("Cover von „{name}“ gesetzt.", name=p.name)), self.reload_playlists(select=p.id),
                                       self._reopen_after_cover(p)),
                    lambda m: (ok.set_sensitive(True), self.toast(m)))
            ok.connect("clicked", apply)
            dlg.present(self)
        Gtk.FileDialog(title=_("Cover aus Bild"), filters=filters).open(self, None, chosen)

    def _reopen_after_cover(self, p):
        """Michelle 12.11. (06f9b5f1): the open album or artist page shows the new picture at once – built anew in its place."""
        kind = getattr(p, "item_kind", "playlist")
        page = self.nav.get_visible_page()
        if kind not in ("album", "artist") or page is None or page.get_title() != p.name:
            return
        self.nav.pop()
        self.push(self.album_page(p.id) if kind == "album" else self.artist_page(p.id))

    def _choose_playlist(self, tracks, source):
        """All titles of a list into another playlist or Mixtape (Android: „Zur Playlist hinzufügen“ of a list) – asks first
        about titles already in it, like a single title."""
        others = [q for q in getattr(self, "_playlists", []) if q.id != source.id]
        d = Adw.AlertDialog(heading=_("Zur Playlist hinzufügen"), body=ngettext("{n} Titel aus „{name}“", "{n} Titel aus „{name}“", len(tracks), name=source.name))
        lst = Gtk.ListBox(css_classes=["boxed-list"], selection_mode=Gtk.SelectionMode.NONE)
        new = Adw.ActionRow(title=_("Neue Playlist …"), activatable=True); new.target = None; lst.append(new)
        for q in others[:80]:
            row = Adw.ActionRow(title=q.name, activatable=True, subtitle=_("Mixtape") if getattr(q, "mixtape", False) else "")
            row.target = q.id; lst.append(row)
        scroll = Gtk.ScrolledWindow(child=lst, min_content_height=min(360, 52 * (len(others) + 1)), hscrollbar_policy=Gtk.PolicyType.NEVER)
        d.set_extra_child(scroll)
        d.add_response("cancel", _("Abbrechen")); d.set_close_response("cancel")

        def chosen(_l, row):
            d.close()
            self._ctx = {"tracks": list(tracks), "playlist": source}
            self._add_to_playlist(row.target)
        lst.connect("row-activated", chosen)
        d.present(self)

    def playlist_menu(self, p, tracks):
        """The ••• of a playlist: rename, share, delete."""
        from .window import run
        pop = Gtk.Popover(has_arrow=True)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)

        def item(text, cb, css=None):
            b = Gtk.Button(label=text, css_classes=["flat"] + ([css] if css else [])); b.get_child().set_xalign(0)
            b.connect("clicked", lambda *_: (pop.popdown(), cb()))
            col.append(b)
        item(_("Als Nächstes spielen"), lambda: self._queue(tracks, True))
        # Michelle 12.11. (gap 56, like Android's playlist menu): last in the queue, into another playlist or Mixtape.
        item(_("Zuletzt spielen"), lambda: self._queue(tracks, False))
        if tracks:
            item(_("Auf CD brennen …"), lambda: self.brennen(tracks, p.name, playlist=p))
        # Card dd6a3d1c (Olaf 18.11.): plan the playlist for a cassette – side A and B with the time left
        from .kassetteui import kassette_von, einrichten as kassette_einrichten
        item(_("Einleger gestalten …"), lambda: self.einleger_aus_playlist(p, tracks))
        item(_("Kassette …") if kassette_von(self, p) else _("Als Kassette planen …"),
             lambda: kassette_einrichten(self, p, tracks, lambda: self._reload_playlist_page(p)))
        if hasattr(self.server, "add_to_playlist") and tracks:
            item(_("Zur Playlist hinzufügen …"), lambda: self._choose_playlist(tracks, p))
        item(_("Nicht mehr anheften") if self.is_pinned(("playlist", p.id, p.name)) else _("Anheften"), lambda: self.toggle_pin(("playlist", p.id, p.name)))
        item(_("Umbenennen …"), lambda: self._ask_name(_("Playlist umbenennen"), p.name, _("Umbenennen"),
                                                    lambda n: run(lambda: self.server.rename_playlist(p.id, n),
                                                                  lambda _r: (self.reload_playlists(select=p.id), self.toast(_("Umbenannt"))), self.toast)))
        # Michelle 12.11. (gap 9): a folder source shares nothing and loads nothing – like the album menu, these stay out there.
        local = getattr(self.server, "kind", "") == "local"
        if not local and hasattr(self.server, "sharing"):
            item(_("Freigeben …"), lambda: self.share_dialog(p))
        if hasattr(self.server, "mark_mixtape"):
            # Card c9b15c67 / 5d1ab4c8: Mixtapes and an own cover.
            item(_("Als Mixtape teilen (Link kopieren)"), lambda: self.share_mixtape(p, tracks))
            item(_("Kein Mixtape mehr") if getattr(p, "mixtape", False) else _("Als Mixtape führen"),
                 lambda: run(lambda: self.server.mark_mixtape(p.id, not getattr(p, "mixtape", False)),
                             lambda _r: (self.reload_playlists(select=p.id), self.toast(_("Erledigt"))), self.toast))
            item(_("Cover aus Bild …"), lambda: self.cover_dialog(p))
        here = [] if local else [t for t in tracks if self.app.offline.has(t)]
        if here:
            item(_("Downloads entfernen"), lambda: self.ask_unload(here, p.name))
        col.append(Gtk.Separator(margin_top=4, margin_bottom=4))

        def delete():
            """Olaf 12.11.: only out of one's own library when others have it (or it is not one's own, or that cannot be told);
            really deleted only when nobody else has it – like Android's removePlan."""
            def plan():
                kind = getattr(self.server, "kind", "")
                if kind == "navidrome":
                    # Michelle 12.11.: Navidrome cannot hide per user – a public playlist is not deleted for everyone.
                    try:
                        sh = self.server.sharing(p.id)
                    except Exception:      # noqa: BLE001
                        return None
                    return None if (sh is None or sh.everyone or getattr(sh, "foreign", False)) else (False, "")
                if kind not in ("emby", "jellyfin") or not hasattr(self.server, "hide_playlist"):
                    return False, ""
                try:
                    sh = self.server.sharing(p.id)
                except Exception:      # noqa: BLE001
                    return True, ""
                if sh is None or getattr(sh, "foreign", False) or not getattr(sh, "can_manage", True):
                    return True, ""
                if sh.everyone:
                    return True, _("alle auf diesem Server")
                names = [u.name for u in sh.users if u.level != "none"]
                return bool(names), ", ".join(names)

            def ask(answer):
                if answer is None:
                    d = Adw.AlertDialog(heading=_("Nicht entfernen"), body=_("„{name}“ ist für alle auf diesem Server freigegeben – entfernen würde sie für alle löschen. Hebe erst die Freigabe auf.", name=p.name))
                    d.add_response("ok", _("OK")); d.present(self); return
                keep, others = answer
                if keep:
                    d = Adw.AlertDialog(heading=_("Aus deiner Mediathek entfernen?"),
                                        body=_("„{name}“ verschwindet nur bei dir. Für {others} bleibt die {kind} erhalten.", name=p.name, others=others, kind=_("Playlist"))
                                        if others else _("„{name}“ verschwindet nur bei dir – andere behalten die {kind}.", name=p.name, kind=_("Playlist")))
                    d.add_response("cancel", _("Abbrechen")); d.add_response("del", _("Entfernen"))
                    work, done = (lambda: self.server.hide_playlist(p.id, p.name)), _("„{name}“ ist aus deiner Mediathek entfernt.", name=p.name)
                else:
                    d = Adw.AlertDialog(heading=_("„{name}“ löschen?", name=p.name),
                                        body=_("„{name}“ hat sonst niemand und wird gelöscht. Die Titel bleiben in deiner Mediathek.", name=p.name))
                    d.add_response("cancel", _("Abbrechen")); d.add_response("del", _("Löschen"))
                    work, done = (lambda: self.server.delete_playlist(p.id)), _("„{name}“ gelöscht.", name=p.name)
                d.set_response_appearance("del", Adw.ResponseAppearance.DESTRUCTIVE); d.set_close_response("cancel")
                d.connect("response", lambda d, r: run(work, lambda _a: (self.toast(done), self.reload_playlists(), self.show_page("recent")),
                                                       self.toast) if r == "del" else None)
                d.present(self)
            run(plan, ask, self.toast)
        item(_("Aus Mediathek entfernen …"), delete, "destructive-text")
        pop.set_child(col)
        btn = Gtk.MenuButton(icon_name="view-more-horizontal-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER,
                             tooltip_text=_("Weitere Optionen"), popover=pop)
        return btn

    def share_dialog(self, p):
        """Card f3cba42b: for everyone or chosen users of this server, each with "listen" or "listen and change"."""
        from .window import run
        d = Adw.Dialog(title=_("Freigeben"), content_width=420)
        # Olaf 12.11. (Android card 31603e17): one way to keep and one to leave, as words on top – „Abbrechen“ · „Fertig“, like iOS/macOS.
        bar = Adw.HeaderBar(show_end_title_buttons=False, show_start_title_buttons=False)
        cancel = Gtk.Button(label=_("Abbrechen")); cancel.connect("clicked", lambda *_a: d.close()); bar.pack_start(cancel)
        done = Gtk.Button(label=_("Fertig"), css_classes=["suggested-action"], sensitive=False); bar.pack_end(done)
        tv = Adw.ToolbarView(); tv.add_top_bar(bar)
        page = Adw.PreferencesPage(); tv.set_content(page); d.set_child(tv)
        d.present(self)

        def show(s):
            if s is None:
                page.add(Adw.PreferencesGroup(description=_("Dieser Server erlaubt keine Freigabe von Playlists."))); return
            if s.foreign:
                # Card 7efa5c90: a copy of one's own can be shared at once (like "Zur Mediathek hinzufügen" in Apple Music).
                fg = Adw.PreferencesGroup(title=GLib.markup_escape_text(f"„{p.name}“"), description=_("Diese Playlist hat ein anderes Konto angelegt – freigeben kann sie nur, wer sie angelegt hat. Eine eigene Kopie kannst du sofort freigeben."))
                copy = Gtk.Button(label=_("Als eigene Kopie anlegen und freigeben"), css_classes=["suggested-action", "pill"], halign=Gtk.Align.CENTER, margin_top=12)
                fg.add(copy); page.add(fg)

                def make(*_a):
                    copy.set_sensitive(False); copy.set_label(_("Kopie wird angelegt …"))
                    run(lambda: self.server.create_playlist(p.name, self.server.playlist(p.id)[1]),
                        lambda c: (d.close(), self.toast(_("„{name}“ ist jetzt deine eigene Playlist.", name=c.name)), self.share_dialog(c)),
                        lambda m: (copy.set_sensitive(True), copy.set_label(_("Als eigene Kopie anlegen und freigeben")), self.toast(m)))
                copy.connect("clicked", make)
                return
            g = Adw.PreferencesGroup(title=GLib.markup_escape_text(f"„{p.name}“"), description=_("Wer auf diesem Server die Playlist sehen darf. Mehr nicht – nichts verlässt deinen Server."))
            everyone = Adw.SwitchRow(title=_("Für alle auf diesem Server"), subtitle=_("Alle dürfen zuhören"), active=s.everyone)
            g.add(everyone); page.add(g)
            levels = [("none", _("Nicht freigegeben")), ("read", _("Darf zuhören")), ("write", _("Darf zuhören und ändern"))]
            rows = {}
            if s.per_user and s.users:
                ug = Adw.PreferencesGroup(title=_("Einzelne Personen"))
                for u in s.users:
                    r = Adw.ComboRow(title=u.name, use_markup=False, model=Gtk.StringList.new([l[1] for l in levels]))
                    r.set_selected([l[0] for l in levels].index(u.level) if u.level in [l[0] for l in levels] else 0)
                    ug.add(r); rows[u.id] = r
                page.add(ug)
            if not s.can_manage:
                g.set_description(_("Du darfst diese Playlist hören, aber nicht freigeben – das kann nur, wer sie angelegt hat."))
                everyone.set_sensitive(False)
                for r in rows.values():
                    r.set_sensitive(False)
                return
            save = done; save.set_sensitive(True)

            def store(*_a):
                users = {uid: levels[r.get_selected()][0] for uid, r in rows.items()}
                save.set_sensitive(False)
                run(lambda: self.server.share(p.id, users, everyone.get_active()), lambda _a: (d.close(), self.toast(_("Freigabe gesichert"))),
                    lambda m: (save.set_sensitive(True), self.toast(m)))
            save.connect("clicked", store)
        run(lambda: self.server.sharing(p.id), show, lambda m: (d.close(), self.toast(m)))

    # ---------- Start (Music's "Home") ----------
    def start_page(self):
        from .window import run
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        box.append(Gtk.Label(label=_("Start"), xalign=0, css_classes=["large-title"], margin_start=28, margin_top=20, margin_bottom=8))
        slots = {}
        for key, title in (("recent", _("Zuletzt gespielt")), ("mixes", _("Mixe für dich")), ("newest", _("Neu hinzugefügt")), ("frequent", _("Oft gehört"))):
            holder = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); slots[key] = holder; box.append(holder)

        def heading(holder, title):
            holder.append(Gtk.Label(label=title, xalign=0, css_classes=["section-title"], margin_start=28, margin_top=16, margin_bottom=8))

        def albums(key, title):
            def show(items):
                if self.app._setting("doppelte", True):
                    from .importing import albums_without_duplicates
                    items = albums_without_duplicates(items or [])
                if items:
                    heading(slots[key], title)
                    slots[key].append(shelf([self.album_tile(a) for a in items]))
                    self.glass_inset(slots[key])

            def failed(text):
                # Michelle 10.11.: Start stayed empty with a refused sign-in – a banner at the top says why (a status page did not
                # fit the shelf's height).
                if not slots.get("told"):
                    slots["told"] = True
                    slots[key].append(self.problem_banner(text))
                    # Michelle 12.11. (gap 2, like Android): without the server, what is on this computer still plays.
                    go = Gtk.Button(label=_("Geladene Musik ansehen"), css_classes=["flat", "red-text"], halign=Gtk.Align.CENTER, margin_top=6)
                    go.connect("clicked", lambda *_a: self.show_page("downloaded"))
                    slots[key].append(go); self.glass_inset(slots[key])
                self.toast(text)
            run(lambda: self.server.albums(key, 20), show, failed)
        history = self.app._setting("hoerverlauf", True)      # Michelle 12.11.: off – nothing from one's listening on Start
        if history:
            albums("recent", _("Zuletzt gespielt"))
        heading(slots["mixes"], _("Mixe für dich"))
        slots["mixes"].append(shelf([self._mix_tile(_("Lieblings-Mix"), _("Deine Favoriten und Ähnliches"), "favoriten", "mix-pink"),
                                     self._mix_tile(_("Neu entdecken"), _("Noch nie gehört"), "entdecken", "mix-blue")]))
        albums("newest", _("Neu hinzugefügt"))
        if history:
            albums("frequent", _("Oft gehört"))
        box.append(Gtk.Box(height_request=30))
        return self._page(_("Start"), self._scroll(box, bleed=True))

    def new_page(self):
        """Card bb728258: "Neu" like Music on macOS 26 – wide picture cards on top (eyebrow, title, artist), "Neueste Titel" as a grid
        of rows in columns, then what came into the library lately. From the own server: newest by release year, newest added."""
        from .window import run, clock
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        box.append(Gtk.Label(label=_("Neu"), xalign=0, css_classes=["large-title"], margin_start=28, margin_top=20, margin_bottom=8))
        hero, songs, added = (Gtk.Box(orientation=Gtk.Orientation.VERTICAL) for _i in range(3))
        for b in (hero, songs, added):
            box.append(b)

        def heading(holder, title):
            holder.append(Gtk.Label(label=title, xalign=0, css_classes=["section-title"], margin_start=28, margin_top=16, margin_bottom=8))

        def card(album):
            c = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2, width_request=340, css_classes=["hero-card"])
            c.append(_label(_("NEUES ALBUM") if album.year else _("NEU"), "eyebrow"))
            c.append(_label(album.title, "hero-title")); c.append(_label(album.artist, "dim"))
            art = Cover(340, 12); art.set_size_request(340, 210); art.picture.set_size_request(340, 210); art.placeholder.set_size_request(340, 210)
            art.set_margin_top(6)
            server = self.server
            art.show(server.cover_url(album.cover_id or album.id, 700), fallback=lambda: server.album_cover(album.id, 700))
            c.append(art)
            click = Gtk.GestureClick(); click.connect("released", lambda *_a: self.push(self.album_page(album.id)))
            c.add_controller(click); c.set_cursor(Gdk.Cursor.new_from_name("pointer"))
            return c

        def show_hero(albums):
            if not albums:
                return
            row = Gtk.Box(spacing=18, margin_start=28, margin_end=28)
            for a in albums[:8]:
                row.append(card(a))
            sc = Gtk.ScrolledWindow(vscrollbar_policy=Gtk.PolicyType.NEVER, hscrollbar_policy=Gtk.PolicyType.AUTOMATIC, min_content_height=290)
            sc.set_child(row); hero.append(sc); self.glass_inset(hero)
            # "Neueste Titel": the first titles of the newest albums, four rows per column like Music's grid.
            run(lambda: [t for a in albums[:6] for t in self.server.album(a.id)[1][:3]][:16], show_songs)

        def song_row(t, tracks):
            r = Gtk.Box(spacing=10, width_request=320, hexpand=False, css_classes=["grid-song"])
            c = Cover(40, 4); c.show(self.server.cover_url(t.cover_id, 80) if t.cover_id else None); r.append(c)
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
            for text, css in ((t.title, "title"), (t.artist, "dim caption")):
                l = _label(text, css); l.set_ellipsize(3); l.set_max_width_chars(34); col.append(l)
            r.append(col)
            click = Gtk.GestureClick(); click.connect("released", lambda *_a: self.player.play(self.server, tracks, tracks.index(t)))
            r.add_controller(click); r.set_cursor(Gdk.Cursor.new_from_name("pointer"))
            return r

        def show_songs(tracks):
            if not tracks:
                return
            heading(songs, _("Neueste Titel"))
            grid = Gtk.Grid(column_spacing=24, row_spacing=6, margin_start=28, margin_end=28)
            for i, t in enumerate(tracks):
                grid.attach(song_row(t, tracks), i // 4, i % 4, 1, 1)
            sc = Gtk.ScrolledWindow(vscrollbar_policy=Gtk.PolicyType.NEVER, hscrollbar_policy=Gtk.PolicyType.AUTOMATIC, min_content_height=210)
            sc.set_child(grid); songs.append(sc); self.glass_inset(songs)

        def show_added(albums):
            if albums:
                heading(added, _("Neu hinzugefügt"))
                added.append(shelf([self.album_tile(a) for a in albums])); self.glass_inset(added)
        run(lambda: self.server.albums("year", 12), show_hero)
        run(lambda: self.server.albums("newest", 20), show_added)
        # Olaf 12.11. (like Android in LiDio privat): new music from the net below – albums, top titles, charts, categories.
        from .window import PRIVAT, PRIVAT_UI
        if PRIVAT:
            PRIVAT_UI.new_sections(self, box)
        return self._page(_("Neu"), self._scroll(box, bleed=True))

    _mix_covers = {}

    def _mix_tile(self, title, sub, kind, css):
        """Michelle 12.11. (gap 1, like Android's TopPicks): the mix shows one of its albums – another one each day – fading into
        its colours."""
        import time
        from .window import run
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, width_request=180)
        art = Gtk.Overlay(css_classes=["mix-tile", css], width_request=180, height_request=180, overflow=Gtk.Overflow.HIDDEN)
        art.set_child(Gtk.Box())
        pic = Gtk.Picture(content_fit=Gtk.ContentFit.COVER, can_shrink=True, css_classes=["mix-picture"])
        art.add_overlay(pic); art.set_measure_overlay(pic, False); art.set_clip_overlay(pic, True)
        fade = Gtk.Box(css_classes=["mix-fade", css]); art.add_overlay(fade)
        art.add_overlay(Gtk.Label(label=_("FÜR DICH GEMACHT"), xalign=0, valign=Gtk.Align.START, halign=Gtk.Align.START, css_classes=["mix-eyebrow"],
                                  margin_start=12, margin_top=10))
        art.add_overlay(Gtk.Label(label=title, xalign=0, valign=Gtk.Align.END, halign=Gtk.Align.START, wrap=True, css_classes=["mix-title"],
                                  margin_start=12, margin_bottom=12))
        b.append(art); b.append(_label(sub, "dim"))
        server, day = self.server, int(time.time() // 86400)
        key = (id(server), kind, day)

        def pick():
            if key not in self._mix_covers:
                try:
                    items = ([t for t in server.favorites() if t.cover_id] if kind == "favoriten" else [t for t in server.discover(12) if t.cover_id])
                    seen, albums = set(), []
                    for t in items:
                        if (t.album_id or t.cover_id) not in seen:
                            seen.add(t.album_id or t.cover_id); albums.append(t)
                    chosen = albums[day % len(albums)] if albums and kind == "favoriten" else (albums[0] if albums else None)
                    self._mix_covers[key] = server.cover_url(chosen.cover_id, 400) if chosen else None
                except Exception:       # noqa: BLE001 – the colours alone, as before
                    self._mix_covers[key] = None
            return self._mix_covers[key]

        def show(url):
            if url:
                from .covers import load
                load(url, lambda tex: pic.set_paintable(tex))
        if server is not None and getattr(server, "kind", "") != "local":
            run(pick, show, lambda _m: None)
        click = Gtk.GestureClick(); click.connect("released", lambda *_: self.push(self.mix_page(kind)))
        b.add_controller(click); b.set_cursor(Gdk.Cursor.new_from_name("pointer"))
        return b

    def mix_page(self, kind):
        from .window import run
        title = _("Lieblings-Mix") if kind == "favoriten" else _("Neu entdecken")
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        top = Gtk.Box(margin_start=28, margin_end=28, margin_top=20, margin_bottom=8)
        top.append(_label(title, "large-title")); top.append(Gtk.Box(hexpand=True))
        again = Gtk.Button(label=_("Neu mischen"), css_classes=["flat", "red-text"], valign=Gtk.Align.CENTER); top.append(again)
        box.append(top)
        body = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(body)
        server = self.server
        from . import fewer
        acc = (self.account or {}).get("id", "")

        def load():
            if kind == "favoriten":
                favs = server.favorites(); random.shuffle(favs)
                similar = []
                for f in favs[:3]:
                    try:
                        similar += server.similar(f, 15)
                    except Exception:      # noqa: BLE001
                        pass
                seen, out = set(), []
                for t in favs[:25] + similar:
                    if t.id not in seen:
                        seen.add(t.id); out.append(t)
                random.shuffle(out)
                return fewer.filter_(acc, out)[:50]
            return fewer.filter_(acc, server.discover(50))

        def show(tracks):
            while (c := body.get_first_child()) is not None:
                body.remove(c)
            if not tracks:
                body.append(Adw.StatusPage(title=_("Noch nichts da"), description=_("Markiere Titel mit ★ – daraus entsteht dein Mix.") if kind == "favoriten"
                                           else _("Hier ist gerade nichts Ungehörtes.")))
                return
            body.append(self._wrap(self._play_buttons(tracks)))
            body.append(self.track_list(tracks, show_art=True))
            body.append(Gtk.Box(height_request=30))
        again.connect("clicked", lambda *_: run(load, show, self.toast))
        run(load, show, self.toast)
        return self._page(title, self._scroll(box))

    # ---------- genres ----------
    GENRE_COLORS = ["#ff375f", "#bf5af2", "#0a84ff", "#30d158", "#ff9f0a", "#64d2ff", "#ff453a", "#5e5ce6", "#ffd60a", "#ac8e68"]

    def genres_page(self):
        from .window import run
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        box.append(Gtk.Label(label=_("Genres"), xalign=0, css_classes=["large-title"], margin_start=28, margin_top=20, margin_bottom=8))
        grid = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, max_children_per_line=8, min_children_per_line=2,
                           column_spacing=16, row_spacing=16, margin_start=28, margin_end=28, margin_bottom=28, valign=Gtk.Align.START)
        box.append(grid)

        def show(genres):
            for i, g in enumerate(genres):
                tile = Gtk.Box(width_request=200, height_request=110, css_classes=["genre-tile"])
                prov = Gtk.CssProvider(); prov.load_from_string(f"* {{ background: {self.GENRE_COLORS[i % len(self.GENRE_COLORS)]}; }}")
                tile.get_style_context().add_provider(prov, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION)
                l = Gtk.Label(label=self.genre_name(g.name), xalign=0, valign=Gtk.Align.END, vexpand=True, wrap=True, css_classes=["genre-title"],
                              margin_start=12, margin_bottom=10)
                tile.append(l)
                click = Gtk.GestureClick(); click.connect("released", lambda *_, g=g: self.push(self.genre_page(g)))
                tile.add_controller(click); tile.set_cursor(Gdk.Cursor.new_from_name("pointer"))
                grid.append(tile)
            if not genres:
                box.append(Adw.StatusPage(icon_name="view-grid-symbolic", title=_("Keine Genres"),
                                          description=_("Dein Server kennt für die Musik noch keine Genres.")))
        from . import genres as genre_names
        # Olaf 11.11. (card f2c5617f, as on Android): the genres load once – kept on disk, shown at once, asked again at most once a day.
        kept, fresh = GenresKept.read(self.server)
        if kept is not None:
            show(kept)
        if not fresh:
            def got(genres):
                GenresKept.write(server, genres)
                if kept is None:
                    show(genres)
            server = self.server
            def failed(m):
                if kept is not None:
                    return          # the kept ones stay; asked again next time
                # Michelle 11.11.: no kept genres and no server – a status page says why, not an empty page.
                box.append(Adw.StatusPage(icon_name="network-offline-symbolic", title=_("Genres gerade nicht erreichbar"), description=GLib.markup_escape_text(str(m))))
            run(lambda: genre_names.shown(server.genres()), got, failed)
        return self._page(_("Genres"), self._scroll(box))

    def genre_name(self, name):
        """Genres stay English in the files; shown in the system's language (card aa4935bb)."""
        from . import genres
        return genres.local(name)

    def genre_page(self, g):
        from .window import run
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        title = self.genre_name(g.name)
        box.append(Gtk.Label(label=title, xalign=0, css_classes=["large-title"], margin_start=28, margin_top=20, margin_bottom=8))
        grid = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, max_children_per_line=12, min_children_per_line=2,
                           column_spacing=22, row_spacing=22, margin_start=28, margin_end=28, margin_bottom=28, valign=Gtk.Align.START)
        box.append(grid)
        def albums():
            # a tile for several spellings: the albums of all of them (aa4935bb)
            seen, out = set(), []
            for tag in [g] + list(getattr(g, "same", [])):
                for a in self.server.genre_albums(tag):
                    if a.id not in seen:
                        seen.add(a.id); out.append(a)
            return out
        run(albums, lambda found: [grid.append(self.album_tile(a)) for a in found], self.toast)
        return self._page(title, self._scroll(box))

    # ---------- music on this computer ----------
    def downloaded_page(self, heard=False):
        off = self.app.offline
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        top = Gtk.Box(margin_start=28, margin_end=28, margin_top=20, margin_bottom=4)
        top.append(_label(_("Geladen"), "large-title")); top.append(Gtk.Box(hexpand=True))
        box.append(top)
        # Olaf 12.11. (like Android): „Geladen · Zuletzt gehört“ – what is here, and what was heard last, from every source.
        tabs = Gtk.Box(css_classes=["linked"], margin_start=28, margin_bottom=10, halign=Gtk.Align.START)
        loaded_tab = Gtk.ToggleButton(label=_("Geladen"), active=not heard)
        heard_tab = Gtk.ToggleButton(label=_("Zuletzt gehört"), active=heard, group=loaded_tab)
        tabs.append(loaded_tab); tabs.append(heard_tab); box.append(tabs)
        loaded_tab.connect("toggled", lambda b: b.get_active() and self.nav.replace([self.downloaded_page(False)]))
        heard_tab.connect("toggled", lambda b: b.get_active() and self.nav.replace([self.downloaded_page(True)]))
        if heard:
            return self._heard_page(box)
        tracks = [t for t in off.tracks() if not self.app.spoken.is_spoken(t.id)]   # b9812a3d: episodes are in their own pages
        size = off.size()
        box.append(Gtk.Label(label=(_("{count} Titel auf diesem Computer · {value:.1f} GB", count=len(tracks), value=size / 1e9) if size > 1e9 else
                                    _("{count} Titel auf diesem Computer · {value:.0f} MB", count=len(tracks), value=size / 1e6)) if tracks else "",
                             xalign=0, css_classes=["dim"], margin_start=28, margin_bottom=10))
        if off.busy():
            stop = Gtk.Button(label=_("Laden stoppen ({value} offen)", value=len(off.waiting) + len(off.live)), css_classes=["flat", "red-text"], valign=Gtk.Align.CENTER)
            stop.connect("clicked", lambda *_: off.cancel())
            top.append(stop)
        if not tracks:
            box.append(Adw.StatusPage(icon_name="folder-download-symbolic", title=_("Noch nichts geladen"),
                                      description=_("Klicke bei einem Titel oder oben bei Alben und Playlists auf ↓ – das lädt auf diesen Computer, dann spielt die Musik auch ohne Verbindung zum Server.")))
        else:
            # Michelle 12.11. (gap 12, like Android): albums in the order they came in, their titles by CD and number; an album
            # with more than one title gets a head with „Entfernen“ (a single title under its own album head looked doubled).
            groups = {}
            for t in self._dedup(tracks):       # as the list shows them, so the heads stand at their place
                groups.setdefault(t.album_id or t.album or t.id, []).append(t)
            albums = [sorted(g, key=lambda t: (t.disc or 1, t.number or 0)) for g in groups.values()]
            ordered = [t for g in albums for t in g]
            box.append(self._wrap(self._play_buttons(ordered, dedup=False)))
            lst = self.track_list(ordered, show_art=True)
            at = 0
            for g in albums:
                if len(g) > 1:
                    head = Gtk.Box(spacing=12, margin_top=12, margin_bottom=4)
                    c = Cover(44, 6); c.show(self.server.cover_url(g[0].cover_id, 120) if g[0].cover_id and self.server else None); head.append(c)
                    col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
                    col.append(_label(g[0].album or _("Einzelne Titel"), "title")); col.append(_label(g[0].artist, "dim caption")); head.append(col)
                    gone = Gtk.Button(label=_("Entfernen"), css_classes=["flat", "destructive-text"], valign=Gtk.Align.CENTER)
                    gone.connect("clicked", lambda *_a, g=g: self.ask_unload(g, g[0].album or None))
                    head.append(gone)
                    lst.insert(Gtk.ListBoxRow(child=head, activatable=False, selectable=False), at)
                    at += 1
                at += len(g)
            box.append(lst)
            box.append(Gtk.Box(height_request=30))
        return self._page(_("Geladen"), self._scroll(box))
