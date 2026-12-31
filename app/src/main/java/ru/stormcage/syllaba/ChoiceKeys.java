package ru.stormcage.syllaba;

import android.view.KeyEvent;

/** Keyboard movements inside the current IME sheet. No key here activates a row. */
final class ChoiceKeys {
    private ChoiceKeys() {}

    static int target(int key,int current,int count,int page) {
        if(current<0 || current>=count) return -1;
        if(key>=KeyEvent.KEYCODE_0 && key<=KeyEvent.KEYCODE_9) {
            int number=key==KeyEvent.KEYCODE_0?10:key-KeyEvent.KEYCODE_0;
            return number<=count ? number-1 : current;
        }
        int jump=Math.max(1,Math.min(count,page));
        switch(key) {
            case KeyEvent.KEYCODE_MOVE_HOME: return 0;
            case KeyEvent.KEYCODE_MOVE_END: return count-1;
            case KeyEvent.KEYCODE_PAGE_UP: return Math.max(0,current-jump);
            case KeyEvent.KEYCODE_PAGE_DOWN: return current+Math.min(count-1-current,jump);
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_LEFT: return Math.max(0,current-1);
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_RIGHT: return Math.min(count-1,current+1);
            default: return -1;
        }
    }

    static int measuredTarget(int key,int current,int count,int viewport,
                              java.util.function.IntUnaryOperator top) {
        if (viewport>0 && (key==KeyEvent.KEYCODE_PAGE_UP || key==KeyEvent.KEYCODE_PAGE_DOWN)) {
            return ReviewPage.line(current,count,viewport,key==KeyEvent.KEYCODE_PAGE_DOWN,top);
        }
        // A hardware event can arrive before the first measurement.
        return target(key,current,count,1);
    }

    static String shortcut(int row) {
        return row<0 || row>=10 ? "" : Integer.toString((row+1)%10);
    }
}
