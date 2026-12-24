package dev.jarvis.agent.voice;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpeechWindowTest {
    @Test void optInCleanShortCommandEndsAfterSixQuietFrames() {
        var window=new SpeechWindow(true);
        for(int i=0;i<4;i++)assertFalse(window.add(.001));
        for(int i=0;i<8;i++)assertFalse(window.add(.04));
        for(int i=0;i<5;i++)assertFalse(window.add(.001));
        assertTrue(window.add(.001));
    }
    @Test void loudSteadyBackgroundAndSingleClickAreNotSpeech() {
        var window = new SpeechWindow();
        for (int i=1; i<=50; i++) {
            assertEquals(i==50, window.add(i==11 ? .23 : .019 + .002*(i%3)));
        }
        assertFalse(window.voiced());
    }

    @Test void softSpeechCanStartAfterSilenceAndSurviveShortPause() {
        var window = new SpeechWindow();
        for (int i=0;i<5;i++) window.add(.001);
        window.add(.008);
        window.add(.009);
        assertTrue(window.voiced());
        for(int i=0;i<10;i++) assertFalse(window.add(.001));
        assertFalse(window.add(.015));
        for(int i=0;i<12;i++) assertFalse(window.add(.001));
        assertTrue(window.add(.001));
    }

    @Test void speechStartingImmediatelyIsRetainedAndLimitIsHard() {
        var window = new SpeechWindow();
        for(int i=1;i<=150;i++) assertEquals(i==150,window.add(i%2==1?.012:.092));
        assertTrue(window.voiced());
    }
}
