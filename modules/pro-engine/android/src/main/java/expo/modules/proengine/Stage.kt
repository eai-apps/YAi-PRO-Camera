package expo.modules.proengine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PointF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureResult
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20 as G
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The heart of the camera: cameras -> video chip -> screen and tape.
 * Everything but the sound and the encoder lives on one thread. Cameras may be changed while the tape runs: the film just goes on with another picture.
 */
internal class Stage(private val context: Context, private val screen: SurfaceTexture, private val tell: (Map<String, Any>) -> Unit) : Eye.Events {
    private val thread = HandlerThread("pro-stage", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val hand = Handler(thread.looper)
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY; private var gl: EGLContext = EGL14.EGL_NO_CONTEXT; private lateinit var config: EGLConfig; private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private lateinit var painter: Painter
    @Volatile private var closed = false
    private var setup = Setup(emptyMap()); private var wish = Hand(emptyMap()); @Volatile private var look = Look(emptyMap()); private var zoom = 1f
    private val lenses by lazy { Lens.all(context) }
    private var eye: Eye? = null; private var second: Eye? = null; private var shape = ""; private var ready = false
    /** Turn of the screen and of the phone itself, clockwise degrees. */
    @Volatile var screenHold = 0; @Volatile var phoneHold = 0
    private var ear: Ear? = null; private var earKey = ""; private var hears = Hears()
    class Hears(val on: Boolean = false, val clean: Boolean = false, val gain: Float = 1f, val device: String = "")

    private fun guard(work: () -> Unit) { try { if (!closed) work() } catch (e: Throwable) { Log.w(TAG, "stage", e); trouble(e.message ?: "Камера не ответила") } }
    private fun trouble(words: String, kind: String = "error") { if (!closed) tell(mapOf("kind" to kind, "message" to words)) }
    private fun <T> ask(seconds: Long, work: () -> T): T {
        val task = FutureTask(Callable { check(!closed) { "Камера закрыта" }; work() }); check(hand.post(task)) { "Камера закрыта" }
        try { return task.get(seconds, TimeUnit.SECONDS) } catch (e: ExecutionException) { Log.w(TAG, "ask", e); throw IllegalStateException(e.cause?.message ?: "Не получилось", e.cause) }
    }

    init { hand.post { guard { light() } }; hand.postDelayed(::report, 300) }
    private fun light() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); check(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)) { "Видеочип недоступен" }
        val found = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE), 0, found, 0, 1, n, 0) && n[0] > 0) { "Видеочип не умеет писать видео" }
        config = found[0]!!; gl = chip(display, config); check(gl != EGL14.EGL_NO_CONTEXT) { "Видеочип занят" }
        window = surface(screen); use(window); EGL14.eglSwapInterval(display, 0); painter = Painter(true)
    }
    private fun surface(target: Any): EGLSurface = EGL14.eglCreateWindowSurface(display, config, target, intArrayOf(EGL14.EGL_NONE), 0).also { check(it != EGL14.EGL_NO_SURFACE) { "Экран не принял картинку" } }
    private fun use(s: EGLSurface) = check(EGL14.eglMakeCurrent(display, s, s, gl)) { "Видеочип потерян" }

    // ---- wishes of the person
    fun set(value: Setup) = hand.post { guard { setup = value; if (value.shapeKey != shape) reopen() else eye?.takeIf { ready }?.let(::hello) } }
    fun set(value: Hand) = hand.post { guard { wish = value; for (e in listOfNotNull(eye, second)) e.wish = if (e === eye) value else Hand(emptyMap()); eye?.repeat() } }
    fun set(value: Look) { look = value }
    fun hear(value: Hears) = hand.post { guard { hears = value; listen() } }
    fun zoomTo(value: Float) = hand.post { guard { zoom = value; aim = null; eye?.let { it.zoom = value; it.repeat() } } }
    fun focusFree() = hand.post { guard { aim = null; eye?.focusFree() } }
    /** A touch on the viewfinder, 0..1 from its upper left corner. */
    fun touch(x: Float, y: Float, hold: Boolean) = hand.post { guard {
        val e = eye ?: return@guard; val px = x - .5f; val py = .5f - y; val a = Math.toRadians(screenHold.toDouble()); val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat()
        val size = room(); var nx = c * px - s * py; var ny = s * px + c * py; var view = size.first.toFloat() / size.second; if (screenHold % 180 != 0) view = 1 / view
        if (e.upright > view) nx *= view / e.upright else ny *= e.upright / view
        val more = over(e); nx /= more; ny /= more
        // The open lens looks at the same point as the camera; the point is kept as the phone stands upright.
        if (look.melt > 0) aim = floatArrayOf((nx + .5f).coerceIn(0f, 1f), (ny + .5f).coerceIn(0f, 1f))
        val to = FloatArray(4); Matrix.multiplyMV(to, 0, e.matrix, 0, floatArrayOf(nx + .5f, ny + .5f, 0f, 1f), 0)
        e.focusAt(PointF(to[0].coerceIn(0f, 1f), to[1].coerceIn(0f, 1f)), hold)
    } }
    @Volatile private var aim: FloatArray? = null
    /** Enlargement that the camera itself does not give. */
    private fun over(e: Eye) = if (e === eye) max(1f, zoom / max(1f, e.lens.zoomRange.second)) else 1f
    /** The chosen point in the picture as people see it when the phone is held so. */
    private fun seen(hold: Int, mirrored: Boolean): FloatArray? = aim?.let { p -> val a = Math.toRadians(-hold.toDouble()); val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat(); val x = (if (mirrored) .5f - p[0] else p[0] - .5f); val y = p[1] - .5f
        val h = if (mirrored) -1 else 1; floatArrayOf(c * x - s * h * y + .5f, s * h * x + c * y + .5f) }
    private fun room(): Pair<Int, Int> { val v = IntArray(2); EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, v, 0); EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, v, 1); return max(1, v[0]) to max(1, v[1]) }

    private fun listen() {
        val key = if (hears.on && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) "${hears.clean}|${hears.device}" else ""
        if (tape == null && key != earKey) { ear?.leave(); ear = null; earKey = key; if (key.isNotEmpty()) try { ear = Ear(context, hears.clean, hears.device) } catch (e: Exception) { earKey = ""; trouble(e.message ?: "Микрофон занят", "sound") } }
        ear?.gain = hears.gain
    }
    private fun texture(): Int { val id = IntArray(1); use(window); G.glGenTextures(1, id, 0); G.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0]); Sheet.soften(GLES11Ext.GL_TEXTURE_EXTERNAL_OES); return id[0] }
    private fun drop(e: Eye?) { e ?: return; if (e === eye) sweep?.let { sweep = null; it.free(); it.give(null, "Камера закрылась") }; if (e === eye) trace?.let { trace = null; it.free(); it.give(null, "Камера закрылась") }; e.close(); G.glDeleteTextures(1, intArrayOf(e.texture), 0) }
    private fun reopen() {
        if (setup.lens.isEmpty()) return
        check(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { "Нет доступа к камере" }
        val lens = lenses.firstOrNull { it.key == setup.lens } ?: error("Такого объектива нет"); shape = setup.shapeKey; ready = false; aim = null; use(window)
        drop(second); second = null; drop(eye); eye = null
        eye = Eye(manager, hand, lens, setup, setup.second.isNotEmpty(), texture(), this).also { it.wish = wish; it.zoom = zoom; it.open() }
    }
    override fun opened(eye: Eye) {
        if (eye === this.eye && setup.second.isNotEmpty() && second == null) lenses.firstOrNull { it.key == setup.second }?.let { l ->
            second = Eye(manager, hand, l, setup, true, texture(), this).also { it.open() }; val waited = second
            hand.postDelayed({ if (!closed && waited === second && waited?.seen == false) alone("Вторая камера не отдаёт картинку") }, 7000)
        }
    }
    private fun alone(words: String) { drop(second); second = null; trouble(words, "one") }
    override fun lost(eye: Eye, words: String, busy: Boolean) {
        if (eye === second) { alone(words); return }
        if (tape != null) stopLost(words)
        drop(eye); this.eye = null; shape = ""; tell(mapOf("kind" to "lost", "message" to words, "busy" to busy, "lens" to eye.lens.key))
    }

    // ---- painting
    private var began = System.nanoTime(); private var lastScreen = 0L; private var lastLevels = 0L
    private var tiny: Sheet? = null; private var levels: Sheet? = null; private var field: Sheet? = null; private var second2: Sheet? = null
    private var depth: Depth? = null; private val thinker = Executors.newSingleThreadExecutor(); private var thinking = false; private var side = Depth.QUICK; private var pace = 0f; private var thoughts = 0
    private var mapTexture = 0; private var mapSide = 0; private var mapHold = 0; private var target = .5f; private var focus = -1f; private var lastFocus = 0L; private var depthBroken = false
    @Volatile private var bins: List<List<Int>> = emptyList()

    override fun frame(eye: Eye) = guard {
        if (eye !== this.eye && eye !== second || eye.closed) return@guard
        use(window); eye.picture.updateTexImage(); eye.picture.getTransformMatrix(eye.matrix); eye.seen = true
        if (eye !== this.eye) return@guard
        val now = System.nanoTime(); val seconds = (now - began) / 1e9f
        if (!ready) { ready = true; hello(eye) }
        val melt = look.melt; if (melt > 0 && setup.mode != "slow") prepare(eye, melt, now); expose(eye, now); sweepOn(eye)
        // A fast camera gives more pictures than the screen can show.
        if (setup.mode != "slow" || now - lastScreen > 30_000_000) {
            lastScreen = now; val (w, h) = room(); G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); compose(w, h, screenHold, 0, true, seconds); EGL14.eglSwapBuffers(display, window)
        }
        tape?.let { t -> val at = clock(eye.picture.timestamp, now); t.stamp(at)?.let { us ->
            use(reel); compose(t.width, t.height, tapeHold, tapeOut, false, seconds); EGLExt.eglPresentationTimeANDROID(display, reel, us * 1000); EGL14.eglSwapBuffers(display, reel); use(window) } }
        if (look.levels && now - lastLevels > 100_000_000) { lastLevels = now; measure(eye) }
    }
    /** Camera clocks count from different beginnings; the film lives on System.nanoTime. */
    private fun clock(stamp: Long, now: Long): Long {
        if (abs(now - stamp) < 1_000_000_000L) return stamp
        val boot = SystemClock.elapsedRealtimeNanos(); return if (abs(boot - stamp) < 1_000_000_000L) stamp + now - boot else now
    }
    private fun stroke(e: Eye, hold: Int, out: Int, onScreen: Boolean) = Stroke(e.picture.let { e.texture }, e.matrix, e.upright).apply { this.hold = hold; this.out = out; flip = e.lens.front && !onScreen && !setup.mirror; tools = onScreen; over = over(e) }
    private fun compose(w: Int, h: Int, hold: Int, out: Int, onScreen: Boolean, seconds: Float) {
        val e = eye ?: return; val other = second?.takeIf { it.seen }; val l = look
        G.glViewport(0, 0, w, h); G.glClearColor(0f, 0f, 0f, 1f); G.glClear(G.GL_COLOR_BUFFER_BIT)
        val first = stroke(if (l.swapped && other != null) other else e, hold, out, onScreen)
        if (other == null) { 
            val t = trace; val painter = if (t == null || t.count == 0) painter else flat
            val one = if (t == null || t.count == 0) first.apply { if (l.melt > 0 && setup.mode != "slow" && field != null && mapTexture != 0) { soft = field!!.texture; power = 1f } } else Stroke(t.now.texture, plain, e.upright).apply { this.hold = hold; this.out = out; flip = first.flip; tools = onScreen; over = first.over }
            if (l.framed) { Darkroom.card(l); one.place = if (out % 180 != 0) l.window(h.toFloat(), w.toFloat()) else l.window(w.toFloat(), h.toFloat()) }
            painter.paint(one, l, w, h, seconds)
            // The growing panorama lies over the lower part of the picture.
            if (onScreen) sweep?.let { p -> val s = p.sheet; flat.paint(Stroke(s.texture, plain, s.width.toFloat() / s.height).apply { place = floatArrayOf(.03f, .03f, .94f, .94f * w * s.height / s.width / h); whole = true }, Look(emptyMap()), w, h, 0f) }
            return }
        val next = stroke(if (l.swapped) e else other, hold, out, onScreen); val fw = if (out % 180 != 0) h else w; val fh = if (out % 180 != 0) w else h
        when (l.layout) {
            "rows" -> { first.place = floatArrayOf(0f, .5f, 1f, .5f); next.place = floatArrayOf(0f, 0f, 1f, .5f) }
            "sides" -> { first.place = floatArrayOf(0f, 0f, .5f, 1f); next.place = floatArrayOf(.5f, 0f, .5f, 1f) }
            else -> { val short = min(fw, fh).toFloat(); val round = l.layout == "round"; val pw = short * (if (round) .36f else .32f) / fw; val ph = short * (if (round) .36f else .32f * 4 / 3) / fh; val gx = short * .045f / fw; val gy = short * .045f / fh
                next.place = floatArrayOf(gx + (1 - 2 * gx - pw) * l.x, 1 - gy - ph - (1 - 2 * gy - ph) * l.y, pw, ph); next.round = if (round) .18f else .035f }
        }
        painter.paint(first, l, w, h, seconds); painter.paint(next, l, w, h, seconds)
    }
    /** The picture through an open lens. Nearness is found beside the camera and may be a few frames old; the colours of the present frame put its edges right. */
    private fun prepare(e: Eye, open: Float, now: Long) {
        if (depthBroken) return
        val sw = if (e.upright < 1) 540 else (540 * e.upright).toInt(); val sh = if (e.upright < 1) (540 / e.upright).toInt() else 540
        if (field?.width != sw || field?.height != sh) { field?.free(); second2?.free(); field = Sheet(sw, sh); second2 = Sheet(sw, sh) }
        if (!thinking) {
            if (tiny?.width != side) { tiny?.free(); tiny = Sheet(side, side) }; val t = tiny!!; val size = side
            thinking = true; val hold = phoneHold; val point = seen(hold, false); t.use(); painter.paint(Stroke(e.texture, e.matrix, e.upright).apply { this.hold = hold; whole = true }, Look(emptyMap()), size, size, 0f); val pixels = t.read()
            thinker.execute { val found = try { (depth ?: Depth(context).also { depth = it }).find(pixels, size, point, false) } catch (x: Throwable) { Log.w(TAG, "depth", x); null }
                hand.post { guard { thinking = false; use(window)
                    if (found == null) { depthBroken = true; trouble("Телефон не справился с размытием фона") } else {
                        if (mapTexture == 0) { val id = IntArray(1); G.glGenTextures(1, id, 0); mapTexture = id[0] }
                        Darkroom.fill(mapTexture, found.pixels, found.side); mapSide = found.side; mapHold = hold; target = found.focus
                        // A quick phone gets a finer map.
                        pace = if (thoughts++ < 2) found.ms.toFloat() else pace * .8f + found.ms * .2f; if (thoughts == 8 && pace < 70) side = Depth.GOOD
                    } } } }
        }
        // The focus glides from one subject to another as an assistant would pull it.
        val dt = min(.2f, (now - lastFocus) / 1e9f); lastFocus = now; focus = if (focus < 0) target else focus + (target - focus) * (1 - Math.exp(-dt / .22).toFloat())
        if (mapTexture != 0) painter.lens(e.texture, e.matrix, e.upright, mapTexture, mapSide, mapHold, focus, Depth.gain(focus, open), Depth.CALM, field!!, second2!!, false)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
    }

    // ---- long exposure
    private class Trace(val how: Float, val seconds: Double, val a: Sheet, val b: Sheet, val began: Long, val hold: Int, val look: Look, val give: (List<String>?, String) -> Unit) { var count = 0; var now = a; var enough = false; fun free() { a.free(); b.free() } }
    private var trace: Trace? = null; private val flat by lazy { Painter(false) }; private val plain = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private fun expose(e: Eye, now: Long) {
        val t = trace ?: return
        val next = if (t.now === t.a) t.b else t.a; painter.trace(e.texture, e.matrix, e.upright, t.now, next, t.how, ++t.count); t.now = next; G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
        if (!t.enough && (now - t.began) / 1e9 < t.seconds) return
        trace = null
        try {
            val lying = t.hold % 180 != 0; val w = if (lying) t.a.height else t.a.width; val h = if (lying) t.a.width else t.a.height; val s = Sheet(w, h); s.use()
            if (t.look.framed) Darkroom.card(t.look)
            flat.paint(Stroke(t.now.texture, plain, e.upright).apply { hold = t.hold; flip = e.lens.front && !setup.mirror; if (t.look.framed) place = t.look.window(w.toFloat(), h.toFloat()) }, t.look, w, h, 7f); val pixels = s.read(); G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); s.free()
            lab.execute { try { t.give(listOf(Darkroom.save(context, pixels, w, h, null).toString()), "") } catch (x: Throwable) { t.give(null, x.message ?: "Не удалось сохранить снимок") } }
        } catch (x: Throwable) { Log.w(TAG, "trace", x); t.give(null, x.message ?: "Не получилось") } finally { t.free() }
    }
    /** Ends a long exposure before its time; what has been gathered is saved. */
    fun traceStop() = hand.post { trace?.enough = true; sweep?.enough = true; mate = null }

    // ---- panorama: the phone turns, strips of the running picture are laid side by side
    private class Sweep(val sheet: Sheet, val frameW: Float, val hold: Int, val look: Look, val eyes: Sheet, val give: (List<String>?, String) -> Unit) { var x = 0f; var y = 0f; var way = 0; var last: IntArray? = null; var vx = 0; var vy = 0; var low = 0f; var high = 0f; var enough = false; fun free() { sheet.free(); eyes.free() } }
    private var sweep: Sweep? = null; @Volatile private var mate: ByteArray? = null
    private fun sweepStart(e: Eye, hold: Int, l: Look, give: (List<String>?, String) -> Unit) {
        val shape = if (hold % 180 != 0) 1 / e.upright else e.upright; val limit = IntArray(1); G.glGetIntegerv(G.GL_MAX_TEXTURE_SIZE, limit, 0); val full = if (hold % 180 != 0) min(e.size.width, e.size.height) else max(e.size.width, e.size.height)
        val h = min(full, 1800) / 2 * 2; val fw = h * shape; val w = min(min(limit[0], 8192), (fw * 6).toInt()) / 2 * 2; val sheet = Sheet(w, h); sheet.use(); G.glClearColor(0f, 0f, 0f, 1f); G.glClear(G.GL_COLOR_BUFFER_BIT)
        val gw = if (shape < 1) 240 else 320; sweep = Sweep(sheet, fw, hold, l, Sheet(gw, (gw / shape).toInt()), give); e.wish = wish.still(); e.repeat()
    }
    private fun sweepOn(e: Eye) {
        val s = sweep ?: return; val up = e.upright; val w = s.sheet.width.toFloat(); val h = s.sheet.height.toFloat()
        s.eyes.use(); painter.paint(Stroke(e.texture, e.matrix, up).apply { hold = s.hold; whole = true }, Look(emptyMap()), s.eyes.width, s.eyes.height, 0f); val now = Darkroom.grey(s.eyes); val before = s.last
        if (before == null) s.last = now
        else {
            val (dx, dy) = Darkroom.shift(before, now, s.eyes.width, s.eyes.height, s.vx, s.vy, 7); s.vx = Math.round(dx); s.vy = Math.round(dy)
            // Small steps wait until they add up, so errors do not.
            if (abs(dx) >= 3 || abs(dy) >= 3) { s.last = now; s.vx = 0; s.vy = 0; val unit = s.frameW / s.eyes.width
                if (s.way == 0 && abs(dx) >= 3) { s.way = if (dx < 0) 1 else -1; s.x = if (s.way > 0) 0f else w - s.frameW; painter.strip(e.texture, e.matrix, up, s.hold, floatArrayOf(s.x / w, 0f, s.frameW / w, 1f), 0f, s.sheet) }
                else if (s.way != 0) { s.x -= dx * unit; s.y -= dy * unit; s.low = min(s.low, s.y); s.high = max(s.high, s.y); if (dx * s.way < 0) painter.strip(e.texture, e.matrix, up, s.hold, floatArrayOf(s.x / w, s.y / h, s.frameW / w, 1f), s.way.toFloat(), s.sheet) }
                if (s.way > 0 && s.x + s.frameW * 1.05f >= w || s.way < 0 && s.x <= s.frameW * .05f || s.high - s.low > h * .4f) s.enough = true
            }
        }
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); if (!s.enough) return
        sweep = null; e.wish = wish; e.repeat()
        try {
            check(s.way != 0) { "Веди телефон в сторону, а не держи на месте" }
            val from = if (s.way > 0) 0f else s.x.coerceIn(0f, w); val to = if (s.way > 0) min(w, s.x + s.frameW) else w; val bottom = max(0f, s.high); val top = min(h, h + s.low); val ow = (to - from).toInt() / 2 * 2; val oh = (top - bottom).toInt() / 2 * 2; check(ow > 100 && oh > 100) { "Не получилось: держи телефон ровнее" }
            val out = Sheet(ow, oh); out.use(); flat.paint(Stroke(s.sheet.texture, plain, w / h).apply { whole = true; place = floatArrayOf(-from / ow, -bottom / oh, w / ow, h / oh) }, s.look, ow, oh, 7f); val pixels = out.read(); G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); out.free()
            lab.execute { try { s.give(listOf(Darkroom.save(context, pixels, ow, oh, null).toString()), "") } catch (x: Throwable) { s.give(null, x.message ?: "Не удалось сохранить снимок") } }
        } catch (x: Throwable) { Log.w(TAG, "sweep", x); s.give(null, x.message ?: "Не получилось") } finally { s.free() }
    }
    private fun measure(e: Eye) {
        val s = levels ?: Sheet(96, 96).also { levels = it }; val l = look
        s.use(); painter.paint(Stroke(e.texture, e.matrix, e.upright), l, s.width, s.height, 0f); val p = s.read(); val all = Array(4) { IntArray(48) }
        for (i in 0 until s.width * s.height) { val r = p.get(i * 4).toInt() and 255; val g = p.get(i * 4 + 1).toInt() and 255; val b = p.get(i * 4 + 2).toInt() and 255
            all[0][(r * 54 + g * 183 + b * 19 shr 8) * 48 / 256]++; all[1][r * 48 / 256]++; all[2][g * 48 / 256]++; all[3][b * 48 / 256]++ }
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); bins = all.map { it.toList() }
    }

    // ---- messages
    private fun hello(e: Eye) = tell(mapOf("kind" to "ready", "lens" to e.lens.key, "width" to e.size.width, "height" to e.size.height, "photoWidth" to e.stillSize.width, "photoHeight" to e.stillSize.height, "photo" to e.canPhoto, "raw" to e.canRaw))
    private fun report() {
        if (closed) return
        try {
            val e = eye; val r = e?.result
            if (e != null && ready) tell(buildMap {
                put("kind", "stats"); put("iso", (r?.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0) * (r?.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST) ?: 100) / 100); put("ns", (r?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L).toDouble()); put("focus", (r?.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f).toDouble())
                put("sharp", when (r?.get(CaptureResult.CONTROL_AF_STATE)) { 2, 4 -> 1; 5, 6 -> -1; else -> 0 }); put("tele", r?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) ?: "")
                put("levels", if (look.levels) bins else emptyList<Any>()); put("sound", ear?.level() ?: emptyList<Double>()); put("mic", ear?.name ?: "")
                put("heat", (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus)
                sweep?.let { p -> put("trace", (if (p.way == 0) 0f else if (p.way > 0) (p.x + p.frameW) / p.sheet.width else 1 - p.x / p.sheet.width).toDouble()); put("tilt", (p.y / p.sheet.height).toDouble()) }
                trace?.let { put("trace", min(1.0, (System.nanoTime() - it.began) / 1e9 / it.seconds)) }
                tape?.let { put("ms", it.lengthMs()); put("bytes", it.sizeBytes()); put("paused", it.paused) }
            })
        } catch (x: Throwable) { Log.w(TAG, "report", x) }
        hand.postDelayed(::report, 120)
    }

    // ---- filming
    private var tape: Tape? = null; private var reel: EGLSurface = EGL14.EGL_NO_SURFACE; private var tapeHold = 0; private var tapeOut = 0
    val filming get() = tape != null
    fun record() = ask(10) {
        check(tape == null) { "Запись уже идёт" }; val e = eye; check(e != null && ready) { "Камера ещё не готова" }
        val long = if (setup.film) setup.width else 1920; val short = if (setup.film) setup.height else 1080
        // The phone's encoders like pictures lying on their side; the file only notes how to turn them.
        tapeHold = phoneHold; val lying = tapeHold % 180 != 0; tapeOut = if (lying) 0 else 90
        val slow = setup.mode == "slow"; val lapse = setup.mode == "lapse"
        val t = Tape(context, long, short, tapeOut, setup.fps, setup.hevc, setup.mbps, if (slow) setup.fps / 30.0 else 1.0, if (lapse) (setup.every * 1e9).toLong() else 0, !slow && !lapse && ear != null) { words -> hand.post { stopLost(words) } }
        try { reel = surface(t.input) } catch (x: Throwable) { runCatching { t.finish {} }; throw x }
        tape = t; ear?.tape = t
    }
    fun pause() = ask(5) { tape?.pause() ?: error("Запись не идёт") }
    fun resume() = ask(5) { tape?.resume() ?: error("Запись не идёт") }
    private fun end(): List<String> {
        val t = tape ?: error("Запись не идёт"); tape = null
        try { return t.finish { ear?.tape = null; use(window); EGL14.eglDestroySurface(display, reel); reel = EGL14.EGL_NO_SURFACE } } finally { listen() }
    }
    fun stop(): List<String> = ask(25) { end() }
    /** Something took the camera or the encoder away: what has been filmed is saved all the same. */
    private fun stopLost(words: String) { if (tape == null) return; val saved = runCatching { end() }.getOrDefault(emptyList()); tell(mapOf("kind" to "stopped", "message" to words, "uris" to saved)) }

    // ---- photo
    private val lab = Executors.newSingleThreadExecutor()
    fun photo(flash: String, keep: Boolean, give: (List<String>?, String) -> Unit) = hand.post {
        val e = eye
        if (closed || e == null || !ready) { give(null, "Камера ещё не готова"); return@post }
        val hold = phoneHold; val turn = if (e.lens.front) (e.lens.sensorTurn - hold + 360) % 360 else (e.lens.sensorTurn + hold) % 360
        val l = look; val now = setup; val mirror = now.mirror && e.lens.front; val square = !now.film && now.shape < 1.05
        if (second?.seen == true) { pair(hold, l, give); return@post }
        if (now.trace == "pano") {
            if (sweep != null) { give(null, "Снимок ещё делается"); return@post }
            try { use(window); sweepStart(e, hold, l, give); G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0) } catch (x: Throwable) { Log.w(TAG, "sweep", x); give(null, x.message ?: "Не получилось") }
            return@post
        }
        if (now.live) {
            if (trace != null) { give(null, "Снимок ещё делается"); return@post }
            try { use(window); val w = if (e.upright < 1) min(e.size.width, e.size.height) else max(e.size.width, e.size.height); val h = (w / e.upright).toInt()
                trace = Trace(when (now.trace) { "lights" -> 2f; "crowd" -> 3f; else -> 1f }, now.seconds, Sheet(w, h, true), Sheet(w, h, true), System.nanoTime(), hold, l, give); G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
            } catch (x: Throwable) { Log.w(TAG, "trace", x); give(null, x.message ?: "Не получилось") }
            return@post
        }
        val plan = Darkroom.Plan(l, square, mirror, !now.film, seen(hold, e.lens.front), over(e), if (now.film) 0f else now.lift)
        if (now.trace == "together") {
            e.photo(flash, turn) { shot, words ->
                if (shot == null) { give(null, words); return@photo }; val first = mate
                lab.execute { try {
                    if (first == null) { mate = shot.jpeg; give(listOf(Darkroom.ghost(context, shot.jpeg, e.lens.front)), "") }
                    else { val made = Darkroom.develop(context, listOf(first, shot.jpeg), Darkroom.Plan(l, square, mirror, false, null, over(e), 0f, true)); mate = null; give(listOf(made.toString()), "") }
                } catch (x: Throwable) { Log.w(TAG, "together", x); give(null, x.message ?: "Не получилось") } }
            }
            return@post
        }
        if (now.series > 1 && !now.film && e.canPhoto) {
            e.series(now.series, turn) { shots, words ->
                if (shots.isEmpty()) { give(null, words); return@series }
                lab.execute { try { give(listOf(Darkroom.develop(context, shots.map { it.jpeg }, plan).toString()), "") }
                    catch (x: Throwable) { Log.w(TAG, "series", x); val saved = runCatching { Gallery.write(context, "jpg") { it.write(shots[0].jpeg) }.toString() }.getOrNull(); if (saved != null) give(listOf(saved), "Обработка не удалась, сохранён исходный снимок") else give(null, x.message ?: "Не удалось сохранить снимок") } }
            }
            return@post
        }
        e.photo(flash, turn) { shot, words ->
            if (shot == null) { give(null, words); return@photo }
            lab.execute { try {
                val made = mutableListOf<String>(); val change = l.changed || l.melt > 0 && !now.film || square || mirror || plan.over > 1.01f || plan.lift > 0
                if (!change || keep) made.add(Gallery.write(context, "jpg") { it.write(shot.jpeg) }.toString())
                if (change) made.add(0, Darkroom.develop(context, listOf(shot.jpeg), plan).toString())
                shot.dng?.let { d -> made.add(Gallery.write(context, "dng") { it.write(d) }.toString()) }
                give(made, words)
            } catch (x: Throwable) { Log.w(TAG, "photo", x); val saved = runCatching { Gallery.write(context, "jpg") { it.write(shot.jpeg) }.toString() }.getOrNull(); if (saved != null) give(listOf(saved), "Обработка не удалась, сохранён исходный снимок") else give(null, x.message ?: "Не удалось сохранить снимок") } }
        }
    }
    /** Both cameras in one photo, painted as the film is. */
    private fun pair(hold: Int, l: Look, give: (List<String>?, String) -> Unit) = try {
        use(window); val lying = hold % 180 != 0; val s = Sheet(if (lying) 1920 else 1080, if (lying) 1080 else 1920)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, s.frame); compose(s.width, s.height, hold, 0, false, 0f); val pixels = s.read(); G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); s.free()
        lab.execute { try { give(listOf(Darkroom.save(context, pixels, s.width, s.height, null).toString()), "") } catch (x: Throwable) { give(null, x.message ?: "Не удалось сохранить снимок") } }
    } catch (x: Throwable) { Log.w(TAG, "pair", x); give(null, x.message ?: "Не получилось") }

    fun close() {
        val gate = java.util.concurrent.CountDownLatch(1)
        hand.post {
            try {
                if (tape != null) { val saved = runCatching { end() }.getOrDefault(emptyList()); tell(mapOf("kind" to "stopped", "message" to "", "uris" to saved)) }
                closed = true; ear?.leave(); ear = null
                if (display != EGL14.EGL_NO_DISPLAY && window != EGL14.EGL_NO_SURFACE) { runCatching { use(window) }; drop(second); drop(eye); second = null; eye = null
                    trace?.free(); trace = null; sweep?.free(); sweep = null; listOf(tiny, levels, field, second2).forEach { it?.free() }; if (::painter.isInitialized) painter.free()
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(display, window); EGL14.eglDestroyContext(display, gl); EGL14.eglReleaseThread() }
            } catch (x: Throwable) { Log.w(TAG, "close", x) } finally { closed = true; gate.countDown() }
            // close() can come twice (the surface goes, then the view): the second time there is nothing left to hand over.
            if (!thinker.isShutdown) { thinker.execute { depth?.close(); depth = null }; thinker.shutdown(); lab.shutdown(); thread.quitSafely() }
        }
        // The screen takes its surface back right after this call.
        gate.await(3, TimeUnit.SECONDS)
    }
    private companion object { const val TAG = "ProEngine" }
}
