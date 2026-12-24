package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
class GenericBackgroundBoundaryTest {
 @Test void productionBackgroundNeverInvokesAHiddenPatternOrElevatesToDrive() throws Exception {
  var controller=new NexaCursorController(null,null,null);
  var result=controller.executeByMode(Map.of("execution_mode","BACKGROUND","binding_id","win_0123456789abcdef",
    "snapshot_id","uia_0123456789abcdef","ref","u1","action","click","effect_class","LOCAL_UI","permit_id","inp_11111111111111111111111111111111"),()->true,()->true);
  assertEquals("BACKGROUND_UNSUPPORTED",result.path("status").asText());
  assertEquals("REQUIRES_DRIVE_MODE",result.path("reason").asText());
  assertEquals("false",result.path("effectOccurred").asText());
 }
}
