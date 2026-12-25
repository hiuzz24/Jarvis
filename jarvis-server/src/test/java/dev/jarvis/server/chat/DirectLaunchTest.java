package dev.jarvis.server.chat;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.*;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
/** Opening an installed app or an https page directly (Owner approval 2026-12-26). No cloud, nothing is started. */
class DirectLaunchTest {
 private static final String ID="a".repeat(64),PRINT="b".repeat(64);
 private final Phase11RealPathVerificationTest.Scenario s=new Phase11RealPathVerificationTest.Scenario();
 private final ApplicationCatalog catalog=mock(ApplicationCatalog.class);
 private final ExecutionModeRegistry modes=mock(ExecutionModeRegistry.class);
 @BeforeEach void launchesOffered() {
  var r=s.runRef.get();
  s.runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),r.requests(),r.calls(),r.deadline(),
    Set.of("uia_snapshot","open_application","browser_open_in"),r.repairs(),r.stop(),r.promptVersion(),r.schemaVersion()));
  when(modes.get(any())).thenReturn("DRIVE");s.coordinator.executionModeRegistry(modes);s.coordinator.applicationCatalog(catalog);
 }
 private void model(String tool,String... args)throws Exception {
  var a=s.json.createObjectNode();for(int i=0;i<args.length;i+=2)a.put(args[i],args[i+1]);
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(s.tc("launch",tool,a)),null,"tool_calls"));
  s.coordinator.process(s.runId);
 }
 private static ApplicationProtocol.Entry app(){return new ApplicationProtocol.Entry(ID,"Calculator","","Microsoft.WindowsCalculator_8wekyb3d8bbwe!App","AUMID","PACKAGED_REGISTRATION",PRINT,true,false,"","");}
 @Test void theModelNamesTheAppAndTheServerBindsTheExactProgram()throws Exception {
  when(catalog.resolveInstalled(s.owner,s.device,"Calculator")).thenReturn(app());
  model("open_application","appKey","Calculator");
  assertEquals(s.json.createObjectNode().put("applicationId",ID).put("fingerprint",PRINT),s.calls.getFirst().arguments());
  s.finishActive(ToolState.SUCCEEDED,s.json.createObjectNode().put("applicationId",ID).put("name","Calculator").put("started",true).put("processId",7).put("windowVerified",true));
  s.coordinator.reconcile();
  assertEquals("verified",s.calls.getFirst().result().path("status").asText());assertEquals("QUEUED",s.runRef.get().state());
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Đã mở Máy tính.",List.of(),null,"stop"));
  s.coordinator.process(s.runId);
  assertEquals("COMPLETED",s.runRef.get().state());verify(s.provider,times(2)).requestNative(anyList(),anySet());
  assertEquals("Đã mở Calculator và xác nhận cửa sổ đang hiển thị.",LoopCoordinator.summary(s.calls,null));
 }
 @Test void aLaunchWithoutAWindowIsNeverReportedAsOpen()throws Exception {
  when(catalog.resolveInstalled(s.owner,s.device,"Calculator")).thenReturn(app());
  model("open_application","appKey","Calculator");
  s.finishActive(ToolState.SUCCEEDED,s.json.createObjectNode().put("applicationId",ID).put("name","Calculator").put("started",true).put("processId",7).put("windowVerified",false));
  s.coordinator.reconcile();
  assertEquals("SENT_UNVERIFIED",s.calls.getFirst().result().path("code").asText());assertEquals("QUEUED",s.runRef.get().state());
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
 @Test void aPageOpensInTheDefaultBrowserAndMustBeLookedAt()throws Exception {
  when(catalog.defaultBrowser(s.device)).thenReturn("edge");when(catalog.resolveBrowser(s.owner,s.device,"edge")).thenReturn(app());
  model("browser_open_in","url","https://www.youtube.com/","browser","default");
  assertEquals("edge",s.calls.getFirst().arguments().path("browser").asText());assertEquals("normal",s.calls.getFirst().arguments().path("mode").asText());
  s.finishActive(ToolState.SUCCEEDED,s.json.createObjectNode().put("url","https://www.youtube.com/").put("applicationId",ID).put("browser","edge").put("launchPid",7));
  s.coordinator.reconcile();
  assertEquals("SENT_UNVERIFIED",s.calls.getFirst().result().path("code").asText());assertEquals("QUEUED",s.runRef.get().state());
 }
 @Test void aMissingDeviceProgramIsRecoverable()throws Exception {
  when(catalog.resolveInstalled(s.owner,s.device,"Calculator")).thenReturn(app());
  model("open_application","appKey","Calculator");
  var active=s.calls.getFirst();var v=s.toolViews.get(active.request());
  s.toolViews.put(v.id(),new ToolHistory.View(v.id(),v.deviceId(),v.deviceName(),v.toolCode(),v.arguments(),v.riskLevel(),ToolState.FAILED,"EXECUTABLE_UNAVAILABLE",v.createdAt(),v.createdAt(),null,null,false,null));
  s.coordinator.reconcile();
  assertEquals("QUEUED",s.runRef.get().state());assertFalse(s.calls.getFirst().result().path("effectOccurred").asBoolean());
 }
}
