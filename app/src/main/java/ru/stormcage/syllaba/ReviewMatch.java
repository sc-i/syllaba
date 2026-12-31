package ru.stormcage.syllaba;

/** Locate identical words or phrases inside one draft. Retain offsets only. */
final class ReviewMatch {
    final int anchor,cursor,number,total;

    private ReviewMatch(int anchor,int cursor,int number,int total) {
        this.anchor=anchor;
        this.cursor=cursor;
        this.number=number;
        this.total=total;
    }

    private static boolean mark(int cp) {
        int type=Character.getType(cp);
        return type==Character.NON_SPACING_MARK || type==Character.COMBINING_SPACING_MARK
            || type==Character.ENCLOSING_MARK;
    }

    private static boolean word(int cp) {
        return Character.isLetterOrDigit(cp) || mark(cp) || Character.getType(cp)==Character.CONNECTOR_PUNCTUATION
            || Character.getType(cp)==Character.FORMAT;
    }

    private static boolean join(int cp) {
        return cp=='-' || cp=='\'' || cp=='’' || cp=='\u2010' || cp=='\u2011';
    }

    static boolean whole(String text,int start,int end) {
        if(start>0) {
            int cp=text.codePointBefore(start);
            if(word(cp) || join(cp) && start>1 && word(text.codePointBefore(start-1))) return false;
        }
        if(end<text.length()) {
            int cp=text.codePointAt(end);
            if(word(cp) || join(cp) && end+1<text.length() && word(text.codePointAt(end+1))) return false;
        }
        return true;
    }

    static ReviewMatch adjacent(String text,int anchor,int cursor,boolean back) {
        int a=Math.min(anchor,cursor),b=Math.max(anchor,cursor);
        if(text.length()>32768 || a<0 || b>text.length() || b-a>128) return null;
        String target=ReviewChoice.selection(text,a,b);
        if(target==null || !Character.isLetterOrDigit(target.codePointAt(0)) || !whole(text,a,b)) return null;
        int last=target.codePointBefore(target.length());
        if(!Character.isLetterOrDigit(last) && !mark(last)) return null;
        int first=-1,previous=-1,next=-1,finalStart=-1,total=0,current=0;
        // Advance by one, allowing overlapping phrases such as "да да да".
        for(int p=text.indexOf(target);p>=0;p=text.indexOf(target,p+1)) {
            if(!whole(text,p,p+target.length())) continue;
            if(first<0) first=p;
            finalStart=p;
            total++;
            if(p<a) previous=p;
            else if(p==a) current=total;
            else if(next<0) next=p;
        }
        if(total<2 || current==0) return null;
        int from=back ? (previous<0?finalStart:previous) : (next<0?first:next);
        int number=back ? (current==1?total:current-1) : (current==total?1:current+1);
        int to=from+target.length();
        return new ReviewMatch(anchor<cursor?from:to,anchor<cursor?to:from,number,total);
    }
}
