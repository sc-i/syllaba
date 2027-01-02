package ru.stormcage.syllaba;

import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.PowerManager;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.widget.Toast;
import android.view.View;
import android.view.inputmethod.*;

public final class VoiceIme extends InputMethodService implements Engine.Listener {
    private DictationPanel panel;
    private Policy profile;
    private String recovery="", recovering="", priorApp="", selectedPhrase="";
    private int selectedAt=-1;
    private boolean contextual, personal, manuallyEdited, privateSession, allowShare, fromQueue;
    private boolean hideReturn;
    private boolean choosingVersion;
    private long elapsedAudio;
    private String reviewLanguage="";
    private Engine retryEngine;
    private FinalText.Versions versions;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener policyWatch=(store,key)->{
        if (ScreenPolicy.KEY.equals(key)) ScreenPolicy.apply(this.panel, this.panelVisible, this.phase);
        if(this.owner!=null && profile!=null && !permittedProfile()){
            clear(true);
            blocked=denied(getCurrentInputEditorInfo());
            reset();
        } else if(this.owner==null && getCurrentInputStarted() && panel!=null) {
            blocked=denied(getCurrentInputEditorInfo());
            if(this.blocked || (this.committed!=null && !allowsFieldHistory(getCurrentInputEditorInfo())))reset();
        }
    };
    private static boolean noMic(String options){
        if(options==null)return false;
        for(String opt:options.split("[,;]")) {
            String name=opt.trim();
            if("nm".equalsIgnoreCase(name) || "NO_MICROPHONE".equalsIgnoreCase(name)
                || name.endsWith(".noMicrophone") || name.endsWith(".NO_MICROPHONE"))return true;
        }
        return false;
    }
    private boolean denied(EditorInfo e) {
        if(sensitive(e)|| !Policy.forApp(this,e.packageName).capture)return true;
        int kind=e.inputType & InputType.TYPE_MASK_CLASS;
        int variant=e.inputType & InputType.TYPE_MASK_VARIATION;
        if(kind!=InputType.TYPE_CLASS_TEXT)return Prefs.option(this,"textOnly",false)
            || (kind!=InputType.TYPE_CLASS_NUMBER && kind!=InputType.TYPE_CLASS_PHONE && kind!=InputType.TYPE_CLASS_DATETIME);
        return (variant==InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variant==InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
            && Prefs.option(this,"blockEmail",false);
    }
    private boolean permittedProfile(){
        if(profile==null)return false;
        Policy now=Policy.forApp(this,reviewPackage);
        return now.capture && (recovering.isEmpty() || Policy.canRestore(this,priorApp,reviewPackage)
            && (!fromQueue || Policy.permitsPending(this,recovering))) && (!personal||now.personal) && (!allowShare||now.share)
            && (profile.copyOnly||!now.copyOnly) && (review||!now.review)
            && TextUtils.equals(profile.language,now.language);
    }
    private boolean shareAllowed(){
        return profile!=null && allowShare && Policy.forApp(this,reviewPackage).share
            && (recovering.isEmpty() || Policy.forApp(getApplicationContext(),priorApp).share && permittedProfile());
    }
    private final CaptureLanguage captureLanguage=new CaptureLanguage();
    private Engine engine;
    private SessionTiming timing=new SessionTiming(true);
    private InputConnection owner;
    private String phase = "idle", draft = "", composition = "", detected = "";
    private boolean blocked, live, review, interrupted;
    private DraftDisplay display=DraftDisplay.PANEL;
    private int stable;
    private CharSequence selection;
    private String anchor, following;
    private final ReviewEdits reviewEdits=new ReviewEdits();
    private final ReviewTyping reviewTyping=new ReviewTyping();
    private CommittedEdit committed;
    private String committedPackage, committedText;
    private boolean holding, unverified, missingOpening, retainedLive;
    private final ReviewCaret.Range reviewRange = new ReviewCaret.Range();
    private ReviewRetake retake;
    private PassDiff.Alternatives alternatives;
    private boolean preparedSelection;
    // Keep an explicit confirmation across restartInput for the same named
    // editor only. Never transfer an unfinished recording to another client.
    private String reviewPackage;
    private int reviewField, reviewType, reviewStart, reviewEnd;
    private android.os.IBinder reviewBinding;
    private DraftCheck.Result rejected;
    private Runnable pendingStart;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable pendingPanel;
    private Runnable pendingVerification;
    private enum AfterPreview { NONE, PREVIEW, ACCEPT }
    private AfterPreview afterPreview = AfterPreview.NONE;
    private boolean waitingForPanel;
    private boolean inputViewSeen, panelVisible;
    private long firstViewAt = -1;
    private boolean earlyHide;
    private static void gateStatus(String reason) {
        // Diagnostic contains only the outcome, never audio, text, or app identifiers.
        android.util.Log.d("SyllabaGate", reason);
    }

    private ImeSelection switches() {
        return (ImeSelection) getApplication();
    }

    @Override public void onCreate() {
        super.onCreate();
        Prefs.get(this).registerOnSharedPreferenceChangeListener(policyWatch);
        switches().refresh();
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }
    @Override
    public boolean onEvaluateInputViewShown() {
        // This is a dictation surface, not a second typing keyboard. Do not
        // change SHOW_IME_WITH_HARD_KEYBOARD, which affects every other IME.
        return super.onEvaluateInputViewShown() || physicalKeyboard();
    }
    private boolean physicalKeyboard() {
        android.content.res.Configuration c = getResources().getConfiguration();
        return c.keyboard == android.content.res.Configuration.KEYBOARD_QWERTY
            && c.hardKeyboardHidden != android.content.res.Configuration.HARDKEYBOARDHIDDEN_YES;
    }
    @Override public boolean onShowInputRequested(int flags, boolean configChange) {
        if (super.onShowInputRequested(flags, configChange)) return true;
        return physicalKeyboard() && !configChange && getCurrentInputStarted()
            && autoField(getCurrentInputEditorInfo()) && interactive() && (waitingForPanel || switches().ready());
    }
    @Override
    public View onCreateInputView() {
        cancelPending();
        // The OEM can spend several seconds inflating and drawing the panel
        // before onStartInputView. Admit only an editor already selected in
        // time. A rebind cancels the pending panel and consumes its ticket.
        if ((pendingPanel != null || waitingForPanel) && getCurrentInputStarted()
            && getCurrentInputConnection() != null && autoEligible(getCurrentInputEditorInfo()))
            switches().preparingView();
        android.content.Context themed = Design.panelContext(this);
        gateStatus("panel night=" + Design.dark(themed) + " darkBackground="
            + (android.graphics.Color.luminance(Design.background(themed)) < .35));
        panel = new DictationPanel(themed, this::action);
        panel.reviewSelection((source,displayed,anchor,caret)->{
            if(panel!=source || !panelVisible || !"review".equals(phase) || pendingVerification!=null
                    || !draft.equals(displayed) || !same()) return false;
            clearAccent();
            reviewRange.restore(anchor,caret);
            showReviewRange();
            return true;
        });
        panel.hardware(physicalKeyboard());
        // Limit navigation bar styling to the IME window. System contrast
        // enforcement and the editor's own window remain under system control.
        android.view.Window w = getWindow().getWindow();
        if (w != null) {
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setNavigationBarColor(Design.background(themed));
            View decor = w.getDecorView();
            int flags = decor.getSystemUiVisibility();
            int light = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(Design.dark(themed) ? flags & ~light : flags | light);
        }
        render();
        return panel;
    }
    private boolean permitted() {
        return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED;
    }
    static boolean sensitive(EditorInfo editor) {
        if (editor == null || editor.inputType == InputType.TYPE_NULL || noMic(editor.privateImeOptions))
            return true;
        int kind = editor.inputType & InputType.TYPE_MASK_CLASS;
        int variant = editor.inputType & InputType.TYPE_MASK_VARIATION;
        return (kind == InputType.TYPE_CLASS_NUMBER && variant == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
            || (kind == InputType.TYPE_CLASS_TEXT
                && (variant == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variant == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variant == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD));
    }
    @Override
    public void onStartInput(EditorInfo editor, boolean restarting) {
        cancelPanel(true);
        if (retake != null) endRetake();
        if (restarting && canRestoreReview(editor)) {
            super.onStartInput(editor, true);
            owner = getCurrentInputConnection();
            if (panel != null) panel.closeChoices();
            render();
            return;
        }
        preserve();
        clear(false);
        super.onStartInput(editor, restarting);
        if (!restarting && !isShowInputRequested()) {
            inputViewSeen = earlyHide = false;
            firstViewAt = -1;
        }
        blocked = denied(editor);
        reset();
        // One UI + WebView can send a real editor after hiding the IME for
        // HIDE_SAME_WINDOW_FOCUSED_WITHOUT_EDITOR, without ever requesting its window.
        if (restarting || inputViewSeen || !autoField(editor)
            || !interactive()) return;
        final InputConnection connection = getCurrentInputConnection();
        if (connection == null) return;
        pendingPanel = () -> {
            pendingPanel = null;
            // After a cancelled show One UI can leave isInputViewShown() true
            // even though mInputViewStarted and mShowInputRequested are false.
            if ((inputViewSeen && !earlyHide) || isShowInputRequested() || owner != null
                || !getCurrentInputStarted() || !switches().ready()) return;
            if (connection != getCurrentInputConnection() || editor != getCurrentInputEditorInfo()
                || !autoField(editor) || !interactive() || !onEvaluateInputViewShown()) {
                switches().discard();
                return;
            }
            if (!switches().requestPanel()) return;
            waitingForPanel = true;
            gateStatus(earlyHide ? "recover transient hide" : "request missing panel");
            if (Build.VERSION.SDK_INT >= 28) requestShowSelf(0);
            else getSystemService(InputMethodManager.class).showSoftInputFromInputMethod(
                getWindow().getWindow().getAttributes().token,0);
        };
        main.postDelayed(pendingPanel, AutoStartGate.PANEL_CHECK_MS);
    }

    private void cancelPanel(boolean discard) {
        if (pendingPanel == null && !waitingForPanel) return;
        if (pendingPanel != null) main.removeCallbacks(pendingPanel);
        pendingPanel = null;
        waitingForPanel = false;
        if (discard) switches().discard();
    }
    @Override
    public void onStartInputView(EditorInfo editor, boolean restarting) {
        if (waitingForPanel) cancelPanel(false);
        if (!inputViewSeen) firstViewAt = android.os.SystemClock.elapsedRealtime();
        earlyHide = false;
        super.onStartInputView(editor, restarting);
        panelVisible = true;
        ScreenPolicy.apply(panel, true, phase);
        if (panel != null) {
            panel.hardware(physicalKeyboard());
            panel.refreshMarks();
        }
        if (owner == null)
            reset();
        inputViewSeen = true;
        hideReturn=true;
        cancelPending();
        if (restarting || !autoEligible(editor) || panel == null || owner != null) {
            if (Prefs.option(this, "autoStart", false))
                gateStatus(restarting ? "rebind" : "ineligible");
            switches().discard();
            return;
        }
        // A cold IME may get the first frame before the input window is visible.
        // Do not spend the selection token until this exact editor is ready.
        final InputConnection connection = getCurrentInputConnection();
        final DictationPanel view = panel;
        switches().preparingView();
        final long until = android.os.SystemClock.elapsedRealtime() + 1100;
        pendingStart = new Runnable() {
            @Override public void run() {
                if (pendingStart != this)
                    return;
                if (view != panel || connection == null || connection != getCurrentInputConnection()
                    || owner != null || !"idle".equals(phase) || !autoEligible(getCurrentInputEditorInfo())) {
                    gateStatus("editor changed");
                    cancelPending();
                    return;
                }
                boolean ready = view.isAttachedToWindow() && view.isLaidOut() && view.getHeight() > 0 && view.isShown() && isInputViewShown()
                    && isShowInputRequested() && view.getWindowVisibility() == View.VISIBLE
                    && switches().ready();
                if (!ready && android.os.SystemClock.elapsedRealtime() < until) {
                    main.postDelayed(this, 32);
                    return;
                }
                pendingStart = null;
                cancelPanel(false);
                if (ready && switches().take(true)) {
                    gateStatus("start");
                    start(true);
                } else {
                    gateStatus(view.isShown() && isInputViewShown() ? "no fresh switch" : "view not ready");
                    switches().discard();
                }
            }
        };
        main.postDelayed(pendingStart, AutoStartGate.STABLE_VIEW_MS);
    }

    static boolean autoField(EditorInfo editor) {
        return !sensitive(editor) && (editor.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT
            && (editor.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0;
    }
    private boolean interactive() {
        return getSystemService(PowerManager.class).isInteractive()
            && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    private boolean autoEligible(EditorInfo editor) {
        return autoField(editor) && !denied(editor) && permitted() && Prefs.option(this, "autoStart", false) && interactive();
    }
    private void cancelPending() {
        if (pendingStart != null) {
            switches().discard();
            main.removeCallbacks(pendingStart);
            pendingStart = null;
        }
    }
    private void endPanel(boolean finishing) {
        hideScreenRequest();
        long age = android.os.SystemClock.elapsedRealtime() - firstViewAt;
        // The OEM calls both onFinishInputView and onWindowHidden for the same
        // transition. Retain the original delayed check, never schedule another.
        boolean startup = pendingPanel != null && !finishing && owner == null && (earlyHide
            || (Build.MANUFACTURER.equalsIgnoreCase("samsung") && AutoStartGate.transientHide(
                age, finishing, engine != null, pendingStart != null)));
        if (startup) {
            if (!earlyHide) gateStatus("transient hide before microphone");
            earlyHide = true;
            if (pendingStart != null) {
                main.removeCallbacks(pendingStart);
                pendingStart = null;
            }
        } else {
            cancelPanel(true);
            if (inputViewSeen) switches().discard();
        }
        if(panel!=null)panel.closeChoices();
        preserve();
        clear(true);
    }
    private boolean canRestoreReview(EditorInfo e) {
        if (denied(e) || !permittedProfile() || blocked || !"review".equals(phase) || engine != null
            || !composition.isEmpty() || pendingVerification != null || rejected != null
            || reviewBinding == null || getCurrentInputBinding() == null
            || getCurrentInputBinding().getConnectionToken() != reviewBinding
            || reviewField <= 0 || e.fieldId != reviewField || e.inputType != reviewType
            || !TextUtils.equals(reviewPackage,e.packageName) || anchor == null || following == null
            || reviewStart < 0 || e.initialSelStart != reviewStart || e.initialSelEnd != reviewEnd
            || !interactive()) return false;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return false;
        CharSequence selected = ic.getSelectedText(0);
        return (TextUtils.isEmpty(selection) ? TextUtils.isEmpty(selected) : TextUtils.equals(selection,selected))
            && TextUtils.equals(anchor,ic.getTextBeforeCursor(DraftCheck.CONTEXT,0))
            && TextUtils.equals(following,ic.getTextAfterCursor(32,0));
    }
    // A held Enter must not be forwarded as a newline or send the field
    // while the stop key is still down. Pair every event by its down time.
    private int confirmKey = KeyEvent.KEYCODE_UNKNOWN;
    private Runnable confirmAfterRelease;
    private void cancelConfirmation() {
        confirmKey = KeyEvent.KEYCODE_UNKNOWN;
        if (confirmAfterRelease != null) main.removeCallbacks(confirmAfterRelease);
        confirmAfterRelease = null;
    }
    private final android.util.SparseLongArray intercepted = new android.util.SparseLongArray();
    // Releasing Ctrl before Backspace or Z must not turn a held shortcut into plain edits.
    private final android.util.SparseBooleanArray repeatReview = new android.util.SparseBooleanArray();
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event.getRepeatCount() > 0 && intercepted.get(keyCode,-1) == event.getDownTime()) {
            if(panel!=null && isInputViewShown() && panel.repeatNavigation(keyCode,event))return true;
            if (repeatReview.get(keyCode) && reviewTyping.accent()==0
                && "review".equals(phase) && panel != null && isInputViewShown() && same()
                && !event.isCtrlPressed() && !event.isMetaPressed() && !event.isAltPressed())
                editFromKeyboard(keyCode,event);
            return true;
        }
        if (event.getRepeatCount() == 0) {
            intercepted.delete(keyCode);
            repeatReview.delete(keyCode);
            if (confirmKey == keyCode) cancelConfirmation();
            if(reviewTyping.accent()!=0 && !KeyEvent.isModifierKey(keyCode)) {
                boolean dismiss=keyCode==KeyEvent.KEYCODE_DEL || keyCode==KeyEvent.KEYCODE_ESCAPE
                    || keyCode==KeyEvent.KEYCODE_ENTER || keyCode==KeyEvent.KEYCODE_NUMPAD_ENTER;
                if(dismiss || event.getUnicodeChar()==0 || event.isMetaPressed()
                        || (event.isCtrlPressed() || event.isAltPressed()) && !ReviewTyping.rightAlt(event))
                    clearAccent();
                if(dismiss && "review".equals(phase) && isInputViewShown()) {
                    intercepted.put(keyCode,event.getDownTime());
                    return true;
                }
            }
        }
        // A modal sheet can swallow the microphone shortcut. Never dispatch it twice.
        if (panel!=null && isInputViewShown() && panel.navigate(keyCode,event)) {
            intercepted.put(keyCode,event.getDownTime());
            return true;
        }
        if (panel!=null && isInputViewShown() && (
            (keyCode==KeyEvent.KEYCODE_LANGUAGE_SWITCH && owner==null && !blocked)
            || (!blocked && (owner==null||"listening".equals(phase)||"paused".equals(phase)) && PanelSettingsActivity.shortcut(this,event)))) {
            if(event.getRepeatCount()==0) {
                if(keyCode==KeyEvent.KEYCODE_LANGUAGE_SWITCH)action("language");
                else if(PanelSettingsActivity.shortcut(this,event))action(owner==null?"start":"stop");
            }
            intercepted.put(keyCode,event.getDownTime());
            return true;
        }
        boolean enter = keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (enter && event.isShiftPressed() && panel!=null && isInputViewShown() && owner==null && !blocked) {
            if(event.getRepeatCount()==0)action("newline");
            intercepted.put(keyCode,event.getDownTime());return true;
        }
        boolean escape = keyCode == KeyEvent.KEYCODE_ESCAPE;
        boolean hardware = isInputViewShown() && panel != null && physicalKeyboard();
        int alternate=hardware && "review".equals(phase) && owner!=null?ReviewTyping.alternate(event):0;
        if(alternate!=0 && same() && pendingVerification==null && typeReview(alternate)) {
            intercepted.put(keyCode,event.getDownTime());
            return true;
        }
        if (hardware && "review".equals(phase) && owner != null && reviewShortcut(keyCode,event)) {
            intercepted.put(keyCode,event.getDownTime());
            if (event.getRepeatCount() == 0) {
                String step=ReviewEdits.shortcut(keyCode,event);
                if(keyCode==KeyEvent.KEYCODE_L || (keyCode==KeyEvent.KEYCODE_DPAD_UP
                        || keyCode==KeyEvent.KEYCODE_DPAD_DOWN) && event.hasModifiers(KeyEvent.META_ALT_ON)) {
                    if(!panel.choosing()) editLine(keyCode==KeyEvent.KEYCODE_L
                            ? (event.isShiftPressed()?ReviewLine.SENTENCE:ReviewLine.SELECT)
                            : keyCode==KeyEvent.KEYCODE_DPAD_UP ? ReviewLine.UP : ReviewLine.DOWN);
                } else if((keyCode==KeyEvent.KEYCODE_K || keyCode==KeyEvent.KEYCODE_P)
                        && panelVisible && same() && pendingVerification==null) {
                    if(!panel.choosing()) action(keyCode==KeyEvent.KEYCODE_K?"reviewCase":"reviewPairs");
                } else if(keyCode==KeyEvent.KEYCODE_I) {
                    if(!panel.choosing()) showDraftStats();
                } else if(keyCode==KeyEvent.KEYCODE_R) {
                    if(!panel.choosing()) jumpRepeat(event.isShiftPressed());
                } else if(keyCode==KeyEvent.KEYCODE_D) {
                    if(!panel.choosing()) jumpMatch(event.isShiftPressed());
                } else if(keyCode==KeyEvent.KEYCODE_G && panelVisible && same() && pendingVerification==null) {
                    PassDiff.Change change=adjacentChange(event.isShiftPressed());
                    if(change==null) toast("Других различий для замены нет");
                    else selectChange(change);
                } else if(keyCode==KeyEvent.KEYCODE_A && event.hasModifiers(KeyEvent.META_CTRL_ON)
                        && same() && pendingVerification==null) {
                    reviewRange.restore(0,draft.length());
                    showReviewRange();
                } else if(ReviewCaret.documentShortcut(keyCode,event) && same() && pendingVerification==null) {
                    reviewRange.boundary(draft,keyCode==KeyEvent.KEYCODE_MOVE_END,true,event.isShiftPressed());
                    showReviewRange();
                } else if(ReviewCaret.wordShortcut(keyCode,event) && same() && pendingVerification==null)
                    editWord(keyCode,event.isShiftPressed());
                else if(!step.isEmpty() && same()) action(step);
                else toast("Сначала подтвердите или отмените диктовку");
            }
            return true;
        }
        if (hardware && !event.isCtrlPressed() && !event.isAltPressed() && !event.isMetaPressed()) {
            boolean handled = panel.handleChoiceKey(keyCode, event.getRepeatCount() != 0);
            if (!handled && "review".equals(phase) && same()) {
                handled = editFromKeyboard(keyCode,event);
                if (handled && event.getRepeatCount()==0) repeatReview.put(keyCode,true);
            }
            if (!handled && (enter || escape) && owner != null) {
                if (event.getRepeatCount() == 0) {
                    if (escape) action("cancel");
                    else if ("review".equals(phase) && !draft.isEmpty()) {
                        // Returning to Samsung Keyboard on ACTION_DOWN can leak Enter
                        // into the underlying edit field. Finish the pair first.
                        confirmKey = keyCode;
                    }
                    else if ("listening".equals(phase) || "paused".equals(phase)) action("stop");
                }
                handled = true;
            }
            if (handled) {
                intercepted.put(keyCode, event.getDownTime());
                return true;
            }
        }
        if (retake != null && hardware && (event.isPrintingKey() || enter || event.isCtrlPressed()
                || event.isMetaPressed() || keyCode == KeyEvent.KEYCODE_DEL
                || keyCode == KeyEvent.KEYCODE_FORWARD_DEL)) {
            // During a correction, typing must not edit the underlying field.
            intercepted.put(keyCode,event.getDownTime());
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (panel != null && panel.closeChoices()) return true;
            if (retake != null) {
                intercepted.put(keyCode,event.getDownTime());
                action("cancel");
                return true;
            }
            cancelPanel(true);
            cancelPending();
        }
        // The host owns physical editing shortcuts after insertion. Never
        // apply an IME undo on top of a change made by the host.
        if(committed!=null && !KeyEvent.isModifierKey(keyCode)
                && (event.isPrintingKey() || enter || event.isCtrlPressed() || event.isMetaPressed()
                    || keyCode==KeyEvent.KEYCODE_DEL || keyCode==KeyEvent.KEYCODE_FORWARD_DEL)) reset();
        return super.onKeyDown(keyCode,event);
    }
    // Do not let an editor shortcut remove the original selection or submit
    // the field while the user is still editing the replacement. No clipboard access.
    static boolean reviewShortcut(int code, KeyEvent event) {
        switch (code) {
        case KeyEvent.KEYCODE_I:
            return event.hasModifiers(KeyEvent.META_CTRL_ON);
        case KeyEvent.KEYCODE_K: case KeyEvent.KEYCODE_P:
            return event.hasModifiers(KeyEvent.META_CTRL_ON|KeyEvent.META_SHIFT_ON);
        case KeyEvent.KEYCODE_L: case KeyEvent.KEYCODE_G: case KeyEvent.KEYCODE_D: case KeyEvent.KEYCODE_R:
            return event.hasModifiers(KeyEvent.META_CTRL_ON)
                || event.hasModifiers(KeyEvent.META_CTRL_ON|KeyEvent.META_SHIFT_ON);
        case KeyEvent.KEYCODE_COPY: case KeyEvent.KEYCODE_CUT: case KeyEvent.KEYCODE_PASTE:
            return true;
        case KeyEvent.KEYCODE_A: case KeyEvent.KEYCODE_X: case KeyEvent.KEYCODE_C:
        case KeyEvent.KEYCODE_V: case KeyEvent.KEYCODE_Z: case KeyEvent.KEYCODE_Y:
        case KeyEvent.KEYCODE_INSERT:
            return event.isCtrlPressed() || event.isMetaPressed()
                || (code == KeyEvent.KEYCODE_INSERT && event.isShiftPressed());
        case KeyEvent.KEYCODE_TAB:
            return !event.isAltPressed() && !event.isMetaPressed();
        case KeyEvent.KEYCODE_DEL: case KeyEvent.KEYCODE_FORWARD_DEL:
        case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
        case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
        case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
        case KeyEvent.KEYCODE_PAGE_UP: case KeyEvent.KEYCODE_PAGE_DOWN:
        case KeyEvent.KEYCODE_MOVE_HOME: case KeyEvent.KEYCODE_MOVE_END:
            return event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed()
                || (code == KeyEvent.KEYCODE_FORWARD_DEL && event.isShiftPressed());
        default: return false;
        }
    }
    private void showReviewRange() {
        panel.reviewCursor(reviewRange.cursor,reviewRange.anchor);
        panel.offerVoiceReplacement(canRetake());
        ReviewLine line=reviewLine();
        int lines=line!=null && (line.start>0 || line.end<draft.length()) ? line.actions() : 0;
        ReviewSentence sentence=line==null ? null : line.sentence();
        if(sentence!=null && sentence.multiple) lines|=ReviewLine.SENTENCE;
        if(canFormatSelection()) {
            int start=reviewRange.start(-1),end=reviewRange.end(-1);
            ReviewMatch match=ReviewMatch.adjacent(draft,start,end,false);
            panel.reviewFormats(ReviewChoice.cases(draft,start,end).length>0,
                    ReviewChoice.pairs(draft,start,end).length>0,lines,match!=null,
                    match!=null && ReviewBatch.preview(draft,start,end,match,selectedAlternatives())!=null);
        } else panel.reviewFormats(false,false,lines,false);
        FinalText.Versions source=versions;
        if(!reviewRange.selected() || source==null || pendingVerification!=null || owner==null) {
            alternatives=null;
            panel.clearSuggestion();
            return;
        }
        DictationPanel host=panel;
        String previous=draft;
        int fixed=reviewRange.anchor, moving=reviewRange.cursor;
        int start=Math.min(fixed,moving), end=Math.max(fixed,moving);
        String[] parts=selectedAlternatives();
        host.suggest(parts,part->{
            if(!reviewCurrent(host,source,previous,fixed,moving)) return;
            clearAccent();
            replaceReview(start,end,part);
        });
    }

    private void jumpRepeat(boolean back) {
        if(panel==null || !panelVisible || owner==null || !same() || !interactive() || blocked
                || !"review".equals(phase) || pendingVerification!=null || engine!=null) return;
        int pos=reviewPosition();
        ReviewRepeat hit=ReviewRepeat.adjacent(draft,reviewRange.selected()?reviewRange.anchor:pos,pos,back);
        if(hit==null || ReviewCaret.afterEdit(draft,hit.start)!=hit.start
                || ReviewCaret.afterEdit(draft,hit.end)!=hit.end) {
            toast("Соседних повторов нет");
            return;
        }
        clearAccent();
        reviewRange.restore(hit.start,hit.end);
        showReviewRange();
        DictationPanel host=panel;
        FinalText.Versions source=versions;
        InputConnection target=owner;
        String previous=draft;
        host.suggestRemoval(hit.number,hit.total,hit.words,()->{
            if(owner!=target || blocked || !reviewCurrent(host,source,previous,hit.start,hit.end)) return;
            replaceReview(hit.start,hit.end,"");
        });
    }

    private void replaceMatches() {
        if(panel==null || !panelVisible || !same() || !interactive() || !canFormatSelection()) return;
        int fixed=reviewRange.anchor,moving=reviewRange.cursor;
        ReviewMatch hit=ReviewMatch.adjacent(draft,fixed,moving,false);
        ReviewBatch batch=ReviewBatch.preview(draft,fixed,moving,hit,selectedAlternatives());
        if(batch==null) return;
        DictationPanel host=panel;
        FinalText.Versions source=versions;
        InputConnection target=owner;
        String previous=draft;
        host.dialog(batch.title(),batch.labels(),i->{
            if(owner!=target || blocked || !interactive() || !reviewCurrent(host,source,previous,fixed,moving)) return;
            ReviewEdits.State state=batch.apply(i);
            if(state==null) return;
            if(ReviewCaret.afterEdit(state.text,state.anchor)!=state.anchor
                    || ReviewCaret.afterEdit(state.text,state.cursor)!=state.cursor) return;
            applyReviewState(state);
        });
    }

    private void jumpMatch(boolean back) {
        if(panel==null || !panelVisible || !same() || !interactive() || blocked
                || !"review".equals(phase) || pendingVerification!=null) return;
        if(!canFormatSelection()) { toast("Выделите слово или фразу"); return; }
        ReviewMatch hit=ReviewMatch.adjacent(draft,reviewRange.anchor,reviewRange.cursor,back);
        if(hit==null || ReviewCaret.afterEdit(draft,hit.anchor)!=hit.anchor
                || ReviewCaret.afterEdit(draft,hit.cursor)!=hit.cursor) {
            toast("Других точных совпадений нет");
            return;
        }
        clearAccent();
        reviewRange.restore(hit.anchor,hit.cursor);
        showReviewRange();
        panel.matchSelected(hit.number,hit.total);
    }

    private ReviewLine reviewLine() {
        if(!"review".equals(phase) || blocked || owner==null || pendingVerification!=null) return null;
        int pos=reviewPosition();
        return ReviewLine.at(draft, reviewRange.selected()?reviewRange.anchor:pos,pos);
    }

    private void editLine(int operation) {
        if(panel==null || !panelVisible || !same() || engine!=null || !interactive() || blocked
                || !"review".equals(phase) || pendingVerification!=null) return;
        ReviewLine line=reviewLine();
        if(line==null) { toast("Установите курсор внутри одной строки"); return; }
        clearAccent();
        if(operation==ReviewLine.SENTENCE) {
            ReviewSentence sentence=line.sentence();
            if(sentence==null) { toast("Поставьте курсор внутри предложения"); return; }
            reviewRange.restore(sentence.start,sentence.end);
            showReviewRange();
            return;
        }
        if(operation==ReviewLine.SELECT) {
            reviewRange.restore(line.start,line.end);
            showReviewRange();
            return;
        }
        ReviewEdits.State state=line.moved(operation==ReviewLine.DOWN);
        if(state==null) { toast("Строку нельзя переместить в эту сторону"); return; }
        applyReviewState(state);
    }

    private void applyReviewState(ReviewEdits.State state) {
        if(!draft.equals(state.text)) {
            if(retryEngine!=null) { retryEngine.cancel(); retryEngine=null; }
            reviewEdits.record(reviewState(),state.text);
            manuallyEdited=true;
            draft=state.text;
            stable=draft.length();
        }
        reviewRange.restore(state.anchor,state.cursor);
        render();
    }

    private boolean canFormatSelection() {
        if(!"review".equals(phase) || !reviewRange.selected() || owner==null
                || pendingVerification!=null || blocked) return false;
        int start=reviewRange.start(-1), end=reviewRange.end(-1);
        return start>=0 && end<=draft.length() && end-start<=1024
            && ReviewCaret.afterEdit(draft,start)==start && ReviewCaret.afterEdit(draft,end)==end;
    }

    private void chooseFormat(boolean pairs) {
        if(panel==null || !panelVisible || !same() || !"review".equals(phase)) return;
        if(!canFormatSelection()) { toast("Выделите текст в одной строке"); return; }
        int start=reviewRange.start(-1),end=reviewRange.end(-1);
        ReviewChoice[] choices=pairs ? ReviewChoice.pairs(draft,start,end) : ReviewChoice.transforms(draft,start,end);
        if(choices.length==0) { toast(pairs?"Выделите текст в одной строке":"Выделите текст с буквами"); return; }
        String[] labels=new String[choices.length];
        for(int i=0;i<choices.length;i++) labels[i]=choices[i].caption();
        int anchor=reviewRange.anchor, cursor=reviewRange.cursor;
        String previous=draft;
        DictationPanel host=panel;
        FinalText.Versions source=versions;
        InputConnection target=owner;
        host.dialog(pairs?"Кавычки и скобки":"Регистр и раскладка",labels,i->{
            if(owner!=target || blocked || !reviewCurrent(host,source,previous,anchor,cursor)) return;
            replaceReview(Math.min(anchor,cursor),Math.max(anchor,cursor),choices[i].text);
        });
    }

    private PassDiff.Alternatives reviewAlternatives() {
        if(alternatives==null)
            alternatives=new PassDiff.Alternatives(draft,versions.live,versions.checked,versions.commands,versions.rendered);
        return alternatives;
    }

    private String[] selectedAlternatives() {
        if(!reviewRange.selected() || versions==null) return new String[0];
        return reviewAlternatives().selected(reviewRange.start(-1),reviewRange.end(-1));
    }

    private PassDiff.Change adjacentChange(boolean backwards) {
        if(versions==null || pendingVerification!=null || owner==null) return null;
        return reviewAlternatives().adjacent(reviewRange.anchor,reviewRange.cursor,backwards,
            manuallyEdited?versions.rendered:null);
    }

    private void selectChange(PassDiff.Change change) {
        clearAccent();
        reviewRange.restore(change.start,change.end);
        showReviewRange();
        panel.differenceSelected(change.number,change.total);
    }

    private boolean reviewCurrent(DictationPanel host,FinalText.Versions source,String previous,int fixed,int moving) {
        return panel==host && panelVisible && owner!=null && same() && versions==source && "review".equals(phase)
            && previous.equals(draft) && pendingVerification==null
            && fixed==reviewRange.anchor && moving==reviewRange.cursor;
    }
    // Handle a single word per physical press, even for an auto-repeating Delete.
    private void editWord(int code,boolean extend) {
        int pos=reviewPosition();
        boolean forward=code==KeyEvent.KEYCODE_DPAD_RIGHT || code==KeyEvent.KEYCODE_FORWARD_DEL;
        int edge=ReviewCaret.word(draft,pos,forward);
        if(code==KeyEvent.KEYCODE_DEL || code==KeyEvent.KEYCODE_FORWARD_DEL) {
            replaceReview(Math.min(pos,edge),Math.max(pos,edge),"");
        } else {
            reviewRange.move(edge,extend);
            showReviewRange();
        }
    }
    // Review owns its own caret. A hardware key must edit that draft, not
    // the selected words in the client before the user has accepted it.
    private boolean editFromKeyboard(int code, KeyEvent event) {
        int pos = reviewPosition();
        switch (code) {
        case KeyEvent.KEYCODE_DPAD_LEFT:
        case KeyEvent.KEYCODE_DPAD_RIGHT:
            reviewRange.horizontal(draft,code==KeyEvent.KEYCODE_DPAD_LEFT?-1:1,event.isShiftPressed());
            showReviewRange();
            return true;
        case KeyEvent.KEYCODE_DPAD_UP:
        case KeyEvent.KEYCODE_DPAD_DOWN:
            reviewRange.vertical(draft,code==KeyEvent.KEYCODE_DPAD_DOWN,event.isShiftPressed());
            showReviewRange();
            return true;
        case KeyEvent.KEYCODE_PAGE_UP:
        case KeyEvent.KEYCODE_PAGE_DOWN:
            if(pendingVerification==null && panel!=null && panel.reviewPage(reviewRange,draft,
                    code==KeyEvent.KEYCODE_PAGE_DOWN,event.isShiftPressed())) showReviewRange();
            return true;
        case KeyEvent.KEYCODE_MOVE_HOME:
        case KeyEvent.KEYCODE_MOVE_END:
            reviewRange.boundary(draft,code==KeyEvent.KEYCODE_MOVE_END,false,event.isShiftPressed());
            showReviewRange();
            return true;
        case KeyEvent.KEYCODE_DEL:
            replaceReview(cursorIndex(draft,pos,pos,-1), pos, "");
            return true;
        case KeyEvent.KEYCODE_FORWARD_DEL:
            replaceReview(pos, cursorIndex(draft,pos,pos,1), "");
            return true;
        case KeyEvent.KEYCODE_ENTER:
        case KeyEvent.KEYCODE_NUMPAD_ENTER:
            if (!event.isShiftPressed()) return false;
            if (event.getRepeatCount() == 0) replaceReview(pos, pos, "\n");
            return true;
        default:
            if (event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed()) return false;
            return typeReview(event.getUnicodeChar());
        }
    }
    private void clearAccent() {
        if(reviewTyping.accent()==0)return;
        reviewTyping.clear();
        if(panel!=null)panel.reviewAccent(0);
    }
    private boolean typeReview(int cp) {
        String text=reviewTyping.key(cp);
        if(text==null)return false;
        if(!text.isEmpty())replaceReview(reviewPosition(),reviewPosition(),text);
        panel.reviewAccent(reviewTyping.accent());
        return true;
    }
    @Override public boolean onKeyMultiple(int code,int count,KeyEvent event) {
        if(code!=KeyEvent.KEYCODE_UNKNOWN || !"review".equals(phase) || owner==null
                || panel==null || !isInputViewShown() || !physicalKeyboard())
            return super.onKeyMultiple(code,count,event);
        if(!panel.choosing() && pendingVerification==null && same()
                && !event.isCtrlPressed() && !event.isMetaPressed() && !event.isAltPressed()) {
            String text=reviewTyping.packet(event.getCharacters());
            if(text!=null)replaceReview(reviewPosition(),reviewPosition(),text);
        }
        return true;
    }
    private boolean canRetake() {
        return "review".equals(phase) && reviewRange.selected() && owner != null
            && engine == null && pendingVerification == null && !choosingVersion;
    }

    private void beginRetake() {
        if (!canRetake() || panel == null || !panelVisible || !isInputViewShown() || panel.choosing()
                || !interactive() || !same() || denied(getCurrentInputEditorInfo())) return;
        if (!permitted()) { toast("Для замены нужен доступ к микрофону"); return; }
        String language = captureLanguage.display(profile.language);
        String problem = InputGuide.blocker(this,language);
        if (!problem.isEmpty()) { toast(problem); return; }
        ReviewRetake take = new ReviewRetake(draft,reviewRange,this,this::updateRetake);
        if (!take.matches(draft,reviewRange)) return;
        cancelConfirmation();
        retake = take;
        engine = new Engine(this,language,Prefs.silence(this),null,take,personal);
        engine.app(reviewPackage);
        phase = "loading";
        render();
        if (retake == take) engine.start();
    }

    // The original draft, selection, comparison, retry and undo stack stay
    // intact until a checked result arrives for this exact input session.
    private void endRetake() {
        retake.cancel();
        retake = null;
        if (engine != null) engine.cancel();
        engine = null;
        phase = "review";
    }

    private void updateRetake(ReviewRetake take) {
        if (take != retake) return;
        if (!same() || !interactive() || !panelVisible || denied(getCurrentInputEditorInfo())) {
            clear(false);
            reset();
            return;
        }
        if (take.failure == null && take.checked == null && permitted()) { render(); return; }
        endRetake();
        String insert = permitted() && take.matches(draft,reviewRange) ? take.replacement(this,personal) : null;
        if (insert == null || draft.substring(take.start,take.end).equals(insert)) {
            render();
            toast(take.failure != null ? take.failure : insert == null
                ? "Замена не распознана. Текст сохранён" : "Распознано то же самое");
            return;
        }
        replaceReview(take.start,take.end,insert);
    }

    private void replaceReview(int start, int end, String insert) {
        start=reviewRange.start(start);
        end=reviewRange.end(end);
        if (start < 0 || end < start || end > draft.length() || (start == end && insert.isEmpty())) return;
        if(" ".equals(insert) && start==end && FinalText.doubleSpace(this,draft,start)){start--;insert=". ";}
        if(retryEngine!=null){retryEngine.cancel();retryEngine=null;}
        String changed=draft.substring(0,start) + insert + draft.substring(end);
        reviewEdits.record(reviewState(),changed);
        manuallyEdited=true;
        draft=changed;
        reviewRange.reset(ReviewCaret.afterEdit(draft,start + insert.length()));
        stable = draft.length();
        render();
    }
    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (intercepted.get(keyCode,-1) == event.getDownTime()) {
            intercepted.delete(keyCode);
            repeatReview.delete(keyCode);
            if (confirmKey == keyCode && keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                cancelConfirmation();
                if (!event.isCanceled() && same() && "review".equals(phase)) {
                    InputConnection target = owner;
                    confirmAfterRelease = () -> {
                        confirmAfterRelease = null;
                        if (isInputViewShown() && same() && target == owner && "review".equals(phase)
                            && !draft.isEmpty()) action("accept");
                    };
                    // Let IInputMethodSession acknowledge the key before a switch.
                    main.post(confirmAfterRelease);
                }
            }
            return true;
        }
        return super.onKeyUp(keyCode,event);
    }
    @Override
    public void onFinishInputView(boolean finishing) {
        endPanel(finishing);
        super.onFinishInputView(finishing);
    }
    @Override
    public void onFinishInput() {
        hideScreenRequest();
        cancelPanel(true);
        preserve();
        clear(true);
        super.onFinishInput();
    }
    @Override
    public void onWindowHidden() {
        boolean back=hideReturn && interactive() && Prefs.option(this,"returnHidden",false);
        hideReturn=false;
        endPanel(false);
        SessionTiming.returned();
        super.onWindowHidden();
        if(back && switches().refresh())previous();
    }
    @Override
    public void onDestroy() {
        hideScreenRequest();
        cancelPanel(true);
        switches().discard();
        switches().refresh();
        clear(true);
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(policyWatch);
        super.onDestroy();
    }

    private void forgetEdits() {
        clearAccent();
        repeatReview.clear();
        reviewEdits.clear();
        if(committed!=null) committed.revoke();
        committed=null;
        committedPackage=committedText=null;
    }

    private ReviewEdits.State reviewState() {
        return new ReviewEdits.State(draft,reviewRange.anchor,reviewPosition(),manuallyEdited);
    }

    private boolean allowsFieldHistory(EditorInfo info) {
        if(info==null || denied(info) || !autoField(info) || EditorAction.url(info)
                || Policy.oncePending(this) || Prefs.option(this,"back",false)) return false;
        Policy current=Policy.forApp(this,info.packageName);
        return current.personal && !current.copyOnly;
    }

    private void stepEdit(boolean redo) {
        if(engine!=null || !interactive() || blocked || !panelVisible) return;
        if(owner!=null) {
            if(!"review".equals(phase) || !same() || pendingVerification!=null) return;
            ReviewEdits.State state=reviewEdits.step(redo,reviewState());
            if(state==null) { toast(redo?"Нет правок для повтора":"Нет правок для отмены"); return; }
            draft=state.text;
            reviewRange.restore(state.anchor,state.cursor);
            manuallyEdited=state.manual;
            stable=draft.length();
            render();
            return;
        }
        CommittedEdit edit=committed;
        if(edit!=null && !edit.current()) {
            reset();
            toast("Время отмены вставки истекло");
            return;
        }
        if(edit==null || !(redo?edit.canRedo():edit.canUndo())) return;
        EditorInfo info=getCurrentInputEditorInfo();
        if(!allowsFieldHistory(info)
                || !TextUtils.equals(info.packageName,committedPackage)
                || reviewField!=info.fieldId || reviewType!=info.inputType) { reset(); return; }
        InputConnection target=getCurrentInputConnection();
        boolean ok=redo?edit.redo(target):edit.undo(target);
        // restartInput / an editor change may have completed synchronously.
        if(edit!=committed) return;
        if(!ok || target!=getCurrentInputConnection()) {
            reset();
            toast("Не удалось подтвердить правку. Проверьте текст в поле.");
            return;
        }
        phase=redo?"done":"idle";
        draft=redo?committedText:"";
        stable=draft.length();
        render();
    }

    private void reset() {
        if (panel != null) panel.closeChoices();
        forgetEdits();
        draft = blocked ? DictationPanel.PROTECTED_HINT : "";
        phase = blocked ? "blocked" : permitted() ? "idle" : "permission";
        stable = 0;
        render();
    }
    private void preserve() {
        if(owner==null || profile==null || !personal || !permittedProfile() || draft.trim().isEmpty()
            || !recovering.isEmpty())return;
        recovery=draft;
        priorApp=reviewPackage;
        if(engine!=null || interrupted || unverified)Policy.interrupted(this,draft);
        else Policy.remember(this,draft,true);
    }
    private void hideScreenRequest() {
        clearAccent();
        panelVisible = false;
        ScreenPolicy.apply(panel, false, phase);
    }
    private void showLanguage() {
        EditorInfo info=getCurrentInputEditorInfo();
        String base=profile!=null ? profile.language : info==null || blocked
            ? ModelRoute.language(this,ModelRoute.KEYBOARD) : Policy.forApp(this,info.packageName).language;
        panel.imeLanguage(captureLanguage.display(base),detected,captureLanguage.temporary());
    }
    private void render() {
        // Moving the in-panel caret skips render. A new draft or pass always invalidates its ranges.
        alternatives=null;
        if(committed!=null && !committed.current()) forgetEdits();
        ScreenPolicy.apply(panel, panelVisible, phase);
        if (panel == null)
            return;
        panel.correction(engine);
        showLanguage();
        boolean hidden=display.hidden(phase);
        panel.deferredPreview(hidden);
        panel.stable(hidden ? 0 : retake == null ? stable : retake.stable);
        String detail = "";
        if (!TextUtils.isEmpty(selection) && ("listening".equals(phase) || "review".equals(phase)
            || "paused".equals(phase) || "refining".equals(phase))) {
            detail = SelectionGuard.label(selection,privateSession || hidden);
        }
        if (interrupted) detail = "Запись прервана · проверьте текст";
        if (unverified) detail = missingOpening ? "Начало не проверено · сверьте текст"
            : "Повторная проверка не удалась";
        if (retainedLive && versions != null && !manuallyEdited && "review".equals(phase))
            detail = "Пропали слова · «Сравнить текст»";
        if (rejected != null)
            detail = rejected == DraftCheck.Result.SHORTENED ? "Поле заполнено"
                : rejected == DraftCheck.Result.REJECTED ? "Поле не приняло текст" : "Поле изменилось";
        panel.editor(getCurrentInputEditorInfo());
        panel.voiceReplacement(retake != null);
        if (retake != null) detail = "Замена выделения";
        panel.reviewActions(retake == null && ("paused".equals(phase)||retryEngine!=null),retake == null && versions!=null);
        panel.recoveryActions(owner==null && !blocked && (!recovery.isEmpty()||!Policy.pending(this).isEmpty()),
            profile!=null?privateSession:Policy.oncePending(this),shareAllowed());
        panel.render(phase, display.text(phase,retake == null ? draft : retake.partial), detail);
        if ("review".equals(phase)) {
            showReviewRange();
            if(reviewTyping.accent()!=0)panel.reviewAccent(reviewTyping.accent());
        }
        boolean local="review".equals(phase) && owner!=null;
        panel.editHistory(local?reviewEdits.canUndo():owner==null && committed!=null && committed.canUndo(),
            local?reviewEdits.canRedo():owner==null && committed!=null && committed.canRedo(),local);
    }
    private boolean same(){return originalField() && permittedProfile();}
    private boolean originalField(){
        return owner != null && owner == getCurrentInputConnection() && !blocked
            && !sensitive(getCurrentInputEditorInfo())
            && TextUtils.equals(getCurrentInputEditorInfo().packageName,reviewPackage)
            && getCurrentInputEditorInfo().fieldId==reviewField && getCurrentInputEditorInfo().inputType==reviewType;
    }
    private void clear(boolean discard) {
        if (retake != null) endRetake();
        clearAccent();
        cancelConfirmation();
        cancelPending();
        if (pendingVerification != null) {
            main.removeCallbacks(pendingVerification);
            pendingVerification = null;
        }
        afterPreview = AfterPreview.NONE;
        if (engine != null)
            engine.cancel();
        engine = null;
        if (discard && originalField() && !composition.isEmpty() && contextual && interactive()) {
            InputConnection target=owner;
            Policy ending=profile;
            String preview=composition;
            // Disarm before crossing the process boundary, even if the editor
            // re-enters clear() synchronously from one of the reads.
            composition="";
            SelectionGuard.withdraw(target,preview,anchor,following,
                ()->target==owner && profile==ending && originalField() && interactive());
            if(target!=owner || profile!=ending) return;
        }
        if(retryEngine!=null)retryEngine.cancel();
        captureLanguage.clear();
        retryEngine=null;versions=null;profile=null;recovering="";elapsedAudio=0;choosingVersion=false;
        owner = null;
        reviewBinding = null;
        reviewPackage = null;
        selection = null;
        // A later selection belongs to the user, even at the same offsets.
        selectedAt=-1; selectedPhrase="";
        composition = draft = detected = reviewLanguage = "";
        forgetEdits();
        anchor = following = null;
        holding = false;
        rejected = null;
        interrupted = unverified = false;
        reviewRange.reset(-1);
        preparedSelection = false;
        stable = 0;
        phase = "idle";
        if (panel != null)
            render();
    }
    private void start(boolean automatic) {
        start(automatic, false);
    }
    private void start(boolean automatic, boolean held) {
        InputConnection ic = getCurrentInputConnection();
        if (owner != null || ic == null || blocked || !interactive() || denied(getCurrentInputEditorInfo()))
            return;
        if (!permitted()) {
            if (!automatic)
                action("permission");
            return;
        }
        String problem=InputGuide.blocker(this,captureLanguage.display(Policy.forApp(this,getCurrentInputEditorInfo().packageName).language));
        if(!problem.isEmpty()){phase="error";draft=problem;render();return;}
        owner = ic;
        holding = held;
        interrupted = unverified = false;
        reviewRange.reset(-1);
        preparedSelection = false;
        draft = composition = detected = reviewLanguage = "";
        forgetEdits();
        stable = 0;
        EditorInfo current=getCurrentInputEditorInfo();
        profile=Policy.begin(this,current.packageName);
        captureLanguage.begin();
        if(!profile.capture){clear(false);reset();return;}
        contextual=!EditorAction.url(current);
        privateSession=!profile.personal || !autoField(current);
        personal=!privateSession;
        allowShare=profile.share && !privateSession;
        Policy starting=profile;
        if(contextual)collapseOwn(ic);
        if(owner!=ic || profile!=starting)return;
        SelectionGuard.Snapshot field=contextual ? SelectionGuard.read(ic,
            ()->owner==ic && profile==starting && current==getCurrentInputEditorInfo()
                && ic==getCurrentInputConnection()) : new SelectionGuard.Snapshot(null,null,null);
        if(owner!=ic || profile!=starting)return;
        if(field==null){clear(false);reset();toast("Не удалось проверить поле");return;}
        selection=field.selection;
        review = Prefs.option(this, "review", false);
        review |= profile.review || !contextual || !autoField(current);
        manuallyEdited=false;
        reviewPackage = current.packageName;
        reviewField = current.fieldId;
        reviewStart = current.initialSelStart;
        reviewEnd = current.initialSelEnd;
        reviewType = current.inputType;
        reviewBinding = getCurrentInputBinding() == null ? null : getCurrentInputBinding().getConnectionToken();
        following=field.after;
        anchor=field.before;
        rejected = null;
        display=Prefs.draftDisplay(this);
        live = display.composes() && !review && !profile.copyOnly && !FinalText.onlyCommands(this) && TextUtils.isEmpty(selection)
            && (getCurrentInputEditorInfo().inputType & InputType.TYPE_MASK_CLASS)
                == InputType.TYPE_CLASS_TEXT;
        phase = "loading";
        render();
        if(owner!=ic || profile!=starting)return;
        if(!same() || !interactive() || !permitted()){clear(false);reset();return;}
        timing=new SessionTiming(true);
        timing.start();
        engine = new Engine(this, captureLanguage.display(profile.language), held ? 0 : Prefs.silence(this), null, this, personal);
        engine.app(reviewPackage);
        engine.start(automatic);
    }
    private boolean insertionPoint(InputConnection target) {
        if(!contextual) return target==owner && same();
        Policy session=profile;
        DraftCheck.Result check=SelectionGuard.insertionPoint(target,composition,anchor,following,
            ()->target==owner && session==profile && target==getCurrentInputConnection());
        if(target!=owner || session!=profile || !same()) return false;
        if(check==DraftCheck.Result.MATCH) return true;
        panelOnly(check);
        return false;
    }
    private DraftCheck.Result readBack(String expected, String previous) {
        InputConnection target=owner;
        if (!same() || !TextUtils.isEmpty(target.getSelectedText(0)) || target!=owner)
            return DraftCheck.Result.CHANGED;
        CharSequence actual = target.getTextBeforeCursor(DraftCheck.readLength(anchor, expected), 0);
        if(target!=owner || !same()) return DraftCheck.Result.CHANGED;
        return previous == null ? DraftCheck.compare(anchor, expected, actual)
            : DraftCheck.compareLive(anchor, previous, expected, actual);
    }
    private void panelOnly(DraftCheck.Result why) {
        InputConnection target=owner;
        if (same()) target.finishComposingText();
        if(target!=owner || !same()) return;
        // Keep listening, but do not touch an editor whose content we cannot verify.
        live = false;
        composition = "";
        rejected = why;
        if (engine == null)
            phase = "copy";
        render();
    }
    private void preview() {
        if (!same() || !live || "review".equals(phase))
            return;
        if (pendingVerification != null) {
            // Keep just the latest draft in the panel. Never restart the timer.
            if (afterPreview != AfterPreview.ACCEPT) afterPreview = AfterPreview.PREVIEW;
            return;
        }
        String words=display.fieldText(draft,stable,offset->ReviewCaret.floor(draft,offset));
        String next = TextEdges.preview(anchor,following,words,
            Prefs.option(this,"literal",false),Prefs.option(this,"joinSpaces",true));
        if (next.equals(composition))
            return;
        InputConnection target=owner;
        if(!insertionPoint(target)) return;
        String previous = composition;
        boolean ok = target.setComposingText(next, 1);
        if (target != owner || !same()) return;
        if (!ok) {
            panelOnly(DraftCheck.Result.REJECTED);
            return;
        }
        composition = next;
        verifyWrite(target, next, previous, false);
    }
    private void accept() {
        cancelConfirmation();
        if (!same() || !interactive() || draft.isEmpty()) {
            clear(true);
            reset();
            return;
        }
        if(!recovering.isEmpty() && (!Policy.canRestore(this,priorApp,reviewPackage)
            || fromQueue&&!Policy.permitsPending(this,recovering))){
            clear(false);reset();toast("Условия восстановления изменились");return;
        }
        if (rejected != null) {
            panelOnly(rejected);
            return;
        }
        if (pendingVerification != null) {
            if (live) {
                afterPreview = AfterPreview.ACCEPT;
                showVerification();
            }
            return;
        }
        InputConnection target=owner;
        boolean selected = !TextUtils.isEmpty(selection);
        if (selected) {
            if (!SelectionGuard.matches(target,selection,anchor,following,()->target==owner && same())) {
                if(target==owner && same()) panelOnly(DraftCheck.Result.CHANGED);
                return;
            }
        } else if(!insertionPoint(target)) return;
        if(target!=owner || !same() || !interactive()) return;
        String inserted = preparedSelection?draft:formatSelection(draft);
        if (inserted.isEmpty()) {
            panelOnly(DraftCheck.Result.CHANGED);
            return;
        }
        // A restart while committing must never withdraw the text being accepted.
        composition = "";
        live = false;
        timing.inserting();
        boolean ok = target.commitText(inserted, 1);
        if (target != owner || !same()) return;
        target.finishComposingText();
        if (target != owner || !same()) return;
        if (ok && anchor != null) {
            verifyWrite(target, inserted, null, selected);
        } else {
            completeCommit(inserted, selected, ok);
        }
    }
    private void showVerification() {
        phase = "refining";
        render();
        if (panel != null) panel.progress("Проверяю вставку…");
    }
    // A non-null previous composition (including "") identifies a live write.
    private void verifyWrite(InputConnection target, String inserted, String previous, boolean selected) {
        boolean composing = previous != null;
        pendingVerification = new Runnable() {
            private int attempt;
            @Override public void run() {
                if (pendingVerification != this) return;
                if (target != owner || !same() || !getCurrentInputStarted()
                    || !interactive() || !isInputViewShown()) {
                    clear(false);
                    return;
                }
                DraftCheck.Result result = readBack(inserted, previous);
                if (pendingVerification != this || target != owner) return;
                int delay = composing ? DraftCheck.liveRetryAfter(result, attempt++)
                    : DraftCheck.retryAfter(result, attempt++);
                if (delay > 0) {
                    if (!composing && attempt == 1) {
                        gateStatus("waiting for editor");
                        showVerification();
                    }
                    // Retry reads only. Never replay a write.
                    main.postDelayed(this, delay);
                    return;
                }
                pendingVerification = null;
                AfterPreview next = afterPreview;
                afterPreview = AfterPreview.NONE;
                if (result != DraftCheck.Result.MATCH) {
                    // A clipped prefix can also be the cursor inside the draft.
                    // Never withdraw text on the strength of a partial read.
                    gateStatus(composing ? "unverified preview" : "unverified commit");
                    panelOnly(result == DraftCheck.Result.STALE ? DraftCheck.Result.CHANGED : result);
                    return;
                }
                if (composing) {
                    if (attempt > 1) gateStatus("delayed preview verified");
                    // Each path rechecks the editor before issuing its own write.
                    if (next == AfterPreview.ACCEPT) accept();
                    else if (next == AfterPreview.PREVIEW) preview();
                    return;
                }
                gateStatus(attempt == 1 ? "commit verified" : "delayed commit verified");
                completeCommit(inserted, selected, true);
            }
        };
        pendingVerification.run();
    }
    private void completeCommit(String inserted, boolean selected, boolean ok) {
        if (!ok) {
            panelOnly(DraftCheck.Result.REJECTED);
            return;
        }
        forgetEdits();
        if(contextual && personal && !privateSession && allowsFieldHistory(getCurrentInputEditorInfo())) {
            InputConnection target=owner;
            CommittedEdit edit=CommittedEdit.capture(target,inserted,selected?selection.toString():"",anchor,following);
            if(target!=owner || !same()) return;
            committed=edit;
            if(committed!=null) {
                committedText=inserted;
                committedPackage=reviewPackage;
            }
        }
        InputConnection target=owner;
        rememberSelection(target,inserted);
        if(target!=owner || !same()) return;
        if(personal && !privateSession)Policy.remember(this,inserted,false);
        if(!recovering.isEmpty())consumeRecovery();
        if(retryEngine!=null)retryEngine.cancel();
        captureLanguage.clear();
        retryEngine=null;versions=null;profile=null;
        anchor = following = null;
        owner = null;
        reviewBinding = null;
        reviewPackage = null;
        selection = null;
        composition = "";
        timing.inserted();
        draft = inserted;
        interrupted = unverified = false;
        phase = "done";
        render();
        if (Prefs.option(this, "back", false))
            previous();
    }
    private void picker() {
        hideReturn=false;
        getSystemService(InputMethodManager.class).showInputMethodPicker();
    }
    private boolean returnTo(android.content.ComponentName target) {
        if (target == null) return false;
        try {
            for (InputMethodInfo ime : ImeSelection.returnKeyboards(this)) {
                if (ime.getComponent().equals(target)) {
                    switchInputMethod(ime.getId());
                    return true;
                }
            }
        } catch (RuntimeException ignored) {}
        return false;
    }
    private void previous() {
        hideReturn=false;
        timing.returning();
        String choice = ImeSelection.returnChoice(this);
        if (!choice.isEmpty() && returnTo(android.content.ComponentName.unflattenFromString(choice))) {
            gateStatus("return to chosen keyboard");
            return;
        }
        boolean switched = false;
        try {
            if (Build.VERSION.SDK_INT >= 28)
                switched = switchToPreviousInputMethod();
            else
                switched = getSystemService(InputMethodManager.class)
                               .switchToLastInputMethod(getWindow().getWindow().getAttributes().token);
        } catch (RuntimeException ignored) {
        }
        if (switched) return;
        // API 35 can list the just-selected IME as its own predecessor.
        // Fall back only to a keyboard we actually saw being replaced and
        // which is still enabled. Never pick an arbitrary installed service.
        if (switches().refresh() && returnTo(switches().previousInMemory())) {
            gateStatus("return to observed keyboard");
            return;
        }
        gateStatus("keyboard chooser fallback");
        picker();
    }
    private void passOptions() {
        Engine source=engine;
        DictationPanel host=panel;
        InputConnection target=owner;
        if(source==null || host==null || !panelVisible || !same() || !"paused".equals(phase)) return;
        FinalPass base=source.pausedOptions();
        if(base==null) return;
        host.dialog("Только для этой записи",base.labels(),row->{
            if(panel!=host || !panelVisible || owner!=target || engine!=source || !same() || !interactive()
                    || !"paused".equals(phase) || source.pausedOptions()!=base) return;
            if(row==0) {
                source.requestSegment();
                return;
            }
            FinalPass next=base.select(row);
            if(source.changeOptions(base,next)) {
                render();
                toast("Проверка записи · "+next.summary());
            } else toast("Дождитесь завершения проверки");
        });
    }

    private void confirmExit(String key) {
        DictationPanel host=panel;
        Engine source=engine;
        InputConnection target=owner;
        Policy session=profile;
        String before=phase;
        boolean capture="listening".equals(before) || "paused".equals(before);
        if(capture && source!=null) source.pause(true);
        holding=false;
        host.dialog(capture?"Что сделать с записью?":"Отбросить черновик?",ReviewExit.options(before),row->{
            if(host!=panel || !panelVisible || target!=owner || source!=engine || session!=profile
                    || !interactive() || !same()) return;
            switch(ReviewExit.choose(before,phase,row)) {
                case CHECK:
                    if(source!=null) action("stop");
                    return;
                case DISCARD:
                    clear(true);
                    if(owner!=null || panel!=host || !panelVisible || target!=getCurrentInputConnection()) return;
                    reset();
                    if(!"cancel".equals(key) && !"holdCancel".equals(key)) action(key);
                    return;
                default: return;
            }
        });
    }

    private void action(String key) {
        clearAccent();
        cancelPanel(true);
        cancelPending();
        if ("choosing".equals(key)) return;
        if ("retake".equals(key)) { beginRetake(); return; }
        if (retake != null) {
            if ("cancel".equals(key)) {
                endRetake();
                if (same() && interactive()) render();
                else { clear(false); reset(); }
                return;
            }
            if (!"pause".equals(key) && !"resume".equals(key) && !"stop".equals(key)
                    && !key.startsWith("refine:")) return;
        }
        if ("undo".equals(key) || "redo".equals(key)) {
            stepEdit("redo".equals(key));
            return;
        }
        if (key.startsWith("refine:")) {
            if (same() && "paused".equals(phase) && engine != null
                && engine.chooseRefinementLanguage(key.substring(7))) render();
            return;
        }
        if (key.startsWith("choose:") || key.startsWith("once:")) {
            if (owner == null && !blocked) {
                boolean once=key.startsWith("once:");
                String mode = key.substring(once?5:7);
                Languages.Pack pack = ModelRoute.resolve(this,ModelRoute.KEYBOARD,mode);
                if (pack != null) {
                    if (once) {
                        if (!captureLanguage.select(mode)) return;
                    } else {
                        if (!ModelRoute.bind(this,ModelRoute.keyboardTarget(this),pack,mode)) return;
                        captureLanguage.clear();
                    }
                    detected = "";
                    render();
                }
            }
            return;
        }
        if (key.startsWith("wordAt:")) {
            if ("review".equals(phase) && same() && pendingVerification==null) {
                reviewRange.selectWord(draft,Integer.parseInt(key.substring(7)));
                showReviewRange();
            }
            return;
        }
        if (key.startsWith("caret:")) {
            if ("review".equals(phase) && same()) {
                reviewRange.reset(Math.max(0, Math.min(draft.length(),Integer.parseInt(key.substring(6)))));
                showReviewRange();
            }
            return;
        }
        if (key.startsWith("cursor:")) {
            EditorInfo edit=getCurrentInputEditorInfo();
            if(edit!=null && edit.inputType==InputType.TYPE_NULL && owner==null && interactive()){
                int steps=Integer.parseInt(key.substring(7));
                for(int i=0;i<Math.min(10,Math.abs(steps));i++)sendDownUpKeyEvents(steps<0?
                    KeyEvent.KEYCODE_DPAD_LEFT:KeyEvent.KEYCODE_DPAD_RIGHT);
                return;
            }
            if(EditorAction.url(edit))return;
            if ("review".equals(phase) && same()) {
                reviewRange.horizontal(draft,Integer.parseInt(key.substring(7)),false);
                showReviewRange();
                return;
            }
            if (!blocked && engine == null && owner == null && !denied(edit)) {
                moveCursor(Integer.parseInt(key.substring(7)));
                if (committed!=null) reset();
            }
            return;
        }
        if (panel!=null && !"backspace".equals(key)) SessionFeedback.haptic(panel,key);
        if (owner!=null && panel!=null &&
                ReviewExit.protect(key,holding,reviewEdits.canUndo() || reviewEdits.canRedo(),draft.length(),elapsedAudio)) {
            confirmExit(key);
            return;
        }
        switch (key) {
            case "keyboard":
                clear(true);
                previous();
                return;
            case "picker":
                clear(true);
                picker();
                return;
            case "settings":
            case "languages":
            case "permission":
                hideReturn=false;
                clear(true);
                startActivity(
                    new Intent(this, "permission".equals(key) ? MainActivity.class : SettingsActivity.class)
                        .putExtra("showLanguages", "languages".equals(key))
                        .putExtra("askMic", "permission".equals(key))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                return;
        }
        if (blocked || !interactive() || denied(getCurrentInputEditorInfo())) return;
        if(key.startsWith("erase:")){
            int n=Integer.parseInt(key.substring(6));
            if("review".equals(phase)&&same()){
                int end=reviewPosition();
                replaceReview(EraseGesture.start(draft,end,n),end,"");
            }else if(owner==null && !EditorAction.url(getCurrentInputEditorInfo())){
                EraseGesture.delete(getCurrentInputConnection(),n);
                reset();
            }
            return;
        }
        switch (key) {
            case "editorAction":
                if(owner==null && getCurrentInputConnection()!=null &&
                    !EditorAction.perform(getCurrentInputEditorInfo(),getCurrentInputConnection()))
                    toast("Поле не приняло действие. Перенос строки доступен отдельно");
                return;
            case "holdLock":
                holding=false;
                return;
            case "passOptions": passOptions(); return;
            case "retry":
                if(same() && "paused".equals(phase) && engine!=null)engine.requestSegment();
                else if(same() && retryEngine!=null && !manuallyEdited){
                    Engine next=retryEngine.retry(this);
                    if(next==null)return;
                    retryEngine=null;
                    reviewEdits.clear();
                    engine=next;phase="refining";unverified=false;versions=null;
                    render();engine.start();
                }
                return;
            case "draftStats": showDraftStats(); return;
            case "repeatNext": jumpRepeat(false); return;
            case "matchBatch": replaceMatches(); return;
            case "matchNext": jumpMatch(false); return;
            case "matchPrevious": jumpMatch(true); return;
            case "sentenceSelect": editLine(ReviewLine.SENTENCE); return;
            case "lineSelect": editLine(ReviewLine.SELECT); return;
            case "lineUp": editLine(ReviewLine.UP); return;
            case "lineDown": editLine(ReviewLine.DOWN); return;
            case "reviewCase":
                chooseFormat(false);
                return;
            case "reviewPairs":
                chooseFormat(true);
                return;
            case "reviewText":
                compare();
                return;
            case "privateMode":
                if(owner==null){Policy.once(this);render();
                    toast(Policy.oncePending(this)?"Следующая запись приватная":"Приватный режим выключен");}
                return;
            case "recovery":
                if(owner==null)offer(false);
                return;
            case "pasteHere":
                if("copy".equals(phase)&&same())offer(true);
                return;
            case "export":
                if("copy".equals(phase)&&same()&&shareAllowed())Policy.export(getApplicationContext(),recovering.isEmpty()?reviewPackage:priorApp,draft);
                return;
            case "language":
                if (owner == null) {
                    Languages.Pack pack = ModelRoute.resolve(this,ModelRoute.KEYBOARD,ModelRoute.language(this,ModelRoute.KEYBOARD));
                    if (pack == null || (pack.codes.size()==1 && !Prefs.hasPins(this))) {
                        action("languages");
                        return;
                    }
                    captureLanguage.clear();
                    Prefs.cycle(this);
                    detected = "";
                    render();
                    Toast.makeText(this, Prefs.title(ModelRoute.language(this,ModelRoute.KEYBOARD)), Toast.LENGTH_SHORT).show();
                }
                return;
            case "holdStart":
                start(false, true);
                return;
            case "holdEnd":
                if (holding && engine != null) {
                    holding = false;
                    engine.finishWithTail();
                    state("refining");
                }
                return;
            case "holdCancel":
                if (holding) {
                    clear(true);
                    reset();
                }
                return;
            case "start":
                start(false);
                return;
            case "pause":
                if (engine != null)
                    engine.pause(true);
                return;
            case "resume":
                if (engine != null)
                    engine.pause(false);
                return;
            case "stop":
                if (engine != null) {
                    engine.finishWithTail();
                    state("refining");
                }
                return;
            case "cancel":
                gateStatus("review cancelled");
                clear(true);
                reset();
                return;
            case "copy":
                if ("copy".equals(phase) && same() && !draft.isEmpty()) {
                    if(!shareAllowed()){toast("Копирование запрещено для этой записи");return;}
                    if (!FinalText.copy(this, draft)) return;
                    consumeRecovery();
                    clear(false);
                    reset();
                    if (Prefs.option(this, "back", false))
                        previous();
                }
                return;
            case "accept":
                if ("review".equals(phase) && draft.trim().isEmpty() && !TextUtils.isEmpty(selection)){
                    panel.dialog("Заменить выделение пробельными символами?",new String[]{"Отмена","Заменить"},i->{if(i==1&&same())accept();});
                }else if ("review".equals(phase))accept();
                return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || engine != null)
            return;
        if (owner != null) {
            if ("review".equals(phase)) {
                int end = reviewPosition();
                int start = "backspace".equals(key) ? cursorIndex(draft,end,end,-1) : end;
                replaceReview(start,end,literal(key));
            }
            return;
        }
        if (EditorAction.url(getCurrentInputEditorInfo()) && "backspace".equals(key)) return;
        if ("backspace".equals(key)) {
            EraseGesture.delete(ic,1);
        } else {
            String s = literal(key);
            if (!s.isEmpty())
                ic.commitText(s, 1);
        }
        reset();
    }
    private void toast(String text){ Toast.makeText(this,text,Toast.LENGTH_SHORT).show(); }
    @Override public void modelReady(String id){timing.modelReady(id);}
    @Override public void refinementStarted(int width){timing.refinementStarted(width);}
    @Override public void quietGain(float factor){timing.quietGain(factor);}
    @Override public void recovered(Engine source){if(same())retryEngine=source;else source.cancel();}
    @Override public void hint(String note){
        if(!same())return;
        if(note.startsWith("Осталась минута"))SessionFeedback.haptic(panel,"threshold");
        toast(note);
    }
    @Override public void segment(String words){
        if(!"paused".equals(phase)||!same())return;
        if(words.isEmpty()){toast("Не удалось проверить отрезок");return;}
        draft=words;stable=draft.length();preview();render();
    }
    private void consumeRecovery(){
        if(!recovering.isEmpty()){
            Policy.consumed(this,priorApp,recovering);
            if(recovery.equals(recovering))recovery=priorApp="";
            recovering="";
        }
    }
    private void offer(boolean here){
        final boolean disk=!here&&recovery.isEmpty();
        final String source=disk?Policy.pendingSource(this):priorApp;
        String words=here?draft:disk?Policy.pending(this):recovery;
        if(words.isEmpty()){toast("Нет невставленных фраз");return;}
        EditorInfo info=getCurrentInputEditorInfo();
        InputConnection target=getCurrentInputConnection();
        if(target==null || !autoField(info)||EditorAction.url(info)
            || !Policy.forApp(this,info.packageName).personal || (!here&&!Policy.canRestore(this,source,info.packageName))) {
            toast("Восстановление здесь недоступно");return;
        }
        String example=words.length()>70?words.substring(0,69)+"…":words;
        String[] actions=here?new String[]{"Проверить и вставить здесь","Отмена"}
            :new String[]{"Проверить и вставить здесь","Отбросить","Отмена"};
        panel.dialog("Проверьте поле, чтобы не повторить текст\n«"+example+"»", actions,i->{
            if(i==1 && !here){priorApp=source;recovering=words;consumeRecovery();render();return;}
            if(i!=0 || info!=getCurrentInputEditorInfo() || target!=getCurrentInputConnection()
                || denied(info)|| !interactive() || (here&&!same()))return;
            Policy p=here?profile:Policy.forApp(this,info.packageName);
            if(!here && (!p.personal || Policy.oncePending(this)))return;
            if(here && !composition.isEmpty())return;
            SelectionGuard.Snapshot field=SelectionGuard.read(target,()->info==getCurrentInputEditorInfo()
                && target==getCurrentInputConnection() && (here?owner==target && profile==p:owner==null));
            if(field==null || denied(info)|| !interactive() || (here&&!same()))return;
            if(!here){
                if(!Policy.canRestore(this,source,info.packageName)||disk&&!Policy.permitsPending(this,words))return;
                priorApp=source;fromQueue=disk;
                captureLanguage.clear();
                owner=target;profile=p;reviewPackage=info.packageName;
                reviewField=info.fieldId;reviewType=info.inputType;
                allowShare=p.share && (priorApp.isEmpty()||Policy.forApp(getApplicationContext(),priorApp).share);
                personal=p.personal;contextual=true;privateSession=false;
                recovering=words;
            }
            selection=field.selection;
            anchor=field.before;following=field.after;
            if(anchor==null||following==null){phase="copy";draft=words;render();toast("Не удалось проверить поле");return;}
            forgetEdits();
            rejected=null;draft=words;review=true;live=false;preparedSelection=false;prepareReview();render();
        });
    }
    private void rememberSelection(InputConnection target,String inserted){
        if(!contextual || !Prefs.option(this,"selectResult",false) || inserted.trim().isEmpty())return;
        ExtractedText ex=target.getExtractedText(new ExtractedTextRequest(),0);
        if(target!=owner || !same() || ex==null||ex.text==null||ex.selectionStart!=ex.selectionEnd
            ||ex.selectionEnd>ex.text.length() || ex.selectionEnd<inserted.length() || ex.startOffset<0
            ||ex.startOffset>Integer.MAX_VALUE-ex.selectionEnd)return;
        int from=ex.selectionEnd-inserted.length();
        if(!TextUtils.equals(inserted,ex.text.subSequence(from,ex.selectionEnd)))return;
        int skip=0;
        while(skip<inserted.length()&&Character.isWhitespace(inserted.charAt(skip)))skip++;
        int at=from+skip+ex.startOffset;
        if(target.setSelection(at,ex.startOffset+ex.selectionEnd) && target==owner && same()){
            selectedAt=at;selectedPhrase=inserted.substring(skip);
        }
    }
    private void collapseOwn(InputConnection target){
        if(selectedAt<0)return;
        int at=selectedAt;selectedAt=-1;
        String phrase=selectedPhrase;
        selectedPhrase="";
        if(!TextUtils.equals(target.getSelectedText(0),phrase) || target!=getCurrentInputConnection())return;
        ExtractedText ex=target.getExtractedText(new ExtractedTextRequest(),0);
        int end=at+phrase.length();
        if(ex!=null && target==getCurrentInputConnection() && ex.text!=null && ex.startOffset>=0
            && ex.selectionStart>=0 && ex.selectionEnd<=ex.text.length()
            && ex.selectionStart==at-ex.startOffset && ex.selectionEnd==end-ex.startOffset
            && TextUtils.equals(phrase,ex.text.subSequence(ex.selectionStart,ex.selectionEnd)))
            target.setSelection(end,end);
    }
    private void showDraftStats() {
        if(panel==null || !panelVisible || owner==null || !same() || !interactive() || blocked
                || !"review".equals(phase) || pendingVerification!=null || engine!=null) return;
        String info=DraftStats.describe(draft,reviewRange.anchor,reviewRange.cursor,ReviewCaret::graphemeCount);
        if(versions!=null && profile!=null) {
            String lang=reviewLanguage.isEmpty()?Prefs.title(captureLanguage.display(profile.language)):Languages.label(reviewLanguage);
            String span=DraftStats.duration(elapsedAudio);
            info+="\n\nЯзык · "+lang+(span.isEmpty()?"":"\nЗапись · "+span);
        }
        panel.dialog(info,new String[]{"К тексту"},i->{});
    }

    private void compare(){
        FinalText.Versions v=versions;
        if(v==null||!same()||!"review".equals(phase))return;
        String[] titles={"На лету","После проверки","С командами","Со всеми правками"};
        String[] values={v.live,v.checked,v.commands,v.rendered};
        java.util.ArrayList<String> labels=new java.util.ArrayList<>(), distinct=new java.util.ArrayList<>();
        for(int i=0;i<values.length;i++) {
            String s=values[i];
            if(s.isEmpty()||distinct.contains(s))continue;
            labels.add(titles[i]);
            distinct.add(s);
        }
        if(labels.isEmpty())return;
        DictationPanel host=panel;
        String previous=draft;
        int fixed=reviewRange.anchor, moving=reviewRange.cursor;
        int start=reviewRange.start(-1), end=reviewRange.end(-1);
        String[] fragments=selectedAlternatives();
        java.util.ArrayList<String> rows=new java.util.ArrayList<>();
        for(String part:fragments) rows.add("Только выделение · "+part);
        PassDiff.Change next=adjacentChange(false), back=adjacentChange(true);
        if(next!=null) {
            rows.add("Выделить различие · "+next.number+" из "+next.total);
            if(back!=null && back.number!=next.number)
                rows.add("Предыдущее различие · "+back.number+" из "+back.total);
        }
        int whole=rows.size();
        String scope=whole==0?"":manuallyEdited?"Заменить весь текст с правками · ":"Весь текст · ";
        for(int i=0;i<labels.size();i++)
            rows.add(scope+labels.get(i)+" · "+VersionExcerpt.preview(distinct,i,62));
        String heading=next!=null?"Сравнить текст":fragments.length>0?"Что заменить?":
            manuallyEdited?"Заменить ручную правку?":"Выберите вариант";
        int stats=rows.size();
        rows.add("Сведения о тексте");
        panel.dialog(heading,rows.toArray(new String[0]),i->{
            if(!reviewCurrent(host,v,previous,fixed,moving)) return;
            if(i==stats) { showDraftStats(); return; }
            if(i<fragments.length) {
                replaceReview(start,end,fragments[i]);
                return;
            }
            if(i<whole) {
                selectChange(i==fragments.length?next:back);
                return;
            }
            ReviewEdits.State before=reviewState();
            retainedLive=false;
            draft=distinct.get(i-whole);preparedSelection=false;manuallyEdited=false;choosingVersion=true;
            prepareReview();
            choosingVersion=false;
            reviewEdits.record(before,draft);
            render();
        });
    }
    private String formatSelection(String input) {
        return input.trim().isEmpty()?input:FinalText.insert(this,anchor,selection,following,input,choosingVersion||!recovering.isEmpty()||versions!=null && versions.explicit);
    }
    private void prepareReview() {
        if(!preparedSelection){
            draft=formatSelection(draft);
            preparedSelection=true;
        }
        afterPreview = AfterPreview.NONE;
        phase = "review";
        gateStatus("review ready");
        stable=draft.length();
        reviewRange.reset(stable);
    }
    private int reviewPosition() {
        return reviewRange.cursor < 0 ? draft.length() : Math.min(reviewRange.cursor,draft.length());
    }
    private void moveCursor(int steps) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null || steps == 0) return;
        steps = Math.max(-48, Math.min(steps,48));
        if (Build.VERSION.SDK_INT >= 31) {
            SurroundingText text = ic.getSurroundingText(192,192,0);
            if (text != null && text.getOffset() >= 0) {
                int pos = cursorIndex(text.getText().toString(),text.getSelectionStart(),text.getSelectionEnd(),steps);
                if (pos >= 0 && ic.setSelection(text.getOffset()+pos,text.getOffset()+pos)) return;
            }
        }
        int key = steps < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        for (int i=0;i<Math.abs(steps);++i) {
            CharSequence side = steps < 0 ? ic.getTextBeforeCursor(1,0) : ic.getTextAfterCursor(1,0);
            if (TextUtils.isEmpty(side)) break;
            sendDownUpKeyEvents(key);
        }
    }
    static int cursorIndex(String text, int start, int end, int steps) {
        return ReviewCaret.cursorIndex(text,start,end,steps);
    }
    private static String literal(String key) {
        if (key.equals("space"))
            return " ";
        if (key.equals("newline"))
            return "\n";
        return key.length() == 1 ? key : "";
    }
    @Override
    public void state(String value) {
        if (same()) {
            if (retake == null) timing.phase(value);
            phase = value;
            render();
        }
    }
    @Override
    public void detected(String code) {
        if (same() && Prefs.automatic(captureLanguage.display(profile.language))
            && Languages.supported(code)) {
            detected = code;
            if (panel != null) showLanguage();
        }
    }
    @Override
    public void progress(long decoded, long total) {
        if (panel != null && same() && phase.equals("refining"))
            panel.progress(Engine.progressLabel(decoded, total),total > 0 ? (float)decoded/total : -1);
    }
    @Override
    public void level(float normalized, long elapsedMs) {
        if (retake == null) {
            elapsedAudio=elapsedMs;
            timing.audio(elapsedMs);
        } else if (same() && interactive() && !permitted()) {
            action("cancel");
            return;
        }
        if (owner!=null && (!same() || !permitted() || !interactive())){clear(true);reset();return;}
        if (panel != null && same() && phase.equals("listening"))
            panel.level(normalized, elapsedMs);
    }
    @Override
    public void text(String text, int stable) {
        if (!same())
            return;
        timing.text(text);
        draft = text;
        this.stable = stable;
        preview();
        render();
    }
    @Override
    public void silence(float fraction) {
        if (panel != null && same() && phase.equals("listening")) panel.silence(fraction);
    }
    @Override public void missingOpening(String text) {
        showUnverified(text, true);
    }
    @Override public void unverified(String text) {
        showUnverified(text, false);
    }
    private void showUnverified(String text, boolean openingLost) {
        missingOpening = openingLost;
        afterPreview = AfterPreview.NONE;
        unverified = true;
        review = true;
        result(text);
    }
    @Override
    public void result(String text) {
        holding = false;
        engine = null;
        reviewLanguage=detected;
        detected = "";
        if (!same()) {
            clear(false);
            return;
        }
        if (!unverified && !interrupted) timing.done();
        reviewEdits.clear();
        versions=unverified || interrupted?null:FinalText.versions(this,draft,text,personal);
        // Keep both originals available in Compare. Do not silently replace
        // a longer live transcript with the shortened response on auto-insert.
        retainedLive=!review && !profile.copyOnly && versions!=null && versions.choice==null
            && !FinalText.onlyCommands(this) && PassDiff.lostWords(versions.live,versions.checked);
        if (retainedLive) {
            review=true;
            draft=versions.live;
        } else draft=versions==null?text:versions.rendered;
        if(draft.isEmpty()){clear(true);reset();toast("Команда не распознана");return;}
        if(draft.trim().isEmpty() || (versions != null && versions.choice != null)) review=true;
        if(profile.copyOnly){
            if(!allowShare){phase="copy";render();toast("Копирование запрещено. Вставка возможна только вручную");return;}
            phase="copy";render();return;
        }
        stable = draft.length();
        if (rejected != null) {
            phase = "copy";
            render();
        } else if (review) {
            prepareReview();
            render();
            chooseSymbol();
        } else
            accept();
    }
    private void chooseSymbol() {
        FinalText.Versions current = versions;
        if (current == null || current.choice == null || panel == null || !panelVisible) return;
        String before = draft;
        DictationPanel host = panel;
        SpokenChoiceDialog.show(host, current, next -> {
            if (panel != host || !panelVisible || !same() || versions != current || current == next
                    || !"review".equals(phase) || manuallyEdited || !before.equals(draft)) return;
            reviewEdits.clear();
            versions = next;
            draft = next.rendered;
            preparedSelection = false;
            prepareReview();
            render();
            chooseSymbol();
        });
    }
    @Override
    public void error(int code, String message) {
        // Keep the draft in its original field. An incomplete result always
        // needs explicit confirmation, even with automatic insertion enabled.
        if (code == SpeechRecognizer.ERROR_AUDIO && same() && !draft.trim().isEmpty()) {
            afterPreview = AfterPreview.NONE;
            engine = null;
            interrupted = true;
            if (rejected == null) prepareReview();
            else phase = "copy";
            render();
            return;
        }
        clear(true);
        phase = permitted() ? "error" : "permission";
        draft = message;
        render();
    }
}
