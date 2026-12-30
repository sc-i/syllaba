package ru.stormcage.syllaba;

import static ru.stormcage.syllaba.Design.*;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Local per-device dictionary of exact written forms. */
public final class ReplacementsActivity extends Page {
    static final String EXTRA_ORIGINAL="ru.stormcage.syllaba.original";
    static final String EXTRA_CORRECTED="ru.stormcage.syllaba.corrected";
    static final String EXTRA_TERMS="ru.stormcage.syllaba.terms";
    static final String EXTRA_HINT="ru.stormcage.syllaba.proposedHint";
    private Replacements rules;
    private LexiconTransfer transfer;
    private int editing=-2;
    private EditText source,target,example,variants,terms;
    private String vocabulary,termBase,termOrder;
    private CheckBox addHint,addRule;
    private String query="";
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        transfer=new LexiconTransfer(this,()->{ query=""; reload(); },state);
        if (state!=null) query=state.getString("query","");
        reload();
        if (getLastNonConfigurationInstance() instanceof Lexicon.Merge review) {
            transfer.resumeReview(review);
        } else if (getLastNonConfigurationInstance() instanceof LexiconCsv csv) {
            transfer.resumeReview(csv);
        } else if (state!=null && state.containsKey("terms")) {
            if (vocabulary.equals(state.getString("termBase")))
                editTerms(state.getString("terms",""),state.getString("termOrder",vocabulary));
            else Toast.makeText(this,"Словарь изменился. Откройте его ещё раз.",Toast.LENGTH_LONG).show();
        } else if (state!=null && state.containsKey("edit")) {
            int i=state.getInt("edit");
            if (i>=-1 && i<rules.from.size() && rules.encode().equals(state.getString("base"))) {
                edit(i,state.getString("source",""),state.getString("target",""));
                example.setText(state.getString("example",""));
                variants.setText(state.getString("variants",""));
                addHint.setChecked(state.getBoolean("hint"));
                addRule.setChecked(state.getBoolean("rule",true));
            }
        } else if (state==null) {
            Intent intent=getIntent();
            if (intent.getBooleanExtra(EXTRA_TERMS,false)) {
                intent.removeExtra(EXTRA_TERMS);
                String hint=intent.getStringExtra(EXTRA_HINT);
                intent.removeExtra(EXTRA_HINT);
                editTerms(hint==null || hint.isEmpty()?vocabulary:withHint(hint));
                return;
            }
            String a=intent.getStringExtra(EXTRA_ORIGINAL), b=intent.getStringExtra(EXTRA_CORRECTED);
            intent.removeExtra(EXTRA_ORIGINAL);
            intent.removeExtra(EXTRA_CORRECTED);
            if (a!=null && b!=null && new Replacements().set(-1,a,b)==null) {
                int existing=rules.find(a);
                edit(existing,a.trim(),b.trim());
            }
        }
    }
    @Override public Object onRetainNonConfigurationInstance() {
        return transfer.currentReview();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        transfer.result(request,result,data);
    }
    private void reload() {
        vocabulary=Prefs.vocabulary(this);
        rules=Replacements.read(this);
        draw();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        transfer.saveState(out);
        out.putString("query",query);
        if (terms!=null) {
            out.putString("terms",terms.getText().toString());
            out.putString("termBase",termBase);
            out.putString("termOrder",termOrder);
        }
        if (editing>=-1 && source!=null && target!=null) {
            out.putString("base",rules.encode());
            out.putInt("edit",editing);
            out.putString("source",source.getText().toString());
            out.putString("target",target.getText().toString());
            out.putString("example",example.getText().toString());
            out.putString("variants",variants.getText().toString());
            out.putBoolean("hint",addHint.isChecked());
            out.putBoolean("rule",addRule.isChecked());
        }
    }
    private void draw() {
        body.removeAllViews();
        toolbar("Словарь",true);
        boolean empty=rules.from.isEmpty();
        LinearLayout info=card(null);
        entry(info,"Подсказки для распознавания",TermList.terms(vocabulary).size()+" записей · "
            +vocabulary.length()+" из 800 знаков",new Glyph(this,"chevron",sub),()->editTerms(vocabulary));
        divider(info);
        Switch suggest=new Switch(this);
        suggest.setMinHeight(d(48));
        suggest.setChecked(Prefs.option(this,"suggestTerms",true));
        suggest.setContentDescription("Предлагать правило из правки");
        suggest.setOnCheckedChangeListener((v,on)->Prefs.get(this).edit().putBoolean("suggestTerms",on).apply());
        entry(info,"Предлагать правило из правки","В сравнении последней диктовки. Сохранение только по вашему выбору.",suggest,suggest::toggle);
        divider(info);
        if (empty) {
            TextView example=txt("гит хаб   →   GitHub",21,accentColor,true);
            example.setGravity(Gravity.CENTER);
            add(info,example,WRAP,14);
        } else {
            Switch toggle=new Switch(this);
            toggle.setChecked(Prefs.option(this,Replacements.ENABLED,true));
            toggle.setContentDescription("Применять замены");
            toggle.setOnCheckedChangeListener((v,on) -> Prefs.get(this).edit()
                .putBoolean(Replacements.ENABLED,on).apply());
            entry(info,"Применять замены",null,toggle,toggle::toggle);
            divider(info);
        }
        TextView intro=txt(empty ? "Если имя или название часто распознаётся с ошибкой, укажите, как его писать."
            : "Замены действуют в Syllaba и её клавиатуре. Чтобы изменить или удалить правило, коснитесь его.",15,ink,false);
        intro.setPadding(d(4),d(12),d(4),d(8));
        add(info,intro,WRAP,0);
        divider(info);
        entry(info,"Перенос словаря и замен","Импорт CSV и JSON · Экспорт JSON",new Glyph(this,"chevron",sub),transfer::menu);
        if (rules.from.size()<Replacements.LIMIT)
            add(body,button("Добавить замену",accentColor,onAccent(this),() -> edit(-1,"","")),52,12);
        if (!empty || !vocabulary.isEmpty()) {
            if (!empty) add(body,button("Проверить фразу",panelColor,accentColor,this::test),52,6);
            LinearLayout section=card("Подсказки и замены  ·  "+rules.from.size()+" из "+Replacements.LIMIT+" замен");
            LinearLayout list=column();
            if (rules.from.size()>1 || !query.isEmpty() || !vocabulary.isEmpty()) {
                EditText search=field(section,"Поиск","Слово или замена",query,96);
                watch(search,() -> {
                    query=search.getText().toString();
                    filter(list);
                });
            }
            add(section,list,WRAP,0);
            filter(list);
        }
        TextView scope=txt("Только после проверки записи. Регистр исходной фразы не важен. Замены хранятся на устройстве.",14,sub,false);
        scope.setPadding(d(6),0,d(6),d(10));
        add(body,scope,WRAP,18);
    }
    private void filter(LinearLayout list) {
        list.removeAllViews();
        String key=TermRules.key(query);
        ArrayList<String> hits=new ArrayList<>();
        for (String term:TermList.terms(vocabulary)) if (TermRules.key(term).contains(key)) hits.add(term);
        if (!hits.isEmpty())
            entry(list,"Подсказки · "+hits.size(),String.join(", ",hits),null,()->editTerms(vocabulary));
        LinkedHashMap<String,ArrayList<Integer>> groups=new LinkedHashMap<>();
        for (int i=0;i<rules.from.size();i++) {
            if (!TermRules.key(rules.from.get(i)).contains(key) && !TermRules.key(rules.to.get(i)).contains(key)) continue;
            groups.computeIfAbsent(rules.to.get(i),s->new ArrayList<>()).add(i);
        }
        for (ArrayList<Integer> indices:groups.values()) {
            if (list.getChildCount()>0) divider(list);
            int at=indices.get(0);
            ArrayList<String> names=new ArrayList<>();
            for (int i:indices) names.add(rules.from.get(i));
            entry(list,rules.to.get(at),"Вместо «"+String.join("», «",names)+"»",null,()->{
                if (indices.size()==1) edit(at,rules.from.get(at),rules.to.get(at));
                else new AlertDialog.Builder(this).setTitle("Изменить вариант")
                    .setItems(names.toArray(new String[0]),(d,n)->{
                        int pos=indices.get(n);
                        edit(pos,rules.from.get(pos),rules.to.get(pos));
                    }).setNegativeButton("Отмена",null).show();
            });
        }
        if (list.getChildCount()==0) entry(list,"Ничего не найдено","Попробуйте другое слово.",null,null);
    }
    private void watch(EditText input,Runnable change) {
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int p,int n,int a) {}
            public void onTextChanged(CharSequence s,int p,int n,int a) {}
            public void afterTextChanged(Editable ignored) {change.run();}
        });
    }
    private void test() {
        ScrollView scroll=new ScrollView(this);
        LinearLayout box=column();
        box.setPadding(d(22),0,d(22),d(12));
        scroll.addView(box);
        EditText before=field(box,"Было","Введите фразу",rules.from.get(0),512);
        TextView after=txt("",17,ink,false);
        after.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(box,txt("Стало",14,accentColor,true),WRAP,14);
        add(box,after,WRAP,6);
        Runnable update=() -> {
            String text=before.getText().toString();
            String result=rules.apply(text);
            after.setText(text.isEmpty()?"Введите фразу":text.equals(result)?"Без изменений":result);
        };
        watch(before,update);
        update.run();
        add(box,txt("Здесь работают все правила, даже если автозамены выключены. Фраза не сохраняется.",14,sub,false),WRAP,14);
        new AlertDialog.Builder(this).setTitle("Проверить фразу").setView(scroll).setPositiveButton("Готово",null).show();
    }
    private EditText field(LinearLayout box,String title,String example,String value,int limit) {
        TextView label=txt(title,14,accentColor,true);
        add(box,label,WRAP,14);
        EditText text=new EditText(this);
        text.setId(View.generateViewId());
        label.setLabelFor(text.getId());
        text.setTextColor(ink);
        text.setHintTextColor(sub);
        text.setTextSize(17);
        text.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        text.setSingleLine(true);
        text.setSaveEnabled(false);
        text.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        text.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_FLAG_NO_EXTRACT_UI
            |(limit==64 ? EditorInfo.IME_ACTION_NEXT : EditorInfo.IME_ACTION_DONE));
        text.setHint(example);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        text.setText(value);
        text.setSelection(text.length());
        text.setMinHeight(d(48));
        add(box,text,WRAP,0);
        return text;
    }
    private EditText multiline(LinearLayout box,String title,String hint,String value) {
        EditText text=field(box,title,hint,value,4096);
        text.setSingleLine(false);
        text.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        text.setMaxLines(6);
        text.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        text.setSelection(text.length());
        return text;
    }
    private CheckBox option(LinearLayout box,String title,boolean checked) {
        CheckBox choice=new CheckBox(this);
        choice.setText(title);
        choice.setTextColor(ink);
        choice.setChecked(checked);
        choice.setMinHeight(d(48));
        add(box,choice,WRAP,4);
        return choice;
    }
    private void editTerms(String value) {
        editTerms(value,vocabulary);
    }
    private void editTerms(String value,String order) {
        termBase=vocabulary;
        termOrder=order;
        ScrollView scroll=new ScrollView(this);
        LinearLayout box=column();
        box.setPadding(d(22),0,d(22),d(12));
        scroll.addView(box);
        terms=multiline(box,"Через запятую или с новой строки. Подсказку с запятой заключите в двойные кавычки.",
            "GitHub, Невский проспект",value);
        terms.setMinLines(3);
        TextView status=txt("",15,accentColor,false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(box,status,WRAP,10);
        TextView preview=button("Что получит модель",android.graphics.Color.TRANSPARENT,accentColor,()->{
            if (terms==null) return;
            previewTerms(TermList.updated(termOrder,terms.getText().toString()));
        });
        add(box,preview,WRAP,4);
        String info=ModelRoute.resolve(this,ModelRoute.EDITOR,Prefs.language(this))==null
            ?"Выбранная модель недоступна. Установите языковой пакет, чтобы использовать подсказки."
            :"Подсказки передаются в оба прохода. Берём до 200 последних слов. TinyASR выбирает до 32 фраз и может пропустить короткие и частые слова. Изменённые термины переходят в конец списка. Длинный список может ухудшить автоопределение языка.";
        add(box,txt(info,14,sub,false),WRAP,12);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Свой словарь")
            .setView(scroll).setPositiveButton("Сохранить",null).setNegativeButton("Отмена",null).create();
        dialog.setOnDismissListener(d->terms=null);
        dialog.setOnShowListener(d->{
            Button save=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            Runnable update=()->{
                if (terms==null) return;
                String raw=terms.getText().toString().trim();
                String duplicate=TermList.duplicate(raw);
                String candidate=TermList.updated(termOrder,raw);
                String message=candidate.length()+" из 800 знаков";
                boolean valid=true;
                try {
                    Lexicon.valid(raw,true);
                    Lexicon.valid(candidate,true);
                    if (!duplicate.isEmpty()) throw new Lexicon.Invalid("Повтор подсказки «"+duplicate+"»");
                    if (!raw.isEmpty() && candidate.isEmpty()) throw new Lexicon.Invalid("Добавьте слово или очистите поле.");
                    TermList.Preview window=new TermList.Preview(candidate,TermList.WORD_LIMIT);
                    if (!window.excluded.isEmpty())
                        message+="\nВне лимита слов · "+window.excluded.size()+". Проверьте список перед сохранением.";
                    for (String term:TermList.terms(raw)) {
                        String match=rules.conflict(-1,term);
                        if (!match.isEmpty()) {
                            message+="\nСрабатывает также замена «"+match+"». Проверьте её перед диктовкой.";
                            break;
                        }
                    }
                } catch (Lexicon.Invalid e) {valid=false;message=e.getMessage();}
                save.setEnabled(valid);
                preview.setVisibility(valid && !candidate.isEmpty()?View.VISIBLE:View.GONE);
                status.setText(message);
            };
            watch(terms,update);
            update.run();
            save.setOnClickListener(v->{
                if (stale(dialog)) return;
                String updated=TermList.updated(termOrder,terms.getText().toString());
                if (updated.equals(termBase)) {dialog.dismiss();return;}
                Runnable commit=()->{
                    if (stale(dialog)) return;
                    Prefs.get(this).edit().putString("vocabulary",updated).apply();
                    dialog.dismiss();reload();
                };
                if (!termBase.isEmpty() && updated.isEmpty())
                    new AlertDialog.Builder(this).setTitle("Удалить все подсказки?")
                        .setMessage("Автозамены останутся.").setNegativeButton("Отмена",null)
                        .setPositiveButton("Удалить",(dd,which)->commit.run()).show();
                else commit.run();
            });
        });
        dialog.show();
    }

    private void previewTerms(String candidate) {
        TermList.Preview window=new TermList.Preview(candidate,TermList.WORD_LIMIT);
        StringBuilder text=new StringBuilder("В оба прохода передадим ")
            .append(window.wordCount).append(" из ").append(TermList.WORD_LIMIT)
            .append(" слов. Модель сама отберёт до 32 фраз.");
        ArrayList<String> eligible=new ArrayList<>();
        if (!window.excluded.isEmpty()) {
            text.append("\n\nВне лимита\n");
            for (String term:window.excluded) {
                text.append(term);
                if (TermList.words(term)>TermList.WORD_LIMIT) text.append(" · сократите фразу");
                else eligible.add(term);
                text.append('\n');
            }
            if (!eligible.isEmpty())
                text.append("Чтобы вернуть подсказку, переместите её в конец. Она займёт место более ранних. Изменения вступят в силу после сохранения.");
        }
        if (!window.included.isEmpty())
            text.append("\n\nПередадим модели\n").append(String.join("\n",window.included));
        AlertDialog.Builder preview=new AlertDialog.Builder(this).setTitle("Подсказки для диктовки")
            .setMessage(text).setNegativeButton("Назад",null);
        if (!eligible.isEmpty()) preview.setPositiveButton("Вернуть в список",(d,which)->{
            new AlertDialog.Builder(this).setTitle("Переместить в конец")
                .setItems(eligible.toArray(new String[0]),(picker,index)->{
                    if (terms==null || !candidate.equals(TermList.updated(termOrder,terms.getText().toString()))) return;
                    String updated=TermList.prioritize(candidate,eligible.get(index));
                    if (updated.equals(candidate) || updated.length()>Lexicon.MAX_VOCABULARY) {
                        Toast.makeText(this,"Сократите список перед перестановкой.",Toast.LENGTH_LONG).show();
                        return;
                    }
                    termOrder=updated;
                    terms.setText(updated);
                    terms.setSelection(terms.length());
                    previewTerms(updated);
                }).setNegativeButton("Отмена",null).show();
        });
        preview.show();
    }
    private void edit(int index,String a,String b) {
        editing=index;
        ScrollView scroll=new ScrollView(this);
        LinearLayout box=column();
        box.setPadding(d(22),0,d(22),d(12));
        scroll.addView(box);
        source=field(box,"Как распозналось","гит хаб",a,64);
        target=field(box,"Что вставить","GitHub",b,96);
        addRule=option(box,"Сохранить точную замену",true);
        addHint=option(box,"Добавить написание как подсказку",false);
        variants=multiline(box,"Ещё варианты распознавания","Через запятую или с новой строки","");
        if (index>=0 && !b.equals(rules.to.get(index)))
            add(box,txt("Сейчас — "+rules.to.get(index),14,sub,false),WRAP,6);
        example=field(box,"Проверить на фразе","По умолчанию — исходная фраза","",512);
        TextView sample=txt("",15,accentColor,true);
        sample.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        sample.setGravity(Gravity.CENTER);
        sample.setPadding(d(12),d(12),d(12),d(12));
        sample.setBackground(shape(surfaceAlt(this),16,this));
        add(box,sample,WRAP,12);
        AlertDialog.Builder builder=new AlertDialog.Builder(this)
            .setTitle(index<0?"Новая замена":"Изменить замену").setView(scroll)
            .setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null);
        if (index>=0) builder.setNeutralButton("Удалить",null);
        AlertDialog dialog=builder.create();
        dialog.setOnDismissListener(d -> {editing=-2;source=target=example=variants=null;addRule=addHint=null;});
        dialog.setOnShowListener(d -> {
            Button save=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            TextWatcher watch=new TextWatcher() {
                public void beforeTextChanged(CharSequence s,int p,int n,int a) {}
                public void onTextChanged(CharSequence s,int p,int n,int a) {}
                public void afterTextChanged(Editable ignored) {
                    if (source==null) return;
                    String left=source.getText().toString().trim(),right=target.getText().toString().trim();
                    boolean ready=(!addRule.isChecked() || !left.isEmpty())&&!right.isEmpty()
                        && (addHint.isChecked()||addRule.isChecked());
                    variants.setEnabled(addRule.isChecked());
                    save.setEnabled(ready);
                    sample.setVisibility(ready?View.VISIBLE:View.GONE);
                    if (!ready) return;
                    Replacements draft=rules.copy();
                    String error=addRule.isChecked()?draft.setVariants(index,left,right,variants.getText().toString()):null;
                    if (error==null && addHint.isChecked()) error=hintError(right);
                    save.setEnabled(error==null);
                    String before=example.length()==0?left:example.getText().toString();
                    String result=draft.apply(before);
                    String preview=result.equals(before)?"Без изменений":"Было — "+before+"\nСтало — "+result;
                    String conflict=addRule.isChecked()?draft.conflict(index<0?rules.from.size():index,left):"";
                    for (int i=rules.from.size();i<draft.from.size() && conflict.isEmpty();i++)
                        conflict=draft.conflict(i,draft.from.get(i));
                    if (!conflict.isEmpty()) preview+="\nПересечение с «"+conflict+"». Длинная фраза имеет приоритет.";
                    if (addHint.isChecked()) preview+="\nПодсказка для модели — "+right;
                    sample.setText(error!=null?error:preview);
                }
            };
            source.addTextChangedListener(watch);
            target.addTextChangedListener(watch);
            example.addTextChangedListener(watch);
            variants.addTextChangedListener(watch);
            addHint.setOnCheckedChangeListener((v,on)->watch.afterTextChanged(null));
            addRule.setOnCheckedChangeListener((v,on)->watch.afterTextChanged(null));
            watch.afterTextChanged(null);
            save.setOnClickListener(v -> {
                if (stale(dialog)) return;
                Replacements next=rules.copy();
                String right=target.getText().toString().trim();
                String error=addRule.isChecked()?next.setVariants(index,source.getText().toString(),right,
                    variants.getText().toString()):null;
                if (error==null && addHint.isChecked()) error=hintError(right);
                if (error!=null) {
                    EditText bad=target.length()==0 || source.getText().toString().trim().equals(target.getText().toString().trim())
                        ?target:source;
                    bad.requestFocus();
                    bad.setError(error);
                    return;
                }
                new Lexicon(addHint.isChecked()?withHint(right):vocabulary,next).save(this);
                query="";
                dialog.dismiss();
                reload();
            });
            if (index>=0) dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v ->
                new AlertDialog.Builder(this).setTitle("Удалить замену?")
                    .setMessage(rules.from.get(index)+"   →   "+rules.to.get(index))
                    .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(q,w)->{
                        if (stale(dialog)) return;
                        rules.from.remove(index); rules.to.remove(index);
                        query="";
                        rules.save(this);
                        dialog.dismiss(); draw();
                    }).show());
        });
        source.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            |WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
    }
    private String withHint(String term) {
        return TermList.append(vocabulary,java.util.Collections.singletonList(term));
    }
    private String hintError(String term) {
        if (TermList.terms(TermList.storage(term)).size()!=1) return "Для подсказки укажите одно написание.";
        if (TermList.contains(vocabulary,term)) return "Такая подсказка уже есть. Снимите отметку добавления подсказки.";
        try {Lexicon.valid(withHint(term),true);}
        catch (Lexicon.Invalid e) {return e.getMessage();}
        return null;
    }
    private boolean stale(AlertDialog dialog) {
        if (new Lexicon(vocabulary,rules).same(Lexicon.read(this))) return false;
        dialog.dismiss();
        reload();
        Toast.makeText(this,"Список изменился. Откройте замену ещё раз.",Toast.LENGTH_LONG).show();
        return true;
    }
}
