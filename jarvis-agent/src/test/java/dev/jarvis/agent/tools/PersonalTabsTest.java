package dev.jarvis.agent.tools;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class PersonalTabsTest {
    final SecretKeySpec key=new SecretKeySpec(new byte[32],"AES");
    final HttpClient http=HttpClient.newHttpClient();
    final com.fasterxml.jackson.databind.ObjectMapper json=AgentProtocol.mapper();
    final Map<String,String> args=Map.of("action","pause","browser","brave");

    HttpResponse<byte[]> post(PersonalTabs bridge,byte[] bytes,String origin) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+bridge.port()+"/v1/brave"))
            .header("Origin",origin).POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build(),HttpResponse.BodyHandlers.ofByteArray());
    }
    com.fasterxml.jackson.databind.JsonNode call(PersonalTabs bridge,String kind,String id) throws Exception {
        var nonce=UUID.randomUUID().toString();
        var data=json.createObjectNode().put("time",System.currentTimeMillis()).put("nonce",nonce)
                .put("kind",kind).put("id",id).put("state","verified");
        var wire=PersonalTabs.crypt(Cipher.ENCRYPT_MODE,key,"request:brave",json.writeValueAsBytes(data));
        String origin="chrome-extension://"+"a".repeat(32);
        assertEquals(403,post(bridge,wire,"https://example.com").statusCode());
        var result=post(bridge,wire,origin);
        assertEquals(200,result.statusCode());
        assertEquals(403,post(bridge,wire,origin).statusCode());
        wire[14]^=1;
        assertEquals(403,post(bridge,wire,origin).statusCode());
        return json.readTree(PersonalTabs.crypt(Cipher.DECRYPT_MODE,key,"reply:brave:"+nonce,result.body()));
    }
    @Test void onlyOneApprovedDispatchAndAuthenticatedReceipt() throws Exception {
        try(var bridge=new PersonalTabs(Map.of("brave",key),0,()->true);
            var worker=Executors.newVirtualThreadPerTaskExecutor()){
            var result=worker.submit(()->bridge.execute(args,()->true));
            assertTrue(bridge.connectedBrowsers().isEmpty());
            var job=call(bridge,"poll","");
            assertEquals(List.of("brave"),bridge.connectedBrowsers());
            assertEquals("pause",job.at("/args/action").asText());
            String id=job.path("id").asText();
            assertTrue(call(bridge,"ready","wrong").isEmpty());
            assertTrue(call(bridge,"ready",id).has("until"));
            assertTrue(call(bridge,"ready",id).isEmpty());
            call(bridge,"result",id);
            call(bridge,"disconnect","");
            assertTrue(bridge.connectedBrowsers().isEmpty());
            assertEquals("verified",result.get(2,TimeUnit.SECONDS).path("state").asText());
        }
    }
    @Test void lockedDisconnectedCancelledAndUnpairedFailClosed() {
        try(var bridge=new PersonalTabs(Map.of("brave",key),0,()->false)){
            assertEquals(Error.ACCESS_DENIED,assertThrows(ToolFailure.class,()->bridge.execute(args,()->true)).code);
            assertEquals(Error.CANCELLED,assertThrows(ToolFailure.class,()->bridge.execute(args,()->false)).code);
            assertEquals(Error.BROWSER_UNAVAILABLE,assertThrows(ToolFailure.class,
                ()->bridge.execute(Map.of("action","pause","browser","edge"),()->true)).code);
        }
    }

    com.fasterxml.jackson.databind.JsonNode callWithPayload(PersonalTabs bridge, String kind, String id, String state,
                                                            com.fasterxml.jackson.databind.JsonNode payload, Integer tabId) throws Exception {
        var nonce = UUID.randomUUID().toString();
        var data = json.createObjectNode().put("time", System.currentTimeMillis()).put("nonce", nonce)
                .put("kind", kind).put("id", id).put("state", state);
        if (payload != null) data.set("data", payload);
        if (tabId != null) data.put("tabId", tabId);
        var wire = PersonalTabs.crypt(Cipher.ENCRYPT_MODE, key, "request:brave", json.writeValueAsBytes(data));
        String origin = "chrome-extension://" + "a".repeat(32);
        var result = post(bridge, wire, origin);
        assertEquals(200, result.statusCode());
        return json.readTree(PersonalTabs.crypt(Cipher.DECRYPT_MODE, key, "reply:brave:" + nonce, result.body()));
    }

    @Test void browserPrimitivesSupport3500ByteSnapshotCacheDocumentIdAndFailClosedOnStaleSnapshot() throws Exception {
        try (var bridge = new PersonalTabs(Map.of("brave", key), 0, () -> true);
             var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            // Unknown snapshot_id fails closed immediately without hitting extension
            assertEquals(Error.TARGET_CLOSED, assertThrows(ToolFailure.class,
                    () -> bridge.executePrimitive("browser_click",
                            Map.of("browser", "brave", "snapshot_id", "snap_unknown123", "ref", "e1"), () -> true)).code);

            // Snapshot payload ~3100 bytes (> 2048 B old limit, <= 3584 B)
            var snapData = json.createObjectNode()
                    .put("browser", "brave").put("status", "OK")
                    .put("snapshotId", "snap_1234567890ab").put("documentId", "DOC_ABCDEF123456")
                    .put("urlHost", "vi.wikipedia.org").put("title", "Wikipedia").put("truncated", false);
            var refs = snapData.putArray("refs");
            for (int i = 1; i <= 36; i++) {
                refs.addObject().put("r", "e" + i).put("k", i == 1 ? "input" : "link")
                        .put("n", "Liên kết số " + i + " trên trang Wikipedia tiếng Việt");
            }
            int snapBytes = json.writeValueAsBytes(snapData).length;
            assertTrue(snapBytes > 2100 && snapBytes <= 3584, "Snapshot bytes: " + snapBytes);

            var snapFuture = worker.submit(() -> bridge.executePrimitive("browser_snapshot", Map.of("browser", "brave"), () -> true));
            var job1 = callWithPayload(bridge, "poll", "", "verified", null, null);
            assertEquals("browser_snapshot", job1.at("/args/_tool").asText());
            String id1 = job1.path("id").asText();
            assertTrue(callWithPayload(bridge, "ready", id1, "verified", null, null).has("until"));
            callWithPayload(bridge, "result", id1, "verified", snapData, 42);
            var snapResult = snapFuture.get(2, TimeUnit.SECONDS);
            assertEquals("snap_1234567890ab", snapResult.path("snapshotId").asText());

            // Click uses cached tabId=42 and documentId=DOC_ABCDEF123456
            var clickFuture = worker.submit(() -> bridge.executePrimitive("browser_click",
                    Map.of("browser", "brave", "snapshot_id", "snap_1234567890ab", "ref", "e2"), () -> true));
            var job2 = callWithPayload(bridge, "poll", "", "verified", null, null);
            assertEquals("browser_click", job2.at("/args/_tool").asText());
            assertEquals("42", job2.at("/args/_tabId").asText());
            assertEquals("DOC_ABCDEF123456", job2.at("/args/_documentId").asText());
            String id2 = job2.path("id").asText();
            assertTrue(callWithPayload(bridge, "ready", id2, "verified", null, null).has("until"));
            var clickOut = json.createObjectNode()
                    .put("browser", "brave").put("status", "VERIFIED")
                    .put("snapshotId", "snap_1234567890ab").put("documentId", "DOC_ABCDEF123456")
                    .put("ref", "e2").put("navigated", true);
            callWithPayload(bridge, "result", id2, "verified", clickOut, 42);
            assertTrue(clickFuture.get(2, TimeUnit.SECONDS).path("navigated").asBoolean());

            // After navigation, old snapshot_id is invalidated and fails closed
            assertEquals(Error.TARGET_CLOSED, assertThrows(ToolFailure.class,
                    () -> bridge.executePrimitive("browser_type",
                            Map.of("browser", "brave", "snapshot_id", "snap_1234567890ab", "ref", "e1", "text", "x"), () -> true)).code);
        }
    }
}
