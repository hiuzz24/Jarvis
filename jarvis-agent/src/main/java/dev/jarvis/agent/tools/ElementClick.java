package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolProtocol;

import java.awt.Point;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/** A hit test is evidence about this control now. It is never an input or a permit. */
record ElementClick(Point point, String reason, boolean alternate, String buttonScope) {
    ElementClick(Point point,String reason,boolean alternate) { this(point,reason,alternate,null); }
    static final String COVERED = dev.jarvis.shared.protocol.WindowTransition.OCCLUDED;
    static final String UNVERIFIED = "UIA_REF_POINT_UNVERIFIED";

    interface Probe {
        ElementClick read(WindowCandidate window, String runtimeId, ControlProbe expected,
                          List<Point> required, BooleanSupplier active) throws Exception;
    }

    static ElementClick refused(String reason) { return new ElementClick(null,reason,false); }

    /** With no required points, choose the centre or an exposed point. Otherwise verify only those points. */
    static ElementClick inspect(WindowCandidate window, String runtimeId, ControlProbe expected,
                                List<Point> required, BooleanSupplier active) throws Exception {
        if (window==null || runtimeId==null || runtimeId.isBlank() || required.size()>5) return refused(UNVERIFIED);
        String pixels=required.stream().map(p -> p.x+","+p.y).collect(Collectors.joining("|"));
        try {
            var out=WindowsUiaInspector.PowerShellUiaBackend.runUiaScript(window,"probe_click",runtimeId,
                    expected==null ? "pixel" : "inset",pixels,null,active,5);
            WindowsTools.check(active);
            if (out.exitCode()!=0) return refused(UNVERIFIED);
            if ("PRIVATE".equals(out.stdout().strip())) return refused("PASSWORD_FIELD_VISIBLE");
            return parse(AgentProtocol.mapper().readTree(out.stdout()),expected,required);
        } catch (ToolFailure timeout) {
            if (timeout.code!=ToolProtocol.Error.DEADLINE_EXCEEDED) throw timeout;
            WindowsTools.check(active);
            return refused(UNVERIFIED);
        } catch (IOException invalid) {
            return refused(UNVERIFIED);
        }
    }

    static ElementClick parse(JsonNode reply, ControlProbe expected, List<Point> required) {
        if (reply==null) return refused(UNVERIFIED);
        String status=reply.path("hit").asText("");
        if ("OCCLUDED".equals(status)) return refused(COVERED);
        if ("NO_BOUNDS".equals(status)) return refused("UIA_REF_NO_BOUNDS");
        if (required.isEmpty() ? !("CENTER".equals(status) || "EXPOSED".equals(status)) : !"CONFIRMED".equals(status))
            return refused(UNVERIFIED);
        var box=bounds(reply.path("box"));
        var client=bounds(reply.path("client"));
        if (box==null || client==null || !reply.path("x").isInt() || !reply.path("y").isInt()
                || expected!=null && (!box.equals(expected.physicalBox()) || !client.equals(expected.clientBox())
                || !expected.enabled() || expected.passwordSurface())) return refused(UNVERIFIED);
        Point selected=new Point(reply.get("x").intValue(),reply.get("y").intValue());
        if (!required.isEmpty() && !selected.equals(required.getFirst())) return refused(UNVERIFIED);
        if ("CENTER".equals(status) && (selected.x!=box.left()+box.width()/2 || selected.y!=box.top()+box.height()/2))
            return refused(UNVERIFIED);
        int radius=expected==null ? 0 : 2;
        for (Point p:required.isEmpty() ? List.of(selected) : required) {
            var region=new Bounds(p.x-radius,p.y-radius,2*radius+1,2*radius+1);
            if (!VisionMapping.contains(box,region) || !VisionMapping.contains(client,region)) return refused(UNVERIFIED);
        }
        String scope=reply.path("buttonScope").asText("");
        return new ElementClick(selected,null,"EXPOSED".equals(status),
                "DOCUMENT".equals(scope) || "BROWSER".equals(scope) ? scope : null);
    }

    private static Bounds bounds(JsonNode v) {
        if (!v.isArray() || v.size()!=4) return null;
        for (var n:v) if (!n.isInt()) return null;
        var b=new Bounds(v.get(0).intValue(),v.get(1).intValue(),v.get(2).intValue(),v.get(3).intValue());
        return b.width()>0 && b.height()>0 && (long)b.left()+b.width()<=Integer.MAX_VALUE
                && (long)b.top()+b.height()<=Integer.MAX_VALUE ? b : null;
    }

    /** Keep the original mapping. Check the physical point and both rounding directions after SDK scaling. */
    static List<Point> landing(Point selected, Bounds frame, int width, int height, int[] pixel) {
        var points=new LinkedHashSet<Point>();
        points.add(selected);
        if (frame!=null) {
            long dx=(long)pixel[0]*frame.width(), dy=(long)pixel[1]*frame.height();
            for (long x:new long[]{dx/width,Math.ceilDiv(dx,width)})
                for (long y:new long[]{dy/height,Math.ceilDiv(dy,height)})
                    points.add(new Point(Math.toIntExact(frame.left()+x),Math.toIntExact(frame.top()+y)));
        }
        return List.copyOf(points);
    }

    static void log(String route, String outcome) {
        System.out.println("NEXA click source=UIA_REF route="+route+" hit="+outcome);
    }
}
