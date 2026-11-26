package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.jarvis.server.tools.TrustedWebsite;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class AdvancedIntents {
    private static final String ROOT = "(Documents|Downloads|Desktop)";
    private static final Map<String, String> APPS = Map.of("chrome", "chrome", "google chrome", "chrome",
            "vs code", "vscode", "visual studio code", "vscode", "intellij", "intellij",
            "intellij idea", "intellij", "calculator", "calculator", "máy tính", "calculator");
    private static final Map<String, TrustedWebsite> SITES = Map.ofEntries(
            Map.entry("youtube", TrustedWebsite.YOUTUBE), Map.entry("you tube", TrustedWebsite.YOUTUBE),
            Map.entry("yt", TrustedWebsite.YOUTUBE), Map.entry("youtube.com", TrustedWebsite.YOUTUBE),
            Map.entry("www.youtube.com", TrustedWebsite.YOUTUBE), Map.entry("google", TrustedWebsite.GOOGLE),
            Map.entry("google.com", TrustedWebsite.GOOGLE), Map.entry("www.google.com", TrustedWebsite.GOOGLE),
            Map.entry("github", TrustedWebsite.GITHUB), Map.entry("git hub", TrustedWebsite.GITHUB),
            Map.entry("github.com", TrustedWebsite.GITHUB), Map.entry("stack overflow", TrustedWebsite.STACK_OVERFLOW),
            Map.entry("stackoverflow", TrustedWebsite.STACK_OVERFLOW),
            Map.entry("stackoverflow.com", TrustedWebsite.STACK_OVERFLOW));
    private static final Map<String, String> EXACT = Map.ofEntries(
            Map.entry("ram của tôi đang sử dụng bao nhiêu", "get_system_metrics"),
            Map.entry("tôi còn bao nhiêu ram", "get_system_metrics"),
            Map.entry("kiểm tra ram", "get_system_metrics"),
            Map.entry("kiểm tra cpu", "get_system_metrics"),
            Map.entry("kiểm tra thông tin máy tính", "get_system_metrics"),
            Map.entry("máy tôi đang sử dụng bao nhiêu ram", "get_system_metrics"),
            Map.entry("cpu của tôi đang sử dụng bao nhiêu", "get_system_metrics"),
            Map.entry("cpu và ram", "get_system_metrics"),
            Map.entry("âm lượng hiện tại", "get_system_volume"),
            Map.entry("âm lượng hiện tại bao nhiêu", "get_system_volume"),
            Map.entry("đọc nội dung trang web hiện tại", "browser_read_page"),
            Map.entry("đọc trang hiện tại", "browser_read_page"));
    private static final Set<String> QUESTION_READS = Set.of("get_system_volume", "get_system_metrics",
            "get_disk_information", "get_battery_information", "get_process_memory");
    private static final Set<String> SUMMARY = Set.of("tóm tắt trang đang mở", "tóm tắt trang này", "summarize this page");
    private static final Pattern OPEN = pattern("(?:mở|mo|open|truy cập|visit|go to) (.+)");
    private static final Pattern SITE_PREFIX = pattern("^(?:trang web|trang|website|site|web) +");
    private static final Pattern CHOICE = pattern(" +(?:và|hoặc|hay|and|or) +| *, *");
    private static final String BATTERY = "(?:dung luong |phan tram |muc |trang thai )?pin";
    private static final String LOCAL_DEVICE = "(?:may tinh|may|laptop|thiet bi)(?: (?:cua )?(?:toi|minh))?(?: nay)?";
    private static final Pattern BATTERY_STATUS = Pattern.compile(
            "(?:(?:xem|kiem tra|doc|biet|cho (?:toi|minh) biet) (?:thong tin |tinh trang )?" + BATTERY
            + "(?: cua " + LOCAL_DEVICE + ")?"
            + "|" + BATTERY + "(?: (?:cua )?" + LOCAL_DEVICE + ")? (?:hien tai )?(?:con |la )?bao nhieu(?: phan tram| ?%)?"
            + "|" + LOCAL_DEVICE + " (?:hien tai )?(?:con |dang con )?bao nhieu pin"
            + "|(?:con )?bao nhieu (?:phan tram )?pin"
            + "|(?:dung luong|phan tram|muc|trang thai) pin(?: (?:cua )?" + LOCAL_DEVICE + ")?(?: hien tai)?)"
            + "(?: (?:roi|vay|nhi))?");
    private static final Pattern DISK = pattern("(?:ổ ([a-z]) còn bao nhiêu dung lượng|(?:xem|kiểm tra) dung lượng ổ ([a-z]))");
    private static final Pattern FIND = pattern("tìm(?: kiếm)? file (.{1,80}) trong " + ROOT);
    private static final Pattern CREATE = pattern("tạo thư mục (.{1,100}) trong " + ROOT);
    private static final Pattern LIST = pattern("duyệt (?:thư mục )?" + ROOT);
    private static final Pattern FILE = pattern("mở file (.{1,240}) trong " + ROOT);
    private static final Pattern SEARCH = pattern("(?:mở chrome và )?tìm kiếm (.{1,180}?)(?: trên google)?");
    private static final Pattern TAB = pattern("mở tab(?: mới)? (https://\\S+)");
    private static final Pattern URL = pattern("(?:https://)?[a-z0-9.-]+\\.[a-z]{2,}(?:/[^\\s]*)?");

    private AdvancedIntents() {}

    static boolean summary(String input) { return SUMMARY.contains(command(input).toLowerCase(Locale.ROOT)); }

    static boolean local(String input, boolean hasDevice) {
        return CommandLanguage.nonExecutable(input) || !summary(input) && (TaskIntent.parse(input) != null || match(input) != null || hasDevice && applicationQuery(input) != null
                || websiteChoice(input) || clarification(input) || unresolvedAudioCommand(input));
    }

    static AiProvider.Proposal match(String input) {
        if (CommandLanguage.nonExecutable(input)) return null;
        var proposal = resolve(input);
        if (proposal != null && input.strip().endsWith("?") && !QUESTION_READS.contains(proposal.code())) return null;
        return proposal;
    }

    private static AiProvider.Proposal resolve(String input) {
        String text = command(input);
        if (text.chars().anyMatch(Character::isISOControl)) return null;
        if (LegacyIntentText.opensNotepad(input) || !input.strip().endsWith("?") && LegacyIntentText.opensNotepad(command(input))) return proposal(ToolProtocol.OPEN_APPLICATION, Map.of("appKey", "notepad"));
        String lower = text.toLowerCase(Locale.ROOT);
        String plain = CommandLanguage.plain(text);
        var system = SystemIntent.match(plain);
        if (system != null) return system;
        var audio = AudioIntent.match(plain);
        if (audio != null && (!input.strip().endsWith("?") || audio.code().equals("get_system_volume"))) return audio;
        if (plain.matches("(?:kiem tra|xem) (?:o|o dia) [a-z]"))
            return proposal("get_disk_information", Map.of("drive", root(plain.substring(plain.length() - 1))));
        if (plain.matches("(?:(?:kiem tra|xem) (?:ram|cpu|thong tin he thong|he thong)|(?:biet |xem )?(?:cpu|ram) dang (?:dung|su dung) bao nhieu|(?:xem )?dung luong (?:bo nho|ram) con trong)"))
            return proposal("get_system_metrics", Map.of());
        if (!input.strip().endsWith("?") && plain.equals("khoi chay notepad"))
            return proposal(ToolProtocol.OPEN_APPLICATION, Map.of("appKey", "notepad"));
        if (BATTERY_STATUS.matcher(TaskIntent.plain(text)).matches()) return proposal("get_battery_information", Map.of());
        String exact = EXACT.get(lower);
        if (exact != null) return proposal(exact, Map.of());
        var match = OPEN.matcher(text);
        if (match.matches() && !input.strip().endsWith("?")) {
            String target = match.group(1).replaceFirst("(?iu)^(?:ứng dụng|phần mềm|app|application) +", "");
            String app = APPS.get(target.toLowerCase(Locale.ROOT));
            if (app != null) return proposal(ToolProtocol.OPEN_APPLICATION, Map.of("appKey", app));
            String website = siteTarget(target);
            var known = SITES.get(website.toLowerCase(Locale.ROOT));
            if (known != null) return proposal(TrustedWebsite.TOOL, Map.of("url", known.url()));
            if (URL.matcher(website).matches()) {
                String url = website.contains("://") ? website : "https://" + website;
                return proposal(TrustedWebsite.TOOL, Map.of("url", url));
            }
        }
        match = DISK.matcher(text);
        if (match.matches()) return proposal("get_disk_information", Map.of("drive", root(match.group(1) != null ? match.group(1) : match.group(2))));
        match = FIND.matcher(text);
        if (match.matches()) return proposal("find_files", Map.of("query", match.group(1), "root", root(match.group(2))));
        match = CREATE.matcher(text);
        if (match.matches()) return proposal("create_directory", Map.of("folderName", match.group(1), "root", root(match.group(2))));
        match = LIST.matcher(text);
        if (match.matches()) return proposal("list_directory", Map.of("root", root(match.group(1))));
        match = FILE.matcher(text);
        if (match.matches()) return proposal("open_file", Map.of("path", match.group(1), "root", root(match.group(2))));
        match = SEARCH.matcher(text);
        if (match.matches()) return proposal("browser_search_web", Map.of("query", match.group(1), "searchEngine", "google"));
        match = TAB.matcher(text);
        if (match.matches()) return proposal("browser_open_tab", Map.of("url", match.group(1)));
        return null;
    }

    static boolean websiteChoice(String input) {
        var match = OPEN.matcher(command(input));
        if (!match.matches()) return false;
        int destinations = 0;
        for (String choice : CHOICE.split(match.group(1))) {
            String target = siteTarget(choice).toLowerCase(Locale.ROOT);
            if (SITES.containsKey(target) || URL.matcher(target).matches() || APPS.containsKey(target)) {
                destinations++;
            }
        }
        return destinations > 1;
    }

    private static String siteTarget(String value) {
        return SITE_PREFIX.matcher(value).replaceFirst("");
    }

    static boolean clarification(String input) {
        String value = command(input).toLowerCase(Locale.ROOT);
        return value.equals("mở code") || value.equals("open code") || value.equals("giảm âm lượng")
                || value.equals("tăng âm lượng") || value.startsWith("xóa ") || value.startsWith("delete ");
    }

    static boolean unresolvedAudioCommand(String input) {
        return !input.strip().endsWith("?") && AudioIntent.unresolved(CommandLanguage.plain(command(input)));
    }

    static String applicationQuery(String input) {
        if (input.strip().endsWith("?") || CommandLanguage.nonExecutable(input)) return null;
        if (CommandLanguage.plain(command(input)).matches("(?:mo|bat|open) (?:app|ung dung) do")) return null;
        var match = pattern("(?:mở|mo|bật|bat|chạy|chay|open|launch|start) (.+)").matcher(command(input));
        if (!match.matches()) return null;
        String target = match.group(1).replaceFirst("(?iu)^(?:ứng dụng|phần mềm|trình duyệt|app|application|ide) +", "");
        if (CommandLanguage.plain(target).matches("(?:video|clip|kenh|wifi|wi-fi|app do|ung dung do)(?: .*)?")) return null;
        return target.matches("[\\p{L}\\p{N} .+_-]{1,100}") ? target : null;
    }

    static AiProvider.Proposal proposal(String code, Map<String, ?> arguments) {
        var input = JsonNodeFactory.instance.objectNode();
        arguments.forEach((name, value) -> {
            if (value instanceof Integer number) input.put(name, number);
            else input.put(name, (String) value);
        });
        return ToolCatalog.arguments(code, input) == null ? null : new AiProvider.Proposal(code, input);
    }

    static String command(String input) {
        return CommandLanguage.command(input);
    }

    private static String root(String value) { return value.toUpperCase(Locale.ROOT); }
    private static Pattern pattern(String source) { return Pattern.compile(source, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }
}
