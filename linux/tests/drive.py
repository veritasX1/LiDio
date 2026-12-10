#!/usr/bin/env python3
"""Drives LiDio for Ubuntu for a test run and renders the window into PNGs (GNOME's screenshot service is closed to other apps).
Steps come as arguments: shot:<name>  wait:<s>  nodialog  page:<radio|start|recent|albums|artists|tracks|genres|favorites|downloaded>  load:first  menu:first  unload:all  album:first  play:first
search:<text>  queue  lyrics  pause  quit.  Use separate XDG_CONFIG_HOME / XDG_CACHE_HOME – never the real ones – and LIDIO_TESTSCHLUESSEL=1
(passwords in the test config, not the keyring).
  python3 tests/drive.py <out folder> step …"""
import os, sys, time
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from gi.repository import GLib, Gtk, Graphene
from lidio.application import Application

out, steps = sys.argv[1], sys.argv[2:]
os.makedirs(out, exist_ok=True)
app = Application()
# Olaf's own LiDio may be running – the test run is a second, separate instance (not handed over to his window).
from gi.repository import Gio
app.set_flags(app.get_flags() | Gio.ApplicationFlags.NON_UNIQUE)


def shot(name, last=True):
    w = app.window
    # Michelle 11.11.: right after scrolling the window still waits for its layout and a snapshot then is empty (no picture) – on
    # screen GTK lays out before every frame; here the pending work is done first.
    ctx = GLib.MainContext.default()
    for _i in range(50):
        if not ctx.pending():
            break
        ctx.iteration(False)
    width, height = w.get_width(), w.get_height()
    paintable = Gtk.WidgetPaintable.new(w)
    whole = Gtk.Snapshot()
    paintable.snapshot(whole, width, height)
    base = whole.to_node()
    if base is None:            # the window itself not laid out yet – the glass alone on white would look like a picture
        if last:
            print("Bild:", name, "LEER (Fenster noch nicht angeordnet)", flush=True)
        return False
    snap = Gtk.Snapshot()
    snap.append_node(base)
    # Michelle 11.11.: inside a picture of the whole window the glass cannot draw what is behind it (its source is part of that very
    # picture) – only its tint showed, over the sharp covers. Each glass is drawn once more on top, alone, as the screen shows it.
    for glass in (getattr(w, "side", None), getattr(w, "capsule", None)):
        if glass is None or not glass.get_mapped() or glass.get_width() <= 0:
            continue
        # The paintable's picture is the widget's bounds (with its shadow) at their own size – placed there, never scaled.
        ok, b = glass.compute_bounds(w)
        if ok:
            gp = Gtk.WidgetPaintable.new(glass)
            snap.save(); snap.translate(Graphene.Point().init(b.get_x(), b.get_y()))
            gp.snapshot(snap, gp.get_intrinsic_width() or b.get_width(), gp.get_intrinsic_height() or b.get_height())
            snap.restore()
    node = snap.to_node()
    if node:
        # Broadway's own renderer leaves blur out – the Cairo renderer draws every node as the real screen does.
        from gi.repository import Gsk, Gdk
        r = Gsk.CairoRenderer()
        r.realize_for_display(Gdk.Display.get_default())
        tex = r.render_texture(node, Graphene.Rect().init(0, 0, width, height))
        r.unrealize()
        tex.save_to_png(os.path.join(out, name + ".png"))
        print("Bild:", name, flush=True)
        return True
    if last:
        print("Bild:", name, "LEER (Fenster noch nicht angeordnet)", flush=True)
    return False


def first_tile():
    # the first album tile on the visible page
    def walk(w):
        if isinstance(w, Gtk.FlowBoxChild):
            return w
        c = w.get_first_child()
        while c:
            r = walk(c)
            if r:
                return r
            c = c.get_next_sibling()
    page = app.window.nav.get_visible_page()
    return walk(page.get_child()) if page else None


SHOT_TRIES = {}


def step(i=0):
    if i >= len(steps):
        return False
    s = steps[i]; arg = s.split(":", 1)[1] if ":" in s else ""
    delay = 300
    w = app.window
    if s.startswith("wait"):
        delay = int(float(arg) * 1000)
    elif s == "radio:test":
        # Card af556d77: a made-up station whose file is not there – the bar shows LIVE and „Verbinde neu …“, no sound, no net.
        from lidio import radio as R
        w.play_stations([R.Station("test", "Testwelle Nord", "file:///nonexistent/lidio-radio-test.mp3", tags=("pop",), codec="MP3", bitrate=128)])
    elif s == "radio:local":
        # Card 37c2cccc: a made-up ICY station in this process (endless „A“ bytes with two titles) – recorded, never sent anywhere.
        import threading
        from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
        from lidio import radio as R

        class Fake(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                self.send_response(200); self.send_header("Content-Type", "audio/mpeg"); self.send_header("icy-metaint", "1000"); self.end_headers()
                try:
                    for i in range(100000):
                        raw = ("StreamTitle='Testband - Lied %d';" % (i // 20)).encode(); n = (len(raw) + 15) // 16
                        self.wfile.write(b"A" * 1000 + bytes([n]) + raw.ljust(n * 16, b"\0")); __import__("time").sleep(0.02)
                except OSError:
                    pass
        srv = ThreadingHTTPServer(("127.0.0.1", 0), Fake)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        w.play_stations([R.Station("lokal", "Testwelle Süd", f"http://127.0.0.1:{srv.server_port}/live", tags=("pop",), codec="MP3", bitrate=128)])
    elif s == "plan":
        # Card 37c2cccc: the plan dialog for the made-up station (a plan here, in the test's own config).
        from lidio import radio as R
        w._plan_dialog(R.Station("lokal", "Testwelle Süd", "http://127.0.0.1:9/live", codec="MP3", bitrate=128))
        print("Dialog offen:", w.get_visible_dialog() is not None, flush=True)
    elif s == "plan:save":
        from lidio.radioui import local_plans
        local_plans(w.app).save({"sender": "Testwelle Süd", "url": "http://127.0.0.1:9/live", "sendung": "Morgenmagazin", "start": "06:00",
                                 "dauer": 90, "tage": [0, 1, 2, 3, 4], "behalten": 5, "bis": {"art": "nie"}})
        local_plans(w.app).save({"sender": "Testwelle Nord", "url": "http://127.0.0.1:9/n", "sendung": "Lange Nacht", "start": "23:05",
                                 "dauer": 175, "tage": [5], "bis": {"art": "anzahl", "wert": 4}})
    elif s == "recchoice":
        w.toggle_recording()                 # card ab24312a: the choice opens (whole show / songs one by one / plan)
        def report():
            pop = w.lcd_rec.get_last_child()
            col = pop.get_child() if isinstance(pop, Gtk.Popover) else None
            kids = []
            c = col.get_first_child() if col else None
            while c is not None:
                kids.append((c.get_label() if isinstance(c, Gtk.Button) else c.get_label(), c.get_sensitive())); c = c.get_next_sibling()
            print("Auswahl:", isinstance(pop, Gtk.Popover) and pop.get_visible(), kids, flush=True)
        GLib.timeout_add(500, lambda: (report(), False)[1])
    elif s == "rec":
        w.toggle_recording()
    elif s == "nodialog":
        # Card af556d77: without a server the sign-in dialog lies over every page – closed for the pictures of pages that need none.
        d = w.get_visible_dialog()
        if d is not None:
            d.force_close()
    elif s.startswith("shot"):
        # An empty snapshot (layout pending after scrolling; headless the frame clock ticks rarely) is taken again, up to 5 s.
        tries = SHOT_TRIES.get(i, 0)
        if not shot(arg, last=tries >= 50):
            if tries < 50:
                SHOT_TRIES[i] = tries + 1
                GLib.timeout_add(100, step, i)
                return False
    elif s.startswith("page"):
        w.show_page(arg)
    elif s.startswith("down:"):
        # The visible page scrolled down by <px> (or to a heading's text: down:=Kategorien entdecken).
        page = w.nav.get_visible_page()
        sc = page.get_child() if page else None
        while sc is not None and not isinstance(sc, Gtk.ScrolledWindow):
            sc = sc.get_first_child()
        if sc is not None:
            adj = sc.get_vadjustment()
            if arg.startswith("="):
                def find(x):
                    while x is not None:
                        if isinstance(x, Gtk.Label) and x.get_label() == arg[1:]:
                            return x
                        y = find(x.get_first_child())
                        if y:
                            return y
                        x = x.get_next_sibling()
                found = find(sc.get_child())
                ok, pt = found.compute_point(sc.get_child(), Graphene.Point()) if found else (False, None)
                if ok:
                    adj.set_value(pt.y - 20)
                print("unten bei", arg[1:], "gefunden" if ok else "NICHT gefunden", flush=True)
            else:
                adj.set_value(adj.get_value() + float(arg))
    elif s.startswith("netz:"):
        # LiDio privat: netz:kategorie (the first category of YouTube Music) or netz:top (the German top titles as a list).
        from lidio import privat as P
        from lidio.privat import ui as U
        if arg == "kategorie":
            g = P.genres()[0]; print("Kategorie:", g[1], flush=True); w.push(U.genre_page(w, g))
        else:
            w.push(U.web_list_page(w, P.WebItem(P.TOP_DE, "Top-Titel Deutschland", "YouTube Music")))
    elif s == "heard":
        w.nav.replace([w.downloaded_page(True)])
    elif s == "sections":
        # Which section headings the visible page has (for „Neu“ from the net).
        page = w.nav.get_visible_page()
        def walk(x, out):
            while x is not None:
                if isinstance(x, Gtk.Label) and "section-title" in x.get_css_classes():
                    out.append(x.get_label())
                walk(x.get_first_child(), out); x = x.get_next_sibling()
            return out
        print("Abschnitte:", walk(page.get_child(), []), flush=True)
    elif s.startswith("album:") and arg != "first":
        def walk(x):
            if isinstance(x, Gtk.Label) and x.get_text() == arg:
                return x
            c = x.get_first_child()
            while c:
                r = walk(c)
                if r:
                    return r
                c = c.get_next_sibling()
        l = walk(w.nav.get_visible_page().get_child())
        box = l.get_parent() if l else None
        if box:
            for c in box.observe_controllers():
                if isinstance(c, Gtk.GestureClick) and c.get_button() in (0, 1):
                    c.emit("released", 1, 10, 10); break
    elif s.startswith("size:"):
        wd, ht = arg.split("x"); w.set_default_size(int(wd), int(ht))
    elif s == "dark":
        from gi.repository import Adw
        Adw.StyleManager.get_default().set_color_scheme(Adw.ColorScheme.FORCE_DARK)
    elif s == "album:first":
        t = first_tile()
        box = t.get_child() if t else None
        print("Album-Kachel:", bool(box), flush=True)
        if box:
            for c in box.observe_controllers():
                if isinstance(c, Gtk.GestureClick) and c.get_button() in (0, 1):
                    c.emit("released", 1, 10, 10); break
    elif s == "play:first":
        p = w.nav.get_visible_page()
        def find(x):
            if isinstance(x, Gtk.ListBox) and x.has_css_class("tracklist"):
                return x
            c = x.get_first_child()
            while c:
                r = find(c)
                if r:
                    return r
                c = c.get_next_sibling()
        lb = find(p.get_child())
        if lb and lb.get_row_at_index(0):
            lb.emit("row-activated", lb.get_row_at_index(0))
    elif s in ("load:first", "menu:first"):
        p = w.nav.get_visible_page()
        def find(x):
            if isinstance(x, Gtk.ListBox) and x.has_css_class("tracklist"):
                return x
            c = x.get_first_child()
            while c:
                r = find(c)
                if r:
                    return r
                c = c.get_next_sibling()
        lb = find(p.get_child()); row = lb.get_row_at_index(0) if lb else None
        if row and s == "load:first":
            app.offline.download([row.track])
        elif row:
            w._row_menu(lb, row, 200, 10, None)
    elif s.startswith("playlist:"):
        p = next((p for p in w._playlists if arg.lower() in p.name.lower()), None) or (w._playlists or [None])[0]
        if p:
            w.show_page(("playlist", p.id, p.name))
    elif s.startswith("remote:"):
        from lidio import importing as I
        w.push(w.remote_page(I.RemoteList("Deezer", arg, "")))
    elif s == "transfer":
        # the import page with the remote list's titles, compared – nothing is created
        p = w.nav.get_visible_page()
        def btn(x):
            if isinstance(x, Gtk.Button) and x.get_icon_name() == "network-server-symbolic" and x.has_css_class("download-button"):
                return x
            c = x.get_first_child()
            while c:
                r = btn(c)
                if r:
                    return r
                c = c.get_next_sibling()
        b = btn(p.get_child()); b and b.emit("clicked")
    elif s == "compare":
        p = w.nav.get_visible_page()
        def red(x):
            if isinstance(x, Gtk.Button) and x.has_css_class("red-button") and x.get_visible():
                return x
            c = x.get_first_child()
            while c:
                r = red(c)
                if r:
                    return r
                c = c.get_next_sibling()
        b = red(p.get_child()); b and b.emit("clicked")
    elif s == "now":
        w.open_now_playing()
    elif s == "classic":
        app._set("modern", False); w.apply_look()
    elif s == "modern":
        app._set("modern", True); w.apply_look()
    elif s.startswith("mini:"):
        app._set("klein", "winamp" if arg == "winamp" else "apple"); app.open_mini()
    elif s.startswith("minishot:"):
        m = app.mini
        width, height = m.get_width(), m.get_height()
        pt = Gtk.WidgetPaintable.new(m); snap = Gtk.Snapshot(); pt.snapshot(snap, width, height)
        node = snap.to_node()
        print("mini", width, height, m.get_mapped(), node, flush=True)
        if node:
            m.get_renderer().render_texture(node, Graphene.Rect().init(0, 0, width, height)).save_to_png(os.path.join(out, arg + ".png")); print("Bild:", arg, flush=True)
    elif s.startswith("wa:"):
        # Winamp window: wa:vis=<0-2>, wa:bal=<-1…1>, wa:preset=<name>, wa:extra=<n>, wa:sel=<i,j>, wa:sort=<titel|interpret>
        m, (key, _, val) = app.mini, arg.partition("=")
        if key == "vis": m._vis_set(vis=int(val))
        elif key == "thin": m._vis_set(thick=False)
        elif key == "bal": m.balance = float(val); m.player.set_balance(m.balance); m._invalidate()
        elif key == "preset": m._preset(val)
        elif key == "extra": m.pl_extra = int(val); m._resize()
        elif key == "wide": m.pl_wide = int(val); m._resize()
        elif key == "prof":
            # Python time on the main thread for 3 s, the costliest functions.
            import cProfile, pstats
            pr = cProfile.Profile(); pr.enable()
            def done():
                pr.disable(); pstats.Stats(pr).sort_stats("tottime").print_stats(18); return False
            GLib.timeout_add(3000, done)
        elif key == "count":
            # How often the big picture and the still picture are drawn in 3 s.
            import time
            n = {"draw": 0, "still": 0}; od = m._draw
            def d(*a):
                n["draw"] += 1
                if getattr(m, "_dirty", True): n["still"] += 1
                return od(*a)
            m.area.set_draw_func(d)
            GLib.timeout_add(3000, lambda: (print("je 3 s:", n, flush=True), False)[1])
        elif key == "fps":
            # Counts drawn frames for 3 s, with the process's CPU time over the same span.
            import time
            orig = m._draw_vis; count = [0]
            import cProfile, pstats, io
            prof = cProfile.Profile()
            def counting(kind, cr):
                count[0] += kind == "main"; prof.enable(); r = orig(kind, cr); prof.disable(); return r
            m._draw_vis = counting
            t0, c0 = time.monotonic(), time.process_time()
            def report():
                dt = time.monotonic() - t0
                print(f"fps: {count[0] / dt:.1f}  cpu: {100 * (time.process_time() - c0) / dt:.0f} %", flush=True)
                out = io.StringIO(); pstats.Stats(prof, stream=out).sort_stats("cumulative").print_stats(14); print(out.getvalue()[-2600:], flush=True)
                return False
            GLib.timeout_add(3000, report)
        elif key == "menu":
            bottom = 116 + (116 if m.eq_open else 0) + m._pl_height() - 38 + 8
            x = {"add": 14, "rem": 43, "sel": 72, "misc": 101}.get(val, m._pl_width() - 46)
            m.pl_menu = (val, x, bottom); m.pointer = (x + 5, bottom - 10); m._invalidate()
        elif key == "sel": m.pl_sel = {int(x) for x in val.split(",")}; m._invalidate()
        elif key == "remove": m.actions.activate_action("entfernen", None)
        elif key == "sort": m.actions.activate_action("nachtitel" if val == "titel" else "nachinterpret", None)
        print("pan:", round(m.player.pan.get_property("panorama"), 2), "bands:", m.bands[:3], "rows:", len(m.player.order), flush=True)
    elif s == "hover":
        app.mini.add_css_class("hover")
    elif s.startswith("scope:"):
        w.search_scope = arg; w._search(w.search.get_text().strip())
    elif s == "unload:all":
        app.offline.remove(app.offline.tracks())
    elif s.startswith("search"):
        w.search.set_text(arg)
    elif s == "queue":
        w.queue_btn.set_active(not w.queue_btn.get_active())
    elif s == "lyrics":
        w.lyrics_btn.set_active(not w.lyrics_btn.get_active())
    elif s == "pause":
        app.player.pause()
    elif s == "volume0":
        app.player.set_volume(0.0); w.volume.set_value(0.0)
    elif s == "measure":
        # Card a9a752f0: the capsule's minimum width, part by part (for the glass sidebar layout)
        c = w.capsule; ch = c.get_first_child(); parts = []
        while ch is not None:
            parts.append((type(ch).__name__, ch.measure(Gtk.Orientation.HORIZONTAL, -1)[0])); ch = ch.get_next_sibling()
        print("Kapsel min", c.measure(Gtk.Orientation.HORIZONTAL, -1)[0], parts, "Fenster", w.get_width(), flush=True)
    elif s.startswith("rate:"):
        # The speed chip beside Weiter (Michelle 11.11.: no gap at 1×) – without a title playing, set the value and tell the window.
        app.player.rate = float(arg); w._player_changed("rate")
    elif s == "gaps":
        names = [("Weiter", w.next_btn), ("Tempo", w.speed_slot), ("Wiederholen", w.repeat_btn)]
        print("Lage", [(n, round(b.compute_bounds(w)[1].get_x()), b.get_width()) for n, b in names], flush=True)
    elif s.startswith("shelf:"):
        # Olaf 11.11. ("Seitenleiste durchlaufen: ja"): the first sideways shelf on the page – scrolled by <px>, then where its tiles
        # and the page's heading are (x in the window) and whether the glass sidebar lies over them.
        found = []
        def find(wd):
            if isinstance(wd, Gtk.ScrolledWindow) and wd.get_policy()[1] == Gtk.PolicyType.NEVER and wd.get_mapped():
                found.append(wd); return
            c = wd.get_first_child()
            while c is not None:
                find(c); c = c.get_next_sibling()
        find(w.nav.get_visible_page())
        # the longest shelf – the one that really scrolls
        sh = max(found, key=lambda x: x.get_hadjustment().get_upper(), default=None)
        if sh is None:
            print("Regal: keins", flush=True)
        else:
            sh.get_hadjustment().set_value(float(arg))
            # Michelle 11.11.: a timer here crossed a shot taken right after it (no picture) – measured at once instead; the tiles'
            # x follow the scrolling only after the next frame, the step "tree" afterwards shows the glass's state.
            def report():
                inner = sh.get_child().get_child()
                xs = []
                c = inner.get_first_child()
                while c is not None:
                    xs.append(round(c.compute_bounds(w)[1].get_x())); c = c.get_next_sibling()
                side = w.side.compute_bounds(w)[1]
                print("Regal x", round(sh.compute_bounds(w)[1].get_x()), "Kacheln", xs[:5], "Leiste bis", round(side.get_x() + side.get_width()), flush=True)
                return False
            report()
    elif s == "tree":
        # Michelle 11.11.: does the sidebar's glass take a source that contains the glass itself? And did its real drawing fail?
        side, src = w.side, w.side.source
        print("Glasquelle", type(src).__name__, "enthält Leiste:", side.is_ancestor(src), "Leiste enthält Quelle:", src.is_ancestor(side),
              "failed:", side.failed, "tint:", side.tint_alpha, flush=True)
    elif s == "parts":
        # Which part gives no picture? (Michelle 11.11.: empty shots right after scrolling a shelf)
        for name, wd in (("Fenster", w), ("Inhalt", w.faded), ("Leiste", w.side), ("Kapsel", w.capsule), ("Seite", w.nav)):
            sn = Gtk.Snapshot(); Gtk.WidgetPaintable.new(wd).snapshot(sn, max(1, wd.get_width()), max(1, wd.get_height()))
            print("Teil", name, "Bild" if sn.to_node() else "LEER", "busy" if getattr(wd, "busy", False) else "", flush=True)
    elif s.startswith("fakeartists:"):
        # Michelle 11.11. (7,709 artists, page empty for 9 s): a server whose first 200 come at once and the whole list after 2 s –
        # sorted like Emby's SortName ("The Beatles" under B), not like LiDio's headings.
        import time as _t, random as _r
        from lidio.servers import Artist
        rnd = _r.Random(7); words = ["Alpha", "Beta", "Delta", "Echo", "Omega", "Zulu", "Kilo", "Lima", "Nord", "Süd", "Ärger", "Öl"]
        fake = [Artist(f"id{i}", (rnd.choice(["The ", "", "", "", "!", "1 "]) + rnd.choice(words) + f" {i}")) for i in range(int(arg))]
        def sortname(a):
            n = a.name
            return n[4:] if n.startswith("The ") else n
        emby = sorted(fake, key=lambda a: sortname(a).lower())
        def artists(first=None):
            if first:
                return [a for a in emby if sortname(a)[:1].upper() >= "A"][:first]
            _t.sleep(2); return list(emby)
        w.server.artists = artists
        w.fake_artists = fake
    elif s == "artistcheck":
        from lidio.window import alpha_sections
        page = w.nav.get_visible_page(); found = []
        def walk(wd):
            if isinstance(wd, Gtk.ListView): found.append(wd); return
            c = wd.get_first_child()
            while c is not None: walk(c); c = c.get_next_sibling()
        walk(page); store = found[0].get_model().get_model()
        got = [x if isinstance(x, str) else x.id for x in (store.get_item(i).x for i in range(store.get_n_items()))]
        # Without fakeartists (a real server, Michelle 11.11.): what the list holds, sorted again, must be the list itself.
        source = getattr(w, "fake_artists", None) or [store.get_item(i).x for i in range(store.get_n_items()) if not isinstance(store.get_item(i).x, str)]
        want = []
        for letter, group in alpha_sections(source, lambda a: a.name):
            want.append(letter); want.extend(a.id for a in group)
        wt = getattr(page.get_child(), "waiting", None)
        print("Ladeanzeige", wt is not None and wt.get_visible() and wt.get_mapped(), wt.get_allocated_height() if wt else None, flush=True)
        print("Interpreten-Zeilen", len(got), "von", len(want), "Reihenfolge stimmt" if got == want else ("Anfang stimmt" if got == want[:len(got)] else "TEILFOLGE" if set(got) <= set(want) else "FALSCH"), flush=True)
    elif s == "next":
        app.player.next()
    elif s.startswith("queuetab:"):
        (w.history_tab if arg == "verlauf" else w.next_tab).set_active(True)
    elif s == "queuerows":
        n = 0
        while (r := w.queue_list.get_row_at_index(n)) is not None:
            n += 1
        print("Warteschlange", "Verlauf" if w.history_tab.get_active() else "Als Nächstes", n, "Zeilen; Zufall", w.q_shuffle_btn.get_active(),
              "= Kapsel", w.shuffle_btn.get_active(), flush=True)
    elif s == "widths":
        # Which part asks for more room than the window has (classic look with the queue open, 11.11.)
        def mw(x): return x.measure(Gtk.Orientation.HORIZONTAL, -1)[0] if x is not None else None
        tv = getattr(w, "toolbar_view", None)
        print("Breiten min: Fenster-Inhalt", mw(tv), "Kopf", mw(tv.get_top_bar_style and w.header) if hasattr(w, "header") else None,
              "Split", mw(w.split), "inner", mw(w.inner), "Seite", mw(w.nav), "Leiste", mw(w.queue_panel),
              "collapsed", w.inner.get_collapsed(), "Fenster", w.get_width(), flush=True)
    elif s == "kapsel":
        # Card 80ec836d: which part of the player capsule asks for how much width (narrow windows)
        def mw(x): return x.measure(Gtk.Orientation.HORIZONTAL, -1)[0]
        def walk(x, depth):
            c = x.get_first_child()
            while c is not None:
                if c.get_visible():
                    print("  " * depth, type(c).__name__, ".".join(c.get_css_classes()), "min", mw(c), "hat", c.get_width(), flush=True)
                    if depth < 3:
                        walk(c, depth + 1)
                c = c.get_next_sibling()
        # Michelle 11.11.: measure() of the capsule counts its margins (start 244 beside the sidebar) – that is the "min 832"
        print("Kapsel min ohne Ränder", mw(w.capsule) - w.capsule.get_margin_start() - w.capsule.get_margin_end(),
              "Fenster-Minimum", w.get_size_request()[0], "hat", w.capsule.get_width(), "links", w.capsule.get_margin_start(), "Fenster", w.get_width(),
              "Leiste", w.progress.get_width(), flush=True)
        walk(w.capsule, 1)
    elif s == "abstand":
        ch = w.nav.get_visible_page().get_child()
        inner = ch.get_child() if isinstance(ch, Gtk.ScrolledWindow) else ch
        if isinstance(inner, Gtk.Viewport): inner = inner.get_child()
        print("Seitenabstand links", inner.get_margin_start(), "oben", inner.get_margin_top(), "modern", app._setting("modern", True),
              "Leiste sichtbar", w.side.get_visible(), "Kapsel links", w.capsule.get_margin_start(), flush=True)
    elif s == "npsizes":
        # Michelle 11.11. (b1768b44): how big are the big player's symbols really?
        np = getattr(w, "now", None)
        npout = []
        def walk(x):
            if isinstance(x, Gtk.Button):
                img = x.get_first_child()
                while img is not None and not isinstance(img, (Gtk.Image, Gtk.DrawingArea)):
                    img = img.get_first_child()
                lab = x.get_tooltip_text() or type(x).__name__
                npout.append((lab[:14], x.get_width(), img.get_width() if img is not None else None))
                return
            c = x.get_first_child()
            while c is not None: walk(c); c = c.get_next_sibling()
        if np is not None: walk(np)
        print("Großer Player:", npout, "Cover", np.cover.get_size_request()[1] if np else None, "Höhe", w.get_height(),
              "Liedtext an", np.lyrics_btn.get_active() if np else None, flush=True)
    elif s.startswith("toast:"):
        # Card b1ebba39: a toast with the given text; "toastpos" afterwards says where it lies against the capsule
        w.toast(arg)
    elif s == "toastpos":
        def find(widget, kind):
            if widget.get_css_name() == kind:
                return widget
            c = widget.get_first_child()
            while c is not None:
                got = find(c, kind)
                if got is not None:
                    return got
                c = c.get_next_sibling()
        t = find(w.toasts, "toast")
        def box(x):
            ok, b = x.compute_bounds(w) if x is not None else (False, None)
            return (round(b.get_y()), round(b.get_y() + b.get_height())) if ok else None
        tb, cb = box(t), box(w.capsule) if w.capsule.get_visible() else None
        print("Toast", tb, "Kapsel", cb, "frei" if not tb or not cb or tb[1] <= cb[0] else "ÜBERDECKT",
              "Abstand", getattr(w, "_clear_h", None), "Klassen", w.toasts.get_css_classes(), "Ebene", w.toasts.get_height(), flush=True)
    elif s.startswith("action:"):
        # Card 3a4fde69: an app action as its shortcut would (close-window, new-playlist, volume-up/down, show-current)
        app.activate_action(arg, None)
        print("Aktion", arg, "Lautstärke", round(app.player.volume(), 2), "Seite", w.nav.get_visible_page().get_title(),
              "Fenster sichtbar", w.get_visible(), flush=True)
    elif s.startswith("textscale:"):
        # Card eb40c659: GNOME's text scaling (125 % „Große Schrift“, 200 %) – as gtk-xft-dpi, the way the desktop sets it.
        Gtk.Settings.get_default().set_property("gtk-xft-dpi", int(96 * 1024 * float(arg)))
    elif s == "fonts":
        def fs(x):
            ctx = x.get_pango_context(); d = ctx.get_font_description()
            lay = x.get_layout() if isinstance(x, Gtk.Label) else None
            return round(lay.get_pixel_size()[1]) if lay else None
        found = {}
        def walk(x):
            if isinstance(x, Gtk.Label):
                for c in ("large-title", "section-title", "album-title", "queue-heading", "np-title"):
                    if x.has_css_class(c) and c not in found and x.get_mapped():
                        found[c] = (x.get_label()[:16], fs(x))
            c = x.get_first_child()
            while c is not None: walk(c); c = c.get_next_sibling()
        walk(w)
        qp = w.queue_panel
        ok, b = qp.compute_bounds(w)
        print("Schrift:", found, "Leiste rechts", round(b.get_x() + b.get_width()) if ok and qp.get_mapped() else None, "Fenster", w.get_width(), flush=True)
    elif s == "fakeextras":
        # Card da6a91d1: the local test folder has no artist text/top titles – a server answer made up from its own titles
        srv = w.server
        def extras(artist_id):
            tracks = srv.tracks(50)
            from lidio.servers import Artist
            return {"picture": None, "about": "Eine Testband aus Testtönen. Nur für die Prüfung.",
                    "top": tracks[:5], "similar": [Artist("x" + str(i), f"Testband {i}") for i in range(4)]}
        srv.artist_extras = extras
    elif s.startswith("netname:"):
        # LiDio privat: the test artists do not exist in the net – look up <name> there instead (only for the picture).
        from lidio import privat as P
        real = P.find_artist
        P.find_artist = lambda _n, real=real: real(arg)
    elif s == "artist:first":
        a = w.server.artists()[0]
        w.push(w.artist_page(a.id))
    elif s == "spoken" or s.startswith("spoken:"):
        # Card c16e4957: the playing title counts as a podcast episode (⟲15 / 15⟳, speed, sleep timer).
        if app.player.current is None:      # no sound here (play:first does not start without audio) – the queue alone
            ts = w.server.tracks()
            if arg == "long":       # Card 02e36a5c: the longest title (a file without chapters → 15-min parts)
                ts = sorted(ts, key=lambda t: -(t.duration or 0))
            app.player.play(w.server, ts[:2]); app.player.pause()
        app.spoken.mark([app.player.current]); app.player._changed("state")
    elif s.startswith("sleep:"):
        app.sleep.at_end() if arg == "end" else app.sleep.minutes(int(arg))
    elif s == "chapters":
        # Card 02e36a5c: the chapter list of Now Playing (or the bar) opened.
        b = w.now.chapter_btn if (w.now and w.top.get_visible_child_name() == "now") else w.chapter_btn
        b.popup()
        globals()["_pop"] = b.pop
    elif s == "sleepmenu":
        # Card 675bbc17: the moon's menu (with „Am Ende des Kapitels“ when there are chapters).
        b = w.now.sleep_btn if (w.now and w.top.get_visible_child_name() == "now") else w.sleep_btn
        b.popup()
        globals()["_pop"] = b.get_popover()
    elif s.startswith("popshot:"):
        # The open popover is a surface of its own – not in the window's picture; drawn alone (its child, on the card colour).
        pop = globals().get("_pop")
        kid = pop.get_child() if pop else None
        if kid is not None and kid.get_width() > 0:
            pt = Gtk.WidgetPaintable.new(kid); snap = Gtk.Snapshot()
            wd, ht = kid.get_width(), kid.get_height()
            from gi.repository import Gdk
            rgba = Gdk.RGBA(); from gi.repository import Adw; rgba.parse("#383838" if Adw.StyleManager.get_default().get_dark() else "#ffffff")
            snap.append_color(rgba, Graphene.Rect().init(0, 0, wd, ht)); pt.snapshot(snap, wd, ht)
            node = snap.to_node(); r = app.window.get_renderer()
            tex = r.render_texture(node, Graphene.Rect().init(0, 0, wd, ht)); tex.save_to_png(os.path.join(out, arg + ".png"))
            print("Bild:", arg, flush=True)
    elif s.startswith("seek:"):
        app.player.seek(float(arg))
    elif s.startswith("book:"):
        # Card 675bbc17: the folder's longest title as an audio book of one file, a quarter heard; „page“ its page, „tab“ the tab.
        from lidio import spoken as S
        t = max(w.server.tracks(), key=lambda x: x.duration or 0)
        show = S.Show("buch1", "Das lange Buch", "Max Muster", None, [S.Episode(t)])
        w.server.spoken_libraries = lambda: [S.Library("hb", "Hörbücher", "books")]
        w.server.spoken = lambda lib: [show]
        app.spoken.mark([t]); app.spoken.keep_place(t.id, int((t.duration or 0) * 0.55))
        if arg == "page":
            w.push(w.show_spoken("buch1", "Das lange Buch", "books"))
        elif arg == "tab":
            w.push(w.spoken_page("books"))
        elif arg == "dark":
            from gi.repository import Adw
            Adw.StyleManager.get_default().set_color_scheme(Adw.ColorScheme.FORCE_DARK)
    elif s.startswith("series:"):
        # Card 444f277b: the folder's titles as three books, two of them the series „Testreihe“ (Band 1, 2); „tab“, „page“ (series), „book“.
        from lidio import spoken as S
        ts = sorted(w.server.tracks(), key=lambda x: -(x.duration or 0))
        # Card 0ff92dca/7884e0cc: with genres and a blurb.
        blurb = " ".join(f"Satz {n} des Klappentexts, der lang genug ist, um umzubrechen." for n in range(1, 13))
        shows = [S.Show("buch1", "Das lange Buch", "Max Muster", None, [S.Episode(ts[0])], "Testreihe", 2, about=blurb, genres=["Fantasy", "Liebesroman"]),
                 S.Show("buch2", "Der Anfang", "Max Muster", None, [S.Episode(ts[1])], "Testreihe", 1, genres=["Fantasy"]),
                 S.Show("buch3", "Ganz allein", "Erika Muster", None, [S.Episode(ts[2])] if len(ts) > 2 else [], "Einzelreihe", 4, genres=["Krimi & Thriller"])]
        w.server.spoken_libraries = lambda: [S.Library("hb", "Hörbücher", "books")]
        w.server.spoken = lambda lib: S.book_order(shows)
        app.spoken.mark([ts[0], ts[1]], book=True); app.spoken.keep_place(ts[0].id, int((ts[0].duration or 0) * 0.55))
        if arg == "tab":
            w.push(w.spoken_page("books"))
        elif arg == "page":
            w.push(w.show_series("Testreihe"))
        elif arg == "book":
            w.push(w.show_spoken("buch1", "Das lange Buch", "books"))
        elif arg == "edit":
            # Card 5b566a07: „Reihe bearbeiten“ on the book's page.
            w._spoken_cache = {"books": S.book_order(shows)}
            w.push(w.show_spoken("buch1", "Das lange Buch", "books")); w._series_dialog(shows[0])
    elif s.startswith("view:"):
        # Card 0ff92dca: „Bücher | Reihen | Autoren“ (0, 1, 2) on the open tab.
        app.spoken.view = int(arg); w._spoken_redraw()
    elif s.startswith("genre:"):
        w._book_genre = arg or None; w._spoken_redraw()
    elif s.startswith("coll:"):
        # Card 444f277b: three books – one begun, one on „Möchte ich hören“, one finished; „tab“, „book“ (with two booklets), „search“.
        from lidio import spoken as S
        import types, lidio.window as W
        ts = sorted(w.server.tracks(), key=lambda x: -(x.duration or 0))
        shows = [S.Show("buch1", "Das lange Buch", "Max Muster", None, [S.Episode(ts[0])]),
                 S.Show("buch2", "Frankenstein", "Mary Shelley", None, [S.Episode(ts[1])], wanted=True),
                 S.Show("buch3", "Ganz allein", "Erika Muster", None, [S.Episode(ts[2])] if len(ts) > 2 else [S.Episode(ts[1])])]
        w.server.spoken_libraries = lambda: [S.Library("hb", "Hörbücher", "books")]
        w.server.spoken = lambda lib: S.book_order(shows)
        w.server.set_favorite_item = lambda kind, i, on: True
        w.server.search_spoken = lambda q: [S.SpokenHit("buch2", "Frankenstein", "Mary Shelley", None, "books")]
        app.spoken.mark([e.track for x in shows for e in x.episodes], book=True)
        app.spoken.keep_place(ts[0].id, int((ts[0].duration or 0) * 0.55))
        app.spoken.heard[shows[2].episodes[0].track.id] = True
        w.account = w.account or {"id": "test"}
        if arg == "tab":
            w.push(w.spoken_page("books"))
        elif arg == "book":
            W.PRIVAT = types.SimpleNamespace(companions=lambda acc, fid: [("Begleitheft zu Frankenstein.pdf", 2_400_000), ("Frankenstein.epub", 480_000)],
                                             fetch_companion=lambda *a: False)
            w.server.kind = "emby"; w.push(w.show_spoken("buch2", "Frankenstein", "books"))
        elif arg == "search":
            w._search("Frankenstein")
    elif s.startswith("skip:"):
        # Card 444f277b: the jump as set („30,45“), the buttons follow.
        b, f = (int(x) for x in arg.split(","))
        app.player.skip_back, app.player.skip_forward = b, f; app.player._changed("spoken")
    elif s == "playbook":
        # Card 675bbc17: the longest title plays (paused) as an audio book of one file – the sleep timer says „des Buchs“.
        t = max(w.server.tracks(), key=lambda x: x.duration or 0)
        app.spoken.mark([t], book=True); app.player.play(w.server, [t]); app.player.pause(); app.player._changed("state")
    elif s == "marks":
        # Card fa7c0a73: two bookmarks in the folder's longest title (one with a note) – kept locally, the test folder has no server.
        t = max(w.server.tracks(), key=lambda x: x.duration or 0)
        acc = w._account_id()
        if not app.bookmarks.of(acc, [t.id]):
            app.bookmarks.add(acc, None, t.id, 31 * 60_000, "Der Brief")
            app.bookmarks.add(acc, None, t.id, 7 * 60_000 + 12_000)
    elif s == "booktab:marks":
        w.book_switch[1].set_active(True)
    elif s == "quit":
        app.player.stop(); app.quit(); return False
    else:
        # Michelle 11.11.: "shelf" without ":<px>" (and "pagemargin", caught by "page") passed silently – now it says so.
        print("Schritt: UNBEKANNT", s, flush=True)
    print("Schritt:", s, flush=True)
    GLib.timeout_add(delay, step, i + 1)
    return False


app.connect("activate", lambda *_: GLib.timeout_add(2500, step, 0))
app.run([sys.argv[0]])
