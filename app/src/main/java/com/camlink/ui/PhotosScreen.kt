package com.camlink.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.camlink.CameraViewModel
import com.camlink.Conn
import com.camlink.UiState
import com.camlink.core.library.PhotoGroup
import com.camlink.storage.LocalGroup

private val RAW_COLOR = Color(0xFFE67E22)
private val FINE_COLOR = Color(0xFF3D8BFD)

private enum class Source { CAMERA, PHONE }
private enum class Filter(val label: String) { ALL("All"), RAW("Has RAW"), FINE("Has FINE") }

/** Every photo on the camera card and on the phone, with RAW / FINE tags and downloads. */
@Composable
fun PhotosScreen(ui: UiState, vm: CameraViewModel) {
    BackHandler { vm.openPhotos(false) }
    val connected = ui.conn is Conn.Connected
    var source by remember { mutableStateOf(if (connected) Source.CAMERA else Source.PHONE) }
    var filter by remember { mutableStateOf(Filter.ALL) }
    var openCard by remember { mutableStateOf<PhotoGroup?>(null) }
    var bulk by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(source == Source.CAMERA, { source = Source.CAMERA }, { Text("On camera (${ui.card.groups.size})") })
            Spacer(Modifier.width(8.dp))
            FilterChip(source == Source.PHONE, { source = Source.PHONE; vm.refreshLocal() }, { Text("On phone (${ui.local.size})") })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Filter.entries.forEach { f ->
                FilterChip(filter == f, { filter = f }, { Text(f.label, fontSize = 12.sp) }, Modifier.padding(end = 6.dp))
            }
            Spacer(Modifier.weight(1f))
            if (source == Source.CAMERA && connected) TextButton(onClick = { bulk = true }, enabled = ui.saving == null) { Text("Save all…") }
        }
        (ui.saving ?: ui.status?.takeIf { it.startsWith("Saved") || it.startsWith("Already") })?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp))
        }

        when (source) {
            Source.CAMERA -> {
                if (!connected) Empty("Connect the camera to browse its memory card.")
                else {
                    if (ui.card.loading) LinearProgressIndicator(
                        progress = { if (ui.card.total > 0) ui.card.scanned.toFloat() / ui.card.total else 0f },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                    val shown = ui.card.groups.filter {
                        when (filter) { Filter.ALL -> true; Filter.RAW -> it.hasRaw; Filter.FINE -> it.hasJpeg }
                    }
                    if (shown.isEmpty() && !ui.card.loading) Empty("No photos on the card." + if (filter != Filter.ALL) " (filter: ${filter.label})" else "")
                    LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                        items(shown, key = { it.key }) { g ->
                            val onPhone = listOfNotNull(g.jpeg, g.raw).all { it.info.filename.uppercase() in ui.onPhone }
                            Thumb(
                                tags = g, saved = onPhone, label = g.name,
                                load = { vm.cardThumbnail(g.preview.handle) }, key = g.preview.handle,
                                onClick = { openCard = g },
                            )
                        }
                    }
                }
            }
            Source.PHONE -> {
                val shown = ui.local.filter {
                    when (filter) { Filter.ALL -> true; Filter.RAW -> it.raw != null; Filter.FINE -> it.jpeg != null }
                }
                if (shown.isEmpty()) Empty("No photos saved yet. Saved photos go to Pictures/CamLink.")
                val context = LocalContext.current
                LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                    items(shown, key = { it.name + it.tag }) { g ->
                        Thumb(
                            tags = null, localTag = g, saved = false, label = g.name,
                            load = { vm.localThumbnail(g) }, key = g.name,
                            onClick = { (g.jpeg ?: g.raw)?.let { openExternally(context, it.uri, if (it.isRaw) "image/x-nikon-nef" else "image/jpeg") } },
                        )
                    }
                }
            }
        }
    }

    openCard?.let { g -> CardPhotoDialog(g, ui, vm) { openCard = null } }
    if (bulk) BulkSaveDialog(ui, vm) { bulk = false }
}

@Composable
private fun Empty(text: String) {
    Text(text, color = Color.Gray, modifier = Modifier.padding(24.dp))
}

/** RAW / FINE badges, top-right of every photo. */
@Composable
private fun Tags(raw: Boolean, fine: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (raw) Badge("RAW", RAW_COLOR)
        if (fine) Badge("FINE", FINE_COLOR)
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(color).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumb(
    tags: PhotoGroup?, saved: Boolean, label: String, load: suspend () -> Bitmap?, key: Any,
    onClick: () -> Unit, localTag: LocalGroup? = null,
) {
    val bmp by produceState<Bitmap?>(null, key) { value = load() }
    Box(
        Modifier.padding(3.dp).aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF222222))
            .combinedClickable(onClick = onClick),
    ) {
        bmp?.let { Image(it.safeImage(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Text("…", color = Color.Gray, modifier = Modifier.align(Alignment.Center))
        val raw = tags?.hasRaw ?: (localTag?.raw != null)
        val fine = tags?.hasJpeg ?: (localTag?.jpeg != null)
        Tags(raw, fine, Modifier.align(Alignment.TopEnd).padding(4.dp))
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Color.White, fontSize = 10.sp, maxLines = 1, modifier = Modifier.weight(1f))
            if (saved) Text("✓", color = Color(0xFF7FD1AE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** One photo from the card: bigger preview and download buttons for each file it has. */
@Composable
private fun CardPhotoDialog(g: PhotoGroup, ui: UiState, vm: CameraViewModel, close: () -> Unit) {
    val big by produceState<Bitmap?>(null, g.key) { value = vm.cardPreview(g.preview.handle) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.95f), shape = RoundedCornerShape(14.dp), color = Color(0xFF1A1A1A)) {
            Column(Modifier.padding(12.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                    big?.let { Image(it.safeImage(), g.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
                    Tags(g.hasRaw, g.hasJpeg, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(g.name, fontWeight = FontWeight.Bold, color = Color.White)
                formatDate(g.captureDate)?.let { Text(it, color = Color.Gray, fontSize = 12.sp) }
                Spacer(Modifier.height(6.dp))
                listOfNotNull(g.jpeg?.let { "FINE" to it }, g.raw?.let { "RAW" to it }).forEach { (kind, f) ->
                    val saved = f.info.filename.uppercase() in ui.onPhone
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Badge(kind, if (kind == "RAW") RAW_COLOR else FINE_COLOR)
                        Text(
                            "  ${f.info.filename} · ${"%.1f".format(f.info.compressedSize / 1_048_576.0)} MB",
                            color = Color.LightGray, fontSize = 13.sp, modifier = Modifier.weight(1f),
                        )
                        if (saved) Text("On phone ✓", color = Color(0xFF7FD1AE), fontSize = 13.sp)
                        else TextButton(
                            onClick = { vm.savePhotos(listOf(g), jpeg = kind == "FINE", raw = kind == "RAW") },
                            enabled = ui.saving == null,
                        ) { Text("Download") }
                    }
                }
                ui.saving?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (g.hasRaw && g.hasJpeg) TextButton(onClick = { vm.savePhotos(listOf(g), jpeg = true, raw = true) }, enabled = ui.saving == null) { Text("Download both") }
                    TextButton(onClick = close) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun BulkSaveDialog(ui: UiState, vm: CameraViewModel, close: () -> Unit) {
    val groups = ui.card.groups
    fun missing(sel: (PhotoGroup) -> com.camlink.core.library.CardFile?) =
        groups.mapNotNull(sel).filter { it.info.filename.uppercase() !in ui.onPhone }
    val fine = missing { it.jpeg }
    val raw = missing { it.raw }
    fun mb(l: List<com.camlink.core.library.CardFile>) = "%.0f MB".format(l.sumOf { it.info.compressedSize } / 1_048_576.0)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Save to phone") },
        text = {
            Text(
                "Photos not on the phone yet:\n• FINE: ${fine.size} (${mb(fine)})\n• RAW: ${raw.size} (${mb(raw)})\n\n" +
                    "RAW files are about 25 MB each, so they take a while over USB." +
                    if (ui.card.loading) "\n\nStill reading the card; photos not read yet aren't included." else "",
            )
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { vm.savePhotos(groups, jpeg = true, raw = false); close() }, enabled = fine.isNotEmpty()) { Text("Save FINE") }
                TextButton(onClick = { vm.savePhotos(groups, jpeg = false, raw = true); close() }, enabled = raw.isNotEmpty()) { Text("Save RAW") }
                TextButton(onClick = { vm.savePhotos(groups, jpeg = true, raw = true); close() }, enabled = fine.isNotEmpty() || raw.isNotEmpty()) { Text("Save both") }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

private fun formatDate(d: String): String? {
    // Camera format: YYYYMMDDThhmmss
    if (d.length < 15) return null
    return "${d.substring(6, 8)}/${d.substring(4, 6)}/${d.substring(0, 4)} ${d.substring(9, 11)}:${d.substring(11, 13)}"
}

private fun openExternally(context: android.content.Context, uri: Uri, mime: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** "New version on GitHub" dialog: also opened from the ⋮ menu to check by hand. */
@Composable
fun UpdateDialog(ui: UiState, vm: CameraViewModel) {
    val u = ui.update
    if (!u.open) return
    var tokenField by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (u.progress == null) vm.closeUpdates() },
        title = { Text(if (u.available != null) "Update available" else "Updates") },
        text = {
            Column {
                Text("Installed: build ${vm.updater.currentBuild} · from github.com/${vm.updater.repo}", fontSize = 12.sp, color = Color.Gray)
                u.available?.let { a ->
                    Spacer(Modifier.height(6.dp))
                    Text("${a.title} (build ${a.build}, ${"%.0f".format(a.sizeBytes / 1_048_576.0)} MB)", fontWeight = FontWeight.Bold)
                    if (a.notes.isNotBlank()) Text(a.notes.take(600), fontSize = 13.sp, color = Color.LightGray)
                }
                u.progress?.let {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth())
                    Text("Downloading… ${(it * 100).toInt()}%", fontSize = 12.sp)
                }
                if (u.needsPermission) Text(
                    "Allow \"Install unknown apps\" for CamLink on the screen that opened, then come back. The update continues by itself.",
                    color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                )
                if (u.checking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                u.message?.let { Text(it, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
                if (tokenField) {
                    OutlinedTextField(
                        token, { token = it }, label = { Text("GitHub token (private repo only)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Text("A fine-grained token with read-only \"Contents\" access to this one repo. Stored only on this phone.", fontSize = 11.sp, color = Color.Gray)
                    TextButton(onClick = { vm.setUpdateToken(token); tokenField = false }) { Text("Save token") }
                } else TextButton(onClick = { tokenField = true }) {
                    Text(if (vm.updater.token == null) "Private repo? Add a token" else "Change token", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (u.available != null) Button(onClick = vm::installUpdate, enabled = u.progress == null) { Text("Update") }
            else TextButton(onClick = { vm.checkForUpdates() }, enabled = !u.checking) { Text("Check now") }
        },
        dismissButton = { if (u.progress == null) TextButton(onClick = vm::closeUpdates) { Text(if (u.available != null) "Later" else "Close") } },
    )
}

/** Draws a blank instead of crashing if a photo's memory was already freed. */
internal fun Bitmap.safeImage(): androidx.compose.ui.graphics.ImageBitmap =
    (if (isRecycled) Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) else this).asImageBitmap()
