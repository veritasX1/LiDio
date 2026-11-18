"""Card dd6a3d1c: the cassette view of a playlist – side A and B with time, bar and reserve, the turn as a line, what reaches
over a side's end in red („passt nicht mehr (1:12 zu lang)“), titles dragged between the sides, „Seiten optimal füllen“ with
a preview first, and the cassette settings (tape length, reserve, silence to the end of side A)."""

from gi.repository import Adw, Gdk, GObject, Gtk

from . import kassette as K
from .i18n import _, ngettext


def kassette_von(window, p):
    """The playlist's cassette plan: the server tag, or (servers without tags) the one kept on this computer."""
    tag = getattr(p, "kassette", None)
    if not tag and not hasattr(window.server, "set_kassette"):
        tag = window.app._setting("kassetten", {}).get(p.id)
    return K.Kassette.aus_tag(tag)


def speichern(window, p, k, dann=None):
    from .window import run
    tag = k.tag() if k else None

    def arbeit():
        if hasattr(window.server, "set_kassette"):
            window.server.set_kassette(p.id, tag)
        else:
            d = dict(window.app._setting("kassetten", {}))
            if tag:
                d[p.id] = tag
            else:
                d.pop(p.id, None)
            window.app._set("kassetten", d)
        p.kassette = tag
    run(arbeit, lambda _r: dann() if dann else None, window.toast)


def einrichten(window, p, tracks, neu_laden):
    """„Als Kassette planen …“ / „Kassette …“: tape length (C-15 … C-120 or own minutes), reserve per side, silence."""
    k = kassette_von(window, p) or K.Kassette()
    d = Adw.Dialog(title=_("Kassette"), content_width=400)
    seite = Adw.PreferencesPage()
    g = Adw.PreferencesGroup(description=_("LiDio zeigt Seite A und B mit Restzeit und schlägt vor, wie die Titel am besten aufs Band passen."))
    namen = [f"C-{m}" for m in K.BAENDER] + [_("Eigene Länge")]
    band = Adw.ComboRow(title=_("Bandlänge"), model=Gtk.StringList.new(namen))
    eigen = Adw.SpinRow.new_with_range(5, 240, 1)
    eigen.set_title(_("Minuten (beide Seiten)")); eigen.set_value(k.minuten)
    band.set_selected(K.BAENDER.index(int(k.minuten)) if float(k.minuten).is_integer() and int(k.minuten) in K.BAENDER else len(K.BAENDER))
    eigen.set_visible(band.get_selected() == len(K.BAENDER))
    band.connect("notify::selected", lambda *_a: eigen.set_visible(band.get_selected() == len(K.BAENDER)))
    reserve = Adw.SpinRow.new_with_range(0, 180, 5)
    reserve.set_title(_("Reserve je Seite (Sekunden)")); reserve.set_subtitle(_("Für Vorlauf und Toleranz – echte Bänder sind oft etwas länger"))
    reserve.set_value(k.reserve_s)
    # Michelle 18.11. (Olaf's Sony CMT-CP33MD, „CD-TAPE“ synchronous with auto-reverse): how the CD becomes the tape
    stille = Adw.ComboRow(title=_("Wie überspielst du?"), model=Gtk.StringList.new(
        [_("Synchron mit Auto-Reverse"), _("Von Hand umdrehen"), _("Keine Stille")]))
    stille.set_selected({K.SYNCHRON: 0, K.VON_HAND: 1, K.KEINE: 2}[k.stille])
    stille.set_subtitle(_("Synchron: Stille in kurzen Spuren bis zum Ende von Seite A – das Deck dreht um und Seite B beginnt am Bandanfang. "
                          "Von Hand: eine Stille-Spur, damit du Zeit zum Umdrehen hast."))
    for r in (band, eigen, reserve, stille):
        g.add(r)
    seite.add(g)
    g2 = Adw.PreferencesGroup()
    knoepfe = Gtk.Box(spacing=12, halign=Gtk.Align.CENTER, margin_top=12)
    if getattr(p, "kassette", None) or kassette_von(window, p):
        weg = Gtk.Button(label=_("Keine Kassette mehr"), css_classes=["pill", "destructive-action"])
        weg.connect("clicked", lambda *_a: (d.close(), speichern(window, p, None, neu_laden)))
        knoepfe.append(weg)
    ok = Gtk.Button(label=_("Sichern"), css_classes=["pill", "suggested-action"])

    def sichern(*_a):
        minuten = K.BAENDER[band.get_selected()] if band.get_selected() < len(K.BAENDER) else eigen.get_value()
        neu = K.Kassette(minuten, int(reserve.get_value()), k.b_ab, (K.SYNCHRON, K.VON_HAND, K.KEINE)[stille.get_selected()])
        d.close()
        speichern(window, p, neu, neu_laden)
    ok.connect("clicked", sichern)
    knoepfe.append(ok)
    g2.add(knoepfe)
    seite.add(g2)
    tb = Adw.ToolbarView(); tb.add_top_bar(Adw.HeaderBar()); tb.set_content(seite)
    d.set_child(tb)
    d.present(window)


def _pause(window):
    return window.app._setting("brennen-pause", K.PAUSE_S)


def ansicht(window, p, tracks, k, neu_laden):
    """The two sides as Music-like sections. Returns a Gtk.Box."""
    pause_s = _pause(window)
    box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6, margin_start=28, margin_end=28)
    # Michelle 18.11.: one row of label + three buttons forced ~920 px – the line wraps, the buttons flow into a second row
    werkzeug = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6, margin_bottom=6)
    info = Gtk.Label(xalign=0, hexpand=True, wrap=True, wrap_mode=2, css_classes=["dim"])
    gesamt = sum(t.duration or 0 for t in tracks)
    info.set_label(_("{band} · je Seite {seite} · Reserve {reserve} · Pause {pause} s", band=k.name, seite=K.mmss(k.seite_s),
                     reserve=K.mmss(k.reserve_s), pause=pause_s) + " · " + _("Musik {dauer}", dauer=K.mmss(gesamt)))
    werkzeug.append(info)
    knoepfe = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, column_spacing=8, row_spacing=6, homogeneous=False,
                          max_children_per_line=3, halign=Gtk.Align.START)
    fuellen = Gtk.Button(label=_("Seiten optimal füllen …"), css_classes=["pill"])
    fuellen.connect("clicked", lambda *_a: optimal_dialog(window, p, tracks, k, neu_laden))
    knoepfe.append(fuellen)
    einleger = Gtk.Button(label=_("Einleger gestalten …"), css_classes=["pill"])
    einleger.connect("clicked", lambda *_a: window.einleger_aus_playlist(p, tracks))
    knoepfe.append(einleger)
    einst = Gtk.Button(icon_name="emblem-system-symbolic", css_classes=["flat"], tooltip_text=_("Kassette …"))
    einst.connect("clicked", lambda *_a: einrichten(window, p, tracks, neu_laden))
    knoepfe.append(einst)
    for kind in (fuellen, einleger, einst):
        kind.get_parent().set_focusable(False); kind.get_parent().set_halign(Gtk.Align.START)
    werkzeug.append(knoepfe)
    box.append(werkzeug)

    for s in K.seiten(tracks, k, pause_s):
        box.append(_kopf(window, p, tracks, k, s, neu_laden))
        lst = Gtk.ListBox(css_classes=["tracklist", "boxed-list"], selection_mode=Gtk.SelectionMode.NONE)
        if not s.titel:
            leer = Gtk.ListBoxRow(activatable=False)
            leer.set_child(Gtk.Label(label=_("Noch leer – Titel hierher ziehen"), css_classes=["dim"], margin_top=12, margin_bottom=12))
            _ziel(window, p, tracks, k, leer, s.name, None, neu_laden)
            lst.append(leer)
        grenze_gesetzt = False
        for n, (i, t) in enumerate(s.titel):
            if i in s.ueber and not grenze_gesetzt:
                # The side's end as a line in the list: below it nothing fits any more
                g = Gtk.ListBoxRow(activatable=False, selectable=False)
                gb = Gtk.Box(spacing=8, margin_top=4, margin_bottom=4)
                gb.append(Gtk.Separator(hexpand=True, valign=Gtk.Align.CENTER, css_classes=["kassette-grenze"]))
                gb.append(Gtk.Label(label=_("Ende Seite {seite}", seite=s.name), css_classes=["red-text", "caption"]))
                gb.append(Gtk.Separator(hexpand=True, valign=Gtk.Align.CENTER, css_classes=["kassette-grenze"]))
                g.set_child(gb); lst.append(g)
                grenze_gesetzt = True
            lst.append(_zeile(window, p, tracks, k, s, n, i, t, neu_laden))
        box.append(lst)
    return box


def _kopf(window, p, tracks, k, s, neu_laden):
    kopf = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4, margin_top=14)
    # the time left wraps under the side's name when the window is narrow (or the text large)
    zeile = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, column_spacing=8, row_spacing=2, homogeneous=False, max_children_per_line=2)
    zeile.append(Gtk.Label(label=_("Seite {seite}", seite=s.name), xalign=0, css_classes=["section-title"]))
    text = _("{belegt} von {max}", belegt=K.mmss(s.belegt_s), max=K.mmss(s.kapazitaet_s))
    text += " · " + (_("noch {frei}", frei=K.mmss(s.frei_s)) if not s.ueber else
                     ngettext("{n} Titel passt nicht mehr", "{n} Titel passen nicht mehr", len(s.ueber)))
    rest = Gtk.Label(label=text, xalign=1, hexpand=True, wrap=True, wrap_mode=2, css_classes=["dim"] if not s.ueber else ["red-text"])
    zeile.append(rest)
    kopf.append(zeile)
    balken = Gtk.LevelBar(min_value=0, max_value=max(1, s.kapazitaet_s), value=min(s.kapazitaet_s, s.belegt_s))
    balken.remove_offset_value("low"); balken.remove_offset_value("high"); balken.remove_offset_value("full")
    kopf.append(balken)
    _ziel(window, p, tracks, k, kopf, s.name, None, neu_laden)
    return kopf


def _zeile(window, p, tracks, k, s, n, i, t, neu_laden):
    row = Gtk.ListBoxRow()
    b = Gtk.Box(spacing=12, margin_top=6, margin_bottom=6, margin_start=6, margin_end=6)
    nummer = Gtk.Label(label=f"{s.name}{n + 1}", width_chars=4, xalign=0, css_classes=["dim", "numeric"])
    b.append(nummer)
    texte = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True)
    titel = Gtk.Label(label=t.title, xalign=0, ellipsize=3)
    texte.append(titel)
    unter = Gtk.Label(label=t.artist or "", xalign=0, ellipsize=3, css_classes=["dim", "caption"])
    texte.append(unter)
    if i in s.ueber:
        # Olaf: „damit ich sehe, was auf die jeweilige Seite passt“ – the title over the end, and by how much
        titel.add_css_class("red-text")
        unter.set_label(_("passt nicht mehr ({zeit} zu lang)", zeit=K.mmss(s.ueber[i])))
        unter.set_ellipsize(0); unter.set_wrap(True)
        unter.remove_css_class("dim"); unter.add_css_class("red-text")
    b.append(texte)
    b.append(Gtk.Label(label=K.mmss(t.duration or 0), css_classes=["dim", "numeric"]))
    row.set_child(b)
    # Drag between (and within) the sides
    if hasattr(window.server, "move_in_playlist") and getattr(t, "entry_id", None):
        drag = Gtk.DragSource(actions=Gdk.DragAction.MOVE)
        drag.connect("prepare", lambda *_a, i=i: Gdk.ContentProvider.new_for_value(str(i)))
        row.add_controller(drag)
        row.set_cursor(Gdk.Cursor.new_from_name("grab"))
    _ziel(window, p, tracks, k, row, s.name, i, neu_laden)
    return row


def _ziel(window, p, tracks, k, widget, seite, vor_index, neu_laden):
    """Drop onto a row (before it) or onto a side's head/empty row (at the side's start)."""
    drop = Gtk.DropTarget.new(GObject.TYPE_STRING, Gdk.DragAction.MOVE)
    drop.connect("drop", lambda _t, value, _x, _y: (verschieben(window, p, tracks, k, int(value), seite, vor_index, neu_laden), True)[1])
    widget.add_controller(drop)


def verschieben(window, p, tracks, k, von, seite, vor_index, neu_laden):
    """One title to another place; the turn (b_ab) follows so the title lands on the side it was dropped on."""
    from .window import run
    b = k.b_ab if 0 < k.b_ab <= len(tracks) else K._erste_teilung(tracks, k, _pause(window))
    reihe = list(range(len(tracks)))
    reihe.remove(von)
    if vor_index is None:
        ziel = (b - (1 if von < b else 0)) if seite == "B" else 0
    else:
        ziel = reihe.index(vor_index)
    reihe.insert(ziel, von)
    neu_b = b - (1 if von < b else 0)                  # without the moved title
    if seite == "A" and (ziel <= neu_b):
        neu_b += 1
    neu_k = K.Kassette(k.minuten, k.reserve_s, neu_b, k.stille)

    def arbeit():
        if ziel != von:
            window.server.move_in_playlist(p.id, tracks[von], ziel)
        if hasattr(window.server, "set_kassette"):
            window.server.set_kassette(p.id, neu_k.tag())
    run(arbeit, lambda _r: (speichern(window, p, neu_k, neu_laden) if not hasattr(window.server, "set_kassette") else neu_laden()),
        window.toast)


def optimal_dialog(window, p, tracks, k, neu_laden):
    """Card dd6a3d1c point 3: a proposal first, as a preview – „Übernehmen“ reorders the playlist on the server."""
    pause_s = _pause(window)
    d = Adw.Dialog(title=_("Seiten optimal füllen"), content_width=520, content_height=620)
    inhalt = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8, margin_start=18, margin_end=18, margin_top=12, margin_bottom=18)
    halten = Adw.SwitchRow(title=_("Reihenfolge beibehalten"), subtitle=_("Nur die beste Stelle zum Umdrehen suchen"))
    gruppe = Adw.PreferencesGroup(); gruppe.add(halten); inhalt.append(gruppe)
    vorschau = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
    scroll = Gtk.ScrolledWindow(vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER); scroll.set_child(vorschau)
    inhalt.append(scroll)
    ok = Gtk.Button(label=_("Übernehmen"), css_classes=["pill", "suggested-action"], halign=Gtk.Align.CENTER)
    inhalt.append(ok)
    plan = {}

    def rechnen(*_a):
        if halten.get_active():
            b = K.teilung_in_reihenfolge(tracks, k, pause_s)
            a, bb = list(range(b)), list(range(b, len(tracks)))
            seiten = K.seiten(tracks, K.Kassette(k.minuten, k.reserve_s, b, k.stille), pause_s)
            rest = sorted(seiten[1].ueber)
            bb = [i for i in bb if i not in rest]
        else:
            a, bb, rest = K.optimal(tracks, k, pause_s)
        plan.update(a=a, b=bb, rest=rest)
        while (c := vorschau.get_first_child()) is not None:
            vorschau.remove(c)
        for name, teil in (("A", a), ("B", bb)):
            dauer = sum(tracks[i].duration or 0 for i in teil) + pause_s * max(0, len(teil) - 1)
            vorschau.append(Gtk.Label(label=_("Seite {seite}", seite=name) + " · " +
                                      _("{belegt} von {max} · noch {frei}", belegt=K.mmss(dauer), max=K.mmss(k.seite_s),
                                        frei=K.mmss(k.seite_s - dauer)), xalign=0, css_classes=["heading"], margin_top=8))
            for n, i in enumerate(teil):
                vorschau.append(Gtk.Label(label=f"{name}{n + 1}  {tracks[i].title} – {tracks[i].artist}  ({K.mmss(tracks[i].duration or 0)})",
                                          xalign=0, ellipsize=3))
        if rest:
            vorschau.append(Gtk.Label(label=ngettext("Passt nicht aufs Band ({n} Titel) – kommt ans Ende:",
                                                     "Passen nicht aufs Band ({n} Titel) – kommen ans Ende:", len(rest)),
                                      xalign=0, css_classes=["red-text"], margin_top=8))
            for i in rest:
                vorschau.append(Gtk.Label(label=f"{tracks[i].title} – {tracks[i].artist}", xalign=0, ellipsize=3, css_classes=["dim"]))
    halten.connect("notify::active", rechnen)
    rechnen()

    def uebernehmen(*_a):
        from .window import run
        reihe = plan["a"] + plan["b"] + plan["rest"]
        neu_k = K.Kassette(k.minuten, k.reserve_s, len(plan["a"]), k.stille)
        d.close()

        def arbeit():
            if reihe != list(range(len(tracks))) and hasattr(window.server, "move_in_playlist"):
                # Moved one by one into place (each move shifts the rest): the title for place 0 first, then 1, …
                jetzt = list(range(len(tracks)))
                for ziel, i in enumerate(reihe):
                    von = jetzt.index(i)
                    if von != ziel:
                        window.server.move_in_playlist(p.id, tracks[i], ziel)
                        jetzt.insert(ziel, jetzt.pop(von))
            if hasattr(window.server, "set_kassette"):
                window.server.set_kassette(p.id, neu_k.tag())
            return neu_k
        run(arbeit, lambda nk: (speichern(window, p, nk, neu_laden) if not hasattr(window.server, "set_kassette") else neu_laden(),
                                window.toast(_("Neu verteilt"))), window.toast)
    ok.connect("clicked", uebernehmen)
    tb = Adw.ToolbarView(); tb.add_top_bar(Adw.HeaderBar()); tb.set_content(inhalt)
    d.set_child(tb)
    d.present(window)


def brenn_posten(tracks, k, pause_s):
    """What goes onto the CD(s) for this cassette: [[(track or Stille, CD-Text title)]] – one CD, or one per side when the
    tape is longer than a CD. Titles over a side's end stay off (they would not fit on the tape either)."""
    from .brennen import Stille
    a, b = K.seiten(tracks, k, pause_s)
    seite_a = [(t, f"A{n + 1} {t.title}") for n, (i, t) in enumerate(a.titel) if i not in a.ueber]
    seite_b = [(t, f"B{n + 1} {t.title}") for n, (i, t) in enumerate(b.titel) if i not in b.ueber]
    # Olaf 18.11.: „wieso gibt es bei C-90 pro seite eine CD? … der Rest von Seite B bleibt einfach unbespielt“ – one CD as long
    # as side A (with its silence) and the music of side B fit on it; the silence is shortened if only that makes it fit;
    # one CD per side only when A and B together really do not fit.
    def laenge(posten):
        return sum(x.duration or 0 for x, _ti in posten) + pause_s * max(0, len(posten) - 1) + 2
    if not seite_b:
        return [seite_a]
    if laenge(seite_a) + pause_s + laenge(seite_b) - 2 > K.CD_MAX_S:
        return [seite_a, seite_b]
    if k.stille != K.KEINE:
        voll = int(k.minuten * 30) - a.belegt_s + K.NACHLAUF_S        # up to the side's real length and a little more
        platz = K.CD_MAX_S - (laenge(seite_a) + laenge(seite_b))
        stille = min(voll, platz)
        if k.stille == K.SYNCHRON:
            # The deck records a title cut by the side's end once more on side B – so the silence comes in short tracks
            # (4 s; longer only if the CD's 99 tracks would not do), at most a few seconds of silence at B's beginning
            frei = K.MAX_SPUREN - len(seite_a) - len(seite_b)
            if frei > 0 and stille >= 4:
                # each block is its track plus the gap before it (silence, too); a CD track lasts at least 4 s
                block = max(K.STILLE_STUECK_S, -(-stille // frei))
                audio = max(4, block - pause_s)
                n = min(frei, max(1, stille // (audio + pause_s)))
                while n > 1 and laenge(seite_a) + n * (audio + pause_s) + laenge(seite_b) > K.CD_MAX_S:
                    n -= 1
                seite_a += [(Stille(audio), _("Seite umdrehen")) for _j in range(n)]
        elif stille >= 4:
            seite_a.append((Stille(stille), _("Seite umdrehen")))
    return [seite_a + seite_b]
