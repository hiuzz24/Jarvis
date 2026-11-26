package dev.jarvis.agent.voice;

import dev.jarvis.shared.protocol.SpeechProtocol;
import dev.jarvis.shared.protocol.AgentProtocol;
import javax.sound.sampled.*;
import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One in-memory, authenticated WAV transfer/playback at a time; never opens a microphone. */
public final class SpeechPlayback implements AutoCloseable {
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("speech-timeouts").factory());
    private final Set<UUID> seen = new LinkedHashSet<>();
    private Transfer current;
    public synchronized boolean active(){return current!=null;}
    private JDialog controls;

    public synchronized void receive(AgentProtocol.Message message, Consumer<SpeechProtocol.Status> reply) {
        if (message instanceof SpeechProtocol.Stop stop) {
            if (current != null && (stop.id() == null || current.header.id().equals(stop.id()))) stop();
        } else if (message instanceof SpeechProtocol.Begin begin) {
            if (seen.contains(begin.id())) return;
            stop();
            seen.add(begin.id());
            if (seen.size() > 256) seen.remove(seen.iterator().next());
            current = new Transfer(begin, reply);
            var transfer = current;
            transfer.timeout = timer.schedule(() -> fail(transfer, "AUDIO_TIMEOUT"), 100, TimeUnit.SECONDS);
            reply.accept(new SpeechProtocol.Status(begin.id(), "RECEIVING"));
        } else if (message instanceof SpeechProtocol.Chunk chunk && current != null) {
            var transfer = current;
            if (!chunk.id().equals(transfer.header.id())) return;
            try {
                byte[] data = Base64.getDecoder().decode(chunk.data());
                if (transfer.playing || chunk.sequence() != transfer.sequence++ || data.length > SpeechProtocol.CHUNK_BYTES
                        || transfer.audio.size() + data.length > transfer.header.bytes()) throw new IOException();
                transfer.audio.write(data);
                if (chunk.last()) {
                    byte[] wav = transfer.audio.toByteArray();
                    if (wav.length != transfer.header.bytes() || !HexFormat.of().formatHex(
                            MessageDigest.getInstance("SHA-256").digest(wav)).equals(transfer.header.sha256()))
                        throw new IOException();
                    transfer.playing = true;
                    transfer.audio.reset();
                    Thread.ofVirtual().name("jarvis-speech").start(() -> play(transfer, wav));
                }
            } catch (Exception invalid) { fail(transfer, "AUDIO_INVALID"); }
        }
    }

    static AudioInputStream decode(byte[] wav) throws Exception {
        var audio = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wav));
        var format = audio.getFormat();
        if (!AudioFormat.Encoding.PCM_SIGNED.equals(format.getEncoding()) || format.getSampleSizeInBits() != 16
                || format.isBigEndian() || format.getChannels() != 1 || format.getSampleRate() != 24000
                || audio.getFrameLength() < 1 || audio.getFrameLength() > 90L * 24000) {
            audio.close();
            throw new UnsupportedAudioFileException("Expected bounded 24 kHz mono PCM WAV");
        }
        return audio;
    }

    private void play(Transfer transfer, byte[] wav) {
        try (var audio = decode(wav)) {
            SourceDataLine line = AudioSystem.getSourceDataLine(audio.getFormat());
            synchronized (this) {
                if (current != transfer) { line.close(); return; }
                transfer.line = line;
                line.open(audio.getFormat(), 9600);
                line.start();
                transfer.reply.accept(new SpeechProtocol.Status(transfer.header.id(), "SPEAKING"));
                showControls(transfer);
            }
            byte[] block = new byte[4800];
            int count;
            while ((count = audio.read(block)) != -1) {
                synchronized (this) { if (current != transfer) return; }
                for (int i = 0; i + 1 < count; i += 2) {
                    int value = (short) ((block[i] & 255) | block[i + 1] << 8);
                    value = value * transfer.header.volume() / 100;
                    block[i] = (byte) value; block[i + 1] = (byte) (value >> 8);
                }
                int offset = 0;
                while (offset < count) {
                    synchronized (this) { if (current != transfer) return; }
                    int written = line.write(block, offset, count - offset);
                    if (written <= 0) throw new IOException("Audio device stopped");
                    offset += written;
                }
            }
            line.drain();
            fail(transfer, "FINISHED");
        } catch (LineUnavailableException unavailable) { fail(transfer, "PLAYBACK_UNAVAILABLE"); }
        catch (UnsupportedAudioFileException invalid) { fail(transfer, "AUDIO_INVALID"); }
        catch (Exception failed) {
            System.out.println("Speech playback failed: " + failed.getClass().getSimpleName());
            fail(transfer, "PLAYBACK_FAILED");
        }
    }

    private synchronized void fail(Transfer transfer, String status) {
        if (current != transfer) return;
        current = null;
        if (transfer.timeout != null) transfer.timeout.cancel(false);
        if (transfer.line != null) { transfer.line.stop(); transfer.line.flush(); transfer.line.close(); }
        transfer.audio.reset();
        EventQueue.invokeLater(() -> { if (controls != null) controls.setVisible(false); });
        transfer.reply.accept(new SpeechProtocol.Status(transfer.header.id(), status));
    }

    public synchronized void stop() {
        if (current != null) fail(current, "STOPPED");
    }

    private void showControls(Transfer transfer) {
        EventQueue.invokeLater(() -> {
            synchronized (this) { if (current != transfer || GraphicsEnvironment.isHeadless()) return; }
            if (controls == null) {
                controls = new JDialog((Frame) null, "NEXA · Đang nói");
                controls.setType(Window.Type.UTILITY);
                controls.setAutoRequestFocus(false);
                controls.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
                var button = new JButton("Dừng nói");
                button.addActionListener(event -> stop());
                controls.add(button); controls.pack();
                var bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
                controls.setLocation(bounds.x + bounds.width - controls.getWidth() - 24,
                        bounds.y + bounds.height - controls.getHeight() - 24);
            }
            controls.setVisible(true);
        });
    }

    @Override public synchronized void close() {
        stop(); timer.shutdownNow();
        EventQueue.invokeLater(() -> { if (controls != null) controls.dispose(); });
    }

    private static final class Transfer {
        final SpeechProtocol.Begin header;
        final Consumer<SpeechProtocol.Status> reply;
        final ByteArrayOutputStream audio = new ByteArrayOutputStream();
        int sequence;
        boolean playing;
        SourceDataLine line;
        ScheduledFuture<?> timeout;
        Transfer(SpeechProtocol.Begin header, Consumer<SpeechProtocol.Status> reply) {
            this.header = header; this.reply = reply;
        }
    }
}
