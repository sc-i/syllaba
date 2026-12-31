package ru.stormcage.syllaba;

/** A scripted phrase, isolated from the recognizer and the user's draft. */
final class PreviewPhrase {
    private static final String[] STEPS = {
        "Встретимся", "Встретимся завтра", "Встретимся завтра у маяка",
        "Встретимся завтра у маяка я", "Встретимся завтра у маяка я возьму",
        "Встретимся завтра у маяка я возьму тёплый", "Встретимся завтра у маяка я возьму тёплый плед"
    };
    static final String FULL = "Встретимся завтра у маяка. Я возьму тёплый плед.";
    private static final int STEP_MS = 1400;
    static final int END_MS = STEPS.length * STEP_MS + 800;

    static int index(long ms) {
        return (int)Math.min(STEPS.length - 1,Math.max(0,ms) / STEP_MS);
    }
    static String draft(int index) { return STEPS[index]; }
    static int stable(int index) {
        int committed = index == 0 ? 0 : STEPS[index-1].length();
        // Keep the sentence break and capitalization open until the second pass.
        return Math.min(committed,STEPS[2].length());
    }
    static String checked(String current,boolean complete) {
        return complete ? FULL : current;
    }
}
