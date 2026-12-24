package dev.jarvis.server.chat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
class ScreeningLedgerTest {
    @TempDir Path temp;
    @Test void reservationsSurviveNewInstanceAndCapNeverResets() throws Exception {
        Path p=temp.resolve("ledger.ndjson");Files.writeString(p,"{\"usedBefore\":100,\"totalCap\":102}\n");
        assertEquals(101,new ScreeningLedger(p,100,102).reserve("first"));
        assertEquals(102,new ScreeningLedger(p,100,102).reserve("second"));
        assertThrows(java.io.IOException.class,()->new ScreeningLedger(p,100,102).reserve("blocked"));
        assertEquals(3,Files.readAllLines(p).size());
    }
    @Test void missingPartialCorruptOrChangedAuthorizationCannotSend() throws Exception {
        Path p=temp.resolve("ledger.ndjson");var ledger=new ScreeningLedger(p,100,140);
        assertThrows(java.io.IOException.class,()->ledger.reserve("missing"));
        Files.writeString(p,"{\"usedBefore\":100,\"totalCap\":140}");
        assertThrows(java.io.IOException.class,()->ledger.reserve("partial"));
        Files.writeString(p,"{\"usedBefore\":100,\"totalCap\":140}\n{\"ordinal\":102}\n");
        assertThrows(java.io.IOException.class,()->ledger.reserve("gap"));
        Files.writeString(p,"{\"usedBefore\":0,\"totalCap\":140}\n");
        assertThrows(java.io.IOException.class,()->ledger.reserve("reset"));
    }
    @Test void extensionIsAppendOnlyAndDoesNotResetUsage() throws Exception {
        Path p=temp.resolve("ledger.ndjson");
        String history="{\"usedBefore\":100,\"totalCap\":101}\n{\"ordinal\":101}\n";
        Files.writeString(p,history);
        assertThrows(java.io.IOException.class,()->new ScreeningLedger(p,100,103).reserve("no_grant"));
        Files.writeString(p,"{\"kind\":\"authorization_extension\",\"previousCap\":101,\"totalCap\":103,\"usedAtAuthorization\":101,\"authorization\":\"Owner approved two more\"}\n",StandardOpenOption.APPEND);
        assertEquals(102,new ScreeningLedger(p,100,103).reserve("after_grant"));
        assertEquals(103,new ScreeningLedger(p,100,103).reserve("last"));
        assertThrows(java.io.IOException.class,()->new ScreeningLedger(p,100,103).reserve("blocked"));
        assertThrows(java.io.IOException.class,()->new ScreeningLedger(p,100,101).reserve("old_process"));
        assertTrue(Files.readString(p).startsWith(history));
    }
    @Test void malformedExtensionFailsClosed() throws Exception {
        Path p=temp.resolve("ledger.ndjson");
        for(String bad:java.util.List.of(
                "{\"kind\":\"authorization_extension\",\"previousCap\":99,\"totalCap\":103,\"usedAtAuthorization\":100,\"authorization\":\"Owner\"}",
                "{\"kind\":\"authorization_extension\",\"previousCap\":101,\"totalCap\":103,\"usedAtAuthorization\":99,\"authorization\":\"Owner\"}",
                "{\"kind\":\"authorization_extension\",\"previousCap\":101,\"totalCap\":103,\"usedAtAuthorization\":100}")) {
            Files.writeString(p,"{\"usedBefore\":100,\"totalCap\":101}\n"+bad+"\n");
            assertThrows(java.io.IOException.class,()->new ScreeningLedger(p,100,103).reserve("invalid"));
        }
    }
}
