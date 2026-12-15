# AmraCare developer handbook

The single reference for anyone, person or AI agent, who builds or tests AmraCare. It describes the code **as it is in this repository**, not as planned. Where something is planned but not built, it says so.

- **Plan and reasoning** live in the architecture document "AmraCare: system architecture and delivery plan" (task ids `DEV-nnn`, `QA-nnn` and edge cases `EC-nn` come from there).
- **This handbook** says what exists, where it is, how it works and the rules for changing it.
- **Keep it true.** Any change that adds or alters a class, table, setting, role, permission, profile, environment variable or CI job updates this file in the same commit. Section 15 lists what to update for each kind of change.

Last updated: 15 December 2026, after DEV-009 and the error-format work.

---

## Contents

1. [What AmraCare is](#1-what-amracare-is)
2. [Repository layout](#2-repository-layout)
3. [Technology and versions](#3-technology-and-versions)
4. [Architecture](#4-architecture)
5. [Backend class reference](#5-backend-class-reference)
6. [Configuration and profiles](#6-configuration-and-profiles)
7. [Database](#7-database)
8. [Login, roles and permissions](#8-login-roles-and-permissions)
9. [Audit trail](#9-audit-trail)
10. [Staff web app](#10-staff-web-app)
11. [Local services](#11-local-services)
12. [Testing](#12-testing)
13. [CI pipeline](#13-ci-pipeline)
14. [Coding rules](#14-coding-rules)
15. [Recipes: how to add things](#15-recipes-how-to-add-things)
16. [Task status and known gaps](#16-task-status-and-known-gaps)
17. [Glossary](#17-glossary)

---

## 1. What AmraCare is

Clinic and hospital management software for small and mid-sized hospitals (up to about 100 beds) in Amravati, Maharashtra. One installation serves many hospitals ("tenants"); a hospital can have several branches ("facilities").

Users: reception, doctors, nurses, pharmacy and store, billing, hospital admin and owner (staff web app); patients (mobile app, later). Languages: English, Marathi, Hindi.

Main areas, in delivery order: OPD (tokens, consultations, prescriptions), pharmacy stock, billing with GST, IPD (beds, admission, discharge), claims (MJPJAY / PM-JAY / TPA), payroll, the AmraCare Health Network (consent-based record sharing between AmraCare clinics), and ABDM (ABHA) integration in Phase 3.

Hosting: Hostinger KVM VPS in India. Lean start is two servers: `app-1` (application) and `db-1` (PostgreSQL), joined by WireGuard.

---

## 2. Repository layout

```
amracare/
├── AGENTS.md                      Short entry point for AI agents; points here
├── CLAUDE.md                      Same, for Claude
├── README.md                      Quick start and task status table
├── docs/DEVELOPMENT.md            This handbook
├── .github/workflows/ci.yml       CI pipeline (section 13)
├── backend/                       Java / Spring Boot API (Gradle)
│   ├── build.gradle.kts           Dependencies and Java toolchain
│   ├── settings.gradle.kts
│   ├── gradlew, gradle/wrapper/   Gradle 9.9.3 wrapper; always use ./gradlew
│   └── src/
│       ├── main/java/in/amracare/
│       │   ├── AmraCareApplication.java
│       │   ├── shared/            Shared kernel: Money, Ids, IstClock, UserError, RequestContext
│       │   ├── api/               Web layer: request ids, RFC 9457 error responses
│       │   ├── numbering/         Gap-free document numbers (bills, receipts, ...)
│       │   ├── tenancy/           TenantScope (hospital per DB transaction)
│       │   ├── identity/          Roles, permissions, token reading, security config
│       │   ├── audit/             AuditLog, @ClinicalRead, audit tables writer
│       │   └── patient/ opd/ pharmacy/ billing/ ipd/ claims/ payroll/ notification/
│       │                          Empty modules (package-info.java only) for later tasks
│       ├── main/resources/
│       │   ├── application.yaml, application-local.yaml, application-prod.yaml
│       │   └── db/migration/V1__tenancy.sql, V2__audit.sql, V3__number_series.sql
│       └── test/
│           ├── java/in/amracare/  JUnit tests (section 12)
│           └── sql/               Database safety checks run against real PostgreSQL
├── web/                           Staff web app: React + TypeScript + Vite (pnpm)
└── infra/
    ├── compose.yaml               Local services (PostgreSQL, Keycloak, RabbitMQ, ...)
    ├── db-init.sql                Creates the database and its two roles
    └── keycloak/amracare-realm.json   Login server setup, loaded on start
```

---

## 3. Technology and versions

Versions are what the build actually resolves today. Change them only on purpose and record the change here.

| Area | Technology | Version | Where set |
|---|---|---|---|
| Language | Java | 25 (LTS) in CI and production. `-PjavaVersion=21` builds on a machine with only JDK 21 | `build.gradle.kts` toolchain |
| Build | Gradle (wrapper) | 9.9.3 (Gradle 8 cannot run on Java 25) | `gradle/wrapper/gradle-wrapper.properties` |
| Framework | Spring Boot | 4.2.0 (Spring Framework 7.1, Spring Security 7) | `build.gradle.kts` plugins |
| Modules | Spring Modulith | 2.0.0 | `springModulithVersion` |
| JSON | Jackson | 3.x, package `tools.jackson` (not `com.fasterxml`) | via Boot |
| DB access | Spring `JdbcClient` (+ Spring Data JDBC available) | via Boot | |
| Migrations | Flyway via `spring-boot-starter-flyway` | via Boot | Boot 4 needs the starter; `flyway-core` alone does nothing |
| Database | PostgreSQL | 18 (CI and production). Checks also pass on 16 | `infra/compose.yaml`, CI |
| Login server | Keycloak | 26.4 | `infra/compose.yaml` |
| AOP | `spring-boot-starter-aspectj` | via Boot | for `@ClinicalRead` |
| Tests | JUnit 5, AssertJ, Spring Modulith test, Testcontainers 2.x | via Boot / BOM | |
| Web | React 19, TypeScript 5.9, Vite 7, Vitest 5, pnpm 10, Node 22 | | `web/package.json` |
| Planned, not added yet | RabbitMQ (outbox), Valkey, SeaweedFS, Gotenberg, HAPI FHIR, Orval, React Native Expo | | |

Testcontainers 2.x renamed artifacts: use `org.testcontainers:testcontainers-postgresql` and class `org.testcontainers.postgresql.PostgreSQLContainer`.

---

## 4. Architecture

### 4.1 Shape

One deployable Spring Boot application, split into **modules** enforced by Spring Modulith. Each direct sub-package of `in.amracare` is a module. Rules:

- A module's **public API** is the public types in its root package (for example `in.amracare.audit.AuditLog`). Everything else is internal: package-private classes, or sub-packages.
- Another module may use only that public API, or listen to its events (events arrive with DEV-010).
- No cycles between modules.
- `shared` is a shared module (`@Modulithic(sharedModules = "shared")`): every module may use it, and it depends only on the JDK.
- `ModuleStructureTest` runs `ApplicationModules.of(AmraCareApplication.class).verify()` in every build. A forbidden call fails the build.

### 4.2 Modules

| Module | Responsibility | State | Uses |
|---|---|---|---|
| `shared` | Money, ids, IST time, `UserError`, request-id names | Built | JDK only |
| `api` | Request-id filter; turns every error into RFC 9457 JSON | Built | `identity`, `shared` |
| `numbering` | Gap-free document numbers per branch, series and financial year | Built (DEV-009) | `tenancy`, `shared` |
| `tenancy` | Hospitals and branches; sets the hospital per DB transaction | `TenantScope` built; tables in V1 | Spring JDBC |
| `identity` | Roles, permissions, reading the access token, HTTP security | Built (DEV-007) | Spring Security |
| `audit` | Change log and clinical access log | Built (DEV-008) | `identity`, `tenancy`, `shared` |
| `patient` | Patient registry, AmraCare Health Card, ABHA fields | Table in V1 only | |
| `opd` | Appointments, tokens, consultations, prescriptions | Empty | |
| `pharmacy` | Stock, batches, first-expiry-first-out dispensing | Empty | |
| `billing` | Bills, GST invoices, payments, number series | Empty | |
| `ipd` | Wards, beds, admission, discharge | Empty | |
| `claims` | MJPJAY / PM-JAY / TPA claims | Empty | |
| `payroll` | Attendance and payouts | Empty | |
| `notification` | WhatsApp and SMS in en / mr / hi | Empty | |

### 4.3 How a request flows (target design; parts marked ✱ are not built yet)

```
Browser / app
  │  HTTPS, Authorization: Bearer <Keycloak access token>
  ▼
Traefik (TLS) ─► Spring Boot app-1
  1. SecurityConfig: token signature, issuer and expiry checked (Spring Security resource server)
  0. RequestIdFilter (runs first) takes a safe X-Request-Id or makes one; puts it in the logging context
     (MDC key "requestId") and the response header
  3. Controller ✱ → service method
  4. CurrentUserProvider.current() → CurrentUser {userId, tenantId, facilityIds, roles}
  5. Access.require(user, Permission.X, facilityId)  → Access.Denied → ProblemHandler → HTTP 403 (RFC 9457 body)
  6. @Transactional: TenantScope.apply(jdbc, user.tenantId())  → PostgreSQL row-level security now limits
     every query to this hospital
  7. SQL through JdbcClient as role amracare_app
  8. AuditLog.record(...) in the same transaction (changes)  /  @ClinicalRead (reads)
     Documents that need a number call NumberSeries.next(...) in the same transaction
  Any exception → ProblemHandler → RFC 9457 JSON with code and requestId (section 5.7)
  9. ✱ Events to other modules through the outbox (DEV-010)
```

Tenant isolation is enforced twice: by the application (the tenant always comes from the token, never from the request body) and by PostgreSQL row-level security (section 7.3). Either one alone would stop a leak.

---

## 5. Backend class reference

Package prefix `in.amracare` is left out below. "Public API" means other modules may use it.

### 5.1 Application

| Class | Kind | What it does |
|---|---|---|
| `AmraCareApplication` | `@SpringBootApplication @Modulithic(sharedModules = "shared")` | Entry point. Declares the modular structure. |

### 5.2 `shared` (public API, used by every module)

| Class | Kind | Details |
|---|---|---|
| `Money` | `record Money(long paise)` | Rupees as whole paise in a `long`. `ofRupees(long)`, `parse("342.50")` (refuses more than 2 decimals, so `"1.005"` throws; `"1.500"` is fine), `plus`, `minus`, `times(qty)`, `percent("18")` (rounds half-up to the paisa, as on a GST invoice), `split(n)` (parts add up exactly; first parts get the leftover paise), `isNegative`, `compareTo`. `toString()` prints Indian grouping: `₹1,12,770.00`, `-₹342.50`. All arithmetic uses `Math.*Exact`, so overflow throws `ArithmeticException`. Never use `double` for money. |
| `Ids` | utility | `newId()` returns a UUIDv7 (RFC 9562): time-ordered, version 7, variant 2, using `SecureRandom`. `timestampOf(uuid)` returns its milliseconds and refuses non-v7 ids. Every primary key is created with `Ids.newId()` in Java, not by the database. |
| `IstClock` | class | Hospital time is always `Asia/Kolkata` (`IstClock.IST`). `new IstClock(Clock)` (inject a fixed `Clock` in tests), `IstClock.system()`, `today()`, `now()`. `financialYear(LocalDate)` returns `"2026-27"` for 1 April 2026 to 31 March 2027. Never use `LocalDate.now()` without a clock: the server runs in UTC, and 20:00 UTC on 31 March is already 1 April in India. |
| `UserError` | `class UserError extends RuntimeException` | A business rule the user can fix. `new UserError(code, message)`: `code` is 1-64 of `a-z 0-9 -` (checked), message is plain words for staff. Becomes HTTP 422 with that code and message. Throw this, not `IllegalArgumentException`, for anything a user caused. |
| `RequestContext` | constants | `MDC_KEY = "requestId"`, `HEADER = "X-Request-Id"`. Used by `api`, `audit` and logging. |

### 5.3 `tenancy`

| Class | Kind | Details |
|---|---|---|
| `TenantScope` | public utility | `apply(JdbcClient, UUID tenantId)` runs `SELECT set_config('app.tenant_id', ?, true)`. The `true` makes it transaction-local (same as `SET LOCAL`), so a pooled connection never carries one hospital's id into another request. Throws `IllegalArgumentException` for a null tenant and `IllegalStateException` outside an active transaction (the setting would not stick). Call it first in every transaction that touches tenant tables. |

### 5.4 `identity` (DEV-007)

| Class | Kind | Details |
|---|---|---|
| `Permission` | public enum | 22 actions, listed in section 8.3. Checked on every API call; app menus follow the same list. |
| `Role` | public enum | `RECEPTION, DOCTOR, NURSE, PHARMACIST, BILLING, ADMIN, OWNER`, each with an `EnumSet<Permission>` (`permissions()`). `fromClaim(String)` maps a Keycloak role name, case-insensitively, and returns empty for unknown names (unknown roles are ignored, never trusted). |
| `CurrentUser` | public record | `(String userId, UUID tenantId, Set<UUID> facilityIds, Set<Role> roles)`. Sets are copied and immutable. Always built from the token, never from request data. |
| `TokenClaims` | public utility | `toUser(Map<String,Object> claims)` turns access-token claims into a `CurrentUser`. Reads `sub`, `tenant_id`, `facility_ids` (list) and `realm_access.roles` (list). **Fails closed**: throws `TokenClaims.InvalidToken` when the subject is missing, `tenant_id` is missing or not a UUID, any facility id is not a UUID, there is no facility, or there is no known AmraCare role. Keycloak's own roles (`offline_access`, `default-roles-amracare`) are ignored. |
| `Access` | public utility | `can(user, permission, facilityId)` is true only if the user belongs to that facility **and** at least one of their roles has the permission (roles add up). `require(...)` throws `Access.Denied` (field `permission`). The single place for permission decisions: do not write role checks anywhere else. |
| `CurrentUserProvider` | public functional interface | `Optional<CurrentUser> current()`. Empty for scheduled jobs and unauthenticated calls. Tests pass a lambda. |
| `SecurityCurrentUserProvider` | package-private `@Component` | Production implementation: reads the `JwtAuthenticationToken` from Spring Security's context and calls `TokenClaims.toUser`. |
| `SecurityConfig` | package-private `@Configuration` | One `SecurityFilterChain`: `/actuator/health` and `/actuator/health/**` are open; everything else needs a valid Bearer JWT (OAuth2 resource server, issuer from `spring.security.oauth2.resourceserver.jwt.issuer-uri`). Stateless, no sessions, CSRF off (token-only API). |

### 5.5 `audit` (DEV-008)

| Class | Kind | Details |
|---|---|---|
| `AuditLog` | public `@Service` | The module's API. `record(action, entityType, entityId, facilityId, details)` logs a change by the signed-in user and throws `IllegalStateException` if nobody is signed in. `recordSystem(tenantId, job, action, entityType, entityId, details)` logs a change by a job; actor becomes `system:<job>`. Roles are stored lower-case and sorted. |
| `ClinicalRead` | public annotation | Put on service methods that return clinical data. Attributes `resource` (required) and `purpose` (default `"treatment"`). Nested parameter annotations `@ClinicalRead.PatientId` (required, a `UUID`) and `@ClinicalRead.FacilityId` (optional). |
| `AuditEntry` | public record | One `audit_event` row: `tenantId, facilityId, actorId, actorRoles, action, entityType, entityId, details, requestId`. Requires tenant, actor, action, entity type; copies collections. |
| `AccessEntry` | public record | One `access_log` row: `tenantId, facilityId, actorId, actorRoles, patientId, resource, purpose, requestId`. Requires tenant, actor, patient, resource, purpose. |
| `AuditSink` | public interface | `write(AuditEntry)`, `write(AccessEntry)`. Tests use an in-memory list. |
| `JdbcAuditSink` | package-private `@Component` | Writes the rows as `amracare_app`. Change rows use `Propagation.MANDATORY`: they must run inside the transaction of the change they describe, and commit or roll back with it (calling outside a transaction fails). Access rows use `Propagation.REQUIRES_NEW`: a read is logged even if the request fails later. Calls `TenantScope.apply` before inserting. `details` is serialised with Jackson 3 `JsonMapper` into `jsonb`. |
| `ClinicalReadAspect` | package-private `@Aspect @Component` | Around `@ClinicalRead`: refuses with `IllegalStateException` if no user is signed in or the method has no `@PatientId UUID` argument; runs the method; **only after it returns** writes one `AccessEntry`. A method that throws is not logged, because nothing was shown. |
| `RequestIds` | package-private | `current()` reads MDC key `RequestContext.MDC_KEY`, set by `api.RequestIdFilter`. |

### 5.6 `api`

| Class | Kind | Details |
|---|---|---|
| `RequestIdFilter` | public `@Component`, `OncePerRequestFilter`, highest precedence | Uses the caller's `X-Request-Id` when it is 1-64 of `A-Za-z0-9-`, otherwise a new UUIDv7 (so a header cannot inject text into logs). Puts it in MDC and in the response header, removes it from MDC afterwards. Runs before security, so 401 responses carry it too. |
| `ProblemHandler` | public `@RestControllerAdvice`, extends `ResponseEntityExceptionHandler` | Turns exceptions into RFC 9457 JSON (section 5.7). |

### 5.7 Error responses

Every error body is `application/problem+json`:

```json
{ "type": "https://amracare.in/problems/<code>", "title": "...", "status": 403,
  "detail": "plain words for staff", "code": "<code>", "requestId": "<id>", "...": "extra fields" }
```

| Cause | Status | `code` | Extra fields |
|---|---|---|---|
| `Access.Denied` | 403 | `forbidden` | `permission` |
| `TokenClaims.InvalidToken` | 401 | `sign-in-again` | |
| `UserError` | 422 | the error's own code | |
| `@Valid` body fails | 400 | `invalid-input` | `fields`: field name → message |
| Spring MVC errors (unknown path, wrong method, unreadable JSON, ...) | Spring's status | `http-<status>` | |
| Anything else | 500 | `server-error` | none; the full error is in the server log under the same `requestId` |

A missing or invalid token is rejected by Spring Security before the controller, as a plain 401 (with `X-Request-Id`).

### 5.8 `numbering` (DEV-009)

| Class | Kind | Details |
|---|---|---|
| `NumberSeries` | public `@Service` | `configure(tenantId, facilityId, series, prefix)` sets up a series for a branch (`@Transactional`). `next(tenantId, facilityId, series, documentDate)` returns the next `DocumentNumber` in the financial year of `documentDate`; `Propagation.MANDATORY`, so it must run inside the transaction that saves the document. Errors (all `UserError`): `bad-series-name`, `bad-prefix`, `series-exists` (a prefix can't change once numbers may be printed), `prefix-in-use`, `series-not-set-up`, `series-full` (more than 999999 in a year). Permission checks are the caller's job. |
| `DocumentNumber` | public record `(prefix, financialYear, sequence)` | Prints `PREFIX/YYYY/NNNNNN`, e.g. `AMR1/2627/000042`: at most 16 characters of `A-Z 0-9 /`, so it is a valid GST invoice number (rule 46). `of(prefix, date, sequence)` takes the financial year from the date. Validates prefix (1-4 of `A-Z0-9`), year format and 1 ≤ sequence ≤ 999999. |

Series names: lower-case word (`bill`, `receipt`, `refund`, `admission`, `claim`), optionally `:` and a 1-2 character device code for an offline counter (`bill:C1`). An offline counter's series has its own prefix, so offline numbers can never collide with online ones.

### 5.9 Empty modules

`patient, opd, pharmacy, billing, ipd, claims, payroll, notification` contain only `package-info.java` with `@ApplicationModule` and a one-line description. Build them in the order of section 16.

---

## 6. Configuration and profiles

### 6.1 Files

| File | Used when | Contents |
|---|---|---|
| `application.yaml` | Always | App name; **default profile `local`**; Jackson time zone `Asia/Kolkata`; Flyway location `classpath:db/migration`; virtual threads on; graceful shutdown; actuator exposes `health` and `info` with liveness/readiness probes. |
| `application-local.yaml` | Profile `local` (default) | Database `jdbc:postgresql://localhost:5432/amracare` as `amracare_app` / `amracare`; Flyway as `amracare_owner` / `amracare`; issuer `http://localhost:8180/realms/amracare`; `in.amracare` logs at DEBUG. Passwords are for the local containers only. |
| `application-prod.yaml` | Profile `prod` | Every secret from environment variables (below), no defaults, so a missing one stops startup. Hikari pool 20. `server.forward-headers-strategy: framework` (behind Traefik). Root log level INFO. |

Choose a profile with `SPRING_PROFILES_ACTIVE=prod` (environment) or `--spring.profiles.active=prod`. Tests set their own database through `@DynamicPropertySource`.

### 6.2 Environment variables (profile `prod`)

| Variable | Example | Meaning |
|---|---|---|
| `AMRACARE_DB_URL` | `jdbc:postgresql://10.8.0.2:5432/amracare` | db-1 over WireGuard |
| `AMRACARE_DB_PASSWORD` | (secret) | Password of `amracare_app` |
| `AMRACARE_DB_OWNER_PASSWORD` | (secret) | Password of `amracare_owner`, used only by Flyway at startup |
| `AMRACARE_ISSUER_URI` | `https://login.amracare.in/realms/amracare` | Keycloak realm URL; tokens must carry this `iss` |

Secrets never go into the repository. Production values live in the server's environment file managed by Ansible (DEV-016).

### 6.3 Ports (local)

| Service | Port |
|---|---|
| Backend API | 8080 |
| Web app (Vite dev server, proxies `/api` to 8080) | 5173 |
| PostgreSQL | 5432 |
| Keycloak | 8180 |
| RabbitMQ / management UI | 5672 / 15672 |
| Valkey | 6379 |
| SeaweedFS S3 | 8333 |
| Gotenberg | 3000 |
| WireMock (fake WhatsApp, SMS and payment gateways) | 8089 |

---

## 7. Database

### 7.1 Roles

Created by `infra/db-init.sql` before any migration. Neither role may bypass row-level security (`NOBYPASSRLS`).

| Role | Used by | Can |
|---|---|---|
| `amracare_owner` | Flyway (migrations), retention jobs | Owns the tables. Still subject to row-level security, because every table uses `FORCE ROW LEVEL SECURITY`. |
| `amracare_app` | The running application | Only what each migration grants. Today: `SELECT` on `tenant`; `SELECT, INSERT, UPDATE` on `facility`, `patient`, `number_series_config`, `number_series`; `SELECT, INSERT` on `audit_event` and `access_log`. **No `DELETE` anywhere.** |

The database is `amracare`, owned by `amracare_owner`. Local password for both roles: `amracare`.

### 7.2 Migrations

Flyway runs on startup as `amracare_owner`. Files are `V<n>__<name>.sql` in `backend/src/main/resources/db/migration`. **Never edit a migration that has been merged**; add a new one.

| Version | File | Creates |
|---|---|---|
| 1 | `V1__tenancy.sql` | `current_tenant()`, `tenant`, `facility`, `patient`, row-level security on all three, grants |
| 2 | `V2__audit.sql` | `audit_event`, `access_log` (monthly partitions), `ensure_audit_partitions()`, append-only triggers, row-level security, grants |
| 3 | `V3__number_series.sql` | `number_series_config`, `number_series`, row-level security, grants |

### 7.3 Row-level security (tenant isolation, EC-66)

- `current_tenant()` returns `current_setting('app.tenant_id', true)` as a `uuid`, or `NULL` when it is not set or empty.
- Every tenant table has `tenant_id uuid NOT NULL`, `ENABLE` and `FORCE ROW LEVEL SECURITY`, and the policy `tenant_isolation`: `USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())`.
- **Fails closed**: with no tenant set, `tenant_id = NULL` is never true, so queries return no rows and inserts are refused.
- `tenant` itself has policy `tenant_self` (`id = current_tenant()`): a session sees only its own hospital.
- Creating a new tenant row needs the owner role with `FORCE` temporarily off (see `backend/src/test/sql/rls_seed.sql`). A proper onboarding path comes with tenant administration.

### 7.4 Tables

`tenant`

| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | UUIDv7 from Java |
| `name` | text NOT NULL | Hospital name |
| `city` | text NOT NULL | Default `'Amravati'` |
| `created_at` | timestamptz NOT NULL | Default `now()` |

`facility` (a branch of a hospital)

| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | |
| `tenant_id` | uuid NOT NULL → `tenant(id)` | Indexed |
| `name` | text NOT NULL | |
| `gstin` | text | GST number, needed on invoices |
| `beds` | int NOT NULL | Default 0, check 0 to 500 |
| `created_at` | timestamptz NOT NULL | |

`patient`

| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | |
| `tenant_id` | uuid NOT NULL → `tenant(id)` | |
| `mrn` | text NOT NULL | Hospital's own patient number; unique per tenant `(tenant_id, mrn)` |
| `full_name` | text NOT NULL | |
| `phone` | text | |
| `health_card` | text | AmraCare Health Card number |
| `abha_number` | text | ABHA, filled from Phase 3 (DEV-024) |
| `allergies` | text[] NOT NULL | Default `'{}'` |
| `created_at` | timestamptz NOT NULL | |

`audit_event`, partitioned by month on `occurred_at`; primary key `(id, occurred_at)`

| Column | Type | Notes |
|---|---|---|
| `id` | uuid | UUIDv7 |
| `tenant_id` | uuid NOT NULL | |
| `facility_id` | uuid | |
| `occurred_at` | timestamptz NOT NULL | Default `now()` |
| `actor_id` | text NOT NULL | Keycloak subject or `system:<job>` |
| `actor_roles` | text[] NOT NULL | Lower-case role names |
| `action` | text NOT NULL | `entity.verb`, for example `patient.registered`, `bill.cancelled` |
| `entity_type` | text NOT NULL | Table or aggregate name, for example `patient` |
| `entity_id` | uuid | |
| `details` | jsonb NOT NULL | Default `{}`. What changed. Never put whole clinical notes here. |
| `request_id` | text | From `X-Request-Id` (filter not built yet) |

Indexes: `(tenant_id, entity_type, entity_id, occurred_at)` and `(tenant_id, actor_id, occurred_at)`.

`access_log`, partitioned the same way

| Column | Type | Notes |
|---|---|---|
| `id`, `tenant_id`, `facility_id`, `occurred_at`, `actor_id`, `actor_roles`, `request_id` | as above | |
| `patient_id` | uuid NOT NULL | Whose record was opened |
| `resource` | text NOT NULL | `consultation`, `prescription`, `discharge-summary`, ... |
| `purpose` | text NOT NULL | `treatment`, `billing`, `emergency`, ... |

Indexes: `(tenant_id, patient_id, occurred_at)` and `(tenant_id, actor_id, occurred_at)`.

`number_series_config` (one row per branch and series)

| Column | Type | Notes |
|---|---|---|
| `tenant_id` | uuid NOT NULL → `tenant(id)` | PK part |
| `facility_id` | uuid NOT NULL → `facility(id)` | PK part |
| `series` | text NOT NULL | PK part; check `^[a-z][a-z-]{0,23}(:[A-Z0-9]{1,2})?$` |
| `prefix` | text NOT NULL | check `^[A-Z0-9]{1,4}$`; unique per branch `(tenant_id, facility_id, prefix)` |
| `created_at` | timestamptz NOT NULL | |

`number_series` (last number used; one row per branch, series and financial year, created on first use)

| Column | Type | Notes |
|---|---|---|
| `tenant_id`, `facility_id`, `series` | | → `number_series_config`; PK with `financial_year` |
| `financial_year` | text NOT NULL | `2026-27`; check `^[0-9]{4}-[0-9]{2}$` |
| `last_value` | bigint NOT NULL | check 1 to 999999 |
| `updated_at` | timestamptz NOT NULL | |

How a number is taken (gap-free): `INSERT ... VALUES (..., 1) ON CONFLICT (tenant_id, facility_id, series, financial_year) DO UPDATE SET last_value = number_series.last_value + 1 RETURNING last_value`, inside the transaction that saves the document. The row lock makes parallel requests wait their turn; a rolled-back transaction gives its number back.

### 7.5 Audit partitions and append-only rule

- Partitions are named `audit_event_YYYY_MM` and `access_log_YYYY_MM`. Month boundaries are midnight IST.
- `ensure_audit_partitions(first_month date, months int)` creates any that are missing (safe to repeat). V2 creates the current month and the next two. **A monthly job must call it** (not built yet; until then rows after the third month go to the default partition, which still works).
- `audit_event_default` and `access_log_default` catch rows outside every monthly partition, so an audit write never fails a user's action.
- Triggers `*_append_only` (row-level, `BEFORE UPDATE OR DELETE`) and `*_no_truncate` (statement-level) call `refuse_audit_change()`. That raises `insufficient_privilege` **for every role, including the owner**.
- Retention: old months are removed only by `DROP TABLE` of a whole partition, as the owner, after the legal retention period.
- The app reaches the logs only through the parent tables. It has no rights on the partitions themselves.

---

## 8. Login, roles and permissions

### 8.1 Keycloak realm (`infra/keycloak/amracare-realm.json`)

Loaded when Keycloak starts (`--import-realm`, mounted at `/opt/keycloak/data/import`).

| Setting | Value |
|---|---|
| Realm | `amracare`, display name "AmraCare" |
| Languages | en, mr, hi (default en) |
| Access token lifetime | 900 s (15 minutes) |
| Session idle and maximum | 43,200 s (12 hours: one shift) |
| Brute-force protection | On; lock after 5 failures, temporary |
| Password policy | at least 10 characters, not the username, not one of the last 3 |
| SSL required | external requests |
| Realm roles | `reception, doctor, nurse, pharmacist, billing, admin, owner` |
| Client | `amracare-web`: public client, authorisation code flow with PKCE S256, no password grant, no implicit flow. Redirect `http://localhost:5173/*` (add production URLs per environment). |
| Protocol mappers on `amracare-web` | `tenant_id` (single) and `facility_ids` (multivalued), user attribute → access-token claim |
| User profile | Declarative. Admin-only attributes `tenant_id`, `facility_ids` (multivalued); `phone_number` (admin edits, user views). Unmanaged attributes: admin edit. |
| Demo user (local only) | `demo.doctor`, role `doctor`, tenant `0193b7a0-0000-7000-8000-00000000000a`, facility `0193b7a0-0000-7000-8000-0000000000f1`, temporary password `change-me-local-only`. Remove from any realm file used outside a laptop. |

Not built yet: login by mobile number with an SMS code (needs DEV-011), and the realm has not yet been loaded in a running Keycloak. Check it the first time the local services start.

### 8.2 Token contract

The backend accepts an access token only if it carries:

```json
{
  "sub": "<keycloak user id>",
  "iss": "<issuer-uri from the active profile>",
  "tenant_id": "<uuid>",
  "facility_ids": ["<uuid>", "..."],
  "realm_access": { "roles": ["doctor", "..."] }
}
```

Anything missing or malformed is refused (`TokenClaims.InvalidToken`). See 5.4.

### 8.3 Role and permission matrix

From `Role.java`. A person may hold several roles; permissions add up. Permissions apply only at facilities listed in the person's `facility_ids`.

| Permission | Reception | Doctor | Nurse | Pharmacist | Billing | Admin | Owner |
|---|---|---|---|---|---|---|---|
| `PATIENT_REGISTER` | ✓ |  |  |  |  |  |  |
| `PATIENT_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |
| `PATIENT_READ_CLINICAL` |  | ✓ | ✓ |  |  |  |  |
| `QUEUE_MANAGE` | ✓ | ✓ |  |  |  |  |  |
| `CONSULT_WRITE` |  | ✓ |  |  |  |  |  |
| `PRESCRIPTION_WRITE` |  | ✓ |  |  |  |  |  |
| `VITALS_WRITE` |  |  | ✓ |  |  |  |  |
| `BED_MANAGE` |  |  | ✓ |  |  | ✓ |  |
| `DISCHARGE_SIGN` |  | ✓ |  |  |  |  |  |
| `STOCK_READ` |  | ✓ | ✓ | ✓ |  | ✓ | ✓ |
| `STOCK_ADJUST` |  |  |  | ✓ |  |  |  |
| `DISPENSE` |  |  |  | ✓ |  |  |  |
| `BILL_CREATE` | ✓ |  |  | ✓ | ✓ |  |  |
| `PAYMENT_COLLECT` | ✓ |  |  | ✓ | ✓ |  |  |
| `BILL_DISCOUNT` |  |  |  |  | ✓ |  | ✓ |
| `BILL_CANCEL` |  |  |  |  |  | ✓ | ✓ |
| `CLAIM_MANAGE` |  |  |  |  | ✓ | ✓ | ✓ |
| `PAYROLL_VIEW` |  |  |  |  |  | ✓ | ✓ |
| `PAYROLL_APPROVE` |  |  |  |  |  |  | ✓ |
| `REPORTS_VIEW` |  |  |  |  |  | ✓ | ✓ |
| `AUDIT_VIEW` |  |  |  |  |  | ✓ | ✓ |
| `STAFF_MANAGE` |  |  |  |  |  | ✓ | ✓ |

Deliberate limits, each covered by `AccessTest`: billing, admin and owner cannot read clinical notes; doctors cannot cancel bills or adjust stock; nurses cannot prescribe; only the owner approves payroll; no role has every permission.

---

## 9. Audit trail

| Situation | Use |
|---|---|
| A user changes data (register, edit, cancel, approve, ...) | `auditLog.record("bill.cancelled", "bill", billId, facilityId, Map.of("reason", reason))` inside the same `@Transactional` method as the change |
| A job or message consumer changes data | `auditLog.recordSystem(tenantId, "stock-expiry", "batch.expired", "stock_batch", batchId, Map.of())` |
| A method returns clinical data | Annotate it: `@ClinicalRead(resource = "consultation") Consultation open(@ClinicalRead.PatientId UUID patient, @ClinicalRead.FacilityId UUID facility, ...)` |

Rules:
- Action names: `entity.verb` in past tense, lower case, for example `patient.registered`, `prescription.signed`, `claim.submitted`.
- `details` holds what changed (old and new values of the changed fields, a reason). Never whole clinical notes, never passwords or OTPs.
- An `AuditLog.record` call outside a transaction fails on purpose (`MANDATORY`).
- `@ClinicalRead` must be on a Spring bean method called from another bean (Spring AOP proxies do not see calls within the same class).

---

## 10. Staff web app

`web/`, React 19 + TypeScript, built with Vite, installable as a PWA (`public/manifest.webmanifest`, theme `#1f2b4d`).

| File | Purpose |
|---|---|
| `src/main.tsx` | Mounts `<App/>` |
| `src/App.tsx` | Shell: top bar, English / मराठी switch (saved in `localStorage` key `lang`, sets `<html lang>`), sign-in stand-in with a role picker, placeholder screen per role. Real Keycloak login (PKCE) replaces the stand-in. |
| `src/i18n.ts` | All staff-facing words. `t(key, lang)`; `Lang = 'en' | 'mr'`. Add every new word here in both languages. Hindi comes next. |
| `src/i18n.test.ts` | Every key has a Marathi word, and Marathi words (except the brand) are in Devanagari. |
| `src/styles.css` | Brand colours: navy `#1f2b4d`, orange `#f7941d`. Touch targets at least 44 px. |
| `vite.config.ts` | Dev server proxies `/api` to `http://localhost:8080` |

Commands: `pnpm install`, `pnpm dev`, `pnpm test`, `pnpm build` (runs `tsc -b` first).

---

## 11. Local services

`docker compose -f infra/compose.yaml up -d` starts PostgreSQL 18 (runs `db-init.sql` on first start), Keycloak 26.4 (imports the realm), RabbitMQ 4, Valkey 8, SeaweedFS, Gotenberg 8 and WireMock 3.13. Only PostgreSQL and Keycloak are used by the code today.

Then: `cd backend && ./gradlew bootRun` (profile `local`, migrations run automatically), and `cd web && pnpm dev`.

`GET http://localhost:8080/actuator/health` returns `{"status":"UP"}` without a token; every other path returns 401 without one.

---

## 12. Testing

### 12.1 Java tests (`./gradlew build` runs them all)

| Test | Covers |
|---|---|
| `ModuleStructureTest` | Module boundaries and no cycles (DEV-004) |
| `shared.MoneyTest` | GST half-up rounding, exact split, 3-decimal refusal, Indian grouping, overflow |
| `shared.IdsAndClockTest` | UUIDv7 version, variant, time and ordering; IST date and financial year at the 31 March boundary |
| `identity.AccessTest` | 23-row role matrix (allowed and denied), branch the user is not in, roles adding up, no role has everything |
| `identity.TokenClaimsTest` | Valid token; missing or bad tenant; no facility; no or unknown role |
| `audit.ClinicalReadAspectTest` | Opening a chart writes exactly one access row with the right fields; failed read not logged; no user refused; method without `@PatientId` refused |
| `audit.AuditLogTest` | Actor and sorted roles recorded; refused without user; `recordSystem` actor name |
| `api.ProblemHandlerTest` | 403 / 401 / 422 / 400 / 404 / 500 bodies, codes, `permission` and `fields`; 500 hides internals; request id kept when safe, replaced when not, echoed in the body |
| `numbering.DocumentNumberTest` | Format, financial-year boundary, the longest number is a valid 16-character GST number, bad parts refused |
| `numbering.NumberSeriesIT` | **Needs Docker.** 100 parallel bills get exactly 1 to 100; a rolled-back bill gives its number back; new financial year restarts at 1; offline counter series; every `UserError` rule; another hospital can't use this hospital's series |
| `AppStartupIT` | Starts the whole app on PostgreSQL 18 (Testcontainers) and checks migrations and grants. **Needs Docker**: runs in CI, skipped where Docker is missing |

Total today: 53 tests that run anywhere, plus 7 database tests (`AppStartupIT`, `NumberSeriesIT`) that need Docker and run in CI.

### 12.2 Database checks (`backend/src/test/sql/run_rls_check.sh`)

Runs against a real PostgreSQL with a superuser in `PGUSER` (and `PGHOST`, `PGPORT`, `PGPASSWORD`). It creates the roles, applies every migration in version order, seeds two hospitals (`rls_seed.sql`) and checks:
- each hospital sees only its own patients; no tenant set sees nothing; a cross-tenant insert is refused; the app cannot delete patients (`rls_check.sql`);
- audit rows land in a monthly partition; at least 4 partitions exist; `UPDATE`, `DELETE` and `TRUNCATE` on the audit tables are refused for the app **and** the owner; the app cannot read a partition directly; nothing is visible without a tenant (`audit_check.sql`).

Prints `ok  ...` per group; exits non-zero with `FAIL: ...` on the first problem.

Without Docker, run it on a throwaway local PostgreSQL (16 works):
```bash
initdb -D /tmp/pg -A trust && pg_ctl -D /tmp/pg -o "-p 5499 -k /tmp" start
PGHOST=/tmp PGPORT=5499 PGUSER=postgres backend/src/test/sql/run_rls_check.sh
```

### 12.3 Web tests

`pnpm test` (Vitest).

---

## 13. CI pipeline

`.github/workflows/ci.yml`, on every push to `main` and every pull request. `main` should be protected so these must pass before merging.

| Job | Runs | Fails when |
|---|---|---|
| `backend` | Java 25 (Temurin), `./gradlew build` (all Java tests including `AppStartupIT`) | Compile error, test failure, module boundary broken, app does not start |
| `web` | Node 22, pnpm 10: install (frozen lockfile), `pnpm test`, `pnpm build`, `pnpm audit --audit-level=critical` | Test or type error, or a critical vulnerability in a library |
| `database` | PostgreSQL 18 service, `run_rls_check.sh` | Any tenant isolation or audit check fails |
| `dependencies` | Pull requests only: `dependency-review-action`, `fail-on-severity: critical` | A new dependency with a critical vulnerability |

Test reports are uploaded as an artifact when the backend job fails.

---

## 14. Coding rules

1. **Tenant first.** Every tenant table has `tenant_id`, `FORCE ROW LEVEL SECURITY` and the `tenant_isolation` policy. The tenant comes from the token, never from a request body or URL.
2. **Permissions in one place.** `Access.require(user, Permission.X, facilityId)` at the start of every service method that acts for a user. No `if (role == ...)` elsewhere.
3. **Never delete records.** Retire, cancel or reverse them, with an audit entry. The app role has no `DELETE`.
4. **Audit every change** with `AuditLog.record` in the same transaction; annotate every clinical read with `@ClinicalRead`.
5. **Money** is `Money` (paise in a `long`); in SQL `bigint` columns named `*_paise`. Never `double`, `float` or `numeric` for money.
6. **Ids** are UUIDv7 from `Ids.newId()`.
7. **Time**: store `timestamptz`; compute business dates (today, financial year, month boundaries) with `IstClock`.
8. **Errors**: throw `UserError(code, message)` for anything the user can fix; `ProblemHandler` turns every exception into RFC 9457 JSON. Messages are plain words staff can act on; never put SQL or stack traces in them.
9. **Module boundaries**: other modules use only root-package public types and events. Keep implementation classes package-private.
10. **Migrations**: never edit a merged one; add `V<next>__<name>.sql`. Each new tenant table gets RLS, grants and a line in `run_rls_check.sh`.
11. **Languages**: every staff-facing word goes into `web/src/i18n.ts` in English and Marathi (Hindi when added); notification templates in all three.
12. **Secrets** never in the repository. Local passwords are only for local containers.
13. **Commits**: one task per commit where possible, message starts with the task id (`DEV-009: ...`). Update `README.md` status and this handbook in the same commit.

---

## 15. Recipes: how to add things

### 15.1 A new tenant table

1. New migration `V<n>__<name>.sql`: table with `id uuid PRIMARY KEY`, `tenant_id uuid NOT NULL REFERENCES tenant(id)`, `created_at timestamptz NOT NULL DEFAULT now()`; indexes starting with `tenant_id`.
2. In the same file: `ENABLE` and `FORCE ROW LEVEL SECURITY`, the `tenant_isolation` policy (copy the `DO $$` block from V1), and `GRANT SELECT, INSERT, UPDATE ... TO amracare_app` (no `DELETE`).
3. Add a seed row and a cross-tenant check to `backend/src/test/sql/`.
4. Update section 7 here (table, grants) and the migrations table.

### 15.2 A new service method that acts for a user

```java
@Service
public class PatientRegistry {                      // root package of in.amracare.patient
    private final JdbcClient jdbc;
    private final CurrentUserProvider users;
    private final AuditLog audit;

    @Transactional
    public UUID register(UUID facilityId, NewPatient p) {
        CurrentUser u = users.current().orElseThrow();
        Access.require(u, Permission.PATIENT_REGISTER, facilityId);
        TenantScope.apply(jdbc, u.tenantId());
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO patient (id, tenant_id, mrn, full_name, phone) VALUES (?, ?, ?, ?, ?)")
            .params(id, u.tenantId(), p.mrn(), p.fullName(), p.phone()).update();
        audit.record("patient.registered", "patient", id, facilityId, Map.of("mrn", p.mrn()));
        return id;
    }
}
```

### 15.3 A new permission or role

1. Add it to `Permission` / `Role` and give it to the right roles.
2. Add allowed **and** denied rows to `AccessTest`.
3. For a new role: add it to `realm.roles` in `amracare-realm.json`.
4. Update the matrix in 8.3 (it is generated from `Role.java`; regenerate rather than hand-edit).

### 15.4 A new setting or environment variable

Add it to `application.yaml` (shared) or the profile file; for `prod`, read it from `${AMRACARE_...}` with no default and add it to table 6.2.

### 15.5 A new module

Create `in/amracare/<name>/package-info.java` with `@org.springframework.modulith.ApplicationModule`, add it to table 4.2, and keep `ModuleStructureTest` green.

---

## 16. Task status and known gaps

### 16.1 Done

| Task | What exists |
|---|---|
| DEV-001 | Repository, Gradle 9.9.3 wrapper, pnpm web app |
| DEV-002 | CI pipeline (section 13) |
| DEV-003 | `infra/compose.yaml` |
| DEV-004 | Modules + boundary test |
| DEV-005 | Shared kernel (except the idempotency-key filter) |
| DEV-006 | Tenancy tables, row-level security, `TenantScope` |
| DEV-007 | Roles, permissions, token reading, security config, Keycloak realm file |
| DEV-008 | Audit tables, partitions, append-only triggers, `AuditLog`, `@ClinicalRead` |
| DEV-009 | Number series (`numbering` module, V3) |
| (extra) | `api` module: request ids and RFC 9457 errors |

### 16.2 Next, in order

DEV-010 outbox and RabbitMQ → DEV-011 notifications (WhatsApp / SMS; also unblocks OTP login) → DEV-012 PDFs with Devanagari → DEV-013 OpenAPI and TypeScript client → DEV-014 staff web shell with real login → DEV-015 mobile shell → DEV-016 server setup scripts → DEV-017 test environment and seed data. Then the OPD, pharmacy and billing features.

### 16.3 Known gaps (each needs a task)

| Gap | Effect today | Planned fix |
|---|---|---|
| No idempotency-key filter (part of DEV-005) | A repeated POST (double tap, retry on bad network) could create a bill twice | Before the first billing endpoint |
| No admin endpoint for `NumberSeries.configure` | Series are set up from code or SQL | With the admin screens |
| No monthly partition job | After 3 months audit rows go to the default partition (still safe) | Scheduled job calling `ensure_audit_partitions` as owner |
| Keycloak realm not yet loaded in a running Keycloak | Realm file unverified | First local-services run; add a CI check |
| OTP (mobile number) login | Only password login in the realm | After DEV-011 |
| Hindi | Web words in en / mr only | Add `hi` to `i18n.ts` |
| Tenant onboarding | New hospitals need a manual owner-role insert | Tenant admin module |
| Java 25 locally | This build machine has JDK 21; CI uses 25 | Install JDK 25 where possible |

---

## 17. Glossary

| Term | Meaning |
|---|---|
| Tenant | One hospital or clinic business; all its data is isolated |
| Facility | One branch of a tenant |
| OPD / IPD | Outpatient department (visits) / inpatient department (admitted patients) |
| MRN | Medical record number, the hospital's own patient number |
| Token | OPD queue number given to a patient (not to be confused with an access token) |
| MJPJAY / PM-JAY | Maharashtra and national government health insurance schemes |
| TPA | Third-party administrator handling private insurance claims |
| ABHA / ABDM | Ayushman Bharat Health Account / Digital Mission, national health ids and record exchange (Phase 3) |
| AmraCare Health Card | AmraCare's own patient id and consent-based record sharing until ABDM |
| DPDP | Digital Personal Data Protection Act 2023 and Rules 2025 |
| GSTIN | GST registration number printed on invoices |
| RLS | PostgreSQL row-level security |
| Outbox | Pattern where events are saved in the same transaction as data, then sent to RabbitMQ |
