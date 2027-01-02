package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.*;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;

abstract class Page extends Activity {
    static final int WRAP = -2, FULL = -1;
    LinearLayout body;
    int ink, sub, accentColor, panelColor;
    int d(float n) {
        return dp(this, n);
    }
    Appearance appearance;
    private final Appearance.Navigation navigation = new Appearance.Navigation();
    private final SharedPreferences.OnSharedPreferenceChangeListener observer = (prefs, key) -> {
        if (Appearance.changed(key)) refreshAppearance();
    };

    private void updateColors() {
        ink = appearance.ink;
        sub = appearance.muted;
        accentColor = appearance.accent;
        panelColor = appearance.surface;
        appearance.bars(getWindow(),false);
    }
    private void refreshAppearance() {
        Appearance before = appearance;
        appearance = Appearance.apply(this);
        if (before.same(appearance)) {
            navigation.sync(getWindow(),appearance,getWindow().getDecorView().getRootWindowInsets());
            return;
        }
        updateColors();
        navigation.sync(getWindow(),appearance,getWindow().getDecorView().getRootWindowInsets());
        if (body != null) new AppearanceUpdate(before, appearance).repaint((View) body.getParent());
    }
    @Override protected void onStart() {
        super.onStart();
        Prefs.get(this).registerOnSharedPreferenceChangeListener(observer);
        refreshAppearance();
    }
    @Override protected void onStop() {
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(observer);
        super.onStop();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        refreshAppearance();
    }
    @Override
    protected void onCreate(Bundle b) {
        appearance = Appearance.apply(this);
        super.onCreate(b);
        updateColors();
        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setVerticalScrollBarEnabled(false);
        boolean floating = this instanceof RecognizeActivity;
        if (floating) {
            scroll.setBackground(shape(background(this), 28, this));
            scroll.setClipToOutline(true);
        } else scroll.setBackgroundColor(background(this));
        body = column();
        int max = d(this instanceof MainActivity && getResources().getConfiguration().screenWidthDp >= 840 ? 1000 : 620);
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, max);
        int gutter = d(floating ? 16 : DictationPresentation.gutter(getResources().getConfiguration().screenWidthDp));
        body.setPadding(gutter, d(12), gutter, d(24));
        scroll.addView(body, new FrameLayout.LayoutParams(floating ? FULL : width, WRAP, Gravity.CENTER_HORIZONTAL));
        if (Build.VERSION.SDK_INT >= 35 && !floating) {
            scroll.setOnApplyWindowInsetsListener((v, i) -> {
                navigation.sync(getWindow(),appearance,i);
                Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
                v.setPadding(in.left, in.top, in.right, in.bottom);
                body.getLayoutParams().width =
                    Math.min(max, Math.max(d(240), v.getWidth() - in.left - in.right));
                if (v.getWidth() == 0)
                    body.getLayoutParams().width = width;
                return i;
            });
        }
        setContentView(scroll);
    }
    LinearLayout column() {
        LinearLayout a = new LinearLayout(this);
        a.setOrientation(LinearLayout.VERTICAL);
        return a;
    }
    LinearLayout row() {
        LinearLayout a = new LinearLayout(this);
        a.setGravity(Gravity.CENTER_VERTICAL);
        a.setBaselineAligned(false);
        return a;
    }
    LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w < 1 ? w : d(w), h < 1 ? h : d(h));
        p.topMargin = d(top);
        return p;
    }
    void add(LinearLayout parent, View v, int height, int top) {
        parent.addView(v, lp(FULL, height, top));
    }
    void grow(LinearLayout parent, View v, int h) {
        parent.addView(v, new LinearLayout.LayoutParams(0, h < 1 ? h : d(h), 1));
    }
    void spacer(LinearLayout row, int n) {
        row.addView(new View(this), d(n), 1);
    }
    TextView txt(String s, float size, int color, boolean bold) {
        TextView v = label(this, s, size, color, bold);
        v.setLineSpacing(d(2), 1);
        return v;
    }
    TextView button(String title, int bg, int fg, Runnable click) {
        Button v = new Button(this, null, bg == Color.TRANSPARENT
            ? android.R.attr.borderlessButtonStyle : android.R.attr.buttonStyle);
        v.setText(title);
        v.setTextSize(15);
        v.setAllCaps(false);
        v.setTextColor(fg);
        v.setGravity(Gravity.CENTER);
        if (bg != Color.TRANSPARENT)
            v.setBackgroundTintList(android.content.res.ColorStateList.valueOf(bg));
        v.setPadding(d(5), 0, d(5), 0);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setAutoSizeTextTypeUniformWithConfiguration(11,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        v.setMinHeight(d(48));
        v.setOnClickListener(t -> click.run());
        v.setFocusable(true);
        return v;
    }
    /** Full-height actions can wrap instead of overriding the system type scale. */
    TextView flowButton(String title, int bg, int fg, Runnable click) {
        TextView v = button(title,bg,fg,click);
        v.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        v.setSingleLine(false);
        v.setEllipsize(null);
        v.setTextSize(16);
        v.setPadding(d(8),d(6),d(8),d(6));
        return v;
    }
    View glyph(String key, String desc, int fg, int bg, Runnable onClick) {
        View v = new Glyph(this, key, fg);
        v.setContentDescription(desc);
        v.setBackground(ripple(this, bg, 18));
        v.setOnClickListener(t -> onClick.run());
        v.setFocusable(true);
        return v;
    }
    void toolbar(String title, boolean back) {
        LinearLayout bar = row();
        if (back) {
            bar.addView(glyph("back", "Назад", ink, panelColor, this::finish), d(48), d(48));
            spacer(bar, 14);
        } else {
            ImageView logo = new ImageView(this);
            logo.setImageResource(R.drawable.ic_syllaba);
            bar.addView(logo, d(39), d(39));
            spacer(bar, 11);
        }
        TextView name = txt(title, back ? 24 : 26, ink, true);
        if (!back) name.setTypeface(Typeface.SERIF, Typeface.NORMAL);
        name.setLetterSpacing(-.02f);
        if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        grow(bar, name, WRAP);
        if (!back)
            bar.addView(glyph("tune", "Настройки", ink, panelColor,
                            () -> startActivity(new Intent(this, SettingsActivity.class))),
                d(48), d(48));
        bar.setMinimumHeight(d(56));
        add(body, bar, WRAP, 0);
        if (!back) add(body,new VoiceArtwork.Rule(this),12,0);
    }
    LinearLayout card(String title) {
        if (title != null)
            add(body, txt(title, 20, ink, true), WRAP, 24);
        LinearLayout card = column();
        card.setBackground(shape(panelColor, 14, this));
        card.setPadding(d(16), d(6), d(16), d(6));
        add(body, card, WRAP, 12);
        return card;
    }
    void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(appearance.line);
        parent.addView(line, FULL, Math.max(1, d(.65f)));
    }
    LinearLayout entry(LinearLayout parent, String title, String desc, View trailing, Runnable click) {
        LinearLayout a = row();
        a.setMinimumHeight(d(62));
        a.setPadding(d(2), d(13), d(2), d(13));
        LinearLayout words = column();
        add(words, txt(title, 16, ink, true), WRAP, 0);
        if (desc != null)
            add(words, txt(desc, 14, sub, false), WRAP, 4);
        grow(a, words, WRAP);
        if (trailing != null) {
            spacer(a, 9);
            if (trailing instanceof Glyph)
                a.addView(trailing, d(24), d(24));
            else
                a.addView(trailing, WRAP, WRAP);
        }
        if (click != null) {
            a.setBackground(ripple(this, Color.TRANSPARENT, 14));
            a.setOnClickListener(t -> click.run());
            a.setFocusable(true);
        }
        add(parent, a, WRAP, 0);
        return a;
    }
    void chooseLanguage(Runnable after) {
        LanguagePicker.show(this, after);
    }
    boolean permission() {
        return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED;
    }
    boolean enabled() {
        for (InputMethodInfo info : getSystemService(InputMethodManager.class).getEnabledInputMethodList())
            if (getPackageName().equals(info.getPackageName()))
                return true;
        return false;
    }
    void picker() {
        InputGuide.picker(this);
    }
    void openIme() {
        open(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
    }
    void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ex) {
            Toast.makeText(this, "Этот раздел недоступен. Откройте настройки системы.", Toast.LENGTH_LONG)
                .show();
        }
    }
    DictationPresentation.Access micAccess() {
        boolean granted = permission();
        boolean asked = !granted && Prefs.option(this, "asked", false);
        return DictationPresentation.access(granted, asked, asked
            && !shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO));
    }
    void microphone() {
        if (micAccess() == DictationPresentation.Access.SETTINGS) {
            open(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } else {
            Prefs.get(this).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, 10);
        }
    }
    static final class Glyph extends View implements AppearanceUpdate.Icon {
        @Override public void recolor(AppearanceUpdate update) {
            p.setColor(update.foreground(p.getColor()));
        }

        final String key;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Glyph(Context c, String key, int color) {
            super(c);
            this.key = key;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(1.9f);
            setMinimumWidth(dp(c, 24));
            setMinimumHeight(dp(c, 24));
        }
        @Override public CharSequence getAccessibilityClassName() {
            return isClickable() ? Button.class.getName() : super.getAccessibilityClassName();
        }
        @Override
        protected void onDraw(Canvas c) {
            if (isFocused()) {
                int color = p.getColor();
                p.setColor(Appearance.current(getContext()).focus);
                p.setStrokeWidth(dp(getContext(),3));
                float edge = dp(getContext(),2), radius = dp(getContext(),16);
                c.drawRoundRect(edge,edge,getWidth()-edge,getHeight()-edge,radius,radius,p);
                p.setColor(color);
                p.setStrokeWidth(1.9f);
            }
            float s = Math.min(dp(getContext(), 24), Math.min(getWidth(), getHeight())) / 24f;
            c.translate(getWidth() / 2f - 12 * s, getHeight() / 2f - 12 * s);
            c.scale(s, s);
            switch (key) {
                case "tune":
                    for (int i = 0; i < 3; i++) {
                        int x = i == 1 ? 15 : 9, y = 5 + i * 7;
                        c.drawLine(3, y, x - 2.5f, y, p);
                        c.drawLine(x + 2.5f, y, 21, y, p);
                        c.drawCircle(x, y, 2.4f, p);
                    }
                    break;
                case "back":
                    c.drawLine(4, 12, 20, 12, p);
                    c.drawLine(4, 12, 11, 5, p);
                    c.drawLine(4, 12, 11, 19, p);
                    break;
                case "export":
                    c.drawLine(12, 3, 12, 15, p);
                    c.drawLine(7, 8, 12, 3, p);
                    c.drawLine(12, 3, 17, 8, p);
                    c.drawLine(4, 13, 4, 20, p);
                    c.drawLine(4, 20, 20, 20, p);
                    c.drawLine(20, 20, 20, 13, p);
                    break;
                case "close":
                    c.drawLine(6, 6, 18, 18, p);
                    c.drawLine(6, 18, 18, 6, p);
                    break;
                case "pause":
                    c.drawLine(8, 6, 8, 18, p);
                    c.drawLine(16, 6, 16, 18, p);
                    break;
                case "play":
                    Path tri = new Path();
                    tri.moveTo(6, 4);
                    tri.lineTo(19, 12);
                    tri.lineTo(6, 20);
                    tri.close();
                    c.drawPath(tri, p);
                    break;
                case "tick":
                    c.drawLine(5, 12, 10, 17, p);
                    c.drawLine(10, 17, 20, 6, p);
                    break;
                case "chevron":
                    c.drawLine(9, 6, 15, 12, p);
                    c.drawLine(15, 12, 9, 18, p);
                    break;
            }
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        LanguagePicker.onImportResult(this, requestCode, resultCode, data);
    }
}
