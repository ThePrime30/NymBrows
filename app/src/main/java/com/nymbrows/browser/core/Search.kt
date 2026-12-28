package com.nymbrows.browser.core

import android.net.Uri
import android.util.Patterns
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class SearchEngine(val id: String, val name: String, val searchUrl: String, val suggestUrl: String?)

object SearchEngines {
    val all = listOf(
        SearchEngine("google", "Google", "https://www.google.com/search?q=%s", "https://suggestqueries.google.com/complete/search?client=firefox&q=%s"),
        SearchEngine("bing", "Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s"),
        SearchEngine("yahoo", "Yahoo", "https://search.yahoo.com/search?p=%s", "https://search.yahoo.com/sugg/os?command=%s&output=fxjson"),
        SearchEngine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?q=%s&type=list"),
        SearchEngine("brave", "Brave Search", "https://search.brave.com/search?q=%s", "https://search.brave.com/api/suggest?q=%s"),
        SearchEngine("startpage", "Startpage", "https://www.startpage.com/do/search?q=%s", "https://duckduckgo.com/ac/?q=%s&type=list"),
        SearchEngine("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s", "https://ac.ecosia.org/autocomplete?q=%s&type=list"),
        SearchEngine("yandex", "Yandex", "https://yandex.com/search/?text=%s", "https://suggest.yandex.com/suggest-ff.cgi?part=%s"),
        SearchEngine("custom", "Custom", "", null),
    )

    fun current(s: Settings): SearchEngine {
        val e = all.firstOrNull { it.id == s.searchEngineId } ?: all[0]
        return if (e.id == "custom") e.copy(searchUrl = s.customEngineUrl.takeIf { it.contains("%s") } ?: all[0].searchUrl,
            suggestUrl = all[3].suggestUrl) else e
    }

    fun searchUrl(s: Settings, query: String): String =
        current(s).searchUrl.replace("%s", URLEncoder.encode(query, "UTF-8"))

    /** Blocking: call from a background dispatcher. */
    fun suggestions(s: Settings, query: String): List<String> {
        val tmpl = current(s).suggestUrl ?: return emptyList()
        return runCatching {
            val conn = URL(tmpl.replace("%s", URLEncoder.encode(query, "UTF-8"))).openConnection() as HttpURLConnection
            conn.connectTimeout = 3000; conn.readTimeout = 3000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) NymBrows/1.0")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val arr = JSONArray(body)
            val list = arr.optJSONArray(1) ?: JSONArray()
            (0 until list.length()).mapNotNull { list.opt(it)?.toString() }.filter { it.isNotBlank() }.take(8)
        }.getOrDefault(emptyList())
    }
}

object UrlUtil {
    private val schemeRe = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

    /** Turns address-bar input into a URL: either the typed address or a search. */
    fun toUrl(input: String, s: Settings): String {
        val t = input.trim()
        if (t.isEmpty()) return t
        if (t.startsWith("about:") || t.startsWith("javascript:") || t.startsWith("file:") || t.startsWith("data:")) return t
        if (schemeRe.containsMatchIn(t) && (t.startsWith("http://", true) || t.startsWith("https://", true))) return t
        if (!t.contains(' ')) {
            val hostPart = t.substringBefore('/').substringBefore('?')
            val looksLikeHost = Patterns.WEB_URL.matcher(t).matches() && hostPart.contains('.') && !hostPart.endsWith('.')
            val isLocal = hostPart.startsWith("localhost") || Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?$").matches(hostPart)
            if (looksLikeHost || isLocal) {
                return if (isLocal) "http://$t" else "https://$t"
            }
        }
        return SearchEngines.searchUrl(s, t)
    }

    fun host(url: String?): String? = runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull()

    fun display(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
    }
}
