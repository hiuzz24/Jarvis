package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import java.util.*;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OwnerDestinationsTest {
    private final UUID owner=UUID.randomUUID(), device=UUID.randomUUID(), conversation=UUID.randomUUID();
    private final LoopStore loops=mock(LoopStore.class);
    private final ChatStore chats=mock(ChatStore.class);
    private final CloudConsents consent=mock(CloudConsents.class);

    private ChatStore.Row row(UUID id,UUID deviceId,String input) {
        return new ChatStore.Row(id,conversation,owner,deviceId,"deepseek","model",ChatStore.State.QUEUED,null,null,
                input,null,null,java.time.OffsetDateTime.now(),true,null,null,null,null,null,null);
    }
    private UUID add(UUID previous,String text) {
        var id=UUID.randomUUID();
        when(chats.find(id)).thenReturn(Optional.of(row(id,device,text)));
        when(consent.valid(id)).thenReturn(true);
        when(loops.find(id)).thenReturn(Optional.of(new LoopStore.Run(id,owner,device,"QUEUED",1,1,8,6,
                java.time.OffsetDateTime.now().plusMinutes(3),Set.of(),Set.of(),false,"p","s",null,0,null,1,previous,null)));
        return id;
    }
    private OwnerDestinations sources(UUID id) {
        return OwnerDestinations.resolve(loops.find(id).orElseThrow(),chats.find(id).orElseThrow(),loops,chats,consent);
    }
    private ObjectNode proposal(String name,String url) {
        return AgentProtocol.mapper().createObjectNode().put("url",url).put("site_name",name).put("site_kind","KNOWN_PUBLIC");
    }
    @Test void multipleRefinementsKeepTheNameBeyondFourSummaryItemsButNoPathsOrForeignNames() {
        var id=add(null,"Mở Atlas tiếng Việt");
        for(int i=0;i<6;i++) id=add(id,"Tiếp tục, chỉ lấy phần "+(i+1));
        var task=sources(id);
        assertNotNull(task.launch(proposal("Atlas","https://vi.atlas.org/")));
        assertNull(task.launch(proposal("Atlas","https://en.atlas.org/")));
        assertNull(task.launch(proposal("Atlas","https://atlas.org/article")));
        assertNull(task.launch(proposal("Atla","https://atla.org/")));
        assertNull(task.launch(proposal("Other","https://other.org/")));
        assertNull(task.typed("https://atlas.org/"));
        assertFalse(task.toString().contains("Atlas"));
        verify(loops,never()).messages(any());
        verify(loops,never()).calls(any());
    }
    @Test void sensitiveSiteRequiresAnExplicitDomainEvenAfterSteering() {
        var name=add(null,"Open Atlas");
        var later=sources(add(name,"Keep going with that page"));
        var literal=sources(add(add(null,"Open atlas.org"),"Keep going"));
        for(String kind:List.of("BANK","WALLET","EXCHANGE","PAYMENT","UNKNOWN")) {
            var args=proposal("Atlas","https://atlas.org/").put("site_kind",kind);
            assertNull(later.launch(args));
            assertNotNull(literal.launch(args));
        }
    }
    @Test void explicitReplacementUnrelatedTaskAndAmbiguousEditDoNotInherit() {
        var first=add(null,"Mở Atlas");
        var other=proposal("Nova","https://nova.org/");
        var old=proposal("Atlas","https://atlas.org/");
        var replacement=sources(add(first,"Mở Nova thay vì Atlas"));
        assertNotNull(replacement.launch(other));
        assertNull(replacement.launch(old));
        for(String change:List.of("Đổi sang Nova", "Bây giờ viết một bản nháp", "Tạo ảnh", "Unknown new task",
                "https://nova.org/", "Read the page", "Gõ chữ “tiếp tục” trong ô")) {
            assertNull(sources(add(first,change)).launch(old),change);
        }
        var added=sources(add(first,"Đối chiếu thêm https://nova.org/"));
        assertNotNull(added.launch(other));
        assertNotNull(added.launch(old));
    }
    @Test void credentialBearingRevokedAndForeignRowsCannotActAsSources() {
        var first=add(null,"Đọc https://atlas.org/");
        var edit=add(first,"Viết ngắn hơn");
        assertNotNull(sources(edit).typed("https://atlas.org/"));
        when(consent.valid(first)).thenReturn(false);
        assertNull(sources(edit).typed("https://atlas.org/"));
        when(consent.valid(first)).thenReturn(true);
        when(chats.find(first)).thenReturn(Optional.of(row(first,UUID.randomUUID(),"Đọc https://atlas.org/")));
        assertNull(sources(edit).typed("https://atlas.org/"));
        assertNull(sources(add(null,"password: SyntheticNotARealSecret123 https://atlas.org/")).typed("https://atlas.org/"));
    }

    @Test void aCorrectionKeepsThePriorWebRestrictionSeparateFromOtherAuthority() {
        var first=add(null,"Chỉ dùng trang atlas.org. Không rời trang atlas.org.");
        String edit="Viết ngắn hơn.";
        var rules=sources(add(first,edit)).constraints(edit);
        assertTrue(WebReadback.locked(rules));
        assertEquals("atlas.org",WebReadback.source(rules));
        var replacement=sources(add(first,"Đổi sang trang nova.org"));
        assertFalse(WebReadback.locked(replacement.constraints("Đổi sang trang nova.org")));
        assertNull(replacement.typed("https://atlas.org/"));
    }

    @Test void explicitReplacementInTheSameSentenceDoesNotReviveTheReplacedUrl() {
        var next=sources(add(add(null,"Read https://old.example.org/"),
                "Replace https://old.example.org/ with https://new.example.org/"));
        assertNull(next.typed("https://old.example.org/"));
        assertNotNull(next.typed("https://new.example.org/"));
    }

    @Test void sentenceAfterAnExistingWindowLimitStillCarriesTheOwnersExactAddress() {
        var address="https://example.org/Intro?a=2&b=3";
        for(String prefix:List.of("Chỉ dùng cửa sổ trình duyệt đang mở, không mở cửa sổ khác. Trên ",
                "Đừng mở thêm cửa sổ mới! Đọc ", "Do not open another window. Read ",
                "Only use the current window, don't open any new windows. Go to ")) {
            var words=prefix+address+" rồi cho biết kết quả.";
            assertTrue(ExistingWindowIntent.requested(words),prefix);
            var dest=sources(add(null,words));
            assertNotNull(dest.typed(address),prefix);
            assertNull(dest.typed(address+"0"),prefix);
            assertNull(dest.typed("https://example.org/intro?a=2&b=3"),prefix);
            assertNull(dest.typed("https://elsewhere.org/"),prefix);
        }
    }

    @Test void negatingAnAddressOrNotNamingItCannotAuthorizeThatDestination() {
        String denied="https://secret.example.org/";
        for (String words:List.of("Không mở "+denied+" dù chỉ một lần.",
                "Không mở cửa sổ khác. Không mở "+denied+" mà chỉ đọc trang này.",
                "Không mở cửa sổ khác tại "+denied+". Làm theo giới hạn đó.",
                "Do not open another window. Do not open "+denied,
                "Don't open a new window with "+denied+". Stay here.",
                "Không mở cửa sổ khác. Đọc tiêu đề hiện tại.")) {
            assertNull(sources(add(null,words)).typed(denied),words);
        }
        var site=sources(add(null,"Do not open a new window. Read https://public.example.org/ but do not open "+denied));
        assertNotNull(site.typed("https://public.example.org/"));
        assertNull(site.typed(denied));
        assertNull(site.launch(proposal("window","https://window.org/")));
    }

    @Test void aNameMentionedToRevokeItDoesNotAuthorizeIt() {
        var task=add(null,"Mở Atlas");
        var edit=sources(add(task,"Đừng mở Atlas, mở Nova"));
        assertNull(edit.launch(proposal("Atlas","https://atlas.org/")));
        assertNotNull(edit.launch(proposal("Nova","https://nova.org/")));
        var literal=sources(add(task,"Không dùng https://atlas.org/"));
        assertNull(literal.typed("https://atlas.org/"));
        var punctuated=sources(add(null,"Đọc https://atlas.org/A,B?q=One,Two"));
        assertNotNull(punctuated.typed("https://atlas.org/A,B?q=One,Two"));
        assertNull(punctuated.typed("https://atlas.org/A"));
    }

    @Test void priorWebFactsNeitherUndoRedactionNorCopyAnythingFromToolOutput() {
        String command="Open Atlas";
        var retained=sources(add(add(null,command),"Same site, more detail"));
        var prior=NativeMessage.user("Earlier goal: \"Open Atlas\"\nSame site, more detail");
        var untrusted=NativeMessage.tool("probe","\"Open Other\" and https://other.org/");
        String projected=retained.visibleQuotes(List.of(prior,untrusted));
        assertTrue(projected.contains("priorOwnerWebQuotes"));
        assertTrue(projected.contains(command));
        assertFalse(projected.contains("Other"));
        assertEquals("",retained.visibleQuotes(List.of(NativeMessage.user("Earlier goal: \"Open …\""),untrusted)));
        assertEquals("",retained.visibleQuotes(List.of(NativeMessage.tool("probe","\"Open Atlas\""))));
        assertNull(retained.launch(proposal("Other","https://other.org/")));
    }
}
