
package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Component;
import java.util.*;

/** Small decoding grammar. Exact per-tool constraints remain in the catalog and Java validator. */
@Component
class GeminiPlanSchema {
    private final ObjectMapper json;
    GeminiPlanSchema(ObjectMapper json){this.json=json;}
    ObjectNode create(String catalog){
        try {
            var root=object();var p=(ObjectNode)root.path("properties");
            p.set("version",scalar("integer"));
            var goal=object();var gp=(ObjectNode)goal.path("properties");
            for(var k:List.of("action","browser","searchTarget","searchContext","output"))gp.set(k,scalar("string"));
            for(var k:List.of("allowOpenVideo","allowPlayback","ambiguous"))gp.set(k,scalar("boolean"));
            goal.set("required",json.valueToTree(List.of("action","browser","searchTarget","searchContext","output",
                    "allowOpenVideo","allowPlayback","ambiguous")));
            p.set("goal",goal);
            p.set("requestType",enumeration(List.of("ACTION","CHAT","CLARIFICATION","NO_ACTION")));
            p.set("message",scalar("string"));p.set("continueAfterTools",scalar("boolean"));
            var step=object();var sp=(ObjectNode)step.path("properties");
            var ids=new ArrayList<String>();var args=object();var ap=(ObjectNode)args.path("properties");
            for(var tool:json.readTree(catalog)){
                ids.add(tool.path("tool").asText());
                tool.path("args").path("properties").fields().forEachRemaining(field->{
                    if(Set.of("applicationId","fingerprint","tabId","mode").contains(field.getKey()))return;
                    String type=field.getValue().path("type").asText("string");
                    if(!Set.of("string","integer","number","boolean").contains(type))return;
                    // Removing semantic bounds here reduces grammar complexity; Java enforces the original schema.
                    if(!ap.has(field.getKey()))ap.set(field.getKey(),scalar(type));
                });
            }
            sp.set("tool",enumeration(ids));sp.set("arguments",args);
            sp.set("applicationQuery",scalar("string"));sp.set("playbackRequested",scalar("boolean"));
            var ref=object();var rp=(ObjectNode)ref.path("properties");
            rp.set("source",enumeration(List.of("previous","recent")));rp.set("kind",enumeration(List.of("videos","channel")));
            rp.set("selection",enumeration(List.of("INDEX","RANDOM","RANDOM_OTHER","ANY","SINGLE","TITLE","CHANNEL")));
            rp.set("index",scalar("integer"));rp.set("title",scalar("string"));rp.set("excludePrevious",scalar("boolean"));
            ref.set("required",json.createArrayNode().add("source"));sp.set("resultReference",ref);
            step.set("required",json.createArrayNode().add("tool").add("arguments"));
            p.set("steps",json.createObjectNode().put("type","array").set("items",step));
            root.set("required",json.createArrayNode().add("version").add("requestType").add("message").add("steps"));
            return root;
        }catch(java.io.IOException e){throw new AiProvider.Failure("INVALID_SCHEMA");}
    }
    private ObjectNode object(){var o=json.createObjectNode().put("type","object").put("additionalProperties",false);o.putObject("properties");return o;}
    private ObjectNode scalar(String type){return json.createObjectNode().put("type",type);}
    private ObjectNode enumeration(List<String> values){var o=scalar("string");o.set("enum",json.valueToTree(values));return o;}
}
