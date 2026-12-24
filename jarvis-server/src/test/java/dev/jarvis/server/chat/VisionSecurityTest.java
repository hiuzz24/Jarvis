package dev.jarvis.server.chat;

import dev.jarvis.server.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=VisionController.class,excludeAutoConfiguration=UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
class VisionSecurityTest {
    @Autowired MockMvc client;
    @Autowired HttpSessionCsrfTokenRepository csrf;
    @MockitoBean DeepSeekCloudProvider provider;
    @MockitoBean AiUsage usage;
    @MockitoBean CloudConsents policy;

    @Test void ownerOriginAndCsrfRequiredBeforeImageProcessing() throws Exception {
        var request=new MockHttpServletRequest();
        var saved=csrf.generateToken(request);
        var response=new MockHttpServletResponse();
        csrf.saveToken(saved,request,response);
        // Use the same masked request token that Spring exposes to the browser.
        new org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler().handle(request,response,()->saved);
        var token=(org.springframework.security.web.csrf.CsrfToken)request.getAttribute("_csrf");
        var session=(MockHttpSession)request.getSession();
        var path="/api/v1/ai/vision";
        var origin="http://127.0.0.1:8080";
        client.perform(post(path).session(session).header("Origin",origin).header(token.getHeaderName(),token.getToken())
            .contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        var identity=new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(),null,List.of(new SimpleGrantedAuthority("ROLE_OWNER")));
        session.setAttribute("SPRING_SECURITY_CONTEXT",new SecurityContextImpl(identity));
        client.perform(post(path).session(session).header("Origin",origin).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        client.perform(post(path).session(session).header("Origin","https://example.invalid").header(token.getHeaderName(),token.getToken())
            .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        client.perform(post(path).session(session).header("Origin",origin).header(token.getHeaderName(),token.getToken())
            .contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        verifyNoInteractions(provider,policy,usage);
    }
}
