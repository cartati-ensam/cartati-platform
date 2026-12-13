# cartati-common

The **only** shared Java code of CARTATI (cahier §2.4). Plain Java 21, no Spring, no
runtime dependency. Published at a **fixed version** to GitHub Packages.

| Class | What |
|---|---|
| `com.cartati.common.money.Money` | Amount in cents (`long`) ↔ `BigDecimal`. No `double`, ever. Exact by default, explicit `RoundingMode` otherwise |
| `com.cartati.common.status.TransactionStatus` | `EN_ATTENTE`, `OTP_REQUIRED`, `AUTORISEE`, `REFUSEE`, `ANNULEE`, `CAPTUREE`, `REMBOURSEE` + allowed transitions (`transitionTo` throws `IllegalTransitionException`) |
| `com.cartati.common.status.RefusalCode` | The 9 refusal codes, French label for screens, who decides, retryable or not |
| `com.cartati.common.time.DateTimes` | ISO 8601 UTC: `format`, `parse` (offset required), `utcDate`, day bounds |
| `com.cartati.common.card.PanMasking` | `mask(pan)` → `497010******1234` (contract `MaskedPan`), `isMasked` |
| `com.cartati.common.logging.SensitiveDataMasker` | Removes PAN, CVV, OTP, PIN from any text |
| `com.cartati.common.logging.MaskingPatternLayoutEncoder` | Logback encoder: every log line goes through `SensitiveDataMasker` |
| `com/cartati/common/logging/console-appender.xml` | Ready-made `CONSOLE` appender: masked, `[tx=<transactionId>]` on every line, UTC dates |
| `com.cartati.common.logging.TransactionMdc` | `transactionId` in the MDC: `set`, `open` (try-with-resources), `current`, `clear` |
| `com.cartati.common.logging.TransactionIdMdcFilter` | Servlet filter: `transactionId` from `X-Transaction-Id` or the path into the MDC, removed at the end |
| `com.cartati.common.error.Problem` / `ErrorCode` | RFC 7807 error body (contract `Problem`) and the common error codes |

Same values as `contracts/common/common.yaml` (statuses, refusal codes, error codes and their
HTTP status, `MaskedPan` pattern): `ContractAlignmentTest` fails if they differ.

SLF4J, Logback and the Servlet API are `provided`: the library uses the versions already in
every Spring Boot service and brings nothing at runtime.
Explanation of statuses and codes: `docs/reference/statuts-et-codes-de-refus.md`.

## Examples

```java
Money amount = Money.ofMinor(request.amountMinor(), request.currency()); // from a DTO
BigDecimal forCalculation = amount.toBigDecimal();                       // 12.50
long forTheDatabase = amount.amountMinor();                              // 1250

payment.setStatus(payment.getStatus().transitionTo(TransactionStatus.AUTORISEE));

String message = RefusalCode.SOLDE_INSUFFISANT.label();                  // "Solde insuffisant"
String createdAt = DateTimes.format(DateTimes.now(clock));               // 2027-01-15T10:00:00Z

String masked = PanMasking.mask(request.pan());                          // 497010******1234
```

## Safe logs and transactionId in every line (every service)

**1. `src/main/resources/logback-spring.xml`** (replaces Spring Boot's default console):

```xml
<configuration>
    <include resource="com/cartati/common/logging/console-appender.xml"/>
    <root level="INFO">
        <appender-ref ref="CONSOLE"/>
    </root>
</configuration>
```

Every line then looks like this, PAN / CVV / OTP masked even inside exceptions:

```
2027-01-15T10:00:00.123Z  INFO [nio-8087-exec-1] [6f1e…,9a2b…] [tx=3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c] c.c.issuer.service.AuthorizationService : Received Req[pan=497010******1234, cvv=***, otp=***]
```

To change the format, set the `CARTATI_LOG_PATTERN` property before the include (keep `[tx=%X{transactionId:-}]`).

**2. The filter**, in a `@Configuration` (Spring Boot registers any `Filter` bean):

```java
@Bean
TransactionIdMdcFilter transactionIdMdcFilter() {
    return new TransactionIdMdcFilter();   // X-Transaction-Id header, or /authorizations|payments|transactions/{id}
}
```

**3. When the id is only in the body** (e.g. `POST /api/switch/authorizations`), first line of the
controller: `TransactionMdc.set(request.transactionId());`, the filter removes it at the end.

**4. RabbitMQ listeners, schedulers** (no HTTP filter):

```java
@RabbitListener(queues = "...")
void on(TransactionStatusChanged event) {
    try (var tx = TransactionMdc.open(event.transactionId())) {
        ...
    }
}
```

The MDC belongs to the thread: `@Async` code or another executor must call `TransactionMdc` again.

The masking is a safety net, not a permission: never log a PAN, CVV or OTP on purpose. A CVV or
OTP written alone (`"code 482915 invalide"`) cannot be recognized; it is only caught next to its
name (`otp=`, `"cvv":`, `otpCode:` …).

## Error format (RFC 7807)

Every 4xx / 5xx answer is a `Problem` (contract `common.yaml#/components/schemas/Problem`),
Content-Type `application/problem+json`. Programs test `code`: one of `ErrorCode`, or a code of
your own service (`ACCOUNT_BLOCKED`…) in `UPPER_SNAKE_CASE`.

| `ErrorCode` | HTTP |
|---|---|
| `VALIDATION_ERROR`, `MALFORMED_REQUEST` | 400 |
| `UNAUTHENTICATED` | 401 |
| `FORBIDDEN` | 403 |
| `NOT_FOUND` | 404 |
| `IDEMPOTENCY_CONFLICT`, `INVALID_STATUS_TRANSITION` | 409 |
| `INTERNAL_ERROR` | 500 |
| `SERVICE_UNAVAILABLE` | 503 |
| `UPSTREAM_TIMEOUT` | 504 |

In the `@RestControllerAdvice`, turn it into Spring's `ProblemDetail`:

```java
static ResponseEntity<ProblemDetail> toResponse(Problem p) {
    ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(p.status()), p.detail());
    body.setType(p.type());
    body.setTitle(p.title());
    body.setProperty("code", p.code());
    if (p.transactionId() != null) {
        body.setProperty("transactionId", p.transactionId());
    }
    return ResponseEntity.status(p.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
}

@ExceptionHandler(MethodArgumentNotValidException.class)
ResponseEntity<ProblemDetail> invalid(MethodArgumentNotValidException ex) {
    return toResponse(Problem.of(ErrorCode.VALIDATION_ERROR, "amountMinor must be >= 1")
            .withTransactionId(TransactionMdc.current()));
}
```

`Problem` masks a PAN / CVV / OTP put in `detail` by mistake. For `INTERNAL_ERROR`, never put
the exception message in `detail`; log it (masked) instead.

## Use it in a team repo

**1. Root `pom.xml`** of the team repo:

```xml
<properties>
    <cartati-common.version>1.1.0</cartati-common.version>
</properties>

<repositories>
    <repository>
        <id>github</id>
        <url>https://maven.pkg.github.com/cartati-ensam/cartati-platform</url>
    </repository>
</repositories>

<dependencyManagement>
    <dependencies>
        <!-- next to spring-cloud-dependencies and springdoc -->
        <dependency>
            <groupId>com.cartati</groupId>
            <artifactId>cartati-common</artifactId>
            <version>${cartati-common.version}</version>
        </dependency>
    </dependencies>
</dependencyManagement>
```

**2. Each service `pom.xml`:**

```xml
<dependency>
    <groupId>com.cartati</groupId>
    <artifactId>cartati-common</artifactId>
</dependency>
```

**3. On your machine** (once): GitHub Packages needs a token even for a public package.
Create a *classic* token with only `read:packages` (GitHub → Settings → Developer settings →
Personal access tokens), then `~/.m2/settings.xml`:

```xml
<settings>
  <servers>
    <server>
      <id>github</id>
      <username>YOUR_GITHUB_LOGIN</username>
      <password>YOUR_TOKEN</password>
    </server>
  </servers>
</settings>
```

**4. In the team's CI** (each `.github/workflows/*.yml` that builds with Maven):

```yaml
permissions:
  contents: read
  packages: read        # (write if the job also pushes an image)

# in the setup-java step:
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "21"
          cache: maven
          server-id: github
# and on the Maven step:
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
```

## Release a new version

The library is frozen after Sprint 0. A change = a Jira ticket + a PR approved by the three teams.

1. Change the code **and** `<version>` in `pom.xml` (1.0.0 → 1.1.0; breaking change → 2.0.0).
2. After merge on `main`: `git tag cartati-common-v1.1.0 && git push origin cartati-common-v1.1.0`.
3. The `cartati-common` workflow checks tag = pom version, runs the tests, publishes.
4. Each team bumps `cartati-common.version` in its own PR.

Build locally: `./mvnw -f libs/cartati-common/pom.xml verify` (from the `cartati-platform` root).
