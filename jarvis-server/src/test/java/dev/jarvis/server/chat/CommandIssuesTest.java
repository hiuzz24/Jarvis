package dev.jarvis.server.chat;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CommandIssuesTest {
    @org.junit.jupiter.api.Test void preserveOnlyKnownMissingFields() {
        assertEquals("MISSING_ARGUMENTS",FailureDetails.diagnostic("MISSING_ARGUMENTS"));
        assertEquals("NO_STEPS@/steps",FailureDetails.diagnostic("NO_STEPS@/steps"));
        assertEquals("OTHER_DIAGNOSTIC",FailureDetails.diagnostic("MISSING_PRIVATE"));
    }
    private static final UUID DEVICE = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-11T12:00:00+07:00");
    private CommandIssues.Occurrence row(UUID device, String tools, int minute, boolean reviewed) {
        return new CommandIssues.Occurrence(UUID.randomUUID(),UUID.randomUUID(),device,"deepseek","deepseek-flash",
            "SEMANTIC_PROPOSAL_INVALID","TOOL_ARGUMENTS@/steps/0/arguments",null,null,tools,"FAILED",
            "mở trang thử nghiệm",NOW.plusMinutes(minute),reviewed);
    }
    @Test void repeatsGroupByTechnicalCauseNotVietnameseTextAndKeepDeviceBoundary() {
        var a=row(DEVICE,"site_search,video_control",0,false);var b=row(DEVICE,"video_control,site_search",1,true);
        var other=row(UUID.randomUUID(),"site_search,video_control",2,false);
        var groups=CommandIssues.group(List.of(other,b,a));
        assertEquals(2,groups.size());assertEquals(2,groups.getFirst().count());assertEquals(1,groups.getFirst().reviewedCount());
        assertEquals(a.at(),groups.getFirst().firstSeen());assertEquals(b.at(),groups.getFirst().lastSeen());
        assertEquals(List.of("site_search","video_control"),groups.getFirst().tools());
        assertEquals(groups.getFirst().id(),CommandIssues.group(List.of(a,b)).getFirst().id());
        assertEquals(Set.of(a.id(),b.id()),Set.copyOf(groups.getFirst().requestIds()));
    }
    @Test void samplesAreBoundedWhileAllVisibleOccurrenceIdsRemainAvailableForBulkReview() {
        var rows=new ArrayList<CommandIssues.Occurrence>();for(int i=0;i<9;i++)rows.add(row(DEVICE,"site_search",i,false));
        var group=CommandIssues.group(rows).getFirst();assertEquals(9,group.count());assertEquals(9,group.requestIds().size());assertEquals(3,group.samples().size());
    }
    @Test void masksSecretsAddressesAndPersonalPathsBeforeLocalPreview() {
        for(String text:List.of("password = synthetic-value","mật khẩu thử là 12345678","Bearer fixture_private_value", "API key mẫu", "token của tôi"))
            assertEquals("[đã ẩn câu có thông tin nhạy cảm]",CommandIssues.redact(text));
        for(String text:List.of("mở C:\\Users\\Fixture\\personal.txt","xem https://example.invalid/private","mở \\\\fixture\\share"))
            assertEquals("[đã ẩn câu có địa chỉ hoặc đường dẫn]",CommandIssues.redact(text));
        assertFalse(CommandIssues.redact("xem me@example.invalid số 1234 5678").contains("example.invalid"));
        assertFalse(CommandIssues.redact("xem me@example.invalid số 1234 5678").contains("1234"));
        assertEquals("mở Brave",CommandIssues.redact("mở Brave"));assertTrue(CommandIssues.redact("a ".repeat(300)).length()<=181);
    }
    @Test void plannerRejectionsStayDistinctWithoutKeepingArbitraryDetails() {
        for (String code : List.of("CHANNEL_SCOPE_CONFLICT","CURRENT_GOAL_CONTRACT_REQUIRED","DEPENDENCY",
                "NEXA_CONTROL_SCOPE","PRIVATE_RESULT_SCOPE","REFERENCE_KIND","REFERENCE_WITH_LITERAL_URL",
                "STEP_ID","TYPE","VERSION")) {
            assertEquals(code,FailureDetails.diagnostic(code + "@/private"));
        }
        assertEquals("OTHER_DIAGNOSTIC",FailureDetails.diagnostic("REFERENCE_KIND_PRIVATE"));
    }
    @Test void persistedDiagnosticsUseClosedVocabularyAndStructuralPointersOnly() throws Exception {
        assertEquals("TOOL_ARGUMENTS@/steps/0/arguments",FailureDetails.diagnostic("TOOL_ARGUMENTS@/steps/0/arguments"));
        assertEquals("GOAL_SHAPE@/goal/browser",FailureDetails.diagnostic("GOAL_SHAPE@/goal/browser"));
        assertEquals("UNKNOWN_FIELD",FailureDetails.diagnostic("UNKNOWN_FIELD@/private_name@example.invalid"));
        assertEquals("OTHER_DIAGNOSTIC",FailureDetails.diagnostic("Bearer fixture_private_value"));
        assertEquals("OTHER_DIAGNOSTIC",FailureDetails.diagnostic("PRIVATE_IDENTIFIER"));
        var shape=AgentProtocol.mapper().readTree("""
            {"steps":[{"tool":"site_search","arguments":{"query":"private text"}},{"tool":"Bearer private"},{"tool":"site_search"}]}
            """);
        assertEquals("site_search",FailureDetails.tools(shape));assertEquals("",FailureDetails.tools(null));
    }
    @Test void differentPromptVersionsDoNotMergeAndInvalidBulkIdsNeverTouchDatabase() {
        var a=row(DEVICE,"site_search",0,false);
        var changed=new CommandIssues.Occurrence(UUID.randomUUID(),a.conversationId(),a.deviceId(),a.provider(),a.model(),
            a.code(),a.diagnostic(),"a".repeat(64),null,a.tools(),a.category(),a.command(),a.at(),false);
        assertEquals(2,CommandIssues.group(List.of(a,changed)).size());
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.simple.JdbcClient.class);var issues=new CommandIssues(jdbc);
        for(List<UUID> ids:Arrays.asList(null,List.<UUID>of(),Arrays.asList((UUID)null),Collections.nCopies(1001,UUID.randomUUID())))
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->issues.review(UUID.randomUUID(),ids,true));
        org.mockito.Mockito.verifyNoInteractions(jdbc);
    }
    @Test void unknownToolsAndArbitraryCodesNeverBecomeExportLabels() {
        var r=new CommandIssues.Occurrence(UUID.randomUUID(),UUID.randomUUID(),null,"untrusted-provider","private-model",
            "Bearer private","private diagnostic",null,null,"unknown-private-tool","FAILED","mở Brave",NOW,false);
        var g=CommandIssues.group(List.of(r)).getFirst();assertEquals("unknown",g.provider());assertEquals("legacy-or-unknown",g.model());
        assertEquals("UNSPECIFIED",g.code());assertTrue(g.tools().isEmpty());assertEquals("OTHER_DIAGNOSTIC",g.diagnostic());
    }
    @Test void preservesFlash1214InIssueGroups() {
        var a=row(DEVICE,"site_search",0,false);
        String model="deepseek-v4.1-flash-1214";
        var r=new CommandIssues.Occurrence(UUID.randomUUID(),a.conversationId(),a.deviceId(),a.provider(),model,
            a.code(),a.diagnostic(),null,null,a.tools(),a.category(),a.command(),a.at(),false);
        assertEquals(model,CommandIssues.group(List.of(r)).getFirst().model());
    }
}
