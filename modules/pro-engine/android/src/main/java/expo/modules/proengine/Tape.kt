package expo.modules.proengine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * One recording: picture from the GPU, sound from [Ear], both on one clock (System.nanoTime).
 * A pause only stops the clock, so the film goes on in the same file. A file never grows past 3.6 GB: the next one starts by itself.
 */
internal class Tape(private val context: Context, val width: Int, val height: Int, private val turn: Int, private val fps: Int, private val hevc: Boolean, mbps: Double, private val slow: Double, private val lapseNs: Long, sound: Boolean, private val broken: (String) -> Unit) {
    private val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
    private val thread = HandlerThread("pro-tape").apply { start() }
    private val picture = MediaCodec.createEncoderByType(mime)
    val input: Surface
    private var voice: MediaCodec? = null
    private val lock = Any()

    // Clock
    private var zero = 0L; private var gap = 0L; private var pausedAt = 0L; private var resumedAt = 0L
    private var lastUs = -1L; private var frames = 0L; private var lastTaken = 0L
    @Volatile var closed = false; private set
    val paused get() = pausedAt != 0L

    // Files
    private class Piece(val picture: Boolean, val data: ByteBuffer, val info: MediaCodec.BufferInfo)
    private var muxer: MediaMuxer? = null; private var file: ParcelFileDescriptor? = null; private var uri: Uri? = null
    private var pictureFormat: MediaFormat? = null; private var voiceFormat: MediaFormat? = null
    private var pictureTrack = -1; private var voiceTrack = -1; private var base = 0L; private var bytes = 0L; private var total = 0L; private var written = 0L
    private val waiting = ArrayDeque<Piece>(); private val made = mutableListOf<String>()
    private val end = CountDownLatch(1); private var failed: Throwable? = null; private var deaf = !sound

    init {
        val rate = if (mbps > 0) mbps * 1e6 else {
            // Generous by default: 1080p30 = 20 Mbit/s, 4K30 = 60, half as much again for twice the frames, a third less for HEVC.
            val area = width.toDouble() * height / (1920 * 1080); 20e6 * Math.pow(area, .8) * Math.pow(max(1.0, fps / 30.0), .6) * (if (hevc) .7 else 1.0) }
        val caps = picture.codecInfo.getCapabilitiesForType(mime).videoCapabilities!!
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, caps.bitrateRange.clamp(rate.toInt()))
            setInteger(MediaFormat.KEY_FRAME_RATE, if (slow > 1 || lapseNs > 0) 30 else fps); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709); setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED); setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            // The phone must keep up with the camera even if the file plays slower.
            if (slow > 1) setInteger(MediaFormat.KEY_OPERATING_RATE, fps); setInteger(MediaFormat.KEY_PRIORITY, 0)
        }
        try {
            picture.setCallback(object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit
                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    try {
                        val data = codec.getOutputBuffer(index)
                        if (data != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) take(true, data, info)
                        codec.releaseOutputBuffer(index, false)
                    } catch (e: Throwable) { fail(e) }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) end.countDown()
                }
                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = synchronized(lock) { pictureFormat = format; begin() }
                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) { fail(e); end.countDown() }
            }, Handler(thread.looper))
            try { picture.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } catch (e: Exception) {
                // Some encoders refuse the colour or speed hints but film well without them.
                Log.w(TAG, "plain encoder", e); picture.reset(); for (k in listOf(MediaFormat.KEY_OPERATING_RATE, MediaFormat.KEY_PRIORITY, MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_RANGE, MediaFormat.KEY_COLOR_TRANSFER)) format.removeKey(k)
                picture.setCallback(null); throw IllegalStateException("Кодек телефона не принял ${width}×$height $fps к/с: ${e.message}")
            }
            input = picture.createInputSurface(); picture.start()
        } catch (e: Throwable) { runCatching { picture.release() }; thread.quitSafely(); throw e }
    }
    private fun fail(e: Throwable) { Log.w(TAG, "tape", e); val first = synchronized(lock) { (failed == null).also { if (it) failed = e } }; if (first && !closed) broken(e.message ?: "Запись прервана") }

    /** Time of a camera frame in the film, or null if this frame does not belong to it. */
    fun stamp(at: Long): Long? = synchronized(lock) {
        if (closed || paused || at < resumedAt) return null
        if (zero == 0L) zero = at
        val t = at - zero - gap; if (t < 0) return null
        if (lapseNs > 0) { if (frames > 0 && at - lastTaken < lapseNs) return null; lastTaken = at; return (frames++ * 1_000_000 / 30).also { lastUs = it } }
        frames++; max((t / 1000 * slow).toLong(), lastUs + 1).also { lastUs = it }
    }
    fun lengthMs(): Double = synchronized(lock) { max(0L, lastUs) / 1000.0 }
    fun sizeBytes(): Double = synchronized(lock) { total.toDouble() }
    fun pause() = synchronized(lock) { if (!paused && !closed) pausedAt = System.nanoTime() }
    fun resume() = synchronized(lock) { if (paused) { val now = System.nanoTime(); if (zero != 0L) gap += now - pausedAt; resumedAt = now; pausedAt = 0L
        runCatching { picture.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } } }

    // Sound: called only from the thread of [Ear].
    private var soundEnd = -1L; private val shown = MediaCodec.BufferInfo()
    private val speech = Any()
    fun hear(chunk: ShortArray, count: Int, channels: Int, rate: Int, at: Long): Unit = synchronized(speech) {
        if (deaf || closed) return
        try {
            val codec = voice ?: MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                it.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply { setInteger(MediaFormat.KEY_BIT_RATE, if (channels == 2) 256_000 else 160_000)
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start(); voice = it }
            val us = synchronized(lock) { if (zero == 0L || paused || at < max(zero, resumedAt)) -1L else (at - zero - gap) / 1000 }
            if (us >= 0) {
                // The sound flows without holes; only a real jump of the clock (a pause, a stall) moves it.
                val pts = if (soundEnd < 0 || abs(us - soundEnd) > 60_000) max(us, soundEnd) else soundEnd + (us - soundEnd) / 100
                val slot = codec.dequeueInputBuffer(10_000)
                if (slot >= 0) { val b = codec.getInputBuffer(slot)!!; b.clear(); b.order(ByteOrder.nativeOrder()).asShortBuffer().put(chunk, 0, count); codec.queueInputBuffer(slot, 0, count * 2, pts, 0) }
                soundEnd = pts + count / channels * 1_000_000L / rate
            }
            pull(codec, 0)
        } catch (e: Exception) { mute(e) }
    }
    private fun pull(codec: MediaCodec, wait: Long): Boolean {
        while (true) {
            val slot = codec.dequeueOutputBuffer(shown, wait)
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) synchronized(lock) { voiceFormat = codec.outputFormat; begin() }
            else if (slot < 0) return false
            else {
                val data = codec.getOutputBuffer(slot)
                if (data != null && shown.size > 0 && shown.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) take(false, data, shown)
                codec.releaseOutputBuffer(slot, false)
                if (shown.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            }
        }
    }
    /** A film without sound is better than no film. */
    private fun mute(e: Throwable?) { if (e != null) Log.w(TAG, "tape sound", e); synchronized(lock) { deaf = true; begin() } }

    private fun begin() {
        val p = pictureFormat ?: return; if (muxer != null || !deaf && voiceFormat == null) return
        open(p); while (waiting.isNotEmpty()) waiting.removeFirst().let { put(it.picture, it.data, it.info) }
    }
    private fun open(p: MediaFormat) {
        val to = Gallery.create(context, "mp4"); uri = to; val f = Gallery.open(context, to); file = f
        val m = MediaMuxer(f.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); muxer = m
        m.setOrientationHint(turn); pictureTrack = m.addTrack(p); voiceTrack = voiceFormat?.let { m.addTrack(it) } ?: -1; m.start(); bytes = 0; written = 0
    }
    private fun take(isPicture: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo) = synchronized(lock) {
        if (failed != null) return@synchronized
        if (muxer == null) {
            val copy = ByteBuffer.allocateDirect(info.size); data.position(info.offset); data.limit(info.offset + info.size); copy.put(data); copy.flip()
            waiting.add(Piece(isPicture, copy, MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }))
            // The microphone gives nothing: the picture must not wait for it forever.
            if (!deaf && waiting.size > 90 && voiceFormat == null) { deaf = true; begin() }
        } else put(isPicture, data, info)
    }
    private fun put(isPicture: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (isPicture && key && bytes > LIMIT) { shut(); base = info.presentationTimeUs; open(pictureFormat!!) }
        if (isPicture && written == 0L && !key) return
        val track = if (isPicture) pictureTrack else voiceTrack; val at = info.presentationTimeUs - base
        if (track < 0 || at < 0) return
        info.set(info.offset, info.size, at, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
        muxer!!.writeSampleData(track, data, info); bytes += info.size; total += info.size; if (isPicture) written++
    }
    private fun shut() {
        val m = muxer ?: return; val u = uri!!; muxer = null
        val good = written > 0 && runCatching { m.stop() }.onFailure { Log.w(TAG, "muxer", it) }.isSuccess
        runCatching { m.release() }; runCatching { file?.close() }
        if (good) { Gallery.done(context, u); made.add(u.toString()) } else Gallery.drop(context, u)
    }
    /** Ends the film; [last] is called when no more pictures may come, before the encoder is told so. Returns the finished files. */
    fun finish(silence: () -> Unit): List<String> {
        if (closed) return made
        closed = true; silence()
        runCatching { synchronized(speech) { voice?.let { v -> val slot = v.dequeueInputBuffer(200_000); if (slot >= 0) { v.queueInputBuffer(slot, 0, 0, max(0, soundEnd), MediaCodec.BUFFER_FLAG_END_OF_STREAM); var n = 0; while (!pull(v, 100_000) && n++ < 20) Unit } } } }
        runCatching { picture.signalEndOfInputStream() }; end.await(6, TimeUnit.SECONDS)
        synchronized(lock) { if (muxer == null && pictureFormat != null) { deaf = true; runCatching { begin() } }; shut() }
        runCatching { voice?.stop() }; voice?.release(); runCatching { picture.stop() }; picture.release(); input.release(); thread.quitSafely()
        if (made.isEmpty()) throw IllegalStateException(failed?.message ?: "Запись слишком короткая")
        return made
    }
    private companion object { const val TAG = "ProEngine"; const val LIMIT = 3_600_000_000L }
}
