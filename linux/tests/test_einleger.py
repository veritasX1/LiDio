"""Card 33f6d44c: inserts – formats in mm, PDF in true size, inside placed for turning over the short edge, drafts as JSON."""
import os
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from lidio.einleger import drucken, formate, projekt, zeichnen

# Olaf's Gallun pins as an own case (the template itself has no holes any more – a J-card folded right needs none)
GALLUN = {"id": "eigen", "abstand": 42.6, "falz": 24.0, "d": 10.0}


def beispiel(n_a=7, n_b=6):
    return projekt.neu("Testkassette", "Testband",
                       {"A": [{"titel": f"Lied {i}", "interpret": "Testband", "dauer": 200 + i} for i in range(n_a)],
                        "B": [{"titel": f"Song {i}", "interpret": "Testband", "dauer": 190 + i} for i in range(n_b)]}, None, "C-60")


class FormatTest(unittest.TestCase):
    def test_jcard_masse(self):
        f = formate.FORMATE["jcard-lang-0"]
        self.assertAlmostEqual(f.breite, 101.6, places=1)
        self.assertAlmostEqual(f.hoehe, 25.4 + 12.7 + 64.92, delta=0.05)
        self.assertEqual([round(x, 2) for x in f.falze()], [64.92, 77.62])
        self.assertEqual([x.drehen for x in f.felder], [0, 0, 180], "die Klappe liest sich nach dem Falten nur gedreht richtig")
        self.assertAlmostEqual(formate.FORMATE["jcard-kurz-0"].hoehe, 12.7 + 12.7 + 64.92, delta=0.05)
        self.assertEqual(len(formate.FORMATE["jcard-lang-2"].felder), 5)

    def test_eigene_masse(self):
        f = formate.format_von({"id": "jcard-eigen", "masse": {"breite": 100, "cover": 65, "ruecken": 13, "klappe": 20}})
        self.assertEqual((f.breite, round(f.hoehe, 1)), (100.0, 98.0))


class CdTest(unittest.TestCase):
    def test_masse_und_lage(self):
        b, i = formate.FORMATE["cd-booklet-2"], formate.FORMATE["cd-inlay"]
        self.assertEqual((b.breite, b.hoehe, b.gedreht, b.spiegel), (240.0, 120.0, True, "x"))
        self.assertEqual((i.breite, i.hoehe, i.gedreht, i.spiegel), (151.0, 118.0, False, "y"))
        self.assertEqual([round(f.w, 1) for f in i.felder], [6.5, 138.0, 6.5])
        self.assertEqual(i.falzlinien, [("v", 6.5), ("v", 144.5)])
        # inside of the folded booklet like a book: the cover's back is page 2, on the left
        self.assertEqual(b.innen_rechteck(b.feld("cover"))[0], 0.0)

    def test_booklet_liegt_gedreht_und_hinten_passend(self):
        b = formate.FORMATE["cd-booklet-2"]
        self.assertEqual(drucken.masse_auf_blatt(b), (120.0, 240.0))
        self.assertEqual(len(drucken.plaetze(b, 2)), 1)
        self.assertEqual(len(drucken.plaetze(formate.FORMATE["cd-inlay"], 2)), 2)
        with tempfile.TemporaryDirectory() as d:
            p = beispiel(); p["teile"][0]["format"] = {"id": "cd-booklet-2"}
            self.assertIn("Pages:           2", subprocess.run(["pdfinfo", drucken.pdf(p, f"{d}/b.pdf")], capture_output=True, text=True).stdout)

    def test_mehrere_teile(self):
        p = beispiel()
        p["teile"].append({"format": {"id": "cd-inlay"}, "gestaltung": p["teile"][0]["gestaltung"]})
        with tempfile.TemporaryDirectory() as d:
            q = projekt.laden(projekt.sichern(p, f"{d}/e.json"))
            self.assertEqual([t["format"]["id"] for t in q["teile"]], ["jcard-lang-0", "cd-inlay"])
            drucken.pdf(q, f"{d}/i.pdf", teil=1)

    def test_eine_seite_ohne_ueberschrift(self):
        p = beispiel(5, 0)
        self.assertEqual([s for s, _z in zeichnen.titelzeilen(p)], ["A"])


class DiscTest(unittest.TestCase):
    def test_disc_druck_und_probe(self):
        p = beispiel(); p["teile"][0]["format"] = {"id": "cd-disc", "masse": {"aussen": 117.0, "innen": 22.0}}
        fmt = formate.format_von(p["teile"][0]["format"])
        self.assertEqual(fmt.rund, (117.0, 22.0))
        with tempfile.TemporaryDirectory() as d:
            info = lambda f: subprocess.run(["pdfinfo", f], capture_output=True, text=True).stdout
            self.assertIn("340.157 x 340.157", info(drucken.disc_pdf(p, f"{d}/disc.pdf")))       # 120 × 120 mm
            self.assertIn("595.276 x 841.89", info(drucken.disc_pdf(p, f"{d}/probe.pdf", papier=True)))
        self.assertFalse(zeichnen.hat_innen(p))

    def test_papierprobe_ohne_streulinie(self):
        """Michelle 18.11.: a dashed stray line ran from the inner mark to the outer circle – no stroke outside the circles."""
        import cairo, math
        p = beispiel(); p["teile"][0]["format"] = {"id": "cd-disc"}
        fmt = formate.format_von(p["teile"][0]["format"])
        s = 8
        img = cairo.ImageSurface(cairo.FORMAT_RGB24, int(120 * s), int(120 * s))
        ctx = cairo.Context(img); ctx.set_source_rgb(1, 1, 1); ctx.paint(); ctx.scale(s, s)
        # only the outline (as on the test print) after some text, which leaves a current point behind
        zeichnen._text(ctx, 70, 80, "Probe", "Sans", 10, (0, 0, 0, 1))
        zeichnen.disc_umriss(ctx, fmt, deutlich=True)
        img.flush(); d, st = img.get_data(), img.get_stride()
        streu = 0
        for py in range(0, 120 * s, 2):
            for px in range(0, 120 * s, 2):
                r = math.hypot(px / s - 60, py / s - 60)
                nahe = any(abs(r - x / 2) < 0.6 for x in (*fmt.rund, 120)) or (abs(px / s - 60) < 3.5 and abs(py / s - 60) < 3.5)
                text = 69 < px / s < 90 and 79 < py / s < 86
                if not nahe and not text and d[py * st + px * 4] < 200:
                    streu += 1
        self.assertEqual(streu, 0)

    def test_rohling_vorlagen_und_eigene(self):
        """Olaf 18.11.: full area, with stacking ring, vinyl style with an inner label only – and own blanks."""
        # Michelle's research 18.11.: only values with a source; 41 and 15/17 are no templates
        v = formate.ROHLINGE
        self.assertEqual({(x["innen"], x["aussen"]) for k, x in v.items() if k.startswith("voll")}, {(23.0, 118.0), (22.0, 116.0)})
        self.assertEqual(sorted(x["innen"] for k, x in v.items() if k.startswith("ring")), [36.0, 38.0, 42.0, 44.0, 45.0])
        self.assertEqual((v["vinyl-23-70"]["aussen"], v["vinyl-23-70"]["platte"]), (70.0, True))
        self.assertTrue(all(x["quelle"] and "Papierprobe" in x["quelle"] for x in v.values()))
        self.assertNotIn(41.0, [x["innen"] for x in v.values()])
        self.assertEqual(formate.format_von({"id": "cd-disc"}).rund, (118.0, 23.0))
        f = formate.format_von({"id": "cd-disc", "masse": {"aussen": 78.5, "innen": 22.0, "platte": True}})
        self.assertEqual((f.rund, f.plattenrand), ((78.5, 22.0), 120.0))
        with tempfile.TemporaryDirectory() as d:
            alt = projekt.ORDNER
            projekt.ORDNER = d
            try:
                i = drucken.rohling_merken("Intenso Printable", 117.5, 21.0, False, "nachgemessen 18.11.")
                self.assertEqual(drucken.eigene_rohlinge()[i]["quelle"], "nachgemessen 18.11.")
            finally:
                projekt.ORDNER = alt
        with tempfile.TemporaryDirectory() as d:
            p = beispiel(); p["teile"][0]["format"] = {"id": "cd-disc", "masse": {"aussen": 76.0, "innen": 22.0, "platte": True}}
            drucken.disc_pdf(p, f"{d}/v.pdf", papier=True)

    def test_einseitig_ohne_innenseite(self):
        p = beispiel(); p["teile"][0]["format"] = {"id": "cd-inlay"}
        self.assertFalse(zeichnen.hat_innen(p))
        with tempfile.TemporaryDirectory() as d:
            self.assertIn("Pages:           1", subprocess.run(["pdfinfo", drucken.pdf(p, f"{d}/i.pdf")], capture_output=True, text=True).stdout)
        p["teile"][0]["gestaltung"]["felder"].append({"art": "text", "text": "innen", "seite": "innen", "x": 10, "y": 10})
        self.assertTrue(zeichnen.hat_innen(p))


class EtikettTest(unittest.TestCase):
    """Card points 15–17: cassette labels – shapes with cut-outs, the list around them, paper and label sheets."""

    def test_formen_und_aussparungen(self):
        f = formate.format_von({"id": "etikett-spulen"})
        self.assertEqual(f.medium, "etikett")
        loecher = [a for a in f.aussparungen if a["art"] == "loch"]
        self.assertAlmostEqual(loecher[1]["x"] - loecher[0]["x"], 42.6)
        self.assertAlmostEqual((loecher[0]["x"] + loecher[1]["x"]) / 2, f.breite / 2)
        fe = formate.format_von({"id": "etikett-fenster"}).aussparungen[0]
        self.assertAlmostEqual(fe["x"] + fe["w"] / 2, 44.5)
        self.assertEqual(formate.format_von({"id": "etikett-voll"}).aussparungen, [])
        self.assertIn("vorläufig", formate.format_von({"id": "etikett-voll"}).quelle)
        eigen = formate.format_von({"id": "etikett-eigen", "masse": {"breite": 80, "hoehe": 50, "loecher": {"abstand": 40, "d": 12, "y": 30},
                                                                    "quelle": "Scan TDK 19.11."}})
        self.assertEqual((eigen.breite, len(eigen.aussparungen), eigen.quelle), (80.0, 2, "Scan TDK 19.11."))
        self.assertFalse(zeichnen.hat_innen({"teile": [{"format": {"id": "etikett-voll"}, "gestaltung": projekt.neu()["teile"][0]["gestaltung"]}]}))

    def _dunkel_in(self, p, fmt_id, seite, kreis=None, rechteck=None):
        import cairo, math
        p["teile"][0]["format"] = {"id": fmt_id}
        fmt = formate.format_von(p["teile"][0]["format"])
        s = 8
        img = cairo.ImageSurface(cairo.FORMAT_RGB24, int(fmt.breite * s), int(fmt.hoehe * s))
        ctx = cairo.Context(img); ctx.set_source_rgb(1, 1, 1); ctx.paint(); ctx.scale(s, s)
        zeichnen.zeichne(ctx, p, 0, seite, falzlinien=False)
        img.flush(); d, st = img.get_data(), img.get_stride()
        n = 0
        for a in fmt.aussparungen:
            for py in range(int(fmt.hoehe * s)):
                for px in range(int(fmt.breite * s)):
                    x, y = px / s, py / s
                    drin = (math.hypot(x - a["x"], y - a["y"]) < a["d"] / 2 + 0.5) if a["art"] == "loch" else \
                        (a["x"] - 0.5 <= x <= a["x"] + a["w"] + 0.5 and a["y"] - 0.5 <= y <= a["y"] + a["h"] + 0.5)
                    if drin and d[py * st + px * 4] < 200:
                        n += 1
        return n

    def test_liste_bleibt_aus_fenster_und_loechern(self):
        p = beispiel(11, 9)
        for fid in ("etikett-fenster", "etikett-spulen"):
            for seite in ("aussen", "innen"):
                self.assertEqual(self._dunkel_in(p, fid, seite), 0, (fid, seite))
            self.assertFalse(zeichnen.etikett_ueberlauf(p))

    def test_zu_viele_titel_melden(self):
        p = beispiel(60, 2); p["teile"][0]["format"] = {"id": "etikett-fenster"}
        self.assertTrue(zeichnen.etikett_ueberlauf(p))

    def test_papier_und_bogen(self):
        p = beispiel(); p["teile"][0]["format"] = {"id": "etikett-fenster"}
        fmt = formate.format_von(p["teile"][0]["format"])
        orte = drucken.etikett_plaetze(fmt)
        self.assertEqual(len(orte), 8)                                   # 2 × 4 auf A4 mit Schnittrand
        for x, y in orte:
            self.assertTrue(x >= drucken.RAND_PAPIER - 0.01 and x + fmt.breite <= 210 - drucken.RAND_PAPIER + 0.01)
            self.assertTrue(y >= drucken.RAND_PAPIER - 0.01 and y + fmt.hoehe <= 297 - drucken.RAND_PAPIER + 0.01)
        bogen = {"spalten": 2, "zeilen": 5, "breite": 95, "hoehe": 57, "oben": 6, "links": 8, "abstand_x": 99, "abstand_y": 57}
        self.assertIsNone(drucken.bogen_gueltig(bogen))
        self.assertEqual(drucken.etikett_plaetze(fmt, bogen)[3], (8 + 99 + 3, 6 + 57 + 1))   # Form mittig in der Zelle
        self.assertEqual(drucken.bogen_gueltig({**bogen, "zeilen": 6}), "Bogen größer als A4")
        self.assertEqual(drucken.bogen_gueltig({**bogen, "abstand_x": 90}), "Etiketten überlappen")
        with tempfile.TemporaryDirectory() as d:
            seiten = lambda f: subprocess.run(["pdfinfo", f], capture_output=True, text=True).stdout.split("Pages:")[1].split()[0]
            self.assertEqual(seiten(drucken.etiketten_pdf(p, f"{d}/a.pdf", kopien=4)), "1")             # 8 Etiketten
            self.assertEqual(seiten(drucken.etiketten_pdf(p, f"{d}/b.pdf", kopien=5)), "2")
            self.assertEqual(seiten(drucken.etiketten_pdf(p, f"{d}/c.pdf", bogen=bogen, start=9, kopien=1)), "2")   # Platz 10, dann Blatt 2
            self.assertEqual(seiten(drucken.etiketten_pdf(p, f"{d}/e.pdf", bogen=bogen, start=9, kopien=1, seiten="A")), "1")
            with self.assertRaises(RuntimeError):
                drucken.etiketten_pdf(p, f"{d}/x.pdf", bogen={**bogen, "zeilen": 6})

    def test_bibliothek(self):
        with tempfile.TemporaryDirectory() as d:
            alt = projekt.ORDNER
            projekt.ORDNER = d
            try:
                i = drucken.bibliothek_merken("formen.json", "TDK SA-90", {"breite": 88, "hoehe": 54, "quelle": "Scan 19.11."})
                self.assertEqual(drucken.bibliothek("formen.json")[i]["name"], "TDK SA-90")
                drucken.bibliothek_weg("formen.json", i)
                self.assertEqual(drucken.bibliothek("formen.json"), {})
            finally:
                projekt.ORDNER = alt


class UCardTest(unittest.TestCase):
    """Card point 18: the flap as long as the case's back, holes for the pins (Olaf's Gallun case ab Werk)."""

    def test_masse_und_loecher(self):
        p = beispiel(10, 9); p["teile"][0]["format"] = {"id": "ucard-0"}
        f = formate.format_von(p["teile"][0]["format"])
        self.assertAlmostEqual(f.hoehe, 2 * 64.9224 + 12.7, places=2)
        l = formate.loecher(f, formate.huelle_von(p["teile"][0]))
        self.assertEqual(len(l), 2)
        self.assertAlmostEqual(l[1][0] - l[0][0], 42.6)
        self.assertAlmostEqual(l[0][1], 64.9224 + 12.7 + 24.0, places=2)
        p["teile"][0]["huelle"] = {"id": "keine"}
        self.assertEqual(formate.loecher(f, formate.huelle_von(p["teile"][0])), [])
        self.assertEqual(formate.loecher(formate.FORMATE["jcard-lang-0"], formate.huelle_von({"format": {"id": "jcard-lang-0"}})), [])

    def test_liste_nicht_in_den_loechern(self):
        import cairo, math
        p = beispiel(10, 9); p["teile"][0]["format"] = {"id": "ucard-0"}
        f = formate.format_von(p["teile"][0]["format"]); s = 8
        img = cairo.ImageSurface(cairo.FORMAT_RGB24, int(f.breite * s), int(f.hoehe * s))
        ctx = cairo.Context(img); ctx.scale(s, s); zeichnen.zeichne(ctx, p, 0, "aussen", falzlinien=False)
        img.flush(); d, st = img.get_data(), img.get_stride()
        for x, y, dm in formate.loecher(f, formate.huelle_von(p["teile"][0])):
            for py in range(int((y - dm / 2) * s), int((y + dm / 2) * s)):
                for px in range(int((x - dm / 2) * s), int((x + dm / 2) * s)):
                    if math.hypot(px / s - x, py / s - y) < dm / 2 - 0.3:
                        self.assertGreater(d[py * st + px * 4], 200, "Text im Loch")


class LeporelloTest(unittest.TestCase):
    """Card point 19: cover + up to 5 panels, 12 pages, strips of two on A4 with glue tabs, inside behind the right page."""

    def test_lage_und_seiten(self):
        f = formate.format_von({"id": "leporello", "masse": {"felder": 6}})
        self.assertEqual((f.breite, f.hoehe, f.gedreht), (192.0, 206.0, False))
        self.assertEqual(f.seiten["s1"], (1, 12))
        self.assertEqual(f.seiten["s6"], (6, 7))                      # Seite 7 hinter Seite 6
        self.assertEqual(len(f.kleben), 2)
        self.assertEqual(f.feld("s3").x, 64.0)
        # behind page 6 (strip 3, lower panel) lies page 7 – mirrored top↔bottom by turning the sheet over
        s6 = f.feld("s6")
        self.assertEqual(f.innen_rechteck(s6), (128.0, 6.0, 64.0, 100.0))
        f3 = formate.format_von({"id": "leporello", "masse": {"felder": 3}})
        self.assertEqual((f3.breite, len(f3.felder), f3.seiten["s3"]), (128.0, 3, (3, 4)))

    def test_inhalte_und_druck(self):
        with tempfile.TemporaryDirectory() as d:
            text = os.path.join(d, "lied.txt")
            with open(text, "w") as fh:
                fh.write("Lied\n" + "Zeile\n" * 30)
            p = beispiel()
            p["teile"][0]["format"] = {"id": "leporello", "masse": {"felder": 6, "inhalte": {"1": "cover", "2": "liste", "7": f"text:{text}"}}}
            f = formate.format_von(p["teile"][0]["format"])
            self.assertEqual((f.feld("s6").innen, f.feld("s2").rolle), (f"text:{text}", "liste"))
            self.assertTrue(zeichnen.hat_innen(p))
            info = subprocess.run(["pdfinfo", drucken.pdf(p, f"{d}/l.pdf")], capture_output=True, text=True).stdout
            self.assertIn("Pages:           2", info)
            self.assertIn("595.276 x 841.89", info)


class HuellenFormateTest(unittest.TestCase):
    """Card point 11: O-card (sleeve around the cassette or the box) and the CD paper sleeve."""

    def test_ocard(self):
        f = formate.FORMATE["ocard-box"]
        self.assertEqual(f.breite, 109.0)
        self.assertAlmostEqual(f.hoehe, 2 * 70.1 + 2 * 17.3 + 8, places=2)
        self.assertEqual([x.name for x in f.felder], ["vorne", "unten", "hinten", "oben", "lasche"])
        self.assertEqual(f.feld("hinten").drehen, 180)
        self.assertEqual(len(f.kleben), 1)
        self.assertIn("nachmessen", f.quelle)
        self.assertAlmostEqual(formate.FORMATE["ocard-kassette"].breite, 102.0)

    def test_cd_papierhuelle(self):
        f = formate.FORMATE["cd-huelle"]
        self.assertEqual((f.breite, f.hoehe, f.gedreht), (155.0, 280.0, False))
        self.assertEqual((f.feld("vorne").w, f.feld("vorne").h, f.feld("vorne").drehen), (125.0, 125.0, 180))
        self.assertEqual(len(f.weg), 4)
        p = beispiel(); p["teile"][0]["format"] = {"id": "cd-huelle"}
        with tempfile.TemporaryDirectory() as d:
            info = subprocess.run(["pdfinfo", drucken.pdf(p, f"{d}/h.pdf")], capture_output=True, text=True).stdout
            self.assertIn("Pages:           1", info)          # nichts innen: einseitig


class MiniDiscTest(unittest.TestCase):
    def test_masse_mit_quelle(self):
        j = formate.FORMATE["md-jcard"]
        self.assertEqual((j.breite, j.hoehe, j.falzlinien), (84.5, 73.0, [("v", 68.0), ("v", 73.5)]))
        self.assertIn("Wikipedia", j.quelle)
        self.assertTrue(formate.FORMATE["md-jcard-2"].gedreht)            # 214,5 mm: quer auf A4
        e, r = formate.FORMATE["md-etikett"], formate.FORMATE["md-ruecken"]
        self.assertEqual((e.breite, e.hoehe, r.breite, r.hoehe), (35.75, 52.75, 59.0, 3.75))
        self.assertFalse(e.ab or r.ab)
        self.assertIn("Sony", e.quelle)

    def test_md_druck(self):
        p = beispiel()
        p["inhalt"]["datum"] = "18.11.2026"
        with tempfile.TemporaryDirectory() as d:
            for fid in ("md-jcard", "md-jcard-2"):
                p["teile"][0]["format"] = {"id": fid}
                info = subprocess.run(["pdfinfo", drucken.pdf(p, f"{d}/{fid}.pdf")], capture_output=True, text=True).stdout
                self.assertIn("595.276 x 841.89", info)
            p["teile"][0]["format"] = {"id": "md-etikett"}
            self.assertEqual(len(drucken.etikett_plaetze(formate.FORMATE["md-etikett"])), 4 * 4)
            drucken.etiketten_pdf(p, f"{d}/e.pdf", kopien=3, seiten="A")
            p["teile"][0]["format"] = {"id": "md-ruecken"}
            drucken.etiketten_pdf(p, f"{d}/r.pdf", kopien=3, seiten="A")
        p["teile"][0]["format"] = {"id": "md-etikett"}
        self.assertFalse(zeichnen.etikett_ueberlauf(p))                  # alle 13 Titel auf dem MD-Etikett


class HuellenTest(unittest.TestCase):
    def test_ab_werk_keine_loecher(self):
        fmt = formate.FORMATE["jcard-lang-0"]
        self.assertEqual(formate.loecher(fmt, formate.huelle_von({})), [])
        self.assertEqual(formate.loecher(fmt, formate.huelle_von({"huelle": {"id": "gallun"}})), [], "alte Entwürfe: keine Löcher mehr")

    def test_gallun_loecher(self):
        """Scan of Olaf's Gallun case: pins 42.6 mm apart, 24.0 mm from the fold spine/flap INTO THE FLAP (Olaf: never the cover), Ø 10."""
        fmt = formate.FORMATE["jcard-lang-0"]
        l = formate.loecher(fmt, formate.huelle_von({"huelle": GALLUN}))
        self.assertEqual([(round(x, 2), round(y, 2), d) for x, y, d in l], [(29.5, 101.62, 10.0), (72.1, 101.62, 10.0)])
        # notch depth at the long flap's edge: 6.4 mm
        self.assertAlmostEqual(fmt.hoehe - (l[0][1] - 5), 6.4, places=1)
        # the short flap ends before the pins
        self.assertEqual(formate.loecher(formate.FORMATE["jcard-kurz-0"], formate.huelle_von({"huelle": GALLUN})), [])
        self.assertEqual(formate.loecher(fmt, formate.huelle_von({})), [])
        eigen = formate.huelle_von({"huelle": {"id": "eigen", "abstand": 40, "falz": 20, "d": 8}})
        self.assertAlmostEqual(formate.loecher(fmt, eigen)[1][0], 70.8)


class SperrTest(unittest.TestCase):
    """Michelle 18.11.: on the inside the track list ran through both holes (cut out, parts of titles were gone)."""

    def tinte_in_loechern(self, p, seite):
        import cairo
        fmt = formate.format_von(p["teile"][0]["format"])
        s = 10
        img = cairo.ImageSurface(cairo.FORMAT_RGB24, int(fmt.breite * s), int(fmt.hoehe * s))
        ctx = cairo.Context(img); ctx.scale(s, s)
        zeichnen.zeichne(ctx, p, 0, seite, falzlinien=False)
        img.flush(); daten, stride = img.get_data(), img.get_stride()
        dunkel = 0
        # always measured where the Gallun pins are – with and without the case chosen
        for x, y, d in formate.loecher(fmt, formate.huelle_von({"huelle": GALLUN})):
            y = fmt.hoehe - y if seite == "innen" else y
            r = (d / 2 - 0.6) * s                       # inside the dashed ring
            for py in range(max(0, int(y * s - r)), min(img.get_height(), int(y * s + r))):
                for px in range(int(x * s - r), int(x * s + r)):
                    if (px - x * s) ** 2 + (py - y * s) ** 2 < r * r:
                        o = py * stride + px * 4
                        if daten[o] < 200 or daten[o + 1] < 200 or daten[o + 2] < 200:
                            dunkel += 1
        return dunkel

    def test_klappe_meidet_die_aussparungen(self):
        p = beispiel(8, 8)
        for s in ("A", "B"):
            for i, x in enumerate(p["inhalt"]["seiten"][s]):
                x["titel"] = f"Kassettenton {i} mit Namen"
        # running text fills the flap's edge over the whole width – a fair test for the notches
        p["teile"][0]["gestaltung"]["klappe"]["layout"] = "fliesstext"
        self.assertGreater(self.tinte_in_loechern(p, "aussen"), 0, "ohne Hülle läuft die Liste durch die Stellen")
        p["teile"][0]["huelle"] = dict(GALLUN)
        self.assertEqual(self.tinte_in_loechern(p, "aussen"), 0)

    def test_liste_bleibt_sichtbar_mit_aussparungen(self):
        """It must not vanish when it does not fit beside the notches (it did at first)."""
        p = beispiel(8, 8); p["teile"][0]["huelle"] = dict(GALLUN)
        import cairo
        fmt = formate.format_von(p["teile"][0]["format"]); s = 6
        img = cairo.ImageSurface(cairo.FORMAT_RGB24, int(fmt.breite * s), int(fmt.hoehe * s))
        ctx = cairo.Context(img); ctx.scale(s, s); zeichnen.zeichne(ctx, p, 0, "aussen", falzlinien=False)
        img.flush(); d, st = img.get_data(), img.get_stride()
        ky, _kh = fmt.lage("klappe")
        dunkel = sum(1 for y in range(int(ky * s) + 2, img.get_height()) for x in range(img.get_width()) if d[y * st + x * 4] < 128)
        self.assertGreater(dunkel, 200)

    def test_notiz_innen_meidet_die_aussparungen(self):
        p = beispiel(); p["inhalt"]["notiz"] = "Aufgenommen am 18.11.2026 von Olaf – für das Auto, Seite A zuerst hören"
        self.assertGreater(self.tinte_in_loechern(p, "innen"), 0)
        p["teile"][0]["huelle"] = dict(GALLUN)
        self.assertEqual(self.tinte_in_loechern(p, "innen"), 0)

    def test_cover_bekommt_nie_loecher(self):
        fmt = formate.FORMATE["jcard-lang-0"]
        cy, ch = fmt.lage("cover")
        for x, y, d in formate.loecher(fmt, formate.huelle_von({"huelle": GALLUN})):
            self.assertGreater(y - d / 2, cy + ch)

    def test_streifen(self):
        self.assertEqual(zeichnen._streifen(60, [(20, 30)], rand=0), [(0.0, 20), (30, 60)])


class PdfTest(unittest.TestCase):
    def test_echte_groesse_und_wenden(self):
        with tempfile.TemporaryDirectory() as d:
            ziel = drucken.pdf(beispiel(), f"{d}/x.pdf", je_blatt=2)
            info = subprocess.run(["pdfinfo", ziel], capture_output=True, text=True).stdout
            self.assertIn("Pages:           2", info)
            self.assertIn("595.276 x 841.89", info)                   # A4, nothing scaled
        fmt = formate.FORMATE["jcard-lang-0"]
        orte = drucken.plaetze(fmt, 2)
        self.assertEqual(len(orte), 2)
        # Turned over the short edge, the inside lands exactly behind the outside: y → 297 − y − h
        x, y = orte[0]
        self.assertAlmostEqual(297 - y - fmt.hoehe, orte[1][1], places=6)

    def test_innen_falzmarken_gespiegelt(self):
        """Michelle 18.11.: the inside fold marks sat 39.5 mm beside the folds – they must be mirrored like the panels."""
        import cairo
        fmt = formate.FORMATE["jcard-lang-0"]
        for seite, erwartet in (("aussen", [64.92, 77.62]), ("innen", [round(fmt.hoehe - 64.92, 2), round(fmt.hoehe - 77.62, 2)])):
            s = cairo.RecordingSurface(cairo.CONTENT_COLOR_ALPHA, None)
            ctx = cairo.Context(s)
            zeichnen.marken(ctx, fmt, seite=seite)
            # read the drawn dashed segments back from the recording: fold marks are the horizontal ones left of x = 0 at fold height
            img = cairo.ImageSurface(cairo.FORMAT_ARGB32, 140, 140)
            c2 = cairo.Context(img); c2.translate(20, 20); c2.set_source_surface(s, 0, 0); c2.paint()
            spalte = [img.get_data()[(y * img.get_stride()) + (20 - 4) * 4 + 3] for y in range(140)]
            zeilen = [y - 20 for y, a in enumerate(spalte) if a]
            for e in erwartet:
                self.assertTrue(any(abs(z - e) <= 1 for z in zeilen), (seite, e, zeilen))

    def test_rueckseiten_versatz_verschiebt_nur_innen(self):
        with tempfile.TemporaryDirectory() as d:
            a = drucken.pdf(beispiel(), f"{d}/a.pdf", rueck_versatz=(0, 0))
            b = drucken.pdf(beispiel(), f"{d}/b.pdf", rueck_versatz=(2.0, -1.5))
            text = lambda f, s: subprocess.run(["pdftotext", "-f", str(s), "-l", str(s), "-bbox", f, "-"], capture_output=True, text=True).stdout
            self.assertEqual(text(a, 1), text(b, 1), "Vorderseite unverändert")
            self.assertNotEqual(text(a, 2), text(b, 2), "Rückseite verschoben")
            k = drucken.kalibrierblatt(f"{d}/k.pdf")
            self.assertIn("Pages:           2", subprocess.run(["pdfinfo", k], capture_output=True, text=True).stdout)

    def test_ein_blatt_bei_langer_karte(self):
        self.assertEqual(len(drucken.plaetze(formate.FORMATE["jcard-lang-2"], 2)), 1)


class InhaltTest(unittest.TestCase):
    def test_json_hin_und_zurueck(self):
        with tempfile.TemporaryDirectory() as d:
            p = beispiel()
            p["teile"][0]["gestaltung"]["felder"].append({"art": "text", "text": "Für Erika", "x": 10, "y": 10})
            ziel = projekt.sichern(p, f"{d}/e.json")
            q = projekt.laden(ziel)
            self.assertEqual(q["inhalt"], p["inhalt"])
            self.assertEqual(q["teile"][0]["gestaltung"]["felder"][0]["text"], "Für Erika")
            with open(f"{d}/kaputt.json", "w") as f:
                f.write('{"x": 1}')
            with self.assertRaises(ValueError):
                projekt.laden(f"{d}/kaputt.json")

    def test_alte_entwuerfe_bekommen_neue_felder(self):
        with tempfile.TemporaryDirectory() as d:
            p = beispiel(); del p["teile"][0]["gestaltung"]["cover"]["stereo"]
            q = projekt.laden(projekt.sichern(p, f"{d}/e.json"))
            self.assertTrue(q["teile"][0]["gestaltung"]["cover"]["stereo"])

    def test_ueberlauf(self):
        fmt = formate.FORMATE["jcard-kurz-0"]
        _y, h = fmt.lage("klappe")
        g = beispiel()["teile"][0]["gestaltung"]
        self.assertFalse(zeichnen.ueberlauf(beispiel(3, 3), g, fmt.breite, h))
        self.assertTrue(zeichnen.ueberlauf(beispiel(60, 60), g, fmt.breite, h))

    def test_titelzeilen(self):
        p = beispiel(2, 1)
        p["inhalt"]["seiten"]["A"][1]["interpret"] = "Gast"
        z = dict(zeichnen.titelzeilen(p))
        self.assertEqual(z["A"], ["1. Lied 0  3:20", "2. Lied 1 – Gast  3:21"])
        self.assertEqual(dict(zeichnen.titelzeilen(p, zeiten=False))["B"], ["1. Song 0"])


if __name__ == "__main__":
    unittest.main()
