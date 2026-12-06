package com.camlink

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Finds out why the app closed, without a computer or logcat.
 *
 * - Kotlin/Java crashes: the stack trace is written to a file and shown on the next launch.
 * - Native crashes (e.g. inside MediaPipe) can't be caught, so before each risky step the app
 *   writes a "stage" breadcrumb and clears it afterwards. If the app dies, the leftover
 *   breadcrumb on the next launch says which step it died in.
 */
object CrashLog {
    private lateinit var dir: File
    private val crashFile get() = File(dir, "last_crash.txt")
    private val stageFile get() = File(dir, "stage.txt")
    @Volatile private var currentStage: String? = null

    data class Report(val text: String, val nativeStage: String?)

    fun install(app: Application) {
        dir = app.filesDir
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                crashFile.writeText(header() + "Thread: ${thread.name}\nStage: ${currentStage ?: "-"}\n\n$sw")
                stageFile.delete()
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Marks the start of a step. Cleared by [done]. */
    fun stage(name: String) {
        currentStage = name
        runCatching { stageFile.writeText(name) }
    }

    fun done() {
        currentStage = null
        runCatching { stageFile.delete() }
    }

    /** Report from the previous run, if it ended in a crash. Clears it. */
    fun takeReport(): Report? {
        val crash = crashFile.takeIf { it.exists() }?.readText()
        val stage = stageFile.takeIf { it.exists() }?.readText()
        crashFile.delete(); stageFile.delete()
        return when {
            crash != null -> Report(crash, null)
            stage != null -> Report(header() + "The app closed during: $stage\n(no Java stack trace: this was a native crash)", stage)
            else -> null
        }
    }

    private fun header() =
        "CamLink ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · " +
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()) + "\n"

    fun prefs(c: Context) = c.getSharedPreferences("camlink", Context.MODE_PRIVATE)
}

class CamLinkApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
