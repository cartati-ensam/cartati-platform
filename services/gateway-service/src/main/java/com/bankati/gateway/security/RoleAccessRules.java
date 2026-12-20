package com.bankati.gateway.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Chemins réservés à certains rôles (claim "roles" du JWT), pour toutes les méthodes ou une seule.
 *
 * Un chemin absent de cette liste reste ouvert à tout utilisateur connecté : c'est alors au service
 * de vérifier le rôle (ex. UserController) ou le propriétaire de la donnée.
 *
 * La Gateway vérifie le rôle, pas le propriétaire : "ce commerçant est-il bien le mien ?"
 * reste à la charge du module merchant, à partir de X-User-Id.
 */
@Component
public class RoleAccessRules {

    private static final List<Rule> RULES = List.of(
            // Mode panne (CFL-100) : réservé à l'enseignant, même un ADMIN est refusé
            rule("/api/admin/fault-mode/**", "ENSEIGNANT"),
            // Espace commerçant (CFL-105) ; l'ADMIN gère les commerçants et leurs terminaux
            rule("/api/merchants/**", "MERCHANT", "ADMIN"),
            rule("/api/terminals/**", "MERCHANT", "ADMIN"),
            // Rapport d'écarts du back-office (CFL-118)
            rule("/api/reconciliation/**", "ADMIN"),
            // Agence : un porteur ne crée ni son dossier, ni sa carte, ni son compte, et ne se crédite pas.
            // Chemins exacts pour les cartes : POST /api/cards/{id}/block reste ouvert au porteur.
            rule(HttpMethod.POST, "/api/cardholders", "AGENT", "ADMIN"),
            rule(HttpMethod.POST, "/api/cards", "AGENT", "ADMIN"),
            rule(HttpMethod.POST, "/api/issuer/accounts/**", "AGENT", "ADMIN"));

    /** Vrai si l'un des rôles donne accès à ce chemin, ou si le chemin n'est pas réservé. */
    public boolean isAllowed(HttpMethod method, PathContainer path, Collection<String> roles) {
        return RULES.stream()
                .filter(rule -> rule.method() == null || rule.method().equals(method))
                .filter(rule -> rule.path().matches(path))
                .allMatch(rule -> roles.stream().anyMatch(rule.roles()::contains));
    }

    private static Rule rule(String path, String... roles) {
        return rule(null, path, roles);
    }

    private static Rule rule(HttpMethod method, String path, String... roles) {
        return new Rule(method, PathPatternParser.defaultInstance.parse(path), Set.of(roles));
    }

    /** @param method méthode concernée, ou null pour toutes */
    private record Rule(HttpMethod method, PathPattern path, Set<String> roles) {
    }
}
