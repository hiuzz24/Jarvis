package dev.jarvis.agent.tools;

import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfEnvironmentVariable(named = "NEXA_BATCH3_WINDOWS_SMOKE", matches = "1")
class WebCommandsWindowsTest {
    @Test void fixedSearchAndVideoKeystrokeInDisposableBrave() {
        var exe = Path.of("C:/Program Files/BraveSoftware/Brave-Browser/Application/brave.exe");
        try (var tools = Playwright.create(new Playwright.CreateOptions()
                .setEnv(java.util.Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
             var browser = tools.chromium().launch(new BrowserType.LaunchOptions().setExecutablePath(exe)
                     .setHeadless(true).setArgs(List.of("--mute-audio", "--no-first-run")))) {
            Page page = browser.newPage();
            var response = page.navigate(BrowserDestination.siteSearch("github", "Spring Boot"),
                    new Page.NavigateOptions().setTimeout(12000).setWaitUntil(com.microsoft.playwright.options.WaitUntilState.DOMCONTENTLOADED));
            assertNotNull(response);
            assertTrue(response.ok() && page.url().startsWith("https://github.com/search?"));

            page.route("https://www.youtube.com/watch?*", route -> route.fulfill(new com.microsoft.playwright.Route.FulfillOptions()
                    .setContentType("text/html").setBody("""
                        <div id="movie_player" tabindex="0"><video class="html5-main-video"></video></div>
                        <script>
                          document.getElementById('movie_player').addEventListener('keydown',
                              (event) => { document.body.dataset.received = event.key; });
                        </script>
                        """)));
            page.navigate("https://www.youtube.com/watch?v=jNQXAC9IVRw");
            assertTrue(ManagedBrowser.sendVideoCommand(page, page.url(), "seek_forward", () -> true).path("sent").asBoolean());
            assertEquals("l", page.evaluate("document.body.dataset.received"));
            assertThrows(ToolFailure.class, () -> ManagedBrowser.sendVideoCommand(page, page.url(), "Control+L", () -> true));
            assertEquals("l", page.evaluate("document.body.dataset.received"));
        }
    }

    @Test void windowsMediaReadExposesOnlyTitleAndArtist() throws Exception {
        assertTrue(ToolCatalog.validOutput("media_now_playing", MediaNowPlaying.read(() -> true)));
    }
}
