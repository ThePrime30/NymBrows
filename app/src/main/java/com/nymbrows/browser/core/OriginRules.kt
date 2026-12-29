package com.nymbrows.browser.core

/**
 * v1.5.3: allowed-origin rules for WebViewCompat.addDocumentStartJavaScript, checked before use.
 * A rule is "*" or SCHEME://HOST[:PORT] where the host may start with "*." and nothing follows the
 * host (no path, no trailing slash). Recent WebViews reject anything else with an exception.
 */
object OriginRules {
    private val RULE = Regex("^(https?)://(\\*\\.)?([a-z0-9-]+\\.)*[a-z0-9-]+(:\\d{1,5})?$")

    fun valid(rule: String): Boolean = rule == "*" || RULE.matches(rule)

    /** Non-empty and every rule valid. */
    fun valid(rules: Set<String>): Boolean = rules.isNotEmpty() && rules.all { valid(it) }
}
