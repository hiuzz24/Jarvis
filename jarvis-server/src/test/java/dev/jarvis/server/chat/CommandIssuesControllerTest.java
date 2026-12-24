package dev.jarvis.server.chat;
import dev.jarvis.server.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.OffsetDateTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=CommandIssuesController.class,excludeAutoConfiguration=UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
class CommandIssuesControllerTest {
    @Autowired MockMvc client;
    @MockitoBean CommandIssues issues;
    private final UUID owner=UUID.randomUUID();
    private MockHttpSession session(String role) {
        var session=new MockHttpSession();var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(owner.toString(),"",List.of(new SimpleGrantedAuthority(role))));
        session.setAttribute("SPRING_SECURITY_CONTEXT",context);return session;
    }
    @Test void requiresOwnerAndNeverCachesTheLocalReport() throws Exception {
        client.perform(get("/api/v1/ai/issues")).andExpect(status().isUnauthorized());
        client.perform(get("/api/v1/ai/issues").session(session("ROLE_OTHER"))).andExpect(status().isForbidden());
        when(issues.list(eq(owner),isNull(),eq(30),eq(false))).thenReturn(new CommandIssues.View(OffsetDateTime.now(),30,1000,false,0,List.of(),List.of()));
        client.perform(get("/api/v1/ai/issues").session(session("ROLE_OWNER")))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.occurrenceCount").value(0));
        verify(issues).list(owner,null,30,false);
    }
    @Test void reportAndBulkReviewRequireCsrfAndUseSessionOwner() throws Exception {
        UUID id=UUID.randomUUID();var session=session("ROLE_OWNER");
        client.perform(post("/api/v1/ai/issues/"+id+"/report").session(session)).andExpect(status().isForbidden());
        var req=client.perform(get("/api/v1/auth/csrf").session(session)).andReturn().getRequest();
        var csrf=(CsrfToken)req.getAttribute(CsrfToken.class.getName());
        client.perform(post("/api/v1/ai/issues/"+id+"/report").session(session).header(csrf.getHeaderName(),csrf.getToken()))
            .andExpect(status().isNoContent());verify(issues).report(owner,id);
        client.perform(put("/api/v1/ai/issues/review").session(session).contentType("application/json").content("{\"requestIds\":[\""+id+"\"],\"reviewed\":true}"))
            .andExpect(status().isForbidden());
        client.perform(put("/api/v1/ai/issues/review").session(session).header(csrf.getHeaderName(),csrf.getToken()).contentType("application/json")
            .content("{\"requestIds\":[\""+id+"\"],\"reviewed\":true}"))
            .andExpect(status().isNoContent());verify(issues).review(owner,List.of(id),true);
    }
}
