package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import java.util.Set;

/** Declared synthetic prerequisites for context-dependent corpus cases, never inferred from Owner text. */
final class PlannerAuditContext {
    private PlannerAuditContext() {}
    static String create(String id,String input) {
        var json=AgentProtocol.mapper();
        var root=json.createObjectNode().put("request",input).put("reviewAfterVerifiedTools",false)
                .put("serverTime","2026-12-10T15:00:00+07:00");
        // Fixture metadata only. A requested effect is not runtime proof of an existing player.
        root.put("recentManagedYouTubeVideo",Set.of("video-pause","video-resume","video-mute",
                "b3-seek_forward","b3-seek_back","b3-fullscreen","b3-captions","b3-speed_up",
                "b3-speed_down","b3-pip","b3-next_video").contains(id));
        root.putArray("personalTabBrowsers");
        root.putArray("memories");root.putArray("recentRequests");
        var actions=root.putArray("recentActions");
        if(Set.of("app-close-context","context-this-window").contains(id))
            actions.addObject().put("tool","open_application").put("name","Notepad").put("ageSeconds",10);
        if(id.equals("context-volume"))actions.addObject().put("tool","set_system_volume").put("currentVolume",50).put("muted",false).put("ageSeconds",10);
        if(id.equals("context-next-chunk"))actions.addObject().put("tool","read_text_file").put("root","DOCUMENTS").put("path","ghi chu.txt").put("chunk",0).put("totalChunks",5).put("ageSeconds",10);
        if(id.equals("web-summary")) {
            actions.addObject().put("tool","browser_open_in").put("browser","brave").put("ageSeconds",10);
            root.putObject("recentBrowserContext").put("browser","brave").put("searchContext","youtube").put("searchTarget","");
        }
        if(Set.of("video-first","video-number","video-random","video-other","video-reopen","video-channel").contains(id)) {
            var list=root.putObject("recentVideoList").put("browser","brave").put("channel","Synthetic Learning Channel");
            var items=list.putArray("items");
            // SINGLE is executable only for a unique result. Index/random fixtures still need five.
            int count = id.equals("video-reopen") ? 1 : 5;
            for(int i=1;i<=count;i++)items.addObject().put("index",i).put("title","Synthetic lesson "+i);
        }
        return root.toString();
    }
}
