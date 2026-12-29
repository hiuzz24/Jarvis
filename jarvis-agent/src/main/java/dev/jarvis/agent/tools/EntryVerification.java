package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowInputController.Sleeper;

import java.text.Normalizer;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Only the final value of the same focused editor can release Enter. No text is retained in a diagnostic. */
final class EntryVerification {
    private EntryVerification() {}

    enum Comparison {
        EXACT, UNICODE_ONLY, TRAILING_NEWLINE, UNICODE_AND_NEWLINE,
        EMPTY, MISSING_SUFFIX, EXTRA_SUFFIX, DIFFERENT, FOCUS_LOST;

        boolean matches() {
            return this==EXACT || this==UNICODE_ONLY || this==TRAILING_NEWLINE || this==UNICODE_AND_NEWLINE;
        }
        boolean maySettle() { return this==EMPTY || this==MISSING_SUFFIX; }
    }

    static boolean routine(Map<String,String> args) {
        return "type_and_submit".equals(args.get("action")) && "ROUTINE".equals(args.get("input_policy"))
                && "LOCAL_UI".equals(args.get("effect_class"))
                && "DRIVE".equals(args.get("execution_mode")) && "NONE".equals(args.getOrDefault("consequence","NONE"))
                && !args.containsKey("x") && !args.containsKey("y") && !args.containsKey("retry_of")
                && !args.containsKey("chain_from") && !args.containsKey("link_policy");
    }

    static Comparison compare(String expected, String actual) {
        if (actual.equals(expected)) return Comparison.EXACT;
        int end=actual.length();
        while (end>0 && (actual.charAt(end-1)=='\r' || actual.charAt(end-1)=='\n')) end--;
        boolean newline=end!=actual.length();
        String value=actual.substring(0,end);
        if (expected.equals(value)) return Comparison.TRAILING_NEWLINE;
        String wanted=Normalizer.normalize(expected, Normalizer.Form.NFC);
        String seen=Normalizer.normalize(value, Normalizer.Form.NFC);
        if (wanted.equals(seen)) return newline ? Comparison.UNICODE_AND_NEWLINE : Comparison.UNICODE_ONLY;
        if (seen.isEmpty()) return Comparison.EMPTY;
        // A partial value can end between a base character and its combining mark.
        String prefix=Normalizer.normalize(seen,Normalizer.Form.NFD);
        String full=Normalizer.normalize(wanted,Normalizer.Form.NFD);
        if (wanted.startsWith(seen) || full.startsWith(prefix)) return Comparison.MISSING_SUFFIX;
        if (seen.startsWith(wanted) || prefix.startsWith(full)) return Comparison.EXTRA_SUFFIX;
        return Comparison.DIFFERENT;
    }

    record Check(String refusal, ControlProbe control) {}
    record Outcome(String refusal, ControlProbe control, Comparison difference) {
        ObjectNode describe(ObjectNode out) {
            if (difference!=null && !difference.matches()) out.put("entryDifference",difference.name());
            return out;
        }
    }

    // No SDK call, retry permit or model turn during this wait. Stop and takeover can interrupt each slice.
    static Outcome verify(String text, boolean routine, BooleanSupplier active, Supplier<Check> read, Sleeper pause) {
        for (int pass=0; ;pass++) {
            if (!active.getAsBoolean()) return cancelled();
            var check=read.get();
            if (!active.getAsBoolean()) return cancelled();
            var field=check.control();
            if (!routine || field!=null && (field.passwordSurface() || !field.enabled()))
                return new Outcome(check.refusal(),field,null);
            if ("FOCUS_LOST_BEFORE_SUBMIT".equals(check.refusal())
                    || "EDITABLE_FOCUS_NOT_VERIFIED".equals(check.refusal())
                    || "CONTROL_LOST_FOCUS_BEFORE_SUBMIT".equals(check.refusal())) {
                System.out.println("NEXA entry difference=FOCUS_LOST");
                return new Outcome(check.refusal(),field,Comparison.FOCUS_LOST);
            }
            if (!"ENTRY_VALUE_MISMATCH".equals(check.refusal()) || field==null || !field.focused() || field.textValue()==null)
                return new Outcome(check.refusal(),field,null);
            String value=field.textValue();
            var delta=compare(text,value);
            System.out.println("NEXA entry difference="+delta+" expectedLength="+text.length()+" observedLength="+value.length());
            if (delta.matches()) return new Outcome(null,field,delta);
            if (pass>0 || !delta.maySettle()) return new Outcome(check.refusal(),field,delta);
            try {
                for (int slice=0;slice<25;slice++) {
                    if (!active.getAsBoolean()) return cancelled();
                    pause.sleepMillis(20);
                }
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                return cancelled();
            }
        }
    }

    private static Outcome cancelled() { return new Outcome("ENTRY_CANCELLED",null,null); }
}
