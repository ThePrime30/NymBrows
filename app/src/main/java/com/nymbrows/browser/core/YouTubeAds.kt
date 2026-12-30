package com.nymbrows.browser.core

/**
 * YouTube ad blocking (1.5.3, versionCode 14), done the way uBlock Origin does it on YouTube: the ads are
 * removed from YouTube's own data before the page or the player sees it, so YouTube's player simply has no ad
 * to play. Nothing is blocked on the network (the player, youtubei, googlevideo and ytimg requests all go
 * through untouched), and the player is never driven from outside: no playbackRate changes, no currentTime
 * seeking, no play() calls. The only player-side fallback is pressing YouTube's own visible Skip button while
 * the player is in its ad state.
 *
 * Parts of the document-start scriptlet ([SCRIPTLET]):
 *  - json-prune: JSON.parse, Response.prototype.json / text (fetch) and XMLHttpRequest responseText / response
 *    for /youtubei/v1/player|next|browse|search|reel… responses; ad fields (adPlacements, playerAds, adSlots,
 *    adBreakHeartbeatParams, also inside playerResponse) are deleted and ad renderers are removed from feeds.
 *    A response with nothing to remove is returned exactly as it came (same string); a changed one is
 *    re-serialised as valid JSON (with YouTube's ")]}'" prefix kept). Bodies are never emptied.
 *  - set-constant style setters for ytInitialPlayerResponse / ytInitialData / ytInitialReelWatchSequenceResponse
 *    (the page assigns them from inline scripts; a string value is passed through and pruned when parsed).
 *  - cosmetic hiding of leftover ad slots ([AD_SELECTORS]): ad elements only, never the player or its
 *    sticky container.
 *  - Skip-button fallback, once per second while the page is visible.
 * Every part is wrapped in try/catch and runs once per frame.
 */
object YouTubeAds {

    /** Top-level / playerResponse fields that carry the player's ads. */
    val AD_KEYS = listOf("adPlacements", "playerAds", "adSlots", "adBreakHeartbeatParams")

    /** Renderer names of ad items in YouTube's feeds, watch-next lists, search results and shelves. */
    val AD_RENDERERS = listOf(
        "adSlotRenderer", "promotedSparklesWebRenderer", "promotedSparklesTextSearchRenderer", "inFeedAdLayoutRenderer",
        "compactPromotedVideoRenderer", "compactPromotedItemRenderer", "promotedVideoRenderer", "displayAdRenderer",
        "statementBannerRenderer", "bannerPromoRenderer", "searchPyvRenderer", "companionAdRenderer",
        "actionCompanionAdRenderer", "adsEngagementPanelContentRenderer", "primetimePromoRenderer", "brandVideoShelfRenderer",
        "brandVideoSingletonRenderer", "mastheadAdRenderer", "videoMastheadAdV3Renderer", "promotedSparklesWebRendererV2",
    )

    /** Quick test for a response body that may hold ads (any ad field or ad renderer name as a JSON key). */
    val MARK_RE: String = "\"(" + (AD_KEYS + AD_RENDERERS).joinToString("|") + ")\""

    /** Responses the fetch / XHR hooks prune (path part of the URL). */
    const val API_RE = "/youtubei/v1/(player|next|browse|search|reel/reel_item_watch|reel/reel_watch_sequence|guide)(\\?|/|$)"

    /**
     * Leftover ad slots, hidden with CSS. Ad elements only: none of these can match the player
     * (#player, #movie_player, .html5-video-player), its sticky wrapper (#player-container-id /
     * .player-container) or any page layout container. One rule per selector, so a selector an older
     * WebView can't parse (:has) only drops itself.
     */
    val AD_SELECTORS = listOf(
        // mobile site (m.youtube.com)
        "ytm-promoted-sparkles-web-renderer", "ytm-promoted-sparkles-text-search-renderer", "ytm-promoted-video-renderer",
        "ytm-companion-ad-renderer", "ytm-companion-slot", "ad-slot-renderer", "ytm-ad-slot-renderer",
        "ytm-statement-banner-renderer", "ytm-brand-video-shelf-renderer", "ytm-brand-video-singleton-renderer",
        "ytm-search-pyv-renderer", "ytm-in-feed-ad-layout-renderer", "ytm-display-ad-renderer",
        "ytm-rich-item-renderer:has(> ad-slot-renderer)", "ytm-rich-item-renderer:has(> ytm-ad-slot-renderer)",
        "ytm-item-section-renderer:has(> lazy-list > ad-slot-renderer:only-child)",
        // desktop site (www.youtube.com, "Desktop site")
        "ytd-ad-slot-renderer", "ytd-in-feed-ad-layout-renderer", "ytd-promoted-sparkles-web-renderer",
        "ytd-promoted-sparkles-text-search-renderer", "ytd-promoted-video-renderer", "ytd-display-ad-renderer",
        "ytd-banner-promo-renderer", "ytd-statement-banner-renderer", "ytd-companion-slot-renderer",
        "ytd-action-companion-ad-renderer", "ytd-search-pyv-renderer", "ytd-brand-video-shelf-renderer",
        "ytd-brand-video-singleton-renderer", "ytd-primetime-promo-renderer", "#masthead-ad", "#player-ads",
        "ytd-rich-item-renderer:has(> #content > ytd-ad-slot-renderer)",
        "ytd-engagement-panel-section-list-renderer[target-id=\"engagement-panel-ads\"]",
        // in-player overlay banners (overlays inside the player, never the player itself)
        ".ytp-ad-overlay-container", ".ytp-ad-overlay-slot",
    )

    val AD_CSS: String = AD_SELECTORS.joinToString("\n") { "$it{display:none!important}" }

    /**
     * The pruning core as plain JavaScript (no DOM): defines `NymYTPrune` with `prune(obj)` (in place,
     * returns true when something was removed), `pruneText(str)` (the same string when nothing changed) and
     * `isApi(url)`. Shared by [SCRIPTLET] and the unit tests, which run it in a JS engine when one is available.
     */
    val PRUNE_CORE: String = """
        var NymYTPrune=(function(){
          var KEYS=${org.json.JSONArray(AD_KEYS)};
          var ADR={};${org.json.JSONArray(AD_RENDERERS)}.forEach(function(k){ADR[k]=1;});
          var API=new RegExp(${org.json.JSONObject.quote(API_RE)});
          var MARK=new RegExp(${org.json.JSONObject.quote(MARK_RE)});
          function isObj(o){return o!==null&&typeof o==='object';}
          function firstKey(o){for(var k in o){if(Object.prototype.hasOwnProperty.call(o,k))return k;}return '';}
          function adItem(it){if(!isObj(it)||Array.isArray(it))return false;var k=firstKey(it);if(!k)return false;
            if(ADR[k])return true;var v=it[k];
            if(k==='richItemRenderer'&&isObj(v)&&isObj(v.content)&&ADR[firstKey(v.content)])return true;
            if(k==='richSectionRenderer'&&isObj(v)&&isObj(v.content)&&ADR[firstKey(v.content)])return true;
            if(k==='engagementPanelSectionListRenderer'&&isObj(v)&&(v.targetId==='engagement-panel-ads'||v.panelIdentifier==='engagement-panel-ads'||(isObj(v.content)&&ADR[firstKey(v.content)])))return true;
            return false;}
          function dropKeys(o){var n=0;if(!isObj(o)||Array.isArray(o))return 0;
            for(var i=0;i<KEYS.length;i++){if(Object.prototype.hasOwnProperty.call(o,KEYS[i])){delete o[KEYS[i]];n++;}}
            if(isObj(o.playerResponse)){for(var j=0;j<KEYS.length;j++){if(Object.prototype.hasOwnProperty.call(o.playerResponse,KEYS[j])){delete o.playerResponse[KEYS[j]];n++;}}}
            return n;}
          function clean(o,d){var n=0;if(!isObj(o)||d>64)return 0;
            if(Array.isArray(o)){for(var i=o.length-1;i>=0;i--){var it=o[i];if(adItem(it)){o.splice(i,1);n++;continue;}if(isObj(it))n+=clean(it,d+1);}return n;}
            for(var k in o){if(!Object.prototype.hasOwnProperty.call(o,k))continue;var v=o[k];if(isObj(v))n+=clean(v,d+1);}
            return n;}
          function looksYT(o){return isObj(o)&&(o.responseContext!==undefined||o.playerResponse!==undefined||o.playabilityStatus!==undefined||
            o.adPlacements!==undefined||o.playerAds!==undefined||o.adSlots!==undefined||o.response!==undefined&&isObj(o.response)&&o.response.responseContext!==undefined);}
          function prune(o){try{
            if(Array.isArray(o)){var m=0;for(var i=0;i<o.length&&i<8;i++){if(looksYT(o[i]))m+=pruneOne(o[i]);}return m>0;}
            return looksYT(o)?pruneOne(o)>0:false;}catch(e){return false;}}
          function pruneOne(o){var n=dropKeys(o);if(isObj(o.response))n+=dropKeys(o.response)+clean(o.response,0);
            n+=clean(o,0);return n;}
          function pruneText(s,parse){try{
            if(typeof s!=='string'||s.length<2||!MARK.test(s))return s;
            var pre='',body=s;if(body.slice(0,4)===")]}'"){var nl=body.indexOf('\n');pre=nl>=0?body.slice(0,nl+1):")]}'";body=body.slice(pre.length);}
            var o=(parse||JSON.parse)(body);if(!isObj(o))return s;
            if(!prune(o))return s;
            var out=JSON.stringify(o);return (typeof out==='string'&&out.length)?pre+out:s;
          }catch(e){return s;}}
          function isApi(u){try{return API.test(String(u||''));}catch(e){return false;}}
          return {prune:prune,pruneText:pruneText,isApi:isApi,clean:clean,adItem:adItem};
        })();
    """.trimIndent()

    /** Document-start scriptlet for youtube.com / youtube-nocookie.com frames (see the object comment). */
    val SCRIPTLET: String = """
        (function(){try{
          // YouTube frames only (1.5.4): never hooks JSON / fetch / XHR anywhere else, whoever injects it.
          if(!/(^|\.)(youtube\.com|youtube-nocookie\.com)$/.test(String(location.hostname).toLowerCase()))return;
          if(window.__nymYTA)return;window.__nymYTA=1;
          $PRUNE_CORE
          var P=NymYTPrune;
          // ---- JSON.parse (also covers the inline ytInitialData = JSON.parse('…') and responses parsed from text)
          var jp=JSON.parse;
          try{var np=function parse(t,r){var o=jp.apply(this,arguments);try{if(o!==null&&typeof o==='object')P.prune(o);}catch(e){}return o;};
            JSON.parse=np;}catch(e){}
          // ---- fetch responses
          try{var RP=Response.prototype,rt=RP.text,rj=RP.json;
            RP.text=function(){var u=this.url;var p=rt.apply(this,arguments);if(!P.isApi(u))return p;
              return p.then(function(s){return P.pruneText(s,jp);});};
            RP.json=function(){var u=this.url;if(!P.isApi(u))return rj.apply(this,arguments);
              return rt.call(this).then(function(s){var t=P.pruneText(s,jp);if(t.slice(0,4)===")]}'"){var nl=t.indexOf('\n');t=nl>=0?t.slice(nl+1):t.slice(4);}return jp(t);});};
          }catch(e){}
          // ---- XMLHttpRequest responses
          try{var XP=XMLHttpRequest.prototype,xo=XP.open;
            XP.open=function(m,u){try{this.__nymYU=P.isApi(u);this.__nymYS=undefined;this.__nymYC=undefined;}catch(e){}return xo.apply(this,arguments);};
            var dT=Object.getOwnPropertyDescriptor(XP,'responseText'),dR=Object.getOwnPropertyDescriptor(XP,'response');
            var px=function(x,v){if(!x.__nymYU||x.readyState!==4||typeof v!=='string')return v;
              if(x.__nymYS===v)return x.__nymYC;var o=P.pruneText(v,jp);x.__nymYS=v;x.__nymYC=o;return o;};
            if(dT&&dT.get)Object.defineProperty(XP,'responseText',{configurable:true,enumerable:dT.enumerable,get:function(){return px(this,dT.get.call(this));}});
            if(dR&&dR.get)Object.defineProperty(XP,'response',{configurable:true,enumerable:dR.enumerable,get:function(){var v=dR.get.call(this);
              try{if(!this.__nymYU||this.readyState!==4)return v;var t=this.responseType;
                if(t===''||t==='text')return px(this,v);
                if(t==='json'&&v&&typeof v==='object'&&!v.__nymP){P.prune(v);try{Object.defineProperty(v,'__nymP',{value:1,enumerable:false});}catch(e){}}}catch(e){}
              return v;}});
          }catch(e){}
          // ---- initial page data (set-constant style setters; strings pass through and are pruned when parsed)
          ['ytInitialPlayerResponse','ytInitialData','ytInitialReelWatchSequenceResponse'].forEach(function(n){try{
            var cur=window[n];if(cur!==null&&typeof cur==='object')P.prune(cur);
            Object.defineProperty(window,n,{configurable:true,enumerable:true,get:function(){return cur;},
              set:function(v){try{if(v!==null&&typeof v==='object')P.prune(v);}catch(e){}cur=v;}});
          }catch(e){}});
          // ---- leftover ad slots (CSS only; never the player or its container)
          var CSS=${org.json.JSONObject.quote(AD_CSS)};
          function style(){try{if(document.getElementById('__nym_yta'))return;var r=document.documentElement;if(!r)return;
            var s=document.createElement('style');s.id='__nym_yta';s.textContent=CSS;(document.head||r).appendChild(s);}catch(e){}}
          style();document.addEventListener('DOMContentLoaded',style);
          ['yt-navigate-finish','state-navigateend'].forEach(function(e){window.addEventListener(e,style,true);});
          // ---- last resort: press YouTube's own Skip button when the player is in its ad state (no speed-up, no seeking)
          if(window===window.top){
            var SKIP='.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytp-ad-skip-button-container button,.ytm-skip-ad-button,button.ytp-ad-skip-button-slot';
            setInterval(function(){try{
              if(document.visibilityState==='hidden')return;
              var ad=document.querySelector('.html5-video-player.ad-showing,.html5-video-player.ad-interrupting');if(!ad)return;
              var b=ad.querySelector(SKIP);if(!b)return;var r=b.getBoundingClientRect();
              if(r.width>4&&r.height>4&&getComputedStyle(b).visibility!=='hidden')b.click();
            }catch(e){}},1000);
          }
        }catch(e){}})();
    """.trimIndent()
}
