"""LiDio for Ubuntu: the application – one window, playback that goes on in the background (window closed: the music keeps
playing, GNOME's media controls and the media keys still work; "Beenden" ends it), the server dialog."""
import os, threading
import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gio, GLib, Gtk, Gdk

from . import accounts, lyrics
from .player import Player
from .offline import Offline
from .mpris import Mpris
from .servers import MediaBrowser, Subsonic, ServerError
from .i18n import _, ngettext

# An optional extension runs as an app of its own: own launcher, own window, own dock icon.
PRIVATE = os.environ.get("LIDIO_PRIVAT") == "1" and os.path.isdir(os.path.join(os.path.dirname(__file__), "privat"))
# Card f9abf103 (Michelle 11.11., privacy): lyrics from the internet (LRCLIB) ask a stranger what one listens to – like Android
# (Settings.kt: Variant.PRIVATE) on only in LiDio privat, off in the public one until switched on.
LYRICS_ONLINE_DEFAULT = PRIVATE
APP_ID = "io.github.veritasx1.LiDio" + (".Privat" if PRIVATE else "")
APP_NAME = _("LiDio privat") if PRIVATE else "LiDio"



def load_licenses():
    """shared/lizenzen/lizenzen.json (tools/lizenzen.py, card 93f6a101) – beside the code when installed."""
    import json
    from pathlib import Path
    here = Path(__file__).resolve().parent
    for path in (here.parents[1] / "shared" / "lizenzen" / "lizenzen.json", here / "lizenzen.json"):
        if path.exists():
            return json.loads(path.read_text(encoding="utf-8"))
    return None

def boost_warning():
    return _("Über 100 % verstärkt LiDio selbst. Laute Stellen können dann verzerren (übersteuern) – ab wo, zeigt der Regler: "
             "Ab der Marke bei 100 % wird er rot. Schone deine Ohren und deine Lautsprecher.")


def installed_version():
    """Michelle 11.11.: „Über LiDio“ said 0.4.2b, fixed in the code – a bug report named the wrong state. The state it runs from:
    the commit's short id and day (git), else the version file a package may bring, else „unbekannt“."""
    import subprocess
    here = os.path.dirname(os.path.abspath(__file__))
    try:
        out = subprocess.run(["git", "-C", here, "log", "-1", "--format=%h %cs"], capture_output=True, text=True, timeout=3)
        if out.returncode == 0 and out.stdout.strip():
            commit, day = out.stdout.split()
            return f"{day} ({commit})"
    except (OSError, subprocess.SubprocessError, ValueError):
        pass
    try:
        with open(os.path.join(here, "VERSION"), encoding="utf-8") as f:
            return f.read().strip() or _("unbekannt")
    except OSError:
        return _("unbekannt")



def KIND_NAMES():
    """Card 115e2390 (Michelle 12.11.): the kind of an account in words – a folder is no „Local“, and an empty user leaves no „·  ·“."""
    return {"emby": "Emby", "jellyfin": "Jellyfin", "subsonic": "Navidrome", "navidrome": "Navidrome", "local": _("Ordner auf diesem Computer")}

class Application(Adw.Application):
    def __init__(self):
        # Michelle 11.11. (card a56f517d): with a language chosen in LiDio, libadwaita's own texts („Einstellungen durchsuchen“)
        # stayed in the system's language – GNOME's catalogues follow LANGUAGE, set before GTK translates anything.
        from . import i18n
        if i18n.language() != i18n.system_language():
            os.environ["LANGUAGE"] = i18n.language()
        super().__init__(application_id=APP_ID, flags=Gio.ApplicationFlags.HANDLES_OPEN)
        self._pending_share = None
        self.player = Player()
        self.offline = Offline(); self.player.offline = self.offline
        # Card b9812a3d: places and heard marks of podcasts and audio books, followed while they play.
        from .spoken import Store, Follow
        self.spoken = Store(); self.spoken_follow = Follow(self.spoken, self.player)
        # Card c16e4957: ±15 s, its own speed and the sleep timer for spoken word.
        from .spoken import SleepTimer
        self.player.is_spoken = self.spoken.is_spoken
        self.player.is_book = self.spoken.is_book
        self.sleep = SleepTimer(self.player)
        # Card fa7c0a73: bookmarks in audio books, kept on the server per user (the same as on the phone).
        from .bookmarks import Bookmarks
        self.bookmarks = Bookmarks()
        self.window = None
        self.settings_file = os.path.join(accounts.FOLDER, "einstellungen.json")
        try:
            self.player.spoken_rate = min(2.0, max(0.5, float(self._setting("gesprochenTempo", 1.0))))
        except (TypeError, ValueError):
            pass
        # The spoken word's speed is kept for the next start (Android: Settings.spokenSpeed).
        self.player.listeners.append(lambda what: what == "rate" and self.player.spoken()
                                     and self._setting("gesprochenTempo", 1.0) != self.player.rate and self._set("gesprochenTempo", self.player.rate))
        self._apply_offline()
        self._held = False
        for name, cb, keys in [("quit", lambda *_: self.quit(), ["<Control>q"]), ("servers", lambda *_: self.server_dialog(), []),
                               ("library-edit", lambda *_: self.window and self.window.library_edit_dialog(), []),
                               ("about", lambda *_: self.about(), []),
                               ("import", lambda *_: self.window and self.window.choose_import_file(), ["<Control><Shift>o"]),
                               ("settings", lambda *_: self.settings_dialog(), ["<Control>comma"]),
                               ("mini", lambda *_: self.open_mini(), ["<Control><Shift>m"]),
                               ("milkdrop", lambda *_: self.open_milkdrop(), ["<Control><Shift>v"]),
                               ("help", lambda *_: self.show_help(), ["F1"]), ("lyrics-online", None, []),
                               # Card 3a4fde69 (Michelle 11.11., HIG and Music): close the window (music goes on), new playlist,
                               # volume, and back to the title that plays.
                               ("close-window", lambda *_: self.window and self.window.close(), ["<Control>w"]),
                               ("new-playlist", lambda *_: self.window and self.window.new_playlist(), ["<Control>n"]),
                               ("volume-up", lambda *_: self._nudge_volume(+0.1), ["<Control>Up"]),
                               ("volume-down", lambda *_: self._nudge_volume(-0.1), ["<Control>Down"]),
                               ("show-current", lambda *_: self.window and self.window.show_current(), ["<Control>l"])] + (
                               # Card e1f44cfb: own music (ripped CDs) onto the server – through the LiDio-Lader, LiDio privat only.
                               [("upload", lambda *_: self.window and self.window.upload_dialog(), ["<Control>u"])] if PRIVATE else []):
            if cb:
                a = Gio.SimpleAction.new(name, None); a.connect("activate", cb); self.add_action(a)
            if keys:
                self.set_accels_for_action(f"app.{name}", keys)
        # Card 7a5f8454: the playlist/album opened last onto a CD
        einl = Gio.SimpleAction.new("einleger", None)
        einl.connect("activate", lambda *_: self.window and self.window.einleger_menue())
        self.add_action(einl)
        kneu = Gio.SimpleAction.new("kassette-neu", None)
        kneu.connect("activate", lambda *_: self.window and self.window.neue_kassette())
        self.add_action(kneu)
        brennen = Gio.SimpleAction.new("brennen", None)
        brennen.connect("activate", lambda *_: self.window and self.window.brennen_aktuell())
        self.add_action(brennen)
        online = Gio.SimpleAction.new_stateful("lyrics-online", None, GLib.Variant("b", self._setting("liedtexteNetz", LYRICS_ONLINE_DEFAULT)))
        online.connect("change-state", lambda a, v: (a.set_state(v), self._set("liedtexteNetz", v.unpack())))
        self.add_action(online)

    def menu_model(self):
        m = Gio.Menu()
        m.append(_("Mini-Player"), "app.mini")
        m.append("Milkdrop", "app.milkdrop")
        m.append(_("Playlist importieren …"), "app.import")
        m.append(_("Auf CD brennen …"), "app.brennen")
        m.append(_("Neue Kassette …"), "app.kassette-neu")
        m.append(_("Einleger gestalten …"), "app.einleger")
        if PRIVATE:
            m.append(_("Musik hochladen …"), "app.upload")
        m.append(_("Einstellungen …"), "app.settings")
        m.append(_("Server …"), "app.servers")
        m.append(_("Mediathek bearbeiten …"), "app.library-edit")
        m.append(_("Liedtexte aus dem Netz (lrclib.net)"), "app.lyrics-online")
        m.append(_("Hilfe"), "app.help")
        m.append(_("Über LiDio"), "app.about")
        m.append("Beenden", "app.quit")
        return m

    def _setting(self, key, default):
        import json
        try:
            with open(self.settings_file) as f:
                return json.load(f).get(key, default)
        except (OSError, ValueError):
            return default

    def winamp_mode(self):
        """Card f9a9581e (Olaf 08.10.): Winamp as a whole can be switched off – and is, from the start. Who had it before
        the update keeps it: the Winamp mini-player was chosen or a Winamp setting was saved. Decided once, then kept."""
        mode = self._setting("winampModus", None)
        if mode is None:
            import json
            try:
                with open(self.settings_file) as f:
                    data = json.load(f)
            except (OSError, ValueError):
                data = {}
            mode = data.get("klein") == "winamp" or any(k.startswith("winamp") for k in data)
            self._set("winampModus", mode)
        return bool(mode)

    def _set(self, key, value):
        import json
        data = {}
        try:
            with open(self.settings_file) as f:
                data = json.load(f)
        except (OSError, ValueError):
            pass
        data[key] = value
        os.makedirs(accounts.FOLDER, exist_ok=True)
        with open(self.settings_file, "w") as f:
            json.dump(data, f)

    def do_startup(self):
        Adw.Application.do_startup(self)
        # LiDio's own symbols (e.g. the computer with the arrow up for "Musik hochladen", card e1f44cfb).
        Gtk.IconTheme.get_for_display(Gdk.Display.get_default()).add_search_path(os.path.join(os.path.dirname(os.path.dirname(__file__)), "data", "icons"))
        css = Gtk.CssProvider(); css.load_from_path(os.path.join(os.path.dirname(__file__), "style.css"))
        Gtk.StyleContext.add_provider_for_display(Gdk.Display.get_default(), css, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION)
        self.mpris = Mpris(self, self.player)
        self.player.listeners.append(self._playing_changed)
        self.player.set_boost(self._setting("boost", False)); self.player.set_meter(self._setting("pegel", False))
        self.player.set_bass(self._setting("bass", 0)); self.player.set_bass_tame(self._setting("bassAnpassen", False))
        self.player.set_sound_check(self._setting("lautstaerkeAnpassen", False))
        self.player.blender.set(self._setting("ueberblenden", False), self._setting("ueberblendenSekunden", 6))
        self.player.set_treble(self._setting("hoehen", 0))
        # Card 444f277b: how far ⟲ / ⟳ jump in audio books and podcasts.
        from .spoken import skip_seconds
        self.player.skip_back = skip_seconds(self._setting("sprungZurueck", 15))
        self.player.skip_forward = skip_seconds(self._setting("sprungVor", 15))

    def do_activate(self):
        self.present_window()

    def do_open(self, files, n, hint):
        """lidio://t#… (from the link page "In LiDio öffnen") or https://lisoftware.de/lidio/t#…: play that title."""
        from .share import Shared, SharedList
        self.present_window()
        for f in files:
            shared = Shared.parse(f.get_uri())
            if shared:
                self.open_shared(shared); break
            mixtape = SharedList.parse(f.get_uri())
            if mixtape:
                self.open_shared_list(mixtape); break

    # ---------- shared titles ----------
    def share_id(self, account, server):
        """The id a link from this account carries: the server's own id; for Navidrome its outside address (or the home one)."""
        if account["kind"] == "local":
            return ""
        if account["kind"] == "navidrome":
            from .servers import Subsonic
            return Subsonic(account.get("external") or account["address"], "", "").server_id()
        ids = self._setting("serverkennung", {})
        if account["id"] not in ids:
            sid = server.server_id()
            if sid:
                ids[account["id"]] = sid; self._set("serverkennung", ids)
            return sid
        return ids[account["id"]]

    def _ids_of(self, account):
        if account["kind"] == "local":
            return set()
        if account["kind"] == "navidrome":
            from .servers import Subsonic
            return {Subsonic(a, "", "").server_id() for a in (account["address"], account.get("external")) if a}
        ids = self._setting("serverkennung", {})
        if account["id"] not in ids:
            try:
                self.share_id(account, accounts.server_for(account, accounts.reachable(account)))
            except Exception:      # noqa: BLE001
                pass
            ids = self._setting("serverkennung", {})
        return {ids.get(account["id"], "")} - {""}

    def open_shared_list(self, shared):
        """A received Mixtape (card c9b15c67): on the same server the playlist itself, else the list as sent – played from the
        own library, with the server symbol to keep it as a playlist (it stays a Mixtape there, too)."""
        from .window import run
        from .importing import RemoteList

        def work():
            for acc in accounts.all_accounts():
                if shared.server and shared.id and shared.server in self._ids_of(acc):
                    server = accounts.server_for(acc, accounts.reachable(acc))
                    try:
                        if server.playlist(shared.id)[1]:
                            return acc
                    except Exception:      # noqa: BLE001 – not visible for this user: the list as sent
                        pass
            return None

        def done(acc):
            w = self.window
            if acc and acc["id"] == (accounts.active() or {}).get("id"):
                w.push(w.playlist_page(shared.id, shared.name)); return
            w.push(w.remote_page(RemoteList("Mixtape", shared.pack(shared.items), shared.name, count=len(shared.items))))
        run(work, done, self.window.toast)

    def open_shared(self, shared):
        from .window import run
        from . import importing as I

        def work():
            for acc in accounts.all_accounts():
                if shared.server and shared.server in self._ids_of(acc):
                    server = accounts.server_for(acc, accounts.reachable(acc))
                    t = server.track(shared.id)
                    if t:
                        return acc, server, t
            acc = accounts.active()
            if not acc:
                return None, None, None
            server = accounts.server_for(acc, accounts.reachable(acc))
            r = I.match(server, [I.Wanted(shared.title, shared.artist, shared.album)])[0]
            return acc, server, (r.track if r.match != I.MISSING else None)

        def done(r):
            acc, server, t = r
            if not t:
                self.window.toast(_("„{title}“ von {artist} ist nicht in deiner Mediathek.", title=shared.title, artist=shared.artist) if acc else
                                  _("Für „{title}“ zuerst einen Server verbinden.", title=shared.title))
                return
            if acc["id"] != (accounts.active() or {}).get("id"):
                accounts.set_active(acc["id"]); self.window.connect_account()
            self.player.play(server, [t])
            self.window.toast(_("Spielt „{title}“ – geteilt von jemandem mit LiDio", title=t.title))
        run(work, done, lambda m: self.window.toast(m))

    def present_window(self):
        from .window import Window
        if not self.window:
            self.window = Window(self)
        self.window.set_visible(True)
        self.window.present()

    def notify_background(self):
        """Window closed while music plays: hold the app (MPRIS keeps working) and say so once."""
        if not self._held:
            self.hold(); self._held = True
        n = Gio.Notification.new(_("LiDio spielt weiter"))
        n.set_body(_("Steuern über die Medienanzeige oben oder die Medientasten. Ganz beenden: Strg+Q im Fenster."))
        self.send_notification("hintergrund", n)

    def _apply_offline(self):
        self.offline.heard_limit = int(self._setting("gehoertGrenze", 2048)) * 1024 * 1024
        from . import servers
        # Gap 62 (like Android's WLAN / mobile): on a metered connection its own quality.
        metered = self.offline.metered()
        servers.MAX_KBIT[0] = int(self._setting("bitrate-getaktet", self._setting("bitrate", 0)) if metered else self._setting("bitrate", 0))
        self.offline.only_unmetered = bool(self._setting("nur-ungetaktet", False))
        if not getattr(self, "_watching_net", False):
            from gi.repository import Gio
            self._watching_net = True
            Gio.NetworkMonitor.get_default().connect("notify::network-metered", lambda *_a: self._apply_offline())
        self.player.use_history = bool(self._setting("hoerverlauf", True))
        self.player.autoplay = bool(self._setting("autoplay", True))
        if self.window is not None and hasattr(self.window, "autoplay_btn"):
            self.window.autoplay_btn.set_active(self.player.autoplay)
        from . import fewer
        self.player.fewer = lambda tracks: fewer.filter_((self.window.account or {}).get("id", "") if self.window else "", tracks)

    def tidy_offline(self, server):
        """Like Android's Keep.tidy: at most once a day, in the background; without the favourites nothing goes."""
        import time as _t
        acc = (self.window.account or {}).get("id", "") if self.window else ""
        key = "aufgeraeumt:" + acc
        if _t.time() - float(self._setting(key, 0)) < 20 * 3600:
            return

        def work():
            try:
                favourites = {t.id for t in server.favorites()}
            except Exception:      # noqa: BLE001 – a favourite must never go by mistake
                return
            gone = self.offline.tidy(int(self._setting("behaltenTage", 30)), favourites)
            GLib.idle_add(lambda: (self._set(key, _t.time()), False)[1])
            if gone and self.window:
                GLib.idle_add(lambda: (self.window.toast(ngettext("{n} lange nicht gehörter Titel liegt jetzt nur noch auf dem Server",
                                                                  "{n} lange nicht gehörte Titel liegen jetzt nur noch auf dem Server", gone)), False)[1])
        threading.Thread(target=work, daemon=True).start()

    def _playing_changed(self, what):
        if what == "track" and self.player.current is not None:
            self.offline.heard_now(self.player.current)
        # Olaf 12.11. („Zuletzt gehört“, like Android): every title as it starts, from every source.
        # Card b9812a3d: an episode or chapter is not music – not in „Zuletzt gehört“.
        if what == "track" and self.player.current is not None and self._setting("hoerverlauf", True) and not self.spoken.is_spoken(self.player.current.id):
            from . import history
            acc = (self.window.account or {}).get("id", "") if self.window else ""
            threading.Thread(target=history.note, args=(acc, self.player.current), daemon=True).start()
        # "Gehörtes behalten" (card 39768ef4): a title from the server that started playing is kept on this computer too.
        if what == "track" and self._setting("behalten", False):
            t, server = self.player.current, self.player.server
            if t and server is self.offline.server and getattr(server, "kind", "") not in ("local", "web") and not self.offline.has(t):
                self.offline.download([t], heard=True)       # counts against the 2 GB of played titles (offline.HEARD_LIMIT)
        # Paused while the window is hidden: let go again, so the app can end like any other.
        if self._held and not self.player.playing and self.window and not self.window.get_visible():
            self.release(); self._held = False

    def _nudge_volume(self, step):
        """Ctrl+↑/↓ like Music: a tenth louder or softer (as far as the volume goes – past 100 % only with the boost)."""
        self.player.set_volume(round(self.player.volume() + step, 2))     # set_volume keeps it within 0 … max_volume

    def load_lyrics(self):
        t, server = self.player.current, self.player.server
        if not (t and server and self.window):
            self.window and self.window.show_lyrics([]); return
        online = self._setting("liedtexteNetz", LYRICS_ONLINE_DEFAULT)

        def work():
            lines = lyrics.load(server, t, online)
            GLib.idle_add(lambda: (self.window.show_lyrics(lines) if self.player.current is t else None, False)[1])
        threading.Thread(target=work, daemon=True).start()

    def open_milkdrop(self):
        from . import milk
        if not milk.available():
            if self.window:
                self.window.toast(_("Milkdrop fehlt: native/build-milk.sh einmal ausführen (siehe LIESMICH)."))
            return
        w = getattr(self, "milk", None)
        if not milk.installed():
            self._ask_milk_presets(self.open_milkdrop)
            return
        if not w or not w.get_visible():
            self.milk = milk.MilkWindow(self)
        self.milk.present()

    def _ask_milk_presets(self, then):
        """Card 93611f35 (Olaf's words): where the presets come from, that they carry no licence, how much – only on a click,
        with progress; then what was asked for."""
        from . import milk
        c = milk.choice()
        if c is None or not self.window:
            return
        dialog = Adw.AlertDialog(heading=_("Milkdrop-Presets laden?"),
                                 body=_("Die Milkdrop-Presets kommen von projectM (github.com). Sie stehen unter keiner ausdrücklichen Lizenz, die Autoren gelten als Urheber. Jetzt laden?")
                                 + "\n\n" + _("Geladen werden {zip} MB, auf dem Gerät bleiben {kept} Presets (etwa 3 MB). Löschen kannst du sie jederzeit in den Einstellungen.",
                                                zip=c["zip_bytes"] // 1048576, kept=len(c["presets"])))
        dialog.add_response("cancel", _("Abbrechen")); dialog.add_response("load", _("Laden"))
        dialog.set_response_appearance("load", Adw.ResponseAppearance.SUGGESTED)
        dialog.set_default_response("load"); dialog.set_close_response("cancel")

        def on_response(_d, response):
            if response != "load":
                return
            # While it loads: a small sheet with the progress (the question has closed by now).
            sheet = Adw.Dialog(title=_("Milkdrop-Presets laden?"), content_width=360, can_close=False)
            box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12, margin_top=24, margin_bottom=24, margin_start=24, margin_end=24)
            box.append(Gtk.Label(label=_("Wird geladen …"), xalign=0))
            bar = Gtk.ProgressBar(); box.append(bar)
            sheet.set_child(box)
            sheet.present(self.window)

            def work():
                try:
                    milk.install(progress=lambda done, of: GLib.idle_add(bar.set_fraction, min(1.0, done / max(1, of))))
                    problem = None
                except Exception as error:   # network, checksum – nothing kept
                    problem = str(error) or _("Laden ging nicht.")

                def finish():
                    sheet.set_can_close(True); sheet.close()
                    if problem:
                        self.window.toast(problem)
                    else:
                        then()
                    return False
                GLib.idle_add(finish)
            threading.Thread(target=work, daemon=True).start()
        dialog.connect("response", on_response)
        dialog.present(self.window)

    def show_help(self):
        from .help import guide
        if self.window:
            guide(self.window)

    def open_mini(self):
        """Music's MiniPlayer – or, with "Winamp" chosen in the settings, Winamp's windows with a real skin."""
        from .mini import MiniPlayer, WinampWindow
        old = getattr(self, "mini", None)
        if old:
            old.close()
        winamp = self.winamp_mode() and self._setting("klein", "apple") == "winamp"
        self.mini = (WinampWindow if winamp else MiniPlayer)(self)
        self.mini.present()
        if self.window and self.window.get_visible():
            self.window.set_visible(False)
            if self.player.playing and not self._held:
                self.hold(); self._held = True

    def spotify_key(self):
        """The user's own Spotify app (developer.spotify.com): the id in the settings, the secret in the keyring."""
        from gi.repository import Secret
        cid = self._setting("spotifyId", "")
        secret = Secret.password_lookup_sync(accounts.SCHEMA, {"account": "spotify"}, None) if cid else ""
        return cid, secret or ""

    def settings_dialog(self):
        from gi.repository import Secret
        d = Adw.PreferencesDialog(title=_("Einstellungen"))
        page = Adw.PreferencesPage(title=_("Allgemein"), icon_name="preferences-system-symbolic")
        look = Adw.PreferencesGroup(title=_("Darstellung"))
        modern = Adw.ComboRow(title=_("Erscheinungsbild"), subtitle=_("Modern: wie Musik in macOS 27 (Glas, große Cover)"),
                              model=Gtk.StringList.new([_("Modern"), _("Klassisch")]))
        modern.set_selected(0 if self._setting("modern", True) else 1)
        modern.connect("notify::selected", lambda r, _: (self._set("modern", r.get_selected() == 0), self.window and self.window.apply_look()))
        look.add(modern)
        dup = Adw.SwitchRow(title=_("Doppelte ausblenden"), subtitle=_("Gleicher Titel vom gleichen Interpreten nur einmal"), active=self._setting("doppelte", True))
        dup.connect("notify::active", lambda r, _: self._set("doppelte", r.get_active()))
        look.add(dup)
        keep = Adw.SwitchRow(title=_("Gehörtes behalten"), subtitle=_("Was du vom Server hörst, legt LiDio auch auf diesem Computer ab (unter „Geladen“) – das älteste Gehörte geht zuerst."),
                             active=self._setting("behalten", False))
        # Michelle 12.11. (gap 4, like Android's AUDIOQUALITÄT): the original file, or converted by the server to so many kbit/s.
        from . import servers
        quality = Adw.ComboRow(title=_("Audioqualität"), subtitle=_("Original spielt die Datei, wie sie auf dem Server liegt; weniger kbit/s spart Leitung"),
                               model=Gtk.StringList.new([_("Original") if b == 0 else f"{b} kbit/s" for b in servers.BITRATES]))
        q = self._setting("bitrate", 0)
        quality.set_selected(servers.BITRATES.index(q) if q in servers.BITRATES else 0)
        quality.connect("notify::selected", lambda r, _a: (self._set("bitrate", servers.BITRATES[r.get_selected()]), self._apply_offline()))
        quality_m = Adw.ComboRow(title=_("Audioqualität über getaktete Verbindung"),
                                 subtitle=_("Z. B. über den Hotspot des Handys – weniger kbit/s spart dein Datenvolumen"),
                                 model=Gtk.StringList.new([_("Original") if b == 0 else f"{b} kbit/s" for b in servers.BITRATES]))
        qm = self._setting("bitrate-getaktet", q)
        quality_m.set_selected(servers.BITRATES.index(qm) if qm in servers.BITRATES else 0)
        quality_m.connect("notify::selected", lambda r, _a: (self._set("bitrate-getaktet", servers.BITRATES[r.get_selected()]), self._apply_offline()))
        unmetered = Adw.SwitchRow(title=_("Nur über ungetaktete Verbindung laden"),
                                  subtitle=_("Über den Hotspot des Handys wartet das Laden, bis wieder WLAN oder Kabel da ist"),
                                  active=self._setting("nur-ungetaktet", False))
        unmetered.connect("notify::active", lambda r, _a: (self._set("nur-ungetaktet", r.get_active()), self._apply_offline()))
        # Michelle 12.11.: the offline rows as a group of their own, like Android's OFFLINE.
        offline_group = Adw.PreferencesGroup(title=_("Offline"))
        offline_group.add(keep)
        offline_group.add(unmetered)
        # Michelle 12.11. (card da6a91d1, like Android's OFFLINE part): how much, how long, what is in use, and the copies to go.
        off = self.offline
        sizes = [f"{mb // 1024} GB" for mb in off.LIMITS_MB]
        limit = Adw.ComboRow(title=_("Höchstens"), subtitle=_("So viel Gehörtes darf auf diesem Computer liegen"), model=Gtk.StringList.new(sizes))
        mb = self._setting("gehoertGrenze", 2048)
        limit.set_selected(off.LIMITS_MB.index(mb) if mb in off.LIMITS_MB else 1)
        limit.connect("notify::selected", lambda r, _a: (self._set("gehoertGrenze", off.LIMITS_MB[r.get_selected()]), self._apply_offline()))
        limit.set_visible(keep.get_active()); offline_group.add(limit)
        labels = {7: _("1 Woche"), 30: _("1 Monat"), 90: _("3 Monate"), 180: _("6 Monate"), 0: _("Immer")}
        days = Adw.ComboRow(title=_("Auf diesem Computer behalten"),
                            subtitle=_("Was du so lange nicht gehört hast, liegt danach nur noch auf dem Server. Lieblingstitel bleiben, solange sie Lieblingstitel sind."),
                            model=Gtk.StringList.new([labels[d] for d in off.DAYS]))
        kept_days = self._setting("behaltenTage", 30)
        days.set_selected(off.DAYS.index(kept_days) if kept_days in off.DAYS else 1)
        days.connect("notify::selected", lambda r, _a: self._set("behaltenTage", off.DAYS[r.get_selected()]))
        offline_group.add(days)
        loaded, heard = off.usage()

        def gb(b):
            return _("{value:.1f} GB", value=b / 1e9) if b >= 1e9 else _("{value:.0f} MB", value=b / 1e6)
        used = Adw.ActionRow(title=_("Belegt"), subtitle=_("Geladen {mb} · Gehört {mb2}", mb=gb(loaded), mb2=gb(heard)))
        offline_group.add(used)
        wipe = Adw.ButtonRow(title=_("Gehörte Kopien löschen"), css_classes=["destructive-action"]) if hasattr(Adw, "ButtonRow") else \
            Adw.ActionRow(title=_("Gehörte Kopien löschen"), activatable=True)
        def ask_wipe(*_a):
            # Michelle 12.11. (HIG): deleting asks first – on Android, too.
            q = Adw.AlertDialog(heading=_("Gehörte Kopien löschen?"),
                                body=_("Was du gehört hast, liegt dann nur noch auf dem Server. Geladene Titel bleiben."))
            q.add_response("cancel", _("Abbrechen")); q.add_response("del", _("Löschen"))
            q.set_response_appearance("del", Adw.ResponseAppearance.DESTRUCTIVE); q.set_close_response("cancel")
            q.connect("response", lambda _q, r: (off.clear_heard(), used.set_subtitle(_("Geladen {mb} · Gehört {mb2}", mb=gb(off.usage()[0]), mb2=gb(0))))
                      if r == "del" else None)
            q.present(wipe.get_root())
        wipe.connect("activated", ask_wipe)
        offline_group.add(wipe)
        keep.connect("notify::active", lambda r, _a: (self._set("behalten", r.get_active()), limit.set_visible(r.get_active())))
        from . import i18n
        codes = [None] + list(i18n.LANGUAGES)
        lang = Adw.ComboRow(title=_("Sprache"), subtitle=_("Die Sprache wechselt beim nächsten Start von LiDio."),
                            model=Gtk.StringList.new([_("System")] + list(i18n.LANGUAGES.values())))
        lang.set_selected(codes.index(self._setting("sprache", None)) if self._setting("sprache", None) in codes else 0)
        lang.connect("notify::selected", lambda r, _x: i18n.set_language(codes[r.get_selected()]))
        look.add(lang)
        # Card f9a9581e: the Winamp-Modus, off from the start; only with it on can the mini-player be Winamp's windows.
        mode = Adw.SwitchRow(title=_("Winamp-Modus"), subtitle=_("Winamp-2-Ansicht mit Skins, Equalizer und Playlist"), active=self.winamp_mode())
        look.add(mode)
        small = Adw.ComboRow(title=_("Mini-Player"), subtitle=_("Strg+Umschalt+M. Winamp: mit echten Winamp-2-Skins aus dem Skin-Museum"),
                             model=Gtk.StringList.new([_("Wie Musik (Apple)"), "Winamp"]))
        small.set_selected(1 if self._setting("klein", "apple") == "winamp" else 0)
        small.connect("notify::selected", lambda r, _: self._set("klein", "winamp" if r.get_selected() == 1 else "apple"))
        small.set_visible(mode.get_active())
        mode.connect("notify::active", lambda r, _: (self._set("winampModus", r.get_active()), small.set_visible(r.get_active())))
        look.add(small)
        # Milkdrop's presets (card 93611f35): loaded only on request, deletable here at any time.
        from . import milk
        if milk.available():
            presets_row = Adw.ActionRow(title=_("Milkdrop-Presets"))
            button = Gtk.Button(valign=Gtk.Align.CENTER)
            def show_state():
                on = milk.installed()
                presets_row.set_subtitle(_("Geladen") if on else _("Nicht geladen – kommen auf Wunsch von projectM"))
                button.set_label(_("Löschen") if on else _("Laden"))
                (button.add_css_class if on else button.remove_css_class)("destructive-action")
            def clicked(_b):
                if milk.installed():
                    # Michelle 12.11.: 31 MB, only to be had again over the net – asked first, like Android.
                    q = Adw.AlertDialog(heading=_("Milkdrop-Presets löschen?"), body=_("Sie lassen sich jederzeit wieder laden."))
                    q.add_response("cancel", _("Abbrechen")); q.add_response("del", _("Löschen"))
                    q.set_response_appearance("del", Adw.ResponseAppearance.DESTRUCTIVE); q.set_close_response("cancel")
                    q.connect("response", lambda _q, r: (milk.remove(), show_state()) if r == "del" else None)
                    q.present(button.get_root())
                else:
                    self._ask_milk_presets(show_state)
            button.connect("clicked", clicked); show_state()
            presets_row.add_suffix(button); look.add(presets_row)
        page.add(look); page.add(offline_group)
        # Card 437eb092 (Olaf 14.10.): volume past 100 % – off from the start, a word of caution when it is switched on.
        play = Adw.PreferencesGroup(title=_("WIEDERGABE").capitalize())     # "Wiedergabe" alone is the play button (en: "Play")
        play.add(quality)      # Michelle 12.11.: the quality belongs to the playback, not to the look
        play.add(quality_m)
        history_row = Adw.SwitchRow(title=_("Hörverlauf verwenden"), subtitle=_("„Zuletzt gehört“ und was dein Server als gespielt zählt"),
                                    active=self._setting("hoerverlauf", True))
        history_row.connect("notify::active", lambda r, _a: (self._set("hoerverlauf", r.get_active()), self._apply_offline()))
        play.add(history_row)
        # Card 444f277b (Apple: Einstellungen → Bücher): how far ⟲ / ⟳ jump in audio books and podcasts, back and ahead apart.
        from .spoken import SKIPS
        for forward in (False, True):
            row = Adw.ComboRow(title=_("Vorspringen") if forward else _("Zurückspringen"), subtitle=_("Bei Hörbüchern und Podcasts"),
                               model=Gtk.StringList.new([_("{n} s", n=n) for n in SKIPS]))
            now = self.player.skip_forward if forward else self.player.skip_back
            row.set_selected(SKIPS.index(now) if now in SKIPS else 1)

            def chosen(r, _p, forward=forward):
                v = SKIPS[r.get_selected()]
                if forward:
                    self.player.skip_forward = v; self._set("sprungVor", v)
                else:
                    self.player.skip_back = v; self._set("sprungZurueck", v)
                self.player._changed("spoken")     # the buttons show the new number at once
            row.connect("notify::selected", chosen)
            play.add(row)
        # Michelle 12.11. (gap 59, like Android): Autoplay as a setting that stays.
        auto_row = Adw.SwitchRow(title=_("Autoplay"), subtitle=_("Am Ende der Warteschlange geht es mit ähnlicher Musik weiter"),
                                 active=self._setting("autoplay", True))
        auto_row.connect("notify::active", lambda r, _a: (self._set("autoplay", r.get_active()), self._apply_offline()))
        play.add(auto_row)
        # Michelle 12.11. (gap 63, like Android): „Verlauf löschen“ also here, not only on „Zuletzt gehört“.
        forget = Adw.ButtonRow(title=_("Verlauf löschen"), css_classes=["destructive-action"]) if hasattr(Adw, "ButtonRow") else \
            Adw.ActionRow(title=_("Verlauf löschen"), activatable=True)

        def ask_forget(*_a):
            from . import history
            q = Adw.AlertDialog(heading=_("Verlauf löschen?"), body=_("„Zuletzt gehört“ wird leer. Geladene Titel bleiben auf diesem Computer."))
            q.add_response("cancel", _("Abbrechen")); q.add_response("del", _("Verlauf löschen"))
            q.set_response_appearance("del", Adw.ResponseAppearance.DESTRUCTIVE); q.set_close_response("cancel")
            acc = ((self.window.account if self.window else None) or {}).get("id", "")
            q.connect("response", lambda _q, r: (history.clear(acc), self.window and self.window.toast(_("Verlauf gelöscht"))) if r == "del" else None)
            q.present(forget.get_root())
        forget.connect("activated", ask_forget)
        play.add(forget)
        boost = Adw.SwitchRow(title=_("Lautstärke-Boost"), subtitle=_("Lautstärke bis 300 %"),
                              active=self.player.boost)

        def boost_changed(row, _p):
            on = row.get_active()
            if on == self.player.boost:
                return
            if not on:
                self.player.set_boost(False); self._set("boost", False); return
            ask = Adw.AlertDialog(heading=_("Lautstärke-Boost einschalten?"), body=boost_warning())
            ask.add_response("cancel", _("Abbrechen")); ask.add_response("on", _("Einschalten"))
            ask.set_response_appearance("on", Adw.ResponseAppearance.DESTRUCTIVE)
            ask.set_default_response("cancel"); ask.set_close_response("cancel")

            def answered(_d, response):
                if response == "on":
                    self.player.set_boost(True); self._set("boost", True)
                else:
                    row.set_active(False)
            ask.connect("response", answered); ask.present(d)
        boost.connect("notify::active", boost_changed)
        play.add(boost)
        # Card cfbba4ad, point 14 (Apple Music „Lautstärke anpassen“): LiDio measures each title as it plays and remembers it.
        check = Adw.SwitchRow(title=_("Lautstärke anpassen"), subtitle=_("Alle Titel gleich laut – LiDio misst jeden Titel beim ersten Hören"),
                              active=self.player.sound_check)
        check.connect("notify::active", lambda r, _p: (self.player.set_sound_check(r.get_active()), self._set("lautstaerkeAnpassen", r.get_active())))
        play.add(check)
        # Card cfbba4ad, point 8 (Apple Music „Überblenden“): a switch, and under it how long (1–12 s).
        blend = self.player.blender
        fade = Adw.SwitchRow(title=_("Überblenden"), subtitle=_("Das Ende eines Titels geht in den Anfang des nächsten über"), active=blend.on)
        length = Adw.ActionRow(title=_("Dauer der Überblendung"), visible=blend.on)
        scale = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 1, 12, 1)
        scale.set_value(blend.seconds); scale.set_hexpand(True); scale.set_size_request(220, -1); scale.set_valign(Gtk.Align.CENTER)
        scale.set_draw_value(True); scale.set_value_pos(Gtk.PositionType.RIGHT); scale.set_digits(0)
        scale.set_format_value_func(lambda _s, v: f"{int(round(v))} s")
        scale.update_property([Gtk.AccessibleProperty.LABEL], [_("Dauer der Überblendung")])
        length.add_suffix(scale)

        def fade_changed(r, _p):
            blend.set(r.get_active(), blend.seconds); self._set("ueberblenden", r.get_active()); length.set_visible(r.get_active())

        def length_changed(sc):
            v = int(round(sc.get_value()))
            if v != blend.seconds:
                blend.set(blend.on, v); self._set("ueberblendenSekunden", v)
        fade.connect("notify::active", fade_changed)
        scale.connect("value-changed", length_changed)
        play.add(fade); play.add(length)
        meter = Adw.SwitchRow(title=_("Pegelanzeige"), subtitle=_("Balken unter dem Lautstärkeregler"), active=self.player.meter)
        meter.connect("notify::active", lambda r, _p: (self.player.set_meter(r.get_active()), self._set("pegel", r.get_active())))
        play.add(meter)
        # Card 437eb092 (Olaf 14.10.): past 200 % the bass goes down by itself, so the boost has room – off from the start.
        tame = Adw.SwitchRow(title=_("Bass bei hohem Boost anpassen"), subtitle=_("Ab 200 % weniger Bass, dafür lauter"),
                             active=self.player.bass_tame)
        tame.connect("notify::active", lambda r, _p: (self.player.set_bass_tame(r.get_active()), self._set("bassAnpassen", r.get_active())))
        play.add(tame)
        # Card 88a28fb0: bass like the old Sony car radios' knob – Aus · 1 · 2 · 3.
        bass = Adw.ActionRow(title=_("Bassverstärkung"), subtitle=_("Mehr Tiefen – ohne Boost wird es dafür etwas leiser, damit nichts verzerrt"))
        steps = Gtk.Box(css_classes=["linked"], valign=Gtk.Align.CENTER)
        first = None
        for i, text in enumerate((_("Aus"), "1", "2", "3")):
            b = Gtk.ToggleButton(label=text, active=self.player.bass == i, group=first)
            first = first or b
            b.connect("toggled", lambda b, i=i: b.get_active() and (self.player.set_bass(i), self._set("bass", i)))
            steps.append(b)
        bass.add_suffix(steps); play.add(bass)
        # Card 109573d2: the treble cut under the bass, the same control.
        treble = Adw.ActionRow(title=_("Höhen absenken"), subtitle=_("Weniger Schärfe in den Höhen – für helle Aufnahmen oder Kopfhörer"))
        steps = Gtk.Box(css_classes=["linked"], valign=Gtk.Align.CENTER)
        first = None
        for i, text in enumerate((_("Aus"), "1", "2", "3")):
            b = Gtk.ToggleButton(label=text, active=self.player.treble == i, group=first)
            first = first or b
            b.connect("toggled", lambda b, i=i: b.get_active() and (self.player.set_treble(i), self._set("hoehen", i)))
            steps.append(b)
        treble.add_suffix(steps); play.add(treble)
        page.add(play)
        lyr = Adw.PreferencesGroup(title=_("Liedtexte"))
        deezer = Adw.SwitchRow(title=_("Deezer durchsuchen"), subtitle=_("Suche unter „Playlists im Netz“ auch öffentliche Playlists bei Deezer – deine Suchbegriffe gehen dann an Deezer."),
                               active=self._setting("deezer", False))
        deezer.connect("notify::active", lambda r, _a: self._set("deezer", r.get_active()))
        net = Adw.SwitchRow(title=_("Liedtexte aus dem Netz"), subtitle=_("Fehlt einer auf dem Server, fragt LiDio lrclib.net (nur Titel und Interpret)."),
                            active=self._setting("liedtexteNetz", LYRICS_ONLINE_DEFAULT))
        net.connect("notify::active", lambda r, _: (self._set("liedtexteNetz", r.get_active()), self.lookup_action("lyrics-online").set_state(GLib.Variant("b", r.get_active()))))
        lyr.add(net); page.add(lyr)
        web = Adw.PreferencesGroup(title=_("Playlists im Netz")); web.add(deezer); page.add(web)
        sp = Adw.PreferencesGroup(title=_("Spotify-Playlists (optional)"),
                                  description=_("Spotify gibt Playlists nur an eigene Apps heraus: auf developer.spotify.com kostenlos eine App anlegen und Client-ID und Secret hier eintragen. Sie bleiben auf diesem Computer (Secret im Schlüsselbund)."))
        cid = Adw.EntryRow(title="Client-ID", text=self._setting("spotifyId", ""))
        sec = Adw.PasswordEntryRow(title="Client-Secret", text=self.spotify_key()[1])

        def store(*_a):
            self._set("spotifyId", cid.get_text().strip())
            if sec.get_text().strip():
                Secret.password_store_sync(accounts.SCHEMA, {"account": "spotify"}, Secret.COLLECTION_DEFAULT, _("LiDio – Spotify"), sec.get_text().strip(), None)
            else:
                Secret.password_clear_sync(accounts.SCHEMA, {"account": "spotify"}, None)
        for r in (cid, sec):
            r.set_show_apply_button(True); r.connect("apply", store); sp.add(r)
        page.add(sp)
        d.add(page)
        d.present(self.window)

    def about(self):
        a = Adw.AboutDialog(application_name=APP_NAME, application_icon=APP_ID, version=installed_version(), developer_name="LiSoftware",
                            license_type=Gtk.License.GPL_3_0, comments=_("Deine Musik vom eigenen Server – wie Musik auf dem Mac, ohne Abo."),
                            website="https://lisoftware.de/lidio/")
        a.set_copyright("© 2026 LiSoftware")
        # Rechtliches (card 93f6a101, like LiMail and LiCal): what LiDio ships and uses under Ubuntu – from shared/lizenzen.
        data = load_licenses()
        if data:
            texts = data["texts"]
            for lib in data["ubuntu"]:
                # Card 0020b3ff: names and licences in the app's language (the JSON is German: „ohne ausdrückliche Lizenz“).
                facts = " · ".join(part for part in (lib["version"], _(lib["license"]) if lib["license"] else "") if part)
                if lib["text"] and texts.get(lib["text"], "").strip():
                    a.add_legal_section(_(lib["name"]), facts, Gtk.License.CUSTOM, GLib.markup_escape_text(texts[lib["text"]]))
                else:
                    a.add_legal_section(_(lib["name"]), facts, Gtk.License.UNKNOWN, None)
        a.present(self.window)

    # ---------- server dialog ----------
    def server_dialog(self):
        if not self.window:
            return
        d = Adw.Dialog(title=_("Server"), content_width=460)
        tv = Adw.ToolbarView(); tv.add_top_bar(Adw.HeaderBar())
        page = Adw.PreferencesPage()
        have = accounts.all_accounts()
        if have:
            g = Adw.PreferencesGroup(title=_("Verbunden"))
            for a in have:
                row = Adw.ActionRow(title=a["name"], subtitle=" · ".join(x for x in (KIND_NAMES().get(a["kind"], a["kind"].capitalize()), a.get("user"), (a.get("address") or "").replace("\n", ", ")) if x),
                                   use_markup=False)
                use = Gtk.CheckButton(active=a["id"] == (accounts.active() or {}).get("id"), valign=Gtk.Align.CENTER)
                use.connect("toggled", lambda b, a=a: (accounts.set_active(a["id"]), self.window.connect_account(), d.close()) if b.get_active() else None)
                row.add_prefix(use)
                if a["kind"] == "local":
                    # Michelle 12.11. (gap 8, like Android): new music in the folders – read them again now, not only at the next start.
                    again = Gtk.Button(icon_name="view-refresh-symbolic", css_classes=["flat"], valign=Gtk.Align.CENTER, tooltip_text=_("Ordner neu durchsuchen"))
                    again.update_property([Gtk.AccessibleProperty.LABEL], [_("Ordner neu durchsuchen")])

                    def rescan(b, a=a):
                        from .window import run
                        b.set_sensitive(False)
                        lib = accounts.server_for(a)
                        run(lib.scan, lambda n: (b.set_sensitive(True), self.window.toast(_("{n} Titel in deinen Ordnern", n=n)),
                                                 self.window.server and getattr(self.window.server, "kind", "") == "local" and self.window.connect_account()),
                            lambda m: (b.set_sensitive(True), self.window.toast(m)))
                    again.connect("clicked", rescan)
                    row.add_suffix(again)
                rm = Gtk.Button(icon_name="user-trash-symbolic", css_classes=["flat"], valign=Gtk.Align.CENTER, tooltip_text=_("Entfernen"))

                def ask_remove(b, a=a):
                    # Deleting asks first (Michelle 12.11., HIG) – the music on the server stays.
                    q = Adw.AlertDialog(heading=_("„{name}“ entfernen?", name=a["name"]),
                                        body=_("Das ist dein einziger eigener Server. Danach spielt LiDio nur noch aus dem Netz – deine Mediathek, Playlists, Podcasts und Hörbücher sind weg, bis du den Server mit Benutzername und Passwort wieder hinzufügst.")
                                        # Michelle 26.11. (like Android): Erika signed off her only Emby and heard the internet for two weeks.
                                        if a["kind"] not in ("local", "web") and not any(x["id"] != a["id"] and x["kind"] not in ("local", "web") for x in have)
                                        else _("LiDio vergisst die Verbindung. Die Musik auf dem Server bleibt."))
                    q.add_response("cancel", _("Abbrechen")); q.add_response("del", _("Entfernen"))
                    q.set_response_appearance("del", Adw.ResponseAppearance.DESTRUCTIVE); q.set_close_response("cancel")
                    q.connect("response", lambda _q, r: (accounts.remove(a["id"]), d.close(), self.window.connect_account()) if r == "del" else None)
                    q.present(b.get_root())
                rm.connect("clicked", ask_remove)
                row.add_suffix(rm)
                g.add(row)
            page.add(g)
            for a in [x for x in have if x["kind"] == "local"]:
                # Michelle 12.11. (gap 58, like Android): one folder of a folder source taken out – the others stay; the last one
                # takes the source with it (after a question).
                folders = [f for f in (a.get("address") or "").split("\n") if f]
                fg = Adw.PreferencesGroup(title=_("Ordner von „{name}“", name=a["name"]))
                for f in folders:
                    fr = Adw.ActionRow(title=os.path.basename(f.rstrip("/")) or f, subtitle=f, use_markup=False)
                    out = Gtk.Button(label=_("Entfernen"), css_classes=["flat", "destructive-text"], valign=Gtk.Align.CENTER)

                    def ask_folder(b, a=a, f=f, folders=folders):
                        rest = [x for x in folders if x != f]
                        q = Adw.AlertDialog(heading=_("Ordner „{name}“ entfernen?", name=os.path.basename(f.rstrip("/")) or f),
                                            body=_("LiDio liest ihn nicht mehr. Die Dateien bleiben auf dem Computer.") if rest else
                                            _("Es ist der letzte Ordner – damit geht auch die Quelle „{name}“. Die Dateien bleiben auf dem Computer.", name=a["name"]))
                        q.add_response("cancel", _("Abbrechen")); q.add_response("del", _("Entfernen"))
                        q.set_response_appearance("del", Adw.ResponseAppearance.DESTRUCTIVE); q.set_close_response("cancel")

                        def answer(_q, r):
                            if r != "del":
                                return
                            if rest:
                                accounts.update(a["id"], address="\n".join(rest))
                            else:
                                accounts.remove(a["id"])
                            d.close(); self.window.connect_account()
                        q.connect("response", answer)
                        q.present(b.get_root())
                    out.connect("clicked", ask_folder)
                    fr.add_suffix(out); fg.add(fr)
                page.add(fg)
            current = accounts.active()
            if current and current["kind"] != "local":
                # Michelle 12.11. (gap 57, like Android's AddressSettings): the addresses of the server in use, changeable, and which
                # one answers right now.
                ag = Adw.PreferencesGroup(title=_("Adressen von „{name}“", name=current["name"]))
                inner = Adw.EntryRow(title=_("Im WLAN"), text=current.get("address") or "")
                outer = Adw.EntryRow(title=_("Unterwegs (optional, z. B. musik.example.de)"), text=current.get("external") or "")
                ag.add(inner); ag.add(outer)
                in_use = getattr(self.window.server, "address", None) or ""
                ag.set_description(_("In Benutzung: {address}", address=in_use) if in_use else "")
                save = Gtk.Button(label=_("Übernehmen"), css_classes=["suggested-action"], halign=Gtk.Align.END, margin_top=8, sensitive=False)

                def changed(*_a):
                    save.set_sensitive(inner.get_text().strip() != (current.get("address") or "") or outer.get_text().strip() != (current.get("external") or ""))
                inner.connect("changed", changed); outer.connect("changed", changed)

                def apply(*_a):
                    if not inner.get_text().strip():
                        self.window.toast(_("Die Adresse im WLAN fehlt.")); return
                    accounts.update(current["id"], address=inner.get_text().strip(), external=outer.get_text().strip())
                    d.close(); self.window.connect_account(); self.window.toast(_("Adressen übernommen"))
                save.connect("clicked", apply)
                ag.add(save)
                page.add(ag)
        g = Adw.PreferencesGroup(title=_("Server hinzufügen"), description=_("Deine Musik von deinem eigenen Server – ohne Abo."))
        kinds = Gtk.StringList.new(["Emby", "Jellyfin", "Navidrome", _("Ordner auf diesem Computer")])
        kind = Adw.ComboRow(title=_("Quelle"), model=kinds)
        folders = []
        pick = Adw.ActionRow(title=_("Ordner wählen …"), subtitle=_("z. B. dein Musik-Ordner – LiDio liest nur diese"), activatable=True, visible=False)
        pick.add_suffix(Gtk.Image.new_from_icon_name("folder-open-symbolic"))

        def choose(*_a):
            fd = Gtk.FileDialog(title=_("Musik-Ordner wählen"))

            def done(dlg, res):
                try:
                    files = dlg.select_multiple_folders_finish(res)
                except GLib.Error:
                    return
                for i in range(files.get_n_items()):
                    path = files.get_item(i).get_path()
                    if path and path not in folders:
                        folders.append(path)
                pick.set_subtitle("\n".join(folders) or _("z. B. dein Musik-Ordner"))
            fd.select_multiple_folders(self.window, None, done)
        pick.connect("activated", choose)
        address = Adw.EntryRow(title=_("Adresse im WLAN (z. B. 192.0.2.20:8096)"))
        external = Adw.EntryRow(title=_("Unterwegs (optional, z. B. musik.example.de)"))
        user = Adw.EntryRow(title=_("Benutzer"))
        password = Adw.PasswordEntryRow(title=_("Passwort"))
        for w in (kind, pick, address, external, user, password):
            g.add(w)

        def kind_changed(*_):
            local = kind.get_selected() == 3
            pick.set_visible(local)
            for w in (address, external, user, password):
                w.set_visible(not local)
        kind.connect("notify::selected", kind_changed)
        page.add(g)
        status = Gtk.Label(wrap=True, css_classes=["error"], margin_top=8)
        btn = Gtk.Button(label=_("Verbinden"), css_classes=["suggested-action", "pill"], halign=Gtk.Align.CENTER, margin_top=12)
        bg = Adw.PreferencesGroup(); box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL); box.append(status); box.append(btn); bg.add(box)
        bg.set_description(_("LiDio spricht nur mit diesem Server. Das Passwort bzw. der Zugangsschlüssel liegt im GNOME-Schlüsselbund. Keine Werbung, keine Statistik, kein Konto bei uns."))
        page.add(bg)
        tv.set_content(page); d.set_child(tv)

        def connect(*_a):
            k = ["emby", "jellyfin", "navidrome", "local"][kind.get_selected()]
            if k == "local":
                if not folders:
                    status.set_text(_("Bitte mindestens einen Ordner wählen.")); return
                btn.set_sensitive(False); status.set_text(_("Liest deine Ordner …"))
                from .window import run
                from .local import LocalLibrary

                def made(acc_and_n):
                    d.close(); self.window.connect_account()
                acc = accounts.add("local", "\n".join(folders), "", "", "", _("Auf diesem Computer"))
                run(lambda: (acc, LocalLibrary(acc["id"], folders).scan()), made, lambda m: (btn.set_sensitive(True), status.set_text(m)))
                return
            a, ext, u, pw = address.get_text().strip(), external.get_text().strip(), user.get_text().strip(), password.get_text()
            if not a or not u:
                status.set_text(_("Bitte Adresse und Benutzername eintragen.")); return
            btn.set_sensitive(False); status.set_text("")

            def work():
                if k == "navidrome":
                    s = Subsonic(a, u, pw); name = s.check(); return name, pw, ""
                s = MediaBrowser(k, a, device=accounts.device_id()); s.login(u, pw); name = s.check(); return name, s.token, s.user_id

            def done(r):
                name, secret, uid = r
                accounts.add(k, a, ext, u, secret, name, uid)
                d.close(); self.window.connect_account()

            def fail(msg):
                btn.set_sensitive(True); status.set_text(msg)
            from .window import run
            run(work, done, fail)
        btn.connect("clicked", connect)
        password.connect("entry-activated", connect)
        d.present(self.window)
