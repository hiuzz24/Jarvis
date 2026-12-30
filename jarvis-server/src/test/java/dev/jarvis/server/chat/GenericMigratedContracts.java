package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Assertions;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Migration fixtures only: no OS input, app scripts, live model or permission changes.
 * Each legacy safety oracle runs against generic proposals and real Coordinator validation.
 */
final class GenericMigratedContracts {
 static final String B="win_1111222233334444", S="uia_aaaabbbbccccdddd";
 static Phase11RealPathVerificationTest.Scenario scenario(){return new Phase11RealPathVerificationTest.Scenario();}
 static void propose(Phase11RealPathVerificationTest.Scenario s,String id,String code,ObjectNode args) throws Exception {
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(s.tc(id,code,args)),null,"tool_calls"));
  s.coordinator.process(s.runId);
 }
 static ObjectNode snapshot(Phase11RealPathVerificationTest.Scenario s,String status,String... labels){
  var out=s.json.createObjectNode().put("status",status).put("bindingId",status.equals("OK")?B:"").put("snapshotId",status.equals("OK")?S:"")
   .put("app","SyntheticSurface").put("title","Synthetic visible window").put("truncated",false);
  var refs=out.putArray("refs");
  if(status.equals("OK")){
   refs.addObject().put("r","u1").put("k","button").put("n",labels.length>0?labels[0]:"Control").putArray("p").add("invoke");
   refs.addObject().put("r","u2").put("k","edit").put("f",true).put("n",labels.length>1?labels[1]:"Text input").putArray("p").add("value");
  }
  out.putArray("candidates");return out;
 }
 static void read(Phase11RealPathVerificationTest.Scenario s,String id,String... labels)throws Exception{
  propose(s,id,"uia_snapshot",s.json.createObjectNode().put("app","SyntheticSurface"));
  var data=snapshot(s,"OK",labels);
  long readNumber=s.calls.stream().filter(c->c.code().equals("uia_snapshot")).count();
  if (readNumber>1) data.put("snapshotId","uia_%016x".formatted(readNumber));
  s.finishActive(ToolState.SUCCEEDED,data);s.coordinator.reconcile();
  var c=s.calls.getLast();assertEquals("verified",c.result().path("status").asText());assertFalse(c.result().path("effectOccurred").asBoolean());
  assertEquals(s.device+":uia",c.target());assertNotNull(LoopCoordinator.latestVerifiedUiaSnapshot(s.calls));
 }
 static ObjectNode inputArgs(Phase11RealPathVerificationTest.Scenario s,String action){
  String latest=s.calls.reversed().stream().filter(c->"uia_snapshot".equals(c.code()) && c.result()!=null
      && "verified".equals(c.result().path("status").asText())).map(c->c.result().at("/data/snapshotId").asText()).findFirst().orElse(S);
  return s.json.createObjectNode().put("binding_id",B).put("snapshot_id",latest).put("ref",action.equals("type")?"u2":"u1")
    .put("action",action).put("effect_class",action.equals("type")?"SUBMIT_OR_WRITE":"LOCAL_UI").put("text",action.equals("type")?"Synthetic query":"");
 }
 static void input(Phase11RealPathVerificationTest.Scenario s,String id,String action)throws Exception{
  propose(s,id,"window_input_action",inputArgs(s,action));
  assertEquals("WAITING_APPROVAL",s.runRef.get().state());
  var c=s.calls.getLast();assertNotNull(c.request());assertEquals(s.device+":uia",c.target());
  var view=s.toolViews.get(c.request());String permit=view.arguments().path("permit_id").asText();
  assertTrue(s.permits.isActiveFor(permit,s.owner,s.device,s.runId,id,s.device+":uia",s.runRef.get().epoch()));
 }
 static ObjectNode inputResult(Phase11RealPathVerificationTest.Scenario s,String action,String status){
  return s.json.createObjectNode().put("status",status).put("bindingId",B).put("snapshotId",s.calls.getLast().arguments().path("snapshot_id").asText(S)).put("ref",action.equals("type")?"u2":"u1")
   .put("action",action).put("effectClass",action.equals("type")?"SUBMIT_OR_WRITE":"LOCAL_UI")
   .put("effectOccurred",status.equals("VERIFIED")?"true":status.equals("UNKNOWN")?"unknown":"false")
   .put("verification",status.equals("VERIFIED")?"UIA_STATE_CHANGED":"NONE");
 }
 static void applied(Phase11RealPathVerificationTest.Scenario s,String action)throws Exception{
  var c=s.calls.getLast();String permit=s.toolViews.get(c.request()).arguments().path("permit_id").asText();
  s.finishActive(ToolState.SUCCEEDED,inputResult(s,action,"VERIFIED"));s.coordinator.reconcile();
  assertEquals("verified",s.calls.getLast().result().path("status").asText());assertTrue(s.calls.getLast().result().path("effectOccurred").asBoolean());
  assertFalse(s.permits.isActiveFor(permit,s.owner,s.device,s.runId,c.id(),s.device+":uia",s.runRef.get().epoch()));
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(s.calls),"A mutation consumes all old refs");
 }
 static void answer(Phase11RealPathVerificationTest.Scenario s,String text)throws Exception{
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(text,List.of(),null,"stop"));s.coordinator.process(s.runId);
 }
 static void completed(Phase11RealPathVerificationTest.Scenario s,String text)throws Exception{
  answer(s,text);assertEquals("COMPLETED",s.runRef.get().state());verify(s.chats).message(eq(s.runId),eq(s.conversation),eq("REPLY"),contains(text));
 }
 static void readAndMutationEffects()throws Exception{
  var read=scenario();read(read,"disk","Ổ D: 173,3 GiB trống / 293,0 GiB");
  completed(read,"Cửa sổ đang hiển thị ổ D còn 173,3 GiB trống.");
  var vol=scenario();read(vol,"before","Âm lượng 50%");input(vol,"volume","click");applied(vol,"click");
  read(vol,"after","Âm lượng 30%");completed(vol,"Giá trị âm lượng đang hiển thị là 30%.");
 }
 static void scopedMultiStep()throws Exception{
  var s=scenario();read(s,"roots","Tài liệu");input(s,"find","type");applied(s,"type");read(s,"files","bao_cao.txt");
  completed(s,"Cửa sổ Tài liệu đang hiển thị bao_cao.txt.");
  assertTrue(s.calls.stream().allMatch(c->c.target().equals(s.device+":uia")));
  verify(s.store,atLeastOnce()).acquireTarget(argThat(r->r.id().equals(s.runId)&&r.owner().equals(s.owner)&&r.device().equals(s.device)),eq(s.device+":uia"));
 }
 static void approvalAndMalformedOutput()throws Exception{
  var s=scenario();read(s,"observe");input(s,"high","click");
  verify(s.chats,atLeastOnce()).state(any(),eq(ChatStore.State.WAITING_TOOL),any(),any());
  var bad=scenario();propose(bad,"invalid","uia_snapshot",bad.json.createObjectNode().put("app","SyntheticSurface"));
  bad.finishActive(ToolState.SUCCEEDED,bad.json.createObjectNode().put("status","OK"));bad.coordinator.reconcile();
  assertEquals("QUEUED",bad.runRef.get().state());
  assertEquals("RESULT_UNVERIFIED",bad.calls.getLast().result().path("code").asText());
  assertFalse(bad.calls.getLast().result().has("data"));assertEquals(1,bad.toolViews.size());
 }
 static void guidedHelp()throws Exception{
  var s=scenario();answer(s,"Hướng dẫn tổng quát:\n1. Mở phần cài đặt phù hợp.\n2. Kiểm tra lựa chọn trước khi đổi.");
  assertEquals("GUIDED_HELP",s.runRef.get().state());assertTrue(s.calls.isEmpty());
  var observed=scenario();read(observed,"guide","Phần cài đặt đang hiển thị");
  answer(observed,"Hướng dẫn tổng quát:\n1. Kiểm tra phần cài đặt đang hiển thị.\n2. Chỉ tiếp tục sau khi xác nhận.");
  assertEquals("GUIDED_HELP",observed.runRef.get().state());
  assertTrue(observed.calls.stream().allMatch(c->c.code().equals("uia_snapshot")));
 }
 static void privacyAndResume()throws Exception{
  for(String status:List.of("PRIVATE","UAC_SECURE_DESKTOP")){
   var s=scenario();
   when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
     s.tc("one","uia_snapshot",s.json.createObjectNode().put("app","SyntheticSurface")),
     s.tc("two","uia_snapshot",s.json.createObjectNode().put("app","OtherSurface"))),null,"tool_calls"));
   s.coordinator.process(s.runId);s.finishActive(ToolState.SUCCEEDED,snapshot(s,status));s.coordinator.reconcile();
   assertEquals("WAITING_USER",s.runRef.get().state());assertEquals(status,s.runRef.get().handoffReason());
   assertEquals("NOT_EXECUTED",s.calls.getLast().result().path("code").asText());assertNull(s.calls.getLast().request());
   verify(s.provider,times(1)).requestNative(anyList(),anySet());
   if(status.equals("PRIVATE"))verify(s.chats).controlReply(any(),contains("không nhập mật khẩu hay OTP"));
   else verify(s.chats).controlReply(any(),contains("UAC"));
   var resumed=scenario();var r=resumed.runRef.get();
   resumed.runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),r.requests(),r.calls(),r.deadline(),
      r.tools(),r.repairs(),r.stop(),r.promptVersion(),r.schemaVersion(),status,0,UUID.randomUUID()));
   answer(resumed,"Đã hoàn tất đăng nhập.");
   assertNoPrematureAnswer(resumed,"NATIVE_OBSERVATION_REQUIRED");
   answer(resumed,"Đã hoàn tất đăng nhập.");
   assertEquals("FAILED",resumed.runRef.get().state());assertTrue(resumed.toolViews.isEmpty());
   var fresh=scenario();var f=fresh.runRef.get();
   fresh.runRef.set(new LoopStore.Run(f.id(),f.owner(),f.device(),f.state(),f.revision(),f.epoch(),f.requests(),f.calls(),f.deadline(),
      f.tools(),f.repairs(),f.stop(),f.promptVersion(),f.schemaVersion(),status,0,s.runId));
   read(fresh,"fresh","Trang làm việc");completed(fresh,"Cửa sổ hiện hiển thị trang làm việc.");
  }
 }
 static void denialStopsBatch()throws Exception{GenericDesktopBoundaryTest.denialStopsGenericBatch();}
 static void waitingUserStopsBatch()throws Exception{privacyAndResume();}
 static void freshRefsAcrossActions()throws Exception{
  var s=scenario();read(s,"first");input(s,"type","type");applied(s,"type");
  read(s,"new","Synthetic query");
  assertNotEquals(S,s.calls.getLast().result().at("/data/snapshotId").asText());
  input(s,"click","click");applied(s,"click");
  read(s,"result","Hà Nội");completed(s,"Cửa sổ đang hiển thị kết quả Hà Nội.");
  assertEquals(2,s.calls.stream().filter(c->c.code().equals("window_input_action")).count());
 }
 static void staleRefs(boolean withSnapshot)throws Exception{
  var s=scenario();if(withSnapshot)read(s,"before");
  var args=inputArgs(s,"click");args.put("snapshot_id","uia_0000000000000000");
  propose(s,"stale","window_input_action",args);
  assertEquals("QUEUED",s.runRef.get().state());
  var receipt=s.calls.getLast().result();assertFalse(receipt.path("effectOccurred").asBoolean());assertTrue(receipt.path("retryable").asBoolean());
  assertNull(s.calls.getLast().request());
  verify(s.requests,never()).propose(any(),any(),any(),eq("window_input_action"),any(),any(),any());
 }
 static void observedFactsNeverFabricated()throws Exception{
  var s=scenario();read(s,"facts","Thời gian hoạt động: 2 giờ 21 phút");completed(s,"Cửa sổ đang hiển thị thời gian hoạt động 2 giờ 21 phút.");
  var absent=scenario();read(absent,"facts","Không có dữ liệu thời gian hoạt động");
  answer(absent,"");assertNoPrematureAnswer(absent,"EMPTY_REPLY");
  answer(absent,"");assertTrue(NativeRecovery.report(absent.runRef.get()));
  assertEquals(1,absent.toolViews.size());
 }
 static void verifiedClick()throws Exception{
  var s=scenario();read(s,"observe","Control");input(s,"click","click");applied(s,"click");read(s,"after","Giá trị 7");
  completed(s,"Giá trị đang hiển thị là 7.");
 }
 static void mediaTitle()throws Exception{
  var s=scenario();read(s,"title","Lo-Fi Beats Live · Lofi Girl");
  completed(s,"Cửa sổ đang hiển thị Lo-Fi Beats Live · Lofi Girl; chưa xác minh tab khác.");
  assertTrue(s.calls.stream().noneMatch(c->c.code().equals("window_input_action")));
  assertTrue(s.calls.stream().allMatch(c->!c.result().path("effectOccurred").asBoolean()));
 }
 static void permissionsDeniedAndFailure()throws Exception{
  for(var state:List.of(ToolState.DENIED,ToolState.FAILED)){
   var s=scenario();propose(s,"read","uia_snapshot",s.json.createObjectNode().put("app","SyntheticSurface"));
   s.finishActive(state,null);s.coordinator.reconcile();
   assertEquals(state==ToolState.DENIED?"FAILED":"QUEUED",s.runRef.get().state());
   assertNotEquals("verified",s.calls.getFirst().result().path("status").asText());assertEquals(1,s.toolViews.size());
   verify(s.provider,times(1)).requestNative(anyList(),anySet());
  }
  var s=scenario();var row=s.chats.find(s.runId).orElseThrow();
  when(s.requests.validateProposal(eq(s.owner),eq(s.device),anyString(),any())).thenReturn("TOOL_DENIED");
  s.coordinator.create(row);
  verify(s.store).create(eq(row),eq(Set.of()),anyString(),isNull(),eq(0),isNull());
  assertTrue(NativeToolSchema.tools(Set.of("media_now_playing","media_control")).isEmpty());
 }
 static void missingMediaAndAmbiguity()throws Exception{
  var s=scenario();read(s,"empty","Chưa có tiêu đề hiển thị");completed(s,"Chưa thấy tiêu đề; điều đó không chứng minh tab đã đóng.");
  var ambiguous=scenario();answer(ambiguous,"Bạn muốn kiểm tra cửa sổ nào trong các cửa sổ đang mở?");
  assertEquals("WAITING_USER",ambiguous.runRef.get().state());assertEquals("CLARIFICATION",ambiguous.runRef.get().handoffReason());assertTrue(ambiguous.calls.isEmpty());
 }
 static void mediaTransitions()throws Exception{
  for(String state:List.of("Đang dừng","Đang phát","Đang tạm dừng")){
   var s=scenario();read(s,"before","Trạng thái trước");input(s,"control","click");applied(s,"click");
   read(s,"after",state);completed(s,"Trạng thái đang hiển thị: "+state+".");
   assertTrue(s.calls.get(1).result().path("effectOccurred").asBoolean());
  }
 }
 static void pausedTitle()throws Exception{
  var s=scenario();read(s,"paused","NEXA Fixture Video · Đang tạm dừng");
  completed(s,"NEXA Fixture Video đang tạm dừng; chưa xác minh tab khác.");
  assertFalse(s.calls.getFirst().result().path("effectOccurred").asBoolean());
 }
 // Historical, verified source receipts remain readable. No retired tool is proposed or executed.
 static void savedSources(Phase11RealPathVerificationTest.Scenario s,boolean empty){
  var data=s.json.createObjectNode().put("retrievedAt","2026-12-01T00:00:00Z");var refs=data.putArray("results");
  if(!empty){
   refs.addObject().put("sourceId","S1").put("url","https://openjdk.org/projects/jdk/21/").put("title","JDK 21").put("snippet","Virtual threads");
   refs.addObject().put("sourceId","S2").put("url","https://dev.java/learn/").put("title","Dev.java").put("snippet","Pattern matching");
  }
  var receipt=s.json.createObjectNode().put("status","verified");receipt.set("data",data);
  s.calls.add(new LoopStore.Call("saved-sources",0,"web_search",s.json.createObjectNode(),"saved","history","FINAL",null,receipt));
 }
 static void citationPositive()throws Exception{
  var s=scenario();savedSources(s,false);read(s,"visible","Tài liệu đang xem");
  answer(s,"Nguồn đã lưu trước đây mô tả Virtual Threads [S1] và Pattern Matching [S2].");
  assertEquals("COMPLETED",s.runRef.get().state());
  verify(s.chats).message(eq(s.runId),eq(s.conversation),eq("REPLY"),contains("https://openjdk.org/projects/jdk/21/"));
  verify(s.chats).message(eq(s.runId),eq(s.conversation),eq("REPLY"),contains("https://dev.java/learn/"));
  verify(s.requests,never()).propose(any(),any(),any(),eq("web_search"),any(),any(),any());
 }
 static void citationForgery()throws Exception{
  for(String text:List.of("Theo [S9], tính năng đã ra mắt.","Xem https://evil.example.org/fabricated.")){
   var s=scenario();savedSources(s,false);read(s,"visible");
   answer(s,text);assertNoPrematureAnswer(s,"NATIVE_CITATION_INVALID");
   answer(s,text);assertEquals("FAILED",s.runRef.get().state());
   verify(s.chats,never()).state(any(),eq(ChatStore.State.SUCCEEDED),any(),any());
   verify(s.chats,never()).controlReply(any(),contains(text));
  }
 }
 static void citationEmpty()throws Exception{
  var s=scenario();savedSources(s,true);read(s,"visible","Không có nguồn đã lưu");
  completed(s,"Chưa có nguồn đã xác minh để trích dẫn.");
  var forged=scenario();savedSources(forged,true);read(forged,"visible");
  String text="Thông tin này có trong [S1].";
  answer(forged,text);assertNoPrematureAnswer(forged,"NATIVE_CITATION_INVALID");
  answer(forged,text);assertEquals("FAILED",forged.runRef.get().state());
  verify(forged.chats,never()).controlReply(any(),contains(text));
 }
 static void conflictsAndOversize()throws Exception{
  var s=scenario();savedSources(s,false);read(s,"visible");
  completed(s,"Các nguồn đã lưu có nội dung khác nhau [S1] [S2].");
  var huge=scenario();propose(huge,"large","uia_snapshot",huge.json.createObjectNode().put("app","SyntheticSurface"));
  var out=snapshot(huge,"OK");out.put("title","x".repeat(ToolCatalog.MAX_UIA_SNAPSHOT_BYTES+1));
  huge.finishActive(ToolState.SUCCEEDED,out);huge.coordinator.reconcile();
  assertEquals("QUEUED",huge.runRef.get().state());assertEquals("RESULT_FILTERED",huge.calls.getLast().result().path("code").asText());
  assertFalse(huge.calls.getLast().result().has("data"));
 }
 static void assertNoPrematureAnswer(Phase11RealPathVerificationTest.Scenario s,String code){
  assertEquals("QUEUED",s.runRef.get().state());
  assertEquals(code,NativeRecovery.latest(s.runRef.get()).code());
  verify(s.chats,never()).state(any(),eq(ChatStore.State.SUCCEEDED),any(),any());
  verify(s.chats,never()).controlReply(any(),any());
 }
 private GenericMigratedContracts(){}
}
