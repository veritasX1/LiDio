#!/usr/bin/env python3
"""Rechtliches (card 93f6a101 – Michelle: LiDio liefert LGPL-/GPL-Teile ohne Nennung): baut shared/lizenzen/lizenzen.json
wie LiMail und LiCal – LiDio selbst, was die öffentliche App mitliefert, und was sie unter Ubuntu vom System nutzt, jeweils
mit Lizenz und vollem Text. Android zeigt es unter Einstellungen › Lizenzen, Ubuntu im Info-Dialog unter „Rechtliches“.

    python3 tools/lizenzen.py

Texte: /usr/share/common-licenses (GPL-3, LGPL-2.1, Apache-2.0), die Schrift-Lizenzen in linux/data/fonts, die Kopfzeilen
der Bibliotheken unten. Nur die öffentliche App – die privaten Teile (src/privat) stehen hier nie. Neue Bibliothek: unten
eintragen, Skript laufen lassen, Datei committen."""

import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "shared" / "lizenzen" / "lizenzen.json"
FONTS = ROOT / "linux" / "data" / "fonts"
COMMON = Path("/usr/share/common-licenses")

# Card 93611f35 (Olaf 08.10.): not shipped – loaded on request from projectM; the text is projectM's own notice, word for word.
PRESETS = ("Milkdrop-Presets (auf Wunsch geladen)", "projectM cream of the crop", "ohne ausdrückliche Lizenz", "Presets",
           "Bilder für Milkdrop, erst nach Hinweis von github.com geladen")
# Michelle 11.11.: the Winamp skins come the same way – not shipped (but LiDio's own), loaded from the Skin Museum when chosen.
SKINS = ("Winamp-Skins (auf Wunsch geladen)", "Winamp Skin Museum", "je Skin verschieden", "Skins",
         "Aussehen des Winamp-Modus, erst nach Auswahl von skins.webamp.org geladen")

# Name, Version, Lizenz (SPDX), Text-Schlüssel ("" = kein Text, Systempaket), Verwendung
ANDROID = [
    ("FFmpeg (eigener Build, nur Audio)", "7.1.2", "LGPL-2.1-or-later", "FFmpeg", "Seltene Formate wie WMA, APE, WavPack, DSD im Original abspielen"),
    ("FFmpeg-Decoder für Media3 (Jellyfin)", "1.9.0+1", "GPL-3.0", "GPL-3", "Ton-Formate, die das Telefon selbst nicht kann (AC3, DTS, ALAC …)"),
    ("Sonivox", "e3213f7", "Apache-2.0", "Sonivox", "MIDI-Dateien abspielen"),
    ("projectM", "4.1.7", "LGPL-2.1-or-later", "projectM", "Milkdrop-Visualisierung"),
    ("AndroidX Media3 (ExoPlayer, Session)", "1.9.0", "Apache-2.0", "Apache-2.0", "Wiedergabe im Hintergrund"),
    ("Haze", "1.5.4", "Apache-2.0", "Apache-2.0", "Unschärfe unter der oberen Leiste"),
    ("LiMaterial (LiSoftware)", "dd03d17", "GPL-3.0-or-later", "LiMaterial", "Liquid Glass der Bedienelemente wie auf dem Home-Bildschirm (mit Werten aus Liquidum und liquid-glass-studio, MIT, und Shadern aus Kyants AndroidLiquidGlass, Apache-2.0)"),
    ("Android Jetpack (androidx.*, Compose)", "BOM 2024.09.03", "Apache-2.0", "Apache-2.0", "Oberfläche"),
    ("Kotlin", "2.0.21", "Apache-2.0", "Apache-2.0", "Programmiersprache"),
    ("Inter", "", "OFL-1.1", "Inter", "Schrift der App"),
    ("Caveat", "", "OFL-1.1", "Caveat", "Handschrift auf Mixtape-Hüllen"),
    PRESETS,
    SKINS,
]
SHIPPED = [
    ("Caveat", "", "OFL-1.1", "Caveat", "Handschrift auf Mixtape-Hüllen (mitgeliefert)"),
    ("projectM", "4.1.7", "LGPL-2.1-or-later", "projectM", "Milkdrop-Visualisierung (bei der Installation aus dem Quelltext gebaut)"),
    PRESETS,
    SKINS,
]
UBUNTU = [
    ("GTK 4, libadwaita, GLib, Pango, GdkPixbuf", "Ubuntu", "LGPL-2.1-or-later", "", "Oberfläche (Ubuntu-Pakete, nicht mitgeliefert)"),
    ("GStreamer", "Ubuntu", "LGPL-2.1-or-later", "", "Wiedergabe und Equalizer (Ubuntu-Pakete)"),
    ("Graphene", "Ubuntu", "MIT", "", "Grafik der Oberfläche (Ubuntu-Paket)"),
    ("PyGObject, pycairo", "Ubuntu", "LGPL-2.1-or-later", "", "Python-Anbindung (Ubuntu-Pakete)"),
    ("Mutagen", "Ubuntu", "GPL-2.0-or-later", "", "Titelangaben lokaler Musikdateien lesen (Ubuntu-Paket)"),
    ("Python 3", "Ubuntu", "PSF-2.0", "", "Programmiersprache (Ubuntu-Paket)"),
    ("libsecret", "Ubuntu", "LGPL-2.1-or-later", "", "Server-Zugang im GNOME-Schlüsselbund (Ubuntu-Paket)"),
]
NOTICES = {
    "FFmpeg": "FFmpeg – Copyright (c) the FFmpeg developers (https://ffmpeg.org). LiDio baut daraus eine kleine Audio-Fassung "
              "ohne Netz und ohne GPL-Teile (configure: „License: LGPL version 2.1 or later“).",
    "projectM": "projectM – Milkdrop-esque visualisation SDK. Copyright (C) 2003–2024 projectM Team (https://github.com/projectM-visualizer/projectm).",
    "Sonivox": "Copyright (c) 2004-2006 Sonic Network Inc. (https://github.com/pedrolcl/sonivox)",
}


def reflow(text):
    """Calm paragraphs like iOS „Rechtliches“ (as in LiCal): hard line breaks inside a paragraph become spaces, separator
    lines go; headings (ALL CAPS or centred) and list items start their own line, the lines below an item join it."""
    out, para = [], []
    def flush():
        if para:
            out.append(" ".join(para))
            para.clear()
    def blank():
        flush()
        if out and out[-1]:
            out.append("")
    for line in text.splitlines():
        stripped = line.strip()
        indent = len(line) - len(line.lstrip())
        letters = [c for c in stripped if c.isalpha()]
        if not stripped:
            blank()
        elif re.match(r"^#{1,6}\s", stripped):
            blank(); out.append(stripped.lstrip("#").strip()); out.append("")
        elif len(stripped) >= 3 and not set(stripped) - set("-=_*~ "):
            blank()
        elif (letters and all(c.isupper() for c in letters) and len(stripped) <= 80) or (indent >= 8 and len(stripped) <= 60 and not para):
            blank(); out.append(stripped); out.append("")
        elif re.match(r"^([-*•]|\(?[0-9]{1,2}[.)]|\([a-z]{1,3}\))\s", stripped):
            flush(); para.append(stripped)
        else:
            para.append(stripped)
    flush()
    while out and not out[-1]:
        out.pop()
    return re.sub(r"\n{3,}", "\n\n", "\n".join(out)).strip() + "\n"


def presets_notice():
    """projectM's notice for the preset pack (from shared/milkdrop/auswahl.json, tools/milkdrop-auswahl.py), word for word."""
    choice = json.loads((ROOT / "shared" / "milkdrop" / "auswahl.json").read_text(encoding="utf-8"))
    return (f"Nicht in LiDio enthalten. Auf Wunsch lädt LiDio {len(choice['presets'])} Presets aus {choice['source']} "
            f"(Commit {choice['commit'][:12]}) direkt von github.com und prüft jede Datei (SHA-256).\n\n"
            f"Hinweis von projectM (LICENSE.md, wörtlich):\n\n{choice['notice']}")


def main():
    lgpl = (COMMON / "LGPL-2.1").read_text(encoding="utf-8")
    apache = (COMMON / "Apache-2.0").read_text(encoding="utf-8")
    texts = {
        "GPL-3": (COMMON / "GPL-3").read_text(encoding="utf-8"),
        "Apache-2.0": apache,
        "FFmpeg": NOTICES["FFmpeg"] + "\n\n" + lgpl,
        "projectM": NOTICES["projectM"] + "\n\n" + lgpl,
        "Sonivox": NOTICES["Sonivox"] + "\n\n" + apache,
        "LiMaterial": (ROOT.parent / "LiMaterial" / "NOTICE").read_text(encoding="utf-8"),
        "Inter": (FONTS / "OFL-Inter.txt").read_text(encoding="utf-8"),
        "Caveat": (FONTS / "OFL-Caveat.txt").read_text(encoding="utf-8"),
        "Presets": presets_notice(),
        "Skins": "Nicht in LiDio enthalten (außer LiDios eigenem Skin). Auf Wunsch lädt LiDio einzelne Winamp-2-Skins aus dem Winamp "
                 "Skin Museum (https://skins.webamp.org, Jordan Eldredge) – nur solange die Skin-Auswahl offen ist und nur den gewählten. "
                 "Die Skins stammen von ihren jeweiligen Gestalterinnen und Gestaltern; ihre Lizenzen sind je Skin verschieden, oft ohne "
                 "ausdrückliche Angabe. LiDio verändert und verbreitet sie nicht.",
    }
    texts = {name: reflow(text) for name, text in texts.items()}
    entry = lambda e: dict(zip(("name", "version", "license", "text", "use"), e))
    data = {
        "app": {"name": "LiDio", "license": "GPL-3.0-or-later", "text": "GPL-3", "copyright": "© 2026 LiSoftware"},
        "android": [entry(e) for e in ANDROID],
        "ubuntu": [entry(e) for e in SHIPPED + UBUNTU],
        "texts": texts,
    }
    for lib in data["android"] + data["ubuntu"]:
        assert not lib["text"] or lib["text"] in texts, lib
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{OUT.relative_to(ROOT)}: {len(data['android'])} Android, {len(data['ubuntu'])} Ubuntu, {len(texts)} Lizenztexte, {OUT.stat().st_size // 1024} KB")


if __name__ == "__main__":
    main()
