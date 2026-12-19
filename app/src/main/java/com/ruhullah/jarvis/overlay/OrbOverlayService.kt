package com.ruhullah.jarvis.overlay

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.view.MotionEvent

/** User-enabled floating JARVIS launcher. */
class OrbOverlayService : Service() {
    private var manager: WindowManager? = null
    private var orb: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var downX = 0
    private var downY = 0
    private var startX = 0
    private var startY = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        manager = getSystemService(WINDOW_SERVICE) as WindowManager
        orb = TextView(this).apply {
            text = "➤"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xEE087DCE.toInt())
                setStroke(2, 0xFF8AD8FF.toInt())
            }
            contentDescription = "Open JARVIS assistant"
            elevation = 12f
            setOnTouchListener { view, event ->
                val layout = params ?: return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX.toInt()
                        downY = event.rawY.toInt()
                        startX = layout.x
                        startY = layout.y
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        layout.x = startX + downX - event.rawX.toInt()
                        layout.y = startY + event.rawY.toInt() - downY
                        manager?.updateViewLayout(view, layout)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val moved = kotlin.math.abs(event.rawX.toInt() - downX) > 12 ||
                            kotlin.math.abs(event.rawY.toInt() - downY) > 12
                        if (!moved) {
                            val launch = packageManager.getLaunchIntentForPackage(packageName)
                            launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            if (launch != null) startActivity(launch)
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        params = WindowManager.LayoutParams(
            60, 60,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; x = 12 }
        manager?.addView(orb, params)
    }

    override fun onDestroy() {
        orb?.let { try { manager?.removeView(it) } catch (_: Exception) {} }
        orb = null
        params = null
        super.onDestroy()
    }
}
