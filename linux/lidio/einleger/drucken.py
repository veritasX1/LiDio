"""Card 33f6d44c point 9: PDF in true size with cut and fold marks, 1 or 2 cards per A4, both sides (turned over the short
edge), and the print on the Epson at 100 % (CUPS: print-scaling=none, two-sided-short-edge)."""

import json
import math
import os
import shutil
import subprocess

import cairo

from . import formate, zeichnen

A4 = (210.0, 297.0)
PT_JE_MM = 72 / 25.4
ABSTAND = 14.0               # between two cards on one sheet (room for the marks)


def masse_auf_blatt(fmt):
    """(width, height) the card takes on the sheet – turned by 90° when it is wider than the sheet allows (CD booklet)."""
    return (fmt.hoehe, fmt.breite) if fmt.gedreht else (fmt.breite, fmt.hoehe)


def plaetze(fmt, je_blatt):
    """Top left corners (mm) of the cards on the front of an A4 sheet."""
    bw, bh = masse_auf_blatt(fmt)
    x = (A4[0] - bw) / 2
    if je_blatt == 2 and 2 * bh + 3 * ABSTAND <= A4[1]:
        y0 = (A4[1] - 2 * bh - ABSTAND) / 2
        return [(x, y0), (x, y0 + bh + ABSTAND)]
    return [(x, (A4[1] - bh) / 2)]


def _versatz_datei():
    from . import projekt
    return os.path.join(projekt.ORDNER, "drucker.json")


def versatz(name):
    """Michelle 18.11.: the back of a two-sided print lands a little off – (dx, dy) in mm per printer, from the calibration sheet."""
    try:
        with open(_versatz_datei()) as f:
            v = json.load(f).get(name or "", {})
        return float(v.get("x", 0)), float(v.get("y", 0))
    except (OSError, ValueError):
        return 0.0, 0.0


def versatz_merken(name, x, y):
    try:
        with open(_versatz_datei()) as f:
            d = json.load(f)
    except (OSError, ValueError):
        d = {}
    d[name or ""] = {"x": round(x, 1), "y": round(y, 1)}
    os.makedirs(os.path.dirname(_versatz_datei()), exist_ok=True)
    with open(_versatz_datei(), "w") as f:
        json.dump(d, f)


def kalibrierblatt(ziel):
    """Front: a cross in the middle. Back: scales in x and y around the same place – held against the light, where the
    cross meets the scales is entered as read: the back is then moved by that much."""
    s = cairo.PDFSurface(ziel, A4[0] * PT_JE_MM, A4[1] * PT_JE_MM)
    ctx = cairo.Context(s); ctx.scale(PT_JE_MM, PT_JE_MM)
    mx, my = A4[0] / 2, A4[1] / 2
    ctx.set_line_width(0.15); ctx.set_source_rgb(0, 0, 0)
    ctx.move_to(mx - 30, my); ctx.line_to(mx + 30, my); ctx.move_to(mx, my - 30); ctx.line_to(mx, my + 30); ctx.stroke()
    ctx.select_font_face("Sans"); ctx.set_font_size(3.5)
    ctx.move_to(20, 20); ctx.show_text("LiDio – Kalibrierblatt Vorderseite: beidseitig drucken (kurze Kante), gegen das Licht halten")
    ctx.show_page()
    # back: turned over the short edge the middle stays the middle; a tick every 0.5 mm, a number every 2 mm (±10 mm)
    ctx.set_line_width(0.1)
    for i in range(-20, 21):
        d = i * 0.5
        lang = 4 if i % 4 == 0 else 2.5 if i % 2 == 0 else 1.5
        ctx.move_to(mx + d, my + 3); ctx.line_to(mx + d, my + 3 + lang); ctx.stroke()
        ctx.move_to(mx + 3, my + d); ctx.line_to(mx + 3 + lang, my + d); ctx.stroke()
        if i % 4 == 0:
            ctx.set_font_size(2.2)
            ctx.move_to(mx + d - 1.2, my + 10); ctx.show_text(f"{d:+.0f}" if d else "0")
            ctx.move_to(mx + 9, my + d + 0.8); ctx.show_text(f"{d:+.0f}" if d else "0")
    ctx.set_font_size(3.5)
    ctx.move_to(20, 20); ctx.show_text("Rückseite: Wo das Kreuz durchscheint, die Werte ablesen (x unten, y rechts) und so in LiDio eintragen.")
    ctx.show_page()
    s.finish()
    return ziel


def pdf(p, ziel, teil=0, je_blatt=1, beidseitig=True, marken=True, rueck_versatz=(0.0, 0.0)):
    """Writes the PDF; page 2 is the inside, placed so that it lands behind the outside when turned over the short edge."""
    fmt = formate.format_von(p["teile"][teil]["format"])
    beidseitig = beidseitig and zeichnen.hat_innen(p, teil)
    s = cairo.PDFSurface(ziel, A4[0] * PT_JE_MM, A4[1] * PT_JE_MM)
    s.set_metadata(cairo.PDFMetadata.TITLE, p["inhalt"].get("titel") or "Einleger")
    s.set_metadata(cairo.PDFMetadata.CREATOR, "LiDio")
    ctx = cairo.Context(s)
    ctx.scale(PT_JE_MM, PT_JE_MM)
    orte = plaetze(fmt, je_blatt)
    bw, bh = masse_auf_blatt(fmt)
    for seite in (("aussen", "innen") if beidseitig else ("aussen",)):
        for x, y in orte:
            if seite == "innen":
                y = A4[1] - y - bh                 # turned over the short edge: top ↔ bottom
                # The printer's own offset: the values read off the calibration sheet shift the back towards the cross
                x, y = x + rueck_versatz[0], y + rueck_versatz[1]
            ctx.save(); ctx.translate(x, y)
            if fmt.gedreht:
                # card (cx, cy) → sheet (bw − cy, cx): turned by 90°; the inside is mirrored left↔right (formate.spiegel), so
                # the same turn at the mirrored place lands it right behind the outside
                ctx.translate(bw, 0); ctx.rotate(math.pi / 2)
            zeichnen.zeichne(ctx, p, teil, seite, falzlinien=False)
            if marken:
                zeichnen.marken(ctx, fmt, seite=seite)
            ctx.restore()
        ctx.show_page()
    s.finish()
    return ziel


def disc_pdf(p, ziel, teil=0, papier=False, versatz=(0.0, 0.0)):
    """Card point 14: the disc print. On the tray: one 120 × 120 mm page, the disc's centre in the middle (moved by the
    tray's own offset). On paper (test print): the same in the middle of A4 with the blank's outline and a cross – put a
    blank on it, or hold the print against the light."""
    fmt = formate.format_von(p["teile"][teil]["format"])
    breite, hoehe = (A4 if papier else (fmt.breite, fmt.hoehe))
    s = cairo.PDFSurface(ziel, breite * PT_JE_MM, hoehe * PT_JE_MM)
    s.set_metadata(cairo.PDFMetadata.TITLE, p["inhalt"].get("titel") or "CD")
    ctx = cairo.Context(s); ctx.scale(PT_JE_MM, PT_JE_MM)
    ctx.translate((breite - fmt.breite) / 2 + versatz[0], (hoehe - fmt.hoehe) / 2 + versatz[1])
    zeichnen.zeichne(ctx, p, teil, "aussen", falzlinien=False)
    if papier:
        zeichnen.disc_umriss(ctx, fmt, deutlich=True)
    ctx.show_page(); s.finish()
    return ziel


def drucken_disc(pdf_pfad, name=None):
    """On the disc tray of the XP-7100 (IPP: media-source disc, media-type disc), 120 × 120 mm, nothing fitted."""
    name = name or drucker()
    if not name or not shutil.which("lp"):
        raise RuntimeError("Kein Drucker gefunden.")
    args = ["lp", "-d", name, "-o", "PageSize=120x120mm.Borderless", "-o", "InputSlot=Disc", "-o", "MediaType=Disc",
            "-o", "print-scaling=none", "-o", "fit-to-page=false", "-o", "cupsPrintQuality=High", "-o", "sides=one-sided", pdf_pfad]
    r = subprocess.run(args, capture_output=True, text=True, timeout=60)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip() or "Drucken ging nicht.")
    return r.stdout.strip()


def _rohling_datei():
    from . import projekt
    return os.path.join(projekt.ORDNER, "rohlinge.json")


def eigene_rohlinge():
    try:
        with open(_rohling_datei()) as f:
            d = json.load(f)
        return d if isinstance(d, dict) else {}
    except (OSError, ValueError):
        return {}


def rohling_merken(name, aussen, innen, platte, quelle):
    d = eigene_rohlinge()
    schluessel = "eigen-" + "".join(c for c in name.lower() if c.isalnum())[:24]
    d[schluessel] = {"name": name, "aussen": aussen, "innen": innen, "platte": platte, "quelle": quelle or "eigene Maße"}
    os.makedirs(os.path.dirname(_rohling_datei()), exist_ok=True)
    with open(_rohling_datei(), "w") as f:
        json.dump(d, f, ensure_ascii=False)
    return schluessel


# ---------- cassette labels (card points 15–17) ----------

RAND_PAPIER = 10.0           # normal paper: margin around the labels
LUECKE_PAPIER = 6.0          # and between them (room for the scissors)


def _bibliothek(name):
    from . import projekt
    return os.path.join(projekt.ORDNER, name)


def bibliothek(name):
    """An own library ({key: entry}) – formen.json (label shapes), boegen.json (label sheets)."""
    try:
        with open(_bibliothek(name)) as f:
            d = json.load(f)
        return d if isinstance(d, dict) else {}
    except (OSError, ValueError):
        return {}


def bibliothek_merken(name, titel, eintrag):
    d = bibliothek(name)
    schluessel = "".join(c for c in titel.lower() if c.isalnum())[:32] or "eintrag"
    d[schluessel] = {**eintrag, "name": titel}
    os.makedirs(os.path.dirname(_bibliothek(name)), exist_ok=True)
    with open(_bibliothek(name), "w") as f:
        json.dump(d, f, ensure_ascii=False, indent=1)
    return schluessel


def bibliothek_weg(name, schluessel):
    d = bibliothek(name)
    if d.pop(schluessel, None) is not None:
        with open(_bibliothek(name), "w") as f:
            json.dump(d, f, ensure_ascii=False, indent=1)


BOGEN_FELDER = ("spalten", "zeilen", "breite", "hoehe", "oben", "links", "abstand_x", "abstand_y")


def bogen_gueltig(b):
    """None when the sheet fits A4, else what is wrong (German, for the inspector)."""
    try:
        sp, ze = int(b["spalten"]), int(b["zeilen"])
        rechts = b["links"] + (sp - 1) * b["abstand_x"] + b["breite"]
        unten = b["oben"] + (ze - 1) * b["abstand_y"] + b["hoehe"]
    except (KeyError, TypeError, ValueError):
        return "Bogen unvollständig"
    if sp < 1 or ze < 1 or b["breite"] <= 0 or b["hoehe"] <= 0:
        return "Bogen leer"
    if b["abstand_x"] < b["breite"] - 0.01 and sp > 1 or b["abstand_y"] < b["hoehe"] - 0.01 and ze > 1:
        return "Etiketten überlappen"
    if rechts > A4[0] + 0.01 or unten > A4[1] + 0.01:
        return "Bogen größer als A4"
    return None


def etikett_plaetze(fmt, bogen=None):
    """Top left corners (mm) of every place on one A4 sheet: on a label sheet the shape centred in each cell, on normal
    paper as many as fit with room for cutting."""
    if bogen:
        dx, dy = (bogen["breite"] - fmt.breite) / 2, (bogen["hoehe"] - fmt.hoehe) / 2
        return [(bogen["links"] + s * bogen["abstand_x"] + dx, bogen["oben"] + z * bogen["abstand_y"] + dy)
                for z in range(int(bogen["zeilen"])) for s in range(int(bogen["spalten"]))]
    sp = max(1, int((A4[0] - 2 * RAND_PAPIER + LUECKE_PAPIER) // (fmt.breite + LUECKE_PAPIER)))
    ze = max(1, int((A4[1] - 2 * RAND_PAPIER + LUECKE_PAPIER) // (fmt.hoehe + LUECKE_PAPIER)))
    x0 = (A4[0] - sp * fmt.breite - (sp - 1) * LUECKE_PAPIER) / 2
    y0 = (A4[1] - ze * fmt.hoehe - (ze - 1) * LUECKE_PAPIER) / 2
    return [(x0 + s * (fmt.breite + LUECKE_PAPIER), y0 + z * (fmt.hoehe + LUECKE_PAPIER)) for z in range(ze) for s in range(sp)]


def etiketten_pdf(p, ziel, teil=0, bogen=None, start=0, kopien=1, seiten="AB", umriss=None):
    """The labels A, B (per cassette, [kopien] cassettes) from place [start] on – a used label sheet goes on where it
    stopped. On normal paper with the cutting line; on a label sheet without it unless asked (the sheet is pre-cut)."""
    fmt = formate.format_von(p["teile"][teil]["format"])
    if fmt.medium != "etikett":
        raise ValueError("kein Etikett")
    if bogen and bogen_gueltig(bogen):
        raise RuntimeError(bogen_gueltig(bogen))
    umriss = (bogen is None) if umriss is None else umriss
    orte = etikett_plaetze(fmt, bogen)
    folge = [s for _k in range(max(1, kopien)) for s in seiten]
    s = cairo.PDFSurface(ziel, A4[0] * PT_JE_MM, A4[1] * PT_JE_MM)
    s.set_metadata(cairo.PDFMetadata.TITLE, (p["inhalt"].get("titel") or "Etiketten") + " – Etiketten")
    s.set_metadata(cairo.PDFMetadata.CREATOR, "LiDio")
    ctx = cairo.Context(s); ctx.scale(PT_JE_MM, PT_JE_MM)
    platz = max(0, min(int(start), len(orte) - 1))
    seiten_n = 0
    for seite in folge:
        if platz >= len(orte):
            ctx.show_page(); platz = 0
        x, y = orte[platz]
        ctx.save(); ctx.translate(x, y)
        zeichnen.zeichne(ctx, p, teil, "aussen" if seite == "A" else "innen", falzlinien=False)
        if umriss:
            zeichnen.etikett_umriss(ctx, fmt, deutlich=True)
        ctx.restore()
        platz += 1
    ctx.show_page(); seiten_n += 1
    s.finish()
    return ziel


def drucker():
    """The Epson's CUPS name (or the first printer), or None."""
    try:
        r = subprocess.run(["lpstat", "-p"], capture_output=True, text=True, timeout=10)
    except (OSError, subprocess.SubprocessError):
        return None
    namen = [z.split()[1] for z in r.stdout.splitlines() if z.startswith(("Drucker ", "printer "))]
    return next((n for n in namen if "EPSON" in n.upper() or "XP" in n.upper()), namen[0] if namen else None)


def drucken(pdf_pfad, name=None, beidseitig=True, kopien=1):
    """Prints at 100 % – no fitting to the page – both sides turned over the short edge."""
    name = name or drucker()
    if not name or not shutil.which("lp"):
        raise RuntimeError("Kein Drucker gefunden.")
    args = ["lp", "-d", name, "-n", str(kopien), "-o", "media=iso_a4_210x297mm", "-o", "print-scaling=none",
            "-o", "fit-to-page=false", "-o", "cupsPrintQuality=High",
            "-o", "sides=two-sided-short-edge" if beidseitig else "sides=one-sided", pdf_pfad]
    r = subprocess.run(args, capture_output=True, text=True, timeout=60)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip() or "Drucken ging nicht.")
    return r.stdout.strip()
