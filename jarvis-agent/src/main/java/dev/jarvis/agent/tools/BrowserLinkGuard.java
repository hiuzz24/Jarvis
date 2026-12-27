package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.BrowserLinkPolicy;

import java.time.Instant;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** One stack frame per one-use click permit. No address is kept for reuse, and no URL comes from model arguments. */
final class BrowserLinkGuard {
    private BrowserLinkGuard() {}
    static final String CONFIRM = "BROWSER_LINK_CONFIRMATION_REQUIRED";
    static final String UNKNOWN = "BROWSER_DOMAIN_UNVERIFIED";
    static final String CHANGED = "BROWSER_DOMAIN_CHANGED";

    record Evidence(String host, boolean secure, String target, boolean pending) {
        Evidence(String host, boolean secure, String target) { this(host,secure,target,false); }
        static Evidence loading() { return new Evidence(null,false,null,true); }
        @Override public String toString() { return "[local browser evidence]"; }
    }
    @FunctionalInterface interface Reader {
        Evidence read(WindowCandidate window, String runtime, BooleanSupplier active) throws Exception;
    }
    @FunctionalInterface interface Click { JsonNode send() throws Exception; }

    static Evidence probe(WindowCandidate window, String runtime, BooleanSupplier active) throws Exception {
        WindowsTools.check(active);
        if (!sameProcess(window)) return null;
        var output = WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(window,
                runtime == null ? "probe_document" : "probe_link", runtime, null, null, null, active, 4);
        WindowsTools.check(active);
        if (output.exitCode() != 0 || !sameProcess(window) || output.stdout().isBlank()) {
            System.out.println("NEXA browser probe phase=" + (runtime == null ? "document" : "link")
                    + " exitCode=" + output.exitCode() + " empty=" + output.stdout().isBlank());
            return null;
        }
        if (runtime == null && "DOCUMENT_PENDING".equals(output.stdout())) return Evidence.loading();
        if ("PRIVATE".equals(output.stdout())) return new Evidence(null, false, null);
        var json = dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(output.stdout());
        if (json == null || !json.path("host").isTextual() || !json.path("target").isTextual()) return null;
        return new Evidence(BrowserLinkPolicy.publicHost(json.path("host").textValue()),
                json.path("https").asBoolean(false),json.path("target").textValue());
    }

    private static boolean sameProcess(WindowCandidate window) {
        return window != null && window.hwnd() != 0 && window.pid() > 0 && window.processStartEpochMs() > 0
                && window.visible() && !window.iconic() && !window.elevated()
                && ProcessHandle.of(window.pid()).flatMap(p -> p.info().startInstant())
                    .map(Instant::toEpochMilli).orElse(-1L) == window.processStartEpochMs();
    }

    static JsonNode click(Map<String, String> args, WindowCandidate window, String runtime,
                          BooleanSupplier active, Reader reader, Click send) throws Exception {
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
        if (before.host() == null) return fail(args,false,"PRIVATE_SURFACE");
        String oldHost = BrowserLinkPolicy.publicHost(before.host());
        if (oldHost == null || !args.get("expected_host_hash").equals(BrowserDestination.hostDigest(oldHost)))
            return fail(args,false,CHANGED);
        String target = BrowserLinkPolicy.targetHost(before.target());
        var decision = BrowserLinkPolicy.classify(oldHost,before.target(),scope);
        if (decision == BrowserLinkPolicy.Decision.ASK_OWNER || "SENSITIVE".equals(scope)) {
            audit(oldHost,target,null,"ASK_OWNER");
            return fail(args,false,CONFIRM);
        }
        boolean follow = decision == BrowserLinkPolicy.Decision.FOLLOW;
        if (decision == BrowserLinkPolicy.Decision.REFUSE ||
                follow && (!before.secure() || !"PUBLIC_READING".equals(args.get("link_kind")))) {
            audit(oldHost,target,null,"REFUSED");
            return fail(args,false,"BROWSER_LINK_OUT_OF_SCOPE");
        }
        WindowsTools.check(active);
        var receipt = send.send(); // exactly once, including on timeout, redirect or an unverifiable effect
        String status = receipt.path("status").asText();
        if (!"SENT_UNVERIFIED".equals(status) && !"VERIFIED".equals(status)) return receipt;
        String expected = follow ? target : oldHost;
        long until = System.nanoTime() + 2_500_000_000L;
        String actual = null;
        do {
            WindowsTools.check(active);
            Evidence after;
            try {
                after = reader.read(window,null,active);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (Exception unavailable) {
                WindowsTools.check(active);
                after = null;
            }
            WindowsTools.check(active);
            // Only an explicitly loading document in the same bound window may be read again.
            // Never re-issue input, or wait through a redirect, a private surface or a probe error.
            if (follow && after != null && after.pending() && System.nanoTime() < until) {
                audit(oldHost,target,null,"DOCUMENT_PENDING");
                Thread.sleep(60);
                continue;
            }
            if (after == null || after.host() == null || after.pending() || System.nanoTime() >= until) {
                audit(oldHost,target,null,"UNREADABLE");
                return fail(args,true,UNKNOWN);
            }
            actual = BrowserLinkPolicy.publicHost(after.host());
            if (actual == null || follow && !after.secure()) {
                audit(oldHost,target,actual,"UNVERIFIED");
                return fail(args,true,UNKNOWN);
            }
            if (BrowserLinkPolicy.sameHost(expected,actual)) {
                WindowsTools.check(active);
                audit(oldHost,target,actual,follow ? "MATCH" : "KEEP_HOST");
                if (!follow) return receipt;
                ObjectNode verified = receipt.deepCopy();
                verified.putObject("linkTransition").put("from",oldHost).put("to",target).put("actual",actual);
                return verified;
            }
            // The browser may still show the page we just clicked. Never wait through an unrelated intermediate host.
            if (!follow || !BrowserLinkPolicy.sameHost(oldHost,actual)) break;
            Thread.sleep(60);
        } while (System.nanoTime() < until);
        if (actual == null || BrowserLinkPolicy.sameHost(oldHost,actual) && follow) {
            audit(oldHost,target,actual,"UNVERIFIED");
            return fail(args,true,UNKNOWN);
        }
        audit(oldHost,target,actual,"CHANGED");
        return fail(args,true,CHANGED);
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
