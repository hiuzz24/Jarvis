package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class ToolCatalog {
    public static final String BROWSER_TASKS = "browser_tasks_v9";
    public static final String BROWSER_NAVIGATION = "browser_navigation_v11";
    public static final String BROWSER_MODES = "browser_modes_v10";
    public static final String ADVANCED_APPLICATIONS = "applications_v5";
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Pattern RESERVED = Pattern.compile("(?i)(CON|PRN|AUX|NUL|COM[0-9Â¹Â²Â³]|LPT[0-9Â¹Â²Â³]|CONIN\\$|CONOUT\\$)(\\..*)?");
    private static final Map<String, Definition> TOOLS = new LinkedHashMap<>();

    static {
        add("surface_snapshot", "Managed Surface", "{\"type\":\"object\",\"properties\":{\"surface_id\":{\"type\":\"string\",\"pattern\":\"^srf_[0-9a-f]{16}$\",\"maxLength\":20}},\"required\":[\"surface_id\"],\"additionalProperties\":false}", "{}");
        add("surface_pointer", "Managed Surface", "{\"type\":\"object\",\"properties\":{\"surface_id\":{\"type\":\"string\",\"pattern\":\"^srf_[0-9a-f]{16}$\",\"maxLength\":20},\"snapshot_id\":{\"type\":\"string\",\"pattern\":\"^snp_[0-9a-f]{16}$\",\"maxLength\":20},\"action\":{\"type\":\"string\",\"enum\":[\"click\",\"drag\"]},\"ref\":{\"type\":\"string\",\"pattern\":\"^p[1-9][0-9]?$\",\"maxLength\":3},\"target_ref\":{\"type\":\"string\",\"pattern\":\"^p[1-9][0-9]?$\",\"maxLength\":3},\"permit_id\":{\"type\":\"string\",\"pattern\":\"^inp_[0-9a-f]{32}$\",\"maxLength\":36},\"execution_mode\":{\"type\":\"string\",\"enum\":[\"DRIVE\"]}},\"required\":[\"surface_id\",\"snapshot_id\",\"action\",\"ref\",\"target_ref\"],\"additionalProperties\":false}", "{}");

        add("get_process_memory", "System & Audio", "{\"type\":\"object\",\"properties\":{\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":10},\"name\":{\"type\":\"string\",\"maxLength\":64,\"pattern\":\"^[A-Za-z0-9_. -]+$\"}},\"required\":[\"limit\"],\"additionalProperties\":false}", "{\"metric\":\"string\",\"sampledAt\":\"string\",\"unreadableCount\":\"integer\",\"processes\":\"array\"}");
        add("youtube_entities", "Browser", "{\"type\":\"object\",\"properties\":{\"channel\":{\"type\":\"string\",\"maxLength\":100},\"query\":{\"type\":\"string\",\"maxLength\":100},\"view\":{\"type\":\"string\",\"enum\":[\"uploads\"]},\"order\":{\"type\":\"string\",\"enum\":[\"relevance\",\"latest\",\"oldest\"]}},\"required\":[],\"additionalProperties\":false}", "{\"channel\":\"object\",\"channels\":\"array\",\"videos\":\"array\",\"status\":\"string\",\"provider\":\"string\",\"sampledAt\":\"string\",\"order\":\"string\"}");
        add("browser_open_in", "Browser", "{\"type\":\"object\",\"properties\":{\"mode\":{\"type\":\"string\",\"enum\":[\"normal\",\"managed\"]},\"url\":{\"type\":\"string\",\"format\":\"public-browser-url\",\"maxLength\":600,\"pattern\":\"^(?i:https?)://.+$\"},\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"edge\",\"chrome\",\"firefox\"]},\"applicationId\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"},\"fingerprint\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"}},\"required\":[\"url\",\"browser\",\"applicationId\",\"fingerprint\"],\"additionalProperties\":false}", "{\"url\":\"string\",\"browser\":\"string\",\"applicationId\":\"string\",\"tabId\":\"string\",\"status\":\"integer\"}");
        add("youtube_find", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-f-]{36}$\"},\"query\":{\"type\":\"string\",\"maxLength\":150}},\"required\":[\"tabId\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"videoId\":\"string\",\"url\":\"string\"}");
        add("youtube_media", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-f-]{36}$\"},\"action\":{\"type\":\"string\",\"enum\":[\"play\",\"pause\",\"resume\",\"mute\",\"unmute\",\"seek_forward_30\",\"seek_back_30\",\"seek_to\"]},\"positionSeconds\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":86400},\"url\":{\"type\":\"string\",\"format\":\"public-https\",\"maxLength\":600,\"pattern\":\"^https://.+$\"}},\"required\":[\"tabId\",\"action\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"state\":\"string\",\"url\":\"string\",\"advancedMs\":\"integer\"}");
        add("open_application", "Applications", "{\"type\":\"object\",\"properties\":{\"appKey\":{\"type\":\"string\",\"enum\":[\"notepad\",\"chrome\",\"vscode\",\"intellij\",\"calculator\"]},\"applicationId\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"},\"fingerprint\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"},\"mode\":{\"type\":\"string\",\"enum\":[\"default\",\"isolated_draft\"]}},\"required\":[],\"oneOf\":[{\"required\":[\"appKey\"],\"maxProperties\":2},{\"required\":[\"applicationId\",\"fingerprint\"],\"maxProperties\":2}],\"additionalProperties\":false}", "{\"appKey\":\"string\",\"started\":\"boolean\",\"processId\":\"integer\"}");
        add("get_system_volume", "System & Audio", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("set_system_volume", "System & Audio", "{\"type\":\"object\",\"properties\":{\"percent\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":100}},\"required\":[\"percent\"],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("adjust_system_volume", "System & Audio", "{\"type\":\"object\",\"properties\":{\"delta\":{\"type\":\"integer\",\"minimum\":-100,\"maximum\":100}},\"required\":[\"delta\"],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("set_system_mute", "System & Audio", "{\"type\":\"object\",\"properties\":{\"mode\":{\"type\":\"string\",\"enum\":[\"mute\",\"unmute\",\"toggle\"]}},\"required\":[\"mode\"],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("get_system_metrics", "System & Audio", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"cpuPercent\":\"number\",\"logicalProcessors\":\"integer\",\"cpuModel\":\"string\",\"totalBytes\":\"integer\",\"availableBytes\":\"integer\",\"usedBytes\":\"integer\",\"usedPercent\":\"number\",\"os\":\"string\"}");
        add("get_disk_information", "System & Audio", "{\"type\":\"object\",\"properties\":{\"drive\":{\"type\":\"string\",\"maxLength\":1,\"pattern\":\"[A-Z]\"}},\"required\":[\"drive\"],\"additionalProperties\":false}", "{\"drive\":\"string\",\"totalBytes\":\"integer\",\"usableBytes\":\"integer\",\"usedBytes\":\"integer\",\"usedPercent\":\"number\"}");
        add("get_battery_information", "System & Audio", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"available\":\"boolean\",\"reason\":\"nullableString\",\"percent\":\"nullableInteger\",\"charging\":\"nullableBoolean\",\"remainingSeconds\":\"nullableInteger\"}");
        add("list_directory", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240},\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":12}},\"required\":[\"root\"],\"additionalProperties\":false}", "{\"entries\":\"array\",\"truncated\":\"boolean\"}");
        add("find_files", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"query\":{\"type\":\"string\",\"maxLength\":80},\"extension\":{\"type\":\"string\",\"maxLength\":12,\"pattern\":\"[a-zA-Z0-9]{1,12}\"},\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":12}},\"required\":[\"root\",\"query\"],\"additionalProperties\":false}", "{\"entries\":\"array\",\"truncated\":\"boolean\"}");
        add("open_file", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240}},\"required\":[\"root\",\"path\"],\"additionalProperties\":false}", "{\"path\":\"string\",\"started\":\"boolean\",\"processId\":\"integer\"}");
        add("create_directory", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240},\"folderName\":{\"type\":\"string\",\"format\":\"windows-name\",\"maxLength\":100}},\"required\":[\"root\",\"folderName\"],\"additionalProperties\":false}", "{\"path\":\"string\",\"created\":\"boolean\"}");
        add("browser_open_url", "Browser", "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\",\"format\":\"public-https\",\"maxLength\":600}},\"required\":[\"url\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"status\":\"integer\"}");
        add("browser_search_web", "Browser", "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\",\"maxLength\":180},\"searchEngine\":{\"type\":\"string\",\"enum\":[\"google\"]}},\"required\":[\"query\",\"searchEngine\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"status\":\"integer\"}");
        add("browser_open_tab", "Browser", "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\",\"format\":\"public-https\",\"maxLength\":600}},\"required\":[\"url\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"status\":\"integer\"}");
        add("browser_read_page", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"maxLength\":36,\"pattern\":\"[0-9a-f-]{36}\"}},\"required\":[],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"text\":\"string\",\"truncated\":\"boolean\"}");
        add("browser_list_tabs", "Browser", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"tabs\":\"array\"}");
        add("browser_close_tab", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"maxLength\":36,\"pattern\":\"[0-9a-f-]{36}\"}},\"required\":[\"tabId\"],\"additionalProperties\":false}", "{\"closed\":\"boolean\"}");
        add("list_allowed_roots", "File Manager", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"roots\":\"array\"}");
        add("register_allowed_root", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"CUSTOM_[A-Z0-9_]{1,20}\"},\"absolutePath\":{\"type\":\"string\",\"format\":\"local-absolute-path\",\"maxLength\":240}},\"required\":[\"root\",\"absolutePath\"],\"additionalProperties\":false}", "{\"root\":\"string\",\"registered\":\"boolean\"}");
        add("list_open_windows", "Windows", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"windows\":\"array\",\"count\":\"integer\"}");
        add("focus_window", "Windows", "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\",\"maxLength\":60}},\"required\":[\"query\"],\"additionalProperties\":false}", "{\"focused\":\"boolean\",\"app\":\"string\",\"title\":\"string\"}");
        add("media_control", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"play_pause\",\"next\",\"previous\",\"stop\",\"pause\",\"resume\"]}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"sent\":\"boolean\"}");
        add("lock_screen", "Windows", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"locked\":\"boolean\"}");
        add("file_preview", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"changes\":{\"type\":\"string\",\"maxLength\":800}},\"required\":[\"root\",\"changes\"],\"additionalProperties\":false}", "{\"status\":\"string\",\"root\":\"string\",\"manifestHash\":\"string\",\"entries\":\"array\",\"applied\":\"boolean\",\"executionAvailable\":\"boolean\"}");
        add("read_text_file", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240},\"chunk\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":99},\"view\":{\"type\":\"string\",\"enum\":[\"text\",\"table\"]},\"sheet\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":8}},\"required\":[\"root\",\"path\"],\"additionalProperties\":false}", "{\"path\":\"string\",\"chunk\":\"integer\",\"totalChunks\":\"integer\",\"text\":\"string\",\"truncated\":\"boolean\"}");
        add("write_clipboard", "Windows", "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\",\"maxLength\":240}},\"required\":[\"text\"],\"additionalProperties\":false}", "{\"written\":\"boolean\",\"length\":\"integer\"}");
        add("vision_counter", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"open\",\"increment\"]},\"session\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{32}$\"}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"count\":\"integer\"}");
        add("window_assist", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"inspect\",\"focus_editor\",\"inspect_surface\"]},\"query\":{\"type\":\"string\",\"enum\":[\"Notepad\",\"Word\",\"Brave\",\"Edge\",\"Chrome\",\"Firefox\",\"Explorer\",\"Calculator\"]}},\"required\":[\"action\",\"query\"],\"additionalProperties\":false}", "{\"buttons\":\"integer\",\"inputs\":\"integer\",\"documents\":\"integer\",\"tabs\":\"integer\",\"focused\":\"boolean\"}");
        add("window_control", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"minimize\",\"maximize\",\"restore\",\"minimize_all\",\"snap_left\",\"snap_right\",\"corner_top_left\",\"corner_top_right\",\"corner_bottom_left\",\"corner_bottom_right\",\"move_monitor\",\"previous\",\"scroll_up\",\"scroll_down\",\"tab_previous\",\"tab_next\"]},\"query\":{\"type\":\"string\",\"maxLength\":60}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"changed\":\"boolean\",\"count\":\"integer\"}");
        add("audio_control", "System & Audio", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"list_devices\",\"set_output\",\"app_volume\",\"mute_mic\",\"unmute_mic\"]},\"query\":{\"type\":\"string\",\"maxLength\":60},\"percent\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":100}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"verified\":\"boolean\",\"detail\":\"string\",\"percent\":\"nullableInteger\"}");
        add("system_info", "System & Audio", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"top_cpu\",\"uptime\",\"configuration\",\"slow_check\"]},\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":10}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"uptimeSeconds\":\"nullableInteger\",\"os\":\"nullableString\",\"cpuModel\":\"nullableString\",\"logicalProcessors\":\"nullableInteger\",\"totalBytes\":\"nullableInteger\",\"cpuPercent\":\"nullableNumber\",\"usedPercent\":\"nullableNumber\",\"diskFreeBytes\":\"nullableInteger\",\"diskUsedPercent\":\"nullableNumber\",\"cpuProcesses\":\"array\"}");
        add("network_info", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"online\",\"wifi\",\"local_ip\"]}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"online\":\"nullableBoolean\",\"ssid\":\"nullableString\",\"addresses\":\"array\"}");
        add("file_control", "File Manager", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"open_folder\",\"recent_download\",\"open_document\",\"folder_size\"]},\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240}},\"required\":[\"action\",\"root\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"opened\":\"boolean\",\"fileName\":\"nullableString\",\"modifiedAt\":\"nullableString\",\"sizeBytes\":\"nullableInteger\"}");
        add("nexa_control", "NEXA", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"cancel_task\",\"stop_speech\",\"replay_reply\",\"open_settings\",\"open_memory\",\"open_history\",\"ambient\",\"workspace\",\"copy_reply\"]}},\"required\":[\"action\"],\"additionalProperties\":false}", "{}");
        add("site_search", "Browser", "{\"type\":\"object\",\"properties\":{\"site\":{\"type\":\"string\",\"enum\":[\"youtube\",\"github\",\"facebook\",\"shopee\",\"wikipedia\",\"maps\",\"translate\",\"spotify\",\"youtube_music\"]},\"query\":{\"type\":\"string\",\"maxLength\":100},\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"edge\",\"chrome\",\"firefox\"]},\"applicationId\":{\"type\":\"string\",\"pattern\":\"[a-f0-9]{64}\"},\"fingerprint\":{\"type\":\"string\",\"pattern\":\"[a-f0-9]{64}\"}},\"required\":[\"site\",\"query\",\"browser\"],\"additionalProperties\":false}", "{\"site\":\"string\",\"browser\":\"string\",\"applicationId\":\"string\",\"launchPid\":\"integer\"}");
        add("video_control", "Browser", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"seek_forward\",\"seek_back\",\"fullscreen\",\"captions\",\"speed_up\",\"speed_down\",\"pip\",\"next_video\"]},\"tabId\":{\"type\":\"string\",\"pattern\":\"[0-9a-f-]{36}\"}},\"required\":[\"action\",\"tabId\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"sent\":\"boolean\"}");
        add("personal_tab", "Browser", "{\"type\":\"object\",\"properties\":{\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"chrome\",\"edge\"]},\"action\":{\"type\":\"string\",\"enum\":[\"list\",\"audible\",\"new_tab\",\"restore\",\"back\",\"forward\",\"reload\",\"scroll_up\",\"scroll_down\",\"read\",\"summarize\",\"translate_vi\",\"translate_en\",\"pause\",\"resume\",\"seek_forward\",\"seek_back\",\"fullscreen\",\"captions\",\"speed_up\",\"speed_down\",\"pip\",\"next_video\",\"louder\",\"quieter\",\"focus\",\"close\",\"pin\",\"unpin\",\"mute\",\"unmute\",\"find\",\"link\",\"channel\",\"video_title\",\"playlist_item\",\"focus_playing\",\"focus_playing_youtube\",\"known_site\",\"open_history\",\"open_downloads\",\"open_bookmarks\",\"open_settings\",\"restore_last\",\"result_index\",\"result_title\",\"result_channel\",\"result_random\",\"seek_forward_30\",\"seek_back_30\"]},\"query\":{\"type\":\"string\",\"maxLength\":100}},\"required\":[\"browser\",\"action\"],\"additionalProperties\":false}", "{\"browser\":\"string\",\"action\":\"string\",\"state\":\"string\"}");
        add("tab_titles", "Browser", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"titles\":\"array\"}");
        add("media_now_playing", "Windows", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"title\":\"string\",\"artist\":\"string\"}");
        add("display_control", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"brightness\",\"dark\",\"light\",\"display_off\",\"open_settings\",\"night_light_settings\",\"wifi_settings\",\"bluetooth_settings\",\"printer_settings\",\"energy_settings\"]},\"delta\":{\"type\":\"integer\",\"minimum\":-100,\"maximum\":100}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"verified\":\"boolean\",\"detail\":\"string\",\"percent\":\"nullableInteger\"}");
        add("close_application", "Applications", "{\"type\":\"object\",\"properties\":{\"applicationId\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"},\"fingerprint\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"}},\"required\":[\"applicationId\",\"fingerprint\"],\"additionalProperties\":false}", "{\"closed\":\"boolean\",\"waitingForUser\":\"boolean\",\"windows\":\"integer\",\"app\":\"string\"}");
        add("browser_snapshot", "Browser", "{\"type\":\"object\",\"properties\":{\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"chrome\",\"edge\"]}},\"required\":[\"browser\"],\"additionalProperties\":false}", "{\"browser\":\"string\",\"status\":\"string\",\"snapshotId\":\"string\",\"documentId\":\"string\",\"urlHost\":\"string\",\"title\":\"string\",\"refs\":\"array\",\"truncated\":\"boolean\",\"reason\":\"nullableString\"}");
        add("browser_click", "Browser", "{\"type\":\"object\",\"properties\":{\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"chrome\",\"edge\"]},\"snapshot_id\":{\"type\":\"string\",\"maxLength\":64,\"pattern\":\"^[A-Za-z0-9_-]{8,64}$\"},\"ref\":{\"type\":\"string\",\"maxLength\":16,\"pattern\":\"^e[1-9][0-9]?$\"}},\"required\":[\"browser\",\"snapshot_id\",\"ref\"],\"additionalProperties\":false}", "{\"browser\":\"string\",\"status\":\"string\",\"snapshotId\":\"string\",\"documentId\":\"string\",\"ref\":\"string\",\"navigated\":\"boolean\",\"reason\":\"nullableString\"}");
        add("browser_type", "Browser", "{\"type\":\"object\",\"properties\":{\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"chrome\",\"edge\"]},\"snapshot_id\":{\"type\":\"string\",\"maxLength\":64,\"pattern\":\"^[A-Za-z0-9_-]{8,64}$\"},\"ref\":{\"type\":\"string\",\"maxLength\":16,\"pattern\":\"^e[1-9][0-9]?$\"},\"text\":{\"type\":\"string\",\"maxLength\":200}},\"required\":[\"browser\",\"snapshot_id\",\"ref\",\"text\"],\"additionalProperties\":false}", "{\"browser\":\"string\",\"status\":\"string\",\"snapshotId\":\"string\",\"documentId\":\"string\",\"ref\":\"string\",\"length\":\"integer\",\"reason\":\"nullableString\"}");
        add("browser_media", "Browser", "{\"type\":\"object\",\"properties\":{\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"chrome\",\"edge\"]},\"snapshot_id\":{\"type\":\"string\",\"maxLength\":64,\"pattern\":\"^[A-Za-z0-9_-]{8,64}$\"},\"ref\":{\"type\":\"string\",\"maxLength\":16,\"pattern\":\"^e[1-9][0-9]?$\"},\"action\":{\"type\":\"string\",\"enum\":[\"mute\",\"unmute\"]}},\"required\":[\"browser\",\"snapshot_id\",\"ref\",\"action\"],\"additionalProperties\":false}", "{\"browser\":\"string\",\"status\":\"string\",\"snapshotId\":\"string\",\"documentId\":\"string\",\"ref\":\"string\",\"action\":\"string\",\"muted\":\"boolean\",\"changed\":\"boolean\",\"reason\":\"nullableString\"}");
        add("browser_scroll", "Browser", "{\"type\":\"object\",\"properties\":{\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"chrome\",\"edge\"]},\"direction\":{\"type\":\"string\",\"enum\":[\"up\",\"down\",\"top\",\"bottom\"]}},\"required\":[\"browser\",\"direction\"],\"additionalProperties\":false}", "{\"browser\":\"string\",\"status\":\"string\",\"documentId\":\"string\",\"direction\":\"string\",\"scrolled\":\"boolean\",\"reason\":\"nullableString\"}");
        add("web_search", "Browser", "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\",\"maxLength\":160},\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":5}},\"required\":[\"query\",\"limit\"],\"additionalProperties\":false}", "{\"query\":\"string\",\"retrievedAt\":\"string\",\"provider\":\"string\",\"results\":\"array\",\"truncated\":\"boolean\"}");
        add("uia_snapshot", "Windows", "{\"type\":\"object\",\"properties\":{\"app\":{\"type\":\"string\",\"maxLength\":60},\"read_after_link\":{\"type\":\"string\",\"pattern\":\"^ww_[0-9a-f]{32}[.]uia_[0-9a-f]{16}$\",\"maxLength\":56},\"citation_for\":{\"type\":\"string\",\"maxLength\":96},\"offset\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":1000000},\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":4096}},\"required\":[\"app\"],\"additionalProperties\":false}", "{\"status\":\"string\",\"bindingId\":\"string\",\"snapshotId\":\"string\",\"app\":\"string\",\"title\":\"string\",\"refs\":\"array\",\"candidates\":\"array\",\"truncated\":\"boolean\",\"reason\":\"nullableString\"}");
        add("uia_invoke", "Windows", "{\"type\":\"object\",\"properties\":{\"binding_id\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^win_[0-9a-f]{16}$\"},\"snapshot_id\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^uia_[0-9a-f]{16}$\"},\"ref\":{\"type\":\"string\",\"maxLength\":8,\"pattern\":\"^u[1-9][0-9]{0,5}$\"},\"pattern\":{\"type\":\"string\",\"enum\":[\"invoke\",\"select\",\"toggle\",\"value\",\"scroll\"]}},\"required\":[\"binding_id\",\"snapshot_id\",\"ref\",\"pattern\"],\"additionalProperties\":false}", "{\"status\":\"string\",\"bindingId\":\"string\",\"snapshotId\":\"string\",\"ref\":\"string\",\"pattern\":\"string\",\"applied\":\"boolean\",\"reason\":\"nullableString\"}");
        add("window_vision_read", "Windows", "{\"type\":\"object\",\"properties\":{\"app\":{\"type\":\"string\",\"maxLength\":60},\"question\":{\"type\":\"string\",\"maxLength\":300},\"observe_ms\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":5000},\"payload_ref\":{\"type\":\"string\",\"maxLength\":40,\"pattern\":\"^pl_[0-9a-f]{32}$\"},\"execution_mode\":{\"type\":\"string\",\"enum\":[\"GUIDE\",\"BACKGROUND\",\"DRIVE\"]}},\"required\":[\"app\",\"question\"],\"additionalProperties\":false}", "{\"status\":\"string\",\"payloadRef\":\"string\",\"sha256\":\"string\",\"sizeBytes\":\"integer\",\"width\":\"integer\",\"height\":\"integer\",\"app\":\"string\",\"title\":\"string\",\"candidates\":\"array\",\"reason\":\"nullableString\"}");
        add("window_input_action", "Windows", "{\"type\":\"object\",\"properties\":{\"binding_id\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^win_[0-9a-f]{16}$\"},\"snapshot_id\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^uia_[0-9a-f]{16}$\"},\"ref\":{\"type\":\"string\",\"maxLength\":8,\"pattern\":\"^u[1-9][0-9]{0,5}$\"},\"action\":{\"type\":\"string\",\"enum\":[\"click\",\"double_click\",\"right_click\",\"hover\",\"type\",\"type_and_submit\",\"hotkey\",\"scroll\",\"drag\"]},\"effect_class\":{\"type\":\"string\",\"enum\":[\"LOCAL_UI\",\"SUBMIT_OR_WRITE\"]},\"text\":{\"type\":\"string\",\"maxLength\":262144},\"permit_id\":{\"type\":\"string\",\"maxLength\":36,\"pattern\":\"^inp_[0-9a-f]{32}$\"},\"execution_mode\":{\"type\":\"string\",\"enum\":[\"GUIDE\",\"BACKGROUND\",\"DRIVE\"]},\"input_policy\":{\"type\":\"string\",\"enum\":[\"ROUTINE\",\"REVIEW\"]},\"link_kind\":{\"type\":\"string\",\"enum\":[\"PUBLIC_READING\",\"RESTRICTED\",\"SENSITIVE\",\"UNKNOWN\"]},\"link_policy\":{\"type\":\"string\",\"enum\":[\"PUBLIC_READING\",\"SEARCH_RESULT\",\"HOST_ONLY\",\"SENSITIVE\",\"UNKNOWN\"]},\"editor_guard\":{\"type\":\"string\",\"enum\":[\"FOCUS\",\"DOCUMENT\",\"FOCUS_DOCUMENT\"]},\"chain_from\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^(FIRST|uia_[0-9a-f]{16})$\"},\"retry_of\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^uia_[0-9a-f]{16}$\"},\"expected_host_hash\":{\"type\":\"string\",\"maxLength\":64,\"pattern\":\"^[a-f0-9]{64}$\"},\"range_target\":{\"type\":\"string\",\"maxLength\":48},\"expected_direction\":{\"type\":\"string\",\"enum\":[\"increase\",\"decrease\"]},\"x\":{\"type\":\"integer\",\"minimum\":-1000000,\"maximum\":1000000},\"y\":{\"type\":\"integer\",\"minimum\":-1000000,\"maximum\":1000000},\"x2\":{\"type\":\"integer\",\"minimum\":-1000000,\"maximum\":1000000},\"y2\":{\"type\":\"integer\",\"minimum\":-1000000,\"maximum\":1000000},\"steps\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":10000},\"consequence\":{\"type\":\"string\",\"enum\":[\"NONE\",\"DESTRUCTIVE\",\"FINANCIAL\",\"EXTERNAL_DISCLOSURE\",\"SENSITIVE_TRANSFER\",\"DANGEROUS_SYSTEM\"]}},\"required\":[\"binding_id\",\"snapshot_id\",\"ref\",\"action\",\"effect_class\",\"text\"],\"additionalProperties\":false}", "{\"status\":\"string\",\"bindingId\":\"string\",\"snapshotId\":\"string\",\"ref\":\"string\",\"action\":\"string\",\"effectClass\":\"string\",\"effectOccurred\":\"string\",\"verification\":\"string\",\"reason\":\"nullableString\"}");
        add("screen_annotate", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"show\",\"clear\"]},\"binding_id\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^win_[0-9a-f]{16}$\"},\"snapshot_id\":{\"type\":\"string\",\"maxLength\":24,\"pattern\":\"^uia_[0-9a-f]{16}$\"},\"ref\":{\"type\":\"string\",\"maxLength\":8,\"pattern\":\"^(?:window|u[1-9][0-9]{0,5})$\"},\"style\":{\"type\":\"string\",\"enum\":[\"box\",\"arrow\",\"callout\",\"comment\",\"circle\",\"underline\"]},\"color\":{\"type\":\"string\",\"enum\":[\"cyan\",\"amber\",\"emerald\",\"rose\"]},\"label\":{\"type\":\"string\",\"maxLength\":120},\"step\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":9},\"duration_seconds\":{\"type\":\"integer\",\"minimum\":2,\"maximum\":30}},\"required\":[\"action\",\"binding_id\",\"snapshot_id\",\"ref\",\"style\",\"color\",\"label\",\"step\",\"duration_seconds\"],\"additionalProperties\":false}", "{\"status\":\"string\",\"action\":\"string\",\"bindingId\":\"string\",\"snapshotId\":\"string\",\"ref\":\"string\",\"style\":\"string\",\"color\":\"string\",\"step\":\"integer\",\"durationSeconds\":\"integer\",\"visible\":\"boolean\",\"reason\":\"nullableString\"}");
    }

    public static final String WINDOW_INPUT_ACTION = "window_input_action";
    public static final String SCREEN_ANNOTATE = "screen_annotate";
    public static final java.util.UUID OVERLAY_REVOKE_REQUEST_ID = java.util.UUID.fromString("00000000-0000-0000-0000-000000000710");
    public static final java.util.UUID POINTER_CLEAR_REQUEST_ID = java.util.UUID.fromString("00000000-0000-0000-0000-000000000711");
    public static final Set<String> BROWSER_PRIMITIVES = Set.of("browser_snapshot", "browser_click", "browser_type", "browser_scroll", "browser_media");
    public static final Set<String> UIA_TOOLS = Set.of("uia_snapshot", "uia_invoke");
    public static final Set<String> NATIVE_LOOP_ONLY = Set.of("surface_snapshot", "surface_pointer", "file_preview", "browser_snapshot", "browser_click", "browser_type", "browser_scroll", "browser_media", "web_search", "uia_snapshot", "uia_invoke", "window_vision_read", "window_input_action", "screen_annotate");
    public static final int MAX_BROWSER_SNAPSHOT_BYTES = 3584;
    public static final int MAX_WEB_SEARCH_BYTES = 3584;
    public static final int MAX_UIA_SNAPSHOT_BYTES = 131072;
    public static final int MAX_UIA_TEXTS = 24;
    public static final int MAX_UIA_TEXT_CHARS = 240;

    /** Read-only or low-impact window/media tools that the Owner may leave trusted. */
    public static final java.util.Set<String> WINDOW_TOOLS =
            java.util.Set.of("list_open_windows", "focus_window", "media_control", "lock_screen");

    public static final Set<String> WEB_COMMANDS = Set.of("site_search", "video_control", "tab_titles", "media_now_playing", "personal_tab");

    public static final Set<String> MACHINE_COMMANDS = Set.of("system_info", "network_info", "file_control");
    private static final Set<String> DOCUMENT_EXTENSIONS = Set.of("pdf", "png", "jpg", "jpeg", "docx", "xlsx", "pptx");

    public static boolean temporaryResult(String code, JsonNode arguments) {
        String action = arguments.path("action").asText();
        return switch (code) {
            case "tab_titles" -> true;
            case "system_info" -> "top_cpu".equals(action);
            case "network_info" -> !"online".equals(action);
            case "file_control" -> "recent_download".equals(action);
            default -> false;
        };
    }

    public static boolean documentAllowed(String path) {
        if (path == null) return false;
        int dot = path.lastIndexOf('.');
        return dot >= 0 && DOCUMENT_EXTENSIONS.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    public static boolean personalQuery(String action) {
        return Set.of("focus","close","pin","unpin","mute","unmute","find","link","channel","video_title","playlist_item","known_site","result_index","result_title","result_channel").contains(action);
    }

    public static boolean personalPlayback(String action) {
        return Set.of("resume","next_video","video_title","playlist_item","result_index","result_title","result_channel","result_random").contains(action);
    }

    public static boolean windowPattern(String action) {
        return Set.of("scroll_up", "scroll_down", "tab_previous", "tab_next").contains(action);
    }

    public static boolean interactiveOnly(String code) {
        return "vision_counter".equals(code) || "window_assist".equals(code) || DESKTOP_CONTROLS.contains(code) || WEB_COMMANDS.contains(code) || MACHINE_COMMANDS.contains(code) || NATIVE_LOOP_ONLY.contains(code);
    }

    public static final Set<String> DESKTOP_CONTROLS = Set.of("window_control", "audio_control", "display_control");

    private ToolCatalog() {}

    private static void add(String code, String category, String schema, String output) {
        try {
            TOOLS.put(code, new Definition(code, category, JSON.readTree(schema), JSON.readTree(output)));
        } catch (java.io.IOException malformed) {
            throw new ExceptionInInitializerError(malformed);
        }
    }

    public static Definition get(String code) { return TOOLS.get(code); }

    public static List<String> capabilities() {
        var codes = new java.util.ArrayList<>(TOOLS.keySet());
        codes.add(ADVANCED_APPLICATIONS);
        codes.add(ApplicationProtocol.CAPABILITY);
        codes.add(SpeechProtocol.CAPABILITY);
        codes.add(BROWSER_TASKS);
        codes.add(BROWSER_MODES);
        codes.add(BROWSER_NAVIGATION);
        codes.add(ApplicationProtocol.BROWSER_CAPABILITY);
        codes.removeIf(code -> browserTask(code) || "nexa_control".equals(code));
        return List.copyOf(codes);
    }

    public static String capability(String code, Map<String, String> arguments) {
        if ("browser_open_in".equals(code) && arguments.containsKey("mode")) {
            if ("normal".equals(arguments.get("mode")) && (videoUrl(arguments.get("url"))
                    || BrowserDestination.channelUrl(arguments.get("url")))) return "youtube_entities";
            return "normal".equals(arguments.get("mode")) && !BrowserDestination.YOUTUBE.equals(arguments.get("url"))
                    ? BROWSER_NAVIGATION : BROWSER_MODES;
        }
        if (browserTask(code)) return BROWSER_TASKS;
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && arguments.containsKey("applicationId")) return ApplicationProtocol.CAPABILITY;
        return ToolProtocol.OPEN_APPLICATION.equals(code) && !ToolProtocol.NOTEPAD.equals(arguments.get("appKey"))
                ? ADVANCED_APPLICATIONS : code;
    }

    public static boolean browserTask(String code) {
        return "browser_open_in".equals(code) || "youtube_find".equals(code) || "youtube_media".equals(code);
    }

    public static boolean videoUrl(String url) {
        return url != null && url.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}");
    }

    public static boolean browserIdentity(String browser, String target, String publisher) {
        if (publisher == null || !browserExecutable(browser, target)) return false;
        String signer = publisher.strip().toLowerCase(Locale.ROOT);
        return switch (browser) {
            case "edge" -> signer.equals("microsoft corporation");
            case "brave" -> signer.equals("brave software, inc.") || signer.equals("brave software inc.");
            case "chrome" -> signer.equals("google llc") || signer.equals("google inc.");
            case "firefox" -> signer.equals("mozilla corporation");
            default -> false;
        };
    }

    public static boolean browserExecutable(String family, String target) {
        if (target == null) return false;
        String path = target.replace('\\', '/').toLowerCase(Locale.ROOT);
        return switch (family) {
            case "edge" -> path.endsWith("/msedge.exe") && !path.contains("/edgewebview/");
            case "brave" -> path.endsWith("/brave.exe");
            case "chrome" -> path.endsWith("/chrome.exe");
            case "firefox" -> path.endsWith("/firefox.exe");
            default -> false;
        };
    }

    public static String browserChannel(String target) {
        String path = target.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (path.matches(".*[/ -](?:sxs|canary)[/ -].*")) return "canary";
        if (path.matches(".*[/ -]beta[/ -].*")) return "beta";
        if (path.matches(".*[/ -](?:dev|nightly)[/ -].*")) return "dev";
        return "stable";
    }

    public static Map<String, String> arguments(String code, JsonNode input) {
        var result=argumentValues(code,input);
        return result!=null && valid(code,result) ? Map.copyOf(result) : null;
    }

    private static Map<String,String> argumentValues(String code, JsonNode input) {
        var definition = get(code);
        if (definition == null || input == null || !input.isObject()) return null;
        var result = new LinkedHashMap<String, String>();
        var properties = definition.inputSchema().path("properties");
        var fields = input.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            var schema = properties.path(entry.getKey());
            if(entry.getValue().isNull()&&properties.has(entry.getKey())){
                boolean required=false;for(var key:definition.inputSchema().path("required"))required|=key.asText().equals(entry.getKey());
                if(!required)continue;
            }
            boolean number = "integer".equals(schema.path("type").asText());
            if (number ? !entry.getValue().isIntegralNumber() : !entry.getValue().isTextual()) return null;
            result.put(entry.getKey(), entry.getValue().asText());
        }
        return result;
    }

    public static boolean valid(String code, Map<String, String> args) {
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && args != null && args.containsKey("applicationId")) {
            return args.size() == 2 && args.get("applicationId").matches("[a-f0-9]{64}")
                    && args.getOrDefault("fingerprint", "").matches("[a-f0-9]{64}");
        }
        var tool = get(code);
        if (tool == null || args == null) return false;
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && (args.size()>2||!args.containsKey("appKey")||(args.containsKey("mode")&&!Set.of("default","isolated_draft").contains(args.get("mode")))
                ||"isolated_draft".equals(args.get("mode"))&&!"vscode".equals(args.get("appKey"))))return false;
        var schema = tool.inputSchema();
        // Only a normal browser launch can use an explicit public HTTP address.
        if ("browser_open_in".equals(code) && !"normal".equals(args.get("mode"))
                && !https(args.getOrDefault("url", ""))) return false;
        if ("youtube_media".equals(code)) {
            if ("seek_to".equals(args.get("action"))) {
                if (!args.containsKey("positionSeconds") || !videoUrl(args.getOrDefault("url",""))) return false;
            } else if (!"0".equals(args.getOrDefault("positionSeconds","0"))) return false;
        }
        if ("youtube_entities".equals(code) && (args.containsKey("view")
                ? !args.containsKey("channel") || args.containsKey("query")
                : !args.containsKey("channel") && !args.containsKey("query"))) return false;
        if ("vision_counter".equals(code) && ("increment".equals(args.get("action")) != args.containsKey("session"))) return false;
        if ("window_assist".equals(code) && ("inspect_surface".equals(args.get("action"))
                == Set.of("Notepad","Word").contains(args.getOrDefault("query","")))) return false;
        if ("personal_tab".equals(code)) {
            String action = args.getOrDefault("action","");
            if (personalQuery(action) != args.containsKey("query")) return false;
            if ("result_index".equals(action) && !args.get("query").matches("[1-9]|[12][0-9]|30")) return false;
            if ("playlist_item".equals(action) && !args.get("query").matches("[1-9][0-9]{0,2}")) return false;
        }
        if (DESKTOP_CONTROLS.contains(code) && !desktopControlArguments(code, args)) return false;
        if ("system_info".equals(code) && ("top_cpu".equals(args.get("action")) != args.containsKey("limit"))) return false;
        if ("file_preview".equals(code) && !validFilePreviewChanges(args.get("changes")))return false;
        if ("file_control".equals(code)) {
            String action = args.getOrDefault("action", "");
            if ("open_document".equals(action) && !documentAllowed(args.get("path"))) return false;
            if ("recent_download".equals(action) && (!"DOWNLOADS".equals(args.get("root")) || args.containsKey("path"))) return false;
        }
        if ("site_search".equals(code) && (args.containsKey("applicationId") != args.containsKey("fingerprint")
                || BrowserDestination.siteSearch(args.get("site"), args.get("query")) == null)) return false;
        if ("browser_type".equals(code) && containsTypeCredential(args.get("text"))) return false;
        if ("web_search".equals(code) && containsTypeCredential(args.get("query"))) return false;
        if ("uia_snapshot".equals(code) && args.containsKey(PendingPublicLink.BIND)
                && (!args.keySet().equals(Set.of("app",PendingPublicLink.BIND))
                    || args.get("app").isBlank() || "DESKTOP_SHELL".equalsIgnoreCase(args.get("app"))
                    || !args.get(PendingPublicLink.BIND).matches("ww_[0-9a-f]{32}[.]uia_[0-9a-f]{16}"))) return false;
        if ("uia_snapshot".equals(code) && (containsTypeCredential(args.get("app"))
                || (args.containsKey("citation_for") && (containsTypeCredential(args.get("citation_for"))
                || args.get("citation_for").length() < 3 || args.get("citation_for").chars().anyMatch(Character::isISOControl)
                || "DESKTOP_SHELL".equalsIgnoreCase(args.get("app")))))) return false;
        if ("window_vision_read".equals(code)
                && (containsTypeCredential(args.get("app")) || containsTypeCredential(args.get("question")))) return false;
        if (SCREEN_ANNOTATE.equals(code) && !validScreenAnnotateArgs(args)) return false;
        return fieldError(code,schema,args)==null;
    }

    /** Same checks as valid(). Error paths use only schema names, never a supplied name or value. */
    public static String windowInputError(JsonNode input) {
        var args=argumentValues(WINDOW_INPUT_ACTION,input);
        return args==null ? "$:catalog_rejected"
                : fieldError(WINDOW_INPUT_ACTION,get(WINDOW_INPUT_ACTION).inputSchema(),args);
    }

    private static String fieldError(String code, JsonNode schema, Map<String,String> args) {
        if (WINDOW_INPUT_ACTION.equals(code)) {
            String error=windowInputArgsError(args);
            if (error!=null) return error;
        }
        for (JsonNode key : schema.path("required")) if (!args.containsKey(key.asText())) return "$."+key.asText()+":required";
        for (var entry : args.entrySet()) {
            if (!schema.path("properties").has(entry.getKey())) return "$:additional_properties";
            if (WINDOW_INPUT_ACTION.equals(code) && "text".equals(entry.getKey())
                    && ((Set.of("click","double_click","right_click","hover").contains(args.get("action"))
                            || ("drag".equals(args.get("action")) && args.containsKey("x") && args.containsKey("x2")))
                        && "".equals(entry.getValue())
                        || Set.of("type","type_and_submit").contains(args.get("action"))&&entry.getValue().length()<=262144)) continue;
            if (SCREEN_ANNOTATE.equals(code) && "".equals(entry.getValue())
                    && screenAnnotateAllowsEmpty(args.get("action"), entry.getKey())) continue;
            if (!validValue(schema.path("properties").path(entry.getKey()), entry.getValue()))
                return "$."+entry.getKey()+":format";
        }
        return null;
    }

    private static boolean screenAnnotateAllowsEmpty(String action, String key) {
        if ("clear".equals(action)) return Set.of("binding_id", "snapshot_id", "ref", "label").contains(key);
        if ("show".equals(action)) return "label".equals(key);
        return false;
    }

    private static boolean validScreenAnnotateArgs(Map<String, String> args) {
        String action = args.get("action");
        String bindingId = args.get("binding_id");
        String snapshotId = args.get("snapshot_id");
        String ref = args.get("ref");
        String style = args.get("style");
        String color = args.get("color");
        String label = args.get("label");
        if (action == null || bindingId == null || snapshotId == null || ref == null
                || style == null || color == null || label == null) return false;
        if ("clear".equals(action)) {
            return bindingId.isEmpty() && snapshotId.isEmpty() && ref.isEmpty() && label.isEmpty();
        }
        if (!"show".equals(action)) return false;
        if (bindingId.isEmpty() || snapshotId.isEmpty() || ref.isEmpty()) return false;
        if (Set.of("callout","comment").contains(style) && label.isBlank()) return false;
        if (!label.isEmpty()) {
            if (label.length() > 120 || label.chars().anyMatch(Character::isISOControl)
                    || sensitive(label) || containsTypeCredential(label)
                    || PAYMENT_CARD_DIGITS.matcher(label).find()
                    || OTP_OR_PIN_INPUT.matcher(label).find()) return false;
        }
        return true;
    }

    private static final java.util.regex.Pattern PAYMENT_CARD_DIGITS = java.util.regex.Pattern.compile("(?:\\d[ -]?){13,19}");
    private static final java.util.regex.Pattern OTP_OR_PIN_INPUT = java.util.regex.Pattern.compile(
            "(?i)\\b(?:otp|cvv|cvc|pin|m[aÃ£]\\s*x[aÃ¡]c\\s*th[uá»±]c|m[aáº­]t\\s*kh[aáº©]u|password|passcode)\\b\\s*[:=\\-]?\\s*[A-Za-z0-9]{3,}");

    private static String windowInputArgsError(Map<String, String> args) {
        String action = args.get("action");
        String text = args.get("text");
        if (action == null) return "$.action:required";
        if (text == null) return "$.text:required";
        if (args.containsKey(SliderTarget.FIELD) && (!Set.of("click","hotkey").contains(action)
                || SliderTarget.parse(args.get(SliderTarget.FIELD))==null
                || java.util.List.of("x","y","x2","y2","steps","chain_from","link_kind","link_policy","expected_direction")
                .stream().anyMatch(args::containsKey))) return "$.range_target:slider_click_or_key";
        if (args.containsKey("editor_guard")) {
            String guard=args.get("editor_guard");
            if (!args.containsKey("permit_id") || args.containsKey("x") || args.containsKey("x2")
                    || args.containsKey("retry_of") || !"DRIVE".equals(args.get("execution_mode"))
                    || !Set.of("FOCUS","DOCUMENT","FOCUS_DOCUMENT").contains(guard)
                    || guard.startsWith("FOCUS") && !Set.of("type","type_and_submit").contains(action)
                    || guard.endsWith("DOCUMENT") && !PublicNavigation.enter(action,text)) return "$.editor_guard:not_applicable";
        }
        if (args.containsKey("chain_from") && (!args.containsKey("permit_id") || args.containsKey("retry_of")
                || !"DRIVE".equals(args.get("execution_mode")) || !"ROUTINE".equals(args.get("input_policy"))
                || !Set.of("click","double_click","scroll","type","hotkey").contains(action)
                || "hotkey".equals(action) && !KeyboardChord.chainNavigation(text)
                || "type".equals(action) && (text.isBlank() || containsTypeCredential(text)
                    || text.codePoints().anyMatch(Character::isISOControl))
                || args.get("chain_from").equals(args.get("snapshot_id")) || args.containsKey("x") || args.containsKey("y")
                || args.containsKey("x2") || args.containsKey("y2"))) return "$.chain_from:not_applicable";
        if (args.containsKey("retry_of") && (!"type".equals(action) || !args.containsKey("permit_id")
                || !"DRIVE".equals(args.get("execution_mode")) || !"ROUTINE".equals(args.get("input_policy"))
                || args.get("retry_of").equals(args.get("snapshot_id")) || args.containsKey("x"))) return "$.retry_of:not_applicable";
        if (args.containsKey("link_kind") || args.containsKey("link_policy")) {
            if (!"click".equals(action) || args.containsKey("x") || args.containsKey("y")
                    || args.containsKey("x2") || args.containsKey("y2")) return args.containsKey("link_kind") ? "$.link_kind:not_applicable" : "$.link_policy:not_applicable";
            if (args.containsKey("link_policy") && (!args.containsKey("expected_host_hash")
                    || !args.containsKey("permit_id") || !BrowserLinkPolicy.SCOPES.contains(args.get("link_policy"))
                    || BrowserLinkPolicy.publicScope(args.get("link_policy")) && !"PUBLIC_READING".equals(args.get("link_kind")))) return "$.link_policy:not_applicable";
        }
        if (args.containsKey("x")!=args.containsKey("y")) return args.containsKey("x") ? "$.y:paired" : "$.x:paired";
        if (args.containsKey("x2")!=args.containsKey("y2")) return args.containsKey("x2") ? "$.y2:paired" : "$.x2:paired";
        return switch (action) {
            case "hover" -> RevealTarget.parse(text) != null ? null : "$.text:hidden_control";
            case "click","double_click","right_click" -> text.isEmpty() ? null : "$.text:empty_string_required";
            case "drag" -> args.containsKey("x")&&args.containsKey("x2")
                    || text.matches("u[1-9][0-9]{0,5}")&&!text.equals(args.get("ref")) ? null : "$.text:destination_ref";
            case "scroll" -> Set.of("up","down","left","right").contains(text) ? null : "$.text:direction";
            case "type","type_and_submit" -> !text.isEmpty()&&text.codePoints().noneMatch(
                    c->c==0||Character.isISOControl(c)&&c!='\n'&&c!='\r'&&c!='\t') ? null : "$.text:invalid_text";
            case "hotkey" -> text.isBlank() ? "$.text:empty_chord" : KeyboardChord.valid(text) ? null : "$.text:chord";
            default -> "$.action:enum";
        };
    }

    private static boolean desktopControlArguments(String code, Map<String, String> args) {
        String action = args.getOrDefault("action", "");
        return switch (code) {
            case "window_control" -> windowPattern(action)
                    ? args.size()==2 && ("Notepad".equalsIgnoreCase(args.get("query")) || "Word".equalsIgnoreCase(args.get("query")))
                    : Set.of("minimize_all", "previous").contains(action)
                    ? args.size() == 1
                    : args.size() == 1 || args.size() == 2 && args.containsKey("query");
            case "audio_control" -> switch (action) {
                case "set_output" -> args.keySet().equals(Set.of("action", "query"));
                case "app_volume" -> args.keySet().equals(Set.of("action", "query", "percent"));
                default -> args.size() == 1;
            };
            case "display_control" -> "brightness".equals(action)
                    ? args.keySet().equals(Set.of("action", "delta")) && !args.get("delta").matches("-?0+")
                    : args.size() == 1;
            default -> false;
        };
    }

    private static boolean validValue(JsonNode schema, String value) {
        if (value == null || value.isBlank() || value.chars().anyMatch(Character::isISOControl)
                || sensitive(value)) return false;
        if ("integer".equals(schema.path("type").asText())) {
            int digits = Math.max(3, Math.max(Long.toString(Math.abs((long)schema.path("minimum").asInt())).length(),
                    Long.toString(Math.abs((long)schema.path("maximum").asInt())).length()));
            if (!value.matches("-?[0-9]{1," + digits + "}")) return false;
            long number = Long.parseLong(value);
            return number >= schema.path("minimum").asInt() && number <= schema.path("maximum").asInt();
        }
        if (!"string".equals(schema.path("type").asText()) || value.length() > schema.path("maxLength").asInt(100)) {
            return false;
        }
        if (schema.has("enum")) {
            for (JsonNode option : schema.get("enum")) if (value.equals(option.asText())) return true;
            return false;
        }
        if (schema.has("pattern") && !value.matches(schema.get("pattern").asText())) return false;
        return switch (schema.path("format").asText()) {
            case "windows-name" -> safeName(value);
            case "relative-path" -> safePath(value);
            case "local-absolute-path" -> localAbsolutePath(value);
            case "public-https" -> https(value);
            case "public-browser-url" -> BrowserDestination.open(value);
            default -> true;
        };
    }

    public static boolean validFilePreviewChanges(String text) {
        try{if(text==null||text.length()>800)return false;var list=JSON.readTree(text);if(!list.isArray()||list.isEmpty()||list.size()>3)return false;
            var sources=new java.util.HashSet<String>();var destinations=new java.util.HashSet<String>();
            for(var e:list){String op=e.path("operation").asText(),path=e.path("path").asText();boolean rename=op.equals("rename");
                if(!e.isObject()||!Set.of("rename","delete").contains(op)||!e.path("path").isTextual()||path.length()>100||!safePath(path)||!sources.add(path.replace('\\','/').toLowerCase(Locale.ROOT)))return false;
                if(!exactAllowedKeys(e,rename?Set.of("operation","path","to"):Set.of("operation","path"),rename?Set.of("operation","path","to"):Set.of("operation","path")))return false;
                if(rename){String to=e.path("to").asText();if(!e.path("to").isTextual()||to.length()>100||!safePath(to)||to.equalsIgnoreCase(path)||!destinations.add(to.replace('\\','/').toLowerCase(Locale.ROOT)))return false;}
            }return true;
        }catch(Exception invalid){return false;}
    }
    public static String filePreviewHash(String root,JsonNode entries) {
        try{var data=JSON.createObjectNode().put("root",root);var normalized=data.putArray("entries");for(var e:entries){var n=normalized.addObject();for(String key:List.of("operation","path","to","sha256","sizeBytes","modifiedAt","collision"))n.set(key,e.path(key));}return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(data)));}
        catch(Exception failure){throw new IllegalArgumentException("Invalid preview",failure);}
    }
    private static boolean validFilePreviewOutput(JsonNode value) {
        try{if(value==null||!exactAllowedKeys(value,Set.of("status","root","manifestHash","entries","applied","executionAvailable"),Set.of("status","root","manifestHash","entries","applied","executionAvailable"))
                ||!value.path("status").asText().equals("PREVIEW_ONLY")||!value.path("applied").isBoolean()||value.path("applied").asBoolean()||!value.path("executionAvailable").isBoolean()||value.path("executionAvailable").asBoolean())return false;
            String root=value.path("root").asText();if(!root.matches("DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}"))return false;var entries=value.path("entries");if(!entries.isArray()||entries.isEmpty()||entries.size()>3||JSON.writeValueAsBytes(value).length>3000)return false;
            for(var e:entries){if(!e.isObject()||java.util.stream.Stream.of("operation","path","to","sha256","modifiedAt").anyMatch(k->!e.path(k).isTextual()))return false;if(!exactAllowedKeys(e,Set.of("operation","path","to","sha256","sizeBytes","modifiedAt","collision"),Set.of("operation","path","to","sha256","sizeBytes","modifiedAt","collision"))||!Set.of("rename","delete").contains(e.path("operation").asText())||!safePath(e.path("path").asText())||!e.path("sha256").asText().matches("[a-f0-9]{64}")||!e.path("sizeBytes").isIntegralNumber()||e.path("sizeBytes").asLong(-1)<0||e.path("sizeBytes").asLong()>1048576||!e.path("collision").isBoolean())return false;
                if(e.path("operation").asText().equals("rename")?!safePath(e.path("to").asText()):!e.path("to").asText().isEmpty())return false;
                java.time.Instant.parse(e.path("modifiedAt").asText());
            }
            return filePreviewHash(root,entries).equals(value.path("manifestHash").asText());
        }catch(Exception invalid){return false;}
    }

    public static boolean safeName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return name.length() <= 100 && !name.isBlank() && !name.startsWith(".") && !name.endsWith(".")
                && name.equals(name.strip()) && !name.matches(".*[<>:\"/\\\\|?*\\p{Cntrl}].*")
                && !RESERVED.matcher(name).matches()
                && !lower.matches("(credential[s]?|secret[s]?|password[s]?|browser profiles?|id_rsa|id_ed25519)([. _-].*)?")
                && !lower.matches(".*\\.(pem|pfx|p12|kdbx|key|dpapi|lnk|url)$");
    }

    public static boolean localAbsolutePath(String value) {
        return value != null && value.length() <= 240 && value.length() > 3
                && value.substring(0, 3).matches("[A-Za-z]:[/\\\\]") && safePath(value.substring(3));
    }

    private static boolean safePath(String path) {
        if (path.length() > 240) return false;
        for (String name : path.split("[/\\\\]", -1)) if (!safeName(name)) return false;
        return true;
    }

    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)\\b(?:bearer\\s+\\S+|sk-[a-z0-9._-]{8,}|(?:password|token|credential|api[_ -]?key)\\s*[:=]\\s*\\S+)");
    private static final Pattern TYPE_CREDENTIAL = Pattern.compile(
            "(?i)(?:\\b(?:gsk_[a-z0-9_-]{16,}|gh[pousr]_[a-z0-9]{20,}|akia[0-9a-z]{16})|"
            + "-----BEGIN [A-Z ]*PRIVATE KEY-----|"
            + "\\b(?:mật\\s*khẩu|mat\\s*khau|passcode|secret|otp|cvv|pin)\\s*[:=]\\s*\\S+|"
            + "\\b(?:\\d{4}[ -]?){3}\\d{4}\\b)");
    private static final Pattern SNAPSHOT_ID = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final Pattern DOCUMENT_ID = Pattern.compile("^[A-Za-z0-9_-]{8,128}$");
    private static final Pattern REF_ID = Pattern.compile("^e[1-9][0-9]?$");
    private static final Pattern REASON_CODE = Pattern.compile("^[A-Z0-9_]{1,48}$");
    private static final Set<String> REF_KINDS = Set.of("link", "btn", "input", "select", "check", "radio", "tab", "item", "media");
    private static final Pattern UIA_BINDING_ID = Pattern.compile("^win_[0-9a-f]{16}$");
    private static final Pattern UIA_SNAPSHOT_ID = Pattern.compile("^uia_[0-9a-f]{16}$");
    private static final Pattern UIA_REF_ID = Pattern.compile("^u[1-9][0-9]{0,5}$");
    private static final Set<String> UIA_KINDS = Set.of("button", "tab", "checkbox", "menuitem", "listitem", "treeitem", "radio", "link", "edit", "combo", "document", "slider");
    private static final Set<String> UIA_PATTERNS = Set.of("invoke", "select", "toggle", "value", "scroll");

    public static boolean sensitive(String value) { return SENSITIVE.matcher(value).find(); }

    public static boolean containsTypeCredential(String value) {
        return value == null || sensitive(value) || TYPE_CREDENTIAL.matcher(value).find();
    }

    /** Masks secret-looking text so that useful output is not rejected as a whole by {@link #validOutput}. */
    public static String redact(String value) { return SENSITIVE.matcher(value).replaceAll("[đã ẩn]"); }

    public static String shortPrivateLabel(String value) { return privateText(value, 60); }

    public static String privateText(String value, int max) {
        String clean = redact(value.replaceAll("[\\p{Cc}\\p{Cf}]", " "))
                .replaceAll("(?i)\\b(?:https?://|file:/)\\S+|\\b[A-Za-z0-9_-]{32,}\\b", "[đã ẩn]").strip();
        int end = Math.min(max, clean.length());
        if (end > 0 && Character.isHighSurrogate(clean.charAt(end - 1))) end--;
        return clean.substring(0, end).stripTrailing();
    }

    public static String processLabel(String destination) {
        int slash = Math.max(destination.lastIndexOf('/'), destination.lastIndexOf('\\'));
        return shortPrivateLabel(destination.substring(slash + 1)).replaceAll("[^\\p{L}\\p{N} ._\\-\\[\\]]", "").strip();
    }

    public static String wifiLabel(String ssid) {
        return shortPrivateLabel(ssid.replaceAll("(?i)\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b", "[đã ẩn]"));
    }

    public static boolean privateIpv4(String address) {
        if (address == null || !address.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}")) return false;
        var numbers = java.util.Arrays.stream(address.split("\\.")).mapToInt(Integer::parseInt).toArray();
        if (java.util.Arrays.stream(numbers).anyMatch(n -> n > 255)) return false;
        return numbers[0] == 10 || numbers[0] == 172 && numbers[1] >= 16 && numbers[1] <= 31
                || numbers[0] == 192 && numbers[1] == 168;
    }

    public static boolean https(String value) {
        return webAddress(value, "https", 443);
    }

    static boolean webAddress(String value, String scheme, int port) {
        if (value == null) return false;
        try {
            var uri = URI.create(value);
            String host = uri.getHost();
            return scheme.equalsIgnoreCase(uri.getScheme()) && host != null && host.contains(".")
                    && !host.endsWith(".") && host.matches("(?i)[a-z0-9.-]+")
                    && !host.matches("[0-9.]+") && !host.equalsIgnoreCase("localhost")
                    && !host.toLowerCase(Locale.ROOT).matches(".*\\.(localhost|local|internal|onion|home|lan|test|invalid)")
                    && uri.getRawUserInfo() == null && !sensitive(value)
                    && (uri.getPort() == -1 || uri.getPort() == port);
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private static final Set<String> MEDIA_STATES = Set.of("Playing", "Paused", "Stopped", "Opened", "Closed", "Changing", "Unknown", "None");

    public static boolean verifiedMediaResult(JsonNode output, JsonNode arguments) {
        return validOutput("media_control", output) && output.path("verified").asBoolean()
                && output.path("action").asText().equals(arguments.path("action").asText());
    }

    public static boolean validManagedMediaResult(JsonNode output,JsonNode args) {
        if(!validOutput("youtube_media",output)||args==null||!args.path("tabId").asText().equals(output.path("tabId").asText())
                ||!args.path("url").asText().equals(output.path("url").asText()))return false;
        if ("seek_to".equals(args.path("action").asText())) {
            var target=args.path("positionSeconds");
            return target.isInt() && target.asInt()>=0 && target.asInt()<=86400
                && "SEEKED_TO".equals(output.path("state").asText())
                && Math.abs(output.path("positionMs").asLong()-1000L*target.asInt())<=1000;
        }
        String expected=switch(args.path("action").asText()) {
            case "play" -> "PLAYING_VERIFIED";case "resume" -> "RESUMED_VERIFIED";case "pause" -> "PAUSED_VERIFIED";
            case "mute" -> "MUTED";case "unmute" -> "UNMUTED";case "seek_forward_30" -> "SEEKED_FORWARD";case "seek_back_30" -> "SEEKED_BACK";default -> "";
        };
        int progress=output.path("advancedMs").asInt();
        return (!output.has("muted")||!Set.of("mute","unmute").contains(args.path("action").asText())||output.path("muted").asBoolean()==args.path("action").asText().equals("mute"))
            &&(!output.has("paused")||!Set.of("play","resume","pause").contains(args.path("action").asText())||output.path("paused").asBoolean()==args.path("action").asText().equals("pause"))
            &&expected.equals(output.path("state").asText())&&(!Set.of("play","resume").contains(args.path("action").asText())||progress>=200)
            &&(!args.path("action").asText().startsWith("seek_")||(progress>=250&&progress<=30001));
    }
    public static boolean validOutput(String code, JsonNode output) {
        if (SurfacePointerProtocol.TOOLS.contains(code)) return SurfacePointerProtocol.validOutput(code,output);
        if ("media_control".equals(code)) {
            if (output == null || !output.isObject() || !output.path("action").isTextual()
                    || !output.path("sent").isBoolean()
                    || !Set.of("play_pause", "next", "previous", "stop", "pause", "resume").contains(output.path("action").asText())) return false;
            if (output.size() == 2) return true; // Older/key-only Agent receipts never prove playback state.
            if (output.size() != 4 || !output.path("verified").isBoolean() || !output.path("playbackStatus").isTextual()
                    || !MEDIA_STATES.contains(output.path("playbackStatus").asText())) return false;
            String action = output.path("action").asText(), state = output.path("playbackStatus").asText();
            if (!Set.of("pause", "resume", "stop").contains(action)) return false;
            return !output.path("verified").asBoolean() || switch (action) {
                case "pause" -> state.equals("Paused");
                case "resume" -> state.equals("Playing");
                case "stop" -> Set.of("Stopped", "Paused").contains(state);
                default -> false;
            };
        }
        if ("file_preview".equals(code))return validFilePreviewOutput(output);
        if ("read_text_file".equals(code) && output!=null && output.has("dataTruncated")) {
            if(!output.path("dataTruncated").isBoolean())return false;
            var legacy=((com.fasterxml.jackson.databind.node.ObjectNode)output).deepCopy();legacy.remove("dataTruncated");return validOutput(code,legacy);
        }
        if ("media_now_playing".equals(code) && output != null && output.has("playbackStatus")) {
            if (!output.path("playbackStatus").isTextual() || !MEDIA_STATES.contains(output.path("playbackStatus").asText())) return false;
            var legacy = ((com.fasterxml.jackson.databind.node.ObjectNode) output).deepCopy();
            legacy.remove("playbackStatus");
            return validOutput(code, legacy);
        }
        if (BROWSER_PRIMITIVES.contains(code)) return validBrowserPrimitiveOutput(code, output);
        if ("web_search".equals(code)) return validWebSearchOutput(output);
        if (UIA_TOOLS.contains(code)) return validUiaOutput(code, output);
        if ("window_vision_read".equals(code)) return validWindowVisionOutput(output);
        if (WINDOW_INPUT_ACTION.equals(code)) return validWindowInputOutput(output);
        if (SCREEN_ANNOTATE.equals(code)) return validScreenAnnotateOutput(output);
        if ("vision_counter".equals(code) && (output == null || !output.path("count").isInt()
                || output.path("count").asInt()<0 || output.path("count").asInt()>1)) return false;
        if ("window_assist".equals(code)) {
            if (output==null || !output.isObject()) return false;
            for (String key : List.of("buttons","inputs","documents","tabs")) {
                JsonNode value=output.path(key);
                if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt()<0 || value.asInt()>999) return false;
            }
            if (output.path("focused").asBoolean() && output.path("documents").asInt()!=1) return false;
        }
        if ("personal_tab".equals(code)) {
            if (output == null || !output.isObject()) return false;
            var fields = get(code).inputSchema().path("properties");
            if (output.path("action").asText().startsWith("focus_playing") && !"verified".equals(output.path("state").asText())) return false;
            if (!validValue(fields.path("action"), output.path("action").asText())
                    || !validValue(fields.path("browser"),output.path("browser").asText())
                    || !Set.of("sent","verified","local").contains(output.path("state").asText())) return false;
        }
        if (MACHINE_COMMANDS.contains(code) && (output == null
                || !validValue(get(code).inputSchema().path("properties").path("action"), output.path("action").asText()))) return false;
        if ("network_info".equals(code) && output.path("ssid").isTextual()
                && !output.path("ssid").asText().equals(wifiLabel(output.path("ssid").asText()))) return false;
        if ("file_control".equals(code) && output.path("fileName").isTextual()
                && (!safeName(output.path("fileName").asText())
                    || !output.path("fileName").asText().equals(shortPrivateLabel(output.path("fileName").asText())))) return false;
        if ("youtube_media".equals(code)) {
            if(output==null||!output.isObject()||!exactAllowedKeys(output,Set.of("tabId","state","url","advancedMs"),Set.of("tabId","state","url","advancedMs","changed","muted","paused","positionMs")))return false;
            if ("SEEKED_TO".equals(output.path("state").asText())) {
                if (!output.path("positionMs").isInt() || output.path("positionMs").asInt()<0) return false;
            } else if (output.has("positionMs")) return false;
            return output.path("tabId").isTextual()&&output.path("tabId").asText().matches("^[0-9a-f-]{36}$")&&videoUrl(output.path("url").asText())
                &&Set.of("PLAYING_VERIFIED","RESUMED_VERIFIED","PAUSED_VERIFIED","MUTED","UNMUTED","SEEKED_FORWARD","SEEKED_BACK","SEEKED_TO").contains(output.path("state").asText())
                &&output.path("advancedMs").isInt()&&output.path("advancedMs").asInt()>=0&&(!output.has("changed")||output.path("changed").isBoolean())
                &&(!output.has("muted")||output.path("muted").isBoolean())&&(!output.has("paused")||output.path("paused").isBoolean());
        }
        if ("youtube_entities".equals(code)) return IntelligenceEvidence.youtube(output);
        if ("get_process_memory".equals(code)) return IntelligenceEvidence.processes(output);
        if (output != null && output.isObject()
                && ("get_battery_information".equals(code) || "get_system_metrics".equals(code))) {
            if (!IntelligenceEvidence.system(code, output)) return false;
            var legacy = (com.fasterxml.jackson.databind.node.ObjectNode) output.deepCopy();
            legacy.remove(java.util.List.of("sampledAt", "acConnected"));
            output = legacy;
        }
        if ("browser_open_in".equals(code) && output!=null && "brave".equals(output.path("browser").asText())
                && Set.of("CURRENT","SELECTED","OPENED").contains(output.path("navigationReceipt").asText()))
            return output.size()==4 && output.path("applicationId").asText().matches("[a-f0-9]{64}")
                    && Set.of(BrowserDestination.MESSAGES,BrowserDestination.YOUTUBE).contains(output.path("url").asText());
        if (Set.of("browser_open_in", "site_search").contains(code) && output != null && output.has("navigationReceipt")) {
            return output.isObject() && output.size() == 4
                    && "extension".equals(output.path("navigationReceipt").asText())
                    && Set.of("brave", "edge", "chrome").contains(output.path("browser").asText())
                    && output.path("applicationId").asText().matches("[a-f0-9]{64}")
                    && ("site_search".equals(code) ? "youtube".equals(output.path("site").asText())
                        : BrowserDestination.ownedYouTubeNavigation(output.path("url").asText())
                          && !sensitive(output.path("url").asText()));
        }
        if ("browser_open_in".equals(code) && output != null && output.has("launchPid")) {
            return output.size() == 4 && output.path("launchPid").isIntegralNumber()
                    && output.path("launchPid").asLong() > 0 && output.path("browser").isTextual()
                    && output.path("applicationId").asText().matches("[a-f0-9]{64}")
                    && BrowserDestination.open(output.path("url").asText()) && !sensitive(output.path("url").asText());
        }
        if(ToolProtocol.OPEN_APPLICATION.equals(code)&&output!=null&&output.has("isolatedDraft")) {
            return exactAllowedKeys(output,Set.of("appKey","started","processId","isolatedDraft","windowQuery"),Set.of("appKey","started","processId","isolatedDraft","windowQuery"))
                &&"vscode".equals(output.path("appKey").asText())&&output.path("started").asBoolean()&&output.path("processId").asLong()>0
                &&output.path("isolatedDraft").asBoolean()&&output.path("windowQuery").asText().matches("^NEXA_DRAFT_[a-f0-9]{12}$");
        }
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && output != null && output.has("applicationId")) {
            return output.path("applicationId").asText().matches("[a-f0-9]{64}")
                    && output.path("name").isTextual() && output.path("started").asBoolean()
                    && output.path("processId").asLong() > 0;
        }
        var definition = get(code);
        if (DESKTOP_CONTROLS.contains(code) && (output == null
                || !validValue(get(code).inputSchema().path("properties").path("action"), output.path("action").asText()))) {
            return false;
        }
        if (definition == null || output == null || !output.isObject()
                || output.size() != definition.resultFields().size()) return false;
        var fields = definition.resultFields().fields();
        while (fields.hasNext()) {
            var field = fields.next();
            var value = output.path(field.getKey());
            String type = field.getValue().asText();
            if (type.startsWith("nullable") && value.isNull()) continue;
            if (type.startsWith("nullable")) type = type.substring(8).toLowerCase(Locale.ROOT);
            boolean valid = switch (type) {
                case "string" -> value.isTextual() && value.asText().length() <= 800 && !sensitive(value.asText());
                case "integer" -> value.isIntegralNumber();
                case "number" -> value.isNumber() && Double.isFinite(value.asDouble());
                case "boolean" -> value.isBoolean();
                case "array" -> validEntries(field.getKey(), value);
                default -> false;
            };
            if (!valid) return false;
        }
        return true;
    }

    private static boolean validBrowserPrimitiveOutput(String code, JsonNode output) {
        if (output == null || !output.isObject()) return false;
        int maxBytes = "browser_snapshot".equals(code) ? MAX_BROWSER_SNAPSHOT_BYTES : 1024;
        try {
            if (JSON.writeValueAsBytes(output).length > maxBytes) return false;
        } catch (java.io.IOException invalid) {
            return false;
        }
        String browser = output.path("browser").asText();
        if (!Set.of("brave", "chrome", "edge").contains(browser)) return false;
        String status = output.path("status").asText();
        boolean handoff = "PRIVATE".equals(status) || "WAITING_USER".equals(status);
        if (output.has("reason") && !output.get("reason").isNull()) {
            if (!output.get("reason").isTextual() || !REASON_CODE.matcher(output.get("reason").asText()).matches()) return false;
        }
        return switch (code) {
            case "browser_snapshot" -> {
                if (!Set.of("OK", "VERIFIED", "PRIVATE", "WAITING_USER").contains(status)) yield false;
                var allowedKeys = Set.of("browser", "status", "snapshotId", "documentId", "urlHost", "title", "refs", "truncated", "reason");
                var requiredKeys = Set.of("browser", "status", "snapshotId", "documentId", "urlHost", "title", "refs", "truncated");
                if (!exactAllowedKeys(output, requiredKeys, allowedKeys)) yield false;
                String docId = output.path("documentId").asText();
                String snapId = output.path("snapshotId").asText();
                if (!handoff && (!DOCUMENT_ID.matcher(docId).matches() || !SNAPSHOT_ID.matcher(snapId).matches())) yield false;
                if (handoff && ((!docId.isEmpty() && !DOCUMENT_ID.matcher(docId).matches()) || !snapId.isEmpty())) yield false;
                if (!output.path("urlHost").isTextual() || !validPublicHostOrEmpty(output.path("urlHost").asText())) yield false;
                if (!output.path("title").isTextual() || !validSafeLabel(output.path("title").asText(), 80)) yield false;
                if (!output.path("truncated").isBoolean()) yield false;
                JsonNode refs = output.path("refs");
                if (!refs.isArray() || refs.size() > 50 || (handoff && !refs.isEmpty())) yield false;
                var seenRefs = new java.util.HashSet<String>();
                for (JsonNode ref : refs) {
                    if (!ref.isObject() || ref.size() != 3 || !ref.has("r") || !ref.has("k") || !ref.has("n")) yield false;
                    String r = ref.path("r").asText();
                    String k = ref.path("k").asText();
                    JsonNode n = ref.path("n");
                    if (!REF_ID.matcher(r).matches() || !seenRefs.add(r) || !REF_KINDS.contains(k)
                            || !n.isTextual() || !validSafeLabel(n.asText(), 60)) yield false;
                }
                yield true;
            }
            case "browser_media" -> {
                if (!Set.of("VERIFIED", "PRIVATE", "WAITING_USER").contains(status)) yield false;
                var required = Set.of("browser", "status", "snapshotId", "documentId", "ref", "action", "muted", "changed");
                var allowed = Set.of("browser", "status", "snapshotId", "documentId", "ref", "action", "muted", "changed", "reason");
                String action=output.path("action").asText();
                yield exactAllowedKeys(output,required,allowed)
                    &&SNAPSHOT_ID.matcher(output.path("snapshotId").asText()).matches()
                    &&DOCUMENT_ID.matcher(output.path("documentId").asText()).matches()
                    &&REF_ID.matcher(output.path("ref").asText()).matches()
                    &&Set.of("mute","unmute").contains(action)
                    &&output.path("muted").isBoolean()&&output.path("changed").isBoolean()
                    &&(handoff?!output.path("changed").asBoolean():output.path("muted").asBoolean()==action.equals("mute"));
            }
            case "browser_click" -> {
                if (!Set.of("VERIFIED", "PRIVATE", "WAITING_USER").contains(status)) yield false;
                var allowedKeys = Set.of("browser", "status", "snapshotId", "documentId", "ref", "navigated", "reason");
                var requiredKeys = Set.of("browser", "status", "snapshotId", "documentId", "ref", "navigated");
                yield exactAllowedKeys(output, requiredKeys, allowedKeys)
                        && SNAPSHOT_ID.matcher(output.path("snapshotId").asText()).matches()
                        && DOCUMENT_ID.matcher(output.path("documentId").asText()).matches()
                        && REF_ID.matcher(output.path("ref").asText()).matches()
                        && output.path("navigated").isBoolean()
                        && (!handoff || !output.path("navigated").asBoolean());
            }
            case "browser_type" -> {
                if (!Set.of("VERIFIED", "PRIVATE", "WAITING_USER").contains(status)) yield false;
                var allowedKeys = Set.of("browser", "status", "snapshotId", "documentId", "ref", "length", "reason");
                var requiredKeys = Set.of("browser", "status", "snapshotId", "documentId", "ref", "length");
                JsonNode len = output.path("length");
                yield exactAllowedKeys(output, requiredKeys, allowedKeys)
                        && SNAPSHOT_ID.matcher(output.path("snapshotId").asText()).matches()
                        && DOCUMENT_ID.matcher(output.path("documentId").asText()).matches()
                        && REF_ID.matcher(output.path("ref").asText()).matches()
                        && len.isIntegralNumber() && len.canConvertToInt()
                        && len.asInt() >= 0 && len.asInt() <= 200
                        && (!handoff || len.asInt() == 0);
            }
            case "browser_scroll" -> {
                if (!Set.of("VERIFIED", "PRIVATE", "WAITING_USER").contains(status)) yield false;
                var allowedKeys = Set.of("browser", "status", "documentId", "direction", "scrolled", "reason");
                var requiredKeys = Set.of("browser", "status", "documentId", "direction", "scrolled");
                String docId = output.path("documentId").asText();
                yield exactAllowedKeys(output, requiredKeys, allowedKeys)
                        && (handoff ? (docId.isEmpty() || DOCUMENT_ID.matcher(docId).matches()) : DOCUMENT_ID.matcher(docId).matches())
                        && Set.of("up", "down", "top", "bottom").contains(output.path("direction").asText())
                        && output.path("scrolled").isBoolean()
                        && (!handoff || !output.path("scrolled").asBoolean());
            }
            default -> false;
        };
    }

    private static boolean validWebSearchOutput(JsonNode output) {
        if (output == null || !output.isObject()) return false;
        try {
            if (JSON.writeValueAsBytes(output).length > MAX_WEB_SEARCH_BYTES) return false;
        } catch (java.io.IOException invalid) {
            return false;
        }
        var requiredKeys = Set.of("query", "retrievedAt", "provider", "results", "truncated");
        if (!exactAllowedKeys(output, requiredKeys, requiredKeys)) return false;
        String query = output.path("query").asText();
        if (!output.path("query").isTextual() || query.isBlank() || query.length() > 160
                || query.chars().anyMatch(Character::isISOControl) || containsTypeCredential(query)) return false;
        String retrievedAt = output.path("retrievedAt").asText();
        if (!output.path("retrievedAt").isTextual() || retrievedAt.length() < 20 || retrievedAt.length() > 35) return false;
        try {
            java.time.Instant.parse(retrievedAt);
        } catch (java.time.format.DateTimeParseException invalid) {
            return false;
        }
        String provider = output.path("provider").asText();
        if (!output.path("provider").isTextual() || !provider.matches("^[a-z0-9_-]{2,32}$")) return false;
        if (!output.path("truncated").isBoolean()) return false;
        JsonNode results = output.path("results");
        if (!results.isArray() || results.size() > 5) return false;
        var itemKeys = Set.of("sourceId", "url", "title", "snippet");
        int index = 0;
        for (JsonNode item : results) {
            index++;
            if (!item.isObject() || !exactAllowedKeys(item, itemKeys, itemKeys)) return false;
            if (!item.path("sourceId").isTextual() || !("S" + index).equals(item.path("sourceId").asText())) return false;
            String url = item.path("url").asText();
            if (!item.path("url").isTextual() || url.length() > 400
                    || url.chars().anyMatch(Character::isISOControl) || !https(url)) return false;
            String title = item.path("title").asText();
            if (!item.path("title").isTextual() || title.isBlank() || !validSafeLabel(title, 100)) return false;
            String snippet = item.path("snippet").asText();
            if (!item.path("snippet").isTextual() || !validSafeLabel(snippet, 280)) return false;
        }
        return true;
    }

    /** Numeric evidence alone carries no authority. A clickable row must also match a unique slider ref. */
    public static boolean validSliderRange(JsonNode reading) {
        if (!reading.path("min").isNumber() || !reading.path("max").isNumber() || !reading.path("value").isNumber())
            return false;
        double lo=reading.path("min").asDouble(), hi=reading.path("max").asDouble(), value=reading.path("value").asDouble();
        return Double.isFinite(lo) && Double.isFinite(hi) && lo < hi && lo <= value && value <= hi;
    }

    private static boolean validUiaScrollPercentages(JsonNode scroll) {
        if (!scroll.isObject() || scroll.isEmpty()) return false;
        var axes = scroll.fields();
        while (axes.hasNext()) {
            var axis = axes.next();
            if (!"horizontalPercent".equals(axis.getKey()) && !"verticalPercent".equals(axis.getKey())) return false;
            JsonNode value = axis.getValue();
            if (!value.isNumber()) return false;
            double percent = value.asDouble();
            if (!(percent >= 0 && percent <= 100)) return false;
        }
        return true;
    }

    private static boolean validUiaOutput(String code, JsonNode output) {
        if (output == null || !output.isObject()) return false;
        int maxBytes = "uia_snapshot".equals(code) ? MAX_UIA_SNAPSHOT_BYTES : 1024;
        try {
            if (JSON.writeValueAsBytes(output).length > maxBytes) return false;
        } catch (java.io.IOException invalid) {
            return false;
        }
        String status = output.path("status").asText();
        if (output.has("reason") && !output.get("reason").isNull()) {
            if (!output.get("reason").isTextual() || !REASON_CODE.matcher(output.get("reason").asText()).matches()) return false;
        }
        if ("uia_snapshot".equals(code)) {
            if (!Set.of("OK", "AMBIGUOUS", "NOT_FOUND", "UNAVAILABLE", "PAIRED_BROWSER", "PRIVATE", "UAC_SECURE_DESKTOP").contains(status)) return false;
            var required = Set.of("status", "bindingId", "snapshotId", "app", "title", "refs", "candidates", "truncated");
            var allowed = Set.of("status", "bindingId", "snapshotId", "app", "title", "refs", "candidates", "truncated", "reason", "surfaceRole","offset","nextOffset","consequence","focus","foreground","texts","pageHostHash","localCitation","sliders","reactionTo","webSafety","pageHost","webWindowKey");
            if (output.has("reactionTo")) {
                var proof=output.path("reactionTo");
                var fields=Set.of("snapshotId","relation");
                if (proof.has("editorRef") || proof.has("editorChange")) {
                    fields=Set.of("snapshotId","relation","editorRef","editorChange");
                    if (!"FOREGROUND".equals(proof.path("relation").asText())
                            || !"MATCHED".equals(output.path("focus").asText())
                            || !"HTTPS".equals(output.path("webSafety").asText())
                            || !Set.of("FOCUS_ENTERED","EMPTY_TO_EXACT","SELECTION_REQUIRED").contains(proof.path("editorChange").asText())
                            || !UIA_REF_ID.matcher(proof.path("editorRef").asText()).matches()) return false;
                    int count=0;
                    for (var row:output.path("refs")) if (row.path("f").asBoolean()) {
                        if (!row.path("r").equals(proof.path("editorRef")) || !row.path("inDocument").asBoolean()
                                || !Set.of("edit","combo").contains(row.path("k").asText())
                                || !"NONE".equals(row.path("consequence").asText("NONE"))) return false;
                        count++;
                    }
                    if (count!=1) return false;
                } else if (proof.has("scrollRef") || proof.has("verticalFrom")) {
                    fields=Set.of("snapshotId","relation","scrollRef","verticalFrom");
                    if (!UIA_REF_ID.matcher(proof.path("scrollRef").asText()).matches()
                            || !WindowTransition.validVerticalWitness(output)) return false;
                } else if (proof.has("appended") || proof.has("appendRef")) {
                    fields=Set.of("snapshotId","relation","appended","appendRef");
                    if (!"FOREGROUND".equals(proof.path("relation").asText())
                            || !proof.path("appended").isIntegralNumber() || !proof.path("appended").canConvertToInt()
                            || proof.path("appended").asInt()<0 || proof.path("appended").asInt()>65534
                            || !UIA_REF_ID.matcher(proof.path("appendRef").asText()).matches()) return false;
                    int found=0;
                    for (var ref : output.path("refs"))
                        if (ref.path("f").asBoolean() && proof.path("appendRef").equals(ref.path("r"))
                                && Set.of("edit","document","combo").contains(ref.path("k").asText())) found++;
                    if (found!=1) return false;
                }
                if (!"OK".equals(status) || !exactAllowedKeys(proof,fields,fields)
                        || !UIA_SNAPSHOT_ID.matcher(proof.path("snapshotId").asText()).matches()
                        || proof.path("snapshotId").equals(output.path("snapshotId"))
                        || !Set.of("FOREGROUND","BACKGROUND","OWNED_MODAL","DIFFERENT","UNKNOWN")
                                .contains(proof.path("relation").asText())) return false;
            }
            var rangeRefs=new java.util.HashMap<String,String>();
            if (output.has("sliders")) {
                JsonNode readings = output.path("sliders");
                if (!"OK".equals(status) || !readings.isArray() || readings.isEmpty() || readings.size() > 8) return false;
                for (var reading : readings) {
                    JsonNode name = reading.path("name");
                    boolean track=reading.has("ref");
                    if (reading.has("adPlaying") && (!reading.path("adPlaying").isBoolean()
                            || !reading.path("adPlaying").booleanValue())) return false;
                    if (track && (!UIA_REF_ID.matcher(reading.path("ref").asText()).matches()
                            || !Set.of("horizontal","vertical").contains(reading.path("orientation").asText())
                            || rangeRefs.put(reading.path("ref").textValue(),name.asText())!=null)) return false;
                    if (!reading.isObject() || reading.size()!=4+(track?2:0)+(reading.has("adPlaying")?1:0) || !name.isTextual()
                            || !validSafeLabel(name.asText(),60) || !validSliderRange(reading)) return false;
                }
            }
            if (output.has("webWindowKey") && (!output.path("webWindowKey").asText().matches("ww_[0-9a-f]{32}")
                    || !Set.of("HTTP","HTTPS").contains(output.path("webSafety").asText()))) return false;
            if(output.has("webSafety") || output.has("pageHost")) {
                if (!"OK".equals(status))return false;
                try {
                    boolean publicWeb=PublicNavigation.Verdict.valueOf(output.path("webSafety").asText()).readable();
                    if(publicWeb!=output.has("pageHost") || publicWeb
                            && (BrowserLinkPolicy.registeredDomain(output.path("pageHost").textValue())==null
                            || !output.path("pageHostHash").asText("-").equals(BrowserDestination.hostDigest(output.path("pageHost").asText()))))
                        return false;
                } catch(IllegalArgumentException invalid) { return false; }
            }
            if (output.has("localCitation") && (!"OK".equals(status) || !output.path("localCitation").isTextual()
                    || !BrowserDestination.publicCitation(output.path("localCitation").asText(),
                            output.path("pageHostHash").asText(null)))) return false;
            if (output.has("pageHostHash") && (!"OK".equals(status) || !output.path("pageHostHash").isTextual()
                    || !LargePayloadProtocol.validSha256(output.path("pageHostHash").asText()))) return false;
            // On NOT_FOUND only: the window in front now, so the planner can observe it by name. Evidence, never a target.
            if(output.has("foreground")){
                JsonNode fg=output.path("foreground");
                if(!"NOT_FOUND".equals(output.path("status").asText())||!exactAllowedKeys(fg,Set.of("app","title"),Set.of("app","title","surfaceRole"))
                        ||!fg.path("app").isTextual()||!validSafeLabel(fg.path("app").asText(),60)||!fg.path("title").isTextual()||!validSafeLabel(fg.path("title").asText(),80)
                        ||(fg.has("surfaceRole")&&(!fg.path("surfaceRole").isTextual()||!Set.of("TASKBAR","DESKTOP","START_OR_SEARCH").contains(fg.path("surfaceRole").asText()))))return false;
            }
            // Visible static text on an OK snapshot; evidence only, never a target.
            if(output.has("texts")){
                JsonNode texts=output.path("texts");
                if(!"OK".equals(status)||!texts.isArray()||texts.isEmpty()||texts.size()>MAX_UIA_TEXTS)return false;
                for(JsonNode t:texts)if(!t.isTextual()||t.asText().isBlank()||!validSafeLabel(t.asText(),MAX_UIA_TEXT_CHARS))return false;
            }
            // Where live keyboard focus was when the tree was read; evidence only, never a permission.
            if(output.has("focus")&&(!output.path("focus").isTextual()||!Set.of("MATCHED","CONTAINED","OTHER_PROCESS","UNAVAILABLE","NONE").contains(output.path("focus").asText())))return false;
            if(output.has("consequence")&&(!output.path("consequence").isTextual()||!Set.of("NONE","DESTRUCTIVE","FINANCIAL","EXTERNAL_DISCLOSURE","SENSITIVE_TRANSFER","DANGEROUS_SYSTEM").contains(output.path("consequence").asText())))return false;
            if(output.has("surfaceRole")&&(!output.path("surfaceRole").isTextual()||!Set.of("TASKBAR","DESKTOP","START_OR_SEARCH").contains(output.path("surfaceRole").asText())))return false;
            if (!exactAllowedKeys(output, required, allowed)) return false;
            boolean ok = "OK".equals(status);
            String bindingId = output.path("bindingId").asText();
            String snapshotId = output.path("snapshotId").asText();
            if (ok ? (!UIA_BINDING_ID.matcher(bindingId).matches() || !UIA_SNAPSHOT_ID.matcher(snapshotId).matches())
                    : (!bindingId.isEmpty() || !snapshotId.isEmpty())) return false;
            if (!output.path("app").isTextual() || !validSafeLabel(output.path("app").asText(), 60)) return false;
            if (!output.path("title").isTextual() || !validSafeLabel(output.path("title").asText(), 80)) return false;
            if (!output.path("truncated").isBoolean()) return false;
            JsonNode refs = output.path("refs");
            if (!refs.isArray() || refs.size() > 4096 || (!ok && !refs.isEmpty())) return false;
            var seenRefs = new java.util.HashSet<String>();
            for (JsonNode ref : refs) {
                if(!exactAllowedKeys(ref,Set.of("r","k","n","p"),Set.of("r","k","n","p","f","consequence","scroll","toggled","selected","noBounds","expanded","inDocument","localLink","linkAvailable","repairOf","repairSpent"))
                        ||(ref.has("noBounds")&&(!ref.path("noBounds").isBoolean()||!ref.path("noBounds").booleanValue()))||(ref.has("f")&&!ref.path("f").isBoolean())||(ref.has("consequence")&&(!ref.path("consequence").isTextual()||!Set.of("NONE","DESTRUCTIVE","FINANCIAL","EXTERNAL_DISCLOSURE","SENSITIVE_TRANSFER","DANGEROUS_SYSTEM").contains(ref.path("consequence").asText()))))return false;
                if (ref.has("repairOf") || ref.has("repairSpent")) {
                    if (!Set.of("edit","combo","document").contains(ref.path("k").asText())
                            || !ref.path("repairSpent").isBoolean()
                            || !UIA_SNAPSHOT_ID.matcher(ref.path("repairOf").asText()).matches()
                            || ref.path("repairOf").equals(output.path("snapshotId"))) return false;
                }
                if (ref.has("localLink") || ref.has("linkAvailable")) {
                    if (!"link".equals(ref.path("k").asText()) || !Set.of("HTTPS","HTTP").contains(output.path("webSafety").asText())
                            || ref.has("localLink")&&ref.has("linkAvailable")
                            || ref.has("localLink")&&!PublicNavigation.launchable(ref.path("localLink").textValue())
                            || ref.has("linkAvailable")&&(!ref.path("linkAvailable").isBoolean()
                                    || !ref.path("linkAvailable").booleanValue()))return false;
                }
                String r = ref.path("r").asText();
                String k = ref.path("k").asText();
                JsonNode n = ref.path("n");
                JsonNode p = ref.path("p");
                if (!UIA_REF_ID.matcher(r).matches() || !seenRefs.add(r) || !UIA_KINDS.contains(k)
                        || !n.isTextual() || !validSafeLabel(n.asText(), 60)
                        || !p.isArray() || p.isEmpty() || p.size() > 5) return false;
                if ("slider".equals(k)) {
                    if (!n.textValue().equals(rangeRefs.remove(r)) || p.size()!=1 || !"range".equals(p.get(0).textValue())
                            || ref.has("noBounds") || ref.has("scroll") || ref.has("expanded")
                            || ref.has("toggled") || ref.has("selected")) return false;
                    continue; // range is NOT a pattern accepted by uia_invoke
                }
                var seenP = new java.util.HashSet<String>();
                for (JsonNode pat : p) {
                    if (!pat.isTextual() || !UIA_PATTERNS.contains(pat.asText()) || !seenP.add(pat.asText())) return false;
                }
                if (ref.has("scroll") && (!seenP.contains("scroll") || !validUiaScrollPercentages(ref.get("scroll")))) return false;
                if (ref.has("expanded") && !ref.path("expanded").isBoolean()) return false;
                if (ref.has("inDocument") && (!ref.path("inDocument").isBoolean() || !ref.path("inDocument").booleanValue()
                        || !("edit".equals(k) || "combo".equals(k)) || !output.has("pageHostHash"))) return false;
                if (ref.has("selected") && (!ref.path("selected").isBoolean() || !seenP.contains("select"))) return false;
                if (ref.has("toggled") && (!ref.path("toggled").isBoolean() || !seenP.contains("toggle"))) return false;
            }
            if (!rangeRefs.isEmpty()) return false;
            JsonNode candidates = output.path("candidates");
            if (!candidates.isArray() || candidates.size() > 6) return false;
            if ("AMBIGUOUS".equals(status) ? candidates.size() < 2 : !candidates.isEmpty()) return false;
            for (JsonNode cand : candidates) {
                if (!cand.isObject() || cand.size() != 2 || !cand.has("app") || !cand.has("title")) return false;
                if (!cand.path("app").isTextual() || cand.path("app").asText().isBlank() || !validSafeLabel(cand.path("app").asText(), 60)) return false;
                if (!cand.path("title").isTextual() || !validSafeLabel(cand.path("title").asText(), 60)) return false;
            }
            return true;
        }
        if ("uia_invoke".equals(code)) {
            if (!Set.of("VERIFIED", "STALE_TARGET", "FOCUS_CHANGED", "PRIVATE", "UAC_SECURE_DESKTOP", "UNVERIFIED").contains(status)) return false;
            var required = Set.of("status", "bindingId", "snapshotId", "ref", "pattern", "applied");
            var allowed = Set.of("status", "bindingId", "snapshotId", "ref", "pattern", "applied", "reason");
            if (!exactAllowedKeys(output, required, allowed)) return false;
            boolean verified = "VERIFIED".equals(status);
            return UIA_BINDING_ID.matcher(output.path("bindingId").asText()).matches()
                    && UIA_SNAPSHOT_ID.matcher(output.path("snapshotId").asText()).matches()
                    && UIA_REF_ID.matcher(output.path("ref").asText()).matches()
                    && UIA_PATTERNS.contains(output.path("pattern").asText())
                    && output.path("applied").isBoolean()
                    && output.path("applied").asBoolean() == verified;
        }
        return false;
    }

    private static boolean validWindowVisionOutput(JsonNode output) {
        if (output == null || !output.isObject()) return false;
        try {
            if (JSON.writeValueAsBytes(output).length > 1024) return false;
        } catch (java.io.IOException invalid) {
            return false;
        }
        String status = output.path("status").asText();
        if (!Set.of("CAPTURED", "AMBIGUOUS", "NOT_FOUND", "PAIRED_BROWSER", "PRIVATE", "UAC_SECURE_DESKTOP", "OCCLUDED").contains(status)) {
            return false;
        }
        if (output.has("reason") && !output.get("reason").isNull()) {
            if (!output.get("reason").isTextual() || !REASON_CODE.matcher(output.get("reason").asText()).matches()) return false;
        }
        var required = Set.of("status", "payloadRef", "sha256", "sizeBytes", "width", "height", "app", "title", "candidates");
        var allowed = Set.of("status", "payloadRef", "sha256", "sizeBytes", "width", "height", "app", "title", "candidates", "reason","bindingId","snapshotId","ref","coordinateSpace","consequence");
        if(output.has("consequence")&&(!output.path("consequence").isTextual()||!Set.of("NONE","DESTRUCTIVE","FINANCIAL","EXTERNAL_DISCLOSURE","SENSITIVE_TRANSFER","DANGEROUS_SYSTEM").contains(output.path("consequence").asText())))return false;
        if (!exactAllowedKeys(output, required, allowed)) return false;
        if (!output.path("app").isTextual() || !validSafeLabel(output.path("app").asText(), 60)) return false;
        if (!output.path("title").isTextual() || !validSafeLabel(output.path("title").asText(), 80)) return false;
        if(output.has("bindingId")&&(!UIA_BINDING_ID.matcher(output.path("bindingId").asText()).matches()||!UIA_SNAPSHOT_ID.matcher(output.path("snapshotId").asText()).matches()||!"u1".equals(output.path("ref").asText())||!"IMAGE_PIXELS".equals(output.path("coordinateSpace").asText())))return false;
        boolean captured = "CAPTURED".equals(status);
        String ref = output.path("payloadRef").asText();
        String sha = output.path("sha256").asText();
        JsonNode sizeNode = output.path("sizeBytes");
        JsonNode wNode = output.path("width");
        JsonNode hNode = output.path("height");
        if (!sizeNode.isIntegralNumber() || !wNode.isIntegralNumber() || !hNode.isIntegralNumber()) return false;
        int size = sizeNode.asInt(-1);
        int w = wNode.asInt(-1);
        int h = hNode.asInt(-1);
        if (captured) {
            if (!LargePayloadProtocol.validRef(ref) || !LargePayloadProtocol.validSha256(sha)
                    || size < 1 || size > 1_048_576 || w < 1 || w > 1600 || h < 1 || h > 1600) return false;
        } else {
            if (!ref.isEmpty() || !sha.isEmpty() || size != 0 || w != 0 || h != 0) return false;
        }
        JsonNode candidates = output.path("candidates");
        if (!candidates.isArray() || candidates.size() > 6) return false;
        if ("AMBIGUOUS".equals(status) ? candidates.size() < 2 : !candidates.isEmpty()) return false;
        for (JsonNode cand : candidates) {
            if (!cand.isObject() || cand.size() != 2 || !cand.has("app") || !cand.has("title")) return false;
            if (!cand.path("app").isTextual() || cand.path("app").asText().isBlank() || !validSafeLabel(cand.path("app").asText(), 60)) return false;
            if (!cand.path("title").isTextual() || !validSafeLabel(cand.path("title").asText(), 60)) return false;
        }
        return true;
    }

    private static boolean validWindowInputOutput(JsonNode output) {
        if (output == null || !output.isObject()) return false;
        try {
            if (JSON.writeValueAsBytes(output).length > (output.has("errorDetail") ? 16384 : 1024)) return false;
        } catch (java.io.IOException invalid) {
            return false;
        }
        String status = output.path("status").asText();
        var preBlocks = Set.of("PRIVATE", "UAC_SECURE_DESKTOP", "STALE_TARGET", "FOCUS_CHANGED",
                "USER_INTERVENED", "TARGET_MISMATCH", "CANCELLED", "GUIDE_SHOWN", "BACKGROUND_UNSUPPORTED");
        if (!"VERIFIED".equals(status) && !"SENT_UNVERIFIED".equals(status)
                && !"UNKNOWN".equals(status) && !preBlocks.contains(status)) {
            return false;
        }
        if (output.has("reason") && !output.get("reason").isNull()) {
            if (!output.get("reason").isTextual() || !REASON_CODE.matcher(output.get("reason").asText()).matches()) return false;
        }
        var required = Set.of("status", "bindingId", "snapshotId", "ref", "action", "effectClass", "effectOccurred", "verification");
        var allowed = Set.of("status", "bindingId", "snapshotId", "ref", "action", "effectClass", "effectOccurred", "verification", "reason","cursorVisible","cursorState","cursorSurface","typedStatus","submitStatus","topHwnd","topPid","topTitle","errorDetail","linkTransition",PendingPublicLink.FIELD,"transition","targetState","interruption","entryDifference","buttonScope","rangeReadback");
        if (output.has("rangeReadback")) {
            var reading=output.path("rangeReadback");
            String state=reading.path("state").asText();
            boolean key="hotkey".equals(output.path("action").textValue());
            if (!"SENT_UNVERIFIED".equals(status) || !reading.isObject()
                    || (key ? !Set.of("UNKNOWN","NO_EFFECT","CHANGED").contains(state)
                            : !"click".equals(output.path("action").textValue())
                            || !Set.of("UNKNOWN","IN_TOLERANCE","OUTSIDE_TOLERANCE").contains(state))) return false;
            if ("UNKNOWN".equals(state)) {
                if (reading.size()!=1) return false;
            } else if (reading.size()!=3 || !reading.path("before").isNumber() || !reading.path("after").isNumber()
                    || !Double.isFinite(reading.path("before").asDouble()) || !Double.isFinite(reading.path("after").asDouble()))
                return false;
            if (key && !"UNKNOWN".equals(state)
                    && "NO_EFFECT".equals(state)!=(reading.path("before").decimalValue()
                        .compareTo(reading.path("after").decimalValue())==0)) return false;
        }
        if (output.has("buttonScope") && (!"click".equals(output.path("action").textValue())
                || !Set.of("VERIFIED","SENT_UNVERIFIED").contains(status)
                || !Set.of("DOCUMENT","BROWSER").contains(output.path("buttonScope").asText()))) return false;
        if (!WindowTransition.consistent(output)) return false;
        if ((output.has(PendingPublicLink.FIELD) || PendingPublicLink.WAIT.equals(output.path("reason").textValue()))
                && !PendingPublicLink.valid(output)) return false;
        if (output.has("linkTransition")) {
            JsonNode link = output.path("linkTransition");
            if (!"click".equals(output.path("action").asText())
                    || !Set.of("VERIFIED", "SENT_UNVERIFIED").contains(status)
                    || !exactAllowedKeys(link, Set.of("from","to","actual"), Set.of("from","to","actual","checked"))
                    || !BrowserLinkPolicy.transition(link)) return false;
        }
        if (output.has("errorDetail")) {
            var detail = output.path("errorDetail");
            var messages = detail.path("messages");
            // STALE_TARGET carries SDK evidence only for a pre-input refusal (effectOccurred=false is enforced below).
            if (!Set.of("UNKNOWN", "SENT_UNVERIFIED", "STALE_TARGET").contains(status)
                    || !exactAllowedKeys(detail, Set.of("abiStatus", "messages"), Set.of("abiStatus", "messages", "truncated"))
                    || !detail.path("abiStatus").isIntegralNumber() || !messages.isArray() || messages.size() > 24
                    || (detail.has("truncated") && !detail.path("truncated").isBoolean())) return false;
            for (var entry : messages) {
                if (!entry.isTextual() || entry.asText().length() > 1900 || containsTypeCredential(entry.asText())) return false;
            }
        }
        if (output.has("topHwnd") && (!output.path("topHwnd").isIntegralNumber() || output.path("topHwnd").asLong(-1) < 0)) return false;
        if (output.has("topPid") && (!output.path("topPid").isIntegralNumber() || output.path("topPid").asInt(-2) < -1)) return false;
        if (output.has("topTitle") && (!output.path("topTitle").isTextual() || !validSafeLabel(output.path("topTitle").asText(), 60))) return false;
        if(output.has("typedStatus") && !Set.of("NOT_SENT","PARTIAL","COMPLETE").contains(output.path("typedStatus").asText())) return false;
        if(output.has("submitStatus") && !Set.of("NOT_SENT","SENT","UNKNOWN").contains(output.path("submitStatus").asText())) return false;
        if(output.has("cursorVisible")||output.has("cursorState")||output.has("cursorSurface")){
            if(!output.path("cursorVisible").isBoolean()||!Set.of("POINTING","ACTING","VERIFIED","BLOCKED").contains(output.path("cursorState").asText())||!"APP_BOUND".equals(output.path("cursorSurface").asText()))return false;
        }
        if (!exactAllowedKeys(output, required, allowed)) return false;
        if (!UIA_BINDING_ID.matcher(output.path("bindingId").asText()).matches()
                || !UIA_SNAPSHOT_ID.matcher(output.path("snapshotId").asText()).matches()
                || !UIA_REF_ID.matcher(output.path("ref").asText()).matches()
                || !Set.of("click","double_click","right_click","hover","type","type_and_submit","hotkey","scroll","drag").contains(output.path("action").asText())
                || !Set.of("LOCAL_UI", "SUBMIT_OR_WRITE").contains(output.path("effectClass").asText())) {
            return false;
        }
        String effectOccurred = output.path("effectOccurred").asText();
        String verification = output.path("verification").asText();
        if ("VERIFIED".equals(status)) {
            if ("scroll".equals(output.path("action").asText())) return false;
            return "true".equals(effectOccurred) && Set.of("UIA_STATE_CHANGED","APP_STATE_CHANGED").contains(verification);
        }
        if ("SENT_UNVERIFIED".equals(status)) {
            return "unknown".equals(effectOccurred) && "UNVERIFIED".equals(verification);
        }
        if ("UNKNOWN".equals(status)) {
            return "unknown".equals(effectOccurred) && "NONE".equals(verification);
        }
        return "false".equals(effectOccurred) && "NONE".equals(verification);
    }

    private static final Pattern OVERLAY_REF_ID = Pattern.compile("^(?:window|u[1-9][0-9]{0,5})$");

    private static boolean validScreenAnnotateOutput(JsonNode output) {
        if (output == null || !output.isObject()) return false;
        try {
            if (JSON.writeValueAsBytes(output).length > 1024) return false;
        } catch (java.io.IOException invalid) {
            return false;
        }
        var required = Set.of("status", "action", "bindingId", "snapshotId", "ref", "style", "color", "step", "durationSeconds", "visible");
        var allowed = Set.of("status", "action", "bindingId", "snapshotId", "ref", "style", "color", "step", "durationSeconds", "visible", "reason");
        if (!exactAllowedKeys(output, required, allowed)) return false;
        if (output.has("reason") && !output.get("reason").isNull()) {
            if (!output.get("reason").isTextual() || !REASON_CODE.matcher(output.get("reason").asText()).matches()) return false;
        }
        String status = output.path("status").asText();
        String action = output.path("action").asText();
        String bindingId = output.path("bindingId").asText();
        String snapshotId = output.path("snapshotId").asText();
        String ref = output.path("ref").asText();
        String style = output.path("style").asText();
        String color = output.path("color").asText();
        if (!Set.of("show", "clear").contains(action)
                || !Set.of("box", "arrow", "callout", "comment", "circle", "underline").contains(style)
                || !Set.of("cyan", "amber", "emerald", "rose").contains(color)
                || !output.path("step").isIntegralNumber() || !output.path("step").canConvertToInt()
                || output.path("step").asInt() < 0 || output.path("step").asInt() > 9
                || !output.path("durationSeconds").isIntegralNumber() || !output.path("durationSeconds").canConvertToInt()
                || output.path("durationSeconds").asInt() < 2 || output.path("durationSeconds").asInt() > 30
                || !output.path("visible").isBoolean()) {
            return false;
        }
        boolean visible = output.path("visible").asBoolean();
        if ("SHOWN".equals(status)) {
            return "show".equals(action) && visible
                    && UIA_BINDING_ID.matcher(bindingId).matches()
                    && UIA_SNAPSHOT_ID.matcher(snapshotId).matches()
                    && OVERLAY_REF_ID.matcher(ref).matches();
        }
        if ("CLEARED".equals(status)) {
            return "clear".equals(action) && !visible
                    && bindingId.isEmpty() && snapshotId.isEmpty() && ref.isEmpty();
        }
        var failures = Set.of("PRIVATE", "UAC_SECURE_DESKTOP", "STALE_TARGET", "TARGET_OFFSCREEN", "OVERLAY_UNAVAILABLE", "CANCELLED");
        if (failures.contains(status)) {
            return !visible
                    && (bindingId.isEmpty() || UIA_BINDING_ID.matcher(bindingId).matches())
                    && (snapshotId.isEmpty() || UIA_SNAPSHOT_ID.matcher(snapshotId).matches())
                    && (ref.isEmpty() || OVERLAY_REF_ID.matcher(ref).matches());
        }
        return false;
    }

    private static boolean exactAllowedKeys(JsonNode obj, Set<String> required, Set<String> allowed) {
        for (String key : required) if (!obj.has(key)) return false;
        var names = obj.fieldNames();
        while (names.hasNext()) if (!allowed.contains(names.next())) return false;
        return true;
    }

    private static boolean validPublicHostOrEmpty(String host) {
        if (host.isEmpty()) return true;
        return host.length() <= 120 && https("https://" + host + "/");
    }

    private static boolean validSafeLabel(String text, int maxLen) {
        return text.length() <= maxLen && !text.chars().anyMatch(Character::isISOControl) && !sensitive(text);
    }

    public static boolean validMachineResult(String code, JsonNode result, JsonNode args) {
        String action = args.path("action").asText();
        return switch (code) {
            case "system_info" -> switch (action) {
                case "top_cpu" -> result.path("cpuProcesses").size() <= args.path("limit").asInt()
                        && result.path("os").isNull();
                case "uptime" -> result.path("uptimeSeconds").asLong(-1) >= 0
                        && result.path("cpuProcesses").isEmpty() && result.path("os").isNull();
                case "configuration", "slow_check" -> result.path("cpuProcesses").isEmpty()
                        && result.path("os").isTextual() && result.path("cpuModel").isTextual()
                        && result.path("diskFreeBytes").asLong(-1) >= 0 && result.path("totalBytes").asLong(0) > 0;
                default -> false;
            };
            case "network_info" -> switch (action) {
                case "online" -> result.path("online").isBoolean()
                        && result.path("ssid").isNull() && result.path("addresses").isEmpty();
                case "wifi" -> result.path("online").isNull() && result.path("addresses").isEmpty();
                case "local_ip" -> result.path("online").isNull() && result.path("ssid").isNull()
                        && result.path("addresses").size() <= 4;
                default -> false;
            };
            case "file_control" -> switch (action) {
                case "open_folder", "open_document" -> result.path("opened").asBoolean()
                        && result.path("fileName").isNull() && result.path("modifiedAt").isNull() && result.path("sizeBytes").isNull();
                case "folder_size" -> !result.path("opened").asBoolean() && result.path("sizeBytes").asLong(-1) >= 0
                        && result.path("fileName").isNull() && result.path("modifiedAt").isNull();
                case "recent_download" -> !result.path("opened").asBoolean() && result.path("sizeBytes").isNull()
                        && result.path("fileName").isNull() == result.path("modifiedAt").isNull()
                        && (!result.path("modifiedAt").isTextual() || result.path("modifiedAt").asText()
                            .matches("[0-9TZ:.\\-]{20,35}"));
                default -> false;
            };
            default -> false;
        };
    }

    private static boolean validEntries(String key, JsonNode value) {
        if (!value.isArray() || value.size() > 12) return false;
        for (JsonNode entry : value) {
            if ("addresses".equals(key)) {
                if (!entry.isTextual() || !privateIpv4(entry.asText())) return false;
                continue;
            }
            if ("cpuProcesses".equals(key)) {
                var label = entry.path("name");
                var percent = entry.path("percent");
                if (!entry.isObject() || entry.size() != 2 || !label.isTextual() || !label.asText().equals(processLabel(label.asText()))
                        || label.asText().isBlank() || !percent.isNumber() || !Double.isFinite(percent.asDouble())
                        || percent.asDouble() < 0 || percent.asDouble() > 100) return false;
                continue;
            }
            if ("titles".equals(key)) {
                if (!entry.isTextual() || entry.asText().isBlank()
                        || !entry.asText().equals(shortPrivateLabel(entry.asText()))) return false;
                continue;
            }
            if ("roots".equals(key)) {
                if (!entry.isTextual() || !entry.asText().matches("DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}")) return false;
                continue;
            }
            if (!entry.isObject()) return false;
            if ("windows".equals(key)) {
                if (entry.has("hung") && (!entry.path("hung").isBoolean() || !entry.path("hung").booleanValue())) return false;
                if (entry.size() != (entry.has("hung") ? 3 : 2) || !entry.path("app").isTextual() || entry.path("app").asText().length() > 60
                        || sensitive(entry.path("app").asText()) || !entry.path("title").isTextual()
                        || entry.path("title").asText().length() > 60 || sensitive(entry.path("title").asText())) return false;
                continue;
            }
            if ("entries".equals(key)) {
                if (entry.size() != 2 || !entry.path("path").isTextual() || !safePath(entry.path("path").asText())
                        || !entry.path("directory").isBoolean()) return false;
            } else if (entry.size() != 3 || !entry.path("tabId").asText().matches("[0-9a-f-]{36}")
                    || !entry.path("url").isTextual() || (!entry.path("url").asText().isEmpty()
                        && !https(entry.path("url").asText()))
                    || !entry.path("title").isTextual() || sensitive(entry.path("title").asText())) {
                return false;
            }
        }
        return true;
    }

    public record Definition(String code, String category, JsonNode inputSchema, JsonNode resultFields) {}
}
