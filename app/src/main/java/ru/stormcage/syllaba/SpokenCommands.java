package ru.stormcage.syllaba;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;

/** Local commands in a finished transcript. No access to the editor or its existing text. */
final class SpokenCommands {
    static final int OFF = 0, PREFIX = 1, FAST = 2, ONLY = 4;

    private SpokenCommands() {}

    private enum Kind { PUNCTUATION, OPEN, CLOSE, JOIN, WORD, BREAK, CURRENCY, COMPACT, RESUME, EMOJI }

    private static final class Node {
        final Map<String, Node> next = new HashMap<>();
        Kind kind;
        String output;
        boolean guarded;
        String[][] options;
    }

    private static final Node ROOT = new Node();

    private static void add(Kind kind, String output, String... names) {
        register(kind,output,false,null,names);
    }

    // Common words such as "space" or "минус" need a prefix even in fast dictation.
    private static void guarded(Kind kind, String output, String... names) {
        register(kind,output,true,null,names);
    }

    private static void register(Kind kind,String output,boolean guarded,String[][] options,String... names) {
        for (String name : names) {
            Node node = ROOT;
            for (String word : name.split(" "))
                node = node.next.computeIfAbsent(word, key -> new Node());
            node.kind = kind;
            node.output = output;
            node.guarded = guarded;
            node.options = options;
        }
    }

    private static void emoji(String output,String ru,String en) {
        add(Kind.EMOJI,output,"эмодзи "+ru,ru+" эмодзи","emoji "+en,en+" emoji");
    }

    private static void variants(String ru,String en,String[][] options) {
        register(Kind.EMOJI,null,false,options,"эмодзи "+ru,ru+" эмодзи","emoji "+en,en+" emoji");
        for (String[] option:options) emoji(option[0],option[1],option[2]);
    }

    static {
        add(Kind.PUNCTUATION, ",", "запятая", "comma");
        add(Kind.PUNCTUATION, ".", "точка", "period", "full stop");
        add(Kind.PUNCTUATION, "?", "вопросительный знак", "знак вопроса", "question mark");
        add(Kind.PUNCTUATION, "!", "восклицательный знак", "exclamation mark", "exclamation point");
        add(Kind.PUNCTUATION, ":", "двоеточие", "colon");
        add(Kind.PUNCTUATION, ";", "точка с запятой", "semicolon", "semi colon");
        add(Kind.PUNCTUATION, "…", "многоточие", "ellipsis");
        add(Kind.WORD, "—", "тире", "dash", "em dash");
        add(Kind.BREAK, "\n", "новая строка", "с новой строки", "перенос строки", "new line", "newline", "line break");
        add(Kind.BREAK, "\n\n", "новый абзац", "новый параграф", "new paragraph");
        add(Kind.OPEN, "«", "открыть кавычки", "открыть кавычку", "открывающая кавычка");
        add(Kind.CLOSE, "»", "закрыть кавычки", "закрыть кавычку", "закрывающая кавычка");
        add(Kind.OPEN, "“", "open quote", "open quotes", "quote");
        add(Kind.CLOSE, "”", "close quote", "close quotes", "end quote");
        add(Kind.OPEN, "「", "открыть китайские кавычки", "open chinese quote");
        add(Kind.CLOSE, "」", "закрыть китайские кавычки", "close chinese quote");
        add(Kind.OPEN, "(", "открыть скобку", "открыть скобки", "открывающая скобка", "open parenthesis", "open paren");
        add(Kind.CLOSE, ")", "закрыть скобку", "закрыть скобки", "закрывающая скобка", "close parenthesis", "close paren");
        add(Kind.OPEN, "[", "открыть квадратную скобку", "open bracket", "open square bracket");
        add(Kind.CLOSE, "]", "закрыть квадратную скобку", "close bracket", "close square bracket");
        add(Kind.OPEN, "{", "открыть фигурную скобку", "open brace");
        add(Kind.CLOSE, "}", "закрыть фигурную скобку", "close brace");
        add(Kind.OPEN, "<", "открыть угловую скобку", "open angle bracket");
        add(Kind.CLOSE, ">", "закрыть угловую скобку", "close angle bracket");
        add(Kind.JOIN, "@", "собака", "знак собаки", "at sign", "at symbol");
        add(Kind.JOIN, ".", "точка без пробела", "dot");
        add(Kind.JOIN, ":", "двоеточие без пробела", "colon no space");
        add(Kind.JOIN, "/", "слеш", "слэш", "косая черта", "slash", "forward slash");
        add(Kind.JOIN, "\\", "обратный слеш", "обратный слэш", "backslash");
        add(Kind.JOIN, "-", "дефис", "hyphen");
        add(Kind.JOIN, "_", "нижнее подчёркивание", "нижнее подчеркивание", "underscore");
        add(Kind.JOIN, "+", "знак плюс", "plus sign");
        add(Kind.JOIN, "'", "апостроф", "apostrophe");
        add(Kind.JOIN, "|", "вертикальная черта", "vertical bar");
        add(Kind.JOIN, "&", "амперсанд", "ampersand");
        add(Kind.JOIN, "?", "вопрос без пробелов", "question mark no space");
        add(Kind.JOIN, "=", "равно без пробелов", "equals no space");
        add(Kind.JOIN, "#", "решётка без пробелов", "решетка без пробелов", "hash no space");
        add(Kind.OPEN, "#", "знак решётки", "знак решетки", "hash sign", "number sign");
        guarded(Kind.OPEN, "#", "решётка", "решетка", "хэштег", "хештег", "hashtag", "hash");
        add(Kind.OPEN, "№", "знак номера", "numero sign");
        add(Kind.JOIN, "*", "символ звёздочка", "символ звездочка", "asterisk");
        add(Kind.JOIN, "~", "тильда", "tilde");
        add(Kind.JOIN, "^", "знак степени", "caret sign");
        add(Kind.WORD, "+", "знак сложения", "addition sign");
        add(Kind.WORD, "−", "знак минус", "minus sign");
        add(Kind.WORD, "±", "знак плюс минус", "plus minus sign");
        add(Kind.WORD, "×", "знак умножения", "multiplication sign");
        add(Kind.WORD, "÷", "знак деления", "division sign");
        add(Kind.WORD, "=", "знак равно", "знак равенства", "equals sign", "equal sign");
        add(Kind.WORD, "≠", "знак не равно", "not equal sign");
        add(Kind.WORD, "≈", "знак примерно равно", "approximately equal sign");
        add(Kind.WORD, ">", "знак больше", "greater than sign");
        add(Kind.WORD, "<", "знак меньше", "less than sign");
        add(Kind.WORD, "≥", "знак больше или равно", "greater than or equal sign");
        add(Kind.WORD, "≤", "знак меньше или равно", "less than or equal sign");
        guarded(Kind.WORD, "+", "плюс", "plus");
        guarded(Kind.WORD, "−", "минус", "minus");
        guarded(Kind.WORD, "×", "умножить на", "times", "multiplied by");
        guarded(Kind.WORD, "÷", "разделить на", "divided by");
        guarded(Kind.WORD, "=", "равно", "equals");
        guarded(Kind.WORD, "≠", "не равно", "not equal to");
        guarded(Kind.WORD, ">", "больше", "greater than");
        guarded(Kind.WORD, "<", "меньше", "less than");
        guarded(Kind.WORD, "≥", "больше или равно", "greater than or equal to");
        guarded(Kind.WORD, "≤", "меньше или равно", "less than or equal to");
        add(Kind.CLOSE, "%", "знак процента", "percent sign");
        add(Kind.CLOSE, "°", "знак градуса", "degree sign");
        add(Kind.CURRENCY, "$", "знак доллара", "dollar sign");
        add(Kind.CURRENCY, "¢", "знак цента", "cent sign");
        add(Kind.CURRENCY, "£", "знак фунта", "знак фунта стерлингов", "pound sign", "pound sterling sign");
        add(Kind.CURRENCY, "€", "знак евро", "euro sign");
        add(Kind.CURRENCY, "¥", "знак иены", "знак йены", "yen sign");
        add(Kind.CURRENCY, "₽", "знак рубля", "ruble sign", "rouble sign");
        add(Kind.WORD, "©", "знак авторского права", "знак копирайта", "copyright sign", "copyright symbol");
        add(Kind.CLOSE, "®", "знак зарегистрированной торговой марки", "registered trademark sign", "registered sign");
        add(Kind.CLOSE, "™", "знак торговой марки", "trademark sign", "trademark symbol");
        add(Kind.BREAK, "\t", "вставить табуляцию", "символ табуляции", "insert tab", "tab key");
        add(Kind.BREAK, " ", "вставить пробел", "insert space", "space bar");
        guarded(Kind.BREAK, "\t", "табуляция", "tab");
        guarded(Kind.BREAK, " ", "пробел", "space");
        guarded(Kind.JOIN, "", "без пробела", "no space");
        add(Kind.JOIN, "", "склеить слова", "join words");
        add(Kind.COMPACT, "", "без пробелов включить", "включить слитную запись", "no space on");
        add(Kind.RESUME, "", "без пробелов выключить", "выключить слитную запись", "no space off");
        guarded(Kind.COMPACT, "", "без пробелов");
        guarded(Kind.RESUME, "", "с пробелами");

        variants("сердце","heart",new String[][]{
            {"❤️","красное сердце","red heart"}, {"💙","синее сердце","blue heart"},
            {"💚","зелёное сердце","green heart"}, {"💛","жёлтое сердце","yellow heart"},
            {"💔","разбитое сердце","broken heart"}});
        variants("палец вверх","thumbs up",new String[][]{
            {"👍","палец вверх без оттенка","thumbs up default"},
            {"👍🏻","палец вверх светлая кожа","thumbs up light skin tone"},
            {"👍🏼","палец вверх средне-светлая кожа","thumbs up medium light skin tone"},
            {"👍🏽","палец вверх средний тон кожи","thumbs up medium skin tone"},
            {"👍🏾","палец вверх средне-тёмная кожа","thumbs up medium dark skin tone"},
            {"👍🏿","палец вверх тёмная кожа","thumbs up dark skin tone"}});
        emoji("💚","зеленое сердце","green heart");
        emoji("💛","желтое сердце","yellow heart");
        emoji("👍🏿","палец вверх темная кожа","thumbs up dark skin tone");
        emoji("👍🏾","палец вверх средне-темная кожа","thumbs up medium-dark skin tone");
        emoji("👍🏼","палец вверх средне светлая кожа","thumbs up medium-light skin tone");
        emoji("🙂","улыбка","smile");
        emoji("😉","подмигивание","wink");
        emoji("😂","смех","laugh");
        emoji("😢","грусть","sad face");
        emoji("🎉","праздник","party");
        emoji("🔥","огонь","fire");
        emoji("🚀","ракета","rocket");
        emoji("✅","галочка","check mark");
        emoji("👩‍💻","программистка","woman technologist");
        add(Kind.EMOJI,":-)","текстовый смайл улыбка","text smiley","smile emoticon");
        add(Kind.EMOJI,":-(","текстовый смайл грусть","sad emoticon");
        add(Kind.EMOJI,":-D","текстовый смайл смех","laugh emoticon");
        add(Kind.EMOJI,";-)","текстовый смайл подмигивание","wink emoticon");
    }

    static final class Choice {
        private final int start,end;
        private final String[][] options;
        final String[] labels;

        Choice(int start,int end,String[][] options) {
            this.start=start;
            this.end=end;
            this.options=options;
            labels=new String[options.length];
            for (int i=0;i<options.length;i++)
                labels[i]=(i+1)+"   "+options[i][0]+"   "+options[i][1];
        }
    }

    static final class Result {
        final String text;
        final boolean explicitEnd;
        final Choice choice;
        private final ArrayList<Choice> choices;
        private final int current,delta;

        Result(String text,boolean explicitEnd) {this(text,explicitEnd,null,0,0);}
        private Result(String text,boolean explicitEnd,ArrayList<Choice> choices,int current,int delta) {
            this.text=text;
            this.explicitEnd=explicitEnd;
            this.choices=choices;
            this.current=current;
            this.delta=delta;
            choice=choices!=null && current<choices.size()?choices.get(current):null;
        }

        // Offsets always refer to the first rendering. Never interpret a previous edit as a command.
        Result choose(int index) {
            if (choice==null || index<0 || index>=choice.options.length) return this;
            String symbol=choice.options[index][0];
            String value=text.substring(0,choice.start+delta)+symbol+text.substring(choice.end+delta);
            return new Result(value,explicitEnd,choices,current+1,delta+value.length()-text.length());
        }
    }

    private static final class Match {
        final Node node;
        final int start,quoted;
        int end;
        String output;
        boolean enabled=true;

        Match(Node node,int start,int end,int quoted) {
            this.node=node;
            this.start=start;
            this.end=end;
            this.quoted=quoted;
            output=node.output;
        }

        // A malformed explicit number is never treated as a successful partial match.
        boolean readNumber(String text) {
            if (".,;:?!…".indexOf(text.charAt(end-1))>=0) return true;
            int pos=skipSpaces(text,end);
            int next=tokenEnd(text,pos);
            String word=text.substring(pos,next).toLowerCase(Locale.ROOT);
            boolean marked=word.equals("номер") || word.equals("number");
            if (marked) {
                pos=skipSpaces(text,next);
                next=tokenEnd(text,pos);
                word=text.substring(pos,next).toLowerCase(Locale.ROOT);
            } else if (node.options==null || word.isEmpty() || !Character.isDigit(word.codePointAt(0))
                    && word.charAt(0)!='-' && word.charAt(0)!='+') return true;
            end=next;
            if (!word.isEmpty() && ".,;:?!…".indexOf(word.charAt(word.length()-1))>=0)
                word=word.substring(0,word.length()-1);
            int number;
            switch (word) {
                case "1": case "один": case "одна": case "one": number=1;break;
                case "2": case "два": case "две": case "two": number=2;break;
                case "3": case "три": case "three": number=3;break;
                case "4": case "четыре": case "four": number=4;break;
                case "5": case "пять": case "five": number=5;break;
                case "6": case "шесть": case "six": number=6;break;
                default: return false;
            }
            if (node.options==null) return number==1;
            if (number>node.options.length) return false;
            output=node.options[number-1][0];
            return true;
        }
    }
    static String apply(String text, int mode) {
        return parse(text,mode).text;
    }
    static Result parse(String text, int mode) {
        if (text == null || text.isEmpty() || (mode != PREFIX && mode != FAST && mode != ONLY))
            return new Result(text,false);
        // Find both boundaries before removing a single space. No state survives a line or recording.
        ArrayList<Match> matches=new ArrayList<>();
        Match compactStart=null;
        int compactDepth=0;
        for (int at = 0; at < text.length();) {
            if (separator(text.charAt(at))) {
                if (!horizontal(text.charAt(at))) {compactStart=null;compactDepth=0;}
                at++;
                continue;
            }
            int start = at;
            at = tokenEnd(text, start);
            int pos = start;
            String first = text.substring(start, at).toLowerCase(Locale.ROOT);
            boolean literal = first.equals("дословно") || first.equals("literal");
            if (literal) {
                pos = skipSpaces(text, at);
                first = text.substring(pos, tokenEnd(text, pos)).toLowerCase(Locale.ROOT);
            }
            int quoted = pos;
            boolean prefixed=first.equals("команда") || first.equals("command");
            if (prefixed)
                pos = skipSpaces(text, tokenEnd(text, pos));
            else if (mode == PREFIX)
                continue;

            // Only whole whitespace-delimited tokens qualify. This also protects
            // URLs, mailboxes, quoted command names, hyphenated words and paths.
            Node node = ROOT, best = null;
            int end = pos;
            while (pos < text.length() && !separator(text.charAt(pos))) {
                int next = tokenEnd(text, pos);
                int wordEnd = next;
                if (".,;:?!…".indexOf(text.charAt(next - 1)) >= 0) wordEnd--;
                node = node.next.get(text.substring(pos, wordEnd).toLowerCase(Locale.ROOT));
                if (node == null) break;
                if (node.kind != null) {
                    best = node;
                    end = node.kind == Kind.CLOSE && mode != ONLY ? wordEnd : next;
                }
                if (wordEnd != next || node.next.isEmpty()) break;
                pos = skipSpaces(text, next);
            }
            if (best == null || best.guarded && !prefixed && mode==FAST && !literal) {
                if (mode == ONLY) return new Result("",false);
                continue;
            }
            Match match=new Match(best,start,end,literal?quoted:-1);
            if (!literal && best.kind==Kind.EMOJI
                    && (!match.readNumber(text) || mode==ONLY && match.output==null)) {
                if (mode==ONLY) return new Result("",false);
                at=match.end;
                continue;
            }
            if (!literal && best.kind==Kind.COMPACT) {
                match.enabled=false;
                compactStart=++compactDepth==1 ? match : null;
            } else if (!literal && best.kind==Kind.RESUME) {
                match.enabled=compactStart!=null && skipSpaces(text,compactStart.end)<start;
                if (match.enabled) compactStart.enabled=true;
                if (compactDepth>0) compactDepth--;
                compactStart=null;
            } else if (!literal && best.kind==Kind.BREAK && best.output.startsWith("\n")) {
                compactStart=null;
                compactDepth=0;
            } else if (!literal && best.kind==Kind.JOIN && best.output.isEmpty()) {
                int left=start,right=skipSpaces(text,end);
                while (left>0 && horizontal(text.charAt(left-1))) left--;
                match.enabled=left>0 && right<text.length() && !separator(text.charAt(left-1))
                    && !separator(text.charAt(right));
            }
            matches.add(match);
            at=match.end;
        }
        if (matches.isEmpty()) return new Result(text,false);
        StringBuilder out = new StringBuilder(text.length());
        ArrayList<Integer> quotedSigns = new ArrayList<>();
        ArrayList<Choice> choices = new ArrayList<>();
        StringBuilder chineseSigns = new StringBuilder();
        int copied = 0, ru = 0, en = 0, zh = 0, keep = 0;
        boolean compact=false;
        for (Match match:matches) {
            if (!match.enabled) {
                if (mode==ONLY) return new Result("",false);
                continue;
            }
            Node best=match.node;
            int start=match.start,end=match.end;
            if (compact) {
                for (int i=copied;i<start;i++) if (!horizontal(text.charAt(i))) out.append(text.charAt(i));
            } else out.append(text,copied,start);
            if (match.quoted>=0) {
                out.append(text,match.quoted,end);
            } else if (best.kind==Kind.COMPACT || best.kind==Kind.RESUME) {
                compact=best.kind==Kind.COMPACT;
            } else if (match.output==null) {
                int begin=out.length();
                out.append(text,start,end);
                choices.add(new Choice(begin,out.length(),best.options));
            } else {
                if (best.kind==Kind.JOIN || best.kind==Kind.BREAK ||
                        best.kind==Kind.CLOSE || best.kind==Kind.PUNCTUATION)
                    trimSeparator(out,keep);
                String symbol = match.output;
                if (!symbol.isEmpty() && "«»“”".contains(symbol)) {
                    // Track only generated marks, never replace punctuation already in the phrase.
                    boolean open=best.kind==Kind.OPEN;
                    int depth=ru+en+zh-(open?0:1);
                    chineseSigns.append(depth>0 && depth%2==1 ? (open?'『':'』') : (open?'「':'」'));
                    quotedSigns.add(out.length());
                }
                if (symbol.equals("«") && ru++ % 2 == 1) symbol = "„";
                else if (symbol.equals("»") && ru > 0 && --ru % 2 == 1) symbol = "“";
                else if (symbol.equals("“") && en++ % 2 == 1) symbol = "‘";
                else if (symbol.equals("”") && en > 0 && --en % 2 == 1) symbol = "’";
                else if (symbol.equals("「") && zh++ % 2 == 1) symbol = "『";
                else if (symbol.equals("」") && zh > 0 && --zh % 2 == 1) symbol = "』";
                // ASR can place an extra stop just before a punctuation command.
                // Never remove the preceding explicit command, e.g. "?!", or an abbreviation.
                if (best.kind == Kind.PUNCTUATION && skipSpaces(text,copied) < start && out.length() > 0) {
                    int last = out.length()-1;
                    char mark = out.charAt(last);
                    if (last > 0 && ".,:;!?…".indexOf(mark) >= 0
                            && Character.isLetterOrDigit(out.codePointBefore(last))
                            && !addressTail(out,last) && (mark != '.' || !abbreviation(out,last)))
                        out.setLength(last);
                }
                if (best.kind != Kind.PUNCTUATION || out.length() == 0
                        || out.charAt(out.length() - 1) != symbol.charAt(0))
                    out.append(symbol);
                int next=skipSpaces(text,end);
                if (best.kind==Kind.BREAK) keep=out.length();
                if (best.kind == Kind.OPEN || best.kind == Kind.JOIN || best.kind == Kind.BREAK ||
                        best.kind==Kind.CURRENCY && next<text.length() && Character.isDigit(text.codePointAt(next)))
                    end = next;
            }
            copied = end;
        }
        if (copied==0) return new Result(text,false);
        out.append(text,copied,text.length());
        if (!quotedSigns.isEmpty() && mainlyHan(out))
            for (int i=0;i<quotedSigns.size();i++) out.setCharAt(quotedSigns.get(i),chineseSigns.charAt(i));
        return new Result(out.toString(),copied==text.length(),choices,0,0);
    }

    private static boolean mainlyHan(StringBuilder text) {
        int han=0,others=0;
        for (int i=0;i<text.length();) {
            int cp=text.codePointAt(i);
            i+=Character.charCount(cp);
            if (cp>=0x3040 && cp<=0x30ff || cp>=0xac00 && cp<=0xd7af) return false;
            if (Character.isIdeographic(cp)) han++;
            else if (Character.isLetter(cp)) others++;
        }
        return han>others;
    }

    private static boolean abbreviation(StringBuilder text, int end) {
        int start = end;
        while (start > 0 && end - start <= 5 && Character.isLetter(text.charAt(start - 1))) start--;
        String word = text.substring(start,end);
        return word.equals("г") || word.equals("ул") || word.equals("им") || word.equals("Dr")
            || word.length() <= 5 && word.equals(word.toUpperCase(Locale.ROOT));
    }

    // A final '?' or '!' may be part of a URL, even just before a spoken punctuation command.
    private static boolean addressTail(StringBuilder text,int end) {
        for (int i=end-1;i>=0 && !separator(text.charAt(i));i--) {
            char c=text.charAt(i);
            if (c=='@' || c=='/' && i>0 && text.charAt(i-1)=='/') return true;
        }
        return false;
    }

    // Whitelist local editor actions. They are never evaluated as general instructions.
    static String action(String text, boolean navigation, boolean edit) {
        String s = text.trim().toLowerCase(Locale.ROOT).replaceAll("[\\p{Zs}\\t]+"," ");
        if (s.endsWith(".") || s.endsWith("!") || s.endsWith("?")) s = s.substring(0,s.length()-1);
        if (s.startsWith("команда ") || s.startsWith("command ")) s = s.substring(8);
        switch (s) {
            case "в начало": case "go to start": return navigation ? "start" : "";
            case "в конец": case "go to end": return navigation ? "end" : "";
            case "выделение прописными": case "uppercase selection": return edit ? "upper" : "";
            case "выделение строчными": case "lowercase selection": return edit ? "lower" : "";
            default: return "";
        }
    }

    /** A draft only. Reject multiple instructions, controls, URL punctuation and ambiguous spellings. */
    static String term(String text) {
        if (text==null || text.length()>320) return "";
        String s=text.trim().replaceAll("[\\p{Zs}\\t]+"," ");
        if (s.endsWith(".") || s.endsWith("!") || s.endsWith("?")) s=s.substring(0,s.length()-1);
        if (s.regionMatches(true,0,"команда ",0,8) || s.regionMatches(true,0,"command ",0,8))
            s=s.substring(8);
        for (String trigger:new String[]{"добавить в словарь ","add to dictionary ","по буквам ","spell "}) {
            if (!s.regionMatches(true,0,trigger,0,trigger.length())) continue;
            String value=s.substring(trigger.length()).trim();
            if (trigger.equals("по буквам ") || trigger.equals("spell ")) {
                StringBuilder name=new StringBuilder();
                for (String word:value.split(" ")) {
                    if (word.codePointCount(0,word.length())!=1 || !Character.isLetterOrDigit(word.codePointAt(0)))
                        return "";
                    name.appendCodePoint(word.codePointAt(0));
                }
                value=name.toString();
            }
            return value.length()<=96 && value.matches("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M} ’'-]*") ? value : "";
        }
        return "";
    }

    private static int tokenEnd(String text, int pos) {
        while (pos < text.length() && !separator(text.charAt(pos))) pos++;
        return pos;
    }

    private static int skipSpaces(String text, int pos) {
        while (pos < text.length() && horizontal(text.charAt(pos))) pos++;
        return pos;
    }

    private static void trimSeparator(StringBuilder out,int keep) {
        int pos = out.length();
        while (pos > keep && horizontal(out.charAt(pos - 1))) pos--;
        // Keep indentation at the beginning of a line.
        if (pos > 0 && !separator(out.charAt(pos - 1))) out.setLength(pos);
    }

    private static boolean horizontal(char c) {
        return c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR;
    }

    private static boolean separator(char c) {
        return horizontal(c) || (c >= '\n' && c <= '\r') || c == 0x85 || c == 0x2028 || c == 0x2029;
    }
}
