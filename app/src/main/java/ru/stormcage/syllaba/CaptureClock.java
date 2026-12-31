package ru.stormcage.syllaba;

import java.util.Locale;

/** Display only. The decoder owns the duration and enforces the limit. */
final class CaptureClock {
    static final int LIMIT_SECONDS=300;
    private int seconds=-1;
    private boolean remaining,manual;

    void clear() {
        seconds=-1;
        remaining=manual=false;
    }

    boolean started() { return seconds>=0; }

    boolean advance(long elapsedMs) {
        if(elapsedMs<0) return false;
        int now=(int)Math.min(LIMIT_SECONDS,elapsedMs/1000L);
        if(now<=seconds) return false;
        seconds=now;
        if(!manual) remaining=warning();
        return true;
    }

    boolean toggle() {
        if(!started()) return false;
        remaining=!remaining;
        manual=remaining!=warning();
        return true;
    }

    boolean warning() { return left()<=30; }
    boolean announce() { return left()<=15 && left()>0; }
    private int left() { return LIMIT_SECONDS-seconds; }
    private static String time(int n) { return String.format(Locale.ROOT,"%d:%02d",n/60,n%60); }
    String display() { return !started()?"":remaining?"−"+time(left()):time(seconds); }
    String action() { return remaining?"Показать длительность":"Показать оставшееся время"; }
    String spoken() { return remaining?"До конца записи "+untilEnd():"Прошло "+time(seconds); }
    String description() { return "Прошло "+time(seconds)+", до конца записи "+untilEnd(); }
    String untilEnd() {
        int n=left();
        String unit=n%100>=11 && n%100<=14?"секунд":n%10==1?"секунда":
            n%10>=2 && n%10<=4?"секунды":"секунд";
        return n+" "+unit;
    }
}
