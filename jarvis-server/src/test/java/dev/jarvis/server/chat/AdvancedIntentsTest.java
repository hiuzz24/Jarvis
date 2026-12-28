package dev.jarvis.server.chat;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdvancedIntentsTest {
    @Test
    void routesWebsiteAliasesAndNaturalCommandsWithoutGuessing() {
        assertWebsite("Mở YouTube cho tôi.", "https://www.youtube.com/");
        assertWebsite("Jarvis, please open You Tube for me!", "https://www.youtube.com/");
        assertWebsite("hãy open website YT giúp tôi", "https://www.youtube.com/");
        assertWebsite("Visit Google please", "https://www.google.com/");
        assertWebsite("Mở trang Git Hub", "https://github.com/");
        assertWebsite("Go to Stack Overflow.", "https://stackoverflow.com/");
        assertEquals("intellij", AdvancedIntents.match("Please mở IntelliJ cho mình.").arguments().path("appKey").asText());
        assertEquals(10, AdvancedIntents.match("Please set âm lượng to 10%.").arguments().path("percent").asInt());
        for (String input : new String[] {"Đừng mở YouTube.", "Mở YouTube?", "Bạn có thể mở YouTube không?",
                "Mở YouTube như thế nào?", "Hướng dẫn tôi mở YouTube.", "YouTube là gì?",
                "Do not open GitHub", "How do I open Google?", "Mở YouTube hoặc GitHub."}) {
            assertNull(AdvancedIntents.match(input), input);
        }
        assertTrue(AdvancedIntents.websiteChoice("Mở YouTube hoặc GitHub."));
    }

    @Test
    void routesLocalBatteryQuestionsWithoutCloudConsent() {
        for (String input : new String[] {"Máy tính còn bao nhiêu pin?", "Kiểm tra dung lượng pin giúp tôi.",
                "Pin máy tôi còn bao nhiêu phần trăm?", "pin còn bao nhiêu", "kiem tra phan tram pin",
                "Dung lượng pin hiện tại?", "Xem trạng thái pin của máy tính."}) {
            var proposal = AdvancedIntents.match(input);
            assertNotNull(proposal, input);
            assertEquals("get_battery_information", proposal.code(), input);
            assertTrue(proposal.arguments().isEmpty(), input);
            assertTrue(AdvancedIntents.local(input, false), input);
        }
        assertNull(AdvancedIntents.match("Đừng kiểm tra pin."));
        assertNull(AdvancedIntents.match("Dung lượng pin iPhone 16 là bao nhiêu?"));
        assertNull(AdvancedIntents.match("Dung lượng pin đo bằng đơn vị gì?"));
    }

    private static void assertWebsite(String input, String expected) {
        var proposal = AdvancedIntents.match(input);
        assertNotNull(proposal, input);
        assertEquals("browser_open_url", proposal.code());
        assertEquals(expected, proposal.arguments().path("url").asText());
    }

    @Test
    void routesExactCommandsWithTypedArguments() {
        var naturalVolume = AdvancedIntents.match("chỉnh âm lượng thành 40");
        assertEquals("set_system_volume", naturalVolume.code());
        assertEquals(40, naturalVolume.arguments().path("percent").intValue());
        assertEquals(40, AdvancedIntents.match("Điều chỉnh âm lượng về 40 phần trăm.").arguments().path("percent").intValue());
        assertNull(AdvancedIntents.match("Đừng chỉnh âm lượng thành 40."));
        assertNull(AdvancedIntents.match("Chỉnh âm lượng thành 40?"));
        assertTrue(AdvancedIntents.unresolvedAudioCommand("Chỉnh âm lượng thành 400"));
        assertEquals("intellij", AdvancedIntents.match("Jarvis, mở IntelliJ IDEA.").arguments().path("appKey").asText());
        var volume = AdvancedIntents.match("Giảm âm lượng xuống 30%.");
        assertEquals("set_system_volume", volume.code());
        assertEquals(30, volume.arguments().path("percent").intValue());
        assertEquals("get_system_metrics", AdvancedIntents.match("Tôi còn bao nhiêu RAM?").code());
        assertEquals("find_files", AdvancedIntents.match("Tìm file báo cáo trong Documents.").code());
        assertEquals("Java Projects", AdvancedIntents.match("Tạo thư mục Java Projects trong Documents.").arguments()
                .path("folderName").asText());
        assertEquals("Spring Boot Security", AdvancedIntents.match("Jarvis, mở Chrome và tìm kiếm Spring Boot Security.")
                .arguments().path("query").asText());
        assertTrue(AdvancedIntents.summary("Jarvis, tóm tắt trang này."));
    }

    @Test
    void partialOutputCanKeepSourceFactsButNotClaimsOfAnUnconfirmedAction() {
        assertTrue(ChatText.unverifiedPartialAction("Có một lựa chọn. **Đã bấm** vào nút."));
        assertTrue(ChatText.unverifiedPartialAction("Mình đã tua tới vị trí yêu cầu."));
        assertTrue(ChatText.unverifiedPartialAction("I have clicked the button."));
        assertFalse(ChatText.unverifiedPartialAction("Đọc được tiêu đề. Chưa xác minh vị trí."));
        assertFalse(ChatText.unverifiedPartialAction("Cần bấm vào nút để đọc thêm."));
    }

    @Test
    void identifiesUnverifiedDeviceClaimsInCloudText() {
        assertTrue(ChatText.claimsDeviceAction("Đã thực hiện. Âm lượng của bạn đã được điều chỉnh thành 40%."));
        assertTrue(ChatText.claimsDeviceAction("**Đã điều chỉnh thành 40%.**"));
        assertTrue(ChatText.claimsDeviceAction("YouTube has been opened."));
        assertTrue(ChatText.claimsDeviceAction("I've set the volume to 40%."));
        assertFalse(ChatText.claimsDeviceAction("Bạn có thể mở YouTube từ trình duyệt."));
        assertFalse(ChatText.claimsDeviceAction("Xin chào."));
    }

    @Test
    void rejectsAmbiguousAndUnsafeCommands() {
        assertNull(AdvancedIntents.match("Đừng mở Calculator."));
        assertNull(AdvancedIntents.match("Mở Calculator và chạy PowerShell"));
        assertNull(AdvancedIntents.match("Đặt âm lượng 111%."));
        assertNull(AdvancedIntents.match("Tạo thư mục ../escape trong Documents."));
        assertNull(AdvancedIntents.match("Mở Code."));
        assertTrue(AdvancedIntents.clarification("Mở Code."));
        assertTrue(AdvancedIntents.clarification("Xóa toàn bộ Downloads."));
        assertNull(AdvancedIntents.match("Xóa toàn bộ Downloads."));
    }
}
