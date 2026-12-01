package dev.brahmkshatriya.echo.extension

fun runPythonDemo(callPython: (module: String, function: String, argument: String) -> String): String =
    callPython("echo_python_demo", "greet", "Echo")
