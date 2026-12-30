package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.InputInterruption;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowInputSafety;
import dev.jarvis.shared.protocol.WindowTransition;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Reconstruct from this run's completed device calls, including after a reconnect. No permissions live here. */
record NativeFeedback(WindowTransition transition, boolean needsRead, LoopStore.Call action,
                      LoopStore.Call before, LoopStore.Call after) {
    private static final Set<String> READS=Set.of("uia_snapshot","window_vision_read");
    private static final Set<String> RECEIPTS=Set.of("VERIFIED","SENT_UNVERIFIED","UNKNOWN",
            "FOCUS_CHANGED","STALE_TARGET","TARGET_MISMATCH");

    static NativeFeedback latest(List<LoopStore.Call> calls) {
        for (int i=calls.size()-1;i>=0;i--) {
            var step=calls.get(i);
            if (!finished(step)) continue;
            if (Set.of("open_application","browser_open_in").contains(step.code())) return null;
            if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(step.code())) continue;
            // A rejected proposal never reached the Agent. It cannot erase the last physical attempt.
            if (step.request()==null && Set.of("LOOP_BLOCKED","NOT_EXECUTED","INVALID_ARGUMENTS")
                    .contains(step.result().path("code").asText())
                    && step.result().path("effectOccurred").isBoolean()
                    && !step.result().path("effectOccurred").asBoolean())continue;
            var output=data(step);
            if (!RECEIPTS.contains(output.path("status").asText())) return null;
            if (!output.hasNonNull("bindingId")) return null; // no device binding in a legacy summary
            if (!matchesReceipt(step))
                return waitFor(WindowTransition.UNKNOWN,step,null,null);
            var before=boundView(calls,i,step);
            if (InputInterruption.interrupted(output))
                return waitFor(WindowTransition.UNKNOWN,step,before,null);
            var kind=WindowTransition.receipt(output);
            if (step.result().hasNonNull("matchedLinkHostHash") && kind==WindowTransition.UNKNOWN)
                kind=WindowTransition.PAGE_CHANGED; // validated at ingress, raw host fields already removed
            if (before==null) return waitFor(WindowTransition.UNKNOWN,step,null,null);
            LoopStore.Call after=null;
            for (int n=i+1;n<calls.size();n++) {
                var read=calls.get(n);
                if (!finished(read) || !READS.contains(read.code())) continue;
                // A picture can add detail after a checked UIA read. It cannot displace an
                // unreadable, stale or mismatched tree, or substitute for a host check.
                if (after==null || "uia_snapshot".equals(read.code()) || !"uia_snapshot".equals(after.code()))
                    after=read;
            }
            if (after==null || !verifiedRead(after) || !freshId(calls,after))
                return waitFor(kind,step,before,null);
            return compare(kind,step,before,after,calls);
        }
        return null;
    }

    private static NativeFeedback compare(WindowTransition kind, LoopStore.Call step, LoopStore.Call before,
                                          LoopStore.Call after,List<LoopStore.Call> calls) {
        var output=data(step);
        var previous=data(before);
        var current=data(after);
        var proof=current.path("reactionTo");
        String relation=proof.path("relation").asText("");
        boolean sameApp=!previous.path("app").asText("").isBlank()
                && previous.path("app").asText().equalsIgnoreCase(current.path("app").asText(""));
        boolean refused=occluded(step) || "failed".equals(step.result().path("status").asText())
                && step.result().path("effectOccurred").isBoolean() && !step.result().path("effectOccurred").asBoolean();
        if (kind==WindowTransition.WINDOW_GONE) return waitFor(kind,step,before,after);
        // A refused request cannot inherit a matching title or a coincidentally
        // identical tree after its live witness disappeared.
        if (refused && (!sameApp || !"uia_snapshot".equals(after.code())
                || !provesWindow(step,current) || !"FOREGROUND".equals(relation)
                || "OTHER_PROCESS".equals(current.path("focus").textValue())))
            return waitFor(kind,step,before,after);
        if (output.has("targetState") || !proof.isMissingNode()) {
            if (!proof.path("snapshotId").equals(output.path("snapshotId")) || relation.isEmpty()
                    || "UNKNOWN".equals(relation))
                return waitFor(kind==WindowTransition.DIALOG ? kind : WindowTransition.UNKNOWN,step,before,after);
            if ("OWNED_MODAL".equals(relation))
                return new NativeFeedback(WindowTransition.DIALOG,false,step,before,after);
            if (kind==WindowTransition.DIALOG) return waitFor(kind,step,before,after);
            if ("DIFFERENT".equals(relation) && !previous.has("surfaceRole"))
                return waitFor(WindowTransition.UNKNOWN,step,before,after);
            if ("BACKGROUND".equals(relation))
                return waitFor(kind==WindowTransition.FOCUS_LOST || "OTHER_PROCESS".equals(current.path("focus").textValue())
                        ? WindowTransition.FOCUS_LOST : WindowTransition.UNKNOWN,step,before,after);
        }
        // The typed characters may change the view, but they cannot prove submission.
        if (RevealReadback.hover(step)) {
            if (!sameApp || !"uia_snapshot".equals(after.code()) || !provesWindow(step,current)
                    || !"FOREGROUND".equals(relation) || "OTHER_PROCESS".equals(current.path("focus").textValue()))
                return waitFor(WindowTransition.UNKNOWN,step,before,after);
            boolean confirmed=RevealReadback.confirmed(step,current);
            return new NativeFeedback(confirmed ? WindowTransition.EXPECTED : WindowTransition.NO_CHANGE,
                    false,step,before,after);
        }
        if (EntryCorrection.withheld(step))
            return waitFor(WindowTransition.UNKNOWN,step,before,after);
        // The focus click may have expanded a suggestion list. It is not evidence of a
        // submitted query. Nothing except an exact live field proof can settle this refusal.
        if ("ENTRY_NOT_SELECTED".equals(output.path("reason").asText())
                && "uia_snapshot".equals(before.code()) && WebReadback.clickEditor(previous,step.arguments())
                && previous.hasNonNull("pageHostHash")) {
            var envelope=step.result();
            if (!refused || !sameApp || !WindowTransition.unselectedEntry(output)
                    || !"TARGET_MISMATCH".equals(envelope.path("code").textValue())
                    || !envelope.path("retryable").isBoolean() || !envelope.path("retryable").booleanValue()
                    || !step.arguments().path("effect_class").equals(output.path("effectClass"))
                    || !"uia_snapshot".equals(after.code()) || !freshId(calls,before)
                    || !before.arguments().path("app").equals(after.arguments().path("app"))
                    || before.arguments().path("app").asText("").isBlank()
                    || !editorReadback(step,previous,current))
                return waitFor(WindowTransition.UNKNOWN,step,before,after);
            return new NativeFeedback(WindowTransition.NO_CHANGE,false,step,before,after);
        }
        // A refused point is a pre-dispatch result. Similar labels or a different
        // surface cannot stand in for the missing live window and control proof.
        if (Set.of("UIA_REF_NO_BOUNDS","UIA_REF_POINT_UNVERIFIED","UIA_REF_WINDOW_MISMATCH").contains(output.path("reason").asText(""))) {
            boolean missedLink=WindowTransition.missedLink(output) && OwnerWebLaunch.isLink(step.arguments(),previous)
                    && "PUBLIC_READING".equals(step.arguments().path("link_kind").textValue())
                    && previous.path("title").equals(current.path("title"))
                    && RoutineRecovery.routine(previous,step.arguments());
            if (!refused || !sameApp || !(WindowTransition.noPointRefusal(output) || missedLink)
                    || !settledAfterPointRefusal(calls,step,before,after))
                return waitFor(WindowTransition.UNKNOWN,step,before,after);
            kind=pageChanged(previous,current) ? WindowTransition.PAGE_CHANGED : WindowTransition.NO_CHANGE;
            return new NativeFeedback(kind,false,step,before,after);
        }
        if (previous.has("surfaceRole") && "uia_snapshot".equals(after.code())
                && (!sameApp || !previous.path("surfaceRole").equals(current.path("surfaceRole"))))
            return new NativeFeedback(WindowTransition.PAGE_CHANGED,false,step,before,after);
        if (!sameApp) return waitFor(WindowTransition.UNKNOWN,step,before,after);
        if ("OTHER_PROCESS".equals(current.path("focus").asText())
                && !"OTHER_PROCESS".equals(previous.path("focus").asText()))
            return waitFor(WindowTransition.FOCUS_LOST,step,before,after);
        if (kind==WindowTransition.FOCUS_LOST) {
            boolean back="FOREGROUND".equals(relation) || !output.has("targetState")
                    && Set.of("MATCHED","CONTAINED").contains(current.path("focus").asText());
            return new NativeFeedback(kind,!back,step,before,after);
        }
        if (refused) {
            // A refusal with proven zero effect needs a new observation, not a blanket grant.
            // Use the normal repeat check even when the fresh read looks identical.
            if (pageChanged(previous,current)) kind=WindowTransition.PAGE_CHANGED;
            else if (WindowTransition.sameVisibleState(previous,current)
                    || "window_vision_read".equals(after.code()) && !previous.path("title").asText("").isBlank()
                    && previous.path("title").equals(current.path("title"))) kind=WindowTransition.NO_CHANGE;
            return new NativeFeedback(kind,kind==WindowTransition.UNKNOWN,step,before,after);
        }
        if (!"uia_snapshot".equals(after.code())) return waitFor(kind,step,before,after);
        boolean imageBound="window_vision_read".equals(before.code());
        if (imageBound) {
            if (LoopCoordinator.boundImage(step,calls)==null)
                return waitFor(WindowTransition.UNKNOWN,step,before,after);
            if (pageChanged(previous,current))
                return new NativeFeedback(WindowTransition.PAGE_CHANGED,false,step,before,after);
            previous=earlierTree(calls,before);
            if (previous==null) return waitFor(kind,step,before,after);
        }
        var measurement=after.result().path("measurement");
        if (pageChanged(previous,current)) kind=WindowTransition.PAGE_CHANGED;
        else if ("UNKNOWN".equals(after.result().path("keyEffect").textValue())
                || "UNKNOWN".equals(step.result().path("keyEffect").textValue())
                || step.result().has("keyEffect") && after.result().path("measurementUnavailable").asBoolean())
            kind=WindowTransition.UNKNOWN;
        else if (!imageBound && editorReadback(step,previous,current)) kind=WindowTransition.EXPECTED;
        else if (WindowTransition.sameVisibleState(previous,current)) kind=WindowTransition.NO_CHANGE;
        else if (measurement.isObject())
            kind=measurement.path("requestedDirection").asBoolean() ? WindowTransition.EXPECTED : WindowTransition.UNKNOWN;
        else if (RoutineRecovery.partialDraft(step,previous,current)
                || observedReaction(step,previous,current,imageBound)) kind=WindowTransition.EXPECTED;
        boolean exhausted=measurement.path("remainingAttempts").asInt(-1)==0 && !measurement.path("inTolerance").asBoolean();
        boolean lostMeasurement=after.result().path("measurementUnavailable").asBoolean();
        return new NativeFeedback(kind,kind==WindowTransition.UNKNOWN || exhausted || lostMeasurement,step,before,after);
    }

    // Strict tool JSON may keep optional nulls in storage. ToolCatalog.arguments omits them on the wire.
    // A non-null field, even a malformed or partial point, must never count as a ref-only refusal.
    static boolean noPixelCoordinates(JsonNode args) {
        return args!=null && args.isObject() && !args.hasNonNull("x") && !args.hasNonNull("y")
                && !args.hasNonNull("x2") && !args.hasNonNull("y2");
    }

    static boolean occluded(LoopStore.Call step) {
        var result=step.result();
        return result!=null && "not_sent".equals(result.path("status").textValue())
                && WindowTransition.OCCLUDED.equals(result.path("code").textValue())
                && result.path("effectOccurred").isBoolean() && !result.path("effectOccurred").booleanValue()
                && !result.path("stop").asBoolean() && !result.path("retryable").asBoolean()
                && step.request()!=null && matchesReceipt(step) && WindowTransition.occluded(data(step))
                && noPixelCoordinates(step.arguments());
    }

    static boolean refusedPoint(LoopStore.Call step) {
        if (occluded(step)) return true;
        var result=step.result();
        var out=data(step);
        return matchesReceipt(step) && "failed".equals(result.path("status").asText())
                && "STALE_TARGET".equals(result.path("code").asText())
                && result.path("effectOccurred").isBoolean() && !result.path("effectOccurred").asBoolean()
                && result.path("retryable").isBoolean() && result.path("retryable").asBoolean()
                && "STALE_TARGET".equals(out.path("status").asText()) && "false".equals(out.path("effectOccurred").textValue())
                && "NONE".equals(out.path("verification").asText())
                && !step.arguments().hasNonNull("x") && !step.arguments().hasNonNull("y")
                && (WindowTransition.noPointRefusal(out) || WindowTransition.missedLink(out) || "UIA_REF_POINT_UNVERIFIED".equals(out.path("reason").asText()));
    }

    private static boolean settledAfterPointRefusal(List<LoopStore.Call> calls,LoopStore.Call step,
                                                     LoopStore.Call before,LoopStore.Call after) {
        if (!refusedPoint(step) || !"uia_snapshot".equals(before.code()) || !"uia_snapshot".equals(after.code())
                || !freshId(calls,before) || ref(data(before),step.arguments().path("ref").asText(""))==null) return false;
        var current=data(after);
        var old=data(before);
        var app=before.arguments().path("app");
        if (app.asText("").isBlank() || !app.equals(after.arguments().path("app"))
                || !provesWindow(step,current) || !"FOREGROUND".equals(current.at("/reactionTo/relation").asText())
                || current.path("title").asText("").isBlank() || !old.path("surfaceRole").equals(current.path("surfaceRole"))
                || "OTHER_PROCESS".equals(current.path("focus").asText())
                || !old.path("pageHostHash").equals(current.path("pageHostHash"))
                || old.path("offset").asInt()!=current.path("offset").asInt()) return false;
        for (var c:calls.reversed()) {
            if (c.ordinal()>=after.ordinal() || !finished(c)) continue;
            if (c.ordinal()<=step.ordinal() || !verifiedRead(c) || !app.equals(c.arguments().path("app"))) return false;
            if ("window_vision_read".equals(c.code())) {
                if (!current.path("title").equals(data(c).path("title"))
                        || !current.path("app").equals(data(c).path("app"))) return false;
                continue;
            }
            return freshId(calls,c) && provesWindow(step,data(c))
                    && current.path("reactionTo").equals(data(c).path("reactionTo"))
                    && WindowTransition.sameVisibleState(current,data(c));
        }
        return false;
    }

    private static boolean pageChanged(JsonNode a,JsonNode b) {
        return a.hasNonNull("pageHostHash") && b.hasNonNull("pageHostHash")
                && !a.path("pageHostHash").equals(b.path("pageHostHash"))
                || !a.path("title").asText("").isBlank() && !b.path("title").asText("").isBlank()
                && !a.path("title").equals(b.path("title"));
    }

    /** An image and tree have separate refs. A prior tree can supply comparisons only, never bindings. */
    private static JsonNode earlierTree(List<LoopStore.Call> calls,LoopStore.Call picture) {
        for (var c:calls.reversed()) {
            if (c.ordinal()>=picture.ordinal() || !finished(c)) continue;
            if (!verifiedRead(c)) return null;
            if ("uia_snapshot".equals(c.code())) {
                return samePictureContext(c,picture) ? data(c) : null;
            }
        }
        return null;
    }

    private static boolean samePictureContext(LoopStore.Call tree,LoopStore.Call picture) {
        return tree.arguments().path("app").equals(picture.arguments().path("app"))
                && data(tree).path("app").equals(data(picture).path("app"))
                && data(tree).path("title").equals(data(picture).path("title"));
    }

    // Proof of a specific field reaction, never proof of the task, a form submission or a retry permit.
    private static boolean editorReadback(LoopStore.Call step,JsonNode before,JsonNode after) {
        var proof=after.path("reactionTo");
        var args=step.arguments();
        boolean selection="SELECTION_REQUIRED".equals(proof.path("editorChange").textValue());
        if (!proof.hasNonNull("editorRef") || !sameForegroundPair(step,before,after)
                || (selection ? !WindowTransition.unselectedEntry(data(step))
                        : !"TRACKED".equals(data(step).path("targetState").asText())
                            || !Set.of("SENT_UNVERIFIED","VERIFIED").contains(data(step).path("status").asText()))
                || args.hasNonNull("x") || args.hasNonNull("y") || args.hasNonNull("link_kind")
                || !"MATCHED".equals(before.path("focus").asText()) || !"MATCHED".equals(after.path("focus").asText())
                || !"HTTPS".equals(before.path("webSafety").asText()) || !"HTTPS".equals(after.path("webSafety").asText())
                || !before.path("pageHostHash").asText("").matches("[0-9a-f]{64}")
                || !ordinary(before) || !ordinary(after)
                || dev.jarvis.shared.protocol.WindowInputSafety.classify(before,args)
                        !=dev.jarvis.shared.protocol.WindowInputSafety.Tier.ROUTINE) return false;
        var prior=ref(before,args.path("ref").asText(""));
        var current=ref(after,proof.path("editorRef").asText(""));
        if (prior==null || current==null || !ordinary(prior) || !ordinary(current)
                || !prior.path("inDocument").asBoolean() || !current.path("inDocument").asBoolean()
                || !Set.of("edit","combo").contains(prior.path("k").asText())
                || !prior.path("k").equals(current.path("k")) || !current.path("f").asBoolean()) return false;
        for (var item : after.path("refs")) if (item!=current && item.path("f").asBoolean()) return false;
        return switch (proof.path("editorChange").asText()) {
            case "FOCUS_ENTERED" -> "click".equals(args.path("action").asText()) && !prior.path("f").asBoolean();
            case "SELECTION_REQUIRED" -> WebReadback.clickEditor(before,args)
                    && !args.path("text").asText("").isBlank() && !args.hasNonNull("chain_from");
            case "EMPTY_TO_EXACT" -> "type".equals(args.path("action").asText())
                    && !args.path("text").asText("").isBlank() && !data(step).hasNonNull("submitStatus")
                    && "COMPLETE".equals(data(step).path("typedStatus").asText("COMPLETE"));
            default -> false;
        };
    }

    private static boolean observedReaction(LoopStore.Call step, JsonNode before, JsonNode after, boolean imageBound) {
        if (!Set.of("SENT_UNVERIFIED","VERIFIED").contains(data(step).path("status").asText())) return false;
        if (before.path("offset").asInt()!=after.path("offset").asInt()) return false;
        var args=step.arguments();
        var action=args.path("action").asText();
        if ("type".equals(action)) {
            String typed=args.path("text").asText("");
            return !typed.isBlank() && contains(after,typed) && !contains(before,typed);
        }
        if ("type_and_submit".equals(action)) return freshResult(step,before,after);
        if ("scroll".equals(action)) return scrolled(step,before,after,imageBound);
        if (!Set.of("click","double_click","hotkey").contains(action)) return false;
        var target=ref(before,args.path("ref").asText(""));
        boolean byPoint=args.hasNonNull("x");
        if ((byPoint || args.hasNonNull("y")) && !imageBound) return false;
        if (!byPoint && "click".equals(action) && target!=null) {
            if (expansionChanged(step,before,after,target)) return true;
            if (!imageBound && editorProof(step,before,after,target)==EditorProof.MATCHED) return true;
            for (var field:List.of("toggled","selected")) {
                if (!target.path(field).isBoolean()) continue;
                var prior=uniqueState(before,target,field);
                var next=uniqueState(after,target,field);
                if (prior!=null && next!=null && !prior.equals(next)) return true;
            }
        }
        if (!byPoint && target!=null && "click".equals(action) && selectedButtonChanged(before,after,target))
            return true;
        for (var row:after.path("refs")) {
            if (!row.path("f").asBoolean(false)) continue;
            if (!byPoint && !"hotkey".equals(action) && (target==null || !sameControl(row,target))) continue;
            boolean wasFocused=false;
            for (var old:before.path("refs"))
                if (old.path("f").asBoolean(false) && sameControl(row,old)) wasFocused=true;
            if (!wasFocused) return true;
        }
        return false;
    }

    // A trigger and the editor it reveals have different roles and different IDs.
    // No labels or page contents leave the comparison. This only explains focus.
    enum EditorProof { NOT_APPLICABLE, UNBOUND, UNSAFE, AMBIGUOUS, LABEL_MISMATCH, MATCHED,
        FOCUS_ENTERED, EMPTY_TO_EXACT, SELECTION_REQUIRED }

    boolean selectionOnly() {
        return !needsRead && transition==WindowTransition.NO_CHANGE && after!=null
                && WindowTransition.unselectedEntry(data(action))
                && "SELECTION_REQUIRED".equals(data(after).at("/reactionTo/editorChange").textValue());
    }

    EditorProof editorProof() {
        if (selectionOnly()) return EditorProof.SELECTION_REQUIRED;
        if (before!=null && after!=null && "uia_snapshot".equals(before.code()) && "uia_snapshot".equals(after.code())
                && data(after).path("reactionTo").has("editorRef")) {
            if (needsRead || transition!=WindowTransition.EXPECTED || !editorReadback(action,data(before),data(after)))
                return EditorProof.UNBOUND;
            return "click".equals(action.arguments().path("action").asText())
                    ? EditorProof.FOCUS_ENTERED : EditorProof.EMPTY_TO_EXACT;
        }
        if (before==null || after==null || !"uia_snapshot".equals(before.code()) || !"uia_snapshot".equals(after.code())
                || !"click".equals(action.arguments().path("action").asText())) return EditorProof.NOT_APPLICABLE;
        return editorProof(action,data(before),data(after),ref(data(before),action.arguments().path("ref").asText("")));
    }

    private static EditorProof editorProof(LoopStore.Call step,JsonNode before,JsonNode after,JsonNode target) {
        if (target==null || !Set.of("menuitem","button").contains(target.path("k").asText("")))
            return EditorProof.NOT_APPLICABLE;
        var args=step.arguments();
        if (!Set.of("SENT_UNVERIFIED","VERIFIED").contains(data(step).path("status").asText())
                || args.hasNonNull("x") || args.hasNonNull("y") || !completeForegroundPair(step,before,after)
                || !before.path("app").equals(after.path("app")) || before.path("app").asText("").isBlank()
                || !"MATCHED".equals(before.path("focus").asText()) || !"MATCHED".equals(after.path("focus").asText())
                || !before.path("pageHostHash").asText("").matches("[0-9a-f]{64}")) return EditorProof.UNBOUND;
        if (!RoutineRecovery.routine(before,args) || target.hasNonNull("expanded") || target.hasNonNull("toggled")
                || target.hasNonNull("selected") || !ordinary(after)) return EditorProof.UNSAFE;
        String label=normalized(target.path("n").asText(""));
        if (label.codePoints().noneMatch(Character::isLetterOrDigit) || label.startsWith("[")
                || label.contains("[đã ẩn]") || label.endsWith("…") || label.endsWith("...")) return EditorProof.AMBIGUOUS;
        JsonNode document=null;
        int triggers=0;
        for (var item:before.path("refs")) {
            if (item.path("inDocument").asBoolean()) return EditorProof.AMBIGUOUS;
            if (Set.of("button","menuitem").contains(item.path("k").asText(""))
                    && label.equals(normalized(item.path("n").asText("")))) triggers++;
            if (!item.path("f").asBoolean()) continue;
            if (document!=null || !"document".equals(item.path("k").asText())) return EditorProof.AMBIGUOUS;
            document=item;
        }
        if (document==null || triggers!=1 || document.path("n").asText("").isBlank()) return EditorProof.AMBIGUOUS;
        JsonNode editor=null;
        int documents=0;
        for (var item:after.path("refs")) {
            if (sameControl(item,document)) documents++;
            boolean inPage=item.path("inDocument").booleanValue();
            boolean focused=item.path("f").booleanValue();
            if (!inPage && !focused) continue;
            if (editor!=null || !inPage || !focused || !"edit".equals(item.path("k").asText()))
                return EditorProof.AMBIGUOUS;
            editor=item;
        }
        if (editor==null || documents!=1) return EditorProof.AMBIGUOUS;
        if (!ordinary(editor) || editor.path("noBounds").asBoolean() || !editor.path("p").isArray())
            return EditorProof.UNSAFE;
        boolean editable=false;
        for (var pattern:editor.path("p")) if ("value".equals(pattern.asText())) editable=true;
        if (!editable) return EditorProof.UNSAFE;
        return label.equals(normalized(editor.path("n").asText(""))) ? EditorProof.MATCHED : EditorProof.LABEL_MISMATCH;
    }

    private static boolean ordinary(JsonNode subject) {
        return !subject.path("private").asBoolean() && !subject.path("password").asBoolean()
                && "NONE".equals(subject.path("consequence").asText("NONE"));
    }

    /** Compare explicit states on complete trees. A new paragraph, a new ref id or
     * a different set of visible children is not evidence that the target expanded. */
    private static boolean expansionChanged(LoopStore.Call step,JsonNode before,JsonNode after,JsonNode target) {
        if (!target.path("expanded").isBoolean() || target.path("n").asText("").isBlank()
                || target.path("n").asText().contains("[đã ẩn]") || step.arguments().hasNonNull("y")
                || !completeForegroundPair(step,before,after)) return false;
        var prior=uniqueState(before,target,"expanded");
        var next=uniqueState(after,target,"expanded");
        return prior!=null && next!=null && !prior.equals(next);
    }

    /** A submitted query can replace results in-place. Require a new, non-echo result on
     * the same foreground surface. This proves a reaction only, never a citation or goal. */
    private static boolean freshResult(LoopStore.Call step,JsonNode before,JsonNode after) {
        var receipt=data(step);
        var args=step.arguments();
        if (!"TRACKED".equals(receipt.path("targetState").asText())
                || !"COMPLETE".equals(receipt.path("typedStatus").asText())
                || !"SENT".equals(receipt.path("submitStatus").asText())
                || !provesWindow(step,after) || !"FOREGROUND".equals(after.at("/reactionTo/relation").asText())
                || before.path("title").asText("").isBlank() || !before.path("title").equals(after.path("title"))
                || !before.path("pageHostHash").equals(after.path("pageHostHash"))
                || !before.path("surfaceRole").equals(after.path("surfaceRole"))
                || args.hasNonNull("x") || args.hasNonNull("y") || OwnerWebLaunch.submittedToken(args)!=null) return false;
        var editor=ref(before,args.path("ref").asText(""));
        if (editor==null || !editor.path("f").asBoolean()
                || !Set.of("edit","combo").contains(editor.path("k").asText())) return false;
        String query=normalized(args.path("text").asText(""));
        if (query.codePoints().noneMatch(Character::isLetterOrDigit)) return false;
        String word="[\\p{L}\\p{M}\\p{N}_]";
        var phrase=Pattern.compile("(?<!"+word+")"+Pattern.quote(query)+"(?!"+word+")");
        var previous=new java.util.HashSet<String>();
        for (var row:before.path("refs")) previous.add(normalized(row.path("n").asText("")));
        for (var row:after.path("refs")) {
            if (!Set.of("link","listitem").contains(row.path("k").asText())) continue;
            var name=normalized(row.path("n").asText(""));
            var match=phrase.matcher(name);
            if (!previous.contains(name) && match.find()
                    && match.replaceAll("").codePoints().anyMatch(Character::isLetterOrDigit)) return true;
        }
        return false;
    }

    private static String normalized(String label) {
        return Normalizer.normalize(label,Normalizer.Form.NFC).strip().toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+"," ");
    }

    /** Some controls replace their caption instead of exposing a toggle state. Only the
     * selected button may have changed, in an otherwise identical, complete ordered list. */
    private static boolean selectedButtonChanged(JsonNode before,JsonNode after,JsonNode target) {
        if (!"button".equals(target.path("k").asText()) || target.path("n").asText().isBlank()
                || before.path("truncated").asBoolean(true) || after.path("truncated").asBoolean(true)) return false;
        var left=before.path("refs");
        var right=after.path("refs");
        if (!left.isArray() || !right.isArray() || left.size()!=right.size()) return false;
        boolean replaced=false;
        for (int i=0;i<left.size();i++) {
            var a=left.get(i);
            var b=right.get(i);
            if (sameControl(b,target)) return false;
            if (a==target) {
                if (!a.path("k").equals(b.path("k")) || !a.path("p").equals(b.path("p"))
                        || b.path("n").asText().isBlank() || !a.path("consequence").equals(b.path("consequence")))
                    return false;
                replaced=true;
            } else if (!sameControl(a,b) || !a.path("p").equals(b.path("p"))) return false;
        }
        return replaced;
    }

    private static Boolean uniqueState(JsonNode view,JsonNode target,String field) {
        Boolean state=null;
        for (var row:view.path("refs")) {
            if (!sameControl(row,target)) continue;
            if (state!=null || !row.path(field).isBoolean()) return null;
            state=row.path(field).booleanValue();
        }
        return state;
    }

    private static boolean contains(JsonNode view,String typed) {
        for (var text:view.path("texts")) if (typed.equals(text.textValue())) return true;
        return false;
    }

    private static JsonNode ref(JsonNode view,String id) {
        for (var row:view.path("refs")) if (id.equals(row.path("r").asText())) return row;
        return null;
    }

    private static boolean sameControl(JsonNode a,JsonNode b) {
        return a.path("k").isTextual() && a.path("k").equals(b.path("k")) && a.path("n").equals(b.path("n"));
    }

    private static boolean completeForegroundPair(LoopStore.Call step,JsonNode before,JsonNode after) {
        return "TRACKED".equals(data(step).path("targetState").asText()) && sameForegroundPair(step,before,after);
    }

    private static boolean sameForegroundPair(LoopStore.Call step,JsonNode before,JsonNode after) {
        return provesWindow(step,after)
                && "FOREGROUND".equals(after.at("/reactionTo/relation").asText())
                && !before.path("truncated").asBoolean(true) && !after.path("truncated").asBoolean(true)
                && before.path("offset").asInt()==0 && after.path("offset").asInt()==0
                && !before.path("title").asText("").isBlank() && before.path("title").equals(after.path("title"))
                && before.path("pageHostHash").equals(after.path("pageHostHash"))
                && before.path("surfaceRole").equals(after.path("surfaceRole"));
    }

    // Diagnostics only. Do not include page titles, controls, positions or runtime IDs.
    String scrollProof() {
        if (action==null || !"scroll".equals(action.arguments().path("action").asText())) return "N_A";
        if (before==null || after==null) return "NO_PAIR";
        var target=ref(data(before),action.arguments().path("ref").asText());
        if (target==null || !"uia_snapshot".equals(before.code())) return "OTHER_TARGET";
        if (target.path("scroll").has("verticalPercent")) return "OBSERVED_AXIS";
        if (!WindowTransition.validVerticalWitness(data(after))) return "NO_BASELINE";
        return transition==WindowTransition.EXPECTED && !needsRead
                && scrolled(action,data(before),data(after),false) ? "DISPATCH_AND_READBACK" : "UNCONFIRMED";
    }

    private static boolean scrolled(LoopStore.Call step,JsonNode before,JsonNode after,boolean imageBound) {
        var args=step.arguments();
        String direction=args.path("text").asText("");
        if (!Set.of("up","down","left","right").contains(direction)) return false;
        String axis=Set.of("up","down").contains(direction) ? "verticalPercent" : "horizontalPercent";
        var target=args.hasNonNull("x") ? null : ref(before,args.path("ref").asText());
        // A lazy document can acquire its vertical axis between snapshot and
        // dispatch. Never infer zero from a missing axis or borrow a child's value.
        if (!imageBound && target!=null && "verticalPercent".equals(axis) && !target.path("scroll").has(axis)
                && "document".equals(target.path("k").textValue()) && target.path("f").asBoolean()) {
            var proof=after.path("reactionTo");
            var receipt=data(step);
            if (args.hasNonNull("y") || !completeForegroundPair(step,before,after)
                    || !"SENT_UNVERIFIED".equals(receipt.path("status").textValue())
                    || !"CUA_ACCEPTED_NEEDS_OBSERVATION".equals(receipt.path("reason").textValue())
                    || !receipt.path("effectClass").equals(args.path("effect_class"))
                    || !RoutineRecovery.routine(before,args) || !WindowTransition.validVerticalWitness(after)
                    || WindowTransition.focusedDocument(before,args.path("ref").textValue())==null) return false;
            var current=ref(after,proof.path("scrollRef").textValue());
            if (current==null || !sameControl(target,current) || !uniqueFocusedControl(before,target)
                    || !uniqueFocusedControl(after,current)) return false;
            double delta=current.at("/scroll/verticalPercent").asDouble()-proof.path("verticalFrom").asDouble();
            return "down".equals(direction) ? delta>0 : delta<0;
        }
        // A child under the pointer may scroll its container.
        var prior=uniqueScroller(before,axis,target!=null && target.path("scroll").has(axis) ? target : null);
        if (prior==null && imageBound && args.path("x").isIntegralNumber() && args.path("y").isIntegralNumber()
                && completeForegroundPair(step,before,after)) {
            // A transient child may also have advertised a scroll range. The sole
            // remaining scroller must have been uniquely focused in BOTH trees.
            var remaining=uniqueScroller(after,axis,null);
            if (remaining!=null && uniqueFocusedControl(after,remaining) && uniqueFocusedControl(before,remaining))
                prior=uniqueScroller(before,axis,remaining);
        }
        if (prior==null) return false;
        var next=uniqueScroller(after,axis,prior);
        if (next==null) return false;
        double delta=next.path("scroll").path(axis).asDouble()-prior.path("scroll").path(axis).asDouble();
        return Set.of("down","right").contains(direction) ? delta>0 : delta<0;
    }

    private static boolean uniqueFocusedControl(JsonNode view,JsonNode target) {
        String name=target.path("n").asText("");
        if (name.isBlank() || name.contains("[đã ẩn]") || !"MATCHED".equals(view.path("focus").asText())
                || !Boolean.TRUE.equals(uniqueState(view,target,"f"))) return false;
        boolean scrollPattern=false;
        for (var item:view.path("refs")) {
            if (!item.path("f").asBoolean()) continue;
            if (!sameControl(item,target)) return false;
            for (var pattern:item.path("p")) if ("scroll".equals(pattern.textValue())) scrollPattern=true;
        }
        return scrollPattern;
    }

    private static JsonNode uniqueScroller(JsonNode view,String axis,JsonNode selected) {
        JsonNode found=null;
        for (var item:view.path("refs")) {
            if (!item.path("scroll").path(axis).isNumber() || selected!=null && !sameControl(item,selected)) continue;
            if (found!=null) return null;
            found=item;
        }
        return found;
    }

    boolean repeats(JsonNode next) {
        if (before==null || after==null) return false;
        var args=action.arguments();
        if (transition==WindowTransition.NO_CHANGE) {
            if ((WindowTransition.noPointRefusal(data(action)) || WindowTransition.missedLink(data(action)))
                    && !next.hasNonNull("x") && !next.hasNonNull("y")
                    && args.path("action").equals(next.path("action"))) {
                var rejected=ref(data(before),args.path("ref").asText(""));
                var offered=ref(data(after),next.path("ref").asText(""));
                if (rejected!=null && offered!=null && sameControl(rejected,offered)) return true;
            }
            return NativeNavigationCycle.equivalent(data(before),args,data(after),next);
        }
        if (transition!=WindowTransition.EXPECTED || !"type_and_submit".equals(args.path("action").asText())
                || !next.path("action").equals(args.path("action")) || !next.path("text").equals(args.path("text"))
                || !freshResult(action,data(before),data(after))) return false;
        var now=ref(data(after),next.path("ref").asText(""));
        return now!=null && now.path("f").asBoolean()
                && sameControl(now,ref(data(before),args.path("ref").asText("")));
    }

    /** New proposal, never proof of the old effect. The new observation has
     * its own binding; reactionTo is the Agent's link to the preceding one. */
    boolean mayMoveOn() {
        if (!needsRead || transition!=WindowTransition.UNKNOWN || before==null || after==null
                || !"uia_snapshot".equals(after.code()) || !verifiedRead(after)
                || before.ordinal()>=action.ordinal() || action.ordinal()>=after.ordinal()
                || after.result().has("measurement") || after.result().path("measurementUnavailable").asBoolean()
                || action.result().path("stop").asBoolean() || InputInterruption.interrupted(data(action))) return false;
        var prior=data(before);
        var now=data(after);
        if (prior.path("app").asText("").isBlank()
                || !prior.path("app").asText().equalsIgnoreCase(now.path("app").asText())
                || "OTHER_PROCESS".equals(now.path("focus").asText())
                || !provesWindow(action,now) || !"FOREGROUND".equals(now.at("/reactionTo/relation").textValue())) return false;
        if (nothingSent() || EntryCorrection.withheld(action)) return true;
        var args=action.arguments();
        boolean byImage="window_vision_read".equals(before.code());
        if (byImage!=args.hasNonNull("x") || byImage!=args.hasNonNull("y")) return false;
        var receipt=action.result();
        return "SENT_UNVERIFIED".equals(receipt.path("code").textValue())
                && "unknown".equals(receipt.path("status").textValue())
                && "SENT_UNVERIFIED".equals(data(action).path("status").textValue())
                && WindowInputSafety.classify(prior,action.arguments())==WindowInputSafety.Tier.ROUTINE;
    }

    private boolean nothingSent() {
        var receipt=action.result();
        return occluded(action) || "failed".equals(receipt.path("status").textValue())
                && receipt.path("retryable").isBoolean() && receipt.path("retryable").booleanValue()
                && receipt.path("effectOccurred").isBoolean() && !receipt.path("effectOccurred").booleanValue()
                && WindowTransition.refusedBeforeInput(data(action));
    }

    private static boolean commits(JsonNode next) {
        if (!"hotkey".equals(next.path("action").textValue())) return false;
        int[] keys=keys(next);
        if (keys==null) return true;
        int key=keys[keys.length-1];
        return key==0x0d || key==0x20; // Enter / Space also commit with modifiers.
    }

    private static int[] keys(JsonNode args) {
        try {
            var keys=KeyboardChord.parse(args.path("text").asText(""));
            // Modifier order and left/right aliases are not different ways of pressing the same shortcut.
            for(int i=0;i<keys.length;i++) keys[i]=switch(keys[i]) {
                case 0xa0,0xa1 -> 0x10;
                case 0xa2,0xa3 -> 0x11;
                case 0xa4,0xa5 -> 0x12;
                case 0x5c -> 0x5b;
                default -> keys[i];
            };
            Arrays.sort(keys,0,keys.length-1);
            return keys;
        } catch (IllegalArgumentException invalid) { return null; }
    }

    private static boolean sameRow(JsonNode view,JsonNode target,JsonNode fresh,JsonNode chosen) {
        int index=view.path("offset").asInt()-fresh.path("offset").asInt();
        for (var row:view.path("refs")) {
            if (row.path("r").equals(target.path("r")))
                return index>=0 && chosen.path("r").equals(fresh.path("refs").path(index).path("r"));
            index++;
        }
        return false;
    }

    private static boolean sameLabel(JsonNode left,JsonNode right) {
        String name=normalized(left.path("n").asText(""));
        return !name.isEmpty() && name.equals(normalized(right.path("n").asText("")));
    }

    /** Treat possible repetitions conservatively. A row or caption can veto a repeat,
     * never authorize an action. New proposals still pass the regular dispatch checks. */
    boolean mayRepeatLast(JsonNode next) {
        var args=action.arguments();
        String was=args.path("action").asText(), now=next.path("action").asText();
        if ("hotkey".equals(was)) {
            if (!"hotkey".equals(now)) return false;
            int[] first=keys(args), second=keys(next);
            return first==null || second==null || Arrays.equals(first,second);
        }
        boolean typed=Set.of("type","type_and_submit").contains(was);
        boolean typing=Set.of("type","type_and_submit").contains(now);
        boolean click=Set.of("click","double_click","right_click").contains(was);
        boolean clicking=Set.of("click","double_click","right_click").contains(now);
        var old=data(before);
        var fresh=data(after);
        var target=ref(old,args.path("ref").asText(""));
        var chosen=ref(fresh,next.path("ref").asText(""));
        boolean point=next.hasNonNull("x") || next.hasNonNull("y");
        if (nothingSent()) {
            if (!was.equals(now) && !(click && clicking || typed && typing)) return false;
            if (args.hasNonNull("x")) return point;
            if (point) return false; // A new image point instead of a refused UIA ref.
            return target==null || chosen==null || sameControl(chosen,target)
                    || sameLabel(chosen,target) || sameRow(old,target,fresh,chosen);
        }
        if (typed) return typing || commits(next);
        if ("drag".equals(was) && "drag".equals(now)) {
            return point || target==null || chosen==null || sameControl(chosen,target)
                    || sameRow(old,target,fresh,chosen);
        }
        if (!click) return false;
        if (commits(next)) return true;
        if (!clicking) return false;
        if (point || chosen==null || chosen.path("f").asBoolean()) return true;
        if (target==null) return false; // Previous image had no UIA target.
        if (sameLabel(chosen,target) || sameControl(chosen,target) || sameRow(old,target,fresh,chosen)) return true;
        if (!chosen.path("k").equals(target.path("k"))) return false;
        for (var item:old.path("refs")) if (sameControl(item,chosen)) return false;
        return true; // Same kind, new control: possibly the old target with a different label.
    }

    boolean permits(String code) {
        if (selectionOnly() || mayMoveOn()) return READS.contains(code) || "window_input_action".equals(code);
        return !needsRead || READS.contains(code) || "list_open_windows".equals(code)
                && (transition==WindowTransition.WINDOW_GONE || transition==WindowTransition.DIALOG);
    }

    private static NativeFeedback waitFor(WindowTransition kind,LoopStore.Call step,
                                           LoopStore.Call before,LoopStore.Call after) {
        return new NativeFeedback(kind,true,step,before,after);
    }

    private static JsonNode data(LoopStore.Call call) { return call.result().path("data"); }
    private static boolean finished(LoopStore.Call c) {
        return c.request()!=null && "FINAL".equals(c.state()) && c.result()!=null;
    }
    static boolean verifiedRead(LoopStore.Call c) {
        return finished(c) && "verified".equals(c.result().path("status").asText())
                && "AGENT_READBACK".equals(c.result().path("code").asText())
                && data(c).path("bindingId").asText().matches("win_[0-9a-f]{16}")
                && data(c).path("snapshotId").asText().matches("uia_[0-9a-f]{16}")
                && ("uia_snapshot".equals(c.code()) && "OK".equals(data(c).path("status").asText())
                || "window_vision_read".equals(c.code()) && "VERIFIED".equals(data(c).path("status").asText())
                && "IMAGE_PIXELS".equals(data(c).path("coordinateSpace").asText()));
    }

    static boolean matchesReceipt(LoopStore.Call action) {
        var out=data(action);
        var args=action.arguments();
        return WindowTransition.consistent(out) && out.hasNonNull("bindingId")
                && out.path("bindingId").equals(args.path("binding_id"))
                && out.path("snapshotId").equals(args.path("snapshot_id"))
                && out.path("action").equals(args.path("action"))
                && out.path("ref").equals(args.path("ref"));
    }

    static boolean provesWindow(LoopStore.Call action, JsonNode view) {
        var out=data(action);
        var proof=view.path("reactionTo");
        return matchesReceipt(action) && !Set.of("GONE","OWNED_MODAL").contains(out.path("targetState").asText())
                && Set.of("FOREGROUND","BACKGROUND").contains(proof.path("relation").asText())
                && proof.path("snapshotId").equals(action.arguments().path("snapshot_id"));
    }

    static boolean freshId(List<LoopStore.Call> calls,LoopStore.Call read) {
        for (var c:calls) {
            if (c.ordinal()>=read.ordinal()) break;
            if (READS.contains(c.code()) && finished(c) && data(c).path("snapshotId").equals(data(read).path("snapshotId")))
                return false;
        }
        return true;
    }

    private static LoopStore.Call boundView(List<LoopStore.Call> calls,int at,LoopStore.Call action) {
        var args=action.arguments();
        for (int i=at-1;i>=0;i--) {
            var c=calls.get(i);
            if (!finished(c)) continue;
            if (c.ordinal()>=action.ordinal() || ToolCatalog.WINDOW_INPUT_ACTION.equals(c.code())
                    || Set.of("open_application","browser_open_in","focus_window","uia_invoke").contains(c.code())) return null;
            if (!READS.contains(c.code())) continue;
            if (!verifiedRead(c)) return null;
            if (data(c).path("bindingId").equals(args.path("binding_id"))
                    && data(c).path("snapshotId").equals(args.path("snapshot_id"))) return c;
            if (!"window_vision_read".equals(c.code()) || args.hasNonNull("x") || args.hasNonNull("y")) return null;
            return treeBehindPictures(calls.subList(0,at),action);
        }
        return null;
    }

    /** A still can precede a UIA-bound action without consuming the tree. Recover
     * only the tree admitted at dispatch and never use image labels as identity. */
    private static LoopStore.Call treeBehindPictures(List<LoopStore.Call> history,LoopStore.Call action) {
        var args=action.arguments();
        var tree=LoopCoordinator.observedUiaData(history,args);
        if (tree==null || tree.path("app").asText("").isBlank() || tree.path("title").asText("").isBlank()
                || ref(tree,args.path("ref").asText(""))==null) return null;
        var pictures=new java.util.ArrayList<LoopStore.Call>();
        for (var c:history.reversed()) {
            if (!finished(c)) continue;
            if (c.ordinal()>=action.ordinal() || !verifiedRead(c) || !freshId(history,c)) return null;
            if ("uia_snapshot".equals(c.code())) {
                if (!tree.equals(data(c)) || c.arguments().path("app").asText("").isBlank()) return null;
                return pictures.stream().allMatch(p -> samePictureContext(c,p)) ? c : null;
            }
            if (c.arguments().path("observe_ms").asInt()!=0) return null;
            pictures.add(c);
        }
        return null;
    }
}
