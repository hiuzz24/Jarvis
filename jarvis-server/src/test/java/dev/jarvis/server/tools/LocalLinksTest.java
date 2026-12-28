package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalLinksTest {
    @Test void exactLocalHrefIsBoundToDeviceOwnerRequestObservationAndRefAndRemovedBeforePersistence() {
        ToolHistory history=new ToolHistory(null);
        var owner=UUID.randomUUID();
        var device=UUID.randomUUID();
        var request=UUID.randomUUID();
        String exact="https://example.org/Path/Case?a=%2B";
        var raw=AgentProtocol.mapper().createObjectNode().put("bindingId","win_1234567812345678")
                .put("snapshotId","uia_1234567812345678").put("pageHostHash","b".repeat(64));
        raw.putArray("refs").addObject().put("r","u3").put("k","link").put("localLink",exact);
        var safe=history.retainLinks(owner,device,request,raw,true);
        assertTrue(safe.at("/refs/0/linkAvailable").asBoolean());
        assertFalse(safe.toString().contains("Path"));
        assertFalse(safe.toString().contains("localLink"));
        assertEquals(exact,history.destination(owner,device,request,safe,"u3"));
        assertNull(history.destination(owner,UUID.randomUUID(),request,safe,"u3"));
        assertNull(history.destination(UUID.randomUUID(),device,request,safe,"u3"));
        assertNull(history.destination(owner,device,UUID.randomUUID(),safe,"u3"));
        assertNull(history.destination(owner,device,request,safe,"u2"));
        assertNull(history.destination(owner,device,request,raw.deepCopy().put("snapshotId","uia_other"),"u3"));
        assertNull(history.destination(owner,device,request,raw.deepCopy().put("bindingId","win_other"),"u3"));
        assertNull(history.destination(owner,device,request,raw.deepCopy().put("pageHostHash","a".repeat(64)),"u3"));
        var rejected=history.retainLinks(owner,device,request,raw,false);
        assertFalse(rejected.at("/refs/0/linkAvailable").asBoolean());
        assertNull(history.destination(owner,device,request,safe,"u3"));
    }
}
