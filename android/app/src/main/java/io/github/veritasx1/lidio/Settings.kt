package io.github.veritasx1.lidio

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** LiDio's own settings (not the server's): streaming quality on WLAN and mobile data, like Apple Music's "Audioqualität". */
class Settings(private val context: Context) {
    /** For what needs the app (card ad6de1a3: the Spotify sign-in lives beside the settings). */
    val appContext: Context get() = context.applicationContext
    private val prefs = context.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)
    // The cover switch counts from the first Settings on (the download and the missing titles ask RealCover directly).
    init { RealCover.allowed = prefs.getBoolean("echteCover", true) }

    /** kbit/s, 0 = the original file. Default: original on WLAN, 192 on mobile data (spares the data plan). */
    var wifiBitrate: Int
        get() = prefs.getInt("wlan", 0)
        set(value) { prefs.edit().putInt("wlan", value).apply() }
    var mobileBitrate: Int
        get() = prefs.getInt("mobil", 192)
        set(value) { prefs.edit().putInt("mobil", value).apply() }

    /** Card 4: one copy of the same title (and of the same album) in lists. */
    var hideDuplicates: Boolean
        get() = prefs.getBoolean("duplikate", true)
        set(value) { prefs.edit().putBoolean("duplikate", value).apply() }

    /** Card 561fa339: public playlists – Deezer only when switched on (search words go there), Spotify with one's own app. */
    var deezer: Boolean
        get() = prefs.getBoolean("deezer", false)
        set(value) { prefs.edit().putBoolean("deezer", value).apply() }
    /** Michelle 12.11. (card ac77686d): the real album cover for a title from the internet is asked of Deezer – on from the start
     *  (Olaf 10.11.: „echte cover bitte“), but one can turn it off; then the video's picture stays. */
    var realCovers: Boolean
        get() = prefs.getBoolean("echteCover", true)
        set(value) { prefs.edit().putBoolean("echteCover", value).apply(); RealCover.allowed = value }
    /** Card ad6de1a3 (Olaf: „neben all dem andere auch bei spotify oder deezer anmelden“): the own Deezer profile – its public
     *  playlists show under Playlists. Only the number is kept; Deezer needs no account for public lists. */
    var deezerUser: String
        get() = prefs.getString("deezerProfil", "") ?: ""
        set(value) { prefs.edit().putString("deezerProfil", value.trim()).apply() }
    var spotifyId: String
        get() = prefs.getString("spotifyId", "") ?: ""
        set(value) { prefs.edit().putString("spotifyId", value.trim()).apply() }
    var spotifySecret: String
        get() = prefs.getString("spotifySecret", null)?.let { Vault.open(it) } ?: ""
        set(value) { prefs.edit().putString("spotifySecret", if (value.isBlank()) null else Vault.seal(value.trim())).apply() }

    fun publicSources(): List<PublicPlaylists> = listOfNotNull(
        if (deezer) DeezerPlaylists() else null,
        if (spotifyId.isNotEmpty() && spotifySecret.isNotEmpty()) SpotifyPlaylists(spotifyId, spotifySecret) else null)

    /** Card 3: keep what was heard (fetched completely in the background), up to this many MB; load only on WLAN. */
    /** Michelle 12.11. (Apple Music „Hörverlauf verwenden“, Kompass Privatsphäre): off – nothing heard is remembered here
     *  („Zuletzt gehört“), and the server is not told what was played (play counts, „Zuletzt gespielt“). */
    var useHistory: Boolean
        get() = prefs.getBoolean("hoerverlauf", true)
        set(value) { prefs.edit().putBoolean("hoerverlauf", value).apply() }
    var keepPlayed: Boolean
        get() = prefs.getBoolean("gehoertBehalten", true)
        set(value) { prefs.edit().putBoolean("gehoertBehalten", value).apply() }
    var keepLimitMb: Int
        get() = prefs.getInt("gehoertGrenze", 2048)
        set(value) { prefs.edit().putInt("gehoertGrenze", value).apply() }
    var wifiOnly: Boolean
        get() = prefs.getBoolean("nurWlan", true)
        set(value) { prefs.edit().putBoolean("nurWlan", value).apply() }

    /** Card d894cc42: "Klassisch" (iOS 18 and before) or "Modern" (iOS 26: glass, floating tab bar) – independent of Winamp. */
    var modern: Boolean
        get() = prefs.getBoolean("modern", true)
        set(value) { prefs.edit().putBoolean("modern", value).apply() }

    /** Card 7ac89c11: look for lyrics at LRCLIB when the server has none – LiDio privat by itself; the public LiDio only when
     *  switched on (the title and artist go there). */
    var lyricsOnline: Boolean
        get() = prefs.getBoolean("liedtexteNetz", Variant.PRIVATE)
        set(value) { prefs.edit().putBoolean("liedtexteNetz", value).apply() }

    /** Autoplay ∞ (card 81b01b4a): when the queue ends, similar music goes on – on by default, like Apple Music. */
    var autoplay: Boolean
        get() = prefs.getBoolean("autoplay", true)
        set(value) { prefs.edit().putBoolean("autoplay", value).apply() }

    /** Card 437eb092 (Olaf 14.10.): the volume slider past 100 % – off from the start. The level above 100 % is kept, so the
     *  quiet Bluetooth receiver stays loud after a restart. */
    var boost: Boolean
        get() = prefs.getBoolean("boost", false)
        set(value) { prefs.edit().putBoolean("boost", value).apply() }
    var boostLevel: Float
        get() = prefs.getFloat("boostStufe", 1f).coerceIn(1f, BOOST_MAX)
        set(value) { prefs.edit().putFloat("boostStufe", value.coerceIn(1f, BOOST_MAX)).apply() }
    var meter: Boolean
        get() = prefs.getBoolean("pegel", false)
        set(value) { prefs.edit().putBoolean("pegel", value).apply() }
    /** Card 437eb092: past 200 % boost the bass goes down by itself – off from the start. */
    /** Card 483109af: iOS 18's Music Haptics – the beats as vibration. Off from the start. */
    var musicHaptics: Boolean
        get() = prefs.getBoolean("musikHaptik", false)
        set(value) { prefs.edit().putBoolean("musikHaptik", value).apply() }
    var bassTame: Boolean
        get() = prefs.getBoolean("bassAnpassen", false)
        set(value) { prefs.edit().putBoolean("bassAnpassen", value).apply() }
    /** Card cfbba4ad, point 14 (Apple Music „Lautstärke anpassen“): every title at the same loudness. Off from the start, as on the iPhone. */
    var soundCheck: Boolean
        get() = prefs.getBoolean("lautstaerkeAnpassen", false)
        set(value) { prefs.edit().putBoolean("lautstaerkeAnpassen", value).apply() }
    /** Card cfbba4ad, point 8 (Apple Music „Überblenden“): off from the start; 1–12 s, 6 s at first. */
    var crossfade: Boolean
        get() = prefs.getBoolean("ueberblenden", false)
        set(value) { prefs.edit().putBoolean("ueberblenden", value).apply() }
    var crossfadeSeconds: Int
        get() = prefs.getInt("ueberblendenSekunden", 6).coerceIn(1, 12)
        set(value) { prefs.edit().putInt("ueberblendenSekunden", value.coerceIn(1, 12)).apply() }
    /** Card 109573d2: treble cut Aus · 1 · 2 · 3 (0–3), off from the start. */
    var treble: Int
        get() = prefs.getInt("hoehen", 0).coerceIn(0, 3)
        set(value) { prefs.edit().putInt("hoehen", value.coerceIn(0, 3)).apply() }
    /** Card 444f277b (Apple: Einstellungen → Bücher): how far ⟲ / ⟳ jump in podcasts and audio books – 10, 15, 30, 45 or 60 s. */
    var skipBack: Int
        get() = prefs.getInt("sprungZurueck", 15).let { if (it in SKIPS) it else 15 }
        set(value) { prefs.edit().putInt("sprungZurueck", value).apply() }
    var skipForward: Int
        get() = prefs.getInt("sprungVor", 15).let { if (it in SKIPS) it else 15 }
        set(value) { prefs.edit().putInt("sprungVor", value).apply() }
    /** Card c16e4957: the speed of podcasts and audio books, apart from the music's (Apple Podcasts keeps its own). */
    var spokenSpeed: Float
        get() = prefs.getFloat("gesprochenTempo", 1f).coerceIn(0.5f, 2f)
        set(value) { prefs.edit().putFloat("gesprochenTempo", value.coerceIn(0.5f, 2f)).apply() }
    /** Card 88a28fb0: bass Aus · 1 · 2 · 3 (0–3), off from the start. */
    var bass: Int
        get() = prefs.getInt("bass", 0).coerceIn(0, 3)
        set(value) { prefs.edit().putInt("bass", value.coerceIn(0, 3)).apply() }
    /** LiDio's own gain for now: 1 with the boost off. */
    fun boostNow(): Float = if (boost) boostLevel else 1f

    /** True on WLAN (or any network that isn't metered). */
    fun unmetered(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** The bitrate for now: mobile data (metered) or not. */
    fun bitrate(): Int = if (unmetered()) wifiBitrate else mobileBitrate

    companion object {
        val SKIPS = listOf(10, 15, 30, 45, 60)
        /** 300 % ≈ +9.5 dB (Olaf 14.10.: 200 % felt like less – +6 dB sounds only about 1.5 times as loud). */
        const val BOOST_MAX = 3f
        val BITRATES = listOf(0, 320, 256, 192, 128)
        fun label(kbit: Int) = if (kbit == 0) "Original" else "$kbit"
        val LIMITS = listOf(1024, 2048, 5120, 10240)
        fun size(mb: Int) = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"
    }
}
