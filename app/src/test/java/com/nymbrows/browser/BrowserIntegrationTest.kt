package com.nymbrows.browser

import com.nymbrows.browser.core.LocalDocs
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** 1.5.3 (versionCode 14): Android sees NymBrows as a full browser (manifest intent filters, local documents). */
class BrowserIntegrationTest {
    private val ns = "http://schemas.android.com/apk/res/android"

    private data class Filter(val actions: Set<String>, val categories: Set<String>, val schemes: Set<String>, val hosts: Set<String>, val mimes: Set<String>)

    private fun manifest(): Element {
        val f = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml")).first { it.isFile }
        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return dbf.newDocumentBuilder().parse(f).documentElement
    }

    private fun filtersOf(component: String, tag: String = "activity"): List<Filter> {
        val app = manifest().getElementsByTagName("application").item(0) as Element
        val l = app.getElementsByTagName(tag)
        val c = (0 until l.length).map { l.item(it) as Element }.first { it.getAttributeNS(ns, "name") == component }
        val fl = c.getElementsByTagName("intent-filter")
        return (0 until fl.length).map { fl.item(it) as Element }.map { f ->
            fun attrs(t: String, a: String): Set<String> { val n = f.getElementsByTagName(t); return (0 until n.length).mapNotNull { (n.item(it) as Element).getAttributeNS(ns, a).takeIf { v -> v.isNotEmpty() } }.toSet() }
            Filter(attrs("action", "name"), attrs("category", "name"), attrs("data", "scheme"), attrs("data", "host"), attrs("data", "mimeType"))
        }
    }

    private val VIEW = "android.intent.action.VIEW"
    private val DEFAULT = "android.intent.category.DEFAULT"
    private val BROWSABLE = "android.intent.category.BROWSABLE"

    @Test fun mainActivityIsAnAppBrowserWithSearchAndProcessText() {
        val f = filtersOf(".MainActivity")
        assertTrue(f.any { "android.intent.action.MAIN" in it.actions && "android.intent.category.APP_BROWSER" in it.categories })
        assertTrue(f.any { "android.intent.action.WEB_SEARCH" in it.actions && DEFAULT in it.categories })
        assertTrue(f.any { "android.intent.action.SEARCH" in it.actions && DEFAULT in it.categories })
        assertTrue(f.any { "android.intent.action.PROCESS_TEXT" in it.actions && DEFAULT in it.categories && "text/plain" in it.mimes })
    }

    @Test fun httpLinksAreSchemeOnlyBrowsableAndDefault() {
        val f = filtersOf(".LinkRouterActivity")
        // The browser role (RoleManager.ROLE_BROWSER) needs VIEW + BROWSABLE + http with no host and no MIME type.
        val plain = f.filter { VIEW in it.actions && BROWSABLE in it.categories && DEFAULT in it.categories && it.mimes.isEmpty() }
        assertTrue(plain.any { it.schemes.containsAll(setOf("http", "https")) && it.hosts.isEmpty() })
        assertTrue(f.any { VIEW in it.actions && it.schemes.containsAll(setOf("http", "https")) && it.mimes.containsAll(setOf("text/html", "application/xhtml+xml")) })
        assertTrue(f.any { VIEW in it.actions && DEFAULT in it.categories && it.schemes.containsAll(setOf("file", "content")) &&
            it.mimes.containsAll(setOf("text/html", "application/xhtml+xml")) })
    }

    @Test fun customTabsServiceIsDeclaredAndExported() {
        val f = filtersOf(".cct.NymCustomTabsService", "service")
        assertTrue(f.any { "android.support.customtabs.action.CustomTabsService" in it.actions })
    }

    @Test fun localDocumentHelpers() {
        assertTrue(LocalDocs.isLocalScheme("content")); assertTrue(LocalDocs.isLocalScheme("FILE"))
        assertFalse(LocalDocs.isLocalScheme("https")); assertFalse(LocalDocs.isLocalScheme(null))
        assertEquals("xhtml", LocalDocs.extensionFor("application/xhtml+xml", null))
        assertEquals("html", LocalDocs.extensionFor("text/html; charset=utf-8", "page.htm"))
        assertEquals("xhtml", LocalDocs.extensionFor(null, "Doc.XHTML"))
        assertEquals("html", LocalDocs.extensionFor(null, null))
    }
}
