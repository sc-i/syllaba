package ru.stormcage.syllaba;

import android.os.Bundle;
import android.view.View;
import android.widget.*;
import android.text.*;
import android.graphics.Color;
import android.app.AlertDialog;
import static ru.stormcage.syllaba.Design.*;

public final class VoiceOptionsActivity extends Page {
    private static final String[] modes = {"Выключены", "По слову «команда»", "Без префикса", "Только команды"};
    private static int index(int mode) { return mode == SpokenCommands.ONLY ? 3 : mode; }
    private EditText sample;
    private TextView output, modeLabel, help, example;
    private TextView variants;
    private FinalText.Versions previewResult;
    private Switch exact;
    private int mode;
    private static final String EXAMPLE = "Привет команда запятая мир команда восклицательный знак";

    static String summary(android.content.Context c) {
        if (Prefs.option(c,"literal",false)) return "Дословно · без команд и автозамен";
        return "Команды · " + modes[index(FinalText.mode(c))] + "  ·  Знаки и вставка";
    }
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        mode = FinalText.mode(this);
        toolbar("Голосовые команды",true);
        body.setFocusableInTouchMode(true);
        body.requestFocus();
        LinearLayout options = card(null);
        exact = new Switch(this);
        exact.setChecked(Prefs.option(this,"literal",false));
        exact.setContentDescription("Дословно");
        entry(options,"Дословно","Не применять команды и автозамены. Повторное распознавание и пунктуация модели остаются.",exact,exact::toggle);
        divider(options);
        modeLabel = button("",surfaceAlt(this),accentColor,this::pick);
        add(options,modeLabel,52,10);
        help=txt("",14,sub,false);
        help.setPadding(0,0,0,d(12));
        add(options,help,WRAP,10);
        LinearLayout test=card("Попробуйте без микрофона");
        sample = new EditText(this);
        sample.setTextColor(ink);
        sample.setTextSize(17);
        sample.setHint("Текст с командами");
        sample.setContentDescription("Текст с командами");
        sample.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        sample.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        sample.setMaxLines(5);
        sample.setMinLines(2);
        sample.setSaveEnabled(false);
        sample.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1500)});
        sample.setText(b==null?exampleText():b.getString("example",exampleText()));
        add(test,sample,WRAP,4);
        example=button("Пример для выбранного режима",Color.TRANSPARENT,accentColor,()->{
            sample.setText(exampleText());
            sample.setSelection(sample.length());
        });
        add(test,example,48,0);
        divider(test);
        add(test,txt("Результат",13,sub,true),WRAP,12);
        output=txt("",18,ink,false);
        output.setTextIsSelectable(true);
        output.setPadding(0,0,0,d(14));
        add(test,output,WRAP,6);
        variants=button("Выбрать эмодзи",Color.TRANSPARENT,accentColor,this::pickSymbol);
        add(test,variants,48,0);
        sample.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int i,int count,int after){}
            public void onTextChanged(CharSequence s,int i,int before,int count){}
            public void afterTextChanged(Editable s){preview();}
        });
        exact.setOnCheckedChangeListener((v,on)->{
            Prefs.get(this).edit().putBoolean("literal",on).apply();
            update();
        });
        LinearLayout actions=card("Только команды");
        option(actions,"commandNav",false,"Переходы по черновику","В редакторе скажите «в начало» или «в конец».");
        option(actions,"commandEdit",false,"Регистр выделения","В редакторе скажите «выделение прописными» или «выделение строчными».");
        option(actions,"commandTerms",false,"Черновик словаря","В редакторе скажите «добавить в словарь Силлаба» или «по буквам S Y L». Нужны отдельные буквы. Запись появится в словаре только после сохранения.");
        LinearLayout writing=card("Оформление текста");
        option(writing,"modelMarks",true,"Знаки распознавания","При отключении убираем конечные знаки слов в результате модели. Внутренние знаки адресов, сокращения, ваши команды и ручные правки сохраняются.");
        option(writing,"capital",false,"Начинать с заглавной","В начале строки и после конца предложения.");
        option(writing,"joinSpaces",true,"Пробелы между фразами","Отделять текст от соседних слов при диктовке и после вставки. Учитывать письменность и знаки препинания.");
        option(writing,"trailingSpace",false,"Пробел в конце","Добавить пробел после фразы для продолжения набора.");
        option(writing,"doubleSpace",false,"Точка по двойному пробелу","При правке черновика два пробела после слова дают точку с пробелом.");
        LinearLayout guide=card("Справка");
        entry(guide,"Знаки и строки","«Запятая», «точка», «вопросительный знак», «новая строка», «новый абзац», «открыть кавычки», «закрыть скобку». В режиме с префиксом перед каждым действием скажите «команда».",null,null);
        divider(guide);
        entry(guide,"Сказать слово буквально","В быстром режиме «дословно запятая» оставит слово «запятая». В режиме с префиксом скажите «дословно команда запятая».",null,null);
        divider(guide);
        entry(guide,"Адреса и вычисления","Скажите «2 команда плюс 3 команда равно 5» или «команда знак доллара 42». Чтобы соединить соседние слова, вставьте между ними «команда без пробела».",null,null);
        divider(guide);
        entry(guide,"Пробелы","«Команда вставить пробел» и «команда вставить табуляцию» добавляют отступ. Между командами «включить слитную запись» и «выключить слитную запись» пробелы убираются до конца строки.",null,null);
        divider(guide);
        entry(guide,"Эмодзи и смайлы","Попробуйте «команда эмодзи сердце», затем выберите цвет. Можно сразу сказать «команда эмодзи сердце номер два» или «команда текстовый смайл улыбка». В режиме «Только команды» укажите номер или точное название.",null,null);
        divider(guide);
        entry(guide,"Английские команды","Попробуйте «command comma», «command new line» или «anna command at sign example command dot com».",null,null);
        divider(guide);
        entry(guide,"Когда это работает","После полной проверки в редакторе и на клавиатуре Syllaba. Команды меняют только текст новой фразы. Служба Android передаёт распознанную речь приложению без подстановок.",null,null);
        update();
    }
    private String exampleText() {
        return mode==SpokenCommands.ONLY ? "вопросительный знак" :
            mode==2 ? "Привет запятая мир восклицательный знак" : EXAMPLE;
    }
    private void option(LinearLayout section,String key,boolean fallback,String title,String desc) {
        if (section.getChildCount()>0) divider(section);
        Switch toggle=new Switch(this);
        toggle.setChecked(Prefs.option(this,key,fallback));
        toggle.setContentDescription(title);
        toggle.setMinHeight(d(48));
        toggle.setOnCheckedChangeListener((v,on)->{
            Prefs.get(this).edit().putBoolean(key,on).apply();
            preview();
        });
        entry(section,title,desc,toggle,toggle::toggle);
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);b.putString("example",sample.getText().toString());
    }
    private void pick(){
        new AlertDialog.Builder(this).setTitle("Как распознавать команды")
            .setSingleChoiceItems(modes,index(mode),(dialog,which)->{
                dialog.dismiss();
                boolean swap=sample.getText().toString().equals(exampleText());
                mode=which==3 ? SpokenCommands.ONLY : which;
                Prefs.get(this).edit().putInt("spokenCommands",mode).apply();
                if (swap) example.performClick();
                update();
            }).setNegativeButton("Отмена",null).show();
    }
    private void update(){
        modeLabel.setText("Команды · "+modes[index(mode)]);
        modeLabel.setEnabled(!exact.isChecked());
        modeLabel.setAlpha(exact.isChecked()?.55f:1f);
        help.setText(exact.isChecked()?"Отключите «Дословно», чтобы вернуть свои правила."
            :mode==1?"Перед знаком или переносом произнесите «команда» либо «command»."
            :mode==2?"Совпадающие слова станут знаками даже внутри предложения. Для обычной речи безопаснее режим с префиксом."
            :mode==SpokenCommands.ONLY?"Произнесите название знака или разрешённую команду. Если хотя бы часть фразы неизвестна, вставки не будет. Переходы и правки включаются отдельно внизу."
            :"Слова произносятся как обычно. Ваши активные автозамены сохраняются.");
        preview();
    }
    private void preview(){
        String s=sample.getText().toString();
        previewResult=FinalText.versions(this,"",s);
        displaySample(s);
    }
    private void pickSymbol() {
        FinalText.Versions current=previewResult;
        SpokenChoiceDialog.show(this,current,next->{
            if (current!=previewResult || next==current) return;
            previewResult=next;
            displaySample(sample.getText().toString());
        },()->{});
    }
    private void displaySample(String s) {
        variants.setVisibility(previewResult.choice==null?View.GONE:View.VISIBLE);
        String result=previewResult.rendered;
        if(!result.isEmpty() && result.trim().isEmpty())
            result=result.replace(" ","␣").replace("\t","⇥").replace("\n","↵");
        String action=FinalText.action(this,s);
        output.setText(s.isEmpty()?"Введите фразу для проверки":!action.isEmpty()?"Действие редактора · "+s:
            result.isEmpty()?"Нет команды для вставки":result);
    }
}
