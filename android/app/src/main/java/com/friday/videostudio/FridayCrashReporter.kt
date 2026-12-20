package com.friday.videostudio

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FridayApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FridayCrashReporter.install(this)
    }
}

object FridayCrashReporter {
    private const val REPORT_FILE = "friday_last_crash.txt"

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val writer = StringWriter()
                error.printStackTrace(PrintWriter(writer))
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
                val report = buildString {
                    appendLine("Time: $timestamp")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                    appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                    appendLine("Thread: ${thread.name}")
                    appendLine("App version: ${runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "unknown"}")
                    appendLine()
                    append(writer.toString())
                }
                File(context.filesDir, REPORT_FILE).writeText(report)
            } catch (_: Throwable) {
                // Never interfere with Android's normal crash handling.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun readAndClear(context: Context): String? {
        val file = File(context.filesDir, REPORT_FILE)
        if (!file.isFile) return null
        return runCatching {
            file.readText().also { file.delete() }
        }.getOrNull()
    }
}
