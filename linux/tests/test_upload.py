"""Card 9ce60f07 (Olaf 26.11.): the upload name taken from a file – like Android's UploadTest.batchNameFromFile."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from lidio.privat import batch_name, old_batch  # noqa: E402


class BatchNameTest(unittest.TestCase):
    def test_from_file(self):
        for file, want in [("And Love Said No... CD 1 TRACK 16 (320).mp3", "And Love Said No..."),
                           ("Razorblade Romance CD 1 TRACK 12 (320).mp3", "Razorblade Romance"),
                           ("01 - HIM - Sigillum Diaboli.mp3", "HIM - Sigillum Diaboli"),
                           ("Greatest Hits [FLAC].zip", "Greatest Hits"),
                           ("Best Of [24bit 96kHz].zip", "Best Of"),
                           ("Album (Deluxe Edition).zip", "Album (Deluxe Edition)"),
                           ("07. Song (Live).flac", "Song (Live)"),
                           ("2Pac - Changes.mp3", "2Pac - Changes"),
                           ("1999.mp3", "1999"),
                           ("(320).mp3", "(320)")]:
            self.assertEqual(batch_name(file), want, file)

    def test_old_lader(self):
        self.assertEqual(old_batch("Test (320), Mix & Co – Don't"), "Test _320__ Mix _ Co _ Don_t")
        self.assertEqual(old_batch("Größte Hits 2"), "Größte Hits 2")


if __name__ == "__main__":
    unittest.main()
