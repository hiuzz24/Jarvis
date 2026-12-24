package dev.jarvis.server.speech;

import dev.jarvis.server.JarvisServerApplication;
import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Tests dispatch safety with a provider double; real Cloud/Windows acceptance is in session-06.cjs. */
@EnabledIfEnvironmentVariable(named="JARVIS_TEST_DB_URL",matches="jdbc:postgresql:.+")
@SpringBootTest(classes=JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod=SpringBootTest.UseMainMethod.ALWAYS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SpeechIntegrationTest {
    static final String SCHEMA="speech_"+UUID.randomUUID().toString().replace("-","");
    @Autowired SpeechService speech;
    @Autowired JdbcClient jdbc;
    @MockitoBean TtsProvider provider;
    @Test void unavailableLocalVoiceIsRejectedBeforeSynthesis() throws Exception {
        when(provider.available()).thenReturn(false);
        var rejected=assertThrows(ResponseStatusException.class,()->speech.configure(owner,device,
                new SpeechService.Settings(true,true,false,"vais1000",1,70)));
        assertEquals(org.springframework.http.HttpStatus.GONE,rejected.getStatusCode());
        assertThrows(ResponseStatusException.class,()->speech.test(owner,device));
        assertTrue(speech.jobs(owner,device).isEmpty());
        verify(provider,never()).synthesize(anyString(),anyString(),anyDouble());
    }
    @MockitoBean AgentConnections agents;
    final UUID owner=UUID.randomUUID();
    UUID device,connection;
    @DynamicPropertySource static void db(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);
        registry.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));
        registry.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));
        registry.add("spring.flyway.schemas",()->SCHEMA);
    }
    @BeforeAll void owner() { jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'voice-test','unused')").param(owner).update(); }
    @BeforeEach void device() {
        device=UUID.randomUUID();connection=UUID.randomUUID();
        jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'Voice test',?)")
                .params(device,owner,UUID.randomUUID().toString()).update();
        when(agents.toolConnection(device,SpeechProtocol.CAPABILITY)).thenReturn(connection);
        when(provider.available()).thenReturn(true);
    }
    @AfterEach void stop() { speech.stop(owner,device); }

    @Test void voiceOffAndOwnerIsolationPreventAnySynthesis() throws Exception {
        assertFalse(speech.settings(owner,device).enabled());
        assertThrows(ResponseStatusException.class,()->speech.test(owner,device));
        assertThrows(ResponseStatusException.class,()->speech.settings(UUID.randomUUID(),device));
        verify(provider,never()).synthesize(anyString(),anyString(),anyDouble());
    }

    @Test void localFailureIsTerminalAndNeverRetried() throws Exception {
        speech.configure(owner,device,new SpeechService.Settings(true,true,false,"vais1000",1,70));
        when(provider.synthesize(anyString(),anyString(),anyDouble())).thenThrow(new TtsProvider.Failure("TTS_UNAVAILABLE"));
        var job=speech.test(owner,device);
        await(job.id(),"FAILED");
        var result=speech.jobs(owner,device).getFirst();
        assertEquals("TTS_UNAVAILABLE",result.errorCode());assertEquals(0,result.apiCalls());
        speech.tick();speech.tick();
        verify(provider,times(1)).synthesize(anyString(),anyString(),anyDouble());
    }

    @Test void pairedTransferHasBoundedFramesAndNoReconnectReplay() throws Exception {
        speech.configure(owner,device,new SpeechService.Settings(true,true,false,"vais1000",1,70));
        byte[] wav=new byte[8000];
        when(provider.synthesize(anyString(),anyString(),anyDouble()))
                .thenReturn(new TtsProvider.Audio(wav,AgentProtocol.mapper().createObjectNode().put("local",true)));
        when(agents.sendTool(eq(device),eq(connection),any())).thenAnswer(call->{
            AgentProtocol.Message message=call.getArgument(2);
            assertTrue(AgentProtocol.mapper().writeValueAsBytes(message).length<=4096);
            if(message instanceof SpeechProtocol.Begin begin)
                speech.receipt(new AgentConnections.SpeechReceipt(device,connection,new SpeechProtocol.Status(begin.id(),"RECEIVING")));
            if(message instanceof SpeechProtocol.Chunk chunk && chunk.last())
                speech.receipt(new AgentConnections.SpeechReceipt(device,connection,new SpeechProtocol.Status(chunk.id(),"FINISHED")));
            return true;
        });
        var job=speech.test(owner,device);await(job.id(),"FINISHED");
        clearInvocations(provider,agents);
        speech.tick();speech.tick();
        verify(provider,never()).synthesize(anyString(),anyString(),anyDouble());
        verify(agents,never()).sendTool(any(),any(),any());
        assertEquals(0,speech.jobs(owner,device).getFirst().apiCalls());
    }


    @Test void nativeFinalUsesSelectedFactsThroughRealSqlAndTransfer() throws Exception {
        speech.configure(owner,device,new SpeechService.Settings(true,true,true,"vais1000",1,70));
        when(provider.synthesize(anyString(),anyString(),anyDouble()))
            .thenReturn(new TtsProvider.Audio(new byte[4000],AgentProtocol.mapper().createObjectNode().put("local",true)));
        when(agents.sendTool(eq(device),eq(connection),any())).thenAnswer(call->{
            AgentProtocol.Message message=call.getArgument(2);
            if(message instanceof SpeechProtocol.Begin b) speech.receipt(new AgentConnections.SpeechReceipt(device,connection,new SpeechProtocol.Status(b.id(),"RECEIVING")));
            if(message instanceof SpeechProtocol.Chunk c&&c.last()) speech.receipt(new AgentConnections.SpeechReceipt(device,connection,new SpeechProtocol.Status(c.id(),"FINISHED")));
            return true;
        });
        UUID conversation=UUID.randomUUID(),turn=UUID.randomUUID(),job=UUID.randomUUID();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Synthetic spoken facts')").params(conversation,owner).update();
        jdbc.sql("INSERT INTO ai_requests(id,conversation_id,client_request_id,provider,model,device_id,cloud_consent,status) VALUES (?,?,?,'mock','mock',?,false,'SUCCEEDED')")
            .params(turn,conversation,UUID.randomUUID(),device).update();
        jdbc.sql("INSERT INTO messages(id,conversation_id,request_id,kind,content) VALUES (?,?,?,'REPLY','Kết quả Agent đã xác minh: 1/1 bước. Xem kết quả công cụ để biết trạng thái thực tế.')")
            .params(UUID.randomUUID(),conversation,turn).update();
        jdbc.sql("INSERT INTO loop_runs(request_id,owner_id,device_id,prompt_version,schema_version,state,tools) VALUES (?,?,?,'test','test','COMPLETED','[]')")
            .params(turn,owner,device).update();
        jdbc.sql("INSERT INTO loop_calls(request_id,tool_call_id,ordinal,tool_code,arguments,fingerprint,target_ref,state,result) VALUES (?,'one',0,'browser_open_url','{}','synthetic','fixture','FINAL',CAST(? AS jsonb))")
            .params(turn,"{\"status\":\"verified\",\"data\":{\"url\":\"https://example.org\"}}").update();
        jdbc.sql("INSERT INTO speech_jobs(id,device_id,turn_id,phase) VALUES (?,?,?,'FINAL')").params(job,device,turn).update();
        await(job,"FINISHED");
        verify(provider).synthesize(eq("Đã mở example.org."),eq("vais1000"),eq(1.0));
        assertEquals(0,speech.jobs(owner,device).getFirst().apiCalls());
    }

    private void await(UUID id,String state) throws Exception {
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<deadline) {
            if(speech.jobs(owner,device).stream().anyMatch(j->j.id().equals(id)&&j.status().equals(state)))return;
            Thread.sleep(30);
        }
        fail("Speech state not reached: "+state+" "+speech.jobs(owner,device));
    }
}
