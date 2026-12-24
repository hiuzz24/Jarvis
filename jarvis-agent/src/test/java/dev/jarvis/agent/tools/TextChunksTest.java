package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class TextChunksTest {
    @Test
    void splitsIntoSevenHundredCharacterPiecesAndFlagsTruncation() {
        String text = "a".repeat(1500);
        JsonNode first = TextChunks.chunk("note.txt", text, 0);
        assertEquals(700, first.path("text").asText().length());
        assertEquals(3, first.path("totalChunks").asInt());
        assertTrue(first.path("truncated").asBoolean());
        JsonNode last = TextChunks.chunk("note.txt", text, 2);
        assertEquals(100, last.path("text").asText().length());
        assertFalse(last.path("truncated").asBoolean());
        assertTrue(ToolCatalog.validOutput("read_text_file", first));
        assertTrue(ToolCatalog.validOutput("read_text_file", last));
        assertEquals("", TextChunks.chunk("note.txt", text, 9).path("text").asText());
    }

    @Test
    void masksSecretsAcrossTheWholeTextSoNoPieceIsRejected() {
        String text = "x".repeat(690) + " password: hunter2 " + "y".repeat(50);
        for (int chunk = 0; chunk < 2; chunk++) {
            JsonNode piece = TextChunks.chunk("n.txt", text, chunk);
            assertFalse(piece.path("text").asText().contains("hunter2"));
            assertTrue(ToolCatalog.validOutput("read_text_file", piece), "chunk " + chunk);
        }
    }

    @Test
    void worstCaseVietnameseTextStillFitsOneToolFrame() throws Exception {
        String text = "ệ".repeat(5000) + "\n".repeat(700);
        JsonNode piece = TextChunks.chunk("viet.txt", text, 0);
        int bytes = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(piece).length;
        assertTrue(bytes < 3000, "bytes=" + bytes);
        assertTrue(ToolCatalog.validOutput("read_text_file", piece));
    }

    @Test
    void readsFilesAndRejectsBinaryOversizedAndBadChunks(@TempDir Path dir) throws Exception {
        Path ok = dir.resolve("ok.txt");
        Files.writeString(ok, "Xin chào\r\nNEXA", StandardCharsets.UTF_8);
        JsonNode out = TextChunks.read(ok, "ok.txt", 0);
        assertEquals("Xin chào\nNEXA", out.path("text").asText());

        Path binary = dir.resolve("bin.txt");
        Files.write(binary, new byte[]{'a', 0, 'b'});
        assertEquals(Error.FILE_TYPE_BLOCKED, assertThrows(ToolFailure.class, () -> TextChunks.read(binary, "bin.txt", 0)).code);

        Path big = dir.resolve("big.txt");
        Files.write(big, new byte[(int) TextChunks.MAX_BYTES + 1]);
        assertEquals(Error.RESPONSE_TOO_LARGE, assertThrows(ToolFailure.class, () -> TextChunks.read(big, "big.txt", 0)).code);
        assertEquals(Error.INVALID_ARGUMENTS, assertThrows(ToolFailure.class, () -> TextChunks.read(ok, "ok.txt", 100)).code);
        assertEquals(Error.INVALID_ARGUMENTS, assertThrows(ToolFailure.class, () -> TextChunks.read(ok, "ok.txt", -1)).code);
    }

    @Test
    void finalReachableChunkStillReportsUnreadDataBeyondProtocolCap() {
        String raw = "ệ".repeat(TextChunks.MAX_CHUNKS * TextChunks.CHUNK_CHARS + 1);
        JsonNode capped = TextChunks.chunk("large.csv", raw, 99);
        assertEquals(100, capped.path("totalChunks").asInt());
        assertEquals(700, capped.path("text").asText().length());
        assertTrue(capped.path("truncated").asBoolean(), "The protocol cap must not imply EOF");
        assertTrue(ToolCatalog.validOutput("read_text_file", capped));
        JsonNode exact = TextChunks.chunk("exact.txt", raw.substring(1), 99);
        assertFalse(exact.path("truncated").asBoolean());
    }

    @Test
    void rejectsOversizedStreamWithoutReadingItToTheEnd() throws Exception {
        var consumed = new java.util.concurrent.atomic.AtomicInteger();
        var input = new java.io.InputStream() {
            public int read() { consumed.incrementAndGet(); return 'a'; }
        };
        assertEquals(Error.RESPONSE_TOO_LARGE,
                assertThrows(ToolFailure.class, () -> TextChunks.readBounded(input)).code);
        assertEquals(TextChunks.MAX_BYTES + 1, consumed.get());
        assertEquals(3, TextChunks.readBounded(new java.io.ByteArrayInputStream(new byte[3])).length);
    }

    @Test
    void rejectsInvalidChunkBeforeIntegerOverflow() {
        for (int chunk : new int[]{-1, 100, Integer.MAX_VALUE}) {
            assertEquals(Error.INVALID_ARGUMENTS,
                    assertThrows(ToolFailure.class, () -> TextChunks.chunk("x.csv", "a", chunk)).code);
        }
    }
}
