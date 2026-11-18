"""Card 7a5f8454: the „Auf CD brennen …“ sheet, like Apple Music's „Burn Settings“ – burner, speed, disc format, gap between
songs, Sound Check („Lautstärke anpassen“), CD-Text; then the progress with remaining time, cancelling, eject and a sound.

What the burner cannot do is greyed out with its reason (Olaf 18.11.: „bedenke, dass nicht jeder brenner cd text kann“) –
asked from the drive (brennen.faehigkeit), never guessed from its name."""

import os
import threading

from gi.repository import Adw, GLib, Gtk

from . import brennen
from .i18n import _, ngettext


def _mmss(s):
    s = int(s)
    return f"{s // 60}:{s % 60:02d}"


class BrennBlatt:
    PAUSEN = [0, 1, 2, 3, 4, 5]
    TEMPI = [0, 4, 8, 16, 24]

    def __init__(self, window, tracks, titel, interpret, kassette_plan=None):
        self.w = window
        # Card dd6a3d1c: a cassette brings its own plan – pause → [[(track or Stille, CD-Text title)]] per CD
        self.kassette_plan = kassette_plan
        self.kassette_synchron = getattr(kassette_plan, "synchron", False)
        self.cd_titel = []
        self.tracks = [t for t in tracks if t is not None]
        self.titel, self.interpret = titel, interpret
        self.laufwerke = brennen.laufwerke()
        self.f = None
        self.brenner = None
        self.discs = []
        self.disc_nr = 0
        self.dialog = Adw.Dialog(title=_("Auf CD brennen"), content_width=440)
        self.stapel = Gtk.Stack(transition_type=Gtk.StackTransitionType.CROSSFADE)
        self.stapel.add_named(self._einstellungen(), "wahl")
        self.stapel.add_named(self._fortschritt(), "lauf")
        tb = Adw.ToolbarView()
        tb.add_top_bar(Adw.HeaderBar(show_end_title_buttons=True))
        tb.set_content(self.stapel)
        self.dialog.set_child(tb)
        self.dialog.connect("close-attempt", self._schliessen_versucht)

    def zeigen(self):
        self.dialog.present(self.w)
        self._pruefen()

    # ---------- the settings page ----------

    def _einstellungen(self):
        seite = Adw.PreferencesPage()
        g1 = Adw.PreferencesGroup()
        self.lw = Adw.ComboRow(title=_("Brenner"), model=Gtk.StringList.new([n for _d, n in self.laufwerke] or [_("Kein Brenner gefunden")]))
        self.lw.set_visible(len(self.laufwerke) > 1)
        self.lw.connect("notify::selected", lambda *_a: self._pruefen())
        g1.add(self.lw)
        self.medium = Adw.ActionRow(title=_("Rohling"), subtitle=_("Wird geprüft …"))
        aktualisieren = Gtk.Button(icon_name="view-refresh-symbolic", valign=Gtk.Align.CENTER, css_classes=["flat"],
                                   tooltip_text=_("Erneut prüfen"))
        aktualisieren.connect("clicked", lambda *_a: self._pruefen())
        self.medium.add_suffix(aktualisieren)
        g1.add(self.medium)
        self.tempo = Adw.ComboRow(title=_("Bevorzugte Geschwindigkeit"),
                                  model=Gtk.StringList.new([_("Maximal möglich")] + [f"{x}×" for x in self.TEMPI[1:]]))
        g1.add(self.tempo)
        seite.add(g1)

        g2 = Adw.PreferencesGroup(title=_("Disc-Format"))
        self.fmt = Adw.ComboRow(title=_("Format"), model=Gtk.StringList.new([_("Audio-CD"), _("MP3-CD"), _("Daten-CD")]))
        self.fmt.connect("notify::selected", lambda *_a: self._neu_planen())
        g2.add(self.fmt)
        self.pause = Adw.ComboRow(title=_("Pause zwischen Titeln"),
                                  model=Gtk.StringList.new([_("Keine")] + [ngettext("{n} Sekunde", "{n} Sekunden", n) for n in self.PAUSEN[1:]]))
        gemerkt = self.w.app._setting("brennen-pause", 2) if hasattr(self.w.app, "_setting") else 2
        self.pause.set_selected(gemerkt if gemerkt in self.PAUSEN else 2)
        self.pause.connect("notify::selected", lambda *_a: self._pause_gewaehlt())
        g2.add(self.pause)
        self.laut = Adw.SwitchRow(title=_("Lautstärke anpassen"), subtitle=_("Alle Titel gleich laut, wie beim Abspielen"), active=False)
        g2.add(self.laut)
        self.text = Adw.SwitchRow(title=_("CD-Text einschließen"), subtitle=_("Titel und Interpreten erscheinen im CD-Spieler"), active=True)
        g2.add(self.text)
        self.mp3_hinweis = Adw.ActionRow(title=_("Andere Formate werden zu MP3"),
                                         subtitle=_("FLAC, AAC und Co. wandelt LiDio vorher in MP3 um; Titel und Tags bleiben."))
        g2.add(self.mp3_hinweis)
        seite.add(g2)

        g3 = Adw.PreferencesGroup()
        self.plan = Adw.ActionRow(title="", subtitle="")
        g3.add(self.plan)
        self.los = Gtk.Button(label=_("Brennen"), css_classes=["suggested-action", "pill"], halign=Gtk.Align.CENTER, margin_top=12)
        self.los.connect("clicked", lambda *_a: self._brennen())
        g3.add(self.los)
        seite.add(g3)
        return seite

    def _pause_gewaehlt(self):
        if hasattr(self.w.app, "_set"):
            self.w.app._set("brennen-pause", self.PAUSEN[self.pause.get_selected()])     # the cassette plan counts with it, too
        self._neu_planen()

    def _dev(self):
        return self.laufwerke[self.lw.get_selected()][0] if self.laufwerke else None

    def _format(self):
        return ("audio", "mp3", "daten")[self.fmt.get_selected()]

    def _pruefen(self):
        """Asks the drive (in a thread – a spinning-up disc can take seconds)."""
        dev = self._dev()
        if not dev:
            self.medium.set_subtitle(_("Es ist kein CD-Brenner angeschlossen."))
            self.los.set_sensitive(False)
            return
        self.medium.set_subtitle(_("Wird geprüft …"))

        def arbeit():
            f = brennen.faehigkeit(dev)
            GLib.idle_add(self._geprueft, f)
        threading.Thread(target=arbeit, daemon=True).start()

    def _geprueft(self, f):
        self.f = f
        if not f.schreibt_cd:
            s = _("Dieses Laufwerk kann keine CDs brennen.")
        elif f.medium is None:
            s = _("Kein Rohling eingelegt – bitte eine leere CD-R oder CD-RW einlegen.")
        elif f.medium == "cd-rom" or (f.beschrieben and not f.loeschbar):
            s = _("Diese CD ist schon beschrieben. Bitte einen leeren Rohling einlegen.")
        elif f.beschrieben:
            s = _("CD-RW mit Daten – sie wird vor dem Brennen gelöscht.")
        else:
            s = _("Leere {art} · {min} Minuten", art="CD-RW" if f.medium == "cd-rw" else "CD-R", min=f.kapazitaet_s // 60)
        self.medium.set_subtitle(s)
        # What the burner cannot do: greyed out, with the reason (not a silent failure after burning). The drive's R-W bits are
        # only a hint (Michelle 18.11.: the VW-BN1 says „no“ and writes it): what counts is what this drive has shown.
        moeglich = brennen.cd_text_moeglich(f)
        self.text.set_sensitive(moeglich)
        if not moeglich:
            self.text.set_active(False)
            self.text.set_subtitle(_("Dieser Brenner kann keinen CD-Text schreiben – die CD spielt trotzdem überall."))
        elif f.cd_text or f.cd_text_bewaehrt:
            self.text.set_subtitle(_("Titel und Interpreten erscheinen im CD-Spieler"))
        else:
            self.text.set_subtitle(_("Ob dieser Brenner CD-Text schreibt, zeigt die erste CD – LiDio liest ihn danach zurück und merkt es sich."))
        if not f.sao and self.pause.get_selected() == 0:
            self.pause.set_selected(2)
        self._neu_planen()
        return False

    def _neu_planen(self):
        fmt = self._format()
        audio = fmt == "audio"
        for r in (self.pause, self.laut, self.text):
            r.set_visible(audio)
        self.mp3_hinweis.set_visible(fmt == "mp3")
        pause_s = self.PAUSEN[self.pause.get_selected()]
        if self.f and not self.f.sao and pause_s == 0:
            # Gapless needs disc-at-once
            self.pause.set_selected(2); return
        kap = self.f.kapazitaet_s if self.f else brennen.AUDIO_MAX_S
        if self.kassette_plan:
            self.fmt.set_visible(False); self.mp3_hinweis.set_visible(False)
            for r in (self.pause, self.laut, self.text):
                r.set_visible(True)
            plan = self.kassette_plan(pause_s)
            self.discs = [[x for x, _t in d] for d in plan]
            self.cd_titel = [[ti for _x, ti in d] for d in plan]
        else:
            # Michelle 18.11.: a single title longer than a whole CD fits on none – named, left out, MP3-CD proposed
            self.zu_lang = [x for x in self.tracks if audio and (x.duration or 0) + 2 > kap]
            self.discs = brennen.verteilen([x for x in self.tracks if x not in self.zu_lang], fmt, pause_s, kapazitaet_s=kap)
        n = len(self.tracks)
        if self.kassette_plan:
            t = "  ·  ".join(_("CD {i}: {dauer}", i=j + 1, dauer=_mmss(sum(x.duration or 0 for x in d) + pause_s * max(0, len(d) - 1) + 2))
                             for j, d in enumerate(self.discs))
        elif audio:
            t = ngettext("{n} Titel", "{n} Titel", n) + " · " + _("{dauer} von {max} Minuten",
                                                                      dauer=_mmss(brennen.dauer(self.tracks, pause_s)), max=kap // 60)
        else:
            t = ngettext("{n} Titel", "{n} Titel", n) + " · " + _("etwa {mb} MB von 700 MB",
                                                                      mb=int(sum((x.duration or 240) * 40_000 for x in self.tracks) / 1048576))
        self.plan.set_title(t)
        if self.kassette_plan:
            self.plan.set_subtitle(_("Seite A und B auf einer CD, mit Stille bis zum Ende von Seite A, wenn eingestellt. CD-Text: A1 …, B1 …") +
                                   ("\n" + _("Am Deck DIRECTION auf beide Seiten stellen.") if getattr(self, "kassette_synchron", False) else "")
                                   if len(self.discs) == 1 else
                                   _("Seite A und B passen zusammen nicht auf eine CD – eine CD je Seite. Nach Seite A fragt LiDio nach dem nächsten Rohling."))
        else:
            self.plan.set_subtitle(ngettext("Passt nicht auf eine CD – wird auf {n} CDs verteilt. Nach jeder CD fragt LiDio nach dem nächsten Rohling.",
                                            "Passt nicht auf eine CD – wird auf {n} CDs verteilt. Nach jeder CD fragt LiDio nach dem nächsten Rohling.",
                                            len(self.discs)) if len(self.discs) > 1 else "")
        lang = getattr(self, "zu_lang", []) if not self.kassette_plan else []
        if lang:
            x = lang[0]
            hinweis = (_("„{titel}“ ist zu lang für eine CD ({dauer} von {max}).", titel=x.title, dauer=_mmss(x.duration or 0), max=_mmss(kap))
                       if len(lang) == 1 else ngettext("{n} Titel sind zu lang für eine CD.", "{n} Titel sind zu lang für eine CD.", len(lang)))
            self.plan.set_subtitle(hinweis + " " + _("Gebrannt wird ohne – eine MP3-CD fasst auch so lange Titel."))
        f = self.f
        bereit = bool(f and f.schreibt_cd and f.medium in ("cd-r", "cd-rw") and (f.leer or f.loeschbar) and any(self.discs))
        fehlt = brennen.werkzeug()
        if fehlt:
            self.plan.set_subtitle(_("Zum Brennen fehlt: {was}. LiDio richtet es auf Wunsch ein (Passwort nötig).", was=", ".join(fehlt)))
            self.los.set_label(_("Einrichten …"))
        else:
            self.los.set_label(_("Brennen") if len(self.discs) <= 1 else _("CD 1 von {n} brennen", n=len(self.discs)))
        self.los.set_sensitive(bereit or bool(fehlt))

    # ---------- the progress page ----------

    def _fortschritt(self):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12, margin_top=24, margin_bottom=24, margin_start=24, margin_end=24)
        self.l_titel = Gtk.Label(xalign=0, css_classes=["title-4"], wrap=True)
        self.l_text = Gtk.Label(xalign=0, wrap=True)
        self.balken = Gtk.ProgressBar()
        self.l_rest = Gtk.Label(xalign=0, css_classes=["dim-label"])
        self.stopp = Gtk.Button(label=_("Abbrechen"), halign=Gtk.Align.CENTER, css_classes=["pill"])
        self.stopp.connect("clicked", lambda *_a: self._abbrechen())
        for x in (self.l_titel, self.l_text, self.balken, self.l_rest, self.stopp):
            box.append(x)
        return box

    def _brennen(self):
        fehlt = brennen.werkzeug()
        if fehlt:
            return self._einrichten(fehlt)
        dev, fmt = self._dev(), ("audio" if self.kassette_plan else self._format())
        tracks = self.discs[self.disc_nr] if self.discs else self.tracks
        if self.disc_nr == 0 and self.f and self.f.beschrieben and self.f.loeschbar:
            if not self._loeschen_gefragt():
                return
        titel = self.titel if len(self.discs) <= 1 else f"{self.titel} ({self.disc_nr + 1}/{len(self.discs)})"
        a = brennen.Auftrag(dev, fmt, tracks, titel, self.interpret, pause_s=self.PAUSEN[self.pause.get_selected()],
                            lautstaerke=self.laut.get_active(),
                            cd_text=self.text.get_active() and bool(self.f and brennen.cd_text_moeglich(self.f)),
                            seriennummer=self.f.seriennummer if self.f else "",
                            cd_titel=self.cd_titel[self.disc_nr] if self.kassette_plan else None,
                            tempo=self.TEMPI[self.tempo.get_selected()], simulieren=os.environ.get("LIDIO_BRENNEN_TEST") == "1")
        self.l_titel.set_label(titel)
        self.l_rest.set_label("")
        self.balken.set_fraction(0)
        self.stopp.set_label(_("Abbrechen")); self.stopp.set_sensitive(True)
        self.stapel.set_visible_child_name("lauf")
        self.dialog.set_can_close(False)
        self.brenner = brennen.Brenner(a, brennen.holen(self.w.server, self.w.app.offline),
                                       lambda x: GLib.idle_add(self._stand, x))
        self._puls = GLib.timeout_add(120, self._pulsieren)
        self.brenner.starten()

    def _loeschen_gefragt(self):
        if getattr(self, "_loeschen_ok", False):
            return True
        q = Adw.AlertDialog(heading=_("CD-RW löschen?"), body=_("Auf der CD-RW ist schon etwas. Es wird beim Brennen gelöscht."))
        q.add_response("nein", _("Abbrechen")); q.add_response("ja", _("Löschen und brennen"))
        q.set_response_appearance("ja", Adw.ResponseAppearance.DESTRUCTIVE)
        q.connect("response", lambda _q, r: (setattr(self, "_loeschen_ok", r == "ja"), self._brennen() if r == "ja" else None))
        q.present(self.w)
        return False

    def _pulsieren(self):
        # Never a still picture while waiting (Olaf 25.10.): the bar moves until the tool reports its first percent
        a = self.brenner.a if self.brenner else None
        if not a or a.fertig:
            return False
        if a.anteil <= 0.001:
            self.balken.pulse()
        return True

    def _stand(self, a):
        if a.anteil > 0.001:
            self.balken.set_fraction(a.anteil)
        self.l_text.set_label(a.text)
        if a.restzeit is not None:
            m = max(1, round(a.restzeit / 60))
            self.l_rest.set_label(ngettext("Noch etwa {n} Minute", "Noch etwa {n} Minuten", m) if a.restzeit >= 45
                                  else _("Gleich fertig"))
        if a.fertig:
            self._fertig(a)
        return False

    def _fertig(self, a):
        self.brenner = None
        self.dialog.set_can_close(True)
        self.l_rest.set_label("")
        if a.fehler:
            self.l_text.set_label(a.fehler)
            self.stopp.set_label(_("Schließen")); self.stopp.set_sensitive(True)
            self._nach = "schliessen"
            return
        _klang()
        self.balken.set_fraction(1)
        rest = len(self.discs) - self.disc_nr - 1
        if a.ohne_cd_text and self.text.get_active():
            self.l_text.set_label(_("Fertig. Dieser Brenner hat keinen CD-Text geschrieben – die CD spielt trotzdem überall. LiDio merkt es sich."))
            self.text.set_active(False); self.text.set_sensitive(False)
        elif a.abweichung:
            self.l_text.set_label(_("Fertig – aber der CD-Text liest sich anders zurück als geschrieben (bei {n} Einträgen). Die Musik ist trotzdem in Ordnung.",
                                    n=len(a.abweichung)))
        elif not a.ohne_cd_text:
            self.l_text.set_label(_("Fertig. Die CD wurde ausgeworfen."))
        if rest > 0:
            self.disc_nr += 1
            self.l_text.set_label(self.l_text.get_label() + " " + _("Bitte den nächsten Rohling einlegen."))
            self.stopp.set_label(_("CD {i} von {n} brennen", i=self.disc_nr + 1, n=len(self.discs)))
            self._nach = "weiter"
        else:
            self.stopp.set_label(_("Fertig"))
            self._nach = "schliessen"

    def _abbrechen(self):
        nach = getattr(self, "_nach", None)
        if self.brenner:
            self.stopp.set_sensitive(False)
            self.l_text.set_label(_("Wird abgebrochen …"))
            self.brenner.abbrechen()
            return
        self._nach = None
        if nach == "weiter":
            self.stapel.set_visible_child_name("wahl")
            self._pruefen()
        else:
            self.dialog.close()

    def _schliessen_versucht(self, *_a):
        if self.brenner:
            self.w.toast(_("Erst abbrechen oder warten, bis die CD fertig ist."))

    # ---------- setting up cdrdao/xorriso ----------

    def _einrichten(self, fehlt):
        """pkexec apt-get install – the system's own password dialog; nothing else is changed."""
        import subprocess
        pakete = {"cdrdao": "cdrdao", "xorriso": "xorriso"}
        self.los.set_sensitive(False)
        self.los.set_label(_("Wird eingerichtet …"))

        def arbeit():
            try:
                r = subprocess.run(["pkexec", "apt-get", "install", "-y"] + [pakete[p] for p in fehlt],
                                   capture_output=True, text=True, timeout=600)
                ok = r.returncode == 0
            except (OSError, subprocess.SubprocessError):
                ok = False
            GLib.idle_add(lambda: (self.w.toast(_("Eingerichtet.") if ok else _("Einrichten ging nicht.")), self._neu_planen(), False)[-1])
        threading.Thread(target=arbeit, daemon=True).start()


def _klang():
    """A short sound when the CD is done (like Music's)."""
    try:
        import gi
        gi.require_version("Gst", "1.0")
        from gi.repository import Gst
        p = "/usr/share/sounds/freedesktop/stereo/complete.oga"
        if os.path.exists(p):
            bin_ = Gst.ElementFactory.make("playbin", "lidio-cd-fertig")
            bin_.set_property("uri", GLib.filename_to_uri(p))
            bin_.set_state(Gst.State.PLAYING)
            GLib.timeout_add_seconds(5, lambda: (bin_.set_state(Gst.State.NULL), False)[-1])
    except Exception:          # noqa: BLE001 – a missing sound is no failure
        pass


def oeffnen(window, tracks, titel, interpret=None, kassette_plan=None):
    """From the playlist/album menu (tracks already loaded) or with a function that loads them."""
    if not brennen.laufwerke():
        window.toast(_("Es ist kein CD-Brenner angeschlossen."))
        return
    if interpret is None:
        artists = {t.artist for t in tracks if t.artist}
        interpret = artists.pop() if len(artists) == 1 else _("Verschiedene Interpreten")
    BrennBlatt(window, tracks, titel, interpret, kassette_plan).zeigen()
