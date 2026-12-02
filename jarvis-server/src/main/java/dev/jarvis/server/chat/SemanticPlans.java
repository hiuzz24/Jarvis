package dev.jarvis.server.chat;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import dev.jarvis.server.tools.ToolRegistry;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import java.util.*;

/** Only machine protocol validation. Never reads the user's natural-language input. */
@Component
class SemanticPlans {
    private static final Logger LOG = LoggerFactory.getLogger(SemanticPlans.class);
    private static final Set<String> SUPPORTED_BROWSERS = Set.of("brave", "edge", "chrome", "firefox");
    private static final Set<String> REDUNDANT_LAUNCH_STEP_FIELDS = Set.of("tool", "arguments", "applicationQuery", "id");
    private static final Set<String> UNION_TOOL_KEYS = Set.of(
            "query", "channel", "view", "order", "url", "browser", "limit", "name",
            "percent", "delta", "drive", "root", "path", "extension", "folderName",
            "searchEngine", "absolutePath", "appKey", "action", "chunk", "text");
    private static final Set<String> REFERENCE_ECHO_KEYS = Set.of(
            "source", "kind", "selection", "index", "title", "excludePrevious",
            "playbackRequested", "id", "dependsOn");
    private static final Set<String> SYNTHETIC_PREVIOUS_ALIASES = Set.of(
            "0", "1", "#0", "step0", "step1", "step_0", "step_1",
            "search", "lookup", "previous", "youtube_entities");
    private static final Set<String> SYSTEM_GOAL_ALLOWLIST = Set.of(
            "get_system_metrics",
            "get_battery_information",
            "get_disk_information",
            "get_process_memory",
            "get_system_volume",
            "set_system_volume",
            "adjust_system_volume",
            "set_system_mute",
            "open_application",
            "close_application",
            "list_open_windows",
            "focus_window",
            "media_control",
            "lock_screen",
            "write_clipboard",
            "read_text_file");
    /** Tools whose application is named by the model in applicationQuery and resolved by Java. */
    private static final Set<String> APPLICATION_QUERY_TOOLS = Set.of("open_application", "close_application");
    private static final Set<String> OPEN_APPLICATION_ENUM_KEYS = loadOpenApplicationEnumKeys();

    private static Set<String> loadOpenApplicationEnumKeys() {
        var enums = ToolCatalog.get("open_application").inputSchema()
                .path("properties").path("appKey").path("enum");
        var keys = new java.util.HashSet<String>();
        enums.forEach(node -> {
            if (node.isTextual()) keys.add(node.asText());
        });
        return Set.copyOf(keys);
    }

    private final ObjectMapper json;
    SemanticPlans(ObjectMapper json) {
        this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    JsonNode catalog(List<ToolRegistry.Tool> registry) {
        var catalog = json.createArrayNode();
        for (var tool : registry) {
            if (!tool.enabled()) continue;
            var item = catalog.addObject().put("tool", tool.code()).put("purpose", tool.name());
            var schema=ToolCatalog.get(tool.code()).inputSchema().deepCopy();
            if (tool.code().equals("youtube_entities")) {
                ((ObjectNode)schema.path("properties").path("order")).set("enum",json.createArrayNode().add("relevance"));
            }
            if (schema instanceof ObjectNode object && (tool.code().equals("browser_open_in") || tool.code().equals("youtube_find") || tool.code().equals("youtube_media"))) {
                var properties=(ObjectNode)object.path("properties");
                properties.remove(List.of("applicationId","fingerprint","tabId"));
                var required=json.createArrayNode();
                for(var field:object.path("required")) if(!Set.of("applicationId","fingerprint","tabId").contains(field.asText())) required.add(field);
                object.set("required",required);
                if (tool.code().equals("browser_open_in")) {
                    properties.remove("mode");
                    // The typed reference alternative supplies the URL after evidence verification.
                    object.set("required", json.createArrayNode().add("browser"));
                }
            }
            if (schema instanceof ObjectNode object) object.remove(List.of("type", "additionalProperties"));
            item.set("args", schema);
            item.put("risk",tool.riskLevel());
            var result = item.putArray("result");
            tool.resultFields().fieldNames().forEachRemaining(result::add);


        }
        return catalog;
    }

    Decision proposal(String text, List<ToolRegistry.Tool> registry) {
        return proposal(text, registry, null);
    }

    Decision proposal(String text, List<ToolRegistry.Tool> registry, String request) {
        return parse(text, registry, request, true);
    }

    Decision parse(String text, List<ToolRegistry.Tool> registry) {
        return parse(text, registry, null, false);
    }

    private Decision parse(String text, List<ToolRegistry.Tool> registry, String request, boolean requireCurrentVersion) {
        try {
            if (text == null || text.length() > 16000) throw invalid();
            JsonNode root = json.readTree(repairEnvelope(unwrapJsonFence(text)));
            fields(root, Set.of("version", "requestType", "message", "steps", "continueAfterTools", "goal"), Set.of("requestType", "message", "steps"));
            if (root instanceof ObjectNode rootObject && rootObject.get("version") instanceof TextNode versionText) {
                String rawVersion = versionText.textValue();
                if ("2".equals(rawVersion) || "3".equals(rawVersion)) {
                    rootObject.put("version", "3".equals(rawVersion) ? 3 : 2);
                    LOG.info("Semantic plan normalized string version");
                }
            }
            if (root.has("version") && (!root.path("version").isIntegralNumber()
                    || !root.path("version").canConvertToInt() || !Set.of(2,3).contains(root.path("version").asInt())))
                throw invalid("VERSION@/version");
            if (requireCurrentVersion && root.path("version").asInt() != 3)
                throw invalid("CURRENT_GOAL_CONTRACT_REQUIRED");
            String type = string(root.get("requestType"), 20);
            if (!Set.of("CHAT", "ACTION", "CLARIFICATION", "NO_ACTION").contains(type)) throw invalid();
            String message = string(root.get("message"), 2000);
            JsonNode steps = root.get("steps");
            if (!steps.isArray() || steps.size() > 5) throw invalid();
            if (root.has("continueAfterTools") && !root.path("continueAfterTools").isBoolean())
                throw invalid("TYPE@/continueAfterTools");
            boolean continueAfterTools = root.path("continueAfterTools").asBoolean();
            if (!type.equals("ACTION")) {
                if (continueAfterTools || !steps.isEmpty() || message.isBlank()) throw invalid();
                return new Decision(type, message, null, null);
            }
            if (steps.isEmpty()) throw invalid();
            var goalNode = root.get("goal");
            steps = dropRedundantBrowserLaunchStep(goalNode, steps);
            steps = hoistNestedBrowserReference(steps);
            if (goalNode instanceof ObjectNode mutableGoal
                    && mutableGoal.path("allowOpenVideo").asBoolean()
                    && "OPEN_RESULTS".equals(mutableGoal.path("output").asText())
                    && !"google".equals(mutableGoal.path("searchContext").asText())
                    && steps.size() == 2
                    && "youtube_entities".equals(steps.get(0).path("tool").asText())
                    && "browser_open_in".equals(steps.get(1).path("tool").asText())
                    && steps.get(1).has("resultReference")) {
                mutableGoal.put("output", "OPEN_VIDEO");
            }
            if ("OPEN_SITE".equals(root.path("goal").path("output").asText())) {
                if (continueAfterTools) throw invalid("SEARCH_SCOPE");
                var siteGoal = root.path("goal");
                String siteUrl = dev.jarvis.shared.protocol.BrowserDestination.site(siteGoal.path("searchContext").asText());
                if (siteUrl == null || !siteGoal.path("searchTarget").asText().isBlank()
                        || siteGoal.path("allowOpenVideo").asBoolean() || siteGoal.path("allowPlayback").asBoolean())
                    throw invalid("GOAL_CONTRADICTION");
            }
            if ("OPEN_RESULTS".equals(root.path("goal").path("output").asText())) {
                if (continueAfterTools) throw invalid("SEARCH_SCOPE");
                var goal = root.get("goal");
                steps = normalizeResultSearch(goal, steps);
                if (goal instanceof ObjectNode search && "SEARCH".equals(search.path("action").asText())
                        && search.path("searchTarget").isTextual()) {
                    String target = search.path("searchTarget").textValue();
                    search.put("searchTarget", SearchQuerySource.preserve(request, search.path("searchContext").asText(), target));
                }
            } else if (goalNode instanceof ObjectNode search && search.path("searchTarget").isTextual()
                    && !search.path("searchTarget").asText().isBlank()
                    && ("youtube".equals(search.path("searchContext").asText())
                        || (steps.size() >= 1 && "youtube_entities".equals(steps.get(0).path("tool").asText())))) {
                String target = search.path("searchTarget").textValue();
                String preserved = SearchQuerySource.preserve(request, "youtube", target);
                search.put("searchTarget", preserved);
            }
            var plan = new ArrayList<TaskPlan.Step>();
            var ids = new LinkedHashMap<String, String>();
            var explicitIds = new HashSet<String>();
            boolean openResultsMode = "OPEN_RESULTS".equals(root.path("goal").path("output").asText());
            boolean openSiteMode = "OPEN_SITE".equals(root.path("goal").path("output").asText());
            boolean hasYouTubeMedia = false;
            for (JsonNode s : steps) {
                if ("youtube_media".equals(s.path("tool").asText())) hasYouTubeMedia = true;
            }
            String pinned = root.path("goal").path("browser").asText();
            for (JsonNode step : steps) {
                fields(step, Set.of("id", "tool", "arguments", "dependsOn", "applicationQuery", "resultReference", "playbackRequested"),
                        Set.of("tool", "arguments"));
                boolean hasExplicitId = hasExplicitStepId(step.get("id"));
                String id = hasExplicitId ? string(step.get("id"), 40) : fallbackStepId(plan.size(), ids);
                if (hasExplicitId && (!validStepId(step.get("id")) || ids.containsKey(id))) throw invalid("STEP_ID");
                if (hasExplicitId) explicitIds.add(id);
                String code = string(step.get("tool"), 80);
                if (registry.stream().noneMatch(tool -> tool.enabled() && tool.code().equals(code))) throw invalid("UNKNOWN_TOOL");
                if (!step.get("arguments").isObject()) throw invalid();
                ObjectNode args = ((ObjectNode) step.get("arguments")).deepCopy();
                String promotedApp = promoteNonEnumAppKey(code, step, args);
                normalizeArguments(code, args, pinned, step.has("resultReference"), openResultsMode || openSiteMode);
                if (code.equals("browser_open_in") && !pinned.isBlank() && !args.has("browser")) args.put("browser", pinned);
                if (code.equals("youtube_entities") && !pinned.isBlank()) args.put("_browser", pinned);
                if (code.equals("youtube_entities") && request != null && args.path("query").isTextual() && !openResultsMode) {
                    String rawQuery = args.path("query").asText();
                    String preservedQuery = SearchQuerySource.preserve(request, "youtube", rawQuery);
                    if (preservedQuery.equals(rawQuery) && goalNode != null && goalNode.path("searchTarget").isTextual()
                            && !goalNode.path("searchTarget").asText().isBlank()
                            && goalNode.path("searchTarget").asText().toLowerCase(Locale.ROOT).endsWith(rawQuery.toLowerCase(Locale.ROOT))) {
                        preservedQuery = goalNode.path("searchTarget").asText();
                    }
                    args.put("query", preservedQuery);
                }
                if (code.equals("youtube_entities") && args.path("channel").isTextual() && !args.path("channel").asText().isBlank()
                        && goalNode != null && goalNode.path("searchTarget").isTextual()) {
                    String channelVal = args.path("channel").asText().strip();
                    String targetVal = goalNode.path("searchTarget").asText().strip();
                    String queryVal = args.path("query").asText("").strip();
                    if (!targetVal.isBlank() && !channelVal.startsWith("@") && !channelVal.matches("UC[A-Za-z0-9_-]{22}")) {
                        String lowerTarget = targetVal.toLowerCase(Locale.ROOT);
                        String lowerChannel = channelVal.toLowerCase(Locale.ROOT);
                        if (!lowerTarget.equals(lowerChannel) && lowerTarget.contains(lowerChannel)
                                && (queryVal.isEmpty() || lowerTarget.contains(queryVal.toLowerCase(Locale.ROOT)))) {
                            throw invalid("CHANNEL_SCOPE_CONFLICT");
                        }
                    }
                }
                List<String> rawDeps = parseDependencies(step.get("dependsOn"), id);
                String app = promotedApp != null ? promotedApp
                        : (step.has("applicationQuery") ? string(step.get("applicationQuery"), 100) : null);
                if (app != null && (!APPLICATION_QUERY_TOOLS.contains(code) || app.isBlank() || !args.isEmpty()
                        || app.chars().anyMatch(Character::isISOControl))) throw invalid();
                if (openSiteMode) {
                    if (!code.equals("browser_open_in") || steps.size() != 1 || step.has("resultReference") || step.has("playbackRequested"))
                        throw invalid("GOAL_CONTRADICTION");
                    String siteUrl = dev.jarvis.shared.protocol.BrowserDestination.site(root.path("goal").path("searchContext").asText());
                    if (args.has("url") && !siteUrl.replaceAll("/+$", "").equals(args.path("url").asText().strip().replaceAll("/+$", "")))
                        throw invalid("SEARCH_DESTINATION");
                    for (String dep : rawDeps) if (!ids.containsKey(dep)) throw invalid("DEPENDENCY");
                    args.put("url", siteUrl);
                }
                if (openResultsMode) {
                    var search = root.path("goal");
                    if (!code.equals("browser_open_in") || steps.size()!=1 || !"SEARCH".equals(search.path("action").asText())
                            || step.has("resultReference") || step.has("playbackRequested")
                            || !args.path("browser").isTextual() || args.size()!=1) throw invalid("SEARCH_SCOPE");
                    for (String dep : rawDeps) if (!ids.containsKey(dep)) throw invalid("DEPENDENCY");
                    var url = dev.jarvis.shared.protocol.BrowserDestination.search(
                            search.path("searchContext").asText(), search.path("searchTarget").asText());
                    if (url == null) throw invalid("SEARCH_DESTINATION");
                    args.put("url",url);
                }
                if (step.has("resultReference")) {
                    if (!code.equals("browser_open_in") && !code.equals("youtube_entities")) throw invalid();
                    var ref = step.get("resultReference");
                    fields(ref, Set.of("source", "kind", "selection", "index", "excludePrevious", "title"), Set.of("source"));
                    String source = resolveReferenceSource(ref.get("source"), rawDeps, plan, ids, explicitIds);
                    String kind = ref.has("kind") ? string(ref.get("kind"), 20) : "videos";
                    if (kind.equals("channel") && code.equals("youtube_entities")) {
                        if (!source.equals("recent") || args.has("channel")) throw invalid();
                        args.put("_reference", "channel").put("_recentVideo",true);
                    } else if ((kind.equals("videos") || kind.equals("channel")) && code.equals("browser_open_in")) {
                        if (args.has("url")) throw invalid("REFERENCE_WITH_LITERAL_URL");
                        String selection = kind.equals("channel")
                                ? "channel"
                                : ref.has("selection") ? string(ref.get("selection"), 20)
                                : ref.path("index").isIntegralNumber() ? "INDEX"
                                : ref.has("title") ? "TITLE"
                                : string(ref.get("selection"), 20);
                        selection = switch (selection) {
                            case "channel", "CHANNEL" -> "channel";
                            case "RANDOM" -> "random";
                            case "RANDOM_OTHER" -> "randomOther";
                            case "ANY" -> "any";
                            case "SINGLE" -> "single";
                            case "INDEX" -> {
                                if (!ref.path("index").isIntegralNumber() || !ref.path("index").canConvertToInt()
                                        || ref.path("index").asInt() < 1 || ref.path("index").asInt() > 5) throw invalid();
                                yield Integer.toString(ref.path("index").asInt());
                            }
                            case "TITLE" -> {
                                String title = string(ref.get("title"), 120).strip();
                                if (title.isBlank() || title.chars().anyMatch(Character::isISOControl)) throw invalid();
                                yield "title:" + title;
                            }
                            default -> throw invalid();
                        };
                        if (ref.has("title") && !selection.startsWith("title:")) {
                            String echoedTitle = ref.path("title").isTextual() ? ref.get("title").asText() : null;
                            boolean safeEcho = echoedTitle != null && echoedTitle.length() <= 120
                                    && echoedTitle.chars().noneMatch(Character::isISOControl)
                                    && (echoedTitle.isBlank() || (ref.has("selection") && "INDEX".equals(ref.path("selection").asText())));
                            if (!safeEcho) throw invalid();
                        }
                        if (ref.has("excludePrevious")) {
                            if (!ref.get("excludePrevious").isBoolean() || !selection.equals("random")) throw invalid();
                            if (ref.get("excludePrevious").asBoolean()) selection = "randomOther";
                        }
                        args.put("url", "https://www.youtube.com/").put("_select", selection);
                        if (!source.equals("recent")) args.put("_fromPosition", new ArrayList<>(ids.keySet()).indexOf(source));
                        else {
                            args.put("_recentVideo",true);
                            if (!args.has("browser")) args.put("browser","edge").put("_inheritBrowser",true);
                        }
                    } else throw invalid("REFERENCE_KIND");
                } else {
                    // OPEN_VIDEO opens a verified result, either from this plan's lookup or from recentVideoList.
                    // Without resultReference there is no verified video to bind, so fail closed with a precise path
                    // instead of the generic union-field TOOL_ARGUMENTS diagnostic. Misplaced selector fields inside
                    // arguments are not hoisted: the model must state the reference explicitly.
                    if (code.equals("browser_open_in") && "OPEN_VIDEO".equals(root.path("goal").path("output").asText())
                            && (plan.isEmpty() || plan.getLast().code().equals("youtube_entities"))) {
                        throw invalid("RESULT_REFERENCE_REQUIRED@/steps/" + plan.size() + "/resultReference");
                    }
                    for (String dep : rawDeps) if (!ids.containsKey(dep)) throw invalid("DEPENDENCY");
                }
                if (step.has("playbackRequested")) {
                    if (!step.get("playbackRequested").isBoolean() || !code.equals("browser_open_in")) throw invalid();
                    if (step.get("playbackRequested").asBoolean()) args.put("_playbackRequested", true);
                } else if (code.equals("browser_open_in") && step.has("resultReference")
                        && !hasYouTubeMedia && goalNode != null && goalNode.path("allowPlayback").asBoolean()) {
                    args.put("_playbackRequested", true);
                }
                if (!step.has("resultReference") && (code.equals("browser_open_in") || code.equals("browser_open_url"))
                        && args.path("url").asText().startsWith("https://www.youtube.com/watch")) throw invalid();
                var check = args.deepCopy();
                check.remove(List.of("_reference", "_select", "_playbackRequested", "_fromPosition", "_recentVideo", "_inheritBrowser", "_browser"));
                if (code.equals("browser_open_in")) {
                    check.put("applicationId", "0".repeat(64)).put("fingerprint", "0".repeat(64));
                }
                if (args.has("_reference") && code.equals("youtube_entities")) check.put("channel", "UC"+"a".repeat(22));
                if (app != null) check.put("applicationId", "0".repeat(64)).put("fingerprint", "0".repeat(64));
                if (code.equals("youtube_find") || code.equals("youtube_media")) {
                    if (code.equals("youtube_media") && check.has("url")) throw invalid();
                    check.put("tabId", "00000000-0000-0000-0000-000000000000");
                }
                if (check.has("_reference")) throw invalid();
                if (ToolCatalog.arguments(code, check) == null) throw invalid("TOOL_ARGUMENTS@/steps/"+plan.size()+"/arguments");
                plan.add(new TaskPlan.Step(code, args, app));
                ids.put(id, code);
            }
            var result=new TaskPlan(List.copyOf(plan),false,false,continueAfterTools);
            var goal = root.get("goal");
            if ((requireCurrentVersion || (goal != null && goal.isNull())) && (goal == null || goal.isNull())) {
                JsonNode derived = deriveRecentFollowUpGoal(steps, result);
                if (derived == null) derived = deriveNeutralSystemGoal(type, steps, result);
                if (derived != null) goal = derived;
            }
            if (requireCurrentVersion || goal != null) GoalPolicy.validate(goal, result);
            return new Decision(type, message, result, goal);
        } catch (java.io.IOException invalid) {
            throw invalid("JSON_SYNTAX");
        } catch (IllegalArgumentException invalid) {
            throw invalid("PROPOSAL_SHAPE");
        }
    }

    private static boolean hasExplicitStepId(JsonNode idNode) {
        return idNode != null && !idNode.isMissingNode() && !idNode.isNull()
                && !(idNode.isTextual() && idNode.asText().isBlank());
    }

    private static String fallbackStepId(int position, Map<String, String> ids) {
        String candidate = "#" + position;
        return ids.containsKey(candidate) ? "#step" + position : candidate;
    }

    private List<String> parseDependencies(JsonNode dependencies, String currentId) {
        JsonNode node = dependencies != null && !dependencies.isNull() ? dependencies : json.createArrayNode();
        if (!node.isArray()) throw invalid();
        var list = new ArrayList<String>();
        var seen = new HashSet<String>();
        for (var dep : node) {
            if (!dep.isTextual()) throw invalid("DEPENDENCY");
            String depId = dep.asText();
            if (depId.equals(currentId) || !seen.add(depId)) throw invalid("DEPENDENCY");
            list.add(depId);
        }
        return list;
    }

    private static String resolveReferenceSource(
            JsonNode sourceNode,
            List<String> rawDeps,
            List<TaskPlan.Step> plan,
            LinkedHashMap<String, String> ids,
            Set<String> explicitIds) {
        String rawSource = string(sourceNode, 40);
        long earlierYoutubeSteps = ids.values().stream().filter("youtube_entities"::equals).count();
        if (rawSource.equals("recent")) {
            if (!rawDeps.isEmpty()) throw invalid("DEPENDENCY");
            return "recent";
        }
        if (rawSource.equals("previous")) {
            if (plan.isEmpty() || !plan.getLast().code().equals("youtube_entities"))
                throw invalid("REFERENCE_SOURCE@/steps/" + plan.size() + "/resultReference/source");
            if (earlierYoutubeSteps > 1) throw invalid("DEPENDENCY");
            String prevId = ids.lastEntry().getKey();
            boolean prevExplicit = explicitIds.contains(prevId);
            if (!rawDeps.isEmpty()) {
                if (rawDeps.size() != 1) throw invalid("DEPENDENCY");
                String dep = rawDeps.getFirst();
                boolean matches = dep.equals(prevId)
                        || Set.of("previous", "youtube_entities").contains(dep)
                        || (!prevExplicit && SYNTHETIC_PREVIOUS_ALIASES.contains(dep));
                if (!matches) throw invalid("DEPENDENCY");
            }
            return prevId;
        }
        if (ids.containsKey(rawSource)) {
            if (!"youtube_entities".equals(ids.get(rawSource)))
                throw invalid("REFERENCE_SOURCE@/steps/" + plan.size() + "/resultReference/source");
            if (earlierYoutubeSteps > 1 && rawDeps.isEmpty()) throw invalid("DEPENDENCY");
            if (!rawDeps.isEmpty() && !(rawDeps.size() == 1 && rawDeps.getFirst().equals(rawSource)))
                throw invalid("DEPENDENCY");
            return rawSource;
        }
        if (plan.size() == 1 && "youtube_entities".equals(plan.getLast().code())
                && !explicitIds.contains(ids.lastEntry().getKey())
                && SYNTHETIC_PREVIOUS_ALIASES.contains(rawSource)) {
            String prevId = ids.lastEntry().getKey();
            if (!rawDeps.isEmpty() && !(rawDeps.size() == 1 && (rawDeps.getFirst().equals(rawSource)
                    || rawDeps.getFirst().equals(prevId)
                    || Set.of("previous", "youtube_entities").contains(rawDeps.getFirst())))) {
                throw invalid("DEPENDENCY");
            }
            return prevId;
        }
        throw invalid("REFERENCE_SOURCE@/steps/" + plan.size() + "/resultReference/source");
    }

    private static String promoteNonEnumAppKey(String code, JsonNode step, ObjectNode args) {
        if (!"open_application".equals(code) || step.has("applicationQuery")) return null;
        if (args.size() != 1 || !args.has("appKey")) return null;
        JsonNode appKeyNode = args.get("appKey");
        if (appKeyNode == null || !appKeyNode.isTextual()) return null;
        String raw = appKeyNode.textValue();
        if (raw.isBlank() || raw.length() > 100 || raw.chars().anyMatch(Character::isISOControl)
                || ToolCatalog.sensitive(raw) || OPEN_APPLICATION_ENUM_KEYS.contains(raw)) {
            return null;
        }
        args.removeAll();
        return raw;
    }

    private static void normalizeArguments(
            String code,
            ObjectNode args,
            String pinnedBrowser,
            boolean hasReference,
            boolean openResultsMode) {
        args.fieldNames().forEachRemaining(key -> { if (key.startsWith("_")) throw invalid(); });
        if (APPLICATION_QUERY_TOOLS.contains(code) && (args.has("applicationId") || args.has("fingerprint")))
            throw invalid("JAVA_OWNED_ARGUMENT");
        if (code.equals("browser_open_in") && (args.has("applicationId") || args.has("fingerprint") || args.has("mode")))
            throw invalid("JAVA_OWNED_ARGUMENT");
        if ((code.equals("youtube_find") || code.equals("youtube_media")) && args.has("tabId"))
            throw invalid();

        var schemaProperties = ToolCatalog.get(code).inputSchema().path("properties");
        var strip = new ArrayList<String>();
        var fields = args.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            boolean blankOrNull = value == null || value.isNull()
                    || (value.isTextual() && value.asText().isBlank())
                    || (value.isArray() && value.isEmpty());
            if (!schemaProperties.has(key)) {
                if (blankOrNull) {
                    strip.add(key);
                } else if (code.equals("youtube_entities")) {
                    if (key.equals("browser")) {
                        if (!pinnedBrowser.isBlank() && !value.asText().equals(pinnedBrowser))
                            throw invalid("BROWSER_IDENTITY_CONFLICT");
                        strip.add(key);
                    } else if (UNION_TOOL_KEYS.contains(key) || REFERENCE_ECHO_KEYS.contains(key)) {
                        strip.add(key);
                    }
                } else if (code.equals("browser_open_in") && (hasReference || openResultsMode)
                        && (UNION_TOOL_KEYS.contains(key) || REFERENCE_ECHO_KEYS.contains(key))) {
                    strip.add(key);
                }
            } else if (code.equals("browser_open_in") && key.equals("url")) {
                if (blankOrNull) {
                    strip.add(key);
                } else if (hasReference && value.isTextual()) {
                    String rawUrl = value.asText().strip();
                    if (rawUrl.equals("https://www.youtube.com")
                            || rawUrl.equals("https://www.youtube.com/")
                            || rawUrl.startsWith("https://www.youtube.com/results?")) {
                        strip.add(key);
                    }
                }
            } else if (code.equals("browser_open_in") && key.equals("browser") && blankOrNull) {
                strip.add(key);
            } else if (code.equals("youtube_entities") && blankOrNull) {
                strip.add(key);
            }
        }
        args.remove(strip);
    }

    // A lookup with the same query adds no evidence the browser needs to show search results.
    private JsonNode normalizeResultSearch(JsonNode goal, JsonNode steps) {
        if (steps.size() != 2 || !"youtube".equals(goal.path("searchContext").asText())
                || !"SEARCH".equals(goal.path("action").asText())) return steps;

        var lookup = steps.get(0);
        var open = steps.get(1);
        if (!"youtube_entities".equals(lookup.path("tool").asText())
                || !"browser_open_in".equals(open.path("tool").asText())) return steps;

        var allowed = Set.of("id", "tool", "arguments", "dependsOn");
        var required = Set.of("tool", "arguments");
        fields(lookup, allowed, required);
        fields(open, allowed, required);
        if (!lookup.path("arguments").isObject() || !open.path("arguments").isObject()) throw invalid();
        ObjectNode query = ((ObjectNode) lookup.path("arguments")).deepCopy();
        normalizeArguments("youtube_entities", query, goal.path("browser").asText(), false, true);
        if (query.size() != 1 || !query.path("query").isTextual()
                || !query.path("query").equals(goal.path("searchTarget"))) throw invalid("SEARCH_SCOPE");

        var lookupId = lookup.path("id");
        boolean hasLookupId = hasExplicitStepId(lookupId);
        if (hasLookupId && (!validStepId(lookupId) || lookupId.equals(open.path("id"))))
            throw invalid("STEP_ID");
        if (lookup.has("dependsOn") && !lookup.get("dependsOn").isNull()
                && (!lookup.path("dependsOn").isArray() || !lookup.path("dependsOn").isEmpty()))
            throw invalid("DEPENDENCY");
        var dependency = open.path("dependsOn");
        if (open.has("dependsOn") && !open.get("dependsOn").isNull()) {
            if (!dependency.isArray()) throw invalid("DEPENDENCY");
            if (!dependency.isEmpty()) {
                if (dependency.size() != 1 || !dependency.get(0).isTextual()) throw invalid("DEPENDENCY");
                String dep = dependency.get(0).asText();
                boolean validDep = hasLookupId
                        ? (dep.equals(lookupId.asText()) || Set.of("previous", "youtube_entities").contains(dep))
                        : SYNTHETIC_PREVIOUS_ALIASES.contains(dep);
                if (!validDep || (hasExplicitStepId(open.path("id")) && dep.equals(open.path("id").asText())))
                    throw invalid("DEPENDENCY");
            }
        }

        ObjectNode browserStep = open.deepCopy();
        browserStep.remove("dependsOn");
        return json.createArrayNode().add(browserStep);
    }

    // Qwen JSON mode sometimes emits an open_application pre-step for the already-pinned browser.
    // Drop it only when every remaining invariant preserves intent and provenance.
    private JsonNode dropRedundantBrowserLaunchStep(JsonNode goal, JsonNode steps) {
        if (goal == null || !goal.isObject() || !goal.path("browser").isTextual()) return steps;
        String goalBrowser = goal.path("browser").asText();
        if (!SUPPORTED_BROWSERS.contains(goalBrowser)) return steps;
        if (steps.size() < 2 || !steps.get(0).isObject()) return steps;

        JsonNode step0 = steps.get(0);
        if (!"open_application".equals(step0.path("tool").asText())) return steps;
        String nextTool = steps.get(1).path("tool").asText();
        if (!"youtube_entities".equals(nextTool) && !"browser_open_in".equals(nextTool)) return steps;

        var step0Fields = step0.fieldNames();
        while (step0Fields.hasNext()) {
            if (!REDUNDANT_LAUNCH_STEP_FIELDS.contains(step0Fields.next())) return steps;
        }
        if (hasExplicitStepId(step0.get("id"))) return steps;
        if (!step0.has("arguments") || !step0.get("arguments").isObject()) return steps;

        JsonNode argsNode = step0.get("arguments");
        String candidate;
        if (step0.has("applicationQuery")) {
            if (!argsNode.isEmpty() || !step0.get("applicationQuery").isTextual()) return steps;
            candidate = step0.get("applicationQuery").asText();
        } else {
            if (argsNode.size() != 1) return steps;
            var entry = argsNode.fields().next();
            String argKey = entry.getKey();
            JsonNode argVal = entry.getValue();
            if (argKey.startsWith("_") || "applicationId".equals(argKey) || "fingerprint".equals(argKey)
                    || !argVal.isTextual()) {
                return steps;
            }
            candidate = argVal.asText();
        }

        String normalized = candidate.strip().toLowerCase(Locale.ROOT);
        if (normalized.endsWith(" browser")) {
            normalized = normalized.substring(0, normalized.length() - " browser".length());
        } else if (normalized.endsWith(".exe")) {
            normalized = normalized.substring(0, normalized.length() - ".exe".length());
        }
        if (!normalized.equals(goalBrowser)) return steps;

        for (int i = 1; i < steps.size(); i++) {
            JsonNode step = steps.get(i);
            if (!step.isObject()) return steps;
            if ("browser_open_in".equals(step.path("tool").asText())
                    && step.path("arguments").isObject()
                    && step.get("arguments").has("browser")) {
                JsonNode browserNode = step.get("arguments").get("browser");
                if (!browserNode.isNull()) {
                    if (!browserNode.isTextual()) return steps;
                    String stepBrowser = browserNode.asText();
                    if (!stepBrowser.isBlank() && !stepBrowser.equals(goalBrowser)) return steps;
                }
            }
            // Dropping step 0 shifts positional step IDs (#1 becomes #0), so any explicit dependency could bind to a
            // different step afterwards. Keep the plan unchanged (and validated as before) whenever one is present.
            if (step.has("dependsOn") && !step.get("dependsOn").isNull()
                    && (!step.get("dependsOn").isArray() || !step.get("dependsOn").isEmpty())) return steps;
        }

        LOG.info("Semantic plan dropped redundant browser launch step");
        ArrayNode remaining = json.createArrayNode();
        for (int i = 1; i < steps.size(); i++) {
            remaining.add(steps.get(i));
        }
        return remaining;
    }

    // Qwen JSON mode sometimes nests resultReference (and playbackRequested) inside browser_open_in.arguments.
    // Hoist them to step level on a copy so all downstream reference, URL, and playback validations still execute.
    private JsonNode hoistNestedBrowserReference(JsonNode steps) {
        ArrayNode normalized = null;
        for (int i = 0; i < steps.size(); i++) {
            JsonNode step = steps.get(i);
            if (step.isObject()
                    && "browser_open_in".equals(step.path("tool").asText())
                    && !step.has("resultReference")
                    && step.path("arguments").isObject()) {
                JsonNode rawArgs = step.get("arguments");
                if (rawArgs.has("resultReference") && rawArgs.get("resultReference").isObject()) {
                    ObjectNode copy = ((ObjectNode) step).deepCopy();
                    ObjectNode argsCopy = (ObjectNode) copy.get("arguments");
                    copy.set("resultReference", argsCopy.remove("resultReference"));
                    if (!copy.has("playbackRequested")
                            && argsCopy.has("playbackRequested")
                            && argsCopy.get("playbackRequested").isBoolean()) {
                        copy.set("playbackRequested", argsCopy.remove("playbackRequested"));
                    }
                    LOG.info("Semantic plan hoisted nested browser resultReference");
                    if (normalized == null) {
                        normalized = json.createArrayNode();
                        for (int j = 0; j < i; j++) normalized.add(steps.get(j));
                    }
                    normalized.add(copy);
                    continue;
                }
            }
            if (normalized != null) normalized.add(step);
        }
        return normalized != null ? normalized : steps;
    }

    // Qwen sometimes omits goal on single-step recentVideoList follow-ups.
    // Derive only the minimal non-playback OPEN_VIDEO goal when every invariant proves a safe recent-video open.
    private JsonNode deriveRecentFollowUpGoal(JsonNode steps, TaskPlan result) {
        if (steps.size() != 1 || result.steps().size() != 1) return null;
        TaskPlan.Step compiled = result.steps().getFirst();
        if (!"browser_open_in".equals(compiled.code())) return null;

        JsonNode onlyStep = steps.get(0);
        if (!onlyStep.isObject() || !onlyStep.has("resultReference") || !onlyStep.get("resultReference").isObject()) {
            return null;
        }
        JsonNode ref = onlyStep.get("resultReference");
        if (!"recent".equals(ref.path("source").asText())) return null;
        if (ref.has("kind") && !"videos".equals(ref.path("kind").asText())) return null;
        if (ref.has("selection") && !Set.of("INDEX", "TITLE", "RANDOM", "RANDOM_OTHER", "ANY", "SINGLE")
                .contains(ref.path("selection").asText())) {
            return null;
        }
        if (!compiled.args().path("_recentVideo").asBoolean()) return null;
        String select = compiled.args().path("_select").asText("");
        if (select.isBlank() || "channel".equals(select)) return null;
        if (onlyStep.path("playbackRequested").asBoolean() || compiled.args().path("_playbackRequested").asBoolean()) {
            return null;
        }

        String derivedBrowser;
        if (compiled.args().path("_inheritBrowser").asBoolean()) {
            derivedBrowser = "";
        } else {
            String explicitBrowser = compiled.args().path("browser").asText("");
            if (!SUPPORTED_BROWSERS.contains(explicitBrowser)) return null;
            derivedBrowser = explicitBrowser;
        }

        LOG.info("Semantic plan derived goal for recent-list follow-up");
        return json.createObjectNode()
                .put("action", "OPEN_VIDEO")
                .put("output", "OPEN_VIDEO")
                .put("browser", derivedBrowser)
                .put("ambiguous", false)
                .put("searchTarget", "")
                .put("allowPlayback", false)
                .put("searchContext", "youtube")
                .put("allowOpenVideo", true);
    }

    // Qwen sometimes omits goal on pure system/application plans that contain no browser or YouTube steps.
    // Derive a restrictive neutral goal only when every step belongs to the system allowlist and carries no browser/media hooks.
    JsonNode deriveNeutralSystemGoal(String requestType, JsonNode steps, TaskPlan result) {
        if (!"ACTION".equals(requestType)) return null;
        if (steps == null || !steps.isArray() || result == null || result.steps() == null) return null;
        int count = result.steps().size();
        if (count < 1 || count > 5 || steps.size() != count) return null;
        for (int i = 0; i < count; i++) {
            JsonNode rawStep = steps.get(i);
            TaskPlan.Step compiled = result.steps().get(i);
            if (rawStep == null || !rawStep.isObject()) return null;
            if (!SYSTEM_GOAL_ALLOWLIST.contains(compiled.code()) || !compiled.code().equals(rawStep.path("tool").asText())) {
                return null;
            }
            if (rawStep.has("resultReference")) return null;
            if (rawStep.path("playbackRequested").asBoolean() || compiled.args().path("_playbackRequested").asBoolean()) {
                return null;
            }
            if (rawStep.path("arguments").has("browser") || compiled.args().has("browser") || compiled.args().has("_browser")) {
                return null;
            }
        }
        LOG.info("Semantic plan derived neutral goal for system plan");
        return json.createObjectNode()
                .put("action", "SYSTEM")
                .put("output", "SYSTEM_RESULT")
                .put("browser", "")
                .put("searchTarget", "")
                .put("searchContext", "")
                .put("allowOpenVideo", false)
                .put("allowPlayback", false)
                .put("ambiguous", false);
    }

    private static boolean validStepId(JsonNode id) {
        return id.isTextual() && id.asText().matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,39}")
                && !Set.of("recent", "previous").contains(id.asText());
    }

    JsonNode diagnosticShape(String text, List<ToolRegistry.Tool> registry) {
        var shape = json.createObjectNode();
        try {
            if (text == null) throw new IllegalArgumentException("null proposal");
            var proposal = json.readTree(repairEnvelope(unwrapJsonFence(text)));
            shape.put("version", versionShape(proposal));
            String type = proposal.path("requestType").asText();
            shape.put("requestType",Set.of("ACTION","CHAT","CLARIFICATION","NO_ACTION").contains(type) ? type : "<invalid>");
            shape.put("goal", goalShape(proposal));
            var steps = shape.putArray("steps");
            int count = 0;
            for (var step : proposal.path("steps")) {
                if (++count > 5) break;
                String code = step.path("tool").asText();
                boolean known = registry.stream().anyMatch(tool -> tool.code().equals(code));
                var item = steps.addObject().put("tool",known ? code : "<unknown>");
                if (hasExplicitStepId(step.get("id"))) item.put("hasId", true);
                if (step.path("dependsOn").isArray()) item.put("dependsOnCount", step.path("dependsOn").size());
                var keys = item.putArray("argumentFields");
                if (known) {
                    var properties = ToolCatalog.get(code).inputSchema().path("properties");
                    step.path("arguments").fieldNames().forEachRemaining(key -> keys.add(
                            properties.has(key) ? key
                                    : "resultReference".equals(key) ? "<nested:resultReference>"
                                    : (UNION_TOOL_KEYS.contains(key) || REFERENCE_ECHO_KEYS.contains(key))
                                            ? "<union:" + key + ">"
                                            : "<unknown>"));
                }
                String source = step.path("resultReference").path("source").asText();
                if (!source.isEmpty()) item.put("reference",Set.of("previous","recent").contains(source) ? source : "<step>");
            }
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            shape.put("parse","invalid");
        }
        return shape;
    }

    private static String versionShape(JsonNode proposal) {
        if (!proposal.has("version")) return "<absent>";
        JsonNode version = proposal.get("version");
        if (version == null || version.isNull()) return "<null>";
        if (version.isIntegralNumber()) {
            if (version.canConvertToInt()) {
                int value = version.asInt();
                if (value >= 0 && value <= 99) return "<int:" + value + ">";
            }
            return "<int:out-of-range>";
        }
        if (version.isFloatingPointNumber()) {
            boolean integral = version.isBigDecimal()
                    ? version.decimalValue().stripTrailingZeros().scale() <= 0
                    : Double.isFinite(version.doubleValue())
                            && Math.floor(version.doubleValue()) == version.doubleValue();
            return integral ? "<float:integral>" : "<float>";
        }
        if (version.isTextual()) {
            String stripped = version.textValue().strip();
            boolean digitsOnly = !stripped.isEmpty()
                    && stripped.chars().allMatch(ch -> ch >= '0' && ch <= '9');
            return digitsOnly ? "<string:digits>" : "<string>";
        }
        if (version.isBoolean()) return "<boolean>";
        if (version.isObject()) return "<object>";
        if (version.isArray()) return "<array>";
        return "<unknown>";
    }

    private static String goalShape(JsonNode proposal) {
        if (!proposal.has("goal")) return "<absent>";
        JsonNode goal = proposal.get("goal");
        if (goal == null || goal.isNull()) return "<null>";
        if (goal.isObject()) return "<object>";
        return "<other>";
    }

    private static void fields(JsonNode node, Set<String> allowed, Set<String> required) {
        if (node == null || !node.isObject()) throw invalid();
        node.fieldNames().forEachRemaining(field -> { if (!allowed.contains(field)) throw invalid("UNKNOWN_FIELD"); });
        for (String field : required) if (!node.has(field)) throw invalid("MISSING_" + field.toUpperCase(Locale.ROOT));
    }
    private static String string(JsonNode node, int max) {
        if (node == null || !node.isTextual() || node.textValue().length() > max) throw invalid();
        return node.textValue();
    }
    // One format-only repair. No change to a tool, argument, reference or the user's intent.
    private static String unwrapJsonFence(String text) {
        String stripped = text.strip();
        if (stripped.startsWith("```json\n") && stripped.endsWith("\n```")) return stripped.substring(8, stripped.length()-4);
        return stripped;
    }

    // A single missing outer brace is a format defect, not permission to rewrite a plan.
    static String repairEnvelope(String text) {
        String value = text.strip();
        if (!value.startsWith("{") || !value.endsWith("]")) return value;
        var stack = new ArrayDeque<Character>();
        boolean quoted = false, escaped = false;
        for (char ch : value.toCharArray()) {
            if (quoted) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') quoted = false;
            } else if (ch == '"') quoted = true;
            else if (ch == '{' || ch == '[') stack.push(ch);
            else if (ch == '}' || ch == ']') {
                if (stack.isEmpty() || stack.pop() != (ch == '}' ? '{' : '[')) return value;
            }
        }
        return !quoted && stack.size()==1 && stack.peek()=='{' ? value+"}" : value;
    }

    static AiProvider.Failure invalid() { return invalid("PROPOSAL_SHAPE"); }
    static AiProvider.Failure invalid(String reason) {
        return new AiProvider.Failure("SEMANTIC_PROPOSAL_INVALID", reason);
    }
    record Decision(String type, String message, TaskPlan plan, JsonNode goal) {}
}
