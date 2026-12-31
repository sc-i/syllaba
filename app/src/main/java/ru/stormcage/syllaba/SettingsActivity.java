package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.*;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.widget.*;
import android.view.View;

public final class SettingsActivity extends DictationSettingsPage {
    @Override
    protected void onResume() {
        super.onResume();
        draw();
        if (getIntent().getBooleanExtra("showLanguages",false)) {
            getIntent().removeExtra("showLanguages");
            LanguagePicker.show(this,this::draw,ModelRoute.keyboardTarget(this));
        }
    }
    static String applicationLabel(Context context) {
        try {
            String version=context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;
            if(version!=null && !version.isEmpty()) return "Syllaba "+version;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        return "Syllaba";
    }
    private void draw() {
        rebuild(this::populate);
    }
    private void populate() {
        String section = getIntent().getStringExtra("section");
        if ("keyboard".equals(section)) { keyboardOptions(); return; }
        if ("words".equals(section)) { writingOptions(); return; }
        if ("more".equals(section)) { advancedOptions(); return; }
        heading("Настройки");
        LinearLayout speech = column();
        add(body, speech, WRAP, 12);
        link(speech, "Язык диктовки", Prefs.title(Prefs.language(this)), () -> chooseLanguage(this::draw));
        divider(speech);
        toggle(speech, "Проверять перед вставкой", reviewHint(Prefs.option(this,"review",false)), "review", false);
        divider(speech);
        stopChoice(speech,this::draw);
        LinearLayout groups = card(null);
        link(groups, "Быстрая настройка", "Режим вставки, микрофон и клавиатура",
            () -> open(new Intent(this,QuickStartActivity.class)));
        divider(groups);
        link(groups, "Клавиатура", enabled() ? "Ввод, жесты и переключение" : "Подключить для диктовки в других приложениях", () -> section("keyboard"));
        divider(groups);
        link(groups, "Слова и команды", "Имена, замены и голосовые команды", () -> section("words"));
        divider(groups);
        link(groups, "Оформление", Appearance.summary(this), () -> open(new Intent(this, AppearanceActivity.class)));
        divider(groups);
        link(groups, "Приватность и приложения", "История, записи и исключения", () -> open(new Intent(this, PrivacyActivity.class)));
        divider(groups);
        link(groups, "Дополнительно", "Звук, модели и особые правила ввода", () -> section("more"));
    }
    private void heading(String title) {
        LinearLayout bar = row();
        View back=glyph("back", "Назад", ink, panelColor, this::finish);
        back.setTag("settings/back");
        bar.addView(back, d(48), d(48));
        spacer(bar, 14);
        TextView name = txt(title, 24, ink, true);
        name.setLetterSpacing(-.02f);
        if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        grow(bar, name, WRAP);
        bar.setMinimumHeight(d(56));
        add(body, bar, WRAP, 0);
    }
    private void section(String name) {
        open(new Intent(this, SettingsActivity.class).putExtra("section", name));
    }
    private void writingOptions() {
        heading("Слова и команды");
        LinearLayout speech = card(null);
        link(speech, "Свой словарь",
            Prefs.vocabulary(this).isEmpty() ? "Имена, термины и названия" : "Используется в обоих проходах",
            () -> open(new Intent(this,ReplacementsActivity.class).putExtra(ReplacementsActivity.EXTRA_TERMS,true)));
        divider(speech);
        link(speech,"Автозамены",Replacements.summary(this),
            () -> startActivity(new Intent(this,ReplacementsActivity.class)));
        divider(speech);
        link(speech,"Голосовые команды",VoiceOptionsActivity.summary(this),
            () -> open(new Intent(this,VoiceOptionsActivity.class)));
    }
    private void keyboardOptions() {
        heading("Клавиатура");
        connection();
        LinearLayout keyboard = card("Во время диктовки");
        link(keyboard,"Панель и жесты","Размер, движение, звуки и клавиши",()->open(new Intent(this,PanelSettingsActivity.class)));
        divider(keyboard);
        toggle(keyboard, "Запись при выборе", "Включать микрофон при переходе с другой клавиатуры на Syllaba",
            "autoStart", false);
        divider(keyboard);
        DraftDisplay display=Prefs.draftDisplay(this);
        link(keyboard,"Когда показывать текст",display.label,()->chooseDraftDisplay(display));
        divider(keyboard);
        toggle(
            keyboard, "Вернуться к раскладке", "После вставки открыть выбранную клавиатуру", "back", false);
        divider(keyboard);
        link(keyboard,"Клавиатура для возврата",returnLabel(this),this::chooseReturn);
        divider(keyboard);
        String marks = Punctuation.get(this);
        link(keyboard, "Знаки препинания", String.join("   ", marks.substring(0,1), marks.substring(1,2),
            marks.substring(2,3), marks.substring(3,4)), () -> Punctuation.show(this, this::draw));
        divider(keyboard);
        toggle(keyboard, "Виброотклик", "При нажатии на кнопки диктовки", "haptic", true);
        divider(keyboard);
        toggle(keyboard, "Умная замена", "При замене выделения учитывать регистр, пробелы и знаки рядом", "smart", true);
        divider(keyboard);
        entry(keyboard, "Жесты", "Удерживайте микрофон до конца фразы. " + MicTouch.hint(keyboard) + " Сдвиньте вверх для фиксации. Проведите по пробелу, чтобы сдвинуть курсор. Коснитесь языка для быстрого выбора. На паузе можно сменить язык повторной проверки только для этой записи.", null, null);
        if (getResources().getConfiguration().keyboard == android.content.res.Configuration.KEYBOARD_QWERTY) {
            divider(keyboard);
            entry(keyboard,"Физическая клавиатура",
                "Enter завершает запись, Esc отменяет. В режиме проверки выделите слово двойным касанием или удерживайте Shift со стрелками. Ctrl + A выделит весь черновик. Shift + Enter добавит строку, Enter вставит текст. Tab и стрелки выбирают кнопки. В списке языков работают стрелки, Enter и Esc.",null,null);
        }
    }
    private void connection() {
        LinearLayout setup = card(null);
        link(setup, "Проверить подключение", InputGuide.summary(this), () -> open(new Intent(this,InputGuide.class)));
        divider(setup);
        if (!permission()) {
            link(setup, "Разрешить микрофон", "Доступ нужен для записи", this::microphone);
            divider(setup);
        }
        link(setup, enabled() ? "Выбрать клавиатуру" : "Включить Syllaba", "Системный список способов ввода",
            () -> {
                if (enabled())
                    picker();
                else
                    openIme();
            });
        divider(setup);
        link(setup, "Samsung и One UI", oneUiReady(this)
            ? "Автозапуск и возврат через 3 секунды тишины"
            : "Настроить быстрый переход с клавиатуры Samsung", () -> samsung(this));
    }
    private void advancedOptions() {
        heading("Дополнительно");
        LinearLayout models = card("Распознавание");
        link(models, "Модели для задач", ModelTasksActivity.summary(this), () -> open(new Intent(this, ModelTasksActivity.class)));
        divider(models);
        link(models, "Запись и производительность", "Паузы, тихая речь, проверка и память", () -> open(new Intent(this,RecordingSettingsActivity.class)));
        divider(models);
        link(models, "Служба распознавания", serviceStatus(this), () -> open(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));
        LinearLayout privacy = card("Правила ввода");
        toggle(privacy,"Только текстовые поля","Запретить диктовку телефонных номеров, дат и чисел","textOnly",false);
        divider(privacy);
        toggle(privacy,"Не диктовать адреса почты","Запретить запись в полях адреса электронной почты","blockEmail",false);
        divider(privacy);
        toggle(privacy,"Правка во время речи","Можно печатать в редакторе Syllaba, пока идёт запись. На паузе правка доступна всегда.","editLive",false);
        divider(privacy);
        toggle(privacy,"Выделять вставку","После подтверждения, если редактор поддерживает выделение","selectResult",false);
        divider(privacy);
        toggle(privacy,"Вернуться при скрытии","Переключать клавиатуру и при закрытии голосовой панели","returnHidden",false);
        TextView t = txt(
            applicationLabel(this)+"   ·   TinyASR   ·   GPLv3+\n\nПо умолчанию «Авто» выбирает русский или английский. Выберите языки внутри одного пакета для автоматического определения. "
            + "Запись до 5 минут обрабатывается в памяти. После остановки модель ещё раз распознаёт всю "
            + "фразу.\n\nМодели можно установить из файла. Передача текста — только по выбору пользователя. Хранение записей и история по умолчанию выключены. Приложение получает текст при вводе в его "
            + "поле, включая черновик, если он включён. Для паролей диктовка отключена.",
            14, sub, false);
        t.setPadding(0, d(12), 0, d(12));
        add(privacy, t, WRAP, 0);
    }
    private void dictionary() {
        EditText input = new EditText(this);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setTextSize(17);
        input.setHint("Например, GitHub, Open Source, Невский проспект");
        input.setText(Prefs.vocabulary(this));
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(800)});
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(d(20), d(6), d(20), 0);
        wrap.addView(input, FULL, WRAP);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("Свой словарь")
            .setMessage("Перечислите имена, названия и термины через запятую. Подсказки действуют в редакторе и клавиатуре Syllaba. Внешние запросы Android их не используют. Словарь "
                        + "хранится на этом устройстве.")
            .setView(wrap)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить",null)
            .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String terms=Lexicon.valid(input.getText().toString(),true).trim();
                Prefs.get(this).edit().putString("vocabulary",terms).apply();
                dialog.dismiss();
                draw();
            } catch(Lexicon.Invalid ex) {input.setError(ex.getMessage());}
        });
    }
    private static boolean oneUiReady(Page page) {
        return Prefs.option(page, "autoStart", false) && Prefs.option(page, "back", false)
            && Prefs.silence(page) == 3000;
    }
    static String returnLabel(Page page) {
        String choice = ImeSelection.returnChoice(page);
        if (choice.isEmpty()) return "Предыдущая клавиатура";
        for (android.view.inputmethod.InputMethodInfo ime : ImeSelection.returnKeyboards(page)) {
            if (choice.equals(ime.getId())) return ime.loadLabel(page.getPackageManager()).toString();
        }
        return "Выбранная клавиатура выключена · используется предыдущая";
    }
    private void chooseDraftDisplay(DraftDisplay current) {
        DraftDisplay[] modes=DraftDisplay.values();
        String[] labels=new String[modes.length];
        for(int i=0;i<labels.length;i++) labels[i]=modes[i].label;
        new AlertDialog.Builder(this).setTitle("Когда показывать текст")
            .setSingleChoiceItems(labels,current.ordinal(),(dialog,index)->{
                DraftDisplay selected=modes[index];
                Prefs.get(this).edit().putBoolean("live",selected.composes())
                    .putBoolean("stablePreview",selected==DraftDisplay.STABLE)
                    .putBoolean("deferPreview",selected==DraftDisplay.AFTER).apply();
                dialog.dismiss();
                draw();
            })
            .setNegativeButton("Отмена",null).show();
    }

    private void chooseReturn() {
        java.util.List<android.view.inputmethod.InputMethodInfo> available = ImeSelection.returnKeyboards(this);
        CharSequence[] names = new CharSequence[available.size()+1];
        names[0] = "Предыдущая клавиатура";
        String chosen = ImeSelection.returnChoice(this);
        int selected = 0;
        for (int i=0; i<available.size(); i++) {
            android.view.inputmethod.InputMethodInfo ime = available.get(i);
            names[i+1] = ime.loadLabel(getPackageManager());
            if (ime.getId().equals(chosen)) selected = i+1;
        }
        new AlertDialog.Builder(this).setTitle("Клавиатура для возврата")
            .setSingleChoiceItems(names,selected,(dialog,index) -> {
                Prefs.get(this).edit().putString("returnKeyboard",index == 0 ? "" : available.get(index-1).getId()).apply();
                dialog.dismiss();
                draw();
            }).setNegativeButton("Отмена",null).show();
    }
    static String serviceStatus(Page page) {
        try {
            String id = Settings.Secure.getString(page.getContentResolver(), "voice_recognition_service");
            if (id != null && !id.isEmpty()) {
                if (new ComponentName(page, VoiceService.class).equals(ComponentName.unflattenFromString(id)))
                    return "Android использует Syllaba для системного распознавания";
                return "В Android выбрана другая служба";
            }
        } catch (SecurityException ignored) {
            // Some Android builds hide this setting from ordinary applications.
        }
        return "Выбор службы распознавания в Android";
    }
    static void samsung(Page page) {
        boolean ready = oneUiReady(page);
        String info = "В «Общих настройках» откройте «Список клавиатур и по умолчанию». Включите Syllaba "
            + "и кнопку клавиатуры на панели навигации.\n\nВ поле ввода нажмите кнопку смены клавиатуры внизу экрана "
            + "и выберите Syllaba. Кнопка микрофона Samsung может предлагать только Samsung и Google.\n\n"
            + (ready ? "Быстрый режим включён. " : "В быстром режиме ")
            + (ready ? "Микрофон" : "микрофон")
            + " включается при выборе Syllaba. Через 3 секунды тишины запись остановится. После вставки откроется выбранная клавиатура. При необходимости укажите Samsung в «Клавиатура для возврата»."
            + (Prefs.option(page, "review", false) ? " Подтверждение галочкой останется включено." : "");
        AlertDialog.Builder dialog = new AlertDialog.Builder(page)
            .setTitle("Диктовка на Samsung")
            .setMessage(info)
            .setNegativeButton("Закрыть", null)
            .setNeutralButton("Клавиатуры", (dlg, i) -> page.openIme());
        if (!ready) {
            dialog.setPositiveButton("Включить быстрый режим", (dlg, i) -> {
                Prefs.get(page).edit().putBoolean("autoStart", true).putBoolean("back", true)
                    .putInt("silence", 3000).apply();
                ((ImeSelection) page.getApplication()).discard();
                if (page instanceof SettingsActivity)
                    ((SettingsActivity) page).draw();
                Toast.makeText(page, "Быстрый режим включён", Toast.LENGTH_SHORT).show();
            });
        }
        dialog.show();
    }
}
