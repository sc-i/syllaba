package ru.stormcage.syllaba;

import android.content.Context;
import android.app.ActivityManager;

final class RecordingLimits {
    static boolean low(long available,long threshold,boolean critical) {
        return critical || available<=threshold || available-threshold<128L*1024*1024;
    }
    private static volatile long observedPeak;
    static long usage(){
        Runtime runtime=Runtime.getRuntime();
        return Math.max(0,android.os.Debug.getNativeHeapAllocatedSize())+runtime.totalMemory()-runtime.freeMemory();
    }
    static void observe(){
        observedPeak=Math.max(observedPeak,usage());
    }
    static long reserve(long observed,long used){
        return Math.max(128L*1024*1024,Math.max(0,observed-used)+32L*1024*1024);
    }
    static boolean low(Context c) {
        ActivityManager m=c.getSystemService(ActivityManager.class);
        if(m==null) return false;
        ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
        m.getMemoryInfo(info);
        return low(info.availMem,info.threshold,info.lowMemory) || info.availMem-info.threshold<reserve(observedPeak,usage());
    }
    static int choose(int value,int fallback,int... options){
        for(int candidate:options) if(value==candidate) return value;
        return fallback;
    }
    static int first(Context c) {
        return choose(Prefs.get(c).getInt("firstSpeech",12000),12000,5000,12000,20000,30000);
    }
    static int tail(Context c) {
        return choose(Prefs.get(c).getInt("endTail",160),160,0,80,160,320);
    }
    static final String FOCUS="recording-focus";
    static int focus(Context c) {
        try {
            return choose(Prefs.get(c).getInt(FOCUS,RecordingFocus.KEEP),RecordingFocus.KEEP,
                RecordingFocus.KEEP,RecordingFocus.PAUSE,RecordingFocus.DUCK);
        } catch (ClassCastException invalidPreference) {
            return RecordingFocus.KEEP;
        }
    }
    static int cadence(Context c) {
        return choose(Prefs.get(c).getInt("cadence",100),100,100,200,300,500);
    }
    static int draftMode(Context c) {
        return choose(Prefs.get(c).getInt(DraftCadence.KEY,DraftCadence.STANDARD),
            DraftCadence.STANDARD,DraftCadence.STANDARD,DraftCadence.ECONOMY,DraftCadence.HIDDEN);
    }
    static DraftCadence drafts(Context c, boolean local) {
        return new DraftCadence(local ? draftMode(c) : DraftCadence.STANDARD,cadence(c));
    }
    static final String QUIET="refine-quiet";
    static boolean quiet(Context c) {
        try {
            return Prefs.option(c,QUIET,false);
        } catch (ClassCastException invalidPreference) {
            return false;
        }
    }
    static final int STANDARD_BEAM=4;
    static String beamKey(Languages.Pack pack) {
        return "refine-beam-"+pack.id;
    }
    static int beam(Context c) {
        return beam(c,ModelRoute.resolve(c,ModelRoute.EDITOR,Prefs.language(c)));
    }
    // The keyboard and Android clients can select a different model from the editor.
    static int beam(Context c,Languages.Pack pack) {
        if(pack==null) return STANDARD_BEAM;
        try {
            return choose(Prefs.get(c).getInt(beamKey(pack),STANDARD_BEAM),STANDARD_BEAM,2,4,8);
        } catch (ClassCastException invalidPreference) {
            return STANDARD_BEAM;
        }
    }
    static int lifetime(Context c) {
        return choose(Prefs.get(c).getInt("modelLifetime",120000),120000,0,30000,120000,300000);
    }
    static long waiting(long millis,long last,long resumed,long end) {
        return Math.max(0, millis-Math.max(resumed, Math.max(last,end)));
    }
}
