package ru.stormcage.syllaba;

/** A single logical line of a local draft. Offsets and separators refer to
 * the original text. Soft wraps in the panel never count as line breaks. */
final class ReviewLine {
    static final int SELECT=1, UP=2, DOWN=4, SENTENCE=8;
    final int start,end;
    private final String text;
    private final int anchor,cursor;

    private ReviewLine(String text,int anchor,int cursor,int start,int end) {
        this.text=text;
        this.anchor=anchor;
        this.cursor=cursor;
        this.start=start;
        this.end=end;
    }

    static ReviewLine at(String text,int anchor,int cursor) {
        if(!boundary(text,anchor) || !boundary(text,cursor)) return null;
        int start=lineStart(text,cursor),end=lineEnd(text,cursor);
        if(anchor<start || anchor>end) return null;
        return new ReviewLine(text,anchor,cursor,start,end);
    }

    private static boolean boundary(String text,int p) {
        if(p<0 || p>text.length()) return false;
        if(p==0 || p==text.length()) return true;
        char a=text.charAt(p-1),b=text.charAt(p);
        return !(a=='\r' && b=='\n' || Character.isSurrogatePair(a,b));
    }

    private static boolean separator(char c) {
        return c=='\n' || c=='\r' || c=='\u0085' || c=='\u2028' || c=='\u2029';
    }

    static int lineStart(String text,int pos) {
        while(pos>0 && !separator(text.charAt(pos-1))) --pos;
        return pos;
    }

    static int lineEnd(String text,int pos) {
        while(pos<text.length() && !separator(text.charAt(pos))) ++pos;
        return pos;
    }

    private int before() {
        return start>=2 && text.charAt(start-2)=='\r' && text.charAt(start-1)=='\n'
            ? start-2 : start-1;
    }

    private int after() {
        return end+1<text.length() && text.charAt(end)=='\r' && text.charAt(end+1)=='\n'
            ? end+2 : end+1;
    }

    ReviewSentence sentence() {
        return ReviewSentence.at(text,this,anchor,cursor);
    }

    int actions() {
        int flags=start<end ? SELECT : 0;
        // The last terminator stays a terminator. All moves must fit undo.
        if(start==text.length() || !ReviewEdits.fits(text,text)) return flags;
        if(start>0 && safeSwap(lineStart(text,before()),before(),start,end)) flags|=UP;
        if(after()<text.length() && safeSwap(start,end,after(),lineEnd(text,after()))) flags|=DOWN;
        return flags;
    }

    // Empty lines cannot turn an ordinary LF into half of a CRLF, nor turn
    // the final line into a terminator. Every offered move is reversible.
    private boolean safeSwap(int a,int b,int c,int d) {
        if(a==b && (d==text.length() || text.charAt(c-1)=='\r' && text.charAt(d)=='\n')) return false;
        return c!=d || a==0 || text.charAt(a-1)!='\r' || text.charAt(b)!='\n';
    }

    ReviewEdits.State moved(boolean down) {
        if((actions() & (down?DOWN:UP))==0) return null;
        int a=down?start:lineStart(text,before());
        int b=down?end:before();
        int c=down?after():start;
        int d=down?lineEnd(text,c):end;
        int left=d-c, right=b-a;
        String next=text.substring(0,a)+text.substring(c,d)+text.substring(b,c)
            +text.substring(a,b)+text.substring(d);
        // An empty line between CR and LF must not merge two breaks into one.
        if(!boundary(next,a) || !boundary(next,a+left) || !boundary(next,d-right)
                || !boundary(next,d)) return null;
        int shift=down ? d-right-start : a-start;
        return new ReviewEdits.State(next,anchor+shift,cursor+shift,true);
    }
}
