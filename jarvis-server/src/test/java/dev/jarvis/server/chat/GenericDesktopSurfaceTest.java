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
  assertTrue(NativeToolSchema.tools(Set.of("browser_open_url","open_file","youtube_media","uia_invoke","web_search")).isEmpty());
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
 /** 1135 a96fae8 "mở notepad": a blank Search window was read 40 times under two names. */
 @Test void alternatingReadsOfABlankWindowAreCounted()throws Exception{
  String blank="{\"status\":\"verified\",\"data\":{\"status\":\"OK\",\"app\":\"SearchHost\",\"refs\":[],\"candidates\":[]}}";
  var a=call("uia_snapshot","{\"app\":\"DESKTOP_SHELL\"}",blank);var b=call("uia_snapshot","{\"app\":\"SearchHost\"}",blank);
  var dark=call("window_vision_read","{}","{\"status\":\"verified\",\"data\":{\"status\":\"OCCLUDED\"}}");
  var useful=call("uia_snapshot","{}","{\"status\":\"verified\",\"data\":{\"status\":\"OK\",\"refs\":[{\"r\":\"u1\"}]}}");
  var described=call("window_vision_read","{}","{\"status\":\"verified\",\"data\":{\"status\":\"DESCRIBED\"}}");
  assertEquals(4,LoopCoordinator.blankReads(List.of(useful,a,b,dark,a)));
  assertEquals(0,LoopCoordinator.blankReads(List.of(a,b,useful)));assertEquals(0,LoopCoordinator.blankReads(List.of(a,described)));
  assertEquals(1,LoopCoordinator.blankReads(List.of(a,b,call("window_input_action","{}","{\"status\":\"unknown\"}"),a)));
 }
 @Test void aClosedAppIsNotReadForever()throws Exception{
  var edge=call("uia_snapshot","{\"app\":\"msedge\"}","{\"status\":\"verified\",\"data\":{\"status\":\"NOT_FOUND\",\"reason\":\"WINDOW_NOT_FOUND\"}}");
  var bar=call("uia_snapshot","{\"app\":\"DESKTOP_SHELL\"}","{\"status\":\"verified\",\"data\":{\"status\":\"OK\",\"refs\":[{\"r\":\"u1\"}]}}");
  var open=call("browser_open_in","{}","{\"status\":\"unknown\"}");
  assertEquals(3,LoopCoordinator.readsWhileClosed(List.of(edge,bar,edge,bar,edge,bar),"msedge"));
  assertEquals(0,LoopCoordinator.readsWhileClosed(List.of(edge,bar,edge),"notepad"));
  assertEquals(1,LoopCoordinator.readsWhileClosed(List.of(edge,edge,open,edge),"msedge"));
 }
 @Test void theSameTextIsNotTypedForever()throws Exception{
  var typed=call("window_input_action","{\"action\":\"type\",\"text\":\"abc\"}","{\"status\":\"unknown\",\"effectOccurred\":\"unknown\"}");
  var refused=call("window_input_action","{\"action\":\"type\",\"text\":\"abc\"}","{\"status\":\"failed\",\"effectOccurred\":false}");
  assertEquals(2,LoopCoordinator.timesTyped(List.of(typed,refused,typed),typed.arguments()));
  assertEquals(0,LoopCoordinator.timesTyped(List.of(typed),json.readTree("{\"action\":\"type\",\"text\":\"abd\"}")));
  assertEquals(0,LoopCoordinator.timesTyped(List.of(typed),json.readTree("{\"action\":\"hotkey\",\"text\":\"abc\"}")));
 }
}
