package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;import java.util.Map;import static org.junit.jupiter.api.Assertions.*;
class ManagedCodeDraftsTest {
 @Test void compactObservationKeepsOnlyDraftTabsAndEditors(){String q="NEXA_DRAFT_123456abcdef";assertTrue(ManagedCodeDrafts.observableDraftControl(q,"tab",q+"_A.txt"));assertTrue(ManagedCodeDrafts.observableDraftControl(q,"edit",q+"_B.txt"));assertFalse(ManagedCodeDrafts.observableDraftControl(q,"edit","Chat Input (Agent)"));assertFalse(ManagedCodeDrafts.observableDraftControl(q,"button","Close"));}
 @Test void editorScopeAndOnlySafeVirtualActions(){String q="NEXA_DRAFT_123456abcdef";assertTrue(ManagedCodeDrafts.permittedControl(q,"tab",q+"_B.txt","click",""));assertTrue(ManagedCodeDrafts.permittedControl(q,"edit",q+"_B.txt","hotkey","ctrl+a"));assertFalse(ManagedCodeDrafts.permittedControl(q,"edit","Chat Input","type","hi"));assertFalse(ManagedCodeDrafts.permittedControl(q,"edit",q+"_B.txt","hotkey","enter"));assertFalse(ManagedCodeDrafts.permittedControl(q,"edit",q+"_B.txt","type","password=secret123"));assertFalse(ManagedCodeDrafts.permittedControl(q,"edit",q+"_B.txt","type","a\nb"));}
 @Test void targetCannotBeWebOrOtherElectronDocument(){assertTrue(ManagedCodeDrafts.trustedPage("vscode-file://vscode-app/d:/app/workbench.html"));assertFalse(ManagedCodeDrafts.trustedPage("https://example.org/workbench.html"));assertFalse(ManagedCodeDrafts.trustedPage("vscode-file://evil/app/workbench.html"));assertFalse(ManagedCodeDrafts.trustedPage("vscode-file://vscode-app/app/other.html"));}
 @Test void duplicatedEditContextBufferDoesNotInvalidateActualSelection(){assertTrue(ManagedCodeDrafts.selectedEntireDraft(Map.of("value","hellohello","actual","hello","start",0,"end",5,"selected","")));assertFalse(ManagedCodeDrafts.selectedEntireDraft(Map.of("value","hellohello","actual","hello","start",0,"end",3,"selected","")));assertFalse(ManagedCodeDrafts.selectedEntireDraft(Map.of("value","hello","actual","hello","start",-1,"end",5,"selected","")));}
 @Test void fixedNativeCommandArgumentsAreNotShellStrings(){assertEquals("\"D:/Microsoft VS Code/Code.exe\"",WindowsApplicationLauncher.fixedArgument("D:/Microsoft VS Code/Code.exe"));assertThrows(IllegalArgumentException.class,()->WindowsApplicationLauncher.fixedArgument("x\" --bad"));}
 @Test void backgroundRequiresOneUseServerPermitBeforeAnyBackendAccess()throws Exception{var cursor=new NexaCursorController(null,null,null);var a=new java.util.HashMap<String,String>();a.put("execution_mode","BACKGROUND");a.put("binding_id","win_1234567812345678");a.put("snapshot_id","uia_1234567812345678");a.put("ref","u1");a.put("action","click");a.put("effect_class","LOCAL_UI");assertEquals("PERMIT_REQUIRED",cursor.executeByMode(a,()->true,()->true).path("reason").asText());}
 @Test void missingOrInvalidModeNeverDefaultsToPhysicalDrive()throws Exception{var cursor=new NexaCursorController(null,null,null);assertEquals("PERMIT_REQUIRED",cursor.executeByMode(Map.of(),()->true,()->true).path("reason").asText());assertEquals(dev.jarvis.shared.protocol.ToolProtocol.Error.INVALID_ARGUMENTS,assertThrows(ToolFailure.class,()->cursor.executeByMode(Map.of("execution_mode","INVALID"),()->true,()->true)).code);}
 @Test void keyboardActionsRequireScopedControls(){
    String q="NEXA_DRAFT_123456abcdef";
    assertTrue(ManagedCodeDrafts.permittedControl(q,"edit",q+"_B.txt","hotkey","ctrl+f"));
    assertTrue(ManagedCodeDrafts.permittedControl(q,"edit","Find","type","abc"));
    assertFalse(ManagedCodeDrafts.permittedControl(q,"edit","Replace","type","abc"));
    assertFalse(ManagedCodeDrafts.permittedControl(q,"edit","Find","hotkey","enter"));
    assertFalse(ManagedCodeDrafts.permittedControl(q,"edit","Find","type","password=hidden"));
    assertFalse(ManagedCodeDrafts.permittedControl(q,"tab","Find","click",""));
 }
 @Test void findObservationsNeverConfuseNoResultsWithMatchOrUncertainty(){
  assertEquals("LITERAL_MATCH",ManagedCodeDrafts.searchVerification("RIVER","RIVER",1,"1 of 1",true,true));
  assertEquals("NO_LITERAL_MATCH",ManagedCodeDrafts.searchVerification("RIVER","RIVER",0,"No results",true,false));
  assertNull(ManagedCodeDrafts.searchVerification("RIVER","OCEAN",0,"No results",true,false));
  assertNull(ManagedCodeDrafts.searchVerification("RIVER","RIVER",0,"",true,false));
  assertNull(ManagedCodeDrafts.searchVerification("RIVER","RIVER",0,"No results",true,true));
  assertNull(ManagedCodeDrafts.searchVerification("RIVER","RIVER",0,"No results",false,false));
 }
 @Test void escapeOnlyClosesAnOwnedFindField(){
  String q="NEXA_DRAFT_123456abcdef";
  assertTrue(ManagedCodeDrafts.permittedControl(q,"edit","Find","hotkey","escape"));
  assertFalse(ManagedCodeDrafts.permittedControl(q,"edit","Find","hotkey","enter"));
  assertFalse(ManagedCodeDrafts.permittedControl(q,"edit","Replace","hotkey","escape"));
 }
}
