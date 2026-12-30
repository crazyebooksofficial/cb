package com.crazyebooks.admin

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last crash on disk and in reach: the app writes the exception and the full stack
 * trace to files/crash-last.txt, and the next screen shows it with a Copy button, so a crash can
 * be reported in one tap instead of being guessed at.
 */
object CrashReporter {

    private const val FILE_NAME = "crash-last.txt"

    fun file(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    fun save(ctx: Context, text: String) {
        try {
            file(ctx).writeText(text)
        } catch (_: Throwable) {
            /* nothing else we can do, and it must never mask the original problem */
        }
    }

    fun read(ctx: Context): String? = try {
        val f = file(ctx)
        if (f.exists() && f.length() > 0L) f.readText() else null
    } catch (_: Throwable) {
        null
    }

    fun clear(ctx: Context) {
        try {
            file(ctx).delete()
        } catch (_: Throwable) {
        }
    }

    fun describe(ctx: Context, error: Throwable, where: String): String = buildString {
        append("CRAZY E-BOOKS ADMIN - crash report\n")
        append("where: ").append(where).append('\n')
        append("time: ")
            .append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            .append('\n')
        append("android: ").append(Build.VERSION.RELEASE)
            .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        append("package: ").append(ctx.packageName).append("\n\n")
        append(Log.getStackTraceString(error))
    }

    /** A crash anywhere on any thread is written to disk before the process goes away. */
    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            save(app, describe(app, error, "uncaught on thread " + thread.name))
            previous?.uncaughtException(thread, error)
        }
    }
}
