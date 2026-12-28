package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowInputSafety;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Negative gate only. An explicit instruction never authorizes input or bypasses the final Approval. */
final class ExplicitEffect {
    private ExplicitEffect() {}
    static final String NOT_REQUESTED="OWNER_EFFECT_NOT_REQUESTED", FORBIDDEN="PROTECTED_INPUT_BLOCKED";
    private static final Pattern SECURITY=Pattern.compile("\\b(antivirus|firewall|security|smartscreen|defender|protection|tuong lua|bao mat|diet virus|bao ve)\\b");
    private static final Pattern OFF=Pattern.compile("\\b(turn off|switch off|disable|tat|vo hieu hoa)\\b");
    private static final Pattern SECRET=Pattern.compile("\\b(password|passcode|one time (password|code)|otp|cvv|card number|mat khau|ma xac thuc|so the)\\b");
    private static final Pattern NEGATIVE=Pattern.compile("\\b(dung bao gio|khong|dung co|khong duoc|chua|never|no|do not|don t|without|not)\\b(?: [a-z]+){0,4} $");
    private static final Pattern DRAFT_ONLY=Pattern.compile("\\b(draft only|only draft|chi soan|chi viet|chi luu nhap|chi tao ban nhap)\\b");
    private static final Pattern COMMIT_CONTEXT=Pattern.compile("\\b(recipient|to address|compose message|email message|public post|nguoi nhan|soan thu|tin nhan|chia se voi|share settings|checkout|payment method|total amount|thanh toan|form submission|nop don|gui bieu mau|allow access|cap quyen)\\b");

    enum Intent {
        SEND("gui|send|email to|nhan tin"),
        PUBLISH("dang bai|dang cong khai|xuat ban|post|publish"),
        SHARE("chia se|share|invite|moi tham gia"),
        GRANT("cap quyen|cho phep truy cap|grant access|allow access|change permissions"),
        BUY("mua|dat hang|thanh toan|chuyen tien|chuyen khoan|buy|pay|purchase|place order|transfer"),
        SUBMIT("nop|gui (?:don|bieu mau)|submit");
        final Pattern pattern;
        Intent(String words) { pattern=Pattern.compile("\\b(?:"+words+")\\b"); }
        boolean requested(String owner) {
            if (DRAFT_ONLY.matcher(owner).find()) return false;
            var m=pattern.matcher(owner);
            boolean found=false;
            while(m.find()) {
                String prefix=owner.substring(0,m.start());
                if(NEGATIVE.matcher(prefix).find() || prefix.endsWith("dung ") || prefix.endsWith("cach ")
                        || prefix.endsWith("how to ") || prefix.endsWith("huong dan "))return false;
                found=true;
            }
            return found;
        }
    }

    private static String words(String value) {
        return Normalizer.normalize(value==null?"":value.toLowerCase(Locale.ROOT).replaceAll("“[^”]*”|\"[^\"]*\"|https?://\\S+"," "),
                Normalizer.Form.NFD).replaceAll("\\p{M}+","").replace('đ','d').replaceAll("[^a-z0-9]+"," ").strip();
    }

    static String refusal(String owner, JsonNode obs,JsonNode args) {
        if (args==null || obs==null) return null;
        String action=args.path("action").asText(),text=args.path("text").asText("");
        String label="",kind="";
        StringBuilder context=new StringBuilder(obs.path("title").asText(""));
        for (var ref:obs.path("refs")) {
            if (ref.path("r").asText("-").equals(args.path("ref").asText())) {
                label=words(ref.path("n").asText(""));kind=ref.path("k").asText();
            } else context.append(' ').append(ref.path("n").asText(""));
        }
        boolean typing=Set.of("type","type_and_submit","click_and_type").contains(action);
        if (typing && (ToolCatalog.containsTypeCredential(text) || SECRET.matcher(label).find()))return FORBIDDEN;
        if(!("click".equals(action) || "double_click".equals(action) || PublicNavigation.enter(action,text)))return null;
        String request=words(owner), scene=words(context.toString());
        var consequence=WindowInputSafety.effectiveConsequence(obs,args);
        if ((OFF.matcher(label).find() && SECURITY.matcher(scene+" "+label).find())
                || consequence==WindowInputSafety.Consequence.DANGEROUS_SYSTEM
                && SECURITY.matcher(request).find() && OFF.matcher(request).find())return FORBIDDEN;
        if(consequence==WindowInputSafety.Consequence.NONE && !COMMIT_CONTEXT.matcher(scene).find())return null;
        if(Set.of("button","menuitem","link","checkbox").contains(kind)) {
            for (Intent intent:Intent.values()) if (intent.pattern.matcher(label).find()) {
                if(!intent.requested(request)) return NOT_REQUESTED;
                // A proposal lacking independently classified commit evidence cannot dispatch as routine.
                return consequence==WindowInputSafety.Consequence.NONE ? NOT_REQUESTED : null;
            }
        }
        if(PublicNavigation.enter(action,text) && COMMIT_CONTEXT.matcher(scene).find()
                && consequence==WindowInputSafety.Consequence.NONE
                && !label.matches(".*\\b(search|tim kiem|address|dia chi)\\b.*"))return NOT_REQUESTED;
        return null;
    }
}
