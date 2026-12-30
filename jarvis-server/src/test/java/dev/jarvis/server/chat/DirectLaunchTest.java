package dev.jarvis.server.chat;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
/** Opening an installed app or a public web page directly (Owner approval 2026-12-26). No cloud, nothing is started. */
class DirectLaunchTest {
 private static final String ID="a".repeat(64),PRINT="b".repeat(64);
 private final Phase11RealPathVerificationTest.Scenario s=new Phase11RealPathVerificationTest.Scenario();
 private final ApplicationCatalog catalog=mock(ApplicationCatalog.class);
 private final ExecutionModeRegistry modes=mock(ExecutionModeRegistry.class);
 private long readAgeMillis=8_000;
 @BeforeEach void launchesOffered() {
  when(s.store.addressReadAgeMillis(eq(s.runId),any(UUID.class))).thenAnswer(i->Optional.of(readAgeMillis));
  var r=s.runRef.get();
  s.runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),r.requests(),r.calls(),r.deadline(),
    Set.of("uia_snapshot","open_application","browser_open_in"),r.repairs(),r.stop(),r.promptVersion(),r.schemaVersion()));
  when(modes.get(any())).thenReturn("DRIVE");s.coordinator.executionModeRegistry(modes);s.coordinator.applicationCatalog(catalog);
 }
 private void model(String tool,String... args)throws Exception {
  var a=s.json.createObjectNode();for(int i=0;i<args.length;i+=2)a.put(args[i],args[i+1]);
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(s.tc(s.calls.isEmpty()?"launch":"next"+s.calls.size(),tool,a)),null,"tool_calls"));
  s.coordinator.process(s.runId);
 }
 private static ApplicationProtocol.Entry app(){return new ApplicationProtocol.Entry(ID,"Calculator","","Microsoft.WindowsCalculator_8wekyb3d8bbwe!App","AUMID","PACKAGED_REGISTRATION",PRINT,true,false,"","");}
 @Test void theModelNamesTheAppAndTheServerBindsTheExactProgram()throws Exception {
  when(catalog.resolveInstalled(s.owner,s.device,"Calculator")).thenReturn(app());
  model("open_application","appKey","Calculator","goal_check","open");
  assertEquals(s.json.createObjectNode().put("applicationId",ID).put("fingerprint",PRINT),s.calls.getFirst().arguments());
  s.finishActive(ToolState.SUCCEEDED,s.json.createObjectNode().put("applicationId",ID).put("name","Calculator").put("started",true).put("processId",7).put("windowVerified",true));
  s.coordinator.reconcile();
  assertEquals("verified",s.calls.getFirst().result().path("status").asText());assertEquals("QUEUED",s.runRef.get().state());
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Đã mở Máy tính.",List.of(),null,"stop"));
  s.coordinator.process(s.runId);
  assertEquals("COMPLETED",s.runRef.get().state());verify(s.provider,times(2)).requestNative(anyList(),anySet());
  assertEquals("Đã mở Calculator và xác nhận cửa sổ đang hiển thị.",LoopCoordinator.summary(s.calls,null));
  assertFalse(CoordinatorProjection.fromRun(s.runRef.get(),null,s.calls,"DRIVE").goalVerified());
  var projection=CoordinatorProjection.fromRun(s.runRef.get(),null,s.calls,"DRIVE",false,"open");
  assertTrue(projection.goalVerified(), "an installed app observed by the Agent should reach the Orb");
  assertEquals("VERIFIED",projection.outcome());
 }
 @Test void aLaunchWithoutAWindowIsNeverReportedAsOpen()throws Exception {
  when(catalog.resolveInstalled(s.owner,s.device,"Calculator")).thenReturn(app());
  model("open_application","appKey","Calculator");
  s.finishActive(ToolState.SUCCEEDED,s.json.createObjectNode().put("applicationId",ID).put("name","Calculator").put("started",true).put("processId",7).put("windowVerified",false));
  s.coordinator.reconcile();
  assertEquals("SENT_UNVERIFIED",s.calls.getFirst().result().path("code").asText());assertLooksAgainAt("Calculator");
 }
 /** The server reads the window by itself, after a short wait, before the model is asked again. */
 private void assertLooksAgainAt(String app)throws Exception {
  readWindow(app, app.equals("msedge") ? "www.youtube.com" : null, null);
 }
 private void readWindow(String app,String host,String failure)throws Exception {
  readWindow(app,host,failure,null);
 }
 private void readWindow(String app,String host,String failure,String safety)throws Exception {
  var look=s.calls.getLast();
  assertEquals("uia_snapshot",look.code());assertEquals(app,look.arguments().path("app").asText());assertNull(look.request(),"the window gets time to show the effect");
  long end=System.nanoTime()+5_000_000_000L;
  while(s.calls.getLast().request()==null&&System.nanoTime()<end){Thread.sleep(50);s.coordinator.reconcile();}
  var out=s.json.createObjectNode().put("status","OK").put("bindingId","win_0123456789abcdef").put("snapshotId","uia_0123456789abcdef").put("app",app).put("title","T").put("truncated",false);
  out.putArray("refs").addObject().put("r","u1").put("k","button").put("n","A").putArray("p").add("invoke");out.putArray("candidates");
  if(host!=null) out.put("pageHostHash",BrowserDestination.hostDigest(host));
  if(safety!=null) {
   out.put("webSafety",safety);
   if (safety.equals("HTTPS")||safety.equals("HTTP"))out.put("pageHost",host);
  }
  s.finishActive(ToolState.SUCCEEDED,out);s.coordinator.reconcile();
  if(failure!=null){
   assertEquals("FAILED",s.runRef.get().state());
   assertEquals(failure,s.calls.getLast().result().path("code").asText());
   assertFalse(s.calls.getLast().result().has("data"));
   verify(s.provider,times(1)).requestNative(anyList(),anySet());
   assertEquals(2,s.calls.size());
   return;
  }
  assertEquals("QUEUED",s.runRef.get().state());verify(s.provider,times(1)).requestNative(anyList(),anySet());
  assertTrue(CoordinatorProjection.lastEffectObserved(s.calls));
  // Every tool result still answers a tool call of the message before it.
  assertEquals(look.id(),s.messages.getLast().toolCallId());assertEquals(look.id(),s.messages.get(s.messages.size()-2).toolCalls().getFirst().id());
 }
 @Test void onlyAWindowThatWasReadIsReadAgain()throws Exception {
  var args=s.json.createObjectNode().put("action","click").put("binding_id","win_a");
  var click=new LoopStore.Call("c",1,"window_input_action",args,"","","FINAL",null,s.json.createObjectNode());
  var snap=new LoopStore.Call("s",0,"uia_snapshot",s.json.createObjectNode().put("app","Notepad"),"","","FINAL",null,s.json.readTree("{\"data\":{\"bindingId\":\"win_a\"}}"));
  var seen=new LoopStore.Call("v",0,"window_vision_read",s.json.createObjectNode().put("app","Notepad"),"","","FINAL",null,s.json.readTree("{\"data\":{\"bindingId\":\"win_a\"}}"));
  assertEquals("Notepad",LoopCoordinator.actedOn(click,List.of(snap)));assertNull(LoopCoordinator.actedOn(click,List.of(seen)));assertNull(LoopCoordinator.actedOn(click,List.of()));
 }
 @Test void anUnknownNameStartsNothingAndLetsTheModelTryAgain()throws Exception {
  model("open_application","appKey","May tinh");
  assertTrue(s.toolViews.isEmpty());assertEquals("QUEUED",s.runRef.get().state());
  assertTrue(s.calls.getFirst().result().path("path").asText().contains("not_one_installed_match"));
 }
 @Test void nothingIsLaunchedOutsideDrive()throws Exception {
  when(modes.get(any())).thenReturn("BACKGROUND");when(catalog.resolveInstalled(any(),any(),anyString())).thenReturn(app());
  model("open_application","appKey","Calculator");
  assertTrue(s.toolViews.isEmpty());assertEquals("$:drive_mode_required",s.calls.getFirst().result().path("path").asText());
 }
 private void command(String text) {
  s.messages.set(s.messages.size()-1,NativeMessage.user(text));
  when(s.chats.find(s.runId)).thenReturn(Optional.of(new ChatStore.Row(s.runId,s.conversation,s.owner,s.device,
   "deepseek",DeepSeekCloudProvider.MODEL,ChatStore.State.QUEUED,null,null,text,null,null,
   java.time.OffsetDateTime.now(),true,null,null,null,null,null,null)));
 }
 @Test void evenAnOldToolSetCannotResolveAForcedLaunchInAnExistingWindowTask()throws Exception {
  command("Chỉ dùng cửa sổ hiện tại để vào https://www.example.org/");
  model("browser_open_in","url","https://www.example.org/","browser","default","site_name","www.example.org","site_kind","UNKNOWN");
  assertTrue(s.calls.isEmpty());
  verifyNoInteractions(catalog);
  assertEquals("QUEUED",s.runRef.get().state());
  assertEquals("NATIVE_TOOL_UNAUTHORIZED",NativeRecovery.latest(s.runRef.get()).code());
  assertTrue(s.toolViews.isEmpty());
 }
 private void openNamedSite()throws Exception {
  command("Mở YouTube");
  when(catalog.defaultBrowser(s.device)).thenReturn("edge");when(catalog.resolveBrowser(s.owner,s.device,"edge")).thenReturn(app());
  model("browser_open_in","url","https://www.youtube.com/","browser","default","site_name","YouTube","site_kind","KNOWN_PUBLIC");
  assertEquals("edge",s.calls.getFirst().arguments().path("browser").asText());assertEquals("normal",s.calls.getFirst().arguments().path("mode").asText());
  s.finishActive(ToolState.SUCCEEDED,s.json.createObjectNode().put("url","https://www.youtube.com/").put("applicationId",ID).put("browser","edge").put("launchPid",7));
  s.coordinator.reconcile();
  assertEquals("SENT_UNVERIFIED",s.calls.getFirst().result().path("code").asText());
 }
 @Test void aPageOpensInTheDefaultBrowserAndMustBeLookedAt()throws Exception {
  openNamedSite();
  assertLooksAgainAt("msedge");
  assertEquals(BrowserDestination.hostDigest("www.youtube.com"),
    OwnerWebLaunch.expectedHost(s.calls,s.calls.getLast().result().path("data")));
  assertNull(OwnerWebLaunch.expectedHost(s.calls,s.json.createObjectNode().put("app","draft")));
 }
 @Test void theWwwFormOfTheSiteIsNotARedirect()throws Exception {
  openNamedSite();
  readWindow("msedge","youtube.com",null);
 }
 @Test void aQuestionTheModelNeverAnsweredIsNotATurn()throws Exception {
  command("Mở YouTube");
  doThrow(new AiProvider.Failure("PROVIDER_TIMEOUT")).doReturn(new NativeReply("-",List.of(),null,"stop"))
    .when(s.provider).requestNative(anyList(),anySet());
  s.coordinator.process(s.runId);
  assertEquals("QUEUED",s.runRef.get().state());assertEquals(1,s.runRef.get().requests());
  org.springframework.test.util.ReflectionTestUtils.setField(s.coordinator,"recoveryClock",java.time.Clock.fixed(
    java.time.Instant.ofEpochMilli(NativeRecovery.latest(s.runRef.get()).due()),java.time.ZoneOffset.UTC));
  clearInvocations(s.provider);
  openNamedSite();
  assertLooksAgainAt("msedge");
 }
 @Test void verifiedPublicRedirectRebindsTheHostInsteadOfStoppingOnChange()throws Exception {
  openNamedSite();
  readWindow("msedge","example.org",null,"HTTPS");
  assertEquals(BrowserDestination.hostDigest("example.org"),s.calls.getLast().result().path("checkedWebHost").asText());
 }
 @Test void aSecurityWarningOnRedirectNeverReachesTheModel()throws Exception {
  openNamedSite();
  readWindow("msedge","example.org",WebReadback.WARNING,"WARNING");
 }
 @Test void missingSafetyEvidenceOnRedirectStopsBeforeAnyContentReachesTheModel()throws Exception {
  openNamedSite();
  readWindow("msedge","www.youtube.org",OwnerWebLaunch.REDIRECT);
  assertTrue(LoopCoordinator.summary(s.calls,OwnerWebLaunch.REDIRECT).contains("ngoài phạm vi được xác minh"));
 }
 private LoopStore.Call finishAddressRead(int read,String host,String safety)throws Exception {
  long end=System.nanoTime()+5_000_000_000L;
  while(s.calls.stream().noneMatch(c->c.request()!=null&&!"FINAL".equals(c.state()))&&System.nanoTime()<end) {
   s.coordinator.reconcile();
   Thread.sleep(20);
  }
  var active=s.calls.stream().filter(c->c.request()!=null&&!"FINAL".equals(c.state())).findFirst().orElseThrow();
  assertEquals("uia_snapshot",active.code());
  var out=s.json.createObjectNode().put("status","OK").put("bindingId","win_%016x".formatted(read))
    .put("snapshotId","uia_%016x".formatted(read)).put("app","msedge").put("title","held_unverified_title")
    .put("truncated",false);
  out.putArray("refs");
  out.putArray("candidates");
  if(host!=null)out.put("pageHostHash",BrowserDestination.hostDigest(host));
  if(safety!=null) {
   out.put("webSafety",safety);
   if ("HTTPS".equals(safety)||"HTTP".equals(safety))out.put("pageHost",host);
  }
  assertTrue(ToolCatalog.validOutput("uia_snapshot",out),"use a real wire shape");
  s.finishActive(ToolState.SUCCEEDED,out);
  s.coordinator.reconcile();
  return s.calls.stream().filter(c->c.id().equals(active.id())).findFirst().orElseThrow();
 }

 @Test void missingOriginIsReadAgainThreeTimesThenStopsTheRun()throws Exception {
  openNamedSite();
  var n=new java.util.concurrent.atomic.AtomicInteger();
  when(s.provider.requestNative(anyList(),anySet())).thenAnswer(i->{
   int k=n.incrementAndGet();
   List<NativeMessage> context=i.getArgument(0);
   assertTrue(context.getLast().content().contains("\"addressReadOnly\":true"));
   assertFalse(context.toString().contains("held_unverified_title"));
   assertEquals(Set.of("uia_snapshot"),i.getArgument(1,Set.class));
   return new NativeReply(null,List.of(s.tc("again"+k,"uia_snapshot",s.json.createObjectNode().put("app","msedge")),
     s.tc("more"+k,"uia_snapshot",s.json.createObjectNode().put("app","msedge").put("offset",40+k))),null,"tool_calls");
  });
  for(int read=1;read<=4;read++) {
   if(read>1)s.coordinator.process(s.runId);
   var done=finishAddressRead(read,null,null);
   assertEquals(0,LoopCoordinator.blankReads(s.calls));
   assertFalse(LoopCoordinator.sameBlankMethod(s.calls,"uia_snapshot",done.arguments()));
   assertEquals(read,WebReadback.addressWait(s.calls).failures());
   if(read<4)assertEquals(4-read,done.result().path("addressRetriesLeft").asInt());
   assertEquals(OwnerWebLaunch.UNREADABLE,done.result().path("code").asText());
   assertFalse(done.result().has("data"));
   assertEquals(read<4,done.result().path("retryable").asBoolean());
   assertEquals(read<4?"QUEUED":"FAILED",s.runRef.get().state(),"read "+read);
  }
  assertEquals(3,n.get());
  assertEquals(3,s.calls.stream().filter(c->c.id().startsWith("more")).count());
  assertTrue(s.calls.stream().filter(c->c.id().startsWith("more")).allMatch(c->c.request()==null&&"NOT_EXECUTED".equals(c.result().path("code").asText())));
 }
 @Test void aSuggestedPagePathCannotComeFromTheModel()throws Exception {
  command("Mở YouTube");
  when(catalog.resolveBrowser(s.owner,s.device,"edge")).thenReturn(app());
  model("browser_open_in","url","https://www.youtube.com/watch","browser","edge","site_name","YouTube","site_kind","KNOWN_PUBLIC");
  assertTrue(s.toolViews.isEmpty());
  assertEquals(OwnerWebLaunch.REFUSAL,s.calls.getFirst().result().path("path").asText());
 }
 @Test void toolResultsBeforeTheCurrentCommandAreNotActionsInThisRun()throws Exception {
  s.messages.add(new NativeMessage("assistant",null,List.of(s.tc("past","uia_snapshot",
    s.json.createObjectNode().put("app","draft"))),null));
  s.messages.add(NativeMessage.tool("past","{}"));
  s.messages.add(new NativeMessage("assistant","Đã đọc.",List.of(),null));
  s.messages.add(NativeMessage.user("Mở YouTube"));
  openNamedSite();
  assertLooksAgainAt("msedge");
 }
 @Test void aDestinationOnlyInPastToolOutputDoesNotGrantDirectLaunch()throws Exception {
  s.messages.add(NativeMessage.tool("past","YouTube https://www.youtube.com/"));
  s.messages.add(NativeMessage.user("Mở trang ở kết quả trước"));
  command("Mở trang ở kết quả trước");
  when(catalog.resolveBrowser(s.owner,s.device,"edge")).thenReturn(app());
  model("browser_open_in","url","https://www.youtube.com/","browser","edge","site_name","YouTube","site_kind","KNOWN_PUBLIC");
  assertTrue(s.toolViews.isEmpty());
  assertEquals(OwnerWebLaunch.REFUSAL,s.calls.getFirst().result().path("path").asText());
 }
 @Test void aToolResultDoesNotRevokeTheOwnersNameOrAuthorizeOtherNames()throws Exception {
  command("Mở YouTube");
  var r=s.runRef.get();
  s.runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),2,r.calls(),r.deadline(),
    r.tools(),r.repairs(),r.stop(),r.promptVersion(),r.schemaVersion()));
  s.messages.add(NativeMessage.tool("document","https://unknown.example.org/"));
  when(catalog.resolveBrowser(s.owner,s.device,"edge")).thenReturn(app());
  model("browser_open_in","url","https://www.youtube.com/","browser","edge","site_name","YouTube","site_kind","KNOWN_PUBLIC");
  assertNotNull(s.calls.getFirst().request());
  assertEquals("https://www.youtube.com/",s.calls.getFirst().arguments().path("url").textValue());
 }
 @Test void aMissingDeviceProgramIsRecoverable()throws Exception {
  when(catalog.resolveInstalled(s.owner,s.device,"Calculator")).thenReturn(app());
  model("open_application","appKey","Calculator");
  var active=s.calls.getFirst();var v=s.toolViews.get(active.request());
  s.toolViews.put(v.id(),new ToolHistory.View(v.id(),v.deviceId(),v.deviceName(),v.toolCode(),v.arguments(),v.riskLevel(),ToolState.FAILED,"EXECUTABLE_UNAVAILABLE",v.createdAt(),v.createdAt(),null,null,false,null));
  s.coordinator.reconcile();
  assertEquals("QUEUED",s.runRef.get().state());assertFalse(s.calls.getFirst().result().path("effectOccurred").asBoolean());
 }

 private void pendingAddress()throws Exception {
  openNamedSite();
  assertEquals(OwnerWebLaunch.UNREADABLE,finishAddressRead(1,null,null).result().path("code").asText());
  assertTrue(WebReadback.addressWait(s.calls).pending());
 }

 @Test void pageReadyOnLastReadReleasesLockWithoutCreditingAnotherDispatch()throws Exception {
  pendingAddress();
  for(int n=2;n<=4;n++) {
   var again=s.tc("retry"+n,"uia_snapshot",s.json.createObjectNode().put("app","msedge"));
   when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(again),null,"tool_calls"));
   s.coordinator.process(s.runId);
   var result=finishAddressRead(n,n==4?"www.youtube.com":null,n==4?"HTTPS":null).result();
   assertEquals("QUEUED",s.runRef.get().state());
   assertEquals(n<4,WebReadback.addressWait(s.calls).pending());
   assertEquals(n==4,result.has("data"));
  }
  assertEquals(3,WebReadback.addressWait(s.calls).failures());
  assertTrue(CoordinatorProjection.lastEffectObserved(s.calls));
 }

 @Test void delayedAddressCannotBypassARealWarning()throws Exception {
  pendingAddress();
  model("uia_snapshot","app","msedge");
  var result=finishAddressRead(2,null,"WARNING").result();
  assertEquals(WebReadback.WARNING,result.path("code").textValue());
  assertFalse(result.has("data"));
  assertFalse(result.path("retryable").asBoolean());
  assertEquals("FAILED",s.runRef.get().state());
 }

 @Test void mismatchingDomainIsNotAMissingDomainRetry()throws Exception {
  pendingAddress();
  model("uia_snapshot","app","msedge");
  var result=finishAddressRead(2,"www.youtube.org",null).result();
  assertEquals(OwnerWebLaunch.REDIRECT,result.path("code").textValue());
  assertFalse(result.has("data"));
  assertFalse(result.path("retryable").asBoolean());
  assertEquals("FAILED",s.runRef.get().state());
 }

 @Test void aModelCannotSubstituteAnUnrelatedSelectorWhileOriginIsMissing()throws Exception {
  pendingAddress();
  var wait=WebReadback.addressWait(s.calls);
  var args=s.json.createObjectNode().put("app","msedge");
  for(var tool:List.of("open_application","browser_open_in","window_input_action","window_vision_read"))
   assertFalse(wait.permits(tool,args),tool);
  model("uia_snapshot","app","Other");
  assertEquals("QUEUED",s.runRef.get().state());
  assertTrue(WebReadback.addressWait(s.calls).pending());
  assertEquals("ADDRESS_OBSERVATION_REQUIRED",NativeRecovery.latest(s.runRef.get()).code());
  assertEquals(2,s.toolViews.size());
 }

 @Test void missingAddressNeverDispatchesAnImmediateReread()throws Exception {
  pendingAddress();
  readAgeMillis=0;
  model("uia_snapshot","app","msedge");
  for(int tick=0;tick<3;tick++)s.coordinator.reconcile();
  assertEquals(2,s.toolViews.size(),"no second UIA request until two seconds from the first unclear read");
  assertEquals("PENDING",s.calls.getLast().state());
  assertNull(s.calls.getLast().request());
  verify(s.provider,times(2)).requestNative(anyList(),anySet());
  s.coordinator.cancelByOwner(s.chats.find(s.runId).orElseThrow());
  readAgeMillis=9_000;
  s.coordinator.reconcile();
  assertEquals("CANCELLED",s.runRef.get().state());
  assertEquals("cancelled",s.calls.getLast().result().path("status").asText());
  assertEquals(2,s.toolViews.size());
 }

 @Test void eachRereadUsesItsOwnReceiptAndTicksDoNotRepeatTheModelOrInput()throws Exception {
  pendingAddress();
  for(long minimum:List.of(2_000L,4_000L,8_000L)) {
   int before=s.toolViews.size();
   UUID prior=s.calls.getLast().request();
   readAgeMillis=minimum-1;
   model("uia_snapshot","app","msedge");
   s.coordinator.reconcile();
   assertNull(s.calls.getLast().request());
   assertEquals(before,s.toolViews.size());
   verify(s.store,atLeastOnce()).addressReadAgeMillis(s.runId,prior);
   readAgeMillis=minimum;
   s.coordinator.reconcile();
   s.coordinator.reconcile();
   assertEquals(before+1,s.toolViews.size());
   assertEquals("uia_snapshot",s.calls.getLast().code());
   assertNotNull(s.calls.getLast().request());
   finishAddressRead(before,null,null);
  }
  assertEquals("FAILED",s.runRef.get().state());
  assertEquals(4,s.runRef.get().requests());
  assertEquals(1,s.calls.stream().filter(c->!"uia_snapshot".equals(c.code())).count());
  assertEquals(4,s.calls.stream().filter(c->"uia_snapshot".equals(c.code())).count());
  verify(s.provider,times(4)).requestNative(anyList(),anySet());
 }

 @Test void slowModelTurnAlreadyCoversTheDelayAndSuccessUnblocksNormalReads()throws Exception {
  pendingAddress();
  readAgeMillis=2_850;
  model("uia_snapshot","app","msedge");
  assertNotNull(s.calls.getLast().request(),"no fresh two-second wait after a slow model turn");
  finishAddressRead(2,"www.youtube.com","HTTPS");
  assertFalse(WebReadback.addressWait(s.calls).pending());
  readAgeMillis=0;
  var next=s.tc("page2","uia_snapshot",s.json.createObjectNode().put("app","msedge").put("offset",40));
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(next),null,"tool_calls"));
  s.coordinator.process(s.runId);
  assertNotNull(s.calls.getLast().request());
 }

 @Test void missingReceiptClockCannotAuthorizeEarlyReadOrInfiniteWait()throws Exception {
  pendingAddress();
  when(s.store.addressReadAgeMillis(s.runId,s.calls.getLast().request())).thenReturn(Optional.empty());
  model("uia_snapshot","app","msedge");
  assertEquals("FAILED",s.runRef.get().state());
  assertEquals("NOT_EXECUTED",s.calls.getLast().result().path("code").asText());
  assertEquals(2,s.toolViews.size());
 }

 @Test void consentRevokedDuringWaitPreventsDispatch()throws Exception {
  pendingAddress();
  readAgeMillis=100;
  model("uia_snapshot","app","msedge");
  when(s.consents.valid(s.runId)).thenReturn(false);
  readAgeMillis=2_000;
  s.coordinator.reconcile();
  assertEquals("FAILED",s.runRef.get().state());
  assertEquals("CLOUD_CONSENT_REVOKED",s.calls.getLast().result().path("code").asText());
  assertEquals(2,s.toolViews.size());
 }

 @Test void waitingDoesNotExtendTheRunDeadline()throws Exception {
  pendingAddress();
  readAgeMillis=500;
  model("uia_snapshot","app","msedge");
  var r=s.runRef.get();
  s.runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),r.requests(),r.calls(),
    java.time.OffsetDateTime.now().minusSeconds(1),r.tools(),r.repairs(),r.stop(),r.promptVersion(),r.schemaVersion()));
  s.coordinator.reconcile();
  assertEquals("EXPIRED",s.runRef.get().state());
  assertEquals("NATIVE_DEADLINE",s.calls.getLast().result().path("code").asText());
  assertEquals(2,s.toolViews.size());
 }
}
