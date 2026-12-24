package dev.jarvis.server.devices;

import dev.jarvis.server.security.LocalRequests;
import dev.jarvis.server.security.RateLimits;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.util.Map;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@EnableScheduling
class AgentWebSocketConfig implements WebSocketConfigurer {

    private final AgentConnections connections;
    private final DeviceStore devices;
    private final RateLimits limits;

    AgentWebSocketConfig(AgentConnections connections, DeviceStore devices, RateLimits limits) {
        this.connections = connections;
        this.devices = devices;
        this.limits = limits;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(connections, "/ws/agent").addInterceptors(new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                    WebSocketHandler handler, Map<String, Object> attributes) {
                if (!(request instanceof ServletServerHttpRequest servlet)
                        || !LocalRequests.isLoopback(servlet.getServletRequest())
                        || request.getURI().getRawQuery() != null
                        || request.getHeaders().getFirst(HttpHeaders.ORIGIN) != null) {
                    response.setStatusCode(HttpStatus.FORBIDDEN);
                    return false;
                }
                if (!limits.allowHandshake()) {
                    response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                    return false;
                }
                String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                String credential = header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
                var identity = DeviceStore.validCredential(credential) ? devices.authenticate(credential)
                        : java.util.Optional.<DeviceStore.Identity>empty();
                if (identity.isEmpty()) {
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    return false;
                }
                attributes.put(AgentConnections.IDENTITY, identity.get());
                return true;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                    WebSocketHandler handler, Exception exception) {
                // The device is marked online only after its authenticated socket sends a valid hello.
            }
        });
    }

    @Bean
    ServletServerContainerFactoryBean agentSocketLimits() {
        var container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(AgentProtocol.MAX_MESSAGE_BYTES);
        container.setMaxBinaryMessageBufferSize(dev.jarvis.shared.protocol.VoiceAudio.MAX_FRAME);
        container.setMaxSessionIdleTimeout(20_000L);
        container.setAsyncSendTimeout(3_000L);
        return container;
    }
}
