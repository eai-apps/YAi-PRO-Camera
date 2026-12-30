package expo.modules.proengine

/** What the person wants from the camera. Everything comes from JS as plain numbers and words. */
internal class Setup(m: Map<String, Any?>) {
    private val raw = m
    private fun n(k: String, d: Double) = (raw[k] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: d
    private fun b(k: String) = raw[k] as? Boolean ?: false
    val lens = m["lens"] as? String ?: ""
    val second = m["second"] as? String ?: ""
    /** photo, video, slow, lapse */
    val mode = m["mode"] as? String ?: "photo"
    val width = n("width", 1920.0).toInt(); val height = n("height", 1080.0).toInt()
    val fps = n("fps", 30.0).toInt().coerceIn(1, 960)
    val hevc = m["codec"] == "hevc"
    val mbps = n("mbps", 0.0)
    /** width / height of a photo lying on its side: 4:3, 16:9 or 1. */
    val shape = n("shape", 4.0 / 3)
    val steady = b("steady"); val dng = b("raw"); val sound = b("sound"); val flat = b("flat"); val soft = b("soft"); val mirror = b("mirror")
    /** seconds between two frames of a time lapse */
    val every = n("every", 1.0).coerceIn(.05, 600.0)
    val film get() = mode != "photo"
    /** A change of these needs a new camera session. */
    val shapeKey get() = listOf(lens, second, mode, width, height, fps, shape, dng, steady, flat).joinToString("|")
}

/** Values set by hand; a missing one stays automatic. */
internal class Hand(m: Map<String, Any?>) {
    private val raw = m
    private fun n(k: String) = (raw[k] as? Number)?.toDouble()?.takeIf { it.isFinite() }
    val iso = n("iso")?.toInt(); val ns = n("ns")?.toLong()
    val focus = n("focus")?.toFloat(); val kelvin = n("kelvin")?.toFloat(); val tint = n("tint")?.toFloat() ?: 0f
    val ev = n("ev") ?: 0.0
    val lockLight = raw["lockLight"] as? Boolean ?: false; val lockColour = raw["lockColour"] as? Boolean ?: false
    val torch = raw["torch"] as? Boolean ?: false
}

/** What is painted over or into the picture. */
internal class Look(m: Map<String, Any?>) {
    private val raw = m
    private fun n(k: String, d: Float) = (raw[k] as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: d
    /** gain rgb, lift rgb, gamma, saturation, contrast, vignette, grain */
    val grade: FloatArray = ((m["grade"] as? List<*>)?.map { (it as? Number)?.toFloat() ?: 0f }?.toFloatArray()?.takeIf { it.size == 11 }) ?: PLAIN
    val graded = !grade.contentEquals(PLAIN)
    /** brightness that is already lost, 0 = off */
    val zebra = n("zebra", 0f); val peak = n("peak", 0f); val levels = raw["levels"] as? Boolean ?: false
    val heat = raw["heat"] as? Boolean ?: false
    /** how much the background melts, 0..1 */
    val melt = n("melt", 0f).coerceIn(0f, 1f)
    val layout = m["layout"] as? String ?: "pip"; val x = n("x", 1f).coerceIn(0f, 1f); val y = n("y", 0f).coerceIn(0f, 1f); val swapped = raw["swapped"] as? Boolean ?: false
    companion object { val PLAIN = floatArrayOf(1f, 1f, 1f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f) }
}
