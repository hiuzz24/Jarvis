package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Resolves typed plan selectors only against verified evidence; never parses a user sentence. */
final class YouTubeSelection {
    private YouTubeSelection() {}
    static String resolve(JsonNode evidence, String selector) { return resolve(evidence,selector,null); }
    static String resolve(JsonNode evidence, String selector, String excludedUrl) {
        var chosen = resolveItem(evidence, selector, excludedUrl);
        return chosen == null ? null : chosen.url();
    }

    static Selected resolveItem(JsonNode evidence, String selector, String excludedUrl) {
        if(evidence==null||!"FOUND".equals(evidence.path("status").asText())||selector==null||selector.isEmpty()) return null;
        if("channel".equals(selector)) {
            String url = evidence.path("channel").path("url").asText(null);
            return url == null ? null : new Selected(url, evidence.path("channel").path("title").asText(null));
        }
        var results=evidence.path("videos");
        if(selector.matches("[1-5]")) {
            var item = results.path(Integer.parseInt(selector)-1);
            String url = item.path("url").asText(null);
            return url == null ? null : new Selected(url, item.path("title").asText(null));
        }
        if(selector.equals("random")||selector.equals("randomOther")) {
            var items=new ArrayList<Selected>();
            for(var result:results) {
                String url=result.path("url").asText(null);
                if(url!=null&&(!selector.equals("randomOther")||!url.equals(excludedUrl))) {
                    items.add(new Selected(url, result.path("title").asText(null)));
                }
            }
            return items.isEmpty()?null:items.get(ThreadLocalRandom.current().nextInt(items.size()));
        }
        if("any".equals(selector)) {
            if (results.isEmpty()) return null;
            var item = results.path(0);
            String url = item.path("url").asText(null);
            return url == null ? null : new Selected(url, item.path("title").asText(null));
        }
        if("single".equals(selector)) {
            if (results.size() != 1) return null;
            var item = results.get(0);
            String url = item.path("url").asText(null);
            return url == null ? null : new Selected(url, item.path("title").asText(null));
        }
        if(!selector.startsWith("title:")) return null;
        String needle = selector.substring(6).strip();
        if (needle.isEmpty()) return null;
        Selected match=null;
        for(var result:results) {
            String candidateTitle = result.path("title").asText("");
            if(!needle.equalsIgnoreCase(candidateTitle)) continue;
            if(match!=null) return null;
            String url=result.path("url").asText(null);
            if(url!=null) match = new Selected(url, candidateTitle);
        }
        if (match != null) return match;
        String folded = needle.toLowerCase(Locale.ROOT);
        for(var result:results) {
            String candidateTitle = result.path("title").asText("");
            if(!candidateTitle.toLowerCase(Locale.ROOT).contains(folded)) continue;
            if(match!=null) return null;
            String url=result.path("url").asText(null);
            if(url!=null) match = new Selected(url, candidateTitle);
        }
        return match;
    }

    record Selected(String url, String title) {}
}
