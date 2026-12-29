package com.nymbrows.browser

import com.nymbrows.browser.browser.BrowserController
import com.nymbrows.browser.core.OriginRules
import com.nymbrows.browser.core.Scripts
import com.nymbrows.browser.core.YouTubeAds
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** 1.5.3 (versionCode 14): YouTube ad pruning, ad-slot CSS and the sticky-player keeper. */
class YouTubeAdsTest {

    // ------------------------------------------------------------------ static checks (always run)

    @Test fun cosmeticSelectorsNeverMatchThePlayer() {
        val forbidden = listOf("player-container", "#player", "movie_player", "html5-video-player", "player-api", "player-size",
            "sticky", "ytm-app", "ytd-app", "video-stream", "ytm-watch", "ytd-watch", "#content{", "body", "html")
        for (sel in YouTubeAds.AD_SELECTORS) {
            for (f in forbidden) {
                // "#player-ads" is the desktop side-panel ad box (an id of its own), not the player.
                if (sel == "#player-ads" && f == "#player") continue
                assertFalse("$sel contains $f", sel.contains(f, ignoreCase = true))
            }
            assertTrue("$sel must name an ad element", Regex("ad|promo|pyv|statement|brand|companion|masthead", RegexOption.IGNORE_CASE).containsMatchIn(sel))
        }
        // One rule per selector: a selector the WebView can't parse (:has) only drops itself.
        assertEquals(YouTubeAds.AD_SELECTORS.size, YouTubeAds.AD_CSS.lines().size)
        YouTubeAds.AD_CSS.lines().forEach { assertTrue(it, it.endsWith("{display:none!important}")) }
    }

    @Test fun scriptletNeverDrivesThePlayerOrBlocksTheNetwork() {
        val s = YouTubeAds.SCRIPTLET
        for (bad in listOf("playbackRate", "currentTime", ".play(", "muted=", "fastSeek", "XMLHttpRequest.prototype.send", "window.fetch=", "location.reload"))
            assertFalse("scriptlet must not use $bad", s.contains(bad))
        assertTrue(s.contains("if(window.__nymYTA)return;window.__nymYTA=1;"))          // once per frame
        assertTrue(s.contains("JSON.parse=np"))
        assertTrue(s.contains("RP.text=") && s.contains("RP.json="))
        assertTrue(s.contains("'responseText'") && s.contains("'response'"))
        listOf("ytInitialPlayerResponse", "ytInitialData").forEach { assertTrue(s.contains("'$it'")) }
        // every hook sits in its own try/catch
        assertTrue(Regex("try\\{").findAll(s).count() >= 10)
        assertTrue(OriginRules.valid(BrowserController.YT_AD_ORIGINS))
    }

    @Test fun apiPatternCoversPlayerFeedsAndSearchOnly() {
        val re = Regex(YouTubeAds.API_RE)
        listOf("https://m.youtube.com/youtubei/v1/player?prettyPrint=false", "https://www.youtube.com/youtubei/v1/next?key=x",
            "https://m.youtube.com/youtubei/v1/browse", "https://www.youtube.com/youtubei/v1/search?x=1",
            "https://m.youtube.com/youtubei/v1/reel/reel_watch_sequence?x").forEach { assertTrue(it, re.containsMatchIn(it)) }
        listOf("https://m.youtube.com/youtubei/v1/log_event?x", "https://m.youtube.com/youtubei/v1/att/get",
            "https://rr1---sn-x.googlevideo.com/videoplayback?x", "https://m.youtube.com/youtubei/v1/player_ad_break")
            .forEach { assertFalse(it, re.containsMatchIn(it)) }
    }

    @Test fun markPatternFindsEveryAdKey() {
        val mark = Regex(YouTubeAds.MARK_RE)
        (YouTubeAds.AD_KEYS + YouTubeAds.AD_RENDERERS).forEach { assertTrue(it, mark.containsMatchIn("{\"$it\":{}}")) }
        assertFalse(mark.containsMatchIn("{\"videoDetails\":{\"title\":\"adPlacements in a title\"}}"))
    }

    @Test fun stickyKeeperOnlyRestoresYouTubesOwnClasses() {
        val k = Scripts.YT_STICKY_JS
        assertTrue(Scripts.YOUTUBE_SUPPORT.contains("window.__nymYTSticky=fix"))
        assertTrue(k.contains("classList.add('sticky-player')"))
        assertFalse(k.contains("classList.remove"))
        assertFalse(k.contains(".style"))
        assertTrue(k.contains("h*0.6"))                    // YouTube's own rule
        assertTrue(k.contains("fullscreenElement"))        // never while in fullscreen
        assertTrue(k.contains("{passive:true,capture:true}"))
    }

    // ------------------------------------------------------------------ pruning, run in a real JS engine when one is installed

    private fun node(): String? = listOf("/usr/bin/node", "/usr/local/bin/node", "/opt/homebrew/bin/node")
        .firstOrNull { File(it).canExecute() }

    /** Runs [YouTubeAds.PRUNE_CORE] + [body] in node and returns stdout (test skipped without node). */
    private fun js(body: String): String {
        val n = node(); Assume.assumeTrue("no JavaScript engine installed", n != null)
        val f = File.createTempFile("nymyt", ".js")
        try {
            f.writeText(YouTubeAds.PRUNE_CORE + "\n" + body)
            val p = ProcessBuilder(n, f.absolutePath).redirectErrorStream(true).start()
            assertTrue(p.waitFor(30, TimeUnit.SECONDS))
            val out = p.inputStream.bufferedReader().readText()
            assertEquals(out, 0, p.exitValue())
            return out.trim()
        } finally { f.delete() }
    }

    private val playerJson = JSONObject()
        .put("responseContext", JSONObject().put("visitorData", "x"))
        .put("playabilityStatus", JSONObject().put("status", "OK"))
        .put("streamingData", JSONObject().put("adaptiveFormats", JSONArray().put(JSONObject().put("itag", 137))))
        .put("videoDetails", JSONObject().put("videoId", "abc").put("title", "Not an adPlacements video"))
        .put("adPlacements", JSONArray().put(JSONObject().put("adPlacementRenderer", JSONObject())))
        .put("playerAds", JSONArray().put(JSONObject()))
        .put("adSlots", JSONArray().put(JSONObject()))
        .put("adBreakHeartbeatParams", "Q0FB")
        .toString()

    @Test fun prunesPlayerResponseAndKeepsEverythingElse() {
        val out = js("""
            var s=${JSONObject.quote(playerJson)};
            var t=NymYTPrune.pruneText(s);var o=JSON.parse(t);
            console.log(JSON.stringify({changed:t!==s,ad:('adPlacements' in o)||('playerAds' in o)||('adSlots' in o)||('adBreakHeartbeatParams' in o),
              itag:o.streamingData.adaptiveFormats[0].itag,title:o.videoDetails.title,status:o.playabilityStatus.status,ctx:!!o.responseContext}));
        """)
        val r = JSONObject(out)
        assertTrue(r.getBoolean("changed")); assertFalse(r.getBoolean("ad"))
        assertEquals(137, r.getInt("itag")); assertEquals("Not an adPlacements video", r.getString("title"))
        assertEquals("OK", r.getString("status")); assertTrue(r.getBoolean("ctx"))
    }

    @Test fun unchangedResponseIsReturnedByteForByte() {
        val clean = JSONObject(playerJson).apply { remove("adPlacements"); remove("playerAds"); remove("adSlots"); remove("adBreakHeartbeatParams") }.toString()
        // Spacing / key order of the original must survive when there is nothing to remove.
        val pretty = "{ \"responseContext\" : {},\n  \"videoDetails\": {\"title\": \"x\"} }"
        val out = js("""
            var a=${JSONObject.quote(clean)},b=${JSONObject.quote(pretty)},c='not json',d='';
            console.log([NymYTPrune.pruneText(a)===a,NymYTPrune.pruneText(b)===b,NymYTPrune.pruneText(c)===c,NymYTPrune.pruneText(d)===d].join(','));
        """)
        assertEquals("true,true,true,true", out)
    }

    @Test fun keepsXssiPrefixAndNeverReturnsEmpty() {
        val out = js("""
            var s=")]}'\n"+${JSONObject.quote(playerJson)};
            var t=NymYTPrune.pruneText(s);
            console.log(JSON.stringify({pre:t.slice(0,5)===")]}'\n",len:t.length>10,ok:!('adSlots' in JSON.parse(t.slice(5)))}));
            var broken='{"adPlacements":[1],';console.log(NymYTPrune.pruneText(broken)===broken);
        """)
        val lines = out.lines()
        val r = JSONObject(lines[0])
        assertTrue(r.getBoolean("pre")); assertTrue(r.getBoolean("len")); assertTrue(r.getBoolean("ok"))
        assertEquals("true", lines[1])
    }

    @Test fun prunesNestedPlayerResponseAndArrayResponses() {
        val out = js("""
            var o={responseContext:{},playerResponse:{adPlacements:[1],playerAds:[1],adSlots:[1],videoDetails:{videoId:'v'}}};
            var a=[{page:'watch',response:{responseContext:{},contents:{x:[{adSlotRenderer:{}},{videoRenderer:{videoId:'k'}}]}}},{playerResponse:{adPlacements:[1],streamingData:{}}}];
            var r1=NymYTPrune.prune(o),r2=NymYTPrune.prune(a);
            console.log(JSON.stringify({r1:r1,r2:r2,pr:Object.keys(o.playerResponse).join(),list:a[0].response.contents.x.length,first:Object.keys(a[0].response.contents.x[0])[0],p2:Object.keys(a[1].playerResponse).join()}));
        """)
        val r = JSONObject(out)
        assertTrue(r.getBoolean("r1")); assertTrue(r.getBoolean("r2"))
        assertEquals("videoDetails", r.getString("pr"))
        assertEquals(1, r.getInt("list")); assertEquals("videoRenderer", r.getString("first"))
        assertEquals("streamingData", r.getString("p2"))
    }

    @Test fun removesAdRenderersFromFeedsWatchNextAndSearch() {
        val out = js("""
            var browse={responseContext:{},contents:{singleColumnBrowseResultsRenderer:{tabs:[{tabRenderer:{content:{richGridRenderer:{contents:[
              {richItemRenderer:{content:{videoRenderer:{videoId:'a'}}}},
              {richItemRenderer:{content:{adSlotRenderer:{slotId:'1'}}}},
              {richSectionRenderer:{content:{statementBannerRenderer:{}}}},
              {richItemRenderer:{content:{videoRenderer:{videoId:'b'}}}},
              {continuationItemRenderer:{}}]}}}}]}}};
            var next={responseContext:{},contents:{singleColumnWatchNextResults:{results:{results:{contents:[
              {itemSectionRenderer:{contents:[{compactPromotedVideoRenderer:{}},{videoWithContextRenderer:{videoId:'c'}},{promotedSparklesWebRenderer:{}}]}},
              {itemSectionRenderer:{contents:[{adSlotRenderer:{}}]}}]}}}},
              engagementPanels:[{engagementPanelSectionListRenderer:{targetId:'engagement-panel-ads',content:{adsEngagementPanelContentRenderer:{}}}},
                {engagementPanelSectionListRenderer:{targetId:'engagement-panel-comments-section',content:{sectionListRenderer:{}}}}]};
            var search={responseContext:{},contents:{sectionListRenderer:{contents:[{itemSectionRenderer:{contents:[{searchPyvRenderer:{}},{videoRenderer:{videoId:'d'}},{inFeedAdLayoutRenderer:{}}]}}]}}};
            [browse,next,search].forEach(function(o){NymYTPrune.prune(o);});
            var g=browse.contents.singleColumnBrowseResultsRenderer.tabs[0].tabRenderer.content.richGridRenderer.contents;
            var n=next.contents.singleColumnWatchNextResults.results.results.contents;
            console.log(JSON.stringify({grid:g.map(function(i){return Object.keys(i)[0]+':'+(i.richItemRenderer?i.richItemRenderer.content.videoRenderer.videoId:'');}).join(),
              n0:n[0].itemSectionRenderer.contents.map(function(i){return Object.keys(i)[0];}).join(),n1:n[1].itemSectionRenderer.contents.length,
              panels:next.engagementPanels.map(function(p){return p.engagementPanelSectionListRenderer.targetId;}).join(),
              search:search.contents.sectionListRenderer.contents[0].itemSectionRenderer.contents.map(function(i){return Object.keys(i)[0];}).join()}));
        """)
        val r = JSONObject(out)
        assertEquals("richItemRenderer:a,richItemRenderer:b,continuationItemRenderer:", r.getString("grid"))
        assertEquals("videoWithContextRenderer", r.getString("n0"))
        assertEquals(0, r.getInt("n1"))
        assertEquals("engagement-panel-comments-section", r.getString("panels"))
        assertEquals("videoRenderer", r.getString("search"))
    }

    @Test fun leavesNonYouTubeObjectsAlone() {
        val out = js("""
            var o={adSlotRenderer:1,list:[{adSlotRenderer:{}}]};var arr=[{adSlotRenderer:{}}];
            console.log([NymYTPrune.prune(o),NymYTPrune.prune(arr),o.list.length,arr.length,NymYTPrune.prune(null),NymYTPrune.prune('x')].join(','));
        """)
        assertEquals("false,false,1,1,false,false", out)
    }

    @Test fun prunesALargeFeedQuickly() {
        val out = js("""
            var items=[];for(var i=0;i<4000;i++)items.push(i%10===0?{richItemRenderer:{content:{adSlotRenderer:{i:i}}}}:{richItemRenderer:{content:{videoRenderer:{videoId:'v'+i,title:{runs:[{text:'t'+i}]}}}}});
            var s=JSON.stringify({responseContext:{},contents:{richGridRenderer:{contents:items}}});
            var t0=Date.now();var t=NymYTPrune.pruneText(s);var ms=Date.now()-t0;
            console.log(JSON.stringify({ms:ms,n:JSON.parse(t).contents.richGridRenderer.contents.length,size:s.length}));
        """)
        val r = JSONObject(out)
        assertEquals(3600, r.getInt("n"))
        assertTrue("pruning ${r.getInt("size")} bytes took ${r.getInt("ms")} ms", r.getInt("ms") < 1500)
    }
}
