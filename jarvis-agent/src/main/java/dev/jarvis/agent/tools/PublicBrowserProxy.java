package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** HTTPS CONNECT only. The proxy connects to the same address it validated, without a second DNS lookup. */
final class PublicBrowserProxy implements AutoCloseable {
    private static final int MAX_TUNNELS = 20;
    private final Semaphore capacity = new Semaphore(MAX_TUNNELS);
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final ServerSocket listener;
    private final AtomicReference<String> failure = new AtomicReference<>();

    PublicBrowserProxy() throws IOException {
        listener = new ServerSocket();
        listener.bind(new InetSocketAddress("127.0.0.1", 0));
        Thread.ofVirtual().name("jarvis-browser-proxy").start(this::accept);
    }

    String url() { return "http://127.0.0.1:" + listener.getLocalPort(); }

    String takeFailure() { return failure.getAndSet(null); }

    static InetAddress[] destinations(String url) throws IOException {
        if (!ToolCatalog.https(url)) throw new ToolFailure(Error.URL_BLOCKED);
        var candidates = Arrays.stream(InetAddress.getAllByName(URI.create(url).getHost()))
                .filter(Inet4Address.class::isInstance).toArray(InetAddress[]::new);
        if (candidates.length == 0 || Arrays.stream(candidates).anyMatch(address -> !publicAddress(address))) {
            throw new ToolFailure(Error.URL_BLOCKED);
        }
        return candidates;
    }

    static boolean publicAddress(InetAddress address) {
        if (!(address instanceof Inet4Address) || address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] bytes = address.getAddress();
        int a = bytes[0] & 255, b = bytes[1] & 255, c = bytes[2] & 255;
        return a > 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 192 && (b == 0 && (c == 0 || c == 2) || b == 88 && c == 99))
                && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                && !(a == 203 && b == 0 && c == 113);
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket client = listener.accept();
                if (!capacity.tryAcquire()) {
                    client.close();
                    continue;
                }
                sockets.add(client);
                if (listener.isClosed()) close(client);
                Thread.ofVirtual().start(() -> tunnel(client));
            } catch (IOException stopped) {
                return;
            }
        }
    }

    private void tunnel(Socket client) {
        try (client) {
            client.setSoTimeout(10_000);
            var input = new BufferedInputStream(client.getInputStream());
            String[] request = line(input, 1024).split(" ");
            int budget = 8192;
            String header;
            do {
                header = line(input, budget);
                budget -= header.length() + 2;
            } while (!header.isEmpty());
            if (request.length != 3 || !request[0].equals("CONNECT") || !request[1].matches("(?i)[a-z0-9.-]+:443")) {
                respond(client, "403 Forbidden");
                return;
            }
            InetAddress[] addresses;
            try {
                addresses = destinations("https://" + request[1]);
            } catch (IOException | ToolFailure blocked) {
                String reason = blocked instanceof ToolFailure ? "DESTINATION_BLOCKED" : "DNS_" + blocked.getClass().getSimpleName();
                String host = request[1].substring(0, request[1].length() - 4).toLowerCase(java.util.Locale.ROOT);
                if (youtubeResource(host)) {
                    String evidence = reason + " host=" + host;
                    failure.set(evidence);
                    System.err.println("JARVIS browser proxy " + evidence);
                }
                respond(client, "403 Forbidden");
                return;
            }
            try (Socket upstream = connectValidated(addresses)) {
                if (upstream == null) {
                    respond(client, "502 Bad Gateway");
                    return;
                }
                sockets.add(upstream);
                try {
                    if (listener.isClosed()) return;
                    upstream.setSoTimeout(30_000);
                    client.setSoTimeout(30_000);
                    respond(client, "200 Connection Established");
                    Thread.ofVirtual().start(() -> {
                        try {
                            input.transferTo(upstream.getOutputStream());
                        } catch (IOException closed) {
                            // Browser or proxy closed the tunnel.
                        } finally {
                            close(upstream);
                        }
                    });
                    upstream.getInputStream().transferTo(client.getOutputStream());
                } finally {
                    sockets.remove(upstream);
                }
            }
        } catch (IOException | IllegalArgumentException closed) {
            // Disconnects are normal and URL/header contents are never logged.
        } finally {
            sockets.remove(client);
            capacity.release();
        }
    }

    private static boolean youtubeResource(String host) {
        return host.equals("www.youtube.com") || host.endsWith(".googlevideo.com") || host.endsWith(".ytimg.com");
    }

    private Socket connectValidated(InetAddress[] addresses) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        String cause = "TIMEOUT";
        for (InetAddress address : addresses) {
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining <= 0 || listener.isClosed()) break;
            var upstream = new Socket();
            try {
                upstream.connect(new InetSocketAddress(address, 443), (int) Math.min(remaining, 2500));
                return upstream;
            } catch (IOException unavailable) {
                cause = unavailable.getClass().getSimpleName();
                close(upstream);
            }
        }
        failure.set("PROXY_CONNECT_" + cause);
        return null;
    }

    private static String line(BufferedInputStream input, int limit) throws IOException {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            int ch = input.read();
            if (ch == -1) throw new EOFException();
            if (ch == '\n') return result.toString().stripTrailing();
            if (ch < 32 && ch != '\r' && ch != '\t' || ch > 126) throw new IOException("Invalid header");
            result.append((char) ch);
        }
        throw new IOException("Browser proxy request exceeded header budget");
    }

    private static void respond(Socket client, String response) throws IOException {
        client.getOutputStream().write(("HTTP/1.1 " + response + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
    }

    private static void close(AutoCloseable resource) {
        try { resource.close(); } catch (Exception ignored) { }
    }

    @Override public void close() {
        close(listener);
        sockets.forEach(PublicBrowserProxy::close);
    }
}
