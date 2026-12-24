package dev.jarvis.agent.voice;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WakeLevelTest {
    @Test void softSpeechIsRaisedButLoudInputAndConstantBiasAreNotAmplified(){
        var level=new WakeLevel();
        var pcm=new short[1600];var out=new float[pcm.length];
        for(int i=0;i<pcm.length;i++)pcm[i]=(short)(300*Math.sin(i*.16));
        for(int n=0;n<10;n++)level.prepare(pcm,out);
        assertTrue(peak(out)>.025);
        java.util.Arrays.fill(pcm,Short.MAX_VALUE);level.prepare(pcm,out);
        assertTrue(peak(out)<1);
        level.prepare(pcm,out);assertTrue(peak(out)<.001);
    }
    static float peak(float[] out){float p=0;for(float x:out)p=Math.max(p,Math.abs(x));return p;}
    @Test void hesitationMovesEndPointButNeverPastHardLimit(){
        var w=new SpeechWindow();
        w.add(.001);w.add(.04);w.add(.05);
        for(int i=0;i<11;i++)assertFalse(w.add(.001));
        w.add(.04);
        for(int i=0;i<16;i++)assertFalse(w.add(.001));
        assertTrue(w.add(.001));
    }
}
