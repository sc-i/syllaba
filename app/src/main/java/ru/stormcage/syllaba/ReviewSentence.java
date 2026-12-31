package ru.stormcage.syllaba;

/** Select one sentence without consuming the spaces or line endings around it.
 * This only changes a local selection. It never rewrites the transcript. */
final class ReviewSentence {
    final int start,end;
    final boolean multiple;

    private ReviewSentence(int start,int end,boolean multiple) {
        this.start=start;
        this.end=end;
        this.multiple=multiple;
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static int skip(String s,int pos,int end) {
        while(pos<end && space(s.charAt(pos))) ++pos;
        return pos;
    }

    private static boolean stop(char c) {
        return ".!?…！？。؟".indexOf(c)>=0;
    }

    private static boolean abbreviation(String s,int start,int dot,int next) {
        int p=dot;
        while(p>start && Character.isLetter(s.charAt(p-1))) --p;
        if(p==dot || dot-p>5) return false;
        if(dot-p==1 && Character.isUpperCase(s.charAt(p)) && Character.isUpperCase(s.charAt(next)))
            return true;
        String token=s.substring(p,dot);
        return token.equals("г") || token.equals("ул") || token.equals("им") || token.equals("стр")
            || token.equals("Mr") || token.equals("Mrs") || token.equals("Dr") || token.equals("Prof");
    }

    private static int limit(String s,int start,int end) {
        for(int p=start;p<end;) {
            char c=s.charAt(p++);
            if(!stop(c)) continue;
            int dot=p-1;
            while(p<end && (stop(s.charAt(p)) || "»”’'\"）)]}".indexOf(s.charAt(p))>=0)) ++p;
            if(p==end) return p;
            // Keep domains, numeric components and file names intact.
            if(!space(s.charAt(p)) && "。！？".indexOf(c)<0) continue;
            int next=skip(s,p,end);
            if(c=='.' && p==dot+1 && next<end && abbreviation(s,start,dot,next)) continue;
            return p;
        }
        return end;
    }

    static ReviewSentence at(String text,ReviewLine line,int anchor,int cursor) {
        if(line==null) return null;
        int first=skip(text,line.start,line.end),last=line.end;
        while(last>first && space(text.charAt(last-1))) --last;
        if(first==last) return null;
        int a=Math.min(anchor,cursor),b=Math.max(anchor,cursor);
        if(a<line.start || b>line.end) return null;
        for(int start=first;start<last;) {
            int end=limit(text,start,last);
            // At a boundary immediately following punctuation keep the preceding
            // sentence. Inside a gap, move to the one on the right.
            if(a<end || a==end && a==b || end==last) {
                if(a!=b && (a<start || b>end)) return null;
                boolean multiple=start!=first || end!=last;
                if(multiple && a==start && b==end) {
                    int next=end==last ? first : skip(text,end,last);
                    return new ReviewSentence(next,limit(text,next,last),true);
                }
                return new ReviewSentence(start,end,multiple);
            }
            start=skip(text,end,last);
        }
        return null;
    }
}
