package ru.stormcage.syllaba;

/** Display policy for one IME capture. It does not change the decoder or retention rules. */
enum DraftDisplay {
    FIELD("На панели и в поле ввода"),
    STABLE("На панели сразу, в поле по мере уточнения"),
    PANEL("Только на панели"),
    AFTER("После записи");

    final String label;
    DraftDisplay(String label) { this.label=label; }

    static DraftDisplay from(boolean field,boolean defer,boolean stable) {
        if(defer) return AFTER;
        if(!field) return PANEL;
        return stable ? STABLE : FIELD;
    }

    boolean composes() { return this==FIELD || this==STABLE; }

    /** Only the external composition is shortened. The panel and the final pass
     * keep the full input, including a changing tail and joined punctuation. */
    String fieldText(String draft,int stable,java.util.function.IntUnaryOperator floor) {
        if(this==FIELD) return draft;
        if(this!=STABLE || stable<=0 || stable>draft.length()) return "";
        if(stable==draft.length()) return draft;
        int offset=floor.applyAsInt(stable);
        return offset>0 && offset<=stable ? draft.substring(0,offset) : "";
    }

    boolean hidden(String phase) {
        return this==AFTER && ("loading".equals(phase) || "listening".equals(phase)
            || "paused".equals(phase) || "refining".equals(phase));
    }

    String text(String phase,String draft) {
        return hidden(phase) ? "" : draft;
    }
}
