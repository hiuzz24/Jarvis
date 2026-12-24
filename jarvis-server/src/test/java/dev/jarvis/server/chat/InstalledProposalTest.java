package dev.jarvis.server.chat;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InstalledProposalTest {
    @Test void summaryRequiresVerifiedVisibleWindow() {
        var m=dev.jarvis.shared.protocol.AgentProtocol.mapper();
        var result=m.createObjectNode().put("status","verified");
        var data=result.putObject("data").put("name","Example");
        var calls=java.util.List.of(new LoopStore.Call("a",0,"open_application",m.createObjectNode(),"","", "FINAL",null,result));
        assertFalse(LoopCoordinator.summary(calls,null).contains("Đã mở Example"));
        data.put("windowVerified",true);
        assertTrue(LoopCoordinator.summary(calls,null).contains("Đã mở Example"));
        result.put("status","failed");
        assertFalse(LoopCoordinator.summary(calls,null).contains("Đã mở Example"));
    }

    @Test void acceptsDisplayNamesOnly(){
        var m=dev.jarvis.shared.protocol.AgentProtocol.mapper();
        for(String name:java.util.List.of("Camera","Paint","Windows Media Player","Đồng hồ")){
            var arg=m.createObjectNode().put("appKey",name).put("mode","installed");
            assertNull(NativeToolSchema.validationError("open_application",arg));
            assertNull(dev.jarvis.shared.protocol.ToolCatalog.arguments("open_application",arg));
            assertNotNull(NativeToolSchema.validationError("open_application",arg.put("fingerprint","forged")));
        }
        for(String bad:java.util.List.of("cmd.exe","file:///C:/test","app & start","http://x","../name"," ")){
            assertFalse(NativeToolSchema.validDisplayName(bad));
        }
    }
    @org.junit.jupiter.api.Test void messengerNavigationRequiresDestination() {
        org.junit.jupiter.api.Assertions.assertTrue(LoopCoordinator.messengerTarget("https://www.facebook.com/messages/"));
        for(String url : java.util.List.of("https://www.facebook.com/login.php?next=/messages/",
                "https://www.facebook.com.evil.test/messages/", "https://facebook.com/messages/../login",
                "https://facebook.com@evil.test/messages/", "bad url", "https://facebook.com/messages-redirect"))
            org.junit.jupiter.api.Assertions.assertFalse(LoopCoordinator.messengerTarget(url));
    }
    @org.junit.jupiter.api.Test void budgetStopNeverInventsCompletion() {
        var summary=LoopCoordinator.summary(java.util.List.of(),"CLOUD_TOKEN_BUDGET");
        org.junit.jupiter.api.Assertions.assertTrue(summary.contains("hạn mức"));
    }
}
