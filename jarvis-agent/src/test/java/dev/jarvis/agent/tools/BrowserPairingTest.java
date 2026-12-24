package dev.jarvis.agent.tools;
import dev.jarvis.shared.protocol.AgentProtocol;
import java.util.*;
import java.security.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class BrowserPairingTest {
    @Test void explicitConsentLockedWrongOriginReplayAndDenial() throws Exception {
        var generator=KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        var pub=Base64.getEncoder().encodeToString(generator.generateKeyPair().getPublic().getEncoded());
        var stored=new ArrayList<String>();
        for(String state:List.of("deny","locked","approved")){
            var pairing=new BrowserPairing((b,n)->n.matches("[0-9A-F]{8}")&&!state.equals("deny"),(b,k)->stored.add(b));
            var offer=pairing.begin("brave","test",pub);
            assertThrows(GeneralSecurityException.class,()->pairing.finish("brave","other",offer.id(),()->true));
            assertThrows(GeneralSecurityException.class,()->pairing.finish("edge","test",offer.id(),()->true));
            if(state.equals("approved"))assertNotNull(pairing.finish("brave","test",offer.id(),()->true));
            else assertThrows(GeneralSecurityException.class,()->pairing.finish("brave","test",offer.id(),()->!state.equals("locked")));
            assertThrows(GeneralSecurityException.class,()->pairing.finish("brave","test",offer.id(),()->true));
        }
        assertEquals(List.of("brave"),stored);
    }
    @Test void heartbeatCannotCarryTabData() throws Exception {
        String now=java.time.Instant.now().toString();
        var json=AgentProtocol.mapper();
        var old=new AgentProtocol.Heartbeat(1,now);
        assertFalse(json.writeValueAsString(old).contains("connectedBrowsers"));
        var next=new AgentProtocol.Heartbeat(2,now,List.of("brave"));
        assertEquals(next,json.readValue(json.writeValueAsBytes(next),AgentProtocol.Message.class));
        assertThrows(IllegalArgumentException.class,()->new AgentProtocol.Heartbeat(3,now,List.of("private text")));
    }
}
