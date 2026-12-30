package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.CuaDesktopBackend.WindowRecord;
import dev.jarvis.agent.tools.WindowsUiaInspector.Slider;
import dev.jarvis.shared.protocol.KeyboardChord;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Kept on the device for one task. Never put a chord, focused RuntimeId or the window title in diagnostics. */
final class RangeKeyEffect {
    private record State(long window,long pid,long start,String title,Slider track,String chord) {
        @Override public String toString() { return "[local adjustment state]"; }
    }

    private final Set<State> ineffective = new HashSet<>();

    private static String canonical(String chord) {
        var keys=KeyboardChord.parse(chord);
        Arrays.sort(keys,0,keys.length-1);
        return Arrays.toString(keys);
    }

    private static State state(WindowRecord rec,Slider track,String key) {
        return new State(rec.hwnd(),rec.pid(),rec.processStartEpochMs(),rec.title(),track,canonical(key));
    }

    /** Only a declared adjustment, a slider's own range-navigation key, or a previously
     * measured shortcut for this task. Merely seeing a slider must not turn every key into a seek. */
    synchronized Slider watch(WindowRecord rec,Slider declared,String control,String key) {
        if (declared!=null || rec.sliders().isEmpty()) return declared;
        int[] keys=KeyboardChord.parse(key);
        boolean navigation=keys.length==1 && keys[0]>=0x21 && keys[0]<=0x28;
        for (var row:rec.sliders()) {
            if (!row.track()) continue;
            if (navigation && row.runtimeId().equals(control)) return row;
            for (var prev:ineffective) {
                if (prev.window()==rec.hwnd() && prev.pid()==rec.pid() && prev.start()==rec.processStartEpochMs()
                        && prev.title().equals(rec.title()) && SliderAction.same(prev.track(),row)
                        && prev.chord().equals(canonical(key))) return row;
            }
        }
        return null;
    }

    synchronized boolean repeated(WindowRecord rec,Slider current,String key) {
        return ineffective.contains(state(rec,current,key));
    }

    synchronized void record(ObjectNode receipt,WindowRecord rec,String key,Slider before,Slider after) {
        var proof=receipt.putObject("rangeReadback");
        String effect="UNKNOWN";
        if (SliderAction.same(before,after) && !before.adPlaying() && !after.adPlaying()) {
            boolean changed=before.value()!=after.value();
            effect=changed ? "CHANGED" : "NO_EFFECT";
            proof.put("before",before.value()).put("after",after.value());
            if (!changed) {
                ineffective.add(state(rec,before,key));
                receipt.put("reason","NO_EFFECT");
            }
        }
        proof.put("state",effect);
        System.out.println("NEXA range action=hotkey readback="+effect);
    }

    synchronized void clear() { ineffective.clear(); }
}
