package com.stretch43

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var etW: EditText
    private lateinit var etH: EditText
    private lateinit var autoRevert: CheckBox

    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val deadListener = Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }
    private val permListener =
        Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addBinderDeadListener(deadListener)
        Shizuku.addRequestPermissionResultListener(permListener)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(deadListener)
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun buildUi() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val bg = Color.parseColor("#121212")

        fun tv(size: Float, color: Int = Color.WHITE) = TextView(this).apply {
            textSize = size
            setTextColor(color)
            setPadding(0, pad / 2, 0, pad / 2)
        }

        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }

        fun field(hintText: String) = EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_NUMBER
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(bg)
        }

        status = tv(18f)
        info = tv(14f, Color.LTGRAY)
        autoRevert = CheckBox(this).apply {
            text = "Авто-возврат через 15 с без подтверждения"
            setTextColor(Color.WHITE)
            isChecked = true
        }
        etW = field("ширина")
        etH = field("высота")

        root.addView(tv(24f).apply { text = "Растяжка экрана 4:3" })
        root.addView(status)
        root.addView(button("Дать разрешение Shizuku") { requestPerm() })
        root.addView(info)
        root.addView(button("Растянуть до 4:3") { stretch43() })
        root.addView(button("Вернуть как было") { reset() })
        root.addView(autoRevert)
        root.addView(tv(16f).apply { text = "Свой размер в пикселях (в том же порядке, что в Physical size)" })
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(etW)
            addView(etH)
        })
        root.addView(button("Применить свой размер") {
            val w = etW.text.toString().toIntOrNull()
            val h = etH.text.toString().toIntOrNull()
            if (w == null || h == null || w < 320 || h < 320) {
                toast("Введи ширину и высоту (не меньше 320)")
            } else {
                setSize(w, h)
            }
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        })
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------- Shizuku ----------

    private fun ready(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    private fun requestPerm() {
        if (!Shizuku.pingBinder()) {
            toast("Shizuku не запущен")
            return
        }
        if (ready()) {
            toast("Разрешение уже есть")
            return
        }
        Shizuku.requestPermission(100)
    }

    // Пустой ответ = успех, всё остальное = текст ошибки или вывод команды
    private fun sh(cmd: String): String = try {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        p.waitFor()
        (out + err).trim()
    } catch (e: Throwable) {
        "Ошибка: " + (e.cause?.message ?: e.message)
    }

    private fun refresh() {
        val alive = try { Shizuku.pingBinder() } catch (e: Throwable) { false }
        status.text = when {
            !alive -> "Shizuku не запущен. Запусти его через беспроводную отладку"
            !ready() -> "Shizuku работает, нужно разрешение"
            else -> "Shizuku готов"
        }
        if (alive && ready()) {
            thread {
                val o = sh("wm size")
                runOnUiThread { info.text = o }
            }
        } else {
            info.text = ""
        }
    }

    // ---------- Логика ----------

    private fun stretch43() {
        if (!ready()) {
            toast("Сначала запусти Shizuku и дай разрешение")
            return
        }
        thread {
            val m = Regex("Physical size: (\\d+)x(\\d+)").find(sh("wm size"))
            if (m == null) {
                runOnUiThread { toast("Не смог прочитать размер экрана") }
                return@thread
            }
            val w = m.groupValues[1].toInt()
            val h = m.groupValues[2].toInt()
            val s = minOf(w, h)
            val l = maxOf(w, h)
            val nl = s * 4 / 3 / 2 * 2
            if (nl >= l) {
                runOnUiThread { toast("Экран уже 4:3 или ближе к квадрату, растягивать нечего") }
                return@thread
            }
            val nw = if (w < h) s else nl
            val nh = if (w < h) nl else s
            runOnUiThread { setSize(nw, nh) }
        }
    }

    private fun setSize(w: Int, h: Int) {
        if (!ready()) {
            toast("Сначала запусти Shizuku и дай разрешение")
            return
        }
        thread {
            val r = sh("wm size ${w}x$h")
            runOnUiThread {
                refresh()
                if (r.isEmpty()) {
                    toast("Готово: ${w}x$h")
                    if (autoRevert.isChecked) confirmOrRevert()
                } else {
                    toast(r)
                }
            }
        }
    }

    private fun reset() {
        if (!ready()) return
        thread {
            sh("wm size reset")
            runOnUiThread { refresh() }
        }
    }

    private fun confirmOrRevert() {
        var left = 15
        val handler = Handler(Looper.getMainLooper())
        val dlg = AlertDialog.Builder(this)
            .setTitle("Оставить разрешение?")
            .setMessage("Возврат через $left с")
            .setCancelable(false)
            .setPositiveButton("Оставить", null)
            .setNegativeButton("Вернуть") { _, _ -> reset() }
            .create()
        val tick = object : Runnable {
            override fun run() {
                left--
                if (left <= 0) {
                    dlg.dismiss()
                    reset()
                } else {
                    dlg.setMessage("Возврат через $left с")
                    handler.postDelayed(this, 1000)
                }
            }
        }
        dlg.setOnDismissListener { handler.removeCallbacks(tick) }
        dlg.show()
        handler.postDelayed(tick, 1000)
    }
}
