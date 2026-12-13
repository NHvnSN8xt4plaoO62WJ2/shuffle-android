package net.ftshuffle.app;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

final class PlayerGestures {
    private final View root;
    private final Runnable next, previous, favorite;
    private final int[] location = new int[2];
    private final float density, slop, doubleSlop;
    private View target, pendingTarget;
    private MotionEvent down, pendingDown, pendingUp;
    private boolean center, second, forwarding, moved;

    PlayerGestures(View root, Runnable next, Runnable previous, Runnable favorite) {
        this.root = root;
        this.next = next;
        this.previous = previous;
        this.favorite = favorite;
        density = root.getResources().getDisplayMetrics().density;
        ViewConfiguration config = ViewConfiguration.get(root.getContext());
        slop = config.getScaledTouchSlop();
        doubleSlop = Math.min(config.getScaledDoubleTapSlop(), 56 * density);
    }

    // Activity events are window-relative, while direct dispatch expects local coordinates.
    private void send(View surface, MotionEvent event, int action) {
        surface.getLocationInWindow(location);
        MotionEvent copy = MotionEvent.obtain(event);
        try {
            copy.offsetLocation(-location[0], -location[1]);
            copy.setAction(action);
            surface.dispatchTouchEvent(copy);
        } finally { copy.recycle(); }
    }

    private void finishTap(boolean replay) {
        root.removeCallbacks(single);
        if (pendingDown == null) return;
        MotionEvent start = pendingDown, end = pendingUp;
        View surface = pendingTarget;
        pendingDown = pendingUp = null;
        pendingTarget = null;
        try {
            if (replay && surface.getVisibility() == View.VISIBLE) {
                send(surface, start, MotionEvent.ACTION_DOWN);
                send(surface, end, MotionEvent.ACTION_UP);
            }
        } finally { start.recycle(); end.recycle(); }
    }

    private final Runnable single = () -> finishTap(true);
    private final Runnable hold = this::forward;

    private void forward() {
        if (down == null || forwarding) return;
        root.removeCallbacks(hold);
        finishTap(true);
        if (down == null) return;
        forwarding = true;
        send(target, down, MotionEvent.ACTION_DOWN);
    }

    private void release() {
        root.removeCallbacks(hold);
        if (down != null) down.recycle();
        down = null;
        target = null;
        forwarding = second = moved = center = false;
    }

    void cancel() {
        finishTap(false);
        if (forwarding && down != null) {
            forwarding = false;
            send(target, down, MotionEvent.ACTION_CANCEL);
        }
        release();
    }

    private boolean start(MotionEvent e, View surface) {
        if (down != null || pendingTarget != surface) cancel();
        if (surface == null) return false;
        surface.getLocationInWindow(location);
        float x = e.getX() - location[0], y = e.getY() - location[1];
        int w = surface.getWidth(), h = surface.getHeight();
        // Keep navigation edges, the toolbar and the seek/control strip entirely native.
        if (x < 24*density || x >= w - 24*density || y < 44*density || y >= h - 88*density
                || e.getPointerCount() != 1 || e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) {
            finishTap(true);
            return false;
        }
        center = x >= w * .20f && x <= w * .80f && y >= h * .18f && y <= h * .82f;
        if (pendingUp != null) {
            long delta = e.getEventTime() - pendingUp.getEventTime();
            second = center && delta >= 0 && delta <= ViewConfiguration.getDoubleTapTimeout()
                    && Math.hypot(e.getX()-pendingUp.getX(), e.getY()-pendingUp.getY()) <= doubleSlop;
            if (second) root.removeCallbacks(single);
            else finishTap(true);
        }
        target = surface;
        down = MotionEvent.obtain(e);
        root.postDelayed(hold, ViewConfiguration.getLongPressTimeout());
        return true;
    }

    boolean handle(MotionEvent e, View surface) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) return start(e, surface);
        if (down == null) {
            if (action == MotionEvent.ACTION_CANCEL || pendingTarget != surface) finishTap(false);
            return false;
        }
        if (surface != target || action == MotionEvent.ACTION_CANCEL) {
            cancel();
            return true;
        }
        float dx = Math.abs(e.getX() - down.getX()), dy = e.getY() - down.getY();
        float distance = Math.abs(dy);
        if (Math.hypot(dx, dy) > slop) {
            moved = true;
            root.removeCallbacks(hold);
        }
        if (e.getPointerCount() > 1 || (moved && dx >= distance)) forward();
        if (forwarding) {
            send(surface, e, e.getAction());
            if (action == MotionEvent.ACTION_UP) release();
            return true;
        }
        if (action != MotionEvent.ACTION_UP) return true;
        if (distance >= 64*density && distance > dx * 1.4f) {
            finishTap(false);
            release();
            (dy < 0 ? next : previous).run();
        } else if (center && !moved && second) {
            finishTap(false);
            release();
            favorite.run();
        } else if (center && !moved) {
            pendingTarget = target;
            pendingDown = down;
            pendingUp = MotionEvent.obtain(e);
            down = null;
            release();
            root.postDelayed(single, ViewConfiguration.getDoubleTapTimeout());
        } else {
            forward();
            if (forwarding && moved) send(surface, e, MotionEvent.ACTION_MOVE);
            if (forwarding) send(surface, e, MotionEvent.ACTION_UP);
            release();
        }
        return true;
    }
}
