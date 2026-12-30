package ru.stormcage.syllaba;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.os.Looper;
import android.os.SystemClock;
import java.util.function.BooleanSupplier;

/** One short, cancellable cue. No audio focus, routing or stream volume changes. */
final class SignalAudio {
    private static final String FAILED="Не удалось проиграть сигнал";
    private SignalAudio() {}

    static String play(Context context,String event,BooleanSupplier active) {
        if(Looper.myLooper()==Looper.getMainLooper()) return FAILED;
        String name=SignalSettings.name(event);
        if(name.isEmpty() || !active.getAsBoolean()) return "";
        String problem=SignalSettings.unavailable(context);
        if(!problem.isEmpty()) return problem;
        int volume=SignalSettings.volume(context);
        int theme=SignalSettings.theme(context);
        if(volume==0 || !active.getAsBoolean()) return "";
        try {
            boolean done=theme==0 ? system(event,volume,active)
                : custom(SignalTones.pcm(theme,event,volume),active);
            return done ? "Сигнал «"+name+"»" : FAILED;
        } catch(RuntimeException unavailable) {
            return FAILED;
        }
    }

    private static boolean system(String event,int volume,BooleanSupplier active) {
        int kind;
        switch(event) {
            case "start": kind=ToneGenerator.TONE_PROP_ACK; break;
            case "resume": kind=ToneGenerator.TONE_PROP_BEEP; break;
            case "pause": kind=ToneGenerator.TONE_PROP_PROMPT; break;
            case "stop": kind=ToneGenerator.TONE_PROP_BEEP2; break;
            case "cancel": kind=ToneGenerator.TONE_PROP_NACK; break;
            default: return false;
        }
        ToneGenerator tone=new ToneGenerator(AudioManager.STREAM_NOTIFICATION,volume);
        try {
            if(!active.getAsBoolean() || !tone.startTone(kind,95)) return false;
            long deadline=SystemClock.elapsedRealtime()+95;
            while(SystemClock.elapsedRealtime()<deadline && active.getAsBoolean()) SystemClock.sleep(6);
            return active.getAsBoolean();
        } finally {
            try { tone.stopTone(); }
            finally { tone.release(); SystemClock.sleep(45); }
        }
    }

    // MODE_STATIC keeps the entire cue bounded. Wait for the playback head and
    // release even on a silent, disconnected or stalled output device.
    static boolean custom(short[] samples,BooleanSupplier active) {
        if(samples.length==0 || !active.getAsBoolean()) return false;
        AudioAttributes notification=new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        AudioFormat mono=new AudioFormat.Builder().setSampleRate(SignalTones.RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        AudioTrack track=new AudioTrack.Builder().setAudioAttributes(notification)
            .setAudioFormat(mono).setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.length*2).build();
        boolean playing=false;
        try {
            if(track.write(samples,0,samples.length)!=samples.length || !active.getAsBoolean()) return false;
            track.play();
            playing=true;
            long deadline=SystemClock.elapsedRealtime()+samples.length*1000L/SignalTones.RATE+180;
            while(active.getAsBoolean()) {
                if(track.getPlaybackHeadPosition()>=samples.length) return true;
                if(SystemClock.elapsedRealtime()>=deadline) break;
                SystemClock.sleep(6);
            }
            return false;
        } finally {
            try { if(playing) track.pause(); }
            finally { track.release(); if(playing) SystemClock.sleep(45); }
        }
    }
}
