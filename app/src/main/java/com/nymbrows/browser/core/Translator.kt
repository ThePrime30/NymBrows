package com.nymbrows.browser.core

import android.content.Context
import android.util.LruCache
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class Lang(val code: String, val name: String, val native: String)

object Langs {
    val all = listOf(
        Lang("bn", "Bengali", "বাংলা"), Lang("en", "English", "English"), Lang("hi", "Hindi", "हिन्दी"),
        Lang("ar", "Arabic", "العربية"), Lang("ur", "Urdu", "اردو"), Lang("es", "Spanish", "Español"),
        Lang("fr", "French", "Français"), Lang("de", "German", "Deutsch"), Lang("it", "Italian", "Italiano"),
        Lang("pt", "Portuguese", "Português"), Lang("ru", "Russian", "Русский"), Lang("tr", "Turkish", "Türkçe"),
        Lang("fa", "Persian", "فارسی"), Lang("zh", "Chinese (Simplified)", "简体中文"), Lang("zh-TW", "Chinese (Traditional)", "繁體中文"),
        Lang("ja", "Japanese", "日本語"), Lang("ko", "Korean", "한국어"), Lang("id", "Indonesian", "Bahasa Indonesia"),
        Lang("ms", "Malay", "Bahasa Melayu"), Lang("th", "Thai", "ไทย"), Lang("vi", "Vietnamese", "Tiếng Việt"),
        Lang("ta", "Tamil", "தமிழ்"), Lang("te", "Telugu", "తెలుగు"), Lang("mr", "Marathi", "मराठी"),
        Lang("gu", "Gujarati", "ગુજરાતી"), Lang("kn", "Kannada", "ಕನ್ನಡ"), Lang("ne", "Nepali", "नेपाली"),
        Lang("pa", "Punjabi", "ਪੰਜਾਬੀ"), Lang("si", "Sinhala", "සිංහල"), Lang("ml", "Malayalam", "മലയാളം"),
        Lang("nl", "Dutch", "Nederlands"), Lang("pl", "Polish", "Polski"), Lang("uk", "Ukrainian", "Українська"),
        Lang("sv", "Swedish", "Svenska"), Lang("no", "Norwegian", "Norsk"), Lang("da", "Danish", "Dansk"),
        Lang("fi", "Finnish", "Suomi"), Lang("el", "Greek", "Ελληνικά"), Lang("he", "Hebrew", "עברית"),
        Lang("cs", "Czech", "Čeština"), Lang("ro", "Romanian", "Română"), Lang("hu", "Hungarian", "Magyar"),
        Lang("sw", "Swahili", "Kiswahili"), Lang("tl", "Filipino", "Filipino"),
    )
    fun name(code: String?): String = all.firstOrNull { it.code.equals(code, true) }?.native
        ?: all.firstOrNull { it.code.substringBefore('-').equals(code?.substringBefore('-'), true) }?.native ?: (code ?: "?")
    fun english(code: String?): String = all.firstOrNull { it.code.equals(code, true) }?.name ?: (code ?: "?")
}

enum class TrProvider(val label: String, val note: String) {
    MICROSOFT("Microsoft Translator", "Free Edge endpoint · fast, good quality"),
    GOOGLE("Google Translate", "Free web endpoint"),
    YANDEX("Yandex Translate", "Free app endpoint"),
    LIBRE("LibreTranslate", "Your own / public instance"),
    MYMEMORY("MyMemory", "Small daily free quota"),
    OFFLINE("Offline (on-device)", "Google ML Kit · works without internet after a language pack download"),
}

class TranslateException(msg: String) : Exception(msg)

/**
 * Multi-provider translator with automatic fallback, batching and an in-memory cache.
 * Texts are translated as plain text; the page script keeps the DOM (links, forms) intact.
 */
object Translator {
    private val cache = LruCache<String, String>(6000)
    private val failedAt = HashMap<TrProvider, Long>()
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 EdgA/131.0.0.0"
    private val yandexId = UUID.randomUUID().toString().replace("-", "") + "-0-0"
    private val json = "application/json; charset=utf-8".toMediaType()
    /** Name of the provider that answered last (shown in the translate bar). */
    @Volatile var lastProvider: TrProvider? = null

    data class Result(val texts: List<String>, val provider: TrProvider, val detected: String?)

    /** Provider order: the user's choice first, then the others (offline only when its packs exist). */
    private fun chain(ctx: Context): List<TrProvider> {
        val s = com.nymbrows.browser.NymApp.get(ctx).settings
        val first = runCatching { TrProvider.valueOf(s.translateProvider) }.getOrDefault(TrProvider.MICROSOFT)
        val rest = listOf(TrProvider.MICROSOFT, TrProvider.GOOGLE, TrProvider.YANDEX, TrProvider.LIBRE, TrProvider.OFFLINE, TrProvider.MYMEMORY)
            .filter { it != first }
            .filter { it != TrProvider.LIBRE || s.libreUrl.isNotBlank() }
        val now = System.currentTimeMillis()
        // Providers that failed in the last 3 minutes go to the end of the line.
        val (cool, ok) = rest.partition { (failedAt[it] ?: 0L) > now - 180_000 }
        return listOf(first) + ok + cool
    }

    suspend fun translate(ctx: Context, texts: List<String>, source: String?, target: String): Result {
        val key = { t: String -> "$target\u0001$t" }
        val out = arrayOfNulls<String>(texts.size)
        val missing = ArrayList<Int>()
        texts.forEachIndexed { i, t ->
            val c = cache.get(key(t))
            if (c != null) out[i] = c else if (t.isBlank()) out[i] = t else missing.add(i)
        }
        if (missing.isEmpty()) return Result(out.map { it ?: "" }, lastProvider ?: TrProvider.MICROSOFT, null)
        val src = source?.takeIf { it.isNotBlank() && it != "auto" }?.substringBefore('-')?.lowercase()
        var lastErr: Exception? = null
        for (p in chain(ctx)) {
            try {
                val part = missing.map { texts[it] }
                val (res, det) = withContext(Dispatchers.IO) { run(ctx, p, part, src, target) }
                if (res.size != part.size) throw TranslateException("size mismatch")
                missing.forEachIndexed { k, i -> out[i] = res[k]; cache.put(key(texts[i]), res[k]) }
                lastProvider = p
                failedAt.remove(p)
                return Result(out.map { it ?: "" }, p, det)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failedAt[p] = System.currentTimeMillis()
                lastErr = e
            }
        }
        throw lastErr ?: TranslateException("No translation service available")
    }

    private fun chunks(texts: List<String>, maxItems: Int, maxChars: Int): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0; var chars = 0
        for (i in texts.indices) {
            val len = texts[i].length
            if (i > start && (i - start >= maxItems || chars + len > maxChars)) { out.add(start until i); start = i; chars = 0 }
            chars += len
        }
        if (start < texts.size) out.add(start until texts.size)
        return out
    }

    // Online services detect the source language themselves (pages often declare the wrong one).
    private suspend fun run(ctx: Context, p: TrProvider, texts: List<String>, src: String?, target: String): Pair<List<String>, String?> =
        when (p) {
            TrProvider.MICROSOFT -> batched(texts, 80, 9000) { microsoft(ctx, it, null, target) }
            TrProvider.GOOGLE -> batched(texts, 60, 4500) { google(ctx, it, null, target) }
            TrProvider.YANDEX -> batched(texts, 60, 8000) { yandex(ctx, it, null, target) }
            TrProvider.LIBRE -> batched(texts, 40, 4000) { libre(ctx, it, null, target) }
            TrProvider.MYMEMORY -> batched(texts, 1, 480) { myMemory(ctx, it, src, target) }
            TrProvider.OFFLINE -> offline(ctx, texts, src, target, allowDownload = isPrimary(ctx, p))
        }

    private fun isPrimary(ctx: Context, p: TrProvider) =
        com.nymbrows.browser.NymApp.get(ctx).settings.translateProvider == p.name

    private suspend fun batched(texts: List<String>, items: Int, chars: Int, f: (List<String>) -> Pair<List<String>, String?>): Pair<List<String>, String?> =
        coroutineScope {
            val sem = Semaphore(3)
            val parts = chunks(texts, items, chars).map { r -> async(Dispatchers.IO) { sem.withPermit { f(texts.subList(r.first, r.last + 1)) } } }.awaitAll()
            parts.flatMap { it.first } to parts.firstNotNullOfOrNull { it.second }
        }

    private fun http(ctx: Context) = Net.get(ctx)

    private fun exec(ctx: Context, req: Request): String {
        http(ctx).newCall(req).execute().use { r ->
            val body = r.body?.string() ?: ""
            if (!r.isSuccessful) throw TranslateException("HTTP ${r.code}")
            return body
        }
    }

    private fun msCode(c: String) = when (c) { "zh" -> "zh-Hans"; "zh-TW" -> "zh-Hant"; "no" -> "nb"; "tl" -> "fil"; else -> c }
    private fun googleCode(c: String) = when (c) { "zh" -> "zh-CN"; "he" -> "iw"; else -> c }

    private fun microsoft(ctx: Context, texts: List<String>, src: String?, target: String): Pair<List<String>, String?> {
        val arr = JSONArray(); texts.forEach { arr.put(it) }
        val url = "https://edge.microsoft.com/translate/translatetext?from=${src?.let { msCode(it) } ?: ""}&to=${msCode(target)}&isEnterpriseClient=false"
        val body = exec(ctx, Request.Builder().url(url).header("User-Agent", UA).post(arr.toString().toRequestBody(json)).build())
        val res = JSONArray(body)
        var det: String? = null
        val out = (0 until res.length()).map { i ->
            val o = res.getJSONObject(i)
            if (det == null) det = o.optJSONObject("detectedLanguage")?.optString("language")
            o.getJSONArray("translations").getJSONObject(0).getString("text")
        }
        return out to det
    }

    private fun google(ctx: Context, texts: List<String>, src: String?, target: String): Pair<List<String>, String?> {
        val form = FormBody.Builder(); texts.forEach { form.add("q", it) }
        val url = "https://translate.googleapis.com/translate_a/t?client=gtx&sl=${src?.let { googleCode(it) } ?: "auto"}&tl=${googleCode(target)}&format=text"
        val body = exec(ctx, Request.Builder().url(url).header("User-Agent", UA).post(form.build()).build())
        val root = JSONArray(body)
        var det: String? = null
        // Shapes: [["t","en"],...]  |  ["t","en"] (one text)  |  ["t1","t2"] (source given)
        if (texts.size == 1 && root.length() >= 1 && root.opt(0) is String) {
            det = root.optString(1).takeIf { src == null && it.length in 2..6 }
            return listOf(root.getString(0)) to det
        }
        val out = (0 until root.length()).map { i ->
            when (val e = root.get(i)) {
                is JSONArray -> { if (det == null && e.length() > 1) det = e.optString(1); e.getString(0) }
                else -> e.toString()
            }
        }
        return out to det
    }

    private fun yandex(ctx: Context, texts: List<String>, src: String?, target: String): Pair<List<String>, String?> {
        val form = FormBody.Builder(); texts.forEach { form.add("text", it) }
        val lang = if (src != null) "$src-$target" else target
        val url = "https://translate.yandex.net/api/v1/tr.json/translate?id=$yandexId&srv=android&lang=$lang&format=text"
        val o = JSONObject(exec(ctx, Request.Builder().url(url).header("User-Agent", UA).post(form.build()).build()))
        if (o.optInt("code") != 200) throw TranslateException("Yandex ${o.optInt("code")}")
        val a = o.getJSONArray("text")
        return (0 until a.length()).map { a.getString(it) } to o.optString("lang").substringBefore('-').ifBlank { null }
    }

    private fun libre(ctx: Context, texts: List<String>, src: String?, target: String): Pair<List<String>, String?> {
        val s = com.nymbrows.browser.NymApp.get(ctx).settings
        val base = s.libreUrl.trim().trimEnd('/')
        if (base.isBlank()) throw TranslateException("LibreTranslate URL not set")
        val q = JSONArray(); texts.forEach { q.put(it) }
        val payload = JSONObject().put("q", q).put("source", src ?: "auto").put("target", target.substringBefore('-')).put("format", "text")
        if (s.libreKey.isNotBlank()) payload.put("api_key", s.libreKey.trim())
        val o = JSONObject(exec(ctx, Request.Builder().url("$base/translate").post(payload.toString().toRequestBody(json)).build()))
        val t = o.get("translatedText")
        val out = if (t is JSONArray) (0 until t.length()).map { t.getString(it) } else listOf(t.toString())
        val det = o.optJSONArray("detectedLanguage")?.optJSONObject(0)?.optString("language")
            ?: o.optJSONObject("detectedLanguage")?.optString("language")
        return out to det
    }

    private fun myMemory(ctx: Context, texts: List<String>, src: String?, target: String): Pair<List<String>, String?> {
        val t = texts[0]
        val from = src ?: guessScript(t) ?: "en"
        if (from == target) return listOf(t) to from
        val url = "https://api.mymemory.translated.net/get?q=" + java.net.URLEncoder.encode(t, "UTF-8") + "&langpair=$from|$target"
        val o = JSONObject(exec(ctx, Request.Builder().url(url).build()))
        if (o.optInt("responseStatus") != 200) throw TranslateException("MyMemory quota")
        return listOf(o.getJSONObject("responseData").getString("translatedText")) to from
    }

    /** Rough source guess from the writing system (used when the page doesn't declare its language). */
    fun guessScript(text: String): String? {
        val counts = HashMap<String, Int>()
        for (ch in text) {
            val l = when (Character.UnicodeBlock.of(ch)) {
                Character.UnicodeBlock.BENGALI -> "bn"
                Character.UnicodeBlock.DEVANAGARI -> "hi"
                Character.UnicodeBlock.ARABIC -> "ar"
                Character.UnicodeBlock.CYRILLIC -> "ru"
                Character.UnicodeBlock.HANGUL_SYLLABLES -> "ko"
                Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA -> "ja"
                Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS -> "zh"
                Character.UnicodeBlock.THAI -> "th"
                Character.UnicodeBlock.TAMIL -> "ta"
                Character.UnicodeBlock.GREEK -> "el"
                Character.UnicodeBlock.HEBREW -> "he"
                Character.UnicodeBlock.BASIC_LATIN, Character.UnicodeBlock.LATIN_1_SUPPLEMENT -> if (ch.isLetter()) "en" else null
                else -> null
            } ?: continue
            counts[l] = (counts[l] ?: 0) + 1
        }
        if (counts.containsKey("ja")) return "ja"
        return counts.maxByOrNull { it.value }?.key
    }

    // ------------------------------------------------------------------ offline (ML Kit)

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }

    fun mlCode(code: String): String? = TranslateLanguage.fromLanguageTag(code.substringBefore('-'))

    fun offlineSupported(code: String) = mlCode(code) != null

    suspend fun downloadedPacks(): Set<String> = runCatching {
        RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language }.toSet()
    }.getOrDefault(emptySet())

    suspend fun downloadPack(code: String, wifiOnly: Boolean = false) {
        val l = mlCode(code) ?: throw TranslateException("Not available offline")
        val cond = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        RemoteModelManager.getInstance().download(TranslateRemoteModel.Builder(l).build(), cond).await()
    }

    suspend fun deletePack(code: String) {
        val l = mlCode(code) ?: return
        RemoteModelManager.getInstance().deleteDownloadedModel(TranslateRemoteModel.Builder(l).build()).await()
    }

    private val mlClients = HashMap<String, com.google.mlkit.nl.translate.Translator>()

    private suspend fun offline(ctx: Context, texts: List<String>, src: String?, target: String, allowDownload: Boolean): Pair<List<String>, String?> {
        val from = src ?: guessScript(texts.joinToString(" ").take(2000)) ?: "en"
        val s = mlCode(from) ?: throw TranslateException("Offline: $from not supported")
        val t = mlCode(target) ?: throw TranslateException("Offline: $target not supported")
        if (s == t) return texts to from
        val have = downloadedPacks()
        if (!allowDownload && (s !in have || t !in have)) throw TranslateException("Offline packs not downloaded")
        val client = synchronized(mlClients) {
            mlClients.getOrPut("$s>$t") { Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(s).setTargetLanguage(t).build()) }
        }
        client.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        val out = texts.map { if (it.isBlank()) it else client.translate(it).await() }
        return out to from
    }
}
