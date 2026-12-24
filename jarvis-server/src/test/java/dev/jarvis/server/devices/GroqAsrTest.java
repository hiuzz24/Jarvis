package dev.jarvis.server.devices;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.VoiceAudio;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.net.http.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class GroqAsrTest {
    final GroqAsrSettings settings=new GroqAsrSettings("fixture_groq_key_not_real");
    @Test void multipartUsesLargeV3VietnameseAndStaticAppNamesWithBoundedWav(){
        var body=GroqAsr.multipart(new byte[]{1,2},"nexa-fixture");var text=new String(body,StandardCharsets.ISO_8859_1);
        String fields=new String(body,StandardCharsets.UTF_8);
        assertTrue(fields.contains("name=\"model\"\r\n\r\nwhisper-large-v3\r\n"));
        assertTrue(fields.contains("name=\"language\"\r\n\r\nvi\r\n"));
        assertTrue(fields.contains("name=\"response_format\"\r\n\r\njson\r\n"));
        assertTrue(fields.contains("name=\"prompt\"\r\n\r\n"));
        assertTrue(fields.contains("tiếng Việt"));
        for (var name : java.util.List.of("Brave","YouTube","Spotify")) assertTrue(fields.contains(name));
        assertFalse(fields.contains("name=\"url\""));
        assertFalse(fields.contains("turbo"));
        assertFalse(fields.contains(settings.apiKey()));
        int position=text.indexOf("RIFF");assertTrue(position>0);var wav=ByteBuffer.wrap(body,position,46).slice().order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(16000,wav.getInt(24));assertEquals(1,wav.getShort(22));assertEquals(16,wav.getShort(34));assertEquals(2,wav.getInt(40));
        assertThrows(IllegalArgumentException.class,()->GroqAsr.multipart(new byte[VoiceAudio.MAX_PCM+2],"nexa-fixture"));assertThrows(IllegalArgumentException.class,()->GroqAsr.multipart(new byte[]{1},"bad"));assertThrows(IllegalArgumentException.class,()->GroqAsr.multipart(new byte[]{1,2},"bad\r\nheader"));
    }
    private short[] submittedSamples(int... samples) {
        var buffer=ByteBuffer.allocate(2*samples.length).order(ByteOrder.LITTLE_ENDIAN);
        for(int sample:samples) buffer.putShort((short)sample);
        var original=buffer.array().clone();
        var body=GroqAsr.multipart(buffer.array(),"nexa-test");
        assertArrayEquals(original,buffer.array());
        int start=new String(body,StandardCharsets.ISO_8859_1).indexOf("RIFF");
        assertTrue(start>0);
        var wav=ByteBuffer.wrap(body,start,44+original.length).slice().order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(original.length,wav.getInt(40));
        short[] result=new short[samples.length];
        wav.position(44).asShortBuffer().get(result);
        return result;
    }
    @Test void raisesWeakCommandsWithoutClippingOrChangingDuration(){
        assertArrayEquals(new short[]{0,-8192,4096,0},submittedSamples(0,-4096,2048,0));
        assertArrayEquals(new short[]{-800,400,0},submittedSamples(-200,100,0));
    }
    @Test void leavesSilenceNearSilenceAndLoudAudioUntouched(){
        assertArrayEquals(new short[]{0,0},submittedSamples(0,0));
        assertArrayEquals(new short[]{1,-80,90},submittedSamples(1,-80,90));
        assertArrayEquals(new short[]{-32768,32767,-91},submittedSamples(-32768,32767,-91));
    }
    GroqAsr provider(int status,String body,HttpClient http){
        var response=mock(HttpResponse.class);when(response.statusCode()).thenReturn(status);when(response.body()).thenReturn(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        doReturn(CompletableFuture.completedFuture(response)).when(http).sendAsync(any(),any(HttpResponse.BodyHandler.class));return new GroqAsr(settings,AgentProtocol.mapper(),http);
    }
    private void rejects(String expected,GroqAsr provider) {
        var error=assertThrows(CompletionException.class,()->provider.recognize(new byte[]{1,2}).join());
        assertEquals(expected,GroqAsr.errorCode(error));
    }
    @Test void acceptsOnlyBoundedText() throws Exception {
        assertEquals("synthetic speech",provider(200,"{\"text\":\"synthetic speech\"}",mock(HttpClient.class)).recognize(new byte[]{1,2}).get(3,TimeUnit.SECONDS));
        for(var body:java.util.List.of("{\"text\":42}","{\"text\":\""+"x".repeat(1001)+"\"}","{\"text\":\"a\",\"text\":\"b\"}","{\"text\":\"fixture_groq_key_not_real\"}","not JSON"))
            rejects("GROQ_INVALID_RESPONSE",provider(200,body,mock(HttpClient.class)));
        rejects("NO_SPEECH",provider(200,"{\"text\":\" \"}",mock(HttpClient.class)));
    }
    @Test void distinguishesRateLimitAuthAndOutageWithoutRetry() {
        var http=mock(HttpClient.class);
        rejects("GROQ_RATE_LIMIT",provider(429,"quota",http));
        verify(http,times(1)).sendAsync(any(),any(HttpResponse.BodyHandler.class));
        rejects("GROQ_AUTH",provider(401,"",mock(HttpClient.class)));
        rejects("GROQ_UNAVAILABLE",provider(503,"",mock(HttpClient.class)));
        var offline=mock(HttpClient.class);
        doReturn(CompletableFuture.failedFuture(new java.io.IOException())).when(offline).sendAsync(any(),any(HttpResponse.BodyHandler.class));
        rejects("GROQ_UNAVAILABLE",new GroqAsr(settings,AgentProtocol.mapper(),offline));
    }
    @Test void missingKeyDoesNotSendAudio() {
        var http=mock(HttpClient.class);
        rejects("GROQ_NOT_CONFIGURED",new GroqAsr(new GroqAsrSettings(""),AgentProtocol.mapper(),http));
        verifyNoInteractions(http);
    }
}
