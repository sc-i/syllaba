package ru.stormcage.syllaba;

import java.util.ArrayList;

/** A preview of one explicit edit within one local review, never a saved rule. */
final class ReviewBatch {
    private final String text,original;
    private final int anchor,cursor;
    private final int[] offsets;
    private final String[] choices;

    private ReviewBatch(String text,String original,int anchor,int cursor,int[] offsets,String[] choices) {
        this.text=text;
        this.original=original;
        this.anchor=anchor;
        this.cursor=cursor;
        this.offsets=offsets;
        this.choices=choices;
    }

    private static void offer(ArrayList<String> values,String source,String replacement,int total,int length) {
        if(replacement==null || replacement.isEmpty() || replacement.length()>44 || replacement.equals(source)
            || ReviewChoice.selection(replacement,0,replacement.length())==null
            || !replacement.trim().equals(replacement) || values.contains(replacement)) return;
        // An oversized change must not evict the entire undo history.
        int after=length+total*(replacement.length()-source.length());
        if(!ReviewEdits.fits(length,after)) return;
        values.add(replacement);
    }

    // An individually selectable word can still form part of an address,
    // a file name or a handle. Keep navigation but suppress this bulk edit.
    private static boolean attached(String s,int start,int end) {
        if(start>0) {
            char c=s.charAt(start-1);
            if("@#/\\=".indexOf(c)>=0 || c=='.' && start>1 && Character.isLetterOrDigit(s.codePointBefore(start-1)))
                return true;
        }
        if(end<s.length()) {
            char c=s.charAt(end);
            if("@#/\\=".indexOf(c)>=0 || c=='.' && end+1<s.length() && Character.isLetterOrDigit(s.codePointAt(end+1)))
                return true;
        }
        return false;
    }

    static ReviewBatch preview(String draft,int anchor,int cursor,ReviewMatch hit,String[] alternatives) {
        int start=Math.min(anchor,cursor),end=Math.max(anchor,cursor);
        if(hit==null || start<0 || end>draft.length() || end<=start || end-start>44) return null;
        String original=draft.substring(start,end);
        int[] offsets=new int[hit.total];
        int n=0,previousEnd=0;
        boolean selected=false;
        for(int p=draft.indexOf(original);p>=0;p=draft.indexOf(original,p+1)) {
            if(!ReviewMatch.whole(draft,p,p+original.length())) continue;
            if(p<previousEnd || n==offsets.length || attached(draft,p,p+original.length())) return null;
            offsets[n++]=p;
            previousEnd=p+original.length();
            selected|=p==start;
        }
        if(!selected || n!=offsets.length || n<2) return null;
        ArrayList<String> values=new ArrayList<>();
        for(String word:alternatives) offer(values,original,word,n,draft.length());
        for(ReviewChoice change:ReviewChoice.transforms(draft,start,end))
            offer(values,original,change.text,n,draft.length());
        return values.isEmpty()?null:new ReviewBatch(draft,original,anchor,cursor,offsets,values.toArray(new String[0]));
    }

    String title() { return "Заменить «"+original+"» · "+offsets.length+" совп."; }

    String[] labels() {
        String[] result=new String[choices.length+1];
        result[0]="Без изменений";
        for(int i=0;i<choices.length;i++) result[i+1]="На «"+choices[i]+"»";
        return result;
    }

    ReviewEdits.State apply(int row) {
        if(row<1 || row>choices.length) return null;
        String replacement=choices[row-1];
        StringBuilder out=new StringBuilder(text.length());
        int from=0,selected=0;
        for(int p:offsets) {
            out.append(text,from,p);
            if(p==Math.min(anchor,cursor)) selected=out.length();
            out.append(replacement);
            from=p+original.length();
        }
        out.append(text,from,text.length());
        int limit=selected+replacement.length();
        return new ReviewEdits.State(out.toString(),anchor<cursor?selected:limit,anchor<cursor?limit:selected,true);
    }
}
