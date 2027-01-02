package ru.stormcage.syllaba;

import java.util.Arrays;

public final class PassDiffChecks {
    // Braces mark the expected half-open intervals. {} is the empty side of an edit.
    private static void check(String from, String to) {
        String a = from.replace("{", "").replace("}", "");
        String b = to.replace("{", "").replace("}", "");
        int[][] actual = PassDiff.changes(a, b);
        StringBuilder left = new StringBuilder(a), right = new StringBuilder(b);
        for (int i = actual.length - 1; i >= 0; i--) {
            int[] range = actual[i];
            left.insert(range[1], '}').insert(range[0], '{');
            right.insert(range[3], '}').insert(range[2], '{');
        }
        if (!from.contentEquals(left) || !to.contentEquals(right))
            throw new AssertionError(from + " / " + to + " got " + left + " / " + right
                + " " + Arrays.deepToString(actual));
    }

    private static String repeated(String s, int count) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < count; i++) result.append(s);
        return result.toString();
    }

    private static void alternative(String before,String selected,String after,String expected) {
        int start=before.indexOf(selected);
        if(start<0) throw new AssertionError("selection missing");
        String actual=PassDiff.alternative(before,after,start,start+selected.length());
        if(!java.util.Objects.equals(actual,expected)) throw new AssertionError("alternative: "+actual);
    }

    private static void jump(PassDiff.Alternatives source,int a,int b,boolean back,String original,
                             int start,int end,int number,int total) {
        PassDiff.Change change=source.adjacent(a,b,back,original);
        if(change==null || change.start!=start || change.end!=end || change.number!=number
                || change.total!=total || source.selected(start,end).length==0)
            throw new AssertionError("incorrect jump from "+a+"/"+b+" backwards="+back);
    }

    private static void navigation() {
        String text="Я вижу новый дом.";
        PassDiff.Alternatives choices=new PassDiff.Alternatives(text,"Я вижу старый дом.",
            "Мы видим новый дом.", "Я вижу большой дом.", "Я вижу новый дом!");
        jump(choices,17,17,false,null,0,6,1,3);
        jump(choices,0,0,true,null,16,17,3,3);
        jump(choices,6,0,false,null,7,12,2,3);
        jump(choices,12,7,true,null,0,6,1,3);
        jump(choices,7,12,false,null,16,17,3,3);
        jump(choices,10,10,false,null,7,12,2,3);
        jump(choices,10,10,true,null,7,12,2,3);
        jump(choices,16,17,false,null,0,6,1,3);
        if(choices.adjacent(-1,0,false,null)!=null || choices.adjacent(0,18,true,null)!=null
                || choices.adjacent(17,0,false,null)!=null)
            throw new AssertionError("unusable or protected selection");
        String rendered="Я вижу старый дом.";
        PassDiff.Alternatives edited=new PassDiff.Alternatives(text,rendered,"Я вижу большой дом!");
        jump(edited,0,0,false,rendered,16,17,1,1);
        if(edited.adjacent(16,17,true,rendered)!=null || edited.adjacent(0,0,false,"нет версии")!=null)
            throw new AssertionError("revisiting edited text");
        jump(edited,0,0,false,null,7,12,1,2);
        PassDiff.Alternatives overlap=new PassDiff.Alternatives(text,"Я вижу старый дом.",
            "Я вижу домик.", "Я вижу новый дом!");
        jump(overlap,0,0,false,null,16,17,1,1);
        String unedited="Я вижу мой новый дом.";
        PassDiff.Alternatives deleted=new PassDiff.Alternatives(text,unedited,"Я люблю старый дом.");
        if(deleted.adjacent(0,0,false,unedited)!=null)
            throw new AssertionError("jump crossed a manual deletion");
        PassDiff.Alternatives emoji=new PassDiff.Alternatives("А 👩🏻‍💻 Б","А 👩🏾‍💻 Б");
        jump(emoji,0,0,false,null,2,2+"👩🏻‍💻".length(),1,1);
        for(PassDiff.Alternatives empty:new PassDiff.Alternatives[]{
            new PassDiff.Alternatives(text,"Я вижу дом.","Я вижу новый тёплый дом."),
            new PassDiff.Alternatives("Книга","Кот"),
            new PassDiff.Alternatives("Я вижу новый дом.","Я вижу очень\nстарый дом."),
            new PassDiff.Alternatives("Я вижу новый дом.","Я вижу "+repeated("a",65)+" дом."),
            new PassDiff.Alternatives("а "+repeated("б ",900),"в "+repeated("г ",900))})
            if(empty.adjacent(0,0,false,null)!=null) throw new AssertionError("unsafe jump");
    }

    private static void omissionChecks() {
        String[][] lost={
            {"Я вчера открыл Википелию и скачал документ", "Я вчера открыл Википедию."},
            {"Мы обсудили новый проект и отправили письмо заказчику", "Мы обсудили наш проект."},
            {"I will open Flies then call Maya", "I will open Files"},
            {"Сегодня я открыл. И скачал Audacity.", "Сегодня я открыл."},
            {"Открой Adobe Reader и отправь ссылку на проект", "Открой reader и отправь ссылку на проект."},
            {"Уже завтра", "Завтра!"}, {"Я я здесь", "я здесь"}, {"Счёт 42 готов", "Счёт готов"},
            {"Café рядом", "Cafe\u0301"}, {"Белый дом", "..."}, {"Время", ""},
            {repeated("слово ",12000)+"конец", repeated("слово ",12000)}
        };
        for (String[] pair:lost) if (!PassDiff.lostWords(pair[0],pair[1]))
            throw new AssertionError("omission missed for " + pair[1]);
        String[][] safe={
            {"Я вчера открыл Википелию и ещё раз", "Я вчера открыл Википедию"},
            {"I will open Flies and call Maya", "I will open Files."},
            {"I will open Flies before Monday", "I will open Files"},
            {"I will open Flies I will open Flies", "I will open Files"},
            {"Завтра мы встречаемся в пять часов после работы", "Завтра мы встречаемся в 5"},
            {"Я пишу короткий ответ без второй проверки", "Я пишу точный ответ"},
            {"Мы вчера отправили важное письмо заказчику утром", "Мы вчера послали заказчику утром"},
            {"в пять часов","В 5 часов."},{"Хорошо.","хорошо!"},{"","Новый"},
            {"Adobe", "Adobe Reader"}, {"Cafe\u0301", "Café"}, {"👋","!"},
            {"Привет мир","мир привет"}, {"Завтра до утра","До вечера"},
            {"GitHub открыт", "Git открыт"}, {"Очень новый дом","Красивый дом"}
        };
        for(String[] pair:safe) if(PassDiff.lostWords(pair[0],pair[1]))
            throw new AssertionError("unnecessary review for " + pair[0]);
    }

    public static void run() {
        omissionChecks();
        navigation();
        PassDiff.Alternatives choices=new PassDiff.Alternatives("Я вижу новый дом.",
            "Я вижу старый дом.", "Мы видим новый дом.", "Я вижу старый дом.", "Я вижу большой дом.");
        if(!Arrays.equals(choices.selected(7,12),new String[]{"старый","большой"})
                || !Arrays.equals(choices.selected(0,6),new String[]{"Мы видим"})
                || choices.selected(7,10).length!=0 || choices.selected(12,7).length!=0
                || choices.selected(0,17).length!=0 || choices.selected(12,12).length!=0
                || choices.selected(13,16).length!=0)
            throw new AssertionError("selection gesture alternatives");
        String prior="Дом · старый · Дом";
        String displayed="Дом · Я вижу новый дом · Дом";
        int at=displayed.indexOf("новый");
        VersionSelection pick=new VersionSelection(displayed,at+5,at,8);
        if(!"старый".equals(pick.alternative(prior,6,12,"Я вижу старый дом"))
                || pick.alternative("Том · старый · Дом",6,12,"Я вижу старый дом")!=null
                || pick.alternative("Дом · старый · Том",6,12,"Я вижу старый дом")!=null
                || pick.alternative(prior,6,99,"Я вижу старый дом")!=null
                || new VersionSelection(displayed,0,3,8).alternative(prior,6,12,"Том")!=null
                || new VersionSelection(displayed,at,at,8).alternative(prior,6,12,"Я вижу старый дом")!=null
                || !pick.current(displayed,at+5,at,8) || pick.current(displayed,at,at+5,8)
                || pick.current(displayed,at+5,at,9) || pick.current(displayed+"!",at+5,at,8))
            throw new AssertionError("editor version boundary");
        alternative("Я вижу новый дом.","новый","Мы видим новый дом.",null);
        alternative("Я вижу новый дом.","новый","Я вижу старый дом.","старый");
        alternative("Привет! Откроем гитхаб после обеда.","гитхаб","Привет. Откроем GitHub после ужина!","GitHub");
        alternative("Создать митинг ноутс для всех","митинг ноутс","Создать meeting notes для всех","meeting notes");
        alternative("Создать митинг ноутс для всех","митинг","Создать meeting notes для всех",null);
        alternative("Там был дом","был","Там дом",null);
        alternative("Мой дом здесь","дом","Мой новый\nдомик здесь",null);
        alternative("Есть 👩🏻‍💻 тут","👩🏻‍💻","Есть 👩🏾‍💻 тут","👩🏾‍💻");
        alternative("Есть 👩🏻‍💻 тут","👩","Есть 👩🏾‍💻 тут",null);
        alternative("Книга","Книга","Журнал",null);
        alternative("Моя книга","книга","Моя "+repeated("x",65),null);
        alternative("a "+repeated("x",4095),"a","b",null);
        if(PassDiff.alternative("а а а","а б а",2,3)==null
                || PassDiff.alternative("а а а","а б а",0,1)!=null)
            throw new AssertionError("repeat position");
        check("", "");
        check("{}", "{Hello!}");
        check("{Привет}", "{}");
        check("Мир", "Мир");
        check("я \t  вижу\u00a0дом", "я вижу дом");
        check("Привет {}мир{}", "Привет {мой} мир{!}");
        check("Привет{,} мир{!}", "Привет {}мир{.}");
        check("{Один} и {два} затем {три}", "{One} и {two} затем {three}");
        check("{раз два} три {четыре}", "{начало} три {пять шесть}");
        check("Слово {слово} рядом", "Слово {}рядом");
        check("да да {}нет", "да да {да} нет");
        check("a{\r\n}b", "a{\n}b");
        check("a{!}?", "a{…}?");
        check("A {cafe\u0301} на {и\u0306}", "A {café} на {й}");
        check("{𐐀Test} 𐐀", "{𐐁Test} 𐐀");
        check("Это {👩🏾‍💻} и {🇷🇺}", "Это {👩🏻‍💻} и {🇨🇦}");
        check("{❤️ 1️⃣}!", "{💚 2️⃣}!");
        check("今{天}!", "今{日}!");
        check("a {x} b c d e f g h i {y} j", "a {q} b c d e f g h i {z} j");
        String middle = repeated("слово ", 1500);
        check("{начало} " + middle + "{конец}", "{вчера} " + middle + "{сегодня}");
        check(repeated("a ", 3000), repeated("b ", 3000));
        check(repeated("!", 9000), "?");
        check(repeated("x", 65537), "y");
        if (PassDiff.changes(null, null).length != 0) throw new AssertionError("null input");
    }

    public static void main(String[] args) {
        run();
        System.out.println("Pass diff checks passed");
    }
}
