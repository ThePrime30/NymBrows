package com.nymbrows.browser.core

import android.content.Context
import okhttp3.Cache
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client for the app's own connections (translation, media downloads, HLS, quality probes).
 * When "Secure DNS" is on, host names are resolved with DNS-over-HTTPS instead of the network's resolver.
 * (Android System WebView always uses the system resolver / Private DNS; apps cannot change that.)
 */
object Net {
    @Volatile private var client: OkHttpClient? = null
    @Volatile private var dnsMode: String = ""

    data class DohProvider(val id: String, val name: String, val url: String, val bootstrap: List<String>)

    val providers = listOf(
        DohProvider("off", "Off (system DNS)", "", emptyList()),
        DohProvider("cloudflare", "Cloudflare (1.1.1.1)", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
        DohProvider("google", "Google (8.8.8.8)", "https://dns.google/dns-query", listOf("8.8.8.8", "8.8.4.4")),
        DohProvider("quad9", "Quad9 (9.9.9.9)", "https://dns.quad9.net/dns-query", listOf("9.9.9.9", "149.112.112.112")),
        DohProvider("adguard", "AdGuard (blocks ads)", "https://dns.adguard-dns.com/dns-query", listOf("94.140.14.14", "94.140.15.15")),
    )

    fun get(ctx: Context): OkHttpClient {
        val mode = runCatching { com.nymbrows.browser.NymApp.get(ctx).settings.secureDns }.getOrDefault("off")
        client?.let { if (mode == dnsMode) return it }
        synchronized(this) {
            client?.let { if (mode == dnsMode) return it }
            val bootstrapClient = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
                .cache(Cache(File(ctx.cacheDir, "okhttp"), 8L * 1024 * 1024))
                .build()
            val p = providers.firstOrNull { it.id == mode && it.url.isNotEmpty() }
            val c = if (p == null) bootstrapClient else runCatching {
                val doh = DnsOverHttps.Builder().client(bootstrapClient)
                    .url(p.url.toHttpUrl())
                    .bootstrapDnsHosts(p.bootstrap.map { InetAddress.getByName(it) })
                    .includeIPv6(true)
                    .build()
                bootstrapClient.newBuilder().dns(doh).build()
            }.getOrDefault(bootstrapClient)
            client = c; dnsMode = mode
            return c
        }
    }
}
