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
    /** extra frames for one photo: a series against noise */
    val series = n("series", 1.0).toInt().coerceIn(1, 12); val lift = n("lift", 0.0).toFloat().coerceIn(0f, 3f)
    /** painted from the running picture: water, lights, crowd, pano; "together" takes two photos and makes one */
    val trace = m["trace"] as? String ?: ""; val live get() = trace.isNotEmpty() && trace != "together"; val seconds = n("seconds", 4.0).coerceIn(.5, 60.0)
    val every = n("every", 1.0).coerceIn(.05, 600.0)
    val film get() = mode != "photo"
    /** A change of these needs a new camera session. */
    val shapeKey get() = listOf(lens, second, mode, width, height, fps, shape, dng, steady, flat, live).joinToString("|")
}

/** Values set by hand; a missing one stays automatic. */
internal class Hand(m: Map<String, Any?>) {
    private val raw = m
    /** The same wishes with light and colour held: parts of one picture must match. */
    fun still() = Hand(raw + mapOf("lockLight" to true, "lockColour" to true))
    private fun n(k: String) = (raw[k] as? Number)?.toDouble()?.takeIf { it.isFinite() }
    val iso = n("iso")?.toInt(); val ns = n("ns")?.toLong()
    val focus = n("focus")?.toFloat(); val kelvin = n("kelvin")?.toFloat(); val tint = n("tint")?.toFloat() ?: 0f
    val ev = n("ev") ?: 0.0
    val lockLight = raw["lockLight"] as? Boolean ?: false; val lockColour = raw["lockColour"] as? Boolean ?: false
    val torch = raw["torch"] as? Boolean ?: false
    /** looks for sharpness close to the glass */
    val close = raw["close"] as? Boolean ?: false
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
    private fun list(k: String, n: Int, d: FloatArray) = (raw[k] as? List<*>)?.map { (it as? Number)?.toFloat()?.takeIf { v -> v.isFinite() } ?: 0f }?.toFloatArray()?.takeIf { it.size == n } ?: d
    /** shadow tint rgb, light tint rgb, tint, curve, bloom, halation, colour shift, leak, dust, softness, paper frame, date */
    val film = list("film", 16, NOFILM); val filmed = film.any { it != 0f }
    /** margins left, bottom, right, top as parts of the short side, colour rgb, shape of the picture (long / short, 0 = free) */
    val frame = list("frame", 8, if (film[14] > 0) CARD else NOFRAME); val framed get() = frame.any { it != 0f }
    /** Where the picture stands inside its frame. */
    fun window(w: Float, h: Float): FloatArray { val s = minOf(w, h); var x = frame[0] * s / w; var y = frame[1] * s / h; var pw = 1 - x - frame[2] * s / w; var ph = 1 - y - frame[3] * s / h
        if (frame[7] > 0) { val want = if (w > h) frame[7] else 1 / frame[7]; val own = pw * w / (ph * h); val bar = frame[7] > 1.9f && w <= h; val to = if (bar) frame[7] else want; if (own > to) { val n = ph * h * to / w; x += (pw - n) / 2; pw = n } else { val n = pw * w / to / h; y += (ph - n) / 2; ph = n } }
        return floatArrayOf(x, y, pw, ph) }
    /** kind of the effect, amount, colour */
    val fx = list("fx", 3, NOFX); val rich = filmed || fx[0] > 0
    val changed get() = graded || rich || framed
    /** how far the lens is opened, 0..1 (f/1.4 is 1) */
    val melt = n("melt", 0f).coerceIn(0f, 1f)
    val layout = m["layout"] as? String ?: "pip"; val x = n("x", 1f).coerceIn(0f, 1f); val y = n("y", 0f).coerceIn(0f, 1f); val swapped = raw["swapped"] as? Boolean ?: false
    companion object { private val NOFRAME = FloatArray(8); private val CARD = floatArrayOf(.06f, .22f, .06f, .06f, .955f, .945f, .915f, 0f); private val NOFILM = FloatArray(16); private val NOFX = FloatArray(3); val PLAIN = floatArrayOf(1f, 1f, 1f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f) }
}
