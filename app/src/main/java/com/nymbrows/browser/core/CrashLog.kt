package com.nymbrows.browser.core

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * v1.5.5 crash reporting (nothing is sent anywhere by itself).
 * - A global UncaughtExceptionHandler writes the stack trace to files/crash/last_crash.txt, then lets
 *   Android end the app as usual.
 * - Exceptions caught by the WebView / page-bridge guards are appended to files/crash/caught.txt
 *   (capped), so a crash log can also show what failed without closing the app.
 * - On the next launch the app offers "Share crash log" and starts in safe mode (restored tabs are not
 *   loaded until the user opens them) when the previous run crashed shortly after it started.
 */
object CrashLog {
    private const val TAG = "NymBrows"
    private const val MAX_CAUGHT = 64 * 1024L
    @Volatile private var dir: File? = null
    @Volatile private var version: String = ""
    @Volatile private var startedAt = 0L

    fun install(ctx: Context) {
        val d = File(ctx.filesDir, "crash").apply { mkdirs() }
        dir = d
        startedAt = System.currentTimeMillis()
        version = runCatching {
            @Suppress("DEPRECATION")
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            @Suppress("DEPRECATION")
            "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()})"
        }.getOrDefault("?")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { writeCrash(t, e) }
            if (previous != null) previous.uncaughtException(t, e) else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) }
        }
    }

    private fun header(ctx: String): String = buildString {
        append("NymBrows ").append(version).append('\n')
        append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        append("Device ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        runCatching {
            val wv = if (Build.VERSION.SDK_INT >= 26) android.webkit.WebView.getCurrentWebViewPackage() else null
            if (wv != null) append("WebView ").append(wv.packageName).append(' ').append(wv.versionName).append('\n')
        }
        append("Time ").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.US).format(java.util.Date())).append('\n')
        append("Uptime ").append((System.currentTimeMillis() - startedAt) / 1000).append(" s\n")
        append(ctx).append('\n')
    }

    fun stack(e: Throwable): String { val sw = StringWriter(); e.printStackTrace(PrintWriter(sw)); return sw.toString() }

    private fun writeCrash(t: Thread, e: Throwable) {
        val d = dir ?: return
        val text = header("Thread ${t.name}") + "\n" + stack(e) + recentCaught(d)
        File(d, "last_crash.txt").writeText(text)
        // Crash-loop bookkeeping: a crash soon after start counts towards safe mode.
        if (System.currentTimeMillis() - startedAt < 60_000) File(d, "early").writeText((readInt(File(d, "early")) + 1).toString())
    }

    private fun readInt(f: File) = runCatching { f.readText().trim().toInt() }.getOrDefault(0)

    private fun recentCaught(d: File): String {
        val f = File(d, "caught.txt"); if (!f.exists()) return ""
        val s = runCatching { f.readText() }.getOrDefault("")
        return "\n--- Earlier handled errors ---\n" + s.takeLast(12_000)
    }

    /** Records an exception a guard caught (the app keeps running). */
    fun caught(where: String, e: Throwable) {
        Log.w(TAG, "Handled error in $where", e)
        val d = dir ?: return
        runCatching {
            val f = File(d, "caught.txt")
            if (f.length() > MAX_CAUGHT) f.writeText(f.readText().takeLast((MAX_CAUGHT / 2).toInt()))
            f.appendText("[" + java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "] " + where + "\n" + stack(e).take(4000) + "\n")
        }
    }

    /** Runs [block]; an exception is recorded and [fallback] returned instead of ending the app. */
    inline fun <T> guard(where: String, fallback: T, block: () -> T): T =
        try { block() } catch (e: Throwable) { if (e is VirtualMachineError && e !is StackOverflowError) throw e; caught(where, e); fallback }

    inline fun guard(where: String, block: () -> Unit) = guard(where, Unit, block)

    /** The crash report from the previous run, or null. */
    fun pendingReport(): String? = dir?.let { File(it, "last_crash.txt") }?.takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }

    /** True when the last run(s) crashed within a minute of starting: start without loading restored tabs. */
    fun safeStart(): Boolean = dir?.let { readInt(File(it, "early")) > 0 } ?: false

    /** The app stayed up for a while: clear the crash-loop counter. */
    fun markHealthy() { dir?.let { File(it, "early").delete() } }

    fun clearReport() { dir?.let { File(it, "last_crash.txt").delete() } }

    /** Full text to share: the crash plus recent handled errors. */
    fun shareText(): String {
        val d = dir ?: return ""
        val crash = pendingReport()
        return (crash ?: header("No crash recorded")) + if (crash == null) recentCaught(d) else ""
    }
}
