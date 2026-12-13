package net.ftshuffle.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.util.concurrent.*;

final class QueueFiller {
    private static volatile long limitedUntil;
    private static final int LANES=4;
    private static final ExecutorService worker=Executors.newFixedThreadPool(LANES);
    private static QueueFiller owner;
    private static final Future<?>[] jobs=new Future<?>[LANES];
    private static final java.util.Set<String> inspecting=ConcurrentHashMap.newKeySet();
    private static volatile int generation;
    private static final java.util.concurrent.atomic.AtomicInteger active=new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger peak=new java.util.concurrent.atomic.AtomicInteger();
    static int peakChecks(){return peak.get();}
    private final Context app;
    private static final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable update;

    QueueFiller(Context context,Runnable update){
        this.app=context.getApplicationContext();
        this.update=update;
    }
    static boolean limited(){ return SystemClock.elapsedRealtime()<limitedUntil; }
    static void backoff(){ limitedUntil=SystemClock.elapsedRealtime()+120000; }
    void start(){
        owner=this;
        int ticket=generation;
        for(int i=0;i<LANES;i++){
            if(jobs[i]!=null && !jobs[i].isDone())continue;
            int lane=i;
            Context context=app;
            jobs[i]=worker.submit(()->fill(context,ticket,lane));
        }
    }
    void stop(){
        if(owner!=this)return;
        owner=null;
        ui.postDelayed(()->{
            if(owner!=null)return;
            generation++;
            for(int i=0;i<LANES;i++){
                if(jobs[i]!=null)jobs[i].cancel(true);
                jobs[i]=null;
            }
        },700);
    }
    private static void changed(int ticket){
        ui.post(()->{if(generation==ticket && owner!=null)owner.update.run();});
    }
    private static void fill(Context app,int ticket,int lane){
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        java.util.Set<String> claims=new java.util.HashSet<>();
        try(History db=new History(app,"history.db")){
            Prefs prefs=new Prefs(app);
            Thread.sleep(110L*lane);
            Picker.Hooks hooks=new Picker.Hooks(){
                public boolean acceptPreview(Clip clip){return prefs.accepts(clip);}
                public boolean accept(Clip clip){return prefs.accepts(clip);}
                public int maxAgeDays(){return prefs.age();}
                public boolean seen(String id){
                    if(db.known(id)||!inspecting.add(id))return true;
                    claims.add(id);
                    return false;
                }
                public void progress(int attempt){}
                public boolean cancelled(){return ticket!=generation;}
            };
            Picker.Session session=new Picker.Session(hooks);
            int failures=0;
            while(!hooks.cancelled() && !Thread.currentThread().isInterrupted()){
                int size=db.ready();
                if(size+lane>=History.CAPACITY){
                    Thread.sleep(1800);
                    continue;
                }
                if(limited()){
                    Thread.sleep(Math.max(100,limitedUntil-SystemClock.elapsedRealtime()));
                    changed(ticket);
                    continue;
                }
                try {
                    int now=active.incrementAndGet();
                    peak.accumulateAndGet(now,Math::max);
                    String id;
                    try{ id=session.next(); }
                    finally{ active.decrementAndGet(); }
                    if(hooks.cancelled())return;
                    if(id!=null){
                        db.offer(session.lastClip());
                        failures=0;
                        changed(ticket);
                        // Build a small reserve fast, then leave bandwidth for playback.
                        Thread.sleep(size<15?200:size<60?2300:6500);
                    } else Thread.sleep(size==0?1000:5000);
                } catch(Picker.RateLimited e){
                    backoff();
                    session=new Picker.Session(hooks);
                    changed(ticket);
                } catch(IOException e){
                    if(hooks.cancelled() || Thread.currentThread().isInterrupted())return;
                    session=new Picker.Session(hooks);
                    failures=Math.min(5,failures+1);
                    Thread.sleep(1000L<<failures);
                } finally {
                    for(String claimed:claims)inspecting.remove(claimed);
                    claims.clear();
                }
            }
        } catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
}
