package com.camlink

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.camlink.analysis.AnalyzedImage
import com.camlink.analysis.BitmapAnalyzer
import com.camlink.analysis.SceneModels
import com.camlink.core.analysis.LightingAnalyzer
import com.camlink.core.camera.Camera
import com.camlink.core.camera.CameraEvent
import com.camlink.core.camera.CameraState
import com.camlink.core.camera.Setting
import com.camlink.core.exposure.Exposure
import com.camlink.core.exposure.Planner
import com.camlink.core.presets.CheckItem
import com.camlink.core.presets.Checklist
import com.camlink.core.presets.LensAdvice
import com.camlink.core.presets.LensAdvisor
import com.camlink.core.presets.Preset
import com.camlink.core.presets.ShotFacts
import com.camlink.core.presets.PresetPlan
import com.camlink.core.presets.PresetPlanner
import com.camlink.core.presets.Presets
import com.camlink.core.ptp.PtpFormat
import com.camlink.core.ptp.PtpSession
import com.camlink.core.ptp.PtpTransport
import com.camlink.core.rules.Change
import com.camlink.core.rules.RuleEngine
import com.camlink.core.rules.ShotExposure
import com.camlink.core.presets.AutoResult
import com.camlink.core.presets.FocusGuide
import com.camlink.core.presets.TestShotMeter
import com.camlink.core.presets.SceneFacts
import com.camlink.core.presets.SkinTone
import com.camlink.core.presets.StyleAdvisor
import com.camlink.core.analysis.ShotAnalysis
import com.camlink.core.library.PhotoGroup
import com.camlink.core.library.PhotoLibrary
import com.camlink.core.library.CardFile
import com.camlink.storage.LocalGroup
import com.camlink.storage.PhotoStore
import com.camlink.update.UpdateInfo
import com.camlink.update.Updater
import android.util.LruCache
import com.camlink.storage.StyleStore
import com.camlink.usb.AndroidBulkPipe
import com.camlink.usb.UsbCameraConnector
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

sealed interface Conn {
    data object Disconnected : Conn
    data object Connecting : Conn
    data class Connected(val model: String) : Conn
    data class Failed(val message: String) : Conn
}

enum class Phase { CHOOSING, READY_TO_METER, METERING, SHOOTING }

data class ShotResult(
    val name: String,
    val preview: Bitmap,
    val exposure: String,
    val notes: List<String>,
    val changes: List<String>,
    val applied: Boolean,
    /** What the light is doing on the subject, with advice. */
    val lighting: List<String> = emptyList(),
    val analysedWith: String = "",
)

/** The camera card as the photo browser sees it. */
data class CardState(
    val groups: List<PhotoGroup> = emptyList(),
    val loading: Boolean = false,
    /** Files read so far / files on the card, while loading. */
    val scanned: Int = 0,
    val total: Int = 0,
)

data class UpdateUi(
    val available: UpdateInfo? = null,
    val checking: Boolean = false,
    /** 0..1 while downloading. */
    val progress: Float? = null,
    val message: String? = null,
    /** The update dialog is open. */
    val open: Boolean = false,
    val needsPermission: Boolean = false,
)

/** Result of "Auto": the suggested styles and light advice, with the test photo. */
data class AutoUi(val result: AutoResult, val preview: Bitmap, val fromCamera: Boolean)

data class UiState(
    /** Face brightness adjustment for the subject's skin. */
    val skinTone: SkinTone = SkinTone.MEDIUM,
    /** Waiting for the Auto test shot. */
    val autoPending: Boolean = false,
    val auto: AutoUi? = null,
    /** Latest focus advice from a photo, shown on the focus item of the camera pop-up. */
    val focusNote: String? = null,
    /** The photo browser is open. */
    val showPhotos: Boolean = false,
    val card: CardState = CardState(),
    val local: List<LocalGroup> = emptyList(),
    /** Upper-case file names already saved on the phone. */
    val onPhone: Set<String> = emptySet(),
    /** Photo-browser download progress, e.g. "Saving DSC_0012.NEF (3 of 10)…". */
    val saving: String? = null,
    val update: UpdateUi = UpdateUi(),
    val conn: Conn = Conn.Disconnected,
    val camera: CameraState? = null,
    val preset: Preset? = null,
    val phase: Phase = Phase.CHOOSING,
    val plan: PresetPlan? = null,
    val lastShot: ShotResult? = null,
    val history: List<ShotResult> = emptyList(),
    val autoApply: Boolean = true,
    val importRaw: Boolean = false,
    val status: String? = null,
    val sampleVersion: Int = 0,
    /** Checklist items you ticked by hand (things the camera can't report). */
    val confirmed: Set<String> = emptySet(),
    /** Zoom/flash read from the last photo, for when the camera can't report them live. */
    val lastFacts: ShotFacts? = null,
    /** Your saved styles ("My styles" in the menu). */
    val myStyles: List<Preset> = emptyList(),
    /** Why the app closed last time, to show and copy. */
    val crashReport: String? = null,
    /** MediaPipe face + background detection on/off. */
    val useMediaPipe: Boolean = true,
    /** An error caught in the background (instead of crashing). */
    val error: String? = null,
) {
    // Never let a bad camera reading crash the screen: these are computed during drawing.
    val checklist: List<CheckItem> get() =
        runCatching { preset?.let { Checklist.build(it, camera, lastFacts, confirmed, focusNote) } }.getOrNull() ?: emptyList()
    val lensAdvice: List<LensAdvice> get() =
        runCatching { preset?.let { LensAdvisor.check(it, camera?.lens) } }.getOrNull() ?: emptyList()
}

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    private val connector = UsbCameraConnector(app)
    /** MediaPipe face + person/background models; loaded once in the background. */
    @Volatile private var models: SceneModels? = null
    val store = PhotoStore(app)
    private val styleStore = StyleStore(app)
    val updater = Updater(app)

    /** The Auto test shot, kept so choosing a suggestion needs no second test shot. */
    private data class AutoShot(val analysis: ShotAnalysis, val f: Double, val t: Double, val iso: Double)
    @Volatile private var autoShot: AutoShot? = null
    private var autoRetries = 0
    /** The camera was switched to P for a test shot and goes back to M when the photo arrives. */
    @Volatile private var restoreManual = false
    /** Direction of the camera's meter reading: +1 = positive means overexposed. Learned from the camera. */
    private val meterSign: Double get() = prefs.getFloat("meterSign", 1f).toDouble()
    /** True once a meter correction has been seen to work, so the quick no-photo reading can be trusted. */
    private val meterVerified: Boolean get() = prefs.getBoolean("meterVerified", false)

    /**
     * Gets the test shot exposed the way the camera's auto mode would. In P/A/S the camera does it
     * already. In M it tries switching to P; if the dial won't allow that (normal on the D5600), it
     * moves shutter and ISO until the camera's own light meter reads about zero.
     * Runs on the camera thread. Returns a note for the status line.
     */
    private fun prepareTestShot(cam: Camera): String {
        val st0 = runCatching { cam.readState() }.getOrNull() ?: return ""
        if (!st0.isManual) return "Test shot exposed by the camera (${st0.modeName} mode)."
        if (cam.trySetProgramMode(2L)) { restoreManual = true; return "Camera switched to P (auto exposure) for the test shot." }
        var st = st0
        var sign = meterSign
        for (i in 0 until 4) {
            val m = st.meterEv ?: return "Camera meter not available: test shot uses the current settings."
            if (kotlin.math.abs(m) < TestShotMeter.TOLERANCE_STOPS)
                return if (i == 0) "Current settings already match the camera's meter." else "Test shot set to the camera's metered exposure."
            val alloc = TestShotMeter.settingsFor(st, TestShotMeter.stopsNeeded(m, sign)) ?: return ""
            val changes = RuleEngine.manualChanges(st, alloc.shutterRaw, alloc.iso)
            if (changes.isEmpty()) return "Test shot at the limit of handheld settings."
            apply(cam, changes)
            Thread.sleep(500) // let the meter settle
            val st2 = runCatching { cam.readState() }.getOrNull() ?: return ""
            val m2 = st2.meterEv
            if (m2 != null) {
                when {
                    TestShotMeter.signLooksInverted(m, m2) -> {
                        sign = -sign
                        prefs.edit().putFloat("meterSign", sign.toFloat()).putBoolean("meterVerified", true).apply()
                    }
                    kotlin.math.abs(m2) < kotlin.math.abs(m) -> prefs.edit().putBoolean("meterVerified", true).apply()
                    kotlin.math.abs(m2 - m) < 0.1 -> return "Camera meter isn't responding (half-press the shutter to wake it): test shot uses the current settings."
                }
            }
            st = st2
        }
        return "Test shot set close to the camera's metered exposure."
    }

    /** Puts the camera back in M after a P-mode test shot. */
    private fun restoreManualMode(cam: Camera) {
        if (!restoreManual) return
        restoreManual = false
        if (!cam.trySetProgramMode(1L)) _ui.update { it.copy(status = "Turn the mode dial back to M so the app can set the exposure.") }
    }

    /** Where the subject was in the last photo, to notice when the focus point should move. */
    private var lastFocusZone: String? = null

    /** Every camera call runs on this one thread: PTP is strictly one transaction at a time. */
    private val camThread = Executors.newSingleThreadExecutor { Thread(it, "camera-ptp") }.asCoroutineDispatcher()
    private var pipe: AndroidBulkPipe? = null
    private var camera: Camera? = null
    private var loop: Job? = null

    private val prefs = CrashLog.prefs(app)

    /** Anything that goes wrong in the background is shown on screen instead of closing the app. */
    private val onError = CoroutineExceptionHandler { _, e ->
        CrashLog.done()
        _ui.update { it.copy(error = "${e.javaClass.simpleName}: ${e.message}\n" + e.stackTrace.take(6).joinToString("\n") { "  at $it" }) }
    }

    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == UsbManager.ACTION_USB_DEVICE_DETACHED) disconnect("Camera unplugged")
        }
    }

    init {
        val report = CrashLog.takeReport()
        var useMp = prefs.getBoolean("mediapipe", true)
        if (report?.nativeStage?.startsWith("mediapipe") == true) {
            // It crashed inside MediaPipe: switch it off so the app keeps working.
            useMp = false
            prefs.edit().putBoolean("mediapipe", false).apply()
        }
        _ui.update {
            it.copy(
                crashReport = report?.text?.let { t ->
                    if (report.nativeStage?.startsWith("mediapipe") == true)
                        "$t\n\nFace & background detection has been switched off so the app keeps working. You can turn it back on in the Shoot screen."
                    else t
                },
                useMediaPipe = useMp,
                skinTone = runCatching { SkinTone.valueOf(prefs.getString("skin", "MEDIUM")!!) }.getOrDefault(SkinTone.MEDIUM),
            )
        }
        if (useMp) loadModels()
        viewModelScope.launch(Dispatchers.IO + onError) { _ui.update { it.copy(myStyles = styleStore.load()) } }
        refreshLocal()
        checkForUpdates(userAsked = false)
        viewModelScope.launch {
            Updater.installMessages.collect { m -> if (m != null) _ui.update { it.copy(update = it.update.copy(message = m, progress = null, open = true)) } }
        }
        ContextCompat.registerReceiver(app, detachReceiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_EXPORTED)
    }

    private fun loadModels() {
        if (models != null) return
        viewModelScope.launch(Dispatchers.Default + onError) {
            CrashLog.stage("mediapipe: loading models")
            models = runCatching { SceneModels(getApplication()) }.getOrNull()
            CrashLog.done()
        }
    }

    fun setUseMediaPipe(on: Boolean) {
        prefs.edit().putBoolean("mediapipe", on).apply()
        _ui.update { it.copy(useMediaPipe = on) }
        if (on) loadModels()
    }

    private val activeModels: SceneModels? get() = if (_ui.value.useMediaPipe) models else null

    fun dismissCrash() = _ui.update { it.copy(crashReport = null) }
    fun dismissError() = _ui.update { it.copy(error = null) }

    // ---- Connection -------------------------------------------------------------------------

    fun connect() {
        if (_ui.value.conn is Conn.Connecting || _ui.value.conn is Conn.Connected) return
        _ui.update { it.copy(conn = Conn.Connecting) }
        viewModelScope.launch(onError) {
            val device = connector.findCamera()
            if (device == null) {
                _ui.update { it.copy(conn = Conn.Failed("No camera found. Plug it in with a USB-OTG cable and switch it ON")) }
                return@launch
            }
            if (!connector.requestPermission(device)) {
                _ui.update { it.copy(conn = Conn.Failed("USB permission denied")) }
                return@launch
            }
            runCatching {
                withContext(camThread) {
                    val p = connector.open(device)
                    pipe = p
                    val cam = Camera(PtpSession(PtpTransport(p)))
                    val info = cam.connect()
                    camera = cam
                    info.model to cam.readState()
                }
            }.onSuccess { (model, state) ->
                _ui.update { it.copy(conn = Conn.Connected(model), camera = state) }
                startEventLoop()
            }.onFailure { e ->
                withContext(camThread) { pipe?.close(); pipe = null; camera = null }
                _ui.update { it.copy(conn = Conn.Failed(e.message ?: e.toString())) }
            }
        }
    }

    fun disconnect(reason: String? = null) {
        loop?.cancel()
        viewModelScope.launch(camThread + onError) {
            runCatching { camera?.disconnect() }
            runCatching { pipe?.close() }
            camera = null; pipe = null
            _ui.update { it.copy(conn = if (reason != null) Conn.Failed(reason) else Conn.Disconnected, camera = null) }
        }
    }

    private fun startEventLoop() {
        loop?.cancel()
        loop = viewModelScope.launch(camThread + onError) {
            var errors = 0
            var tick = 0
            while (isActive) {
                val cam = camera ?: break
                try {
                    val events = cam.pollEvents()
                    errors = 0
                    val added = events.filterIsInstance<CameraEvent.NewObject>().map { it.handle }
                    if (added.isNotEmpty()) handleNewObjects(cam, added)
                    // Zoom and flash changes don't always raise an event: re-read every ~1.5 s.
                    val refresh = CameraEvent.SettingsChanged in events || ++tick % 6 == 0
                    if (refresh) _ui.update { it.copy(camera = cam.readState()) }
                } catch (t: Throwable) {
                    CrashLog.done()
                    _ui.update { it.copy(error = "${t.javaClass.simpleName}: ${t.message}") }
                    if (++errors >= 5) { disconnect("Lost connection: ${t.message}"); break }
                }
                delay(250)
            }
        }
    }

    // ---- Styles -----------------------------------------------------------------------------

    fun choosePreset(p: Preset) {
        lastFocusZone = null
        _ui.update { it.copy(focusNote = null, preset = p, phase = Phase.READY_TO_METER, plan = null, status = null, confirmed = emptySet()) }
        prepareCamera(p)
    }

    /** Sets what the app can set straight away (release mode), so the checklist only asks for the rest. */
    private fun prepareCamera(p: Preset) {
        val cam = camera ?: return
        viewModelScope.launch(camThread + onError) {
            runCatching {
                val st = cam.readState()
                Checklist.driveValueToSet(p, st)?.let { cam.set(st.driveMode!!, it) }
                _ui.update { it.copy(camera = cam.readState()) }
            }
        }
    }

    fun confirm(id: String) = _ui.update { it.copy(confirmed = it.confirmed + id) }

    fun backToStyles() = _ui.update { it.copy(preset = null, phase = Phase.CHOOSING, plan = null, status = null) }

    fun setSample(presetId: String, uri: Uri) = viewModelScope.launch(Dispatchers.IO + onError) {
        runCatching { store.setSample(presetId, uri) }
        _ui.update { it.copy(sampleVersion = it.sampleVersion + 1) }
    }

    fun sampleBitmap(presetId: String): Bitmap? {
        val bytes = store.sampleFile(presetId)?.readBytes()
            ?: styleStore.imageFile(presetId).takeIf { it.exists() }?.readBytes()
            ?: store.bundledSample(presetId) ?: return null
        // Cards are small: decode at roughly 500 px, not the full 24 MP.
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, b)
        var sample = 1
        while (maxOf(b.outWidth, b.outHeight) / (sample * 2) >= 500) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Build a style from any photo you like: its EXIF and brightness become the targets. */
    /** The example photo behind the current "Match my own photo" style, kept so it can be saved. */
    private var referenceBytes: ByteArray? = null

    fun useReferencePhoto(uri: Uri) = viewModelScope.launch(Dispatchers.Default + onError) {
        val bytes = store.readUri(uri)
        val a = bytes?.let { BitmapAnalyzer.analyze(it, activeModels) }
        if (a == null) { _ui.update { it.copy(status = "Couldn't read that photo") }; return@launch }
        val diameter = a.lens.focalMm?.let { fl -> a.exposure.fNumber?.let { f -> fl / f } }
        val preset = Presets.fromReference(
            a.analysis, a.exposure.fNumber, a.exposure.exposureSec,
            refFocal35mm = a.lens.focal35mm, refFlashFired = a.lens.flashFired, refBlurDiameterMm = diameter,
        )
        referenceBytes = bytes
        _ui.update {
            it.copy(preset = preset, phase = Phase.READY_TO_METER, plan = null, status = describeReference(a), confirmed = emptySet())
        }
        prepareCamera(preset)
    }

    /** Adds the current example-photo style to the menu under [name]. */
    fun saveCurrentStyle(name: String) {
        val p = _ui.value.preset ?: return
        viewModelScope.launch(Dispatchers.IO + onError) {
            val saved = styleStore.save(p.copy(title = name.ifBlank { "My style" }, subtitle = "From your photo"), referenceBytes)
            _ui.update { it.copy(myStyles = styleStore.load(), preset = saved, status = "Saved \"${saved.title}\" to My styles") }
        }
    }

    fun deleteStyle(id: String) = viewModelScope.launch(Dispatchers.IO + onError) {
        styleStore.delete(id)
        _ui.update { it.copy(myStyles = styleStore.load(), sampleVersion = it.sampleVersion + 1) }
    }

    private fun describeReference(a: AnalyzedImage): String {
        val e = a.exposure
        val shot = listOfNotNull(
            a.lens.focal35mm?.let { "${it.toInt()}mm (full-frame equiv.)" } ?: a.lens.focalMm?.let { "${it.toInt()}mm" },
            e.fNumber?.let { "f/%.1f".format(it) }, e.exposureSec?.let { Exposure.formatShutter(it) }, e.iso?.let { "ISO $it" },
        ).joinToString(" ").ifEmpty { "no EXIF settings" }
        val subject = a.analysis.faceMeanLuma?.let { "face brightness ${(it * 100).toInt()}%" } ?: "scene brightness ${(a.analysis.centerMeanLuma * 100).toInt()}%"
        return "Reference: $shot, $subject"
    }

    // ---- Metering + shooting ----------------------------------------------------------------

    /**
     * Measures the light. Uses the camera's own meter when it can (instant, no photo);
     * otherwise, or when [forceTestShot], fires a test shot and measures that.
     */
    fun meter(forceTestShot: Boolean = false) {
        val cam = camera ?: return
        val preset = _ui.value.preset ?: return
        if (!forceTestShot) {
            viewModelScope.launch(camThread + onError) {
                CrashLog.stage("measure light: reading camera meter")
                val st = runCatching { cam.readState() }.getOrNull()
                // The no-photo reading depends on the meter's direction, so use it only once that is confirmed.
                val ev = st?.takeIf { meterVerified }?.let { PresetPlanner.meterEv100(it, meterSign) }
                if (st != null && ev != null) {
                    CrashLog.stage("measure light: planning from meter EV ${"%.1f".format(ev)}")
                    val plan = PresetPlanner.plan(preset, ev, st)
                    CrashLog.stage("measure light: applying ${plan.changes.size} settings")
                    val applied = apply(cam, plan.changes)
                    CrashLog.done()
                    val notes = listOf("From the camera's light meter (no photo taken). Your first photo fine-tunes it.") + plan.notes
                    _ui.update {
                        it.copy(plan = plan.copy(notes = notes), phase = Phase.SHOOTING, camera = cam.readState(),
                            status = if (applied) "Ready for \"${preset.title}\": ${plan.summary}" else "Some settings were refused by the camera")
                    }
                } else meter(forceTestShot = true)
            }
            return
        }
        CrashLog.done()
        _ui.update { it.copy(phase = Phase.METERING, status = "Taking a test shot to measure the light…") }
        viewModelScope.launch(camThread + onError) {
            val note = prepareTestShot(cam)
            if (note.isNotEmpty()) _ui.update { it.copy(status = "Taking a test shot to measure the light… $note") }
            runCatching { cam.capture() }.onFailure { e ->
                _ui.update { it.copy(status = "Camera didn't fire (${e.message}). Press the shutter on the camera yourself — the next photo will be the test shot.") }
            }
        }
    }

    fun capture() {
        val cam = camera ?: return
        viewModelScope.launch(camThread + onError) {
            runCatching { cam.capture() }.onFailure { e -> _ui.update { it.copy(status = "Capture failed: ${e.message}. Is focus locked?") } }
        }
    }

    /**
     * New photos from one poll. With RAW+JPEG the camera reports both files together:
     * the JPEG drives analysis, and the RAW is only imported (if enabled).
     */
    private fun handleNewObjects(cam: Camera, handles: List<Long>) {
        val items = handles.mapNotNull { h -> runCatching { h to cam.objectInfo(h) }.getOrNull() }
            .filter { it.second.format != PtpFormat.ASSOCIATION }
        val jpegs = items.filter { it.second.isJpeg }
        val raws = items.filter { it.second.isRaw }

        if (_ui.value.importRaw) for ((h, info) in raws) {
            _ui.update { it.copy(status = "Importing ${info.filename}…") }
            runCatching { store.saveToGallery(info.filename, cam.download(h, info).bytes, raw = true) }
                .onSuccess { markOnPhone(info.filename) }
        }
        for ((h, info) in jpegs) {
            _ui.update { it.copy(status = "Importing ${info.filename}…") }
            CrashLog.stage("photo: downloading ${info.filename} (${info.compressedSize / 1024} KB)")
            val img = cam.download(h, info)
            CrashLog.stage("photo: saving ${info.filename}")
            store.saveToGallery(info.filename, img.bytes, raw = false)
            markOnPhone(info.filename)
            CrashLog.stage("photo: analysing ${info.filename}")
            val analyzed = BitmapAnalyzer.analyze(img.bytes, activeModels)
            if (analyzed == null) { CrashLog.done(); continue }
            CrashLog.stage("photo: deciding settings for ${info.filename}")
            process(cam, info.filename, analyzed)
            CrashLog.done()
        }
        if (jpegs.isEmpty()) raws.lastOrNull()?.let { (h, info) ->
            if (!rawOnlyFallback(cam, h, info.filename))
                _ui.update { it.copy(status = "${info.filename}: RAW-only shots need the dial on M for analysis. Shoot RAW+JPEG for best results") }
        }
    }

    /** RAW-only shooting: analyse Nikon's embedded preview, take exposure from the camera's current settings. */
    private fun rawOnlyFallback(cam: Camera, handle: Long, name: String): Boolean {
        if (_ui.value.camera?.isManual != true) return false
        val preview = runCatching { cam.preview(handle) }.getOrNull() ?: return false
        val a = BitmapAnalyzer.analyze(preview, activeModels) ?: return false
        val st = _ui.value.camera!!
        val exp = ShotExposure(st.shutter?.raw?.let(Exposure::shutterSeconds), st.fNumber?.raw?.let(Exposure::fNumber), st.iso?.raw)
        process(cam, name, a.copy(exposure = exp))
        return true
    }

    private fun process(cam: Camera, name: String, img: AnalyzedImage) {
        _ui.update { it.copy(lastFacts = ShotFacts(img.lens.focalMm, img.lens.flashFired)) }
        // In the style menu, a photo taken with the camera's own shutter button is a test shot for Auto.
        restoreManualMode(cam)
        val u0 = _ui.value
        if (u0.autoPending || (u0.preset == null && !u0.showPhotos)) { handleAuto(cam, img, allowRetry = u0.autoPending); return }
        val state = cam.readState()
        val ui = _ui.value
        val preset = (ui.preset ?: Presets.ALL.first()).withSkinTone(ui.skinTone)
        val focusAdvice = runCatching { FocusGuide.afterShot(preset, img.analysis, img.focus, lastFocusZone) }.getOrNull()
        img.analysis.face?.let { lastFocusZone = FocusGuide.zoneOf(it, img.analysis.width, img.analysis.height) }
        if (focusAdvice != null) _ui.update { it.copy(focusNote = focusAdvice.text, confirmed = it.confirmed - "focus") }
        val focusNotes = listOfNotNull(focusAdvice?.text?.let { "Focus: $it" })
        val exp = img.exposure
        val lighting = LightingAnalyzer.assess(img.analysis, preset.isPortrait).advice
        val source = if (img.analysis.segmented) "MediaPipe face + background" else "basic face detector"
        val expText = listOfNotNull(
            exp.fNumber?.let { "f/%.1f".format(it) }, exp.exposureSec?.let { Exposure.formatShutter(it) }, exp.iso?.let { "ISO $it" },
        ).joinToString("  ")

        if (ui.phase == Phase.METERING || ui.phase == Phase.READY_TO_METER) {
            val f = exp.fNumber ?: state.fNumber?.raw?.let(Exposure::fNumber)
            val t = exp.exposureSec ?: state.shutter?.raw?.let(Exposure::shutterSeconds)
            val iso = (exp.iso ?: state.iso?.raw)?.toDouble()
            if (f == null || t == null || iso == null) {
                _ui.update { it.copy(status = "Test shot has no exposure info; can't measure light", camera = state) }
                return
            }
            val ev = Planner.meteredEv100(img.analysis, f, t, iso, preset.faceTargetLuma, preset.sceneTargetLuma, preset.meterFace, preset.meterBackground)
            val plan = PresetPlanner.plan(preset, ev, state)
            val applied = apply(cam, plan.changes)
            val shot = ShotResult(name, img.preview, expText, focusNotes + plan.notes, plan.changes.map { it.label }, applied, lighting, source)
            _ui.update {
                it.copy(
                    plan = plan, phase = Phase.SHOOTING, camera = cam.readState(), lastShot = shot,
                    history = (listOf(shot) + it.history).take(30),
                    status = "Ready for \"${preset.title}\": ${plan.summary}",
                )
            }
            return
        }

        val decision = RuleEngine.decide(img.analysis, exp, state, preset.requirements(ui.autoApply))
        val applied = ui.autoApply && apply(cam, decision.changes)
        val shot = ShotResult(name, img.preview, expText, focusNotes + decision.notes, decision.changes.map { it.label }, applied, lighting, source)
        _ui.update {
            it.copy(
                camera = if (applied) cam.readState() else state, lastShot = shot,
                history = (listOf(shot) + it.history).take(30),
                status = when {
                    decision.changes.isEmpty() -> "$name looks right for \"${preset.title}\""
                    applied -> "Adjusted for next shot"
                    else -> "Suggested changes (auto-adjust is off)"
                },
            )
        }
    }

    /** Applies changes in order; returns true if all succeeded. */
    private fun apply(cam: Camera, changes: List<Change>): Boolean {
        var ok = true
        for (c in changes) runCatching { cam.set(c.setting, c.newRaw) }.onFailure { ok = false }
        return ok
    }

    // ---- Manual control from the phone --------------------------------------------------------

    fun step(setting: Setting, direction: Int) {
        val cam = camera ?: return
        // Sort so ◀/▶ always mean smaller/larger number, whatever order the camera lists them in.
        val sorted = setting.allowed.sorted()
        val i = sorted.indexOf(setting.raw)
        val next = sorted.getOrNull((if (i < 0) 0 else i) + direction) ?: return
        viewModelScope.launch(camThread + onError) {
            runCatching { cam.set(setting, next) }
                .onFailure { e -> _ui.update { it.copy(status = e.message) } }
            runCatching { cam.readState() }.onSuccess { s -> _ui.update { it.copy(camera = s) } }
        }
    }

    fun setAutoApply(v: Boolean) = _ui.update { it.copy(autoApply = v) }
    fun setImportRaw(v: Boolean) = _ui.update { it.copy(importRaw = v) }

    // ---- Skin tone ------------------------------------------------------------------------

    fun setSkinTone(t: SkinTone) {
        prefs.edit().putString("skin", t.name).apply()
        _ui.update { it.copy(skinTone = t) }
    }

    // ---- Auto: pick a style from a test shot ------------------------------------------------

    /** Takes a test shot; the photo is read by [handleAuto] instead of the normal per-shot tuning. */
    fun autoSuggest() {
        val cam = camera ?: return
        autoRetries = 0
        _ui.update { it.copy(autoPending = true, auto = null, status = "Auto: taking a test shot to read the scene and the light…") }
        viewModelScope.launch(camThread + onError) {
            val note = prepareTestShot(cam)
            _ui.update { it.copy(status = "Auto: taking a test shot… $note".trim()) }
            runCatching { cam.capture() }.onFailure { e ->
                _ui.update { it.copy(status = "Camera didn't fire (${e.message}). Press the shutter on the camera: the next photo is the test shot.") }
            }
        }
    }

    /** Auto from a photo on the phone (no camera needed). Needs the camera settings stored in the photo. */
    fun autoFromPhoto(uri: Uri) = viewModelScope.launch(Dispatchers.Default + onError) {
        _ui.update { it.copy(status = "Reading the photo…") }
        val img = store.readUri(uri)?.let { BitmapAnalyzer.analyze(it, activeModels) }
        if (img == null) { _ui.update { it.copy(status = "Couldn't read that photo") }; return@launch }
        handleAuto(null, img)
    }

    fun cancelAuto() { autoShot = null; _ui.update { it.copy(auto = null, autoPending = false, status = null) } }

    private fun handleAuto(cam: Camera?, img: AnalyzedImage, allowRetry: Boolean = true) {
        val state = cam?.let { runCatching { it.readState() }.getOrNull() }
        val f = img.exposure.fNumber ?: state?.fNumber?.raw?.let(Exposure::fNumber)
        val t = img.exposure.exposureSec ?: state?.shutter?.raw?.let(Exposure::shutterSeconds)
        val iso = (img.exposure.iso ?: state?.iso?.raw)?.toDouble()
        if (f == null || t == null || iso == null) {
            _ui.update {
                it.copy(autoPending = false, status = if (cam == null)
                    "That photo has no camera settings stored (apps like WhatsApp remove them). Use a photo straight from a camera."
                    else "The test shot has no exposure info; can't read the light")
            }
            return
        }
        val mean = img.analysis.meanLuma
        // Nearly black or white test shot: the light can't be read reliably. Fix the shutter and shoot again.
        if (cam != null && state != null && state.isManual && (mean < 0.05 || mean > 0.92) && allowRetry && autoRetries < 2) {
            val stops = Exposure.log2(Exposure.srgbToLinear(0.46) / Exposure.srgbToLinear(mean.coerceIn(0.01, 0.99))) * 1.5
            val shutter = state.shutter
            val target = t * Math.pow(2.0, stops)
            val raw = shutter?.allowed?.minByOrNull { r -> Exposure.shutterSeconds(r)?.let { kotlin.math.abs(Exposure.log2(it / target)) } ?: 99.0 }
            if (shutter != null && raw != null && raw != shutter.raw && shutter.writable) {
                autoRetries++
                _ui.update { it.copy(status = "Test shot was too ${if (stops > 0) "dark" else "bright"}: retrying at ${Exposure.formatShutterRaw(raw)}…") }
                runCatching { cam.set(shutter, raw); cam.capture() }
                    .onFailure { e -> _ui.update { it.copy(status = "Retry failed (${e.message}). Press the shutter on the camera.") } }
                return
            }
        }
        val ev = Planner.meteredEv100(f, t, iso, mean, 0.46)
        val result = StyleAdvisor.suggest(SceneFacts(img.analysis, ev, img.faceCount, img.warmth, img.topLuma))
        autoShot = AutoShot(img.analysis, f, t, iso)
        val poorShot = mean < 0.05 || mean > 0.92
        _ui.update {
            it.copy(
                autoPending = false, auto = AutoUi(result, img.preview, cam != null),
                status = if (poorShot) "The test shot was nearly ${if (mean < 0.05) "black" else "white"}, so the light reading is rough. Tap Take test shot for a better one." else null,
            )
        }
    }

    /** Uses a suggested style; with the camera connected, it is set up straight from the test shot. */
    fun useSuggestion(p: com.camlink.core.presets.Preset) {
        val shot = autoShot
        val fromCamera = _ui.value.auto?.fromCamera == true
        _ui.update { it.copy(auto = null) }
        choosePreset(p)
        val cam = camera ?: return
        if (shot == null || !fromCamera) return
        viewModelScope.launch(camThread + onError) {
            val st = cam.readState()
            val eff = p.withSkinTone(_ui.value.skinTone)
            val ev = Planner.meteredEv100(shot.analysis, shot.f, shot.t, shot.iso, eff.faceTargetLuma, eff.sceneTargetLuma, eff.meterFace, eff.meterBackground)
            val plan = PresetPlanner.plan(eff, ev, st)
            val applied = apply(cam, plan.changes)
            _ui.update {
                it.copy(
                    plan = plan.copy(notes = listOf("Measured from the Auto test shot.") + plan.notes),
                    phase = Phase.SHOOTING, camera = cam.readState(),
                    status = if (applied) "Ready for \"${p.title}\": ${plan.summary}" else "Some settings were refused by the camera",
                )
            }
        }
    }

    // ---- Photo browser -----------------------------------------------------------------------

    fun openPhotos(open: Boolean) {
        _ui.update { it.copy(showPhotos = open) }
        if (open) { refreshLocal(); if (_ui.value.card.groups.isEmpty()) loadCard() }
    }

    private val infoCache = HashMap<Long, CardFile>()
    private val thumbCache = LruCache<Long, Bitmap>(300)
    private var cardJob: Job? = null

    /** Reads the card: newest photos first, shown as they are read. */
    fun loadCard() {
        val cam = camera ?: return
        cardJob?.cancel()
        cardJob = viewModelScope.launch(camThread + onError) {
            _ui.update { it.copy(card = it.card.copy(loading = true, scanned = 0)) }
            try {
                val handles = cam.listHandles()
                val files = ArrayList<CardFile>(handles.size)
                handles.forEachIndexed { i, h ->
                    if (!isActive) return@launch
                    val f = infoCache[h] ?: runCatching { CardFile(h, cam.objectInfo(h)) }.getOrNull()?.also { infoCache[h] = it }
                    if (f != null) files += f
                    if (i % 40 == 39 || i == handles.lastIndex)
                        _ui.update { it.copy(card = CardState(PhotoLibrary.group(files), true, i + 1, handles.size)) }
                }
                if (handles.isEmpty()) _ui.update { it.copy(card = CardState()) }
            } finally {
                _ui.update { it.copy(card = it.card.copy(loading = false)) }
            }
        }
    }

    suspend fun cardThumbnail(handle: Long): Bitmap? {
        thumbCache.get(handle)?.let { return it }
        val cam = camera ?: return null
        val bytes = withContext(camThread) { runCatching { cam.thumbnail(handle) }.getOrNull() } ?: return null
        return withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }?.also { thumbCache.put(handle, it) }
    }

    /** Bigger preview for the full-screen view (Nikon's large preview, about 1–2 MP). */
    suspend fun cardPreview(handle: Long): Bitmap? {
        val cam = camera ?: return null
        val bytes = withContext(camThread) { runCatching { cam.preview(handle) }.getOrNull() } ?: return null
        return withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = if (bytes.size > 1_500_000) 2 else 1 })
        }
    }

    suspend fun localThumbnail(g: LocalGroup): Bitmap? = withContext(Dispatchers.IO) {
        (g.jpeg ?: g.raw)?.let { store.localThumbnail(it) }
    }

    fun refreshLocal() = viewModelScope.launch(Dispatchers.IO + onError) {
        val local = store.listLocal()
        val names = local.flatMap { listOfNotNull(it.jpeg?.name, it.raw?.name) }.map { it.uppercase() }.toSet()
        _ui.update { it.copy(local = local, onPhone = names) }
    }

    private fun markOnPhone(name: String) = _ui.update { it.copy(onPhone = it.onPhone + name.uppercase()) }

    /** Saves the chosen files of these photos to the phone, skipping ones already saved. */
    fun savePhotos(groups: List<PhotoGroup>, jpeg: Boolean, raw: Boolean) {
        val cam = camera ?: return
        val files = groups.flatMap { listOfNotNull(if (jpeg) it.jpeg else null, if (raw) it.raw else null) }
            .filter { it.info.filename.uppercase() !in _ui.value.onPhone }
        if (files.isEmpty()) { _ui.update { it.copy(status = "Already on the phone") }; return }
        viewModelScope.launch(camThread + onError) {
            var ok = 0
            try {
                files.forEachIndexed { i, f ->
                    val mb = f.info.compressedSize / 1_048_576.0
                    _ui.update { it.copy(saving = "Saving ${f.info.filename} (${"%.0f".format(mb)} MB) · ${i + 1} of ${files.size}…") }
                    CrashLog.stage("browser: downloading ${f.info.filename}")
                    val bytes = cam.download(f.handle, f.info).bytes
                    withContext(Dispatchers.IO) { store.saveToGallery(f.info.filename, bytes, f.info.isRaw) }
                        ?: error("Phone refused to save ${f.info.filename}")
                    markOnPhone(f.info.filename)
                    ok++
                }
                CrashLog.done()
            } finally {
                _ui.update { it.copy(saving = null, status = "Saved $ok of ${files.size} to the phone (Pictures/CamLink)") }
                refreshLocal()
            }
        }
    }

    // ---- Updates from GitHub --------------------------------------------------------------

    private fun setUpdate(f: (UpdateUi) -> UpdateUi) = _ui.update { it.copy(update = f(it.update)) }

    /** On start this is silent unless an update exists; from the menu it always reports. */
    fun checkForUpdates(userAsked: Boolean = true) {
        if (_ui.value.update.checking) return
        setUpdate { it.copy(checking = true, open = it.open || userAsked, message = if (userAsked) "Checking GitHub…" else it.message) }
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching { updater.check() }
            setUpdate { u ->
                r.fold(
                    onSuccess = { info ->
                        if (info != null) u.copy(checking = false, available = info, open = true, message = null)
                        else u.copy(checking = false, available = null, message = if (userAsked) "You have the latest version (build ${updater.currentBuild})." else u.message)
                    },
                    onFailure = { e -> u.copy(checking = false, message = if (userAsked) "Couldn't check: ${e.message}" else u.message) },
                )
            }
        }
    }

    /** Back from Android's "Install unknown apps" screen: carry on with the update. */
    fun onResume() {
        val u = _ui.value.update
        if (u.needsPermission && updater.canInstall()) installUpdate()
    }

    fun openUpdates() = setUpdate { it.copy(open = true, message = null) }
    fun closeUpdates() = setUpdate { it.copy(open = false, message = null) }
    fun setUpdateToken(t: String) { updater.token = t; checkForUpdates() }

    fun installUpdate() {
        val info = _ui.value.update.available ?: return
        if (!updater.canInstall()) {
            // Android asks once whether CamLink may install apps; come back and tap Update again.
            setUpdate { it.copy(needsPermission = true) }
            getApplication<Application>().startActivity(updater.installPermissionIntent())
            return
        }
        setUpdate { it.copy(progress = 0f, needsPermission = false, message = null) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val apk = updater.download(info) { p -> setUpdate { it.copy(progress = p) } }
                setUpdate { it.copy(message = "Installing… confirm on the next screen if Android asks.") }
                updater.install(apk)
            }.onFailure { e -> setUpdate { it.copy(progress = null, message = "Update failed: ${e.message}") } }
        }
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(detachReceiver) }
        loop?.cancel()
        runCatching { camera?.disconnect() }
        runCatching { pipe?.close() }
        camThread.close()
        models?.close()
    }
}
