package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.global.auth.jwt.JwtProvider;
import DGU_AI_LAB.admin_be.global.config.RuntimeModeProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
@ConditionalOnProperty(name = "wiki.editor.enabled", havingValue = "true")
public class WikiSocketConfig implements WebSocketConfigurer, HandshakeInterceptor {
    private final WikiCollaboration socket;
    private final JwtProvider jwt;
    private final RuntimeModeProperties mode;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        if (!mode.shadow()) registry.addHandler(socket, "/api/admin/wiki/collab").addInterceptors(this);
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        if (!(request.getPrincipal() instanceof Authentication auth)
                || !(auth.getPrincipal() instanceof CustomUserDetails user) || user.getRole() != Role.ADMIN) return false;
        String header = request.getHeaders().getFirst("Authorization");
        if (header == null || !header.startsWith("Bearer ")) return false;
        var claims = jwt.parseAccessToken(header.substring(7));
        attributes.put("actor", new WikiCollaboration.Actor(user.getUserId(), user.getName(),
                claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant()));
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception exception) {}
}
