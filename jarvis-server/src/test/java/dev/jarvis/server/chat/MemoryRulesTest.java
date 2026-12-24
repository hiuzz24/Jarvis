package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MemoryRulesTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();

    @Test
    void acceptsShortPersonalFactsAndNormalizesWhitespaceAndKind() {
        var clean = MemoryRules.clean(" project ", "  Dự án   chính\n là NEXA ở D:/jarvis  ");
        assertEquals("PROJECT", clean.kind());
        assertEquals("Dự án chính là NEXA ở D:/jarvis", clean.content());
        assertEquals("NOTE", MemoryRules.clean(null, "Gọi tôi là anh Hiếu").kind());
    }

    @Test
    void rejectsEmptyLongSecretAndUnknownKinds() {
        for (String bad : new String[]{"", "   ", "x".repeat(201), "mật khẩu là password: hunter2", "token=abc123456789",
                "Bearer abcdef123456", "sk-abcdefgh12345678", "a\u0007b"}) {
            assertThrows(IllegalArgumentException.class, () -> MemoryRules.clean("NOTE", bad), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> MemoryRules.clean("SECRET", "ok"));
        assertThrows(IllegalArgumentException.class, () -> MemoryRules.clean("NOTE", null));
        assertEquals(200, MemoryRules.clean("NOTE", "x".repeat(200)).content().length());
    }

    @Test void olderRelevantAliasBeatsNewNoiseAndUnsafeRows() {
        var all=new ArrayList<MemoryStore.Item>();
        for(int i=0;i<30;i++)all.add(item("NOTE","other "+i));
        all.add(item("PREFERENCE","light theme"));
        all.add(item("ALIAS","Studio = Blue Music"));
        all.add(item("APP","Studio = Blue Music"));
        all.add(item("NOTE","Studio password: hunter2"));
        var out=MemoryContext.relevant(all,"Studio",JSON);
        assertEquals(2,out.size());
        assertEquals("ALIAS",out.get(0).path("kind").asText());
        assertFalse(out.toString().contains("hunter2"));
    }

    @Test
    void contextKeepsAtMostEightSafeItemsUnderTheByteBudget() {
        var items = new ArrayList<MemoryStore.Item>();
        for (int i = 0; i < 20; i++) items.add(item("NOTE", "ghi nhớ số " + i));
        var out = MemoryContext.build(items, JSON);
        assertEquals(MemoryContext.MAX_ITEMS, out.size());
        assertEquals("ghi nhớ số 0", out.get(0).path("content").asText());
        assertFalse(out.get(0).has("id"));

        var big = new ArrayList<MemoryStore.Item>();
        for (int i = 0; i < 8; i++) big.add(item("NOTE", ("m" + i).repeat(100)));
        var capped = MemoryContext.build(big, JSON);
        assertTrue(ChatText.bytes(capped.toString()) <= MemoryContext.MAX_BYTES);
        assertTrue(capped.size() < 8);
    }

    @Test
    void contextNeverSendsAnItemThatWouldBeRejectedToday() {
        var out = MemoryContext.build(List.of(item("NOTE", "password: hunter2"), item("BAD", "ok"), item("HABIT", "Dùng Brave")), JSON);
        assertEquals(1, out.size());
        assertEquals("Dùng Brave", out.get(0).path("content").asText());
        assertEquals(0, MemoryContext.build(List.of(), JSON).size());
    }

    private static MemoryStore.Item item(String kind, String content) {
        return new MemoryStore.Item(UUID.randomUUID(), kind, content, OffsetDateTime.now());
    }
}
