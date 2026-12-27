package edu.fjjxu.hub

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/** 参考 GKD「Keep alive with overlay」：1×1 透明悬浮窗，降低系统对后台的限制。 */
object KeepAliveOverlay {
    private const val PREF = "hub_keepalive"
    private const val KEY_OVERLAY = "overlay"
    @Volatile private var attached: View? = null

    fun enabled(c: Context): Boolean = c.getSharedPreferences(PREF, 0).getBoolean(KEY_OVERLAY, false)
    fun setEnabled(c: Context, on: Boolean) {
        c.getSharedPreferences(PREF, 0).edit().putBoolean(KEY_OVERLAY, on).apply()
        if (on) ensure(c) else detach(c)
    }
    fun ensure(c: Context) {
        val ctx = c.applicationContext
        if (!enabled(ctx) || !Settings.canDrawOverlays(ctx)) { detach(ctx); return }
        attach(ctx)
    }
    private fun attach(c: Context) {
        if (attached != null) return
        runCatching {
            val wm = c.getSystemService(WindowManager::class.java)
            val v = View(c)
            val lp = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0; y = 0; alpha = 0f
            }
            wm.addView(v, lp)
            attached = v
        }
    }
    private fun detach(c: Context) {
        val v = attached ?: return
        attached = null
        runCatching { c.applicationContext.getSystemService(WindowManager::class.java)?.removeView(v) }
    }
}
