package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DocumentSafetyTest {
    private ObjectNode data(String address) {
        return AgentProtocol.mapper().createObjectNode().put("documentHost","example.org")
                .put("documentAddress",address).put("surfaceText","News");
    }
    @Test void httpRejectsSubmissionAndTypingEvenWithTheSameHostAndPermit() {
        var page=DocumentSafety.read(data("http://example.org/"));
        var snapshot=new WindowsUiaInspector.SnapshotResult(WindowsUiaInspector.SnapshotState.OK,List.of(),false,
                "",BrowserDestination.hostDigest(page.host()),null,List.of(),page);
        for(String action:List.of("type","type_and_submit","hotkey","click_and_type")) {
            var denied=WindowsUiaInspector.domainRefusal(Map.of("action",action,"text","CTRL+V",
                    "expected_host_hash",snapshot.pageHostHash()),snapshot);
            assertEquals("BROWSER_HTTP_READ_ONLY",denied.path("reason").asText());
            assertEquals("false",denied.path("effectOccurred").asText());
        }
        assertNull(WindowsUiaInspector.domainRefusal(Map.of("action","scroll","expected_host_hash",snapshot.pageHostHash()),snapshot));
        assertEquals("BROWSER_DOMAIN_CHANGED",WindowsUiaInspector.domainRefusal(
                Map.of("action","click","expected_host_hash","x"),snapshot).path("reason").asText());
    }

    @Test void securityWarningsAreTerminalAndNoLinkIsCollected() {
        var input=data("https://example.org").put("surfaceText","Microsoft Defender SmartScreen");
        input.putArray("refs").addObject().put("runtimeId","1").put("kind","link").put("documentLink","https://example.net/");
        var state=DocumentSafety.read(input);
        assertEquals(PublicNavigation.Verdict.WARNING,state.verdict());
        assertTrue(state.links().isEmpty());
        assertEquals("BROWSER_SECURITY_WARNING",DocumentSafety.denial(Map.of("action","click"),state));
        state=DocumentSafety.read(input.put("surfaceText","Click Allow to continue"));
        assertEquals("BROWSER_LEAVE_PAGE",DocumentSafety.denial(Map.of("action","click"),state));
        assertNull(DocumentSafety.denial(Map.of("action","hotkey","text","ALT+LEFT"),state));
    }

    @Test void onlyRealUniqueLinkValuesTravelInTheLocalWireField() {
        String url="https://sample.org/News?view=Public";
        var input=data("https://example.org/path-no-echo?q=123");
        var refs=input.putArray("refs");
        var ref=refs.addObject().put("runtimeId","9,4").put("kind","link").put("name","article").put("documentLink",url);
        refs.addObject().put("runtimeId","9,5").put("kind","button").put("name",url).put("documentLink",url);
        refs.addObject().put("runtimeId","9,6").put("kind","link").put("name",url);
        refs.addObject().put("runtimeId","9,7").put("kind","link").put("name","bad.org").put("documentLink",url);
        var page=DocumentSafety.read(input);
        assertEquals(Map.of("9,4",url),page.links());
        assertFalse(page.toString().contains("News"));
        var row=new WindowsUiaInspector.RawRef("9,4","link","article",List.of("invoke"),false,"","",null,null,null,null);
        var snapshot=new WindowsUiaInspector.SnapshotResult(WindowsUiaInspector.SnapshotState.OK,List.of(row),false,
                "",BrowserDestination.hostDigest("example.org"),null,List.of(),page);
        var packed=WindowsUiaInspector.pack("win_1234567812345678","uia_1234567812345678","browser","title",null,
                snapshot,0,r->true).out();
        assertEquals(url,packed.at("/refs/0/localLink").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot",packed));
        assertFalse(packed.toString().contains("no-echo"));
        refs.add(ref.deepCopy());
        assertTrue(DocumentSafety.read(input).links().isEmpty());
    }

    @Test void siteQueryDoesNotReplaceTheRealHostOrMintARef() {
        String actual="https://example.org/search?q=site%3Amanual.example.net+reader+help";
        var input=data(actual);
        input.putArray("refs").addObject().put("runtimeId","4").put("kind","link")
                .put("documentLink",actual).put("name","current page");
        var page=DocumentSafety.read(input);
        assertEquals(PublicNavigation.Verdict.HTTPS,page.verdict());
        assertEquals("example.org",page.host());
        assertTrue(page.links().isEmpty());
        assertFalse(page.toString().contains("manual.example.net"));
        assertEquals(PublicNavigation.Verdict.BLOCK,DocumentSafety.read(
                input.put("documentHost","manual.example.net")).verdict());
        input.put("documentHost","example.org").put("documentAddress",actual.replace("https:","http:"));
        assertEquals("BROWSER_HTTP_READ_ONLY",DocumentSafety.denial(
                Map.of("action","type_and_submit","text","hello"),DocumentSafety.read(input)));
    }
}
