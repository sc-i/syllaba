package ru.stormcage.syllaba;

import android.icu.text.BreakIterator;
import android.text.TextUtils;
import android.view.inputmethod.InputConnection;
import java.util.function.BooleanSupplier;

/** Verify selection and preview ownership without retaining a field or its contents. */
final class SelectionGuard {
    private SelectionGuard() {}

    static final class Snapshot {
        final String selection,before,after;
        Snapshot(String selection,String before,String after) {
            this.selection=selection;
            this.before=before;
            this.after=after;
        }
    }

    private static String freeze(CharSequence value) {
        return value==null?null:value.toString();
    }

    // Calls can pump editor callbacks. Publish the snapshot only to its original session.
    static Snapshot read(InputConnection target,BooleanSupplier current) {
        if(target==null) return null;
        try {
            if(!current.getAsBoolean()) return null;
            String selected=freeze(target.getSelectedText(0));
            if(!current.getAsBoolean()) return null;
            String after=freeze(target.getTextAfterCursor(DraftCheck.CONTEXT,0));
            if(!current.getAsBoolean()) return null;
            String before=freeze(target.getTextBeforeCursor(DraftCheck.CONTEXT,0));
            return current.getAsBoolean()?new Snapshot(selected,before,after):null;
        } catch(RuntimeException unavailable) {
            return null;
        }
    }

    static boolean matches(InputConnection target,CharSequence selection,String before,String after,
                           BooleanSupplier current) {
        if(target==null || TextUtils.isEmpty(selection)) return false;
        try {
            if(!current.getAsBoolean() || !TextUtils.equals(selection,target.getSelectedText(0))) return false;
            if(before!=null && (!current.getAsBoolean() ||
                    !TextUtils.equals(before,target.getTextBeforeCursor(DraftCheck.CONTEXT,0)))) return false;
            if(after!=null && (!current.getAsBoolean() ||
                    !TextUtils.equals(after,target.getTextAfterCursor(DraftCheck.CONTEXT,0)))) return false;
            // A WebView can return the previous selection while the editor is changing.
            return current.getAsBoolean() && TextUtils.equals(selection,target.getSelectedText(0))
                && current.getAsBoolean();
        } catch(RuntimeException unavailable) {
            return false;
        }
    }

    /** Before changing a live draft the cursor must still separate the same two sides. */
    static DraftCheck.Result insertionPoint(InputConnection target,String preview,String before,
                                            String after,BooleanSupplier current) {
        DraftCheck.Result changed=DraftCheck.Result.CHANGED;
        if(target==null) return changed;
        try {
            if(!current.getAsBoolean() || !TextUtils.isEmpty(target.getSelectedText(0))) return changed;
            if(!current.getAsBoolean() || (after!=null && !TextUtils.equals(after,
                    target.getTextAfterCursor(DraftCheck.CONTEXT,0)))) return changed;
            if(before!=null || !preview.isEmpty()) {
                if(!current.getAsBoolean()) return changed;
                CharSequence actual=target.getTextBeforeCursor(DraftCheck.readLength(before,preview),0);
                DraftCheck.Result result=DraftCheck.compare(before,preview,actual);
                if(result!=DraftCheck.Result.MATCH) return result;
            }
            if(!current.getAsBoolean() || !TextUtils.isEmpty(target.getSelectedText(0))) return changed;
            return current.getAsBoolean()?DraftCheck.Result.MATCH:changed;
        } catch(RuntimeException unavailable) {
            return changed;
        }
    }

    /** A cancellation may remove only the live preview, never a new selection. */
    static void withdraw(InputConnection target,String preview,String before,String after,
                         BooleanSupplier current) {
        if(target==null || TextUtils.isEmpty(preview)) return;
        try {
            if(insertionPoint(target,preview,before,after,current)==DraftCheck.Result.MATCH)
                target.setComposingText("",1);
        } catch(RuntimeException unavailable) {
            // A disconnected or unsupported editor cannot confirm a withdrawal.
        } finally {
            try {
                if(current.getAsBoolean()) target.finishComposingText();
            } catch(RuntimeException disconnected) {
                // Never retry on a replacement connection.
            }
        }
    }

    static String label(CharSequence selected,boolean privateSession) {
        if(TextUtils.isEmpty(selected)) return "";
        String generic="Замена выделенного текста";
        if(privateSession) return generic;
        String text=selected.toString();
        int n=Math.min(42,text.length());
        if(n<text.length()) {
            BreakIterator chars=BreakIterator.getCharacterInstance();
            chars.setText(text);
            if(!chars.isBoundary(n)) n=chars.preceding(n);
            while(n>0 && (text.codePointBefore(n)==0x200d || text.codePointAt(n)==0x200d))
                n=chars.preceding(n);
        }
        if(n<=0) return generic;
        String sample=text.substring(0,n).replace('\r',' ').replace('\n',' ').replace('\t',' ')
                .replace('\u2028',' ').replace('\u2029',' ');
        return sample.trim().isEmpty() ? generic : "Вместо «"+sample+(n<text.length()?"…":"")+"»";
    }
}
