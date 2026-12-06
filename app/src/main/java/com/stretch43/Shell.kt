package com.stretch43

import android.os.IBinder
import android.view.InputEvent
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.Method

object Shell {
    fun sh(cmd: String): String = try {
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
}

object Injector {
    private var im: Any? = null
    private var inject: Method? = null
    private var setDisplay: Method? = null

    // null = всё готово, иначе текст ошибки
    fun init(): String? = try {
        HiddenApiBypass.addHiddenApiExemptions("L")
        val binder = ShizukuBinderWrapper(SystemServiceHelper.getSystemService("input"))
        val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
        im = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        inject = Class.forName("android.hardware.input.IInputManager").getMethod(
            "injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType
        )
        setDisplay = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        null
    } catch (e: Throwable) {
        "Ошибка ввода: " + (e.cause?.message ?: e.message)
    }

    fun send(ev: InputEvent, displayId: Int) {
        try {
            setDisplay!!.invoke(ev, displayId)
            inject!!.invoke(im, ev, 0)
        } catch (_: Throwable) {
        }
    }
}
