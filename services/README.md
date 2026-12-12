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
- [ ] Replace `X-User-Id` trust with JWT: user-service issues the token, the gateway validates it, strips any incoming `X-User-Id` and sets it from the token.
- [ ] Gateway routes for the team services and frontends.
- [ ] `X-Correlation-Id` appears twice in responses (set by the gateway AND by user-service). Fix: `DedupeResponseHeader=X-Correlation-Id` default filter on the gateway, or only set it in the gateway.
