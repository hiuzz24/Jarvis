package dev.jarvis.agent.voice;

interface WakeWordDetector extends AutoCloseable {
    int SAMPLE_RATE = 16_000;
    int FRAME_SAMPLES = 512;

    Stream openStream();

    @Override
    void close();

    interface Stream extends AutoCloseable {
        boolean accept(short[] pcm);

        @Override
        void close();
    }
}
