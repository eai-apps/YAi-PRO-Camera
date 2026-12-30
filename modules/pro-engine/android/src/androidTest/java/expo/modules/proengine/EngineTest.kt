package expo.modules.proengine

import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The real engine with the camera of the emulator: what it promises must be found in the files. */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val tool = InstrumentationRegistry.getInstrumentation(); private val context = tool.targetContext
    private val events = CopyOnWriteArrayList<Map<String, Any>>(); private val made = mutableListOf<String>(); private lateinit var stage: Stage
    private val report get() = Lens.report(context)

    @Before fun open() {
        for (p in listOf("CAMERA", "RECORD_AUDIO")) tool.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.$p")
        val screen = SurfaceTexture(false).apply { setDefaultBufferSize(540, 960) }; stage = Stage(context, screen) { if (it["kind"] != "stats" || events.none { e -> e["kind"] == "stats" }) { events.add(it); if (it["kind"] != "stats") Log.i("ProTest", "$it") } }
        @Suppress("UNCHECKED_CAST") Log.i("ProTest", "lenses ${(report["lenses"] as List<Map<String, Any>>).map { it - "slow" }}")
    }
    @After fun close() { stage.close(); Gallery.delete(context, made) }
    private fun lens(front: Boolean) = Lens.main(Lens.all(context), front)
    private fun await(kind: String, seconds: Int = 25) { val end = SystemClock.elapsedRealtime() + seconds * 1000; while (events.none { it["kind"] == kind }) { check(SystemClock.elapsedRealtime() < end) { "no '$kind', got $events" }; Thread.sleep(50) } }
    private fun setup(mode: String, front: Boolean = false, vararg more: Pair<String, Any>) { events.clear(); stage.set(Setup(mapOf("lens" to lens(front)!!.key, "mode" to mode, "width" to 1280, "height" to 720, "fps" to 30, "sound" to true) + more)); await("ready") }
    private class Film(val ms: Long, val w: Int, val h: Int, val turn: Int, val sound: Boolean, val frames: Int)
    private fun film(uri: String): Film { val m = MediaMetadataRetriever(); m.setDataSource(context, Uri.parse(uri)); fun n(k: Int) = m.extractMetadata(k)?.toIntOrNull() ?: 0
        return Film(n(MediaMetadataRetriever.METADATA_KEY_DURATION).toLong(), n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes", n(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)).also { Log.i("ProTest", "film ${it.ms} ms ${it.w}x${it.h} turn ${it.turn} sound ${it.sound} frames ${it.frames}"); m.release() } }
    private fun photo(keep: Boolean = false): List<String> { val gate = CountDownLatch(1); var uris: List<String>? = null; var words = ""; val began = SystemClock.elapsedRealtime(); stage.photo("off", keep) { u, w -> uris = u; words = w; gate.countDown() }; assertTrue("photo in time", gate.await(150, TimeUnit.SECONDS)); Log.i("ProTest", "photo took ${SystemClock.elapsedRealtime() - began} ms"); assertNotNull(words, uris); made.addAll(uris!!); return uris!! }
    private fun size(uri: String) = context.contentResolver.openInputStream(Uri.parse(uri))!!.use { BitmapFactory.decodeStream(it) }.let { it.width to it.height }

    @Test fun pauseIsNotInTheFilm() {
        setup("video"); stage.hear(Stage.Hears(on = true)); Thread.sleep(500); stage.record(); Thread.sleep(2500); stage.pause(); Thread.sleep(3000); stage.resume(); Thread.sleep(2500)
        val uris = stage.stop(); made.addAll(uris); assertEquals(1, uris.size); val f = film(uris[0])
        assertTrue("length ${f.ms}", f.ms in 3500..6200); assertEquals(1280 to 720, f.w to f.h); assertEquals(90, f.turn); assertTrue("frames ${f.frames}", f.frames > 15)
        assertTrue(Gallery.list(context, 5).any { it["uri"] == uris[0] })
    }
    @Test fun phoneOnItsSide() { stage.phoneHold = 90; setup("video"); stage.record(); Thread.sleep(2000); val u = stage.stop(); made.addAll(u); assertEquals(0, film(u[0]).turn) }
    @Test fun cameraMayChangeWhileFilming() {
        if (lens(true) == null) return
        setup("video"); stage.record(); Thread.sleep(2000); setup("video", true); Thread.sleep(2000); val u = stage.stop(); made.addAll(u); assertTrue(film(u[0]).ms > 3500)
    }
    @Test fun lostViewfinderSavesTheFilm() { setup("video"); stage.record(); Thread.sleep(2000); events.clear(); stage.close(); val e = events.first { it["kind"] == "stopped" }; @Suppress("UNCHECKED_CAST") val u = e["uris"] as List<String>; made.addAll(u); assertEquals(1, u.size); assertTrue(film(u[0]).ms > 1000) }
    @Test fun hevcAndLapse() {
        if (Lens.encodes("video/hevc", 1280, 720, 30)) { setup("video", false, "codec" to "hevc"); stage.record(); Thread.sleep(1800); val u = stage.stop(); made.addAll(u); assertTrue(film(u[0]).ms > 900) }
        setup("lapse", false, "every" to .2); stage.record(); Thread.sleep(4000); val u = stage.stop(); made.addAll(u); val f = film(u[0]); assertTrue("lapse ${f.ms}", f.ms in 200..1500)
    }
    @Test fun photosAndFilters() {
        // The camera of the Android 10 emulator never gives a still picture.
        if (android.os.Build.VERSION.SDK_INT < 30) return
        setup("photo"); val plain = photo(); assertEquals(1, plain.size); val (w, h) = size(plain[0]); Log.i("ProTest", "photo $w x $h")
        stage.set(Look(mapOf("grade" to listOf(1, 1, 1, 0, 0, 0, 1, 0, 1.3, .4, .05), "melt" to .7))); val two = photo(true); assertEquals(2, two.size)
        setup("photo", false, "shape" to 1.0); val (a, b) = size(photo()[0]); assertEquals(a, b)
    }
    @Test fun twoFilmsBecomeOne() {
        setup("video"); val parts = List(2) { stage.record(); Thread.sleep(2000); stage.stop()[0].also(made::add) }; val gate = CountDownLatch(1); var one: String? = null; var words = ""
        Join.start(context, parts.map { Join.Piece(it, 0, 0, false) }, Join.Style("lofi", .5f, .8f, "zoom"), {}) { u, w -> one = u; words = w; gate.countDown() }
        assertTrue(gate.await(150, TimeUnit.SECONDS)); assertNotNull(words, one); made.add(one!!); val sum = parts.sumOf { film(it).ms }; assertTrue(film(one!!).ms in sum - 700..sum + 700)
    }
    /** The model knows that the lower half of this drawing, a big near ball on a floor, is nearer than the wall. */
    @Test fun depthSeesWhatIsNear() {
        val side = Depth.QUICK; val b = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1)
        c.drawColor(0xFFB9C4D0.toInt()); p.color = 0xFF6B4A30.toInt(); c.drawRect(0f, side * .6f, side.toFloat(), side.toFloat(), p); p.shader = android.graphics.RadialGradient(side * .45f, side * .6f, side * .35f, 0xFFFF7A55.toInt(), 0xFF5A1408.toInt(), android.graphics.Shader.TileMode.CLAMP); c.drawCircle(side * .5f, side * .68f, side * .24f, p)
        val rgba = java.nio.ByteBuffer.allocateDirect(side * side * 4); for (y in 0 until side) for (x in 0 until side) { val v = b.getPixel(x, side - 1 - y); rgba.put((v shr 16).toByte()); rgba.put((v shr 8).toByte()); rgba.put(v.toByte()); rgba.put(-1) }
        Depth(context).use { d -> val f = d.find(rgba, side, floatArrayOf(.5f, .32f), true); val wall = f.pixels.get((side * 9 / 10 * side + side / 2) * 4 + 3).toInt() and 255; Log.i("ProTest", "depth ball ${f.focus} wall ${wall / 255f} in ${f.ms} ms"); assertTrue("ball ${f.focus} wall $wall", f.focus > wall / 255f + .3f) }
    }
    @Test fun lensRetroAndEffectsWhileFilming() {
        setup("video"); val retro = Look(mapOf("grade" to listOf(1.1, 1, .8, .05, .03, .02, 1, .9, 1, .5, .1), "film" to listOf(1, 1, .9, 1, 1, .8, .8, .3, .4, .3, .004, .5, .8, 1, 1, 1), "fx" to listOf(5, .5, .3), "melt" to 1)); stage.set(retro)
        stage.touch(.5f, .5f, false); Thread.sleep(6000); stage.record(); Thread.sleep(3000); val u = stage.stop(); made.addAll(u); assertTrue(film(u[0]).ms > 1500); assertTrue("$events", events.none { it["kind"] == "error" })
        for (kind in 1..11) { stage.set(Look(mapOf("fx" to listOf(kind, .7, .2)))); Thread.sleep(500) }; assertTrue("$events", events.none { it["kind"] == "error" })
    }
    @Test fun longExposure() { for (how in listOf("water", "lights", "crowd")) { setup("photo", false, "trace" to how, "seconds" to 2); val u = photo(); assertEquals(1, u.size); val (w, h) = size(u[0]); Log.i("ProTest", "$how $w x $h"); assertTrue(h > w) } }
    @Test fun nightSeriesAndUltraZoom() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        setup("photo", false, "series" to 4, "lift" to 1.1); assertEquals(1, photo().size)
        setup("photo"); stage.zoomTo(50f); Thread.sleep(800); assertEquals(1, photo().size)
    }
    /** Pieces of one long picture shown to the ruler of the panorama: it must find how far they were moved. */
    @Test fun rulerFindsTheMove() {
        val w = 200; val h = 120; val r = java.util.Random(4); val big = Array(h + 40) { IntArray(w + 80) }; repeat(260) { val x = r.nextInt(w + 60); val y = r.nextInt(h + 20); val v = r.nextInt(900); for (j in y until minOf(h + 40, y + 14)) for (i in x until minOf(w + 80, x + 18)) big[j][i] = v }
        fun cutOut(x: Int, y: Int) = IntArray(w * h) { big[y + it / w][x + it % w] }
        val (dx, dy) = Darkroom.shift(cutOut(20, 10), cutOut(26, 7), w, h, 0, 0, 8); assertEquals(-6f, dx, .3f); assertEquals(3f, dy, .3f)
    }
    @Test fun panoramaNeedsAMove() { setup("photo", false, "trace" to "pano"); val gate = CountDownLatch(1); var words = ""; var uris: List<String>? = null; stage.photo("off", false) { u, w -> uris = u; words = w; gate.countDown() }; Thread.sleep(2500); stage.traceStop(); assertTrue(gate.await(20, TimeUnit.SECONDS)); uris?.let(made::addAll); assertTrue(words, uris != null || words.isNotEmpty()) }
}
