package dev.jarvis.server.speech;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import java.util.regex.Pattern;

final class SpeechText {
    private static final Pattern PRIVATE = Pattern.compile("(?i)(sk-[a-z0-9_-]{8,}|bearer\\s+\\S+|"
            + "-----BEGIN|api.?key|password|credential|access.?token|mật khẩu|secret|"
            + "[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|(?:\\+?84|0)[0-9 .-]{8,}|\\b[A-Z]:[\\\\/])");
    private SpeechText() {}

    static String prepare(String text, String... configuredKeys) {
        if (text == null || PRIVATE.matcher(text).find()) return null;
        for (String key : configuredKeys) if (key != null && key.length() >= 12 && text.contains(key)) return null;
        String clean = text.replaceAll("(?s)```.*?```", " ").replaceAll("`[^`]*`", " ")
                .replaceAll("(?m)^\\s*(?:at |Caused by:|Exception|Traceback).*", " ")
                .replaceAll("https?://\\S+", "trang web")
                .replaceAll("(?s)\\{.*?}", " ").replaceAll("<[^>]*>", " ")
                .replaceAll("\\[([^]\\n]+)]\\([^)]*\\)", "$1")
                .replaceAll("[\\[\\]#*_~|]", " ").replace("%", " phần trăm")
                .replaceAll("\\s+", " ").strip();
        if (clean.isBlank()) return null;
        if (clean.length() > 600) clean = clean.substring(0, 597).replaceFirst("\\s+\\S*$", "") + "…";
        return clean;
    }

    /** Short spoken conclusion; chat retains the complete response. Never inspect user intent. */
    static String brief(String text) {
        String clean=prepare(text);if(clean==null)return null;
        clean=clean.replaceFirst("^Kết quả Agent đã xác minh: \\d+/\\d+ bước\\.\\s*","");
        var parts=clean.split("(?<=[.!?])\\s+(?=[\\p{Lu}0-9])");
        var out=new StringBuilder();int sentences=0;
        for(String part:parts){
            if(part.startsWith("Xem kết quả công cụ")||part.startsWith("Bạn có thể xem chi tiết trong Chat"))continue;
            if(sentences>=2)break;
            if(out.length()>0&&out.length()+part.length()+1>280)break;
            if(out.length()>0)out.append(' ');out.append(part);sentences++;
        }
        clean=out.toString().strip();
        if(clean.length()>280){clean=clean.substring(0,277).replaceFirst("\\s+\\S*$","")+"…";}
        return clean.isBlank()?null:clean;
    }
    static boolean receiptOnly(String text){
        return text==null||text.isBlank()||text.startsWith("Kết quả Agent đã xác minh:")
            ||text.equals("Agent xác nhận đã hoàn tất yêu cầu. Bạn có thể xem chi tiết trong Chat.");
    }
    static String nativeReply(String aiState,String nativeState,String reply,String summary,JsonNode steps){
        if(!"SUCCEEDED".equals(aiState)||!"COMPLETED".equals(nativeState)){
            String reason=brief(summary);return reason==null?"Yêu cầu chưa hoàn tất. Chưa thể xác nhận các bước còn lại.":reason;
        }
        if(steps!=null)for(JsonNode step:steps){String status=step.path("result").path("status").asText();
            if(java.util.Set.of("unknown","sent","handoff").contains(status))return "Thao tác chưa được xác minh đầy đủ. Tôi đã dừng để tránh thực hiện lặp lại.";
        }
        if(!receiptOnly(reply))return brief(reply);
        var details=new java.util.LinkedHashSet<String>();
        if(steps!=null)for(JsonNode step:steps){
            if(!"verified".equals(step.path("result").path("status").asText()))continue;
            JsonNode data=step.path("result").path("data");String code=step.path("tool").asText(),action=step.path("action").asText();
            String detail=switch(code){
                case "open_application"->data.path("started").asBoolean()?"Đã mở "+data.path("name").asText(data.path("appKey").asText("ứng dụng"))+".":null;
                case "browser_open_url","browser_open_tab"->openedPage(data);
                case "window_input_action"->switch(action){
                    case "click"->"Đã bấm vào mục được chọn.";
                    case "type"->"Đã nhập văn bản vào ô đã chọn.";
                    case "hotkey"->"ctrl+a".equalsIgnoreCase(step.path("key").asText())?"Đã chọn toàn bộ văn bản.":"Đã thực hiện tổ hợp phím và xác minh thay đổi.";
                    default->null;};
                case "browser_media","youtube_media"->media(data);
                case "file_preview"->"Đã tạo bản xem trước. Chưa đổi tên hoặc xóa tệp.";
                case "get_system_metrics","get_disk_information","get_system_volume","set_system_volume"->tool("SUCCEEDED",code,data);
                default->null;
            };
            if(detail!=null)details.add(detail);
        }
        if(!details.isEmpty()){
            // Prefer the final meaningful effects over setup steps. At most three short clauses.
            var list=new java.util.ArrayList<>(details);String joined=String.join(" ",list.subList(Math.max(0,list.size()-3),list.size()));
            String safe=prepare(joined);if(safe==null)return null;
            return safe.length()<=280?safe:brief(safe);
        }
        String safe=brief(summary);return safe!=null?safe:"Đã có kết quả xác minh, nhưng chưa có nội dung cụ thể phù hợp để đọc.";
    }
    private static String openedPage(JsonNode data){
        try{var uri=java.net.URI.create(data.path("url").asText());String host=uri.getHost();return host==null?"Đã mở trang web được yêu cầu.":"Đã mở "+host+".";}catch(IllegalArgumentException e){return "Đã mở trang web được yêu cầu.";}
    }
    private static String media(JsonNode d){
        var facts=new java.util.ArrayList<String>();
        if(d.has("paused")&&d.get("paused").isBoolean())facts.add(d.get("paused").asBoolean()?"Video đang tạm dừng.":"Video đang phát.");
        else if("Paused".equals(d.path("playbackStatus").asText()))facts.add("Video đang tạm dừng.");
        else if("Playing".equals(d.path("playbackStatus").asText()))facts.add("Video đang phát.");
        if(d.has("muted")&&d.get("muted").isBoolean())facts.add(d.get("muted").asBoolean()?"Âm thanh của video đã tắt.":"Âm thanh của video đã bật.");
        if(d.path("positionMs").isInt())facts.add("Đã tua đến giây "+Math.round(d.path("positionMs").asDouble()/1000)+".");
        if(d.path("currentTimeMs").isNumber())facts.add("Vị trí phát ở giây "+d.path("currentTimeMs").asLong()/1000+".");
        return facts.isEmpty()?null:String.join(" ",facts);
    }

    static String tool(String state, String code, JsonNode output) {
        if ("PENDING_APPROVAL".equals(state)) return "Thao tác này cần bạn xác nhận trước khi thực hiện.";
        if ("DENIED".equals(state)) return "Yêu cầu đã bị từ chối.";
        if (!"SUCCEEDED".equals(state) || output == null) return "NEXA chưa thực hiện được yêu cầu này. Hãy xem trạng thái trong Chat.";
        return switch (code) {
            case "open_application" -> "Agent xác nhận đã mở " + output.path("name").asText(output.path("appKey").asText("ứng dụng")) + " cho bạn.";
            case "set_system_volume", "get_system_volume" -> "Âm lượng Windows hiện là " + output.path("currentVolume").asInt() + " phần trăm.";
            case "get_system_metrics" -> String.format(Locale.ROOT,
                    "CPU đang dùng %.0f phần trăm. RAM đang dùng khoảng %.1f GB, tương đương %.0f phần trăm.",
                    output.path("cpuPercent").asDouble(), output.path("usedBytes").asDouble() / 1_073_741_824,
                    output.path("usedPercent").asDouble());
            case "get_disk_information" -> String.format(Locale.ROOT, "Ổ %s còn khoảng %.1f GB trống.",
                    output.path("drive").asText(), output.path("usableBytes").asDouble() / 1_073_741_824);
            case "browser_open_url", "browser_open_tab" -> "Agent xác nhận đã mở trang web bạn yêu cầu.";
            default -> "Agent xác nhận đã hoàn tất yêu cầu. Bạn có thể xem chi tiết trong Chat.";
        };
    }
}
