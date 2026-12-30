package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinDef.HWND;
import dev.jarvis.agent.tools.BrowserWindowActivator.NativeWindows;
import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Evidence-based desktop window selection and structured Windows UI Automation (Phase 9).
 * Never uses mouse/keyboard injection; binds actions to (HWND, PID, processStartEpochMs)
 * with foreground/TTL verification and excludes paired browsers and password surfaces.
 */
final class WindowsUiaInspector {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Duration BINDING_TTL = Duration.ofSeconds(180);
    private static final int MAX_BINDINGS = 48;
    private static final int MAX_REFS = 4096;
    private static final int MAX_CANDIDATES = 6;
    private static final SecureRandom RANDOM = new SecureRandom();

    static final Set<String> PROTECTED_EXES = Set.of(
            "dwm.exe", "winlogon.exe", "csrss.exe", "lsass.exe", "services.exe",
            "svchost.exe");

    static final Map<String, Set<String>> APP_ALIASES = Map.ofEntries(
            Map.entry("calculator", Set.of("calculatorapp", "calc")),
            Map.entry("calc", Set.of("calculatorapp", "calc")),
            Map.entry("máy tính", Set.of("calculatorapp", "calc")),
            Map.entry("notepad", Set.of("notepad")),
            Map.entry("word", Set.of("winword")),
            Map.entry("excel", Set.of("excel")),
            Map.entry("powerpoint", Set.of("powerpnt")),
            Map.entry("explorer", Set.of("explorer")),
            Map.entry("file explorer", Set.of("explorer")),
            Map.entry("brave", Set.of("brave")),
            Map.entry("chrome", Set.of("chrome")),
            Map.entry("edge", Set.of("msedge")),
            Map.entry("firefox", Set.of("firefox")),
            Map.entry("vscode", Set.of("code")),
            Map.entry("visual studio code", Set.of("code")),
            Map.entry("settings", Set.of("systemsettings")),
            Map.entry("paint", Set.of("mspaint")),
            Map.entry("task manager", Set.of("taskmgr")));

    private static final Set<String> ALLOWED_KINDS = Set.of(
            "button", "tab", "checkbox", "menuitem", "listitem", "treeitem", "radio", "link", "edit", "combo", "document", "slider");
    private static final Set<String> ALLOWED_PATTERNS = Set.of("invoke", "select", "toggle", "value", "scroll");

    record WindowCandidate(
            long hwnd,
            int pid,
            long processStartEpochMs,
            String exePath,
            String title,
            boolean visible,
            boolean iconic,
            boolean toolWindow,
            boolean owned,
            boolean elevated) {}

    record RawRef(String runtimeId,String kind,String name,List<String> patterns,boolean focused,String consequence,String containerId,
                  Double horizontalScrollPercent, Double verticalScrollPercent, Boolean toggled, Boolean selected, boolean noBounds, Boolean expanded, boolean inDocument) {
        RawRef(String runtimeId,String kind,String name,List<String> patterns,boolean focused,String consequence,String containerId,
               Double horizontalScrollPercent,Double verticalScrollPercent,Boolean toggled,Boolean selected) {
            this(runtimeId,kind,name,patterns,focused,consequence,containerId,horizontalScrollPercent,verticalScrollPercent,
                    toggled,selected,false,null,false);
        }
        RawRef(String runtimeId,String kind,String name,List<String> patterns,boolean focused,String consequence,String containerId,
               Double horizontalScrollPercent,Double verticalScrollPercent) {
            this(runtimeId,kind,name,patterns,focused,consequence,containerId,horizontalScrollPercent,verticalScrollPercent,null,null);
        }
        RawRef(String runtimeId,String kind,String name,List<String> patterns,boolean focused,String consequence,String containerId) {
            this(runtimeId,kind,name,patterns,focused,consequence,containerId,null,null);
        }
        RawRef(String runtimeId,String kind,String name,List<String> patterns){this(runtimeId,kind,name,patterns,false,"","");}
        RawRef(String runtimeId,String kind,String name,List<String> patterns,boolean focused){this(runtimeId,kind,name,patterns,focused,"","");}
        RawRef(String runtimeId,String kind,String name,List<String> patterns,boolean focused,String consequence){this(runtimeId,kind,name,patterns,focused,consequence,"");}
    }

    enum SnapshotState { OK, PRIVATE, ELEVATED, STALE }

    // Local, opt-in, observation-scoped evidence. The normal UIA packer never projects this field.
    record LocalCitation(String address) {
        @Override public String toString() { return "[local citation]"; }
    }

    record Slider(String name, double min, double max, double value,
                  String runtimeId, String orientation, WindowLayout.Bounds box, boolean adPlaying, String focusedId) {
        Slider(String name,double min,double max,double value,String id,String axis,WindowLayout.Bounds box,boolean ad) {
            this(name,min,max,value,id,axis,box,ad,"");
        }
        Slider(String name,double min,double max,double value) {
            this(name,min,max,value,null,null,null,false);
        }
        boolean track() { return runtimeId!=null && orientation!=null && box!=null; }

        static Slider from(JsonNode row) {
            if (!ToolCatalog.validSliderRange(row)) return null;
            String label=ToolCatalog.shortPrivateLabel(row.path("name").asText(""));
            String id=row.path("runtimeId").textValue();
            String axis=row.path("orientation").asText("");
            var box=ElementClick.bounds(row.path("box"));
            boolean track=id!=null && !id.isBlank() && id.length()<=256 && box!=null
                    && ("horizontal".equals(axis) && box.width()>1 || "vertical".equals(axis) && box.height()>1);
            return new Slider(label,row.path("min").asDouble(),row.path("max").asDouble(),
                    row.path("value").asDouble(),track?id:null,track?axis:null,track?box:null,
                    row.path("adPlaying").asBoolean(),row.path("focusedId").asText(""));
        }
        @Override public String toString() { return "[slider reading]"; }
    }

    static List<Slider> sliderReadings(JsonNode root) {
        if (root.path("private").asBoolean() || !root.path("sliders").isArray()) return List.of();
        var readings = new ArrayList<Slider>();
        for (JsonNode row : root.path("sliders")) {
            var slider=Slider.from(row);
            if (slider!=null) readings.add(slider);
            if (readings.size() == 8) break;
        }
        return List.copyOf(readings);
    }

    record SnapshotResult(SnapshotState state, List<RawRef> refs, boolean truncated, String consequence,
                          String pageHostHash, LocalCitation citation, List<Slider> sliders, DocumentSafety.Page page) {
        SnapshotResult(SnapshotState state, List<RawRef> refs, boolean truncated, String consequence,
                       String pageHostHash, LocalCitation citation, List<Slider> sliders) {
            this(state,refs,truncated,consequence,pageHostHash,citation,sliders,null);
        }
        SnapshotResult { sliders = List.copyOf(sliders); }
        SnapshotResult(SnapshotState state, List<RawRef> refs, boolean truncated, String consequence, String pageHostHash, LocalCitation citation) {
            this(state, refs, truncated, consequence, pageHostHash, citation, List.of());
        }
        SnapshotResult(SnapshotState state, List<RawRef> refs, boolean truncated, String consequence, String pageHostHash) {
            this(state, refs, truncated, consequence, pageHostHash, null);
        }
        SnapshotResult(SnapshotState state, List<RawRef> refs, boolean truncated, String consequence) {
            this(state, refs, truncated, consequence, null);
        }
        SnapshotResult(SnapshotState state, List<RawRef> refs, boolean truncated){this(state,refs,truncated,"");}
    }

    /** A direct navigation pins subsequent input to the observed document host. */
    static ObjectNode domainRefusal(Map<String,String> args, SnapshotResult read) {
        String status = "TARGET_MISMATCH", reason = "BROWSER_DOMAIN_UNVERIFIED";
        if (read != null && read.state() == SnapshotState.PRIVATE) {
            status = "PRIVATE";
            reason = "PRIVATE_SURFACE";
        } else if (read != null && read.state() == SnapshotState.ELEVATED) {
            status = "UAC_SECURE_DESKTOP";
            reason = "ELEVATED_WINDOW";
        } else if (read!=null && read.state()==SnapshotState.OK && DocumentSafety.denial(args,read.page())!=null) {
            reason=DocumentSafety.denial(args,read.page());
        } else if (read != null && read.state() == SnapshotState.OK
                && dev.jarvis.shared.protocol.LargePayloadProtocol.validSha256(read.pageHostHash())) {
            if (read.pageHostHash().equals(args.get("expected_host_hash"))) return null;
            reason = "BROWSER_DOMAIN_CHANGED";
        }
        return WindowsTools.JSON.objectNode().put("status", status)
                .put("bindingId", args.getOrDefault("binding_id","")).put("snapshotId", args.getOrDefault("snapshot_id",""))
                .put("ref", args.getOrDefault("ref","")).put("action", args.getOrDefault("action",""))
                .put("effectClass", args.getOrDefault("effect_class","")).put("effectOccurred","false")
                .put("verification","NONE").put("reason",reason);
    }

    ObjectNode beforeBrowserInput(Map<String,String> args, BooleanSupplier active) throws Exception {
        String bid = args.get("binding_id"), sid = args.get("snapshot_id");
        if (!active.getAsBoolean() || !unlocked.getAsBoolean()) return domainRefusal(args, null);
        var target = args.containsKey("x") && args.containsKey("y")
                ? visualTarget(bid, sid, Integer.parseInt(args.get("x")), Integer.parseInt(args.get("y")))
                        .map(VisualTarget::window).orElse(null)
                : resolveWindowForAnnotate(bid, sid).window();
        if (target == null || !windowScope.test(target)) return domainRefusal(args, null);
        // The normal input controller must still revalidate binding, focus, hit test and permit.
        return domainRefusal(args, backend.readSnapshotPage(target,0,1,active));
    }

    enum InvokeState { VERIFIED, UNVERIFIED, PRIVATE, ELEVATED, STALE }

    enum ShellRole { START_OR_SEARCH, TASKBAR, DESKTOP, NONE }

    interface WindowSource {
        List<WindowCandidate> listTopLevelWindows();
        Optional<WindowCandidate> findWindow(long hwnd);
        long foregroundHwnd();
        default boolean destroyed(long handle) { return false; }
        default boolean ownedModal(long owner,long foreground,int pid) { return false; }
        /** One native owner or parent edge. An unknown relation is never inferred from titles. */
        default long ownerOrParent(long handle) { return 0; }
        default ShellRole desktopShellRole(WindowCandidate candidate) { return ShellRole.NONE; }
        default ShellRole desktopShellIdentity(WindowCandidate candidate){return desktopShellRole(candidate);}
        default long windowAtPoint(int x,int y){return 0;}
        default Optional<WindowLayout.Bounds> windowBounds(WindowCandidate window){return Optional.empty();}
        default Optional<WindowCandidate> desktopWindow(){return listTopLevelWindows().stream().filter(w->desktopShellIdentity(w)==ShellRole.DESKTOP).findFirst();}
        /** Lets the Owner click the Orb without it taking the foreground, until the returned action runs. */
        default Runnable keepOrbInactive(){return ()->{};}
        /** Executables of other processes that own visible child windows (a packaged app inside its frame host). */
        default List<String> hostedExePaths(WindowCandidate window){return List.of();}
    }

    interface UiaBackend {
        default SnapshotResult readSnapshotPage(WindowCandidate target,int offset,int limit,BooleanSupplier permit)throws Exception{
            var all=readSnapshot(target,permit);if(all==null||all.refs()==null)return all;
            int begin=Math.min(offset,all.refs().size()),end=Math.min(all.refs().size(),begin+limit);
            return new SnapshotResult(all.state(),List.copyOf(all.refs().subList(begin,end)),all.truncated()||end<all.refs().size(),all.consequence(),all.pageHostHash(),null,all.sliders());
        }
        SnapshotResult readSnapshot(WindowCandidate target, BooleanSupplier permit) throws Exception;
        InvokeState invoke(WindowCandidate target, String runtimeId, String pattern, BooleanSupplier permit) throws Exception;
        default InvokeState invokeWithParams(
                WindowCandidate target, String runtimeId, String pattern, String value, String direction, BooleanSupplier permit) throws Exception {
            return invoke(target, runtimeId, pattern, permit);
        }
    }

    record ResolvedControl(
            String bindingId,
            String snapshotId,
            String ref,
            String runtimeId,
            String kind,
            Set<String> patterns,
            WindowCandidate window,String name) {
        ResolvedControl(String bindingId,String snapshotId,String ref,String runtimeId,String kind,Set<String> patterns,WindowCandidate window){this(bindingId,snapshotId,ref,runtimeId,kind,patterns,window,"");}
    }

    record RefTarget(String runtimeId, String kind, Set<String> patterns,String name) {}

    private record Binding(
            String bindingId,
            String snapshotId,
            long hwnd,
            int pid,
            long processStartEpochMs,
            String exePath,
            Map<String, RefTarget> refs,
            Instant expiresAt) {}

    private volatile java.util.function.BiPredicate<WindowCandidate,RawRef> refScope=(w,r)->true;
    void restrictRefs(java.util.function.BiPredicate<WindowCandidate,RawRef> scope){refScope=java.util.Objects.requireNonNull(scope);invalidateAll();}
    private volatile ExistingWindowScope.Filter windowScope = new ExistingWindowScope.Filter(w -> true, null);
    void restrictWindows(java.util.function.Predicate<WindowCandidate> scope) {
        restrictWindows(new ExistingWindowScope.Filter(scope, null));
    }
    void restrictWindows(ExistingWindowScope.Filter scope){windowScope=java.util.Objects.requireNonNull(scope);invalidateAll();}
    private final WindowSource windowSource;
    WindowSource reactionSource() { return windowSource; }
    private final UiaBackend backend;
    private final BooleanSupplier unlocked;
    private final Supplier<List<String>> pairedBrowsers;
    private final Clock clock;
    private final long ownPid;
    record VisualTarget(WindowCandidate window,java.awt.Point point,WindowLayout.Bounds scope){}
    record VisualScope(Map<Long,WindowCandidate> windows,Map<Long,WindowLayout.Bounds> geometry){}
    private record VisualObservation(String snapshot,VisionMapping mapping,VisualScope scope,Instant expires){}
    VisualScope observeVisualScope(WindowCandidate target,boolean desktop){
        var windows=new LinkedHashMap<Long,WindowCandidate>();var geometry=new LinkedHashMap<Long,WindowLayout.Bounds>();
        for(var w:desktop?discoveryWindows():List.of(target)){
            if(w==null||!windowScope.test(w)||!w.visible()||w.elevated()||NexaProcessIdentity.protectedProcess(w,ownPid))continue;
            windowSource.windowBounds(w).ifPresent(bounds->{windows.put(w.hwnd(),w);geometry.put(w.hwnd(),bounds);});
        }
        return new VisualScope(Map.copyOf(windows),Map.copyOf(geometry));
    }
    private final ConcurrentHashMap<String,VisualObservation> visualBindings=new ConcurrentHashMap<>();
    JsonNode bindVisual(WindowCandidate target,VisionMapping mapping,boolean desktop){return bindVisual(target,mapping,observeVisualScope(target,desktop));}
    JsonNode bindVisual(WindowCandidate target,VisionMapping mapping,VisualScope scope){
        if(mapping==null||!mapping.valid(mapping.content(),mapping.imageWidth(),mapping.imageHeight()))throw new IllegalArgumentException("VISUAL_MAPPING_REQUIRED");
        visualBindings.entrySet().removeIf(e->!e.getValue().expires().isAfter(clock.instant()));
        while (visualBindings.size() >= MAX_BINDINGS) {
            String oldest = visualBindings.entrySet().stream()
                    .min(java.util.Comparator.comparing(e -> e.getValue().expires()))
                    .map(Map.Entry::getKey)
                    .orElse(null);
            if (oldest == null) break;
            visualBindings.remove(oldest);
        }
        String bid="win_"+randomHex(8),sid="uia_"+randomHex(8);
        visualBindings.put(bid,new VisualObservation(sid,mapping,scope,clock.instant().plus(BINDING_TTL)));
        return WindowsTools.JSON.objectNode().put("bindingId",bid).put("snapshotId",sid).put("ref","u1").put("coordinateSpace","IMAGE_PIXELS");
    }
    Optional<VisualTarget> visualTarget(String bid,String sid,int x,int y){
        var o=visualBindings.get(bid);if(o==null||!o.snapshot().equals(sid)||!o.expires().isAfter(clock.instant())||!unlocked.getAsBoolean())return Optional.empty();
        var m=o.mapping();var active=m.active();if(x<active.left()||y<active.top()||x>=active.left()+active.width()||y>=active.top()+active.height())return Optional.empty();
        int px=(int)Math.floor(m.content().left()+(m.crop().left()+(x-active.left())*(double)m.crop().width()/active.width())*m.content().width()/m.logicalWidth());
        int py=(int)Math.floor(m.content().top()+(m.crop().top()+(y-active.top())*(double)m.crop().height()/active.height())*m.content().height()/m.logicalHeight());
        long root=windowSource.windowAtPoint(px,py);var before=o.scope().windows().get(root);var live=windowSource.findWindow(root).orElse(null);
        if(before==null||live==null||!windowSource.windowBounds(live).equals(Optional.ofNullable(o.scope().geometry().get(root)))||!windowScope.test(live)||!live.visible()||live.elevated()||live.pid()!=before.pid()||live.processStartEpochMs()!=before.processStartEpochMs()||!sameExe(live.exePath(),before.exePath()))return Optional.empty();
        return Optional.of(new VisualTarget(live,new java.awt.Point(px,py),m.content()));
    }
    private final ConcurrentHashMap<String, Binding> bindings = new ConcurrentHashMap<>();

    WindowsUiaInspector(Supplier<List<String>> pairedBrowsers) {
        this(new Win32WindowSource(new BrowserWindowActivator.Win32NativeWindows()),
                new PowerShellUiaBackend(),
                WindowsDesktop::unlocked,
                pairedBrowsers,
                Clock.systemUTC(),
                ProcessHandle.current().pid());
    }

    WindowsUiaInspector(
            WindowSource windowSource,
            UiaBackend backend,
            BooleanSupplier unlocked,
            Supplier<List<String>> pairedBrowsers,
            Clock clock,
            long ownPid) {
        this.windowSource = windowSource;
        this.backend = backend;
        this.unlocked = unlocked;
        this.pairedBrowsers = pairedBrowsers;
        this.clock = clock;
        this.ownPid = ownPid;
    }

    ShellRole desktopShellRole(WindowCandidate target){return windowSource.desktopShellRole(target);}
    boolean ordinaryWindow(WindowCandidate target) {
        return windowSource.desktopShellIdentity(target) == ShellRole.NONE;
    }
    boolean observesDesktopNavigation(WindowCandidate source,long beforeForeground,BooleanSupplier permit)throws Exception{
        return observesDesktopNavigation(source,beforeForeground,windowSource.desktopShellRole(source),permit);
    }
    boolean observesDesktopNavigation(WindowCandidate source,long beforeForeground,ShellRole sourceRole,BooleanSupplier permit)throws Exception{
        WindowsTools.check(permit);
        if(sourceRole!=ShellRole.TASKBAR||windowSource.desktopShellIdentity(source)!=ShellRole.TASKBAR)return false;
        long foreground=windowSource.foregroundHwnd();if(foreground==beforeForeground)return false;
        var target=windowSource.findWindow(foreground).orElse(null);
        if(target==null||!windowScope.test(target)||!target.visible()||target.iconic()||target.elevated()||target.pid()==ownPid||windowSource.desktopShellRole(target)!=ShellRole.START_OR_SEARCH)return false;
        var observed=backend.readSnapshot(target,permit);WindowsTools.check(permit);
        var live=windowSource.findWindow(foreground).orElse(null);
        return observed!=null&&observed.state()==SnapshotState.OK&&observed.refs()!=null&&!observed.refs().isEmpty()
            &&live!=null&&windowScope.test(live)&&live.visible()&&!live.iconic()&&!live.elevated()&&live.pid()==target.pid()&&live.processStartEpochMs()==target.processStartEpochMs()&&sameExe(live.exePath(),target.exePath())
            &&windowSource.foregroundHwnd()==foreground&&windowSource.desktopShellRole(live)==ShellRole.START_OR_SEARCH;
    }

    boolean captureSurfaceSafe(WindowCandidate target, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        var result=backend.readSnapshot(target,permit);
        return result!=null && result.state()==SnapshotState.OK && !result.truncated();
    }

    JsonNode snapshot(String appQuery, BooleanSupplier permit) throws Exception {return snapshot(appQuery,0,256,permit);}
    JsonNode snapshot(String appQuery,int offset,int pageSize,BooleanSupplier permit) throws Exception {
        if(offset<0||pageSize<1||pageSize>4096)throw new ToolFailure(Error.INVALID_ARGUMENTS);
        WindowsTools.check(permit);
        evictExpired();
        if (!unlocked.getAsBoolean()) {
            return snapshotError("UAC_SECURE_DESKTOP", "", "", "DESKTOP_LOCKED_OR_UAC");
        }
        String needle = appQuery == null ? "" : appQuery.strip().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) throw new ToolFailure(Error.INVALID_ARGUMENTS);

        List<WindowCandidate> eligible;
        List<WindowCandidate> matches;
        if ("desktop_shell".equals(needle)) {
            eligible = eligibleDesktopShellWindows();
            matches = eligible;
            if (matches.isEmpty()) {
                return snapshotError("NOT_FOUND", "", "", "DESKTOP_SHELL_NOT_FOUND");
            }
            if (matches.size() > 1) {
                // Prefer Start/taskbar shell surface only if uniquely identified; otherwise fail closed as AMBIGUOUS.
                return ambiguousSnapshot(matches);
            }
        } else {
            eligible = eligibleWindows();
            matches = matchByExecutable(eligible, needle);
            if (matches.isEmpty()) {
                matches = matchByTitle(eligible, needle);
            }
            if (matches.isEmpty()) {
                matches = matchByHostedExecutable(windowSource, eligible, needle);
            }
            matches = windowScope.includeRoot(needle, eligible, matches);
            if (matches.isEmpty()) {
                return snapshotError("NOT_FOUND", "", "", "WINDOW_NOT_FOUND");
            }
            if (matches.size() > 1) {
                return ambiguousSnapshot(matches);
            }
        }

        return targetSnapshot(matches.getFirst(),offset,pageSize,permit,null);
    }

    JsonNode readAfterLink(WindowCandidate target,String outgoing,BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        evictExpired();
        if (target==null || outgoing==null || !unlocked.getAsBoolean() || !ordinaryWindow(target)
                || !windowScope.test(target)) throw new ToolFailure(Error.ACCESS_DENIED);
        return targetSnapshot(target,0,256,permit,outgoing);
    }

    private JsonNode targetSnapshot(WindowCandidate target,int offset,int pageSize,BooleanSupplier permit,
                                    String outgoing) throws Exception {
        String appLabel = safeApp(target.exePath());
        String titleLabel = safeTitle(target.title());
        if (target.elevated()) {
            return snapshotError("UAC_SECURE_DESKTOP", appLabel, titleLabel, "ELEVATED_WINDOW");
        }


        SnapshotResult raw;
        try{raw=backend.readSnapshotPage(target,offset,pageSize,permit);}
        catch(Exception unavailable){
            if(unavailable instanceof InterruptedException){Thread.currentThread().interrupt();throw unavailable;}
            if(unavailable instanceof ToolFailure failure&&(failure.code==Error.CANCELLED
                    || failure.code==Error.ACCESS_DENIED))throw unavailable;
            if(outgoing!=null && !PendingDocumentRead.temporary(unavailable))throw unavailable;
            WindowsTools.check(permit);
            if(!unlocked.getAsBoolean())return snapshotError("UAC_SECURE_DESKTOP",appLabel,titleLabel,"DESKTOP_LOCKED_OR_UAC");
            if(outgoing!=null)return PendingDocumentRead.unavailable();
            return snapshotError("UNAVAILABLE",appLabel,titleLabel,"UIA_UNAVAILABLE_USE_VISION");
        }
        if (raw == null || raw.state() == SnapshotState.STALE) {
            return snapshotError("NOT_FOUND", appLabel, titleLabel, "WINDOW_CHANGED");
        }
        if (PendingDocumentRead.awaiting(outgoing,raw))
            return snapshotError("UNAVAILABLE","","","DOCUMENT_PENDING");
        if (raw.state() == SnapshotState.PRIVATE) {
            return snapshotError("PRIVATE", appLabel, titleLabel, "PASSWORD_FIELD_VISIBLE");
        }
        if (raw.state() == SnapshotState.ELEVATED) {
            return snapshotError("UAC_SECURE_DESKTOP", appLabel, titleLabel, "ELEVATED_WINDOW");
        }

        String bindingId = "win_" + randomHex(8);
        String snapshotId = "uia_" + randomHex(8);
        var packed = pack(bindingId, snapshotId, appLabel, titleLabel, windowSource.desktopShellRole(target),
                raw, offset, ref -> refScope.test(target, ref));
        storeBinding(new Binding(
                bindingId, snapshotId, target.hwnd(), target.pid(), target.processStartEpochMs(),
                target.exePath(), Map.copyOf(packed.refTargets()), clock.instant().plus(BINDING_TTL)));
        return packed.out();
    }

    /** Wire snapshot plus the per-ref runtime identities that back it. */
    record PackedSnapshot(ObjectNode out, Map<String, RefTarget> refTargets) {}

    /**
     * Packs a raw UIA page into the {@code uia_snapshot} wire contract that {@link ToolCatalog#validOutput} accepts:
     * allowed kinds and patterns only, redacted labels, consequence analysis, paging and the byte budget.
     * Shared by every desktop backend so that no backend emits a receipt the Server rejects.
     */
    static PackedSnapshot pack(String bindingId, String snapshotId, String appLabel, String titleLabel, ShellRole shellRole,
            SnapshotResult raw, int offset, java.util.function.Predicate<RawRef> refScope) {
        var packedRefs = WindowsTools.JSON.arrayNode();
        var refTargets = new LinkedHashMap<String, RefTarget>();
        boolean truncated = raw.truncated();

        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", "OK");
        out.put("bindingId", bindingId);
        out.put("snapshotId", snapshotId);
        out.put("app", appLabel);
        if (raw.pageHostHash() != null) out.put("pageHostHash", raw.pageHostHash());
        if (raw.page()!=null) {
            out.put("webSafety",raw.page().verdict().name());
            if(raw.page().verdict().readable())out.put("pageHost",raw.page().host());
        }
        if (raw.state() == SnapshotState.OK && !raw.sliders().isEmpty()) {
            var ranges = out.putArray("sliders");
            for (var slider : raw.sliders()) {
                var reading=ranges.addObject().put("name",slider.name()).put("min",slider.min())
                        .put("max",slider.max()).put("value",slider.value());
                if (slider.adPlaying()) reading.put("adPlaying",true);
            }
        }
        out.put("title", titleLabel);
        if(shellRole!=null&&shellRole!=ShellRole.NONE)out.put("surfaceRole",shellRole.name());
        out.set("refs", packedRefs);
        out.set("candidates", WindowsTools.JSON.arrayNode());
        out.put("truncated", false);

        var rootConsequence = dev.jarvis.shared.protocol.WindowInputSafety.parseConsequence(raw.consequence());
        if (rootConsequence != dev.jarvis.shared.protocol.WindowInputSafety.Consequence.NONE) {
            out.put("consequence", rootConsequence.name());
        }
        var rawList = raw.refs() == null ? List.<RawRef>of() : raw.refs();
        var observedControls = new ArrayList<dev.jarvis.shared.protocol.WindowInputSafety.ObservedControl>(rawList.size());
        for (int i = 0; i < rawList.size(); i++) {
            RawRef sr = rawList.get(i);
            if (sr == null) {
                observedControls.add(null);
            } else {
                String id = (sr.runtimeId() != null && !sr.runtimeId().isBlank()) ? sr.runtimeId() : "#idx:" + i;
                String lbl = sr.name() == null ? "" : ToolCatalog.shortPrivateLabel(sr.name());
                String cid = sr.containerId() == null ? "" : sr.containerId();
                observedControls.add(new dev.jarvis.shared.protocol.WindowInputSafety.ObservedControl(id, sr.kind(), lbl, cid));
            }
        }
        int idx = 0,consumed=0;
        for (int rawIdx = 0; rawIdx < rawList.size(); rawIdx++) {
            RawRef ref = rawList.get(rawIdx);
            if (idx >= MAX_REFS) {
                truncated = true;
                break;
            }
            consumed++;
            if (ref == null || ref.runtimeId() == null || ref.runtimeId().isBlank()) continue;
            if (ref.kind() == null || !ALLOWED_KINDS.contains(ref.kind())) continue;
            if (!refScope.test(ref)) continue;
            List<String> validPatterns = ref.patterns() == null ? List.of() : ref.patterns().stream()
                    .filter(p -> p != null && ALLOWED_PATTERNS.contains(p))
                    .distinct()
                    .toList();
            int trackIndex=-1;
            if ("slider".equals(ref.kind())) {
                if (ref.noBounds() || !List.of("range").equals(ref.patterns())) continue;
                for (int i=0;i<raw.sliders().size();i++) {
                    var row=raw.sliders().get(i);
                    if (row.track() && ref.runtimeId().equals(row.runtimeId())) {
                        if (trackIndex!=-1) { trackIndex=-1; break; }
                        trackIndex=i;
                    }
                }
                if (trackIndex<0 || out.path("sliders").path(trackIndex).has("ref")) continue;
                validPatterns=List.of("range");
            }
            if (validPatterns.isEmpty()) continue;
            String label = ToolCatalog.shortPrivateLabel(ref.name() == null ? "" : ref.name());
            String refId = "u" + (idx + 1);
            ObjectNode track=null;
            if (trackIndex>=0) {
                var row=raw.sliders().get(trackIndex);
                if (!row.name().equals(label)) continue;
                track=(ObjectNode)out.path("sliders").path(trackIndex);
                track.put("ref",refId).put("orientation",row.orientation());
            }
            ObjectNode item = WindowsTools.JSON.objectNode();
            item.put("r", refId);
            item.put("k", ref.kind());
            item.put("n", label);
            if(ref.focused())item.put("f",true);
            if(ref.noBounds())item.put("noBounds",true);
            if(ref.expanded()!=null)item.put("expanded",ref.expanded());
            if (ref.inDocument() && ("edit".equals(ref.kind()) || "combo".equals(ref.kind()))
                    && dev.jarvis.shared.protocol.LargePayloadProtocol.validSha256(raw.pageHostHash()))
                item.put("inDocument",true);
            if (validPatterns.contains("toggle") && ref.toggled()!=null) item.put("toggled",ref.toggled());
            if (validPatterns.contains("select") && ref.selected()!=null) item.put("selected",ref.selected());
            var refConsequence = dev.jarvis.shared.protocol.WindowInputSafety.parseConsequence(ref.consequence());
            if (refConsequence == dev.jarvis.shared.protocol.WindowInputSafety.Consequence.NONE) {
                var targetCtrl = observedControls.get(rawIdx);
                boolean scopedByContainer = targetCtrl != null && targetCtrl.containerId() != null && !targetCtrl.containerId().isBlank();
                var peers = new ArrayList<dev.jarvis.shared.protocol.WindowInputSafety.ObservedControl>();
                for (int j = 0; j < observedControls.size(); j++) {
                    if (j == rawIdx) continue;
                    if (!scopedByContainer && Math.abs(j - rawIdx) > 4) continue;
                    var peer = observedControls.get(j);
                    if (peer != null) peers.add(peer);
                }
                refConsequence = dev.jarvis.shared.protocol.WindowInputSafety.analyzeObservedContext(
                        titleLabel, targetCtrl, peers);
            }
            if (refConsequence != dev.jarvis.shared.protocol.WindowInputSafety.Consequence.NONE) {
                item.put("consequence", refConsequence.name());
            }
            ArrayNode pats = item.putArray("p");
            validPatterns.forEach(pats::add);
            if (validPatterns.contains("scroll")
                    && (ref.horizontalScrollPercent() != null || ref.verticalScrollPercent() != null)) {
                var scroll = item.putObject("scroll");
                if (ref.horizontalScrollPercent() != null) scroll.put("horizontalPercent", ref.horizontalScrollPercent());
                if (ref.verticalScrollPercent() != null) scroll.put("verticalPercent", ref.verticalScrollPercent());
            }

            if (raw.page()!=null && "link".equals(ref.kind())) {
                String address=raw.page().links().get(ref.runtimeId());
                if(address!=null) item.put("localLink",address);
            }
            packedRefs.add(item);
            if (jsonBytes(out) > ToolCatalog.MAX_UIA_SNAPSHOT_BYTES-256) {
                if (track!=null) track.remove(List.of("ref","orientation"));
                consumed--;packedRefs.remove(packedRefs.size() - 1);
                truncated = true;
                break;
            }
            refTargets.put(refId, new RefTarget(ref.runtimeId(), ref.kind(), Set.copyOf(validPatterns),label));
            idx++;
        }
        out.put("truncated", truncated);
        out.put("offset",offset);out.put("nextOffset",truncated?offset+consumed:-1);
        if (jsonBytes(out) > ToolCatalog.MAX_UIA_SNAPSHOT_BYTES && !packedRefs.isEmpty()) {
            packedRefs.remove(packedRefs.size() - 1);
            out.put("truncated", true);
        }

        return new PackedSnapshot(out, refTargets);
    }

    JsonNode invoke(String bindingId, String snapshotId, String ref, String pattern, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        evictExpired();
        if (!unlocked.getAsBoolean()) {
            return invokeOut("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, pattern, false, "DESKTOP_LOCKED_OR_UAC");
        }
        Binding binding = bindings.get(bindingId);
        if (binding == null || !binding.expiresAt().isAfter(clock.instant())
                || !binding.snapshotId().equals(snapshotId)) {
            System.out.println("NEXA UIA resolve rejected reason="+(binding==null?"BINDING_MISSING":!binding.expiresAt().isAfter(clock.instant())?"BINDING_EXPIRED":"SNAPSHOT_MISMATCH"));
            bindings.remove(bindingId);
            return invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false, "BINDING_EXPIRED_OR_STALE");
        }
        RefTarget refTarget = binding.refs().get(ref);
        if (refTarget == null || !refTarget.patterns().contains(pattern)) {
            return invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false, "REF_OR_PATTERN_INVALID");
        }

        Optional<WindowCandidate> liveOpt = windowSource.findWindow(binding.hwnd());
        if (liveOpt.isEmpty()) {
            bindings.remove(bindingId);
            return invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false, "WINDOW_CLOSED");
        }
        WindowCandidate live = liveOpt.get();
        if (!live.visible() || live.iconic()
                || live.pid() != binding.pid()
                || live.processStartEpochMs() != binding.processStartEpochMs()
                || !sameExe(live.exePath(), binding.exePath())) {
            bindings.remove(bindingId);
            return invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false, "WINDOW_RECYCLED_OR_CHANGED");
        }
        if (live.elevated()) {
            return invokeOut("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, pattern, false, "ELEVATED_WINDOW");
        }

        if (windowSource.foregroundHwnd() != binding.hwnd()) {
            return invokeOut("FOCUS_CHANGED", bindingId, snapshotId, ref, pattern, false, "FOREGROUND_CHANGED");
        }

        InvokeState outcome = backend.invoke(live, refTarget.runtimeId(), pattern, permit);
        return switch (outcome == null ? InvokeState.UNVERIFIED : outcome) {
            case VERIFIED -> invokeOut("VERIFIED", bindingId, snapshotId, ref, pattern, true, null);
            case PRIVATE -> invokeOut("PRIVATE", bindingId, snapshotId, ref, pattern, false, "PASSWORD_FIELD_VISIBLE");
            case ELEVATED -> invokeOut("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, pattern, false, "ELEVATED_WINDOW");
            case STALE -> {
                bindings.remove(bindingId);
                yield invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false, "ELEMENT_STALE");
            }
            case UNVERIFIED -> invokeOut("UNVERIFIED", bindingId, snapshotId, ref, pattern, false, "PATTERN_UNVERIFIED");
        };
    }

    enum ResolveStatus { OK, STALE_TARGET, UAC_SECURE_DESKTOP }

    record ResolveResult(ResolveStatus status, ResolvedControl control, String reason) {}

    record WindowResolveResult(ResolveStatus status, WindowCandidate window, String reason) {}

    String observedEditorId(String bindingId, String snapshotId, String ref) {
        var resolved = resolveWindowForAnnotate(bindingId, snapshotId);
        if (ref==null || resolved.status()!=ResolveStatus.OK || resolved.window()==null) return null;
        var binding = bindings.get(bindingId);
        var target = binding==null || !binding.snapshotId().equals(snapshotId) ? null : binding.refs().get(ref);
        return target==null || !Set.of("edit","combo").contains(target.kind()) ? null : target.runtimeId();
    }

    String observedLinkId(String bindingId, String snapshotId, String ref) {
        var binding = bindings.get(bindingId);
        if (binding == null || !binding.snapshotId().equals(snapshotId) || !binding.expiresAt().isAfter(clock.instant())) return null;
        var target = binding.refs().get(ref);
        return target == null || !"link".equals(target.kind()) ? null : target.runtimeId();
    }

    WindowResolveResult resolveWindowForAnnotate(String bindingId, String snapshotId) {
        evictExpired();
        if (!unlocked.getAsBoolean()) {
            return new WindowResolveResult(ResolveStatus.UAC_SECURE_DESKTOP, null, "DESKTOP_LOCKED_OR_UAC");
        }
        Binding binding = bindings.get(bindingId);
        if (binding == null || !binding.expiresAt().isAfter(clock.instant())
                || !binding.snapshotId().equals(snapshotId)) {
            System.out.println("NEXA UIA resolve rejected reason="+(binding==null?"BINDING_MISSING":!binding.expiresAt().isAfter(clock.instant())?"BINDING_EXPIRED":"SNAPSHOT_MISMATCH"));
            bindings.remove(bindingId);
            return new WindowResolveResult(ResolveStatus.STALE_TARGET, null, "BINDING_EXPIRED_OR_STALE");
        }
        Optional<WindowCandidate> liveOpt = windowSource.findWindow(binding.hwnd());
        if (liveOpt.isEmpty()) {
            bindings.remove(bindingId);
            return new WindowResolveResult(ResolveStatus.STALE_TARGET, null, "WINDOW_CLOSED");
        }
        WindowCandidate live = liveOpt.get();
        if (!live.visible() || live.iconic()
                || live.pid() != binding.pid()
                || live.processStartEpochMs() != binding.processStartEpochMs()
                || !sameExe(live.exePath(), binding.exePath())) {
            bindings.remove(bindingId);
            return new WindowResolveResult(ResolveStatus.STALE_TARGET, null, "WINDOW_RECYCLED_OR_CHANGED");
        }
        if (live.elevated()) {
            return new WindowResolveResult(ResolveStatus.UAC_SECURE_DESKTOP, null, "ELEVATED_WINDOW");
        }

        return new WindowResolveResult(ResolveStatus.OK, live, null);
    }

    ResolveResult resolveForInput(String bindingId, String snapshotId, String ref) {
        evictExpired();
        if (!unlocked.getAsBoolean()) {
            return new ResolveResult(ResolveStatus.UAC_SECURE_DESKTOP, null, "DESKTOP_LOCKED_OR_UAC");
        }
        Binding binding = bindings.get(bindingId);
        if (binding == null || !binding.expiresAt().isAfter(clock.instant())
                || !binding.snapshotId().equals(snapshotId)) {
            System.out.println("NEXA UIA resolve rejected reason="+(binding==null?"BINDING_MISSING":!binding.expiresAt().isAfter(clock.instant())?"BINDING_EXPIRED":"SNAPSHOT_MISMATCH"));
            bindings.remove(bindingId);
            return new ResolveResult(ResolveStatus.STALE_TARGET, null, "BINDING_EXPIRED_OR_STALE");
        }
        RefTarget refTarget = binding.refs().get(ref);
        if (refTarget == null) {
            return new ResolveResult(ResolveStatus.STALE_TARGET, null, "REF_NOT_FOUND");
        }
        Optional<WindowCandidate> liveOpt = windowSource.findWindow(binding.hwnd());
        if (liveOpt.isEmpty()) {
            bindings.remove(bindingId);
            return new ResolveResult(ResolveStatus.STALE_TARGET, null, "WINDOW_CLOSED");
        }
        WindowCandidate live = liveOpt.get();
        if (!live.visible() || live.iconic()
                || live.pid() != binding.pid()
                || live.processStartEpochMs() != binding.processStartEpochMs()
                || !sameExe(live.exePath(), binding.exePath())) {
            System.out.println("NEXA UIA target changed visible="+live.visible()+" iconic="+live.iconic()+" pidSame="+(live.pid()==binding.pid())+" startSame="+(live.processStartEpochMs()==binding.processStartEpochMs())+" exeSame="+sameExe(live.exePath(),binding.exePath()));
            bindings.remove(bindingId);
            return new ResolveResult(ResolveStatus.STALE_TARGET, null, "WINDOW_RECYCLED_OR_CHANGED");
        }
        if (live.elevated()) {
            return new ResolveResult(ResolveStatus.UAC_SECURE_DESKTOP, null, "ELEVATED_WINDOW");
        }

        return new ResolveResult(ResolveStatus.OK,
                new ResolvedControl(bindingId, snapshotId, ref, refTarget.runtimeId(), refTarget.kind(), refTarget.patterns(), live,refTarget.name()),
                null);
    }

    void invalidateBinding(String bindingId) {
        if (bindingId != null) {bindings.remove(bindingId);visualBindings.remove(bindingId);}
    }

    void invalidateAll(){invalidateAll("UNSPECIFIED");}
    void invalidateAll(String reason){
        int count=bindings.size();bindings.clear();visualBindings.clear();
        if(count>0)System.out.println("NEXA UIA invalidateAll reason="+reason+" bindings="+count);
    }

    record ActiveBindingMeta(String bindingId, String snapshotId, long hwnd, int pid, long processStartEpochMs) {}

    Optional<ActiveBindingMeta> latestBindingFor(long hwnd, int pid, long processStartEpochMs) {
        evictExpired();
        return bindings.values().stream()
                .filter(b -> b.hwnd() == hwnd && b.pid() == pid && b.processStartEpochMs() == processStartEpochMs)
                .max(java.util.Comparator.comparing(Binding::expiresAt))
                .map(b -> new ActiveBindingMeta(b.bindingId(), b.snapshotId(), b.hwnd(), b.pid(), b.processStartEpochMs()));
    }

    /**
     * Background UIA execution on a verified binding/snapshot/ref WITHOUT requiring foreground focus
     * and WITHOUT injecting mouse/keyboard events. Fails closed on stale/closed/recycled/elevated/private targets.
     */
    JsonNode invokeBackground(
            String bindingId, String snapshotId, String ref, String pattern,
            String value, String direction, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        evictExpired();
        if (!unlocked.getAsBoolean()) {
            return invokeOut("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, pattern, false, "DESKTOP_LOCKED_OR_UAC");
        }
        ResolveResult resolved = resolveForInput(bindingId, snapshotId, ref);
        if (resolved == null || resolved.status() == ResolveStatus.STALE_TARGET) {
            return invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false,
                    resolved == null ? "BINDING_EXPIRED_OR_STALE" : resolved.reason());
        }
        if (resolved.status() == ResolveStatus.UAC_SECURE_DESKTOP) {
            return invokeOut("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, pattern, false, resolved.reason());
        }
        ResolvedControl control = resolved.control();
        if (!control.patterns().contains(pattern)) {
            return invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false, "PATTERN_NOT_SUPPORTED");
        }
        if ("value".equals(pattern) && (value == null || ToolCatalog.containsTypeCredential(value))) {
            return invokeOut("PRIVATE", bindingId, snapshotId, ref, pattern, false, "CREDENTIAL_OR_INVALID_VALUE");
        }
        InvokeState outcome = backend.invokeWithParams(control.window(), control.runtimeId(), pattern, value, direction, permit);
        return switch (outcome == null ? InvokeState.UNVERIFIED : outcome) {
            case VERIFIED -> invokeOut("VERIFIED", bindingId, snapshotId, ref, pattern, true, null);
            case PRIVATE -> invokeOut("PRIVATE", bindingId, snapshotId, ref, pattern, false, "PASSWORD_FIELD_VISIBLE");
            case ELEVATED -> invokeOut("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, pattern, false, "ELEVATED_WINDOW");
            case STALE -> {
                bindings.remove(bindingId);
                yield invokeOut("STALE_TARGET", bindingId, snapshotId, ref, pattern, false, "ELEMENT_STALE");
            }
            case UNVERIFIED -> invokeOut("UNVERIFIED", bindingId, snapshotId, ref, pattern, false, "PATTERN_UNVERIFIED");
        };
    }

    static String normalizeExeNeedle(String raw) {
        if (raw == null) return "";
        String s = raw.strip().toLowerCase(Locale.ROOT);
        int slash = Math.max(s.lastIndexOf('\\'), s.lastIndexOf('/'));
        if (slash >= 0) s = s.substring(slash + 1);
        if (s.endsWith(".exe") && s.length() > 4) {
            s = s.substring(0, s.length() - 4);
        }
        return s.strip();
    }

    private List<WindowCandidate> discoveryWindows(){
        var result=new LinkedHashMap<Long,WindowCandidate>();
        windowSource.findWindow(windowSource.foregroundHwnd()).ifPresent(w->result.put(w.hwnd(),w));
        for(var w:windowSource.listTopLevelWindows())if(w!=null)result.putIfAbsent(w.hwnd(),w);
        return List.copyOf(result.values());
    }
    private List<WindowCandidate> eligibleDesktopShellWindows() {
        var surfaces=new java.util.EnumMap<ShellRole,List<WindowCandidate>>(ShellRole.class);
        for (WindowCandidate w : discoveryWindows()) {
            if (w == null || !windowScope.test(w) || !w.visible() || w.iconic() || w.pid() == ownPid) continue;
            ShellRole role=windowSource.desktopShellRole(w);
            if(role!=ShellRole.NONE)surfaces.computeIfAbsent(role,ignored->new ArrayList<>()).add(w);
        }
        // Explicit OS surfaces only. Multiple candidates at the selected role still fail closed.
        for(var role:List.of(ShellRole.START_OR_SEARCH,ShellRole.TASKBAR,ShellRole.DESKTOP))
            if(surfaces.containsKey(role))return surfaces.get(role);
        return List.of();
    }

    static ShellRole classifyShell(WindowCandidate w,long taskbar,long desktop,long foreground,Path windowsRoot) {
        try {
            Path image=Path.of(w.exePath()).toAbsolutePath().normalize();
            Path root=windowsRoot.toAbsolutePath().normalize();
            if(image.equals(root.resolve("explorer.exe"))) {
                if(w.hwnd()==taskbar && taskbar!=0)return ShellRole.TASKBAR;
                if(w.hwnd()==desktop && desktop!=0)return ShellRole.DESKTOP;
            }
            String stem=appStem(w.exePath());
            if(w.hwnd()==foreground && image.startsWith(root.resolve("SystemApps")) &&
                    Set.of("searchhost","startmenuexperiencehost").contains(stem))return ShellRole.START_OR_SEARCH;
        } catch(RuntimeException invalid) { /* Missing/invalid identity is not an OS surface. */ }
        return ShellRole.NONE;
    }

    private List<WindowCandidate> eligibleWindows() {
        var result = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : discoveryWindows()) {
            if (w == null || !windowScope.test(w) || !w.visible() || w.iconic() || w.pid() == ownPid) continue;
            String app = appStem(w.exePath());
            if (app.isEmpty() || NexaProcessIdentity.protectedProcess(w,ownPid)) continue;
            result.add(w);
        }
        return result;
    }

    static List<WindowCandidate> matchByExecutable(List<WindowCandidate> windows, String needle) {
        String normalized = normalizeExeNeedle(needle);
        if (normalized.isEmpty()) return List.of();
        Set<String> aliases = APP_ALIASES.get(normalized);
        var exact = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : windows) {
            String stem = appStem(w.exePath());
            if (stem.equals(normalized) || (aliases != null && aliases.contains(stem))) {
                exact.add(w);
            }
        }
        return exact;
    }

    /**
     * Packaged apps live in a frame window owned by a host process, so the top-level executable never names the app.
     * Match the name against the processes that own the frame's child windows; the frame itself stays the target.
     */
    static List<WindowCandidate> matchByHostedExecutable(WindowSource source, List<WindowCandidate> windows, String needle) {
        var matched = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : windows) {
            for (String hosted : source.hostedExePaths(w)) {
                var view = new WindowCandidate(w.hwnd(), w.pid(), w.processStartEpochMs(), hosted, w.title(),
                        w.visible(), w.iconic(), w.toolWindow(), w.owned(), w.elevated());
                if (!matchByExecutable(List.of(view), needle).isEmpty()) { matched.add(w); break; }
            }
        }
        return matched;
    }

    // Privacy filtering replaces format characters (e.g. U+200B before a space) with spaces.
    // Compare only the filtered, bounded label. New spacing matches must cover complete words.
    private static final Pattern TITLE_SPACES = Pattern.compile("\\p{Zs}+");
    private static final String WORD_PART = "[\\p{L}\\p{M}\\p{N}_]";

    static List<WindowCandidate> matchByTitle(List<WindowCandidate> windows, String needle) {
        if (needle == null || needle.isBlank()) return List.of();
        String name = TITLE_SPACES.matcher(needle).replaceAll(" ").strip();
        if (name.isEmpty()) return List.of();
        Pattern phrase = name.contains(" ")
                ? Pattern.compile("(?<!" + WORD_PART + ")" + Pattern.quote(name) + "(?!" + WORD_PART + ")")
                : null;
        var matched = new ArrayList<WindowCandidate>();
        for (WindowCandidate w : windows) {
            String title = safeTitle(w.title()).toLowerCase(Locale.ROOT);
            if (title.contains(needle) || (phrase != null
                    && phrase.matcher(TITLE_SPACES.matcher(title).replaceAll(" ")).find())) {
                matched.add(w);
            }
        }
        return matched;
    }

    private boolean isPairedBrowser(String exePath) {
        List<String> connected = pairedBrowsers.get();
        if (connected == null || connected.isEmpty()) return false;
        String family = browserFamily(exePath);
        return !family.isEmpty() && connected.stream().anyMatch(b -> family.equalsIgnoreCase(b));
    }

    private static String browserFamily(String exePath) {
        return switch (appStem(exePath)) {
            case "brave" -> "brave";
            case "chrome" -> "chrome";
            case "msedge" -> "edge";
            default -> "";
        };
    }

    static String appStem(String exePath) {
        if (exePath == null || exePath.isBlank()) return "";
        String file = WindowTools.appName(exePath);
        return file == null ? "" : file.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean sameExe(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    static String safeApp(String exePath) {
        return ToolCatalog.shortPrivateLabel(WindowTools.appName(exePath == null ? "" : exePath));
    }

    static String safeTitle(String title) {
        if (title == null) return "";
        String clean = ToolCatalog.shortPrivateLabel(title);
        return clean.length() <= 60 ? clean : clean.substring(0, 60).stripTrailing();
    }

    private ObjectNode snapshotError(String status, String app, String title, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("bindingId", "");
        out.put("snapshotId", "");
        out.put("app", app == null ? "" : app);
        out.put("title", title == null ? "" : title);
        out.set("refs", WindowsTools.JSON.arrayNode());
        out.set("candidates", WindowsTools.JSON.arrayNode());
        out.put("truncated", false);
        if (reason != null) out.put("reason", reason);
        return out;
    }

    private ObjectNode ambiguousSnapshot(List<WindowCandidate> matches) {
        ObjectNode out = snapshotError("AMBIGUOUS", "", "", "MULTIPLE_WINDOWS");
        ArrayNode candidates = (ArrayNode) out.get("candidates");
        for (WindowCandidate w : matches) {
            if (candidates.size() >= MAX_CANDIDATES) {
                out.put("truncated", true);
                break;
            }
            String app = safeApp(w.exePath());
            if (app.isBlank()) continue;
            candidates.addObject().put("app", app).put("title", safeTitle(w.title()));
        }
        return out;
    }

    private ObjectNode invokeOut(
            String status, String bindingId, String snapshotId, String ref, String pattern, boolean applied, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("bindingId", bindingId);
        out.put("snapshotId", snapshotId);
        out.put("ref", ref);
        out.put("pattern", pattern);
        out.put("applied", applied);
        if (reason != null) out.put("reason", reason);
        return out;
    }

    private void evictExpired() {
        Instant now = clock.instant();
        bindings.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
    }

    private void storeBinding(Binding binding) {
        evictExpired();
        while (bindings.size() >= MAX_BINDINGS) {
            String oldest = bindings.entrySet().stream()
                    .min(java.util.Comparator.comparing(e -> e.getValue().expiresAt()))
                    .map(Map.Entry::getKey)
                    .orElse(null);
            if (oldest == null) break;
            bindings.remove(oldest);
        }
        bindings.put(binding.bindingId(), binding);
    }

    private static int jsonBytes(ObjectNode node) {
        try {
            return JSON.writeValueAsBytes(node).length;
        } catch (IOException e) {
            return Integer.MAX_VALUE;
        }
    }

    private static String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }

    private interface ShellNative extends com.sun.jna.win32.StdCallLibrary {
        ShellNative API=com.sun.jna.Native.load("user32",ShellNative.class);
        HWND GetShellWindow();
        HWND WindowFromPoint(com.sun.jna.platform.win32.WinDef.POINT.ByValue point);
    }

    static final class Win32WindowSource implements WindowSource {
        private final NativeWindows natives;

        Win32WindowSource(NativeWindows natives) {
            this.natives = natives;
        }

        @Override
        public List<WindowCandidate> listTopLevelWindows() {
            var list = new ArrayList<WindowCandidate>();
            for (WindowInfo info : natives.listTopLevelWindows()) {
                if (info == null) continue;
                list.add(candidate(info));
            }
            return list;
        }

        private WindowCandidate candidate(WindowInfo info){
            long started=ProcessHandle.of(info.pid()).flatMap(p->p.info().startInstant()).map(Instant::toEpochMilli).orElse(-1L);
            return new WindowCandidate(info.hwnd(),info.pid(),started,info.exePath()==null?"":info.exePath(),info.title()==null?"":info.title(),info.visible(),info.iconic(),info.toolWindow(),info.owned(),info.exePath()==null||info.exePath().isBlank()||started<0);
        }
        @Override public Optional<WindowCandidate> findWindow(long hwnd){return natives.windowInfo(hwnd).map(this::candidate);}
        @Override public boolean destroyed(long handle) {
            return handle!=0 && !User32.INSTANCE.IsWindow(new HWND(Pointer.createConstant(handle)));
        }
        @Override public long ownerOrParent(long handle) {
            if (handle==0) return 0;
            var api=User32.INSTANCE;
            var child=new HWND(Pointer.createConstant(handle));
            if (!api.IsWindow(child)) return 0;
            HWND parent=api.GetWindow(child,new WinDef.DWORD(com.sun.jna.platform.win32.WinUser.GW_OWNER));
            if (parent==null) parent=api.GetAncestor(child,com.sun.jna.platform.win32.WinUser.GA_PARENT);
            if (parent==null || !api.IsWindow(parent) || parent.equals(api.GetDesktopWindow())) return 0;
            return Pointer.nativeValue(parent.getPointer());
        }
        @Override public boolean ownedModal(long owner,long foreground,int pid) {
            if (owner==0 || foreground==0 || owner==foreground || pid<=0) return false;
            var api=User32.INSTANCE;
            var parent=new HWND(Pointer.createConstant(owner));
            var dialog=new HWND(Pointer.createConstant(foreground));
            var actual=new com.sun.jna.ptr.IntByReference();
            if (!api.IsWindow(parent) || api.IsWindowEnabled(parent) || !api.IsWindowVisible(dialog)
                    || api.GetWindowThreadProcessId(dialog,actual)==0 || actual.getValue()!=pid) return false;
            var found=api.GetWindow(dialog,new WinDef.DWORD(com.sun.jna.platform.win32.WinUser.GW_OWNER));
            return found!=null && Pointer.nativeValue(found.getPointer())==owner && foregroundHwnd()==foreground;
        }
        @Override public List<String> hostedExePaths(WindowCandidate window){
            var pids=new java.util.LinkedHashSet<Integer>();int[] seen={0};
            User32.INSTANCE.EnumChildWindows(new HWND(Pointer.createConstant(window.hwnd())),(child,data)->{
                if(++seen[0]>800)return false;
                var pid=new com.sun.jna.ptr.IntByReference();
                if(User32.INSTANCE.IsWindowVisible(child)&&User32.INSTANCE.GetWindowThreadProcessId(child,pid)!=0
                        &&pid.getValue()>0&&pid.getValue()!=window.pid())pids.add(pid.getValue());
                return pids.size()<4;
            },null);
            var paths=new ArrayList<String>();
            for(int pid:pids)ProcessHandle.of(pid).flatMap(p->p.info().command()).ifPresent(paths::add);
            return paths;
        }
        @Override public Optional<WindowLayout.Bounds> windowBounds(WindowCandidate window){var box=new com.sun.jna.platform.win32.WinDef.RECT();return User32.INSTANCE.GetWindowRect(new HWND(Pointer.createConstant(window.hwnd())),box)?Optional.of(WindowLayout.Bounds.of(box)):Optional.empty();}
        @Override public Optional<WindowCandidate> desktopWindow(){var h=ShellNative.API.GetShellWindow();return h==null?Optional.empty():findWindow(Pointer.nativeValue(h.getPointer()));}
        @Override public long windowAtPoint(int x,int y){var point=new com.sun.jna.platform.win32.WinDef.POINT.ByValue();point.x=x;point.y=y;var h=ShellNative.API.WindowFromPoint(point);if(h==null)return 0;var root=User32.INSTANCE.GetAncestor(h,com.sun.jna.platform.win32.WinUser.GA_ROOT);return root==null?0:Pointer.nativeValue(root.getPointer());}
        private static HWND orbWindow(){
            var user=User32.INSTANCE;
            for(HWND orb=null;(orb=user.FindWindowEx(null,orb,"Tauri Window","NEXA"))!=null;){
                var pid=new com.sun.jna.ptr.IntByReference();user.GetWindowThreadProcessId(orb,pid);
                if(NexaProcessIdentity.orb(ProcessHandle.of(pid.getValue()).flatMap(p->p.info().command()).orElse("")))return orb;
            }
            return null;
        }
        /** The one Taskbar NEXA works with: on the monitor that shows the Orb, else the primary one. */
        static HWND activeTaskbar(){
            // The Orb hides itself for a moment around an action; its window still says which monitor it is on.
            var user=User32.INSTANCE;HWND primary=user.FindWindow("Shell_TrayWnd",null);HWND orb=orbWindow();
            if(orb==null)return primary;
            var monitor=user.MonitorFromWindow(orb,2);
            for(HWND bar=null;(bar=user.FindWindowEx(null,bar,"Shell_SecondaryTrayWnd",null))!=null;)
                if(user.IsWindowVisible(bar)&&monitor.equals(user.MonitorFromWindow(bar,2)))return bar;
            return primary;
        }
        @Override public Runnable keepOrbInactive(){
            HWND orb=orbWindow();if(orb==null)return ()->{};
            noActivate(orb,true);presetOrbFocus(orb);return ()->noActivate(orb,false);
        }
        /**
         * The SDK ends its typing on any focus event on the desktop, even one inside a background window. An Orb page
         * that lost its focus takes it back on the next click, so Stop would cut the typing before it could cancel it.
         * Giving the page its thread-local focus up front leaves nothing to change on that click.
         */
        private static void presetOrbFocus(HWND orb){
            var user=User32.INSTANCE;
            if(orb.equals(user.GetForegroundWindow())||user.SendMessageTimeout(orb,0,null,null,2,200,null).longValue()==0)return; // SMTO_ABORTIFHUNG
            var page=new HWND[1];
            user.EnumChildWindows(orb,(child,data)->{var name=new char[64];user.GetClassName(child,name,64);
                if(user.IsWindowVisible(child)&&"Chrome_WidgetWin_1".equals(Native.toString(name)))page[0]=child;return page[0]==null;},null);
            if(page[0]==null)return;
            var own=new WinDef.DWORD(Kernel32.INSTANCE.GetCurrentThreadId());var theirs=new WinDef.DWORD(user.GetWindowThreadProcessId(orb,null));
            if(!user.AttachThreadInput(own,theirs,true))return;
            try{user.SetFocus(page[0]);}finally{user.AttachThreadInput(own,theirs,false);}
        }
        private static void noActivate(HWND window,boolean on){
            long style=User32.INSTANCE.GetWindowLongPtr(window,-20).longValue(),bit=0x08000000L; // GWL_EXSTYLE, WS_EX_NOACTIVATE
            User32.INSTANCE.SetWindowLongPtr(window,-20,Pointer.createConstant(on?style|bit:style&~bit));
        }
        @Override public ShellRole desktopShellIdentity(WindowCandidate candidate){
            HWND taskbar=activeTaskbar();HWND desktop=ShellNative.API.GetShellWindow();String root=System.getenv("SystemRoot");if(root==null||root.isBlank())return ShellRole.NONE;
            return classifyShell(candidate,taskbar==null?0:Pointer.nativeValue(taskbar.getPointer()),desktop==null?0:Pointer.nativeValue(desktop.getPointer()),candidate.hwnd(),Path.of(root));
        }

        @Override
        public ShellRole desktopShellRole(WindowCandidate candidate) {
            HWND taskbar=activeTaskbar();
            HWND desktop=ShellNative.API.GetShellWindow();
            String root=System.getenv("SystemRoot");
            if(root==null || root.isBlank())return ShellRole.NONE;
            return classifyShell(candidate,taskbar==null?0L:Pointer.nativeValue(taskbar.getPointer()),
                    desktop==null?0L:Pointer.nativeValue(desktop.getPointer()),foregroundHwnd(),Path.of(root));
        }

        @Override
        public long foregroundHwnd() {
            return natives.foregroundWindow();
        }
    }

    static final class PowerShellUiaBackend implements UiaBackend {
        // Both tries together must end well before the Server gives up on uia_snapshot (15 s, V37), or a busy page ends the
        // run as unknown instead of UNAVAILABLE, which the model can recover from (1135 Edge run 25a8e5d0).
        static final int NATIVE_SECONDS=8,FALLBACK_SECONDS=4;
        @Override
        public SnapshotResult readSnapshot(WindowCandidate target, BooleanSupplier permit) throws Exception {return readSnapshotPage(target,0,4096,permit);}
        @Override public SnapshotResult readSnapshotPage(WindowCandidate target,int offset,int limit,BooleanSupplier permit)throws Exception{
            return readSnapshotPage(target,offset,limit,permit,false);
        }
        SnapshotResult readSnapshotPage(WindowCandidate target,int offset,int limit,BooleanSupplier permit,boolean cite)throws Exception{
            ScriptOutput res;
            try {res=runUiaScript(target,"snapshot",null,null,offset+","+limit,cite ? "PUBLIC_CITATION" : null,permit,NATIVE_SECONDS);}
            catch(ToolFailure unavailable){
                if(unavailable.code!=Error.DEADLINE_EXCEEDED)throw unavailable;
                WindowsTools.check(permit);
                System.out.println("NEXA UIA snapshot fallback=MANAGED_READ_ONLY reason=NATIVE_DEADLINE");
                return parseSnapshot(runUiaResource(target,"snapshot",null,null,offset+","+limit,null,permit,FALLBACK_SECONDS,"/uia-snapshot-managed.ps1"));
            }
            return parseSnapshot(res);
        }
        SnapshotResult readManagedSnapshot(WindowCandidate target,BooleanSupplier permit)throws Exception {
            return parseSnapshot(runUiaResource(target,"snapshot",null,null,null,null,permit,8,"/uia-snapshot-managed.ps1"));
        }
        SnapshotResult readManagedSnapshot(WindowCandidate target,int offset,int limit,BooleanSupplier permit)throws Exception {
            return parseSnapshot(runUiaResource(target,"snapshot",null,null,offset+","+limit,null,permit,8,"/uia-snapshot-managed.ps1"));
        }
        private static Double scrollPercent(JsonNode value) {
            if (!value.isNumber()) return null;
            double number = value.asDouble();
            return number >= 0 && number <= 100 ? number : null;
        }

        SnapshotResult parseSnapshot(ScriptOutput res)throws Exception {
            if (res.exitCode == 5) return new SnapshotResult(SnapshotState.ELEVATED, List.of(), false);
            if (res.exitCode == 3) return new SnapshotResult(SnapshotState.STALE, List.of(), false);
            if (res.exitCode != 0 || res.stdout.isBlank()) throw new ToolFailure(Error.NATIVE_ERROR);
            JsonNode root = JSON.readTree(res.stdout);
            if (root.path("private").asBoolean()) {
                return new SnapshotResult(SnapshotState.PRIVATE, List.of(), false);
            }
            var refs = new ArrayList<RawRef>();
            JsonNode arr = root.path("refs");
            if (arr.isArray()) {
                for (JsonNode item : arr) {
                    var pats = new ArrayList<String>();
                    if (item.path("patterns").isArray()) {
                        for (JsonNode p : item.path("patterns")) pats.add(p.asText());
                    }
                    refs.add(new RawRef(
                            item.path("runtimeId").asText(""),
                            item.path("kind").asText(""),
                            item.path("name").asText(""),
                            pats, item.path("focused").asBoolean(false), "", "",
                            scrollPercent(item.path("scroll").path("horizontalPercent")),
                            scrollPercent(item.path("scroll").path("verticalPercent")),
                            item.path("toggled").isBoolean() ? item.path("toggled").booleanValue() : null,
                            item.path("selected").isBoolean() ? item.path("selected").booleanValue() : null,
                            item.path("noBounds").isBoolean() && item.path("noBounds").booleanValue(),
                            item.path("expanded").isBoolean() ? item.path("expanded").booleanValue() : null,
                            item.path("inDocument").isBoolean() && item.path("inDocument").booleanValue()));
                }
            }
            // Always overwrite, so an older script's missing field never leaves the previous window's evidence behind.
            lastFocusEvidence = root.has("focus") ? root.path("focus").asText("NONE") : null;
            var texts = new ArrayList<String>();
            root.path("texts").forEach(t -> texts.add(t.asText("")));
            lastTexts = List.copyOf(texts);
            String hostHash = dev.jarvis.shared.protocol.BrowserDestination.hostDigest(root.path("documentHost").asText(null));
            String address = root.path("localCitation").asText(null);
            var citation = dev.jarvis.shared.protocol.BrowserDestination.publicCitation(address, hostHash)
                    ? new LocalCitation(address) : null;
            return new SnapshotResult(SnapshotState.OK, refs, root.path("truncated").asBoolean(), "", hostHash, citation, sliderReadings(root),DocumentSafety.read(root));
        }

        /** MATCHED, CONTAINED, OTHER_PROCESS, UNAVAILABLE or NONE from the last snapshot script; never content. */
        volatile String lastFocusEvidence = "NONE";
        volatile List<String> lastTexts = List.of();

        @Override
        public InvokeState invoke(WindowCandidate target, String runtimeId, String pattern, BooleanSupplier permit) throws Exception {
            return invokeWithParams(target, runtimeId, pattern, null, null, permit);
        }

        @Override
        public InvokeState invokeWithParams(
                WindowCandidate target, String runtimeId, String pattern, String value, String direction, BooleanSupplier permit) throws Exception {
            var res = runUiaScript(target, "invoke", runtimeId, pattern, value, direction, permit, 8);
            if (res.exitCode == 5) return InvokeState.ELEVATED;
            if (res.exitCode == 3) return InvokeState.STALE;
            if (res.exitCode != 0 || res.stdout.isBlank()) return InvokeState.UNVERIFIED;
            JsonNode root = JSON.readTree(res.stdout);
            if (root.path("private").asBoolean()) return InvokeState.PRIVATE;
            return "VERIFIED".equals(root.path("status").asText()) ? InvokeState.VERIFIED : InvokeState.UNVERIFIED;
        }

        record ScriptOutput(int exitCode, String stdout) {}

        static ScriptOutput runUiaScript(
                WindowCandidate target, String action, String runtimeId, String pattern,
                String value, String direction, BooleanSupplier permit, int timeoutSeconds) throws Exception {
            WindowsTools.check(permit);
            return runUiaResource(target,action,runtimeId,pattern,value,direction,permit,timeoutSeconds,"/uia-inspect.ps1");
        }
        private static ScriptOutput runUiaResource(WindowCandidate target,String action,String runtimeId,String pattern,
                String value,String direction,BooleanSupplier permit,int timeoutSeconds,String resource)throws Exception {
            WindowsTools.check(permit);
            var values=new LinkedHashMap<String,String>();
            values.put("NEXA_WINDOW", Long.toString(target.hwnd()));
            values.put("NEXA_WINDOW_PID", Integer.toString(target.pid()));
            values.put("NEXA_UIA_ACTION", action);
            if (runtimeId != null) values.put("NEXA_UIA_RUNTIME_ID", runtimeId);
            if (pattern != null) values.put("NEXA_UIA_PATTERN", pattern);
            if (value != null) values.put("NEXA_UIA_VALUE", value);
            if (direction != null) values.put("NEXA_UIA_DIRECTION", direction);
            else if ("snapshot".equals(action)) values.put("NEXA_UIA_DIRECTION", "");
            String[] parts=scriptParts(resource);
            // Base64 keeps text from a window or the model out of the script itself.
            var code=new StringBuilder();
            values.forEach((name,text)->code.append("$env:").append(name)
                    .append("=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('")
                    .append(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8))).append("'))\n"));
            code.append(parts[1]);
            var helper=resource.equals(INSPECT)?SPARES.poll():null;
            if(helper==null||!helper.process.isAlive())helper=Helper.start(parts[0]);
            if(resource.equals(INSPECT))prewarm();
            return awaitOutput(helper.process,helper.loaded,code.toString().getBytes(StandardCharsets.UTF_8),permit,timeoutSeconds);
        }
        private static final String INSPECT="/uia-inspect.ps1";
        /** What can be loaded ahead (the declarations) and what does the work: the last line, or a whole other script. */
        static String[] scriptParts(String resource)throws IOException {
            try (var script = WindowsUiaInspector.class.getResourceAsStream(resource)) {
                if (script == null) throw new ToolFailure(Error.NATIVE_ERROR);
                String text=new String(script.readAllBytes(),StandardCharsets.UTF_8).replace("\r\n","\n").strip();
                if(!resource.equals(INSPECT))return new String[]{"",text};
                int run=text.lastIndexOf('\n');
                return new String[]{text.substring(0,run),text.substring(run+1)};
            }
        }
        /**
         * Helpers that have already started and compiled the script, waiting on stdin. Starting one takes seconds, using
         * one about half a second. Each still serves exactly one action and is then gone, so permits, deadlines and Stop
         * work as before, and no state is carried over. Two, because a click probes and then invokes. They exit with
         * the Agent, when their stdin closes.
         */
        private static final java.util.concurrent.ArrayBlockingQueue<Helper> SPARES=new java.util.concurrent.ArrayBlockingQueue<>(2);
        static void prewarm() {
            Thread.startVirtualThread(()->{
                synchronized(SPARES) {
                    SPARES.removeIf(h->!h.process.isAlive());
                    try{while(SPARES.remainingCapacity()>0)SPARES.add(Helper.start(scriptParts(INSPECT)[0]));}
                    catch(IOException|ToolFailure e){System.out.println("NEXA UIA helper prewarm failed");}
                }
            });
        }
        private record Helper(Process process,java.util.concurrent.Future<?> loaded) {
            static Helper start(String declarations)throws IOException {
                var shell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
                var builder = new ProcessBuilder(shell.toString(), "-Mta", "-NoProfile", "-NonInteractive", "-Command", "-");
                var env = builder.environment();
                env.keySet().removeIf(k -> !Set.of("systemroot", "windir", "temp", "tmp", "userprofile", "localappdata", "appdata", "path")
                        .contains(k.toLowerCase(Locale.ROOT)));
                env.put("PSModulePath", shell.getParent().resolve("Modules").toString());
                var process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
                var loaded=new java.util.concurrent.FutureTask<Void>(()->{
                    // The blank line ends the last statement, so it is compiled now and not when the work arrives.
                    var stdin=process.getOutputStream();stdin.write((declarations+"\n\n").getBytes(StandardCharsets.UTF_8));stdin.flush();return null;
                });
                Thread.startVirtualThread(loaded);
                return new Helper(process,loaded);
            }
        }
        static ScriptOutput awaitOutput(Process process,byte[] code,BooleanSupplier permit,int timeoutSeconds)throws Exception {
            return awaitOutput(process,java.util.concurrent.CompletableFuture.completedFuture(null),code,permit,timeoutSeconds);
        }
        private static ScriptOutput awaitOutput(Process process,java.util.concurrent.Future<?> loaded,byte[] code,BooleanSupplier permit,int timeoutSeconds)throws Exception {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(Math.max(2,timeoutSeconds));
            var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
            var output=executor.submit(()->{
                try(var stream=process.getInputStream();var bytes=new java.io.ByteArrayOutputStream()){
                    byte[] chunk=new byte[4096];int count;
                    while((count=stream.read(chunk))!=-1){
                        if(bytes.size()+count>dev.jarvis.shared.protocol.AgentProtocol.MAX_MESSAGE_BYTES){process.destroyForcibly();throw new IOException("UIA output exceeds bound");}
                        bytes.write(chunk,0,count);
                    }
                    return bytes.toByteArray();
                }
            });
            var written=executor.submit(()->{try(var stdin=process.getOutputStream()){loaded.get();stdin.write(code);stdin.write('\n');stdin.flush();}return true;});
            try {
                while(System.nanoTime()<deadline){
                    WindowsTools.check(permit);
                    if(process.waitFor(40,TimeUnit.MILLISECONDS)) {
                        byte[] bytes;
                        try{written.get(1,TimeUnit.SECONDS);bytes=output.get(1,TimeUnit.SECONDS);}catch(java.util.concurrent.ExecutionException failed){throw new ToolFailure(Error.NATIVE_ERROR);}
                        return new ScriptOutput(process.exitValue(),new String(bytes,StandardCharsets.UTF_8).strip());
                    }
                }
                throw new ToolFailure(Error.DEADLINE_EXCEEDED);
            }finally{
                if(process.isAlive())process.destroyForcibly();written.cancel(true);output.cancel(true);executor.shutdownNow();
            }
        }

    }
}
