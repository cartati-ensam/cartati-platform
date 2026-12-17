package com.bankati.gateway.filter;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

import com.bankati.gateway.security.RoleAccessRules;

import reactor.core.publisher.Mono;

/**
 * Vérifie le JWT et le rôle de chaque requête, puis écrit l'identité de l'utilisateur dans X-User-Id.
 *
 * Pour chaque requête :
 * 1. tout X-User-Id envoyé par le client est supprimé (il pourrait mentir) ;
 * 2. sauf pour la connexion, un JWT valide est obligatoire, sinon la réponse est 401 ;
 * 3. si le chemin est réservé à certains rôles (RoleAccessRules), le claim "roles" doit en contenir un,
 *    sinon la réponse est 403 ;
 * 4. X-User-Id est recalculé à partir du claim "sub" du token, que seul user-service a pu signer.
 *
 * Sans token, tout est refusé par défaut : seule la connexion est une exception, écrite en toutes lettres.
 */
@Component
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    public static final String USER_ID_HEADER = "X-User-Id";

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String LOGIN_PATH = "/api/auth/login";

    private final ReactiveJwtDecoder jwtDecoder;
    private final RoleAccessRules accessRules;

    public JwtAuthenticationFilter(ReactiveJwtDecoder jwtDecoder, RoleAccessRules accessRules) {
        this.jwtDecoder = jwtDecoder;
        this.accessRules = accessRules;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();

        if (isLogin(request)) {
            return chain.filter(forward(exchange, null));
        }

        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return unauthorized(exchange);
        }
        String token = authorization.substring(BEARER_PREFIX.length()).trim();

        return jwtDecoder.decode(token)
                .flatMap(jwt -> {
                    String userId = jwt.getSubject();
                    if (userId == null || userId.isBlank()) {
                        return unauthorized(exchange);
                    }
                    if (!accessRules.isAllowed(request.getMethod(), request.getPath().pathWithinApplication(),
                            rolesOf(jwt))) {
                        return forbidden(exchange);
                    }
                    return chain.filter(forward(exchange, userId));
                })
                // Même réponse pour toutes les causes : on ne dit pas pourquoi le token est refusé
                .onErrorResume(JwtException.class, e -> unauthorized(exchange));
    }

    /** Seule la connexion est publique. Tout autre chemin, même proche, exige un token. */
    private static boolean isLogin(ServerHttpRequest request) {
        return HttpMethod.POST.equals(request.getMethod()) && LOGIN_PATH.equals(request.getPath().value());
    }

    /** Un token sans claim "roles" n'a aucun rôle : il ne passe sur aucun chemin réservé. */
    private static List<String> rolesOf(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        return roles == null ? List.of() : roles;
    }

    /** Retire le X-User-Id du client, puis met celui du token (aucun pour la connexion). */
    private static ServerWebExchange forward(ServerWebExchange exchange, String userId) {
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove(USER_ID_HEADER);
                    if (userId != null) {
                        headers.set(USER_ID_HEADER, userId);
                    }
                })
                .build();
        return exchange.mutate().request(request).build();
    }

    private static Mono<Void> unauthorized(ServerWebExchange exchange) {
        exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return problem(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "Authentification requise : JWT absent ou invalide");
    }

    /** Utilisateur bien connecté, mais son rôle ne donne pas accès à ce chemin. */
    private static Mono<Void> forbidden(ServerWebExchange exchange) {
        return problem(exchange, HttpStatus.FORBIDDEN, "FORBIDDEN", "Opération non autorisée pour ce rôle");
    }

    /** Format d'erreur commun (contracts/common/common.yaml). Les textes sont des constantes, sans donnée du client. */
    private static Mono<Void> problem(ServerWebExchange exchange, HttpStatus status, String code, String detail) {
        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        String body = "{\"title\":\"%s\",\"status\":%d,\"code\":\"%s\",\"detail\":\"%s\"}"
                .formatted(code, status.value(), code, detail);
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    /** Juste après le CorrelationIdFilter : une réponse 401 ou 403 porte déjà son X-Correlation-Id. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
