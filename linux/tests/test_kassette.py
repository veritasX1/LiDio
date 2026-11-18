"""Card dd6a3d1c: cassette planning – sides, overflow, „optimal füllen“ against brute force."""
import itertools
import os
import random
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from lidio import kassette as K
from lidio.servers import Track


def tr(*dauern):
    return [Track(f"t{i}", f"Lied {i}", "Band", duration=d) for i, d in enumerate(dauern)]


class TagTest(unittest.TestCase):
    def test_hin_und_zurueck(self):
        k = K.Kassette(60, 30, 7, True)
        self.assertEqual(k.tag(), "LiDio: Kassette 60 30 7 1")
        self.assertEqual(K.Kassette.aus_tag(k.tag()), k)
        self.assertEqual(K.Kassette.aus_tag("LiDio: Kassette 52.5 0 3 0").name, "52.5 min")
        self.assertIsNone(K.Kassette.aus_tag("LiDio: Mixtape"))
        self.assertEqual(k.seite_s, 30 * 60 - 30)
        self.assertEqual(K.Kassette(46).name, "C-46")


class SeitenTest(unittest.TestCase):
    def test_restzeit_und_ueberhang(self):
        k = K.Kassette(15, 0, 3, True)                    # 7:30 je Seite
        a, b = K.seiten(tr(150, 150, 140, 200, 200, 120), k, pause_s=2)
        self.assertEqual(a.belegt_s, 150 + 150 + 140 + 4)
        self.assertEqual(a.frei_s, 450 - 444)
        self.assertEqual(b.belegt_s, 200 + 200 + 2)
        self.assertEqual(b.ueber, {5: 2 + 120 + 402 - 450})  # ragt 74 s über das Ende
        self.assertEqual([i for i, _t in b.titel], [3, 4, 5])

    def test_ohne_teilung_fuellt_a_zuerst(self):
        a, b = K.seiten(tr(200, 200, 100, 100), K.Kassette(15, 0, 0), pause_s=0)
        self.assertEqual(([i for i, _ in a.titel], [i for i, _ in b.titel]), ([0, 1], [2, 3]))


class OptimalTest(unittest.TestCase):
    def brute(self, tracks, k, p):
        best = None
        for wahl in itertools.product((0, 1, 2), repeat=len(tracks)):
            sa = [tracks[i].duration + p for i in range(len(tracks)) if wahl[i] == 1]
            sb = [tracks[i].duration + p for i in range(len(tracks)) if wahl[i] == 2]
            if sum(sa) <= k.seite_s + p and sum(sb) <= k.seite_s + p:
                best = max(best or (0, 0), (sum(sa) + sum(sb), sum(sa)))
        return best

    def test_gegen_brute_force(self):
        rnd = random.Random(18)
        for _ in range(40):
            tracks = tr(*[rnd.randint(90, 420) for _ in range(rnd.randint(3, 8))])
            k, p = K.Kassette(rnd.choice([15, 30]), rnd.choice([0, 30])), rnd.choice([0, 2])
            a, b, rest = K.optimal(tracks, k, p)
            self.assertEqual(sorted(a + b + rest), list(range(len(tracks))))
            sa = sum(tracks[i].duration + p for i in a); sb = sum(tracks[i].duration + p for i in b)
            self.assertLessEqual(sa, k.seite_s + p); self.assertLessEqual(sb, k.seite_s + p)
            self.assertEqual((sa + sb, sa), self.brute(tracks, k, p))

    def test_reihenfolge_beibehalten(self):
        k = K.Kassette(15, 0)
        tracks = tr(200, 200, 100, 300, 100)                    # 450 s je Seite, Pause 0
        # b=3 hiesse 500 s auf A (passt nicht); b=2: A 400, B 100+300 = 400, das letzte Lied fällt weg
        self.assertEqual(K.teilung_in_reihenfolge(tracks, k, 0), 2)


class BrennPostenTest(unittest.TestCase):
    def titel(self, cds):
        return [[ti for _x, ti in c] for c in cds]

    def test_synchron_stille_in_kurzen_spuren(self):
        from lidio.kassetteui import brenn_posten
        from lidio.brennen import Stille
        k = K.Kassette(30, 30, 2, K.SYNCHRON)                    # Seite 15:00
        cds = brenn_posten(tr(300, 300, 400, 400), k, 2)
        self.assertEqual(len(cds), 1)
        t = self.titel(cds)[0]
        self.assertEqual((t[:2], t[-2:]), (["A1 Lied 0", "A2 Lied 1"], ["B1 Lied 2", "B2 Lied 3"]))
        stille = [x for x, _ti in cds[0] if isinstance(x, Stille)]
        self.assertTrue(all(s.duration == 4 for s in stille))
        # Seite A belegt 602 s; Stille (je 4 s + 2 s Pause) bis zur echten Seitenlänge 900 s + 10 s
        self.assertAlmostEqual(602 + len(stille) * 6, 910, delta=6)
        self.assertLessEqual(len(cds[0]), 99)

    def test_von_hand_eine_spur_und_keine(self):
        from lidio.kassetteui import brenn_posten
        cds = brenn_posten(tr(300, 300, 400, 400), K.Kassette(30, 30, 2, K.VON_HAND), 2)
        self.assertEqual(self.titel(cds)[0], ["A1 Lied 0", "A2 Lied 1", "Seite umdrehen", "B1 Lied 2", "B2 Lied 3"])
        self.assertEqual(cds[0][2][0].duration, 900 - 602 + 10)
        cds = brenn_posten(tr(300, 300, 400, 400), K.Kassette(30, 30, 2, K.KEINE), 2)
        self.assertEqual(self.titel(cds)[0], ["A1 Lied 0", "A2 Lied 1", "B1 Lied 2", "B2 Lied 3"])

    def test_99_spuren_werden_nie_ueberschritten(self):
        from lidio.kassetteui import brenn_posten
        cds = brenn_posten(tr(*([30] * 40), *([30] * 40)), K.Kassette(46, 0, 40, K.SYNCHRON), 0)
        self.assertLessEqual(len(cds[0]), 99)

    def test_c90_eine_cd_wenn_b_kurz_genug(self):
        """Olaf 18.11.: „bei 45 Minuten pro Seite kann bei einer 80 minuten CD doch wieder stille am ende sein“."""
        from lidio.kassetteui import brenn_posten
        from lidio.brennen import Stille
        k = K.Kassette(90, 0, 2, K.SYNCHRON)
        cds = brenn_posten(tr(1300, 1300, 900, 900), k, 0)      # A 43:20 + Stille bis 45:10 + B 30:00
        self.assertEqual(len(cds), 1)
        stille = sum(x.duration for x, _t in cds[0] if isinstance(x, Stille))
        self.assertAlmostEqual(2600 + stille, 2710, delta=4)
        cds = brenn_posten(tr(1300, 1300, 1100, 1000), k, 0)    # B 35:00: Stille gekürzt, damit es passt
        self.assertEqual(len(cds), 1)
        gesamt = sum(x.duration for x, _t in cds[0]) + 2
        self.assertLessEqual(gesamt, K.CD_MAX_S)

    def test_c90_zwei_cds_nur_wenn_es_nicht_passt(self):
        from lidio.kassetteui import brenn_posten
        k = K.Kassette(90, 0, 2, K.SYNCHRON)
        cds = brenn_posten(tr(1300, 1300, 1300, 1300), k, 0)    # A 43:20 + B 43:20 > 80 min
        self.assertEqual(self.titel(cds), [["A1 Lied 0", "A2 Lied 1"], ["B1 Lied 2", "B2 Lied 3"]])


if __name__ == "__main__":
    unittest.main()
