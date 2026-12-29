package com.nymbrows.browser.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Breadcrumbs: a small ring of the last [SLOTS] app steps (activity lifecycle, tab restore, WebView
 * create / loadUrl / page started / finished, script injections, refresh-rate applies, system bar
 * changes, orientation and insets changes, renderer exits), each with a millisecond timestamp.
 *
 * The ring lives in a memory-mapped file (files/crash/breadcrumbs.bin). A write is a plain memory copy
 * into the mapped page, so it is cheap enough for the main thread, and it survives a native crash of the
 * process: the kernel owns the page cache and writes it to the file even when the process dies on a
 * signal. At the next start [install] reads the previous run's ring (for the crash log) and starts a new one.
 */
object Breadcrumbs {
    const val SLOTS = 60
    private const val SLOT_BYTES = 160
    private const val HEADER = 16
    private const val MAGIC = 0x4e594d42 // "NYMB"
    private const val SIZE = HEADER + SLOTS * SLOT_BYTES

    private var buf: MappedByteBuffer? = null
    private var next = 0
    private var startUptime = 0L
    private val lock = Any()

    /** The previous run's breadcrumbs, oldest first (empty when there were none). */
    @Volatile var previous: List<String> = emptyList(); private set

    fun install(dir: File) {
        runCatching {
            val f = File(dir, "breadcrumbs.bin")
            if (f.exists() && f.length() == SIZE.toLong()) previous = runCatching { decode(f.readBytes()) }.getOrDefault(emptyList())
            runCatching { File(dir, "breadcrumbs_prev.txt").writeText(previous.joinToString("\n")) }
            RandomAccessFile(f, "rw").use { raf ->
                raf.setLength(SIZE.toLong())
                val b = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, SIZE.toLong())
                for (i in 0 until SIZE) b.put(i, 0)
                b.putInt(0, MAGIC); b.putInt(4, 0)
                synchronized(lock) { buf = b; next = 0 }
            }
        }
        startUptime = android.os.SystemClock.uptimeMillis()
        add("process start")
    }

    /** Records one step. Never throws; safe from any thread. */
    fun add(step: String) {
        val b = buf ?: return
        try {
            val now = System.currentTimeMillis()
            val up = android.os.SystemClock.uptimeMillis() - startUptime
            val line = "${fmtTime(now)} +${up}ms ${Thread.currentThread().name.take(12)}: $step"
            val bytes = line.toByteArray(Charsets.UTF_8).let { if (it.size > SLOT_BYTES - 2) it.copyOf(SLOT_BYTES - 2) else it }
            synchronized(lock) {
                val slot = next % SLOTS
                val off = HEADER + slot * SLOT_BYTES
                b.put(off, 0) // mark the slot incomplete while it is written
                for (i in bytes.indices) b.put(off + 2 + i, bytes[i])
                b.put(off + 1, bytes.size.coerceAtMost(255).toByte())
                b.put(off, 1)
                next++
                b.putInt(4, next)
            }
        } catch (_: Throwable) {}
    }

    /** This run's breadcrumbs so far, oldest first. */
    fun current(): List<String> {
        val b = buf ?: return emptyList()
        return runCatching {
            val arr = ByteArray(SIZE)
            synchronized(lock) { for (i in 0 until SIZE) arr[i] = b.get(i) }
            decode(arr)
        }.getOrDefault(emptyList())
    }

    /** Pure decoder of a ring image (unit-tested): the recorded steps, oldest first. */
    fun decode(data: ByteArray): List<String> {
        if (data.size < SIZE) return emptyList()
        fun int(o: Int) = (data[o].toInt() and 0xff shl 24) or (data[o + 1].toInt() and 0xff shl 16) or
            (data[o + 2].toInt() and 0xff shl 8) or (data[o + 3].toInt() and 0xff)
        if (int(0) != MAGIC) return emptyList()
        val count = int(4)
        if (count <= 0) return emptyList()
        val first = if (count > SLOTS) count - SLOTS else 0
        val out = ArrayList<String>(SLOTS)
        for (n in first until count) {
            val off = HEADER + (n % SLOTS) * SLOT_BYTES
            if (data[off].toInt() != 1) continue
            val len = data[off + 1].toInt() and 0xff
            if (len <= 0 || len > SLOT_BYTES - 2) continue
            out.add(String(data, off + 2, len, Charsets.UTF_8))
        }
        return out
    }

    /** Builds a ring image from steps (unit tests only). */
    internal fun encodeForTest(steps: List<String>): ByteArray {
        val data = ByteArray(SIZE)
        fun putInt(o: Int, v: Int) { data[o] = (v ushr 24).toByte(); data[o + 1] = (v ushr 16).toByte(); data[o + 2] = (v ushr 8).toByte(); data[o + 3] = v.toByte() }
        putInt(0, MAGIC); putInt(4, steps.size)
        steps.forEachIndexed { n, s ->
            val off = HEADER + (n % SLOTS) * SLOT_BYTES
            val bytes = s.toByteArray().let { if (it.size > SLOT_BYTES - 2) it.copyOf(SLOT_BYTES - 2) else it }
            for (i in 0 until SLOT_BYTES) data[off + i] = 0
            data[off] = 1; data[off + 1] = bytes.size.toByte()
            bytes.copyInto(data, off + 2)
        }
        return data
    }

    private fun fmtTime(ms: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
        fun p(v: Int, n: Int = 2) = v.toString().padStart(n, '0')
        return "${p(c.get(java.util.Calendar.HOUR_OF_DAY))}:${p(c.get(java.util.Calendar.MINUTE))}:${p(c.get(java.util.Calendar.SECOND))}.${p(c.get(java.util.Calendar.MILLISECOND), 3)}"
    }
}
