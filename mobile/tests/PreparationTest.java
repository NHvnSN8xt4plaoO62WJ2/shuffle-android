package net.ftshuffle.app;

import static net.ftshuffle.app.Preparation.Decision.*;

public final class PreparationTest {
    static final String SETUP="[handy] phase=none api=v3 url=/hssp/setup method=PUT req_body={} resp_body={\"play_state\":2,\"points\":0}";
    static final String CONNECTED="[handy] phase=none api=v3 url=/connected method=GET req_body=undefined resp_body={\"connected\":true}";
    static final String FAIL="[Player] Handy: failed to prepare script: Error: ";
    private static void must(boolean v){if(!v)throw new AssertionError("Preparation state");}
    public static void main(String[] args) {
        Preparation p=new Preparation(0);
        must(p.decide("media",true,100)==WAIT);
        p.message(CONNECTED,200);
        p.message("[Player] State changed: READY",300);
        must(p.decide("media",true,800)==WAIT);
        p.message(FAIL+"Firmware v4+ detected. Using native API v3 control path.",950);
        must(p.decide("media",true,3200)==WAIT);
        p.message(SETUP,3300);
        must(p.decide("wait",true,3500)==WAIT);
        must(p.decide("media",true,3700)==WAIT);
        must(p.decide("media",true,4000)==SHOW);
        must(p.decide("failed",true,5000)==WAIT);
        must(p.decide("failed",true,7000)==SKIP);
        p=new Preparation(0);
        p.message(CONNECTED,10);
        p.message(FAIL+"Request failed (400)",50);
        must(p.decide("media",true,100)==SKIP);
        p=new Preparation(0);
        p.message(CONNECTED,100);
        must(p.decide("failed",true,300)==WAIT);
        must(p.decide("failed",true,2500)==SKIP);
        p=new Preparation(0);
        p.message(FAIL+"Service offline",5);
        must(p.decide("failed",true,100)==CONNECT);
        p=new Preparation(0);
        must(p.decide("gate",false,60000)==GATE);
        must(p.decide("media",false,61000)==WAIT);
        must(p.decide("media",false,66000)==CONNECT);
        p=new Preparation(0);
        p.message(SETUP,200);
        must(p.decide("wait",true,27000)==SKIP);
        p=new Preparation(0);
        p.message(FAIL+"Request failed (429)",200);
        must(p.decide("failed",true,2700)==RETRY);
        p=new Preparation(0);
        p.message("[Player] Failed to load script actions: Failed to fetch script",300);
        must(p.decide("media",true,500)==SKIP);
        p=new Preparation(0);
        p.message(CONNECTED,100);
        p.message(FAIL+"pending",300);
        p.message(SETUP,500);
        must(p.decide("media",true,600)==WAIT && p.decide("media",true,900)==SHOW);
        p.message(CONNECTED.replace("true","false"),1100);
        must(p.offline() && p.decide("media",true,1200)==CONNECT);
        must(Preparation.stopFailed("[handy] url=/hssp/stop resp_body={\"error\":true}"));
        must(Preparation.stopFailed("[handy] url=/hssp/stop resp_body={\"success\":false}"));
        must(!Preparation.stopFailed("[handy] url=/hssp/stop resp_body={\"error\":null}"));
        PlaybackClock clock=new PlaybackClock();
        must(!clock.stalled(0,0)&&!clock.stalled(1100,1100)&&clock.watched()==1100);
        must(!clock.stalled(35000,1100)&&clock.stalled(40000,1100)&&clock.watched()==1100);
        clock.pause();
        must(!clock.stalled(100000,1100)&&clock.watched()==1100);
        clock.reset();
        must(clock.watched()==0);
        System.out.println("Preparation tests passed");
    }
}
