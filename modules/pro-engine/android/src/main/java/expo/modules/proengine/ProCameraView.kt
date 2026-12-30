package expo.modules.proengine

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.TextureView
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.viewevent.EventDispatcher
import expo.modules.kotlin.views.ExpoView
import kotlin.math.abs
import kotlin.math.atan2

/** The viewfinder. The camera lives exactly as long as this view is on the screen and [active]. */
@SuppressLint("ViewConstructor")
class ProCameraView(context: Context, appContext: AppContext) : ExpoView(context, appContext), TextureView.SurfaceTextureListener, SensorEventListener {
    val onStage by EventDispatcher()
    private val glass = TextureView(context).also { it.surfaceTextureListener = this; it.isOpaque = true; addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
    private var stage: Stage? = null
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var setup: Setup? = null; private var hand: Hand? = null; private var look: Look? = null; private var hears: Stage.Hears? = null; private var zoom = 1f
    private var hold = 0; private var lastTilt = 0L
    var tilt = false
    /** What the screen asks for, and whether the person has left the app: the camera needs both answers. */
    var active = false; set(v) { field = v; decide() }
    var away = false; set(v) { field = v; decide() }
    private fun decide() { if (active && !away) open() else shut() }

    internal fun setup(v: Setup) { setup = v; stage?.set(v) }
    internal fun hand(v: Hand) { hand = v; stage?.set(v) }
    internal fun look(v: Look) { look = v; stage?.set(v) }
    internal fun hears(v: Stage.Hears) { hears = v; stage?.hear(v) }
    fun zoom(v: Float) { zoom = v; stage?.zoomTo(v) }
    internal fun stage() = stage ?: error("Камера ещё не готова")

    private fun open() {
        val surface = glass.surfaceTexture ?: return; if (!active || away || stage != null || glass.width == 0) return
        turned()
        stage = Stage(context.applicationContext, surface) { m -> post { onStage(m) } }.also { s ->
            s.screenHold = screen(); s.phoneHold = hold; look?.let(s::set); hand?.let(s::set); s.zoomTo(zoom); setup?.let(s::set); hears?.let(s::hear) }
        current = this
    }
    private fun shut() { stage?.close(); stage = null; if (current === this) current = null }
    private fun screen() = (360 - (display?.rotation ?: 0) * 90) % 360
    private fun turned() { stage?.screenHold = screen() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); last = java.lang.ref.WeakReference(this)
        // A phone keeps the buttons in their places and turns only the icons; a tablet turns as a whole.
        if (resources.configuration.smallestScreenWidthDp < 600) appContext.currentActivity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        (sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))?.let { sensors.registerListener(this, it, 60_000) }
    }
    override fun onDetachedFromWindow() { sensors.unregisterListener(this); shut(); super.onDetachedFromWindow() }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { glass.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY)); glass.layout(0, 0, r - l, b - t); turned() }
    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = open()
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = turned()
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { shut(); return true }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = e.values; val flat = abs(z) > 8.4f; val angle = (Math.toDegrees(atan2(-x, y).toDouble()) + 360) % 360
        if (!flat) {
            // The turn changes only when the phone is clearly past the middle.
            val far = abs((angle - hold + 540) % 360 - 180); if (far > 55) { hold = (Math.round(angle / 90).toInt() * 90) % 360; stage?.phoneHold = hold; onStage(mapOf("kind" to "hold", "hold" to hold)) }
        }
        if (tilt && e.timestamp - lastTilt > 60_000_000) { lastTilt = e.timestamp; onStage(mapOf("kind" to "tilt", "roll" to ((angle - hold + 540) % 360 - 180), "flat" to flat, "x" to x.toDouble(), "y" to y.toDouble())) }
    }
    companion object { @Volatile internal var current: ProCameraView? = null; internal var last: java.lang.ref.WeakReference<ProCameraView>? = null }
}
