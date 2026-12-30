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
    private val facts = listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_SHUTTER_SPEED_VALUE)

    fun develop(context: Context, jpeg: ByteArray, look: Look, square: Boolean, mirror: Boolean): Uri {
        val exif = ExifInterface(ByteArrayInputStream(jpeg)); val turn = exif.rotationDegrees
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 0)
        val found = arrayOfNulls<EGLConfig>(1); check(EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE), 0, found, 0, 1, IntArray(1), 0)) { "Видеочип занят" }
        val gl = EGL14.eglCreateContext(display, found[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val ground = EGL14.eglCreatePbufferSurface(display, found[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, ground, ground, gl)) { "Видеочип занят" }
        try {
            val limit = IntArray(1); G.glGetIntegerv(G.GL_MAX_TEXTURE_SIZE, limit, 0)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
            var sample = 1; while (max(size.outWidth, size.outHeight) / sample > min(limit[0], 8192)) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("Снимок не прочитался")
            val w = bitmap.width; val h = bitmap.height; val id = IntArray(2); G.glGenTextures(2, id, 0); G.glBindTexture(G.GL_TEXTURE_2D, id[0]); Sheet.soften(G.GL_TEXTURE_2D); GLUtils.texImage2D(G.GL_TEXTURE_2D, 0, bitmap, 0); bitmap.recycle()
            val painter = Painter(false); val up = w.toFloat() / h
            // Row 0 of a bitmap is its top; the turn of the photo is undone like the way a phone is held.
            val matrix = FloatArray(16).also { Matrix.setIdentityM(it, 0); it[5] = -1f; it[13] = 1f }
            val hold = turn; val lying = turn % 180 != 0; var ow = if (lying) h else w; var oh = if (lying) w else h; if (square) { ow = min(ow, oh); oh = ow }
            val stroke = Stroke(id[0], matrix, up).apply { this.hold = hold; flip = mirror }
            if (look.melt > 0) People(context).use { people ->
                val tiny = Sheet(People.SIDE, People.SIDE); tiny.use(); painter.paint(Stroke(id[0], matrix, up).apply { this.hold = hold; whole = true }, Look(emptyMap()), tiny.width, tiny.height, 0f)
                val mask = ByteBuffer.allocateDirect(People.SIDE * People.SIDE); val here = people.find(tiny.read(), mask); tiny.free()
                G.glBindTexture(G.GL_TEXTURE_2D, id[1]); Sheet.soften(G.GL_TEXTURE_2D); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 1); mask.rewind(); G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_LUMINANCE, People.SIDE, People.SIDE, 0, G.GL_LUMINANCE, G.GL_UNSIGNED_BYTE, mask)
                val sw = if (up > 1) (420 * up).toInt() else 420; val sh = if (up > 1) 420 else (420 / up).toInt(); val a = Sheet(sw, sh); val b = Sheet(sw, sh)
                painter.melt(id[0], matrix, up, id[1], hold, look.melt, a, b); stroke.mask = id[1]; stroke.maskHold = hold; stroke.soft = b.texture; stroke.power = min(1f, here * 1.4f)
            }
            val result = Sheet(ow, oh); result.use(); painter.paint(stroke, look, ow, oh, 7f); val pixels = result.read(); result.free()
            return save(context, pixels, ow, oh, exif)
        } finally { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(display, ground); EGL14.eglDestroyContext(display, gl); EGL14.eglReleaseThread() }
    }
    /** Pixels come from the video chip: the lowest row first. */
    fun save(context: Context, pixels: ByteBuffer, w: Int, h: Int, from: ExifInterface?): Uri {
        val row = ByteArray(w * 4); val other = ByteArray(w * 4)
        for (y in 0 until h / 2) { val a = y * w * 4; val b = (h - 1 - y) * w * 4; pixels.position(a); pixels.get(row); pixels.position(b); pixels.get(other); pixels.position(a); pixels.put(other); pixels.position(b); pixels.put(row) }
        pixels.rewind(); val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); bitmap.copyPixelsFromBuffer(pixels.order(ByteOrder.nativeOrder()))
        val temp = File.createTempFile("photo", ".jpg", context.cacheDir)
        try {
            temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 96, it)) }; bitmap.recycle()
            if (from != null) ExifInterface(temp).apply { for (k in facts) from.getAttribute(k)?.let { setAttribute(k, it) }; setAttribute(ExifInterface.TAG_SOFTWARE, "YAi Pro Camera"); saveAttributes() }
            return Gallery.write(context, "jpg") { out -> temp.inputStream().use { it.copyTo(out) } }
        } finally { temp.delete() }
    }
}
