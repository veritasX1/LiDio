package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var playback: Playback
    private lateinit var state: AppState

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        MediaBrowserServer.DEVICE = Device.id(this)
        playback = Playback(this).also { it.connect() }
        // Titles still waiting from last time (an update, a restart) go on loading by themselves.
        runCatching { WebDownloads.load(this); WebDownloads.start(this) }
        state = AppState(Accounts(this), playback)
        handle(intent)
        // The playing title in the notification and on the lock screen needs Android 13's notification permission. Asked like
        // the iPhone when it is needed – at the first song, not at start – and only once: „Nicht zulassen“ stays the
        // answer, also after the activity is rebuilt (Michelle 8b325217). Later it can be allowed in Android's settings.
        val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !ui.getBoolean("mitteilungen_gefragt", false) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            playback.beforeFirstPlay = {
                ui.edit().putBoolean("mitteilungen_gefragt", true).apply()
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        setContent { LiDioTheme { LiDioApp(state) } }
        // card 3ea010a2: a USB CD drive coming and going, Android's answer to „may LiDio use it“
        androidx.core.content.ContextCompat.registerReceiver(this, cdUsb,
            android.content.IntentFilter().apply { CdLaufwerk.aktionen.forEach(::addAction) }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        CdLaufwerk.pruefen(this)
    }

    private val cdUsb = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) = CdLaufwerk.usb(c.applicationContext, i)
    }

    override fun onResume() {
        super.onResume()
        CdLaufwerk.pruefen(this)
    }


    /** A shared link (https://exampleserver.lisoftware.de/lidio/t#… from Signal & Co.) while LiDio is open. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: android.content.Intent?) {
        // Card 0c46e9ed: another app (LiCut) picks a song – tapping a title returns it as a file, nothing plays
        if (intent?.action == android.content.Intent.ACTION_GET_CONTENT) {
            android.util.Log.i("LiDio", "Auswahlmodus für ${callingPackage ?: "eine App"} (GET_CONTENT)")
            // Michelle: gleich die Suche mit Feld statt der Startseite mit Alben (spart 2 Tipps)
            state.nowPlaying = false; state.tab = Tab.Search; state.stacks[Tab.Search] = emptyList()
            Picking.choose = { server, track ->
                android.util.Log.i("LiDio", "Auswahl: ${track.artist} – ${track.title}")
                kotlinx.coroutines.MainScope().launch {
                    val file = Picking.file(this@MainActivity, state, server, track) ?: return@launch
                    val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, packageName + ".teilen", file)
                    setResult(RESULT_OK, android.content.Intent().setDataAndType(uri, if (file.extension == "mp3") "audio/mpeg" else "audio/*")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    Picking.choose = null
                    finish()
                }
            }
            return
        }
        // Card ad6de1a3: back from signing in at Spotify – the code is exchanged in the background.
        intent?.data?.takeIf { SpotifyLogin.isAnswer(it) }?.let { uri ->
            Thread {
                val err = runCatching { SpotifyLogin.finish(applicationContext, uri) }.exceptionOrNull()
                runOnUiThread { state.notice = err?.message ?: tr("Bei Spotify angemeldet – deine Playlists stehen unter Mediathek › Playlists."); state.generation++ }
            }.start()
            return
        }
        intent?.data?.let(Shared::parse)?.let { state.pendingShare = it }
        intent?.data?.let(SharedList::parse)?.let { state.pendingList = it }
        // Card c9b15c67: LiDio's own link handed over through "In LiDio laden" opens like a tap on it, not in the Lader.
        if (intent?.action == android.content.Intent.ACTION_SEND) {
            val own = intent.getStringExtra(android.content.Intent.EXTRA_TEXT)?.let { Regex("""(https|lidio)://\S+""").find(it)?.value }
                ?.let { android.net.Uri.parse(it) }
            own?.let(Shared::parse)?.let { state.pendingShare = it; return }
            own?.let(SharedList::parse)?.let { state.pendingList = it; return }
        }
        if (!Variant.PRIVATE || intent == null) return
        // LiDio privat: the download notification opens "Aus dem Netz" …
        if (intent.getBooleanExtra("netz", false)) {
            state.nowPlaying = false; state.tab = Tab.Library; state.stacks[Tab.Library] = listOf(Route.Library, Route.Web)
        }
        // … and a link shared from a site the variant knows opens in Suchen → Im Netz.
        if (intent.action == android.content.Intent.ACTION_SEND) {
            val text = intent.getStringExtra(android.content.Intent.EXTRA_TEXT) ?: return
            val link = Regex("""https?://\S+""").find(text)?.value ?: return
            state.nowPlaying = false; state.searchWeb = true; state.tab = Tab.Search
            Links.parse(link)?.let { (src, id) -> state.stacks[Tab.Search] = listOf(Route.RemotePage(RemoteList(src, id, ""))); return }
            state.searchFor = link; state.stacks[Tab.Search] = emptyList()
        }
    }

    override fun onDestroy() {
        if (intent?.action == android.content.Intent.ACTION_GET_CONTENT) Picking.choose = null
        runCatching { unregisterReceiver(cdUsb) }
        playback.release()
        super.onDestroy()
    }
}

/** This installation's own id – servers list LiDio under it (Emby/Jellyfin "Geräte"). Random, nothing about the phone. */
object Device {
    fun id(context: android.content.Context): String {
        val prefs = context.getSharedPreferences("geraet", android.content.Context.MODE_PRIVATE)
        return prefs.getString("id", null) ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
    }
}
