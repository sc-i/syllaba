package ru.stormcage.syllaba;

import java.util.ArrayList;

/** One level of navigation at most. Preserve the order of the short flat menu. */
final class ReviewMenu {
    private static final int LIMIT=6;
    static final class Item {
        final String label,action;
        final ReviewMenu child;
        Item(String label,String action,ReviewMenu child) {
            this.label=label;
            this.action=action;
            this.child=child;
        }
    }

    final String title;
    private final ArrayList<Item> items=new ArrayList<>();

    private ReviewMenu(String title) { this.title=title; }
    int size() { return items.size(); }
    Item item(int index) { return items.get(index); }
    String[] labels() {
        String[] result=new String[size()];
        for(int i=0;i<result.length;i++) result[i]=item(i).label;
        return result;
    }
    private void add(String label,String action) {
        items.add(new Item(label,action,null));
    }
    private void append(ReviewMenu section,boolean group) {
        if(group && section.size()>1) items.add(new Item(section.title+"…",null,section));
        else items.addAll(section.items);
    }

    static ReviewMenu create(boolean letters,boolean pairs,boolean matches,boolean repeats,
                             int lines,boolean compare,boolean retry,boolean batch) {
        ReviewMenu main=new ReviewMenu(letters || pairs || matches ? "Выделенный текст"
            : repeats ? "Черновик" : "Строка");
        if(letters) main.add("Регистр и раскладка","reviewCase");
        if(pairs) main.add("Кавычки и скобки","reviewPairs");
        ReviewMenu find=new ReviewMenu("Поиск по тексту");
        if(matches) {
            find.add("Следующее совпадение","matchNext");
            find.add("Предыдущее совпадение","matchPrevious");
            if(batch) find.add("Заменить совпадения…","matchBatch");
        }
        if(repeats) find.add("Найти повтор","repeatNext");
        ReviewMenu line=new ReviewMenu("Действия со строкой");
        if((lines&ReviewLine.SENTENCE)!=0) line.add("Выделить предложение","sentenceSelect");
        if((lines&ReviewLine.SELECT)!=0) line.add("Выделить строку","lineSelect");
        if((lines&ReviewLine.UP)!=0) line.add("Переместить строку выше","lineUp");
        if((lines&ReviewLine.DOWN)!=0) line.add("Переместить строку ниже","lineDown");
        ReviewMenu verification=new ReviewMenu("Проверка и сведения");
        verification.add("Сведения о тексте","draftStats");
        if(compare) verification.add("Сравнить текст","reviewText");
        if(retry) verification.add("Проверить ещё раз","retry");
        int total=main.size()+find.size()+line.size()+verification.size();
        main.append(find,total>LIMIT);
        main.append(line,main.size()+line.size()+verification.size()>LIMIT);
        main.append(verification,main.size()+verification.size()>LIMIT);
        return main;
    }
}
