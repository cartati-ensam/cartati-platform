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
| ADMIN  | ADMIN, AGENT, CLIENT, MERCHANT, ENSEIGNANT | — |
| AGENT  | CLIENT uniquement | 403 `ForbiddenOperationException` |
| CLIENT, MERCHANT, ENSEIGNANT | personne | 403 (bloqué dans `UserController`) |

Règle appliquée dans `UserService.checkCreationAllowed`, couverte par `UserServiceTest`
(`agent_can_create_a_client`, `agent_cannot_create_an_admin`, `agent_cannot_create_an_agent`,
`agent_cannot_create_a_merchant_or_a_teacher`).

### user-service : administration des comptes (CFL-154)

| Endpoint | Rôles | Effet |
|---|---|---|
| `GET /api/users?q=&role=&status=&page=&size=` | ADMIN | liste filtrée ; les totaux sont dans l'objet `page` de la réponse |
| `GET /api/users/stats` | ADMIN | `{clients, agents, admins, locked}` |
| `PATCH /api/users/{id}/block` et `/unblock` | ADMIN ; AGENT sur un CLIENT uniquement | un déblocage remet aussi `failedAttempts` et `lockedAt` à zéro |
| `POST /api/users/{id}/reset-password` | ADMIN | `{user, temporaryPassword}`, mot de passe affiché une seule fois et à changer à la connexion suivante |

- **`q` :** partie du nom (« prénom nom » ou « nom prénom ») ou du téléphone.
- **`status` :** `ACTIVE`, `BLOCKED` (blocage manuel) ou `LOCKED` (5 échecs de connexion). Dans `UserResponse`, un compte
  verrouillé a `status: BLOCKED` et `lockedAt` renseigné.
- **Son propre compte :** un administrateur ne peut ni le bloquer, ni réinitialiser son mot de passe (il passe par
  `change-password`, qui exige l'actuel).
- La réinitialisation ne débloque pas un compte verrouillé : ce sont deux actions séparées.
- **Limite connue :** un agent peut débloquer un client bloqué par un administrateur, car l'auteur du blocage n'est pas enregistré.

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

### gateway-service : la vérification du JWT (CFL-59)

`JwtAuthenticationFilter` s'applique à toutes les requêtes routées :

1. Tout `X-User-Id` et tout `X-User-Roles` envoyés par le client sont supprimés.
2. Seul `POST /api/auth/login` (chemin exact) passe sans token, avec les deux appels de la page de paiement de la
   boutique (CFL-166, `PublicPaymentAccess`) : `POST /api/acquirer/payments` et
   `GET /api/acquirer/payments/{transactionId}`.
   - Ces deux appels sont limités par IP : 20 paiements et 120 suivis de statut par minute, sinon **429**
     `TOO_MANY_REQUESTS` (`cartati.public-payments.*`).
   - Capture, annulation, remboursements et espace marchand exigent toujours un token.
   - Envoyés avec un token, ces deux appels sont vérifiés comme les autres.

   Tout le reste exige `Authorization: Bearer <JWT>`, sinon la réponse est **401** `UNAUTHENTICATED`. La cause
   (expiré, mauvaise signature…) n'est pas détaillée.
3. Le token est vérifié : signature **HS256 imposée par la Gateway** (un token `alg: none` ou HS512 est refusé),
   expiration et `iss = user-service`.
4. `X-User-Id` est écrit à partir du claim `sub`. Les services derrière la Gateway lisent donc un identifiant
   qui vient du token, jamais du client.
5. `X-User-Roles` (CFL-155) est écrit à partir du claim `roles`, séparés par des virgules : `CLIENT` ou
   `AGENT,ADMIN`. Il permet à un service de laisser un AGENT ou un ADMIN ouvrir la carte ou le compte d'un autre
   client. Découper sur la virgule et comparer chaque rôle en entier. Si le token n'a aucun rôle, le header est
   absent : ne donner alors aucun droit particulier.

La Gateway utilise la même variable `JWT_SECRET` que user-service et refuse aussi de démarrer sans elle.
Tests : `JwtAuthenticationFilterTest` (comportement du filtre), `JwtDecoderTest` (token), `JwtPropertiesTest` (clé).

### gateway-service : les chemins réservés à un rôle (CFL-61)

Après la vérification du token, la Gateway compare le claim `roles` à la liste de `RoleAccessRules` :

| Chemin | Rôles acceptés |
|---|---|
| `/api/admin/fault-mode/**` | ENSEIGNANT seul (un ADMIN est refusé) |
| `/api/merchants/**`, `/api/terminals/**` | MERCHANT, ADMIN |
| `/api/reconciliation/**` | ADMIN (CFL-118) |
| `POST /api/cardholders`, `POST /api/cards`, `POST /api/issuer/accounts/**` | AGENT, ADMIN (CFL-60) |
| tout autre chemin | tout utilisateur connecté : le service vérifie lui-même |

Mauvais rôle → **403** `FORBIDDEN`, et la requête n'atteint pas le service. Sans token → toujours **401**.

La Gateway vérifie le **rôle**, pas le **propriétaire** : le module `merchant` doit encore vérifier que le
commerçant demandé appartient à `X-User-Id`.

### gateway-service : les routes et le CORS (CFL-60)

Les routes sont dans `application.yml`. C'est une **liste de chemins ouverts** : un chemin absent répond **404**.

| Chemin | Service |
|---|---|
| `/api/auth/**`, `/api/users/**` | user-service |
| `/api/acquirer/**`, `/api/terminal/**`, `/api/merchants/**`, `/api/terminals/**` | acquirer-service |
| `/api/admin/fault-mode/**` | switch-service |
| `/api/tokens` | fraud-service |
| `/api/issuer/accounts/**`, `/prepaid/**`, `/otp/**`, `/cards/**`, `/api/reconciliation/**` | issuer-service |
| `/api/cardholders/**`, `/api/cards/**`, `/api/operations/**` | card-service |

**Jamais exposés**, car réservés aux appels entre services : `/internal/**`, `/api/switch/**`, `/api/fraud/**`,
`/api/issuer/authorizations/**`, `/api/issuer/refunds`. Un client qui appellerait directement l'émetteur
contournerait l'acquéreur, le switch et la détection de fraude.

**Nouvel endpoint pour un frontend ?** S'il n'est sous aucun de ces chemins, ajouter le chemin dans
`application.yml` et une ligne dans `GatewayRoutesTest`.

**CORS :** origines exactes, jamais `*`. Par défaut `http://localhost:4200`, `https://localhost` (Android,
Capacitor 6), `capacitor://localhost` (iOS) et `http://localhost`. Les domaines Vercel s'ajoutent avec la
variable `CORS_ALLOWED_ORIGINS` (`deploy/.env.example`). Le CORS protège les utilisateurs d'un navigateur,
pas l'API : Postman ou curl l'ignorent, c'est le JWT qui protège.

**Limites connues :**
- `password_change_required` n'est pas encore appliqué par la Gateway : un token à mot de passe provisoire passe partout.
- `user-service` n'est plus publié par `deploy/docker-compose.yml` (CFL-60). Les autres services le sont encore sur
  `127.0.0.1`, pour Swagger : sur la machine d'intégration elle-même, un appel direct contourne la Gateway.
- Les services font confiance à `X-User-Id` et à `X-User-Roles`, mais card-service ne vérifie pas encore que la carte appartient à
  l'appelant pour le blocage, l'opposition et les plafonds.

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
- [x] (CFL-59) JWT, part 2: the gateway validates the token, strips any incoming `X-User-Id` and sets it from the token.
- [x] (CFL-61) Roles MERCHANT and ENSEIGNANT, and role-restricted paths on the gateway.
- [ ] Gateway: enforce `password_change_required` (only `/api/auth/change-password` allowed).
- [x] (CFL-60) Close the direct port 8081 of user-service on the shared environment.
- [x] (CFL-60) Gateway routes for the team services and frontends, CORS limited to the project's frontends.
- [ ] `X-Correlation-Id` appears twice in responses (set by the gateway AND by user-service). Fix: `DedupeResponseHeader=X-Correlation-Id` default filter on the gateway, or only set it in the gateway.
