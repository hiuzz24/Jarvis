package dev.jarvis.server.speech;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.SpeechProtocol;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Private, bounded pipes only. A cancelled synthesis discards the entire worker. */
final class RvcVoice implements AutoCloseable {
    enum Tone { GENTLE, REPORT, PLAYFUL, SERIOUS }
    static Tone tone(boolean attention, boolean task, String reply) {
        if (attention || reply.contains("⚠") || reply.contains("⛔")) return Tone.SERIOUS;
        if (task) return Tone.REPORT;
        if (reply.codePoints().anyMatch(c -> c>=0x1f600 && c<=0x1f60f || c==0x1f923 || c==0x1f609)
                || reply.contains("?!") || reply.contains("!?")) return Tone.PLAYFUL;
        return Tone.GENTLE;
    }

    private final Path root = Path.of(System.getProperty("nexa.voice.models",".local/voice-models"))
        .resolve("rvc22").toAbsolutePath();
    private final Path python = Path.of(System.getProperty("user.home"),"AppData","Local","Programs","Python","Python312","python.exe");
    private volatile Process worker;
    boolean available() {
        return Files.isRegularFile(python) && Files.isRegularFile(root.resolve("jp.pth"))
            && Files.isRegularFile(root.resolve("reference.pcm")) && Files.isRegularFile(root.resolve("cv.onnx"))
            && !Boolean.getBoolean("nexa.rvc.disabled");
    }

    private Process start() throws IOException {
        var pb = new ProcessBuilder(python.toString(), "-I", "-B", "-u", "-X", "utf8", "-c",
            "import sys;exec(compile(sys.stdin.buffer.read(int(sys.stdin.buffer.readline())), 'rvc22', 'exec'))");
        pb.directory(root.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        var env=pb.environment();
        env.keySet().removeIf(k -> !Set.of("SYSTEMROOT","WINDIR","USERPROFILE","LOCALAPPDATA","APPDATA","SYSTEMDRIVE")
            .contains(k.toUpperCase(Locale.ROOT)));
        env.put("PATH",System.getenv("SystemRoot")+"\\System32");
        env.put("TMP",root.resolve("cache").toString());
        env.put("TEMP",env.get("TMP"));
        try (var stream=Objects.requireNonNull(getClass().getResourceAsStream("/rvc22.py"))) {
            byte[] program=stream.readAllBytes();
            worker=pb.start();
            var out=worker.getOutputStream();
            out.write((program.length+"\n").getBytes(StandardCharsets.US_ASCII));
            out.write(program);
            out.flush();
            return worker;
        }
    }

    synchronized TtsProvider.Audio speak(String text,double speed,Tone tone) throws InterruptedException, IOException {
        if (Thread.interrupted()) throw new InterruptedException();
        var p=worker!=null && worker.isAlive()?worker:start();
        var future = new FutureTask<byte[]>(() -> {
            var output=p.getOutputStream();
            output.write(AgentProtocol.mapper().writeValueAsBytes(Map.of("text",text,"speed",speed,"tone",tone)));
            output.write(10);
            output.flush();
            var input=new DataInputStream(p.getInputStream());
            int n=input.readInt();
            if(n<44 || n>SpeechProtocol.MAX_BYTES) throw new IOException();
            byte[] wav=new byte[n];
            input.readFully(wav);
            return wav;
        });
        Thread.ofVirtual().start(future);
        boolean done=false;
        try {
            byte[] wav=future.get(68,TimeUnit.SECONDS);
            done=true;
            return new TtsProvider.Audio(wav,AgentProtocol.mapper().createObjectNode()
                .put("local",true).put("engine","rvc22").put("tone",tone.name()));
        } catch(TimeoutException | ExecutionException e) {
            throw new IOException("RVC unavailable");
        } finally {
            if(!done) {future.cancel(true);close();}
        }
    }

    @Override public synchronized void close() {
        if(worker!=null) worker.destroyForcibly();
        worker=null;
    }
}
