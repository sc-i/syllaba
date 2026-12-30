package ru.stormcage.syllaba;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/** An explicit, separate command supplied by the editor. Never an automatic continuation of commitText. */
final class EditorAction {
    private EditorAction() {}

    static boolean url(EditorInfo info) {
        return info!=null && (info.inputType & InputType.TYPE_MASK_CLASS)==InputType.TYPE_CLASS_TEXT
            && (info.inputType & InputType.TYPE_MASK_VARIATION)==InputType.TYPE_TEXT_VARIATION_URI;
    }

    private static String custom(EditorInfo info) {
        if (info.actionId==0 || info.actionLabel==null) return "";
        String raw=info.actionLabel.toString().trim();
        if (raw.isEmpty()) return "";
        StringBuilder safe=new StringBuilder();
        for(int i=0;i<raw.length() && safe.length()<64;) {
            int cp=raw.codePointAt(i);
            i+=Character.charCount(cp);
            if (!Character.isISOControl(cp) && Character.getType(cp)!=Character.FORMAT
                    && cp!=0x2028 && cp!=0x2029) safe.appendCodePoint(cp);
        }
        return safe.toString().trim();
    }

    static String label(EditorInfo info) {
        if (info==null || VoiceIme.sensitive(info) || (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION)!=0)
            return "";
        String label=custom(info);
        if (!label.isEmpty()) return label;
        switch (info.imeOptions & EditorInfo.IME_MASK_ACTION) {
            case EditorInfo.IME_ACTION_GO: return "Перейти";
            case EditorInfo.IME_ACTION_SEND: return "Отправить";
            case EditorInfo.IME_ACTION_SEARCH: return "Поиск";
            case EditorInfo.IME_ACTION_NEXT: return "Далее";
            case EditorInfo.IME_ACTION_PREVIOUS: return "Назад";
            case EditorInfo.IME_ACTION_DONE: return "Готово";
            default: return "";
        }
    }

    static String icon(EditorInfo info) {
        if (info==null || !custom(info).isEmpty()) return "go";
        switch (info.imeOptions & EditorInfo.IME_MASK_ACTION) {
            case EditorInfo.IME_ACTION_SEARCH: return "search";
            case EditorInfo.IME_ACTION_SEND: return "send";
            case EditorInfo.IME_ACTION_DONE: return "check";
            case EditorInfo.IME_ACTION_NEXT: return "next";
            case EditorInfo.IME_ACTION_PREVIOUS: return "previous";
            default: return "go";
        }
    }

    static boolean perform(EditorInfo current,InputConnection connection) {
        if (connection==null || label(current).isEmpty()) return false;
        int id=custom(current).isEmpty()?current.imeOptions & EditorInfo.IME_MASK_ACTION:current.actionId;
        // A false/late result is not proof the editor ignored the action.
        // Never send an additional Enter or commit a newline on failure.
        try { return connection.performEditorAction(id); }
        catch (RuntimeException disconnected) { return false; }
    }
}
