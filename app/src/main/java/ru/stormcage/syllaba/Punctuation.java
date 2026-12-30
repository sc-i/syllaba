package ru.stormcage.syllaba;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Four ordered, distinct BMP keys. Editing and resetting affect the draft only. */
final class Punctuation {
    private static final String KEY = "punctuation";
    private static final String DEFAULT = ",.?!";
    private static final String SYMBOLS = ",.?!…:;—-/«»\"'@()[]№#_\\|&+=−×÷<>≤≥≠%$€£¥¢₽©®™";
    private static final String[] LABELS = {
        "Запятая", "Точка", "Вопросительный знак", "Восклицательный знак", "Многоточие",
        "Двоеточие", "Точка с запятой", "Тире", "Дефис", "Косая черта",
        "Открывающая кавычка", "Закрывающая кавычка", "Двойная кавычка", "Апостроф", "Собака",
        "Открывающая скобка", "Закрывающая скобка", "Открывающая квадратная скобка",
        "Закрывающая квадратная скобка", "Номер",
        "Решётка", "Нижнее подчёркивание", "Обратная косая черта", "Вертикальная черта", "Амперсанд",
        "Плюс", "Равно", "Минус", "Умножение", "Деление",
        "Меньше", "Больше", "Меньше или равно", "Больше или равно", "Не равно",
        "Процент", "Доллар", "Евро", "Фунт стерлингов", "Иена",
        "Цент", "Рубль", "Авторское право", "Зарегистрированный товарный знак", "Торговая марка"
    };

    static String label(char ch) {
        int i = SYMBOLS.indexOf(ch);
        return i < 0 ? "Знак препинания" : LABELS[i];
    }

    static String get(Context context) {
        String s;
        try {
            s = Prefs.get(context).getString(KEY, DEFAULT);
        } catch (ClassCastException invalidPreference) {
            return DEFAULT;
        }
        if (s == null || s.length() != DEFAULT.length()) return DEFAULT;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (SYMBOLS.indexOf(ch) < 0 || s.indexOf(ch) != i) return DEFAULT;
        }
        return s;
    }

    static void show(SettingsActivity activity, Runnable changed) {
        new Punctuation(activity, changed);
    }

    private final SettingsActivity page;
    private final Button[] slots = new Button[DEFAULT.length()];
    private final Button[] palette = new Button[SYMBOLS.length()];
    private final TextView current;
    private final int visible, keyColor;
    private char[] draft;
    private int selected, pressed = -1;

    private Punctuation(SettingsActivity a, Runnable changed) {
        page = a;
        draft = get(a).toCharArray();
        int screen = a.getResources().getConfiguration().screenWidthDp;
        visible = screen >= 410 ? 4 : screen >= 360 ? 3 : 2;
        int width = Math.min(448, screen - 24);
        keyColor = Design.surfaceAlt(a);

        Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle("Знаки препинания");
        LinearLayout box = a.column();
        box.setPadding(a.d(16), a.d(12), a.d(16), a.d(14));
        LinearLayout header = a.row();
        a.grow(header, a.txt("Знаки препинания", 20, a.ink, true), Page.WRAP);
        header.addView(a.button("Сбросить", Color.TRANSPARENT, a.accentColor, () -> {
            draft = DEFAULT.toCharArray();
            selected = 0;
            render();
            box.announceForAccessibility("Восстановлены стандартные знаки");
        }), a.d(94), a.d(48));
        a.add(box, header, Page.WRAP, 0);

        ScrollView scroll = new ScrollView(a);
        LinearLayout body = a.column();
        scroll.addView(body, Page.FULL, Page.WRAP);
        box.addView(scroll, new LinearLayout.LayoutParams(Page.FULL, Page.WRAP, 1));
        String hint = "Выберите клавишу и знак. Для перестановки перетащите клавишу.";
        if (visible < 4) hint += visible == 3 ? " На клавиатуре видны первые три знака."
                                              : " На клавиатуре видны первые два знака.";
        a.add(body, a.txt(hint, 14, a.sub, false), Page.WRAP, 4);
        LinearLayout preview = a.row();
        preview.setMotionEventSplittingEnabled(false);
        a.add(body, preview, Page.WRAP, 14);
        for (int i = 0; i < slots.length; i++) {
            final int index = i;
            if (i != 0) a.spacer(preview, 6);
            Button slot = slots[i] = key();
            slot.setOnClickListener(v -> { selected = index; render(); });
            slot.setOnTouchListener((v, event) -> drag(index, event));
            a.grow(preview, slot, 56);
        }
        current = a.txt("", 14, a.accentColor, true);
        current.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        a.add(body, current, Page.WRAP, 16);
        int columns = width >= 296 ? 5 : 4;
        for (int start = 0; start < palette.length; start += columns) {
            LinearLayout row = a.row();
            a.add(body, row, Page.WRAP, 6);
            for (int j = 0; j < columns; j++) {
                if (j != 0) a.spacer(row, 6);
                int i = start + j;
                char ch = SYMBOLS.charAt(i);
                Button key = palette[i] = key();
                key.setText(String.valueOf(ch));
                key.setOnClickListener(v -> replace(ch));
                a.grow(row, key, 48);
            }
        }
        LinearLayout actions = a.row();
        a.grow(actions, a.button("Отмена", Color.TRANSPARENT, a.ink, dialog::dismiss), 48);
        a.spacer(actions, 8);
        a.grow(actions, a.button("Сохранить", a.accentColor, Design.onAccent(a), () -> {
            Prefs.get(a).edit().putString(KEY, new String(draft)).apply();
            dialog.dismiss();
            changed.run();
        }), 48);
        a.add(box, actions, Page.WRAP, 14);
        render();
        dialog.setContentView(box);
        dialog.getWindow().setBackgroundDrawable(Design.shape(a.panelColor, 28, a));
        dialog.show();
        dialog.getWindow().setLayout(a.d(width), Page.WRAP);
    }

    private Button key() {
        Button button = new Button(page, null, android.R.attr.borderlessButtonStyle);
        button.setPadding(0, 0, 0, 0);
        button.setGravity(Gravity.CENTER);
        button.setAllCaps(false);
        button.setSingleLine();
        button.setTextSize(23);
        button.setBackground(Design.ripple(page, keyColor, 14));
        return button;
    }

    private void replace(char ch) {
        for (int i = 0; i < draft.length; i++) {
            if (draft[i] == ch) {
                draft[i] = draft[selected];
                break;
            }
        }
        draft[selected] = ch;
        render();
    }

    private void render() {
        String value = new String(draft);
        for (int i = 0; i < slots.length; i++) {
            boolean active = i == selected;
            Button key = slots[i];
            key.setText(String.valueOf(draft[i]));
            key.setSelected(active);
            key.setTextColor(active ? Design.onAccent(page) : i < visible ? page.ink : page.sub);
            key.setBackground(Design.ripple(page, active ? page.accentColor : keyColor, 16));
            key.setContentDescription("Клавиша " + (i + 1) + " из 4. " + label(draft[i])
                + (i < visible ? "" : ". Скрыта на узком экране"));
        }
        current.setText("Клавиша " + (selected + 1) + " · " + label(draft[selected]));
        for (int i = 0; i < palette.length; i++) {
            char ch = SYMBOLS.charAt(i);
            int position = value.indexOf(ch);
            palette[i].setSelected(position == selected);
            palette[i].setTextColor(position < 0 ? page.ink : page.accentColor);
            palette[i].setContentDescription(label(ch) + (position >= 0 && position != selected
                ? ". Поменять местами клавиши " + (selected + 1) + " и " + (position + 1) : ""));
        }
    }

    // TalkBack and physical keyboards use performClick and the same swap via the palette.
    private boolean drag(int from, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pressed = from;
            slots[from].setPressed(true);
            return true;
        }
        if (pressed < 0) return true;
        if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1) {
            slots[pressed].setPressed(false);
            pressed = -1;
            return true;
        }
        float x = slots[from].getLeft() + event.getX();
        int target = -1;
        if (event.getY() >= 0 && event.getY() < slots[from].getHeight())
            for (int i = 0; i < slots.length; i++)
                if (x >= slots[i].getLeft() && x < slots[i].getRight()) target = i;
        if (action == MotionEvent.ACTION_UP) {
            slots[pressed].setPressed(false);
            pressed = -1;
            if (target == from) slots[from].performClick();
            else if (target >= 0) {
                selected = target;
                replace(draft[from]);
            }
        } else if (target != pressed || !slots[pressed].isPressed()) {
            slots[pressed].setPressed(false);
            if (target < 0) return true;
            slots[from].getParent().requestDisallowInterceptTouchEvent(true);
            pressed = target;
            slots[target].setPressed(true);
        }
        return true;
    }
}
