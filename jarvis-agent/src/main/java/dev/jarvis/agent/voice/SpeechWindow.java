package dev.jarvis.agent.voice;

/** One post-activation session. Frames are 100 ms, levels are RMS relative to full scale.
 * This is an endpoint heuristic, not a speech/music classifier. */
final class SpeechWindow {
    private static final int WAIT = 50, PAUSE = 13, LIMIT = 150;
    private int frames, quiet, longestGap, speechFrames;
    private final boolean fast;
    SpeechWindow(){this(false);}
    SpeechWindow(boolean fast){this.fast=fast;}
    private boolean voiced;
    private double floor = 1, previous, earlier;

    boolean voiced() { return voiced; }

    boolean add(double rms) {
        frames++;
        // Follow quieter frames quickly. A single startup zero must not set the floor for the whole utterance.
        if (rms > .0001) {
            if (rms < floor) floor = rms;
            else if (!voiced) floor += .06 * (Math.min(rms, 2 * floor) - floor);
        }
        else if (frames >= 3 && previous <= .0001 && earlier <= .0001) floor = .001;
        double threshold = Math.max(.004, floor * 2.2);
        // Require two energetic frames within 300ms. Recheck the first frames when a pause reveals the floor.
        boolean strong = rms > threshold;
        if (!voiced && ((strong && Math.max(previous, earlier) > threshold)
                || Math.min(previous, earlier) > threshold)) voiced = true;
        // Preserve a longer gap after a speaker resumes mid-command.
        if(voiced && strong) {
            longestGap=Math.max(longestGap,quiet);
            speechFrames++;
        }
        quiet = !voiced || strong ? 0 : quiet + 1;
        earlier = previous;
        previous = rms;
        // Opt-in for short, clean commands. Preserve conservative pauses in noise.
        int pause=longestGap>=11?17:PAUSE;
        if(fast && floor<.003 && speechFrames>=5 && longestGap<3 && speechFrames<35) pause=6;
        return frames >= LIMIT || (voiced ? quiet >= pause : frames >= WAIT);
    }
}
