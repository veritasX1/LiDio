"""Card cfbba4ad, point 14 (Apple Music „Lautstärke anpassen“ / Sound Check): every title at the same loudness.

EBU R 128 / ITU-R BS.1770 integrated loudness, measured as libebur128 does – the same numbers as the Android app (Dsp.kt,
LoudnessMeter): K-weighting (a high shelf near 1.7 kHz, a high pass at 38 Hz; GStreamer's audioiirfilter does it in the player),
400 ms blocks every 100 ms (the level element hands the 100 ms pieces), a gate at −70 LUFS and one 10 LU below their mean.
What was heard of a title is remembered, so the next time it is right from its first second."""
import json, math, os, sys, threading, time

TARGET_LUFS = -14.0          # as YouTube and most streaming services
MAX_UP_DB = 6.0
MAX_DOWN_DB = -12.0
FLOOR = -70.0
BINS = 800                   # 0.1 LU per bin, −70…+10 LUFS
MAX_TITLES = 20_000


def note(key, step, **fields):
    """Michelle 13.11.: one line per step under „LiDioLautheit“ on stderr – start, messen (every 5 s), ende – with the running
    number n of „LiDioNetz“ (by the title's id), never the title."""
    from . import netlog
    try:
        n = netlog.number(key.rsplit(":", 1)[-1]) if key else 0
        text = "".join(f" {k}={round(v, 1) if isinstance(v, float) else ('-' if v is None else v)}" for k, v in fields.items())
        print(f"LiDioLautheit {step} n={n}{text} t={int(time.monotonic() * 1000)}", file=sys.stderr, flush=True)
    except OSError:
        pass


def first_hearing_db(meter):
    """The gain for a title heard for the first time: towards its loudness so far, but never so far up that the moment now
    (400 ms) would come out more than 3 dB over the target (Michelle 13.11., PUR „Bleib mir“: a quiet beginning, then the loud part boosted)."""
    if meter.seconds < 3:
        return 0.0
    t = sound_check_db(meter.integrated())
    short = meter.momentary()
    if not math.isnan(short):
        t = min(t, TARGET_LUFS + 3 - short)
    return max(MAX_DOWN_DB, min(MAX_UP_DB, t))


def sound_check_db(lufs):
    """The gain in dB for a title of this loudness (0 while unknown)."""
    if lufs is None or math.isnan(lufs):
        return 0.0
    return max(MAX_DOWN_DB, min(MAX_UP_DB, TARGET_LUFS - lufs))


def k_weighting(rate):
    """((b, a) of the shelf, (b, a) of the high pass) for this sample rate – libebur128's numbers."""
    k = math.tan(math.pi * 1681.974450955533 / rate); q = 0.7071752369554196
    vh = 10 ** (3.999843853973347 / 20); vb = vh ** 0.4996667741545416
    a0 = 1 + k / q + k * k
    shelf = ([(vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0],
             [1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0])
    k = math.tan(math.pi * 38.13547087602444 / rate); q = 0.5003270373238773
    a0 = 1 + k / q + k * k
    high = ([1.0, -2.0, 1.0], [1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0])
    return shelf, high


def energy_of(rms_db, channels=None):
    """The 100 ms piece's energy from the level element's rms per channel (dB of the K-weighted signal). With 6 channels the
    LFE (4th) does not count and the surrounds count 1.41 times, as BS.1770 says."""
    n = len(rms_db)
    e = 0.0
    for i, db in enumerate(rms_db):
        if n == 6 and i == 3:
            continue
        e += (10 ** (db / 10) if db > -200 else 0.0) * (1.41 if n == 6 and i >= 4 else 1.0)
    return e


class Meter:
    """The loudness of one title so far, from 100 ms pieces of K-weighted energy (sum over the channels of the mean square)."""

    def __init__(self):
        self.reset()

    def reset(self):
        self.subs = []
        self.energy = [0.0] * BINS
        self.count = [0] * BINS
        self.blocks = 0
        self.recent = []             # the last 3 s of blocks, gated or not

    @property
    def seconds(self):
        """Seconds of the title that counted (blocks above −70 LUFS, 0.1 s each)."""
        return self.blocks / 10.0

    def add(self, energy):
        self.subs.append(energy)
        if len(self.subs) > 4:
            self.subs.pop(0)
        if len(self.subs) < 4:
            return
        e = sum(self.subs) / 4
        self.recent.append(e)
        if len(self.recent) > 30:
            self.recent.pop(0)
        l = -0.691 + 10 * math.log10(max(e, 1e-12))
        if l < FLOOR:
            return
        b = max(0, min(BINS - 1, int((l - FLOOR) * 10)))
        self.energy[b] += e; self.count[b] += 1; self.blocks += 1

    def momentary(self):
        """Loudness of the last 400 ms block (EBU momentary), NaN before the first one. (The 3 s short-term was too slow: a loud
        part came boosted for 2 s before it showed.)"""
        if not self.recent:
            return float("nan")
        return -0.691 + 10 * math.log10(max(self.recent[-1], 1e-12))

    def integrated(self):
        """LUFS so far (NaN while nothing counted)."""
        if not self.blocks:
            return float("nan")
        relative = -0.691 + 10 * math.log10(sum(self.energy) / self.blocks) - 10
        start = max(0, min(BINS - 1, int((relative - FLOOR) * 10)))
        e = sum(self.energy[start:]); n = sum(self.count[start:])
        return float("nan") if not n else -0.691 + 10 * math.log10(e / n)


class Store:
    """The measured loudness per title (key → [LUFS, seconds measured]), kept in ~/.local/share/lidio/lautheit.json."""

    def __init__(self, path=None):
        base = os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share")
        self.path = path or os.path.join(base, "lidio", "lautheit.json")
        self.titles = {}
        self._lock = threading.Lock()
        try:
            with open(self.path) as f:
                self.titles = {k: v for k, v in json.load(f).items() if isinstance(v, list) and len(v) == 2}
        except (OSError, ValueError):
            pass
        self.changed = False

    def get(self, key):
        v = self.titles.get(key) if key else None
        return v[0] if v else None

    def measured(self, key, lufs, seconds):
        if not key or math.isnan(lufs):
            return
        old = self.titles.get(key)
        if old and old[1] > seconds + 1:
            return                      # a longer hearing already knows better (a seek heard only a part)
        with self._lock:
            self.titles[key] = [round(lufs, 2), round(seconds, 1)]
            while len(self.titles) > MAX_TITLES:
                self.titles.pop(next(iter(self.titles)))
        self.changed = True

    def save(self):
        if not self.changed:
            return
        self.changed = False
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        with self._lock:
            data = dict(self.titles)
        with open(self.path + ".neu", "w") as f:
            json.dump(data, f)
        os.replace(self.path + ".neu", self.path)
