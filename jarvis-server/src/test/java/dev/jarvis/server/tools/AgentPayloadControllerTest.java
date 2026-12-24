package dev.jarvis.server.tools;

import dev.jarvis.server.devices.DeviceStore;
import dev.jarvis.server.security.SecurityConfig;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AgentPayloadController.class, excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
class AgentPayloadControllerTest {
    private static final String CREDENTIAL = "a".repeat(43);
    private static final String REF = "pl_0123456789abcdef0123456789abcdef";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DeviceStore devices;

    @MockitoBean
    private LargePayloadStore payloads;

    @Test
    void authenticatedAgentUploadSucceedsAndBrowserOriginOrBadAuthIsBlocked() throws Exception {
        UUID deviceId = UUID.randomUUID(), ownerId = UUID.randomUUID();
        byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        String sha = LargePayloadProtocol.sha256Hex(body);
        when(devices.authenticate(CREDENTIAL)).thenReturn(Optional.of(new DeviceStore.Identity(deviceId, ownerId)));
        when(payloads.receive(eq(deviceId), eq(ownerId), eq(REF), anyString(), eq(sha), eq((long) body.length), any(), any()))
                .thenReturn(new LargePayloadProtocol.Descriptor(REF, Kind.SNAPSHOT, "application/json", body.length, sha, Instant.now().plusSeconds(60).toString()));

        // Valid loopback Agent PUT -> 200 OK
        mvc.perform(put("/api/v1/agent/payloads/" + REF)
                        .with(req -> { req.setRemoteAddr("127.0.0.1"); return req; })
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + CREDENTIAL)
                        .header(LargePayloadProtocol.HEADER_SHA256, sha)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ref").value(REF))
                .andExpect(jsonPath("$.sha256").value(sha));

        // Browser Origin header -> 403 Forbidden by LocalOriginFilter
        mvc.perform(put("/api/v1/agent/payloads/" + REF)
                        .with(req -> { req.setRemoteAddr("127.0.0.1"); return req; })
                        .header("Origin", "http://localhost:4210")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + CREDENTIAL)
                        .header(LargePayloadProtocol.HEADER_SHA256, sha)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isForbidden());

        // Missing Authorization -> 401 Unauthorized
        mvc.perform(put("/api/v1/agent/payloads/" + REF)
                        .with(req -> { req.setRemoteAddr("127.0.0.1"); return req; })
                        .header(LargePayloadProtocol.HEADER_SHA256, sha)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void errorCodesMapToExpectedHttpStatuses() throws Exception {
        UUID deviceId = UUID.randomUUID(), ownerId = UUID.randomUUID();
        byte[] body = "x".getBytes(StandardCharsets.UTF_8);
        String sha = LargePayloadProtocol.sha256Hex(body);
        when(devices.authenticate(CREDENTIAL)).thenReturn(Optional.of(new DeviceStore.Identity(deviceId, ownerId)));

        var cases = new Object[][]{
                {LargePayloadStore.ErrorCode.HASH_MISMATCH, 400},
                {LargePayloadStore.ErrorCode.FORBIDDEN_DEVICE, 403},
                {LargePayloadStore.ErrorCode.ALREADY_UPLOADED, 409},
                {LargePayloadStore.ErrorCode.EXPIRED, 410},
                {LargePayloadStore.ErrorCode.SIZE_LIMIT_EXCEEDED, 413}
        };
        for (Object[] c : cases) {
            var code = (LargePayloadStore.ErrorCode) c[0];
            int httpStatus = (int) c[1];
            when(payloads.receive(eq(deviceId), eq(ownerId), eq(REF), anyString(), eq(sha), anyLong(), any(), any()))
                    .thenThrow(new LargePayloadStore.PayloadException(code, "test"));
            mvc.perform(put("/api/v1/agent/payloads/" + REF)
                            .with(req -> { req.setRemoteAddr("127.0.0.1"); return req; })
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + CREDENTIAL)
                            .header(LargePayloadProtocol.HEADER_SHA256, sha)
                            .contentType("application/json")
                            .content(body))
                    .andExpect(status().is(httpStatus))
                    .andExpect(jsonPath("$.code").value(code.name()));
        }
    }
}
