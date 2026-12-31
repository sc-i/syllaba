package ru.stormcage.syllaba;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import static android.widget.LinearLayout.HORIZONTAL;
import static android.widget.LinearLayout.VERTICAL;
import android.text.TextUtils;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.util.LinkedHashSet;
import java.util.function.Consumer;
import static ru.stormcage.syllaba.Design.*;

/** One persistent input surface. Loading, listening and finalising keep the same touch targets. */
public final class DictationPanel extends FrameLayout {
    static final String PROTECTED_HINT="Только клавиатура";
    private final Consumer<String> action;
    private final boolean example;
    private ReviewAccess.Receiver reviewSelection;
    void reviewSelection(ReviewAccess.Receiver receiver) { reviewSelection=receiver; }
    private int ink, sub, accent, surface, keyColor;
    private Appearance palette;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener appearanceObserver =
        (prefs,key) -> { if (Appearance.changed(key)) refreshAppearance(); };
    private final LinearLayout body, head, keys, middle, card, controls;
    private TextView suggestion;
    private String singleSuggestion;
    private boolean directSuggestion;
    private final CursorGesture cursor;
    private final EraseGesture eraser;
    private final TextView space, fieldAction;
    private final ImageView moreMarks;
    private String actionLabel="", actionIcon="";
    private final Paint focusPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private View focusKey, choiceOrigin;
    private boolean terminal;
    private java.lang.ref.WeakReference<android.view.inputmethod.EditorInfo> editorSession;
    private int navigatedCode=-1;
    private long navigatedAt=-1;
    private boolean retry, compare, caseAvailable, pairsAvailable, recovery, privateMode, canExport, tools, cancelHint;
    private String returnLabel = "Вернуться к клавиатуре";
    private int layoutWidth = -1;
    private int lineActions;
    private boolean matches,batch,matchHint,repeats,removal;
    private boolean locked;
    private final TextView status, timer, language, meta, help;
    private final ImageView left, right, replaceVoice, settings, undoEdit, redoEdit;
    private boolean replacingVoice;
    private final View dot;
    private final PanelText transcript;
    private final VoiceControlView main;
    private final MicTouch press;
    private final SpeechProgressView strip;
    private String phase = "", mainKey = "start", mode = "auto", primary = "", detail = "";
    private java.util.List<String> correctionOptions = java.util.Collections.emptyList();
    private String correction;
    private String passSummary;
    private int stable;
    private final CaptureClock clock=new CaptureClock();
    private boolean undo, redo;
    private View choices;
    boolean choosing() { return choices!=null; }
    private String reviewGuide="",accentHint="";
    private String fullLanguage="";
    private String touchReview="Галочка — вставить";
    private void fitReviewTip(int available) {
        // Preserve the font scale and the full action description. Change only
        // our default touch hint, never a recognition result or a user label.
        boolean replace = replaceVoice.getVisibility() == VISIBLE;
        String next = replace ? "Микрофон — заменить выделение" : "Галочка — вставить";
        if (!replace && reviewSelection != null && meta.getPaint().measureText("Дважды коснитесь слова для замены")<=available)
            next="Дважды коснитесь слова для замены";
        if (meta.getPaint().measureText(next)>available) next=replace ? "Заменить голосом" : "Вставить ✓";
        if (replace && meta.getPaint().measureText(next)>available) next="Замена";
        if (touchReview.equals(next)) return;
        if ("review".equals(phase) && reviewGuide.equals(touchReview) && detail.isEmpty() && !hardware) {
            reviewGuide=next;
            if (TextUtils.equals(meta.getText(),touchReview)) meta.setText(next);
            if (TextUtils.equals(beforeErase,touchReview)) beforeErase=next;
        }
        touchReview=next;
    }
    void reviewAccent(int accent) {
        if(!"review".equals(phase) || accent==0 && accentHint.isEmpty()) return;
        accentHint=accent==0 ? "" : new String(Character.toChars(accent))+" · введите букву";
        // The bottom help row is hidden by editing keys throughout review.
        String label=accentHint.isEmpty()?reviewGuide:accentHint;
        if(beforeErase!=null) beforeErase=label;
        else meta.setText(label);
    }
    private LinearLayout choiceList;
    private ScrollView choiceScroll;
    private int choiceIndex;
    private View markedChoice;

    private void markChoice(boolean show) {
        // This is a virtual cursor. Do not steal focus from the host editor
        // or move the checkmark that denotes the saved language.
        if (markedChoice!=null) markedChoice.setForeground(null);
        markedChoice=show && choiceList!=null ? choiceList.getChildAt(choiceIndex) : null;
        if (markedChoice==null) return;
        android.graphics.drawable.GradientDrawable frame=shape(Color.TRANSPARENT,14,getContext());
        frame.setStroke(d(3),palette.focus);
        markedChoice.setForeground(frame);
    }
    private boolean hardware;
    void hardware(boolean visible) {
        hardware = visible;
        markChoice(visible);
        focusKey=null;
        navigatedCode=-1;
        layoutWidth = -1;
        requestLayout();
        returnLabel = "Вернуться к предыдущей клавиатуре";
        if (!ImeSelection.returnChoice(getContext()).isEmpty()) {
            android.content.ComponentName target = android.content.ComponentName.unflattenFromString(
                ImeSelection.returnChoice(getContext()));
            for (android.view.inputmethod.InputMethodInfo info : ImeSelection.returnKeyboards(getContext()))
                if (info.getComponent().equals(target)) {
                    returnLabel = "Вернуться к клавиатуре «"+info.loadLabel(getContext().getPackageManager())+"»";
                    break;
                }
        }
        if ("keyboard".equals(left.getTag())) left.setContentDescription(returnLabel);
    }
    void voiceReplacement(boolean active) { replacingVoice = active; }

    void offerVoiceReplacement(boolean offer) {
        boolean visible = offer && "review".equals(phase) && transcript.selected();
        if (!visible && focusKey == replaceVoice) focusKey = null;
        replaceVoice.setVisibility(visible ? VISIBLE : GONE);
        // The help row is covered by the editing keys in review. Use the
        // existing card label, without covering field or recognition warnings.
        if ("review".equals(phase) && cardRoom > 0) fitReviewTip(cardRoom);
    }

    void reviewActions(boolean retry,boolean compare) {
        if(reviewMenuOpen && (this.retry!=retry || this.compare!=compare)) closeChoices();
        this.retry=retry;
        this.compare=compare;
    }
    void reviewFormats(boolean letters,boolean pairs,int lines,boolean repeated) {
        reviewFormats(letters,pairs,lines,repeated,false);
    }
    void reviewFormats(boolean letters,boolean pairs,int lines,boolean repeated,boolean batch) {
        if(caseAvailable==letters && pairsAvailable==pairs && lineActions==lines && matches==repeated && this.batch==batch) return;
        this.batch=batch;
        if(reviewMenuOpen) closeChoices();
        matches=repeated;
        lineActions=lines;
        caseAvailable=letters;
        pairsAvailable=pairs;
        if("review".equals(phase)) configureMenus(true,false,true,false,false);
    }
    void editor(android.view.inputmethod.EditorInfo info) {
        boolean raw=info!=null && info.inputType==android.text.InputType.TYPE_NULL;
        if (editorSession==null || editorSession.get()!=info || terminal!=raw) {
            // A finger or a delayed hold belongs to the field which received ACTION_DOWN.
            editorSession=new java.lang.ref.WeakReference<>(info);
            terminal=raw;
            layoutWidth=-1;
            closeChoices();
            clearSuggestion();
            editHistory(false,false,false);
            stopRepeat();
            press.reset();
            focusKey=null;
            navigatedCode=-1;
            requestLayout();
        }
        String title=EditorAction.label(info);
        String glyph=title.isEmpty()?"":EditorAction.icon(info);
        if (title.equals(actionLabel) && glyph.equals(actionIcon)) return;
        actionLabel=title;
        actionIcon=glyph;
        fieldAction.setContentDescription(title.isEmpty()?null:"Действие поля · "+title);
        fieldAction.setTooltipText(title);
        fieldAction.setCompoundDrawablesRelativeWithIntrinsicBounds(
            title.isEmpty()?null:new LineIcon(glyph,onAccent(getContext()),d(21)),null,null,null);
        layoutWidth=-1;
        requestLayout();
    }
    void recoveryActions(boolean hasRecovery,boolean isPrivate,boolean exportAllowed) {
        tools=true;
        recovery=hasRecovery;
        privateMode=isPrivate;
        canExport=exportAllowed;
    }
    private String instruction="";
    private String fullStatus="", fullHint="";
    private int headerRoom, cardRoom, hintRoom;

    private void fitStatus() {
        String title=fullStatus;
        if ("Защищённое поле".equals(title) && headerRoom>0
                && status.getPaint().measureText(title)>headerRoom-d(17)) title="Защита";
        if (!TextUtils.equals(status.getText(),title)) status.setText(title);
        String spoken=title.equals(fullStatus)?null:fullStatus;
        if (!TextUtils.equals(status.getContentDescription(),spoken)) status.setContentDescription(spoken);
    }

    private void fitCardLabel(String label) {
        String visible=label;
        if (cardRoom>0 && detail.isEmpty() && meta.getPaint().measureText(label)>cardRoom) {
            switch(label) {
                case "Не удалось подтвердить вставку": visible="Проверьте поле"; break;
                case "Микрофон отключён": visible="Без записи"; break;
                case "Tab — клавиши · Enter — выбор · Esc — выход": visible="Tab · Enter · Esc"; break;
            }
        }
        if (!TextUtils.equals(meta.getText(),visible)) meta.setText(visible);
        String spoken=label.equals(visible)?null:label;
        if (!TextUtils.equals(meta.getContentDescription(),spoken)) meta.setContentDescription(spoken);
    }

    private void fitHint() {
        String hint=fullHint;
        if (cardRoom>0 && hintRoom>0 && hint.startsWith("Коснитесь микрофона")) {
            android.text.StaticLayout fit=android.text.StaticLayout.Builder
                .obtain(hint,0,hint.length(),transcript.getPaint(),cardRoom)
                .setIncludePad(false).setLineSpacing(transcript.getLineSpacingExtra(),1f)
                .setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE).build();
            if (fit.getHeight()>hintRoom) hint="Нажмите на микрофон";
        }
        transcript.hintText(hint);
    }
    private void guidance(String full) {
        instruction=full;
        fitGuidance(layoutWidth>0 ? Math.min(layoutWidth,body.getLayoutParams().width) : 0);
    }
    private void fitGuidance(int width) {
        String text=instruction;
        if (width>0 && help.getMaxLines()==1 && help.getPaint().measureText(text)>width-d(2)) {
            switch (text) {
                case SpeechProgressView.QUIET_HINT: text="Автостоп"; break;
                case "Нажмите на микрофон для настройки": text="Нажмите в центре"; break;
                case "Продолжите пример или завершите его":
                case "Продолжите запись или завершите её": text="Продолжить справа"; break;
                case "Можно сменить язык проверки": text="Сменить язык"; break;
                case "Ещё раз распознаю всю запись": text="Можно отменить"; break;
                case "Вернитесь к клавиатуре": text="К клавиатуре"; break;
                case "Нажмите в центре, чтобы скопировать весь текст": text="Скопировать"; break;
                case "Запись закреплена · нажмите для завершения": text="Нажмите на квадрат"; break;
                case "Отпустите для отмены": text="Отпустить — отмена"; break;
                case "Говорите, когда появится «Слушаю»": text="Подождите"; break;
                case "Enter — завершить · Esc — отменить": text="Enter — завершить"; break;
                case "Влево — отмена · вверх — фиксация": text="← отмена · ↑ замок"; break;
                case "Вправо — отмена · вверх — фиксация": text="→ отмена · ↑ замок"; break;
            }
        }
        if (!TextUtils.equals(help.getText(),text)) help.setText(text);
        String spoken=text.equals(instruction)?null:instruction;
        if (!TextUtils.equals(help.getContentDescription(),spoken)) help.setContentDescription(spoken);
    }
    private String listenHint() {
        return hardware ? "Enter — завершить · Esc — отменить" : "Нажмите на квадрат";
    }
    boolean handleChoiceKey(int code, boolean repeat) {
        if (choices == null || choiceList == null || choiceList.getChildCount() == 0) return false;
        int height=choiceScroll==null || choiceList.getHeight()==0 ? 0 : choiceScroll.getHeight();
        int count=choiceList.getChildCount();
        int target=ChoiceKeys.measuredTarget(code,choiceIndex,count,height,
            i -> i==count ? choiceList.getHeight() : choiceList.getChildAt(i).getTop());
        if (target>=0) {
            if(target==choiceIndex && repeat) return true;
            choiceIndex=target;
            markChoice(true);
            TextView item=(TextView)markedChoice;
            item.requestRectangleOnScreen(new Rect(0,0,item.getWidth(),item.getHeight()),true);
            CharSequence name=item.getContentDescription();
            item.announceForAccessibility((choiceIndex+1)+" из "+count+" · "+(name==null?item.getText():name));
            return true;
        }
        if (code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BACK) {
            if (!repeat) backChoices();
            return true;
        }
        if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
            || code == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (!repeat) choiceList.getChildAt(choiceIndex).performClick();
            return true;
        }
        return false;
    }
    private void configureMenus(boolean active,boolean paused,boolean review,boolean copy,boolean blocked) {
        if (tools && !active && !blocked && !"permission".equals(phase)) {
            menuButton(settings, recovery?"Действия и невставленные фразы":"Действия и настройки", () -> {
                action.accept("choosing");
                dialog("Действия",new String[]{privateMode?"Выключить приватный режим":"Приватно на одну запись",
                    recovery?"Невставленные фразы":"Невставленные фразы · пусто", "Настройки"},i ->
                    action.accept(new String[]{"privateMode","recovery","settings"}[i]));
            });
        } else if (paused && retry) {
            settings.setVisibility(VISIBLE);
            if(passSummary!=null) {
                String label="Проверка записи · "+passSummary;
                icon(settings,"more",label,"passOptions");
                if(!TextUtils.equals(settings.getContentDescription(),label)) settings.setContentDescription(label);
            } else icon(settings,"undo","Проверить отрезок","retry");
        } else {
            icon(settings,"settings","Настройки","settings");
            settings.setVisibility(active?GONE:VISIBLE);
        }
        if (review || copy) {
            right.setVisibility(retry || compare || review && (caseAvailable || pairsAvailable || matches || repeats || lineActions!=0) || copy && tools?VISIBLE:INVISIBLE);
            if (copy && tools) {
                menuButton(right,"Действия с черновиком",() ->
                    dialog("Черновик",canExport ? new String[]{"Вставить здесь","Экспорт"} : new String[]{"Вставить здесь"},
                        index -> action.accept(index==0?"pasteHere":"export")));
            } else if (review && (caseAvailable || pairsAvailable || matches || repeats || lineActions!=0)) {
                boolean selection=caseAvailable || pairsAvailable || matches;
                String menuLabel=selection?"Действия с выделением":repeats?"Действия с текстом":"Действия со строкой";
                menuButton(right,menuLabel,()->showReviewMenu(ReviewMenu.create(caseAvailable,
                    pairsAvailable,matches,repeats,lineActions,compare,retry,batch),0,null));
            } else if (retry && compare) {
                menuButton(right,"Проверить ещё раз или сравнить",() ->
                    dialog("Проверка",new String[]{"Проверить ещё раз","Сравнить текст"},
                        index -> action.accept(index==0?"retry":"reviewText")));
            } else if (retry) icon(right,"undo","Проверить ещё раз","retry");
            else if (compare) icon(right,"compare","Сравнить текст","reviewText");
        }
    }

    private Runnable choiceBack;
    private boolean reviewMenuOpen;

    private void showReviewMenu(ReviewMenu page,int initial,Runnable back) {
        if(!"review".equals(phase)) return;
        focusKey=right;
        dialog(page.title,page.labels(),i->{
            ReviewMenu.Item item=page.item(i);
            if(item.child!=null) {
                showReviewMenu(item.child,0,()->showReviewMenu(page,i,null));
            } else action.accept(item.action);
        },initial,back);
        reviewMenuOpen=true;
    }

    private void backChoices() {
        Runnable back=choiceBack;
        if(closeChoices() && back!=null) back.run();
    }

    private void menuButton(ImageView button,String title,Runnable open) {
        icon(button,"more",title,"panelMenu");
        button.setContentDescription(title);
        button.setOnClickListener(v -> {
            if (choices!=null || v.getVisibility()!=VISIBLE) return;
            focusKey=v;
            open.run();
        });
        button.setVisibility(VISIBLE);
    }

    private void numberChoice(TextView row,int index) {
        String key=ChoiceKeys.shortcut(index);
        if(!hardware || key.isEmpty()) return;
        CharSequence name=row.getText();
        android.text.SpannableStringBuilder label=new android.text.SpannableStringBuilder(key+"  ");
        label.setSpan(new android.text.style.ForegroundColorSpan(sub),0,key.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new android.text.style.RelativeSizeSpan(0.85f),0,key.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        row.setContentDescription(name);
        row.setText(label.append(name));
    }

    /** Keep modal choices inside the IME window. No application overlay or new input owner. */
    void dialog(String title,String[] rows,java.util.function.IntConsumer onPick) {
        dialog(title,rows,onPick,0,null);
    }

    private void dialog(String title,String[] rows,java.util.function.IntConsumer onPick,int initial,Runnable back) {
        closeChoices();
        choiceBack=back;
        stopRepeat();
        choiceOrigin=focusKey!=null?focusKey:left;
        focusKey=null;
        Context c=getContext();
        LinearLayout sheet=new LinearLayout(c);
        sheet.setOrientation(VERTICAL);
        ScrollView scroll=new ScrollView(c);
        LinearLayout content=new LinearLayout(c);
        content.setOrientation(VERTICAL);
        content.setBackground(shape(surface,20,c));
        TextView heading=label(c,title,16,ink,true);
        heading.setPadding(d(16),d(14),d(16),d(12));
        if (android.os.Build.VERSION.SDK_INT>=28) heading.setAccessibilityHeading(true);
        content.addView(heading,lp(-1,-2,0));
        LinearLayout list=new LinearLayout(c);
        list.setOrientation(VERTICAL);
        choiceList=list;
        choiceScroll=scroll;
        choiceIndex=initial;
        for (int i=0;i<rows.length;i++) {
            int index=i;
            TextView item=label(c,rows[i],16,accent,true);
            numberChoice(item,i);
            item.setMinimumHeight(d(48));
            item.setPadding(d(16),d(10),d(16),d(10));
            item.setBackground(ripple(c,Color.TRANSPARENT,14));
            item.setFocusable(true);
            item.setOnClickListener(v -> {
                if (choices!=sheet) return;
                closeChoices();
                onPick.accept(index);
            });
            list.addView(item,lp(-1,-2,0));
        }
        content.addView(list,lp(-1,-2,0));
        scroll.addView(content);
        sheet.addView(scroll,lp(-1,0,1));
        TextView close=line(back==null?"Закрыть":"Назад",16,ink,true);
        close.setGravity(Gravity.CENTER);
        close.setFocusable(true);
        close.setOnClickListener(v -> { if(choices==sheet) backChoices(); });
        sheet.addView(close,lp(-1,48,0));
        choices=sheet;
        markChoice(hardware);
        body.setVisibility(INVISIBLE);
        addView(sheet,new LayoutParams(-1,-1));
        heading.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        if(initial>0) list.post(()->{
            if(choices!=sheet || choiceIndex!=initial) return;
            View selected=list.getChildAt(initial);
            selected.requestRectangleOnScreen(new Rect(0,0,selected.getWidth(),selected.getHeight()),true);
            selected.announceForAccessibility(rows[initial]);
        });
    }

    /** Virtual focus only. Taking platform focus would disconnect the actual editor. */
    boolean navigate(int code, KeyEvent event) {
        boolean handled=handleNavigation(code,event);
        if (handled && event.getRepeatCount()==0) {
            navigatedCode=code;
            navigatedAt=event.getDownTime();
        }
        return handled;
    }

    boolean repeatNavigation(int code,KeyEvent event) {
        if (event.getRepeatCount()==0 || navigatedCode!=code || navigatedAt!=event.getDownTime()) return false;
        // A held Enter/space which just accepted a choice must not affect the new page.
        if (choices!=null || focusKey!=null) handleNavigation(code,event);
        return true;
    }

    private boolean handleNavigation(int code, KeyEvent event) {
        boolean repeat=event.getRepeatCount()!=0;
        boolean tab=code==KeyEvent.KEYCODE_TAB;
        if (choices!=null) {
            if(sessionOnly!=null && (code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_NUMPAD_ENTER)
                && event.hasModifiers(KeyEvent.META_CTRL_ON)) {
                if(!repeat) sessionOnly.performClick();
                return true;
            }
            if (event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed()
                    || event.isShiftPressed() && !tab) return !event.isSystem();
            int menuCode=tab ? event.isShiftPressed()?KeyEvent.KEYCODE_DPAD_UP:KeyEvent.KEYCODE_DPAD_DOWN
                : code==KeyEvent.KEYCODE_SPACE?KeyEvent.KEYCODE_ENTER:code;
            if (handleChoiceKey(menuCode,repeat)) return true;
            return !event.isSystem();
        }
        if (event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed()
                || event.isShiftPressed() && !tab) return false;
        boolean center=code==KeyEvent.KEYCODE_DPAD_CENTER;
        boolean arrow=code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_UP
            || code==KeyEvent.KEYCODE_DPAD_RIGHT || code==KeyEvent.KEYCODE_DPAD_DOWN;
        boolean tv=(getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)
            ==Configuration.UI_MODE_TYPE_TELEVISION;
        if (tab || arrow && (focusKey!=null || tv) || center && focusKey==null) {
            java.util.ArrayList<View> buttons=new java.util.ArrayList<>();
            if(suggestion!=null) buttons.add(suggestion);
            if(clock.started() && timer.isClickable()) buttons.add(timer);
            for (View v:new View[]{language,undoEdit,redoEdit,settings,left,main,replaceVoice,right}) if (v.isEnabled() && v.getVisibility()==VISIBLE)
                buttons.add(v);
            if (keys.getVisibility()==VISIBLE) for(int i=0;i<keys.getChildCount();i++) {
                View item=keys.getChildAt(i);
                if (item.isEnabled() && item.getVisibility()==VISIBLE) buttons.add(item);
            }
            if (buttons.isEmpty()) return true;
            boolean back=event.isShiftPressed() || code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_UP;
            int current=buttons.indexOf(focusKey);
            int next=focusKey==null && center && buttons.contains(main) ? buttons.indexOf(main)
                : current<0 ? back?buttons.size()-1:0 : (current+buttons.size()+(back?-1:1))%buttons.size();
            focusKey=buttons.get(next);
            invalidate();
            if (focusKey.getContentDescription()!=null) {
                focusKey.announceForAccessibility(focusKey.getContentDescription());
                if (hardware && keys.getVisibility()==VISIBLE)
                    meta.setText(focusKey==suggestion ? "Enter — выбрать · Esc — назад"
                        : focusKey.getContentDescription()+" · Enter · Esc");
            }
            return true;
        }
        if (focusKey==null) return false;
        if (code==KeyEvent.KEYCODE_ESCAPE) {
            focusKey=null;
            render(phase,transcript.getText().toString(),detail);
            invalidate();
            return true;
        }
        boolean enter=code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (!center && code!=KeyEvent.KEYCODE_SPACE && !enter) {
            focusKey=null;
            invalidate();
            return false;
        }
        if (enter && focusKey==main && "review".equals(phase)) return false; // confirm on key up
        if (focusKey.isEnabled() && focusKey.getVisibility()==VISIBLE &&
            (!repeat || focusKey==space || "backspace".equals(focusKey.getTag()))) focusKey.performClick();
        return true;
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (focusKey==null || choices!=null || !focusKey.isShown()) return;
        Rect bounds=new Rect();
        focusKey.getDrawingRect(bounds);
        offsetDescendantRectToMyCoords(focusKey,bounds);
        bounds.inset(d(2),d(2));
        focusPaint.setColor(palette.focus);
        focusPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setStrokeWidth(d(3));
        if (focusKey == main) {
            float density = getResources().getDisplayMetrics().density;
            int diameter = DictationPresentation.diameter(Math.round(main.getHeight()/density),
                Math.round(main.getWidth()/density), true);
            canvas.drawCircle(bounds.exactCenterX(),bounds.exactCenterY(),d(diameter/2f+3.5f),focusPaint);
            return;
        }
        canvas.drawRoundRect(new RectF(bounds),d(12),d(12),focusPaint);
    }

    private int d(float n) { return dp(getContext(), n); }
    private LinearLayout row() {
        LinearLayout l = new LinearLayout(getContext());
        l.setBaselineAligned(false);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    private LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w > 0 ? d(w) : w, h > 0 ? d(h) : h, weight);
    }
    private TextView line(String text, int sp, int color, boolean bold) {
        TextView t = label(getContext(), text, sp, color, bold);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
    private ImageView iconView(boolean filled) {
        ImageView v = new ImageView(getContext());
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(ripple(getContext(), filled ? keyColor : Color.TRANSPARENT, 28));
        v.setFocusable(true);
        return v;
    }
    private void icon(ImageView v, String glyph, String name, String event) {
        if (event.equals(v.getTag()) && TextUtils.equals(name,v.getContentDescription())) return;
        v.setTag(event);
        v.setContentDescription(name);
        v.setImageDrawable(new LineIcon(glyph, ink, d(24)));
        v.setOnClickListener(t -> action.accept(event));
        v.setOnLongClickListener("keyboard".equals(event) ? t -> { action.accept("picker"); return true; } : null);
        v.setLongClickable("keyboard".equals(event));
    }
    private void colors(Appearance value) {
        palette = value;
        ink = value.ink;
        sub = value.muted;
        accent = value.accent;
        surface = value.surface;
        keyColor = value.night ? value.alternate : surface;
    }
    private void stateDot() {
        int color = "listening".equals(phase) ? palette.danger : "paused".equals(phase) ? palette.warning : accent;
        dot.setBackground(shape(color, 5, getContext()));
    }
    void refreshAppearance() {
        Context c = getContext();
        Appearance next = Appearance.load(c);
        if (palette.same(next)) return;
        Appearance prior = palette;
        if (c instanceof Appearance.PanelContext wrapper) {
            wrapper.use(next);
            if (wrapper.getBaseContext() instanceof android.inputmethodservice.InputMethodService ime
                    && ime.getWindow() != null) next.bars(ime.getWindow().getWindow(),true);
        }
        colors(next);
        new AppearanceUpdate(prior, next).repaint(this);
        // Light keys share the card colour, dark keys have a raised tone.
        left.setBackground(ripple(c,keyColor,28));
        replaceVoice.setBackground(ripple(c,keyColor,28));
        right.setBackground(ripple(c,keyColor,28));
        for (int i = 0; i < keys.getChildCount(); i++) {
            View key = keys.getChildAt(i);
            if (key != fieldAction) keyBackground(key);
        }
        if (markedChoice!=null) markChoice(true);
        transcript.stroke.setColor(accent);
        if(clock.started()) updateClock();
        stateDot();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Prefs.get(getContext()).registerOnSharedPreferenceChangeListener(appearanceObserver);
        refreshAppearance();
    }
    @Override protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        refreshAppearance();
    }

    public DictationPanel(Context c, Consumer<String> action) {
        this(c,action,false);
    }

    DictationPanel(Context c, Consumer<String> action, boolean example) {
        super(c);
        this.action = action;
        this.example=example;
        Configuration conf = c.getResources().getConfiguration();
        boolean tablet = conf.smallestScreenWidthDp >= 600;
        boolean wide = conf.screenWidthDp >= 525 && (conf.screenHeightDp < 510 || tablet);
        boolean small = !wide && conf.screenHeightDp < 640;
        colors(Appearance.current(c));
        setBackgroundColor(palette.background);
        int pad = wide ? 24 : 16;
        
        final int horizontal = d(pad);
        setPadding(d(pad), 0, d(pad), d(6));
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            setOnApplyWindowInsetsListener((v, i) -> { applyBars(i, horizontal); return i; });
            // A re-themed IME is sometimes attached after the first insets dispatch.
            addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
                public void onViewAttachedToWindow(View v) {
                    v.requestApplyInsets();
                    v.post(() -> applyBars(v.getRootWindowInsets(), horizontal));
                    v.postDelayed(() -> { if (v.isAttachedToWindow()) applyBars(v.getRootWindowInsets(), horizontal); },300);
                }
                public void onViewDetachedFromWindow(View v) {}
            });
        }
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        addView(body, new LayoutParams(-1,-2));
        head = row();
        head.setPadding(d(8),0,0,0);
        dot = new View(c);
        head.addView(dot, lp(8,8,0));
        status = line("", 15, ink, true);
        status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(d(8),0,d(7),0);
        head.addView(status,lp(-2,-1,0));
        timer = line("", 14, sub, false);
        timer.setTextDirection(TEXT_DIRECTION_LTR);
        timer.setFontFeatureSettings("tnum");
        timer.setGravity(Gravity.CENTER_VERTICAL);
        if(!example) timer.setOnClickListener(v->{
            if(choices!=null || !("listening".equals(phase) || "paused".equals(phase))
                    || pressActive() || !clock.toggle()) return;
            updateClock();
            timer.announceForAccessibility(clock.spoken());
        });
        timer.setClickable(false);
        timer.setFocusable(false);
        head.addView(timer,lp(0,-1,1));
        language = line("", 13, accent, true);
        language.setGravity(Gravity.CENTER);
        language.setFocusable(true);
        language.setCompoundDrawablePadding(d(5));
        language.setMaxWidth(d(Math.max(100, Math.min(228, conf.screenWidthDp*.46f))));
        language.setBackground(new android.graphics.drawable.InsetDrawable(
            ripple(c, surface, 20), 0, d(7), 0, d(7)));
        language.setPadding(d(12),0,d(10),0);
        language.setOnClickListener(v -> showChoices());
        language.setOnLongClickListener(v -> {
            if ("paused".equals(phase)) showChoices();
            else if (language.isEnabled()) action.accept("languages");
            return true;
        });
        head.addView(language,lp(-2,48,0));
        undoEdit=historyKey("undo");
        redoEdit=historyKey("redo");
        head.addView(undoEdit,lp(48,48,0));
        head.addView(redoEdit,lp(48,48,0));
        settings = iconView(false);
        icon(settings,"settings","Настройки","settings");
        head.addView(settings,lp(48,48,0));
        body.addView(head,lp(-1,48,0));

        middle = row();
        middle.setOrientation(wide ? HORIZONTAL : VERTICAL);
        card = new LinearLayout(c);
        card.setOrientation(VERTICAL);
        card.setBackground(shape(surface, 20, c));
        card.setPadding(d(16),d(8),d(16),d(8));
        meta = line("", 14, accent, true);
        card.addView(meta,lp(-1,21,0));
        transcript = new PanelText(c);
        transcript.setTextSize(small || wide ? 17 : 18);
        transcript.setGravity(Gravity.START | Gravity.TOP);
        transcript.setLineSpacing(d(2), 1f);
        transcript.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        card.addView(transcript,lp(-1,0,1));
        strip = new SpeechProgressView(c,accent);
        card.addView(strip,lp(-1,5,0));
        int cardH = tablet ? 108 : wide ? 96 : small ? 93 : 114;
        middle.addView(card,lp(wide?0:-1,cardH,wide?1:0));

        controls = row();
        int inset = wide ? 10 : conf.screenWidthDp >= 360 ? 24 : 10;
        controls.setPadding(d(inset),0,d(inset),0);
        left = iconView(true);
        controls.addView(left,lp(48,49,0));
        main = new VoiceControlView(c,example);
        main.keyboardSize();
        main.setFocusable(true);
        // Do not dispatch a stale action while the recognizer is busy, even
        // for an accessibility click queued before the button was disabled.
        main.setOnClickListener(v -> { if (v.isEnabled()) action.accept(mainKey); });
        press = new MicTouch(main, () -> main.isEnabled() && "start".equals(mainKey),
            () -> action.accept("holdStart"), () -> action.accept("holdEnd"), () -> action.accept("holdCancel"));
        press.onLock(() -> {
            locked=true;
            main.state(phase,false);
            main.setEnabled(!"loading".equals(phase));
            helpAfterLock();
            action.accept("holdLock");
        });
        controls.addView(main,lp(0,-1,1));
        replaceVoice = iconView(true);
        replaceVoice.setImageDrawable(new LineIcon("mic",accent,d(24)));
        replaceVoice.setContentDescription("Заменить голосом");
        replaceVoice.setTooltipText("Заменить голосом");
        replaceVoice.setVisibility(GONE);
        replaceVoice.setOnClickListener(v -> {
            if (v.isShown() && v.isEnabled() && choices == null && "review".equals(phase)
                    && transcript.selected()) action.accept("retake");
        });
        controls.addView(replaceVoice,lp(48,49,0));
        right = iconView(true);
        controls.addView(right,lp(48,49,0));
        middle.addView(controls,lp(wide?Math.min(310,conf.screenWidthDp/2):-1,small?82:96,0));
        body.addView(middle,lp(-1,-2,0));
        FrameLayout foot = new FrameLayout(c);
        keys = row();
        markCount = 4;
        for (int i = 0; i < markCount; ++i) key("", "");
        refreshMarks();
        moreMarks=iconView(false);
        moreMarks.setContentDescription("Знаки препинания");
        moreMarks.setImageDrawable(new LineIcon("more",ink,d(24)));
        addKey(moreMarks,false);
        moreMarks.setVisibility(GONE);
        moreMarks.setOnClickListener(v -> {
            if (choices!=null || !v.isEnabled() || v.getVisibility()!=VISIBLE) return;
            action.accept("choosing");
            String symbols=marks;
            String[] labels=new String[symbols.length()];
            for (int i=0;i<labels.length;i++) labels[i]=symbols.charAt(i)+"    "+Punctuation.label(symbols.charAt(i));
            focusKey=v;
            dialog("Знаки препинания",labels,i->action.accept(symbols.substring(i,i+1)));
        });
        space = key("space", "Пробел, проведите в сторону для перемещения курсора");
        cursor = new CursorGesture(space, delta -> action.accept("cursor:"+delta));
        cursor.onHold(()->!terminal && main.isEnabled() && "start".equals(mainKey) && choices==null,action);
        ImageView del = iconView(false);
        icon(del,"backspace","Удалить символ","backspace");
        eraser = new EraseGesture(del,this::showErase,n -> action.accept("erase:"+n));
        addKey(del,false);
        ImageView enter = iconView(false);
        icon(enter,"enter","Новая строка","newline");
        enter.setTooltipText("Перенос строки");
        addKey(enter,false);
        fieldAction=line("",13,onAccent(c),true);
        fieldAction.setGravity(Gravity.CENTER);
        fieldAction.setBackground(new android.graphics.drawable.InsetDrawable(
            ripple(c,accent,13),d(2),d(3),d(2),d(3)));
        fieldAction.setCompoundDrawablePadding(d(3));
        fieldAction.setPadding(d(6),0,d(6),0);
        fieldAction.setFocusable(true);
        fieldAction.setVisibility(GONE);
        fieldAction.setOnClickListener(v -> {
            if (!actionLabel.isEmpty() && fieldAction.getVisibility()==VISIBLE && keys.getVisibility()==VISIBLE
                    && choices==null && !"review".equals(phase)) action.accept("editorAction");
        });
        keys.addView(fieldAction,lp(108,-1,0));
        foot.addView(keys,new LayoutParams(-1,-1));
        help = label(c, "", 14, sub, false);
        help.setMaxLines(2);
        help.setEllipsize(TextUtils.TruncateAt.END);
        help.setGravity(Gravity.CENTER);
        foot.addView(help,new LayoutParams(-1,-1));
        // Preserve the same target positions before and after the key row
        // appears. Oreo scales punctuation beyond 48 dp at 200% type.
        int footerHeight=Math.max(d(48),((TextView)keys.getChildAt(0)).getLineHeight()+d(6));
        body.addView(foot,new LinearLayout.LayoutParams(-1,footerHeight));
        press.onCancelHint(armed -> {
            cancelHint = armed;
            if (armed) SessionFeedback.haptic(main,"threshold");
            help.setTextColor(armed ? palette.danger : sub);
            guidance(armed ? "Отпустите для отмены" : MicTouch.hint(main));
        });
        render("idle","","");
    }

    private final int markCount;
    private String marks;
    void refreshMarks() {
        String current = Punctuation.get(getContext());
        if (current.equals(marks)) return;
        marks = current;
        for (int i = 0; i < markCount; ++i) {
            TextView mark = (TextView)keys.getChildAt(i);
            String symbol = current.substring(i,i+1);
            mark.setText(symbol);
            mark.setContentDescription(Punctuation.label(current.charAt(i)));
            mark.setOnClickListener(t -> action.accept(symbol));
        }
    }
    private void keyBackground(View v) {
        v.setBackground(new android.graphics.drawable.InsetDrawable(
            ripple(getContext(), keyColor, 13),d(2),d(3),d(2),d(3)));
    }
    private void addKey(View v, boolean space) {
        keyBackground(v);
        keys.addView(v,lp(space ? 0 : 48,-1,space ? 1f : 0f));
    }
    // Keep the text, accessible name and cursor actions intact when using the spacebar sign.
    private CharSequence spaceWord, spaceIcon;
    private CharSequence spaceSymbol(boolean compact) {
        CharSequence cached=compact?spaceIcon:spaceWord;
        if (cached!=null) return cached;
        android.text.SpannableString label=new android.text.SpannableString("пробел");
        label.setSpan(new android.text.style.ReplacementSpan() {
            final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public int getSize(Paint p,CharSequence text,int start,int end,Paint.FontMetricsInt fm) {
                // There may be no other run of text from which to get a baseline.
                if (fm!=null) p.getFontMetricsInt(fm);
                int middle=compact?d(16):(int)Math.ceil(p.measureText("пробел"));
                return middle+2*d(11);
            }
            @Override public void draw(Canvas c,CharSequence text,int start,int end,float x,
                                       int top,int y,int bottom,Paint p) {
                float middle=(top+bottom)*.5f;
                float right=x+getSize(p,text,start,end,null);
                stroke.setColor(p.getColor());
                stroke.setStrokeWidth(d(1.5f));
                stroke.setStrokeCap(Paint.Cap.ROUND);
                // Keep the gesture visible even when the word becomes a spacebar icon.
                for (int side=-1;side<=1;side+=2) {
                    float tip=side<0?x+d(2):right-d(2);
                    float tail=tip-side*d(4);
                    c.drawLine(tail,middle-d(4),tip,middle,stroke);
                    c.drawLine(tip,middle,tail,middle+d(4),stroke);
                }
                if (!compact) {
                    c.drawText("пробел",x+d(11),y,p);
                    return;
                }
                float bar=middle+d(3);
                c.drawLine(x+d(11),bar,right-d(11),bar,stroke);
                c.drawLine(x+d(11),bar,x+d(11),bar-d(6),stroke);
                c.drawLine(right-d(11),bar,right-d(11),bar-d(6),stroke);
            }
        },0,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (compact) spaceIcon=label; else spaceWord=label;
        return label;
    }
    private TextView key(String event, String desc) {
        boolean space = event.equals("space");
        TextView v = line(space ? "пробел" : event, space ? 14 : 21, ink, false);
        v.setGravity(Gravity.CENTER);
        v.setContentDescription(desc);
        v.setFocusable(true);
        v.setOnClickListener(t -> action.accept(event));
        addKey(v, space);
        return v;
    }
    private void stopRepeat() {
        eraser.reset();
        cursor.reset();
    }
    private void helpAfterLock() {
        if ("listening".equals(phase)) guidance("Запись закреплена · нажмите для завершения");
        main.announceForAccessibility("Запись закреплена, отпустите палец");
    }

    private CharSequence beforeErase;
    private final android.text.style.BackgroundColorSpan eraseColor =
        new android.text.style.BackgroundColorSpan(0x66ed714d);
    private void showErase(int amount) {
        if (transcript.getText() instanceof android.text.Spannable display) {
            display.removeSpan(eraseColor);
            if (amount!=0 && "review".equals(phase)) {
                int end=Math.min(display.length(),transcript.caret<0?display.length():transcript.caret);
                int start;
                if (transcript.selected()) {
                    start=Math.min(end,transcript.fixed);
                    end=Math.max(end,transcript.fixed);
                } else start=EraseGesture.start(display.toString(),end,amount);
                if (end>start) display.setSpan(eraseColor,start,end,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (amount==0) {
            if (beforeErase!=null) meta.setText(beforeErase);
            beforeErase=null;
        } else {
            if (beforeErase==null) beforeErase=meta.getText();
            meta.setText(transcript.selected()?"Удалить выделение · вверх для отмены"
                :"Удалить "+(amount<0?"слов":"символов")+" — "+Math.abs(amount)+" · вверх для отмены");
        }
    }

    // Recompute from the actual IME bounds, including split screen and side insets.
    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int available=MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight();
        if (available>0 && available!=layoutWidth) {
            layoutWidth=available;
            Context c=getContext();
            Configuration config=getResources().getConfiguration();
            android.content.SharedPreferences prefs=Prefs.get(c);
            int side=prefs.getInt("panelSide",0);
            int bodyWidth=Math.min(available,d(side==0?780:374));
            LayoutParams params=(LayoutParams)body.getLayoutParams();
            params.width=bodyWidth;
            params.gravity=side==1?Gravity.LEFT:side==2?Gravity.RIGHT:Gravity.CENTER_HORIZONTAL;
            boolean landscape=config.orientation==Configuration.ORIENTATION_LANDSCAPE;
            int preset=prefs.getInt(landscape?"panelLandscape":"panelPortrait",0);
            boolean compact=preset==1 || preset==0 && (hardware || config.screenHeightDp<640);
            boolean wide=bodyWidth>=d(510) && (landscape || hardware || config.smallestScreenWidthDp>=600 || available>=d(800));
            float scale=1f+.15f*Math.max(0,Math.min(2,prefs.getInt("panelScale",0)));
            transcript.setTextSize((compact ? 17 : 19)*scale);
            meta.setTextSize(14*scale);
            int metaHeight=Math.max(d(21),meta.getLineHeight()+d(2));
            meta.getLayoutParams().height=metaHeight;
            int cardHeight=preset==3?156:compact?90:114;
            cardHeight+=Math.min(52,Math.round(54*Math.max(0,scale*config.fontScale-1)));
            // At least one complete line, even with both the OS and panel text enlarged.
            int padding=card.getPaddingTop()+card.getPaddingBottom()+strip.getLayoutParams().height;
            int minHeight=metaHeight+padding+Math.max(d(48),transcript.getLineHeight()+d(4));
            cardHeight=Math.max(cardHeight,(int)Math.ceil(minHeight/getResources().getDisplayMetrics().density));
            middle.setOrientation(wide?HORIZONTAL:VERTICAL);
            card.setLayoutParams(lp(wide?0:-1,cardHeight,wide?1:0));
            // Follow the tail in complete rows. Keep any leftover pixels below
            // the text, clear of the header and the progress strip.
            int rowSpace=card.getLayoutParams().height-metaHeight-padding;
            int line=Math.max(1,transcript.getLineHeight());
            int extra=Math.round(transcript.getLineSpacingExtra());
            // Reserve partial-line pixels inside the touch target. An outer
            // margin cut the interactive height to 41 dp on the Tab S4.
            int remainder=rowSpace+extra>=line ? (rowSpace+extra)%line : 0;
            transcript.setPadding(0,0,0,remainder);
            int halfWidth=Math.round(bodyWidth/(2f*getResources().getDisplayMetrics().density));
            controls.setLayoutParams(lp(wide?Math.min(308,halfWidth):-1,compact?76:94,0));
            cardRoom=bodyWidth-(wide?controls.getLayoutParams().width:0)
                -card.getPaddingLeft()-card.getPaddingRight()-d(2);
            hintRoom=rowSpace-remainder;
            fitReviewTip(cardRoom);
            fitHint();
            if ("idle".equals(phase) || "copy".equals(phase) || "blocked".equals(phase)) {
                CharSequence raw=meta.getContentDescription();
                fitCardLabel((raw==null?meta.getText():raw).toString());
            }
            int inset=d(wide?8:bodyWidth>=d(335)?24:8);
            // Leave all four actions touchable in a 240 dp split window,
            // including the tablet's wider outer margins.
            if (!wide) inset=Math.min(inset,Math.max(0,(bodyWidth-3*d(48)-d(64))/2));
            controls.setPadding(inset,0,inset,0);
            help.setTextSize(14*scale);
            // The footer is shared with the key row. A partly visible
            // second line is worse than a shorter, single-line instruction.
            help.setMaxLines(help.getLineHeight()*2>d(48)?1:2);
            fitGuidance(bodyWidth);
            int spaceText=(int)Math.ceil(space.getPaint().measureText("пробел"))+d(8);
            int actionText=fieldAction.getVisibility()==VISIBLE
                ? (int)Math.ceil(fieldAction.getPaint().measureText(actionLabel))+d(38) : 0;
            DictationPresentation.KeyRow footer=new DictationPresentation.KeyRow(
                bodyWidth,d(48),terminal?0:markCount,spaceText,actionText,d(112));
            if (footer.action>0) {
                boolean compactAction=footer.action==d(48);
                fieldAction.getLayoutParams().width=footer.action;
                fieldAction.setText(compactAction?"":actionLabel);
                fieldAction.setPaddingRelative(compactAction?d(13):d(6),0,d(6),0);
            }
            for(int i=0;i<keys.getChildCount();i++) {
                View key=keys.getChildAt(i);
                if(key!=space && key!=fieldAction) key.getLayoutParams().width=footer.key;
            }
            moreMarks.setVisibility(footer.menu?VISIBLE:GONE);
            for(int i=0;i<markCount;i++) keys.getChildAt(i).setVisibility(i<footer.marks?VISIBLE:GONE);
            cursor.spaceLabel(spaceSymbol(spaceText+2*d(11)>footer.space));
            int languageWidth=Math.max(d(72),Math.min(d(228),Math.round(bodyWidth*.40f)));
            int statusWidth=Math.max(d(78),Math.round(bodyWidth*.32f));
            int historyWidth=(undoEdit.getVisibility()==VISIBLE?d(48):0)+(redoEdit.getVisibility()==VISIBLE?d(48):0);
            headerRoom=bodyWidth-d(16)-historyWidth-(settings.getVisibility()==VISIBLE?d(48):0);
            fitStatus();
            if(historyWidth>0 || "review".equals(phase)) {
                int room=bodyWidth-2*d(8)-historyWidth-(settings.getVisibility()==VISIBLE?d(48):0);
                if ("review".equals(phase)) {
                    // The status has priority over the passive language label.
                    // Give enlarged type the space released by the missing timer.
                    int title=(int)Math.ceil(android.text.Layout.getDesiredWidth(status.getText(),status.getPaint()))
                        +status.getPaddingLeft()+status.getPaddingRight()+d(2);
                    statusWidth=Math.max(statusWidth,title);
                }
                statusWidth=Math.min(statusWidth,Math.max(0,room-(language.isEnabled()?d(48):0)));
                languageWidth=Math.min(languageWidth,room-statusWidth);
            }
            if (timer.isClickable()) {
                // Leave the timer a real target. Shrink the passive language before the pause controls.
                int target=Math.max(d(48),(int)Math.ceil(timer.getPaint().measureText("−0:00"))+d(4));
                int room=bodyWidth-d(16)-historyWidth-target;
                int minimum=language.isEnabled()?d(48):0;
                int title=(int)Math.ceil(android.text.Layout.getDesiredWidth(status.getText(),status.getPaint()))
                    +status.getPaddingLeft()+status.getPaddingRight()+d(2);
                statusWidth=Math.min(Math.max(statusWidth,title),Math.max(0,room-minimum));
                languageWidth=Math.min(languageWidth,Math.max(minimum,room-statusWidth));
            }
            if (!timer.isClickable() && historyWidth==0 && !"review".equals(phase)) {
                int room=bodyWidth-d(16)-(settings.getVisibility()==VISIBLE?d(48):0);
                int title=(int)Math.ceil(android.text.Layout.getDesiredWidth(status.getText(),status.getPaint()))
                    +status.getPaddingLeft()+status.getPaddingRight()+d(2);
                statusWidth=Math.min(title,Math.max(0,room-(language.isEnabled()?d(48):0)));
                languageWidth=Math.min(languageWidth,Math.max(0,room-statusWidth));
            }
            // On a large text scale keep the whole recording state and the
            // actual language code. Retain the full spoken label at all sizes.
            String visibleLanguage=fullLanguage;
            int arrowSpace=language.isEnabled()?d(21):0;
            int textRoom=languageWidth-d(24);
            if (language.getPaint().measureText(visibleLanguage)>textRoom-arrowSpace)
                visibleLanguage=correction!=null ? Prefs.displayCode(correction)
                    : primary.isEmpty()?Prefs.displayCode(mode):primary;
            int labelWidth=(int)Math.ceil(language.getPaint().measureText(visibleLanguage));
            boolean arrow=language.isEnabled() && labelWidth<=textRoom-arrowSpace;
            boolean tightLabel=labelWidth>textRoom;
            if (labelWidth>languageWidth-d(12)) visibleLanguage="";
            // The action must never turn into a blank pill. Preserve a visible
            // language mark even when the code does not fit enlarged type.
            boolean symbol=visibleLanguage.isEmpty() && language.isEnabled();
            language.setPadding(d(symbol?12:tightLabel?5:12),0,d(symbol?12:tightLabel?5:10),0);
            language.setCompoundDrawablePadding(arrow?d(5):0);
            Drawable marker=symbol?new LineIcon("languages",accent,d(24))
                : arrow?new LineIcon("down",accent,d(16)):null;
            boolean markLeft=symbol || getLayoutDirection()==LAYOUT_DIRECTION_RTL;
            language.setCompoundDrawablesWithIntrinsicBounds(markLeft?marker:null,null,markLeft?null:marker,null);
            if (!TextUtils.equals(language.getText(),visibleLanguage)) language.setText(visibleLanguage);
            language.setMinimumWidth(language.isEnabled()?d(48):0);
            language.setVisibility(suggestion!=null || "blocked".equals(phase) || !language.isEnabled() &&
                (languageWidth<d(48) || visibleLanguage.isEmpty())?GONE:VISIBLE);
            if(suggestion!=null) measureSuggestion(bodyWidth-historyWidth-d(8));
            language.setMaxWidth(Math.max(0,languageWidth));
            status.setMaxWidth(statusWidth);
        }
        super.onMeasure(widthSpec,heightSpec);
    }
    @Override protected void onDetachedFromWindow() {
        Prefs.get(getContext()).unregisterOnSharedPreferenceChangeListener(appearanceObserver);
        stopRepeat();
        press.reset();
        focusKey=null;
        closeChoices();
        super.onDetachedFromWindow();
    }
    public boolean closeChoices() {
        if (choices == null) return false;
        markChoice(false);
        removeView(choices);
        choices = null;
        choiceList = null;
        choiceScroll = null;
        sessionOnly = null;
        choiceBack=null;
        reviewMenuOpen=false;
        body.setVisibility(VISIBLE);
        View origin=choiceOrigin;
        choiceOrigin=null;
        if (origin!=null && origin.isEnabled() && origin.getVisibility()==VISIBLE) {
            if (hardware) focusKey=origin;
            origin.post(()-> {
                if (choices!=null || !origin.isShown() || !origin.isEnabled()) return;
                android.view.accessibility.AccessibilityManager manager=
                    getContext().getSystemService(android.view.accessibility.AccessibilityManager.class);
                if (manager!=null && manager.isTouchExplorationEnabled())
                    origin.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,null);
            });
        }
        invalidate();
        return true;
    }
    private boolean imeChoices, temporaryMode, deferPreview;

    void deferredPreview(boolean deferred) { deferPreview=deferred; }

    private android.widget.CheckBox sessionOnly;
    void imeLanguage(String mode,String detected,boolean once) {
        imeChoices=true;
        temporaryMode=once;
        language(mode,detected);
    }
    private void showChoices() { showChoices(null,temporaryMode); }

    private TextView languageChoice(String name, int size, int color, boolean bold) {
        TextView item=label(getContext(),name,size,color,bold);
        item.setMinHeight(d(48));
        item.setPadding(d(16),d(8),d(16),d(8));
        item.setCompoundDrawablePadding(d(8));
        return item;
    }

    // null selects the normal menu. An empty first language opens the
    // pair builder, a selected one narrows the available second languages.
    private void showChoices(String first,boolean temporary) {
        if (choices != null || !language.isEnabled()) return;
        // A tap on the language selector also cancels a pending microphone launch.
        action.accept("choosing");
        choiceOrigin=language;
        focusKey=null;
        stopRepeat();
        Context c = getContext();
        LinkedHashSet<String> modes = new LinkedHashSet<>();
        boolean revise = "paused".equals(phase);
        Languages.Pack pack = revise ? null : ModelRoute.resolve(c,ModelRoute.KEYBOARD,mode);
        if(first!=null) {
            if(revise || !imeChoices || pack==null) return;
            modes.addAll(LanguagePair.options(pack,first));
            if(modes.isEmpty()) return;
        } else if (revise) {
            modes.add("");
            modes.addAll(correctionOptions);
        } else if (pack != null) {
            if (pack.builtin()) modes.add("auto");
            String group = ModelRoute.group(c,ModelRoute.KEYBOARD,pack);
            if (group != null && !"auto-all".equals(group) && pack.codes.containsAll(Languages.choices(group))) modes.add(group);
            if (pack.builtin()) modes.addAll(Languages.choices("auto-all"));
            else modes.addAll(pack.codes);
            if (pack.builtin()) modes.add("auto-all");
        }
        if (!revise && first==null) modes.add(mode);
        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(VERTICAL);
        LinearLayout head = row();
        TextView title = label(c,first!=null ? (first.isEmpty()?"Первый язык":"Второй язык")
            : revise ? "Язык проверки" : "Язык диктовки",17,ink,true);
        title.setPaddingRelative(d(14),0,0,0);
        title.setMinHeight(d(48));
        if (android.os.Build.VERSION.SDK_INT>=28) title.setAccessibilityHeading(true);
        head.addView(title,lp(0,-2,1));
        ImageView close = iconView(false);
        close.setContentDescription(first==null?"Закрыть список языков":"Назад");
        close.setImageDrawable(new LineIcon(first==null?"cross":"back",ink,d(24)));
        close.setOnClickListener(v -> { if(choices==sheet) backChoices(); });
        head.addView(close,lp(48,48,0));
        sheet.addView(head);
        ScrollView scroll = new ScrollView(c);
        LinearLayout list = new LinearLayout(c);
        list.setOrientation(VERTICAL);
        list.setBackground(shape(surface,21,c));
        choiceList = list;
        choiceScroll = scroll;
        choiceIndex = 0;
        for (String code : modes) {
            boolean active = revise ? code.equals(correction == null ? "" : correction) : mode.equals(code);
            String name = first!=null ? LanguagePair.label(first,code)
                : code.isEmpty() ? "Как при запуске · "+Prefs.title(mode) : Prefs.title(code);
            TextView v = languageChoice(name,16,active ? accent : ink,active);
            numberChoice(v,list.getChildCount());
            v.setBackground(ripple(c,Color.TRANSPARENT,16));
            v.setFocusable(true);
            v.setSelected(active);
            if (active) choiceIndex = list.getChildCount();
            if (active) v.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,new LineIcon("check",accent,d(22)),null);
            v.setOnClickListener(view -> {
                if(choiceList!=list) return;
                boolean once=sessionOnly!=null && sessionOnly.isChecked();
                closeChoices();
                if(first!=null && first.isEmpty()) showChoices(code,once);
                else action.accept((revise ? "refine:" : once ? "once:" : "choose:")+code);
            });
            list.addView(v,lp(-1,-2,0));
        }
        TextView all = revise ? label(c,"Только для этой записи",13,sub,false)
                              : languageChoice("Все языки и модели",15,accent,true);
        all.setGravity(Gravity.CENTER);
        if (!revise && first==null) {
            if(imeChoices && !LanguagePair.options(pack,"").isEmpty()) {
                TextView pairs=languageChoice("Пара языков…",16,accent,true);
                numberChoice(pairs,list.getChildCount());
                pairs.setBackground(ripple(c,Color.TRANSPARENT,16));
                pairs.setFocusable(true);
                pairs.setOnClickListener(v->{
                    if(choiceList!=list) return;
                    boolean once=sessionOnly!=null && sessionOnly.isChecked();
                    closeChoices();
                    showChoices("",once);
                });
                list.addView(pairs,lp(-1,-2,0));
            }
            all.setBackground(ripple(c,Color.TRANSPARENT,18));
            all.setFocusable(true);
            numberChoice(all,list.getChildCount());
            all.setOnClickListener(v -> {
                if(choiceList!=list) return;
                closeChoices();
                action.accept("languages");
            });
            list.addView(all,lp(-1,-2,0));
        }
        scroll.addView(list);
        sheet.addView(scroll,lp(-1,0,1));
        if (revise) {
            all.setMinHeight(d(32));
            sheet.addView(all,lp(-1,-2,0));
        }
        else if (imeChoices) {
            sessionOnly=new android.widget.CheckBox(c);
            sessionOnly.setFocusable(false);
            sessionOnly.setText(hardware ? "На одну запись · Ctrl+Enter" : "На одну запись");
            sessionOnly.setTextColor(ink);
            sessionOnly.setTextSize(14);
            sessionOnly.setButtonTintList(android.content.res.ColorStateList.valueOf(accent));
            sessionOnly.setChecked(temporary);
            if(first!=null) {
                CheckBox box=sessionOnly;
                choiceBack=()->showChoices(first.isEmpty()?null:"",box.isChecked());
            }
            sessionOnly.setMinHeight(d(48));
            sheet.addView(sessionOnly,lp(-1,-2,0));
        }
        choices = sheet;
        markChoice(hardware);
        body.setVisibility(INVISIBLE);
        addView(sheet,new LayoutParams(-1,-1));
        title.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        list.post(()->{
            if (choiceList!=list || list.getChildCount()==0) return;
            View current=list.getChildAt(choiceIndex);
            current.requestRectangleOnScreen(new Rect(0,0,current.getWidth(),current.getHeight()));
        });
    }
    public void language(String mode, String detected) {
        this.mode = mode == null ? "auto" : mode;
        primary = TextUtils.isEmpty(detected) ? "" : Prefs.displayCode(detected);
        updateLanguage();
    }
    void passSettings(FinalPass options) {
        passSummary=options==null?null:options.summary();
    }
    void correction(Engine engine) {
        passSettings(engine==null?null:engine.pausedOptions());
        correctionOptions = engine == null ? java.util.Collections.emptyList() : engine.correctionOptions();
        correction = engine == null ? null : engine.refinementLanguage();
    }
    private void updateLanguage() {
        boolean auto = Prefs.automatic(mode);
        String label = !auto ? Prefs.displayCode(mode) : !primary.isEmpty() ? "Авто · "+primary : Prefs.title(mode);
        boolean revise = "paused".equals(phase) && correctionOptions.size() > 1;
        if (correction != null || revise)
            label = "Проверка · "+Prefs.displayCode(correction == null ? mode : correction);
        String description=correction != null || revise
            ? "Язык проверки "+Prefs.title(correction == null ? mode : correction)+", только для этой записи"
            : "Язык диктовки "+Prefs.title(mode) + (primary.isEmpty() ? "" : ", распознан "+primary);
        if (temporaryMode && !revise && correction==null) {
            label="1× · "+label;
            description+=", на одну запись";
        }
        if (!fullLanguage.equals(label)) {
            fullLanguage=label;
            language.setText(label);
            layoutWidth=-1;
            requestLayout();
        }
        if (!TextUtils.equals(language.getContentDescription(),description)) language.setContentDescription(description);
    }
    public void stable(int end) { stable = end; }
    public void canUndo(boolean enabled) {
        editHistory(enabled,false,false);
    }
    private ImageView historyKey(String event) {
        ImageView key=iconView(false);
        key.setVisibility(GONE);
        key.setTag(event);
        key.setImageDrawable(new LineIcon(event,ink,d(24)));
        key.setOnClickListener(v->{
            if(choices==null && v.getVisibility()==VISIBLE && v.isEnabled()) action.accept(event);
        });
        return key;
    }
    private void historyLabel(ImageView key,String label) {
        if(TextUtils.equals(key.getContentDescription(),label)) return;
        if(focusKey==key) focusKey=null;
        key.setContentDescription(label);
        key.setTooltipText(label);
        key.setVisibility(label==null?GONE:VISIBLE);
        layoutWidth=-1;
    }
    void editHistory(boolean canUndo,boolean canRedo,boolean review) {
        boolean idle="done".equals(phase) || "idle".equals(phase);
        boolean draft=review && "review".equals(phase);
        undo=idle && !review && canUndo;
        redo=idle && !review && canRedo;
        historyLabel(undoEdit,draft && canUndo?"Отменить правку":undo && redo?"Отменить вставку":null);
        historyLabel(redoEdit,draft && canRedo?"Повторить правку":null);
        if(idle) idleRight();
    }
    private void idleRight() {
        if (redo) icon(right,"redo","Повторить вставку","redo");
        else if (undo) icon(right,"undo","Отменить вставку","undo");
        else icon(right,"globe","Сменить клавиатуру","picker");
    }
    public void progress(String label) { progress(label,-1); }
    public void progress(String label, float value) {
        if (!"refining".equals(phase)) return;
        main.progress(value);
        String caption=label;
        if (value>=0 && meta.getWidth()>0 && meta.getPaint().measureText(label)>meta.getWidth()-d(2))
            caption="Проверка "+Math.round(value*100)+"%";
        if (detail.isEmpty()) {
            if (!TextUtils.equals(meta.getText(),caption)) meta.setText(caption);
        } else if (!instruction.equals(caption)) guidance(caption);
        strip.progress(value);
    }
    public void level(float normalized,long elapsedMs) {
        if (!"listening".equals(phase)) return;
        main.level(normalized);
        boolean announced=clock.announce();
        if(!clock.advance(elapsedMs)) return;
        updateClock();
        if(!announced && clock.announce())
            timer.announceForAccessibility("До конца записи "+clock.untilEnd());
    }
    private boolean pressActive() {
        return press.held() || cursor.held();
    }
    private void updateClock() {
        timer.setText(clock.display());
        timer.setTextColor(clock.warning()?palette.warning:accent);
        // The example follows a short script, independent of the recording limit.
        timer.setContentDescription(example ? "Прошло "+clock.display() : clock.description());
        if(!example && !TextUtils.equals(timer.getTooltipText(),clock.action())) timer.setTooltipText(clock.action());
    }
    public void silence(float value) {
        if (!"listening".equals(phase) || press.held() || cursor.held()) return;
        boolean before=strip.counting();
        boolean quiet=strip.quiet(Prefs.silence(getContext()),value);
        if (before!=quiet) guidance(quiet ? SpeechProgressView.QUIET_HINT :
            replacingVoice ? "Крестик — отменить замену" : locked
            ? "Запись закреплена · нажмите для завершения" : listenHint());
    }
    public void render(String state, String text, String detail) {
        if (text == null) text = "";
        boolean changed = !phase.equals(state);
        if(reviewMenuOpen && !text.contentEquals(transcript.getText())) closeChoices();
        if(suggestion!=null && (changed || !text.contentEquals(transcript.getText()))) clearSuggestion();
        boolean pauseWithDialog=choices!=null && "paused".equals(state) && "listening".equals(phase);
        if(changed) {
            // A new state can change the timer, title and language action at
            // the same window width. Recompute the header before painting.
            layoutWidth=-1;
            editHistory(false,false,false);
        }
        phase = state;
        this.detail = detail == null ? "" : detail;
        boolean listen = "listening".equals(state), paused = "paused".equals(state);
        boolean busy = "loading".equals(state) || "refining".equals(state);
        boolean review = "review".equals(state), copy = "copy".equals(state);
        if (!review) offerVoiceReplacement(false);
        boolean blocked = "blocked".equals(state);
        boolean active = listen || paused || busy || review || copy;
        repeats=review && ReviewRepeat.available(text);
        if (changed) {
            caseAvailable=pairsAvailable=matches=batch=matchHint=false;
            lineActions=0;
            reviewGuide=accentHint="";
            eraser.reset();
            if (!cursor.held() || !(listen || paused || "loading".equals(state))) cursor.reset();
            if (!listen && !paused && !"loading".equals(state)) locked=false;
            if (!pauseWithDialog) closeChoices();
            focusKey=null;
            if (!listen && !paused && !"loading".equals(state) && press.held()) press.reset();
            boolean interactiveClock=!example && (paused || listen);
            timer.setClickable(interactiveClock);
            timer.setFocusable(interactiveClock);
            timer.setBackground(interactiveClock ? ripple(getContext(),Color.TRANSPARENT,16) : null);
            if (!paused && !listen) {
                clock.clear();
                timer.setText("");
                timer.setTextColor(sub);
                timer.setTooltipText(null);
                timer.setContentDescription(null);
            } else if(!clock.started()) {
                clock.advance(0);
                updateClock();
            }
            if ("loading".equals(state) || "idle".equals(state)) transcript.resetScroll();
            strip.reset();
            main.progress(-1);
            language.setEnabled(!active && !blocked || paused && correctionOptions.size() > 1);
            updateLanguage();
            settings.setVisibility(active ? GONE : VISIBLE);
            stateDot();
            String cancelLabel=replacingVoice ? "Отменить замену" : example ? "Отменить пример" : "Отменить диктовку";
            icon(left, active ? "cross" : "keyboard", active ? cancelLabel : returnLabel,
                active ? "cancel" : "keyboard");
            right.setVisibility(!active || listen || paused ? VISIBLE : INVISIBLE);
            if (paused) icon(right,"play","Продолжить","resume");
            else if (listen) icon(right,"pause","Пауза","pause");
            else if (!active) idleRight();
        }
        boolean rawCursor=blocked && terminal;
        boolean keysVisible=(!active && !blocked && !"permission".equals(state)) || review || rawCursor || cursor.held();
        keys.setVisibility(keysVisible ? VISIBLE : GONE);
        help.setVisibility(keysVisible ? GONE : VISIBLE);
        if (layoutWidth<0 || changed) {
            for (int i=0;i<keys.getChildCount();i++) {
                View key=keys.getChildAt(i);
                if (key==space) continue;
                key.setEnabled(!cursor.held() && !rawCursor);
                if (key!=fieldAction && key!=moreMarks && i>=markCount) key.setVisibility(rawCursor?GONE:VISIBLE);
            }
            if (!cursor.held()) {
                cursor.terminal(rawCursor);
                space.setContentDescription(rawCursor?"Переместить курсор в терминале":
                    "Пробел, проведите в сторону для перемещения курсора");
            }
        }
        configureMenus(active,paused,review,copy,blocked);
        int commandVisible=keysVisible && !active && !blocked && !actionLabel.isEmpty()?VISIBLE:GONE;
        if (fieldAction.getVisibility()!=commandVisible) {
            layoutWidth=-1;
            if (focusKey==fieldAction) focusKey=null;
            fieldAction.setVisibility(commandVisible);
        }
        String caption = privateMode ? "Приватно" : "Диктовка", subtitle = privateMode ? "Только эта запись" : "Голосовой ввод", hint = "Коснитесь микрофона или удерживайте его, пока говорите.";
        String label = "Начать диктовку", guidance = "";
        mainKey = "start";
        switch (state) {
            case "loading":
                caption = "Подготовка"; subtitle = "На устройстве"; hint = "Готовлю микрофон…";
                label = "Готовлю запись";
                guidance = "Говорите, когда появится «Слушаю»"; break;
            case "listening": case "paused":
                caption = paused ? "Пауза" : "Слушаю";
                subtitle = paused ? "Запись на паузе" : text.isEmpty() ? "Говорите" : "Черновик";
                hint = deferPreview ? "Текст появится после записи"
                    : paused ? "Продолжите запись или завершите её" : "Здесь появится текст…";
                guidance = press.held() ? MicTouch.hint(main) :
                    paused ? (language.isEnabled() ? "Можно сменить язык проверки" : "Продолжите запись или завершите её")
                           : listenHint();
                mainKey = "stop"; label = "Завершить диктовку"; break;
            case "refining":
                caption = "Проверяю"; subtitle = "Вся запись";
                label = "Проверяю текст";
                hint = "Проверяю всю запись…"; guidance = "Ещё раз распознаю всю запись"; break;
            case "review":
                caption = "Проверка"; subtitle = hardware ? "Shift + стрелки · выделить текст" : touchReview;
                guidance = hardware ? "Shift + стрелки · выделить текст" : "Дважды коснитесь слова, чтобы выделить";
                hint = "Нет текста для вставки"; label = "Вставить текст"; mainKey = "accept"; break;
            case "copy":
                caption = "Черновик"; subtitle = "Не удалось подтвердить вставку";
                guidance = "Нажмите в центре, чтобы скопировать весь текст";
                label = "Скопировать текст"; mainKey = "copy"; break;
            case "done": caption = "Готово"; subtitle = "Вставлено"; break;
            case "blocked":
                caption = "Защищённое поле"; subtitle = "Микрофон отключён";
                label = "Открыть клавиатуру"; mainKey = "keyboard"; guidance = "Вернитесь к клавиатуре"; break;
            case "permission":
                caption = "Микрофон"; subtitle = "Нет доступа"; hint = "Разрешите запись";
                label = "Разрешить микрофон"; mainKey = "permission"; guidance = "Нажмите на микрофон для настройки"; break;
            case "error": caption = "Повторить"; subtitle = "Запись завершена"; break;
        }
        int width = getResources().getConfiguration().screenWidthDp;
        if (example) {
            if ("idle".equals(state)) {
                caption="Готово";
                hint=label="Повторить пример";
            } else if (listen || paused) {
                caption=paused ? "Пауза" : "Пример";
                label="Завершить пример";
                if (paused) guidance=hint="Продолжите пример или завершите его";
            }
        }
        if (replacingVoice && (listen || paused)) {
            label = "Завершить замену";
            if (listen) {
                if (!deferPreview) hint = "Скажите новое слово или фразу";
                guidance = "Крестик — отменить замену";
            }
        }
        if (review && hardware && width < 580) subtitle = "Enter — вставить";
        boolean lineBreak=review && ("\n".equals(text) || "\n\n".equals(text));
        if (rawCursor) {
            caption="Курсор";
            subtitle="Стрелки без чтения текста";
            text="Проведите по полосе внизу, чтобы сдвинуть курсор.";
        }
        if (hardware && "idle".equals(state)) subtitle="Tab — клавиши · Enter — выбор · Esc — выход";
        fullStatus=caption;
        fitStatus();
        if (review)
            timer.setText(hardware && width>=580 ? "Enter — вставить · Esc — отменить" : "");
        if (!cancelHint && (changed || !listen && !"refining".equals(state)))
            guidance(locked && listen ? "Запись закреплена · нажмите для завершения" : guidance);
        if (changed || !"refining".equals(state)) {
            String description=this.detail.isEmpty()?subtitle:this.detail;
            if (lineBreak) description=(text.length()==1?"Новая строка":"Новый абзац")+" · "+description;
            if(review) {
                reviewGuide=description;
                if(!accentHint.isEmpty()) description=accentHint;
            }
            fitCardLabel(description);
        }
        if (!fullHint.equals(hint)) {
            fullHint=hint;
            fitHint();
        }
        transcript.render(text,stable,listen || paused || busy);
        if (!review) transcript.caret = transcript.fixed = -1;
        String command=busy ? caption : label;
        if (!TextUtils.equals(main.getContentDescription(),command)) main.setContentDescription(command);
        main.setEnabled(press.held() || (!busy && (!review || lineBreak || !text.trim().isEmpty())));
        main.state(state,press.held() || cursor.held());
    }
    // Review is still part of the IME. It must not open another keyboard or take
    // input focus away from the editor that owns the pending replacement.
    boolean reviewPage(ReviewCaret.Range range,String draft,boolean down,boolean extend) {
        if(!"review".equals(phase) || choosing() || !draft.contentEquals(transcript.getText())) return false;
        int height=transcript.getHeight()-transcript.getCompoundPaddingTop()-transcript.getCompoundPaddingBottom();
        return range.page(draft,transcript.getLayout(),height,down,extend);
    }

    public void reviewCursor(int pos) {
        reviewCursor(pos,pos);
    }
    void matchSelected(int number,int total) {
        if(!"review".equals(phase) || !transcript.selected()) return;
        focusKey=null;
        matchHint=true;
        String position="Совпадение "+number+" из "+total;
        if(beforeErase==null) meta.setText(position);
        transcript.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED);
        transcript.announceForAccessibility(position);
        invalidate();
    }

    void reviewCursor(int pos,int anchor) {
        if(matchHint && "review".equals(phase) && beforeErase==null)
            meta.setText(accentHint.isEmpty()?reviewGuide:accentHint);
        matchHint=false;
        if(pos!=transcript.caret || anchor!=transcript.fixed) {
            if(reviewMenuOpen) closeChoices();
            if(suggestion!=null) clearSuggestion();
        }
        transcript.caret = pos < 0 ? transcript.length() : Math.min(pos,transcript.length());
        transcript.fixed = anchor < 0 ? transcript.caret : Math.min(anchor,transcript.length());
        transcript.requestCaretReveal();
    }

    void differenceSelected(int number,int total) {
        if(suggestion==null || !"review".equals(phase) || !transcript.selected()) return;
        // A menu closes onto its origin. Make the next Tab reach the local
        // suggestion instead of activating another control in the old row.
        focusKey=null;
        invalidate();
        String position="Различие "+number+" из "+total;
        if(beforeErase==null) meta.setText(hardware ? number+" / "+total+" · Tab — варианты" : position);
        transcript.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED);
        transcript.announceForAccessibility(position);
    }

    // Replace the passive header only while an exact alternative exists. Keep
    // the transcript, undo keys, accept and cancel in their original positions.
    void clearSuggestion() {
        if(suggestion==null) return;
        if(focusKey==suggestion) focusKey=null;
        if("review".equals(phase) && beforeErase==null && focusKey==null)
            meta.setText(accentHint.isEmpty()?reviewGuide:accentHint);
        suggestion.setEnabled(false);
        suggestion.setOnClickListener(null);
        head.removeView(suggestion);
        suggestion=null;
        singleSuggestion=null;
        removal=false;
        directSuggestion=false;
        dot.setVisibility(VISIBLE);
        status.setVisibility(VISIBLE);
        layoutWidth=-1;
    }

    void suggestRemoval(int number,int total,int words,Runnable apply) {
        suggest(new String[]{"Убрать повтор"},ignored->apply.run());
        if(suggestion==null) return;
        removal=true;
        focusKey=null;
        String position=(words>1?"Повтор фразы ":"Повтор ")+number+" из "+total;
        if(beforeErase==null) meta.setText(position);
        transcript.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED);
        transcript.announceForAccessibility(position);
        invalidate();
    }

    void suggest(String[] parts,Consumer<String> apply) {
        clearSuggestion();
        if(parts.length==0 || !"review".equals(phase) || !transcript.selected()) return;
        dot.setVisibility(GONE);
        status.setVisibility(GONE);
        language.setVisibility(GONE);
        TextView chip=line("",14,accent,true);
        suggestion=chip;
        if(parts.length==1) singleSuggestion=parts[0];
        chip.setGravity(Gravity.CENTER);
        chip.setFocusable(true);
        chip.setMinWidth(d(48));
        chip.setBackground(new android.graphics.drawable.InsetDrawable(
            ripple(getContext(),surface,20),0,d(5),0,d(5)));
        chip.setPadding(d(12),0,d(12),0);
        chip.setOnClickListener(v->{
            if(choices!=null || suggestion!=chip || !transcript.selected()) return;
            android.text.Layout line=chip.getLayout();
            if(directSuggestion && line!=null && line.getEllipsisCount(0)==0) {
                apply.accept(parts[0]);
                return;
            }
            focusKey=chip;
            dialog(removal?"Повтор слова":"Заменить выделение",parts,i->{
                if(suggestion==chip && transcript.selected()) apply.accept(parts[i]);
            });
        });
        LinearLayout.LayoutParams slot=lp(-2,48,0);
        if(!TextUtils.isEmpty(timer.getText())) slot.setMarginEnd(d(10));
        head.addView(chip,0,slot);
        layoutWidth=-1;
    }

    private void measureSuggestion(int room) {
        TextView chip=suggestion;
        room-=((LinearLayout.LayoutParams)chip.getLayoutParams()).getMarginEnd();
        int available=room-chip.getPaddingLeft()-chip.getPaddingRight()-d(2);
        String label="Варианты";
        Drawable arrow=null;
        directSuggestion=false;
        if(singleSuggestion!=null) {
            String full=removal?singleSuggestion:"Заменить на «"+singleSuggestion+"»";
            String shortLabel=removal?"Убрать":"«"+singleSuggestion+"»";
            if(android.text.Layout.getDesiredWidth(full,chip.getPaint())<=available) {
                label=full;
                directSuggestion=true;
            } else if(android.text.Layout.getDesiredWidth(shortLabel,chip.getPaint())+d(20)<=available) {
                label=shortLabel;
                arrow=new LineIcon("go",accent,d(18));
                directSuggestion=true;
            }
        }
        if(!directSuggestion && android.text.Layout.getDesiredWidth(label,chip.getPaint())>available) label="…";
        chip.setMaxWidth(Math.max(0,room));
        chip.setCompoundDrawablePadding(d(2));
        // The replacement arrow points into the quoted value. Do not rely on
        // the font or on a second pass resolving relative drawables in an IME.
        chip.setCompoundDrawablesWithIntrinsicBounds(arrow,null,null,null);
        chip.setText(label);
        chip.setContentDescription(directSuggestion ? (removal?"Убрать повтор":"Заменить выделение на «"+singleSuggestion+"»")
            : "Варианты для выделения");
    }
    private final class PanelText extends LiveTranscriptView {
        int caret = -1, fixed = -1;
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint highlight = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path selectedText = new Path();
        private final GestureDetector taps;
        boolean selected() {
            return caret>=0 && fixed>=0 && caret!=fixed && Math.max(caret,fixed)<=length();
        }
        private boolean canSelect() {
            return reviewSelection!=null && "review".equals(phase) && choices==null && isShown();
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            if(canSelect()) ReviewAccess.describe(info,length(),fixed,caret);
        }
        @Override public boolean performAccessibilityAction(int id,android.os.Bundle args) {
            if(!ReviewAccess.handles(id)) return super.performAccessibilityAction(id,args);
            if(!canSelect()) return false;
            String displayed=getText().toString();
            ReviewCaret.Range range=ReviewAccess.selection(id,args,displayed,caret);
            if(range==null || !reviewSelection.select(DictationPanel.this,displayed,range.anchor,range.cursor))
                return false;
            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED);
            return true;
        }
        @Override public void onInitializeAccessibilityEvent(AccessibilityEvent event) {
            super.onInitializeAccessibilityEvent(event);
            if(event.getEventType()==AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
                    && canSelect() && caret>=0 && fixed>=0) {
                event.setFromIndex(Math.min(caret,fixed));
                event.setToIndex(Math.max(caret,fixed));
                event.setItemCount(length());
            }
        }
        PanelText(Context context) {
            super(context);
            stroke.setColor(accent);
            stroke.setStrokeWidth(d(2));
            taps = new GestureDetector(context,new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    int offset=getOffsetForPosition(e.getX(),e.getY());
                    if(offset>=0 && "review".equals(phase)) action.accept("wordAt:"+offset);
                    return true;
                }
                @Override public boolean onSingleTapUp(MotionEvent e) {
                    int offset = getOffsetForPosition(e.getX(),e.getY());
                    if (offset >= 0 && "review".equals(phase)) {
                        android.icu.text.BreakIterator it = android.icu.text.BreakIterator.getCharacterInstance();
                        it.setText(getText().toString());
                        if (!it.isBoundary(offset)) offset = it.preceding(offset);
                        action.accept("caret:"+Math.max(0,offset));
                    }
                    return true;
                }
            });
            taps.setIsLongpressEnabled(false);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            boolean editing = "review".equals(phase);
            if (editing) taps.onTouchEvent(e);
            return super.onTouchEvent(e) || editing;
        }
        @Override protected boolean revealCaret() {
            android.text.Layout l = getLayout();
            if (caret < 0 || l == null || caret > l.getText().length()) return false;
            int line = l.getLineForOffset(caret);
            int top = l.getLineTop(line), bottom = l.getLineBottom(line);
            int height=getHeight()-getCompoundPaddingTop()-getCompoundPaddingBottom();
            if(height<=0) return false;
            if (top < getScrollY()) scrollTo(0,top);
            else if (bottom > getScrollY()+height) scrollTo(0,Math.max(0,bottom-height));
            return true;
        }
        @Override protected void onDraw(Canvas c) {
            android.text.Layout l = getLayout();
            if (l!=null && selected() && Math.max(caret,fixed)<=l.getText().length()) {
                selectedText.reset();
                l.getSelectionPath(Math.min(caret,fixed),Math.max(caret,fixed),selectedText);
                highlight.setColor(accent);
                highlight.setAlpha(66);
                c.drawPath(selectedText,highlight);
            }
            super.onDraw(c);
            if (caret < 0 || l == null || caret > l.getText().length()) return;
            int line = l.getLineForOffset(caret);
            float x = Math.min(getWidth()-d(1),Math.max(d(1),l.getPrimaryHorizontal(caret)));
            c.drawLine(x,l.getLineTop(line),x,l.getLineBottom(line),stroke);
        }
    }
    private void applyBars(WindowInsets insets, int pad) {
        if (android.os.Build.VERSION.SDK_INT < 35 || insets == null)
            return;
        int mask = WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout();
        android.graphics.Insets edges = insets.getInsetsIgnoringVisibility(mask);
        try {
            WindowInsets window = getContext()
                                      .getSystemService(android.view.WindowManager.class)
                                      .getCurrentWindowMetrics()
                                      .getWindowInsets();
            edges = android.graphics.Insets.max(edges, window.getInsetsIgnoringVisibility(mask));
        } catch (RuntimeException ignored) { /* Detached or switching displays. */
        }
        setPadding(pad + edges.left, 0, pad + edges.right, d(6) + edges.bottom);
    }

    private static final class LineIcon extends Drawable implements AppearanceUpdate.Icon {
        @Override public void recolor(AppearanceUpdate update) {
            p.setColor(update.foreground(p.getColor()));
        }

        private final String name;
        private final int size;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        LineIcon(String name, int color, int size) {
            this.name = name;
            this.size = size;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }
        @Override
        public int getIntrinsicWidth() {
            return size;
        }
        @Override
        public int getIntrinsicHeight() {
            return size;
        }
        @Override
        public void setAlpha(int alpha) {
            p.setAlpha(alpha);
        }
        @Override
        public void setColorFilter(ColorFilter filter) {
            p.setColorFilter(filter);
        }
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
        @Override
        public void draw(Canvas c) {
            c.save();
            c.translate(getBounds().left, getBounds().top);
            c.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            Path path = new Path();
            switch (name) {
                case "search":
                    c.drawCircle(10,10,6,p);
                    c.drawLine(14.5f,14.5f,20,20,p);
                    break;
                case "send":
                    path.moveTo(3,3); path.lineTo(22,12); path.lineTo(3,21);
                    path.lineTo(6,12); path.close();
                    c.drawPath(path,p);
                    c.drawLine(6,12,15,12,p);
                    break;
                case "go": case "next": case "previous":
                    if ("previous".equals(name)) c.scale(-1,1,12,12);
                    c.drawLine(3,12,17,12,p);
                    path.moveTo(11,6); path.lineTo(17,12); path.lineTo(11,18);
                    c.drawPath(path,p);
                    if (!"go".equals(name)) c.drawLine(21,5,21,19,p);
                    break;
                case "more":
                    for (int x=5;x<=19;x+=7) c.drawCircle(x,12,1,p);
                    break;
                case "compare":
                    c.drawRoundRect(3,4,21,20,3,3,p);
                    c.drawLine(12,4,12,20,p);
                    break;
                case "back":
                    c.drawLine(4,12,20,12,p);
                    c.drawLine(4,12,11,5,p);
                    c.drawLine(4,12,11,19,p);
                    break;
                case "cross":
                    c.drawLine(6,6,18,18,p); c.drawLine(18,6,6,18,p); break;
                case "languages":
                    p.setStyle(Paint.Style.FILL);
                    p.setTextSize(15);
                    p.setFakeBoldText(true);
                    c.drawText("A",1,14,p);
                    c.drawText("Я",12,22,p);
                    break;
                case "down":
                    path.moveTo(6,9); path.lineTo(12,15); path.lineTo(18,9);
                    c.drawPath(path,p); break;
                case "logo":
                    c.drawCircle(12, 12, 10.3f, p);
                    c.drawRoundRect(9.7f, 6, 14.3f, 14, 2.3f, 2.3f, p);
                    c.drawArc(7.5f, 9.5f, 16.5f, 17.5f, 0, 180, false, p);
                    c.drawLine(12, 17.5f, 12, 19.5f, p);
                    break;
                case "mic":
                    c.drawRoundRect(9, 3, 15, 15, 3, 3, p);
                    c.drawArc(6, 8, 18, 19, 0, 180, false, p);
                    c.drawLine(12, 19, 12, 22, p);
                    c.drawLine(9, 22, 15, 22, p);
                    break;
                case "stop":
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(6, 6, 18, 18, 2, 2, p);
                    p.setStyle(Paint.Style.STROKE);
                    break;
                case "pause":
                    c.drawLine(9, 5, 9, 19, p);
                    c.drawLine(15, 5, 15, 19, p);
                    break;
                case "play":
                    path.moveTo(8, 5);
                    path.lineTo(19, 12);
                    path.lineTo(8, 19);
                    path.close();
                    c.drawPath(path, p);
                    break;
                case "check":
                    path.moveTo(4, 12);
                    path.lineTo(9, 17);
                    path.lineTo(20, 6);
                    c.drawPath(path, p);
                    break;
                case "undo": case "redo":
                    if ("redo".equals(name)) c.scale(-1,1,12,12);
                    c.drawArc(4, 5, 20, 20, 190, 225, false, p);
                    path.moveTo(4, 6);
                    path.lineTo(4, 11);
                    path.lineTo(9, 11);
                    c.drawPath(path, p);
                    break;
                case "backspace":
                    path.moveTo(9, 5);
                    path.lineTo(21, 5);
                    path.lineTo(21, 19);
                    path.lineTo(9, 19);
                    path.lineTo(3, 12);
                    path.close();
                    c.drawPath(path, p);
                    c.drawLine(12, 9, 17, 15, p);
                    c.drawLine(17, 9, 12, 15, p);
                    break;
                case "enter":
                    path.moveTo(19, 6);
                    path.lineTo(19, 14);
                    path.lineTo(5, 14);
                    path.moveTo(9, 10);
                    path.lineTo(5, 14);
                    path.lineTo(9, 18);
                    c.drawPath(path, p);
                    break;
                case "keyboard":
                    c.drawRoundRect(2, 5, 22, 19, 2, 2, p);
                    for (int x = 6; x <= 18; x += 4) {
                        c.drawPoint(x, 9, p);
                        c.drawPoint(x, 12, p);
                    }
                    c.drawLine(8, 16, 16, 16, p);
                    break;
                case "globe":
                    c.drawCircle(12, 12, 9, p);
                    c.drawOval(8, 3, 16, 21, p);
                    c.drawLine(3, 12, 21, 12, p);
                    break;
                case "settings":
                    c.drawCircle(12, 12, 7, p);
                    c.drawCircle(12, 12, 2.5f, p);
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4;
                        c.drawLine(12 + (float) Math.cos(a) * 7, 12 + (float) Math.sin(a) * 7,
                            12 + (float) Math.cos(a) * 10, 12 + (float) Math.sin(a) * 10, p);
                    }
                    break;
            }
            c.restore();
        }
    }

}

