package expo.modules.proengine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20 as G
import android.opengl.GLUtils
import android.opengl.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** Filters, portrait and square for a finished photo: the same shaders as in the viewfinder, at the full size of the photo. */
internal object Darkroom {
    /** What is done to a photo after the camera: [aim] is the sharp point of the picture as people see it, from its lower left corner, [over] the enlargement beyond the camera's own. */
    class Plan(val look: Look, val square: Boolean = false, val mirror: Boolean = false, val melt: Boolean = false, val aim: FloatArray? = null, val over: Float = 1f, val lift: Float = 0f)
    private val facts = listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF)

    fun develop(context: Context, jpegs: List<ByteArray>, plan: Plan): Uri {
        val jpeg = jpegs.first(); val look = plan.look
        val exif = ExifInterface(ByteArrayInputStream(jpeg)); val turn = exif.rotationDegrees
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)
        val found = arrayOfNulls<EGLConfig>(1); check(EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE), 0, found, 0, 1, IntArray(1), 0)) { "Видеочип занят" }
        val gl = EGL14.eglCreateContext(display, found[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val ground = EGL14.eglCreatePbufferSurface(display, found[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, ground, ground, gl)) { "Видеочип занят" }
        try {
            val limit = IntArray(1); G.glGetIntegerv(G.GL_MAX_TEXTURE_SIZE, limit, 0)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
            var sample = 1; while (max(size.outWidth, size.outHeight) / sample > min(limit[0], if (jpegs.size > 1 || plan.lift > 0) 5000 else 8192)) sample *= 2
            fun load(b: ByteArray): Triple<Int, Int, Int> { val bitmap = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("Снимок не прочитался")
                val id = IntArray(1); G.glGenTextures(1, id, 0); G.glBindTexture(G.GL_TEXTURE_2D, id[0]); Sheet.soften(G.GL_TEXTURE_2D); GLUtils.texImage2D(G.GL_TEXTURE_2D, 0, bitmap, 0); return Triple(id[0], bitmap.width, bitmap.height).also { bitmap.recycle() } }
            val (first, w, h) = load(jpeg); val painter = Painter(false); val up = w.toFloat() / h; val lying = turn % 180 != 0
            // Row 0 of a bitmap is its top; the turn of the photo is undone like the way a phone is held.
            var picture = first; var matrix = FloatArray(16).also { Matrix.setIdentityM(it, 0); it[5] = -1f; it[13] = 1f }
            if (jpegs.size > 1 || plan.lift > 0) {
                val one = stack(painter, first, matrix, w, h, jpegs.drop(1), plan.lift) { b -> load(b).first }
                G.glDeleteTextures(1, intArrayOf(first), 0); picture = one.texture; matrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
            }
            var ow = if (lying) h else w; var oh = if (lying) w else h; if (plan.square) { ow = min(ow, oh); oh = ow }
            // Digital enlargement has no new details: the file is not blown up more than the eye needs.
            if (plan.over > 1.01f) { val k = max(1 / plan.over, min(1f, 2400f / max(ow, oh))); ow = (ow * k).toInt() / 2 * 2; oh = (oh * k).toInt() / 2 * 2 }
            val stroke = Stroke(picture, matrix, up).apply { hold = turn; flip = plan.mirror; over = plan.over }
            if (plan.melt && look.melt > 0) Depth(context).use { depth ->
                val side = Depth.PHOTO; val tiny = Sheet(side, side); tiny.use(); painter.paint(Stroke(picture, matrix, up).apply { hold = turn; whole = true }, Look(emptyMap()), side, side, 0f)
                val found = depth.find(tiny.read(), side, plan.aim, true); tiny.free(); val map = IntArray(1); G.glGenTextures(1, map, 0); fill(map[0], found.pixels, side)
                val short = 1440; val sw = if (up > 1) (short * up).toInt() else short; val sh = if (up > 1) short else (short / up).toInt(); val a = Sheet(sw, sh); val b = Sheet(sw, sh)
                painter.lens(picture, matrix, up, map[0], side, turn, found.focus, Depth.gain(found.focus, look.melt), Depth.CALM, a, b, true); b.free(); stroke.soft = a.texture; stroke.power = 1f
            }
            val result = Sheet(ow, oh); result.use(); if (look.paper) { G.glClearColor(PAPER[0], PAPER[1], PAPER[2], 1f); G.glClear(G.GL_COLOR_BUFFER_BIT); stroke.place = WINDOW }
            painter.paint(stroke, look, ow, oh, 7f); val pixels = result.read(); result.free()
            return save(context, pixels, ow, oh, exif)
        } finally { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(display, ground); EGL14.eglDestroyContext(display, gl); EGL14.eglReleaseThread() }
    }
    /** The white card of an instant photo and the picture on it. */
    val PAPER = floatArrayOf(.955f, .945f, .915f); val WINDOW get() = floatArrayOf(.06f, .2f, .88f, .745f)
    fun fill(texture: Int, rgba: ByteBuffer, side: Int) { G.glBindTexture(G.GL_TEXTURE_2D, texture); Sheet.soften(G.GL_TEXTURE_2D); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 1); rgba.rewind(); G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, side, side, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, rgba) }

    /** A series against noise: every frame is laid exactly over the first one, moving things keep only the first frame. */
    private fun stack(painter: Painter, first: Int, matrix: FloatArray, w: Int, h: Int, others: List<ByteArray>, lift: Float, load: (ByteArray) -> Int): Sheet {
        val up = w.toFloat() / h; val plain = Look(emptyMap()); val sum = Sheet(w, h, true); sum.use(); G.glClearColor(0f, 0f, 0f, 0f); G.glClear(G.GL_COLOR_BUFFER_BIT)
        painter.merge(first, first, matrix, 0f, 0f, 0f, sum)
        // Three looks at the hand's tremble: the whole picture, its middle, single points.
        val zooms = floatArrayOf(1f, 3f, max(3f, w / 640f)); val sheets = Sheet(320, max(32, (320 / up).toInt()))
        fun grey(t: Int, zoom: Float): IntArray { sheets.use(); painter.paint(Stroke(t, matrix, up).apply { whole = true; over = zoom }, plain, sheets.width, sheets.height, 0f); val p = sheets.read(); return IntArray(sheets.width * sheets.height) { (p.get(it * 4).toInt() and 255) + 2 * (p.get(it * 4 + 1).toInt() and 255) + (p.get(it * 4 + 2).toInt() and 255) } }
        val own = zooms.map { grey(first, it) }
        for (jpeg in others) { val t = load(jpeg); var dx = 0f; var dy = 0f
            for ((level, zoom) in zooms.withIndex()) { val theirs = grey(t, zoom); val unit = 1f / (sheets.width * zoom); val high = 1f / (sheets.height * zoom); val (x, y) = shift(own[level], theirs, sheets.width, sheets.height, Math.round(dx / unit), Math.round(dy / high), if (level == 0) 12 else 6); dx = x * unit; dy = y * high }
            painter.merge(t, first, matrix, dx * matrix[0], dy * matrix[5], 90f, sum); G.glDeleteTextures(1, intArrayOf(t), 0) }
        sheets.free()
        var at = first; var turned = matrix; var last: Sheet? = null; val id = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        for (side in intArrayOf(640, 160, 40)) { val s = Sheet(side, max(8, (side / up).toInt())); s.use(); painter.paint(Stroke(at, turned, up).apply { whole = true }, plain, s.width, s.height, 0f); last?.free(); last = s; at = s.texture; turned = id }
        val result = Sheet(w, h); painter.resolve(sum, last!!, lift, if (lift > 0) .08f else 0f, .35f, result); sum.free(); last.free(); return result
    }
    /** The move of [b] that fits [a] best, looked for around the guess. */
    private fun shift(a: IntArray, b: IntArray, w: Int, h: Int, gx: Int, gy: Int, reach: Int): Pair<Float, Float> {
        fun far(dx: Int, dy: Int): Long { var sum = 0L; var n = 0; val y0 = max(4, -dy); val y1 = min(h - 4, h - dy); val x0 = max(4, -dx); val x1 = min(w - 4, w - dx); var y = y0; while (y < y1) { var x = x0; while (x < x1) { sum += kotlin.math.abs(a[y * w + x] - b[(y + dy) * w + x + dx]); n++; x += 2 }; y += 2 }; return if (n < 500) Long.MAX_VALUE / 4 else sum * 1000 / n }
        var best = Long.MAX_VALUE; var bx = gx; var by = gy
        for (y in gy - reach..gy + reach) for (x in gx - reach..gx + reach) { val v = far(x, y); if (v < best) { best = v; bx = x; by = y } }
        fun part(m: Long, p: Long): Float { val d = (m + p - 2 * best).toDouble(); return if (d <= 0) 0f else ((m - p) / (2 * d)).toFloat().coerceIn(-.5f, .5f) }
        return bx + part(far(bx - 1, by), far(bx + 1, by)) to by + part(far(bx, by - 1), far(bx, by + 1))
    }
    /** Pixels come from the video chip: the lowest row first. */
    fun save(context: Context, pixels: ByteBuffer, w: Int, h: Int, from: ExifInterface?): Uri {
        val row = ByteArray(w * 4); val other = ByteArray(w * 4)
        for (y in 0 until h / 2) { val a = y * w * 4; val b = (h - 1 - y) * w * 4; pixels.position(a); pixels.get(row); pixels.position(b); pixels.get(other); pixels.position(a); pixels.put(other); pixels.position(b); pixels.put(row) }
        pixels.rewind(); val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); bitmap.copyPixelsFromBuffer(pixels.order(ByteOrder.nativeOrder()))
        val temp = File.createTempFile("photo", ".jpg", context.cacheDir)
        try {
            temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 96, it)) }; bitmap.recycle()
            ExifInterface(temp).apply { for (k in facts) from?.getAttribute(k)?.let { setAttribute(k, it) }; if (from == null) Place.now?.let(::setGpsInfo); setAttribute(ExifInterface.TAG_SOFTWARE, "YAi Pro Camera"); saveAttributes() }
            return Gallery.write(context, "jpg") { out -> temp.inputStream().use { it.copyTo(out) } }
        } finally { temp.delete() }
    }
}
