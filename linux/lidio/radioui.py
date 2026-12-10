"""Card af556d77 (R1, like Android's RadioScreen): the page „Radio“ in the sidebar – Meine Sender, Zuletzt gehört, browsing by genre,
country, language and region, the most liked of the own country, a search by name and an address added by hand."""
import threading
import time

import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, GLib, Gtk, Pango

from .covers import Cover
from .i18n import _
from . import radio as R


def live_lines(player):
    """The two lines for a station: the song it names (or the station), under it the station (or „Live-Radio“, „Verbinde neu …“)."""
    t = player.current
    song = getattr(player, "live_song", None)
    if getattr(player, "reconnecting", False):
        return (song or t.title), _("Verbinde neu …")
    return (song or t.title), ((t.title if song else _("Live-Radio")) + " · " + _("LIVE"))


def catalog(app):
    """The app's one catalogue (with Meine Sender), made at first use."""
    c = getattr(app, "radio", None)
    if c is None:
        try:
            from .application import installed_version
            day = installed_version().split(" ")[0]
            R.USER_AGENT = "LiDio/" + (day if day[:1].isdigit() else "")
        except Exception:       # noqa: BLE001 – the plain name then
            R.USER_AGENT = "LiDio"
        c = app.radio = R.Catalog()
    return c


def recorder(app):
    """Card 37c2cccc (R2): the app's one recorder (recordings go on when the page is closed)."""
    r = getattr(app, "recorder", None)
    if r is None:
        catalog(app)
        from .recorder import Recorder
        r = app.recorder = Recorder(R.USER_AGENT)
    return r


def local_plans(app):
    """Card 37c2cccc: the plans on this computer – checked every 30 s while LiDio runs (catching up a show that runs already)."""
    lp = getattr(app, "radio_plans", None)
    if lp is None:
        from .radioplans import LocalPlans
        lp = app.radio_plans = LocalPlans(recorder(app))
        lp.check()
        GLib.timeout_add_seconds(30, lambda: (lp.check(), True)[1])
    return lp


class RadioMixin:
    def _radio(self):
        return catalog(self.app)

    # ---------------------------------------------------------------- planned recordings (card 37c2cccc)
    def _plan_server(self):
        """The account whose server takes plans (LiDio privat, Emby/Jellyfin with the Lader), else None."""
        from .window import PRIVAT
        acc = getattr(self, "account", None)
        if PRIVAT is None or not acc or acc.get("kind") not in ("emby", "jellyfin"):
            return None
        # Michelle 10.12.: a Lader without /live/* must not take plans – the plans themselves are asked (once per account and run).
        # Asked off the main thread; until the answer is there the plans stay here.
        ok = self.__dict__.setdefault("_plan_server_ok", {})
        if acc.get("id") not in ok:
            ok[acc.get("id")] = False

            def probe():
                try:
                    PRIVAT.live(acc, "GET", "plaene"); ok[acc.get("id")] = True
                except Exception:       # noqa: BLE001
                    ok[acc.get("id")] = False
            threading.Thread(target=probe, daemon=True).start()
        return acc if ok[acc.get("id")] else None

    def _load_plans(self, done):
        acc = self._plan_server()
        local = local_plans(self.app).plans()

        def work():
            server = []
            if acc:
                from .window import PRIVAT
                try:
                    server = PRIVAT.live(acc, "GET", "plaene").get("plaene", [])
                except Exception:       # noqa: BLE001 – no Lader there: only the plans here
                    server = []
            GLib.idle_add(lambda: (done(sorted(server + local, key=lambda p: p.get("naechster") or 9e12)), False)[1])
        threading.Thread(target=work, daemon=True).start()

    def _plans_section(self, into):
        from .radioplans import rhythm
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); into.append(box)

        def show(plans):
            while (c := box.get_first_child()) is not None:
                box.remove(c)
            if not plans:
                return
            box.append(self._spoken_heading(_("Geplante Aufnahmen")))
            lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
            for p in plans:
                nxt = time.strftime("%a %d.%m. %H:%M", time.localtime(p["naechster"])) if p.get("naechster") else (_("Pausiert") if p.get("pausiert") else _("Nichts mehr geplant"))
                row = Adw.ActionRow(title=GLib.markup_escape_text(p.get("sendung") or p["sender"]) + (" · " + _("pausiert") if p.get("pausiert") else ""),
                                    subtitle=GLib.markup_escape_text(" · ".join((p["sender"], rhythm(p), _("Nächste: {tag} {zeit}", tag=nxt, zeit="").strip()))),
                                    activatable=True)
                row.add_prefix(Gtk.Image(icon_name="computer-symbolic" if p.get("hier") else "network-server-symbolic",
                                         tooltip_text=_("Auf diesem Rechner") if p.get("hier") else _("Auf dem Server")))
                pause = Gtk.Button(icon_name="media-playback-start-symbolic" if p.get("pausiert") else "media-playback-pause-symbolic",
                                   css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Fortsetzen") if p.get("pausiert") else _("Pausieren"))
                pause.connect("clicked", lambda _b, p=p: self._plan_store(dict(p, pausiert=not p.get("pausiert"))))
                gone = Gtk.Button(icon_name="user-trash-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER, tooltip_text=_("Plan löschen"))
                gone.connect("clicked", lambda _b, p=p: self._plan_delete(p))
                row.add_suffix(pause); row.add_suffix(gone)
                row.connect("activated", lambda _r, p=p: self._plan_dialog(None, p))
                lst.append(row)
            box.append(lst)
        self._load_plans(show)
        self._plans_refresh = lambda: self._load_plans(show)

    def _plans_changed(self):
        f = getattr(self, "_plans_refresh", None)
        if f:
            f()

    def _plan_store(self, p, said=None):
        acc = None if p.get("hier") else self._plan_server()

        def work():
            try:
                if acc:
                    from .window import PRIVAT
                    body = {k: v for k, v in p.items() if k not in ("id", "naechster", "hier", "erledigt", "dateien", "angelegt", "station")}
                    r = PRIVAT.live(acc, "PUT", "plaene/" + p["id"], body) if p.get("id") else PRIVAT.live(acc, "POST", "plaene", body)
                    n = r.get("ueberschneidungen", 0)
                else:
                    n = local_plans(self.app).save(p)
                GLib.idle_add(lambda: (said and said(n), self._plans_changed(), False)[2])
            except Exception as e:     # noqa: BLE001
                GLib.idle_add(lambda: (self.toast(str(e)), False)[1])
        threading.Thread(target=work, daemon=True).start()

    def _plan_delete(self, p):
        acc = None if p.get("hier") else self._plan_server()

        def work():
            try:
                if acc:
                    from .window import PRIVAT
                    PRIVAT.live(acc, "DELETE", "plaene/" + p["id"])
                else:
                    local_plans(self.app).delete(p["id"])
                GLib.idle_add(lambda: (self._plans_changed(), False)[1])
            except Exception as e:     # noqa: BLE001
                GLib.idle_add(lambda: (self.toast(str(e)), False)[1])
        threading.Thread(target=work, daemon=True).start()

    def _plan_dialog(self, station, plan=None):
        """„Aufnahme planen“ for a station (or a plan changed): when, how often, until when, how many stay."""
        import datetime as dt
        p = dict(plan or {})
        if station is not None:
            p.update(sender=station.name, url=station.url, logo=station.favicon, codec=station.codec, hls=station.hls, station=station.as_dict())
        here = plan.get("hier") if plan else self._plan_server() is None
        soon = dt.datetime.now() + dt.timedelta(minutes=5)
        d = Adw.AlertDialog(heading=_("Geplante Aufnahme") if plan else _("Aufnahme planen"), body=GLib.markup_escape_text(p["sender"]))
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        lst = Gtk.ListBox(css_classes=["boxed-list"], selection_mode=Gtk.SelectionMode.NONE)
        show = Adw.EntryRow(title=_("Sendung")); show.set_text(p.get("sendung") or p["sender"]); lst.append(show)
        hh, mm = (int(x) for x in (p.get("start") or f"{soon.hour}:{soon.minute // 5 * 5}").split(":"))
        hour = Adw.SpinRow.new_with_range(0, 23, 1); hour.set_title(_("Stunde")); hour.set_value(hh); lst.append(hour)
        minute = Adw.SpinRow.new_with_range(0, 59, 5); minute.set_title(_("Minute")); minute.set_value(mm); lst.append(minute)
        length = Adw.SpinRow.new_with_range(5, 1440, 5); length.set_title(_("Dauer (Minuten)")); length.set_value(int(p.get("dauer") or 60)); lst.append(length)
        kinds = [_("Einmalig"), _("Täglich"), _("Werktags"), _("An Tagen")]
        tage = p.get("tage") or []
        kind = Adw.ComboRow(title=_("Wiederholen"), model=Gtk.StringList.new(kinds))
        kind.set_selected(0 if not tage else 1 if len(tage) == 7 else 2 if tage == [0, 1, 2, 3, 4] else 3); lst.append(kind)
        date = Adw.EntryRow(title=_("Datum (JJJJ-MM-TT)")); date.set_text(p.get("datum") or dt.date.today().isoformat()); lst.append(date)
        days_row = Adw.ActionRow(title=_("Tage"))
        days = Gtk.Box(spacing=4, valign=Gtk.Align.CENTER)
        from .radioplans import WEEKDAYS
        toggles = []
        for i, w in enumerate(WEEKDAYS):
            t = Gtk.ToggleButton(label=_(w), active=i in tage or (not tage and i == dt.date.today().weekday()), css_classes=["circular"])
            toggles.append(t); days.append(t)
        days_row.add_suffix(days); lst.append(days_row)
        bis = p.get("bis") or {"art": "nie"}
        until = Adw.ComboRow(title=_("Bis"), model=Gtk.StringList.new([_("Immer"), _("Datum"), _("Anzahl")]))
        until.set_selected({"nie": 0, "datum": 1, "anzahl": 2}.get(bis.get("art"), 0)); lst.append(until)
        until_value = Adw.EntryRow(title=_("Bis (Datum JJJJ-MM-TT oder Anzahl)")); until_value.set_text(str(bis.get("wert") or "")); lst.append(until_value)
        keep = Adw.SpinRow.new_with_range(0, 100, 1); keep.set_title(_("Behalten (0 = alle)")); keep.set_value(int(p.get("behalten") or 0)); lst.append(keep)

        def follow(*_a):
            k = kind.get_selected()
            date.set_visible(k == 0); days_row.set_visible(k == 3); until.set_visible(k != 0); keep.set_visible(k != 0)
            until_value.set_visible(k != 0 and until.get_selected() != 0)
        kind.connect("notify::selected", follow); until.connect("notify::selected", follow); follow()
        col.append(lst)
        col.append(Gtk.Label(label=_("Nimmt auf diesem Rechner auf – LiDio muss dann laufen und im Netz sein.") if here
                             else _("Nimmt auf deinem Server auf – auch wenn das Handy aus ist. Ablage unter Podcasts, in LiDio bei Hörbücher und Podcasts."),
                             wrap=True, xalign=0, css_classes=["dim-label", "caption"]))
        d.set_extra_child(col)
        d.add_response("cancel", _("Abbrechen")); d.add_response("save", _("Sichern"))
        d.set_response_appearance("save", Adw.ResponseAppearance.SUGGESTED)
        d.set_default_response("save"); d.set_close_response("cancel")

        def answered(_d, response):
            if response != "save":
                return
            k = kind.get_selected()
            p.update(sendung=show.get_text().strip() or p["sender"], start=f"{int(hour.get_value()):02d}:{int(minute.get_value()):02d}",
                     dauer=int(length.get_value()), tage=[] if k == 0 else list(range(7)) if k == 1 else list(range(5)) if k == 2
                     else [i for i, t in enumerate(toggles) if t.get_active()] or [dt.date.today().weekday()],
                     datum=date.get_text().strip() if k == 0 else None, behalten=0 if k == 0 else int(keep.get_value()),
                     bis={"art": ("nie", "datum", "anzahl")[until.get_selected()] if k else "nie",
                          "wert": until_value.get_text().strip() if k and until.get_selected() else None})
            p["hier"] = here
            self._plan_store(p, lambda n: self.toast(_("Geplant – zur selben Zeit laufen {n} weitere Aufnahmen.", n=n) if n else _("Aufnahme geplant.")))
        d.connect("response", answered)
        d.present(self)

    # ---------------------------------------------------------------- recording (card 37c2cccc)
    def _playing_station(self):
        p = self.player
        if not p.live() or not hasattr(p.server, "station"):
            return None
        return p.server.station(p.current)

    def recording_now(self):
        s = self._playing_station()
        return recorder(self.app).running.get(s.id) if s else None

    def toggle_recording(self, split=None):
        """● in the bar: stops a recording; otherwise asks how (card ab24312a: the whole show or one file per song)."""
        s = self._playing_station()
        if s is None:
            return
        rec = recorder(self.app)
        if rec.is_recording(s.id):
            rec.stop(s.id)
        elif split is None:
            return self._record_choice(s)
        else:
            rec.start(s.id, s.name, s.url, s.codec, s.hls, split=split)
            if not getattr(self, "_rec_listening", False):
                self._rec_listening = True
                rec.listeners.append(lambda: GLib.idle_add(lambda: (self.sync_rec_button(), False)[1]))
        self.sync_rec_button()

    def _record_choice(self, s):
        names_songs = getattr(self.player, "live_song", None) is not None
        pop = Gtk.Popover(); pop.set_parent(self.lcd_rec)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, margin_top=4, margin_bottom=4)
        for text, go, on in ((_("Ganze Sendung aufnehmen"), lambda: self.toggle_recording(False), True),
                             (_("Titel einzeln mitschneiden"), lambda: self.toggle_recording(True), names_songs),
                             (_("Aufnahme planen …"), lambda: self._plan_dialog(s), True)):
            b = Gtk.Button(label=text, css_classes=["flat"], sensitive=on); b.get_child().set_xalign(0)
            b.connect("clicked", lambda *_a, go=go: (pop.popdown(), go()))
            col.append(b)
        if not names_songs:
            hint = Gtk.Label(label=_("Dieser Sender meldet keine Titel – nur ganze Aufnahme möglich."), wrap=True, max_width_chars=34,
                             xalign=0, css_classes=["dim-label", "caption"], margin_start=10, margin_end=10, margin_top=4)
            col.append(hint)
        pop.set_child(col); pop.popup()

    def sync_rec_button(self):
        on = self.recording_now() is not None
        self.lcd_rec.set_visible(self.player.live())
        self.lcd_rec.set_tooltip_text(_("Aufnahme beenden") if on else _("Aufnehmen"))
        (self.lcd_rec.add_css_class if on else self.lcd_rec.remove_css_class)("recording")

    def _snippets_section(self, into):
        """Card ab24312a: the collection „Radio-Mitschnitte“ – the newest songs, a click plays them."""
        from .recorder import snippets_folder, Source, track_of, split_song
        root = snippets_folder()
        files = sorted((f for f in root.glob("*/*") if f.is_file() and f.suffix != ".part"), key=lambda f: f.stat().st_mtime, reverse=True) if root.exists() else []
        if not files:
            return
        head = Gtk.Box(); head.append(self._spoken_heading(_("Radio-Mitschnitte"))); head.get_first_child().set_hexpand(True)
        head.append(Gtk.Label(label=_("{n} Titel", n=len(files)), css_classes=["dim-label"], margin_end=28, valign=Gtk.Align.END))
        into.append(head)
        shown = files[:8]
        lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
        tracks = []
        for f in shown:
            artist, title = split_song(f.stem)
            t = track_of(f, artist or f.parent.name); t.title = title
            tracks.append(t)
            row = Adw.ActionRow(title=GLib.markup_escape_text(title), subtitle=GLib.markup_escape_text(artist), activatable=True)
            row.add_prefix(Gtk.Image(icon_name="audio-x-generic-symbolic"))
            row.connect("activated", lambda _r, i=len(tracks) - 1: self.player.play(Source(shown), tracks, i))
            lst.append(row)
        into.append(lst)

    def _recordings_section(self, into):
        from .recorder import recordings, Source, track_of
        from .window import label
        rec = recorder(self.app)
        found = recordings(rec.folder)[:6]
        if not found and not rec.running:
            self._snippets_section(into)
            return
        into.append(self._spoken_heading(_("Aufnahmen")))
        lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
        for r in list(rec.running.values()):
            row = Adw.ActionRow(title=GLib.markup_escape_text(r.station),
                                subtitle=GLib.markup_escape_text(_("Nimmt auf – seit {zeit}", zeit=f"{r.seconds() // 60}:{r.seconds() % 60:02d}")))
            dot = Gtk.Image(icon_name="media-record-symbolic", css_classes=["recording"]); row.add_prefix(dot)
            stop = Gtk.Button(icon_name="media-playback-stop-symbolic", css_classes=["flat", "circular"], valign=Gtk.Align.CENTER,
                              tooltip_text=_("Aufnahme beenden"))
            stop.connect("clicked", lambda _b, sid=r.station_id: rec.stop(sid))
            row.add_suffix(stop); lst.append(row)
        paths = [p for p, _s, _t in found]
        for path, station, titles in found:
            size = path.stat().st_size / 1e6
            sub = " · ".join(x for x in (path.stem.split(" - ")[0], f"{size:.0f} MB",
                                         _("{n} Titel", n=len(titles)) if titles else "") if x)
            row = Adw.ActionRow(title=GLib.markup_escape_text(station), subtitle=GLib.markup_escape_text(sub), activatable=True)
            row.add_prefix(Gtk.Image(icon_name="lidio-radio-symbolic"))
            row.connect("activated", lambda _r, i=paths.index(path): self.player.play(
                Source(paths), [track_of(p, s, t) for p, s, t in found], i))
            lst.append(row)
        into.append(lst)
        self._snippets_section(into)
        where = label(_("Gespeichert in {ordner} – so, wie der Sender sendet (ohne Umwandlung).", ordner=str(rec.folder)),
                      "dim caption", wrap=True, lines=2)
        where.set_margin_start(28); where.set_margin_end(28); where.set_margin_top(6)
        into.append(where)

    def play_stations(self, stations, start=0):
        """A tap on a station: it plays live, the others of its list behind it (⏮ / ⏭ change the station)."""
        if not stations:
            return
        cat = self._radio()
        src = R.Source(cat, stations, lambda: bool(self.app._setting("hoerverlauf", True)))
        self.player.play(src, [R.track_of(s) for s in stations], start)

    # ---------------------------------------------------------------- the page
    def radio_page(self):
        from .window import label
        cat = self._radio()
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        head = Gtk.Box(margin_start=28, margin_end=28, margin_top=20, margin_bottom=8)
        title = label(_("Radio"), "large-title"); title.set_hexpand(True); head.append(title)
        add = Gtk.Button(icon_name="list-add-symbolic", tooltip_text=_("Sender-Adresse hinzufügen"), css_classes=["flat", "circular"], valign=Gtk.Align.CENTER)
        add.update_property([Gtk.AccessibleProperty.LABEL], [_("Sender-Adresse hinzufügen")])
        add.connect("clicked", lambda *_a: self._radio_add_dialog())
        head.append(add)
        box.append(head)
        search = Gtk.SearchEntry(placeholder_text=_("Sender suchen"), margin_start=28, margin_end=28, margin_bottom=6)
        search.connect("activate", lambda e: e.get_text().strip() and self.push(
            self._radio_list_page(f"„{e.get_text().strip()}“", R.q_name(e.get_text()))))
        box.append(search)
        mine = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(mine)
        home = R.home_country()

        def fill_mine():
            while (c := mine.get_first_child()) is not None:
                mine.remove(c)
            favs, recent = cat.favorites(), cat.recent()
            if favs:
                mine.append(self._spoken_heading(_("Meine Sender")))
                flow = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, margin_start=28, margin_end=28, column_spacing=16,
                                   row_spacing=12, max_children_per_line=12, homogeneous=True)
                for i, s in enumerate(favs):
                    flow.append(self._station_tile(s, favs, i))
                mine.append(flow)
            if recent:
                h = Gtk.Box(); h.append(self._spoken_heading(_("Zuletzt gehört"))); h.get_first_child().set_hexpand(True)
                clear = Gtk.Button(label=_("Löschen"), css_classes=["flat"], valign=Gtk.Align.END, margin_end=28)
                clear.connect("clicked", lambda *_a: cat.forget_recent())
                h.append(clear); mine.append(h)
                mine.append(self._station_list(recent))
            self._recordings_section(mine)
            self._plans_section(mine)
            if not favs and not recent:
                mine.append(label(_("Tippe auf einen Sender, um ihn live zu hören. Mit dem Herz kommt er zu „Meine Sender“."), "dim",
                                  wrap=True, lines=3))
                mine.get_last_child().set_margin_start(28); mine.get_last_child().set_margin_top(6)
        fill_mine()
        # Meine Sender and Zuletzt gehört follow changes made elsewhere (the heart in a list, the player).
        listener = lambda: GLib.idle_add(lambda: (mine.get_root() is not None and fill_mine(), False)[1])
        cat.listeners[:] = [f for f in cat.listeners if getattr(f, "radio_page", False) is False]
        listener.radio_page = True
        cat.listeners.append(listener)
        local_plans(self.app)
        rec = recorder(self.app)
        rec.listeners[:] = [f for f in rec.listeners if getattr(f, "radio_page", False) is False]
        rec.listeners.append(listener)

        box.append(self._spoken_heading(_("Stöbern")))
        browse = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
        region = cat.region()
        for icon, text, go in (
                ("view-grid-symbolic", _("Genres"), lambda: self.push(self._radio_facets_page("genre"))),
                ("network-workgroup-symbolic", _("Länder"), lambda: self.push(self._radio_facets_page("country"))),
                ("preferences-desktop-locale-symbolic", _("Sprachen"), lambda: self.push(self._radio_facets_page("language"))),
                ("mark-location-symbolic", _("In deiner Region: {name}", name=region) if region else _("In deiner Region …"),
                 lambda: self.push(self._radio_list_page(cat.region(), R.q_region(home, cat.region())) if cat.region() else self._radio_facets_page("region"))),
                ("starred-symbolic", _("Weltweit beliebt"), lambda: self.push(self._radio_list_page(_("Weltweit beliebt"), R.q_top())))):
            row = Adw.ActionRow(title=text, activatable=True)
            row.add_prefix(Gtk.Image(icon_name=icon)); row.add_suffix(Gtk.Image(icon_name="go-next-symbolic"))
            row.connect("activated", lambda _r, go=go: go())
            browse.append(row)
        box.append(browse)
        h = Gtk.Box(); h.append(self._spoken_heading(_("Beliebt in {land}", land=self._country_shown(home)))); h.get_first_child().set_hexpand(True)
        all_btn = Gtk.Button(label=_("Alle"), css_classes=["flat"], valign=Gtk.Align.END, margin_end=28)
        all_btn.connect("clicked", lambda *_a: self.push(self._radio_list_page(self._country_shown(home), R.q_country(home))))
        h.append(all_btn); box.append(h)
        top = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(top)
        self._load_stations(R.q_country(home), top, limit=15)
        note = label(_("Senderverzeichnis: radio-browser.info (frei, ohne Konto). LiDio zählt keine Klicks und schickt nur „LiDio“ als Kennung."),
                     "dim caption", wrap=True, lines=3)
        note.set_margin_start(28); note.set_margin_end(28); note.set_margin_top(14); note.set_margin_bottom(28)
        box.append(note)
        return self._page(_("Radio"), self._scroll(box))

    @staticmethod
    def _country_shown(code):
        names = {"DE": _("Deutschland"), "AT": _("Österreich"), "CH": _("Schweiz")}
        return names.get(code, code)

    def _load_stations(self, path, into, limit=None):
        """The kept list at once, the fresh one behind it (older than a day or not there yet) – „Laden verschleiern“."""
        cat = self._radio()

        def show(stations):
            while (c := into.get_first_child()) is not None:
                into.remove(c)
            if stations is None:
                into.append(Gtk.Label(label=_("Das Senderverzeichnis ist gerade nicht erreichbar."), css_classes=["dim"], margin_top=12))
            elif not stations:
                into.append(Gtk.Label(label=_("Keine Sender gefunden."), css_classes=["dim"], margin_top=12))
            else:
                into.append(self._station_list(stations[:limit] if limit else stations))
        kept = cat.kept_stations(path)
        if kept is not None:
            show(kept)
        else:
            into.append(Gtk.Spinner(spinning=True, margin_top=30, halign=Gtk.Align.CENTER))
        if kept is None or cat.is_stale(path):
            def work():
                try:
                    fresh = cat.stations(path, fresh=True)
                except Exception:       # noqa: BLE001
                    fresh = kept
                GLib.idle_add(lambda: (into.get_root() is not None and show(fresh), False)[1])
            threading.Thread(target=work, daemon=True).start()

    def _station_list(self, stations):
        lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
        for s in stations:
            lst.append(self._station_row(s, stations))
        return lst

    def _station_logo(self, s, size):
        c = Cover(size, 8 if size < 100 else 12)
        c.show(s.favicon)
        if not s.favicon:
            c.placeholder.set_from_icon_name("lidio-radio-symbolic")
        return c

    def _heart(self, s):
        cat = self._radio()
        b = Gtk.Button(css_classes=["flat", "circular"], valign=Gtk.Align.CENTER)

        def look():
            on = cat.is_favorite(s.id)
            b.set_child(Gtk.Image(icon_name="lidio-heart-symbolic" if on else "lidio-heart-outline-symbolic"))
            (b.add_css_class if on else b.remove_css_class)("favorite")
            tip = _("Aus „Meine Sender“ entfernen") if on else _("Zu „Meine Sender“")
            b.set_tooltip_text(tip); b.update_property([Gtk.AccessibleProperty.LABEL], [tip])
        b.connect("clicked", lambda *_a: (cat.toggle_favorite(s), look()))
        look()
        return b

    def _station_row(self, s, stations):
        row = Adw.ActionRow(title=GLib.markup_escape_text(s.name), subtitle=GLib.markup_escape_text(s.line()), activatable=True)
        row.set_title_lines(1); row.set_subtitle_lines(1)
        row.add_prefix(self._station_logo(s, 40))
        row.add_suffix(self._heart(s))
        row.connect("activated", lambda *_a: self.play_stations(stations, stations.index(s)))
        return row

    def _station_tile(self, s, favs, i):
        from .window import label
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, width_request=120)
        box.append(self._station_logo(s, 120))
        name = label(s.name, "tile-title"); name.set_max_width_chars(1); name.set_hexpand(True); box.append(name)
        click = Gtk.GestureClick(); click.connect("released", lambda *_a: self.play_stations(favs, i)); box.add_controller(click)
        right = Gtk.GestureClick(button=3)
        right.connect("pressed", lambda g, n, x, y: self._station_popup(box, s, favs, x, y)); box.add_controller(right)
        box.update_property([Gtk.AccessibleProperty.LABEL], [s.name])
        return box

    def _station_popup(self, widget, s, favs, x, y):
        cat = self._radio()
        pop = Gtk.Popover(has_arrow=False); pop.set_parent(widget)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        items = [(_("Abspielen"), lambda: self.play_stations(favs, favs.index(s)))]
        if favs.index(s) > 0:
            items.append((_("Nach vorne"), lambda: cat.move_favorite(favs.index(s), 0)))
        items.append((_("Aufnahme planen …"), lambda: self._plan_dialog(s)))
        items.append((_("Aus „Meine Sender“ entfernen"), lambda: cat.toggle_favorite(s)))
        for text, go in items:
            b = Gtk.Button(label=text, css_classes=["flat"])
            b.get_child().set_xalign(0)
            b.connect("clicked", lambda *_a, go=go: (pop.popdown(), go()))
            col.append(b)
        pop.set_child(col)
        from gi.repository import Gdk
        rect = Gdk.Rectangle(); rect.x, rect.y, rect.width, rect.height = int(x), int(y), 1, 1
        pop.set_pointing_to(rect); pop.popup()

    # ---------------------------------------------------------------- lists and facets
    def _radio_list_page(self, title, path):
        from .window import label
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        h = label(title, "large-title"); h.set_margin_start(28); h.set_margin_top(20); h.set_margin_bottom(8); box.append(h)
        body = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, margin_bottom=28); box.append(body)
        self._load_stations(path, body)
        return self._page(title, self._scroll(box))

    FACET_TITLES = {"genre": _("Genres"), "country": _("Länder"), "language": _("Sprachen"), "region": _("Region wählen")}

    def _radio_facets_page(self, kind):
        from .window import label, run
        cat = self._radio()
        home = R.home_country()
        title = self.FACET_TITLES[kind]
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        h = label(title, "large-title"); h.set_margin_start(28); h.set_margin_top(20); h.set_margin_bottom(8); box.append(h)
        if kind == "region":
            l = label(_("Wähle einmal deine Region – LiDio fragt nicht nach deinem Standort."), "dim", wrap=True, lines=2)
            l.set_margin_start(28); l.set_margin_bottom(6); box.append(l)
        flt = Gtk.SearchEntry(placeholder_text=_("Filtern"), margin_start=28, margin_end=28, margin_bottom=8)
        box.append(flt)
        body = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, margin_bottom=28); box.append(body)
        body.append(Gtk.Spinner(spinning=True, margin_top=30, halign=Gtk.Align.CENTER))

        def shown_name(name, code):
            if kind == "country":
                return self._country_shown(code) if code in ("DE", "AT", "CH") else name
            return name[:1].upper() + name[1:] if kind in ("genre", "language") else name

        def chosen(name, code):
            shown = shown_name(name, code)
            if kind == "genre":
                self.push(self._radio_list_page(shown, R.q_genre(name)))
            elif kind == "country":
                self.push(self._radio_list_page(shown, R.q_country(code)))
            elif kind == "language":
                self.push(self._radio_list_page(shown, R.q_language(name)))
            else:
                cat.set_region(name)
                self.push(self._radio_list_page(name, R.q_region(home, name)))

        def show(facets):
            while (c := body.get_first_child()) is not None:
                body.remove(c)
            lst = Gtk.ListBox(css_classes=["boxed-list"], margin_start=28, margin_end=28, selection_mode=Gtk.SelectionMode.NONE)
            for name, code, count in facets:
                row = Adw.ActionRow(title=GLib.markup_escape_text(shown_name(name, code)), subtitle=_("{n} Sender", n=count), activatable=True)
                row.add_suffix(Gtk.Image(icon_name="go-next-symbolic"))
                row.connect("activated", lambda _r, name=name, code=code: chosen(name, code))
                row.facet_text = shown_name(name, code).lower()
                lst.append(row)
            lst.set_filter_func(lambda r: flt.get_text().strip().lower() in getattr(r, "facet_text", ""))
            flt.connect("search-changed", lambda *_a: lst.invalidate_filter())
            body.append(lst)

        def failed(_m):
            while (c := body.get_first_child()) is not None:
                body.remove(c)
            body.append(Gtk.Label(label=_("Das Senderverzeichnis ist gerade nicht erreichbar."), css_classes=["dim"], margin_top=12))
        run(lambda: cat.facets(kind, home), show, failed)
        return self._page(title, self._scroll(box))

    # ---------------------------------------------------------------- an address by hand
    def _radio_add_dialog(self):
        d = Adw.AlertDialog(heading=_("Sender-Adresse hinzufügen"), body=_("Stream- oder Playlist-Adresse (.m3u, .pls)"))
        lst = Gtk.ListBox(css_classes=["boxed-list"], selection_mode=Gtk.SelectionMode.NONE)
        address = Adw.EntryRow(title=_("Adresse, z. B. https://…/stream.mp3")); name = Adw.EntryRow(title=_("Name (freiwillig)"))
        lst.append(address); lst.append(name)
        problem = Gtk.Label(css_classes=["error"], wrap=True, visible=False, margin_top=8)
        col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); col.append(lst); col.append(problem)
        d.set_extra_child(col)
        d.add_response("cancel", _("Abbrechen")); d.add_response("add", _("Hinzufügen und abspielen"))
        d.set_response_appearance("add", Adw.ResponseAppearance.SUGGESTED)
        d.set_default_response("add"); d.set_close_response("cancel")
        d.set_response_enabled("add", False)
        address.connect("changed", lambda e: d.set_response_enabled("add", bool(e.get_text().strip())))
        cat = self._radio()

        def answered(_d, response):
            if response != "add":
                return
            given, called = address.get_text(), name.get_text()

            def work():
                s = R.own_station(given, called)
                GLib.idle_add(lambda: (done(s), False)[1])

            def done(s):
                if s is None:
                    self.toast(_("Unter dieser Adresse antwortet kein Sender.")); return
                if not cat.is_favorite(s.id):
                    cat.toggle_favorite(s)
                self.play_stations([s])
            threading.Thread(target=work, daemon=True).start()
        d.connect("response", answered)
        d.present(self)
