package expo.modules.proengine

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import android.media.MediaMetadataRetriever
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Effects
import java.io.File

/** Several films become one. Pieces of one kind are joined without losing quality, others are filmed over by the phone's own encoder. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object Join {
    class Piece(val uri: String, val from: Long, val to: Long, val mute: Boolean)
    /** [music]: a file or one of the app's own tunes, [loud] its volume, [own] the volume of the films, [cut] the way one film becomes the next. */
    class Style(val music: String = "", val loud: Float = 1f, val own: Float = 1f, val cut: String = "")
    private fun louder(k: Float) = ChannelMixingAudioProcessor().apply { for (n in 1..2) putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(n, n).scaleBy(k)) }
    private class Shape(val w: Int, val h: Int, val ms: Long)
    private fun shape(context: Context, uri: String): Shape {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(context, Uri.parse(uri))
            fun n(key: Int): Long = m.extractMetadata(key)?.toLongOrNull() ?: 0L
            val w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(); val h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt(); val lying = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
            return Shape(if (lying) h else w, if (lying) w else h, n(MediaMetadataRetriever.METADATA_KEY_DURATION))
        } finally { m.release() }
    }
    private val main = Handler(Looper.getMainLooper()); private var running: Transformer? = null; private var stopped: (() -> Unit)? = null
    val busy get() = running != null
    fun start(context: Context, pieces: List<Piece>, style: Style, progress: (Int) -> Unit, give: (String?, String) -> Unit) = main.post {
        if (running != null) { give(null, "Склейка уже идёт"); return@post }
        val temp = File(context.cacheDir, "join.mp4"); temp.delete(); var over = false
        fun end(uri: String?, words: String) { if (over) return; over = true; running = null; stopped = null; give(uri, words) }
        try {
            require(pieces.isNotEmpty()) { "Выбери хотя бы одно видео" }
            val shapes = pieces.map { shape(context, it.uri) }; val box = shapes[0]; val mixed = shapes.any { it.w != box.w || it.h != box.h }
            val items = pieces.mapIndexed { n, p ->
                val item = MediaItem.Builder().setUri(Uri.parse(p.uri)); if (p.from > 0 || p.to > 0) item.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(p.from).apply { if (p.to > 0) setEndPositionMs(p.to) }.build())
                val video = mutableListOf<Effect>(); val sound = mutableListOf<AudioProcessor>()
                if (mixed) video.add(Presentation.createForWidthAndHeight(box.w / 2 * 2, box.h / 2 * 2, Presentation.LAYOUT_SCALE_TO_FIT))
                val ms = (if (p.to > 0) p.to else shapes[n].ms) - p.from; if (style.cut.isNotEmpty() && pieces.size > 1) video.add(Cut(Cut.kinds.indexOf(style.cut) + 1, n > 0, n < pieces.size - 1, ms * 1000))
                if (style.own != 1f) sound.add(louder(style.own))
                EditedMediaItem.Builder(item.build()).setRemoveAudio(p.mute || style.own <= 0f).setEffects(Effects(sound, video)).build()
            }
            val row = EditedMediaItemSequence.withAudioAndVideoFrom(items)
            val rows = mutableListOf(row)
            if (style.music.isNotEmpty()) { val tune = if (style.music.contains(':')) style.music else "asset:///music/${style.music}.m4a"
                rows.add(EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(EditedMediaItem.Builder(MediaItem.fromUri(tune)).setRemoveVideo(true).setEffects(Effects(listOf(louder(style.loud)), emptyList())).build()).setIsLooping(true).build()) }
            val composition = Composition.Builder(rows).setTransmuxVideo(false).build()
            val t = Transformer.Builder(context).addListener(object : Transformer.Listener {
                override fun onCompleted(c: Composition, r: ExportResult) { Thread { val made = runCatching { Gallery.write(context, "mp4") { out -> temp.inputStream().use { it.copyTo(out, 1 shl 20) } }.toString() }; temp.delete(); main.post { end(made.getOrNull(), made.exceptionOrNull()?.message ?: "") } }.start() }
                override fun onError(c: Composition, r: ExportResult, e: ExportException) { temp.delete(); end(null, "Склейка не удалась: ${e.errorCodeName}") }
            }).build()
            running = t; stopped = { t.cancel(); temp.delete(); end(null, "") }; t.start(composition, temp.path)
            val holder = ProgressHolder(); val look = object : Runnable { override fun run() { if (over) return; if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress); main.postDelayed(this, 300) } }; main.post(look)
        } catch (e: Throwable) { end(null, e.message ?: "Склейка не удалась") }
    }
    fun cancel() = main.post { stopped?.invoke() }
}
