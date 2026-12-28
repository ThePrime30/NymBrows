package com.nymbrows.browser.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nymbrows.browser.NymApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** One downloadable filter list. kind: 0 = ads, 1 = privacy/trackers, 2 = extra ad list. */
data class FilterList(val id: String, val name: String, val url: String, val kind: Int, val defaultOn: Boolean)

/**
 * Downloads the official filter lists, compiles them into NymBrows' simple formats and hot-swaps them
 * into [AdBlocker]. Runs on first launch and then every 3 days through WorkManager; "Update filters now"
 * in Settings runs it directly. Any failure keeps the current (or bundled) lists.
 */
object FilterUpdater {
    val LISTS = listOf(
        FilterList("easylist", "EasyList", "https://easylist.to/easylist/easylist.txt", 0, true),
        FilterList("easyprivacy", "EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt", 1, true),
        FilterList("ubo", "uBlock filters", "https://ublockorigin.github.io/uAssets/filters/filters.txt", 2, true),
        FilterList("adguard", "AdGuard Base", "https://filters.adtidy.org/extension/ublock/filters/2.txt", 2, false),
    )
    private const val WORK = "nym-filter-update"
    private const val WORK_NOW = "nym-filter-update-now"
    private val mutex = Mutex()

    /** Observable status for Settings. */
    var running by mutableStateOf(false)
        private set
    var lastMessage by mutableStateOf<String?>(null)
        private set

    fun schedule(ctx: Context) {
        val s = NymApp.get(ctx).settings
        val wm = WorkManager.getInstance(ctx)
        if (!s.filterAutoUpdate) { wm.cancelUniqueWork(WORK); return }
        val net = if (s.filterUnmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val c = Constraints.Builder().setRequiredNetworkType(net).setRequiresStorageNotLow(true).build()
        val req = PeriodicWorkRequestBuilder<FilterUpdateWorker>(3, TimeUnit.DAYS)
            .setConstraints(c).setInitialDelay(if (s.filtersUpdatedAt == 0L) 0 else 3, TimeUnit.DAYS).build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
        if (s.filtersUpdatedAt == 0L) {
            // first run: get fresh lists soon, on any network
            val once = OneTimeWorkRequestBuilder<FilterUpdateWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(20, TimeUnit.SECONDS).build()
            wm.enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.KEEP, once)
        }
    }

    /** Downloads, compiles and swaps in the lists. Returns a human-readable result. */
    suspend fun update(ctx: Context): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            withContext(Dispatchers.Main) { running = true }
            val r = runCatching { doUpdate(ctx.applicationContext) }
            withContext(Dispatchers.Main) {
                running = false
                lastMessage = r.fold({ it }, { "Update failed: ${it.message ?: it.javaClass.simpleName}. Using the previous lists." })
            }
            r
        }
    }

    private fun doUpdate(ctx: Context): String {
        val s = NymApp.get(ctx).settings
        val root = File(ctx.filesDir, "filters").apply { mkdirs() }
        val raw = File(ctx.filesDir, "filters-raw").apply { mkdirs() }
        val enabled = LISTS.filter { s.isListEnabled(it) }
        require(enabled.any { it.kind == 0 || it.kind == 2 }) { "no ad list enabled" }
        val inputs = ArrayList<Pair<File, Int>>()
        var fresh = 0
        for (l in enabled) {
            val f = File(raw, "${l.id}.txt")
            val ok = download(l.url, f)
            if (ok) fresh++
            if (f.exists() && f.length() > 1000) inputs.add(f to l.kind)
        }
        require(fresh > 0) { "no list could be downloaded" }
        require(inputs.isNotEmpty()) { "no list available" }
        val tmp = File(ctx.filesDir, "filters-new").apply { deleteRecursively(); mkdirs() }
        val stats = FilterCompiler.compile(inputs, tmp)
        require(stats.adHosts > 1000) { "compiled list looks broken" }
        File(tmp, ".complete").writeText(System.currentTimeMillis().toString())
        // swap
        val old = File(ctx.filesDir, "filters-old").apply { deleteRecursively() }
        root.renameTo(old)
        if (!tmp.renameTo(File(ctx.filesDir, "filters"))) { old.renameTo(root); error("couldn't install lists") }
        old.deleteRecursively()
        AdBlocker.reload(ctx)
        s.filtersUpdatedAt = System.currentTimeMillis()
        return "Updated ${enabled.size} lists · %,d rules".format(AdBlocker.ruleCount)
    }

    /** Removes downloaded lists and goes back to the ones bundled in the app. */
    fun resetToBundled(ctx: Context) {
        File(ctx.filesDir, "filters").deleteRecursively()
        AdBlocker.reload(ctx)
        NymApp.get(ctx).settings.filtersUpdatedAt = 0L
    }

    private fun download(url: String, dest: File): Boolean = runCatching {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NymBrows filter updater")
        }
        try {
            if (c.responseCode != 200) return@runCatching false
            val tmp = File(dest.parentFile, dest.name + ".part")
            c.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            // sanity: an ABP/uBO list starts with a header or comment lines and is reasonably large
            val head = tmp.bufferedReader().use { r -> (0 until 5).mapNotNull { r.readLine() }.joinToString("\n") }
            if (tmp.length() < 1000 || !(head.contains("[Adblock") || head.contains("! Title") || head.startsWith("!"))) { tmp.delete(); return@runCatching false }
            tmp.renameTo(dest)
        } finally { c.disconnect() }
    }.getOrDefault(false)
}

class FilterUpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        if (FilterUpdater.update(applicationContext).isSuccess) Result.success()
        else if (runAttemptCount < 2) Result.retry() else Result.failure()
}

/** Kotlin port of tools/build_filters.py: ABP / uBO syntax to NymBrows' simple list files. */
object FilterCompiler {
    data class Stats(val adHosts: Int, val trackerHosts: Int, val siteRules: Int)

    private val HOST_RE = Regex("^\\|\\|([a-z0-9.-]+\\.[a-z]{2,})\\^(?:\\$(.*))?$")
    private val COSMETIC_RE = Regex("^([^#]*)#(@?)#(.+)$")
    private val PROCEDURAL = Regex(
        ":-abp-|:has-text|:xpath|:upward|:remove|:style\\(|:matches-|:min-text|:watch-attr|:others|" +
            ":if\\(|:if-not|:nth-ancestor|:contains|:matches-path|:remove-attr|:remove-class|:spath|" +
            "\\+js\\(|^\\^|:matches-css|:matches-media|:-ext-"
    )
    private val SIMPLE = Regex("[.#][A-Za-z_][A-Za-z0-9_-]{1,80}")
    private val DOMAIN_OK = Regex("[a-z0-9*][a-z0-9.*-]*\\.[a-z*]+|[a-z0-9-]+\\.\\*")
    private val OK_OPTS = setOf("third-party", "3p", "script", "image", "subdocument", "xmlhttprequest", "object", "media",
        "ping", "stylesheet", "font", "other", "websocket", "popup", "all")

    fun compile(inputs: List<Pair<File, Int>>, out: File): Stats {
        val hostsAds = HashSet<String>(65536); val hostsPriv = HashSet<String>(65536)
        val allow = HashSet<String>(); val paths = LinkedHashSet<String>(); val popup = HashSet<String>()
        val genericCss = HashSet<String>(); val genericTok = HashSet<String>(16384); val site = HashSet<String>(32768)

        fun good(sel: String) = sel.isNotEmpty() && sel.length <= 400 && !PROCEDURAL.containsMatchIn(sel) && '{' !in sel && '}' !in sel

        for ((file, kind) in inputs) {
            val hosts = if (kind == 1) hostsPriv else hostsAds
            file.bufferedReader().useLines { seq ->
                for (raw in seq) {
                    val line = raw.trim()
                    if (line.isEmpty() || line[0] == '!' || line[0] == '[') continue
                    if (!line.startsWith("@@") && "#$#" !in line && "#?#" !in line && "#%#" !in line && line.contains("#")) {
                        val m = COSMETIC_RE.find(line)
                        if (m != null) {
                            val (doms, exc, sel) = m.destructured
                            if (!good(sel)) continue
                            if (doms.isEmpty()) {
                                if (exc.isNotEmpty()) continue
                                if (SIMPLE.matches(sel)) genericTok.add(sel) else genericCss.add(sel)
                                continue
                            }
                            for (d0 in doms.split(',')) {
                                val d = d0.trim().lowercase()
                                if (d.isEmpty() || d.startsWith("~") || !DOMAIN_OK.matches(d)) continue
                                site.add("$d\t${if (exc.isNotEmpty()) "@" else ""}$sel")
                            }
                            continue
                        }
                    }
                    if (line.contains("##")) continue
                    if (line.startsWith("@@")) {
                        HOST_RE.find(line.substring(2))?.let { if (it.groupValues[2].isEmpty()) allow.add(it.groupValues[1]) }
                        continue
                    }
                    val m = HOST_RE.find(line)
                    if (m != null) {
                        val host = m.groupValues[1]; val opts = m.groupValues[2]
                        if (opts.isNotEmpty()) {
                            val parts = opts.split(',').map { it.trimStart('~') }.toSet()
                            if ("popup" in parts) {
                                popup.add(host)
                                if (parts.all { it == "popup" || it == "third-party" || it == "3p" }) continue
                            }
                            if (!OK_OPTS.containsAll(parts)) continue
                        }
                        hosts.add(host)
                        continue
                    }
                    if (kind < 2 && '$' !in line && '*' !in line && '^' !in line && '|' !in line &&
                        line.length >= 6 && line[0] in "/-_." && ' ' !in line) paths.add(line)
                }
            }
        }
        val ads = hostsAds - allow
        val trackers = hostsPriv - allow - ads
        fun write(name: String, items: Collection<String>) = File(out, name).writeText(items.joinToString("\n") + "\n")
        write("ads.txt", ads.sorted())
        write("trackers.txt", trackers.sorted())
        write("allow.txt", allow.sorted())
        write("paths.txt", paths.sorted().take(4000))
        write("popup.txt", (popup - allow).sorted())
        write("cosmetic.txt", genericCss.sorted())
        write("generic_tokens.txt", genericTok.sorted())
        write("cosmetic_sites.txt", site.sorted())
        return Stats(ads.size, trackers.size, site.size)
    }
}
