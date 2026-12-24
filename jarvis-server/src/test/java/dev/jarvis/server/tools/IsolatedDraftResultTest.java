package dev.jarvis.server.tools;
import dev.jarvis.shared.protocol.*;import org.junit.jupiter.api.Test;import java.util.*;import java.time.*;import static org.junit.jupiter.api.Assertions.*;import static org.mockito.Mockito.*;import static org.mockito.ArgumentMatchers.*;
class IsolatedDraftResultTest {
 @Test void acceptsStructuredReceiptOnlyForMatchingRequestedDraft(){check("isolated_draft","vscode",true,true);}
 @Test void rejectsDraftReceiptForOrdinaryLaunch(){check("default","vscode",true,false);}
 @Test void rejectsWrongApplication(){check("isolated_draft","notepad",true,false);}
 @Test void rejectsMissingIsolationProof(){check("isolated_draft","vscode",false,false);}
 void check(String mode,String app,boolean proof,boolean accepted){
  var json=AgentProtocol.mapper();var store=mock(ToolRequestStore.class);var now=OffsetDateTime.now();var id=UUID.randomUUID();var device=UUID.randomUUID();var connection=UUID.randomUUID();
  var args=json.createObjectNode().put("appKey",app).put("mode",mode);var out=json.createObjectNode().put("appKey","vscode").put("started",true).put("processId",123).put("isolatedDraft",proof).put("windowQuery","NEXA_DRAFT_123456abcdef");
  var view=new ToolHistory.View(id,device,"synthetic","open_application",args,"LOW",ToolState.RUNNING,null,now,now,null,new ToolHistory.Execution(now,now,null,null),true,null);
  var row=new ToolRequestStore.Row(UUID.randomUUID(),null,connection,now.plusSeconds(30),null,view);when(store.lock(id)).thenReturn(Optional.of(row));when(store.now()).thenReturn(now);
  var results=new ToolResults(store,json,mock(ToolHistory.class));assertEquals(accepted,results.receive(device,connection,new ToolProtocol.Result(id,new ToolProtocol.Output(out),null)));
  if(accepted)verify(store).finish(row,ToolState.SUCCEEDED,null,out,now);else verify(store,never()).finish(any(),any(),any(),any(),any());
 }
}
