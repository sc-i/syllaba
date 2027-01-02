package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.*;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Optional setup. Never selects an IME, starts capture or requests access on launch. */
public final class QuickStartActivity extends DictationSettingsPage {
    private static final String SEEN="setupShown";
    private int step;

    static boolean firstLaunch(MainActivity page, Bundle saved) {
        Intent intent=page.getIntent();
        if (saved!=null || page instanceof RecognizeActivity || intent==null
                || !Intent.ACTION_MAIN.equals(intent.getAction()) || !intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                || intent.getBooleanExtra("askMic",false) || Prefs.option(page,SEEN,false)
                || Prefs.option(page,"guideSeen",false) || Prefs.option(page,"asked",false)
                || page.permission() || page.enabled()) return false;
        try {
            PackageInfo app=page.getPackageManager().getPackageInfo(page.getPackageName(),0);
            return app.firstInstallTime==app.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException ignored) { return false; }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved!=null) step=Math.max(0,Math.min(2,saved.getInt("step")));
        Prefs.get(this).edit().putBoolean(SEEN,true).apply();
    }
    @Override protected void onResume() { super.onResume(); draw(); }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("step",step);
        super.onSaveInstanceState(out);
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if (code==10 && !isFinishing()) draw();
    }
    private void move(int next) {
        step=next;
        draw();
        ((ScrollView)body.getParent()).scrollTo(0,0);
        body.announceForAccessibility("Шаг "+(step+1)+" из 3. "+getTitle());
    }
    @Override public void onBackPressed() {
        if (step==0) finish();
        else move(step-1);
    }
    private void draw() { rebuild(this::populate); }
    private void populate() {
        LinearLayout bar=row();
        if (step>0) bar.addView(glyph("back","Назад",ink,panelColor,()->move(step-1)),d(48),d(48));
        else {
            ImageView logo=new ImageView(this);
            logo.setImageResource(R.drawable.ic_syllaba);
            bar.addView(logo,d(40),d(40));
        }
        spacer(bar,10);
        TextView position=txt("Шаг "+(step+1)+" из 3",14,sub,true);
        TextView skip=flowButton("Пропустить",Color.TRANSPARENT,accentColor,this::finish);
        skip.setTag("setup/skip");
        // Measure the actual system typeface. A font scale threshold alone misses
        // narrow windows and the non-linear scaling of large text on Android 14+.
        position.measure(0,0);
        skip.measure(0,0);
        int room=body.getLayoutParams().width-body.getPaddingLeft()-body.getPaddingRight();
        boolean stacked=position.getMeasuredWidth()+skip.getMeasuredWidth()+d(64)>room;
        grow(bar,stacked?new View(this):position,WRAP);
        bar.addView(skip,WRAP,WRAP);
        add(body,bar,WRAP,0);
        if (stacked) add(body,position,WRAP,6);
        LinearLayout steps=row();
        for (int i=0;i<3;i++) {
            if (i>0) spacer(steps,6);
            View part=new View(this);
            part.setBackground(shape(i<=step?accentColor:appearance.line,4,this));
            grow(steps,part,4);
        }
        add(body,steps,WRAP,12);
        String title=step==0?"Говорите вместо печати":step==1?"Как вводить текст":"Доступ и клавиатура";
        setTitle(title);
        TextView heading=txt(title,28,ink,true);
        if (step==0) {
            heading.setTypeface(android.graphics.Typeface.SERIF,android.graphics.Typeface.NORMAL);
            heading.setTextSize(stacked ? 26 : 32);
        }
        heading.setLetterSpacing(-.02f);
        if (Build.VERSION.SDK_INT>=28) heading.setAccessibilityHeading(true);
        add(body,heading,WRAP,22);
        if (step==0) welcome();
        else if (step==1) behavior();
        else connection();
        TextView next=flowButton(step==2?"Готово":step==0?"Настроить диктовку":"Далее",
            accentColor,appearance.onAccent,()->{ if (step==2) finish(); else move(step+1); });
        next.setTag("setup/next");
        add(body,next,WRAP,16);
        if (step==0) add(body,txt("Чтобы заменить слово голосом, дважды коснитесь его в черновике и нажмите микрофон. Галочка вставит текст.",15,sub,false),WRAP,14);
    }

    private void welcome() {
        add(body,txt("Речь распознаётся на устройстве. Пример работает без микрофона.",16,sub,false),WRAP,10);
        LinearLayout sample=card(null);
        Runnable preview=()->open(new Intent(this,PreviewActivity.class));
        VoiceControlView play=new VoiceControlView(this,true);
        play.state("idle",false);
        play.setContentDescription("Пример без микрофона");
        play.setOnClickListener(v->preview.run());
        play.setFocusable(true);
        add(sample,play,96,6);
        TextView caption=txt("Посмотреть пример",17,accentColor,true);
        caption.setGravity(Gravity.CENTER);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        caption.setOnClickListener(v->preview.run());
        caption.setMinHeight(d(48));
        add(sample,caption,WRAP,0);
        add(body,txt("Пока вы говорите, виден черновик. В конце Syllaba проверяет всю запись ещё раз.",16,ink,false),WRAP,18);
    }

    private void behavior() {
        add(body,txt("Настройки сохраняются сразу. Изменить их можно в любое время.",15,sub,false),WRAP,8);
        LinearLayout choices=card(null);
        link(choices,"Язык диктовки",Prefs.title(Prefs.language(this)),()->chooseLanguage(this::draw));
        divider(choices);
        stopChoice(choices,this::draw);
        divider(choices);
        toggle(choices,"Проверять перед вставкой",reviewHint(Prefs.option(this,"review",false)),"review",false);
        divider(choices);
        toggle(choices,"Запись при выборе","Включать микрофон при переходе с другой клавиатуры на Syllaba.","autoStart",false);
        divider(choices);
        toggle(choices,"Возвращаться к клавиатуре","После вставки снова открыть привычную раскладку.","back",false);
    }

    private void connection() {
        boolean granted=permission(), installed=enabled();
        String label=getApplicationInfo().loadLabel(getPackageManager()).toString();
        add(body,txt("Для диктовки нужен микрофон. Клавиатуру можно подключить позже, если хотите вводить текст в других приложениях.",15,sub,false),WRAP,8);
        LinearLayout access=card(null);
        if (granted) entry(access,"Микрофон","Доступ разрешён",null,null);
        else link(access,"Микрофон",micAccess()==DictationPresentation.Access.SETTINGS
            ? "Разрешите запись в настройках приложения" : "Разрешить запись звука",this::microphone);
        divider(access);
        if (installed) entry(access,"Клавиатура подключена","Выберите «"+label+"» в списке клавиатур в поле ввода.",null,null);
        else link(access,"Подключить клавиатуру","Включите «"+label+"» в системном списке.",this::openIme);
        if (InputGuide.keyboard(this)) {
            divider(access);
            link(access,"Внешняя клавиатура",InputGuide.advice(this),()->InputGuide.physical(this));
        }
        add(body,txt("Начать можно в редакторе Syllaba. Вернуться сюда можно через «Настройки» → «Быстрая настройка».",15,sub,false),WRAP,16);
    }
}
