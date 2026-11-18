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
    ecke: float = 0.0                                   # label: corner radius of the outline
    aussparungen: list = field(default_factory=list)    # label: [{"art": "fenster", x, y, w, h, r} | {"art": "loch", x, y, d}]
    scan: dict | None = None                            # label: own scan as background {"pfad", "dpi", "x", "y"} (preview only)
    ab: bool = True                                     # label: one per cassette side A/B (False: a MiniDisc has one side)
    lage_fest: bool = False                             # never turned on A4 (the booklet is laid out for the sheet already)
    schnitte: list = field(default_factory=list)        # cutting lines inside the card [(x0, y0, x1, y1)]
    kleben: list = field(default_factory=list)          # glue tabs [(x, y, w, h)]
    seiten: dict = field(default_factory=dict)          # booklet: panel name → (page outside, page inside)
    weg: list = field(default_factory=list)             # waste to cut away [(x, y, w, h)] (paper sleeve)

    @property
    def gedreht(self):
        return self.breite > GEDREHT_AB and not self.lage_fest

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


def ucard(einlagen=0):
    """Card point 18 (Olaf's Bocelli cassette): the flap as long as the whole back of the case – a full cover in front, the
    full track list behind, with holes for the case's pins (they stand in the half of the flap)."""
    c = 2.556 * ZOLL
    teile = _jcard_teile(c, 0.50 * ZOLL, c, einlagen)
    # the list stands outside on the long back; inside behind the cover the note (no list twice)
    teile = [(n, h, r, "notiz" if n == "cover" else "leer" if n == "klappe" else i, d) for n, h, r, i, d in teile]
    felder, falze, hoehe = _stapeln(teile, 4.00 * ZOLL)
    return Format(f"ucard-{einlagen}", "U-Card (volle Rückseite)" + (f" + {einlagen} Einlage{'n' if einlagen > 1 else ''}" if einlagen else ""),
                  "kassette", 4.00 * ZOLL, hoehe, felder, falze,
                  "J-Card-Maße wie oben, Klappe so lang wie das Cover (2,556″, wie Olafs Bocelli-Kassette); Löcher nach Olafs Gallun-Hülle")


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
# Card point 14, Michelle 18.11. (research on printable blanks, sources on the card): the printable ring per blank type.
# 41 mm had no source and is gone; 15/17 only by hand. Each template carries its source; checked on Olaf's own blanks with
# the paper test print.
PRUEFEN = "; mit Papierprobe am eigenen Rohling prüfen"
QUELLE_DISC = "Herstellerangaben bedruckbarer Rohlinge (Recherche Michelle 18.11., Quellen auf der Karte)" + PRUEFEN
ROHLINGE = {
    "voll-23-118": {"name": "Vollflächig 23/118", "aussen": 118.0, "innen": 23.0, "platte": False,
                    "quelle": "Verbatim 95252, Microboards Hub Printable" + PRUEFEN},
    "voll-22-116": {"name": "Vollflächig 22/116", "aussen": 116.0, "innen": 22.0, "platte": False, "quelle": "Watershield" + PRUEFEN},
    "ring-45-116": {"name": "Mit Ring 45/116", "aussen": 116.0, "innen": 45.0, "platte": False,
                    "quelle": "Epson-Empfehlung PP-1002, Sonopress" + PRUEFEN},
    "ring-36-116": {"name": "Mit Ring 36/116", "aussen": 116.0, "innen": 36.0, "platte": False, "quelle": "Verbatim matt (Innen 36)" + PRUEFEN},
    "ring-38-116": {"name": "Mit Ring 38/116", "aussen": 116.0, "innen": 38.0, "platte": False, "quelle": "CMC Pro (Innen 38)" + PRUEFEN},
    "ring-42-116": {"name": "Mit Ring 42/116", "aussen": 116.0, "innen": 42.0, "platte": False, "quelle": "Ritek (Innen 42)" + PRUEFEN},
    "ring-44-116": {"name": "Mit Ring 44/116", "aussen": 116.0, "innen": 44.0, "platte": False, "quelle": "Taiyo Yuden (Innen 44)" + PRUEFEN},
    "vinyl-23-70": {"name": "Vinyl-Look 23/70", "aussen": 70.0, "innen": 23.0, "platte": True,
                    "quelle": "Verbatim „Data Vinyl Printable“ 43710 (Händler: 23–70 bzw. 23–78; 70 ist sicher)" + PRUEFEN},
    "vinyl-23-78": {"name": "Vinyl-Look 23/78", "aussen": 78.0, "innen": 23.0, "platte": True,
                    "quelle": "Verbatim „Data Vinyl Printable“ 43710 (Händlerangabe 23–78, nicht gesichert)" + PRUEFEN},
}
STANDARD_ROHLING = "voll-23-118"


def cd_aufdruck(aussen=118.0, innen=23.0, platte=False):
    return Format(f"cd-disc-{aussen:g}-{innen:g}", f"CD-Aufdruck Ø {aussen:g}/{innen:g} mm", "cd", 120.0, 120.0,
                  [Feld("disc", 0, 0, 120, 120, "disc", "leer")], [], QUELLE_DISC, (float(aussen), float(innen)),
                  120.0 if platte else 0.0)


# Cassette labels (card points 15–17): an outline with round corners and cut-outs (window, spool holes), in mm. The makers'
# sizes (TDK, Maxell, Sony, BASF) are not measured yet – these generic shapes are marked „vorläufig“ until Michelle's scans
# of Olaf's cassettes; own shapes by measurement (with an own scan as background) go into the shape library (formen.json).
QUELLE_ETIKETT = "vorläufig: allgemeine Kassetten-Etiketten (Schale 100 × 63 mm, Spulen 42,6 mm Mitte–Mitte wie an Olafs Gallun-Hülle gemessen); nachmessen an Olafs Kassetten"
ETIKETT_STANDARD = {"breite": 89.0, "hoehe": 55.0, "ecke": 2.0,
                    "fenster": {"w": 34.0, "h": 13.0, "r": 2.0, "y": 27.0},
                    "loecher": {"abstand": 42.6, "d": 14.0, "y": 33.5}}


def etikett(id_, name, m, quelle=QUELLE_ETIKETT, ab=True):
    """A label from its sizes: breite, hoehe, ecke, optional fenster {w, h, r, y (top)} and loecher {abstand, d, y (centre)}
    – both centred left↔right."""
    b, h = float(m.get("breite", 89.0)), float(m.get("hoehe", 55.0))
    aus = []
    fe = m.get("fenster")
    if fe and fe.get("w") and fe.get("h"):
        aus.append({"art": "fenster", "x": (b - fe["w"]) / 2, "y": float(fe.get("y", 0)), "w": float(fe["w"]), "h": float(fe["h"]),
                    "r": float(fe.get("r", 0))})
    lo = m.get("loecher")
    if lo and lo.get("d"):
        for dx in (-lo.get("abstand", 42.6) / 2, lo.get("abstand", 42.6) / 2):
            aus.append({"art": "loch", "x": b / 2 + dx, "y": float(lo.get("y", h / 2)), "d": float(lo["d"])})
    return Format(id_, name, "etikett", b, h, [Feld("etikett", 0, 0, b, h, "etikett", "leer")], [], quelle,
                  ecke=float(m.get("ecke", 0)), aussparungen=aus, scan=m.get("scan"), ab=bool(m.get("ab", ab)))


def etikett_vorlagen():
    s = ETIKETT_STANDARD
    return {
        "etikett-streifen": etikett("etikett-streifen", "Etikett, schmaler Streifen", {"breite": 88.0, "hoehe": 11.0, "ecke": 1.0}),
        "etikett-voll": etikett("etikett-voll", "Etikett, vollflächig", {k: s[k] for k in ("breite", "hoehe", "ecke")}),
        "etikett-fenster": etikett("etikett-fenster", "Etikett mit Fenster", {**{k: s[k] for k in ("breite", "hoehe", "ecke")}, "fenster": s["fenster"]}),
        "etikett-spulen": etikett("etikett-spulen", "Etikett mit Spulenlöchern", {**{k: s[k] for k in ("breite", "hoehe", "ecke")}, "loecher": s["loecher"]}),
    }


def aussparung_baender(fmt, rand=1.5):
    """Bands (y0, y1) the cut-outs block – the track list keeps clear of them."""
    aus = []
    for a in fmt.aussparungen:
        if a["art"] == "loch":
            aus.append((a["y"] - a["d"] / 2, a["y"] + a["d"] / 2))
        else:
            aus.append((a["y"], a["y"] + a["h"]))
    return aus


# MiniDisc (card point 11): the J-card of the slim blank-disc case and the labels on the disc itself.
QUELLE_MD_JCARD = ("Wikipedia „J-card“ (MiniDisc-Hülle für Leer-MDs: 73 mm hoch, Vorderseite 68 mm, Rücken 5,5 mm, "
                   "Lasche 11 mm; Ausklapp-Felder 66 und 64 mm); an Olafs MD-Hülle mit Probedruck prüfen")
QUELLE_MD_ETIKETT = ("Sony-MiniDisc-Etikettvorlage (minidisc.wiki: Etikett 35,75 × 52,75 mm, Rücken 59 × 3,75 mm) und "
                     "vhs.texs.org (36 × 53 mm, 3,8 × 59 mm); an einer echten MD prüfen")


def md_jcard():
    """Flat from left: front 68 | spine 5.5 | tab 11 (behind the disc); inside of the front: the track list."""
    return Format("md-jcard", "MiniDisc-Einleger", "minidisc", 84.5, 73.0,
                  [Feld("cover", 0, 0, 68, 73, "cover", "liste"), Feld("ruecken", 68, 0, 5.5, 73, "ruecken", "leer", 90),
                   Feld("lasche", 73.5, 0, 11, 73, "leer", "leer")],
                  [("v", 68.0), ("v", 73.5)], QUELLE_MD_JCARD)


def md_jcard_ausklapp():
    """With the two fold-out panels behind the front (66 and 64 mm, so that the folded card still fits): from left
    64 | 66 | front 68 | spine | tab – the list on the 66 panel, the note on the 64 panel, outside; lies turned on A4."""
    return Format("md-jcard-2", "MiniDisc-Einleger mit Ausklapp-Feldern", "minidisc", 214.5, 73.0,
                  [Feld("notiz", 0, 0, 64, 73, "notiz", "leer"), Feld("liste", 64, 0, 66, 73, "liste", "leer"),
                   Feld("cover", 130, 0, 68, 73, "cover", "leer"), Feld("ruecken", 198, 0, 5.5, 73, "ruecken", "leer", 90),
                   Feld("lasche", 203.5, 0, 11, 73, "leer", "leer")],
                  [("v", 64.0), ("v", 130.0), ("v", 198.0), ("v", 203.5)], QUELLE_MD_JCARD)


def md_etiketten():
    return {
        "md-etikett": etikett("md-etikett", "MiniDisc-Etikett (Vorderseite)", {"breite": 35.75, "hoehe": 52.75, "ecke": 1.0},
                              QUELLE_MD_ETIKETT, ab=False),
        "md-ruecken": etikett("md-ruecken", "MiniDisc-Rückenetikett", {"breite": 59.0, "hoehe": 3.75, "ecke": 0.5},
                              QUELLE_MD_ETIKETT, ab=False),
    }


# Card point 19: the fold-out booklet (Leporello) for the cassette – cover + up to 5 more panels, 2–12 pages with both
# sides, accordion folds every panel. A strip of 6 panels is 600 mm long – on A4 it is printed as strips of two panels side
# by side (turned by 90°), each with a glue tab for the next strip. Turned over the short edge, the inside's page 7 lands
# behind page 6 (the strip turned over like a page).
LEPORELLO_FELD = (100.0, 64.0)        # a panel, reading way: width × height
LEPORELLO_LASCHE = 6.0
QUELLE_LEPORELLO = ("Feld 100 × 64 mm, knapp kleiner als das J-Card-Cover (101,6 × 64,9 mm), damit es mit der Karte in die Hülle "
                    "passt; dünnes Papier (80 g/m²) nehmen, sonst tragen 6 Felder zu dick auf – am Probedruck prüfen")
LEPORELLO_INHALTE = ["leer", "cover", "liste", "notiz", "text", "bild"]


def leporello(felder=6):
    """[felder] panels (2–6) in strips of two: strip k at x = k·64, its panels at y 0 and 100 (content turned by 90°, the
    strip's reading way runs down the sheet), the glue tab below the strip that has a next one."""
    n = max(2, min(6, int(felder)))
    fw, fh = LEPORELLO_FELD
    streifen = (n + 1) // 2
    breite, hoehe = streifen * fh, 2 * fw + LEPORELLO_LASCHE
    fe, seiten, schnitte, kleben = [], {}, [], []
    for i in range(n):
        k, unten = divmod(i, 2)
        name = f"s{i + 1}"
        fe.append(Feld(name, k * fh, unten * fw, fh, fw, "leer", "leer", 90, 90))
        seiten[name] = (i + 1, 2 * n - i)                         # outside page i+1, behind it page 2n−i
    for k in range(streifen):
        if k:
            schnitte.append((k * fh, 0, k * fh, hoehe))
        letztes = (k == streifen - 1)
        if not letztes:
            kleben.append((k * fh, 2 * fw, fh, LEPORELLO_LASCHE))
        else:
            schnitte.append((k * fh, (2 if n % 2 == 0 else 1) * fw, (k + 1) * fh, (2 if n % 2 == 0 else 1) * fw))
    falze = [("h", fw)] + ([("h", 2 * fw)] if streifen > 1 else [])
    return Format(f"leporello-{n}", f"Faltbooklet, {n} Felder ({2 * n} Seiten)", "kassette", breite, hoehe, fe, falze,
                  QUELLE_LEPORELLO, lage_fest=True, schnitte=schnitte, kleben=kleben, seiten=seiten)


def leporello_mit_inhalten(n, inhalte):
    """The booklet with the pages' contents ({"1": "cover", "2": "liste", "7": "text:/pfad", …}) set on its panels."""
    f = leporello(n)
    for fe in f.felder:
        aussen, innen = f.seiten[fe.name]
        fe.rolle = inhalte.get(str(aussen), "leer")
        fe.innen = inhalte.get(str(innen), "leer")
    return f


LEPORELLO_START = {"1": "cover", "2": "liste", "3": "notiz"}


# Card point 11: the O-card – a sleeve open at both short ends, glued with a tab. Around the bare cassette (the classic
# O-card of cassingles) or around the plastic box. Flat from the top: front | lower edge | back | upper edge | glue tab.
QUELLE_OCARD_KASSETTE = "Wikipedia „Cassette tape“ (Kassette 102 × 63,5 × 12,7 mm), dazu 0,5 mm Zugabe je Fläche; an Olafs Kassette prüfen"
QUELLE_OCARD_BOX = "Händlerangabe Norelco-Box 109 × 69,6 × 16,8 mm (duplication.com), dazu 0,5 mm Zugabe je Fläche; an Olafs Hülle nachmessen"
OCARD_LASCHE = 8.0


def ocard(id_, name, b, h, d, quelle):
    h, d = h + 0.5, d + 0.5
    teile = [("vorne", h, "cover", "leer", 0), ("unten", d, "ruecken", "leer", 0), ("hinten", h, "liste", "leer", 180),
             ("oben", d, "ruecken", "leer", 180)]
    felder, falze, y = _stapeln(teile, b)
    falze.append(("h", y))
    felder.append(Feld("lasche", 0, y, b, OCARD_LASCHE, "leer", "leer"))
    return Format(id_, name, "kassette", b, y + OCARD_LASCHE, felder, falze, quelle, kleben=[(0, y, b, OCARD_LASCHE)])


# CD paper sleeve (card point 11): a pocket 125 × 125 mm (folded size of the usual sleeves, 125–126 mm). Flat from the top:
# closing flap | back | front (folded behind at the pocket's bottom), glue tabs left and right of the back.
QUELLE_CD_HUELLE = ("übliche Papierhüllen 125 × 125 mm gefaltet (eco-craft, natuerlich-verpacken; andere 126 × 126); Laschen "
                    "15 mm, Verschlusslasche 30 mm; Papier ab 120 g/m² – am Probedruck mit einer CD prüfen")


def cd_papierhuelle():
    s, l, k = 125.0, 15.0, 30.0
    b = s + 2 * l
    felder = [Feld("verschluss", l, 0, s, k, "leer", "leer", 180), Feld("hinten", l, k, s, s, "liste", "leer"),
              Feld("vorne", l, k + s, s, s, "cover", "leer", 180)]
    return Format("cd-huelle", "CD-Papierhülle", "cd", b, k + 2 * s, felder, [("h", k), ("h", k + s), ("v", l), ("v", l + s)],
                  QUELLE_CD_HUELLE, lage_fest=True, kleben=[(0, k, l, s), (l + s, k, l, s)],
                  weg=[(0, 0, l, k), (l + s, 0, l, k), (0, k + s, l, s), (l + s, k + s, l, s)])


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
    # U-card: its long flap reaches the pins (Michelle's scan 18.11.: 24.0 mm from the fold spine/flap, ±1 mm)
    "gallun": {"name": "Gallun-Hülle", "abstand": GALLUN_STIFTE["abstand"], "falz": 24.0, "d": GALLUN_STIFTE["d"],
               "quelle": GALLUN_STIFTE["quelle"] + "; 24,0 mm ab Falz Rücken/Klappe (±1 mm)"},
}


def huelle_von(t):
    """The part's case: {"id": "gallun"} or {"id": "eigen", "abstand", "falz", "d"}."""
    # a U-card's flap always reaches the pins: Olaf's Gallun case unless chosen otherwise
    u = str((t.get("format") or {}).get("id", "")).startswith("ucard")
    h = t.get("huelle") or {"id": "gallun" if u else "keine"}
    if h.get("id") == "gallun" and not u:
        h = {"id": "keine"}           # old J-card drafts: Gallun meant holes then – a J-card folded right needs none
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
FORMATE.update({f.id: f for f in (ucard(0), ucard(1), ucard(2))})
FORMATE.update({f.id: f for f in (ocard("ocard-kassette", "O-Card um die Kassette", 102.0, 63.5, 12.7, QUELLE_OCARD_KASSETTE),
                                    ocard("ocard-box", "O-Card um die Box", 109.0, 69.6, 16.8, QUELLE_OCARD_BOX), cd_papierhuelle())})
FORMATE.update(etikett_vorlagen())
FORMATE.update(md_etiketten())
FORMATE.update({f.id: f for f in (md_jcard(), md_jcard_ausklapp())})
REIHENFOLGE = ["jcard-lang-0", "jcard-kurz-0", "jcard-lang-1", "jcard-lang-2", "jcard-kurz-1", "jcard-kurz-2", "jcard-eigen",
               "ucard-0", "ucard-1", "ucard-2", "leporello", "ocard-kassette", "ocard-box",
               "cd-booklet-1", "cd-booklet-2", "cd-inlay", "cd-slim", "cd-huelle", "cd-disc",
               "etikett-streifen", "etikett-voll", "etikett-fenster", "etikett-spulen", "etikett-eigen",
               "md-jcard", "md-jcard-2", "md-etikett", "md-ruecken"]


def format_von(d):
    """From the project's JSON: {"id": …} or {"id": "jcard-eigen", "masse": {…}}."""
    if d.get("id") in ("cd-disc",) or str(d.get("id", "")).startswith("cd-disc-"):
        m = d.get("masse") or {}
        return cd_aufdruck(m.get("aussen", 118.0), m.get("innen", 23.0), bool(m.get("platte")))
    if str(d.get("id", "")).startswith("leporello"):
        m = d.get("masse") or {}
        return leporello_mit_inhalten(m.get("felder", 6), m.get("inhalte") or LEPORELLO_START)
    if d.get("id") == "etikett-eigen":
        m = d.get("masse") or {}
        return etikett("etikett-eigen", m.get("name") or "Etikett, eigene Form", {**ETIKETT_STANDARD, "fenster": None, "loecher": None, **m},
                       m.get("quelle") or "eigene Maße")
    if d.get("id") == "jcard-eigen":
        m = d.get("masse") or {}
        return eigene(m.get("breite", 101.6), m.get("cover", 64.92), m.get("ruecken", 12.7), m.get("klappe", 25.4), m.get("einlagen", 0))
    return FORMATE.get(d.get("id"), FORMATE["jcard-lang-0"])
