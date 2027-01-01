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
 * - v1.5.3 (WebView compatibility): on Android 11+ the reasons Android gives for the last process exits
 *   (ApplicationExitInfo) are read at start. A native crash, ANR or crash also puts its trace (tombstone /
 *   ANR dump, capped at 64 KB) into last_crash.txt, so crashes that never reach the Java handler (a
 *   WebView renderer or native crash, a process kill) are in "Share crash log" too. Every log names
 *   the WebView package and version. [lastExit] tells [WebCompat] whether to turn compatibility mode on.
 */
object CrashLog {
    private const val TAG = "NymBrows"
    private const val MAX_CAUGHT = 64 * 1024L
    @Volatile private var dir: File? = null
    @Volatile private var version: String = ""
    @Volatile private var startedAt = 0L
    @Volatile private var webView: String = "?"
    private const val MAX_TRACE = 64 * 1024
    private const val MAX_TOMBSTONE = 8 * 1024 * 1024
    /** The shared crash log stays below this size (bytes). */
    const val MAX_SHARE = 15_000

    /** What the previous process exit looked like (API 30+ only; null when unknown or already handled). */
    data class LastExit(val reason: Int, val reasonName: String, val description: String, val timestamp: Long,
                        val importance: Int, val uptimeMs: Long?, val nativeCrash: Boolean, val crash: Boolean, val rendererRelated: Boolean)

    /** Set by [install] from ApplicationExitInfo: the newest exit not seen before. */
    @Volatile var lastExit: LastExit? = null; private set

    /** A Java crash within 60 s of start was recorded by the previous run (any Android version). */
    @Volatile var earlyJavaCrash: Boolean = false; private set

    fun install(ctx: Context) {
        val d = File(ctx.filesDir, "crash").apply { mkdirs() }
        dir = d
        // Breadcrumbs first: it keeps the previous run's ring (read before this run starts a new one).
        Breadcrumbs.install(d)
        startedAt = System.currentTimeMillis()
        version = runCatching {
            @Suppress("DEPRECATION")
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            @Suppress("DEPRECATION")
            "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()})"
        }.getOrDefault("?")
        webView = webViewInfo(ctx)
        earlyJavaCrash = readInt(File(d, "early")) > 0
        runCatching { readExitReasons(ctx, d) }.onFailure { Log.w(TAG, "Exit reasons unavailable", it) }
        // This run's start time, for the next run's "crashed within 60 s of start" check.
        runCatching { File(d, "started_at").writeText(startedAt.toString()) }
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
        append("WebView ").append(webView).append('\n')
        if (WebCompat.enabled) append("WebView compatibility mode on\n")
        append("Time ").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.US).format(java.util.Date())).append('\n')
        append("Uptime ").append((System.currentTimeMillis() - startedAt) / 1000).append(" s\n")
        append(ctx).append('\n')
    }

    /** "com.google.android.webview 160.0.8195.60 (819506033)", via androidx.webkit (works on every API level). */
    fun webViewInfo(ctx: Context): String = runCatching {
        val p = androidx.webkit.WebViewCompat.getCurrentWebViewPackage(ctx) ?: return@runCatching "unknown"
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
        "${p.packageName} ${p.versionName} ($code)"
    }.getOrDefault("unknown")

    /** The WebView package and version this run uses. */
    fun webViewVersion(): String = webView

    /**
     * Reads the last (up to 3) process exits Android recorded for this app, writes them to exits.txt and,
     * for a new native crash / ANR / crash, appends the trace to last_crash.txt.
     */
    private fun readExitReasons(ctx: Context, d: File) {
        if (Build.VERSION.SDK_INT < 30) return
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return
        val exits = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 3)
        if (exits.isEmpty()) return
        val seenFile = File(d, "exit_seen")
        val seen = runCatching { seenFile.readText().trim().toLong() }.getOrDefault(0L)
        val prevStart = runCatching { File(d, "started_at").readText().trim().toLong() }.getOrNull()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.US)
        val summary = StringBuilder("Last process exits (newest first)\n")
        exits.forEach { e ->
            summary.append("- ").append(fmt.format(java.util.Date(e.timestamp))).append("  ").append(reasonName(e.reason))
                .append("  importance=").append(e.importance).append("  status=").append(e.status)
                .append("  pss=").append(e.pss).append("kB rss=").append(e.rss).append("kB")
                .append("  ").append(e.description ?: "").append('\n')
        }
        runCatching { File(d, "exits.txt").writeText(summary.toString()) }
        val newest = exits.maxByOrNull { it.timestamp } ?: return
        if (newest.timestamp <= seen) return
        seenFile.writeText(newest.timestamp.toString())
        val r = newest.reason
        val desc = newest.description ?: ""
        val native = r == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE
        val crash = native || r == android.app.ApplicationExitInfo.REASON_CRASH || r == android.app.ApplicationExitInfo.REASON_ANR
        val renderer = r == android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED ||
            Regex("render|webview|sandboxed_process|privileged_process|chromium", RegexOption.IGNORE_CASE).containsMatchIn(desc)
        val uptime = prevStart?.let { newest.timestamp - it }?.takeIf { it >= 0 }
        lastExit = LastExit(r, reasonName(r), desc, newest.timestamp, newest.importance, uptime, native, crash, renderer)
        if (!crash && !renderer) return
        val text = StringBuilder()
        text.append("\n--- Process exit (ApplicationExitInfo) ---\n")
            .append("Reason ").append(reasonName(r)).append('\n')
            .append("Description ").append(desc).append('\n')
            .append("Time ").append(fmt.format(java.util.Date(newest.timestamp))).append('\n')
            .append("Importance ").append(newest.importance).append('\n')
        if (uptime != null) text.append("Uptime before exit ").append(uptime / 1000).append(" s\n")
        text.append("WebView now ").append(webView).append('\n')
        if (crash) runCatching {
            newest.traceInputStream?.use { ins ->
                // A tombstone protobuf is read whole (up to 8 MB) and decoded; an ANR text trace is capped.
                val cap = if (native) MAX_TOMBSTONE else MAX_TRACE
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16384)
                while (buf.size() < cap) {
                    val n = ins.read(chunk, 0, minOf(chunk.size, cap - buf.size())); if (n <= 0) break
                    buf.write(chunk, 0, n)
                }
                val bytes = buf.toByteArray()
                val decoded = if (native) Tombstone.parse(bytes) else null
                if (decoded != null) {
                    if (uptime == null && decoded.processUptime > 0) {
                        text.append("Process uptime ").append(decoded.processUptime).append(" s\n")
                        lastExit = lastExit?.copy(uptimeMs = decoded.processUptime * 1000L)
                    }
                    text.append("\n--- Native crash (tombstone, ").append(bytes.size).append(" bytes decoded) ---\n").append(Tombstone.format(decoded, 7_000))
                } else text.append("\n--- Trace (").append(bytes.size).append(" bytes) ---\n").append(traceText(bytes.copyOf(minOf(bytes.size, MAX_TRACE))).take(6_000))
            } ?: text.append("(no trace available)\n")
        }
        val crumbs = Breadcrumbs.previous
        val javaReport = File(d, "last_crash.txt").exists() && r == android.app.ApplicationExitInfo.REASON_CRASH
        if (crumbs.isNotEmpty() && !javaReport) text.append("\n--- Breadcrumbs before the exit (oldest first) ---\n").append(crumbsText(crumbs))
        val f = File(d, "last_crash.txt")
        // A Java crash already wrote its own report: add the exit info under it. Otherwise this is the report.
        if (f.exists() && r == android.app.ApplicationExitInfo.REASON_CRASH) f.appendText(text.toString())
        else f.writeText(header("Process ended by Android (no Java exception)") + text + recentCaught(d))
    }

    /**
     * An ANR trace is text; a native tombstone (Android 12+) is a protobuf. For the latter only the
     * readable strings are kept (abort message, signal, backtrace symbols and library names).
     */
    fun traceText(bytes: ByteArray): String {
        val printable = bytes.count { val b = it.toInt() and 0xff; b == 9 || b == 10 || b == 13 || b in 32..126 }
        if (bytes.isEmpty() || printable >= bytes.size * 0.95) return String(bytes, Charsets.UTF_8)
        val out = StringBuilder(); val run = StringBuilder()
        for (x in bytes) {
            val b = x.toInt() and 0xff
            if (b in 32..126) run.append(b.toChar())
            else { if (run.length >= 4) out.append(run).append('\n'); run.setLength(0) }
        }
        if (run.length >= 4) out.append(run).append('\n')
        return out.toString()
    }

    fun reasonName(r: Int): String = when (r) {
        1 -> "EXIT_SELF"; 2 -> "SIGNALED"; 3 -> "LOW_MEMORY"; 4 -> "CRASH"; 5 -> "CRASH_NATIVE"; 6 -> "ANR"
        7 -> "INITIALIZATION_FAILURE"; 8 -> "PERMISSION_CHANGE"; 9 -> "EXCESSIVE_RESOURCE_USAGE"; 10 -> "USER_REQUESTED"
        11 -> "USER_STOPPED"; 12 -> "DEPENDENCY_DIED"; 13 -> "OTHER"; 14 -> "FREEZER"; 15 -> "PACKAGE_STATE_CHANGE"
        16 -> "PACKAGE_UPDATED"; else -> "UNKNOWN($r)"
    }

    fun stack(e: Throwable): String { val sw = StringWriter(); e.printStackTrace(PrintWriter(sw)); return sw.toString() }

    private fun writeCrash(t: Thread, e: Throwable) {
        val d = dir ?: return
        Breadcrumbs.add("Java crash on ${t.name}: ${e.javaClass.simpleName}")
        val text = header("Thread ${t.name}") + "\n" + stack(e).take(6_000) + "\n--- Breadcrumbs (oldest first) ---\n" + crumbsText(Breadcrumbs.current()) + recentCaught(d)
        File(d, "last_crash.txt").writeText(text)
        // Crash-loop bookkeeping: a crash soon after start counts towards safe mode.
        if (System.currentTimeMillis() - startedAt < 60_000) File(d, "early").writeText((readInt(File(d, "early")) + 1).toString())
    }

    private fun readInt(f: File) = runCatching { f.readText().trim().toInt() }.getOrDefault(0)

    private fun recentCaught(d: File): String {
        val f = File(d, "caught.txt"); if (!f.exists()) return ""
        val s = runCatching { f.readText() }.getOrDefault("")
        return "\n--- Earlier handled errors ---\n" + s.takeLast(3_000)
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

    /** Settings › About › View crash log › Clear: removes the saved crash report and the handled-error log. */
    fun clearAll() { dir?.let { d -> listOf("last_crash.txt", "caught.txt", "nymbrows-crash-log.txt").forEach { File(d, it).delete() } } }

    /** Breadcrumb lines, each shortened so 60 of them stay compact. */
    fun crumbsText(lines: List<String>): String = lines.takeLast(Breadcrumbs.SLOTS).joinToString("\n") { it.take(120) } + "\n"

    /** Full text to share: the crash plus recent handled errors and breadcrumbs, below [MAX_SHARE] bytes. */
    fun shareText(): String {
        val d = dir ?: return ""
        val crash = pendingReport()
        val exits = runCatching { File(d, "exits.txt").takeIf { it.exists() }?.readText() }.getOrNull()
        val body = if (crash != null) crash
            else header("No crash recorded") + "\n--- Breadcrumbs of this run (oldest first) ---\n" + crumbsText(Breadcrumbs.current()) + recentCaught(d)
        return compact(body + (if (exits != null) "\n--- $exits" else ""), MAX_SHARE)
    }

    /** Cuts [text] to at most [maxBytes] UTF-8 bytes (the end is dropped, the crash itself comes first). */
    fun compact(text: String, maxBytes: Int): String {
        val b = text.toByteArray(Charsets.UTF_8)
        if (b.size <= maxBytes) return text
        val note = "\n(cut to stay below ${maxBytes / 1000} KB)\n"
        var s = String(b, 0, maxBytes - note.length - 8, Charsets.UTF_8)
        if (s.isNotEmpty() && s.last() == '\uFFFD') s = s.dropLast(1)
        return s + note
    }
}
