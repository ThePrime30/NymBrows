package com.nymbrows.browser.core

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Local HTML / XHTML documents another app hands to NymBrows (1.5.3, versionCode 14), the way Chrome opens
 * them: the document is copied into NymBrows' private storage (files/opened/) and opened through NymBrows'
 * own FileProvider, so the tab keeps working after the sender's temporary read permission ends. Web pages
 * keep file access off (WebSettings.allowFileAccess = false); nothing else of the app's storage is exposed.
 */
object LocalDocs {
    /** Largest document copied (bytes). */
    const val MAX_BYTES = 32L * 1024 * 1024
    private const val KEEP = 20
    private const val DIR = "opened"

    /** Pure (unit-tested): a content:// or file:// URI scheme. */
    fun isLocalScheme(scheme: String?): Boolean = scheme.equals("content", true) || scheme.equals("file", true)

    fun isLocal(uri: Uri?): Boolean = uri != null && isLocalScheme(uri.scheme)

    /** Pure (unit-tested): file extension for the copy, from the MIME type or the original name. */
    fun extensionFor(mime: String?, name: String?): String {
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        if (m == "application/xhtml+xml") return "xhtml"
        val n = name?.lowercase().orEmpty()
        return when {
            n.endsWith(".xhtml") || n.endsWith(".xht") -> "xhtml"
            else -> "html"
        }
    }

    /** Copies [uri] (blocking; call off the main thread) and returns the content:// URL to load. */
    fun copy(ctx: Context, uri: Uri): String {
        val dir = File(ctx.filesDir, DIR).apply { mkdirs() }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP - 1)?.forEach { runCatching { it.delete() } }
        val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
        val ext = extensionFor(mime, uri.lastPathSegment)
        val out = File(dir, "doc-${System.currentTimeMillis()}.$ext")
        val input = ctx.contentResolver.openInputStream(uri) ?: error("no stream for $uri")
        input.use { inp ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) { o.close(); out.delete(); error("document larger than $MAX_BYTES bytes") }
                    o.write(buf, 0, n)
                }
            }
        }
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out).toString()
    }
}
