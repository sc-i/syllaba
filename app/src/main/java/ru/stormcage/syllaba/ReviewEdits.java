package ru.stormcage.syllaba;

import android.view.KeyEvent;
import java.util.ArrayDeque;

/** Short-lived history of one review. Never references a field, connection or clipboard. */
final class ReviewEdits {
    private static final int LIMIT=32, UNITS=65536;
    static final class State {
        final String text;
        final int cursor,anchor;
        final boolean manual;
        State(String text,int cursor,boolean manual) {
            this(text,cursor,cursor,manual);
        }
        State(String text,int anchor,int cursor,boolean manual) {
            this.text=text;
            this.anchor=anchor;
            this.cursor=cursor;
            this.manual=manual;
        }
    }

    private final ArrayDeque<State> past=new ArrayDeque<>(), future=new ArrayDeque<>();
    private int units;

    static String shortcut(int key,KeyEvent event) {
        if(event.isAltPressed() || event.isSymPressed() || event.isFunctionPressed()
                || !(event.isCtrlPressed() ^ event.isMetaPressed())) return "";
        if(key==KeyEvent.KEYCODE_Z) return event.isShiftPressed()?"redo":"undo";
        return key==KeyEvent.KEYCODE_Y && !event.isShiftPressed()?"redo":"";
    }

    void clear() {
        past.clear();
        future.clear();
        units=0;
    }
    boolean canUndo() { return !past.isEmpty(); }
    boolean canRedo() { return !future.isEmpty(); }

    static boolean fits(String before,String after) {
        return fits(before.length(),after.length());
    }

    static boolean fits(int before,int after) {
        return before>=0 && after>=0 && before<=UNITS-after;
    }

    void record(State before,String after) {
        if(before.text.equals(after)) return;
        // An oversized change must not leave an older action targeting unrelated text.
        if(!fits(before.text,after)) { clear(); return; }
        while(!future.isEmpty()) units-=future.removeLast().text.length();
        while(past.size()>=LIMIT || units+before.text.length()+after.length()>UNITS)
            units-=past.removeFirst().text.length();
        past.addLast(before);
        units+=before.text.length();
    }

    State step(boolean redo,State current) {
        ArrayDeque<State> source=redo?future:past;
        if(source.isEmpty()) return null;
        State next=source.removeLast();
        if(units+current.text.length()>UNITS) { clear(); return null; }
        (redo?past:future).addLast(current);
        units+=current.text.length()-next.text.length();
        return next;
    }
}
