package ru.stormcage.syllaba;

/** One opportunity per switch. Rebinding an editor cannot issue another one. */
final class AutoStartGate {
    private static final long WINDOW_MS = 2500;
    private static final long FIRST_FRAME_ALLOWANCE_MS = 1800;
    static final int STABLE_VIEW_MS = 120;
    static final int PANEL_CHECK_MS = 250;
    // Limited to a just-created WebView input window. A normal dismissal of
    // an established panel must never turn into another show request.
    static boolean transientHide(long age, boolean finishing, boolean active, boolean waiting) {
        return age >= 0 && age < 90 && !finishing && !active && waiting;
    }
    private boolean away;
    private boolean spent;
    private boolean showRequested, preparing;
    private long deadline = -1;

    AutoStartGate(boolean wasAway) {
        away = wasAway;
    }

    boolean wasAway() {
        return away;
    }

    void observe(boolean ours, long now) {
        if (!ours) {
            away = true;
            spent = false;
            showRequested = preparing = false;
            deadline = -1;
        } else if (away) {
            away = false;
            deadline = now + WINDOW_MS;
        }
    }

    /** Additional protected system event when the settings observer missed the switch. */
    void selected(long now) {
        if (!spent && deadline < 0) {
            away = false;
            deadline = now + WINDOW_MS;
        }
    }

    boolean ready(long now) {
        return !spent && now <= deadline;
    }

    /** A missing panel and a microphone start are separate, single-use actions. */
    boolean requestPanel(long now) {
        if (showRequested || !ready(now)) return false;
        showRequested = true;
        return true;
    }

    // Only an eligible editor already being shown inside the switch window
    // can get extra time to draw its first frame. Never revive or renew it.
    void preparingView(long now) {
        if (preparing || !ready(now)) return;
        preparing = true;
        // Count the render allowance from the original switch, once.
        // An early admission can spend all of it on a slow first frame.
        deadline += FIRST_FRAME_ALLOWANCE_MS;
    }

    void discard() {
        if (!away)
            spent = true;
        deadline = -1;
    }

    boolean take(long now, boolean eligible) {
        boolean pending = ready(now);
        discard();
        return eligible && pending;
    }
}
