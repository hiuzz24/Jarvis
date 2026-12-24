package dev.jarvis.server.chat;
import dev.jarvis.server.tools.ToolRegistry;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class DeepSeekTurnsTest {
 final com.fasterxml.jackson.databind.ObjectMapper json=AgentProtocol.mapper();
 final CloudConsents consents=mock(CloudConsents.class);final ChatStore store=mock(ChatStore.class);
 final DeepSeekCloudProvider deepseek=mock(DeepSeekCloudProvider.class);
 final ToolRegistry registry=mock(ToolRegistry.class);final UUID id=UUID.randomUUID();
 AiTurns turns(){return new AiTurns(consents,store,new AiProviders(deepseek),new AiSettings(new AiSettings.Limits(20,8000,4096,5,8,0)),mock(AiUsage.class),deepseek,json,null,null,null);}
 @Test void responseRequiresConsentAndDoesNotExecuteTools() throws Exception {
  var work=new AiTurns.Work(id,"deepseek-flash",List.of(new AiProvider.ContextMessage("user","{}")),"deepseek");
  var reply=new NativeReply("none",List.of(),null,"stop");when(deepseek.requestNative(anyList(),eq(Set.of()))).thenReturn(reply);
  assertEquals(reply,turns().respond(work));var order=inOrder(consents,deepseek);order.verify(consents).requireValid(id);order.verify(deepseek).requestNative(eq(List.of(NativeMessage.user("{}"))),eq(Set.of()));
  verify(store).actualModel(id,"deepseek-flash");
 }
 @Test void retiredWorkNeverReroutesToDeepSeek() {
  var work=new AiTurns.Work(id,"old-model",List.of(),"groq");
  assertEquals("PROVIDER_RETIRED",assertThrows(AiProvider.Failure.class,()->turns().respond(work)).code());verifyNoInteractions(deepseek);
 }
 @Test void revokedConsentCannotCallModel() {
  doThrow(new AiProvider.Failure("CLOUD_CONSENT_REVOKED")).when(consents).requireValid(id);
  assertThrows(AiProvider.Failure.class,()->turns().respond(new AiTurns.Work(id,"deepseek-flash",List.of(),"deepseek")));verifyNoInteractions(deepseek);
 }
 @Test void retiredTtsDoesNotQueueSpeechDuringStateTransition() {
  var jdbc=mock(org.springframework.jdbc.core.simple.JdbcClient.class,RETURNS_DEEP_STUBS);
  when(jdbc.sql(anyString()).param(any()).param(any()).param(any()).param(any()).param(any()).update()).thenReturn(1);
  var row=mock(ChatStore.Row.class);when(row.id()).thenReturn(id);when(row.owner()).thenReturn(UUID.randomUUID());when(row.conversation()).thenReturn(UUID.randomUUID());when(row.device()).thenReturn(UUID.randomUUID());when(row.status()).thenReturn(ChatStore.State.RUNNING);
  new ChatStore(jdbc,mock(dev.jarvis.server.tools.ToolHistory.class)).state(row,ChatStore.State.SUCCEEDED,null,null);
  verify(jdbc,never()).sql(contains("INSERT INTO speech_jobs"));
 }
 @Test void localVoiceChecksDeviceAndVoiceSubmissionAtCompletion() {
  var jdbc=mock(org.springframework.jdbc.core.simple.JdbcClient.class,RETURNS_DEEP_STUBS);
  when(jdbc.sql(anyString()).param(any()).param(any()).param(any()).param(any()).param(any()).update()).thenReturn(1);
  var row=mock(ChatStore.Row.class);when(row.id()).thenReturn(id);when(row.owner()).thenReturn(UUID.randomUUID());when(row.conversation()).thenReturn(UUID.randomUUID());when(row.device()).thenReturn(UUID.randomUUID());when(row.status()).thenReturn(ChatStore.State.RUNNING);
  var speech=mock(dev.jarvis.server.speech.SpeechService.class);
  when(speech.localVoiceAvailable()).thenReturn(true);
  var chat=new ChatStore(jdbc,mock(dev.jarvis.server.tools.ToolHistory.class),speech);
  chat.state(row,ChatStore.State.SUCCEEDED,null,null);
  verify(jdbc).sql(argThat((String q)->q.contains("INSERT INTO speech_jobs") && q.contains("v.enabled AND v.automatic")
      && q.contains("s.owner_id=d.owner_id") && q.contains("s.request_id=a.id") && q.contains("a.device_id=?")));
 }
 @Test void malformedActionCannotReachWindows() {
  var row=mock(ChatStore.Row.class);when(row.id()).thenReturn(id);when(row.provider()).thenReturn("deepseek");when(row.status()).thenReturn(ChatStore.State.RUNNING);when(row.conversation()).thenReturn(UUID.randomUUID());when(row.owner()).thenReturn(UUID.randomUUID());when(store.find(id)).thenReturn(Optional.of(row));when(consents.valid(id)).thenReturn(true);
  turns().complete(new AiTurns.Work(id,"deepseek-flash",List.of(),"deepseek"),new NativeReply("{\"version\":3,\"requestType\":\"ACTION\",\"message\":\"\",\"steps\":[{\"tool\":\"shell\",\"arguments\":{}}]}",List.of(),null,"stop"));
  verify(store).state(eq(row),eq(ChatStore.State.FAILED),eq("NATIVE_RUN_REQUIRED"),isNull());
 }
}
