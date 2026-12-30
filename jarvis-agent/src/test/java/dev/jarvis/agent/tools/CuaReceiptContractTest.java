package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.RawRef;
import dev.jarvis.agent.tools.WindowsUiaInspector.ShellRole;
import dev.jarvis.agent.tools.WindowsUiaInspector.SnapshotResult;
import dev.jarvis.agent.tools.WindowsUiaInspector.SnapshotState;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Offline contract tests for the Cua candidate receipts that the Server validates. A receipt the Server
 * refuses closes the Agent socket with 1008, so every Cua output is checked against ToolCatalog here.
 */
class CuaReceiptContractTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    @Test void pointGapUsesOnlyTheExistingEnabledPrivacyAndSizeChecks() {
        var data=JSON.createObjectNode().put("enabled",true).put("w",1).put("h",2).put("val","private sample");
        assertNull(CuaDesktopBackend.pointGap(data));
        assertEquals(CuaDesktopBackend.RefGap.NO_BOUNDS,CuaDesktopBackend.pointGap(data.deepCopy().put("w",0)));
        assertEquals(CuaDesktopBackend.RefGap.NO_BOUNDS,CuaDesktopBackend.pointGap(data.deepCopy().put("h",-1)));
        assertEquals(CuaDesktopBackend.RefGap.DISABLED,CuaDesktopBackend.pointGap(data.deepCopy().put("enabled",false)));
        assertEquals(CuaDesktopBackend.RefGap.PRIVATE,CuaDesktopBackend.pointGap(data.deepCopy().put("pw",true)));
    }

    @Test void inDocumentIsEvidenceForAnEditorOnlyNeverFocusPermissionOrAnAddress() throws Exception {
        var inspector=new WindowsUiaInspector.PowerShellUiaBackend();
        String sample="""
                {"private":false,"documentHost":"example.org","refs":[
                {"runtimeId":"r1","name":"Find","patterns":["value"],"kind":"edit","inDocument":true},
                {"runtimeId":"r2","name":"Find","patterns":["value"],"kind":"combo","inDocument":true},
                {"runtimeId":"r3","name":"Find","patterns":["value"],"kind":"edit","focused":true},
                {"runtimeId":"r4","name":"Find","patterns":["value"],"kind":"edit","inDocument":"true"},
                {"runtimeId":"r5","name":"Find","patterns":["invoke"],"kind":"button","inDocument":true},
                {"runtimeId":"r6","name":"Find","patterns":["value"],"kind":"combo","inDocument":1},
                {"runtimeId":"r7","name":"Find","patterns":["value"],"kind":"edit","inDocument":false}]}
                """;
        for(boolean hasHost:new boolean[]{true,false}) {
            var payload=hasHost ? sample : sample.replace("example.org","");
            var raw=inspector.parseSnapshot(new WindowsUiaInspector.PowerShellUiaBackend.ScriptOutput(0,payload));
            var output=WindowsUiaInspector.pack("win_0123456789abcdef","uia_0123456789abcdef",
                    "Viewer","Guide",ShellRole.NONE,raw,0,ref -> true).out();
            assertTrue(ToolCatalog.validOutput("uia_snapshot",output));
            assertFalse(output.toString().contains("example.org"));
            assertEquals(7,output.path("refs").size());
            for(int i=0;i<7;i++) {
                var item=output.path("refs").get(i);
                if(hasHost && i<2) assertTrue(item.path("inDocument").booleanValue());
                else assertFalse(item.has("inDocument"));
                assertEquals(i==2,item.path("f").asBoolean());
                assertEquals(1,item.path("p").size());
                assertEquals(i==4?"invoke":"value",item.at("/p/0").asText());
            }
            var field=(ObjectNode)output.at("/refs/0");
            field.put("inDocument",true);
            assertEquals(hasHost,ToolCatalog.validOutput("uia_snapshot",output));
            field.put("inDocument","true");
            assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
            field.put("inDocument",1);
            assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
            field.put("inDocument",false);
            assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
            field.putNull("inDocument");
            assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
            field.remove("inDocument");
            ((ObjectNode)output.at("/refs/4")).put("inDocument",true);
            assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
        }
    }

    @Test void expansionIsOptionalStrictlyBooleanAndDoesNotGrantInputPatterns() throws Exception {
        var inspector=new WindowsUiaInspector.PowerShellUiaBackend();
        var script=new WindowsUiaInspector.PowerShellUiaBackend.ScriptOutput(0,"""
                {"private":false,"refs":[
                {"runtimeId":"x1","name":"More","patterns":["invoke"],"kind":"link","expanded":true},
                {"runtimeId":"x2","name":"Folders","patterns":["invoke"],"kind":"button","expanded":false},
                {"runtimeId":"x3","name":"Files","patterns":["invoke"],"kind":"button","expanded":2},
                {"runtimeId":"x4","name":"Status","patterns":["invoke"],"kind":"button"}]}
                """);
        var output=WindowsUiaInspector.pack("win_0123456789abcdef","uia_0123456789abcdef",
                "Viewer","Guide",ShellRole.NONE,inspector.parseSnapshot(script),0,ref -> true).out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot",output));
        assertTrue(output.at("/refs/0/expanded").booleanValue());
        assertTrue(output.at("/refs/1/expanded").isBoolean());
        assertFalse(output.at("/refs/1/expanded").booleanValue());
        for(int i=2;i<4;i++) assertTrue(output.at("/refs/"+i+"/expanded").isMissingNode());
        assertEquals(1,output.at("/refs/0/p").size());
        assertEquals("invoke",output.at("/refs/0/p/0").asText());
        var link=(ObjectNode)output.at("/refs/0");
        link.put("expanded","true");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
        link.put("expanded",1);
        assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
        link.putNull("expanded");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",output));
    }

    @Test void geometryHintPreservesKeyboardFocusWithoutPublishingAnyCoordinates() throws Exception {
        var engine=new WindowsUiaInspector.PowerShellUiaBackend();
        var script=new WindowsUiaInspector.PowerShellUiaBackend.ScriptOutput(0,"""
                {"private":false,"refs":[
                {"runtimeId":"r1","name":"Find","patterns":["value"],"kind":"edit","focused":true,"noBounds":true},
                {"runtimeId":"r2","name":"Next","patterns":["invoke"],"kind":"button"},
                {"runtimeId":"r3","name":"More","patterns":["invoke"],"kind":"button","noBounds":"true"}]}
                """);
        var snapshot=engine.parseSnapshot(script);
        var packed=WindowsUiaInspector.pack("win_0123456789abcdef","uia_0123456789abcdef",
                "Viewer","Guide",ShellRole.NONE,snapshot,0,ref -> true);
        var data=packed.out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot",data),data.toString());
        assertEquals(3,data.path("refs").size());
        assertTrue(data.at("/refs/0/f").asBoolean());
        assertTrue(data.at("/refs/0/noBounds").asBoolean());
        assertTrue(data.at("/refs/1/noBounds").isMissingNode());
        assertTrue(data.at("/refs/2/noBounds").isMissingNode());
        ((ObjectNode)data.at("/refs/0")).put("noBounds",false);
        assertFalse(ToolCatalog.validOutput("uia_snapshot",data));
        ((ObjectNode)data.at("/refs/0")).put("noBounds","true");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",data));
    }

    @Test void missingRectIsAnExplicitNoInputReceiptWithoutBroadeningOtherFailures() throws Exception {
        for(var gap:CuaDesktopBackend.RefGap.values()) {
            var sdk=new ScriptedSdk();
            var backend=backend(sdk,new FakeWindows());
            backend.useRefPointResolverForTest((rec,ref,permit)->new CuaDesktopBackend.RefPoint(null,gap));
            var out=clickTaskbar(backend);
            assertTrue(sdk.calls.isEmpty());
            assertEquals("STALE_TARGET",out.path("status").asText());
            assertEquals("false",out.path("effectOccurred").textValue());
            assertTrue(ToolCatalog.validOutput("window_input_action",out));
            boolean missing=gap==CuaDesktopBackend.RefGap.NO_BOUNDS;
            assertEquals(missing,dev.jarvis.shared.protocol.WindowTransition.noPointRefusal(out));
            assertEquals(missing?"UIA_REF_NO_BOUNDS":"UIA_REF_POINT_UNVERIFIED",out.path("reason").asText());
            var annotated=WindowReaction.receipt(out,"TRACKED");
            assertFalse(annotated.has("targetState"));
            assertEquals("UNKNOWN",annotated.path("transition").asText());
            assertFalse(dev.jarvis.shared.protocol.WindowTransition.noPointRefusal(((ObjectNode)out.deepCopy()).put("effectOccurred","unknown")));
        }
    }

    @Test void pointRefusalsKeepOnlyAnObservationOnTheSameLiveBinding() throws Exception {
        for (var gap:CuaDesktopBackend.RefGap.values()) {
            var sdk=new ScriptedSdk();
            var windows=new FakeWindows();
            var backend=backend(sdk,windows);
            backend.useRefPointResolverForTest((rec,ref,active)->new CuaDesktopBackend.RefPoint(null,gap));
            var out=clickTaskbar(backend);
            assertTrue(sdk.calls.isEmpty());
            assertEquals(gap==CuaDesktopBackend.RefGap.NO_BOUNDS ? "UIA_REF_NO_BOUNDS" : "UIA_REF_POINT_UNVERIFIED",
                    out.path("reason").textValue());
            var args=Map.of("action","click","ref",out.path("ref").asText(),"binding_id",out.path("bindingId").asText(),
                    "snapshot_id",out.path("snapshotId").asText());
            var source=WindowReaction.begin(args.get("snapshot_id"),windows.taskbar,windows);
            var read=WindowsTools.RefusalRead.capture(source,args,out,7,null,windows,()->true);
            assertNotNull(read);
            assertNull(read.editor());
            assertEquals(7,read.epoch());
            var next=JSON.createObjectNode().put("status","OK").put("app","Reader").put("title","Report")
                    .put("bindingId","win_0000000000000002").put("snapshotId","uia_0000000000000002").put("truncated",false);
            next.putArray("refs"); next.putArray("candidates");
            var proof=read.window().readback(next,windows.taskbar,windows).path("reactionTo");
            assertEquals(args.get("snapshot_id"),proof.path("snapshotId").textValue());
            assertEquals("FOREGROUND",proof.path("relation").textValue());
            var gone=new FakeWindows(){ @Override public boolean destroyed(long handle){return true;} };
            var other=new FakeWindows(){ @Override public Optional<WindowCandidate> findWindow(long h) {
                return Optional.of(reader(h,taskbar.pid(),taskbar.processStartEpochMs()+1,taskbar.title()));
            }};
            assertTrue(read.stillLive(windows.taskbar,windows));
            assertFalse(read.stillLive(null,windows));
            assertFalse(read.stillLive(other.findWindow(windows.taskbar.hwnd()).orElseThrow(),windows));
            for (var invalid:List.of(gone,other)) {
                assertNull(WindowsTools.RefusalRead.capture(source,args,out,7,null,invalid,()->true));
                assertFalse(read.stillLive(windows.taskbar,invalid),"The original window disappeared after refusal");
            }
            var lease=new java.util.concurrent.atomic.AtomicBoolean(true);
            assertNull(WindowsTools.RefusalRead.capture(source,args,out,7,null,windows,()->lease.getAndSet(false)));
            for (var key:List.of("snapshot_id","binding_id","ref","action")) {
                var changed=new java.util.HashMap<>(args);
                changed.put(key,"other");
                assertNull(WindowsTools.RefusalRead.capture(source,changed,out,7,null,windows,()->true),key);
            }
            for (String why:List.of("PRIVATE","UAC_SECURE_DESKTOP","CANCELLED","USER_INTERVENED","UNKNOWN","SENT_UNVERIFIED")) {
                var bad=((ObjectNode)out.deepCopy()).put("status",why);
                assertNull(WindowsTools.RefusalRead.capture(source,args,bad,7,null,windows,()->true),why);
            }
            for (String status:List.of("STALE_TARGET","TARGET_MISMATCH","FOCUS_CHANGED")) {
                var blocked=((ObjectNode)out.deepCopy()).put("status",status).put("reason","CONTROL_NOT_FOCUSED");
                assertNotNull(WindowsTools.RefusalRead.capture(source,args,blocked,7,null,windows,()->true),status);
                assertNull(WindowsTools.RefusalRead.capture(source,args,blocked.put("effectOccurred","unknown"),7,null,windows,()->true));
            }
        }
    }

    @Test void numericEvidenceWithoutVerifiedGeometryNeverYieldsAnInputTarget() {
        var root=JSON.createObjectNode();
        var inputs=root.putArray("sliders");
        var good=inputs.addObject().put("name","Timeline").put("min",0).put("max",506).put("value",2.5);
        inputs.addObject().put("name","Volume").put("min",-10).put("max",100).put("value",100);
        inputs.addObject().put("name","https://example.org/a").put("min",0).put("max",1).put("value",0);
        inputs.addObject().put("min",0).put("max",0).put("value",0);
        inputs.addObject().put("min",1).put("max",5).put("value",0);
        inputs.addObject().put("min",0).put("max",1).put("value","1");
        inputs.addObject().put("min",0).put("max",Double.POSITIVE_INFINITY).put("value",3);
        inputs.addObject().put("min",0).put("max",5).put("value",Double.NaN);
        var readings=WindowsUiaInspector.sliderReadings(root);
        assertEquals(3,readings.size());
        assertFalse(readings.getLast().name().contains("example.org"));
        assertTrue(WindowsUiaInspector.sliderReadings(root.deepCopy().put("private",true)).isEmpty());
        assertTrue(WindowsUiaInspector.sliderReadings(JSON.createObjectNode()).isEmpty());
        assertThrows(UnsupportedOperationException.class,readings::clear);
        var snapshot=new SnapshotResult(SnapshotState.OK,List.of(),false,"",null,null,readings);
        var packed=WindowsUiaInspector.pack("win_0123456789abcdef","uia_0123456789abcdef",
                "Viewer","Guide",ShellRole.NONE,snapshot,0,ref -> true);
        assertTrue(packed.refTargets().isEmpty());
        var data=packed.out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot",data),data.toString());
        assertTrue(data.path("refs").isEmpty());
        assertEquals(2.5,data.at("/sliders/0/value").asDouble());
        assertEquals(506,data.at("/sliders/0/max").asDouble());
        for (var forged : List.of(good.deepCopy().put("ref","u1"),good.deepCopy().put("x",90),
                good.deepCopy().put("name","abc".repeat(22)),good.deepCopy().put("max",Double.POSITIVE_INFINITY),
                good.deepCopy().put("value",507),good.deepCopy().put("value","4"),good.deepCopy().put("min",506))) {
            var altered=data.deepCopy();
            altered.putArray("sliders").add(forged);
            assertFalse(ToolCatalog.validOutput("uia_snapshot",altered));
        }
        var extra=data.deepCopy();
        var list=extra.putArray("sliders");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",extra));
        for (int i=0;i<9;i++) list.add(good);
        assertEquals(8,WindowsUiaInspector.sliderReadings(extra).size());
        assertFalse(ToolCatalog.validOutput("uia_snapshot",extra));
    }

    @Test void displayOnlyAddressIsBoundToTheDocumentHostAndNeverPartOfNormalUiaPacking() {
        String host = dev.jarvis.shared.protocol.BrowserDestination.hostDigest("example.org");
        String address = "https://example.org/watch?v=-7rurBIgjgw";
        var citation = new WindowsUiaInspector.LocalCitation(address);
        var snapshot = new SnapshotResult(SnapshotState.OK, List.of(), false, "", host, citation);
        assertFalse(snapshot.toString().contains(address));
        ObjectNode data = WindowsUiaInspector.pack("win_0123456789abcdef", "uia_0123456789abcdef",
                "Viewer", "Guide", ShellRole.NONE, snapshot, 0, ref -> true).out();
        assertFalse(data.has("localCitation"));
        assertEquals(host, data.path("pageHostHash").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", data.put("localCitation", address)));
        assertFalse(ToolCatalog.validOutput("uia_snapshot", data.deepCopy().put("status","PRIVATE")));
        assertFalse(ToolCatalog.validOutput("uia_snapshot", data.deepCopy().put("sourceRef","forged")));
        assertFalse(ToolCatalog.validOutput("uia_snapshot", data.deepCopy().put("pageHostHash","a".repeat(64))));
        for (String s : List.of("http://example.org/story","https://example.org:443/story","https://example.org/doc#secret",
                "https://example.org/doc?token=aaa","https://example.org/doc?id=a&signature=b","https://example.org/search?q=hi",
                "https://example.org/watch?v=0123456789abcdefghijkl","https://user@example.org/watch",
                "https://example.org/Account/me","https://example.org/signin","https://example.org/private/photo",
                "https://example.org/a/../story","https://example.org/%74oken","https://example.org/a%2fb",
                "https://example.org//attacker.org/foo","https://localhost/a","https://192.168.0.2/a","file:///x",
                "https://example.com/watch?v=-7rurBIgjgw","https://other.example.org/doc")) {
            assertFalse(ToolCatalog.validOutput("uia_snapshot", data.deepCopy().put("localCitation",s)),s);
        }
        for (String hostName : List.of("example.invalid","org","co.uk","xn--bcher-kva.de","private.example.org")) {
            assertFalse(dev.jarvis.shared.protocol.BrowserDestination.publicCitation("https://"+hostName+"/",
                    dev.jarvis.shared.protocol.BrowserDestination.hostDigest(hostName)), hostName);
        }
    }

    // Fake window discovery consults the real self-protection filter. Avoid all live process IDs,
    // including the randomly assigned JVM PID, without bypassing that filter.
    private static int syntheticPid(int group) {
        int pid = Integer.MAX_VALUE - group;
        while (ProcessHandle.of(pid).isPresent()) pid--;
        return pid;
    }

    private static final long EXPLORER_PID = syntheticPid(4100);
    private static final long TASKBAR = 0x10010L;

    /** Scriptable SDK: each tool name maps to a response (status, result JSON, error text). */
    static final class ScriptedSdk implements CuaSdkTransport.NativeBinding {
        record Reply(int status, String result, String error) {}
        final Map<String, Function<JsonNode, Reply>> replies = new java.util.concurrent.ConcurrentHashMap<>();
        final List<String> calls = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override public void ensureStarted() {}
        @Override public JsonNode metadata() { return JSON.createObjectNode(); }
        @Override public CuaSdkTransport.StartResult invokeStart(String tool, byte[] args, CuaSdkTransport.CompletionHandler done) {
            try {
                var parsed = JSON.readTree(args);
                calls.add(tool + (parsed.has("pid") ? "(pid)" : ""));
                var reply = replies.getOrDefault(tool, a -> new Reply(0, "{}", "")).apply(parsed);
                done.onDone(reply.status(), reply.result(), reply.error());
                return new CuaSdkTransport.StartResult(0, "h", done, "");
            } catch (Exception e) {
                return new CuaSdkTransport.StartResult(6, null, null, e.getMessage());
            }
        }
        @Override public void operationCancel(Object h) {}
        @Override public void operationRelease(Object h) {}
        @Override public CuaSdkTransport.StartResult shutdownStart(CuaSdkTransport.CompletionHandler done) {
            done.onDone(0, "{}", "");
            return new CuaSdkTransport.StartResult(0, "s", done, "");
        }
        @Override public void destroy() {}
    }

    static class FakeWindows implements WindowsUiaInspector.WindowSource {
        final WindowCandidate taskbar = new WindowCandidate(TASKBAR, (int) EXPLORER_PID, 77L,
                "C:\\Windows\\explorer.exe", "", true, false, true, false, false);
        long hit = TASKBAR;
        @Override public List<WindowCandidate> listTopLevelWindows() { return List.of(taskbar); }
        @Override public Optional<WindowCandidate> findWindow(long hwnd) { return hwnd == TASKBAR ? Optional.of(taskbar) : Optional.empty(); }
        @Override public long foregroundHwnd() { return TASKBAR; }
        @Override public long windowAtPoint(int x, int y) { return hit; }
        WindowsUiaInspector.ShellRole role = WindowsUiaInspector.ShellRole.TASKBAR;
        @Override public WindowsUiaInspector.ShellRole desktopShellRole(WindowCandidate c) { return c.hwnd() == TASKBAR ? role : WindowsUiaInspector.ShellRole.NONE; }
    }

    private static String rows(long... hwnds) {
        var sc = JSON.createObjectNode();
        var arr = sc.putArray("windows");
        for (long h : hwnds) arr.addObject().put("window_id", h).put("pid", EXPLORER_PID).put("class_name", "Shell_TrayWnd").put("title", "");
        var res = JSON.createObjectNode();
        res.set("structuredContent", sc);
        return res.toString();
    }

    private static String frame(int w, int h) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        var res = JSON.createObjectNode();
        res.putObject("structuredContent").put("screenshot_width", w).put("screenshot_height", h)
                .putObject("bounds").put("x", 0).put("y", 1040).put("width", 1920).put("height", 40);
        res.putArray("content").addObject().put("type", "image").put("data", Base64.getEncoder().encodeToString(out.toByteArray()));
        return res.toString();
    }

    private static CuaDesktopBackend backend(ScriptedSdk sdk, FakeWindows windows) {
        var backend = new CuaDesktopBackend(new CuaSdkTransport(sdk, List::of), null, () -> true, () -> "t");
        backend.useWindowSourceForTest(windows, hwnd -> "Shell_TrayWnd");
        backend.useWindowSettleForTest(0);
        return backend;
    }

    private static ToolProtocol.Execute scoped(UUID taskId, String anchor, String code, String app) {
        var task = new ToolProtocol.ExecutionTask(taskId, "2026-12-27T00:00:00Z", anchor);
        return new ToolProtocol.Execute(UUID.randomUUID(), code, Map.of("app",app), "2026-12-27T00:01:00Z", task);
    }

    private static WindowCandidate reader(long hwnd, int pid, long start, String title) {
        return new WindowCandidate(hwnd, pid, start, "C:\\Apps\\Reader.exe", title, true, false, false, false, false);
    }

    private static final String FIRST = "win_0000000000000001";
    private static final String SID = "uia_0000000000000001";

    private static ExistingWindowScope pin(CuaDesktopBackend backend, UUID task) {
        return pin(backend, task, "reader");
    }

    private static ExistingWindowScope pin(CuaDesktopBackend backend, UUID task, String selector) {
        var scope = new ExistingWindowScope(task);
        backend.restrictNativeProcesses(new ExistingWindowScope.Filter(w -> true, scope));
        var request = scoped(task, ToolProtocol.ACQUIRE_WINDOW, "uia_snapshot", selector);
        backend.prepareForApprovedRequest(request.task());
        assertTrue(scope.accepts(request));
        assertFalse(scope.accepts(scoped(task, ToolProtocol.ACQUIRE_WINDOW, "window_vision_read", "reader")));
        backend.rememberObservationForTest(new CuaDesktopBackend.WindowRecord(241, 75, 91, "reader", "Initial",
                new Bounds(0,0,100,80),1,100,80,100,80,FIRST,SID,"UIA_REF","",Instant.now(),List.of("u1")));
        scope.observe(JSON.createObjectNode().put("status","OK").put("bindingId",FIRST).put("snapshotId",SID),
                backend, request.arguments().get("app"));
        backend.prepareForApprovedRequest(scoped(task,FIRST,"uia_snapshot","reader").task());
        return scope;
    }

    @Test void correctionKeepsWindowIdentityButRequiresFreshObservationAndRejectsLostPins() throws Exception {
        var windows = new ManyWindows();
        windows.extra.add(reader(241,75,91,"Initial"));
        var current = UUID.randomUUID();
        var next = UUID.randomUUID();
        try (var backend = backend(new ScriptedSdk(), windows)) {
            var old = pin(backend, current);
            var observe = scoped(next, FIRST, "uia_snapshot", "reader");
            var input = scoped(next, FIRST, "window_input_action", "reader");
            var retained = ExistingWindowScope.start(observe.task(), old);
            assertTrue(retained.accepts(observe));
            assertTrue(retained.matches(reader(241,75,91,"New title")));
            assertFalse(retained.matches(reader(242,75,91,"Initial")));
            assertFalse(retained.matches(reader(241,76,91,"Initial")));
            assertFalse(retained.matches(reader(241,75,92,"Initial")));
            assertFalse(retained.accepts(input));
            assertFalse(retained.accepts(scoped(current, FIRST, "uia_snapshot", "reader")));
            assertThrows(ToolFailure.class, () -> retained.observe(JSON.createObjectNode().put("status","OK")
                    .put("bindingId","win_0000000000000002").put("snapshotId",SID), backend));
            assertFalse(retained.accepts(input));
            backend.resetObservationState();
            backend.restrictNativeProcesses(retained::matches);
            backend.prepareForApprovedRequest(observe.task());
            backend.rememberObservationForTest(new CuaDesktopBackend.WindowRecord(241,75,91,"reader","New title",
                    new Bounds(0,0,100,80),1,100,80,100,80,"win_0000000000000002","uia_0000000000000002",
                    "UIA_REF","",Instant.now(),List.of("u1")));
            retained.observe(JSON.createObjectNode().put("status","OK")
                    .put("bindingId","win_0000000000000002").put("snapshotId","uia_0000000000000002"), backend);
            assertTrue(retained.accepts(input));
            assertFalse(retained.accepts(scoped(next,"win_0000000000000002","window_input_action","reader")));
            assertFalse(retained.accepts(scoped(next,FIRST,"open_application","reader")));
            var missing = ExistingWindowScope.start(observe.task(), null);
            assertFalse(missing.accepts(observe));
            assertFalse(missing.matches(reader(241,75,91,"New title")));
            assertFalse(missing.accepts(scoped(next,ToolProtocol.ACQUIRE_WINDOW,"uia_snapshot","reader")));
            var wrong = ExistingWindowScope.start(scoped(next,"win_0000000000000003","uia_snapshot","reader").task(),old);
            assertFalse(wrong.accepts(observe));
            assertFalse(wrong.matches(reader(241,75,91,"Initial")));
        }
    }

    @Test void existingWindowKeepsOriginalAcrossTitleChangesAndRejectsAnotherWindowInSameProcess() throws Exception {
        var sdk = new ScriptedSdk();
        var windows = new ManyWindows();
        windows.extra.add(reader(241,75,91,"Initial"));
        var task = UUID.randomUUID();
        try (var backend = backend(sdk,windows)) {
            var scope = pin(backend, task);
            windows.extra.set(0,reader(241,75,91,"Page changed"));
            windows.extra.add(reader(242,75,91,"Page changed"));
            var found = backend.findMatchingWindows("reader");
            assertEquals(List.of(241L), found.stream().map(w->w.path("window_id").asLong()).toList());
            assertTrue(scope.matches(reader(241,75,91,"Title changed")));
            assertFalse(scope.matches(reader(241,75,92,"Initial")));
            assertFalse(scope.matches(reader(241,76,91,"Initial")));
            for (String tool : List.of("window_input_action","uia_snapshot","window_vision_read"))
                assertTrue(scope.accepts(scoped(task,FIRST,tool,"reader")));
            for (String tool : List.of("open_application","browser_open_in","list_open_windows","surface_pointer"))
                assertFalse(scope.accepts(scoped(task,FIRST,tool,"reader")));
            for (String app : List.of("DESKTOP","desktop_shell"," DESKTOP_SHELL "))
                assertFalse(scope.accepts(scoped(task,FIRST,"uia_snapshot",app)));
            assertFalse(scope.accepts(scoped(task,ToolProtocol.ACQUIRE_WINDOW,"uia_snapshot","reader")));
            assertFalse(scope.accepts(scoped(task,null,"uia_snapshot","reader")));
            assertFalse(scope.accepts(scoped(UUID.randomUUID(),FIRST,"uia_snapshot","reader")));
            assertFalse(new ExistingWindowScope(task).accepts(scoped(task,FIRST,"uia_snapshot","reader")));
            windows.extra.removeFirst();
            windows.fg=242;
            assertTrue(backend.findMatchingWindows("reader").isEmpty());
            var noTarget = backend.uiaSnapshot("reader",0,16,()->true);
            assertFalse(noTarget.has("foreground"));
            assertEquals("NOT_FOUND",noTarget.path("status").asText());
            assertEquals("NOT_FOUND",backend.windowVisionRead("reader","ref",0,false,()->true).path("status").asText());
            var inputs = Map.of("binding_id",FIRST,"snapshot_id",SID,"ref","u1","action","scroll",
                    "effect_class","LOCAL_UI","permit_id","inp_"+"1".repeat(32));
            assertEquals("STALE_TARGET",backend.windowInputAction(inputs,()->true,()->true).path("status").asText());
            assertTrue(sdk.calls.isEmpty(), "no SDK fallback, capture or input after loss");
        }
    }

    @Test void losingTheWindowAfterOneWheelDispatchStopsTheRestWithoutReplaying() throws Exception {
        var sdk = new ScriptedSdk();
        var windows = new ManyWindows();
        windows.extra.add(reader(241,75,91,"Initial"));
        try (var backend = backend(sdk,windows)) {
            pin(backend,UUID.randomUUID());
            sdk.replies.put("scroll",args -> {
                windows.extra.set(0,reader(242,75,91,"Initial"));
                return new ScriptedSdk.Reply(0,"{}","");
            });
            // Coordinates must come from a separate fresh image binding. No actual desktop UIA in this test.
            String bid = "win_0000000000000002", sid = "uia_0000000000000002";
            backend.rememberObservationForTest(new CuaDesktopBackend.WindowRecord(241,75,91,"reader","Initial",
                    new Bounds(0,0,100,80),1,100,80,100,80,bid,sid,"IMAGE_PIXELS","",Instant.now(),List.of("u1")));
            backend.useUiaActionForTest((target,ref,pattern,value,direction,allowed,proof)->false);
            var input = Map.of("binding_id",bid,"snapshot_id",sid,"ref","u1","action","scroll",
                    "effect_class","LOCAL_UI","permit_id","inp_"+"3".repeat(32),"x","10","y","10","text","down","steps","15");
            var result = backend.windowInputAction(input,()->true,()->true);
            assertEquals("UNKNOWN",result.path("status").asText(),result::toString);
            assertEquals(List.of("scroll(pid)"),sdk.calls);
            assertTrue(ToolCatalog.validOutput("window_input_action",result),result::toString);
        }
    }

    @Test void changedWindowDuringCaptureCannotBeUploaded() throws Exception {
        var sdk = new ScriptedSdk();
        var windows = new ManyWindows();
        windows.extra.add(reader(241,75,91,"Initial"));
        var image = frame(64,64);
        try (var backend = backend(sdk, windows)) {
            pin(backend,UUID.randomUUID());
            sdk.replies.put("get_window_state", args -> {
                windows.extra.set(0,reader(241,75,99,"Initial"));
                return new ScriptedSdk.Reply(0,image,"");
            });
            backend.configureUploaderForTest((ref,jpeg,permitted)->fail("never upload after process reuse"));
            var failure = assertThrows(ToolFailure.class,()->backend.windowVisionRead("reader","ref",0,false,()->true));
            assertEquals(ToolProtocol.Error.ACCESS_DENIED,failure.code);
            assertEquals(List.of("get_window_state(pid)"),sdk.calls);
        }
    }

    private static CuaDesktopBackend.WindowRecord taskbarRecord() {
        return new CuaDesktopBackend.WindowRecord(TASKBAR, EXPLORER_PID, 77L, "explorer.exe", "",
                new Bounds(0, 1040, 1920, 40), 1.0, 1920, 40, 1920, 40, "win_0000000000000001", "uia_0000000000000001",
                "UIA_REF", "", Instant.now(), List.of("u1"));
    }

    private static ObjectNode staleReceipt(CuaDesktopBackend.ClickFrame frame) {
        var out = JSON.createObjectNode().put("status", "STALE_TARGET").put("bindingId", "win_0000000000000001")
                .put("snapshotId", "uia_0000000000000001").put("ref", "u1").put("action", "click").put("effectClass", "LOCAL_UI")
                .put("effectOccurred", "false").put("verification", "NONE").put("reason", frame.reason());
        out.set("errorDetail", frame.detail());
        return out;
    }

    @Test
    void sdkRefusalOfTheWindowListKeepsTheRawCodeAndPayload() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0,
                "{\"isError\":true,\"structuredContent\":{\"error\":{\"code\":\"invalid_arguments\",\"message\":\"unknown field pid\"}}}", ""));
        var frame = backend(sdk, new FakeWindows()).prepareCuaClickFrame(taskbarRecord(), new int[]{30, 1060}, () -> true);
        assertNull(frame.point());
        assertEquals("SDK_LIST_WINDOWS_REFUSED", frame.reason());
        String messages = frame.detail().path("messages").toString();
        assertTrue(messages.contains("invalid_arguments") && messages.contains("unknown field pid"), messages);
        assertTrue(messages.contains("class=Shell_TrayWnd"), messages);
        assertTrue(ToolCatalog.validOutput("window_input_action", staleReceipt(frame)), staleReceipt(frame).toString());
        assertEquals(List.of("list_windows(pid)"), sdk.calls, "no screenshot and no input after a refusal");
    }

    @Test
    void taskbarMissingFromBothListingsIsReportedAsNotEnumeratedWithoutInput() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(0x20020L), ""));
        var frame = backend(sdk, new FakeWindows()).prepareCuaClickFrame(taskbarRecord(), new int[]{30, 1060}, () -> true);
        assertEquals("SDK_WINDOW_NOT_ENUMERATED", frame.reason());
        String messages = frame.detail().path("messages").toString();
        assertTrue(messages.contains("unfilteredContainsHwnd=false") && messages.contains("pidFilteredRows=1"), messages);
        assertEquals(List.of("list_windows(pid)", "list_windows"), sdk.calls);
        assertTrue(ToolCatalog.validOutput("window_input_action", staleReceipt(frame)));
    }

    @Test
    void ignoredPidFilterFallsBackToTheUnfilteredListingAndMapsIntoTheSdkFrame() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, a.has("pid") ? rows() : rows(TASKBAR), ""));
        String png = frame(960, 20);
        sdk.replies.put("get_window_state", a -> new ScriptedSdk.Reply(0, png, ""));
        var frame = backend(sdk, new FakeWindows()).prepareCuaClickFrame(taskbarRecord(), new int[]{30, 1060}, () -> true);
        assertNull(frame.reason());
        assertArrayEquals(new int[]{15, 10}, frame.point(), "1920x40 desktop bounds map into the 960x20 SDK frame");
        assertEquals(List.of("list_windows(pid)", "list_windows", "get_window_state(pid)"), sdk.calls);
    }

    @Test
    void screenshotRefusalAndMovedTargetKeepDistinctReasons() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(TASKBAR), ""));
        sdk.replies.put("get_window_state", a -> new ScriptedSdk.Reply(0,
                "{\"isError\":true,\"content\":[{\"type\":\"text\",\"text\":\"screenshot_context_missing: window_never_read\"}]}", ""));
        var refused = backend(sdk, new FakeWindows()).prepareCuaClickFrame(taskbarRecord(), new int[]{30, 1060}, () -> true);
        assertEquals("SDK_FRAME_REFUSED", refused.reason());
        assertTrue(refused.detail().path("messages").toString().contains("window_never_read"));

        String png = frame(1920, 40);
        sdk.replies.put("get_window_state", a -> new ScriptedSdk.Reply(0, png, ""));
        var windows = new FakeWindows();
        windows.hit = 0x30030L;
        var moved = backend(sdk, windows).prepareCuaClickFrame(taskbarRecord(), new int[]{30, 1060}, () -> true);
        assertEquals("TARGET_OR_HIT_CHANGED", moved.reason());
        assertTrue(ToolCatalog.validOutput("window_input_action", staleReceipt(moved)));
    }

    @Test
    void errorDetailIsStillRefusedOnReceiptsThatClaimNoEvidenceSlot() {
        var detail = JSON.createObjectNode().put("abiStatus", 0);
        detail.putArray("messages").add("x");
        var frame = CuaDesktopBackend.ClickFrame.failed("SDK_FRAME_REFUSED", detail);
        var receipt = staleReceipt(frame).put("status", "FOCUS_CHANGED");
        assertFalse(ToolCatalog.validOutput("window_input_action", receipt));
        var effect = staleReceipt(frame).put("effectOccurred", "true");
        assertFalse(ToolCatalog.validOutput("window_input_action", effect), "STALE_TARGET never claims an effect");
    }

    @Test
    void windowListKeepsTheNativeRowContract() throws Exception {
        var sdk = new ScriptedSdk();
        var sc = JSON.createObjectNode();
        var arr = sc.putArray("windows");
        for (int i = 1; i <= 20; i++) {
            arr.addObject().put("window_id", 1000 + i).put("pid", 7).put("app_name", "msedge.exe")
                    .put("title", "Trang " + i + " rất dài ".repeat(10) + " - Microsoft Edge");
        }
        arr.addObject().put("window_id", 2000).put("pid", 7).put("app_name", "notes.exe").put("title", "token: abc123");
        arr.addObject().put("window_id", 2001).put("pid", 7).put("app_name", "shell.exe").put("title", "");
        var res = JSON.createObjectNode();
        res.set("structuredContent", sc);
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, res.toString(), ""));
        var backend = new CuaDesktopBackend(new CuaSdkTransport(sdk, List::of), null, () -> true, () -> "t");
        var out = backend.listOpenWindows(() -> true, null);
        assertTrue(ToolCatalog.validOutput("list_open_windows", out), out.toString());
        assertEquals(WindowTools.MAX_WINDOWS, out.path("windows").size());
        assertEquals("msedge", out.path("windows").get(0).path("app").asText());
        for (var row : out.path("windows")) assertTrue(row.path("title").asText().length() <= 60);
    }

    @Test
    void sharedPackerTurnsARawEdgePageIntoAValidSnapshot() {
        var raw = new ArrayList<RawRef>();
        raw.add(new RawRef("1", "edit", "Address and search bar", List.of("value"), true));
        raw.add(new RawRef("2", "text", "Wikipedia", List.of()));                     // kind not on the wire
        raw.add(new RawRef("3", "link", "Read", List.of()));                          // no actionable pattern
        raw.add(new RawRef("4", "link", "password: hunter2 example", List.of("invoke")));
        raw.add(new RawRef("5", "button", "Tải xuống bản PDF", List.of("invoke", "legacy")));
        raw.add(new RawRef("", "button", "no runtime id", List.of("invoke")));
        for (int i = 0; i < 400; i++) raw.add(new RawRef("r" + i, "link", "Liên kết bài viết số " + i + " ".repeat(40), List.of("invoke")));
        var packed = WindowsUiaInspector.pack("win_00000000000000aa", "uia_00000000000000bb", "msedge",
                WindowsUiaInspector.safeTitle("Hà Nội – Wikipedia tiếng Việt và một tiêu đề rất dài hơn tám mươi ký tự - Microsoft Edge"),
                ShellRole.NONE, new SnapshotResult(SnapshotState.OK, raw, false), 0, r -> true);
        var out = packed.out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot", out), out.toString().substring(0, 400));
        assertEquals("u1", out.path("refs").get(0).path("r").asText());
        assertTrue(out.path("refs").get(0).path("f").asBoolean());
        assertEquals("1", packed.refTargets().get("u1").runtimeId());
        assertFalse(out.toString().contains("hunter2"));
    }

    @Test
    void desktopShellSnapshotNamesTheProcessAndItsRole() {
        var packed = WindowsUiaInspector.pack("win_00000000000000aa", "uia_00000000000000bb",
                WindowsUiaInspector.safeApp("C:\\Windows\\SystemApps\\MicrosoftWindows.Client.CBS_cw5n1h2txyewy\\SearchHost.exe"),
                "Search", ShellRole.START_OR_SEARCH,
                new SnapshotResult(SnapshotState.OK, List.of(new RawRef("9", "edit", "Search box", List.of("value"), true)), false),
                0, r -> true);
        assertEquals("SearchHost", packed.out().path("app").asText());
        assertEquals("START_OR_SEARCH", packed.out().path("surfaceRole").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", packed.out()));
    }

    @Test
    void receiptGuardKeepsTheSocketAndNeverTurnsSentInputIntoAReplayableFailure() {
        var listRequest = new ToolProtocol.Execute(UUID.randomUUID(), "list_open_windows", Map.of(), Instant.now().plusSeconds(30).toString());
        var badList = JSON.createObjectNode().put("count", 1);
        badList.putArray("windows").addObject().put("app", "a").put("title", "x".repeat(80));
        var guarded = ReceiptGuard.check(listRequest, new ToolProtocol.Result(listRequest.requestId(), new ToolProtocol.Output(badList), null));
        assertEquals(ToolProtocol.Error.NATIVE_ERROR, guarded.errorCode());

        var args = Map.of("binding_id", "win_0000000000000001", "snapshot_id", "uia_0000000000000001", "ref", "u3",
                "action", "type", "effect_class", "LOCAL_UI", "text", "x");
        var input = new ToolProtocol.Execute(UUID.randomUUID(), "window_input_action", args, Instant.now().plusSeconds(30).toString());
        var badInput = JSON.createObjectNode().put("status", "SENT_UNVERIFIED").put("reason", "lower case reason");
        var unknown = ReceiptGuard.check(input, new ToolProtocol.Result(input.requestId(), new ToolProtocol.Output(badInput), null));
        assertNull(unknown.errorCode());
        assertEquals("UNKNOWN", unknown.output().data().path("status").asText());
        assertEquals("unknown", unknown.output().data().path("effectOccurred").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", unknown.output().data()));

        var good = JSON.createObjectNode().put("count", 0);
        good.putArray("windows");
        var ok = new ToolProtocol.Result(listRequest.requestId(), new ToolProtocol.Output(good), null);
        assertSame(ok, ReceiptGuard.check(listRequest, ok));
        assertFalse(ReceiptGuard.shape(badList).contains("xxxx"), "logs carry lengths, not text");
    }

    @Test
    void scrollOnAUiaObservationUsesTheVerifiedRefDirectionAndSteps() throws Exception {
        var sdk = new ScriptedSdk();
        var scrolls = new java.util.concurrent.CopyOnWriteArrayList<JsonNode>();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(TASKBAR), ""));
        String png;
        try { png = frame(1920, 40); } catch (Exception e) { throw new AssertionError(e); }
        sdk.replies.put("get_window_state", a -> new ScriptedSdk.Reply(0, png, ""));
        sdk.replies.put("scroll", a -> { scrolls.add(a); return new ScriptedSdk.Reply(0, "{}", ""); });
        var backend = backend(sdk, new FakeWindows());
        backend.useRefPointResolverForTest((rec, ref, permit) -> CuaDesktopBackend.RefPoint.at(960,1060));
        var rec = taskbarRecord();
        java.util.function.Function<Map<String, String>, JsonNode> act = extra -> {
            backend.rememberObservationForTest(rec);
            var args = new java.util.HashMap<>(Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(), "ref", "u1",
                    "action", "scroll", "effect_class", "LOCAL_UI",
                    "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", "")));
            args.putAll(extra);
            try { return backend.windowInputAction(args, () -> true, () -> true); } catch (Exception e) { throw new AssertionError(e); }
        };

        var markers = new java.util.concurrent.CopyOnWriteArrayList<NativePointerOverlay.Event>();
        backend.pointerObserver(markers::add);
        var wrong = act.apply(Map.of("text", "sideways"));
        assertEquals("INVALID_SCROLL_DIRECTION", wrong.path("reason").asText());
        assertTrue(scrolls.isEmpty(), "an unknown direction sends nothing");
        assertTrue(markers.isEmpty());

        var sent = act.apply(Map.of("text", "up", "steps", "5"));
        assertEquals("SENT_UNVERIFIED", sent.path("status").asText(), sent.toString());
        assertTrue(ToolCatalog.validOutput("window_input_action", sent));
        assertEquals(1, scrolls.size());
        assertEquals("up", scrolls.get(0).path("direction").asText());
        assertEquals(5, scrolls.get(0).path("amount").asInt());
        assertEquals(960, scrolls.get(0).path("x").asInt());
        assertEquals(20, scrolls.get(0).path("y").asInt());
        assertFalse(markers.isEmpty());
        assertTrue(markers.stream().allMatch(e -> e.equals(new NativePointerOverlay.Event(960,1060,false))));

        // 1135 Edge run dedab26d: the SDK turns at most 5 notches per call, so 12 need three calls.
        scrolls.clear();
        act.apply(Map.of("text", "down", "steps", "12"));
        assertEquals(List.of(5, 5, 2), scrolls.stream().map(c -> c.path("amount").asInt()).toList());
        assertTrue(scrolls.stream().allMatch(c -> "down".equals(c.path("direction").asText())));

        // On a screenshot the scrollable control is found under the point, here (100, 20) of the Taskbar image.
        var asked = new java.util.concurrent.CopyOnWriteArrayList<String>();
        backend.useUiaActionForTest((target, id, pattern, value, direction, permit, proof) -> asked.add(id + "|" + value + "|" + direction));
        scrolls.clear();
        markers.clear();
        act.apply(Map.of("text", "down", "steps", "30", "x", "100", "y", "20"));
        assertEquals(List.of(new NativePointerOverlay.Event(100,1060,false)),markers);
        assertEquals(List.of("@100,1060|30|down"), asked);
        assertTrue(scrolls.isEmpty());
    }

    private static JsonNode clickTaskbar(CuaDesktopBackend backend) throws Exception {
        var rec = taskbarRecord();
        backend.rememberObservationForTest(rec);
        return backend.windowInputAction(new java.util.HashMap<>(Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(),
                "ref", "u1", "action", "click", "effect_class", "LOCAL_UI", "text", "",
                "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", ""))), () -> true, () -> true);
    }

    @Test
    void textIsPacedSoItArrivesWholeAndAStopCanInterruptIt() throws Exception {
        var sdk = new ScriptedSdk();
        var typed = new java.util.concurrent.CopyOnWriteArrayList<JsonNode>();
        sdk.replies.put("type_text", a -> { typed.add(a); return new ScriptedSdk.Reply(0, "{}", ""); });
        var backend = new CuaDesktopBackend(new CuaSdkTransport(sdk, List::of), null, () -> true, () -> "t");
        for (int length : new int[]{1, 22, 700, 701}) {
            var rec = taskbarRecord();
            backend.rememberObservationForTest(rec);
            var sent = backend.windowInputAction(new java.util.HashMap<>(Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(),
                    "ref", "u1", "action", "type", "effect_class", "LOCAL_UI", "text", "x".repeat(length),
                    "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", ""))), () -> true, () -> true);
            assertEquals("SENT_UNVERIFIED", sent.path("status").asText(), sent.toString());
        }
        // The first character of a paced text goes alone: the SDK fills an empty document in one write otherwise.
        assertEquals(List.of(1, 1, 21, 1, 699, 701), typed.stream().map(a -> a.path("text").asText().length()).toList());
        assertEquals(List.of(false, true, true, true, true, false), typed.stream().map(a -> a.path("delay_ms").asInt() > 0).toList());
    }

    @Test
    void aClickThatBroughtAnotherWindowForwardIsSentAndOtherClickErrorsStayUnknown() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(TASKBAR), ""));
        String png = frame(1920, 40);
        sdk.replies.put("get_window_state", a -> new ScriptedSdk.Reply(0, png, ""));
        var error = new java.util.concurrent.atomic.AtomicReference<>("");
        sdk.replies.put("click", a -> new ScriptedSdk.Reply(0,
                JSON.createObjectNode().put("isError", true).set("content", JSON.createArrayNode()
                        .add(JSON.createObjectNode().put("type", "text").put("text", error.get()))).toString(), ""));
        var backend = backend(sdk, new FakeWindows());
        backend.useRefPointResolverForTest((rec, ref, permit) -> CuaDesktopBackend.RefPoint.at(960,1060));

        // 1135 ef82d8d: a Search result that opened Edge/Notepad ended the run as a fault although the click went out.
        error.set("foreground_unavailable: exact target HWND 0x101d8 or a verified same-process post-action window "
                + "was not foreground after the click (actual foreground HWND 0x1015a)");
        var moved = clickTaskbar(backend);
        assertEquals("SENT_UNVERIFIED", moved.path("status").asText(), moved.toString());
        assertEquals("UNVERIFIED", moved.path("verification").asText());
        assertEquals("CLICK_CHANGED_FOREGROUND", moved.path("reason").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", moved), moved.toString());
        assertEquals(1, sdk.calls.stream().filter(c -> c.startsWith("click")).count(), "never replayed");

        // 1135 c6a4bc7: the Owner's mouse kept the cursor from its place; the SDK states that no click went out.
        error.set("foreground_unavailable: could not verify cursor placement at (420, 132); no mouse buttons or modifiers were sent");
        var unsent = clickTaskbar(backend);
        assertEquals("STALE_TARGET", unsent.path("status").asText(), unsent.toString());
        assertEquals("false", unsent.path("effectOccurred").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", unsent), unsent.toString());

        for (String other : List.of("foreground_unavailable: target was not foreground before the click", "click failed")) {
            error.set(other);
            var failed = clickTaskbar(backend);
            assertEquals("UNKNOWN", failed.path("status").asText(), failed.toString());
            assertEquals("CUA_ACTION_FAILED", failed.path("reason").asText());
        }
    }

    @Test
    void taskbarTheSdkNeverListsGetsOneProtectedNativeClickAndAnHonestReceipt() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(0x20020L), ""));
        var windows = new FakeWindows();
        var backend = backend(sdk, windows);
        backend.useRefPointResolverForTest((rec, ref, permit) -> CuaDesktopBackend.RefPoint.at(30,1060));
        var clicks = new java.util.concurrent.CopyOnWriteArrayList<int[]>();
        backend.useShellClickerForTest((x, y) -> clicks.add(new int[]{x, y}));

        var sent = clickTaskbar(backend);
        assertEquals("SENT_UNVERIFIED", sent.path("status").asText(), sent.toString());
        assertEquals("NATIVE_SHELL_CLICK_NEEDS_OBSERVATION", sent.path("reason").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", sent));
        assertEquals(1, clicks.size());
        assertArrayEquals(new int[]{30, 1060}, clicks.get(0));
        assertFalse(sdk.calls.stream().anyMatch(c -> c.startsWith("click")), "the SDK never got the click");

        windows.hit = 0x30030L;  // something else now covers the point
        var covered = clickTaskbar(backend);
        assertEquals("SDK_WINDOW_NOT_ENUMERATED", covered.path("reason").asText());
        windows.hit = TASKBAR;
        windows.role = WindowsUiaInspector.ShellRole.NONE;  // not the shell Taskbar: no fallback
        var other = clickTaskbar(backend);
        assertEquals("STALE_TARGET", other.path("status").asText());
        assertEquals(1, clicks.size(), "no second click on refusal");
    }

    @Test
    void typingFocusGapNamesTheMissingEvidenceBeforeAnyUiaRead() throws Exception {
        var windows = new FakeWindows();
        var backend = backend(new ScriptedSdk(), windows);
        var rec = taskbarRecord();
        assertEquals("REF_NOT_FOCUSED_WHEN_OBSERVED", backend.focusGap(rec, null, () -> true));
        var other = new CuaDesktopBackend.WindowRecord(0x40040L, EXPLORER_PID, 77L, "msedge.exe", "", rec.windowBounds(), 1.0,
                1, 1, 1, 1, rec.bindingId(), rec.snapshotId(), "UIA_REF", "", Instant.now(), List.of("u1"));
        assertEquals("FOREGROUND_NOT_BOUND_WINDOW", backend.focusGap(other, "1,2,3", () -> true));
    }

    /** 1135: windows that the SDK does not list (shell surfaces) or that a click just opened. */
    static class ManyWindows extends FakeWindows {
        final List<WindowCandidate> extra = new java.util.ArrayList<>();
        @Override public List<WindowCandidate> listTopLevelWindows() {
            var all = new java.util.ArrayList<WindowCandidate>(List.of(taskbar));
            all.addAll(extra);
            return all;
        }
        @Override public Optional<WindowCandidate> findWindow(long hwnd) {
            return listTopLevelWindows().stream().filter(w -> w.hwnd() == hwnd).findFirst();
        }
        long fg = TASKBAR;
        @Override public long foregroundHwnd() { return fg; }
    }

    @Test
    void aWindowTheSdkDoesNotListIsFoundByTheNativeListWithoutAnSdkCall() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var windows = new ManyWindows();
        windows.extra.add(new WindowCandidate(0x30030L, syntheticPid(4242), 88L, "C:\\Windows\\SystemApps\\SearchHost.exe", "Search", true, false, false, false, false));
        var backend = backend(sdk, windows);
        var found = backend.findMatchingWindows("SearchHost");
        assertEquals(1, found.size());
        assertEquals(0x30030L, found.getFirst().path("window_id").asLong());
        assertEquals(syntheticPid(4242), found.getFirst().path("pid").asInt());
        assertTrue(sdk.calls.isEmpty(), "no SDK listing needed when the native list resolves the name");
    }

    @Test
    void severalMatchingWindowsAreReportedWithCandidatesAndNothingIsChosen() throws Exception {
        var sdk = new ScriptedSdk();
        var windows = new ManyWindows();
        windows.extra.add(new WindowCandidate(0x40040L, syntheticPid(5150), 91L, "C:\\Program Files\\Edge\\msedge.exe", "Wikipedia", true, false, false, false, false));
        windows.extra.add(new WindowCandidate(0x40050L, syntheticPid(5150), 91L, "C:\\Program Files\\Edge\\msedge.exe", "New tab", true, false, false, false, false));
        var backend = backend(sdk, windows);
        var out = backend.uiaSnapshot("msedge", 0, 64, () -> true);
        assertEquals("AMBIGUOUS", out.path("status").asText());
        assertEquals("MULTIPLE_WINDOWS_MATCH", out.path("reason").asText());
        assertEquals(2, out.path("candidates").size());
        assertEquals("", out.path("bindingId").asText(), "no binding is issued for an ambiguous name");
        assertTrue(ToolCatalog.validOutput("uia_snapshot", out), out.toString());
    }

    @Test void theAgentProcessCanNeverBeSelectedAsAnOrdinarySameTitleWindow() throws Exception {
        var windows = new ManyWindows();
        int self = Math.toIntExact(ProcessHandle.current().pid());
        windows.extra.add(reader(241, self, 91, "Shared title"));
        try (var backend = backend(new ScriptedSdk(),windows)) {
            assertTrue(backend.findMatchingWindows("Shared title").isEmpty());
            windows.extra.add(reader(242, syntheticPid(7628), 91, "Shared title"));
            var selected = backend.findMatchingWindows("Shared title");
            assertEquals(1,selected.size());
            assertEquals(242,selected.getFirst().path("window_id").asLong());
        }
    }

    /** 1135 Stop run bf33422a: two "Untitled - Notepad" windows left the model no name that picks one. */
    @Test
    void aCandidateLabelPicksOneOfTwoWindowsWithTheSameTitleAndNeverAnother() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var windows = new ManyWindows();
        for (long hwnd : new long[]{526854L, 328864L})
            windows.extra.add(new WindowCandidate(hwnd, syntheticPid(7628), 91L, "C:\\Apps\\Notepad.exe", "Untitled - Notepad", true, false, false, false, false));
        var backend = backend(sdk, windows);
        backend.useWindowSettleForTest(1);
        var out = backend.uiaSnapshot("Untitled - Notepad", 0, 64, () -> true);
        assertEquals("AMBIGUOUS", out.path("status").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", out), out.toString());
        String label = out.path("candidates").get(1).path("app").asText();
        assertTrue(label.endsWith(" #328864"), label);
        assertTrue(ToolCatalog.valid("uia_snapshot", Map.of("app", label)), label);
        var picked = backend.resolveWindows(label, () -> true);
        assertEquals(1, picked.size());
        assertEquals(328864L, picked.getFirst().path("window_id").asLong());
        assertTrue(backend.resolveWindows("Notepad #999999", () -> true).isEmpty(), "a closed window is not replaced");
        assertTrue(backend.resolveWindows("msedge #328864", () -> true).isEmpty(), "the number cannot reach another app");
    }

    @Test
    void anUnknownNameStillFallsBackToTheSdkListing() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var backend = backend(sdk, new ManyWindows());
        assertTrue(backend.findMatchingWindows("no-such-app").isEmpty());
        assertEquals(List.of("list_windows"), sdk.calls);
    }

    @Test
    void snapshotCarriesWhereKeyboardFocusWasAndTheContractAcceptsOnlyKnownValues() {
        var out = WindowsUiaInspector.pack("win_00000000000000f1", "uia_00000000000000f1", "notepad", "Untitled",
                ShellRole.NONE, new SnapshotResult(SnapshotState.OK, List.of(new RawRef("1,2", "document", "Text editor", List.of("value"))), false),
                0, r -> true).out();
        CuaDesktopBackend.withFocusEvidence(out, "OTHER_PROCESS");
        assertEquals("OTHER_PROCESS", out.path("focus").asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", out), out.toString());
        out.put("focus", "SOMEWHERE");
        assertFalse(ToolCatalog.validOutput("uia_snapshot", out));
        var other = out.deepCopy();
        other.remove("focus");
        CuaDesktopBackend.withFocusEvidence(other, "not-a-state");
        assertFalse(other.has("focus"));
        CuaDesktopBackend.withFocusEvidence(other, null);
        assertFalse(other.has("focus"));
    }

    /** Packaged apps (e.g. Calculator) sit in a frame owned by a host process; the name belongs to the hosted process. */
    @Test
    void aPackagedAppIsFoundThroughTheProcessThatOwnsItsChildWindowButTheFrameStaysTheTarget() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var frame = new WindowCandidate(0x50050L, syntheticPid(6100), 93L, "C:\\Windows\\System32\\ApplicationFrameHost.exe", "M\u00e1y t\u00ednh",
                true, false, false, false, false);
        var windows = new ManyWindows() {
            @Override public List<String> hostedExePaths(WindowCandidate w) {
                return w.hwnd() == frame.hwnd() ? List.of("C:\\Program Files\\WindowsApps\\Calc\\CalculatorApp.exe") : List.of();
            }
        };
        windows.extra.add(frame);
        var backend = backend(sdk, windows);
        var found = backend.findMatchingWindows("Calculator");
        assertEquals(1, found.size());
        assertEquals(0x50050L, found.getFirst().path("window_id").asLong());
        assertEquals(syntheticPid(6100), found.getFirst().path("pid").asInt(), "the frame's own process stays the identity");
        assertTrue(sdk.calls.isEmpty());
        var direct = WindowsUiaInspector.matchByHostedExecutable(windows, List.of(frame), "calculatorapp");
        assertEquals(List.of(frame), direct);
        assertTrue(WindowsUiaInspector.matchByHostedExecutable(windows, List.of(frame), "notepad").isEmpty());
    }

    /** 1135 Stop run e75d5531: a click on the editor did not move keyboard focus. */
    @Test
    void aClickOnABackgroundAppWindowActivatesItFirstAndRefusesWithoutInputWhenItCannot() throws Exception {
        long editorHwnd = 0x60060L;
        var editor = new WindowCandidate(editorHwnd, syntheticPid(7300), 77L, "C:\\Windows\\notepad.exe", "Untitled", true, false, false, false, false);
        var windows = new ManyWindows();
        windows.extra.add(editor);
        var sdk = new ScriptedSdk();
        var backend = backend(sdk, windows);
        backend.useRefPointResolverForTest((rec, ref, permit) -> CuaDesktopBackend.RefPoint.at(200,200));
        var rec = new CuaDesktopBackend.WindowRecord(editorHwnd, syntheticPid(7300), 77L, "notepad.exe", "Untitled",
                new Bounds(0, 0, 800, 600), 1.0, 800, 600, 800, 600, "win_00000000000000e1", "uia_00000000000000e1",
                "UIA_REF", "", Instant.now(), List.of("u1"));
        java.util.function.Supplier<java.util.HashMap<String, String>> click = () -> new java.util.HashMap<>(Map.of(
                "binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(), "ref", "u1", "action", "click",
                "effect_class", "LOCAL_UI", "text", "", "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", "")));

        var activations = new java.util.concurrent.atomic.AtomicInteger();
        backend.useActivatorForTest((live, permit) -> { activations.incrementAndGet(); return false; });
        backend.rememberObservationForTest(rec);
        var refused = backend.windowInputAction(click.get(), () -> true, () -> true);
        assertEquals("FOCUS_CHANGED", refused.path("status").asText(), refused.toString());
        assertEquals("FOREGROUND_ACTIVATION_FAILED", refused.path("reason").asText());
        assertEquals("false", refused.path("effectOccurred").asText());
        assertEquals(1, activations.get());
        assertFalse(sdk.calls.stream().anyMatch(c -> c.startsWith("click")), "no input when activation fails");

        backend.useActivatorForTest((live, permit) -> { activations.incrementAndGet(); windows.fg = live.hwnd(); return true; });
        backend.rememberObservationForTest(rec);
        var sent = backend.windowInputAction(click.get(), () -> true, () -> true);
        assertEquals(2, activations.get());
        assertNotEquals("FOREGROUND_ACTIVATION_FAILED", sent.path("reason").asText(), sent.toString());
        assertTrue(sdk.calls.contains("list_windows(pid)"), "after activation the click goes on to the SDK frame step: " + sdk.calls);

        sdk.calls.clear();
        backend.rememberObservationForTest(rec);
        backend.windowInputAction(click.get(), () -> true, () -> true);
        assertEquals(2, activations.get(), "already in front: no second activation");

        // Typing follows the same rule (1135 09c29674), and still refuses without verified editable focus.
        windows.fg = 1L;
        sdk.calls.clear();
        backend.rememberObservationForTest(rec);
        var typed = click.get();
        typed.put("action", "type");
        typed.put("text", "abc");
        var out = backend.windowInputAction(typed, () -> true, () -> true);
        assertEquals(3, activations.get());
        assertEquals("EDITABLE_FOCUS_NOT_VERIFIED", out.path("reason").asText(), out.toString());
        assertFalse(sdk.calls.stream().anyMatch(c -> c.startsWith("type")), "nothing typed without focus evidence");
    }

    /** 1135 Calculator run f6342870: the result display was never in the snapshot. */
    @Test
    void visibleTextIsBoundedRedactedEvidenceOnAnOkSnapshotOnly() {
        var out = WindowsTools.JSON.objectNode();
        out.put("status", "OK").put("bindingId", "win_00000000000000e1").put("snapshotId", "uia_00000000000000e1")
                .put("app", "Calculator").put("title", "Calculator").put("truncated", false);
        out.putArray("refs"); out.putArray("candidates");
        var many = new java.util.ArrayList<>(List.of("Display is 56", " ", "Giá vé người lớn ".repeat(30), "see https://example.org/private?x=1"));
        for (int i = 0; i < 40; i++) many.add("row " + i);
        CuaDesktopBackend.withTexts(out, many);
        assertEquals("Display is 56", out.path("texts").get(0).asText());
        assertEquals(ToolCatalog.MAX_UIA_TEXTS, out.path("texts").size());
        assertEquals("Giá vé người lớn ".repeat(30).substring(0, 240).strip(), out.path("texts").get(1).asText(), "a whole paragraph, bounded");
        assertEquals("see [đã ẩn]", out.path("texts").get(2).asText());
        assertTrue(ToolCatalog.validOutput("uia_snapshot", out), out.toString());
        out.withArray("texts").add("one too many");
        assertFalse(ToolCatalog.validOutput("uia_snapshot", out));
    }

    /** 1135 c950e2c Calculator run d3165d3b: a window found natively that the SDK cannot capture stopped the run. */
    @Test
    void aWindowTheSdkCannotCaptureIsAnHonestOccludedReadNotAnAgentError() throws Exception {
        var search = new WindowCandidate(0x70070L, syntheticPid(8100), 95L, "C:\\Windows\\SystemApps\\SearchHost.exe", "Search",
                true, false, false, false, false);
        var windows = new ManyWindows();
        windows.extra.add(search);
        for (var reply : List.of(new ScriptedSdk.Reply(6, "", "window not found"), new ScriptedSdk.Reply(0, "{}", ""))) {
            var sdk = new ScriptedSdk();
            sdk.replies.put("get_window_state", a -> reply);
            var backend = backend(sdk, windows);
            var out = backend.windowVisionRead("SearchHost", "pl_" + "a".repeat(32), 0, false, () -> true);
            assertEquals("OCCLUDED", out.path("status").asText(), out.toString());
            assertEquals("SDK_CAPTURE_UNAVAILABLE", out.path("reason").asText());
            assertEquals("", out.path("payloadRef").asText(), "no pixels were taken");
            assertTrue(ToolCatalog.validOutput("window_vision_read", out), out.toString());
        }
    }

    /** 1135 790d6f8: the Edge and Notepad windows a Taskbar click had just launched were not up yet when NEXA looked. */
    static class LateWindows extends ManyWindows {
        int listings;
        int appearAfter = 3;
        WindowCandidate late;
        @Override public List<WindowCandidate> listTopLevelWindows() {
            listings++;
            var all = new java.util.ArrayList<>(super.listTopLevelWindows());
            if (late != null && listings > appearAfter) all.add(late);
            return all;
        }
    }

    @Test
    void aWindowThatAppearsShortlyAfterTheLaunchIsFoundWithoutAnotherModelTurn() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var windows = new LateWindows();
        windows.late = new WindowCandidate(0x50050L, syntheticPid(6160), 93L, "C:\\Windows\\System32\\notepad.exe", "Untitled - Notepad", true, false, false, false, false);
        var backend = backend(sdk, windows);
        backend.useWindowSettleForTest(1_500);
        var found = backend.resolveWindows("notepad", () -> true);
        assertEquals(1, found.size());
        assertEquals(0x50050L, found.getFirst().path("window_id").asLong());
        assertEquals(syntheticPid(6160), found.getFirst().path("pid").asInt());
    }

    @Test
    void theSettleWaitStopsAtOnceWhenStopIsPressed() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var backend = backend(sdk, new LateWindows());
        backend.useWindowSettleForTest(5_000);
        var permitted = new java.util.concurrent.atomic.AtomicBoolean(true);
        long started = System.nanoTime();
        var stopper = new Thread(() -> { try { Thread.sleep(300); } catch (InterruptedException ignored) {} permitted.set(false); });
        stopper.start();
        assertThrows(Exception.class, () -> backend.resolveWindows("notepad", permitted::get));
        stopper.join();
        assertTrue((System.nanoTime() - started) / 1_000_000L < 2_000, "Stop must end the wait, not run it out");
    }

    @Test
    void theShellIsNeverWaitedForAndAMissingNameReportsTheWindowInFront() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var windows = new ManyWindows();
        windows.extra.add(new WindowCandidate(0x40040L, syntheticPid(5150), 91L, "C:\\Program Files\\Edge\\msedge.exe", "New tab - Microsoft Edge", true, false, false, false, false));
        windows.fg = 0x40040L;
        var backend = backend(sdk, windows);
        var out = backend.uiaSnapshot("notepad", 0, 64, () -> true);
        assertEquals("NOT_FOUND", out.path("status").asText());
        assertEquals("msedge", out.path("foreground").path("app").asText());
        assertFalse(out.path("foreground").path("title").asText().isEmpty());
        assertEquals("", out.path("bindingId").asText(), "a hint is evidence, never a binding");
        assertTrue(ToolCatalog.validOutput("uia_snapshot", out), out.toString());
        var bad = (com.fasterxml.jackson.databind.node.ObjectNode) out.deepCopy();
        bad.put("status", "OK");
        assertFalse(ToolCatalog.validOutput("uia_snapshot", bad), "foreground is allowed only with NOT_FOUND");
        var fake = out.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) fake.path("foreground")).put("pid", 1);
        assertFalse(ToolCatalog.validOutput("uia_snapshot", fake));
    }

    @Test
    void anElevatedOrPrivateWindowInFrontIsNeverNamedInTheHint() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(), ""));
        var windows = new ManyWindows();
        windows.extra.add(new WindowCandidate(0x60060L, syntheticPid(7170), 95L, "C:\\Windows\\System32\\mmc.exe", "Admin console", true, false, false, false, true));
        windows.fg = 0x60060L;
        var backend = backend(sdk, windows);
        var out = backend.uiaSnapshot("notepad", 0, 64, () -> true);
        assertEquals("NOT_FOUND", out.path("status").asText());
        assertFalse(out.has("foreground"), out.toString());
    }

    /** 1135 84eaf6f: with Start in front, DESKTOP_SHELL answered NOT_FOUND while its own hint said to read DESKTOP_SHELL. */
    @Test
    void theStartMenuInFrontIsTheDesktopShell() throws Exception {
        long start = 0x80080L;
        var windows = new ManyWindows() {
            @Override public WindowsUiaInspector.ShellRole desktopShellRole(WindowCandidate c) {
                return c.hwnd() == start ? WindowsUiaInspector.ShellRole.START_OR_SEARCH : super.desktopShellRole(c);
            }
        };
        windows.extra.add(new WindowCandidate(start, syntheticPid(9100), 96L,
                "C:\\Windows\\SystemApps\\StartMenuExperienceHost.exe", "Start", true, false, false, false, false));
        windows.fg = start;
        var found = backend(new ScriptedSdk(), windows).resolveWindows("DESKTOP_SHELL", () -> true);
        assertEquals(start, found.getFirst().path("window_id").asLong());
    }

    @Test
    void aSlowTargetLookupIsAPreInputRefusalNotAnUnknownEffect() throws Exception {
        var sdk = new ScriptedSdk();
        var backend = backend(sdk, new FakeWindows());
        backend.useRefPointResolverForTest((rec, ref, permit) -> { throw new ToolFailure(dev.jarvis.shared.protocol.ToolProtocol.Error.DEADLINE_EXCEEDED); });
        var out = clickTaskbar(backend);
        assertEquals("STALE_TARGET", out.path("status").asText(), out.toString());
        assertEquals("false", out.path("effectOccurred").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action", out));
        assertTrue(sdk.calls.isEmpty(), "nothing is sent");
    }

    /** Owner 2026-12-25: NEXA works with its own pointer. The real one is used only after the SDK says nothing was sent. */
    @Test
    void clicksLeaveTheRealPointerAloneUnlessTheWindowCannotTakeThem() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(TASKBAR), ""));
        String png = frame(1920, 40);
        sdk.replies.put("get_window_state", a -> new ScriptedSdk.Reply(0, png, ""));
        var modes = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var refusal = new java.util.concurrent.atomic.AtomicReference<String>();
        sdk.replies.put("click", a -> {
            modes.add(a.path("delivery_mode").asText());
            boolean refuse = refusal.get() != null && "background".equals(a.path("delivery_mode").asText());
            return new ScriptedSdk.Reply(0, refuse ? JSON.createObjectNode().put("isError", true).set("content", JSON.createArrayNode()
                    .add(JSON.createObjectNode().put("type", "text").put("text", refusal.get()))).toString() : "{}", "");
        });
        var backend = backend(sdk, new FakeWindows());
        backend.useRefPointResolverForTest((rec, ref, permit) -> CuaDesktopBackend.RefPoint.at(960,1060));
        var shown = new java.util.concurrent.CopyOnWriteArrayList<NativePointerOverlay.Event>();
        backend.pointerObserver(shown::add);

        assertEquals("SENT_UNVERIFIED", clickTaskbar(backend).path("status").asText());
        assertEquals(List.of("background"), modes);
        assertEquals(List.of(new NativePointerOverlay.Event(960, 1060, true), new NativePointerOverlay.Event(960, 1060, false)), shown);

        modes.clear();
        refusal.set("background_unavailable: this window takes no background input; nothing was sent");
        assertEquals("SENT_UNVERIFIED", clickTaskbar(backend).path("status").asText());
        assertEquals(List.of("background", "foreground"), modes);

        modes.clear();
        refusal.set("click failed");
        assertEquals("UNKNOWN", clickTaskbar(backend).path("status").asText());
        assertEquals(List.of("background"), modes, "a click that may have gone out is never repeated");
    }

    @Test
    void dragDoesNotShowACompletedDropOnAnSdkRefusal() throws Exception {
        for (boolean reject : List.of(false,true)) {
            var sdk = new ScriptedSdk();
            sdk.replies.put("drag", a -> new ScriptedSdk.Reply(0, reject
                    ? JSON.createObjectNode().put("isError",true).toString() : "{}", ""));
            var backend = backend(sdk, new FakeWindows());
            var rec = new CuaDesktopBackend.WindowRecord(TASKBAR, EXPLORER_PID, 77L, "explorer.exe", "",
                    new Bounds(0,1040,1920,40),1,1920,40,1920,40,"win_0000000000000001", "img_0000000000000001",
                    "IMAGE_PIXELS","",Instant.now(),List.of("u1"));
            backend.rememberObservationForTest(rec);
            var marks = new java.util.concurrent.CopyOnWriteArrayList<NativePointerOverlay.Event>();
            backend.pointerObserver(marks::add);
            var args = Map.of("binding_id", rec.bindingId(), "snapshot_id",rec.snapshotId(), "ref","u1",
                    "action", "drag", "x","81","y","19","x2","500","y2","31",
                    "effect_class","LOCAL_UI","permit_id","inp_" + UUID.randomUUID().toString().replace("-",""));
            var result = backend.windowInputAction(args, () -> true, () -> true);
            assertEquals(reject ? "UNKNOWN" : "SENT_UNVERIFIED", result.path("status").asText(),result.toString());
            assertEquals(List.of(new NativePointerOverlay.Event(81,1059,true),
                    new NativePointerOverlay.Event(reject ? 81 : 500, reject ? 1059 : 1071,false)),marks);
        }
    }

    @Test
    void scrollAndTaskbarButtonsUseUiAutomationBeforeTheRealPointer() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0, rows(0x20020L), ""));
        var backend = backend(sdk, new FakeWindows());
        backend.useRefPointResolverForTest((rec, ref, permit) -> CuaDesktopBackend.RefPoint.at(30,1060));
        var realClicks = new java.util.concurrent.atomic.AtomicInteger();
        backend.useShellClickerForTest((x, y) -> realClicks.incrementAndGet());
        var sentByUia = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var supported = new java.util.concurrent.atomic.AtomicBoolean(true);
        backend.useUiaActionForTest((target, id, pattern, value, direction, permit, proof) -> {
            sentByUia.add(id + "|" + pattern + "|" + value + "|" + direction);
            return supported.get();
        });
        var rec = taskbarRecord();
        java.util.function.Function<Map<String, String>, JsonNode> act = extra -> {
            backend.rememberObservationForTest(rec);
            backend.rememberControlForTest(rec, "u1", "42.7");
            var args = new java.util.HashMap<>(Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(), "ref", "u1",
                    "effect_class", "LOCAL_UI", "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", "")));
            args.putAll(extra);
            try { return backend.windowInputAction(args, () -> true, () -> true); } catch (Exception e) { throw new AssertionError(e); }
        };

        var scrolled = act.apply(Map.of("action", "scroll", "text", "down", "steps", "3"));
        assertEquals("SENT_UNVERIFIED", scrolled.path("status").asText(), scrolled.toString());
        assertTrue(ToolCatalog.validOutput("window_input_action", scrolled));
        assertTrue(sdk.calls.isEmpty(), "no SDK wheel, which needs the real pointer");
        var clicked = act.apply(Map.of("action", "click", "text", ""));
        assertEquals("NATIVE_SHELL_CLICK_NEEDS_OBSERVATION", clicked.path("reason").asText(), clicked.toString());
        assertEquals(List.of("42.7|scroll|3|down", "42.7|toggle|null|null"), sentByUia);
        assertEquals(0, realClicks.get());

        supported.set(false);  // an app button on the Taskbar offers no pattern
        act.apply(Map.of("action", "click", "text", ""));
        assertEquals(1, realClicks.get());
    }

    private static final String NEW_ENTRY = "https://example.org/new";

    private JsonNode checkEntry(String oldValue, boolean selected, String typed, String readback, String change,
            List<String> calls) throws Exception {
        return checkEntry(oldValue,selected,typed,readback,change,calls,false);
    }

    private JsonNode checkEntry(String oldValue, boolean selected, String typed, String readback, String change,
            List<String> calls, boolean routine) throws Exception {
        return checkEntry(oldValue,selected,typed,() -> readback,change,calls,routine);
    }

    private JsonNode checkEntry(String oldValue, boolean selected, String typed, java.util.function.Supplier<String> typedValue,
                                String change, List<String> calls, boolean routine) throws Exception {
        var sdk = new ScriptedSdk();
        var emitted = new StringBuilder();
        sdk.replies.put("type_text", payload -> {
            emitted.append(payload.path("text").asText());
            return new ScriptedSdk.Reply(0, "{}", "");
        });
        var active = new java.util.concurrent.atomic.AtomicBoolean(true);
        var permit = new java.util.concurrent.atomic.AtomicBoolean(true);
        var windows = new FakeWindows() {
            @Override public long foregroundHwnd() {
                return "foreground".equals(change) && !sdk.calls.isEmpty() ? 9999 : TASKBAR;
            }
        };
        var backend = backend(sdk, windows);
        backend.useOrbHoldForTest(() -> () -> {});
        var rec = taskbarRecord();
        backend.rememberObservationForTest(rec);
        backend.useEntryReaderForTest(rec, "u1", "42,7", !"stale".equals(change), (window, id, allowed) -> {
            assertEquals("42,7", id);
            assertEquals(TASKBAR, window.hwnd());
            boolean after = !sdk.calls.isEmpty();
            if (after && "stop".equals(change)) active.set(false);
            if (after && "permit".equals(change)) permit.set(false);
            if (after && "read".equals(change)) throw new java.io.IOException("never log this");
            var box = new Bounds(0, 0, 120, 25);
            return Optional.of(new WindowInputController.ControlProbe(box, box, true, "password".equals(change),
                    "local", after ? typedValue.get() : oldValue, !(after && "focus".equals(change)), !after && selected));
        });
        if ("enter".equals(change)) sdk.replies.put("press_key", args -> new ScriptedSdk.Reply(5, "{}", ""));
        var args = new java.util.HashMap<>(Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(),
                "ref", "u1", "action", "type_and_submit", "effect_class", "LOCAL_UI", "text", typed,
                "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", "")));
        if (routine) {
            args.put("input_policy","ROUTINE");
            args.put("execution_mode","DRIVE");
        }
        var out = backend.windowInputAction(args, permit::get, active::get);
        assertTrue(ToolCatalog.validOutput("window_input_action", out), out.toString());
        assertFalse(out.toString().contains(NEW_ENTRY));
        assertFalse(out.toString().contains("never log this"));
        // The SDK sends the first character separately. Count the resulting text, not the packets.
        if (routine && !emitted.isEmpty()) assertEquals(typed,emitted.toString());
        calls.addAll(sdk.calls);
        assertEquals("PERMIT_REPLAYED", backend.windowInputAction(args, () -> true, () -> true).path("reason").asText());
        assertEquals(calls, sdk.calls);
        return out;
    }

    @Test void fullEntryRequiresEmptyOrFullySelectedValueBeforeTheFirstKey() throws Exception {
        var calls = new ArrayList<String>();
        var refused = checkEntry("previous address", false, NEW_ENTRY, NEW_ENTRY, "", calls);
        assertEquals("ENTRY_NOT_SELECTED", refused.path("reason").asText());
        assertEquals("NOT_SENT", refused.path("typedStatus").asText());
        assertEquals("ENTRY_VALUE_UNAVAILABLE", checkEntry(null, false, NEW_ENTRY, NEW_ENTRY, "", calls).path("reason").asText());
        for (String change : List.of("stale", "password"))
            assertEquals("NOT_SENT", checkEntry("", false, NEW_ENTRY, NEW_ENTRY, change, calls).path("submitStatus").asText());
        for (String payload : List.of("query\nmore", "a\tb", "b\r"))
            assertEquals("SINGLE_LINE_ENTRY_REQUIRED", checkEntry("", false, payload, payload, "", calls).path("reason").asText());
        assertTrue(calls.isEmpty());
    }

    @Test void noEnterAfterConcatenationAutocompleteMissingEvidenceOrIntervention() throws Exception {
        for (String value : java.util.Arrays.asList("https://example.net/old" + NEW_ENTRY, NEW_ENTRY + "/",
                " " + NEW_ENTRY, NEW_ENTRY.toUpperCase(java.util.Locale.ROOT), "", null)) {
            var calls = new ArrayList<String>();
            var receipt = checkEntry("prior", true, NEW_ENTRY, value, "", calls);
            assertEquals(value == null ? "ENTRY_VALUE_UNAVAILABLE" : "ENTRY_VALUE_MISMATCH", receipt.path("reason").asText());
            assertEquals("COMPLETE", receipt.path("typedStatus").asText());
            assertEquals("NOT_SENT", receipt.path("submitStatus").asText());
            assertEquals("UNKNOWN", receipt.path("status").asText());
            assertEquals(List.of("type_text(pid)", "type_text(pid)"), calls);
        }
        for (String change : List.of("focus", "foreground", "permit", "stop", "read")) {
            var calls = new ArrayList<String>();
            var receipt = checkEntry("", false, NEW_ENTRY, NEW_ENTRY, change, calls);
            assertEquals("UNKNOWN", receipt.path("status").asText(), change);
            assertEquals("NOT_SENT", receipt.path("submitStatus").asText(), change);
            assertEquals(List.of("type_text(pid)", "type_text(pid)"), calls);
        }
    }

    @Test void fullEntrySendsEnterOnceAfterExactReadbackButDoesNotClaimGoal() throws Exception {
        for (String typed : List.of(NEW_ENTRY, "tìm thông tin tiếng Việt", "🛰️ observatory")) {
            var calls = new ArrayList<String>();
            var receipt = checkEntry("previous", true, typed, typed, "", calls);
            assertEquals("SENT_UNVERIFIED", receipt.path("status").asText(), receipt.toString());
            assertEquals("SENT", receipt.path("submitStatus").asText());
            assertEquals(List.of("type_text(pid)", "type_text(pid)", "press_key(pid)"), calls);
        }
        var calls = new ArrayList<String>();
        var unknown = checkEntry("", false, NEW_ENTRY, NEW_ENTRY, "enter", calls);
        assertEquals("UNKNOWN", unknown.path("submitStatus").asText());
        assertEquals("UNKNOWN", unknown.path("status").asText());
        assertEquals(List.of("type_text(pid)", "type_text(pid)", "press_key(pid)"), calls);
    }

    @Test void selectAllIsAnIndependentPermitBoundToTheObservedFocusedEditor() throws Exception {
        for (boolean focused : List.of(true, false)) {
            var sdk = new ScriptedSdk();
            var backend = backend(sdk, new FakeWindows());
            var rec = taskbarRecord();
            backend.rememberObservationForTest(rec);
            backend.useEntryReaderForTest(rec, "u1", "edit", true, (window, id, allowed) -> {
                var box = new Bounds(0, 0, 120, 25);
                return Optional.of(new WindowInputController.ControlProbe(box, box, true, false, "", "prior", focused));
            });
            var args = Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(),
                    "ref", "u1", "action", "hotkey", "effect_class", "LOCAL_UI", "text", "ctrl+a",
                    "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", ""));
            var out = backend.windowInputAction(args, () -> true, () -> true);
            assertEquals(focused ? "SENT_UNVERIFIED" : "FOCUS_CHANGED", out.path("status").asText());
            assertEquals(focused ? List.of("hotkey(pid)") : List.of(), sdk.calls);
        }
    }

    /** Pressing Stop on the Orb must not end long typing by taking the foreground; the Orb is released afterwards. */
    @Test
    void theOrbCannotTakeTheForegroundWhileLongTextIsTyped() throws Exception {
        var order = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var sdk = new ScriptedSdk();
        sdk.replies.put("type_text", a -> { order.add("type"); return new ScriptedSdk.Reply(0, "{}", ""); });
        var backend = new CuaDesktopBackend(new CuaSdkTransport(sdk, List::of), null, () -> true, () -> "t");
        backend.useOrbHoldForTest(() -> { order.add("hold"); return () -> order.add("release"); });
        var rec = taskbarRecord();
        backend.rememberObservationForTest(rec);
        backend.windowInputAction(new java.util.HashMap<>(Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(),
                "ref", "u1", "action", "type", "effect_class", "LOCAL_UI", "text", "x".repeat(300),
                "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", ""))), () -> true, () -> true);
        assertEquals(List.of("hold", "type", "type", "release"), order);
    }

    /** With two monitors the Taskbar beside the Orb is the one with the TASKBAR role, primary or not. */
    @Test
    void theTaskbarOnTheOrbsMonitorIsTheDesktopShell() throws Exception {
        long second = 0x10020L;
        String explorer = java.nio.file.Path.of(System.getenv("SystemRoot"), "explorer.exe").toString();
        var active = new java.util.concurrent.atomic.AtomicLong(second);
        var windows = new ManyWindows() {
            @Override public List<WindowCandidate> listTopLevelWindows() {
                return List.of(new WindowCandidate(TASKBAR, (int) EXPLORER_PID, 77L, explorer, "", true, false, true, false, false),
                        new WindowCandidate(second, (int) EXPLORER_PID, 77L, explorer, "", true, false, true, false, false));
            }
            @Override public WindowsUiaInspector.ShellRole desktopShellRole(WindowCandidate c) {
                return c.hwnd() == active.get() ? WindowsUiaInspector.ShellRole.TASKBAR : WindowsUiaInspector.ShellRole.NONE;
            }
        };
        var backend = backend(new ScriptedSdk(), windows);
        for (long bar : new long[]{second, TASKBAR}) {
            active.set(bar);
            assertEquals(bar, backend.resolveWindows("DESKTOP_SHELL", () -> true).getFirst().path("window_id").asLong());
        }
    }

    @Test
    void shellSurfacesThatEnumerationOmitsAreAddedOnce() {
        var app = new BrowserWindowActivator.WindowInfo(1, 10, true, false, false, false, "a.exe", "A");
        var taskbar = new BrowserWindowActivator.WindowInfo(2, 20, true, true, false, false, "explorer.exe", "");
        assertEquals(List.of(app, taskbar), BrowserWindowActivator.Win32NativeWindows.withUnlisted(List.of(app), app, taskbar));
        assertEquals(List.of(app, taskbar), BrowserWindowActivator.Win32NativeWindows.withUnlisted(List.of(app, taskbar), null, taskbar));
    }

    @Test
    void nexasOwnOrbIsNeitherATargetNorNamedInTheHint() throws Exception {
        long orb = 0x90090L;
        var sdk = new ScriptedSdk();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0,
                rows(orb).replace("\"title\":\"\"", "\"title\":\"NEXA\""), ""));
        var windows = new ManyWindows();
        windows.extra.add(new WindowCandidate(orb, syntheticPid(9200), 97L,
                java.nio.file.Path.of(System.getProperty("user.dir"), "candidate", "desktop", "JARVIS.exe").toString(),
                "NEXA", true, false, false, false, false));
        windows.fg = orb;
        var out = backend(sdk, windows).uiaSnapshot("NEXA", 0, 64, () -> true);
        assertEquals("NOT_FOUND", out.path("status").asText(), out.toString());
        assertFalse(out.has("foreground"), out.toString());
    }

    @Test void oneAuthorizedClickRechecksPublicRedirectsButNeverCrossesPrivateSurfaces() throws Exception {
        var window = new FakeWindows().taskbar;
        var args = new java.util.HashMap<>(Map.of("action","click","binding_id","win_1234567812345678",
                "snapshot_id","uia_1234567812345678","ref","u4","effect_class","LOCAL_UI",
                "permit_id","inp_"+"a".repeat(32),"link_policy","PUBLIC_READING","link_kind","PUBLIC_READING",
                "expected_host_hash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("www.python.org")));
        var sent = JSON.createObjectNode().put("status","SENT_UNVERIFIED").put("bindingId",args.get("binding_id"))
                .put("snapshotId",args.get("snapshot_id")).put("ref","u4").put("action","click")
                .put("effectClass","LOCAL_UI").put("effectOccurred","unknown").put("verification","UNVERIFIED");
        var clicks = new java.util.concurrent.atomic.AtomicInteger();
        BrowserLinkGuard.Click act = () -> { clicks.incrementAndGet(); return sent; };
        args.put("execution_mode","DRIVE");
        var before = new BrowserLinkGuard.Evidence("www.python.org",true,"https://docs.python.org/release/");
        var after = new BrowserLinkGuard.Evidence("docs.python.org",true,"");
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var result = BrowserLinkGuard.click(args,window,"9,4",()->true,(w,rid,on)->{
            assertSame(window,w);
            if (rid != null) return before;
            return reads.incrementAndGet()==1 ? BrowserLinkGuard.Evidence.loading() : after;
        },act);
        assertEquals("docs.python.org",result.at("/linkTransition/actual").asText());
        assertEquals(2,reads.get());
        assertEquals(1,clicks.get());
        for (var invalid : List.of(new BrowserLinkGuard.Evidence(null,false,null),
                new BrowserLinkGuard.Evidence("blog.python.org",true,"",false,"",false,dev.jarvis.shared.protocol.PublicNavigation.Verdict.WARNING),
                new BrowserLinkGuard.Evidence("docs.python.org",false,"",false,"",false,dev.jarvis.shared.protocol.PublicNavigation.Verdict.BLOCK))) {
            reads.set(0);
            var denied = BrowserLinkGuard.click(args,window,"9,4",()->true,
                (w,rid,on)->rid!=null?before:(reads.incrementAndGet()==1 ? invalid : after),act);
            assertFalse(denied.has("linkTransition"));
            assertEquals("unknown",denied.path("effectOccurred").asText());
            assertEquals(1,reads.get(),"no retry through a warning, unsafe scheme or private evidence");
        }
        var live = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertThrows(ToolFailure.class,()->BrowserLinkGuard.click(args,window,"9,4",live::get,(w,rid,on)->{
            if (rid!=null) return before;
            live.set(false);
            return BrowserLinkGuard.Evidence.loading();
        },act));
        assertEquals(5,clicks.get());
        var broken = BrowserLinkGuard.click(args,window,"9,4",()->true,(w,rid,on)->{
            if (rid != null) return before;
            throw new java.io.IOException("UIA probe failed");
        },act);
        assertEquals("BROWSER_DOMAIN_UNVERIFIED",broken.path("reason").asText());
        var redirected = BrowserLinkGuard.click(args,window,"9,4",()->true,(w,rid,on)->{
            if (rid!=null) { reads.set(0); return before; }
            return switch (reads.incrementAndGet()) {
                case 1 -> BrowserLinkGuard.Evidence.loading();
                case 2 -> new BrowserLinkGuard.Evidence("blog.python.org",true,"");
                default -> after;
            };
        },act);
        assertEquals("blog.python.org",redirected.at("/linkTransition/actual").asText());
        assertEquals("HTTPS",redirected.at("/linkTransition/checked").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action",redirected));
        assertEquals(2,reads.get());
        assertEquals(7,clicks.get());
    }

    @Test void publicLinkUsesOnlyTheReadRuntimeAndDoesNotAuthorizeASecondClick() throws Exception {
        var window = new FakeWindows().taskbar;
        var args = new java.util.HashMap<>(Map.of("action","click","binding_id","win_1234567812345678",
                "snapshot_id","uia_1234567812345678","ref","u4","effect_class","LOCAL_UI",
                "permit_id","inp_"+"a".repeat(32),"link_policy","PUBLIC_READING","link_kind","PUBLIC_READING",
                "expected_host_hash",dev.jarvis.shared.protocol.BrowserDestination.hostDigest("www.python.org")));
        var sent = JSON.createObjectNode().put("status","SENT_UNVERIFIED").put("bindingId",args.get("binding_id"))
                .put("snapshotId",args.get("snapshot_id")).put("ref","u4").put("action","click")
                .put("effectClass","LOCAL_UI").put("effectOccurred","unknown").put("verification","UNVERIFIED");
        var clicks = new java.util.concurrent.atomic.AtomicInteger();
        BrowserLinkGuard.Click act = () -> { clicks.incrementAndGet(); return sent; };
        var before = new BrowserLinkGuard.Evidence("www.python.org",true,"https://docs.python.org/release/3.15.3/whatsnew/changelog.html");
        var seen = new java.util.ArrayList<String>();
        BrowserLinkGuard.Reader read = (w,rid,permit) -> {
            assertSame(window,w);
            seen.add(rid == null ? "document" : rid);
            return rid == null ? new BrowserLinkGuard.Evidence("docs.python.org",true,"") : before;
        };
        assertEquals("TARGET_MISMATCH",BrowserLinkGuard.click(args,window,"9,4",()->true,read,act).path("status").asText());
        args.put("execution_mode","DRIVE");
        var out = BrowserLinkGuard.click(args,window,"9,4",()->true,read,act);
        assertEquals(List.of("9,4","document"),seen);
        assertEquals("docs.python.org",out.at("/linkTransition/to").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action",out));
        assertFalse(out.toString().contains("changelog"));
        assertFalse(sent.has("linkTransition"));
        assertEquals(1,clicks.get());
        var other = BrowserLinkGuard.click(args,window,"9,4",()->true,
                (w,rid,on)->rid!=null?before:new BrowserLinkGuard.Evidence("blog.python.org",true,""),act);
        assertEquals("blog.python.org",other.at("/linkTransition/actual").asText());
        assertEquals("unknown",other.path("effectOccurred").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action",other));
        assertTrue(ToolCatalog.validOutput("window_input_action",other));
        assertEquals(2,clicks.get());
        var malformed = (com.fasterxml.jackson.databind.node.ObjectNode)out.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)malformed.get("linkTransition")).put("actual","blog.python.org");
        assertFalse(ToolCatalog.validOutput("window_input_action",malformed));
        assertFalse(ToolCatalog.validOutput("window_input_action",((com.fasterxml.jackson.databind.node.ObjectNode)out.deepCopy()).put("action","hover")));
        for (var target : List.of("https://docs.python.org/login","https://docs.python.org/payment/",
                "https://account.python.org/","https://sub.python.org/?next=elsewhere")) {
            var ask = BrowserLinkGuard.click(args,window,"9,4",()->true,
                    (w,rid,on)->new BrowserLinkGuard.Evidence("www.python.org",true,target),act);
            assertEquals("BROWSER_LINK_CONFIRMATION_REQUIRED",ask.path("reason").asText(),target);
            assertTrue(ToolCatalog.validOutput("window_input_action",ask));
        }
        var wrong = BrowserLinkGuard.click(args,window,"9,4",()->true,
                (w,rid,on)->new BrowserLinkGuard.Evidence("example.org",true,"https://docs.example.org/"),act);
        assertEquals("false",wrong.path("effectOccurred").asText());
        assertEquals(2,clicks.get(),"sensitive or wrong-origin evidence is refused before click");
        var lost = BrowserLinkGuard.click(args,window,"9,4",()->true,(w,rid,on)->rid!=null?before:null,act);
        assertEquals("BROWSER_DOMAIN_UNVERIFIED",lost.path("reason").asText());
        var unreadable = BrowserLinkGuard.click(args,window,"9,4",()->true,
                (w,rid,on)->new BrowserLinkGuard.Evidence(rid==null?"docs.python.org":"www.python.org",true,""),act);
        assertEquals("BROWSER_LINK_OUT_OF_SCOPE",unreadable.path("reason").asText());
        assertEquals("false",unreadable.path("effectOccurred").asText());
        args.put("link_policy","HOST_ONLY");
        assertEquals("BROWSER_LINK_OUT_OF_SCOPE",BrowserLinkGuard.click(args,window,"9,4",()->true,read,act).path("reason").asText());
        assertEquals(3,clicks.get());
        args.put("link_policy","PUBLIC_READING");
        var permitted = new java.util.concurrent.atomic.AtomicBoolean(true);
        assertThrows(ToolFailure.class,()->BrowserLinkGuard.click(args,window,"9,4",permitted::get,
                (w,rid,on)->{permitted.set(false);return before;},act));
        assertEquals(3,clicks.get());
    }

    @Test void productionDriveGuardYieldsOnOwnerPressOrKeyButNotOnMovementOrWheel() throws Exception {
        for (String source : List.of("MOVE","KEY","BUTTON","WHEEL","INJECTED","TOLERANCE")) {
            var guard = new EmergencyStopArbiter();
            var sdk = new ScriptedSdk();
            var png = frame(1920,40);
            sdk.replies.put("list_windows",a->new ScriptedSdk.Reply(0,rows(TASKBAR),""));
            sdk.replies.put("get_window_state",a->new ScriptedSdk.Reply(0,png,""));
            var chunks = new java.util.concurrent.atomic.AtomicInteger();
            sdk.replies.put("scroll",a -> {
                if (chunks.incrementAndGet() == 1) {
                    var kind = switch (source) {
                        case "BUTTON" -> EmergencyStopArbiter.MouseKind.BUTTON_DOWN;
                        case "WHEEL" -> EmergencyStopArbiter.MouseKind.WHEEL;
                        default -> EmergencyStopArbiter.MouseKind.MOVE;
                    };
                    if (source.equals("KEY")) guard.onKeyEvent(65,true,0L,false,4001);
                    else guard.onMouseEvent(kind,source.equals("TOLERANCE")?408:409,400,0L,source.equals("INJECTED"),4001);
                }
                return new ScriptedSdk.Reply(0,"{}","");
            });
            try (var backend = backend(sdk,new FakeWindows())) {
                backend.observeInputDrain(guard::lastInjectedEventNanos,()->true,guard::injectedEventCount,guard::recentInjectedCadenceNanos);
                backend.useRefPointResolverForTest((rec,ref,permit)->CuaDesktopBackend.RefPoint.at(960,1060));
                var rec=taskbarRecord();
                backend.rememberObservationForTest(rec);
                var args=Map.of("execution_mode","DRIVE","binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                        "action","scroll","effect_class","LOCAL_UI","permit_id","inp_"+UUID.randomUUID().toString().replace("-",""),
                        "text","down","steps","12");
                WindowsTools.guardedDrive(guard,()->new java.awt.Point(400,400),()->true,()->true,()->true,
                        (permitted,live)->backend.windowInputAction(args,permitted,live));
                boolean owner = List.of("KEY","BUTTON").contains(source);
                assertEquals(owner?1:3,chunks.get(),source);
                assertEquals(owner ? EmergencyStopArbiter.Decision.OWNER_YIELD : EmergencyStopArbiter.Decision.NONE,guard.lastDecision(),source);
                assertTrue(guard.readyForNewTask());
            }
        }
    }

    @Test void pointerPresentationMustNotOutliveTheDrivePermitBeforeSdkAdmission() throws Exception {
        var guard = new EmergencyStopArbiter();
        var sdk = new ScriptedSdk();
        String png = frame(1920,40);
        var sent = new java.util.concurrent.atomic.AtomicInteger();
        sdk.replies.put("list_windows", a -> new ScriptedSdk.Reply(0,rows(TASKBAR),""));
        sdk.replies.put("get_window_state", a -> new ScriptedSdk.Reply(0,png,""));
        sdk.replies.put("click", a -> { sent.incrementAndGet(); return new ScriptedSdk.Reply(0,"{}",""); });
        try (var backend=backend(sdk,new FakeWindows())) {
            var rec=taskbarRecord();
            backend.useRefPointResolverForTest((r,ref,permit)->CuaDesktopBackend.RefPoint.at(960,1060));
            backend.rememberObservationForTest(rec);
            var events = new java.util.ArrayList<Boolean>();
            backend.pointerObserver(event -> {
                events.add(event.held());
                if (event.held()) guard.onKeyEvent(65,true,0L,false,4001);
            });
            var args=Map.of("execution_mode","DRIVE","binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),
                    "ref","u1","action","click","effect_class","LOCAL_UI","text","","permit_id","inp_"+"a".repeat(32));
            var receipt=WindowsTools.guardedDrive(guard,()->new java.awt.Point(400,400),()->true,()->true,()->true,
                    (permit,live)->backend.windowInputAction(args,permit,live));
            assertEquals(EmergencyStopArbiter.Decision.OWNER_YIELD,guard.lastDecision());
            assertEquals(0,sent.get(),"no click can start after an intervention during pointer feedback");
            assertEquals(List.of(true,false),events);
            assertNotEquals("SENT_UNVERIFIED",receipt.path("status").asText());
        }
    }

    @Test void closedAndRecycledHandlesAreGoneButAQueryFailureIsNotAClosure() {
        var fake=new FakeWindows();
        var witness=WindowReaction.begin("uia_1111222233334444",fake.taskbar,fake);
        assertNotNull(witness);
        assertEquals("TRACKED",witness.state(fake));
        assertEquals("GONE",witness.state(new FakeWindows(){
            @Override public boolean destroyed(long handle){ return handle==TASKBAR; }
        }));
        assertEquals("GONE",witness.state(new FakeWindows(){
            @Override public Optional<WindowCandidate> findWindow(long h){
                return Optional.of(reader(h,taskbar.pid(),taskbar.processStartEpochMs()+1,taskbar.title()));
            }
        }));
        assertEquals("GONE",witness.state(new FakeWindows(){
            @Override public Optional<WindowCandidate> findWindow(long h){
                return Optional.of(reader(h,taskbar.pid()+1,taskbar.processStartEpochMs(),taskbar.title()));
            }
        }));
        assertEquals("UNAVAILABLE",witness.state(new FakeWindows(){
            @Override public Optional<WindowCandidate> findWindow(long h){ return Optional.empty(); }
        }));
        assertNull(WindowReaction.begin("uia_1111222233334444",null,fake));
    }

    @Test void activeOwnedModalAndForeignFocusAreDifferentFromExistingBackgroundInput() {
        var fake=new FakeWindows();
        var other=new FakeWindows(){ @Override public long foregroundHwnd(){ return 99L; } };
        var modal=new FakeWindows(){
            @Override public long foregroundHwnd(){ return 99L; }
            @Override public boolean ownedModal(long owner,long current,int pid){
                return owner==TASKBAR && current==99L && pid==taskbar.pid();
            }
        };
        var witness=WindowReaction.begin("uia_1111222233334444",fake.taskbar,fake);
        assertEquals("LOST_FOREGROUND",witness.state(other));
        assertEquals("OWNED_MODAL",witness.state(modal));
        assertEquals("TRACKED",WindowReaction.begin(witness.snapshot(),fake.taskbar,other).state(other));
        var out=JSON.createObjectNode().put("status","OK").put("app","Reader").put("title","Report")
                .put("bindingId","win_0000000000000002").put("snapshotId","uia_0000000000000002").put("truncated",false);
        out.putArray("refs"); out.putArray("candidates");
        assertEquals("BACKGROUND",witness.readback(out,fake.taskbar,other).at("/reactionTo/relation").asText());
        assertEquals("FOREGROUND",witness.readback(out,fake.taskbar,fake).at("/reactionTo/relation").asText());
        var child=reader(99L,fake.taskbar.pid(),fake.taskbar.processStartEpochMs(),"Report");
        assertEquals("OWNED_MODAL",witness.readback(out,child,modal).at("/reactionTo/relation").asText());
        assertEquals("DIFFERENT",witness.readback(out,child,other).at("/reactionTo/relation").asText());
        var imposter=reader(99L,fake.taskbar.pid(),fake.taskbar.processStartEpochMs()+1,"Report");
        assertEquals("DIFFERENT",witness.readback(out,imposter,modal).at("/reactionTo/relation").asText());
        assertFalse(out.has("reactionTo"));
    }

    @Test void toggleStateDistinguishesOffFromMissingWithoutGrantingAPattern() {
        var refs=List.of(new RawRef("r1","button","Caption",List.of("toggle"),false,"","",null,null,false,null),
                new RawRef("r2","checkbox","Option",List.of("toggle"),false,"","",null,null,true,null),
                new RawRef("r3","button","Third",List.of("toggle")),
                new RawRef("r4","button","Other",List.of("invoke"),false,"","",null,null,true,null));
        var snapshot=new SnapshotResult(SnapshotState.OK,refs,false);
        var out=WindowsUiaInspector.pack("win_0000000000000001","uia_0000000000000002",
                "Reader","Test",ShellRole.NONE,snapshot,0,r->true).out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot",out));
        assertTrue(out.at("/refs/0/toggled").isBoolean());
        assertFalse(out.at("/refs/0/toggled").asBoolean());
        assertTrue(out.at("/refs/1/toggled").asBoolean());
        assertTrue(out.at("/refs/2/toggled").isMissingNode());
        assertTrue(out.at("/refs/3/toggled").isMissingNode());
        var forged=out.deepCopy();
        ((ObjectNode)forged.at("/refs/3")).put("toggled",true);
        assertFalse(ToolCatalog.validOutput("uia_snapshot",forged));
        ((ObjectNode)out.at("/refs/1")).put("toggled","true");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",out));
    }

    @Test void onlyASelectionItemMayReportSelectionAndUnreportedIsNotFalse() {
        var refs=List.of(new RawRef("r1","menuitem","A",List.of("select")),
                new RawRef("r2","menuitem","B",List.of("invoke"),false,"","",null,null,null,true),
                new RawRef("r3","radio","C",List.of("select"),false,"","",null,null,null,true),
                new RawRef("r4","radio","D",List.of("select"),false,"","",null,null,null,false));
        var snapshot=new SnapshotResult(SnapshotState.OK,refs,false);
        var out=WindowsUiaInspector.pack("win_0000000000000001","uia_0000000000000002",
                "Reader","Test",ShellRole.NONE,snapshot,0,r->true).out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot",out));
        assertTrue(out.at("/refs/0/selected").isMissingNode());
        assertTrue(out.at("/refs/1/selected").isMissingNode());
        assertTrue(out.at("/refs/2/selected").asBoolean());
        assertFalse(out.at("/refs/3/selected").asBoolean(true));
        var row=(ObjectNode)out.at("/refs/0");
        row.put("selected",false);
        assertTrue(ToolCatalog.validOutput("uia_snapshot",out));
        row.put("selected",true);
        assertTrue(ToolCatalog.validOutput("uia_snapshot",out));
        row.put("selected",1);
        assertFalse(ToolCatalog.validOutput("uia_snapshot",out));
        row.remove("selected");
        ((ObjectNode)out.at("/refs/1")).put("selected",true);
        assertFalse(ToolCatalog.validOutput("uia_snapshot",out));
    }


    @Test void boundCuaFocusClickUsesOneRefAndSendsNoTextOnAnyGap() throws Exception {
        for (String change : List.of("ok","focus","unreadable","window","takeover","stop","password",
                "moved","readOnly","document","privateBefore","badFrame","lostAfterType","clickError","covered","coveredLate")) {
            var sdk=new ScriptedSdk();
            var rec=taskbarRecord();
            var image=frame(1920,40);
            var live=new java.util.concurrent.atomic.AtomicBoolean(true);
            var permitted=new java.util.concurrent.atomic.AtomicBoolean(true);
            var windows=new FakeWindows() {
                @Override public long foregroundHwnd() {
                    return "window".equals(change) && sdk.calls.contains("click(pid)") ? 123 : TASKBAR;
                }
            };
            sdk.replies.put("list_windows",a->new ScriptedSdk.Reply(0,rows(TASKBAR),""));
            sdk.replies.put("get_window_state",a->new ScriptedSdk.Reply(0,change.equals("badFrame")?"{}":image,""));
            sdk.replies.put("click",a->{
                assertEquals(TASKBAR,a.path("window_id").asLong());
                assertEquals("background",a.path("delivery_mode").asText());
                assertEquals(80,a.path("x").asInt());
                if ("stop".equals(change)) permitted.set(false);
                if ("takeover".equals(change)) live.set(false);
                return new ScriptedSdk.Reply(0,change.equals("clickError")?"{\"isError\":true}":"{}","");
            });
            try(var backend=backend(sdk,windows)) {
                backend.useOrbHoldForTest(() -> () -> {});
                backend.rememberObservationForTest(rec);
                backend.useHitProbeForTest((target,id,editor,required,on) -> {
                    assertEquals("42,7",id);
                    if ("covered".equals(change) || "coveredLate".equals(change) && !required.isEmpty())
                        return ElementClick.refused(ElementClick.COVERED);
                    return new ElementClick(new java.awt.Point(80,1060),null,false);
                });
                backend.useEntryReaderForTest(rec,"u1","42,7",false,(window,id,allowed) -> {
                    assertEquals("42,7",id);
                    boolean clicked=sdk.calls.contains("click(pid)");
                    boolean typed=sdk.calls.contains("type_text(pid)");
                    if (clicked && change.equals("unreadable")) return Optional.empty();
                    boolean shifted=change.equals("moved") && !sdk.calls.isEmpty();
                    var box=new Bounds(shifted ? 50 : 20,1045,120,30);
                    boolean password=change.equals("privateBefore") || clicked && change.equals("password");
                    boolean document=!change.equals("document") && !(typed && change.equals("lostAfterType"));
                    return Optional.of(new WindowInputController.ControlProbe(box,rec.windowBounds(),true,password,
                            "local",typed?"z":"",clicked,false,null,change.equals("readOnly") ? "" : "edit",
                            clicked && !change.equals("focus"),document));
                });
                var args=Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                        "action","type_and_submit","effect_class","LOCAL_UI","text","z","execution_mode","DRIVE",
                        "input_policy","ROUTINE","editor_guard","FOCUS_DOCUMENT",
                        "permit_id","inp_"+UUID.randomUUID().toString().replace("-",""));
                var result=backend.windowInputAction(args,permitted::get,live::get);
                assertTrue(ToolCatalog.validOutput("window_input_action",result),change+result);
                boolean sent=change.equals("ok") || change.equals("lostAfterType");
                assertEquals(sent,sdk.calls.contains("type_text(pid)"),change+result);
                assertEquals(change.equals("ok"),sdk.calls.contains("press_key(pid)"),change+result);
                long expected=List.of("moved","privateBefore","readOnly","badFrame","covered","coveredLate").contains(change)?0:1;
                if (change.startsWith("covered")) assertEquals(ElementClick.COVERED,result.path("reason").asText());
                assertEquals(expected,sdk.calls.stream().filter("click(pid)"::equals).count(),change+result);
                if (!sent) {
                    assertEquals("NOT_SENT",result.path("typedStatus").asText(),change);
                    assertEquals("NOT_SENT",result.path("submitStatus").asText(),change);
                }
                if ("ok".equals(change)) assertEquals(List.of("list_windows(pid)","get_window_state(pid)",
                        "click(pid)","type_text(pid)","press_key(pid)"),sdk.calls);
                int count=sdk.calls.size();
                assertEquals("PERMIT_REPLAYED",backend.windowInputAction(args,()->true,()->true).path("reason").asText());
                assertEquals(count,sdk.calls.size());
            }
        }
    }

    @Test void chainedInputNeedsFreshSameForegroundWindowProcessAndUninterruptedEpoch() {
        var source=new WindowReaction("uia_0000000000000001",10,11,12,true);
        var gate=new WindowReaction.ChainWitness(source,7);
        String sid="uia_0000000000000002";
        var good=new WindowReaction(sid,10,11,12,true);
        assertTrue(gate.continues(source.snapshot(),good,7));
        assertFalse(gate.continues(source.snapshot(),good,8));
        assertFalse(gate.continues("wrong",good,7));
        assertFalse(gate.continues(source.snapshot(),null,7));
        for (var other : List.of(source,new WindowReaction(sid,9,11,12,true),new WindowReaction(sid,10,8,12,true),
                new WindowReaction(sid,10,11,13,true),new WindowReaction(sid,10,11,12,false)))
            assertFalse(gate.continues(source.snapshot(),other,7));
        var proof=Map.of("binding_id","win_0000000000000011","snapshot_id",sid,"ref","u1",
                "action","hotkey","effect_class","LOCAL_UI");
        for(String why:List.of("CHAIN_WINDOW_CHANGED","CHAIN_FOCUS_CHANGED","CHAIN_INTERRUPTED")) {
            var result=WindowsTools.chainRefusal(proof,why);
            assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,result));
            assertEquals("false",result.path("effectOccurred").textValue());
        }
    }

    @Test void chainedNavigationRequiresOneEnabledNonPasswordControlWithExactFocus() {
        assertFalse(WindowsTools.chainFocus(null));
        for (int bits=0;bits<16;bits++) {
            var candidate=new WindowInputController.ControlProbe(null,null,(bits&1)!=0,(bits&2)!=0,
                    "",null,(bits&4)!=0,false,null,"",(bits&8)!=0,false);
            assertEquals(bits==13,WindowsTools.chainFocus(candidate));
        }
    }

    @Test void aVerifiedDialogOrDescendantKeepsTheOriginalPinWithoutAdmittingItsSibling() throws Exception {
        class Family extends ManyWindows {
            final java.util.Map<Long,Long> parents=new java.util.HashMap<>();
            final java.util.Set<Long> shellWindows=new java.util.HashSet<>();
            boolean change;
            boolean failOwner;
            int hits;
            @Override public long ownerOrParent(long child) {
                if (failOwner) throw new RuntimeException("uia busy");
                if (change && ++hits>1) return 0;
                return parents.getOrDefault(child,0L);
            }
            @Override public WindowsUiaInspector.ShellRole desktopShellIdentity(WindowCandidate c) {
                return shellWindows.contains(c.hwnd())
                        ? WindowsUiaInspector.ShellRole.TASKBAR
                        : WindowsUiaInspector.ShellRole.NONE;
            }
        }
        var w=new Family();
        var parent=reader(241,75,91,"Initial");
        var child=reader(242,75,91,"Dialog");
        var grandchild=reader(243,75,91,"Options");
        var sibling=reader(244,75,91,"Dialog");
        var hidden=new WindowCandidate(245,75,91,"C:\\Apps\\Reader.exe","Hidden",false,false,false,false,false);
        var iconic=new WindowCandidate(246,75,91,"C:\\Apps\\Reader.exe","Iconic",true,true,false,false,false);
        var elevated=new WindowCandidate(247,75,91,"C:\\Apps\\Reader.exe","Elevated",true,false,false,false,true);
        w.extra.addAll(List.of(parent,child,grandchild,sibling,hidden,iconic,elevated));
        w.parents.put(242L,241L);w.parents.put(243L,242L);
        w.parents.put(245L,241L);w.parents.put(246L,241L);w.parents.put(247L,241L);
        var task=UUID.randomUUID();
        try (var backend=backend(new ScriptedSdk(),w)) {
            var root=pin(backend,task);
            var next=UUID.randomUUID();
            var scope=ExistingWindowScope.start(scoped(next,FIRST,"uia_snapshot","reader").task(),root,w);
            assertTrue(scope.matches(parent));
            assertTrue(scope.matches(child));
            assertTrue(scope.matches(grandchild));
            assertFalse(scope.matches(sibling));
            assertFalse(scope.matches(hidden));
            assertFalse(scope.matches(iconic));
            assertFalse(scope.matches(elevated));
            w.shellWindows.add(242L);
            assertFalse(scope.matches(child));
            w.shellWindows.remove(242L);
            assertTrue(scope.matches(child));
            w.failOwner=true;
            assertFalse(scope.matches(child));
            w.failOwner=false;
            assertTrue(scope.matches(child));
            assertFalse(scope.matches(reader(242,74,91,"Dialog")));
            assertFalse(scope.matches(reader(242,75,92,"Dialog")));
            w.change=true;
            assertFalse(scope.matches(child));
            w.change=false;
            w.parents.put(242L,243L);
            assertFalse(scope.matches(child));
            w.parents.put(242L,241L);
            w.extra.remove(parent);
            assertFalse(scope.matches(child));
            w.extra.add(reader(241,75,92,"Initial"));
            assertFalse(scope.matches(grandchild));
        }
    }

    @Test void typingEmitsBesideEditorPointerBeforePacedInputAndHotkeyWithoutBoundsGuessesNothing() throws Exception {
        var order = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var events = new java.util.concurrent.CopyOnWriteArrayList<NativePointerOverlay.Event>();
        var sdk = new ScriptedSdk();
        sdk.replies.put("type_text", a -> {
            order.add("type");
            return new ScriptedSdk.Reply(0, "{}", "");
        });
        sdk.replies.put("hotkey", a -> {
            order.add("hotkey");
            return new ScriptedSdk.Reply(0, "{}", "");
        });
        var fake = new FakeWindows();
        try (var backend = backend(sdk, fake)) {
            backend.pointerObserver(e -> {
                events.add(e);
                order.add("pointer:" + e.x() + "," + e.y());
            });
            var rec = taskbarRecord();
            backend.rememberObservationForTest(rec);
            backend.useEntryReaderForTest(rec, "u1", "edit", true, (window, id, allowed) -> {
                var field = new Bounds(120, 150, 180, 30);
                var client = new Bounds(100, 100, 500, 300);
                return Optional.of(new WindowInputController.ControlProbe(field, client, true, false, "", "", true));
            });
            var typeArgs = Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(),
                    "ref", "u1", "action", "type_and_submit", "effect_class", "LOCAL_UI", "text", "hello",
                    "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", ""));
            sdk.replies.put("press_key", a -> new ScriptedSdk.Reply(0, "{}", ""));
            var res = backend.windowInputAction(typeArgs, () -> true, () -> true);
            assertEquals("pointer:308,165", order.getFirst(), () -> "order=" + order + " res=" + res);
            assertTrue(order.indexOf("pointer:308,165") < order.indexOf("type"));
            assertEquals(List.of(new NativePointerOverlay.Event(308, 165, false)), events);

            // Hotkey without editor bounds emits no guessed point (holds previous position).
            events.clear();
            backend.rememberObservationForTest(rec);
            var keyArgs = Map.of("binding_id", rec.bindingId(), "snapshot_id", rec.snapshotId(),
                    "ref", "u1", "action", "hotkey", "effect_class", "LOCAL_UI", "text", "ctrl+l",
                    "permit_id", "inp_" + UUID.randomUUID().toString().replace("-", ""));
            var keyRes = backend.windowInputAction(keyArgs, () -> true, () -> true);
            assertEquals("SENT_UNVERIFIED", keyRes.path("status").asText(), keyRes.toString());
            assertTrue(events.isEmpty(), "hotkey without editor bounds must not guess a point: " + events);
        }
    }

    @Test void revokeAfterFirstScalarKeepsTheConfirmedPrefixWithoutLeakingText() throws Exception {
        var sdk=new ScriptedSdk();
        var live=new java.util.concurrent.atomic.AtomicBoolean(true);
        sdk.replies.put("type_text", a -> {
            assertEquals("🦊", a.path("text").asText());
            live.set(false);
            return new ScriptedSdk.Reply(0,"{}","");
        });
        var backend = new CuaDesktopBackend(new CuaSdkTransport(sdk, List::of), null, () -> true, () -> "t");
        var rec=taskbarRecord();
        backend.rememberObservationForTest(rec);
        var args=Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                "action","type","effect_class","LOCAL_UI","text","🦊never-echo",
                "permit_id","inp_"+"2".repeat(32));
        var out=backend.windowInputAction(args,live::get,()->true);
        assertEquals("UNKNOWN",out.path("status").asText());
        assertEquals("PARTIAL",out.path("typedStatus").asText());
        assertEquals(1,out.at("/interruption/charactersSent").asInt(-1));
        assertTrue(out.at("/interruption/exact").asBoolean());
        assertFalse(out.toString().contains("🦊"));
        assertFalse(out.toString().contains("never-echo"));
        assertEquals(List.of("type_text(pid)"),sdk.calls);
        assertTrue(ToolCatalog.validOutput("window_input_action",out));
    }

    @Test void cancelledSdkDragWithoutHookEvidenceCannotClaimNothingWasSent() throws Exception {
        var sdk = new ScriptedSdk();
        sdk.replies.put("drag", a -> new ScriptedSdk.Reply(5,"","ignored"));
        var backend = backend(sdk, new FakeWindows());
        var rec = new CuaDesktopBackend.WindowRecord(TASKBAR, EXPLORER_PID, 77L, "explorer.exe", "",
                new Bounds(0,1040,1920,40),1,1920,40,1920,40,"win_0000000000000001", "uia_0000000000000001",
                "IMAGE_PIXELS","",Instant.now(),List.of("u1"));
        backend.rememberObservationForTest(rec);
        var args = Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                "action","drag","x","81","y","19","x2","500","y2","31",
                "effect_class","LOCAL_UI","permit_id","inp_"+"3".repeat(32));
        var out=backend.windowInputAction(args,()->true,()->true);
        assertEquals("UNKNOWN",out.path("status").asText());
        assertEquals("unknown",out.path("effectOccurred").asText());
        assertEquals("UNKNOWN",out.at("/interruption/buttonPressed").asText());
        assertEquals("UNKNOWN",out.at("/interruption/buttonReleased").asText());
        assertTrue(ToolCatalog.validOutput("window_input_action",out));
        assertEquals("PERMIT_REPLAYED",backend.windowInputAction(args,()->true,()->true).path("reason").asText());
    }

    @Test void fiveCancelledSdkWritesCountOnlyWholeScalarsAndNeverReplayOrLeakTheDelta() throws Exception {
        for (int i=1;i<=5;i++) {
            final int units=i;
            var sdk=new ScriptedSdk();
            try (var b=new CuaDesktopBackend(new CuaSdkTransport(sdk,List::of),null,()->true,()->"t")) {
                var rec=taskbarRecord();
                b.rememberObservationForTest(rec);
                sdk.replies.put("type_text",a->{
                    if (sdk.calls.size()==1) return new ScriptedSdk.Reply(0,"{}","");
                    for (int j=0;j<units;j++) {
                        b.emissionSignals.packet(true);
                        b.emissionSignals.packet(false);
                    }
                    return new ScriptedSdk.Reply(5,"","never-echo");
                });
                var args=Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                        "action","type","effect_class","LOCAL_UI","text","A🦊never-echo",
                        "permit_id","inp_"+"a".repeat(32));
                var out=b.windowInputAction(args,()->true,()->true);
                assertEquals("UNKNOWN",out.path("status").asText());
                assertEquals("PARTIAL",out.path("typedStatus").asText());
                // A completed first call and an interrupted batch. A lone high surrogate is not a character.
                assertEquals(Math.max(1,units),out.at("/interruption/charactersSent").asInt(-1));
                assertFalse(out.at("/interruption/exact").asBoolean(true),"no quiescent barrier");
                assertFalse(out.toString().contains("never-echo"));
                assertTrue(ToolCatalog.validOutput("window_input_action",out));
                assertEquals("PERMIT_REPLAYED",b.windowInputAction(args,()->true,()->true).path("reason").asText());
                assertEquals(List.of("type_text(pid)","type_text(pid)"),sdk.calls);
            }
        }
    }

    @Test void fiveCancelledSdkDragsReportBothEdgesFromTheLiveOperationOnly() throws Exception {
        for (int i=0;i<5;i++) {
            final boolean release=i!=4;
            var sdk=new ScriptedSdk();
            try(var b=backend(sdk,new FakeWindows())) {
                b.emissionSignals.left(true); // not inside the SDK call
                sdk.replies.put("drag",a->{
                    b.emissionSignals.left(true);
                    if (release) b.emissionSignals.left(false);
                    return new ScriptedSdk.Reply(5,"","interrupted");
                });
                var rec=new CuaDesktopBackend.WindowRecord(TASKBAR,EXPLORER_PID,77L,"explorer.exe","",
                        new Bounds(0,1040,1920,40),1,1920,40,1920,40,"win_0000000000000001","uia_0000000000000001",
                        "IMAGE_PIXELS","",Instant.now(),List.of("u1"));
                b.rememberObservationForTest(rec);
                var args=Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                        "action","drag","x","81","y","19","x2",Integer.toString(500+i),"y2","31",
                        "effect_class","LOCAL_UI","permit_id","inp_"+"3".repeat(32));
                var out=b.windowInputAction(args,()->true,()->true);
                assertEquals("UNKNOWN",out.path("status").asText());
                assertEquals("YES",out.at("/interruption/buttonPressed").asText());
                assertEquals(release?"YES":"UNKNOWN",out.at("/interruption/buttonReleased").asText());
                assertTrue(ToolCatalog.validOutput("window_input_action",out));
                assertEquals("PERMIT_REPLAYED",b.windowInputAction(args,()->true,()->true).path("reason").asText());
                assertEquals(1,sdk.calls.size());
            }
        }
    }

    @Test void visibleProductNameWithAFormatGapStillRequiresThePinnedWindow() throws Exception {
        var sdk = new ScriptedSdk();
        var windows = new ManyWindows();
        windows.extra.add(reader(241, 75, 91, "Draft - Blue\u200B Viewer"));
        windows.extra.add(reader(242, 75, 91, "Draft - Blue Viewer"));
        try (var backend = backend(sdk, windows)) {
            pin(backend, UUID.randomUUID());
            var found = backend.findMatchingWindows("Blue Viewer");
            assertEquals(List.of(241L), found.stream().map(w -> w.path("window_id").asLong()).toList());
            assertTrue(backend.findMatchingWindows("Blue Viewer #242").isEmpty());
            windows.extra.set(0, reader(241, 75, 92, "Draft - Blue\u200B Viewer"));
            assertTrue(backend.findMatchingWindows("Blue Viewer").isEmpty());
            assertTrue(sdk.calls.isEmpty(), "neither a sibling nor a recycled HWND can trigger an SDK fallback");
        }
    }

    @Test void sameTaskReobservesThePinnedRootAfterItsOnlyTitleMatchPassesThePrivacyLimit() throws Exception {
        var sdk = new ScriptedSdk();
        var windows = new ManyWindows();
        String initial = "Blank - Blue Viewer";
        String next = "Public pages and archives for the annual report 2026 - Blue Viewer";
        assertFalse(WindowsUiaInspector.safeTitle(next).contains("Blue Viewer"));
        windows.extra.add(reader(241,75,91, initial));
        try (var backend = backend(sdk, windows)) {
            assertEquals(241L, backend.findMatchingWindows("Blue Viewer").getFirst().path("window_id").asLong());
            pin(backend, UUID.randomUUID(), "Blue Viewer");
            windows.extra.set(0, reader(241,75,91,next));
            windows.extra.add(reader(242,75,91,initial));
            assertEquals(List.of(241L), backend.findMatchingWindows("Blue Viewer").stream()
                    .map(w -> w.path("window_id").asLong()).toList());
            assertTrue(backend.findMatchingWindows("Viewer").isEmpty(), "no new match in the private title tail");
            assertTrue(backend.findMatchingWindows("Blue Viewer #242").isEmpty());
            windows.extra.set(0, reader(241,75,92,next));
            assertTrue(backend.findMatchingWindows("Blue Viewer").isEmpty(), "reused HWND is not a pin");
            windows.extra.remove(0);
            assertTrue(backend.findMatchingWindows("Blue Viewer").isEmpty(), "sibling never becomes the root");
            assertTrue(sdk.calls.isEmpty());
        }
    }

    @Test void editorIdentityRequiresTheExactLiveBindingAndAnEditableReference() {
        var windows=new ManyWindows();
        windows.extra.add(reader(241,75,91,"Initial"));
        try (var backend=backend(new ScriptedSdk(),windows)) {
            var record=new CuaDesktopBackend.WindowRecord(241,75,91,"reader","Initial",
                    new Bounds(0,0,100,80),1,100,80,100,80,FIRST,SID,"UIA_REF","",Instant.now(),List.of("u1","u2"));
            backend.rememberObservationForTest(record);
            backend.rememberControlForTest(record,"u2","22,2");
            backend.useEntryReaderForTest(record,"u1","22,1",false,(w,id,on)->Optional.empty());
            assertEquals("22,1",backend.observedEditorId(FIRST,SID,"u1"));
            assertNull(backend.observedEditorId(FIRST,SID,"u2"));
            assertNull(backend.observedEditorId(FIRST,"uia_0000000000000009","u1"));
            assertNull(backend.observedEditorId("win_0000000000000008",SID,"u1"));
            windows.extra.set(0,reader(241,75,92,"Initial"));
            assertNull(backend.observedEditorId(FIRST,SID,"u1"));
            windows.extra.set(0,reader(241,75,91,"Initial"));
            backend.resetObservationState();
            assertNull(backend.observedEditorId(FIRST,SID,"u1"));
        }
    }

    @Test void publicLinkWhosePointLandsOnAnotherWindowIsNeverDispatched() throws Exception {
        for (var gap:CuaDesktopBackend.RefGap.values()) {
            var sdk=new ScriptedSdk();
            var driver=backend(sdk,new FakeWindows());
            driver.useRefPointResolverForTest((rec,ref,permit)->new CuaDesktopBackend.RefPoint(null,gap));
            var rec=taskbarRecord();
            driver.rememberObservationForTest(rec);
            var args=new java.util.HashMap<>(Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),
                    "action","click","ref","u1","effect_class","LOCAL_UI","link_kind","PUBLIC_READING",
                    "link_policy","PUBLIC_READING","input_policy","ROUTINE","execution_mode","DRIVE",
                    "permit_id","inp_"+UUID.randomUUID().toString().replace("-","")));
            var out=driver.windowInputAction(args,()->true,()->true);
            assertTrue(sdk.calls.isEmpty());
            assertEquals("STALE_TARGET",out.path("status").asText());
            assertEquals("false",out.path("effectOccurred").textValue());
            assertEquals("NONE",out.path("verification").textValue());
            assertTrue(ToolCatalog.validOutput("window_input_action",out));
            assertEquals(gap==CuaDesktopBackend.RefGap.POINT_WINDOW_MISMATCH,
                    "UIA_REF_WINDOW_MISMATCH".equals(out.path("reason").asText()),gap.name());
            assertEquals("UNKNOWN",WindowReaction.receipt(out,"TRACKED").path("transition").asText());
            assertEquals("PERMIT_REPLAYED",driver.windowInputAction(args,()->true,()->true).path("reason").asText());
        }
    }

    @Test void scrollWitnessUsesOneDispatchAndNeverTurnsReceiptIntoSuccess() throws Exception {
        var sdk=new ScriptedSdk();
        var windows=new ManyWindows();
        windows.fg=241;
        windows.extra.add(reader(241,75,91,"Initial"));
        try (var backend=backend(sdk,windows)) {
            var record=new CuaDesktopBackend.WindowRecord(241,75,91,"reader","Initial",
                    new Bounds(0,0,100,80),1,100,80,100,80,FIRST,SID,"UIA_REF","",Instant.now(),List.of("u1"));
            backend.rememberObservationForTest(record);
            backend.rememberControlForTest(record,"u1","control-local");
            var in=Map.of("binding_id",FIRST,"snapshot_id",SID,"ref","u1","action","scroll",
                    "execution_mode","DRIVE","input_policy","ROUTINE","effect_class","LOCAL_UI",
                    "permit_id","inp_"+"a".repeat(32),"text","down","steps","3");
            var witness=ScrollReadback.begin(new WindowReaction(SID,241,75,91,true),5,in,backend::observedRuntimeId);
            assertNotNull(witness);
            var count=new java.util.concurrent.atomic.AtomicInteger();
            backend.useUiaActionForTest((target,id,pattern,value,direction,ok,proof)->{
                assertTrue(ok.getAsBoolean());
                assertSame(witness,proof);
                assertEquals("control-local",id);
                assertEquals("scroll",pattern);
                count.incrementAndGet();
                proof.measure(id,JSON.createObjectNode().put("status","VERIFIED")
                        .put("verticalFrom",3.0).put("verticalTo",91.0));
                return true;
            });
            backend.useRefPointResolverForTest((ignored,ref,permit)->CuaDesktopBackend.RefPoint.at(40,32));
            var out=backend.windowInputAction(in,()->true,()->true,witness);
            assertEquals(1,count.get());
            assertTrue(witness.measured());
            assertEquals("SENT_UNVERIFIED",out.path("status").textValue(),out::toString);
            assertTrue(ToolCatalog.validOutput("window_input_action",out));
            assertFalse(out.has("verticalFrom"));
            assertTrue(sdk.calls.isEmpty());
        }
    }

    @Test void verifiedPointSurvivesScalingOnlyIfAllPossibleLandingPixelsStillHitTheSameControl() throws Exception {
        for (String mode:List.of("center","exposed","covered","coveredAfterRead","otherHit","wrongWindow",
                "timeout","private","coveredOnFallback","normalFallback","revoked","stop","movedWindow")) {
            var sdk=new ScriptedSdk();
            var rec=taskbarRecord();
            var position=new java.util.concurrent.atomic.AtomicReference<>(rec.windowBounds());
            var windows=new FakeWindows() {
                @Override public Optional<Bounds> windowBounds(WindowCandidate candidate) {
                    return Optional.of(position.get());
                }
            };
            var reads=new java.util.concurrent.atomic.AtomicInteger();
            var active=new java.util.concurrent.atomic.AtomicBoolean(true);
            var permit=new java.util.concurrent.atomic.AtomicBoolean(true);
            var sent=new java.util.concurrent.CopyOnWriteArrayList<String>();
            String state=frame(1440,30);
            sdk.replies.put("list_windows",a -> new ScriptedSdk.Reply(0,rows(TASKBAR),""));
            sdk.replies.put("get_window_state",a -> new ScriptedSdk.Reply(0,state,""));
            sdk.replies.put("click",a -> {
                sent.add(a.path("delivery_mode").asText()+":"+a.path("x").asInt()+","+a.path("y").asInt());
                if (mode.endsWith("Fallback") && sent.size()==1)
                    return new ScriptedSdk.Reply(0,"{\"isError\":true,\"content\":[{\"type\":\"text\",\"text\":\"background_unavailable\"}]}","");
                return new ScriptedSdk.Reply(0,"{}","");
            });
            try (var driver=backend(sdk,windows)) {
                driver.rememberObservationForTest(rec);
                driver.rememberControlForTest(rec,"u1","77,12");
                var shown=new java.util.concurrent.CopyOnWriteArrayList<NativePointerOverlay.Event>();
                driver.pointerObserver(shown::add);
                var chosen=new java.awt.Point(960,mode.equals("center") ? 1060 : 1071);
                driver.useHitProbeForTest((window,id,editor,required,on) -> {
                    assertEquals("77,12",id);
                    assertEquals(rec.hwnd(),window.hwnd());
                    int n=reads.incrementAndGet();
                    if (n==1) {
                        assertTrue(required.isEmpty());
                        if ("covered".equals(mode)) return ElementClick.refused(ElementClick.COVERED);
                    } else {
                        assertEquals(chosen,required.getFirst());
                        assertTrue(sdk.calls.contains("get_window_state(pid)"));
                        if ("center".equals(mode)) assertEquals(1,required.size());
                        else assertTrue(required.contains(new java.awt.Point(960,1070)),required.toString());
                        if ("coveredAfterRead".equals(mode) || n==3 && "coveredOnFallback".equals(mode))
                            return ElementClick.refused(ElementClick.COVERED);
                        if ("private".equals(mode)) return ElementClick.refused("PASSWORD_FIELD_VISIBLE");
                        if ("otherHit".equals(mode)) return new ElementClick(new java.awt.Point(961,1071),null,true);
                        if ("wrongWindow".equals(mode)) windows.hit=9999;
                        if ("movedWindow".equals(mode)) position.set(new Bounds(0,1039,1920,40));
                        if ("timeout".equals(mode)) throw new ToolFailure(ToolProtocol.Error.DEADLINE_EXCEEDED);
                        if ("revoked".equals(mode)) permit.set(false);
                        if ("stop".equals(mode)) active.set(false);
                    }
                    return new ElementClick(chosen,null,!"center".equals(mode),n==1 ? "DOCUMENT" : "BROWSER");
                });
                var args=Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                        "action","click","effect_class","LOCAL_UI","text","","permit_id","inp_"+"c".repeat(32));
                var result=driver.windowInputAction(args,permit::get,active::get);
                assertTrue(ToolCatalog.validOutput("window_input_action",result),mode+result);
                boolean success=List.of("center","exposed","normalFallback").contains(mode);
                assertEquals(success ? "BROWSER" : null,result.path("buttonScope").textValue());
                assertEquals(success,"SENT_UNVERIFIED".equals(result.path("status").asText()),mode+result);
                if (!success) {
                    assertEquals("false",result.path("effectOccurred").textValue(),mode);
                    assertEquals("NONE",result.path("verification").textValue(),mode);
                    assertFalse(result.has("targetState") || result.has("linkTransition"));
                }
                if (mode.startsWith("covered")) assertEquals(ElementClick.COVERED,result.path("reason").asText());
                if (mode.equals("covered")) assertTrue(sdk.calls.isEmpty());
                if (sent.isEmpty()) assertTrue(shown.isEmpty(),"no pressed pointer for a rejected hit: "+mode);
                else assertEquals(new NativePointerOverlay.Event(chosen.x,chosen.y,false),shown.getLast());
                assertEquals(mode.endsWith("Fallback")?3:"covered".equals(mode)?1:2,reads.get(),mode);
                assertEquals(switch(mode) {
                    case "center" -> List.of("background:720,15");
                    case "exposed","coveredOnFallback" -> List.of("background:720,23");
                    case "normalFallback" -> List.of("background:720,23","foreground:720,23");
                    default -> List.of();
                },sent,mode+result);
                assertEquals("PERMIT_REPLAYED",driver.windowInputAction(args,()->true,()->true).path("reason").asText());
                var fresh=new java.util.HashMap<>(args);
                fresh.put("permit_id","inp_"+"d".repeat(32));
                assertEquals("BINDING_EXPIRED_OR_STALE",driver.windowInputAction(fresh,()->true,()->true).path("reason").asText());
            }
        }
    }

    @Test void imagePixelClicksAreNeitherShiftedNorReinterpretedAsElementTargets() throws Exception {
        var sdk=new ScriptedSdk();
        var sent=new java.util.concurrent.CopyOnWriteArrayList<String>();
        for (var action:List.of("click","right_click","double_click")) {
            sdk.replies.put(action,a -> {
                sent.add(a.path("x").asInt()+","+a.path("y").asInt());
                return new ScriptedSdk.Reply(0,"{}","");
            });
            try (var driver=backend(sdk,new FakeWindows())) {
                driver.useHitProbeForTest((w,id,control,required,on)->fail("Image coordinates have no UIA target"));
                var rec=new CuaDesktopBackend.WindowRecord(TASKBAR,EXPLORER_PID,77L,"Fixture","",
                        new Bounds(0,1040,1920,40),1,1920,40,1920,40,"win_0000000000000001","img_0000000000000001",
                        "IMAGE_PIXELS","",Instant.now(),List.of("u1"));
                driver.rememberObservationForTest(rec);
                var args=Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1",
                        "action",action,"x","501","y","17","effect_class","LOCAL_UI","permit_id","inp_"+"b".repeat(32));
                assertEquals("SENT_UNVERIFIED",driver.windowInputAction(args,()->true,()->true).path("status").asText());
            }
        }
        assertEquals(List.of("501,17","501,17","501,17"),sent);
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_OUT)
    void mismatchedEntryOnlyLogsACoarseComparisonOfTheBoundField() throws Exception {
        String wanted = "redacted-bound-value";
        var variants = Map.of(
                "", "EMPTY",
                "redacted-bound", "MISSING_SUFFIX",
                "edacted-bound-value", "DIFFERENT",
                wanted + "-private", "EXTRA_SUFFIX",
                "private-" + wanted, "DIFFERENT",
                "redacTed-bound-value", "DIFFERENT");
        var out = System.out;
        for (var variant : variants.entrySet()) {
            var bytes = new ByteArrayOutputStream();
            var calls = new ArrayList<String>();
            JsonNode result;
            try (var sink = new java.io.PrintStream(bytes, true, java.nio.charset.StandardCharsets.UTF_8)) {
                System.setOut(sink);
                result = checkEntry("", false, wanted, variant.getKey(), "", calls, true);
            } finally {
                System.setOut(out);
            }
            String log = bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
            assertEquals("ENTRY_VALUE_MISMATCH", result.path("reason").asText());
            assertEquals("NOT_SENT", result.path("submitStatus").asText());
            assertEquals(List.of("type_text(pid)", "type_text(pid)"), calls);
            assertTrue(log.contains("difference=" + variant.getValue()), variant.getValue());
            assertEquals(variant.getValue(), result.path("entryDifference").textValue());
            assertTrue(log.contains("expectedLength=" + wanted.length() + " observedLength=" + variant.getKey().length()));
            for (String text : List.of("redacted", "edacted", "private-", "-private", "bound-value")) {
                assertFalse(log.contains(text));
                assertFalse(result.toString().contains(text));
            }
        }
    }

    @Test void routineEnterAcceptsOnlyCanonicalFormsAndTrailingLineBreaks() throws Exception {
        String typed="Tiếng Việt";
        for (String visible : List.of(java.text.Normalizer.normalize(typed,java.text.Normalizer.Form.NFD),typed+"\r\n")) {
            var calls=new ArrayList<String>();
            var out=checkEntry("",false,typed,visible,"",calls,true);
            assertEquals("SENT",out.path("submitStatus").textValue());
            assertEquals(List.of("type_text(pid)","type_text(pid)","press_key(pid)"),calls);
            assertFalse(out.has("entryDifference"));
            calls.clear();
            assertEquals("NOT_SENT",checkEntry("",false,typed,visible,"",calls).path("submitStatus").textValue());
            assertFalse(calls.contains("press_key(pid)"));
        }
    }

    @Test void lateFieldSettlesWithoutRetypingAndLostFocusWithholdsEnter() throws Exception {
        for (var early:List.of("","prefix")) {
            var calls = new ArrayList<String>();
            var reads = new java.util.concurrent.atomic.AtomicInteger();
            var accepted=checkEntry("",false,"prefix end",
                    () -> reads.getAndIncrement()==0 ? early : "prefix end","",calls,true);
            assertEquals(2,reads.get());
            assertEquals("SENT",accepted.path("submitStatus").asText());
            assertEquals(List.of("type_text(pid)","type_text(pid)","press_key(pid)"),calls);
        }
        for (String cause:List.of("focus","foreground")) {
            var calls=new ArrayList<String>();
            var lost=checkEntry("",false,"prefix end","prefix end",cause,calls,true);
            assertEquals("FOCUS_LOST",lost.path("entryDifference").asText());
            assertEquals("NOT_SENT",lost.path("submitStatus").asText());
            assertEquals(List.of("type_text(pid)","type_text(pid)"),calls);
        }
    }

    @Test void imageHoverUsesBoundDesktopPointNoCuaInvocationAndNoActivation() throws Exception {
        for (String state : List.of("virtual","background","covered","moved","inactive")) {
            var sdk=new ScriptedSdk();
            var windows=new FakeWindows(){
                @Override public long foregroundHwnd() { return "background".equals(state)?12:TASKBAR; }
                @Override public Optional<Bounds> windowBounds(WindowCandidate target) {
                    return Optional.of(new Bounds("moved".equals(state)?90:0,1040,1920,40));
                }
            };
            if ("covered".equals(state)) windows.hit=8;
            var backend=backend(sdk,windows);
            var r=taskbarRecord();
            var rec=new CuaDesktopBackend.WindowRecord(r.hwnd(),r.pid(),r.processStartEpochMs(),r.app(),r.title(),
                    r.windowBounds(),1,960,20,1920,40,r.bindingId(),r.snapshotId(),"IMAGE_PIXELS","",
                    Instant.now(),List.of("u1"));
            backend.rememberObservationForTest(rec);
            backend.useActivatorForTest((window,active)->{throw new AssertionError("hover cannot activate");});
            var port=new VisualInputFeatureTest.MotionPort(windows.taskbar,new java.awt.Point(16,1050));
            port.afterVirtual=()->port.visible=true;
            backend.hoverPointer(port.pointer);
            var args=port.args(1);
            args.put("x","8");
            args.put("y","5");
            var receipt=backend.windowInputAction(args,()->!"inactive".equals(state),()->true);
            assertTrue(ToolCatalog.validOutput("window_input_action",receipt),receipt::toString);
            assertEquals("virtual".equals(state)?"SENT_UNVERIFIED":"inactive".equals(state)?"CANCELLED":"STALE_TARGET",
                    receipt.path("status").asText(),state+" "+receipt);
            assertEquals("virtual".equals(state),port.events.contains("virtual"),state);
            assertTrue(port.destinations.isEmpty());
            assertTrue(sdk.calls.isEmpty());
            assertEquals("PERMIT_REPLAYED",backend.windowInputAction(args,()->true,()->true).path("reason").asText());
        }
    }

    private static WindowsUiaInspector.Slider position(double value,boolean ad) {
        return new WindowsUiaInspector.Slider("Position",10,110,value,"42,7","horizontal",
                new Bounds(100,1050,1200,20),ad);
    }

    @Test void writableRangeJoinsOnlyItsScopedRefAndKeepsPhysicalGeometryAndRuntimeLocal() {
        var reading=JSON.createObjectNode().put("name","Position").put("min",10).put("max",110)
                .put("value",21).put("runtimeId","42,7").put("orientation","horizontal");
        reading.putArray("box").add(100).add(1050).add(1200).add(20);
        var track=WindowsUiaInspector.Slider.from(reading);
        assertEquals(position(21,false),track);
        var raw=new SnapshotResult(SnapshotState.OK,
                List.of(new RawRef("42,7","slider","Position",List.of("range"))),false,"",null,null,List.of(track));
        var rec=taskbarRecord();
        var view=WindowsUiaInspector.pack(rec.bindingId(),rec.snapshotId(),"Viewer","Media",ShellRole.NONE,
                raw,0,ref -> true).out();
        assertTrue(ToolCatalog.validOutput("uia_snapshot",view),view::toString);
        assertEquals("u1",view.at("/sliders/0/ref").textValue());
        assertEquals("horizontal",view.at("/sliders/0/orientation").textValue());
        assertEquals("range",view.at("/refs/0/p/0").textValue());
        assertFalse(view.toString().matches(".*(42,7|runtimeId|box|1050).*"));
        var hidden=WindowsUiaInspector.pack(rec.bindingId(),rec.snapshotId(),"Viewer","Media",ShellRole.NONE,
                raw,0,ref -> false).out();
        assertFalse(hidden.at("/sliders/0").has("ref"));
        assertTrue(ToolCatalog.validOutput("uia_snapshot",hidden));
        for (var bad:List.of("ref","orientation","x")) {
            var forged=view.deepCopy();
            ((ObjectNode)forged.at("/sliders/0")).put(bad,"u3");
            assertFalse(ToolCatalog.validOutput("uia_snapshot",forged));
        }
        var changed=view.deepCopy();
        ((ObjectNode)changed.at("/refs/0")).put("k","button");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",changed));
    }

    @Test void sliderPointUsesActualMinimumAndStaysInsideBothEdgesIncludingOnAnotherMonitor() {
        var track=position(21,false);
        var vertical=new WindowsUiaInspector.Slider("Gain",-10,40,3,"99","vertical",
                new Bounds(-57,-176,14,200),false);
        assertArrayEquals(new int[]{340,1060},SliderAction.point(track,
                dev.jarvis.shared.protocol.SliderTarget.parse("seconds:1=30")));
        assertArrayEquals(new int[]{1299,1060},SliderAction.point(track,
                dev.jarvis.shared.protocol.SliderTarget.parse("range:1=110")));
        for (var item:Map.of("-10",23,"40",-176,"2.5",-26).entrySet())
            assertArrayEquals(new int[]{-50,item.getValue()},SliderAction.point(vertical,
                    dev.jarvis.shared.protocol.SliderTarget.parse("range:2="+item.getKey())));
        for (String bad:List.of("seconds:1=9","range:1=110.01","range:1=NaN","seconds:1=-5","seconds:9=20"))
            assertNull(SliderAction.point(track,dev.jarvis.shared.protocol.SliderTarget.parse(bad)));
    }

    private static final class SliderBench {
        final ScriptedSdk sdk=new ScriptedSdk();
        final Bounds box=taskbarRecord().windowBounds();
        final FakeWindows windows=new FakeWindows() {
            @Override public Optional<Bounds> windowBounds(WindowCandidate w) { return Optional.of(box); }
        };
        final CuaDesktopBackend backend=backend(sdk,windows);
        final WindowsUiaInspector.Slider track;
        final List<JsonNode> clicks=new java.util.concurrent.CopyOnWriteArrayList<>();
        final java.util.concurrent.atomic.AtomicBoolean live=new java.util.concurrent.atomic.AtomicBoolean(true);
        final Map<String,String> args=new java.util.HashMap<>();
        @FunctionalInterface interface Sample {
            WindowsUiaInspector.Slider read(WindowCandidate window,String id,List<java.awt.Point> points,
                                            java.util.function.BooleanSupplier active) throws Exception;
        }
        void measure(Sample source) {
            backend.useRangeProbeForTest((w,id,points,active) ->
                    SliderAction.Reading.of(source.read(w,id,points,active)));
        }
        SliderBench() throws Exception { this(position(21,false)); }
        SliderBench(WindowsUiaInspector.Slider track) throws Exception {
            this.track=track;
            var rec=new CuaDesktopBackend.WindowRecord(TASKBAR,EXPLORER_PID,77L,windows.taskbar.exePath(),"",box,
                    1.0,1920,40,1920,40,"win_0000000000000001","uia_0000000000000001","UIA_REF","",
                    Instant.now(),List.of("u1"),box,List.of(track));
            backend.rememberObservationForTest(rec);
            backend.rememberControlForTest(rec,"u1",track.runtimeId());
            sdk.replies.put("list_windows",a -> new ScriptedSdk.Reply(0,rows(TASKBAR),""));
            String photo=frame(960,20);
            sdk.replies.put("get_window_state",a -> new ScriptedSdk.Reply(0,photo,""));
            sdk.replies.put("click",a -> { clicks.add(a); return new ScriptedSdk.Reply(0,"{}",""); });
            args.putAll(Map.of("binding_id",rec.bindingId(),"snapshot_id",rec.snapshotId(),"ref","u1","text","",
                    "action","click","effect_class","LOCAL_UI","execution_mode","DRIVE","input_policy","ROUTINE",
                    "range_target","seconds:1=30","permit_id","inp_"+UUID.randomUUID().toString().replace("-","")));
        }
        JsonNode send() throws Exception {
            return backend.windowInputAction(args,live::get,live::get);
        }
    }

    @Test void trackClickIsOnlyBackgroundVerifiesTheActualSdkLandingAndReadsTheSameTrackAfterwards() throws Exception {
        for (double value:new double[]{28,32,32.001,-1}) {
            var b=new SliderBench();
            var reads=new java.util.concurrent.atomic.AtomicInteger();
            b.measure((w,id,points,active) -> {
                assertEquals("42,7",id);
                if (reads.incrementAndGet()==1) {
                    assertTrue(b.clicks.isEmpty());
                    assertEquals(List.of(new java.awt.Point(340,1060)),points);
                    return b.track;
                }
                assertEquals(1,b.clicks.size());
                assertTrue(points.isEmpty());
                return value<0 ? null : position(value,false);
            });
            var result=b.send();
            assertEquals(1,b.clicks.size(),result::toString);
            assertEquals("background",b.clicks.getFirst().path("delivery_mode").asText());
            assertEquals(170,b.clicks.getFirst().path("x").intValue());
            assertEquals(10,b.clicks.getFirst().path("y").intValue());
            assertEquals(2,reads.get());
            assertEquals("SENT_UNVERIFIED",result.path("status").asText());
            assertEquals(value<0 ? "UNKNOWN" : value<=32 ? "IN_TOLERANCE" : "OUTSIDE_TOLERANCE",
                    result.at("/rangeReadback/state").textValue());
            assertTrue(ToolCatalog.validOutput("window_input_action",result),result::toString);
            b.send();
            assertEquals(1,b.clicks.size());
        }
    }

    @Test void noBlindClickOnHiddenMovedCoveredAdStoppedOrAmbiguousSliderAndNoForegroundFallback() throws Exception {
        for (String reason:List.of("hidden","moved","ad","stop","wrong","missing","reached","covered","unavailable")) {
            var b=new SliderBench();
            if ("missing".equals(reason)) b.args.remove("range_target");
            if ("wrong".equals(reason)) b.args.put("range_target","seconds:2=25");
            if ("covered".equals(reason)) b.windows.hit=8;
            b.measure((w,id,points,active) -> {
                if ("stop".equals(reason)) b.live.set(false);
                if ("hidden".equals(reason)) return null;
                if ("moved".equals(reason)) return new WindowsUiaInspector.Slider("Position",10,110,21,
                        "42,7","horizontal",new Bounds(101,1050,1200,20),false);
                return position("reached".equals(reason) ? 31 : 21,"ad".equals(reason));
            });
            if ("unavailable".equals(reason)) b.sdk.replies.put("click",a -> {
                b.clicks.add(a);
                return new ScriptedSdk.Reply(0,JSON.createObjectNode().put("isError",true)
                        .set("content",JSON.createArrayNode().add(JSON.createObjectNode().put("type","text")
                            .put("text","background_unavailable: this window takes no background input; nothing was sent"))).toString(),"");
            });
            var result=b.send();
            assertEquals("unavailable".equals(reason)?1:0,b.clicks.size(),reason);
            assertTrue(b.clicks.stream().allMatch(a -> "background".equals(a.path("delivery_mode").asText())));
            assertFalse(b.sdk.calls.stream().anyMatch(s -> s.startsWith("drag") || s.startsWith("press_key")));
            assertFalse(result.has("rangeReadback"));
            if ("ad".equals(reason)) assertEquals("AD_PLAYING",result.path("reason").asText());
        }
    }

    @Test void aMeasuredKeySamplesTheSameLiveTrackBeforeAndAfterAndIdsNeverLeaveTheDevice() throws Exception {
        for (String result:List.of("NO_EFFECT","CHANGED","hidden","moved","ad","different","stopped")) {
            var b=new SliderBench();
            b.args.put("action","hotkey");
            b.args.put("text","right");
            b.args.put("range_target","seconds:1=25");
            var samples=new java.util.concurrent.atomic.AtomicInteger();
            b.measure((w,id,points,active) -> {
                assertEquals(b.track.runtimeId(),id);
                if (samples.getAndIncrement()==0) {
                    assertFalse(b.sdk.calls.contains("press_key(pid)"));
                    return position(20,false);
                }
                assertTrue(b.sdk.calls.contains("press_key(pid)"));
                return switch(result) {
                    case "hidden" -> null;
                    case "moved" -> new WindowsUiaInspector.Slider("Position",10,110,20,id,
                            "horizontal",new Bounds(100,1050,1199,20),false);
                    case "ad" -> position(20,true);
                    case "different" -> new WindowsUiaInspector.Slider("Position",10,110,20,"other",
                            "horizontal",b.track.box(),false);
                    case "CHANGED" -> position(25,false);
                    default -> position(20,false);
                };
            });
            if ("stopped".equals(result)) b.sdk.replies.put("press_key",a -> {
                b.live.set(false);
                return new ScriptedSdk.Reply(0,"{}","");
            });
            var out=b.send();
            assertTrue(ToolCatalog.validOutput("window_input_action",out),out::toString);
            assertEquals(1,b.sdk.calls.stream().filter("press_key(pid)"::equals).count());
            if ("stopped".equals(result)) {
                assertEquals(1,samples.get());
                assertFalse(out.at("/rangeReadback/state").asText().equals("NO_EFFECT"));
                continue;
            }
            assertEquals(2,samples.get());
            var proof=out.path("rangeReadback");
            assertFalse(out.toString().contains(b.track.runtimeId()));
            if ("NO_EFFECT".equals(result) || "CHANGED".equals(result)) {
                assertEquals(result,proof.path("state").textValue());
                assertEquals(20,proof.path("before").asDouble()); // observation said 21
                assertEquals("NO_EFFECT".equals(result)?20:25,proof.path("after").asDouble());
                var forged=((ObjectNode)out).deepCopy();
                ((ObjectNode)forged.path("rangeReadback")).put("state","NO_EFFECT".equals(result)?"CHANGED":"NO_EFFECT");
                assertFalse(ToolCatalog.validOutput("window_input_action",forged));
            } else {
                assertEquals("UNKNOWN",proof.path("state").textValue());
                assertFalse(proof.has("after"));
            }
        }
    }

    @Test void noEffectBlocksOnlyTheSameShortcutAtTheSameMeasuredStateAndFocusInThisTask() throws Exception {
        var b=new SliderBench();
        b.args.put("action","hotkey");
        b.args.put("text","right");
        b.args.put("range_target","seconds:1=25");
        var sample=new java.util.concurrent.atomic.AtomicReference<>(b.track);
        b.measure((w,id,points,active) -> sample.get());
        assertEquals("NO_EFFECT",b.send().at("/rangeReadback/state").textValue());
        b.args.remove("range_target");
        for (int i=0;i<5;i++) {
            String token="%016x".formatted(10+i);
            var rec=new CuaDesktopBackend.WindowRecord(TASKBAR,EXPLORER_PID,77L,b.windows.taskbar.exePath(),"",b.box,
                    1.0,1920,40,1920,40,"win_"+token,"uia_"+token,"UIA_REF","",Instant.now(),List.of("u9"),
                    b.box,List.of(b.track));
            if (i==2) sample.set(position(22,false));
            if (i==3) sample.set(new WindowsUiaInspector.Slider("Position",10,110,21,"42,7","horizontal",
                    b.track.box(),false,"new-focus"));
            if (i==4) {
                b.backend.resetObservationState();
                sample.set(b.track);
            }
            b.backend.rememberObservationForTest(rec);
            b.backend.rememberControlForTest(rec,"u9",b.track.runtimeId());
            b.args.put("ref","u9");
            b.args.put("binding_id",rec.bindingId());
            b.args.put("snapshot_id",rec.snapshotId());
            b.args.put("permit_id","inp_"+"%032x".formatted(i));
            b.args.put("text",i==1 ? "left" : "vk_0x27");
            var out=b.send();
            if (i==0) {
                assertEquals("false",out.path("effectOccurred").textValue());
                assertEquals("NO_EFFECT",out.path("reason").textValue());
            } else assertEquals("SENT_UNVERIFIED",out.path("status").textValue(),out::toString);
            assertEquals(i+1,b.sdk.calls.stream().filter("press_key(pid)"::equals).count());
        }
    }

    @Test void unmeasuredShortcutNeverInfersFailureFromNearbyRangesAndHiddenBeforeIsNotSent() throws Exception {
        for (String key:List.of("ctrl+f","right")) {
            var b=new SliderBench();
            b.args.put("action","hotkey");
            b.args.put("text",key);
            b.args.remove("range_target");
            b.measure((w,id,points,active) -> {
                assertNotEquals("ctrl+f",key);
                return null;
            });
            var result=b.send();
            if ("ctrl+f".equals(key)) {
                assertTrue(b.sdk.calls.contains("hotkey(pid)"));
                assertFalse(result.has("rangeReadback"));
            } else {
                assertFalse(b.sdk.calls.contains("press_key(pid)"));
                assertEquals("SLIDER_HIDDEN_OR_CHANGED",result.path("reason").textValue());
                assertEquals("false",result.path("effectOccurred").textValue());
            }
        }
    }

    @Test void timeTrackTwentyFiveMinutesToTwoTenUsesTheSdkFrameAt125And150Percent() throws Exception {
        var slider=new WindowsUiaInspector.Slider("Position",0,1500,0,"42,7","horizontal",
                new Bounds(100,1050,1200,20),false);
        assertArrayEquals(new int[]{204,1060},SliderAction.point(slider,
                dev.jarvis.shared.protocol.SliderTarget.parse("seconds:1=130")));
        for (int[] pixels:List.of(new int[]{1536,32},new int[]{1280,27})) {
            var b=new SliderBench(slider);
            var photo=frame(pixels[0],pixels[1]);
            b.sdk.replies.put("get_window_state",a -> new ScriptedSdk.Reply(0,photo,""));
            b.args.put("range_target","seconds:1=130");
            b.measure((w,id,points,active) -> {
                if (!points.isEmpty()) {
                    assertTrue(b.clicks.isEmpty());
                    assertEquals(new java.awt.Point(204,1060),points.getFirst());
                    assertTrue(points.stream().allMatch(p->p.x>=202 && p.x<=205 && p.y>=1058 && p.y<=1061));
                    return slider;
                }
                return new WindowsUiaInspector.Slider("Position",0,1500,131,id,"horizontal",slider.box(),false);
            });
            var result=b.send();
            assertEquals("IN_TOLERANCE",result.at("/rangeReadback/state").asText(),result::toString);
            assertEquals(1,b.clicks.size());
            assertEquals(204*pixels[0]/1920,b.clicks.getFirst().path("x").asInt());
            assertEquals(20*pixels[1]/40,b.clicks.getFirst().path("y").asInt());
            assertEquals("background",b.clicks.getFirst().path("delivery_mode").asText());
        }
    }

    @Test void keyBlockedIfTrackMovedTooFarBetweenPlanAndDispatch() throws Exception {
        var b=new SliderBench();
        b.args.put("action","hotkey");
        b.args.put("text","right");
        b.args.put("range_target","seconds:1=50");
        b.measure((w,id,points,active) -> position(19,false));
        assertEquals("LONG_SEEK_REQUIRES_TRACK",b.send().path("reason").textValue());
        assertFalse(b.sdk.calls.contains("press_key(pid)"));
    }

    @Test void partialOverlayRefusesOnlyTheRequestedPointWithoutHidingTheReasonOrSendingInput() throws Exception {
        for (String code:List.of("OCCLUDED","UNVERIFIED","MOVED","HIDDEN","", "OCCLUDED extra","PRIVATE")) {
            var b=new SliderBench();
            b.backend.useRangeProbeForTest((w,id,points,active) -> {
                assertEquals(List.of(new java.awt.Point(340,1060)),points);
                return SliderAction.decode(new WindowsUiaInspector.PowerShellUiaBackend.ScriptOutput(
                        code.equals("PRIVATE") ? 0 : 3,code),true);
            });
            var result=b.send();
            assertTrue(b.clicks.isEmpty(),code);
            assertFalse(result.has("rangeReadback"));
            assertTrue(ToolCatalog.validOutput("window_input_action",result),result::toString);
            assertEquals("false",result.path("effectOccurred").asText());
            assertEquals("OCCLUDED".equals(code),dev.jarvis.shared.protocol.WindowTransition.occluded(result),code);
            if ("PRIVATE".equals(code)) assertEquals("PRIVATE",result.path("status").asText());
            if (!code.equals("OCCLUDED")) assertFalse(result.toString().contains("OCCLUDED"));
        }
    }

    @Test void unknownLandingAndReadbackNeverConsumeAnOcclusionHintAsEvidenceOfAControl() throws Exception {
        for (int rc:List.of(0,2,3,5)) for (boolean requested:List.of(false,true)) {
            var row=SliderAction.decode(
                    new WindowsUiaInspector.PowerShellUiaBackend.ScriptOutput(rc,"OCCLUDED"),requested);
            assertNull(row.value());
            assertEquals(rc==3 && requested,ElementClick.COVERED.equals(row.refusal()));
        }
        var b=new SliderBench();
        b.backend.useRangeProbeForTest((w,id,points,active) -> points.isEmpty()
                ? SliderAction.decode(new WindowsUiaInspector.PowerShellUiaBackend.ScriptOutput(3,"OCCLUDED"),false)
                : SliderAction.Reading.of(b.track));
        var result=b.send();
        assertEquals(1,b.clicks.size());
        assertEquals("UNKNOWN",result.at("/rangeReadback/state").asText());
        assertFalse(dev.jarvis.shared.protocol.WindowTransition.occluded(result));
    }

    @Test void rangeDiagnosticsDistinguishControlChangesWithoutTreatingProgressAsIdentityDrift() {
        var t=position(21,false);
        assertNull(SliderAction.difference(t,position(46,false)));
        assertEquals(SliderAction.Gap.EMPTY_SAMPLE,SliderAction.difference(t,null));
        assertEquals(SliderAction.Gap.INVALID_RANGE,SliderAction.difference(t,
                new WindowsUiaInspector.Slider("Position",10,110,21)));
        assertEquals(SliderAction.Gap.REF_CHANGED,SliderAction.difference(t,
                new WindowsUiaInspector.Slider(t.name(),10,110,21,"42,8","horizontal",t.box(),false)));
        assertEquals(SliderAction.Gap.LABEL_CHANGED,SliderAction.difference(t,
                new WindowsUiaInspector.Slider("new label",10,110,21,"42,7","horizontal",t.box(),false)));
        assertEquals(SliderAction.Gap.AXIS_CHANGED,SliderAction.difference(t,
                new WindowsUiaInspector.Slider(t.name(),10,110,21,"42,7","vertical",t.box(),false)));
        assertEquals(SliderAction.Gap.TRACK_BOUNDS,SliderAction.difference(t,
                new WindowsUiaInspector.Slider(t.name(),10,110,21,"42,7","horizontal",new Bounds(101,1050,1200,20),false)));
        assertEquals(SliderAction.Gap.LIMITS_CHANGED,SliderAction.difference(t,
                new WindowsUiaInspector.Slider(t.name(),10,120,21,"42,7","horizontal",t.box(),false)));
    }

    @Test void failedProbeNeverLeaksItsMessageOrConvertsUnverifiedInputToAMiss() throws Exception {
        for (boolean before:List.of(true,false)) {
            var b=new SliderBench();
            b.measure((w,id,points,active)-> {
                if (before || points.isEmpty()) throw new java.io.IOException("synthetic-private-label");
                return b.track;
            });
            var r=b.send();
            assertEquals(before?0:1,b.clicks.size());
            assertTrue(ToolCatalog.validOutput("window_input_action",r));
            assertFalse(r.toString().contains("synthetic-private-label"));
            if (before) {
                assertEquals("false",r.path("effectOccurred").asText());
                assertEquals("SLIDER_HIDDEN_OR_CHANGED",r.path("reason").asText());
            } else assertEquals("UNKNOWN",r.at("/rangeReadback/state").asText());
        }
    }
}
