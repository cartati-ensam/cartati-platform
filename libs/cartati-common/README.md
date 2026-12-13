# cartati-common

The **only** shared Java code of CARTATI (cahier §2.4). Plain Java 21, no Spring, no
runtime dependency. Published at a **fixed version** to GitHub Packages.

| Class | What |
|---|---|
| `com.cartati.common.money.Money` | Amount in cents (`long`) ↔ `BigDecimal`. No `double`, ever. Exact by default, explicit `RoundingMode` otherwise |
| `com.cartati.common.status.TransactionStatus` | `EN_ATTENTE`, `OTP_REQUIRED`, `AUTORISEE`, `REFUSEE`, `ANNULEE`, `CAPTUREE`, `REMBOURSEE` + allowed transitions (`transitionTo` throws `IllegalTransitionException`) |
| `com.cartati.common.status.RefusalCode` | The 9 refusal codes, French label for screens, who decides, retryable or not |
| `com.cartati.common.time.DateTimes` | ISO 8601 UTC: `format`, `parse` (offset required), `utcDate`, day bounds |

Same values as `contracts/common/common.yaml`: `ContractAlignmentTest` fails if they differ.
Explanation of statuses and codes: `docs/reference/statuts-et-codes-de-refus.md`.

## Examples

```java
Money amount = Money.ofMinor(request.amountMinor(), request.currency()); // from a DTO
BigDecimal forCalculation = amount.toBigDecimal();                       // 12.50
long forTheDatabase = amount.amountMinor();                              // 1250

payment.setStatus(payment.getStatus().transitionTo(TransactionStatus.AUTORISEE));

String message = RefusalCode.SOLDE_INSUFFISANT.label();                  // "Solde insuffisant"
String createdAt = DateTimes.format(DateTimes.now(clock));               // 2027-01-15T10:00:00Z
```

## Use it in a team repo

**1. Root `pom.xml`** of the team repo:

```xml
<properties>
    <cartati-common.version>1.0.0</cartati-common.version>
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
