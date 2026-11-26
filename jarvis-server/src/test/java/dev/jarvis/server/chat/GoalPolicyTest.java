package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class GoalPolicyTest {
 private final ObjectMapper json=new ObjectMapper();
 private JsonNode goal(boolean open,boolean playback)throws Exception{return json.readTree("{\"action\":\"ACTION\",\"browser\":\"brave\",\"searchTarget\":\"creator\",\"searchContext\":\"topic\",\"output\":\"results\",\"allowOpenVideo\":"+open+",\"allowPlayback\":"+playback+",\"ambiguous\":false}");}
 private TaskPlan plan(String code,String args)throws Exception{return new TaskPlan(List.of(new TaskPlan.Step(code,json.readTree(args),null)),false,false);}
 @Test void searchScopeRejectsUnrequestedVideoAndPlayback()throws Exception{
  assertThrows(AiProvider.Failure.class,()->GoalPolicy.validate(goal(false,false),plan("browser_open_in","{\"browser\":\"brave\",\"_select\":\"1\"}")));
  assertThrows(AiProvider.Failure.class,()->GoalPolicy.validate(goal(true,false),plan("browser_open_in","{\"browser\":\"brave\",\"_playbackRequested\":true}")));
  GoalPolicy.validate(goal(false,false),plan("browser_open_in","{\"browser\":\"brave\",\"_select\":\"channel\"}"));
 }
 @Test void multiStepSearchAndOpenVideoIsPermittedWithoutGoalContradiction()throws Exception{
  var multiStep=new TaskPlan(List.of(
    new TaskPlan.Step("youtube_entities",json.readTree("{\"query\":\"trực tiếp game ghost of tsushima\"}"),null),
    new TaskPlan.Step("browser_open_in",json.readTree("{\"browser\":\"brave\",\"_select\":\"1\"}"),null)),false,false);
  GoalPolicy.validate(json.readTree("{\"action\":\"OPEN_VIDEO\",\"browser\":\"brave\",\"searchTarget\":\"trực tiếp game ghost of tsushima\",\"searchContext\":\"youtube\",\"output\":\"OPEN_VIDEO\",\"allowOpenVideo\":true,\"allowPlayback\":false,\"ambiguous\":false}"),multiStep);
  GoalPolicy.validate(json.readTree("{\"action\":\"SEARCH\",\"browser\":\"brave\",\"searchTarget\":\"trực tiếp game ghost of tsushima\",\"searchContext\":\"youtube\",\"output\":\"OPEN_VIDEO\",\"allowOpenVideo\":true,\"allowPlayback\":false,\"ambiguous\":false}"),multiStep);
  var contradiction=assertThrows(AiProvider.Failure.class,()->GoalPolicy.validate(
    json.readTree("{\"action\":\"SEARCH\",\"browser\":\"brave\",\"searchTarget\":\"topic\",\"searchContext\":\"youtube\",\"output\":\"OPEN_RESULTS\",\"allowOpenVideo\":true,\"allowPlayback\":false,\"ambiguous\":false}"),
    multiStep));
  assertEquals("GOAL_CONTRADICTION",contradiction.diagnostic());
  var unsupported=assertThrows(AiProvider.Failure.class,()->GoalPolicy.validate(
    json.readTree("{\"action\":\"OPEN_VIDEO\",\"browser\":\"brave\",\"searchTarget\":\"Minecraft\",\"searchContext\":\"google\",\"output\":\"OPEN_VIDEO\",\"allowOpenVideo\":true,\"allowPlayback\":false,\"ambiguous\":false}"),
    multiStep));
  assertEquals("CAPABILITY_UNSUPPORTED",unsupported.diagnostic());
 }
 @Test void requestedPlaybackStaysPinnedToBrowser()throws Exception{
  GoalPolicy.validate(goal(true,true),plan("browser_open_in","{\"browser\":\"brave\",\"_select\":\"1\",\"_playbackRequested\":true}"));
  assertThrows(AiProvider.Failure.class,()->GoalPolicy.validate(goal(true,true),plan("browser_open_in","{\"browser\":\"edge\"}")));
  assertThrows(AiProvider.Failure.class,()->GoalPolicy.validate(goal(false,false),plan("browser_open_url","{\"url\":\"https://www.youtube.com\"}")));
 }
 @Test void freshProposalRequiresCurrentContractButLegacyParserRemainsAvailable(){
  var parser=new SemanticPlans(json);
  assertThrows(AiProvider.Failure.class,()->parser.proposal("{\"version\":2,\"requestType\":\"CHAT\",\"message\":\"legacy\",\"steps\":[]}",List.of()));
  assertEquals("CHAT",parser.parse("{\"version\":2,\"requestType\":\"CHAT\",\"message\":\"legacy\",\"steps\":[]}",List.of()).type());
 }
}
