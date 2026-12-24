package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Component;
import java.util.*;
/** Strict grammar adapter only. Null optional fields never grant or infer execution permissions. */
class GroqPlanSchema {
    private final GeminiPlanSchema source;
    GroqPlanSchema(GeminiPlanSchema source) { this.source=source; }
    ObjectNode create(String catalog) { var schema=source.create(catalog); strict(schema); return schema; }
    private void strict(ObjectNode node) {
        node.remove("description");
        if(node.path("properties") instanceof ObjectNode properties) {
            var original=new HashSet<String>();node.path("required").forEach(n->original.add(n.asText()));
            var required=node.putArray("required");
            properties.fields().forEachRemaining(e->{
                var child=(ObjectNode)e.getValue();strict(child);required.add(e.getKey());
                if(!original.contains(e.getKey())) {
                    String type=child.path("type").asText();child.putArray("type").add(type).add("null");
                    if(child.path("enum") instanceof ArrayNode values)values.addNull();
                }
            });
        }
        if(node.path("items") instanceof ObjectNode items) strict(items);
    }
    JsonNode omitOptionalNulls(JsonNode value, JsonNode schema) {
        if(value instanceof ObjectNode object) {
            var names=new ArrayList<String>();object.fieldNames().forEachRemaining(names::add);
            for(String name:names) {
                var fieldSchema=schema.path("properties").path(name);
                boolean nullable=false;for(var type:fieldSchema.path("type"))if(type.asText().equals("null"))nullable=true;
                if(object.get(name).isNull() && nullable)object.remove(name);
                else omitOptionalNulls(object.get(name),fieldSchema);
            }
        } else if(value instanceof ArrayNode array)for(var item:array)omitOptionalNulls(item,schema.path("items"));
        return value;
    }
}
