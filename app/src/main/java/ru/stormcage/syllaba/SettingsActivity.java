package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.*;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.widget.*;

public final class SettingsActivity extends Page {
    private static final String[] STOPS = {
        "Вручную", "Через 1,5 секунды тишины", "Через 3 секунды тишины", "Через 6 секунд тишины","Через 10 секунд тишины","Через 30 секунд тишины"};
    private static final int[] MS = {0, 1500, 3000, 6000, 10000, 30000};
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
        body.removeAllViews();
        toolbar("Настройки", true);
        LinearLayout speech = card("Распознавание");
        link(speech, "Языки и модели", Prefs.title(Prefs.language(this)), () -> chooseLanguage(this::draw));
        divider(speech);
        link(speech,"Модели для задач",ModelTasksActivity.summary(this),
            () -> open(new Intent(this,ModelTasksActivity.class)));
        divider(speech);
        int target = Prefs.silence(this), idx = 0;
        for (int i = 1; i < MS.length; i++)
            if (MS[i] == target)
                idx = i;
        int current = idx;
        link(speech, "Завершение записи", STOPS[idx],
            ()
                -> new AlertDialog.Builder(this)
                       .setTitle("Остановка записи")
                       .setSingleChoiceItems(STOPS, current,
                           (dlg, i) -> {
                               Prefs.get(this).edit().putInt("silence", MS[i]).apply();
                               dlg.dismiss();
                               draw();
                           })
                       .setNegativeButton("Отмена", null)
                       .show());
        divider(speech);
        link(speech, "Свой словарь",
            Prefs.vocabulary(this).isEmpty() ? "Имена, термины и названия" : "Используется в обоих проходах",
            () -> open(new Intent(this,ReplacementsActivity.class).putExtra(ReplacementsActivity.EXTRA_TERMS,true)));
        divider(speech);
        link(speech,"Автозамены",Replacements.summary(this),
            () -> startActivity(new Intent(this,ReplacementsActivity.class)));
        divider(speech);
        link(speech,"Голосовые команды",VoiceOptionsActivity.summary(this),
            () -> open(new Intent(this,VoiceOptionsActivity.class)));
        LinearLayout keyboard = card("Клавиатура");
        link(keyboard, "Проверка ввода", InputGuide.summary(this),
            () -> open(new Intent(this,InputGuide.class)));
        divider(keyboard);
        link(keyboard, "Как работает диктовка", "Посмотреть пример без микрофона",
            () -> startActivity(new Intent(this, PreviewActivity.class)));
        divider(keyboard);
        toggle(keyboard, "Запись при выборе", "Включать микрофон при переходе с другой клавиатуры на Syllaba",
            "autoStart", false);
        divider(keyboard);
        toggle(keyboard, "Черновик в поле ввода", "Показывать промежуточный текст в поле, когда он включён в разделе «Запись» и не требуется подтверждение", "live", true);
        divider(keyboard);
        toggle(keyboard, "Подтверждать вставку", "Текст останется на панели до галочки или Enter", "review", false);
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
        LinearLayout setup = card("Подключение");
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
        divider(setup);
        link(setup, "Служба распознавания", serviceStatus(this),
            () -> open(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)));
        LinearLayout privacy = card("На устройстве");
        link(privacy,"Оформление",Appearance.summary(this),()->open(new Intent(this,AppearanceActivity.class)));
        divider(privacy);
        link(privacy,"Панель и жесты","Размер, движение, звуки, вибрация и клавиши",()->open(new Intent(this,PanelSettingsActivity.class)));
        divider(privacy);
        link(privacy,"Запись и производительность","Паузы, музыка и видео, тихая речь, проверка и память",()->open(new Intent(this,RecordingSettingsActivity.class)));
        divider(privacy);
        link(privacy,"Приватность и приложения","Исключения, персонализация, хранение и экспорт",()->open(new Intent(this,PrivacyActivity.class)));
        divider(privacy);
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
    private void toggle(LinearLayout list, String title, String desc, String key, boolean fallback) {
        Switch sw = new Switch(this);
        sw.setContentDescription(title);
        sw.setChecked(Prefs.option(this, key, fallback));
        sw.setOnCheckedChangeListener((v, on) -> {
            Prefs.get(this).edit().putBoolean(key, on).apply();
            if ("autoStart".equals(key))
                ((ImeSelection) getApplication()).discard();
        });
        entry(list, title, desc, sw, sw::toggle);
    }
    private void link(LinearLayout list, String title, String desc, Runnable action) {
        entry(list, title, desc, new Glyph(this, "chevron", sub), action);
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
