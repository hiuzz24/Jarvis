package dev.jarvis.agent.tools;
import java.nio.file.Path;
import java.util.Set;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
/** Protect our actual processes and OS images, not every Java application. */
final class NexaProcessIdentity {
 static boolean protectedProcess(WindowCandidate w,long ownPid){
  if(w.pid()==ownPid)return true;
  try{
   Path exe=Path.of(w.exePath()).toAbsolutePath().normalize();String windows=System.getenv("SystemRoot");
   if(windows!=null&&exe.startsWith(Path.of(windows).toAbsolutePath().normalize())&&Set.of("dwm","winlogon","csrss","lsass","services","svchost","credentialuibroker","logonui").contains(WindowsUiaInspector.appStem(w.exePath())))return true;
   Path root=Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
   if(orb(w.exePath()))return true;
   var info=ProcessHandle.of(w.pid()).map(ProcessHandle::info).orElse(null);if(info==null)return false;
   var args=info.arguments().orElse(new String[0]);
   for(int i=0;i+1<args.length;i++)if("-jar".equals(args[i])){
    Path jar=Path.of(args[i+1]).toAbsolutePath().normalize();
    if(jar.equals(root.resolve("jarvis-agent/target/jarvis-agent-0.0.1.jar"))||jar.equals(root.resolve("jarvis-server/target/jarvis-server-0.0.1.jar")))return true;
   }
  }catch(RuntimeException unavailable){return false;}
  return false;
 }
 /** The installed Orb and any isolated candidate Orb both live under the working root. */
 static boolean orb(String exePath){
  try{
   Path exe=Path.of(exePath).toAbsolutePath().normalize();
   return exe.getFileName()!=null&&exe.getFileName().toString().equalsIgnoreCase("JARVIS.exe")
     &&exe.startsWith(Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize());
  }catch(RuntimeException invalid){return false;}
 }
 private NexaProcessIdentity(){}
}
