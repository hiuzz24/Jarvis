package dev.jarvis.server.security;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Set;

public final class LocalRequests {

    private static final Set<String> HOSTS = Set.of("127.0.0.1", "localhost", "::1", "[::1]");

    private LocalRequests() {
    }

    public static boolean isLoopback(HttpServletRequest request) {
        try {
            return HOSTS.contains(request.getServerName().toLowerCase(java.util.Locale.ROOT))
                    && InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
        } catch (UnknownHostException exception) {
            return false;
        }
    }
}
