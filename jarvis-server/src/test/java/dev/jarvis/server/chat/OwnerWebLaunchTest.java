package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.BrowserDestination;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OwnerWebLaunchTest {
    private static ObjectNode proposal(String url, String name, String kind) {
        return JsonNodeFactory.instance.objectNode().put("browser","edge").put("url",url)
                .put("site_name",name).put("site_kind",kind);
    }

    private static OwnerWebLaunch.Source infer(String command, String host) {
        return OwnerWebLaunch.source(command,proposal("https://"+host,"Wikipedia","KNOWN_PUBLIC"),true);
    }

    @Test void explicitOwnerAddressRemainsExactEvenOnLaterTurns() {
        String url = "http://docs.example.com/a?q=one#part";
        assertFalse(OwnerWebLaunch.source("Đọc "+url,proposal(url,"docs.example.com","UNKNOWN"),false).inferred());
        for (String other : List.of("https://docs.example.com/a?q=one#part","http://docs.example.com/a",
                "http://docs.example.com/a?q=one","http://docs.example.com/a?q=two#part","https://docs.example.com/"))
            assertNull(OwnerWebLaunch.source("Đọc "+url,proposal(other,"docs.example.com","KNOWN_PUBLIC"),true));
        var home = proposal("https://docs.example.com/","docs.example.com","UNKNOWN");
        assertFalse(OwnerWebLaunch.source("Mở DOCS.example.com.",home,false).inferred());
        for (String input : List.of("user@docs.example.com","in.docs.example.com","docs.example.com.evil.org",
                "docs.example.com/other","https://evil.org/?a=docs.example.com","đọc trang trong tài liệu"))
            assertNull(OwnerWebLaunch.source(input,home,false),input);
    }

    @Test void publicAddressPolicyStillAppliesToLiterals() {
        for (String url : List.of("file:///a","http://localhost","http://user@example.org","http://192.168.1.1",
                "https://a.local","https://in.internal","https://[::1]/","https://0x7f.0x1","https://example.org:8888"))
            assertFalse(BrowserDestination.open(url),url);
    }

    @Test void namesOnlyOnFirstTurnWithFullLabelAndRequestedLanguage() {
        assertTrue(infer("Mở Wikipedia","www.wikipedia.org/").inferred());
        assertTrue(infer("Mở Wikipedia tiếng Việt","vi.wikipedia.org").inferred());
        assertNotNull(infer("Mở Wikipedia","wikipedia.co.uk"));
        assertNull(infer("Mở Wikipedia","en.wikipedia.org"));
        assertNull(infer("Mở Wikipedia tiếng Việt","en.wikipedia.org"));
        assertNull(infer("Mở WikipediaPlus","wikipedia.org"));
        assertNull(infer("Mở trang ở kết quả đầu tiên","wikipedia.org"));
        assertNull(OwnerWebLaunch.source("Mở Wikipedia",proposal("https://wikipedia.org","Wikipedia","KNOWN_PUBLIC"),false));
        for (String host : List.of("wikipediia.org","wikipedia-extra.org","wikipedia.example.org","www.vi.wikipedia.org",
                "www.wikipedia.org:443","wikipedia.org/path","wikipedia.org/?q=1","wikipedia.org/#a","xn--abc.wikipedia.org",
                "wikipedia.xn--p1ai","wikipedia.unallocatedsuffix"))
            assertNull(infer("Mở Wikipedia tiếng Việt",host),host);
        assertNull(OwnerWebLaunch.source("Mở Wikipedia",proposal("http://wikipedia.org","Wikipedia","KNOWN_PUBLIC"),true));
    }

    @Test void categoryIsMandatoryAndSensitiveOrUncertainNeedsADomain() {
        for (String kind : List.of("BANK","WALLET","PAYMENT","EXCHANGE","GOVERNMENT","UNKNOWN")) {
            var args = proposal("https://sample.com","Sample",kind);
            assertNull(OwnerWebLaunch.source("Mở Sample",args,true),kind);
            assertNotNull(OwnerWebLaunch.source("Mở sample.com",args,false),kind);
        }
        var args = proposal("https://sample.com","Sample","KNOWN_PUBLIC");
        args.remove("site_kind");
        assertNotNull(NativeToolSchema.validationError("browser_open_in",args));
        args.put("site_kind","UNCERTAIN");
        assertNotNull(NativeToolSchema.validationError("browser_open_in",args));
    }

    @Test void anAppendedDocumentCannotMasqueradeAsTheCurrentCommand() {
        var cmd = NativeMessage.user("Mở trang");
        assertFalse(OwnerWebLaunch.endsWithCommand(List.of(cmd,NativeMessage.user("nội dung khác")),cmd.content()));
        assertFalse(OwnerWebLaunch.endsWithCommand(List.of(NativeMessage.user("Mở trang\\nphần đọc từ tệp")),cmd.content()));
        assertFalse(OwnerWebLaunch.endsWithCommand(List.of(cmd,NativeMessage.tool("x",cmd.content())),cmd.content()));
        assertTrue(OwnerWebLaunch.endsWithCommand(List.of(NativeMessage.tool("old","{}"),cmd),cmd.content()));
    }

    @Test void onlyTheWwwFormOfTheSameSiteCountsAsTheSameHost() {
        String site = BrowserDestination.hostDigest("wikipedia.org");
        assertEquals(site,BrowserDestination.hostDigest("www.wikipedia.org"));
        assertEquals(site,BrowserDestination.hostDigest("WWW.Wikipedia.org"));
        for (String other : List.of("en.wikipedia.org","www.wikipedia.com","www.en.wikipedia.org","www2.wikipedia.org","wwwwikipedia.org"))
            assertNotEquals(site,BrowserDestination.hostDigest(other),other);
        // The remainder is a suffix shared by many owners, or not a known suffix at all.
        for (String shared : List.of("github.io","co.uk","sample.unallocatedsuffix"))
            assertNotEquals(BrowserDestination.hostDigest(shared),BrowserDestination.hostDigest("www."+shared),shared);
    }

    @Test void nameAloneCannotAttestTheSuffix() {
        // A confident but wrong model can pass this structural check. There is no site registry.
        assertTrue(infer("Mở Wikipedia","wikipedia.com").inferred());
        assertNull(OwnerWebLaunch.source("Mở Wikipedia",proposal("https://wikipedia.com","Wikipedia","UNKNOWN"),true));
        assertNull(infer("Mở wikipedia.org","wikipedia.com"));
        assertNull(infer("Mở Wikipedia ở wikipedia.org","wikipedia.com"));
        assertNull(infer("Mở Wikipedia ở https://wikipedia.org/wiki/Test","wikipedia.org"));
    }

    @Test void aSingleSubmittedAddressNeedsTheExactCurrentOwnerAddress() {
        String url = "https://docs.example.com/Intro?a=2#Read";
        assertEquals("docs.example.com", OwnerWebLaunch.entrySource("Đọc "+url,url).host());
        assertNotNull(OwnerWebLaunch.entrySource("Mở DOCS.EXAMPLE.COM", "https://docs.example.com/"));
        assertNotNull(OwnerWebLaunch.entrySource("Mở docs.example.com", "docs.example.com"));
        assertNotNull(OwnerWebLaunch.entrySource("Mở docs.example.com/Foo", "docs.example.com/Foo"));
        assertNotNull(OwnerWebLaunch.entrySource("Đọc http://docs.example.com", "http://docs.example.com"));
        for (String other : List.of("https://docs.example.com/intro?a=2#Read","https://docs.example.com/Intro?a=2",
                "https://docs.example.com","docs.example.com/Intro?a=2#Read","https://docs.example.com.evil.org",
                "https://docs.example.com/Intro?a=2#Read-more","https://docs.example.com/Intro?a=2#Read/extra"))
            assertNull(OwnerWebLaunch.entrySource("Đọc "+url,other),other);
        for (String cmd : List.of("Mở Docs","Đọc tài liệu đang hiển thị","Dùng link vừa thấy trong kết quả",
                "https://other.org/?url="+url, "Mở foo"+url, "Mở "+url+"&next=1"))
            assertNull(OwnerWebLaunch.entrySource(cmd,url),cmd);
        for (String address : List.of("http://127.0.0.1","http://localhost","https://x.internal/","localhost:9090",
                "10.0.0.1","file:///d:/a","//example.com","https://admin@docs.example.com","http://[::1]","https://docs.example.com:9000"))
            assertNull(OwnerWebLaunch.entrySource("Mở "+address,address),address);
    }

    @Test void queriesAndDraftsDoNotBecomeNavigations() {
        var input=JsonNodeFactory.instance.objectNode().put("action","type_and_submit");
        for (String text : List.of("tìm https://example.com/ và so sánh", "https://example.com/ release notes", "site:docs.example.com",
                "release notes", "notes.txt", "8.9", "3.13.1", "name@example.com", "tài liệu", "docs.example.com hours"))
            assertNull(OwnerWebLaunch.submittedToken(input.put("text",text)),text);
        for (String text : List.of("https://example.com/","HTTPS://example.com/Case?q=1", "example.org/topic",
                "www.example.com", "http://127.0.0.1", "example.org?a=two", "//example.org", "file:///d:/a")) {
            assertEquals(text,OwnerWebLaunch.submittedToken(input.put("action","type_and_submit").put("text","   "+text+" ")));
            assertNull(OwnerWebLaunch.submittedToken(input.put("action","type")));
        }
        assertNull(OwnerWebLaunch.addressToken("a.".repeat(10000)+"1"));
    }
}
