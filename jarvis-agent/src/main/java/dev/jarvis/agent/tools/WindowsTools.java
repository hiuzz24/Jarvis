package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.jarvis.agent.system.Platform;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import dev.jarvis.shared.protocol.ToolProtocol.Execute;
import dev.jarvis.shared.protocol.ToolProtocol.Output;
import dev.jarvis.shared.protocol.ToolProtocol.Result;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.util.Map;
import java.util.function.BooleanSupplier;

final class WindowsTools implements AutoCloseable {
    static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private final WindowsApplicationLauncher applications = new WindowsApplicationLauncher();
    private final WindowsFiles files = new WindowsFiles(applications);
    private final WindowsAudio audio = new WindowsAudio();
    private final WindowsMetrics metrics = new WindowsMetrics();
    private final WindowsProcessMemory processes = new WindowsProcessMemory();
    private final ManagedBrowser browser = new ManagedBrowser();
    private final Map<String, Operation> operations = Map.ofEntries(
            Map.entry("get_system_volume", (a, permit) -> audio.volume(null, null, null)),
            Map.entry("set_system_volume", (a, permit) -> audio.volume(number(a, "percent"), null, null)),
            Map.entry("adjust_system_volume", (a, permit) -> audio.volume(null, number(a, "delta"), null)),
            Map.entry("set_system_mute", (a, permit) -> audio.volume(null, null, a.get("mode"))),
            Map.entry("get_system_metrics", (a, permit) -> metrics.system()),
            Map.entry("get_disk_information", (a, permit) -> metrics.disk(a.get("drive"))),
            Map.entry("get_battery_information", (a, permit) -> metrics.battery()),
            Map.entry("get_process_memory", (a, permit) -> processes.snapshot(Integer.parseInt(a.get("limit")), a.get("name"), permit)),
            Map.entry("youtube_entities", (a, permit) -> browser.entities(a, permit)),
            Map.entry("list_allowed_roots", (a, permit) -> files.listRoots()),
            Map.entry("register_allowed_root", files::registerRoot),
            Map.entry("list_directory", (a, permit) -> files.list(a, permit)),
            Map.entry("find_files", (a, permit) -> files.find(a, permit)),
            Map.entry("open_file", (a, permit) -> files.open(a, permit)),
            Map.entry("create_directory", (a, permit) -> files.create(a, permit)),
            Map.entry("browser_open_url", (a, permit) -> browser.open(a.get("url"), false)),
            Map.entry("browser_search_web", (a, permit) -> browser.search(a.get("query"))),
            Map.entry("browser_open_tab", (a, permit) -> browser.open(a.get("url"), true)),
            Map.entry("browser_open_in", browser::openIn),
            Map.entry("youtube_find", (a, permit) -> browser.findVideo(a.get("tabId"), a.get("query"), permit)),
            Map.entry("youtube_media", (a, permit) -> browser.media(a.get("tabId"), a.get("action"), a.get("url"), permit)),
            Map.entry("browser_read_page", (a, permit) -> browser.read(a.get("tabId"))),
            Map.entry("browser_list_tabs", (a, permit) -> browser.list()),
            Map.entry("browser_close_tab", (a, permit) -> browser.closeTab(a.get("tabId"))),
            Map.entry("list_open_windows", (a, permit) -> WindowTools.INSTANCE.list(permit)),
            Map.entry("focus_window", (a, permit) -> WindowTools.INSTANCE.focus(a.get("query"), permit)),
            Map.entry("media_control", (a, permit) -> WindowTools.INSTANCE.media(a.get("action"), permit)),
            Map.entry("lock_screen", (a, permit) -> WindowTools.INSTANCE.lock(permit)),
            Map.entry("write_clipboard", (a, permit) -> WindowTools.INSTANCE.writeClipboard(a.get("text"), permit)),
            Map.entry("read_text_file", (a, permit) -> files.readText(a, permit)),
            Map.entry("close_application", (a, permit) -> WindowTools.INSTANCE.close(
                    InstalledApplications.INSTANCE.closableExecutable(a.get("applicationId"), a.get("fingerprint")), permit)));

    Result run(Execute request, BooleanSupplier permitted) {
        var id = request.requestId();
        if (!"Windows".equals(Platform.current())) return new Result(id, null, Error.UNSUPPORTED_PLATFORM);
        try {
            check(permitted);
            if (ToolProtocol.OPEN_APPLICATION.equals(request.toolCode())) {
                if (request.arguments().containsKey("applicationId")) {
                    return new Result(id, new Output(InstalledApplications.INSTANCE.launch(
                            request.arguments().get("applicationId"), request.arguments().get("fingerprint"), permitted)), null);
                }
                String key = request.arguments().get("appKey");
                return new Result(id, new Output(key, true, applications.launch(key, null, permitted)), null);
            }
            var action = operations.get(request.toolCode());
            if (action == null) throw new ToolFailure(Error.UNSUPPORTED_TOOL);
            return new Result(id, new Output(action.run(request.arguments(), permitted)), null);
        } catch (ToolFailure failure) {
            return new Result(id, null, failure.code);
        } catch (NoSuchFileException missing) {
            return new Result(id, null, Error.FILE_NOT_FOUND);
        } catch (AccessDeniedException | SecurityException denied) {
            return new Result(id, null, Error.ACCESS_DENIED);
        } catch (FileAlreadyExistsException existing) {
            return new Result(id, null, Error.ALREADY_EXISTS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Result(id, null, Error.CANCELLED);
        } catch (IOException | RuntimeException | LinkageError failed) {
            return new Result(id, null, Error.NATIVE_ERROR);
        } catch (Exception failed) {
            return new Result(id, null, Error.NATIVE_ERROR);
        }
    }

    static void check(BooleanSupplier permitted) {
        if (!permitted.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new ToolFailure(Error.CANCELLED);
    }

    private static int number(Map<String, String> args, String key) { return Integer.parseInt(args.get(key)); }

    @Override public void close() { browser.close(); InstalledApplications.INSTANCE.stopDiscovery(); }

    @FunctionalInterface
    private interface Operation {
        JsonNode run(Map<String, String> arguments, BooleanSupplier permitted) throws Exception;
    }
}
