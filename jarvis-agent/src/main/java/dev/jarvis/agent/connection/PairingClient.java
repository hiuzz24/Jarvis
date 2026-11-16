package dev.jarvis.agent.connection;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.AgentProtocol.PairRequest;
import dev.jarvis.shared.protocol.AgentProtocol.PairResponse;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

public final class PairingClient {

    private final URI pairUrl;
    private final HttpClient http;

    public PairingClient(HttpClient http, int port) {
        this.http = http;
        this.pairUrl = URI.create("http://127.0.0.1:" + port + "/api/v1/agent/pair");
    }

    public String pair(String deviceName) throws IOException, InterruptedException {
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        var json = AgentProtocol.mapper();
        while (true) {
            String code = readCode(input);
            if (code == null || code.isBlank()) {
                return null;
            }
            var request = HttpRequest.newBuilder(pairUrl)
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(new PairRequest(code, deviceName))))
                    .build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 201) {
                var result = json.readValue(response.body(), PairResponse.class);
                if (result.deviceId() == null || result.credential() == null
                        || !result.credential().matches("[A-Za-z0-9_-]{43}")) {
                    throw new IOException("Invalid pairing response");
                }
                System.out.println("Pairing complete.");
                return result.credential();
            }
            if (response.statusCode() != 401) {
                System.out.println(response.statusCode() == 429
                        ? "Too many pairing attempts. Wait one minute before restarting."
                        : "Pairing request failed. Verify the NEXA server is running.");
                return null;
            }
            System.out.println("Pairing code is invalid or expired. Generate a new code or press Enter to exit.");
        }
    }

    private static String readCode(BufferedReader input) throws IOException {
        var console = System.console();
        if (console != null) {
            char[] code = console.readPassword("Pairing code: ");
            if (code == null) {
                return null;
            }
            try {
                return new String(code);
            } finally {
                Arrays.fill(code, '\0');
            }
        }
        System.out.println("Pairing code:");
        return input.readLine();
    }
}
