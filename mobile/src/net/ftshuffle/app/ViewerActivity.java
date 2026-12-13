package net.ftshuffle.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.webkit.*;
import android.widget.*;

public final class ViewerActivity extends Activity {
    private static final int MATCH=-1, WRAP=-2;
    private static final int INK=0xff13121c;
    private FrameLayout stage,content;
    private LinearLayout tools,bar;
    private TextView link;
    Button prev,heart;
    private Prefs prefs;
    WarmPlayers warm;
    int promoted;
    private PlayerGestures gestures;
    private final java.util.ArrayDeque<String> previous=new java.util.ArrayDeque<>();
    private String previousTarget;
    private boolean shown,completed,immersive,clean,awaitStop,advancing;
    private final PlaybackClock playback=new PlaybackClock();
    private int reconnects;
    private final Runnable reconnect=()->{
        if(this.foreground && !this.leaving && this.retry && this.web!=null && !isDestroyed() && !isFinishing())openSelection();
    };
    private LinearLayout chrome;
    private ProgressBar progress;
    private View full;
    private WebChromeClient.CustomViewCallback exit;
    WebView web;
    Button advance;
    private String address;
    private TextView error;
    private boolean leaving;
    private History history;
    private QueueFiller filler;
    private HandyKey handy;
    private Button key;
    private boolean foreground, waiting, auto, blocked, retry, visible;
    private boolean opening, retryingScript, allowStart;
    int navigation;
    private Preparation check;
    private long started;
    private final Runnable probe=this::probe;
    private final Runnable deadline=()->{
        if(foreground && !leaving && !retry && !visible)
            fail("This check took too long. Tap to try again.");
    };
    private int consecutiveErrors, transition;
    private Runnable stopped;
    private final Runnable timeout=()->{
        if(!waiting)return;
        cancelTransition();
        fail("The queue is empty. Tap Next to keep looking.");
    };

    private int dp(int value){ return Math.round(value*getResources().getDisplayMetrics().density); }
    static boolean allowed(Uri url){
        return url!=null && "https".equals(url.getScheme()) && "faptap.net".equals(url.getEncodedAuthority());
    }
    private Button control(String label, boolean primary) {
        Button b=new Button(this);
        b.setText(label);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setLetterSpacing(0);
        b.setMinHeight(dp(46));
        b.setPadding(dp(16),dp(8),dp(16),dp(8));
        b.setTextColor(primary?INK:Color.WHITE);
        GradientDrawable bg=new GradientDrawable();
        bg.setCornerRadius(dp(15));
        bg.setColor(primary?0xffc5adff:0xff2b2939);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x33ffffff),bg,null));
        return b;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String id=state==null?getIntent().getStringExtra("selected"):state.getString("selected",getIntent().getStringExtra("selected"));
        if(id==null || !id.matches("[0-9]{1,20}")){finish();return;}
        address="https://faptap.net/v/"+id;
        allowStart=state==null;
        getIntent().putExtra("selected",id);
        history=new History(getApplicationContext(),"history.db");
        handy=new HandyKey(this,getIntent().getBooleanExtra("isolatedCheck",false));
        prefs=new Prefs(this);
        clean=prefs.clean();
        filler=new QueueFiller(this,this::queueChanged);
        stage=new FrameLayout(this);
        stage.setBackgroundColor(INK);
        stage.setFitsSystemWindows(true);
        chrome=new LinearLayout(this);
        chrome.setOrientation(LinearLayout.VERTICAL);
        stage.addView(chrome,new FrameLayout.LayoutParams(MATCH,MATCH));
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        chrome.addView(progress,new LinearLayout.LayoutParams(MATCH,dp(3)));
        content=new FrameLayout(this);
        warm=new WarmPlayers(content);
        gestures=new PlayerGestures(stage,()->advance.performClick(),this::goPrevious,this::favorite);
        chrome.addView(content,new LinearLayout.LayoutParams(MATCH,0,1));
        error=new TextView(this);
        error.setGravity(Gravity.CENTER);
        error.setTextColor(Color.WHITE);
        error.setTextSize(17);
        error.setPadding(dp(20),dp(16),dp(20),dp(16));
        error.setBackgroundColor(INK);
        error.setVisibility(View.GONE);
        buildTools();
        bar=new LinearLayout(this);
        bar.setPadding(dp(12),dp(8),dp(12),dp(8));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        Button back=control("Back",false);
        back.setOnClickListener(v->leave(false));
        bar.addView(back,new LinearLayout.LayoutParams(WRAP,WRAP));
        bar.addView(new Space(this),new LinearLayout.LayoutParams(dp(6),1));
        key=control(handy.present()?"Key ✓":"Key",false);
        key.setMinWidth(dp(60));
        key.setPadding(dp(9),dp(8),dp(9),dp(8));
        back.setMinWidth(dp(60));
        back.setPadding(dp(10),dp(8),dp(10),dp(8));
        key.setOnClickListener(v->{
            if(leaving)return;
            warm.clear();
            boolean previous=blocked;
            blocked=true;
            stopProbes();
            if(web!=null)web.evaluateJavascript("window.__shuffleCancelRetry?.();document.querySelectorAll('video').forEach(v=>v.pause())",null);
            handy.edit(this,()->{
                key.setText(handy.present()?"Key ✓":"Key");
                if(web!=null && !isDestroyed() && !isFinishing()){
                    consecutiveErrors=reconnects=0;
                    openSelection();
                }
            },()->{
                if(!isDestroyed() && !isFinishing()){
                    blocked=previous;
                    if(!blocked)schedule(0);
                }
            });
        });
        bar.addView(key,new LinearLayout.LayoutParams(WRAP,WRAP));
        bar.addView(new Space(this),new LinearLayout.LayoutParams(dp(6),1));
        advance=control("Next  →",true);
        advance.setPadding(dp(6),dp(8),dp(6),dp(8));
        advance.setOnClickListener(v->{
            if(waiting){cancelTransition();fail("Search canceled. Tap Next to keep looking.");return;}
            if(leaving)return;
            consecutiveErrors=0;
            leave(true);
        });
        bar.addView(advance,new LinearLayout.LayoutParams(0,WRAP,1));
        chrome.addView(bar,new LinearLayout.LayoutParams(MATCH,WRAP));
        setContentView(stage);
        try {
            web=new WebView(this);
            content.addView(web,new FrameLayout.LayoutParams(MATCH,MATCH));
            content.addView(error,new FrameLayout.LayoutParams(MATCH,MATCH));
            configure(web);
            error.setOnClickListener(v->{
                if(retry && !leaving){consecutiveErrors=reconnects=0;openSelection();}
            });
            openSelection();
        } catch(RuntimeException e){
            if(error.getParent()==null)content.addView(error);
            fail("Could not start the player. Check for Android System WebView updates.");
        }
    }
    private String current(){return getIntent().getStringExtra("selected");}
    private Button tool(String icon,String label,Runnable run){
        Button b=control(icon,false);
        b.setMinWidth(0);b.setPadding(0,0,0,0);b.setTextSize(23);
        b.setContentDescription(label);
        b.setOnClickListener(v->{if(!leaving)run.run();});
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(46),dp(46));
        lp.leftMargin=dp(5);tools.addView(b,lp);return b;
    }
    private void buildTools(){
        tools=new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(12),dp(5),dp(12),0);
        link=new TextView(this);
        link.setTextSize(13);link.setMaxLines(2);
        tools.addView(link,new LinearLayout.LayoutParams(0,WRAP,1));
        prev=tool("↶","Previous video",this::goPrevious);
        heart=tool("♡","Add to favorites",this::favorite);
        tool("⛶","Full screen",()->{if(visible)fullscreen(true);});
        tool("⋯","More",this::options);
        chrome.addView(tools,new LinearLayout.LayoutParams(MATCH,WRAP));
        status();
    }
    private void status(){
        boolean ok=visible && check!=null && check.verified();
        link.setText(ok?"● Handy ready":retry?"● Check failed":leaving?"● Switching":"● Checking");
        link.setTextColor(ok?0xff80e6ce:retry?0xffffb1a3:0xffc7c1d5);
        prev.setEnabled(!leaving&&!previous.isEmpty());
        prev.setAlpha(prev.isEnabled()?1f:.45f);
        heart.setEnabled(visible&&!leaving);
        boolean saved=history.favorite(current());
        heart.setText(saved?"♥":"♡");
        heart.setTextColor(saved?0xffff8db8:0xfff6f2ff);
        heart.setContentDescription(saved?"Remove from favorites":"Add to favorites");
    }
    private void favorite(){
        if(!visible||leaving)return;
        boolean saved=history.toggleFavorite(current());
        status();
        Toast.makeText(this,saved?"Saved to favorites":"Removed from favorites",Toast.LENGTH_SHORT).show();
    }
    private void goPrevious(){
        if(leaving)return;
        while(!previous.isEmpty()){
            String id=previous.pop();
            if(history.blocked(id)||current().equals(id))continue;
            previousTarget=id;
            consecutiveErrors=0;
            leave(true);
            return;
        }
        status();
        Toast.makeText(this,"No previous video",Toast.LENGTH_SHORT).show();
    }
    private void options(){
        String id=current();
        Clip item=history.clip(id);
        boolean author=item!=null&&!item.creator.isEmpty();
        String mode=clean?"Show full page":"Show only the player";
        String[] choices=author?new String[]{mode,"Block video","Block creator"}:new String[]{mode,"Block video"};
        android.app.AlertDialog.Builder d=new android.app.AlertDialog.Builder(this);
        if(item!=null&&!item.tags.isEmpty())d.setTitle(item.tags);
        d.setItems(choices,(x,i)->{
            if(leaving||!id.equals(current()))return;
            if(i==0){clean=!clean;if(visible)stylePlayer();return;}
            history.block(id,i==2);
            warm.clear();
            leave(true);
        }).show();
    }
    private void fullscreen(boolean on){
        if(immersive==on)return;
        immersive=on;
        bar.setVisibility(on?View.GONE:View.VISIBLE);
        tools.setVisibility(on?View.GONE:View.VISIBLE);
        stage.setFitsSystemWindows(!on);
        stage.setSystemUiVisibility(on?5894:0);
        stage.requestApplyInsets();
        if(visible)stylePlayer();
    }
    private void stylePlayer(){
        if(web==null)return;
        web.evaluateJavascript(PlayerPage.style(clean||immersive,prefs.next()),null);
    }
    private void startReadyVideo(){
        boolean start=allowStart && prefs.autoplay() && foreground && hasWindowFocus() && visible
                && !leaving && !blocked && check.verified() && matchesPage(web.getUrl());
        allowStart=false;
        if(!start)return;
        web.evaluateJavascript(PlayerPage.autoplay(current()),null);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent e){
        View surface=foreground && visible && !leaving && (clean||immersive||full!=null)?(full==null?web:full):null;
        if(gestures!=null && gestures.handle(e,surface))return true;
        return super.dispatchTouchEvent(e);
    }
    private void configure(WebView w) {
        w.setBackgroundColor(INK);
        WebSettings settings=w.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(true);
        PlayerPage.protect(w);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w,false);
        w.setWebViewClient(new WebViewClient(){
            @Override public void doUpdateVisitedHistory(WebView v,String url,boolean reload){
                if(v!=web || leaving || isDestroyed() || url==null)return;
                String id=videoId(url);
                if(id==null)return;
                if(!history.seen(id))history.remember(id);
                if(!address.equals("https://faptap.net/v/"+id)){
                    if(!id.equals(current())){
                        if(history.blocked(id)){cover("Video blocked");leave(true);return;}
                        switched(false);
                    }
                    address="https://faptap.net/v/"+id;
                    getIntent().putExtra("selected",id);
                    beginCheck();
                }
            }
            @Override public void onPageFinished(WebView v,String url){
                if(isDestroyed() || isFinishing() || v!=web || url==null || !matchesPage(url))return;
                if(!leaving && !blocked && handy.present())handy.restore(v);
                schedule(0);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                if(v!=web || leaving)return true;
                if(!r.isForMainFrame())return false;
                if(!allowed(r.getUrl()))return true;
                if(videoId(r.getUrl().toString())!=null)cover("Checking video…");
                return false;
            }
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap icon){
                if(v!=web || leaving || isDestroyed())return;
                String id=videoId(url);
                if(id!=null){
                    if(!id.equals(current())){
                        if(history.blocked(id)){cover("Video blocked");leave(true);return;}
                        switched(false);
                    }
                    address="https://faptap.net/v/"+id;
                    getIntent().putExtra("selected",id);
                    beginCheck();
                }else {
                    stopProbes();
                    blocked=true;
                    uncover(false);
                }
                progress.setVisibility(View.VISIBLE);
            }
            @Override public void onPageCommitVisible(WebView v,String url){
                if(v==web && matchesPage(url) && !leaving && !blocked)schedule(0);
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError e){
                if(v==web && !leaving && r.isForMainFrame()) fail("Could not load FapTap. Tap to retry.");
            }
            @Override public void onReceivedHttpError(WebView v,WebResourceRequest r,WebResourceResponse response){
                if(v!=web || leaving || blocked || isDestroyed() || !matchesPage(v.getUrl()))return;
                int status=response.getStatusCode();
                Uri uri=r.getUrl();
                if(r.isForMainFrame()){
                    if(status==404||status==410)broken();
                    else fail("FapTap is temporarily unavailable. Tap to retry.");
                }else if(isSetupFailure(uri,status,r.getMethod())){
                    // The fetch wrapper passes the final setup response back to the site.
                    if(!prefs.retryCsv() || !uri.getPath().contains("/v3/"))broken();
                }
                else if(allowed(uri) && uri.getPath().matches("/api/assets/scripts/[0-9]+[.]csv")
                        && (status==404 || status==410))broken();
                else if("www.handyfeeling.com".equals(uri.getHost()) &&
                        uri.getPath().endsWith("/hssp/setup") && status>=400 && check!=null){
                    if(status==422)setupFailed();
                    else {check.unavailable();schedule(0);}
                }
            }
            @Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail details){
                if(view!=web)return true;
                if(view.getParent()!=null)((ViewGroup)view.getParent()).removeView(view);
                web=null;
                view.destroy();
                if(leaving)cancelTransition();
                fail("Android closed the player. Tap to restart it.");
                return true;
            }
        });
        w.setWebChromeClient(new WebChromeClient(){
            @Override public boolean onConsoleMessage(ConsoleMessage message){
                if(w==web)siteMessage(message.message());
                return true;
            }
            @Override public void onProgressChanged(WebView view,int value){
                if(view!=web)return;
                progress.setProgress(value);
                if(value==100)progress.setVisibility(View.INVISIBLE);
            }
            @Override public void onShowCustomView(View view,CustomViewCallback callback){
                if(w!=web || full!=null || !visible){callback.onCustomViewHidden();return;}
                full=view;
                exit=callback;
                stage.addView(full,new FrameLayout.LayoutParams(MATCH,MATCH));
                chrome.setVisibility(View.GONE);
            }
            @Override public void onHideCustomView(){if(w==web)leaveFull();}
        });
    }
    @Override protected void onSaveInstanceState(Bundle out){
        out.putString("selected",getIntent().getStringExtra("selected"));
        super.onSaveInstanceState(out);
    }
    static String videoId(String url){
        if(url==null)return null;
        Uri uri=Uri.parse(url);
        return allowed(uri) && uri.getEncodedPath().matches("/v/[0-9]{1,20}/?")?uri.getLastPathSegment():null;
    }
    private boolean matchesPage(String url){
        String id=videoId(url);
        return id!=null && id.equals(getIntent().getStringExtra("selected"));
    }
    static boolean isSetupFailure(Uri uri,int status,String method){
        return status==400 && "PUT".equals(method) && "https".equals(uri.getScheme())
            && "www.handyfeeling.com".equals(uri.getEncodedAuthority())
            && ("/api/handy-rest/v3/hssp/setup".equals(uri.getPath())||"/api/handy/v2/hssp/setup".equals(uri.getPath()));
    }
    private void stopProbes(){
        navigation++;
        stage.removeCallbacks(reconnect);
        stage.removeCallbacks(probe);
        stage.removeCallbacks(deadline);
    }
    private void cover(String text){
        visible=false;
        leaveFull();
        fullscreen(false);
        gestures.cancel();
        playback.pause();
        status();
        if(!text.contentEquals(error.getText()))error.setText(text);
        error.setVisibility(View.VISIBLE);
        if(web!=null)web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }
    private void uncover(boolean playable){
        visible=playable;
        status();
        error.setVisibility(View.GONE);
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
    boolean isCovered(){return error.getVisibility()==View.VISIBLE;}
    private void attach(WebView player){
        WebView old=web;
        web=player;
        if(old!=null){
            content.removeView(old);
            old.destroy();
        }
        configure(web);
        content.addView(web,content.indexOfChild(error),new FrameLayout.LayoutParams(MATCH,MATCH));
    }
    private void showSelection(String id){
        WebView preload=warm.take(id);
        if(preload==null){openSelection();return;}
        attach(preload);
        beginCheck();
        progress.setVisibility(View.INVISIBLE);
        int page=navigation;
        preload.evaluateJavascript("typeof window.__shuffleActivate==='function' && (window.__shuffleActivate(),true)",ok->{
            if(page!=navigation || web!=preload || leaving || isFinishing() || isDestroyed())return;
            if(!"true".equals(ok)){openSelection();return;}
            promoted++;
            if(handy.present())handy.restore(preload);
            schedule(0);
        });
    }
    private void openSelection(){
        if(web==null)attach(new WebView(this));
        stopProbes();
        blocked=true;
        retry=false;
        check=null;
        cover("Checking video…");
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        web.loadUrl(address);
        stage.postDelayed(deadline,38000);
    }
    private void beginCheck(){
        stopProbes();
        opening=true;
        retryingScript=false;
        blocked=false;
        retry=false;
        started=android.os.SystemClock.elapsedRealtime();
        check=new Preparation(started);
        cover("Checking video…");
        stage.postDelayed(deadline,36000);
        schedule(150);
    }
    private void schedule(long ms){
        if(!foreground || blocked || leaving || web==null || check==null || isFinishing() || isDestroyed())return;
        stage.removeCallbacks(probe);
        stage.postDelayed(probe,ms);
    }
    // Only read playback state and position. Titles, comments, and connection keys stay in the page.
    private static final String STATUS=
        "((opening)=>{if(location.origin!=='https://faptap.net')return 'other';"
        +"const v=document.querySelector('video#player'),b=document.body;if(!b)return 'wait';"
        +"const age=[...document.querySelectorAll('button')].find(x=>x.offsetWidth&&/18 or older/i.test(x.innerText));"
        +"if(age){if(!document.getElementById('shuffle-cover')){const sheet=document.createElement('style');"
        +"sheet.id='shuffle-cover';sheet.textContent='video#player,div:has(>video#player){opacity:0!important;pointer-events:none!important}';"
        +"document.head.appendChild(sheet)}return 'gate'}"
        +"if(!v&&(/just a moment/i.test(document.title)||document.querySelector('iframe[src*=\"challenges.cloudflare.com\"],#challenge-running,script[src*=\"/cdn-cgi/challenge-platform/\"]')))return 'gate';"
        +"const t=(v?.parentElement?.parentElement?.innerText||b.innerText||'').slice(0,1700);"
        +"if(/failed to prepare|failed to load script|request failed .400./i.test(t))return 'failed';"
        +"if(/source not found|playback error|failed to load video|video (?:is )?(?:unavailable|not found|removed)/i.test(t))return 'source';"
        +"if(!v)return 'wait';"
        +"if(v.error)return 'source';"
        +"if(opening){if(!v.paused)v.pause();"
        +"if(v.readyState>=1&&v.currentTime>0.08&&!v.seeking){"
        +"const first=v.seekable.length?v.seekable.start(0):0;"
        +"if(v.currentTime>first+0.08){v.currentTime=first;return 'wait'}}"
        +"if(v.seeking)return 'wait'}"
        +"if(v.preload!=='auto'&&v.readyState<2)v.preload='auto';"
        +"if(opening&&v.readyState===0&&v.networkState===0&&!v.currentSrc&&!v.src&&!v.srcObject&&!v.querySelector('source[src]'))return 'empty';"
        +"const loaded=v.readyState>=2&&v.videoWidth>0&&v.duration>0;"
        +"if(!v.paused&&!v.seeking&&!v.ended)return (loaded?'playing':'buffer')+Math.round(v.currentTime*1000);"
        +"return loaded?'media':'wait'})";
    private void probe(){
        if(!foreground||blocked||leaving||web==null||check==null || isFinishing()||isDestroyed())return;
        if(!matchesPage(web.getUrl())){schedule(250);return;}
        int page=navigation;
        web.evaluateJavascript((opening?PlayerPage.HOLD:"")+STATUS+"("+opening+")",raw->{
            if(page!=navigation||blocked||leaving||!foreground||web==null||isFinishing()||isDestroyed())return;
            if(!matchesPage(web.getUrl()))return;
            String state=raw==null?"wait":raw.replace("\"","");
            applyStatus(state);
        });
    }
    private void applyStatus(String state){
        long now=android.os.SystemClock.elapsedRealtime();
        if(state.startsWith("playing") || state.startsWith("buffer")){
            boolean loaded=state.startsWith("playing");
            long position;
            try{position=Long.parseLong(state.substring(loaded?7:6));}
            catch(NumberFormatException e){position=0;}
            if(visible && playback.stalled(now,position)){setupFailed();return;}
            state=loaded?"media":"wait";
        }else playback.pause();
        Preparation.Decision result=check.decide(state,handy.present(),now);
        switch(result){
            case GATE:
                stage.removeCallbacks(deadline);
                uncover(false);
                schedule(180);
                break;
            case SHOW:
                stage.removeCallbacks(deadline);
                if(!visible){
                    web.clearHistory();
                    stylePlayer();
                    opening=false;
                    shown=true;
                    reconnects=0;
                    uncover(true);
                    startReadyVideo();
                    queueChanged();
                }
                consecutiveErrors=0;
                schedule(1100);
                break;
            case SKIP:
                setupFailed();
                break;
            case CONNECT:
                if((handy.present()||check.bound()||shown) && prefs.reconnect() && reconnects<3){
                    long delay=new long[]{2000,5000,12000}[reconnects++];
                    web.evaluateJavascript("document.querySelectorAll('video').forEach(v=>v.pause())",null);
                    fail("Reconnecting Handy…\nAttempt "+reconnects+" of 3. Tap to retry now.");
                    stage.postDelayed(reconnect,delay);
                }else if(handy.present()||check.bound())
                    fail("Could not connect to Handy.\nCheck Wi-Fi and your key, then tap to retry.");
                else fail("Tap Key and enter your Handy connection key to check sync.");
                break;
            case RETRY:
                fail("No confirmation from Handy.\nTap to check again.");
                break;
            case WAIT:
                cover(check.verified()?"Loading video…":retryingScript?"Retrying with Handy hosting…":now-started<1500?"Checking video…":"Checking Handy sync…");
                schedule(250);
                break;
        }
    }
    void siteMessage(String message){
        if(message==null || web==null || isDestroyed())return;
        if(message.startsWith("[handy]") && message.contains("url=/hssp/stop ") && stopped!=null){
            if(advancing && Preparation.stopFailed(message)){
                if(previousTarget!=null)previous.push(previousTarget);
                cancelTransition();
                fail("Handy did not confirm the stop request. Check the device before continuing.");
            }else if(message.contains(" resp_body="))stage.post(stopped);
            return;
        }
        if(check==null || blocked || leaving || !matchesPage(web.getUrl()))return;
        if("[Shuffle] manual play".equals(message) && visible && foreground){
            Toast.makeText(this,"Tap Play to start the video.",Toast.LENGTH_SHORT).show();
            return;
        }
        if("[Shuffle] retry CSV".equals(message) && !retryingScript){
            retryingScript=true;
            check.retryScript(android.os.SystemClock.elapsedRealtime());
            stage.removeCallbacks(deadline);
            stage.postDelayed(deadline,30000);
            schedule(0);
            return;
        }
        if("[Shuffle] ended".equals(message) && visible && foreground){
            completed=true;
            if(prefs.next()){
                awaitStop=true;
                leave(true);
            }
            return;
        }
        if(!message.startsWith("[handy]")&&!message.startsWith("[Player]"))return;
        check.message(message,android.os.SystemClock.elapsedRealtime());
        if(check.rejected()){
            // A failed temporary upload can also return the original 400.
            boolean badLink=message.contains("(400)")||message.contains("http_400")||message.contains("HTTP_400");
            if(message.contains("invalid script") || (badLink && !prefs.retryCsv()))broken();
            else setupFailed();
        }
        else if(check.offline() || message.contains("/hssp/setup ") || message.contains("failed to prepare")
                || message.contains("State changed: ERROR"))schedule(0);
    }
    private void broken(){
        if(!leaving&&!blocked&&web!=null&&!isFinishing()&&!isDestroyed())history.broken(current());
        setupFailed();
    }
    private void setupFailed(){
        if(leaving || blocked || web==null || isFinishing() || isDestroyed())return;
        if(check!=null)check.reject();
        if(!foreground)return;
        if(++consecutiveErrors>6){
            fail("Several videos failed in a row.\nCheck Handy or tap Next.");
            return;
        }
        auto=true;
        cover("Checking the next video…");
        leave(true);
    }
    private void queueChanged(){
        if(isDestroyed() || isFinishing())return;
        int ready=history.ready();
        if(waiting && foreground && ready>0){useQueue();return;}
        if(waiting && QueueFiller.limited()){
            cancelTransition();
            fail("FapTap is limiting requests. Wait two minutes, then tap Next.");
            return;
        }
        if(visible && foreground && !leaving && !blocked && prefs.preload())warm.fill(history.upcoming(2));
        advance.setEnabled(!leaving || waiting);
        advance.setText(waiting?"Searching… Cancel":(ready>0?"Next · "+ready:"Next  →"));
    }
    private void cancelTransition(){
        transition++;
        stage.removeCallbacks(timeout);
        stopped=null;
        awaitStop=false;
        advancing=false;
        waiting=false;
        auto=false;
        leaving=false;
        previousTarget=null;
        status();
        queueChanged();
    }
    private void useQueue(){
        if(!foreground || isFinishing() || isDestroyed())return;
        String id=previousTarget!=null?previousTarget:history.take();
        if(id==null){
            if(!waiting){
                waiting=true;
                stage.postDelayed(timeout,45000);
                filler.start();
            }
            queueChanged();
            return;
        }
        switched(previousTarget!=null);
        allowStart=true;
        address="https://faptap.net/v/"+id;
        getIntent().putExtra("selected",id);
        cancelTransition();
        showSelection(id);
    }
    private void record(){
        if(shown)history.record(current(),Math.max(1,playback.watched()),completed);
    }
    private void switched(boolean backwards){
        record();
        if(shown&&!backwards&&!history.blocked(current())){
            previous.push(current());
            if(previous.size()>100)previous.removeLast();
        }
        playback.reset();
        shown=completed=false;
        reconnects=0;
    }
    private void fail(String message){
        stopProbes();
        if(web!=null)web.evaluateJavascript("window.__shuffleCancelRetry?.()",null);
        blocked=true;
        retry=true;
        cover(message);
        progress.setVisibility(View.INVISIBLE);
    }
    private void leaveFull(){
        if(full==null)return;
        stage.removeView(full);
        full=null;
        chrome.setVisibility(View.VISIBLE);
        WebChromeClient.CustomViewCallback callback=exit;
        exit=null;
        callback.onCustomViewHidden();
    }
    private void leave(boolean next){
        if(leaving && next)return;
        if(leaving)cancelTransition();
        leaving=true;
        advancing=next;
        stopProbes();
        gestures.cancel();
        if(!next)record();
        if(next && !auto)cover(previousTarget==null?"Loading the next video…":"Returning to the previous video…");
        int ticket=++transition;
        advance.setEnabled(false);
        Runnable close=()->{
            if(ticket!=transition || isDestroyed()||isFinishing())return;
            transition++;
            stopped=null;
            if(next)useQueue(); else finish();
        };
        if(web==null){close.run();return;}
        stopped=close;
        Runnable unconfirmed=()->{
            if(ticket!=transition || isFinishing() || isDestroyed())return;
            if(next && prefs.autoplay()){
                if(previousTarget!=null)previous.push(previousTarget);
                cancelTransition();
                fail("Handy did not confirm the stop request. Check the device before continuing.");
            }else close.run();
        };
        // Keep the page alive while its pause handler sends the stop request.
        web.evaluateJavascript("(()=>{window.__shuffleCancelRetry?.();const active=[...document.querySelectorAll('video')].filter(v=>!v.paused&&!v.ended);active.forEach(v=>v.pause());return active.some(v=>!v.muted||v.id==='player'||!v.autoplay)})()",wasPlaying->{
            if(ticket!=transition||isFinishing()||isDestroyed())return;
            if(awaitStop || "true".equals(wasPlaying)){
                advance.setText("Pausing…");
                stage.postDelayed(unconfirmed,2500);
            } else close.run();
        });
        stage.postDelayed(unconfirmed,3500);
    }
    @Override public void onBackPressed(){ if(full!=null)leaveFull(); else if(immersive)fullscreen(false); else leave(false); }
    @Override protected void onPause(){
        foreground=false;
        allowStart=false;
        if(stage==null){super.onPause();return;}
        playback.pause();
        if(playback.watched()>0||completed)record();
        gestures.cancel();
        warm.clear();
        stopProbes();
        if(filler!=null)filler.stop();
        if(leaving && !isFinishing()){
            if(auto && check!=null)check.reject();
            cancelTransition();
        }
        if(web!=null){
            web.evaluateJavascript("window.__shuffleCancelRetry?.();document.querySelectorAll('video').forEach(v=>v.pause())",null);
            web.onPause();
            CookieManager.getInstance().flush();
        }
        super.onPause();
    }
    @Override protected void onResume(){
        super.onResume();
        foreground=true;
        if(web!=null){
            web.onResume();
            filler.start();
            queueChanged();
            if(retry && reconnects>0 && reconnects<3 && prefs.reconnect())stage.postDelayed(reconnect,2000);
            else if(!blocked)schedule(0);
            if(!visible && !retry && !blocked)stage.postDelayed(deadline,36000);
        }
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level>=TRIM_MEMORY_RUNNING_LOW && warm!=null)warm.clear();
    }
    @Override protected void onDestroy(){
        if(warm!=null)warm.clear();
        transition++;
        if(filler!=null)filler.stop();
        if(stage!=null)stage.removeCallbacks(timeout);
        leaveFull();
        if(web!=null){
            ((ViewGroup)web.getParent()).removeView(web);
            web.destroy();
            web=null;
        }
        if(history!=null)history.close();
        super.onDestroy();
    }
}
