package ru.stormcage.syllaba;

/** Display time only. Neither deadline nor interpolation may stop capture. */
final class ProgressTimeline {
    // At 16 kHz, the engine usually reports every fourth 80 ms frame. Don't
    // extrapolate through a stalled decoder, or claim a result before it arrives.
    private static final long HORIZON_MS = 400;
    private static final int NONE=0, QUIET=1, PASS=2, WAIT=3;
    private int mode;
    private long start, end;
    private float from, to;

    void clear() { mode=NONE; start=end=0; from=to=0; }
    boolean visible() { return mode!=NONE; }
    boolean waiting() { return mode==WAIT; }
    void beginPass() {
        if (mode==PASS || waiting()) return;
        clear();
        mode=WAIT;
    }
    boolean counting() { return mode==QUIET; }
    boolean moving(long now) { return visible() && now<end && from!=to; }

    float at(long now) {
        if (now>=end) return to;
        if (now<=start) return from;
        return from+(to-from)*((float)(now-start)/(end-start));
    }

    void quiet(int timeout,float elapsed,long now,boolean animate) {
        // A brief breath doesn't need a visible timer.
        if (timeout<=0 || !Float.isFinite(elapsed) || elapsed*timeout<200) { clear(); return; }
        float left=Math.max(0,1-elapsed);
        long remaining=Math.round(timeout*left);
        float current=counting()?at(now):left;
        mode=QUIET;
        start=now;
        if (!animate || remaining<=0) { from=to=left; end=now; return; }
        // Ease small scheduling differences into the next interval. A fresh
        // speech event resets the strip immediately via quiet(...,0,...).
        long step=Math.min(HORIZON_MS,remaining);
        from=Math.min(current,left+.04f);
        to=Math.min(from,left*(remaining-step)/remaining);
        end=now+step;
    }

    void checked(float fraction,long now,boolean animate) {
        if (!Float.isFinite(fraction) || fraction<0) { clear(); return; }
        float next=Math.min(1,fraction);
        if (mode==PASS && next==to && animate) return;
        from=mode==PASS?at(now):0;
        mode=PASS;
        start=now;
        to=next;
        // Never invent progress beyond the verified samples.
        end=animate && from<to && next<1 ? now+140 : now;
    }
}
