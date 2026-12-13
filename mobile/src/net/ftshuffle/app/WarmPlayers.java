package net.ftshuffle.app;

import android.os.SystemClock;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import androidx.webkit.*;
import java.util.*;

final class WarmPlayers {
    private static final String SITE="https://faptap.net";
    private final FrameLayout host;
    private final LinkedHashMap<String,Slot> slots=new LinkedHashMap<>();
    private boolean unsupported;
    private int peak;
    // Defer the site's own device handshake until the existing player has stopped.
    private static final String HOLD=PlayerPage.HOLD+"(()=>{if(top!==window)return;"
        +"let start;const live=new Promise(ok=>start=ok),nativeFetch=window.fetch;"
        +"const wait=async function(r,init){const u=new URL(typeof r==='string'?r:r.url||r,location.href);"
        +"if(u.host.endsWith('handyfeeling.com')||u.pathname.startsWith('/api/handy/')||u.pathname.endsWith('/view'))await live;"
        +"return nativeFetch.call(window,r,init)};window.fetch=wait;"
        +"window.__shuffleActivate=()=>{if(window.fetch===wait)window.fetch=nativeFetch;start();delete window.__shuffleActivate};"
        +"})()";
    WarmPlayers(FrameLayout host){this.host=host;}
    static boolean permitted(android.net.Uri uri,String method){
        if(!"GET".equals(method)&&!"HEAD".equals(method))return false;
        if(!"https".equals(uri.getScheme()) || uri.getUserInfo()!=null || uri.getPort()!=-1)return false;
        String host=uri.getHost(),path=uri.getPath();
        if(host==null||path==null)return false;
        if(host.endsWith(".b-cdn.net"))return true;
        if(!"faptap.net".equals(host))return false;
        return path.startsWith("/v/")||path.startsWith("/assets/")||path.startsWith("/api/assets/scripts/")
            ||path.equals("/api/session")||path.equals("/api/csrf")||path.startsWith("/api/tags/")
            ||path.matches("/api/videos/[0-9]{1,20}(/(bunny-sources|sources))?");
    }
    private final class Slot {
        final String id;
        final WebView view;
        final long created=SystemClock.elapsedRealtime();
        ScriptHandler script;
        boolean loaded,dead;
        Slot(String id){
            this.id=id;
            view=new WebView(host.getContext());
        }
        void load(){
            WebSettings s=view.getSettings();
            s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
            s.setMediaPlaybackRequiresUserGesture(true);s.setAllowFileAccess(false);s.setAllowContentAccess(false);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            s.setSupportMultipleWindows(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(view,false);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            view.setFocusable(false);
            view.setAlpha(0f);
            view.setEnabled(false);
            view.setWebViewClient(new WebViewClient(){
                @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                    if(permitted(r.getUrl(),r.getMethod()))return null;
                    return new WebResourceResponse("text/plain","utf-8",403,"Not active",Collections.emptyMap(),null);
                }
                @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
                @Override public void onPageFinished(WebView v,String url){
                    if(dead || !id.equals(ViewerActivity.videoId(url)))return;
                    checkReady();
                }
                @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail d){
                    discard();return true;
                }
            });
            view.setWebChromeClient(new WebChromeClient(){
                @Override public boolean onConsoleMessage(ConsoleMessage msg){return true;}
            });
            script=WebViewCompat.addDocumentStartJavaScript(view,HOLD,Collections.singleton(SITE));
            host.addView(view,0,new FrameLayout.LayoutParams(-1,-1));
            view.loadUrl(SITE+"/v/"+id);
            probe(1);
        }
        void checkReady(){
            if(dead || loaded || !id.equals(ViewerActivity.videoId(view.getUrl())))return;
            view.evaluateJavascript("typeof window.__shuffleActivate==='function' && !!document.querySelector('video#player')",ok->{
                if(!dead && "true".equals(ok)){loaded=true;peak=Math.max(peak,ready());}
            });
        }
        void probe(int attempt){
            // An unrelated stalled subresource can delay onPageFinished after the player is present.
            host.postDelayed(()->{
                if(dead || loaded)return;
                checkReady();
                if(attempt<18)probe(attempt+1);
            },Math.min(attempt*350L,1500L));
        }
        void discard(){
            if(dead)return;
            dead=true;
            host.removeView(view);
            view.destroy();
        }
    }
    int ready(){
        int n=0;
        for(Slot slot:slots.values())if(slot.loaded&&!slot.dead)n++;
        return n;
    }
    int peak(){return peak;}
    String state(){
        StringBuilder out=new StringBuilder(unsupported?"unsupported":"");
        for(Slot slot:slots.values())out.append(slot.dead?"dead":slot.loaded?"ready":slot.view.getProgress()+"%").append(" ");
        return out.toString();
    }
    void fill(List<String> ids){
        if(unsupported)return;
        try{
            if(!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)){unsupported=true;return;}
            Iterator<Slot> iterator=slots.values().iterator();
            while(iterator.hasNext()){
                Slot slot=iterator.next();
                if(!ids.contains(slot.id)||slot.dead||SystemClock.elapsedRealtime()-slot.created>600000){iterator.remove();slot.discard();}
            }
            for(String id:ids){
                if(slots.size()>=2)break;
                if(!id.matches("[0-9]{1,20}") || slots.containsKey(id))continue;
                Slot slot=new Slot(id);
                slots.put(id,slot);
                slot.load();
            }
        }catch(RuntimeException|LinkageError failure){unsupported=true;clear();}
    }
    WebView take(String id){
        Slot slot=slots.remove(id);
        if(slot==null)return null;
        if(slot.dead||!slot.loaded||SystemClock.elapsedRealtime()-slot.created>600000
                || !id.equals(ViewerActivity.videoId(slot.view.getUrl()))){
            slot.discard();return null;
        }
        slot.dead=true;
        slot.script.remove();
        WebView v=slot.view;
        host.removeView(v);
        v.setEnabled(true);v.setFocusable(true);v.setFocusableInTouchMode(true);
        v.setAlpha(1f);
        return v;
    }
    void clear(){
        for(Slot slot:slots.values())slot.discard();
        slots.clear();
    }
}
