package dev.jarvis.server.health;

import dev.jarvis.server.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = HealthController.class, excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
class HealthApiIntegrationTest {

    @Autowired
    private MockMvc client;

    @Test
    void returnsApplicationHealthContract() throws Exception {
        client.perform(get("/api/v1/health").with(request -> {
            request.setServerName("localhost");
            return request;
        })).andExpect(status().isOk()).andExpect(content().json("""
                {"status":"UP","application":"JARVIS","version":"0.0.1"}
                """, org.springframework.test.json.JsonCompareMode.STRICT));
    }

    @Test
    void rejectsUnsupportedMethodWithProblemDetails() throws Exception {
        MockHttpSession session = new MockHttpSession();
        var request = client.perform(get("/api/v1/health").session(session)).andReturn().getRequest();
        var csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        client.perform(post("/api/v1/health").session(session).header(csrf.getHeaderName(), csrf.getToken()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
