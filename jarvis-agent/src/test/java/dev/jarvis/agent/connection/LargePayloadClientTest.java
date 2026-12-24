package dev.jarvis.agent.connection;

import com.sun.net.httpserver.HttpServer;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Descriptor;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class LargePayloadClientTest {
    private static final String CREDENTIAL = "b".repeat(43);
    private static final String REF = "pl_0123456789abcdef0123456789abcdef";

    @Test
    void uploadsSnapshotAndImageWithExactHeadersAndVerifiesServerDescriptor() throws Exception {
        var authSeen = new AtomicReference<String>();
        var shaSeen = new AtomicReference<String>();
        var hits = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(LargePayloadProtocol.PATH_PREFIX, exchange -> {
            hits.incrementAndGet();
            authSeen.set(exchange.getRequestHeaders().getFirst("Authorization"));
            shaSeen.set(exchange.getRequestHeaders().getFirst(LargePayloadProtocol.HEADER_SHA256));
            String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            byte[] received = exchange.getRequestBody().readAllBytes();
            String path = exchange.getRequestURI().getPath();
            String ref = path.substring(LargePayloadProtocol.PATH_PREFIX.length());
            Kind kind = contentType.startsWith("image/") ? Kind.IMAGE : Kind.SNAPSHOT;
            var desc = new Descriptor(ref, kind, contentType, received.length,
                    LargePayloadProtocol.sha256Hex(received), Instant.now().plusSeconds(60).toString());
            byte[] out = AgentProtocol.mapper().writeValueAsBytes(desc);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        try {
            var http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
            var client = new LargePayloadClient(http, server.getAddress().getPort());

            byte[] snap = "{\"items\":[1,2,3]}".getBytes(StandardCharsets.UTF_8);
            Descriptor d1 = client.upload(CREDENTIAL, REF, Kind.SNAPSHOT, "application/json", snap, () -> true);
            assertEquals(REF, d1.ref());
            assertEquals("Bearer " + CREDENTIAL, authSeen.get());
            assertEquals(LargePayloadProtocol.sha256Hex(snap), shaSeen.get());

            byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
            Descriptor d2 = client.upload(CREDENTIAL, REF, Kind.IMAGE, "image/png", png, () -> true);
            assertEquals(Kind.IMAGE, d2.kind());
            assertEquals(2, hits.get());

            // Pre-flight rejections must NOT hit the server
            assertThrows(LargePayloadClient.UploadException.class, () ->
                    client.upload(CREDENTIAL, "../bad", Kind.SNAPSHOT, "application/json", snap, () -> true));
            assertThrows(LargePayloadClient.UploadException.class, () ->
                    client.upload(CREDENTIAL, REF, Kind.SNAPSHOT, "application/json", new byte[LargePayloadProtocol.MAX_SNAPSHOT_BYTES + 1], () -> true));
            assertThrows(LargePayloadClient.UploadException.class, () ->
                    client.upload(CREDENTIAL, REF, Kind.SNAPSHOT, "image/png", snap, () -> true));
            assertThrows(LargePayloadClient.UploadException.class, () ->
                    client.upload(CREDENTIAL, REF, Kind.SNAPSHOT, "application/json", snap, () -> false));
            assertEquals(2, hits.get());
        } finally {
            server.stop(0);
        }
    }
}
