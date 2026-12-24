package dev.jarvis.server.chat;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NativeOnlyTest {
    @Test void noTaskRecipesOrGlobalFallback(){
        for(String recipe:List.of("For simple", "For an explicitly requested new", "For NEXA managed YouTube", "then call youtube_media"))
            assertFalse(NativePrompt.SYSTEM.contains(recipe));
        assertTrue(NativePrompt.SYSTEM.contains("Never repeat a verified effect"));
    }
    @Test void productionClasspathCannotLoadLegacyDispatcher(){
        for(String name:List.of("SemanticPlans","AgentTasks","TaskPlan","CompactPlannerCatalog",
                "PlannerPrompts","StrictPlanSchema","SemanticRuns","SemanticPrompt","GoalPolicy"))
            assertThrows(ClassNotFoundException.class,()->Class.forName("dev.jarvis.server.chat."+name));
        assertFalse(Arrays.stream(DeepSeekCloudProvider.class.getDeclaredMethods())
            .anyMatch(m->Set.of("interpret","request").contains(m.getName())));
    }
    @Test void busyLaneCannotBecomeAnExecutor(){
        for(String input:List.of("run","open_application","cancel_task and delete","stop_speech.",""))
            assertEquals("none",AiTurns.interruption(new NativeReply(input,List.of(),null,"stop")));
        assertEquals("cancel_task",AiTurns.interruption(new NativeReply("cancel_task",List.of(),null,"stop")));
    }
}
