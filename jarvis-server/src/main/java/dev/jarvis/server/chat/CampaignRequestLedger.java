package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

/** Optional runtime campaign journal: reserve and fsync BEFORE provider transport. Missing/corrupt journals fail closed. */
final class CampaignRequestLedger {
    private final Path path;
    private final int baseline, cap;
    private final ObjectMapper json = new ObjectMapper();
    CampaignRequestLedger(Path path, int baseline, int cap) { this.path=path; this.baseline=baseline; this.cap=cap; }
    int reserve(String caseId) throws IOException {
        try (var file=FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE);
             var lock=file.tryLock()) {
            if(lock==null || file.size()>1048576) throw new IOException("CAMPAIGN_LEDGER_UNAVAILABLE");
            var bytes=ByteBuffer.allocate((int)file.size());
            while(bytes.hasRemaining()) if(file.read(bytes)<0) throw new IOException("CAMPAIGN_LEDGER_SHORT_READ");
            String content=new String(bytes.array(),java.nio.charset.StandardCharsets.UTF_8);
            if(!content.endsWith("\n")) throw new IOException("CAMPAIGN_LEDGER_PARTIAL_WRITE");
            var lines=content.split("\n");
            var auth=json.readTree(lines[0]);
            int effectiveCap=auth.path("totalCap").asInt(-1);
            if(auth.path("usedBefore").asInt(-1)!=baseline || effectiveCap<=baseline || effectiveCap>cap)
                throw new IOException("CAMPAIGN_AUTHORIZATION_MISMATCH");
            int used=baseline;
            for(int i=1;i<lines.length;i++) {
                var row=json.readTree(lines[i]);
                if("authorization_extension".equals(row.path("kind").asText())) {
                    int extended=row.path("totalCap").asInt(-1);
                    if(row.has("ordinal") || row.path("previousCap").asInt(-1)!=effectiveCap ||
                            row.path("usedAtAuthorization").asInt(-1)!=used || extended<=effectiveCap || extended>cap ||
                            row.path("authorization").asText().isBlank())throw new IOException("CAMPAIGN_EXTENSION_INVALID");
                    effectiveCap=extended;
                } else if(row.path("ordinal").asInt(-1)!=++used) throw new IOException("CAMPAIGN_LEDGER_SEQUENCE");
            }
            if(effectiveCap!=cap)throw new IOException("CAMPAIGN_AUTHORIZATION_MISMATCH");
            if(used>=cap) throw new IOException("CAMPAIGN_CAP_EXHAUSTED");
            var entry=json.createObjectNode().put("ordinal",used+1).put("caseId",caseId).put("at",Instant.now().toString());
            byte[] reservation=(entry.toString()+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            file.position(file.size());
            var pending=ByteBuffer.wrap(reservation);while(pending.hasRemaining())file.write(pending);
            file.force(true);
            return used+1;
        }
    }
}
