package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "JARVIS_TEST_DB_URL", matches = "jdbc:postgresql:.+")
class VisionReadbackIntegrationTest extends VisionIntegrationSupport {
    private static final String SCHEMA = "visread_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry r) {
        bindPostgres(r,SCHEMA);
    }

    // V06. An image scroll may move one uniquely focused document even if an
    // unrelated child also reported scroll support before it left the viewport.
    @Test void boundPixelScrollNeedsFreshMatchingFeedbackAndDoesNotVerifyTheGoal() throws Exception {
        String host=dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        var initial=uiaSnap("win_0000000000000a41","uia_0000000000000a41",
                "document","Index","u8","button","More","u41","edit","Find","u51")
                .put("pageHostHash",host).put("focus","MATCHED").put("offset",0);
        var document=(ObjectNode)initial.at("/refs/0");
        document.put("f",true).putArray("p").add("scroll");
        document.putObject("scroll").put("verticalPercent",18.618506795754982);
        var child=(ObjectNode)initial.at("/refs/1");
        child.withArray("p").add("scroll");
        child.putObject("scroll").put("verticalPercent",0);
        var editor=(ObjectNode)initial.at("/refs/2");
        editor.put("inDocument",true).putArray("p").add("value");
        UUID id=observedRun(initial);
        assertTrue(store.calls(id).getLast().result().at("/data/refs/2/inDocument").asBoolean());
        String bid="win_0000000000000a42",sid="uia_0000000000000a42";
        captureForPixelAction(id,bid,sid);
        var input=clickArgs(bid,sid,"u1").put("x",12).put("y",11)
                .put("action","scroll").put("text","down").put("steps",3);
        replyChain(input);
        loop.process(id);
        UUID scroll=currentReq(id);
        runDispatcherTick();
        var bound=history.get(OWNER,scroll).arguments();
        assertEquals(sid,bound.path("snapshot_id").asText());
        assertFalse(bound.has("inDocument"));
        answer(scroll,clickSentUnverified(bound).put("action","scroll").put("targetState","TRACKED")
                .put("transition","UNKNOWN"));
        UUID read=awaitAutoRead(id);
        assertTrue(NativeFeedback.latest(store.calls(id)).needsRead());
        runDispatcherTick();
        var next=uiaSnap("win_0000000000000a43","uia_0000000000000a43","document","Index","u9")
                .put("pageHostHash",host).put("focus","MATCHED").put("offset",0);
        var current=(ObjectNode)next.at("/refs/0");
        current.put("f",true).putArray("p").add("scroll");
        current.putObject("scroll").put("verticalPercent",37.237013591509964);
        next.putObject("reactionTo").put("snapshotId",sid).put("relation","FOREGROUND");
        answer(read,next);
        var calls=store.calls(id);
        assertEquals(1,calls.stream().filter(c->"window_input_action".equals(c.code())).count());
        assertEquals(1,dispatched(scroll).size());
        assertEquals(1,dispatched(read).size());
        assertEquals("EXPECTED",calls.getLast().result().path("transition").asText());
        assertFalse(NativeFeedback.latest(calls).needsRead());
        assertFalse(loop.projection(OWNER,conversation).goalVerified());
        assertFalse(loop.allows(scroll,OWNER,device,"window_input_action",bound));
        loop.cancel(id);
    }
}
