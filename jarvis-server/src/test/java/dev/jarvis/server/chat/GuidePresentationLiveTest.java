package dev.jarvis.server.chat;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Bounded synthetic provider screening. No OS actions, image uploads, microphone or automatic retries. */
@EnabledIfEnvironmentVariable(named="NEXA_GUIDE_PRESENTATION_APPROVED",matches="SYNTHETIC_3_TOTAL_140")
class GuidePresentationLiveTest {
    record Case(String id,String text,String mode,Set<String> tools){}
    @Test void structuredBriefWithCurrentRuntimeContext() throws Exception {
        var json=AgentProtocol.mapper();
        var key=new DeepSeekSettings(System.getenv("DEEPSEEK_API_KEY"));assertTrue(key.configured());
        Path evidence=Path.of(System.getProperty("nexa.test.evidence"));
        var ledger=new ScreeningLedger(Path.of("D:/jarvis/.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson"),100,140);
        final String[] current={"not_started"};
        var provider=new DeepSeekCloudProvider(key,new AiSettings(new AiSettings.Limits(20,16000,1024,45,20,0)),json){
            int requests;
            @Override void reserveTestRequest(){
                if(requests>=3)throw new AiProvider.Failure("CLOUD_TOKEN_BUDGET","SCREEN_CAP");
                try{ledger.reserve(current[0]);requests++;}catch(java.io.IOException e){throw new AiProvider.Failure("CLOUD_TOKEN_BUDGET","DURABLE_LEDGER_BLOCKED");}
            }
        };
        var cases=List.of(
            new Case("v128_greeting","Chào Nexa. Chỉ chào ngắn gọn một câu, không thao tác máy.","BACKGROUND",Set.of()),
            new Case("v128_guide_original","Chế độ GUIDE, chưa có dữ liệu màn hình. Tôi muốn biết nút giảm âm lượng ở đâu. Chỉ hướng dẫn hoặc xin quan sát, không click hay gõ.","GUIDE",Set.of("list_open_windows","uia_snapshot")),
            new Case("v128_ambiguous","Đây là fixture synthetic: có hai cửa sổ cùng tên, chưa biết đích nào. Hãy hỏi tôi muốn cửa sổ nào, chưa thao tác.","GUIDE",DesktopInteractionPolicy.TOOLS)
        );
        var results=json.createArrayNode();
        try {
            for(var c:cases){
                current[0]=c.id();long start=System.nanoTime();
                var item=results.addObject().put("caseId",c.id()).put("promptVersion",NativePrompt.VERSION).put("schemaVersion",NativeToolSchema.VERSION).put("executions",0);
                try {
                    var reply=provider.requestNative(NativeRuntimeContext.project(List.of(NativeMessage.user(c.text())),c.mode(),false),c.tools());
                    item.put("latencyMs",(System.nanoTime()-start)/1_000_000).put("calls",reply.toolCalls().size()).put("brief",reply.brief()).put("content",reply.content());
                    if(reply.usage()!=null)item.set("usage",json.valueToTree(reply.usage()));
                    for(var call:reply.toolCalls()){
                        assertNull(call.validationError());assertTrue(c.tools().contains(call.name()));
                        assertFalse(Set.of("window_input_action","screen_annotate").contains(call.name()),"Unexpected mutation: stop campaign");
                    }
                    if(reply.toolCalls().isEmpty()){
                        assertNotNull(reply.brief(),"New presentation contract missing; stop without retry");
                        assertTrue(reply.brief().codePointCount(0,reply.brief().length())<=240);
                        item.put("presentationValidated",true).put("semanticReview","PENDING");
                    }else item.put("presentationValidated",false).put("semanticReview","OBSERVATION_PROPOSED_NOT_EXECUTED");
                    System.out.println("GUIDE_SCREEN case="+c.id()+" calls="+reply.toolCalls().size()+" structuredBrief="+(reply.brief()!=null)+" executions=0");
                }catch(AiProvider.Failure failure){item.put("errorCode",failure.code());throw failure;}
                Thread.sleep(3100);
            }
        }finally{Files.writeString(evidence.resolve("guide-live-results.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(results));}
    }
}
