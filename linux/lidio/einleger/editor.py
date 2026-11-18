"""Card 33f6d44c: the insert editor – preview in the middle, inspector on the right like Pages, undo with Ctrl+Z, light and
dark. Nothing from the net: the cover comes from the own library (or an own file), fonts from the system or own files."""

import copy
import json
import os
import shutil
import subprocess
import tempfile

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gdk, Gio, GLib, Gtk, Pango

from ..i18n import _
from . import drucken, formate, projekt, zeichnen

FORMAT_IDS = formate.REIHENFOLGE


def format_name(i):
    return {"jcard-lang-0": _("J-Card"), "jcard-kurz-0": _("J-Card, kurze Klappe"), "jcard-lang-1": _("J-Card + 1 Einlage"),
            "jcard-lang-2": _("J-Card + 2 Einlagen"), "jcard-kurz-1": _("J-Card, kurze Klappe + 1 Einlage"),
            "jcard-kurz-2": _("J-Card, kurze Klappe + 2 Einlagen"), "jcard-eigen": _("J-Card, eigene Maße"),
            "cd-booklet-1": _("CD-Booklet, ein Blatt"), "cd-booklet-2": _("CD-Booklet, gefaltet (4 Seiten)"),
            "cd-inlay": _("CD-Inlay (Rückseite)"), "cd-slim": _("CD-Slimcase (Vorderseite)"), "cd-disc": _("CD-Aufdruck (Disc-Fach)"),
            "leporello": _("Faltbooklet (Leporello)"), "ocard-kassette": _("O-Card um die Kassette"), "ocard-box": _("O-Card um die Box"),
            "cd-huelle": _("CD-Papierhülle"), "ucard-0": _("U-Card (volle Rückseite)"), "ucard-1": _("U-Card + 1 Einlage"), "ucard-2": _("U-Card + 2 Einlagen"),
            "etikett-streifen": _("Etikett, schmaler Streifen"), "etikett-voll": _("Etikett, vollflächig"),
            "etikett-fenster": _("Etikett mit Fenster"), "etikett-spulen": _("Etikett mit Spulenlöchern"),
            "etikett-eigen": _("Etikett, eigene Form"), "md-jcard": _("MiniDisc-Einleger"),
            "md-jcard-2": _("MiniDisc-Einleger mit Ausklapp-Feldern"), "md-etikett": _("MiniDisc-Etikett (Vorderseite)"),
            "md-ruecken": _("MiniDisc-Rückenetikett")}.get(i, i)
EINRASTEN_MM = 1.5


def _rgba(hexwert):
    c = Gdk.RGBA(); c.parse(hexwert or "#000000"); return c


def _hex(rgba):
    return "#%02x%02x%02x" % (int(rgba.red * 255), int(rgba.green * 255), int(rgba.blue * 255))


class Editor(Adw.Window):
    def __init__(self, eltern, p, datei=None):
        super().__init__(title=_("Einleger gestalten"), default_width=1180, default_height=820, transient_for=eltern)
        self.p = p
        self.datei = datei
        self.teil = 0
        self.seite = "aussen"
        self.zurueck, self.vor = [], []
        self._stand = json.dumps(p, sort_keys=True)
        self._sichern_zeit = None
        self.auswahl = None                         # index of the selected free field
        self._zieh = None
        self._baue_ui()
        self._fuellen()
        self.connect("close-request", lambda *_a: (self._jetzt_sichern(), False)[1])

    # ---------- state, undo, saving ----------

    @property
    def g(self):
        return self.p["teile"][self.teil]["gestaltung"]

    def aendern(self, fn, neu_fuellen=False):
        """Every change goes through here: undo step, redraw, save a moment later."""
        vorher = self._stand
        fn()
        jetzt = json.dumps(self.p, sort_keys=True)
        if jetzt == vorher:
            return
        self.zurueck.append(vorher); self.vor.clear()
        del self.zurueck[:-200]
        self._stand = jetzt
        self._knoepfe()
        self.flaeche.queue_draw()
        if neu_fuellen:
            self._fuellen()
        self._ueberlauf()
        if self._sichern_zeit:
            GLib.source_remove(self._sichern_zeit)
        self._sichern_zeit = GLib.timeout_add(800, self._jetzt_sichern)

    def _jetzt_sichern(self):
        self._sichern_zeit = None
        try:
            projekt.sichern(self.p)
        except OSError:
            pass
        return False

    def _schritt(self, von, nach):
        if not von:
            return
        nach.append(self._stand)
        self._stand = von.pop()
        self.p.clear(); self.p.update(json.loads(self._stand))
        self._knoepfe(); self._fuellen(); self.flaeche.queue_draw()

    def _knoepfe(self):
        self.k_zurueck.set_sensitive(bool(self.zurueck)); self.k_vor.set_sensitive(bool(self.vor))

    # ---------- the window ----------

    def _baue_ui(self):
        tb = Adw.ToolbarView()
        kopf = Adw.HeaderBar()
        self.k_zurueck = Gtk.Button(icon_name="edit-undo-symbolic", tooltip_text=_("Rückgängig (Strg+Z)"))
        self.k_vor = Gtk.Button(icon_name="edit-redo-symbolic", tooltip_text=_("Wiederholen (Strg+Umschalt+Z)"))
        self.k_zurueck.connect("clicked", lambda *_a: self._schritt(self.zurueck, self.vor))
        self.k_vor.connect("clicked", lambda *_a: self._schritt(self.vor, self.zurueck))
        kopf.pack_start(self.k_zurueck); kopf.pack_start(self.k_vor)
        # „Karte drehen“: outside / inside
        seiten = Adw.ToggleGroup()
        self.seiten_toggles = {}
        for name, text in (("aussen", _("Außen")), ("innen", _("Innen"))):
            self.seiten_toggles[name] = Adw.Toggle(name=name, label=text)
            seiten.add(self.seiten_toggles[name])
        seiten.set_active_name("aussen")
        seiten.connect("notify::active-name", lambda g, *_a: (setattr(self, "seite", g.get_active_name()), setattr(self, "auswahl", None),
                                                               self.flaeche.queue_draw(), self._feld_inspektor()))
        kopf.set_title_widget(seiten)
        drucken_k = Gtk.Button(label=_("Drucken …"), css_classes=["suggested-action"])
        drucken_k.connect("clicked", lambda *_a: self._drucken())
        kopf.pack_end(drucken_k)
        menue = Gio.Menu()
        menue.append(_("Als PDF sichern …"), "einleger.pdf")
        menue.append(_("Entwurf sichern unter …"), "einleger.json-sichern")
        menue.append(_("Entwurf öffnen …"), "einleger.json-oeffnen")
        menue.append(_("Als Vorlage sichern …"), "einleger.vorlage-sichern")
        kopf.pack_end(Gtk.MenuButton(icon_name="open-menu-symbolic", menu_model=menue, tooltip_text=_("Mehr")))
        gruppe = Gio.SimpleActionGroup()
        for name, cb in (("pdf", self._pdf), ("json-sichern", self._json_sichern), ("json-oeffnen", self._json_oeffnen),
                         ("vorlage-sichern", self._vorlage_sichern)):
            a = Gio.SimpleAction.new(name, None); a.connect("activate", lambda *_a, cb=cb: cb()); gruppe.add_action(a)
        self.insert_action_group("einleger", gruppe)
        tasten = Gtk.ShortcutController()
        for kuerzel, cb in (("<Control>z", lambda *_a: self._schritt(self.zurueck, self.vor)),
                            ("<Control><Shift>z", lambda *_a: self._schritt(self.vor, self.zurueck)),
                            ("<Control>p", lambda *_a: self._drucken()), ("Delete", lambda *_a: self._feld_loeschen())):
            tasten.add_shortcut(Gtk.Shortcut(trigger=Gtk.ShortcutTrigger.parse_string(kuerzel), action=Gtk.CallbackAction.new(lambda *a, cb=cb: (cb(), True)[1])))
        self.add_controller(tasten)
        tb.add_top_bar(kopf)

        geteilt = Gtk.Paned(orientation=Gtk.Orientation.HORIZONTAL, shrink_end_child=False, resize_end_child=False)
        self.flaeche = Gtk.DrawingArea(hexpand=True, vexpand=True)
        self.flaeche.set_draw_func(self._malen)
        zieh = Gtk.GestureDrag()
        zieh.connect("drag-begin", self._zieh_anfang); zieh.connect("drag-update", self._zieh_weiter); zieh.connect("drag-end", self._zieh_ende)
        self.flaeche.add_controller(zieh)
        rad = Gtk.EventControllerScroll(flags=Gtk.EventControllerScrollFlags.VERTICAL)
        rad.connect("scroll", self._rad)
        self.flaeche.add_controller(rad)
        self.hinweis = Gtk.Label(css_classes=["dim-label", "caption"], wrap=True, margin_bottom=8, valign=Gtk.Align.END)
        ueber = Gtk.Overlay(); ueber.set_child(self.flaeche); ueber.add_overlay(self.hinweis)
        geteilt.set_start_child(ueber)
        self.inspektor = Adw.PreferencesPage(width_request=360)
        geteilt.set_end_child(self.inspektor)
        geteilt.set_position(800)
        tb.set_content(geteilt)
        self.set_content(tb)
        self._knoepfe()

    # ---------- inspector ----------

    def _leeren(self):
        for gr in list(getattr(self, "_gruppen", [])):
            self.inspektor.remove(gr)
        self._gruppen = []

    def _gruppe(self, titel, beschreibung=None):
        gr = Adw.PreferencesGroup(title=titel, description=beschreibung)
        self.inspektor.add(gr); self._gruppen.append(gr)
        return gr

    def _fuellen(self):
        self._leeren()
        p, g, inh = self.p, self.g, self.p["inhalt"]
        fmt = formate.format_von(self.p["teile"][self.teil]["format"])

        # Card 33f6d44c point 12: one project, several parts (J-card, CD booklet, inlay …) – the content holds for all
        gr = self._gruppe(_("Teile"), _("Titel, Titelliste, Cover und Notiz gelten für alle Teile; die Gestaltung hat jedes Teil für sich."))
        teile_namen = [f"{i + 1}. {format_name(t_['format'].get('id'))}" for i, t_ in enumerate(self.p["teile"])]
        teilwahl = Adw.ComboRow(title=_("Teil"), model=Gtk.StringList.new(teile_namen), selected=self.teil)
        teilwahl.connect("notify::selected", lambda r, *_a: self._teil_wechseln(r.get_selected()))
        gr.add(teilwahl)
        # card point 20: own templates (e.g. U-card + booklet) – parts and their design, the content stays
        vorlagen = drucken.bibliothek("vorlagen.json")
        if vorlagen:
            v_ids = list(vorlagen)
            vr = Adw.ComboRow(title=_("Eigene Vorlage anwenden"), model=Gtk.StringList.new(["–"] + [vorlagen[i].get("name", i) for i in v_ids]))
            vr.set_subtitle(_("Ersetzt die Teile, Titel und Titelliste bleiben"))

            def anwenden(r, *_a):
                if r.get_selected() > 0:
                    v = copy.deepcopy(vorlagen[v_ids[r.get_selected() - 1]])
                    self.teil = 0
                    self.aendern(lambda: self.p.__setitem__("teile", v["teile"]), True)
            vr.connect("notify::selected", anwenden)
            gr.add(vr)
        neu = Adw.ButtonRow(title=_("Teil hinzufügen"))
        neu.connect("activated", lambda *_a: self._teil_hinzu())
        gr.add(neu)
        if len(self.p["teile"]) > 1:
            weg = Adw.ButtonRow(title=_("Dieses Teil entfernen"), css_classes=["destructive-action"])
            weg.connect("activated", lambda *_a: self._teil_weg())
            gr.add(weg)

        gr = self._gruppe(_("Format"), fmt.quelle)
        namen = [format_name(i) for i in FORMAT_IDS]
        wahl = Adw.ComboRow(title=_("Vorlage"), model=Gtk.StringList.new(namen))
        aktuell = self.p["teile"][self.teil]["format"].get("id", "jcard-lang-0")
        wahl.set_selected(FORMAT_IDS.index(aktuell) if aktuell in FORMAT_IDS else 0)
        wahl.connect("notify::selected", lambda r, *_a: self.aendern(
            lambda: self.p["teile"][self.teil].__setitem__("format", {"id": FORMAT_IDS[r.get_selected()],
                                                                     "masse": self.p["teile"][self.teil]["format"].get("masse", {})}), True))
        gr.add(wahl)
        if aktuell == "jcard-eigen":
            m = self.p["teile"][self.teil]["format"].setdefault("masse", {})
            for schluessel, titel, wert in (("breite", _("Breite (mm)"), 101.6), ("cover", _("Cover (mm)"), 64.92),
                                            ("ruecken", _("Rücken (mm)"), 12.7), ("klappe", _("Klappe (mm)"), 25.4)):
                r = Adw.SpinRow.new_with_range(5, 250, 0.1); r.set_digits(1); r.set_title(titel); r.set_value(m.get(schluessel, wert))
                r.connect("notify::value", lambda r, *_a, s=schluessel: self.aendern(lambda: m.__setitem__(s, round(r.get_value(), 1))))
                gr.add(r)
        if aktuell.startswith("leporello"):
            self._leporello(gr, self.p["teile"][self.teil]["format"].setdefault("masse", {}), fmt)
        if aktuell == "etikett-eigen":
            self._etikett_form(gr, self.p["teile"][self.teil]["format"].setdefault("masse", {}), fmt)
        gr.add(Adw.ActionRow(title=_("Größe"), subtitle=f"{fmt.breite:.1f} × {fmt.hoehe:.1f} mm"))
        # labels: the preview's two sides are the cassette's sides A and B
        etikett = fmt.medium == "etikett"
        if hasattr(self, "seiten_toggles"):
            ab = etikett and fmt.ab
            self.seiten_toggles["aussen"].set_label(_("Seite A") if ab else _("Etikett") if etikett else _("Außen"))
            self.seiten_toggles["innen"].set_label(_("Seite B") if ab else _("Innen"))
            self.seiten_toggles["innen"].set_enabled(not etikett or ab)
        # The case: holes for its pins (own values) – only cassettes with a flap
        teil = self.p["teile"][self.teil]
        rollen = {f.rolle for f in fmt.felder} | {f.innen for f in fmt.felder}
        if fmt.medium == "kassette" and "klappe" in [f.name for f in fmt.felder]:
            self._huelle(gr, teil)
        self._rest(p, g, inh, fmt, rollen)

    def _huelle(self, gr, teil):
        u = str(teil["format"].get("id", "")).startswith("ucard")
        h_ids = ["gallun", "eigen", "keine"] if u else ["keine", "eigen"]
        h_namen = [_("Gallun-Hülle"), _("Eigene Hülle"), _("Ohne Löcher")] if u else [_("Ohne Löcher"), _("Eigene Hülle")]
        h_jetzt = (teil.get("huelle") or {}).get("id", "gallun" if u else "keine")
        huelle = Adw.ComboRow(title=_("Hülle"), model=Gtk.StringList.new(h_namen), selected=h_ids.index(h_jetzt) if h_jetzt in h_ids else 0)
        info = formate.huelle_von(teil)
        huelle.connect("notify::selected", lambda r, *_a: self.aendern(
            lambda: teil.__setitem__("huelle", {**formate.huelle_von(teil), "id": h_ids[r.get_selected()]}), True))
        gr.add(huelle)
        if info.get("quelle") and h_jetzt != "eigen":
            gr.add(Adw.ActionRow(title=_("Quelle der Lochmaße"), subtitle=info["quelle"], subtitle_lines=0, css_classes=["property"]))
        if u and h_jetzt != "keine":
            gr.add(Adw.ActionRow(title=_("Die lange Klappe reicht über die Stifte der Hülle – dort sind Löcher zum Ausschneiden."), subtitle_lines=0))
        elif h_jetzt != "keine":
            gr.add(Adw.ActionRow(title=_("Die Stifte gehen durch die Klappe."), subtitle=_("Mit kurzer Klappe sind keine Aussparungen nötig."),
                                 subtitle_lines=0))
        else:
            gr.add(Adw.ActionRow(title=_("Richtig gefaltet braucht die J-Card keine Löcher."), subtitle_lines=0))
        if h_jetzt == "eigen":
            h = teil["huelle"]
            for schluessel, titel in (("abstand", _("Stifte Mitte–Mitte (mm)")), ("falz", _("Stifte ab Falz Rücken/Klappe (mm)")), ("d", _("Loch-Ø (mm)"))):
                r = Adw.SpinRow.new_with_range(0, 120, 0.1); r.set_digits(1); r.set_title(titel); r.set_value(float(h.get(schluessel, 0)))
                r.connect("notify::value", lambda r, *_a, s=schluessel: self.aendern(lambda: h.__setitem__(s, round(r.get_value(), 1))))
                gr.add(r)

    def _rest(self, p, g, inh, fmt, rollen):
        gr = self._gruppe(_("Inhalt"))
        for schluessel, titel in (("titel", _("Titel")), ("interpret", _("Interpret")), ("band", _("Band (z. B. C-60)")), ("datum", _("Datum")),
                                  ("notiz", _("Notiz"))):
            r = Adw.EntryRow(title=titel, text=inh.get(schluessel) or "")
            r.connect("changed", lambda r, s=schluessel: self.aendern(lambda: inh.__setitem__(s, r.get_text())))
            gr.add(r)
        liste = Adw.ActionRow(title=_("Titelliste"), subtitle=_("Seite A: {a} · Seite B: {b}", a=len(inh["seiten"].get("A", [])),
                                                                                         b=len(inh["seiten"].get("B", []))), activatable=True)
        liste.add_suffix(Gtk.Image.new_from_icon_name("go-next-symbolic"))
        liste.connect("activated", lambda *_a: self._titelliste())
        gr.add(liste)

        gr = self._gruppe(_("Cover"))
        gr.set_visible("cover" in rollen)
        c = g["cover"]
        bildwahl = Adw.ActionRow(title=_("Bild"), subtitle=os.path.basename(inh.get("cover") or "") or _("Kein Bild"), activatable=True)
        bildwahl.add_suffix(Gtk.Image.new_from_icon_name("document-open-symbolic"))
        bildwahl.connect("activated", lambda *_a: self._bild_waehlen(lambda pfad: self.aendern(lambda: inh.__setitem__("cover", pfad), True)))
        gr.add(bildwahl)
        self._wahl(gr, _("Titel"), [("oben", _("Oben")), ("mitte", _("Mitte")), ("unten", _("Unten")), ("aus", _("Aus"))], c, "titel")
        self._wahl(gr, _("Überlagerung"), [("keine", _("Keine")), ("verlauf", _("Verlauf")), ("vignette", _("Vignette"))], c, "ueberlagerung")
        if fmt.medium == "kassette":
            self._schalter(gr, _("„Stereo“-Hinweis"), c, "stereo")
        zoom = Adw.SpinRow.new_with_range(0.5, 4, 0.05); zoom.set_digits(2); zoom.set_title(_("Zoom")); zoom.set_value(c.get("zoom", 1.0))
        zoom.set_subtitle(_("Bild in der Vorschau ziehen zum Verschieben – es rastet in der Mitte ein"))
        zoom.connect("notify::value", lambda r, *_a: self.aendern(lambda: c.__setitem__("zoom", round(r.get_value(), 2))))
        gr.add(zoom)
        mitte = Adw.ButtonRow(title=_("Bild zurücksetzen"))
        mitte.connect("activated", lambda *_a: self.aendern(lambda: c.update(x=0.0, y=0.0, zoom=1.0), True))
        gr.add(mitte)

        gr = self._gruppe(_("Rücken"))
        gr.set_visible("ruecken" in rollen)
        r = g["ruecken"]
        text = Adw.EntryRow(title=_("Text (leer: Interpret – Titel)"), text=r.get("text") or "")
        text.connect("changed", lambda e: self.aendern(lambda: r.__setitem__("text", e.get_text())))
        gr.add(text)
        self._wahl(gr, _("Position"), [("links", _("Links")), ("mitte", _("Mitte")), ("rechts", _("Rechts"))], r, "position")
        self._farbe(gr, _("Textfarbe"), r, "farbe")
        self._farbe(gr, _("Hintergrund"), r, "hintergrund")

        if fmt.medium == "etikett":
            gr = self._gruppe(_("Etikett"), _("Seite A und B je ein Etikett; die Titelliste läuft um Fenster und Spulenlöcher herum.") if fmt.ab
                              else _("Ein Etikett mit allen Titeln."))
            e = g.setdefault("etikett", dict(projekt.GESTALTUNG["etikett"]))
            e.setdefault("notiz", True)
            if fmt.ab:
                self._schalter(gr, _("Seitenbuchstabe A/B"), e, "buchstabe")
            self._schalter(gr, _("Notiz"), e, "notiz")
            self._schalter(gr, _("Titelliste der Seite"), e, "liste")
            self._schalter(gr, _("Cover als Hintergrund"), e, "cover")
        gr = self._gruppe(_("Titelliste") if fmt.medium != "kassette" else _("Klappe und Rückseite"))
        k = g["klappe"]
        if fmt.medium != "etikett":
            self._wahl(gr, _("Anordnung"), [("spalten", _("Spalten A | B")), ("fliesstext", _("Fließtext"))], k, "layout")
        self._schalter(gr, _("Zeiten"), k, "zeiten")
        self.ueberlauf_zeile = Adw.ActionRow(title=_("Die Titelliste passt nicht ganz"), subtitle=_("Fließtext, ohne Zeiten oder eine größere Vorlage wählen"),
                                             css_classes=["error"], visible=False)
        gr.add(self.ueberlauf_zeile)

        gr = self._gruppe(_("Farben und Schrift"))
        self._farbe(gr, _("Papier"), g, "papier")
        self._farbe(gr, _("Schrift"), g, "schriftfarbe")
        angleichen = Adw.ButtonRow(title=_("Papier an Cover angleichen"))
        angleichen.set_sensitive(bool(inh.get("cover")))
        angleichen.connect("activated", lambda *_a: self.aendern(lambda: g.__setitem__("papier", zeichnen.mittelfarbe(inh.get("cover")) or g["papier"]), True))
        gr.add(angleichen)
        schrift = Adw.ActionRow(title=_("Schriftart"))
        knopf = Gtk.FontDialogButton(dialog=Gtk.FontDialog(), level=Gtk.FontLevel.FAMILY, valign=Gtk.Align.CENTER)
        knopf.set_font_desc(Pango.FontDescription.from_string(g.get("schrift") or "Sans"))
        knopf.connect("notify::font-desc", lambda b, *_a: self.aendern(lambda: g.__setitem__("schrift", b.get_font_desc().get_family() or "Sans")))
        schrift.add_suffix(knopf)
        gr.add(schrift)
        eigene = Adw.ButtonRow(title=_("Eigene Schrift hinzufügen (TTF/OTF) …"))
        eigene.connect("activated", lambda *_a: self._schrift_hinzu())
        gr.add(eigene)

        gr = self._gruppe(_("Textfelder und Bilder"), _("Auf der Karte ziehen; Entf löscht das gewählte Feld"))
        for titel, cb in ((_("Textfeld hinzufügen"), self._text_hinzu), (_("Bild hinzufügen …"), self._bild_hinzu)):
            b = Adw.ButtonRow(title=titel); b.connect("activated", lambda *_a, cb=cb: cb()); gr.add(b)
        self.feld_gruppe = self._gruppe(_("Gewähltes Feld"))
        self._feld_inspektor()

        if fmt.rund:
            self._disc_gruppe(fmt)
            return
        if fmt.medium == "etikett":
            self._etikett_druck(fmt)
            self._ueberlauf()
            return
        gr = self._gruppe(_("Drucken"))
        self.je_blatt = Adw.ComboRow(title=_("Karten je A4-Blatt"), model=Gtk.StringList.new(["1", "2"]))
        self.je_blatt.set_selected(1 if len(drucken.plaetze(fmt, 2)) == 2 else 0)
        gr.add(self.je_blatt)
        innen = zeichnen.hat_innen(self.p, self.teil)
        self.beidseitig = Adw.SwitchRow(title=_("Beidseitig (Wenden an der kurzen Kante)"), active=innen, sensitive=innen)
        if not innen:
            self.beidseitig.set_subtitle(_("Dieses Teil hat keine Innenseite – es wird einseitig gedruckt."))
        gr.add(self.beidseitig)
        # Michelle 18.11.: the back lands a little off – per printer, read off the calibration sheet
        name = drucken.drucker()
        vx, vy = drucken.versatz(name)
        self.versatz = []
        for titel, wert in ((_("Versatz Rückseite x (mm)"), vx), (_("Versatz Rückseite y (mm)"), vy)):
            r = Adw.SpinRow.new_with_range(-10, 10, 0.1); r.set_digits(1); r.set_title(titel); r.set_value(wert)
            r.connect("notify::value", lambda *_a: drucken.versatz_merken(name, self.versatz[0].get_value(), self.versatz[1].get_value()))
            gr.add(r); self.versatz.append(r)
        kal = Adw.ButtonRow(title=_("Kalibrierblatt drucken"))
        kal.connect("activated", lambda *_a: self._kalibrieren())
        gr.add(kal)
        self._ueberlauf()

    def _disc_gruppe(self, fmt):
        """Card point 14: the blank (outer/inner Ø), test print on paper, print on the disc tray, the tray's offset."""
        teil = self.p["teile"][self.teil]
        m = teil["format"].setdefault("masse", {"aussen": fmt.rund[0], "innen": fmt.rund[1]})
        vorlagen = {**formate.ROHLINGE, **drucken.eigene_rohlinge()}
        namen = {"voll-23-118": _("Vollflächig 23/118"), "voll-22-116": _("Vollflächig 22/116"), "ring-45-116": _("Mit Ring 45/116"),
                 "ring-36-116": _("Mit Ring 36/116"), "ring-38-116": _("Mit Ring 38/116"), "ring-42-116": _("Mit Ring 42/116"),
                 "ring-44-116": _("Mit Ring 44/116"), "vinyl-23-70": _("Vinyl-Look 23/70"), "vinyl-23-78": _("Vinyl-Look 23/78")}
        ids = list(vorlagen) + ["frei"]
        jetzt = m.get("rohling", formate.STANDARD_ROHLING if (m.get("aussen"), m.get("innen")) == (118.0, 23.0) else "frei")
        gr = self._gruppe(_("Rohling"), vorlagen.get(jetzt, {}).get("quelle") or _("eigene Maße"))
        wahl = Adw.ComboRow(title=_("Vorlage"), model=Gtk.StringList.new([namen.get(i, vorlagen.get(i, {}).get("name", "")) for i in ids[:-1]] + [_("Eigene Maße")]))
        wahl.set_selected(ids.index(jetzt) if jetzt in ids else len(ids) - 1)

        def vorlage(r, *_a):
            i = ids[r.get_selected()]
            v = vorlagen.get(i)
            self.aendern(lambda: m.update({"rohling": i, **({"aussen": v["aussen"], "innen": v["innen"], "platte": v.get("platte", False)} if v else {})}), True)
        wahl.connect("notify::selected", vorlage)
        gr.add(wahl)
        # Olaf: freely in steps of 0.5 mm
        for schluessel, titel, lo, hi in (("aussen", _("Bedruckbar außen, Ø (mm)"), 30, 120), ("innen", _("Bedruckbar innen, Ø (mm)"), 10, 80)):
            r = Adw.SpinRow.new_with_range(lo, hi, 0.5); r.set_digits(1); r.set_title(titel); r.set_value(float(m.get(schluessel, 0)))
            r.connect("notify::value", lambda r, *_a, s=schluessel: self.aendern(lambda: m.update({s: round(r.get_value() * 2) / 2, "rohling": "frei"})))
            gr.add(r)
        platte = Adw.SwitchRow(title=_("Schallplatten-Stil (nur ein inneres Feld bedruckbar)"), active=bool(m.get("platte")))
        platte.connect("notify::active", lambda r, *_a: self.aendern(lambda: m.update({"platte": r.get_active(), "rohling": "frei"})))
        gr.add(platte)
        sichern = Adw.ButtonRow(title=_("Als eigene Rohling-Vorlage sichern …"))
        sichern.connect("activated", lambda *_a: self._rohling_sichern(m))
        gr.add(sichern)
        gr = self._gruppe(_("Drucken"), _("Zuerst auf Papier probedrucken und einen Rohling auflegen; passt der Umriss nicht, den Versatz des Disc-Fachs eintragen."))
        name = drucken.drucker()
        vx, vy = drucken.versatz((name or "") + "#disc")
        self.disc_versatz = []
        for titel, wert in ((_("Versatz Disc-Fach x (mm)"), vx), (_("Versatz Disc-Fach y (mm)"), vy)):
            r = Adw.SpinRow.new_with_range(-10, 10, 0.1); r.set_digits(1); r.set_title(titel); r.set_value(wert)
            r.connect("notify::value", lambda *_a: drucken.versatz_merken((name or "") + "#disc", self.disc_versatz[0].get_value(),
                                                                        self.disc_versatz[1].get_value()))
            gr.add(r); self.disc_versatz.append(r)
        for titel, papier in ((_("Probedruck auf Papier"), True), (_("Auf die CD drucken …"), False)):
            b = Adw.ButtonRow(title=titel); b.connect("activated", lambda *_a, pa=papier: self._disc_drucken(pa)); gr.add(b)

    # ---------- the fold-out booklet (card point 19) ----------

    def _leporello(self, gr, m, fmt):
        m.setdefault("felder", 6)
        m.setdefault("inhalte", dict(formate.LEPORELLO_START))
        n = m["felder"]
        r = Adw.SpinRow.new_with_range(2, 6, 1); r.set_title(_("Felder")); r.set_subtitle(_("{n} Seiten mit Vorder- und Rückseite", n=2 * n))
        r.set_value(n)
        r.connect("notify::value", lambda r, *_a: self.aendern(lambda: m.__setitem__("felder", int(r.get_value())), True))
        gr.add(r)
        ansicht = Adw.SwitchRow(title=_("Als Doppelseiten zeigen"), subtitle=_("Aus: der Druckbogen mit Streifen und Klebelaschen"),
                                active=getattr(self, "doppelseiten", False))
        ansicht.connect("notify::active", lambda s, *_a: (setattr(self, "doppelseiten", s.get_active()), setattr(self, "auswahl", None),
                                                           self.flaeche.queue_draw()))
        gr.add(ansicht)
        arten = [("leer", _("Leer")), ("cover", _("Cover")), ("liste", _("Titelliste")), ("notiz", _("Notiz")),
                 ("text", _("Text aus Datei (z. B. Liedtext) …")), ("bild", _("Bild …"))]
        inh = m["inhalte"]
        for seite in range(1, 2 * n + 1):
            jetzt = inh.get(str(seite), "leer")
            art = jetzt.split(":", 1)[0]
            zeile = Adw.ComboRow(title=_("Seite {n}", n=seite), model=Gtk.StringList.new([x[1] for x in arten]))
            zeile.set_selected([a for a, _t in arten].index(art) if art in [a for a, _t in arten] else 0)
            if ":" in jetzt:
                zeile.set_subtitle(os.path.basename(jetzt.split(":", 1)[1]))

            def gewaehlt(z, *_a, s=seite):
                a = arten[z.get_selected()][0]
                if a in ("text", "bild"):
                    def setzen(pfad, a=a):
                        self.aendern(lambda: inh.__setitem__(str(s), f"{a}:{pfad}"), True)
                    (self._textdatei_waehlen if a == "text" else self._bild_waehlen)(setzen)
                else:
                    self.aendern(lambda: inh.__setitem__(str(s), a), True)
            zeile.connect("notify::selected", gewaehlt)
            gr.add(zeile)

    def _textdatei_waehlen(self, dann):
        f = Gtk.FileFilter(); f.set_name(_("Textdateien")); f.add_mime_type("text/plain"); f.add_pattern("*.txt")
        filter_ = Gio.ListStore.new(Gtk.FileFilter); filter_.append(f)

        def fertig(d, res):
            try:
                quelle = d.open_finish(res).get_path()
            except GLib.Error:
                self._fuellen(); return
            # a copy next to the draft, like the pictures
            ordner = os.path.join(projekt.ORDNER, "texte"); os.makedirs(ordner, exist_ok=True)
            ziel = os.path.join(ordner, f"{self.p['id']}-{os.path.basename(quelle)}")
            shutil.copyfile(quelle, ziel)
            dann(ziel)
        Gtk.FileDialog(title=_("Text wählen"), filters=filter_).open(self, None, fertig)

    def _doppelseiten_malen(self, ctx, w, h, fmt):
        """Card point 19: the booklet as one reads it – the cover alone, then spreads (2|3), (4|5) … each page 100 × 64 mm."""
        fw, fh = formate.LEPORELLO_FELD
        n = len(fmt.felder)
        seiten = {}
        for f in fmt.felder:
            a, i = fmt.seiten[f.name]
            seiten[a], seiten[i] = f.rolle, f.innen
        paare = [(None, 1)] + [(s, s + 1 if s + 1 <= 2 * n else None) for s in range(2, 2 * n + 1, 2)]
        spalten = 2
        zeilen = (len(paare) + spalten - 1) // spalten
        gw, gh = spalten * (2 * fw + 12), zeilen * (fh + 12)
        s = min((w - 40) / gw, (h - 40) / gh)
        ctx.save(); ctx.translate((w - gw * s) / 2, (h - gh * s) / 2); ctx.scale(s, s)
        for i, (links, rechts) in enumerate(paare):
            x0, y0 = (i % spalten) * (2 * fw + 12) + 6, (i // spalten) * (fh + 12) + 6
            for j, nr in enumerate((links, rechts)):
                if nr is None:
                    continue
                x = x0 + j * fw
                ctx.save(); ctx.translate(x, y0)
                ctx.set_source_rgba(0, 0, 0, 0.18); ctx.rectangle(0.6, 0.9, fw, fh); ctx.fill()
                ctx.set_source_rgba(*zeichnen.farbe(self.g["papier"])); ctx.rectangle(0, 0, fw, fh); ctx.fill()
                ctx.rectangle(0, 0, fw, fh); ctx.clip()
                r = seiten.get(nr, "leer")
                if r != "leer":
                    zeichnen._rolle(ctx, self.p, self.g, r, fw, fh)
                if nr > 1 and r != "cover":
                    zeichnen.seitenzahl(ctx, self.g, nr, fw, fh)
                ctx.restore()
        ctx.restore()

    # ---------- cassette labels (card points 15–17) ----------

    def _etikett_form(self, gr, m, fmt):
        """An own shape by measurement: size, corners, window, spool holes, an own scan beneath – and the shape library."""
        formen = drucken.bibliothek("formen.json")
        if formen:
            ids = list(formen)
            r = Adw.ComboRow(title=_("Aus der Formenbibliothek"), model=Gtk.StringList.new(["–"] + [formen[i].get("name", i) for i in ids]))
            r.set_selected(ids.index(m["bibliothek"]) + 1 if m.get("bibliothek") in ids else 0)

            def nehmen(r, *_a):
                if r.get_selected() > 0:
                    i = ids[r.get_selected() - 1]
                    self.aendern(lambda: (m.clear(), m.update(copy.deepcopy(formen[i])), m.__setitem__("bibliothek", i)), True)
            r.connect("notify::selected", nehmen)
            gr.add(r)
        std = formate.ETIKETT_STANDARD

        def spin(titel, d, schluessel, wert, lo=0.0, hi=200.0):
            r = Adw.SpinRow.new_with_range(lo, hi, 0.1); r.set_digits(1); r.set_title(titel); r.set_value(float(d.get(schluessel, wert)))
            r.connect("notify::value", lambda r, *_a: self.aendern(lambda: (d.__setitem__(schluessel, round(r.get_value(), 1)), m.pop("bibliothek", None))))
            gr.add(r)
        spin(_("Breite (mm)"), m, "breite", std["breite"], 10, 200)
        spin(_("Höhe (mm)"), m, "hoehe", std["hoehe"], 5, 200)
        spin(_("Eckradius (mm)"), m, "ecke", std["ecke"], 0, 20)
        for schluessel, titel, felder in (("fenster", _("Fenster"), (("w", _("Fenster Breite (mm)")), ("h", _("Fenster Höhe (mm)")),
                                                                   ("r", _("Fenster Eckradius (mm)")), ("y", _("Fenster ab Oberkante (mm)")))),
                                          ("loecher", _("Spulenlöcher"), (("abstand", _("Löcher Mitte–Mitte (mm)")), ("d", _("Loch-Ø (mm)")),
                                                                          ("y", _("Lochmitte ab Oberkante (mm)"))))):
            an = bool(m.get(schluessel))
            s = Adw.SwitchRow(title=titel, active=an)
            s.connect("notify::active", lambda s, *_a, k=schluessel: self.aendern(
                lambda: (m.__setitem__(k, dict(std[k]) if s.get_active() else None), m.pop("bibliothek", None)), True))
            gr.add(s)
            if an:
                for k2, t2 in felder:
                    spin(t2, m[schluessel], k2, std[schluessel][k2])
        # own scan beneath (preview only)
        sc = m.get("scan") or {}
        scan = Adw.ActionRow(title=_("Scan als Hintergrund"), subtitle=os.path.basename(sc.get("pfad") or "") or _("Keiner – Kassette auf dem Scannerglas scannen"),
                             activatable=True, subtitle_lines=0)
        scan.add_suffix(Gtk.Image.new_from_icon_name("document-open-symbolic"))
        scan.connect("activated", lambda *_a: self._bild_waehlen(lambda pfad: self.aendern(
            lambda: m.__setitem__("scan", {"pfad": pfad, "dpi": sc.get("dpi", 600), "x": 0.0, "y": 0.0, "deckkraft": 0.5}), True)))
        gr.add(scan)
        if sc.get("pfad"):
            r = Adw.SpinRow.new_with_range(72, 2400, 1); r.set_title(_("Auflösung des Scans (dpi)")); r.set_value(float(sc.get("dpi", 600)))
            r.connect("notify::value", lambda r, *_a: self.aendern(lambda: sc.__setitem__("dpi", int(r.get_value()))))
            gr.add(r)
            for k2, t2 in (("x", _("Scan verschieben x (mm)")), ("y", _("Scan verschieben y (mm)"))):
                r = Adw.SpinRow.new_with_range(-150, 150, 0.1); r.set_digits(1); r.set_title(t2); r.set_value(float(sc.get(k2, 0)))
                r.connect("notify::value", lambda r, *_a, k=k2: self.aendern(lambda: sc.__setitem__(k, round(r.get_value(), 1))))
                gr.add(r)
            r = Adw.SpinRow.new_with_range(0.1, 1, 0.05); r.set_digits(2); r.set_title(_("Deckkraft des Scans")); r.set_value(float(sc.get("deckkraft", 0.5)))
            r.connect("notify::value", lambda r, *_a: self.aendern(lambda: sc.__setitem__("deckkraft", round(r.get_value(), 2))))
            gr.add(r)
            weg = Adw.ButtonRow(title=_("Scan entfernen"))
            weg.connect("activated", lambda *_a: self.aendern(lambda: m.pop("scan", None), True))
            gr.add(weg)
        sichern = Adw.ButtonRow(title=_("In die Formenbibliothek sichern …"))
        sichern.connect("activated", lambda *_a: self._bibliothek_sichern("formen.json", m, _("Form sichern"),
                                                                         _("Name, z. B. TDK SA-90, und woher die Maße stammen."), True))
        gr.add(sichern)

    def _bibliothek_sichern(self, datei, eintrag, titel, text, mit_quelle):
        d = Adw.AlertDialog(heading=titel, body=text)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        name = Gtk.Entry(placeholder_text=_("Name"), text=eintrag.get("name") or "")
        quelle = Gtk.Entry(placeholder_text=_("Quelle der Maße"), text=eintrag.get("quelle") or "")
        box.append(name)
        if mit_quelle:
            box.append(quelle)
        d.set_extra_child(box)
        d.add_response("nein", _("Abbrechen")); d.add_response("ja", _("Sichern"))
        d.set_response_appearance("ja", Adw.ResponseAppearance.SUGGESTED)

        def antwort(_d, r):
            if r != "ja" or not name.get_text().strip():
                return
            neu = {k: v for k, v in eintrag.items() if k != "bibliothek"}
            if mit_quelle:
                neu["quelle"] = quelle.get_text().strip() or _("eigene Maße")
            i = drucken.bibliothek_merken(datei, name.get_text().strip(), neu)
            if datei == "formen.json":
                self.aendern(lambda: eintrag.update({"name": name.get_text().strip(), "quelle": neu.get("quelle"), "bibliothek": i}), True)
            elif datei == "vorlagen.json":
                GLib.idle_add(lambda: (self._fuellen(), False)[-1])
            else:
                self.etikett_druck_wahl["bogen"] = i
                GLib.idle_add(lambda: (self._fuellen(), False)[-1])
            self._toast(_("Gesichert."))
        d.connect("response", antwort)
        d.present(self)

    def _etikett_druck(self, fmt):
        """Normal paper with cutting lines, or an A4 label sheet (own grid, saved) from a free starting place."""
        w = getattr(self, "etikett_druck_wahl", None)
        if w is None:
            w = self.etikett_druck_wahl = {"bogen": "papier", "start": 1, "kopien": 1, "seiten": "AB", "umriss": False,
                                           "eigen": {"spalten": 2, "zeilen": 5, "breite": 95.0, "hoehe": 57.0, "oben": 6.0, "links": 8.0,
                                                     "abstand_x": 99.0, "abstand_y": 57.0}}
        boegen = drucken.bibliothek("boegen.json")
        ids = ["papier"] + list(boegen) + ["eigen"]
        namen = [_("Normalpapier (mit Schnittlinien)")] + [boegen[i].get("name", i) for i in boegen] + [_("Eigener Etikettenbogen")]
        gr = self._gruppe(_("Drucken"), _("Bei einem angebrochenen Bogen den ersten freien Platz wählen – gezählt zeilenweise von links oben."))
        r = Adw.ComboRow(title=_("Papier"), model=Gtk.StringList.new(namen))
        r.set_selected(ids.index(w["bogen"]) if w["bogen"] in ids else 0)
        r.connect("notify::selected", lambda r, *_a: (w.__setitem__("bogen", ids[r.get_selected()]), GLib.idle_add(lambda: (self._fuellen(), False)[-1])))
        gr.add(r)
        bogen = self._etikett_bogen()
        if w["bogen"] == "eigen":
            b = w["eigen"]
            for k, titel in (("spalten", _("Spalten")), ("zeilen", _("Zeilen")), ("breite", _("Etikett Breite (mm)")), ("hoehe", _("Etikett Höhe (mm)")),
                             ("oben", _("Rand oben (mm)")), ("links", _("Rand links (mm)")), ("abstand_x", _("Abstand Mitte–Mitte waagerecht (mm)")),
                             ("abstand_y", _("Abstand Mitte–Mitte senkrecht (mm)"))):
                ganz = k in ("spalten", "zeilen")
                s = Adw.SpinRow.new_with_range(1 if ganz else 0, 20 if ganz else 297, 1 if ganz else 0.1)
                s.set_digits(0 if ganz else 1); s.set_title(titel); s.set_value(float(b[k]))
                s.connect("notify::value", lambda s, *_a, k=k, ganz=ganz: (b.__setitem__(k, int(s.get_value()) if ganz else round(s.get_value(), 1)),
                                                                          self._bogen_pruefen()))
                gr.add(s)
            self.bogen_fehler = Adw.ActionRow(title="", css_classes=["error"], visible=False)
            gr.add(self.bogen_fehler)
            self._bogen_pruefen()
            sichern = Adw.ButtonRow(title=_("Bogen sichern …"))
            sichern.connect("activated", lambda *_a: self._bibliothek_sichern("boegen.json", dict(b), _("Bogen sichern"),
                                                                             _("Name, z. B. der Hersteller und die Artikelnummer des Bogens."), False))
            gr.add(sichern)
        elif w["bogen"] in boegen:
            weg = Adw.ButtonRow(title=_("Diesen Bogen aus der Liste entfernen"))
            weg.connect("activated", lambda *_a: (drucken.bibliothek_weg("boegen.json", w["bogen"]), w.__setitem__("bogen", "papier"),
                                                  GLib.idle_add(lambda: (self._fuellen(), False)[-1])))
            gr.add(weg)
        plaetze = len(drucken.etikett_plaetze(fmt, bogen))
        if bogen and (bogen["breite"] < fmt.breite - 0.05 or bogen["hoehe"] < fmt.hoehe - 0.05):
            gr.add(Adw.ActionRow(title=_("Die Form ist größer als ein Etikett des Bogens."), css_classes=["error"]))
        start = Adw.SpinRow.new_with_range(1, max(1, plaetze), 1); start.set_title(_("Erster freier Platz"))
        start.set_subtitle(_("{n} Plätze je Blatt", n=plaetze)); start.set_value(min(w["start"], plaetze))
        start.connect("notify::value", lambda s, *_a: w.__setitem__("start", int(s.get_value())))
        gr.add(start)
        kopien = Adw.SpinRow.new_with_range(1, 50, 1); kopien.set_title(_("Kassetten") if fmt.ab else _("Anzahl")); kopien.set_value(w["kopien"])
        kopien.connect("notify::value", lambda s, *_a: w.__setitem__("kopien", int(s.get_value())))
        gr.add(kopien)
        if fmt.ab:
            self._wahl(gr, _("Seiten"), [("AB", _("A und B")), ("A", _("Nur A")), ("B", _("Nur B"))], w, "seiten")
        if w["bogen"] != "papier":
            self._schalter(gr, _("Umriss mitdrucken (zum Nachschneiden)"), w, "umriss")

    def _bogen_pruefen(self):
        if hasattr(self, "bogen_fehler"):
            f = drucken.bogen_gueltig(self.etikett_druck_wahl["eigen"])
            self.bogen_fehler.set_visible(bool(f))
            # the four texts of drucken.bogen_gueltig, so the catalogue knows them
            texte = {"Bogen unvollständig": _("Bogen unvollständig"), "Bogen leer": _("Bogen leer"),
                     "Etiketten überlappen": _("Etiketten überlappen"), "Bogen größer als A4": _("Bogen größer als A4")}
            self.bogen_fehler.set_title(texte.get(f, f or ""))

    def _etikett_bogen(self):
        w = getattr(self, "etikett_druck_wahl", None) or {"bogen": "papier"}
        if w["bogen"] == "papier":
            return None
        if w["bogen"] == "eigen":
            return w["eigen"]
        return drucken.bibliothek("boegen.json").get(w["bogen"])

    def _etiketten_pdf(self, ziel):
        w = self.etikett_druck_wahl
        bogen = self._etikett_bogen()
        fmt = formate.format_von(self.p["teile"][self.teil]["format"])
        return drucken.etiketten_pdf(self.p, ziel, self.teil, bogen, w["start"] - 1, w["kopien"], w["seiten"] if fmt.ab else "A",
                                     None if bogen is None else w["umriss"])

    def _rohling_sichern(self, m):
        d = Adw.AlertDialog(heading=_("Eigene Rohling-Vorlage"), body=_("Name und woher die Maße stammen (z. B. „nachgemessen am Rohling, 18.11.“)."))
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        name = Gtk.Entry(placeholder_text=_("Name, z. B. Intenso Printable")); quelle = Gtk.Entry(placeholder_text=_("Quelle der Maße"))
        box.append(name); box.append(quelle); d.set_extra_child(box)
        d.add_response("nein", _("Abbrechen")); d.add_response("ja", _("Sichern"))
        d.set_response_appearance("ja", Adw.ResponseAppearance.SUGGESTED)

        def antwort(_d, r):
            if r != "ja" or not name.get_text().strip():
                return
            i = drucken.rohling_merken(name.get_text().strip(), m.get("aussen"), m.get("innen"), bool(m.get("platte")), quelle.get_text().strip())
            self.aendern(lambda: m.__setitem__("rohling", i), True)
            self._toast(_("Rohling-Vorlage gesichert."))
        d.connect("response", antwort)
        d.present(self)

    def _disc_drucken(self, papier):
        ziel = os.path.join(tempfile.gettempdir(), f"lidio-disc-{self.p['id']}.pdf")
        v = (self.disc_versatz[0].get_value(), self.disc_versatz[1].get_value())

        def los():
            try:
                drucken.disc_pdf(self.p, ziel, self.teil, papier, v)
                (drucken.drucken(ziel, drucken.drucker(), False) if papier else drucken.drucken_disc(ziel))
                self._toast(_("An den Drucker geschickt."))
            except RuntimeError as e:
                self._toast(str(e))
        if papier:
            los(); return
        d = Adw.AlertDialog(heading=_("Auf die CD drucken?"),
                            body=_("Bedruckbaren Rohling in den Disc-Halter legen und das Fach einschieben, wenn der Epson darum bittet. Vorher ein Probedruck auf Papier spart Rohlinge."))
        d.add_response("nein", _("Abbrechen")); d.add_response("ja", _("Drucken"))
        d.set_response_appearance("ja", Adw.ResponseAppearance.SUGGESTED)
        d.connect("response", lambda _d, r: los() if r == "ja" else None)
        d.present(self)

    def _teil_wechseln(self, i):
        if i != self.teil and 0 <= i < len(self.p["teile"]):
            self.teil, self.auswahl = i, None
            GLib.idle_add(lambda: (self._fuellen(), self.flaeche.queue_draw(), self._ueberlauf(), False)[-1])

    def _teil_hinzu(self):
        """A new part with the current part's design – a cassette gets a CD inlay suggested, a CD the other CD part."""
        jetzt = self.p["teile"][self.teil]["format"].get("id", "")
        vorschlag = {"cd-booklet-1": "cd-inlay", "cd-booklet-2": "cd-inlay", "cd-inlay": "cd-booklet-2"}.get(jetzt, "cd-booklet-1")
        neu = {"format": {"id": vorschlag}, "gestaltung": copy.deepcopy(self.g)}
        neu["gestaltung"]["felder"] = []
        self.aendern(lambda: self.p["teile"].append(neu))
        self._teil_wechseln(len(self.p["teile"]) - 1)

    def _teil_weg(self):
        i = self.teil
        self.teil = max(0, i - 1)
        self.aendern(lambda: self.p["teile"].pop(i), True)

    def _wahl(self, gr, titel, werte, d, schluessel):
        r = Adw.ComboRow(title=titel, model=Gtk.StringList.new([t for _w, t in werte]))
        r.set_selected(next((i for i, (w, _t) in enumerate(werte) if w == d.get(schluessel)), 0))
        r.connect("notify::selected", lambda r, *_a: self.aendern(lambda: d.__setitem__(schluessel, werte[r.get_selected()][0])))
        gr.add(r)

    def _schalter(self, gr, titel, d, schluessel):
        r = Adw.SwitchRow(title=titel, active=bool(d.get(schluessel)))
        r.connect("notify::active", lambda r, *_a: self.aendern(lambda: d.__setitem__(schluessel, r.get_active())))
        gr.add(r)

    def _farbe(self, gr, titel, d, schluessel):
        r = Adw.ActionRow(title=titel)
        b = Gtk.ColorDialogButton(dialog=Gtk.ColorDialog(with_alpha=False), rgba=_rgba(d.get(schluessel)), valign=Gtk.Align.CENTER)
        b.connect("notify::rgba", lambda b, *_a: self.aendern(lambda: d.__setitem__(schluessel, _hex(b.get_rgba()))))
        r.add_suffix(b)
        gr.add(r)

    def _ueberlauf(self):
        fmt = formate.format_von(self.p["teile"][self.teil]["format"])
        if fmt.medium == "etikett":
            if hasattr(self, "ueberlauf_zeile"):
                self.ueberlauf_zeile.set_visible(zeichnen.etikett_ueberlauf(self.p, self.teil))
            self.hinweis.set_label(_("{breite} × {hoehe} mm · gestrichelt: Umriss und Aussparungen", breite=f"{fmt.breite:.1f}", hoehe=f"{fmt.hoehe:.1f}"))
            return
        liste = next((f for f in fmt.felder if f.rolle == "liste"), None)
        if hasattr(self, "ueberlauf_zeile") and liste is None:
            self.ueberlauf_zeile.set_visible(False)
        elif hasattr(self, "ueberlauf_zeile"):
            w_, h_ = (liste.h, liste.w) if liste.drehen % 180 == 90 else (liste.w, liste.h)
            self.ueberlauf_zeile.set_visible(zeichnen.ueberlauf(self.p, self.g, w_, h_, zeichnen.sperren(fmt, self.p["teile"][self.teil], liste.name)))
        text = _("{breite} × {hoehe} mm · gestrichelt: Falz", breite=f"{fmt.breite:.1f}", hoehe=f"{fmt.hoehe:.1f}")
        # Michelle 18.11.: a free field over a hole for the case's pins loses its part when the hole is cut out
        if self._feld_ueber_loch(fmt):
            text += " · " + _("Ein Feld liegt über einem Loch der Hülle – es wird beim Ausschneiden angeschnitten.")
        self.hinweis.set_label(text)

    def _feld_ueber_loch(self, fmt):
        import cairo
        import math
        ctx = cairo.Context(cairo.ImageSurface(cairo.FORMAT_ARGB32, 2, 2))
        teil = self.p["teile"][self.teil]
        for f in self.g.get("felder", []):
            fw, fh = zeichnen.feld_rahmen(ctx, f)
            a = math.radians(f.get("drehen", 0))
            ecken = [(f.get("x", 0) + px * math.cos(a) - py * math.sin(a), f.get("y", 0) + px * math.sin(a) + py * math.cos(a))
                     for px, py in ((0, 0), (fw, 0), (0, fh), (fw, fh))]
            x0, x1 = min(e[0] for e in ecken), max(e[0] for e in ecken)
            y0, y1 = min(e[1] for e in ecken), max(e[1] for e in ecken)
            for lx, ly, d in formate.loecher(fmt, formate.huelle_von(teil)):
                ly = fmt.hoehe - ly if f.get("seite", "aussen") == "innen" else ly
                if x0 < lx + d / 2 and x1 > lx - d / 2 and y0 < ly + d / 2 and y1 > ly - d / 2:
                    return True
        return False

    # ---------- the track list ----------

    def _titelliste(self):
        """One line per title: „Titel | Interpret | 3:45“ – side A and B."""
        d = Adw.Dialog(title=_("Titelliste"), content_width=620, content_height=560)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8, margin_start=16, margin_end=16, margin_top=8, margin_bottom=16)
        box.append(Gtk.Label(label=_("Eine Zeile je Titel: Titel | Interpret | 3:45"), xalign=0, css_classes=["dim-label"]))
        felder = {}
        for s in ("A", "B"):
            box.append(Gtk.Label(label=_("Seite {seite}", seite=s), xalign=0, css_classes=["heading"]))
            tv = Gtk.TextView(monospace=False, wrap_mode=Gtk.WrapMode.NONE, top_margin=6, bottom_margin=6, left_margin=6)
            tv.get_buffer().set_text("\n".join(f"{t.get('titel', '')} | {t.get('interpret', '')} | {projekt.mmss(t.get('dauer'))}"
                                               for t in self.p["inhalt"]["seiten"].get(s, [])))
            sc = Gtk.ScrolledWindow(vexpand=True, css_classes=["card"]); sc.set_child(tv)
            box.append(sc); felder[s] = tv
        ok = Gtk.Button(label=_("Übernehmen"), css_classes=["pill", "suggested-action"], halign=Gtk.Align.CENTER)

        def lesen(*_a):
            neu = {}
            for s, tv in felder.items():
                b = tv.get_buffer()
                zeilen = b.get_text(b.get_start_iter(), b.get_end_iter(), False).splitlines()
                neu[s] = []
                for z in zeilen:
                    teile = [x.strip() for x in z.split("|")]
                    if not teile[0]:
                        continue
                    dauer = 0
                    if len(teile) > 2 and ":" in teile[2]:
                        m, _s, sek = teile[2].partition(":")
                        dauer = int(m or 0) * 60 + int(sek or 0) if (m + sek).isdigit() else 0
                    neu[s].append({"titel": teile[0], "interpret": teile[1] if len(teile) > 1 else "", "dauer": dauer})
            d.close()
            self.aendern(lambda: self.p["inhalt"]["seiten"].update(neu), True)
        ok.connect("clicked", lesen)
        box.append(ok)
        tb = Adw.ToolbarView(); tb.add_top_bar(Adw.HeaderBar()); tb.set_content(box)
        d.set_child(tb); d.present(self)

    # ---------- free fields ----------

    def _text_hinzu(self):
        fmt = formate.format_von(self.p["teile"][self.teil]["format"])
        self.aendern(lambda: self.g["felder"].append({"art": "text", "text": _("Text"), "x": fmt.breite / 2 - 8, "y": 10.0,
                                                      "groesse": 10, "drehen": 0, "seite": self.seite}))
        self.auswahl = len(self.g["felder"]) - 1
        self._feld_inspektor()

    def _bild_hinzu(self):
        def gewaehlt(pfad):
            self.aendern(lambda: self.g["felder"].append({"art": "bild", "pfad": pfad, "x": 10.0, "y": 10.0, "w": 25.0, "h": 25.0,
                                                          "drehen": 0, "seite": self.seite}))
            self.auswahl = len(self.g["felder"]) - 1
            self._feld_inspektor()
        self._bild_waehlen(gewaehlt)

    def _feld_loeschen(self):
        if self.auswahl is None:
            return
        i = self.auswahl
        self.auswahl = None
        self.aendern(lambda: self.g["felder"].pop(i))
        self._feld_inspektor()

    def _feld_inspektor(self):
        gr = getattr(self, "feld_gruppe", None)
        if gr is None:
            return
        for z in list(getattr(self, "_feld_zeilen", [])):
            gr.remove(z)
        self._feld_zeilen = []
        f = self.g["felder"][self.auswahl] if self.auswahl is not None and self.auswahl < len(self.g["felder"]) else None
        gr.set_visible(f is not None)
        if not f:
            return

        def zeile(z):
            gr.add(z); self._feld_zeilen.append(z)
        if f["art"] == "text":
            t = Adw.EntryRow(title=_("Text"), text=f.get("text", ""))
            t.connect("changed", lambda e: self.aendern(lambda: f.__setitem__("text", e.get_text())))
            zeile(t)
            gr_ = Adw.SpinRow.new_with_range(4, 72, 0.5); gr_.set_title(_("Größe (pt)")); gr_.set_value(f.get("groesse", 10))
            gr_.connect("notify::value", lambda r, *_a: self.aendern(lambda: f.__setitem__("groesse", r.get_value())))
            zeile(gr_)
            for schluessel, titel in (("fett", _("Fett")), ("kursiv", _("Kursiv"))):
                s = Adw.SwitchRow(title=titel, active=bool(f.get(schluessel)))
                s.connect("notify::active", lambda r, *_a, k=schluessel: self.aendern(lambda: f.__setitem__(k, r.get_active())))
                zeile(s)
            fa = Adw.ActionRow(title=_("Farbe"))
            b = Gtk.ColorDialogButton(dialog=Gtk.ColorDialog(with_alpha=False), rgba=_rgba(f.get("farbe") or self.g["schriftfarbe"]), valign=Gtk.Align.CENTER)
            b.connect("notify::rgba", lambda b, *_a: self.aendern(lambda: f.__setitem__("farbe", _hex(b.get_rgba()))))
            fa.add_suffix(b); zeile(fa)
        else:
            for schluessel, titel in (("w", _("Breite (mm)")), ("h", _("Höhe (mm)"))):
                s = Adw.SpinRow.new_with_range(3, 250, 0.5); s.set_title(titel); s.set_value(f.get(schluessel, 25))
                s.connect("notify::value", lambda r, *_a, k=schluessel: self.aendern(lambda: f.__setitem__(k, r.get_value())))
                zeile(s)
        drehen = Adw.ButtonRow(title=_("Um 90° drehen"))
        drehen.connect("activated", lambda *_a: self.aendern(lambda: f.__setitem__("drehen", (f.get("drehen", 0) + 90) % 360)))
        zeile(drehen)
        weg = Adw.ButtonRow(title=_("Feld löschen"), css_classes=["destructive-action"])
        weg.connect("activated", lambda *_a: self._feld_loeschen())
        zeile(weg)

    # ---------- preview: drawing and dragging ----------

    def _massstab(self, w, h):
        fmt = formate.format_von(self.p["teile"][self.teil]["format"])
        s = min((w - 60) / fmt.breite, (h - 60) / fmt.hoehe)
        return fmt, s, (w - fmt.breite * s) / 2, (h - fmt.hoehe * s) / 2

    def _malen(self, _area, ctx, w, h):
        fmt, s, x0, y0 = self._massstab(w, h)
        if fmt.seiten and getattr(self, "doppelseiten", False):
            self._doppelseiten_malen(ctx, w, h, fmt)
            return
        ctx.save()
        ctx.translate(x0, y0)
        if fmt.rund:
            import math
            ctx.set_source_rgba(0, 0, 0, 0.18); ctx.arc(fmt.breite * s / 2 + 2, fmt.hoehe * s / 2 + 3, fmt.rund[0] * s / 2, 0, 2 * math.pi); ctx.fill()
        elif fmt.medium == "etikett":
            ctx.save(); ctx.translate(2, 3); ctx.scale(s, s); zeichnen.etikett_pfad(ctx, fmt)
            ctx.set_source_rgba(0, 0, 0, 0.18); ctx.fill(); ctx.restore()
        else:
            ctx.set_source_rgba(0, 0, 0, 0.18); ctx.rectangle(2, 3, fmt.breite * s, fmt.hoehe * s); ctx.fill()
        ctx.scale(s, s)
        zeichnen.zeichne(ctx, self.p, self.teil, self.seite)
        if self.auswahl is not None and self.auswahl < len(self.g["felder"]):
            f = self.g["felder"][self.auswahl]
            fw, fh = zeichnen.feld_rahmen(ctx, f)
            import math
            ctx.save(); ctx.translate(f.get("x", 0), f.get("y", 0)); ctx.rotate(math.radians(f.get("drehen", 0)))
            ctx.set_source_rgba(0.0, 0.53, 1.0, 1); ctx.set_line_width(0.4 / s * 2); ctx.rectangle(-0.5, -0.5, fw + 1, fh + 1); ctx.stroke()
            ctx.restore()
        ctx.restore()

    def _mm(self, x, y):
        fmt, s, x0, y0 = self._massstab(self.flaeche.get_width(), self.flaeche.get_height())
        return (x - x0) / s, (y - y0) / s, fmt

    def _treffer(self, mx, my):
        import cairo
        import math
        ctx = cairo.Context(cairo.ImageSurface(cairo.FORMAT_ARGB32, 2, 2))
        for i in range(len(self.g["felder"]) - 1, -1, -1):
            f = self.g["felder"][i]
            if f.get("seite", "aussen") != self.seite:
                continue
            fw, fh = zeichnen.feld_rahmen(ctx, f)
            a = math.radians(-f.get("drehen", 0))
            dx, dy = mx - f.get("x", 0), my - f.get("y", 0)
            lx, ly = dx * math.cos(a) - dy * math.sin(a), dx * math.sin(a) + dy * math.cos(a)
            if -1 <= lx <= fw + 1 and -1 <= ly <= fh + 1:
                return i
        return None

    def _zieh_anfang(self, _g, x, y):
        mx, my, fmt = self._mm(x, y)
        if fmt.seiten and getattr(self, "doppelseiten", False):
            self._zieh = None
            return
        i = self._treffer(mx, my)
        self.auswahl = i
        self._feld_inspektor()
        if i is not None:
            f = self.g["felder"][i]
            self._zieh = ("feld", i, f.get("x", 0), f.get("y", 0), self._stand)
        else:
            cover = next((f for f in fmt.felder if f.rolle == "cover"), None)
            if self.seite == "aussen" and cover and cover.x <= mx <= cover.x + cover.w and cover.y <= my <= cover.y + cover.h \
                    and self.p["inhalt"].get("cover"):
                c = self.g["cover"]
                self._zieh = ("cover", None, c.get("x", 0), c.get("y", 0), self._stand)
            else:
                self._zieh = None
        self.flaeche.queue_draw()

    def _zieh_weiter(self, _g, dx, dy):
        if not self._zieh:
            return
        art, i, x0, y0, _stand = self._zieh
        _fmt, s, _x, _y = self._massstab(self.flaeche.get_width(), self.flaeche.get_height())
        nx, ny = x0 + dx / s, y0 + dy / s
        ziel = self.g["felder"][i] if art == "feld" else self.g["cover"]
        if art == "cover":
            # snaps into the middle (Olaf: „mit Einrasten“)
            nx = 0.0 if abs(nx) < EINRASTEN_MM else nx
            ny = 0.0 if abs(ny) < EINRASTEN_MM else ny
        ziel["x"], ziel["y"] = round(nx, 2), round(ny, 2)
        self.flaeche.queue_draw()

    def _zieh_ende(self, *_a):
        if not self._zieh:
            return
        vorher = self._zieh[4]
        self._zieh = None
        jetzt = json.dumps(self.p, sort_keys=True)
        if jetzt != vorher:
            self.zurueck.append(vorher); self.vor.clear(); self._stand = jetzt; self._knoepfe()
            if self._sichern_zeit:
                GLib.source_remove(self._sichern_zeit)
            self._sichern_zeit = GLib.timeout_add(800, self._jetzt_sichern)

    def _rad(self, ctl, _dx, dy):
        """Ctrl + wheel over the cover: zoom the picture."""
        if not (ctl.get_current_event_state() & Gdk.ModifierType.CONTROL_MASK):
            return False
        c = self.g["cover"]
        self.aendern(lambda: c.__setitem__("zoom", round(min(4.0, max(0.5, c.get("zoom", 1.0) * (0.95 if dy > 0 else 1.05))), 2)))
        return True

    # ---------- files ----------

    def _bild_waehlen(self, dann):
        f = Gtk.FileFilter(); f.set_name(_("Bilder")); f.add_mime_type("image/*")
        filter_liste = Gio.ListStore.new(Gtk.FileFilter); filter_liste.append(f)

        def fertig(d, res):
            try:
                datei = d.open_finish(res)
            except GLib.Error:
                return
            # A copy next to the draft: the project still has its picture if the original moves
            ziel_ordner = os.path.join(projekt.ORDNER, "bilder"); os.makedirs(ziel_ordner, exist_ok=True)
            ziel = os.path.join(ziel_ordner, f"{self.p['id']}-{os.path.basename(datei.get_path())}")
            shutil.copyfile(datei.get_path(), ziel)
            dann(ziel)
        Gtk.FileDialog(title=_("Bild wählen"), filters=filter_liste).open(self, None, fertig)

    def _schrift_hinzu(self):
        f = Gtk.FileFilter(); f.set_name(_("Schriften")); f.add_suffix("ttf"); f.add_suffix("otf")
        filter_liste = Gio.ListStore.new(Gtk.FileFilter); filter_liste.append(f)

        def fertig(d, res):
            try:
                datei = d.open_finish(res)
            except GLib.Error:
                return
            ziel = os.path.join(os.path.expanduser("~/.local/share/fonts"), os.path.basename(datei.get_path()))
            os.makedirs(os.path.dirname(ziel), exist_ok=True)
            shutil.copyfile(datei.get_path(), ziel)
            subprocess.run(["fc-cache", "-f", os.path.dirname(ziel)], capture_output=True, timeout=60)
            self._toast(_("Schrift hinzugefügt – sie steht jetzt in der Schriftauswahl."))
        Gtk.FileDialog(title=_("Schrift wählen"), filters=filter_liste).open(self, None, fertig)

    def _toast(self, text):
        eltern = self.get_transient_for()
        if eltern is not None and hasattr(eltern, "toast"):
            eltern.toast(text)

    def _pdf(self):
        name = (self.p["inhalt"].get("titel") or "Einleger").replace("/", "_") + ".pdf"

        def fertig(d, res):
            try:
                ziel = d.save_finish(res).get_path()
            except GLib.Error:
                return
            fmt = formate.format_von(self.p["teile"][self.teil]["format"])
            try:
                if fmt.medium == "etikett":
                    self._etiketten_pdf(ziel)
                elif fmt.rund:
                    drucken.disc_pdf(self.p, ziel, self.teil, False, (self.disc_versatz[0].get_value(), self.disc_versatz[1].get_value()))
                else:
                    drucken.pdf(self.p, ziel, self.teil, 2 if self.je_blatt.get_selected() else 1, self.beidseitig.get_active(),
                                rueck_versatz=(self.versatz[0].get_value(), self.versatz[1].get_value()))
            except RuntimeError as e:
                self._toast(str(e)); return
            self._toast(_("PDF gesichert: {name}", name=os.path.basename(ziel)))
        Gtk.FileDialog(title=_("Als PDF sichern"), initial_name=name).save(self, None, fertig)

    def _vorlage_sichern(self):
        """Card point 20: the parts with formats and design (no own pictures or texts) as a template, by name."""
        teile = copy.deepcopy(self.p["teile"])
        for t_ in teile:
            t_["gestaltung"]["felder"] = [f for f in t_["gestaltung"].get("felder", []) if f.get("art") == "text"]
        self._bibliothek_sichern("vorlagen.json", {"teile": teile}, _("Als Vorlage sichern"),
                                 _("Name der Vorlage, z. B. „U-Card + Faltbooklet“. Gesichert werden die Teile mit ihrer Gestaltung, nicht die Titel."),
                                 False)

    def _json_sichern(self):
        name = (self.p["inhalt"].get("titel") or "Einleger").replace("/", "_") + ".lidio-einleger.json"

        def fertig(d, res):
            try:
                ziel = d.save_finish(res).get_path()
            except GLib.Error:
                return
            projekt.sichern(copy.deepcopy(self.p), ziel)
            self._toast(_("Entwurf gesichert: {name}", name=os.path.basename(ziel)))
        Gtk.FileDialog(title=_("Entwurf sichern unter"), initial_name=name).save(self, None, fertig)

    def _json_oeffnen(self):
        def fertig(d, res):
            try:
                datei = d.open_finish(res).get_path()
                neu = projekt.laden(datei)
            except (GLib.Error, OSError, ValueError) as e:
                if not isinstance(e, GLib.Error):
                    self._toast(str(e))
                return
            self.aendern(lambda: (self.p.clear(), self.p.update(neu)), True)
        Gtk.FileDialog(title=_("Entwurf öffnen")).open(self, None, fertig)

    def _kalibrieren(self):
        ziel = os.path.join(tempfile.gettempdir(), "lidio-kalibrierblatt.pdf")
        try:
            drucken.drucken(drucken.kalibrierblatt(ziel), drucken.drucker(), True)
            self._toast(_("Kalibrierblatt gedruckt – gegen das Licht halten und die Werte unter „Versatz Rückseite“ eintragen."))
        except RuntimeError as e:
            self._toast(str(e))

    def _drucken(self):
        fmt = formate.format_von(self.p["teile"][self.teil]["format"])
        if fmt.rund:
            self._disc_drucken(False); return
        if fmt.medium == "etikett":
            self._etiketten_drucken(); return
        name = drucken.drucker()
        d = Adw.AlertDialog(heading=_("Einleger drucken?"),
                            body=_("Auf „{drucker}“ in echter Größe (100 %, ohne Anpassen), A4. Beim Beidseitig-Druck wendet der Drucker an der kurzen Kante. "
                                   "Tipp: zuerst auf Normalpapier probedrucken und an die Hülle halten.", drucker=name or "–"))
        d.add_response("nein", _("Abbrechen")); d.add_response("ja", _("Drucken"))
        d.set_response_appearance("ja", Adw.ResponseAppearance.SUGGESTED)
        if not name:
            d.set_body(_("Kein Drucker gefunden.")); d.set_response_enabled("ja", False)

        def antwort(_d, r):
            if r != "ja":
                return
            ziel = os.path.join(tempfile.gettempdir(), f"lidio-einleger-{self.p['id']}.pdf")
            try:
                drucken.pdf(self.p, ziel, self.teil, 2 if self.je_blatt.get_selected() else 1, self.beidseitig.get_active(),
                            rueck_versatz=(self.versatz[0].get_value(), self.versatz[1].get_value()))
                drucken.drucken(ziel, name, self.beidseitig.get_active())
                self._toast(_("An den Drucker geschickt."))
            except RuntimeError as e:
                self._toast(str(e))
        d.connect("response", antwort)
        d.present(self)


def _etiketten_drucken_impl(self):
    name = drucken.drucker()
    bogen = self._etikett_bogen()
    d = Adw.AlertDialog(heading=_("Etiketten drucken?"),
                        body=(_("Auf „{drucker}“ in echter Größe auf Normalpapier – danach an den Schnittlinien ausschneiden.", drucker=name or "–")
                              if bogen is None else
                              _("Auf „{drucker}“ in echter Größe auf den Etikettenbogen, ab Platz {n}. Tipp: zuerst auf Normalpapier drucken und gegen den Bogen ans Licht halten.",
                                drucker=name or "–", n=self.etikett_druck_wahl["start"])))
    d.add_response("nein", _("Abbrechen")); d.add_response("ja", _("Drucken"))
    d.set_response_appearance("ja", Adw.ResponseAppearance.SUGGESTED)
    if not name:
        d.set_body(_("Kein Drucker gefunden.")); d.set_response_enabled("ja", False)

    def antwort(_d, r):
        if r != "ja":
            return
        ziel = os.path.join(tempfile.gettempdir(), f"lidio-etiketten-{self.p['id']}.pdf")
        try:
            self._etiketten_pdf(ziel)
            drucken.drucken(ziel, name, False)
            self._toast(_("An den Drucker geschickt."))
        except RuntimeError as e:
            self._toast(str(e))
    d.connect("response", antwort)
    d.present(self)


Editor._etiketten_drucken = _etiketten_drucken_impl


def oeffnen(eltern, p=None, datei=None):
    if datei:
        p = projekt.laden(datei)
    p = p or projekt.neu()
    e = Editor(eltern, p, datei)
    e.present()
    return e
