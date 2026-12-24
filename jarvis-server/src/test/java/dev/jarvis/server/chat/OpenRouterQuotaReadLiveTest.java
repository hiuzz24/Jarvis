package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

/** Explicitly approved account metadata GET only. No chat/completions or model execution. */
@EnabledIfEnvironmentVariable(named="NEXA_OPENROUTER_QUOTA_READ_APPROVED",matches="1")
class OpenRouterQuotaReadLiveTest {
    @Test void readQuotaFromProviderWithoutInference()throws Exception {
        var json=AgentProtocol.mapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var quota=new OpenRouterQuota(new OpenRouterSettings(System.getenv("OPENROUTER_API_KEY"),5,4096),json);
        var snapshot=quota.refresh();
        assertNull(snapshot.errorCode(),"Provider quota GET must succeed");
        assertNotNull(snapshot.dailyRemaining(),"Provider must report a shared balance for this smoke check");
        String text=json.writerWithDefaultPrettyPrinter().writeValueAsString(snapshot);
        assertTrue(text.contains(snapshot.checkedAt().toString()));
        Files.writeString(Path.of("D:/jarvis/.local/openrouter-quota/java-quota-snapshot.json"),text,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        System.out.println("OPENROUTER_QUOTA dailyUsed="+snapshot.dailyUsed()+" remaining="+snapshot.dailyRemaining()+" limit="+snapshot.dailyLimit());
    }
}
