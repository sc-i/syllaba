package ru.stormcage.syllaba;

import android.icu.text.BreakIterator;
import android.view.KeyEvent;
import static ru.stormcage.syllaba.ReviewLine.lineStart;
import static ru.stormcage.syllaba.ReviewLine.lineEnd;

/** UTF-16 offsets at grapheme boundaries in the local, editable review. */
final class ReviewCaret {
    private ReviewCaret() {}

    /** Directional selection in the draft only. Neither endpoint refers to the host field. */
    static final class Range {
        int anchor=-1, cursor=-1;
        private int preferredColumn=-1;
        private float pageX=Float.NaN;

        void reset(int position) { restore(position,position); }
        void restore(int fixed,int moving) {
            anchor=fixed; cursor=moving; preferredColumn=-1;
            pageX=Float.NaN;
        }
        boolean selected() { return anchor>=0 && cursor>=0 && anchor!=cursor; }
        int start(int fallback) { return selected()?Math.min(anchor,cursor):fallback; }
        int end(int fallback) { return selected()?Math.max(anchor,cursor):fallback; }

        void move(int position,boolean extend) {
            if(!extend || anchor<0) anchor=position;
            cursor=position;
            preferredColumn=-1;
            pageX=Float.NaN;
        }

        void boundary(String text,boolean end,boolean document,boolean extend) {
            if(cursor<0) reset(text.length());
            int position=document ? (end?text.length():0)
                    : end?lineEnd(text,cursor):lineStart(text,cursor);
            move(position,extend);
        }

        /** Preserve the original column through short or empty lines, including Shift selection. */
        void vertical(String text,boolean down,boolean extend) {
            if(cursor<0) reset(text.length());
            int pos=Math.min(cursor,text.length());
            BreakIterator chars=characters(text);
            if(!chars.isBoundary(pos)) pos=Math.max(0,chars.preceding(pos));
            int start=lineStart(text,pos);
            int column=preferredColumn;
            if(column<0) {
                column=0;
                for(int p=start;p<pos;) {
                    p=chars.following(p);
                    if(p==BreakIterator.DONE) break;
                    ++column;
                }
            }
            int target,end;
            if(down) {
                int lineBreak=lineEnd(text,pos);
                target=lineBreak==text.length()?lineBreak:chars.following(lineBreak);
                end=lineEnd(text,target);
            } else {
                end=start==0?0:chars.preceding(start);
                target=lineStart(text,end);
            }
            for(int i=0;i<column && target<end;i++) {
                int next=chars.following(target);
                if(next==BreakIterator.DONE || next>end) break;
                target=next;
            }
            move(target,extend);
            preferredColumn=column;
        }

        boolean page(String text,android.text.Layout layout,int height,boolean down,boolean extend) {
            if(layout==null || !text.contentEquals(layout.getText()) || cursor>text.length()) return false;
            int pos=cursor<0 ? text.length() : cursor;
            int current=layout.getLineForOffset(pos);
            int target=ReviewPage.line(current,layout.getLineCount(),height,down,layout::getLineTop);
            if(target<0) return false;
            float x=Float.isNaN(pageX) ? layout.getPrimaryHorizontal(pos) : pageX;
            int offset;
            if(current==target) {
                offset=down?text.length():0;
            } else {
                offset=afterEdit(text,layout.getOffsetForHorizontal(target,x));
                // A wrap or a combined character can put the nearest caret on the next row.
                if(layout.getLineForOffset(offset)>target) offset=cursorIndex(text,offset,offset,-1);
                if(offset<0 || layout.getLineForOffset(offset)!=target) return false;
            }
            if(cursor<0) reset(pos);
            move(offset,extend);
            pageX=x;
            return true;
        }

        void horizontal(String text,int steps,boolean extend) {
            if(cursor<0) reset(text.length());
            int base=extend || anchor<0?cursor:anchor;
            move(cursorIndex(text,base,cursor,steps),extend);
        }

        void selectWord(String text,int offset) {
            int pos=Math.max(0,Math.min(text.length(),offset));
            BreakIterator chars=characters(text);
            if(!chars.isBoundary(pos)) pos=chars.preceding(pos);
            // The nearest caret may be just after the word. Never jump across
            // a separator to select a different word or a neighbouring line.
            if(pos==text.length() || space(text.codePointAt(pos))) {
                if(pos==0 || space(text.codePointBefore(pos))) { reset(pos); return; }
                pos=chars.preceding(pos);
            }
            int end=word(text,pos,true);
            restore(word(text,end,false),end);
        }
    }

    private static boolean space(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    static int cursorIndex(String text,int start,int end,int steps) {
        if(start<0 || end<0 || start>text.length() || end>text.length()) return -1;
        BreakIterator chars=characters(text);
        int pos=steps<0?Math.min(start,end):Math.max(start,end);
        for(int i=start==end?0:1; i<Math.abs(steps); i++) {
            int next=steps<0?chars.preceding(pos):chars.following(pos);
            if(next==BreakIterator.DONE) break;
            pos=next;
        }
        return pos;
    }

    private static BreakIterator characters(String text) {
        BreakIterator chars=BreakIterator.getCharacterInstance();
        chars.setText(text);
        return chars;
    }

    static int floor(String text,int offset) {
        if(offset<=0) return 0;
        if(offset>=text.length()) return text.length();
        BreakIterator chars=characters(text);
        return chars.isBoundary(offset) ? offset : Math.max(0,chars.preceding(offset));
    }

    static int graphemeCount(String text) {
        BreakIterator chars=characters(text);
        int count=0;
        chars.first();
        while(chars.next()!=BreakIterator.DONE) ++count;
        return count;
    }

    /** Inserting a base character may join it to an existing combining mark. */
    static int afterEdit(String text,int offset) {
        if(offset<=0) return 0;
        if(offset>=text.length()) return text.length();
        BreakIterator chars=characters(text);
        return chars.isBoundary(offset) ? offset : chars.following(offset);
    }

    static boolean wordShortcut(int code,KeyEvent event) {
        if(event.hasModifiers(KeyEvent.META_CTRL_ON|KeyEvent.META_SHIFT_ON))
            return code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_RIGHT;
        if(!event.hasModifiers(KeyEvent.META_CTRL_ON)) return false;
        return code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_RIGHT
            || code==KeyEvent.KEYCODE_DEL || code==KeyEvent.KEYCODE_FORWARD_DEL;
    }

    static boolean documentShortcut(int code,KeyEvent event) {
        return (code==KeyEvent.KEYCODE_MOVE_HOME || code==KeyEvent.KEYCODE_MOVE_END)
            && (event.hasModifiers(KeyEvent.META_CTRL_ON)
                || event.hasModifiers(KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON));
    }

    /** One word or punctuation span, including adjacent horizontal space.
     *  Never cross a hard line break and consume a word in the next line. */
    static int word(String text,int cursor,boolean forward) {
        int pos=Math.max(0,Math.min(cursor,text.length()));
        int limit=forward ? text.length() : 0;
        while(pos!=limit) {
            int cp=forward ? text.codePointAt(pos) : text.codePointBefore(pos);
            if(cp!='\t' && Character.getType(cp)!=Character.SPACE_SEPARATOR) break;
            pos+=forward ? Character.charCount(cp) : -Character.charCount(cp);
        }
        if(pos==limit) return pos;
        BreakIterator words=BreakIterator.getWordInstance();
        words.setText(text);
        int edge=forward ? words.following(pos) : words.preceding(pos);
        if(edge==BreakIterator.DONE) return limit;
        BreakIterator chars=characters(text);
        // Some Android 8 ICU word boundaries split an emoji sequence.
        while(edge>0 && edge<text.length() && (!chars.isBoundary(edge)
                || text.codePointBefore(edge)==0x200d || text.codePointAt(edge)==0x200d)) {
            edge=forward ? chars.following(edge) : chars.preceding(edge);
            if(edge==BreakIterator.DONE) return limit;
        }
        return edge;
    }
}
