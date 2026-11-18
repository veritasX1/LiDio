"""Card 33f6d44c: the formats of inserts, as rectangles in millimetres. Each format says where its numbers come from.

A format is laid out flat as it comes off the printer. Every panel (Feld) is a rectangle with a role outside and inside
(cover, ruecken = spine text, liste = track list, notiz = note, leer) and a turn (0/90/180/270) so that it reads right once
folded (the J-card's flap folds behind the cassette and reads upside down on the flat card; the inlay's spines run upright).

Turning the sheet over: a card wider than 180 mm lies turned by 90° on portrait A4 – then its inside is mirrored left↔right
(like a book), else top↔bottom. `spiegel` says which; drucken.py places the inside accordingly.
"""

from dataclasses import dataclass, field

ZOLL = 25.4
A4_BREITE = 210.0
GEDREHT_AB = A4_BREITE - 30          # wider cards (with marks) lie turned on portrait A4


@dataclass
class Feld:
    name: str
    x: float
    y: float
    w: float
    h: float
    rolle: str = "leer"               # outside: cover | ruecken | liste | notiz | leer
    innen: str = "leer"               # inside
    drehen: int = 0                   # outside turn
    innen_drehen: int = 0

    @property
    def hoehe(self):                  # the J-card's way of speaking (panels from top to bottom)
        return self.h


@dataclass
class Format:
    id: str
    name: str
    medium: str                       # kassette | cd | minidisc
    breite: float
    hoehe: float
    felder: list = field(default_factory=list)
    falzlinien: list = field(default_factory=list)      # [("h", y) | ("v", x)]
    quelle: str = ""
    rund: tuple | None = None                           # disc print: (outer Ø, inner Ø) in mm, centred on the card
    plattenrand: float = 0.0                            # vinyl-style blank: the disc's own edge, drawn thin on the test print

    @property
    def gedreht(self):
        return self.breite > GEDREHT_AB

    @property
    def spiegel(self):
        return "x" if self.gedreht else "y"

    def feld(self, name):
        for f in self.felder:
            if f.name == name:
                return f
        raise KeyError(name)

    def lage(self, name):
        """(y, h) of a panel – for the J-card, whose panels lie one above the other."""
        f = self.feld(name)
        return f.y, f.h

    def falze(self):
        """y of every horizontal fold (J-card)."""
        return [p for art, p in self.falzlinien if art == "h"]

    def innen_rechteck(self, f):
        """The panel's rectangle on the inside (mirrored by turning the sheet over)."""
        if self.spiegel == "x":
            return self.breite - f.x - f.w, f.y, f.w, f.h
        return f.x, self.hoehe - f.y - f.h, f.w, f.h


def _stapeln(teile, breite):
    """J-card: panels from top to bottom, folds between them."""
    felder, falze, y = [], [], 0.0
    for i, (name, h, rolle, innen, drehen) in enumerate(teile):
        felder.append(Feld(name, 0.0, y, breite, h, rolle, innen, drehen))
        y += h
        if i < len(teile) - 1:
            falze.append(("h", y))
    return felder, falze, y


# Source of the J-card numbers: the card itself (Olaf 18.11., the jcardmaker.com standard: flap 1.00″, spine 0.50″,
# cover 2.556″, height 4.00″). Checked against Olaf's case with the test print (Michelle 18.11.: sizes exact).
QUELLE_JCARD = "Kartenvorgabe 33f6d44c nach jcardmaker.com (Klappe 1,00″, Rücken 0,50″, Cover 2,556″, Höhe 4,00″); Probedruck an Olafs Hülle 18.11. ✔"


def _jcard_teile(cover, ruecken, klappe, einlagen):
    teile = [(f"einlage{i}", cover, "notiz", "leer", 180) for i in range(einlagen, 0, -1)]
    return teile + [("cover", cover, "cover", "liste", 0), ("ruecken", ruecken, "ruecken", "leer", 0), ("klappe", klappe, "liste", "notiz", 180)]


def jcard(klappe_zoll=1.0, einlagen=0):
    """Classic J-card (flap 1″) or short flap (0.5″); 0–2 extra panels of cover height, folded inside behind the cover."""
    felder, falze, hoehe = _stapeln(_jcard_teile(2.556 * ZOLL, 0.50 * ZOLL, klappe_zoll * ZOLL, einlagen), 4.00 * ZOLL)
    kurz = klappe_zoll < 1.0
    name = ("J-Card, kurze Klappe" if kurz else "J-Card") + (f" + {einlagen} Einlage{'n' if einlagen > 1 else ''}" if einlagen else "")
    return Format(f"jcard-{'kurz' if kurz else 'lang'}-{einlagen}", name, "kassette", 4.00 * ZOLL, hoehe, felder, falze, QUELLE_JCARD)


def eigene(breite, cover, ruecken, klappe, einlagen=0):
    felder, falze, hoehe = _stapeln(_jcard_teile(cover, ruecken, klappe, einlagen), float(breite))
    return Format("jcard-eigen", "J-Card, eigene Maße", "kassette", float(breite), hoehe, felder, falze, "eigene Maße")


# CD jewel case. Source: the usual jewel-case template sizes (booklet 120 × 120 mm, tray inlay 151 × 118 mm with two spines
# of 6.5 mm); to be checked against Olaf's cases with the first test print, like the J-card.
QUELLE_CD = "übliche Jewel-Case-Vorlage (Booklet 120 × 120 mm, Inlay 151 × 118 mm mit 2 × 6,5 mm Rücken); Nachmessen an Olafs Hülle beim Probedruck"
QUELLE_SLIM = "übliche Slimcase-Vorlage (Vorderseite 120 × 120 mm, kein Inlay); Nachmessen an Olafs Hülle beim Probedruck"


def cd_booklet_einzeln():
    return Format("cd-booklet-1", "CD-Booklet, ein Blatt", "cd", 120.0, 120.0,
                  [Feld("cover", 0, 0, 120, 120, "cover", "liste")], [], QUELLE_CD)


def cd_booklet_gefaltet():
    """One sheet folded in the middle: outside back (page 4) | cover (page 1); inside page 2 (track list) | page 3 (note)."""
    return Format("cd-booklet-2", "CD-Booklet, gefaltet (4 Seiten)", "cd", 240.0, 120.0,
                  [Feld("rueckseite", 0, 0, 120, 120, "leer", "notiz"), Feld("cover", 120, 0, 120, 120, "cover", "liste")],
                  [("v", 120.0)], QUELLE_CD)


def cd_inlay():
    """The tray card: spine | back with the track list | spine. The spines read upright when the case stands."""
    r = 6.5
    return Format("cd-inlay", "CD-Inlay (Rückseite)", "cd", 151.0, 118.0,
                  [Feld("ruecken_l", 0, 0, r, 118, "ruecken", "leer", 270), Feld("rueckseite", r, 0, 151 - 2 * r, 118, "liste", "leer"),
                   Feld("ruecken_r", 151 - r, 0, r, 118, "ruecken", "leer", 90)],
                  [("v", r), ("v", 151 - r)], QUELLE_CD)


def cd_slim():
    return Format("cd-slim", "CD-Slimcase (Vorderseite)", "cd", 120.0, 120.0,
                  [Feld("cover", 0, 0, 120, 120, "cover", "liste")], [], QUELLE_SLIM)


# Printable discs (card point 14): the printable ring of the usual blanks – outer 116–118 mm, inner 22 mm („hub printable“)
# or 41 mm (stacking ring left free). Printed on the XP-7100's disc tray (CUPS: InputSlot Disc, MediaType Disc, 120×120 mm).
QUELLE_DISC = "Angaben der üblichen bedruckbaren Rohlinge (bedruckbar Ø 116–118 mm außen, 15–22 bzw. 41 mm innen); am eigenen Rohling mit dem Probedruck auf Papier prüfen"
DISC_AUSSEN = [118.0, 117.0, 116.0]
DISC_INNEN = [41.0, 22.0]
# Olaf 18.11.: „mal habe ich den vollen bereich, mal so wie jetzt, mal habe ich eine cd im schallplattenstil und nur ein
# innerer bereich ist bedruckbar“ – blank templates; own ones are saved next to the drafts (rohlinge.json), with a source.
ROHLINGE = {
    "voll-15": {"name": "Vollflächig, Innen-Ø 15", "aussen": 118.0, "innen": 15.0, "platte": False, "quelle": QUELLE_DISC},
    "voll-17": {"name": "Vollflächig, Innen-Ø 17", "aussen": 118.0, "innen": 17.0, "platte": False, "quelle": QUELLE_DISC},
    "voll-22": {"name": "Vollflächig, Innen-Ø 22", "aussen": 118.0, "innen": 22.0, "platte": False, "quelle": QUELLE_DISC},
    "stapel-41": {"name": "Mit Stapelring (Innen-Ø 41)", "aussen": 118.0, "innen": 41.0, "platte": False, "quelle": QUELLE_DISC},
    "vinyl": {"name": "Schallplatten-Stil (inneres Etikett)", "aussen": 76.0, "innen": 22.0, "platte": True,
              "quelle": "vorläufig: übliches Etikettenfeld 70–80 mm; Olafs Rohlinge werden nachgemessen"},
}


def cd_aufdruck(aussen=118.0, innen=41.0, platte=False):
    return Format(f"cd-disc-{aussen:g}-{innen:g}", f"CD-Aufdruck Ø {aussen:g}/{innen:g} mm", "cd", 120.0, 120.0,
                  [Feld("disc", 0, 0, 120, 120, "disc", "leer")], [], QUELLE_DISC, (float(aussen), float(innen)),
                  120.0 if platte else 0.0)


# Cases and their holding pins. Olaf 18.11.: „keines meiner tapes hat die stifte so, dass das cover durchlöchert wird“ – the
# pins go through the FLAP: measured from the fold spine/flap into the flap, symmetric around the card's middle. With the
# long flap they cut half-round notches at its edge; the short flap ends before them (no notches needed).
# Michelle 18.11. (resolved): with the J-card folded right (flap 25.4 mm) the Gallun case needs no holes at all – Olaf's
# first notches came from folding at the then wrong inside fold marks. So no case template has holes by default; „Eigene
# Hülle“ and the blocked areas stay for the U-card (point 18), whose long back reaches the pins. Gallun's pins measured from
# Olaf's case (scan 18.11., 600 dpi): 42.6 mm centre to centre, Ø ≈ 9.7 mm.
GALLUN_STIFTE = {"abstand": 42.6, "d": 10.0, "quelle": "Scan Olafs Gallun-Hülle 18.11., 600 dpi (Mitte–Mitte 42,6 mm, Dreizack Ø ≈ 9,7 mm)"}
HUELLEN = {
    "keine": {"name": "Ohne Löcher", "abstand": 0.0, "falz": 0.0, "d": 0.0, "quelle": ""},
}


def huelle_von(t):
    """The part's case: {"id": "gallun"} or {"id": "eigen", "abstand", "falz", "d"}."""
    h = t.get("huelle") or {"id": "keine"}
    if h.get("id") == "eigen":
        return {"name": "Eigene Hülle", "abstand": float(h.get("abstand", 42.6)), "falz": float(h.get("falz", 24.0)),
                "d": float(h.get("d", 10.0)), "quelle": "eigene Maße"}
    return HUELLEN.get(h.get("id"), HUELLEN["keine"])


def loecher(fmt, huelle):
    """[(x, y, d)] of the holes on the flat card (outside), mm – only those that reach into the flap (a short flap ends
    before the pins: none). Holes reaching over the flap's edge are notches; the drawing clips them to the card."""
    if not huelle["d"] or "klappe" not in [f.name for f in fmt.felder]:
        return []
    ky, kh = fmt.lage("klappe")
    y = ky + huelle["falz"]                                       # from the fold spine/flap into the flap
    if y - huelle["d"] / 2 >= ky + kh:
        return []
    m = fmt.breite / 2
    return [(m - huelle["abstand"] / 2, y, huelle["d"]), (m + huelle["abstand"] / 2, y, huelle["d"])]


FORMATE = {f.id: f for f in (jcard(1.0, 0), jcard(0.5, 0), jcard(1.0, 1), jcard(1.0, 2), jcard(0.5, 1), jcard(0.5, 2),
                             cd_booklet_einzeln(), cd_booklet_gefaltet(), cd_inlay(), cd_slim(), cd_aufdruck())}
REIHENFOLGE = ["jcard-lang-0", "jcard-kurz-0", "jcard-lang-1", "jcard-lang-2", "jcard-kurz-1", "jcard-kurz-2", "jcard-eigen",
               "cd-booklet-1", "cd-booklet-2", "cd-inlay", "cd-slim", "cd-disc"]


def format_von(d):
    """From the project's JSON: {"id": …} or {"id": "jcard-eigen", "masse": {…}}."""
    if d.get("id") in ("cd-disc",) or str(d.get("id", "")).startswith("cd-disc-"):
        m = d.get("masse") or {}
        return cd_aufdruck(m.get("aussen", 118.0), m.get("innen", 41.0), bool(m.get("platte")))
    if d.get("id") == "jcard-eigen":
        m = d.get("masse") or {}
        return eigene(m.get("breite", 101.6), m.get("cover", 64.92), m.get("ruecken", 12.7), m.get("klappe", 25.4), m.get("einlagen", 0))
    return FORMATE.get(d.get("id"), FORMATE["jcard-lang-0"])
