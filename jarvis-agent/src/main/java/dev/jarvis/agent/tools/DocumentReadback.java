package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.PublicNavigation;

import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** No input capability. A transient gap between documents can justify one fresh observation.
 * Neither a missing URL nor a successful probe authorizes the new page or its controls. */
record DocumentReadback(WindowReaction source, long epoch) {
    @Override public String toString() { return "[local document readiness]"; }

    static final class Budget {
        private static final long READ_NS = 2_500_000_000L;
        private final LongSupplier clock;
        private final long started;
        private boolean loading;
        private boolean outgoing;

        // Seeing the previous document after dispatch is not a loading signal. Once seen,
        // even a later gap must not buy more time for this click.
        void limitToInitialRead() { outgoing=true; }
        boolean allowServerRead() { return !outgoing; }

        Budget(LongSupplier clock) {
            this.clock=clock;
            started=clock.getAsLong();
        }

        boolean available() {
            long age=clock.getAsLong()-started;
            return age>=0 && age<(loading && !outgoing ? 2*READ_NS : READ_NS);
        }

        /** Only an explicit DOCUMENT_PENDING from the bound root, while still inside
         * the initial read, permits one more read interval. Never renew a permit or
         * restart the timer. The active task deadline, Stop and takeover always win. */
        boolean waitForDocument(BooleanSupplier active) throws InterruptedException {
            WindowsTools.check(active);
            if (!available()) return false;
            loading=true;
            Thread.sleep(60); // same polling cadence as the original bound document probe
            WindowsTools.check(active);
            return available();
        }
    }

    static DocumentReadback submitted(Map<String,String> args, JsonNode receipt,
                                       WindowReaction source, long epoch) {
        if (source==null || receipt==null || !"type_and_submit".equals(args.get("action"))
                || !"type_and_submit".equals(receipt.path("action").textValue())
                || !source.snapshot().equals(args.get("snapshot_id"))
                || !receipt.path("bindingId").asText("-").equals(args.get("binding_id"))
                || !("SENT_UNVERIFIED".equals(receipt.path("status").textValue())
                    || "VERIFIED".equals(receipt.path("status").textValue()))
                || !"DRIVE".equals(args.get("execution_mode")) || !"ROUTINE".equals(args.get("input_policy"))
                || !"SENT".equals(receipt.path("submitStatus").textValue())
                || !"COMPLETE".equals(receipt.path("typedStatus").textValue())
                || !source.snapshot().equals(receipt.path("snapshotId").textValue())) return null;
        String text=args.getOrDefault("text","").strip();
        if (text.isEmpty()) return null;
        String address=text.contains("://") ? text : "https://"+text;
        return BrowserDestination.open(address) && PublicNavigation.host(address)!=null
                ? new DocumentReadback(source,epoch) : null;
    }

    boolean same(WindowCandidate window, long foreground, long observedEpoch) {
        return window!=null && epoch==observedEpoch && foreground==source.handle()
                && window.hwnd()==source.handle() && window.pid()==source.pid()
                && window.processStartEpochMs()==source.start() && window.visible()
                && !window.iconic() && !window.elevated()
                && !PrivateSurfacePolicy.isPrivate(window.exePath(),window.title());
    }

    static boolean missing(JsonNode first) {
        return first!=null && "OK".equals(first.path("status").textValue())
                && !first.hasNonNull("webSafety") && !first.hasNonNull("pageHost")
                && !first.hasNonNull("pageHostHash") && first.hasNonNull("snapshotId") && first.hasNonNull("bindingId");
    }

    @FunctionalInterface interface Snapshot { JsonNode read() throws Exception; }

    JsonNode reobserve(WindowCandidate target, JsonNode view, BooleanSupplier active, BooleanSupplier bound,
                       BrowserLinkGuard.Reader probe, Snapshot snapshot,
                       java.util.function.Predicate<JsonNode> matches) throws Exception {
        WindowsTools.check(active);
        if (!missing(view) || !bound.getAsBoolean() || source.snapshot().equals(view.path("snapshotId").textValue()))
            return view;
        if (!ready(target,active,(window,rid,on) -> bound.getAsBoolean()
                ? probe.read(window,rid,on) : null,System::nanoTime)) return view;
        WindowsTools.check(active);
        if (!bound.getAsBoolean()) return view;
        var fresh=snapshot.read();
        WindowsTools.check(active);
        if (fresh==null || !"OK".equals(fresh.path("status").textValue())) return fresh==null ? view : fresh;
        if (!bound.getAsBoolean() || !fresh.hasNonNull("snapshotId") || !fresh.hasNonNull("bindingId")
                || view.path("snapshotId").equals(fresh.path("snapshotId"))
                || view.path("bindingId").equals(fresh.path("bindingId"))
                || source.snapshot().equals(fresh.path("snapshotId").textValue())
                || !matches.test(fresh)) throw new ToolFailure(dev.jarvis.shared.protocol.ToolProtocol.Error.ACCESS_DENIED);
        return fresh;
    }

    /** Do not synthesize a pageHostHash from a URL, title, foreground race, or even a
     * valid intermediate observation. Only the next full read can attest the host. */
    static boolean ready(WindowCandidate window, BooleanSupplier active,
                         BrowserLinkGuard.Reader reader, LongSupplier clock) throws InterruptedException {
        var budget=new Budget(clock);
        int gaps=0;
        do {
            WindowsTools.check(active);
            BrowserLinkGuard.Evidence doc;
            try {
                doc=reader.read(window,null,active);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            } catch (Exception e) {
                WindowsTools.check(active);
                doc=null;
            }
            WindowsTools.check(active);
            if (doc==null || !doc.pending()) {
                boolean readable=doc!=null && doc.host()!=null && doc.state()!=null && doc.state().readable()
                        && budget.available();
                System.out.println("NEXA document submit gaps="+gaps+" reobserve="+readable
                        +" verdict="+(doc==null ? "NO_EVIDENCE" : doc.state()));
                return readable;
            }
            gaps++;
        } while (budget.waitForDocument(active));
        System.out.println("NEXA document submit gaps="+gaps+" reobserve=false verdict=PENDING_EXHAUSTED");
        return false;
    }
}
