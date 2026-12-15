# Starter services

The supervisor's starter code (originally `bankati/backend`), adapted to the platform:

| Module | Port | Notes |
|---|---|---|
| `discovery-service` | 8761 | Eureka server |
| `gateway-service` | 8080 | single entry point, correlation id, start of every trace |
| `user-service` | 8081 | users and roles, database `users_db` |

### user-service : créations autorisées par rôle

| Créateur | Peut créer | Sinon |
|---|---|---|
| ADMIN  | ADMIN, AGENT, CLIENT | — |
| AGENT  | CLIENT uniquement | 403 `ForbiddenOperationException` |
| CLIENT | personne | 403 (bloqué dans `UserController`) |

Règle appliquée dans `UserService.checkCreationAllowed`, couverte par `UserServiceTest`
(`agent_can_create_a_client`, `agent_cannot_create_an_admin`, `agent_cannot_create_an_agent`).

### user-service : le JWT (CFL-58)

`POST /api/auth/login` renvoie `accessToken`, `tokenType` (`Bearer`) et `expiresIn` (en secondes), en plus
de `userId`, `role` et `passwordChangeRequired`.

| Claim | Contenu |
|---|---|
| `sub` | identifiant de l'utilisateur (`users.id`, UUID) |
| `roles` | liste des rôles, ex. `["AGENT"]` |
| `password_change_required` | `true` tant que le mot de passe est provisoire |
| `iss` | `user-service` |
| `iat`, `exp`, `jti` | émission, expiration, identifiant unique du token |

- **Durée de validité : 30 minutes** (`bankati.jwt.ttl` dans `application.yml`). Pas de refresh token pour
  l'instant : à l'expiration, l'utilisateur se reconnecte.
- **Pourquoi court :** un JWT ne peut pas être annulé. Le token d'un utilisateur bloqué reste valide jusqu'à
  son expiration, donc 30 minutes au plus.
- **Signature :** HS256, avec la variable d'environnement `JWT_SECRET`, la même pour user-service et la Gateway.
  La clé est formée des octets UTF-8 de la chaîne (ne pas la décoder en Base64), 32 minimum. Sans elle,
  user-service refuse de démarrer. En local : `openssl rand -base64 32`.
- **Pas de donnée personnelle** dans le token : il est signé, pas chiffré, donc lisible par tous.

Reste à faire dans la Gateway : vérifier la signature (HS256 seulement), `exp` et `iss` ; supprimer tout
`X-User-Id` reçu et le remplir avec `sub` ; si `password_change_required` est vrai, n'autoriser que
`/api/auth/change-password`. D'ici là, user-service fait encore confiance à `X-User-Id`.

Build and test from the repo root (no local Maven needed):

```bash
./mvnw verify                 # Windows: mvnw.cmd verify
```

Already adapted: parent pom `cartati-platform`, Dockerfiles, `DB_HOST`/`DB_USERNAME` variables
matching `deploy/docker-compose.yml`, health probes, Prometheus metrics and Zipkin tracing.

Sprint 0 tickets (not done on purpose — the first two are graded tasks):

- [x] (CFL-21) Planted bug: `UserService.checkCreationAllowed` lets an AGENT create an AGENT → `creatorRole == AGENT && requestedRole != CLIENT`, plus test `agent_cannot_create_an_agent`.
- [ ] Block a user after 5 failed logins. `AuthService` is `@Transactional(readOnly = true)` at class level: the counter update needs its own read-write `@Transactional`, and must not be rolled back by the login failure exception (`noRollbackFor` or a separate bean).
- [ ] Check "blocked" before checking the password; refuse `change-password` for blocked users.
- [ ] Rename `com.cardflow` / `bankati` leftovers to `com.cartati`.
- [x] (CFL-58) JWT, part 1: user-service issues the signed token at login.
- [ ] JWT, part 2: replace `X-User-Id` trust: the gateway validates the token, strips any incoming `X-User-Id` and sets it from the token.
- [ ] Gateway routes for the team services and frontends.
- [ ] `X-Correlation-Id` appears twice in responses (set by the gateway AND by user-service). Fix: `DedupeResponseHeader=X-Correlation-Id` default filter on the gateway, or only set it in the gateway.
