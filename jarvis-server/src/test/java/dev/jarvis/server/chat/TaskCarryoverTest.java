package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TaskCarryoverTest {
    private final ObjectMapper json = new ObjectMapper();

    private LoopStore.Call edit(String text, String status, String effect, String app) {
        var args = json.createObjectNode().put("action","type").put("text", text)
                .put("permit_id","must-not-cross-tasks").put("ref","u0123");
        var receipt = json.createObjectNode().put("status",status).put("effectOccurred",effect);
        receipt.putObject("data").put("app",app).put("title","secret-editor-title")
                .put("text","secret-editor-body").put("url","https://untrusted.example");
        return new LoopStore.Call("test",1,"window_input_action",args,"fp","target","FINAL", UUID.randomUUID(),receipt);
    }

    private JsonNode summary(String data) throws Exception {
        assertTrue(ChatText.bytes(data) <= 4096);
        return json.readTree(data.substring(data.indexOf('{')));
    }

    @Test void summaryIsMetadataOnlyAndNeverCarriesTypedTextOrSecrets() throws Exception {
        var data = TaskCarryover.summarize(List.of(
                new TaskCarryover.Turn("Không chép mật khẩu: passphrase",List.of()),
                new TaskCarryover.Turn("token=prior-value",List.of()),
                new TaskCarryover.Turn("private api_key=old-value",List.of()),
                new TaskCarryover.Turn("Gõ đoạn ABC-DRAFT rồi kiểm tra",List.of(
                        edit("ABC-DRAFT","verified","true","Editor"),
                        edit("NEVER-REPLAY","unknown","unknown","https://example.org/")))),true,"DRIVE");
        for (String secret : List.of("passphrase","prior-value","old-value","ABC-DRAFT","NEVER-REPLAY",
                "must-not-cross-tasks","u0123","secret-editor","https://"))
            assertFalse(data.contains(secret),secret);
        assertTrue(data.contains("Chỉ thử lại việc thường trong hạn mức của Server"));
        var obj = summary(data);
        assertEquals(1,obj.path("goal").size());
        assertEquals(1,obj.path("done").size());
        assertEquals(4,obj.path("done").get(0).size());
        assertEquals("Editor",obj.path("done").get(0).path("app").asText());
        assertEquals("type",obj.path("unknown").get(0).path("action").asText());
        assertTrue(obj.path("limits").path("existingWindowOnly").asBoolean());
        assertEquals("DRIVE",obj.path("limits").path("executionMode").asText());
    }

    @Test void largeHistoryKeepsOrderedRecentGoalsAndUnknownEffectsWithoutBreakingJson() throws Exception {
        var calls = new ArrayList<LoopStore.Call>();
        for (int i=0;i<20;i++) {
            calls.add(edit("x","verified","true","X".repeat(48)));
            calls.add(edit("y","waiting_user","unknown","Z".repeat(48)));
        }
        var turns = new ArrayList<TaskCarryover.Turn>();
        for (int i=0;i<8;i++) turns.add(new TaskCarryover.Turn(i+"🎵".repeat(400),calls));
        var data = TaskCarryover.summarize(turns,false,"invalid");
        assertFalse(data.contains("\uFFFD"));
        var o = summary(data);
        assertTrue(o.path("truncated").asBoolean());
        assertTrue(o.path("done").size() <= 12);
        assertTrue(o.path("unknown").size() >= 1);
        assertTrue(o.path("goal").size() <= 4);
        assertTrue(o.path("goal").get(o.path("goal").size()-1).asText().startsWith("7"));
        assertEquals("BACKGROUND",o.path("limits").path("executionMode").asText());
    }

    @Test void cancelledOrDeniedBeforeEffectIsNotReportedAsCompleted() throws Exception {
        var o = summary(TaskCarryover.summarize(List.of(new TaskCarryover.Turn("Sửa nháp",List.of(
                edit("v","cancelled","false","Writer"), edit("w","failed","false","Writer")))),false,"GUIDE"));
        assertTrue(o.path("done").isEmpty());
        assertTrue(o.path("unknown").isEmpty());
    }

    @Test void oldWindowLimitCanOnlyBeLiftedByTheOwnerExplicitly() {
        String anchor = "win_0123456789abcdef";
        for (String msg : List.of("Đổi tiêu đề","Không cho phép mở cửa sổ khác","Cho phép mở cửa sổ khác?",
                "Gõ: Tôi cho phép mở cửa sổ khác.", "Nếu tôi cho phép mở cửa sổ khác", "“You may open another window”",
                "Chỉ dùng cửa sổ hiện tại. Cho phép mở cửa sổ khác.")) {
            assertEquals(anchor,ExistingWindowIntent.initial(msg,anchor),msg);
        }
        assertNull(ExistingWindowIntent.initial("You may open another window.",anchor));
        assertNull(ExistingWindowIntent.initial("Tôi cho phép mở cửa sổ khác.",anchor));
        assertEquals("acquire",ExistingWindowIntent.initial("Chỉ dùng cửa sổ đang mở.", null));
    }

    @Test void aWindowScopeRequestIsNeverAnInstructionToLiftTheWindowPin() {
        var mapper=new ObjectMapper();
        var args=mapper.createObjectNode().put("app",ExistingWindowIntent.ASK).putNull("offset");
        var ask=new NativeToolCall("request","uia_snapshot",args.toString(),args,null);
        assertTrue(ExistingWindowIntent.asks(ask));
        assertNull(NativeToolSchema.validationError(ask.name(),ask.arguments()));
        assertFalse(ExistingWindowIntent.asks(new NativeToolCall("request","open_application",args.toString(),args,null)));
        args.put("choice","ALLOW");
        assertFalse(ExistingWindowIntent.asks(new NativeToolCall("request","uia_snapshot",args.toString(),args,null)));
        assertNotNull(NativeToolSchema.validationError(ask.name(),args));
        var anchor="win_0123456789abcdef";
        for (String text:List.of("ASK_WINDOW_CHANGE","ALLOW","Giữ cửa sổ này","Gõ câu “Cho phép mở cửa sổ khác”"))
            assertEquals(anchor,ExistingWindowIntent.initial(text,anchor));
        assertNull(ExistingWindowIntent.initial("Tôi cho phép mở cửa sổ khác.",anchor));
        for (var source:List.of(NativePrompt.SYSTEM,NativeToolSchema.function("uia_snapshot").toString())) {
            assertTrue(source.contains(ExistingWindowIntent.ASK));
            assertEquals(source.indexOf(ExistingWindowIntent.ASK),source.lastIndexOf(ExistingWindowIntent.ASK));
        }
    }

    @Test void interruptedStepContainsCountsOnlyEvenIfItsEnvelopeClaimsSuccess() throws Exception {
        var call=edit("DELTA-DRAFT","verified","true","Editor");
        var detail=(com.fasterxml.jackson.databind.node.ObjectNode)call.result().path("data");
        detail.set("interruption",dev.jarvis.shared.protocol.InputInterruption.text(3,true));
        var turns=List.of(new TaskCarryover.Turn("Gõ DELTA-DRAFT",List.of(call)));
        var data=TaskCarryover.summarize(turns,false,"DRIVE");
        var parsed=summary(data);
        assertEquals(0,parsed.path("done").size());
        assertEquals(3,parsed.at("/unknown/0/interruption/charactersSent").asInt(-1));
        for (var raw:List.of("DELTA-DRAFT","secret-editor","must-not-cross","https://","u0123"))
            assertFalse(data.contains(raw));
        ((com.fasterxml.jackson.databind.node.ObjectNode)detail.path("interruption")).put("text","untrusted");
        ((com.fasterxml.jackson.databind.node.ObjectNode)call.result()).put("status","unknown");
        assertFalse(TaskCarryover.summarize(turns,false,"DRIVE").contains("untrusted"));
        assertFalse(summary(TaskCarryover.summarize(turns,false,"DRIVE")).at("/unknown/0").has("interruption"));
    }
}
