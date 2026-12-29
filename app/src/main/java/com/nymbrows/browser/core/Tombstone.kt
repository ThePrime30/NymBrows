package com.nymbrows.browser.core

/**
 * Decoder for Android's native crash report (tombstone.proto, Android 12+), the trace that
 * ApplicationExitInfo returns for REASON_CRASH_NATIVE. Only the parts a crash log needs are read:
 * build fingerprint, pid / tid, signal, abort message, causes, every thread's name, the crashing
 * thread's backtrace, and the last log lines of the process (Chromium writes its CHECK message there).
 *
 * Field numbers follow system/core/debuggerd/proto/tombstone.proto.
 */
object Tombstone {

    data class Frame(val relPc: Long, val pc: Long, val functionName: String, val functionOffset: Long, val fileName: String, val buildId: String)
    data class ThreadInfo(val id: Int, val name: String, val frames: List<Frame>)
    data class LogLine(val timestamp: String, val tid: Int, val priority: Int, val tag: String, val message: String)
    data class Report(
        val buildFingerprint: String = "", val pid: Int = 0, val tid: Int = 0, val processUptime: Int = 0,
        val signalNumber: Int = 0, val signalName: String = "", val signalCode: Int = 0, val signalCodeName: String = "",
        val hasFaultAddress: Boolean = false, val faultAddress: Long = 0,
        val abortMessage: String = "", val causes: List<String> = emptyList(), val commandLine: List<String> = emptyList(),
        val threads: Map<Int, ThreadInfo> = emptyMap(), val logs: List<LogLine> = emptyList(),
    )

    // ---------------------------------------------------------------- minimal protobuf reader

    private class Reader(val b: ByteArray, var pos: Int, val end: Int) {
        fun more() = pos < end
        fun varint(): Long {
            var shift = 0; var r = 0L
            while (pos < end && shift < 64) {
                val x = b[pos++].toInt() and 0xff
                r = r or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
            }
            if (shift >= 64) throw IllegalArgumentException("bad varint")
            throw IllegalArgumentException("truncated varint")
        }
        fun bytes(): Reader {
            val len = varint()
            if (len < 0 || len > end - pos) throw IllegalArgumentException("bad length")
            val r = Reader(b, pos, pos + len.toInt()); pos += len.toInt(); return r
        }
        fun string(): String { val r = bytes(); return String(b, r.pos, r.end - r.pos, Charsets.UTF_8) }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> bytes()
                5 -> pos += 4
                else -> throw IllegalArgumentException("wire type $wire")
            }
            if (pos > end) throw IllegalArgumentException("truncated")
        }
    }

    /** Parses a tombstone; null when [data] is not a tombstone protobuf. */
    fun parse(data: ByteArray): Report? = try {
        val r = Reader(data, 0, data.size)
        var rep = Report()
        val threads = LinkedHashMap<Int, ThreadInfo>()
        val causes = ArrayList<String>(); val cmd = ArrayList<String>(); val logs = ArrayList<LogLine>()
        var fields = 0
        while (r.more()) {
            val key = r.varint(); val field = (key ushr 3).toInt(); val wire = (key and 7).toInt()
            when {
                field == 2 && wire == 2 -> { rep = rep.copy(buildFingerprint = r.string()); fields++ }
                field == 5 && wire == 0 -> { rep = rep.copy(pid = r.varint().toInt()); fields++ }
                field == 6 && wire == 0 -> { rep = rep.copy(tid = r.varint().toInt()); fields++ }
                field == 9 && wire == 2 -> cmd.add(r.string())
                field == 10 && wire == 2 -> { rep = signal(r.bytes(), rep); fields++ }
                field == 14 && wire == 2 -> rep = rep.copy(abortMessage = r.string())
                field == 15 && wire == 2 -> cause(r.bytes())?.let { causes.add(it) }
                field == 16 && wire == 2 -> threadEntry(r.bytes())?.let { threads[it.id] = it }
                field == 18 && wire == 2 -> logBuffer(r.bytes(), logs)
                field == 20 && wire == 0 -> rep = rep.copy(processUptime = r.varint().toInt())
                else -> r.skip(wire)
            }
        }
        if (fields < 2 && threads.isEmpty()) null
        else rep.copy(threads = threads, causes = causes, commandLine = cmd, logs = logs)
    } catch (_: Throwable) { null }

    private fun signal(r: Reader, rep: Report): Report {
        var x = rep
        while (r.more()) {
            val key = r.varint(); val field = (key ushr 3).toInt(); val wire = (key and 7).toInt()
            when {
                field == 1 && wire == 0 -> x = x.copy(signalNumber = r.varint().toInt())
                field == 2 && wire == 2 -> x = x.copy(signalName = r.string())
                field == 3 && wire == 0 -> x = x.copy(signalCode = r.varint().toInt())
                field == 4 && wire == 2 -> x = x.copy(signalCodeName = r.string())
                field == 8 && wire == 0 -> x = x.copy(hasFaultAddress = r.varint() != 0L)
                field == 9 && wire == 0 -> x = x.copy(faultAddress = r.varint())
                else -> r.skip(wire)
            }
        }
        return x
    }

    private fun cause(r: Reader): String? {
        var s: String? = null
        while (r.more()) {
            val key = r.varint(); val field = (key ushr 3).toInt(); val wire = (key and 7).toInt()
            if (field == 1 && wire == 2) s = r.string() else r.skip(wire)
        }
        return s
    }

    private fun threadEntry(r: Reader): ThreadInfo? {
        var key = -1; var t: ThreadInfo? = null
        while (r.more()) {
            val k = r.varint(); val field = (k ushr 3).toInt(); val wire = (k and 7).toInt()
            when {
                field == 1 && wire == 0 -> key = r.varint().toInt()
                field == 2 && wire == 2 -> t = thread(r.bytes())
                else -> r.skip(wire)
            }
        }
        return t?.let { if (it.id == 0 && key >= 0) it.copy(id = key) else it }
    }

    private fun thread(r: Reader): ThreadInfo {
        var id = 0; var name = ""; val frames = ArrayList<Frame>()
        while (r.more()) {
            val k = r.varint(); val field = (k ushr 3).toInt(); val wire = (k and 7).toInt()
            when {
                field == 1 && wire == 0 -> id = r.varint().toInt()
                field == 2 && wire == 2 -> name = r.string()
                field == 4 && wire == 2 -> frames.add(frame(r.bytes()))
                else -> r.skip(wire)
            }
        }
        return ThreadInfo(id, name, frames)
    }

    private fun frame(r: Reader): Frame {
        var relPc = 0L; var pc = 0L; var fn = ""; var off = 0L; var file = ""; var build = ""
        while (r.more()) {
            val k = r.varint(); val field = (k ushr 3).toInt(); val wire = (k and 7).toInt()
            when {
                field == 1 && wire == 0 -> relPc = r.varint()
                field == 2 && wire == 0 -> pc = r.varint()
                field == 4 && wire == 2 -> fn = r.string()
                field == 5 && wire == 0 -> off = r.varint()
                field == 6 && wire == 2 -> file = r.string()
                field == 8 && wire == 2 -> build = r.string()
                else -> r.skip(wire)
            }
        }
        return Frame(relPc, pc, fn, off, file, build)
    }

    private fun logBuffer(r: Reader, out: MutableList<LogLine>) {
        while (r.more()) {
            val k = r.varint(); val field = (k ushr 3).toInt(); val wire = (k and 7).toInt()
            if (field == 2 && wire == 2) logMessage(r.bytes())?.let { out.add(it) } else r.skip(wire)
        }
    }

    private fun logMessage(r: Reader): LogLine? {
        var ts = ""; var tid = 0; var prio = 0; var tag = ""; var msg = ""
        while (r.more()) {
            val k = r.varint(); val field = (k ushr 3).toInt(); val wire = (k and 7).toInt()
            when {
                field == 1 && wire == 2 -> ts = r.string()
                field == 3 && wire == 0 -> tid = r.varint().toInt()
                field == 4 && wire == 0 -> prio = r.varint().toInt()
                field == 5 && wire == 2 -> tag = r.string()
                field == 6 && wire == 2 -> msg = r.string()
                else -> r.skip(wire)
            }
        }
        return LogLine(ts, tid, prio, tag, msg)
    }

    // ---------------------------------------------------------------- formatting

    /**
     * Compact text (under [maxChars]): the crashing thread first with its full backtrace, then the
     * abort message and causes, the last important log lines, then the other threads' names only.
     */
    fun format(rep: Report, maxChars: Int = 12_000): String {
        val sb = StringBuilder()
        sb.append("Build ").append(rep.buildFingerprint).append('\n')
        sb.append("pid ").append(rep.pid).append(", tid ").append(rep.tid)
        if (rep.processUptime > 0) sb.append(", process uptime ").append(rep.processUptime).append(" s")
        sb.append('\n')
        if (rep.commandLine.isNotEmpty()) sb.append("Cmdline ").append(rep.commandLine.joinToString(" ")).append('\n')
        sb.append("Signal ").append(rep.signalNumber).append(" (").append(rep.signalName).append("), code ")
            .append(rep.signalCode).append(" (").append(rep.signalCodeName).append(")")
        if (rep.hasFaultAddress || rep.faultAddress != 0L) sb.append(", fault addr 0x").append(java.lang.Long.toHexString(rep.faultAddress))
        sb.append('\n')
        val crashing = rep.threads[rep.tid] ?: rep.threads.values.firstOrNull { it.id == rep.tid }
        sb.append("\nCrashing thread: ").append(crashing?.name ?: "?").append(" (tid ").append(rep.tid).append(")\n")
        crashing?.frames?.forEachIndexed { i, f ->
            sb.append("  #").append(i.toString().padStart(2, '0')).append(" pc ")
                .append(java.lang.Long.toHexString(f.relPc).padStart(16, '0')).append("  ").append(f.fileName.ifBlank { "?" })
            if (f.functionName.isNotBlank()) sb.append(" (").append(f.functionName).append('+').append(f.functionOffset).append(')')
            if (f.buildId.isNotBlank()) sb.append(" (BuildId: ").append(f.buildId).append(')')
            sb.append('\n')
        } ?: sb.append("  (no backtrace)\n")
        sb.append("\nAbort message: ").append(rep.abortMessage.ifBlank { "(none)" }).append('\n')
        if (rep.causes.isNotEmpty()) { sb.append("Causes:\n"); rep.causes.forEach { sb.append("  ").append(it).append('\n') } }
        // Chromium prints its CHECK / FATAL message to the log just before it traps.
        val important = rep.logs.filter { it.priority >= 6 || Regex("chromium|cr_|FATAL|Check failed|webview", RegexOption.IGNORE_CASE).containsMatchIn(it.tag + " " + it.message) }
        if (important.isNotEmpty()) {
            sb.append("\nLast important log lines:\n")
            important.takeLast(25).forEach { l ->
                sb.append("  ").append(l.timestamp).append(' ').append(l.tid).append(' ').append(prio(l.priority)).append(' ')
                    .append(l.tag).append(": ").append(l.message.take(300).replace('\n', ' ')).append('\n')
            }
        }
        val others = rep.threads.values.filter { it.id != rep.tid }
        if (others.isNotEmpty()) {
            sb.append("\nOther threads (").append(others.size).append("): ")
            sb.append(others.joinToString(", ") { "${it.name}(${it.id})" }).append('\n')
        }
        return if (sb.length <= maxChars) sb.toString() else sb.substring(0, maxChars) + "\n(truncated)\n"
    }

    private fun prio(p: Int) = when (p) { 2 -> "V"; 3 -> "D"; 4 -> "I"; 5 -> "W"; 6 -> "E"; 7 -> "F"; else -> p.toString() }
}
