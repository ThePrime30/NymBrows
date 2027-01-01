@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nymbrows.browser.ui

import androidx.lifecycle.compose.currentStateAsState
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymbrows.browser.BuildConfig
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.core.AdBlocker
import com.nymbrows.browser.core.FilterUpdater
import kotlinx.coroutines.launch
import com.nymbrows.browser.core.GlassStyle
import com.nymbrows.browser.core.SearchEngines
import com.nymbrows.browser.core.ThemeMode
import com.nymbrows.browser.core.ToolbarPosition
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(c: BrowserController, app: NymApp, onBack: () -> Unit) {
    val s = app.settings
    val cs = MaterialTheme.colorScheme
    var showClear by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showEngines by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(auroraBrush())) {
        TopAppBar(
            title = { Text("Settings", fontWeight = FontWeight.SemiBold) },
            windowInsets = topBarInsets(),
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 14.dp).padding(bottom = 24.dp)) {

            Section("Appearance", Icons.Rounded.Palette) {
                Label("Theme")
                Segmented(listOf("System", "Light", "Dark"), s.themeMode.ordinal) { s.themeMode = ThemeMode.entries[it] }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SwitchRow("Material You colors", "Use colors from your wallpaper", s.dynamicColor) { s.dynamicColor = it }
                }
                SwitchRow("AMOLED black", "Pure black background in dark theme", s.amoled) { s.amoled = it }
                SwitchRow("Hide status bar (fullscreen)", "Swipe down from the top to show it briefly", s.hideStatusBar) { s.hideStatusBar = it; c.activity.applyStatusBarMode() }
                Label(if (s.dynamicColor) "Accent color (turn off Material You to use)" else "Accent color")
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    PresetAccents.forEach { col ->
                        val sel = s.accentColor == col && !s.dynamicColor
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(Color(col))
                                .border(if (sel) 3.dp else 0.dp, if (sel) cs.onSurface else Color.Transparent, CircleShape)
                                .clickable { s.accentColor = col; s.dynamicColor = false }
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { showPicker = true }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red))))
                    Spacer(Modifier.width(12.dp))
                    Text("Custom color…", Modifier.weight(1f))
                    Box(Modifier.size(22.dp).clip(CircleShape).background(Color(s.accentColor)))
                }
                AppIconPicker()
                Label("Glass style")
                Segmented(listOf("Clear", "Light frost", "Frosted"), s.glassStyle.ordinal) { s.glassStyle = GlassStyle.entries[it] }
                Text(
                    when (s.glassStyle) {
                        GlassStyle.CLEAR -> "Like clear glass: the page shows through the bars, with just a thin highlight edge. Text gets a soft shadow so it stays readable."
                        GlassStyle.LIGHT -> "A light frost: the page stays visible behind a gentle blur."
                        GlassStyle.FROSTED -> "Heavy frosted glass with strong blur and tint."
                    },
                    fontSize = 12.sp, color = cs.onSurfaceVariant,
                )
                Label("Glass intensity · ${(s.glassIntensity * 100).toInt()}%")
                Slider(s.glassIntensity, { s.glassIntensity = it }, valueRange = 0f..1f)
                Text(if (blurSupported) "Real-time blur is active (Android 12+)." else "Your Android version doesn't support live blur; a frosted tint is used instead.",
                    fontSize = 12.sp, color = cs.onSurfaceVariant)
                Label("Corner radius · ${s.cornerRadius} dp")
                Slider(s.cornerRadius.toFloat(), { s.cornerRadius = it.toInt() }, valueRange = 6f..36f, steps = 14)
                Label("Toolbar position")
                Segmented(listOf("Top", "Bottom"), s.toolbarPosition.ordinal) { s.toolbarPosition = ToolbarPosition.entries[it] }
                SwitchRow("Hide toolbar on scroll", "Bars slide away while you scroll down",  s.hideBarsOnScroll) { s.hideBarsOnScroll = it; c.barsVisible = true; c.applyScrollSettingsAll() }
                SwitchRow("Show site logos", "Real logos on home page shortcuts and Recently visited", s.showSiteLogos) { s.showSiteLogos = it }
                SwitchRow("Show NymBrows logo on home page", null, s.showHomeLogo) { s.showHomeLogo = it }
            }

            Section("Customization", Icons.Rounded.AutoAwesome) {
                SwitchRow("Pure black websites", "AMOLED look: pages get a true black (#000) background", s.pureBlackWeb) {
                    s.pureBlackWeb = it
                    // The web theme only changes the WebView context when the site's own dark mode is preferred.
                    c.applyPureBlackAll(rebuild = s.pureBlackPreferSiteDark)
                    if (it && s.webNightMode) c.show("Pure black replaces Night mode for web pages while it is on")
                }
                if (s.pureBlackWeb) {
                    SwitchRow("Use the site's own dark mode first", "Sites with a dark theme show it (made pure black); others are darkened",
                        s.pureBlackPreferSiteDark) { s.pureBlackPreferSiteDark = it; c.applyPureBlackAll(rebuild = true) }
                    Label("Sites that keep their own colours")
                    val ex = s.pureBlackExceptions.sorted()
                    if (ex.isEmpty()) Text("None. Add a site below, or use ⋯ › Pure black on this site.", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    ex.forEach { h ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(h, Modifier.weight(1f), fontSize = 14.sp)
                            IconButton(onClick = { s.pureBlackExceptions = s.pureBlackExceptions - h; c.applyPureBlackAll(rebuild = false) }) {
                                Icon(Icons.Rounded.Close, "Remove $h")
                            }
                        }
                    }
                    var newSite by remember { mutableStateOf("") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(newSite, { newSite = it }, label = { Text("Add site (example.com)") }, singleLine = true, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            val h = newSite.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.")
                            if (h.contains('.')) { s.pureBlackExceptions = s.pureBlackExceptions + h; newSite = ""; c.applyPureBlackAll(rebuild = false) }
                        }) { Icon(Icons.Rounded.Add, "Add site") }
                    }
                }
                SwitchRow("Pure black browser UI", "Dark theme with black bars, menus and home page", s.pureBlackUi) { s.pureBlackUi = it }
                SwitchRow("Hide N logo on home page", "Only the logo mark; the NymBrows name stays", !s.showHomeMark) { s.showHomeMark = !it }
                SwitchRow("Auto-rotate fullscreen video", "Wide videos turn to landscape in fullscreen; portrait videos and Shorts stay portrait", s.autoRotateFullscreen) { s.autoRotateFullscreen = it }
                SwitchRow("Floating video pill", "Playlist · Download · Float · Fullscreen while a video plays. Long-press it to move it", s.videoToolbar) { s.videoToolbar = it }
                ClickRow("Reset video pill position", "Back to the default spot above the site's bottom bar") { s.resetVideoPill(); c.show("Video pill position reset") }
            }

            Section("Display", Icons.Rounded.Speed) {
                DisplaySettings(c, s)
                EdgeHandleSettings(s)
            }

            Section("Search", Icons.Rounded.Search) {
                ClickRow("Search engine", SearchEngines.current(s).name.let { if (s.searchEngineId == "custom") "Custom" else it }) { showEngines = !showEngines }
                if (showEngines) {
                    SearchEngines.all.forEach { e ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .selectable(s.searchEngineId == e.id) { s.searchEngineId = e.id }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(s.searchEngineId == e.id, { s.searchEngineId = e.id })
                            Text(e.name)
                        }
                    }
                }
                if (s.searchEngineId == "custom") {
                    var custom by remember { mutableStateOf(s.customEngineUrl) }
                    OutlinedTextField(
                        custom, { custom = it; if (it.contains("%s")) s.customEngineUrl = it },
                        label = { Text("Search URL (use %s for the query)") }, singleLine = true,
                        isError = !custom.contains("%s"), modifier = Modifier.fillMaxWidth(),
                    )
                }
                SwitchRow("Search suggestions", "Sends what you type to the search engine", s.searchSuggestions) { s.searchSuggestions = it }
            }

            Section("Privacy & security", Icons.Rounded.Shield) {
                SwitchRow("Block ads", "EasyList + uBlock filters · ${if (AdBlocker.loaded) "%,d rules loaded".format(AdBlocker.ruleCount) else "loading…"}", s.adBlock) { s.adBlock = it; c.applySettingsAll(); c.reload() }
                SwitchRow("Aggressive blocking", "YouTube ads, pop-ups, pop-unders, ad redirects, invisible click-catching overlays and notification prompts", s.aggressiveBlocking) {
                    s.aggressiveBlocking = it; c.applySettingsAll(); c.reload()
                }
                SwitchRow("Block trackers", "EasyPrivacy filters", s.trackerBlock) { s.trackerBlock = it; c.reload() }
                SwitchRow("Hide ad leftovers", "Cosmetic filtering of empty ad boxes", s.cosmeticFilter) { s.cosmeticFilter = it }
                SwitchRow("Block third-party cookies", null, s.blockThirdPartyCookies) { s.blockThirdPartyCookies = it; c.applySettingsAll() }
                SwitchRow("Block all cookies", "Many sites won't let you sign in", s.blockAllCookies) { s.blockAllCookies = it; c.applySettingsAll() }
                SwitchRow("Send Do Not Track", "Also sends Global Privacy Control", s.doNotTrack) { s.doNotTrack = it }
                SwitchRow("Upgrade to HTTPS", "Try the secure version of http:// sites first", s.httpsUpgrade) { s.httpsUpgrade = it }
                val off = s.shieldDisabledHosts
                if (off.isNotEmpty()) {
                    Label("Shield off on")
                    off.sorted().forEach { h ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(h, Modifier.weight(1f), fontSize = 14.sp)
                            TextButton(onClick = { s.setShield(h, true); c.applySettingsAll() }) { Text("Turn on") }
                        }
                    }
                }
                SwitchRow("Fingerprint protection", "Adds noise to canvas / audio fingerprints and hides WebGL GPU, CPU, memory, plugins and installed fonts", s.fingerprintProtection) {
                    s.fingerprintProtection = it; c.applySettingsAll(); c.reload()
                }
                Label("Secure DNS (DNS over HTTPS)")
                var dnsOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { dnsOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(com.nymbrows.browser.core.Net.providers.firstOrNull { it.id == s.secureDns }?.name ?: "Off", Modifier.weight(1f)); Icon(Icons.Rounded.ExpandMore, null)
                    }
                    DropdownMenu(dnsOpen, { dnsOpen = false }) {
                        com.nymbrows.browser.core.Net.providers.forEach { pr ->
                            DropdownMenuItem(text = { Text(pr.name) }, trailingIcon = { if (pr.id == s.secureDns) Icon(Icons.Rounded.Check, null) }, onClick = { s.secureDns = pr.id; dnsOpen = false })
                        }
                    }
                }
                Text("Used for translation, video downloads and other connections NymBrows makes itself. Web pages use Android's DNS: for encrypted DNS everywhere, turn on Private DNS in Android Settings › Network.",
                    fontSize = 12.sp, color = cs.onSurfaceVariant)
                val vaultOk = remember { com.nymbrows.browser.core.Vault.available(c.activity) }
                if (vaultOk || s.dataVault) {
                    SwitchRow("Data Vault", "Fingerprint / screen lock for incognito tabs, bookmarks, history, downloads and Playlist", s.dataVault) { on ->
                        if (on) com.nymbrows.browser.core.Vault.require(c.activity, true, "Turn on Data Vault") { s.dataVault = true }
                        else com.nymbrows.browser.core.Vault.require(c.activity, true, "Turn off Data Vault") { s.dataVault = false }
                    }
                } else Text("Data Vault needs a screen lock or fingerprint on this phone.", fontSize = 12.sp, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp))
                ClickRow("Clear browsing data", "History, cookies, cache") { showClear = true }
            }

            Section("Custom filters", Icons.AutoMirrored.Rounded.Rule) {
                var text by remember { mutableStateOf(s.customFilters) }
                Text("One rule per line:  ||ads.example.com^  ·  @@||allowed.com^  ·  /banner/ads  ·  example.com##.cookie-box  ·  ##.sponsored. Elements you hide with Block element are added here.",
                    fontSize = 12.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { s.customFilters = text; c.reloadUserRules(); c.show("Custom filters saved") }) { Text("Save") }
                    Spacer(Modifier.width(8.dp))
                    Text("${text.lines().count { it.isNotBlank() && !it.trim().startsWith("!") }} rules", fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
            }

            Section("Translate", Icons.Rounded.Translate) {
                var pick by remember { mutableStateOf(false) }
                ClickRow("Translate to", "${com.nymbrows.browser.core.Langs.name(s.translateTarget)} · ${com.nymbrows.browser.core.Langs.english(s.translateTarget)}") { pick = true }
                if (pick) LanguagePicker(s.translateTarget, { pick = false }) { s.translateTarget = it; pick = false }
                Label("Service")
                com.nymbrows.browser.core.TrProvider.entries.forEach { pr ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(s.translateProvider == pr.name) { s.translateProvider = pr.name }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(s.translateProvider == pr.name, { s.translateProvider = pr.name })
                        Column { Text(pr.label, fontSize = 15.sp); Text(pr.note, fontSize = 11.sp, color = cs.onSurfaceVariant) }
                    }
                }
                Text("When a service fails, NymBrows automatically tries the next one.", fontSize = 12.sp, color = cs.onSurfaceVariant)
                SwitchRow("Bilingual view", "Show the translation under each original paragraph", s.translateBilingual) { s.translateBilingual = it }
                SwitchRow("Offer to translate", "When a page is in another language", s.translateOffer) { s.translateOffer = it }
                if (s.translateProvider == "LIBRE") {
                    var url by remember { mutableStateOf(s.libreUrl) }
                    var key by remember { mutableStateOf(s.libreKey) }
                    OutlinedTextField(url, { url = it; s.libreUrl = it.trim() }, label = { Text("LibreTranslate server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(key, { key = it; s.libreKey = it.trim() }, label = { Text("API key (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                OfflinePacks(c)
                val sites = s.translateAutoSites
                if (sites.isNotEmpty()) {
                    Label("Always translated sites")
                    sites.sorted().forEach { h -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(h, Modifier.weight(1f), fontSize = 14.sp); TextButton(onClick = { c.setAutoTranslateSite(h, false) }) { Text("Remove") } } }
                }
                val langs = s.translateAutoLangs
                if (langs.isNotEmpty()) {
                    Label("Always translated languages")
                    langs.sorted().forEach { l -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(com.nymbrows.browser.core.Langs.english(l), Modifier.weight(1f), fontSize = 14.sp); TextButton(onClick = { c.setAutoTranslateLang(l, false) }) { Text("Remove") } } }
                }
                if (s.translateNeverSites.isNotEmpty()) ClickRow("Never-translate sites (${s.translateNeverSites.size})", "Tap to clear") { s.translateNeverSites = emptySet() }
            }

            Section("Media & player", Icons.Rounded.SmartDisplay) {
                SwitchRow("Video toolbar", "Playlist · Download · Float · Fullscreen buttons while a video plays", s.videoToolbar) { s.videoToolbar = it }
                SwitchRow("Background play", "Keep audio playing in the NymBrows player with the screen off or in another app", s.backgroundPlay) { s.backgroundPlay = it }
                Label("Connections per file download · ${s.fileConnections}")
                Slider(s.fileConnections.toFloat(), { s.fileConnections = it.roundToInt().coerceIn(1, 16) }, valueRange = 1f..16f, steps = 14)
                Label("Parallel segments for stream (HLS) downloads · ${s.hlsParallel}")
                Slider(s.hlsParallel.toFloat(), { s.hlsParallel = it.roundToInt().coerceIn(1, 16) }, valueRange = 1f..16f, steps = 14)
            }

            Section("Userscripts", Icons.Rounded.Code) {
                UserScripts(c)
            }

            Section("Shields · filter lists", Icons.Rounded.FilterList) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val scope = rememberCoroutineScope()
                val at = s.filtersUpdatedAt
                Text(
                    if (at > 0) "Last updated " + android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
                    else "Using the lists built into the app",
                    fontSize = 13.sp, color = cs.onSurfaceVariant,
                )
                FilterUpdater.lastMessage?.let { Text(it, fontSize = 12.sp, color = cs.primary) }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(enabled = !FilterUpdater.running, onClick = {
                        scope.launch { FilterUpdater.update(ctx); c.applySettingsAll() }
                    }) {
                        if (FilterUpdater.running) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Updating…") }
                        else { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Update filters now") }
                    }
                    Spacer(Modifier.width(8.dp))
                    if (at > 0) TextButton(onClick = { FilterUpdater.resetToBundled(ctx) }) { Text("Use built-in") }
                }
                Label("Lists")
                FilterUpdater.LISTS.forEach { l ->
                    SwitchRow(l.name, l.url.substringAfter("://").substringBefore('/'), s.isListEnabled(l)) { s.setListEnabled(l, it) }
                }
                Text("List changes apply at the next update.", fontSize = 12.sp, color = cs.onSurfaceVariant)
                SwitchRow("Update automatically", "Every 3 days", s.filterAutoUpdate) { s.filterAutoUpdate = it; FilterUpdater.schedule(ctx) }
                if (s.filterAutoUpdate) SwitchRow("Only on Wi-Fi / unmetered", null, s.filterUnmeteredOnly) { s.filterUnmeteredOnly = it; FilterUpdater.schedule(ctx) }
            }

            Section("Content", Icons.Rounded.Language) {
                SwitchRow("JavaScript", null, s.javaScript) { s.javaScript = it; c.applySettingsAll() }
                Label("Text size · ${s.textZoom}%")
                Slider(s.textZoom.toFloat(), { s.textZoom = (it / 5).toInt() * 5 }, valueRange = 50f..200f, onValueChangeFinished = { c.applySettingsAll() })
                SwitchRow("Night mode for web pages", "Darkens light websites", s.webNightMode) { c.toggleNight() }
                SwitchRow("Desktop site for new tabs", null, s.desktopByDefault) { s.desktopByDefault = it }
                SwitchRow("Pull to refresh", "Pull down at the very top of a page to reload", s.pullToRefresh) { s.pullToRefresh = it; c.applyScrollSettingsAll() }
                SwitchRow("Detect media files", "Shows downloadable video/audio on pages", s.mediaDetection) { s.mediaDetection = it }
                SwitchRow("Auto picture-in-picture", "Float fullscreen video when you leave the app", s.autoPip) { s.autoPip = it }
            }

            Section("General", Icons.Rounded.Tune) {
                SwitchRow("Restore tabs on start", null, s.restoreTabs) { s.restoreTabs = it; c.saveSession() }
                // Re-checked whenever the screen resumes (e.g. after Android's "Default browser" dialog).
                val life by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState()
                val isDefault = remember(life) { c.activity.isDefaultBrowser() }
                ClickRow("Set as default browser", if (isDefault) "NymBrows is your default browser" else "Open links from other apps in NymBrows") { c.activity.requestDefaultBrowser() }
            }

            Section("About", Icons.Rounded.Info) {
                Text("NymBrows", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 13.sp, color = cs.onSurfaceVariant)
                Text("Private, fast and beautiful. Powered by Android System WebView.", fontSize = 13.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                val updCtx = androidx.compose.ui.platform.LocalContext.current
                val checkingUpdates by com.nymbrows.browser.updater.AppUpdater.checking.collectAsState()
                var autoUpdates by remember { mutableStateOf(com.nymbrows.browser.updater.AppUpdater.isAutoCheckEnabled(updCtx)) }
                ClickRow(if (checkingUpdates) "Checking for updates…" else "Check for updates", "Latest release on GitHub (llc71/NymBrows)") {
                    com.nymbrows.browser.updater.AppUpdater.checkNow(updCtx)
                }
                SwitchRow("Auto-check for updates", "Once a day when NymBrows starts, only when online", autoUpdates) {
                    autoUpdates = it; com.nymbrows.browser.updater.AppUpdater.setAutoCheckEnabled(updCtx, it)
                }
                var crashLogText by remember { mutableStateOf<String?>(null) }
                ClickRow("View crash log", "Saved only on this phone. Nothing is sent unless you share it") {
                    crashLogText = com.nymbrows.browser.core.CrashLog.shareText()
                }
                ClickRow("Share crash log", "Error details for the developer (no browsing data)") {
                    c.activity.shareCrashLog(com.nymbrows.browser.core.CrashLog.shareText())
                }
                crashLogText?.let { log ->
                    AlertDialog(
                        onDismissRequest = { crashLogText = null },
                        title = { Text("Crash log") },
                        text = {
                            Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                                androidx.compose.foundation.text.selection.SelectionContainer {
                                    Text(log, fontSize = 11.sp, lineHeight = 14.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { c.activity.shareCrashLog(log); crashLogText = null }) { Text("Share") }
                        },
                        dismissButton = {
                            Row {
                                TextButton(onClick = {
                                    com.nymbrows.browser.core.CrashLog.clearAll()
                                    crashLogText = null
                                    android.widget.Toast.makeText(updCtx, "Crash log cleared", android.widget.Toast.LENGTH_SHORT).show()
                                }) { Text("Clear") }
                                TextButton(onClick = { crashLogText = null }) { Text("Close") }
                            }
                        },
                    )
                }
                var compat by remember { mutableStateOf(com.nymbrows.browser.core.WebCompat.enabled) }
                SwitchRow("WebView compatibility mode",
                    (if (compat) "On" + com.nymbrows.browser.core.WebCompat.reason.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty() +
                        ". Uses only basic WebView features. Turns off by itself after a WebView update"
                    else "Off. Turns on by itself if the WebView crashes NymBrows") +
                        " · " + com.nymbrows.browser.core.CrashLog.webViewVersion(), compat) {
                    compat = it; com.nymbrows.browser.core.WebCompat.set(updCtx, it)
                    android.widget.Toast.makeText(updCtx, "Restart NymBrows to apply", android.widget.Toast.LENGTH_SHORT).show()
                }
                Spacer(Modifier.height(8.dp))
                Text("What's new in 1.5.5", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                Text("Fixed: the app could close by itself on web pages with Glass style set to Light frost or Frosted (some MediaTek / Mali phones). " +
                    "On web pages the bars now use tinted glass; real blur stays on the home page · View crash log (Settings › About).",
                    fontSize = 12.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text("What's new in 1.5.1", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                Text("Built-in update checker (Settings › About) with signature-verified installs · now open source under GPL-3.0.",
                    fontSize = 12.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text("What's new in 1.5", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                Text("App logins through NymBrows as default browser / Custom Tabs (compact login tab that returns to the app) · " +
                    "Google sign-in fixes with a system-browser fallback · liquid-glass video pill · Refresh-rate control + FPS counter · " +
                    "Hide bars with an edge handle · faster tabs · new icon.", fontSize = 12.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Label("Contact / Feedback")
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.primary.copy(alpha = 0.10f))
                        .clickable { openInstagram(c, onBack) }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(11.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFFEDA75), Color(0xFFFA7E1E), Color(0xFFD62976), Color(0xFF962FBF), Color(0xFF4F5BD5)))),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.CameraAlt, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Instagram: @_vexo69", fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Text("For comments or problems with the app, contact here", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF2AABEE).copy(alpha = 0.10f))
                        .clickable { openTelegram(c, onBack) }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.nymbrows.browser.R.drawable.ic_telegram), "Telegram",
                        Modifier.size(38.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Telegram community", fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Text("Join the NymBrows Telegram group — share your experience", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { showShare = true }, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.nymbrows.browser.R.drawable.ic_telegram), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text("Share my experience")
                }
                Spacer(Modifier.height(10.dp))
                Text("Filter lists derived from EasyList and EasyPrivacy (© The EasyList authors, GPLv3 / CC BY-SA 3.0).", fontSize = 12.sp, color = cs.onSurfaceVariant)
            }
        }
    }

    if (showShare) ShareExperienceDialog(c) { showShare = false }
    if (showClear) ClearDataDialog(onDismiss = { showClear = false }) { h, ck, ca -> c.clearData(h, ck, ca); showClear = false }
    if (showPicker) ColorPickerDialog(Color(s.accentColor), onDismiss = { showPicker = false }) {
        s.accentColor = it.toArgb(); s.dynamicColor = false; showPicker = false
    }
}

@Composable
private fun Section(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)) {
        Icon(icon, null, tint = cs.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, color = cs.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
    Column(
        Modifier.fillMaxWidth().clip(glassShape()).background(cs.surfaceContainer.copy(alpha = 0.8f))
            .border(0.8.dp, cs.outlineVariant.copy(alpha = 0.5f), glassShape()).padding(horizontal = 16.dp, vertical = 10.dp),
        content = content,
    )
}

@Composable
private fun Label(t: String) {
    Text(t, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun ClickRow(title: String, subtitle: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onClick() }.padding(vertical = 10.dp)) {
        Text(title, fontSize = 15.sp)
        if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, label ->
            SegmentedButton(selected = i == selected, onClick = { onSelect(i) }, shape = SegmentedButtonDefaults.itemShape(i, options.size)) {
                Text(label)
            }
        }
    }
}

@Composable
fun ClearDataDialog(onDismiss: () -> Unit, onClear: (Boolean, Boolean, Boolean) -> Unit) {
    var h by remember { mutableStateOf(true) }
    var ck by remember { mutableStateOf(true) }
    var ca by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear browsing data") },
        text = {
            Column {
                CheckRow("Browsing history", h) { h = it }
                CheckRow("Cookies and site data", ck) { ck = it }
                CheckRow("Cached images and files", ca) { ca = it }
            }
        },
        confirmButton = { TextButton(enabled = h || ck || ca, onClick = { onClear(h, ck, ca) }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange); Text(label)
    }
}

@Composable
fun ColorPickerDialog(initial: Color, onDismiss: () -> Unit, onPick: (Color) -> Unit) {
    val hsv = remember {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) }
    }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    var value by remember { mutableFloatStateOf(hsv[2]) }
    val color = Color.hsv(hue, sat, value)
    var hex by remember(color) { mutableStateOf(String.format("%06X", 0xFFFFFF and color.toArgb())) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom accent") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp)).background(color))
                Spacer(Modifier.height(12.dp))
                GradientSlider("Hue", hue, 0f..360f, Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) })) { hue = it }
                GradientSlider("Saturation", sat, 0f..1f, Brush.horizontalGradient(listOf(Color.hsv(hue, 0f, value), Color.hsv(hue, 1f, value)))) { sat = it }
                GradientSlider("Brightness", value, 0.15f..1f, Brush.horizontalGradient(listOf(Color.Black, Color.hsv(hue, sat, 1f)))) { value = it }
                OutlinedTextField(
                    hex, { t ->
                        hex = t.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                        if (hex.length == 6) {
                            val out = FloatArray(3)
                            android.graphics.Color.colorToHSV(android.graphics.Color.parseColor("#$hex"), out)
                            hue = out[0]; sat = out[1]; value = out[2].coerceAtLeast(0.15f)
                        }
                    },
                    prefix = { Text("#") }, label = { Text("Hex") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text("Use color") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun GradientSlider(label: String, v: Float, range: ClosedFloatingPointRange<Float>, brush: Brush, onChange: (Float) -> Unit) {
    Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Box(contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(brush))
        Slider(v, onChange, valueRange = range, colors = SliderDefaults.colors(
            activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
            thumbColor = Color.White,
        ))
    }
}

private const val INSTAGRAM_URL = "https://www.instagram.com/_vexo69/"
private const val TELEGRAM_URL = "https://t.me/NymBrows"
private val TELEGRAM_APPS = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus",
    "org.thunderdog.challegram", "tw.nekomimi.nekogram", "org.telegram.messenger.beta")

/** Opens the NymBrows Telegram group in a Telegram app when installed, otherwise in a new NymBrows tab. */
fun openTelegram(c: BrowserController, onBack: () -> Unit) {
    val act = c.activity
    val uri = android.net.Uri.parse(TELEGRAM_URL)
    val ok = TELEGRAM_APPS.any { pkg ->
        runCatching { act.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri).setPackage(pkg)); true }.getOrDefault(false)
    }
    if (!ok) { onBack(); c.newTab(TELEGRAM_URL) }
}

/** Opens the feedback Instagram profile in the Instagram app when installed, otherwise in a new browser tab. */
private fun openInstagram(c: BrowserController, onBack: () -> Unit) {
    val act = c.activity
    val appIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(INSTAGRAM_URL))
        .setPackage("com.instagram.android")
    val ok = runCatching { act.startActivity(appIntent); true }.getOrDefault(false)
    if (!ok) { onBack(); c.newTab(INSTAGRAM_URL) }
}


/** Offline (ML Kit) language packs: download / delete. */
@Composable
private fun OfflinePacks(c: BrowserController) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var packs by remember { mutableStateOf<Set<String>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var pick by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (busy == null) packs = com.nymbrows.browser.core.Translator.downloadedPacks() }
    Label("Offline language packs (about 30 MB each)")
    val p = packs
    if (p == null) Text("Checking…", fontSize = 12.sp, color = cs.onSurfaceVariant)
    else {
        if (p.isEmpty()) Text("None downloaded. Offline translation needs the page's language and your language.", fontSize = 12.sp, color = cs.onSurfaceVariant)
        p.sorted().forEach { code ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(com.nymbrows.browser.core.Langs.english(code), Modifier.weight(1f), fontSize = 14.sp)
                TextButton(enabled = busy == null, onClick = { busy = code; scope.launch { runCatching { com.nymbrows.browser.core.Translator.deletePack(code) }; busy = null } }) { Text("Delete") }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(enabled = busy == null, onClick = { pick = true }) {
            if (busy != null) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Downloading…") }
            else { Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Download a language") }
        }
    }
    if (pick) LanguagePicker("", { pick = false }) { code ->
        pick = false
        if (!com.nymbrows.browser.core.Translator.offlineSupported(code)) { c.show("Not available offline"); return@LanguagePicker }
        busy = code
        scope.launch {
            runCatching { com.nymbrows.browser.core.Translator.downloadPack(code) }
                .onSuccess { c.show("${com.nymbrows.browser.core.Langs.english(code)} ready for offline translation") }
                .onFailure { c.show("Download failed: ${it.message}") }
            busy = null
        }
    }
}

/** Simple userscripts: JavaScript run after a page loads on matching sites. */
@Composable
private fun UserScripts(c: BrowserController) {
    val s = c.settings
    val cs = MaterialTheme.colorScheme
    val list = remember(s.userScripts) {
        runCatching { org.json.JSONArray(s.userScripts) }.getOrDefault(org.json.JSONArray()).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    }
    var edit by remember { mutableStateOf<Int?>(null) } // -1 = new
    fun saveAll(l: List<org.json.JSONObject>) { s.userScripts = org.json.JSONArray(l).toString() }
    Text("Run your own JavaScript after pages load. Match: a site like example.com (includes subdomains), several separated by commas, or * for all.",
        fontSize = 12.sp, color = cs.onSurfaceVariant)
    list.forEachIndexed { i, o ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { edit = i }.padding(vertical = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text(o.optString("name").ifBlank { "Script ${i + 1}" }, fontSize = 15.sp)
                Text(o.optString("match"), fontSize = 12.sp, color = cs.onSurfaceVariant)
            }
            Switch(o.optBoolean("on", true), { on -> saveAll(list.mapIndexed { k, x -> if (k == i) org.json.JSONObject(x.toString()).put("on", on) else x }) })
        }
    }
    TextButton(onClick = { edit = -1 }) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add script") }
    edit?.let { idx ->
        val cur = list.getOrNull(idx)
        var name by remember(idx) { mutableStateOf(cur?.optString("name") ?: "") }
        var match by remember(idx) { mutableStateOf(cur?.optString("match") ?: "") }
        var code by remember(idx) { mutableStateOf(cur?.optString("code") ?: "") }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(if (cur == null) "New userscript" else "Edit userscript") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(match, { match = it }, label = { Text("Sites (example.com or *)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(code, { code = it }, label = { Text("JavaScript") }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 280.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                }
            },
            confirmButton = { TextButton(enabled = match.isNotBlank() && code.isNotBlank(), onClick = {
                val o = org.json.JSONObject().put("name", name.trim()).put("match", match.trim()).put("code", code).put("on", cur?.optBoolean("on", true) ?: true)
                saveAll(if (cur == null) list + o else list.mapIndexed { k, x -> if (k == idx) o else x }); edit = null
            }) { Text("Save") } },
            dismissButton = { Row {
                if (cur != null) TextButton(onClick = { saveAll(list.filterIndexed { k, _ -> k != idx }); edit = null }) { Text("Delete", color = cs.error) }
                TextButton(onClick = { edit = null }) { Text("Cancel") }
            } },
        )
    }
}
