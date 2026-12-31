package ru.stormcage.syllaba;

import android.app.AlertDialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** The setup flow and Settings use the same controls and preference semantics. */
abstract class DictationSettingsPage extends SettingsPage {
    private static final String[] STOPS = {
        "Вручную", "Через 1,5 секунды тишины", "Через 3 секунды тишины", "Через 6 секунд тишины","Через 10 секунд тишины","Через 30 секунд тишины"};
    private static final int[] MS = {0, 1500, 3000, 6000, 10000, 30000};

    final void stopChoice(LinearLayout speech,Runnable refresh) {
        int target = Prefs.silence(this), idx = target==0?0:-1;
        for (int i = 1; i < MS.length; i++)
            if (MS[i] == target)
                idx = i;
        int current = idx;
        link(speech, "Завершение записи", idx>=0 ? STOPS[idx] : "Через "+String.valueOf(target/1000f).replace('.',',')+" с тишины",
            ()
                -> new AlertDialog.Builder(this)
                       .setTitle("Остановка записи")
                       .setSingleChoiceItems(STOPS, current,
                           (dlg, i) -> {
                               Prefs.get(this).edit().putInt("silence", MS[i]).apply();
                               dlg.dismiss();
                               refresh.run();
                           })
                       .setNegativeButton("Отмена", null)
                       .show());
    }
    final String reviewHint(boolean on) {
        if (Prefs.option(this,"copyOnly",false)) return "Включён режим копирования. Вставлять текст нужно вручную.";
        return on ? "Сначала проверьте текст в клавиатуре."
            : "Клавиатура вставит текст сразу. В отдельных полях и приложениях может потребоваться проверка.";
    }
    final void toggle(LinearLayout list, String title, String desc, String key, boolean fallback) {
        Switch sw = new Switch(this);
        sw.setChecked(Prefs.option(this, key, fallback));
        TextView summary=txt(desc,14,sub,false);
        LinearLayout row = entry(list, title, null, sw, sw::toggle);
        LinearLayout labels=(LinearLayout)row.getChildAt(0);
        add(labels,summary,WRAP,4);
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        sw.setContentDescription(title+". "+desc);
        switchRow(row,sw,key);
        sw.setOnCheckedChangeListener((v, on) -> {
            Prefs.get(this).edit().putBoolean(key, on).apply();
            if ("review".equals(key)) {
                String hint=reviewHint(on);
                summary.setText(hint);
                sw.setContentDescription(title+". "+hint);
            }
            if ("autoStart".equals(key))
                ((ImeSelection) getApplication()).discard();
        });
    }
    final void link(LinearLayout list, String title, String desc, Runnable action) {
        LinearLayout row=entry(list, title, desc, new Glyph(this, "chevron", sub), action);
        focusRow(row,row,"link/"+title);
    }
}
