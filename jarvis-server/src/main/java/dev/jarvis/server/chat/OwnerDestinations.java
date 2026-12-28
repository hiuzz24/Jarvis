package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.ToolCatalog;

import java.text.Normalizer;
import java.util.*;

/**
 * The persisted sources are USER message ids on the superseded/resumed chain.
 * Rebuild the field under the Owner lock instead of storing another copy of a URL.
 * Never use model messages, tool output, window titles or TaskCarryover's projection.
 */
final class OwnerDestinations {
    static final OwnerDestinations NONE = new OwnerDestinations(List.of());
    private final List<Mentions> sources;

    private OwnerDestinations(List<Mentions> sources) { this.sources=List.copyOf(sources); }
    @Override public String toString() { return "OwnerDestinations[redacted]"; }

    private record Mentions(UUID request,String command,Set<String> addresses,Set<String> siteWords) {
        @Override public String toString() { return "Mentions[redacted]"; }

        static Mentions from(UUID id,String raw) {
            if(raw==null || raw.isBlank() || ChatText.containsCredential(raw) || ToolCatalog.containsTypeCredential(raw))
                return null;
            String command=effectiveWords(raw);
            var addresses=new HashSet<String>();
            var names=new HashSet<String>();
            // Tokens are candidates only. Exact punctuation, case, label and suffix checks
            // still run over the original words, including every URL character.
            for(String part:command.split("[\\s\\p{Z}]+")) {
                String token=part.replaceFirst("^[“\"'‘(\\[]+","").replaceFirst("[”\"'’)\\].,!?;]+$","");
                if(OwnerWebLaunch.addressToken(token)!=null)addresses.add(token);
                else if(token.matches("[A-Za-z0-9-]{1,63}"))names.add(token);
            }
            return new Mentions(id,command,Set.copyOf(addresses),Set.copyOf(names));
        }
    }

    static OwnerDestinations resolve(LoopStore.Run run, ChatStore.Row current, LoopStore loops,
                                     ChatStore chats, CloudConsents consents) {
        var result=new ArrayList<Mentions>();
        var seen=new HashSet<UUID>();
        for(var row=current; row!=null && run!=null;) {
            if(!seen.add(row.id()) || !row.id().equals(run.id()) || !current.owner().equals(run.owner())
                    || !Objects.equals(current.device(),run.device()) || !TaskCarryover.sameScope(row,current)
                    || row.nexaTarget()!=null || !consents.valid(row.id())) break;
            var source=Mentions.from(row.id(),row.input());
            if(source==null)break;
            result.add(source);
            UUID parent=run.supersededId()!=null ? run.supersededId() : run.resumedFromId();
            if(parent==null || seen.contains(parent))break;
            var prior=chats.find(parent).orElse(null);
            if(!TaskCarryover.sameScope(prior,current))break;
            boolean resume=parent.equals(run.resumedFromId()) && loops.isContinuation(row.id(),parent);
            if(!resume && !continuation(row.input(),prior.input(),source.addresses().isEmpty()))break;
            run=loops.find(parent).orElse(null);
            row=prior;
        }
        return new OwnerDestinations(result);
    }

    // A link between runs alone is not evidence that an unrelated new task uses the old site.
    // Accept references to this ongoing work, not quoted references or a replacement.
    private static boolean continuation(String input,String previous,boolean noAddress) {
        if(input.equals(previous))return true;
        String words=" "+normalized(input.replaceAll("[“\"‘][^”\"’]*[”\"’]"," ")).strip()+" ";
        if(has(words,REPLACE))return false;
        if(has(words,ADDITIVE))return true;
        return noAddress && has(words,QUALIFY);
    }

    private static boolean has(String words,List<String> phrases) {
        return phrases.stream().anyMatch(phrase -> words.contains(" "+phrase+" "));
    }

    private static final List<String> REPLACE=List.of(
            "việc khác","việc mới","bỏ qua","thay vì","thay bằng","thay cho","thay","đổi","đổi sang","đổi thành",
            "đổi trang","chuyển sang","không dùng","không cần","đừng dùng","đừng mở","không mở","làm lại từ đầu","do not use","do not open","ignore",
            "new task","forget","rather than","instead","replace","switch to","start over","different task");
    private static final List<String> ADDITIVE=List.of("bổ sung","thêm cả","thêm nguồn","đối chiếu thêm",
            "cả hai","also include","in addition","as well","both sources");
    private static final List<String> QUALIFY=List.of(
            "tiếp","tiếp tục","vẫn","như trước","như cũ","ở đó","trên đó","trang đó","trang ấy","nguồn đó",
            "trang này","kết quả đó","bài đó","việc đó","phần còn lại","ngắn hơn","dài hơn","chi tiết hơn",
            "chỉ lấy","chỉ tìm","chỉ cần","chỉ xem","thêm phần","lúc nãy","vừa rồi","sửa lại","giữ nguyên",
            "continue","same page","same site","same source","that page","that site","that result","as before",
            "shorter","longer","more detail","only include","keep going","the rest");
    private static String normalized(String raw) {
        return Normalizer.normalize(raw,Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+"," ");
    }

    private static final java.util.regex.Pattern SENTENCE_END =
            java.util.regex.Pattern.compile("[.!?](?=[\\s\\p{Z}]+\\S)");
    private static final List<String> NEGATIONS = List.of("không dùng ","không mở ","đừng dùng ","đừng mở ",
            "do not use ","do not open ","don't use ","don't open ","ignore ","bỏ qua ");

    /** A complete restriction on opening windows can precede a separate instruction in one
     * comma-delimited clause. Never treat the restriction itself as site words. Preserve exact
     * destination spelling and keep the old cutoff for any other negation, including a URL. */
    private static void keepDestinations(StringBuilder kept, String piece) {
        String lower=" "+piece.toLowerCase(Locale.ROOT);
        var boundary=SENTENCE_END.matcher(piece);
        int start=0;
        while(start<piece.length()) {
            int neg=piece.length();
            for(String marker:NEGATIONS) {
                int at=lower.indexOf(" "+marker,start);
                if(at>=0)neg=Math.min(neg,at);
            }
            kept.append(piece,start,neg);
            if(neg==piece.length() || !boundary.find(neg)
                    || !ExistingWindowIntent.standaloneLimit(piece.substring(neg,boundary.start())))return;
            kept.append(piece,boundary.start(),boundary.end());
            start=boundary.end();
        }
    }

    private static String effectiveWords(String raw) {
        // In "use Y instead of X" the old name is not a new request for X.
        String folded=raw.toLowerCase(Locale.ROOT);
        if(folded.length()!=raw.length())return "";
        StringBuilder kept=new StringBuilder();
        for(String piece:raw.split(",",-1)) {
            keepDestinations(kept,piece);
            kept.append(',');
        }
        raw=kept.substring(0,kept.length()-1);
        folded=raw.toLowerCase(Locale.ROOT);
        for(String join:List.of(" thay vì "," instead of "," rather than ")) {
            int at=folded.indexOf(join);
            if(at>0 && at<raw.length())return raw.substring(0,at);
        }
        for(String[] pair:List.of(new String[]{"thay "," bằng "},new String[]{"đổi "," sang "},
                new String[]{"đổi "," thành "},new String[]{"replace "," with "})) {
            if(!folded.startsWith(pair[0]))continue;
            int at=folded.indexOf(pair[1],pair[0].length());
            if(at>0)return raw.substring(at+pair[1].length());
        }
        return raw;
    }

    /** Reference earlier words only if that exact, unabridged Owner quote is already
     * in the current packet. Do not add new cloud data, restore redactions, or parse
     * authority from a summary. Resolution above remains the only source of truth. */
    String visibleQuotes(List<NativeMessage> packet) {
        if(sources.size()<2)return "";
        var user=packet.stream().filter(m->"user".equals(m.role())).reduce((a,b)->b).orElse(null);
        if(user==null || user.content()==null)return "";
        var visible=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        var quoted=new HashSet<String>();
        for(var item:sources.subList(1,sources.size())) {
            if(item.command().isBlank() || !ToolCatalog.redact(item.command()).equals(item.command())
                    || item.addresses().isEmpty() && item.siteWords().isEmpty()) continue;
            var quote=com.fasterxml.jackson.databind.node.TextNode.valueOf(item.command());
            if(user.content().contains(quote.toString()) && quoted.add(item.command()))
                visible.add(quote);
        }
        return visible.isEmpty() ? "" : ",\"priorOwnerWebQuotes\":"+visible;
    }

    // Only web restrictions are inherited here. Never use earlier text to authorize
    // an effect, release a window pin, undo or submit a form.
    String constraints(String current) {
        if(current==null || current.isBlank())return current;
        StringBuilder commands=new StringBuilder(current);
        boolean restricted=WebReadback.locked(current);
        boolean sourceOnly=WebReadback.source(current)!=null;
        for(var owner:sources) {
            String prior=owner.command();
            if ((!restricted && WebReadback.locked(prior)) || (!sourceOnly && WebReadback.source(prior)!=null)) {
                commands.append('\n').append(prior);
                restricted|=WebReadback.locked(prior);
                sourceOnly|=WebReadback.source(prior)!=null;
            }
        }
        return commands.toString();
    }

    OwnerWebLaunch.Source launch(JsonNode proposal) {
        for(var source:sources) {
            if(source.addresses().isEmpty() && !source.siteWords().contains(proposal.path("site_name").asText("")))
                continue;
            var allowed=OwnerWebLaunch.source(source.command(),proposal);
            if(allowed!=null)return allowed;
        }
        return null;
    }

    OwnerWebLaunch.Source typed(String token) {
        for(var source:sources) if(!source.addresses().isEmpty()) {
            var allowed=OwnerWebLaunch.entrySource(source.command(),token);
            if(allowed!=null)return allowed;
        }
        return null;
    }
}
