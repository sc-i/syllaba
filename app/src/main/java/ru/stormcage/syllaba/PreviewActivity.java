package ru.stormcage.syllaba;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A self-contained, synthetic walkthrough of the same panel used by the IME. */
public class PreviewActivity extends Activity {
    private static final String BASE = "Планы на выходные";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private DictationPanel panel;
    private Stage screen;
    private TextView note;
    private String phase = "idle", current = "";
    private long elapsed, lastTick;
    private boolean running, resumed, inserted;
    private int shownIndex = -1;
    private final ReviewCaret.Range range=new ReviewCaret.Range();
    private boolean autoPaste;
    private String language="auto";

    // Keep only the example data across a configuration change. Never retain
    // an Activity, a View, a callback, or a reference to the real editor.
    static final class ExampleState {
        String phase, current, language, note;
        long elapsed;
        int shownIndex, anchor, cursor;
        boolean inserted, running, autoPaste;

        void display(DictationPanel panel) {
            panel.language(language,"");
            panel.canUndo(inserted);
            if ("idle".equals(phase)) {
                panel.render("idle","","Пример без микрофона");
            } else if ("review".equals(phase)) {
                panel.stable(current.length());
                panel.render("review",current,"Проверьте текст");
                panel.reviewCursor(cursor,anchor);
            } else {
                panel.stable(shownIndex<0 ? 0 : PreviewPhrase.stable(shownIndex));
                if ("refining".equals(phase)) {
                    panel.render(phase,current,"");
                    panel.progress("Повторное распознавание",Math.min(1f,elapsed/2400f));
                } else {
                    panel.render("listening",current,"Пример без микрофона");
                    panel.level(0,elapsed);
                    if ("paused".equals(phase)) panel.render("paused",current,"Пример без микрофона");
                }
            }
        }
    }

    @Override public Object onRetainNonConfigurationInstance() {
        if (isFinishing() || note==null) return null;
        ExampleState saved=new ExampleState();
        saved.phase=phase;
        saved.current=current;
        saved.language=language;
        saved.note=note.getText().toString();
        saved.elapsed=elapsed;
        saved.shownIndex=shownIndex;
        saved.anchor=range.anchor;
        saved.cursor=range.cursor;
        saved.inserted=inserted;
        saved.running=running;
        saved.autoPaste=autoPaste;
        return saved;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed || !running) return;
            long now = SystemClock.uptimeMillis();
            elapsed += Math.min(300, Math.max(0, now - lastTick));
            lastTick = now;
            if ("listening".equals(phase)) {
                int index = PreviewPhrase.index(elapsed);
                if (index != shownIndex) {
                    shownIndex = index;
                    current = PreviewPhrase.draft(index);
                    panel.stable(PreviewPhrase.stable(index));
                    panel.render("listening", current, "Пример без микрофона");
                }
                // A finite synthetic envelope, deliberately unrelated to microphone input.
                float level = .15f + .27f * (float) Math.abs(Math.sin(elapsed / 370.0));
                panel.level(level, elapsed);
                if (elapsed >= PreviewPhrase.END_MS) refine(true);
            } else if ("refining".equals(phase)) {
                panel.progress("Повторное распознавание",Math.min(1f,elapsed/2400f));
                if (elapsed >= 2400) enterReview(autoPaste);
            } else if ("review".equals(phase) && elapsed >= 5000) {
                accept();
            }
            if (running && resumed) handler.postDelayed(this, 180);
        }
    };

    /** The same view tree is also measured without a window or microphone. */
    static final class Stage extends LinearLayout {
        final ScrollView viewport;
        final DictationPanel panel;
        final TextView note;
        boolean revealPanel;

        Stage(android.content.Context context,Appearance palette,Runnable close,Runnable restart,
                java.util.function.Consumer<String> action) {
            super(context);
            setOrientation(VERTICAL);
            setBackgroundColor(palette.background);
            panel=new DictationPanel(context,action,true);
            LinearLayout header = new LinearLayout(context);
            header.setGravity(Gravity.CENTER_VERTICAL);
            android.content.res.Configuration config = getResources().getConfiguration();
            boolean shortTitle = config.screenWidthDp / Math.max(1f,config.fontScale) < 430;
            int pad = Math.max(d(DictationPresentation.gutter(config.screenWidthDp)), d((config.screenWidthDp-640)/2));
            header.setPadding(pad, d(8), pad, d(8));
            View back = new Page.Glyph(context,"back",palette.ink);
            back.setFocusable(true);
            back.setBackground(Design.ripple(context,palette.surface,16));
            back.setContentDescription("Назад");
            back.setOnClickListener(v -> close.run());
            header.addView(back, new LinearLayout.LayoutParams(d(48), d(48)));
            TextView title = Design.label(context,shortTitle ? "Пример" : "Пример диктовки",shortTitle ? 16 : 20,palette.ink,true);
            title.setPadding(d(8),0,d(4),0);
            title.setMinHeight(d(48));
            if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
            header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            TextView repeat = Design.label(context, "Заново", 14, palette.accent, true);
            repeat.setBackground(Design.ripple(context,palette.alternate,14));
            repeat.setFocusable(true);
            repeat.setMinHeight(d(48));
            repeat.setGravity(Gravity.CENTER);
            repeat.setContentDescription("Повторить демонстрацию");
            repeat.setOnClickListener(v -> restart.run());
            header.addView(repeat, new LinearLayout.LayoutParams(d(config.fontScale > 1.5f ? 104 : 84), -2));
            addView(header);

            // The entire example can overflow in landscape or with large text.
            // Leave Back and Repeat fixed, and keep the note and panel reachable
            // in one scroll surface. Only move it on explicit (re)start or insert.
            viewport = new ScrollView(context) {
                @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                    super.onLayout(changed,l,t,r,b);
                    if (!revealPanel || panel.getHeight()==0 || getHeight()==0) return;
                    revealPanel=false;
                    scrollTo(0,DictationPresentation.previewOffset(getHeight(),panel.getTop(),
                        panel.getHeight(),d(48)+panel.getPaddingBottom()));
                }
            };
            viewport.setFillViewport(true);
            LinearLayout stage=new LinearLayout(context);
            stage.setOrientation(LinearLayout.VERTICAL);
            viewport.addView(stage);
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            boolean tight=config.screenWidthDp / Math.max(1f,config.fontScale)<250;
            content.setPadding(pad, d(tight?4:8), pad, d(tight?4:16));
            String explanation=tight ? "Микрофон выключен" : "Готовая фраза. Микрофон выключен.";
            TextView description = Design.label(context, explanation, 14, palette.muted, false);
            content.addView(description);
            note = Design.label(context, BASE, 18, palette.ink, false);
            note.setGravity(Gravity.TOP | Gravity.START);
            note.setLineSpacing(d(5), 1f);
            note.setPadding(d(18), d(tight?10:18), d(18), d(tight?10:18));
            note.setBackground(Design.shape(Design.surface(context), 20, context));
            LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(-1, -2);
            noteParams.topMargin = d(12);
            content.addView(note, noteParams);
            note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            stage.addView(content, new LinearLayout.LayoutParams(-1, -2, 1));
            addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
            stage.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        }

        private int d(float n) { return Design.dp(getContext(),n); }
    }

    @Override public void onCreate(Bundle state) {
        Appearance palette = Appearance.apply(this);
        super.onCreate(state);
        palette.bars(getWindow(),false);
        Stage root=new Stage(this,palette,this::finish,this::start,this::action);
        screen=root;
        note=root.note;
        panel=root.panel;
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            Appearance.Navigation navigation = new Appearance.Navigation();
            root.setOnApplyWindowInsetsListener((v,i) -> {
                navigation.sync(getWindow(),palette,i);
                android.graphics.Insets in = i.getInsets(android.view.WindowInsets.Type.statusBars()
                    | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(0,in.top,0,0);
                return i;
            });
        }
        setContentView(root);

        panel.reviewSelection((source,displayed,anchor,caret)->{
            if(!resumed || panel!=source || !"review".equals(phase) || !current.equals(displayed)) return false;
            running=false;
            handler.removeCallbacks(tick);
            range.restore(anchor,caret);
            panel.reviewCursor(caret,anchor);
            return true;
        });
        if (getLastNonConfigurationInstance() instanceof ExampleState saved) {
            phase=saved.phase;
            current=saved.current;
            language=saved.language;
            elapsed=saved.elapsed;
            shownIndex=saved.shownIndex;
            inserted=saved.inserted;
            autoPaste=saved.autoPaste;
            running=saved.running;
            range.restore(saved.anchor,saved.cursor);
            note.setText(saved.note);
            screen.revealPanel=!"idle".equals(phase);
            saved.display(panel);
        } else {
            panel.language(language,"");
            showIdle();
            // Play once on entry. Rotating a paused or completed example
            // must not start another demonstration.
            start();
        }
    }

    private void start() {
        handler.removeCallbacks(tick);
        inserted = false;
        panel.canUndo(false);
        note.setText(BASE);
        screen.revealPanel=true;
        screen.viewport.requestLayout();
        current = "";
        shownIndex = -1;
        phase = "listening";
        elapsed = 0;
        lastTick = SystemClock.uptimeMillis();
        running = true;
        panel.stable(0);
        panel.render(phase, current, "Пример без микрофона");
        panel.level(0, 0);
        if (resumed) handler.postDelayed(tick, 900);
    }

    private void refine(boolean completed) {
        autoPaste = completed;
        phase = "refining";
        elapsed = 0;
        lastTick = SystemClock.uptimeMillis();
        panel.render(phase,current,"");
        panel.progress("Повторное распознавание",0);
    }
    private void enterReview(boolean completed) {
        phase = "review";
        current = PreviewPhrase.checked(current,completed);
        elapsed = 0;
        lastTick = SystemClock.uptimeMillis();
        panel.stable(current.length());
        panel.level(0, 0);
        range.reset(current.length());
        panel.render(phase, current, "Проверьте текст");
        panel.reviewCursor(range.cursor,range.anchor);
    }

    private void accept() {
        handler.removeCallbacks(tick);
        running = false;
        inserted = true;
        if (!current.isEmpty()) {
            note.setText(BASE + "\n\n" + current);
            screen.revealPanel=false;
            screen.viewport.scrollTo(0,0);
        } else inserted = false;
        showIdle();
    }

    private void showIdle() {
        phase = "idle";
        panel.stable(0);
        panel.render("idle", "", "Пример без микрофона");
        panel.canUndo(inserted);
    }

    private void cancel() {
        handler.removeCallbacks(tick);
        running = false;
        current = "";
        showIdle();
    }

    private void action(String key) {
        if (phase.equals("review") && (key.startsWith("caret:") || key.startsWith("wordAt:")
            || key.startsWith("cursor:") || key.startsWith("erase:")
            || key.length() == 1 || key.equals("space") || key.equals("newline") || key.equals("backspace"))) {
            running = false;
            handler.removeCallbacks(tick);
            if (key.startsWith("caret:")) range.reset(Integer.parseInt(key.substring(6)));
            else if (key.startsWith("wordAt:")) range.selectWord(current,Integer.parseInt(key.substring(7)));
            else if (key.startsWith("cursor:")) range.horizontal(current,Integer.parseInt(key.substring(7)),false);
            else {
                int caret=range.cursor;
                int start = key.equals("backspace") ? EraseGesture.start(current,caret,1)
                    : key.startsWith("erase:") ? EraseGesture.start(current,caret,Integer.parseInt(key.substring(6))) : caret;
                String add = key.equals("space") ? " " : key.equals("newline") ? "\n" : key.length()==1 ? key : "";
                start=range.start(start);
                current = current.substring(0,start)+add+current.substring(range.end(caret));
                range.reset(ReviewCaret.afterEdit(current,start+add.length()));
                panel.render("review",current,"Нажмите галочку для вставки");
            }
            panel.reviewCursor(range.cursor,range.anchor);
            return;
        }
        if (key.startsWith("choose:")) {
            language=key.substring(7);
            panel.language(language,"");
            return;
        }
        switch (key) {
            case "start": case "holdStart":
                if ("idle".equals(phase)) start();
                break;
            case "holdLock":
                panel.render(phase,current,"Пример без микрофона");
                break;
            case "holdEnd": case "stop":
                if ("listening".equals(phase) || "paused".equals(phase)) {
                    running = true;
                    if (current.isEmpty()) { cancel(); break; }
                    refine(false);
                    handler.removeCallbacks(tick);
                    if (resumed) handler.postDelayed(tick, 180);
                }
                break;
            case "holdCancel": case "cancel": cancel(); break;
            case "pause":
                if ("listening".equals(phase)) {
                    phase = "paused";
                    running = false;
                    handler.removeCallbacks(tick);
                    panel.level(0, elapsed);
                    panel.render(phase, current, "Пример без микрофона");
                }
                break;
            case "resume":
                if ("paused".equals(phase)) {
                    phase = "listening";
                    running = true;
                    lastTick = SystemClock.uptimeMillis();
                    panel.render(phase, current, "Пример без микрофона");
                    if (resumed) handler.postDelayed(tick, 180);
                }
                break;
            case "accept": if ("review".equals(phase)) accept(); break;
            case "undo":
                if (inserted) { inserted = false; note.setText(BASE); panel.canUndo(false); }
                break;
            case "keyboard": case "picker": case "settings": case "languages": finish(); break;
            default: break;
        }
    }

    @Override public boolean onKeyDown(int code, android.view.KeyEvent e) {
        if (code == android.view.KeyEvent.KEYCODE_BACK && panel.closeChoices()) return true;
        if (panel.navigate(code,e)) return true;
        if (code == android.view.KeyEvent.KEYCODE_ESCAPE) { cancel(); return true; }
        if (code == android.view.KeyEvent.KEYCODE_ENTER && e.getRepeatCount() == 0) {
            action("review".equals(phase) ? "accept" : "idle".equals(phase) ? "start" : "stop");
            return true;
        }
        return super.onKeyDown(code,e);
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (running) { lastTick = SystemClock.uptimeMillis(); handler.postDelayed(tick, 900); }
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }
}
