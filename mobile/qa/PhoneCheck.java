package net.ftshuffle.app;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class PhoneCheck extends Instrumentation {
    private boolean capture;
    private String position(ViewerActivity viewer)throws Exception{
        AtomicReference<String> result=new AtomicReference<>();
        CountDownLatch read=new CountDownLatch(1);
        runOnMainSync(()->viewer.web.evaluateJavascript("(()=>{const v=document.querySelector('video#player');return v?[v.paused,v.readyState,Math.round(v.currentTime*1000),v.seekable.length?v.seekable.start(0):null]:null})()",r->{result.set(r);read.countDown();}));
        must(read.await(3,TimeUnit.SECONDS),"position query timeout");
        return result.get();
    }
    private Dialog overlay;
    private static ScrollView scrollArea(View v){
        if(v instanceof ScrollView)return (ScrollView)v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                ScrollView found=scrollArea(group.getChildAt(i));
                if(found!=null)return found;
            }
        }
        return null;
    }
    private void captureUi(Activity a,Bundle out,String name){
        if(!capture)return;
        runOnMainSync(()->{
            View root=a.getWindow().getDecorView();
            float scale=420f/root.getWidth();
            android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(420,Math.round(root.getHeight()*scale),android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas=new android.graphics.Canvas(image);
            canvas.scale(scale,scale);
            root.draw(canvas);
            if(overlay!=null){
                View dialog=overlay.getWindow().getDecorView();
                int[] offset=new int[2];
                dialog.getLocationOnScreen(offset);
                canvas.drawColor(Math.round(overlay.getWindow().getAttributes().dimAmount*255)<<24);
                canvas.translate(offset[0],offset[1]);
                dialog.draw(canvas);
            }
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,bytes);
            out.putString(name,android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP));
            image.recycle();
        });
    }
    private void checkClear(Activity a)throws Exception {
        java.lang.reflect.Field db=MainActivity.class.getDeclaredField("history");
        java.lang.reflect.Field count=MainActivity.class.getDeclaredField("count");
        java.lang.reflect.Field dialog=MainActivity.class.getDeclaredField("clearDialog");
        java.lang.reflect.Method refresh=MainActivity.class.getDeclaredMethod("idle");
        db.setAccessible(true); count.setAccessible(true); dialog.setAccessible(true); refresh.setAccessible(true);
        History original=(History)db.get(a);
        AtomicReference<Throwable> problem=new AtomicReference<>();
        try(History isolated=new History(a,null)){
            isolated.remember("71");
            isolated.offer("72");
            runOnMainSync(()->{
                try {
                    db.set(a,isolated);
                    refresh.invoke(a);
                    ((View)count.get(a)).performClick();
                    must(isolated.count()==1 && db.get(a)==isolated,"confirmed too early");
                    ((AlertDialog)dialog.get(a)).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                } catch(Throwable t){problem.set(t);}
            });
            waitForIdleSync();
            runOnMainSync(()->{
                try{
                    must(isolated.count()==0 && isolated.ready()==1,"clear click");
                    must(!((View)count.get(a)).isEnabled(),"count not refreshed");
                }catch(Throwable t){problem.set(t);}
                finally{
                    try{db.set(a,original);refresh.invoke(a);}catch(Throwable t){problem.set(t);}
                }
            });
            must(problem.get()==null,"history dialog");
        }
    }
    private void checkAutofill(Activity a,Bundle out) throws Exception {
        HandyKey demo=new HandyKey(a,true);
        String example=java.util.UUID.randomUUID().toString().replace("-","");
        must(demo.save(example),"store temporary test key");
        CountDownLatch filled=new CountDownLatch(1);
        AtomicReference<android.webkit.WebView> test=new AtomicReference<>();
        AtomicBoolean valid=new AtomicBoolean();
        runOnMainSync(()->{
            android.webkit.WebView v=new android.webkit.WebView(a){
                @Override public void reload(){
                    evaluateJavascript("(()=>{let o=JSON.parse(localStorage.getItem('handy'));localStorage.removeItem('handy');return o.key==='"+example+"'&&o.offset===7})()",value->{
                        valid.set("true".equals(value));
                        filled.countDown();
                    });
                }
            };
            test.set(v);
            v.getSettings().setBlockNetworkLoads(true);
            v.getSettings().setJavaScriptEnabled(true);
            v.getSettings().setDomStorageEnabled(true);
            v.setWebViewClient(new android.webkit.WebViewClient(){
                @Override public void onPageFinished(android.webkit.WebView page,String url){
                    out.putBoolean("allowed_url",HandyKey.allowed(page.getUrl()));
                    page.evaluateJavascript("(()=>[location.protocol==='https:',location.host==='faptap.net',location.pathname==='/v/9999999999999999999',!!localStorage.getItem('handy')])()",r->out.putString("isolated_page",r));
                    demo.restore(page);
                }
            });
            a.addContentView(v,new ViewGroup.LayoutParams(2,2));
            v.loadDataWithBaseURL("https://faptap.net/v/9999999999999999999",
                "<html><script>localStorage.setItem('handy',JSON.stringify({offset:7}))</script></html>",
                "text/html","UTF-8","https://faptap.net/v/9999999999999999999");
        });
        try {must(filled.await(8,TimeUnit.SECONDS)&&valid.get(),"isolated webview autofill");}
        finally {
            runOnMainSync(()->{
                android.webkit.WebView v=test.get();
                ((ViewGroup)v.getParent()).removeView(v);
                v.destroy();
            });
            demo.forget();
        }
    }
    @Override public void onCreate(Bundle b) {
        Prefs.checks=true;
        capture="true".equals(b.getString("capture"));
        super.onCreate(b);
        start();
    }
    @Override public void callActivityOnCreate(Activity a,Bundle state){
        if(a instanceof ViewerActivity)a.getIntent().putExtra("isolatedCheck",true);
        super.callActivityOnCreate(a,state);
    }
    private static void must(boolean condition,String failure){
        if(!condition) throw new AssertionError(failure);
    }
    private static Button button(View v){
        if(v instanceof Button) return (Button)v;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++){
                Button found=button(group.getChildAt(i));
                if(found!=null) return found;
            }
        }
        return null;
    }
    private boolean covered(ViewerActivity v){
        AtomicBoolean result=new AtomicBoolean();
        runOnMainSync(()->result.set(v.isCovered()));
        return result.get();
    }
    private static void warmScope(){
        for(String url:new String[]{
                "https://faptap.net/v/42", "https://faptap.net/api/videos/42",
                "https://faptap.net/api/videos/42/bunny-sources", "https://faptap.net/api/assets/scripts/42.csv",
                "https://faptap.net/assets/index.js", "https://video.b-cdn.net/stream/playlist.m3u8"}){
            android.net.Uri uri=android.net.Uri.parse(url);
            must(WarmPlayers.permitted(uri,"GET"),"warm request blocked");
            must(!WarmPlayers.permitted(uri,"PUT") && !WarmPlayers.permitted(uri,"POST"),"warm write permitted");
        }
        must(WarmPlayers.permitted(android.net.Uri.parse("https://video.b-cdn.net/stream/0.ts"),"HEAD"),
                "warm HEAD blocked");
        for(String url:new String[]{
                "https://www.handyfeeling.com/api/handy-rest/v3/connected",
                "https://www.handyfeeling.com/api/handy-rest/v3/hssp/setup",
                "https://faptap.net/api/handy/v3/token", "https://faptap.net/api/videos/42/view",
                "http://faptap.net/v/42", "https://faptap.net:8080/v/42", "https://u@faptap.net/v/42",
                "https://faptap.net.example.org/v/42", "https://video.b-cdn.net.example.org/test.ts"}){
            must(!WarmPlayers.permitted(android.net.Uri.parse(url),"GET"),"unsafe warm request");
        }
    }
    private void checkWarmAndFavorite(ViewerActivity viewer,History db,String selected,Bundle out) throws Exception {
        long end=android.os.SystemClock.elapsedRealtime()+14000;
        AtomicInteger peak=new AtomicInteger();
        do {
            runOnMainSync(()->peak.set(viewer.warm==null?0:viewer.warm.peak()));
            if(peak.get()>=2)break;
            Thread.sleep(100);
        } while(android.os.SystemClock.elapsedRealtime()<end);
        out.putInt("warm_peak",peak.get());
        if(peak.get()<2){
            runOnMainSync(()->{
                ViewGroup host=(ViewGroup)viewer.web.getParent();
                for(int i=0;i<host.getChildCount();i++){
                    View child=host.getChildAt(i);
                    if(!(child instanceof android.webkit.WebView)||child==viewer.web)continue;
                    String field="slot_"+i;
                    ((android.webkit.WebView)child).evaluateJavascript("[typeof window.__shuffleActivate,typeof window.__shuffleRelease,location.pathname.startsWith('/v/'),!!document.querySelector('video#player'),document.readyState,!!document.querySelector('#challenge-running'),document.body.innerText.length]",r->out.putString(field,r));
                }
            });
            Thread.sleep(500);
        }
        runOnMainSync(()->{
            out.putString("warm_state",viewer.warm.state());
            out.putBoolean("warm_focus",viewer.hasWindowFocus());
            out.putBoolean("warm_visible",!viewer.isCovered());
            out.putBoolean("rate_limited",QueueFiller.limited());
        });
        must(peak.get()>=2,"fewer than two warmed players");
        must(!db.favorite(selected),"unexpected pre-existing favorite");
        runOnMainSync(()->viewer.heart.performClick());
        must(db.favorite(selected),"heart failed to add");
        runOnMainSync(()->viewer.heart.performClick());
        must(!db.favorite(selected),"heart failed to remove");
        out.putBoolean("heart_roundtrip",true);
    }
    private void checkPrevious(ViewerActivity viewer,String first,String failed,History db,Bundle out) throws Exception {
        must(db.blocked(failed),"failed 400 item not blocked");
        out.putBoolean("blocked_after_400",true);
        runOnMainSync(()->viewer.prev.performClick());
        AtomicBoolean previous=new AtomicBoolean();
        long end=android.os.SystemClock.elapsedRealtime()+6500;
        do {
            runOnMainSync(()->previous.set(first.equals(viewer.getIntent().getStringExtra("selected"))
                    && viewer.web!=null && first.equals(ViewerActivity.videoId(viewer.web.getUrl()))));
            if(previous.get())break;
            Thread.sleep(50);
        } while(android.os.SystemClock.elapsedRealtime()<end);
        must(previous.get(),"previous did not return to first successful video");
        out.putBoolean("previous_successful",true);
    }
    private void fixture(ViewerActivity viewer,String selected,boolean good)throws Exception{
        String url="https://faptap.net/v/"+selected;
        String html="<html><style>body{background:#13121c;color:white}video{opacity:0}div::after{content:'Shuffle player test';position:fixed;inset:45% 0;text-align:center}</style><body><main><div><video id='player'></video>"
                +(good?"":"<p>Failed to prepare video</p>")
                +"</div></main><script>const video=document.querySelector('video');"
                +"Object.defineProperties(video,{readyState:{value:4},duration:{value:40},videoWidth:{value:640},currentTime:{value:30,writable:true}});"
                +"console.log('"+PreparationTest.CONNECTED+"');"
                +"</script></body></html>";
        runOnMainSync(()->viewer.web.loadDataWithBaseURL(url,html,"text/html","UTF-8",url));
        Thread.sleep(700);
        must(covered(viewer),"revealed before preparation");
        if(good){
            runOnMainSync(()->viewer.web.evaluateJavascript("console.log('"+PreparationTest.SETUP+"')",null));
            for(int i=0;i<35 && covered(viewer);i++)Thread.sleep(100);
            must(!covered(viewer),"accepted setup stayed hidden");
        }
    }
    private String evaluate(ViewerActivity viewer,String code)throws Exception{
        AtomicReference<String> result=new AtomicReference<>();
        CountDownLatch done=new CountDownLatch(1);
        runOnMainSync(()->viewer.web.evaluateJavascript(code,r->{result.set(r);done.countDown();}));
        must(done.await(3,TimeUnit.SECONDS),"player evaluation timed out");
        return result.get();
    }
    private void checkAutoplay(ViewerActivity viewer,Bundle out)throws Exception{
        Prefs prefs=new Prefs(viewer);
        prefs.store.edit().putBoolean("autoplay",true).commit();
        try {
            String data;
            try(java.io.InputStream in=viewer.getAssets().open("silent.webm");
                java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];
                for(int n;(n=in.read(buffer))!=-1;)bytes.write(buffer,0,n);
                data=android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP);
            }
            String html="<html><body style='background:#13121c;color:white'><div>Shuffle playback test"
                +"<video id='player' playsinline preload='auto' src='data:video/webm;base64,"+data+"'></video></div>"
                +"<script>window.starts=[];window.attempt='none';player.onplay=()=>starts.push(player.currentTime);"
                +"player.play=function(){attempt='play';return HTMLMediaElement.prototype.play.call(this).catch(e=>{attempt=e.name;throw e})};"
                +"console.log('"+PreparationTest.CONNECTED+"');</script></body></html>";
            String before=viewer.getIntent().getStringExtra("selected");
            runOnMainSync(()->viewer.advance.performClick());
            for(int i=0;i<80&&before.equals(viewer.getIntent().getStringExtra("selected"));i++)Thread.sleep(50);
            String id=viewer.getIntent().getStringExtra("selected");
            must(!before.equals(id),"autoplay Next transition");
            String url="https://faptap.net/v/"+id;
            runOnMainSync(()->viewer.web.loadDataWithBaseURL(url,html,"text/html","UTF-8",url));
            for(int i=0;i<50 && !"true".equals(evaluate(viewer,"!!window.starts&&player.readyState>=2"));i++)Thread.sleep(100);
            evaluate(viewer,"player.play()");
            Thread.sleep(250);
            must("true".equals(evaluate(viewer,"!!window.starts&&player.readyState>=2&&player.paused&&!starts.length")) && covered(viewer),"played before setup");
            evaluate(viewer,"console.log('"+PreparationTest.SETUP+"')");
            for(int i=0;i<50 && !"true".equals(evaluate(viewer,"player.currentTime>0.15&&!player.paused"));i++)Thread.sleep(100);
            String actual=evaluate(viewer,"[starts.length,starts[0]<0.1,player.currentTime>0.15,!player.paused,!player.muted]");
            must("[1,true,true,true,true]".equals(actual) && !covered(viewer),"autoplay state "+actual+
                evaluate(viewer,"[attempt,document.hidden,!!window.__shuffleRelease,player.readyState,player.currentTime]"));
            evaluate(viewer,"player.pause();player.currentTime=2");
            Thread.sleep(1500);
            must("true".equals(evaluate(viewer,"player.paused&&starts.length===1&&Math.abs(player.currentTime-2)<0.1")),"pause or seek overridden");
            out.putBoolean("verified_autoplay_and_manual_pause",true);
            runOnMainSync(()->viewer.siteMessage("[Shuffle] ended"));
            evaluate(viewer,"player.play()");
            Thread.sleep(350);
            runOnMainSync(()->viewer.advance.performClick());
            Thread.sleep(3800);
            must(covered(viewer)&&id.equals(viewer.getIntent().getStringExtra("selected")),"advanced without stop confirmation");
            out.putBoolean("missing_stop_blocks_autoplay",true);
        } finally {prefs.store.edit().putBoolean("autoplay",false).commit();}
    }
    private void checkEnd(ViewerActivity viewer,String first,History saved,Bundle out)throws Exception{
        Prefs p=new Prefs(viewer);
        p.store.edit().putBoolean("auto",true).commit();
        fixture(viewer,first,true);
        runOnMainSync(()->{
            viewer.siteMessage("[Shuffle] ended");
            viewer.siteMessage("[handy] url=/hssp/stop resp_body={\"success\":false}");
        });
        Thread.sleep(1700);
        must(covered(viewer) && first.equals(viewer.getIntent().getStringExtra("selected")) && !saved.blocked(first),"advanced on stop error");
        out.putBoolean("stop_error_pauses",true);
        fixture(viewer,first,true);
        AtomicBoolean styled=new AtomicBoolean();
        runOnMainSync(()->viewer.web.evaluateJavascript("(()=>{const v=document.querySelector('video');v.loop=true;return getComputedStyle(v.parentElement).position==='fixed'})()",r->styled.set("true".equals(r))));
        Thread.sleep(200);
        must(styled.get(),"clean mode");
        AtomicBoolean loopOff=new AtomicBoolean();
        runOnMainSync(()->viewer.web.evaluateJavascript("(()=>{const v=document.querySelector('video');v.dispatchEvent(new Event('ended'));return !v.loop})()",r->loopOff.set("true".equals(r))));
        Thread.sleep(450);
        must(loopOff.get() && first.equals(viewer.getIntent().getStringExtra("selected")),"loop or premature transition");
        runOnMainSync(()->viewer.siteMessage("[handy] url=/hssp/stop resp_body={}"));
        for(int i=0;i<60 && first.equals(viewer.getIntent().getStringExtra("selected"));i++)Thread.sleep(50);
        String after=viewer.getIntent().getStringExtra("selected");
        must(!after.equals(first) && saved.seen(after),"end advance failed");
        Thread.sleep(1600);
        must(after.equals(viewer.getIntent().getStringExtra("selected")),"advanced twice");
        p.store.edit().putBoolean("auto",false).commit();
        out.putBoolean("clean_auto_end_stop",true);
        fixture(viewer,after,true);
        AtomicInteger initial=new AtomicInteger();
        runOnMainSync(()->{
            initial.set(viewer.navigation);
            viewer.siteMessage(PreparationTest.CONNECTED.replace("true","false"));
        });
        Thread.sleep(700);
        must(covered(viewer),"offline not covered");
        AtomicBoolean reloaded=new AtomicBoolean();
        for(int i=0;i<70&&!reloaded.get();i++){
            runOnMainSync(()->reloaded.set(viewer.navigation>=initial.get()+3));
            Thread.sleep(70);
        }
        must(reloaded.get() && after.equals(viewer.getIntent().getStringExtra("selected")) && !saved.blocked(after),"did not reconnect in place");
        out.putBoolean("reconnect_same_clip",true);
    }
    private String waitForContent(ViewerActivity viewer) throws Exception {
        AtomicReference<String> result=new AtomicReference<>();
        for(int i=0;i<35;i++){
            CountDownLatch read=new CountDownLatch(1);
            runOnMainSync(()->{
                if(viewer.web==null){read.countDown();return;}
                viewer.web.evaluateJavascript("(()=>{let s=document.body?.innerText||''; if(/18 or older|adults only/i.test(s))return 'age'; if(/failed to prepare|failed to load video/i.test(s))return 'error'; if(document.querySelector('video#player'))return 'player'; if(/cloudflare|verify you are human/i.test(s))return 'challenge'; return 'loading';})()",v->{result.set(v);read.countDown();});
            });
            read.await(2,TimeUnit.SECONDS);
            if(result.get()!=null && !result.get().contains("loading")) break;
            Thread.sleep(500);
        }
        return result.get();
    }
    @Override public void onStart(){
        Bundle out=new Bundle();
        try {
            Context c=getTargetContext();
            must(Prefs.checks && android.os.Build.VERSION.SDK_INT>=28,"isolated check context required");
            android.webkit.WebView.setDataDirectorySuffix("checks");
            must(new Prefs(c).store.edit().clear().commit(),"isolated preferences");
            warmScope();
            out.putBoolean("warm_scope",true);
            HistoryCheck.run(c);
            PreparationTest.main(new String[0]);
            out.putBoolean("preparation_cases",true);
            must("42".equals(ViewerActivity.videoId("https://faptap.net/v/42/?x=1")) &&
                ViewerActivity.videoId("https://example.com/v/42")==null &&
                ViewerActivity.videoId("https://faptap.net/v/42/bad")==null,"viewer paths");
            out.putBoolean("capacity_500_race_migration",true);
            KeyCheck.run(c);
            out.putBoolean("key_roundtrip_and_scope",true);
            must(ViewerActivity.isSetupFailure(android.net.Uri.parse("https://www.handyfeeling.com/api/handy-rest/v3/hssp/setup"),400,"PUT"),"missing setup failure");
            must(!ViewerActivity.isSetupFailure(android.net.Uri.parse("https://www.handyfeeling.com/api/handy-rest/v3/hssp/play"),400,"PUT"),"unrelated failure");
            History saved=new History(c,"history.db");
            must("phone-check-history.db".equals(saved.getDatabaseName()),"isolated test database required");
            out.putBoolean("isolated_db_prefs",true);
            boolean cold=saved.ready()==0;
            Activity a=startActivitySync(new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            checkClear(a);
            captureUi(a,out,"main_ui");
            if(capture){
                runOnMainSync(()->overlay=new Library(a,saved,()->{}).settings());
                waitForIdleSync();
                Thread.sleep(400);
                captureUi(a,out,"settings_ui");
                runOnMainSync(()->{
                    ScrollView area=scrollArea(overlay.getWindow().getDecorView());
                    if(area!=null)area.scrollTo(0,area.getChildAt(0).getHeight());
                });
                waitForIdleSync();
                Thread.sleep(450);
                captureUi(a,out,"options_ui");
                runOnMainSync(()->{overlay.dismiss();overlay=null;});
                waitForIdleSync();
            }
            AtomicReference<Throwable> gestureFailure=new AtomicReference<>();
            runOnMainSync(()->{try{GestureCheck.run(a);}catch(Throwable t){gestureFailure.set(t);}});
            must(gestureFailure.get()==null,"gesture check "+gestureFailure.get());
            out.putBoolean("gestures",true);
            out.putBoolean("clear_dialog_isolated",true);
            if(cold){
                AtomicBoolean ok=new AtomicBoolean();
                runOnMainSync(()->{
                    Button b=button(a.getWindow().getDecorView());
                    if (b!=null && b.getWidth()>0 && b.isShown()){
                        String start=b.getText().toString();
                        b.performClick();
                        if("Cancel".contentEquals(b.getText())){
                            b.performClick();
                            ok.set(start.contentEquals(b.getText()));
                        }
                    }
                });
                must(ok.get(),"layout and cancel");
                out.putBoolean("layout_and_cancel",ok.get());
            }
            ActivityMonitor guard=addMonitor(ViewerActivity.class.getName(),null,false);
            runOnMainSync(()->button(a.getWindow().getDecorView()).performClick());
            ViewerActivity viewer=(ViewerActivity)guard.waitForActivityWithTimeout(50000);
            must(viewer!=null,"viewer timeout");
            removeMonitor(guard);
            waitForIdleSync();
            java.util.Set<String> used=new java.util.HashSet<>();
            String first=null,failed=null;
            for(int round=1;round<=4;round++){
                String selected=viewer.getIntent().getStringExtra("selected");
                if(round==1)first=selected;
                if(round==2)failed=selected;
                must(used.add(selected)&&saved.seen(selected),"missing id or duplicate");
                String state=waitForContent(viewer);
                out.putString("page"+round,state);
                must("\"age\"".equals(state)||"\"player\"".equals(state),"page unavailable");
                AtomicBoolean correct=new AtomicBoolean();
                runOnMainSync(()->correct.set(viewer.web.getUrl().startsWith("https://faptap.net/v/"+selected)&&viewer.web.getSettings().getMediaPlaybackRequiresUserGesture() && viewer.advance.isShown()));
                must(correct.get(),"wrong viewer state");
                if(round==4){
                    checkPrevious(viewer,first,failed,saved,out);
                    checkEnd(viewer,first,saved,out);
                    checkAutoplay(viewer,out);
                    used.add(viewer.getIntent().getStringExtra("selected"));
                    break;
                }
                int minimum=round==1?6:3;
                long deadline=android.os.SystemClock.elapsedRealtime()+80000;
                while(saved.ready()<minimum && android.os.SystemClock.elapsedRealtime()<deadline) Thread.sleep(100);
                out.putInt("ready"+round,saved.ready());
                must(saved.ready()>=minimum,"background picks");
                out.putInt("peak_checks",QueueFiller.peakChecks());
                must(QueueFiller.peakChecks()>1,"sequential only");
                boolean manual=round==1, plainError=round==3;
                if(manual && capture && covered(viewer)){
                    Thread.sleep(4800);
                    if(covered(viewer))captureUi(viewer,out,"connect_ui");
                    out.putString("cold_position",position(viewer));
                }
                if(manual||plainError)fixture(viewer,selected,manual);
                if(manual){
                    out.putBoolean("masked_until_setup",true);
                    checkWarmAndFavorite(viewer,saved,selected,out);
                    must(position(viewer).startsWith("[true,4,0,"),"started at a stale position");
                    AtomicBoolean released=new AtomicBoolean();
                    runOnMainSync(()->viewer.web.evaluateJavascript("(()=>{const v=document.querySelector('video');let seen=false;v.addEventListener('play',()=>seen=true,{once:true});v.dispatchEvent(new Event('play'));return seen&&!window.__shuffleRelease&&HTMLMediaElement.prototype.play.name==='play'})()",r->released.set("true".equals(r))));
                    runOnMainSync(()->viewer.web.evaluateJavascript("document.querySelector('video').currentTime=18",null));
                    Thread.sleep(1350);
                    must(released.get(),"play still blocked after setup");
                    must(position(viewer).startsWith("[true,4,18000,"),"user seek was reset");
                    out.putBoolean("start_at_zero_and_keep_seek",true);
                    captureUi(viewer,out,"player_ui");
                }
                long started=android.os.SystemClock.elapsedRealtime();
                runOnMainSync(()->{
                    if(manual)viewer.advance.performClick();
                    else if(!plainError){
                        String failure="[Player] Handy: failed to prepare script: Error: Request failed (400)";
                        viewer.siteMessage(failure);
                        viewer.siteMessage(failure);
                    }
                });
                AtomicBoolean changed=new AtomicBoolean();
                for(int i=0;i<350&&!changed.get();i++){
                    runOnMainSync(()->changed.set(!selected.equals(viewer.getIntent().getStringExtra("selected"))));
                    if(!changed.get())Thread.sleep(15);
                }
                if(!changed.get())runOnMainSync(()->{
                    out.putBoolean("has_focus",viewer.hasWindowFocus());
                    out.putBoolean("enabled",viewer.advance.isEnabled());
                    out.putBoolean("is_finishing",viewer.isFinishing());
                });
                must(changed.get(),"navigation timed out");
                out.putLong(manual?"next_dispatch_ms":plainError?"generic_error_ms":"simulated_400_dispatch_ms",android.os.SystemClock.elapsedRealtime()-started);
                if(manual){
                    AtomicInteger promoted=new AtomicInteger();
                    for(int i=0;i<60 && promoted.get()==0;i++){
                        runOnMainSync(()->promoted.set(viewer.promoted));
                        if(promoted.get()==0)Thread.sleep(40);
                    }
                    out.putInt("promoted",promoted.get());
                    must(promoted.get()>0,"warm player not promoted");
                    Thread.sleep(1200);
                    String at=position(viewer);
                    out.putString("promoted_position",at);
                    must(at!=null && at.startsWith("[true,") && new org.json.JSONArray(at).getInt(2)<100,"hidden player advanced");
                }
                Thread.sleep(500);
            }
            out.putInt("remaining_ready",saved.ready());
            runOnMainSync(viewer::finish);
            waitForIdleSync();
            for(String testId:used)saved.rollback(testId);
            saved.close();
            out.putBoolean("embedded_next",true);
            checkAutofill(a,out);
            out.putBoolean("offline_autofill",true);
            runOnMainSync(a::finish);
            waitForIdleSync();
            PickerTest.main(new String[0]);
            out.putBoolean("offline_tests",true);
            History sample=new History(c,"check.db");
            String id="2000000000000000001";
            must(sample.seen(id)||sample.remember(id),"save");
            sample.close();
            History reopened=new History(c,"check.db");
            must(reopened.seen(id)&&!reopened.remember(id)&&reopened.count()==1,"unique after reopen");
            reopened.rollback(id);
            must(!reopened.seen(id),"rollback");
            reopened.close();
            out.putBoolean("persistent_history",true);
            out.putString("result","PASS");
            finish(Activity.RESULT_OK,out);
        } catch(Throwable e){
            out.putString("failure",e.getClass().getSimpleName()+" "+String.valueOf(e.getMessage()).replaceAll("https?://\\S+","URL"));
            if(e.getStackTrace().length>0) out.putString("at",e.getStackTrace()[0].toString());
            finish(Activity.RESULT_CANCELED,out);
        }
    }
}
