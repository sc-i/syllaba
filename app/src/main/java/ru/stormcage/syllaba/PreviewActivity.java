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
    private static final String BASE = "Встреча в пятницу\n\nОбсудить планы на следующую неделю и распределить задачи.";
    private static final String RESULT = "Напомни отправить команде meeting notes после встречи.";
    private static final String[] WORDS = {
        "Напомни", "Напомни отправить", "Напомни отправить команде",
        "Напомни отправить команде митинг", "Напомни отправить команде meeting",
        "Напомни отправить команде meeting notes", "Напомни отправить команде meeting notes после встречи."
    };
    private static final int[] STABLE = {0, 7, 17, 25, 25, 33, 39};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private DictationPanel panel;
    private TextView note, description, repeat;
    private String phase = "idle", current = "";
    private long elapsed, lastTick;
    private boolean running, resumed, inserted;
    private int shownIndex = -1;
    private final ReviewCaret.Range range=new ReviewCaret.Range();
    private boolean autoPaste;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed || !running) return;
            long now = SystemClock.uptimeMillis();
            elapsed += Math.min(300, Math.max(0, now - lastTick));
            lastTick = now;
            if ("listening".equals(phase)) {
                int index = Math.min(WORDS.length - 1, (int) (elapsed / 2200));
                if (index != shownIndex) {
                    shownIndex = index;
                    current = WORDS[index];
                    panel.stable(Math.min(STABLE[index], current.length()));
                    panel.render("listening", current, "Пример без микрофона");
                }
                // A finite synthetic envelope, deliberately unrelated to microphone input.
                float level = .15f + .27f * (float) Math.abs(Math.sin(elapsed / 370.0));
                panel.level(level, elapsed);
                if (elapsed >= WORDS.length * 2200L + 1500) refine(true);
            } else if ("refining".equals(phase)) {
                panel.progress("Повторное распознавание",Math.min(1f,elapsed/2400f));
                if (elapsed >= 2400) enterReview(autoPaste);
            } else if ("review".equals(phase) && elapsed >= 5000) {
                accept();
            }
            if (running && resumed) handler.postDelayed(this, 180);
        }
    };

    @Override public void onCreate(Bundle state) {
        Appearance palette = Appearance.apply(this);
        super.onCreate(state);
        palette.bars(getWindow(),false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Design.background(this));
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

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Math.max(d(16),(getResources().getDisplayMetrics().widthPixels-d(680))/2);
        header.setPadding(pad, d(8), pad, d(8));
        TextView back = Design.label(this, "‹", 32, Design.text(this), false);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Назад");
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(d(48), d(48)));
        TextView title = Design.label(this, "Пример диктовки", 19, Design.text(this), true);
        header.addView(title, new LinearLayout.LayoutParams(0, d(48), 1));
        repeat = Design.label(this, "Повторить", 14, Design.accent(this), true);
        repeat.setGravity(Gravity.CENTER);
        repeat.setContentDescription("Повторить демонстрацию");
        repeat.setOnClickListener(v -> start());
        header.addView(repeat, new LinearLayout.LayoutParams(d(90), d(48)));
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, d(8), pad, d(16));
        description = Design.label(this, "Пример заметки · демонстрация без записи", 13, Design.muted(this), false);
        content.addView(description);
        note = Design.label(this, BASE, 17, Design.text(this), false);
        note.setGravity(Gravity.TOP | Gravity.START);
        note.setLineSpacing(d(3), 1f);
        note.setPadding(d(18), d(18), d(18), d(18));
        note.setBackground(Design.shape(Design.surface(this), 20, this));
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(-1, -2);
        noteParams.topMargin = d(12);
        content.addView(note, noteParams);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        panel = new DictationPanel(this, this::action);
        panel.reviewSelection((source,displayed,anchor,caret)->{
            if(!resumed || panel!=source || !"review".equals(phase) || !current.equals(displayed)) return false;
            running=false;
            handler.removeCallbacks(tick);
            range.restore(anchor,caret);
            panel.reviewCursor(caret,anchor);
            return true;
        });
        root.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        panel.language("auto", "");
        panel.canUndo(false);
        showIdle();
        // Play once on entry; later runs always require an explicit action.
        start();
    }

    private int d(float n) { return Design.dp(this, n); }

    private void start() {
        handler.removeCallbacks(tick);
        inserted = false;
        note.setText(BASE);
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
        if (completed) current = RESULT;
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
        if (!current.isEmpty()) note.setText(BASE + "\n\n" + current);
        else inserted = false;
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
        if (key.startsWith("choose:")) {panel.language(key.substring(7),""); return;}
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
