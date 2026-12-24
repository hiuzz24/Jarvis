package dev.jarvis.server.chat;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class NativeHistoryExchangeTest {
 @Test void replayRetainsIdsAndDropsOrphans() {
  var args=dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode().put("action","uptime");
  var exchange=List.of(NativeMessage.user("Check uptime"),
   NativeMessage.assistant(new NativeReply(null,List.of(new NativeToolCall("call-1","system_info",args.toString(),args,null)),null,"tool_calls")),
   NativeMessage.tool("call-1","verified"),new NativeMessage("assistant","Two minutes.",List.of(),null));
  var turn=new NativeConversationContext.PriorTurn(UUID.randomUUID(),OffsetDateTime.now(),"Check uptime","Two minutes.",null,true,exchange);
  var replay=NativeConversationContext.assemble(null,List.of(turn),"Next",null).messages();
  assertEquals(exchange,replay.subList(0,4));assertEquals("call-1",replay.get(2).toolCallId());
  assertFalse(NativeConversationContext.completeExchange(List.of(exchange.get(0),exchange.get(2),exchange.get(3))));
  assertFalse(NativeConversationContext.completeExchange(List.of(exchange.get(0),exchange.get(1),exchange.get(3))));
 }
}
