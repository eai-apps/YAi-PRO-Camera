package expo.modules.proengine

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Finds people on a square picture (MediaPipe Selfie Segmentation, Apache-2.0). Rows come and go from the bottom, as the video chip counts them. */
internal class People(context: Context) : AutoCloseable {
    private val brain = context.assets.open("person.tflite").use { it.readBytes() }.let { b -> Interpreter(ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder()).put(b).apply { rewind() }, Interpreter.Options().setNumThreads(4)) }
    private val input = ByteBuffer.allocateDirect(SIDE * SIDE * 12).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(SIDE * SIDE * 4).order(ByteOrder.nativeOrder())
    private val calm = FloatArray(SIDE * SIDE); private var first = true; private var presence = 0f
    /** Fills [mask] and returns how surely somebody is in the picture, 0..1. */
    fun find(rgba: ByteBuffer, mask: ByteBuffer, side: Int = SIDE): Float {
        input.rewind()
        for (y in SIDE - 1 downTo 0) for (x in 0 until SIDE) { val i = (y * side / SIDE * side + x * side / SIDE) * 4; input.putFloat((rgba.get(i).toInt() and 255) / 255f); input.putFloat((rgba.get(i + 1).toInt() and 255) / 255f); input.putFloat((rgba.get(i + 2).toInt() and 255) / 255f) }
        input.rewind(); output.rewind(); brain.run(input, output); output.rewind(); val f = output.asFloatBuffer(); var sum = 0f
        for (y in 0 until SIDE) for (x in 0 until SIDE) { val a = f.get((SIDE - 1 - y) * SIDE + x); val i = y * SIDE + x; calm[i] = if (first) a else calm[i] * .35f + a * .65f; sum += calm[i]; mask.put(i, (calm[i].coerceIn(0f, 1f) * 255).toInt().toByte()) }
        // Nobody there: the picture stays sharp instead of melting as a whole; the change is gradual.
        val here = ((sum / (SIDE * SIDE) - .008f) / .02f).coerceIn(0f, 1f); presence = if (first) here else presence * .7f + here * .3f; first = false
        return presence
    }
    override fun close() = brain.close()
    companion object { const val SIDE = 256 }
}
