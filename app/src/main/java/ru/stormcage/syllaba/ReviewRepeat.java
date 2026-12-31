package ru.stormcage.syllaba;

/** Explicit duplicate review. Only select the spaces and the second copy.
 * A short rolling window keeps no transcript or word history after the scan. */
final class ReviewRepeat {
    private static final int MAX_WORDS=5;
    final int start,end,number,total,words;

    private ReviewRepeat(int start,int end,int number,int total,int words) {
        this.words=words;
        this.start=start;
        this.end=end;
        this.number=number;
        this.total=total;
    }

    private static boolean part(int cp) {
        int type=Character.getType(cp);
        return Character.isLetter(cp) || type==Character.NON_SPACING_MARK
            || type==Character.COMBINING_SPACING_MARK;
    }

    private static boolean same(String s,int a,int b,int n) {
        if(s.regionMatches(a,s,b,n)) return true;
        int first=s.codePointAt(a), second=s.codePointAt(b);
        int size=Character.charCount(first);
        return Character.isUpperCase(first) && Character.toLowerCase(first)==second
            && size==Character.charCount(second) && s.regionMatches(a+size,s,b+size,n-size);
    }

    static boolean available(String text) {
        return find(text,0,0,false,true)!=null;
    }

    static ReviewRepeat adjacent(String text,int anchor,int cursor,boolean back) {
        return find(text,anchor,cursor,back,false);
    }

    private static ReviewRepeat find(String text,int anchor,int cursor,boolean back,boolean firstOnly) {
        int lo=Math.min(anchor,cursor),hi=Math.max(anchor,cursor);
        if(lo<0 || hi>text.length() || !ReviewEdits.fits(text,text)) return null;
        int window=MAX_WORDS*2;
        int[] starts=new int[window],ends=new int[window];
        int seen=0,total=0,lastEnd=0;
        int chosen=-1,from=0,to=0,length=0,wrapFrom=0,wrapTo=0,wrapLength=0;
        for(int p=0;p<text.length();) {
            int cp=text.codePointAt(p);
            if(!Character.isLetter(cp)) {
                if(cp!=' ') seen=0;
                p+=Character.charCount(cp);
                continue;
            }
            int begin=p;
            do { p+=Character.charCount(text.codePointAt(p)); }
            while(p<text.length() && part(text.codePointAt(p)));
            if(p-begin>128 || !ReviewMatch.whole(text,begin,p)) { seen=0; continue; }
            starts[seen%window]=begin;
            ends[seen%window]=p;
            seen++;
            // Prefer a short period. In "да да да да" every additional word
            // gets one suggestion. In "мы тут мы тут мы тут" the two suggested
            // copies are disjoint, so cycling never selects a shifted overlap.
            for(int words=1;words<=MAX_WORDS && words*2<=seen;words++) {
                int second=starts[(seen-words)%window];
                int space=ends[(seen-words-1)%window];
                int first=starts[(seen-words*2)%window];
                int size=p-second;
                if(space<lastEnd || size>128) break;
                if(space>=second || space-first!=size || !same(text,first,second,size)) continue;
                if(firstOnly) return new ReviewRepeat(space,p,1,1,words);
                lastEnd=p;
                ++total;
                if(back || total==1) { wrapFrom=space; wrapTo=p; wrapLength=words; }
                if(back ? p<=lo : chosen<0 && space>=hi) {
                    chosen=total; from=space; to=p; length=words;
                }
                break;
            }
        }
        if(total==0) return null;
        return chosen<0 ? new ReviewRepeat(wrapFrom,wrapTo,back?total:1,total,wrapLength)
            : new ReviewRepeat(from,to,chosen,total,length);
    }
}
