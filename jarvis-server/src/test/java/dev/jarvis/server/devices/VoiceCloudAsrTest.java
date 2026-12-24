package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.VoiceAudio;
import dev.jarvis.shared.protocol.VoiceProtocol;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VoiceCloudAsrTest {
    private final UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), connection = UUID.randomUUID(),
            turn = UUID.randomUUID();
    private final JdbcClient db = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    private final AgentConnections agents = mock(AgentConnections.class);

    private final GroqAsr groq = mock(GroqAsr.class);
    private final VoiceBridge bridge = new VoiceBridge(db, agents, groq);
    private final VoiceProtocol.Event local = new VoiceProtocol.Event(turn, "FINAL", "mở trình duyệt");
    private final VoiceAudio audio = new VoiceAudio(turn, new byte[]{1, 2});

    @BeforeEach void setup() throws Exception {
        when(db.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE id=? AND owner_id=? AND revoked_at IS NULL)")
                .params(device, owner).query(Boolean.class).single()).thenReturn(true);
        when(db.sql("SELECT id FROM devices WHERE owner_id=? AND revoked_at IS NULL")
                .param(owner).query(UUID.class).list()).thenReturn(List.of(device));
        when(agents.toolConnection(device, VoiceProtocol.CAPABILITY)).thenReturn(connection);
        when(agents.toolConnection(device, VoiceAudio.CAPABILITY)).thenReturn(connection);
        when(agents.sendTool(eq(device), eq(connection), any())).thenReturn(true);
        when(groq.available()).thenReturn(true);
    }

    private void consent(boolean allowed) {
        when(db.sql("SELECT enabled,background,cloud_asr,groq_asr FROM device_voice_preferences WHERE device_id=?")
                .param(device).query(org.mockito.ArgumentMatchers.<RowMapper<VoiceBridge.Preferences>>any())
                .optional()).thenReturn(Optional.of(new VoiceBridge.Preferences(true, false, false, allowed)));
    }

    @Test void visionNeverFeedsAmbientOrChatAndCannotCancelAnotherTurn() {
        consent(true);
        when(groq.recognize(any())).thenReturn(CompletableFuture.completedFuture("synthetic question"));
        bridge.start(owner,device,turn,true);
        assertTrue(bridge.list(owner).isEmpty());
        bridge.receive(new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(turn,"LISTENING","")));
        deliver(connection);
        assertEquals("synthetic question",bridge.vision(owner,device,turn).transcript());
        assertTrue(bridge.list(owner).isEmpty());
        assertThrows(ResponseStatusException.class,()->bridge.requireFinal(owner,device,turn));
        assertThrows(ResponseStatusException.class,()->bridge.start(owner,device,turn));
        var other=UUID.randomUUID();
        when(db.sql("SELECT EXISTS(SELECT 1 FROM devices WHERE id=? AND owner_id=? AND revoked_at IS NULL)")
                .params(device,other).query(Boolean.class).single()).thenReturn(false);
        assertEquals(404,assertThrows(ResponseStatusException.class,()->bridge.vision(other,device,turn)).getStatusCode().value());
        var next=UUID.randomUUID();
        bridge.start(owner,device,next);
        assertThrows(ResponseStatusException.class,()->bridge.stopVision(owner,device,turn));
        assertEquals(next,bridge.list(owner).getFirst().id());
    }

    @Test void nextWakeIsPrivateAndSingleUse() throws Exception {
        consent(true);
        var ticket=UUID.randomUUID();
        assertThrows(ResponseStatusException.class,()->bridge.armVision(owner,device,ticket));
        bridge.lease(owner,device);
        assertEquals("WAITING_WAKE",bridge.armVision(owner,device,ticket).state());
        assertThrows(ResponseStatusException.class,()->bridge.armVision(owner,device,UUID.randomUUID()));
        verify(agents,never()).sendTool(any(),any(),any());
        bridge.receive(new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(turn,"ACTIVATED","")));
        assertEquals("ACTIVATED",bridge.vision(owner,device,ticket).state());
        assertTrue(bridge.list(owner).isEmpty());
        bridge.receive(new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(turn,"LISTENING","")));
        when(groq.recognize(any())).thenReturn(CompletableFuture.completedFuture("fixture"));
        deliver(connection);
        assertEquals("fixture",bridge.vision(owner,device,ticket).transcript());
        assertThrows(ResponseStatusException.class,()->bridge.requireFinal(owner,device,turn));
        bridge.stopVision(owner,device,ticket);
        var next=UUID.randomUUID();
        bridge.receive(new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(next,"ACTIVATED","")));
        assertEquals(next,bridge.list(owner).getFirst().id());
    }

    @Test void cancelledAndExpiredWaitNeverStartCapture() throws Exception {
        consent(true);
        bridge.lease(owner,device);
        var waiting=bridge.armVision(owner,device,turn);
        bridge.stopVision(owner,device,turn);
        bridge.armVision(owner,device,turn);
        bridge.expireVision(waiting.at()+31000);
        assertThrows(ResponseStatusException.class,()->bridge.vision(owner,device,turn));
        verify(agents,never()).sendTool(any(),any(),any());
    }

    @Test void abandonedVisionExpiresWithoutTouchingNewChat() throws Exception {
        consent(true);
        var view=bridge.start(owner,device,turn,true);
        bridge.expireVision(view.at()+30001);
        assertThrows(ResponseStatusException.class,()->bridge.vision(owner,device,turn));
        verify(agents).sendTool(eq(device),eq(connection),eq(new VoiceProtocol.Stop(turn)));
        var next=UUID.randomUUID();
        bridge.start(owner,device,next);
        bridge.expireVision(view.at()+90000);
        assertEquals(next,bridge.list(owner).getFirst().id());
    }

    @Test void visionRequiresAudioConsentAndScopedStop() throws Exception {
        consent(false);
        assertEquals("GROQ_CONSENT_REQUIRED",bridge.start(owner,device,turn,true).transcript());
        verify(agents,never()).sendTool(any(),any(),any());
        bridge.stopVision(owner,device,turn);
        assertThrows(ResponseStatusException.class,()->bridge.vision(owner,device,turn));
    }

    private void start() {
        bridge.start(owner, device, turn);
        bridge.receive(new AgentConnections.VoiceReceipt(device, connection, new VoiceProtocol.Event(turn, "LISTENING", "")));
    }

    private void deliver(UUID socket) {
        bridge.receiveAudio(new AgentConnections.VoiceAudioReceipt(device, socket, audio));
    }

    @Test void refusesBeforeCaptureWithoutGroqConsent() throws Exception {
        consent(false);
        var view=bridge.start(owner,device,turn);
        assertEquals("ERROR",view.state());
        assertEquals("GROQ_CONSENT_REQUIRED",view.transcript());
        verify(agents,never()).sendTool(any(),any(),any());
        verifyNoInteractions(groq);
    }

    @Test void refusesBeforeCaptureWithoutCredentialOrCompatibleAgent() throws Exception {
        consent(true);
        when(groq.available()).thenReturn(false);
        assertEquals("GROQ_NOT_CONFIGURED",bridge.start(owner,device,turn).transcript());
        when(groq.available()).thenReturn(true);
        when(agents.toolConnection(device,VoiceAudio.CAPABILITY)).thenReturn(null);
        assertEquals("VOICE_AGENT_UPDATE_REQUIRED",bridge.start(owner,device,UUID.randomUUID()).transcript());
        verify(agents,never()).sendTool(any(),any(),any());
    }

    @Test void ignoresAgentTranscriptsAndWrongSocket() {
        consent(true);
        start();
        bridge.receive(new AgentConnections.VoiceReceipt(device,connection,local));
        bridge.receive(new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(turn,"PARTIAL","fixture")));
        var before=bridge.list(owner).getFirst();
        assertNull(before.level());
        bridge.receive(new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(turn,"PARTIAL","LEVEL_7")));
        assertEquals(7,bridge.list(owner).getFirst().level().intValue());
        assertEquals(before.at(),bridge.list(owner).getFirst().at());
        deliver(UUID.randomUUID());
        assertEquals("LISTENING",bridge.list(owner).getFirst().state());
        assertEquals("",bridge.list(owner).getFirst().transcript());
        verify(groq,never()).recognize(any());
        assertThrows(ResponseStatusException.class,()->bridge.requireFinal(owner,device,turn));
    }

    @Test void rejectsAudioFromNewConnectionEvenIfItKnowsSession() {
        consent(true);
        start();
        var other=UUID.randomUUID();
        when(agents.toolConnection(device,VoiceAudio.CAPABILITY)).thenReturn(other);
        deliver(other);
        deliver(connection);
        verify(groq,never()).recognize(any());
    }

    @Test void noLeaseNoCaptureAndNoConsentNoCommand() throws Exception {
        consent(false);
        var activation=new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(turn,"ACTIVATED",""));
        bridge.receive(activation);
        assertTrue(bridge.list(owner).isEmpty());
        bridge.lease(owner,device);
        bridge.receive(activation);
        assertEquals("GROQ_CONSENT_REQUIRED",bridge.list(owner).getFirst().transcript());
        verify(agents,never()).sendTool(any(),any(),any());
    }

    @Test void localWakeRequiresExplicitServerStartAndIsNotReplayed() throws Exception {
        consent(true);
        bridge.lease(owner,device);
        var activation=new AgentConnections.VoiceReceipt(device,connection,new VoiceProtocol.Event(turn,"ACTIVATED",""));
        bridge.receive(activation);
        bridge.receive(activation);
        verify(agents,times(1)).sendTool(device,connection,new VoiceProtocol.Start(turn,true));
        assertEquals("ACTIVATED",bridge.list(owner).getFirst().state());
        deliver(connection);
        verify(groq,never()).recognize(any());
    }

    @Test void revokedConsentStopsCaptureAndRejectsLateAudio() throws Exception {
        consent(true);
        start();
        consent(false);
        bridge.configureGroqAsr(owner,device,false);
        verify(agents).sendTool(device,connection,new VoiceProtocol.Stop(turn));
        deliver(connection);
        verify(groq,never()).recognize(any());
        assertEquals("CANCELLED",bridge.list(owner).getFirst().state());
    }

    @Test void rechecksStoredConsentAtUpload() {
        consent(true);
        start();
        consent(false);
        deliver(connection);
        verify(groq,never()).recognize(any());
        assertEquals("GROQ_CONSENT_REQUIRED",bridge.list(owner).getFirst().transcript());
    }

    @Test void publishesOnlyGroqOnceWithoutExposingTextInDiagnostics() throws Exception {
        consent(true);
        var result = new CompletableFuture<String>();
        when(groq.recognize(any())).thenReturn(result);
        start();
        verify(agents).sendTool(device,connection,new VoiceProtocol.Start(turn,true));
        deliver(connection);
        deliver(connection);
        verify(groq,times(1)).recognize(any());
        assertEquals("TRANSCRIBING",bridge.list(owner).getFirst().state());
        result.complete("synthetic speech");
        assertEquals("synthetic speech",bridge.requireFinal(owner,device,turn).transcript());
        var status=bridge.status(owner,device);
        assertNull(status.groqBlocker());
        assertEquals(VoiceBridge.Source.GROQ,status.lastObservation().source());
        assertFalse(status.toString().contains("synthetic speech"));
    }

    @Test void quotaFailureCannotCreateACommand() {
        consent(true);
        when(groq.recognize(any())).thenReturn(CompletableFuture.failedFuture(new GroqAsr.Rejected(GroqAsr.Failure.GROQ_RATE_LIMIT)));
        start();
        deliver(connection);
        assertEquals("GROQ_RATE_LIMIT",bridge.status(owner,device).lastObservation().errorCode());
        assertThrows(ResponseStatusException.class,()->bridge.requireFinal(owner,device,turn));
    }

    @Test void cancellationRejectsLateCloudTranscript() {
        consent(true);
        var result = new CompletableFuture<String>();
        when(groq.recognize(any())).thenReturn(result);
        start();
        deliver(connection);
        bridge.cancel(owner,device);
        result.complete("synthetic speech");
        assertThrows(ResponseStatusException.class,()->bridge.requireFinal(owner,device,turn));
        assertEquals("CANCELLED",bridge.list(owner).getFirst().state());
    }

    @Test void revokeThenReenableCannotPublishAnOldCloudTranscript() {
        consent(true);
        var pending=new CompletableFuture<String>();
        when(groq.recognize(any())).thenReturn(pending);
        start();
        deliver(connection);
        consent(false);
        bridge.configureGroqAsr(owner,device,false);
        consent(true);
        bridge.configureGroqAsr(owner,device,true);
        pending.complete("old synthetic transcript");
        assertThrows(ResponseStatusException.class,()->bridge.requireFinal(owner,device,turn));
        assertEquals("CANCELLED",bridge.list(owner).getFirst().state());
    }

    @Test void oldQwenConsentNeverAuthorizesGroqAudio() {
        when(db.sql("SELECT enabled,background,cloud_asr,groq_asr FROM device_voice_preferences WHERE device_id=?")
            .param(device).query(org.mockito.ArgumentMatchers.<RowMapper<VoiceBridge.Preferences>>any()).optional())
            .thenReturn(Optional.of(new VoiceBridge.Preferences(false,false,true,false)));
        assertEquals("GROQ_CONSENT_REQUIRED",bridge.start(owner,device,turn).transcript());
        verify(groq,never()).recognize(any());
        assertEquals(410,assertThrows(ResponseStatusException.class,()->bridge.configureCloudAsr(owner,device,true)).getStatusCode().value());
    }

    @Test void genericVoicePreferencesCannotForgeAudioConsent() throws Exception {
        consent(false);
        bridge.configure(owner,device,new VoiceBridge.Preferences(false,false,true,true));
        assertEquals("GROQ_CONSENT_REQUIRED",bridge.start(owner,device,turn).transcript());
        verify(agents,never()).sendTool(any(),any(),any());
        verifyNoInteractions(groq);
    }
}
