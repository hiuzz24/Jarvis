package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.BrowserLinkPolicy;
import dev.jarvis.shared.protocol.PendingPublicLink;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.ToolProtocol;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** One stack frame per one-use click permit. No address is kept for reuse, and no URL comes from model arguments. */
final class BrowserLinkGuard {
    private BrowserLinkGuard() {}
    static final String CONFIRM = "BROWSER_LINK_CONFIRMATION_REQUIRED";
    static final String UNKNOWN = "BROWSER_DOMAIN_UNVERIFIED";
    static final String CHANGED = "BROWSER_DOMAIN_CHANGED";

    record Evidence(String host, boolean secure, String target, boolean pending, String label,
                    boolean search, PublicNavigation.Verdict state, String documentKey) {
        Evidence(String host, boolean secure, String target, boolean pending, String label,
                 boolean search, PublicNavigation.Verdict state) {
            this(host,secure,target,pending,label,search,state,null);
        }
        Evidence(String host, boolean secure, String target) {
            this(host,secure,target,false,"",false,secure ? PublicNavigation.Verdict.HTTPS : PublicNavigation.Verdict.HTTP);
        }
        static Evidence loading() { return new Evidence(null,false,null,true,"",false,null); }
        @Override public String toString() { return "[local browser evidence]"; }
    }
    @FunctionalInterface interface Reader {
        Evidence read(WindowCandidate window, String runtime, BooleanSupplier active) throws Exception;
    }
    @FunctionalInterface interface Click { JsonNode send() throws Exception; }

    private enum ReadGap { LATE, EMPTY, NO_HOST, READ_ERROR, PREVIOUS_HOST }

    private static void gap(ReadGap kind) {
        System.out.println("NEXA browser document read="+kind);
    }

    /** Only log categories emitted by our helper. Its stdout can also contain private UI data. */
    static String documentFault(int exitCode, String stdout) {
        if (exitCode != 3 || stdout == null) return "UNCLASSIFIED";
        return switch (stdout) {
            case "PROBE_DPI", "PROBE_ROOT", "PROBE_MISSING", "PROBE_NOT_READ_ONLY", "PROBE_OFFSCREEN",
                    "PROBE_INVALID_ADDRESS", "PROBE_INITIAL_BLANK", "PROBE_NON_WEB", "PROBE_CREDENTIAL",
                    "PROBE_ROOT_CHANGED", "PROBE_SURFACE_CHANGED", "PROBE_ADDRESS_CHANGED", "PROBE_EXCEPTION" -> stdout;
            default -> "UNCLASSIFIED";
        };
    }

    static Evidence probe(WindowCandidate window, String runtime, BooleanSupplier active) throws Exception {
        WindowsTools.check(active);
        if (!sameProcess(window)) throw new ToolFailure(ToolProtocol.Error.BROWSER_IDENTITY_CHANGED);
        var output = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(window,
                runtime == null ? "probe_document" : "probe_link", runtime, null, null, null, active, 4);
        WindowsTools.check(active);
        if (!sameProcess(window)) throw new ToolFailure(ToolProtocol.Error.BROWSER_IDENTITY_CHANGED);
        return classifyProbe(runtime==null,output.exitCode(),output.stdout());
    }

    static Evidence classifyProbe(boolean document,int exit,String raw) throws Exception {
        if (exit!=0) {
            if (!document) return null;
            String issue=documentFault(exit,raw);
            return switch (issue) {
                case "PROBE_INITIAL_BLANK","PROBE_MISSING","PROBE_OFFSCREEN" -> null;
                case "PROBE_EXCEPTION","PROBE_DPI" -> throw new ToolFailure(ToolProtocol.Error.NATIVE_ERROR);
                case "PROBE_CREDENTIAL","PROBE_INVALID_ADDRESS","PROBE_NON_WEB","PROBE_NOT_READ_ONLY" ->
                        new Evidence(null,false,"",false,"",false,PublicNavigation.Verdict.BLOCK);
                default -> throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
            };
        }
        if (raw==null || raw.isBlank()) return null;
        if (document && "DOCUMENT_PENDING".equals(raw)) return Evidence.loading();
        if ("PRIVATE".equals(raw)) return new Evidence(null, false, null);
        var data=dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(raw);
        if (document && data!=null) {
            String address=data.path("documentAddress").asText("");
            var state=PublicNavigation.document(address,data.path("surfaceText").asText(""));
            // Denial takes precedence over missing metadata and the deadline.
            if (!state.readable() && (!address.isBlank() || state!=PublicNavigation.Verdict.BLOCK))
                return new Evidence(null,false,"",false,"",false,state);
            if (data.path("host").asText("").isBlank() || address.isBlank())
                return new Evidence("",false,"");
        }
        var evidence=parseEvidence(data);
        if (document && evidence==null) throw new ToolFailure(ToolProtocol.Error.ACCESS_DENIED);
        return evidence;
    }

    static Evidence parseEvidence(JsonNode json) {
        if (json == null || !json.path("host").isTextual() || !json.path("target").isTextual()) return null;
        String address=json.path("documentAddress").asText("");
        String host=PublicNavigation.host(address);
        var state=PublicNavigation.document(address,json.path("surfaceText").asText(""));
        if (state.readable() && (host==null || !host.equalsIgnoreCase(json.path("host").asText()))) return null;
        return new Evidence(host,"https".equalsIgnoreCase(address.split(":",2)[0]),json.path("target").textValue(),
                false,json.path("caption").asText(""),PublicNavigation.searchDocument(address),state,
                state.readable() ? documentKey(address) : null);
    }

    // Only for local equality during this click. An anchor does not imply a new document.
    // Called after PublicNavigation has checked scheme, host and any explicit port.
    static String documentKey(String address) {
        var uri = URI.create(address);
        String path = uri.getRawPath();
        String key = uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost().toLowerCase(Locale.ROOT)
                + (path.isEmpty() ? "/" : path)
                + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        return LargePayloadProtocol.sha256Hex(key.getBytes(StandardCharsets.UTF_8));
    }

    private static String denied(PublicNavigation.Verdict verdict) {
        if (verdict==null) return UNKNOWN;
        return switch(verdict) {
            case WARNING -> "BROWSER_SECURITY_WARNING";
            case ALTERNATIVE -> "BROWSER_ALTERNATIVE_REQUIRED";
            case LEAVE -> "BROWSER_LEAVE_PAGE";
            case ASK -> CONFIRM;
            case BLOCK -> "BROWSER_LINK_OUT_OF_SCOPE";
            default -> null;
        };
    }

    private static boolean sameProcess(WindowCandidate window) {
        return window != null && window.hwnd() != 0 && window.pid() > 0 && window.processStartEpochMs() > 0
                && window.visible() && !window.iconic() && !window.elevated()
                && ProcessHandle.of(window.pid()).flatMap(p -> p.info().startInstant())
                    .map(Instant::toEpochMilli).orElse(-1L) == window.processStartEpochMs();
    }

    static JsonNode click(Map<String, String> args, WindowCandidate window, String runtime,
                          BooleanSupplier active, Reader reader, Click send) throws Exception {
        return click(args,window,runtime,active,reader,send,System::nanoTime);
    }

    static JsonNode click(Map<String, String> args, WindowCandidate window, String runtime,
                          BooleanSupplier active, Reader reader, Click send,
                          java.util.function.LongSupplier clock) throws Exception {
        String scope = args.get("link_policy");
        if (scope == null) return send.send();
        if (!BrowserLinkPolicy.SCOPES.contains(scope) || !"click".equals(args.get("action"))
                || args.containsKey("x") || args.containsKey("y") || args.containsKey("x2") || args.containsKey("y2")
                || !"DRIVE".equals(args.get("execution_mode"))
                || !args.getOrDefault("permit_id","").matches("inp_[0-9a-f]{32}")
                || !args.containsKey("expected_host_hash") || window == null || runtime == null || runtime.isBlank())
            return fail(args,false,UNKNOWN);
        WindowsTools.check(active);
        Evidence before = reader.read(window,runtime,active);
        if (before == null || before.pending()) return fail(args,false,UNKNOWN);
        if (denied(before.state())!=null) {
            audit(before.host(),null,null,denied(before.state()));
            return fail(args,false,denied(before.state()));
        }
        if (before.host() == null) return fail(args,false,"PRIVATE_SURFACE");
        String oldHost = BrowserLinkPolicy.publicHost(before.host());
        if (oldHost == null || !args.get("expected_host_hash").equals(BrowserDestination.hostDigest(oldHost)))
            return fail(args,false,CHANGED);
        String target = BrowserLinkPolicy.targetHost(before.target());
        boolean search=before.search() && "SEARCH_RESULT".equals(scope);
        var decision=BrowserLinkPolicy.classify(oldHost,before.target(),scope,before.label(),search);
        var review=PublicNavigation.review(oldHost,before.target(),before.label(),search);
        String issue=denied(review);
        if (issue==null && decision==BrowserLinkPolicy.Decision.ASK_OWNER) issue=CONFIRM;
        if (issue==null && (decision==BrowserLinkPolicy.Decision.REFUSE
                || decision==BrowserLinkPolicy.Decision.FOLLOW && !"PUBLIC_READING".equals(args.get("link_kind"))))
            issue="BROWSER_LINK_OUT_OF_SCOPE";
        if (issue!=null) {
            audit(oldHost,target,null,issue);
            return fail(args,false,issue);
        }
        boolean follow=decision==BrowserLinkPolicy.Decision.FOLLOW;
        boolean expectDocument = !follow && BrowserLinkPolicy.publicScope(scope)
                && "PUBLIC_READING".equals(args.get("link_kind")) && before.documentKey()!=null
                && !before.documentKey().equals(documentKey(before.target()));
        WindowsTools.check(active);
        var receipt = send.send(); // exactly once, including on timeout, redirect or an unverifiable effect
        String status = receipt.path("status").asText();
        if (!"SENT_UNVERIFIED".equals(status) && !"VERIFIED".equals(status)) return receipt;
        // The final host, not the syntax of the intermediate URL, determines the next binding.
        var budget = new DocumentReadback.Budget(clock);
        BooleanSupplier readPermit = active;
        String actual = null;
        boolean sawPending=false;
        do {
            WindowsTools.check(active);
            Evidence after;
            try {
                after = reader.read(window,null,readPermit);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (Exception unavailable) {
                WindowsTools.check(active);
                if (!PendingDocumentRead.temporary(unavailable)) throw unavailable;
                boolean late=unavailable instanceof ToolFailure t && t.code==ToolProtocol.Error.DEADLINE_EXCEEDED
                        || unavailable instanceof java.util.concurrent.TimeoutException;
                gap(late?ReadGap.LATE:ReadGap.READ_ERROR);
                break;
            }
            WindowsTools.check(active);
            // An explicit gap is distinct from a positive read of the old document.
            // Recheck every surface before deciding to wait. Never issue the click again.
            if (Evidence.loading().equals(after)) {
                sawPending=true;
                if (!budget.waitForDocument(active)) break;
                audit(oldHost,target,null,"DOCUMENT_PENDING");
                continue;
            }
            if(after!=null && !after.pending() && denied(after.state())!=null) {
                audit(oldHost,target,after.host(),denied(after.state()));
                return fail(args,true,denied(after.state()));
            }
            if (after==null) { gap(ReadGap.EMPTY); break; }
            if (after.pending() || after.host()==null && after.target()==null)
                return fail(args,true,after.pending()?UNKNOWN:"PRIVATE_SURFACE");
            if (after.host()==null || after.host().isBlank()) { gap(ReadGap.NO_HOST); break; }
            actual = BrowserLinkPolicy.publicHost(after.host());
            if (actual==null || !BrowserLinkPolicy.permittedPair(target,actual)
                    || !BrowserLinkPolicy.permittedPair(oldHost,actual)) {
                audit(oldHost,target,actual,"ALTERNATIVE");
                return fail(args,true,"BROWSER_ALTERNATIVE_REQUIRED");
            }
            boolean changed=!BrowserLinkPolicy.sameHost(oldHost,actual);
            if (!changed && expectDocument && after.documentKey()==null) {
                gap(ReadGap.NO_HOST);
                break;
            }
            if (!changed && (follow || expectDocument && before.documentKey().equals(after.documentKey()))) {
                // We have positively identified the outgoing document. Never turn it into
                // a delayed-read capability, even if the next sample is a loading gap.
                budget.limitToInitialRead();
                if (sawPending || !budget.available()) break;
                if (!follow) {
                    if (!budget.available()) break;
                    readPermit=() -> active.getAsBoolean() && budget.available();
                    audit(oldHost,target,actual,"OUTGOING_DOCUMENT");
                }
                Thread.sleep(60);
                WindowsTools.check(active);
                continue;
            }
            if(changed && !BrowserLinkPolicy.publicScope(scope)) {
                audit(oldHost,target,actual,"HOST_ONLY");
                return fail(args,true,CHANGED);
            }
            if (!budget.available()) {
                // A late result can veto the transition but never authorize it.
                gap(ReadGap.LATE);
                break;
            }
            WindowsTools.check(active);
            boolean redirected=!BrowserLinkPolicy.sameHost(target,actual);
            audit(oldHost,target,actual,redirected ? "REDIRECT_CHECKED" : changed ? "MATCH":"KEEP_HOST");
            if(!changed)return receipt;
            ObjectNode verified=receipt.deepCopy();
            var proof=verified.putObject("linkTransition").put("from",oldHost).put("to",target).put("actual",actual);
            if(redirected) proof.put("checked",after.state().name());
            return verified;
        } while (budget.available());
        WindowsTools.check(active);
        if (sawPending && budget.allowServerRead() && (follow || expectDocument)
                && before.documentKey()!=null && BrowserLinkPolicy.publicScope(scope)
                && "DRIVE".equals(args.get("execution_mode")) && "ROUTINE".equals(args.get("input_policy"))
                && "PUBLIC_READING".equals(args.get("link_kind")) && "LOCAL_UI".equals(args.get("effect_class"))
                && "click".equals(receipt.path("action").textValue()) && !receipt.has("interruption")
                && args.get("binding_id").equals(receipt.path("bindingId").textValue())
                && args.get("snapshot_id").equals(receipt.path("snapshotId").textValue())
                && args.get("ref").equals(receipt.path("ref").textValue())) {
            var waiting=WindowInputController.result("SENT_UNVERIFIED",args.get("binding_id"),args.get("snapshot_id"),
                    args.get("ref"),"click","LOCAL_UI","unknown","UNVERIFIED",PendingPublicLink.WAIT);
            waiting.putObject(PendingPublicLink.FIELD).put("from",oldHost).put("to",target);
            if (PendingPublicLink.valid(waiting)) {
                audit(oldHost,target,null,PendingPublicLink.WAIT);
                return waiting;
            }
        }
        // A cross-host click can leave the previous document visible until the first
        // response byte. This observation never grants another click or an extended wait.
        if (follow && !budget.allowServerRead()) gap(ReadGap.PREVIOUS_HOST);
        return fail(args,true,UNKNOWN);
    }

    private static void audit(String from, String to, String actual, String verdict) {
        System.out.println("NEXA browser link oldHost=" + from + " targetHost=" + (to == null ? "UNAVAILABLE" : to)
                + " actualHost=" + (actual == null ? "UNAVAILABLE" : actual) + " verdict=" + verdict);
    }

    private static ObjectNode fail(Map<String,String> args, boolean sent, String reason) {
        return WindowsTools.JSON.objectNode().put("status",sent ? "UNKNOWN" :
                        "PRIVATE_SURFACE".equals(reason) ? "PRIVATE" : "TARGET_MISMATCH")
                .put("bindingId",args.get("binding_id")).put("snapshotId",args.get("snapshot_id"))
                .put("ref",args.get("ref")).put("action",args.get("action")).put("effectClass",args.get("effect_class"))
                .put("effectOccurred",sent ? "unknown" : "false").put("verification","NONE").put("reason",reason);
    }
}
