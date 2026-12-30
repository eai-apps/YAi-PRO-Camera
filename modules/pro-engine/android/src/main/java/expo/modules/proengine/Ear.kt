package expo.modules.proengine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import kotlin.math.abs
import kotlin.math.log10

/** The microphone: feeds the level meter all the time and the tape while filming. */
@SuppressLint("MissingPermission")
internal class Ear(private val context: Context, clean: Boolean, private val preferred: String) {
    @Volatile var tape: Tape? = null
    @Volatile var gain = 1f
    /** Loudest moment since the last look, dB below the ceiling; left and right. */
    private val peaks = floatArrayOf(0f, 0f)
    @Volatile private var going = true
    private val rate = 48000
    private val source = if (clean && (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true") MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.CAMCORDER
    private val mic: AudioRecord; private val channels: Int; private val thread: Thread
    val name: String get() = mic.routedDevice?.let { title(it) } ?: ""

    init {
        var made: AudioRecord? = null; var n = 2
        for ((mask, count) in listOf(AudioFormat.CHANNEL_IN_STEREO to 2, AudioFormat.CHANNEL_IN_MONO to 1)) {
            val room = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT); if (room <= 0) continue
            val r = runCatching { AudioRecord(source, rate, mask, AudioFormat.ENCODING_PCM_16BIT, room * 6) }.getOrNull() ?: continue
            if (r.state == AudioRecord.STATE_INITIALIZED) { made = r; n = count; break } else r.release()
        }
        mic = made ?: error("Микрофон занят другой программой"); channels = n
        if (preferred.isNotEmpty()) devices(context).firstOrNull { title(it) == preferred }?.let { mic.preferredDevice = it }
        mic.startRecording(); check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { mic.release(); "Микрофон не включился" }
        thread = Thread(::listen, "pro-ear").also { it.start() }
    }
    private fun listen() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunk = ShortArray(1024 * channels); val clock = AudioTimestamp(); var read = 0L
        try {
            while (going) {
                val n = mic.read(chunk, 0, chunk.size); if (n <= 0) { if (n < 0) break; continue }
                val length = n / channels
                val at = if (mic.getTimestamp(clock, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) clock.nanoTime - (clock.framePosition - read) * 1_000_000_000 / rate else System.nanoTime() - length * 1_000_000_000L / rate
                read += length
                val g = gain; var left = 0; var right = 0
                for (i in 0 until n) {
                    if (g != 1f) chunk[i] = (chunk[i] * g).toInt().coerceIn(-32768, 32767).toShort()
                    val v = abs(chunk[i].toInt()); if (channels == 2 && i and 1 == 1) { if (v > right) right = v } else if (v > left) left = v
                }
                if (channels == 1) right = left
                synchronized(peaks) { peaks[0] = maxOf(peaks[0], left / 32768f); peaks[1] = maxOf(peaks[1], right / 32768f) }
                tape?.hear(chunk, n, channels, rate, at)
            }
        } catch (e: Exception) { Log.w("ProEngine", "ear", e) }
    }
    fun level(): List<Double> = synchronized(peaks) { peaks.map { if (it <= 0f) -60.0 else (20 * log10(it)).toDouble().coerceAtLeast(-60.0) }.also { peaks.fill(0f) } }
    /** After this call the tape gets nothing more. */
    fun leave() { going = false; if (Thread.currentThread() !== thread) thread.join(1500); runCatching { mic.stop() }; mic.release() }

    companion object {
        fun devices(context: Context): List<AudioDeviceInfo> = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type in listOf(AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO) }
        fun title(d: AudioDeviceInfo) = when (d.type) { AudioDeviceInfo.TYPE_BUILTIN_MIC -> "phone"; AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"; AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bluetooth"; else -> "usb:${d.productName}" }
    }
}
