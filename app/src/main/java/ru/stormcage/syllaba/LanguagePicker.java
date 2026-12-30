package ru.stormcage.syllaba;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import java.lang.ref.WeakReference;
import android.content.res.ColorStateList;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.text.Collator;
import java.util.*;

import ru.stormcage.syllaba.LanguageMatch.Variant;
import static ru.stormcage.syllaba.LanguageMatch.normalize;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** A single window for the catalogue, language variants and package management. */
final class LanguagePicker {
    private final Page page;
    private final String target;
    private final Runnable after;
    private final Dialog dialog;
    private final FrameLayout content;
    private final View back, close, manage;
    private static final int IMPORT_MODEL = 0x5301;
    private static WeakReference<LanguagePicker> importer;
    private Languages.Pack importPack;
    private String importMode;
    private boolean installedOnly;
    private final TextView title, empty, pick, find;
    private static final String HINT = "Языки или коды · ru + en";
    private LanguageMatch match;
    private final Map<Languages.Pack, Entry> entriesByPack = new HashMap<>();
    private final Set<Languages.Pack> ready = new HashSet<>();
    private Languages.Pack activePack;
    private List<LanguageMatch.Group> groups = Collections.emptyList();
    private String groupTitle, previousQuery;
    private final List<Variant> filtered = new ArrayList<>();
    private final Set<String> wanted = new LinkedHashSet<>();
    private final LinearLayout catalogue;
    private final ListView items;
    private final EditText search;
    private final View clear;
    private final ArrayList<Entry> rows = new ArrayList<>();
    private List<Entry> all = Collections.emptyList();
    private int revision;
    private Runnable goBack;
    private final ModelDownload.Listener listener = this::changed;
    private ModelDownload downloading;
    private ProgressBar progress;
    private TextView status, cancel;

    static void show(Page p, Runnable after) { show(p,after,ModelRoute.EDITOR); }
    static void show(Page p, Runnable after,String target) { new LanguagePicker(p, after,target).open(); }

    // Built off the UI thread, once per opening or installation change.
    private static final class Entry {
        final Languages.Pack pack;
        final List<Variant> variants = new ArrayList<>();
        final String name, headline, description, state, size, installedSize, terms, removal;
        final boolean installed, current, dialectsOnly, replace;
        final int group;

        Entry(Context app, Languages.Pack p, Languages.Pack active, String mode, LanguageMatch indexer) {
            pack = p;
            installed = p.installed(app);
            replace = !installed && p.file(app).isFile();
            current = p == active;
            group = current ? 0 : installed ? 1 : 2;
            name = p.names();
            size = p.size();
            installedSize = Languages.formatSize(p.raw);
            headline = current ? Prefs.title(mode) : name;
            removal = "Удалить пакет " + name;
            StringBuilder index = new StringBuilder(ModelCatalog.FAMILY + " " + name).append(' ').append(p.id).append(' ').append(headline);
            Set<String> bases = new HashSet<>();
            for (String code : p.codes) {
                Variant v = indexer.variant(code);
                bases.add(v.base);
                variants.add(v);
                index.append(' ').append(v.terms);
            }
            // Preserve the canonical order used by Languages.mode for auto and auto-all.
            if (p.builtin()) Collections.swap(variants, 0, 1);
            dialectsOnly = bases.size() == 1;
            terms = normalize(index.toString());
            state = p.builtin() ? "Встроено · офлайн · " + installedSize : installed ? "Офлайн · " + installedSize
                : replace ? "Нужна замена · " + size
                : (ModelDownload.online(app) ? "Скачать · " : "Из файла · ") + size;
            String info = state;
            if (current && variants.size() > 1) info = name + " · " + info;
            else if (variants.size() > 1) info += " · " + variants.size()
                + (variants.size() <= 4 ? " варианта" : " вариантов");
            description = info;
        }

        int suggest(String q) {
            for (int i = 0; i < variants.size(); i++) {
                Variant v = variants.get(i);
                if (v.terms.contains(q)) return i;
            }
            return -1;
        }
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return rows.size(); }
        public Entry getItem(int i) { return rows.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View reuse, ViewGroup parent) {
            Row row = reuse == null ? new Row() : (Row) reuse.getTag();
            Entry e = getItem(i);
            if (groups.isEmpty()) row.bind(e, null, i == 0 || getItem(i - 1).group != e.group);
            else row.bind(e, groups.get(i), i == 0);
            return row.root;
        }
    };

    private final BaseAdapter languages = new BaseAdapter() {
        public int getCount() { return filtered.size(); }
        public Variant getItem(int i) { return filtered.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View reuse, ViewGroup parent) {
            CompoundButton option = reuse == null ? makeOption(false) : (CompoundButton) reuse;
            Variant v = getItem(i);
            option.setText(v.label + " · " + v.code);
            option.setChecked(wanted.contains(v.code));
            option.setOnClickListener(view -> {
                if (option.isChecked()) wanted.add(v.code);
                else wanted.remove(v.code);
                updateCount();
            });
            return option;
        }
    };

    private CompoundButton makeOption(boolean radio) {
        CompoundButton option = radio ? new RadioButton(page) : new CheckBox(page);
        option.setTextSize(16);
        option.setTextColor(page.ink);
        option.setButtonTintList(new ColorStateList(new int[][] {{android.R.attr.state_checked}, {}},
            new int[] {page.accentColor, page.sub}));
        option.setPadding(page.d(8), page.d(4), page.d(4), page.d(4));
        option.setMinHeight(page.d(48));
        return option;
    }

    private String names(List<String> codes) {
        List<String> names = new ArrayList<>();
        for (String code : codes) names.add(match.variant(code).label);
        return String.join(" + ", names);
    }

    private final class Row {
        final LinearLayout root = page.column(), line = page.row();
        final TextView section = page.txt("", 14, page.accentColor, true);
        final TextView name = page.txt("", 16, page.ink, true);
        final TextView info = page.txt("", 13, page.sub, false);
        final ImageButton remove = new ImageButton(page);
        final View tick = new Page.Glyph(page, "tick", page.accentColor);
        final View more = new Page.Glyph(page, "chevron", page.sub);
        final android.graphics.drawable.Drawable normal = Design.ripple(page, 0, 17);
        final android.graphics.drawable.Drawable active = Design.ripple(page, Design.surfaceAlt(page), 17);
        private Entry entry;
        private LanguageMatch.Group group;

        Row() {
            root.setTag(this);
            section.setPadding(page.d(12), page.d(14), 0, page.d(4));
            page.add(root, section, WRAP_CONTENT, 0);
            LinearLayout words = page.column();
            page.add(words, name, WRAP_CONTENT, 0);
            page.add(words, info, WRAP_CONTENT, 3);
            words.setPadding(page.d(12), page.d(12), page.d(8), page.d(12));
            page.grow(line, words, WRAP_CONTENT);
            line.addView(tick, page.d(24), page.d(24));
            line.addView(more, page.d(24), page.d(24));
            line.setPadding(0, 0, page.d(8), 0);
            line.setMinimumHeight(page.d(62));
            line.setFocusable(true);
            line.setOnClickListener(v -> choose(entry, group));
            line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            remove.setImageResource(android.R.drawable.ic_menu_delete);
            remove.setImageTintList(ColorStateList.valueOf(page.sub));
            remove.setBackground(Design.ripple(page, 0, 22));
            remove.setOnClickListener(v -> confirmRemoval(entry));
            LinearLayout actions = page.row();
            page.grow(actions, line, WRAP_CONTENT);
            actions.addView(remove, page.d(48), page.d(48));
            page.add(root, actions, WRAP_CONTENT, 0);
        }

        void bind(Entry e, LanguageMatch.Group suggestion, boolean first) {
            entry = e;
            group = suggestion;
            section.setVisibility(first ? View.VISIBLE : View.GONE);
            if (group != null) {
                if (first) section.setText(groupTitle);
                name.setText(names(group.codes));
                name.setTextColor(page.ink);
                LanguageSupport support = LanguageSupport.forMode(e.pack, Languages.mode(group.codes));
                info.setText(e.state + " · " + support.label + (e.pack.codes.size() > 1 ? "\nПакет · " + e.name : ""));
                line.setContentDescription(name.getText() + ", " + info.getText() + ". Выбрать языки");
                tick.setVisibility(View.GONE);
                more.setVisibility(View.VISIBLE);
                line.setBackground(first ? active : normal);
                remove.setVisibility(View.GONE);
                return;
            }
            if (first) section.setText(e.current ? "Активный режим" : e.installed ? "На устройстве" : "Для установки");
            name.setText(e.headline);
            name.setTextColor(e.current ? page.accentColor : page.ink);
            info.setText(e.description);
            line.setContentDescription(e.headline + ", " + e.description + ". Открыть пакет");
            tick.setVisibility(e.current ? View.VISIBLE : View.GONE);
            more.setVisibility(e.current ? View.GONE : View.VISIBLE);
            line.setBackground(e.current ? active : normal);
            remove.setVisibility(!e.pack.builtin() && (e.installed || e.replace) ? View.VISIBLE : View.GONE);
            remove.setContentDescription(e.removal);
        }
    }

    private LanguagePicker(Page p, Runnable action,String task) {
        page = p;
        target = task;
        after = action;
        dialog = new Dialog(p) {
            @Override public void onBackPressed() {
                if (downloading != null && !downloading.cancelled) return;
                if (goBack != null) goBack.run();
                else super.onBackPressed();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = p.column();
        box.setPadding(p.d(10), p.d(10), p.d(10), p.d(10));
        LinearLayout header = p.row();
        back = p.glyph("back", "Назад", p.ink, 0, () -> { if (goBack != null) goBack.run(); });
        header.addView(back, p.d(48), p.d(48));
        title = p.txt("", 21, p.ink, true);
        title.setMaxLines(2);
        title.setAutoSizeTextTypeUniformWithConfiguration(14, 21, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        p.grow(header, title, WRAP_CONTENT);
        manage = p.glyph("tune", "Закреплённые языки, служба и модели", p.accentColor, 0, this::manage);
        manage.setEnabled(false);
        header.addView(manage, p.d(48), p.d(48));
        close = p.glyph("close", "Закрыть", p.ink, 0, dialog::dismiss);
        header.addView(close, p.d(48), p.d(48));
        p.add(box, header, WRAP_CONTENT, 0);
        content = new FrameLayout(p);
        box.addView(content, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));

        catalogue = p.column();
        LinearLayout field = p.row();
        field.setBackground(Design.shape(Design.surfaceAlt(p), 22, p));
        search = new EditText(p);
        search.setSingleLine();
        search.setHint(HINT);
        search.setContentDescription("Поиск по названию или коду. Несколько языков через запятую");
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setBackground(null);
        search.setPadding(p.d(16), 0, p.d(4), 0);
        search.setTextColor(p.ink);
        search.setHintTextColor(p.sub);
        search.setTextSize(16);
        search.setOnEditorActionListener((v, id, event) -> {
            if (id != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard();
            return true;
        });
        p.grow(field, search, 48);
        clear = p.glyph("close", "Очистить поиск", p.sub, 0, () -> search.setText(""));
        field.addView(clear, p.d(48), p.d(48));
        p.add(catalogue, field, 48, 8);
        pick = p.button("Выбрать языки из списка", 0, p.accentColor, this::startSelection);
        pick.setEnabled(false);
        p.add(catalogue, pick, 48, 0);
        items = new ListView(p);
        items.setDivider(null);
        items.setItemsCanFocus(true);
        items.setAdapter(adapter);
        catalogue.addView(items, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        empty = p.txt("Открываю каталог…", 15, p.sub, false);
        empty.setGravity(Gravity.CENTER);
        catalogue.addView(empty, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        items.setEmptyView(empty);
        find = p.button("Показать пакеты", p.accentColor, Design.onAccent(p),
            () -> endSelection(String.join(" + ", wanted)));
        find.setVisibility(View.GONE);
        p.add(catalogue, find, 48, 4);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { filter(); }
        });
        dialog.setContentView(box);
        dialog.setOnDismissListener(d -> {
            if (ModelDownload.listener == listener) ModelDownload.listener = null;
        });
        box.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View ignored) {}
            public void onViewDetachedFromWindow(View ignored) {
                if (ModelDownload.listener == listener) ModelDownload.listener = null;
            }
        });
    }

    private void open() {
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(Design.shape(page.panelColor, 28, page));
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        showCatalogue();
        dialog.show();
        sizeWindow(catalogue);
        ModelDownload.listener = listener;
        reload();
        if (ModelDownload.active != null) changed();
    }

    private void reload() {
        int generation = ++revision;
        Context app = page.getApplicationContext();
        new Thread(() -> {
            ModelFiles.audit(app);
            String mode = ModelRoute.language(app,target);
            Languages.Pack active = ModelRoute.resolve(app,target,mode);
            LanguageMatch index = new LanguageMatch();
            ArrayList<Entry> entries = new ArrayList<>();
            for (Languages.Pack pack : ModelCatalog.PACKS) entries.add(new Entry(app, pack, active, mode, index));
            Collator order = Collator.getInstance(Locale.forLanguageTag("ru"));
            entries.sort(Comparator.comparingInt((Entry e) -> e.group).thenComparing(e -> e.name, order));
            page.runOnUiThread(() -> {
                if (generation != revision || !dialog.isShowing()) return;
                all = entries;
                match = index;
                activePack = active;
                entriesByPack.clear();
                ready.clear();
                for (Entry entry : entries) {
                    entriesByPack.put(entry.pack, entry);
                    if (entry.installed) ready.add(entry.pack);
                }
                pick.setEnabled(true);
                manage.setEnabled(true);
                filter();
            });
        }, "Syllaba-language-catalogue").start();
    }

    private void startSelection() {
        if (match == null) return;
        previousQuery = search.getText().toString();
        wanted.clear();
        wanted.addAll(match.parse(previousQuery).codes);
        pick.setVisibility(View.GONE);
        find.setVisibility(View.VISIBLE);
        updateCount();
        items.setAdapter(languages);
        search.setHint("Найти язык или вариант");
        search.setText("");
        show("Выберите языки", catalogue, () -> endSelection(previousQuery));
    }

    private void updateCount() {
        find.setEnabled(!wanted.isEmpty());
        find.setAlpha(wanted.isEmpty() ? .5f : 1f);
        find.setText(wanted.isEmpty() ? "Отметьте языки" : "Показать пакеты · " + wanted.size());
    }

    private void endSelection(String query) {
        previousQuery = null;
        pick.setVisibility(View.VISIBLE);
        find.setVisibility(View.GONE);
        items.setAdapter(adapter);
        search.setHint(HINT);
        search.setText(query);
        search.setSelection(search.length());
        showCatalogue();
    }

    private void filter() {
        clear.setVisibility(search.length() == 0 ? View.GONE : View.VISIBLE);
        if (match == null) return;
        String q = normalize(search.getText().toString());
        LanguageMatch.Query query = match.parse(q);
        empty.setText("Нет такого языка. Попробуйте другое название или код.");
        if (previousQuery != null) {
            filtered.clear();
            for (Variant variant : match.variants) {
                if (query.codes.isEmpty() ? variant.terms.contains(q)
                        : query.codes.contains(variant.code) || variant.base.equals(q)) filtered.add(variant);
            }
            languages.notifyDataSetChanged();
            items.setSelection(0);
            return;
        }
        pick.setText(query.codes.isEmpty() ? "Выбрать языки из списка" : "Изменить набор языков");
        rows.clear();
        groups = Collections.emptyList();
        if (query.unknown != null) {
            empty.setText("Не найден язык «" + query.unknown + "». Уточните название или выберите из списка.");
        } else if (!query.codes.isEmpty()) {
            groups = LanguageMatch.groups(query.codes, ready, activePack);
            if (installedOnly) groups.removeIf(group -> !ready.contains(group.pack));
            for (LanguageMatch.Group group : groups) rows.add(entriesByPack.get(group.pack));
            if (query.conflicts())
                groupTitle = "В группе допустим один вариант каждого языка. Выберите вариант ниже.";
            else if (!groups.isEmpty() && groups.get(0).codes.size() < query.codes.size())
                groupTitle = "Общего пакета нет. Выберите группу и переключайтесь между пакетами перед диктовкой.";
            else groupTitle = groups.size() == 1 ? "Подходящий пакет" : "Подходящие пакеты";
        } else {
            for (Entry entry : all) if ((!installedOnly || entry.installed) && entry.terms.contains(q)) rows.add(entry);
        }
        if (installedOnly && rows.isEmpty() && query.unknown == null)
            empty.setText("Пакет не установлен. В меню моделей выберите «Все пакеты».");
        adapter.notifyDataSetChanged();
        items.setSelection(0);
    }

    private void hideKeyboard() {
        page.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    private void showCatalogue() {
        show(installedOnly ? "На устройстве" : ModelRoute.EDITOR.equals(target)
            ? "Языки диктовки" : ModelRoute.title(target), catalogue, null);
        clear.setVisibility(search.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void show(String caption, View screen, Runnable previous) {
        if (search.isAttachedToWindow() && search.hasFocus()) hideKeyboard();
        goBack = previous;
        title.setText(caption);
        dialog.setTitle(caption);
        title.setPadding(previous == null ? page.d(12) : 0, 0, 0, 0);
        back.setVisibility(previous == null ? View.GONE : View.VISIBLE);
        manage.setVisibility(screen == catalogue && previous == null ? View.VISIBLE : View.GONE);
        close.setVisibility(downloading == null ? View.VISIBLE : View.INVISIBLE);
        dialog.setCanceledOnTouchOutside(downloading == null);
        dialog.setCancelable(downloading == null);
        content.removeAllViews();
        content.addView(screen, MATCH_PARENT, MATCH_PARENT);
        if (dialog.isShowing()) sizeWindow(screen);
    }

    private void sizeWindow(View screen) {
        android.content.res.Configuration config = page.getResources().getConfiguration();
        int width = page.d(Math.min(560, config.screenWidthDp - 24));
        int height = page.d(Math.min(680, config.screenHeightDp * .9f));
        if (screen != catalogue) {
            // Keep short confirmations compact. Long dialect lists scroll above a fixed action.
            screen.measure(View.MeasureSpec.makeMeasureSpec(width - page.d(20), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            height = Math.min(height, Math.max(page.d(252), screen.getMeasuredHeight() + page.d(84)));
        }
        dialog.getWindow().setLayout(width, height);
    }

    private void choose(Entry e, LanguageMatch.Group group) {
        String q = normalize(search.getText().toString());
        int suggested = Math.max(0, e.suggest(q));
        String saved = e.current ? ModelRoute.language(page,target) : ModelRoute.EDITOR.equals(target)
            ? Prefs.get(page).getString("last-" + e.pack.id, "") : ModelRoute.group(page,target,e.pack);
        List<String> selected = group != null ? group.codes : q.isEmpty() && e.pack.accepts(saved)
            ? Languages.choices(saved) : Collections.singletonList(e.variants.get(suggested).code);
        LinearLayout panel = page.column();
        LinearLayout list = scrollingContent(panel);
        TextView note = page.txt(e.replace ? "Пакет не прошёл проверку. После выбора языка можно заменить файл."
            : e.variants.size() == 1 ? "Включить этот язык для диктовки?"
            : e.dialectsOnly ? "Выберите один вариант языка."
            : "Для автоопределения отметьте несколько языков. Для каждого выберите один вариант.",
            14, page.sub, false);
        page.add(list, note, WRAP_CONTENT, 8);
        TextView support = page.txt("", 14, page.ink, true);
        support.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.add(list, support, WRAP_CONTENT, 8);
        ArrayList<CompoundButton> choices = new ArrayList<>();
        LanguageMatch.StartOrder order = new LanguageMatch.StartOrder(selected);
        Runnable previous = () -> show("Языки пакета", panel, this::showCatalogue);
        TextView confirm = page.button(e.installed ? "Применить" : e.replace ? "К замене пакета" : "Далее · " + e.size, page.accentColor,
            Design.onAccent(page), () -> {
                String mode = choice(e, choices, order);
                if (mode != null) apply(e, mode, previous);
            });
        TextView start = actionButton(list, "");
        Runnable refresh = () -> {
            String mode = selection(e, choices, order);
            confirm.setEnabled(mode != null);
            confirm.setAlpha(mode != null ? 1f : .45f);
            start.setVisibility(Prefs.automatic(mode) ? View.VISIBLE : View.GONE);
            if (Prefs.automatic(mode))
                start.setText("Начинать с языка · " + Languages.label(Languages.choices(mode).get(0)));
            support.setText(mode == null ? "Выберите хотя бы один язык"
                : LanguageSupport.forMode(e.pack, mode).label + " · " + LanguageSupport.offline(e.installed));
        };
        start.setOnClickListener(v -> {
            String mode = selection(e, choices, order);
            if (!Prefs.automatic(mode)) return;
            List<String> codes = Languages.choices(mode);
            String[] labels = new String[codes.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = Languages.label(codes.get(i));
            new android.app.AlertDialog.Builder(page)
                .setTitle("С какого языка начинать до автоопределения?")
                .setSingleChoiceItems(labels, 0, (dialog, index) -> {
                    order.startWith(codes.get(index));
                    refresh.run();
                    dialog.dismiss();
                })
                .setNegativeButton("Отмена", null).show();
        });
        for (int i = 0; i < e.variants.size(); i++) {
            Variant v = e.variants.get(i);
            CompoundButton option = makeOption(e.dialectsOnly);
            option.setText(v.label);
            option.setChecked(selected.contains(v.code));
            choices.add(option);
            option.setOnClickListener(view -> {
                for (int j = 0; j < choices.size(); j++) {
                    CompoundButton other = choices.get(j);
                    if (other != option && option.isChecked() && v.base.equals(e.variants.get(j).base))
                        other.setChecked(false);
                }
                refresh.run();
            });
            page.add(list, option, WRAP_CONTENT, 4);
        }
        refresh.run();
        action(list, "Проверки и ограничения", () -> {
            String mode = choice(e, choices, order);
            if (mode != null) showSupport(e, mode, previous);
        });
        if (e.installed) {
            action(list, "Закрепить режим", () -> {
                String mode = choice(e, choices, order);
                if (mode != null) pin(e.pack, mode);
            });
            if (!ModelRoute.SERVICE.equals(target)) action(list, "Назначить для службы Android", () -> {
                String mode = choice(e, choices, order);
                if (mode == null) return;
                if (!ModelRoute.bind(page, ModelRoute.SERVICE, e.pack, mode)) {
                    message("Пакет недоступен. Проверьте установку.");
                    showCatalogue();
                    reload();
                    return;
                }
                message("Язык службы · " + Prefs.title(mode));
                manage();
            });
        }
        page.add(list, page.txt(ModelCatalog.FAMILY + " · API " + ModelCatalog.API + " · INT4 · TZF"
            + "\n" + e.pack.id + ".tzf.gz · " + e.size + " → " + e.installedSize
            + "\nTelegramMessenger/TinyASR · Hugging Face\n" + ModelCatalog.REVISION
            + "\nSHA-256 архива · " + e.pack.sha
            + "\nGPL v3+ · с разрешением для магазинов"
            + "\n" + (e.pack.builtin() ? "Встроено · SHA-256 при распаковке"
                : e.installed ? "SHA-256 и запуск проверены" : "При установке проверим SHA-256 и запуск модели"),
            13, page.sub, false), WRAP_CONTENT, 16);
        page.add(panel, confirm, 48, 8);
        show("Языки пакета", panel, this::showCatalogue);
    }

    private void showSupport(Entry entry, String mode, Runnable previous) {
        LanguageSupport support = LanguageSupport.forMode(entry.pack, mode);
        LinearLayout panel = page.column(), list = scrollingContent(panel);
        page.add(list, page.txt(names(Languages.choices(mode)), 18, page.ink, true), WRAP_CONTENT, 8);
        page.add(list, page.txt(support.label + " · " + entry.pack.id, 15, page.accentColor, true), WRAP_CONTENT, 6);
        page.add(list, page.txt(LanguageSupport.offline(entry.installed) + ". " + support.limits(),
            14, page.sub, false), WRAP_CONTENT, 6);
        supportSection(list, "Отдельные фразы", support.phrases);
        supportSection(list, "Смена языка", Languages.choices(mode).size() == 1
            ? "Выбран один язык. Автоопределение отключено." : support.switches);
        supportSection(list, "Термины внутри фразы", support.terms);
        show("Проверки и ограничения", panel, previous);
    }

    private void supportSection(LinearLayout list, String title, String text) {
        page.add(list, page.txt(title, 16, page.ink, true), WRAP_CONTENT, 16);
        page.add(list, page.txt(text, 15, page.sub, false), WRAP_CONTENT, 4);
    }

    private LinearLayout scrollingContent(LinearLayout panel) {
        ScrollView scroll = new ScrollView(page);
        LinearLayout list = page.column();
        list.setPadding(page.d(12), page.d(4), page.d(12), page.d(10));
        scroll.addView(list, MATCH_PARENT, WRAP_CONTENT);
        panel.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        return list;
    }

    private void action(LinearLayout list, String title, Runnable click) {
        actionButton(list, title).setOnClickListener(v -> click.run());
    }

    private TextView actionButton(LinearLayout list, String title) {
        TextView button = page.button(title, Design.surfaceAlt(page), page.accentColor, () -> {});
        button.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        button.setSingleLine(false);
        button.setPadding(page.d(8), page.d(8), page.d(8), page.d(8));
        page.add(list, button, WRAP_CONTENT, 8);
        return button;
    }

    private void message(String text) {
        Toast.makeText(page, text, Toast.LENGTH_LONG).show();
    }

    private String selection(Entry entry, List<CompoundButton> choices, LanguageMatch.StartOrder order) {
        List<String> checked = new ArrayList<>();
        for (int i = 0; i < choices.size(); i++)
            if (choices.get(i).isChecked()) checked.add(entry.variants.get(i).code);
        return order.mode(checked);
    }

    private String choice(Entry entry, List<CompoundButton> choices, LanguageMatch.StartOrder order) {
        String mode = selection(entry, choices, order);
        if (mode == null) message("Выберите хотя бы один язык");
        return mode;
    }

    private void pin(Languages.Pack pack, String mode) {
        Prefs.Pin added = new Prefs.Pin(pack, mode);
        List<Prefs.Pin> pins = Prefs.pins(page);
        for (Prefs.Pin pin : pins) if (pin.key().equals(added.key())) {
            manage();
            return;
        }
        if (pins.size() < 2) {
            pins.add(added);
            Prefs.savePins(page, pins);
            manage();
            return;
        }
        new android.app.AlertDialog.Builder(page).setTitle("Что заменить на «" + Prefs.title(mode) + "»?")
            .setItems(new String[]{Prefs.title(pins.get(0).mode), Prefs.title(pins.get(1).mode)}, (d, i) -> {
                pins.set(i, added);
                Prefs.savePins(page, pins);
                manage();
            }).setNegativeButton("Отмена", null).show();
    }

    private void manage() {
        LinearLayout panel = page.column(), list = scrollingContent(panel);
        List<Prefs.Pin> pins = Prefs.pins(page);
        page.add(list, page.txt("Быстрый выбор", 17, page.ink, true), WRAP_CONTENT, 10);
        page.add(list, page.txt("Закрепите до двух режимов в карточке пакета. Для переключения нажмите язык на панели или клавишу глобуса, если система передаёт её приложению.",
            14, page.sub, false), WRAP_CONTENT, 6);
        for (Prefs.Pin pin : pins) {
            action(list, Prefs.title(pin.mode) + " · " + pin.pack.id, () -> apply(entriesByPack.get(pin.pack), pin.mode, this::manage));
            action(list, "Открепить · " + Prefs.title(pin.mode), () -> {
                pins.remove(pin);
                Prefs.savePins(page, pins);
                manage();
            });
        }
        if (pins.size() == 2) action(list, "Поменять местами", () -> {
            Collections.reverse(pins);
            Prefs.savePins(page, pins);
            manage();
        });
        Prefs.Pin previous = ModelRoute.EDITOR.equals(target) ? Prefs.previous(page) : null;
        if (previous != null) action(list, "Вернуть · " + previous.pack.id + " · " + Prefs.title(previous.mode),
            () -> activate(previous.pack, previous.mode));
        String service = Prefs.get(page).getString("service-language", "");
        String servicePack = ModelRoute.id(page, ModelRoute.SERVICE);
        page.add(list, page.txt("Служба Android", 17, page.ink, true), WRAP_CONTENT, 18);
        page.add(list, page.txt(service.isEmpty() ? "Язык диктовки по умолчанию. В карточке пакета можно назначить отдельный режим для приложений."
            : Prefs.title(service) + (servicePack.isEmpty() ? "" : " · " + servicePack)
                + ". Язык из запроса приложения имеет приоритет.",
            14, page.sub, false), WRAP_CONTENT, 6);
        if (!service.isEmpty()) action(list, "Использовать общий режим", () -> {
            ModelRoute.reset(page, ModelRoute.SERVICE);
            if (ModelRoute.SERVICE.equals(target)) {
                dialog.dismiss();
                after.run();
            } else manage();
        });
        page.add(list, page.txt("TinyASR · хранилище", 17, page.ink, true), WRAP_CONTENT, 18);
        List<Languages.Pack> downloads = new ArrayList<>();
        long downloaded = 0;
        for (Entry entry : all) if (!entry.pack.builtin() && entry.pack.file(page).isFile()) {
            downloads.add(entry.pack);
            downloaded += entry.pack.file(page).length();
        }
        long bundled = 0;
        for (ModelFiles.Asset asset : ModelFiles.ASSETS) bundled += asset.length;
        long missing = ModelFiles.missing(page, true);
        page.add(list, page.txt("Встроенный комплект · " + Languages.formatSize(bundled)
            + "\nВключает RU, EN, UK, Silero VAD, TinyLID и TinyPar. Общие файлы хранятся один раз."
            + "\nОсталось распаковать · " + Languages.formatSize(missing)
            + "\nДополнительные пакеты · " + Languages.formatSize(downloaded)
            + "\nСвободно · " + Languages.formatSize(page.getNoBackupFilesDir().getUsableSpace()),
            14, page.sub, false), WRAP_CONTENT, 6);
        action(list, installedOnly ? "Все пакеты" : "Только на устройстве", () -> {
            installedOnly = !installedOnly;
            filter();
            showCatalogue();
        });
        if (!downloads.isEmpty()) action(list, "Удалить дополнительные пакеты", () -> confirmRemoval(downloads));
        show("Режимы и модели", panel, this::showCatalogue);
    }

    /** Only execute a deferred request while its confirmation remains visible. */
    private void whenIdle(String caption, Runnable action) {
        if (!Engine.busy()) { action.run(); return; }
        android.app.AlertDialog wait = new android.app.AlertDialog.Builder(page)
            .setTitle(caption)
            .setMessage("Дождёмся завершения обработки. Закройте это окно, чтобы отменить действие.")
            .setNegativeButton("Отмена", null).show();
        View view = wait.getWindow().getDecorView();
        Runnable poll = new Runnable() {
            @Override public void run() {
                if (!wait.isShowing() || page.isDestroyed() || page.isFinishing() || !dialog.isShowing()) {
                    wait.dismiss();
                } else if (Engine.busy() || !view.hasWindowFocus()) {
                    view.postDelayed(this, 250);
                } else {
                    wait.dismiss();
                    action.run();
                }
            }
        };
        wait.setOnDismissListener(d -> view.removeCallbacks(poll));
        view.postDelayed(poll, 250);
    }

    private void activate(Languages.Pack pack, String mode) {
        whenIdle("Смена языка", () -> {
            if (!ModelRoute.bind(page,target,pack,mode)) {
                message("Пакет недоступен. Проверьте установку.");
                showCatalogue();
                reload();
                return;
            }
            dialog.dismiss();
            after.run();
        });
    }

    private void confirmRemoval(Entry e) {
        confirmRemoval(Collections.singletonList(e.pack));
    }

    private void confirmRemoval(List<Languages.Pack> entries) {
        long bytes = 0;
        Set<String> lost = new LinkedHashSet<>(), kept = new LinkedHashSet<>();
        for (Languages.Pack pack : entries) {
            if (pack.builtin()) return;
            bytes += pack.file(page).length();
            lost.addAll(pack.codes);
        }
        for (Languages.Pack other : ModelCatalog.PACKS) {
            if (entries.contains(other) || !other.installed(page)) continue;
            for (String code : other.codes) if (lost.remove(code)) kept.add(code + " · " + other.id);
        }
        String id = Prefs.get(page).getString("pack", Languages.BUILTIN);
        boolean current = entries.contains(ModelCatalog.byId(id));
        List<String> profiles = ModelFiles.affectedProfiles(page,entries);
        String service = Prefs.get(page).getString("service-language","");
        boolean resetService = ModelRoute.id(page, ModelRoute.SERVICE).isEmpty()
            && ModelFiles.losesMode(page,service,entries);
        String routes = ModelRoute.removalMessage(page, entries);
        int affectedPins = 0;
        for (Prefs.Pin pin : Prefs.pins(page)) if (entries.contains(pin.pack)) affectedPins++;
        new android.app.AlertDialog.Builder(page).setTitle(entries.size() > 1 ? "Удалить пакеты?" : "Удалить пакет?")
            .setMessage("Освободится " + Languages.formatSize(bytes)
                + (lost.isEmpty() ? "" : "\nСтанут недоступны · " + String.join(", ", lost))
                + (kept.isEmpty() ? "" : "\nОстанутся · " + String.join(", ", kept))
                + (current ? "\nАктивный пакет заменит встроенный «Авто · RU + EN»." : "")
                + (affectedPins == 0 ? "" : "\nБудет снято закреплений · " + affectedPins)
                + (resetService ? "\nСлужба перейдёт на общий режим." : "")
                + routes
                + (profiles.isEmpty() ? "" : "\nПрофилей приложений перейдёт на общий язык · " + profiles.size()
                    + ". Правила приватности сохранятся.")
                + "\nДля восстановления потребуется исходный архив.")
            .setNegativeButton("Отмена", null).setPositiveButton(current ? "Заменить и удалить" : "Удалить", (d, i) -> whenIdle("Удаление пакетов", () -> {
                if (!id.equals(Prefs.get(page).getString("pack", Languages.BUILTIN))
                        || !service.equals(Prefs.get(page).getString("service-language",""))
                        || !routes.equals(ModelRoute.removalMessage(page, entries))
                        || !profiles.equals(ModelFiles.affectedProfiles(page,entries))) {
                    message("Выбор языков изменился. Повторите удаление.");
                    reload();
                    showCatalogue();
                    return;
                }
                if (ModelDownload.active != null) {
                    message("Завершите обработку и повторите удаление");
                    return;
                }
                if (!ModelFiles.remove(page, entries)) message("Часть файлов не удалось удалить");
                showCatalogue();
                reload();
                after.run();
            })).show();
    }

    private void requestImport(Languages.Pack pack, String mode) {
        importPack = pack;
        importMode = mode;
        importer = new WeakReference<>(this);
        try {
            page.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true), IMPORT_MODEL);
        } catch (android.content.ActivityNotFoundException | SecurityException ex) {
            importer = null;
            message("Системный выбор файла недоступен");
        }
    }

    static void onImportResult(Page page, int request, int result, Intent data) {
        if (request != IMPORT_MODEL) return;
        LanguagePicker picker = importer == null ? null : importer.get();
        importer = null;
        if (result != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
        if (picker == null || picker.page != page || !picker.dialog.isShowing()
                || !ModelImport.accepts(data.getData())) {
            Toast.makeText(page, "Откройте пакет и выберите файл ещё раз", Toast.LENGTH_LONG).show();
            return;
        }
        ModelDownload.start(page, picker.importPack, picker.importMode, data.getData());
    }

    private void apply(Entry e, String mode, Runnable previous) {
        if (e == null || !e.pack.accepts(mode)) return;
        if (e.pack.installed(page)) {
            activate(e.pack, mode);
            return;
        }
        boolean replace = e.pack.file(page).isFile();
        LinearLayout panel = page.column();
        LinearLayout list = scrollingContent(panel);
        page.add(list, page.txt(e.name, 19, page.ink, true), WRAP_CONTENT, 12);
        page.add(list, page.txt("Выбрано · " + names(Languages.choices(mode)),
            15, page.accentColor, true), WRAP_CONTENT, 8);
        long available = page.getNoBackupFilesDir().getUsableSpace();
        long needed = e.pack.installSpace() + ModelFiles.missing(page, false);
        boolean fits = available >= needed;
        if (replace) page.add(list, page.txt("Пакет не прошёл проверку. Старый файл заменим только после проверки нового.",
            15, page.ink, false), WRAP_CONTENT, 12);
        page.add(list, page.txt("Архив · " + e.size + "\nНа устройстве · " + e.installedSize
            + "\nДля установки нужно · " + Languages.formatSize(needed)
            + "\nСвободно · " + Languages.formatSize(available), 15, page.ink, false), WRAP_CONTENT, 14);
        if (!fits) {
            page.add(list, page.txt("Недостаточно места. Освободите память и повторите проверку.",
                15, page.accentColor, true), WRAP_CONTENT, 12);
            page.add(panel, page.button("Проверить место", Design.surfaceAlt(page), page.ink,
                () -> apply(e, mode, previous)), 48, 8);
        } else {
            page.add(list, page.txt("Для импорта выберите " + e.pack.id + ".tzf.gz из версии TinyASR "
                + ModelCatalog.REVISION + ". Пакет можно включить после проверки.",
                15, page.sub, false), WRAP_CONTENT, 12);
            String localAction = replace ? "Заменить из файла" : "Установить из файла";
            if (ModelDownload.online(page)) {
                page.add(list, page.txt("При загрузке Hugging Face увидит запрос файла по HTTPS. Звук и текст остаются на устройстве.",
                    14, page.sub, false), WRAP_CONTENT, 10);
                action(list, localAction, () -> requestImport(e.pack, mode));
                page.add(panel, page.button((replace ? "Скачать и заменить · " : "Скачать · ") + e.size, page.accentColor, Design.onAccent(page),
                    () -> ModelDownload.start(page, e.pack, mode)), 48, 8);
            } else {
                page.add(panel, page.button(localAction, page.accentColor, Design.onAccent(page),
                    () -> requestImport(e.pack, mode)), 48, 8);
            }
        }
        show(replace ? "Заменить пакет?" : "Установить пакет?", panel, previous);
    }

    private void changed() {
        ModelDownload task = ModelDownload.active;
        if (task == null || !dialog.isShowing() || page.isFinishing() || page.isDestroyed()) return;
        if (!task.finished) {
            if (downloading != task) {
                downloading = task;
                LinearLayout panel = page.column();
                LinearLayout list = scrollingContent(panel);
                page.add(list, page.txt(task.pack.names(), 18, page.ink, true), WRAP_CONTENT, 16);
                status = page.txt("", 15, page.sub, false);
                page.add(list, status, WRAP_CONTENT, 16);
                progress = new ProgressBar(page, null, android.R.attr.progressBarStyleHorizontal);
                progress.setProgressTintList(ColorStateList.valueOf(page.accentColor));
                page.add(list, progress, 20, 10);
                cancel = page.button(task.local ? "Отменить импорт" : "Отменить загрузку", Design.surfaceAlt(page), page.ink, () -> {
                    task.cancel();
                    changed();
                });
                page.add(panel, cancel, 48, 8);
                show("Установка пакета", panel, null);
            }
            cancel.setEnabled(!task.cancelled && !task.committing);
            cancel.setAlpha(task.cancelled ? .5f : 1f);
            if (task.cancelled) {
                // A blocking network read may take a while to yield to the cancellation flag.
                status.setText("Отменяю установку… Окно можно закрыть.");
                close.setVisibility(View.VISIBLE);
                dialog.setCancelable(true);
                dialog.setCanceledOnTouchOutside(true);
            } else {
                status.setText(task.progress >= 97 ? "Проверка и распаковка…"
                    : (task.local ? "Импорт · " : "Загрузка · ") + task.progress + " %  ·  " + task.pack.size());
            }
            progress.setContentDescription(status.getText());
            progress.setProgress(task.progress);
            return;
        }
        downloading = null;
        ModelDownload.active = null;
        if (task.cancelled) {
            showCatalogue();
            reload();
        } else if (task.error != null) {
            LinearLayout panel = page.column();
            LinearLayout list = scrollingContent(panel);
            page.add(list, page.txt(task.pack.names(), 18, page.ink, true), WRAP_CONTENT, 16);
            page.add(list, page.txt(task.error, 15, page.sub, false), WRAP_CONTENT, 12);
            page.add(panel, page.button("Повторить · " + task.pack.size(), page.accentColor, Design.onAccent(page),
                () -> {
                    if (task.local) requestImport(task.pack, task.mode);
                    else ModelDownload.start(page, task.pack, task.mode);
                }), 48, 8);
            show("Пакет не установлен", panel, this::showCatalogue);
        } else {
            reload();
            LinearLayout panel = page.column();
            LinearLayout list = scrollingContent(panel);
            page.add(list, page.txt(task.pack.names(), 18, page.ink, true), WRAP_CONTENT, 12);
            page.add(list, page.txt("SHA-256 и запуск проверены. Сейчас активен режим «"
                + Prefs.title(ModelRoute.language(page,target)) + "».", 15, page.sub, false), WRAP_CONTENT, 12);
            action(list, "Оставить текущий режим", this::showCatalogue);
            page.add(panel, page.button("Включить · " + Prefs.title(task.mode), page.accentColor,
                Design.onAccent(page), () -> activate(task.pack, task.mode)), 48, 8);
            show("Пакет установлен", panel, this::showCatalogue);
        }
    }
}
