package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.awt.Point;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class ElementClickTest {
    /** Existing simulated windows, with a single unobstructed control. */
    interface ClearSurface extends WindowInputController.SurfaceProbe {
        @Override default ElementClick clickPoint(WindowCandidate target,String id,ControlProbe control,
                                                   BooleanSupplier active) {
            return new ElementClick(WindowInputController.safeTargetPoint(control.physicalBox(),control.clientBox()),null,false);
        }
    }

    @Test void validatesTheInspectorAndPreservesNegativeMonitorCoordinates() throws Exception {
        var reply=AgentProtocol.mapper().readTree("""
            {"hit":"CENTER","x":-120,"y":15,"box":[-180,0,120,30],"client":[-300,-20,300,200]}
            """);
        assertEquals(new Point(-120,15),ElementClick.parse(reply,null,List.of()).point());
        var edited=(com.fasterxml.jackson.databind.node.ObjectNode)reply;
        assertNull(ElementClick.parse(edited.put("x",-119),null,List.of()).point());
        edited.put("hit","EXPOSED").put("y",27);
        var selected=ElementClick.parse(edited,null,List.of());
        assertTrue(selected.alternate());
        assertEquals(new Point(-119,27),selected.point());
        assertNull(ElementClick.parse(edited,null,List.of(selected.point())).point());
        edited.put("hit","CONFIRMED");
        for (var scope:List.of("BROWSER","DOCUMENT","unsafe label")) {
            var proof=ElementClick.parse(edited.put("buttonScope",scope),null,List.of(selected.point()));
            assertEquals(scope.equals("unsafe label") ? null : scope,proof.buttonScope());
            assertEquals(selected.point(),proof.point());
        }
        assertEquals(selected.point(),ElementClick.parse(edited,null,List.of(selected.point())).point());
        assertNull(ElementClick.parse(edited,null,List.of(new Point(-118,27))).point());
        assertNull(ElementClick.parse(edited,null,List.of(selected.point(),new Point(0,27))).point());
        for (String bad:List.of("UNVERIFIED","MOVED","NO_BOUNDS","CONFIRMED","UNKNOWN",""))
            assertNull(ElementClick.parse(edited.put("hit",bad),null,List.of()).point());
        assertEquals(ElementClick.COVERED,ElementClick.parse(edited.put("hit","OCCLUDED"),null,List.of()).reason());
        assertNull(ElementClick.parse(edited.put("hit","EXPOSED").put("y",30),null,List.of()).point());
        assertNull(ElementClick.parse(edited.put("y","19"),null,List.of()).point());
        assertNull(ElementClick.parse(edited.put("y",19).put("x",Long.MAX_VALUE),null,List.of()).point());
    }

    @Test void editorRetainsItsLiveRectangleAndInteriorMargin() throws Exception {
        var editor=new ControlProbe(new Bounds(0,10,40,40),new Bounds(0,0,200,200),true,false,"","");
        var reply=(com.fasterxml.jackson.databind.node.ObjectNode)AgentProtocol.mapper().readTree("""
            {"hit":"EXPOSED","x":4,"y":47,"box":[0,10,40,40],"client":[0,0,200,200]}
            """);
        assertEquals(new Point(4,47),ElementClick.parse(reply,editor,List.of()).point());
        assertNull(ElementClick.parse(reply.put("y",48),editor,List.of()).point());
        reply.put("y",47).withArray("box").set(0,reply.numberNode(1));
        assertNull(ElementClick.parse(reply,editor,List.of()).point());
    }

    @Test void checksInverseSdkRoundingOnScaledDisplays() {
        var p=new Point(-179,51);
        assertEquals(List.of(p),ElementClick.landing(p,null,0,0,null));
        assertEquals(List.of(p),ElementClick.landing(p,new Bounds(-200,10,200,100),200,100,new int[]{21,41}));
        var projected=ElementClick.landing(p,new Bounds(-200,10,200,100),150,75,new int[]{15,30});
        assertEquals(List.of(p,new Point(-180,50)),projected);
        var rounded=ElementClick.landing(p,new Bounds(-200,10,200,100),160,80,new int[]{17,33});
        assertTrue(rounded.containsAll(List.of(p,new Point(-178,51),new Point(-179,52),new Point(-178,52))));
    }

    @Test @EnabledOnOs(OS.WINDOWS)
    void actualInspectorChoosesAndRechecksWithoutAnyDesktopAccess() throws Exception {
        String declarations=WindowsUiaInspector.PowerShellUiaBackend.scriptParts("/uia-inspect.ps1")[0];
        // Compile the production declarations, never run NexaUia3.Run or create a desktop object.
        String script=declarations+"\n\n"+"""
            function Test-Hit([int[]]$box,[int[]]$root,[scriptblock]$match,[string]$required='', [int]$inset=0) {
                $x=0
                $y=0
                $hit=[Func[int,int,Nullable[bool]]]$match
                $hint=[Func[double[]]]{return [double[]]@(1,1)}
                $code=[NexaClickPoint]::Pick($box,$root,$inset,$required,$hit,$hint,[ref]$x,[ref]$y)
                "$code $x $y"
            }

            $box=[int[]]@(0,0,100,80)
            $root=[int[]]@(0,0,200,200)
            Test-Hit $box $root {param($x,$y) $true}
            Test-Hit $box $root {param($x,$y) $y -gt 47}
            Test-Hit $box $root {param($x,$y) $y -eq 79}
            Test-Hit $box $root {param($x,$y) $x -eq 99 -and $y -gt 35}
            Test-Hit $box $root {param($x,$y) $false}
            Test-Hit $box $root {param($x,$y) $null}
            Test-Hit $box $root {param($x,$y) $y -gt 47} '50,40'
            Test-Hit $box $root {param($x,$y) $y -gt 47} '50,60|49,59'
            Test-Hit $box $root {param($x,$y) $y -gt 59} '50,60|49,59'
            Test-Hit $box $root {param($x,$y) $true} '101,45'
            Test-Hit $box $root {param($x,$y) $true} '1,1' 2
            Test-Hit @(-200,-100,100,108) @(-200,0,400,300) {param($x,$y) $true}
            Test-Hit @(0,0,0,10) $root {param($x,$y) $true}
            # Same synthetic rectangle as the pre-change backend reproduction. A bar covers rows 0..21.
            Test-Hit @(100,0,30,32) @(0,0,1920,40) {param($x,$y) $y -ge 22}
            Test-Hit @(100,0,30,32) @(0,0,1920,40) {param($x,$y) $y -ge 22} '115,24'
            Test-Hit @(100,0,30,32) @(0,0,1920,40) {param($x,$y) $y -ge 25} '115,24'
            foreach($kind in @(50020,50006,50000,50005,50004,50002,50007,50011)) {
                [NexaClickPoint]::Decoration($kind,[Func[int,bool]]{param($id) $false})
            }

            foreach($pattern in @(30009,30019,30022,30028,30031,30033,30034,30036,30041,30043,30137)) {
                if([NexaClickPoint]::Decoration(50020,[Func[int,bool]]{param($id) $pattern -eq $id})) { 'UNSAFE' }
            }

            [NexaClickPoint]::Axis(0,@(0,0,800,8))
            [NexaClickPoint]::Axis(2,@(0,0,12,60))
            [String]::IsNullOrEmpty([NexaClickPoint]::Axis(0,@(0,0,8,8)))
            [NexaClickPoint]::AdCue('Ad 1 of 2')
            [NexaClickPoint]::AdCue('Skip ad')
            [NexaClickPoint]::AdCue('Add a clip')
            'END'
            """;
        var shell=Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe");
        var builder=new ProcessBuilder(shell.toString(),"-NoProfile","-NonInteractive","-Command","-");
        builder.environment().put("PSModulePath",shell.getParent().resolve("Modules").toString());
        var out=WindowsUiaInspector.PowerShellUiaBackend.awaitOutput(builder.redirectErrorStream(true).start(),
                script.getBytes(StandardCharsets.UTF_8),()->true,20);
        assertEquals(0,out.exitCode(),out.stdout());
        assertEquals(List.of("CENTER 50 40","EXPOSED 50 60","EXPOSED 50 79","EXPOSED 99 40",
                "OCCLUDED 0 0","UNVERIFIED 0 0","OCCLUDED 0 0","CONFIRMED 50 60","OCCLUDED 0 0",
                "MOVED 0 0","MOVED 0 0","EXPOSED -150 4","NO_BOUNDS 0 0",
                "EXPOSED 115 24","CONFIRMED 115 24","OCCLUDED 0 0",
                "True","True","False","False","False","False","False","False",
                "horizontal","vertical","True","True","True","False","END"),out.stdout().lines().toList());
    }
}
