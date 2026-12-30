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
    class Plan(val look: Look, val square: Boolean = false, val mirror: Boolean = false, val melt: Boolean = false, val aim: FloatArray? = null, val over: Float = 1f, val lift: Float = 0f, val together: Boolean = false)
    private val facts = listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF)

    fun develop(context: Context, jpegs: List<ByteArray>, plan: Plan): Uri {
        val jpeg = jpegs.first(); val look = plan.look
        val exif = ExifInterface(ByteArrayInputStream(jpeg)); val turn = exif.rotationDegrees
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)
        val found = arrayOfNulls<EGLConfig>(1); check(EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE), 0, found, 0, 1, IntArray(1), 0)) { "Видеочип занят" }
        val gl = chip(display, found[0])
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
                val one = if (plan.together) { val (second, w2, h2) = load(jpegs[1]); check(w2 == w && h2 == h && ExifInterface(ByteArrayInputStream(jpegs[1])).rotationDegrees == turn) { "Держи телефон так же, как в первый раз" }; together(context, painter, first, second, matrix, w, h, turn).also { G.glDeleteTextures(1, intArrayOf(second), 0) } }
                    else stack(painter, first, matrix, w, h, jpegs.drop(1), plan.lift) { b -> load(b).first }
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
            val result = Sheet(ow, oh); result.use(); if (look.framed) { card(look); stroke.place = look.window(ow.toFloat(), oh.toFloat()) }
            painter.paint(stroke, look, ow, oh, 7f); val pixels = result.read(); result.free()
            return save(context, pixels, ow, oh, exif)
        } finally { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(display, ground); EGL14.eglDestroyContext(display, gl); EGL14.eglReleaseThread() }
    }
    /** The colour of the frame around a picture. */
    fun card(l: Look) { G.glClearColor(l.frame[4], l.frame[5], l.frame[6], 1f); G.glClear(G.GL_COLOR_BUFFER_BIT) }
    fun fill(texture: Int, rgba: ByteBuffer, side: Int) { G.glBindTexture(G.GL_TEXTURE_2D, texture); Sheet.soften(G.GL_TEXTURE_2D); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 1); rgba.rewind(); G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, side, side, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, rgba) }

    /** A series against noise: every frame is laid exactly over the first one, moving things keep only the first frame. */
    private fun stack(painter: Painter, first: Int, matrix: FloatArray, w: Int, h: Int, others: List<ByteArray>, lift: Float, load: (ByteArray) -> Int): Sheet {
        val up = w.toFloat() / h; val plain = Look(emptyMap()); val sum = Sheet(w, h, true); sum.use(); G.glClearColor(0f, 0f, 0f, 0f); G.glClear(G.GL_COLOR_BUFFER_BIT)
        painter.merge(first, first, matrix, 0f, 0f, 0f, sum)
        val fit = Fit(painter, first, matrix, w, h)
        if (sum.deep) for (jpeg in others) { val t = load(jpeg); val (dx, dy) = fit.of(t, 12); painter.merge(t, first, matrix, dx * matrix[0], dy * matrix[5], 90f, sum); G.glDeleteTextures(1, intArrayOf(t), 0) }
        fit.free()
        var at = first; var turned = matrix; var last: Sheet? = null; val id = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        for (side in intArrayOf(640, 160, 40)) { val s = Sheet(side, max(8, (side / up).toInt())); s.use(); painter.paint(Stroke(at, turned, up).apply { whole = true }, plain, s.width, s.height, 0f); last?.free(); last = s; at = s.texture; turned = id }
        val result = Sheet(w, h); painter.resolve(sum, last!!, lift, if (lift > 0) .08f else 0f, .35f, result); sum.free(); last.free(); return result
    }
    /** How another photo lies over the first one: the whole picture, its middle, single points. The answer is in parts of the picture. */
    private class Fit(val painter: Painter, first: Int, val matrix: FloatArray, w: Int, h: Int) {
        val up = w.toFloat() / h; val zooms = floatArrayOf(1f, 3f, max(3f, w / 640f)); val sheets = Sheet(320, max(32, (320 / up).toInt())); val own = zooms.map { grey(first, it) }
        fun grey(t: Int, zoom: Float): IntArray { sheets.use(); painter.paint(Stroke(t, matrix, up).apply { whole = true; over = zoom }, Look(emptyMap()), sheets.width, sheets.height, 0f); return grey(sheets) }
        fun of(t: Int, reach: Int): Pair<Float, Float> { var dx = 0f; var dy = 0f
            for ((level, zoom) in zooms.withIndex()) { val theirs = grey(t, zoom); val unit = 1f / (sheets.width * zoom); val high = 1f / (sheets.height * zoom); val (x, y) = shift(own[level], theirs, sheets.width, sheets.height, Math.round(dx / unit), Math.round(dy / high), if (level == 0) reach else 6); dx = x * unit; dy = y * high }
            return dx to dy }
        fun free() = sheets.free()
    }
    fun grey(s: Sheet): IntArray { val p = s.read(); return IntArray(s.width * s.height) { (p.get(it * 4).toInt() and 255) + 2 * (p.get(it * 4 + 1).toInt() and 255) + (p.get(it * 4 + 2).toInt() and 255) } }

    /**
     * Two photos of one place: whoever stands in the second and not in the first steps into the first one.
     * The newcomer is found by nearness: where he stands, the second picture is nearer than the first.
     */
    private fun together(context: Context, painter: Painter, a: Int, b: Int, matrix: FloatArray, w: Int, h: Int, turn: Int): Sheet {
        val up = w.toFloat() / h; val fit = Fit(painter, a, matrix, w, h); val (dx, dy) = fit.of(b, 26); fit.free()
        val moved = FloatArray(16).also { val t = FloatArray(16); Matrix.setIdentityM(t, 0); Matrix.translateM(t, 0, dx, dy, 0f); Matrix.multiplyMM(it, 0, matrix, 0, t, 0) }
        val side = Depth.PHOTO; val n = side * side; val tiny = Sheet(side, side)
        fun look(t: Int, m: FloatArray): ByteBuffer { tiny.use(); painter.paint(Stroke(t, m, up).apply { hold = turn; whole = true }, Look(emptyMap()), side, side, 0f); val p = tiny.read(); return ByteBuffer.allocateDirect(n * 4).also { it.put(p); it.rewind(); p.rewind() } }
        val (pa, pb) = Depth(context).use { d -> d.find(look(a, matrix), side, null, true).pixels to d.find(look(b, moved), side, null, true).pixels }; tiny.free()
        fun near(p: ByteBuffer, i: Int) = (p.get(i * 4 + 3).toInt() and 255) / 255f
        // The two maps have their own scales: what did not change tells how one becomes the other.
        var k = 1.0; var c = 0.0
        for (limit in floatArrayOf(.5f, .25f, .12f, .07f, .05f)) { var m = 0; var sx = 0.0; var sy = 0.0; var xx = 0.0; var xy = 0.0
            for (i in 0 until n step 5) { val x = near(pb, i).toDouble(); val y = near(pa, i).toDouble(); if (kotlin.math.abs(k * x + c - y) < limit) { m++; sx += x; sy += y; xx += x * x; xy += x * y } }
            val d = m * xx - sx * sx; if (m > n / 40 && d > 1e-3) { k = ((m * xy - sx * sy) / d).coerceIn(.3, 3.0); c = (sy - k * sx) / m } }
        val mask = FloatArray(n); val gain = DoubleArray(6)
        for (i in 0 until n) { val more = (k * near(pb, i) + c - near(pa, i)).toFloat(); var other = 0; for (q in 0..2) { val u = pa.get(i * 4 + q).toInt() and 255; val v = pb.get(i * 4 + q).toInt() and 255; other += kotlin.math.abs(u - v); if (kotlin.math.abs(more) < .04f && u in 12..243 && v in 12..243) { gain[q] += u.toDouble(); gain[q + 3] += v.toDouble() } }
            mask[i] = if (more > .055f && other > 18) 1f else 0f }
        // Specks go away; a person is one large patch.
        val soft = blur(blur(mask, side, 3), side, 3); val seen = IntArray(n); val sizes = ArrayList<Int>().apply { add(0) }; val queue = IntArray(n)
        for (s in 0 until n) if (soft[s] > .5f && seen[s] == 0) { val id = sizes.size; var from = 0; var to = 0; queue[to++] = s; seen[s] = id; while (from < to) { val i = queue[from++]; val x = i % side; val y = i / side; for ((nx, ny) in arrayOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) if (nx in 0 until side && ny in 0 until side) { val j = ny * side + nx; if (seen[j] == 0 && soft[j] > .5f) { seen[j] = id; queue[to++] = j } } }; sizes.add(to) }
        val large = sizes.max(); check(large > n / 220) { "Не вижу, кто добавился. Сними второй кадр ещё раз" }
        val body = FloatArray(n) { if (seen[it] > 0 && sizes[seen[it]] > max(n / 300, large / 12)) 1f else 0f }; val wide = blur(blur(body, side, 5), side, 4); val out = ByteBuffer.allocateDirect(n)
        for (i in 0 until n) { val before = near(pa, i) - (k * near(pb, i) + c).toFloat() > .06f; out.put(i, ((if (before) 0f else ((wide[i] - .08f) / .3f).coerceIn(0f, 1f)) * 255).toInt().toByte()) }
        val id = IntArray(1); G.glGenTextures(1, id, 0); G.glBindTexture(G.GL_TEXTURE_2D, id[0]); Sheet.soften(G.GL_TEXTURE_2D); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 1); out.rewind(); G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_LUMINANCE, side, side, 0, G.GL_LUMINANCE, G.GL_UNSIGNED_BYTE, out)
        val result = Sheet(w, h); painter.mixed(a, matrix, b, moved, id[0], turn, FloatArray(3) { q -> if (gain[q + 3] > 0) (gain[q] / gain[q + 3]).toFloat().coerceIn(.6f, 1.6f) else 1f }, result); G.glDeleteTextures(1, id, 0); return result
    }
    private fun blur(a: FloatArray, side: Int, r: Int): FloatArray { val t = FloatArray(a.size); val o = FloatArray(a.size); val k = 1f / (2 * r + 1)
        for (y in 0 until side) { var s = 0f; for (x in -r..r) s += a[y * side + x.coerceIn(0, side - 1)]; for (x in 0 until side) { t[y * side + x] = s * k; s += a[y * side + min(side - 1, x + r + 1)] - a[y * side + max(0, x - r)] } }
        for (x in 0 until side) { var s = 0f; for (y in -r..r) s += t[y.coerceIn(0, side - 1) * side + x]; for (y in 0 until side) { o[y * side + x] = s * k; s += t[min(side - 1, y + r + 1) * side + x] - t[max(0, y - r) * side + x] } }
        return o }
    /** A small upright copy of the first photo, shown over the viewfinder so that the second one is taken from the same spot. */
    fun ghost(context: Context, jpeg: ByteArray, mirror: Boolean): String {
        val o = BitmapFactory.Options().apply { inSampleSize = 4 }; val b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o) ?: error("Снимок не прочитался"); val m = android.graphics.Matrix().apply { postRotate(ExifInterface(ByteArrayInputStream(jpeg)).rotationDegrees.toFloat()); if (mirror) postScale(-1f, 1f) }
        context.cacheDir.listFiles { f -> f.name.startsWith("ghost") }?.forEach { it.delete() }; val f = File(context.cacheDir, "ghost${System.currentTimeMillis()}.jpg"); f.outputStream().use { Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).compress(Bitmap.CompressFormat.JPEG, 80, it) }; return "ghost:file://${f.path}"
    }

    /** The move of [b] that fits [a] best, looked for around the guess. */
    fun shift(a: IntArray, b: IntArray, w: Int, h: Int, gx: Int, gy: Int, reach: Int): Pair<Float, Float> {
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
