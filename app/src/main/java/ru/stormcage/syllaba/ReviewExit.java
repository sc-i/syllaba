package ru.stormcage.syllaba;

/** Explicit choices only. Closing the sheet never starts or resumes audio. */
final class ReviewExit {
    enum Choice { KEEP, CHECK, DISCARD }

    static boolean protect(String key,boolean holding,boolean edited,int length,long elapsedMs) {
        if(!edited && length<=80 && elapsedMs<30_000) return false;
        switch(key) {
            case "keyboard": case "picker": case "cancel": case "settings": case "languages":
                return true;
            case "holdCancel": return holding;
            default: return false;
        }
    }

    private static boolean capture(String phase) {
        return "listening".equals(phase) || "paused".equals(phase);
    }

    static String[] options(String phase) {
        if(capture(phase))
            return new String[]{"Оставить на паузе","Завершить и проверить","Отбросить"};
        String keep="review".equals(phase) || "copy".equals(phase) ? "К тексту"
            : "refining".equals(phase) ? "Дождаться проверки" : "Оставить";
        return new String[]{keep,"Отбросить"};
    }

    // The pause acknowledgment may arrive after the dialog is already open.
    // In particular a queued Check must never turn into Discard after a Final.
    static Choice choose(String from,String current,int row) {
        if(!from.equals(current) && !("listening".equals(from) && "paused".equals(current)))
            return Choice.KEEP;
        if(capture(from) && row==1) return Choice.CHECK;
        return row==(capture(from)?2:1) ? Choice.DISCARD : Choice.KEEP;
    }
}
