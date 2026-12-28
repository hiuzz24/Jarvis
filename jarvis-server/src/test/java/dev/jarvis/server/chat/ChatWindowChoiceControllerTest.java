package dev.jarvis.server.chat;

import dev.jarvis.server.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ChatController.class, excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
class ChatWindowChoiceControllerTest {
    @Autowired MockMvc client;
    @MockitoBean ChatStore store;
    @MockitoBean AiTurns turns;
    @MockitoBean AiProviders providers;
    @MockitoBean AiWorker worker;
    @MockitoBean TaskHistory tasks;
    @MockitoBean ExecutionModeRegistry executionModes;
    @MockitoBean LoopCoordinator loops;

    private final UUID owner = UUID.randomUUID();
    private final UUID turnId = UUID.randomUUID();
    private final UUID deviceId = UUID.randomUUID();

    private MockHttpSession session(String role) {
        var session = new MockHttpSession();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                owner.toString(), "", List.of(new SimpleGrantedAuthority(role))));
        session.setAttribute("SPRING_SECURITY_CONTEXT", context);
        return session;
    }

    private CsrfToken csrf(MockHttpSession session) throws Exception {
        var req = client.perform(get("/api/v1/auth/csrf").session(session)).andReturn().getRequest();
        return (CsrfToken) req.getAttribute(CsrfToken.class.getName());
    }

    private String body(String choiceJson) {
        return "{\"deviceId\":\"" + deviceId + "\""
                + (choiceJson == null ? "" : ",\"choice\":" + choiceJson)
                + ",\"cloudConsent\":true}";
    }

    @Test void windowChoiceEnforcesOwnerRoleCsrfIdempotencyAndValidation() throws Exception {
        String path = "/api/v1/ai/turns/" + turnId + "/window-choice";
        UUID key = UUID.randomUUID();
        client.perform(post(path).header("Idempotency-Key", key.toString())
                        .contentType("application/json").content(body("\"ALLOW\"")))
                .andExpect(status().isForbidden());

        var anonSession = new MockHttpSession();
        var anonCsrf = csrf(anonSession);
        client.perform(post(path).session(anonSession).header(anonCsrf.getHeaderName(), anonCsrf.getToken())
                        .header("Idempotency-Key", key.toString())
                        .contentType("application/json").content(body("\"ALLOW\"")))
                .andExpect(status().isUnauthorized());

        var otherSession = session("ROLE_OTHER");
        var otherCsrf = csrf(otherSession);
        client.perform(post(path).session(otherSession).header(otherCsrf.getHeaderName(), otherCsrf.getToken())
                        .header("Idempotency-Key", key.toString())
                        .contentType("application/json").content(body("\"ALLOW\"")))
                .andExpect(status().isForbidden());

        var ownerSession = session("ROLE_OWNER");
        client.perform(post(path).session(ownerSession).header("Idempotency-Key", key.toString())
                        .contentType("application/json").content(body("\"ALLOW\"")))
                .andExpect(status().isForbidden());

        var token = csrf(ownerSession);
        client.perform(post(path).session(ownerSession).header(token.getHeaderName(), token.getToken())
                        .contentType("application/json").content(body("\"ALLOW\"")))
                .andExpect(status().isBadRequest());

        for (String invalid : List.of(body(null), body("null"), body("\"MAYBE\""))) {
            client.perform(post(path).session(ownerSession).header(token.getHeaderName(), token.getToken())
                            .header("Idempotency-Key", key.toString())
                            .contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(turns);
    }

    @Test void windowChoiceDelegatesAllowKeepAndPropagatesConflict() throws Exception {
        String path = "/api/v1/ai/turns/" + turnId + "/window-choice";
        var ownerSession = session("ROLE_OWNER");
        var token = csrf(ownerSession);
        UUID allowKey = UUID.randomUUID();
        UUID keepKey = UUID.randomUUID();
        UUID conflictKey = UUID.randomUUID();
        UUID nextId = UUID.randomUUID();
        var accepted = new ChatStore.Turn(nextId, "deepseek", DeepSeekCloudProvider.MODEL,
                ChatStore.State.QUEUED, null, "Test", null, null,
                OffsetDateTime.now(), null, null, null, null, null, null);
        when(turns.chooseWindow(owner, turnId, deviceId, allowKey, true, ExistingWindowIntent.Choice.ALLOW))
                .thenReturn(accepted);
        when(turns.chooseWindow(owner, turnId, deviceId, keepKey, true, ExistingWindowIntent.Choice.KEEP))
                .thenReturn(accepted);
        when(turns.chooseWindow(owner, turnId, deviceId, conflictKey, true, ExistingWindowIntent.Choice.ALLOW))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Window question changed"));

        client.perform(post(path).session(ownerSession).header(token.getHeaderName(), token.getToken())
                        .header("Idempotency-Key", allowKey.toString())
                        .contentType("application/json").content(body("\"ALLOW\"")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(nextId.toString()));

        client.perform(post(path).session(ownerSession).header(token.getHeaderName(), token.getToken())
                        .header("Idempotency-Key", keepKey.toString())
                        .contentType("application/json").content(body("\"KEEP\"")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(nextId.toString()));

        client.perform(post(path).session(ownerSession).header(token.getHeaderName(), token.getToken())
                        .header("Idempotency-Key", conflictKey.toString())
                        .contentType("application/json").content(body("\"ALLOW\"")))
                .andExpect(status().isConflict());

        verify(turns).chooseWindow(owner, turnId, deviceId, allowKey, true, ExistingWindowIntent.Choice.ALLOW);
        verify(turns).chooseWindow(owner, turnId, deviceId, keepKey, true, ExistingWindowIntent.Choice.KEEP);
        verify(turns).chooseWindow(owner, turnId, deviceId, conflictKey, true, ExistingWindowIntent.Choice.ALLOW);
    }
}
