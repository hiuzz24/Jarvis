package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.Slider;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.SliderTarget;

import java.awt.Point;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/** A track is a scalar coordinate, not a button. No neighbouring point can replace an occluded one. */
final class SliderAction {
    private SliderAction() {}

    /** Only a positive hit test on a required point can produce a covered-point refusal. */
    record Reading(Slider value, String refusal) {
        static Reading of(Slider value) {
            return new Reading(value, null);
        }
        static Reading unavailable() {
            return of(null);
        }
    }

    // Keep local diagnostics separate from the receipt. Never print a window label, position or raw probe error.
    enum Gap {
        ACCESS, IDENTITY, FOREGROUND, WINDOW_CHANGED, WINDOW_BOUNDS, FRAME_BOUNDS, POINT_WINDOW,
        READ_ERROR, EMPTY_SAMPLE, INVALID_JSON, INVALID_RANGE, REF_CHANGED, LABEL_CHANGED,
        AXIS_CHANGED, TRACK_BOUNDS, LIMITS_CHANGED;

        void report() { System.out.println("NEXA range check="+name()); }

        Reading missing() {
            report();
            return Reading.unavailable();
        }
    }

    interface Probe {
        Reading read(WindowCandidate target,String id,List<Point> landing,BooleanSupplier active) throws Exception;
    }

    static Reading inspect(WindowCandidate target,String id,List<Point> landing,BooleanSupplier active) throws Exception {
        return inspect(target,id,landing,active,"range");
    }

    static Reading measureKey(WindowCandidate target,String id,List<Point> landing,BooleanSupplier active) throws Exception {
        return inspect(target,id,landing,active,"measure_key");
    }

    private static Reading inspect(WindowCandidate target,String id,List<Point> landing,
                                   BooleanSupplier active,String pattern) throws Exception {
        if (target==null || id==null || id.isBlank() || landing.size()>5) return Reading.unavailable();
        String points=landing.stream().map(p -> p.x+","+p.y).collect(Collectors.joining("|"));
        var result=WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(target,"probe_slider",id,
                pattern,points,null,active,5);
        WindowsTools.check(active);
        return decode(result,!landing.isEmpty());
    }

    static Reading decode(WindowsUiaInspector.PowerShellUiaBackend.ScriptOutput result,boolean landing) {
        var body=result.stdout().strip();
        if ("PRIVATE".equals(body)) return new Reading(null,"PASSWORD_FIELD_VISIBLE");
        if (result.exitCode()!=0 || body.isEmpty()) {
            var cause=switch(body) {
                case "OCCLUDED", "HIDDEN", "MOVED", "NO_BOUNDS", "UNVERIFIED" -> body;
                default -> "UNAVAILABLE";
            };
            System.out.println("NEXA range check="+cause);
            return landing && result.exitCode()==3 && "OCCLUDED".equals(cause)
                    ? new Reading(null,ElementClick.COVERED) : Reading.unavailable();
        }
        try {
            var slider=Slider.from(AgentProtocol.mapper().readTree(body));
            return slider==null ? Gap.INVALID_RANGE.missing() : Reading.of(slider);
        } catch (java.io.IOException malformed) {
            return Gap.INVALID_JSON.missing();
        }
    }

    static Gap difference(Slider before,Slider now) {
        if (before==null || now==null) return Gap.EMPTY_SAMPLE;
        if (!before.track() || !now.track()) return Gap.INVALID_RANGE;
        if (!before.runtimeId().equals(now.runtimeId())) return Gap.REF_CHANGED;
        if (!before.name().equals(now.name())) return Gap.LABEL_CHANGED;
        if (!before.orientation().equals(now.orientation())) return Gap.AXIS_CHANGED;
        if (!before.box().equals(now.box())) return Gap.TRACK_BOUNDS;
        if (before.min()!=now.min() || before.max()!=now.max()) return Gap.LIMITS_CHANGED;
        return null;
    }

    static boolean same(Slider before,Slider now) {
        return difference(before,now)==null;
    }

    static int[] point(Slider slider,SliderTarget target) {
        if (slider==null || !slider.track() || target==null || slider.adPlaying()) return null;
        double value=target.value().doubleValue(), span=slider.max()-slider.min();
        if (!(span>0 && Double.isFinite(span) && value>=slider.min() && value<=slider.max())) return null;
        double fraction=(value-slider.min())/span;
        var b=slider.box();
        boolean horizontal="horizontal".equals(slider.orientation());
        // Physical half-open rectangle. The upper endpoint is the last in-bounds pixel.
        int dx=horizontal ? offset(b.width(),fraction) : b.width()/2;
        int dy=horizontal ? b.height()/2 : offset(b.height(),1-fraction);
        return new int[]{Math.addExact(b.left(),dx),Math.addExact(b.top(),dy)};
    }

    private static int offset(int size,double fraction) {
        return (int)Math.min(size-1L,Math.round(size*fraction));
    }

    static String check(Slider expected,SliderTarget target,Slider now) {
        if (now!=null && now.adPlaying()) return "AD_PLAYING";
        if (!same(expected,now)) return "SLIDER_HIDDEN_OR_CHANGED";
        if (target.reached(now.value())) return "SLIDER_ALREADY_IN_TOLERANCE";
        return null;
    }

    static void describe(ObjectNode receipt,Slider before,SliderTarget target,Slider after) {
        String state=!same(before,after) || after.adPlaying() ? "UNKNOWN"
                : target.reached(after.value()) ? "IN_TOLERANCE" : "OUTSIDE_TOLERANCE";
        var check=receipt.putObject("rangeReadback").put("state",state);
        if (!"UNKNOWN".equals(state)) check.put("before",before.value()).put("after",after.value());
        System.out.println("NEXA range action=click route=SDK_BACKGROUND readback="+state);
    }
}
