package dev.jarvis.agent.tools;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MediaControlEvidenceTest {
    private final com.fasterxml.jackson.databind.ObjectMapper json=AgentProtocol.mapper();
    @Test void carriesIndependentPlaybackReadbackRatherThanLosingIt() {
        for (String action : new String[]{"pause", "resume", "stop"}) {
            String state = action.equals("pause")?"Paused":action.equals("resume")?"Playing":"Stopped";
            var payload=json.createObjectNode().put("verified",true).put("sent",true).put("playbackStatus",state);
            var out=MediaNowPlaying.controlResult(action,payload);
            assertTrue(ToolCatalog.verifiedMediaResult(out,json.createObjectNode().put("action",action)));
            assertFalse(ToolCatalog.verifiedMediaResult(out,json.createObjectNode().put("action","next")));
            assertEquals(state,out.path("playbackStatus").asText());
        }
    }
    @Test void keyReceiptOrContradictoryStateCannotBecomeVerified() {
        var key=json.createObjectNode().put("action","stop").put("sent",true);
        assertTrue(ToolCatalog.validOutput("media_control",key));
        assertFalse(ToolCatalog.verifiedMediaResult(key,json.createObjectNode().put("action","stop")));
        var fake=key.deepCopy().put("verified",true).put("playbackStatus","Playing");
        assertFalse(ToolCatalog.validOutput("media_control",fake));
        assertThrows(ToolFailure.class,()->MediaNowPlaying.controlResult("stop",fake));
        assertFalse(ToolCatalog.validOutput("media_control",key.deepCopy().put("action","arbitrary")));
    }
    @Test void unknownAndIdempotentReceiptsPreserveTheirMeaning() {
        var unknown=json.createObjectNode().put("verified",false).put("sent",true).put("playbackStatus","Playing");
        var out=MediaNowPlaying.controlResult("pause",unknown);
        assertTrue(out.path("sent").asBoolean());assertFalse(out.path("verified").asBoolean());
        var unchanged=json.createObjectNode().put("verified",true).put("sent",false).put("playbackStatus","Paused");
        assertFalse(MediaNowPlaying.controlResult("pause",unchanged).path("sent").asBoolean());
    }
    @Test void pausedAndStoppedMetadataAreValidWithoutPretendingTheyArePlaying() {
        for(String state:new String[]{"Paused","Stopped","Playing","None"}) {
            var value=json.createObjectNode().put("title","NEXA synthetic media").put("artist","").put("playbackStatus",state);
            assertTrue(ToolCatalog.validOutput("media_now_playing",value));
            assertFalse(ToolCatalog.validOutput("media_now_playing",value.deepCopy().put("unexpected","data")));
        }
        assertFalse(ToolCatalog.validOutput("media_now_playing",json.createObjectNode().put("title","").put("artist","").put("playbackStatus","BAD")));
    }
}
