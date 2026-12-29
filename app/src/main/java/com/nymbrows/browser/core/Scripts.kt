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

    // 1.5.3 (versionCode 13): the YouTube ad scriptlet was removed. It rewrote the player's data and sped up
    // its ads, and YouTube's player then stopped mid-video with "Something went wrong".

    /**
     * Keeps m.youtube.com's player pinned at the top of a watch page while the page scrolls, as in Chrome.
     *
     * YouTube decides "sticky player" itself (classes sticky-player on <html> and #player-container-id; the
     * container is then position:fixed under the top bar). For a 16:9 video it re-decides only on its own
     * events (resize, video data, player state) and only when one of its inputs changed: the player stays
     * pinned when the player is shorter than 60 % of the window. When that check runs while the player is
     * still in fullscreen (WebView fullscreen ends after the window has already been resized back, and an
     * orientation change can land before the player shrinks), the player is measured at full-screen height,
     * YouTube turns sticky off, and nothing later turns it back on: the player then scrolls away with the
     * page and the top of the screen shows the feed. A synthetic resize does not help (YouTube ignores
     * unchanged inputs).
     *
     * This keeper applies YouTube's own rule again when the layout has settled (after fullscreen changes,
     * resizes, orientation changes, navigation and, throttled, when a scroll starts): on a mobile-site watch
     * page where YouTube enabled the sticky player (ytm-app.sticky-player), in portrait, outside fullscreen,
     * with the player shorter than 60 % of the window, it restores the two classes YouTube itself toggles.
     * It never removes them, never changes styles or sizes, and does nothing while YouTube's state already
     * says sticky. Cost per scroll event: two class checks (at most every 250 ms).
     */
    val YT_STICKY_JS = """
          (function(){try{
            function fix(){try{
              if(document.fullscreenElement||document.webkitFullscreenElement)return;
              if(!/^\/watch/.test(location.pathname))return;
              var pc=document.getElementById('player-container-id'),root=document.documentElement;if(!pc||!root)return;
              if(pc.classList.contains('sticky-player')&&root.classList.contains('sticky-player'))return;
              var app=document.querySelector('ytm-app');if(!app||!app.classList.contains('sticky-player'))return;
              if(document.body&&document.body.classList.contains('page-shorts'))return;
              var pl=document.getElementById('player');if(!pl)return;
              var w=innerWidth,h=innerHeight;if(!w||!h||w>=h)return;
              var ph=pl.offsetHeight;if(!ph||ph>=h*0.6)return;
              pc.classList.add('sticky-player');root.classList.add('sticky-player');
            }catch(e){}}
            window.__nymYTSticky=fix;
            var t1=0,t2=0;function later(){clearTimeout(t1);clearTimeout(t2);t1=setTimeout(fix,350);t2=setTimeout(fix,1200);}
            ['fullscreenchange','webkitfullscreenchange'].forEach(function(e){document.addEventListener(e,later,true);});
            ['resize','orientationchange','yt-navigate-finish','state-navigateend','pageshow'].forEach(function(e){window.addEventListener(e,later,true);});
            var last=0;addEventListener('scroll',function(){var n=Date.now();if(n-last<250)return;last=n;fix();},{passive:true,capture:true});
          }catch(e){}})();
    """.trimIndent()

    /**
     * YouTube support (document start, YouTube only, independent of the ad blocker):
     *  - solid header / bottom bar: YouTube's frosted-glass (translucent, backdrop-filter) top bar drew blank
     *    or see-through while scrolling in WebView; it gets the page's own opaque base colour instead;
     *  - player error watchdog: when the player shows an error ("Something went wrong") the app is told once
     *    per video, and reloads the page once;
     *  - sticky player keeper (1.5.3, versionCode 14), see [YT_STICKY_JS].
     */
    val YOUTUBE_SUPPORT = """
        (function(){try{
          if(window.__nymYTS||window!==window.top)return;window.__nymYTS=1;
          var CSS='ytm-mobile-topbar-renderer,.mobile-topbar-header,#header-bar,header.mobile-topbar-header,ytm-pivot-bar-renderer,'+
            '#masthead-container,ytd-masthead,#masthead #background,#frosted-glass,tp-yt-app-header #background{'+
            'background-color:var(--yt-spec-base-background,#0f0f0f)!important;-webkit-backdrop-filter:none!important;backdrop-filter:none!important;opacity:1!important}'+
            '#frosted-glass{display:none!important}';
          // No <html> element can exist yet at document start: never let that stop the rest of this script.
          function style(){try{if(document.getElementById('__nym_yts'))return;var r=document.documentElement;if(!r)return;var s=document.createElement('style');s.id='__nym_yts';s.textContent=CSS;(document.head||r).appendChild(s);}catch(e){}}
          style();document.addEventListener('DOMContentLoaded',style);
          var sent='',seen=0;
          function check(){try{
            if(document.visibilityState==='hidden')return;
            if(!/\/(watch|shorts|embed|live)/.test(location.pathname)){seen=0;return;}
            var e=document.querySelector('.ytp-error,ytm-player-error-message-renderer,.player-error-message,.ytp-error-content');
            // v1.5.3: only a lasting error (two checks in a row) while no video is playing counts.
            if(!e||!e.getClientRects().length){seen=0;return;}
            var vids=document.querySelectorAll('video');for(var i=0;i<vids.length;i++){if(!vids[i].paused&&!vids[i].ended){seen=0;return;}}
            if(++seen<2)return;
            var key=location.pathname+location.search;if(sent===key)return;sent=key;
            var t=(e.innerText||e.textContent||'').trim().slice(0,200);
            if(window.NymBridge&&NymBridge.onPlayerError)NymBridge.onPlayerError(t);
          }catch(x){}}
          setInterval(check,1500);
          $YT_STICKY_JS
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

    /** Page fullscreen for the video on screen (v1.5.3: never calls play()). */
    val VIDEO_FULLSCREEN get() = Scripts153.PAGE_FULLSCREEN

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
