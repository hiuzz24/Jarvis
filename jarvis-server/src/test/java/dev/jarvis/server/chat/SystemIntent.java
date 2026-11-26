package dev.jarvis.server.chat;

import java.util.Map;
import java.util.regex.Pattern;

final class SystemIntent {
    private static final Pattern BATTERY = Pattern.compile(
            "pin(?: (?:may|laptop|may tinh))?(?: hien tai)?(?: (?:dang |con )?(?:la )?bao nhieu(?: phan tram)?)?"
            + "|(?:may(?: tinh| nay)?|laptop|thiet bi)(?: co)?(?: dang)? (?:sac|cam (?:nguon|sac)|co pin|con bao nhieu pin)(?: khong| a)?"
            + "|(?:may(?: tinh| nay)?|laptop) co pin khong|tinh trang pin(?: hien tai)?");
    private static final Pattern MEMORY = Pattern.compile(
            "(?:kiem tra|xem) bo nho may tinh|(?:may (?:dang dung|con) bao nhieu|con bao nhieu) ram(?: trong)?"
            + "|(?:tong )?ram(?: con trong khong| con bao nhieu| con trong| (?:dang )?(?:dung|su dung)(?: bao nhieu(?: phan tram)?)?| la bao nhieu)"
            + "|(?:xem |kiem tra |biet )?ram (?:con du chay .+|con trong bao nhieu)");
    private static final Pattern TOP = Pattern.compile(
            "(?:top (1|5|10) (?:app|ung dung|tien trinh|process)(?: (?:dung|chiem|ngon|an))? (?:ram|bo nho)"
            + "|(?:app|ung dung|process|tien trinh) nao (?:dang )?(?:su dung|dung|chiem|an|ngon) (?:nhieu (?:ram|bo nho) nhat|(?:ram|bo nho) (?:nhieu )?nhat))");
    private static final Pattern EXACT_PROCESS = Pattern.compile(
            "([\\p{L}\\p{N}_.-]{1,40}) (?:dang )?(?:su dung|dung|chiem) bao nhieu ram");

    private SystemIntent() {}

    static AiProvider.Proposal match(String plain) {
        var question = SystemQuestion.match(plain);
        if (question != null) return question;
        if (BATTERY.matcher(plain).matches()) return AdvancedIntents.proposal("get_battery_information", Map.of());
        if (MEMORY.matcher(plain).matches()) return AdvancedIntents.proposal("get_system_metrics", Map.of());
        String text = plain.replaceFirst("^(?:xem |biet )", "");
        var top = TOP.matcher(text);
        if (top.matches()) return AdvancedIntents.proposal("get_process_memory",
                Map.of("limit", top.group(1) == null ? 1 : Integer.parseInt(top.group(1))));
        var process = EXACT_PROCESS.matcher(text);
        if (!process.matches()) return null;
        String name = switch (process.group(1)) {
            case "intellij" -> "idea64";
            case "edge" -> "msedge";
            case "vscode" -> "code";
            default -> process.group(1);
        };
        return AdvancedIntents.proposal("get_process_memory", Map.of("limit", 10, "name", name));
    }

    static TaskIntent.Plan contextual(String plain) {
        if (plain.matches("(?:kiem tra|xem) (?:(?:cpu,? (?:va )?)?ram va pin|pin va ram)")) {
            return new TaskIntent.Plan(java.util.List.of(TaskIntent.action("get_system_metrics", Map.of()),
                    TaskIntent.action("get_battery_information", Map.of())), false);
        }
        plain = plain.replaceFirst("^(?:cho )?(?:biet|xem) ", "");
        var matcher = Pattern.compile("top (1|5|10)").matcher(plain);
        int limit;
        String reference;
        if (matcher.matches()) {
            limit = Integer.parseInt(matcher.group(1));
            reference = "memory";
        } else if (plain.matches("(?:(?:ung dung|app|tien trinh) nao|tim (?:process|tien trinh)) (?:dung|chiem|ngon) nhieu nhat")) {
            limit = 1;
            reference = "memory";
        } else if (plain.matches("(?:ung dung|app|tien trinh) do (?:dang )?dung bao nhieu ram")) {
            limit = 10;
            reference = "process";
        } else return null;
        var args = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("limit", limit).put("_reference", reference);
        return new TaskIntent.Plan(java.util.List.of(new TaskIntent.Step("get_process_memory", args, null)), false);
    }
}
