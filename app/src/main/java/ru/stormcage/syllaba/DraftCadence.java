package ru.stormcage.syllaba;

/** Per-session display policy. The decoder still receives every frame and every event. */
final class DraftCadence {
    static final String KEY = "draftMode";
    static final int STANDARD = 0, ECONOMY = 1, HIDDEN = 2;
    private static final int ECONOMY_MS = 1000;
    private final int mode, normalMs;
    private long nextUpdate;

    DraftCadence(int mode, int normalMs) {
        this.mode = mode;
        this.normalMs = normalMs;
    }

    boolean show(boolean finishing) {
        return mode == STANDARD || (mode == ECONOMY && !finishing);
    }

    int interval(boolean lowMemory) {
        if (mode == HIDDEN) return 0;
        if (mode == ECONOMY) return ECONOMY_MS;
        return lowMemory ? 500 : normalMs;
    }

    // Called under Engine's text lock. Coalesce only whole transcript snapshots.
    long schedule(long now, boolean lowMemory) {
        long when = Math.max(now, nextUpdate);
        if (mode == STANDARD) nextUpdate = when + interval(lowMemory);
        return when;
    }

    void delivered(long now) {
        // A busy UI may run a callback late. Space economy updates from actual delivery.
        if (mode == ECONOMY) nextUpdate = now + ECONOMY_MS;
    }

    boolean shouldFlush(long now) {
        // Avoid a burst of delayed drafts immediately before the final pass.
        return mode == STANDARD || (mode == ECONOMY && now >= nextUpdate);
    }
}
