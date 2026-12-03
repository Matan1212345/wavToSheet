package io.github.matan1212345.wavtosheet.crash

import android.content.Context
import android.net.Uri
import android.os.Build
import io.github.matan1212345.wavtosheet.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.URLEncoder

/**
 * Saves an uncaught exception on the device; the next launch offers to copy it or open a
 * pre-filled GitHub issue. Nothing is sent automatically (F-15).
 */
object CrashReporter {
    const val REPO = "https://github.com/Matan1212345/wavToSheet"
    private const val FILE = "crash.txt"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { File(app.filesDir, FILE).writeText(report(thread, error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun pending(context: Context): String? =
        File(context.filesDir, FILE).takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }

    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
    }

    /** The first line names the build, so the decode workflow finds its mapping file. */
    fun report(thread: Thread, error: Throwable): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        return buildString {
            append("wavToSheet ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
            append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append("), ")
            append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Thread: ").append(thread.name).append("\n\n")
            append(sw.toString())
        }
    }

    fun issueUrl(report: String): Uri {
        val firstError = report.lineSequence().drop(4).firstOrNull { it.isNotBlank() }?.take(80) ?: "crash"
        val body = "What were you doing when it happened?\n\n\n```\n" + report.take(5000) + "\n```\n"
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        return Uri.parse("$REPO/issues/new?title=${enc("Crash: $firstError")}&body=${enc(body)}")
    }
}
