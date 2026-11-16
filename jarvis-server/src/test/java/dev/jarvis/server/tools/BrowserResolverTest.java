package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.ApplicationProtocol.Entry;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BrowserResolverTest {
    private static final String EDGE = "C:/Program Files (x86)/Microsoft/Edge/Application/";

    @Test void foldsVersionedAliasOnlyWithinSameInstallationWithMatchingDigest() {
        var canonical = edge(EDGE + "msedge.exe", "a", true);
        var alias = edge(EDGE + "157.0.4341.46/msedge.exe", "a", true);
        var beta = edge(EDGE.replace("/Edge/", "/Edge Beta/") + "msedge.exe", "b", true);
        var webview = edge(EDGE.replace("/Edge/", "/EdgeWebView/") + "msedgewebview2.exe", "c", true);
        assertEquals(canonical, BrowserResolver.select("edge", List.of(alias, webview, beta, canonical)).entry());
        assertEquals("BROWSER_AMBIGUOUS", BrowserResolver.select("edge",
                List.of(canonical, edge(alias.target(), "b", true))).error());
        assertEquals("BROWSER_IDENTITY_CHANGED", BrowserResolver.select("edge",
                List.of(canonical, edge(canonical.target(), "b", true))).error());
    }

    @Test void differentiatesMissingAndStaleAndRejectsDifferentRootsWithSameDigest() {
        var edge = edge(EDGE + "msedge.exe", "a", true);
        assertEquals("BROWSER_NOT_INSTALLED", BrowserResolver.select("brave", List.of(edge)).error());
        assertEquals("BROWSER_IDENTITY_INVALID", BrowserResolver.select("edge",
                List.of(edge(edge.target(), "a", false))).error());
        assertEquals("BROWSER_AMBIGUOUS", BrowserResolver.select("edge",
                List.of(edge, edge("D:/Another/Edge/Application/msedge.exe", "a", true))).error());
    }

    private static Entry edge(String path, String hash, boolean available) {
        return new Entry("a".repeat(64), "Microsoft Edge", "Microsoft Corporation", path, "EXE",
                "APP_PATHS", hash.repeat(64), available, available, "", "");
    }
}
