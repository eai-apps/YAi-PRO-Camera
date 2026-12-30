package expo.modules.proengine

import android.app.Activity
import android.view.KeyEvent
import android.view.Window

/** Volume keys, the camera key and the buttons of headsets and remotes press the shutter. Main thread only. */
internal class Keys(private val send: (String) -> Unit) {
    private class Catcher(val inner: Window.Callback, val take: (KeyEvent) -> Boolean) : Window.Callback by inner { override fun dispatchKeyEvent(event: KeyEvent) = take(event) || inner.dispatchKeyEvent(event) }
    private var window: Window? = null; private var catcher: Catcher? = null; private var on = false; private var last = 0L
    private fun take(e: KeyEvent): Boolean {
        if (!on || e.keyCode !in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) return false
        val now = android.os.SystemClock.elapsedRealtime(); if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && now - last > 250) { last = now; send("shutter") }
        return true
    }
    fun listen(wanted: Boolean, activity: Activity?) {
        on = wanted; val current = activity?.window ?: return; if (current === window) return
        catcher?.let { if (window?.callback === it) window?.callback = it.inner }
        window = current; catcher = Catcher(current.callback, ::take).also { current.callback = it }
    }
}
