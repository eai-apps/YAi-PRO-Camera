package expo.modules.proengine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Tells how near every point of a picture is (Depth Anything V2 Small, Apache-2.0). Rows come and go from the bottom, as the video chip counts them. */
internal class Depth(private val context: Context) : AutoCloseable {
    private val world = OrtEnvironment.getEnvironment()
    private val brain: OrtSession = context.assets.open("depth.onnx").use { s -> s.readBytes() }.let { b -> OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(min(4, max(2, Runtime.getRuntime().availableProcessors() / 2))); world.createSession(b, o) } }
    private var people: People? = null; private var peopleFailed = false
    private val mask = ByteBuffer.allocateDirect(People.SIDE * People.SIDE)
    private var input = java.nio.FloatBuffer.allocate(0); private var near = FloatArray(0); private var low = 0f; private var high = 1f; private var first = true
    /** Where the picture is sharp, found by the last [find], 0 (far) .. 1 (near). */
    class Found(val side: Int, val focus: Float, val pixels: ByteBuffer, val ms: Long)
    /**
     * [rgba] is a square picture; the answer is the same picture with nearness in alpha.
     * [aim] is the chosen point of this square, from its lower left corner; without it the person in the picture is the subject, or whatever stands in the middle.
     */
    fun find(rgba: ByteBuffer, side: Int, aim: FloatArray?, still: Boolean): Found {
        val began = System.nanoTime(); val n = side * side
        if (input.capacity() != n * 3) { input = ByteBuffer.allocateDirect(n * 12).order(ByteOrder.nativeOrder()).asFloatBuffer(); near = FloatArray(n); first = true }
        for (c in 0..2) { val m = MEAN[c]; val s = SPREAD[c]; for (y in 0 until side) { val row = (side - 1 - y) * side; for (x in 0 until side) input.put(c * n + y * side + x, ((rgba.get((row + x) * 4 + c).toInt() and 255) / 255f - m) / s) } }
        input.rewind()
        val raw = FloatArray(n)
        OnnxTensor.createTensor(world, input, longArrayOf(1, 3, side.toLong(), side.toLong())).use { t -> brain.run(mapOf("image" to t)).use { r -> (r[0] as OnnxTensor).floatBuffer.get(raw) } }
        val order = FloatArray(n / 7) { raw[it * 7] }.also { it.sort() }; val a = order[order.size / 50]; val b = max(a + 1f, order[order.size - 1 - order.size / 50])
        if (first || still) { low = a; high = b } else { low += (a - low) * .25f; high += (b - high) * .25f }
        for (y in 0 until side) for (x in 0 until side) { val v = ((raw[(side - 1 - y) * side + x] - low) / (high - low)).coerceIn(0f, 1f); val i = y * side + x; near[i] = if (first || still) v else near[i] + (v - near[i]) * (if (abs(v - near[i]) > .15f) .85f else .5f) }
        first = false
        val out = ByteBuffer.allocateDirect(n * 4); for (i in 0 until n) { out.put(i * 4, rgba.get(i * 4)); out.put(i * 4 + 1, rgba.get(i * 4 + 1)); out.put(i * 4 + 2, rgba.get(i * 4 + 2)); out.put(i * 4 + 3, (near[i] * 255).toInt().toByte()) }
        return Found(side, focus(rgba, side, aim), out, (System.nanoTime() - began) / 1_000_000)
    }
    private fun focus(rgba: ByteBuffer, side: Int, aim: FloatArray?): Float {
        if (aim != null) {
            val r = max(3, side / 45); val cx = (aim[0] * side).toInt().coerceIn(r, side - 1 - r); val cy = (aim[1] * side).toInt().coerceIn(r, side - 1 - r)
            val own = ArrayList<Float>(); for (y in cy - r..cy + r) for (x in cx - r..cx + r) own.add(near[y * side + x]); own.sort(); return own[own.size / 2]
        }
        // The middle of the picture counts more than its edges.
        fun weight(x: Int, y: Int): Float { val dx = (x + .5f) / side - .5f; val dy = (y + .5f) / side - .52f; return max(0f, 1f - (dx * dx + dy * dy) * 4.2f) }
        val here = if (peopleFailed) 0f else try { (people ?: People(context).also { people = it }).find(rgba, mask, side) } catch (e: Throwable) { Log.w("ProEngine", "people", e); peopleFailed = true; 0f }
        val bins = FloatArray(101); var all = 0f; val person = here > .5f
        for (y in 0 until side step 2) for (x in 0 until side step 2) {
            val w = if (person) (if ((mask.get(y * People.SIDE / side * People.SIDE + x * People.SIDE / side).toInt() and 255) > 150) .15f + weight(x, y) else 0f) else weight(x, y).let { it * it * it }
            bins[(near[y * side + x] * 100).toInt()] += w; all += w }
        // Things in the middle: the nearer part of them, for a table behind a cup is not the subject.
        var sum = 0f; val want = all * (if (person) .5f else .72f); for (i in 0..100) { sum += bins[i]; if (sum >= want) return i / 100f }
        return .5f
    }
    override fun close() { brain.close(); people?.close() }
    companion object {
        /** Sides are whole steps of 14. */
        const val QUICK = 196; const val GOOD = 252; const val PHOTO = 518
        private val MEAN = floatArrayOf(.485f, .456f, .406f); private val SPREAD = floatArrayOf(.229f, .224f, .225f)
        /** How fast sharpness goes away around [focus] when the lens is opened by [open] (1 is f/1.4). */
        fun gain(focus: Float, open: Float) = 1.15f / max(.4f, focus) * open
        const val CALM = .075f
    }
}
