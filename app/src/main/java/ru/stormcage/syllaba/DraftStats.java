package ru.stormcage.syllaba;

import java.text.BreakIterator;
import java.util.Locale;
import java.util.function.ToIntFunction;

/** Summaries are computed on demand and never include the draft or its words. */
final class DraftStats {
    private DraftStats() {}

    static String describe(String text,int anchor,int cursor,ToIntFunction<String> graphemes) {
        StringBuilder out=new StringBuilder("Черновик\n");
        append(out,text,graphemes);
        int start=Math.min(anchor,cursor),end=Math.max(anchor,cursor);
        if(start>=0 && start<end && end<=text.length() && end-start<text.length()) {
            out.append("\n\nВыделение\n");
            append(out,text.substring(start,end),graphemes);
        }
        return out.toString();
    }

    private static void append(StringBuilder out,String text,ToIntFunction<String> graphemes) {
        BreakIterator it=BreakIterator.getWordInstance(Locale.ROOT);
        it.setText(text);
        int words=0;
        for(int p=it.first(),end=it.next();end!=BreakIterator.DONE;p=end,end=it.next()) {
            for(int i=p;i<end;) {
                int cp=text.codePointAt(i);
                if(Character.isLetterOrDigit(cp)) { ++words; break; }
                i+=Character.charCount(cp);
            }
        }
        int count=graphemes.applyAsInt(text);
        out.append("Слов ").append(words).append(" · Знаков ").append(count);
        if(count!=text.length()) out.append("\nЕдиниц UTF-16 ").append(text.length());
    }

    static String duration(long millis) {
        if(millis<=0) return "";
        long seconds=millis/1000;
        return seconds==0 ? "Менее секунды" :
            String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
    }
}
