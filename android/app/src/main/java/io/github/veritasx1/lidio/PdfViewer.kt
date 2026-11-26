package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Card 444f277b (Michelle 26.11., Apple Books „PDF ansehen“): the booklet in the app itself – Android's own PdfRenderer, page after
 *  page down the screen, two fingers zoom; „Fertig“ closes, the share arrow hands it to another app. No library needed. */
@Composable
fun PdfViewer(file: java.io.File, title: String, onShare: () -> Unit, onClose: () -> Unit) {
    val ink = Ink
    val pdf = remember(file) {
        runCatching { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) }.getOrNull()
    }
    val lock = remember { Mutex() }
    DisposableEffect(pdf) { onDispose { runCatching { pdf?.close() } } }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(if (ink.dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7))) {
            val list = rememberLazyListState()
            val count = pdf?.pageCount ?: 0
            val page by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Label(tr("Fertig"), 17f, 600, ink.tint, Modifier.clickable(role = Role.Button) { onClose() })
                Column(Modifier.weight(1f).padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(title, 15f, 600, lines = 1)
                    if (count > 0) Label(tr("Seite {n} von {total}", "n" to page, "total" to count), 12f, color = ink.secondary, tabular = true)
                }
                Box(Modifier.clickable(role = Role.Button, onClickLabel = tr("Teilen")) { onShare() }.semantics { contentDescription = tr("Teilen") }) {
                    SymbolIcon(Symbol.Share, ink.tint, 22.dp)
                }
            }
            if (pdf == null) {
                EmptyState(Symbol.Missing, tr("Lässt sich nicht anzeigen"), tr("Diese PDF-Datei kann LiDio nicht öffnen."))
                return@Column
            }
            var scale by remember { mutableFloatStateOf(1f) }
            var shift by remember { mutableStateOf(Offset.Zero) }
            BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 4f)
                    shift = if (scale == 1f) Offset.Zero else Offset(
                        (shift.x + pan.x).coerceIn(-size.width * (scale - 1) / 2, size.width * (scale - 1) / 2), shift.y)
                }
            }) {
                val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
                LazyColumn(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x },
                    state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(count) { i ->
                        val ratio = remember(i) { runCatching { kotlinx.coroutines.runBlocking { lock.withLock { pdf.openPage(i).use { it.width.toFloat() / it.height } } } }.getOrDefault(0.707f) }
                        var bitmap by remember(i) { mutableStateOf<Bitmap?>(null) }
                        LaunchedEffect(i, widthPx) {
                            bitmap = withContext(Dispatchers.IO) {
                                runCatching {
                                    lock.withLock {
                                        pdf.openPage(i).use { p ->
                                            // Sharp at twice the screen width, so a zoom still reads well.
                                            val w = (widthPx * 2).coerceAtMost(2400); val h = (w * p.height.toFloat() / p.width).toInt()
                                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                                                b.eraseColor(android.graphics.Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                            }
                                        }
                                    }
                                }.getOrNull()
                            }
                        }
                        Box(Modifier.fillMaxWidth().aspectRatio(ratio).shadow(2.dp, RoundedCornerShape(2.dp)).clip(RoundedCornerShape(2.dp)).background(Color.White)
                            .semantics { contentDescription = tr("Seite {n} von {total}", "n" to i + 1, "total" to count) }) {
                            bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                        }
                    }
                }
            }
        }
    }
}
