package net.ftshuffle.app;

final class PlayerPage {
    // The site retries playback muted if WebView refuses autoplay. Hold it until the page is revealed.
    static final String HOLD="(()=>{if(top!==window||window.__shuffleRelease)return;"
        +"const proto=HTMLMediaElement.prototype,nativePlay=proto.play;"
        +"const hold=function(){return Promise.resolve()};proto.play=hold;"
        +"const stop=e=>{const v=e.target;if(!(v instanceof HTMLMediaElement))return;"
        +"e.stopImmediatePropagation();v.pause()};"
        +"document.addEventListener('play',stop,true);"
        +"window.__shuffleRelease=()=>{if(proto.play===hold)proto.play=nativePlay;"
        +"document.removeEventListener('play',stop,true);delete window.__shuffleRelease};"
        +"})();";

    static String startup(android.webkit.WebView web){
        if(!new Prefs(web.getContext()).retryCsv())return HOLD;
        try(java.io.InputStream in=web.getResources().openRawResource(R.raw.retry);
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream()){
            byte[] buf=new byte[4096];
            for(int n;(n=in.read(buf))!=-1;)bytes.write(buf,0,n);
            return HOLD+bytes.toString("UTF-8");
        }catch(java.io.IOException e){return HOLD;}
    }

    static void protect(android.webkit.WebView web){
        try {
            if(androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)){
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web,startup(web),java.util.Collections.singleton("https://faptap.net"));
                // Chromium selects the playback policy when the document loads.
                if(new Prefs(web.getContext()).autoplay())web.getSettings().setMediaPlaybackRequiresUserGesture(false);
            }
        }catch(RuntimeException|LinkageError unsupported){
            // The readiness probe also pauses and rewinds on older WebViews.
        }
    }

    static String autoplay(String id){
        return "(()=>{if(top!==window||location.origin!=='https://faptap.net'||document.hidden"
            +"||location.pathname.replace(/\\/$/,'')!=='/v/"+id+"')return;"
            +"const v=document.querySelector('video#player');"
            +"if(!v||!v.paused||v.error||v.seeking||v.readyState<2||!v.videoWidth||window.__shuffleRelease)return;"
            +"if(v.currentTime>(v.seekable.length?v.seekable.start(0):0)+0.08)return;"
            +"v.play().catch(e=>{if(e.name!=='AbortError')console.log('[Shuffle] manual play')})})()";
    }

    private static final String STYLE=
        "html,body{overflow:hidden!important;background:#000!important;margin:0!important}"
        +"body *:has(video#player){transform:none!important;contain:none!important;filter:none!important;overflow:visible!important}"
        +"body *:not(:has(video#player)):not([data-shuffle-main] *){visibility:hidden!important}"
        +"body [data-shuffle-main]{position:fixed!important;inset:0!important;width:100vw!important;height:100dvh!important;"
        +"margin:0!important;max-height:none!important;max-width:none!important;background:#000!important;z-index:2147483640!important}"
        +"[data-shuffle-main] video#player{width:100%!important;height:100%!important;object-fit:contain!important}";
    static String style(boolean clean,boolean advance){
        return "(()=>{const v=document.querySelector('video#player');if(!v)return;"
            +"window.__shuffleRelease?.();document.getElementById('shuffle-cover')?.remove();document.getElementById('shuffle-mode')?.remove();"
            +"v.parentElement.setAttribute('data-shuffle-main','');"
            +(clean?"const sheet=document.createElement('style');sheet.id='shuffle-mode';sheet.textContent='"+STYLE+"';document.head.appendChild(sheet);window.scrollTo(0,0);":"")
            +"if(!v.__shuffleEnd){v.__shuffleEnd=true;v.addEventListener('ended',()=>console.log('[Shuffle] ended'),true);"
            +(advance?"v.loop=false;new MutationObserver(()=>{if(v.loop)v.loop=false}).observe(v,{attributes:true,attributeFilter:['loop']});":"")
            +"}})()";
    }
}
