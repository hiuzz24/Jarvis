package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinDef.WORD;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.platform.win32.WinUser.INPUT;
import com.sun.jna.platform.win32.WinUser.KEYBDINPUT;
import com.sun.jna.platform.win32.WinUser.LASTINPUTINFO;
import com.sun.jna.platform.win32.WinUser.MOUSEINPUT;
import com.sun.jna.win32.StdCallLibrary;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveResult;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveStatus;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolvedControl;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.ToolCatalog;

import java.awt.Point;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Phase 11 permit-bound Windows pointer/keyboard controller.
 * Never touches clipboard or retries after dispatch. Focus can return only from the
 * configured native approval host to an approved bound target. Never fights
 * user mouse/keyboard movement, and verifies effects strictly through UIA post-state readback.
 */
final class WindowInputController {
    private static final int MAX_SEEN_PERMITS = 256;
    private static final int CURSOR_INTERVENTION_PX = 8;
    private static final int SETTLE_ATTEMPTS = 3;
    private static final long SETTLE_INTERVAL_MS = 120L;
    private static final Set<String> EDITABLE_KINDS = Set.of("edit", "combo", "document");

    record ControlProbe(
            Bounds physicalBox,
            Bounds clientBox,
            boolean enabled,
            boolean passwordSurface,
            String stateFingerprint,
            String textValue, boolean focused, boolean allSelected, String selection,
            String editorKind, boolean exactFocus, boolean inDocument) {
        ControlProbe(Bounds physicalBox, Bounds clientBox, boolean enabled, boolean passwordSurface,
                     String stateFingerprint, String textValue, boolean focused, boolean allSelected, String selection) {
            this(physicalBox,clientBox,enabled,passwordSurface,stateFingerprint,textValue,focused,allSelected,selection,
                    "",false,false);
        }

        String editorRefusal(String kind, boolean needFocus, boolean needDocument) {
            if (passwordSurface) return "PASSWORD_FIELD_VISIBLE";
            if (!enabled || !EDITABLE_KINDS.contains(editorKind) || kind!=null && !kind.equals(editorKind))
                return "EDITOR_IDENTITY_UNVERIFIED";
            if (needFocus && (!focused || !exactFocus)) return "EDITABLE_FOCUS_NOT_VERIFIED";
            if (needDocument && !inDocument) return "DOCUMENT_EDITOR_REQUIRED";
            return null;
        }

        ControlProbe(Bounds physicalBox, Bounds clientBox, boolean enabled, boolean passwordSurface,
                String stateFingerprint, String textValue, boolean focused, boolean allSelected) {
            this(physicalBox,clientBox,enabled,passwordSurface,stateFingerprint,textValue,focused,allSelected,null);
        }
        ControlProbe(Bounds physicalBox, Bounds clientBox, boolean enabled, boolean passwordSurface,
                String stateFingerprint, String textValue, boolean focused) {
            this(physicalBox, clientBox, enabled, passwordSurface, stateFingerprint, textValue, focused, false);
        }

        // A full entry is a single line. A return or tab in the payload could submit or move focus before readback.
        String entryRefusal(String text) {
            if (text == null || text.isEmpty() || text.codePoints().anyMatch(Character::isISOControl)) return "SINGLE_LINE_ENTRY_REQUIRED";
            if (textValue == null) return "ENTRY_VALUE_UNAVAILABLE";
            if (!textValue.isEmpty() && !allSelected) return "ENTRY_NOT_SELECTED";
            return null;
        }

        String submitRefusal(String expected) {
            if (!enabled || passwordSurface || !focused) return "CONTROL_LOST_FOCUS_BEFORE_SUBMIT";
            if (textValue == null) return "ENTRY_VALUE_UNAVAILABLE";
            return textValue.equals(expected) ? null : "ENTRY_VALUE_MISMATCH";
        }

        ControlProbe(Bounds physicalBox, Bounds clientBox, boolean enabled, boolean passwordSurface,
                String stateFingerprint, String textValue) {
            this(physicalBox, clientBox, enabled, passwordSurface, stateFingerprint, textValue, true);
        }
    }

    interface TargetResolver {
        default String shellRole(WindowCandidate window){return "NONE";}
        default Optional<WindowsUiaInspector.VisualTarget> visualTarget(String bid,String sid,int x,int y){return Optional.empty();}
        default boolean observesDesktopNavigation(WindowCandidate source,long previousForeground,BooleanSupplier permit)throws Exception{return false;}
        default boolean observesDesktopNavigation(WindowCandidate source,long previousForeground,String role,BooleanSupplier permit)throws Exception{return observesDesktopNavigation(source,previousForeground,permit);}
        ResolveResult resolve(String bindingId, String snapshotId, String ref);
        void invalidate(String bindingId);
    }

    record HitWindowInfo(long hwnd, int pid, long ownerHwnd, long rootOwnerHwnd, boolean flyoutOrPopup, String title) {}
    record ObscuredHit(long topHwnd, int topPid, String topTitle) {}

    enum ActivationOutcome { ACTIVATED, OS_REFUSED, UNSUPPORTED }

    interface SurfaceProbe {
        boolean desktopUnlocked();
        long foregroundHwnd();
        Point cursorPos();
        long lastInputTickMs();
        Optional<ControlProbe> inspectControl(WindowCandidate target, String runtimeId, BooleanSupplier permit) throws Exception;
        default ElementClick clickPoint(WindowCandidate target,String runtimeId,ControlProbe control,
                                        BooleanSupplier active) throws Exception {
            return ElementClick.refused(ElementClick.UNVERIFIED);
        }
        default Optional<ControlProbe> inspectEditor(WindowCandidate target, String id, BooleanSupplier permit) throws Exception {
            return inspectControl(target,id,permit);
        }

        long windowAtPoint(int physicalX, int physicalY);
        default Optional<HitWindowInfo> describeWindow(long hwnd) { return Optional.empty(); }
        default Optional<Bounds> windowGeometry(WindowCandidate target){return Optional.empty();}
        default boolean textFocusConfirmed(WindowCandidate target){return false;}
        default boolean passwordSurface(WindowCandidate target,BooleanSupplier permit)throws Exception{return false;}
        default boolean approvalHostForeground() { return false; }
        default boolean returnApprovedFocus(WindowCandidate target, BooleanSupplier permit) throws Exception { return false; }
        default ActivationOutcome activateBoundWindow(WindowCandidate target, BooleanSupplier permit) throws Exception {
            return ActivationOutcome.UNSUPPORTED;
        }
    }

    interface InputSender {
        void clickAt(int physicalX, int physicalY);
        default void rightClickAt(int x,int y){throw new UnsupportedOperationException("RIGHT_CLICK_UNSUPPORTED");}
        default void scrollAt(int physicalX, int physicalY, String direction) { throw new UnsupportedOperationException("SCROLL_UNSUPPORTED"); }
        void typeUnicode(String text);
        default void typeUnicodeInterruptibly(String text, BooleanSupplier keepGoing) {
            if (!keepGoing.getAsBoolean()) throw new IllegalStateException("INPUT_INTERRUPTED");
            typeUnicode(text);
        }
        default void typeTracked(String text, BooleanSupplier allowed, InputEmission emission) {
            emission.send(text,this,allowed);
        }
        void sendHotkey(String chord);
        default void movePointer(int x,int y){throw new UnsupportedOperationException("POINTER_MOVE_UNSUPPORTED");}
        default void pressLeft(){throw new UnsupportedOperationException("POINTER_PRESS_UNSUPPORTED");}
        default boolean releasePointer(){releaseHeldInputs();return false;}
        default void releaseHeldInputs() {}
        default boolean hasHeldInputs() { return false; }
    }

    interface Sleeper {
        void sleepMillis(long millis) throws InterruptedException;
    }

    private final TargetResolver resolver;
    private final SurfaceProbe probe;
    private final InputSender sender;
    private final Sleeper sleeper;
    private final Runnable clearOverlay;
    private final EmergencyStopArbiter arbiter;
    private HoverPointer hoverPointer;
    void hoverPointer(HoverPointer pointer) { hoverPointer=pointer; }
    private final Set<String> seenPermits = Collections.newSetFromMap(new LinkedHashMap<>(64, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > MAX_SEEN_PERMITS;
        }
    });

    WindowInputController(WindowsUiaInspector uia) {
        this(uia, () -> {});
    }

    WindowInputController(WindowsUiaInspector uia, Runnable clearOverlay) {
        this(uia, clearOverlay, new EmergencyStopArbiter());
    }

    WindowInputController(WindowsUiaInspector uia, Runnable clearOverlay, EmergencyStopArbiter arbiter) {
        this(new TargetResolver() {
            @Override public String shellRole(WindowCandidate window){return uia.desktopShellRole(window).name();}
            @Override public Optional<WindowsUiaInspector.VisualTarget> visualTarget(String bid,String sid,int x,int y){return uia.visualTarget(bid,sid,x,y);}
            @Override public boolean observesDesktopNavigation(WindowCandidate source,long previousForeground,String role,BooleanSupplier permit)throws Exception{return uia.observesDesktopNavigation(source,previousForeground,WindowsUiaInspector.ShellRole.valueOf(role),permit);}
            @Override
            public ResolveResult resolve(String bindingId, String snapshotId, String ref) {
                return uia.resolveForInput(bindingId, snapshotId, ref);
            }

            @Override
            public void invalidate(String bindingId) {
                uia.invalidateBinding(bindingId);
            }
        }, new Win32SurfaceProbe(), new Win32InputSender(), Thread::sleep, clearOverlay, arbiter);
    }

    WindowInputController(TargetResolver resolver, SurfaceProbe probe, InputSender sender, Sleeper sleeper) {
        this(resolver, probe, sender, sleeper, () -> {}, new EmergencyStopArbiter());
    }

    WindowInputController(TargetResolver resolver, SurfaceProbe probe, InputSender sender, Sleeper sleeper, Runnable clearOverlay) {
        this(resolver, probe, sender, sleeper, clearOverlay, new EmergencyStopArbiter());
    }

    WindowInputController(
            TargetResolver resolver, SurfaceProbe probe, InputSender sender, Sleeper sleeper,
            Runnable clearOverlay, EmergencyStopArbiter arbiter) {
        this.resolver = resolver;
        this.probe = probe;
        this.sender = sender;
        this.sleeper = sleeper;
        this.clearOverlay = clearOverlay == null ? () -> {} : clearOverlay;
        this.arbiter = arbiter == null ? new EmergencyStopArbiter() : arbiter;
    }

    void releaseHeldInputs() {
        sender.releaseHeldInputs();
    }
    boolean hasHeldInputs() { return sender.hasHeldInputs(); }
    void pointerObserver(java.util.function.Consumer<NativePointerOverlay.Event> observer){
        if(sender instanceof Win32InputSender nativeSender) nativeSender.observer=observer;
        if(hoverPointer!=null) hoverPointer.observe(observer);
    }


    JsonNode execute(Map<String, String> args, BooleanSupplier permit) throws Exception {
        var emission=new InputEmission();
        var out=emission.decorateClick(executeChecked(args,permit,emission));
        if (dev.jarvis.shared.protocol.WindowTransition.withheldEntry(out) && permit.getAsBoolean() && !arbiter.isStopped()) return out;
        if (emission.mayHaveTyped() && !out.has("interruption") && "UNKNOWN".equals(out.path("status").asText()))
            return emission.interrupted(out,args.getOrDefault("text",""));
        return out;
    }

    private JsonNode executeChecked(Map<String,String> args,BooleanSupplier permit,InputEmission emission) throws Exception {
        String bindingId = args.getOrDefault("binding_id", "");
        String snapshotId = args.getOrDefault("snapshot_id", "");
        String ref = args.getOrDefault("ref", "");
        String action = args.getOrDefault("action", "");
        String effectClass = args.getOrDefault("effect_class", "");
        String text = args.getOrDefault("text", "");
        String permitId = args.getOrDefault("permit_id", "");
        String expectedDirection = args.getOrDefault("expected_direction", "");
        if ("scroll".equals(action) && !Set.of("up","down","left","right").contains(text)) return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "INVALID_SCROLL_DIRECTION");

        if (permitId.isBlank() || !permitId.matches("^inp_[0-9a-f]{32}$")) {
            return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PERMIT_REQUIRED");
        }
        synchronized (seenPermits) {
            if (!seenPermits.add(permitId)) {
                return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PERMIT_REPLAYED");
            }
        }
        if (!permit.getAsBoolean()) {
            return result("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
        }
        if (!probe.desktopUnlocked()) {
            return result("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "DESKTOP_LOCKED_OR_UAC");
        }

        if("ROUTINE".equals(args.get("input_policy"))
                && (dev.jarvis.shared.protocol.WindowInputSafety.requiresReview(args.getOrDefault("consequence",""))
                    || dev.jarvis.shared.protocol.WindowInputSafety.mechanicalConsequence(action, text)
                        != dev.jarvis.shared.protocol.WindowInputSafety.Consequence.NONE))
            return result("TARGET_MISMATCH",bindingId,snapshotId,ref,action,effectClass,"false","NONE","CONSEQUENCE_REQUIRES_REVIEW");
        final boolean elementClick=Set.of("click","right_click","double_click").contains(action);
        if (args.containsKey("x")) {
            if (elementClick) System.out.println("NEXA click source=IMAGE_PIXELS hit=UNCHANGED");
            return new VisualInputController(resolver,probe,sender,sleeper,clearOverlay,arbiter).execute(args,permit,hoverPointer);
        }
        ResolveResult resolved = resolver.resolve(bindingId, snapshotId, ref);
        if (resolved == null || resolved.status() == ResolveStatus.STALE_TARGET) {
            return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE",
                    resolved == null ? "BINDING_EXPIRED_OR_STALE" : resolved.reason());
        }
        if (resolved.status() == ResolveStatus.UAC_SECURE_DESKTOP) {
            return result("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", resolved.reason());
        }

        ResolvedControl control = resolved.control();
        WindowCandidate window = control.window();
        if(dev.jarvis.shared.protocol.WindowInputSafety.blocked(window.exePath()))
            return result("TARGET_MISMATCH",bindingId,snapshotId,ref,action,effectClass,"false","NONE","CODE_EXECUTION_BLOCKED");
        if("ROUTINE".equals(args.get("input_policy")) && !dev.jarvis.shared.protocol.WindowInputSafety.routineControl(
                window.exePath(),control.kind(),action,effectClass,text) && !dev.jarvis.shared.protocol.WindowInputSafety.routineShellToggle(window.exePath(),resolver.shellRole(window),control.kind(),control.name(),control.patterns(),action,effectClass,text) && !dev.jarvis.shared.protocol.WindowInputSafety.routineShellSelection(window.exePath(),resolver.shellRole(window),control.kind(),control.name(),control.patterns(),action,effectClass,text))
            return result("TARGET_MISMATCH",bindingId,snapshotId,ref,action,effectClass,"false","NONE","ROUTINE_CONTROL_CHANGED");
        if (("type".equals(action) || "type_and_submit".equals(action)) && !EDITABLE_KINDS.contains(control.kind())) {
            return result("TARGET_MISMATCH", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CONTROL_NOT_EDITABLE");
        }

        final boolean needsEditor = args.containsKey("editor_guard");
        // One physical input epoch spans the probes, focus click and typing permit.
        final long editorEpoch=arbiter.physicalInputEpoch();
        var baseline = InputBaseline.read(arbiter, probe, editorEpoch);

        Optional<ControlProbe> preOpt = probe.inspectControl(window, control.runtimeId(), permit);
        if (preOpt.isEmpty()) {
            resolver.invalidate(bindingId);
            return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CONTROL_NOT_FOUND");
        }
        ControlProbe pre = preOpt.get();
        if (pre.passwordSurface()) {
            return result("PRIVATE", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PASSWORD_FIELD_VISIBLE");
        }
        if (!pre.enabled()) {
            return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CONTROL_DISABLED");
        }

        // A pointer click is targeted by fresh UIA bounds and the unobscured hit-test below.
        // It may itself activate the target; keyboard/scroll actions retain the focus gate.
        final boolean selectInEditor = "hotkey".equals(action) && EDITABLE_KINDS.contains(control.kind())
                && dev.jarvis.shared.protocol.KeyboardChord.isSelectAll(text);
        final boolean requiresForeground = selectInEditor || Set.of("type","type_and_submit").contains(action);

        // An explicit, one-use DRIVE approval may return focus from our verified
        // native approval host, never from another application. All ordinary
        // target, privacy, cancellation and intervention checks still apply.
        if (requiresForeground && probe.foregroundHwnd() != window.hwnd()) {
            if (!probe.approvalHostForeground()) {
                return result("FOCUS_CHANGED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "FOREGROUND_CHANGED");
            }
            if (!permit.getAsBoolean() || !probe.desktopUnlocked() || baseline.intervened(arbiter, probe)) {
                return result("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "FOCUS_RETURN_CANCELLED");
            }
            long physicalEpoch = arbiter.physicalInputEpoch();
            if (arbiter.isStopped()) return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OWNER_YIELD");
            boolean focusReturned;
            if (!beginDispatch(needsEditor,baseline.cursor(),editorEpoch))
                return new EditorFocus.Result(null,"ENTRY_CANCELLED",false).receipt(args);
            try {
                focusReturned = probe.returnApprovedFocus(window, permit);
            } finally {
                endDispatch(needsEditor);
            }
            if (arbiter.physicalInputEpoch() != physicalEpoch || arbiter.isStopped()) {
                return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OWNER_INPUT_DURING_FOCUS_RETURN");
            }
            if (!focusReturned || probe.foregroundHwnd() != window.hwnd()) {
                return result("FOCUS_CHANGED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "APPROVAL_FOCUS_RETURN_FAILED");
            }
            var live = resolver.resolve(bindingId, snapshotId, ref);
            if (live == null || live.status() != ResolveStatus.OK || !control.runtimeId().equals(live.control().runtimeId())) {
                return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "WINDOW_CHANGED");
            }
            var afterFocus = probe.inspectControl(window, control.runtimeId(), permit);
            if (afterFocus.isEmpty() || afterFocus.get().passwordSurface() || !afterFocus.get().enabled()) {
                return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CONTROL_CHANGED_AFTER_FOCUS");
            }
            if (arbiter.physicalInputEpoch() != physicalEpoch || arbiter.isStopped()) return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OWNER_INPUT_DURING_FOCUS_RETURN");
            pre = afterFocus.get();
            // UIA focus may inject OS input. Rebase only after hardware input and
            // emergency-stop checks above, then keep the ordinary final gates.
            baseline = InputBaseline.read(arbiter, probe, editorEpoch);
        }

        final boolean inDocument = args.getOrDefault("editor_guard","").endsWith("DOCUMENT");
        if (needsEditor) {
            Point cursor=baseline.cursor();
            var editorBaseline=baseline;
            boolean[] clicked={false};
            BooleanSupplier active=() -> permit.getAsBoolean() && !arbiter.isStopped()
                    && editorEpoch==arbiter.physicalInputEpoch() && !Thread.currentThread().isInterrupted();
            EditorFocus.Check check=() -> {
                if (!probe.desktopUnlocked()) return "DESKTOP_LOCKED_OR_UAC";
                if (probe.foregroundHwnd()!=window.hwnd()
                        || !sameEditable(control,resolver.resolve(bindingId,snapshotId,ref))) return "EDITOR_WINDOW_CHANGED";
                if (!clicked[0] && editorBaseline.intervened(arbiter, probe)) return "OWNER_YIELD";
                return active.getAsBoolean() ? null : "ENTRY_CANCELLED";
            };
            var focus=EditorFocus.prepare(args,control.kind(),active,check,
                    () -> probe.inspectEditor(window,control.runtimeId(),active).orElse(null),
                    local -> {
                        clearOverlay.run();
                        var pick=probe.clickPoint(window,control.runtimeId(),local,active);
                        if (pick.reason()!=null) return pick.reason();
                        var point=pick.point();
                        if (point==null || findObscuredAt(window,point.x,point.y).isPresent()) return "TARGET_OBSCURED";
                        String refused=check.gap();
                        if (refused!=null) return refused;
                        if (!arbiter.beginGuardedDrive(cursor,editorEpoch)) return "ENTRY_CANCELLED";
                        try {
                            if (!active.getAsBoolean() || !probe.desktopUnlocked()
                                    || probe.foregroundHwnd()!=window.hwnd()) return "ENTRY_CANCELLED";
                            clicked[0]=true;
                            sender.clickAt(point.x,point.y);
                        } catch (RuntimeException failure) {
                            sender.releaseHeldInputs();
                            throw failure;
                        } finally {
                            endDispatch(true);
                        }
                        return null;
                    });
            if (focus.refusal()!=null) {
                resolver.invalidate(bindingId);
                return focus.receipt(args);
            }
            pre=focus.control();
            baseline = InputBaseline.read(arbiter, probe, editorEpoch);
            if (!active.getAsBoolean()) return new EditorFocus.Result(null,"ENTRY_CANCELLED",clicked[0]).receipt(args);
        }
        if (requiresForeground && !pre.focused()) {
            return result("TARGET_MISMATCH", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CONTROL_NOT_FOCUSED");
        }
        final boolean keyboardAction = Set.of("type", "type_and_submit", "hotkey").contains(action);
        Point targetPoint = null;
        if ("hover".equals(action) && probe.foregroundHwnd() != window.hwnd())
            return HoverPointer.refused(args,"HOVER_FOREGROUND_OR_POINT_CHANGED");
        if (!keyboardAction) {
            targetPoint = safeTargetPoint(pre.physicalBox(), pre.clientBox());
            clearOverlay.run();
            var obscured = targetPoint == null ? Optional.<ObscuredHit>empty() : findObscuredAt(window, targetPoint.x, targetPoint.y);
            if (!"hover".equals(action) && (targetPoint == null || obscured.isPresent()) && (probe.foregroundHwnd() != window.hwnd() || window.iconic())) {
                if (!permit.getAsBoolean()) {
                    return result("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
                }
                if (!probe.desktopUnlocked()) {
                    return result("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "DESKTOP_LOCKED_OR_UAC");
                }
                if (arbiter.isStopped()) {
                    return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OWNER_YIELD");
                }
                if (baseline.intervened(arbiter, probe)) {
                    resolver.invalidate(bindingId);
                    return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "USER_INPUT_DETECTED");
                }
                ResolveResult preAct = resolver.resolve(bindingId, snapshotId, ref);
                if (preAct == null || preAct.status() != ResolveStatus.OK
                        || preAct.control().window().hwnd() != window.hwnd()
                        || preAct.control().window().pid() != window.pid()
                        || preAct.control().window().processStartEpochMs() != window.processStartEpochMs()) {
                    return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "WINDOW_CHANGED");
                }
                long physicalEpoch = arbiter.physicalInputEpoch();
                ActivationOutcome activation;
                arbiter.beginSession(ExecutionMode.DRIVE, baseline.cursor());
                arbiter.beginInjection();
                try {
                    activation = probe.activateBoundWindow(window, permit);
                } finally {
                    arbiter.endInjection(System.currentTimeMillis());
                    arbiter.endSession();
                }
                if (arbiter.physicalInputEpoch() != physicalEpoch || arbiter.isStopped()) {
                    return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OWNER_INPUT_DURING_ACTIVATION");
                }
                if (!permit.getAsBoolean()) {
                    return result("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
                }
                if (!probe.desktopUnlocked()) {
                    return result("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "DESKTOP_LOCKED_OR_UAC");
                }
                if (activation == ActivationOutcome.OS_REFUSED
                        || (activation == ActivationOutcome.ACTIVATED && probe.foregroundHwnd() != window.hwnd())) {
                    return withObscuredHit(
                            result("FOCUS_CHANGED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "FOREGROUND_ACTIVATION_FAILED"),
                            obscured.orElse(null));
                }
                if (activation == ActivationOutcome.ACTIVATED) {
                    var live = resolver.resolve(bindingId, snapshotId, ref);
                    if (live == null || live.status() != ResolveStatus.OK || !control.runtimeId().equals(live.control().runtimeId())) {
                        return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "WINDOW_CHANGED");
                    }
                    var afterAct = probe.inspectControl(window, control.runtimeId(), permit);
                    if (afterAct.isEmpty() || !afterAct.get().enabled()) {
                        return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CONTROL_CHANGED_AFTER_ACTIVATION");
                    }
                    if (afterAct.get().passwordSurface()) {
                        return result("PRIVATE", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PASSWORD_FIELD_VISIBLE");
                    }
                    if (arbiter.physicalInputEpoch() != physicalEpoch || arbiter.isStopped()) {
                        return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "OWNER_INPUT_DURING_ACTIVATION");
                    }
                    pre = afterAct.get();
                    baseline = InputBaseline.read(arbiter, probe, editorEpoch);
                    targetPoint = safeTargetPoint(pre.physicalBox(), pre.clientBox());
                    obscured = targetPoint == null ? Optional.empty() : findObscuredAt(window, targetPoint.x, targetPoint.y);
                }
            }
            if (elementClick || "hover".equals(action)) {
                var picked=probe.clickPoint(window,control.runtimeId(),pre,permit);
                if (picked.reason()!=null) {
                    ElementClick.log("NATIVE",picked.reason());
                    resolver.invalidate(bindingId);
                    if ("hover".equals(action) && ElementClick.COVERED.equals(picked.reason()))
                        return HoverPointer.refused(args,"HOVER_FOREGROUND_OR_POINT_CHANGED");
                    String status="PASSWORD_FIELD_VISIBLE".equals(picked.reason()) ? "PRIVATE" : "STALE_TARGET";
                    return result(status,bindingId,snapshotId,ref,action,effectClass,"false","NONE",picked.reason());
                }
                targetPoint=picked.point();
                if (elementClick && "button".equals(control.kind())) emission.buttonScope(picked.buttonScope());
                ElementClick.log("NATIVE",picked.alternate() ? "EXPOSED" : "CENTER");
                obscured=targetPoint==null ? Optional.empty() : findObscuredAt(window,targetPoint.x,targetPoint.y);
            }
            if (targetPoint == null) {
                return result("TARGET_MISMATCH", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "BOUNDS_OUT_OF_CLIENT");
            }
            if (obscured.isPresent()) {
                return withObscuredHit(
                        result("TARGET_MISMATCH", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "TARGET_OBSCURED"),
                        obscured.get());
            }
        } else {
            clearOverlay.run();
        }

        // Final immediate pre-dispatch gate: cancellation, lock/UAC, focus, live target, user intervention.
        if (!permit.getAsBoolean()) {
            return result("CANCELLED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "CANCELLED");
        }
        if (!probe.desktopUnlocked()) {
            return result("UAC_SECURE_DESKTOP", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "DESKTOP_LOCKED_OR_UAC");
        }
        ResolveResult recheck = resolver.resolve(bindingId, snapshotId, ref);
        if (recheck == null || recheck.status() != ResolveStatus.OK) {
            String status = (recheck != null && recheck.status() == ResolveStatus.UAC_SECURE_DESKTOP)
                    ? "UAC_SECURE_DESKTOP" : "STALE_TARGET";
            return result(status, bindingId, snapshotId, ref, action, effectClass, "false", "NONE",
                    recheck == null ? "WINDOW_CHANGED" : recheck.reason());
        }
        if (elementClick && !sameEditable(control,recheck))
            return result("STALE_TARGET",bindingId,snapshotId,ref,action,effectClass,"false","NONE","WINDOW_CHANGED");
        if (needsEditor && !sameEditable(control,recheck))
            return new EditorFocus.Result(null,"EDITOR_WINDOW_CHANGED",true).receipt(args);
        if (requiresForeground && probe.foregroundHwnd() != window.hwnd()) {
            return result("FOCUS_CHANGED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "FOREGROUND_CHANGED");
        }
        if (arbiter.isStopped()) {
            resolver.invalidate(bindingId);
            String st = arbiter.lastDecision() == EmergencyStopArbiter.Decision.OWNER_YIELD ? "USER_INTERVENED" : "CANCELLED";
            return result(st, bindingId, snapshotId, ref, action, effectClass, "false", "NONE",
                    arbiter.lastDecision() == EmergencyStopArbiter.Decision.OWNER_YIELD ? "OWNER_YIELD" : "EMERGENCY_STOP");
        }
        if (baseline.intervened(arbiter, probe)) {
            resolver.invalidate(bindingId);
            return result("USER_INTERVENED", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "USER_INPUT_DETECTED");
        }

        // Single-shot dispatch. Never retry once input emission begins; tag all events as NEXA-injected
        // and always release held keys/buttons on exception or stop.
        final long dispatchOwnerEpoch = editorEpoch;
        final long beforeDispatchForeground=probe.foregroundHwnd();
        final String sourceRoleAtDispatch=resolver.shellRole(window);
        if ("drag".equals(action)) {
            return new WindowDragController(resolver,probe,sender,sleeper,arbiter).execute(bindingId,snapshotId,ref,text,effectClass,window,control,pre,permit,baseline);
        }
        if ("type_and_submit".equals(action)) {
            if (!sameEditable(control, recheck)) return result("STALE_TARGET", bindingId, snapshotId, ref, action,
                    effectClass, "false", "NONE", "ENTRY_TARGET_CHANGED");
            String refusal = pre.entryRefusal(text);
            if (refusal != null) return withSubmitReceipt(
                    result("TARGET_MISMATCH", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", refusal),
                    "NOT_SENT", "NOT_SENT");
            showBesideEditor(pre);
            return executeTypeAndSubmit(
                    bindingId, snapshotId, ref, action, effectClass, text,
                    window, control, permit, dispatchOwnerEpoch, baseline.cursor(), needsEditor, inDocument, emission, EntryVerification.routine(args));
        }
        if (elementClick && findObscuredAt(window,targetPoint.x,targetPoint.y).isPresent()) {
            resolver.invalidate(bindingId);
            return result("STALE_TARGET",bindingId,snapshotId,ref,action,effectClass,"false","NONE",ElementClick.COVERED);
        }
        if (!beginDispatch(needsEditor,baseline.cursor(),dispatchOwnerEpoch))
            return new EditorFocus.Result(null,"ENTRY_CANCELLED",true).receipt(args);
        try {
            switch (action) {
                case "click" -> sender.clickAt(targetPoint.x, targetPoint.y);
                case "right_click" -> sender.rightClickAt(targetPoint.x,targetPoint.y);
                case "double_click" -> {sender.clickAt(targetPoint.x,targetPoint.y);WindowsTools.check(permit);if(arbiter.isStopped()||arbiter.physicalInputEpoch()!=dispatchOwnerEpoch)throw new IllegalStateException("INTERRUPTED");sender.clickAt(targetPoint.x,targetPoint.y);}
                case "hover" -> {
                    if (hoverPointer==null) return HoverPointer.refused(args,"HOVER_BOUND_WINDOW_REQUIRED");
                    Point at=targetPoint;
                    var original=pre;
                    BooleanSupplier live=()->permit.getAsBoolean() && !arbiter.isStopped()
                            && arbiter.physicalInputEpoch()==editorEpoch && probe.desktopUnlocked();
                    try {
                        return hoverPointer.reveal(args,window,at,live,() -> {
                            if (!sameEditable(control,resolver.resolve(bindingId,snapshotId,ref))) return false;
                            var hit=probe.clickPoint(window,control.runtimeId(),original,live);
                            return hit.reason()==null && at.equals(hit.point());
                        });
                    } finally { resolver.invalidate(bindingId); }
                }
                case "scroll" -> {for(int notch=0;notch<Integer.parseInt(args.getOrDefault("steps","1"));notch++){WindowsTools.check(permit);if(arbiter.isStopped()||arbiter.physicalInputEpoch()!=dispatchOwnerEpoch)throw new IllegalStateException("INTERRUPTED");sender.scrollAt(targetPoint.x,targetPoint.y,text);}}
                case "type" -> {
                    showBesideEditor(pre);
                    sender.typeTracked(text, () ->
                            permit.getAsBoolean() && !arbiter.isStopped()
                            && arbiter.physicalInputEpoch() == dispatchOwnerEpoch
                            && probe.foregroundHwnd() == window.hwnd() && probe.desktopUnlocked(),emission);
                }
                case "hotkey" -> sender.sendHotkey(text.strip().toLowerCase(Locale.ROOT));
                default -> {
                    return result("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "UNSUPPORTED_ACTION");
                }
            }
        } catch (RuntimeException failure) {
            sender.releaseHeldInputs();
            if ("type".equals(action)) {
                boolean owner=arbiter.physicalInputEpoch()!=dispatchOwnerEpoch
                        || arbiter.lastDecision()==EmergencyStopArbiter.Decision.OWNER_YIELD;
                if (owner) resolver.invalidate(bindingId);
                return emission.interrupted(result("UNKNOWN",bindingId,snapshotId,ref,action,effectClass,
                        "unknown","NONE",owner?"OWNER_INPUT_DURING_DISPATCH":"DISPATCH_INTERRUPTED"),text);
            }
            if (arbiter.physicalInputEpoch() != dispatchOwnerEpoch
                    || arbiter.lastDecision() == EmergencyStopArbiter.Decision.OWNER_YIELD) {
                resolver.invalidate(bindingId);
                return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass,
                        "unknown", "NONE", "OWNER_INPUT_DURING_DISPATCH");
            }
            return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "DISPATCH_INTERRUPTED");
        } finally {
            endDispatch(needsEditor);
        }

        // Post-dispatch settle + UIA state verification (never pixel-only, never retry).
        for (int attempt = 0; attempt < SETTLE_ATTEMPTS; attempt++) {
            try {
                sleeper.sleepMillis(SETTLE_INTERVAL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "VERIFY_INTERRUPTED");
            }
            if (arbiter.physicalInputEpoch() != dispatchOwnerEpoch
                    || arbiter.lastDecision() == EmergencyStopArbiter.Decision.OWNER_YIELD) {
                resolver.invalidate(bindingId);
                return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass,
                        "unknown", "NONE", "OWNER_INPUT_DURING_VERIFICATION");
            }
            if (!permit.getAsBoolean()) {
                return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "CANCELLED_AFTER_DISPATCH");
            }
            try {
                ResolveResult postWin = resolver.resolve(bindingId, snapshotId, ref);
                if (postWin == null || postWin.status() != ResolveStatus.OK) {
                    System.out.println("NEXA input postResolve status="+(postWin==null?"NULL":postWin.status())+" reason="+(postWin==null?"NONE":postWin.reason())+" foregroundChanged="+(probe.foregroundHwnd()!=beforeDispatchForeground)+" sourceRole="+resolver.shellRole(window));
                    if(verifiedDesktopNavigation(control,action,effectClass,text,beforeDispatchForeground,sourceRoleAtDispatch,permit,dispatchOwnerEpoch))return result("VERIFIED",bindingId,snapshotId,ref,action,effectClass,"true","UIA_STATE_CHANGED","DESKTOP_NAVIGATION_OBSERVED");
                    return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "TARGET_LOST_AFTER_DISPATCH");
                }
                Optional<ControlProbe> postOpt = probe.inspectControl(postWin.control().window(), control.runtimeId(), permit);
                if (postOpt.isEmpty()) {
                    if(verifiedDesktopNavigation(control,action,effectClass,text,beforeDispatchForeground,sourceRoleAtDispatch,permit,dispatchOwnerEpoch))return result("VERIFIED",bindingId,snapshotId,ref,action,effectClass,"true","UIA_STATE_CHANGED","DESKTOP_NAVIGATION_OBSERVED");
                    return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "EVIDENCE_LOST_AFTER_DISPATCH");
                }
                ControlProbe post = postOpt.get();
                // UIA can take time: never attribute the Owner's correction to our own input.
                if (arbiter.physicalInputEpoch() != dispatchOwnerEpoch || arbiter.isStopped()) {
                    resolver.invalidate(bindingId);
                    return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass,
                            "unknown", "NONE", "OWNER_INPUT_DURING_VERIFICATION");
                }
                if (probe.foregroundHwnd() != window.hwnd() || !probe.desktopUnlocked()) {
                    if(verifiedDesktopNavigation(control,action,effectClass,text,beforeDispatchForeground,sourceRoleAtDispatch,permit,dispatchOwnerEpoch))return result("VERIFIED",bindingId,snapshotId,ref,action,effectClass,"true","UIA_STATE_CHANGED","DESKTOP_NAVIGATION_OBSERVED");
                    return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass,
                            "unknown", "NONE", "TARGET_CHANGED_AFTER_DISPATCH");
                }
                if ("increase".equals(expectedDirection) || "decrease".equals(expectedDirection)) {
                    int sign = "increase".equals(expectedDirection) ? 1 : -1;
                    DirectionalOutcome dir = verifyDirectionalChange(pre.textValue(), post.textValue(), sign);
                    if (dir == DirectionalOutcome.CORRECT_DIRECTION) {
                        return result("VERIFIED", bindingId, snapshotId, ref, action, effectClass, "true", "UIA_STATE_CHANGED", null);
                    }
                    if (dir == DirectionalOutcome.WRONG_DIRECTION) {
                        return result("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass, "unknown", "UNVERIFIED", "DIRECTION_MISMATCH");
                    }
                    if (dir == DirectionalOutcome.UNREADABLE) {
                        return result("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass, "unknown", "UNVERIFIED", "VALUE_UNREADABLE");
                    }
                } else if (stateVerified(action, text, pre, post)) {
                    return result("VERIFIED", bindingId, snapshotId, ref, action, effectClass, "true", "UIA_STATE_CHANGED", null);
                }
            } catch (Exception readbackFailure) {
                return result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "EVIDENCE_READBACK_FAILED");
            }
        }

        return result("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass, "unknown", "UNVERIFIED", "NO_UIA_STATE_CHANGE");
    }

    private boolean verifiedDesktopNavigation(ResolvedControl control,String action,String effect,String text,long previousForeground,String sourceRole,BooleanSupplier permit,long ownerEpoch)throws Exception{
        if(!permit.getAsBoolean()||arbiter.isStopped()||arbiter.physicalInputEpoch()!=ownerEpoch||!probe.desktopUnlocked())return false;
        if(!dev.jarvis.shared.protocol.WindowInputSafety.routineShellToggle(control.window().exePath(),sourceRole,control.kind(),control.name(),control.patterns(),action,effect,text))return false;
        // OS shell transitions are asynchronous. Wait only for read-only evidence; never resend input.
        for(int attempt=0;attempt<12;attempt++){
            if(!permit.getAsBoolean()||arbiter.isStopped()||arbiter.physicalInputEpoch()!=ownerEpoch||!probe.desktopUnlocked())return false;
            boolean observed=resolver.observesDesktopNavigation(control.window(),previousForeground,sourceRole,permit);
            if(observed)return permit.getAsBoolean()&&!arbiter.isStopped()&&arbiter.physicalInputEpoch()==ownerEpoch&&probe.desktopUnlocked();
            if(attempt<11)sleeper.sleepMillis(100);
        }
        return false;
    }

    private boolean beginDispatch(boolean guarded,Point cursor,long epoch) {
        if (guarded) return arbiter.beginGuardedDrive(cursor,epoch);
        arbiter.beginSession(ExecutionMode.DRIVE,cursor);
        arbiter.beginInjection();
        return true;
    }

    private void endDispatch(boolean guarded) {
        if (guarded) {
            if (!arbiter.endGuardedDrive())
                throw new ToolFailure(dev.jarvis.shared.protocol.ToolProtocol.Error.STOP_UNQUIESCED);
        } else {
            arbiter.endInjection(System.currentTimeMillis());
            arbiter.endSession();
        }
    }

    private static boolean sameEditable(ResolvedControl expected, ResolveResult result) {
        if (result == null || result.status() != ResolveStatus.OK || result.control() == null) return false;
        var current = result.control();
        return expected.window().hwnd() == current.window().hwnd()
                && expected.window().pid() == current.window().pid()
                && expected.window().processStartEpochMs() == current.window().processStartEpochMs()
                && expected.runtimeId().equals(current.runtimeId()) && expected.kind().equals(current.kind());
    }

    private void showBesideEditor(ControlProbe editorProbe) {
        if (!(sender instanceof Win32InputSender nativeSender)) return;
        int[] pt = CuaDesktopBackend.besideEditorPoint(editorProbe);
        if (pt == null) return;
        try {
            nativeSender.observer.accept(new NativePointerOverlay.Event(pt[0], pt[1], false));
        } catch (RuntimeException ignored) {
            // Virtual cursor feedback must never block input execution.
        }
    }

    private JsonNode executeTypeAndSubmit(
            String bindingId, String snapshotId, String ref, String action, String effectClass, String text,
            WindowCandidate window, ResolvedControl control,
            BooleanSupplier permit, long dispatchOwnerEpoch, Point initialCursor, boolean needsEditor, boolean inDocument,
            InputEmission emission, boolean routine) {
        ControlProbe beforeEnter;
        String typedStatus = "NOT_SENT";
        String submitStatus = "NOT_SENT";
        if (!beginDispatch(needsEditor,initialCursor,dispatchOwnerEpoch))
            return withSubmitReceipt(result("CANCELLED",bindingId,snapshotId,ref,action,effectClass,
                    "false","NONE","ENTRY_CANCELLED"),"NOT_SENT","NOT_SENT");
        try {
            BooleanSupplier keepGoing = () ->
                    permit.getAsBoolean() && !arbiter.isStopped()
                    && arbiter.physicalInputEpoch() == dispatchOwnerEpoch
                    && probe.foregroundHwnd() == window.hwnd() && probe.desktopUnlocked();
            try {
                emission.type(text,sender,keepGoing);
                typedStatus = "COMPLETE";
            } catch (RuntimeException interrupted) {
                sender.releaseHeldInputs();
                if (emission.mayHaveTyped()) return emission.interrupted(
                        result("UNKNOWN",bindingId,snapshotId,ref,action,effectClass,
                                "unknown","NONE","TYPE_INTERRUPTED_BEFORE_SUBMIT"),text);
                String status = (arbiter.physicalInputEpoch() != dispatchOwnerEpoch
                        || arbiter.lastDecision() == EmergencyStopArbiter.Decision.OWNER_YIELD)
                        ? "USER_INTERVENED" : !permit.getAsBoolean() ? "CANCELLED" : "FOCUS_CHANGED";
                return withSubmitReceipt(
                        result(status, bindingId, snapshotId, ref, action,
                                effectClass, "false", "NONE",
                                "TYPE_INTERRUPTED_BEFORE_SUBMIT"),
                        typedStatus, "NOT_SENT");
            }

            // Mandatory fresh pre-Enter gate per Architecture Section 7.
            if (!permit.getAsBoolean()) {
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "CANCELLED_BEFORE_SUBMIT"),
                        typedStatus, "NOT_SENT");
            }
            if (!probe.desktopUnlocked()) {
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "DESKTOP_LOCKED_BEFORE_SUBMIT"),
                        typedStatus, "NOT_SENT");
            }
            if (arbiter.isStopped() || arbiter.physicalInputEpoch() != dispatchOwnerEpoch) {
                resolver.invalidate(bindingId);
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "OWNER_INPUT_BEFORE_SUBMIT"),
                        typedStatus, "NOT_SENT");
            }
            BooleanSupplier liveSubmit=() -> permit.getAsBoolean() && !arbiter.isStopped()
                    && arbiter.physicalInputEpoch()==dispatchOwnerEpoch && probe.desktopUnlocked();
            var checked=EntryVerification.verify(text,routine,liveSubmit,() -> {
                if (probe.foregroundHwnd()!=window.hwnd())
                    return new EntryVerification.Check("FOCUS_LOST_BEFORE_SUBMIT",null);
                var resolved=resolver.resolve(bindingId,snapshotId,ref);
                if (!sameEditable(control,resolved))
                    return new EntryVerification.Check("TARGET_CHANGED_BEFORE_SUBMIT",null);
                ControlProbe state;
                try {
                    state=(needsEditor ? probe.inspectEditor(resolved.control().window(),control.runtimeId(),keepGoing)
                            : probe.inspectControl(resolved.control().window(),control.runtimeId(),keepGoing)).orElse(null);
                } catch (Exception failed) {
                    if (failed instanceof InterruptedException) Thread.currentThread().interrupt();
                    return new EntryVerification.Check("PRE_SUBMIT_PROBE_FAILED",null);
                }
                if (state==null) return new EntryVerification.Check("PRE_SUBMIT_PROBE_FAILED",null);
                if (!sameEditable(control,resolver.resolve(bindingId,snapshotId,ref)))
                    return new EntryVerification.Check("TARGET_CHANGED_BEFORE_SUBMIT",null);
                if (probe.foregroundHwnd()!=window.hwnd())
                    return new EntryVerification.Check("FOCUS_LOST_BEFORE_SUBMIT",state);
                String issue=needsEditor ? state.editorRefusal(control.kind(),true,inDocument) : null;
                return new EntryVerification.Check(issue==null ? state.submitRefusal(text) : issue,state);
            },sleeper);
            String refusal=checked.refusal();
            if ("ENTRY_CANCELLED".equals(refusal) || !liveSubmit.getAsBoolean()) refusal="CANCELLED_BEFORE_SUBMIT";
            else if (refusal==null && probe.foregroundHwnd()!=window.hwnd()) {
                refusal="FOCUS_LOST_BEFORE_SUBMIT";
                checked=new EntryVerification.Outcome(refusal,null,routine ? EntryVerification.Comparison.FOCUS_LOST : null);
            }
            if (refusal!=null) {
                var withheld=withSubmitReceipt(result("UNKNOWN",bindingId,snapshotId,ref,action,effectClass,
                        "unknown","NONE",refusal),typedStatus,"NOT_SENT");
                return "CANCELLED_BEFORE_SUBMIT".equals(refusal) ? withheld : checked.describe(withheld);
            }
            try {
                beforeEnter=checked.control();
                sender.sendHotkey("enter");
                submitStatus = "SENT";
            } catch (RuntimeException submitErr) {
                sender.releaseHeldInputs();
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "SUBMIT_DISPATCH_INTERRUPTED"),
                        typedStatus, "UNKNOWN");
            }
        } finally {
            endDispatch(needsEditor);
        }

        for (int attempt = 0; attempt < SETTLE_ATTEMPTS; attempt++) {
            try {
                sleeper.sleepMillis(SETTLE_INTERVAL_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "VERIFY_INTERRUPTED"),
                        typedStatus, submitStatus);
            }
            if (arbiter.physicalInputEpoch() != dispatchOwnerEpoch || arbiter.isStopped()) {
                resolver.invalidate(bindingId);
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "OWNER_INPUT_DURING_VERIFICATION"),
                        typedStatus, submitStatus);
            }
            if (!permit.getAsBoolean()) {
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "CANCELLED_AFTER_DISPATCH"),
                        typedStatus, submitStatus);
            }
            try {
                ResolveResult postWin = resolver.resolve(bindingId, snapshotId, ref);
                if (postWin == null || postWin.status() != ResolveStatus.OK) {
                    return withSubmitReceipt(
                            result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "TARGET_LOST_AFTER_DISPATCH"),
                            typedStatus, submitStatus);
                }
                Optional<ControlProbe> postOpt = probe.inspectControl(postWin.control().window(), control.runtimeId(), permit);
                if (postOpt.isEmpty()) {
                    return withSubmitReceipt(
                            result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "EVIDENCE_LOST_AFTER_DISPATCH"),
                            typedStatus, submitStatus);
                }
                if (arbiter.physicalInputEpoch() != dispatchOwnerEpoch || arbiter.isStopped()) {
                    resolver.invalidate(bindingId);
                    return withSubmitReceipt(
                            result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "OWNER_INPUT_DURING_VERIFICATION"),
                            typedStatus, submitStatus);
                }
                if (probe.foregroundHwnd() != window.hwnd() || !probe.desktopUnlocked()) {
                    return withSubmitReceipt(
                            result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "TARGET_CHANGED_AFTER_DISPATCH"),
                            typedStatus, submitStatus);
                }
                ControlProbe post = postOpt.get();
                // A change from the original value proves typing only. Check for a change after Enter.
                String beforeFp = beforeEnter.stateFingerprint() == null ? "" : beforeEnter.stateFingerprint();
                String afterFp = post.stateFingerprint() == null ? "" : post.stateFingerprint();
                String beforeText = beforeEnter.textValue() == null ? "" : beforeEnter.textValue();
                String afterText = post.textValue() == null ? "" : post.textValue();
                if ((!afterFp.isEmpty() && !afterFp.equals(beforeFp)) || !afterText.equals(beforeText)) {
                    return withSubmitReceipt(
                            result("VERIFIED", bindingId, snapshotId, ref, action, effectClass, "true", "UIA_STATE_CHANGED", null),
                            typedStatus, submitStatus);
                }
            } catch (Exception readbackFailure) {
                return withSubmitReceipt(
                        result("UNKNOWN", bindingId, snapshotId, ref, action, effectClass, "unknown", "NONE", "EVIDENCE_READBACK_FAILED"),
                        typedStatus, submitStatus);
            }
        }
        return withSubmitReceipt(
                result("SENT_UNVERIFIED", bindingId, snapshotId, ref, action, effectClass, "unknown", "UNVERIFIED", "NO_UIA_STATE_CHANGE"),
                typedStatus, submitStatus);
    }

    private static ObjectNode withSubmitReceipt(ObjectNode node, String typedStatus, String submitStatus) {
        node.put("typedStatus", typedStatus);
        node.put("submitStatus", submitStatus);
        return node;
    }

    enum DirectionalOutcome { CORRECT_DIRECTION, WRONG_DIRECTION, UNCHANGED, UNREADABLE }

    /**
     * Generic numeric slider/control before-after verification without app-specific branching.
     * Distinguishes correct direction, wrong direction, unchanged, and unreadable values.
     */
    static DirectionalOutcome verifyDirectionalChange(String beforeRaw, String afterRaw, int expectedSign) {
        Double before = parseNumericValue(beforeRaw);
        Double after = parseNumericValue(afterRaw);
        if (before == null || after == null || expectedSign == 0) return DirectionalOutcome.UNREADABLE;
        double delta = after - before;
        if (Math.abs(delta) < 1e-6) return DirectionalOutcome.UNCHANGED;
        return (delta > 0) == (expectedSign > 0)
                ? DirectionalOutcome.CORRECT_DIRECTION
                : DirectionalOutcome.WRONG_DIRECTION;
    }

    private static Double parseNumericValue(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String cleaned = raw.strip().replace("%", "").replace(",", ".").strip();
        if (!cleaned.matches("-?\\d+(?:\\.\\d+)?")) return null;
        try {
            double v = Double.parseDouble(cleaned);
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static void typeChunks(String text, BooleanSupplier keepGoing, java.util.function.Consumer<String> emit) {
        for (int start = 0; start < text.length();) {
            if (!keepGoing.getAsBoolean()) throw new IllegalStateException("INPUT_INTERRUPTED");
            int end = text.offsetByCodePoints(start, Math.min(8, text.codePointCount(start, text.length())));
            emit.accept(text.substring(start, end));
            start = end;
        }
    }

    static Point safeTargetPoint(Bounds controlBox, Bounds clientBox) {
        if (controlBox == null || clientBox == null || controlBox.width() < 5 || controlBox.height() < 5
                || clientBox.width() < 5 || clientBox.height() < 5) {
            return null;
        }
        int cx = controlBox.left() + controlBox.width() / 2;
        int cy = controlBox.top() + controlBox.height() / 2;
        Bounds safeProbe = new Bounds(cx - 2, cy - 2, 5, 5);
        if (!VisionMapping.contains(controlBox, safeProbe) || !VisionMapping.contains(clientBox, safeProbe)) {
            return null;
        }
        return new Point(cx, cy);
    }

    static boolean isAllowedHitWindow(WindowCandidate target, long hitHwnd, HitWindowInfo hitInfo) {
        return isAllowedHitWindow(target, target.hwnd(), hitHwnd, hitInfo);
    }

    static boolean isAllowedHitWindow(WindowCandidate target, long targetRootOwnerHwnd, long hitHwnd, HitWindowInfo hitInfo) {
        if (hitHwnd == target.hwnd()) return true;
        if (hitHwnd == 0L || hitInfo == null || target.pid() <= 0 || hitInfo.pid() != target.pid()) return false;
        // Require a direct owner/child/root-owner relationship to the bound window.
        // Never allow an independent same-PID popup/flyout merely because PID matches.
        return hitInfo.ownerHwnd() == target.hwnd()
                || hitInfo.rootOwnerHwnd() == target.hwnd()
                || (targetRootOwnerHwnd != 0L && hitInfo.rootOwnerHwnd() == targetRootOwnerHwnd);
    }

    static Optional<ObscuredHit> findObscuringWindow(SurfaceProbe probe, WindowCandidate target, int px, int py) {
        long hitHwnd = probe.windowAtPoint(px, py);
        if (hitHwnd == target.hwnd()) return Optional.empty();
        HitWindowInfo info = hitHwnd == 0L ? null : probe.describeWindow(hitHwnd).orElse(null);
        long targetRootOwner = probe.describeWindow(target.hwnd())
                .map(HitWindowInfo::rootOwnerHwnd)
                .filter(h -> h != 0L)
                .orElse(target.hwnd());
        if (isAllowedHitWindow(target, targetRootOwner, hitHwnd, info)) return Optional.empty();
        int topPid = info == null ? -1 : info.pid();
        String safeTitle = info == null ? "" : WindowsUiaInspector.safeTitle(info.title());
        System.out.println("NEXA input TARGET_OBSCURED targetHwnd=" + target.hwnd()
                + " targetPid=" + target.pid()
                + " hitPoint=" + px + "," + py
                + " topHwnd=" + hitHwnd
                + " topPid=" + topPid
                + " topTitle=\"" + safeTitle + "\"");
        return Optional.of(new ObscuredHit(hitHwnd, topPid, safeTitle));
    }

    static boolean hitClearOrLog(SurfaceProbe probe, WindowCandidate target, int px, int py) {
        return findObscuringWindow(probe, target, px, py).isEmpty();
    }

    static ObjectNode withObscuredHit(ObjectNode node, ObscuredHit hit) {
        if (hit != null) {
            node.put("topHwnd", hit.topHwnd());
            node.put("topPid", hit.topPid());
            node.put("topTitle", hit.topTitle() == null ? "" : hit.topTitle());
        }
        return node;
    }

    private Optional<ObscuredHit> findObscuredAt(WindowCandidate target, int x, int y) {
        int[][] offsets = {{0, 0}, {-2, -2}, {2, -2}, {-2, 2}, {2, 2}};
        for (int[] off : offsets) {
            var obscured = findObscuringWindow(probe, target, x + off[0], y + off[1]);
            if (obscured.isPresent()) {
                return obscured;
            }
        }
        return Optional.empty();
    }

    record InputBaseline(long ownerEpoch, long pointerEpoch, long tick, Point cursor) {
        static InputBaseline read(EmergencyStopArbiter guard, SurfaceProbe probe, long ownerEpoch) {
            return new InputBaseline(ownerEpoch, guard.pointerInputEpoch(), probe.lastInputTickMs(), probe.cursorPos());
        }

        boolean intervened(EmergencyStopArbiter guard, SurfaceProbe probe) {
            Point current = probe.cursorPos();
            long latest = probe.lastInputTickMs();
            if (guard.physicalInputEpoch() != ownerEpoch || guard.isStopped()) return true;
            boolean displaced = cursor != null && current != null && cursor.distance(current) > CURSOR_INTERVENTION_PX;
            // Unexplained OS input is still fail-closed if the hook is missing.
            return (tick != latest || displaced) && !guard.passiveSince(pointerEpoch, ownerEpoch, latest);
        }
    }

    private static boolean isEraseHotkey(String action, String text) { return "hotkey".equals(action) && text != null && Set.of("backspace", "delete").contains(text.strip().toLowerCase(Locale.ROOT)); }

    private static boolean stateVerified(String action, String text, ControlProbe pre, ControlProbe post) {
        if (pre == null || post == null) return false;
        if ("scroll".equals(action)) return false;
        if (isEraseHotkey(action, text)) {
            String before = pre.textValue(), after = post.textValue();
            if (before == null || after == null || after.length() >= before.length()) return false;
            int prefix = 0;
            while (prefix < after.length() && before.charAt(prefix) == after.charAt(prefix)) prefix++;
            return before.regionMatches(before.length() - (after.length() - prefix), after, prefix, after.length() - prefix);
        }
        if ("type".equals(action)) {
            String after = post.textValue() == null ? "" : post.textValue();
            String before = pre.textValue() == null ? "" : pre.textValue();
            return !after.equals(before) && after.contains(text);
        }
        String beforeFp = pre.stateFingerprint() == null ? "" : pre.stateFingerprint();
        String afterFp = post.stateFingerprint() == null ? "" : post.stateFingerprint();
        return !afterFp.isEmpty() && !afterFp.equals(beforeFp);
    }

    static ObjectNode result(
            String status, String bindingId, String snapshotId, String ref,
            String action, String effectClass, String effectOccurred, String verification, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("bindingId", bindingId);
        out.put("snapshotId", snapshotId);
        out.put("ref", ref);
        out.put("action", action);
        out.put("effectClass", effectClass);
        out.put("effectOccurred", effectOccurred);
        out.put("verification", verification);
        if (reason != null) out.put("reason", reason);
        return out;
    }

    private interface Win32Hit extends StdCallLibrary {
        Win32Hit API = Native.load("user32", Win32Hit.class);
        HWND WindowFromPoint(POINT.ByValue point);
        boolean SetCursorPos(int x, int y);
    }

    private static final class Win32SurfaceProbe implements SurfaceProbe {
        @Override public ElementClick clickPoint(WindowCandidate target,String runtimeId,ControlProbe control,
                                                  BooleanSupplier active) throws Exception {
            // Pick and repeat the exact hit inside the same helper, after any foreground activation.
            return ElementClick.inspect(target,runtimeId,control,java.util.List.of(),active);
        }
        private final Path approvalHost = approvalHostPath();

        private static Path approvalHostPath() {
            try {
                String raw = System.getenv("NEXA_DESKTOP_EXE");
                if (raw == null || raw.isBlank()) return null;
                Path p = Path.of(raw);
                if (!p.isAbsolute() || !p.getFileName().toString().equalsIgnoreCase("JARVIS.exe")) return null;
                return p.toRealPath();
            } catch (IOException | RuntimeException invalid) { return null; }
        }

        @Override
        public boolean approvalHostForeground() {
            if (approvalHost == null) return false;
            try {
                var pid = new com.sun.jna.ptr.IntByReference();
                User32.INSTANCE.GetWindowThreadProcessId(User32.INSTANCE.GetForegroundWindow(), pid);
                var command = ProcessHandle.of(Integer.toUnsignedLong(pid.getValue()))
                        .flatMap(p -> p.info().command());
                return command.isPresent() && java.nio.file.Files.isSameFile(approvalHost, Path.of(command.get()));
            } catch (IOException | RuntimeException unavailable) { return false; }
        }

        @Override
        public boolean returnApprovedFocus(WindowCandidate target, BooleanSupplier permit) throws Exception {
            long source = foregroundHwnd();
            if (!permit.getAsBoolean() || !desktopUnlocked() || !approvalHostForeground()) return false;
            var sourcePid = new com.sun.jna.ptr.IntByReference();
            User32.INSTANCE.GetWindowThreadProcessId(new HWND(Pointer.createConstant(source)), sourcePid);
            var out = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(
                    target, "restore_window_focus", null, Integer.toUnsignedString(sourcePid.getValue()),
                    null, Long.toString(source), permit, 5);
            return out.exitCode() == 0 && "FOCUSED".equals(out.stdout()) && foregroundHwnd() == target.hwnd();
        }

        @Override
        public ActivationOutcome activateBoundWindow(WindowCandidate target, BooleanSupplier permit) {
            if (target == null || target.hwnd() == 0L || !desktopUnlocked() || (permit != null && !permit.getAsBoolean())) {
                return ActivationOutcome.OS_REFUSED;
            }
            try {
                HWND handle = new HWND(Pointer.createConstant(target.hwnd()));
                if (!User32.INSTANCE.IsWindow(handle)) {
                    return ActivationOutcome.OS_REFUSED;
                }
                var pid = new com.sun.jna.ptr.IntByReference();
                User32.INSTANCE.GetWindowThreadProcessId(handle, pid);
                if (pid.getValue() != target.pid()) {
                    return ActivationOutcome.OS_REFUSED;
                }
                boolean iconic = WindowLayout.UserLayout.INSTANCE.IsIconic(handle);
                var info = new BrowserWindowActivator.WindowInfo(target.hwnd(), target.pid(),
                        target.visible(), target.toolWindow(), target.owned(), iconic, target.exePath(), target.title());
                boolean ok = BrowserWindowActivator.INSTANCE.activateBoundWindow(info, permit);
                return (ok && foregroundHwnd() == target.hwnd() && !WindowLayout.UserLayout.INSTANCE.IsIconic(handle))
                        ? ActivationOutcome.ACTIVATED
                        : ActivationOutcome.OS_REFUSED;
            } catch (RuntimeException | LinkageError failed) {
                return ActivationOutcome.OS_REFUSED;
            }
        }

        @Override
        public boolean desktopUnlocked() {
            return WindowsDesktop.unlocked();
        }

        @Override
        public long foregroundHwnd() {
            HWND fg = User32.INSTANCE.GetForegroundWindow();
            return fg == null ? 0L : Pointer.nativeValue(fg.getPointer());
        }

        @Override
        public Point cursorPos() {
            POINT pt = new POINT();
            return User32.INSTANCE.GetCursorPos(pt) ? new Point(pt.x, pt.y) : null;
        }

        @Override public boolean textFocusConfirmed(WindowCandidate target){
            var info=new WinUser.GUITHREADINFO();info.cbSize=info.size();
            if(!User32.INSTANCE.GetGUIThreadInfo(0,info)||info.hwndFocus==null)return false;
            var root=User32.INSTANCE.GetAncestor(info.hwndFocus,WinUser.GA_ROOT);return root!=null&&Pointer.nativeValue(root.getPointer())==target.hwnd()&&foregroundHwnd()==target.hwnd();
        }
        @Override public boolean passwordSurface(WindowCandidate target,BooleanSupplier permit)throws Exception{
            try{var state=new WindowsUiaInspector.PowerShellUiaBackend().readSnapshot(target,permit).state();return state==WindowsUiaInspector.SnapshotState.PRIVATE||state==WindowsUiaInspector.SnapshotState.ELEVATED;}catch(Exception unavailable){WindowsTools.check(permit);return false;}
        }
        @Override public Optional<Bounds> windowGeometry(WindowCandidate target){
            var rect=new WinDef.RECT();var handle=new HWND(Pointer.createConstant(target.hwnd()));
            return User32.INSTANCE.GetWindowRect(handle,rect)?Optional.of(new Bounds(rect.left,rect.top,rect.right-rect.left,rect.bottom-rect.top)):Optional.empty();
        }
        @Override
        public long lastInputTickMs() {
            LASTINPUTINFO info = new LASTINPUTINFO();
            info.cbSize = info.size();
            return User32.INSTANCE.GetLastInputInfo(info) ? Integer.toUnsignedLong(info.dwTime) : 0L;
        }

        @Override
        public long windowAtPoint(int physicalX, int physicalY) {
            POINT.ByValue pt = new POINT.ByValue();
            pt.x = physicalX;
            pt.y = physicalY;
            HWND hit = Win32Hit.API.WindowFromPoint(pt);
            if (hit == null) return 0L;
            HWND root = User32.INSTANCE.GetAncestor(hit, WinUser.GA_ROOT);
            return Pointer.nativeValue((root != null ? root : hit).getPointer());
        }

        @Override
        public Optional<HitWindowInfo> describeWindow(long hwnd) {
            if (hwnd == 0L) return Optional.empty();
            HWND handle = new HWND(Pointer.createConstant(hwnd));
            var pid = new com.sun.jna.ptr.IntByReference();
            User32.INSTANCE.GetWindowThreadProcessId(handle, pid);
            HWND owner = User32.INSTANCE.GetWindow(handle, new DWORD(WinUser.GW_OWNER));
            long ownerHwnd = owner == null ? 0L : Pointer.nativeValue(owner.getPointer());
            HWND rootOwner = User32.INSTANCE.GetAncestor(handle, WinUser.GA_ROOTOWNER);
            long rootOwnerHwnd = rootOwner == null ? 0L : Pointer.nativeValue(rootOwner.getPointer());
            int style = User32.INSTANCE.GetWindowLong(handle, WinUser.GWL_STYLE);
            int exStyle = User32.INSTANCE.GetWindowLong(handle, WinUser.GWL_EXSTYLE);
            boolean flyoutOrPopup = ownerHwnd != 0L
                    || (style & 0x80000000) != 0
                    || (exStyle & (0x00000080 | 0x08000000)) != 0;
            char[] buf = new char[256];
            int len = User32.INSTANCE.GetWindowText(handle, buf, buf.length);
            String title = len > 0 ? WindowsUiaInspector.safeTitle(new String(buf, 0, len)) : "";
            return Optional.of(new HitWindowInfo(hwnd, pid.getValue(), ownerHwnd, rootOwnerHwnd, flyoutOrPopup, title));
        }

        @Override
        public Optional<ControlProbe> inspectControl(WindowCandidate target, String runtimeId, BooleanSupplier permit) throws Exception {
            return readControl(target, runtimeId, permit);
        }
        @Override public Optional<ControlProbe> inspectEditor(WindowCandidate target, String id, BooleanSupplier permit) throws Exception {
            return readEditor(target,id,permit);
        }
    }

    static Optional<ControlProbe> readControl(WindowCandidate target, String runtimeId, BooleanSupplier permit) throws Exception {
        return readControl(target,runtimeId,permit,null);
    }

    static Optional<ControlProbe> readNavigation(WindowCandidate target, String id, BooleanSupplier permit) throws Exception {
        return readControl(target,id,permit,"chain_navigation");
    }

    static Optional<ControlProbe> readEditor(WindowCandidate target, String id, BooleanSupplier permit) throws Exception {
        return readControl(target,id,permit,"editor_guard");
    }

    private static Optional<ControlProbe> readControl(WindowCandidate target, String runtimeId,
                                                       BooleanSupplier permit, String check) throws Exception {
        var res = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(
                target, "probe_control", runtimeId, check, null, null, permit, 5);
        if (res.exitCode() != 0 || res.stdout().isBlank()) return Optional.empty();
        String out = res.stdout();
        if ("PRIVATE".equals(out)) {
            return Optional.of(new ControlProbe(new Bounds(0, 0, 0, 0), new Bounds(0, 0, 0, 0), false, true, "", ""));
        }
        try {
            JsonNode node = dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(out);
            Bounds box = new Bounds(node.path("l").asInt(), node.path("t").asInt(), node.path("w").asInt(), node.path("h").asInt());
            Bounds client = new Bounds(node.path("cl").asInt(), node.path("ct").asInt(), node.path("cw").asInt(), node.path("ch").asInt());
            return Optional.of(new ControlProbe(box, client, node.path("enabled").asBoolean(),
                    node.path("pw").asBoolean(), node.path("fp").asText(""), node.path("val").textValue(),
                    node.path("focused").asBoolean(false), node.path("allSelected").asBoolean(false), node.path("selection").textValue(),
                    node.path("editorKind").asText(""),node.path("exactFocus").asBoolean(false),node.path("inDocument").asBoolean(false)));
        } catch (IOException io) {
            return Optional.empty();
        }
    }

    static final class Win32InputSender implements InputSender {
        volatile java.util.function.Consumer<NativePointerOverlay.Event> observer=e->{};
        private volatile int pointerX,pointerY;
        private void feedback(int x,int y,boolean held){pointerX=x;pointerY=y;try{observer.accept(new NativePointerOverlay.Event(x,y,held));}catch(RuntimeException ignored){}}

        @Override public void typeTracked(String text, BooleanSupplier allowed, InputEmission emission) {
            emission.type(text,this,allowed);
        }

        @Override public void typeUnicodeInterruptibly(String text, BooleanSupplier keepGoing) {
            String normalized=text.replace("\r\n","\n").replace('\r','\n');
            var lines=normalized.split("\n",-1);
            for(int i=0;i<lines.length;i++){
                typeChunks(lines[i],keepGoing,this::typeUnicode);
                if(i<lines.length-1){if(!keepGoing.getAsBoolean())throw new IllegalStateException("INPUT_INTERRUPTED");sendHotkey("enter");}
            }
        }

        private static final int MOUSEEVENTF_LEFTDOWN = 0x0002;
        private static final int MOUSEEVENTF_LEFTUP = 0x0004;
        private static final int KEYEVENTF_KEYUP = 0x0002;
        private static final int KEYEVENTF_UNICODE = 0x0004;
        private static final BaseTSD.ULONG_PTR NEXA_TAG = new BaseTSD.ULONG_PTR(EmergencyStopArbiter.NEXA_INJECTED_TAG);

        @FunctionalInterface interface SendBatch {
            int send(INPUT[] events);
        }
        private final SendBatch batches;
        Win32InputSender() {
            this(events -> User32.INSTANCE.SendInput(new DWORD(events.length),events,events[0].size()).intValue());
        }
        Win32InputSender(SendBatch batches) { this.batches=batches; }

        // Only an unpaired Unicode DOWN from our own short write may require this matching UP.
        private INPUT[] pendingUnicodeUp;
        private volatile boolean rightButtonHeld;
        private final java.util.Set<Integer> heldKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private volatile boolean leftButtonHeld = false;

        @Override public void movePointer(int x,int y){
            if (!moveOnly(x,y,()->true)) throw new IllegalStateException("MOVE_SENDINPUT_FAILED");
            feedback(x,y,leftButtonHeld);
        }
        static boolean moveOnly(int x,int y,BooleanSupplier allowed) {
            var desktop=new Bounds(User32.INSTANCE.GetSystemMetrics(76),User32.INSTANCE.GetSystemMetrics(77),
                    User32.INSTANCE.GetSystemMetrics(78),User32.INSTANCE.GetSystemMetrics(79));
            INPUT[] inputs=motionInputs(x,y,desktop,1);
            if (!allowed.getAsBoolean()) return false;
            return User32.INSTANCE.SendInput(new DWORD(1),inputs,inputs[0].size()).intValue()==1;
        }
        @Override public synchronized void pressLeft(){
            leftButtonHeld=true;
            INPUT[] inputs=(INPUT[])new INPUT().toArray(1);inputs[0].type=new DWORD(INPUT.INPUT_MOUSE);inputs[0].input.setType("mi");inputs[0].input.mi=new MOUSEINPUT();inputs[0].input.mi.dwFlags=new DWORD(MOUSEEVENTF_LEFTDOWN);inputs[0].input.mi.dwExtraInfo=NEXA_TAG;
            if (batches.send(inputs)!=1) {
                leftButtonHeld=false;
                throw new IllegalStateException("PRESS_SENDINPUT_FAILED");
            }
            feedback(pointerX,pointerY,true);
        }
        @Override
        public synchronized void clickAt(int physicalX, int physicalY) {
            leftButtonHeld = true;
            try {
                INPUT[] inputs = clickInputs(physicalX, physicalY,
                        new Bounds(User32.INSTANCE.GetSystemMetrics(76), User32.INSTANCE.GetSystemMetrics(77),
                                User32.INSTANCE.GetSystemMetrics(78), User32.INSTANCE.GetSystemMetrics(79)));
                /* Tagged absolute movement prevents our own pointer motion from looking like Owner input. */
                DWORD sent = User32.INSTANCE.SendInput(new DWORD(inputs.length), inputs, inputs[0].size());
                if (sent.intValue() != inputs.length) throw new IllegalStateException("CLICK_SENDINPUT_FAILED");
                leftButtonHeld = false;
                feedback(physicalX,physicalY,false);
            } finally {
                if (leftButtonHeld) releaseHeldInputs();
            }
        }
        @Override public synchronized void rightClickAt(int x,int y){
            INPUT[] inputs=clickInputs(x,y,new Bounds(User32.INSTANCE.GetSystemMetrics(76),User32.INSTANCE.GetSystemMetrics(77),User32.INSTANCE.GetSystemMetrics(78),User32.INSTANCE.GetSystemMetrics(79)));
            inputs[1].input.mi.dwFlags=new DWORD(0x0008);inputs[2].input.mi.dwFlags=new DWORD(0x0010);
            rightButtonHeld=true;
            try{if(User32.INSTANCE.SendInput(new DWORD(inputs.length),inputs,inputs[0].size()).intValue()!=inputs.length)throw new IllegalStateException("RIGHT_CLICK_SENDINPUT_FAILED");rightButtonHeld=false;}
            finally{if(rightButtonHeld)releaseHeldInputs();}
        }
        @Override
        public void scrollAt(int physicalX, int physicalY, String direction) {
            INPUT[] inputs = wheelInputs(physicalX, physicalY, new Bounds(User32.INSTANCE.GetSystemMetrics(76), User32.INSTANCE.GetSystemMetrics(77), User32.INSTANCE.GetSystemMetrics(78), User32.INSTANCE.GetSystemMetrics(79)), direction);
            DWORD sent = User32.INSTANCE.SendInput(new DWORD(inputs.length), inputs, inputs[0].size());
            if (sent.intValue() != inputs.length) throw new IllegalStateException("SCROLL_SENDINPUT_FAILED");
            feedback(physicalX,physicalY,false);
        }

        static INPUT[] wheelInputs(int physicalX, int physicalY, Bounds desktop, String direction) {
            if (!Set.of("up","down","left","right").contains(direction)) throw new IllegalArgumentException("INVALID_SCROLL_DIRECTION");
            INPUT move = clickInputs(physicalX, physicalY, desktop)[0];
            INPUT[] inputs = (INPUT[]) new INPUT().toArray(2);
            inputs[0].type = new DWORD(INPUT.INPUT_MOUSE);
            inputs[0].input.setType("mi");
            inputs[0].input.mi = new MOUSEINPUT();
            inputs[0].input.mi.dx = move.input.mi.dx;
            inputs[0].input.mi.dy = move.input.mi.dy;
            inputs[0].input.mi.dwFlags = move.input.mi.dwFlags;
            inputs[0].input.mi.dwExtraInfo = NEXA_TAG;
            inputs[1].type = new DWORD(INPUT.INPUT_MOUSE);
            inputs[1].input.setType("mi");
            inputs[1].input.mi = new MOUSEINPUT();
            inputs[1].input.mi.dwFlags = new DWORD(Set.of("left","right").contains(direction)?0x1000:0x0800);
            inputs[1].input.mi.mouseData = new DWORD(Set.of("up","right").contains(direction) ? 120 : 0xFFFFFF88L);
            inputs[1].input.mi.dwExtraInfo = NEXA_TAG;
            return inputs;
        }
        static INPUT[] motionInputs(int physicalX, int physicalY, Bounds desktop, int size) {
            if (desktop.width() <= 1 || desktop.height() <= 1
                    || physicalX < desktop.left() || physicalX >= (long) desktop.left() + desktop.width()
                    || physicalY < desktop.top() || physicalY >= (long) desktop.top() + desktop.height()) {
                throw new IllegalArgumentException("POINTER_OUTSIDE_DESKTOP");
            }
            INPUT[] inputs = (INPUT[]) new INPUT().toArray(size);
            inputs[0].type = new DWORD(INPUT.INPUT_MOUSE);
            inputs[0].input.setType("mi");
            inputs[0].input.mi = new MOUSEINPUT();
            inputs[0].input.mi.dx = new WinDef.LONG(Math.round((physicalX - (long)desktop.left()) * 65535.0 / (desktop.width() - 1)));
            inputs[0].input.mi.dy = new WinDef.LONG(Math.round((physicalY - (long)desktop.top()) * 65535.0 / (desktop.height() - 1)));
            inputs[0].input.mi.dwFlags = new DWORD(0x0001 | 0x8000 | 0x4000);
            inputs[0].input.mi.dwExtraInfo = NEXA_TAG;
            return inputs;
        }
        static INPUT[] clickInputs(int physicalX, int physicalY, Bounds desktop) {
            INPUT[] inputs = motionInputs(physicalX, physicalY, desktop, 3);
            for (int i = 1; i < inputs.length; i++) {
                inputs[i].type = new DWORD(INPUT.INPUT_MOUSE);
                inputs[i].input.setType("mi");
                inputs[i].input.mi = new MOUSEINPUT();
                inputs[i].input.mi.dwFlags = new DWORD(i == 1 ? MOUSEEVENTF_LEFTDOWN : MOUSEEVENTF_LEFTUP);
                inputs[i].input.mi.dwExtraInfo = NEXA_TAG;
            }
            return inputs;
        }

        @Override
        public synchronized void typeUnicode(String text) {
            if (text == null || text.isEmpty()) return;
            if (pendingUnicodeUp!=null) throw new IllegalStateException("INPUT_RELEASE_UNCONFIRMED");
            int len = text.length();
            INPUT[] inputs = (INPUT[]) new INPUT().toArray(len * 2);
            for (int i = 0; i < len; i++) {
                char ch = text.charAt(i);
                inputs[i * 2].type = new DWORD(INPUT.INPUT_KEYBOARD);
                inputs[i * 2].input.setType("ki");
                inputs[i * 2].input.ki = new KEYBDINPUT();
                inputs[i * 2].input.ki.wScan = new WORD(ch);
                inputs[i * 2].input.ki.dwFlags = new DWORD(KEYEVENTF_UNICODE);
                inputs[i * 2].input.ki.dwExtraInfo = NEXA_TAG;

                inputs[i * 2 + 1].type = new DWORD(INPUT.INPUT_KEYBOARD);
                inputs[i * 2 + 1].input.setType("ki");
                inputs[i * 2 + 1].input.ki = new KEYBDINPUT();
                inputs[i * 2 + 1].input.ki.wScan = new WORD(ch);
                inputs[i * 2 + 1].input.ki.dwFlags = new DWORD(KEYEVENTF_UNICODE | KEYEVENTF_KEYUP);
                inputs[i * 2 + 1].input.ki.dwExtraInfo = NEXA_TAG;
            }
            int sent=batches.send(inputs);
            if (sent==inputs.length) return;
            if (sent<0 || sent>inputs.length) throw new IllegalStateException("TYPE_SENDINPUT_FAILED");
            if ((sent&1)!=0) {
                pendingUnicodeUp=new INPUT[]{inputs[sent]};
                releaseHeldInputs();
            }
            throw new InputEmission.ShortWrite(text,(sent+1)/2);
        }

        static int[] hotkeyVks(String chord) {
            return dev.jarvis.shared.protocol.KeyboardChord.parse(chord);
        }
        @Override
        public synchronized void sendHotkey(String chord) {
            int[] vks = hotkeyVks(chord);
            if (hasHeldInputs()) throw new IllegalStateException("INPUT_RELEASE_UNCONFIRMED");
            try {
                INPUT[] inputs = (INPUT[]) new INPUT().toArray(vks.length * 2);
                int idx = 0;
                for (int vk : vks) {
                    inputs[idx].type = new DWORD(INPUT.INPUT_KEYBOARD);
                    inputs[idx].input.setType("ki");
                    inputs[idx].input.ki = new KEYBDINPUT();
                    inputs[idx].input.ki.wVk = new WORD(vk);
                    inputs[idx].input.ki.dwFlags = new DWORD(dev.jarvis.shared.protocol.KeyboardChord.extended(vk) ? 1 : 0);
                    inputs[idx].input.ki.dwExtraInfo = NEXA_TAG;
                    idx++;
                }
                for (int i = vks.length - 1; i >= 0; i--) {
                    inputs[idx].type = new DWORD(INPUT.INPUT_KEYBOARD);
                    inputs[idx].input.setType("ki");
                    inputs[idx].input.ki = new KEYBDINPUT();
                    inputs[idx].input.ki.wVk = new WORD(vks[i]);
                    inputs[idx].input.ki.dwFlags = new DWORD(KEYEVENTF_KEYUP | (dev.jarvis.shared.protocol.KeyboardChord.extended(vks[i]) ? 1 : 0));
                    inputs[idx].input.ki.dwExtraInfo = NEXA_TAG;
                    idx++;
                }
                int sent=batches.send(inputs);
                if (sent!=inputs.length) {
                    // Chords are sent as downs followed by ups in reverse order. Do not
                    // release keys which were never inserted or are already up.
                    int held=Math.min(sent,inputs.length-sent);
                    for (int i=0;i<held;i++) heldKeys.add(vks[i]);
                    throw new IllegalStateException("HOTKEY_SENDINPUT_FAILED");
                }
            } finally {
                if (!heldKeys.isEmpty()) releaseHeldInputs();
            }
        }

        @Override public synchronized boolean releasePointer(){
            if(!leftButtonHeld)return true;
            INPUT[] up=(INPUT[])new INPUT().toArray(1);up[0].type=new DWORD(INPUT.INPUT_MOUSE);up[0].input.setType("mi");up[0].input.mi=new MOUSEINPUT();up[0].input.mi.dwFlags=new DWORD(MOUSEEVENTF_LEFTUP);up[0].input.mi.dwExtraInfo=NEXA_TAG;
            try {
                if (batches.send(up)!=1) return false;
                leftButtonHeld=false;
                feedback(pointerX,pointerY,false);
                return true;
            } catch (RuntimeException failed) { return false; }
        }
        @Override
        public synchronized boolean hasHeldInputs() {
            return pendingUnicodeUp!=null || leftButtonHeld || rightButtonHeld || !heldKeys.isEmpty();
        }
        @Override
        public synchronized void releaseHeldInputs() {
            if (pendingUnicodeUp!=null) {
                try { if (batches.send(pendingUnicodeUp)==1) pendingUnicodeUp=null; }
                catch (RuntimeException failed) { /* held until a later drain confirms release */ }
            }
            if(rightButtonHeld){INPUT[] up=(INPUT[])new INPUT().toArray(1);up[0].type=new DWORD(INPUT.INPUT_MOUSE);up[0].input.setType("mi");up[0].input.mi=new MOUSEINPUT();up[0].input.mi.dwFlags=new DWORD(0x0010);up[0].input.mi.dwExtraInfo=NEXA_TAG;try{if(User32.INSTANCE.SendInput(new DWORD(1),up,up[0].size()).intValue()==1)rightButtonHeld=false;}catch(RuntimeException ignored){}}
            releasePointer();
            if (!heldKeys.isEmpty()) {
                var keys = java.util.List.copyOf(heldKeys);
                INPUT[] ups = (INPUT[]) new INPUT().toArray(keys.size());
                for (int i = 0; i < keys.size(); i++) {
                    ups[i].type = new DWORD(INPUT.INPUT_KEYBOARD);
                    ups[i].input.setType("ki");
                    ups[i].input.ki = new KEYBDINPUT();
                    ups[i].input.ki.wVk = new WORD(keys.get(i));
                    ups[i].input.ki.dwFlags = new DWORD(KEYEVENTF_KEYUP | (dev.jarvis.shared.protocol.KeyboardChord.extended(keys.get(i)) ? 1 : 0));
                    ups[i].input.ki.dwExtraInfo = NEXA_TAG;
                }
                try {
                    int sent=batches.send(ups);
                    if (sent>=0 && sent<=keys.size()) heldKeys.removeAll(keys.subList(0,sent));
                } catch (RuntimeException failed) { /* never acknowledge an unconfirmed release */ }
            }
        }
    }
}
