package dev.jarvis.agent.tools;
import com.fasterxml.jackson.databind.*;import java.nio.file.*;import java.util.*;import org.junit.jupiter.api.*;import org.junit.jupiter.api.condition.*;import static org.junit.jupiter.api.Assertions.*;
@EnabledOnOs(OS.WINDOWS) @EnabledIfEnvironmentVariable(named="NEXA_REALAPP_OBSERVATION_TEST",matches="1")
class RealApplicationsObservationWindowsTest {
 @Test void realWindowCandidatesAndSnapshotAreUsable()throws Exception{
  var json=new ObjectMapper();var base=Path.of("D:/jarvis/.local/nexa-real-apps-228-20261222");var scope=json.readTree(Files.readString(base.resolve("real-app-scope.json")).replace("\uFEFF",""));
  var source=new WindowsUiaInspector.Win32WindowSource(new BrowserWindowActivator.Win32NativeWindows());var targets=new HashMap<Long,Long>();for(var t:scope.path("targets"))targets.put(t.path("pid").asLong(),t.path("start").asLong());
  var output=json.createObjectNode();var candidates=output.putArray("candidates");for(var w:source.listTopLevelWindows())if(targets.containsKey((long)w.pid()))candidates.addObject().put("pid",w.pid()).put("start",w.processStartEpochMs()).put("expectedStart",targets.get((long)w.pid())).put("visible",w.visible()).put("iconic",w.iconic()).put("toolWindow",w.toolWindow()).put("owned",w.owned()).put("elevated",w.elevated()).put("title",w.title());
  var inspector=new WindowsUiaInspector(()->List.of());inspector.restrictWindows(w->Objects.equals(targets.get((long)w.pid()),w.processStartEpochMs()));var snaps=output.putArray("snapshots");for(var t:scope.path("targets"))snaps.add(inspector.snapshot(t.path("query").asText(),()->true));
  Files.writeString(base.resolve("real-window-diagnostic.json"),output.toPrettyString());for(var snap:snaps)assertEquals("OK",snap.path("status").asText(),snap.toString());
 }
}
