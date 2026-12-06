package com.stretch43

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class DisplayActivity : Activity(), SurfaceHolder.Callback {

    private val pkg = "com.mojang.minecraftpe"
    private val scale = 1.0f // 0.75f или 0.5f, если будут лаги

    private lateinit var msg: TextView
    private var vd: VirtualDisplay? = null
    private var displayId = -1
    private var vw = 0
    private var vh = 0
    private var started = false
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        surfaceView.setOnTouchListener { v, ev ->
            forwardTouch(ev, v.width, v.height)
            true
        }

        msg = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            text = "Подготовка…"
        }

        val dp = resources.displayMetrics.density
        val menu = Button(this).apply {
            text = "⋮"
            alpha = 0.35f
            setOnClickListener { showMenu() }
        }

        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
            addView(msg, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
            addView(
                menu,
                FrameLayout.LayoutParams(
                    (56 * dp).toInt(), (56 * dp).toInt(), Gravity.TOP or Gravity.END
                )
            )
        })
        hideBars()
    }

    private fun hideBars() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onBackPressed() {
        showMenu()
    }

    override fun onDestroy() {
        vd?.release()
        vd = null
        io.shutdown()
        super.onDestroy()
    }

    // ---------- Surface ----------

    override fun surfaceCreated(holder: SurfaceHolder) {
        vd?.surface = holder.surface
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        if (!started && w > 0 && h > 0) {
            started = true
            startBridge(holder.surface, w, h)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        vd?.surface = null
    }

    private fun say(t: String?) = runOnUiThread {
        if (t == null) {
            msg.visibility = View.GONE
        } else {
            msg.text = t
            msg.visibility = View.VISIBLE
        }
    }

    // ---------- Виртуальный экран ----------

    private fun startBridge(surface: Surface, w: Int, h: Int) {
        val ready = try {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Throwable) {
            false
        }
        if (!ready) {
            say("Shizuku не запущен или нет разрешения. Вернись назад и проверь.")
            return
        }
        val err = Injector.init()
        if (err != null) {
            say(err)
            return
        }

        vh = (minOf(w, h) * scale).toInt() / 2 * 2
        vw = vh * 4 / 3 / 2 * 2
        try {
            val dm = getSystemService(DisplayManager::class.java)
            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            vd = dm.createVirtualDisplay("Stretch43", vw, vh, 400, surface, flags)
        } catch (e: Throwable) {
            say("Не удалось создать экран: ${e.message}")
            return
        }
        displayId = vd!!.display.displayId
        say("Запускаю Minecraft на экране $displayId (${vw}x$vh)…")

        thread {
            Shell.sh("settings put global force_resizable_activities 1")
            val r = Shell.sh(
                "am start --display $displayId -a android.intent.action.MAIN " +
                    "-c android.intent.category.LAUNCHER -p $pkg"
            )
            say(if (r.contains("Error", true) || r.startsWith("Ошибка")) r else null)
        }
    }

    // ---------- Ввод ----------

    private fun forwardTouch(ev: MotionEvent, viewW: Int, viewH: Int) {
        if (displayId < 0 || viewW == 0 || viewH == 0) return
        val n = ev.pointerCount
        val props = Array(n) { MotionEvent.PointerProperties() }
        val coords = Array(n) { MotionEvent.PointerCoords() }
        for (i in 0 until n) {
            ev.getPointerProperties(i, props[i])
            ev.getPointerCoords(i, coords[i])
            coords[i].x = coords[i].x / viewW * vw
            coords[i].y = coords[i].y / viewH * vh
        }
        val out = MotionEvent.obtain(
            ev.downTime, ev.eventTime, ev.action, n, props, coords,
            0, 0, 1f, 1f, -1, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        val id = displayId
        io.execute {
            Injector.send(out, id)
            out.recycle()
        }
    }

    private fun sendKey(code: Int) {
        val id = displayId
        if (id < 0) return
        val t = SystemClock.uptimeMillis()
        io.execute {
            Injector.send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0), id)
            Injector.send(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0), id)
        }
    }

    private fun showMenu() {
        AlertDialog.Builder(this)
            .setItems(
                arrayOf("Назад / Esc в игре", "Закрыть игру и выйти", "Выйти")
            ) { _, which ->
                when (which) {
                    0 -> sendKey(KeyEvent.KEYCODE_BACK)
                    1 -> thread {
                        Shell.sh("am force-stop $pkg")
                        runOnUiThread { finish() }
                    }
                    2 -> finish()
                }
            }
            .show()
    }
}
