package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EditorReadbackTest {
    final String prior="uia_0000000000000001", current="uia_0000000000000002", binding="win_0000000000000002";
    final WindowReaction witness=new WindowReaction(prior,913,45,77,true);
    final WindowCandidate window=new WindowCandidate(913,45,77,"Reader","Article",true,false,false,false,false);
    final String runtime="id-private-99";
    final EditorReadback.Lookup backend=(bid,sid,ref) -> binding.equals(bid) && current.equals(sid) && "u4".equals(ref) ? runtime : null;

    Map<String,String> args(String action) {
        return new HashMap<>(Map.of("action",action,"text","click".equals(action)?"":"test words",
                "execution_mode","DRIVE","input_policy","ROUTINE","ref","u1","snapshot_id",prior));
    }

    ControlProbe state(String value,boolean focus,boolean exact,boolean inPage,boolean secret) {
        return new ControlProbe(null,null,true,secret,"",value,focus,false,"","combo",exact,inPage);
    }

    ObjectNode view() {
        var v=WindowsTools.JSON.objectNode().put("app","Reader").put("title","Article").put("status","OK")
                .put("bindingId",binding).put("snapshotId",current).put("focus","MATCHED").put("truncated",false)
                .put("webSafety","HTTPS").put("pageHost","example.org").put("pageHostHash",BrowserDestination.hostDigest("example.org"));
        v.putArray("refs").addObject().put("r","u4").put("k","combo").put("inDocument",true)
                .put("n","Find").put("f",true).putArray("p").add("value");
        v.putArray("candidates");
        v.putObject("reactionTo").put("relation","FOREGROUND").put("snapshotId",prior);
        assertTrue(ToolCatalog.validOutput("uia_snapshot",v));
        return v;
    }

    @Test void boundEditorYieldsOneLocalObservationWithoutCopyingItsValueOrId() {
        for (String action:List.of("click","type")) {
            var before=state("",false,false,true,false);
            var record=EditorReadback.begin(witness,runtime,9,args(action),before);
            assertNotNull(record);
            var original=view();
            var updated=record.observe(original,window,backend,()->true,(w,id,on)->{
                assertEquals(runtime,id);
                return state("test words",true,true,true,false);
            });
            assertEquals("click".equals(action)?"FOCUS_ENTERED":"EMPTY_TO_EXACT",updated.at("/reactionTo/editorChange").asText());
            assertEquals("u4",updated.at("/reactionTo/editorRef").asText());
            assertEquals(2,original.path("reactionTo").size());
            assertEquals(4,updated.path("reactionTo").size());
            assertFalse(updated.toString().contains("test words"));
            assertFalse(updated.toString().contains(runtime));
            assertTrue(ToolCatalog.validOutput("uia_snapshot",updated));
        }
    }

    @Test void noFieldProofFromAnAmbiguousStaleOrUnverifiedRead() {
        for (String mode:List.of("private","wrong","otherId","gone","address","focus","descendant","denied",
                "lostDuring","background","old","unreadable","multiple","noBounds","moved","changeId","http","differentPage","cancelled")) {
            var permit=new AtomicBoolean(!"denied".equals(mode));
            var read=new AtomicBoolean();
            EditorReadback.Lookup lookup=(bid,sid,ref) -> {
                if ("otherId".equals(mode) || "changeId".equals(mode) && read.get()) return "other";
                return backend.observedEditorId(bid,sid,ref);
            };
            var evidence=EditorReadback.begin(witness,runtime,9,args("type"),state("",false,false,true,false));
            var after=view();
            if ("background".equals(mode)) ((ObjectNode)after.path("reactionTo")).put("relation","BACKGROUND");
            if ("old".equals(mode)) after.put("snapshotId",prior);
            if ("multiple".equals(mode)) after.withArray("refs").add(after.at("/refs/0").deepCopy());
            if ("http".equals(mode)) after.put("webSafety","HTTP");
            if ("differentPage".equals(mode)) ((ObjectNode)after.at("/refs/0")).remove("inDocument");
            var target="gone".equals(mode)?null:"moved".equals(mode)
                    ?new WindowCandidate(913,45,78,"Reader","Article",true,false,false,false,false):window;
            var out=evidence.observe(after,target,lookup,permit::get,(w,id,on)->{
                read.set(true);
                if ("lostDuring".equals(mode)) permit.set(false);
                if ("cancelled".equals(mode)) throw new IllegalStateException("cancelled");
                if ("noBounds".equals(mode)) return null;
                String text="unreadable".equals(mode)?null:"wrong".equals(mode)?"test wordX":"test words";
                return state(text,!"focus".equals(mode),!"descendant".equals(mode),!"address".equals(mode),"private".equals(mode));
            });
            assertSame(after,out,mode);
        }
    }

    @Test void nonEmptyUnknownAndInterruptedFieldsCannotCreateAnExactWriteProof() {
        var type=args("type");
        for (var data:List.of(state("existing",true,true,true,false),state(null,true,true,true,false),state("",true,true,true,true)))
            assertNull(EditorReadback.begin(witness,runtime,9,type,data));
        assertNull(EditorReadback.begin(witness,runtime,9,type,null));
        for (String bad:List.of("retry_of","link_kind","link_policy","x","y","execution_mode","input_policy","snapshot_id","action")) {
            var input=args("type");
            input.put(bad,"wrong");
            assertNull(EditorReadback.begin(witness,runtime,9,input,state("",true,true,true,false)),bad);
        }
    }

    @Test void wireProofIsExactAndCannotSmuggleAValueOrAnAppendPermit() {
        for (String mode:List.of("partial","wrongRef","wrongKind","noFocus","private","many","raw","mix","unknown","background","removed")) {
            var out=view();
            var proof=(ObjectNode)out.path("reactionTo");
            proof.put("editorChange","FOCUS_ENTERED").put("editorRef","u4");
            var field=(ObjectNode)out.at("/refs/0");
            switch(mode) {
                case "partial" -> proof.remove("editorChange");
                case "wrongRef" -> proof.put("editorRef","u7");
                case "wrongKind" -> field.put("k","link");
                case "noFocus" -> field.remove("f");
                case "private" -> field.put("consequence","SENSITIVE_TRANSFER");
                case "many" -> out.withArray("refs").add(field.deepCopy().put("r","u5"));
                case "raw" -> proof.put("value","not allowed");
                case "mix" -> proof.put("appendRef","u4").put("appended",3);
                case "unknown" -> proof.put("editorChange","UNKNOWN");
                case "background" -> proof.put("relation","BACKGROUND");
                case "removed" -> field.remove("inDocument");
            }
            assertFalse(ToolCatalog.validOutput("uia_snapshot",out),mode);
        }
    }

    @Test void aRefusedReplacementOnlyCarriesTheExactUnselectedPageField() {
        for(String guard:List.of("FOCUS","FOCUS_DOCUMENT")) {
            var args=args("type_and_submit");
            args.put("editor_guard",guard);
            var proof=EditorReadback.begin(witness,runtime,9,args,null);
            assertNotNull(proof);
            var v=view();
            var live=state("private test phrase",true,true,true,false);
            var result=proof.observe(v,window,backend,()->true,(w,id,on)->live);
            assertEquals("SELECTION_REQUIRED",result.at("/reactionTo/editorChange").asText());
            assertEquals("u4",result.at("/reactionTo/editorRef").asText());
            assertTrue(ToolCatalog.validOutput("uia_snapshot",result));
            assertFalse(result.toString().contains("private test phrase"));
            assertFalse(result.toString().contains(runtime));
            assertSame(v,proof.observe(v,window,backend,()->false,(w,id,on)->live));
            assertSame(v,proof.observe(v,window,(bid,sid,r)->"different",()->true,(w,id,on)->live));
            for(var control:List.of(state(null,true,true,true,false),state("",true,true,true,false),
                    state("x",true,true,false,false),state("x",true,true,true,true),
                    state("x",false,false,true,false),state("x",true,false,true,false),
                    new ControlProbe(null,null,true,false,"","x",true,true,"x","combo",true,true))) {
                assertSame(v,proof.observe(v,window,backend,()->true,(w,id,on)->control));
            }
            for(String invalid:List.of("retry_of","link_kind","x","input_policy","execution_mode","editor_guard")) {
                var bad=new HashMap<>(args);
                bad.put(invalid,"other");
                assertNull(EditorReadback.begin(witness,runtime,9,bad,null),invalid);
            }
        }
    }
}
