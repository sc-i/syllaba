package ru.stormcage.syllaba;

import android.icu.text.BreakIterator;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;

/** Selection in the visible local draft. Never request focus, read a field or use the clipboard. */
final class ReviewAccess {
    private ReviewAccess() {}

    interface Receiver {
        boolean select(DictationPanel panel,String displayed,int anchor,int caret);
    }

    static void describe(AccessibilityNodeInfo node,int length,int anchor,int caret) {
        if(length<=0 || anchor<0 || caret<0 || Math.max(anchor,caret)>length) return;
        node.setTextSelection(Math.min(caret,anchor),Math.max(caret,anchor));
        node.addAction(AccessibilityAction.ACTION_SET_SELECTION);
        node.addAction(new AccessibilityAction(R.id.review_select_word,"Выделить слово у курсора"));
        node.addAction(new AccessibilityAction(R.id.review_select_all,"Выделить весь черновик"));
        if(caret!=anchor)
            node.addAction(new AccessibilityAction(R.id.review_clear_selection,"Снять выделение"));
    }

    static boolean handles(int id) {
        return id==AccessibilityNodeInfo.ACTION_SET_SELECTION || id==R.id.review_select_word
            || id==R.id.review_select_all || id==R.id.review_clear_selection;
    }

    static ReviewCaret.Range selection(int id,Bundle args,String text,int caret) {
        if(text.isEmpty() || caret<0 || caret>text.length()) return null;
        ReviewCaret.Range range=new ReviewCaret.Range();
        if(id==R.id.review_select_all) range.restore(0,text.length());
        else if(id==R.id.review_select_word) {
            range.selectWord(text,caret);
            if(!range.selected()) return null;
        } else if(id==R.id.review_clear_selection) range.reset(caret);
        else if(id==AccessibilityNodeInfo.ACTION_SET_SELECTION) {
            if(args==null || args.isEmpty()) range.reset(caret);
            else {
                int start=args.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,-1);
                int end=args.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,-1);
                if(start<0 || end<0 || Math.max(start,end)>text.length()) return null;
                // Never expand a requested deletion beyond the user's range.
                BreakIterator chars=BreakIterator.getCharacterInstance();
                chars.setText(text);
                if(!chars.isBoundary(start) || !chars.isBoundary(end)) return null;
                range.restore(start,end);
            }
        } else return null;
        return range;
    }
}
