package ru.stormcage.syllaba;

/** Match the Unicode version of this Android runtime. */
final class Ideographs {
    private Ideographs() {}

    static boolean contains(int codePoint) {
        return Character.isIdeographic(codePoint);
    }
}
