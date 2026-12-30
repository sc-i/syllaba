package ru.stormcage.syllaba;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Reads only the fixed 44-byte WAV layout published by PrivateHistory.writeAudio. */
final class HistoryAudio {
    private static final int HEADER=44, FRAME=1280;
    final Recording pcm;
    final int durationMs;
    final float[] peaks;

    private HistoryAudio(Recording pcm,float[] peaks) {
        this.pcm=pcm;
        this.durationMs=(pcm.size()+15)/16; // Include any final fraction of a millisecond.
        this.peaks=peaks;
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    private static int samples(byte[] header,long length) throws IOException {
        if (length<=HEADER || length>HEADER+2L*Recording.LIMIT || (length&1)!=0)
            throw new IOException("Invalid history WAV length");
        ByteBuffer b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt()!=0x46464952 || b.getInt()!=length-8 || b.getInt()!=0x45564157 // RIFF, WAVE
                || b.getInt()!=0x20746d66 || b.getInt()!=16 // fmt
                || b.getShort()!=1 || b.getShort()!=1 || b.getInt()!=16000 || b.getInt()!=32000
                || b.getShort()!=2 || b.getShort()!=16
                || b.getInt()!=0x61746164 || b.getInt()!=length-HEADER) // data
            throw new IOException("Unsupported or damaged history WAV");
        return (int)(length-HEADER)/2;
    }

    static HistoryAudio load(File file) throws IOException {
        checkInterrupted();
        if (file==null || !file.isFile()) throw new IOException("Missing history WAV");
        Recording pcm=new Recording();
        float[] peaks=new float[200];
        byte[] raw=new byte[FRAME*2];
        short[] frame=new short[FRAME];
        try (FileInputStream source=new FileInputStream(file);
             DataInputStream input=new DataInputStream(source)) {
            input.readFully(raw,0,HEADER);
            int total=samples(raw,source.getChannel().size());
            while (pcm.size()<total) {
                checkInterrupted();
                int start=pcm.size(),count=Math.min(FRAME,total-start);
                input.readFully(raw,0,count*2);
                for (int i=0;i<count;i++) {
                    short value=(short)((raw[2*i]&255) | raw[2*i+1]<<8);
                    frame[i]=value;
                    int bin=(start+i)*peaks.length/total;
                    peaks[bin]=Math.max(peaks[bin],Math.abs((int)value)/32768f);
                }
                pcm.append(frame,count);
            }
            if (input.read()!=-1) throw new IOException("Trailing history WAV data");
            checkInterrupted();
            return new HistoryAudio(pcm,peaks);
        } catch (IOException | RuntimeException error) {
            for (short[] stored:pcm.frames) Arrays.fill(stored,(short)0);
            pcm.discard();
            Arrays.fill(peaks,0f);
            throw error;
        } finally {
            Arrays.fill(raw,(byte)0);
            Arrays.fill(frame,(short)0);
        }
    }
}
