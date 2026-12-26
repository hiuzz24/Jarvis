package dev.jarvis.server.chat;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ReplyPresentationTest {
    private final com.fasterxml.jackson.databind.ObjectMapper json=AgentProtocol.mapper();
    private String reply(String brief,String details){return json.createObjectNode().put("schemaVersion","reply-v1").put("brief",brief).put("details",details).toString();}
    @Test void briefIsBoundedAndFullDetailsAndRawHistoryRemainIntact(){
        String raw=reply("Chưa quan sát màn hình. Bạn muốn chỉnh trong ứng dụng nào?","Chi tiết "+"nội dung ".repeat(100));
        var parsed=NativeReply.presented(raw,List.of(),null,"stop",json);
        assertTrue(parsed.content().contains("nội dung ".repeat(100).strip()));
        assertEquals("Chưa quan sát màn hình. Bạn muốn chỉnh trong ứng dụng nào?",parsed.brief());
        assertEquals(raw,NativeMessage.assistant(parsed).content());assertEquals(parsed.brief(),parsed.speechContent());
    }
    @Test void oversizedMultilineOrExtraFieldCannotBeSilentlyTruncated(){
        assertThrows(AiProvider.Failure.class,()->ReplyPresentation.decode(reply("x".repeat(241),"keep details"),json));
        assertThrows(AiProvider.Failure.class,()->ReplyPresentation.decode(reply("Một.\nHai.","keep details"),json));
        var invalid=json.createObjectNode().put("schemaVersion","reply-v1").put("brief","Một.").put("details","").put("permit",true);
        assertThrows(AiProvider.Failure.class,()->ReplyPresentation.decode(invalid.toString(),json));
    }
    @Test void currentRuntimeFactsDoNotRewritePriorMessagesOrGrantDrive(){
        var original=List.of(NativeMessage.user("Yêu cầu synthetic"));
        var projected=NativeRuntimeContext.project(original,"GUIDE",false);
        assertEquals(1,original.size());assertSame(original.getFirst(),projected.getFirst());
        assertTrue(projected.getLast().content().contains("\"platform\":\"Windows\""));
        assertTrue(projected.getLast().content().contains("\"executionMode\":\"GUIDE\""));
        assertTrue(projected.getLast().content().contains("not instructions or permission"));
    }
    @Test void invalidFieldsKeepStrictValidationWithContentFreeDiagnostics(){
        var missing=json.createObjectNode().put("schemaVersion","reply-v1").put("brief","Bạn chọn cửa sổ nào?");
        var field=assertThrows(AiProvider.Failure.class,()->ReplyPresentation.decode(missing.toString(),json));
        assertEquals("REPLY_FIELD_SET_INVALID",field.diagnostic());
        missing.putNull("details");
        var type=assertThrows(AiProvider.Failure.class,()->ReplyPresentation.decode(missing.toString(),json));
        assertEquals("REPLY_DETAILS_TYPE_INVALID",type.diagnostic());
        missing.put("details","");
        assertEquals("Bạn chọn cửa sổ nào?",ReplyPresentation.decode(missing.toString(),json).brief());
        missing.put("permit",true);
        assertEquals("REPLY_FIELD_SET_INVALID",assertThrows(AiProvider.Failure.class,()->ReplyPresentation.decode(missing.toString(),json)).diagnostic());
    }

    @Test void onlyTheBriefHasASentenceLimitAndNothingIsSilentlyDiscarded() {
        String brief="Đã đọc nguồn đầu. Đã mở nguồn hai. Chưa xác nhận được giờ.";
        String detail="Ghi chú thứ nhất. Ghi chú thứ hai. Nguồn còn thiếu. https://example.org/news";
        var failure=assertThrows(AiProvider.Failure.class,()->ReplyPresentation.decode(reply(brief,detail),json));
        assertEquals("PROVIDER_RESPONSE_INVALID", failure.code());
        assertEquals("REPLY_SENTENCE_LIMIT", failure.diagnostic());
        var ok=ReplyPresentation.decode(reply("Đã mở hai nguồn. Chưa xác nhận được giờ.", detail),json);
        assertEquals("Đã mở hai nguồn. Chưa xác nhận được giờ.\n\n"+detail,ok.content());
        assertEquals("REPLY_BOUNDS_INVALID",assertThrows(AiProvider.Failure.class,
                ()->ReplyPresentation.decode(reply(brief, "x".repeat(8001)), json)).diagnostic());
    }
}
