package ru.stormcage.syllaba;

import android.view.KeyCharacterMap;
import android.view.KeyEvent;

/** Physical keyboard text for one draft. A dead key never edits the host selection. */
final class ReviewTyping {
    private int accent;
    int accent() { return accent; }
    void clear() { accent=0; }

    static boolean printable(int cp) {
        return Character.isValidCodePoint(cp) && !Character.isISOControl(cp)
            && (cp<0xd800 || cp>0xdfff) && cp!=0x2028 && cp!=0x2029;
    }

    static boolean rightAlt(KeyEvent event) {
        return (event.getMetaState() & KeyEvent.META_ALT_RIGHT_ON)!=0
            && (event.getMetaState() & KeyEvent.META_ALT_LEFT_ON)==0 && !event.isMetaPressed();
    }

    static int alternate(KeyEvent event) {
        if(!rightAlt(event))return 0;
        int cp=event.getUnicodeChar();
        int base=event.getMetaState() & ~(KeyEvent.META_ALT_ON | KeyEvent.META_ALT_RIGHT_ON
            | KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON | KeyEvent.META_CTRL_RIGHT_ON);
        // Some layouts return the unmodified letter for a system shortcut.
        return cp!=0 && cp!=event.getUnicodeChar(base) ? cp : 0;
    }

    String key(int value) {
        boolean dead=(value & KeyCharacterMap.COMBINING_ACCENT)!=0;
        int cp=value & KeyCharacterMap.COMBINING_ACCENT_MASK;
        if(!printable(cp))return null;
        int pending=accent;
        accent=dead?cp:0;
        if(dead && pending==0)return "";
        if(dead && pending!=cp)return symbol(pending);
        if(pending==0)return symbol(cp);
        accent=0;
        if(cp==pending || cp==' ')return symbol(pending);
        int combined=cp<0x10000 && pending<0x10000 ? KeyCharacterMap.getDeadChar(pending,cp) : 0;
        return printable(combined)?symbol(combined):symbol(pending)+symbol(cp);
    }

    /** ACTION_MULTIPLE can contain a complete grapheme or several characters.
     * Validate the entire packet before consuming a pending accent. */
    String packet(String text) {
        if(text==null || text.isEmpty() || text.length()>1024)return null;
        for(int i=0;i<text.length();) {
            int cp=text.codePointAt(i);
            if(!printable(cp))return null;
            i+=Character.charCount(cp);
        }
        if(accent==0)return text;
        int first=text.codePointAt(0);
        return key(first)+text.substring(Character.charCount(first));
    }

    private static String symbol(int cp) { return new String(Character.toChars(cp)); }
}
