package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WebWindowKeysTest {
    private static WindowCandidate window(long hwnd,int pid,long start) {
        return new WindowCandidate(hwnd,pid,start,"browser","private title",true,false,false,false,false);
    }

    private static ObjectNode read(WebWindowKeys keys,WindowCandidate w,String host,long epoch) {
        var view=WindowsTools.JSON.objectNode().put("status","OK").put("truncated",false)
                .put("bindingId","win_aaaaaaaaaaaaaaaa").put("snapshotId","uia_abcdef1234567890")
                .put("title","").put("app","browser").put("webSafety","HTTPS")
                .put("pageHost",host).put("pageHostHash",BrowserDestination.hostDigest(host));
        view.putArray("refs").addObject().put("r","u1").put("k","button").put("n","").putArray("p").add("invoke");
        view.putArray("candidates");
        keys.annotate(view,w,epoch);
        assertTrue(ToolCatalog.validOutput("uia_snapshot",view));
        assertFalse(view.toString().contains("private title"));
        return view;
    }

    @Test void sameHostDoesNotProveSameWindowAndNewTaskCannotInheritTrust() {
        var keys=new WebWindowKeys();
        var w=window(935,81,15);
        var first=read(keys,w,"example.org",4).path("webWindowKey").asText();
        assertTrue(first.matches("ww_[0-9a-f]{32}"));
        assertEquals(first, read(keys,w,"example.com",4).path("webWindowKey").asText());
        for (var other:List.of(window(1,81,15),window(935,2,15),window(935,81,3)))
            assertNotEquals(first, read(keys,other,"example.org",4).path("webWindowKey").asText());
        assertNotEquals(first, read(keys,w,"example.org",5).path("webWindowKey").asText());
        assertNotEquals(first, read(new WebWindowKeys(),w,"example.org",4).path("webWindowKey").asText());
    }

    @Test void noKeyForMissingIdentityUnverifiedHostOrBlockedSurface() {
        var keys=new WebWindowKeys();
        for (var w:List.of(window(0,1,1),window(1,0,1),window(1,1,0),
                new WindowCandidate(1,1,1,"browser","",true,false,false,false,true)))
            assertFalse(read(keys,w,"example.org",0).has("webWindowKey"));
        var tree=read(keys,null,"example.org",0);
        var w=window(1,1,1);
        keys.annotate(tree.put("pageHost","example.net"),w,0);
        assertFalse(tree.has("webWindowKey"));
        tree.put("pageHost","example.org").put("webWindowKey","private title");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",tree));
        tree.remove("webWindowKey");
        keys.annotate(tree.put("webSafety","WARNING"),w,0);
        assertFalse(tree.has("webWindowKey"));
        tree.remove("pageHost");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",tree.put("webWindowKey","ww_"+"e".repeat(32))));
    }

    @Test void buttonMetadataIsDiagnosticOnlyAndNeverAcceptedOnAKeyOrRejection() {
        var out=WindowInputController.result("SENT_UNVERIFIED","win_aaaaaaaaaaaaaaaa","uia_abcdef1234567890","u1",
                "click","LOCAL_UI","unknown","UNVERIFIED","TEST");
        var e=new InputEmission();
        for(var scope:List.of("BROWSER","DOCUMENT")) {
            e.buttonScope(scope);
            assertEquals(scope,e.decorateClick(out).path("buttonScope").textValue());
            assertTrue(ToolCatalog.validOutput("window_input_action",out));
        }
        assertFalse(ToolCatalog.validOutput("window_input_action",out.deepCopy().put("buttonScope","arbitrary label")));
        assertFalse(ToolCatalog.validOutput("window_input_action",out.deepCopy().put("action","hotkey")));
        assertFalse(ToolCatalog.validOutput("window_input_action",out.deepCopy().put("status","UNKNOWN")));
    }
}
