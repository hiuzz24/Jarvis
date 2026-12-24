package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Address-bar readback only. No tab titles, document text or personal URLs leave Windows. */
final class BraveSite {
    private BraveSite() {}
    record Observation(int code,String state) {}
    static JsonNode open(Map<String,String> args, BooleanSupplier permit) throws Exception {
        String url=args.get("url"), id=args.get("applicationId"), fp=args.get("fingerprint");
        boolean youtube=BrowserDestination.YOUTUBE.equals(url);
        if(!"normal".equals(args.get("mode")) || !"brave".equals(args.get("browser"))
                || !(youtube || BrowserDestination.MESSAGES.equals(url))) throw new ToolFailure(Error.INVALID_ARGUMENTS);
        Path exe=InstalledApplications.INSTANCE.withBrowser(id,fp,"brave",permit,path->path);
        var result=probe(exe,youtube,false,permit);
        long pid=0;
        if(result.code()==10) {
            WindowsTools.check(permit);
            pid=InstalledApplications.INSTANCE.openBrowser(id,fp,"brave",url,permit);
            result=probe(exe,youtube,true,permit);
        }
        WindowsTools.check(permit);
        var receipt=WindowsTools.JSON.objectNode().put("url",url).put("browser","brave").put("applicationId",id);
        if(result.code()!=0) {
            if(pid>0)return receipt.put("launchPid",pid);
            throw new ToolFailure(Error.CONTENT_NOT_READY);
        }
        return receipt.put("navigationReceipt",result.state());
    }
    private static Observation probe(Path exe, boolean youtube, boolean verify,BooleanSupplier permit) throws Exception {
        String script;
        try(var in=BraveSite.class.getResourceAsStream("/brave-site.ps1")){
            script=new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8);
        }
        var shell=Path.of(System.getenv("SystemRoot"),"System32","WindowsPowerShell","v1.0","powershell.exe");
        var builder=new ProcessBuilder(shell.toString(),"-NoProfile","-NonInteractive","-EncodedCommand",
                Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE)));
        builder.environment().put("PSModulePath",shell.getParent().resolve("Modules").toString());
        builder.environment().put("NEXA_VERIFIED_BROWSER",exe.toString());
        builder.environment().put("NEXA_SITE",youtube?"youtube":"messages");
        builder.environment().put("NEXA_OP",verify?"verify":"select");
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        WindowsTools.check(permit);
        Process p=builder.start();
        try {
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(13);
            while(!p.waitFor(80,TimeUnit.MILLISECONDS)){
                WindowsTools.check(permit);
                if(System.nanoTime()>end) throw new ToolFailure(Error.CONTENT_NOT_READY);
            }
            String line=new String(p.getInputStream().readNBytes(80),StandardCharsets.US_ASCII).strip();
            if(p.exitValue()!=0)return new Observation(p.exitValue(),"");
            if(!line.matches("(CURRENT|SELECTED|OPENED) [0-9]{1,4} [0-9]{1,4}"))throw new ToolFailure(Error.CONTENT_NOT_READY);
            System.out.println("NEXA Brave site readback "+line);
            return new Observation(0,line.split(" ")[0]);
        } finally {p.destroyForcibly();}
    }
}
