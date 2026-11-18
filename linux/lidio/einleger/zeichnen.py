"""Card 33f6d44c: draws one part of a project with Cairo, in millimetres – the same for the preview, the PDF and the print.

The context must be set up so that one unit is one millimetre and (0, 0) is the flat card's top left corner.
seite: "aussen" (what one sees when it is in the case) or "innen" (the back of the paper).
"""

import math

import cairo
import gi

gi.require_version("Pango", "1.0")
gi.require_version("PangoCairo", "1.0")
gi.require_version("GdkPixbuf", "2.0")
gi.require_version("Gdk", "4.0")
from gi.repository import GdkPixbuf, Pango, PangoCairo

from . import formate, projekt

PT = 25.4 / 72              # one typographic point in mm
_bilder = {}


def farbe(hexwert, alpha=1.0):
    h = (hexwert or "#000000").lstrip("#")
    if len(h) == 3:
        h = "".join(c * 2 for c in h)
    try:
        return int(h[0:2], 16) / 255, int(h[2:4], 16) / 255, int(h[4:6], 16) / 255, alpha
    except ValueError:
        return 0, 0, 0, alpha


def bild(pfad):
    if not pfad:
        return None
    if pfad not in _bilder:
        try:
            _bilder[pfad] = GdkPixbuf.Pixbuf.new_from_file(pfad)
        except Exception:      # noqa: BLE001 – a missing or broken picture is just not drawn
            _bilder[pfad] = None
    return _bilder[pfad]


def mittelfarbe(pfad):
    """„Papier an Cover angleichen“: the cover's average colour as #rrggbb."""
    pb = bild(pfad)
    if not pb:
        return None
    klein = pb.scale_simple(1, 1, GdkPixbuf.InterpType.BILINEAR)
    p = klein.get_pixels()
    return "#%02x%02x%02x" % (p[0], p[1], p[2])


def _layout(ctx, text, schrift, groesse_pt, fett=False, kursiv=False, breite=None, ausrichtung=Pango.Alignment.LEFT):
    lay = PangoCairo.create_layout(ctx)
    # One unit is one millimetre: hinted metrics and rounded glyph positions would snap text to whole millimetres
    pctx = lay.get_context()
    fo = cairo.FontOptions(); fo.set_hint_metrics(cairo.HINT_METRICS_OFF); fo.set_hint_style(cairo.HINT_STYLE_NONE)
    PangoCairo.context_set_font_options(pctx, fo)
    pctx.set_round_glyph_positions(False)
    lay.context_changed()
    d = Pango.FontDescription.from_string(schrift or "Sans")
    d.set_absolute_size(groesse_pt * PT * Pango.SCALE)
    if fett:
        d.set_weight(Pango.Weight.BOLD)
    if kursiv:
        d.set_style(Pango.Style.ITALIC)
    lay.set_font_description(d)
    if breite:
        lay.set_width(int(breite * Pango.SCALE))
        lay.set_wrap(Pango.WrapMode.WORD_CHAR)
    lay.set_alignment(ausrichtung)
    lay.set_text(text, -1)
    return lay


def _groesse(lay):
    _ink, log = lay.get_extents()
    return log.width / Pango.SCALE, log.height / Pango.SCALE


def _text(ctx, x, y, text, schrift, pt, rgba, **kw):
    lay = _layout(ctx, text, schrift, pt, **kw)
    ctx.set_source_rgba(*rgba)
    ctx.move_to(x, y)
    PangoCairo.show_layout(ctx, lay)
    return _groesse(lay)


def _gedreht(ctx, x, y, w, h, grad, malen):
    """Draws [malen](w, h) into the panel at (x, y, w, h), turned by 0/90/180/270 degrees around its middle – turned by a
    quarter, the panel's own width and height swap (a spine: long and thin)."""
    ctx.save()
    ctx.rectangle(x, y, w, h); ctx.clip()
    ctx.translate(x + w / 2, y + h / 2)
    ctx.rotate(math.radians(grad))
    lw, lh = (h, w) if grad % 180 == 90 else (w, h)
    ctx.translate(-lw / 2, -lh / 2)
    malen(lw, lh)
    ctx.restore()


# ---------- the panels ----------

def _cover(ctx, p, g, w, h, kassette=True):
    inhalt = p["inhalt"]
    c = g["cover"]
    pb = bild(inhalt.get("cover"))
    if pb:
        # fills the panel („cover“), then moved and zoomed by the user (mm and factor)
        s = max(w / pb.get_width(), h / pb.get_height()) * max(0.2, c.get("zoom", 1.0))
        bw, bh = pb.get_width() * s, pb.get_height() * s
        ctx.save()
        ctx.translate((w - bw) / 2 + c.get("x", 0), (h - bh) / 2 + c.get("y", 0))
        ctx.scale(s, s)
        from gi.repository import Gdk
        Gdk.cairo_set_source_pixbuf(ctx, pb, 0, 0)
        ctx.paint()
        ctx.restore()
    pos = c.get("titel", "unten")
    ueber = c.get("ueberlagerung", "verlauf")
    if pb and ueber == "verlauf" and pos != "aus":
        y0, y1 = (h, h * 0.45) if pos == "unten" else (0, h * 0.55) if pos == "oben" else (h / 2, h / 2)
        if pos == "mitte":
            ctx.set_source_rgba(0, 0, 0, 0.35); ctx.rectangle(0, h * 0.3, w, h * 0.4); ctx.fill()
        else:
            grad = cairo.LinearGradient(0, y0, 0, y1)
            grad.add_color_stop_rgba(0, 0, 0, 0, 0.65); grad.add_color_stop_rgba(1, 0, 0, 0, 0)
            ctx.set_source(grad); ctx.rectangle(0, 0, w, h); ctx.fill()
    elif pb and ueber == "vignette":
        grad = cairo.RadialGradient(w / 2, h / 2, min(w, h) * 0.35, w / 2, h / 2, max(w, h) * 0.75)
        grad.add_color_stop_rgba(0, 0, 0, 0, 0); grad.add_color_stop_rgba(1, 0, 0, 0, 0.6)
        ctx.set_source(grad); ctx.rectangle(0, 0, w, h); ctx.fill()
    hell = bool(pb) and ueber != "keine"
    rgba = (1, 1, 1, 1) if hell else farbe(g["schriftfarbe"])
    if pos != "aus":
        rand = 4.0
        titel = _layout(ctx, inhalt.get("titel") or "", g["schrift"], 16, fett=True, breite=w - 2 * rand)
        wer = _layout(ctx, inhalt.get("interpret") or "", g["schrift"], 11, breite=w - 2 * rand)
        th, ih = _groesse(titel)[1], _groesse(wer)[1]
        y = {"oben": rand, "mitte": (h - th - ih) / 2}.get(pos, h - rand - th - ih)
        ctx.set_source_rgba(*rgba); ctx.move_to(rand, y); PangoCairo.show_layout(ctx, titel)
        ctx.move_to(rand, y + th); PangoCairo.show_layout(ctx, wer)
    if kassette and c.get("stereo", True):       # Michelle 18.11.: „STEREO“ belongs on a cassette, not on a CD booklet
        lay = _layout(ctx, "STEREO" + (f"  ·  {inhalt['band']}" if inhalt.get("band") else ""), g["schrift"], 6, fett=True)
        lw, lh = _groesse(lay)
        ctx.set_source_rgba(*rgba[:3], 0.85)
        ctx.move_to(w - lw - 3, 3 if pos != "oben" else h - lh - 3); PangoCairo.show_layout(ctx, lay)


def _ruecken(ctx, p, g, w, h):
    r = g["ruecken"]
    ctx.set_source_rgba(*farbe(r.get("hintergrund", "#ffffff"))); ctx.rectangle(0, 0, w, h); ctx.fill()
    inhalt = p["inhalt"]
    text = r.get("text") or " – ".join(x for x in (inhalt.get("interpret"), inhalt.get("titel")) if x)
    pt = 9.0
    while True:
        lay = _layout(ctx, text, g["schrift"], pt, fett=True)
        lw, lh = _groesse(lay)
        if (lw <= w - 6 and lh <= h - 1.5) or pt <= 5:
            break
        pt -= 0.5
    x = {"links": 3, "rechts": w - 3 - lw}.get(r.get("position"), (w - lw) / 2)
    ctx.set_source_rgba(*farbe(r.get("farbe", "#1d1d1f"))); ctx.move_to(x, (h - lh) / 2); PangoCairo.show_layout(ctx, lay)


def titelzeilen(p, zeiten=True, tab=False):
    """[(Seite, [lines])] of the track list; with [tab] the time stands after a tab (right-aligned in columns)."""
    aus = []
    for s in ("A", "B"):
        titel = p["inhalt"]["seiten"].get(s) or []
        if not titel:
            continue
        zeilen = []
        for n, t in enumerate(titel, 1):
            z = f"{n}. {t.get('titel', '')}"
            if t.get("interpret") and t.get("interpret") != p["inhalt"].get("interpret"):
                z += f" – {t['interpret']}"
            if zeiten and t.get("dauer"):
                z += ("\t" if tab else "  ") + projekt.mmss(t["dauer"])
            zeilen.append(z)
        aus.append((s, zeilen))
    return aus


def _titelliste(ctx, p, g, w, h, rand=3.0, start_pt=8.0, min_pt=3.5):
    """The track list A/B in the panel, columns or running text – the font shrinks until it fits. True when it fit at
    [min_pt] or more (else it is drawn cut off at 3.5 pt, or – with min_pt above 3.5 – not at all)."""
    k = g["klappe"]
    seiten = titelzeilen(p, k.get("zeiten", True))
    spalten_seiten = titelzeilen(p, k.get("zeiten", True), tab=True)
    if not seiten:
        return
    rgba = farbe(g["schriftfarbe"])
    pt = start_pt
    while pt >= 3.5:
        if k.get("layout") == "fliesstext":
            text = "   ".join((f"{s}: " if len(seiten) > 1 else "") + " · ".join(z) for s, z in seiten)
            lay = _layout(ctx, text, g["schrift"], pt, breite=w - 2 * rand)
            if _groesse(lay)[1] <= h - 2 * rand:
                ctx.set_source_rgba(*rgba); ctx.move_to(rand, rand); PangoCairo.show_layout(ctx, lay)
                return True
        else:
            spalte = (w - 2 * rand - (rand if len(seiten) > 1 else 0)) / len(seiten)
            layouts = []
            for s, z in spalten_seiten:
                liste = _layout(ctx, "\n".join(z), g["schrift"], pt, breite=spalte)
                # the times right-aligned at the column's edge
                tabs = Pango.TabArray.new(1, True)
                tabs.set_tab(0, Pango.TabAlign.RIGHT, int(spalte))
                liste.set_tabs(tabs)
                # one side only (a CD): no „Seite A“ above the list
                kopf = f"Seite {s}" if len(spalten_seiten) > 1 else ""
                layouts.append((_layout(ctx, kopf, g["schrift"], pt, fett=True, breite=spalte), liste))
            # fits in height, and (above 5 pt) every title on one line – wrapped times look untidy
            # each line with a little room before its time, measured unwrapped
            ungebrochen = all(_groesse(_layout(ctx, "\n".join(x.replace("\t", "\u2003\u2003") for x in z), g["schrift"], pt))[0] <= spalte
                              for _s, z in spalten_seiten)
            if all(_groesse(a)[1] + _groesse(b)[1] <= h - 2 * rand for a, b in layouts) and (ungebrochen or pt <= 5):
                for i, (kopf, liste) in enumerate(layouts):
                    x = rand + i * (spalte + rand)
                    ctx.set_source_rgba(*rgba)
                    ctx.move_to(x, rand); PangoCairo.show_layout(ctx, kopf)
                    ctx.move_to(x, rand + _groesse(kopf)[1]); PangoCairo.show_layout(ctx, liste)
                return True
        pt -= 0.25
        if min_pt > 3.5 and pt < min_pt:
            return False                     # a trial (see _titelliste_um): nothing drawn, the caller tries another place
    # Does not fit even at 3.5 pt: shown cut off, the editor says so (ueberlauf)
    ctx.set_source_rgba(*rgba)
    lay = _layout(ctx, "  ".join(f"{s}: " + " · ".join(z) for s, z in seiten), g["schrift"], 3.5, breite=w - 2 * rand)
    ctx.move_to(rand, rand); PangoCairo.show_layout(ctx, lay)
    return False


def _streifen(h, sperren, rand=1.5):
    """Free horizontal strips (y0, y1) of a panel of height h without the blocked bands (holes plus a margin)."""
    baender = sorted((max(0.0, a - rand), min(h, b + rand)) for a, b in sperren if b > 0 and a < h)
    frei, y = [], 0.0
    for a, b in baender:
        if a > y:
            frei.append((y, a))
        y = max(y, b)
    if y < h:
        frei.append((y, h))
    return frei


def _titelliste_um(ctx, p, g, w, h, sperren, rand=3.0, start_pt=8.0):
    """Michelle 18.11.: the list must not run through the holes for the case's pins (cut out, the text would be gone).
    Into the larger free strip if it fits at 5 pt or more; else side A above, side B below; else the larger strip smaller."""
    frei = _streifen(h, sperren)
    if not sperren or not frei:
        return _titelliste(ctx, p, g, w, h, rand, start_pt)

    def versuch(y0, y1, q, min_pt):
        ctx.push_group()
        ctx.translate(0, y0)
        ok = _titelliste(ctx, q, g, w, y1 - y0, rand, start_pt, min_pt)
        muster = ctx.pop_group()
        if ok:
            ctx.set_source(muster); ctx.paint()
        return ok
    groesst = max(frei, key=lambda s: s[1] - s[0])
    if versuch(*groesst, p, 5.0):
        return True
    if len(frei) >= 2 and p["inhalt"]["seiten"].get("A") and p["inhalt"]["seiten"].get("B"):
        nur = lambda s: {**p, "inhalt": {**p["inhalt"], "seiten": {s: p["inhalt"]["seiten"][s]}}}
        oben, unten = sorted(frei, key=lambda s: s[1] - s[0], reverse=True)[:2]
        oben, unten = sorted((oben, unten))
        ctx.push_group()
        ok = all(versuch(*streifen, nur(s), 4.0) for streifen, s in ((oben, "A"), (unten, "B")))
        muster = ctx.pop_group()
        if ok:
            ctx.set_source(muster); ctx.paint()
            return True
    ctx.save(); ctx.translate(0, groesst[0])
    _titelliste(ctx, p, g, w, groesst[1] - groesst[0], rand, start_pt)
    ctx.restore()
    return False


def ueberlauf(p, g, w, h, sperren=()):
    """True when the track list does not fit the flap even at the smallest size (for a hint in the editor) – beside the
    case's notches only the larger free strip counts."""
    if sperren:
        frei = _streifen(h, sperren)
        h = max((b - a for a, b in frei), default=0)
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, 4, 4)
    ctx = cairo.Context(s)
    seiten = titelzeilen(p, g["klappe"].get("zeiten", True))
    if not seiten:
        return False
    lay = _layout(ctx, "  ".join(f"{x}: " + " · ".join(z) for x, z in seiten), g["schrift"], 3.5, breite=w - 6)
    return _groesse(lay)[1] > h - 6


def _notiz(ctx, p, g, w, h, sperren=()):
    text = p["inhalt"].get("notiz") or ""
    if text:
        frei = _streifen(h, sperren) if sperren else [(0, h)]
        y0, _y1 = max(frei, key=lambda s: s[1] - s[0]) if frei else (0, h)
        _text(ctx, 3, y0 + 3, text, g["schrift"], 8, farbe(g["schriftfarbe"]), breite=w - 6)


# ---------- free fields ----------

def feld_rahmen(ctx, f):
    """(w, h) of a free field in mm."""
    if f.get("art") == "bild":
        return f.get("w", 30), f.get("h", 30)
    lay = _layout(ctx, f.get("text", ""), f.get("schrift") or "Sans", f.get("groesse", 10), f.get("fett"), f.get("kursiv"))
    return _groesse(lay)


def _feld(ctx, f, g):
    ctx.save()
    ctx.translate(f.get("x", 0), f.get("y", 0))
    ctx.rotate(math.radians(f.get("drehen", 0)))
    if f.get("art") == "bild":
        pb = bild(f.get("pfad"))
        if pb:
            w, h = f.get("w", 30), f.get("h", 30)
            ctx.scale(w / pb.get_width(), h / pb.get_height())
            from gi.repository import Gdk
            Gdk.cairo_set_source_pixbuf(ctx, pb, 0, 0)
            ctx.paint()
    else:
        _text(ctx, 0, 0, f.get("text", ""), f.get("schrift") or g["schrift"], f.get("groesse", 10), farbe(f.get("farbe") or g["schriftfarbe"]),
              fett=f.get("fett", False), kursiv=f.get("kursiv", False))
    ctx.restore()


# ---------- the whole part ----------

def sperren(fmt, t, feld):
    """Bands (y0, y1) in the panel's own drawing coordinates that the holes for the case's pins block (J-card flap). The
    same outside (turned by 180°) and inside (mirrored by turning the sheet): the flap's edge is at the top, y = py + ph − hole."""
    if feld != "klappe" or "klappe" not in [f.name for f in fmt.felder]:
        return []
    py, ph = fmt.lage(feld)
    aus = []
    for _x, y, d in formate.loecher(fmt, formate.huelle_von(t)):
        lokal = py + ph - y
        aus.append((lokal - d / 2, lokal + d / 2))
    return aus


def text_am_bogen(ctx, text, schrift, pt, rgba, mx, my, radius, mitte_grad, oben=True, fett=False):
    """Text along a circle, centred at the angle [mitte_grad] (−90 = top). On top it reads clockwise along the outside, at
    the bottom counter-clockwise – so both read upright, like on a pressed CD."""
    zeichen = [_layout(ctx, z, schrift, pt, fett=fett) for z in text]
    breiten = [_groesse(l)[0] for l in zeichen]
    hoehe = max((_groesse(l)[1] for l in zeichen), default=0)
    gesamt = sum(breiten) / radius                                  # angle the text takes (radians)
    winkel = math.radians(mitte_grad) + (-gesamt / 2 if oben else gesamt / 2)
    ctx.save()
    ctx.set_source_rgba(*rgba)
    for lay, b in zip(zeichen, breiten):
        schritt = b / radius
        mitte = winkel + (schritt / 2 if oben else -schritt / 2)
        ctx.save()
        ctx.translate(mx + radius * math.cos(mitte), my + radius * math.sin(mitte))
        ctx.rotate(mitte + (math.pi / 2 if oben else -math.pi / 2))
        ctx.move_to(-b / 2, -hoehe if oben else 0)
        PangoCairo.show_layout(ctx, lay)
        ctx.restore()
        winkel += schritt if oben else -schritt
    ctx.restore()


def _disc(ctx, p, g, w, h, rund):
    """Card point 14: the printable ring of a disc – the cover cut round, title on the upper arc, artist on the lower,
    the track list in the middle band if wanted."""
    aussen, innen = rund
    mx, my = w / 2, h / 2
    ctx.save()
    ctx.new_path()
    ctx.arc(mx, my, aussen / 2, 0, 2 * math.pi); ctx.new_sub_path(); ctx.arc_negative(mx, my, innen / 2, 2 * math.pi, 0)
    ctx.set_fill_rule(cairo.FILL_RULE_EVEN_ODD)
    ctx.clip()
    ctx.set_source_rgba(*farbe(g["papier"])); ctx.paint()
    inhalt, c = p["inhalt"], g["cover"]
    pb = bild(inhalt.get("cover"))
    if pb:
        s = max(aussen / pb.get_width(), aussen / pb.get_height()) * max(0.2, c.get("zoom", 1.0))
        ctx.save()
        ctx.translate(mx - pb.get_width() * s / 2 + c.get("x", 0), my - pb.get_height() * s / 2 + c.get("y", 0))
        ctx.scale(s, s)
        from gi.repository import Gdk
        Gdk.cairo_set_source_pixbuf(ctx, pb, 0, 0); ctx.paint()
        ctx.restore()
        if c.get("ueberlagerung", "verlauf") != "keine":
            # a darker outer band so the arc text reads on any picture
            grad = cairo.RadialGradient(mx, my, aussen / 2 - 14, mx, my, aussen / 2)
            grad.add_color_stop_rgba(0, 0, 0, 0, 0); grad.add_color_stop_rgba(1, 0, 0, 0, 0.55)
            ctx.set_source(grad); ctx.paint()
    hell = bool(pb) and c.get("ueberlagerung", "verlauf") != "keine"
    rgba = (1, 1, 1, 1) if hell else farbe(g["schriftfarbe"])
    # the arc text follows the printable area's outer edge, and shrinks with a small label (vinyl style)
    gross = min(1.0, aussen / 118.0) ** 0.7
    r_text = aussen / 2 - 7 * gross
    if c.get("titel", "unten") != "aus":
        text_am_bogen(ctx, inhalt.get("titel") or "", g["schrift"], 13 * gross, rgba, mx, my, r_text, -90, oben=True, fett=True)
        text_am_bogen(ctx, inhalt.get("interpret") or "", g["schrift"], 10 * gross, rgba, mx, my, r_text - 1.5 * gross, 90, oben=False)
    ctx.restore()


def disc_umriss(ctx, fmt, deutlich=False):
    """The blank's outer and inner edge as thin circles – in the preview, and on the paper test print to put a disc on."""
    if not fmt.rund:
        return
    aussen, innen = fmt.rund
    ctx.save()
    ctx.set_source_rgba(0, 0, 0, 0.8 if deutlich else 0.35); ctx.set_line_width(0.2); ctx.set_dash([1.0, 0.8])
    if fmt.plattenrand:
        # vinyl style: the disc's own edge, thin
        ctx.save(); ctx.set_line_width(0.1); ctx.set_dash([0.4, 0.8])
        ctx.new_path(); ctx.arc(fmt.breite / 2, fmt.hoehe / 2, fmt.plattenrand / 2, 0, 2 * math.pi); ctx.stroke()
        ctx.restore()
    for d in (aussen, innen) + (() if fmt.plattenrand else (120.0,)):
        # a fresh path each time – else Cairo joins the last point (e.g. after text) to the arc's start (Michelle 18.11.)
        ctx.new_path(); ctx.arc(fmt.breite / 2, fmt.hoehe / 2, d / 2, 0, 2 * math.pi); ctx.stroke()
    ctx.set_dash([])
    ctx.new_path()
    ctx.move_to(fmt.breite / 2 - 3, fmt.hoehe / 2); ctx.line_to(fmt.breite / 2 + 3, fmt.hoehe / 2)
    ctx.move_to(fmt.breite / 2, fmt.hoehe / 2 - 3); ctx.line_to(fmt.breite / 2, fmt.hoehe / 2 + 3); ctx.stroke()
    ctx.restore()


def _abgerundet(ctx, x, y, w, h, r):
    r = max(0.0, min(r, w / 2, h / 2))
    ctx.new_sub_path()
    ctx.arc(x + w - r, y + r, r, -math.pi / 2, 0)
    ctx.arc(x + w - r, y + h - r, r, 0, math.pi / 2)
    ctx.arc(x + r, y + h - r, r, math.pi / 2, math.pi)
    ctx.arc(x + r, y + r, r, math.pi, 3 * math.pi / 2)
    ctx.close_path()


def etikett_pfad(ctx, fmt):
    """The label's outline with its cut-outs as holes (even-odd)."""
    ctx.new_path()
    _abgerundet(ctx, 0, 0, fmt.breite, fmt.hoehe, fmt.ecke)
    for a in fmt.aussparungen:
        if a["art"] == "loch":
            ctx.new_sub_path(); ctx.arc(a["x"], a["y"], a["d"] / 2, 0, 2 * math.pi); ctx.close_path()
        else:
            _abgerundet(ctx, a["x"], a["y"], a["w"], a["h"], a.get("r", 0))
    ctx.set_fill_rule(cairo.FILL_RULE_EVEN_ODD)


def etikett_umriss(ctx, fmt, deutlich=False):
    """Cutting line of the outline and the cut-outs – thin on paper, faint in the preview."""
    ctx.save()
    etikett_pfad(ctx, fmt)
    ctx.set_source_rgba(0, 0, 0, 0.75 if deutlich else 0.35); ctx.set_line_width(0.15 if deutlich else 0.2)
    if not deutlich:
        ctx.set_dash([1.0, 0.8])
    ctx.stroke()
    ctx.restore()


def scan_hintergrund(ctx, fmt):
    """An own scan of the cassette laid under the shape (preview only) – to bring the measured shape over the real one."""
    sc = fmt.scan or {}
    pb = bild(sc.get("pfad"))
    if not pb:
        return
    s = 25.4 / float(sc.get("dpi") or 600)
    ctx.save()
    ctx.translate(float(sc.get("x", 0)), float(sc.get("y", 0))); ctx.scale(s, s)
    from gi.repository import Gdk
    Gdk.cairo_set_source_pixbuf(ctx, pb, 0, 0); ctx.paint_with_alpha(float(sc.get("deckkraft", 0.5)))
    ctx.restore()


def _einpassen(ctx, text, schrift, pt, w, h, fett=False, min_pt=4.0):
    """A one-line layout shrunk until it fits (w, h)."""
    while True:
        lay = _layout(ctx, text, schrift, pt, fett=fett)
        lw, lh = _groesse(lay)
        if (lw <= w and lh <= h) or pt <= min_pt:
            return lay, lw, lh
        pt -= 0.25


def _etikett(ctx, p, g, fmt, seite):
    """Card points 15–17: the label of side [seite] (A/B) – side letter, title and artist, the side's track list around
    the window and the spool holes; a narrow strip gets one line."""
    inhalt = p["inhalt"]
    e = {**projekt.GESTALTUNG["etikett"], **(g.get("etikett") or {})}
    w, h = fmt.breite, fmt.hoehe
    ctx.save()
    etikett_pfad(ctx, fmt); ctx.clip()
    ctx.set_source_rgba(*farbe(g["papier"])); ctx.paint()
    pb = bild(inhalt.get("cover")) if e.get("cover") else None
    if pb:
        s = max(w / pb.get_width(), h / pb.get_height())
        ctx.save(); ctx.translate((w - pb.get_width() * s) / 2, (h - pb.get_height() * s) / 2); ctx.scale(s, s)
        from gi.repository import Gdk
        Gdk.cairo_set_source_pixbuf(ctx, pb, 0, 0); ctx.paint(); ctx.restore()
        ctx.set_source_rgba(0, 0, 0, 0.4); ctx.paint()
    rgba = (1, 1, 1, 1) if pb else farbe(g["schriftfarbe"])
    titel = inhalt.get("titel") or ""
    wer = inhalt.get("interpret") or ""
    rand = 2.0 if h < 20 else 3.0
    if h < 6:
        # the MiniDisc's spine label (3.75 mm): title – artist only, as large as it fits
        text = " – ".join(x for x in (titel, wer) if x)
        lay, lw, lh = _einpassen(ctx, text, g["schrift"], 8, w - 2 * rand, h - 0.3, fett=True, min_pt=3.0)
        ctx.set_source_rgba(*rgba); ctx.move_to(rand, (h - lh) / 2); PangoCairo.show_layout(ctx, lay)
        ctx.restore()
        return
    if not fmt.ab:
        e["buchstabe"] = False
    if h < 20:
        # the narrow strip: „A  Title – Artist“ on one line
        text = " – ".join(x for x in (titel, wer) if x)
        lay, lw, lh = _einpassen(ctx, (f"{seite}   " if e.get("buchstabe") else "") + text, g["schrift"], 10, w - 2 * rand, h - 1, fett=True)
        ctx.set_source_rgba(*rgba); ctx.move_to(rand, (h - lh) / 2); PangoCairo.show_layout(ctx, lay)
        ctx.restore()
        return
    x = rand
    if e.get("buchstabe"):
        lay, lw, lh = _einpassen(ctx, seite, g["schrift"], 22, 12, 12, fett=True)
        ctx.set_source_rgba(*rgba); ctx.move_to(x, rand - 1); PangoCairo.show_layout(ctx, lay)
        x += lw + 2.5
    # card points 15/17: tape length and date beside the title
    band = " · ".join(x for x in (inhalt.get("band"), inhalt.get("datum")) if x)
    bl = _layout(ctx, band, g["schrift"], 6, fett=True) if band else None
    # narrow labels (MiniDisc): tape and date in their own line below the artist, else beside the title
    unter = bool(bl) and _groesse(bl)[0] > (w - x - rand) * 0.3
    bw = _groesse(bl)[0] + 2 if bl and not unter else 0
    t_lay, _tw, th = _einpassen(ctx, titel, g["schrift"], 11, w - x - rand - bw, 6, fett=True)
    i_lay, _iw, ih = _einpassen(ctx, wer, g["schrift"], 8, w - x - rand - bw, 4.5)
    ctx.set_source_rgba(*rgba)
    ctx.move_to(x, rand); PangoCairo.show_layout(ctx, t_lay)
    ctx.move_to(x, rand + th); PangoCairo.show_layout(ctx, i_lay)
    if bl and unter:
        bl, _bw, bh = _einpassen(ctx, band, g["schrift"], 6, w - x - rand, 3, fett=True)
        ctx.move_to(x, rand + th + ih); PangoCairo.show_layout(ctx, bl)
        ih += bh
    elif bl:
        ctx.move_to(w - rand - _groesse(bl)[0], rand); PangoCairo.show_layout(ctx, bl)
    oben = rand + th + ih + 1.5
    titel_der_seite = inhalt["seiten"].get(seite) or []
    if not fmt.ab:
        # one side (MiniDisc): every title of the project
        titel_der_seite = (inhalt["seiten"].get("A") or []) + (inhalt["seiten"].get("B") or [])
    notiz = (inhalt.get("notiz") or "").strip() if e.get("notiz", True) else ""
    if (e.get("liste") and titel_der_seite or notiz) and h - oben > 6:
        zeiten = (g.get("klappe") or {}).get("zeiten", True)
        zeilen = []
        for n, x in enumerate(titel_der_seite, 1):
            z = f"{n}. {x.get('titel', '')}"
            if x.get("interpret") and x.get("interpret") != inhalt.get("interpret"):
                z += f" – {x['interpret']}"
            zeilen.append((z, projekt.mmss(x["dauer"]) if zeiten and x.get("dauer") else ""))
        if not e.get("liste"):
            zeilen = []
        if notiz:
            zeilen.append((notiz.replace("\n", " "), ""))
        streifen = [(a + oben, b + oben) for a, b in _streifen(h - oben - 1.5, [(a - oben, b - oben) for a, b in formate.aussparung_baender(fmt)])]
        _etikett_ergebnis["passt"] = _liste_in_streifen(ctx, zeilen, g["schrift"], rgba, w, streifen, rand)
    ctx.restore()


def _liste_in_streifen(ctx, zeilen, schrift, rgba, w, streifen, rand, start_pt=7.0, min_pt=4.0):
    """The label's track list in the free strips above and below the window/holes, in 1–3 columns, reading order strip by
    strip and column by column – the largest size at which every title fits on one line. True when everything fit."""
    streifen = [s for s in streifen if s[1] - s[0] >= 2]
    pt = start_pt
    while pt >= min_pt:
        zh = _groesse(_layout(ctx, "Ag", schrift, pt))[1]
        for spalten in (1, 2, 3):
            sw = (w - 2 * rand - (spalten - 1) * 2.5) / spalten
            platz = sum(int((b - a) // zh) for a, b in streifen) * spalten
            if platz < len(zeilen):
                continue
            if any(_groesse(_layout(ctx, z + (" " + d if d else ""), schrift, pt))[0] > sw for z, d in zeilen):
                continue
            rest = list(zeilen)
            ctx.set_source_rgba(*rgba)
            for a, b in streifen:
                reihen = int((b - a) // zh)
                for sp in range(spalten):
                    x = rand + sp * (sw + 2.5)
                    for r in range(reihen):
                        if not rest:
                            return True
                        z, d = rest.pop(0)
                        lay = _layout(ctx, z, schrift, pt)
                        ctx.move_to(x, a + r * zh); PangoCairo.show_layout(ctx, lay)
                        if d:
                            dl = _layout(ctx, d, schrift, pt)
                            ctx.move_to(x + sw - _groesse(dl)[0], a + r * zh); PangoCairo.show_layout(ctx, dl)
            return True
        pt -= 0.25
    # does not fit: as many as fit at the smallest size, the last line „…“ (the editor says so)
    zh = _groesse(_layout(ctx, "Ag", schrift, min_pt))[1]
    sw = (w - 2 * rand - 5) / 3
    rest = list(zeilen)
    ctx.set_source_rgba(*rgba)
    for a, b in streifen:
        reihen = int((b - a) // zh)
        for sp in range(3):
            for r in range(reihen):
                if not rest:
                    return False
                z, d = rest.pop(0)
                lay = _layout(ctx, z if rest else "…", schrift, min_pt, breite=sw)
                lay.set_ellipsize(Pango.EllipsizeMode.END)
                ctx.move_to(rand + sp * (sw + 2.5), a + r * zh); PangoCairo.show_layout(ctx, lay)
    return False


def etikett_ueberlauf(p, teil=0):
    """True when the longer side's list does not fit its label (for a hint in the editor)."""
    t = p["teile"][teil]
    fmt = formate.format_von(t["format"])
    if fmt.medium != "etikett":
        return False
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, 4, 4)
    ok = True
    for seite in ("A", "B"):
        if not p["inhalt"]["seiten"].get(seite):
            continue
        ctx = cairo.Context(s)
        ctx.push_group()
        _etikett_ergebnis.clear()
        _etikett(ctx, p, t["gestaltung"], fmt, seite)
        ctx.pop_group()
        ok = ok and _etikett_ergebnis.get("passt", True)
    return not ok


_etikett_ergebnis = {}


def _textdatei(pfad):
    try:
        with open(pfad, encoding="utf-8", errors="replace") as f:
            return f.read(20000)
    except (OSError, TypeError):
        return ""


def _seite_text(ctx, g, text, w, h, rand=4.0):
    """A page of own text (lyrics from an own file): the font shrinks until it fits, at least 4 pt."""
    pt = 9.0
    while True:
        lay = _layout(ctx, text, g["schrift"], pt, breite=w - 2 * rand)
        if _groesse(lay)[1] <= h - 2 * rand or pt <= 4:
            break
        pt -= 0.25
    ctx.save(); ctx.rectangle(0, 0, w, h); ctx.clip()
    ctx.set_source_rgba(*farbe(g["schriftfarbe"])); ctx.move_to(rand, rand); PangoCairo.show_layout(ctx, lay)
    ctx.restore()


def _seite_bild(ctx, pfad, w, h):
    pb = bild(pfad)
    if not pb:
        return
    s = max(w / pb.get_width(), h / pb.get_height())
    ctx.save(); ctx.rectangle(0, 0, w, h); ctx.clip()
    ctx.translate((w - pb.get_width() * s) / 2, (h - pb.get_height() * s) / 2); ctx.scale(s, s)
    from gi.repository import Gdk
    Gdk.cairo_set_source_pixbuf(ctx, pb, 0, 0); ctx.paint()
    ctx.restore()


def seitenzahl(ctx, g, n, w, h):
    lay = _layout(ctx, str(n), g["schrift"], 6)
    lw, lh = _groesse(lay)
    ctx.set_source_rgba(*farbe(g["schriftfarbe"], 0.7)); ctx.move_to((w - lw) / 2, h - lh - 1.5); PangoCairo.show_layout(ctx, lay)


def _rolle(ctx, p, g, rolle, w, h, gesperrt=(), innen=False, kassette=True):
    if rolle.startswith("text:"):
        _seite_text(ctx, g, _textdatei(rolle[5:]), w, h)
        return
    if rolle.startswith("bild:"):
        _seite_bild(ctx, rolle[5:], w, h)
        return
    if rolle == "cover":
        _cover(ctx, p, g, w, h, kassette)
    elif rolle == "ruecken":
        _ruecken(ctx, p, g, w, h)
    elif rolle == "liste":
        if innen:
            _titelliste(ctx, p, g, w, h, rand=4, start_pt=9)
        else:
            _titelliste_um(ctx, p, g, w, h, gesperrt)
    elif rolle == "notiz":
        _notiz(ctx, p, g, w, h, gesperrt)


def zeichne(ctx, p, teil=0, seite="aussen", falzlinien=True):
    t = p["teile"][teil]
    fmt = formate.format_von(t["format"])
    g = t["gestaltung"]
    w, hoehe = fmt.breite, fmt.hoehe
    ctx.save()
    if fmt.medium == "etikett":
        # labels: the preview's „Außen/Innen“ is side A/B; a label has no back
        if falzlinien and fmt.scan:
            scan_hintergrund(ctx, fmt)
        _etikett(ctx, p, g, fmt, "A" if seite == "aussen" else "B")
        for feld in g.get("felder", []):
            if feld.get("seite", "aussen") == seite:
                ctx.save(); etikett_pfad(ctx, fmt); ctx.clip(); _feld(ctx, feld, g); ctx.restore()
        if falzlinien:
            etikett_umriss(ctx, fmt)
        ctx.restore()
        return fmt
    if not fmt.rund:
        ctx.set_source_rgba(*farbe(g["papier"])); ctx.rectangle(0, 0, w, hoehe); ctx.fill()
    for f in fmt.felder:
        if seite == "innen":
            # The back of the paper after turning the sheet over (top↔bottom, or left↔right for a card lying turned)
            x, y, fw, fh = fmt.innen_rechteck(f)
            rolle, grad = f.innen, f.innen_drehen
        else:
            x, y, fw, fh = f.x, f.y, f.w, f.h
            rolle, grad = f.rolle, f.drehen
        if fmt.seiten:
            # booklet page: its number below (not on the cover)
            n = fmt.seiten[f.name][1 if seite == "innen" else 0]
            _gedreht(ctx, x, y, fw, fh, grad, lambda w_, h_, r=rolle, n=n: (
                _rolle(ctx, p, g, r, w_, h_, (), False, True) if r != "leer" else None,
                seitenzahl(ctx, g, n, w_, h_) if n > 1 and r != "cover" else None))
            continue
        if rolle == "leer":
            continue
        if rolle == "disc":
            _disc(ctx, p, g, fmt.breite, fmt.hoehe, fmt.rund)
            continue
        gesperrt = sperren(fmt, t, f.name)
        _gedreht(ctx, x, y, fw, fh, grad, lambda w_, h_, r=rolle, s=gesperrt: _rolle(ctx, p, g, r, w_, h_, s, seite == "innen",
                                                                                     fmt.medium == "kassette"))
    for feld in g.get("felder", []):
        if feld.get("seite", "aussen") == seite:
            _feld(ctx, feld, g)
    # Holes for the case's pins: a dashed cutting line (outside; inside at the mirrored place), notches at the flap's edge
    for x, y, d in formate.loecher(fmt, formate.huelle_von(t)):
        y = hoehe - y if seite == "innen" else y
        ctx.save()
        ctx.rectangle(0, 0, w, hoehe); ctx.clip()
        ctx.new_path(); ctx.set_source_rgba(1, 1, 1, 0.55 if falzlinien else 0); ctx.arc(x, y, d / 2, 0, 2 * math.pi); ctx.fill()
        ctx.set_source_rgba(0, 0, 0, 0.8); ctx.set_line_width(0.2); ctx.set_dash([0.8, 0.6])
        ctx.new_path(); ctx.arc(x, y, d / 2, 0, 2 * math.pi); ctx.stroke()
        ctx.restore()
    if falzlinien and fmt.rund:
        disc_umriss(ctx, fmt)
    schnitt_und_kleben(ctx, fmt, seite)
    if falzlinien:
        ctx.set_source_rgba(0.5, 0.5, 0.5, 0.6); ctx.set_line_width(0.2); ctx.set_dash([1.0, 1.0])
        for art, pos in fmt.falzlinien:
            if art == "h":
                y = hoehe - pos if seite == "innen" and fmt.spiegel == "y" else pos
                ctx.move_to(0, y); ctx.line_to(w, y)
            else:
                x = w - pos if seite == "innen" and fmt.spiegel == "x" else pos
                ctx.move_to(x, 0); ctx.line_to(x, hoehe)
            ctx.stroke()
        ctx.set_dash([])
    ctx.restore()
    return fmt


def schnitt_und_kleben(ctx, fmt, seite="aussen"):
    """Booklet strips: solid thin cutting lines between them, the glue tabs grey with „kleben“ (outside; inside the tabs
    stay blank – they go behind the next strip). Mirrored inside like the panels."""
    if not fmt.schnitte and not fmt.kleben and not fmt.weg:
        return
    h = fmt.hoehe
    spiegeln = (lambda y: h - y) if seite == "innen" else (lambda y: y)
    ctx.save()
    if seite == "aussen":
        for x, y, w, hh in fmt.kleben:
            ctx.set_source_rgba(0.85, 0.85, 0.85, 1); ctx.rectangle(x, y, w, hh); ctx.fill()
            lay = _layout(ctx, "kleben ↓", "Sans", 5)
            lw, lh = _groesse(lay)
            ctx.set_source_rgba(0.35, 0.35, 0.35, 1); ctx.move_to(x + (w - lw) / 2, y + (hh - lh) / 2); PangoCairo.show_layout(ctx, lay)
    for x, y, w, hh in fmt.weg:
        # waste: white again (nothing printed there), a light hatch and the scissors in the preview and print
        y = h - y - hh if seite == "innen" else y
        ctx.save(); ctx.rectangle(x, y, w, hh); ctx.clip()
        ctx.set_source_rgba(1, 1, 1, 1); ctx.paint()
        ctx.set_source_rgba(0.75, 0.75, 0.75, 1); ctx.set_line_width(0.15)
        for i in range(-int(hh), int(w) + 1, 4):
            ctx.move_to(x + i, y); ctx.line_to(x + i + hh, y + hh)
        ctx.stroke(); ctx.restore()
        ctx.set_source_rgba(0, 0, 0, 0.6); ctx.set_line_width(0.12); ctx.rectangle(x, y, w, hh); ctx.stroke()
    ctx.set_source_rgba(0, 0, 0, 0.6); ctx.set_line_width(0.12)
    for x0, y0, x1, y1 in fmt.schnitte:
        ctx.new_path(); ctx.move_to(x0, spiegeln(y0)); ctx.line_to(x1, spiegeln(y1)); ctx.stroke()
    ctx.restore()


def hat_innen(p, teil=0):
    """Does the part print anything on the back? (Michelle 18.11.: the inlay's back is empty – then one side only.)"""
    t = p["teile"][teil]
    fmt = formate.format_von(t["format"])
    if fmt.medium == "etikett":
        return False
    return any(f.innen != "leer" for f in fmt.felder) or any(x.get("seite") == "innen" for x in t["gestaltung"].get("felder", []))


def marken(ctx, fmt, abstand=2.0, laenge=5.0, seite="aussen"):
    """Cut marks at the corners and fold marks at the folds, outside the card (for the print). Inside the folds are mirrored
    like the panels (Michelle 18.11.: they sat 39.5 mm beside the real folds after turning over)."""
    ctx.save()
    ctx.set_source_rgba(0, 0, 0, 1); ctx.set_line_width(0.15)
    w, h = fmt.breite, fmt.hoehe
    for x in (0, w):
        for y in (0, h):
            dx = -1 if x == 0 else 1
            dy = -1 if y == 0 else 1
            ctx.move_to(x + dx * abstand, y); ctx.line_to(x + dx * (abstand + laenge), y); ctx.stroke()
            ctx.move_to(x, y + dy * abstand); ctx.line_to(x, y + dy * (abstand + laenge)); ctx.stroke()
    # cutting lines between booklet strips: a solid tick outside where they meet the card's edge
    for x0, y0, x1, y1 in fmt.schnitte:
        for x, y in ((x0, y0), (x1, y1)):
            y = h - y if seite == "innen" else y
            if abs(y) < 0.01 or abs(y - h) < 0.01:
                d = -1 if abs(y) < 0.01 else 1
                ctx.move_to(x, y + d * abstand); ctx.line_to(x, y + d * (abstand + laenge)); ctx.stroke()
            elif abs(x) < 0.01 or abs(x - w) < 0.01:
                d = -1 if abs(x) < 0.01 else 1
                ctx.move_to(x + d * abstand, y); ctx.line_to(x + d * (abstand + laenge), y); ctx.stroke()
    ctx.set_dash([0.8, 0.6])
    for art, pos in fmt.falzlinien:
        if art == "h":
            y = h - pos if seite == "innen" and fmt.spiegel == "y" else pos
            for x0, x1 in ((-abstand - laenge, -abstand), (w + abstand, w + abstand + laenge)):
                ctx.move_to(x0, y); ctx.line_to(x1, y); ctx.stroke()
        else:
            x = w - pos if seite == "innen" and fmt.spiegel == "x" else pos
            for y0, y1 in ((-abstand - laenge, -abstand), (h + abstand, h + abstand + laenge)):
                ctx.move_to(x, y0); ctx.line_to(x, y1); ctx.stroke()
    ctx.restore()
