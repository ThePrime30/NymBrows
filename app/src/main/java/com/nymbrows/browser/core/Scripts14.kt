package com.nymbrows.browser.core

import org.json.JSONArray
import org.json.JSONObject

/** Page scripts added in v1.4: page colours, bottom spacer, video watcher, translator, fingerprint shield, element picker. */
object Scripts14 {
    private fun q(s: String) = JSONObject.quote(s)

    /**
     * Pure black websites. A page that is already dark (its own dark mode) gets a true #000 background on
     * <html> and <body>; a light page is turned black with a colour-matrix inversion (images and video
     * are inverted back).
     *
     * v1.5.3 fixes, blacken pass: every element whose computed background is a near-black grey (all
     * channels <= 0x36, roughly neutral, see [PureBlack]) becomes #000, including gradients made only of
     * such greys; borders and 1-3 px separators in that range become #1a1a1a; very dark text on a
     * black surface is lifted to a readable grey, other text is never changed. On an inverted page the
     * same rules run on the inverted colours (near-white greys become white, which shows as black).
     * The pass runs at document end and on each call, then on DOM mutations, batched every ~300 ms and
     * processed in small chunks per animation frame (paused while the page is scrolling). It only adds
     * classes that recolour (no layout change). Calling the script again re-checks the whole page.
     */
    val PURE_BLACK_ON: String = """
        (function(){try{
          var d=document,root=d.documentElement;if(!root||!d.body)return;
          if(window.__nymPB){window.__nymPB.run();return;}
          ${PureBlack.CLASSIFY_JS}
          function lum(c){var m=String(c||'').match(/[\d.]+/g);if(!m||m.length<3)return null;var a=m.length>3?parseFloat(m[3]):1;if(a<0.5)return null;
            return 0.2126*m[0]+0.7152*m[1]+0.0722*m[2];}
          function css(id,t){var s=d.getElementById(id);if(!s){s=d.createElement('style');s.id=id;(d.head||root).appendChild(s);}if(s.textContent!==t)s.textContent=t;}
          function drop(id){var s=d.getElementById(id);if(s)s.remove();}
          function rules(k,bd,tx){return '.__nymBk{background-color:'+k+'!important}'+
            '.__nymBkG{background-image:none!important;background-color:'+k+'!important}'+
            '.__nymBkF{background-color:'+k+'!important;box-shadow:inset 0 0 0 1px '+bd+'!important}'+
            '.__nymSep{background-image:none!important;background-color:'+bd+'!important}'+
            '.__nymBdT{border-top-color:'+bd+'!important}.__nymBdR{border-right-color:'+bd+'!important}'+
            '.__nymBdB{border-bottom-color:'+bd+'!important}.__nymBdL{border-left-color:'+bd+'!important}'+
            '.__nymTx{color:'+tx+'!important}';}
          var BK_CLS=['__nymBk','__nymBkG','__nymBkF'],ALL_CLS=BK_CLS.concat(['__nymSep','__nymBdT','__nymBdR','__nymBdB','__nymBdL','__nymTx','__nymBlk']);
          var mode='dark';
          function flipC(c){return c?{r:255-c.r,g:255-c.g,b:255-c.b,a:c.a}:c;}
          function F(c){return mode==='inv'?flipC(c):c;}
          function decide(){if(!d.body)return;
            var inv=!!d.getElementById('__nym_pb_inv');
            var b=lum(getComputedStyle(d.body).backgroundColor);if(b==null)b=lum(getComputedStyle(root).backgroundColor);
            var sch=getComputedStyle(root).colorScheme||'';
            var dark=b!=null?b<90:(/dark/.test(sch));
            if(inv&&!dark){mode='inv';}
            else if(dark){drop('__nym_pb_inv');mode='dark';css('__nym_pb','html,body{background-color:#000!important}');}
            else{drop('__nym_pb');mode='inv';
              css('__nym_pb_inv','html{filter:invert(1) hue-rotate(180deg)!important;background-color:#fff!important}'+
                'img,video,picture,canvas,iframe,embed,object,svg image,[style*="background-image"]{filter:invert(1) hue-rotate(180deg)!important}');}
            css('__nym_pb_bk',mode==='inv'?rules('#fff','#e5e5e5','#373737'):rules('#000','${PureBlack.BORDER}','${PureBlack.TEXT}'));}
          var SKIP={IMG:1,VIDEO:1,CANVAS:1,IFRAME:1,SCRIPT:1,STYLE:1,PICTURE:1,EMBED:1,OBJECT:1,SOURCE:1,NOSCRIPT:1,LINK:1,META:1,TEMPLATE:1,BR:1,HEAD:1,TITLE:1,HTML:1,BODY:1};
          var FORM={INPUT:1,TEXTAREA:1,SELECT:1};
          var SIDES=[['Top','T'],['Right','R'],['Bottom','B'],['Left','L']];
          var q=[],qi=0,queued=new WeakSet(),full=false,needDecide=false,raf=0,tm=0,lastScroll=0;
          function push(e){if(e&&e.nodeType===1&&!queued.has(e)){queued.add(e);q.push(e);}}
          function enqueue(e,deep,cap){push(e);if(deep&&e.getElementsByTagName){var l=e.getElementsByTagName('*'),n=Math.min(l.length,cap||1500);for(var i=0;i<n;i++)push(l[i]);}}
          function textOwn(e){for(var k=e.firstChild;k;k=k.nextSibling)if(k.nodeType===3&&/\S/.test(k.data))return true;return false;}
          function step(){
            if(full){full=false;q=[];qi=0;queued=new WeakSet();var l=d.body.getElementsByTagName('*');for(var i=0;i<l.length&&i<15000;i++)push(l[i]);}
            if(needDecide){needDecide=false;decide();}
            var end=Math.min(q.length,qi+400),out=[],dec=new Map(),bgc=new Map();
            function bgOf(n){var v=bgc.get(n);if(v===undefined){var cs=getComputedStyle(n);v={c:F(P(cs.backgroundColor)),i:cs.backgroundImage};bgc.set(n,v);}return v;}
            function onBlack(e){for(var n=e,i=0;n&&n.nodeType===1&&i<25;n=n.parentElement,i++){
                var k=dec.get(n);if(k&&k.bk)return true;
                if(n.classList&&(n.classList.contains('__nymBk')||n.classList.contains('__nymBkG')||n.classList.contains('__nymBkF')))return true;
                var v=bgOf(n);if(v.i&&v.i!=='none'){return GR(v.i,mode==='inv'?flipC:null);}
                if(v.c&&v.c.a>=PB_MIN_A)return L(v.c)<40;}
              return true;}
            for(;qi<end;qi++){var e=q[qi];queued.delete(e);
              try{if(!e.isConnected||SKIP[e.tagName]||e instanceof SVGElement)continue;if(e.id&&e.id.indexOf('__nym')===0)continue;
                var cs=getComputedStyle(e),add=[],bk=false;
                var bg=F(P(cs.backgroundColor)),bi=cs.backgroundImage,img=bi&&bi!=='none',gr=img&&GR(bi,mode==='inv'?flipC:null);
                bgc.set(e,{c:bg,i:bi});
                if(gr||S(bg)){
                  var small=e.children.length===0&&!textOwn(e)&&(e.offsetHeight<=3||e.offsetWidth<=3)&&(e.offsetHeight>0||e.offsetWidth>0);
                  if(small)add.push('__nymSep');
                  else{bk=true;if(gr)add.push('__nymBkG');else if(FORM[e.tagName]&&!(parseFloat(cs.borderTopWidth)>0))add.push('__nymBkF');else add.push('__nymBk');}}
                for(var s=0;s<4;s++){var sd=SIDES[s];if(parseFloat(cs['border'+sd[0]+'Width'])>0&&cs['border'+sd[0]+'Style']!=='none'&&B(F(P(cs['border'+sd[0]+'Color']))))add.push('__nymBd'+sd[1]);}
                if(bk)dec.set(e,{bk:true});
                if(textOwn(e)&&T(F(P(cs.color)))&&onBlack(e))add.push('__nymTx');
                if(add.length)out.push([e,add]);
              }catch(x){}}
            for(var j=0;j<out.length;j++){var o=out[j];for(var c=0;c<o[1].length;c++)if(!o[0].classList.contains(o[1][c]))o[0].classList.add(o[1][c]);}
            if(obs)obs.takeRecords();
            if(qi>=q.length){q=[];qi=0;}
          }
          function pump(){raf=0;
            if(Date.now()-lastScroll<150){if(!tm)tm=setTimeout(function(){tm=0;kick();},160);return;}
            try{step();}catch(x){}
            if(qi<q.length||full)kick();}
          function kick(){if(!raf)raf=requestAnimationFrame(pump);}
          function later(){if(!tm)tm=setTimeout(function(){tm=0;kick();},300);}
          var obs=null;
          try{obs=new MutationObserver(function(rs){
            for(var i=0;i<rs.length;i++){var r=rs[i];
              if(r.type==='childList'){for(var k=0;k<r.addedNodes.length;k++){var n=r.addedNodes[k];if(n.nodeType===1)enqueue(n,true,3000);}}
              else{var t=r.target;if(t===root||t===d.body){needDecide=true;full=true;}
                else if(t.nodeType===1&&!(t.id&&t.id.indexOf('__nym')===0))enqueue(t,r.attributeName==='class',1500);}}
            if(q.length>qi||full)later();});
            obs.observe(root,{childList:true,subtree:true,attributes:true,attributeFilter:['class','style']});}catch(x){}
          function onScroll(){lastScroll=Date.now();}
          addEventListener('scroll',onScroll,{passive:true,capture:true});
          window.__nymPB={
            run:function(){needDecide=true;full=true;kick();},
            off:function(){try{if(obs)obs.disconnect();}catch(x){}if(raf)cancelAnimationFrame(raf);if(tm)clearTimeout(tm);raf=0;tm=0;
              removeEventListener('scroll',onScroll,{capture:true});
              ALL_CLS.forEach(function(c){d.querySelectorAll('.'+c).forEach(function(e){e.classList.remove(c);});});
              ['__nym_pb','__nym_pb_inv','__nym_pb_bk'].forEach(drop);try{delete window.__nymPB;}catch(x){window.__nymPB=undefined;}}
          };
          decide();full=true;try{step();}catch(x){}kick();
        }catch(e){}})();
    """.trimIndent()

    val PURE_BLACK_OFF = """
        (function(){try{if(window.__nymPB&&window.__nymPB.off)window.__nymPB.off();
          ['__nym_pb','__nym_pb_inv','__nym_pb_bk'].forEach(function(id){var s=document.getElementById(id);if(s)s.remove();});
          document.querySelectorAll('.__nymBlk').forEach(function(e){e.classList.remove('__nymBlk');});}catch(e){}})();
    """.trimIndent()

    /** Document-start wrapper: runs [PURE_BLACK_ON] at document end (DOMContentLoaded) in the top frame, except on [exceptions] hosts. */
    fun pureBlackAtDocEnd(exceptions: Set<String>): String =
        "(function(EX){try{if(window!==window.top)return;var h=location.hostname.toLowerCase().replace(/^www\\./,'');" +
            "for(var i=0;i<EX.length;i++){var e=EX[i];if(h===e||h.slice(-e.length-1)==='.'+e)return;}" +
            "function go(){\n" + PURE_BLACK_ON + "\n}" +
            "if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',go,{once:true});else go();}catch(e){}})(" +
            JSONArray(exceptions.toList()).toString() + ");"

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
          // Loop guard (1.5.3, versionCode 13): per page address the spacer is added / removed at most 3 times,
          // its height is written only when it changes, and the bridge hears only real changes.
          var st=window.__nymSp||(window.__nymSp={fb:null,flips:0,href:''});
          if(st.href!==location.href){st.href=location.href;st.flips=0;}
          var fb=fixedBottom();
          if(st.fb!==null&&fb!==st.fb){if(st.flips>=3)fb=st.fb;else st.flips++;}
          var s=d.getElementById('__nym_spacer');
          if(fb){if(s)s.remove();}
          else{if(!s){s=d.createElement('div');s.id='__nym_spacer';s.setAttribute('aria-hidden','true');
              s.style.cssText='display:block!important;clear:both;width:1px;pointer-events:none;visibility:hidden;margin:0;padding:0;border:0;flex:none;position:static;';
              d.body.appendChild(s);}
            var sc=(window.visualViewport&&visualViewport.scale)||1;var hh=Math.round(H/Math.max(0.25,Math.min(1,sc)))+'px';if(s.style.height!==hh)s.style.height=hh;}
          if(st.fb!==fb){st.fb=fb;NymBridge.onFixedBottom(fb);}
        }catch(e){}})($dp);
    """.trimIndent()

    // v1.5.3: the video watcher moved to Scripts153.VIDEO_WATCH.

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
