package dev.jarvis.agent.tools;

import java.util.HashMap;
import java.util.Map;
import java.util.Scanner;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.spec.SecretKeySpec;

/** Disposable loopback Agent. No desktop vault, server, owner session or model. */
public final class PlayingBridge {
    public static void main(String[] args) throws Exception {
        var vault = new HashMap<String, SecretKeySpec>();
        var answers = new LinkedBlockingQueue<String>();
        var pairing = new BrowserPairing((browser, code) -> {
            System.out.println("confirm");
            try {
                return code.equals(answers.poll(8, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }, (browser, key) -> vault.put(browser, new SecretKeySpec(key, "AES")));
        try (var tabs = new PersonalTabs(vault, 0, () -> true, pairing);
             var input = new Scanner(System.in)) {
            if (tabs.port() <= 0) throw new IllegalStateException("loopback");
            System.out.println(tabs.port());
            AtomicBoolean permit = new AtomicBoolean(false);
            while (input.hasNextLine()) {
                String action = input.nextLine();
                if (action.matches("[A-F0-9]{8}")) {
                    answers.add(action);
                } else if (action.equals("revoke")) {
                    permit.set(false);
                } else {
                    if (!action.matches("focus_playing(_youtube)?|pause|resume|speed_up|speed_down|quieter|louder|focus|pin|unpin|mute|unmute"))
                        throw new IllegalArgumentException("fixture action");
                    var allowed = new AtomicBoolean(true);
                    permit = allowed;
                    var job = new HashMap<>(Map.of("browser", args[0], "action", action));
                    if (action.matches("focus|pin|unpin|mute|unmute")) job.put("query", "Alpha");
                    Thread.startVirtualThread(() -> {
                        try {
                            var result = tabs.execute(job, allowed::get);
                            System.out.println(args.length > 1 && "--server".equals(args[1])
                                    ? result.toString() : result.path("state").asText());
                        } catch (ToolFailure failure) {
                            System.out.println(failure.code);
                        } catch (Exception failure) {
                            System.out.println("fixture-error");
                        }
                    });
                }
            }
        }
    }
}
