package dev.jarvis.shared.protocol;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.jarvis.shared.protocol.BrowserLinkPolicy.Decision.*;

class PublicNavigationTest {
    private static BrowserLinkPolicy.Decision from(String address) {
        return BrowserLinkPolicy.classify("www.python.org", address, "PUBLIC_READING");
    }

    @Test void publicNavigationIncludesSearchResultsCrossHostAndPublicGovernmentReading() {
        for (String u : List.of("https://docs.python.org/3/", "http://docs.python.org/",
                "https://unrelated.org/path?lang=vi", "https://portal.gov.uk/news",
                "https://www.bing.com/search?q=example", "https://www.bing.com/ck/a?u=https%3A%2F%2Fexample.org"))
            assertEquals(FOLLOW,from(u),u);
        assertEquals(REFUSE,BrowserLinkPolicy.classify("www.python.org","https://docs.python.org/", "HOST_ONLY"));
        assertEquals(KEEP_HOST,BrowserLinkPolicy.classify("www.python.org","https://python.org/", "HOST_ONLY"));
        assertEquals(FOLLOW,BrowserLinkPolicy.classify("a.github.io","https://b.github.io/", "PUBLIC_READING"));
        assertNotEquals(BrowserLinkPolicy.registeredDomain("a.github.io"),BrowserLinkPolicy.registeredDomain("b.github.io"));
    }

    @Test void unsafeTargetsAreNeverPublicEvenWhenModelSaysPublic() {
        for (String u : List.of("javascript:foo", "data:,X","file:///doc","example-app:open","//private",
                "http://localhost/foo","http://10.0.0.1","http://[::1]","http://127.1","https://2130706433",
                "https://local.internal/","https://x.localhost","https://user:password@example.org/",
                "https://@example.org/","https://docs.pyth0n.org","https://python.org.evil.net/",
                "https://xn--fake-3ya.org", "http://8.8.8.8", "https://example.org:4444/"))
            assertEquals(REFUSE,from(u),u);
        for (String u : List.of("https://other.net/login", "https://bank.example.com/",
                "https://wallet.example.org/","https://market.org/checkout","https://example.com/transfer/",
                "https://exchange.example.com", "https://example.org/install.msi","https://other.org/%6cogin"))
            assertEquals(ASK_OWNER,from(u),u);
    }

    @Test void redirectsNeedSearchProvenanceAndExactClaim() {
        String via="https://www.bing.com/ck/a?u=https%3A%2F%2Fexample.org%2F";
        assertEquals(PublicNavigation.Verdict.HTTPS,PublicNavigation.review("www.bing.com",via,"example.org",true));
        assertEquals(PublicNavigation.Verdict.ALTERNATIVE,PublicNavigation.review("www.bing.com",via,"example.org",false));
        assertEquals(PublicNavigation.Verdict.ALTERNATIVE,PublicNavigation.review("www.bing.com",via,"example.net",true));
        assertEquals(PublicNavigation.Verdict.ALTERNATIVE,PublicNavigation.review("www.bing.com","https://other.org","example.org",true));
        assertEquals(PublicNavigation.Verdict.BLOCK,PublicNavigation.review("www.bing.com","https://www.bing.com/go?url=http%3A%2F%2Flocalhost","",true));
        assertEquals(PublicNavigation.Verdict.ASK, PublicNavigation.review("foo.com","https://sample.net/","Đăng nhập",false));
        assertFalse(PublicNavigation.launchable("https://example.org/path?token=secret"));
        assertTrue(PublicNavigation.launchable("https://example.org/Test?q=word"));
    }

    @Test void certificateAndFraudWarningsBlockAndPressureRequiresLeaving() {
        for (String s:List.of("Microsoft Defender SmartScreen", "Your connection is not private",
                "Deceptive site ahead","NET::ERR_CERT_INVALID", "Trang web lừa đảo","Lỗi chứng chỉ"))
            assertEquals(PublicNavigation.Verdict.WARNING,PublicNavigation.document("https://example.org",s),s);
        for (String s:List.of("Please install this plugin", "Paste the following command",
                "Call technical support", "Enable notifications to continue","Bấm cho phép để tiếp tục"))
            assertEquals(PublicNavigation.Verdict.LEAVE,PublicNavigation.document("https://example.org",s),s);
        assertEquals(PublicNavigation.Verdict.HTTP,PublicNavigation.document("http://example.org","article"));
        assertEquals(PublicNavigation.Verdict.BLOCK,PublicNavigation.document("http://192.168.0.1","article"));
    }

    @Test void aFinalRedirectNeedsANewCheckedHostAndCannotExplainAwayALookalike() {
        var proof=dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode()
                .put("from","www.python.org").put("to","example.org").put("actual","www.iana.org");
        assertFalse(BrowserLinkPolicy.transition(proof));
        assertTrue(BrowserLinkPolicy.transition(proof.put("checked","HTTPS")));
        assertFalse(BrowserLinkPolicy.transition(proof.put("actual","www.example.com")));
        assertFalse(BrowserLinkPolicy.transition(proof.put("actual","127.0.0.1")));
    }
}
