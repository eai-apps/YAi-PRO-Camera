package expo.modules.proengine

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest as R
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** A finished photo as the camera gave it. */
internal class Shot(val jpeg: ByteArray, val dng: ByteArray?)

/**
 * One open camera. All calls come on the thread of the stage ([hand]).
 * It asks the phone for the best set of streams first and gives up the extras one by one until the phone agrees.
 */
internal class Eye(private val manager: CameraManager, private val hand: Handler, val lens: Lens, private val setup: Setup, private val small: Boolean, val texture: Int, private val events: Events) {
    interface Events { fun frame(eye: Eye); fun opened(eye: Eye); fun lost(eye: Eye, words: String, busy: Boolean) }
    private var device: CameraDevice? = null; private var session: CameraCaptureSession? = null
    val picture = SurfaceTexture(texture); private val target = Surface(picture)
    private var still: ImageReader? = null; private var negative: ImageReader? = null
    var size = Size(1280, 720); private set
    val matrix = FloatArray(16); var pending = 0; var seen = false; var closed = false; private set
    var wish = Hand(emptyMap()); var zoom = 1f; private var spot: MeteringRectangle? = null; private var held = false; private var focused = false
    @Volatile var result: TotalCaptureResult? = null; private set
    var stillSize = Size(0, 0); private set; val canPhoto get() = still != null; val canRaw get() = negative != null
    private val fast = setup.mode == "slow"
    private var tries = 0; private var drops = 0

    /** Width / height of the picture when the phone is held upright. */
    val upright get() = if (lens.sensorTurn % 180 != 0) size.height.toFloat() / size.width else size.width.toFloat() / size.height
    private fun guard(work: () -> Unit) { try { if (!closed) work() } catch (e: Throwable) { Log.w(TAG, "eye", e); if (!closed) events.lost(this, e.message ?: "Камера не ответила", false) } }

    private fun choose() {
        val all = lens.textures(); val wantedShape = if (setup.film) setup.width.toDouble() / setup.height else if (setup.shape > 1.6) 16.0 / 9 else 4.0 / 3
        fun shape(s: Size) = abs(s.width.toDouble() / s.height - wantedShape) < .02
        size = when {
            small -> all.filter { shape(it) && it.width <= 1920 }.minByOrNull { abs(it.width - 1280) }
            // A long exposure is painted from the running picture, so it takes the largest one that still runs well.
            setup.trace.isNotEmpty() -> all.filter { shape(it) && it.width <= 3300 && lens.rate(it) >= 24 }.maxByOrNull { it.width }
            setup.film -> all.firstOrNull { it.width == setup.width && it.height == setup.height } ?: all.filter { shape(it) && it.width <= setup.width }.maxByOrNull { it.width }
            else -> all.filter { shape(it) && it.width <= 1920 }.maxByOrNull { it.width }
        } ?: all.filter { it.width <= 1920 }.maxByOrNull { it.width.toLong() * it.height } ?: all.first()
        if (fast) size = lens.fast().keys.firstOrNull { it.width == setup.width && it.height == setup.height } ?: error("Этот объектив не снимает замедленно")
        picture.setDefaultBufferSize(size.width, size.height)
        picture.setOnFrameAvailableListener({ pending++; events.frame(this) }, hand)
    }
    private fun readers(level: Int) {
        still?.close(); negative?.close(); still = null; negative = null
        // 0: everything, 1: without RAW, 2: a photo no bigger than the film, 3: picture only.
        if (small || fast || level >= 3) return
        val shape = if (setup.film) size.width.toDouble() / size.height else if (setup.shape > 1.6) 16.0 / 9 else 4.0 / 3
        val jpegs = lens.map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: return
        val fits = jpegs.filter { abs(it.width.toDouble() / it.height - shape) < .03 }.ifEmpty { jpegs }
        val photo = (if (setup.film || level == 2 || setup.trace.isNotEmpty()) fits.filter { it.width <= max(size.width, 1920) }.ifEmpty { fits } else fits).maxByOrNull { it.width.toLong() * it.height } ?: return
        stillSize = photo; still = ImageReader.newInstance(photo.width, photo.height, ImageFormat.JPEG, 3)
        if (setup.dng && !setup.film && lens.raw && level == 0) lens.map.getOutputSizes(ImageFormat.RAW_SENSOR).maxByOrNull { it.width.toLong() * it.height }?.let { negative = ImageReader.newInstance(it.width, it.height, ImageFormat.RAW_SENSOR, 2) }
    }

    @SuppressLint("MissingPermission")
    fun open(): Unit = guard {
        if (tries == 0) choose()
        val again = { words: String -> if (!closed) if (tries++ < 8) hand.postDelayed({ open() }, 300) else events.lost(this, words, true) }
        try {
            manager.openCamera(lens.id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) { if (closed) { camera.close(); return }; device = camera; guard { connect(0) } }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); if (device === camera) { device = null; if (!closed) events.lost(this@Eye, "Камеру забрала другая программа", true) } }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); device = null; session = null; if (seen) { if (!closed) events.lost(this@Eye, "Камера телефона остановилась ($error)", true) } else again("Камера занята ($error)") }
            }, hand)
        } catch (e: CameraAccessException) { again("Камера занята (${e.reason})") }
    }
    private fun connect(level: Int) {
        val camera = device ?: return
        drops = level; readers(level)
        val surfaces = listOfNotNull(target, still?.surface, negative?.surface)
        val state = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) = guard { session = s; repeat(); events.opened(this@Eye) }
            override fun onConfigureFailed(s: CameraCaptureSession) = guard { if (level < 3 && !fast && !small) connect(level + 1) else error("Телефон не принял эти настройки камеры") }
        }
        try {
            if (fast) { @Suppress("DEPRECATION") camera.createConstrainedHighSpeedCaptureSession(listOf(target), state, hand); return }
            val outputs = surfaces.map { s -> OutputConfiguration(s).also { if (lens.physical != null) it.setPhysicalCameraId(lens.physical) } }
            val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, Executor { hand.post(it) }, state)
            config.sessionParameters = request(false).build()
            camera.createCaptureSession(config)
        } catch (e: Exception) { if (level < 3 && !fast && !small && device != null) { Log.w(TAG, "streams $level", e); connect(level + 1) } else throw e }
    }

    private fun <T> has(key: C.Key<IntArray>, value: Int, then: (Int) -> T) { if (lens.traits.get(key)?.contains(value) == true) then(value) }
    /** Every wish of the person written into one request to the camera. */
    private fun request(photo: Boolean, flash: String = "off"): R.Builder {
        val b = device!!.createCaptureRequest(if (photo) CameraDevice.TEMPLATE_STILL_CAPTURE else if (setup.film) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
        val t = lens.traits; val w = wish
        // Pace
        val rates = lens.ranges(); val f = if (setup.mode == "lapse") 30 else setup.fps
        if (fast) b.set(R.CONTROL_AE_TARGET_FPS_RANGE, Range(f, f))
        else if (setup.film) (rates.filter { it.upper == f }.maxByOrNull { it.lower } ?: rates.filter { it.contains(f) }.minByOrNull { it.upper })?.let { b.set(R.CONTROL_AE_TARGET_FPS_RANGE, it) }
        else rates.filter { it.upper == 30 }.minByOrNull { it.lower }?.let { b.set(R.CONTROL_AE_TARGET_FPS_RANGE, it) }
        // Light
        if (w.iso != null && w.ns != null && lens.manual && !fast) {
            val slowest = if (setup.film) 1_000_000_000L / setup.fps else Long.MAX_VALUE
            // The viewfinder must stay alive: a long exposure is shown brighter instead of slower.
            var ns = min(w.ns, slowest).coerceIn(lens.time!!.lower, lens.time.upper); var iso = w.iso.coerceIn(lens.iso!!.lower, lens.iso.upper)
            if (!photo && !setup.film && ns > 100_000_000L) { iso = min(lens.iso.upper.toLong(), iso * ns / 100_000_000L).toInt(); ns = 100_000_000L }
            b.set(R.CONTROL_AE_MODE, R.CONTROL_AE_MODE_OFF); b.set(R.SENSOR_SENSITIVITY, iso); b.set(R.SENSOR_EXPOSURE_TIME, ns)
            b.set(R.SENSOR_FRAME_DURATION, max(ns, 1_000_000_000L / (if (setup.film) setup.fps else 30)))
            b.set(R.FLASH_MODE, if (w.torch) R.FLASH_MODE_TORCH else if (photo && flash == "on") R.FLASH_MODE_SINGLE else R.FLASH_MODE_OFF)
        } else {
            b.set(R.CONTROL_AE_MODE, if (w.torch) R.CONTROL_AE_MODE_ON else when (flash) { "on" -> R.CONTROL_AE_MODE_ON_ALWAYS_FLASH; "auto" -> R.CONTROL_AE_MODE_ON_AUTO_FLASH; else -> R.CONTROL_AE_MODE_ON })
            if (w.torch) b.set(R.FLASH_MODE, R.FLASH_MODE_TORCH)
            val step = t.get(C.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: 0.0; val range = t.get(C.CONTROL_AE_COMPENSATION_RANGE)
            if (step > 0 && range != null) b.set(R.CONTROL_AE_EXPOSURE_COMPENSATION, Math.round(w.ev / step).toInt().coerceIn(range.lower, range.upper))
            b.set(R.CONTROL_AE_LOCK, w.lockLight || held)
        }
        // Colour
        val neutral = w.kelvin?.let { gains(it, w.tint) }; val transform = lastTransform
        if (neutral != null && transform != null) {
            b.set(R.CONTROL_AWB_MODE, R.CONTROL_AWB_MODE_OFF); b.set(R.COLOR_CORRECTION_MODE, R.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            b.set(R.COLOR_CORRECTION_GAINS, neutral); b.set(R.COLOR_CORRECTION_TRANSFORM, transform)
        } else { b.set(R.CONTROL_AWB_MODE, R.CONTROL_AWB_MODE_AUTO); b.set(R.CONTROL_AWB_LOCK, w.lockColour) }
        // Focus
        if (w.focus != null && lens.near > 0) { b.set(R.CONTROL_AF_MODE, R.CONTROL_AF_MODE_OFF); b.set(R.LENS_FOCUS_DISTANCE, w.focus.coerceIn(0f, lens.near)) }
        else {
            val mode = if (focused) (if (w.close && lens.traits.get(C.CONTROL_AF_AVAILABLE_MODES)?.contains(R.CONTROL_AF_MODE_MACRO) == true) R.CONTROL_AF_MODE_MACRO else R.CONTROL_AF_MODE_AUTO) else if (setup.film) R.CONTROL_AF_MODE_CONTINUOUS_VIDEO else R.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            has(C.CONTROL_AF_AVAILABLE_MODES, mode) { b.set(R.CONTROL_AF_MODE, it) }
        }
        spot?.let { s ->
            if ((t.get(C.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) b.set(R.CONTROL_AF_REGIONS, arrayOf(s))
            if ((t.get(C.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) b.set(R.CONTROL_AE_REGIONS, arrayOf(s))
        }
        // Steadiness. The electronic one crops the picture, so it is only for films; both at once fight on some phones.
        val electronic = setup.steady && setup.film && !fast
        if (electronic) {
            if (Build.VERSION.SDK_INT >= 33 && t.get(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.contains(R.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION) == true) b.set(R.CONTROL_VIDEO_STABILIZATION_MODE, R.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)
            else has(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES, R.CONTROL_VIDEO_STABILIZATION_MODE_ON) { b.set(R.CONTROL_VIDEO_STABILIZATION_MODE, it) }
        } else b.set(R.CONTROL_VIDEO_STABILIZATION_MODE, R.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        if (!electronic) has(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION, R.LENS_OPTICAL_STABILIZATION_MODE_ON) { b.set(R.LENS_OPTICAL_STABILIZATION_MODE, it) }
        // Processing: soft = as little sharpening and smoothing as the phone allows, flat = a grey picture with room for colour work.
        if (setup.soft && !fast) {
            has(C.EDGE_AVAILABLE_EDGE_MODES, R.EDGE_MODE_OFF) { b.set(R.EDGE_MODE, it) }
            has(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, if (photo) R.NOISE_REDUCTION_MODE_MINIMAL else R.NOISE_REDUCTION_MODE_FAST) { b.set(R.NOISE_REDUCTION_MODE, it) }
        } else if (photo) {
            has(C.EDGE_AVAILABLE_EDGE_MODES, R.EDGE_MODE_HIGH_QUALITY) { b.set(R.EDGE_MODE, it) }
            has(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, R.NOISE_REDUCTION_MODE_HIGH_QUALITY) { b.set(R.NOISE_REDUCTION_MODE, it) }
        }
        if (setup.flat && lens.tone && !fast) has(C.TONEMAP_AVAILABLE_TONE_MAP_MODES, R.TONEMAP_MODE_CONTRAST_CURVE) {
            val points = min(33, t.get(C.TONEMAP_MAX_CURVE_POINTS) ?: 17); val line = FloatArray(points * 2)
            for (i in 0 until points) { val x = (i / (points - 1f)).let { v -> v * v }; line[i * 2] = x; line[i * 2 + 1] = (.09f + .82f * (ln(1 + 60 * x) / ln(61f))) }
            line[1] = .09f; b.set(R.TONEMAP_MODE, it); b.set(R.TONEMAP_CURVE, TonemapCurve(line, line, line))
        }
        // Closer
        if (Build.VERSION.SDK_INT >= 30 && t.get(C.CONTROL_ZOOM_RATIO_RANGE) != null) b.set(R.CONTROL_ZOOM_RATIO, zoom.coerceIn(lens.zoomRange.first, lens.zoomRange.second)) else b.set(R.SCALER_CROP_REGION, crop())
        return b
    }
    private val field: Rect get() = lens.traits.get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 1, 1)
    private fun crop(): Rect {
        val a = field; val z = zoom.coerceIn(1f, max(1f, lens.zoomRange.second)); val w = (a.width() / z).toInt(); val h = (a.height() / z).toInt()
        val x = (a.width() - w) / 2; val y = (a.height() - h) / 2; return Rect(x, y, x + w, y + h)
    }
    private val watcher = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: R, done: TotalCaptureResult) {
            result = done
            if (done.get(CaptureResult.CONTROL_AWB_MODE) != R.CONTROL_AWB_MODE_OFF) done.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { lastTransform = it }
        }
    }
    private var lastTransform: ColorSpaceTransform? = null
    private var evening = "off"
    /** Sends the wishes to the running camera. */
    fun repeat() {
        val s = session ?: return; if (closed) return
        try {
            val b = request(false, if (setup.film) "off" else evening); b.addTarget(target)
            if (s is CameraConstrainedHighSpeedCaptureSession) s.setRepeatingBurst(s.createHighSpeedRequestList(b.build()), watcher, hand) else s.setRepeatingRequest(b.build(), watcher, hand)
        } catch (e: CameraAccessException) { Log.w(TAG, "repeat", e) } catch (e: IllegalStateException) { Log.w(TAG, "repeat", e) }
    }

    /** [at] is a point of the picture as the sensor lies, 0..1 from its upper left corner. */
    fun focusAt(at: PointF, hold: Boolean) {
        val s = session ?: return; if (fast) return
        val zoomed = Build.VERSION.SDK_INT >= 30 && lens.traits.get(C.CONTROL_ZOOM_RATIO_RANGE) != null; var a = if (zoomed) field else crop()
        // Streams narrower or wider than the sensor show only its middle.
        val want = size.width.toDouble() / size.height; val own = a.width().toDouble() / a.height()
        a = if (own > want) { val w = (a.height() * want).toInt(); val x = a.left + (a.width() - w) / 2; Rect(x, a.top, x + w, a.bottom) } else { val h = (a.width() / want).toInt(); val y = a.top + (a.height() - h) / 2; Rect(a.left, y, a.right, y + h) }
        val side = (min(a.width(), a.height()) * .16f).toInt()
        val x = (a.left + at.x * a.width() - side / 2).toInt().coerceIn(a.left, a.right - side); val y = (a.top + at.y * a.height() - side / 2).toInt().coerceIn(a.top, a.bottom - side)
        spot = MeteringRectangle(x, y, side, side, 900); held = false; focused = wish.focus == null && lens.traits.get(C.CONTROL_AF_AVAILABLE_MODES)?.contains(R.CONTROL_AF_MODE_AUTO) == true
        repeat()
        try {
            if (focused) { val b = request(false); b.addTarget(target); b.set(R.CONTROL_AF_TRIGGER, R.CONTROL_AF_TRIGGER_CANCEL); s.capture(b.build(), null, hand); b.set(R.CONTROL_AF_TRIGGER, R.CONTROL_AF_TRIGGER_START); s.capture(b.build(), watcher, hand) }
        } catch (e: Exception) { Log.w(TAG, "focus", e) }
        if (hold) hand.postDelayed({ if (!closed && spot != null) { held = true; repeat() } }, 900)
    }
    fun focusFree() {
        spot = null; held = false; val was = focused; focused = false; val s = session ?: return
        if (was) try { val b = request(false); b.addTarget(target); b.set(R.CONTROL_AF_TRIGGER, R.CONTROL_AF_TRIGGER_CANCEL); s.capture(b.build(), null, hand) } catch (e: Exception) { Log.w(TAG, "focus free", e) }
        repeat()
    }

    /** Colour gains for a light of so many kelvin, from the factory calibration of the sensor when there is one. */
    private fun gains(kelvin: Float, tint: Float): RggbChannelVector? {
        val t = lens.traits; if (!lens.tone) return null
        val k = kelvin.coerceIn(2000f, 12000f).toDouble()
        val x = if (k <= 7000) -4.6070e9 / (k * k * k) + 2.9678e6 / (k * k) + .09911e3 / k + .244063 else -2.0064e9 / (k * k * k) + 1.9018e6 / (k * k) + .24748e3 / k + .237040
        val y = -3 * x * x + 2.87 * x - .275; val white = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
        val one = t.get(C.SENSOR_COLOR_TRANSFORM1); val two = t.get(C.SENSOR_COLOR_TRANSFORM2) ?: one
        var r: Double; var b: Double
        if (one != null && two != null) {
            val far = ((1 / k - 1 / 2856.0) / (1 / 6504.0 - 1 / 2856.0)).coerceIn(0.0, 1.0)
            // The first matrix belongs to lamp light on nearly every phone; the calibration says so.
            val swap = t.get(C.SENSOR_REFERENCE_ILLUMINANT1) == 21; val warm = if (swap) two else one; val cold = if (swap) one else two
            val c = DoubleArray(3) { row -> (0..2).sumOf { col -> (warm.getElement(col, row).toDouble() * (1 - far) + cold.getElement(col, row).toDouble() * far) * white[col] } }
            if (c.any { it <= 0 }) return null; r = c[1] / c[0]; b = c[1] / c[2]
        } else { r = (2.0 - (6500 - k) / 6500 * 1.1).coerceIn(1.0, 4.0); b = (1.7 + (6500 - k) / 6500 * 2.2).coerceIn(1.0, 4.0) }
        val g = Math.pow(2.0, -tint / 100.0 * .5); val least = min(1.0, min(r, min(b, g)))
        return RggbChannelVector((r / least).toFloat(), (g / least).toFloat(), (g / least).toFloat(), (b / least).toFloat())
    }

    /** Takes a photo: lets the flash measure the light first when it may fire. [turn] is the clockwise turn the picture needs. */
    fun photo(flash: String, turn: Int, give: (Shot?, String) -> Unit) {
        val s = session; val reader = still
        if (s == null || reader == null) { give(null, "Сейчас фото недоступно"); return }
        val mayFlash = flash != "off" && lens.traits.get(C.FLASH_INFO_AVAILABLE) == true && !setup.film && !(wish.iso != null && wish.ns != null) && !wish.torch
        if (!mayFlash) { expose(s, reader, if (setup.film) "off" else flash, turn, give); return }
        evening = flash; repeat(); var over = false
        fun go() { if (over) return; over = true; if (closed) give(null, "Камера закрылась") else expose(s, reader, flash, turn) { shot, words -> evening = "off"; if (!closed) repeat(); give(shot, words) } }
        try {
            val b = request(false, flash); b.addTarget(target); b.set(R.CONTROL_AE_PRECAPTURE_TRIGGER, R.CONTROL_AE_PRECAPTURE_TRIGGER_START); s.capture(b.build(), watcher, hand)
            val began = System.nanoTime(); var measured = false
            val look = object : Runnable { override fun run() {
                val state = result?.get(CaptureResult.CONTROL_AE_STATE); if (state == CaptureResult.CONTROL_AE_STATE_PRECAPTURE) measured = true
                val ms = (System.nanoTime() - began) / 1_000_000
                if (ms > 2500 || ms > 350 && state != CaptureResult.CONTROL_AE_STATE_PRECAPTURE && (measured || ms > 700)) go() else hand.postDelayed(this, 30)
            } }
            hand.postDelayed(look, 60)
        } catch (e: Exception) { Log.w(TAG, "flash", e); go() }
    }
    private fun expose(s: CameraCaptureSession, reader: ImageReader, flash: String, turn: Int, give: (Shot?, String) -> Unit) {
        val rawReader = negative; var jpeg: ByteArray? = null; var raw: Image? = null; var facts: TotalCaptureResult? = null; var over = false
        lateinit var guard: Runnable
        fun end(shot: Shot?, words: String) { if (over) return; over = true; hand.removeCallbacks(guard); raw?.close(); reader.setOnImageAvailableListener(null, null); rawReader?.setOnImageAvailableListener(null, null); give(shot, words) }
        fun check() {
            val j = jpeg ?: return; val f = facts ?: return
            if (rawReader == null) { end(Shot(j, null), ""); return }
            val image = raw ?: return
            val dng = runCatching { ByteArrayOutputStream(image.width * image.height * 2 + 100_000).also { out -> DngCreator(lens.traits, f).use { d -> d.setOrientation(when (turn) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }); d.writeImage(out, image) } }.toByteArray() }.onFailure { Log.w(TAG, "dng", it) }.getOrNull()
            end(Shot(j, dng), if (dng == null) "RAW не записался" else "")
        }
        guard = Runnable { val j = jpeg; if (j != null) end(Shot(j, null), "RAW не пришёл") else end(null, "Камера не отдала снимок. Попробуй ещё раз.") }
        try {
            while (true) reader.acquireNextImage()?.close() ?: break
            reader.setOnImageAvailableListener({ r -> r.acquireNextImage()?.use { i -> val b = i.planes[0].buffer; jpeg = ByteArray(b.remaining()).also(b::get) }; check() }, hand)
            rawReader?.setOnImageAvailableListener({ r -> raw?.close(); raw = r.acquireNextImage(); check() }, hand)
            val b = request(true, flash); b.addTarget(reader.surface); rawReader?.let { b.addTarget(it.surface) }
            // The film goes on while a photo is taken: the frame belongs to both.
            if (setup.film) b.addTarget(target)
            Place.now?.let { b.set(R.JPEG_GPS_LOCATION, it) }; b.set(R.JPEG_QUALITY, 97); b.set(R.JPEG_ORIENTATION, turn)
            hand.postDelayed(guard, 10_000 + (wish.ns ?: 0L) / 500_000)
            s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(x: CameraCaptureSession, r: R, done: TotalCaptureResult) { facts = done; check() }
                override fun onCaptureFailed(x: CameraCaptureSession, r: R, failure: CaptureFailure) = end(null, "Камера не смогла снять (${failure.reason})")
            }, hand)
        } catch (e: Exception) { Log.w(TAG, "photo", e); end(null, e.message ?: "Камера не ответила") }
    }
    /** Several photos one after another; what came is given even if the camera got tired on the way. */
    fun series(count: Int, turn: Int, give: (List<Shot>, String) -> Unit) {
        val all = mutableListOf<Shot>()
        fun next() { photo("off", turn) { shot, words -> if (shot != null) all.add(shot); if (shot == null || all.size >= count || closed) give(all, words) else next() } }
        next()
    }
    fun close() {
        if (closed) return; closed = true
        runCatching { session?.close() }; runCatching { device?.close() }; session = null; device = null
        runCatching { still?.close() }; runCatching { negative?.close() }; runCatching { target.release() }; runCatching { picture.release() }
    }
    private companion object { const val TAG = "ProEngine" }
}
