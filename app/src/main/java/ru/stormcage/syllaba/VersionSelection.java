package ru.stormcage.syllaba;

/** Snapshot for the built-in editor. Align only the newly dictated span,
 * never a matching word in the pre-existing note. */
final class VersionSelection {
    final int anchor,caret,start,end;
    private final String displayed;
    private final long revision;

    VersionSelection(String displayed,int anchor,int caret,long revision) {
        this.displayed=displayed;
        this.revision=revision;
        this.anchor=anchor;
        this.caret=caret;
        start=Math.min(anchor,caret);
        end=Math.max(anchor,caret);
    }

    boolean current(CharSequence text,int fixed,int moving,long epoch) {
        return revision==epoch && anchor==fixed && caret==moving && displayed.contentEquals(text);
    }

    String alternative(String prior,int from,int to,String placed) {
        if(from<0 || to<from || to>prior.length() || start<from || start==end) return null;
        int right=displayed.length()-(prior.length()-to);
        if(right<end || right-from>4096 || !displayed.regionMatches(0,prior,0,from)
                || !displayed.regionMatches(right,prior,to,prior.length()-to)) return null;
        return PassDiff.alternative(displayed.substring(from,right),placed,start-from,end-from);
    }
}
