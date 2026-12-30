package expo.modules.proengine

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Size
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The person's own gallery: files are written right there, nothing is copied and nothing is kept twice. */
internal object Gallery {
    private const val FOLDER = "DCIM/YAi Pro Camera"
    private val videos: Uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    private val photos: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private var last = ""; private var same = 0
    @Synchronized private fun name(kind: String): String {
        val now = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        same = if (now == last) same + 1 else 0; last = now
        return "PRO_$now${if (same > 0) "_$same" else ""}.$kind"
    }
    /** kind: mp4, jpg, dng. The file stays invisible for other apps until [done]. */
    fun create(context: Context, kind: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name(kind))
            put(MediaStore.MediaColumns.MIME_TYPE, when (kind) { "mp4" -> "video/mp4"; "dng" -> "image/x-adobe-dng"; else -> "image/jpeg" })
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER); put(MediaStore.MediaColumns.IS_PENDING, 1); put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis())
        }
        return context.contentResolver.insert(if (kind == "mp4") videos else photos, values) ?: error("Галерея не приняла файл")
    }
    fun open(context: Context, uri: Uri): ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "rw") ?: error("Не удалось открыть файл для записи")
    fun done(context: Context, uri: Uri) { context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) }
    fun drop(context: Context, uri: Uri) { runCatching { context.contentResolver.delete(uri, null, null) } }
    fun write(context: Context, kind: String, fill: (java.io.OutputStream) -> Unit): Uri {
        val uri = create(context, kind)
        try { (context.contentResolver.openOutputStream(uri, "w") ?: error("Не удалось записать файл")).use(fill); done(context, uri); return uri } catch (e: Throwable) { drop(context, uri); throw e }
    }
    fun list(context: Context, limit: Int): List<Map<String, Any>> {
        val all = mutableListOf<Map<String, Any>>()
        for ((where, kind) in listOf(videos to "video", photos to "photo")) {
            val columns = mutableListOf("_id", MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.MIME_TYPE)
            if (kind == "video") columns.add(MediaStore.MediaColumns.DURATION)
            context.contentResolver.query(where, columns.toTypedArray(), "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$FOLDER%"), "date_added DESC")?.use { c ->
                var n = 0
                while (c.moveToNext() && n++ < limit) {
                    val type = c.getString(6) ?: ""
                    all.add(mapOf("uri" to ContentUris.withAppendedId(where, c.getLong(0)).toString(), "name" to (c.getString(1) ?: ""), "kind" to if (type.contains("dng")) "raw" else kind,
                        "at" to c.getLong(2) * 1000.0, "bytes" to c.getLong(3).toDouble(), "width" to c.getInt(4), "height" to c.getInt(5), "ms" to if (kind == "video") c.getLong(7).toDouble() else 0.0))
                }
            }
        }
        return all.sortedByDescending { it["name"] as String }.take(limit)
    }
    /** A small picture of a file, kept in the cache. */
    fun thumb(context: Context, uri: String, side: Int): String {
        val from = own(uri); val file = File(File(context.cacheDir, "thumbs").apply { mkdirs() }, "${from.pathSegments.joinToString("-")}-$side.jpg")
        if (!file.isFile || file.length() == 0L) {
            val b = context.contentResolver.loadThumbnail(from, Size(side, side), null)
            val temp = File(file.path + ".tmp"); temp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }; temp.renameTo(file); b.recycle()
        }
        return Uri.fromFile(file).toString()
    }
    private fun own(uri: String): Uri { val u = Uri.parse(uri); require(u.scheme == "content" && u.authority == "media") { "Чужая ссылка" }; return u }
    fun delete(context: Context, uris: List<String>): Int = uris.count { runCatching { context.contentResolver.delete(own(it), null, null) > 0 }.getOrDefault(false) }
    private fun mime(context: Context, uri: Uri) = context.contentResolver.getType(uri) ?: "*/*"
    fun view(context: Context, uri: String) { val u = own(uri); context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime(context, u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
    fun share(context: Context, uris: List<String>) {
        val list = ArrayList(uris.map(::own)); require(list.isNotEmpty()) { "Нечем поделиться" }
        val kinds = list.map { mime(context, it) }.distinct()
        val intent = Intent(if (list.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = kinds.singleOrNull() ?: if (kinds.all { it.startsWith("image/") }) "image/*" else "*/*"
            if (list.size == 1) putExtra(Intent.EXTRA_STREAM, list[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, list)
            clipData = android.content.ClipData.newRawUri("", list[0]).apply { list.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
