package net.ftshuffle.app;

final class PlaybackClock {
    private long position=-1, last, progress, watched;
    long watched(){return watched;}
    void pause(){position=-1;}
    void reset(){pause();watched=0;}
    boolean stalled(long now,long at){
        if(position<0)progress=now;
        else if(at!=position){
            if(at>position && at-position<5000)watched+=Math.min(now-last,1800);
            progress=now;
        }
        position=at;
        last=now;
        // Allow time for the site's own source failover.
        return now-progress>=38000;
    }
}
