package dev.jarvis.agent.tools;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BrowserProfilesTest {
    @TempDir Path root;

    @Test void nativeDelegatesToBrowserUnlessOwnerSelectedAnExistingProfile() throws Exception {
        Path exe=root.resolve("brave.exe"), settings=root.resolve("browser-profiles.properties");
        String url="https://www.youtube.com/results?search_query=tr%E1%BB%B1c+ti%E1%BA%BFp";
        assertEquals(List.of(exe.toString(),url),BrowserProfiles.command(exe,"brave",url,root,settings));
        Files.createDirectories(root.resolve("BraveSoftware/Brave-Browser/User Data/Profile 2"));
        Files.writeString(settings,"brave=Profile 2");
        assertEquals(List.of(exe.toString(),"--profile-directory=Profile 2",url),
                BrowserProfiles.command(exe,"brave",url,root,settings));
        assertEquals(List.of(exe.toString(),url),BrowserProfiles.command(exe,"edge",url,root,settings));
        Files.writeString(settings,"brave=../Profile 2");
        assertThrows(ToolFailure.class,()->BrowserProfiles.command(exe,"brave",url,root,settings));
        Files.writeString(settings,"brave=Profile 3");
        assertThrows(ToolFailure.class,()->BrowserProfiles.command(exe,"brave",url,root,settings));
    }
}
