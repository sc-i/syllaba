package ru.stormcage.syllaba;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.AudioManager.OnAudioFocusChangeListener;

/** One focus request per uninterrupted stretch of local microphone capture. */
final class RecordingFocus {
    static final int KEEP=0, PAUSE=1, DUCK=2;

    interface Driver {
        boolean request(int mode,OnAudioFocusChangeListener listener);
        void abandon(OnAudioFocusChangeListener listener);
    }

    private final Driver driver;
    private final int mode;
    private final Runnable lost;
    private Lease current;

    RecordingFocus(Context c,int mode,Runnable lost) {
        this(new AndroidDriver(c),mode,lost);
    }
    RecordingFocus(Driver driver,int mode,Runnable lost) {
        this.driver=driver;
        this.mode=mode==PAUSE || mode==DUCK ? mode : KEEP;
        this.lost=lost;
    }

    // Keep the listener identity until cleanup ends. A driver may call back
    // synchronously, even on another thread, so never call out under the lock.
    private enum State { REQUESTING, HELD, NOTIFYING, LOST, RELEASING }
    private final class Lease implements OnAudioFocusChangeListener {
        State state=State.REQUESTING;
        boolean interrupted;

        @Override public void onAudioFocusChange(int change) {
            if(change>=0) return; // A gain never resumes recording.
            synchronized(RecordingFocus.this) {
                if(current!=this) return;
                if(state==State.REQUESTING) {
                    interrupted=true;
                    return;
                }
                if(state!=State.HELD) return;
                state=State.NOTIFYING;
            }
            notifyLoss(this);
        }
    }

    boolean acquire() {
        if(mode==KEEP) return true;
        Lease lease;
        synchronized(this) {
            if(current!=null) return current.state==State.HELD;
            current=lease=new Lease();
        }
        boolean granted;
        try { granted=driver.request(mode,lease); }
        catch(RuntimeException unavailable) { granted=false; }
        boolean reportLoss;
        synchronized(this) {
            boolean accepted=granted && lease.state==State.REQUESTING;
            if(accepted && !lease.interrupted) {
                lease.state=State.HELD;
                return true;
            }
            // Denial, concurrent release, or loss while the grant was in flight.
            reportLoss=accepted && lease.interrupted;
            lease.state=State.RELEASING;
        }
        if(reportLoss) notifyLoss(lease);
        else abandon(lease);
        return false;
    }

    void release() {
        Lease lease;
        synchronized(this) {
            lease=current;
            if(lease==null || lease.state==State.RELEASING) return;
            State previous=lease.state;
            lease.state=State.RELEASING;
            // The thread completing request or notification owns cleanup.
            if(previous==State.REQUESTING || previous==State.NOTIFYING) return;
        }
        abandon(lease);
    }

    private void notifyLoss(Lease lease) {
        try { lost.run(); }
        finally {
            boolean cleanup;
            synchronized(this) {
                cleanup=lease.state==State.RELEASING;
                if(!cleanup) lease.state=State.LOST;
            }
            if(cleanup) abandon(lease);
        }
    }

    private void abandon(Lease lease) {
        try { driver.abandon(lease); }
        catch(RuntimeException ignored) { /* A device failure must not block microphone teardown. */ }
        finally { synchronized(this) { current=null; } }
    }

    private static final class AndroidDriver implements Driver {
        private final Context context;
        private AudioManager audio;
        private AudioFocusRequest request;

        AndroidDriver(Context context) { this.context=context; }

        @Override public boolean request(int mode,OnAudioFocusChangeListener listener) {
            audio=context.getSystemService(AudioManager.class);
            if(audio==null) return false;
            int gain=mode==DUCK ? AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                               : AudioManager.AUDIOFOCUS_GAIN_TRANSIENT;
            AudioAttributes speech=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
            request=new AudioFocusRequest.Builder(gain).setAudioAttributes(speech)
                .setAcceptsDelayedFocusGain(false).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(listener).build();
            return audio.requestAudioFocus(request)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }

        @Override public void abandon(OnAudioFocusChangeListener listener) {
            AudioFocusRequest old=request;
            request=null;
            if(old!=null) audio.abandonAudioFocusRequest(old);
        }
    }
}
