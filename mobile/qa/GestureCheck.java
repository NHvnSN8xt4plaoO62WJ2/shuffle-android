package net.ftshuffle.app;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

final class GestureCheck {
    private static void must(boolean condition, String reason) {
        if (!condition) throw new AssertionError("gesture: " + reason);
    }

    // Fake the window offset and timer queue so all touch sequences are deterministic.
    private static final class Surface extends View {
        final List<Runnable> timers = new ArrayList<>();
        final List<Integer> actions = new ArrayList<>();
        final float density;
        int next, previous, favorite;
        float localX, localY;
        long start, time = SystemClock.uptimeMillis();
        final PlayerGestures gestures;

        Surface(Activity a) {
            super(a);
            density = getResources().getDisplayMetrics().density;
            layout(0, 0, Math.round(360*density), Math.round(600*density));
            gestures = new PlayerGestures(this, () -> next++, () -> previous++, () -> favorite++);
        }

        @Override public void getLocationInWindow(int[] xy) { xy[0] = 37; xy[1] = 119; }
        @Override public boolean postDelayed(Runnable action, long delay) {
            timers.add(action);
            return true;
        }
        @Override public boolean removeCallbacks(Runnable action) { return timers.remove(action); }
        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            actions.add(event.getActionMasked());
            localX = event.getX();
            localY = event.getY();
            return true;
        }
        void tick() {
            List<Runnable> pending = new ArrayList<>(timers);
            timers.clear();
            for (Runnable action : pending) action.run();
        }
        boolean event(int action, float x, float y, View surface) {
            time += 40;
            if (action == MotionEvent.ACTION_DOWN) start = time;
            MotionEvent e = MotionEvent.obtain(start,time,action,37+x*density,119+y*density,0);
            try { return gestures.handle(e,surface); }
            finally { e.recycle(); }
        }
        void tap() {
            must(event(MotionEvent.ACTION_DOWN,180,300,this),"center down");
            must(event(MotionEvent.ACTION_UP,180,300,this),"center up");
        }
    }

    static void run(Activity a) {
        must(Looper.myLooper() == Looper.getMainLooper(),"main thread");
        Surface s = new Surface(a);
        s.tap();
        must(s.actions.isEmpty(),"first tap escaped");
        s.tap();
        s.tick();
        must(s.favorite == 1 && s.actions.isEmpty(),"double tap also toggled player");

        s.tap();
        s.tick();
        must(s.actions.size() == 2 && s.actions.get(0) == MotionEvent.ACTION_DOWN
                && s.actions.get(1) == MotionEvent.ACTION_UP,"single tap lost or doubled");
        must(Math.abs(s.localX-180*s.density) < 1 && Math.abs(s.localY-300*s.density) < 1,"offset");
        s.actions.clear();
        for (int dy : new int[]{-150,150}) {
            s.event(MotionEvent.ACTION_DOWN,180,300,s);
            s.event(MotionEvent.ACTION_MOVE,182,300+dy/2,s);
            s.event(MotionEvent.ACTION_UP,184,300+dy,s);
        }
        s.tick();
        must(s.next == 1 && s.previous == 1 && s.actions.isEmpty(),"swipe direction or leakage");
        must(!s.event(MotionEvent.ACTION_DOWN,180,562,s),"seek bar intercepted");
        must(!s.event(MotionEvent.ACTION_DOWN,180,15,s),"top controls intercepted");
        must(!s.event(MotionEvent.ACTION_DOWN,180,300,null),"no surface");

        s.event(MotionEvent.ACTION_DOWN,100,300,s);
        s.event(MotionEvent.ACTION_MOVE,180,306,s);
        s.event(MotionEvent.ACTION_UP,280,306,s);
        must(s.actions.size() == 3 && s.actions.get(1) == MotionEvent.ACTION_MOVE,"horizontal drag");
        s.actions.clear();
        s.tap();
        s.gestures.cancel();
        s.tick();
        must(s.actions.isEmpty() && s.timers.isEmpty(),"stale tap after navigation");
        s.event(MotionEvent.ACTION_DOWN,180,300,s);
        s.event(MotionEvent.ACTION_CANCEL,180,300,s);
        s.tick();
        must(s.actions.isEmpty(),"cancelled tap");
        s.event(MotionEvent.ACTION_DOWN,180,300,s);
        s.tick();
        s.gestures.cancel();
        must(s.actions.size() == 2 && s.actions.get(1) == MotionEvent.ACTION_CANCEL,"cancel forwarded hold");
        must(s.next == 1 && s.previous == 1 && s.favorite == 1,"spurious callback");
    }
}
