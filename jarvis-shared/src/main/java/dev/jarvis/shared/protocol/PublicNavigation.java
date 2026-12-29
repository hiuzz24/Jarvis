package dev.jarvis.shared.protocol;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Public web gate. Operates locally on UIA evidence. Never fetches a URL, resolves DNS or follows a redirect. */
public final class PublicNavigation {
    private PublicNavigation() {}

    public enum Verdict {
        HTTPS, HTTP, BLOCK, ALTERNATIVE, ASK, WARNING, LEAVE;
        public boolean readable() { return this == HTTPS || this == HTTP; }
    }

    // No route lists. The browser must expose the real document address, separately from its accessible name.
    private static final Pattern DOMAIN = Pattern.compile(
            "(?i)(?<![a-z0-9.-])(?:[a-z0-9][a-z0-9-]{0,62}\\.)+[a-z]{2,63}(?![a-z0-9.-])");
    private static final Pattern PRIVATE_ACTION = Pattern.compile(
            "\\b(log ?in|log ?on|sign ?(in|up)|account[s]?|myaccount|profile|register|authenticate|auth|sso|oauth2?|"
            + "bank(s|ing)?|onlinebanking|wallet|exchange|trading|broker(age)?|password|session|callback|token|"
            + "checkout|pay(ment[s]?)?|billing|purchase|subscribe|cart|order|transfer|dang nhap|tai khoan|"
            + "ngan hang|vi dien tu|san giao dich|thanh toan|cap quyen)\\b");
    private static final Pattern DOWNLOAD = Pattern.compile(
            "(?i)\\.(exe|msi|msix|cmd|com|scr|ps1|bat|vbs|apk|pkg|dmg|jar|zip|iso|tar|gz|7z|rar|csv|docx?|xlsx?|pptx?)(?:$|[?#])");
    private static final Pattern WARNING = Pattern.compile(
            "\\b(?:microsoft defender smartscreen|reported as unsafe|(?:site|page) (?:has been )?(?:flagged|blocked|reported)|"
            + "(?:dangerous|unsafe|deceptive|malicious|phishing) (?:site|page)(?: ahead)?|your connection (?:is not|isn t) private|"
            + "net err cert|certificate (?:invalid|expired|error)|privacy error|potential security risk ahead|"
            + "trang (?:web )?(?:khong an toan|nguy hiem|lua dao|doc hai)|ket noi cua ban khong phai la ket noi rieng tu|"
            + "loi chung chi|chung chi (?:het han|khong hop le))\\b");
    private static final Pattern PRESSURE = Pattern.compile(
            "\\b(?:(?:click|press|tap|select|nhan|bam) (?:allow|cho phep) (?:to|de)|"
            + "(?:enable|allow|turn on|bat|cho phep)(?: push)? (?:notifications|thong bao) (?:to|de)|"
            + "(?:you (?:need to|must)|please|hay|ban phai|bat buoc) (?:install|download|paste|call|cai dat|dan lenh|goi)|"
            + "(?:paste|dan) (?:the |this |following |the following )?(?:command|lenh)|"
            + "(?:call|goi) (?:our |technical |tech |bo phan )?(?:support|hotline|ho tro)|"
            + "install (?:this |the |our )?(?:extension|software|update|app|plugin) (?:now|to)|"
            + "(?:allow notifications|enable notifications|bat thong bao) (?:now|ngay))\\b");
    private static final Pattern REDIRECT_PARAM = Pattern.compile(
            "(?i)(?:^|&)(?:u|url|q|to|dest|target|redirect|redirect_uri|return|return_to|next)=([^&]*)");
    private static final Pattern SEARCH_QUERY = Pattern.compile("(?i)(?:^|&)(?:q|query|search|keyword|text)=[^&]+");

    private static String words(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ','d').replaceAll("[^a-z0-9]+"," ").strip();
    }

    public static Verdict surface(String visible) {
        String text = words(visible);
        return WARNING.matcher(text).find() ? Verdict.WARNING : PRESSURE.matcher(text).find() ? Verdict.LEAVE : Verdict.HTTPS;
    }

    /** No URL rewriting, trimming, default protocol, shell arguments or alternative IP spellings. */
    public static String host(String value) {
        if (value == null || value.length() > 4096 || value.isEmpty() || value.indexOf('\\') >= 0
                || value.codePoints().anyMatch(c -> c <= 32 || c == 127 || Character.isSpaceChar(c))) return null;
        try {
            URI u = URI.create(value);
            boolean tls = "https".equalsIgnoreCase(u.getScheme());
            if (!tls && !"http".equalsIgnoreCase(u.getScheme()) || u.getHost() == null || u.getRawUserInfo() != null)
                return null;
            String name = BrowserLinkPolicy.publicHost(u.getHost());
            if (name == null || !u.getRawAuthority().equalsIgnoreCase(name + (u.getPort() == (tls ? 443 : 80)
                    ? ":" + u.getPort() : "")) || BrowserLinkPolicy.registeredDomain(name) == null) return null;
            return name;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    public static Verdict document(String value,String visible) {
        Verdict alert = surface(visible);
        if (!alert.readable()) return alert;
        String host = host(value);
        if (host == null) return invalid(value);
        return review(null,value,"",false,0,true);
    }

    private static Verdict invalid(String value) {
        if (value == null) return Verdict.BLOCK;
        try {
            var uri = URI.create(value);
            String h = uri.getHost();
            if (h == null || uri.getRawUserInfo()!=null
                    || !Set.of("https","http").contains(String.valueOf(uri.getScheme()).toLowerCase(Locale.ROOT)))
                return Verdict.BLOCK;
            if (h.matches("\\d{1,3}(?:\\.\\d{1,3}){3}")) {
                String[] octets=h.split("\\.");
                for(var octet:octets) if(octet.length()>1&&octet.startsWith("0") || Integer.parseInt(octet)>255)return Verdict.BLOCK;
                int a=Integer.parseInt(octets[0]), b=Integer.parseInt(octets[1]);
                return a==0 || a==10 || a==127 || a>=224 || a==169&&b==254 || a==172&&b>=16&&b<=31
                        || a==192&&b==168 || a==100&&b>=64&&b<=127 || a==198&&(b==18||b==19)
                        ? Verdict.BLOCK : Verdict.ALTERNATIVE;
            }
            if (h.toLowerCase(Locale.ROOT).contains("xn--") || uri.getPort() >= 0 && BrowserLinkPolicy.publicHost(h) != null)
                return Verdict.ALTERNATIVE;
        } catch(IllegalArgumentException ignored) { /* fail closed */ }
        return Verdict.BLOCK;
    }

    /** Display text can only veto an address, never authorize one. A redirect exception needs a real query
     * and an exact, independently parsed public destination on the same search origin. */
    public static Verdict review(String source, String value, String label, boolean search) {
        return review(source,value,label,search,0,false);
    }

    private static Verdict review(String source,String value,String label,boolean search,int depth,boolean observedDocument) {
        String host=host(value);
        if(host==null) return invalid(value);
        if (depth>2 || ToolCatalog.sensitive(value)) return Verdict.BLOCK;
        if (lookalike(source,host)) return Verdict.ALTERNATIVE;
        var uri=URI.create(value);
        String path=uri.getPath();
        String lowered=words(host+" "+path+" "+uri.getQuery());
        if (PRIVATE_ACTION.matcher(lowered).find() || PRIVATE_ACTION.matcher(words(label)).find()
                || DOWNLOAD.matcher(path).find() || words(label).matches("^(?:download|tai xuong|tai ve)(?: .*)?$"))
            return Verdict.ASK;
        String query=uri.getRawQuery()==null?"":uri.getRawQuery();
        var redirects=REDIRECT_PARAM.matcher(query);
        String redirect=null;
        while(redirects.find()) {
            String param=redirects.group(1);
            String nested=URLDecoder.decode(param,StandardCharsets.UTF_8);
            if (observedDocument && depth == 0 && documentSiteQuery(query,nested)) continue;
            // Accept a wrapped URL only when decoding recovers the absolute web destination itself.
            if(nested.length()>=12 && nested.matches("[A-Za-z0-9_-]+={0,2}")) {
                for (int skip=0;skip<=3;skip++) try {
                    String decoded=new String(java.util.Base64.getUrlDecoder().decode(nested.substring(skip)), StandardCharsets.UTF_8);
                    if(decoded.matches("(?is)^https?://.+")){nested=decoded;break;}
                } catch(IllegalArgumentException ignored) { /* not a URL */ }
            }
            if(!nested.matches("(?is)^[a-z][a-z0-9+.\\-]*:.*")) {
                if(nested.startsWith("//") || nested.matches("(?i).*%3a(?:%2f).*"))return Verdict.ALTERNATIVE;
                if (!redirects.group().matches("(?is)&?q=.*")) return Verdict.ASK;
                continue;
            }
            var inner=review(host,nested,"",false,depth+1,false);
            if(!inner.readable())return inner;
            if (redirect != null) return Verdict.ALTERNATIVE;
            redirect=host(nested);
        }
        var claimed=DOMAIN.matcher(label==null?"":label);
        while(claimed.find()) {
            String text=claimed.group();
            if(BrowserLinkPolicy.registeredDomain(text)==null)continue;
            if(!BrowserLinkPolicy.sameHost(text,host) && !(search && BrowserLinkPolicy.sameHost(host,source)
                    && redirect!=null && BrowserLinkPolicy.sameHost(text,redirect)))return Verdict.ALTERNATIVE;
        }
        return "http".equalsIgnoreCase(uri.getScheme())?Verdict.HTTP:Verdict.HTTPS;
    }

    // Only a document already observed in the bound window may contain a site: search
    // operator as text. It is never a target for a click, launch or nested redirect.
    private static boolean documentSiteQuery(String rawQuery, String value) {
        if (!value.regionMatches(true, 0, "site:", 0, 5)) return false;
        int gap = value.indexOf(' ', 5);
        if (gap <= 5 || BrowserLinkPolicy.registeredDomain(value.substring(5, gap)) == null) return false;
        String terms = value.substring(gap + 1);
        if (terms.codePoints().noneMatch(Character::isLetterOrDigit) || !terms.matches("[\\p{L}\\p{M}\\p{N} .-]+")) return false;
        var fields = REDIRECT_PARAM.matcher(rawQuery);
        return fields.find() && fields.group().matches("(?is)&?q=.*") && !fields.find();
    }

    public static boolean searchDocument(String address) {
        return host(address)!=null && SEARCH_QUERY.matcher(String.valueOf(URI.create(address).getRawQuery())).find();
    }

    /** Similarity is an additional warning signal, not a claim to recognize all brands. */
    public static boolean lookalike(String from,String to) {
        if(from==null || to==null || BrowserLinkPolicy.sameHost(from,to))return false;
        String a=BrowserLinkPolicy.registeredDomain(from), b=BrowserLinkPolicy.registeredDomain(to);
        if(a==null || b==null || a.equals(b))return false;
        if(("."+to+".").contains("."+a+"."))return true;
        String left=a.split("\\.")[0], right=b.split("\\.")[0];
        if(left.length()<5 || right.length()<4)return false;
        if(left.equals(right))return true;
        return near(left,right) || near(left.replace('0','o').replace('1','l'),right.replace('0','o').replace('1','l'));
    }

    private static boolean near(String a,String b) {
        if(Math.abs(a.length()-b.length())>1)return false;
        if(a.length()>b.length())return near(b,a);
        int mismatches=0;
        for(int i=0,j=0;i<a.length();i++,j++)if(a.charAt(i)!=b.charAt(j)){
            if(++mismatches>1)return false;
            if(a.length()!=b.length())i--;
            else if(i+1<a.length() && a.charAt(i)==b.charAt(j+1) && a.charAt(i+1)==b.charAt(j)){ i++; j++; }
        }
        return true;
    }

    /** Only already-public, non-sensitive links can be retained for explicit, same-run direct opening. */
    public static boolean launchable(String address) {
        if (!BrowserDestination.open(address) || !review(null,address,"",false).readable()
                || !address.matches("[!-~]+")) return false;
        var uri=URI.create(address);
        if (uri.getRawQuery()!=null && REDIRECT_PARAM.matcher(uri.getRawQuery()).find()
                && !uri.getRawQuery().matches("(?i)^q=[a-z0-9._~-]{1,96}$"))return false;
        String decoded=uri.getPath()+"?"+uri.getQuery()+"#"+uri.getFragment();
        return !ToolCatalog.sensitive(decoded) && !decoded.matches(
                "(?is).*(?:[\\\\\\x00-\\x20@]|\\b(?:auth|token|secret|key|pwd|password|session|signature|otp|code|redirect|callback|invite|email|share|private|access_token|api_key)\\b).*");
    }

    public static boolean enter(String action,String text) {
        if ("type_and_submit".equals(action)) return true;
        if (!"hotkey".equals(action)) return false;
        try {
            int[] keys = KeyboardChord.parse(text==null?"":text);
            return keys.length>0 && keys[keys.length-1]==0x0d;
        } catch(IllegalArgumentException invalid) { return false; }
    }

    public static boolean sendsData(String action,String text) {
        if (Set.of("type","type_and_submit","click_and_type").contains(action) || enter(action,text)) return true;
        if (!"hotkey".equals(action)) return false;
        try {
            int[] keys=KeyboardChord.parse(text==null?"":text);
            int key=keys[keys.length-1];
            // Only navigation and copying remain available on read-only pages.
            return !(key>=0x21 && key<=0x28 || key==0x1b || key==9 || keys.length==2 && keys[0]==0x11
                    && (key=='C'||key=='L'||key=='A'||key=='F'||key=='W'));
        } catch (RuntimeException invalid) { return true; }
    }
}
