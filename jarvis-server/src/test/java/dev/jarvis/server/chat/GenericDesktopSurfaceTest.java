package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.DesktopInteractionPolicy;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class GenericDesktopSurfaceTest {
 private final ObjectMapper json=new ObjectMapper();
 @Test void advertisedToolsAreExactlyGenericAuthorizedPrimitives(){
  var names=new TreeSet<String>();NativeToolSchema.tools(NativeToolSchema.PILOT).forEach(t->names.add(t.at("/function/name").asText()));
  assertEquals(new TreeSet<>(DesktopInteractionPolicy.TOOLS),names);
  assertTrue(NativeToolSchema.tools(Set.of("open_application","browser_open_in","youtube_media","uia_invoke","web_search")).isEmpty());
  assertEquals(1,NativeToolSchema.tools(Set.of("uia_snapshot")).size());
 }
 @Test void noPermissionIsInventedByTheGenericProjection(){assertTrue(NativeToolSchema.tools(Set.of()).isEmpty());assertFalse(DesktopInteractionPolicy.allows(null));assertFalse(DesktopInteractionPolicy.allows("arbitrary_new_plugin"));}
 private LoopStore.Call call(String code,String args,String receipt)throws Exception{return new LoopStore.Call(UUID.randomUUID().toString(),0,code,json.readTree(args),"x","", "FINAL",UUID.randomUUID(),json.readTree(receipt));}
 @Test void everyDispatchedInputConsumesTheSnapshotEvenWhenVerified()throws Exception{
  var snap=call("uia_snapshot","{}","{\"status\":\"verified\",\"data\":{\"status\":\"OK\",\"bindingId\":\"window\",\"snapshotId\":\"snapshot\"}}");
  assertNotNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snap)));
  for(var action:List.of("click","type","hotkey","scroll")){
   var input=call("window_input_action","{\"action\":\""+action+"\",\"text\":\"Ctrl+A\"}","{\"status\":\"verified\",\"verifiedEffect\":\"TEXT_TYPED\"}");
   assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snap,input)),action);
   assertNotNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snap,input,snap)));
  }
 }
}
