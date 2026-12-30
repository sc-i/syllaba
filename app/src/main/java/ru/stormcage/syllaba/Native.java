package ru.stormcage.syllaba;

public final class Native {
    static {
        System.loadLibrary("syllaba");
    }
    private Native() {}
    public static native long load(String asrPath, String vadPath, String paraPath, String lidPath);
    public static native void free(long model);
    public static native long begin(long model, String lang, String vocabulary);
    public static native String push(long session, short[] pcm, int count);
    /** Replay one fixed language without live decoding. Finish returns "[]" before a single refine. */
    public static native long beginFile(long model, String language, String vocabulary);
    public static native void appendFile(long session, short[] pcm, int count);
    public static native String finish(long session);
    public static native void refineLanguage(long session, String code);
    /** Set the full-pass beam width (2, 4 or 8, default 4) after finish and before the first refine. */
    public static native void refineBeam(long session, int width);
    /** After finish and before the first refine. Returns the full-pass audio gain (1..16). */
    public static native float refineQuiet(long session, boolean enabled);
    public static native String refine(long session, java.util.function.LongConsumer decodedSamples);
    /** Polls on the decoder thread. Cancellation throws CancellationException and discards the partial pass. */
    public static native String refineUntil(long session, java.util.function.LongConsumer decodedSamples,
                                            java.util.function.BooleanSupplier cancelled);
    public static native String language(long session);
    public static native long refinedSamples(long session);
    public static native void close(long session);
}
