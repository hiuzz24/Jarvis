package dev.jarvis.server.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.audit.AuditEvents;
import dev.jarvis.server.security.RateLimits;
import dev.jarvis.server.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=AuthController.class,excludeAutoConfiguration=UserDetailsServiceAutoConfiguration.class)
@Import({SecurityConfig.class, RateLimits.class})
class DesktopAuthTest {
    @Autowired MockMvc client;
    @MockitoBean OwnerService owners;
    @MockitoBean AuditEvents audit;

    @Test void desktopRequiresCsrfOriginAndProofAndEstablishesOrdinaryOwnerSession() throws Exception {
        String endpoint="/api/v1/auth/desktop", origin="http://127.0.0.1:8080";
        String body="{\"proof\":\"fixture\"}";
        client.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        client.perform(post(endpoint).header("Origin",origin).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        var response=client.perform(get("/api/v1/auth/csrf")).andReturn();
        var session=(MockHttpSession)response.getRequest().getSession(false);
        var csrf=new ObjectMapper().readTree(response.getResponse().getContentAsString());
        String name=csrf.get("headerName").asText(), value=csrf.get("token").asText();
        client.perform(post(endpoint).session(session).header(name,value).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        client.perform(post(endpoint).session(session).header(name,value).header("Origin",origin)
                .contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        verifyNoInteractions(owners);
        var owner=new OwnerService.Owner(UUID.randomUUID(),"fixture");
        when(owners.desktopOwner()).thenReturn(owner);
        when(owners.get(owner.id())).thenReturn(owner);
        try(var boot=mockStatic(DesktopBoot.class)) {
            boot.when(()->DesktopBoot.verify("fixture")).thenReturn(true);
            client.perform(post(endpoint).session(session).header(name,value).header("Origin",origin)
                    .contentType("application/json").content(body)).andExpect(status().isOk());
        }
        client.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk());
        client.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }
}
