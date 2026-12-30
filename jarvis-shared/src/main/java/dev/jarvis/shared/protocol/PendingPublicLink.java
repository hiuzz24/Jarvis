package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;

/** A verified public link was clicked once. This proof authorizes only a bound read. */
public final class PendingPublicLink {
    private PendingPublicLink() {}
    public static final String FIELD = "pendingLink";
    public static final String WAIT = "PUBLIC_LINK_LOADING";
    public static final String BIND = "read_after_link";

    public static boolean valid(JsonNode out) {
        if (out==null || !out.isObject() || !"click".equals(out.path("action").textValue())
                || !"LOCAL_UI".equals(out.path("effectClass").textValue())
                || !"SENT_UNVERIFIED".equals(out.path("status").textValue())
                || !"unknown".equals(out.path("effectOccurred").textValue())
                || !"UNVERIFIED".equals(out.path("verification").textValue())
                || !WAIT.equals(out.path("reason").textValue())
                || !out.path("bindingId").asText("").matches("win_[0-9a-f]{16}")
                || !out.path("snapshotId").asText("").matches("uia_[0-9a-f]{16}")
                || !out.path("ref").asText("").matches("u[1-9][0-9]{0,5}")
                || out.has("targetState") && !"TRACKED".equals(out.path("targetState").textValue())
                || out.has("transition") && !"UNKNOWN".equals(out.path("transition").textValue())) return false;
        for (var names=out.fieldNames();names.hasNext();)
            if (!Set.of("status","action","effectClass","bindingId","snapshotId","ref","effectOccurred",
                    "verification","targetState","transition","reason",FIELD).contains(names.next())) return false;
        var fact=out.path(FIELD);
        if (!fact.isObject() || fact.size()!=2) return false;
        String from=fact.path("from").textValue(), to=fact.path("to").textValue();
        return from!=null && to!=null && from.equals(BrowserLinkPolicy.publicHost(from))
                && to.equals(BrowserLinkPolicy.publicHost(to)) && BrowserLinkPolicy.permittedPair(from,to);
    }

    public static String token(String key,String snapshot) {
        if (key==null || snapshot==null || !key.matches("ww_[0-9a-f]{32}")
                || !snapshot.matches("uia_[0-9a-f]{16}")) return null;
        return key+"."+snapshot;
    }
}
