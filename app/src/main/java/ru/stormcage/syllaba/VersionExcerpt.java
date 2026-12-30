package ru.stormcage.syllaba;

import android.icu.text.BreakIterator;
import java.util.List;

/** Briefly expose the first difference from the most similar prefix.
 * The caller always applies the full original version, never this label. */
final class VersionExcerpt {
    private VersionExcerpt() {}

    static String preview(List<String> versions,int index,int limit) {
        if(limit<4) throw new IllegalArgumentException("excerpt too short");
        String text=versions.get(index);
        int pivot=0;
        for(int i=0;i<versions.size();i++) {
            if(i==index) continue;
            String other=versions.get(i);
            if(text.equals(other)) continue;
            int n=Math.min(text.length(),other.length());
            if(n<=pivot) continue;
            int common=0;
            while(common<n && text.charAt(common)==other.charAt(common)) common++;
            pivot=Math.max(pivot,common);
        }
        BreakIterator chars=BreakIterator.getCharacterInstance();
        chars.setText(text);
        if(!chars.isBoundary(pivot)) pivot=chars.preceding(pivot);
        int left=pivot, right=pivot, count=0;
        // Prefer a little leading context and the changed text. Near the end,
        // spend the unused room on context to the left.
        while(left>0 && count<limit/3) {
            left=chars.preceding(left);
            count++;
        }
        while(right<text.length() && count<limit) {
            right=chars.following(right);
            count++;
        }
        while(left>0 && count<limit) {
            left=chars.preceding(left);
            count++;
        }
        String part=text.substring(left,right).replace("\r\n","\n")
            .replace('\r','↵').replace('\n','↵').replace('\u2028','↵').replace('\u2029','↵');
        return (left>0?"…":"")+part+(right<text.length()?"…":"");
    }
}
