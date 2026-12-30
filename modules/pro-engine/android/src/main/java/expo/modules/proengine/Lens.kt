package expo.modules.proengine

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as M
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Size
import kotlin.math.abs
import kotlin.math.hypot

/** One glass of the phone as an app may open it: a camera of its own, or a physical one inside a camera of several lenses. */
internal class Lens(val id: String, val physical: String?, val traits: C, val hidden: Boolean) {
    val key = if (physical == null) id else "$id/$physical"
    val front = traits.get(C.LENS_FACING) == C.LENS_FACING_FRONT
    val abilities: IntArray = traits.get(C.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
    val sensorTurn = traits.get(C.SENSOR_ORIENTATION) ?: 90
    val map = traits.get(C.SCALER_STREAM_CONFIGURATION_MAP)
    val iso = traits.get(C.SENSOR_INFO_SENSITIVITY_RANGE)
    val time = traits.get(C.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val near = traits.get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    val manual = M.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in abilities && iso != null && time != null
    val tone = M.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in abilities
    val raw = M.REQUEST_AVAILABLE_CAPABILITIES_RAW in abilities && !map?.getOutputSizes(ImageFormat.RAW_SENSOR).isNullOrEmpty()
    val focal = traits.get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
    /** The same view on a 35 mm camera. */
    val focal35 = traits.get(C.SENSOR_INFO_PHYSICAL_SIZE)?.let { focal * 43.27f / hypot(it.width, it.height) } ?: 0f
    val zoomRange: Pair<Float, Float>
        get() {
            if (Build.VERSION.SDK_INT >= 30) traits.get(C.CONTROL_ZOOM_RATIO_RANGE)?.let { return it.lower to it.upper }
            return 1f to (traits.get(C.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
        }
    fun textures(): List<Size> = map?.getOutputSizes(SurfaceTexture::class.java)?.toList() ?: emptyList()
    /** The fastest steady rate of a size through the ordinary road. */
    fun rate(size: Size): Int { val ns = map?.getOutputMinFrameDuration(SurfaceTexture::class.java, size) ?: 0L; return if (ns <= 0) 30 else Math.round(1e9 / ns).toInt() }
    fun ranges() = traits.get(C.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()
    fun fast(): Map<Size, List<Int>> = if (M.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO !in abilities || physical != null) emptyMap()
        else map?.highSpeedVideoSizes?.associateWith { s -> map.getHighSpeedVideoFpsRangesFor(s).filter { it.lower == it.upper }.map { it.upper }.distinct().sorted() } ?: emptyMap()

    companion object {
        /** Everything the phone gives away, including lenses the maker forgot to announce: some phones open them all the same. */
        fun all(context: Context): List<Lens> {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val open = manager.cameraIdList.toList(); val found = mutableListOf<Lens>()
            fun fits(t: C) = M.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE in (t.get(C.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())
            for (id in open) runCatching { val t = manager.getCameraCharacteristics(id); if (fits(t)) found.add(Lens(id, null, t, false)) }
            for (own in found.toList()) if (M.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in own.abilities)
                for (p in own.traits.physicalCameraIds) if (p !in open) runCatching { val t = manager.getCameraCharacteristics(p); if (fits(t)) found.add(Lens(own.id, p, t, false)) }
            val known = found.map { it.physical ?: it.id }.toSet()
            for (i in (0..9) + (20..22) + (60..62)) { val id = "$i"; if (id !in known && id !in open) runCatching {
                val t = manager.getCameraCharacteristics(id); if (!fits(t)) return@runCatching
                val lens = Lens(id, null, t, true)
                if (lens.textures().isNotEmpty() && found.none { it.front == lens.front && abs(it.focal35 - lens.focal35) < 1.5f }) found.add(lens)
            } }
            return found
        }
        fun main(list: List<Lens>, front: Boolean) = list.firstOrNull { it.front == front && !it.hidden && it.physical == null }

        fun encodes(mime: String, w: Int, h: Int, fps: Int) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { i ->
            i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } && runCatching { i.getCapabilitiesForType(mime).videoCapabilities!!.areSizeAndRateSupported(w, h, fps.toDouble()) }.getOrDefault(false) }

        private val sizes = listOf(3840 to 2160, 2560 to 1440, 1920 to 1080, 1280 to 720)
        fun report(context: Context): Map<String, Any> {
            val list = all(context); val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val pairs = if (Build.VERSION.SDK_INT >= 30) manager.concurrentCameraIds.map { it.toList() } else emptyList()
            return mapOf("phone" to "${Build.MANUFACTURER} ${Build.MODEL}", "system" to "Android ${Build.VERSION.RELEASE}", "pairs" to pairs, "pairsKnown" to (Build.VERSION.SDK_INT >= 30),
                "lenses" to list.map { l -> describe(l, main(list, l.front)) })
        }
        private fun describe(l: Lens, main: Lens?): Map<String, Any> {
            val sizesHere = l.textures(); val fast = l.fast()
            val videos = sizes.flatMap { (w, h) ->
                val s = Size(w, h); if (s !in sizesHere) return@flatMap emptyList()
                listOf(24, 25, 30, 50, 60).filter { f -> f <= l.rate(s) + 1 && l.ranges().any { it.upper == f || f < 30 && it.contains(f) } }.mapNotNull { f ->
                    val codecs = listOf("h264" to MediaFormat.MIMETYPE_VIDEO_AVC, "hevc" to MediaFormat.MIMETYPE_VIDEO_HEVC).filter { encodes(it.second, w, h, f) }.map { it.first }
                    if (codecs.isEmpty()) null else mapOf("w" to w, "h" to h, "fps" to f, "codecs" to codecs) }
            }
            val slow = fast.entries.filter { (s, _) -> sizes.any { it.first == s.width && it.second == s.height } }.flatMap { (s, rates) -> rates.filter { it >= 100 }.map { mapOf("w" to s.width, "h" to s.height, "fps" to it) } }
            val jpeg = (l.map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: emptyList()).maxByOrNull { it.width.toLong() * it.height } ?: Size(0, 0)
            val ten = Build.VERSION.SDK_INT >= 33 && M.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT in l.abilities
            val steady = l.traits.get(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.any { it != 0 } == true
            val optical = l.traits.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.any { it != 0 } == true
            val step = l.traits.get(C.CONTROL_AE_COMPENSATION_STEP)?.toDouble() ?: 0.0; val ev = l.traits.get(C.CONTROL_AE_COMPENSATION_RANGE)
            val (zoomMin, zoomMax) = l.zoomRange
            return mapOf("key" to l.key, "front" to l.front, "hidden" to l.hidden, "inner" to (l.physical != null), "ratio" to if (main != null && main.focal35 > 0) (l.focal35 / main.focal35).toDouble() else 1.0,
                "focal35" to l.focal35.toDouble(), "aperture" to (l.traits.get(C.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull() ?: 0f).toDouble(),
                "level" to when (l.traits.get(C.INFO_SUPPORTED_HARDWARE_LEVEL)) { M.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"; M.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"; M.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "level3"; else -> "limited" },
                "manual" to l.manual, "minIso" to (l.iso?.lower ?: 0), "maxIso" to (l.iso?.upper ?: 0), "minNs" to (l.time?.lower ?: 0L).toDouble(), "maxNs" to (l.time?.upper ?: 0L).toDouble(),
                "near" to l.near.toDouble(), "kelvin" to l.tone, "flat" to l.tone, "raw" to l.raw, "ten" to ten, "steady" to steady, "optical" to optical, "torch" to (l.traits.get(C.FLASH_INFO_AVAILABLE) == true),
                "minEv" to (ev?.lower ?: 0) * step, "maxEv" to (ev?.upper ?: 0) * step, "minZoom" to zoomMin.toDouble(), "maxZoom" to zoomMax.toDouble(),
                "photoW" to jpeg.width, "photoH" to jpeg.height, "videos" to videos, "slow" to slow)
        }
    }
}
