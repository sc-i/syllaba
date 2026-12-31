package ru.stormcage.syllaba;

/** IME-local override. A policy snapshot must keep its original language for revalidation. */
final class CaptureLanguage {
    private String pending, active;

    boolean select(String code) {
        if(active!=null || code==null || code.isEmpty()) return false;
        pending=code;
        return true;
    }
    boolean temporary() { return pending!=null || active!=null; }
    String display(String fallback) {
        return active!=null ? active : pending!=null ? pending : fallback;
    }
    void begin() {
        if(active==null) active=pending;
        pending=null;
    }
    void clear() { pending=active=null; }
}
