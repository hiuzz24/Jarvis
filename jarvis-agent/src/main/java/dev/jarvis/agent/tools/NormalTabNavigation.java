package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Default-off normal-profile navigation; ownership and local tab identities stay in the extension. */
final class NormalTabNavigation {
    static final String GATE = "nexa.personalTabs.ownership.enabled";
    @FunctionalInterface interface Identity { void validate(Map<String,String> args, BooleanSupplier permit) throws Exception; }
    @FunctionalInterface interface Bridge { JsonNode execute(Map<String,String> args, BooleanSupplier permit) throws Exception; }
    private final Identity identity;
    private final Bridge bridge;
    NormalTabNavigation(Identity identity, Bridge bridge) { this.identity=identity; this.bridge=bridge; }

    static boolean routes(boolean enabled, String code, Map<String,String> args) {
        if (!enabled || !Set.of("brave","edge","chrome").contains(args.getOrDefault("browser", ""))) return false;
        return "browser_open_in".equals(code) && "normal".equals(args.get("mode"))
                    && BrowserDestination.ownedYouTubeNavigation(args.get("url"))
                || "site_search".equals(code) && "youtube".equals(args.get("site"));
    }

    JsonNode execute(String code, Map<String,String> args, BooleanSupplier permit) throws Exception {
        if (!routes(true,code,args)) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        String url="site_search".equals(code) ? BrowserDestination.siteSearch(args.get("site"),args.get("query")) : args.get("url");
        if (!BrowserDestination.ownedYouTubeNavigation(url)) throw new ToolFailure(Error.URL_BLOCKED);
        WindowsTools.check(permit);
        identity.validate(args,permit);
        WindowsTools.check(permit);
        var response=bridge.execute(Map.of("browser",args.get("browser"),"action","navigate","url",url,"allowCreate","true"),permit);
        WindowsTools.check(permit);
        // Sent proves only dispatch. Local DOM/list/playback evidence is never fabricated here.
        if (!"sent".equals(response.path("state").asText())) throw new ToolFailure(Error.CONTENT_NOT_READY);
        var receipt=WindowsTools.JSON.objectNode().put("browser",args.get("browser"))
                .put("applicationId",args.get("applicationId")).put("navigationReceipt","extension");
        return "site_search".equals(code) ? receipt.put("site",args.get("site")) : receipt.put("url",url);
    }
}
