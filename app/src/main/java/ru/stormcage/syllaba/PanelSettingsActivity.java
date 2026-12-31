package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.InsetDrawable;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Local controls for the voice panel and gestures, independent of system IME settings. */
public final class PanelSettingsActivity extends Page {
    private static final String[] SHORTCUTS = {"Выключено", "Alt + M", "Ctrl + Alt + M", "F8"};
    private static final String[] HEIGHT = {"По размеру окна", "Компактная", "Обычная", "Больше места для текста"};
    AlertDialog choiceDialog;
    private SignalPreview preview;
    private Toast previewHint;
    private TextView signalStatus;
    static boolean shortcut(Context context, KeyEvent event) {
        if (event.getAction()!=KeyEvent.ACTION_DOWN || event.getRepeatCount()!=0) return false;
        int n = Prefs.get(context).getInt("micShortcut",0);
        if (n==3) return event.getKeyCode()==KeyEvent.KEYCODE_F8 && event.hasNoModifiers();
        if (event.getKeyCode()!=KeyEvent.KEYCODE_M) return false;
        return n==1 && event.hasModifiers(KeyEvent.META_ALT_ON)
            || n==2 && event.hasModifiers(KeyEvent.META_ALT_ON|KeyEvent.META_CTRL_ON);
    }
    static int holdMs(Context c) {
        switch (Prefs.get(c).getInt("holdDelay",0)) {
            case 1: return 360;
            case 2: return 500;
            default: return 240;
        }
    }
    static boolean motion(Context c) {
        return android.animation.ValueAnimator.areAnimatorsEnabled() && !Prefs.option(c,"lessMotion",false);
    }
    @Override protected void onResume() {
        super.onResume();
        draw();
    }
    @Override protected void onPause() {
        cancelPreview();
        super.onPause();
    }
    @Override protected void onDestroy() {
        cancelPreview();
        if(choiceDialog!=null) choiceDialog.dismiss();
        super.onDestroy();
    }
    private void cancelPreview() {
        if(preview!=null) preview.cancel();
        if(previewHint!=null) { previewHint.cancel(); previewHint=null; }
    }
    private void listen(String event) {
        if(preview==null) preview=new SignalPreview(this,message->{
            if(isFinishing() || isDestroyed()) return;
            refreshStatus();
            if(previewHint!=null) previewHint.cancel();
            previewHint=Toast.makeText(this,message,Toast.LENGTH_SHORT);
            previewHint.show();
        });
        preview.play(event);
    }
    private void refreshStatus() {
        String text=SignalSettings.status(this);
        if(!text.contentEquals(signalStatus.getText())) signalStatus.setText(text);
    }
    private void draw() {
        body.removeAllViews();
        toolbar("Голосовая панель",true);
        LinearLayout view = card("Размер и положение");
        choice(view,"Высота по вертикали","panelPortrait",HEIGHT);
        choice(view,"Высота по горизонтали","panelLandscape",HEIGHT);
        choice(view,"Управление одной рукой","panelSide",new String[]{"Вся ширина","Слева","Справа"});
        choice(view,"Размер текста панели","panelScale",new String[]{"Системный","Крупнее на 15%","Крупнее на 30%"});
        toggle(view,"Уменьшить движение","Состояния остаются видны без анимации.","lessMotion",false);
        divider(view);
        entry(view,"Сбросить размер и положение",null,null,() -> {
            SharedPreferences.Editor changes=Prefs.get(this).edit();
            for(String key:new String[]{"panelPortrait","panelLandscape","panelSide","panelScale"}) changes.remove(key);
            changes.apply();
            draw();
        });

        LinearLayout gestures=card("Клавиши и жесты");
        choice(gestures,"Удержание микрофона","holdDelay",new String[]{"240 мс","360 мс","500 мс"});
        entry(gestures,"Во время удержания",MicTouch.hint(body)+". После фиксации отпустите палец. Для завершения нажмите микрофон.",null,null);
        choice(gestures,"Запуск с клавиатуры","micShortcut",SHORTCUTS);
        entry(gestures,"Регистр и раскладка","Выделите текст и нажмите Ctrl+Shift+K. Для короткого фрагмента можно исправить ошибочную раскладку, например Ghbdtn → Привет. Ctrl+Z отменяет замену.",null,null);
        entry(gestures,"Кавычки и скобки","Выделите текст и нажмите Ctrl+Shift+P или откройте меню справа. Чтобы снять пару знаков, выделите их вместе с текстом.",null,null);
        entry(gestures,"Сведения о тексте","Ctrl+I показывает число слов и знаков в черновике и выделении. Для записи с проверкой также доступен язык.",null,null);
        entry(gestures,"Меню с клавиатуры","Клавиши 1–9 и 0 выделяют первые десять пунктов. Home и End переходят к краям списка, Page Up и Page Down листают его. Enter подтверждает выбор, Esc закрывает меню.",null,null);
        entry(gestures,"Длинный черновик","Page Up и Page Down перемещают курсор на страницу. Удерживайте Shift, чтобы выделить текст.",null,null);
        entry(gestures,"Проверка на паузе","Нажмите «…» на паузе для проверки отрезка или выбора числа вариантов для этой записи. Тихую речь можно усилить вместе с фоновым шумом.",null,null);
        entry(gestures,"Пара языков","Нажмите на язык и выберите «Пара языков…». Первый язык используется на старте, затем модель определяет язык речи. Отметьте «На одну запись», чтобы сохранить обычный режим.",null,null);
        entry(gestures,"Таймер записи","Коснитесь времени на панели, чтобы узнать остаток до пяти минут. В последние 30 секунд включается обратный отсчёт. Повторное нажатие показывает длительность.",null,null);
        entry(gestures,"Строки черновика","Ctrl+L выделяет строку, Ctrl+Shift+L — предложение. Повторите, чтобы перейти к следующему в строке. Alt и стрелки вверх или вниз перемещают строку.",null,null);
        entry(gestures,"Повторы слов и фраз","Ctrl+R находит следующее повторённое подряд слово или фразу до пяти слов, Ctrl+Shift+R возвращает к предыдущему. Нажмите «Убрать повтор», чтобы удалить выделенную копию.",null,null);
        entry(gestures,"Совпадения в черновике","Выделите слово или фразу. Ctrl+D переходит к следующему точному совпадению, Ctrl+Shift+D возвращает к предыдущему. Эти же действия есть в меню справа.",null,null);
        entry(gestures,"Сравнить текст","При проверке Ctrl+G выделяет следующее различие, Ctrl+Shift+G — предыдущее. Нажмите Tab, затем Enter, чтобы выбрать подсказку.",null,null);
        choice(gestures,"Свайп от удаления","eraseSwipe",new String[]{"По символам","По словам","Выключено"});
        toggle(gestures,"Ускорять удаление","При удержании клавиши удаления.","fastErase",false);
        choice(gestures,"Удержание пробела","spaceHold",new String[]{"Один пробел","Повторять пробел","Диктовать до отпускания"});
        entry(gestures,"Свайп по пробелу","Начните движение до порога удержания, чтобы переместить курсор. В режиме проверки диктовка с пробела отключена.",null,null);

        LinearLayout touch=card("Виброотклик");
        toggle(touch,"Кнопки и жесты","С учётом настроек Android.","haptic",true);
        toggle(touch,"Уточнение слов","Лёгкий сигнал при исправлении текста, если виброотклик включён.","hapticRevision",false);

        LinearLayout sound=card("Звуковые сигналы");
        melody(sound);
        divider(sound);
        volume(sound);
        for(String event:new String[]{"start","pause","resume","stop","cancel"}) signal(sound,event);
    }
    private void melody(LinearLayout card) {
        String title="Набор мелодий";
        String[] themes=SignalSettings.themes();
        TextView selected=txt(themes[SignalSettings.theme(this)],15,accentColor,false);
        selected.setMaxWidth(d(106));
        LinearLayout value=row();
        value.addView(selected,WRAP,WRAP);
        spacer(value,6);
        value.addView(new Glyph(this,"chevron",sub),d(24),d(24));
        entry(card,title,null,value,()->{
            cancelPreview();
            choiceDialog=new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(themes,SignalSettings.theme(this),(dialog,index)->{
                    Prefs.get(this).edit().putInt(SignalSettings.THEME,index).apply();
                    selected.setText(themes[index]);
                    dialog.dismiss();
                }).setNegativeButton("Отмена",null)
                .setOnDismissListener(d->{if(choiceDialog==d) choiceDialog=null;}).show();
            choiceDialog.getListView().setSoundEffectsEnabled(false);
        }).setSoundEffectsEnabled(false);
    }
    private void volume(LinearLayout card) {
        int level=SignalSettings.volume(this);
        LinearLayout labels=row();
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        grow(labels,txt("Громкость сигналов",16,ink,true),WRAP);
        spacer(labels,8);
        TextView value=txt(level+" %",16,accentColor,true);
        value.setFontFeatureSettings("tnum");
        labels.addView(value,WRAP,WRAP);
        add(card,labels,WRAP,14);
        SeekBar bar=new SeekBar(this);
        bar.setContentDescription("Громкость сигналов Syllaba");
        bar.setMax(100);
        bar.setProgress(level);
        bar.setKeyProgressIncrement(1);
        bar.setSoundEffectsEnabled(false);
        bar.setProgressTintList(ColorStateList.valueOf(accentColor));
        bar.setThumbTintList(ColorStateList.valueOf(accentColor));
        add(card,bar,48,0);
        signalStatus=txt(SignalSettings.status(this),14,ink,false);
        signalStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(card,signalStatus,WRAP,0);
        TextView hint=txt("Можно прослушать даже выключенный сигнал. Говорите после надписи «Слушаю».",13,sub,false);
        hint.setPadding(0,0,0,d(12));
        add(card,hint,WRAP,4);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            boolean muted=level==0;
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) { refreshStatus(); }
            public void onProgressChanged(SeekBar bar,int progress,boolean user) {
                cancelPreview();
                value.setText(progress+" %");
                Prefs.get(PanelSettingsActivity.this).edit().putInt(SignalSettings.VOLUME,progress).apply();
                if(muted!=(progress==0)) {
                    muted=progress==0;
                    refreshStatus();
                }
            }
        });
    }
    private void signal(LinearLayout card,String event) {
        divider(card);
        String name=SignalSettings.name(event);
        LinearLayout line=row();
        ImageButton play=new ImageButton(this);
        play.setImageResource(android.R.drawable.ic_media_play);
        play.setScaleType(ImageButton.ScaleType.FIT_CENTER);
        play.setPadding(d(12),d(12),d(12),d(12));
        play.setImageTintList(ColorStateList.valueOf(accentColor));
        play.setBackground(new InsetDrawable(Design.ripple(this,Design.surfaceAlt(this),18),d(6)));
        play.setContentDescription("Прослушать сигнал «"+name+"»");
        play.setTooltipText(play.getContentDescription());
        play.setFocusable(true);
        play.setSoundEffectsEnabled(false);
        play.setOnClickListener(v->listen(event));
        line.addView(play,d(48),d(48));
        spacer(line,8);
        Switch sw=new Switch(this);
        sw.setText(name);
        sw.setTextSize(16);
        sw.setTextColor(ink);
        sw.setSingleLine(false);
        sw.setSwitchPadding(d(8));
        sw.setContentDescription(name);
        sw.setMinHeight(d(56));
        sw.setSoundEffectsEnabled(false);
        sw.setChecked(SignalSettings.enabled(this,event));
        sw.setOnCheckedChangeListener((v,on)->Prefs.get(this).edit().putBoolean("sound."+event,on).apply());
        grow(line,sw,WRAP);
        add(card,line,WRAP,0);
    }
    private void choice(LinearLayout card,String title,String key,String[] options) {
        if (card.getChildCount()>0) divider(card);
        int selected=Math.max(0,Math.min(options.length-1,Prefs.get(this).getInt(key,0)));
        entry(card,title,options[selected],new Glyph(this,"chevron",sub),() ->
            new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(options,selected,(dialog,index)->{
                dialog.dismiss();
                Prefs.get(this).edit().putInt(key,index).apply();
                draw();
            }).setNegativeButton("Отмена",null).show());
    }
    private void toggle(LinearLayout card,String title,String desc,String key,boolean fallback) {
        if (card.getChildCount()>0) divider(card);
        Switch sw=new Switch(this);
        sw.setContentDescription(title);
        sw.setChecked(Prefs.option(this,key,fallback));
        sw.setOnCheckedChangeListener((v,checked) -> Prefs.get(this).edit().putBoolean(key,checked).apply());
        entry(card,title,desc,sw,sw::toggle);
    }
}
