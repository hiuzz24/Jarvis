package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ActionLabelTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void acceptsShortSameLanguageLabelsOnActionAndLaunchTools() {
        var clickArgs = JSON.createObjectNode().put("action", "click").put("text", "");
        assertEquals("Bấm nút tìm kiếm",
                ActionLabel.filter("  Bấm   nút tìm kiếm  ", "Mở Edge và tìm thời tiết", ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertEquals("Mở ứng dụng Notepad",
                ActionLabel.filter("Mở ứng dụng Notepad", "Mở Notepad giúp tôi", "open_application", JSON.createObjectNode()));
        assertEquals("Mở trang web",
                ActionLabel.filter("Mở trang web", "Mở trang Wikipedia cho tôi", "browser_open_in", JSON.createObjectNode()));
        assertEquals("Click search box",
                ActionLabel.filter("Click search box", "Open Edge and search weather", ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertEquals("Kéo thanh trượt",
                ActionLabel.filter("Kéo thanh trượt", "Kéo đến giữa", "surface_pointer", JSON.createObjectNode()));
        var typeArgs = JSON.createObjectNode().put("action", "type").put("text", "báo cáo quý");
        assertEquals("Đang gõ văn bản",
                ActionLabel.filter("Đang gõ văn bản", "Gõ báo cáo quý vào ô", ToolCatalog.WINDOW_INPUT_ACTION, typeArgs));
    }

    @Test void rejectsUnsafeMalformedWrongLanguageOrLeakedLabels() {
        var viOwner = "Mở trình duyệt rồi gõ mật mã";
        var enOwner = "Open browser and click search";
        var clickArgs = JSON.createObjectNode().put("action", "click").put("text", "");
        var typeArgs = JSON.createObjectNode().put("action", "type").put("text", "xin chào Hà Nội");

        // Unsupported tool
        assertNull(ActionLabel.filter("Đọc cửa sổ", viOwner, "uia_snapshot", JSON.createObjectNode()));
        // Length and word count bounds
        assertNull(ActionLabel.filter("Bấm", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Bấm vào nút màu xanh này", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Chuyển đến cửa sổ ứng dụng tiếp theo", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        // Control chars / newlines
        assertNull(ActionLabel.filter("Bấm nút\ntìm", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Bấm nút\rtìm", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        // Language mismatch
        assertNull(ActionLabel.filter("Click search button", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Bấm nút tìm", enOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        // Typed text leakage (with and without accents)
        assertNull(ActionLabel.filter("Gõ xin chào", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, typeArgs));
        assertNull(ActionLabel.filter("Đang gõ hanoi", enOwner, ToolCatalog.WINDOW_INPUT_ACTION, typeArgs));
        // URLs, domains, paths, code, account digits, refs, credentials
        assertNull(ActionLabel.filter("Mở https://a.vn", viOwner, "browser_open_in", JSON.createObjectNode()));
        assertNull(ActionLabel.filter("Mở www example", viOwner, "browser_open_in", JSON.createObjectNode()));
        assertNull(ActionLabel.filter("Mở example.com", viOwner, "browser_open_in", JSON.createObjectNode()));
        assertNull(ActionLabel.filter("Mở tệp /tmp", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Nhập mã 1234", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Bấm phần tử u12", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Bấm win_1234", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Đặt x=1", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Gõ sk-abcdef12345", viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter("Bấm nút", "", ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
        assertNull(ActionLabel.filter(null, viOwner, ToolCatalog.WINDOW_INPUT_ACTION, clickArgs));
    }

    @Test void deviceArgsStripsActionLabelWithoutMutatingOriginal() {
        ObjectNode raw = JSON.createObjectNode()
                .put("binding_id", "win_0123456789abcdef")
                .put("snapshot_id", "uia_0123456789abcdef")
                .put("ref", "u1")
                .put("action", "click")
                .put("effect_class", "LOCAL_UI")
                .put("text", "")
                .put("action_label", "Bấm nút tìm");
        var stripped = ActionLabel.deviceArgs(ToolCatalog.WINDOW_INPUT_ACTION, raw);
        assertFalse(stripped.has("action_label"));
        assertTrue(raw.has("action_label"));
        assertEquals("u1", stripped.path("ref").asText());
    }
}
