package dev.jarvis.server.auth;

import dev.jarvis.server.audit.AuditEvents;
import dev.jarvis.server.audit.AuditEvents.Kind;
import dev.jarvis.server.security.RateLimits;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class AuthController {

    private final OwnerService owners;
    private final RateLimits limits;
    private final AuditEvents audit;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository tokens;

    AuthController(OwnerService owners, RateLimits limits, AuditEvents audit,
            HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository tokens) {
        this.owners = owners;
        this.limits = limits;
        this.audit = audit;
        this.contexts = contexts;
        this.tokens = tokens;
    }

    @GetMapping("/setup/status")
    SetupStatus status() {
        return new SetupStatus(owners.configured());
    }

    @PostMapping(path = "/setup/owner", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    OwnerService.Owner setup(@RequestBody @Valid Credentials input) {
        return owners.create(input.username(), input.password());
    }

    @GetMapping("/auth/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping(path = "/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    OwnerService.Owner login(@RequestBody @Valid Credentials input, HttpServletRequest request,
            HttpServletResponse response) {
        limits.login();
        return establish(owners.authenticate(input.username(), input.password()), request, response);
    }

    @PostMapping(path = "/auth/desktop", consumes = MediaType.APPLICATION_JSON_VALUE)
    OwnerService.Owner desktop(@RequestBody Boot input, HttpServletRequest request, HttpServletResponse response) {
        limits.login();
        if (!"http://127.0.0.1:8080".equals(request.getHeader("Origin")) || !DesktopBoot.verify(input.proof()))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return establish(owners.desktopOwner(), request, response);
    }

    record Boot(String proof) {
        @Override public String toString() { return "Boot[redacted]"; }
    }

    private OwnerService.Owner establish(OwnerService.Owner owner, HttpServletRequest request,
            HttpServletResponse response) {
        request.getSession();
        request.changeSessionId();
        tokens.saveToken(null, request, response);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(owner.id().toString(), null,
                AuthorityUtils.createAuthorityList("ROLE_OWNER"));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return owner;
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(Authentication authentication, HttpServletRequest request) {
        audit.record(Kind.LOGOUT, UUID.fromString(authentication.getName()), null);
        var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/auth/me")
    OwnerService.Owner me(Authentication authentication) {
        return owners.get(UUID.fromString(authentication.getName()));
    }

    record SetupStatus(boolean configured) {
    }

    record CsrfResponse(String headerName, String token) {
    }

    record Credentials(@NotBlank @Size(max = 64) String username, @NotBlank @Size(max = 72) String password) {
        @Override
        public String toString() {
            return "Credentials[redacted]";
        }
    }
}
