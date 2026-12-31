package ru.stormcage.syllaba;

/** Syllaba Line 0.12.0-design.1. Indices 0..2 are the existing explicit user choices. */
class LinePalette {
    static final int LINE = 3;
    static final int SPARK = 0xffff8456;
    private static final int WHITE = 0xffffffff, BLACK = 0xff000000;
    private static final int[][] GROUND = {
        {0xfff2f2f6, 0xffe9f1fb, 0xfff6f1e7, 0xfff9f8f2},
        {0xff101013, 0xff0a1322, BLACK, 0xff0e1924}
    };
    private static final int[][] TEXT = {
        {0xff19191d, 0xff143460, 0xff502e22, 0xff122a39},
        {0xfff7f7fa, 0xffd2e8ff, 0xffffead3, 0xfff3f6f5}
    };
    final boolean night;
    final int background, surface, alternate, ink, muted, accent, onAccent, danger, warning, focus, line, selection;

    static int defaultGround(boolean night) { return GROUND[night ? 1 : 0][LINE]; }
    static int primary(boolean night) { return night ? 0xff9bc5ff : 0xff1057ba; }

    LinePalette(boolean night, int ground, int text, int color, int revealPercent) {
        this.night = night;
        int i = night ? 1 : 0;
        background = GROUND[i][ground];
        ink = TEXT[i][text];
        if (ground == LINE) {
            surface = night ? 0xff172633 : WHITE;
            alternate = night ? 0xff1c2c3b : 0xfff0f1ec;
        } else {
            surface = night ? mix(background, WHITE, ground == 2 ? 8 : 7) : WHITE;
            alternate = mix(surface, night ? WHITE : BLACK, night ? 8 : 6);
        }
        muted = night ? 0xffb4c7d3 : 0xff465c69;
        danger = night ? 0xffffb6ac : 0xffaa272b;
        warning = night ? 0xffffc786 : 0xff904006;
        line = night ? 0xff374955 : 0xffd3dcd9;
        focus = night ? 0xffc1deff : 0xff104694;
        accent = readable(color | BLACK, revealPercent);
        selection = mix(surface,accent,24);
        onAccent = night && contrast(accent, 0xff052347) >= 4.5 ? 0xff052347 : night ? BLACK : WHITE;
    }

    // Test the first visible frame, including the transcript reveal, before accepting a wallpaper tone.
    private int readable(int color, int revealPercent) {
        int pole = night ? WHITE : BLACK;
        for (int weight = 0; weight <= 100; weight += 2) {
            int value = mix(color, pole, weight);
            if (contrast(value, background) >= 4.5 && contrast(value, alternate) >= 4.5
                    && contrast(mix(surface,value,revealPercent),surface) >= 4.6)
                return value;
        }
        return pole;
    }

    private static double linear(int component) {
        double value = (component & 255) / 255.0;
        return value <= .04045 ? value / 12.92 : Math.pow((value + .055) / 1.055, 2.4);
    }
    private static double luminance(int color) {
        return .2126 * linear(color >> 16) + .7152 * linear(color >> 8) + .0722 * linear(color);
    }
    static double contrast(int a, int b) {
        double x = luminance(a) + .05, y = luminance(b) + .05;
        return Math.max(x,y) / Math.min(x,y);
    }
    static int mix(int a, int b, int percent) {
        int color = BLACK;
        for (int shift = 0; shift <= 16; shift += 8) {
            int first = (a >> shift) & 255, second = (b >> shift) & 255;
            color |= (first * (100-percent) + second * percent) / 100 << shift;
        }
        return color;
    }
}
