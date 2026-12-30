package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Page.WRAP;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Temporary SAF grants only. Both import and export use an explicit, fixed snapshot. */
final class LexiconTransfer {
    private static final int IMPORT = 501, EXPORT = 502, CSV_TERMS = 503, CSV_RULES = 504;
    private static final String TITLE = "Перенос словаря и замен";
    private final Page page;
    private final Runnable refresh;
    private String pendingExport;
    private boolean busy;
    private Object review;

    LexiconTransfer(Page page, Runnable refresh, Bundle state) {
        this.page = page;
        this.refresh = refresh;
        if (state != null) pendingExport = state.getString("lexicon.export");
    }

    void saveState(Bundle state) {
        if (pendingExport != null) state.putString("lexicon.export", pendingExport);
    }

    Object currentReview() { return review; }

    void resumeReview(Lexicon.Merge previous) {
        if (previous.local.same(Lexicon.read(page))) showReview(previous);
        else preview(previous.incoming);
    }

    void resumeReview(LexiconCsv previous) {
        if (previous.local.same(Lexicon.read(page))) showCsv(previous);
        else notice("Словарь изменился. Откройте CSV ещё раз.");
    }

    void menu() {
        if (busy) {
            notice("Подождите, идёт работа с файлом.");
            return;
        }
        Lexicon current = Lexicon.read(page);
        AlertDialog.Builder menu = new AlertDialog.Builder(page).setTitle(TITLE)
            .setNegativeButton("Отмена",null)
            .setPositiveButton("Импорт", (d,w) -> chooseImport());
        if (current.empty()) {
            menu.setMessage("Можно добавить подсказки и замены из JSON или CSV. Перед сохранением вы увидите список.");
        } else {
            menu.setMessage("В файле JSON будут только слова и автозамены. Файл не зашифрован. Храните его в надёжном месте.")
                .setNeutralButton("Экспорт", (d,w) -> {
                    try {
                        pendingExport = current.encode();
                        pick(EXPORT);
                    } catch (IOException e) {
                        notice("Проверьте длину словаря и управляющие символы.");
                    }
                });
        }
        menu.show();
    }

    private void chooseImport() {
        ScrollView scroll = new ScrollView(page);
        LinearLayout box = page.column();
        box.setPadding(page.d(22),0,page.d(22),page.d(12));
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(page).setTitle("Импорт")
            .setView(scroll).setNegativeButton("Отмена",null).create();
        page.entry(box,"JSON · словарь и замены","Файл из Syllaba",null,
            () -> { dialog.dismiss(); pick(IMPORT); });
        page.divider(box);
        page.entry(box,"CSV · подсказки","Одна колонка с именами или терминами",null,
            () -> { dialog.dismiss(); pick(CSV_TERMS); });
        page.divider(box);
        page.entry(box,"CSV · замены","Две колонки через запятую — исходная фраза и замена",null,
            () -> { dialog.dismiss(); pick(CSV_RULES); });
        page.add(box,page.txt("CSV в UTF-8 без заголовка, до 3 МБ и 1000 строк. Текст с запятой заключите в двойные кавычки.",
            14,page.sub,false),WRAP,8);
        dialog.show();
    }

    private void pick(int action) {
        Intent picker = new Intent(action == EXPORT ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(action == EXPORT ? "application/json" : "*/*");
        if (action == EXPORT) picker.putExtra(Intent.EXTRA_TITLE,"syllaba.json");
        else picker.putExtra(Intent.EXTRA_MIME_TYPES,action == IMPORT
            ? new String[]{"application/json","text/plain","application/octet-stream"}
            : new String[]{"text/csv","text/comma-separated-values","application/csv",
                "application/vnd.ms-excel","text/plain","application/octet-stream"});
        try {
            page.startActivityForResult(picker,action);
        } catch (RuntimeException e) {
            pendingExport = null;
            notice("Не удалось открыть системный выбор файлов.");
        }
    }

    void result(int request, int code, Intent data) {
        boolean csv = request == CSV_TERMS || request == CSV_RULES;
        if (request != IMPORT && request != EXPORT && !csv) return;
        String snapshot = pendingExport;
        pendingExport = null;
        if (code != Activity.RESULT_OK) return;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                || request == EXPORT && snapshot == null) {
            notice("Выберите файл ещё раз.");
            return;
        }
        busy = true;
        ContentResolver resolver = page.getContentResolver();
        new Thread(() -> {
            try {
                if (request == EXPORT) {
                    try (OutputStream out = resolver.openOutputStream(uri,"wt")) {
                        if (out == null) throw new IOException();
                        out.write(snapshot.getBytes(StandardCharsets.UTF_8));
                    }
                    finished(() -> notice("Словарь и замены сохранены в файл."));
                } else {
                    Runnable preview;
                    try (InputStream in = resolver.openInputStream(uri)) {
                        if (in == null) throw new IOException();
                        if (csv) {
                            LexiconCsv file = LexiconCsv.read(in,Lexicon.read(page),request == CSV_TERMS);
                            preview = () -> resumeReview(file);
                        } else {
                            Lexicon incoming = Lexicon.decode(in);
                            preview = () -> preview(incoming);
                        }
                    }
                    finished(preview);
                }
            } catch (Lexicon.Invalid e) {
                finished(() -> notice(e.getMessage()));
            } catch (IOException | RuntimeException e) {
                finished(() -> notice(csv ? "Не удалось прочитать CSV. Проверьте доступ к файлу." : request == IMPORT
                    ? "Не удалось прочитать файл. Выберите JSON в кодировке UTF-8."
                    : "Не удалось записать файл. Проверьте доступ и свободное место."));
            }
        }, "LexiconTransfer").start();
    }

    private void finished(Runnable done) {
        page.runOnUiThread(() -> {
            busy = false;
            if (!page.isFinishing() && !page.isDestroyed()) done.run();
        });
    }

    private void notice(String message) {
        Toast.makeText(page,message,Toast.LENGTH_LONG).show();
    }

    private void showCsv(LexiconCsv file) {
        review = file;
        LinearLayout heading = page.column();
        heading.setPadding(page.d(22),page.d(14),page.d(22),page.d(8));
        page.add(heading,page.txt(file.terms ? "CSV · подсказки" : "CSV · замены",19,page.ink,true),WRAP,0);
        TextView status = page.txt("",14,page.sub,false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.add(heading,status,WRAP,4);
        BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return file.rows.size(); }
            public LexiconCsv.Row getItem(int i) { return file.rows.get(i); }
            public long getItemId(int i) { return i; }
            public boolean areAllItemsEnabled() { return false; }
            public boolean isEnabled(int i) { return getItem(i).error == null; }
            public int getViewTypeCount() { return 2; }
            public int getItemViewType(int i) { return isEnabled(i) ? 0 : 1; }
            public View getView(int i, View reuse, ViewGroup parent) {
                TextView row = (TextView)reuse;
                if (row == null) {
                    row = (TextView)page.getLayoutInflater().inflate(isEnabled(i)
                        ? android.R.layout.simple_list_item_multiple_choice : android.R.layout.simple_list_item_1,parent,false);
                    row.setSingleLine(false);
                    row.setEllipsize(null);
                    row.setTextSize(15);
                    row.setTextColor(isEnabled(i) ? page.ink : page.sub);
                    row.setPaddingRelative(page.d(22),page.d(9),page.d(16),page.d(9));
                    row.setMinHeight(page.d(48));
                    row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                }
                row.setText(getItem(i).label(i+1));
                return row;
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(page).setCustomTitle(heading)
            .setAdapter(adapter,null).setNegativeButton("Отмена",null)
            .setNeutralButton("Снять все",null)
            .setPositiveButton("Применить",(d,w) -> {
                try {
                    file.result(Lexicon.read(page)).save(page);
                    refresh.run();
                    notice("Добавлено записей — " + file.count() + ".");
                } catch (Lexicon.Invalid e) { notice(e.getMessage()); }
            }).create();
        dialog.setOnDismissListener(d -> { if (review == file) review = null; });
        dialog.show();
        ListView list = dialog.getListView();
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        Button apply = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Button toggle = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        Runnable update = () -> {
            int used = file.used();
            status.setText("Выбрано — " + file.count() + " · Пропущено — " + file.skipped()
                + "\n" + used + " из " + file.limit() + (file.terms ? " знаков" : " замен")
                + (used > file.limit() ? ". Снимите часть отметок." : ""));
            apply.setEnabled(file.count() > 0 && used <= file.limit());
            toggle.setText(file.all() ? "Снять все" : "Выбрать все");
        };
        Runnable sync = () -> {
            list.clearChoices();
            for (int i=0; i<adapter.getCount(); i++)
                if (file.selected(i)) list.setItemChecked(i,true);
            adapter.notifyDataSetChanged();
            update.run();
        };
        list.setOnItemClickListener((parent,v,i,id) -> {
            file.select(i,list.isItemChecked(i));
            update.run();
        });
        toggle.setOnClickListener(v -> { file.selectAll(!file.all()); sync.run(); });
        if (file.skipped() == adapter.getCount()) {
            toggle.setVisibility(View.GONE);
            apply.setVisibility(View.GONE);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setText("Закрыть");
        }
        sync.run();
    }

    private void preview(Lexicon incoming) {
        Lexicon.Merge merge;
        try {
            merge = new Lexicon.Merge(Lexicon.read(page),incoming);
        } catch (Lexicon.Invalid e) {
            notice(e.getMessage());
            return;
        }
        if (!merge.changed() && merge.conflicts.isEmpty()) {
            notice(incoming.empty() ? "Файл не содержит слов и замен." : "Все слова и замены уже есть на устройстве.");
            return;
        }
        showReview(merge);
    }

    private void showReview(Lexicon.Merge merge) {
        review = merge;
        Lexicon incoming = merge.incoming;
        ScrollView scroll = new ScrollView(page);
        LinearLayout box = page.column();
        box.setPadding(page.d(22),0,page.d(22),page.d(16));
        scroll.addView(box);
        String stats = "Новых замен — " + merge.additions.size() + ", совпадений — " + merge.duplicates
            + ", конфликтов — " + merge.conflicts.size() + ".";
        page.add(box,page.txt(stats,15,page.ink,false),WRAP,12);
        page.add(box,page.txt("Новых подсказок — "+merge.addedTerms+", повторов — "+merge.repeatedTerms
            +". Для повторов сохраняется местное написание.",15,page.ink,false),WRAP,8);
        if (!merge.vocabulary.equals(merge.local.vocabulary)) {
            page.add(box,page.txt("Словарь после импорта",15,page.accentColor,true),WRAP,14);
            page.add(box,page.txt(merge.vocabulary,15,page.ink,false),WRAP,6);
        }
        AlertDialog dialog = new AlertDialog.Builder(page).setTitle("Проверка импорта")
            .setView(scroll).setNegativeButton("Отмена",null)
            .setPositiveButton("Применить",(d,w) -> {
                if (!merge.changed()) return;
                if (!merge.local.same(Lexicon.read(page))) {
                    notice("Данные на устройстве изменились. Проверьте импорт ещё раз.");
                    preview(incoming);
                    return;
                }
                merge.result().save(page);
                refresh.run();
                notice("Словарь и замены обновлены.");
            }).create();
        dialog.setOnDismissListener(d -> {
            if (review == merge) review = null;
        });
        if (!merge.conflicts.isEmpty()) {
            page.add(box,page.txt("Отметьте замены из файла, которые хотите использовать вместо своих.",15,page.ink,true),WRAP,14);
            for (int i : merge.conflicts) {
                String source = incoming.rules.from.get(i);
                String old = merge.local.rules.to.get(merge.local.rules.find(source));
                CheckBox option = new CheckBox(page);
                option.setText(source + "\nСейчас — " + old + "\nИз файла — " + incoming.rules.to.get(i));
                option.setTextColor(page.ink);
                option.setTextSize(15);
                option.setMinHeight(page.d(48));
                option.setChecked(merge.selected.contains(i));
                option.setOnCheckedChangeListener((v,on) -> {
                    if (on) merge.selected.add(i);
                    else merge.selected.remove(i);
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(merge.changed());
                });
                page.add(box,option,WRAP,14);
            }
        }
        if (!merge.additions.isEmpty()) {
            page.add(box,page.txt("Новые замены",15,page.accentColor,true),WRAP,14);
            for (int i : merge.additions)
                page.add(box,page.txt(incoming.rules.from.get(i) + "  →  " + incoming.rules.to.get(i),15,page.ink,false),WRAP,8);
        }
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(merge.changed());
    }
}
