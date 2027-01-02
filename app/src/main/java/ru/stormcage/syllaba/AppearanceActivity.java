package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.UnderlineSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;

/** Independent day and night controls. Preview either without changing the current mode. */
public final class AppearanceActivity extends SettingsPage {
    @Override protected void onResume() {
        super.onResume();
        draw();
    }

    private void draw() {
        rebuild(this::populate);
    }

    private void populate() {
        toolbar("Оформление", true);
        LinearLayout modes = card("Редактор и клавиатура");
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.VERTICAL);
        int selected = Appearance.choice(this, Appearance.MODE);
        for (int i = 0; i < Appearance.MODES.length; i++) {
            RadioButton radio = new RadioButton(this);
            radio.setId(View.generateViewId());
            radio.setText(Appearance.MODES[i]);
            radio.setTextSize(16);
            radio.setTextColor(ink);
            radio.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
                new int[]{accentColor,sub}));
            radio.setMinHeight(d(50));
            radio.setPaddingRelative(d(10),d(6),d(8),d(6));
            focusRow(radio,radio,"mode/"+i);
            group.addView(radio,FULL,WRAP);
            if (i == selected) group.check(radio.getId());
        }
        group.setOnCheckedChangeListener((buttons, id) -> {
            int index = buttons.indexOfChild(buttons.findViewById(id));
            if (index >= 0 && index != selected) {
                Prefs.get(this).edit().putInt(Appearance.MODE,index).apply();
                draw();
            }
        });
        add(modes,group,WRAP,0);
        divider(modes);
        Switch orbit = new Switch(this);
        orbit.setContentDescription("Упрощённая графика · Орбита");
        orbit.setChecked(appearance.orbit);
        orbit.setOnCheckedChangeListener((button, checked) -> {
            Prefs.get(this).edit().putBoolean(Appearance.ORBIT,checked).apply();
            draw();
        });
        LinearLayout artwork=entry(modes,"Упрощённая графика",
            orbit.isChecked() ? "Орбита · одна линия" : "Обсерватория · переливы голоса",orbit,orbit::toggle);
        switchRow(artwork,orbit,Appearance.ORBIT);
        palette(false);
        palette(true);
    }

    private void palette(boolean night) {
        int i = night ? 1 : 0;
        Appearance colors = Appearance.palette(this,night);
        String name = Appearance.MODES[i+1];
        LinearLayout options = card(name);
        LinearLayout preview = column();
        preview.setBackground(Design.shape(colors.background,18,this));
        preview.setPadding(d(12),d(12),d(12),d(12));
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        add(options,preview,WRAP,10);
        TextView heading = txt("Черновик",13,colors.muted,true);
        heading.setPadding(d(4),0,0,0);
        add(preview,heading,WRAP,0);
        TextView example = txt("",17,colors.ink,false);
        example.setBackground(Design.shape(colors.surface,13,this));
        example.setPadding(d(12),d(12),d(12),d(12));
        String first = "Встретимся ";
        SpannableString phrase = new SpannableString(first + "у театра");
        phrase.setSpan(new ForegroundColorSpan(colors.accent), first.length(), phrase.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        phrase.setSpan(new UnderlineSpan(), first.length(), phrase.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        example.setText(phrase);
        add(preview,example,WRAP,8);

        String key = Appearance.key(night,"system");
        Switch system = new Switch(this);
        system.setContentDescription(name + " тема. Системный акцент");
        system.setChecked(Prefs.option(this,key,true));
        system.setOnCheckedChangeListener((button, checked) -> {
            Prefs.get(this).edit().putBoolean(key,checked).apply();
            draw();
        });
        LinearLayout row=entry(options,"Системный акцент",system.isChecked() ? "Цвет Android с поправкой на контраст" : "Голубой акцент Syllaba",
            system, system::toggle);
        switchRow(row,system,key);
        choice(options,name,"Фон",Appearance.key(night,"background"),Appearance.BACKGROUNDS[i],colors.background);
        choice(options,name,"Текст",Appearance.key(night,"text"),Appearance.INKS[i],colors.ink);
    }

    private void choice(LinearLayout options,String theme,String title,String key,String[] labels,int color) {
        divider(options);
        int selected = Appearance.choice(this,key);
        LinearLayout trailing = row();
        View sample = new View(this);
        GradientDrawable swatch = Design.shape(color,12,this);
        swatch.setStroke(Math.max(1,d(1)),Appearance.mix(panelColor,ink,28));
        sample.setBackground(swatch);
        trailing.addView(sample,d(24),d(24));
        spacer(trailing,8);
        trailing.addView(new Glyph(this,"chevron",sub),d(24),d(24));
        LinearLayout option=entry(options,title,labels[selected],trailing,() ->
            new AlertDialog.Builder(this).setTitle(theme + " тема · " + title)
                .setSingleChoiceItems(labels,selected,(dialog,index) -> {
                    dialog.dismiss();
                    if (index == LinePalette.LINE) Prefs.get(this).edit().remove(key).apply();
                    else Prefs.get(this).edit().putInt(key,index).apply();
                    draw();
                }).setNegativeButton("Отмена",null).show());
        option.setContentDescription(theme+" тема. "+title+". "+labels[selected]);
        focusRow(option,option,"choice/"+key);
    }
}
