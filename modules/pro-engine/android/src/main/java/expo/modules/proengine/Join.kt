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
import java.io.File

/** Several films become one. Pieces of one kind are joined without losing quality, others are filmed over by the phone's own encoder. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object Join {
    class Piece(val uri: String, val from: Long, val to: Long, val mute: Boolean)
    private val main = Handler(Looper.getMainLooper()); private var running: Transformer? = null; private var stopped: (() -> Unit)? = null
    val busy get() = running != null
    fun start(context: Context, pieces: List<Piece>, progress: (Int) -> Unit, give: (String?, String) -> Unit) = main.post {
        if (running != null) { give(null, "Склейка уже идёт"); return@post }
        val temp = File(context.cacheDir, "join.mp4"); temp.delete(); var over = false
        fun end(uri: String?, words: String) { if (over) return; over = true; running = null; stopped = null; give(uri, words) }
        try {
            require(pieces.isNotEmpty()) { "Выбери хотя бы одно видео" }
            val items = pieces.map { p ->
                val item = MediaItem.Builder().setUri(Uri.parse(p.uri)); if (p.from > 0 || p.to > 0) item.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(p.from).apply { if (p.to > 0) setEndPositionMs(p.to) }.build())
                EditedMediaItem.Builder(item.build()).setRemoveAudio(p.mute).build()
            }
            val row = EditedMediaItemSequence.withAudioAndVideoFrom(items)
            val composition = Composition.Builder(row).setTransmuxVideo(false).build()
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
