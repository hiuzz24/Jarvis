package dev.jarvis.agent.voice;

/** Per-microphone DC rejection and bounded, peak-limited gain. No audio history. */
final class WakeLevel {
    private double dc, gain=1;
    void prepare(short[] input,float[] output){
        double peak=0,energy=0;
        for(int i=0;i<input.length;i++){
            double x=input[i]/32768.0;
            dc+=.025*(x-dc);
            double y=x-dc;
            output[i]=(float)y;
            energy+=y*y;
            peak=Math.max(peak,Math.abs(y));
        }
        double rms=Math.sqrt(energy/input.length);
        double target=rms<.002?1:Math.min(4,.045/rms);
        gain=Math.min(.97/Math.max(peak,.001),target<gain?target:gain+.35*(target-gain));
        for(int i=0;i<output.length;i++)output[i]*=(float)gain;
    }
}
