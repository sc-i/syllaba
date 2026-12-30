package ru.stormcage.syllaba;

/** Freeze the prefix through the last manual correction. Only a verifiable tail may change. */
final class GuardedText {
    static String cancel(String prior,int start,int end,String snapshot,String edited){
        if(snapshot.equals(prior))return edited;
        if(edited.equals(snapshot))return prior;
        // Project a manual change outside the dictated range back onto the original text.
        int a=0;
        while(a<snapshot.length() && a<edited.length() && snapshot.charAt(a)==edited.charAt(a))a++;
        int b=snapshot.length(),d=edited.length();
        while(b>a && d>a && snapshot.charAt(b-1)==edited.charAt(d-1)){b--;d--;}
        int right=snapshot.length()-prior.length()+end;
        int leftEdge=Math.min(a,start),rightEdge=Math.max(end,prior.length()-(snapshot.length()-b));
        if(b<=start)return prior.substring(0,a)+edited.substring(a,d)+prior.substring(b);
        if(a>=right)return prior.substring(0,end+a-right)+edited.substring(a,d)+prior.substring(rightEdge);
        if(a>=start && b<=right)return prior;
        return edited.substring(0,leftEdge)+prior.substring(start,end)+edited.substring(Math.max(leftEdge,edited.length()-prior.length()+rightEdge));
    }
    static String merge(String snapshot,String edited,String next) {
        if(snapshot.equals(edited))return next;
        if(next.startsWith(snapshot) && !snapshot.isEmpty())return edited+next.substring(snapshot.length());
        int k=0;
        while(k<snapshot.length() && k<edited.length()
            && snapshot.charAt(snapshot.length()-1-k)==edited.charAt(edited.length()-1-k))k++;
        int at=snapshot.length()-k;
        if(at>0 && at<snapshot.length() && Character.isLowSurrogate(snapshot.charAt(at)))at++;
        while(at<snapshot.length()){
            if(at>0 && Character.isLetterOrDigit(snapshot.codePointBefore(at))) {
                at+=Character.charCount(snapshot.codePointAt(at));continue;
            }
            if(!Character.isLetterOrDigit(snapshot.codePointAt(at))){
                at+=Character.charCount(snapshot.codePointAt(at));continue;
            }
            int end=at;
            while(end<snapshot.length() && Character.isLetterOrDigit(snapshot.codePointAt(end)))
                end+=Character.charCount(snapshot.codePointAt(end));
            String cue=snapshot.substring(at,end);
            int i=next.indexOf(cue);
            if(i>=0 && i==next.lastIndexOf(cue) && at==snapshot.indexOf(cue) && at==snapshot.lastIndexOf(cue)
                && (i==0 || !Character.isLetterOrDigit(next.codePointBefore(i)))
                && (i+cue.length()==next.length() || !Character.isLetterOrDigit(next.codePointAt(i+cue.length()))))
                return edited.substring(0,edited.length()-snapshot.length()+at)+next.substring(i);
            at=end;
        }
        // Ambiguous alignment. The complete new pass is still selectable in comparison.
        return edited;
    }
}
