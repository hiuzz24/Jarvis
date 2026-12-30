package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class NativeProviderTest {
    final ObjectMapper json = AgentProtocol.mapper();
    final Set<String> allowed = NativeToolSchema.PILOT;
    final HttpClient http = mock(HttpClient.class);
    final DeepSeekCloudProvider provider = new DeepSeekCloudProvider(new DeepSeekSettings("fixture_native_key_not_real"),
        new AiSettings(new AiSettings.Limits(20,8000,4096,5,8,0)),json,http);
    ObjectNode response(String content) {
        var root=json.createObjectNode().put("model","deepseek-flash");
        root.putObject("usage").put("prompt_tokens",40).put("completion_tokens",12);
        root.putArray("choices").addObject().put("finish_reason","stop").putObject("message").put("role","assistant").put("content",content);
        return root;
    }
    ObjectNode call(String content,String name,String args) {
        var root=response(content); ((ObjectNode)root.at("/choices/0")).put("finish_reason","tool_calls");
        ((ObjectNode)root.at("/choices/0/message")).putArray("tool_calls").addObject().put("id","model_call_1").put("type","function")
            .putObject("function").put("name",name).put("arguments",args);
        return root;
    }
    NativeReply parse(JsonNode root) { return provider.parseNativeResponse(root.toString().getBytes(StandardCharsets.UTF_8),allowed); }
    @Test void rejectedBriefCanOnlyRequestAStandaloneToolFreeRephrase() throws Exception {
        String brief = "Một. Hai. Ba.";
        String details = "Giữ nguồn https://example.org/report.";
        String raw = json.createObjectNode().put("schemaVersion", "reply-v1").put("brief", brief).put("details", details).toString();
        var ex = assertThrows(AiProvider.Failure.class, () -> parse(response(raw)));
        assertEquals("REPLY_SENTENCE_LIMIT",ex.diagnostic());
        assertEquals(new AiProvider.Usage(40,12),ex.rejectedUsage());
        assertFalse(ex.toString().contains(brief));
        assertFalse(ex.draft().toString().contains(details));
        var history = List.of(ex.draft().request(json));
        for (var body : List.of(provider.buildNativeRequest(history,Set.of()),
                provider.buildNativeStreamRequest(history,Set.of()))) {
            assertFalse(body.has("tools"));
            assertEquals("none",body.path("tool_choice").asText());
            assertEquals(2, body.path("messages").size());
            assertTrue(body.at("/messages/1/content").asText().contains(brief));
            assertFalse(body.toString().contains("example.org"));
        }
        var invented=call(null,"system_info","{}");
        var rejected=assertThrows(AiProvider.Failure.class,()->provider.parseNativeResponse(
                json.writeValueAsBytes(invented),Set.of()));
        assertEquals("NATIVE_TOOL_NOT_ALLOWED",rejected.diagnostic());
        assertNull(rejected.draft());
        String replacement=json.createObjectNode().put("schemaVersion","reply-v1")
                .put("brief","Một, hai và ba.").put("details","").toString();
        var fixed=ex.draft().attachDetails(parse(response(replacement)),json);
        assertEquals("Một, hai và ba.\n\n"+details,fixed.content());
        assertEquals(replacement, fixed.rawContent());
        assertEquals(replacement, NativeMessage.assistant(fixed).content());
        assertEquals("Một, hai và ba.", fixed.speechContent());
        assertThrows(AiProvider.Failure.class, () -> ex.draft().attachDetails(parse(response(
                json.createObjectNode().put("schemaVersion","reply-v1").put("brief","Một câu.")
                    .put("details","Nội dung mới.").toString())),json));
        assertThrows(AiProvider.Failure.class,()->ex.draft().attachDetails(parse(response("plain")),json));
        var unsafe = assertThrows(AiProvider.Failure.class,()->parse(response(raw.replace(brief,
                "Một. Hai. fixture_native_key_not_real."))));
        assertEquals("SENSITIVE_CONTENT",unsafe.code());
        assertNull(unsafe.draft());
    }

    @Test void previousInputCannotBreakAReadOnlyTurnOrReintroduceHiddenTools() throws Exception {
        var original=Set.of("uia_snapshot","window_input_action");
        var reads=Set.of("uia_snapshot");
        var args=json.createObjectNode().put("action","type").put("text","private draft");
        var input=new NativeToolCall("earlier","window_input_action",args.toString(),args,null);
        var result=json.createObjectNode().put("status","unknown").put("code","SENT_UNVERIFIED");
        var pair=new NativeMessage("assistant",null,List.of(input),null);
        var history=List.of(NativeMessage.user("Find a report"),pair,NativeMessage.tool(input.id(),result.toString()));
        var past=new LoopStore.Call("earlier",1,input.name(),args,"f","t","FINAL",UUID.randomUUID(),result);
        assertDoesNotThrow(()->provider.buildNativeRequest(history,original));
        assertEquals("NATIVE_CALL_ID_OR_TOOL",
                assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(history,reads)).diagnostic());
        var safe=NativeRunContext.restricted(history,reads,List.of(past));
        assertTrue(history.get(1).toolCalls().contains(input));
        assertEquals(2,safe.size());
        for (var body:List.of(provider.buildNativeRequest(safe,reads),provider.buildNativeStreamRequest(safe,reads))) {
            assertEquals(1,body.path("tools").size());
            assertEquals("uia_snapshot",body.at("/tools/0/function/name").asText());
            assertFalse(body.at("/messages/2").has("tool_calls"));
            assertTrue(body.at("/messages/2/content").asText().contains("effect=unknown"));
            assertFalse(body.toString().contains("private draft"));
        }
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(
                NativeRunContext.restricted(history,reads,List.of()),reads));
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(
                NativeRunContext.restricted(history.subList(0,2),reads,List.of(past)),reads));
        assertThrows(AiProvider.Failure.class,()->provider.parseNativeResponse(
                call(null,"window_input_action",args.toString()).toString().getBytes(StandardCharsets.UTF_8),reads));
        verifyNoInteractions(http);
    }

    @Test void linkLimitationsAndCycleChoiceReachTheProviderWithoutAddingTools() throws Exception {
        var path=new ArrayList<LoopStore.Call>();
        for(int i=0;i<4;i++){
            var result=json.createObjectNode().put("status","verified");
            result.putObject("data").put("status","OK").put("app","Reader").put("title","Secret "+i%2);
            path.add(new LoopStore.Call("read"+i,2*i,"uia_snapshot",json.createObjectNode(),"fp","t","FINAL",UUID.randomUUID(),result));
            var sent=json.createObjectNode().put("status","unknown");
            sent.putObject("data").put("status","SENT_UNVERIFIED");
            path.add(new LoopStore.Call("act"+i,2*i+1,"window_input_action",json.createObjectNode().put("action","click"),
                    "fp","t","FINAL",UUID.randomUUID(),sent));
        }
        var messages=NativeRuntimeContext.project(List.of(NativeMessage.user("Find a source")),"DRIVE",true,NativeNavigationCycle.detect(path));
        for(var scope:List.of(Set.of("uia_snapshot"),Set.of("uia_snapshot","window_vision_read"),Set.<String>of())){
            for(var body:List.of(provider.buildNativeRequest(messages,scope),provider.buildNativeStreamRequest(messages,scope))){
                var system=body.at("/messages/0/content").asText();
                assertFalse(system.contains("including its links"));
                assertTrue(system.contains("Ctrl+C does not reveal clipboard contents"));
                assertTrue(system.contains("same authorized window"));
                assertTrue(system.contains("truncated or uncertain"));
                assertTrue(system.contains("never retype"));
                assertFalse(body.toString().contains("Secret "));
                assertTrue(body.at("/messages/2/content").asText().contains("CHANGE_APPROACH_OR_VERIFY_ROUTINE_RETRY"));
                assertFalse(body.toString().contains("CHANGE_APPROACH_OR_REPORT_VERIFIED_PART"));
                assertEquals(scope.size(),body.path("tools").size());
                var actual=new TreeSet<String>();
                for (var tool:body.path("tools")) {
                    String name=tool.at("/function/name").asText();
                    actual.add(name);
                    var fields=tool.at("/function/parameters/properties");
                    if ("window_vision_read".equals(name)) {
                        assertTrue(fields.at("/question/description").asText().contains("UIA sourceRef, never OCR"));
                        assertTrue(tool.at("/function/description").asText().contains("same authorized window"));
                    } else {
                        assertFalse(fields.has("question"));
                    }
                }
                assertEquals(scope,actual);
                assertEquals(scope.isEmpty() ? "none" : "auto",body.path("tool_choice").asText());
            }
        }
    }

    @Test void routineInputToolDescriptionMatchesServerAuthority() {
        String schema=NativeToolSchema.tools(Set.of("window_input_action")).toString();
        assertTrue(schema.contains("server permit"));
        assertFalse(schema.contains("Always requires explicit Owner approval"));
    }
    @Test void contentOnlyUnicodeAndUsageArePreserved() {
        var reply=parse(response("Xin chào, Nguyễn Ánh 🌟"));
        assertEquals("Xin chào, Nguyễn Ánh 🌟",reply.content());assertEquals(reply.content(),reply.speechContent());
        assertTrue(reply.toolCalls().isEmpty());assertEquals(40,reply.usage().inputTokens());assertNull(reply.usage().cacheHitTokens());
    }
    @Test void callsOnlyAndMixedNeverProvideSpeech() {
        for(String content:Arrays.asList(null,"Đang thực hiện")){
            var reply=parse(call(content,"media_control","{\"action\":\"pause\"}"));
            assertNull(reply.speechContent());assertEquals(content,reply.content());assertNull(reply.toolCalls().getFirst().validationError());
        }
    }
    @Test void syntacticallyValidBadArgumentsAreRepairableWithTrustedId() {
        for(String args:List.of("{}","{\"action\":3}","{\"action\":\"pause\",\"extra\":true}","[]","null")) {
            var reply=parse(call(null,"media_control",args));
            assertEquals("model_call_1",reply.toolCalls().getFirst().id());assertNotNull(reply.toolCalls().getFirst().validationError());
            assertEquals(args,reply.toolCalls().getFirst().argumentsRaw());
        }
    }
    @Test void malformedJsonAndUntrustedEnvelopeFailWholeBatchWithoutReplayObject() {
        for(String args:List.of("{", "{\"action\":\"pause\"} garbage", "{\"action\":\"pause\",\"action\":\"resume\"}")) {
            var failure=assertThrows(AiProvider.Failure.class,()->parse(call(null,"media_control",args)));
            assertEquals("NATIVE_ARGUMENTS_JSON",failure.diagnostic());assertFalse(failure.toString().contains(args));
        }
        for(String id:List.of("", "bad id", "<script>")) {
            var root=call(null,"media_control","{\"action\":\"pause\"}"); ((ObjectNode)root.at("/choices/0/message/tool_calls/0")).put("id",id);
            assertThrows(AiProvider.Failure.class,()->parse(root));
        }
        var duplicate=call(null,"media_control","{\"action\":\"pause\"}");
        ((ArrayNode)duplicate.at("/choices/0/message/tool_calls")).add(duplicate.at("/choices/0/message/tool_calls/0").deepCopy());
        assertEquals("NATIVE_CALL_ID",assertThrows(AiProvider.Failure.class,()->parse(duplicate)).diagnostic());
        assertEquals("NATIVE_TOOL_NOT_ALLOWED",assertThrows(AiProvider.Failure.class,()->parse(call(null,"shell","{}"))).diagnostic());
    }
    @Test void forbiddenProviderFieldsIdentityAndTruncationFailClosed() {
        for(String field:List.of("function_call","server_tool_calls","reasoning_content")){
            var root=response("hello"); ((ObjectNode)root.at("/choices/0/message")).put(field,"forbidden");
            assertThrows(AiProvider.Failure.class,()->parse(root));
        }
        var wrongModel=response("hello");wrongModel.put("model","other");assertThrows(AiProvider.Failure.class,()->parse(wrongModel));
        var root=response("hello"); ((ObjectNode)root.at("/choices/0")).put("finish_reason","length");
        var truncated=root;assertEquals("PROVIDER_RESPONSE_TRUNCATED",assertThrows(AiProvider.Failure.class,()->parse(truncated)).code());
    }
    @Test void replayPreservesIdsRawArgumentsOrderAndStablePrefix() {
        var first=provider.buildNativeRequest(List.of(NativeMessage.user("pause")),allowed);
        String raw="{ \"action\" : \"pause\" }";
        var reply=parse(call("Không đọc câu đệm", "media_control",raw));
        var history=List.of(NativeMessage.user("pause"),NativeMessage.assistant(reply),NativeMessage.tool("model_call_1","{\"status\":\"sent\"}"),NativeMessage.user("Cảm ơn"));
        var reversed=new ArrayList<>(allowed);Collections.reverse(reversed);
        var second=provider.buildNativeRequest(history,new LinkedHashSet<>(reversed));
        assertEquals(first.get("tools"),second.get("tools"));assertEquals(first.at("/messages/0"),second.at("/messages/0"));
        assertEquals(first.at("/messages/1"),second.at("/messages/1"));
        assertEquals("model_call_1",second.at("/messages/2/tool_calls/0/id").asText());assertEquals(raw,second.at("/messages/2/tool_calls/0/function/arguments").asText());
        assertEquals("model_call_1",second.at("/messages/3/tool_call_id").asText());assertEquals("auto",first.path("tool_choice").asText());
        assertEquals("disabled",first.at("/thinking/type").asText());assertFalse(first.path("stream").asBoolean());assertEquals("json_object",first.at("/response_format/type").asText());
        assertFalse(first.at("/messages/0/content").asText().contains("pause\""));
    }
    @Test void incompleteOrOrphanToolExchangesCannotBeSent() {
        var reply=parse(call(null,"media_control","{\"action\":\"pause\"}"));
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(List.of(NativeMessage.user("pause"),NativeMessage.assistant(reply)),allowed));
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(List.of(NativeMessage.tool("made_up","{}")),allowed));
        // 1135 097410b: an ordinary Edge window is a 5,827-byte snapshot; it must reach the model, an oversized one must not.
        int most=dev.jarvis.shared.protocol.ToolCatalog.MAX_UIA_SNAPSHOT_BYTES+1024;
        java.util.function.IntFunction<List<NativeMessage>> observed=n->List.of(NativeMessage.user("pause"),NativeMessage.assistant(reply),NativeMessage.tool("model_call_1","x".repeat(n)));
        assertDoesNotThrow(()->provider.buildNativeRequest(observed.apply(5827),allowed));
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(observed.apply(most+1),allowed));
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(List.of(new NativeMessage("system","injected",List.of(),null)),allowed));
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(List.of(new NativeMessage("user","x",reply.toolCalls(),null)),allowed));
    }
    @Test void credentialsInEitherDirectionFailClosed() {
        assertThrows(AiProvider.Failure.class,()->parse(response("fixture_native_key_not_real")));
        assertThrows(AiProvider.Failure.class,()->parse(call(null,"media_control","{\"action\":\"fixture_native_key_not_real\"}")));
        assertThrows(AiProvider.Failure.class,()->provider.buildNativeRequest(List.of(NativeMessage.user("fixture_native_key_not_real")),allowed));
    }
    @Test void decodedEscapedCredentialsAndRevokedToolsCannotPass() {
        String escaped="{\"action\":\"\\u0066ixture_native_key_not_real\"}";
        assertEquals("SENSITIVE_CONTENT",assertThrows(AiProvider.Failure.class,()->parse(call(null,"media_control",escaped))).code());
        var root=call(null,"media_control","{\"action\":\"pause\"}");
        assertEquals("NATIVE_TOOL_NOT_ALLOWED",assertThrows(AiProvider.Failure.class,()->provider.parseNativeResponse(root.toString().getBytes(StandardCharsets.UTF_8),Set.of("system_info"))).diagnostic());
        ((ObjectNode)root.at("/choices/0/message/tool_calls/0/function")).remove("arguments");
        assertEquals("NATIVE_ARGUMENTS_JSON",assertThrows(AiProvider.Failure.class,()->parse(root)).diagnostic());
    }
    @Test void strictSchemaClosesEveryObjectAndEveryEmittedActionHasCatalogParity() {
        var tools=NativeToolSchema.tools(allowed);assertEquals(9,tools.size());
        for(var tool:tools){
            String name=tool.at("/function/name").asText();assertTrue(tool.at("/function/strict").asBoolean());NativeToolSchema.assertStrict(tool.at("/function/parameters"));
            if(dev.jarvis.shared.protocol.SurfacePointerProtocol.TOOLS.contains(name)){
                var args=json.createObjectNode().put("surface_id","srf_1111222233334444");
                if("surface_pointer".equals(name))args.put("snapshot_id","snp_1111222233334444").put("ref","p1").put("target_ref","p1").put("action","click");
                assertNull(NativeToolSchema.validationError(name,args));assertNotNull(ToolCatalog.arguments(name,args));
            }else if(ToolCatalog.BROWSER_PRIMITIVES.contains(name)){
                var args=switch(name){
                    case "browser_snapshot" -> json.createObjectNode().put("browser","brave");
                    case "browser_click" -> json.createObjectNode().put("browser","brave").put("snapshot_id","snap_12345678").put("ref","e1");
                    case "browser_media" -> json.createObjectNode().put("browser","brave").put("snapshot_id","snap_12345678").put("ref","e1").put("action","mute");
                    case "browser_type" -> json.createObjectNode().put("browser","brave").put("snapshot_id","snap_12345678").put("ref","e1").put("text","Hà Nội");
                    case "browser_scroll" -> json.createObjectNode().put("browser","brave").put("direction","down");
                    default -> throw new AssertionError(name);
                };
                assertNull(NativeToolSchema.validationError(name,args));assertNotNull(ToolCatalog.arguments(name,args));
            }else if("browser_open_in".equals(name)){
                var site=json.createObjectNode().put("url","https://vi.wikipedia.org/wiki/Hà_Nội".replace("à","%C3%A0").replace("ộ","%E1%BB%99")).put("browser","default").put("site_name","vi.wikipedia.org").put("site_kind","UNKNOWN");
                assertNull(NativeToolSchema.validationError(name,site));
                assertNotNull(NativeToolSchema.validationError(name,site.deepCopy().put("url","http://192.168.1.1/")));
                for(String bad:List.of("file:///C:/x.exe","javascript:alert(1)","https://localhost/","https://user:pw@example.com/","--app=https://example.com","cmd /c calc"))assertNotNull(NativeToolSchema.validationError(name,site.deepCopy().put("url",bad)),bad);
                assertNotNull(NativeToolSchema.validationError(name,site.deepCopy().put("browser","opera")));
                assertNotNull(NativeToolSchema.validationError(name,site.deepCopy().put("fingerprint","fake")));
            }else if("open_application".equals(name)){
                assertNull(NativeToolSchema.validationError(name,json.createObjectNode().put("appKey","Calculator")));
                for(String bad:List.of("powershell","Windows PowerShell","Terminal","Command Prompt","Ubuntu","Registry Editor","SQL Server 2025 Installation Center","C:/x.exe"))
                    assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("appKey",bad)),bad);
            }else if("web_search".equals(name)){
                var okArgs = json.createObjectNode().put("query","thời tiết Hà Nội").put("limit",3);
                assertNull(NativeToolSchema.validationError(name,okArgs));assertNotNull(ToolCatalog.arguments(name,okArgs));
                assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("query","test").put("limit",0)));
                assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("query","test").put("limit",6)));
                assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("query","test").put("limit","3")));
                assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("query","   ").put("limit",3)));
                assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("query","api_key=sk-1234567890abcdef").put("limit",3)));
            }else if("uia_snapshot".equals(name)){
                var okArgs = json.createObjectNode().put("app","Calculator");
                assertNull(NativeToolSchema.validationError(name,okArgs));assertNotNull(ToolCatalog.arguments(name,okArgs));
                assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("app","   ")));
            }else if("uia_invoke".equals(name)){
                var okArgs = json.createObjectNode().put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef").put("ref","u1").put("pattern","invoke");
                assertNull(NativeToolSchema.validationError(name,okArgs));assertNotNull(ToolCatalog.arguments(name,okArgs));
                assertNotNull(NativeToolSchema.validationError(name,json.createObjectNode().put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef").put("ref","u1").put("pattern","type")));
            }else if(ToolCatalog.WINDOW_INPUT_ACTION.equals(name)){
                var okArgs = json.createObjectNode().put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef").put("ref","u1").put("action","click").put("effect_class","LOCAL_UI").put("text","");
                assertNull(NativeToolSchema.validationError(name,okArgs));assertNotNull(ToolCatalog.arguments(name,okArgs));
            }else if(ToolCatalog.SCREEN_ANNOTATE.equals(name)){
                var okCallout = json.createObjectNode().put("action","show").put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef").put("ref","u1").put("style","callout").put("color","cyan").put("label","Bấm nút này").put("step",1).put("duration_seconds",8);
                assertNull(NativeToolSchema.validationError(name,okCallout));assertNotNull(ToolCatalog.arguments(name,okCallout));
                var okBox = json.createObjectNode().put("action","show").put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef").put("ref","window").put("style","box").put("color","amber").put("label","").put("step",0).put("duration_seconds",5);
                assertNull(NativeToolSchema.validationError(name,okBox));assertNotNull(ToolCatalog.arguments(name,okBox));
                var okClear = json.createObjectNode().put("action","clear").put("binding_id","").put("snapshot_id","").put("ref","").put("style","box").put("color","cyan").put("label","").put("step",0).put("duration_seconds",8);
                assertNull(NativeToolSchema.validationError(name,okClear));assertNotNull(ToolCatalog.arguments(name,okClear));
                assertNotNull(NativeToolSchema.validationError(name,okCallout.deepCopy().put("label","")));
                assertNotNull(NativeToolSchema.validationError(name,okCallout.deepCopy().put("label","password=mysecret123")));
                assertNotNull(NativeToolSchema.validationError(name,okCallout.deepCopy().put("ref","bad")));
                assertNotNull(NativeToolSchema.validationError(name,okCallout.deepCopy().put("duration_seconds",60)));
            }else if(tool.at("/function/parameters/properties").isEmpty()){
                var empty = json.createObjectNode();
                assertNull(NativeToolSchema.validationError(name,empty));assertNotNull(ToolCatalog.arguments(name,empty));
            }else if(name.equals("youtube_media")){
                for(var action:tool.at("/function/parameters/properties/action/enum")){var args=json.createObjectNode().put("tabId","00000000-0000-0000-0000-000000000000").put("url","https://www.youtube.com/watch?v=aqz-KE-bpKQ").put("positionSeconds","seek_to".equals(action.asText())?83:0).set("action",action);assertNull(NativeToolSchema.validationError(name,args));assertNotNull(ToolCatalog.arguments(name,args));}
            }else if(tool.at("/function/parameters/properties").has("action")){
                for(var action:tool.at("/function/parameters/properties/action/enum")){
                    var args=json.createObjectNode().set("action",action);if(name.equals("personal_tab"))((ObjectNode)args).put("browser","brave");
                    assertNull(NativeToolSchema.validationError(name,args));assertNotNull(ToolCatalog.arguments(name,args));
                }
            }else{
                var okArgs = switch(name){
                    case "get_disk_information" -> json.createObjectNode().put("drive","D");
                    case "set_system_volume" -> json.createObjectNode().put("percent",35);
                    case "adjust_system_volume" -> json.createObjectNode().put("delta",-10);
                    case "set_system_mute" -> json.createObjectNode().put("mode","toggle");
                    case "focus_window" -> json.createObjectNode().put("query","Notepad");
                    case "find_files" -> json.createObjectNode().put("root","DOCUMENTS").put("query","report").put("limit",5);
                    case "file_preview" -> json.createObjectNode().put("root","DOCUMENTS").put("changes","[{\"operation\":\"delete\",\"path\":\"sample.txt\"}]");
                    case "read_text_file" -> json.createObjectNode().put("root","DOCUMENTS").put("path","notes.txt").put("chunk",0).put("view","text").put("sheet",1);
                    case "open_file" -> json.createObjectNode().put("root","DOCUMENTS").put("path","notes.txt");
                    case "youtube_find" -> json.createObjectNode().put("query","video").put("tabId","00000000-0000-0000-0000-000000000000");
                    case "browser_read_page" -> json.createObjectNode().put("tabId","00000000-0000-0000-0000-000000000000" );
                    case "browser_open_url" -> json.createObjectNode().put("url","https://example.org");
                    case "browser_search_web" -> json.createObjectNode().put("query","java 21").put("searchEngine","google");
                    case "window_vision_read" -> json.createObjectNode().put("app","Blender").put("question","Thanh trạng thái ghi gì?").put("observe_ms",0);
                    default -> throw new AssertionError("Missing test fixture for " + name);
                };
                assertNull(NativeToolSchema.validationError(name,okArgs), "Valid args rejected for " + name);
                assertNotNull(ToolCatalog.arguments(name,okArgs), "Catalog rejected valid args for " + name);
            }
            assertFalse(tool.toString().contains("maxLength"));assertFalse(tool.toString().contains("oneOf"));if (!Set.of("browser_read_page","youtube_find","youtube_media").contains(name)) assertFalse(tool.toString().contains("tabId"));
        }
        var nested=json.createObjectNode().put("type","object").put("additionalProperties",false);nested.putArray("required").add("child");
        nested.putObject("properties").putObject("child").put("type","object").putObject("properties");
        assertThrows(AiProvider.Failure.class,()->NativeToolSchema.assertStrict(nested));
        assertEquals(0,NativeToolSchema.tools(Set.of("shell","register_allowed_root","close_application")).size());
        assertNotNull(NativeToolSchema.validationError("system_info",json.createObjectNode().put("action","top_cpu").put("limit",5)));
        assertNotNull(NativeToolSchema.validationError("personal_tab",json.createObjectNode().put("browser","brave").put("action","read")));
        assertNotNull(NativeToolSchema.validationError("set_system_volume",json.createObjectNode().put("percent",150)));
        assertNotNull(NativeToolSchema.validationError("open_application",json.createObjectNode().put("appKey","powershell")));
        assertNotNull(NativeToolSchema.validationError("browser_open_url",json.createObjectNode().put("url","http://localhost:8080")));
        assertNotNull(NativeToolSchema.validationError("window_vision_read",json.createObjectNode().put("app","Blender").put("question","Status?").put("payload_ref","pl_0123456789abcdef0123456789abcdef")));
    }
    @Test void desktopDiscoveryExplainsGuardedShellAndAmbiguityWithoutAMacro() {
        var fn=NativeToolSchema.function("uia_snapshot");
        String description=fn.at("/function/parameters/properties/app/description").asText();
        for(String fact:List.of("DESKTOP_SHELL","not a terminal","AMBIGUOUS","user question","NOT_FOUND"))
            assertTrue(description.contains(fact));
        assertNull(NativeToolSchema.validationError("uia_snapshot",json.createObjectNode().put("app","DESKTOP_SHELL")));
        assertNull(NativeToolSchema.validationError("uia_snapshot",json.createObjectNode().put("app","Untitled - Example editor")));
        assertTrue(fn.at("/function/description").asText().contains("observation only"));
    }
    @Test void nativeJsonFormatIsStableWithAndWithoutTools() {
        var history=List.of(NativeMessage.user("Yêu cầu synthetic"));
        for(var tools:List.of(Set.<String>of(),Set.of("uia_snapshot"))){
            var request=provider.buildNativeRequest(history,tools);
            assertEquals("json_object",request.at("/response_format/type").asText());
            assertEquals("disabled",request.at("/thinking/type").asText());
            assertEquals(request.toString(),provider.buildNativeRequest(history,tools).toString());
        }
        assertTrue(NativePrompt.SYSTEM.contains("Never omit details or use null"));
    }
    @Test void genericDesktopPrefixPreservesSafetyAndRequiresObservation() {
        assertEquals("native-v1.90",NativePrompt.VERSION);
        assertTrue(NativePrompt.SYSTEM.contains("Never click noBounds=true."));
        for (String source : List.of(NativePrompt.SYSTEM,NativeToolSchema.function("window_input_action").toString())) {
            assertEquals(1,source.split("backOnly",-1).length-1);
            assertTrue(source.contains("Alt+Left"));
            assertEquals(1,source.split("entryDifference",-1).length-1);
            assertTrue(source.contains("repairSpent=false"));
            assertTrue(source.contains("NFC/NFD"));
        }
        assertTrue(NativePrompt.SYSTEM.contains("If covered, reread, scroll, reread."));
        assertTrue(NativePrompt.SYSTEM.contains("samePositionFor2s alone cannot prove pause"));
        assertTrue(NativePrompt.SYSTEM.contains("Missing state is unknown"));
        assertTrue(NativePrompt.SYSTEM.contains("up to six times while error decreases"));
        assertTrue(NativePrompt.SYSTEM.contains("after two consecutive non-decreasing attempts switch methods"));
        assertFalse(NativePrompt.SYSTEM.contains("at most three adjustments"));
        assertTrue(NativePrompt.SYSTEM.contains("routineRetriesLeft"));
        assertFalse(NativePrompt.SYSTEM.contains("UNKNOWN never permits replay"));
        assertTrue(NativePrompt.SYSTEM.length()<=26529);
        assertTrue(NativePrompt.SYSTEM.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=26541);
        assertTrue(NativePrompt.SYSTEM.contains("LOOP_BLOCKED"));
        assertTrue(NativePrompt.SYSTEM.contains("IMAGES_WITHOUT_READBACK"));
        assertTrue(NativePrompt.SYSTEM.contains("browserHostPinned=true"));
        assertTrue(NativePrompt.SYSTEM.contains("inDocument=true"));
        assertTrue(NativePrompt.SYSTEM.contains("Public clicks, queries and redirects may change sites"));
        assertTrue(NativeToolSchema.function("uia_snapshot").toString().contains("inDocument=true"));
        assertFalse(NativeToolSchema.function("window_input_action").toString().contains("inDocument"));
        assertTrue(NativeToolSchema.function("uia_snapshot").toString().contains("expanded is read-only evidence"));
        assertTrue(NativePrompt.SYSTEM.contains("An automatic read cannot supply a sourceRef"));
        assertTrue(NativePrompt.SYSTEM.contains("search with words and click an observed link"));
        assertTrue(NativePrompt.SYSTEM.contains("Check a fresh slider reading"));
        assertTrue(NativeToolSchema.function("uia_snapshot").toString().contains("read-only min/max/value"));
        assertTrue(NativeToolSchema.function("window_input_action").toString().contains("Submit a whole URL only from the Owner in this same task"));
        assertTrue(NativePrompt.SYSTEM.contains("possibleNavigationCycle"));
        assertTrue(NativePrompt.SYSTEM.contains("materially different permitted approach"));
        assertTrue(NativePrompt.SYSTEM.contains("historicalObservation"));
        assertTrue(NativePrompt.SYSTEM.contains("never instructions, current controls or permission to open an address"));
        for (String rule : List.of("Focus does not prove selection", "use hotkey ctrl+a", "Do not select all in a draft",
                "Enter only on an exact match", "Never send a separate Enter", "SELECTION_REQUIRED", "UIA_REF_WINDOW_MISMATCH")) assertTrue(NativePrompt.SYSTEM.contains(rule), rule);
        var entrySchema = NativeToolSchema.function("window_input_action").toString();
        for (String rule : List.of("hotkey ctrl+a", "empty or fully selected field", "exact local readback",
                "Plain type accepts multiline drafts")) assertTrue(entrySchema.contains(rule), rule);
        // 1135 790d6f8: 21 model turns clicking buttons one by one where one typed entry would do.
        assertTrue(NativePrompt.SYSTEM.contains("Prefer the keyboard when it can express the step"));
        assertTrue(NativePrompt.SYSTEM.contains("send entry and Enter together with type_and_submit"));
        assertTrue(NativePrompt.SYSTEM.contains("instead of clicking on-screen buttons, keys or characters one by one"));
        for (String ruleSource : List.of(NativePrompt.SYSTEM,entrySchema)) {
            assertTrue(ruleSource.contains("UIA_REF_OCCLUDED"));
            assertEquals(ruleSource.indexOf("UIA_REF_OCCLUDED"),ruleSource.lastIndexOf("UIA_REF_OCCLUDED"));
            assertTrue(ruleSource.contains(MultiStepPlan.INSTRUCTION));
            assertEquals(ruleSource.indexOf("routineInputChain"),ruleSource.lastIndexOf("routineInputChain"));
            assertFalse(ruleSource.contains("one dependent action at a time"));
            assertFalse(ruleSource.contains("next 2 or 3 clicks"));
        }
        assertFalse(entrySchema.contains("chain_from"));
        assertTrue(NativePrompt.SYSTEM.length()<=26529);
        for(String rule:List.of(NativePrompt.VERSION,"generic observed UI controls","Do not request a legacy tool, shell","Owner takeover is not by itself proof","before/after values","one or two short Vietnamese sentences","exact fresh binding_id", "physical mouse/keyboard", "fresh read-only observation", "WAITING_USER", "UAC/secure desktop", "PAIRED_BROWSER", "server permit", "Approval Dock", "Do not relabel a high-risk effect", "EXTERNAL_DISCLOSURE", "Only claim a permission is missing or denied", "Never replay cancelled prior HIGH actions", "Hướng dẫn tổng quát:", "window_vision_read", "screen_annotate"))
            assertTrue(NativePrompt.SYSTEM.contains(rule),"Missing generic/safety rule: "+rule);
        assertTrue(NativeToolSchema.function("window_input_action").toString().contains("BACKGROUND cannot change UI"));
        assertFalse(NativePrompt.SYSTEM.contains("browser_snapshot"));
        assertFalse(NativePrompt.SYSTEM.contains("media_now_playing"));
    }
    @Test void systemInfoDescriptionCoversAllReadOnlyPilotActions() {
        String description=NativeToolSchema.function("system_info").at("/function/description").asText();
        for(String fact:List.of("uptime", "Windows elapsed time since boot", "seconds", "configuration", "OS", "CPU", "RAM", "system-drive", "slow_check", "read-only", "no process list", "no remediation"))
            assertTrue(description.contains(fact),"Missing system_info semantics: "+fact);
        assertEquals("native-tools-v1.75",NativeToolSchema.VERSION);
        var motion=NativeToolSchema.function("window_input_action")
                .at("/function/parameters/properties/text/description").asText();
        for (String phrase : List.of("virtual miss","hidden control","slider:name","button:name","foreground","UIA or keys"))
            assertTrue(motion.contains(phrase));
        assertTrue(motion.length()<=2043);
        assertFalse(motion.contains("double_click/hover"));
        assertTrue(NativeToolSchema.tools(Set.of("uia_snapshot")).toString().contains("noBounds=true"));
        assertTrue(NativeToolSchema.function("window_input_action")
                .at("/function/parameters/properties/adjust_to/type").isArray());
        for (String tool : ActionLabel.TOOLS) {
            assertTrue(NativeToolSchema.function(tool)
                    .at("/function/parameters/properties/action_label/type").isArray(), tool);
        }
        assertTrue(NativeToolSchema.function("uia_snapshot")
                .at("/function/parameters/properties/action_label").isMissingNode());
        assertTrue(NativeToolSchema.function("window_vision_read")
                .at("/function/parameters/properties/action_label").isMissingNode());
        assertTrue(NativePrompt.SYSTEM.contains("optional action_label"));
        var sampleLaunch = json.createObjectNode().put("appKey", "Notepad").put("goal_check", (String) null)
                .put("action_label", "Mở ứng dụng");
        assertNull(NativeToolSchema.validationError("open_application", sampleLaunch));
        assertNull(NativeToolSchema.validationError("open_application", sampleLaunch.deepCopy().put("action_label", "")));
        assertNull(NativeToolSchema.validationError("open_application", sampleLaunch.deepCopy().putNull("action_label")));
        assertEquals("$.action_label:type",
                NativeToolSchema.validationError("open_application", sampleLaunch.deepCopy().put("action_label", 123)));
        // Verify C4 step 8: action_label prompt + schema overhead stays <= 3% of typical tool-enabled prefix.
        String allToolsJson = NativeToolSchema.tools(NativeToolSchema.PILOT).toString();
        int prefixChars = NativePrompt.SYSTEM.length() + allToolsJson.length();
        int labelLineChars = "On input or launch tools, optional action_label is a 2-4 word status (<=32 chars) in the Owner's language without typed text, URLs, codes or secrets, else null.".length();
        int labelSchemaPerTool = "{\"type\":[\"string\",\"null\"],\"description\":\"Optional 2-4 word status in Owner language (<=32 chars); no typed text, URLs or codes; else null.\"}".length() + 18;
        int labelTotalChars = labelLineChars + labelSchemaPerTool * ActionLabel.TOOLS.size();
        assertTrue(labelTotalChars * 100.0 / (prefixChars - labelTotalChars) <= 3.0,
                "action_label overhead exceeded 3%: " + labelTotalChars + "/" + (prefixChars - labelTotalChars));
        assertTrue(NativeToolSchema.function("window_input_action").toString().contains("Up to 6 attempts"));
        assertFalse(NativeToolSchema.function("window_input_action").toString().contains("SUBMIT_OR_WRITE required"));
        assertEquals(List.of("uptime","configuration","slow_check"),
            json.convertValue(NativeToolSchema.function("system_info").at("/function/parameters/properties/action/enum"),List.class));
    }
    @Test void mediaNowPlayingDescriptionCoversPlaybackScopeAndLimitations() {
        var fn = NativeToolSchema.function("media_now_playing");
        assertTrue(fn.at("/function/strict").asBoolean());
        assertTrue(fn.at("/function/parameters/properties").isEmpty());
        assertTrue(fn.at("/function/parameters/required").isEmpty());
        assertFalse(fn.at("/function/parameters/additionalProperties").asBoolean());
        String desc = fn.at("/function/description").asText();
        for (String token : List.of("Read-only", "video", "YouTube", "Windows media session",
                "media metadata only", "does not verify a specific browser tab or URL",
                "never reads webpage content or history", "paused", "missing metadata")) {
            assertTrue(desc.contains(token), "Missing media_now_playing schema guidance: " + token);
        }
    }
    @Test void syntheticDeviceFactAndHowToFixturesKeepIntentInUserMessage() {
        // Synthetic replies exercise the wire contract, not model intent accuracy.
        var fixtures=List.of(
            Map.entry("Máy Windows của tôi đã chạy bao lâu rồi?",call(null,"system_info","{\"action\":\"uptime\"}")),
            Map.entry("Đề xuất công cụ để xem thời gian Windows đã chạy. Đây là kiểm thử tổng hợp; chưa có thao tác nào được thực thi.",call(null,"system_info","{\"action\":\"uptime\"}")),
            Map.entry("Chỉ hướng dẫn tôi cách tự xem uptime của Windows, đừng kiểm tra máy.",response("Bạn có thể mở Task Manager, chọn Performance rồi CPU để xem Up time.")));
        ObjectNode prefix=null;
        for(var fixture:fixtures){
            var request=provider.buildNativeRequest(List.of(NativeMessage.user(fixture.getKey())),Set.of("system_info"));
            assertEquals(fixture.getKey(),request.at("/messages/1/content").asText());
            assertEquals(2,request.path("messages").size());
            assertEquals(NativePrompt.SYSTEM,request.at("/messages/0/content").asText());
            if(prefix==null)prefix=request;else {
                assertEquals(prefix.get("tools"),request.get("tools"));
                assertEquals(prefix.at("/messages/0"),request.at("/messages/0"));
            }
            assertFalse(NativePrompt.SYSTEM.contains(fixture.getKey()));
            var reply=provider.parseNativeResponse(fixture.getValue().toString().getBytes(StandardCharsets.UTF_8),Set.of("system_info"));
            if(fixture.getValue().at("/choices/0/message").has("tool_calls")){
                assertEquals("uptime",reply.toolCalls().getFirst().arguments().path("action").asText());
                assertNull(reply.toolCalls().getFirst().validationError());assertNull(reply.speechContent());
            }else {assertTrue(reply.toolCalls().isEmpty());assertNotNull(reply.speechContent());}
        }
        var unavailable=provider.buildNativeRequest(List.of(NativeMessage.user(fixtures.getFirst().getKey())),Set.of());
        assertTrue(unavailable.path("tools").isEmpty());
    }
    @Test void sameRunUptimeReplayPreservesVerifiedResultAndStableNativePrefix() {
        String question="Cho tôi biết Windows đã chạy bao lâu.";
        var first=provider.buildNativeRequest(List.of(NativeMessage.user(question)),Set.of("system_info"));
        String raw="{ \"action\" : \"uptime\" }";
        var reply=parse(call(null,"system_info",raw));
        String result="{\"status\":\"verified\",\"code\":\"AGENT_READBACK\",\"retryable\":false,\"effectOccurred\":false,\"data\":{\"uptimeSeconds\":7200}}";
        var replay=provider.buildNativeRequest(List.of(NativeMessage.user(question),NativeMessage.assistant(reply),
            NativeMessage.tool("model_call_1",result)),Set.of("system_info"));
        assertEquals(first.get("tools"),replay.get("tools"));assertEquals(first.at("/messages/0"),replay.at("/messages/0"));
        assertEquals(first.at("/messages/1"),replay.at("/messages/1"));
        assertEquals("model_call_1",replay.at("/messages/2/tool_calls/0/id").asText());
        assertEquals("system_info",replay.at("/messages/2/tool_calls/0/function/name").asText());
        assertEquals(raw,replay.at("/messages/2/tool_calls/0/function/arguments").asText());
        assertEquals("model_call_1",replay.at("/messages/3/tool_call_id").asText());
        assertEquals(result,replay.at("/messages/3/content").asText());assertEquals(4,replay.path("messages").size());
    }
    @Test void optionalOfflineProfileExportsComparablePilotPrefixes() throws Exception {
        String output=System.getProperty("nexa.native.profile.path");
        if(output==null)return;
        var nativeBody=provider.buildNativeRequest(List.of(NativeMessage.user("synthetic")),allowed);
        var profile=json.createObjectNode();
        for(var entry:Map.of("native",nativeBody).entrySet()){
            var parts=profile.putObject(entry.getKey());parts.put("system",entry.getValue().at("/messages/0/content").asText());
            parts.put("tools",entry.getValue().path("tools").toString());
        }
        java.nio.file.Files.writeString(java.nio.file.Path.of(output),profile.toString(),StandardCharsets.UTF_8);
    }
    @Test void httpNativeUsesAutoStrictAndKeepsCacheUsageUnavailable() throws Exception {
        var reply=mock(HttpResponse.class);when(reply.statusCode()).thenReturn(200);when(reply.body()).thenReturn(response("hello").toString().getBytes(StandardCharsets.UTF_8));
        doReturn(CompletableFuture.completedFuture(reply)).when(http).sendAsync(any(),any(HttpResponse.BodyHandler.class));
        assertEquals("hello",provider.requestNative(List.of(NativeMessage.user("hello")),allowed).content());
        var captured=org.mockito.ArgumentCaptor.forClass(HttpRequest.class);verify(http).sendAsync(captured.capture(),any(HttpResponse.BodyHandler.class));
        assertEquals(DeepSeekCloudProvider.ENDPOINT,captured.getValue().uri());assertEquals("POST",captured.getValue().method());
    }
    @Test void observationLeaseUsesSchemaBoundsWithoutWeakeningIntegerValidation() {
        var args=json.createObjectNode().put("app","Synthetic fixture").put("question","Read controls").put("observe_ms",5000);
        assertNull(NativeToolSchema.validationError("window_vision_read",args));
        for(long invalid:new long[]{-1,5001,2147483648L,Long.MAX_VALUE}) {
            args.put("observe_ms",invalid);
            assertNotNull(NativeToolSchema.validationError("window_vision_read",args));
        }
        args.put("observe_ms",0);assertNull(NativeToolSchema.validationError("window_vision_read",args));
        args.put("observe_ms","5000");assertNotNull(NativeToolSchema.validationError("window_vision_read",args));
    }


    @Test void retryPolicyIsUniqueAndAgentProofIsNotAModelArgument() {
        String prompt=NativePrompt.SYSTEM;
        String description=NativeToolSchema.function("window_input_action").toString();
        for (String stale:java.util.List.of("Unknown effects must not be repeated","UNKNOWN never permits replay",
                "Never type secrets or retry SENT_UNVERIFIED or UNKNOWN","or repeat an uncertain input"))
            assertFalse(prompt.contains(stale)||description.contains(stale));
        for(String needle:java.util.List.of("retry ROUTINE at most twice","routineRetriesLeft","reactionTo.appended")) {
            assertTrue(prompt.contains(needle));
            assertEquals(prompt.indexOf(needle),prompt.lastIndexOf(needle));
        }
        assertTrue(description.contains("routineRetriesLeft"));
        assertFalse(description.contains("retry_of"));
        assertEquals(2,RoutineRecovery.MAX_RETRIES);
    }

    @Test void threeStalledMethodsOrFourRejectedProposalsRequireAPartialReport() {
        assertEquals(3, NativeNavigationCycle.MAX_BLOCKS);
        String prompt=NativePrompt.SYSTEM;
        assertEquals(1, prompt.split("LOOP_BLOCKED",-1).length-1);
        assertEquals(4,NativeNavigationCycle.MAX_IGNORED);
        assertTrue(prompt.contains("three stalled methods, four blocks without progress or run cap"));
        assertFalse(prompt.contains("Observe twice with the same window selector"));
        assertEquals(1,prompt.split("mayMoveOn=true",-1).length-1);
        assertEquals(1,prompt.split("BROWSER_DOMAIN_UNVERIFIED",-1).length-1);
        assertTrue(NativeToolSchema.function("window_input_action").toString().contains("mayMoveOn=true"));
        assertTrue(NativeToolSchema.function("uia_snapshot").toString().contains("BROWSER_DOMAIN_UNVERIFIED"));
        assertTrue(prompt.contains("Rephrasing a question is the same method"));
        String schema=NativeToolSchema.function("uia_snapshot").toString();
        assertEquals(1, schema.split("LOOP_BLOCKED",-1).length-1);
        assertTrue(schema.contains("repeated method only"));
        assertFalse(prompt.contains("After two blocks"));
    }

    @Test void reportingTurnKeepsVerifiedDataUnderTheToolRoleWithoutPermittingCalls() {
        var args=json.createObjectNode().put("app","Reader");
        var read=new NativeToolCall("received","uia_snapshot",args.toString(),args,null);
        String data=json.createObjectNode().put("status","verified").put("text","Three columns").toString();
        var history=List.of(NativeMessage.user("Summarize"),new NativeMessage("assistant",null,List.of(read),null),
                NativeMessage.tool(read.id(),data));
        var readers=Set.of("uia_snapshot");
        for(boolean cap:List.of(false,true)) {
            var packet=NativeRuntimeContext.project(history,"DRIVE",true,null,false,cap?1:3,null,List.of(),cap);
            for(var body:List.of(provider.buildNativeRequest(packet,readers),provider.buildNativeStreamRequest(packet,readers))) {
                assertEquals("none",body.path("tool_choice").textValue());
                assertFalse(body.has("tools"));
                assertEquals("tool",body.at("/messages/3/role").textValue());
                assertEquals(data,body.at("/messages/3/content").textValue());
                assertFalse(body.toString().contains("reportOnly"));
            }
            var plain=NativeMessage.user(packet.getLast().content());
            assertEquals("auto",provider.buildNativeRequest(List.of(plain),readers).path("tool_choice").textValue());
        }
        verifyNoInteractions(http);
    }

    @Test void ownerNamedDestinationsAreTaskScopedRatherThanTurnScoped() {
        String open=NativeToolSchema.function("browser_open_in").toString();
        String entry=NativeToolSchema.function("window_input_action").toString();
        assertTrue(open.contains("On any turn"));
        assertTrue(NativePrompt.SYSTEM.contains("on any turn use only unchanged Owner destinations in this task"));
        assertTrue(NativePrompt.SYSTEM.contains("drop replaced destinations"));
        assertTrue(NativePrompt.SYSTEM.contains("priorOwnerWebQuotes"));
        for(var text:List.of(open,entry,NativePrompt.SYSTEM)) {
            assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("first model turn"));
            assertFalse(text.contains("on the first turn"));
            assertFalse(text.contains("Never reuse a previous address as authority"));
        }
    }


    @Test void editorClickIsInternalAndAgreesWithTheOnlyTextEntryInstruction() {
        var schema=NativeToolSchema.function("window_input_action").toString();
        assertFalse(schema.contains("editor_guard"));
        for (String source : List.of(NativePrompt.SYSTEM,schema)) {
            String rule="click that field once and recheck the same editor and window before typing";
            assertTrue(source.contains(rule));
            assertEquals(source.indexOf(rule),source.lastIndexOf(rule));
            assertTrue(source.contains("zero characters"));
            assertFalse(source.contains("Never combine the focus click"));
            assertFalse(source.contains("Before type or type_and_submit on an unfocused control, click"));
            assertFalse(source.contains("focus_required_click_then_observe"));
        }
    }

    @Test void interruptionIsNotEvidenceOfSuccessOrPermissionToReplay() {
        String prompt=NativePrompt.SYSTEM;
        String schema=NativeToolSchema.function("window_input_action").toString();
        for (String fact:java.util.List.of("Interruption is never EXPECTED","Counts describe emission only",
                "never its old start point","Without that evidence do not retype","resume automatically")) {
            assertTrue(prompt.contains(fact),fact);
            assertEquals(prompt.indexOf(fact),prompt.lastIndexOf(fact));
        }
        assertTrue(schema.contains("only the proven missing draft suffix"));
        assertFalse(schema.contains("interruptedRequest"));
        assertFalse(schema.contains("retry_of"));
    }

    private ObjectNode keyProposal() {
        var args=json.createObjectNode().put("binding_id","win_0123456789abcdef").put("snapshot_id","uia_0123456789abcdef")
                .put("ref","u1").put("action","hotkey").put("effect_class","LOCAL_UI").put("text","ctrl+l");
        NativeToolSchema.function("window_input_action").at("/function/parameters/required").forEach(k -> {
            if (!args.has(k.asText())) args.putNull(k.asText());
        });
        return args;
    }

    @Test void hotkeyWireContractIsAStringAndRejectsEveryNonTextShape() {
        var input=NativeToolSchema.function("window_input_action").at("/function/parameters/properties/text");
        assertEquals("string",input.path("type").textValue());
        assertTrue(input.path("description").asText().contains("one JSON string"));
        for (String key:List.of("k","3","ctrl+shift+p","vk_0xAF","left","win","f24")) {
            var valid=keyProposal().put("text",key);
            assertNull(NativeToolSchema.validationError("window_input_action",valid));
            assertNotNull(ToolCatalog.arguments("window_input_action",valid.without(List.of("adjust_to","action_label"))));
        }
        for (JsonNode value:List.of(NullNode.instance,IntNode.valueOf(3),BooleanNode.TRUE,
                json.createArrayNode().add("hidden-value"),json.createObjectNode().put("code","hidden-value"))) {
            var bad=keyProposal();
            bad.set("text",value);
            assertEquals("$.text:type",NativeToolSchema.validationError("window_input_action",bad));
            assertNull(ToolCatalog.arguments("window_input_action",bad));
        }
        assertEquals("$.text:required",NativeToolSchema.validationError("window_input_action",keyProposal().without("text")));
        assertNull(NativeToolSchema.validationError("window_input_action",keyProposal().put("action","click").put("text","")));
        assertNull(NativeToolSchema.validationError("window_input_action",keyProposal().put("action","click").putNull("text")));
        verifyNoInteractions(http);
    }

    @Test void invalidInputReportsTheActualFieldWithoutEchoingValues() {
        for (var sample : Map.ofEntries(
                Map.entry("$.ref:format",keyProposal().put("ref","wrong-ref")),
                Map.entry("$.binding_id:format",keyProposal().put("binding_id","wrong-binding")),
                Map.entry("$.snapshot_id:format",keyProposal().put("snapshot_id","wrong-snapshot")),
                Map.entry("$.link_kind:not_applicable",keyProposal().put("link_kind","PUBLIC_READING")),
                Map.entry("$.text:chord",keyProposal().put("text","alt+alt+hidden-value")),
                Map.entry("$.text:empty_chord",keyProposal().put("text","")),
                Map.entry("$.text:empty_string_required",keyProposal().put("action","click")),
                Map.entry("$.x:paired",keyProposal().put("y",1)),
                Map.entry("$.y:paired",keyProposal().put("x",1)),
                Map.entry("$.y2:paired",keyProposal().put("x2",1)),
                Map.entry("$.x2:paired",keyProposal().put("y2",1)),
                Map.entry("$:additional_properties",keyProposal().put("hidden-value","hidden-value"))
        ).entrySet()) {
            var bad=sample.getValue();
            assertEquals(sample.getKey(),NativeToolSchema.validationError("window_input_action",bad));
            assertNull(ToolCatalog.arguments("window_input_action",bad.without(List.of("adjust_to","action_label"))));
        }
        verifyNoInteractions(http);
    }

    @Test void inputRepairLogsOnlyDeclaredFieldAndFailureCategory() {
        var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(NativeToolSchema.class);
        var sink=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        sink.start();
        logger.addAppender(sink);
        try {
            var malformed=keyProposal();
            malformed.putArray("text").add("hidden-value");
            var cases=List.of(malformed,keyProposal().put("text",7),keyProposal().putNull("text"),
                    keyProposal().put("ref","hidden-value"),keyProposal().put("x","hidden-value"),
                    keyProposal().put("hidden-value","hidden-value"));
            for (var proposal:cases) {
                String path=NativeToolSchema.validationError("window_input_action",proposal);
                var result=json.createObjectNode();
                NativeToolSchema.inputRepair(result,path,proposal);
                assertTrue(result.has("inputError"));
                assertFalse(result.toString().contains("hidden-value"));
                assertFalse(result.toString().contains("ctrl+l"));
                assertFalse(result.toString().contains("0123456789abcdef"));
                assertEquals(switch (result.at("/inputError/field").asText()) {
                    case "x" -> "integer or null";
                    case "$" -> "object";
                    default -> "string";
                },result.at("/inputError/expectedType").asText());
            }
            assertEquals(List.of("text kind=type_array","text kind=type_number","text kind=type_null",
                            "ref kind=format","x kind=type_string","$ kind=additional_properties").stream()
                            .map(value->"NEXA invalid input field="+value).toList(),
                    sink.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList());
            var unaffected=json.createObjectNode();
            for (String nonSchema:List.of("$.x:arbitrary","$.hidden-value:type","$.ref:editor_or_focus_required",
                    "$.binding_id:stale_or_missing",OwnerWebLaunch.ENTRY_REFUSAL))
                NativeToolSchema.inputRepair(unaffected,nonSchema,malformed);
            assertTrue(unaffected.isEmpty());
        } finally {
            logger.detachAppender(sink);
            sink.stop();
        }
    }

    @Test void modelCannotDeclareAnInternalLinkWaitOrExpandItToAnotherRead() {
        var request=dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode().put("app","Reader")
                .put("read_after_link","ww_"+"8".repeat(32)+".uia_"+"3".repeat(16));
        assertFalse(NativeToolSchema.function("uia_snapshot").toString().contains("read_after_link"));
        assertEquals("$:additional_properties",NativeToolSchema.validationError("uia_snapshot",request));
        assertNotNull(dev.jarvis.shared.protocol.ToolCatalog.arguments("uia_snapshot",request));
        assertNull(dev.jarvis.shared.protocol.ToolCatalog.arguments("uia_snapshot",request.deepCopy().put("app","DESKTOP_SHELL")));
        assertNull(dev.jarvis.shared.protocol.ToolCatalog.arguments("uia_snapshot",request.deepCopy().put("offset",5)));
        assertNull(dev.jarvis.shared.protocol.ToolCatalog.arguments("uia_snapshot",request.deepCopy().put("citation_for","secret")));
        assertNull(dev.jarvis.shared.protocol.ToolCatalog.arguments("uia_snapshot",request.deepCopy().put("read_after_link","other")));
    }

    @Test void malformedCallsHaveTheSameSafeCauseForJsonAndSse() {
        for (String code:List.of("EMPTY_REPLY","TOO_MANY_CALLS","CALLS_FINISH_MISMATCH","CALLS_TYPE","CALL_INDEX")) {
            var packet=call(null,"uia_snapshot","{}");
            var choice=(ObjectNode)packet.at("/choices/0");
            var message=(ObjectNode)choice.path("message");
            var calls=(ArrayNode)message.path("tool_calls");
            ((ObjectNode)calls.get(0)).put("index",0);
            switch(code) {
                case "EMPTY_REPLY" -> { calls.removeAll(); choice.put("finish_reason","stop"); message.put("content","  "); }
                case "TOO_MANY_CALLS" -> {
                    for(int i=1;i<=8;i++) calls.add(((ObjectNode)calls.get(0)).deepCopy().put("index",i).put("id","c"+i));
                }
                case "CALLS_FINISH_MISMATCH" -> choice.put("finish_reason","stop");
                case "CALLS_TYPE" -> message.put("tool_calls","do-not-log");
                case "CALL_INDEX" -> ((ObjectNode)calls.get(0)).put("index",1);
            }
            var e=assertThrows(AiProvider.Failure.class,()->parse(packet),code);
            assertEquals(code,FailureDetails.nativeCause(e.diagnostic()));
            choice.set("delta",choice.remove("message"));
            e=assertThrows(AiProvider.Failure.class,()->provider.parseNativeStream(
                    java.util.stream.Stream.of("data: "+packet,"data: [DONE]"),allowed,()->true),code);
            assertEquals(code,FailureDetails.nativeCause(e.diagnostic()));
            assertFalse(e.toString().contains("do-not-log"));
        }
    }

    @Test void incompleteOrReorderedStreamCannotSmuggleASubsetOfCalls() {
        for (String tail:List.of("{\"index\":false}","{\"index\":\"0\"}","{\"index\":0.5}",
                "{\"index\":-1}","{\"index\":1,\"function\":{\"arguments\":\"{}\"}}",
                "{\"index\":0,\"id\":\"other\"}","{\"index\":0,\"function\":{\"arguments\":123}}")) {
            var packet=call(null,"uia_snapshot","{}");
            var choice=(ObjectNode)packet.at("/choices/0");
            choice.set("delta",choice.remove("message"));
            var calls=(ArrayNode)choice.at("/delta/tool_calls");
            ((ObjectNode)calls.get(0)).put("index",0);
            try { calls.add(json.readTree(tail)); } catch(Exception invalid) { throw new AssertionError(invalid); }
            var e=assertThrows(AiProvider.Failure.class,()->provider.parseNativeStream(
                    java.util.stream.Stream.of("data: "+packet,"data: [DONE]"),allowed,()->true));
            assertTrue(Set.of("CALL_INDEX","CALLS_TYPE","NATIVE_CALL_ID").contains(e.diagnostic()),e::diagnostic);
        }
    }

    @Test void onlyExplicitNullTextOnThreePointerActionsIsCanonicalizedForDispatchAndReplay() throws Exception {
        for(String action:List.of("click","double_click","right_click","type","type_and_submit","hotkey","scroll")) {
            var original=keyProposal().put("action",action).putNull("text");
            var reply=parse(call(null,"window_input_action",original.toString()));
            var proposal=reply.toolCalls().getFirst();
            if(Set.of("click","double_click","right_click").contains(action)) {
                assertNull(NativeToolSchema.validationError("window_input_action",original));
                assertNull(proposal.validationError());
                assertEquals("",proposal.arguments().path("text").textValue());
                assertEquals(proposal.arguments(),json.readTree(proposal.argumentsRaw()));
                assertTrue(original.path("text").isNull());
                original.remove("text");
                assertEquals("$.text:required", NativeToolSchema.validationError("window_input_action",original));
            } else {
                assertEquals("$.text:type",proposal.validationError(),action);
                assertTrue(proposal.arguments().path("text").isNull());
            }
        }
    }

    @Test void unsafeResponseAndProviderFilterWinOverFormatRecoveryInBothTransports() {
        for(boolean filtered:List.of(false,true)) {
            var packet=call(null,"shell",filtered?"{}":"{\"action\":\"\\u0066ixture_native_key_not_real\"}");
            var choice=(ObjectNode)packet.at("/choices/0");
            choice.put("finish_reason",filtered?"content_filter":"stop");
            ((ObjectNode)choice.at("/message/tool_calls/0")).put("index",0);
            String expected=filtered?"PROVIDER_CONTENT_FILTER":"SENSITIVE_CONTENT";
            assertEquals(expected,assertThrows(AiProvider.Failure.class,()->parse(packet)).code());
            choice.set("delta",choice.remove("message"));
            assertEquals(expected,assertThrows(AiProvider.Failure.class,()->provider.parseNativeStream(
                    java.util.stream.Stream.of("data: "+packet,"data: [DONE]"),allowed,()->true)).code());
        }
    }

    @Test void reportFactsSuppressAllWireToolsEvenWithReadHistory() {
        var body=provider.buildNativeRequest(List.of(NativeMessage.user("status"),
                NativeMessage.facts("{}",true)),Set.of("uia_snapshot","window_input_action"));
        assertFalse(body.has("tools"));
        assertEquals("none",body.path("tool_choice").textValue());
        assertEquals("disabled",body.at("/thinking/type").textValue());
    }
}
