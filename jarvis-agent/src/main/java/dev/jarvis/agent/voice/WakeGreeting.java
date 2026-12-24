package dev.jarvis.agent.voice;

import java.io.BufferedInputStream;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.AudioSystem;

/** Fixed local "Tôi đây" rendered with VAIS1000. Capture is released before this call. */
final class WakeGreeting {
    private WakeGreeting() {}

    static void play(BooleanSupplier allowed) {
        try (var stream = WakeGreeting.class.getResourceAsStream("/wake-word/ready.wav");
             var audio = AudioSystem.getAudioInputStream(new BufferedInputStream(stream));
             var clip = AudioSystem.getClip()) {
            clip.open(audio);
            if (!allowed.getAsBoolean()) return;
            clip.start();
            long deadline = System.nanoTime() + 2_000_000_000L;
            while (clip.getFramePosition() < clip.getFrameLength() && System.nanoTime() < deadline) {
                Thread.sleep(25);
                if (!allowed.getAsBoolean()) return;
            }
            clip.stop();
            Thread.sleep(120);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) {
            System.err.println("NEXA greeting unavailable: " + unavailable.getClass().getSimpleName());
            if (allowed.getAsBoolean()) java.awt.Toolkit.getDefaultToolkit().beep();
        }
    }
}
