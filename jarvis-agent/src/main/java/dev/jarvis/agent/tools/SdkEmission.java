package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * One operation, separate from authorization. Signals come from the existing injected-input
 * observer only during this SDK invocation. No key value, scan code or pointer position is kept.
 */
final class SdkEmission {
    static final class Signals {
        private final AtomicReference<Sample> current=new AtomicReference<>();
        void packet(boolean down) {
            Sample s=current.get();
            if (s!=null && !s.drag) {
                if (down) s.down++; else s.up++;
            }
        }
        void left(boolean down) {
            Sample s=current.get();
            if (s!=null && s.drag) {
                if (down) s.down++;
                else if (s.down>0) s.up++;
            }
        }
    }
    private static final class Sample {
        final boolean drag;
        volatile int down, up;
        Sample(boolean drag) { this.drag=drag; }
    }
    private final Signals signals;
    private final InputEmission emission=new InputEmission();
    private boolean started, observed;
    private int completed;

    SdkEmission(Signals signals) { this.signals=signals; }

    CuaSdkTransport.InvokeResult invoke(CuaSdkTransport transport, String tool, Map<String,Object> args,
                                        BooleanSupplier allowed) throws Exception {
        boolean drag="drag".equals(tool);
        if (!drag && !"type_text".equals(tool)) return transport.invokeInput(tool,args,45_000L,allowed);
        var sample=new Sample(drag);
        String batch=drag ? "" : (String)args.get("text");
        try {
            // Capture begins inside the same admission lock as operation registration and cancellation.
            var result=transport.invokeInput(tool,args,45_000L,() -> {
                if (!allowed.getAsBoolean() || !signals.current.compareAndSet(null,sample)) return false;
                started=true;
                return true;
            });
            if (signals.current.get()!=sample) return result;
            // A cancelled ABI callback can precede the final cleanup button-up. Do not signal
            // Stop or change the SDK drain criterion here. Wait only for its existing barrier.
            if (result.cancelled()) {
                long until=System.nanoTime()+1_000_000_000L;
                while (transport.stopState()==DesktopControlBackend.StopState.STOPPING
                        && !Thread.currentThread().isInterrupted() && System.nanoTime()<until)
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
            }
            boolean success=result.ok() && !result.resultJson().path("isError").asBoolean(false);
            observed |= sample.down!=0 || sample.up!=0;
            if (drag) {
                emission.sdkGesture(sample.down==1,sample.up==1);
            } else if (success) {
                completed+=InputEmission.characters(batch);
                emission.sdkText(completed,false);
            } else {
                // An unobserved, still running or non-packet write is not zero. Only count a
                // contiguous UTF-16 prefix, excluding a trailing half of a surrogate pair.
                int units=sample.down;
                boolean packets=units>0 && units<=batch.length() && batch.indexOf('\r')<0 && batch.indexOf('\n')<0;
                if (packets && Character.isHighSurrogate(batch.charAt(units-1))) {
                    emission.sdkText(completed+batch.codePointCount(0,units-1),true);
                } else {
                    int count=packets ? batch.codePointCount(0,units) : 0;
                    boolean drained=transport.stopState()==DesktopControlBackend.StopState.STOPPED;
                    emission.sdkText(completed+count,!packets || units!=sample.up || !drained || result.operationStillAlive());
                }
            }
            return result;
        } catch (Exception failure) {
            // An exception after admission cannot establish that no input went out.
            if (signals.current.get()!=sample) throw failure;
            observed=true;
            if (drag) emission.sdkGesture(sample.down==1,sample.up==1);
            else emission.sdkText(completed,true);
            throw failure;
        } finally {
            signals.current.compareAndSet(sample,null);
        }
    }

    void buttonScope(String scope) { emission.buttonScope(scope); }
    boolean started() { return started; }
    boolean fullyTyped(String text) { return completed>0 && completed==InputEmission.characters(text); }

    JsonNode finish(JsonNode result,String text,boolean active) {
        if (!started || result==null) return emission.decorateClick(result);
        String status=result.path("status").asText();
        // The SDK drained and all characters were accepted. A local value mismatch is
        // not a cancelled SDK write. An actual cancellation still takes the interruption path.
        if (active && fullyTyped(text) && dev.jarvis.shared.protocol.WindowTransition.withheldEntry(result))
            return result;
        if (active && ("SENT_UNVERIFIED".equals(status) || (!observed && completed==0
                && "CUA_ACTION_FAILED".equals(result.path("reason").asText())))) return result;
        var out=emission.interrupted(result,text);
        if (!active && (!out.hasNonNull("reason") || "SENT_UNVERIFIED".equals(status)))
            out.put("reason","OPERATION_CANCELLED");
        return out;
    }
}
