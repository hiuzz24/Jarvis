package dev.jarvis.server.chat;
import dev.jarvis.shared.protocol.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class ManagedMediaResultTest {
 final com.fasterxml.jackson.databind.ObjectMapper j=AgentProtocol.mapper();
 @Test void seekMustProveExactlyBoundTime(){
  var req=j.createObjectNode().put("tabId","01234567-0123-0123-0123-012345678901").put("url","https://www.youtube.com/watch?v=aqz-KE-bpKQ").put("action","seek_to");
  assertNull(ToolCatalog.arguments("youtube_media",req));
  req.put("positionSeconds",1234);
  assertNotNull(ToolCatalog.arguments("youtube_media",req));
  assertNull(NativeToolSchema.validationError("youtube_media",req));
  var out=j.createObjectNode().put("tabId",req.path("tabId").asText()).put("url",req.path("url").asText()).put("state","SEEKED_TO").put("positionMs",1234000).put("advancedMs",0);
  assertTrue(ToolCatalog.validManagedMediaResult(out,req));
  var result=j.createObjectNode().put("status","verified");result.set("data",out);
  var call=new LoopStore.Call("seek",1,"youtube_media",req,"fp","tab","DONE",null,result);
  assertEquals("Đã tua đến 20:34.",LoopCoordinator.mediaEffect(java.util.List.of(call)));
  assertFalse(ToolCatalog.validManagedMediaResult(out.put("positionMs",1235001),req));
  assertNull(LoopCoordinator.mediaEffect(java.util.List.of(call)));
  assertNull(ToolCatalog.arguments("youtube_media",req.put("positionSeconds",86401)));
  assertNull(ToolCatalog.arguments("youtube_media",req.put("action","mute").put("positionSeconds",23)));
 }
 @Test void managedMediaMustMatchTargetStateAndReadback(){
  var args=j.createObjectNode().put("tabId","01234567-0123-0123-0123-012345678901").put("url","https://www.youtube.com/watch?v=aqz-KE-bpKQ").put("action","play");
  var out=args.deepCopy();out.remove("action");out.put("state","PLAYING_VERIFIED").put("advancedMs",500).put("changed",true);
  assertTrue(ToolCatalog.validManagedMediaResult(out,args));assertFalse(ToolCatalog.validManagedMediaResult(out.deepCopy().put("advancedMs",0),args));
  assertFalse(ToolCatalog.validManagedMediaResult(out.deepCopy().put("tabId","01234567-0123-0123-0123-012345678902"),args));
  assertFalse(ToolCatalog.validManagedMediaResult(out.deepCopy().put("url","https://www.youtube.com/watch?v=abcdefghijk"),args));
  assertFalse(ToolCatalog.validManagedMediaResult(out.deepCopy().put("state","PAUSED_VERIFIED"),args));
  args.put("action","seek_forward_30");out.put("state","SEEKED_FORWARD").put("advancedMs",30000);assertTrue(ToolCatalog.validManagedMediaResult(out,args));
  assertFalse(ToolCatalog.validManagedMediaResult(out.deepCopy().put("advancedMs",60000),args));
 }
 @Test void optionalPlaybackReadbackMustAgreeWithClaimedState(){
  var args=j.createObjectNode().put("tabId","01234567-0123-0123-0123-012345678901").put("url","https://www.youtube.com/watch?v=YE7VzlLtp-4").put("action","resume");
  var out=args.deepCopy();out.remove("action");out.put("state","RESUMED_VERIFIED").put("advancedMs",400).put("paused",false).put("muted",true);
  assertTrue(ToolCatalog.validManagedMediaResult(out,args));assertFalse(ToolCatalog.validManagedMediaResult(out.deepCopy().put("paused",true),args));
  assertFalse(ToolCatalog.validOutput("youtube_media",out.deepCopy().put("muted","true")));
  args.put("action","mute");out.put("state","MUTED").put("advancedMs",0);assertTrue(ToolCatalog.validManagedMediaResult(out,args));
  assertFalse(ToolCatalog.validManagedMediaResult(out.deepCopy().put("muted",false),args));
 }
 @Test void strictNativeCatalogExposesManagedControlsWithinDeclaredFunctionLimit(){
  assertEquals(java.util.Set.of("surface_snapshot","surface_pointer","list_open_windows","uia_snapshot","window_vision_read","window_input_action","screen_annotate","open_application","browser_open_in"),java.util.stream.StreamSupport.stream(NativeToolSchema.tools(NativeToolSchema.PILOT).spliterator(),false).map(t->t.at("/function/name").asText()).collect(java.util.stream.Collectors.toSet()));assertFalse(NativeToolSchema.PILOT.contains("personal_tab"));
  assertNull(NativeToolSchema.validationError("youtube_media",j.createObjectNode().put("tabId","01234567-0123-0123-0123-012345678901").put("url","https://www.youtube.com/watch?v=aqz-KE-bpKQ").put("action","seek_back_30")));
 }
 @Test void isolatedDraftCannotSelectOtherAppsOrCallerControlledPaths(){
  var a=j.createObjectNode().put("appKey","vscode").put("mode","isolated_draft");assertNotNull(ToolCatalog.arguments("open_application",a));
  assertNull(ToolCatalog.arguments("open_application",a.deepCopy().put("appKey","notepad")));
  assertNull(ToolCatalog.arguments("open_application",a.deepCopy().put("path","C:/private.txt")));
 }
}
