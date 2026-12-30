package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.speech.RecognizerIntent;
import android.text.*;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Page implements Engine.Listener {
    private LinearLayout hero, tools, setupArea;
    private TextView compare;
    private String lastLive="", checked="", rendered="", reference="";
    private long editorRevision;
    private TextView status, language, hint, clock, editorTitle, keyboardShortcut;
    private View pause, resume, cancel;
    private EditText editor;
    private VoiceControlView voice;
    private Engine engine,retryEngine;
    private FinalText.Versions versions;
    private String editedBase,editedValue;
    private boolean applying, privateSession, privateDraft, previousPrivate, editingLive, fresh, startPaused;
    private boolean canShare(){
        return !privateDraft && Policy.forApp(this,getPackageName()).share;
    }
    private final class DraftEditor extends EditText {
        DraftEditor(){super(MainActivity.this);}
        @Override public boolean onTextContextMenuItem(int id){
            if (id==android.R.id.copy||id==android.R.id.cut||id==android.R.id.shareText){
                if(!canShare())return false;
                if(id==android.R.id.copy || id==android.R.id.cut) {
                    int a=getSelectionStart(),b=getSelectionEnd();
                    if(a<0||b<0||a==b)return false;
                    if(!FinalText.copy(MainActivity.this,selected()))return false;
                    if(id==android.R.id.cut)getText().delete(Math.min(a,b),Math.max(a,b));
                    return true;
                }
            }
            return super.onTextContextMenuItem(id);
        }
        @Override public boolean performAccessibilityAction(int action,Bundle args){
            if(!canShare() && (action==android.view.accessibility.AccessibilityNodeInfo.ACTION_COPY
                ||action==android.view.accessibility.AccessibilityNodeInfo.ACTION_CUT))return false;
            return super.performAccessibilityAction(action,args);
        }
    }
    private void secureDraft(boolean protect){
        protect |= returning;
        privateDraft=protect;
        if(editor==null)return;
        editor.setLongClickable(canShare());
        editor.setImeOptions(protect?editor.getImeOptions()|android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING:
            editor.getImeOptions() & ~android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        editor.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        editor.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if(protect)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private String previousText="";
    private void recordingOptions(){
        if(working()||returning)return;
        String[] options={"Дополнить текст","Начать новый черновик","Открыть на паузе","Проверить готовность"};
        new AlertDialog.Builder(this).setTitle("Как начать запись?")
            .setItems(options,(d,i)->{
                if(i==3){open(new Intent(this,InputGuide.class));return;}
                if(!permission()){microphone();return;}
                fresh=i==1;startPaused=i==2;
                try{toggle();}finally{fresh=startPaused=false;}
            }).setNegativeButton("Отмена",null).show();
    }
    private boolean editableNow(){
        return working() && !returning && ("paused".equals(phase)||editingLive&&"listening".equals(phase));
    }
    private String destination(){
        return returning ? request.origin() : getPackageName();
    }
    private boolean allowed(){
        Policy p=Policy.forApp(this,destination());
        return returning ? request.canCapture() : p.capture && (p.personal || privateSession);
    }
    private long audioTime;
    private String selected(){
        int a=editor.getSelectionStart(),b=editor.getSelectionEnd();
        return a>=0 && b>=0 && a!=b?editor.getText().subSequence(Math.min(a,b),Math.max(a,b)).toString():editor.getText().toString();
    }
    private void cancelByUser(){
        if(returning){finish();return;}
        if(audioTime<30000 && lastLive.length()<80){discard();return;}
        if(engine!=null)engine.pause(true);
        new AlertDialog.Builder(this).setTitle("Отбросить запись?")
            .setMessage("Запись и её расшифровка будут удалены.")
            .setNegativeButton("Оставить",null).setPositiveButton("Отбросить",(d,i)->{if(working())discard();}).show();
    }
    private SessionTiming timing=new SessionTiming(false);
    private String phase = "idle", prior = "", lang, detected = "";
    private RecognizeActivity request;
    // A successful later take verifies only that take, never older text in the same request.
    private boolean requestNeedsReview;
    private boolean returning, askMic, wide, compact, narrow, landscape;
    private int priorStart, priorEnd;
    private MicTouch micKey;
    private boolean keyboardVisible, foreground;
    private boolean holding;
    private MicTouch bindMic(View view) {
        return new MicTouch(view, () -> !working() && permission(), () -> {
            holding = true;
            toggle();
        }, () -> {
            if (holding && working()) {
                holding = false;
                toggle();
            }
        }, () -> { if (holding && working()) cancelByUser(); }).onLock(()->{holding=false;draw();});
    }
    private boolean working() {
        return engine != null;
    }
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        returning = this instanceof RecognizeActivity;
        if (returning) {
            request=(RecognizeActivity)this;
            lang=request.initialize();
            if(lang==null) { setResult(RecognizerIntent.RESULT_CLIENT_ERROR);finish();return; }
            request.header();
        } else toolbar("Syllaba",false);
        android.content.res.Configuration config = getResources().getConfiguration();
        landscape = !returning && config.screenWidthDp >= 480 && config.screenHeightDp < 490
            && config.screenWidthDp > config.screenHeightDp;
        wide = !returning && (config.screenWidthDp >= 840 || landscape);
        narrow = (wide ? (config.screenWidthDp - 60) / 2 : config.screenWidthDp)
            / Math.max(1f,config.fontScale) < 343;
        compact = returning || config.screenHeightDp < (wide ? 570 : 740);
        ScrollView scroll = (ScrollView) body.getParent();
        scroll.setFillViewport(!returning);
        LinearLayout draft = column();
        LinearLayout controls = wide ? column() : body;
        setupArea = column();
        if (wide) {
            LinearLayout panes = row();
            panes.addView(draft, new LinearLayout.LayoutParams(0, WRAP, landscape ? 1f : 1.3f));
            spacer(panes, landscape ? 12 : 22);
            grow(panes, controls, WRAP);
            add(body, panes, WRAP, landscape ? 0 : 16);
            // The right column starts level with the editor.
        } else {
            // Keep the editor in the same hierarchy for the entire input connection.
            add(body, setupArea, WRAP, 0);
            LinearLayout.LayoutParams draftSize = lp(FULL, WRAP, compact ? 4 : 12);
            if(!returning) draftSize.weight = 1;
            body.addView(draft, draftSize);
        }
        LinearLayout title = row();
        editorTitle = txt("Черновик", narrow ? 17 : 20, ink, true);
        if(!returning){
            editorTitle.setOnClickListener(v->recordingOptions());
            editorTitle.setContentDescription("Варианты начала записи");
            editorTitle.setBackground(ripple(this,Color.TRANSPARENT,14));
        }
        editorTitle.setSingleLine(true);
        editorTitle.setEllipsize(TextUtils.TruncateAt.END);
        grow(title, editorTitle, WRAP);
        if (!returning) {
            keyboardShortcut = button("Клавиатура", Color.TRANSPARENT, accentColor, () -> {
                if (enabled()) { editor.requestFocus(); picker(); }
                else SettingsActivity.samsung(this);
            });
            title.addView(keyboardShortcut, d(narrow ? 106 : 132), d(48));
        }
        add(draft, title, 48, 0);
        if (returning) {
            if(getLastNonConfigurationInstance() instanceof RequestDraft retained) {
                prior=retained.text;
                requestNeedsReview=retained.unverified;
                if(requestNeedsReview)phase="unverified";
            }
        } else if (b != null) {
            prior = b.getString("draft", "");
            if (b.getBoolean("unverified", false)) phase = "unverified";
        }
        // Oreo will otherwise focus the first EditText and immediately hide
        // the microphone behind the keyboard on a voice-first launch.
        body.setFocusableInTouchMode(true);
        body.requestFocus();
        editor = new DraftEditor();
        secureDraft(false);
        editor.setTextSize(18);
        editor.setTextColor(ink);
        editor.setHintTextColor(sub);
        editor.setText(prior);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.setLineSpacing(d(3), 1f);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setBackground(shape(panelColor, 22, this));
        editor.setPadding(d(16), d(14), d(16), d(14));
        editor.setHint((narrow ? "Здесь появится текст" : "Здесь появится текст. Его можно поправить перед отправкой."));
        editor.setSaveEnabled(false);
        editor.setContentDescription("Текст диктовки");
        editor.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int i, int n, int a) {
                if(!applying && editableNow() && editedBase==null)editedBase=s.toString();
            }
            public void onTextChanged(CharSequence s, int i, int n, int a) {}
            public void afterTextChanged(Editable s) {
                editorRevision++;
                if(!applying && editableNow())editedValue=s.toString();
                if(!working() && retryEngine!=null && !applying){retryEngine.cancel();retryEngine=null;compare.setVisibility(View.GONE);}
                if (s.length()==0 && !working()) {
                    forgetPasses();
                    if(returning && requestNeedsReview && !applying) {
                        requestNeedsReview=false;
                        phase="idle";
                        draw();
                    }
                }
                if (tools != null && !working())
                    tools.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                if (editor.hasFocus())
                    editor.post(() -> {
                        android.text.Layout layout = editor.getLayout();
                        if (layout == null || editor.getSelectionEnd() < 0)
                            return;
                        int line = layout.getLineForOffset(editor.getSelectionEnd());
                        int bottom = layout.getLineBottom(line) + editor.getTotalPaddingTop();
                        editor.requestRectangleOnScreen(
                            new Rect(0, bottom - d(35), editor.getWidth(), bottom + d(14)), true);
                    });
            }
        });
        int editorHeight = landscape ? Math.max(76,config.screenHeightDp - 210) : wide ? Math.min(430, Math.max(168, config.screenHeightDp - 260))
                                : compact ? 96 : 140;
        LinearLayout.LayoutParams field = lp(FULL, editorHeight, 4);
        if (!wide && !returning) field.weight = 1;
        draft.addView(editor, field);
        tools = row();
        TextView copy = button(returning ? request.actionTitle() : narrow ? "Копия" : "Копировать", accentColor, onAccent(this), () -> {
            String text = editor.getText().toString();
            if (returning) {
                if (!working() && foreground) request.confirm(text, requestNeedsReview);
            } else {
                if(!canShare()){hint("Копирование запрещено для этой записи");return;}
                if (!FinalText.copy(this, selected())) return;
                if (Build.VERSION.SDK_INT < 33)
                    Toast.makeText(this, "Текст скопирован", Toast.LENGTH_SHORT).show();
            }
        });
        if (returning) copy.setFilterTouchesWhenObscured(true);
        grow(tools, copy, 48);
        spacer(tools, 8);
        if (!returning) {
            grow(tools, button("Экспорт", surfaceAlt(this), ink, () -> {
                if(canShare())
                    Policy.export(this,getPackageName(),selected());
                else hint("Экспорт запрещён для этой записи");
            }), 48);
            spacer(tools, 8);
        }
        tools.addView(glyph("close", "Очистить текст", ink, surfaceAlt(this), () ->
            new AlertDialog.Builder(this).setTitle("Очистить текст?")
                .setNegativeButton("Отмена", null).setPositiveButton("Очистить", (a, i) -> {
                    forgetPasses(); editor.setText(""); previousText=prior="";privateSession=false;secureDraft(false);phase = "idle"; draw();
                }).show()), d(48), d(48));
        add(draft, tools, WRAP, 10);
        compare = button("Сравнить распознавание", Color.TRANSPARENT, accentColor, this::reviewAction);
        compare.setContentDescription("Сравнить распознавание");
        compare.setVisibility(View.GONE);
        if (!returning) add(draft,compare,48,2);
        hero = column();
        int inset = d(landscape ? 10 : 16);
        hero.setPadding(inset, d(landscape ? 4 : 9), inset, d(landscape ? 6 : 12));
        hero.setBackground(shape(panelColor, 26, this));
        add(controls, hero, WRAP, landscape ? 2 : wide ? 48 : compact ? 10 : 16);
        if (wide) add(controls, setupArea, WRAP, 0);
        LinearLayout top = row();
        status = txt("Диктовка", narrow ? 15 : 16, ink, true);
        status.setSingleLine();
        status.setEllipsize(TextUtils.TruncateAt.END);
        grow(top, status, WRAP);
        clock = txt("", 13, sub, true);
        top.addView(clock);
        spacer(top, 8);
        language = txt("", 13, accentColor, true);
        language.setGravity(Gravity.CENTER);
        language.setBackground(new android.graphics.drawable.InsetDrawable(
            ripple(this, surfaceAlt(this), 18), 0,d(6),0,d(6)));
        language.setPadding(d(12),0,d(12),0);
        language.setSingleLine();
        language.setEllipsize(TextUtils.TruncateAt.END);
        language.setMaxWidth(d(narrow ? 98 : Math.min(185,config.screenWidthDp*.40f)));
        language.setOnClickListener(v -> {
            if (canCorrect()) chooseCorrection();
            else if (!working()) {
                if (requestedLanguage()) {
                    Toast.makeText(this, "Язык запроса · " + Prefs.title(lang), Toast.LENGTH_LONG).show();
                } else pickDictationLanguage();
            }
        });
        top.addView(language, WRAP, d(48));
        add(hero, top, 48, 0);
        FrameLayout voiceArea = new FrameLayout(this);
        voice = new VoiceControlView(this);
        if (returning) voice.setFilterTouchesWhenObscured(true);
        voice.setContentDescription("Начать диктовку");
        voice.setFocusable(true);
        voice.setOnClickListener(v -> toggle());
        micKey = bindMic(voice);
        voiceArea.addView(voice, new FrameLayout.LayoutParams(FULL, FULL));
        cancel = glyph("close", "Отменить диктовку", ink, surfaceAlt(this), this::cancelByUser);
        FrameLayout.LayoutParams left = new FrameLayout.LayoutParams(d(48), d(48), Gravity.START | Gravity.CENTER_VERTICAL);
        voiceArea.addView(cancel, left);
        pause = glyph("pause", "Пауза", ink, surfaceAlt(this), () -> {
            if (engine != null) engine.pause(!phase.equals("paused"));
        });
        FrameLayout.LayoutParams right = new FrameLayout.LayoutParams(d(48), d(48), Gravity.END | Gravity.CENTER_VERTICAL);
        voiceArea.addView(pause, right);
        resume = glyph("play", "Продолжить", ink, surfaceAlt(this), () -> {
            if (engine != null) engine.pause(false);
        });
        FrameLayout.LayoutParams rightResume = new FrameLayout.LayoutParams(d(48), d(48), Gravity.END | Gravity.CENTER_VERTICAL);
        voiceArea.addView(resume, rightResume);
        add(hero, voiceArea, landscape ? 82 : compact ? 90 : 112, 0);
        hint = txt("Нажмите или удерживайте, пока говорите", 13, sub, false);
        hint.setGravity(Gravity.CENTER);
        hint.setMinHeight(d(landscape ? 36 : 42));
        add(hero, hint, WRAP, 0);
        micKey.onCancelHint(armed -> {
            hint.setTextColor(armed ? appearance.danger : sub);
            hint.setText(armed ? "Отпустите для отмены" : MicTouch.hint(voice));
        });
        // Hide this microphone while an on-screen keyboard is open, including Syllaba's own IME.
        body.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            Rect visible = new Rect();
            body.getWindowVisibleDisplayFrame(visible);
            int rootHeight = body.getRootView().getHeight();
            boolean shown = rootHeight > 0 && rootHeight - visible.bottom > d(160);
            if (Build.VERSION.SDK_INT >= 30 && body.getRootWindowInsets() != null)
                shown = body.getRootWindowInsets().isVisible(WindowInsets.Type.ime());
            // A previous app's keyboard can still occupy the window on the
            // first Oreo layout. Hide the controls only for our own editor.
            shown = shown && editor.hasFocus();
            if (shown != keyboardVisible) {
                keyboardVisible = shown;
                if (!working() && !holding) {
                    hero.setVisibility(shown ? View.GONE : View.VISIBLE);
                    setupArea.setVisibility(shown ? View.GONE : View.VISIBLE);
                    if(!shown)refresh();
                }
            }
        });
        readMicRequest(getIntent());
        draw();
    }
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A caller can request singleTop. Never attach a second request to the first draft.
        if (returning) { finish(); return; }
        if (working()) return;
        setIntent(intent);
        readMicRequest(intent);
        refresh();
    }

    private void readMicRequest(Intent intent) {
        // This activity is exported. An intent may only reveal the permission button.
        askMic = !returning && intent != null && intent.getBooleanExtra("askMic", false) && !permission();
        if (!askMic) return;
        ScrollView scroll = (ScrollView) body.getParent();
        scroll.post(() -> scroll.scrollTo(0, 0));
    }
    final void afterRequestPermission() {
        if (returning && !isFinishing() && foreground && !working() && permission()) toggle();
    }
    private void toggle() {
        if (working()) {
            engine.finishWithTail();
            state("refining");
            return;
        }
        if (returning && !request.canCapture()) {
            hint("Запись недоступна. Проверьте получателя и настройки приватности.");
            return;
        }
        if (!permission()) {
            microphone();
            return;
        }
        Policy policy=Policy.forApp(this,destination());
        if(!policy.capture){hint("Запись запрещена в настройках приватности");return;}
        String problem=InputGuide.blocker(this,lang==null?policy.language:lang);
        if(!problem.isEmpty()){
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Модель недоступна");
            if (requestedLanguage()) {
                dialog.setMessage("Приложение запросило язык «"+Prefs.title(lang)+"». "+problem)
                    .setPositiveButton("Модели для задач",(d,i)->open(new Intent(this,ModelTasksActivity.class)));
            } else {
                dialog.setMessage(problem).setPositiveButton("Языки и модели",(d,i)->pickDictationLanguage());
            }
            dialog.setNegativeButton("Отмена",null).show();
            return;
        }
        if(!returning)policy=Policy.begin(this,getPackageName());
        privateSession=!policy.personal;
        prepareDictation(new Engine(this, lang == null ? policy.language : lang,
            holding ? 0 : Prefs.silence(this), null, this, !returning && !privateSession));
        if(startPaused)engine.pause(true);
        engine.start();
    }
    void prepareDictation(Engine next) {
        forgetPasses();
        editedBase=editedValue=null;audioTime=0;
        previousPrivate=privateDraft;
        secureDraft(privateSession||!fresh&&privateDraft);
        editingLive=Prefs.option(this,"editLive",false);
        previousText=editor.getText().toString();
        prior = fresh?"":previousText;
        if(fresh)editor.setText("");
        priorStart = priorEnd = prior.length();
        if (!fresh && editor.hasFocus() && editor.getSelectionStart() >= 0) {
            priorStart = Math.min(editor.getSelectionStart(), editor.getSelectionEnd());
            priorEnd = Math.max(editor.getSelectionStart(), editor.getSelectionEnd());
        }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(editor.getWindowToken(), 0);
        editor.clearFocus();
        detected = "";
        timing=new SessionTiming(false);
        timing.start();
        engine = next;
        if(!prior.isEmpty() && priorStart==priorEnd) {
            // Leave the actual string untouched, including when a user types before the first partial.
            int marker=priorStart<prior.length()?priorStart:priorStart-1;
            editor.getText().setSpan(new android.text.style.BackgroundColorSpan((accentColor&0xffffff)|0x45000000),
                marker,marker+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if(priorEnd>priorStart) {
            editor.getText().setSpan(new android.text.style.BackgroundColorSpan((accentColor&0xffffff)|0x45000000),
                priorStart,priorEnd,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        phase = "loading";
        draw();
    }
    private void draw() {
        ScreenPolicy.apply(hero, foreground, phase);
        boolean busy = working();
        if (compare!=null) {
            String label=retryEngine!=null?"Проверить ещё раз":"paused".equals(phase)?"Проверить отрезок":"Сравнить распознавание";
            compare.setText(label);compare.setContentDescription(label);
            compare.setVisibility(!returning && (busy?"paused".equals(phase):retryEngine!=null|| !checked.isEmpty()) ? View.VISIBLE : View.GONE);
        }
        boolean paused = phase.equals("paused");
        boolean refining = phase.equals("refining");
        boolean loading = phase.equals("loading");
        if (!busy) { clock.setTextColor(sub); clock.setText(""); holding = false; voice.level(0); }
        voice.state(phase, holding);
        if (!refining) voice.progress(-1);
        voice.setContentDescription(busy ? (refining ? "Проверяю текст" : loading ? "Подготовка" : "Завершить диктовку") : "Начать диктовку");
        voice.setEnabled(holding || (!refining));
        hero.setVisibility(!busy && keyboardVisible ? View.GONE : View.VISIBLE);
        language.setEnabled(!busy || canCorrect());
        if (narrow) language.setVisibility(busy && !paused ? View.GONE : View.VISIBLE);
        if (narrow) clock.setVisibility(paused ? View.GONE : View.VISIBLE);
        cancel.setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        pause.setVisibility(busy && !loading && !refining && !paused ? View.VISIBLE : View.INVISIBLE);
        resume.setVisibility(busy && !loading && !refining && paused ? View.VISIBLE : View.INVISIBLE);
        status.setText(busy ? (refining         ? (narrow ? "Проверка" : "Уточняю текст")
                                      : paused  ? "Пауза"
                                      : loading ? "Подготовка"
                                                : "Слушаю")
                            : "Диктовка");
        hint.setText(busy ? (refining ? "Повторное распознавание всей записи"
                                    : paused  ? (canCorrect() ? "Можно сменить язык проверки" : "Микрофон выключен")
                                    : loading ? "Открываю языковую модель"
                                              : holding ? "Сдвиньте влево для отмены" : "Звук остаётся на устройстве")
                : requestNeedsReview || phase.equals("unverified") ? "Не удалось проверить всю запись. Проверьте текст перед отправкой."
                : phase.equals("done") ? "Готово. Текст можно отредактировать"
                                       : "Нажмите или удерживайте, пока говорите");
        boolean editable=!busy || editableNow();
        editor.setFocusableInTouchMode(editable);
        editor.setFocusable(editable);
        editor.setCursorVisible(editable);
        if(paused && !returning)hint.setText("Микрофон выключен · можно исправить текст");
        editor.setHint(busy ? "Говорите, и здесь появятся слова…"
                            : (narrow ? "Здесь появится текст" : "Здесь появится текст. Его можно поправить перед отправкой."));
        refresh();
    }
    private String currentLanguage() {
        return lang == null ? Prefs.language(this) : lang;
    }
    private boolean requestedLanguage() {
        return returning && request.fixedLanguage();
    }
    private void pickDictationLanguage() {
        LanguagePicker.show(this, () -> {
            lang = returning ? request.language() : null;
            refresh();
        }, returning ? ModelRoute.SERVICE : ModelRoute.EDITOR);
    }
    private boolean canCorrect() {
        return !returning && engine != null && "paused".equals(phase) && engine.correctionOptions().size() > 1;
    }
    private void chooseCorrection() {
        Engine session = engine;
        List<String> options = session.correctionOptions();
        String[] labels = new String[options.size()+1];
        labels[0] = "Как при запуске · "+Prefs.title(currentLanguage());
        for (int i = 0; i < options.size(); i++) labels[i+1] = Prefs.title(options.get(i));
        int selected = session.refinementLanguage() == null ? 0 : options.indexOf(session.refinementLanguage())+1;
        new AlertDialog.Builder(this).setTitle("Язык проверки этой записи")
            .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                if (engine == session && canCorrect()
                    && session.chooseRefinementLanguage(index == 0 ? null : options.get(index-1)))
                    updateLanguage();
                dialog.dismiss();
            }).setNegativeButton("Отмена", null).show();
    }
    private void updateLanguage() {
        if (language == null) return;
        String code = currentLanguage();
        String chosen = engine == null || returning ? null : engine.refinementLanguage();
        if (canCorrect() || chosen != null) {
            String check = chosen == null ? code : chosen;
            language.setText((narrow ? "" : "Проверка · ")+Prefs.displayCode(check)+(canCorrect() ? "  ▾" : ""));
            language.setContentDescription("Язык проверки "+Prefs.title(check)+", только для этой записи");
            return;
        }
        String name = Prefs.title(code);
        boolean showDetected = working() && Prefs.automatic(code) && !detected.isEmpty();
        language.setText(showDetected ? (narrow ? "" : "Авто · ") + Prefs.displayCode(detected) : (Prefs.automatic(code) ? (working() || narrow ? "Авто" : name) : Prefs.displayCode(code)) + "  ▾");
        language.setContentDescription(showDetected ? "Язык диктовки Авто, основной язык " + detected
                                                    : "Язык диктовки " + name);
    }
    private void refresh() {
        if (editor == null)
            return;
        updateLanguage();
        if (setupArea == null) return;
        setupArea.setVisibility(working()||keyboardVisible?View.GONE:View.VISIBLE);
        if(keyboardShortcut!=null && working())keyboardShortcut.setVisibility(View.GONE);
        editorTitle.setText(working() ? (narrow ? "Текст" : "В реальном времени") :
            returning ? (requestNeedsReview ? "Проверьте текст" : "Черновик") : narrow?"Текст ▾":"Черновик ▾");
        if (working()) {
            if (tools.getVisibility() == View.VISIBLE) tools.setVisibility(View.INVISIBLE);
        } else {
            tools.setVisibility(editor.length() == 0 ? View.GONE : View.VISIBLE);
            setupArea.removeAllViews();
            if (!returning) setup();
            else if ("idle".equals(phase) && !requestNeedsReview) {
                if(!permission())voice.setContentDescription("Разрешить микрофон");
                hint.setText(request.note(permission()));
            }
        }
    }
    private void setup() {
        boolean mic = permission(), keyboard = enabled();
        // On short screens the help link can share the title row until the keyboard is enabled.
        keyboardShortcut.setVisibility(keyboard || compact ? View.VISIBLE : View.GONE);
        keyboardShortcut.setText(keyboard ? "Клавиатура" : "Помощь");
        keyboardShortcut.setContentDescription(keyboard ? "Клавиатура" : "Как переключаться на Samsung");
        if (mic) askMic = false;
        if (phase.equals("idle")) {
            hint.setText(mic ? (landscape ? "Нажмите или удерживайте" : "Нажмите или удерживайте, пока говорите")
                             : "Разрешите микрофон · запись по нажатию");
            voice.setContentDescription(mic ? "Начать диктовку" : "Разрешить микрофон");
        }
        if (wide && !compact && (askMic || !keyboard))
            add(setupArea, txt(askMic ? "Микрофон для клавиатуры" : "Настройка ввода", 20, ink, true), 48, 0);
        if (!mic && askMic) {
            add(setupArea, button("Разрешить доступ к микрофону", accentColor, onAccent(this), this::microphone), 48, 8);
            TextView note = txt("Затем вернитесь к клавиатуре и нажмите на микрофон.", 14, sub, false);
            note.setGravity(Gravity.CENTER);
            add(setupArea, note, WRAP, 8);
        } else if (!mic && (keyboard || !compact)) {
            add(setupArea, button("Пример без микрофона", surfaceAlt(this), accentColor,
                () -> open(new Intent(this, PreviewActivity.class))), 48, 12);
        }
        if(!keyboardVisible && !Prefs.option(this,"guideSeen",false)){
            TextView info=txt("TinyASR · до 5 минут на устройстве. После остановки запись проверяется целиком. Сохранение истории включается отдельно.",13,sub,false);
            info.setGravity(Gravity.CENTER);
            add(setupArea,info,WRAP,4);
            add(setupArea,button("Понятно",Color.TRANSPARENT,accentColor,()->{
                Prefs.get(this).edit().putBoolean("guideSeen",true).apply();refresh();
            }),48,0);
        }
        if(!keyboardVisible && (!mic||!InputGuide.blocker(this).isEmpty()))
            add(setupArea,button("Проверить готовность",Color.TRANSPARENT,accentColor,()->open(new Intent(this,InputGuide.class))),48,2);
        if (!keyboard) {
            add(setupArea, button(narrow ? "Включить Syllaba" : "Включить клавиатуру Syllaba",
                mic ? accentColor : surfaceAlt(this), mic ? onAccent(this) : ink, this::openIme), 48, 8);
            if (!compact && mic && InputGuide.blocker(this).isEmpty())
                add(setupArea, button(Build.MANUFACTURER.equalsIgnoreCase("samsung")?"Клавиатура Samsung и обложка":"Как переключать клавиатуры",
                    Color.TRANSPARENT,accentColor, () -> open(new Intent(this,InputGuide.class))),48,0);
        }
    }
    @Override
    public void onRequestPermissionsResult(int req, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(req, permissions, results);
        refresh();
    }
    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        ScreenPolicy.apply(hero, true, phase);
        if(editor!=null)secureDraft(privateDraft);
        if (!working())
            refresh();
    }
    @Override
    protected void onPause() {
        foreground = false;
        ScreenPolicy.apply(hero, false, phase);
        if (micKey != null) micKey.reset();
        if (working()) {
            if(!returning && !lastLive.isEmpty()) {
                engine.cancel();engine=null;phase="unverified";
                if(!privateSession)Policy.interrupted(this,lastLive);
                draw();
            }else discard();
        }
        if(retryEngine!=null){retryEngine.cancel();retryEngine=null;draw();}
        super.onPause();
    }
    // Speech requests may contain sensitive text. Keep a draft across rotation only in RAM.
    static final class RequestDraft {
        final String text;
        final boolean unverified;
        RequestDraft(String text,boolean unverified){this.text=text;this.unverified=unverified;}
    }
    @Override public Object onRetainNonConfigurationInstance() {
        if(!returning || editor==null || isFinishing())return null;
        return new RequestDraft(working()?prior:editor.getText().toString(),requestNeedsReview);
    }
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (!returning && editor != null && !privateDraft && !previousPrivate)
            { out.putString("draft", working() ? prior : editor.getText().toString());
              out.putBoolean("unverified", phase.equals("unverified")); }
    }
    private void forgetPasses() {
        if(retryEngine!=null)retryEngine.cancel();
        retryEngine=null;versions=null;
        lastLive = checked = rendered = reference = "";
        if(compare != null) compare.setVisibility(View.GONE);
    }
    private String[] reproducibleEdit() {
        if (privateDraft || editedValue!=null || !FinalText.suggest(this) || !Prefs.option(this,Replacements.ENABLED,true)) return null;
        String edited=editor.getText().toString();
        String[] pair=CorrectionPair.from(reference,edited);
        if(pair==null) return null;
        // Never learn surrounding text or propose a chained substitution.
        String raw=versions!=null?versions.commands:SpokenCommands.apply(checked,FinalText.mode(this));
        String proposed=TermRules.apply(rendered,new String[]{pair[0]},new String[]{pair[1]});
        if(proposed.equals(rendered)) return null;
        Replacements rules=Replacements.read(this);
        if(rules.set(rules.find(pair[0]),pair[0],pair[1])==null && proposed.equals(rules.apply(raw)))return pair;
        String[] original=CorrectionPair.from(raw,proposed);
        if(original==null) return null;
        rules=Replacements.read(this);
        return rules.set(rules.find(original[0]),original[0],original[1])==null && proposed.equals(rules.apply(raw)) ? original:null;
    }
    private void reviewAction(){
        if(working() && "paused".equals(phase)){engine.requestSegment();return;}
        if(retryEngine==null){showComparison();return;}
        Engine next=retryEngine.retry(this);
        if(next==null)return;
        retryEngine=null;engine=next;phase="refining";draw();next.start();
    }
    private boolean versionCurrent(FinalText.Versions passes,VersionSelection pick) {
        return foreground && !isFinishing() && !isDestroyed() && !working() && !returning
            && passes==versions && allowed() && pick.current(editor.getText(),
                editor.getSelectionStart(),editor.getSelectionEnd(),editorRevision);
    }
    private void chooseVersion(){
        if(versions==null || working() || returning)return;
        FinalText.Versions passes=versions;
        VersionSelection pick=new VersionSelection(editor.getText().toString(),
            editor.getSelectionStart(),editor.getSelectionEnd(),editorRevision);
        ArrayList<String> labels=new ArrayList<>(),words=new ArrayList<>();
        String[] names={"На лету","Вся запись","После команд","С заменами"};
        String[] variants={lastLive,checked,versions.commands,rendered};
        for(int i=0;i<names.length;i++){
            String value=variants[i];
            if(value.isEmpty()||words.contains(value))continue;
            labels.add(names[i]);words.add(value);
        }
        ScrollView scroll=new ScrollView(this);
        LinearLayout rows=column();
        rows.setPadding(d(22),d(4),d(22),d(8));
        scroll.addView(rows);
        AlertDialog choices=new AlertDialog.Builder(this).setTitle("Вариант для последней диктовки")
            .setView(scroll).setNegativeButton("Отмена",null).create();
        ArrayList<String> fragments=new ArrayList<>();
        if(pick.start>=0 && pick.start<pick.end) {
            for(String value:words) {
                String part=pick.alternative(prior,priorStart,priorEnd,placedText(value));
                if(part==null || fragments.contains(part)) continue;
                fragments.add(part);
                if(fragments.size()>1)divider(rows);
                entry(rows,"Только выделение",part,new Glyph(this,"chevron",sub),()->{
                    choices.dismiss();
                    if(!versionCurrent(passes,pick))return;
                    editor.getText().replace(pick.start,pick.end,part);
                    editor.setSelection(Math.min(editor.length(),pick.start+part.length()));
                });
            }
        }
        for(int index=0;index<labels.size();index++){
            final int i=index;
            String preview=VersionExcerpt.preview(words,i,196);
            if(index>0 || !fragments.isEmpty())divider(rows);
            String name=fragments.isEmpty()?labels.get(i):"Вся диктовка · "+labels.get(i);
            entry(rows,name,preview,new Glyph(this,"chevron",sub),()->{
                choices.dismiss();
                if(!versionCurrent(passes,pick))return;
                Runnable apply=()->{
                    if(!versionCurrent(passes,pick))return;
                    editedBase=editedValue=null;showText(words.get(i),Integer.MAX_VALUE);
                    reference=editor.getText().toString();
                };
                if(!editor.getText().toString().equals(reference)||editedValue!=null)
                    new AlertDialog.Builder(this).setTitle("Заменить изменения с начала диктовки?")
                        .setMessage("Ручные исправления после начала записи будут потеряны.")
                        .setPositiveButton("Заменить",(dlg,buttonId)->apply.run()).setNegativeButton("Отмена",null).show();
                else apply.run();
            });
        }
        choices.show();
    }
    @Override public void modelReady(String id){timing.modelReady(id);}
    @Override public void refinementStarted(int width){timing.refinementStarted(width);}
    @Override public void quietGain(float factor){timing.quietGain(factor);}
    @Override public void hint(String note){
        if(note.startsWith("Осталась минута"))SessionFeedback.haptic(voice,"threshold");
        hint.setText(note);hint.announceForAccessibility(note);
    }
    @Override public void recovered(Engine source){retryEngine=source;}
    @Override public void segment(String words){
        if(!"paused".equals(phase)||!working())return;
        if(words.isEmpty()){hint("Не удалось проверить отрезок");return;}
        showText(words,Integer.MAX_VALUE);hint("Отрезок проверен · можно продолжать");
    }
    private void showComparison() {
        if (working() || returning || checked.isEmpty()) return;
        String[] correction = reproducibleEdit();
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = column();
        list.setPadding(d(22),d(4),d(22),d(12));
        scroll.addView(list);
        int[][] ranges = lastLive.isEmpty() ? new int[0][] : PassDiff.changes(lastLive, checked);
        compareRow(list, "На лету", lastLive.isEmpty() ? "Промежуточного текста не было" : lastLive, ranges,0);
        compareRow(list, checked.equals(lastLive) ? "Вся запись · совпадает" : "Проверка всей записи", checked,ranges,2);
        if (!checked.equals(rendered)) compareRow(list, "После команд и замен", rendered);
        if (correction != null) compareRow(list, "Ваша правка", correction[0]+" → "+correction[1]);
        else add(list,txt("Исправьте слово в черновике, чтобы предложить автозамену. Сравнение доступно до следующей записи или закрытия экрана.",14,sub,false),WRAP,16);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Последняя диктовка")
            .setView(scroll).setPositiveButton("Закрыть",null);
        if (correction != null) dialog.setNeutralButton("Создать замену",(a,i)->
            open(new Intent(this,ReplacementsActivity.class)
                .putExtra(ReplacementsActivity.EXTRA_ORIGINAL,correction[0])
                .putExtra(ReplacementsActivity.EXTRA_CORRECTED,correction[1])));
        if(versions!=null)dialog.setNegativeButton("Выбрать текст",(a,i)->chooseVersion());
        dialog.show();
    }
    private void compareRow(LinearLayout list,String title,String text) {
        compareRow(list,title,text,null,0);
    }
    private void compareRow(LinearLayout list,String title,String text,int[][] ranges,int offset) {
        add(list,txt(title,14,accentColor,true),WRAP,14);
        TextView value=txt(text,17,ink,false);
        if (ranges!=null && ranges.length>0) {
            SpannableString marked=new SpannableString(text);
            for (int[] region:ranges) {
                int a=region[offset], b=region[offset+1];
                if (b<=a) continue;
                marked.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),a,b,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                marked.setSpan(new android.text.style.BackgroundColorSpan((accentColor & 0x00ffffff) | 0x30000000),a,b,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            value.setText(marked);
        }
        value.setTextIsSelectable(canShare());
        add(list,value,WRAP,4);
    }
    private void discard() {
        forgetPasses();
        if (engine != null)
            engine.cancel();
        engine = null;
        secureDraft(previousPrivate);
        editor.setText(editedBase!=null && editedValue!=null && previousText.equals(prior)?
            GuardedText.cancel(prior,priorStart,priorEnd,editedBase,editedValue):previousText);
        if(!prior.equals(previousText))priorStart=priorEnd=previousText.length();
        phase = "idle";
        draw();
        // The next tap on the mic must respect the restored selection. Setting
        // only selection offsets leaves an unfocused EditText after clearFocus.
        if (priorEnd > priorStart && hasWindowFocus() && !isFinishing()) {
            boolean show = editor.getShowSoftInputOnFocus();
            editor.setShowSoftInputOnFocus(false);
            editor.requestFocusFromTouch();
            editor.setShowSoftInputOnFocus(show);
        }
        editor.setSelection(Math.min(priorStart, editor.length()), Math.min(priorEnd, editor.length()));
    }
    @Override
    public void silence(float value) {
        if (holding || !"listening".equals(phase)) return;
        hint.setText(SessionTiming.countdown(Prefs.silence(this),value,"Звук остаётся на устройстве"));
    }
    @Override public void state(String value) {
        timing.phase(value);
        phase = value;
        draw();
    }
    @Override
    public void detected(String code) {
        if (working() && Prefs.automatic(currentLanguage())
            && Languages.supported(code)) {
            detected = code;
            updateLanguage();
        }
    }
    @Override
    public void progress(long decoded, long total) {
        if (working() && "refining".equals(phase))
            { hint.setText(Engine.progressLabel(decoded, total));
              voice.progress(total > 0 ? Math.min(1f, (float) decoded / total) : 0f); }
    }
    @Override
    public void level(float normalized, long elapsedMs) {
        audioTime=elapsedMs;
        timing.audio(elapsedMs);
        if(!permission()||!allowed()){discard();hint("Доступ к записи отозван");return;}
        voice.level(normalized);
        long remaining=Math.max(0,300000-elapsedMs);
        clock.setText(String.format(Locale.ROOT, "−%02d:%02d", (remaining+999) / 60000, (remaining+999) / 1000 % 60));
        if (elapsedMs >= 285000) clock.setTextColor(accentColor);
    }
    private String placedText(String words) {
        return placedText(words,prior.substring(0,priorStart),prior.substring(priorEnd));
    }
    private String placedText(String words,String left,String right) {
        return returning||words.trim().isEmpty()?words:FinalText.insert(this,left,
            prior.substring(priorStart,priorEnd),right,words,versions!=null && versions.explicit);
    }
    private void showText(String words, int stable) {
        if (words == null || words.isEmpty()) {
            if(editedValue!=null)return;
            if (!editor.getText().toString().equals(prior)) editor.setText(prior);
            editor.setSelection(Math.min(priorEnd, editor.length()));
            return;
        }
        String left = prior.substring(0, priorStart);
        String right = prior.substring(priorEnd);
        String placed=placedText(words,left,right);
        int start=left.length();
        String full=left+placed+right;
        int insertionEnd=start+placed.length();
        if(editedValue!=null && editedBase!=null) {
            full=GuardedText.merge(editedBase,editedValue,full);
            insertionEnd=Math.max(0,full.length()-right.length());
            stable=Integer.MAX_VALUE;
        }
        int end=insertionEnd;
        applying=true;
        SpannableStringBuilder s=new SpannableStringBuilder(full);
        Editable current = editor.getText();
        int oldCursor=editor.getSelectionEnd();
        String old = current.toString(), next = s.toString();
        int prefix = 0;
        while (prefix < old.length() && prefix < next.length() && old.charAt(prefix) == next.charAt(prefix)) prefix++;
        int oldEnd = old.length(), newEnd = next.length();
        while (oldEnd > prefix && newEnd > prefix && old.charAt(oldEnd - 1) == next.charAt(newEnd - 1)) { oldEnd--; newEnd--; }
        current.replace(prefix, oldEnd, next.substring(prefix, newEnd));
        for(android.text.style.BackgroundColorSpan span:current.getSpans(0,current.length(),android.text.style.BackgroundColorSpan.class))
            current.removeSpan(span);
        for (ForegroundColorSpan span : current.getSpans(0, current.length(), ForegroundColorSpan.class)) current.removeSpan(span);
        applying=false;
        if (stable < placed.length() && start+placed.length()<=current.length()) current.setSpan(new ForegroundColorSpan(accentColor),
            start + Math.max(0, stable), start + placed.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int cursor=editedValue!=null && editor.hasFocus() && oldCursor>=0 ? oldCursor:end;
        editor.setSelection(Math.min(cursor, current.length()));
        editor.post(() -> editor.bringPointIntoView(Math.min(cursor, editor.length())));
    }
    @Override
    public void text(String next, int stable) {
        if (!returning && !next.isEmpty()) { lastLive = next; timing.text(next); }
        showText(next, stable);
    }
    @Override
    public void result(String text) {
        if(!allowed()){discard();hint("Обработка остановлена в настройках приватности");return;}
        versions=returning?null:FinalText.versions(this,lastLive,text,!privateSession);
        String output=returning?text:versions.rendered;
        if(!returning && FinalText.onlyCommands(this) && output.isEmpty()){
            String action=FinalText.action(this,text);
            boolean added=!privateSession && FinalText.openTerm(this,text);
            discard();
            if(added)return;
            if("start".equals(action)||"end".equals(action)){
                editor.requestFocus();editor.setSelection("start".equals(action)?0:editor.length());
            }else if(("upper".equals(action)||"lower".equals(action))&&priorStart<priorEnd){
                String fragment=prior.substring(priorStart,priorEnd);
                editor.getText().replace(priorStart,priorEnd,"upper".equals(action)?
                    fragment.toUpperCase(Locale.ROOT):fragment.toLowerCase(Locale.ROOT));
            }else hint("Для этой команды требуется выделение или другая команда");
            return;
        }
        if(!returning && output.trim().isEmpty() && priorStart!=priorEnd){
            engine=null;phase="idle";draw();
            editor.setText(prior);editor.setSelection(priorStart,priorEnd);
            new AlertDialog.Builder(this).setTitle("Заменить выделение пробельными символами?")
                .setPositiveButton("Заменить",(d,i)->{
                    if(!working() && prior.contentEquals(editor.getText()))showText(output,Integer.MAX_VALUE);
                }).setNegativeButton("Отмена",null).show();
            return;
        }
        showText(output, Integer.MAX_VALUE);
        if (!returning) {
            timing.done();checked=text;rendered=output;
            reference=editor.getText().toString();
            if(!privateSession && versions.choice == null) Policy.remember(this,output,false);
        }
        engine = null;
        phase = "done";
        draw();
        if (versions != null && versions.choice != null) chooseSymbol();
        if(audioTime>=299900)hint("5 минут · нажмите микрофон, чтобы добавить следующую часть");
    }
    private boolean canChoose(FinalText.Versions current) {
        return foreground && !isFinishing() && !isDestroyed() && current == versions
            && "done".equals(phase) && reference.contentEquals(editor.getText()) && allowed();
    }
    private void chooseSymbol() {
        FinalText.Versions current = versions;
        if (current == null || !canChoose(current)) return;
        if (current.choice == null) {
            if (!privateSession) Policy.remember(this, current.rendered, false);
            return;
        }
        SpokenChoiceDialog.show(this, current, next -> {
            if (!canChoose(current) || next == current) return;
            versions = next;
            rendered = next.rendered;
            showText(rendered, Integer.MAX_VALUE);
            reference = editor.getText().toString();
            draw();
            chooseSymbol();
        }, () -> {
            if (canChoose(current) && !privateSession) Policy.remember(this,current.rendered,false);
        });
    }
    @Override
    public void unverified(String text) {
        if (returning) requestNeedsReview=true;
        showText(text, Integer.MAX_VALUE);
        engine = null;
        phase = "unverified";
        draw();
        hint.setText("Не удалось проверить всю запись. Проверьте текст перед отправкой.");
        hint.announceForAccessibility("Не удалось проверить всю запись. Проверьте текст перед отправкой.");
    }
    @Override
    public void error(int code, String message) {
        if(!returning && working() && !lastLive.isEmpty()){
            engine.cancel();engine=null;phase="unverified";
            if(!privateSession)Policy.interrupted(this,lastLive);
            draw();
        }else discard();
        hint.setText(message);
        hint.announceForAccessibility(message);
    }

}
