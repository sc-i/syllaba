package ru.stormcage.syllaba;

/** Evidence for a recognition mode, independent of file integrity and installation. */
enum LanguageSupport {
    // Syllaba 0.6.0 · tests/Checks.java, Engine / Auto PCM on API 26 and 35.
    SINGLE("Проверено на примере",
        "В синтезированной фразе распознаны контрольные слова.",
        null, null),
    PAIR("Проверено на примерах",
        "В отдельных русской и английской фразах определён язык и распознаны контрольные слова.",
        "В примере RU → EN с паузой 0,9 с распознаны слова из обеих фраз. Обратный переход в этом режиме не измеряли.",
        null),

    EN_ES("Проверено на примерах",
        "По отдельной фразе на испанском и английском. Язык определён, контрольные слова найдены. Звук проверен целиком.",
        null, null),

    // Syllaba 0.4.0 · tests/quality.py runs native "auto" (RU + EN + UK), NOT Android "auto".
    EXTENDED("Примеры на компьютере",
        "По одной синтезированной фразе на RU, EN и UK. Языки определены, контрольные слова найдены.",
        "В примерах RU → EN и EN → RU после проверки найдены оба контрольных слова. В черновике EN → RU найдено одно.",
        "В русской фразе «open source» пропало без подсказки. С подсказкой словаря оба прохода распознали термин."),
    UK("Экспериментально",
        "Украинскую фразу проверяли на компьютере в «Авто · RU + EN + UK». Для украинского без автоопределения замеров нет.",
        null, null),
    EXPERIMENTAL("Экспериментально",
        "Для этого режима в данном пакете нет замеров Syllaba. Попробуйте короткую фразу и проверьте текст.",
        null, null);

    final String label, phrases, switches, terms;

    LanguageSupport(String label, String phrases, String switches, String terms) {
        this.label = label;
        this.phrases = phrases;
        this.switches = switches == null ? "Переходы между языками не измеряли." : switches;
        this.terms = terms == null ? "Точность не измеряли. Проверьте имена и короткие вставки вручную." : terms;
    }

    // Do not transfer a result to another model that happens to include the same language.
    static LanguageSupport forMode(Languages.Pack pack, String mode) {
        if ("auto:en,es".equals(mode) && pack==ModelCatalog.byId("en-es-it-pt") && pack!=null
                && ModelCatalog.API == 10 && pack.sha.equals("7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"))
            return EN_ES;
        if (pack == null || !pack.builtin() || !pack.accepts(mode) || ModelCatalog.API != 10
                || !"5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53".equals(pack.sha))
            return EXPERIMENTAL;
        switch (mode) {
            case "ru": case "en": return SINGLE;
            case "auto": return PAIR;
            case "auto-all": return EXTENDED;
            case "uk": return UK;
            default: return EXPERIMENTAL;
        }
    }

    static String offline(boolean installed) {
        return installed ? "Диктовка без сети" : "После установки диктовка работает без сети";
    }

    String limits() {
        if (this == EXPERIMENTAL)
            return "Влияние длины фрагмента на точность распознавания для этой письменности не измеряли.";
        String source = this == EN_ES ? "Syllaba 0.7.0 · эмуляторы Android, API 26 и 35."
            : this == SINGLE || this == PAIR
            ? "Syllaba 0.6.0 · эмуляторы Android, API 26 и 35."
            : "Syllaba 0.4.0 · тест движка на компьютере.";
        return source + " По отдельным примерам нельзя оценить общую точность на живой речи.";
    }
}
