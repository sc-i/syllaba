package ru.stormcage.syllaba;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.Window;

/** A snapshot of one palette. Neither the system nor the editor hosting the IME is reconfigured. */
final class Appearance {
    static final String MODE = "appearance.mode";
    static final String[] MODES = {"Как в системе", "Светлая", "Тёмная"};
    static final String[][] BACKGROUNDS = {
        {"Светло-серый", "Голубой", "Кремовый"},
        {"Графитовый", "Тёмно-синий", "Чёрный"}
    };
    static final String[][] INKS = {
        {"Угольный", "Чернильный", "Шоколадный"},
        {"Белый", "Ледяной", "Ванильный"}
    };
    private static final int[][] GROUND = {
        {0xfff2f2f6, 0xffe9f1fb, 0xfff6f1e7}, {0xff101013, 0xff0a1322, Color.BLACK}
    };
    private static final int[][] TEXT = {
        {0xff19191d, 0xff143460, 0xff502e22}, {0xfff7f7fa, 0xffd2e8ff, 0xffffead3}
    };

    final boolean night;
    final int background, surface, alternate, ink, muted, accent, onAccent, danger, warning;

    static String key(boolean night, String choice) {
        return (night ? "appearance.night." : "appearance.day.") + choice;
    }
    static boolean changed(String key) {
        return key == null || key.startsWith("appearance.");
    }
    static int choice(Context c, String key) {
        int value = Prefs.get(c).getInt(key, 0);
        return value >= 0 && value <= 2 ? value : 0;
    }
    static String summary(Context c) {
        return MODES[choice(c, MODE)] + " · Цвета редактора и клавиатуры";
    }

    private static boolean systemNight(Context c) {
        // Some IMEs receive a daytime service context even on a night display.
        if (c instanceof PanelContext || c instanceof android.inputmethodservice.InputMethodService) {
            UiModeManager manager = c.getSystemService(UiModeManager.class);
            if (manager != null) {
                int mode = manager.getNightMode();
                if (mode == UiModeManager.MODE_NIGHT_YES) return true;
                if (mode == UiModeManager.MODE_NIGHT_NO) return false;
            }
            c = c.getApplicationContext();
        }
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    static Appearance load(Context c) {
        int mode = choice(c, MODE);
        return palette(c, mode == 2 || mode == 0 && systemNight(c));
    }
    static Appearance palette(Context c, boolean night) {
        int brand = night ? 0xff91bdff : 0xff1259c3;
        int color = Prefs.option(c, key(night,"system"), true) ? systemAccent(c, night, brand) : brand;
        return new Appearance(night, choice(c,key(night,"background")), choice(c,key(night,"text")), color);
    }
    private static int systemAccent(Context c, boolean night, int fallback) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                return c.getColor(night ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
            } catch (Resources.NotFoundException ignored) { /* Fall back to the device theme. */ }
        }
        Context themed = new ContextThemeWrapper(c, style(night));
        TypedArray attrs = themed.obtainStyledAttributes(new int[]{android.R.attr.colorAccent});
        try {
            return attrs.getColor(0, fallback);
        } finally {
            attrs.recycle();
        }
    }

    Appearance(boolean night, int ground, int text, int color) {
        this.night = night;
        int i = night ? 1 : 0;
        background = GROUND[i][ground];
        surface = night ? mix(background, Color.WHITE, ground == 2 ? 8 : 7) : Color.WHITE;
        alternate = mix(surface, night ? Color.WHITE : Color.BLACK, night ? 8 : 6);
        ink = TEXT[i][text];
        muted = night ? 0xffb9bdc9 : 0xff595f6d;
        danger = night ? 0xffff9998 : 0xffaf1821;
        warning = night ? 0xffffc369 : 0xff925500;
        accent = readable(color | 0xff000000);
        onAccent = night ? Color.BLACK : Color.WHITE;
    }

    // Test the actual blended first frame as well as solid text. The same accent
    // also appears on keys and on the page outside the transcript card.
    private int readable(int color) {
        int pole = night ? Color.WHITE : Color.BLACK;
        for (int weight = 0; weight <= 100; weight += 2) {
            int value = mix(color, pole, weight);
            if (contrast(value, background) >= 4.5 && contrast(value, alternate) >= 4.5
                    && contrast(mix(surface,value,LiveTranscriptView.REVEAL_PERCENT),surface) >= 4.6)
                return value;
        }
        return pole;
    }
    static double contrast(int a, int b) {
        double x = Color.luminance(a) + .05, y = Color.luminance(b) + .05;
        return Math.max(x,y) / Math.min(x,y);
    }
    static int mix(int a, int b, int percent) {
        return Color.rgb((Color.red(a)*(100-percent) + Color.red(b)*percent)/100,
            (Color.green(a)*(100-percent) + Color.green(b)*percent)/100,
            (Color.blue(a)*(100-percent) + Color.blue(b)*percent)/100);
    }

    boolean same(Appearance other) {
        return night == other.night && background == other.background && ink == other.ink && accent == other.accent;
    }
    private static int style(boolean night) {
        return night ? R.style.SyllabaDark : R.style.SyllabaLight;
    }
    static Appearance apply(Activity activity) {
        Appearance palette = load(activity);
        activity.setTheme(activity instanceof RecognizeActivity
            ? (palette.night ? R.style.SpeechDark : R.style.SpeechLight) : style(palette.night));
        return palette;
    }
    void bars(Window window, boolean ime) {
        if (window == null || window.isFloating()) return;
        if (Build.VERSION.SDK_INT < 35 || ime) {
            window.setNavigationBarColor(background);
            if (!ime) window.setStatusBarColor(background);
        }
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= 35 && !ime) {
            // The edge-to-edge root and window both paint the chosen background.
            // Android's three-button scrim can retain the original daytime color
            // when uiMode changes without recreating the editor.
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(background));
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30 && window.getInsetsController() != null) {
            int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                | (ime ? 0 : android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            window.getInsetsController().setSystemBarsAppearance(night ? 0 : mask, mask);
        } else {
            int flags = decor.getSystemUiVisibility();
            int mask = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR | (ime ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            decor.setSystemUiVisibility(night ? flags & ~mask : flags | mask);
        }
    }

    /** Android 15 can continue tinting three-button keys from the device theme.
     * Keep the tappable system area in that theme. Gesture handles need no strip. */
    static final class Navigation {
        private final android.graphics.drawable.ColorDrawable strip = new android.graphics.drawable.ColorDrawable();
        private boolean visible;

        void sync(Window window, Appearance palette, android.view.WindowInsets insets) {
            if (Build.VERSION.SDK_INT < 35 || insets == null || window.isFloating()) return;
            View decor = window.getDecorView();
            android.graphics.Insets nav = insets.getInsets(android.view.WindowInsets.Type.navigationBars());
            android.graphics.Insets taps = insets.getInsets(android.view.WindowInsets.Type.tappableElement());
            int left = Math.min(taps.left,nav.left), right = Math.min(taps.right,nav.right);
            int bottom = Math.min(taps.bottom,nav.bottom);
            boolean keys = left > 0 || right > 0 || bottom > 0;
            boolean night = keys ? systemNight(decor.getContext().getApplicationContext()) : palette.night;
            boolean draw = keys && night != palette.night;
            if (draw && !decor.isLaidOut()) {
                // Initial insets can arrive before the first layout.
                decor.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    public void onLayoutChange(View view, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                        view.removeOnLayoutChangeListener(this);
                        view.requestApplyInsets();
                    }
                });
                return;
            }
            if (draw) {
                int w = decor.getWidth(), h = decor.getHeight();
                strip.setColor(GROUND[night?1:0][0]);
                if (bottom > 0) strip.setBounds(0,h-bottom,w,h);
                else if (left > 0) strip.setBounds(0,0,left,h);
                else strip.setBounds(w-right,0,w,h);
            }
            if (draw != visible) {
                if (draw) decor.getOverlay().add(strip);
                else decor.getOverlay().remove(strip);
                visible = draw;
            }
            int flag = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (window.getInsetsController()!=null)
                window.getInsetsController().setSystemBarsAppearance(night?0:flag,flag);
        }
    }
    static Appearance current(Context c) {
        if (c instanceof Page page && page.appearance != null) return page.appearance;
        if (c instanceof PanelContext panel) return panel.palette;
        return load(c);
    }

    static final class PanelContext extends ContextThemeWrapper {
        private Appearance palette;
        PanelContext(Context base) {
            super(base, R.style.AppTheme);
            use(load(this));
        }
        void use(Appearance value) {
            palette = value;
            setTheme(style(value.night));
        }
    }
}
