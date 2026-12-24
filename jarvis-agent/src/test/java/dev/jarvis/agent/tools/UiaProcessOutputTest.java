package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;import java.nio.file.Path;import static org.junit.jupiter.api.Assertions.*;
class UiaProcessOutputTest {
 public static void main(String[] args)throws Exception{if(args[0].equals("wait")){Thread.sleep(10000);return;}System.out.print("x".repeat(Integer.parseInt(args[0])));}
 Process child(String mode)throws Exception{return new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString(),"-cp",System.getProperty("java.class.path"),getClass().getName(),mode).redirectError(ProcessBuilder.Redirect.DISCARD).start();}
 @Test void drainsMoreThanWindowsPipeCapacityBeforeWaitingForExit()throws Exception{var p=child("40000");var result=WindowsUiaInspector.PowerShellUiaBackend.awaitOutput(p,new byte[0],()->true,5);assertEquals(0,result.exitCode());assertEquals(40000,result.stdout().length());assertFalse(p.isAlive());}
 @Test void oversizeOutputIsRejectedAndChildIsStopped()throws Exception{var p=child(Integer.toString(dev.jarvis.shared.protocol.AgentProtocol.MAX_MESSAGE_BYTES+1));assertThrows(ToolFailure.class,()->WindowsUiaInspector.PowerShellUiaBackend.awaitOutput(p,new byte[0],()->true,5));assertTrue(p.waitFor(2,java.util.concurrent.TimeUnit.SECONDS));}
 @Test void deadlineIncludesBlockedStdinWriter()throws Exception{var p=child("wait");try{assertTimeoutPreemptively(java.time.Duration.ofSeconds(4),()->{var failure=assertThrows(ToolFailure.class,()->WindowsUiaInspector.PowerShellUiaBackend.awaitOutput(p,new byte[200000],()->true,2));assertEquals(dev.jarvis.shared.protocol.ToolProtocol.Error.DEADLINE_EXCEEDED,failure.code);});}finally{p.destroyForcibly();}}
 @Test void cancellationStopsChild()throws Exception{var p=child("wait");assertThrows(ToolFailure.class,()->WindowsUiaInspector.PowerShellUiaBackend.awaitOutput(p,new byte[0],()->false,5));assertTrue(p.waitFor(2,java.util.concurrent.TimeUnit.SECONDS));}
}
