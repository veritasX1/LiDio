"""Card dd6a3d1c (Olaf 18.11.2026): a playlist planned for a cassette – „Es ist immer schwierig abzuschätzen, wie ich das
optimale ergebnis hinbekomme. Ich überspiele CDs häufig auf kassetten für das auto.“

A cassette playlist is an ordinary server playlist with one tag: „LiDio: Kassette <minutes> <reserve s> <first B> <silence>“
– e.g. „LiDio: Kassette 60 30 7 1“: C-60, 30 s reserve per side, side B starts with the 8th title (index 7), silence up to
the end of side A when burning. The same tag on Android (Kassette.kt), so both plan the same tape.

Every side holds half the tape minus the reserve (lead-in, tolerance). Between titles counts the gap chosen for burning.
„Seiten optimal füllen“: exact – a two-sided knapsack over whole seconds (bitsets as Python ints), the most music on the
tape without cutting a title, ties go to the fuller side A. „Reihenfolge beibehalten“: only the best place to turn over.
"""

from dataclasses import dataclass

PREFIX = "LiDio: Kassette "
BAENDER = [15, 30, 46, 60, 74, 90, 100, 120]
RESERVE_S = 30
PAUSE_S = 2
CD_MAX_S = 79 * 60 + 57
SYNCHRON, VON_HAND, KEINE = 1, 2, 0
STILLE_STUECK_S = 4                # Michelle 18.11. (Sony CMT-CP33MD): a title cut by the side's end is recorded anew on side B
NACHLAUF_S = 10                    # silence over the nominal side length (real tapes run a little longer)
MAX_SPUREN = 99


@dataclass
class Kassette:
    minuten: float = 60
    reserve_s: int = RESERVE_S
    b_ab: int = 0                  # index of the first title on side B (0 = all on B? no: 0 means „not yet split“)
    stille: int = 1                # how the tape is recorded (burning): 1 synchronous with auto-reverse, 2 turned by hand, 0 no silence


    @property
    def seite_s(self):
        """What one side holds: half the tape minus the reserve."""
        return int(self.minuten * 30) - self.reserve_s

    @property
    def name(self):
        m = self.minuten
        return f"C-{int(m)}" if float(m).is_integer() and int(m) in BAENDER else f"{m:g} min"

    def tag(self):
        return f"{PREFIX}{self.minuten:g} {self.reserve_s} {self.b_ab} {int(self.stille)}"

    @classmethod
    def aus_tag(cls, tag):
        if not tag or not tag.startswith(PREFIX):
            return None
        try:
            teile = tag[len(PREFIX):].split()
            return cls(float(teile[0]), int(teile[1]), int(teile[2]), min(2, max(0, int(teile[3]))))
        except (IndexError, ValueError):
            return None


@dataclass
class Seite:
    name: str                      # "A" | "B"
    titel: list                    # [(index in the playlist, track)]
    belegt_s: int                  # titles + gaps of what fits
    frei_s: int                    # capacity − belegt (negative never: overflow is listed separately)
    kapazitaet_s: int
    ueber: dict                    # index → seconds the title reaches over the end (it and all after it do not fit)


def seiten(tracks, k, pause_s=PAUSE_S):
    """Side A = tracks[:b_ab], side B = the rest (with b_ab 0: everything up to what fits on A, then B)."""
    b = k.b_ab if 0 < k.b_ab <= len(tracks) else _erste_teilung(tracks, k, pause_s)
    aus = []
    for name, teil in (("A", list(enumerate(tracks))[:b]), ("B", list(enumerate(tracks))[b:])):
        zeit, ueber, belegt = 0, {}, 0
        for n, (i, t) in enumerate(teil):
            zeit += (pause_s if n else 0) + (t.duration or 0)
            if zeit > k.seite_s:
                ueber[i] = zeit - k.seite_s if not ueber else (t.duration or 0) + (pause_s if n else 0)
            else:
                belegt = zeit
        aus.append(Seite(name, teil, belegt, k.seite_s - belegt, k.seite_s, ueber))
    return aus


def _erste_teilung(tracks, k, pause_s):
    zeit = 0
    for i, t in enumerate(tracks):
        zeit += (pause_s if i else 0) + (t.duration or 0)
        if zeit > k.seite_s:
            return i
    return len(tracks)


def teilung_in_reihenfolge(tracks, k, pause_s=PAUSE_S):
    """The best place to turn over without changing the order: the most music that fits on both sides, then side A fuller."""
    return max(range(0, len(tracks) + 1), key=lambda b: (_platziert(tracks, b, k, pause_s), _belegt(tracks[:b], pause_s)))


def _belegt(teil, pause_s):
    return sum(t.duration or 0 for t in teil) + pause_s * max(0, len(teil) - 1)


def _platziert(tracks, b, k, pause_s):
    """Seconds of music that fit with the turn at b (A must fit completely – a cut on A loses the turn; on B the tail falls off)."""
    a = tracks[:b]
    if _belegt(a, pause_s) > k.seite_s:
        return -1
    zeit, musik = 0, sum(t.duration or 0 for t in a)
    for n, t in enumerate(tracks[b:]):
        zeit += (pause_s if n else 0) + (t.duration or 0)
        if zeit > k.seite_s:
            break
        musik += t.duration or 0
    return musik


def optimal(tracks, k, pause_s=PAUSE_S):
    """Free order: (side A, side B, left over) – each a list of indices in their old relative order.
    Exact: every title costs duration + gap; a side's capacity gets one gap more (its first title has none)."""
    cap = k.seite_s + pause_s
    if cap <= 0:
        return [], [], list(range(len(tracks)))
    groesse = [(t.duration or 0) + pause_s for t in tracks]
    maske = (1 << (cap + 1)) - 1

    def schritt(reach, g):
        neu = list(reach)
        for a in range(cap + 1):
            r = reach[a]
            if not r:
                continue
            neu[a] |= (r << g) & maske                 # onto B
            if a + g <= cap:
                neu[a + g] |= r                         # onto A
        return neu

    # reach[a] = bitset of the B sums reachable together with A sum a. Michelle 18.11.: one table per title is 1.6 MB at C-120
    # (330 MB for 200 titles) – only every √n-th table is kept; the way back recomputes one stretch at a time.
    n = len(tracks)
    k = max(1, int(n ** 0.5))
    start = [0] * (cap + 1)
    start[0] = 1
    marken = {0: start}
    reach = start
    for i, g in enumerate(groesse):
        reach = schritt(reach, g)
        if (i + 1) % k == 0 and i + 1 < n:
            marken[i + 1] = reach
    beste = None
    for a in range(cap + 1):
        r = reach[a]
        if r:
            b = r.bit_length() - 1
            kandidat = (a + b, a, b)
            if beste is None or kandidat > beste:
                beste = kandidat
    _gesamt, a, b = beste
    seite_a, seite_b, rest = [], [], []
    ende = n
    while ende > 0:
        anfang = (ende - 1) // k * k
        tabellen = [marken[anfang]]                     # the tables before each title of this stretch
        for i in range(anfang, ende - 1):
            tabellen.append(schritt(tabellen[-1], groesse[i]))
        for i in range(ende - 1, anfang - 1, -1):
            g, vorher = groesse[i], tabellen[i - anfang]
            if vorher[a] >> b & 1:
                rest.append(i)
            elif a - g >= 0 and vorher[a - g] >> b & 1:
                seite_a.append(i); a -= g
            else:
                seite_b.append(i); b -= g
        ende = anfang
    return sorted(seite_a), sorted(seite_b), sorted(rest)


def mmss(s):
    s = int(round(s))
    return f"{'-' if s < 0 else ''}{abs(s) // 60}:{abs(s) % 60:02d}"
