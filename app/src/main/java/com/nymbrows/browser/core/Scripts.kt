package com.nymbrows.browser.core

import org.json.JSONObject

/** JavaScript snippets injected into pages. */
object Scripts {
    private fun q(s: String) = JSONObject.quote(s)

    fun cosmetic(css: String) = """
        (function(){try{
          if(document.getElementById('__nym_cosmetic'))return;
          var s=document.createElement('style');s.id='__nym_cosmetic';s.textContent=${q(css)};
          (document.head||document.documentElement).appendChild(s);
        }catch(e){}})();
    """.trimIndent()

    /** Appends CSS for generic #id/.class rules found on the page. */
    fun cosmeticAppend(css: String) = """
        (function(){try{
          var css=${q(css)};
          var go=function(){var s=document.createElement('style');s.className='__nym_generic';s.textContent=css;(document.head||document.documentElement).appendChild(s);};
          if(window.requestAnimationFrame)requestAnimationFrame(go);else go();
        }catch(e){}})();
    """.trimIndent()

    /**
     * Collects the ids/classes present on the page (and added later) and reports new ones to
     * NymBridge.cosmeticTokens, which answers with CSS for matching generic filters (uBO-style
     * "generic cosmetic filtering" without injecting 13k selectors into every page).
     */
    val COSMETIC_TOKENS = """
        (function(){try{
          if(window.__nymTok||!window.NymBridge)return;window.__nymTok=1;
          var seen=new Set(),pending=[],timer=0;
          function add(t){if(seen.size<8000&&!seen.has(t)){seen.add(t);pending.push(t);}}
          function el(n){if(n.id)add('#'+n.id);var c=n.classList;if(c)for(var i=0;i<c.length;i++)add('.'+c[i]);}
          function scan(root){el(root);var l=root.querySelectorAll?root.querySelectorAll('[id],[class]'):[];for(var i=0;i<l.length&&i<4000;i++)el(l[i]);}
          function flush(){timer=0;if(pending.length){var p=pending;pending=[];try{NymBridge.cosmeticTokens(JSON.stringify(p));}catch(e){}}}
          var idle=window.requestIdleCallback||function(f){return setTimeout(function(){f({timeRemaining:function(){return 8;}});},200);};
          var queue=[],idleId=0;
          function work(dl){idleId=0;while(queue.length&&dl.timeRemaining()>2){var n=queue.shift();if(n.isConnected)scan(n);}
            if(queue.length)idleId=idle(work,{timeout:2000});
            if(pending.length&&!timer)timer=setTimeout(flush,800);}
          scan(document.documentElement);flush();
          new MutationObserver(function(ms){for(var i=0;i<ms.length;i++){var a=ms[i].addedNodes;for(var j=0;j<a.length;j++)if(a[j].nodeType===1&&queue.length<2000)queue.push(a[j]);}
            if(queue.length&&!idleId)idleId=idle(work,{timeout:2000});}).observe(document.documentElement,{childList:true,subtree:true});
        }catch(e){}})();
    """.trimIndent()

    /**
     * YouTube ad scriptlet (document start, like uBlock/Brave): prunes ad fields from the player /
     * next / browse JSON (JSON.parse, fetch, XHR and ytInitialPlayerResponse), skips or fast-forwards
     * any ad that still plays, and hides ad renderers. Re-applies on SPA navigation.
     */
    val YOUTUBE_ADBLOCK = """
        (function(){try{
          if(window.__nymYT)return;window.__nymYT=1;
          var KEYS=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams','adBreakParams'];
          var AD_ITEM=/adSlotRenderer|promotedSparklesWebRenderer|promotedVideoRenderer|displayAdRenderer|inFeedAdLayoutRenderer|bannerPromoRenderer|statementBannerRenderer|companionAdRenderer|searchPyvRenderer|adSlotMetadata/;
          function prune(o){try{if(!o||typeof o!=='object')return o;
            for(var i=0;i<KEYS.length;i++)if(KEYS[i] in o)delete o[KEYS[i]];
            if(o.playerResponse)prune(o.playerResponse);
            if(o.playerConfig&&o.playerConfig.adRequestConfig)delete o.playerConfig.adRequestConfig;}catch(e){}return o;}
          function clean(o,d){if(!o||typeof o!=='object'||d>40)return;
            if(Array.isArray(o)){for(var i=o.length-1;i>=0;i--){var it=o[i];
                if(it&&typeof it==='object'){var k=Object.keys(it)[0];
                  if(k&&AD_ITEM.test(k)){o.splice(i,1);continue;}
                  var c=it.richItemRenderer&&it.richItemRenderer.content;if(c&&AD_ITEM.test(Object.keys(c)[0]||'')){o.splice(i,1);continue;}
                  var c2=it.itemSectionRenderer&&it.itemSectionRenderer.contents;
                  if(c2&&c2.length===1&&AD_ITEM.test(Object.keys(c2[0]||{})[0]||'')){o.splice(i,1);continue;}
                }
                clean(it,d+1);}return;}
            for(var key in o){if(key==='playerAds'||key==='adPlacements'||key==='adSlots'){delete o[key];continue;}var v=o[key];if(v&&typeof v==='object')clean(v,d+1);}}
          var jp=JSON.parse;
          JSON.parse=function(){var r=jp.apply(this,arguments);try{if(r&&typeof r==='object'&&(r.adPlacements||r.playerAds||r.adSlots||r.playerResponse))prune(r);}catch(e){}return r;};
          var ipr;try{Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,get:function(){return ipr;},set:function(v){ipr=prune(v);}});}catch(e){}
          var idata;try{Object.defineProperty(window,'ytInitialData',{configurable:true,get:function(){return idata;},set:function(v){try{clean(v,0);}catch(e){}idata=v;}});}catch(e){}
          var API=/\/youtubei\/v1\/(player|next|browse|search|reel|get_watch)/;
          var of=window.fetch;
          if(of)window.fetch=function(input,init){var url=typeof input==='string'?input:(input&&input.url)||'';var p=of.apply(this,arguments);
            if(!API.test(url))return p;
            return p.then(function(res){return res.clone().text().then(function(t){try{var j=jp(t);prune(j);clean(j,0);
              return new Response(JSON.stringify(j),{status:res.status,statusText:res.statusText,headers:res.headers});}catch(e){return res;}});});};
          var xo=XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open=function(m,u){this.__nymU=String(u||'');return xo.apply(this,arguments);};
          ['responseText','response'].forEach(function(prop){
            var d=Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype,prop);if(!d||!d.get)return;
            Object.defineProperty(XMLHttpRequest.prototype,prop,{configurable:true,get:function(){var v=d.get.call(this);
              if(this.__nymU&&API.test(this.__nymU)&&typeof v==='string'&&v){if(this.__nymC!==undefined&&this.__nymR===v)return this.__nymC;
                try{var j=jp(v);prune(j);clean(j,0);this.__nymR=v;this.__nymC=JSON.stringify(j);return this.__nymC;}catch(e){}}
              return v;}});});
          var CSS='ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-promoted-sparkles-web-renderer,ytd-promoted-video-renderer,ytd-display-ad-renderer,'+
            'ytd-banner-promo-renderer,ytd-statement-banner-renderer,ytd-companion-slot-renderer,ytd-action-companion-ad-renderer,ytd-player-legacy-desktop-watch-ads-renderer,'+
            'ytd-search-pyv-renderer,ytd-merch-shelf-renderer,#masthead-ad,#player-ads,#panels>ytd-engagement-panel-section-list-renderer[target-id="engagement-panel-ads"],'+
            'ytd-rich-item-renderer:has(ytd-ad-slot-renderer),ytd-rich-section-renderer:has(ytd-statement-banner-renderer),'+
            'ytm-promoted-sparkles-web-renderer,ytm-promoted-sparkles-text-search-renderer,ytm-promoted-video-renderer,ytm-companion-ad-renderer,ytm-companion-slot,'+
            'ad-slot-renderer,ytm-ad-slot-renderer,ytm-rich-item-renderer:has(ad-slot-renderer),ytm-item-section-renderer:has(ad-slot-renderer),ytm-paid-content-overlay-renderer,'+
            '.ytp-ad-overlay-container,.ytp-ad-overlay-slot,.ytp-ad-message-container,.ytp-paid-content-overlay,.ytp-featured-product,.ytp-suggested-action,'+
            'ytm-statement-banner-renderer,ytm-mealbar-promo-renderer,.ytd-mealbar-promo-renderer{display:none!important}';
          function style(){if(document.getElementById('__nym_yt'))return;var s=document.createElement('style');s.id='__nym_yt';s.textContent=CSS;(document.head||document.documentElement).appendChild(s);}
          style();
          var SKIP='.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytp-ad-skip-button-container button,.ytm-skip-ad-button,button[class*="skip-ad"],.ytp-ad-overlay-close-button';
          function tick(){try{
            var ad=document.querySelector('.ad-showing,.ad-interrupting');var v=document.querySelector('video');
            if(ad&&v){if(!v.__nymAd){v.__nymAd={m:v.muted,r:v.playbackRate};}v.muted=true;
              if(isFinite(v.duration)&&v.duration>0&&v.currentTime<v.duration-0.1)v.currentTime=v.duration-0.05;
              try{v.playbackRate=16;}catch(e){}}
            else if(v&&v.__nymAd){v.muted=v.__nymAd.m;try{v.playbackRate=v.__nymAd.r||1;}catch(e){}v.__nymAd=null;}
            var b=document.querySelector(SKIP);if(b){b.click();}
            if(!document.getElementById('__nym_yt'))style();
          }catch(e){}}
          setInterval(tick,300);
          ['yt-navigate-finish','yt-page-data-updated','state-navigateend','popstate'].forEach(function(e){window.addEventListener(e,function(){style();tick();},true);});
          document.addEventListener('DOMContentLoaded',function(){style();
            var tq=0;function soon(){if(tq)return;tq=setTimeout(function(){tq=0;tick();},120);}
            try{new MutationObserver(soon).observe(document.body,{attributes:true,attributeFilter:['class'],subtree:true});}catch(e){}});
        }catch(e){}})();
    """.trimIndent()

    /**
     * Pop-up / pop-under / click-jacking guard (document start, all sites unless shield is off).
     * window.open is only allowed right after a click on a real link/button, and only for same-site URLs
     * or the clicked link's own URL; blocked calls get a dummy window so scripts don't fall back to
     * redirects. Push-notification prompts are answered "denied". Invisible full-screen overlays
     * (transparent click-catchers, fixed cross-site iframes) are removed.
     */
    fun antiPopup(shieldOffHosts: Collection<String>) = """
        (function(){try{
          if(window.__nymPop)return;window.__nymPop=1;
          var off=${org.json.JSONArray(shieldOffHosts.toList())};var host=location.hostname.replace(/^www\./,'');
          for(var i=0;i<off.length;i++)if(host===off[i]||host.endsWith('.'+off[i]))return;
          function site(h){h=(h||'').replace(/^www\./,'');var p=h.split('.');return p.length>2&&p[p.length-2].length<=3?p.slice(-3).join('.'):p.slice(-2).join('.');}
          var mySite=site(location.hostname);
          var last={t:0,el:null};
          document.addEventListener('click',function(e){last={t:Date.now(),el:e.target};},true);
          document.addEventListener('touchend',function(e){last={t:Date.now(),el:e.target};},true);
          function dummy(){var w={closed:false,opener:null,close:function(){w.closed=true;},focus:function(){},blur:function(){},postMessage:function(){},
            document:{write:function(){},writeln:function(){},open:function(){},close:function(){},body:{}},location:{href:'about:blank',replace:function(){},assign:function(){}}};return w;}
          var ow=window.open;
          window.open=function(u){try{
            var url='';try{url=new URL(u||'about:blank',location.href).href;}catch(e){}
            var recent=Date.now()-last.t<1200;
            var a=last.el&&last.el.closest?last.el.closest('a[href],button,[role=button],input[type=submit],input[type=button]'):null;
            var same=false;try{same=site(new URL(url).hostname)===mySite;}catch(e){}
            var own=a&&a.href&&a.href===url;
            if(!(recent&&a&&(same||own))){try{NymBridge.onPopupBlocked(String(url));}catch(e){}return dummy();}
          }catch(e){return dummy();}
          return ow.apply(window,arguments);};
          try{if(window.Notification){Object.defineProperty(Notification,'permission',{get:function(){return 'denied';}});
            Notification.requestPermission=function(cb){if(typeof cb==='function')cb('denied');return Promise.resolve('denied');};}}catch(e){}
          try{if(navigator.permissions&&navigator.permissions.query){var pq=navigator.permissions.query.bind(navigator.permissions);
            navigator.permissions.query=function(d){if(d&&(d.name==='notifications'||d.name==='push'))return Promise.resolve({state:'denied',onchange:null});return pq(d);};}}catch(e){}
          function cross(src){try{return site(new URL(src,location.href).hostname)!==mySite;}catch(e){return false;}}
          // Only plain DIV/A/IFRAME children of <body> are candidates. Custom elements (ytm-app, ytd-*),
          // semantic layout (header/nav/main/...), dialogs and anything holding real content are never touched.
          var KEEP=/header|masthead|nav|menu|app|root|player|dialog|modal|drawer|sheet|toolbar|consent|cookie/i;
          var done=new WeakSet();
          function scan(){try{var W=innerWidth,H=innerHeight;if(!document.body)return;
            var l=document.body.children;
            for(var i=l.length-1;i>=0;i--){var el=l[i];var t=el.tagName;
              if(t!=='DIV'&&t!=='A'&&t!=='IFRAME')continue;
              if(done.has(el)||el.hasAttribute('role')||el.hasAttribute('aria-modal'))continue;
              if(KEEP.test(el.id||'')||KEEP.test(typeof el.className==='string'?el.className:''))continue;
              if(document.activeElement&&el.contains(document.activeElement))continue;
              var empty=t==='IFRAME'?false:(!(el.textContent||'').trim()&&el.childElementCount===0);
              var adCandidate=t==='IFRAME'?(el.src&&cross(el.src)):(t==='A'?(el.href&&cross(el.href)&&empty):empty);
              if(!adCandidate){done.add(el);continue;}
              var cs=getComputedStyle(el);if(cs.position!=='fixed'&&cs.position!=='absolute')continue;
              var z=parseInt(cs.zIndex,10)||0;if(z<100)continue;
              var r=el.getBoundingClientRect();if(r.width*r.height<W*H*0.45)continue;
              var bg=cs.backgroundColor;var clearBg=bg==='transparent'||/rgba\([^)]*,\s*0(\.0+)?\)$/.test(bg);
              var invisible=t!=='IFRAME'&&(parseFloat(cs.opacity)<0.05||(clearBg&&cs.backgroundImage==='none'));
              var adFrame=t==='IFRAME'&&cs.position==='fixed';
              var adLink=t==='A';
              if(invisible||adFrame||adLink)el.remove();}
          }catch(e){}}
          var idle=window.requestIdleCallback||function(f){return setTimeout(f,1);};
          var st=0;function sched(){if(!st)st=setTimeout(function(){idle(function(){st=0;scan();},{timeout:1500});},400);}
          document.addEventListener('DOMContentLoaded',function(){scan();
            try{new MutationObserver(sched).observe(document.body,{childList:true});}catch(e){}});
          window.addEventListener('load',scan);
          document.addEventListener('click',function(e){var el=e.target;
            if(el&&el.tagName==='A'&&el.parentElement===document.body){var cs=getComputedStyle(el);
              if((cs.position==='fixed'||cs.position==='absolute')&&!(el.innerText||'').trim()&&el.href&&cross(el.href)){e.preventDefault();e.stopPropagation();el.remove();}}},true);
        }catch(e){}})();
    """.trimIndent()

    val NIGHT_ON = """
        (function(){try{
          if(document.getElementById('__nym_night'))return;
          var bg=getComputedStyle(document.body||document.documentElement).backgroundColor;
          var m=bg.match(/\d+/g);
          if(m&&m.length>=3){var a=m.length>3?parseFloat(m[3]):1;var l=(0.299*m[0]+0.587*m[1]+0.114*m[2]);
            if(a>0.5&&l<90)return;}
          var s=document.createElement('style');s.id='__nym_night';
          s.textContent='html{filter:invert(0.92) hue-rotate(180deg)!important;background:#fff!important}'+
            'img,video,picture,canvas,iframe,svg image,[style*="background-image"]{filter:invert(1) hue-rotate(180deg)!important}';
          (document.head||document.documentElement).appendChild(s);
        }catch(e){}})();
    """.trimIndent()

    val NIGHT_OFF = "(function(){var s=document.getElementById('__nym_night');if(s)s.remove();})();"

    /** Finds direct media URLs (video/audio elements & links to media files) and reports them via NymBridge. */
    val MEDIA_SCAN = """
        (function(){try{
          var out={};var ext=/\.(mp4|webm|m4v|mov|mkv|3gp|mp3|m4a|aac|ogg|oga|opus|wav|flac)(\?|#|$)/i;
          function add(u,kind,title,q){if(!u||u.indexOf('blob:')===0||u.indexOf('data:')===0)return;
            try{u=new URL(u,location.href).href;}catch(e){return;}
            if(/googlevideo\.com|youtube\.com|youtu\.be|netflix|primevideo|disneyplus|hulu/i.test(u))return;
            var o=out[u]||{url:u,kind:kind,title:title||document.title,quality:''};if(q&&!o.quality)o.quality=String(q);out[u]=o;}
          document.querySelectorAll('video,audio').forEach(function(m){
            var k=m.tagName.toLowerCase();var h=(k==='video'&&m.videoHeight)?m.videoHeight+'p':'';
            add(m.currentSrc||m.src,k,m.title,h);
            m.querySelectorAll('source').forEach(function(s){var q=s.getAttribute('label')||s.getAttribute('res')||s.getAttribute('size')||s.getAttribute('data-quality')||'';
              if(/^\d{3,4}$/.test(q))q=q+'p';add(s.src,k,m.title,q||((s.src===m.currentSrc)?h:''));});});
          document.querySelectorAll('a[href]').forEach(function(a){if(ext.test(a.href))add(a.href,/\.(mp3|m4a|aac|ogg|oga|opus|wav|flac)/i.test(a.href)?'audio':'video',(a.textContent||'').trim().slice(0,80));});
          var arr=Object.keys(out).map(function(k){return out[k];});
          if(window.NymBridge)NymBridge.onMedia(JSON.stringify(arr));
        }catch(e){}})();
    """.trimIndent()

    /** Plays the first page video in fullscreen so the activity can float it (PiP). */
    val VIDEO_FULLSCREEN = """
        (function(){try{
          var vs=[].slice.call(document.querySelectorAll('video'));
          if(!vs.length)return 'none';
          vs.sort(function(a,b){return (b.clientWidth*b.clientHeight)-(a.clientWidth*a.clientHeight);});
          var v=vs.find(function(x){return !x.paused;})||vs[0];
          try{v.play();}catch(e){}
          var r=v.requestFullscreen||v.webkitRequestFullscreen||v.webkitEnterFullscreen;
          if(r){r.call(v);return 'ok';}return 'nofs';
        }catch(e){return 'err';}})();
    """.trimIndent()

    val HAS_PLAYING_VIDEO = "(function(){return [].some.call(document.querySelectorAll('video'),function(v){return !v.paused&&!v.ended;});})();"

    /** Lightweight readability: picks the densest text container and returns clean HTML. */
    val READER_EXTRACT = """
        (function(){try{
          var best=null,bestScore=0;
          document.querySelectorAll('article,main,section,div').forEach(function(el){
            var ps=el.querySelectorAll(':scope > p, :scope > div > p');var score=0;
            ps.forEach(function(p){var t=p.textContent.trim();if(t.length>60)score+=t.length;});
            if(el.tagName==='ARTICLE')score*=1.5;
            if(score>bestScore){bestScore=score;best=el;}});
          if(!best||bestScore<400)best=document.querySelector('article')||document.body;
          var allowed={P:1,H1:1,H2:1,H3:1,H4:1,UL:1,OL:1,LI:1,BLOCKQUOTE:1,PRE:1,IMG:1,FIGURE:1,FIGCAPTION:1,TABLE:1,TR:1,TD:1,TH:1,TBODY:1,THEAD:1};
          var html='';
          best.querySelectorAll('p,h1,h2,h3,h4,ul,ol,blockquote,pre,img,figure,table').forEach(function(n){
            if(n.closest('nav,footer,aside,form,header .menu'))return;
            if(n.parentElement&&n.parentElement.closest('ul,ol,blockquote,figure,table')&&n.tagName!=='IMG')return;
            if(n.tagName==='IMG'){var s=n.currentSrc||n.src||n.getAttribute('data-src');if(s&&!n.closest('figure'))html+='<img src="'+s+'">';return;}
            if(n.tagName==='FIGURE'){var im=n.querySelector('img');if(im){html+='<figure><img src="'+(im.currentSrc||im.src)+'">'+(n.querySelector('figcaption')?'<figcaption>'+n.querySelector('figcaption').textContent+'</figcaption>':'')+'</figure>';}return;}
            var t=n.textContent.trim();if(!t)return;
            var c=n.cloneNode(true);c.querySelectorAll('script,style,iframe,button,svg,form').forEach(function(x){x.remove();});
            c.querySelectorAll('*').forEach(function(x){for(var i=x.attributes.length-1;i>=0;i--){var a=x.attributes[i].name;if(a!=='href'&&a!=='src')x.removeAttribute(a);}});
            html+='<'+n.tagName.toLowerCase()+'>'+c.innerHTML+'</'+n.tagName.toLowerCase()+'>';});
          var title=(document.querySelector('h1')||{}).textContent||document.title;
          var site=location.hostname.replace(/^www\./,'');
          return JSON.stringify({title:title.trim(),site:site,html:html});
        }catch(e){return JSON.stringify({title:document.title,site:location.hostname,html:'',err:String(e)});}})();
    """.trimIndent()

    fun readerHtml(title: String, site: String, body: String, dark: Boolean, accent: String, sans: Boolean = false): String {
        val font = if (sans) "system-ui,Roboto,'Noto Sans','Noto Sans Bengali',sans-serif" else "Georgia,'Noto Serif','Noto Serif Bengali',serif"
        val bg = if (dark) "#121214" else "#faf8f3"
        val fg = if (dark) "#e7e5e0" else "#1e1d1b"
        val sub = if (dark) "#9a978f" else "#6b6860"
        return """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
            body{background:$bg;color:$fg;font:19px/1.7 $font;margin:0 auto;padding:28px 22px 110px;max-width:720px;word-wrap:break-word}
            p{margin:0 0 1.05em}
            .site{color:$accent;font:600 13px/1.2 sans-serif;letter-spacing:.08em;text-transform:uppercase;margin-top:56px}
            h1.t{font:700 30px/1.2 sans-serif;margin:.4em 0 1em}
            img{max-width:100%;height:auto;border-radius:14px;margin:12px 0}
            figcaption{color:$sub;font-size:14px}
            a{color:$accent} pre{white-space:pre-wrap;font-size:14px}
            blockquote{border-left:3px solid $accent;margin:1em 0;padding-left:1em;color:$sub}
            h2,h3,h4{font-family:sans-serif;line-height:1.3}
            table{border-collapse:collapse;font-size:15px} td,th{border:1px solid $sub;padding:4px 8px}
            </style></head><body><div class="site">${escape(site)}</div><h1 class="t">${escape(title)}</h1>$body</body></html>"""
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** Sends Global Privacy Control / DNT signals to page scripts. */
    val DNT = "(function(){try{Object.defineProperty(navigator,'doNotTrack',{get:function(){return '1';}});Object.defineProperty(navigator,'globalPrivacyControl',{get:function(){return true;}});}catch(e){}})();"
}
