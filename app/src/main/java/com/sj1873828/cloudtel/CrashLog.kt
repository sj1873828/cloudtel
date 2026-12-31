package com.sj1873828.cloudtel

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "ultimo-cierre.txt")
    fun install(ctx: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val rt = Runtime.getRuntime()
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / 1048576
                val maxMb = rt.maxMemory() / 1048576
                file(ctx).writeText(
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()) +
                        "\nHilo: ${thread.name}\nMemoria app: $usedMb/$maxMb MB\n" +
                        "Android ${android.os.Build.VERSION.RELEASE} " +
                        "(${android.os.Build.MODEL})\n\n" + sw.toString())
            } catch (e: Exception) { }
            previous?.uncaughtException(thread, error)
        }
    }
    fun last(ctx: Context): String? = try {
        file(ctx).takeIf { it.isFile && it.length() > 0 }?.readText()
    } catch (e: Exception) { null }
    fun clear(ctx: Context) { try { file(ctx).delete() } catch (e: Exception) { } }
}
