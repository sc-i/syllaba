package ru.stormcage.syllaba;

/** Short, mono PCM16 cues. Synthesis has no dependency on Android audio state. */
final class SignalTones {
    static final int RATE=24000;
    private static final int MS=RATE/1000;
    private static final double C=523.25, E=659.26, G=783.99, A=880.00;

    static short[] pcm(int theme,String event,int volume) {
        if((theme!=1 && theme!=2) || event==null || volume<1 || volume>100) return new short[0];
        boolean drops=theme==1;
        double[] wave;
        switch(event) {
            case "start": // Open fifth, answered more softly in reverse on stop.
                wave=new double[116*MS];
                note(wave,drops,0,66,C,.78);
                note(wave,drops,43,116,G,1);
                break;
            case "resume":
                wave=new double[102*MS];
                note(wave,drops,0,47,G,.66);
                note(wave,drops,32,102,A,1);
                break;
            case "pause": // Two damped taps with a small gap.
                wave=new double[142*MS];
                note(wave,drops,0,55,E,1);
                note(wave,drops,73,142,E,.72);
                break;
            case "stop":
                wave=new double[156*MS];
                note(wave,drops,0,79,G,1);
                note(wave,drops,56,156,C,.79);
                break;
            case "cancel":
                wave=new double[166*MS];
                note(wave,drops,0,53,E,1);
                note(wave,drops,42,99,587.33,.84);
                note(wave,drops,87,166,466.16,.65);
                break;
            default: return new short[0];
        }
        return render(wave,volume);
    }

    private static void note(double[] wave,boolean drops,int fromMs,int toMs,double hz,double level) {
        int start=fromMs*MS, length=toMs*MS-start;
        double attack=(drops?3:4)*MS, release=(drops?15:23)*MS;
        double step=2*Math.PI*hz*(drops?1.5:1)/RATE;
        double decay=Math.exp(-1.0/((drops?32:59)*MS));
        double soften=Math.exp(-1.0/((drops?12:34)*MS));
        double phase=0, bright=1;
        for(int i=0;i<length;i++) {
            double edge=Math.min(1,Math.min(i/attack,(length-1-i)/release));
            double envelope=edge*edge*(3-2*edge);
            double tone;
            if(drops) {
                // Rising bubble resonance with a short, glassy overtone.
                tone=Math.sin(phase)+bright*(.25*Math.sin(2.07*phase)+.10*Math.sin(3.62*phase));
                phase+=step*(1-.18*bright);
            } else {
                // Two slightly detuned strings. The pluck fades before the body.
                tone=.82*Math.sin(phase)+.18*Math.sin(1.006*phase)
                    +bright*(.38*Math.sin(2.003*phase)+.21*Math.sin(3.009*phase)+.09*Math.sin(5.04*phase));
                phase+=step;
            }
            wave[start+i]+=level*envelope*tone;
            level*=decay;
            bright*=soften;
        }
    }

    private static short[] render(double[] wave,int volume) {
        int n=wave.length;
        double sum=0;
        for(double sample:wave) sum+=sample;
        // Remove DC with a parabolic window so both endpoints stay at zero.
        double correction=6*sum/((double)n*(n-1)*(n-2));
        double peak=0, energy=0;
        for(int i=0;i<n;i++) {
            wave[i]-=correction*i*(n-1-i);
            double sample=wave[i];
            peak=Math.max(peak,Math.abs(sample));
            energy+=sample*sample;
        }
        // Match RMS across cues, with at least 5 dB of peak headroom.
        double scale=Math.min(4600/Math.sqrt(energy/n),18000/peak)*volume/100;
        short[] pcm=new short[n];
        for(int i=0;i<n;i++) pcm[i]=(short)Math.round(wave[i]*scale);
        return pcm;
    }

    private SignalTones() {}
}
