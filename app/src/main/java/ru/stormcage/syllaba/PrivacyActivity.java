package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.text.*;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.*;
import static ru.stormcage.syllaba.PrivateHistory.*;

/** Internal only. Restored text stays here until the user chooses a destination. */
public final class PrivacyActivity extends Page {
    private static final int SAVE_TEXT=711;
    private AlertDialog audioDialog;
    private HistoryPanel audioPanel;
    private Policy.Transfer export;
    private final Map<String,String> visible = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        body.setFocusableInTouchMode(true);
        body.requestFocus();
        Intent intent=getIntent();
        if (intent.hasExtra("export")) {
            export=(Policy.Transfer)getLastNonConfigurationInstance();
            if (export==null) export=Policy.take(intent.getStringExtra("export"));
            if (export==null || !allowed()) { finish(); return; }
            exportPage();
        } else if (intent.hasExtra("profile")) {
            profile(intent.getStringExtra("profile"));
        } else if (intent.hasExtra("apps")) {
            search();
        }
    }

    @Override public Object onRetainNonConfigurationInstance() { return export; }
    @Override public void onResume() {
        super.onResume();
        if (export!=null) {
            if (!allowed()) finish();
        } else if (getIntent().hasExtra("records")) history();
        else if (!getIntent().hasExtra("profile") && !getIntent().hasExtra("apps")
            && !getIntent().hasExtra("export")) home();
    }
    @Override public void onPause() {
        if(audioPanel!=null) audioPanel.close();
        if(audioDialog!=null) audioDialog.dismiss();
        super.onPause();
    }
    private void message(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }
    private void line(LinearLayout section,String title,String desc,Runnable action) {
        if (section.getChildCount()>0) divider(section);
        entry(section,title,desc,action==null?null:new Glyph(this,"chevron",sub),action);
    }
    private CheckBox option(LinearLayout parent,String title,boolean value) {
        CheckBox box=new CheckBox(this);
        box.setText(title);
        box.setTextColor(ink);
        box.setTextSize(16);
        box.setMinHeight(d(52));
        box.setChecked(value);
        box.setPadding(d(8),d(6),0,d(6));
        add(parent,box,WRAP,0);
        return box;
    }
    private EditText input(String hint) {
        EditText text=new EditText(this);
        text.setHint(hint);
        text.setContentDescription(hint);
        text.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        text.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        text.setSaveEnabled(false);
        text.setTextColor(ink);
        return text;
    }
    private void home() {
        body.removeAllViews();
        toolbar("Приватность",true);
        LinearLayout app=card("Приложения");
        option(app,"Следующая запись приватная",Policy.oncePending(this))
            .setOnClickListener(v -> Policy.once(this));
        add(app,txt("Без личного словаря, истории, копирования и экспорта. Действует один раз.",14,sub,false),WRAP,2);
        option(app,"Проверять перед вставкой",Prefs.option(this,"review",false))
            .setOnCheckedChangeListener((b,on) -> Prefs.get(this).edit().putBoolean("review",on).apply());
        option(app,"Только ручное копирование",Prefs.option(this,"copyOnly",false))
            .setOnCheckedChangeListener((b,on) -> Prefs.get(this).edit().putBoolean("copyOnly",on).apply());
        line(app,"Найти приложение","По названию или имени пакета",() ->
            open(new Intent(this,PrivacyActivity.class).putExtra("apps",true)));
        for (String pkg:Policy.profiles(this)) {
            Policy p=Policy.profile(this,pkg);
            String summary=!p.capture ? "Диктовка запрещена" : (p.language.isEmpty()?"Общий язык":Prefs.title(p.language))
                + (!p.personal?" · без персонализации":!p.share?" · без отправки":"")
                + (p.review?" · проверка":"") + (p.copyOnly?" · копирование":"");
            line(app,pkg,summary,() -> edit(pkg));
        }

        LinearLayout history=card("Хранение на устройстве");
        add(history,txt("Вне резервной копии Android. Для каждой категории сохраняются последние 20 текстов или 3 аудиозаписи. Старые записи удаляются.",14,sub,false),WRAP,10);
        retention(history,TEXT,"Текст завершённых записей");
        retention(history,AUDIO,"Звук успешных записей");
        retention(history,DRAFT,"Черновики и звук незавершённых попыток");
        retention(history,PENDING,"Очередь невставленных фраз");
        List<Item> records=items(this);
        line(history,"Открыть историю","Записей на устройстве · "+records.size(),() ->
            open(new Intent(this,PrivacyActivity.class).putExtra("records",true)));
        if (!records.isEmpty()) line(history,"Очистить всё","Разрешения на хранение останутся прежними.",
            () -> confirm("Удалить все сохранённые тексты и звук?",() -> {
                if (!clear(this,null)) message("Часть записей не удалось удалить.");
                home();
            }));

        LinearLayout help=card("Как обрабатываются данные");
        line(help,"Языковые пакеты","Распознавание работает на устройстве без аккаунта. Дополнительные модели можно установить из файла. В сборке с интернетом загрузка модели по вашему выбору требует сети.",null);
        line(help,"Звук","Микрофон нужен во время записи. По умолчанию звук остаётся в памяти. При ошибке Syllaba не пересылает запись на сервер.",null);
        line(help,"Текст","Получателем результата служит выбранное поле или приложение, запросившее распознавание. Копирование и экспорт выполняются вручную. Выбранный сервис или файловый провайдер может отправить текст в облако.",null);
        line(help,"Команды","Настраиваемые команды применяются локально к проверенной фразе. Команда не отправляет сообщение.",() -> open(new Intent(this,VoiceOptionsActivity.class)));
        line(help,"Снова показать пояснения","При следующем открытии редактора. Остальные настройки сохранятся.",() -> {
            Prefs.get(this).edit().remove("guideSeen").apply();
            message("Пояснения снова появятся при запуске редактора.");
        });
    }
    private void confirm(String question,Runnable proceed) {
        new AlertDialog.Builder(this).setTitle(question).setNegativeButton("Отмена",null)
            .setPositiveButton("Удалить",(dialog,i)->proceed.run()).show();
    }
    private void retention(LinearLayout parent,String kind,String title) {
        CheckBox box=option(parent,title,PrivateHistory.enabled(this,kind));
        box.setOnClickListener(v -> {
            if (box.isChecked()) set(this,kind,true);
            else {
                box.setChecked(true);
                confirm("Отключить хранение и удалить записи «"+title+"»?",() -> {
                    if (!set(this,kind,false)) message("Хранение отключено. Остались записи, которые не удалось удалить.");
                    home();
                });
            }
        });
    }

    private void edit(String pkg) {
        if (!Policy.valid(pkg)) { message("Укажите имя пакета, например org.example.notes"); return; }
        open(new Intent(this,PrivacyActivity.class).putExtra("profile",pkg));
    }
    private void search() {
        toolbar("Поиск приложений",true);
        LinearLayout top=card(null);
        EditText query=input("Название или имя пакета");
        query.setSingleLine(true);
        query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(220)});
        add(top,query,WRAP,4);
        line(top,"Ввести пакет вручную","Введите точное имя выше и нажмите сюда. Android показывает лишь часть установленных приложений.",() -> edit(query.getText().toString().trim()));
        LinearLayout results=card("Совпадения");
        Runnable render=() -> {
            results.removeAllViews();
            String term=query.getText().toString().trim().toLowerCase(Locale.ROOT);
            int found=0;
            for (Map.Entry<String,String> item:visible.entrySet()) {
                if (!item.getKey().toLowerCase(Locale.ROOT).contains(term)) continue;
                if (++found>24) { line(results,"Уточните запрос","Показаны первые 24 результата.",null); break; }
                String pkg=item.getValue();
                line(results,item.getKey().split("\n",2)[0],pkg,() -> edit(pkg));
            }
            if (found==0) line(results,"Совпадений нет","Пакет можно добавить вручную.",null);
        };
        query.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int i,int count,int after) {}
            public void onTextChanged(CharSequence s,int i,int before,int count) {}
            public void afterTextChanged(Editable s) { render.run(); }
        });
        new Thread(() -> {
            Map<String,String> apps=new HashMap<>();
            for (String pkg:Policy.profiles(this)) apps.put(pkg+"\n"+pkg,pkg);
            PackageManager pm=getPackageManager();
            try {
                for (ApplicationInfo info:pm.getInstalledApplications(0))
                    if (Policy.valid(info.packageName))
                        apps.put(info.loadLabel(pm).toString().replace('\n',' ')+"\n"+info.packageName,info.packageName);
            } catch (RuntimeException unavailable) { /* Exact package entry remains available. */ }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                visible.putAll(apps);
                render.run();
            });
        },"Syllaba-local-packages").start();
    }
    private void profile(String pkg) {
        if (!Policy.valid(pkg)) { finish(); return; }
        Policy p=Policy.profile(this,pkg);
        toolbar("Профиль",true);
        LinearLayout rules=card(pkg);
        CheckBox mic=option(rules,"Запретить диктовку",!p.capture);
        CheckBox personal=option(rules,"Отключить личные слова, историю и экспорт",!p.personal);
        CheckBox export=option(rules,"Запретить копирование и отправку",!p.share);
        CheckBox review=option(rules,"Проверять перед вставкой",p.review);
        CheckBox copy=option(rules,"Только ручное копирование",p.copyOnly);
        add(rules,txt("Профиль дополняет общие ограничения. Пароли и запрет обучения имеют приоритет.",14,sub,false),WRAP,8);
        String[] lang={p.language};
        TextView pick=button("",Design.surfaceAlt(this),accentColor,() -> {});
        Runnable show=() -> pick.setText(lang[0].isEmpty()?"Общий язык":Prefs.title(lang[0]));
        pick.setOnClickListener(v -> {
            Set<String> choices=new LinkedHashSet<>(Arrays.asList("","auto","auto-all",Prefs.language(this)));
            for (Languages.Pack pack:ModelCatalog.PACKS) if (pack.installed(this)) {
                choices.addAll(pack.codes);
                String group=Prefs.get(this).getString("group-"+pack.id,"");
                if (!group.isEmpty() && pack.accepts(group)) choices.add(group);
            }
            ArrayList<String> modes=new ArrayList<>(choices);
            String[] labels=new String[modes.size()];
            for(int i=0;i<labels.length;i++) labels[i]=i==0?"Общий язык":Prefs.title(modes.get(i));
            new AlertDialog.Builder(this).setTitle("Язык диктовки")
                .setSingleChoiceItems(labels,modes.indexOf(lang[0]),(dialog,i)->{
                    lang[0]=modes.get(i); show.run(); dialog.dismiss();
                }).setNegativeButton("Отмена",null).show();
        });
        show.run();
        add(rules,pick,WRAP,12);
        add(body,button("Сохранить профиль",Design.surfaceAlt(this),accentColor,() -> {
            Policy.save(this,pkg,new Policy(!mic.isChecked(),!personal.isChecked(),!export.isChecked(),
                review.isChecked(),copy.isChecked(),lang[0]));
            finish();
        }),WRAP,20);
        if (Policy.profiles(this).contains(pkg))
            add(body,button("Удалить профиль",0,ink,() -> confirm("Вернуть общие настройки?",() -> {
                Policy.save(this,pkg,null); finish();
            })),WRAP,8);
    }

    private void history() {
        body.removeAllViews();
        toolbar("История",true);
        LinearLayout list=card(null);
        DateFormat date=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.MEDIUM);
        for (Item item:items(this)) {
            String name=AUDIO.equals(item.kind)?"Запись":INCOMPLETE.equals(item.kind)?"Прерванная запись":
                PENDING.equals(item.kind)?"Не вставлено":DRAFT.equals(item.kind)?"Черновик":"Завершено";
            line(list,name+" · "+date.format(new Date(item.time)),item.pkg,() -> restore(item));
        }
        if (list.getChildCount()==0) line(list,"Пока нет записей","Хранение настраивается в разделе приватности.",null);
    }
    private void restore(Item item) {
        LinearLayout content=column();
        content.setPadding(d(20),d(4),d(20),d(10));
        ScrollView scroll=new ScrollView(this);
        scroll.addView(content);
        HistoryPanel audio=null;
        if (!PrivateHistory.enabled(this,item.kind)) {
            add(content,txt("Хранение отключено. Эту запись можно удалить.",15,sub,false),WRAP,10);
        } else if (item.sound()) {
            audio=new HistoryPanel(this,content,item);
        } else if (Policy.forApp(this,item.pkg).share) {
            EditText value=input("Восстановленная фраза");
            value.setText(item.text());
            value.setMaxLines(9);
            add(content,value,WRAP,6);
            add(content,txt("Правки не меняют сохранённую запись.",14,sub,false),WRAP,4);
            add(content,button("Скопировать",Design.surfaceAlt(this),accentColor,() -> {
                if (Policy.forApp(this,item.pkg).share && FinalText.copy(this,value.getText().toString()))
                    message("Скопировано");
            }),WRAP,8);
            add(content,button("Экспорт",0,ink,() -> Policy.export(this,item.pkg,value.getText().toString())),WRAP,8);
        } else {
            add(content,txt(item.text(),17,ink,false),WRAP,10);
            add(content,txt("Профиль запрещает копирование и экспорт.",14,sub,false),WRAP,10);
        }
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Запись · "+item.pkg).setView(scroll)
            .setNegativeButton("Закрыть",null)
            .setNeutralButton("Удалить",(dialogView,index) -> confirm("Удалить эту запись?",() -> {
                if (!item.remove()) message("Не удалось удалить запись.");
                history();
            })).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if(audio!=null) {
            HistoryPanel panel=audio;
            audioPanel=panel;
            audioDialog=dialog;
            dialog.setOnDismissListener(ignored -> {
                panel.close();
                if(audioDialog==dialog) { audioDialog=null; audioPanel=null; }
            });
        }
        dialog.show();
    }

    private boolean allowed() { return export!=null && Policy.forApp(this,export.pkg).share; }
    private void exportPage() {
        toolbar("Экспорт текста",true);
        LinearLayout actions=card(null);
        line(actions,"Сохранить в файл","Текстовый документ в UTF-8. Место выберете сами.",() -> {
            if (!allowed()) { finish(); return; }
            try {
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE,"Syllaba.txt"),SAVE_TEXT);
            } catch (RuntimeException error) { message("Выбор файла недоступен."); }
        });
        line(actions,"Поделиться","Выберите получателя в системном меню Android.",() -> {
            if (!allowed()) { finish(); return; }
            open(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT,export.text),"Передать текст"));
        });
        LinearLayout preview=card("Что будет передано");
        add(preview,txt(export.text,16,ink,false),WRAP,10);
    }

    @Override public void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=SAVE_TEXT || result!=RESULT_OK) return;
        Uri uri=data==null?null:data.getData();
        if (uri==null || !"content".equals(uri.getScheme()) || !allowed()) {
            message("Текст не передан. Проверьте профиль и выбранный файл.");
            return;
        }
        Policy.Transfer value=export;
        new Thread(() -> {
            try (OutputStream out=getContentResolver().openOutputStream(uri,"wt")) {
                if (out==null || !Policy.forApp(this,value.pkg).share) throw new IOException();
                out.write(value.text.getBytes(StandardCharsets.UTF_8));
            } catch (IOException|RuntimeException error) {
                Policy.warn(this,"Не удалось сохранить файл.");
                return;
            }
            Policy.warn(this,"Текст сохранён.");
        },"Syllaba-export").start();
    }
}
