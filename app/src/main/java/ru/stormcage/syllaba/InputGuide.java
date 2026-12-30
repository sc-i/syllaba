package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.net.Uri;
import android.os.PowerManager;
import android.view.View;
import java.util.Map;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;

import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.Gravity;
import static ru.stormcage.syllaba.Design.*;

public final class InputGuide extends Page {
    static boolean keyboard(Context c) {
        Configuration config=c.getResources().getConfiguration();
        return config.keyboard == Configuration.KEYBOARD_QWERTY &&
            config.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES;
    }
    static boolean hidden(Context c) {
        try {
            return keyboard(c) && Settings.Secure.getInt(c.getContentResolver(),
                "show_ime_with_hard_keyboard",-1)==0;
        } catch(SecurityException e){return false;}
    }
    static String advice(Context c){
        if (hidden(c)) return "Экранная клавиатура скрыта. Если строки в списке недоступны, включите «Экранная клавиатура», затем откройте список снова. После ввода её можно скрыть.";
        return "При подключённой обложке на некоторых планшетах выбор недоступен, пока выключена «Экранная клавиатура». Этот переключатель находится в списке или в настройках физической клавиатуры.";
    }
    static void physical(Page p){
        p.open(new Intent(Settings.ACTION_HARD_KEYBOARD_SETTINGS));
    }
    static void picker(Page p){
        if (!hidden(p) || !"samsung".equalsIgnoreCase(Build.MANUFACTURER)) {
            p.getSystemService(android.view.inputmethod.InputMethodManager.class).showInputMethodPicker();
            return;
        }
        new AlertDialog.Builder(p).setTitle("Клавиатура подключена")
            .setMessage(advice(p)).setPositiveButton("Открыть список",(d,i)->
                p.getSystemService(android.view.inputmethod.InputMethodManager.class).showInputMethodPicker())
            .setNeutralButton("Настройки",(d,i)->physical(p)).setNegativeButton("Отмена",null).show();
    }
    static String blocker(Context context) {
        return blocker(context,Prefs.language(context));
    }
    static String blocker(Context context,String language) {
        String task=context instanceof VoiceIme?ModelRoute.KEYBOARD:context instanceof RecognizeActivity?ModelRoute.SERVICE:ModelRoute.EDITOR;
        Languages.Pack pack=ModelRoute.resolve(context,task,language);
        if(pack==null && !ModelRoute.id(context,task).isEmpty())
            return "Пакет недоступен. Выберите замену в настройках «Модели для задач».";
        return InputStatus.check(InputStatus.abi(),pack,context.getNoBackupFilesDir().getUsableSpace(),
            ModelFiles.missing(context,pack!=null && pack.builtin()));
    }
    static String summary(Context context) {
        String issue=InputStatus.microphone(context);
        if (!issue.isEmpty()) return issue;
        issue=blocker(context);
        if (!issue.isEmpty()) return issue;
        if (hidden(context)) return "Клавиатура подключена · экранная скрыта";
        if (context instanceof Page && !((Page)context).enabled()) return "Включите Syllaba в списке клавиатур";
        if (Engine.busy()) return "Модель занята · проверка ввода";
        if (!Engine.lastIssue().isEmpty()) return "Последняя диктовка · проверить ввод";
        return "Микрофон, клавиатура и возврат";
    }
    private void row(LinearLayout card,String name,String detail,Runnable action) {
        if (card.getChildCount()>0) divider(card);
        LinearLayout item=entry(card,name,detail,action==null?null:new Glyph(this,"chevron",sub),action);
        if (action!=null) {
            item.setContentDescription(name+(detail==null?"":". "+detail));
            item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
    }
    private void appAccess() {
        open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
    }
    private void options() { open(new Intent(this,SettingsActivity.class)); }
    private void languages() { chooseLanguage(this::draw); }
    private boolean expanded, keyboards, details;
    private String preparation="";
    @Override protected void onResume() {
        super.onResume();
        draw();
    }
    private void draw() {
        body.removeAllViews();
        toolbar("Проверка ввода",true);
        TextView lead=txt(summary(this),17,accentColor,true);
        lead.setGravity(Gravity.CENTER);
        lead.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(body,lead,WRAP,10);
        String mic=InputStatus.microphone(this), issue=blocker(this);
        InputStatus.Keyboards ime=new InputStatus.Keyboards(this);
        LinearLayout c=card("Готовность");
        if (!permission()) {
            row(c,"Разрешить микрофон","Доступ нужен для записи. После выдачи разрешения нажмите микрофон сами.",this::microphone);
            row(c,"Разрешения приложения","В настройках Android откройте «Разрешения» и выберите микрофон.",this::appAccess);
        } else if (!mic.isEmpty()) {
            row(c,"Проверить микрофон",mic+". Проверьте переключатель микрофона в быстрых настройках Android и завершите звонок.",this::appAccess);
        }
        if (!Engine.lastIssue().isEmpty()) row(c,"Последняя ошибка диктовки",Engine.lastIssue(),null);
        if (!VoiceService.lastIssue().isEmpty()) row(c,"Последняя ошибка службы",VoiceService.lastIssue(),null);
        if (!ime.enabled) row(c,"Включить Syllaba","Разрешите способ ввода в списке Android. В редакторе приложения можно диктовать и без смены клавиатуры.",this::openIme);
        else if (!ime.voice) row(c,"Проверить голосовой подтип","Клавиатура включена. Android не сообщил об активном подтипе голосового ввода.",this::openIme);
        if (hidden(this)) row(c,"Включить показ на экране",advice(this),()->physical(this));
        Languages.Pack pack=ModelRoute.resolve(this,ModelRoute.EDITOR,Prefs.language(this));
        String model=pack==null?"Пакет недоступен":pack.id.equals(Engine.prepared())?"В памяти · "+pack.id:
            "На устройстве · "+pack.id;
        row(c,"Языки и модели",Prefs.title(Prefs.language(this))+"\n"+(issue.isEmpty()?model:issue),this::languages);
        if (issue.isEmpty() && pack!=null && !pack.id.equals(Engine.prepared()) && !Engine.busy()) {
            row(c,"Проверить и подготовить модель",preparation.isEmpty()?"Локально, без запуска микрофона.":preparation,()->{
                Engine.prepare(this,message->{
                    if (isFinishing() || isDestroyed()) return;
                    preparation=message;
                    draw();
                });
            });
        }
        if (!preparation.isEmpty() && pack!=null && pack.id.equals(Engine.prepared())) preparation="";
        if (ime.enabled) row(c,"Выбрать клавиатуру","Сейчас · "+ime.current,this::picker);
        String ready=(mic.isEmpty()?"Микрофон разрешён. ":"")+(ime.voice?"Голосовой ввод включён. ":"");
        row(c,expanded?"Свернуть подробности":"Подробности проверки",ready+"Проверка не ведёт запись.",()->{
            expanded=!expanded;
            draw();
        });
        if (expanded) diagnostics(c,pack,ime);
        add(body,button("Проверить ещё раз",surfaceAlt(this),accentColor,this::draw),48,12);
        if (keyboard(this)) {
            LinearLayout hard=card("Физическая клавиатура");
            row(hard,"Настройки клавиатуры",advice(this),()->physical(this));
            row(hard,"Enter и Esc","Enter завершает запись. В режиме проверки Enter вставляет текст, Esc отменяет, Shift + Enter добавляет строку.",null);
            row(hard,"Правка черновика","Дважды коснитесь слова или выделите его сочетанием Ctrl + Shift со стрелкой. Введите замену. Ctrl + Z вернёт исходный текст и выделение.",null);
        }
        LinearLayout calls=card("Как вызвать диктовку");
        row(calls,"В поле ввода","Включите Syllaba, поставьте курсор и откройте системный список клавиатур. Выберите Syllaba и нажмите микрофон. При автозапуске запись начнётся при выборе.",this::openIme);
        row(calls,"Служба распознавания",InputStatus.handler(this)+". Язык запроса имеет приоритет над профилем службы. Клиент может вызвать Syllaba напрямую.",()->open(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));
        row(calls,"После вставки",Prefs.option(this,"back",false)?SettingsActivity.returnLabel(this):"Оставаться в Syllaba. В настройках можно выбрать клавиатуру для возврата.",this::options);
        row(calls,keyboards?"Скрыть способы переключения":"Кнопка микрофона и глобус","Кнопкой микрофона управляет текущая клавиатура.",()->{keyboards=!keyboards;draw();});
        if (keyboards) keyboardRoutes(calls,ime);
        timing();
        add(body,button("Пример без микрофона",surfaceAlt(this),accentColor,()->open(new Intent(this,PreviewActivity.class))),48,16);
    }
    private void diagnostics(LinearLayout card,Languages.Pack pack,InputStatus.Keyboards ime) {
        row(card,"Разрешения приложения","Проверить доступ к микрофону в Android.",this::appAccess);
        row(card,"Включённые клавиатуры","Выбрана · "+ime.current+
            (ime.voice?"\nГолосовой подтип Syllaba включён":""),this::openIme);
        String abi=InputStatus.abi();
        row(card,"Сборка и процессор","Android "+Build.VERSION.RELEASE+" · API "+Build.VERSION.SDK_INT+
            " · "+(abi.isEmpty()?"неподдерживаемая ABI":abi)+("armeabi-v7a".equals(abi)?" · нужен NEON":"")+
            "\nОсновная версия требует Android 8+. Legacy работает с Android 4.0.3 на 32-битных ARMv7 с NEON и x86. В Legacy только встроенные языки, без системной службы.",null);
        long missing=ModelFiles.missing(this,pack!=null && pack.builtin());
        row(card,"Память и модель","TinyASR · API "+ModelCatalog.API+
            (Engine.prepared().isEmpty()?" · модель выгружена":" · в памяти "+Engine.prepared())+
            "\nОсталось распаковать · "+Languages.formatSize(missing)+
            "\nСвободно · "+Languages.formatSize(getNoBackupFilesDir().getUsableSpace())+
            (RecordingLimits.low(this)?"\nМало оперативной памяти. Закройте другие приложения.":""),this::languages);
        PowerManager power=getSystemService(PowerManager.class);
        if (power!=null) row(card,"Энергосбережение",
            (power.isPowerSaveMode()?"Включено":"Выключено")+
            (power.isIgnoringBatteryOptimizations(getPackageName())?" · ограничение батареи снято":" · действует системная оптимизация")+
            ". Важно при замедлении обработки.",this::appAccess);
        String stop=Prefs.silence(this)==0?"вручную":String.valueOf(Prefs.silence(this)/1000f).replace(".0","").replace('.',',')+" с тишины";
        row(card,"Запуск и остановка",(Prefs.option(this,"autoStart",false)?"Запуск при выборе":"Запуск по кнопке")+
            " · "+stop+"\nДо пяти минут звука. Паузы в лимит не входят."+
            (Prefs.option(this,"review",false)?" Вставка по галочке или Enter.":" Вставка после проверки."),this::options);
        row(card,"Звук, текст и команды","Звук обрабатывается в памяти. Команды и словарь применяются локально. Поле ввода получает результат и, если включено, черновик. Служба возвращает текст клиенту. "+
            (ModelDownload.online(this)?"Только загрузка пакета по вашей просьбе обращается к Hugging Face.":"В этой сборке нет разрешения на интернет. Установите архив через выбор файла."),null);
        row(card,"Если нет текста","Проверьте системный переключатель микрофона и завершите звонок. Если индикатор движется, попробуйте фразу на выбранном языке. Внешний вход Android 13+ принимает PCM16, моно, 16 кГц. Ошибка потока не включает микрофон.",null);
    }
    private void keyboardRoutes(LinearLayout card,InputStatus.Keyboards ime) {
        if (!ime.others.isEmpty()) row(card,"Другие включённые клавиатуры",String.join("\n",ime.others)+
            "\nВерсии сообщает Android. Наличие в списке не подтверждает вызов Syllaba через микрофон.",null);
        row(card,"Samsung и One UI","В «Общих настройках» найдите «Список клавиатур и по умолчанию». Включите кнопку клавиатуры на панели навигации. В поле поиска откройте этот список. У поиска One UI может быть собственный обработчик микрофона.",()->SettingsActivity.samsung(this));
        row(card,"Gboard и Typewise","Если микрофон открывает встроенный движок, выберите Syllaba через кнопку клавиатуры внизу экрана. Если глобус меняет только языки, откройте список Android.",this::picker);
        row(card,"SwiftKey","Если в вашей версии есть совместный голосовой ввод, проверьте его в настройках расширенного ввода. Отключение не гарантирует выбор Syllaba. Перейти напрямую можно через список клавиатур Android.",this::picker);
        row(card,"HeliBoard, FlorisBoard, AnySoftKeyboard и AOSP","Проверьте выбор голосового ввода в настройках вашей версии. Если клавиатура поддерживает системный голосовой подтип, включите Syllaba в Android. Иначе откройте системный список.",this::openIme);
        row(card,"FUTO, Unexpected Keyboard и Grammarly","Если в FUTO доступен выбор внешнего голосового ввода, проверьте его вместо встроенного. Для прямого перехода к Syllaba из любой раскладки используйте список Android у курсора.",this::picker);
        row(card,"Обработчик голосового запроса","Приложение может запускать отдельное окно распознавания. Если Android запомнил другой выбор, откройте страницу той программы и проверьте раздел «Открывать по умолчанию». Название раздела зависит от системы.",()->open(new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)));
        row(card,"Возврат к раскладке",(Build.VERSION.SDK_INT>=28?"На Android 9+ Syllaba запрашивает предыдущую клавиатуру.":"На Android 8 Syllaba запрашивает последний способ ввода.")+
            " Можно явно выбрать клавиатуру для возврата. Если переключение недоступно, появится системный список.",this::options);
    }
    private void timing() {
        LinearLayout durations=card("Скорость на этом устройстве");
        row(durations,"Последняя диктовка",SessionTiming.report(),null);
        if (!SessionTiming.available()) return;
        row(durations,details?"Скрыть распределение":"Сравнить по моделям","В памяти до "+SessionTiming.CAPACITY+
            " успешных диктовок без текста и звука.",()->{details=!details;draw();});
        if (details) {
            for (Map.Entry<String,String> group:SessionTiming.distributions().entrySet())
                row(durations,group.getKey(),group.getValue(),null);
            row(durations,"Как читать время","Доля рассчитана по последним диктовкам. Указаны медиана, минимум и максимум, затем число измерений и среднее. Первый текст отсчитывается с начала ввода и включает ожидание речи. Вставка исключает ручную правку. Скрытие измеряется от запроса смены до исчезновения панели Syllaba. Момент появления другой клавиатуры Android не сообщает.",null);
            row(durations,"Коэффициент RTF","Длительность этапа делится на длительность звука. Первый этап включает запись и паузы, второй показывает время проверки. Значение 0,5 означает полсекунды на секунду звука.",null);
        }
        row(durations,"Сбросить замеры","Удалить интервалы из оперативной памяти.",()->{SessionTiming.clear();details=false;draw();});
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results) {
        super.onRequestPermissionsResult(code,names,results);
        if (code==10) draw();
    }
}
