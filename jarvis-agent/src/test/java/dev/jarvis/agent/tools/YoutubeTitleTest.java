package dev.jarvis.agent.tools;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class YoutubeTitleTest {
    @Test void exactThenPhraseThenAllTerms() {
        assertEquals(3,ManagedBrowser.titleRank("Big Buck Bunny","BIG BUCK BUNNY!"));
        assertEquals(2,ManagedBrowser.titleRank("Big Buck Bunny","Film: Big Buck Bunny (HD)"));
        assertEquals(1,ManagedBrowser.titleRank("Big Buck Bunny","Big Bunny Buck"));
        assertEquals(0,ManagedBrowser.titleRank("Big Buck Bunny","Big Bunny"));
    }
    @Test void accentsWordBoundariesAndSafety() {
        assertEquals(3,ManagedBrowser.titleRank("duong ve","Đường về"));
        assertEquals(0,ManagedBrowser.titleRank("cat","education"));
        assertEquals(0,ManagedBrowser.titleRank("film 2","film 20"));
        assertEquals(0,ManagedBrowser.titleRank("film","film 18+"));
        assertEquals(0,ManagedBrowser.titleRank("!!!","anything"));
        assertEquals(1,ManagedBrowser.titleRank(null,"Educational film"));
    }
}
