package expo.modules.proengine

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A new version of the app: downloaded, checked by its sum, handed to the system installer. */
object Update {
    private var ready: File? = null
    private var listening = false
    private var away = false
    private val main = Handler(Looper.getMainLooper())
    private var later: Runnable? = null

    fun code(c: Context): Long = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode

    fun get(c: Context, url: String, sum: String, progress: (Double) -> Unit, done: (String) -> Unit) {
        Thread {
            val words = try {
                require(url.startsWith("https://")) { "Нужен адрес https" }
                val file = File(c.cacheDir, "update.apk")
                if (!file.isFile || sha(file) != sum) {
                    val net = URL(url).openConnection() as HttpURLConnection
                    net.connectTimeout = 15000; net.readTimeout = 30000
                    try {
                        val all = net.contentLengthLong; var got = 0L; var said = 0.0
                        net.inputStream.use { from -> file.outputStream().use { to ->
                            val piece = ByteArray(1 shl 16)
                            while (true) {
                                val n = from.read(piece); if (n < 0) break
                                to.write(piece, 0, n); got += n
                                val part = if (all > 0) got.toDouble() / all else 0.0
                                if (part - said >= 0.02) { said = part; progress(part) }
                            }
                        } }
                    } finally { net.disconnect() }
                }
                if (sha(file) != sum) { file.delete(); "Файл скачался с ошибкой" } else { ready = file; "" }
            } catch (e: Exception) { e.message ?: "Не удалось скачать" }
            done(words)
        }.start()
    }

    private fun sha(file: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from -> val piece = ByteArray(1 shl 16); while (true) { val n = from.read(piece); if (n < 0) break; d.update(piece, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** Android 12+ may replace an app without a window, once the app has installed itself before. */
    fun install(c: Context, failed: (String) -> Unit) {
        val file = ready ?: return failed("Файл ещё не скачан")
        try {
            listen(c, failed)
            val installer = c.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(c.packageName)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                s.openWrite("app", 0, file.length()).use { to -> file.inputStream().use { it.copyTo(to) }; s.fsync(to) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                s.commit(PendingIntent.getBroadcast(c, id, Intent("${c.packageName}.UPDATE").setPackage(c.packageName), flags).intentSender)
            }
        } catch (e: Exception) { failed(e.message ?: "Не удалось установить") }
    }

    private fun listen(c: Context, failed: (String) -> Unit) {
        if (listening) return
        val receiver = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(context: Context, got: Intent) {
                when (got.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    // Never a window over another app: it is asked again when the camera is open.
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> if (!away) got.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                    else -> failed(got.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Не удалось установить")
                }
            }
        }
        val filter = IntentFilter("${c.packageName}.UPDATE")
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED) else c.registerReceiver(receiver, filter)
        listening = true
    }

    /** Out of sight: a downloaded version goes in quietly, after a film being saved has had its time. */
    fun left(c: Context, busy: () -> Boolean, failed: (String) -> Unit) {
        away = true
        if (Build.VERSION.SDK_INT < 31 || ready == null || !c.packageManager.canRequestPackageInstalls()) return
        later = Runnable { if (away && !busy()) install(c, failed) }.also { main.postDelayed(it, 5000) }
    }
    fun back() { away = false; later?.let { main.removeCallbacks(it) }; later = null }
}
