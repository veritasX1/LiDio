"""Card 7a5f8454: burning – what works without a drive (TOC, CD-Text, planning, read-back parsing, converting)."""
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from lidio import brennen as b
from lidio.servers import Track


def t(i, dauer=200, titel=None, artist="Testband"):
    return Track(f"id{i}", titel or f"Lied {i}", artist, "Testalbum", duration=dauer)


class PlanTest(unittest.TestCase):
    def test_passt_auf_eine_cd(self):
        self.assertEqual(len(b.verteilen([t(i) for i in range(20)], "audio", 2)), 1)          # 20 × 200 s + Pausen < 80 min

    def test_ueberlaenge_wird_verteilt_in_reihenfolge(self):
        discs = b.verteilen([t(i, 600) for i in range(12)], "audio", 2)                       # 120 min
        self.assertEqual([len(d) for d in discs], [7, 5])
        self.assertEqual([x.id for d in discs for x in d], [f"id{i}" for i in range(12)])

    def test_kapazitaet_des_rohlings(self):
        self.assertEqual(len(b.verteilen([t(i, 600) for i in range(8)], "audio", 2, kapazitaet_s=74 * 60)), 2)

    def test_mp3_nach_groesse(self):
        groesse = lambda x: 100 * 1024 * 1024
        self.assertEqual([len(d) for d in b.verteilen([t(i) for i in range(10)], "mp3", groesse=groesse)], [7, 3])


class TocTest(unittest.TestCase):
    def test_cd_text_und_pausen(self):
        toc = b.toc("Album „Ä“", "Band", [("/x/01.wav", "Eins – A", 'Sänger "X"'), ("/x/02.wav", "Zwei", "Ω Omega")], 3)
        self.assertIn('TITLE "Album \\"Ä\\""', toc)
        self.assertIn('PERFORMER "Sänger \\"X\\""', toc)
        self.assertIn('TITLE "Eins - A"', toc)
        self.assertEqual(toc.count("PREGAP 0:3:0"), 1, "vor dem ersten Titel nur die Pflichtpause")
        self.assertIn('PERFORMER "Omega"', toc, "was ISO 8859-1 nicht kennt, fällt weg")
        self.assertNotIn("CD_TEXT", b.toc("A", "B", [("/x/01.wav", "a", "b")], 0, cd_text=False))
        self.assertNotIn("PREGAP", b.toc("A", "B", [("/x/01.wav", "a", "b"), ("/x/02.wav", "c", "d")], 0))

    @unittest.skipUnless(shutil.which("cdrdao"), "cdrdao fehlt")
    def test_cdrdao_liest_die_toc(self):
        with tempfile.TemporaryDirectory() as d:
            for n in ("01", "02"):
                subprocess.run(["gst-launch-1.0", "-q", "audiotestsrc", "num-buffers=50", "!", "audioconvert", "!",
                                "audio/x-raw,format=S16LE,rate=44100,channels=2", "!", "wavenc", "!", "filesink",
                                f"location={d}/{n}.wav"], check=True)
            with open(f"{d}/cd.toc", "w", encoding="utf-8") as f:
                f.write(b.toc("Tästalbum", "Band", [(f"{d}/01.wav", "Eins", "Ä"), (f"{d}/02.wav", "Zwei", "B")], 2))
            r = subprocess.run(["cdrdao", "show-toc", f"{d}/cd.toc"], capture_output=True, text=True)
            self.assertNotIn("ERROR", r.stdout + r.stderr)
            self.assertIn("TRACK  2", r.stdout + r.stderr)

    def test_nie_leere_felder(self):
        toc = b.toc("", "", [("/x/01.wav", "Lied", ""), ("/x/02.wav", "", "Band")], 2)
        self.assertNotIn('""', toc)
        self.assertIn('PERFORMER "LiDio"', toc)
        self.assertIn('TITLE "Titel 2"', toc)

    def test_dateinamen(self):
        self.assertEqual(b.dateiname(3, t(1, titel="A/B: C?"), ".mp3"), "03 Testband – A_B_ C_.mp3")


class CdTextLesenTest(unittest.TestCase):
    def test_packs_zerlegen(self):
        def pack(typ, track, seq, text):
            return bytes([typ, track, seq, 0]) + text.ljust(12, b"\0")[:12] + b"\0\0"
        packs = [pack(0x80, 0, 0, b"Album\0Eins\0"), pack(0x80, 2, 1, b"Zwei\0"),
                 pack(0x81, 0, 2, b"Band\0Band\0"), pack(0x81, 2, 3, b"Band\0")]
        daten = (len(packs) * 18 + 2).to_bytes(2, "big") + b"\0\0" + b"".join(packs)
        alt = b.scsi
        b.scsi = lambda *a, **k: daten
        try:
            self.assertEqual(b.cd_text_lesen("/dev/x"), [("Album", "Band"), ("Eins", "Band"), ("Zwei", "Band")])
        finally:
            b.scsi = alt


class TabTest(unittest.TestCase):
    def test_tab_heisst_wie_vorher(self):
        def pack(typ, track, seq, text):
            return bytes([typ, track, seq, 0]) + text.ljust(12, b"\0")[:12] + b"\0\0"
        packs = [pack(0x80, 0, 0, b"Kass\0Stille\0"), pack(0x80, 2, 1, b"\t\0\t\0"), pack(0x81, 0, 2, b"B\0B\0\t\0\t\0")]
        daten = (len(packs) * 18 + 2).to_bytes(2, "big") + b"\0\0" + b"".join(packs)
        alt = b.scsi
        b.scsi = lambda *a, **k: daten
        try:
            self.assertEqual(b.cd_text_lesen("/dev/x"), [("Kass", "B"), ("Stille", "B"), ("Stille", "B"), ("Stille", "B")])
        finally:
            b.scsi = alt


class ErfahrungTest(unittest.TestCase):
    def test_bits_sind_nur_ein_hinweis(self):
        f = b.Faehigkeit(cd_text=False)
        self.assertTrue(b.cd_text_moeglich(f), "R-W-Bits „nein“ heißt nicht „kann nicht“ (VW-BN1)")
        f.cd_text_bewaehrt = False
        self.assertFalse(b.cd_text_moeglich(f))

    def test_merken_je_seriennummer(self):
        with tempfile.TemporaryDirectory() as d:
            os.environ["XDG_DATA_HOME"] = d
            try:
                b.merken("X1", cd_text=True); b.merken("Y2", cd_text=False)
                self.assertEqual(b.erfahrung(), {"X1": {"cd_text": True}, "Y2": {"cd_text": False}})
            finally:
                del os.environ["XDG_DATA_HOME"]

    def test_fehlertexte(self):
        self.assertIn("Rohling", b.fehlertext("ERROR: Medium not present"))
        self.assertEqual(b.fehlertext("irgendwas"), "")


@unittest.skipUnless(shutil.which("gst-launch-1.0"), "GStreamer fehlt")
class UmwandelnTest(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()
        for name, vol, enc in (("leise.flac", 0.05, "flacenc"), ("laut.flac", 0.8, "flacenc")):
            subprocess.run(["gst-launch-1.0", "-q", "audiotestsrc", "num-buffers=200", f"volume={vol}", "!", "audioconvert",
                            "!", enc, "!", "filesink", f"location={self.d}/{name}"], check=True)

    def tearDown(self):
        shutil.rmtree(self.d)

    def test_lautheit_und_angleichen(self):
        leise, _ = b.dekodieren(f"{self.d}/leise.flac", f"{self.d}/leise.wav")
        laut, spitze = b.dekodieren(f"{self.d}/laut.flac", f"{self.d}/laut.wav")
        self.assertLess(leise, laut - 20)
        b.angleichen(f"{self.d}/leise.wav", 6.0)
        nachher, _ = b.dekodieren(f"{self.d}/leise.wav", f"{self.d}/kopie.wav")
        self.assertAlmostEqual(nachher - leise, 6.0, delta=0.3)
        with open(f"{self.d}/leise.wav", "rb") as f:
            kopf = f.read(44)
        self.assertEqual((kopf[:4], int.from_bytes(kopf[24:28], "little"), int.from_bytes(kopf[34:36], "little")), (b"RIFF", 44100, 16))

    def test_mp3_ohne_tags_bekommt_sie_in_der_kopie(self):
        subprocess.run(["gst-launch-1.0", "-q", "audiotestsrc", "num-buffers=100", "!", "audioconvert", "!", "lamemp3enc", "!",
                        "filesink", f"location={self.d}/roh.mp3"], check=True)
        vorher = open(f"{self.d}/roh.mp3", "rb").read()
        b.mp3_markieren(f"{self.d}/roh.mp3", f"{self.d}/kopie.mp3", Track("1", "Titel", "Band", "Album"), 2)
        self.assertEqual(open(f"{self.d}/roh.mp3", "rb").read(), vorher, "Original unverändert")
        kopf = open(f"{self.d}/kopie.mp3", "rb").read(300)
        for k in (b"ID3", b"TIT2", b"TPE1", b"TALB", b"TRCK"):
            self.assertIn(k, kopf)

    def test_mp3_mit_tags(self):
        b.mp3(f"{self.d}/laut.flac", f"{self.d}/x.mp3", Track("1", "Titel", "Band", "Album"), 7)
        kopf = open(f"{self.d}/x.mp3", "rb").read(300)
        for k in (b"ID3", b"TIT2", b"TPE1", b"TALB", b"TRCK"):
            self.assertIn(k, kopf)


if __name__ == "__main__":
    unittest.main()


class CdrdaoTest(unittest.TestCase):
    """Michelle 18.11.: „--driver generic-mmc“ alone is options 0x0000 – the CD-Text was silently left out."""

    def test_treiber_mit_cd_text(self):
        a = b.Auftrag("/dev/sr0", "audio", [], "x", "y", tempo=8)
        self.assertEqual(b.cdrdao_befehl(a, "/c.toc", True),
                         ["cdrdao", "write", "--device", "/dev/sr0", "-n", "--driver", "generic-mmc:0x10", "--speed", "8", "/c.toc"])
        self.assertNotIn("--driver", b.cdrdao_befehl(a, "/c.toc", False))

    def test_ein_leeres_zuruecklesen_sperrt_nicht(self):
        with tempfile.TemporaryDirectory() as d:
            os.environ["XDG_DATA_HOME"] = d
            try:
                b.merken("Z", cd_text=True)
                for runde, erwartet in ((1, True), (2, False)):
                    n = b.erfahrung()["Z"].get("leer_gelesen", 0) + 1
                    b.merken("Z", leer_gelesen=n, **({"cd_text": False} if n >= 2 else {}))
                    self.assertIs(b.cd_text_moeglich(b.Faehigkeit(cd_text_bewaehrt=b.erfahrung()["Z"]["cd_text"])), erwartet, runde)
            finally:
                del os.environ["XDG_DATA_HOME"]
