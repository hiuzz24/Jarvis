package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class KeyboardChordTest {
 @Test void genericEncodingCoversWindowsChordsWithoutCombinationAllowlist(){
  assertArrayEquals(new int[]{0x5B},KeyboardChord.parse("Windows"));
  assertArrayEquals(new int[]{0x5B,0x53},KeyboardChord.parse("Win + S"));
  assertArrayEquals(new int[]{0x11,0x10,0x50},KeyboardChord.parse("ctrl+shift+p"));
  assertArrayEquals(new int[]{0x12,0x09},KeyboardChord.parse("alt+tab"));
  for(int key=1;key<=254;key++)assertArrayEquals(new int[]{key},KeyboardChord.parse(String.format("vk_0x%02x",key)));
  for(char letter='a';letter<='z';letter++)assertArrayEquals(new int[]{0x11,Character.toUpperCase(letter)},KeyboardChord.parse("ctrl+"+letter));
  assertArrayEquals(new int[]{0x87},KeyboardChord.parse("f24"));
  assertArrayEquals(new int[]{0x69},KeyboardChord.parse("numpad9"));
 }
 @Test void rejectsMalformedNotationAndNeverTreatsEncodingAsAuthorization(){
  for(String bad:List.of("","ctrl++a","a+b","ctrl+ctrl+a","ctrl+control+a","win;calc","ctrl+unknown","f25","vk_0x00","vk_0xff","ctrl+a+shift"))assertFalse(KeyboardChord.valid(bad),bad);
  assertFalse(KeyboardChord.valid(null));
  var args=new HashMap<String,String>(Map.of("binding_id","win_0123456789abcdef","snapshot_id","uia_0123456789abcdef","ref","u1","action","hotkey","effect_class","LOCAL_UI","text","alt+f4"));
  assertTrue(ToolCatalog.valid("window_input_action",args));
  assertTrue(dev.jarvis.shared.protocol.WindowInputSafety.routineControl("notepad","edit","hotkey","LOCAL_UI","alt+f4"));
  assertTrue(KeyboardChord.extended(0x5B));assertFalse(KeyboardChord.extended(0x41));
 }
}
