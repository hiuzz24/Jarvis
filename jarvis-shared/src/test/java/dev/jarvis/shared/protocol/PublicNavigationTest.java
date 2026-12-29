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

    @Test void aSiteOperatorInTheCurrentDocumentIsSearchTextNotAnAppProtocol() {
        for (String q : List.of("site%3Adocs.example.org+open+guide", "SITE:example.org%20tr%C3%ACnh%20%C4%91%E1%BB%8Dc",
                "site%3Anews.example.co.uk%20reader%20guide")) {
            String current="https://search.example.net/results?lang=en&q="+q+"&page=2";
            assertEquals(PublicNavigation.Verdict.HTTPS, PublicNavigation.document(current,"results"));
            assertEquals(PublicNavigation.Verdict.HTTP, PublicNavigation.document(
                    current.replace("https:", "http:"), "results"));
            // An observed document may be read. This text grants no right to open the address.
            assertEquals(PublicNavigation.Verdict.BLOCK,PublicNavigation.review(null,current,"",false));
            assertEquals(REFUSE,from(current));
            assertFalse(PublicNavigation.launchable(current));
        }
    }

    @Test void searchOperatorsCannotHideAnApplicationRedirectOrInternalAddress() {
        String root="https://search.example.net/results?";
        for (String value : List.of("site%3Aexample.org+topic", "site:example.org%20some+words")) {
            for (String extra : List.of("url=", "u=", "next=", "redirect_uri=")) {
                assertFalse(PublicNavigation.document(root+extra+value,"").readable());
                assertFalse(PublicNavigation.document(root+extra+"http%3A%2F%2Flocalhost&q="+value,"").readable());
                assertFalse(PublicNavigation.document(root+"q="+value+"&"+extra+"javascript:alert(1)","").readable());
                assertFalse(PublicNavigation.document(root+extra+"https%3A%2F%2Fexample.org%2F%3Fq%3D"+
                        java.net.URLEncoder.encode(value,java.nio.charset.StandardCharsets.UTF_8),"").readable());
            }
        }
        for (String q : List.of("javascript:alert(1)", "file:///x", "app:example.org+terms", "data:text/plain,x",
                "site:example.org","site:localhost+terms","site:127.0.0.1+terms","site:10.0.0.1+words",
                "site:x.local+word","site:example.org:8080+term","site:x@example.org+terms",
                "site:xn--bad-9ta.org+term","site:example.org+%2F%2Ffoo.net","site:example.org+file%3A%2F%2Fx",
                "site:example.org+%0Afoo","site:example.org+%252Ftest","site:example.org+terms&q=other",
                "other&q=site:example.org+words","site:example.org+https%3A%2F%2Flocalhost"))
            assertFalse(PublicNavigation.document(root+"q="+q,"").readable(),q);
    }

    @Test void currentSearchStillChecksSurfaceHostAndAccountPolicy() {
        String path="/find?q=site%3Adocs.example.org+reader+help";
        String address="https://search.example.net"+path;
        assertEquals(PublicNavigation.Verdict.WARNING,PublicNavigation.document(address,"Your connection is not private"));
        assertEquals(PublicNavigation.Verdict.LEAVE,PublicNavigation.document(address,"Please install this plugin"));
        assertEquals(PublicNavigation.Verdict.ASK,PublicNavigation.document(address.replace("reader","account"),""));
        assertEquals(PublicNavigation.Verdict.BLOCK,PublicNavigation.document(address+"&token=testvalue",""));
        assertEquals(PublicNavigation.Verdict.BLOCK,PublicNavigation.document("https://127.0.0.1"+path,""));
        assertEquals(PublicNavigation.Verdict.BLOCK,PublicNavigation.document("https://user@sample.net"+path,""));
        assertFalse(PublicNavigation.document("https://sample.net:8000"+path,"").readable());
    }
}
