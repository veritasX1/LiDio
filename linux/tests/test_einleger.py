"""Card 33f6d44c: inserts – formats in mm, PDF in true size, inside placed for turning over the short edge, drafts as JSON."""
import os
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from lidio.einleger import drucken, formate, projekt, zeichnen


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
