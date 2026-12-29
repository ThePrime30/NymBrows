package com.nymbrows.browser.core

/**
 * Page scripts added in v1.5.3. None of them calls play() / load() or writes currentTime /
 * playbackRate on a page's content video; the only media writes are pause() when the user opens the
 * video in the NymBrows player, and the pre-roll ad skipper's writes on a recognised ad video.
 */
object Scripts153 {

    /**
     * Video watcher (document start, all frames). Reports when a large <video> plays (for the pill) and
     * measures every <video> on demand (window.__nymVideoList) so the app picks the one on screen at the
     * moment of a tap. For MSE players (Instagram, Facebook) it learns which files feed each element:
     * fetch / XHR / streamed bodies are tagged with their URL (by buffer identity, and by a small
     * fingerprint of length + first 256 + last 64 bytes for bodies the page copies), and
     * SourceBuffer.appendBuffer maps them to the MediaSource behind that element's blob: URL.
     * On Instagram / Facebook / Threads it also collects the renditions the page data lists (DASH MPD,
     * video_versions). Skipped hooks on YouTube (never downloadable). No timers, no MutationObserver.
     */
    val VIDEO_WATCH = """
        (function(){try{
          if(window.__nymVW||!window.NymBridge)return;window.__nymVW=1;
          var H=location.hostname;
          var YT=/(^|\.)(youtube\.com|youtube-nocookie\.com)$/.test(H);
          var META=/(^|\.)(instagram\.com|facebook\.com|fb\.com|threads\.net|threads\.com)$/.test(H);
          var cur=null,onVid=false,blobs=new Map(),tag=new WeakMap(),fpm=new Map();
          function fpPut(k,u){if(!k||!u)return;fpm.delete(k);fpm.set(k,u);if(fpm.size>600)fpm.delete(fpm.keys().next().value);}
          function hr(h,a,s,e){for(var i=s;i<e;i++){h^=a[i];h=Math.imul(h,16777619)>>>0;}return h;}
          function fp(u8){var n=u8.length;if(n<48)return '';var lim=Math.min(n,256);var h=hr(2166136261,u8,0,lim);h=hr(h,u8,Math.max(lim,n-64),n);return n+':'+h.toString(36);}
          var MEDIA=/\.(mp4|m4s|m4a|m4v|webm|mpd)(\?|$)|bytestart=|[?&]efg=/i;
          function isMedia(r){try{if(MEDIA.test(r.url||''))return true;var ct=(r.headers&&r.headers.get('content-type'))||'';return /^(video|audio)\//i.test(ct);}catch(e){return false;}}
          function u8of(d){return d instanceof ArrayBuffer?new Uint8Array(d):new Uint8Array(d.buffer,d.byteOffset||0,d.byteLength);}
          if(!YT){try{
            var rab=Response.prototype.arrayBuffer;
            Response.prototype.arrayBuffer=function(){var r=this,u=this.url,m=isMedia(this);return rab.call(this).then(function(b){try{if(u&&b&&m){tag.set(b,u);fpPut(fp(new Uint8Array(b)),u);}}catch(e){}return b;});};
            var bd=Object.getOwnPropertyDescriptor(Response.prototype,'body');
            if(META&&bd&&bd.get&&window.ReadableStream&&window.ReadableStreamDefaultReader){
              Object.defineProperty(Response.prototype,'body',{configurable:true,enumerable:bd.enumerable,get:function(){var s=bd.get.call(this);try{if(s&&!s.__nymU&&isMedia(this))s.__nymU=this.url;}catch(e){}return s;}});
              var gr=ReadableStream.prototype.getReader;
              ReadableStream.prototype.getReader=function(){var r=gr.apply(this,arguments);try{if(this.__nymU){r.__nymU=this.__nymU;r.__nymA={n:0,head:new Uint8Array(256),hn:0,tail:new Uint8Array(64),tn:0};}}catch(e){}return r;};
              var rd=ReadableStreamDefaultReader.prototype.read;
              var acc=function(a,u8){var L=u8.length;if(a.hn<256){var k=Math.min(256-a.hn,L);a.head.set(u8.subarray(0,k),a.hn);a.hn+=k;}
                if(L>=64){a.tail.set(u8.subarray(L-64));a.tn=64;}else{var t=new Uint8Array(64);var keep=Math.min(a.tn,64-L);t.set(a.tail.subarray(a.tn-keep,a.tn),0);t.set(u8,keep);a.tail=t;a.tn=keep+L;}a.n+=L;};
              var fin=function(r){var a=r.__nymA;if(!a||a.done)return;a.done=1;var n=a.n;if(n<48)return;var lim=Math.min(n,256);var h=hr(2166136261,a.head,0,lim);
                var cnt=n-Math.max(lim,n-64);h=hr(h,a.tail,a.tn-cnt,a.tn);fpPut(n+':'+h.toString(36),r.__nymU);};
              ReadableStreamDefaultReader.prototype.read=function(){var self=this;var p=rd.apply(this,arguments);if(!self.__nymU)return p;
                return p.then(function(res){try{if(res.done)fin(self);else if(res.value&&res.value.byteLength!=null){var u8=u8of(res.value);tag.set(u8.buffer,self.__nymU);fpPut(fp(u8),self.__nymU);acc(self.__nymA,u8);}}catch(e){}return res;});};
            }
            var xs=XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.send=function(){try{if(!this.__nymT){this.__nymT=1;this.addEventListener('load',function(){try{
              if(this.responseType==='arraybuffer'&&this.response&&MEDIA.test(this.responseURL||'')){tag.set(this.response,this.responseURL);fpPut(fp(new Uint8Array(this.response)),this.responseURL);}
              else if(META&&(this.responseType===''||this.responseType==='text'))scanText(this.responseText);}catch(e){}});}}catch(e){}return xs.apply(this,arguments);};
            var cou=URL.createObjectURL;
            URL.createObjectURL=function(o){var r=cou.apply(this,arguments);try{if(window.MediaSource&&o instanceof MediaSource){blobs.set(r,o);if(blobs.size>60)blobs.delete(blobs.keys().next().value);}}catch(e){}return r;};
            if(window.MediaSource){var asb=MediaSource.prototype.addSourceBuffer;
              MediaSource.prototype.addSourceBuffer=function(mime){var sb=asb.apply(this,arguments);try{sb.__nymMs=this;sb.__nymK=/^audio/i.test(String(mime||''))?'a':'v';if(!this.__nymS)this.__nymS={v:'',a:'',t:0};}catch(e){}return sb;};}
            if(window.SourceBuffer){var ab=SourceBuffer.prototype.appendBuffer;
              SourceBuffer.prototype.appendBuffer=function(d){try{var ms=this.__nymMs;if(ms&&d&&ms.__nymS){var u=tag.get(d.buffer||d)||tag.get(d);
                if(!u){u=fpm.get(fp(u8of(d)));}
                if(u){var S=ms.__nymS;if(S[this.__nymK]!==u){S[this.__nymK]=u;S.t=Date.now();}}}}catch(e){}return ab.apply(this,arguments);};}
          }catch(e){}}
          // ---- renditions the page lists (Instagram / Facebook / Threads)
          var seenM=new Set(),seenV=new Set();
          function scanText(t){try{if(!t||typeof t!=='string'||t.length<200)return;
              if(t.indexOf('MPD')>=0){var re=/(?:<|\\u003[cC])MPD[\s\S]*?(?:<|\\u003[cC])(?:\\\/|\/)MPD(?:>|\\u003[eE])/g,m,c=0;
                while((m=re.exec(t))&&c<40){c++;var s=m[0];if(s.indexOf('\\')>=0){try{s=JSON.parse('"'+s+'"');}catch(e){continue;}}
                  var k=s.length+':'+s.slice(-300);if(seenM.has(k))continue;seenM.add(k);if(seenM.size>300)break;try{NymBridge.onManifest(s,location.href);}catch(e){}}}
              if(t.indexOf('video_versions')>=0){var rv=/"video_versions"\s*:\s*(\[[^\]]*\])/g,n,c2=0;
                while((n=rv.exec(t))&&c2<60){c2++;var j=n[1];if(seenV.has(j))continue;seenV.add(j);try{NymBridge.onVersions(j);}catch(e){}}}
            }catch(e){}}
          if(META&&!YT){try{
            var rt=Response.prototype.text;
            Response.prototype.text=function(){return rt.call(this).then(function(s){scanText(s);return s;});};
            var rj=Response.prototype.json,jp=JSON.parse;
            Response.prototype.json=function(){var self=this;var ct='';try{ct=self.headers.get('content-type')||'';}catch(e){}
              if(/json|javascript|text/i.test(ct))return rt.call(self).then(function(s){scanText(s);return jp(s);});return rj.call(self);};
            document.addEventListener('DOMContentLoaded',function(){try{document.querySelectorAll('script[type="application/json"]').forEach(function(s){scanText(s.textContent);});}catch(e){}});
          }catch(e){}}
          // ---- per-element playback progress (for "advanced recently")
          document.addEventListener('timeupdate',function(e){var v=e.target;if(!v||v.tagName!=='VIDEO')return;if(v.__nymLt!==v.currentTime){v.__nymLt=v.currentTime;v.__nymAdv=Date.now();}},true);
          function geo(v){var r=v.getBoundingClientRect();var vw=innerWidth||1,vh=innerHeight||1;
            var w=Math.max(0,Math.min(r.right,vw)-Math.max(r.left,0)),h=Math.max(0,Math.min(r.bottom,vh)-Math.max(r.top,0));
            return {a:w*h,ratio:(w*h)/Math.max(1,r.width*r.height),cw:r.width,ch:r.height,cx:(Math.max(r.left,0)+Math.min(r.right,vw))/2,cy:(Math.max(r.top,0)+Math.min(r.bottom,vh))/2};}
          function hidden(v){try{if(v.checkVisibility)return !v.checkVisibility({opacityProperty:true,visibilityProperty:true});
            for(var e=v,n=0;e&&e.nodeType===1&&n<12;e=e.parentElement,n++){var cs=getComputedStyle(e);if(cs.display==='none'||cs.visibility==='hidden'||parseFloat(cs.opacity)<0.05)return true;}return false;}catch(e){return false;}}
          function occluded(v,g){try{if(g.a<=0)return false;var els=document.elementsFromPoint(g.cx,g.cy);for(var i=0;i<els.length&&i<30;i++){if(els[i].tagName==='VIDEO')return els[i]!==v;}return false;}catch(e){return false;}}
          function streams(v){var s=v.currentSrc||v.src||'';try{var ms=blobs.get(s);return ms&&ms.__nymS||null;}catch(e){return null;}}
          function info(v,i){var s=v.currentSrc||v.src||'';var g=geo(v);var st=streams(v);
            return {i:i,a:g.a,ratio:g.ratio,cw:g.cw,ch:g.ch,paused:!!v.paused,ended:!!v.ended,adv:v.__nymAdv?Date.now()-v.__nymAdv:-1,hid:hidden(v),occ:occluded(v,g),
              src:s,vurl:st?st.v:'',aurl:st?st.a:'',time:v.currentTime||0,dur:isFinite(v.duration)?v.duration:0,w:v.videoWidth||0,h:v.videoHeight||0,
              muted:!!v.muted,poster:v.poster||'',title:document.title||'',page:location.href};}
          var snap=[];
          window.__nymVideoList=function(){var vs=[].slice.call(document.querySelectorAll('video'),0,24);snap=vs;return JSON.stringify(vs.map(info));};
          function vis(v){var g=geo(v);return g.cw>=160&&g.ch>=90&&g.ratio>=0.5&&!hidden(v);}
          function report(v){var st=streams(v),s=v.currentSrc||v.src||'';
            try{NymBridge.onVideoPlaying(JSON.stringify({src:s,time:v.currentTime||0,dur:isFinite(v.duration)?v.duration:0,w:v.videoWidth||0,h:v.videoHeight||0,
              title:document.title||'',page:location.href,vurl:st?st.v:'',aurl:st?st.a:''}));}catch(x){}}
          document.addEventListener('playing',function(e){var v=e.target;if(!v||v.tagName!=='VIDEO'||!vis(v))return;cur=v;report(v);},true);
          function stopped(e){var v=e.target;if(v!==cur)return;setTimeout(function(){if(cur===v&&(v.paused||v.ended||!v.isConnected)){try{NymBridge.onVideoPaused();}catch(x){}}},1800);}
          document.addEventListener('pause',stopped,true);document.addEventListener('ended',stopped,true);document.addEventListener('emptied',stopped,true);
          document.addEventListener('loadedmetadata',function(e){var v=e.target;if(v&&(v.tagName==='VIDEO'||v.tagName==='AUDIO')){try{NymBridge.onMediaElement();}catch(x){}}},true);
          // SPA navigation (reel / post change): forget the element we reported.
          function nav(){cur=null;try{NymBridge.onVideoPaused();}catch(x){}}
          try{var ps=history.pushState,rs=history.replaceState;var lastP=location.pathname;
            history.pushState=function(){var r=ps.apply(this,arguments);if(location.pathname!==lastP){lastP=location.pathname;nav();}return r;};
            history.replaceState=function(){var r=rs.apply(this,arguments);if(location.pathname!==lastP){lastP=location.pathname;nav();}return r;};
            addEventListener('popstate',function(){if(location.pathname!==lastP){lastP=location.pathname;nav();}});}catch(e){}
          // Touch bookkeeping for the long-press menu and the element picker. The video-under-finger lookup
          // runs after the touch (never blocks it).
          document.addEventListener('touchstart',function(e){try{var t=e.touches[0];window.__nymLT=e.target;window.__nymLX=t.clientX;window.__nymLY=t.clientY;
              var x=t.clientX,y=t.clientY;setTimeout(function(){try{var v=false;var els=document.elementsFromPoint(x,y);
                for(var i=0;i<els.length&&i<12;i++){if(els[i].tagName==='VIDEO'){v=true;window.__nymLV=els[i];break;}}
                if(v!==onVid){onVid=v;NymBridge.onTouchVideo(v);}}catch(x){}},0);}catch(x){}},{capture:true,passive:true});
          window.__nymVideoPause=function(){try{document.querySelectorAll('video').forEach(function(v){if(!v.paused)v.pause();});}catch(e){}};
          window.__nymLongVideo=function(){var v=window.__nymLV;if(!v||!v.isConnected)return 'null';var vs=[].slice.call(document.querySelectorAll('video'),0,24);snap=vs;var i=vs.indexOf(v);return i<0?'null':JSON.stringify(info(v,i));};
          // A frame of the chosen video as a small JPEG (empty when the canvas is tainted).
          window.__nymFrame=function(i,mw){try{var v=snap[i];if(!v||!v.videoWidth)return '';var s=Math.min(1,(mw||360)/v.videoWidth);var c=document.createElement('canvas');
            c.width=Math.round(v.videoWidth*s);c.height=Math.round(v.videoHeight*s);c.getContext('2d').drawImage(v,0,0,c.width,c.height);return c.toDataURL('image/jpeg',0.72);}catch(e){return '';}};
          // Caption / title of the post that holds the chosen video.
          window.__nymCaption=function(i){try{var v=snap[i];var best='';
            if(v){var vh=innerHeight||800;for(var e=v.parentElement,n=0;e&&e!==document.body&&n<10;e=e.parentElement,n++){var r=e.getBoundingClientRect();if(r.height>vh*1.6)break;
              var l=e.querySelectorAll('h1,h2,span,div[dir="auto"],p');for(var k=0;k<l.length&&k<400;k++){var x=l[k];if(x.childElementCount>3||x.closest('button,a[role="link"] time,nav'))continue;
                var t=(x.innerText||'').replace(/\s+/g,' ').trim();if(t.length>best.length&&t.length>=8&&t.length<=600&&!/^[\d.,\sKkMm]+$/.test(t)&&!/^(follow|more|see translation|like|comment|share|reply)$/i.test(t))best=t;}
              if(best.length>=12)break;}}
            if(!best){var m=document.querySelector('meta[property="og:title"],meta[name="description"],meta[property="og:description"]');best=(m&&m.content)||document.title||'';}
            return best.replace(/\s*(…|\.\.\.)?\s*more$/i,'').slice(0,200);}catch(e){return document.title||'';}};
          window.__nymPosterOf=function(i){try{var v=snap[i];if(v&&v.poster)return v.poster;var m=document.querySelector('meta[property="og:image"]');return (m&&m.content)||'';}catch(e){return '';}};
        }catch(e){}})();
    """.trimIndent()

    /** Picks the target <video>: [index] into querySelectorAll('video') (as __nymVideoList numbers them), or the most visible one. */
    private fun pickJs(index: Int) = """
          var vs=[].slice.call(document.querySelectorAll('video'));if(!vs.length)return 'none';
          var best=null,IDX=$index;
          if(IDX>=0){best=vs[IDX]||null;}
          else{var vw=innerWidth||1,vh=innerHeight||1,ba=0;
            vs.forEach(function(v){var r=v.getBoundingClientRect();var w=Math.max(0,Math.min(r.right,vw)-Math.max(r.left,0)),h=Math.max(0,Math.min(r.bottom,vh)-Math.max(r.top,0));
              var a=w*h;if(!v.paused)a*=1.5;if(a>ba){ba=a;best=v;}});}
          if(!best)return 'none';
          var YT=/(^|\.)(youtube\.com|youtube-nocookie\.com)${'$'}/.test(location.hostname);
          var box=best.closest('#movie_player,.html5-video-player,.video-js,.jwplayer,.plyr,.vjs-player')||best;
          function fsBtn(){var q=YT?'.ytp-fullscreen-button,button.fullscreen-icon,.fullscreen-icon button,button[aria-label*="ull screen" i]'
              :'.vjs-fullscreen-control,.jw-icon-fullscreen,.plyr__control[data-plyr="fullscreen"],button[aria-label*="ullscreen" i],button[aria-label*="ull screen" i]';
            var root=YT?(best.closest('#player-container-id,#player,ytm-player,#movie_player,.html5-video-player')||document):box;
            return root.querySelector(q)||(YT?document.querySelector(q):null);}
    """

    /**
     * Step 1 of page fullscreen from a native tap (which carries no user activation): finds a spot where
     * a real (injected) tap gives the page a user gesture without side effects, in WebView pixels:
     *  - "btn": the player's own visible fullscreen button (desktop YouTube, video.js, JW, Plyr): the tap
     *    itself enters fullscreen through the site's own code;
     *  - "video": mobile YouTube's video surface near its left edge (a tap there only shows the controls);
     *  - "spot": a plain, non-interactive spot of the page outside the player.
     * Returns 'none' without a video, 'nospot' when no safe spot exists, 'already' when in fullscreen.
     * Marks the next ~900 ms as synthetic so the YouTube pause guard does not count it as the user's touch.
     */
    fun gesturePoint(index: Int) = """
        (function(){try{
          if(document.fullscreenElement||document.webkitFullscreenElement)return 'already';
          ${pickJs(index)}
          window.__nymSynth=Date.now()+900;
          var vv=window.visualViewport,sc=vv?vv.scale:1,ox=vv?vv.offsetLeft:0,oy=vv?vv.offsetTop:0,dpr=window.devicePixelRatio||1;
          var vw=innerWidth||1,vh=innerHeight||1;
          function out(m,x,y){return JSON.stringify({m:m,x:(x-ox)*sc*dpr,y:(y-oy)*sc*dpr});}
          var BAD='a,button,input,select,textarea,label,summary,video,audio,iframe,[role="button"],[role="link"],[role="menuitem"],[role="tab"],[role="slider"],[onclick],[tabindex],[contenteditable],[draggable="true"]';
          function inView(x,y){return x>4&&y>4&&x<vw-4&&y<vh-4;}
          var b=fsBtn();
          if(b){var r=b.getBoundingClientRect();var x=(r.left+r.right)/2,y=(r.top+r.bottom)/2;
            if(r.width>=12&&r.height>=12&&inView(x,y)){var cs=getComputedStyle(b);var e=document.elementFromPoint(x,y);
              if(cs.visibility!=='hidden'&&parseFloat(cs.opacity)>0.2&&e&&(e===b||b.contains(e))&&!/^m\./.test(location.hostname))return out('btn',x,y);}}
          if(YT){var r2=best.getBoundingClientRect();var pts=[[0.06,0.30],[0.06,0.62],[0.94,0.62]];
            for(var i=0;i<pts.length;i++){var px=r2.left+r2.width*pts[i][0],py=r2.top+r2.height*pts[i][1];if(!inView(px,py))continue;
              var el=document.elementFromPoint(px,py);if(!el||!box.contains(el))continue;
              var c=el.closest('a,button,input,[role="button"],[role="slider"]');if(c&&box.contains(c))continue;return out('video',px,py);}}
          var pb=box.getBoundingClientRect();
          for(var gy=0.20;gy<=0.95;gy+=0.075){for(var gx=0.08;gx<=0.92;gx+=0.14){var sx=vw*gx,sy=vh*gy;
            if(sx>=pb.left-8&&sx<=pb.right+8&&sy>=pb.top-8&&sy<=pb.bottom+8)continue;
            var t=document.elementFromPoint(sx,sy);if(!t||t===document.documentElement)continue;
            if(t.closest(BAD))continue;var ts=getComputedStyle(t);if(ts.cursor==='pointer')continue;
            return out('spot',sx,sy);}}
          window.__nymSynth=0;return 'nospot';
        }catch(e){return 'err';}})();
    """.trimIndent()

    /**
     * Step 2 of page fullscreen (inside the user activation the injected tap gave): presses the player's
     * own fullscreen button when it has one (YouTube's .ytp-fullscreen-button / the mobile player's
     * fullscreen control, video.js, JW, Plyr), returns 'nobtn' without one (the caller then uses [pageFullscreenRaw]). Never calls play().
     */
    fun pageFullscreen(index: Int) = """
        (function(){try{
          if(document.fullscreenElement||document.webkitFullscreenElement)return 'already';
          ${pickJs(index)}
          var b=fsBtn();
          if(b){try{b.click();}catch(e){}return 'button';}
          return 'nobtn';
        }catch(e){return 'err';}})();
    """.trimIndent()

    /**
     * Last resort: requestFullscreen on the target video's player box (used only when the site's own
     * fullscreen control did not open it).
     */
    fun pageFullscreenRaw(index: Int) = """
        (function(){try{
          window.__nymFsRaw=function(ix){try{
            if(document.fullscreenElement||document.webkitFullscreenElement)return;
            var vs=[].slice.call(document.querySelectorAll('video'));var best=ix>=0?vs[ix]:null;
            if(!best){var vw=innerWidth||1,vh=innerHeight||1,ba=0;vs.forEach(function(v){var r=v.getBoundingClientRect();var w=Math.max(0,Math.min(r.right,vw)-Math.max(r.left,0)),h=Math.max(0,Math.min(r.bottom,vh)-Math.max(r.top,0));var a=w*h;if(!v.paused)a*=1.5;if(a>ba){ba=a;best=v;}});}
            if(!best)return;var box=best.closest('#movie_player,.html5-video-player,.video-js,.jwplayer,.plyr,.vjs-player')||best;
            var f=box.requestFullscreen||box.webkitRequestFullscreen,t=box;if(!f){t=best;f=best.requestFullscreen||best.webkitRequestFullscreen||best.webkitEnterFullscreen;}
            if(f){var p=f.call(t);if(p&&p.catch)p.catch(function(){});}}catch(e){}};
          if(document.fullscreenElement||document.webkitFullscreenElement)return 'already';
          if(!document.querySelector('video'))return 'none';
          __nymFsRaw($index);return 'ok';
        }catch(e){return 'err';}})();
    """.trimIndent()

    /** Page fullscreen for the most visible video (kept for callers without a target). */
    val PAGE_FULLSCREEN get() = pageFullscreenRaw(-1)

    /** Width x height of the video in page fullscreen (or the most visible one), '' when unknown. */
    val FULLSCREEN_VIDEO_SIZE = "(function(){try{var e=document.fullscreenElement||document.webkitFullscreenElement;var v=null;" +
        "if(e){v=e.tagName==='VIDEO'?e:e.querySelector('video');}" +
        "if(!v||!v.videoWidth){var b=0;document.querySelectorAll('video').forEach(function(x){var r=x.getBoundingClientRect();var a=r.width*r.height*(x.paused?1:2);if(x.videoWidth&&a>b){b=a;v=x;}});}" +
        "return v&&v.videoWidth?v.videoWidth+'x'+v.videoHeight:'';}catch(x){return '';}})()"

    /**
     * Pre-roll video-ad skipper for general sites (never YouTube, never trusted / sign-in sites; on by
     * default whenever ad blocking is on, with a per-site off switch). An ad <video> is one inside an ad container (IMA / VAST / VPAID /
     * video.js-ads / JW Player ads / Brightcove / generic "preroll" boxes) or whose player carries an
     * ad-playing state class. It clicks a visible "Skip ad" button in that player; otherwise, for a
     * short (≤ 90 s) ad that is playing, seen on two checks in a row, it mutes it and jumps to its end
     * once. It never touches a paused video, a video outside such a container, or a video whose
     * player is not in an ad state, and it never calls play(). Checks run only while some video plays.
     */
    val VIDEO_AD_SKIP = """
        (function(){try{
          if(window.__nymVAS||/(^|\.)(youtube\.com|youtube-nocookie\.com)$/.test(location.hostname))return;window.__nymVAS=1;
          var AD_BOX=/(^|[\s_-])(ima-?ad|ima-ad-container|ad-?container|ad-?player|adplayer|ad-?overlay|video-?ad|videoads?|preroll|pre-roll|vast|vpaid|vmap|adsbox|ad-?break|adunit|instream|outstream|ad-?slot|ad-?wrapper|fw-ad|freewheel|spotx|springserve|teads|aniview|vidoomy|connatix|primis|ex-?co|ad-?video)([\s_-]|$)/i;
          var AD_STATE=/(^|\s)(vjs-ad-playing|vjs-ad-loading|ad-playing|ad-showing|ad-interrupting|jw-flag-ads|jw-flag-ads-vpaid|plyr--ad|bmpui-ad|is-ad|ads-active|ima-ad-playing|shaka-ad|ad-mode)(\s|$)/i;
          var SKIP_TXT=/^\s*(skip(\s+ad[s]?)?|skip\s*›|skip\s*>>|skip\s*(this\s+)?ad|close\s+ad)\s*[›»>]*\s*$/i;
          function cls(e){var c=e.className;return (typeof c==='string'?c:(c&&c.baseVal)||'')+' '+(e.id||'');}
          // Strong signals (an IMA / VAST / VPAID ad box, or the player's own ad state) allow ending the ad;
          // weak ones (generic "ad container" names) only allow pressing a visible Skip button.
          var STRONG=/(^|[\s_-])(ima-?ad|ima-ad-container|videoAdUi|vast|vpaid|vmap|preroll|pre-roll|fw-ad|freewheel|ad-?player|adplayer|jw-ads|vjs-ima)([\s_-]|$)/i;
          function adInfo(v){var box=null,state=false,strong=false;for(var e=v,n=0;e&&e!==document.body&&n<8;e=e.parentElement,n++){var c=cls(e);
              if(e!==v){var sg=STRONG.test(c);if(sg||AD_BOX.test(c)){if(!box)box=e;if(sg)strong=true;}}if(AD_STATE.test(c))state=true;}
            if(!box&&!state){var t=(v.getAttribute('title')||'')+' '+(v.getAttribute('aria-label')||'');if(/^\s*advertis/i.test(t)){box=v.parentElement;strong=true;}}
            return (box||state)?{box:box||v.parentElement,state:state,strong:strong||state}:null;}
          function visible(b){try{var r=b.getBoundingClientRect();if(r.width<8||r.height<8)return false;var cs=getComputedStyle(b);return cs.visibility!=='hidden'&&cs.display!=='none'&&parseFloat(cs.opacity)>0.1&&!b.disabled;}catch(e){return false;}}
          function skipIn(root){if(!root)return null;var l=root.querySelectorAll('button,[role="button"],a,div[class*="skip" i],span[class*="skip" i]');
            for(var i=0;i<l.length&&i<80;i++){var b=l[i];var t=(b.innerText||b.textContent||'').trim();var c=cls(b);
              if((SKIP_TXT.test(t)||/(^|[\s_-])skip(-?ad)?(-?button)?([\s_-]|$)/i.test(c))&&!/countdown|disabled|wait/i.test(c)&&visible(b))return b;}return null;}
          var seen=new WeakMap(),timer=0,idle=0;
          function tick(){try{
            if(document.visibilityState==='hidden')return;
            var any=false;document.querySelectorAll('video').forEach(function(v){
              if(v.paused||v.ended)return;any=true;
              var ad=adInfo(v);if(!ad){seen.delete(v);return;}
              var root=ad.box;for(var e=ad.box,n=0;e&&e!==document.body&&n<4;e=e.parentElement,n++)root=e;
              var s=skipIn(ad.box)||skipIn(root);if(s){s.click();return;}
              var d=v.duration;if(!isFinite(d)||d<=0||d>90)return;
              var src=v.currentSrc||v.src||'';var k=seen.get(v);
              if(!k||k.src!==src){seen.set(v,{src:src,n:1,done:false});return;}
              if(k.done)return;k.n++;if(k.n<2)return;
              if(ad.strong){k.done=true;try{v.muted=true;}catch(e){}try{if(d-v.currentTime>0.3)v.currentTime=Math.max(0,d-0.1);}catch(e){}}
            });
            if(!any){if(++idle>6){clearInterval(timer);timer=0;}}else idle=0;
          }catch(e){}}
          function start(){if(!timer){idle=0;timer=setInterval(tick,700);}}
          document.addEventListener('playing',function(e){if(e.target&&e.target.tagName==='VIDEO')start();},true);
        }catch(e){}})();
    """.trimIndent()

    /**
     * YouTube "never resume a video the user paused" guard (document start, YouTube only). A pause that
     * follows a real touch / click is remembered on that <video>; until the user touches the page again,
     * any play() call on the same source is refused with the standard NotAllowedError (the player then
     * simply stays paused). A new tap, or a different video, plays normally.
     */
    val YT_PAUSE_GUARD = """
        (function(){try{
          if(window.__nymYTP||window!==window.top)return;window.__nymYTP=1;
          // 1.5.3 (versionCode 13): a pause counts as the user's only when it follows a tap / click / key
          // within 800 ms (a scroll's touchstart no longer counts), and the next play() is refused only for
          // that same video source and only until the user's next tap. YouTube's own pauses (ad breaks,
          // buffering, source swaps) are never blocked.
          var gid=0,lastG=0;function g(){if(Date.now()<(window.__nymSynth||0))return;gid++;lastG=Date.now();}
          ['click','keydown'].forEach(function(t){addEventListener(t,g,{capture:true,passive:true});});
          document.addEventListener('pause',function(e){var v=e.target;if(!v||v.tagName!=='VIDEO')return;
            if(Date.now()-lastG<800&&!v.ended&&!v.seeking)v.__nymUP={g:gid,src:v.currentSrc||v.src||''};},true);
          document.addEventListener('emptied',function(e){var v=e.target;if(v&&v.tagName==='VIDEO')v.__nymUP=null;},true);
          var pl=HTMLMediaElement.prototype.play;
          HTMLMediaElement.prototype.play=function(){try{var u=this.__nymUP;if(u){
              if(gid===u.g&&(this.currentSrc||this.src||'')===u.src&&document.visibilityState==='visible')return Promise.reject(new DOMException('Paused by the user','NotAllowedError'));
              this.__nymUP=null;}}catch(e){}return pl.apply(this,arguments);};
        }catch(e){}})();
    """.trimIndent()

    /** CSS selectors of YouTube's "Open app" / "Open in YouTube app" prompts (mobile site). */
    val YT_OPEN_APP_SELECTORS = listOf(
        "ytm-app-promo-renderer", "ytm-mealbar-promo-renderer", ".mealbar-promo-renderer",
        "ytm-open-app-banner-renderer", ".open-app-button", "ytm-button-renderer.open-app-button",
        ".ytm-open-app-button", "a[href^='intent:']", "a[href^='vnd.youtube']",
    )

    /**
     * Hides YouTube's "Open app" prompts (document start, YouTube only). The style element is put on the
     * root element (there is no <head> yet at document start) and put back if the page removes it.
     */
    val YT_OPEN_APP_HIDE: String = run {
        val css = YT_OPEN_APP_SELECTORS.joinToString(",") + "{display:none!important;visibility:hidden!important}"
        """
        (function(){try{
          if(window.__nymYTO||window!==window.top)return;window.__nymYTO=1;
          var css="$css";
          function put(){try{var r=document.documentElement;if(!r)return;var s=document.getElementById('__nym_yto');
            if(!s){s=document.createElement('style');s.id='__nym_yto';s.textContent=css;(document.head||r).appendChild(s);}}catch(e){}}
          put();
          try{new MutationObserver(function(){if(!document.getElementById('__nym_yto'))put();}).observe(document,{childList:true,subtree:true});}catch(e){}
          document.addEventListener('DOMContentLoaded',put);
        }catch(e){}})();
        """.trimIndent()
    }
}
