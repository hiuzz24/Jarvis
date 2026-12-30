package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.jarvis.agent.system.Platform;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.WindowTransition;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import dev.jarvis.shared.protocol.ToolProtocol.Execute;
import dev.jarvis.shared.protocol.ToolProtocol.Output;
import dev.jarvis.shared.protocol.ToolProtocol.Result;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.util.Map;
import dev.jarvis.shared.protocol.PendingPublicLink;
import java.util.function.BooleanSupplier;

final class WindowsTools implements AutoCloseable {
    static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    // Optional local launch constraint. Intersects the task pin; it is never a source of authority.
    private final WindowBoundary boundary = WindowBoundary.parse(System.getProperty("nexa.candidate.window"));
    private final NativePointerOverlay pointerOverlay=new NativePointerOverlay();
    java.util.Map<String,Long> pointerOverlayDiagnostics(){return pointerOverlay.diagnostics();}
    private final ManagedSurfaceTools surfaces = new ManagedSurfaceTools();
    ManagedSurfaceTools managedSurfaces(){return surfaces;}
    private final PersonalTabs tabs = new PersonalTabs();
    java.util.List<String> connectedBrowsers(){return tabs.connectedBrowsers();}
    boolean pairedBrowser() { return tabs.port()>0; }
    private final WindowsUiaInspector uia = new WindowsUiaInspector(tabs::connectedBrowsers);
    private final ScreenAnnotator annotator = new ScreenAnnotator(uia);
    private final EmergencyStopArbiter emergencyStop = new EmergencyStopArbiter();
    private final PointerViews pointerViews = new PointerViews(emergencyStop);
    private final WindowInputController windowInput = new WindowInputController(uia, annotator::clear, emergencyStop);
    private final NexaCursorController cursorController = new NexaCursorController(uia, annotator, windowInput);
    private final WindowsVisionCapture vision = new WindowsVisionCapture(tabs::connectedBrowsers, uia);
    private final DesktopControlBackend backend = selectBackend();
    private final HoverPointer reveal = new HoverPointer(new Win32Hover(uia.reactionSource()),
            emergencyStop::physicalInputEpoch, emergencyStop::pointerInputEpoch, () -> inputGuardActive() && !emergencyStop.isStopped());
    private final Win32InputGuard inputGuard;
    private volatile java.util.Map<Long,Long> nativeProcessScope;
    void restrictNativeProcesses(java.util.Map<Long,Long> identities){
        var copy=new java.util.HashMap<>(identities);if(copy.entrySet().stream().anyMatch(e->e.getKey()<=0||e.getValue()<=0))throw new IllegalArgumentException("Process identity required");
        var previous=nativeProcessScope;if(previous!=null)copy.entrySet().removeIf(e->!e.getValue().equals(previous.get(e.getKey())));nativeProcessScope=java.util.Map.copyOf(copy);
        refreshWindowFilter();
    }
    private void refreshWindowFilter() {
        var limited = existingWindow;
        backend.restrictNativeProcesses(new ExistingWindowScope.Filter(w ->
                (boundary == null || boundary.contains(w)) && nativeProcessAllowed(w.pid(), w.processStartEpochMs())
                        && (limited == null || uia.ordinaryWindow(w)), limited));
    }
    private boolean nativeProcessAllowed(long pid,long start){var scope=nativeProcessScope;return scope==null||java.util.Objects.equals(scope.get(pid),start);}
    private boolean nativeWindowAllowed(BrowserWindowActivator.WindowInfo w){return nativeProcessScope==null||ProcessHandle.of(w.pid()).flatMap(p->p.info().startInstant()).map(t->nativeProcessAllowed(w.pid(),t.toEpochMilli())).orElse(false);}


    WindowsTools() {
        this(null);
    }

    WindowsTools(java.util.function.Consumer<String> onEmergencyStop) {
        this(onEmergencyStop, createConfiguredBackend(null));
    }

    private static DesktopControlBackend createConfiguredBackend(DesktopControlBackend unused) {
        return null;
    }

    private DesktopControlBackend selectBackend() {
        String selected = System.getProperty("nexa.desktop.backend",
                System.getenv().getOrDefault("NEXA_DESKTOP_BACKEND", NexaNativeDesktopBackend.ID))
                .strip().toLowerCase(java.util.Locale.ROOT);
        if (CuaDesktopBackend.ID.equals(selected)) {
            String dllProp = System.getProperty("nexa.cua.dll.path",
                    System.getenv().getOrDefault("NEXA_CUA_DLL_PATH",
                            "D:\\jarvis\\.local\\nexa-backend-benchmark-20261223\\drivers\\cua\\bin\\cua-driver-rs-0.84.1-windows-x86_64\\cua_driver_sdk.dll"));
            String profileProp = System.getProperty("nexa.cua.profile.dir",
                    System.getenv().getOrDefault("NEXA_CUA_PROFILE_DIR",
                            "D:\\jarvis\\.local\\nexa-cua-candidate-20261223\\cua-profile"));
            System.out.println("NEXA desktop backend selected: id=cua_sdk transport=" + CuaSdkTransport.TRANSPORT_NAME + " dll=" + dllProp + " profile=" + profileProp);
            WindowsUiaInspector.PowerShellUiaBackend.prewarm();
            return new CuaDesktopBackend(java.nio.file.Path.of(dllProp), java.nio.file.Path.of(profileProp), annotator);
        }
        return new NexaNativeDesktopBackend(uia, vision, windowInput, cursorController);
    }

    private WindowsTools(java.util.function.Consumer<String> onEmergencyStop, DesktopControlBackend ignored) {
        // A fixture-only environment variable must never expose app-specific scripts.
        // Fail closed instead of silently broadening an old managed-only test scope.
        if ("true".equalsIgnoreCase(System.getenv("NEXA_UIA_MANAGED_ONLY"))) uia.restrictWindows(w -> false);
        if (boundary != null) {
            if (!(backend instanceof CuaDesktopBackend)) throw new IllegalStateException("Window boundary requires Cua");
            restrictNativeProcesses(Map.of(boundary.pid(), boundary.started()));
        }
        emergencyStop.setAsyncListener((decision,reason) -> {
            if (onEmergencyStop != null) onEmergencyStop.accept(reason);
            else emergencyStop(reason);
        });
        boolean guardEnabled = "Windows".equals(Platform.current())
                && !"false".equalsIgnoreCase(System.getProperty("jarvis.input.guard", "true"));
        if (guardEnabled) {
            this.inputGuard = new Win32InputGuard(emergencyStop,
                    backend instanceof CuaDesktopBackend cua ? cua.emissionSignals : null);
            this.inputGuard.start();
        } else {
            this.inputGuard = null;
        }
        windowInput.hoverPointer(reveal);
        if (backend instanceof CuaDesktopBackend cua) {
            cua.hoverPointer(reveal);
            cua.observeInputDrain(emergencyStop::lastInjectedEventNanos, this::inputGuardActive,
                    emergencyStop::injectedEventCount, emergencyStop::recentInjectedCadenceNanos);
        }
    }

    String desktopBackendId() {
        return backend.backendId();
    }

    String desktopTransportName() {
        return backend.transportName();
    }

    boolean inputGuardActive() {
        return inputGuard != null && inputGuard.isActive();
    }

    EmergencyStopArbiter emergencyStopArbiter() {
        return emergencyStop;
    }

    WindowsVisionCapture visionCapture() {
        return vision;
    }

    void configureVisionUpload(java.net.http.HttpClient http, int serverPort, java.util.function.Supplier<String> credentialSupplier) {
        backend.configureVisionUpload(http, serverPort, credentialSupplier);
    }

    void clearVisionUpload() {
        backend.clearVisionUpload();
    }
    private final Map<String,Operation> operations=Map.of(
            "open_application",(a,permit)->{
                if(!a.containsKey("applicationId"))throw new ToolFailure(Error.INVALID_ARGUMENTS);
                return InstalledApplications.INSTANCE.launch(a.get("applicationId"),a.get("fingerprint"),permit);
            },
            "browser_open_in",(a,permit)->{
                String url=a.get("url");
                if(!"normal".equals(a.get("mode"))||!dev.jarvis.shared.protocol.BrowserDestination.open(url))throw new ToolFailure(Error.URL_BLOCKED);
                long pid=InstalledApplications.INSTANCE.openBrowser(a.get("applicationId"),a.get("fingerprint"),a.get("browser"),url,permit);
                return JSON.objectNode().put("url",url).put("applicationId",a.get("applicationId")).put("browser",a.get("browser")).put("launchPid",pid);
            },
            "list_open_windows",(a,permit)->backend.listOpenWindows(permit,this::nativeWindowAllowed),
            "uia_snapshot",(a,permit)->backend.uiaSnapshot(a.get("app"),Integer.parseInt(a.getOrDefault("offset","0")),Integer.parseInt(a.getOrDefault("limit","256")),permit,a.containsKey("citation_for")),
            "window_vision_read",(a,permit)->{
                check(permit);
                annotator.clear("VISION_CAPTURE");
                if(!pointerOverlay.hideForCaptureAndAwait())throw new ToolFailure(Error.NATIVE_ERROR);
                try {
                    boolean allowForegroundRecovery = "DRIVE".equalsIgnoreCase(a.getOrDefault("execution_mode", ""));
                    long view = emergencyStop.scrollEpoch();
                    var frame = backend.windowVisionRead(a.get("app"),a.get("payload_ref"),Integer.parseInt(a.getOrDefault("observe_ms","0")),allowForegroundRecovery,permit);
                    pointerViews.capture(frame,view);
                    return frame;
                } finally {
                    pointerOverlay.resumeAfterCapture();
                }
            });

    Result run(Execute request, BooleanSupplier permitted) {
        return run(request, permitted, permitted);
    }

    Result run(Execute request, BooleanSupplier permitted, BooleanSupplier sessionActive) {
        var id = request.requestId();
        if (!dev.jarvis.shared.protocol.DesktopInteractionPolicy.allows(request.toolCode())) return new Result(id,null,Error.UNSUPPORTED_TOOL);
        if (!"Windows".equals(Platform.current())) return new Result(id, null, Error.UNSUPPORTED_PLATFORM);
        try {
            check(permitted);
            var limited = existingWindow;
            if (boundary != null && !boundary.permits(limited != null, request.toolCode()))
                throw new ToolFailure(Error.ACCESS_DENIED);
            if (limited != null ? !limited.accepts(request) : request.task() != null && request.task().windowAnchor() != null)
                throw new ToolFailure(Error.ACCESS_DENIED);
            if(dev.jarvis.shared.protocol.SurfacePointerProtocol.TOOLS.contains(request.toolCode()))return new Result(id,new Output(surfaces.execute(request.toolCode(),request.arguments(),()->permitted.getAsBoolean()&&sessionActive.getAsBoolean())),null);
            if (dev.jarvis.shared.protocol.ToolCatalog.SCREEN_ANNOTATE.equals(request.toolCode())) {
                return new Result(id, new Output(annotator.execute(request.arguments(), permitted, id, sessionActive)), null);
            }
            if (dev.jarvis.shared.protocol.ToolCatalog.WINDOW_INPUT_ACTION.equals(request.toolCode())) {
                String mode = request.arguments().getOrDefault("execution_mode", "DRIVE").strip().toUpperCase(java.util.Locale.ROOT);
                if (!java.util.Set.of("GUIDE", "BACKGROUND").contains(mode) && !inputGuardActive()) {
                    throw new ToolFailure(Error.NATIVE_ERROR);
                }
                var args = request.arguments();
                JsonNode out;
                if ("DRIVE".equals(mode) && backend instanceof CuaDesktopBackend) {
                    out = guardedDrive(emergencyStop, Win32InputGuard::currentCursor, this::inputGuardActive,
                            permitted,sessionActive,(allowed,live) -> desktopAction(id,args,mode,allowed,live));
                } else {
                    out = desktopAction(id,args,mode,permitted,sessionActive);
                }
                backend.markActionOccurred();
                return new Result(id, new Output(out), null);
            }
            var action = operations.get(request.toolCode());
            if (action == null) throw new ToolFailure(Error.UNSUPPORTED_TOOL);
            var taskWindows=webWindowKeys;
            long observationEpoch=emergencyStop.physicalInputEpoch();
            var pending = pendingDocument.getAndSet(null);
            String follow="uia_snapshot".equals(request.toolCode()) ? request.arguments().get(PendingPublicLink.BIND) : null;
            var output = follow==null ? action.run(request.arguments(), permitted)
                    : readAfterLink(follow,permitted,sessionActive);
            if (pending!=null && "uia_snapshot".equals(request.toolCode()) && DocumentReadback.missing(output)) {
                BooleanSupplier active=() -> permitted.getAsBoolean() && sessionActive.getAsBoolean()
                        && !emergencyStop.isStopped() && emergencyStop.physicalInputEpoch()==pending.epoch();
                output=observeSubmittedPage(pending,output,action,request.arguments(),active);
            }
            if (limited != null && "uia_snapshot".equals(request.toolCode())) limited.observe(output, backend, request.arguments().get("app"));
            var refusal=lastRefusal;
            var witness=refusal!=null ? refusal.window()
                    : lastInput==null && resumingInput!=null ? resumingInput.window() : lastInput;
            if (witness!=null && "uia_snapshot".equals(request.toolCode())
                    && output instanceof com.fasterxml.jackson.databind.node.ObjectNode view
                    && "OK".equals(view.path("status").asText()) && permitted.getAsBoolean() && sessionActive.getAsBoolean()) {
                try {
                    var target=backend.observedWindow(view.path("bindingId").asText(),view.path("snapshotId").asText());
                    var bound=witness.readback(view,target,uia.reactionSource());
                    if (refusal==null || refusal.stillLive(target,uia.reactionSource())
                            && currentRefusal(refusal,permitted,sessionActive)) output=bound;
                    var editor=refusal!=null ? refusal.editor() : lastEditor;
                    if (editor!=null && (refusal!=null || lastInput==witness)) {
                        output=editor.observe(output,target,backend::observedEditorId,
                                () -> (refusal!=null ? currentRefusal(refusal,permitted,sessionActive)
                                        : lastEditor==editor && lastInput==witness) && sessionActive.getAsBoolean()
                                        && permitted.getAsBoolean() && !emergencyStop.isStopped()
                                        && emergencyStop.physicalInputEpoch()==editor.epoch()
                                        && uia.reactionSource().foregroundHwnd()==witness.handle(),
                                (w,idRef,active) -> WindowInputController.readEditor(w,idRef,active).orElse(null));
                    }
                    var scroll=lastScroll;
                    if (refusal==null && scroll!=null && scroll.window==witness && lastInput==witness)
                        output=scroll.observe(output,target,backend::observedRuntimeId,
                                () -> lastScroll==scroll && lastInput==witness && sessionActive.getAsBoolean()
                                        && permitted.getAsBoolean() && !emergencyStop.isStopped()
                                        && emergencyStop.physicalInputEpoch()==scroll.epoch
                                        && uia.reactionSource().foregroundHwnd()==witness.handle());
                    var draft=lastDraft==null && resumingInput!=null ? resumingInput.draft() : lastDraft;
                    if (draft!=null && !output.path("reactionTo").has("editorChange"))
                        output=draft.observe(output,target,backend,emergencyStop.physicalInputEpoch(),
                                () -> permitted.getAsBoolean() && sessionActive.getAsBoolean() && !emergencyStop.isStopped());
                } catch (RuntimeException | LinkageError unavailable) {
                    // Do not lose the authorized observation. The Server will not infer a matching window.
                }
            }
            if ("uia_snapshot".equals(request.toolCode()) && output instanceof com.fasterxml.jackson.databind.node.ObjectNode tree
                    && "OK".equals(tree.path("status").asText()) && permitted.getAsBoolean() && sessionActive.getAsBoolean()) {
                var target=backend.observedWindow(tree.path("bindingId").asText(),tree.path("snapshotId").asText());
                corrections.annotate(tree,target,backend::observedEditorId,emergencyStop.physicalInputEpoch());
                if (currentExecutionTask!=null && taskWindows==webWindowKeys && observationEpoch==emergencyStop.physicalInputEpoch())
                    taskWindows.annotate(tree,target,observationEpoch);
            }
            return new Result(id, new Output(output), null);
        } catch (UnconfirmedRelease failure) {
            return new Result(id,null,Error.STOP_UNQUIESCED,failure.progress);
        } catch (ToolFailure failure) {
            return new Result(id, null, failure.code);
        } catch (NoSuchFileException missing) {
            return new Result(id, null, Error.FILE_NOT_FOUND);
        } catch (AccessDeniedException | SecurityException denied) {
            return new Result(id, null, Error.ACCESS_DENIED);
        } catch (FileAlreadyExistsException existing) {
            return new Result(id, null, Error.ALREADY_EXISTS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Result(id, null, Error.CANCELLED);
        } catch (IOException | RuntimeException | LinkageError failed) {
            return new Result(id, null, Error.NATIVE_ERROR);
        } catch (Exception failed) {
            return new Result(id, null, Error.NATIVE_ERROR);
        }
    }

    static final class UnconfirmedRelease extends ToolFailure {
        final JsonNode progress;
        UnconfirmedRelease(JsonNode out) {
            super(Error.STOP_UNQUIESCED);
            var p=out==null ? null : out.get("interruption");
            progress=dev.jarvis.shared.protocol.InputInterruption.valid(p) ? p.deepCopy() : null;
        }
    }

    @FunctionalInterface
    interface DriveOperation {
        JsonNode send(BooleanSupplier allowed, BooleanSupplier live) throws Exception;
    }

    /** Cua needs the same Owner intervention session as native input in addition to its drain observer. */
    static JsonNode guardedDrive(EmergencyStopArbiter guard, java.util.function.Supplier<java.awt.Point> cursor,
                                 BooleanSupplier hookActive, BooleanSupplier permitted, BooleanSupplier sessionActive,
                                 DriveOperation operation) throws Exception {
        check(permitted);
        long epoch = guard.physicalInputEpoch();
        if (!hookActive.getAsBoolean() || !sessionActive.getAsBoolean()
                || !guard.beginGuardedDrive(cursor.get(),epoch))
            throw new ToolFailure(Error.CANCELLED);
        BooleanSupplier live = () -> !guard.isStopped() && hookActive.getAsBoolean() && sessionActive.getAsBoolean();
        BooleanSupplier allowed = () -> live.getAsBoolean() && permitted.getAsBoolean();
        JsonNode result=null;
        try {
            check(allowed);
            result=operation.send(allowed,live);
            return result;
        } finally {
            if (!guard.endGuardedDrive()) throw new UnconfirmedRelease(result);
        }
    }

    private JsonNode desktopAction(java.util.UUID requestId, Map<String,String> args, String mode, BooleanSupplier permitted,
                                   BooleanSupplier sessionActive) throws Exception {
        var continuation=resumingInput;
        var previousDraft=continuation!=null && continuation.draft()!=null && args.containsKey("retry_of")
                ? continuation.draft() : lastDraft;
        var previousChain=lastChain;
        lastChain=null;
        long inputEpoch=emergencyStop.physicalInputEpoch();
        lastDraft=null;
        lastEditor=null;
        lastScroll=null;
        lastInput=null;
        lastRefusal=null;
        pendingLink=null;
        pendingDocument.set(null);
        WindowReaction before=null;
        if (!"GUIDE".equals(mode) && sessionActive.getAsBoolean() && permitted.getAsBoolean()) {
            try {
                var bound=backend instanceof NexaNativeDesktopBackend && args.containsKey("x") && args.containsKey("y")
                        ? uia.visualTarget(args.get("binding_id"),args.get("snapshot_id"),
                                Integer.parseInt(args.get("x")),Integer.parseInt(args.get("y")))
                                .map(WindowsUiaInspector.VisualTarget::window).orElse(null)
                        : backend.observedWindow(args.get("binding_id"),args.get("snapshot_id"));
                before=WindowReaction.begin(args.get("snapshot_id"),bound,uia.reactionSource());
            } catch (RuntimeException | LinkageError unavailable) {
                // Normal backend checks are still mandatory. A failed witness provides no authority.
            }
        }
        if ("DRIVE".equals(mode) && !pointerViews.current(args))
            return observeRefusal(before,args,PointerViews.stale(args),inputEpoch,null,permitted,sessionActive);
        String source=args.get("chain_from");
        BooleanSupplier allowed=permitted;
        if (source!=null) {
            var witness=before;
            boolean first="FIRST".equals(source);
            if (witness==null || !"DRIVE".equals(mode) || !"ROUTINE".equals(args.get("input_policy"))
                    || !first && (previousChain==null || !previousChain.continues(source,witness,inputEpoch)))
                return chainRefusal(args,"CHAIN_WINDOW_CHANGED");
            var windowSource=uia.reactionSource();
            boolean navigation="hotkey".equals(args.get("action"));
            allowed=() -> permitted.getAsBoolean() && sessionActive.getAsBoolean()
                    && !emergencyStop.isStopped() && emergencyStop.physicalInputEpoch()==inputEpoch
                    && (first && !navigation || windowSource.foregroundHwnd()==witness.handle());
            if (!allowed.getAsBoolean()) return chainRefusal(args,"CHAIN_INTERRUPTED");
            if (navigation) {
                var target=backend.observedWindow(args.get("binding_id"),args.get("snapshot_id"));
                String rid=backend.observedRuntimeId(args.get("binding_id"),args.get("snapshot_id"),args.get("ref"));
                var focus=target==null || rid==null || rid.isBlank() ? null
                        : WindowInputController.readNavigation(target,rid,allowed).orElse(null);
                if (!allowed.getAsBoolean() || !chainFocus(focus)) return chainRefusal(args,"CHAIN_FOCUS_CHANGED");
            }
        }
        if (missingReadback && java.util.Set.of("drag","type","type_and_submit").contains(args.get("action"))
                || continuation!=null && !continuation.allows(before,args))
            return chainRefusal(args,"INTERRUPTED_TARGET_CHANGED");
        DraftAppend draft=null;
        EditorReadback editor=null, attemptedEntry=null;
        boolean retry=args.containsKey("retry_of");
        if (retry || "DRIVE".equals(mode) && "type".equals(args.get("action"))
                && "ROUTINE".equals(args.get("input_policy")) && before!=null) {
            var bound=backend.observedWindow(args.get("binding_id"),args.get("snapshot_id"));
            String rid=backend.observedRuntimeId(args.get("binding_id"),args.get("snapshot_id"),args.get("ref"));
            String field=backend.observedEditorId(args.get("binding_id"),args.get("snapshot_id"),args.get("ref"));
            long epoch=emergencyStop.physicalInputEpoch();
            BooleanSupplier active=() -> permitted.getAsBoolean() && sessionActive.getAsBoolean()
                    && !emergencyStop.isStopped() && epoch==emergencyStop.physicalInputEpoch();
            var state=DraftAppend.read(bound,rid==null ? field : rid,active);
            check(active);
            if (retry && (before==null || previousDraft==null || !previousDraft.accepts(bound,rid,args,epoch,state)
                    || uia.reactionSource().foregroundHwnd()!=bound.hwnd())) {
                var refusal=JSON.objectNode().put("status","TARGET_MISMATCH").put("bindingId",args.get("binding_id"))
                        .put("snapshotId",args.get("snapshot_id")).put("ref",args.get("ref"))
                        .put("action",args.get("action")).put("effectClass",args.get("effect_class"))
                        .put("effectOccurred","false").put("verification","NONE").put("reason","DRAFT_READBACK_CHANGED");
                return observeRefusal(before, args, refusal, inputEpoch, null, permitted, sessionActive);
            }
            draft=DraftAppend.begin(bound,rid,args,epoch,state);
            if (rid==null || rid.equals(field)) editor=EditorReadback.begin(before,field,inputEpoch,args,state);
        } else if (before!=null && "DRIVE".equals(mode)
                && ("click".equals(args.get("action")) || "type_and_submit".equals(args.get("action")) && args.containsKey("editor_guard"))
                && args.get("ref")!=null && !args.containsKey("x") && !args.containsKey("y")) {
            String field=backend.observedEditorId(args.get("binding_id"),args.get("snapshot_id"),args.get("ref"));
            var read=EditorReadback.begin(before,field,inputEpoch,args,null);
            if ("click".equals(args.get("action"))) editor=read;
            else attemptedEntry=read;
        }
        if (source!=null && !allowed.getAsBoolean()) return chainRefusal(args,"CHAIN_INTERRUPTED");
        var taskCorrections=corrections;
        var field=before==null || !args.containsKey("ref") || !java.util.Set.of("type","type_and_submit","hotkey").contains(args.get("action"))
                ? null : EntryCorrections.field(before,backend.observedEditorId(args.get("binding_id"),args.get("snapshot_id"),args.get("ref")));
        if (!taskCorrections.admit(field,args,inputEpoch))
            return chainRefusal(args,"ENTRY_CORRECTION_NOT_AVAILABLE");
        // Register before dispatch. The old worker can lose its socket or finish before
        // cancellation reaches it. Only the Server can identify a subsequent continuation.
        interruptedInput.beginning(requestId,before,draft,args.get("action"),System.nanoTime());
        var scroll="DRIVE".equals(mode) && backend instanceof CuaDesktopBackend
                ? ScrollReadback.begin(before,inputEpoch,args,backend::observedRuntimeId) : null;
        boolean hover="hover".equals(args.get("action"));
        final BooleanSupplier actionPermit=allowed;
        BooleanSupplier authorized=hover ? () -> actionPermit.getAsBoolean() && !emergencyStop.isStopped()
                && emergencyStop.physicalInputEpoch()==inputEpoch : allowed;
        var result=sendDesktopAction(args,mode,"DRIVE".equals(mode) ? pointerViews.untilDispatch(args,authorized) : authorized,
                sessionActive,scroll);
        if (!hover && "DRIVE".equals(mode) && reveal.parked()
                && java.util.Set.of("SENT_UNVERIFIED","VERIFIED").contains(result.path("status").asText())) {
            var used=before==null ? null : uia.reactionSource().findWindow(before.handle()).orElse(null);
            reveal.restore(used, () -> actionPermit.getAsBoolean() && sessionActive.getAsBoolean());
        }
        taskCorrections.finish(field,args,result,inputEpoch);
        if (continuation!=null && continuation.action().equals(args.get("action"))) resumingInput=null;
        String state="UNAVAILABLE";
        if (WindowTransition.refusedBeforeInput(result))
            return observeRefusal(before,args,result,inputEpoch,attemptedEntry,allowed,sessionActive);
        if (result!=null && (java.util.Set.of("VERIFIED","SENT_UNVERIFIED").contains(result.path("status").asText())
                || WindowTransition.settledUnknown(result) || WindowTransition.withheldEntry(result))
                && before!=null && before.snapshot().equals(result.path("snapshotId").asText())
                && sessionActive.getAsBoolean() && permitted.getAsBoolean()) {
            try {
                state=before.state(uia.reactionSource());
                lastInput=before;
                if ("TRACKED".equals(state)) {
                    lastDraft=draft;
                    if (scroll!=null && scroll.measured() && "SENT_UNVERIFIED".equals(result.path("status").textValue())
                            && inputEpoch==emergencyStop.physicalInputEpoch() && !emergencyStop.isStopped())
                        lastScroll=scroll;
                    if (inputEpoch==emergencyStop.physicalInputEpoch() && !emergencyStop.isStopped()
                            && java.util.Set.of("VERIFIED","SENT_UNVERIFIED").contains(result.path("status").asText()))
                        lastEditor=editor;
                    if (inputEpoch==emergencyStop.physicalInputEpoch() && !emergencyStop.isStopped())
                        pendingDocument.set(DocumentReadback.submitted(args,result,before,inputEpoch));
                }
                if (source!=null && "TRACKED".equals(state) && inputEpoch==emergencyStop.physicalInputEpoch()
                        && !emergencyStop.isStopped() && java.util.Set.of("VERIFIED","SENT_UNVERIFIED").contains(result.path("status").asText()))
                    lastChain=new WindowReaction.ChainWitness(before,inputEpoch);
            } catch (RuntimeException | LinkageError unavailable) {
                state="UNAVAILABLE";
            }
        }
        return WindowReaction.receipt(result,state);
    }

    // A zero-delivery receipt has no chain, draft or submit continuation. The following
    // UIA read must independently observe this window, and the epoch must still be live.
    private JsonNode observeRefusal(WindowReaction before, Map<String,String> args, JsonNode result,
                                    long epoch, EditorReadback editor, BooleanSupplier permitted,
                                    BooleanSupplier sessionActive) {
        lastRefusal=RefusalRead.capture(before,args,result,epoch,editor,uia.reactionSource(),
                () -> permitted.getAsBoolean() && sessionActive.getAsBoolean()
                        && !emergencyStop.isStopped() && epoch==emergencyStop.physicalInputEpoch());
        return WindowReaction.receipt(result,null);
    }

    private boolean currentRefusal(RefusalRead read,BooleanSupplier permitted,BooleanSupplier sessionActive) {
        return read==lastRefusal && permitted.getAsBoolean() && sessionActive.getAsBoolean()
                && !emergencyStop.isStopped() && read.epoch()==emergencyStop.physicalInputEpoch();
    }

    static boolean chainFocus(WindowInputController.ControlProbe focus) {
        return focus!=null && focus.enabled() && focus.focused() && focus.exactFocus() && !focus.passwordSurface();
    }

    static JsonNode chainRefusal(Map<String,String> args,String reason) {
        return JSON.objectNode().put("status","TARGET_MISMATCH").put("bindingId",args.get("binding_id"))
                .put("snapshotId",args.get("snapshot_id")).put("ref",args.get("ref"))
                .put("action",args.get("action")).put("effectClass",args.get("effect_class"))
                .put("effectOccurred","false").put("verification","NONE").put("reason",reason);
    }

    private JsonNode sendDesktopAction(Map<String,String> args, String mode, BooleanSupplier permitted,
                                       BooleanSupplier sessionActive, ScrollReadback scroll) throws Exception {
        if ("DRIVE".equals(mode)) {
            java.util.UUID taskId = currentExecutionTask;
            if (taskId != null) {
                backend.pointerObserver(pointerOverlay.beginRun(taskId,
                        () -> sessionActive.getAsBoolean() && !emergencyStop.isStopped()
                                && java.util.Objects.equals(currentExecutionTask, taskId)));
            } else {
                backend.pointerObserver(pointerOverlay.begin(() -> permitted.getAsBoolean() && sessionActive.getAsBoolean()));
            }
        }
        if (args.containsKey(dev.jarvis.shared.protocol.SliderTarget.FIELD) && !(backend instanceof CuaDesktopBackend))
            return chainRefusal(args,"SLIDER_BACKGROUND_REQUIRED");
        if (scroll!=null && !args.containsKey("link_policy") && backend instanceof CuaDesktopBackend cua)
            return cua.windowInputAction(args,permitted,sessionActive,scroll);
        if (!args.containsKey("link_policy") || !"DRIVE".equals(mode))
            return backend.windowInputAction(args,permitted,sessionActive);
        String bid = args.get("binding_id"), sid = args.get("snapshot_id");
        var target = backend.observedWindow(bid,sid);
        String rid = backend.observedRuntimeId(bid,sid,args.get("ref"));
        long epoch=emergencyStop.physicalInputEpoch();
        var witness=WindowReaction.begin(sid,target,uia.reactionSource());
        var inspected=witness==null ? null : new DocumentReadback(witness,epoch);
        var outgoing=new java.util.concurrent.atomic.AtomicReference<String>();
        var keys=webWindowKeys;
        var task=currentExecutionTask;
        var receipt=BrowserLinkGuard.click(args,target,rid,() -> permitted.getAsBoolean() && sessionActive.getAsBoolean(),
                (window,ref,active) -> {
                    if (ref!=null) {
                        var source=BrowserLinkGuard.probe(window,ref,active);
                        if (source!=null) outgoing.set(source.documentKey());
                        return source;
                    }
                    if (inspected==null || !documentBound(inspected)) throw new ToolFailure(Error.ACCESS_DENIED);
                    try {
                        return BrowserLinkGuard.probe(window,null,active);
                    } finally {
                        // A changed window or task cannot leave behind a delayed-read capability.
                        if (!documentBound(inspected) || task==null || !task.equals(currentExecutionTask)
                                || keys!=webWindowKeys) throw new ToolFailure(Error.ACCESS_DENIED);
                    }
                }, () -> backend.windowInputAction(args,permitted,sessionActive));
        if (PendingPublicLink.valid(receipt) && inspected!=null && keys==webWindowKeys
                && task!=null && task.equals(currentExecutionTask) && documentBound(inspected)
                && sessionActive.getAsBoolean() && permitted.getAsBoolean()) {
            pendingLink=PendingDocumentRead.bind(task,inspected,outgoing.get(),keys.existing(target,epoch));
        }
        return receipt;
    }

    private JsonNode readAfterLink(String token,BooleanSupplier permitted,BooleanSupplier sessionActive) throws Exception {
        var pending=pendingLink;
        if (pending==null) throw new ToolFailure(Error.ACCESS_DENIED);
        var windows=uia.reactionSource();
        var target=windows.findWindow(pending.window.source().handle()).orElse(null);
        BooleanSupplier bound=() -> pendingLink==pending && permitted.getAsBoolean()
                && sessionActive.getAsBoolean() && documentBound(pending.window);
        if (!bound.getAsBoolean() || !pending.claim(currentExecutionTask,token,target,windows.foregroundHwnd(),
                emergencyStop.physicalInputEpoch())) throw new ToolFailure(Error.ACCESS_DENIED);
        // Read only this HWND; an app name alone could resolve to a different browser/profile.
        return PendingDocumentRead.read(bound,() -> backend.readAfterLink(target,pending.outgoing,bound));
    }

    private boolean documentBound(DocumentReadback pending) {
        if (!dev.jarvis.agent.voice.WindowsDesktop.unlocked() || emergencyStop.isStopped()) return false;
        var windows=uia.reactionSource();
        var live=windows.findWindow(pending.source().handle()).orElse(null);
        return pending.same(live,windows.foregroundHwnd(),emergencyStop.physicalInputEpoch())
                && (boundary==null || boundary.contains(live))
                && nativeProcessAllowed(live.pid(),live.processStartEpochMs())
                && (existingWindow==null || existingWindow.matches(live)) && uia.ordinaryWindow(live);
    }

    /** Read only through an already authorized uia_snapshot. The probe's address
     * never supplies a binding. A new complete snapshot must pass the same checks. */
    private JsonNode observeSubmittedPage(DocumentReadback pending, JsonNode view, Operation snapshot,
                                           Map<String,String> args, BooleanSupplier active) throws Exception {
        check(active);
        var windows=uia.reactionSource();
        var target=backend.observedWindow(view.path("bindingId").asText(),view.path("snapshotId").asText());
        if (!pending.same(target,windows.foregroundHwnd(),emergencyStop.physicalInputEpoch())
                || !uia.ordinaryWindow(target)) return view;
        return pending.reobserve(target,view,active,() -> documentBound(pending),BrowserLinkGuard::probe,
                () -> snapshot.run(args,active), fresh -> {
                    var live=backend.observedWindow(fresh.path("bindingId").asText(),fresh.path("snapshotId").asText());
                    return pending.same(live,windows.foregroundHwnd(),emergencyStop.physicalInputEpoch());
                });
    }

    static void check(BooleanSupplier permitted) {
        if (!permitted.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new ToolFailure(Error.CANCELLED);
    }

    private static int number(Map<String, String> args, String key) { return Integer.parseInt(args.get(key)); }

    void clearPointer() { pointerOverlay.clear(); }
    void clearOverlay(String reason) { annotator.clear(reason); }
    void cancelOverlayForRequest(java.util.UUID requestId) { annotator.cancelRequest(requestId); }
    DesktopControlBackend.StopOutcome cancelActiveInput(java.util.UUID requestId) {
        pendingLink=null;
        lastChain=null;
        lastDraft=null;
        lastEditor=null;
        lastScroll=null;
        pointerOverlay.clear();
        reveal.interrupt();
        surfaces.cancelActive();
        if (requestId != null) {
            var outcome = backend.cancelActive(requestId, "CANCEL_REQUEST");
            System.out.println("NEXA input stop backend=" + outcome.backendId() + " transport=" + outcome.transport()
                    + " state=" + outcome.stopState() + " acked=" + outcome.cancelAcked()
                    + " quiescent=" + outcome.quiescent() + " opAlive=" + outcome.operationStillAlive()
                    + " held=" + outcome.heldInputsAfter());
            observeStopAck(outcome, requestId.toString());
            return outcome;
        }
        return null;
    }
    void revokeOverlay() { reveal.interrupt(); pointerOverlay.clear(); annotator.revokePermission(); }

    private java.util.UUID currentExecutionTask;
    private volatile WindowReaction lastInput;
    record RefusalRead(WindowReaction window,long epoch,EditorReadback editor) {
        boolean stillLive(WindowsUiaInspector.WindowCandidate target, WindowsUiaInspector.WindowSource windows) {
            return target!=null && target.hwnd()==window.handle() && target.pid()==window.pid()
                    && target.processStartEpochMs()==window.start() && target.visible() && !target.iconic()
                    && !target.elevated() && "TRACKED".equals(window.state(windows));
        }

        static RefusalRead capture(WindowReaction before, Map<String,String> args, JsonNode result, long epoch,
                                   EditorReadback editor, WindowsUiaInspector.WindowSource windows,
                                   BooleanSupplier active) {
            if (before==null || !WindowTransition.refusedBeforeInput(result)
                    || !before.snapshot().equals(args.get("snapshot_id"))
                    || !before.snapshot().equals(result.path("snapshotId").textValue())
                    || !result.path("bindingId").asText("").equals(args.get("binding_id"))
                    || !result.path("action").asText("").equals(args.get("action"))
                    || !result.path("ref").asText("").equals(args.get("ref"))
                    || !dev.jarvis.shared.protocol.ToolCatalog.validOutput("window_input_action",result)) return null;
            try {
                if (!active.getAsBoolean() || !"TRACKED".equals(before.state(windows)) || !active.getAsBoolean())
                    return null;
                return new RefusalRead(before,epoch,WindowTransition.unselectedEntry(result) ? editor : null);
            } catch (RuntimeException | LinkageError unavailable) {
                return null;
            }
        }
    }
    private volatile RefusalRead lastRefusal;
    private volatile PendingDocumentRead pendingLink;
    private final java.util.concurrent.atomic.AtomicReference<DocumentReadback> pendingDocument =
            new java.util.concurrent.atomic.AtomicReference<>();
    private volatile WindowReaction.ChainWitness lastChain;
    private volatile DraftAppend lastDraft;
    private volatile EditorReadback lastEditor;
    private volatile EntryCorrections corrections=new EntryCorrections();
    private volatile WebWindowKeys webWindowKeys=new WebWindowKeys();
    private volatile ScrollReadback lastScroll;
    private final InterruptedInput interruptedInput=new InterruptedInput();
    private InterruptedInput.Readback resumingInput;
    private boolean missingReadback;
    private ExistingWindowScope existingWindow;
    boolean prepareForApprovedRequest(dev.jarvis.shared.protocol.ToolProtocol.ExecutionTask task) {
        if (backend instanceof NexaNativeDesktopBackend && windowInput.hasHeldInputs()) {
            windowInput.releaseHeldInputs();
            if (windowInput.hasHeldInputs()) return false;
        }
        if (!emergencyStop.readyForNewTask() || emergencyStop.isStopped() && !emergencyStop.reset()) return false;
        java.util.UUID next=task==null?null:task.id();
        if(!java.util.Objects.equals(currentExecutionTask,next)) {
            lastChain=null;
            pointerOverlay.clear();
            reveal.reset();
            backend.resetObservationState();
            resumingInput=interruptedInput.take(task==null ? null : task.interruptedRequest(),
                    emergencyStop.physicalInputEpoch(),System.nanoTime());
            missingReadback=task!=null && task.interruptedRequest()!=null && resumingInput==null;
            pendingLink=null;
            pendingDocument.set(null);
            lastEditor=null;
            lastScroll=null;
            lastRefusal=null;
            lastInput=resumingInput==null ? null : resumingInput.window();
            lastDraft=resumingInput==null ? null : resumingInput.draft();
            corrections=new EntryCorrections();
            webWindowKeys=new WebWindowKeys();
            currentExecutionTask = next;
            boolean wasLimited = existingWindow != null;
            existingWindow = ExistingWindowScope.start(task, existingWindow, uia.reactionSource());
            if (wasLimited || existingWindow != null) refreshWindowFilter();
        }
        backend.prepareForApprovedRequest(task);
        return !emergencyStop.isStopped();
    }

    DesktopControlBackend.StopOutcome emergencyStop(String reason) {
        lastChain=null;
        lastInput=null;
        lastRefusal=null;
        pendingLink=null;
        pendingDocument.set(null);
        lastDraft=null;
        lastEditor=null;
        lastScroll=null;
        pointerOverlay.clear();
        reveal.interrupt();
        surfaces.cancelActive();
        annotator.clear(reason == null ? "EMERGENCY_STOP" : reason);
        var outcome = backend.emergencyStop(reason == null ? "EMERGENCY_STOP" : reason);
        System.out.println("NEXA emergencyStop backend=" + outcome.backendId() + " transport=" + outcome.transport()
                + " state=" + outcome.stopState() + " acked=" + outcome.cancelAcked()
                + " quiescent=" + outcome.quiescent() + " opAlive=" + outcome.operationStillAlive()
                + " held=" + outcome.heldInputsAfter());
        observeStopAck(outcome, "EMERGENCY:" + (reason == null ? "EMERGENCY_STOP" : reason));
        return outcome;
    }

    private void observeStopAck(DesktopControlBackend.StopOutcome outcome, String request) {
        if (!(backend instanceof CuaDesktopBackend cua)) return;
        final long started = System.nanoTime();
        // Count from the instant the drain was declared quiet, not from when this method runs.
        final Long ackCount = outcome.injectedCountAtAck();
        // Before this line nothing printed for an Orb Stop that arrived after the SDK had already ended the action.
        final long fallbackCount = emergencyStop.injectedEventCount();
        System.out.println("NEXA STOP_ACK request=" + request + " acked=" + outcome.cancelAcked() + " quiescent=" + outcome.quiescent()
                + " ackNs=" + outcome.cancelAckNanos() + " injectedCountAtAck=" + ackCount + " code=" + outcome.errorCode()
                + " ackObservedAtMs=" + System.currentTimeMillis());
        Thread.startVirtualThread(() -> {
            try { Thread.sleep(STOP_MONITOR_MS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            long now = emergencyStop.injectedEventCount();
            long after = now - (ackCount == null ? fallbackCount : ackCount);
            var heldLater = cua.heldInputsNow();
            boolean hook = inputGuardActive();
            System.out.println("NEXA STOP_MONITOR request=" + request + " ackNs=" + outcome.cancelAckNanos() + " injectedEventsAfterAck=" + after
                    + " countBase=" + (ackCount == null ? "LATE_SNAPSHOT" : "ACK_INSTANT")
                    + " heldAfterMonitor=" + heldLater + " windowMs=" + ((System.nanoTime() - started) / 1_000_000)
                    + " hookActive=" + hook + " verdict=" + stopVerdict(outcome, hook, ackCount != null, after, heldLater));
        });
    }

    static final long STOP_MONITOR_MS = 500;

    /**
     * Stop gate for the Orb acceptance run. PASS needs a valid ACK for a Stop that overlapped real input,
     * quiescence, released keys/buttons, an active input hook and zero injected events after the ACK instant.
     * Worker drain is reported separately by the tool runner (NEXA STOP_WORKER).
     */
    static String stopVerdict(DesktopControlBackend.StopOutcome outcome, boolean hookActive, boolean exactBase,
            long injectedAfterAck, java.util.List<String> heldLater) {
        if (!outcome.cancelAcked()) {
            // The action ended before the Stop reached it: no overlap to grade, but input after it is still a failure.
            return java.util.Set.of("NO_ACTIVE_OPERATION", "ACTION_COMPLETED_BEFORE_CANCEL").contains(outcome.errorCode())
                    && outcome.quiescent() && injectedAfterAck <= 0 && heldLater.isEmpty() ? "NOT_EXERCISED" : "FAIL";
        }
        if (!outcome.quiescent() || outcome.operationStillAlive() || !outcome.heldInputsAfter().isEmpty()) return "FAIL";
        if (injectedAfterAck > 0 || !heldLater.isEmpty()) return "FAIL";
        if (!hookActive || !exactBase) return "UNVERIFIED";
        return "PASS";
    }

    @Override public void close() {
        reveal.interrupt();
        interruptedInput.clear();
        corrections=new EntryCorrections();
        webWindowKeys=new WebWindowKeys();
        resumingInput=null;
        lastInput=null;
        lastRefusal=null;
        pendingLink=null;
        pendingDocument.set(null);
        lastDraft=null;
        lastEditor=null;
        lastScroll=null;
        pointerOverlay.close();
        surfaces.close();
        if (inputGuard != null) inputGuard.close();
        backend.close();
        annotator.close();
        tabs.close();
    }

    @FunctionalInterface
    private interface Operation {
        JsonNode run(Map<String, String> arguments, BooleanSupplier permitted) throws Exception;
    }
}
