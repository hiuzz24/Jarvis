package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class DraftStorageIsolationTest {
 @Test void allMutableCodeStorageIsConfinedToFreshDraft() {
  Path folder=Path.of("D:/jarvis/.local/fixture/draft").toAbsolutePath();
  var command=WindowsApplicationLauncher.draftCommand(Path.of("D:/Microsoft VS Code/Code.exe"),folder,folder.resolve("A.txt"),folder.resolve("B.txt"));
  for(String flag:List.of("user-data-dir","extensions-dir","shared-data-dir","agents-user-data-dir","agents-extensions-dir","agent-plugins-dir")) {
   int i=command.indexOf("--"+flag);assertTrue(i>0,flag);
   assertTrue(Path.of(command.get(i+1)).startsWith(folder),flag);
  }
  assertTrue(command.contains("--disable-extensions"));
  assertEquals(folder.resolve("B.txt").toString(),command.getLast());
  assertThrows(UnsupportedOperationException.class,()->command.add("--reuse-window"));
 }
}
