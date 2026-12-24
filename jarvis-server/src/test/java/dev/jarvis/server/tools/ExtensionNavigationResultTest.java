package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExtensionNavigationResultTest {
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON=AgentProtocol.mapper();
    @Test void normalReceiptMustMatchApprovedBrowserDestinationAndMode() {
        var args=JSON.createObjectNode().put("browser","brave").put("mode","normal").put("url","https://www.youtube.com/");
        var tool=mock(ToolHistory.View.class);when(tool.toolCode()).thenReturn("browser_open_in");when(tool.arguments()).thenReturn(args);
        var receipt=JSON.createObjectNode().put("browser","brave").put("navigationReceipt","extension").put("url","https://www.youtube.com/");
        assertNull(ToolResults.resultFailure(tool,receipt));
        assertNotNull(ToolResults.resultFailure(tool,receipt.deepCopy().put("browser","edge")));
        assertNotNull(ToolResults.resultFailure(tool,receipt.deepCopy().put("url","https://www.youtube.com/watch?v=abcdefghijk")));
        args.put("mode","managed"); assertNotNull(ToolResults.resultFailure(tool,receipt));
    }
    @Test void searchReceiptDoesNotBecomeVerifiedListAndCannotChangeSiteOrFamily() {
        var args=JSON.createObjectNode().put("browser","brave").put("site","youtube");
        var tool=mock(ToolHistory.View.class);when(tool.toolCode()).thenReturn("site_search");when(tool.arguments()).thenReturn(args);
        var receipt=JSON.createObjectNode().put("browser","brave").put("site","youtube").put("navigationReceipt","extension");
        assertNull(ToolResults.resultFailure(tool,receipt));
        assertNotNull(ToolResults.resultFailure(tool,receipt.deepCopy().put("browser","edge")));
        assertNotNull(ToolResults.resultFailure(tool,receipt.deepCopy().put("site","github")));
        assertNotNull(ToolResults.resultFailure(tool,receipt.deepCopy().put("navigationReceipt","verified")));
        assertFalse(receipt.has("videos"));
    }
}
