"""Card 7a5f8454 (Olaf 18.11.2026): a playlist or an album onto a CD – Audio-CD (with CD-Text), MP3-CD, Data-CD.

Like Apple Music's „Burn Playlist to Disc“. Nothing but the own server (or the copies on this computer) is asked; no CDDB.

- The burner is asked what it can, by MMC GET CONFIGURATION – never by its name: feature 002Eh „CD Mastering“ bit SAO
  (disc-at-once, gapless) and bit R-W, feature 002Dh „CD Track at Once“ bit RW-Subcode. The R-W bits are only a hint: Olaf's
  Panasonic VW-BN1 reports them as „no“ and still wrote CD-Text that read back exactly (Michelle 18.11.). So CD-Text stays on
  unless this very drive (its serial number) has shown that it cannot; every CD-Text burn is read back and the result kept.
  No probe by `cdrdao simulate` before burning (tried 18.11.): afterwards the drive takes the blank for written until the
  tray is reloaded – cdrdao ejects it, and a slim drive like the VW-BN1 cannot pull it in again, so the real burn would fail
  until someone pushes the tray in. cdrdao itself refuses CD-Text it cannot write before the lead-in (then: once more without).
- Audio-CD: every title decoded by GStreamer to 44.1 kHz/16 bit WAV, measured on the way (BS.1770 as the player does) for
  „Lautstärke anpassen“, written disc-at-once by cdrdao from a TOC file with the pauses and the CD-Text. Afterwards the
  CD-Text is read back (READ TOC format 5) and compared.
- MP3-CD / Data-CD: xorriso writes an ISO 9660 + Joliet + Rock Ridge disc; other formats become MP3 (lamemp3enc) with tags.
- In-between files only in ~/.cache/lidio/brennen/<job>, deleted afterwards (also when cancelled).
"""

import ctypes
import fcntl
import glob
import math
import os
import re
import shutil
import signal
import subprocess
import threading
import time
import urllib.request
from dataclasses import dataclass, field

AUDIO_MAX_S = 79 * 60 + 57          # 80-min CD-R, as Apple Music counts it
DATA_MAX_B = 700 * 1024 * 1024
SG_IO = 0x2285
CDROMEJECT = 0x5309
PROFILE = {0x08: "cd-rom", 0x09: "cd-r", 0x0A: "cd-rw"}


# ---------- asking the drive (SCSI MMC through SG_IO) ----------

class _SgIoHdr(ctypes.Structure):
    _fields_ = [("interface_id", ctypes.c_int), ("dxfer_direction", ctypes.c_int), ("cmd_len", ctypes.c_ubyte),
                ("mx_sb_len", ctypes.c_ubyte), ("iovec_count", ctypes.c_ushort), ("dxfer_len", ctypes.c_uint),
                ("dxferp", ctypes.c_void_p), ("cmdp", ctypes.c_void_p), ("sbp", ctypes.c_void_p), ("timeout", ctypes.c_uint),
                ("flags", ctypes.c_uint), ("pack_id", ctypes.c_int), ("usr_ptr", ctypes.c_void_p), ("status", ctypes.c_ubyte),
                ("masked_status", ctypes.c_ubyte), ("msg_status", ctypes.c_ubyte), ("sb_len_wr", ctypes.c_ubyte),
                ("host_status", ctypes.c_ushort), ("driver_status", ctypes.c_ushort), ("resid", ctypes.c_int),
                ("duration", ctypes.c_uint), ("info", ctypes.c_uint)]


def scsi(dev, cdb, length, timeout_ms=10000):
    """One MMC command reading [length] bytes. None when the drive refuses (sense) or cannot be opened."""
    try:
        fd = os.open(dev, os.O_RDONLY | os.O_NONBLOCK)
    except OSError:
        return None
    try:
        buf = ctypes.create_string_buffer(length)
        cmd = (ctypes.c_ubyte * len(cdb))(*cdb)
        sense = ctypes.create_string_buffer(32)
        h = _SgIoHdr(interface_id=ord("S"), dxfer_direction=-3, cmd_len=len(cdb), mx_sb_len=32, dxfer_len=length,
                     dxferp=ctypes.cast(buf, ctypes.c_void_p), cmdp=ctypes.cast(cmd, ctypes.c_void_p),
                     sbp=ctypes.cast(sense, ctypes.c_void_p), timeout=timeout_ms)
        fcntl.ioctl(fd, SG_IO, h)
        if h.status != 0 or h.host_status != 0 or (h.driver_status & 0x0F) != 0:
            return None
        return buf.raw[:max(0, length - h.resid)]
    except OSError:
        return None
    finally:
        os.close(fd)


def feature(dev, code):
    """(current profile, the feature's data bytes or None) by GET CONFIGURATION, RT=2 (just this feature)."""
    r = scsi(dev, [0x46, 0x02, code >> 8, code & 0xFF, 0, 0, 0, 0x01, 0x00, 0], 256)
    if not r or len(r) < 8:
        return 0, None
    profile = int.from_bytes(r[6:8], "big")
    if len(r) < 12 or int.from_bytes(r[8:10], "big") != code:
        return profile, None
    return profile, r[12:12 + r[11]]


@dataclass
class Faehigkeit:
    """What the burner can (by the MMC features) and what is in it."""
    schreibt_cd: bool = False
    sao: bool = False             # disc-at-once: gapless and CD-Text possible
    cd_text: bool = False         # the drive says it writes the R-W subchannel (only a hint, see above)
    cd_text_bewaehrt: bool | None = None   # this drive's last CD-Text burn read back right (True) / without CD-Text (False)
    seriennummer: str = ""
    testschreiben: bool = False
    medium: str | None = None     # cd-r | cd-rw | cd-rom | None (nothing / something else)
    leer: bool = False
    beschrieben: bool = False     # complete or appendable – a CD-RW must be erased first
    loeschbar: bool = False
    kapazitaet_s: int = AUDIO_MAX_S + 3


def faehigkeit(dev):
    f = Faehigkeit()
    profile, tao = feature(dev, 0x002D)
    _p, mastering = feature(dev, 0x002E)
    f.medium = PROFILE.get(profile)
    if mastering:
        b = mastering[0]
        f.sao, f.cd_text, f.testschreiben = bool(b & 0x20), bool(b & 0x01), bool(b & 0x04)
    if tao:
        f.testschreiben = f.testschreiben or bool(tao[0] & 0x04)
    f.schreibt_cd = bool(mastering or tao)
    f.seriennummer = seriennummer(dev)
    f.cd_text_bewaehrt = erfahrung().get(f.seriennummer, {}).get("cd_text")
    d = scsi(dev, [0x51, 0, 0, 0, 0, 0, 0, 0, 34, 0], 34)
    if d and len(d) >= 24 and f.medium in ("cd-r", "cd-rw"):
        status = d[2] & 0x03
        f.leer, f.beschrieben, f.loeschbar = status == 0, status in (1, 2), bool(d[2] & 0x10)
        m, s, fr = d[21], d[22], d[23]          # last possible lead-out start (ATIP), MSF
        if m and m < 100:
            f.kapazitaet_s = m * 60 + s + fr // 75 - 2
    return f


def seriennummer(dev):
    try:
        r = subprocess.run(["udevadm", "info", "-q", "property", dev], capture_output=True, text=True, timeout=5)
        return next((z.split("=", 1)[1] for z in r.stdout.splitlines() if z.startswith("ID_SERIAL=")), dev)
    except (OSError, subprocess.SubprocessError):
        return dev


def _erfahrung_pfad():
    base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
    return os.path.join(base, "lidio", "brenner.json")


def erfahrung():
    """What each drive (by serial number) has shown: {serial: {"cd_text": bool}}."""
    import json
    try:
        with open(_erfahrung_pfad()) as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def merken(serial, **was):
    import json
    d = erfahrung()
    d.setdefault(serial, {}).update(was)
    os.makedirs(os.path.dirname(_erfahrung_pfad()), exist_ok=True)
    with open(_erfahrung_pfad() + ".teil", "w") as f:
        json.dump(d, f)
    os.replace(_erfahrung_pfad() + ".teil", _erfahrung_pfad())


def cd_text_moeglich(f):
    """Offer CD-Text? Yes unless this drive has shown it cannot."""
    return f.cd_text_bewaehrt is not False


def laufwerke():
    """[(device, name)] of the optical drives."""
    aus = []
    for dev in sorted(glob.glob("/dev/sr[0-9]*")):
        base = f"/sys/block/{os.path.basename(dev)}/device/"
        try:
            name = " ".join(open(base + n).read().strip() for n in ("vendor", "model"))
        except OSError:
            name = os.path.basename(dev)
        aus.append((dev, " ".join(name.split()) or dev))
    return aus


def cd_text_lesen(dev):
    """[(title, performer)] – index 0 is the disc, then the tracks. [] when the disc has no CD-Text (or the drive cannot read it)."""
    r = scsi(dev, [0x43, 0x02, 0x05, 0, 0, 0, 0, 0xFF, 0xFC, 0], 0xFFFC, 20000)
    if not r or len(r) < 4:
        return []
    n = min(len(r) - 4, int.from_bytes(r[0:2], "big") - 2)
    texts = {0x80: {}, 0x81: {}}
    for i in range(4, 4 + n - n % 18, 18):
        typ, track, block = r[i], r[i + 1] & 0x7F, (r[i + 3] >> 4) & 0x07
        if typ not in texts or block != 0:
            continue
        for b in r[i + 4:i + 16]:
            if b == 0:
                track += 1
                continue
            texts[typ][track] = texts[typ].get(track, b"") + bytes([b])
    tracks = sorted(set(texts[0x80]) | set(texts[0x81]))
    if not tracks:
        return []
    # A lone TAB (0x09) means „the same as the track before“ – drives write it for repeated titles (Michelle 18.11.: all
    # „Seite umdrehen“ silence tracks of a cassette CD read back as different)
    for typ in texts:
        for t in range(1, max(tracks) + 1):
            if texts[typ].get(t) == b"\t":
                texts[typ][t] = texts[typ].get(t - 1, b"")
    dec = lambda b: b.decode("latin-1")
    return [(dec(texts[0x80].get(t, b"")), dec(texts[0x81].get(t, b""))) for t in range(0, max(tracks) + 1)]


def auswerfen(dev):
    try:
        fd = os.open(dev, os.O_RDONLY | os.O_NONBLOCK)
        try:
            fcntl.ioctl(fd, CDROMEJECT)
        finally:
            os.close(fd)
    except OSError:
        pass


def werkzeug():
    """What is missing to burn: ([] when all is there)."""
    return [p for p in ("cdrdao", "xorriso") if not shutil.which(p)]


# ---------- planning ----------

def verteilen(tracks, format_, pause_s=2, groesse=None, kapazitaet_s=AUDIO_MAX_S):
    """The titles over as many discs as needed, in order (like Apple Music: „auf mehrere Discs verteilen“).
    Audio: by length plus pauses; MP3/Data: by file size ([groesse](track) in bytes, estimated if unknown)."""
    discs, jetzt, summe = [], [], 0
    for t in tracks:
        if format_ == "audio":
            mass, grenze = (t.duration or 0) + (pause_s if jetzt else 2), kapazitaet_s
        else:
            mass, grenze = (groesse(t) if groesse else 0) or (t.duration or 240) * 40_000, DATA_MAX_B
        if jetzt and summe + mass > grenze:
            discs.append(jetzt)
            jetzt, summe = [], 0
            mass = (t.duration or 0) + 2 if format_ == "audio" else mass
        jetzt.append(t)
        summe += mass
    if jetzt:
        discs.append(jetzt)
    return discs


def dauer(tracks, pause_s=2):
    return sum(t.duration or 0 for t in tracks) + pause_s * max(0, len(tracks) - 1) + 2


# ---------- CD-Text / TOC ----------

def _latin1(text, laenge=160):
    """CD-Text is ISO 8859-1: what it cannot hold becomes its nearest letters, quotes and backslashes escaped for the TOC."""
    import unicodedata
    ersatz = {"„": '"', "“": '"', "”": '"', "‚": "'", "‘": "'", "’": "'", "–": "-", "—": "-", "…": "...", "€": "EUR"}
    t = "".join(ersatz.get(c, c) for c in (text or ""))
    t = "".join(c if c.encode("latin-1", "ignore") else unicodedata.normalize("NFKD", c).encode("latin-1", "ignore").decode("latin-1")
                for c in t)
    t = " ".join(t.split())[:laenge]
    return t.replace("\\", "\\\\").replace('"', '\\"')


def toc(titel, interpret, eintraege, pause_s, cd_text=True):
    """cdrdao TOC: eintraege = [(wav path, title, performer)]. cdrdao refuses CD-Text with an empty field (Michelle 18.11.:
    „PERFORMER field not defined for all tracks“ – the silence track had none): empty becomes the disc's performer, a title
    „Titel n“, the disc's name „LiDio“."""
    interpret = (interpret or "").strip() or "LiDio"
    titel = (titel or "").strip() or "LiDio"
    eintraege = [(w, (t or "").strip() or f"Titel {i + 1}", (p or "").strip() or interpret) for i, (w, t, p) in enumerate(eintraege)]
    zeilen = ["CD_DA", ""]
    if cd_text:
        zeilen += ["CD_TEXT {", "  LANGUAGE_MAP { 0 : EN }", "  LANGUAGE 0 {",
                   f'    TITLE "{_latin1(titel)}"', f'    PERFORMER "{_latin1(interpret)}"', "  }", "}", ""]
    for i, (wav, t, p) in enumerate(eintraege):
        zeilen.append("TRACK AUDIO")
        if cd_text:
            zeilen += ["CD_TEXT {", "  LANGUAGE 0 {", f'    TITLE "{_latin1(t)}"', f'    PERFORMER "{_latin1(p)}"', "  }", "}"]
        if i > 0 and pause_s:
            zeilen.append(f"PREGAP 0:{pause_s}:0")
        zeilen += [f'FILE "{wav}" 0', ""]
    return "\n".join(zeilen) + "\n"


def dateiname(nummer, t, endung):
    name = f"{nummer:02d} {t.artist} – {t.title}" if t.artist else f"{nummer:02d} {t.title}"
    return re.sub(r'[\\/:*?"<>|\x00-\x1f]+', "_", name).strip(" .")[:120] + endung


# ---------- the job ----------

@dataclass
class Auftrag:
    dev: str
    format_: str                    # audio | mp3 | daten
    tracks: list
    titel: str                      # album or playlist name (CD-Text, volume name)
    interpret: str                  # the disc's performer (album artist or „Verschiedene“)
    pause_s: int = 2
    lautstaerke: bool = False
    cd_text: bool = True
    tempo: int = 0                  # 0 = as fast as possible
    simulieren: bool = False        # test write (laser off) – only for tests, LIDIO_BRENNEN_TEST=1
    seriennummer: str = ""
    cd_titel: list | None = None    # CD-Text title per track instead of the song's (cassette: „A1 …“, „B1 …“)
    ohne_cd_text: bool = False      # set when cdrdao refused the CD-Text and the disc was written without
    anteil: float = 0.0
    text: str = ""
    restzeit: float | None = None
    fehler: str | None = None
    abweichung: list = field(default_factory=list)
    fertig: bool = False


class Brenner:
    """Runs one [Auftrag] in a thread; [melden](auftrag) is called (from that thread) whenever something changed."""

    def __init__(self, auftrag, quelle, melden, cache=None):
        self.a = auftrag
        self.quelle = quelle            # (track) -> local file path (downloads it if needed, into the given folder)
        self.melden = melden
        base = cache or os.path.join(os.environ.get("XDG_CACHE_HOME") or os.path.expanduser("~/.cache"), "lidio", "brennen")
        self.ordner = os.path.join(base, f"{os.getpid()}-{int(time.time())}")
        self._abbruch = threading.Event()
        self._proc = None

    def starten(self):
        threading.Thread(target=self._laufen, name="brennen", daemon=True).start()

    def abbrechen(self):
        self._abbruch.set()
        p = self._proc
        if p and p.poll() is None:
            try:
                p.send_signal(signal.SIGINT)        # cdrdao/xorriso finish cleanly (the CD-R may be unusable then)
            except OSError:
                pass

    def _stand(self, anteil=None, text=None, rest=None):
        if anteil is not None:
            self.a.anteil = max(0.0, min(1.0, anteil))
        if text is not None:
            self.a.text = text
        self.a.restzeit = rest
        self.melden(self.a)

    def _laufen(self):
        from .i18n import _
        os.makedirs(self.ordner, exist_ok=True)
        try:
            if self.a.format_ == "audio":
                self._audio()
            else:
                self._daten()
            if self._abbruch.is_set():
                self.a.fehler = _("Abgebrochen.")
        except Abbruch:
            self.a.fehler = _("Abgebrochen.")
        except Exception as e:      # noqa: BLE001 – shown in the sheet, never a crash
            self.a.fehler = str(e) or type(e).__name__
        finally:
            shutil.rmtree(self.ordner, ignore_errors=True)
            self.a.fertig = True
            self.melden(self.a)

    def _pruefen(self):
        if self._abbruch.is_set():
            raise Abbruch()

    # -- audio --

    def _audio(self):
        from .i18n import _
        n = len(self.a.tracks)
        eintraege = []
        for i, t in enumerate(self.a.tracks):
            self._pruefen()
            self._stand(0.4 * i / n, _("Titel {n} von {total} wird vorbereitet …", n=i + 1, total=n))
            wav = os.path.join(self.ordner, f"{i + 1:02d}.wav")
            name = self.a.cd_titel[i] if self.a.cd_titel else t.title
            if isinstance(t, Stille):
                # Card dd6a3d1c: silence up to the end of side A – the dubbing runs in one go
                stille_wav(wav, t.duration)
                eintraege.append((wav, name, ""))
                continue
            src = self.quelle(t, self.ordner)
            lufs, spitze = dekodieren(src, wav)
            if self.a.lautstaerke:
                from .loudness import sound_check_db
                db = min(sound_check_db(lufs), -1.0 - spitze) if spitze is not None else sound_check_db(lufs)
                if abs(db) >= 0.1:
                    angleichen(wav, db)
            eintraege.append((wav, name, t.artist))
        self._pruefen()
        pfad = os.path.join(self.ordner, "cd.toc")
        with open(pfad, "w", encoding="utf-8") as f:   # cdrdao 1.2.5+ reads UTF-8 and writes ISO 8859-1
            f.write(toc(self.a.titel, self.a.interpret, eintraege, self.a.pause_s, self.a.cd_text))
        args = cdrdao_befehl(self.a, pfad, self.a.cd_text)
        try:
            self._ausfuehren(args, 0.4, _("Die CD wird gebrannt …"), muster=re.compile(r"Wrote (\d+) of (\d+) MB"))
        except CdTextAbgelehnt:
            # cdrdao refuses before the lead-in is written – the disc is untouched: once more without CD-Text
            with open(pfad, "w", encoding="utf-8") as f:   # cdrdao 1.2.5+ reads UTF-8 and writes ISO 8859-1
                f.write(toc(self.a.titel, self.a.interpret, eintraege, self.a.pause_s, False))
            self.a.cd_text, self.a.ohne_cd_text = False, True
            if self.a.seriennummer:
                merken(self.a.seriennummer, cd_text=False)
            self._ausfuehren(cdrdao_befehl(self.a, pfad, False), 0.4, _("Die CD wird ohne CD-Text gebrannt …"),
                             muster=re.compile(r"Wrote (\d+) of (\d+) MB"))
        self._pruefen()
        if self.a.cd_text and not self.a.simulieren:
            self._stand(0.98, _("CD-Text wird geprüft …"))
            time.sleep(2)
            gelesen = cd_text_lesen(self.a.dev)
            soll = [(self.a.titel, self.a.interpret)] + [(e[1], e[2]) for e in eintraege]
            norm = lambda s: _latin1(s).replace('\\"', '"').replace("\\\\", "\\")
            self.a.abweichung = [i for i, (st, sp) in enumerate(soll)
                                 if i >= len(gelesen) or (norm(st), norm(sp)) != gelesen[i]]
            if self.a.seriennummer:
                # What this drive has shown. Michelle 18.11.: one empty read-back must not lock CD-Text away for good (it can
                # be our mistake, as with the driver options) – „cannot“ only when cdrdao refused, or twice in a row nothing.
                if gelesen:
                    merken(self.a.seriennummer, cd_text=True, leer_gelesen=0)
                else:
                    n = erfahrung().get(self.a.seriennummer, {}).get("leer_gelesen", 0) + 1
                    merken(self.a.seriennummer, leer_gelesen=n, **({"cd_text": False} if n >= 2 else {}))
            if not gelesen:
                self.a.ohne_cd_text = True
        if not self.a.simulieren:
            auswerfen(self.a.dev)
        self._stand(1.0, _("Fertig"))

    # -- MP3 / data --

    def _daten(self):
        from .i18n import _
        n = len(self.a.tracks)
        wurzel = os.path.join(self.ordner, "cd")
        os.makedirs(wurzel)
        for i, t in enumerate(self.a.tracks):
            self._pruefen()
            self._stand(0.3 * i / n, _("Titel {n} von {total} wird vorbereitet …", n=i + 1, total=n))
            src = self.quelle(t, self.ordner)
            endung = os.path.splitext(src)[1].lower() or ".mp3"
            if self.a.format_ == "mp3" and endung != ".mp3":
                mp3(src, os.path.join(wurzel, dateiname(i + 1, t, ".mp3")), t, i + 1)
            elif self.a.format_ == "mp3":
                # Michelle 18.11.: car radios show the tags – the copy on the CD gets the library's (the original stays as it is)
                mp3_markieren(src, os.path.join(wurzel, dateiname(i + 1, t, ".mp3")), t, i + 1)
            else:
                ziel = os.path.join(wurzel, dateiname(i + 1, t, endung))
                if src.startswith(self.ordner):
                    os.replace(src, ziel)
                else:
                    shutil.copyfile(src, ziel)
        self._pruefen()
        vol = re.sub(r"[^A-Za-z0-9_]", "_", _latin1(self.a.titel).upper())[:32] or "LIDIO"
        args = ["xorriso", "-abort_on", "FAILURE", "-outdev", self.a.dev, "-blank", "as_needed",
                "-joliet", "on", "-rockridge", "on", "-volid", vol, "-map", wurzel, "/"]
        if self.a.tempo:
            args += ["-speed", f"{self.a.tempo}c"]
        if self.a.simulieren:
            args += ["-dummy", "on"]
        args += ["-commit", "-eject", "all"]
        self._ausfuehren(args, 0.3, _("Die CD wird gebrannt …"), muster=re.compile(r"Writing:\s+\S+\s+([\d.]+)%"), prozent=True)
        self._stand(1.0, _("Fertig"))

    def _ausfuehren(self, args, von, text, muster, prozent=False):
        """Runs the burning tool, maps its progress to [von … 0.97] with a remaining time."""
        from .i18n import _
        self._stand(von, text)
        beginn = None
        self._proc = subprocess.Popen(args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace",
                                      bufsize=1)
        letzte = []
        zeile = ""
        while True:
            c = self._proc.stdout.read(1)
            if not c:
                break
            if c not in "\r\n":
                zeile += c
                continue
            letzte = (letzte + [zeile])[-12:]
            m = muster.search(zeile)
            if m:
                teil = float(m.group(1)) / 100 if prozent else float(m.group(1)) / max(1.0, float(m.group(2)))
                if teil > 0 and beginn is None:
                    beginn = (time.monotonic(), teil)
                rest = None
                if beginn and teil > beginn[1] + 0.01:
                    rest = (time.monotonic() - beginn[0]) / (teil - beginn[1]) * (1 - teil)
                self._stand(von + (0.97 - von) * teil, text, rest)
            zeile = ""
        code = self._proc.wait()
        self._proc = None
        if self._abbruch.is_set():
            raise Abbruch()
        alles = "\n".join(letzte).lower()
        if code != 0 and "cd-text" in alles and ("not supported" in alles or "cannot" in alles) and "lead-in" not in alles:
            raise CdTextAbgelehnt()
        if code != 0:
            # Michelle 18.11.: not just „gescheitert“ – unknown cases say what the tool said
            fehler = next((z.split("ERROR:", 1)[1].strip() for z in reversed(letzte) if "ERROR:" in z), "")
            raise RuntimeError(fehlertext("\n".join(letzte)) or (_("Das Brennen ist gescheitert: {grund}", grund=fehler) if fehler
                                                               else _("Das Brennen ist gescheitert.")))


@dataclass
class Stille:
    """A silent track of [duration] seconds (at least 4 – a CD track's minimum)."""
    duration: int
    id: str = "stille"
    title: str = ""
    artist: str = ""


def stille_wav(wav, sekunden):
    Gst = _gst()
    p = Gst.parse_launch(f"audiotestsrc wave=silence num-buffers={int(sekunden * 44100 / 1024)} samplesperbuffer=1024 ! audioconvert "
                         "! audio/x-raw,format=S16LE,rate=44100,channels=2 ! wavenc ! filesink name=aus")
    p.get_by_name("aus").set_property("location", wav)
    _laufen_lassen(Gst, p)


def cdrdao_befehl(a, toc_pfad, cd_text):
    """Michelle 18.11.: „--driver generic-mmc“ alone means options 0x0000 – no CD-Text. With CD-Text the option 0x10
    (OPT_MMC_CD_TEXT) goes along; without, cdrdao chooses the driver for the drive itself."""
    args = ["cdrdao", "simulate" if a.simulieren else "write", "--device", a.dev, "-n"]
    if cd_text:
        args += ["--driver", "generic-mmc:0x10"]
    if a.tempo:
        args += ["--speed", str(a.tempo)]
    return args + [toc_pfad]


class Abbruch(Exception):
    pass


class CdTextAbgelehnt(Exception):
    """cdrdao refused to write CD-Text with this drive, before writing anything."""


def fehlertext(ausgabe):
    """The burning tool's last words in plain language."""
    from .i18n import _
    a = ausgabe.lower()
    if "no disk" in a or "medium not present" in a or "no media" in a:
        return _("Es liegt kein Rohling im Laufwerk.")
    if "not empty" in a or "not blank" in a or "is not writeable" in a or "closed" in a:
        return _("Die CD ist schon beschrieben. Bitte einen leeren Rohling einlegen.")
    if "too large" in a or "exceeds" in a or "not enough" in a:
        return _("Das passt nicht auf diese CD.")
    if "seems to be written" in a or "reload" in a or "cannot load tray" in a:
        return _("Der Brenner möchte den Rohling neu einlesen. Bitte die Lade einmal öffnen und wieder schließen, dann erneut brennen.")
    if "cd-text" in a:
        return _("Der Brenner hat den CD-Text abgelehnt. Bitte ohne CD-Text noch einmal brennen.")
    if "permission denied" in a or "cannot open" in a:
        return _("Kein Zugriff auf den Brenner.")
    return ""


# ---------- GStreamer: decoding, measuring, adjusting, MP3 ----------

def _gst():
    import gi
    gi.require_version("Gst", "1.0")
    from gi.repository import Gst
    Gst.init(None)
    return Gst


def _laufen_lassen(Gst, pipeline, beim_level=None):
    bus = pipeline.get_bus()
    pipeline.set_state(Gst.State.PLAYING)
    try:
        while True:
            msg = bus.timed_pop_filtered(Gst.CLOCK_TIME_NONE, Gst.MessageType.ERROR | Gst.MessageType.EOS | Gst.MessageType.ELEMENT)
            if msg.type == Gst.MessageType.ERROR:
                raise RuntimeError(msg.parse_error()[0].message)
            if msg.type == Gst.MessageType.EOS:
                return
            s = msg.get_structure()
            if beim_level and s and s.get_name() == "level":
                beim_level(s)
    finally:
        pipeline.set_state(Gst.State.NULL)


def dekodieren(src, wav):
    """src → 44.1 kHz / 16 bit / stereo WAV, measured on the way: (integrated LUFS or None, sample peak in dBFS or None)."""
    from .loudness import Meter, energy_of, k_weighting
    Gst = _gst()
    (b1, a1), (b2, a2) = k_weighting(44100)
    p = Gst.parse_launch(
        f'filesrc name=ein ! decodebin ! audioconvert ! audioresample ! audio/x-raw,format=F32LE,rate=44100,channels=2 ! tee name=t '
        f't. ! queue ! audioconvert ! audio/x-raw,format=S16LE ! wavenc ! filesink name=aus '
        f't. ! queue ! audioiirfilter name=shelf ! audioiirfilter name=hoch '
        f'! level interval=100000000 post-messages=true ! fakesink sync=false')
    p.get_by_name("ein").set_property("location", src)
    p.get_by_name("aus").set_property("location", wav)
    # K-weighting like the player (the coefficients as lists – a launch string cannot carry them)
    p.get_by_name("shelf").set_property("b", b1); p.get_by_name("shelf").set_property("a", a1)
    p.get_by_name("hoch").set_property("b", b2); p.get_by_name("hoch").set_property("a", a2)
    meter, spitze = Meter(), [None]

    def level(s):
        # The peak is taken from the K-weighted signal (the shelf lifts highs by 4 dB at most), so it limits the gain on
        # the safe side without a second pass.
        meter.add(energy_of(list(s.get_value("rms"))))
        pk = max(s.get_value("peak"))
        spitze[0] = pk if spitze[0] is None else max(spitze[0], pk)
    _laufen_lassen(Gst, p, level)
    lufs = meter.integrated()
    return (None if lufs is None or math.isnan(lufs) else lufs), spitze[0]


def angleichen(wav, db):
    """The WAV louder/quieter by [db] (Lautstärke anpassen), through GStreamer's volume."""
    Gst = _gst()
    neu = wav + ".neu.wav"
    p = Gst.parse_launch('filesrc name=ein ! wavparse ! audioconvert ! volume name=v ! audioconvert '
                         '! audio/x-raw,format=S16LE,rate=44100,channels=2 ! wavenc ! filesink name=aus')
    p.get_by_name("ein").set_property("location", wav)
    p.get_by_name("aus").set_property("location", neu)
    p.get_by_name("v").set_property("volume", 10 ** (db / 20))
    _laufen_lassen(Gst, p)
    os.replace(neu, wav)


def mp3(src, ziel, t, nummer):
    """Another format → MP3 (VBR ~190 kbit/s) with ID3 tags from the own library."""
    Gst = _gst()
    p = Gst.parse_launch('filesrc name=ein ! decodebin ! audioconvert ! audioresample ! lamemp3enc target=quality quality=2 '
                         '! taginject name=tags ! id3v2mux ! filesink name=aus')
    p.get_by_name("ein").set_property("location", src)
    p.get_by_name("aus").set_property("location", ziel)
    esc = lambda s: (s or "").replace("\\", "\\\\").replace('"', '\\"')
    tags = [f'title="{esc(t.title)}"', f'artist="{esc(t.artist)}"', f"track-number=(uint){nummer}"]
    if t.album:
        tags.append(f'album="{esc(t.album)}"')
    p.get_by_name("tags").set_property("tags", ",".join(tags))
    _laufen_lassen(Gst, p)


def _tags(t, nummer):
    esc = lambda s: (s or "").replace("\\", "\\\\").replace('"', '\\"')
    tags = [f'title="{esc(t.title)}"', f'artist="{esc(t.artist)}"', f"track-number=(uint){nummer}"]
    if t.album:
        tags.append(f'album="{esc(t.album)}"')
    return ",".join(tags)


def mp3_markieren(src, ziel, t, nummer):
    """An MP3 copied as it is (no new encoding), with ID3 tags from the own library added."""
    Gst = _gst()
    p = Gst.parse_launch("filesrc name=ein ! id3demux ! taginject name=tags ! id3v2mux ! filesink name=aus")
    p.get_by_name("ein").set_property("location", src)
    p.get_by_name("aus").set_property("location", ziel)
    p.get_by_name("tags").set_property("tags", _tags(t, nummer))
    try:
        _laufen_lassen(Gst, p)
    except RuntimeError:
        shutil.copyfile(src, ziel)          # an odd file: then as it was, rather than not at all


def holen(server, offline):
    """The [quelle] for a [Brenner]: the copy on this computer if there is one, else the server's original file."""
    def quelle(t, ordner):
        lokal = offline.path(t) if offline else None
        if lokal and os.path.exists(lokal):
            return lokal
        url = server.download_url(t)
        if url.startswith("file://"):           # a folder source: the file itself
            from urllib.parse import unquote, urlparse
            return unquote(urlparse(url).path)
        req = urllib.request.Request(url)
        with urllib.request.urlopen(req, timeout=60) as r:
            art = (r.headers.get("Content-Type") or "").split(";")[0].strip()
            endung = {"audio/mpeg": ".mp3", "audio/flac": ".flac", "audio/x-flac": ".flac", "audio/mp4": ".m4a",
                      "audio/ogg": ".ogg", "audio/opus": ".opus", "audio/wav": ".wav", "audio/x-wav": ".wav"}.get(art, ".audio")
            ziel = os.path.join(ordner, f"quelle-{abs(hash(t.id))}{endung}")
            with open(ziel, "wb") as f:
                shutil.copyfileobj(r, f, 1024 * 1024)
        return ziel
    return quelle
