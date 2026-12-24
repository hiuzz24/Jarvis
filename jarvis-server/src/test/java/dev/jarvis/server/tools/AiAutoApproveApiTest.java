package dev.jarvis.server.tools;

import dev.jarvis.server.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ToolsController.class, excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
class AiAutoApproveApiTest {

    @Autowired
    private MockMvc client;

    @MockitoBean
    private ToolRegistry registry;

    @MockitoBean
    private ToolPermissions permissions;

    @MockitoBean
    private ToolRequests requests;

    @MockitoBean
    private ToolRequestStore store;

    @MockitoBean
    private ToolHistory history;

    @MockitoBean
    private ApprovalService approvals;

    @MockitoBean
    private AiAutoApprovalSettings aiAutoSettings;

    private final UUID ownerId = UUID.randomUUID();
    private final UUID deviceId = UUID.randomUUID();

    @Test
    void rejectsUnauthenticatedRequestsAndMissingCsrf() throws Exception {
        client.perform(get("/api/v1/devices/{id}/ai-auto-approve", deviceId).with(loopback()))
                .andExpect(status().isUnauthorized());

        MockHttpSession session = authenticatedOwnerSession();
        client.perform(put("/api/v1/devices/{id}/ai-auto-approve", deviceId)
                        .session(session)
                        .with(loopback())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isForbidden());

        verify(aiAutoSettings, never()).set(any(), any(), anyBoolean());
    }

    @Test
    void rejectsForeignOrRevokedDevicesAndClientSuppliedToolLists() throws Exception {
        UUID foreignDevice = UUID.randomUUID();
        when(aiAutoSettings.get(ownerId, foreignDevice))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found."));
        when(aiAutoSettings.set(ownerId, foreignDevice, true))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found."));

        MockHttpSession session = authenticatedOwnerSession();
        CsrfToken csrf = csrfToken(session);

        client.perform(get("/api/v1/devices/{id}/ai-auto-approve", foreignDevice)
                        .session(session)
                        .with(loopback()))
                .andExpect(status().isNotFound());

        client.perform(put("/api/v1/devices/{id}/ai-auto-approve", foreignDevice)
                        .session(session)
                        .with(loopback())
                        .header(csrf.getHeaderName(), csrf.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isNotFound());

        client.perform(put("/api/v1/devices/{id}/ai-auto-approve", deviceId)
                        .session(session)
                        .with(loopback())
                        .header(csrf.getHeaderName(), csrf.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"tools\":[\"open_file\"]}"))
                .andExpect(status().isBadRequest());

        client.perform(put("/api/v1/devices/{id}/ai-auto-approve", deviceId)
                        .session(session)
                        .with(loopback())
                        .header(csrf.getHeaderName(), csrf.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        UUID revokedDevice = UUID.randomUUID();
        when(aiAutoSettings.set(ownerId, revokedDevice, true))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Device was revoked."));
        client.perform(put("/api/v1/devices/{id}/ai-auto-approve", revokedDevice)
                        .session(session)
                        .with(loopback())
                        .header(csrf.getHeaderName(), csrf.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isConflict());

        verify(aiAutoSettings, never()).set(ownerId, deviceId, true);
    }

    @Test
    void allowsAuthenticatedOwnerWithCsrfToReadAndTogglePerDevice() throws Exception {
        when(aiAutoSettings.get(ownerId, deviceId))
                .thenReturn(new AiAutoApprovalSettings.State(deviceId, false));
        when(aiAutoSettings.set(ownerId, deviceId, true))
                .thenReturn(new AiAutoApprovalSettings.State(deviceId, true));

        MockHttpSession session = authenticatedOwnerSession();
        CsrfToken csrf = csrfToken(session);

        client.perform(get("/api/v1/devices/{id}/ai-auto-approve", deviceId)
                        .session(session)
                        .with(loopback()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"deviceId\":\"" + deviceId + "\",\"enabled\":false}", JsonCompareMode.STRICT));

        client.perform(put("/api/v1/devices/{id}/ai-auto-approve", deviceId)
                        .session(session)
                        .with(loopback())
                        .header(csrf.getHeaderName(), csrf.getToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"deviceId\":\"" + deviceId + "\",\"enabled\":true}", JsonCompareMode.STRICT));

        verify(aiAutoSettings).set(ownerId, deviceId, true);
    }

    private MockHttpSession authenticatedOwnerSession() {
        MockHttpSession session = new MockHttpSession();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                ownerId.toString(), null, List.of(new SimpleGrantedAuthority("ROLE_OWNER"))));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }

    private CsrfToken csrfToken(MockHttpSession session) throws Exception {
        when(registry.list()).thenReturn(List.of());
        var request = client.perform(get("/api/v1/tools").session(session).with(loopback()))
                .andExpect(status().isOk())
                .andReturn()
                .getRequest();
        return (CsrfToken) request.getAttribute(CsrfToken.class.getName());
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor loopback() {
        return request -> {
            request.setServerName("localhost");
            request.setRemoteAddr("127.0.0.1");
            return request;
        };
    }
}
