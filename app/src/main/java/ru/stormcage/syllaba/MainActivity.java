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
    private TextView compare, copy, sharingNotice, copyScope;
    private View exportButton;
    private boolean checkingDraft, requestedMic, bottomRail;
    private String lastLive="", checked="", rendered="", reference="";
    private long editorRevision;
    private TextView status, language, hint, clock, editorTitle, keyboardShortcut;
    private View pause, resume, cancel;
    private EditText editor;
    private VoiceControlView voice;
    private final CaptureClock displayClock = new CaptureClock();
    private android.text.style.BackgroundColorSpan insertionMark;
    // Keep styling local to the editable. Draft copies and exports are plain text.
    private final class PendingWord extends android.text.style.CharacterStyle implements NoCopySpan {
        @Override public void updateDrawState(TextPaint paint) {
            paint.setColor(accentColor);
            paint.setUnderlineText(true);
        }
    }
    private final PendingWord pendingWord = new PendingWord();
    private SpeechProgressView progressRail;
    private CharSequence beforeSilence;
    private Engine engine,retryEngine;
    private FinalText.Versions versions;
    private String editedBase,editedValue;
    private boolean applying, privateSession, privateDraft, previousPrivate, editingLive, fresh, startPaused;
    private boolean canShare(){
        return !privateDraft && Policy.forApp(this,getPackageName()).share;
    }
    private final class DraftEditor extends EditText {
        private final Path selectedRange=new Path();
        private final Paint selectedFill=new Paint();
        DraftEditor(){super(MainActivity.this);}
        @Override protected void onDraw(Canvas canvas) {
            // TextView hides its selection when focus moves to a button.
            // The selected range still determines what Copy and Export use.
            // Draw behind the glyphs without changing the editable or its spans.
            Layout layout=getLayout();
            if (!returning && !isFocused() && !isPressed() && hasSelection() && layout!=null) {
                int a=getSelectionStart(), b=getSelectionEnd();
                if (Math.min(a,b)>=0 && Math.max(a,b)<=layout.getText().length()) {
                    int save=canvas.save();
                    int left=getCompoundPaddingLeft(),top=getExtendedPaddingTop();
                    canvas.clipRect(getScrollX()+left,getScrollY()+top,
                        getScrollX()+getWidth()-getCompoundPaddingRight(),
                        getScrollY()+getHeight()-getExtendedPaddingBottom());
                    canvas.translate(left,top);
                    layout.getSelectionPath(Math.min(a,b),Math.max(a,b),selectedRange);
                    selectedFill.setColor(appearance.selection);
                    canvas.drawPath(selectedRange,selectedFill);
                    canvas.restoreToCount(save);
                }
            }
            super.onDraw(canvas);
        }
        @Override protected void onSelectionChanged(int start,int end) {
            super.onSelectionChanged(start,end);
            if (!isFocused()) invalidate();
            if (editor==this && !returning && exportButton!=null && tools.getVisibility()==View.VISIBLE)
                labelSharing(start,end);
        }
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
    private void labelSharing(int start,int end) {
        // Never put selected text into a button label or a tooltip.
        boolean part=start>=0 && end>=0 && start!=end;
        String copyName=part?"Копировать выделение":"Копировать";
        String exportName=part?"Экспорт выделенного текста":"Экспорт текста";
        // Keep the full spoken name and a visible scope even in a short pane.
        int room=copy.getWidth()-copy.getCompoundPaddingLeft()-copy.getCompoundPaddingRight();
        String caption=part && copy.getPaint().measureText(copyName)+d(4)<=room ? copyName : "Копировать";
        if (!TextUtils.equals(copy.getText(),caption)) copy.setText(caption);
        if (copyScope!=null) copyScope.setVisibility(part && !caption.equals(copyName)
            && copy.getVisibility()==View.VISIBLE ? View.VISIBLE : View.GONE);
        if (!TextUtils.equals(copy.getContentDescription(),copyName)) copy.setContentDescription(copyName);
        if (!TextUtils.equals(exportButton.getContentDescription(),exportName))
            exportButton.setContentDescription(exportName);
    }
    private void cancelByUser(){
        if(returning){finish();return;}
        if (checkingDraft) {
            stopDraftCheck();
            hint("Проверка отменена. Черновик сохранён.");
            return;
        }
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
        } else toolbar(getApplicationInfo().loadLabel(getPackageManager()).toString(),false);
        android.content.res.Configuration config = getResources().getConfiguration();
        wide = !returning && DictationPresentation.split(config.screenWidthDp,config.screenHeightDp);
        landscape = wide && config.screenHeightDp < 490;
        narrow = (wide ? (config.screenWidthDp - 60) / 2 : config.screenWidthDp)
            / Math.max(1f,config.fontScale) < 343;
        compact = returning || config.screenHeightDp < (wide ? 570 : 740);
        bottomRail = !wide && !returning && DictationPresentation.bottomRail(config.screenHeightDp,config.fontScale);
        ScrollView scroll = (ScrollView) body.getParent();
        scroll.setFillViewport(!returning);
        LinearLayout draft = column();
        LinearLayout controls = wide ? column() : body;
        setupArea = column();
        hero = column();
        if (wide) {
            LinearLayout panes = row();
            // The editor grows independently. Centre gravity would shift the
            // opposite column under a held finger as soon as actions changed.
            panes.setGravity(Gravity.TOP | Gravity.START);
            panes.addView(draft, new LinearLayout.LayoutParams(0, WRAP, landscape ? 1f : 1.3f));
            spacer(panes, 16);
            grow(panes, controls, WRAP);
            add(body, panes, WRAP, landscape ? 0 : 16);
            // The right column starts level with the editor.
        } else {
            // Keep the editor in the same hierarchy for the entire input connection.
            if (!returning && !bottomRail) add(body, hero, WRAP, compact ? 4 : 16);
            LinearLayout.LayoutParams draftSize = lp(FULL, WRAP, compact ? 4 : 12);
            if(!returning) draftSize.weight = 1;
            body.addView(draft, draftSize);
        }
        if (wide || returning) add(controls, hero, WRAP, landscape || returning ? 0 : 48);
        add(controls, setupArea, WRAP, 0);
        if (bottomRail) add(body, hero, WRAP, 8);
        LinearLayout title = row();
        editorTitle = txt("Черновик", narrow ? 17 : 20, ink, true);
        if(!returning){
            editorTitle.setFocusable(true);
            // TextView.setSingleLine resets the minimum measured in lines.
            // Keep the hit area on the View even if the font is small.
            editorTitle.setMinimumHeight(d(48));
            editorTitle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            editorTitle.setOnClickListener(v->recordingOptions());
            editorTitle.setContentDescription("Варианты начала записи");
            editorTitle.setBackground(ripple(this,Color.TRANSPARENT,14));
        }
        editorTitle.setSingleLine(true);
        editorTitle.setEllipsize(TextUtils.TruncateAt.END);
        grow(title, editorTitle, WRAP);
        if (!returning) {
            keyboardShortcut = flowButton("Клавиатура", Color.TRANSPARENT, accentColor, () -> {
                if (enabled()) { editor.requestFocus(); picker(); }
                else SettingsActivity.samsung(this);
            });
            keyboardShortcut.setMinHeight(d(48));
        }
        add(draft, title, WRAP, 0);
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
        // With edge-to-edge insets the full-height content may be taller
        // than the viewport. Focusing it scrolls the first line under the
        // status bar. Use the small, non-editable header instead. A ScrollView
        // can pass focus on to the editor when a long page regains the window.
        View initialFocus=Build.VERSION.SDK_INT>=35 && !returning ? body.getChildAt(0) : body;
        initialFocus.setFocusableInTouchMode(true);
        initialFocus.requestFocus();
        editor = new DraftEditor();
        secureDraft(false);
        editor.setTextSize(compact ? 19 : 22);
        editor.setTextColor(ink);
        editor.setHintTextColor(sub);
        editor.setText(prior);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.setLineSpacing(d(5), 1f);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setBackground(shape(panelColor, 12, this));
        editor.setPadding(d(16), d(14), d(16), d(14));
        editor.setHint("Здесь появится текст");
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
                boolean forgotRetry = !working() && retryEngine != null && !applying;
                if (forgotRetry) {
                    retryEngine.cancel();
                    retryEngine=null;
                    compare.setVisibility(View.GONE);
                }
                if (s.length()==0 && !working()) {
                    forgetPasses();
                    if (!returning && !applying) phase="idle";
                    if(returning && requestNeedsReview && !applying) {
                        requestNeedsReview=false;
                        phase="idle";
                        draw();
                    }
                }
                if (tools != null && !working()) {
                    boolean changed = (tools.getVisibility() == View.VISIBLE) != (s.length() > 0);
                    tools.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                    if ((changed || forgotRetry) && !returning && !applying) refresh();
                }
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
        if (!wide && !returning) {
            field.weight = 1;
            // A compact 96 dp field shows only one complete line at 200%.
            // Give the scrollable editor three lines with the actual typeface
            // and line spacing, including extra space above and below glyphs.
            if (config.fontScale>1.3f) {
                Paint.FontMetricsInt fm=editor.getPaint().getFontMetricsInt();
                int textHeight=3*editor.getLineHeight()+fm.ascent-fm.top+fm.bottom-fm.descent;
                field.height=Math.max(field.height,textHeight+editor.getPaddingTop()+editor.getPaddingBottom());
            }
        }
        draft.addView(editor, field);
        // A keyboard user can leave a selection behind while navigating to
        // Settings. Restore the range independently of the editor's focus.
        if (!returning && b != null && b.containsKey("draftStart")) {
            int start = b.getInt("draftStart",-1), end = b.getInt("draftEnd",-1);
            if (start >= 0 && end >= 0 && start <= editor.length() && end <= editor.length()) {
                boolean refocus=b.getBoolean("draftFocused",true);
                if (refocus) {
                    editor.setShowSoftInputOnFocus(false);
                    editor.requestFocus();
                }
                editor.setSelection(start,end);
                if (refocus) editor.setShowSoftInputOnFocus(true);
            }
        }
        tools = row();
        copy = flowButton(returning ? request.actionTitle() : "Копировать", accentColor, onAccent(this), () -> {
            String text = editor.getText().toString();
            if (returning) {
                if (!working() && foreground) request.confirm(text, requestNeedsReview);
            } else {
                if(!canShare()){hint("Копирование запрещено для этой записи");return;}
                if (!FinalText.copy(this, selected())) { hint("Не удалось скопировать текст"); return; }
                hint("Скопировано");
                if (keyboardVisible && Build.VERSION.SDK_INT < 33)
                    Toast.makeText(this, "Текст скопирован", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout sideActions=tools;
        if (returning) {
            copy.setFilterTouchesWhenObscured(true);
            grow(tools,copy,WRAP);
        } else {
            // At 200% the word itself can exceed the gap between the two
            // 48 dp actions. Use the same pane weights as the editor above.
            int room=body.getLayoutParams().width-body.getPaddingLeft()-body.getPaddingRight();
            if (wide) room=Math.round((room-d(16))*(landscape ? .5f : 1.3f/2.3f));
            boolean stacked=copy.getPaint().measureText("Копировать")+copy.getCompoundPaddingLeft()
                +copy.getCompoundPaddingRight()+d(2*(48+8)+4)>room;
            if(stacked) {
                tools.setOrientation(LinearLayout.VERTICAL);
                add(tools,copy,WRAP,0);
                sideActions=row();
            }
            copy.addOnLayoutChangeListener((v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
                if (right-left!=oldRight-oldLeft) labelSharing(editor.getSelectionStart(),editor.getSelectionEnd());
            });
            exportButton=glyph("export", "Экспорт текста", ink, surfaceAlt(this), () -> {
                if(canShare()) Policy.export(this,getPackageName(),selected());
                else hint("Экспорт запрещён для этой записи");
            });
            LinearLayout.LayoutParams exportSize=new LinearLayout.LayoutParams(d(48),d(48));
            exportSize.setMarginEnd(d(8));
            sideActions.addView(exportButton,exportSize);
            sharingNotice=txt("Копирование и экспорт отключены",14,sub,false);
            sharingNotice.setMinHeight(d(48));
            sharingNotice.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            sharingNotice.setVisibility(View.GONE);
            if(stacked) {
                add(tools,sharingNotice,WRAP,0);
                grow(sideActions,new View(this),1);
                add(tools,sideActions,WRAP,4);
            } else {
                grow(tools,sharingNotice,WRAP);
                grow(tools,copy,WRAP);
            }
        }
        spacer(sideActions, 8);
        sideActions.addView(glyph("close", "Очистить текст", ink, surfaceAlt(this), () ->
            new AlertDialog.Builder(this).setTitle("Очистить текст?")
                .setNegativeButton("Отмена", null).setPositiveButton("Очистить", (a, i) -> {
                    forgetPasses(); editor.setText(""); previousText=prior="";privateSession=false;secureDraft(false);phase = "idle"; draw();
                }).show()), d(48), d(48));
        if (!returning) {
            // A scroll that just reveals Copy must also reveal its scope.
            // Hide both together during capture and for an empty draft.
            LinearLayout actions=tools;
            tools=column();
            copyScope=txt("Только выделение",14,sub,false);
            copyScope.setGravity(Gravity.CENTER);
            copyScope.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            copyScope.setVisibility(View.GONE);
            copyScope.setPadding(0,0,0,d(4));
            add(tools,copyScope,WRAP,0);
            add(tools,actions,WRAP,0);
        }
        add(draft, tools, WRAP, 10);
        compare = flowButton("Сравнить распознавание", surfaceAlt(this), accentColor, this::reviewAction);
        compare.setContentDescription("Сравнить распознавание");
        compare.setVisibility(View.GONE);
        if (!returning) add(draft,compare,WRAP,2);
        status = new DictationHeading();
        status.setTextSize(compact || narrow ? 18 : 24);
        status.setTextColor(ink);
        status.setTypeface(status.getTypeface(),Typeface.BOLD);
        status.setGravity(Gravity.CENTER);
        status.setIncludeFontPadding(false);
        status.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        status.setLineSpacing(d(2),1f);
        if (Build.VERSION.SDK_INT >= 28) status.setAccessibilityHeading(true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(hero, status, WRAP, 0);
        clock = txt("", 14, sub, true);
        clock.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        clock.setFontFeatureSettings("tnum");
        clock.setSingleLine(true);
        title.addView(clock);
        spacer(title, 8);
        language = txt("", 14, accentColor, true);
        language.setGravity(Gravity.CENTER);
        language.setBackground(new android.graphics.drawable.InsetDrawable(
            ripple(this, surfaceAlt(this), 18), 0,d(6),0,d(6)));
        int languageInset=d(narrow && config.fontScale>1.3f ? 8 : 12);
        language.setPadding(languageInset,0,languageInset,0);
        language.setSingleLine();
        language.setEllipsize(TextUtils.TruncateAt.END);
        language.setMaxWidth(d(narrow ? 116 : Math.min(185,config.screenWidthDp*.40f)));
        language.setOnClickListener(v -> {
            if (canCorrect()) chooseCorrection();
            else if (!working()) {
                if (requestedLanguage()) {
                    Toast.makeText(this, "Язык запроса · " + Prefs.title(lang), Toast.LENGTH_LONG).show();
                } else pickDictationLanguage();
            }
        });
        language.setMinWidth(d(48));
        language.setMinHeight(d(48));
        language.setFocusable(true);
        title.addView(language, WRAP, WRAP);
        FrameLayout voiceArea = new FrameLayout(this);
        voice = new VoiceControlView(this);
        if (returning) voice.setFilterTouchesWhenObscured(true);
        voice.setContentDescription("Начать диктовку");
        voice.setFocusable(true);
        voice.setOnClickListener(v -> toggle());
        micKey = bindMic(voice);
        FrameLayout.LayoutParams center = new FrameLayout.LayoutParams(FULL, FULL, Gravity.CENTER);
        center.setMargins(d(48), 0, d(48), 0);
        voiceArea.addView(voice, center);
        progressRail=new SpeechProgressView(this,accentColor);
        FrameLayout.LayoutParams progressSlot=new FrameLayout.LayoutParams(FULL,d(4),Gravity.BOTTOM);
        progressSlot.setMargins(d(48),0,d(48),0);
        voiceArea.addView(progressRail,progressSlot);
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
        hint = txt("", 14, sub, false);
        hint.setGravity(Gravity.CENTER);
        hint.setMinHeight(d(landscape ? 24 : 40));
        // The variable-length prompt is above the key on tall screens, so its
        // line count cannot shift the thumb target away from the bottom edge.
        if (bottomRail) hero.addView(hint,1,lp(FULL,WRAP,0));
        else add(hero, hint, WRAP, 0);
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
            if (landscape && !shown && Build.VERSION.SDK_INT>=35) {
                // screenHeightDp now includes the system bars. Budget the
                // title and 48 dp actions in the actual inset-free viewport,
                // including before the first word makes those actions appear.
                int viewport=scroll.getHeight()-scroll.getPaddingTop()-scroll.getPaddingBottom();
                int height=Math.max(d(76),Math.min(d(editorHeight),viewport-d(194)));
                if(viewport>0 && field.height!=height) {
                    field.height=height;
                    editor.requestLayout();
                }
            }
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
        if (!returning && b!=null) {
            // Only restore the hint. A grant is always checked with the OS
            // and cannot start a main-screen recording without another tap.
            requestedMic=b.getBoolean("micHint",false);
            if(requestedMic && b.getBoolean("keyboardHint",false)) askMic=true;
        }
        draw();
        if (QuickStartActivity.firstLaunch(this,b)) open(new Intent(this,QuickStartActivity.class));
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
        scroll.post(() -> scroll.scrollTo(0, bottomRail ? body.getHeight() : 0));
    }
    @Override void microphone() {
        if (!returning) requestedMic = true;
        super.microphone();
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
        checkingDraft = requestedMic = askMic = false;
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
        clearDictationMarks(editor.getText());
        if (!prior.isEmpty()) insertionMark = new android.text.style.BackgroundColorSpan((accentColor&0xffffff)|0x45000000);
        if(!prior.isEmpty() && priorStart==priorEnd) {
            // Leave the actual string untouched, including when a user types before the first partial.
            int marker=priorStart<prior.length()?priorStart:priorStart-1;
            editor.getText().setSpan(insertionMark, ReviewCaret.floor(prior,marker),
                ReviewCaret.afterEdit(prior,marker+1),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if(priorEnd>priorStart) {
            editor.getText().setSpan(insertionMark,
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
        if (!"listening".equals(phase)) beforeSilence=null;
        if (refining) progressRail.beginPass();
        else if (!progressRail.counting() || !"listening".equals(phase)) progressRail.reset();
        boolean loading = phase.equals("loading");
        if (!busy) { displayClock.clear(); clock.setTextColor(sub); clock.setText(""); holding = false; voice.level(0); }
        if (busy) {
            DictationPresentation ui = DictationPresentation.active(phase,holding);
            present(ui);
            if (returning && paused) hint.setText("Микрофон выключен");
        } else if (returning) {
            status.setText(requestNeedsReview ? "Проверьте текст" : "Диктовка");
            voice.state(phase, false);
            voice.setContentDescription("Начать диктовку");
            hint.setText(requestNeedsReview ? "Не удалось проверить всю запись. Проверьте текст перед отправкой."
                : phase.equals("done") ? "Готово. Текст можно отредактировать" : request.note(permission()));
        }
        if (!refining) voice.progress(-1);
        voice.setEnabled(holding || (!refining));
        hero.setVisibility(!busy && keyboardVisible ? View.GONE : View.VISIBLE);
        language.setEnabled(!busy || canCorrect());
        if (narrow) language.setVisibility(busy && !paused ? View.GONE : View.VISIBLE);
        if (narrow) clock.setVisibility(paused ? View.GONE : View.VISIBLE);
        boolean focusedPause = pause.isFocused() || resume.isFocused();
        boolean focusedSide = focusedPause || cancel.isFocused();
        cancel.setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        pause.setVisibility(busy && !loading && !refining && !paused ? View.VISIBLE : View.INVISIBLE);
        resume.setVisibility(busy && !loading && !refining && paused ? View.VISIBLE : View.INVISIBLE);
        if (focusedSide && !busy) voice.requestFocus();
        else if (focusedPause) {
            if (refining || loading) cancel.requestFocus();
            else (paused ? resume : pause).requestFocus();
        }
        boolean editable=!busy || editableNow();
        editor.setFocusableInTouchMode(editable);
        editor.setFocusable(editable);
        editor.setCursorVisible(editable);
        editor.setHint(busy && "listening".equals(phase) ? "Здесь появятся слова…" : "Здесь появится текст");
        refresh();
    }
    /** Reserve the tallest status in this window. No transcript or microphone
     * value participates in layout, and no work is repeated for level updates. */
    private final class DictationHeading extends TextView {
        private int lastWidth;
        DictationHeading() { super(MainActivity.this); }
        @Override protected void onMeasure(int widthSpec,int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec) - getCompoundPaddingLeft() - getCompoundPaddingRight();
            if (width > 0 && width != lastWidth && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
                lastWidth = width;
                int height = d(36);
                for (String sample : DictationPresentation.headings()) {
                    StaticLayout layout = StaticLayout.Builder.obtain(sample,0,sample.length(),getPaint(),width)
                        .setBreakStrategy(getBreakStrategy()).setIncludePad(false)
                        .setLineSpacing(getLineSpacingExtra(),getLineSpacingMultiplier()).build();
                    height = Math.max(height,layout.getHeight());
                }
                setMinHeight(height);
            }
            super.onMeasure(widthSpec,heightSpec);
        }
    }

    private void present(DictationPresentation ui) {
        if (!TextUtils.equals(status.getText(),ui.heading)) status.setText(ui.heading);
        voice.secondary(ui.secondary);
        voice.state(ui.glyph, holding);
        voice.setContentDescription(ui.action);
        hint.setText(ui.hint);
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
        editorTitle.setEnabled(!working() && !returning);
        editorTitle.setFocusable(!working() && !returning);
        if (!returning) editorTitle.setContentDescription(working() ? null : "Варианты начала записи");
        editorTitle.setText(working() ? (narrow ? "Текст" : "Черновик") :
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
    private void tintAction(TextView button,boolean primary) {
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
            primary ? accentColor : surfaceAlt(this)));
        button.setTextColor(primary ? onAccent(this) : accentColor);
    }
    private void setup() {
        DictationPresentation.Access access = micAccess();
        boolean mic = access == DictationPresentation.Access.READY;
        boolean text = editor.length() != 0;
        boolean keyboardGranted = mic && askMic;
        boolean retry = retryEngine != null;
        boolean share=text && canShare();
        sharingNotice.setVisibility(text && !share ? View.VISIBLE : View.GONE);
        exportButton.setVisibility(share ? View.VISIBLE : View.GONE);
        copy.setVisibility(share ? View.VISIBLE : View.GONE);
        if (share) labelSharing(editor.getSelectionStart(),editor.getSelectionEnd());
        else copyScope.setVisibility(View.GONE);
        tintAction(copy,share && !retry);
        tintAction(compare,retry);
        present(DictationPresentation.idle(access, askMic, text, phase.equals("unverified"),
            retry,share));
        if (keyboardGranted) hint.setText("Доступ открыт. Вернитесь к клавиатуре и нажмите на микрофон.");
        else if (mic && requestedMic && !text) hint.setText("Доступ есть. Нажмите на микрофон ещё раз.");
        if (keyboardVisible) return;
        if (askMic || text) return;
        if (enabled() && (!compact || Prefs.option(this,"guideSeen",false)))
            add(setupArea,keyboardShortcut,WRAP,4);
        if (mic && !Prefs.option(this,"guideSeen",false)) {
            TextView info = txt("Закончите запись, проверьте текст и нажмите «Копировать». Подключать клавиатуру не нужно.",14,sub,false);
            info.setGravity(Gravity.CENTER);
            add(setupArea,info,WRAP,12);
            add(setupArea,flowButton("Понятно",Color.TRANSPARENT,accentColor,()->{
                Prefs.get(this).edit().putBoolean("guideSeen",true).apply();
                refresh();
            }),WRAP,0);
        } else if (mic && !InputGuide.blocker(this).isEmpty()) {
            add(setupArea,flowButton("Проверить готовность",Color.TRANSPARENT,accentColor,
                () -> open(new Intent(this,InputGuide.class))),WRAP,4);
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
            if (checkingDraft) stopDraftCheck();
            else if(!returning && !lastLive.isEmpty()) {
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
        if (!returning && requestedMic) {
            out.putBoolean("micHint",true);
            out.putBoolean("keyboardHint",askMic);
        }
        if (!returning && editor != null && !privateDraft && !previousPrivate)
        {
            out.putString("draft", working() ? prior : editor.getText().toString());
            out.putBoolean("unverified", phase.equals("unverified"));
            if (!working() && (editor.hasFocus() || editor.hasSelection())) {
                out.putBoolean("draftFocused",editor.hasFocus());
                out.putInt("draftStart",editor.getSelectionStart());
                out.putInt("draftEnd",editor.getSelectionEnd());
            }
        }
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
    // A replay never streams into the editor. Leave its existing Editable,
    // selection and privacy flags untouched if the user stops that replay.
    private void stopDraftCheck() {
        if (!checkingDraft || !working()) return;
        engine.cancel();
        engine=null;
        checkingDraft=false;
        phase="unverified";
        draw();
    }
    private void reviewAction(){
        if(working() && "paused".equals(phase)){engine.requestSegment();return;}
        if(retryEngine==null){showComparison();return;}
        Engine next=retryEngine.retry(this);
        if(next==null)return;
        retryEngine=null;checkingDraft=true;engine=next;phase="refining";draw();next.start();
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
        boolean before=progressRail.counting();
        boolean quiet=progressRail.quiet(Prefs.silence(this),value);
        if (before==quiet) return;
        if (quiet) {
            beforeSilence=hint.getText();
            hint.setText(SpeechProgressView.QUIET_HINT);
        } else {
            if (SpeechProgressView.QUIET_HINT.contentEquals(hint.getText())) hint.setText(beforeSilence);
            beforeSilence=null;
        }
    }
    @Override public void state(String value) {
        timing.phase(value);
        phase = checkingDraft && "loading".equals(value) ? "refining" : value;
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
        if (working() && "refining".equals(phase)) {
            String label=Engine.progressLabel(decoded,total);
            if (!label.contentEquals(hint.getText())) hint.setText(label);
            float value=total>0 ? Math.min(1f,(float)decoded/total) : -1f;
            voice.progress(value);
            progressRail.progress(value);
        }
    }
    @Override
    public void level(float normalized, long elapsedMs) {
        audioTime=elapsedMs;
        timing.audio(elapsedMs);
        if(!permission()||!allowed()){discard();hint("Доступ к записи отозван");return;}
        voice.level(normalized);
        if (!displayClock.advance(elapsedMs)) return;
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
    private void clearDictationMarks(Editable current) {
        current.removeSpan(pendingWord);
        if (insertionMark!=null) {
            current.removeSpan(insertionMark);
            insertionMark=null;
        }
    }

    private void showText(String words, int stable) {
        if (words == null || words.isEmpty()) {
            if(editedValue!=null)return;
            clearDictationMarks(editor.getText());
            if (!TextUtils.equals(editor.getText(),prior)) editor.setText(prior);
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
        Editable current = editor.getText();
        int oldCursor=editor.getSelectionEnd(), oldAnchor=editor.getSelectionStart();
        int prefix=0, oldEnd=current.length(), newEnd=full.length();
        while (prefix<oldEnd && prefix<newEnd && current.charAt(prefix)==full.charAt(prefix)) prefix++;
        while (oldEnd>prefix && newEnd>prefix && current.charAt(oldEnd-1)==full.charAt(newEnd-1)) {
            oldEnd--; newEnd--;
        }
        // A stability-only callback must not notify text watchers or disturb the selection.
        boolean changed=oldEnd!=prefix || newEnd!=prefix;
        int tail=stable>=placed.length() ? insertionEnd :
            start+ReviewCaret.floor(placed,Math.max(0,stable));
        if (!changed && insertionMark==null && (tail==insertionEnd
                ? current.getSpanStart(pendingWord)<0
                : current.getSpanStart(pendingWord)==tail && current.getSpanEnd(pendingWord)==insertionEnd)) return;
        applying=true;
        try {
            clearDictationMarks(current);
            if (changed) {
                // A shared high surrogate is not a safe edit boundary.
                if (prefix>0 && Character.isHighSurrogate(full.charAt(prefix-1))) prefix--;
                if (newEnd<full.length() && Character.isLowSurrogate(full.charAt(newEnd))) {
                    oldEnd++; newEnd++;
                }
                current.replace(prefix,oldEnd,full,prefix,newEnd);
            }
            if (tail<insertionEnd && insertionEnd<=current.length())
                current.setSpan(pendingWord,tail,insertionEnd,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } finally {
            applying=false;
        }
        if (!changed) return;
        if (editedValue!=null && editor.hasFocus() && oldCursor>=0 && oldAnchor>=0) {
            editor.setSelection(Math.min(oldAnchor,current.length()),Math.min(oldCursor,current.length()));
            return;
        }
        int cursor=Math.min(insertionEnd,current.length());
        editor.setSelection(cursor);
        long revision=editorRevision;
        editor.post(() -> {
            if (editorRevision==revision && editor.getSelectionEnd()==cursor && !editor.hasSelection())
                editor.bringPointIntoView(cursor);
        });
    }
    @Override
    public void text(String next, int stable) {
        if (!returning && !next.isEmpty()) { lastLive = next; timing.text(next); }
        showText(next, stable);
    }
    @Override
    public void result(String text) {
        checkingDraft=false;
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
    public void missingOpening(String text) {
        showUnverified(text, true);
    }
    @Override
    public void unverified(String text) {
        showUnverified(text, false);
    }
    private void showUnverified(String text, boolean openingLost) {
        checkingDraft=false;
        if (returning) requestNeedsReview=true;
        showText(text, Integer.MAX_VALUE);
        engine = null;
        phase = "unverified";
        draw();
        if (openingLost) hint("Не удалось проверить начало записи. Сверьте текст перед вставкой.");
        else if (retryEngine != null) hint("Проверку можно повторить до первой правки.");
        else hint("Не удалось проверить всю запись. Проверьте текст перед отправкой.");
    }
    @Override
    public void error(int code, String message) {
        if (checkingDraft) {
            stopDraftCheck();
            hint(message);
            return;
        }
        if(!returning && working() && !lastLive.isEmpty()){
            engine.cancel();engine=null;phase="unverified";
            if(!privateSession)Policy.interrupted(this,lastLive);
            draw();
        }else discard();
        if (!returning) {
            status.setText(phase.equals("unverified") ? "Проверьте текст" : DictationPresentation.FAILURE);
            voice.state("error",false);
        }
        hint.setText(message);
        hint.announceForAccessibility(message);
    }

}
