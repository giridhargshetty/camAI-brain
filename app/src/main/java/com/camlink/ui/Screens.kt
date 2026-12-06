package com.camlink.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.camlink.CameraViewModel
import com.camlink.Conn
import com.camlink.Phase
import com.camlink.ShotResult
import com.camlink.UiState
import com.camlink.core.camera.CameraState
import com.camlink.core.camera.Setting
import com.camlink.core.exposure.Exposure
import com.camlink.core.presets.CheckItem
import com.camlink.core.presets.CheckStatus
import com.camlink.core.presets.Checklist
import com.camlink.core.presets.LensAdvice
import com.camlink.core.presets.Preset
import com.camlink.core.presets.Severity
import com.camlink.core.presets.StyleCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.camlink.core.presets.Presets

@Composable
fun App(vm: CameraViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    Scaffold(containerColor = Color(0xFF111111), topBar = { TopBar(ui, vm) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            ui.error?.let { ErrorBanner(it, vm) }
            Box(Modifier.weight(1f)) {
                when {
                    ui.showPhotos -> PhotosScreen(ui, vm)
                    ui.preset == null -> StylePicker(ui, vm)
                    else -> ShootScreen(ui, vm)
                }
            }
        }
    }
    val crash = ui.crashReport
    val auto = ui.auto
    when {
        crash != null -> CrashDialog(crash, vm)
        ui.update.open -> UpdateDialog(ui, vm)
        auto != null -> AutoDialog(auto, ui, vm)
        !ui.showPhotos -> CameraTodoPopup(ui, vm)
    }
}

/** Shown on the next launch after the app closed unexpectedly, so the details can be sent. */
@Composable
private fun CrashDialog(report: String, vm: CameraViewModel) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = vm::dismissCrash,
        title = { Text("CamLink closed unexpectedly last time") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("Tap Copy and paste this into the chat so it can be fixed.", fontSize = 13.sp, color = Color.LightGray)
                Spacer(Modifier.height(8.dp))
                SelectionContainer { Text(report, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color.White) }
            }
        },
        confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(report)); vm.dismissCrash() }) { Text("Copy") } },
        dismissButton = { TextButton(onClick = vm::dismissCrash) { Text("Close") } },
    )
}

/** An error the app caught instead of closing. */
@Composable
private fun ErrorBanner(text: String, vm: CameraViewModel) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().background(Color(0xFF5A1F1F)).padding(10.dp)) {
        Text("Something went wrong (the app kept running):", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(text, color = Color(0xFFFFCDD2), fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 8)
        Row {
            TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text("Copy") }
            TextButton(onClick = vm::dismissError) { Text("Dismiss") }
        }
    }
}

/**
 * "Do this on the camera" pop-up. Opens when a style is chosen and again whenever a new thing
 * needs doing (e.g. you zoomed back out). Ticks update live as the camera reports changes.
 */
@Composable
private fun CameraTodoPopup(ui: UiState, vm: CameraViewModel) {
    val preset = ui.preset ?: return
    // Without a camera the app can't check anything yet: show only lens warnings.
    val connected = ui.conn is Conn.Connected
    val items = if (connected) ui.checklist else emptyList()
    val open = Checklist.outstanding(items)
    val warnings = ui.lensAdvice.filter { it.severity == Severity.WARN }
    // Re-open only when the set of things to do changes, not on every refresh.
    val key = preset.id + preset.title + open.map { it.id }.sorted().joinToString() + warnings.size + (ui.focusNote ?: "")
    var dismissed by remember { mutableStateOf<String?>(null) }
    if (open.isEmpty() && warnings.isEmpty() || dismissed == key) return

    AlertDialog(
        onDismissRequest = { dismissed = key },
        title = { Text("Do this on the camera") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                warnings.forEach { AdviceBox(it) }
                items.forEach { CheckRow(it, vm) }
                if (open.isEmpty()) Text("All set ✓", color = MaterialTheme.colorScheme.secondary)
            }
        },
        confirmButton = { TextButton(onClick = { dismissed = key }) { Text(if (open.isEmpty()) "OK" else "Continue anyway") } },
    )
}

@Composable
private fun CheckRow(item: CheckItem, vm: CameraViewModel) {
    val (mark, color) = when (item.status) {
        CheckStatus.DONE -> "✓" to Color(0xFF7FD1AE)
        CheckStatus.TODO -> "!" to Color(0xFFFFC94D)
        CheckStatus.UNKNOWN -> "?" to Color(0xFFBBBBBB)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(mark, color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.width(24.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, fontWeight = FontWeight.Bold)
            if (item.status != CheckStatus.DONE) Text(item.instruction, fontSize = 13.sp, color = Color.LightGray)
            item.detail?.let { Text(it, fontSize = 12.sp, color = Color.Gray) }
        }
        if (item.needsConfirm && item.status != CheckStatus.DONE)
            TextButton(onClick = { vm.confirm(item.id) }) { Text("Done") }
    }
}

@Composable
private fun AdviceBox(a: LensAdvice) {
    val warn = a.severity == Severity.WARN
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(10.dp))
            .background(if (warn) Color(0x33FF8A80) else Color(0x22FFFFFF)).padding(10.dp),
    ) {
        Text((if (warn) "⚠ " else "ℹ ") + a.title, fontWeight = FontWeight.Bold, color = if (warn) Color(0xFFFF8A80) else Color.White)
        Text(a.message, fontSize = 13.sp, color = Color.LightGray)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(ui: UiState, vm: CameraViewModel) {
    TopAppBar(
        title = { Text(if (ui.showPhotos) "Photos" else ui.preset?.title ?: "CamLink", fontWeight = FontWeight.Bold, maxLines = 1) },
        navigationIcon = {
            if (ui.showPhotos) TextButton(onClick = { vm.openPhotos(false) }) { Text("‹ Back") }
            else if (ui.preset != null) TextButton(onClick = vm::backToStyles) { Text("‹ Styles") }
        },
        actions = {
            if (!ui.showPhotos) TextButton(onClick = { vm.openPhotos(true) }) { Text("Photos") }
            else if (ui.conn is Conn.Connected) TextButton(onClick = vm::loadCard, enabled = !ui.card.loading) { Text("Reload") }
            ConnectionChip(ui, vm)
            var menu by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { menu = true }) { Text(if (ui.update.available != null) "⋮ •" else "⋮", fontSize = 18.sp) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (ui.update.available != null) "Update available: build ${ui.update.available.build}" else "Check for updates") },
                        onClick = { menu = false; if (ui.update.available != null) vm.openUpdates() else vm.checkForUpdates() },
                    )
                    DropdownMenuItem(text = { Text("Version: build ${vm.updater.currentBuild}", color = Color.Gray) }, onClick = { menu = false })
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF111111)),
    )
}

@Composable
private fun ConnectionChip(ui: UiState, vm: CameraViewModel) {
    when (val c = ui.conn) {
        is Conn.Connected -> AssistChip(onClick = { vm.disconnect() }, label = {
            Text("● ${c.model} · ${ui.camera?.modeName ?: ""}", color = MaterialTheme.colorScheme.secondary)
        })
        Conn.Connecting -> AssistChip(onClick = {}, label = { Text("Connecting…") })
        else -> Button(onClick = vm::connect, modifier = Modifier.padding(end = 8.dp)) { Text("Connect camera") }
    }
}

// ---- Style picker ---------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StylePicker(ui: UiState, vm: CameraViewModel) {
    var sampleFor by remember { mutableStateOf<String?>(null) }
    val pickSample = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = sampleFor
        if (uri != null && id != null) vm.setSample(id, uri)
        sampleFor = null
    }
    val pickReference = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.useReferencePhoto(uri)
    }
    val imageOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    var deleteStyle by remember { mutableStateOf<Preset?>(null) }
    val pickAutoPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.autoFromPhoto(uri)
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                (ui.conn as? Conn.Failed)?.let { Text(it.message, color = Color(0xFFFF8A80), modifier = Modifier.padding(bottom = 8.dp)) }
                ui.status?.let { Text(it, color = Color.LightGray, modifier = Modifier.padding(bottom = 8.dp)) }
                Text("Pick the look you want", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text("Long-press a card to give it your own sample photo", color = Color.Gray, fontSize = 13.sp)
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            AutoCard(ui, onCamera = vm::autoSuggest, onPhoto = { pickAutoPhoto.launch(imageOnly) })
        }

        // My styles first: your own example photos, saved from "Match my own photo".
        item(span = { GridItemSpan(maxLineSpan) }) { CategoryHeader(StyleCategory.MINE.label) }
        items(ui.myStyles, key = { it.id }) { p ->
            StyleCard(p, ui.sampleVersion, vm, Modifier.combinedClickable(onClick = { vm.choosePreset(p) }, onLongClick = { deleteStyle = p }))
        }
        item {
            Box(
                Modifier.aspectRatio(0.8f).clip(RoundedCornerShape(16.dp)).background(Color(0xFF2A2A2A))
                    .combinedClickable(onClick = { pickReference.launch(imageOnly) }),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(12.dp)) {
                    Text("＋", fontSize = 40.sp, color = Color.White)
                    Text("Match my own photo", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Pick an example photo; the app copies its look. Save it to keep it here.", color = Color.Gray, fontSize = 12.sp)
                }
            }
        }

        for (cat in StyleCategory.entries.filter { it != StyleCategory.MINE }) {
            val list = Presets.ALL.filter { it.category == cat }
            if (list.isEmpty()) continue
            item(span = { GridItemSpan(maxLineSpan) }, key = "h_" + cat.name) { CategoryHeader(cat.label) }
            items(list, key = { it.id }) { p ->
                StyleCard(
                    p, ui.sampleVersion, vm,
                    Modifier.combinedClickable(
                        onClick = { vm.choosePreset(p) },
                        onLongClick = { sampleFor = p.id; pickSample.launch(imageOnly) },
                    ),
                )
            }
        }
    }

    deleteStyle?.let { p ->
        AlertDialog(
            onDismissRequest = { deleteStyle = null },
            title = { Text("Delete \"${p.title}\"?") },
            text = { Text("This removes the style and its example photo from the menu. Photos in your gallery are not touched.") },
            confirmButton = { TextButton(onClick = { vm.deleteStyle(p.id); deleteStyle = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteStyle = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CategoryHeader(label: String) {
    Text(label, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun StyleCard(p: Preset, sampleVersion: Int, vm: CameraViewModel, modifier: Modifier) {
    val sample by produceState<android.graphics.Bitmap?>(null, p.id, sampleVersion) {
        value = withContext(Dispatchers.IO) { runCatching { vm.sampleBitmap(p.id) }.getOrNull() }
    }
    Box(modifier.aspectRatio(0.8f).clip(RoundedCornerShape(16.dp))) {
        val bmp = sample
        if (bmp != null) {
            Image(bmp.safeImage(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Box(
                Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(p.colors.first), Color(p.colors.second)))),
                contentAlignment = Alignment.Center,
            ) { Text(p.emoji, fontSize = 56.sp) }
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(10.dp),
        ) {
            Text(p.title, color = Color.White, fontWeight = FontWeight.Bold)
            Text(p.subtitle, color = Color(0xFFDDDDDD), fontSize = 12.sp)
        }
    }
}

// ---- Shoot screen ---------------------------------------------------------------------------

@Composable
private fun ShootScreen(ui: UiState, vm: CameraViewModel) {
    BackHandler(onBack = vm::backToStyles)
    val preset = ui.preset ?: return
    val connected = ui.conn is Conn.Connected

    var naming by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (preset.id == "reference") item {
            Section("Your example photo") {
                ui.status?.let { Text(it, color = Color.LightGray, fontSize = 13.sp) }
                Button(onClick = { naming = true }, modifier = Modifier.fillMaxWidth()) { Text("Save to My styles") }
            }
        }
        item {
            Section("On the camera") {
                ui.checklist.forEach { CheckRow(it, vm) }
                preset.tips.forEach { Text("• $it", color = Color.LightGray, fontSize = 14.sp) }
            }
        }
        if (ui.lensAdvice.isNotEmpty()) item {
            Section("Your lens" + (ui.camera?.lens?.let { " · ${it.label}" } ?: "")) { ui.lensAdvice.forEach { AdviceBox(it) } }
        }

        item {
            Section("1 · Measure the light") {
                Text(
                    "The app reads the light through the lens: from the camera's meter if it can, " +
                        "otherwise from one test shot. Then it sets the camera for \"${preset.title}\".",
                    color = Color.Gray, fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.meter() }, enabled = connected && ui.phase != Phase.METERING, modifier = Modifier.fillMaxWidth()) {
                    Text(if (ui.phase == Phase.METERING) "Waiting for test shot…" else if (ui.plan == null) "Measure light" else "Measure again")
                }
                TextButton(onClick = { vm.meter(forceTestShot = true) }, enabled = connected && ui.phase != Phase.METERING) {
                    Text("Use a test shot instead (most accurate)")
                }
                if (!connected) Text("Connect the camera first", color = Color(0xFFFF8A80), fontSize = 13.sp)
                ui.plan?.let { plan ->
                    Spacer(Modifier.height(8.dp))
                    Text(plan.summary, color = MaterialTheme.colorScheme.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    plan.notes.forEach { Text(it, color = Color.LightGray, fontSize = 13.sp) }
                }
            }
        }

        item {
            Section("2 · Shoot") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-adjust after each shot", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(checked = ui.autoApply, onCheckedChange = vm::setAutoApply)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Also import RAW (.NEF)", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(checked = ui.importRaw, onCheckedChange = vm::setImportRaw)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Face & background detection", color = Color.White)
                        Text("MediaPipe. Turn off if the app closes while analysing a photo", color = Color.Gray, fontSize = 11.sp)
                    }
                    Switch(checked = ui.useMediaPipe, onCheckedChange = vm::setUseMediaPipe)
                }
                SkinToneRow(ui, vm)
                ui.camera?.let { SettingsPanel(it, vm) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = vm::capture, enabled = connected, modifier = Modifier.fillMaxWidth()) { Text("Fire shutter from phone") }
            }
        }

        ui.status?.let { item { Text(it, color = Color.LightGray) } }
        ui.lastShot?.let { item { LastShot(it) } }
        if (ui.history.size > 1) item { History(ui.history) }
    }
    SaveStyleDialogHost(naming, vm) { naming = false }
}

@Composable
private fun SaveStyleDialogHost(show: Boolean, vm: CameraViewModel, close: () -> Unit) {
    if (show) NameDialog(onSave = { vm.saveCurrentStyle(it); close() }, onCancel = close)
}

@Composable
private fun NameDialog(onSave: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Name this style") },
        text = { OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, placeholder = { Text("e.g. Beach portraits") }) },
        confirmButton = { TextButton(onClick = { onSave(name.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun SettingsPanel(cam: CameraState, vm: CameraViewModel) {
    Column(Modifier.padding(top = 8.dp)) {
        Text("Camera now (mode ${cam.modeName}${cam.battery?.let { " · battery $it%" } ?: ""})", color = Color.Gray, fontSize = 12.sp)
        cam.fNumber?.let { Stepper("Aperture", Exposure.formatFNumber(it.raw), it, vm) }
        cam.shutter?.let { Stepper("Shutter", Exposure.formatShutterRaw(it.raw), it, vm) }
        cam.iso?.let { Stepper("ISO", it.raw.toString(), it, vm) }
        cam.evComp?.let { Stepper("Exposure comp", Exposure.formatEv(it.raw), it, vm) }
        if (!cam.isManual) Text("Tip: turn the dial to M so the app can set shutter and ISO", color = Color(0xFFFFC94D), fontSize = 12.sp)
    }
}

/** ◀ value ▶ control. For shutter, ◀ is faster and ▶ is slower. */
@Composable
private fun Stepper(label: String, value: String, s: Setting, vm: CameraViewModel) {
    val enabled = s.writable && s.allowed.size > 1
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = Color.LightGray, modifier = Modifier.weight(1f))
        TextButton(onClick = { vm.step(s, -1) }, enabled = enabled) { Text("◀") }
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 72.dp))
        TextButton(onClick = { vm.step(s, 1) }, enabled = enabled) { Text("▶") }
    }
}

@Composable
private fun LastShot(s: ShotResult) {
    Section("Last photo · ${s.name}") {
        Image(
            s.preview.safeImage(), null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(8.dp)),
        )
        Text(s.exposure, color = Color.White, modifier = Modifier.padding(top = 6.dp))
        if (s.lighting.isNotEmpty()) {
            Text("Light", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            s.lighting.forEach { Text("• $it", color = Color.White, fontSize = 13.sp) }
        }
        Text("Exposure", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
        s.notes.forEach { Text(it, color = Color.LightGray, fontSize = 13.sp) }
        if (s.changes.isNotEmpty()) {
            Text(if (s.applied) "Applied:" else "Suggested:", color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 4.dp))
            s.changes.forEach { Text("→ $it", color = Color.White, fontSize = 14.sp) }
        }
        if (s.analysedWith.isNotEmpty()) Text("Analysed with ${s.analysedWith}", color = Color.Gray, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun History(h: List<ShotResult>) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(h.drop(1)) {
            Image(it.preview.safeImage(), it.name, contentScale = ContentScale.Crop, modifier = Modifier.size(72.dp).clip(RoundedCornerShape(6.dp)))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1E1E1E)).padding(14.dp)) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

/** "Auto": a test shot picks the style and says how to get better light. */
@Composable
private fun AutoCard(ui: UiState, onCamera: () -> Unit, onPhoto: () -> Unit) {
    val connected = ui.conn is Conn.Connected
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF3A2F0B), Color(0xFF1F3A2E)))).padding(14.dp),
    ) {
        Text("✨ Auto: find the best style", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(
            "Takes a test shot, reads the scene (faces, framing, backlight, colour of the light) and the light level, " +
                "then suggests a style, sets the camera from the same shot, and tells you how to get better light.",
            color = Color.LightGray, fontSize = 12.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onCamera, enabled = connected && !ui.autoPending) {
                Text(if (ui.autoPending) "Waiting for test shot…" else "Take test shot")
            }
            OutlinedButton(onClick = onPhoto, enabled = !ui.autoPending) { Text("From a photo") }
        }
        if (!connected) Text("Connect the camera for a test shot, or pick a photo taken in this light.", color = Color.Gray, fontSize = 11.sp)
        else Text("Or just press the camera's shutter button while this menu is open: that photo becomes the test shot.", color = Color.Gray, fontSize = 11.sp)
    }
}

@Composable
private fun AutoDialog(auto: com.camlink.AutoUi, ui: UiState, vm: CameraViewModel) {
    val r = auto.result
    AlertDialog(
        onDismissRequest = vm::cancelAuto,
        title = { Text("Suggested style") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Image(
                    auto.preview.safeImage(), null, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(8.dp)),
                )
                Text(r.summary, color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(8.dp))
                Text("${r.best.preset.emoji}  ${r.best.preset.title}", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                Text(r.best.why, color = Color.LightGray, fontSize = 13.sp)
                val fp = com.camlink.core.presets.FocusGuide.planFor(r.best.preset)
                Text("Focus: ${fp.area.label}, ${fp.where}", color = Color.LightGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                Button(onClick = { vm.useSuggestion(r.best.preset) }, modifier = Modifier.padding(top = 6.dp)) {
                    Text(if (auto.fromCamera) "Use it and set the camera" else "Use this style")
                }
                if (r.alternatives.isNotEmpty()) {
                    Text("Or", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    r.alternatives.forEach { alt ->
                        TextButton(onClick = { vm.useSuggestion(alt.preset) }) {
                            Text("${alt.preset.emoji} ${alt.preset.title}: ${alt.why}", fontSize = 13.sp)
                        }
                    }
                }
                Text("Light", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
                r.lightAdvice.forEach { Text("• $it", fontSize = 13.sp, color = Color.LightGray, modifier = Modifier.padding(top = 3.dp)) }
                if (r.best.preset.meterFace) Text(
                    "Skin tone: ${ui.skinTone.label}. Change it on the shoot screen if faces come out too bright or too dark.",
                    fontSize = 11.sp, color = Color.Gray, modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = vm::cancelAuto) { Text("Close") } },
    )
}

/** Shifts face exposure so light skin isn't dull and deep skin isn't washed out. */
@Composable
private fun SkinToneRow(ui: UiState, vm: CameraViewModel) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text("Skin tone", color = Color.White)
        Text("Faces are exposed to look natural for this skin tone", color = Color.Gray, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            com.camlink.core.presets.SkinTone.entries.forEach { t ->
                FilterChip(ui.skinTone == t, { vm.setSkinTone(t) }, { Text(t.label) })
            }
        }
    }
}
