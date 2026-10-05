package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * "Neu" like Apple Music on iOS 26 (Olaf 05.10.2026: "viel mehr Action … Neuerscheinungen und Trends"): big cards with the
 * newest releases to swipe through, the newest titles in pages of four, new albums, the charts and playlists of the moment,
 * and the categories. LiDio privat fills it from YouTube Music; the public LiDio from the own server's newest music.
 */
@Composable
fun NewScreen(state: AppState, server: MusicServer) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val source = remember(server) { if (server.kind == ServerKind.Web) server else Variant.webServer(context) ?: server }
    val web = source.kind == ServerKind.Web
    val (albums, retryAlbums) = rememberCachedLoad("neu:alben:${source.kind}", source, state.generation) { source.albums(AlbumOrder.Newest, 30) }
    val (songs, _) = rememberCachedLoad("neu:titel:${source.kind}", source, state.generation) { if (web) source.tracks(40) else emptyList() }
    val (lists, _) = rememberCachedLoad("neu:listen:${source.kind}", source, state.generation) { if (web) source.playlists() else emptyList() }
    val (genres, _) = rememberCachedLoad("neu:kategorien:${source.kind}", source) { if (web) source.genres() else emptyList() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = chromePadding()) {
        largeTitle(tr("Neu"))
        loading(albums, retryAlbums) { all ->
            val heroes = all.take(6)
            if (heroes.isNotEmpty()) item { HeroCards(state, source, heroes) }
            if (songs.value?.isNotEmpty() == true) {
                item { SectionHeader(if (web) tr("Top-Titel Deutschland") else tr("Neueste Titel")) }
                item { TrackPages(state, source, songs.value!!) }
            }
            if (all.size > heroes.size) {
                item { SectionHeader(tr("Neue Alben")) }
                item { AlbumStrip(state, source, all.drop(heroes.size)) }
            }
        }
        lists.value?.takeIf { it.isNotEmpty() }?.let { item { SectionHeader(tr("Charts & Playlists")) }; item { PlaylistRow(state, source, it) } }
        genres.value?.takeIf { it.isNotEmpty() }?.let { searchStart(state, source, emptyList(), it, onRecent = {}, onClear = {}) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** The big cards at the top of "Neu": a small line above (what it is), the name, the artist, then the picture, wide. */
@Composable
private fun HeroCards(state: AppState, server: MusicServer, albums: List<Album>) {
    val ink = Ink
    val width = (LocalConfiguration.current.screenWidthDp * 0.86f).dp
    val list = rememberLazyListState()
    LazyRow(state = list, flingBehavior = rememberSnapFlingBehavior(list), contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) {
        items(albums, key = { "hero" + it.id }) { album ->
            Column(Modifier.width(width).clickable(role = Role.Button) { state.open(Route.AlbumPage(album.id, web = server.kind == ServerKind.Web)) }) {
                Label(tr("NEUERSCHEINUNG"), 12f, 600, ink.secondary)
                Label(album.title, 22f, 600, lines = 1)
                Label(album.artist, 20f, 400, ink.secondary, lines = 1)
                Spacer(Modifier.height(8.dp))
                Cover(server.cover(album.coverId, 900), Modifier.fillMaxWidth().aspectRatio(1.4f), 12.dp)
            }
        }
    }
}

/** Titles in pages of four, side by side to swipe – Apple's "Neueste Titel". */
@Composable
fun TrackPages(state: AppState, server: MusicServer, tracks: List<Track>) {
    val ink = Ink
    val width = (LocalConfiguration.current.screenWidthDp * 0.86f).dp
    val pages = tracks.chunked(4)
    val list = rememberLazyListState()
    LazyRow(state = list, flingBehavior = rememberSnapFlingBehavior(list), contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(pages.size, key = { "seite$it" }) { page ->
            Column(Modifier.width(width)) {
                pages[page].forEachIndexed { i, track ->
                    val index = page * 4 + i
                    Row(Modifier.fillMaxWidth().height(60.dp).clickable { state.playback.play(server, tracks, index) },
                        verticalAlignment = Alignment.CenterVertically) {
                        Cover(server.cover(track, 120), Modifier.size(48.dp), 5.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Label(track.title, 16f, lines = 1, color = if (state.playback.isUnavailable(track)) ink.tertiary else ink.label)
                            Label(track.artist, 14f, color = ink.secondary, lines = 1)
                        }
                    }
                    if (i < pages[page].lastIndex) Box(Modifier.padding(start = 60.dp).fillMaxWidth().height(0.5.dp).background(ink.separator))
                }
            }
        }
    }
}

/** Albums as a row of squares (the "Neue Alben" strip). */
@Composable
private fun AlbumStrip(state: AppState, server: MusicServer, albums: List<Album>) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(albums, key = { "neu" + it.id }) { album ->
            AlbumTile(server, album, 160.dp, state) { state.open(Route.AlbumPage(album.id, web = server.kind == ServerKind.Web)) }
        }
    }
}

/**
 * "Top-Auswahl für dich" on Start (iOS 26): tall cards with a colour from the picture, a small line on top and the name
 * at the bottom. The mixes made from the own library come first, then what was played lately.
 */
@Composable
fun TopPicks(state: AppState, server: MusicServer, recent: List<Album>) {
    val width = (LocalConfiguration.current.screenWidthDp * 0.62f).dp
    data class Pick(val eyebrow: String, val title: String, val subtitle: String, val cover: String?, val colors: List<Color>, val open: () -> Unit)
    val picks = buildList {
        add(Pick(tr("FÜR DICH GEMACHT"), tr("Lieblings-Mix"), tr("Deine Favoriten und Ähnliches"), null,
            listOf(Color(0xFFFF375F), Color(0xFFBF5AF2))) { state.open(Route.MixPage("favoriten")) })
        add(Pick(tr("FÜR DICH GEMACHT"), tr("Neu entdecken"), tr("Noch nie gehört"), null,
            listOf(Color(0xFF0A84FF), Color(0xFF30D158))) { state.open(Route.MixPage("entdecken")) })
        recent.take(4).forEach { a ->
            add(Pick(tr("WIEDER HÖREN"), a.title, a.artist, server.cover(a.coverId, 600), listOf(Color(0xFF3A3A3C), Color(0xFF1C1C1E))) {
                state.open(Route.AlbumPage(a.id, web = server.kind == ServerKind.Web)) })
        }
    }
    val list = rememberLazyListState()
    LazyRow(state = list, flingBehavior = rememberSnapFlingBehavior(list), contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(picks.size) { i ->
            val p = picks[i]
            Box(Modifier.width(width).aspectRatio(0.78f).clip(RoundedCornerShape(16.dp))
                .background(Brush.verticalGradient(p.colors)).clickable(role = Role.Button, onClick = p.open)) {
                if (p.cover != null) Cover(p.cover, Modifier.fillMaxSize(), 0.dp)
                // A soft dark fade at the bottom so the name always reads (like Apple's cards).
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.65f)))))
                Label(p.eyebrow, 12f, 700, Color.White.copy(alpha = 0.85f), modifier = Modifier.align(Alignment.TopStart).padding(14.dp))
                Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                    Label(p.title, 22f, 700, Color.White, lines = 2)
                    Label(p.subtitle, 14f, 400, Color.White.copy(alpha = 0.85f), lines = 2)
                }
            }
        }
    }
}
