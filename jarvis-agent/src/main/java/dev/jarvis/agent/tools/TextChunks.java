package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.nio.channels.Channels;
import java.util.Set;
import java.nio.file.Path;

/** Reads a small text file in fixed-size pieces that always fit one tool result. */
final class TextChunks {
    static final int CHUNK_CHARS = 700;
    static final long MAX_BYTES = 1_048_576L;
    static final int MAX_CHUNKS = 100;

    private TextChunks() {}

    static JsonNode read(Path file, String relativePath, int chunk) throws IOException {
        if (chunk < 0 || chunk >= MAX_CHUNKS) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        if (Files.size(file) > MAX_BYTES) throw new ToolFailure(Error.RESPONSE_TOO_LARGE);
        // Enforce the limit on bytes actually consumed: size() alone races a growing file.
        byte[] bytes;
        try (var channel = Files.newByteChannel(file, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
             var input = Channels.newInputStream(channel)) {
            bytes = readBounded(input);
        }
        for (byte b : bytes) if (b == 0) throw new ToolFailure(Error.FILE_TYPE_BLOCKED);
        String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes)).toString();
        return chunk(relativePath, text, chunk);
    }

    static byte[] readBounded(java.io.InputStream input) throws IOException {
        byte[] bytes = input.readNBytes((int) MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new ToolFailure(Error.RESPONSE_TOO_LARGE);
        return bytes;
    }

    static JsonNode chunk(String relativePath, String raw, int chunk) {
        if (chunk < 0 || chunk >= MAX_CHUNKS) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        // Mask secrets on the whole text first so a pattern cannot straddle two pieces.
        String text = ToolCatalog.redact(raw.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", " "));
        int points = text.codePointCount(0, text.length());
        int total = Math.max(1, Math.min(MAX_CHUNKS, (points + CHUNK_CHARS - 1) / CHUNK_CHARS));
        String piece = "";
        if (chunk * CHUNK_CHARS < points) {
            int start = text.offsetByCodePoints(0, chunk * CHUNK_CHARS);
            int end = text.offsetByCodePoints(start, Math.min(CHUNK_CHARS, points - chunk * CHUNK_CHARS));
            piece = text.substring(start, end);
        }
        if (ToolCatalog.sensitive(piece)) piece = ToolCatalog.redact(piece);
        var out = WindowsTools.JSON.objectNode();
        out.put("path", relativePath).put("chunk", chunk).put("totalChunks", total).put("text", piece)
                .put("truncated", (long) (chunk + 1) * CHUNK_CHARS < points);
        return out;
    }
}
