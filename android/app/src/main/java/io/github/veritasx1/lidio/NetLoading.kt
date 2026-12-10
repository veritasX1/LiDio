package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/** Card 567ef35c (Olaf: titles outside the own library need a sign that they are loading): what the play button's place shows
 *  while the current internet title is fetched – Apple's activity indicator; when it failed or took too long, a round arrow
 *  "Erneut versuchen", the reason read out with it. Otherwise the normal button. */
@Composable
fun PlayOrLoading(playback: Playback, color: Color, box: Dp, icon: Dp, normal: @Composable () -> Unit) {
    val id = playback.current?.id
    val failed = playback.loadFailed
    if (id == null || playback.loading != id) { normal(); return }
    if (failed == null) Box(Modifier.size(box), contentAlignment = Alignment.Center) { ActivityIndicator(color, icon) }
    else {
        val label = tr("{why} – Erneut versuchen", "why" to failed.text())
        Box(Modifier.size(box).clip(CircleShape).clickable(role = Role.Button, onClickLabel = tr("Erneut versuchen")) { playback.retry() }
            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            SymbolIcon(Symbol.Repeat, color, icon)
        }
    }
}

/** The line under the title while loading failed: the reason (instead of the artist), or null. */
fun loadingReason(playback: Playback, track: Track): String? =
    if (playback.reconnecting && playback.current?.id == track.id) tr("Verbinde neu …")
    else playback.loadFailed?.takeIf { playback.loading == track.id }?.text()

/** The mini player's second line: for a station (card af556d77) the song it names, else „Live-Radio“; the artist for a title. */
fun secondLine(playback: Playback, track: Track): String =
    if (Radio.isRadio(track.id)) playback.liveSong?.takeIf { playback.current?.id == track.id } ?: tr("Live-Radio") else track.artist

/** A title row's sign: spinning while this title is fetched, "!" with the reason when that failed. */
@Composable
fun RowLoading(playback: Playback, track: Track, color: Color, size: Dp): Boolean {
    if (playback.loading != track.id) return false
    val failed = playback.loadFailed
    if (failed == null) ActivityIndicator(color, size, Modifier.semantics { })
    else {
        val label = tr("{why} – Erneut versuchen", "why" to failed.text())
        Box(Modifier.size(size + size).clip(CircleShape).clickable(role = Role.Button, onClickLabel = tr("Erneut versuchen")) { playback.retry() }
            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) { Label("!", 18f, 700, Red) }
    }
    return true
}
