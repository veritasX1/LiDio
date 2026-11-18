"""Card 33f6d44c: the formats of inserts, as panels in millimetres. Each format says where its numbers come from.

A format is laid out flat as it comes off the printer: panels from top to bottom (x = 0 … breite), folds between them.
`drehen` is the panel's rotation on the flat card so that it reads right once folded (the J-card's flap folds behind the
cassette and reads upside down on the flat card). Only the J-card family is built so far (Olaf's order: J-card first);
CD, MiniDisc, U-card and booklet follow as further formats of the same kind.
"""

from dataclasses import dataclass, field

ZOLL = 25.4


@dataclass
class Feld:
    name: str           # cover | ruecken | klappe | einlage1 | einlage2
    hoehe: float        # mm, top to bottom on the flat card
    drehen: int = 0     # 0 or 180


@dataclass
class Format:
    id: str
    name: str
    medium: str         # kassette | cd | minidisc
    breite: float       # mm
    felder: list = field(default_factory=list)
    quelle: str = ""

    @property
    def hoehe(self):
        return sum(f.hoehe for f in self.felder)

    def lage(self, name):
        """(y, hoehe) of a panel on the flat card."""
        y = 0.0
        for f in self.felder:
            if f.name == name:
                return y, f.hoehe
            y += f.hoehe
        raise KeyError(name)

    def falze(self):
        """y of every fold."""
        y, aus = 0.0, []
        for f in self.felder[:-1]:
            y += f.hoehe
            aus.append(y)
        return aus


# Source of the J-card numbers: the card itself (Olaf 18.11., the jcardmaker.com standard: flap 1.00″, spine 0.50″,
# cover 2.556″, height 4.00″). To be checked against Olaf's cases with the first test print (Michelle's checklist).
QUELLE_JCARD = "Kartenvorgabe 33f6d44c nach jcardmaker.com (Klappe 1,00″, Rücken 0,50″, Cover 2,556″, Höhe 4,00″); Nachmessen an Olafs Hüllen beim Probedruck"


def jcard(klappe_zoll=1.0, einlagen=0):
    """Classic J-card (flap 1″) or short flap (0.5″); 0–2 extra panels of cover height, folded inside behind the cover."""
    felder = [Feld(f"einlage{i}", 2.556 * ZOLL, 180) for i in range(einlagen, 0, -1)]
    felder += [Feld("cover", 2.556 * ZOLL), Feld("ruecken", 0.50 * ZOLL), Feld("klappe", klappe_zoll * ZOLL, 180)]
    kurz = klappe_zoll < 1.0
    name = ("J-Card, kurze Klappe" if kurz else "J-Card") + (f" + {einlagen} Einlage{'n' if einlagen > 1 else ''}" if einlagen else "")
    return Format(f"jcard-{'kurz' if kurz else 'lang'}-{einlagen}", name, "kassette", 4.00 * ZOLL, felder, QUELLE_JCARD)


def eigene(breite, cover, ruecken, klappe, einlagen=0):
    f = jcard(1.0, einlagen)
    f.id, f.name, f.breite = "jcard-eigen", "J-Card, eigene Maße", float(breite)
    for x in f.felder:
        x.hoehe = {"cover": cover, "ruecken": ruecken, "klappe": klappe}.get(x.name, cover)
    f.quelle = "eigene Maße"
    return f


# Cases and their holding pins. Olaf 18.11.: „keines meiner tapes hat die stifte so, dass das cover durchlöchert wird“ – the
# pins go through the FLAP: measured from the fold spine/flap into the flap, symmetric around the card's middle. With the
# long flap they cut half-round notches at its edge; the short flap ends before them (no notches needed).
HUELLEN = {
    "keine": {"name": "Ohne Löcher", "abstand": 0.0, "falz": 0.0, "d": 0.0, "quelle": ""},
    "gallun": {"name": "Gallun-Hülle", "abstand": 42.6, "falz": 24.0, "d": 10.0,
               "quelle": "Scan Olafs Gallun-Hülle 18.11., 600 dpi (Mitte–Mitte 42,6 mm, 24,0 ± 1 mm ab dem Falz Rücken/Klappe, Dreizack Ø ≈ 9,7 mm)"},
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


FORMATE = {f.id: f for f in (jcard(1.0, 0), jcard(0.5, 0), jcard(1.0, 1), jcard(1.0, 2), jcard(0.5, 1), jcard(0.5, 2))}


def format_von(d):
    """From the project's JSON: {"id": …} or {"id": "jcard-eigen", "masse": {…}}."""
    if d.get("id") == "jcard-eigen":
        m = d.get("masse") or {}
        return eigene(m.get("breite", 101.6), m.get("cover", 64.92), m.get("ruecken", 12.7), m.get("klappe", 25.4), m.get("einlagen", 0))
    return FORMATE.get(d.get("id"), FORMATE["jcard-lang-0"])
