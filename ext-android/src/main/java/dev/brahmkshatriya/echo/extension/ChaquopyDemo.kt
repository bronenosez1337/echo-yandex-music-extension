package dev.brahmkshatriya.echo.extension

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

object ChaquopyDemo {
    fun run(context: Context): String {
        val python = ChaquopyRuntime.getPython(context)
        return runPythonDemo { module, function, argument ->
            python.getModule(module).callAttr(function, argument).toString()
        }
    }
}

internal object ChaquopyRuntime {
    @Synchronized
    fun getPython(context: Context): Python {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context))
        }
        return Python.getInstance()
    }
}
