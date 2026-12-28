package com.nymbrows.browser.core

import org.json.JSONArray
import org.json.JSONObject

/** Page scripts added in v1.4: page colours, bottom spacer, video watcher, translator, fingerprint shield, element picker. */
object Scripts14 {
    private fun q(s: String) = JSONObject.quote(s)

    /**
     * Pure black websites (v1.5.2). A page that is already dark (its own dark mode) gets a true #000
     * background on <html>, <body> and its large near-black layout containers; a light page is turned
     * black with a colour-matrix inversion (images and video are inverted back). One pass per load or
     * navigation: no observers, no timers.
     */
    val PURE_BLACK_ON = """
        (function(){try{
          var d=document,root=d.documentElement;if(!root)return;
          function lum(c){var m=String(c||'').match(/[\d.]+/g);if(!m||m.length<3)return null;var a=m.length>3?parseFloat(m[3]):1;if(a<0.5)return null;
            return 0.2126*m[0]+0.7152*m[1]+0.0722*m[2];}
          function css(id,t){var s=d.getElementById(id);if(!s){s=d.createElement('style');s.id=id;(d.head||root).appendChild(s);}if(s.textContent!==t)s.textContent=t;}
          function drop(id){var s=d.getElementById(id);if(s)s.remove();}
          if(!d.body)return;
          var inv=!!d.getElementById('__nym_pb_inv');
          var b=lum(getComputedStyle(d.body).backgroundColor);if(b==null)b=lum(getComputedStyle(root).backgroundColor);
          var sch=getComputedStyle(root).colorScheme||'';
          var dark=b!=null?b<90:(/dark/.test(sch));
          if(inv&&!dark){return;}
          if(dark){drop('__nym_pb_inv');
            css('__nym_pb','html,body{background-color:#000!important}.__nymBlk{background-color:#000!important}');
            var l=d.querySelectorAll('body>*,body>*>*,body>*>*>*,body>*>*>*>*,header,nav,main,footer,[role=banner],[role=navigation],[role=main]');
            var W=innerWidth||1;
            for(var i=0;i<l.length&&i<700;i++){var e=l[i];if(e.classList.contains('__nymBlk'))continue;var t=e.tagName;
              if(t==='IMG'||t==='VIDEO'||t==='CANVAS'||t==='IFRAME'||t==='SCRIPT'||t==='STYLE')continue;
              var v=lum(getComputedStyle(e).backgroundColor);if(v==null||v>=48)continue;
              if(e.offsetWidth>=W*0.6)e.classList.add('__nymBlk');}
          }else{drop('__nym_pb');
            css('__nym_pb_inv','html{filter:invert(1) hue-rotate(180deg)!important;background-color:#fff!important}'+
              'img,video,picture,canvas,iframe,embed,object,svg image,[style*="background-image"]{filter:invert(1) hue-rotate(180deg)!important}');}
        }catch(e){}})();
    """.trimIndent()

    val PURE_BLACK_OFF = """
        (function(){try{['__nym_pb','__nym_pb_inv'].forEach(function(id){var s=document.getElementById(id);if(s)s.remove();});
          document.querySelectorAll('.__nymBlk').forEach(function(e){e.classList.remove('__nymBlk');});}catch(e){}})();
    """.trimIndent()

    /**
     * Reports the colour at the very top of the page (for the status-bar strip) and at the bottom
     * (for navigation-bar icon contrast). Prefers the sampled element background, then <meta theme-color>,
     * then body/html background. Re-checks after scrolling stops, on resize and when the theme changes.
     */
    val PAGE_COLORS = """
        (function(){try{
          if(window.__nymCol){window.__nymCol();return;}
          if(!window.NymBridge)return;
          var cv=document.createElement('canvas').getContext('2d');
          function parse(c){if(!c)return null;c=String(c);var m=c.match(/rgba?\(([^)]+)\)/);
            if(m){var p=m[1].split(/[,\s\/]+/).filter(function(x){return x!=='';}).map(parseFloat);return {r:p[0],g:p[1],b:p[2],a:p.length>3?p[3]:1};}
            if(c[0]==='#'&&c.length===7)return {r:parseInt(c.substr(1,2),16),g:parseInt(c.substr(3,2),16),b:parseInt(c.substr(5,2),16),a:1};return null;}
          function norm(c){try{cv.fillStyle='#010203';cv.fillStyle=c;var v=cv.fillStyle;if(v==='#010203'&&c.trim().toLowerCase()!=='#010203')return null;return parse(v);}catch(e){return null;}}
          function hex(o){return '#'+[o.r,o.g,o.b].map(function(x){x=Math.max(0,Math.min(255,Math.round(x)));return (x<16?'0':'')+x.toString(16);}).join('');}
          function bgAt(x,y){if(!document.elementsFromPoint)return null;var els=document.elementsFromPoint(x,y);
            for(var i=0;i<els.length&&i<25;i++){var e=els[i];if(e.id==='__nym_spacer')continue;var cs=getComputedStyle(e);
              if(cs.visibility==='hidden'||parseFloat(cs.opacity)<0.5)continue;if((cs.backdropFilter&&cs.backdropFilter!=='none')||(cs.webkitBackdropFilter&&cs.webkitBackdropFilter!=='none'))continue;var p=parse(cs.backgroundColor);if(p&&p.a>=0.9)return p;}
            return null;}
          function meta(){var ms=document.querySelectorAll('meta[name="theme-color"]');for(var i=0;i<ms.length;i++){var md=ms[i].getAttribute('media');
              if(!md||matchMedia(md).matches){var c=norm(ms[i].getAttribute('content')||'');if(c&&c.a>=0.5)return c;}}return null;}
          function base(){var b=document.body&&parse(getComputedStyle(document.body).backgroundColor);if(b&&b.a>=0.5)return b;
            var h=parse(getComputedStyle(document.documentElement).backgroundColor);if(h&&h.a>=0.5)return h;
            var sch=getComputedStyle(document.documentElement).colorScheme||'';
            var dark=/dark/.test(sch)&&(!/light/.test(sch)||matchMedia('(prefers-color-scheme: dark)').matches);
            return dark?{r:18,g:18,b:18,a:1}:{r:255,g:255,b:255,a:1};}
          var last='',t=0;
          function run(){t=0;try{var w=innerWidth,h=innerHeight;if(!w||!h)return;
            var top=bgAt(w/2,1)||bgAt(w*0.2,3)||meta()||base();
            var bot=bgAt(w/2,h-2)||base();
            var k=hex(top)+hex(bot);if(k!==last){last=k;NymBridge.onPageColors(hex(top),hex(bot));}}catch(e){}}
          function soon(d){if(t)clearTimeout(t);t=setTimeout(run,d);}
          window.__nymCol=function(){soon(40);};
          addEventListener('scroll',function(){soon(260);},{passive:true,capture:true});
          addEventListener('resize',function(){soon(250);});
          try{matchMedia('(prefers-color-scheme: dark)').addEventListener('change',function(){soon(200);});}catch(e){}
          try{new MutationObserver(function(){soon(500);}).observe(document.head||document.documentElement,{subtree:true,childList:true,attributes:true,attributeFilter:['content']});}catch(e){}
          try{var mo=new MutationObserver(function(){soon(400);});mo.observe(document.documentElement,{attributes:true,attributeFilter:['class','style','dark','data-theme']});
            if(document.body)mo.observe(document.body,{attributes:true,attributeFilter:['class','style']});}catch(e){}
          run();
        }catch(e){}})();
    """.trimIndent()

    /**
     * Gives the page room at its end for the floating bottom controls: an invisible spacer appended to
     * <body>. Skipped (and removed) when the page has its own fixed/sticky bottom bar; the app then hides
     * its floating controls while scrolling down instead. Reports which case applies.
     */
    fun spacer(dp: Int) = """
        (function(H){try{
          var d=document;if(!d.body||!window.NymBridge)return;
          function fixedBottom(){var w=innerWidth,h=innerHeight;var xs=[w*0.15,w*0.5,w*0.85];
            for(var i=0;i<xs.length;i++){var els=d.elementsFromPoint(xs[i],h-3);
              for(var j=0;j<els.length&&j<10;j++){var e=els[j];if(e===d.body||e===d.documentElement)break;
                for(var a=e,n=0;a&&a!==d.body&&a!==d.documentElement&&n<12;a=a.parentElement,n++){var p=getComputedStyle(a).position;
                  if(p==='fixed'||p==='sticky'){var r=a.getBoundingClientRect();if(r.bottom>=h-6&&r.height>18&&r.height<h*0.5)return true;}}}}
            return false;}
          var fb=fixedBottom();var s=d.getElementById('__nym_spacer');
          if(fb){if(s)s.remove();}
          else{if(!s){s=d.createElement('div');s.id='__nym_spacer';s.setAttribute('aria-hidden','true');
              s.style.cssText='display:block!important;clear:both;width:1px;pointer-events:none;visibility:hidden;margin:0;padding:0;border:0;flex:none;position:static;';
              d.body.appendChild(s);}
            var sc=(window.visualViewport&&visualViewport.scale)||1;s.style.height=Math.round(H/Math.max(0.25,Math.min(1,sc)))+'px';}
          NymBridge.onFixedBottom(fb);
        }catch(e){}})($dp);
    """.trimIndent()

    /**
     * Document-start watcher (all frames): tells the app when a large <video> starts / stops playing,
     * remembers the last touch (for the element picker and long-press on videos) and reports when
     * media metadata loads (so the media scan can run again).
     */
    /**
     * Video watcher (document start, all frames). Reports the ACTIVE video: the one that is playing, visible
     * and big enough. For MSE players (Instagram, Facebook) it also learns which stream URLs feed each
     * <video>: fetch / XHR responses are tagged with their URL and SourceBuffer.appendBuffer maps them to the
     * MediaSource behind the element's blob: URL (one video and one audio URL per player). All hooks are
     * O(1) per call; there is no MutationObserver and no timer. Skipped on YouTube (never downloadable).
     */
    val VIDEO_WATCH = """
        (function(){try{
          if(window.__nymVW||!window.NymBridge)return;window.__nymVW=1;
          var YT=/(^|\.)(youtube\.com|youtube-nocookie\.com)$/.test(location.hostname);
          var cur=null,onVid=false,blobs=new Map(),tag=new WeakMap();
          if(!YT){try{
            var rab=Response.prototype.arrayBuffer;
            Response.prototype.arrayBuffer=function(){var u=this.url;return rab.call(this).then(function(b){try{if(u&&b)tag.set(b,u);}catch(e){}return b;});};
            var xs=XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.send=function(){try{if(!this.__nymT){this.__nymT=1;this.addEventListener('load',function(){try{
              if(this.responseType==='arraybuffer'&&this.response)tag.set(this.response,this.responseURL);}catch(e){}});}}catch(e){}return xs.apply(this,arguments);};
            var cou=URL.createObjectURL;
            URL.createObjectURL=function(o){var r=cou.apply(this,arguments);try{if(window.MediaSource&&o instanceof MediaSource){blobs.set(r,o);if(blobs.size>40)blobs.delete(blobs.keys().next().value);}}catch(e){}return r;};
            if(window.MediaSource){var asb=MediaSource.prototype.addSourceBuffer;
              MediaSource.prototype.addSourceBuffer=function(mime){var sb=asb.apply(this,arguments);try{sb.__nymMs=this;sb.__nymK=/^audio/i.test(String(mime||''))?'a':'v';if(!this.__nymS)this.__nymS={v:'',a:''};}catch(e){}return sb;};}
            if(window.SourceBuffer){var ab=SourceBuffer.prototype.appendBuffer;
              SourceBuffer.prototype.appendBuffer=function(d){try{var ms=this.__nymMs;if(ms&&d){var u=tag.get(d.buffer||d)||tag.get(d);
                if(u&&ms.__nymS&&ms.__nymS[this.__nymK]!==u){ms.__nymS[this.__nymK]=u;if(cur&&blobs.get(cur.currentSrc||cur.src)===ms)report(cur);}}}catch(e){}return ab.apply(this,arguments);};}
          }catch(e){}}
          function visible(v){try{var r=v.getBoundingClientRect();if(r.width<160||r.height<90)return false;
            var vh=innerHeight||1,vw=innerWidth||1;var h=Math.min(r.bottom,vh)-Math.max(r.top,0),w=Math.min(r.right,vw)-Math.max(r.left,0);
            return h>0&&w>0&&(h*w)>=0.4*Math.min(r.width*r.height,vw*vh);}catch(e){return false;}}
          function info(v){var s=v.currentSrc||v.src||'';var list=[];try{v.querySelectorAll('source').forEach(function(x){if(x.src)list.push(x.src);});}catch(e){}
            var st=null;try{var ms=blobs.get(s);st=ms&&ms.__nymS;}catch(e){}
            return JSON.stringify({src:s,sources:list,time:v.currentTime||0,dur:isFinite(v.duration)?v.duration:0,w:v.videoWidth||0,h:v.videoHeight||0,
              title:document.title||'',page:location.href,top:window===window.top,muted:!!v.muted,vurl:st?st.v:'',aurl:st?st.a:''});}
          var rq=0;function report(v){if(rq)return;rq=setTimeout(function(){rq=0;try{if(cur===v)NymBridge.onVideoPlaying(info(v));}catch(x){}},250);}
          document.addEventListener('playing',function(e){var v=e.target;if(!v||v.tagName!=='VIDEO'||!visible(v))return;cur=v;
            try{NymBridge.onVideoPlaying(info(v));}catch(x){}},true);
          function stopped(e){var v=e.target;if(v!==cur)return;setTimeout(function(){if(cur===v&&(v.paused||v.ended||!v.isConnected)){try{NymBridge.onVideoPaused();}catch(x){}}},1800);}
          document.addEventListener('pause',stopped,true);document.addEventListener('ended',stopped,true);
          document.addEventListener('emptied',stopped,true);
          document.addEventListener('loadedmetadata',function(e){var v=e.target;if(v&&(v.tagName==='VIDEO'||v.tagName==='AUDIO')){try{NymBridge.onMediaElement();}catch(x){}}},true);
          document.addEventListener('touchstart',function(e){try{var t=e.touches[0];window.__nymLT=e.target;window.__nymLX=t.clientX;window.__nymLY=t.clientY;
              var v=false;var els=document.elementsFromPoint(t.clientX,t.clientY);for(var i=0;i<els.length&&i<12;i++){if(els[i].tagName==='VIDEO'){v=true;window.__nymLV=els[i];break;}}
              if(v!==onVid){onVid=v;NymBridge.onTouchVideo(v);}}catch(x){}},{capture:true,passive:true});
          function active(){var vs=[].slice.call(document.querySelectorAll('video'));
            return vs.find(function(x){return !x.paused&&!x.ended&&visible(x);})||(cur&&cur.isConnected?cur:null)||vs.find(function(x){return !x.paused;})||vs.find(visible)||vs[0];}
          window.__nymVideoState=function(){var v=active();return v?info(v):'null';};
          window.__nymVideoPause=function(){try{document.querySelectorAll('video').forEach(function(v){v.pause();});}catch(e){}};
          window.__nymLongVideo=function(){var v=window.__nymLV;return v?info(v):'null';};
        }catch(e){}})();
    """.trimIndent()

    /** Fingerprinting shield (document start, all frames). Adds per-session noise / generic values. */
    fun fingerprint(offHosts: Collection<String>) = """
        (function(OFF){try{
          if(window.__nymFP)return;window.__nymFP=1;
          var h=location.hostname;for(var i=0;i<OFF.length;i++){if(h===OFF[i]||h.endsWith('.'+OFF[i]))return;}
          var seed=(Math.random()*4294967295)>>>0;
          function rnd(){seed^=seed<<13;seed>>>=0;seed^=seed>>>17;seed^=seed<<5;seed>>>=0;return seed/4294967296;}
          var key=(function(){var s=0;for(var i=0;i<16;i++)s=(s*31+((Math.random()*256)|0))>>>0;return s;})();
          function noise(data){try{var n=data.length;for(var i=(key%97)*4;i<n;i+=389){data[i]=data[i]^1;}}catch(e){}}
          var gid=CanvasRenderingContext2D.prototype.getImageData;
          CanvasRenderingContext2D.prototype.getImageData=function(){var r=gid.apply(this,arguments);try{if(r.width*r.height<=4194304)noise(r.data);}catch(e){}return r;};
          function noisy(c){try{if(!c.width||!c.height||c.width*c.height>4194304)return null;var x=document.createElement('canvas');x.width=c.width;x.height=c.height;
            var g=x.getContext('2d');g.drawImage(c,0,0);var d=gid.call(g,0,0,x.width,x.height);noise(d.data);g.putImageData(d,0,0);return x;}catch(e){return null;}}
          var tdu=HTMLCanvasElement.prototype.toDataURL;
          HTMLCanvasElement.prototype.toDataURL=function(){var x=noisy(this);return tdu.apply(x||this,arguments);};
          var tb=HTMLCanvasElement.prototype.toBlob;
          if(tb)HTMLCanvasElement.prototype.toBlob=function(){var x=noisy(this);return tb.apply(x||this,arguments);};
          function patchGL(P){if(!P)return;var gp=P.getParameter;P.getParameter=function(p){
              if(p===37445)return 'Qualcomm';if(p===37446)return 'Adreno (TM) 650';
              return gp.apply(this,arguments);};}
          patchGL(window.WebGLRenderingContext&&WebGLRenderingContext.prototype);
          patchGL(window.WebGL2RenderingContext&&WebGL2RenderingContext.prototype);
          if(window.AudioBuffer){var gcd=AudioBuffer.prototype.getChannelData;var done=new WeakSet();
            AudioBuffer.prototype.getChannelData=function(){var r=gcd.apply(this,arguments);
              try{if(!done.has(r)){done.add(r);for(var i=key%50;i<r.length;i+=211){r[i]=r[i]+(rnd()-0.5)*1e-7;}}}catch(e){}return r;};}
          if(window.AnalyserNode){var gff=AnalyserNode.prototype.getFloatFrequencyData;
            AnalyserNode.prototype.getFloatFrequencyData=function(a){gff.apply(this,arguments);try{for(var i=0;i<a.length;i+=37)a[i]=a[i]+(rnd()-0.5)*0.1;}catch(e){}};}
          var N=Navigator.prototype;
          function def(o,k,v){try{Object.defineProperty(o,k,{get:function(){return v;},configurable:true});}catch(e){}}
          def(N,'hardwareConcurrency',4);def(N,'deviceMemory',4);
          try{if(navigator.getBattery)N.getBattery=function(){return Promise.reject(new DOMException('Not allowed','NotAllowedError'));};}catch(e){}
          try{var emptyP=Object.create(PluginArray.prototype);def(emptyP,'length',0);emptyP.item=function(){return null;};emptyP.namedItem=function(){return null;};emptyP.refresh=function(){};def(N,'plugins',emptyP);}catch(e){}
          try{var emptyM=Object.create(MimeTypeArray.prototype);def(emptyM,'length',0);emptyM.item=function(){return null;};emptyM.namedItem=function(){return null;};def(N,'mimeTypes',emptyM);}catch(e){}
          try{if(window.FontFaceSet&&document.fonts){var chk=FontFaceSet.prototype.check;var GEN=/(serif|sans-serif|monospace|cursive|fantasy|system-ui|roboto|noto)/i;
            FontFaceSet.prototype.check=function(font){try{var fam=String(font||'');var loaded=false;this.forEach(function(ff){if(fam.indexOf(ff.family.replace(/["']/g,''))>=0)loaded=true;});
              if(!loaded&&!GEN.test(fam))return false;}catch(e){}return chk.apply(this,arguments);};}}catch(e){}
        }catch(e){}})(${JSONArray(offHosts.toList())});
    """.trimIndent()

    /** Selected text in the page (or in an input). */
    val SELECTION = """
        (function(){try{var s=window.getSelection?String(window.getSelection()):'';
          if(!s){var a=document.activeElement;if(a&&(a.tagName==='TEXTAREA'||a.tagName==='INPUT')&&a.selectionStart!=null)s=a.value.substring(a.selectionStart,a.selectionEnd);}
          return s;}catch(e){return '';}})();
    """.trimIndent()

    /**
     * In-place page translator. Replace mode swaps text-node values (the DOM, links, buttons and forms stay
     * the same so the page keeps working); bilingual mode adds the translation under each paragraph.
     * Texts go to the app in batches via NymBridge.trBatch; new content is picked up by a throttled
     * MutationObserver. __nymTr.show(false) shows the original, __nymTr.stop() restores the page.
     */
    fun translator(target: String, bilingual: Boolean) = """
        (function(TARGET,BI){try{
          if(window.__nymTr){window.__nymTr.stop();}
          if(!window.NymBridge||!document.body)return;
          var SKIP={SCRIPT:1,STYLE:1,NOSCRIPT:1,TEXTAREA:1,CODE:1,PRE:1,KBD:1,SAMP:1,VAR:1,SVG:1,MATH:1,CANVAS:1,IFRAME:1,OBJECT:1,TEMPLATE:1,SELECT:1,OPTION:1,INPUT:1,AUDIO:1,VIDEO:1};
          var LETTER=/[A-Za-z\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF\u0590-\u05FF\u0600-\u06FF\u0900-\u0DFF\u0E00-\u0E7F\u1100-\u11FF\u3040-\u30FF\u3400-\u9FFF\uAC00-\uD7AF]/;
          var phs=[],units=[],nodeMap=new WeakMap(),blockMap=new WeakMap(),queue=[],inflight={},nextId=1,running=0,MAX=3;
          var showing=true,stopped=false,done=0,total=0,errors=0,lastErr='';
          var src=(document.documentElement.lang||'').trim();
          var mine=new WeakSet();
          var hideCss=null;
          function skipEl(el){for(var e=el,n=0;e&&e!==document.body&&n<40;e=e.parentElement,n++){
              if(SKIP[e.tagName]||e.isContentEditable||mine.has(e))return true;
              if(e.getAttribute&&(e.getAttribute('translate')==='no'||(e.classList&&(e.classList.contains('notranslate')||e.classList.contains('__nymbi')))))return true;}
            return false;}
          function clean(s){return s.replace(/\s+/g,' ').trim();}
          function good(t){return t.length>1&&t.length<5000&&LETTER.test(t)&&!/^(https?:\/\/|www\.)\S+$/.test(t);}
          function isBlock(el){var d=getComputedStyle(el).display;return !(d==='inline'||d==='contents');}
          function blockOf(n){var e=n.parentElement;while(e&&e!==document.body&&!isBlock(e))e=e.parentElement;return e||document.body;}
          function shortUi(el){for(var e=el,n=0;e&&e!==document.body&&n<6;e=e.parentElement,n++){var t=e.tagName;var r=e.getAttribute&&e.getAttribute('role')||'';
              if(t==='BUTTON'||t==='A'||t==='NAV'||t==='HEADER'||t==='FOOTER'||t==='LABEL'||/button|menu|tab|link|navigation/.test(r))return true;}return false;}
          function collect(root){var out=[];if(!root)return out;
            if(root.nodeType===3){if(root.parentElement&&!skipEl(root.parentElement))out.push(root);return out;}
            if(root.nodeType!==1||skipEl(root))return out;
            var w=document.createTreeWalker(root,NodeFilter.SHOW_TEXT,{acceptNode:function(n){var p=n.parentElement;if(!p||SKIP[p.tagName])return NodeFilter.FILTER_REJECT;
              return good(clean(n.nodeValue||''))?NodeFilter.FILTER_ACCEPT:NodeFilter.FILTER_SKIP;}});
            var n,c=0;while((n=w.nextNode())&&c<20000){if(!skipEl(n.parentElement))out.push(n);c++;}
            return out;}
          function vis(el){try{var r=el.getBoundingClientRect();return r.bottom>-200&&r.top<innerHeight*2.5;}catch(e){return false;}}
          function addNodes(nodes){
            var fresh=[];
            if(!BI){nodes.forEach(function(n){var u=nodeMap.get(n);
                if(u){if(n.nodeValue===u.tr||n.nodeValue===u.orig)return;u.orig=n.nodeValue;u.tr=null;u.text=clean(n.nodeValue);if(good(u.text))fresh.push(u);return;}
                u={kind:'n',node:n,orig:n.nodeValue,text:clean(n.nodeValue),tr:null};nodeMap.set(n,u);units.push(u);fresh.push(u);});}
            else{var blocks=new Map();nodes.forEach(function(n){var b=blockOf(n);
                if(b===document.body||shortUi(b)){var u=nodeMap.get(n);if(!u){u={kind:'n',node:n,orig:n.nodeValue,text:clean(n.nodeValue),tr:null};nodeMap.set(n,u);units.push(u);fresh.push(u);}return;}
                var l=blocks.get(b);if(!l){l=[];blocks.set(b,l);}l.push(n);});
              blocks.forEach(function(list,b){var txt=clean(list.map(function(n){return n.nodeValue;}).join(''));if(!good(txt))return;
                var u=blockMap.get(b);if(u){if(u.text===txt)return;u.text=txt;u.tr=null;if(u.el&&u.el.parentNode)u.el.remove();u.el=null;fresh.push(u);return;}
                u={kind:'b',block:b,text:txt.slice(0,4500),tr:null,el:null};blockMap.set(b,u);units.push(u);fresh.push(u);});}
            fresh.forEach(function(u,i){u.v=(i<3000&&vis(u.node?u.node.parentElement:u.block))?1:0;});fresh.sort(function(a,b){return b.v-a.v;});
            fresh.forEach(function(u){queue.push(u);});total+=fresh.length;pump();report();}
          function apply(u,t){u.tr=t;
            if(u.kind==='p'){if(showing)try{u.el.placeholder=t;}catch(e){}return;}
            if(u.kind==='n'){var o=u.orig;var lead=o.match(/^\s*/)[0],trail=o.match(/\s*$/)[0];u.tr=lead+t+trail;if(showing&&u.node.nodeValue===u.orig)u.node.nodeValue=u.tr;}
            else{if(!u.block.isConnected)return;var f=document.createElement('font');f.className='__nymbi';mine.add(f);f.setAttribute('translate','no');
              f.style.cssText='display:block;margin:.3em 0 .15em;opacity:.82;font-style:normal;font-weight:inherit;line-height:1.45;border-left:2px solid rgba(124,92,255,.55);padding-left:.55em;';
              f.textContent=t;u.el=f;u.block.appendChild(f);}}
          function pump(){if(stopped)return;
            while(running<MAX&&queue.length){var batch=[],chars=0;
              while(queue.length&&batch.length<50&&chars<4000){var u=queue.shift();if(u.tr!=null)continue;if(u.kind==='n'&&!u.node.isConnected)continue;if(u.kind==='b'&&!u.block.isConnected)continue;if(u.kind==='p'&&!u.el.isConnected)continue;batch.push(u);chars+=u.text.length;}
              if(!batch.length)break;var id=nextId++;inflight[id]=batch;running++;
              try{NymBridge.trBatch(id,JSON.stringify(batch.map(function(u){return u.text;})),src);}catch(e){running--;delete inflight[id];}}}
          var rt=0;function report(){if(rt)return;rt=setTimeout(function(){rt=0;try{NymBridge.trState(done,total,errors,lastErr);}catch(e){}},300);}
          var api={
            done:function(id,arr){var b=inflight[id];if(!b)return;delete inflight[id];running--;
              for(var i=0;i<b.length&&i<arr.length;i++){try{apply(b[i],arr[i]);}catch(e){}}done+=b.length;pump();report();},
            fail:function(id,msg){var b=inflight[id];if(!b)return;delete inflight[id];running--;errors+=b.length;done+=b.length;lastErr=msg||'';pump();report();},
            show:function(tr){showing=tr;
              phs.forEach(function(u){if(u.tr!=null)try{u.el.placeholder=tr?u.tr:u.orig;}catch(e){}});
              units.forEach(function(u){if(u.kind==='n'&&u.tr!=null&&u.node.isConnected){var want=tr?u.tr:u.orig;if(u.node.nodeValue!==want)u.node.nodeValue=want;}});
              if(!hideCss){hideCss=document.createElement('style');mine.add(hideCss);hideCss.textContent='.__nymbi{display:none!important}';}
              if(tr){if(hideCss.parentNode)hideCss.remove();}else(document.head||document.documentElement).appendChild(hideCss);},
            stop:function(){stopped=true;try{mo.disconnect();}catch(e){}api.show(true);
              units.forEach(function(u){if(u.kind==='n'){if(u.node.isConnected&&u.tr!=null&&u.node.nodeValue===u.tr)u.node.nodeValue=u.orig;}else if(u.el&&u.el.parentNode)u.el.remove();});
              if(hideCss&&hideCss.parentNode)hideCss.remove();phs.forEach(function(u){try{u.el.placeholder=u.orig;}catch(e){}});phs=[];units=[];queue=[];inflight={};if(window.__nymTr===api)delete window.__nymTr;},
            target:TARGET,bilingual:BI
          };
          window.__nymTr=api;
          var pending=[],mt=0;
          var mo=new MutationObserver(function(ms){if(stopped)return;for(var i=0;i<ms.length;i++){var m=ms[i];
              if(m.type==='characterData'){var t=m.target;if(t.parentElement&&mine.has(t.parentElement))continue;var u=nodeMap.get(t);if(u&&(t.nodeValue===u.tr||t.nodeValue===u.orig))continue;pending.push(t);}
              else for(var j=0;j<m.addedNodes.length;j++){var a=m.addedNodes[j];if(a.nodeType===1&&mine.has(a))continue;pending.push(a);}}
            if(pending.length&&!mt)mt=setTimeout(function(){mt=0;var p=pending;pending=[];if(!showing){p.forEach(function(x){pending.push(x);});return;}
              var nodes=[];p.forEach(function(r){if(r.isConnected)nodes=nodes.concat(collect(r));});if(nodes.length)addNodes(nodes);},700);});
          mo.observe(document.body,{childList:true,subtree:true,characterData:true});
          addNodes(collect(document.body));
          if(!BI){document.querySelectorAll('input[placeholder],textarea[placeholder]').forEach(function(e){var p=clean(e.placeholder||'');
              if(good(p)&&!skipEl(e.parentElement||e)){var u={kind:'p',el:e,orig:e.placeholder,text:p,tr:null};phs.push(u);queue.push(u);total++;}});pump();}
        }catch(e){try{NymBridge.trState(0,0,1,String(e));}catch(x){}}})(${q(target)},$bilingual);
    """.trimIndent()

    /** Element picker: highlights the touched element; "Block" saves a cosmetic rule for this site. */
    val PICKER = """
        (function(){try{
          if(window.__nymPick){window.__nymPick.close();}
          if(!document.body||!window.NymBridge)return;
          var host=document.createElement('div');host.style.cssText='position:fixed;left:0;top:0;width:0;height:0;z-index:2147483647;';
          var sh=host.attachShadow({mode:'closed'});
          sh.innerHTML='<style>.hl{position:fixed;pointer-events:none;background:rgba(255,60,90,.22);outline:2px solid #ff3c5a;border-radius:4px;transition:all .12s}'+
            '.bar{position:fixed;left:12px;right:12px;bottom:'+(window.__nymPickBottom||110)+'px;background:rgba(24,24,32,.92);color:#fff;border-radius:22px;padding:10px 12px;font:14px system-ui,sans-serif;display:flex;gap:8px;align-items:center;box-shadow:0 8px 30px rgba(0,0,0,.35)}'+
            '.t{flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:12px;opacity:.8}button{border:0;border-radius:16px;padding:8px 12px;font:600 13px system-ui;background:#3a3a48;color:#fff}button.b{background:#ff3c5a}</style>'+
            '<div class="hl"></div><div class="bar"><div class="t">Tap an element to select it</div><button class="u">Bigger</button><button class="c">Cancel</button><button class="b">Block</button></div>';
          document.documentElement.appendChild(host);
          var hl=sh.querySelector('.hl'),txt=sh.querySelector('.t'),sel=null;
          function cssEsc(s){return window.CSS&&CSS.escape?CSS.escape(s):s.replace(/([^\w-])/g,'\\$1');}
          function selector(el){if(!el||el===document.body||el===document.documentElement)return null;
            if(el.id&&!/\d{3,}/.test(el.id)&&document.querySelectorAll('#'+cssEsc(el.id)).length===1)return '#'+cssEsc(el.id);
            var parts=[];for(var e=el,n=0;e&&e!==document.body&&n<5;e=e.parentElement,n++){
              var s=e.tagName.toLowerCase();var cl=[].slice.call(e.classList||[]).filter(function(c){return c.length<40&&!/\d{4,}|^(active|show|open|hover|focus)$/.test(c);}).slice(0,3);
              if(e.id&&!/\d{3,}/.test(e.id)){parts.unshift('#'+cssEsc(e.id)+(parts.length?'':''));break;}
              if(cl.length)s+='.'+cl.map(cssEsc).join('.');
              var sib=e.parentElement?[].filter.call(e.parentElement.children,function(x){return x.tagName===e.tagName;}):[];
              if(sib.length>1&&!cl.length)s+=':nth-of-type('+(sib.indexOf(e)+1)+')';
              parts.unshift(s);var q=parts.join(' > ');try{if(document.querySelectorAll(q).length===1&&n>0)return q;}catch(x){}}
            return parts.join(' > ');}
          function pick(el){if(!el||el===host)return;sel=el;var r=el.getBoundingClientRect();hl.style.left=r.left+'px';hl.style.top=r.top+'px';hl.style.width=r.width+'px';hl.style.height=r.height+'px';
            var s=selector(el);var c=0;try{c=document.querySelectorAll(s).length;}catch(e){}txt.textContent=s+(c>1?'  ('+c+' items)':'');}
          function onTap(e){var p=e.composedPath?e.composedPath():[];if(p.indexOf(host)>=0)return;e.preventDefault();e.stopPropagation();
            var x=e.clientX,y=e.clientY;if(e.changedTouches&&e.changedTouches[0]){x=e.changedTouches[0].clientX;y=e.changedTouches[0].clientY;}
            var els=document.elementsFromPoint(x,y).filter(function(n){return n!==host;});pick(els[0]);}
          document.addEventListener('click',onTap,true);
          sh.querySelector('.u').onclick=function(){if(sel&&sel.parentElement&&sel.parentElement!==document.body)pick(sel.parentElement);};
          sh.querySelector('.c').onclick=function(){api.close();};
          sh.querySelector('.b').onclick=function(){if(!sel)return;var s=selector(sel);if(!s)return;
            var st=document.createElement('style');st.textContent=s+'{display:none!important}';(document.head||document.documentElement).appendChild(st);
            try{NymBridge.blockElement(s);}catch(e){}api.close();};
          var api={close:function(){document.removeEventListener('click',onTap,true);host.remove();delete window.__nymPick;}};
          window.__nymPick=api;
          if(window.__nymLT&&window.__nymLT.nodeType===1)pick(window.__nymLT);
        }catch(e){}})();
    """.trimIndent()

    /** Applies extra CSS (user cosmetic rules) to the page. */
    fun userCss(css: String) = """
        (function(){try{var s=document.getElementById('__nym_user');if(!s){s=document.createElement('style');s.id='__nym_user';(document.head||document.documentElement).appendChild(s);}
          s.textContent=${q(css)};}catch(e){}})();
    """.trimIndent()
}
