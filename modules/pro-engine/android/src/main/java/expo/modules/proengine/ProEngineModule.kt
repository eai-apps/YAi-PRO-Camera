package expo.modules.proengine

import android.os.StatFs
import expo.modules.interfaces.permissions.Permissions
import expo.modules.kotlin.Promise
import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.functions.Queues
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

class ProEngineModule : Module() {
    private val context get() = appContext.reactContext?.applicationContext ?: error("Приложение ещё не готово")
    private fun stage() = (ProCameraView.current ?: error("Камера ещё не готова")).stage()
    private fun Promise.give(value: Any?, words: String) { if (value != null) resolve(value) else reject(CodedException("PRO", words.ifEmpty { "Остановлено" }, null)) }
    private val keys by lazy { Keys { sendEvent("onKey", mapOf("key" to it)) } }

    override fun definition() = ModuleDefinition {
        Name("ProEngine")
        Events("onKey", "onJoin", "onUpdate")

        View(ProCameraView::class) {
            Events("onStage")
            Prop("setup") { v: ProCameraView, m: Map<String, Any?> -> v.setup(Setup(m)) }
            Prop("hand") { v: ProCameraView, m: Map<String, Any?> -> v.hand(Hand(m)) }
            Prop("look") { v: ProCameraView, m: Map<String, Any?> -> v.look(Look(m)) }
            Prop("sound") { v: ProCameraView, m: Map<String, Any?> -> v.hears(Stage.Hears(m["on"] as? Boolean ?: false, m["clean"] as? Boolean ?: false, (m["gain"] as? Number)?.toFloat() ?: 1f, m["device"] as? String ?: "")) }
            Prop("zoom") { v: ProCameraView, z: Double -> v.zoom(z.toFloat()) }
            Prop("tilt") { v: ProCameraView, on: Boolean -> v.tilt = on }
            // Last: by now every wish above has reached the view.
            Prop("active") { v: ProCameraView, on: Boolean -> v.post { v.active = on } }
        }
        OnActivityEntersBackground {
            ProCameraView.last?.get()?.away = true
            Update.left(context, { Join.busy }, { sendEvent("onUpdate", mapOf("error" to it)) })
        }
        OnActivityEntersForeground { Update.back(); ProCameraView.last?.get()?.away = false }

        AsyncFunction("ask") { what: List<String>, promise: Promise -> Permissions.askForPermissionsWithPermissionsManager(appContext.permissions, promise, *what.map { "android.permission.$it" }.toTypedArray()) }
        Function("granted") { what: String -> context.checkSelfPermission("android.permission.$what") == android.content.pm.PackageManager.PERMISSION_GRANTED }
        AsyncFunction("report") { Lens.report(context) + mapOf("skills" to listOf("series", "trace", "over", "pano", "together", "cuts", "frames")) }
        AsyncFunction("microphones") { Ear.devices(context).map { Ear.title(it) }.distinct() }
        Function("focus") { x: Double, y: Double, hold: Boolean -> stage().touch(x.toFloat(), y.toFloat(), hold) ; Unit }
        Function("focusFree") { stage().focusFree(); Unit }
        AsyncFunction("photo") { flash: String, keep: Boolean, promise: Promise -> stage().photo(flash, keep) { uris, words -> promise.give(uris, words) }; Unit }
        Function("traceStop") { stage().traceStop(); Unit }
        /** Where the phone is; nothing at all takes the place out of new photos. */
        Function("place") { lat: Double?, lon: Double?, alt: Double? -> Place.now = if (lat == null || lon == null) null else android.location.Location("app").apply { latitude = lat; longitude = lon; alt?.let { altitude = it }; time = System.currentTimeMillis() }; Unit }
        AsyncFunction("record") { stage().record(); Unit }
        AsyncFunction("pause") { stage().pause(); Unit }
        AsyncFunction("resume") { stage().resume(); Unit }
        AsyncFunction("stop") { stage().stop() }

        AsyncFunction("list") { limit: Int -> Gallery.list(context, limit) }
        AsyncFunction("thumb") { uri: String, side: Int -> Gallery.thumb(context, uri, side) }
        AsyncFunction("remove") { uris: List<String> -> Gallery.delete(context, uris) }
        AsyncFunction("view") { uri: String -> Gallery.view(context, uri) }
        AsyncFunction("share") { uris: List<String> -> Gallery.share(context, uris) }
        AsyncFunction("join") { pieces: List<Map<String, Any?>>, style: Map<String, Any?>, promise: Promise ->
            Join.start(context, pieces.map { Join.Piece(it["uri"] as String, (it["from"] as? Number)?.toLong() ?: 0, (it["to"] as? Number)?.toLong() ?: 0, it["mute"] == true) }, Join.Style(style["music"] as? String ?: "", (style["loud"] as? Number)?.toFloat() ?: 1f, (style["own"] as? Number)?.toFloat() ?: 1f, style["cut"] as? String ?: ""), { sendEvent("onJoin", mapOf("progress" to it)) }) { uri, words -> promise.give(uri, words) }; Unit }
        Function("joinStop") { Join.cancel(); Unit }
        Function("freeBytes") { StatFs(context.getExternalFilesDir(null)!!.path).availableBytes.toDouble() }
        AsyncFunction("keys") { on: Boolean -> keys.listen(on, appContext.currentActivity) }.runOnQueue(Queues.MAIN)
        Function("versionCode") { Update.code(context).toDouble() }
        AsyncFunction("updateGet") { url: String, sum: String, promise: Promise ->
            Update.get(context, url, sum, { sendEvent("onUpdate", mapOf("progress" to it)) }) { words -> promise.give(if (words.isEmpty()) true else null, words) }; Unit }
        AsyncFunction("updateInstall") { Update.install(context) { sendEvent("onUpdate", mapOf("error" to it)) } }
        AsyncFunction("load") { file: String -> val f = java.io.File(context.filesDir, "$file.json"); if (f.isFile) f.readText() else "" }
        AsyncFunction("save") { file: String, text: String -> require(file.matches(Regex("[a-z]+"))); val t = java.io.File(context.filesDir, "$file.tmp"); t.writeText(text); t.renameTo(java.io.File(context.filesDir, "$file.json")) }
    }
}
