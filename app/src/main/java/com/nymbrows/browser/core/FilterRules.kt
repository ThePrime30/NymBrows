package com.nymbrows.browser.core

/**
 * Pure (Android-free) parser and matcher for the user's own filter rules, so they can be unit-tested.
 * Syntax subset: ||host^, @@||host^, ||host/path, plain URL parts, host##selector, ##selector, ! comments.
 */
object FilterRules {
    class UserRules(
        val block: HashSet<String> = HashSet(), val allow: HashSet<String> = HashSet(),
        val urlParts: List<String> = emptyList(), val allowParts: List<String> = emptyList(),
        val genericCss: List<String> = emptyList(), val siteCss: HashMap<String, MutableList<String>> = HashMap(),
        val count: Int = 0,
    ) { val empty get() = block.isEmpty() && allow.isEmpty() && urlParts.isEmpty() && allowParts.isEmpty() }

    fun parse(text: String): UserRules {
        val block = HashSet<String>(); val allow = HashSet<String>()
        val parts = ArrayList<String>(); val allowParts = ArrayList<String>()
        val generic = ArrayList<String>(); val site = HashMap<String, MutableList<String>>()
        var n = 0
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("!") && !it.startsWith("[") }.forEach { line ->
            when {
                line.contains("#@#") -> {}
                line.contains("##") -> {
                    val dom = line.substringBefore("##"); val sel = line.substringAfter("##").trim()
                    if (sel.isEmpty()) return@forEach
                    if (dom.isBlank()) generic.add(sel)
                    else dom.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("~") }
                        .forEach { site.getOrPut(it) { ArrayList() }.add(sel) }
                    n++
                }
                else -> {
                    val exc = line.startsWith("@@")
                    var r = line.removePrefix("@@").substringBefore('$')
                    if (r.startsWith("||")) {
                        r = r.substring(2)
                        val cut = r.indexOfFirst { it == '^' || it == '/' || it == '*' || it == ':' }
                        val host = (if (cut < 0) r else r.substring(0, cut)).lowercase()
                        val rest = if (cut < 0) "" else r.substring(cut).trim('^', '*')
                        if (host.isEmpty()) return@forEach
                        if (rest.isEmpty() || rest == "/") { if (exc) allow.add(host) else block.add(host) }
                        else { val part = (host + rest).lowercase().trimEnd('^', '*'); if (exc) allowParts.add(part) else parts.add(part) }
                        n++
                    } else {
                        val part = r.trim('|', '*', '^').lowercase()
                        if (part.length >= 4) { if (exc) allowParts.add(part) else parts.add(part); n++ }
                    }
                }
            }
        }
        return UserRules(block, allow, parts, allowParts, generic, site, n)
    }

    fun hostChain(host: String, set: Set<String>): Boolean {
        var h = host
        while (true) {
            if (set.contains(h)) return true
            val dot = h.indexOf('.'); if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }

    /** true = block, false = allow (exception rule), null = no user rule matched. */
    fun decide(rules: UserRules, url: String, host: String): Boolean? {
        if (rules.empty) return null
        val lower = url.lowercase().substringAfter("://")
        if (hostChain(host, rules.allow) || rules.allowParts.any { lower.contains(it) }) return false
        if (hostChain(host, rules.block) || rules.urlParts.any { lower.contains(it) }) return true
        return null
    }
}
