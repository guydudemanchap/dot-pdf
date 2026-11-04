package app.dottools.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

/**
 * If the app ever closes on its own, the reason is kept here and offered on the home screen next time,
 * ready to copy. Nothing leaves the phone unless you paste it somewhere.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    val report = MutableStateFlow<String?>(null)

    fun install(context: Context) {
        val app = context.applicationContext
        report.value = try {
            File(app.filesDir, FILE).takeIf { it.exists() }?.readText()
        } catch (_: Exception) {
            null
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                val info = try {
                    val pi = app.packageManager.getPackageInfo(app.packageName, 0)
                    "${pi.versionName} (${pi.longVersionCode})"
                } catch (_: Exception) {
                    "?"
                }
                val text = "Dot Tools $info · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                    "${Date()} · thread ${thread.name}\n\n$trace"
                File(app.filesDir, FILE).writeText(text.take(16_000))
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun clear(context: Context) {
        try {
            File(context.applicationContext.filesDir, FILE).delete()
        } catch (_: Exception) {
        }
        report.value = null
    }
}
