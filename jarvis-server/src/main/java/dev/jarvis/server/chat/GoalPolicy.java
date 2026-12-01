package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
/** Checks model-interpreted structured intent. Never tokenizes natural language. */
final class GoalPolicy {
 static void validate(JsonNode goal,TaskPlan plan){
  if(goal==null||!goal.isObject())throw SemanticPlans.invalid("GOAL_REQUIRED@/goal");
  Set<String> allowed=Set.of("action","browser","searchTarget","searchContext","output","allowOpenVideo","allowPlayback","ambiguous");
  goal.fieldNames().forEachRemaining(k->{if(!allowed.contains(k))throw SemanticPlans.invalid("GOAL_FIELD");});
  for(String k:List.of("action","browser","searchTarget","searchContext","output"))if(!goal.path(k).isTextual()||goal.path(k).asText().length()>500)throw SemanticPlans.invalid("GOAL_SHAPE@/goal/"+k);
  for(String k:List.of("allowOpenVideo","allowPlayback","ambiguous"))if(!goal.path(k).isBoolean())throw SemanticPlans.invalid("GOAL_SHAPE@/goal/"+k);
  if(goal.path("ambiguous").asBoolean())throw SemanticPlans.invalid("GOAL_AMBIGUOUS");
  String browser=goal.path("browser").asText();
  if(!browser.isEmpty()&&!Set.of("brave","edge","chrome","firefox").contains(browser))throw SemanticPlans.invalid("GOAL_BROWSER");
  boolean open=goal.path("allowOpenVideo").asBoolean(),play=goal.path("allowPlayback").asBoolean();
  if("google".equals(goal.path("searchContext").asText())&&(open||play))throw SemanticPlans.invalid("CAPABILITY_UNSUPPORTED");
  boolean hasVideoSelection=plan.steps().stream().anyMatch(step->{
   var a=step.args();String code=step.code();
   return (a.has("_select")&&!"channel".equals(a.path("_select").asText()))
     ||a.path("url").asText().contains("youtube.com/watch")
     ||"youtube_media".equals(code)||"youtube_find".equals(code);
  });
  if(play&&!open||goal.path("action").asText().equals("SEARCH")&&(open||play)&&("OPEN_RESULTS".equals(goal.path("output").asText())||!hasVideoSelection))throw SemanticPlans.invalid("GOAL_CONTRADICTION");
  for(var step:plan.steps()){
   var a=step.args();String code=step.code();
   if(!browser.isEmpty()&&(code.startsWith("browser_")&&!code.equals("browser_open_in")||code.equals("open_application")))throw SemanticPlans.invalid("BROWSER_NOT_PINNED");
   if(a.has("browser")&&!browser.isEmpty()&&!a.path("browser").asText().equals(browser))throw SemanticPlans.invalid("BROWSER_IDENTITY_CONFLICT");
   boolean videoRef=a.has("_select")&&!a.path("_select").asText().equals("channel");
   boolean watch=a.path("url").asText().contains("youtube.com/watch");
   if(!open&&(videoRef||watch))throw SemanticPlans.invalid("VIDEO_NOT_REQUESTED");
   if(!play&&(a.path("_playbackRequested").asBoolean()||code.equals("youtube_media")&&Set.of("play","resume").contains(a.path("action").asText())))throw SemanticPlans.invalid("PLAYBACK_NOT_REQUESTED");
  }
 }
}
