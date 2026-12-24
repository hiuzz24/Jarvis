package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.BrowserWindowActivator.WindowInfo;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Only native patterns on a named, unambiguous document window. No input injection. */
final class ComputerControl {
    private ComputerControl() {}

    static boolean acceptsApp(String name) {
        return "notepad".equalsIgnoreCase(name) || "winword".equalsIgnoreCase(name);
    }

    static boolean surface(String app,String query) {
        String name=switch (app.toLowerCase(java.util.Locale.ROOT)){
            case "brave" -> "Brave";
            case "msedge" -> "Edge";
            case "chrome" -> "Chrome";
            case "firefox" -> "Firefox";
            case "explorer" -> "Explorer";
            case "calculatorapp","calc" -> "Calculator";
            default -> "";
        };
        return !name.isEmpty() && name.equals(query);
    }

    static boolean requiresTab(String executable) {
        var app = WindowTools.appName(executable).toLowerCase(java.util.Locale.ROOT);
        return Set.of("brave", "chrome", "msedge", "firefox").contains(app);
    }

    static boolean matches(String app, String query) {
        return acceptsApp(app) && ("Notepad".equalsIgnoreCase(app) ? "Notepad" : "Word").equalsIgnoreCase(query);
    }

    static boolean apply(WindowInfo window, String action, Runnable check) throws InterruptedException {
        if (!acceptsApp(WindowTools.appName(window.exePath())) || window.iconic()
                || !Set.of("scroll_up","scroll_down","tab_next","tab_previous").contains(action))
            throw new ToolFailure(Error.ACCESS_DENIED);
        return "verified".equals(run(window, action, check, false));
    }

    static com.fasterxml.jackson.databind.JsonNode inspectSurface(WindowInfo window,String query,Runnable check) throws InterruptedException {
        if(!surface(WindowTools.appName(window.exePath()),query)||window.iconic())throw new ToolFailure(Error.ACCESS_DENIED);
        return summary(run(window,"inspect",check,true),"inspect");
    }

    static com.fasterxml.jackson.databind.JsonNode assist(WindowInfo window, String action, Runnable check) throws InterruptedException {
        if (!acceptsApp(WindowTools.appName(window.exePath())) || window.iconic()
                || !Set.of("inspect","focus_editor").contains(action)) throw new ToolFailure(Error.ACCESS_DENIED);
        return summary(run(window,action,check,true),action);
    }

    static com.fasterxml.jackson.databind.node.ObjectNode summary(String receipt, String action) {
        if (!receipt.matches("(?:[0-9]{1,3},){4}[01]")) throw new ToolFailure(Error.NATIVE_ERROR);
        var values=receipt.split(",");
        boolean focused="1".equals(values[4]);
        if (focused && !"1".equals(values[2]) || !focused && "focus_editor".equals(action))
            throw new ToolFailure(Error.NATIVE_ERROR);
        return WindowsTools.JSON.objectNode().put("buttons",Integer.parseInt(values[0]))
                .put("inputs",Integer.parseInt(values[1])).put("documents",Integer.parseInt(values[2]))
                .put("tabs",Integer.parseInt(values[3])).put("focused",focused);
    }

    private static String run(WindowInfo window, String action, Runnable check, boolean overview) throws InterruptedException {
        check.run();
        try (var script = ComputerControl.class.getResourceAsStream("/window-pattern.ps1")) {
            if (script == null) throw new ToolFailure(Error.NATIVE_ERROR);
            var shell = Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe");
            var code = new String(script.readAllBytes(), StandardCharsets.UTF_8);
            var builder = new ProcessBuilder(shell.toString(),"-NoProfile","-NonInteractive","-EncodedCommand",
                    Base64.getEncoder().encodeToString(code.getBytes(StandardCharsets.UTF_16LE)));
            var env = builder.environment();
            env.keySet().removeIf(k -> !Set.of("systemroot","windir","temp","tmp","userprofile","localappdata","appdata","path")
                    .contains(k.toLowerCase(java.util.Locale.ROOT)));
            env.put("PSModulePath",shell.getParent().resolve("Modules").toString());
            env.put("NEXA_WINDOW",Long.toString(window.hwnd()));
            env.put("NEXA_WINDOW_PID",Long.toString(window.pid()));
            env.put("NEXA_WINDOW_ACTION",action);
            if ("inspect".equals(action) && requiresTab(window.exePath()))
                env.put("NEXA_REQUIRE_TAB","1");
            var process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                long end = System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
                boolean released = false;
                while (System.nanoTime()<end) {
                    if (!released || overview) check.run();
                    if (!released && process.getInputStream().available()>0) {
                        if (process.getInputStream().read()!='R') throw new ToolFailure(Error.NATIVE_ERROR);
                        check.run();
                        if (System.nanoTime()>=end) break;
                        try (var input=process.getOutputStream()) {
                            input.write("apply\n".getBytes(StandardCharsets.US_ASCII));
                        }
                        released=true;
                    }
                    if (process.waitFor(30,TimeUnit.MILLISECONDS)) {
                        if (process.exitValue()==3) throw new ToolFailure(Error.WINDOW_NOT_FOUND);
                        if (released && process.exitValue()==0) {
                            if (overview) check.run();
                            return overview ? new String(process.getInputStream().readNBytes(32),StandardCharsets.US_ASCII).strip()
                                    : "verified";
                        }
                        if (released && process.exitValue()==4 && !overview) return "unverified";
                        throw new ToolFailure(Error.NATIVE_ERROR);
                    }
                }
                throw new ToolFailure(Error.DEADLINE_EXCEEDED);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        } catch (IOException e) {
            throw new ToolFailure(Error.NATIVE_ERROR);
        }
    }
}
