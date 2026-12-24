package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class YoutubeNetworkPolicyTest {
 @Test void onlyTheBoundTimestampMayStandInForTheCanonicalVideo(){
    String u="https://www.youtube.com/watch?v=YE7VzlLtp-4";
    assertTrue(ManagedBrowser.boundVideo(u,null,u));
    assertTrue(ManagedBrowser.boundVideo(u,83,u+"&t=83s"));
    assertFalse(ManagedBrowser.boundVideo(u,null,u+"&t=83s"));
    for(String alt:new String[]{u,u+"&t=84s",u+"&t=83s&list=x",u.replace("YE7","XX7")+"&t=83s"})
        assertFalse(ManagedBrowser.boundVideo(u,83,alt));
    assertFalse(ManagedBrowser.boundVideo("https://evil.test",83,"https://evil.test&t=83s"));
 }
 @Test void permitsObservedVideoTransportOnlyAtBoundedEndpoint(){assertTrue(ManagedBrowser.youtubeRequestAllowed("https://rr1---sn-example.googlevideo.com/videoplayback?synthetic=1","POST"));assertFalse(ManagedBrowser.youtubeRequestAllowed("https://rr1.googlevideo.com/upload","POST"));assertFalse(ManagedBrowser.youtubeRequestAllowed("https://rr1.googlevideo.com/videoplayback","DELETE"));}
 @Test void rejectsLookalikesAndNonHttps(){for(String url:new String[]{"http://rr1.googlevideo.com/videoplayback","https://googlevideo.com.evil.test/videoplayback","https://rr1.googlevideo.com.evil.test/videoplayback","https://127.0.0.1/videoplayback","https://i.ytimg.com/videoplayback"})assertFalse(ManagedBrowser.youtubeRequestAllowed(url,"POST"),url);}
 @Test void preservesBoundedYoutubeApiAndReadOnlyAssets(){assertTrue(ManagedBrowser.youtubeRequestAllowed("https://www.youtube.com/youtubei/v1/player","POST"));assertFalse(ManagedBrowser.youtubeRequestAllowed("https://www.youtube.com/upload","POST"));assertTrue(ManagedBrowser.youtubeRequestAllowed("https://i.ytimg.com/image.jpg","GET"));}
}
