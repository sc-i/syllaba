package ru.stormcage.syllaba;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import java.io.IOException;

/** The PCM worker owns one source including all of its start/stop cycles. */
interface Microphone {
    interface Factory { Microphone open(); }

    void start() throws IOException;
    void stop();
    int read(short[] pcm,int at,int length);
    void release();
    void sound(String event);

    static Microphone open(Context context,int rate) {
        AudioFormat format = new AudioFormat.Builder()
            .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        AudioRecord.Builder builder = new AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(format)
            .setBufferSizeInBytes(Math.max(rate,2*AudioRecord.getMinBufferSize(rate,
                AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)));
        if (Build.VERSION.SDK_INT >= 31) builder.setContext(context);
        AudioRecord input = builder.build();
        return new Microphone() {
            @Override public void start() throws IOException {
                input.startRecording();
                if (input.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING) throw new IOException();
            }
            @Override public void stop() { input.stop(); }
            @Override public int read(short[] pcm,int at,int length) {
                return input.read(pcm,at,length,AudioRecord.READ_NON_BLOCKING);
            }
            @Override public void release() { input.release(); }
            @Override public void sound(String event) { SessionFeedback.sound(context,event); }
        };
    }
}
