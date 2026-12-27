package dev.jarvis.server.chat;
import dev.jarvis.server.tools.*;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.OffsetDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class LoopTargetFenceTest {
    private static ChatStore withCommand(UUID id, String input) {
        var chats=mock(ChatStore.class);
        var row=mock(ChatStore.Row.class);
        when(row.input()).thenReturn(input);
        when(chats.find(id)).thenReturn(Optional.of(row));
        return chats;
    }
    @Test void missingDurableTargetLockBlocksOtherwiseValidRequest() {
        var store=mock(LoopStore.class);
        var consents=mock(CloudConsents.class);
        var settings=mock(AiSettings.class);
        var request=UUID.randomUUID(); var id=UUID.randomUUID();
        var owner=UUID.randomUUID(); var device=UUID.randomUUID();
        var args=AgentProtocol.mapper().createObjectNode().put("action","uptime");
        var run=new LoopStore.Run(id,owner,device,"EXECUTING",1,0,1,1,
            OffsetDateTime.now().plusMinutes(10),Set.of("system_info"),Set.of(),false,NativePrompt.VERSION,NativeToolSchema.VERSION);
        when(store.runForTool(request)).thenReturn(Optional.of(id));
        when(store.find(id)).thenReturn(Optional.of(run));
        when(consents.valid(id)).thenReturn(true);
        when(store.ownsTarget(run,LoopCoordinator.target(device,"system_info"))).thenReturn(false);
        when(store.calls(id)).thenReturn(List.of(new LoopStore.Call("step",0,"system_info",args,
            LoopCoordinator.fingerprint("system_info",args,device),LoopCoordinator.target(device,"system_info"),"EXECUTING",request,null)));
        var chats=withCommand(id,"Report uptime");
        var loop=new LoopCoordinator(store,chats,consents,mock(ToolRequests.class),
            mock(ToolHistory.class),mock(DeepSeekCloudProvider.class),mock(AiUsage.class),settings,
            AgentProtocol.mapper(),mock(PlatformTransactionManager.class),false);
        assertFalse(loop.allows(request,owner,device,"system_info",args));
        when(store.ownsTarget(run,LoopCoordinator.target(device,"system_info"))).thenReturn(true);
        assertTrue(loop.allows(request,owner,device,"system_info",args));
        when(chats.find(id)).thenReturn(Optional.empty());
        assertFalse(loop.allows(request,owner,device,"system_info",args),"Missing Owner command must fail closed");
    }
    @Test void changingOwnerModeInvalidatesAnAlreadyQueuedPhysicalInputFrame(){
        var store=mock(LoopStore.class);var consents=mock(CloudConsents.class);var settings=mock(AiSettings.class);
        var request=UUID.randomUUID();var id=UUID.randomUUID();var owner=UUID.randomUUID();var device=UUID.randomUUID();
        String code="window_input_action",target=LoopCoordinator.target(device,code),permit="inp_"+"a".repeat(32);
        var args=AgentProtocol.mapper().createObjectNode().put("binding_id","win_1234567890abcdef").put("snapshot_id","uia_1234567890abcdef").put("ref","u1").put("action","type").put("effect_class","LOCAL_UI").put("text","SYNTHETIC");
        var run=new LoopStore.Run(id,owner,device,"EXECUTING",1,0,1,1,OffsetDateTime.now().plusMinutes(10),Set.of(code),Set.of(),false,NativePrompt.VERSION,NativeToolSchema.VERSION);
        when(store.runForTool(request)).thenReturn(Optional.of(id));when(store.find(id)).thenReturn(Optional.of(run));when(consents.valid(id)).thenReturn(true);when(store.ownsTarget(run,target)).thenReturn(true);
        when(store.calls(id)).thenReturn(List.of(new LoopStore.Call("step",0,code,args,LoopCoordinator.fingerprint(code,args,device),target,"EXECUTING",request,null)));
        var chats=withCommand(id,"Type SYNTHETIC");
        var loop=new LoopCoordinator(store,chats,consents,mock(ToolRequests.class),mock(ToolHistory.class),mock(DeepSeekCloudProvider.class),mock(AiUsage.class),settings,AgentProtocol.mapper(),mock(PlatformTransactionManager.class),false);
        var wire=args.deepCopy().put("permit_id",permit).put("input_policy","ROUTINE").put("execution_mode","DRIVE");
        var permits=mock(InputPermitRegistry.class);
        when(permits.isActiveFor(permit,owner,device,id,"step",target,0L)).thenReturn(true);
        when(permits.matchesBoundPayload(permit,wire)).thenReturn(true);
        loop.permitRegistry(permits);
        var modes=new ExecutionModeRegistry();modes.set(owner,"DRIVE");loop.executionModeRegistry(modes);
        assertTrue(loop.allows(request,owner,device,code,wire));
        modes.set(owner,"BACKGROUND");assertFalse(loop.allows(request,owner,device,code,wire));
        verify(permits,times(1)).isActiveFor(permit,owner,device,id,"step",target,0L);
    }
}
