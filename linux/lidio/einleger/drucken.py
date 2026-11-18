"""Card 33f6d44c point 9: PDF in true size with cut and fold marks, 1 or 2 cards per A4, both sides (turned over the short
edge), and the print on the Epson at 100 % (CUPS: print-scaling=none, two-sided-short-edge)."""

import shutil
import subprocess

import cairo

from . import formate, zeichnen

A4 = (210.0, 297.0)
PT_JE_MM = 72 / 25.4
ABSTAND = 14.0               # between two cards on one sheet (room for the marks)


def plaetze(fmt, je_blatt):
    """Top left corners (mm) of the cards on the front of an A4 sheet."""
    x = (A4[0] - fmt.breite) / 2
    if je_blatt == 2 and 2 * fmt.hoehe + 3 * ABSTAND <= A4[1]:
        y0 = (A4[1] - 2 * fmt.hoehe - ABSTAND) / 2
        return [(x, y0), (x, y0 + fmt.hoehe + ABSTAND)]
    return [(x, (A4[1] - fmt.hoehe) / 2)]


def pdf(p, ziel, teil=0, je_blatt=1, beidseitig=True, marken=True):
    """Writes the PDF; page 2 is the inside, placed so that it lands behind the outside when turned over the short edge."""
    fmt = formate.format_von(p["teile"][teil]["format"])
    s = cairo.PDFSurface(ziel, A4[0] * PT_JE_MM, A4[1] * PT_JE_MM)
    s.set_metadata(cairo.PDFMetadata.TITLE, p["inhalt"].get("titel") or "Einleger")
    s.set_metadata(cairo.PDFMetadata.CREATOR, "LiDio")
    ctx = cairo.Context(s)
    ctx.scale(PT_JE_MM, PT_JE_MM)
    orte = plaetze(fmt, je_blatt)
    for seite in (("aussen", "innen") if beidseitig else ("aussen",)):
        for x, y in orte:
            if seite == "innen":
                y = A4[1] - y - fmt.hoehe          # turned over the short edge: top ↔ bottom
            ctx.save(); ctx.translate(x, y)
            zeichnen.zeichne(ctx, p, teil, seite, falzlinien=False)
            if marken:
                zeichnen.marken(ctx, fmt)
            ctx.restore()
        ctx.show_page()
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
