#!/usr/bin/env python3
"""Milkdrop-Presets auf Wunsch (card 93611f35, Olafs Entscheidung 08.10.): LiDio liefert keine Presets mehr mit – sie stehen
bei projectM unter keiner ausdrücklichen Lizenz. Die App lädt sie erst auf Tipp von github.com (ein fester Commit als ZIP),
prüft die SHA-256 des ZIP und jeder Datei und behält nur diese Auswahl. Dieses Werkzeug schreibt die Auswahl:
shared/milkdrop/auswahl.json (Android: Asset, Ubuntu: liest sie direkt).

    tools/milkdrop-auswahl.py <presets.zip> <ordner mit der Auswahl>   # z. B. ein Ordner aus tools/pick-presets.py

Die Auswahl wird per Inhalt (SHA-256) im ZIP gesucht – fehlt eine Datei dort, bricht das Werkzeug ab."""

import hashlib
import json
import os
import sys
import zipfile
from pathlib import Path

COMMIT = "0180df21f5e0bd39b9060cc5de420ed2f1f9e509"   # projectM-visualizer/presets-cream-of-the-crop, master vom 09.10.2025
URL = f"https://github.com/projectM-visualizer/presets-cream-of-the-crop/archive/{COMMIT}.zip"
OUT = Path(__file__).resolve().parents[1] / "shared" / "milkdrop" / "auswahl.json"


def main(zip_path, folder):
    raw = Path(zip_path).read_bytes()
    archive = zipfile.ZipFile(zip_path)
    by_hash = {}
    for info in archive.infolist():
        if info.filename.endswith(".milk"):
            by_hash.setdefault(hashlib.sha256(archive.read(info)).hexdigest(), info.filename)
    notice = next(archive.read(i).decode("utf-8") for i in archive.infolist() if i.filename.endswith("/LICENSE.md"))
    presets = []
    for category in sorted(os.listdir(folder)):
        for name in sorted(os.listdir(os.path.join(folder, category))):
            digest = hashlib.sha256(Path(folder, category, name).read_bytes()).hexdigest()
            if digest not in by_hash:
                sys.exit(f"Nicht im ZIP: {category}/{name}")
            presets.append({"path": by_hash[digest], "target": f"{category}/{name}", "sha256": digest,
                            "bytes": Path(folder, category, name).stat().st_size})
    data = {"source": "projectM-visualizer/presets-cream-of-the-crop", "commit": COMMIT, "url": URL,
            "zip_sha256": hashlib.sha256(raw).hexdigest(), "zip_bytes": len(raw), "notice": notice.strip(), "presets": presets}
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{OUT}: {len(presets)} Presets, {sum(p['bytes'] for p in presets) // 1024} KB, ZIP {len(raw) // 1048576} MB")


if __name__ == "__main__":
    main(*sys.argv[1:3])
