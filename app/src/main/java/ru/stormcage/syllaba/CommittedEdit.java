package ru.stormcage.syllaba;

import android.text.Spanned;
import android.text.TextUtils;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import java.util.function.LongSupplier;

/** One confirmed IME edit. All offsets are UTF-16 code units. */
final class CommittedEdit {
    private static final int LIMIT=8192, CONTEXT=DraftCheck.CONTEXT;
    static final long WINDOW_MS=60_000L;
    private final int start;
    private final LongSupplier clock;
    private final long created;
    private boolean revoked;
    private InputConnection target;
    private String inserted,original,before,after;
    private boolean applied=true;
    private int redoSelection;

    private CommittedEdit(InputConnection target,int start,String inserted,String original,String before,String after,
            LongSupplier clock) {
        this.clock=clock;
        created=clock.getAsLong();
        this.target=target;
        this.start=start;
        this.inserted=inserted;
        this.original=original;
        this.before=before;
        this.after=after;
    }

    static CommittedEdit capture(InputConnection target,String inserted,String original,String before,String after) {
        return capture(target,inserted,original,before,after,android.os.SystemClock::elapsedRealtime);
    }

    static CommittedEdit capture(InputConnection target,String inserted,String original,String before,String after,
            LongSupplier clock) {
        if(target==null || !valid(inserted) || inserted.isEmpty() || !valid(original) || inserted.equals(original)
                || before==null || after==null || before.length()>CONTEXT || after.length()>CONTEXT) return null;
        try {
            ExtractedText text=read(target,inserted.length());
            if(text==null || text.selectionStart!=text.selectionEnd || text.selectionEnd<inserted.length()) return null;
            int start=text.startOffset+text.selectionEnd-inserted.length();
            // A clipped window and a clipped cursor read may agree even when
            // the absolute position proves part of the left anchor is missing.
            if(before.length()!=Math.min(start,CONTEXT)
                    || start>Integer.MAX_VALUE-Math.max(original.length(),inserted.length())-after.length())
                return null;
            CommittedEdit edit=new CommittedEdit(target,start,inserted,original,before,after,clock);
            return edit.matches(target,text,inserted,inserted.length()) ? edit : null;
        } catch(RuntimeException unavailable) { return null; }
    }

    private static boolean valid(String text) {
        if(text==null || text.length()>LIMIT) return false;
        for(int i=0;i<text.length();i++) {
            char unit=text.charAt(i);
            if(Character.isHighSurrogate(unit)) {
                if(++i==text.length() || !Character.isLowSurrogate(text.charAt(i))) return false;
            } else if(Character.isLowSurrogate(unit)) return false;
        }
        return true;
    }

    // A restartInput, panel dismissal or privacy change can arrive reentrantly
    // during an InputConnection query. Do not revive the edit on return.
    void revoke() {
        revoked=true;
        target=null;
        inserted=original=before=after=null;
    }
    private boolean withinWindow() {
        long age=clock.getAsLong()-created;
        return age>=0 && age<WINDOW_MS;
    }
    boolean current() {
        if(!withinWindow()) revoke();
        return !revoked;
    }
    boolean canUndo() { return current() && target!=null && applied; }
    boolean canRedo() { return current() && target!=null && !applied; }
    boolean undo(InputConnection current) { return replace(current,true); }
    boolean redo(InputConnection current) { return replace(current,false); }

    private static ExtractedText read(InputConnection current,int length) {
        ExtractedTextRequest request=new ExtractedTextRequest();
        request.hintMaxChars=length+2*CONTEXT;
        request.flags=InputConnection.GET_TEXT_WITH_STYLES;
        ExtractedText text=current.getExtractedText(request,0);
        if(text==null || text.text==null || text.startOffset<0 || text.selectionStart<0
                || text.selectionEnd<text.selectionStart || text.selectionEnd>text.text.length()
                || text.startOffset>Integer.MAX_VALUE-text.text.length()
                || text.partialStartOffset>0 || text.partialEndOffset>0) return null;
        // A composing span takes precedence over the selection in commitText.
        if(text.text instanceof Spanned) {
            Spanned styled=(Spanned)text.text;
            for(Object span:styled.getSpans(0,styled.length(),Object.class))
                if((styled.getSpanFlags(span)&Spanned.SPAN_COMPOSING)!=0) return null;
        }
        return text;
    }

    // The extracted window may start inside the left context. Check its overlap
    // and independently require the exact contents on both sides of the selection.
    private boolean matchesWindow(ExtractedText text,String value,int offset) {
        if(revoked || text==null || text.startOffset>start) return false;
        int at=start-text.startOffset, end=at+value.length();
        if(text.selectionStart!=at+offset || text.selectionEnd!=end
                || !TextUtils.regionMatches(text.text,at,value,0,value.length())) return false;
        int left=Math.min(at,CONTEXT), right=Math.min(text.text.length()-end,CONTEXT);
        return left<=before.length() && right<=after.length()
                && TextUtils.regionMatches(text.text,at-left,before,before.length()-left,left)
                && TextUtils.regionMatches(text.text,end,after,0,right);
    }

    private boolean matches(InputConnection current,ExtractedText text,String value,int offset) {
        if(!matchesWindow(text,value,offset)) return false;
        if(!TextUtils.equals(before+value.substring(0,offset),current.getTextBeforeCursor(CONTEXT+offset,0))
                || revoked || !TextUtils.equals(after,current.getTextAfterCursor(CONTEXT,0)) || revoked) return false;
        CharSequence selected=current.getSelectedText(0);
        return !revoked && (offset==value.length() ? TextUtils.isEmpty(selected) : TextUtils.equals(value.substring(offset),selected));
    }

    private boolean replace(InputConnection current,boolean undo) {
        if(target==null || !current()) return false;
        boolean eligible=current==target && undo==applied;
        target=null; // No reentrant edit while calling the editor.
        boolean success=false;
        try {
            if(eligible && current.beginBatchEdit()) {
                try { success=current() && write(current,undo); }
                finally { current.endBatchEdit(); }
            }
        } catch(RuntimeException unavailable) { success=false; }
        if(!success || !current()) {
            revoke();
            return false;
        }
        applied=!undo;
        target=current;
        return true;
    }

    private boolean write(InputConnection current,boolean undo) {
        String old=undo ? inserted : original, next=undo ? original : inserted;
        ExtractedText text=read(current,old.length());
        if(text==null) return false;
        int offset=0;
        if(undo) {
            if(text.selectionStart==text.selectionEnd) offset=old.length();
            else while(offset<old.length() && Character.isWhitespace(old.charAt(offset))) offset++;
        }
        if(!matches(current,text,old,offset) || !current()) return false;
        boolean accepted=false;
        try {
            if(!current.setSelection(start,start+old.length()) || revoked
                    || !matches(current,read(current,old.length()),old,0)) return false;
            // Cursor queries can return a stale answer while the editor changes.
            // Recheck the selected range and its contents together before writing.
            if(!matchesWindow(read(current,old.length()),old,0) || !withinWindow()) return false;
            // A filter can refuse or shorten a replacement even on a true return.
            // Never delete first, retry a write, or guess how much was accepted.
            if(!current.commitText(next,1) || revoked
                    || !matches(current,read(current,next.length()),next,next.length())) return false;
            accepted=true;
        } finally {
            // Restore only the selection we made, and only over the unchanged text.
            if(!accepted && !revoked && offset!=0 && matches(current,read(current,old.length()),old,0))
                current.setSelection(start+offset,start+old.length());
        }
        int desired=undo ? 0 : redoSelection;
        if(desired!=next.length() && (!current.setSelection(start+desired,start+next.length())
                || !matches(current,read(current,next.length()),next,desired))) return false;
        if(undo) redoSelection=offset;
        return true;
    }
}
