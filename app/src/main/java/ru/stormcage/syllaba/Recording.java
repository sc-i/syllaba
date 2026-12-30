package ru.stormcage.syllaba;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Session-scoped mono PCM16. A replay never falls back to microphone input. */
final class Recording {
    static final int LIMIT = 300 * 16000;
    final List<short[]> frames = new ArrayList<>();
    private int count;
    int size() {return count;}
    void append(short[] frame,int n) {
        if (n<0 || n>frame.length || n>LIMIT-count) throw new IllegalStateException("PCM range");
        if (n==0)return;
        // A pipe can produce very short reads. Bound the number of Java objects.
        if (frames.size()>0 && frames.get(frames.size()-1).length+n<=1280) {
            short[] prev=frames.remove(frames.size()-1);
            short[] next=Arrays.copyOf(prev,prev.length+n);
            System.arraycopy(frame,0,next,prev.length,n);
            frames.add(next);
        } else frames.add(Arrays.copyOf(frame,n));
        count+=n;
    }
    void discard(){ frames.clear();count=0; }
}
