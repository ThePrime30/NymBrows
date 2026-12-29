package com.nymbrows.browser.core

/**
 * Pure black websites: the colour classifier behind the page "blacken" pass (v1.5.3 fixes).
 *
 * The Kotlin functions and the JavaScript in [CLASSIFY_JS] implement the same rules with the same
 * constants, so the unit tests on the Kotlin side cover the logic the page script runs.
 *
 * - A near-black grey is an opaque-enough colour whose channels are all <= [MAX] (0x36) and which is
 *   roughly neutral (largest minus smallest channel <= [SPREAD]). Dark-mode card and band colours such
 *   as #1f1f1f, #202124, #2a2a2a and Google's search box #303134 qualify; dark blue, dark red or a 50 % black scrim do not.
 * - Surfaces in that range become #000; borders and separators in that range become #1a1a1a.
 * - Text is only touched when it is very dark (it would be unreadable on black): it is lifted to [TEXT].
 */
object PureBlack {
    const val MAX = 0x36
    const val SPREAD = 0x14
    /** Minimum alpha for a background / border to count as a solid surface. */
    const val MIN_ALPHA = 0.6
    /** Border / separator colour on a pure black page. */
    const val BORDER = "#1a1a1a"
    /** Colour very dark text is lifted to. */
    const val TEXT = "#c8c8c8"
    /** Text whose luminance is below this is "very dark". */
    const val DARK_TEXT_LUM = 64.0

    data class Rgba(val r: Int, val g: Int, val b: Int, val a: Double = 1.0)

    /** Parses a computed CSS colour ("rgb(31, 31, 31)", "rgba(0, 0, 0, 0.5)", "rgb(31 31 31 / 0.9)"). */
    fun parse(c: String?): Rgba? {
        val m = Regex("^rgba?\\(([^)]*)\\)$").find(c?.trim() ?: return null) ?: return null
        val p = m.groupValues[1].split(Regex("[,\\s/]+")).filter { it.isNotEmpty() }
        if (p.size < 3) return null
        fun ch(s: String): Int? = (if (s.endsWith("%")) s.dropLast(1).toDoubleOrNull()?.times(2.55) else s.toDoubleOrNull())?.let { Math.round(it).toInt().coerceIn(0, 255) }
        val r = ch(p[0]) ?: return null; val g = ch(p[1]) ?: return null; val b = ch(p[2]) ?: return null
        val a = if (p.size > 3) (if (p[3].endsWith("%")) p[3].dropLast(1).toDoubleOrNull()?.div(100) else p[3].toDoubleOrNull()) ?: return null else 1.0
        return Rgba(r, g, b, a)
    }

    /** All channels <= 0x36, roughly neutral and opaque enough. Pure #000 is included. */
    fun isNearBlackGrey(c: Rgba?): Boolean {
        if (c == null || c.a < MIN_ALPHA) return false
        val mx = maxOf(c.r, c.g, c.b); val mn = minOf(c.r, c.g, c.b)
        return mx <= MAX && mx - mn <= SPREAD
    }

    /** A surface that the blacken pass turns into #000 (a near-black grey that is not already black). */
    fun blackensSurface(c: Rgba?): Boolean = isNearBlackGrey(c) && !(c!!.r == 0 && c.g == 0 && c.b == 0)

    /** A border / separator colour that becomes #1a1a1a. */
    fun recoloursBorder(c: Rgba?): Boolean = isNearBlackGrey(c) && !(c!!.r == 0x1a && c.g == 0x1a && c.b == 0x1a)

    /**
     * A gradient made only of near-black greys (computed background-image, e.g.
     * "linear-gradient(rgb(31, 31, 31), rgb(42, 42, 42))"). Gradients with an image, a transparent or
     * coloured stop are left alone (they are overlays on pictures or real artwork).
     */
    fun isNearBlackGradient(image: String?): Boolean {
        val s = image?.trim() ?: return false
        if (!s.contains("gradient(") || s.contains("url(")) return false
        val cols = Regex("rgba?\\([^)]*\\)").findAll(s).map { parse(it.value) }.toList()
        return cols.isNotEmpty() && cols.all { isNearBlackGrey(it) }
    }

    fun luminance(c: Rgba): Double = 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b

    /** Very dark text on a black surface: lifted to [TEXT]. */
    fun liftsText(c: Rgba?): Boolean = c != null && c.a >= 0.3 && luminance(c) < DARK_TEXT_LUM

    /**
     * The same rules for the page. Defines P(c) (parse), G(c) (near-black grey), S(c) (surface to
     * blacken), B(c) (border to recolour), GR(image) (near-black gradient), L(c) (luminance) and T(c)
     * (text to lift). Every function takes a parsed colour, already flipped for an inverted page.
     */
    val CLASSIFY_JS = """
        var PB_MAX=$MAX,PB_SPREAD=$SPREAD,PB_MIN_A=$MIN_ALPHA,PB_DARK_TXT=$DARK_TEXT_LUM;
        function P(c){var m=/^rgba?\(([^)]*)\)/.exec(String(c||'').trim());if(!m)return null;
          var p=m[1].split(/[,\s\/]+/).filter(function(x){return x!=='';});if(p.length<3)return null;
          function ch(s){var v=/%/.test(s)?parseFloat(s)*2.55:parseFloat(s);if(isNaN(v))return null;return Math.max(0,Math.min(255,Math.round(v)));}
          var r=ch(p[0]),g=ch(p[1]),b=ch(p[2]);if(r==null||g==null||b==null)return null;
          var a=1;if(p.length>3){a=/%/.test(p[3])?parseFloat(p[3])/100:parseFloat(p[3]);if(isNaN(a))return null;}
          return {r:r,g:g,b:b,a:a};}
        function G(c){if(!c||c.a<PB_MIN_A)return false;var mx=Math.max(c.r,c.g,c.b),mn=Math.min(c.r,c.g,c.b);return mx<=PB_MAX&&mx-mn<=PB_SPREAD;}
        function S(c){return G(c)&&!(c.r===0&&c.g===0&&c.b===0);}
        function B(c){return G(c)&&!(c.r===26&&c.g===26&&c.b===26);}
        function L(c){return 0.2126*c.r+0.7152*c.g+0.0722*c.b;}
        function T(c){return !!c&&c.a>=0.3&&L(c)<PB_DARK_TXT;}
        function GR(s,flip){s=String(s||'');if(s.indexOf('gradient(')<0||s.indexOf('url(')>=0)return false;
          var l=s.match(/rgba?\([^)]*\)/g);if(!l||!l.length)return false;
          for(var i=0;i<l.length;i++){var c=P(l[i]);if(flip&&c)c=flip(c);if(!G(c))return false;}return true;}
    """.trimIndent()
}
