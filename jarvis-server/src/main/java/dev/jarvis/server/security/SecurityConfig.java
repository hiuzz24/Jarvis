package dev.jarvis.server.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, HttpSessionSecurityContextRepository contexts,
            HttpSessionCsrfTokenRepository tokens, @Value("${jarvis.browser-origins}") String browserOrigins)
            throws Exception {
        Set<String> origins = Arrays.stream(browserOrigins.split(","))
                .map(String::strip)
                .collect(Collectors.toUnmodifiableSet());
        return http
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .securityContext(context -> context.securityContextRepository(contexts))
                .csrf(csrf -> csrf.csrfTokenRepository(tokens)
                        .ignoringRequestMatchers("/api/v1/agent/pair", "/api/v1/agent/payloads/*"))
                .addFilterBefore(new LocalOriginFilter(origins), CsrfFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> response.setStatus(401))
                        .accessDeniedHandler((request, response, failure) -> response.setStatus(403)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/api/v1/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/actuator/health",
                                "/api/v1/actuator/health/db", "/api/v1/setup/status", "/api/v1/auth/csrf",
                                "/ws/agent").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/setup/owner", "/api/v1/auth/login", "/api/v1/auth/desktop",
                                "/api/v1/agent/pair").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/agent/payloads/*").permitAll()
                        .requestMatchers("/api/v1/auth/me", "/api/v1/auth/logout", "/api/v1/devices/**",
                                "/api/v1/tools", "/api/v1/tools/**", "/api/v1/tool-requests",
                                "/api/v1/tool-requests/**", "/api/v1/approvals/**", "/api/v1/conversations",
                                "/api/v1/memories", "/api/v1/memories/**", "/api/v1/conversations/**", "/api/v1/ai/**", "/api/v1/speech/catalog", "/api/v1/cloud-consents/**", "/api/v1/cloud-consents", "/api/v1/voice/**").hasRole("OWNER")
                        .anyRequest().denyAll())
                .build();
    }

    @Bean
    HttpSessionSecurityContextRepository securityContexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    DefaultCookieSerializer sessionCookie() {
        var cookie = new DefaultCookieSerializer();
        cookie.setCookieName("JARVIS_SESSION");
        cookie.setCookiePath("/api");
        cookie.setSameSite("Strict");
        cookie.setUseHttpOnlyCookie(true);
        return cookie;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    private static final class LocalOriginFilter extends OncePerRequestFilter {

        private final Set<String> allowedOrigins;

        LocalOriginFilter(Set<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            String origin = request.getHeader("Origin");
            boolean agent = request.getServletPath().equals("/api/v1/agent/pair")
                    || request.getServletPath().equals("/ws/agent")
                    || request.getServletPath().startsWith("/api/v1/agent/payloads/");
            if (!LocalRequests.isLoopback(request)
                    || (origin != null && (agent || !allowedOrigins.contains(origin)))) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            chain.doFilter(request, response);
        }
    }
}
