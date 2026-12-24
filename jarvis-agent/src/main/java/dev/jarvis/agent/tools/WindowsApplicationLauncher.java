package dev.jarvis.agent.tools;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.win32.StdCallLibrary;
import dev.jarvis.shared.protocol.ToolProtocol.Error;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class WindowsApplicationLauncher {
    private final ManagedCodeDrafts drafts;
    WindowsApplicationLauncher(){this(null);}
    WindowsApplicationLauncher(ManagedCodeDrafts drafts){this.drafts=drafts;}
    private static final Map<String, String> EXECUTABLES = Map.of("notepad", "notepad.exe", "calculator", "calc.exe",
            "chrome", "chrome.exe", "vscode", "Code.exe", "intellij", "idea64.exe");

    long launch(String key, Path document) {
        return launch(key, document, null);
    }

    long launch(String key, Path document, java.util.function.BooleanSupplier permit) {
        Path executable = resolve(key);
        var command = new ArrayList<>(List.of(executable.toString()));
        if (document != null) command.add(document.toString());
        boolean browser = InstalledApplications.isBrowserExecutable(executable);
        var before = browser ? BrowserWindowActivator.INSTANCE.snapshotHandles() : java.util.Set.<Long>of();
        try {
            long pid = new ProcessBuilder(command).directory(executable.getParent().toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start().pid();
            if (browser) BrowserWindowActivator.INSTANCE.bringToFront(executable, pid, before, permit);
            return pid;
        } catch (IOException | SecurityException failed) {
            throw new ToolFailure(Error.LAUNCH_FAILED);
        }
    }

    com.fasterxml.jackson.databind.JsonNode isolatedDraft(java.util.function.BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        if (updatePending()) throw new ToolFailure(Error.CONTENT_NOT_READY);
        Path executable=resolve("vscode");
        if(!WindowsSignature.trusted(executable))throw new ToolFailure(Error.EXECUTABLE_UNAVAILABLE);
        String id=java.util.UUID.randomUUID().toString().replace("-", "").substring(0,12);
        String query="NEXA_DRAFT_"+id;
        Path base=Path.of(System.getenv("LOCALAPPDATA"),"NEXA","managed-drafts");
        Files.createDirectories(base);
        if(Files.isSymbolicLink(base))throw new ToolFailure(Error.ACCESS_DENIED);
        Path folder=Files.createDirectory(base.resolve(id)),user=Files.createDirectories(folder.resolve("profile/User"));
        var prefs=WindowsTools.JSON.objectNode().put("editor.accessibilitySupport","on").put("workbench.startupEditor","none")
            .put("workbench.editor.enablePreview",false).put("window.title",query+" - "+"$"+"{activeEditorShort} - "+"$"+"{appName}")
            .put("update.mode","none").put("extensions.autoUpdate",false).put("extensions.autoCheckUpdates",false)
            .put("telemetry.telemetryLevel","off").put("workbench.enableExperiments",false)
            .put("chat.disableAIFeatures",true);
        Files.writeString(user.resolve("settings.json"),prefs.toString());
        Path first=Files.writeString(folder.resolve(query+"_A.txt"),""),second=Files.writeString(folder.resolve(query+"_B.txt"),"");
        WindowsTools.check(permit);
        int debugPort=drafts==null?0:ManagedCodeDrafts.freePort();
        ProcessBuilder builder=new ProcessBuilder(new ArrayList<>(draftCommand(executable,folder,first,second)))
            .directory(folder.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().keySet().removeIf(k->!java.util.Set.of("systemroot","windir","path","localappdata","appdata","userprofile","username","computername","temp","tmp","programfiles","programfiles(x86)","programw6432","homedrive","homepath","lang").contains(k.toLowerCase(Locale.ROOT)));
        if(debugPort>0){builder.command().add("--remote-debugging-address=127.0.0.1");builder.command().add("--remote-debugging-port="+debugPort);}
        java.time.Instant launched=java.time.Instant.now();startWithoutActivation(builder);
        long actual=0,deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(12);
        var windows=new BrowserWindowActivator.Win32NativeWindows();
        while(System.nanoTime()<deadline){WindowsTools.check(permit);for(var w:windows.listTopLevelWindows())if(w.visible()&&!w.toolWindow()&&!w.owned()&&w.title().contains(query)){
            try{var info=ProcessHandle.of(w.pid()).orElseThrow().info();if(Path.of(w.exePath()).toRealPath().equals(executable.toRealPath())&&info.startInstant().orElse(java.time.Instant.MIN).isAfter(launched.minusSeconds(1)))actual=w.pid();}catch(Exception ignored){}
        }if(actual>0)break;try{Thread.sleep(100);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("Draft launch interrupted");}}
        if(actual==0)throw new ToolFailure(updatePending()?Error.CONTENT_NOT_READY:Error.LAUNCH_FAILED);
        System.out.println("NEXA draft startup phase=WINDOW_READY");
        var inspector=new WindowsUiaInspector(java.util.List::of);boolean ready=waitForDraftEditor(permit,()->draftEditorReady(inspector.snapshot(query,permit),query),WindowsApplicationLauncher::pauseDraft);
        if(!ready)throw new ToolFailure(Error.LAUNCH_FAILED);
        System.out.println("NEXA draft startup phase=UIA_READY");
        if(drafts!=null)drafts.register((int)actual,executable,folder,query,debugPort,permit);
        System.out.println("NEXA draft startup phase=APP_BINDING_READY");
        return WindowsTools.JSON.objectNode().put("appKey","vscode").put("started",true).put("processId",actual).put("isolatedDraft",true).put("windowQuery",query);
    }
    // The Windows installer owns this mutex. Never take ownership or signal the updater.
    interface UpdateState extends StdCallLibrary {
        com.sun.jna.platform.win32.WinNT.HANDLE OpenMutexW(int access, boolean inherit, com.sun.jna.WString name);
    }
    static boolean updatePending() {
        return mutexPresent("vscode-updating");
    }
    static boolean mutexPresent(String name) {
        var api=Native.load("kernel32",UpdateState.class);
        var handle=api.OpenMutexW(0x00100000,false,new com.sun.jna.WString(name));
        if(handle==null) return Native.getLastError()==5;
        com.sun.jna.platform.win32.Kernel32.INSTANCE.CloseHandle(handle);
        return true;
    }
    static boolean draftEditorReady(com.fasterxml.jackson.databind.JsonNode snapshot,String query) { String status=snapshot.path("status").asText(); if("PRIVATE".equals(status)||"UAC_SECURE_DESKTOP".equals(status))throw new ToolFailure(Error.ACCESS_DENIED); if(!"OK".equals(status))return false; for(var ref:snapshot.path("refs"))if("edit".equals(ref.path("k").asText())&&ref.path("n").asText().startsWith(query))return true; return false; }
    @FunctionalInterface interface DraftProbe { boolean ready() throws Exception; }
    @FunctionalInterface interface DraftPause { void run() throws Exception; }
    static boolean waitForDraftEditor(java.util.function.BooleanSupplier permit, DraftProbe probe, DraftPause pause) throws Exception {
        for(int attempt=0;attempt<3;attempt++) { WindowsTools.check(permit); try { if(probe.ready()) return true; } catch(ToolFailure unavailable) { System.out.println("NEXA draft startup phase=UIA_WAIT attempt="+(attempt+1)); if(unavailable.code==Error.ACCESS_DENIED||attempt==2)throw unavailable; } if(attempt<2) { WindowsTools.check(permit); pause.run(); } }
        return false;
    }
    static void pauseDraft() throws IOException { try { Thread.sleep(500); } catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IOException("Draft launch interrupted",interrupted); } }

    /** Keep fresh draft storage, including recent Code shared/agent storage, out of the Owner profile. */
    static List<String> draftCommand(Path executable,Path folder,Path first,Path second) {
        var command=new ArrayList<>(List.of(executable.toString(),"--new-window","--disable-extensions","--force-renderer-accessibility"));
        for(var entry:List.of(Map.entry("user-data-dir","profile"),Map.entry("extensions-dir","extensions"),
                Map.entry("shared-data-dir","shared-data"),Map.entry("agents-user-data-dir","agents-profile"),
                Map.entry("agents-extensions-dir","agents-extensions"),Map.entry("agent-plugins-dir","agent-plugins"))) {
            command.add("--"+entry.getKey());command.add(folder.resolve(entry.getValue()).toString());
        }
        command.add(first.toString());command.add(second.toString());return List.copyOf(command);
    }
    static String fixedArgument(String value) {
        if(value.indexOf('"')>=0||value.indexOf('\0')>=0||value.endsWith("\\"))throw new IllegalArgumentException("Invalid fixed launch argument");
        return "\""+value+"\"";
    }
    private static void startWithoutActivation(ProcessBuilder builder)throws IOException {
        var startup=new com.sun.jna.platform.win32.WinBase.STARTUPINFO();startup.cb=new com.sun.jna.platform.win32.WinDef.DWORD(startup.size());
        startup.dwFlags=1;startup.wShowWindow=new com.sun.jna.platform.win32.WinDef.WORD(4); // SW_SHOWNOACTIVATE
        var process=new com.sun.jna.platform.win32.WinBase.PROCESS_INFORMATION();
        var sorted=new java.util.TreeMap<String,String>(String.CASE_INSENSITIVE_ORDER);sorted.putAll(builder.environment());
        StringBuilder block=new StringBuilder();sorted.forEach((k,v)->block.append(k).append('=').append(v).append('\0'));block.append('\0');
        byte[] bytes=block.toString().getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        try(var memory=new com.sun.jna.Memory(bytes.length)) {
            memory.write(0,bytes,0,bytes.length);
            String command=builder.command().stream().map(WindowsApplicationLauncher::fixedArgument).collect(java.util.stream.Collectors.joining(" "));
            if(!com.sun.jna.platform.win32.Kernel32.INSTANCE.CreateProcess(builder.command().getFirst(),command,null,null,false,new com.sun.jna.platform.win32.WinDef.DWORD(0x400),memory,builder.directory().toString(),startup,process))throw new IOException("Draft CreateProcess failed");
            com.sun.jna.platform.win32.Kernel32.INSTANCE.CloseHandle(process.hThread);com.sun.jna.platform.win32.Kernel32.INSTANCE.CloseHandle(process.hProcess);
        }
    }
    Path resolve(String key) {
        String name = EXECUTABLES.get(key);
        if (name == null) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        if (key.equals("notepad") || key.equals("calculator")) {
            Path system = systemDirectory();
            Path file = checked(system.resolve(name), name, List.of(system));
            if (file != null) return file;
            throw new ToolFailure(Error.EXECUTABLE_UNAVAILABLE);
        }
        var roots = new ArrayList<Path>();
        for (String variable : List.of("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA")) {
            String value = System.getenv(variable);
            if (value != null && !value.isBlank()) roots.add(Path.of(value));
        }
        String registry = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\" + name;
        for (var hive : List.of(WinReg.HKEY_LOCAL_MACHINE, WinReg.HKEY_CURRENT_USER)) {
            try {
                String raw = Advapi32Util.registryGetStringValue(hive, registry, "").strip();
                if (raw.length() > 1 && raw.startsWith("\"") && raw.endsWith("\"")) raw = raw.substring(1, raw.length() - 1);
                Path file = checked(Path.of(raw), name, roots);
                if (file != null) return file;
            } catch (RuntimeException unavailable) {
                // Continue with trusted installation locations.
            }
        }
        for (Path root : roots) {
            List<Path> candidates = switch (key) {
                case "chrome" -> List.of(root.resolve("Google/Chrome/Application").resolve(name));
                case "vscode" -> List.of(root.resolve("Microsoft VS Code").resolve(name),
                        root.resolve("Programs/Microsoft VS Code").resolve(name));
                case "intellij" -> ideaCandidates(root, name);
                default -> List.of();
            };
            for (Path candidate : candidates) {
                Path file = checked(candidate, name, roots);
                if (file != null) return file;
            }
        }
        if ("vscode".equals(key)) {
            Path portable = vsCodeOnPath();
            if (portable != null) return portable;
        }
        throw new ToolFailure(Error.EXECUTABLE_UNAVAILABLE);
    }

    private static Path vsCodeOnPath() {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String entry : path.split(";")) {
            try {
                Path bin = Path.of(entry.strip().replace("\"", ""));
                Path install = bin.getParent();
                if (install == null || install.getFileName() == null || !bin.isAbsolute()
                        || !"bin".equalsIgnoreCase(bin.getFileName().toString())
                        || !"Microsoft VS Code".equalsIgnoreCase(install.getFileName().toString())) continue;
                Path file = checked(install.resolve("Code.exe"), "Code.exe", List.of(install));
                if (file != null && WindowsSignature.trusted(file)) return file;
            } catch (RuntimeException | LinkageError unavailable) {
                // An untrusted or unsupported PATH entry cannot be used.
            }
        }
        return null;
    }

    private static List<Path> ideaCandidates(Path root, String name) {
        var candidates = new ArrayList<Path>();
        for (Path parent : List.of(root.resolve("JetBrains"), root.resolve("Programs"),
                root.resolve("JetBrains/Toolbox/apps"))) {
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var dirs = Files.list(parent)) {
                dirs.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).matches("(intellij|idea).*"))
                        .limit(30).forEach(path -> candidates.add(path.resolve("bin").resolve(name)));
            } catch (IOException unavailable) {
                // This installation location is inaccessible.
            }
        }
        return candidates;
    }

    static Path checked(Path candidate, String expected, List<Path> roots) {
        if (!candidate.isAbsolute() || candidate.toString().startsWith("\\\\") || candidate.getFileName() == null
                || !expected.equalsIgnoreCase(candidate.getFileName().toString())
                || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            Path real = candidate.toRealPath();
            if (!expected.equalsIgnoreCase(real.getFileName().toString())) return null;
            for (Path root : roots) {
                if (Files.isDirectory(root) && real.startsWith(root.toRealPath())) return real;
            }
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
        return null;
    }

    private static Path systemDirectory() {
        var kernel = Native.load("kernel32", SystemDirectories.class);
        char[] directory = new char[32_768];
        int length = kernel.GetSystemDirectoryW(directory, directory.length);
        if (length == 0 || length >= directory.length) throw new ToolFailure(Error.EXECUTABLE_UNAVAILABLE);
        return Path.of(Native.toString(directory));
    }

    private interface SystemDirectories extends StdCallLibrary {
        int GetSystemDirectoryW(char[] buffer, int size);
    }
}
