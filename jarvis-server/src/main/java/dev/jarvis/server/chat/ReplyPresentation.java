package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.text.BreakIterator;
import java.util.*;

/** Validated brief/detail presentation; never truncates model content or grants execution permission. */
record ReplyPresentation(String brief,String content) {
    static ReplyPresentation decode(String raw,ObjectMapper json) {
        if(raw==null || !raw.stripLeading().startsWith("{"))return new ReplyPresentation(null,raw);
        try {
            var root=json.readTree(raw);
            if(!root.isObject() || !"reply-v1".equals(root.path("schemaVersion").asText()))return new ReplyPresentation(null,raw);
            var names=new HashSet<String>();root.fieldNames().forEachRemaining(names::add);
            if(!names.equals(Set.of("schemaVersion","brief","details")))throw invalid("REPLY_FIELD_SET_INVALID");
            if(!root.path("brief").isTextual())throw invalid("REPLY_BRIEF_TYPE_INVALID");
            if(!root.path("details").isTextual())throw invalid("REPLY_DETAILS_TYPE_INVALID");
            String brief=root.path("brief").textValue().strip(),details=root.path("details").textValue().strip();
            if(brief.isEmpty() || brief.codePointCount(0,brief.length())>240 || brief.contains("\n") || brief.contains("\r") || details.length()>8000)throw invalid("REPLY_BOUNDS_INVALID");
            var split=BreakIterator.getSentenceInstance(Locale.forLanguageTag("vi"));split.setText(brief);int sentences=0;
            while(split.next()!=BreakIterator.DONE)sentences++;
            if(sentences>2)throw invalid("REPLY_SENTENCE_LIMIT");
            return new ReplyPresentation(brief,details.isEmpty() || details.equals(brief)?brief:brief+"\n\n"+details);
        }catch(java.io.IOException malformed){throw invalid("REPLY_JSON_INVALID");}
    }
    private static AiProvider.Failure invalid(String diagnostic){return new AiProvider.Failure("PROVIDER_RESPONSE_INVALID",diagnostic);}
}
