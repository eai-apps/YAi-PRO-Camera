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
    private fun photo(keep: Boolean = false): List<String> { val gate = CountDownLatch(1); var uris: List<String>? = null; var words = ""; stage.photo("off", keep) { u, w -> uris = u; words = w; gate.countDown() }; assertTrue("photo in time", gate.await(30, TimeUnit.SECONDS)); assertNotNull(words, uris); made.addAll(uris!!); return uris!! }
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
        Join.start(context, parts.map { Join.Piece(it, 0, 0, false) }, {}) { u, w -> one = u; words = w; gate.countDown() }
        assertTrue(gate.await(150, TimeUnit.SECONDS)); assertNotNull(words, one); made.add(one!!); val sum = parts.sumOf { film(it).ms }; assertTrue(film(one!!).ms in sum - 700..sum + 700)
    }
}
