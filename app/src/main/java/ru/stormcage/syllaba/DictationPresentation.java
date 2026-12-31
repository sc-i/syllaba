package ru.stormcage.syllaba;

/** View state only. It never requests a permission, starts recording or inspects the draft. */
final class DictationPresentation {
    final String heading, hint, action, glyph;
    final boolean secondary;

    private DictationPresentation(String heading, String hint, String action, String glyph, boolean secondary) {
        this.heading = heading;
        this.hint = hint;
        this.action = action;
        this.glyph = glyph;
        this.secondary = secondary;
    }

    enum Access { FIRST, DENIED, SETTINGS, READY }

    static Access access(boolean granted, boolean asked, boolean settings) {
        if (granted) return Access.READY;
        if (!asked) return Access.FIRST;
        return settings ? Access.SETTINGS : Access.DENIED;
    }

    static DictationPresentation idle(Access access, boolean forKeyboard, boolean text, boolean unverified,
                                      boolean retry, boolean share) {
        // An existing draft can still be copied without microphone permission.
        // Never promote an unavailable copy action above the record control.
        boolean secondary = retry || text && share;
        if (access != Access.READY) {
            if (text && !forKeyboard)
                return new DictationPresentation(unverified ? "Проверьте текст" : "Текст готов",
                    "Для продолжения нужен микрофон.",
                    access == Access.SETTINGS ? "Открыть настройки приложения" : "Разрешить микрофон",
                    "permission", secondary);
            String title = forKeyboard ? "Доступ для клавиатуры" :
                access == Access.FIRST ? "Надиктуйте фразу" : "Нет доступа";
            if (access == Access.SETTINGS)
                return new DictationPresentation(title, "Нажмите на микрофон и разрешите доступ в настройках приложения.",
                    "Открыть настройки приложения", "permission", secondary);
            return new DictationPresentation(title, access == Access.FIRST
                ? "Нажмите на микрофон и разрешите доступ. Затем нажмите ещё раз для записи."
                : "Нажмите, чтобы запросить доступ снова. Текст можно ввести вручную.",
                "Разрешить микрофон", "permission", secondary);
        }
        if (unverified)
            return new DictationPresentation("Проверьте текст",
                retry ? "Можно повторить проверку до первой правки." : "Не удалось проверить всю запись.",
                "Начать диктовку", "error", secondary);
        if (text)
            return new DictationPresentation("Текст готов", share
                ? "Исправьте текст или скопируйте его." : "Исправьте текст или продолжите диктовку.",
                "Продолжить диктовку", "idle", secondary);
        return new DictationPresentation("Надиктуйте фразу", "Нажмите на микрофон и говорите.",
            "Начать диктовку", "idle", secondary);
    }

    static DictationPresentation active(String phase, boolean holding) {
        switch (phase) {
            case "loading":
                return new DictationPresentation("Готовлю запись", "Открываю микрофон…",
                    "Завершить диктовку", "loading", false);
            case "paused":
                return new DictationPresentation("Пауза", "Микрофон выключен. Можно исправить текст.",
                    "Завершить диктовку", "paused", false);
            case "refining":
                return new DictationPresentation("Проверяю текст", "Ещё раз распознаю всю запись.",
                    "Проверяю текст", "refining", false);
            case "listening":
                return new DictationPresentation("Слушаю",
                    holding ? "Сдвиньте влево для отмены" : "Нажмите на квадрат, чтобы закончить.",
                    "Завершить диктовку", "listening", false);
            default: throw new IllegalArgumentException(phase);
        }
    }

    static final String FAILURE = "Не удалось записать";

    static String[] headings() {
        return new String[] {
            idle(Access.FIRST,false,false,false,false,true).heading,
            idle(Access.DENIED,false,false,false,false,true).heading,
            idle(Access.FIRST,true,false,false,false,true).heading,
            idle(Access.READY,false,true,false,false,true).heading,
            idle(Access.READY,false,true,true,true,true).heading,
            active("loading",false).heading, active("listening",false).heading,
            active("paused",false).heading, active("refining",false).heading,
            "Диктовка", FAILURE
        };
    }

    static int gutter(int width) { return width < 480 ? 16 : width < 840 ? 24 : 32; }

    static boolean split(int width, int height) {
        int inner = width - 2 * gutter(width) - 16;
        return width >= 840 || (height < 490 && width > height && inner >= 480);
    }

    static boolean bottomRail(int height, float scale) {
        // Leave the microphone at the top when the full editor needs vertical scrolling.
        return height >= 604 + Math.round(270 * Math.max(0, scale - 1));
    }

    /** Pixel budget for the IME footer. A hidden mark stays available via the menu.
     * Reserve a full touch target even when the editor supplies a very long action. */
    static final class KeyRow {
        final int action, key, marks, space;
        final boolean menu;
        KeyRow(int width, int min, int markCount, int spaceLabel, int actionLabel, int fullAction) {
            int need = Math.max(min, spaceLabel);
            action = actionLabel == 0 ? 0
                : actionLabel <= fullAction && width >= fullAction + 3*min + need ? fullAction : min;
            int room = width - action;
            int slots = Math.min(markCount, Math.max(1, (room-need)/min - 2));
            menu = slots < markCount;
            marks = menu ? slots - 1 : slots;
            int count = slots + 2;  // delete and newline
            // Share surplus with the symbol keys only after the space label fits.
            key = min + Math.max(0, room - count*min - need)/(count+12);
            space = room - count*key;
        }
    }

    /** Initial position of the synthetic demo. Keep the note above the
     * panel, prioritising the transcript and microphone in a short window. */
    static int previewOffset(int viewport, int noteHeight, int panelHeight, int belowControls) {
        int bottom = noteHeight + panelHeight;
        int range = Math.max(0, bottom - viewport);
        return Math.min(range, Math.max(noteHeight, bottom - belowControls - viewport));
    }

    static int diameter(int row, int width, boolean keyboard) {
        int desired = keyboard ? 60 : row < 90 ? 66 : 76;
        return Math.max(0, Math.min(desired, Math.min(row, width) - 12));
    }
}
