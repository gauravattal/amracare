# AmraCare developer handbook

The single reference for anyone, person or AI agent, who builds or tests AmraCare. It describes the code **as it is in this repository**, not as planned. Where something is planned but not built, it says so.

- **Plan and reasoning** live in the architecture document "AmraCare: system architecture and delivery plan" (task ids `DEV-nnn`, `QA-nnn` and edge cases `EC-nn` come from there).
- **This handbook** says what exists, where it is, how it works and the rules for changing it.
- **Keep it true.** Any change that adds or alters a class, table, setting, role, permission, profile, environment variable or CI job updates this file in the same commit. Section 15 lists what to update for each kind of change.

Last updated: 16 December 2026, after DEV-017 (CI test environment from the production images, synthetic demo hospital, end-to-end tests that gate publishing).

---

## Contents

1. [What AmraCare is](#1-what-amracare-is)
2. [Repository layout](#2-repository-layout)
3. [Technology and versions](#3-technology-and-versions)
4. [Architecture](#4-architecture)
5. [Backend class reference](#5-backend-class-reference)
6. [Configuration and profiles](#6-configuration-and-profiles)
7. [Database](#7-database)
8. [Login, roles and permissions](#8-login-roles-and-permissions) (8.4: mobile OTP login)
9. [Audit trail](#9-audit-trail)
9a. [Events between modules (outbox and RabbitMQ)](#9a-events-between-modules-outbox-and-rabbitmq)
9b. [Stopping duplicate saves (idempotency keys)](#9b-stopping-duplicate-saves-idempotency-keys)
9c. [Messages to patients: app first, then WhatsApp and SMS](#9c-messages-to-patients-app-first-then-whatsapp-and-sms)
9d. [PDF documents](#9d-pdf-documents)
9e. [The API contract (OpenAPI, TypeScript client, breaking changes)](#9e-the-api-contract-openapi-typescript-client-breaking-changes)
9f. [Patients: registration, duplicates, search and merging](#9f-patients-registration-duplicates-search-and-merging)
9g. [Guardians, family links and patient-app access](#9g-guardians-family-links-and-patient-app-access)
9h. [Doctor schedules: timetable, leave, sessions and slots](#9h-doctor-schedules-timetable-leave-sessions-and-slots)
9i. [Appointments and the waitlist](#9i-appointments-and-the-waitlist)
9j. [The OPD token queue](#9j-the-opd-token-queue)
9k. [Waiting-room displays](#9k-waiting-room-displays)
9l. [Triage vitals](#9l-triage-vitals)
9m. [Visits and clinical notes](#9m-visits-and-clinical-notes)
9n. [Medicine list and prescriptions](#9n-medicine-list-and-prescriptions)
9o. [Prescription PDF and links to the patient](#9o-prescription-pdf-and-links-to-the-patient)
9p. [Lab tests and investigations](#9p-lab-tests-and-investigations)
9q. [Pharmacy item master: packs, batches, locations](#9q-pharmacy-item-master-packs-batches-locations)
9r. [Stock ledger and balances](#9r-stock-ledger-and-balances)
9s. [Purchases and goods receipt](#9s-purchases-and-goods-receipt)
9t. [Dispensing, recalls, quarantine and write-offs](#9t-dispensing-recalls-quarantine-and-write-offs)
9u. [Returns and stock counts](#9u-returns-and-stock-counts)
9v. [Reorder list and stock alerts](#9v-reorder-list-and-stock-alerts)
9w. [Charge master and OPD bills](#9w-charge-master-and-opd-bills)
9x. [Payments, receipts and refunds](#9x-payments-receipts-and-refunds)
9y. [Advances, allocations, credit notes on bills and refund approvals](#9y-advances-allocations-credit-notes-on-bills-and-refund-approvals)
9z. [Devices: registration, revocation and remote wipe](#9z-devices-registration-revocation-and-remote-wipe)
9aa. [Offline counters and sync](#9aa-offline-counters-and-sync)
9ab. [Owner dashboard](#9ab-owner-dashboard)
9ac. [Privacy: DPDP notice, consent and data-rights requests](#9ac-privacy-dpdp-notice-consent-and-data-rights-requests)
9ad. [Patient web pages: live token status and booking link](#9ad-patient-web-pages-live-token-status-and-booking-link)
9ae. [AmraCare support access](#9ae-amracare-support-access)
9af. [Bulk export of patient data](#9af-bulk-export-of-patient-data)
9ag. [Signup and hospital setup](#9ag-signup-and-hospital-setup)
9ah. [Staff management](#9ah-staff-management)
9ai. [ABHA-ready records and QR self-registration](#9ai-abha-ready-records-and-qr-self-registration)
9aj. [Wards, beds and the bed board](#9aj-wards-beds-and-the-bed-board)
9ak. [Admissions, bed assignments and transfers](#9ak-admissions-bed-assignments-and-transfers)
9al. [Housekeeping on bed release](#9al-housekeeping-on-bed-release)
9am. [Ward medicines and the wristband](#9am-ward-medicines-and-the-wristband)
9an. [Consumables at the bedside](#9an-consumables-at-the-bedside)
9ao. [Ward store par levels and indents](#9ao-ward-store-par-levels-and-indents)
9ap. [Bed days and the bed charge job](#9ap-bed-days-and-the-bed-charge-job)
9aq. [The in-patient running bill, deposits and the family's page](#9aq-the-in-patient-running-bill-deposits-and-the-familys-page)
9ar. [In-patient packages and overruns](#9ar-in-patient-packages-and-overruns)
9as. [Discharge: the summary and the four ways a patient leaves](#9as-discharge-the-summary-and-the-four-ways-a-patient-leaves)
9at. [The final bill: the payer's share and the patient's](#9at-the-final-bill-the-payers-share-and-the-patients)
9au. [Reports on the replica](#9au-reports-on-the-replica)
9av. [Payers' plans and patients' coverage](#9av-payers-plans-and-patients-coverage)
9aw. [The pre-authorisation workflow and its papers](#9aw-the-pre-authorisation-workflow-and-its-papers)
9ax. [The claim tracker](#9ax-the-claim-tracker)
9ay. [Claim receivables by payer and age](#9ay-claim-receivables-by-payer-and-age)
9az. [Doctors' payout rules and payout lines](#9az-doctors-payout-rules-and-payout-lines)
9ba. [Monthly payout statements with TDS](#9ba-monthly-payout-statements-with-tds)
9bb. [Duty roster and shift swaps](#9bb-duty-roster-and-shift-swaps)
9bc. [Attendance from the phone](#9bc-attendance-from-the-phone)
9bd. [Payroll](#9bd-payroll)
9be. [Staff licences](#9be-staff-licences)
9bf. [Tally export](#9bf-tally-export)
9bg. [Patient app records, bills and payment](#9bg-patient-app-records-bills-and-payment)
9bh. [Refills](#9bh-refills)
9bi. [Home BP and sugar](#9bi-home-bp-and-sugar)
9bj. [Who opened my record](#9bj-who-opened-my-record)
9bk. [Teleconsultation](#9bk-teleconsultation)
9bl. [Lab analysers](#9bl-lab-analysers)
10. [Staff web app](#10-staff-web-app)
10a. [Patient mobile app](#10a-patient-mobile-app)
11. [Local services](#11-local-services)
11a. [Production servers](#11a-production-servers)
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
├── api/openapi.json               The staff API description (written by OpenApiSpecIT; section 9e)
├── api/openapi-patient.json       The patient API description, for the mobile app (same test)
├── scripts/api-breaking-check.sh  Breaking-change check with oasdiff (section 9e)
├── docs/DEVELOPMENT.md            This handbook
├── docs/RUNBOOK-servers.md        Servers step by step for the founder: buy, set up, run, back up, recover (11a)
├── scripts/infra/                 new-secrets.sh, check-vault.sh, check-secret-list.sh (11a.3)
├── .github/workflows/ci.yml       CI pipeline (section 13)
├── .github/workflows/mobile-native.yml   Android and iOS builds of the patient app (section 13)
├── backend/                       Java / Spring Boot API (Gradle)
│   ├── build.gradle.kts           Dependencies and Java toolchain
│   ├── settings.gradle.kts        Includes the keycloak-otp project
│   ├── keycloak-otp/              Keycloak extension: login by mobile OTP (section 8.4); jar goes into Keycloak
│   ├── gradlew, gradle/wrapper/   Gradle 9.9.3 wrapper; always use ./gradlew
│   └── src/
│       ├── main/java/in/amracare/
│       │   ├── AmraCareApplication.java
│       │   ├── shared/            Shared kernel: Money, Ids, IstClock, UserError, RequestContext
│       │   ├── api/               Web layer: request ids, RFC 9457 errors, idempotency keys
│       │   ├── messaging/         RabbitMQ queues, inbox, outbox retry, dead-letter replay
│       │   ├── numbering/         Gap-free document numbers (bills, receipts, ...)
│       │   ├── tenancy/           TenantScope (hospital per DB transaction)
│       │   ├── identity/          Roles, permissions, token reading, security config
│       │   ├── audit/             AuditLog, @ClinicalRead, audit tables writer
│       │   ├── notification/      WhatsApp and SMS in en / mr / hi (DEV-011)
│       │   ├── documents/         Printable PDFs through Gotenberg (DEV-012)
│       │   ├── patient/ opd/ clinical/ formulary/ pharmacy/ billing/   Built modules (sections 5.x)
│       │   └── ipd/ claims/ payout/ payroll/
│       │                          Empty modules (package-info.java only) for later tasks
│       ├── main/resources/
│       │   ├── application.yaml, application-local.yaml, application-prod.yaml
│       │   ├── notifications/templates.json   Message templates in en / mr / hi
│       │   ├── documents/         PDF templates (templates/<name>/v<n>.html), labels, Noto fonts (OFL)
│       │   └── db/migration/V1__tenancy.sql … V6__notifications.sql
│       └── test/
│           ├── java/in/amracare/  JUnit tests (section 12); support/ has the database and RabbitMQ test bases
│           ├── resources/application.properties   Test defaults (RabbitMQ off)
│           ├── resources/documents/approved/       Approved page images that PDFs must match
│           └── sql/               Database safety checks run against real PostgreSQL
├── web/                           Staff web app: React + TypeScript + Vite (pnpm); section 10
│   ├── src/                       App code; src/api/generated is made by Orval
│   ├── e2e/                       Browser tests (Playwright + axe) with a pretend Keycloak
│   ├── public/                    Icons and favicon (the manifest is generated by vite-plugin-pwa)
│   ├── .env.development, .env.e2e, .env.production   Login server address per build (no secrets)
│   └── playwright.config.ts, lighthouserc.cjs
├── mobile/                        Patient app: React Native with Expo (pnpm); section 10a
│   ├── app/                       Expo Router routes (_layout, index, callback)
│   ├── src/                       Login, session, screens, languages, storage; src/api/generated made by Orval
│   └── app.json                   App name, ids (in.amracare.patient), scheme, icons, plugins
└── infra/
    ├── ansible/                   Server setup (11a): bootstrap.yml, site.yml, render-check.yml, roles/, inventories/
    ├── images/                    Dockerfiles: keycloak (with the OTP extension), postgres (+ pgBackRest)
    ├── scripts/                   build-images.sh, smoke-test.sh
    ├── test/                      Fresh-server test: vps/Dockerfile, fresh-servers.sh, run.sh
    ├── compose.yaml               Local services (PostgreSQL, Keycloak, RabbitMQ, ...)
    ├── db-init.sql                Creates the database and its two roles
    └── keycloak/                  amracare-realm.json (login server setup), make-realm.py (server version, 11a.4)
```

---

## 3. Technology and versions

Versions are what the build actually resolves today. Change them only on purpose and record the change here.

| Area | Technology | Version | Where set |
|---|---|---|---|
| Language | Java | 25 (LTS) in CI and production. `-PjavaVersion=21` builds on a machine with only JDK 21 | `build.gradle.kts` toolchain |
| Build | Gradle (wrapper) | 9.9.3 (Gradle 8 cannot run on Java 25) | `gradle/wrapper/gradle-wrapper.properties` |
| Framework | Spring Boot | 4.2.0 (Spring Framework 7.1, Spring Security 7) | `build.gradle.kts` plugins |
| Modules and outbox | Spring Modulith | 2.2.0 (2.2 pairs with Boot 4.2; 2.0 fails with RabbitMQ) | `springModulithVersion` |
| JSON | Jackson | 3.x, package `tools.jackson` (not `com.fasterxml`) | via Boot |
| DB access | Spring `JdbcClient` (+ Spring Data JDBC available) | via Boot | |
| Migrations | Flyway via `spring-boot-starter-flyway` | via Boot | Boot 4 needs the starter; `flyway-core` alone does nothing |
| Database | PostgreSQL | 18 (CI and production). Checks also pass on 16 | `infra/compose.yaml`, CI |
| Login server | Keycloak | 26.4.7 (pinned: the OTP extension is built against it) | `infra/compose.yaml`, `keycloak-otp/build.gradle.kts` (`keycloakVersion`) |
| AOP | `spring-boot-starter-aspectj` | via Boot | for `@ClinicalRead` |
| HTTP clients | `spring-boot-starter-restclient` | via Boot | Boot 4: without it there is no `RestClient.Builder` bean |
| Documents | Thymeleaf (standalone, OGNL) for HTML; Gotenberg 8 (Chromium) for PDF; Noto Sans + Noto Sans Devanagari woff2 (Fontsource 5.3, OFL 1.1) | Thymeleaf via Boot; Gotenberg image `gotenberg/gotenberg:8` | |
| Messaging | RabbitMQ 4 via `spring-boot-starter-rabbitmq` (Spring AMQP 4.2) + `spring-modulith-events-amqp` | via Boot / BOM | Boot 4: `spring-boot-starter-amqp` is the AMQP 1.0 client, not classic RabbitMQ |
| Tests | JUnit 5, AssertJ, Awaitility, Spring Modulith test, Testcontainers 2.x (PostgreSQL, RabbitMQ, Gotenberg), PDFBox 3.0.8 | via Boot / BOM | |
| Web | React 19, TypeScript 5.9, Vite 7, Vitest 5 (jsdom), pnpm 10, Node 22 | | `web/package.json` |
| Web login | oidc-client-ts 3.5.0 (OpenID Connect, code flow + PKCE, refresh in the background) | | `web/package.json` |
| Installable app | vite-plugin-pwa 2.0.0 (Workbox 7.4, `generateSW`), workbox-window 7.4.1 | | `web/vite.config.ts` |
| Browser tests | Playwright 1.63.0 (Chromium), @axe-core/playwright 4.14.1, @lhci/cli 0.17.0 (Lighthouse 13.8) | | `web/package.json`, `web/playwright.config.ts`, `web/lighthouserc.cjs` |
| API contract | springdoc-openapi 3.3.0 (OpenAPI 3.1 from the code); Orval 8.53.0 (TypeScript fetch client); oasdiff 1.45.0 (breaking changes, installed with `go install` in CI) | | `backend/build.gradle.kts`, `web/package.json`, `.github/workflows/ci.yml` |
| Mobile | Expo SDK 58.1.3 (React Native 0.88.2, React 19.3, Hermes), Expo Router 58.1, expo-auth-session 58.0, expo-secure-store 58.0, expo-localization 58.0, TypeScript 6.0 (what Expo 58 expects); tests: jest-expo 58, Jest 30, @testing-library/react-native 14.1.1 | Versions picked by `expo install` (`pnpm exec expo install --check` in CI) | `mobile/package.json` |
| Native builds | Android: JDK 17, Gradle from the generated project; iOS: Xcode 26 on `macos-26`, CocoaPods | | `.github/workflows/mobile-native.yml` |
| Servers | Ubuntu 24.04 LTS; Ansible 15.1.0 (ansible-core 2.22), ansible-lint 26.11.1; Docker Engine from Docker's apt repository | | `infra/ansible/requirements.txt` |
| Server images | eclipse-temurin 25.0.5.1_2-jre-noble (backend), Keycloak 26.4.7, postgres 18.7-trixie + pgBackRest 2.60, nginx-unprivileged 1.31.7-alpine (web), node 22 (web build) | | `backend/Dockerfile`, `infra/images/*/Dockerfile`, `web/Dockerfile` |
| Server stack | Traefik v3.8.2, docker-socket-proxy 3.4, RabbitMQ 4.4.2, Gotenberg 8.40.0, Prometheus v3.17.0, Alertmanager v0.35.1, Grafana 13.3.3, node-exporter v1.13.1, postgres-exporter v0.21.1, restic (Ubuntu package) | Pinned in the compose templates | `infra/ansible/roles/*/templates/compose.yaml.j2` |
| Planned, not added yet | Valkey, SeaweedFS, HAPI FHIR, Maestro (mobile end-to-end) | | |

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
| `shared` | Money, ids, IST time, Indian mobile numbers, languages, `UserError`, request-id names | Built | JDK only |
| `api` | Request ids, RFC 9457 errors, idempotency keys, OpenAPI description | Built | `identity`, `tenancy`, `shared` |
| `messaging` | RabbitMQ exchanges and queues, inbox, outbox retry job, dead-letter replay | Built (DEV-010) | `identity`, `audit`, `shared` |
| `numbering` | Gap-free document numbers per branch, series and financial year | Built (DEV-009) | `tenancy`, `shared` |
| `tenancy` | Hospitals and branches; sets the hospital per DB transaction; the platform tenant | `TenantScope`, `PlatformTenant` built; tables in V1, V7 | Spring JDBC |
| `identity` | Roles, permissions, reading the access token, HTTP security | Built (DEV-007) | Spring Security |
| `audit` | Change log and clinical access log | Built (DEV-008) | `identity`, `tenancy`, `shared` |
| `patient` | Patient register: registration (also unknown and newborn patients), duplicate check, search in English letters and Devanagari, reversible merge, the patient app's records per phone | Built (DEV-022); Health Card and ABHA fields come later | `identity`, `audit`, `numbering`, `tenancy`, `shared` |
| `opd` | Doctors and their schedules (sessions, slots), appointments and the waitlist; later tokens, consultations, prescriptions | Schedules (DEV-025) and appointments (DEV-026) built | `identity`, `audit`, `tenancy`, `shared`, `patient` (`PatientRegistry.contact`), `notification` |
| `clinical` | Triage vitals with out-of-range flags (DEV-029); OPD visits (encounters) and versioned, signed clinical notes (DEV-030); prescriptions with safety checks (DEV-031); the prescription PDF sent to the patient (DEV-032); lab tests and investigations: orders, uploaded results, review (DEV-033); later diagnoses coded | Vitals (DEV-029), notes (DEV-030), prescriptions (DEV-031), their PDF (DEV-032) and lab orders (DEV-033) built | `identity`, `audit`, `api`, `tenancy`, `shared`, `patient`, `opd`, `formulary` (DEV-031), `documents`, `notification` (DEV-032) |
| `formulary` | The hospital's medicine list (drug master): names, form, strength, ingredients, drug groups and dose limits for prescription checks | Built (DEV-031) | `identity`, `audit`, `tenancy`, `shared` |
| `pharmacy` | Item master (stock items, packs, batches, locations, strip and loose units); later stock, purchases and first-expiry-first-out dispensing | Item master built (DEV-034) | `identity`, `audit`, `tenancy`, `shared`, `formulary` |
| `billing` | Bills, GST invoices, payments, number series | Empty | |
| `ipd` | Wards, beds, admission, discharge | Empty | |
| `claims` | MJPJAY / PM-JAY / TPA claims | Payers and a stay's pre-authorisation (DEV-060, 5.18) | identity, audit, tenancy |
| `payout` | Doctors' payout rules and payout lines (DEV-075, 9az); monthly statements with TDS (DEV-076, 9ba) | Built (5.29) | `identity`, `audit`, `tenancy`, `shared`, `billing`, `claims` |
| `payroll` | Duty roster and shift swaps (DEV-077, 9bb), attendance from the phone (DEV-078, 9bc), payroll (DEV-079, 9bd) | Built (5.30) | `identity`, `audit`, `tenancy`, `shared`, `notification` |
| `documents` | Printable PDFs: versioned HTML templates, labels in en / mr / hi, Gotenberg | Built (DEV-012) | `shared` |
| `devdata` | Synthetic data for local and CI only: demo hospital, 5,000 made-up patients, demo logins (section 12.5) | Built (DEV-017); off unless `amracare.seed.enabled` | `tenancy`, `numbering`, `shared` |
| `notification` | Messages to patients in en / mr / hi: the patient app first (inbox and Expo push, DEV-026A), then the hospital's choice of WhatsApp and SMS; templates, SMS fallback, STOP, throttling, webhooks | Built (DEV-011, DEV-026A) | `tenancy`, `shared`, `identity`, `audit`, `api` |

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
  9. Events: ApplicationEventPublisher.publishEvent(...) in the same transaction → outbox row → after commit,
     in-process listeners run and @Externalized events go to RabbitMQ (section 9a)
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
| `Ids` | utility | `newId()` returns a UUIDv7 (RFC 9562): time-ordered, version 7, variant 2, using `SecureRandom`. Ids made in the same millisecond keep their order (a 12-bit counter, RFC 9562 method 1; DEV-041 fixed `ORDER BY at, id` giving two stock movements of one dispensing in random order when the clock did not move). `timestampOf(uuid)` returns its milliseconds and refuses non-v7 ids. Every primary key is created with `Ids.newId()` in Java, not by the database. |
| `IstClock` | class | Hospital time is always `Asia/Kolkata` (`IstClock.IST`). `new IstClock(Clock)` (inject a fixed `Clock` in tests), `IstClock.system()`, `today()`, `now()`. `financialYear(LocalDate)` returns `"2026-27"` for 1 April 2026 to 31 March 2027. Never use `LocalDate.now()` without a clock: the server runs in UTC, and 20:00 UTC on 31 March is already 1 April in India. |
| `Refused` | `class Refused extends RuntimeException` (DEV-046) | A request refused for who or where it comes from (a removed or unregistered device). `new Refused(code, message)`; becomes HTTP 403 with that code. |
| `UserError` | `class UserError extends RuntimeException` | A business rule the user can fix. `new UserError(code, message)`: `code` is 1-64 of `a-z 0-9 -` (checked), message is plain words for staff. Becomes HTTP 422 with that code and message. Throw this, not `IllegalArgumentException`, for anything a user caused. |
| `IndianMobile` | `record IndianMobile(String e164)` | `parse(typed)` accepts `98220 41112`, `098220-41112`, `+91 98220 41112`, `919822041112` and returns `+919822041112`, or empty for anything that is not 10 digits starting 6-9. `digits()` gives `919822041112` (for WhatsApp / SMS), `masked()` and `toString()` give `+91 98xxxxx112`: **never log a full number**. A landline typed with its STD code can look like a mobile, so numbers are confirmed by OTP before being trusted. |
| `Lang` | public enum | `EN, MR, HI`; `code()` gives `en` / `mr` / `hi` (ISO 639-1, also WhatsApp's template language codes); `of(code)`. Used by notifications and documents. |
| `RequestContext` | constants | `MDC_KEY = "requestId"`, `HEADER = "X-Request-Id"`. Used by `api`, `audit` and logging. |

### 5.3 `tenancy`

| Class | Kind | Details |
|---|---|---|
| `TenantScope` | public utility | `apply(JdbcClient, UUID tenantId)` runs `SELECT set_config('app.tenant_id', ?, true)`. The `true` makes it transaction-local (same as `SET LOCAL`), so a pooled connection never carries one hospital's id into another request. Throws `IllegalArgumentException` for a null tenant and `IllegalStateException` outside an active transaction (the setting would not stick). Call it first in every transaction that touches tenant tables. |
| `Facilities` | public `@Service` | `named(tenantId, ids)` → `List<Facility(id, name)>`: the given branches of one hospital, sorted by name, read under `TenantScope` (ids of another hospital are simply not found). Used by `/api/me` for the branch switch. |
| `PlatformTenant` | public constants | `ID = 00000000-0000-7000-8000-000000000001`: AmraCare's own tenant (V7), owner of things that belong to no hospital, such as patients' login codes. |

### 5.4 `identity` (DEV-007)

| Class | Kind | Details |
|---|---|---|
| `Permission` | public enum | 24 actions, listed in section 8.3. Checked on every API call; app menus follow the same list. |
| `Role` | public enum | `RECEPTION, DOCTOR, NURSE, PHARMACIST, BILLING, ADMIN, OWNER, PLATFORM_OPS`, each with an `EnumSet<Permission>` (`permissions()`). `claimName()` is the Keycloak / token name: lower case with `-` for `_` (`platform-ops`). `fromClaim(String)` matches that name exactly and returns empty for unknown names (unknown roles are ignored, never trusted). |
| `CurrentUser` | public record | `(String userId, UUID tenantId, Set<UUID> facilityIds, Set<Role> roles)`. Sets are copied and immutable. Always built from the token, never from request data. |
| `TokenClaims` | public utility | `toUser(Map<String,Object> claims)` turns access-token claims into a `CurrentUser`. Reads `sub`, `tenant_id`, `facility_ids` (list) and `realm_access.roles` (list). **Fails closed**: throws `TokenClaims.InvalidToken` when the subject is missing, the token comes from the patient app (`azp` = `amracare-patient`), `tenant_id` is missing or not a UUID, any facility id is not a UUID, there is no facility, or there is no known AmraCare role. Keycloak's own roles (`offline_access`, `default-roles-amracare`) are ignored. |
| `Access` | public utility | `can(user, permission, facilityId)` is true only if the user belongs to that facility **and** at least one of their roles has the permission (roles add up). `require(...)` throws `Access.Denied` (field `permission`). `requirePlatform(user, permission)` checks the permission without a branch; only for platform-wide actions such as `OPS_MANAGE`, never for hospital data. The single place for permission decisions: do not write role checks anywhere else. |
| `CurrentUserProvider` | public functional interface | `Optional<CurrentUser> current()`. Empty for scheduled jobs and unauthenticated calls. Tests pass a lambda. |
| `SecurityCurrentUserProvider` | package-private `@Component` | Production implementation: reads the `JwtAuthenticationToken` from Spring Security's context and calls `TokenClaims.toUser`. |
| `MeController` | package-private `@RestController` | `GET /api/me` (operationId `getMe`) → `MeResponse`. Any signed-in user. The web app builds its menu and branch switch from it. Reads branch names with `tenancy.Facilities`. |
| `MeResponse` | public record | `(userId, tenantId, facilityIds, roles, permissions, facilities)`, all required: facility ids sorted, roles as Keycloak names, permissions the distinct `Permission` names of all the user's roles, `facilities` = `Branch(id, name)` for each id in the token, sorted by name (added in DEV-014; an id with no row in `facility` is listed with the id as its name, never hidden). |
| `PatientUser` | public record | `(userId, phone, name)`: a patient signed in to the mobile app. No hospital: one patient can visit several AmraCare hospitals. `phone` is `+91…`; `name` may be null. |
| `PatientClaims` | public utility | `toPatient(claims)` → `PatientUser`. **Fails closed** (`TokenClaims.InvalidToken`, so 401 `sign-in-again`) unless `azp` = `amracare-patient` (constant `CLIENT`), `realm_access.roles` contains `patient` (`ROLE`) and `phone_number` parses as an Indian mobile (`shared.IndianMobile`). A staff token never passes; `TokenClaims` refuses patient tokens, so the two kinds never mix. |
| `WorkingBranch` | public `@Component` (DEV-022) | `current(CurrentUser)` → the branch a staff request is made at, from the `X-Facility-Id` header (`HEADER`). It must be one of the token's `facility_ids`, else `UserError("branch-not-allowed")` (422). With no header, a user with exactly one branch gets that branch; anyone else gets `UserError("branch-required")`. Every branch-level endpoint calls it and passes the result to `Access.require`. |
| `SecurityConfig` | package-private `@Configuration` | One `SecurityFilterChain`: `/actuator/health` and `/actuator/health/**` are open; GET `/api/display/*` (DEV-028: the secret link is the key), `/api/webhooks/**`, `/internal/**` and `/v3/api-docs/**` are open (their own checks apply); everything else needs a valid Bearer JWT (OAuth2 resource server, issuer from `spring.security.oauth2.resourceserver.jwt.issuer-uri`). Stateless, no sessions, CSRF off (token-only API). |

### 5.5 `audit` (DEV-008)

| Class | Kind | Details |
|---|---|---|
| `AuditLog` | public `@Service` | The module's API. `record(action, entityType, entityId, facilityId, details)` logs a change by the signed-in user and throws `IllegalStateException` if nobody is signed in. `recordSystem(tenantId, job, action, entityType, entityId, details)` logs a change by a job; actor becomes `system:<job>`. Roles are stored lower-case and sorted. `recordRefused(action, entityType, entityId, facilityId, details)` (DEV-053) logs a refused attempt in its own transaction (`AuditSink.writeKept`, REQUIRES_NEW), so the row stays when the refusal rolls the request back. |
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
| `IdempotencyFilter` | public `@Component`, `OncePerRequestFilter`, default order (after Spring Security) | Replays kept responses for repeated `Idempotency-Key`s (section 9b). Constant `HEADER = "Idempotency-Key"`. |
| `Idempotent` | public method annotation | Marks controller methods that must carry an `Idempotency-Key`. |
| `IdempotentCheck` | package-private `@Configuration`, `HandlerInterceptor` | Throws `IdempotencyKeyRequired` for an `@Idempotent` method called without the header. |
| `IdempotencyKeyRequired` | public exception | Becomes 400 `idempotency-key-required`. |
| `Problems` | package-private | Writes the same RFC 9457 JSON from filters, where `ProblemHandler` cannot reach. |
| `IndiaDateValidation` | package-private `@Configuration` (DEV-027) | `@Past`/`@PastOrPresent`/`@Future` on requests compare with India's date (the application `Clock` in IST), not the server's UTC date. Before, between midnight and 05:30 IST a baby born today could not be registered with today's date. |
| `OpenApiConfig` | package-private `@Configuration` | OpenAPI info ("AmraCare staff API", v1), server `/` (keeps the file stable), bearer-JWT security scheme `keycloak`; group `staff` = `/api/**` minus `/api/webhooks/**`, `/api/ops/**`, `/api/test/**`, `/api/patient/**`; group `patient` = `/api/patient/**` with its own title "AmraCare patient API"; replaces springdoc's `ProblemDetail` schema with the real error body (top-level `code`, `requestId`, `permission`, `fields`). `ProblemHandler` methods carry `@ResponseStatus` so each operation lists its error answers. |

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
| `IdempotencyKeyRequired` | 400 | `idempotency-key-required` | |
| From `IdempotencyFilter` | 400 / 409 / 413 / 422 | `bad-idempotency-key`, `request-in-progress` (with `Retry-After: 1`), `too-large`, `idempotency-key-reused` | |
| `@Valid` body fails | 400 | `invalid-input` | `fields`: field name → message |
| Spring MVC errors (unknown path, wrong method, unreadable JSON, ...) | Spring's status | `http-<status>` | |
| Anything else | 500 | `server-error` | none; the full error is in the server log under the same `requestId` |

A missing or invalid token is rejected by Spring Security before the controller, as a plain 401 (with `X-Request-Id`).

### 5.8 `numbering` (DEV-009)

| Class | Kind | Details |
|---|---|---|
| `NumberSeries` | public `@Service` | `configure(tenantId, facilityId, series, prefix)` sets up a series for a branch (`@Transactional`). `next(tenantId, facilityId, series, documentDate)` returns the next `DocumentNumber` in the financial year of `documentDate`; `Propagation.MANDATORY`, so it must run inside the transaction that saves the document. `ensure(tenantId, facilityId, series, defaultPrefix)` (DEV-035, `MANDATORY`) sets a series up with a default prefix when the branch has none and the prefix is free, never failing (purchases use `po`/`PO` and `grn`/`GRN`). Errors (all `UserError`): `bad-series-name`, `bad-prefix`, `series-exists` (a prefix can't change once numbers may be printed), `prefix-in-use`, `series-not-set-up`, `series-full` (more than 999999 in a year). Permission checks are the caller's job. |
| `DocumentNumber` | public record `(prefix, financialYear, sequence)` | Prints `PREFIX/YYYY/NNNNNN`, e.g. `AMR1/2627/000042`: at most 16 characters of `A-Z 0-9 /`, so it is a valid GST invoice number (rule 46). `of(prefix, date, sequence)` takes the financial year from the date. Validates prefix (1-4 of `A-Z0-9`), year format and 1 ≤ sequence ≤ 999999. |

Series names: lower-case word (`bill`, `receipt`, `refund`, `admission`, `claim`), optionally `:` and a 1-2 character device code for an offline counter (`bill:C1`). An offline counter's series has its own prefix, so offline numbers can never collide with online ones.

### 5.9 `messaging` (DEV-010)

| Class | Kind | Details |
|---|---|---|
| `IntegrationEvent` | public interface | `eventId()` (UUIDv7, for duplicate checks) and `tenantId()`. Every event sent to RabbitMQ implements it. |
| `ConsumerQueue` | public record `(name, routingKeys)` | A consumer declares one as a bean. Queue `amracare.<name>` with dead-letter exchange `amracare.dlx`; dead-letter queue `amracare.<name>.dlq`; bindings from `amracare.events` for each routing key. Name check `[a-z][a-z0-9-]{1,40}`. |
| `Inbox` | public `@Service` | `firstTime(consumer, eventId)`: inserts into `processed_message`, returns false for a repeat. `Propagation.MANDATORY`: call it inside the consumer's transaction. |
| `DeadLetters` | public `@Service` | `counts()`: messages per dead-letter queue. `replay(consumer, max)`: moves messages back to the consumer's own queue (other consumers are not disturbed); unknown consumer → `UserError("unknown-consumer")`. |
| `MessagingConfig` | package-private `@Configuration @EnableScheduling` | JSON converter (`JacksonJsonMessageConverter`, Jackson 3); topic exchange `amracare.events`; direct exchange `amracare.dlx`; all `ConsumerQueue` declarables (only if `amracare.messaging.declare=true`); `RabbitAdmin` that declares on startup when that property is true. |
| `OutboxRetryJob` | package-private `@Component` | Every `amracare.messaging.outbox-retry` (default 1 minute) re-sends outbox rows incomplete for over a minute (`IncompleteEventPublications`). Single-server only; add ShedLock before running two app servers. |
| `DeadLetterController` | package-private `@RestController` | `GET /api/ops/dead-letters`, `POST /api/ops/dead-letters/{consumer}/replay?max=100` (1-1000). Needs `OPS_MANAGE` (`Access.requirePlatform`); a replay is audited as `dead-letters.replayed`. |

### 5.10 `notification` (DEV-011; app first since DEV-026A)

| Class | Kind | Details |
|---|---|---|
| `Notifications` | public `@Service` | DEV-059: a message for a patient recorded deceased is written as `skipped_deceased` and never sent (sign-in codes are not for a patient); `Delivery` skips one queued before the death. DEV-028: `throttledNow(tenantId, phone, templateCode)` (`MANDATORY`) says whether a message of that template would be throttled now. `send(NotificationRequest)` (`Propagation.MANDATORY`): checks template, phone (`UserError` `unknown-template`, `bad-phone`) and parameters (`IllegalArgumentException`), applies the dedup key and throttle, saves the row and publishes `NotificationQueued`. Returns `QueuedNotification(id, status)` with status `queued` or `skipped_throttled`. `status(tenantId, messageId)` reads the current status. |
| `NotificationRequest` | public record | `(tenantId, patientId, phone, lang, templateCode, params, dedupKey)`; `patientId` and `dedupKey` optional. |
| `QueuedNotification` | public record | `(id, status)` |
| `Category` | public enum | `OTP, REQUIRED, SERVICE, MARKETING`; `blockedByOptOut()` is true for SERVICE and MARKETING (section 9c). |
| `FakeWhatsAppGateway`, `FakeSmsGateway` | public `@Component`s, active when the provider is `fake` (default) | Log and keep what they were asked to send (`sent()`, `clear()`); `notOnWhatsApp(e164)` makes a number behave like one without WhatsApp. Used locally and in tests. |
| `Template`, `TemplateCatalog` | package-private | Load and check `resources/notifications/templates.json` at startup (all three languages present, same parameters in each, WhatsApp parameters among them; a broken file stops startup). `render(lang, params)` refuses missing, extra, empty, multi-line or over-200-character values. |
| `Delivery` | package-private `@Component` | `@ApplicationModuleListener` on `NotificationQueued` (after commit, asynchronous, own transaction, retried from the outbox when a gateway throws). Routes as in 9c: OTP → WhatsApp then SMS; a number with the app signed in → `app_message` row plus a push (status `sent`, channel `app`, `provider_id` = the inbox row id); otherwise the hospital's `NotificationSettings` fallback. Writes `notification_ref` for each accepted WhatsApp/SMS message. `fallBackToSms(...)` re-sends by SMS when WhatsApp reports a failure later. A push that throws or fails only sets `app_message.push_status` (`sent`, `not-sent`, `error`): the inbox row stays, and the delivery is not retried. |
| `PatientDevices` | public `@Service` (DEV-026A) | `register(PatientUser, pushToken, platform)`: upsert on the token (a token moves to the number that signed in last on that phone; `bad-push-token` unless `ExponentPushToken[...]`/`ExpoPushToken[...]`, `bad-platform` unless `android`/`ios`). `unregister(PatientUser, token)`: only the signed-in number's own device. Package-private `active(phone)` (up to 5, newest first) and `disable(token, reason)`. |
| `AppInbox` | public `@Service` (DEV-026A) | The patient app's Messages. Sets `app.patient_phone` from the verified `PatientUser` (never from a request), then `list(patient, limit)` → `Inbox(messages, unread)` (newest first, limit 1–200) and `markRead(patient, id)` (`id` null = all). Someone else's message is simply not found. |
| `NotificationSettings` | public `@Service` (DEV-026A) | `Fallback {NONE, SMS, WHATSAPP_SMS}`: what a hospital pays for when a patient has no app. `get`/`set(user, branch, fallback)` need `SETTINGS_MANAGE` at the working branch; `set` audits `notification-setting.changed` `{from, to}`. No row = `NONE`. Package-private `fallback(tenantId)` for `Delivery`. |
| `PushGateway`, `ExpoPushGateway`, `FakePushGateway` | gateway (DEV-026A) | `send(List<Push>)` → one `Result` each: `Ok(ticketId)`, `Gone(reason)` (Expo's `DeviceNotRegistered`: the device is turned off) or `Failed(reason)`. `ExpoPushGateway` (`push.provider=expo`): one `POST https://exp.host/--/api/v2/push/send` with every push (title = hospital, body = rendered text in the patient's language, `data {type: "message", id}`, channel `default`, priority high); optional `Authorization: Bearer` from `push.expo.access-token`. `FakePushGateway` (default): keeps `sent()`; a token containing `gone` answers `Gone`. |
| `PatientAppController` | package-private (DEV-026A) | Patient-app tokens only (`PatientClaims`): `POST /api/patient/devices` `{pushToken, platform}` → 204; `POST /api/patient/devices/unregister` `{pushToken}` → 204; `GET /api/patient/messages?limit=100` → `{messages:[{id, hospital, body, templateCode, createdAt, readAt}], unread}`; `POST /api/patient/messages/{id}/read` → `{marked}` or 404; `POST /api/patient/messages/read-all` → `{marked}`. |
| `NotificationSettingsController` | package-private (DEV-026A) | `GET /api/settings/notifications` and `PUT` (`@Idempotent`) `{fallback}` → `{fallback, updatedBy}`; 403 without `SETTINGS_MANAGE`. |
| `StatusUpdates` | package-private | Applies delivery reports via `notification_ref`; statuses only move forward (`sent` → `delivered` → `read`); a WhatsApp failure with a fall-back code re-sends by SMS. |
| `OptOuts`, `InboundReplies` | package-private | STOP / START per number and channel. Words: `stop`, `unsubscribe`, `stop all`, `बंद`, `थांबवा`, `थांबा`, `रोकें`, `रोको`, `बंद करें`, `बंद करा`; `start`, `subscribe`, `सुरू`, `सुरू करा`, `शुरू`, `शुरू करें` (case and trailing `.` `!` `।` ignored). |
| `WhatsAppGateway`, `SmsGateway`, `SendResult` | package-private | Gateway contracts. `SendResult` is `Accepted(providerId)`, `NotDeliverable(reason)` (try the next channel) or `Rejected(reason)` (stop). Temporary problems are exceptions, so the outbox retries. |
| `MetaWhatsAppGateway` | package-private, active when `whatsapp.provider=meta` | WhatsApp Cloud API template sends (section 9c). |
| `WhatsAppWebhookController` | package-private | `GET /api/webhooks/whatsapp` (Meta's set-up handshake), `POST /api/webhooks/whatsapp` (replies and statuses; `X-Hub-Signature-256` checked whenever an app secret is set). |
| `SmsWebhookController` | package-private | `POST /api/webhooks/sms/inbound` `{"from","text"}` and `POST /api/webhooks/sms/status` `{"id","status","code"}`, both with `X-Webhook-Secret` when a secret is set. |
| `WebhookSignature` | package-private | HMAC-SHA256 signing and constant-time checking. |
| `NotificationProperties`, `NotificationConfig` | package-private | `amracare.notifications.*` (section 6). |
| `OtpDeliveryController` | package-private | `POST /internal/notifications/otp` for Keycloak's OTP extension only (section 8.4): header `X-Internal-Secret` = `amracare.internal-secret`; body `{phone, code (6 digits), lang, tenantId?}`; sends template `otp.login` under the user's hospital, or `PlatformTenant` for patients; 202, 400, 401, or 429 after 5 codes to one number in an hour. |

### 5.11 `documents` (DEV-012)

| Class | Kind | Details |
|---|---|---|
| `Documents` | public `@Service` | `prescription(RxSheet, Lang)` renders prescription layout version 2 (DEV-032); `prescription(PrescriptionData, Lang)` renders the DEV-012 layout (version 1), kept for documents printed with it. `render(template, version, lang, data)` re-prints with any earlier version. `previewHtml(template, lang, data)` gives HTML for on-screen previews. Does not store, check permissions or audit: the calling module does. Call outside database transactions (Gotenberg can take seconds). |
| `PrescriptionData` | public record | Prescription number, date, token; nested `Hospital(name, address, phone)`, `Doctor(name, qualification, registrationNo)`, `Patient(name, ageYears, sex M/F/O, mrn)`, `Vitals(bloodPressure, pulse, weightKg, temperatureF)` (each may be null); complaints, diagnosis, allergies; `Item(medicine, strength, form, morning, noon, night, timing, days, note)`; advice; follow-up date. At least one item required. |
| `RxSheet` | public record (DEV-032) | Prescription layout v2: `rxNo`, `version` (signed version number; > 1 prints the "replaces the earlier prescription" banner with `revisionReason`), `careTime`, `signedAt` (IST), `token`; `Hospital(name, branch, city)`, `Doctor(name, qualification, registrationNo, signedBy)`, `Patient(name, ageMonths, ageEstimated, sex M/F/O, mrn)` (under 24 months prints months), `Vitals(systolic, diastolic, pulse, weightKg, temperatureC, spo2)` (temperature printed in °F), complaints, diagnosis, advice, followUp (from the signed note), allergies, `Item(medicine, strength, form, dose, unit, frequency, days, timing, instructions, overridden, overrideReason)`: codes are printed through the labels `form.*`, `unit.*`, `freq.*`, `timing.*`, `issue.*` |
| `PrescriptionData.Timing` | public enum | `BEFORE_FOOD, AFTER_FOOD, EMPTY_STOMACH, BEDTIME, AS_NEEDED`; printed from labels `timing.*`. |
| `RenderedDocument` | public record | `(pdf, template, version, language, sha256)`: store the version and hash with the document record. |
| `DischargeSheet` | public record (DEV-059) | `kind` (SUMMARY, DAMA_DECLARATION, ABSCONDING_REPORT, DEATH_SUMMARY, CAUSE_OF_DEATH), `type`, `version`, `Hospital`, `Patient(name, age, sex M/F/O, mrn)`, `Stay(admissionNumber, admittedAt, dischargedAt, ward, bed, doctor, days)`, `body` (the signed fields by name), `Signer(name, qualification, registrationNo)`, `signedAt` |
| `DocumentTemplate` | public enum | DEV-059 `DISCHARGE("discharge", version 1, A4)` (`discharge/v1.html`, labels `discharge_{lang}`: one file prints every kind). `PRESCRIPTION("prescription", version 2, A5)` (v1: `PrescriptionData`, v2: `RxSheet`; templates `prescription/v1.html`, `v2.html`). `Paper` is `A4` or `A5` in inches. |
| `HtmlRenderer` | package-private | Standalone Thymeleaf engine over `classpath:documents/templates/`; variables `d` (data), `t` (labels map), `lang`. Every `th:text` is HTML-escaped. `labels(template, lang)` reads `documents/labels/{name}_{lang}.properties` (UTF-8). |
| `GotenbergClient` | package-private | `POST {gotenberg-url}/forms/chromium/convert/html`, multipart: `index.html` + the four font files; `paperWidth`, `paperHeight`, margins 0 (the template's `@page` sets them), `printBackground`. Connect timeout 5 s, read timeout `amracare.documents.timeout-seconds`. Refuses an answer that is not a PDF. |

### 5.12 `patient` (DEV-022)

The rules behind these classes are in sections 9f (registration) and 9g (guardians, DEV-023).

| Class | Kind | Details |
|---|---|---|
| `PatientRegistry` | public `@Service` | Every method applies `TenantScope` for the user's hospital and runs in one transaction; permissions are checked by the caller. `register(user, facility, NewPatient)` (also unknown patients, EC-04, and newborns, EC-06; refuses `possible-duplicates` unless `confirmedNew`; number from series `mrn`, or `mrn-temp` for unknown patients, at that branch; audit `patient.registered`). `duplicates(user, DuplicateQuery)` (EC-02). `search(user, q, limit)` (mobile → all records with that number, EC-01; text with `/` or letters-then-digit → patient number prefix; else name: trigram match on `name_key` or the name containing the text; merged records left out; limit 1–50). `get`, `update(user, facility, id, PatientUpdate)` (optimistic lock on `version`; also identifies unknown patients and names newborns; audit `patient.updated` or `patient.identified` with the changed field names), `merge(user, facility, id, MergeRequest)`, `unmerge(...)` (audit `patient.merged` / `patient.unmerged` with the reason), `survivor(tenantId, id)` (follows `merged_into` to the record in use; for other modules). Constants `SERIES = "mrn"`, `TEMP_SERIES = "mrn-temp"`, `SAME_NAME = 0.5`. DEV-023: every patient row read carries `has_guardian`; `register` stores `lacks_capacity` (with a required note) and links the form's guardian, or for a newborn the mother (guardian, consent to be recorded; family only if she is herself a child); `update` changes capacity (audit `patient.capacity.changed`). |
| `PatientController` | package-private `@RestController`, tag `patients` | `GET /api/patients?q=&limit=` (`searchPatients`, `PATIENT_READ`), `POST /api/patients/duplicates` (`findPossibleDuplicates`, `PATIENT_REGISTER`), `POST /api/patients` (`registerPatient`, 201, `@Idempotent`, `PATIENT_REGISTER`), `GET /api/patients/{id}` (`getPatient`, `PATIENT_READ`), `PUT /api/patients/{id}` (`updatePatient`, `@Idempotent`, `PATIENT_REGISTER`), `POST /api/patients/{id}/merge` and `/unmerge` (`mergePatient`, `unmergePatient`, `@Idempotent`, `PATIENT_MERGE`). Each checks the permission at `WorkingBranch.current(user)`. DEV-023: `GET /api/patients/{id}/links?includeEnded=` (`listPatientLinks`, `PATIENT_READ`), `POST /api/patients/{id}/links` (`addPatientLink`, 201), `POST /api/patients/{id}/links/{linkId}/consent` (`recordGuardianConsent`), `POST /api/patients/{id}/links/{linkId}/end` (`endPatientLink`), all three `@Idempotent` and `PATIENT_REGISTER`. |
| `PatientDtos` | public records | `NewPatient(fullName, sex*, dateOfBirth, ageYears 0–120, phone, phoneRelation, locality, preferredLanguage, allergies ≤ 20 × ≤ 60, unknown, newbornOfId, confirmedNew)`; `DuplicateQuery(fullName, sex, dateOfBirth, ageYears, phone)`; `PatientUpdate(fullName*, sex*, dateOfBirth, ageYears, phone, phoneRelation, locality, preferredLanguage*, allergies, version*)`; `MergeRequest(intoId*, reason*)`; `UnmergeRequest(reason)`; answers `PatientSummary(id, number, fullName, sex, ageYears, ageEstimated, phone, locality, unknown, newborn, reasons)` and `PatientDetail(id, number, fullName, sex, birthDate, birthDateEstimated, ageYears, phone, phoneRelation, locality, preferredLanguage, allergies, unknown, newbornOfId, mergedIntoId, registeredAt, version)`. `*` = required (400 `invalid-input` otherwise); `dateOfBirth` must not be in the future. DEV-023 adds: `NewPatient.lacksCapacity`, `capacityNote`, `guardian` (a `NewLink`); `PatientUpdate.lacksCapacity`, `capacityNote` (left out = unchanged); `PatientSummary.guardianMissing`; `PatientDetail.minor`, `lacksCapacity`, `capacityNote`, `needsGuardian`, `guardianMissing`; `NewLink(relatedPatientId, name, phone, relation*, guardian, consentMethod, identityChecked, note)`; `ConsentRecord(method*, identityChecked*)`; `EndLink(reason*)`; answer `PatientLink(id, patientId, relatedPatientId, relatedNumber, name, phone, relation, reverse, guardian, consentMethod, identityChecked, consentAt, appAccess, note, createdAt, endedAt, endReason, version)`. |
| `PatientTypes` | enums | `Sex {MALE, FEMALE, OTHER, UNKNOWN}`, `PhoneRelation {SELF, PARENT, SPOUSE, CHILD, RELATIVE, OTHER}`, `Language {en, mr, hi}`, stored as their names. DEV-023: `Relation {MOTHER, FATHER, PARENT, SPOUSE, CHILD, SIBLING, GRANDPARENT, GRANDCHILD, LEGAL_GUARDIAN, CAREGIVER, RELATIVE, OTHER}` with `inverse()` (how the other record reads the link), `ConsentMethod {SIGNED_FORM, VERBAL_WITNESSED}`, `AppAccess {SELF, GUARDIAN}`. |
| `PatientRecords` | public `@Service` | `forVerifiedPhone(phone)` → `PhoneRecord(id, fullName, number, hospital, access)`: records carrying that number of patients who decide for themselves (`SELF`), plus records of children and patients who cannot decide reached through a consented guardian link with that number (`GUARDIAN`), in any hospital, unmerged (EC-01, EC-07; rules in 9g). Sets `app.patient_phone` for its read-only transaction only; the number must come from a verified patient token (`PatientClaims`), never from a request. |
| `PatientLinks` | public `@Service` (DEV-023) | `list(user, patientId, includeEnded)` (links made on the record and on others naming it, the latter turned round), `add(user, facility, patientId, NewLink)`, `recordConsent(user, facility, patientId, linkId, ConsentRecord)`, `end(user, facility, patientId, linkId, EndLink)`; `whoDecides(tenantId, patientId)` → `Decider(self, guardians)` for modules that need consent. `addInScope` is used by `register` inside its transaction. Audit `patient.link.added`, `patient.link.consent`, `patient.link.ended`. Constant `ADULT_AGE = 18`. |
| `PatientMeController` | package-private `@RestController` | `GET /api/patient/me` (`getPatientMe`) → `PatientMeResponse`. Patient-app tokens only. Moved here from `identity` in DEV-022 (it needs `PatientRecords`; `patient` depends on `identity`, not the other way). |
| `PatientMeResponse` | public record | `(userId, phone, name, profiles)`; `Profile(id, name, self, hospital, number, access)` (`hospital`, `number` and `access` are left out when empty; `access` `SELF` or `GUARDIAN`, DEV-023). `profiles` = the phone's hospital records (`id` = patient id, `self` = false); with none, only the account holder (`id` = `userId`, `self` = true). |

### 5.13 `opd` (DEV-025 doctor schedules, DEV-026 appointments, DEV-027 token queue)

The rules are in sections 9h, 9i and 9j.

| Class | Kind | Details |
|---|---|---|
| `SessionCalendar` | public final class, pure Java | Records `Rule`, `Exception` (kinds `LEAVE`, `CANCEL`, `CHANGE`, `EXTRA`), `Session` (`key`, `date`, doctor, branch, `start`/`end` date-times, slot minutes, cap, room, rule or exception id, `Status {OPEN, CANCELLED, ON_LEAVE}`, `changed`, `reason`). `expand(rules, exceptions, from, to)` → sessions in time order; `slots(session)`; `endOf(date, start, end)` (end not after start = next day, EC-16); `weeklyOverlap(a, b)` (any branch, across midnight and Sunday→Monday, only when validity dates meet). Session `key`: `R:<rule id>:<date>` or `X:<exception id>`; appointments and tokens (DEV-026, DEV-027) will attach to it. |
| `Schedules` | public `@Service` | Checks `SCHEDULE_READ` / `SCHEDULE_MANAGE` itself (doctors and doctor-wide leave: the working branch; a rule, a one-day change: its branch; an extra session: its branch), applies `TenantScope`, audits every change. Doctors: `doctors`, `addDoctor`, `updateDoctor` (optimistic `version`; `active` false hides them). Timetable: `rules`, `addRule` (default slot minutes from the doctor; not in the past; no overlap at any branch), `changeRule` (new hours from a date: the old rule ends the day before and a new one starts; a rule not yet started is changed in place), `endRule` (first day off). Exceptions: `exceptions(from, to)`, `addLeave` (every branch or one; no overlapping leave; answers `sessionsAffected`), `cancelSession`, `changeSession`, `extraSession` (not during leave, no overlap), `undo`. Sessions: `sessions(user, facility or null for all the user's branches, doctor or null, from, days 1–31)` with slot times for open sessions. Constant `MAX_DAYS = 31`; `today()` is India's date. DEV-075: `doctors` also for BILL_CREATE (the billing desk names the doctor on a line) and PAYOUT_MANAGE. DEV-026: `sessionByKey(tenantId, key)` → one session by its key with names and slots (no permission check; for `Appointments`). |
| `ScheduleController` | package-private `@RestController`, tag `schedules` | `GET/POST /api/doctors` (`listDoctors` `?includeInactive`, `addDoctor`), `PUT /api/doctors/{id}` (`updateDoctor`), `GET /api/doctors/{id}/rules` (`listScheduleRules`), `POST /api/schedule-rules` (`addScheduleRule`), `POST /api/schedule-rules/{id}/change` and `/end`, `GET /api/doctors/{id}/exceptions?from&to`, `POST /api/doctors/{id}/leave` (`addLeave`), `POST /api/sessions/cancel`, `/change` (`changeSessionHours`), `/extra` (`addExtraSession`), `POST /api/schedule-exceptions/{id}/undo`, `GET /api/sessions?from&days&doctorId&allBranches` (`listSessions`). Every POST and PUT is `@Idempotent`. |
| `Appointments` | public `@Service` (DEV-026) | Checks permissions itself at the session's branch (`APPOINTMENT_MANAGE` to change; `SCHEDULE_READ` and `PATIENT_READ` to read), applies `TenantScope`, first ends offers that ran out (`sweepInScope`), audits. `sessionBook(user, key, includeCancelled)` → slots (FREE, BOOKED, HELD, PAST), appointments, waitlist with positions, counts, `full`; `forPatient(user, branch, patientId, daysBack)`; `book` (DESK, PHONE or DOCTOR; refuses `session-closed`, `not-a-slot`, `slot-in-past`, `patient-merged`, `slot-held`, `already-booked`, `session-full`, and `slot-taken` when another desk won the same slot); `checkIn` (EC-14: `arrivedOnTime` = up to `grace-minutes` after the slot; `joinsAs` BOOKED or WALK_IN; only on the day); `book` tells the patient by default only when the source is not DESK (DEV-026A: the patient at the desk needs no message; `tellPatient` overrides); `cancel` ("delete": reason required, kept as history, patient told unless `tellPatient` false, freed future slot offered); waitlist `join` (only when full), `accept` (books with source WAITLIST), `decline`, `remove`. Messages: `opd.appointment_booked`, `opd.appointment_cancelled`, `opd.slot_offered`, with dedup keys. Uses the `Clock` bean (tests move it). DEV-027: `checkIn` also gives a queue token (`TokenQueue.issueForArrival`, through an `ObjectProvider` because `TokenQueue` uses `Appointments` too) and `Appointment.tokenNumber` shows it; package-private `moveBookedInScope(user, from, to, reason, told)` re-books a session's BOOKED appointments with another doctor for EC-11 (9j). |
| `OfferTimer` | package-private `@Component` | `@Scheduled` every `amracare.opd.offer-sweep` (30 s): due rows of `waitlist_offer_timer` → per hospital, in its own transaction and scope, `Appointments.sweepInScope`. Automatic actions are audited with `recordSystem` (job `waitlist-offers`). |
| `AppointmentController` | package-private `@RestController`, tag `appointments` | `GET /api/session-book?key&includeCancelled` (`getSessionBook`), `GET /api/patients/{id}/appointments?daysBack` (`listPatientAppointments`), `POST /api/appointments` (`bookAppointment`, 201), `POST /api/appointments/{id}/check-in`, `POST /api/appointments/{id}/cancel` (`cancelAppointment`), `POST /api/waitlist` (`joinWaitlist`, 201), `POST /api/waitlist/{id}/accept`, `/decline`, `/remove`. All POSTs `@Idempotent`. |
| `AppointmentDtos` | public records and enums | `Source {DESK, PHONE, WAITLIST, DOCTOR, MOVED, WEB}`, `Status {BOOKED, ARRIVED, CANCELLED}`, `JoinsAs {BOOKED, WALK_IN}`, `WaitStatus {WAITING, OFFERED, BOOKED, DECLINED, EXPIRED, REMOVED}`, `SlotState {FREE, BOOKED, HELD, PAST}`; `NewAppointment(sessionKey, slotStart, patientId, source, note, tellPatient)`, `CancelAppointment(reason*, tellPatient)`, `Appointment(…, arrivedOnTime, joinsAs, cancelledAt, cancelReason, version)`, `NewWaitlistEntry`, `RemoveWaitlistEntry(reason*)`, `WaitlistEntry(…, position, offerSlotStart, offerExpiresAt, appointmentId, resolveReason)`, `Slot(start, state, appointmentId, heldBy)`, `SessionBook(session, slots, appointments, waitlist, booked, free, full, graceMinutes, offerMinutes)` |
| `Displays` | public `@Service` (DEV-028) | 9k. `list(user)` (displays of branches where the user has `SETTINGS_MANAGE`), `create(user, branch, NewDisplay)` → `DisplayCreated(display, code)` (audits `display.created`), `revoke(user, id)` (`display.revoked`), `board(code)` (no user; 404 via `ResponseStatusException`). `sha256(code)`. |
| `DisplayController` | package-private `@RestController`, tag `displays` (DEV-028) | `GET /api/displays` (`listDisplays`), `POST /api/displays` (201, `@Idempotent`, `createDisplay`; the working branch), `POST /api/displays/{id}/revoke` (`@Idempotent`, `revokeDisplay`), `GET /api/display/{code}` (no sign-in, `no-store`, `getDisplayBoard`) |
| `DisplayDtos` | public records (DEV-028) | `DisplayLanguage {en, mr, hi}`, `Display(id, facilityId, facilityName, name, language, announce, createdAt, createdBy, revokedAt, lastSeenAt)`, `NewDisplay(name, language, announce)`, `DisplayCreated(display, code)`, `BoardLine(sessionKey, doctorName, specialty, room, start, end, nowServing, calledAt, next ≤ 6, waitingCount, lateMinutes, movedToDoctor, closed)`, `Board(hospital, branch, language, announce, now, lines)` |
| `TokenQueue` | public `@Service` (DEV-027) | The queue (9j). `QUEUE_MANAGE` at the session's branch for everything (`moveSession` also `APPOINTMENT_MANAGE`); applies `TenantScope`; takes the session's `queue_session` row lock for every change; audits. `view`, `subscribe` (live stream), package-private `boardLine` (DEV-028 display, read-only), `issue`, `next`, `back`, `jump`, `skip`, `putBack`, `move`, `cancel`, `restartNumbering`, `late`, `moveSession`; package-private `issueForArrival` for check-in. After each change `afterChange` raises the version, sends EC-12 and turn-near messages and announces the version after commit. Refusals: `session-not-found`, `session-closed`, `session-ended`, `not-yet-open`, `queue-moved`, `patient-not-found`, `patient-merged`, `already-in-queue`, `queue-changed`, `queue-empty`, `nothing-to-undo`, `token-not-found`, `token-not-waiting`, `not-called`, `not-skipped`, `not-waiting`, `cannot-move`, `token-finished`, `token-number-used`, `numbers-used-up`, `same-session`, `move-target-invalid`, `move-target-closed`. |
| `QueueEvents` | package-private `@Component` (DEV-027) | Server-sent events per session in this server's memory: `subscribe` (10-minute stream, first event = current version), `changed(tenant, key, version)` sends after the transaction commits, a comment line every 20 s (`@Scheduled`), drops closed streams. Events carry only `{"version": n}`. |
| `QueueController` | package-private `@RestController`, tag `queue` (DEV-027) | `GET /api/queue?sessionKey` (`getQueue`), `GET /api/queue/events?sessionKey` (`text/event-stream`, `@Hidden`: not in the API description), and `@Idempotent` POSTs `/api/queue/tokens` (201, `issueToken`), `/next` (`callNextToken`), `/back` (`undoLastCall`), `/jump` (`jumpToToken`), `/restart-numbering` (`restartTokenNumbering`), `/tokens/{id}/skip` (`skipToken`), `/tokens/{id}/put-back` (`putTokenBack`), `/tokens/{id}/move` (`moveToken`), `/tokens/{id}/cancel` (`cancelToken`), `/late` (`doctorLate`), `/move-session` (`moveSessionPatients`). |
| `QueueDtos` | public records and enums (DEV-027) | `Kind {WALK_IN, BOOKED, EMERGENCY}`, `TokenStatus {WAITING, CALLED, DONE, SKIPPED, NO_SHOW, CANCELLED, MOVED}`, `Direction {UP, DOWN}`; `Token(id, number, patient…, kind, status, ahead, recalled, appointmentId, slotStart, issuedAt, calledAt, finishedAt, note, cancelReason, movedToNumber, version)`, `QueueView(session, nowServing, waiting, skipped, finished ≤ 50, doneCount, nextNumber, acceptingTokens, closedReason, lateMinutes, movedTo, movedToDoctor, moveReason, version)`; requests `NewToken(sessionKey, patientId, emergency, note, tellPatient)`, `QueueAction(sessionKey, version)`, `JumpTo(… number)`, `RestartNumbering(… from)`, `MoveToken(direction)`, `CancelToken(reason)`, `DoctorLate(sessionKey, minutes 5–240, tellPatients)`, `MoveSession(sessionKey, toSessionKey, reason)`; answers `LateResult(queue, patientsTold)`, `MoveResult(queue, tokensMoved, appointmentsMoved, waitlisted, patientsTold)` |
| `OpdProperties`, `OpdConfig` | settings and configuration | `amracare.opd.grace-minutes` (15), `offer-minutes` (10), `offer-sweep` (30 s), DEV-027 `token-opens-before` (3 h), `turn-near-ahead` (2), `recall-after` (3); a `Clock` bean (`systemUTC`, replaced in tests by `TestClock`) |
| `ScheduleDtos` | public records | `NewDoctor`, `DoctorUpdate`, `Doctor(id, fullName, specialty, qualification, registrationNumber, slotMinutes, active, hasLogin, version)`; `NewRule`, `RuleChange`, `RuleEnd(fromDate)`, `Rule(…, facilityName, pastMidnight, validFrom, validTo, current)`; `Leave`, `SessionOff`, `SessionHours`, `ExtraSession`, `Undo(reason)`, `ScheduleException(…, undoneAt, undoReason, sessionsAffected)`; `Session(key, date, doctorId, doctorName, specialty, facilityId, facilityName, start, end, slotMinutes, maxPatients, room, ruleId, exceptionId, status, changed, reason, extra, slots)`. Times are local (`HH:mm:ss`), date-times without a zone. |
| `PublicPages` | public, static (DEV-057) | The patient pages' frame for other modules: `lang`, `esc`, `page(lang, title, path, refresh, body)`, `gone(lang)`, `response(status, body)` (the 9ad headers). Used by `ipd.FamilyPage` |
| `TokenLinks` | package-private `@Component` (DEV-047) | 9ad. `create(tenant, tokenId, sessionDate)` → `<public-url>/api/t/<code>` (16 random bytes, SHA-256 stored, valid to the end of the day after the session); `open(code)` (sets `app.link_code`, finds the one row, applies the hospital's scope, stamps `last_seen_at` at most once a minute) |
| `BookingLinks` | public `@Service` (DEV-047) | `list`, `create(user, branch, NewBookingLink)` (12 random bytes; the URL `<public-url>/api/book/<code>` is returned once), `revoke`, all `SETTINGS_MANAGE` at the working branch and audited; `open(code)` as `TokenLinks` |
| `BookingLinkController` | package-private, tag `booking-links` (DEV-047) | `GET/POST /api/booking-links`, `POST /api/booking-links/{id}/revoke` |
| `PatientWeb` | package-private `@Service` (DEV-047) | For nobody signed in, always from a link code: `token(code)` (status, number with the doctor, patients ahead, late, moved); `home`, `slots` (the branch's open sessions for 7 days and their free times, via `Appointments.freeSlots`); `start(code, form)` (checks, limits, a 6-digit code by `booking.code`); `confirm(code, booking, otp)` (5 tries, 10 minutes; finds the patient by mobile and name or registers one; `Appointments.bookFromWeb`; all inside `AuditLog.asSystem(…, "web-booking", …)`) |
| `PatientWebController`, `WebPages` | package-private (DEV-047) | `GET /api/t/{code}`, `GET /api/book/{code}[?session&slot]`, `POST /api/book/{code}/start`, `POST /api/book/{code}/confirm`: plain HTML in three languages, no scripts, strict CSP, `no-store`, `no-referrer`, `noindex`; not in the OpenAPI description |

### 5.14 `clinical` (DEV-029 triage vitals, DEV-030 visits and notes, DEV-031 prescriptions)

The rules are in sections 9l, 9m and 9n. `clinical` uses `formulary` (never the other way round), so `pharmacy` can later use both without a cycle.

| Class | Kind | What it does |
|---|---|---|
| `VitalRanges` | public, pure (no Spring) | `assess(Reading, ageMonths)` → one `Flag(measure, value, level, usual)` per value taken, in a fixed order (TEMPERATURE, PULSE, RESPIRATORY_RATE, SYSTOLIC, DIASTOLIC, SPO2, GLUCOSE, PAIN, BMI); `Level {NORMAL, LOW, HIGH, CRITICAL_LOW, CRITICAL_HIGH}` (API names `VitalFlag`, `VitalLevel`); `bmi(kg, cm)`; `worst(flags)`. Unknown age → adult ranges. |
| `Vitals` | public `@Service` | `record(user, workingBranch, NewVitals)` (VITALS_WRITE at the token's branch, else the working branch; refusals `token-not-found`, `token-patient-mismatch`, `patient-not-found`, `patient-merged`, `bp-incomplete`, `bp-order`, `vitals-empty`; age in months from the birth date in IST; the assessment stored as JSON with `worst_level`; audits `vitals.recorded`), `voidReading(user, id, VoidVitals)` (`vitals-not-found`, `already-voided`; audits `vitals.voided`), `history(user, branch, patientId, limit ≤ 100)`, `triage(user, sessionKey)` (VITALS_WRITE or PATIENT_READ_CLINICAL at the session's branch). |
| `VitalsController` | package-private `@RestController`, tag `vitals` | `GET /api/triage?sessionKey` (`getTriage`), `POST /api/vitals` (201, `@Idempotent`, `recordVitals`), `POST /api/vitals/{id}/void` (`@Idempotent`, `voidVitals`), `GET /api/patients/{id}/vitals?limit=20` (`listPatientVitals`) |
| `VitalsDtos` | public records | `NewVitals(patientId, tokenId, temperatureC 30.0–45.0, pulse 20–250, respiratoryRate 4–100, systolic 40–300, diastolic 20–200, spo2 50–100, weightKg 0.30–350.00, heightCm 20.0–250.0, glucoseMgDl 10–1000, glucoseFasting, painScore 0–10, note ≤ 500)`, `Reading(…, bmi, ageMonths, ageEstimated, assessment, worstLevel, voidedAt, voidedBy, voidReason)`, `VoidVitals(reason)`, `TriageLine(tokenId, number, kind, status, ahead, patient…, sex, ageYears, ageMonths, ageEstimated, allergies, latest, noteState)` (`noteState` added in DEV-030), `TriageView(session, queueVersion, lines)` |
| `Encounters` | public `@Service` | DEV-030. `start(user, StartEncounter)` (CONSULT_WRITE at the token's session branch; one encounter per token, starting again returns it; the care time is the clock at the first start; refusals `token-not-found`, `token-finished` for a cancelled or moved token; audits `encounter.started`), `save(user, encounterId, SaveNote)` (inserts version n+1; refusals `note-changed` (stale `baseVersion`, or a parallel save caught by UNIQUE (encounter, version)), `note-empty`, `reason-required`, `amend-must-sign`, `note-unchanged`; audits `note.saved`, `note.signed` or `note.amended` with the version and reason), `get(user, id)`, `byToken(user, tokenId)`, `forPatient(user, branch, patientId, limit ≤ 100)`, `unsigned(user, branch)` (CONSULT_WRITE; oldest first, ≤ 200), package-private `statesForTokens(tenant, tokenIds)` for the triage view. Reading needs CONSULT_WRITE or PATIENT_READ_CLINICAL. `LATE = 24 h`. |
| `EncounterController` | package-private `@RestController`, tag `encounters` | `POST /api/encounters` (201, `@Idempotent`, `startEncounter`), `GET /api/encounters/{id}` (`getEncounter`), `GET /api/encounters/by-token/{tokenId}` (`getEncounterByToken`, 404 when none), `POST /api/encounters/{id}/note` (`@Idempotent`, `saveNote`), `GET /api/encounters/unsigned` (`listUnsignedEncounters`, working branch), `GET /api/patients/{id}/encounters?limit=20` (`listPatientEncounters`); DEV-031: `GET /api/encounters/{id}/prescription` (`getPrescription`, 404 when none), `POST …/prescription/check` (`checkPrescription`, not idempotent: it saves nothing), `POST …/prescription` (`@Idempotent`, `savePrescription`); DEV-032: `GET …/prescription/pdf?lang=en|mr|hi&version=` (`getPrescriptionPdf`, `application/pdf`), `POST …/prescription/send` (`@Idempotent`, `sendPrescription`), `GET …/prescription/shares` (`listPrescriptionShares`) |
| `PrescriptionChecks` | public, pure (no Spring) | DEV-031. `check(lines, PatientFacts(allergies, ageMonths, weightKg), others)` → the issues of each line: `allergy` (EC-17), `dose` (EC-18), duplicates (EC-20); `Frequency {OD 1, BD 2, TDS 3, QID 4, HS 1, SOS 3, STAT 1, WEEKLY 1/7}` (times a day the dose checks count), `Severity {STOP, WARN}`, `Code`, `Issue(code, severity, subject, otherDoctor, dailyMg, limitMg)` (API names `RxFrequency`, `RxSeverity`, `RxIssueCode`, `RxIssue`); `norm(text)` brings spellings together (sulpha/sulfa → sulfonamide, amoxycillin → amoxicillin, acetaminophen → paracetamol, plurals of drug groups) |
| `Prescriptions` | public `@Service` | DEV-031. `get(user, encounterId)`, `check(user, encounterId, RxCheckRequest)` (PRESCRIPTION_WRITE; nothing saved), `save(user, encounterId, SaveRx)` (inserts a version and its items; refusals `prescription-changed` (stale base version or a parallel save), `amend-must-sign`, `reason-required`, `prescription-unchanged`, `override-required` (names the line), `drug-not-found`, `drug-inactive` (unless the drug was on an earlier version), `patient-not-found`; audits `prescription.saved`, `.signed`, `.revised` with overrides and reason; on signing publishes `PrescriptionSigned`). Weight: newest vitals weight in 30 days (`Vitals.latestWeight`); other medicines: the newest signed version of the patient's other prescriptions, still taken if signed date + days (30 when open-ended) is after today |
| `RxForDispensing` | public `@Service` | DEV-037, for the pharmacy (no permission checks: the caller checks DISPENSE). `signedBetween(tenant, facility, from, to)` (prescriptions whose newest signed version was signed then, newest first, ≤ 200), `latestSigned(tenant, prescriptionId)` → `Rx(prescriptionId, facilityId, version, signedAt, reason, patientId, patientName, patientNumber, doctorName, doctorRegNo, items)` with the doctor's name and registration number from the session's doctor card, as the printed prescription has them |
| `PrescriptionDocuments` | public `@Service` | DEV-032 (9o). `onSigned(PrescriptionSigned)` (`@Async @TransactionalEventListener`: after the signing commits, on another thread): makes and stores the PDF of that version in the patient's language and, when the patient has a mobile number (not unknown, not merged), sends `rx.ready` (first signature) or `rx.updated` (later ones) with a new link, once per version (dedup key `rx:{id}:v{n}`; a second run finds the `system` link and stops). `pdf(user, encounterId, lang, version)` (read permission; default the version in force and the patient's language; made once per version and language, then read back; audits `prescription.printed`), `send(user, encounterId)` (PRESCRIPTION_WRITE; `no-phone`; a new link and message; audits `prescription.sent`), `shares(user, encounterId)` (links with their message's status), `open(code)` (public link: sets `app.rx_code` to the code's SHA-256 inside the transaction, refuses expired links by the application clock, audits `prescription.link_opened` as a system action). Refusals: `prescription-not-found`, `prescription-not-signed`. Rendering never runs inside a database transaction |
| `PrescriptionLinkController` | package-private, tag `prescription-link` | DEV-032: `GET /api/rx/{code}` (public, `openPrescriptionLink`): the PDF with `Cache-Control: no-store`, `X-Robots-Tag: noindex`, `Referrer-Policy: no-referrer`; 404 for anything wrong, unknown or expired |
| `LabCatalogue` | public `@Service` | DEV-033 (9p). `search(user, branch, q, includeInactive, limit ≤ 200)` (LAB_ORDER, LAB_RESULT_UPLOAD or LAB_MANAGE), `create`, `update` (LAB_MANAGE; `lab-test-exists`, `lab-test-changed`, `lab-code-fixed`; audits `lab.test_added`, `lab.test_changed`), `addStarterList` (`lab.starter_added`), `importStarter(tenant, by)` (seed and onboarding, no permission check), package-private `byIds` |
| `LabOrders` | public `@Service` | DEV-033 (9p). `order(user, encounterId, NewLabOrder)` (LAB_ORDER; `lab-test-twice`, `lab-test-not-found`, `lab-test-inactive`, `lab-already-ordered`; audits `lab.ordered`), `cancel(user, itemId, CancelLabItem)` (LAB_ORDER; `lab-not-open`; `lab.cancelled`), `upload(user, itemId, uploadId, bytes, fileName, summary, abnormal, reportedOn, correctionReason)` (LAB_RESULT_UPLOAD or LAB_ORDER; a repeated `uploadId` returns the first result; `bad-upload-id`, `lab-cancelled`, `lab-file-empty`, `lab-file-too-large`, `lab-file-type` (type read from the first bytes: PDF, JPEG, PNG), `lab-date-future`, `lab-correction-reason`; audits `lab.result_uploaded` or `lab.result_corrected`), `file(user, resultId)` (read; audits `lab.result_opened`), `review(user, resultId, ReviewLabResult)` (LAB_ORDER; `lab-result-replaced`, `lab-already-reviewed`; `lab.result_reviewed`), `forEncounter`, `pending(user, branch)` (urgent first), `toReview(user, branch)` (abnormal first), `patientResults(user, branch, patientId)`. Reading results: LAB_ORDER or PATIENT_READ_CLINICAL |
| `LabController` | package-private, tag `lab` | `GET/POST /api/lab-tests`, `PUT /api/lab-tests/{id}`, `POST /api/lab-tests/starter`, `POST/GET /api/encounters/{id}/lab-orders` (`orderLabTests`, `listVisitLabOrders`), `POST /api/lab-items/{id}/cancel`, `POST /api/lab-items/{id}/result` (multipart `file`; `uploadId`, `summary`, `abnormal`, `reportedOn`, `correctionReason` as parameters; not `@Idempotent`, the upload id plays that part, since files may exceed the 1 MB idempotency body limit), `GET /api/lab-results/{id}/file`, `POST /api/lab-results/{id}/review`, `GET /api/lab-work/pending`, `GET /api/lab-work/to-review`, `GET /api/patients/{id}/lab-results` |
| `LabDtos` | public | `Category {BLOOD, URINE, STOOL, IMAGING, CARDIAC, OTHER}`, `Urgency {ROUTINE, URGENT}`, `ItemStatus {ORDERED, RESULTED, CANCELLED}` (API names `LabCategory`, `LabUrgency`, `LabItemStatus`), `LabTest`, `LabTestInput`, `LabStarterResult`, `NewLabOrder(testIds 1–20, urgency, note ≤ 300)`, `CancelLabItem(reason)`, `ReviewLabResult(comment)`, `LabResult(…, supersedes, correctionReason, reviewedAt, reviewedByName, reviewComment)`, `LabItem(…, result, earlier)`, `LabOrder(…, items)`, `LabWork` (a waiting test or a result to review, with the patient) |
| `PrescriptionSigned` | public event record | DEV-031. `(tenantId, prescriptionId, encounterId, patientId, facilityId, version, revision)`; `revision` true means it replaces a signed version, so the pharmacy must check again (EC-19). No listener yet: dispensing (DEV-037) will listen with `@ApplicationModuleListener` |
| `PrescriptionDtos` | public records and enums | `RxItemInput(drugId, dose (in the drug's unit), frequency, durationDays 1–365 or none, route, timing, instructions ≤ 300, overrideReason ≤ 300)`, `RxCheckRequest(items ≤ 30)`, `SaveRx(items 1–30, sign, reason ≤ 500, baseVersion)`, `RxCheckedLine(line, drugId, drugName, doseUnit, issues, needsOverride)`, `RxCheckResult(weightKg, weightAt, ageMonths, allergies, lines)`, `RxItem(…, ingredients, issues, overrideReason)`, `RxVersion(version, status, writtenAt, writtenBy, writtenByName, reason, weightKg, weightAt, ageMonths, items)`, `Prescription(id, encounterId, patientId, facilityId, state, current, signed, versions, reasonNeeded)`; enums `RxTiming {AFTER_FOOD, BEFORE_FOOD, ANY}`, `RxStatus {DRAFT, SIGNED}`, `RxState {DRAFT, SIGNED, REVISED}` |
| `EncounterDtos` | public records and enums | `NoteStatus {DRAFT, SIGNED}`, `NoteState {EMPTY, DRAFT, SIGNED, AMENDED}`, `StartEncounter(tokenId)`, `NoteText(chiefComplaint, history, examination, diagnosis, plan, followUp, each ≤ 4000)`, `SaveNote(text, sign, reason ≤ 500, baseVersion ≥ 0)`, `NoteVersion(version, status, text, writtenAt, writtenBy, writtenByName, reason)`, `Encounter(id, patient…, tokenId, sessionKey, facilityId, doctorName, careStartedAt, startedBy, state, current, signed, versions newest first, reasonNeeded)`, `EncounterSummary(id, patient…, doctorName, careStartedAt, state, diagnosis, signedAt, signedByName, startedBy)` |

Uses from other modules: `PatientRegistry.clinicalFacts(tenant, id)` (new in DEV-029: name, number, sex, birth date and whether it is estimated, allergies, merged) and `TokenQueue.lineup(tenant, sessionKey)`, `token(tenant, id)`, `sessionKeyOfToken(tenant, id)` (new: read-only, no permission check, the caller checks its own). DEV-030 adds `identity.StaffNames.of(user)`: the signed-in staff member's display name from the token (`name`, else `preferred_username`, else the user id), stored with each note version so the record shows who signed it even if the account is later renamed.

### 5.15 `formulary` (DEV-031 medicine list)

The rules are in section 9n.

| Class | Kind | What it does |
|---|---|---|
| `Formulary` | public `@Service` | `search(user, branch, q, includeInactive, limit ≤ 200)` (generic, brand or ingredient; names starting with the words first), `get`, `create(user, branch, DrugInput)` and `update(…, id, DrugInput)` (DRUG_MANAGE; `drug-exists`, `drug-changed` for a stale version, `child-range-incomplete`, `child-range-order`; audits `drug.added`, `drug.changed`), `addStarterList(user, branch)` (DRUG_MANAGE; audits `drug.starter_added`), `importStarter(tenant, by)` (no permission check: demo seed and onboarding), `facts(tenant, ids)` → `DrugFacts` for prescriptions, static `label(…)`. Reading needs PRESCRIPTION_WRITE, DRUG_MANAGE, DISPENSE or STOCK_READ |
| `FormularyController` | package-private, tag `drugs` | `GET /api/drugs?q&includeInactive&limit` (`searchDrugs`), `GET /api/drugs/{id}` (`getDrug`), `POST /api/drugs` (201, `@Idempotent`, `addDrug`), `PUT /api/drugs/{id}` (`@Idempotent`, `updateDrug`), `POST /api/drugs/starter` (`@Idempotent`, `addStarterDrugs`) |
| `DrugDtos` | public | `DrugForm {TABLET, CAPSULE, SYRUP, DROPS, INJECTION, INHALER, CREAM, SACHET, OTHER}`, `DoseUnit {TABLET, CAPSULE, ML, MG, DROP, PUFF, SACHET, APPLICATION, UNIT}`, `Route {ORAL, IV, IM, SC, TOPICAL, INHALED, EYE, EAR, NASAL, RECTAL, OTHER}`, `Drug(…, label, version)`, `DrugInput(genericName, brandName, form, strength, doseUnit, mgPerUnit, ingredients, classes, childMgPerKgDayMin/Max, adultMaxMgDay, defaultRoute, active, version)`, `StarterResult(added, alreadyThere)` |
| `DrugFacts` | public record | What checks need; `doseMg(dose)`: the dose in mg of the first ingredient (MG doses as they are; other units × `mgPerUnit`; null without it) |

`src/main/resources/formulary/starter-drugs.json`: 41 common OPD medicines (paracetamol, ibuprofen, amoxicillin and co-amoxiclav, azithromycin, cefixime, ceftriaxone, ciprofloxacin, metronidazole, cotrimoxazole, doxycycline, antihistamines, PPIs, antiemetics, diclofenac, aspirin, metformin, glimepiride, amlodipine, telmisartan, atorvastatin, prednisolone, salbutamol, tramadol, albendazole, ORS, zinc, vitamin D3), with child per-kg ranges only where weight-based dosing is usual and a daily most only where it is well established. **These are AmraCare's defaults, a safety aid: each hospital's doctors and pharmacist must review them before go-live.**

### 5.16 `pharmacy` (DEV-034 item master, DEV-036 stock ledger, DEV-035 purchases, DEV-037 dispensing, DEV-038 returns and counts, DEV-039 reorder and alerts, DEV-055 ward indents)

The rules are in sections 9q, 9r, 9s, 9t, 9u, 9v and 9ao.

| Class | Kind | What it does |
|---|---|---|
| `PackMath` | public, pure | `Pack(name, units)`, `Part(pack, count)`; `toUnits(qty, pack)` (exact), `breakdown(units, packs)` (fewest packs, largest first, then loose), `whole(units, allowLoose, packs)`, `unitPrice(mrp, packUnits)` (MRP ÷ units rounded down to the paisa), `price(units, mrp, packUnits)` (whole MRP packs at MRP, the rest loose; never above MRP) |
| `StockItems` | public `@Service` | `search`, `get`, `byBarcode` (read: STOCK_READ, DISPENSE, STOCK_ADJUST or DRUG_MANAGE), `create` (DRUG_MANAGE; `pack-required`, `medicine-needs-drug`, `drug-not-found`, `stock-item-exists`, `pack-exists`), `update` (`stock-item-changed`, `base-unit-fixed`, `item-kind-fixed`), `addPack`, `updatePack` (`last-pack`, `barcode-exists`), `addBatch` (DRUG_MANAGE or STOCK_ADJUST; `batch-exists`, `batch-expired`), `convert(user, branch, itemId, qty, packId, batchId)` (`bad-quantity`), `addFromMedicines` / `importFromMedicines(tenant, by)` (one item per active medicine with the usual packs, HSN 3004, 5% GST), `locations`, `addLocation`, `updateLocation` (`location-exists`, `location-changed`). Audits `stock.item_added`, `stock.item_changed`, `stock.pack_added`, `stock.pack_changed`, `stock.batch_added`, `stock.items_from_medicines`, `stock.location_added`, `stock.location_changed` |
| `StockController` | package-private, tag `stock` | `GET/POST /api/stock-items`, `GET/PUT /api/stock-items/{id}`, `GET /api/stock-items/by-barcode/{barcode}`, `POST /api/stock-items/from-medicines`, `POST /api/stock-items/{id}/packs`, `PUT /api/stock-packs/{id}`, `POST /api/stock-items/{id}/batches`, `GET /api/stock-items/{id}/convert?qty&packId&batchId`, `GET/POST /api/stock-locations`, `PUT /api/stock-locations/{id}` |
| `StockDtos` | public | `ItemKind {MEDICINE, CONSUMABLE, OTHER}`, `BaseUnit {TABLET, CAPSULE, BOTTLE, VIAL, AMPOULE, TUBE, SACHET, INHALER, PIECE, PAIR, ML}`, `Schedule {NONE, G, H, H1, X}` (API name `DrugSchedule`), `LocationKind {STORE, DISPENSARY, WARD}`, `Pack`, `Batch(…, expiryDate, expiryMonth, mrp, mrpPackId, mrpPackName, unitPrice, expired)`, `StockItem(…, packs smallest first, batches soonest expiry first)`, `StockItemInput`, `PackInput`, `PackUpdate`, `BatchInput(batchNo, expiry "yyyy-MM", mrp "35.00", mrpPackId, manufacturer)`, `Conversion(units, parts, whole, price, unitPrice)`, `Location`, `LocationInput`, `FromMedicinesResult`. Money is sent as rupees with two decimals |

DEV-055 changed the ledger: a movement out of a WARD location calls `ParCheck.check` in its transaction; new package-private `transferItemInternal(tenant, from, to, item, qty, reason, refType, refId, group, by, byName)` (soonest expiry first, unexpired and unrecalled, balance rows locked, the lower location id first; `stock-insufficient` names the store).

`BedsideStock` (public `@Service`, DEV-054, 9an): every method `Propagation.MANDATORY`, for the caller's transaction. `resolve(barcode, itemId, qty)` → `Pick(itemId, itemName, units)` (`consumable-pick`, `barcode-unknown`, `stock-item-not-found`, `stock-item-inactive`, `consumable-only` for medicines), `take(tenant, branch, location, pick, refId, group, by, byName)` → one `Taken` per batch (an ISSUE movement with reference `bedside` through the ledger's `takeInternal`, so every ledger rule holds; the price from the batch MRP with `PackMath.price`; the item's GST rate and HSN), `putBack(…)` (a RETURN movement, reference `bedside-undo`), `usable(branch, location, q)` (non-medicine items with unexpired, unrecalled stock there, at most 50).

`Formulary.allActive(tenant)` (new) lists the medicines switched on, for `importFromMedicines`. DEV-035 added `StockItems.batchFor(tenant, itemId, batchNo, expiryMonth, mrp, mrpPackId, manufacturer, by)` (package-private: the batch for a GRN line, made if new) with `StockItems.PackRow`, and `PackMath.withinMrp(units, charged, mrp, mrpPackUnits)` (EC-27, for dispensing and billing). DEV-037 changed the ledger: `Loc` carries the location `kind`; taking stock out refuses quarantine locations (`location-quarantine`) and recalled batches (`batch-recalled`), and soonest-expiry-first skips recalled batches; a transfer out of quarantine is refused, a transfer into it takes expired or recalled stock; new package-private `recalled(batchId)`, `quarantineInternal`, `writeOffInternal`. `Balance` gained `recalled` and `quarantine`; `LocationKind` gained `QUARANTINE` (made by the system, one per branch, named Quarantine). DEV-038: every movement takes a shared advisory lock on its location (`pg_advisory_xact_lock_shared(hashtextextended(location id, 0))`) and is refused while the location is being counted (`location-counting`), except the count's own adjustments; new package-private `counting`, `lockForCount` (the exclusive side), `countAdjustInternal`, `returnInternal` (kind `RETURN`, settles pending issues).

DEV-036 stock ledger:

| Class | Kind | What it does |
|---|---|---|
| `StockLedger` | public `@Service` | `receive` (STOCK_ADJUST; opening stock), `issue` (DISPENSE or STOCK_ADJUST; one batch, or soonest expiry first), `adjust` (STOCK_ADJUST; signed, reason required; `no-change`), `transfer` (STOCK_ADJUST; `same-location`), `emergencyIssue` (BED_MANAGE or STOCK_ADJUST; what is there now, the rest pending), `balances`, `available` (in stock, not expired, soonest expiry first), `history`, `pending` (read: STOCK_READ, DISPENSE, STOCK_ADJUST or DRUG_MANAGE). Package-private for DEV-035 and DEV-037: `receiveInternal(tenant, loc, batch, qty, unitCostPaise, kind, reason, refType, refId, group, by, byName)` and `takeInternal(…)`, `location(id, branch)`, `batch(id)`. Errors `stock-insufficient` (with what is left), `batch-expired`, `not-whole-packs`, `location-not-found`, `location-inactive`, `location-other-branch`, `batch-not-found`. Audits `stock.received`, `stock.issued`, `stock.adjusted`, `stock.transferred`, `stock.emergency_issue` |
| `LedgerController` | package-private, tag `stock-ledger` | `GET /api/stock/balances?itemId&locationId&includeEmpty` (`listStockBalances`), `GET /api/stock/available?itemId&locationId` (`listAvailableStock`), `GET /api/stock/movements?itemId&limit` (`listStockMovements`), `GET /api/stock/pending?includeSettled` (`listPendingIssues`); `@Idempotent` POSTs `/api/stock/receive` (`receiveStock`), `/issue` (`issueStock`), `/adjust` (`adjustStock`), `/transfer` (`transferStock`), `/emergency-issue` (`emergencyIssue`) |
| `Purchases` | public `@Service` | DEV-035. `suppliers`, `addSupplier`, `updateSupplier` (STOCK_ADJUST or DRUG_MANAGE; `supplier-exists`, `supplier-changed`), `placeOrder`, `cancelOrder` (STOCK_ADJUST; `supplier-inactive`, `order-not-open`, `order-changed`), `orders`, `getOrder`, `receive` (STOCK_ADJUST; the GRN: `invoice-date-future`, `order-not-found`, `order-not-open`, `order-other-supplier`, `order-line-not-found`, `pack-not-found`, `bad-quantity`, `rate-above-mrp`, `total-mismatch`, `invoice-received`, and from `StockItems.batchFor` `batch-expired`, `batch-expiry-differs`, `batch-mrp-differs`), `grns`, `getGrn`, `labels` (HTML, one label per pack, at most 1,000), `cost` (average cost). Read: STOCK_READ, DISPENSE, STOCK_ADJUST or DRUG_MANAGE. Numbers from `NumberSeries` (`PO/…`, `GRN/…`). Audits `purchase.supplier_added`, `purchase.supplier_changed`, `purchase.order_placed`, `purchase.order_cancelled`, `purchase.grn_received` |
| `PurchaseController` | package-private, tag `purchases` | `GET/POST /api/suppliers`, `PUT /api/suppliers/{id}`, `GET/POST /api/purchase-orders`, `GET /api/purchase-orders/{id}`, `POST /api/purchase-orders/{id}/cancel`, `GET/POST /api/grns` (`receiveGoods`), `GET /api/grns/{id}`, `GET /api/grns/{id}/labels` (`text/html`, its own `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'`), `GET /api/stock-items/{id}/cost` |
| `PurchaseDtos` | public | `Supplier`, `SupplierInput` (GSTIN pattern), `OrderStatus {ORDERED, PART_RECEIVED, RECEIVED, CANCELLED}` (API name `PurchaseOrderStatus`), `OrderInput`, `OrderLineInput`, `Order`, `OrderLine(… orderedUnits, receivedUnits)`, `CancelOrder`, `GrnInput(supplierId, orderId?, locationId, invoiceNo, invoiceDate, invoiceTotal?, lines)`, `GrnLineInput(orderLineId?, itemId, packId, qtyPacks, freePacks, rate, discountPct, gstRate, batchNo, expiry, mrp, mrpPackId, manufacturer)`, `Grn(… total, labelCount, lines)`, `GrnLine(… amount, unitCost)`, `ItemCost(itemId, averageUnitCost)` |
| `Dispensing` | public `@Service` | DEV-037 (9t). `queue(user, branch, day)` (prescriptions signed at the branch that day, India time, via `clinical.RxForDispensing`), `forPrescription`, `dispense` (DISPENSE; `rx-changed`, `rx-required`, `rx-line-not-found`, `substitution-reason`, `substitute-differs`, `stock-item-inactive`, and from the ledger `batch-expired`, `batch-recalled`, `location-quarantine`, `stock-insufficient`, `not-whole-packs`), `recent`, `alerts`, `resolveAlert`, `h1Register(user, branch, from, to)` and `h1RegisterPage` (DISPENSE, STOCK_APPROVE or DRUG_MANAGE; `bad-range` over 400 days), `recall` (STOCK_ADJUST; `batch-recalled` when already), `quarantineExpired`, `requestWriteOff` (STOCK_ADJUST), `decide` (STOCK_APPROVE, not the requester: `approver-same-person`; `write-off-decided`), `writeOffs`. `@ApplicationModuleListener onSigned(PrescriptionSigned)`: a revision after something was dispensed for an older version inserts a `dispense_alert`. Static `suggest(item, unit, loose, smallestPack)`: the course in base units. Numbers `DSP/…` (`NumberSeries.ensure`). Audits `pharmacy.dispensed`, `pharmacy.alert_checked`, `stock.batch_recalled`, `stock.expired_quarantined`, `stock.write_off_requested`, `stock.write_off_approved`, `stock.write_off_rejected` |
| `DispenseController` | package-private, tag `dispensing` | `GET /api/dispense-queue?day`, `GET /api/dispense-queue/{prescriptionId}`, `POST /api/dispensations` (`dispense`), `GET /api/dispensations?prescriptionId`, `GET /api/dispense-alerts`, `POST /api/dispense-alerts/{id}/resolve` (204), `GET /api/h1-register?from&to`, `GET /api/h1-register/print?from&to` (`text/html`, strict CSP), `POST /api/stock-batches/{id}/recall`, `POST /api/stock/quarantine-expired`, `GET/POST /api/write-offs`, `POST /api/write-offs/{id}/decide` |
| `DispenseDtos` | public | `RxToDispense(… dispensedVersion, changedAfterDispensing, lines)`, `RxLine(… stockItemId, baseUnit, allowLoose, suggestedQty, dispensedQty)`, `DispenseInput(prescriptionId?, version?, locationId, lines)`, `DispenseLineInput(rxLine?, itemId, batchId?, qty, substitutionReason?)`, `Dispensation`, `DispensedLine(… parts, price, substitutedFor, substitutionReason)`, `Alert`, `ResolveAlert`, `H1Row`, `RecallInput`, `QuarantineResult(batches, units)`, `WriteOffStatus {PENDING, APPROVED, REJECTED}`, `WriteOffInput`, `WriteOffDecision(approve, note)`, `WriteOff` |
| `Returns` | public `@Service` | DEV-038 (9u). `setting` (DISPENSE or SETTINGS_MANAGE), `setSetting` (SETTINGS_MANAGE; audits `pharmacy.setting_changed`), `returnable(user, branch, idOrNumber)` (DISPENSE; `dispensation-not-found`), `giveBack` (DISPENSE; per-dispensing advisory lock; `return-window-passed`, `return-line-not-found`, `return-too-many`, `not-sealed`, `return-batch-unusable`, `location-quarantine`; credit note number `CN/…`; audits `pharmacy.returned`), `returns`, `creditNotePage` (HTML). Default window 7 days. DEV-039: `PharmacySetting` gained `expiryAlertDays` (7–365, 90 when left out; `expiryAlertDays(tenant)` package-private) |
| `StockCounts` | public `@Service` | DEV-038 (9u). `start` (STOCK_ADJUST; takes the location's exclusive advisory lock; `count-open`), `record` (`count-not-open`, `count-line-not-found`), `submit` (`count-incomplete`, `count-changed`), `decide` (STOCK_APPROVE, not the starter: `approver-same-person`; `count-not-submitted`), `cancel`, `counts`, `get` (read: STOCK_ADJUST or STOCK_APPROVE). Expected units are hidden while a count is open. Audits `stock.count_started`, `stock.count_submitted`, `stock.count_approved`, `stock.count_rejected`, `stock.count_cancelled` |
| `ReturnCountController` | package-private, tag `returns-counts` | `GET/PUT /api/pharmacy-setting`, `GET /api/dispense-returns/returnable?ref`, `POST /api/dispense-returns` (`returnMedicines`), `GET /api/dispense-returns?dispensationId`, `GET /api/dispense-returns/{id}/credit-note` (HTML, strict CSP), `GET/POST /api/stock-counts`, `GET /api/stock-counts/{id}`, `PUT /api/stock-counts/{id}/entries`, `POST /api/stock-counts/{id}/submit`, `/decide`, `/cancel` |
| `ReturnCountDtos` | public | `PharmacySetting(returnWindowDays)`, `Returnable(… lastReturnDay, withinWindow, lines)`, `ReturnableLine(… qty, returned, price, sealedPackUnits, sealedPackName, restockable)`, `ReturnInput`, `ReturnLineInput`, `CreditNote`, `ReturnedLine`, `CountStatus {OPEN, SUBMITTED, APPROVED, REJECTED, CANCELLED}` (API name `StockCountStatus`), `StockCount`, `CountLine(… expected, counted, difference)`, `StartCount`, `CountEntry(lineId or batchId, counted)`, `CountEntries`, `CountVersion`, `CountDecision` |
| `Reordering` | public `@Service` | DEV-039 (9v). `setLevel(user, branch, itemId, LevelInput)` (STOCK_ADJUST; `target-below-min`, `pack-not-found`; audits `stock.reorder_level_set`), `levels`, `reorderList` (groups by the supplier of the item's last GRN at the branch), `alerts` (read: STOCK_READ, DISPENSE, STOCK_ADJUST or DRUG_MANAGE). Usable stock: balances outside quarantine, not expired, not recalled |
| `ReorderController` | package-private, tag `reorder` | `GET /api/stock/reorder-levels`, `PUT /api/stock-items/{id}/reorder-level`, `GET /api/stock/reorder-list`, `GET /api/stock/alerts` |
| `ReorderDtos` | public | `LevelInput(minUnits, targetUnits, orderPackId)`, `Level`, `ReorderLine(… onHand, orderPacks, used30Days, lastRate)`, `ReorderGroup(supplierId, supplierName, supplierPhone, lines)`, `LowStock`, `ExpiryAlert(… daysLeft)`, `Alerts(expiryAlertDays, lowStock, expiring, expired)` |
| `LedgerDtos` | public | `Kind {RECEIPT, ISSUE, DISPENSE, RETURN, ADJUSTMENT, TRANSFER_OUT, TRANSFER_IN, WRITE_OFF, PENDING_SETTLED}` (API name `StockMovementKind`), `ReceiveStock(locationId, batchId, qty, unitCost "4.25" rupees up to 4 decimals, reason)`, `IssueStock(locationId, itemId, batchId?, qty, reason?)`, `AdjustStock(locationId, batchId, delta, reason)`, `TransferStock(fromLocationId, toLocationId, batchId, qty, reason?)`, `EmergencyIssue(locationId, itemId, qty, reason, patientId?)`, `Movement`, `StockResult(groupId, movements, pendingQty, pendingId)`, `Balance(… qty, parts, mrp, unitPrice, expired)`, `Pending`. Quantities are base units |
| `ParCheck` | package-private `@Component` | DEV-055 (9ao). `check(tenant, loc, item, by, byName)`, called by the ledger in the same transaction for every movement out of a WARD location: below the item's active par minimum (usable stock: unexpired, not recalled), the item goes on the open indent from that store to its supplier for `par − usable` (rounded up to whole smallest packs when the item is not split), raising a line that asks for less, never lowering one. `openIndent` (one open per ward store and supplier, numbered from series `indent`, prefix `IND`, made on first use; lines are added under a shared lock, and a movement skips an indent being issued, which re-checks the store at its end), `usable`, `wholePacks`. Audit `stock.indent_raised`, `stock.indent_line_auto` (system, job `par-levels`) |
| `Indents` | public `@Service` | DEV-055 (9ao). `pars` (read: STOCK_READ, BED_MANAGE, STOCK_ADJUST or DRUG_MANAGE; with usable stock and `below`), `setPar` (STOCK_ADJUST or DRUG_MANAGE; `par-not-ward`, `same-location`, `location-quarantine`, `par-below-min`, `par-changed`; checks at once), `list(status)` (OPEN by default, newest first, at most 100), `get`, `request` (BED_MANAGE or STOCK_ADJUST; the supplier from the par level or given: `supply-needed`; adds to the line), `issue` (STOCK_ADJUST; per line at most what was asked `issue-too-many`, at least one unit in all `indent-nothing`; each item moved with `StockLedger.transferItemInternal`, reference `indent`; the indent ISSUED; then every par of the store checked again), `cancel` (STOCK_ADJUST, a note). `indent-not-found`, `indent-not-open`. Audit `stock.par_set`, `stock.indent_requested`, `stock.indent_issued`, `stock.indent_cancelled` |
| `IndentController` | package-private, tag `indents` | `GET/PUT /api/par-levels` (`listParLevels`, `setParLevel`), `GET /api/indents?status` (`listIndents`), `GET /api/indents/{id}`, `POST /api/indents/requests` (`requestIndent`), `POST /api/indents/{id}/issue` (`issueIndent`), `POST /api/indents/{id}/cancel` (`cancelIndent`) |
| `IndentDtos` | public | `Status` (`IndentStatus`: OPEN, ISSUED, CANCELLED), `ParInput`, `Par` (`ParLevel`), `Request` (`IndentRequest`), `IssueLine`, `Issue`, `Cancel`, `Line` (`IndentLine`: asked, issued, on the ward now, available at the supplier), `Indent` |

### 5.17 `billing` (DEV-040 charge master and OPD bills, DEV-041 payments)

The rules are in section 9w. `billing` uses `pharmacy` (`DispensedForBilling`), `patient` (`PatientRegistry.clinicalFacts`), `numbering` and
`tenancy` (`Facilities.header`); nothing uses `billing` except through its event.

| Class | Kind | What it does |
|---|---|---|
| `BillMath` | public, pure | `amount(qty, unitPrice, discount)`, `line(amount, rate)` → `Line(amount, taxable, cgst, sgst, rate)` (taxable = amount × 100 ÷ (100 + rate) half-up; CGST = half the GST rounded up; SGST the rest), `roundOff(total)` (half-up to the rupee, −49 to +50 paise), `totals(lines)` → `Totals(total, roundOff, payable, summary per rate)` | `payerShare(payable, patientOnly, approved)` (DEV-060): the payable less patient-only lines, down to the rupee, at most the approved amount.
| `ChargeMaster` | public `@Service` | `search` (BILL_CREATE or SETTINGS_MANAGE), `create`, `update` (SETTINGS_MANAGE; `charge-exists`, `charge-code-fixed`, `charge-changed`), `addStarter`, `importStarter(tenant, by)` (seed and onboarding: 10 starter charges, codes `OPD-CONSULT`, `OPD-FOLLOWUP`, `PROC-DRESSING`, `PROC-INJECTION`, `PROC-ECG`, `LAB-CBC`, `LAB-RBS`, `OTH-CERT`, `OTH-COPY` (GST 18%), `OTH-FILE` (GST 12%)). Audits `billing.charge_added`, `billing.charge_changed`, `billing.starter_added` |
| `Bills` | public `@Service` | `create` (BILL_CREATE; a draft for a patient), `addCharge` (a discount needs BILL_DISCOUNT; `discount-too-big`, `charge-inactive`), `unbilled(patientId)`, `addDispensed` (`dispensed-not-found`, `already-billed`), `removeLine`, `finalise` (`bill-empty`; number from `NumberSeries` series `bill`, default prefix `B`; publishes `BillFinalised`), `cancel` (BILL_CANCEL, final bills only: `bill-not-final`), `get`, `list` (read: BILL_CREATE, PAYMENT_COLLECT or BILL_CANCEL), `page` (HTML). Drafts change only with the version read (`bill-changed`, `bill-not-draft`). Audits `billing.discount_given`, `billing.bill_finalised`, `billing.bill_cancelled` | DEV-060 (9at): `forStay`, `ipdDraft` (one bill per stay not cancelled, `bill.admission_id`; IPD lines refreshed only when they differ; lines added by hand stay), `setPatientOnly` (drafts), `payerShareNow`, `finaliseIpd` (the screen's share must match, `split-changed`; numbers the bill, writes `bill_payer_share` once, then spends the patient's balance on the patient's share under the balance lock; audit `billing.payer_share`, `billing.balance_settled`). The ordinary `finalise` refuses a stay's bill (`ipd-final-bill`). The printed bill shows the payer's and the patient's shares. DEV-073: `moveToPatient(tenant, bill, claimEvent, paise, by)` (called by `claims.ClaimTracker`) writes a `bill_payer_shortfall` row, never more in all than the payer's share (`shortfall-too-much`).
| `BillingController` | package-private, tag `billing` | `GET/POST /api/charge-items`, `PUT /api/charge-items/{id}`, `POST /api/charge-items/starter`, `GET/POST /api/bills`, `GET /api/bills/{id}`, `POST /api/bills/{id}/charges`, `GET /api/bills/unbilled-medicines?patientId`, `POST /api/bills/{id}/medicines`, `POST /api/bills/{id}/lines/{lineId}/remove`, `POST /api/bills/{id}/finalise`, `POST /api/bills/{id}/cancel`, `GET /api/bills/{id}/print` (HTML, strict CSP) |
| `BillingDtos` | public | `Kind`, `TaxCategory {EXEMPT, GST_5, GST_12, GST_18}` (in the API as `ChargeItemKind`, `ChargeItemTaxCategory`), `ChargeItem`, `ChargeInput`, `StarterResult`, `Status {DRAFT, FINAL, CANCELLED}`, `Source {CHARGE, DISPENSE}`, `Bill(… lines, taxSummary, total, roundOff, payable, version)`, `BillLine(… amount, taxRate, taxable, cgst, sgst)`, `TaxRow`, `NewBill`, `AddCharge`, `AddDispensed`, `RemoveLine`, `Finalise`, `CancelBill`, `Unbilled` |
| `BillMoneyChanged` | public event | DEV-075: `(tenantId, facilityId, billId)`, published by `Allocations` for every allocation row on a bill and by `claims.ClaimTracker.settle`, inside the transaction; `payout.Payouts` listens synchronously |
| `BillEarnings` | public `@Service`, `MANDATORY` | DEV-075: what payouts read of a bill: `head` (facility, number, status, payable, finalised at), `doctorLines` (lines naming a doctor, with the charge's kind, qty and the amount before GST), `patientPaid` (`Allocations.onBill`) |
| `BillFinalised` | public event | `(tenantId, facilityId, billId, number, patientId, payablePaise)`; for reports and the patient's app later (payments read the bill directly) |
| `Payments` | public `@Service` (DEV-041, 9x) | `account(bill)` (paid, due, to refund, the UPI payment waiting, payments and refunds; read with PAYMENT_COLLECT, BILL_CREATE or BILL_CANCEL), `cash`, `card` (PAYMENT_COLLECT; `card-reference-needed`), `startUpi` (an order at the gateway; the payment waits PENDING with no number), `checkUpi` (asks the gateway now), `cancelUpi` (asks the gateway first; comes back PAID if it was paid), `useCreditNote` (min(left on the note, due); `credit-note-used`, `credit-note-other-patient`), `creditNotes(patient)`, `refundBill` and `refundCreditNote` (BILL_CANCEL, cash; `refund-too-big`), `webhook(timestamp, raw body, signature, json)` (false when the signature is wrong), `apply(tenant, payment, gateway status, via)` (forward only; used by the webhook, the check and the job), `get`, `receipt` (HTML). Every collection locks the bill row and refuses `bill-not-final`, `upi-pending`, `more-than-due`, `bad-amount`. Receipt numbers from series `receipt` (prefix `R`), refunds from `refund` (prefix `RF`), set up on first use. Audits `billing.payment_received`, `billing.upi_started`, `billing.upi_cancelled`, `billing.upi_paid` (system), `billing.refunded`; publishes `PaymentReceived` |
| `PaymentController` | package-private, tag `payments` | `GET /api/bills/{id}/account`, `POST /api/bills/{id}/payments/cash`, `/card`, `/upi`, `/credit-note`, `POST /api/payments/{id}/check`, `/cancel`, `GET /api/payments/{id}/receipt` (HTML, strict CSP), `GET /api/patients/{patientId}/credit-notes`, `POST /api/bills/{id}/refunds`, `POST /api/credit-notes/{id}/refund`, `POST /api/payments/{id}/fake-pay` (pretend gateway only, else `not-available`), `POST /api/webhooks/payments` (no login; 401 on a wrong signature, 200 otherwise, also for orders that are not ours) |
| `PaymentGateway` | package-private interface | `name()`, `createUpiOrder(orderId, paise, customerId, phone, name)` → `UpiOrder(gatewayOrderId, qrImage, upiLink)`, `status(orderId)` → `Status(PENDING | PAID | FAILED, gatewayPaymentId, paidPaise, failure)`, `cancel(orderId)` (best effort), `verify(timestamp, rawBody, signature)` |
| `FakePaymentGateway` | public `@Component`, default (`amracare.payments.provider=fake`) | Orders in memory; `pay(orderId)` (payment id `FAKEPAY-<order>`), `fail`; webhooks signed like Cashfree's with `SECRET`; static `sign(ts, body, secret)` = Base64(HMAC-SHA256(ts + body)) |
| `CashfreeGateway` | package-private, `provider=cashfree` | Cashfree PG API `2025-01-01` with headers `x-client-id`, `x-client-secret`, `x-api-version`: `POST /orders` (amount, INR, customer phone without +91, `notify_url`, expiry 20 minutes), `POST /orders/sessions` with `upi.channel=qrcode` → the QR; status from `GET /orders/{id}/payments` (any `SUCCESS` → PAID) then `GET /orders/{id}` (`EXPIRED` or `TERMINATED` → FAILED; a 404 or anything else → PENDING); `PATCH /orders/{id}` `TERMINATED` to cancel; webhook signature with the secret key. Refuses to start without base URL, app id and secret key |
| `PaymentStatusJob` | package-private `@Scheduled` | Every `amracare.payments.check-every` (30 s): open `payment_ref` rows older than `poll-after` (1 minute) and younger than 2 days, at most 200, each not checked in the last 30 s, asked about in its own transaction |
| `PaymentProperties`, `PaymentConfig` | package-private | `amracare.payments.*` (section 6) |
| `PaymentDtos` | public | `Method {CASH, CARD, UPI, CREDIT_NOTE}` (`PaymentMethod`), `Status {PENDING, PAID, FAILED}` (`PaymentStatus`), `Payment(… number, gatewayOrderId, gateway, paidAt, failureReason)`, `Refund`, `Account`, `CashOrCard(amount, cardReference)`, `UpiStart`, `UpiPayment(payment, qrImage, upiLink)`, `UseCreditNote`, `RefundInput(amount, reason)`, `CreditNoteBalance(… credit, remaining)`, `CancelUpi(reason)` |
| `PatientMoney` | public `@Service`, `MANDATORY` read-only (DEV-057, 9aq) | For the in-patient running bill: `balance(branch, patient)` (as `Allocations.balance`) and `advancesSince(branch, patient, since)` (paid advances, oldest first). Reads only; deposits are taken as advances through `Payments` | `dueOnBill(bill, payable)` (DEV-060).
| `Allocations` | package-private `@Component`, `MANDATORY` transactions (DEV-042, 9y) | The allocation ledger: `lockPatient(branch, patient)` (advisory lock; always before the bill row), `balance(branch, patient)` (paid payments less allocations), `onBill(bill)`, `net(bill, payable)` (payable less approved credit notes), `unallocated(payment)`, `toBill(…)`, `fromBalance(…, Target bill/refund/request, most)` (oldest payment first), `releaseBill(…)` and `releaseRequest(…)` (newest first, negative rows) | `net` also takes off the payer's share (DEV-060), so what is due, credit-note room and refunds count only the patient's part. DEV-073: `net` also adds back each `bill_payer_shortfall` (what a claim moved to the patient), so the patient's due on the same final bill grows while the bill is unchanged.
| `CreditNotes` | public `@Service` (DEV-042, EC-40, EC-43) | `request(bill, amount, reason)` (BILL_CREATE or BILL_DISCOUNT; final bills; at most the net less credit notes waiting; `credit-too-big`), `approve` / `reject` (BILL_DISCOUNT, not the person who asked: `approver-same-person`; `credit-note-decided`), `waiting(branch)`, `forBill`, `print` (A5 page with GST by rate), `cancelBill(…)` (used by `Bills.cancel`). Approving gives a gap-free number from series `bill-credit-note` (prefix `BCN`), shares the amount over the bill's GST rates (`BillMath.creditSplit`; up to 50 paise as round-off) and moves money paid beyond the new net to the balance. Audits `billing.credit_note_requested`, `_approved`, `_rejected` |
| `Refunds` | public `@Service` (DEV-042, EC-42) | `settings` / `saveSettings` (the branch's cash refund limit, default ₹5,000; SETTINGS_MANAGE to change), `cash(patient, amount, reason, bill?)` (BILL_CANCEL; at most the balance (`refund-too-big`) and the limit (`refund-needs-transfer`); refused while a UPI payment of the patient waits), `request(patient, amount, reason, account holder, account number, IFSC, bill?)` (holds the money at once), `approve` / `reject` (BILL_CANCEL, not the person who asked; a rejection frees the money), `transferred(request, bank reference)` (writes the numbered BANK_TRANSFER refund), `requests(status)`, `forPatient`, `voucher(refund)` (A6 page with signature lines). Audits `billing.refunded`, `billing.refund_requested`, `_approved`, `_rejected` |
| `AccountController` | package-private, tag `accounts` | `GET /api/patients/{id}/account`, `POST /api/patients/{id}/advances/cash`, `/card`, `/upi`, `POST /api/patients/{id}/settle`, `POST /api/bills/{id}/payments/balance`, `POST /api/bills/{id}/credit-notes`, `GET /api/bill-credit-notes`, `POST /api/bill-credit-notes/{id}/approve`, `/reject`, `GET /api/bill-credit-notes/{id}/print`, `POST /api/patients/{id}/refunds`, `POST /api/patients/{id}/refund-requests`, `GET /api/refund-requests?status=` (OPEN by default), `POST /api/refund-requests/{id}/approve`, `/reject`, `/transferred`, `GET /api/refunds/{id}/voucher`, `GET` and `PUT /api/billing/settings` |
| `AccountDtos` | public | `PatientAccount(balance, cashRefundLimit, openBills, due, pendingUpi, payments, refunds, refundRequests)`, `OpenBill`, `Settled`, `UseBalance(amount?)`, `BillCreditNote(… kind DISCOUNT/CANCEL, number, status, canDecide)`, `CreditNoteRequest`, `Decision(note)`, `RefundRequest(… accountName, accountNumber, ifsc, status, refundNumber, bankReference, canDecide)`, `RefundRequestInput`, `Transferred(bankReference)`, `CashRefund(amount, reason, billId?)`, `BillingSettings(cashRefundLimit)`; enums `BillCreditNoteKind`, `ApprovalStatus` |
| `PaymentReceived` | public event | `(tenantId, facilityId, billId, paymentId, receiptNumber, amountPaise, method)` |

`pharmacy.DispensedForBilling` (public `@Service`, DEV-040): `forPatient(tenant, facility, patientId, since)` lists the patient's dispensed lines at the branch, net of returns (units and price less credit notes), with the item's GST rate and HSN code. DEV-041 added `creditNote(tenant, id)` and `creditNotes(tenant, facility, patientId)` → `CreditNote(id, number, facilityId, patientId, creditPaise, returnedAt)`.

### 5.19 `devices` (DEV-046 registration, revocation and remote wipe)

| Class | Kind | Details |
|---|---|---|
| `Devices` | public `@Service` | `HEADER = "X-Device"`. `check(user, header)` (every staff request: a removed device → 403 `device-revoked`, a wrong or other hospital's credential → `device-unknown`, no device while the hospital requires one → `device-not-registered`; marks last use at most once a minute), `me(user, header)` → `ThisDevice(state NONE/UNKNOWN/ACTIVE/REVOKED, wipe)`, `wiped(user, header)`, `register(user, code, userAgent)` (any staff at the code's branch; `device-code-wrong`, `-used`, `-expired`, `-other-branch`), `createCode(name, kind)` (DEVICE_MANAGE; 8 letters and digits without 0/O/1/I/L, shown as `ABCD-EFGH`, 10 minutes), `list`, `revoke(id, reason)` (`device-not-active`), `settings` / `saveSettings(required)`. Codes and secrets are stored only as SHA-256; the secret is 32 random bytes, compared in constant time. Audits `device.code_created`, `device.registered`, `device.revoked`, `device.wiped`, `device.setting_changed` |
| `DeviceCheck` | package-private `HandlerInterceptor` | Runs `Devices.check` on `/api/**` for staff logins; skips patients' and anonymous requests, `/api/me` and `/api/devices/**` |
| `DeviceController` | package-private, tag `devices` | `GET /api/devices/me`, `POST /api/devices/me/wiped`, `POST /api/devices/register`, `POST /api/devices/codes`, `GET /api/devices`, `POST /api/devices/{id}/revoke`, `GET` and `PUT /api/devices/settings` |
| `DeviceDtos` | public | `CodeRequest(name, kind)`, `NewCode(code, expiresAt, name, kind)`, `Register(code, userAgent)`, `Registered(deviceId, credential, name, kind, facilityId)` (the credential `<device id>.<secret>` is shown once), `ThisDevice`, `Device`, `Revoke(reason)`, `DeviceSettings(required)`; enums `DeviceKind` (COUNTER, TABLET, PHONE, OTHER), `DeviceState` |

DEV-043 adds to `Devices`: each device gets a `number` (1–1295) when registered, shown as a two-character base-36
`seriesCode` (`code(7)` → `07`) in `Registered` and `ThisDevice`; `lockActive(user, header)` (MANDATORY transaction,
locks the device row, 403 `device-unknown` or `device-revoked`) returns `DeviceRef(id, facilityId, name, code, lastSeq)`;
`advance(deviceId, seq)` moves `last_seq`. More than 1295 devices in one hospital → `devices-full`.

### 5.20 `sync` (DEV-043 offline counters)

| Class | Kind | Details |
|---|---|---|
| `Sync` | public `@Service` | `state(user, header)` → `SyncState(deviceId, seriesCode, lastSeq, financialYear, lastBill, lastReceipt)` (the last numbers of the device's own series, so a counter starts offline from the right number). `apply(user, workingBranch, header, SyncRequest)`: sorts commands by `seq` and applies each in its own transaction under the device lock: a command already stored by `commandId` returns its stored result (resending is safe); `seq ≤ lastSeq` → REJECTED `seq-used` (not stored); a gap → WAITING; a device of another branch → 403 `device-other-branch`. Applied and rejected commands are stored in `sync_command` and use up their `seq`; a missing permission (`Access.Denied`, `Refused`) → STOPPED and the `seq` is kept, so the counter can try again after the right person signs in. The loop stops at the first WAITING or STOPPED. `conflicts(user, branch)` and `resolve(user, branch, id, Resolve)` need `PATIENT_MERGE` |
| `SyncController` | package-private, tag `sync` | `POST /api/sync`, `GET /api/sync/state`, `GET /api/sync/conflicts`, `POST /api/sync/conflicts/{id}/resolve` |
| `SyncDtos` | public | `SyncRequest(commands)`; `Command(commandId, seq, type, doneAt, doneByName, patient, change, checkin, bill)`; types `PATIENT_REGISTER` (`patientId` made on the device, name, sex, age or birth date, phone, locality, language), `PATIENT_UPDATE` (`patientId`, `changes: {field: {from, to}}`), `QUEUE_CHECKIN` (`patientId`, `sessionKey`, doctor), `BILL_CASH` (`billId`, `patientId`, `billNumber`, `receiptNumber`, lines with the price charged and tax rate, `cash`); `Result(commandId, seq, status, errorCode, error, patientNumber, tokenNumber, billNumber, receiptNumber, conflicts)`; `SyncResponse(results, lastSeq)`; `Conflict`; `Resolve(choice KEEP / USE_DEVICE / NOTED)` |

Used from other modules: `PatientRegistry.registerAs(user, facility, NewPatient, presetId)` (the device's id is kept),
`TokenQueue.issueAt(user, NewToken, arrivedAt)` (the token is ordered by when the patient arrived, never later than
now), `Bills.recordOffline(...)` and `Payments.recordOfflineCash(...)` (the bill and receipt are written final with the
device's number; `offline-number-mismatch` if it is not the next in the device's series), `NumberSeries.current(...)`.

### 5.21 `reporting` (DEV-044 owner dashboard, DEV-062 reports on the replica)

Reads only its own summary tables; owns no business data and calls no other module's services (apart from
`tenancy.Facilities` for branch names).

| Class | Kind | Details |
|---|---|---|
| `Dashboard` | public `@Service` | `view(user, workingBranch, allBranches, from, to)`: `REPORTS_VIEW` at the working branch; with `allBranches`, every branch of the person's where they have `REPORTS_VIEW`. Default the last 30 days; at most 366 (`dashboard-too-long`), start not after end (`dashboard-dates`). Sums `dash_day` for the period and for the same number of days before it, lists every day (zeros where nothing happened), sums `dash_doctor_day` by doctor and `dash_now` for the branches. A hospital never refreshed is built in full before the first answer. `refreshNow(user, branch)`: recomputes the recent days unless done in the last 30 seconds. DEV-062: the figures are read through `ReportsDatabase` |
| `DashboardRefresher` | package-private `@Scheduled` | Every `amracare.dashboard.refresh-every` (default `PT5M`): for each hospital in `dash_tenant` (never-refreshed first), in its own transaction and tenant scope, under `pg_try_advisory_xact_lock(hashtext('dashboard:' || tenant))` (another server already at it → skipped): recomputes `dash_day` and `dash_doctor_day` for the last `amracare.dashboard.recheck-days` (default 3) Indian days, or from the hospital's first activity if never refreshed, then `dash_now`, then stamps `dash_tenant.refreshed_at` and `refresh_ms`. Each figure is one grouped query over its source table, upserted with `ON CONFLICT … DO UPDATE` |
| `ReportsDatabase` | package-private `@Component` | DEV-062 (9au). `read(work)`: one read-only transaction on the replica (`amracare.reports.db-url`) unless it is more than `MAX_LAG` (5 minutes) behind or cannot be reached, then on the primary, resting the replica for `REST` (1 minute); `lastSource()`, `hasReplica()` for tests |
| `DashboardController` | package-private, tag `dashboard` | `GET /api/dashboard?from&to&allBranches`, `POST /api/dashboard/refresh` |
| `DashboardDtos` | public | `DashboardView(from, to, branches, refreshedAt, totals, previous, days, doctors, standing)`; `DashFigures(newPatients, tokens, seen, noShow, consultations, bills, billed, pharmacy, discounts, cancelled, netBilled, cash, upi, card, collected, refunds, netCollected)` (money as rupee text); `DashDay(date, figures)`; `DashDoctor(doctorId, name, tokens, seen, noShow)`; `DashStanding(dues, duesBills, advances)`; `DashBranch`; `DashRefreshed(refreshedAt)` |


### 5.22 `privacy` (DEV-045 DPDP)

| Class | Kind | Details |
|---|---|---|
| `Privacy` | public `@Service` | Settings (`PRIVACY_MANAGE`): `settings`, `saveSettings`. Notice: `notice` (published version, or AmraCare's template filled with the settings), `publish` (all three languages, no `{…}` left: `notice-placeholders`; settings first: `privacy-settings-missing`; versions numbered under an advisory lock), `noticePage(lang)` (`PATIENT_READ`). A patient's privacy (`PATIENT_READ`): `patient` → `PatientPrivacy` (consent state per purpose, the ledger, requests, whether the current notice was given). Consent (`PATIENT_REGISTER`): `recordConsent` (CARE for the current notice, OFFERS only if `offers`), `changeConsent` (MESSAGES or OFFERS; CARE → `care-consent`). Requests: `newRequest` (`PATIENT_REGISTER` or `PRIVACY_MANAGE`; due in 90 days), `requests`, `decide` (`PRIVACY_MANAGE`; locks the row; once only: `request-decided`; never without an identity check: `identity-not-checked`; erasure done → `erase`), `summaryPage` (the answer to an access request). Patient app (verified phone): `appPrivacy`, `appConsent`, `appRequest` |
| `PrivacyController` | package-private, tag `privacy` | `GET/PUT /api/privacy/settings`, `GET/POST /api/privacy/notice`, `GET /api/privacy/notice/{lang}/page`, `GET /api/patients/{id}/privacy`, `POST /api/patients/{id}/privacy/consent`, `POST /api/patients/{id}/privacy/consents`, `POST /api/patients/{id}/privacy/requests`, `GET /api/privacy/requests`, `POST /api/privacy/requests/{id}/decide`, `GET /api/privacy/requests/{id}/summary` |
| `PatientPrivacyController` | package-private, tag `patient-privacy` | `GET /api/patient/privacy`, `POST /api/patient/privacy/{patientId}/consents`, `POST /api/patient/privacy/{patientId}/requests` (patient tokens only; the phone from the verified token) |
| `NoticeTemplate` | package-private | AmraCare's starting notice in English, Marathi and Hindi with `{hospital}` `{officer}` `{phone}` `{email}` `{website}` `{recordYears}` `{billYears}` `{processors}` |
| `Pages` | package-private | The printable notice and access summary; every value escaped; served with `default-src 'none'` |
| `PrivacyDtos` | public | `PrivacySettings`, `PrivacyNotice`, `PublishNotice`, `ConsentState`, `ConsentEvent`, `RecordConsent`, `ChangeConsent`, `NewDataRequest`, `DecideRequest`, `DataRequest` (with `dueOn` and `daysLeft`), `PatientPrivacy`, `AppPrivacy`, `AppConsent`, `AppRequest` |

Used from other modules: `PatientRecords.tenantOf(verifiedPhone, patientId)` (the hospital of a record the phone may
open, by the same rules as `forVerifiedPhone`); `notification.Delivery.consentBlocks` reads `consent_event` so a
withdrawn purpose stops messages at the moment of sending. New permission `PRIVACY_MANAGE` (admins, owners).

### 5.23 `supportaccess` (DEV-048 support console)

| Class | Kind | Details |
|---|---|---|
| `Support` | public `@Service` | 9ae. Owner (`SUPPORT_GRANT`): `grants`, `create` (reason, scope SYSTEM or PATIENTS, 1/4/8/24/72 hours; one open at a time: `support-grant-active`; a 12-character code from an alphabet without 0/O/1/I, shown once, SHA-256 kept; audited `support.access_granted`), `revoke` (`support.access_ended`), `activity` (the grant's `support:*` audit rows). Engineer (`Access.requirePlatform(OPS_MANAGE)`; `app.support_engineer` set only from that verified token): `claim` (sets `app.support_code`, finds the one grant, binds it to the engineer; wrong `support-code-wrong`, ended `support-ended`, someone else's `support-code-used`), `sessions` (open grants across hospitals), and the read-only views `overview`, `messages`, `activity`, `patients` (PATIENTS scope only: `support-scope`; ≥ 3 characters; at most 20; demographics only). Each view first checks the grant is the engineer's and open (`support-not-yours`, `support-ended`), works inside that hospital's scope, stamps `last_used_at`, and writes `support.viewed_<view>` with `{grant}` (and the words searched) into the hospital's audit log via `AuditLog.recordSupport` |
| `SupportController` | package-private, tag `support` | Owner: `GET/POST /api/support/grants`, `POST /api/support/grants/{id}/revoke`, `GET /api/support/grants/{id}/activity`. Support: `POST /api/support/console/claim`, `GET /api/support/console/sessions`, `GET /api/support/console/{grantId}/overview`, `…/messages`, `…/activity`, `…/patients?q=` |
| `SupportDtos` | public | `SupportScope`, `NewSupportGrant`, `SupportGrant` (with `state` ACTIVE, ENDED or REVOKED), `SupportGrantCreated`, `SupportActivity`, `SupportClaim`, `SupportSession`, `SupportCount`, `SupportOverview`, `SupportFailedMessage`, `SupportMessages`, `SupportAuditLine`, `SupportPatient` |

`AuditLog.recordSupport(tenant, engineer, action, …)` writes a row with actor `support:<engineer>` and role
`platform-ops`. New permission `SUPPORT_GRANT` (owners only). The module is called `supportaccess` because the test
helpers already live in `in.amracare.support`.

### 5.24 `dataexport` (DEV-049 bulk export)

| Class | Kind | Details |
|---|---|---|
| `Exports` | public `@Service` | 9af. All `DATA_EXPORT` (owners only). `settings`, `saveSettings` (alert name, mobile, language; a changed mobile sends `security.export_alert_changed` to the old and the new number; audited `data_export.alert_set`). `list` (last 50). `create` (reason 10–300 after squeezing spaces: `export-reason`; a branch the owner works at: `export-branch`; alert mobile set: `export-alert-missing`; at most 3 in the 24 hours before now: `export-limit`, counted under the settings row lock; an 8-character reference; queues `security.bulk_export` to the alert mobile in the same transaction; audited `data_export.requested` with the reason). `download` (row-locked; the asker only: `export-not-yours`; once: `export-downloaded`; within 15 minutes: `export-expired`; builds the CSV, stores its SHA-256 and row count, audited `data_export.downloaded`). Static helpers `cell` (CSV-injection guard), `line`, `what`, `newRef`, `sha256` |
| `ExportController` | package-private, tag `exports` | `GET/PUT /api/exports/settings`, `GET/POST /api/exports`, `GET /api/exports/{id}/file` (`text/csv; charset=utf-8`, `Content-Disposition: attachment; filename=amracare-patients-<ref>.csv`, `X-Export-Ref`, `no-store`) |
| `ExportDtos` | public | `ExportKind` (PATIENTS), `ExportLang`, `ExportState` (READY, DOWNLOADED, EXPIRED), `ExportSettings`, `SaveExportSettings`, `NewExport`, `DataExport` (with `alertPhoneEnd` and `mine`) |

New permission `DATA_EXPORT` (owners only). New templates `security.bulk_export` (hospital, who, what, when, ref) and
`security.export_alert_changed` (hospital, who, phoneEnd), both category `required`.

### 5.25 `staff` (DEV-020 staff logins; DEV-021 adds invitations and changes)

| Class | Kind | Details |
|---|---|---|
| `StaffDirectory` | public interface | 9ag. Staff logins in Keycloak: `create(Login, password)` (null password: disabled, for an invitation), `update`, `setPassword`, `setEnabled` (off also ends sessions), `usernameTaken`. `Login` carries username, full name, mobile, tenant, branches and roles; only the seven hospital roles (`STAFF_ROLES`), never `platform-ops` or `patient` |
| `KeycloakStaffDirectory` | package-private | The admin REST API as the service account of client `amracare-backend` (client credentials; token cached until 30 s before expiry). Sets `firstName`/`lastName` from the full name and the attributes `tenant_id`, `facility_ids`, `phone_number`; adds and removes only staff realm roles. A 409 becomes `login-name-taken`, a 400 about the password `weak-password` |
| `FakeStaffDirectory` | public | In memory, the realm's password rules (10 characters, not the login name); used when `amracare.keycloak.admin.url` is empty (every `*IT` test, local runs without Keycloak). Tests read `get`/`byUsername` |
| `StaffProperties`, `StaffConfig` | | `amracare.keycloak.admin.url`, `realm` (amracare), `client-id` (amracare-backend), `client-secret`; chooses Keycloak or the fake (a url without a secret stops the start) |
| `StaffMembers` | public `@Service` | `staff_member` kept in step with Keycloak; database first, Keycloak last, in the caller's transaction. `createOwner` (signup), `addBranch` (a new branch to every owner and to whoever made it) |
| `Staff` | public `@Service` | 9ah. STAFF_MANAGE. `list`, `history` (audit rows of the staff member), `invite` (login `<short name>.<login name>`, made off and without a password; `bad-login-name`, `login-name-taken`, `staff-branch`, `staff-doctor-role`, `doctor-not-found`, `doctor-linked`; links `doctor.user_id`; sends the link), `resendLink` (earlier links stop; `staff-disabled`), `update` (`changed-by-someone-else`; roles, branches, mobile (the old number gets `staff.phone_changed`), name, doctor; audit with before and after), `disable` (reason 5–300; not yourself `staff-self`; ends sessions; unused links stop), `enable` (ACTIVE if they had chosen a password, else INVITED and still off). Owner and admin logins, before or after, need `Access.managesOwnersAndAdmins` (`staff-owner-only`); the last active owner can neither be turned off nor lose the role (`last-owner`); you cannot take away your own owner role |
| `StaffJoin`, `JoinPage` | public `@Service`, package-private | The invitation link: found by its code alone (`app.invite_code`), then inside its hospital. `open`, `choose` (10 characters, not the login name, typed twice; the realm's policy too) sets the password, turns the login on, marks the person ACTIVE and `joined_at`, spends the link; audit `staff.password_set` by `system:join`. Plain HTML in the invitation's language, no scripts, strict CSP |
| `StaffController` | package-private, tag `staff` | `GET/POST /api/staff`, `PUT /api/staff/{id}`, `POST /api/staff/{id}/disable`, `POST /api/staff/{id}/enable`, `POST /api/staff/{id}/link`, `GET /api/staff/{id}/history`; `GET/POST /api/join/{code}` (no sign-in) |
| `StaffDtos` | public | `StaffRole`, `StaffStatus`, `StaffLang`, `StaffMember` (with `linkExpiresAt` and `me`), `InviteStaff`, `UpdateStaff`, `DisableStaff`, `SendLink`, `StaffChange` |

### 5.26 `onboarding` (DEV-020 signup and setup)

| Class | Kind | Details |
|---|---|---|
| `Signup` | public `@Service` | 9ag. `start` (checks mobile, short name `bad-code`, login name `bad-login-name`; 3 per mobile a day `signup-limit`; the hospital saved PENDING under a new id with `tenant_signup`; `signup.code` to the mobile; a taken short name `code-taken`); `finish` (the code checked in its own transaction so a wrong try counts: `signup-code-wrong`, `signup-locked` after 5, `signup-expired` after 15 minutes, `signup-done`; then the first branch, series `mrn`/`mrn-temp` (prefixes from the short name, e.g. SAI1/TSA1), the owner's login and staff record, the hospital ACTIVE, audit `tenant.signed_up` by `system:signup`, `signup.welcome`). Static `codeFrom`, `checkCode`, `checkLogin`, `prefixes` |
| `Setup` | public `@Service` | SETTINGS_MANAGE. `checklist` (hospital, departments, doctors, schedules, prices, messages; optional staff, medicines, lab, privacy), `hospital`/`saveHospital` (phone as +91 and 10 digits, landlines too: `bad-phone`), `branches`, `addBranch` (prefix 1–4 capitals or digits, unique among the hospital's patient-number prefixes `prefix-in-use`; the temporary series gets `T` + prefix; owners' logins get the branch), `updateBranch` (GSTIN `bad-gstin`; not the last open branch `last-branch`), `departments` (SCHEDULE_READ), `addDepartment`, `updateDepartment` (`department-exists`) |
| `SignupController` | package-private, tag `signup` | `POST /api/signup/start`, `POST /api/signup/{id}/finish` (no sign-in) |
| `SetupController` | package-private, tag `setup` | `GET /api/setup`, `GET/PUT /api/setup/hospital`, `GET/POST /api/setup/branches`, `PUT /api/setup/branches/{id}`, `GET/POST /api/departments`, `PUT /api/departments/{id}` |
| `OnboardingDtos` | public | `StartSignup`, `SignupStarted`, `FinishSignup`, `SignupFinished`, `Checklist`, `SetupStep`, `HospitalDetails`, `SaveHospital`, `BranchDetails`, `NewBranch`, `BranchUpdate`, `BranchMade`, `Department`, `SaveDepartment` |

Doctors (`opd`) take an optional `departmentId` (checked to be this hospital's active department: `department-not-found`).
New templates `signup.code` (otp) and `signup.welcome` (required).

### 5.27 `selfreg` (DEV-024 QR self-registration)

| Class | Kind | Details |
|---|---|---|
| `SelfRegLinks` | public `@Service` | 9ai. SETTINGS_MANAGE, for the working branch: `list` (with how many registered on each), `create` (12 random bytes; `<public-url>/api/r/<code>` shown once, SHA-256 kept), `revoke` |
| `SelfRegistration` | public `@Service` | For nobody signed in, always from the link's code (`app.selfreg_code`; the hospital ACTIVE and the branch open). `open` (stamps last seen at most once a minute), `start` (name, mobile, age, sex, language, locality, ABHA number and address checked by `PatientRegistry.abhaNumber`/`abhaAddress`, agreement required: `selfreg-name`, `bad-phone`, `selfreg-age`, `selfreg-sex`, `bad-abha-number`, `bad-abha-address`, `selfreg-agree`; 3 per mobile an hour, 30 per link in 10 minutes `selfreg-limit`; `selfreg.code`), `confirm` (code in its own transaction so wrong tries count: `selfreg-code-wrong`, `selfreg-locked` after 5, `selfreg-expired` after 10 minutes, `selfreg-done`; an existing record with the mobile and same name is used, else registered at the link's branch as `system:self-registration`; `PatientRegistry.selfDeclared`; audit `patient.self_registered` or `patient.self_registration_matched`; `selfreg.done` with the number) |
| `SelfRegPages` | package-private | Plain HTML in Marathi (default), Hindi or English: the form (answers kept after a refusal), the code page, the number page, the gone page; every value escaped; no scripts or images |
| `SelfRegController` | package-private, tag `self-registration` | `GET/POST /api/selfreg-links`, `POST /api/selfreg-links/{id}/revoke`; `GET /api/r/{code}[?lang]`, `POST /api/r/{code}/start`, `POST /api/r/{code}/confirm` (no sign-in; strict CSP, `no-store`, `no-referrer`, `noindex`) |
| `SelfRegDtos` | public | `SelfRegLink`, `NewSelfRegLink`, `SelfRegLinkCreated` |

`patient`: `PatientDetail` adds `abhaNumber`, `abhaAddress`, `abhaStatus` (NONE, SELF_DECLARED, VERIFIED), `registeredVia` (DESK, WEB_BOOKING, SELF_QR); `PatientRegistry.abhaNumber`, `abhaAddress` (normalise and check), `selfDeclared` (fills only what the record lacks; never lowers VERIFIED). Web booking marks its new records WEB_BOOKING. New templates `selfreg.code` (otp) and `selfreg.done` (service).

### 5.28 `ipd` (DEV-050 wards and beds, DEV-051 admissions and transfers, DEV-052 housekeeping, DEV-053 ward medicines, DEV-054 bedside consumables, DEV-056 bed charges, DEV-057 running bill, DEV-058 packages, DEV-059 discharge, DEV-060 final bill)

| Class | Kind | Details |
|---|---|---|
| `Beds` | public `@Service` | 9aj. Bed classes (tenant-wide; SETTINGS_MANAGE): `classes`, `createClass`, `updateClass` (the rate must be an active ROOM charge `bed-charge-not-room`; `bed-class-exists`; not switched off while active beds use it `bed-class-in-use`; `bed-class-changed`). Wards and beds at the working branch (SETTINGS_MANAGE): `createWard`, `updateWard` (`ward-exists`, `ward-in-use` while beds are occupied or cleaning, `ward-changed`, `ward-not-found` for another branch), `addBeds` (up to 60 codes, upper-cased: `bed-code-repeated`, `bed-exists`, `ward-off`, `bed-class-off`), `changeBed` (class, on/off; `bed-in-use`). `setStatus` (BED_MANAGE): only CLEANING→FREE, FREE→BLOCKED with a reason (`bed-block-reason`), BLOCKED→FREE (`bed-move-not-allowed`, `bed-changed` on a stale version). `board` (BED_MANAGE, PATIENT_READ or SETTINGS_MANAGE): wards with beds sorted as people read codes (B2 before B10), each with its board state, and the counts of active beds in active wards. Housekeeping (DEV-052, 9al): `sendToCleaning` (package-private, the caller holds the bed lock: bed CLEANING and a `housekeeping_task` opened, reason TRANSFER or DISCHARGE), `housekeeping` (as the board: open tasks longest first with minutes waiting, today's done tasks with minutes taken, today's average), `markCleaned` (BED_MANAGE; `task-not-found`, `task-done`; the bed FREE through `setStatus`, which closes the open task whenever a cleaning bed is freed). Audit `ipd.bed_class_added/changed`, `ipd.ward_added/changed`, `ipd.beds_added`, `ipd.bed_changed`, `ipd.bed_status` |
| `BedController` | package-private, tag `ipd` | `GET /api/bed-board[?includeInactive]`, `GET/POST /api/bed-classes`, `PUT /api/bed-classes/{id}`, `POST /api/wards`, `PUT /api/wards/{id}`, `POST /api/wards/{id}/beds`, `PUT /api/beds/{id}`, `POST /api/beds/{id}/status`, `GET /api/housekeeping`, `POST /api/housekeeping/{id}/done` |
| `Admissions` | public `@Service` | DEV-059: `closeStay(user, branch, admission, at, type)` (package-private: the bed stay ended as DISCHARGE, the bed sent to cleaning, the admission DISCHARGED with its type, bed days posted up to `at`); `admit` refuses a deceased patient (`patient-deceased`). DEV-056: `admit` copies the branch's bed-day rule onto the admission, adds the hospital to `ipd_tenant` and posts day 1; `transfer` posts again so today is charged at the dearer bed. 9ak. `admit` (PATIENT_REGISTER or BED_MANAGE): the patient (not merged `patient-merged`, not already admitted anywhere in the hospital `patient-already-admitted`), an active doctor, an expected discharge from today to a year ahead (`discharge-in-past`, `discharge-too-far`); the bed row locked `FOR UPDATE` and FREE (`bed-taken`, `bed-cleaning`, `bed-blocked`, `bed-off`, `bed-not-found`); the IP number from series `admission` (prefix `IP`, made on first use); the first bed assignment from this minute; the bed OCCUPIED with the expected discharge. `transfer` (same permissions; version `admission-changed`; `transfer-same-bed`; both beds locked in id order): the open assignment ends and the new one starts at the same minute (EC-33), the old bed CLEANING. `change` (also DISCHARGE_SIGN): the doctor and expected discharge, copied to the bed. `current`, `forPatient`, `get` (as the bed board). Unique-index races become `bed-taken`/`patient-already-admitted` (EC-32). Audit `ipd.admitted`, `ipd.transferred`, `ipd.admission_changed` |
| `AdmissionController` | package-private, tag `ipd` | `GET /api/admissions[?patientId]`, `GET /api/admissions/{id}`, `POST /api/admissions`, `POST /api/admissions/{id}/transfer`, `PUT /api/admissions/{id}` |
| `AdmissionDtos` | public | `NewAdmission`, `Transfer`, `AdmissionChange`, `Admission` (patient, doctor, reason, times, `currentStay`, every `Stay`), `Stay` (bed, ward, class and its rate, start, end and why), `AdmissionStatus`, `AssignmentEnd` (TRANSFER, DISCHARGE) |
| `WardMedicines` | public `@Service` | 9am. `order` (PRESCRIPTION_WRITE; the admission open `admission-not-open`; drug, dose, route, frequency, start to the minute, from now if not given), `stop` (PRESCRIPTION_WRITE, a reason; `order-stopped`). `recordDose` (BED_MANAGE and PATIENT_READ_CLINICAL): the order's row locked; GIVEN needs the wristband scan (`AMRW1:` + IP number) or a reason it could not be scanned (`wristband-needed`); a scan of another admission's wristband is refused as `wristband-mismatch` naming both patients, never overridable, and logged as `ipd.dose_refused` with `AuditLog.recordRefused` so the row survives the rollback; scheduled orders need a slot of the order (`dose-slot-needed`, `dose-not-scheduled`), at most an hour early (`dose-too-early`) and once (`dose-recorded`); HELD, REFUSED and NOT_AVAILABLE need a note (`dose-note-needed`). `round` (PATIENT_READ_CLINICAL): the day's IST slots of every order with their state (RECORDED, DUE within an hour either side, OVERDUE, UPCOMING) and the SOS/STAT doses. Audit `ipd.med_ordered`, `ipd.med_stopped`, `ipd.dose_recorded` |
| `WardMedicineController` | package-private, tag `ipd` | `GET /api/admissions/{id}/medicines[?day]`, `POST /api/admissions/{id}/medicines`, `POST .../{orderId}/stop`, `POST .../{orderId}/doses` |
| `WardMedicineDtos` | public | `MedRoute`, `MedFrequency`, `DoseStatus`, `SlotState`, `NewMedOrder`, `StopMedOrder`, `NewDose`, `MedDose`, `DoseSlot`, `MedOrder`, `MedicineRound` (patient, bed, the wristband code, the day's orders) |
| `WardSchedule` | package-private | The IST dose times of each frequency (OD 08, BD 08 and 20, TDS 08 14 20, QID 06 12 18 22, HS 22, Q4H 02 to 22, Q6H 00 06 12 18, Q8H 06 14 22; STAT is one dose at the start, SOS has no times): `slots(order, day)`, `isSlot(order, at)` |
| `Consumables` | public `@Service` | 9an. `use` (BED_MANAGE): the admission row share-locked and open (`admission-not-found`, `admission-closed`); the item from a pack barcode (qty packs) or chosen by hand (qty base units) through `pharmacy.BedsideStock`; the stock taken out and one `ipd_charge` line per batch written in the same transaction. `undo` (BED_MANAGE, a reason): within 24 hours of the scan (`undo-too-late`), once (`charge-undone`, also by the unique index), each batch put back where it came from and a reversing line written. `list` (BED_MANAGE or BILL_CREATE): the lines, oldest first, with `reversed` and `canUndo`, and the total. `usable` (BED_MANAGE): the pick list. Audit `ipd.consumable_used`, `ipd.consumable_undone` |
| `ConsumableController` | package-private, tag `ipd` | `GET /api/admissions/{id}/charges` (`listIpdCharges`), `POST /api/admissions/{id}/consumables` (`useConsumable`), `POST /api/admissions/{id}/consumables/{groupId}/undo` (`undoConsumable`), `GET /api/bedside-stock?locationId&q` (`listBedsideStock`) |
| `ChargeDtos` | public | `ChargeKind` (`IpdChargeKind`: CONSUMABLE, BED from DEV-056), `Rule` (`BedDayRule`), `Setting` (`IpdSetting`; DEV-057 `lowDeposit` in rupees, kept when not given, ₹5,000 until set), `ConsumableUse(locationId, barcode or itemId, qty 1–100)`, `ConsumableUndo(reason)`, `ChargeLine` (`IpdChargeLine`), `Charges` (`IpdCharges`), `BedsideItem` |
| `BedDays` | public, pure | DEV-056 (9ap). `days(rule, minStayHours, stays, until)` → the bed days begun by `until`, each with its whole span and the stay it is charged at (the dearest bed occupied during it; a stay still open counts up to `until`). Rules: CALENDAR_DAY (every IST date, both ends counted), TWENTY_FOUR_HOURS (every 24 hours begun), MINIMUM_STAY (whole 24 hours, and the rest when it reaches the minimum); every stay at least one day |
| `BedCharges` | public `@Service` | DEV-056 (9ap). DEV-059: days posted beyond the stay's end are reversed ("After the stay ended: day n"). `setting` (SETTINGS_MANAGE, BED_MANAGE or BILL_CREATE), `save` (SETTINGS_MANAGE; `setting-changed`), `read(branch)` (CALENDAR_DAY, 6 hours until set). `post(tenant, admission, until, by, byName)`: the admission row locked; a BED line for each day begun and not posted, at the charge item price of the day's bed class, GST from its tax category; a posted day whose bed class, charge item or price changed is reversed (reason `Bed changed: day n is now …`) and posted again with the next `bed_seq`. Audit `ipd.bed_rule_set`, `ipd.bed_days_posted` (system, job `bed-charges`) |
| `BedChargeJob` | package-private `@Component` | Every `amracare.ipd.bed-charge-every` (PT15M): for each hospital in `ipd_tenant`, each admission still admitted in its own transaction under an advisory lock on the admission; posts up to now. `runFor(tenant)` for tests |
| `BedSettingController` | package-private, tag `ipd` | `GET/PUT /api/ipd-settings` (`getIpdSetting`, `saveIpdSetting`) |
| `RunningBills` | public `@Service` | DEV-057 (9aq). `compute(head)` is the only source of the figures (desk, family page, alert): bed days and consumables from `ipd_charge` (reversals included), the deposit held from `billing.PatientMoney.balance`, `left = held − total`, `toPay`, `noDeposit` (no advance since a day before admission and nothing held), `low` (a deposit taken and `left` below the branch's `lowDeposit`), the advances taken. `forDesk` and `lowDeposits` (PATIENT_REGISTER, BILL_CREATE, PAYMENT_COLLECT or BED_MANAGE); `check(tenant, admission)` (advisory lock per admission; records a drop as `ipd_deposit_alert` LOW and queues `ipd.low_deposit` to each phone with a live family link, or the patient's own when none, or a return as OK; nothing when the state is unchanged); `sendLink`, `links`, `stopLink` (PATIENT_REGISTER, BILL_CREATE or PAYMENT_COLLECT; `bad-phone`, `admission-closed`, `messages-off` when the hospital sends nothing to people without the app, `link-not-found`); `family(code)` (the link by its SHA-256 under `app.link_code`, then the hospital's scope; empty for wrong, stopped, expired or ended). Called by `Admissions.admit`/`transfer`, `Consumables.use` and `BedChargeJob`. Audit `ipd.family_link_sent`, `ipd.family_link_stopped`, `ipd.deposit_low`, `ipd.deposit_ok`. DEV-071 (EC-46): `cover` when the stay has a pre-authorisation: the approved amount (the latest approval; 0 until one), `covered` = `BillMath.payerShare(total, 0, approved)`, `patientShare`, `nearLimit` (90% of the approval or more), `overLimit`; `left`, `toPay` and the low-deposit check measure the deposit against the patient's share. The family page shows what the insurer covers and the family's share |
| `RunningBillController` | package-private, tag `ipd` | `GET /api/admissions/{id}/running-bill` (`getRunningBill`), `GET /api/ipd/low-deposits` (`listLowDeposits`), `GET/POST /api/admissions/{id}/family-links` (`listFamilyLinks`, `sendFamilyLink`), `POST /api/admissions/{id}/family-links/{linkId}/stop` (`stopFamilyLink`) |
| `RunningBillDtos` | public | `Deposit` (`IpdDeposit`), `RunningBill` (DEV-058: `stayPackage`; with a package `total` is its price and what lies outside it), `LowDeposit`, `NewFamilyLink`, `FamilyLink` (the phone masked) |
| `FamilyPage` | package-private, `@Hidden` | `GET /api/f/{code}?lang` (public, like `/api/t/*`): the family's page with `opd.PublicPages` (9ad): hospital, the patient's initials and IP number, ward and bed, bed charges with the number of days, consumables, total so far, deposit paid, deposit left or to pay now, the low-deposit or no-deposit notice, the time; reloads every 30 seconds; 404 otherwise |
| `PackageSplit` | public, pure | DEV-058 (9ar, EC-41). `split(terms, liveLines, absorbed)`: a bed day is covered when within the package's days and in one of its bed classes (or any); consumables are covered first by included items (units per item, in order of use), then by the allowance (rupees, in order of use), a line possibly in part; the rest is outside, unless absorbed. `Result.totalPaise(price)` = price + outside |
| `Packages` | public `@Service` | DEV-058 (9ar). `list` (SETTINGS_MANAGE, PATIENT_REGISTER, BILL_CREATE or PACKAGE_ABSORB), `save` (SETTINGS_MANAGE; by code, `package-changed`, `bed-class-not-found`, `package-item-twice`, `consumable-only`), `apply` and `remove` (PATIENT_REGISTER or BILL_CREATE; the admission row locked and open; terms copied into `admission_package`, any earlier one ended; `package-not-found`, `package-inactive`, `no-package`), `absorb` (PACKAGE_ABSORB, a reason; only a line outside the package `not-outside`, once `already-absorbed`), `onStay(admission)` (the split of the live lines for `RunningBills.compute`). Audit `ipd.package_saved`, `ipd.package_applied`, `ipd.package_removed`, `ipd.package_absorbed` |
| `PackageController` | package-private, tag `ipd` | `GET/PUT /api/ipd-packages` (`listIpdPackages`, `saveIpdPackage`), `POST /api/admissions/{id}/package` (`applyIpdPackage`), `POST /api/admissions/{id}/package/remove` (`removeIpdPackage`), `POST /api/admissions/{id}/charges/{chargeId}/absorb` (`absorbIpdCharge`); the last three return the running bill |
| `PackageDtos` | public | `Item` (`PackageItem`), `Input` (`PackageInput`), `Package` (`IpdPackage`), `Apply`, `Absorb` (`AbsorbCharge`), `Outside` (`OutsideLine`), `Stay` (`StayPackage`: price, covered, outside, absorbed, the lines outside) |
| `Discharges` | public `@Service` | DEV-059 (9as, EC-34). `get` (DISCHARGE_SIGN or PATIENT_READ_CLINICAL), `draft` and `sign` (DISCHARGE_SIGN; the admission row locked and open; `version` must be the latest `discharge-changed`). Signing checks what the type needs (`needed`: NORMAL diagnosis, course, condition, advice; DAMA diagnosis, condition, reason, risks explained, taken by and relation; ABSCONDED last seen, noticed by, informed; DEATH diagnosis, immediate and underlying causes, manner, pronounced by; `discharge-incomplete`) and the time, kept to the minute as bed stays are (`discharge-before-admission`, `discharge-in-future` beyond 5 minutes), writes the signed version with the template version, then `Admissions.closeStay`. A death: `patient.deceased_at`, future appointments cancelled ("The patient died"), the family's links stopped (audit `patient.deceased`). `pdf(kind, lang)` (rendered outside a transaction with the recorded template version) and `html(kind, lang)`; `discharge-not-signed`, `discharge-document-not-for-type`. `documentsFor`: NORMAL summary; DAMA summary and declaration; ABSCONDED report; DEATH death summary and cause of death. Audit `ipd.discharge_drafted`, `ipd.discharged` |
| `FinalBills` | public `@Service` | DEV-060 (9at). `get`, `draft` (BILL_CREATE; the admission row locked; only DISCHARGED, `not-discharged`; `Bills.ipdDraft` with `lines`), `patientOnly`, `finalise` (refused while a pre-authorisation has no answer, `preauth-waiting`; `Bills.finaliseIpd` with the latest approval and the share the screen showed), `waiting` (discharged in the last 90 days, bill none or draft). The view: bill, payer, waiting/rejected, total, payer's and patient's shares, deposit held, still due, deposit left |
| `FinalBillLines` | package-private, pure | The stay lines: without a package bed days of one class and price as one line (qty the days), a consumable at one unit price as one line (a price that does not divide by the units is its own line); with a package the package as one line and each charge's part outside it, not absorbed |
| `FinalBillController` | package-private | `GET /api/final-bills/waiting`, `GET/POST /api/admissions/{id}/final-bill`, `POST .../final-bill/lines/{lineId}/patient-only`, `POST .../final-bill/finalise` |
| `FinalBillDtos` | public | `FinalBill` (`StayFinalBill`), `Payer` (`FinalBillPayer`), `PatientOnly`, `Finalise` (`FinaliseFinalBill`), `Pending` (`FinalBillWaiting`), `Waiting` |
| `DischargeController` | package-private, tag `ipd` | `GET /api/admissions/{id}/discharge` (`getDischarge`), `PUT .../discharge/draft` (`saveDischargeDraft`), `POST .../discharge/sign` (`signDischarge`), `GET .../discharge/documents/{kind}.pdf?lang` and `.html?lang` |
| `DischargeDtos` | public | `Type` (`DischargeType`: NORMAL, DAMA, ABSCONDED, DEATH), `Manner` (`MannerOfDeath`), `Doc` (`DischargeDocumentKind`), `Body` (`DischargeBody`: the fields of every type), `Draft`, `Sign`, `Document`, `Summary` (`DischargeSummary`) |
| `BedDtos` | public | `BedClass`, `BedClassInput`, `Ward`, `WardInput`, `WardKind`, `Bed`, `NewBeds`, `BedChange`, `BedStatusChange`, `BedStatus`, `BoardState` (FREE, OCCUPIED, DISCHARGE_DUE, CLEANING, BLOCKED), `BoardCounts`, `BedBoard`, `HousekeepingReason`, `CleaningTask`, `Housekeeping` |

### 5.29 `payout` (DEV-075 doctors' payout rules and payout lines)

| Class | Kind | What it does |
|---|---|---|
| `Payouts` | public `@Service` | DEV-075 (9az). `sync(tenant, bill)` (MANDATORY; called by its own `@EventListener`s for `billing.BillMoneyChanged` and `billing.BillFinalised`, in the publisher's transaction): advisory lock per bill; nothing for drafts; for a final bill, a `payout_basis` per doctor line not yet based (the rule in force on the bill's finalised day in IST, through `PayoutMath`); then each basis is brought to `PayoutMath.earned(full, received, payable)` where received = the patient's money on the bill (`BillEarnings.patientPaid`) + the payer's (`ClaimTracker.paidByPayer`), at most the payable, 0 once cancelled; a difference is a `payout_line` in this month or the first open one after (a shared lock per branch against closing). Rules (PAYOUT_MANAGE): `listRules` (with `current`), `addRule` (`rule-scope`, `percent-needed`, `amount-needed`, `doctor-not-found`, `charge-not-found`, `rule-in-past`, `rule-exists`; audit `payout.rule_added`). Months (PAYROLL_VIEW): `months` (the last twelve), `month(YYYY-MM)` (lines, each doctor's earned, given back and net, `canClose`); `close` (PAYROLL_APPROVE; the month is over, `month-not-over`; the total the owner saw, `payout-changed`; once, `month-closed`; an exclusive lock per branch; audit `payout.month_closed`; then `Statements.make` in the same transaction); `bad-month` |
| `Statements` | public `@Service` | DEV-076 (9ba). Doctors for TDS (PAYOUT_MANAGE): `doctors` (each active doctor's engagement, VISITING by default, and PAN), `saveDoctor` (version; `doctor-changed`, `doctor-not-found`; audit `payout.doctor_saved` without the PAN itself). TDS settings (PAYOUT_MANAGE): `setting` (default `DEFAULT`: 10%, 20% without a PAN, ₹50,000), `saveSetting` (`bad-rate` above 50%, `no-pan-rate-lower`, `setting-changed`; audit `payout.tds_setting_saved`). `make(user, branch, month)` (MANDATORY; called by `Payouts.close` and for a closed month without statements): a lock per hospital; for each doctor with lines that month and no statement, `StatementMath.of` with the tax year's statements so far at any branch, the TDS already deducted and the balance carried from the doctor's last statement at the branch. `forMonth` (PAYROLL_VIEW), `print` (HTML, audited `payout.statement_printed`; the lines, the month's payouts, carried in, TDS with the section and rate or "Salaried: paid through payroll", the tax year to date, payable, carried out, signature lines) |
| `StatementMath` | package-private, pure | `of(earned, yearEarnedBefore, yearTdsBefore, carriedIn, engagement, hasPan, setting)` → rate, the year's fees, this month's TDS (VISITING over the threshold: the rate on the whole year's fees, rounded to the rupee, less what was deducted before; never negative), the year's TDS, payable (at least 0) and carried out (at most 0). `taxYearStart(month)` (April). `StatementMathTest` holds the hand-calculated sample |
| `PayoutMath` | package-private, pure | `ruleFor(rules, doctor, charge, kind, day)`: in force by that day; a doctor's rule before any doctor's; a charge before a kind before all; then the latest. `full(rule, qty, taxable, firstVisitLine)`: PERCENT of the line before GST (rounded down), FIXED per unit, PER_VISIT once per bill and doctor, NONE 0; never more than the line before GST. `earned(full, received, payable)`: rounded down, all when paid in full (BigInteger, no overflow). `month(today, closed)`. `PayoutMathTest` |
| `PayoutController` | package-private | `GET/POST /api/payout-rules`, DEV-076 `GET /api/payout-doctors`, `PUT /api/payout-doctors/{doctorId}`, `GET/PUT /api/payout-settings`, `GET /api/payouts/months/{month}/statements`, `GET /api/payout-statements/{id}/print` (HTML, no-store), `GET /api/payouts/months`, `GET /api/payouts/months/{month}`, `POST /api/payouts/months/{month}/close` |
| `PayoutDtos` | public | `Method` (PayoutMethod), `ChargeKind`, `Rule` (`PayoutRule`), `NewRule` (`NewPayoutRule`), `Line` (`PayoutLine`), `DoctorTotal` (`PayoutDoctorTotal`), `Month` (`PayoutMonth`), `MonthSummary` (`PayoutMonthSummary`), `Close` (`ClosePayoutMonth`); DEV-076 `Engagement` (`PayoutEngagement`), `Doctor` (`PayoutDoctor`), `SaveDoctor`, `Setting` (`PayoutSetting`), `SaveSetting`, `Statement` (`PayoutStatement`) |

### 5.30 `payroll` (DEV-077 duty roster and shift swaps, DEV-078 attendance, DEV-079 payroll)

| Class | Kind | What it does |
|---|---|---|
| `Roster` | public `@Service` | DEV-077 (9bb). Shifts: `shifts` (ROSTER_VIEW), `addShift`, `changeShift` (ROSTER_MANAGE; at least 30 paid minutes, `shift-too-short`; `shift-exists`; version, `shift-changed`; changes apply to duties planned after). Roster: `staff` (active staff at the branch, with `me`), `roster(from, to, mine)` (ROSTER_VIEW; up to `MAX_DAYS` 31, `bad-range`; by `duty_date`), `addDuties` (ROSTER_MANAGE; all or none; `duty-in-past`, `staff-not-here`, `shift-not-found`, `shift-inactive`; no overlap for the person, `roster-overlap` naming the person, the shift and the day), `cancelDuty` (a reason; `swap-open` while a swap waits; `duty-cancelled`). Swaps: `swaps` (planners see the branch's, others their own; open ones and the last 30 days), `ask` (only one's own duty, `not-your-duty`; `not-on-roster`, `swap-self`, `not-their-duty`, `duty-started`, `swap-open`), `answer` (the colleague, `not-asked`, `swap-decided`), `withdraw` (the asker, `not-yours`), `decide` (ROSTER_MANAGE; never the asker or the colleague, `same-person`; needs ACCEPTED, `swap-not-accepted`; approving cancels the duties, writes the new ones with `source` SWAP and checks overlaps for both people, all in one transaction). A lock per person in id order around every change. Audit `roster.shift_added`, `roster.shift_changed`, `roster.duties_added`, `roster.duty_cancelled`, `roster.swap_asked`, `_accepted`, `_declined`, `_withdrawn`, `_approved`, `_rejected` |
| `ShiftMath` | package-private, pure | EC-51: `times(day, start, end)` (ends the next day when the end is at or before the start), `minutesByDate(start, end)` (clock minutes on each date in India's time, for allowance rules), `paidMinutes` (less the break), `overlap` (touching is not overlapping). `ShiftMathTest` |
| `Attendance` | public `@Service` | DEV-078 (9bc). `setting` (ROSTER_VIEW; default 150 m, ±100 m, selfie required, no place), `saveSetting` (ROSTER_MANAGE; version, `setting-changed`; audit `attendance.setting_saved`). `mine` (the signed-in person's open day, the selfie rule, whether the place is set, the last 14 days). `punch(kind, lat, lng, accuracy, uploadId, selfie)` (ROSTER_VIEW; one's own staff row, `not-on-roster`; a lock per person; the same `uploadId` returns the saved state; `place-not-set`, `location-poor` (accuracy worse than the branch allows), `outside-branch` (farther than radius + accuracy), `selfie-needed`, `selfie-type` (JPEG by its first bytes), `selfie-size` 1 MB; IN: `already-in`, matches a duty starting within 3 hours or running (the day is the duty's day, EC-51; else today, expected end 12 hours on); OUT: `not-in`, `flagged-ask-supervisor`; audit `attendance.checked_in`/`_out` with the distance). Supervisors (ROSTER_MANAGE): `forDay`, `flagged`, `confirm(outAt, note)` (only FLAGGED, `not-flagged`; never one's own, `own-attendance`; after the check-in, within 24 hours, not future, `bad-end`; audit `attendance.hours_confirmed`), `selfie` (audited `attendance.selfie_viewed`; `selfie-not-found` once erased). `checkTenant(tenant)` for the job: flags OPEN days at `AttendanceMath.flagAt`, erases selfies older than `SELFIE_DAYS` (90) |
| `AttendanceMath` | package-private, pure | `distanceMetres` (haversine), `flagAt(checkIn, expectedEnd)` = the later of expected end + 2 hours and 08:00 India time the day after the check-in (EC-52), `minutes`. `AttendanceMathTest` |
| `AttendanceJob` | package-private `@Component` | Every `amracare.attendance.check-every` (PT15M), for each hospital in `attendance_tenant`: `Attendance.checkTenant`. `runFor(tenant)` for tests |
| `AttendanceController` | package-private | `GET/PUT /api/attendance/settings`, `GET /api/attendance/me`, multipart `POST /api/attendance/punch?kind&latitude&longitude&accuracyM&uploadId` (part `selfie`), `GET /api/attendance?day`, `GET /api/attendance/flagged`, `POST /api/attendance/{id}/confirm`, `GET /api/attendance/punches/{id}/selfie` (no-store) |
| `AttendanceDtos` | public | `Setting` (`AttendanceSetting`), `SaveSetting`, `Status` (`AttendanceStatus`), `Punch` (`AttendancePunch`), `Day` (`AttendanceDay`), `Mine` (`MyAttendance`), `Confirm` (`ConfirmAttendance`) |
| `Payroll` | public `@Service` | DEV-079 (9bd). `setting` (PAYROLL_VIEW; default CALENDAR, all deductions on), `saveSetting` (PAYROLL_APPROVE; `setting-changed`). `staff` (each person's sex, joining and leaving days, PAN, UAN and the salary in force this month), `saveStaff` (PAYROLL_VIEW; `left-before-joined`, `staff-changed`), `addSalary` (from a month; `salary-exists`; `month-paid` once a run from that month is approved; `basic-needed`). `prepare(month)` (PAYROLL_VIEW; not a future month, `month-future`; one live run a month, `run-exists`): each person with details, a salary in force and days employed gets a payslip from `PayrollMath.slip`, with the month's worked minutes from attendance for information; the run is written with its totals first. `runs` (the last 24, with who was left out and why). `decide(approve)` (PAYROLL_APPROVE; only a DRAFT, `run-decided`): approving sends `payroll.payslip` to each person's mobile (dedup `payslip:<id>`); discarding lets the month be prepared again. `mine` (ROSTER_VIEW: one's own approved payslips). Audit `payroll.setting_saved`, `payroll.staff_saved`, `payroll.salary_added`, `payroll.run_prepared`, `payroll.run_approved`, `payroll.run_discarded` |
| `PayrollMath` | package-private, pure | EC-53: `payableDays(month, joined, left)`; `slip(...)`: each component × payable days / divisor (days in the month, or 30 with a full month 30 of 30), rounded to the paisa each; PF 12% of the basic paid up to the ₹15,000 ceiling (to the rupee); ESI 0.75% of the gross paid when the full gross is ₹21,000 or less (up to the next rupee); Maharashtra professional tax by sex and the gross paid (₹300 in February); TDS on salary, new regime: twelve full months less the ₹75,000 standard deduction, the slabs, the rebate to ₹12 lakh with marginal relief, 4% cess, a twelfth a month to the rupee. `PayrollMathTest` holds the hand calculations |
| `PayrollController` | package-private | `GET/PUT /api/payroll/settings`, `GET /api/payroll/staff`, `PUT /api/payroll/staff/{staffId}`, `POST /api/payroll/staff/{staffId}/salaries`, `GET/POST /api/payroll/runs`, `POST /api/payroll/runs/{id}/approve`, `/discard`, `GET /api/payslips/mine` |
| `PayrollDtos` | public | `Proration` (`PayrollProration`), `Setting` (`PayrollSetting`), `Staff` (`PayrollStaff`), `SaveStaff`, `NewSalary`, `Payslip`, `RunStatus` (`PayrollRunStatus`), `Run` (`PayrollRun`), `NewRun` (`NewPayrollRun`) |
| `RosterController` | package-private | `GET/POST /api/shifts`, `PUT /api/shifts/{id}`, `GET /api/roster/staff`, `GET /api/roster?from&to&mine`, `POST /api/roster`, `POST /api/roster/{id}/cancel`, `GET/POST /api/shift-swaps`, `POST /api/shift-swaps/{id}/accept`, `/decline`, `/withdraw`, `/approve`, `/reject` |
| `RosterDtos` | public | `Shift`, `NewShift`, `ChangeShift`, `Staff` (`RosterStaff`), `DayMinutes`, `Duty`, `NewDuty`, `NewDuties`, `CancelDuty`, `SwapStatus` (`ShiftSwapStatus`), `Swap` (`ShiftSwap`), `NewSwap` (`NewShiftSwap`), `Decision` (`ShiftSwapDecision`) |

### 5.18 Empty modules

`claims` (DEV-060, 9at; DEV-070, 9av) holds payers, their plans, patients' coverage and pre-authorisation; claims themselves come later in section 16 order.

| Class | Kind | What it does |
|---|---|---|
| `Preauths` | public `@Service` | `payers` (CLAIM_MANAGE or BILL_CREATE), `addPayer` (CLAIM_MANAGE; `payer-exists` by name ignoring case), `setActive`. A stay's pre-authorisation: `get`, `start` (CLAIM_MANAGE; the payer active, `payer-off`; one per stay, `preauth-exists`), `decide` (CLAIM_MANAGE; the admission row locked; insert-only `preauth_decision` with the next `seq`; APPROVED needs an amount in whole rupees, REJECTED approves 0 (`rejected-amount`); refused once the stay's bill is final, `bill-final`). `approval(admissionId)` (tenant scope): the latest decision if it is an approval, for the final bill. Audit `claims.payer_added`, `claims.payer_on`/`_off`, `claims.preauth_started`, `claims.preauth_approved`/`_rejected`. DEV-070: `payers` also for PATIENT_REGISTER; `start` from a coverage (`coverageId`: it must be the stay's patient's and current, `coverage-not-usable`; payer and policy number come from it and `preauth.coverage_id` records it), else payer and policy are needed (`preauth-needs-payer`). DEV-071 (9aw): `start` copies the checklist (the hospital's papers for every payer and for this one, or `STANDARD_PAPERS`); `tick` and `addDocument` (`document-exists`) on the stay's checklist; `request` (the first needs every required paper, `documents-missing`; none while one waits, `preauth-waiting-answer`; after an approval an ENHANCEMENT above it, `enhancement-not-more`; after a rejection a RECONSIDERATION); `decide` answers the request waiting (`no-request-waiting`) and records `request_id`; `status` PREPARING, WAITING, APPROVED, PARTLY_APPROVED (approved less than asked), REJECTED; `forStay` for the bill so far. Audit `claims.preauth_paper_ready`/`_not_ready`, `claims.preauth_paper_added`, `claims.preauth_requested` |
| `Coverages` | public `@Service` | DEV-070 (9av). Plans: `plans` (CLAIM_MANAGE, PATIENT_REGISTER or BILL_CREATE), `addPlan` (CLAIM_MANAGE; `plan-exists` by name ignoring case per payer), `changePlan` (on/off, room-rent limit, co-pay). Coverage: `forPatient` (PATIENT_READ; ended ones with `includeEnded`; a merged record's covers show on the survivor), `add` (PATIENT_REGISTER or CLAIM_MANAGE; payer on, plan the payer's and on, `holder-needed` when not SELF, `bad-dates`, `coverage-exists` for the same card not ended, `patient-merged`), `end` (with a reason; `coverage-not-found`), `current(patientId)` and `usable` for pre-authorisation. `state` against today in IST: CURRENT, NOT_YET, EXPIRED, ENDED. Audit `claims.plan_added`, `claims.plan_changed`, `claims.coverage_added`, `claims.coverage_ended` |
| `Checklists` | public `@Service` | DEV-071 (9aw). The hospital's papers: `items` (CLAIM_MANAGE; the standard papers, unsaved, until it adds its own), `add` (the first add also saves the standard papers; `document-exists`), `change` (on/off, required). Audit `claims.checklist_added`, `claims.checklist_changed` |
| `ClaimTracker` | public `@Service` | DEV-073 (9ax). DEV-075: `paidByPayer(bill)` (settled + TDS; MANDATORY) and `settle` publishes `billing.BillMoneyChanged`. Lists: `toFile` (final bills with a payer's share and no claim), `list` (status filter), `queriesDue`/`openQueries` (soonest first, days left in IST), `rejections(from, to)` (count and amount by payer and reason). One claim (CLAIM_MANAGE; steps under a transaction advisory lock on the claim, since `claim` has no UPDATE grant): `create` (`claim-exists`, `bill-not-final`, `no-payer-share`; registers `claim_tenant`), `submit` (`claim-submitted`), `query` (deadline on or after the day it came, `bad-due`), `answer` (`query-not-open`), `enhance` (more than claimed, `enhance-not-more`; at most the bill payable, `enhance-too-much`; not after money came, `claim-settled`), `settle` (deduction lines; paid + TDS + deductions at most what is left, `settle-too-much`; something, `settle-nothing`), `reject` (a reason code; not after a settlement), `appeal`, `toPatient` (via `billing.Bills.moveToPatient`), `askWriteOff`, `decideWriteOff` (CLAIM_WRITE_OFF; not the person who asked, `same-person`; a refusal needs a note). Steps out of place: `claim-not-submitted`, `query-open`, `claim-rejected`, `claim-closed`, `claim-wrong-step`, `write-off-waiting`; dates not in the future, `date-in-future`. Papers: `upload` (PDF/JPEG/PNG sniffed from the bytes, `file-type`; 10 MB; once per `uploadId`), `download` (audited). `setting`/`saveSetting` (version, `setting-changed`). Audit `claims.claim_made`, `claims.submitted`, `claims.query`, `claims.query_answered`, `claims.enhanced`, `claims.settled`, `claims.rejected`, `claims.appealed`, `claims.to_patient`, `claims.write_off_asked`/`_approved`/`_refused`, `claims.paper_added`, `claims.paper_opened`, `claims.setting_saved` |
| `Receivables` | public `@Service` | DEV-074 (9ay). `report(user, branch, asOf)` (CLAIM_MANAGE or REPORTS_VIEW; `asOf` defaults to today in IST, not in the future, `date-in-future`): the branch's claims made by the end of `asOf` with only their events up to `asOf`, each through `ClaimState`; claims with money still to come, by payer (largest first) in the columns not sent, 0–30, 31–60, 61–90, 91–180 and over 180 days since first sent, a total row, and each claim oldest first. `bucket(age)` for tests |
| `ClaimState` | package-private record | Pure: a claim's figures and status from its events. `outstanding` = claimed (the last enhancement) − paid − TDS − moved to the patient − written off (deductions other than TDS stay outstanding until moved or written off). Status: TO_SUBMIT; CLOSED when nothing is outstanding after a settlement, rejection or move; REJECTED; QUERY while a query is open; PARTLY_SETTLED; SUBMITTED. `ClaimStateTest` |
| `ClaimReminderJob` | package-private `@Component` | Every `amracare.claims.reminder-every` (PT1H): for each hospital in `claim_tenant`, open queries due within `remind_days` send `claims.query_due` to the reminder mobile (dedup `claim-query-due:<query>`, so once a query); no patient name in it. `runFor(tenant)` for tests |
| `ClaimTrackerController` | package-private | `GET /api/claims` (`?status`), `GET /api/claims/to-file`, `GET /api/claims/queries-due`, `GET /api/claims/rejections?from&to`, `GET /api/claims/receivables?asOf` (DEV-074), `GET/PUT /api/claims/settings`, `POST /api/claims`, `GET /api/claims/{id}`, `POST /api/claims/{id}/submit`, `/queries`, `/queries/{queryId}/answer`, `/enhance`, `/settlements`, `/reject`, `/appeal`, `/to-patient`, `/write-off`, `/write-off/{askId}/decide`, multipart `POST /api/claims/{id}/documents?uploadId&name`, `GET /api/claims/{id}/documents/{documentId}` (no-store) |
| `ClaimTrackerDtos` | public | `ClaimStatus`, `EventKind` (`ClaimEventKind`), `RejectionReason`, `DeductionReason`, `ToFile` (`ClaimToFile`), `NewClaim`, `Summary` (`ClaimSummary`), `Deduction`, `Event` (`ClaimEvent`), `Document` (`ClaimDocument`), `Claim`, `Submit`, `Query`, `Answer`, `Enhance`, `DeductionLine`, `Settle`, `Reject`, `Appeal`, `Shortfall`, `WriteOffDecision`, `QueryDue`, `RejectionRow`, `Setting` (`ClaimsSetting`), `SaveSetting`; DEV-074 `AgeBucket` (`ClaimAgeBucket`), `ReceivableRow`, `ReceivableClaim`, `Receivables` |
| `ClaimController` | package-private | `GET/POST /api/payers`, `POST /api/payers/{id}/active`, `GET /api/admissions/{id}/preauth` (204 if none), `POST /api/admissions/{id}/preauth`, `POST /api/admissions/{id}/preauth/decisions`; DEV-070 `GET/POST /api/payers/{id}/plans`, `POST /api/payer-plans/{id}`, `GET/POST /api/patients/{id}/coverage` (`?all=true` with ended ones), `POST /api/patients/{id}/coverage/{coverageId}/end`; DEV-071 `POST /api/admissions/{id}/preauth/documents` and `/documents/{documentId}`, `POST /api/admissions/{id}/preauth/requests`, `GET/POST /api/preauth-checklist`, `POST /api/preauth-checklist/{id}` |
| `ClaimDtos` | public | `Payer`, `PayerKind` (INSURER, TPA, SCHEME, CORPORATE), `NewPayer`, `PayerActive`, `NewPreauth`, `NewDecision` (`NewPreauthDecision`), `Decision`, `Preauth`, `Approval`; DEV-070 `Plan` (`PayerPlan`), `NewPlan`, `PlanChange`, `Relation` (the patient's relation to the card holder: SELF, SPOUSE, CHILD, PARENT, OTHER), `CoverageState`, `NewCoverage`, `EndCoverage`, `Coverage`; `NewPreauth.coverageId`; DEV-071 `PreauthStatus`, `RequestKind`, `Request` (`PreauthRequest`), `Document` (`PreauthDocument`), `NewRequest`, `DocumentTick`, `NewDocument`, `DocumentItem`, `NewDocumentItem`, `DocumentItemChange`; `Preauth` gains `status`, `requested`, `requests`, `documents`, `missingRequired` |

`payroll` holds the roster (5.30); attendance and payroll come later with `@ApplicationModule` and a one-line description. Build them in the order of section 16.

---

## 6. Configuration and profiles

### 6.1 Files

| File | Used when | Contents |
|---|---|---|
| `application.yaml` | Always | App name; **default profile `local`**; Jackson time zone `Asia/Kolkata`; Flyway location `classpath:db/migration`; virtual threads on; graceful shutdown; actuator `health` and `info` with probes. Events: `spring.modulith.events.completion-mode: update`, `republish-outstanding-events-on-restart: true`, `jdbc.schema-initialization.enabled: false` (the table comes from Flyway). RabbitMQ listeners: auto acknowledge, prefetch 10, `default-requeue-rejected: false`, retry 5 attempts at 1 s, 2 s, 4 s, 8 s (max interval 30 s), then dead-letter. `amracare.messaging.declare: true`, `amracare.messaging.outbox-retry: PT1M`. `amracare.notifications.whatsapp.provider: fake`, `amracare.notifications.sms.provider: fake`, `amracare.notifications.push.provider: fake` (DEV-026A; production `expo`). `amracare.payments.provider: fake` (DEV-041; `cashfree` in production), `poll-after: PT1M`, `check-every: PT30S`, `cashfree.base-url` (`AMRACARE_CASHFREE_BASE_URL`, default the sandbox `https://sandbox.cashfree.com/pg`), `cashfree.app-id` and `cashfree.secret-key` (`AMRACARE_CASHFREE_APP_ID`, `AMRACARE_CASHFREE_SECRET_KEY`; never in git), `notify-url` (production: `<public URL>/api/webhooks/payments`). `amracare.documents.timeout-seconds: 30`. `amracare.internal-secret` is empty unless a profile sets it (then `/internal/**` refuses everything). `springdoc.writer-with-order-by-keys` and `writer-with-default-pretty-printer` true (stable file). Production: `springdoc.api-docs.enabled: false`. |
| `application-local.yaml` | Profile `local` (default) | Database `jdbc:postgresql://localhost:5432/amracare` as `amracare_app` / `amracare`; Flyway as `amracare_owner` / `amracare`; RabbitMQ `localhost:5672` guest/guest; Gotenberg `http://localhost:3000`; `amracare.internal-secret: local-internal-secret`; issuer `http://localhost:8180/realms/amracare`; `in.amracare` logs at DEBUG. Seed on (`amracare.seed.enabled`, staff password `change-me-local-only`, Keycloak `localhost:8180` admin/admin). Passwords are for the local containers only. |
| `application-ci.yaml` | Profiles `prod,ci` together, CI test environment only (12.5) | WhatsApp and SMS `fake`; `amracare.test-endpoints.enabled: true` (`/api/test/messages`); seed on (`AMRACARE_SEED_STAFF_PASSWORD`, `AMRACARE_SEED_KEYCLOAK_URL` default `http://keycloak:8080`, `AMRACARE_SEED_KEYCLOAK_ADMIN` default `bootstrap-admin`, `AMRACARE_SEED_KEYCLOAK_PASSWORD`, `AMRACARE_SEED_EXPORT`). **Never on a real server** (Ansible sets `prod` only). |
| `application-prod.yaml` | Profile `prod` | Every secret from environment variables (below), no defaults, so a missing one stops startup. Token keys from `AMRACARE_JWK_SET_URI` (inside app-1), issuer checked against `AMRACARE_ISSUER_URI`. Actuator on port 8081 with Prometheus metrics (`micrometer-registry-prometheus`). Hikari pool 20. WhatsApp provider `meta`; SMS still `fake` until a DLT provider is chosen. `server.forward-headers-strategy: framework` (behind Traefik). Root log level INFO. |

Choose a profile with `SPRING_PROFILES_ACTIVE=prod` (environment) or `--spring.profiles.active=prod`. Tests set their own database through `@DynamicPropertySource`.

### 6.2 Environment variables (profile `prod`)

| Variable | Example | Meaning |
|---|---|---|
| `AMRACARE_DB_URL` | `jdbc:postgresql://10.70.0.2:5432/amracare` | db-1 over WireGuard |
| `AMRACARE_REPORTS_DB_URL` | `jdbc:postgresql://10.70.0.3:5432/amracare` or empty | DEV-062: the replica (db-2) for reports; empty without one (reports read the primary) |
| `AMRACARE_DB_PASSWORD` | (secret) | Password of `amracare_app` |
| `AMRACARE_DB_OWNER_PASSWORD` | (secret) | Password of `amracare_owner`, used only by Flyway at startup |
| `AMRACARE_ISSUER_URI` | `https://login.amracare.in/realms/amracare` | Keycloak realm URL; tokens must carry this `iss` |
| `AMRACARE_JWK_SET_URI` | `http://keycloak:8080/realms/amracare/protocol/openid-connect/certs` | Where the backend fetches Keycloak's signing keys, inside app-1 (no trip through the internet) |
| `AMRACARE_RABBIT_HOST` | `rabbitmq` | RabbitMQ host (port 5672), a container on app-1 |
| `AMRACARE_RABBIT_USER` / `AMRACARE_RABBIT_PASSWORD` | (secret) | RabbitMQ login |
| `AMRACARE_WA_API_VERSION` | `v23.0` | WhatsApp Cloud API (Graph API) version |
| `AMRACARE_WA_PHONE_NUMBER_ID` | `1234567890` | The WhatsApp business number's id in Meta |
| `AMRACARE_WA_ACCESS_TOKEN` | (secret) | System-user access token |
| `AMRACARE_WA_APP_SECRET` | (secret) | Meta app secret; checks webhook signatures |
| `AMRACARE_WA_VERIFY_TOKEN` | (secret) | Chosen by us; typed into Meta when the webhook is set up |
| `AMRACARE_SMS_WEBHOOK_SECRET` | (secret) | Shared with the SMS provider for inbound replies and statuses |
| `AMRACARE_EXPO_PUSH_TOKEN` | (secret, optional) | DEV-026A: only if "enhanced security for push notifications" is turned on in the Expo project; empty otherwise |
| `AMRACARE_GOTENBERG_URL` | `http://gotenberg:3000` | Internal Gotenberg; never exposed to the internet |
| `AMRACARE_PUBLIC_URL` | `https://app.<domain>` | DEV-032 (`amracare.links.public-url`, default `http://localhost:5173`): the start of links in messages to patients (prescription PDFs at `<url>/api/rx/<code>`). Ansible sets it from `web_host`; the CI environment from `DOMAIN` |
| `AMRACARE_INTERNAL_SECRET` | (secret, 32+ random characters) | Shared by the backend and Keycloak's OTP extension for `/internal/**`. Set the same value in Keycloak's environment |

Secrets never go into the repository. On the servers they are in `/etc/amracare/env/backend.env` (root only), written by Ansible from the encrypted vault (section 11a).

Profile `prod` also moves actuator to **port 8081** (`management.server.port`) with `health`, `info` and `prometheus` exposed; Traefik never routes that port, and `SecurityConfig` lets `/actuator/health/**` and `/actuator/prometheus` through without a token.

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
| `amracare_app` | The running application | Only what each migration grants. Today: `SELECT` on `tenant`; `SELECT, INSERT, UPDATE` on `facility`, `patient`, `number_series_config`, `number_series`, `idempotency_key`, `event_publication`; `SELECT, INSERT` on `audit_event`, `access_log`, `processed_message`; `SELECT, INSERT, UPDATE` on `notification_message`; `SELECT, INSERT` on `notification_ref`; `SELECT, INSERT, DELETE` on `notification_opt_out` (the only `DELETE`: a START reply removes an opt-out); DEV-026A: `SELECT, INSERT, UPDATE` on `notification_setting` and `patient_device`, `SELECT, INSERT` and `UPDATE (read_at, push_status)` on `app_message`. Later tables: see each migration. No right to create tables. |

The database is `amracare`, owned by `amracare_owner`. Local password for both roles: `amracare`.

### 7.2 Migrations

Flyway runs on startup as `amracare_owner`. Files are `V<n>__<name>.sql` in `backend/src/main/resources/db/migration`. **Never edit a migration that has been merged**; add a new one.

| Version | File | Creates |
|---|---|---|
| 1 | `V1__tenancy.sql` | `current_tenant()`, `tenant`, `facility`, `patient`, row-level security on all three, grants |
| 2 | `V2__audit.sql` | `audit_event`, `access_log` (monthly partitions), `ensure_audit_partitions()`, append-only triggers, row-level security, grants |
| 3 | `V3__number_series.sql` | `number_series_config`, `number_series`, row-level security, grants |
| 4 | `V4__idempotency.sql` | `idempotency_key`, row-level security, grants |
| 6 | `V6__notifications.sql` | `notification_message` (row-level security), `notification_ref` and `notification_opt_out` (system tables), grants |
| 7 | `V7__platform_tenant.sql` | The platform tenant row (`PlatformTenant.ID`, "AmraCare platform") |
| 8 | `V8__patient_registration.sql` | Extension `pg_trgm`; function `amracare_name_key(text)`; new `patient` columns (below) with the generated `name_key`; indexes on phone, `name_key` (GIN trigram) and `newborn_of`; read-only policies `patient_by_verified_phone` and `tenant_of_verified_phone` (7.3) |
| 9 | `V9__guardian_links.sql` | `patient.lacks_capacity`, `capacity_note`; table `patient_link`; the V8 phone policy replaced by one for patients who decide for themselves; policies `guardian_link_by_verified_phone`, `patient_by_guardian_phone`, `tenant_of_guardian_phone` (7.3, 9g) |
| 10 | `V10__doctor_schedules.sql` | Tables `doctor`, `schedule_rule`, `schedule_exception` (below); tenant isolation and grants without DELETE |
| 11 | `V11__appointments.sql` | Tables `appointment`, `waitlist_entry` (tenant-isolated, no DELETE) and `waitlist_offer_timer` (ids and times only, not tenant-scoped, for the offer job) |
| 29 | `V29__devices.sql` | DEV-046: `device` (name, kind, branch, SHA-256 of its secret, ACTIVE or REVOKED with time and reason, last use, wiped), `device_code` (SHA-256 of one-time codes, 10 minutes, used once), `device_setting` (whether staff need a registered device). Tenant-isolated, no DELETE; the secret and the hospital cannot be changed |
| 30 | `V30__offline_sync.sql` | DEV-043: `device.number` (1–1295, unique per hospital, filled in for existing devices) and `device.last_seq`; `sync_command` (every applied or rejected command, its result and who did it on the counter, unique per device and `seq`; SELECT and INSERT only); `sync_conflict` (FIELD or DUPLICATE, server and device values, OPEN until KEPT, USED_DEVICE or NOTED; only the status and who settled it can change). Tenant-isolated |
| 31 | `V31__dashboard.sql` | DEV-044: `dash_day` (per branch and Indian day: new patients, OPD tokens, seen, no-show, consultations, bills, billed, of which pharmacy, discounts, cancellations, cash, UPI, card, refunds), `dash_doctor_day`, `dash_now` (dues, bills with dues, advances held), all tenant-isolated; the app may recompute the figures but not change the keys or delete. `dash_tenant`: the hospitals to refresh (ids and times only; filled with every existing hospital) |
| 32 | `V32__privacy.sql` | DEV-045: `privacy_setting` (grievance officer, contact, website, record years ≥ 3, bill years ≥ 6, service providers), `privacy_notice` (versions × en/mr/hi, insert-only), `consent_event` (insert-only ledger with `seq` order: purpose CARE, MESSAGES or OFFERS, given or withdrawn, notice version and language, channel, who), `data_request` (kind, details, channel, who asked, identity check, due on, status; only the answer can change, once, and never without an identity check); `patient.restricted_at`, `patient.erase_after`. Tenant-isolated, no DELETE |
| 33 | `V33__patient_web.sql` | DEV-047: `token_link` (a token's status link: SHA-256 of the code, expiry, last seen), `booking_link` (a branch's public booking link: name, SHA-256, stopped), `web_booking` (a booking waiting for its code: slot, name, mobile, age, sex, language, SHA-256 of the code, tries, expiry, outcome); policies `token_link_by_code` and `booking_link_by_code` (`app.link_code`); appointment source `WEB`. Tenant-isolated, no DELETE; codes, expiry and details never change |
| 34 | `V34__support_access.sql` | DEV-048: `support_grant` (an owner's approval for AmraCare support: reason, scope SYSTEM or PATIENTS, SHA-256 of the one-time code, created by, ends at most 72 hours later, claimed by one engineer, revoked, last used); policies `support_grant_by_code` (`app.support_code`) and `support_grant_by_engineer` (`app.support_engineer`). Tenant-isolated, no DELETE; only the claim, revoke and last-used columns can change |
| 35 | `V35__data_export.sql` | DEV-049: `export_setting` (the alert name, mobile and language per hospital) and `data_export` (reference, kind, with contact, branch, reason, who and when, expiry at most 15 minutes later, the mobile alerted, and once downloaded: when, rows and SHA-256, all three together). Tenant-isolated, no DELETE; only the settings and the download columns can change |
| 36 | `V36__onboarding.sql` | DEV-020: `tenant` gets `code` (unique short name, never changed; a random one for hospitals made outside signup), `status` (PENDING, ACTIVE), `kind`, `phone` and INSERT for the app role under its own id; `facility` gets `address`, `phone`, `registration_number`, `active` and a unique name; `department`; `doctor.department_id`; `staff_member` (each staff login: Keycloak id, unique username, name, mobile, roles from the seven hospital roles, branches, status INVITED/ACTIVE/DISABLED, linked doctor); `tenant_signup` (a signup waiting for its code); `signup_limit` (per mobile, seen only with `app.signup_phone`). No DELETE |
| 37 | `V37__staff_invites.sql` | DEV-021: `staff_invite` (SHA-256 of the link's code, staff member, language, at most 72 hours, used); policy `staff_invite_by_code` (`app.invite_code`); `staff_member.disabled_reason` (required exactly when DISABLED) and `joined_at`. Tenant-isolated, no DELETE |
| 41 | `V41__housekeeping.sql` | DEV-052: `housekeeping_task` (branch, bed, reason TRANSFER/DISCHARGE, requested at/by, done at/by together and never before the request; one open task per bed). Updates only to the done columns; tenant-isolated, no DELETE |
| 42 | `V42__ward_medicines.sql` | DEV-053: `ward_medication_order` (admission, drug, dose, route, frequency, start to the minute; updates only to the stop columns) and `medication_administration` (insert-only: slot, status GIVEN/HELD/REFUSED/NOT_AVAILABLE, wristband scanned or the reason it was not; GIVEN needs one of them, anything else a note; one dose per order and slot). Tenant-isolated, no DELETE |
| 43 | `V43__ipd_charges.sql` | DEV-054: `ipd_charge` (an admission's charge lines; kind CONSUMABLE for now, with item, batch, location and the matching stock movement; signed quantity and amount; a reversing line points at its line, has a reason and is negative; one line per movement, each line reversed once). Insert-only, tenant-isolated, no DELETE |
| 44 | `V44__ward_indents.sql` | DEV-055: `substore_par` (per ward store and item: supplier, minimum, par above it; switched off, never deleted), `ward_indent` (numbered; OPEN, ISSUED or CANCELLED with who and when, a cancel with a note; one open per ward store and supplier), `ward_indent_line` (one per item; asked, issued, by the par level or by hand). Tenant-isolated, no DELETE |
| 45 | `V45__bed_charges.sql` | DEV-056: `ipd_setting` (per branch: bed-day rule, minimum hours); `admission.bed_day_rule`, `admission.min_stay_hours` (copied at admission; earlier admissions calendar days); `ipd_charge` kind BED with `bed_day`, `bed_day_start`, `bed_seq`, `charge_item_id`, `bed_class_id` (one unit, one live line per day and posting); `ipd_tenant` (system table of hospitals with in-patients, filled from existing admissions) |
| 46 | `V46__ipd_running_bill.sql` | DEV-057: `ipd_setting.low_deposit_paise` (₹5,000); `ipd_deposit_alert` (insert-only: each drop below the level and each return, numbered per stay, with what was left and how many were told); `family_link` (the family's link: phone, language, the code's SHA-256 only, 30 days, stoppable; policy `family_link_by_code`) |
| 47 | `V47__ipd_packages.sql` | DEV-058: `ipd_package` (per branch: code, name, price, tax category, SAC, bed days, bed classes, consumables allowance, included items as JSON; switched off, never deleted), `admission_package` (a copy of the terms on a stay; one live at a time), `ipd_absorption` (the owner's approval that the hospital bears a line outside the package: insert-only, once a line, with a reason) |
| 48 | `V48__discharge.sql` | DEV-059: `discharge_summary_version` (insert-only versions; one signed per stay, with its time and template version); `admission.discharge_type` (set exactly when discharged); `patient.deceased_at`, `patient.deceased_admission_id`; `notification_message.status` gains `skipped_deceased` |
| 49 | `V49__ipd_final_bill.sql` | DEV-060: `payer`, `preauth` (one per stay), `preauth_decision` (insert-only answers); `bill.admission_id` (one bill per stay not cancelled); `bill_line.source` gains `IPD`, `bill_line.patient_only`; `bill_payer_share` (insert-only, once per final bill) |
| 50 | `V50__coverage.sql` | DEV-070: `payer_plan`, `patient_coverage` (ended, never edited; a trigger keeps an ended one unchanged), `preauth.coverage_id` |
| 51 | `V51__preauth_workflow.sql` | DEV-071: `preauth_document_item` (the hospital's papers), `preauth_document` (a stay's checklist), `preauth_request` (insert-only), `preauth_decision.request_id` |
| 57 | `V57__payroll.sql` | DEV-079: `payroll_setting`, `payroll_staff`, `salary_structure` (insert-only), `payroll_run`, `payslip` (insert-only) |
| 58 | `V58__staff_licences.sql` | DEV-080: `staff_licence` (insert-only; a renewal is a new row), `role_hold` (no RLS: tenant, user, role, held; read on every request), `licence_tenant` (job registry) |
| 59 | `V59__tally_export.sql` | DEV-082: `tally_setting` (company, ledger names as JSON, version), `tally_export` (insert-only log of periods exported, at most 92 days) |
| 60 | `V60__patient_login_deletion.sql` | DEV-090: `patient_login_deletion` (platform-wide, no tenant: a patient's request from the app to delete their AmraCare login; one open per login; done by operations) |
| 61 | `V61__refills.sql` | DEV-091: `refill_request` (insert-only: the prescription and version, the number that asked, a note), `refill_event` (insert-only steps: APPROVED, DECLINED with its reason, READY, COLLECTED, CANCELLED) |
| 62 | `V62__home_readings.sql` | DEV-092: `home_reading` (insert-only BP or sugar from the patient app, numbers checked), `home_reading_removed` (a reading taken off) |
| 63 | `V63__teleconsultations.sql` | DEV-095: `teleconsult` (insert-only start: doctor, registration, mode, who started it, first consult, identity check, consent), `teleconsult_end` (insert-only record of the call) |
| 64 | `V64__lab_analysers.sql` | DEV-096: `lab_analyser`, `lab_analyser_key` (no RLS: SHA-256 of the key to its hospital and analyser), `lab_analyser_message` (insert-only, as received), `lab_analyser_specimen` (insert-only, matched or not), `lab_analyser_attach` (a specimen attached by hand) |
| 56 | `V56__attendance.sql` | DEV-078: `attendance_setting`, `attendance_day`, `attendance_punch` (kept; only the selfie is erased), `attendance_tenant` (no RLS) |
| 55 | `V55__roster.sql` | DEV-077: `shift_template`, `roster_entry` (only cancelled), `shift_swap` |
| 54 | `V54__payout_statements.sql` | DEV-076: `payout_doctor` (engagement, PAN), `payout_setting` (TDS rates, threshold), `payout_statement` (insert-only) |
| 53 | `V53__payouts.sql` | DEV-075: `bill_line.doctor_id` (UPDATE on drafts), `payout_rule`, `payout_basis`, `payout_line`, `payout_month` (all insert-only); a trigger refuses lines in a closed month |
| 52 | `V52__claims.sql` | DEV-073: `claim`, `claim_event`, `claim_deduction`, `claim_document` (insert-only), `claims_setting`, `claim_tenant` (no RLS), `bill_payer_shortfall` (billing) |
| 40 | `V40__admissions.sql` | DEV-051: `admission` (branch, patient, IP number unique per branch, doctor, reason, admitted at/by, expected discharge, status ADMITTED/DISCHARGED with `discharged_at` exactly when discharged; one open admission per patient) and `bed_assignment` (admission, bed, start and end to the minute, who, why it ended TRANSFER/DISCHARGE, note; one open assignment per bed and per admission, EC-32). Updates only to the doctor, expected discharge, status and ending columns; tenant-isolated, no DELETE |
| 39 | `V39__wards_beds.sql` | DEV-050: `bed_class` (name unique per hospital, `charge_item_id` the ROOM charge that is its daily rate), `ward` (branch, name unique per branch, floor, kind GENERAL/ICU/MATERNITY/PAEDIATRIC/PRIVATE/OTHER), `bed` (ward, class, code unique per ward, status FREE/OCCUPIED/CLEANING/BLOCKED with checks: a reason exactly when BLOCKED, `occupied_since` exactly when OCCUPIED, `expected_discharge_on` only when OCCUPIED, a switched-off bed only FREE or BLOCKED). Updates only to state, class and on/off columns; tenant-isolated, no DELETE |
| 38 | `V38__abha_self_registration.sql` | DEV-024: `patient` gets an ABHA number format check (malformed old values cleared), `abha_address`, `abha_status` (NONE exactly when neither is given), `registered_via`; `encounter.care_context_id` (unique, made by a default); `selfreg_link` (a branch's QR: SHA-256, stopped, last seen; policy `selfreg_link_by_code` with `app.selfreg_code`); `selfreg_request` (a self-registration waiting for its code: answers, SHA-256 of the code, tries, at most 10 minutes, outcome). Tenant-isolated, no DELETE |
| 28 | `V28__allocations_credit_notes_refunds.sql` | DEV-042: `payment.patient_id` (filled from the bill) and `bill_id` optional (an advance); one UPI advance waiting per patient and branch; `payment_allocation` (insert-only ledger: part of a payment to a bill, a refund or a refund request, negative to move it back; filled for DEV-041's payments); `bill_credit_note` (DISCOUNT or CANCEL, REQUESTED/APPROVED/REJECTED, a discount decided by someone else, one CANCEL per bill, number when approved) and `bill_credit_note_rate` (GST by rate); `refund_request` (bank transfer: account number 9-18 digits, IFSC checked, decided by someone else, PAID with its refund); `refund` gains `patient_id`, `request_id`, `bank_reference` and BANK_TRANSFER; `billing_setting` (cash refund limit per branch). Tenant-isolated, no DELETE; UPDATE only of states and decisions |
| 27 | `V27__payments.sql` | DEV-041: `payment` (cash, card, UPI, credit note; PENDING, PAID or FAILED; paid exactly when it has a receipt number and time; only UPI waits; UPI has the gateway's order id, unique, and its payment id, unique; one PENDING per bill; UPDATE of the state columns only, never the amount), `payment_ref` (gateway order id → hospital and payment, for webhooks; no row security, like `notification_ref`; UPDATE of `open` only), `refund` (cash, for a bill or a credit note, insert-only); tenant-isolated, no DELETE |
| 26 | `V26__billing.sql` | DEV-040: `charge_item` (code and name unique, price with GST, tax category, SAC; UPDATE of everything but the code), `bill` (draft, final or cancelled; number only when final, ≤ 16 characters, unique; payable whole rupees; round-off −50 to +50 paise), `bill_line` (taxable + CGST + SGST = amount; UPDATE of `removed` and `released` only; a dispensed line on at most one bill that is not cancelled); tenant-isolated, no DELETE |
| 25 | `V25__reorder_and_alerts.sql` | DEV-039: `pharmacy_setting.expiry_alert_days` (7–365, default 90); `stock_reorder_level` (per branch and item: level, order-up-to never below it, the pack to order in); tenant-isolated, no DELETE |
| 24 | `V24__returns_and_counts.sql` | DEV-038: `pharmacy_setting` (return window per hospital), `dispense_return` and `dispense_return_line` (insert-only; credit note number unique), `stock_count` (one open or submitted per location, a partial unique index; UPDATE of status and decision only), `stock_count_line` (UPDATE of `counted_units` only); tenant-isolated, no DELETE |
| 23 | `V23__dispensing.sql` | DEV-037: `stock_location` kind may be `QUARANTINE` (the check replaced); `stock_batch_recall` (one per batch, insert-only), `dispensation` (insert-only; number unique; patient, doctor and registration number as they read, for the H1 register), `dispensation_line` (insert-only; item name and schedule as they were; prescribed drug and its name with the reason when substituted), `dispense_alert` (one per prescription and new version; UPDATE of the resolution only), `stock_write_off` (UPDATE of the decision only); tenant-isolated, no DELETE |
| 22 | `V22__purchases.sql` | DEV-035: `supplier` (name unique, GSTIN checked), `purchase_order` (number unique; UPDATE of status, cancel columns, version), `purchase_order_line` (UPDATE of `received_units` only), `grn` (insert-only; number unique; one supplier invoice once, any case), `grn_line` (insert-only), `stock_item_cost` (average cost per branch and item; UPDATE of the average only); tenant-isolated, no DELETE |
| 21 | `V21__stock_ledger.sql` | DEV-036: `stock_balance` (one row per location and batch; `qty_units` never below zero by a check; UPDATE of `qty_units`, `updated_at` only), `stock_movement` (the ledger, insert-only, signed quantity and the balance after), `stock_pending_issue` (EC-30; UPDATE of `settled_at`, `settled_group` only); tenant-isolated, no DELETE |
| 20 | `V20__stock_items.sql` | DEV-034: `stock_location`, `stock_item` (one per medicine; name unique; base unit fixed: not in the UPDATE grant), `stock_pack` (pack sizes unique per item; size fixed), `stock_batch` (batch number unique per item; never changed); tenant-isolated, no DELETE |
| 19 | `V19__lab_orders.sql` | DEV-033: `lab_test` (code unique per hospital; UPDATE of name, category, sample, active only), `lab_order`, `lab_order_item` (UPDATE of status and the cancel columns only), `lab_result` (insert-only file, ≤ 10 MB, PDF/JPEG/PNG, UNIQUE (item, upload id), corrections point at the result they replace), `lab_result_review` (one per result); all tenant-isolated, no DELETE |
| 18 | `V18__prescription_documents.sql` | DEV-032: `prescription_document` (one PDF per signed version and language, bytea ≤ 5 MB) and `prescription_link` (code SHA-256 unique, expiry, message); tenant-isolated, SELECT and INSERT only; policies `link_by_code` and `document_by_link` open one link and its PDF when `app.rx_code` holds the code's hash |
| 17 | `V17__drugs_prescriptions.sql` | DEV-031: `drug` (tenant-isolated; same name, brand, strength and form unique; child range both or neither; app role SELECT, INSERT and UPDATE of the editable columns, no DELETE), `prescription`, `prescription_version`, `prescription_item` (tenant-isolated, SELECT and INSERT only) |
| 16 | `V16__encounters_notes.sql` | DEV-030: tables `encounter` and `clinical_note_version` (tenant-isolated; app role SELECT and INSERT only, so a signed note can never change; one encounter per token; UNIQUE (encounter, version); a version needs at least one field) |
| 15 | `V15__vitals.sql` | DEV-029: table `vitals` (tenant-isolated; value limits as checks; blood pressure both or neither, upper above lower; at least one value; app role SELECT, INSERT and UPDATE of the void columns only) |
| 14 | `V14__queue_display.sql` | DEV-028: table `queue_display` (tenant-isolated; policies `display_by_code` and `display_seen_by_code` for the link's hash; app role SELECT, INSERT, UPDATE of `revoked_at`, `revoked_by`, `last_seen_at` only) |
| 13 | `V13__token_queue.sql` | DEV-027: tables `queue_session` and `queue_token` (tenant-isolated, no DELETE; unique token number per session, one CALLED token per session, one live token per patient per session); `appointment.source` may be `MOVED` |
| 12 | `V12__app_notifications.sql` | DEV-026A: `notification_message` may have channel `app` and status `skipped_no_app`; tables `notification_setting` (tenant-isolated), `patient_device` (system table, no DELETE) and `app_message` (tenant-isolated plus read and mark-read by the verified phone; the app role may update only `read_at` and `push_status`) |
| 5 | `V5__events.sql` | `event_publication` (Modulith outbox, v2 structure), `processed_message` (inbox), grants. No row-level security (system tables; see 9a) |

### 7.3 Row-level security (tenant isolation, EC-66)

- `current_tenant()` returns `current_setting('app.tenant_id', true)` as a `uuid`, or `NULL` when it is not set or empty.
- Every tenant table has `tenant_id uuid NOT NULL`, `ENABLE` and `FORCE ROW LEVEL SECURITY`, and the policy `tenant_isolation`: `USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())`.
- **Fails closed**: with no tenant set, `tenant_id = NULL` is never true, so queries return no rows and inserts are refused.
- `tenant` itself has policy `tenant_self` (`id = current_tenant()`): a session sees only its own hospital.
- **Patient-app exception (V8, DEV-022; narrowed in V9, DEV-023):** since V9, `patient_by_verified_phone` opens only records of patients who decide for themselves (18 or older by India's date, not `lacks_capacity`); children and patients who cannot decide are opened only through `patient_link` rows with that phone that are guardian, active, consented and identity-checked (`guardian_link_by_verified_phone`, `patient_by_guardian_phone`, `tenant_of_guardian_phone`; the last two test that the setting is present first, so staff queries never run their subqueries). Originally: two extra `FOR SELECT` policies open rows by the verified phone instead of the hospital: `patient_by_verified_phone` (`phone = app.patient_phone`) and `tenant_of_verified_phone` (hospitals holding such a patient). Only `PatientRecords` and (since DEV-026A, for `app_message`) `AppInbox` set `app.patient_phone`, from the verified token, for one transaction. They never allow writes (insert, update and delete still need the hospital), and an empty or missing setting matches nothing. `run_rls_check.sh` checks this.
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
| `created_at` | timestamptz NOT NULL | Registration time |
| `sex` | text | `MALE`, `FEMALE`, `OTHER`, `UNKNOWN` (V8; set for every record registered through the API) |
| `birth_date` | date | For an age only: 1 January of the estimated year (EC-05) |
| `birth_date_estimated` | boolean NOT NULL | Default false; true when only the age was known. Dose checks for children then use weight only |
| `phone_relation` | text | Whose number `phone` is: `SELF, PARENT, SPOUSE, CHILD, RELATIVE, OTHER`. Phone is **not unique**: families share one (EC-01); index `(tenant_id, phone)` |
| `preferred_language` | text NOT NULL | `en`, `mr` (default), `hi`: for messages |
| `locality` | text | Area or village |
| `unknown` | boolean NOT NULL | Unknown emergency patient with a temporary number (EC-04); false once identified |
| `newborn_of` | uuid → `patient(id)` | The mother, for a baby registered before naming (EC-06) |
| `merged_into`, `merged_at` | uuid → `patient(id)`, timestamptz | Set when merged into another record (EC-02); cleared by unmerge. Never points to itself |
| `registered_facility_id` | uuid → `facility(id)` | Branch where registered |
| `updated_at` | timestamptz | |
| `version` | int NOT NULL | Optimistic lock: every change adds 1; a change with an old version is refused |
| `name_key` | text, generated | `amracare_name_key(full_name)`, stored; GIN trigram index. See 9f |
| `lacks_capacity` | boolean NOT NULL | V9: the patient cannot make decisions; then like a child they need a guardian (9g) |
| `capacity_note` | text | Why, and who assessed it; required when `lacks_capacity` |

`doctor`, `schedule_rule`, `schedule_exception` (V10, DEV-025; tenant-isolated, no DELETE; times are India's local time):

| Table | Columns | Notes |
|---|---|---|
| `doctor` | `id`, `tenant_id`, `full_name`, `specialty`, `qualification`, `registration_number`, `user_id` (staff login, unique per hospital; linked by staff management, DEV-021), `slot_minutes` (3–120, default 10), `active`, `created_at`, `updated_at`, `version` | Inactive doctors keep their history |
| `schedule_rule` | `doctor_id`, `facility_id`, `weekday` (ISO 1–7), `start_time`, `end_time`, `slot_minutes`, `max_patients`, `room`, `valid_from`, `valid_to`, `created_by`, `ended_by`, `version` | Weekly timetable. `end_time` not after `start_time` = past midnight (EC-16). Never `start = end`. `valid_to = valid_from - 1` = withdrawn before its first day |
| `schedule_exception` | `doctor_id`, `kind` (`LEAVE`, `CANCEL`, `CHANGE`, `EXTRA`), `facility_id` (leave: null = every branch), `rule_id` (CANCEL, CHANGE), `from_date`, `to_date` (one day except LEAVE), `start_time`, `end_time`, `slot_minutes` (CHANGE, EXTRA), `max_patients`, `room`, `reason`, `created_by`, `undone_at`, `undone_by`, `undo_reason`, `version` | Checks keep each kind's fields complete. Undone rows stay |

`appointment`, `waitlist_entry`, `waitlist_offer_timer` (V11, DEV-026):

| Table | Columns | Notes |
|---|---|---|
| `appointment` | `facility_id`, `doctor_id`, `patient_id`, `session_key`, `session_date`, `slot_start` (local `timestamp`), `slot_minutes`, `source`, `status` (`BOOKED`, `ARRIVED`, `CANCELLED`), `note`, `booked_at`, `booked_by`, `arrived_at`, `arrived_on_time`, `cancelled_at`, `cancelled_by`, `cancel_reason`, `version` | Unique among not-cancelled rows: one per slot (`appointment_one_per_slot`, so two desks cannot both book it) and one per patient per session. Never deleted: "delete" is a cancel with a reason |
| `waitlist_entry` | `facility_id`, `doctor_id`, `patient_id`, `session_key`, `session_date`, `status` (`WAITING`, `OFFERED`, `BOOKED`, `DECLINED`, `EXPIRED`, `REMOVED`), `note`, `created_at`, `created_by`, `offer_slot_start`, `offered_at`, `offer_expires_at`, `resolved_at`, `resolved_by`, `resolve_reason`, `appointment_id`, `version` | One active entry per patient per session; **one open offer per slot** (`waitlist_one_offer_per_slot`) |
| `waitlist_offer_timer` | `entry_id`, `tenant_id`, `expires_at`, `done` | Only ids and times, so `OfferTimer` can find due offers in every hospital; it then works in that hospital's scope |

`patient_link` (V9, DEV-023; tenant-isolated, no DELETE): one person related to a patient, read as "*name* is the patient's *relation*".

| Column | Type | Notes |
|---|---|---|
| `id`, `tenant_id` | uuid | |
| `patient_id` | uuid → `patient` | The record the link is made on |
| `related_patient_id` | uuid → `patient` | The person, when registered; else only `name` and `phone`. One active link per pair (`patient_link_one_active`); never to itself |
| `name`, `phone` | text | The person's name and mobile (copied from their record when left out) |
| `relation` | text | `Relation` (5.12) |
| `guardian` | boolean | May decide and consent for the patient and use the app for them, while the patient needs a guardian |
| `consent_method`, `identity_checked`, `consent_at`, `consent_by` | | The guardian's consent (DPDP Act s.9, Rules 10, 11): how, that staff saw an identity document showing an adult, when, by whom. All set together |
| `note` | text | |
| `created_at`, `created_by` | | |
| `ended_at`, `ended_by`, `end_reason` | | A link is ended with a reason, never deleted |
| `version` | int | |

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

`idempotency_key` (row-level security; one row per hospital, user and key)

| Column | Type | Notes |
|---|---|---|
| `tenant_id`, `user_id`, `key` | uuid, text, text | PK; key check `^[A-Za-z0-9_-]{8,128}$` |
| `request_hash` | text NOT NULL | SHA-256 of method, path, query and body |
| `method`, `path` | text NOT NULL | |
| `state` | text NOT NULL | `in_progress`, `completed` or `failed` |
| `response_status`, `response_type`, `response_body` | int, text, bytea | The kept response |
| `created_at`, `updated_at` | timestamptz NOT NULL | Index on `created_at` for the cleanup job |

`event_publication` (Spring Modulith outbox; columns exactly as Modulith 2.2 "v2" expects)

| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | |
| `listener_id` | text NOT NULL | Which listener or externalizer |
| `event_type` | text NOT NULL | Java class name |
| `serialized_event` | text NOT NULL | JSON; hash index |
| `publication_date` | timestamptz NOT NULL | |
| `completion_date` | timestamptz | NULL until handled; index |
| `status`, `completion_attempts`, `last_resubmission_date` | text, int, timestamptz | Managed by Modulith |

`processed_message` (inbox): `consumer` text, `message_id` uuid (PK together), `processed_at` timestamptz (indexed).

`notification_message` (row-level security; one row per message a hospital asked to send)

| Column | Type | Notes |
|---|---|---|
| `id` | uuid PK | |
| `tenant_id` | uuid NOT NULL → `tenant(id)` | |
| `patient_id` | uuid | Optional |
| `phone` | text NOT NULL | E.164, check `^\+91[6-9][0-9]{9}$` |
| `template_code`, `language`, `category` | text NOT NULL | `language` in en / mr / hi; `category` in otp / required / service / marketing |
| `params` | jsonb NOT NULL | Template parameters |
| `dedup_key` | text | Unique per tenant |
| `throttle_group` | text | From the template |
| `status` | text NOT NULL | `queued`, `sent`, `delivered`, `read`, `failed`, `skipped_opt_out`, `skipped_throttled`, `skipped_no_app` (DEV-026A) |
| `channel` | text | `whatsapp`, `sms` or `app` (DEV-026A), once sent |
| `provider_id` | text | Provider's message id |
| `fallback_reason` | text | Why WhatsApp was not used, e.g. `not-on-whatsapp`, `whatsapp-131026` |
| `error` | text | For `failed` |
| `created_at`, `updated_at` | timestamptz NOT NULL | Indexes `(tenant_id, phone, throttle_group, created_at)`, `(tenant_id, patient_id, created_at)` |

`notification_ref` (system table): `provider_id` text PK, `tenant_id`, `message_id`, `channel`, `created_at`. Lets webhooks, which carry no hospital, find the message.

`notification_opt_out` (system table): `phone`, `channel` (PK together), `source` (`reply-stop`, ...), `created_at`. Platform-wide, because the sender number is AmraCare's.

DEV-026A (V12): `notification_message.status` may also be `skipped_no_app`, and `channel` may be `app`.

`notification_setting` (tenant): `tenant_id` PK, `fallback` (`NONE`, `SMS`, `WHATSAPP_SMS`), `updated_at`, `updated_by`. No row means `NONE`. App role: SELECT, INSERT, UPDATE.

`patient_device` (system table, like `notification_opt_out`: one app login per number serves every hospital): `id`, `phone` (+91 format), `user_id` (Keycloak subject), `push_token` UNIQUE, `platform` (`android`, `ios`), `created_at`, `last_seen_at`, `disabled_at`, `disabled_reason` (`signed-out`, `DeviceNotRegistered`). Partial index on `phone` where not disabled. App role: SELECT, INSERT, UPDATE (never DELETE: devices are turned off).

`app_message` (tenant): `id`, `tenant_id`, `notification_id` UNIQUE (the `notification_message` it came from), `patient_id`, `phone`, `hospital` (shown as the title), `template_code`, `category`, `body` (rendered in the patient's language), `created_at`, `read_at`, `push_status`. Policies: `tenant_isolation`; `app_message_by_verified_phone` (`FOR SELECT`, `phone = app.patient_phone`); `app_message_read_by_verified_phone` (`FOR UPDATE`, same test in `USING` and `WITH CHECK`). Grants: SELECT, INSERT, and UPDATE of `read_at` and `push_status` only.

DEV-027 (V13), both tenant-isolated, app role SELECT, INSERT, UPDATE (no DELETE):

`queue_session`: PK (`tenant_id`, `session_key`), `session_date` (the day the session starts), `facility_id`, `doctor_id`, `next_number` (1–9999, the counter, EC-10), `late_minutes`, `late_count` (delay notices sent), `moved_to` (session key, EC-11), `move_reason`, `version` (+1 on every change), `updated_at`. Created on first use of a session's queue.

`drug` (DEV-031, V17, tenant): `id`, `tenant_id`, `generic_name` (1–120), `brand_name`, `form`, `strength` (as printed, 1–60), `dose_unit`, `mg_per_unit` (mg of the first ingredient in one dose unit), `ingredients` text[] (1–10, lower case), `classes` text[] (≤ 10, lower case), `child_mg_per_kg_day_min`/`_max`, `adult_max_mg_day`, `default_route`, `active`, `version`, `created_at`/`_by`, `updated_at`/`_by`. Unique index on (tenant, lower generic, lower brand or '', lower strength, form).

`prescription` (DEV-031): `id`, `tenant_id`, `facility_id`, `encounter_id` (UNIQUE: one per visit), `patient_id`, `created_at`, `created_by`. `prescription_version`: `id`, `tenant_id`, `prescription_id`, `version` (UNIQUE with the prescription), `status` (`DRAFT`, `SIGNED`), `written_at` (signing time for SIGNED), `written_by`, `written_by_name`, `reason` (≤ 500), `weight_kg`, `weight_at`, `age_months` (what the checks used). `prescription_item`: `id`, `tenant_id`, `version_id`, `line` (1–30, UNIQUE with the version), `drug_id`, `drug_name`, `form`, `strength`, `ingredients` (copied, so later list edits do not change old prescriptions or the duplicate check), `dose` numeric(10,3), `dose_unit`, `frequency`, `duration_days` (1–365, null: until told), `route`, `timing`, `instructions` (≤ 300), `issues` jsonb (the checks' findings when saved), `override_reason` (≤ 300). All insert-only.

`stock_location` (DEV-034, V20, tenant): `id`, `tenant_id`, `facility_id`, `name` (unique per branch, any case), `kind` (`STORE`, `DISPENSARY`, `WARD`), `active`, `version`, `created_*`, `updated_*`. `stock_item`: `id`, `tenant_id`, `drug_id` (for medicines only; unique), `name` (unique), `kind`, `base_unit`, `allow_loose`, `schedule` (`NONE`, `G`, `H`, `H1`, `X`), `hsn_code` (4–8 digits), `gst_rate` (0–40), `active`, `version`, `created_*`, `updated_*`. `stock_pack`: `id`, `tenant_id`, `item_id`, `name`, `units` (base units, 1–1,00,000; unique per item), `barcode` (unique per hospital), `active`, `created_*`. `stock_batch`: `id`, `tenant_id`, `item_id`, `batch_no` (unique per item, any case), `expiry_date` (last day of the printed month), `mrp_paise`, `mrp_pack_id`, `manufacturer`, `created_*`.

`stock_balance` (DEV-036, V21, tenant): primary key (`location_id`, `batch_id`), `tenant_id`, `item_id`, `qty_units` (≥ 0), `updated_at`. `stock_movement`: `id`, `tenant_id`, `facility_id`, `location_id`, `item_id`, `batch_id`, `kind`, `qty_units` (signed, never 0), `balance_after` (≥ 0), `unit_cost_paise` (numeric, receipts), `reason`, `ref_type` (`opening`, `issue`, `adjust`, `transfer`, `emergency`, `pending`; later `grn`, `dispense`), `ref_id`, `group_id` (the movements of one request), `at`, `by_user`, `by_name`. `stock_pending_issue`: `id`, `tenant_id`, `facility_id`, `location_id`, `item_id`, `qty_units` (> 0), `reason`, `patient_id`, `flagged_at`, `flagged_by`, `flagged_name`, `settled_at`, `settled_group` (both set or both empty).

`supplier` (DEV-035, V22, tenant): `id`, `tenant_id`, `name` (unique, any case), `gstin`, `phone` (10 digits), `address`, `active`, `version`, `created_*`, `updated_*`. `purchase_order`: `id`, `tenant_id`, `facility_id`, `number` (`PO/26-27/000001`), `supplier_id`, `status`, `note`, `ordered_at`, `ordered_by`, `ordered_name`, `cancelled_at`, `cancel_reason`, `version`. `purchase_order_line`: `id`, `tenant_id`, `order_id`, `line_no`, `item_id`, `pack_id`, `qty_packs`, `rate_paise` (expected, before GST), `received_units`. `grn`: `id`, `tenant_id`, `facility_id`, `number` (`GRN/26-27/000001`), `supplier_id`, `order_id`, `location_id`, `invoice_no` (unique per supplier, any case), `invoice_date`, `total_paise` (GST included), `group_id` (its stock movements), `received_at`, `received_by`, `received_name`. `grn_line`: `id`, `tenant_id`, `grn_id`, `line_no`, `order_line_id`, `item_id`, `batch_id`, `pack_id`, `qty_packs`, `free_packs`, `units`, `free_units`, `rate_paise` (one pack before discount and GST), `discount_pct`, `gst_rate`, `amount_paise` (after discount, with GST), `unit_cost_paise` (amount ÷ all units, numeric). `stock_item_cost`: primary key (`facility_id`, `item_id`), `tenant_id`, `avg_unit_cost_paise` (numeric, 4 decimals), `updated_at`.

`stock_batch_recall` (DEV-037, V23, tenant): `id`, `tenant_id`, `batch_id` (unique), `reason`, `recalled_at`, `recalled_by`, `recalled_name`. `dispensation`: `id`, `tenant_id`, `facility_id`, `number` (`DSP/26-27/000001`), `prescription_id`, `prescription_version` (both or neither), `patient_id`, `patient_name`, `patient_number`, `doctor_name`, `doctor_reg_no`, `location_id`, `total_paise`, `group_id` (its stock movements, kind `DISPENSE`), `dispensed_at`, `dispensed_by`, `dispensed_name`. `dispensation_line`: `id`, `tenant_id`, `dispensation_id`, `line_no`, `rx_line`, `item_id`, `item_name`, `schedule`, `batch_id`, `qty_units`, `price_paise`, `substituted_drug_id`, `substituted_name`, `substitution_reason` (all three or none). `dispense_alert`: `id`, `tenant_id`, `facility_id`, `prescription_id`, `new_version`, `dispensed_version`, `created_at`, `resolved_at`, `resolved_by`, `resolved_name`, `resolution`. `stock_write_off`: `id`, `tenant_id`, `facility_id`, `location_id`, `batch_id`, `qty_units`, `reason`, `requested_at`, `requested_by`, `requested_name`, `status`, `decided_at`, `decided_by`, `decided_name`, `decision_note`, `group_id` (the write-off movement).

`pharmacy_setting` (DEV-038, V24, tenant): `tenant_id` (key), `return_window_days` (0–90), `updated_at`, `updated_by`. `dispense_return`: `id`, `tenant_id`, `facility_id`, `number` (`CN/26-27/000001`), `dispensation_id`, `location_id`, `credit_paise`, `reason`, `group_id` (its `RETURN` movements), `returned_at`, `returned_by`, `returned_name`. `dispense_return_line`: `id`, `tenant_id`, `return_id`, `dispensation_line_id`, `item_id`, `batch_id`, `qty_units`, `credit_paise`. `stock_count`: `id`, `tenant_id`, `facility_id`, `location_id`, `status`, `started_*`, `submitted_at`, `submitted_name`, `decided_at`, `decided_by`, `decided_name`, `decision_note`, `group_id` (its adjustments), `version`. `stock_count_line`: `id`, `tenant_id`, `count_id`, `item_id`, `batch_id` (unique per count), `expected_units` (the balance at the start), `counted_units`.

`stock_reorder_level` (DEV-039, V25, tenant): primary key (`facility_id`, `item_id`), `tenant_id`, `min_units` (0 = off), `target_units` (≥ `min_units`), `order_pack_id`, `updated_at`, `updated_by`. `pharmacy_setting` gained `expiry_alert_days`.

`device` (DEV-046, V29, tenant): `id`, `tenant_id`, `facility_id`, `name`, `kind`, `secret_hash`, `status`, `user_agent`, `registered_*`, `last_seen_at`, `last_seen_name`, `revoked_at`, `revoked_by`, `revoked_name`, `revoke_reason`, `wiped_at`. `device_code`: `code_hash` (key), `tenant_id`, `facility_id`, `name`, `kind`, `created_*`, `expires_at`, `used_at`, `device_id`. `device_setting`: `tenant_id` (key), `required`, `updated_*`.

`sync_command` (DEV-043, V30, tenant): `command_id` (key, made on the device), `tenant_id`, `facility_id`, `device_id`, `seq` (UNIQUE with `device_id`), `type` (`patient.register`, `patient.update`, `queue.checkin`, `bill.cash`), `status` (APPLIED, REJECTED), `result` jsonb, `error_code`, `error`, `done_at`, `done_by_name` (on the counter), `synced_at`, `synced_by`. `sync_conflict`: `id`, `tenant_id`, `facility_id`, `device_id`, `command_id`, `patient_id`, `kind` (FIELD, DUPLICATE), `field`, `server_value`, `device_value`, `detail`, `status` (OPEN, KEPT, USED_DEVICE, NOTED), `resolved_at`, `resolved_by`, `resolved_name`. `device` gains `number` and `last_seq`.

`dash_day` (DEV-044, V31, tenant): key (`tenant_id`, `facility_id`, `day`); `new_patients`, `tokens`, `seen`, `no_show`, `consultations`, `bills` (int); `billed_paise`, `pharmacy_paise`, `discount_paise`, `cancelled_paise`, `cash_paise`, `upi_paise`, `card_paise`, `refunds_paise` (bigint); `refreshed_at`. `dash_doctor_day`: key (`tenant_id`, `facility_id`, `day`, `doctor_id`); `tokens`, `seen`, `no_show`, `refreshed_at`. `dash_now`: key (`tenant_id`, `facility_id`); `dues_paise`, `dues_bills`, `advances_paise`, `refreshed_at`. `dash_tenant` (system): `tenant_id` (key), `added_at`, `refreshed_at` (null = whole history still to build), `refresh_ms`.

`privacy_setting` (DEV-045, V32, tenant): `tenant_id` (key), `officer_name`, `officer_phone`, `officer_email`, `website`, `record_years`, `bill_years`, `processors`, `updated_*`. `privacy_notice`: key (`tenant_id`, `version`, `lang`), `body`, `published_at`, `published_by`, `published_name`. `consent_event`: `id`, `seq` (identity, the order), `tenant_id`, `patient_id`, `purpose`, `action`, `notice_version`, `notice_lang`, `channel` (DESK, APP, REQUEST), `given_by` (SELF, GUARDIAN, NOMINEE), `given_by_name`, `at`, `recorded_by`, `recorded_name`. `data_request`: `id`, `tenant_id`, `facility_id`, `patient_id`, `kind` (ACCESS, CORRECTION, ERASURE, GRIEVANCE, NOMINEE), `details`, `channel`, `made_by`, `made_by_name`, `identity_check`, `received_*`, `due_on`, `status` (OPEN, DONE, REFUSED), `response`, `decided_*`, `retain_until`. `patient` gains `restricted_at`, `erase_after`.

`token_link` (DEV-047, V33, tenant): `id`, `tenant_id`, `token_id`, `code_hash` (unique), `created_at`, `expires_at`, `last_seen_at`. `booking_link`: `id`, `tenant_id`, `facility_id`, `name`, `code_hash` (unique), `created_*`, `revoked_*`, `last_seen_at`. `web_booking`: `id`, `tenant_id`, `facility_id`, `link_id`, `session_key`, `slot_start`, `full_name`, `phone`, `age_years`, `sex`, `lang`, `code_hash`, `attempts` (0–5), `created_at`, `expires_at`, `status` (PENDING, BOOKED, FAILED), `appointment_id`, `patient_id`, `finished_at`.

`support_grant` (DEV-048, V34, tenant): `id`, `tenant_id`, `reason` (5–300), `scope` (SYSTEM, PATIENTS), `code_hash` (unique), `created_at`, `created_by`, `created_name`, `ends_at` (≤ 72 h after creation), `claimed_at`/`claimed_by`/`claimed_name` (all or none), `revoked_at`/`revoked_by`, `last_used_at`. Support's views are rows in `audit_event` with actor `support:<engineer>` and `details.grant`.
`export_setting` (DEV-049, V35, tenant): `tenant_id` (key), `alert_name`, `alert_phone`, `alert_lang` (en, mr, hi), `updated_*`. `data_export`: `id`, `tenant_id`, `ref` (unique, 8 characters), `kind` (PATIENTS), `with_contact`, `facility_id` (null: all branches), `reason` (10–300), `created_at`/`created_by`/`created_name`, `expires_at` (≤ 15 minutes), `alert_phone`, `downloaded_at`/`row_count`/`file_sha256` (all or none).
`department` (DEV-020, V36, tenant): `id`, `tenant_id`, `name` (unique per hospital, any case), `active`, `created_*`. `staff_member`: `id`, `tenant_id`, `user_id` (Keycloak id, the token's `sub`), `username` (unique), `full_name`, `phone`, `roles`, `branch_ids`, `status`, `doctor_id`, `created_*`, `updated_*`, `version`. `tenant_signup` (key `tenant_id`): the signup's answers, `code_hash`, `attempts` (0–5), `created_at`, `expires_at` (≤ 15 min), `finished_at`, `user_id`. `signup_limit`: `phone`, `at`.
`staff_invite` (DEV-021, V37, tenant): `id`, `tenant_id`, `staff_id`, `code_hash` (unique), `lang`, `created_at`, `created_by`, `expires_at` (≤ 72 h), `used_at`. `staff_member` also has `disabled_reason` and `joined_at`.
`selfreg_link` (DEV-024, V38, tenant): `id`, `tenant_id`, `facility_id`, `name`, `code_hash` (unique), `created_*`, `revoked_*`, `last_seen_at`. `selfreg_request`: `id`, `tenant_id`, `facility_id`, `link_id`, `full_name`, `phone`, `age_years`, `sex`, `lang`, `locality`, `abha_number`, `abha_address`, `code_hash`, `attempts` (0–5), `created_at`, `expires_at` (≤ 10 min), `status` (PENDING, DONE, FAILED), `patient_id` (exactly when DONE), `finished_at`. `patient` adds `abha_address`, `abha_status`, `registered_via`; `encounter` adds `care_context_id`.




`payment_allocation` (DEV-042, V28, tenant): `id`, `tenant_id`, `facility_id`, `patient_id`, `payment_id`, one of `bill_id`, `refund_id`, `refund_request_id`, `amount_paise` (not 0; negative moves money back to the balance), `reason` (PAID, BALANCE, CREDIT_NOTE, CANCELLED, REFUND, REJECTED, MIGRATED), `created_at`, `created_by`. `bill_credit_note`: `id`, `tenant_id`, `facility_id`, `bill_id`, `patient_id`, `kind`, `number`, `amount_paise`, `round_off_paise`, `reason`, `status`, `requested_*`, `decided_*`, `decision_note`; `bill_credit_note_rate`: `credit_note_id`, `gst_rate`, `taxable_paise`, `cgst_paise`, `sgst_paise`, `amount_paise`. `refund_request`: `id`, `tenant_id`, `facility_id`, `patient_id`, `bill_id`, `amount_paise`, `reason`, `account_name`, `account_number`, `ifsc`, `status`, `requested_*`, `decided_*`, `decision_note`, `refund_id`. `billing_setting`: `facility_id` (key), `tenant_id`, `cash_refund_limit_paise`, `updated_*`. DEV-042 added `payment.patient_id` and `refund.patient_id`, `request_id`, `bank_reference`.

`payment` (DEV-041, V27, tenant): `id`, `tenant_id`, `facility_id`, `bill_id`, `number` (receipt, set when paid), `method`, `amount_paise`, `status`, `gateway` (`fake`, `cashfree`), `gateway_order_id` (`AC` + the payment id without dashes), `gateway_payment_id`, `card_reference`, `credit_note_id` (→ `dispense_return`), `created_*`, `created_name`, `paid_at`, `failed_at`, `failure_reason`, `checked_at`. `payment_ref` (no tenant policy): `gateway`, `gateway_order_id` (key), `tenant_id`, `payment_id`, `created_at`, `open`. `refund`: `id`, `tenant_id`, `facility_id`, `number`, `bill_id` or `credit_note_id`, `method` (`CASH`), `amount_paise`, `reason`, `created_*`, `created_name`.

`charge_item` (DEV-040, V26, tenant): `id`, `tenant_id`, `code` (unique, upper case), `name` (unique, any case), `kind`, `price_paise` (GST included), `tax_category`, `sac_code`, `active`, `version`, `created_*`, `updated_*`. `bill`: `id`, `tenant_id`, `facility_id`, `patient_id`, `status`, `number` (set when final), `total_paise`, `round_off_paise`, `payable_paise`, `created_*` and `created_name`, `finalised_*`, `cancelled_*`, `cancel_reason`, `version`. `bill_line`: `id`, `tenant_id`, `bill_id`, `line_no`, `source`, `charge_item_id` or `dispensation_line_id`, `description`, `hsn_sac`, `qty`, `unit_price_paise`, `discount_paise`, `amount_paise`, `tax_rate`, `taxable_paise`, `cgst_paise`, `sgst_paise`, `removed`, `released`.

`lab_test` (DEV-033, V19, tenant): `id`, `tenant_id`, `code` (capitals, digits, dashes; UNIQUE per hospital), `name`, `category`, `sample`, `active`, `version`, `created_at`/`_by`, `updated_at`/`_by`. `lab_order`: `id`, `tenant_id`, `facility_id`, `encounter_id`, `patient_id`, `urgency`, `note`, `ordered_at`, `ordered_by`, `ordered_by_name`. `lab_order_item`: `id`, `tenant_id`, `order_id`, `test_id` (UNIQUE with the order), `test_name`, `category` (copied), `status` (`ORDERED`, `RESULTED`, `CANCELLED`), `cancelled_at`, `cancelled_by`, `cancel_reason` (all three only when cancelled). `lab_result`: `id`, `tenant_id`, `order_item_id`, `patient_id`, `upload_id` (UNIQUE with the item), `content_type`, `file` bytea, `file_name`, `sha256`, `summary`, `abnormal`, `reported_on`, `supersedes`, `correction_reason` (both or neither), `uploaded_at`, `uploaded_by`, `uploaded_by_name`. `lab_result_review`: `id`, `tenant_id`, `result_id` (UNIQUE), `reviewed_at`, `reviewed_by`, `reviewed_by_name`, `comment`.

`prescription_document` (DEV-032, V18, tenant): `id`, `tenant_id`, `prescription_id`, `version`, `language` (`en`, `mr`, `hi`), `template`, `template_version`, `sha256`, `pdf` bytea, `created_at`, `created_by` (`system` or a user). UNIQUE (prescription, version, language). `prescription_link`: `id`, `tenant_id`, `document_id`, `code_hash` (UNIQUE, 64 hex), `expires_at` (30 days), `message_id`, `created_at`, `created_by`. Policies as in 7.2.

`encounter` (DEV-030, V16, tenant): `id`, `tenant_id`, `facility_id`, `patient_id`, `queue_token_id` (UNIQUE, nullable for later non-OPD visits), `session_key`, `doctor_name` (the session's doctor, copied), `kind` (`OPD`), `care_started_at` (EC-21: the care time, set once), `started_by`, `created_at`. Indexes by patient and by branch, newest first. No UPDATE, no DELETE for the app role.

`clinical_note_version` (DEV-030, V16, tenant): `id`, `tenant_id`, `encounter_id`, `version` (≥ 1, UNIQUE with the encounter), `status` (`DRAFT`, `SIGNED`), `chief_complaint`, `history`, `examination`, `diagnosis`, `plan`, `follow_up` (each ≤ 4000; at least one not null), `written_at` (for a SIGNED row: the signing time), `written_by`, `written_by_name`, `reason` (≤ 500). Insert-only: every save is a new row, and the newest SIGNED row is the note in force.

`vitals` (DEV-029, V15, tenant): `id`, `tenant_id`, `facility_id`, `patient_id`, `queue_token_id`, `session_key`, `recorded_at`, `recorded_by`, `temperature_c` numeric(3,1), `pulse`, `respiratory_rate`, `systolic`, `diastolic`, `spo2`, `weight_kg` numeric(5,2), `height_cm` numeric(4,1), `glucose_mg_dl`, `glucose_fasting`, `pain_score`, `note`, `age_months`, `age_estimated`, `assessment` jsonb, `worst_level`, `voided_at`, `voided_by`, `void_reason`. Indexes by patient and time, and by session.

`queue_display` (DEV-028, V14): `id`, `tenant_id`, `facility_id`, `name` (1–80), `language` (`en`, `mr`, `hi`), `announce`, `code_hash` (UNIQUE, 64 hex characters: SHA-256 of the link's code), `created_at`, `created_by`, `revoked_at`, `revoked_by`, `last_seen_at`. Policies: `tenant_isolation`; `display_by_code` (`FOR SELECT`, `code_hash = app.display_code`); `display_seen_by_code` (`FOR UPDATE`, same). Only `Displays.board` sets `app.display_code`.

`queue_token`: `id`, `tenant_id`, `facility_id`, `doctor_id`, `session_key`, `session_date`, `number` (1–9999), `patient_id`, `appointment_id` (check-in), `kind` (`WALK_IN`, `BOOKED`, `EMERGENCY`), `status` (`WAITING`, `CALLED`, `DONE`, `SKIPPED`, `NO_SHOW`, `CANCELLED`, `MOVED`), `sort_key` numeric(20,6), `recalled`, `notified_ahead`, `near_notified`, `note`, `issued_at`/`issued_by`, `called_at`/`called_by`, `finished_at`/`finished_by`, `cancel_reason` (required for CANCELLED), `moved_to_token`, `version`. Unique: (`tenant_id`, `session_key`, `number`); one `CALLED` per session; one live (`WAITING`, `CALLED`, `SKIPPED`) token per patient per session.

`bed_class` (DEV-050, V39, tenant): `id`, `tenant_id`, `name` (1–60, UNIQUE in the hospital), `charge_item_id` (the ROOM charge: daily rate), `active`, `version`, `created_at`, `created_by`. App role: SELECT, INSERT, UPDATE (`name`, `charge_item_id`, `active`, `version`).

`ward` (DEV-050, V39, tenant): `id`, `tenant_id`, `facility_id`, `name` (1–60, UNIQUE in the branch), `floor`, `kind` (`GENERAL`, `ICU`, `MATERNITY`, `PAEDIATRIC`, `PRIVATE`, `OTHER`), `active`, `version`, `created_at`, `created_by`. App role: SELECT, INSERT, UPDATE (`name`, `floor`, `kind`, `active`, `version`).

`bed` (DEV-050, V39, tenant): `id`, `tenant_id`, `ward_id`, `bed_class_id`, `code` (`[A-Za-z0-9-]{1,12}`, UNIQUE in the ward), `status` (`FREE`, `OCCUPIED`, `CLEANING`, `BLOCKED`), `blocked_reason` (exactly when BLOCKED), `occupied_since` (exactly when OCCUPIED), `expected_discharge_on` (only when OCCUPIED), `status_changed_at`, `status_changed_by`, `active` (off only when FREE or BLOCKED), `version`, `created_at`, `created_by`. App role: SELECT, INSERT, UPDATE (state, class, on/off and version columns; never `code` or `ward_id`).

`admission` (DEV-051, V40, tenant): `id`, `tenant_id`, `facility_id`, `patient_id`, `number` (UNIQUE in the branch), `doctor_id`, `reason` (3–500), `admitted_at`, `admitted_by`, `expected_discharge_on`, `status` (`ADMITTED`, `DISCHARGED`), `discharged_at` (exactly when DISCHARGED), `version`. Partial UNIQUE index: one ADMITTED row per patient. App role: SELECT, INSERT, UPDATE (`doctor_id`, `expected_discharge_on`, `status`, `discharged_at`, `version`).

`bed_assignment` (DEV-051, V40, tenant): `id`, `tenant_id`, `admission_id`, `bed_id`, `started_at`, `started_by`, `ended_at`, `ended_by`, `end_reason` (`TRANSFER`, `DISCHARGE`; all three together), `note`; times to the minute, never ending before they start. Partial UNIQUE indexes: one open row per bed and per admission (EC-32). App role: SELECT, INSERT, UPDATE (`ended_at`, `ended_by`, `end_reason`).

`housekeeping_task` (DEV-052, V41, tenant): `id`, `tenant_id`, `facility_id`, `bed_id`, `reason` (`TRANSFER`, `DISCHARGE`), `requested_at`, `requested_by`, `done_at`, `done_by` (together, not before the request). Partial UNIQUE index: one open task per bed. App role: SELECT, INSERT, UPDATE (`done_at`, `done_by`).

`ward_medication_order` (DEV-053, V42, tenant): `id`, `tenant_id`, `facility_id`, `admission_id`, `patient_id`, `drug`, `dose`, `route`, `frequency`, `starts_at` (to the minute), `instructions`, `ordered_at`, `ordered_by`, `stopped_at`, `stopped_by`, `stop_reason` (together). App role: SELECT, INSERT, UPDATE (the stop columns).

`medication_administration` (DEV-053, V42, tenant): `id`, `tenant_id`, `facility_id`, `order_id`, `admission_id`, `slot_at` (null for SOS/STAT), `status`, `wristband_scanned`, `override_reason`, `note`, `recorded_at`, `recorded_by`. CHECKs: GIVEN has a scan or an override reason; other statuses have a note. Partial UNIQUE (`order_id`, `slot_at`). App role: SELECT, INSERT only.

`ipd_charge` (DEV-054, V43, tenant): `id`, `tenant_id`, `facility_id`, `admission_id`, `kind` (`CONSUMABLE`; bed charges come with DEV-056), `description`, `stock_item_id`, `batch_id`, `location_id`, `movement_id` (all four set for a consumable), `qty_units` (signed, never 0), `amount_paise` (same sign), `gst_rate`, `hsn_sac`, `group_id` (one scan or one undo), `reverses`, `reason` (both set exactly when the quantity is negative), `charged_at`, `charged_by`, `charged_name`. Partial UNIQUE indexes on `reverses` and on `movement_id`. App role: SELECT, INSERT only.

`substore_par` (DEV-055, V44, tenant): primary key (`location_id`, `item_id`), `tenant_id`, `supply_location_id` (not the store itself), `min_units` (≥ 0), `par_units` (> minimum), `active`, `version`, `updated_at`, `updated_by`. App role: SELECT, INSERT, UPDATE (supplier, minimum, par, active, version, updated). `ward_indent`: `id`, `tenant_id`, `facility_id`, `number` (unique per hospital), `location_id`, `supply_location_id`, `status` (`OPEN`, `ISSUED`, `CANCELLED`), `auto`, `created_at`/`_by`/`_name`, `closed_at`/`_by`/`_name` (set exactly when not open), `close_note` (needed to cancel). Partial UNIQUE (`location_id`, `supply_location_id`) where OPEN. App role: SELECT, INSERT, UPDATE (status and the closing columns). `ward_indent_line`: `id`, `tenant_id`, `indent_id`, `item_id` (UNIQUE with the indent), `requested_units` (> 0), `issued_units`, `auto`, `note`, `added_at`, `added_by`. App role: SELECT, INSERT, UPDATE (asked, issued).

`ipd_setting` (DEV-056, V45, tenant): primary key `facility_id`, `tenant_id`, `bed_day_rule` (`CALENDAR_DAY`, `TWENTY_FOUR_HOURS`, `MINIMUM_STAY`), `min_stay_hours` (1–23), `version`, `updated_at`, `updated_by`. App role: SELECT, INSERT, UPDATE (rule, hours, version, updated). `admission` gained `bed_day_rule` and `min_stay_hours` (no UPDATE). `ipd_charge` gained `bed_day`, `bed_day_start`, `bed_seq`, `charge_item_id`, `bed_class_id` (all set for kind BED, which is one unit with no stock columns); partial UNIQUE (`admission_id`, `bed_day`, `bed_seq`) for BED lines that are not reversals. `ipd_tenant` (system, no RLS: ids only): `tenant_id`, `added_at`, `charged_at`; app role SELECT, INSERT, UPDATE (`charged_at`).

`ipd_setting.low_deposit_paise` (DEV-057, V46; 0 to ₹10,00,000; app UPDATE). `ipd_deposit_alert` (DEV-057, V46, tenant): `id`, `tenant_id`, `admission_id`, `seq` (UNIQUE per admission; the first is LOW), `state` (`LOW`, `OK`), `left_paise`, `level_paise`, `at`, `told`. App role: SELECT, INSERT only. `family_link` (DEV-057, V46, tenant): `id`, `tenant_id`, `admission_id`, `phone` (+91…), `language`, `code_hash` (UNIQUE, 64 hex), `created_at`/`_by`/`_name`, `expires_at` (30 days), `revoked_at`, `revoked_by` (together), `last_seen_at`. Policy `family_link_by_code` (SELECT where `code_hash` is `app.link_code`). App role: SELECT, INSERT, UPDATE (`revoked_at`, `revoked_by`, `last_seen_at`).

`ipd_package` (DEV-058, V47, tenant): `id`, `tenant_id`, `facility_id`, `code` (UNIQUE per branch, capitals, digits, hyphen), `name`, `price_paise`, `tax_category`, `sac_code`, `bed_days` (0–365), `bed_class_ids` (uuid[], empty for any), `consumable_allowance_paise`, `items` (JSON array of `{itemId, units}`), `active`, `version`, created and updated. App role: SELECT, INSERT, UPDATE (all but id, tenant, branch, code, created). `admission_package`: `id`, `tenant_id`, `admission_id`, `package_id`, the copied `code`, `name`, `price_paise`, `tax_category`, `sac_code`, `bed_days`, `bed_class_ids`, `consumable_allowance_paise`, `items`, `applied_at`/`_by`/`_name`, `ended_at`, `ended_by` (together). Partial UNIQUE (`admission_id`) where not ended. App role: SELECT, INSERT, UPDATE (`ended_at`, `ended_by`). `ipd_absorption`: `id`, `tenant_id`, `admission_id`, `charge_id` (UNIQUE), `reason`, `approved_at`, `approved_by`, `approved_name`. App role: SELECT, INSERT only.

`discharge_summary_version` (DEV-059, V48, tenant): `id`, `tenant_id`, `facility_id`, `admission_id`, `patient_id`, `seq` (UNIQUE per admission), `discharge_type`, `body` (JSON object of the fields), `discharged_at`, `signed`, `template_version` (both set when signed), `written_at`, `written_by`, `written_name`. Partial UNIQUE (`admission_id`) where signed. App role: SELECT, INSERT only. `admission.discharge_type` (`NORMAL`, `DAMA`, `ABSCONDED`, `DEATH`; CHECK: set exactly when DISCHARGED; app UPDATE). `patient.deceased_at`, `patient.deceased_admission_id` (CHECK: an admission only with a time).

`payer` (DEV-060, V49, tenant): `id`, `tenant_id`, `name` (UNIQUE per hospital ignoring case), `kind` (INSURER, TPA, SCHEME, CORPORATE), `active`, `created_at`, `created_by`. App role: SELECT, INSERT, UPDATE (`active`). `preauth`: `id`, `tenant_id`, `facility_id`, `admission_id` (UNIQUE), `payer_id`, `policy_number`, `created_*`. App role: SELECT, INSERT. `preauth_decision`: `id`, `tenant_id`, `preauth_id`, `seq` (UNIQUE per pre-authorisation), `status` (APPROVED, REJECTED), `approved_paise` (whole rupees; 0 when rejected), `reference`, `note`, `recorded_*`. App role: SELECT, INSERT only. `bill.admission_id` (partial UNIQUE where not cancelled); `bill_line.source` IPD (no charge item or dispensing line), `bill_line.patient_only` (app UPDATE; drafts only, in `Bills`). `bill_payer_share`: `bill_id` (PK), `tenant_id`, `payer_id`, `payer_name`, `preauth_decision_id`, `approved_paise`, `patient_only_paise`, `amount_paise` (whole rupees, at most approved), `created_*`. App role: SELECT, INSERT only.

`payer_plan` (DEV-070, V50, tenant): `id`, `tenant_id`, `payer_id`, `name` (UNIQUE per payer ignoring case), `room_rent_limit_paise` (whole rupees a day), `copay_percent` (0–100), `active`, `created_*`. App role: SELECT, INSERT, UPDATE (`active`, `room_rent_limit_paise`, `copay_percent`). `patient_coverage`: `id`, `tenant_id`, `patient_id`, `payer_id`, `plan_id`, `member_number`, `relation`, `holder_name` (set exactly when not SELF), `valid_from`, `valid_to`, `sum_insured_paise`, `created_*`, `ended_at`, `ended_by`, `ended_name`, `ended_reason` (all four together). UNIQUE (patient, payer, lower(member number)) while not ended. App role: SELECT, INSERT, UPDATE (the `ended_*` columns only); trigger `patient_coverage_stays_ended`. `preauth.coverage_id` (nullable). Coverage is not in bulk exports (9af).

`preauth_document_item` (DEV-071, V51, tenant): `id`, `tenant_id`, `payer_id` (NULL: every payer), `name` (UNIQUE per hospital and payer ignoring case), `required`, `active`, `created_*`. App role: SELECT, INSERT, UPDATE (`active`, `required`). `preauth_document`: `id`, `tenant_id`, `preauth_id`, `ordinal`, `name` (UNIQUE per pre-authorisation ignoring case), `required`, `received_at`, `received_by`, `received_name` (all three or none), `note`. App role: SELECT, INSERT, UPDATE (`received_*`, `note`). `preauth_request`: `id`, `tenant_id`, `preauth_id`, `seq` (UNIQUE per pre-authorisation; 1 exactly when INITIAL), `kind` (INITIAL, ENHANCEMENT, RECONSIDERATION), `requested_paise` (whole rupees), `reference`, `note`, `submitted_*`. App role: SELECT, INSERT only. `preauth_decision.request_id` (UNIQUE; NULL for answers recorded before DEV-071).

`claim` (DEV-073, V52, tenant): `id`, `tenant_id`, `facility_id`, `bill_id` (UNIQUE), `admission_id`, `patient_id`, `payer_id`, `preauth_id`, `claimed_paise` (the payer's share when made), `created_*`. `claim_event`: `id`, `tenant_id`, `claim_id`, `seq` (UNIQUE per claim), `kind` (SUBMITTED, QUERY, QUERY_ANSWERED, ENHANCED, SETTLED, REJECTED, APPEALED, TO_PATIENT, WRITE_OFF_ASKED, WRITE_OFF_APPROVED, WRITE_OFF_REFUSED), `amount_paise`, `claim_number`, `due_on` (a QUERY needs it and its text), `reason_code` (a REJECTED needs it), `text`, `reference`, `occurred_on`, `answers` (the query or write-off ask answered; UNIQUE, so once), `recorded_*`. `claim_deduction`: `event_id`, `reason` (TDS, NON_PAYABLE_ITEMS, ROOM_RENT_LIMIT, COPAY, PROPORTIONATE, TARIFF_DIFFERENCE, OTHER), `amount_paise`, `note`. `claim_document`: the paper as `bytea` (PDF, JPEG or PNG, at most 10 MB), `upload_id` (UNIQUE per claim), `name`, `file_name`, `sha256`, `uploaded_*`. App role: SELECT, INSERT only on all four. `claims_setting` (one per hospital): `reminder_name`, `reminder_phone`, `reminder_lang`, `remind_days` (1–15), `version`; UPDATE. `claim_tenant` (no RLS, ids only): UPDATE (`checked_at`). `bill_payer_shortfall` (billing): `bill_id`, `claim_event_id` (UNIQUE), `amount_paise`; SELECT, INSERT only.

`payout_rule` (DEV-075, V53, tenant): `doctor_id` (NULL: any doctor), `charge_item_id` or `charge_kind` (not both; neither: all charges), `method` (PERCENT with `percent_bp` 1–10000, FIXED or PER_VISIT with `amount_paise`, NONE), `effective_from`, `note`, `created_*`; UNIQUE per scope and day. `payout_basis`: `bill_line_id` (UNIQUE), `bill_id`, `doctor_id`, `rule_id` (NULL: none applied), `method`, `full_paise` (what the line earns when the bill is paid in full). `payout_line`: `doctor_id`, `bill_id`, `basis_id`, `month` (the first day), `amount_paise` (≠ 0; negative gives back), `received_paise` and `payable_paise` when written. `payout_month`: PRIMARY KEY (`facility_id`, `month`), `total_paise`, `closed_*`. All SELECT, INSERT only; trigger `payout_line_open_month` refuses a line in a closed month. `bill_line.doctor_id`: the doctor who earns the line.

`payout_doctor` (DEV-076, V54, tenant): PRIMARY KEY `doctor_id`, `engagement` (VISITING, EMPLOYEE), `pan` (`^[A-Z]{5}[0-9]{4}[A-Z]$`), `version`; UPDATE. `payout_setting` (one per hospital): `tds_rate_bp`, `no_pan_rate_bp` (0–5000), `threshold_paise`, `version`; UPDATE. `payout_statement`: UNIQUE (`facility_id`, `doctor_id`, `month`), `tax_year_start` (1 April), `engagement`, `pan`, `lines`, `earned_paise`, `year_earned_paise`, `tds_rate_bp`, `threshold_paise`, `tds_paise`, `year_tds_paise`, `carried_in_paise` (≤ 0), `payable_paise` (≥ 0), `carried_out_paise` (≤ 0), `created_*`; a CHECK that payable + carried out = earned + carried in − TDS; SELECT, INSERT only.

`shift_template` (DEV-077, V55, tenant): UNIQUE (`facility_id`, `code` `^[A-Z0-9]{1,4}$`), `name`, `starts_at`, `ends_at` (time; at or before the start: ends the next day), `break_minutes` 0–240, `active`, `version`; UPDATE of name, times, break, active. `roster_entry`: `staff_id` (staff_member), `duty_date` (the day the shift starts, EC-51), `shift_id`, its own `starts_at`/`ends_at` (instants, at most 24 hours) and `break_minutes`, `unit`, `note`, `source` (PLAN, SWAP with `swap_id`), `status` (ON, CANCELLED with `cancelled_*`, `cancel_reason`); UPDATE only of status and the cancel columns. `shift_swap`: `from_entry_id`, `from_staff_id`, `to_staff_id` (another person), `to_entry_id` (NULL: give the duty), `reason`, `status` (ASKED, ACCEPTED, DECLINED, APPROVED, REJECTED, WITHDRAWN), `asked_*`, `answered_*`, `decided_*` (CHECK: not the asker or the colleague), `decision_note`; one open swap per duty (unique index); UPDATE of the answer and decision columns.

`attendance_setting` (DEV-078, V56, per branch): `latitude`/`longitude` (both or neither), `radius_m` 30–2000, `max_accuracy_m` 10–1000, `selfie_required`, `version`; UPDATE. `attendance_day`: `staff_id`, `day` (the matched duty's day or the check-in's), `duty_id`, `in_at`, `expected_end`, `out_at`, `status` (OPEN, CLOSED, FLAGGED, CONFIRMED), `flagged_at`, `confirmed_minutes`, `confirmed_*`, `confirm_note`; one OPEN or FLAGGED per person (unique index); CHECKs tie each status to its columns; UPDATE of out, status, flag and confirmation columns only. `attendance_punch`: `attendance_id` + `kind` (IN, OUT) UNIQUE, `at`, `latitude`, `longitude`, `accuracy_m`, `distance_m`, `upload_id` (UNIQUE per person), `selfie` (bytea ≤ 1 MB), `selfie_sha256`, `selfie_erased_at`; UPDATE only of the selfie columns (erasing). `attendance_tenant` (no RLS): ids for the job.

`tally_setting` (DEV-082, V59, per hospital): `company`, `ledgers` (key → name; defaults in `TallyDtos.Ledgers.DEFAULT`), `version`, `updated_*`. `tally_export` (DEV-082, V59, tenant, insert-only): `facility_id`, `from_date`, `to_date`, counts and totals, `created_*`; `created_at` is the cut-off, so the files are the same on every download.

`staff_licence` (DEV-080, V58, tenant, insert-only): `staff_id`, `kind` (NURSING_COUNCIL, PHARMACY_COUNCIL, MEDICAL_COUNCIL), `number`, `council`, `valid_until`, `created_*`; the latest of a kind (by `valid_until`) counts. `role_hold` (DEV-080, V58, no RLS, like `ipd_tenant`: ids and a role only): `tenant_id`, `user_id`, `role` (nurse, pharmacist, doctor), `held`, `since`, `updated_at`; never deleted, a renewal sets `held` false. `licence_tenant`: hospitals with licences, for the job.

`payroll_setting` (DEV-079, V57, per hospital): `proration` (CALENDAR, FIXED_30), `pf_enabled`, `esi_enabled`, `pt_enabled`, `tds_enabled`, `version`; UPDATE. `payroll_staff`: PRIMARY KEY `staff_id`, `sex`, `joined_on`, `left_on`, `pan`, `uan`, `version`; UPDATE. `salary_structure`: `staff_id`, `effective_from` (the first of a month, UNIQUE per person), `basic_paise`, `hra_paise`, `other_paise`, `created_*`; insert-only. `payroll_run`: `month`, `status` (DRAFT, APPROVED, DISCARDED), `proration`, `gross_paise`, `net_paise`, `created_*`, `decided_*`; one not discarded per month (unique index); UPDATE of status and decision only. `payslip`: UNIQUE (`run_id`, `staff_id`), `structure_id`, `days_in_month`, `divisor`, `payable_days`, `worked_minutes`, the components, `gross_paise`, `pf_paise`, `esi_paise`, `pt_paise`, `tds_paise`, `net_paise` (CHECKs: gross is the parts, net is gross less the deductions); insert-only.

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
| Realm roles | `reception, doctor, nurse, pharmacist, billing, admin, owner, platform-ops, patient` (`patient` has no staff permissions) |
| Client | `amracare-web`: public client, authorisation code flow with PKCE S256, no password grant, no implicit flow. Redirects, web origins (CORS for the token call) and post-logout redirects: `http://localhost:5173` (dev server) and `http://localhost:4173` (preview). Add production URLs per environment (DEV-016). |
| Protocol mappers on `amracare-web` | `tenant_id` (single) and `facility_ids` (multivalued), user attribute → access-token claim |
| Client | `amracare-patient`: public, PKCE S256, redirects `in.amracare.patient:/callback` (app) and `http://localhost:8081/*`; its browser flow is overridden to `amracare patient`. Mapper `phone_number` (user attribute → access, ID token and userinfo claim). The app asks for `offline_access` (realm default role), so its refresh token is an offline token (Keycloak's offline idle limit, 30 days by default) |
| Login flows | Realm browser flow `amracare browser` (staff): cookie, or username + password **then** `amracare-mobile-otp`. `amracare patient`: cookie, or `amracare-phone-identifier` then `amracare-mobile-otp`. Flow ids are fixed in the file (`…0000000000b1` to `b4`) because client overrides refer to ids |
| User profile | Declarative. Admin-only attributes `tenant_id`, `facility_ids` (multivalued); `phone_number` (admin edits, user views). Unmanaged attributes: admin edit. |
| Demo user (local only) | `demo.doctor`, role `doctor`, tenant `0193b7a0-0000-7000-8000-00000000000a`, facility `0193b7a0-0000-7000-8000-0000000000f1`, phone `+919800000001`, temporary password `change-me-local-only`. Remove from any realm file used outside a laptop. |

The realm file is loaded into a real Keycloak 26.4.7 in every CI run (`KeycloakLoginIT`, section 8.4).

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

Anything missing or malformed is refused (`TokenClaims.InvalidToken`). See 5.4. A token with `azp` = `amracare-patient` is always refused here.

**Patient-app tokens** (DEV-015, only for `/api/patient/**`):

```json
{
  "sub": "<keycloak user id>",
  "iss": "<issuer-uri>",
  "azp": "amracare-patient",
  "phone_number": "+919800000002",
  "name": "Sunita Patil",
  "realm_access": { "roles": ["patient", "offline_access", "..."] }
}
```

`phone_number` comes from the protocol mapper on the `amracare-patient` client (user attribute `phone_number`). `name` is optional. Checked by `PatientClaims`.

### 8.4 Mobile OTP login (Keycloak extension `backend/keycloak-otp`)

Staff sign in with username and password, then a 6-digit code sent to their mobile. Patients sign in with only their mobile number and a code. Keycloak makes and checks the codes; the backend only delivers them (WhatsApp, else SMS).

```
Keycloak (extension jar in /opt/keycloak/providers)
  amracare-phone-identifier (patients): form amracare-phone.ftl → finds the one enabled user whose phone_number matches
  amracare-mobile-otp: new code → POST {AMRACARE_OTP_BACKEND_URL}/internal/notifications/otp (X-Internal-Secret)
                       → form amracare-otp.ftl → checks the code → login continues
Backend: OtpDeliveryController → Notifications.send("otp.login") → WhatsApp / SMS in the user's language
```

| Rule | Value |
|---|---|
| Code | 6 digits, `SecureRandom`; only a salted SHA-256 hash is kept, in the authentication session note `amracare.otp` |
| Valid for | 10 minutes |
| Wrong tries | 5, then the attempt ends ("start signing in again") |
| New code | Button "Send a new code"; 30 seconds apart; at most 3 per login |
| Per number | At most 5 codes an hour (backend, 429) |
| Language | The user's Keycloak locale (`locale` attribute); mr and hi, else en |
| Hospital | Staff: the user's `tenant_id`; patients: none, so the backend uses `PlatformTenant` |
| Phone | User attribute `phone_number`, any typed Indian form, normalised to `+91…`. A staff user without one gets "ask your hospital admin". Several patient accounts on one number are refused for now ("ask the reception desk") |

| Class (package `in.amracare.keycloak`) | What it does |
|---|---|
| `MobileOtpAuthenticatorFactory` / `MobileOtpAuthenticator` | Provider id `amracare-mobile-otp`. `authenticate` sends a code and shows the form; `action` handles `otp` and `resend`. Errors show Keycloak error pages or the form with a message |
| `PhoneIdentifierAuthenticatorFactory` / `PhoneIdentifierAuthenticator` | Provider id `amracare-phone-identifier`. Form field `phone`; sets the user when exactly one enabled user has that number |
| `OtpChallenge` | Pure Java: issue, hash, check (OK, WRONG, EXPIRED, LOCKED), resend rules, session-note format |
| `BackendClient` | Calls the backend with Java's HttpClient (5 s connect, 10 s answer); reads `AMRACARE_OTP_BACKEND_URL` and `AMRACARE_INTERNAL_SECRET` from Keycloak's environment |
| `IndianPhone` | Same number rules as the backend's `IndianMobile` |

Files: forms `src/main/resources/theme-resources/templates/amracare-{otp,phone}.ftl` (Keycloak's own login layout); texts `theme-resources/messages/messages_{en,mr,hi}.properties` (keys `amracare.otp.*`, `amracare.phone.*`); registration `META-INF/services/org.keycloak.authentication.AuthenticatorFactory`. Compiled for Java 21 (Keycloak's runtime) against Keycloak 26.4.7 (`compileOnly`).

Running it: `cd backend && ./gradlew :keycloak-otp:jar` builds `keycloak-otp/build/libs/amracare-keycloak-otp.jar`; `infra/compose.yaml` mounts it into Keycloak and sets `AMRACARE_OTP_BACKEND_URL=http://host.docker.internal:8080` and `AMRACARE_INTERNAL_SECRET=local-internal-secret`. In production, put the jar in the Keycloak image and set both variables (the backend URL over WireGuard, never public).

**Security:** `/internal/**` is open in `SecurityConfig` (no user token) and protected only by the shared secret, so Traefik must route `/api/**` only and never `/internal/**`.

### 8.3 Role and permission matrix

From `Role.java`. A person may hold several roles; permissions add up. Permissions apply only at facilities listed in the person's `facility_ids`.

| Permission | Reception | Doctor | Nurse | Pharmacist | Billing | Admin | Owner | Platform Ops |
|---|---|---|---|---|---|---|---|---|
| `PATIENT_REGISTER` | ✓ |  |  |  |  |  |  |  |
| `PATIENT_READ` | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |  |
| `PATIENT_READ_CLINICAL` |  | ✓ | ✓ |  |  |  |  |  |
| `PATIENT_MERGE` |  |  |  |  |  | ✓ |  |  |
| `QUEUE_MANAGE` | ✓ | ✓ |  |  |  |  |  |  |
| `SCHEDULE_READ` | ✓ | ✓ | ✓ |  |  | ✓ | ✓ |  |
| `SCHEDULE_MANAGE` |  |  |  |  |  | ✓ | ✓ |  |
| `APPOINTMENT_MANAGE` | ✓ | ✓ |  |  |  | ✓ |  |  |
| `SETTINGS_MANAGE` (DEV-026A) |  |  |  |  |  | ✓ | ✓ |  |
| `DRUG_MANAGE` (DEV-031) |  |  |  | ✓ |  | ✓ | ✓ |  |
| `LAB_ORDER` (DEV-033) |  | ✓ |  |  |  |  |  |  |
| `LAB_RESULT_UPLOAD` (DEV-033) | ✓ |  | ✓ |  |  |  |  |  |
| `LAB_MANAGE` (DEV-033) |  |  |  |  |  | ✓ | ✓ |  |
| `STOCK_APPROVE` (DEV-037) |  |  |  |  |  | ✓ | ✓ |  |
| `CONSULT_WRITE` |  | ✓ |  |  |  |  |  |  |
| `PRESCRIPTION_WRITE` |  | ✓ |  |  |  |  |  |  |
| `VITALS_WRITE` (doctor since DEV-029) |  | ✓ | ✓ |  |  |  |  |  |
| `BED_MANAGE` |  |  | ✓ |  |  | ✓ |  |  |
| `DISCHARGE_SIGN` |  | ✓ |  |  |  |  |  |  |
| `STOCK_READ` |  | ✓ | ✓ | ✓ |  | ✓ | ✓ |  |
| `STOCK_ADJUST` |  |  |  | ✓ |  |  |  |  |
| `DISPENSE` |  |  |  | ✓ |  |  |  |  |
| `BILL_CREATE` | ✓ |  |  | ✓ | ✓ |  |  |  |
| `PAYMENT_COLLECT` | ✓ |  |  | ✓ | ✓ |  |  |  |
| `BILL_DISCOUNT` |  |  |  |  | ✓ |  | ✓ |  |
| `BILL_CANCEL` |  |  |  |  |  | ✓ | ✓ |  |
| `CLAIM_MANAGE` |  |  |  |  | ✓ | ✓ | ✓ |  |
| `PAYROLL_VIEW` |  |  |  |  |  | ✓ | ✓ |  |
| `PAYROLL_APPROVE` |  |  |  |  |  |  | ✓ |  |
| `REPORTS_VIEW` |  |  |  |  |  | ✓ | ✓ |  |
| `AUDIT_VIEW` |  |  |  |  |  | ✓ | ✓ |  |
| `STAFF_MANAGE` |  |  |  |  |  | ✓ | ✓ |  |
| `DEVICE_MANAGE` (DEV-046) |  |  |  |  |  | ✓ | ✓ |  |
| `DATA_EXPORT` (DEV-049) |  |  |  |  |  |  | ✓ |  |
| `PACKAGE_ABSORB` (DEV-058) |  |  |  |  |  |  | ✓ |  |
| `CLAIM_WRITE_OFF` (DEV-073: approve writing off what a payer will not pay) |  |  |  |  |  |  | ✓ |  |
| `PAYOUT_MANAGE` (DEV-075: payout rules and lines; closing a month is `PAYROLL_APPROVE`) |  |  |  |  |  | ✓ | ✓ |  |
| `ROSTER_VIEW` (DEV-077: the roster, one's own duties and swaps) | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |  |
| `ROSTER_MANAGE` (DEV-077: plan duties, keep shifts, approve swaps) |  |  |  |  |  | ✓ | ✓ |  |
| `SUPPORT_GRANT` (DEV-048) |  |  |  |  |  |  | ✓ |  |
| `OPS_MANAGE` |  |  |  |  |  |  |  | ✓ |

Deliberate limits, each covered by `AccessTest`: billing, admin and owner cannot read clinical notes; doctors cannot cancel bills or adjust stock; nurses cannot prescribe; only the owner approves payroll; no role has every permission; `platform-ops` (AmraCare's own operations staff) sees no patient data, and hospital roles cannot manage queues.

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

### 9a. Events between modules (outbox and RabbitMQ)

How an event travels:

```
Module A, inside @Transactional:  events.publishEvent(new BillPaid(Ids.newId(), tenantId, billId, ...))
  → Spring Modulith writes one event_publication row per listener, in A's transaction   (outbox: nothing lost)
  → after commit:
       in-process @ApplicationModuleListener methods run, each marks its row complete
       @Externalized events are sent to RabbitMQ exchange amracare.events, routing key e.g. "bill.paid"
  → incomplete rows are re-sent every minute (OutboxRetryJob) and on restart
RabbitMQ: amracare.events (topic) → queue amracare.<consumer> (per ConsumerQueue bean)
  → @RabbitListener method, @Transactional: Inbox.firstTime(...) drops repeats, then the work
  → failure: retried 1 s, 2 s, 4 s, 8 s, then moved to amracare.<consumer>.dlq
  → fixed? POST /api/ops/dead-letters/<consumer>/replay
```

Publishing an event:

```java
@Externalized("amracare.events::bill.paid")       // leave out if only this application listens
public record BillPaid(UUID eventId, UUID tenantId, UUID billId, UUID facilityId, long amountPaise)
        implements IntegrationEvent {}

@Transactional
public void pay(...) { ...; events.publishEvent(new BillPaid(Ids.newId(), u.tenantId(), billId, facilityId, paise)); }
```

Consuming an event from RabbitMQ:

```java
@Bean ConsumerQueue stockOnBillPaid() { return new ConsumerQueue("pharmacy-stock", "bill.paid"); }

@RabbitListener(queues = "amracare.pharmacy-stock")
@Transactional
public void on(BillPaid e) {
    if (!inbox.firstTime("pharmacy-stock", e.eventId())) return;    // already handled
    TenantScope.apply(jdbc, e.tenantId());
    ...
}
```

Rules:
- Events carry ids, codes, amounts and dates only. **Never names, phone numbers or clinical text**, because `event_publication` and the queues have no row-level security.
- Routing keys are `entity.past-tense-verb` (`bill.paid`, `patient.registered`), the same style as audit actions.
- Event records are a contract: add fields, never rename or remove them (old messages may still be queued).
- Consumers must be safe to run twice; the inbox handles the common case.
- No real events exist yet; the first come with billing and OPD.

### 9b. Stopping duplicate saves (idempotency keys)

Apps send a new random `Idempotency-Key` (8-128 of `A-Z a-z 0-9 _ -`; a UUID is fine) with every saving request, and **the same key when retrying that request**. The server then carries the request out at most once:

| Situation | Response |
|---|---|
| First request with the key | Runs normally; the response is kept |
| Same key, same body, first one finished | The kept response again, with header `Idempotent-Replayed: true`; nothing runs |
| Same key, same body, first one still running | 409 `request-in-progress`, `Retry-After: 1` |
| Same key, different body | 422 `idempotency-key-reused` |
| First try ended in a 5xx | The retry runs again |
| First try stuck "in progress" for over 2 minutes (server stopped) | The retry runs again |
| Malformed key | 400 `bad-idempotency-key` |
| Body over 1 MB | 413 `too-large` |

Keys belong to one hospital and one user. Mark every endpoint that creates money or clinical records with `@Idempotent`, which makes the header compulsory (400 `idempotency-key-required` without it). Only `POST`, `PUT`, `PATCH` and `DELETE` are covered.


Since DEV-026A the filter skips `/api/patient/**`: those calls come with a patient token, which has no hospital or staff user to store keys under, and the patient endpoints are written to be safe to repeat. (Before, a patient call that sent a key failed with 500.)
### 9c. Messages to patients: app first, then WhatsApp and SMS

DEV-011 built WhatsApp and SMS; DEV-026A put the free patient app in front of them, because every WhatsApp or SMS
message costs the hospital money (WhatsApp utility messages in India are roughly ₹0.12–0.15 each, and from October
2026 Meta also charges utility templates inside the 24-hour window). A phone notification through Expo costs nothing.

Sending (from any module, inside the transaction the message is about):

```java
notifications.send(new NotificationRequest(tenantId, patientId, patient.phone(), Lang.MR, "opd.token_issued",
    Map.of("hospital", "Sai Clinic", "token", "11", "doctor", "Dr. Deshmukh"), "token-issued:" + visitId));
```

What happens after commit (`Delivery`):

0. **Which route.** `otp` → the paid order below, always (the patient is not signed in yet). **MARKETING** to a number
   that said STOP anywhere → `skipped_opt_out`, not even to the app (EC-64). Otherwise, if the number has the patient
   app signed in (`patient_device`, not turned off): an `app_message` row (the app's Messages screen) and a phone
   notification to each of its phones; status `sent`, channel `app`; **nothing paid is sent** for `service` and
   `marketing`; `required` is also sent by the paid order. Without the app, the hospital's setting
   (`notification_setting`, Settings → Messages to patients) decides:

   | Setting | Without the app |
   |---|---|
   | `NONE` (default, no row) | nothing: status `skipped_no_app`, `fallback_reason` `no-app`; staff tell the patient |
   | `SMS` | SMS only (`fallback_reason` `no-app`) |
   | `WHATSAPP_SMS` | the paid order below (DEV-011 behaviour) |

   `required` messages ignore the setting and always take the paid order.
1. **MARKETING** to a number that said STOP on any channel: not sent (`skipped_opt_out`) (EC-64).
2. **WhatsApp**, unless the number said STOP on WhatsApp and the message is SERVICE. Sends the approved template (`whatsappName`, parameters in `whatsappParams` order).
3. If WhatsApp cannot carry it (not on WhatsApp, template not approved: Meta codes 131026, 131030, 132000, 132001, 132005, 132007, 132012, 132015, 132016), **SMS** with the rendered text, as Unicode for Marathi and Hindi (EC-63). `fallback_reason` records why. The same happens when WhatsApp first accepts a message and reports one of those failures later by webhook.
4. A provider error that is temporary (network, 429, 5xx) is retried from the outbox; a permanent refusal marks the message `failed`.

| Category | Examples | After STOP |
|---|---|---|
| `otp` | Login and consent codes | Always sent |
| `required` | Personal-data breach notice | Always sent |
| `service` | Token issued, turn near, payment receipt | Not sent on the stopped channel; may go by the other channel |
| `marketing` | Health camp | Not sent at all |

Rules:
- **Throttling (EC-65):** templates with `throttleGroup` and `throttleMinutes` send at most one message per phone per group in that time, per hospital (group `opd-queue`: `opd.turn_near` and, since DEV-028, `opd.queue_position`, one per 10 minutes together). Later ones are saved as `skipped_throttled`. Only messages that really went out count (`queued`, `sent`, `delivered`, `read`): one skipped because the patient has no app and the hospital sends nothing else (`skipped_no_app`) is no spam and does not start the window. The window is measured on the application `Clock` (`created_at` is written from it; tests move it). `throttledNow(tenant, phone, template)` lets a caller hold a message back instead (the queue does, 9j).
- **Prescriptions (DEV-032):** `rx.ready` ("your prescription from {{doctor}} is ready… {{link}}") and `rx.updated` ("{{doctor}} has changed your prescription. Use only the new one… {{link}}"), category service, parameters `hospital`, `doctor`, `link`. Both need Meta approval (`amracare_rx_ready`, `amracare_rx_updated`) and DLT registration before real use.
- **Dedup key:** the same key from the same hospital returns the first message and sends nothing new.
- **Templates** live in `src/main/resources/notifications/templates.json`. Every template needs en, mr and hi text with the same `{{parameters}}`. WhatsApp sends only templates approved in Meta's WhatsApp Manager under `whatsappName`, in each language; SMS sends only text registered on the DLT platform under `smsDltTemplateId`. **Change the text here and in Meta and DLT together.** The app shows the same rendered text, so a hospital that only uses the app (`NONE`) needs no Meta or DLT approval except for `otp.login`. Today's templates: `otp.login`, `opd.token_issued`, `opd.turn_near`, `opd.appointment_booked`, `opd.appointment_cancelled`, `opd.slot_offered`, DEV-027 `opd.queue_position`, `opd.doctor_late`, `opd.token_moved`, `opd.appointment_moved`, `opd.moved_waitlist`, `bill.receipt`, `privacy.notice`, `camp.invite`, DEV-073 `claims.query_due`, DEV-079 `payroll.payslip` (to the hospital's reminder mobile; register it in Meta and DLT).
- **Marketing** also needs the patient's consent (DPDP); the patient module must check it before calling `send` (not built yet).
- Phone numbers are personal data: tables are read only by this module, and logs show `IndianMobile.masked()`.

**Phone notifications (DEV-026A).** The patient app registers its Expo push token after every sign-in
(`POST /api/patient/devices`; the number comes from the token) and unregisters it on sign-out, before the
refresh token is revoked. Expo forwards to Google FCM (Android) and Apple APNs (iOS); Expo's answer
`DeviceNotRegistered` (app removed) turns the device off (`disabled_reason`). A failed push never loses a message:
the inbox row is written first. Real Android pushes need the app built with Firebase credentials (handbook 10a.1);
without them the app still works and messages still reach the Messages screen, but no notification sounds.

Meta WhatsApp Cloud API (provider `meta`): `POST https://graph.facebook.com/{api-version}/{phone-number-id}/messages` with `Authorization: Bearer {access-token}` and body `{"messaging_product":"whatsapp","to":"91...","type":"template","template":{"name":...,"language":{"code":"mr"},"components":[{"type":"body","parameters":[{"type":"text","text":...}]}]}}`. Webhook URL for Meta: `https://<api host>/api/webhooks/whatsapp`, verify token `AMRACARE_WA_VERIFY_TOKEN`, subscribed field `messages`.

### 9d. PDF documents

```
module data (e.g. PrescriptionData) + Lang
  → HtmlRenderer: templates/<name>/v<version>.html with labels/<name>_<lang>.properties   (Thymeleaf, escaped)
  → GotenbergClient: index.html + 4 Noto woff2 fonts → Chromium → PDF
  → RenderedDocument(pdf, template, version, language, sha256)
```

Rules:
- **Versions are frozen.** Once documents have been printed from `v1.html`, it never changes: a new layout is `v2.html` plus a new `currentVersion` in `DocumentTemplate`, so an old prescription prints again exactly as first given.
- **Fonts travel with every request**, so the PDF looks the same whatever fonts Gotenberg's image has. Only glyphs in Noto Sans (Latin) and Noto Sans Devanagari exist: no emoji or symbols such as ℞ or ⚠ (they would print as empty boxes). The `Rx` heading is plain text for that reason.
- **Numbers stay in 0-9 digits** in every language, as doctors and pharmacists write them (a test checks the template output). Dates print `dd-MM-yyyy`.
- **Medicine names** print exactly as given (generic names in capitals); instructions and advice are in the patient's language.
- Every label key exists in en, mr and hi (test). Patient-entered text is escaped (test).
- **Approved samples:** `PrescriptionPdfIT` renders the sample Marathi prescription in a real Gotenberg, draws page 1 at 100 dpi and compares it with `src/test/resources/documents/approved/prescription-v1-mr.png` (fails above 0.5% of pixels different). Each CI run uploads the rendered PDFs and image as the `document-samples` artifact. To approve a new look: check that image by eye, copy it over the approved file and record the approver in `approved/README.md`.

The prescription (v1, A5 portrait) prints: hospital name, address and phone; doctor's name, qualification and registration number; title, date and token; patient name, age, sex and number; vitals; complaints; diagnosis; an allergy box in red; numbered medicines with strength, form, morning-noon-night dose, when (food), days and a note; advice; next visit; signature line; footer with emergency number 108 and the prescription number.

### 9e. The API contract (OpenAPI, TypeScript client, breaking changes)

```
backend code (@RestController, records)
  → springdoc: /v3/api-docs/staff (not in production)
  → OpenApiSpecIT writes api/openapi.json                       commit it
  → web: pnpm generate:api (Orval) → web/src/api/generated/     commit it
  → apps call e.g. getMe() through web/src/api/client.ts (apiFetch)
CI: backend job fails if api/openapi.json differs from what the code makes;
    web job fails if src/api/generated differs from api/openapi.json;
    api-contract job fails if api/openapi.json breaks the previous version (oasdiff).
```

**Two descriptions, two apps.** `api/openapi.json` (group `staff`, `/api/**` without `/api/patient/**`) → web app; `api/openapi-patient.json` (group `patient`, `/api/patient/**`) → mobile app (`mobile/orval.config.ts` → `mobile/src/api/generated/patient.ts`). The CI checks below run for both files.

**After changing any `/api` endpoint or record:** run the backend tests (`./gradlew test`, with Docker or `AMRACARE_TEST_JDBC_URL`), then `pnpm generate:api` in `web` and in `mobile`, and commit `api/openapi*.json` and both `src/api/generated` folders with the change.

**Breaking changes.** Phones and browsers keep running old app versions for weeks, so the API must not remove what they use. `scripts/api-breaking-check.sh` runs `oasdiff breaking <previous> <new> --fail-on ERR`; the previous file is the pull request's base branch, or the commit before a push to `main`. Example of the failure:

```
error	[response-required-property-removed] at api/openapi.json
	in API GET /api/me
		removed the required property `tenantId` from the response with the `200` status
::error::Breaking API change. The apps in use would break. Keep the old field or endpoint (add new ones beside it), or get the change approved ...
```

Adding a field, an optional parameter or an endpoint is fine. Adding a value to an enum the server *returns* is reported as breaking (`response-property-enum-value-added`), because an app may not know the new value: update every app that shows it in the same change and mark the commit `[breaking-api]` (DEV-027 did this for appointment source `MOVED`; the web shows it as "Moved from another doctor"; DEV-056 for in-patient charge kind `BED`: the web lists bed lines in **Bed days charged** and keeps **Consumables used** to kind `CONSUMABLE`; the mobile app does not use these endpoints; DEV-060 for bill line source `IPD`: the web shows it as any line, and the final bill screen marks lines by `patientOnly`, not by source). To replace something, add the new field beside the old one, move the apps over, and remove the old one later as an approved breaking change: pull-request label `breaking-api-approved`, or `[breaking-api]` in the commit message (the check then warns instead of failing). The `api-contract` job also runs a self-test each time: it deletes `MeResponse.tenantId` from a copy of the file and checks that the script catches it.

**Web client** (`web/src/api/client.ts`): every generated call goes through `apiFetch`, which adds `Authorization: Bearer <token>` (`setAccessToken`), adds an `Idempotency-Key` to `POST`/`PUT`/`PATCH`/`DELETE` unless the caller passed one (to retry a save, pass the same key again), prefixes `setApiBaseUrl`, and throws `ApiProblem` (`.status`, `.code`, `.problem`) for any error answer, so a resolved call is always a success.

---

## 9f. Patients: registration, duplicates, search and merging

DEV-022. Edge cases EC-01 to EC-06 of the architecture doc; tests in `PatientRegistrationIT`, `PatientNameKeyIT`, `web/e2e/reception.spec.ts` and `qa/e2e/tests/reception.spec.ts`.

**Name key.** `amracare_name_key(name)` (SQL, V8, immutable) turns a name into a spelling-proof key, stored in `patient.name_key`:
1. Devanagari is written in English letters (consonants, vowels, vowel signs, virama, nukta, anusvara, visarga; the inherent "a" is added only where it is spoken).
2. Each word is simplified: `dny/gny/jny → jn`, `x → ks`, `q → k`, `w → v`, `z → j`, `f → ph`, aspirates lose the `h` (`bh → b`, `th → t`…), `sh → s`, doubled letters become one; then only the first letter and the consonants are kept (vowels and `y` dropped).
3. The words are sorted, so word order does not matter.

So वानखडे, Wankhede and Wankhade all give `vnkd`; "Sunita Deshmukh", "Deshmukh Sunita" and सुनीता देशमुख all give `dsmk snt`. Similarity between keys uses `pg_trgm`. If you change the function, add a new migration that replaces it (the generated column is recomputed by `ALTER TABLE … ALTER COLUMN … SET EXPRESSION` or a rewrite) and extend `PatientNameKeyIT`.

**Duplicate check (EC-02).** A record is a possible duplicate when `similarity(name_key) ≥ 0.5` **and** (same mobile, or birth years within 2, or either age missing). A known, different sex rules it out; unknown patients and merged records are never candidates. `POST /api/patients/duplicates` answers up to 10 with `reasons` (`same-name`, `similar-name`, `same-phone`, `age-within-2-years`, `age-not-known`). `POST /api/patients` runs the same check and answers 422 `possible-duplicates` unless `confirmedNew` is true; the Reception screen shows the list while the form is filled and asks the receptionist to tick "I checked: this is a different, new patient". Newborns and unknown patients skip the check.

**Search.** One box: a 10-digit mobile (any usual spelling) lists every record with that number (EC-01: families share numbers); something like `SSH1/…` matches patient numbers from the start; anything else is a name, matched by trigram on the key (whole name, or a word inside it) or plain containment.

**Kinds of registration.**

| Case | What is stored |
|---|---|
| Ordinary | Name, sex, date of birth **or** age, optional mobile (EC-03: none is fine; the relation says whose it is) |
| Age only (EC-05) | `birth_date` = 1 January of (this year − age), `birth_date_estimated` = true; age is shown as "(estimated)" |
| Unknown emergency (EC-04) | `unknown` = true, name "Unknown male, about 40" (sex and estimated age required), number from `mrn-temp` (e.g. `TMP1/2627/000003`), no phone. Identify later with `PUT` (audit `patient.identified`; the number stays) or merge into the real record |
| Newborn (EC-06) | `newborn_of` = the mother; name "Baby of <mother>" unless given; the mother's mobile with relation `PARENT`; birth date today. Name later with `PUT` |

**Merging.** `merge` sets `merged_into` and `merged_at` on the duplicate and repoints records that were merged into it; nothing is moved or deleted, so `unmerge` undoes it exactly. Search and the duplicate check hide merged records; `GET /api/patients/{id}` still opens them (shows "Merged into another record"). Modules that keep patient ids (OPD, billing…) must show the history of the survivor **and** of records merged into it, and resolve ids with `PatientRegistry.survivor`. Only `PATIENT_MERGE` (admin) may merge.

**Numbers.** Each branch needs the series `mrn` and `mrn-temp` (`NumberSeries.configure`). Without them registration answers `series-not-set-up`. Until tenant onboarding (DEV-020) does it, set them up per branch by hand (the demo seed does it for both demo branches: `SSH1`/`TMP1` and `SSH2`/`TMP2`).

**Patient app (EC-01).** `GET /api/patient/me` lists every record in any hospital carrying the verified number, with the hospital name and patient number; the app's picker shows them. This uses the phone policies of 7.3.

## 9g. Guardians, family links and patient-app access

DEV-023. Edge case EC-07 of the architecture doc ("minor or patient without capacity: guardian link required for app access and consent; guardian consent recorded under DPDP rules"); done-when "EC-07 passes; proxy access limited to linked people". Tests: `GuardianLinksIT`, `guardian_check.sql`, `web/e2e/reception.spec.ts` (EC-07 tests), `qa/e2e` reception and patient tests.

**Who needs a guardian.** A patient under 18 (by the recorded or estimated birth date, India's date) or marked `lacks_capacity` (with a note saying why and who assessed it). Unknown emergency patients are treated without one. `PatientDetail.needsGuardian`; `guardianMissing` when no active guardian link exists (the Reception screen shows a warning, search shows "No guardian"). At 18 a person decides for themselves without any change to the record; when `lacks_capacity` is cleared, the same.

**Links.** Two kinds, both in `patient_link`:
- **Family link** (`guardian` false): records a relation (mother, brother…); gives no rights.
- **Guardian link** (`guardian` true): allowed only while the patient needs a guardian (`guardian-not-needed`), to an adult who decides for themselves (`guardian-must-be-adult`; a person known only by name is checked by the identity document at consent). The guardian decides and consents for the patient (`PatientLinks.whoDecides`), and can use the patient app for them once consent is recorded.

The person is a registered patient (their record is linked and shows the link turned round: "Guardian of this person", a mother's record sees her child as `CHILD`) or just a name and mobile. A newborn is linked to the mother automatically (guardian, consent not yet recorded; a mother who is herself a child is linked as family only). Links are ended with a reason and stay in the history (`includeEnded=true`).

**Consent (DPDP).** The DPDP Act s.9 and DPDP Rules 2025 (Rule 10 children, Rule 11 persons with a lawful guardian) require verifiable consent of a parent or lawful guardian; Rule 12 with the Fourth Schedule exempts clinical establishments for the provision of health services to the extent necessary. Treatment therefore never waits for a link, but **app access and data sharing do**: the guardian's consent is recorded with how it was given (`SIGNED_FORM` or `VERBAL_WITNESSED`) and staff confirming they saw an identity document showing an adult (`identity_checked`; refused otherwise with `identity-not-checked`), with time and staff member. The consent can be taken at registration, when the link is made, or later (`recordGuardianConsent`). Whether a given hospital's paper form and wording meet the Rules is a question for its lawyer; the notice text per language comes with the consent module (DEV-045).

**Patient app (proxy access limited to linked people).** `/api/patient/me` lists, for the verified mobile:
1. `SELF`: records carrying that number of patients who decide for themselves (family adults sharing a phone, EC-01);
2. `GUARDIAN`: records of children and patients who cannot decide whose active guardian link has that number, consent and an identity check.

A child's record that merely carries the parent's phone is **not** shown; nor is a patient who cannot decide shown on their own phone. When a guardian link ends, the patient turns 18 or regains capacity, the guardian's access stops at once. The database enforces the same (7.3); every later `/api/patient/**` endpoint must check the record against `PatientRecords.forVerifiedPhone` (15.9).

---

## 9h. Doctor schedules: timetable, leave, sessions and slots

DEV-025, done-when "leave and session changes reflected in slots". Tests: `SessionCalendarTest`, `SchedulesIT`, `schedule_check.sql`, `web/e2e/schedules.spec.ts`, `qa/e2e/tests/schedules.spec.ts`.

**What is stored.** Doctors; a weekly timetable per doctor and branch (`schedule_rule`: "Monday 10:00–13:00 at Rajapeth, 10-minute slots, room OPD 1"); exceptions (`schedule_exception`). Nothing is stored per date: sessions and slots are worked out on every read (`SessionCalendar`), so a change shows at once.

**From timetable to sessions.**
1. A rule gives a session on every date of its weekday from `valid_from` to `valid_to`.
2. A session whose end time is not after its start ends the next day and belongs to its start day (EC-16; a night clinic 21:00–01:00 on Monday is Monday's session).
3. Exceptions, strongest first: **leave** (dates, every branch or one) marks sessions `ON_LEAVE`; **cancel** marks one session `CANCELLED`; **change** gives one session other hours, slot minutes, cap or room that day (`changed`). **Extra** adds a one-off session.
4. Closed sessions are still listed with their reason, so the desk can tell patients why. Only open sessions list slots.
5. Slots: every `slot_minutes` from the start while a whole slot fits before the end.

**Rules for changes.**
- Past days are never changed (`date-in-past`, India's date).
- A doctor is never in two places at once: a weekly rule may not overlap another at any branch (`schedule-overlap`, also across midnight and Sunday→Monday); a changed or extra session may not run into another open session.
- New hours from a date (`changeRule`) end the old rule the day before and start a new one, so the past keeps its hours. Stopping a rule (`endRule`) takes the first day without it.
- Leave may not overlap other leave (`leave-overlaps`); no extra session during leave (`doctor-on-leave`); a session already cancelled or changed is undone before it is changed again (`already-changed`).
- Everything is audited (`schedule.doctor.added`, `schedule.rule.added/changed/ended`, `schedule.leave.added`, `schedule.session.cancelled/changed/extra`, `schedule.exception.undone`) and undone, never deleted.

**Who.** `SCHEDULE_READ` (reception, doctor, nurse, admin, owner) sees doctors and sessions; `SCHEDULE_MANAGE` (admin, owner) changes them, at the branch concerned.

**Patients already booked** on a session that leave or a change takes away are handled by appointments (DEV-026, EC-11: bulk reschedule and one message each); `addLeave` already answers how many sessions it affects.

**Agreed for the next tasks** (architecture doc, 17 Dec 2026): reception can cancel (delete) any appointment with a reason, kept in the history (DEV-026); reception can move the token queue back or forward, jump to a token number, and restart numbering from a chosen number, each audited (DEV-027).

---

## 9i. Appointments and the waitlist

DEV-026, done-when "EC-14 and EC-15 pass; reception can cancel (delete) any appointment, with a reason, and it stays in the history". Tests: `AppointmentsIT`, `schedule_check.sql`, `web/e2e/appointments.spec.ts`, `qa/e2e/tests/appointments.spec.ts`.

**Booking.** An appointment is a patient in one slot of one session (`session_key` from 9h). Allowed when the session is open, the time is one of its slots and not past, the slot is not booked or held by a waitlist offer, the session's cap (`max_patients`) is not reached, and the patient has no other appointment in that session. Two receptionists pressing Book on the same slot at the same moment: the database index lets one win; the other gets `slot-taken` (the same protection the token counter will have, EC-10). The patient is sent `opd.appointment_booked` (route in 9c: the app, else what the hospital chose) when booked by phone or by the doctor; a booking at the desk sends nothing unless the desk ticks "Send the patient a message" (DEV-026A).

**Delete = cancel.** The desk's "Delete appointment" asks for a reason. The appointment leaves the lists and frees its slot; the row, the reason, who and when stay (Show deleted appointments; audit `appointment.cancelled`). The patient is told (`opd.appointment_cancelled`) unless unticked. The app role has no DELETE on the table.

**EC-14, arrival.** "Patient arrived" on the day records the time. Up to `amracare.opd.grace-minutes` (15) after the slot the patient is **on time** and keeps the slot's place (`joinsAs` BOOKED); later they **join the walk-in queue** (`WALK_IN`). Early is on time. The token queue (DEV-027) orders patients by this.

**EC-15, waitlist.** A patient can join a session's waitlist only when nothing can be booked. When a future slot frees (cancel, a declined or expired offer, someone taken off the list while holding one):
1. the first `WAITING` patient gets an **offer** for that slot for `amracare.opd.offer-minutes` (10), by message (`opd.slot_offered`, route in 9c); the slot shows as held and nobody else can book it;
2. the patient calls or replies; the desk presses "Patient said yes: book" (booked with source WAITLIST) or "Patient said no" (the next patient is offered);
3. with no answer in time the offer **expires** and the next patient is offered; `OfferTimer` does this every 30 s and every appointment action does it for its hospital first.

Only one offer per slot exists at a time (a database index). Offers are never made for slots that have passed. Every step is audited (`waitlist.joined`, `waitlist.offered` and `waitlist.expired` by the system, `waitlist.accepted`, `waitlist.declined`, `waitlist.removed`).

**Who.** `APPOINTMENT_MANAGE` (reception, doctor, admin) books, checks in, deletes and runs the waitlist; reading a session's book needs `SCHEDULE_READ` and `PATIENT_READ`.

**Not yet.** Patients booking themselves in the app; bulk rescheduling when a doctor is away (EC-11); no-show marking at the end of a session (with the queue, DEV-027).

---

## 9j. The OPD token queue

DEV-027 (classes in 5.13, tables in 7.4, screen in 10.1 point 15). One queue per OPD session: the `session_key` from
9h, so a night clinic's tokens belong to the day it starts and numbering carries on past midnight (**EC-16**).

**Tokens.** A token is a number and a place in line. Tokens are given at the desk (walk-ins) from
`amracare.opd.token-opens-before` (3 h) before the session starts until it ends, and at check-in of an appointment
(9i, EC-14). Refused when the session is not open (leave, cancelled), has ended, has not opened yet, or was moved; a
patient has one live token per session (`already-in-queue`). The token message `opd.token_issued` goes unless the desk
unticks it (route in 9c).

**EC-10, numbers.** Every change to a queue first locks its `queue_session` row (`SELECT … FOR UPDATE`), so two desks
pressing at the same moment are served one after the other: numbers are never repeated (also a unique index), and
only one token can be with the doctor (unique index). The next number is the lowest unused number from
`queue_session.next_number` up (1–9999).

**Order.** Waiting tokens are ordered by `sort_key` (seconds since 1970, with decimals):
- a walk-in, or a booked patient who arrived late (EC-14), by the time they got the token;
- a booked patient who arrived on time (EC-14) by their slot time, so walk-ins who came before that time go first;
- an emergency (**EC-12**) at the front, after emergencies already there;
- moves between two tokens take the midpoint; when two keys are too close the line is spread out again.

**Reception's controls** (each audited; the ones that act on what the screen showed carry the queue `version` and are
refused with `queue-changed` when another desk changed the queue first):

| Control | What happens |
|---|---|
| Call next (forward) | The token with the doctor is done; the first waiting is called |
| Back: undo last call | The called token returns to the front of the line; the token finished last is called again |
| Call token number (jump) | The token with the doctor is done; that number is called (it must be waiting or skipped); earlier tokens keep their places |
| Restart numbering from N | The next token gets N, later ones count up; refused if N was already given in this session. Used numbers are skipped. |
| Move up / Move down | Swaps places with the neighbour in line |
| Remove from queue | Ends the token with a reason (the patient left) |

**EC-13, missed turn.** "Patient not here" on the called token: the first time, it goes back in line after the next
`recall-after` (3) tokens (`recalled`), and the next patient is called; missed again, it becomes SKIPPED. "Patient is
here: put back in line" returns a skipped token after the next 3. A token still SKIPPED when the session has ended
becomes NO_SHOW (done when the queue is next read or changed; no nightly job yet).

**EC-12, who is told.** After every change, for each waiting token: pushed back by 2 or more places since the patient
was last told (`notified_ahead`) → `opd.queue_position` ("the queue changed, N ahead"); moving forward is never
announced. Reaching `turn-near-ahead` (2) or fewer ahead → `opd.turn_near` once (not for tokens that close when given).
One emergency moves everyone back by one: nobody is told; a second one before anyone is called: everyone moved by two
is told.

**EC-65, at most one queue message per 10 minutes (DEV-028).** `opd.queue_position` and `opd.turn_near` share the
throttle group `opd-queue`. Before sending either, the queue asks `Notifications.throttledNow`; when a queue message
went to that phone in the last 10 minutes it sends nothing and changes nothing, so the patient is weighed again at the
next queue change: a position change that reverses within the window is never announced, and "your turn is near" is
sent at the first queue change after the window (late at worst, never lost).

**EC-11, doctor late or absent.**
- "Doctor running late" (5–240 minutes) is shown on the queue and, unless unticked, every waiting and booked patient
  of the session gets `opd.doctor_late` once per notice.
- "Doctor not available: move patients to" another open session the same day at the same branch (needs
  `APPOINTMENT_MANAGE` too): waiting, called and skipped tokens move in their order (same `sort_key`, so they merge
  with the other doctor's line by arrival time) and get new numbers there (old tokens: MOVED, pointing to the new one);
  booked appointments are re-booked with source MOVED at the same time if free, else the next free slot after it (never
  earlier), else onto that session's waitlist ahead of the absent doctor's own waitlist, which follows; old
  appointments are cancelled with the reason. Each patient gets exactly one message: `opd.token_moved`,
  `opd.appointment_moved` or `opd.moved_waitlist`. The moved queue takes no more tokens (`queue-moved`).

**Live screens.** `GET /api/queue/events?sessionKey=…` is a server-sent event stream: `event: queue` with
`{"version": n}` after each committed change (and once on connect); the screen then reloads `GET /api/queue`. It needs
the access token in the `Authorization` header, so the web app reads it with `fetch` (`streamEvents` in
`src/api/client.ts`), not `EventSource`. Streams end after 10 minutes and the screen reconnects; a comment line every
20 s keeps proxies from closing them. Security lets the stream's async dispatch through (`DispatcherType.ASYNC`); the
request itself was checked. Subscribers live in one server's memory (gap in 16.3); every screen also reloads every
30 s.

## 9k. Waiting-room displays

DEV-028 (classes in 5.13, table `queue_display` in 7.4, page in 10.1 point 16, settings in point 14). A TV in the
waiting room opens a secret link `https://app.<domain>/display/<code>` in its browser, with no sign-in, and shows the
branch's running OPD sessions: for each doctor the specialty, room, the token with the doctor (large) and the next six
token numbers, how many more are waiting, a "running late" note, or "patients moved to Dr X". **Numbers only, never
names or phone numbers.**

- **Links.** Settings → Waiting-room displays (`SETTINGS_MANAGE`, admin and owner) creates a display for the branch
  chosen at the top (`WorkingBranch`): name, language on the TV (en, mr, hi) and whether to chime and call out new
  tokens. The code is 32 random bytes (43 characters, base64url); only its SHA-256 is stored, so the link is shown
  once ("copy it now"). "Stop this link" revokes it at once; a lost link is replaced by a new one. Created and stopped
  links are audited. The list shows when each TV last loaded its board.
- **Board.** `GET /api/display/{code}` needs no token (`SecurityConfig` permits it; `Cache-Control: no-store`).
  `Displays.board` checks the code's shape, sets `app.display_code` to its hash (policy `display_by_code` lets exactly
  that row be read; nothing else sets it), refuses unknown or revoked codes with a plain 404, then works as that
  hospital (`TenantScope`). Sessions: the branch's OPEN sessions of yesterday and today from an hour before they start
  until an hour after they end (a session that has ended shows only while its queue still has tokens). Each line comes
  from `TokenQueue.boardLine`, which reads without creating anything. `last_seen_at` is written at most once a minute.
- **The TV page** (`src/display/DisplayPage.tsx`) loads the board every 5 s and keeps the last one when the network
  drops ("Connection lost"). After one tap on "Start display" (browsers allow sound and full screen only after a tap),
  each new call (a new `calledAt`, so a repeated call counts too) flashes the card, plays a two-note chime and is
  spoken with the browser's speech in the display's language: "Token number 12, please go to Room 4." (the doctor's
  name when the session has no room). Nothing is announced for what was already on screen when the TV started.

## 9l. Triage vitals

DEV-029 (classes in 5.14, table `vitals` in 7.4, screens in 10.1 points 17 and 18). The nurse (or the doctor:
`VITALS_WRITE` since DEV-029, because small clinics have no nurse) records vitals for a patient, usually for their OPD
token. On the doctor's screen every value is shown against its usual range for the patient's age, and values outside
it are marked.

- **Values and units.** Temperature in °C (the screen takes °F, which most Indian clinics use, and converts; it
  remembers the unit per browser), pulse and breathing per minute, blood pressure upper and lower in mmHg (both or
  neither; upper above lower), SpO₂ %, weight kg, height cm (BMI worked out), blood sugar mg/dL (random or fasting),
  pain 0–10, a note. At least one value. Impossible values (98.6 sent as °C, SpO₂ 101) are refused with 400; the
  database checks the same limits again.
- **Ranges** (`VitalRanges`, AmraCare's defaults; a screening aid only, the doctor decides; to be reviewed by each
  hospital's doctors before go-live):

  | Measure | Usual (adult) | Flags |
  |---|---|---|
  | Temperature | 36.0–37.9 °C | 38.0 high, 40.0 very high; under 36.0 low, under 35.0 very low |
  | Pulse | 60–100 /min (children: under 1 year 100–160, 1–2 years 90–150, 3–5 80–140, 6–12 70–120) | more than 30 over: very high; more than 20 under: very low |
  | Breathing | 12–20 /min (under 1 year 30–60, 1–2 24–40, 3–5 22–34, 6–12 18–30) | more than 10 over: very high; more than 4 under: very low |
  | Blood pressure (13 and over) | upper 90–139, lower 50–89 mmHg | upper 140 high, 180 very high, under 90 low, under 80 very low; lower 90 high, 120 very high, under 50 low |
  | Blood pressure (children) | upper at least 70 + 2 × age (1–10), 70 under 1, 90 at 11–12 | only low pressure is flagged |
  | SpO₂ | 94–100 % | under 94 low, under 90 very low |
  | Blood sugar | 70–199 random, 70–125 fasting mg/dL | 200 (126 fasting) high, 400 very high; under 70 low, under 54 very low |
  | Pain | 0–6 | 7 and over high |
  | BMI (18 and over) | 18.5–22.9 (Asia-Pacific cut-offs used in India) | under 18.5 low, 23 and over high |

  The age is worked out in months from the birth date when the reading is taken (an estimated birth date, EC-05, is
  used and marked "about"); with no birth date adult ranges apply. The result (every value with its level and usual
  range, and the worst level) is **stored with the reading**, so the record shows what the doctor saw even if the ranges
  change.
- **Corrections.** A reading is never changed or deleted (the app role may update only the void columns): "Entered in
  error" with a reason hides it from triage and the doctor's screen and keeps it, marked, in the history; then a new
  reading is taken.
- **Triage list and doctor's desk** (`GET /api/triage`): the session's tokens (with the doctor, waiting in order,
  missed turns) with each patient's age, sex, allergies and the visit's newest reading (one linked to the token, or
  taken for the patient since six hours before the session started).

## 9m. Visits and clinical notes

DEV-030 (classes in 5.14, tables in 7.4, screen in 10.1 point 18). Done-when: **EC-21 passes; a signed note is
immutable.** EC-21: "Doctor signs notes late (next day)" → the note shows both the care time and the signing time, and
changes after 24 hours need a reason.

- **Encounter (visit).** The doctor presses **Start consultation** for the patient with them; this creates one
  encounter for that OPD token (pressing again, or a second desk, returns the same one). Its `care_started_at` is the
  clock at that moment and never changes; it is the "care time" on every view.
- **Note versions.** The note has six free-text fields: chief complaint, history, examination, diagnosis, plan and
  advice, follow-up. Each **Save draft** and each **Sign note** adds a new row to `clinical_note_version` with the next
  version number, the writer's user id and display name, and the time. Nothing is updated in place. The screen sends
  the version it showed (`baseVersion`); if someone saved in between, the save is refused with `note-changed` and the
  screen reloads the newest version (two saves at the same instant are caught by the UNIQUE key the same way).
- **Signing.** A SIGNED row's `written_at` is the **signing time**. After the first signature the note cannot be
  drafted again (`amend-must-sign`): a change is an **amendment**, which is signed at once, needs a reason, and is a
  new SIGNED version; the earlier signed text stays in the history. An amendment identical to the note in force is
  refused (`note-unchanged`). States: EMPTY (visit started, nothing written), DRAFT, SIGNED, AMENDED (signed more
  than once).
- **Reasons (EC-21).** A reason (≤ 500 characters) is required for any save more than 24 hours after the care time,
  and for every amendment. `Encounter.reasonNeeded` tells the screen in advance; the server checks again
  (`reason-required`). The reason is stored on the version and in the audit entry.
- **Immutable by construction.** The app role has only SELECT and INSERT on both tables, so no code path (and no SQL
  injection) can change or delete a version or move the care time; `EncountersIT` and `run_rls_check.sh` prove the
  database refuses UPDATE and DELETE.
- **Who may do what.** Writing and starting: `CONSULT_WRITE` (doctors) at the visit's branch. Reading a visit and a
  patient's past visits: `CONSULT_WRITE` or `PATIENT_READ_CLINICAL` (nurses read, reception and pharmacy do not).
  **Notes to sign** (`GET /api/encounters/unsigned`): visits at the working branch without a signed version, oldest
  first, so late notes are not forgotten.
- **Audit.** `encounter.started`, `note.saved`, `note.signed`, `note.amended` (entity `encounter`, details: patient,
  version, reason).
- **Not yet.** Coded diagnoses (ICD-10), templates and voice dictation, co-signing by a senior, notes for IPD and
  emergency visits (the `kind` column is ready), and printing the note with the prescription (DEV-031).

## 9n. Medicine list and prescriptions

DEV-031 (classes in 5.14 and 5.15, tables in 7.4, screens in 10.1 points 18 and 19). Done-when: **EC-17 to EC-20
pass.**

| EC | Case | Rule as built |
|---|---|---|
| EC-17 | Drug matches a recorded allergy or its group (penicillin → amoxicillin) | Hard stop (`ALLERGY_INGREDIENT` or `ALLERGY_CLASS`); signing needs a reason to override on that line; the reason is stored on the item, shown on the prescription and written to the audit log |
| EC-18 | Child's dose | Under 18 and a drug with a per-kg range: total mg a day against range × weight. Above: hard stop (`DOSE_ABOVE_RANGE`); below: warning (`DOSE_BELOW_RANGE`, not for SOS or STAT); no weight in the last 30 days: warning (`WEIGHT_MISSING`). For anyone: above the drug's most a day is a hard stop (`DOSE_ABOVE_MAX`) |
| EC-19 | Prescription changed after dispensing started | A signed prescription is locked; a change is a new signed version with a reason (`prescription.revised`), and `PrescriptionSigned(revision = true)` tells the pharmacy to check again |
| EC-20 | Same drug from two doctors | Warning when an ingredient is already on an earlier line (`DUPLICATE_IN_PRESCRIPTION`) or in another signed prescription still being taken, from any doctor or branch of the hospital (`DUPLICATE_ACTIVE`, naming the medicine and who prescribed it) |

- **Medicine list.** Each hospital keeps its own list (`drug`). Admins, owners and pharmacists (`DRUG_MANAGE`) add,
  change and switch off medicines on the Medicines screen; nothing is deleted, since old prescriptions point at it.
  "Add AmraCare's starter list" adds the 41 medicines of `starter-drugs.json` that are not there yet (the demo seed
  does it for the demo hospital; DEV-020 onboarding should offer it). Ingredients and drug groups are stored in lower
  case; with no ingredients the generic name is used. A prescription line copies the drug's name, form, strength and
  ingredients, so later edits to the list do not change it.
- **Dose units.** A dose is written in the drug's unit (tablets, ml, mg…). For checks it becomes mg of the first
  ingredient: `dose × mgPerUnit` (MG as is). Syrups store mg per ml (250 mg/5 ml → 50). Combination drugs are checked
  on their first ingredient (co-amoxiclav on amoxicillin). Units without mg (ORS, creams) are not dose-checked.
- **Times a day.** OD, HS, STAT 1; BD 2; TDS 3; QID 4; SOS counted as up to 3; weekly 1/7.
- **Allergy matching.** The patient's allergy texts (free text, from registration) are lower-cased, split into
  words and normalised (`PrescriptionChecks.norm`); a drug matches when its ingredient, generic or brand name, or one of
  its groups, appears as whole words in an allergy ("Penicillin - rash" matches the group `penicillin`; "pen" matches
  nothing). Cross-reactions across groups (penicillin → cephalosporin) are not flagged.
- **Checking while typing.** The screen calls `POST …/prescription/check` (nothing saved) when every line has a valid
  dose and days; the same checks run again on every save and are stored with each item (`issues`), with the weight
  and age used on the version.
- **Saving.** Drafts may keep stops. Signing is refused while a line with a stop has no override reason
  (`override-required`). After signing: no drafts (`amend-must-sign`); a change needs a reason (`reason-required`)
  and must differ (`prescription-unchanged`). Stale screens are refused (`prescription-changed`).
- **Immutable.** Prescriptions, versions and items are insert-only for the app role (as notes, 9m).
- **Who.** Write: `PRESCRIPTION_WRITE` (doctors) at the visit's branch. Read: `PRESCRIPTION_WRITE`,
  `PATIENT_READ_CLINICAL` (nurses) or `DISPENSE` (pharmacists). Medicine list: read with any of `PRESCRIPTION_WRITE`,
  `DRUG_MANAGE`, `DISPENSE`, `STOCK_READ`; change with `DRUG_MANAGE`.
- **Not yet.** The prescription PDF and sending it to the patient (DEV-032); dispensing and the pharmacy's re-check on
  `PrescriptionSigned` (DEV-037); drug–drug interactions; per-dose limits; renal or pregnancy dose rules; favourites
  and templates per doctor.

## 9o. Prescription PDF and links to the patient

DEV-032 (classes in 5.11 and 5.14, tables in 7.4, screen in 10.1 point 18, patient app 10a point 9). Done-when:
**the patient receives the prescription PDF in their chosen language.**

- **Layout version 2** (`documents/templates/prescription/v2.html`, A5): hospital, branch and city; the doctor's name,
  qualification and registration number (from the session's doctor); "Seen" (care time) and token; a banner for a
  changed prescription ("Version N: this replaces the earlier prescription; do not use the old one", with the reason);
  patient, age (months under 2, "~" when estimated), sex and number; the visit's vitals; complaints, diagnosis, advice
  and next visit from the signed note; allergies; each medicine with strength and form, instructions, dose and unit,
  how often and when, days ("Until told to stop"), and in red what was overridden and why (EC-17); the e-signature
  line with the signer's name and signing time; the prescription number `RX-yyMMdd-XXXXXX`. Labels in en, mr, hi;
  numbers in 0–9 digits. Version 1 stays for documents printed with it. The Marathi sample
  (`approved/prescription-v2-mr.png`) is checked by `PrescriptionPdfIT` and was **approved by the founder on 20-12-2026**.
- **When signed:** `PrescriptionSigned` → after the commit, on another thread: the PDF in the patient's preferred
  language is made (Gotenberg) and stored, and the patient (when they have a mobile number) gets `rx.ready`, or
  `rx.updated` for a changed prescription, with a link valid for 30 days. Messages go to the AmraCare app first, and
  otherwise as the hospital chose (9c); with "no message" the status shows "not sent: no app…" so staff print it.
  If Gotenberg is down the event stays incomplete and is retried (Modulith event publication).
- **The link** is `<public-url>/api/rx/<code>`: 32 random bytes (43 characters); only its SHA-256 is stored. No sign-in;
  opening it is audited. Anything wrong or expired answers 404. Each "send again" makes a new link; old links keep
  working until they expire, and each opens the version it was made for.
- **Staff:** on a signed prescription, "Print or save PDF" in the patient's language or English, Marathi or Hindi
  (made once per version and language and kept), "Send to patient again" (doctors), and the list of links sent with
  each message's status.
- **Stored, never changed:** PDFs and links are insert-only; the database checks a link code opens only its own PDF.
- **Not yet:** WhatsApp document messages (the link is plain text in the template); moving PDFs from the database to
  object storage when volumes grow; the patient app's own prescription list (DEV-047 / later).

## 9p. Lab tests and investigations

DEV-033 (classes in 5.14, tables in 7.4, screens in 10.1 points 18 and 20). Done-when: **order → result → patient
record works.**

- **Test list.** Each hospital keeps its own list (`lab_test`): code, name, kind (blood, urine, stool, X-ray and scans,
  heart, other), sample. Admins and owners (`LAB_MANAGE`) add tests, switch them off and on (never deleted; the code
  never changes) and can add AmraCare's starter list of 32 common tests (`lab/starter-tests.json`; the demo seed adds it).
- **Ordering.** On a visit the doctor (`LAB_ORDER`) picks tests, marks the order urgent or not and adds a note for the
  lab. The same test cannot be on one order twice, nor ordered again while it waits for its result on the same visit.
  A waiting test can be cancelled with a reason (kept).
- **Results.** Reception and nurses (`LAB_RESULT_UPLOAD`; doctors may too) see the branch's tests waiting for results
  (urgent first, refreshed every 30 s) and upload each result: a PDF or a phone photo (JPEG, PNG; the type is read from
  the file's first bytes, the name only cleaned; at most 10 MB, `spring.servlet.multipart` 10 MB / 11 MB; a larger
  request gets 413 `too-large`), with an optional summary, "abnormal" and the report's date (not in the future). The
  screen keeps one upload id per form, so a retried upload is saved once. A second upload for a resulted test is a
  **correction**: it needs a reason and the earlier result stays (listed under "Earlier results").
- **Review.** The doctor's desk lists "Results to review" for the branch (abnormal first): open the report, mark it
  reviewed (once, optionally with a comment). A corrected result is reviewed on its newest version.
- **Patient record.** A visit shows its orders, each test's state and result (in past visits too), and
  `GET /api/patients/{id}/lab-results` lists all of a patient's results. Reading needs `LAB_ORDER` or
  `PATIENT_READ_CLINICAL`: reception uploads but cannot open results.
- **Stored, never changed.** Results and reviews are insert-only; orders cannot be deleted; only an item's status and
  cancel columns and a test's name, kind, sample and on/off can change. Opening a result file is audited.
- **Not yet.** Telling the patient a result is ready (after the doctor's review), structured values and reference
  ranges, an in-house lab role and sample tracking, billing for tests (DEV-040), results stored outside the database.

## 9q. Pharmacy item master: packs, batches, locations

DEV-034 (classes in 5.16, tables in 7.4, screen in 10.1 point 21). Done-when: **strip and loose units convert
correctly** (`PackMathTest`, `StockItemsIT`, the pharmacist's real-stack check).

- **Base unit.** Every stock item has a base unit (tablet, capsule, bottle, vial…) and every quantity the pharmacy
  stores or moves is a whole number of base units. The base unit cannot change once the item exists.
- **Packs.** An item has one or more packs, each a whole number of base units: a strip of 10, a box of 100. A pack's
  size is fixed (add another pack instead); packs can be renamed, given a barcode (unique in the hospital) or switched
  off, but an item keeps at least one. A quantity can be given in any pack or in base units; it is shown as the fewest
  packs, largest first, plus loose units (146 → 1 box, 4 strips, 6 capsules).
- **Loose units.** `allow_loose` says whether fewer than the smallest pack may be sold or moved (tablets cut from a
  strip: yes; a syrup bottle: no, whole bottles only).
- **Batches.** A batch has a number (upper-cased, unique per item), an expiry month (stored as its last day; an
  expired batch cannot be added) and the MRP printed on one of its packs. One base unit costs MRP ÷ units in that pack,
  rounded down to the paisa; whole MRP packs cost exactly their MRP, so a sale never exceeds the printed MRP (₹100 for
  15: one strip ₹100, 14 tablets ₹93.24). Batches never change (purchases, DEV-035, will add them with cost prices).
- **Medicines.** "Make stock items for all medicines" makes one item per medicine in the list with the usual packs:
  tablets and capsules (strip of 10, box of 100, loose allowed), syrups and drops (bottle), injections (vial, box of 10),
  inhalers, creams (tube), sachets (sachet, box of 10). HSN 3004 and GST 5% are defaults the hospital's accountant must
  check; schedules start as none and the pharmacist sets them (Schedule H1 drives the register in DEV-037).
- **Locations.** Each branch has stock locations (store, dispensing counter, ward cabinet), kept by `DRUG_MANAGE`.
- **Who.** Read: `STOCK_READ`, `DISPENSE`, `STOCK_ADJUST` or `DRUG_MANAGE`. Items, packs, locations: `DRUG_MANAGE`
  (pharmacist, admin, owner). Batches: `DRUG_MANAGE` or `STOCK_ADJUST`.
- **Not yet.** Purchases and GRN (DEV-035), dispensing (DEV-037). Stock balances and movements: section 9r.

## 9r. Stock ledger and balances

DEV-036 (classes in 5.16, tables in 7.4, screen in 10.1 point 21). Done-when: **EC-23 and EC-30 pass under 50 parallel
requests** (`StockLedgerIT`: 50 counters on one batch of 10 strips → exactly 10 succeed, 40 get `stock-insufficient`;
50 requests across two batches; 50 emergency issues → what was there issued, the rest pending, then settled).

- **One balance per location and batch**, in base units. Every change is a `stock_movement` row (insert-only, signed
  quantity and the balance after) plus the change of the balance, in one transaction, so the sum of a location's
  movements always equals its balances (the test checks this after every scenario).
- **Row locks (EC-23).** Taking stock out reads the balance rows with `SELECT … FOR UPDATE`, ordered by expiry, then
  batch id (a transfer locks its two rows by location id), so two requests never lock in opposite orders. A second
  counter asking for the last strip waits for the first, then sees what is left and gets `stock-insufficient` with the
  amount; `GET /api/stock/available` lists other batches to offer. The decrease itself is
  `UPDATE … WHERE qty_units >= ?`, and the column has `CHECK (qty_units >= 0)`, so even a bug cannot go negative (EC-30).
- **Soonest expiry first.** An issue without a batch takes from the batches in stock with the soonest expiry. A batch
  past its expiry month is never issued or moved (`batch-expired`); write-off and quarantine come with DEV-037/038 (EC-24).
- **Whole packs.** An item that is not sold loose is only moved in multiples of its smallest pack (`not-whole-packs`).
- **Corrections** (`adjust`) need a reason and can add or remove; removing more than is there is refused.
- **Emergency issue (EC-30).** A ward (`BED_MANAGE`, i.e. nurses and admins, or `STOCK_ADJUST`) asking for more than is
  in stock gets what is there now; the rest is a flagged `stock_pending_issue` with the reason (and patient, if given).
  The next stock received or moved into that location for that item settles open pending issues, oldest first, each in
  full when stock allows (movement kind `PENDING_SETTLED`). Pending issues are listed on the pharmacy screen.
- **Cost.** Receipts record the cost of one base unit (`unit_cost_paise`, numeric with 4 decimals, never double).
  Average cost (EC-26) is computed from receipts by DEV-035.
- **Who.** Read: `STOCK_READ`, `DISPENSE`, `STOCK_ADJUST` or `DRUG_MANAGE` (doctors and nurses read). Opening stock,
  corrections, moves: `STOCK_ADJUST` (pharmacist). Take out: `DISPENSE` or `STOCK_ADJUST`. Emergency: `BED_MANAGE` or
  `STOCK_ADJUST`.

## 9s. Purchases and goods receipt

DEV-035 (classes in 5.16, tables in 7.4, screen in 10.1 point 21). Done-when: **EC-26, EC-27 and EC-31 pass**
(`PurchasesIT`, `PackMathTest`, the pharmacist's real-stack check).

- **Suppliers** are kept by the pharmacist (`STOCK_ADJUST`) or `DRUG_MANAGE`: name (unique), GSTIN (checked), mobile.
- **Purchase orders** (API only for now): lines of item, pack, packs and an expected rate; numbered `PO/<year>/…` per
  branch. A goods receipt can name the order and its lines; each line's received units add up and the order becomes
  `PART_RECEIVED` or `RECEIVED`. Only an order with nothing received can be cancelled (reason required).
- **Goods receipt (GRN)** is the supplier's invoice, entered line by line: item, the pack on the invoice, packs paid
  for, free packs, rate per pack before GST, discount %, GST %, and the batch number, expiry month and MRP printed on the
  packs. All lines are checked before anything is written; then the GRN (numbered `GRN/<year>/…`), its lines, the
  batches and the stock movements are saved in one transaction. One supplier invoice number is received once
  (`invoice-received`, any case). If the invoice total is given, the lines must add up to it within ₹1 (round-off).
- **Amounts.** Line amount = packs × rate, less the discount (rounded half-up to the paisa), plus GST on that (rounded
  half-up). The web works this out the same way (`purchases.ts` → `lineAmount`) to show it while typing; the server's
  figure is the one saved. Cost includes GST, because hospitals mostly cannot claim GST input credit on
  exempt healthcare services; the hospital's accountant should confirm this.
- **Free goods (EC-26).** Paid units come in at amount ÷ paid units, free units in a second movement at zero cost.
  The item's **average cost** at the branch (`stock_item_cost`) is a moving average: (old average × units on hand +
  the line amount) ÷ (units on hand + paid + free units); the first receipt sets it. The row is locked while it changes.
  Opening stock (9r) does not change it.
- **MRP per batch (EC-27).** A batch has one MRP. A GRN line naming a batch number the item already has must match its
  expiry month and MRP (`batch-expiry-differs`, `batch-mrp-differs`); a new MRP needs a new batch. The cost of one unit
  (GST included) may not exceed what the MRP lets us charge for it (`rate-above-mrp`). Selling: `PackMath.price` never
  goes above MRP and `PackMath.withinMrp` refuses any charge above it (used by dispensing and billing).
- **Our own labels (EC-31).** `GET /api/grns/{id}/labels` returns a printable A4 page (3 across) with one label per
  pack received, paid and free (at most 1,000): item, batch, expiry as MM/YYYY, MRP per pack, the GRN number and pack.
  Every value is HTML-escaped and the page has a strict Content-Security-Policy. The web opens it and calls print.
  Items are found by name everywhere (search), so a label is all that is needed for packs without a usable barcode.
- **Who.** Read: `STOCK_READ`, `DISPENSE`, `STOCK_ADJUST`, `DRUG_MANAGE`. Write: `STOCK_ADJUST`.

## 9t. Dispensing, recalls, quarantine and write-offs

DEV-037 (classes in 5.14 and 5.16, tables in 7.4, screen in 10.1 point 21). Done-when: **EC-24 and EC-25 pass; the H1
register is printable** (`DispensingIT`, the browser tests, the pharmacist's real-stack check).

- **The queue.** The pharmacist sees the prescriptions signed at the branch on a day (India time), each in its newest
  signed version (`clinical.RxForDispensing`), with every line's stock item (the item made for that medicine), what has
  already been given and the course worked out: tablets or capsules × doses a day × days (STAT one dose, WEEKLY per
  started week, SOS none), rounded up, to whole packs when the item is not sold loose.
- **Dispensing** names the prescription and the version the screen showed. A different version is refused
  (`rx-changed`, EC-19) so the pharmacist reloads and checks. Each line names the prescription line, the item, a batch
  (chosen or scanned) or none (soonest expiry first, 9r) and units. Stock comes out with the balance row locks (9r) as
  movements of kind `DISPENSE`; each batch taken becomes its own dispensed line.
- **Prices (EC-25, EC-27).** Each line is priced from its batch's MRP: whole MRP packs at the MRP, loose units at MRP ÷
  pack size rounded down to the paisa (`PackMath.price`), so a strip's price is prorated and never above MRP. Items not
  sold loose move only in whole packs (`not-whole-packs`). Billing (DEV-040) will turn the dispensation into a bill.
- **Schedules.** Items of Schedule H, H1 or X are given only against a prescription line (`rx-required`). Lines of
  Schedule H1 items form the **Schedule H1 register**: date, number, patient (name and number), prescriber and
  registration number, drug, batch and quantity, as they were when dispensed; `GET /api/h1-register/print` makes an A4
  landscape page to print or keep (escaped, strict CSP). The item's schedule is set by the pharmacist (9q).
- **Substitutes.** Giving another medicine for a line needs a reason, and the other medicine must have the same
  ingredients, strength and form (`substitute-differs`). The line keeps the prescribed medicine's name.
- **EC-19 alerts.** When the doctor signs a new version after something was dispensed for an older one, an alert is
  raised (`dispense_alert`, from `PrescriptionSigned` with `revision = true`) and the prescription shows "Changed after
  dispensing". Dispensing the new version closes its alerts; the pharmacist can also mark one checked with a note.
- **Expired and recalled stock (EC-24).** Expired batches and recalled batches are refused at scan (`batch-expired`,
  `batch-recalled`) and skipped by soonest-expiry-first. Recalling a batch (STOCK_ADJUST, reason) records it once and
  moves its stock at every branch into that branch's **Quarantine** location (made when first needed); "Move expired
  stock to quarantine" does the same for every expired batch at the branch. Stock in quarantine is never given out or
  moved back (`location-quarantine`).
- **Write-offs (EC-24).** The pharmacist asks (location, batch, units, reason); someone with `STOCK_APPROVE` (admin,
  owner) who did not ask approves (stock goes out as `WRITE_OFF`, whatever its expiry or recall) or rejects. A decided
  write-off cannot be decided again.
- **Who.** Queue, dispensing, alerts: `DISPENSE` (reading also `STOCK_ADJUST`). H1 register: `DISPENSE`,
  `STOCK_APPROVE` or `DRUG_MANAGE`. Recall, quarantine, asking for a write-off: `STOCK_ADJUST`. Deciding: `STOCK_APPROVE`.

## 9u. Returns and stock counts

DEV-038 (classes in 5.16, tables in 7.4, screen in 10.1 point 21). Done-when: **EC-28 and EC-29 pass**
(`ReturnsCountsIT`, the browser tests, the pharmacist's real-stack count).

- **Returns (EC-28).** A dispensing is found by its number (`DSP/…`) or id at the branch where it was given. Packs may
  come back until the dispensing date plus the hospital's return window (`pharmacy_setting`, 7 days unless an admin
  with `SETTINGS_MANAGE` changes it, 0–90). Only sealed packs: a multiple of the item's smallest pack bigger than one
  unit (a strip of 10), or whole units when it has none (bottles). Never more than was given less what came back before
  (returns of one dispensing take turns on an advisory lock). Stock goes back into the original batch (kind `RETURN`) at
  the dispensing location or another of the branch, not quarantine, and not when the batch has expired or was recalled.
  The credit is the line's price × units ÷ units given, rounded down to the paisa, so it is never more than was
  charged. The return is the credit note (`CN/…`), printable; billing (DEV-040) will refund or set it against a bill.
- **Stock counts (EC-29).** Starting a count of a location takes the location's lock exclusively, so movements still
  being saved there finish first; from then on every movement in or out of the location is refused
  (`location-counting`) until the count is approved, rejected or cancelled. The count lists each batch with stock there
  and its balance as expected; counters see only the batches (a blind count), enter what they find (0 for a batch not
  there), may add batches found that were not listed, and finish (every line counted). Someone with `STOCK_APPROVE`
  (admin, owner) who did not start it sees expected, counted and the difference, and approves (each difference becomes
  an `ADJUSTMENT` movement with reference `count`, which the freeze allows) or rejects (nothing changes). Because the
  location was frozen, the balance at approval is exactly what was expected. One count per location at a time.
- **Who.** Returns: `DISPENSE`. Window: `SETTINGS_MANAGE`. Counts: start, enter, finish, cancel `STOCK_ADJUST`;
  approve or reject `STOCK_APPROVE`.

## 9v. Reorder list and stock alerts

DEV-039 (classes in 5.16, tables in 7.4, screen in 10.1 point 21). Done-when: **alerts at set levels; the reorder list
shareable on WhatsApp** (`ReorderingIT`, the browser tests, the pharmacist's real-stack check).

- **Levels.** For each item the pharmacist (`STOCK_ADJUST`) sets, per branch, a reorder level (units), an order-up-to
  number (more than the level) and the pack suppliers sell. A level of 0 switches it off.
- **Usable stock** is the branch's balances outside quarantine, not expired and not recalled. An item at or below its
  level is **low**.
- **The reorder list** has every low item with the packs needed to reach the order-up-to number (rounded up, at
  least one), what was given out or issued in the last 30 days, and the rate of that pack at its last goods receipt.
  Items are grouped by the supplier of their last goods receipt at the branch (items never bought are grouped as "No
  supplier yet"). The screen makes the message ("Order (20-12-2026): 1. … : 3 Box … Please confirm rates and
  delivery.", in the pharmacist's language) and opens it in WhatsApp with a `wa.me` link, to the supplier's mobile
  when it has one; it can also copy the message or place a purchase order (9s) with the group's lines. Nothing is sent
  by the server: the pharmacist presses send in WhatsApp.
- **Alerts** (`GET /api/stock/alerts`, anyone who reads stock): low items, batches expiring within the hospital's
  alert days (`pharmacy_setting.expiry_alert_days`, 90 unless set, 7–365) soonest first, and expired batches still
  outside quarantine (move them with "Move expired stock to quarantine", 9t). They are worked out when asked; the
  Pharmacy & store screen shows them at the top.

## 9w. Charge master and OPD bills

DEV-040 (classes in 5.17, tables in 7.4, screen in 10.1 point 22). Done-when: **EC-44 and EC-45 pass**
(`BillMathTest` with property tests over 2,000 random bills of 1 to 200 lines, `BillingIT`, the browser tests, the
reception's real-stack bill).

- **Charge master.** What the hospital charges for: code (fixed once made), name, kind, price **including GST**, tax
  category (`EXEMPT` for most healthcare services; `GST_5`, `GST_12`, `GST_18` for taxable sales such as record copies
  or a file folder), SAC/HSN. Admins and owners (`SETTINGS_MANAGE`) keep it; a starter list of 10 is added at seeding
  and with "Add the starter charges". A price change applies to new lines only.
- **A bill** starts as a draft for a patient at the working branch (`BILL_CREATE`: reception, pharmacist, billing).
  Lines are charges (quantity, and a discount in rupees with `BILL_DISCOUNT`, never more than the line) or medicines
  dispensed to the patient at the branch in the last 90 days (9t), at what is left after returns (9u), at the item's
  GST rate and HSN code; a dispensed line can be on one bill at a time. Lines can be taken off a draft. Every change
  needs the version the screen read, so two desks cannot overwrite each other.
- **EC-44 rounding.** Each line's amount is exact in paise (quantity × price − discount). The total is the sum of the
  line amounts, and one round-off line (half-up to the rupee, −49 to +50 paise) makes the payable whole rupees. The
  property tests check that, for any bill, the summary adds up to the total, each line's parts add up to its amount,
  and the payable is whole rupees.
- **EC-45 tax.** Prices include GST, so each line's taxable value is amount × 100 ÷ (100 + rate) rounded half-up, and
  the rest is GST split into CGST (half, rounded up) and SGST. The bill shows a summary per rate (taxable, CGST, SGST,
  amount); exempt lines are rate 0. A printed bill is titled "Bill of supply" when everything is exempt and "Tax
  invoice / Bill of supply" when some lines are taxed. The hospital's GSTIN and the inter-state (IGST) case are not
  printed yet (16.3).
- **Finalising** takes the next number from the branch's gap-free `bill` series (`B/2627/000001`, set up on first use
  with prefix `B` if the branch has none; at most 16 characters as GST rules require) and freezes the bill. A final
  bill can only be cancelled (`BILL_CANCEL`: admin, owner) with a reason; it keeps its number, prints "CANCELLED", and
  its medicines can be billed again. `BillFinalised` is published. Payments are in 9x.

## 9x. Payments, receipts and refunds

DEV-041 (classes in 5.17, tables in 7, screen in 10.1 point 23). Done-when: **EC-37 and EC-38 pass against the
gateway sandbox**. They pass against the pretend gateway (`PaymentsIT`, `CashfreeGatewayTest`, the browser tests and
the reception's real-stack payment); the run against Cashfree's sandbox waits for the founder's Test mode keys (16.3).

- **Gateway.** Cashfree Payment Gateway, chosen on 20-12-2026 as the cheaper of Cashfree and Razorpay for UPI and
  cards (1.95% + GST against 2% + GST, next-day settlement). The app talks to a `PaymentGateway`; `fake` is the default
  everywhere but production. Keys come only from the environment (the vault in production): never in chat or git.
- **What can be taken.** Payments are against a **final** bill at the working branch, by `PAYMENT_COLLECT` (reception,
  pharmacist, billing), never more than is due (payable − paid + refunded). Cash and card are paid at once and get a
  receipt number from the branch's gap-free `receipt` series (`R/2627/000001`). Card means the hospital's own card
  machine: the desk types its approval number. A credit note from a return (9u) of the same patient pays
  min(what is left on it, what is due).
- **UPI.** "Show UPI QR" creates an order at the gateway (order id `AC` + the payment id, 20-minute expiry) and shows
  its QR. The payment waits (PENDING, no receipt number) until the gateway says it is paid.
- **EC-37 (webhook twice, late, never).** The gateway's webhook (`/api/webhooks/payments`, Base64 HMAC-SHA256 of
  timestamp + raw body with the secret key; a wrong signature gets 401) is looked up by order id in `payment_ref`.
  Applying an answer only moves forward (PENDING → PAID or FAILED; FAILED → PAID when money came after all) and locks
  the payment row, so the same news twice changes nothing and one receipt number is given once. If no webhook comes,
  `PaymentStatusJob` asks the gateway about every open order after a minute, every 30 seconds, for two days. While a
  UPI payment waits, the bill takes no other payment and no refund (`upi-pending`; a unique index allows one waiting
  payment per bill), so a patient is never asked twice.
- **EC-38 (paid at the bank, the app timed out).** Nothing is failed because we did not hear back: only the gateway's
  "expired" or "ended", or the desk stopping it. The counter's screen checks every 5 seconds, and "Check payment" asks
  at once. "Stop waiting" (with a reason) asks the gateway first: if it was paid, the payment comes back PAID with its
  receipt. If money still lands after stopping (the patient's bank was slow), it counts; if that makes the bill
  overpaid, the excess shows as **to give back**.
- **Refunds** are by `BILL_CANCEL` (admin, owner), with a reason and their own `refund` series. Since DEV-042 they
  come out of the patient's balance, and "to give back" on a bill is that balance (9y).
- **Receipts** print from `/api/payments/{id}/receipt` (A6: hospital, branch, receipt number and date, bill number,
  patient, amount and how it was paid, who took it).

## 9y. Advances, allocations, credit notes on bills and refund approvals

DEV-042 (classes in 5.17, tables in 7, screens in 10.1 points 23 and 24). Done-when: EC-39, EC-40, EC-42 and EC-43
pass (`AccountsIT`, the browser tests and the reception's real-stack advance).

- **The allocation ledger (EC-39).** Every payment is a patient's. Where its money goes is written, insert-only, in
  `payment_allocation`: a payment taken at a bill goes to that bill; an **advance** (cash, card or UPI from the
  patient's account) goes nowhere yet. What is not allocated is the patient's **balance** at the branch. "Use
  balance" on a bill and "Pay open bills from the balance" (oldest bill first, oldest money first) spend it. A bill's
  paid is what is allocated to it; its due is its net less that. Every change takes the patient's balance lock first,
  then the bill row, so two desks cannot spend the same rupee (`AccountsIT` spends one balance from four desks at once).
- **Late money.** A UPI payment that lands after the bill was paid another way puts only what is still due on the
  bill; the rest stays in the balance (EC-37, EC-38).
- **A discount after posting (EC-40)** is a credit note: anyone who bills asks (amount, reason), someone else with
  `BILL_DISCOUNT` approves or rejects, never the person who asked (the database refuses it too). The bill is never
  changed: its net becomes payable less approved credit notes. Approval gives a gap-free `BCN` number, shares the
  amount over the bill's GST rates for the printed credit note, and moves money paid beyond the new net to the balance.
- **Cancelling a paid bill (EC-43)** is only by credit note and refund: cancelling (BILL_CANCEL) rejects discounts
  still waiting, writes an approved CANCEL credit note for what is left of the bill, and moves everything paid on it to
  the balance. The bill keeps its number, marked cancelled, and its printout lists its credit notes. The money is then
  refunded or kept for the next visit. A bill with a UPI payment waiting cannot be cancelled.
- **Refunds (EC-42)** come out of the balance (a return's credit note is first put into the balance). Up to the
  branch's **cash refund limit** (₹5,000 unless the admin changes it in Billing settings) they are paid in cash at once
  with a numbered **voucher** for the patient's and the cashier's signatures. Above it, or whenever the patient wants
  it, a **bank transfer** is asked for with the account holder, account number and IFSC; the money is held at once;
  someone else with `BILL_CANCEL` approves (or rejects, which frees the money); after the hospital's bank sends it,
  "Mark sent" with the bank's reference (UTR) writes the numbered refund. The app does not send money itself.
- **Approvals** waiting at the branch (credit notes for `BILL_DISCOUNT`, bank transfers for `BILL_CANCEL`) are listed
  on the Billing screen with Approve and Reject for those who may decide.

## 9z. Devices: registration, revocation and remote wipe

DEV-046 (classes in 5.19, tables in 7, screens in 10.1 point 25). Done-when: **a revoked device loses access within
1 minute**. It loses it on its very next request (`DevicesIT`), and an online browser wipes itself within 30 seconds
(`devices.spec.ts` and the real-stack test, which measures under a minute).

- **Registering.** An admin or owner (`DEVICE_MANAGE`, Settings → Devices) names a device and gets a one-time code
  (`ABCD-EFGH`, 10 minutes). On that device a staff member signs in and types it under **This device** on the home
  page. The server keeps only SHA-256 of the code and of the device's secret; the browser keeps its credential
  (`<device id>.<secret>`) in localStorage (`amracare.device`) and sends it as `X-Device` on every call.
- **Removing.** "Remove and wipe" (with a reason) refuses the device's next request with 403 `device-revoked`. The
  browser checks `GET /api/devices/me` at start and every 30 seconds; when told to wipe, or on any `device-revoked`
  answer, it reports the wipe, deletes localStorage, sessionStorage, every IndexedDB database (DEV-043's offline store
  will live there) and the service worker's caches, and signs out with a notice. The admin sees "wiped" once it reports.
  A device that stays offline cannot be reached; its sign-in session still ends with its Keycloak token, and its data
  is wiped the moment it comes online. The person can still work from another device.
- **Requiring devices.** With "Staff may use AmraCare only on registered devices", staff requests without a valid
  device are refused (`device-not-registered`) and the app shows only the registration; `/api/me` and
  `/api/devices/**` stay open so a device can be registered. Patients' apps are never checked.

## 9aa. Offline counters and sync

DEV-043 (classes in 5.20, tables in 7, screen in 10.1 point 26). Done-when: **EC-56 to EC-60 pass** (`SyncIT`,
`offline.spec.ts`, the real-stack `offline.spec.ts`).

- **Who can work offline.** Only a registered device (9z). While online, the **Offline counter** screen keeps on the
  device the charge list, today's doctor sessions and the device's series (`GET /api/sync/state`). The signed-in
  person is cached too, so the app opens offline; when the session ends while offline on a registered device, the app
  does not sign out, and it asks for sign-in again once online.
- **What a counter can do offline.** Register a patient, correct a patient's details, give a token, make an OPD bill
  and take cash. UPI and card need the connection. A bill offline takes the device's own numbers,
  `B<code>/<year>/<n>` and `R<code>/<year>/<n>` (series `bill:<code>` and `receipt:<code>`, a separate gap-free series
  per device, so two counters never give the same number, EC-59). It prints at once from the device and can be sent
  on WhatsApp. Its totals use the same rules as the server (`offline.ts` mirrors `BillMath`).
- **Kept safely.** Work waits in IndexedDB (`amracare-offline`), encrypted with an AES-GCM key the browser cannot
  export, in the order it was done (`seq`). A removed device wipes it with everything else (9z). Waiting work older
  than 72 hours is shown as expired and not sent (gap in 16.3).
- **Sending.** Every 30 seconds when online, and on **Sync now**, the counter sends what waits; each command carries its
  own id, so a resend after a lost answer returns the stored result and nothing is done twice (EC-60). Commands are
  applied strictly in order; one that the server refuses (a doctor's session that has ended, say) is shown under **Not
  accepted by the server** and the rest go on. A command that needs a permission the person lacks stops the sync
  without using it up.
- **Conflicts (EC-57).** Details changed on the counter are merged field by field with what changed on the server
  meanwhile: a field changed only on one side takes that value; a field changed on both is kept as the server has it
  and listed as a difference. A patient registered offline who looks like an existing one is registered and listed
  as a possible duplicate. Supervisors (`PATIENT_MERGE`) settle these in Settings → **Differences from offline
  counters** (keep, use the counter's value, or mark looked at); duplicates are merged with the usual merge (9f).

## 9ab. Owner dashboard

DEV-044 (classes in 5.21, tables in 7, screen in 10.1 point 27). Done-when: **numbers match a reference SQL report**.
`DashboardIT` makes real activity through the APIs across an Indian midnight and compares every figure, day by day,
for the period and the period before, by doctor, and the dues and advances, with the reference report in
`backend/src/test/resources/reporting/` (written separately: one correlated count per figure), over a few days and over
a whole year of what all the other tests left in the database, for one branch and for two.

- **Summary tables, not materialized views.** The architecture doc said materialized views; PostgreSQL cannot put
  row-level security on one, and refreshed as `amracare_owner` (no BYPASSRLS, FORCE RLS everywhere) it would see no
  rows. So the same idea is built as tenant-isolated summary tables that the app refreshes one hospital at a time,
  inside that hospital's tenant scope. The dashboard never reads the business tables, so it costs the same whatever
  the hospital's size.
- **Freshness.** Every 5 minutes the last 3 days are recomputed (tokens marked done or no-show later, late payments and
  credit notes land on the right day); a hospital's first refresh builds its whole history. **Refresh now** asks for
  it at once (at most every 30 seconds). The screen says when the figures were last updated and reloads every 5 minutes.
- **What the figures mean.** Days are Indian days. *New patients*: registered at the branch that day (later merges
  still count). *OPD tokens*: tokens for that day's sessions, not cancelled or moved; *seen* = done. *Billed*: bills
  made final that day (a later cancellation shows on its own day under *bills cancelled*, so past days never change);
  *of which medicines*: the bill lines from dispensing. *Discounts*: discount credit notes approved that day. *Net
  billed* = billed − discounts − cancelled. *Collected*: cash, UPI and card received that day (pharmacy-return credit
  notes used on bills are not money); *net collected* = collected − refunds paid that day. *Dues now*: what is left on
  final bills after approved credit notes and money put on them; *advances held*: money received not yet used or
  given back (the patients' balances, 9y).
- **Who.** `REPORTS_VIEW`: owners and admins. The working branch, or all of the person's branches where they have it.

**DEV-097 branches side by side.** Done-when: **the owner compares branches on one screen** (`DashboardIT`: each branch's period, period before, dues and advances, and the sum, against the reference SQL for a short and a year-long period; only the branches the person has; reception refused; `dashboard.spec.ts`). On the Dashboard, for people with more than one branch: **Branches side by side** for the chosen period, from the same summary tables: each branch's net billed, net collected, new patients and OPD tokens with ▲/▼ on the period before (the full words for screen readers), dues and advances now, and an **All branches** row; above it a bar chart of one chosen measure (**Compare**), branch by branch, with the value on each bar. `GET /api/dashboard/branches?from&to` (REPORTS_VIEW at the working branch; branches where the person has REPORTS_VIEW).

## 9ac. Privacy: DPDP notice, consent and data-rights requests

DEV-045 (classes in 5.22, tables in 7, screens in 10.1 points 28 and 29). Done-when: **the request workflow demo
passes the legal review checklist**, `docs/legal/dpdp-checklist.md`; the demo is the real-stack
`qa/e2e/tests/privacy.spec.ts`. The DPDP Act 2023 and Rules 2025 apply to hospitals from 13 May 2027. A lawyer must
review the checklist, the notice texts and each hospital's settings before go-live.

- **Notice.** The admin saves the grievance officer (mobile, email), the hospital's privacy page, how long medical
  records (≥ 3 years) and bills (≥ 6) are kept, and the service providers. AmraCare's template fills in these details;
  the admin can edit it and publishes it in English, Marathi and Hindi together, as a new version. Published versions
  never change. The desk prints the notice in the patient's language.
- **Consent.** One insert-only ledger per patient and purpose (the latest event wins, ordered by `seq`).
  - *Care and medical records*: recorded when the desk gives the current notice. Every patient shows "notice not
    given" until then, including those registered before the duties began; a new version asks again.
  - *Service messages*: sent unless withdrawn (s.7(a), data given for a purpose).
  - *Health camps and offers*: only after an explicit yes; the box is never pre-ticked.
  Withdrawal is one tap at the desk or in the patient app; the next message for that purpose is not sent
  (`Delivery.consentBlocks`, recorded as `skipped_opt_out`). Consent to care is withdrawn by an erasure request. A
  guardian or nominee gives consent by name.
- **Requests.** Access, correction, erasure, complaint, nominee, from the desk or the app, each due 90 days after it
  arrives; the Privacy screen lists them soonest due first and flags overdue ones. Nobody can answer one without
  writing how the person's identity was checked (a database rule); app requests record the verified mobile login.
  Answers are given once: done or refused, with what the person is told.
  - *Access*: a printable summary of the details held, counts of visits, prescriptions, tests, bills and messages, the
    service providers, family links and consents.
  - *Correction*: staff correct the record in Reception, then say what changed or why not.
  - *Erasure*: removes the mobile number and area, ends app access and family links, withdraws messages and offers,
    and keeps health and billing records until the longer of the record and bill periods (`erase_after`).

## 9ad. Patient web pages: live token status and booking link

DEV-047 (classes in 5.13, tables in 7, Settings in 10.1 point 30). Done-when: **works on a basic Android browser over
3G**: the real-stack `qa/e2e/tests/patient-web.spec.ts` books and follows a token on an emulated Galaxy S5 (Android
5, 360-pixel screen) with **JavaScript switched off** and the network slowed to 3G (400 ms round trips, 400 kbit/s);
every page must arrive within 6 s and weigh under 16 KB.

- **Pages, not an app.** The backend writes plain HTML: no scripts, images or web fonts (the phone's fonts carry
  Devanagari), styles inline, big tap targets; each page a few kilobytes. English, Marathi, Hindi with links at the
  top that keep the page; a token page opens in the patient's language. Headers: strict CSP (`default-src 'none'`),
  `no-store`, `no-referrer` (the code never leaks to another site), `noindex`. A wrong, expired or stopped link is a
  plain 404. The pages are served on `/api/…` so they need no change to the web app or Traefik.
- **Live token status.** Every token message (`opd.token_live`, replacing `opd.token_issued` for tokens) carries
  `<public-url>/api/t/<code>`. The page shows the hospital, doctor, room, date, the token number, what to do ("Please
  wait", "You are next", "It is your turn now", missed turn, done, cancelled, moved to Dr X with the new number), the
  number with the doctor and patients ahead, a doctor-late notice, and the time it was updated. It refreshes itself
  every 30 seconds while the token is live (a `<meta http-equiv="refresh">`, so no JavaScript), and stops once the
  visit is over. Numbers only, never names. The link works until the end of the day after the session.
- **Booking link.** Settings → Booking links (`SETTINGS_MANAGE`) makes a public link for the branch, shown once (only
  its SHA-256 is kept), to share on WhatsApp, a poster or Google Maps; it can be stopped. The page lists the branch's
  open sessions for 7 days with free times; the patient picks a time, writes name, mobile, age and sex, and gets a
  6-digit code (`booking.code`, as a login code). With the right code within 10 minutes (5 tries) the booking is
  made: an existing record with that mobile and the same name is used, otherwise a new patient is registered at the
  branch (reception merges duplicates as usual, 9f); the appointment has source **WEB**, the patient gets
  `opd.appointment_booked`, and both are audited as `system:web-booking`. Limits: 3 codes per mobile per hour and 30
  per link per 10 minutes. A slot taken meanwhile is refused cleanly and nothing is registered.

## 9ae. AmraCare support access

DEV-048 (classes in 5.23, table in 7, screens in 10.1 point 31). Done-when: **EC-68 passes**: "Support engineer
needs to debug a tenant → time-limited access approved by the tenant owner; every action logged and visible to the
tenant" (`SupportIT`, the RLS block, the browser test `e2e/support.spec.ts` and the real-stack `qa/e2e/tests/support.spec.ts`).

- **Nothing without the owner.** AmraCare support (role `platform-ops`, permission `OPS_MANAGE`) sees no hospital by
  default. The hospital's owner (`SUPPORT_GRANT`, owners only) opens Settings → AmraCare support access, writes the
  problem, picks 1, 4, 8, 24 or 72 hours (the database refuses more than 72) and the scope, and reads the one-time
  code to support on the phone. Only its SHA-256 is kept. One access is open at a time.
- **One engineer per code.** The first engineer to enter the code holds the access; nobody else can use it
  (`support-code-used`), and an engineer sees only the grants bound to them (policy `support_grant_by_engineer`).
- **Read-only, and narrow.** The console never changes the hospital's data. Scope **SYSTEM** shows branches,
  counts (patients, today's tokens, next 7 days' appointments, last 7 days' bills), devices by status, number
  series, the settings that cause most calls, messages of the last 7 days by status with recent failures (mobile
  shown as its last 4 digits), and the hospital's actions of the last 2 days without people or details. Scope
  **PATIENTS** adds patient lookup by number or name: name, age, sex, language, whether a mobile is on file; no
  phone, address or clinical data.
- **Time-limited.** Access ends by itself at `ends_at` or at once when the owner ends it; every console call checks
  this first, so an open screen stops working at the next click.
- **Everything visible to the hospital.** Each claim and view is written into the hospital's own audit log
  (`support.session_started`, `support.viewed_overview`, `…_messages`, `…_activity`, `…_patients` with the words
  searched), actor `support:<engineer>`. The owner sees the list under the grant ("What support looked at"), and the
  grant shows who holds it and when it was last used.
- **Demo.** `demo.platform-ops` (seeded with the other demo logins) is a support engineer for trying this with
  `demo.owner`.

## 9af. Bulk export of patient data

DEV-049 (classes in 5.24, tables in 7, screen in 10.1 point 32). Done-when: **EC-69 passes**: "Bulk export of
patient data → owner role only, reason required, watermark, alert to owner" (`ExportIT`, `ExportCsvTest`, the RLS
block, the browser test `e2e/export.spec.ts` and the real-stack `qa/e2e/tests/owner-security.spec.ts`).

- **Owners only.** `DATA_EXPORT` belongs to the owner role alone; admins, reception and AmraCare support cannot ask
  for or download an export. Owners see Settings → Export patient data.
- **An alert mobile first.** An owner sets who gets the alerts (name, mobile, language) before the first export.
  Moving it to another number tells both numbers (`security.export_alert_changed`), so a stolen owner login cannot
  quietly redirect the alerts. Staff tokens carry no phone number, which is why the hospital keeps this number.
- **A reason every time** (10–300 characters). It is stored with the export, written in the file, the audit log and
  the list. At most 3 exports per hospital in 24 hours.
- **The alert goes before the file.** `security.bulk_export` (hospital, who, what, when, reference) is queued in the
  export's own transaction. It is a *required* message: the app if the owner has it, and WhatsApp then SMS always,
  also after STOP. No export exists without its alert.
- **Once, quickly, by the asker.** The file is built when downloaded, within 15 minutes, once, by the owner who
  asked. Its SHA-256 and row count are recorded, so a copy found later can be matched to the export.
- **Watermarked.** Three `#` lines at the top name the hospital, the person, the time (IST), the reason and the
  reference; every row's last column `export_ref` is `<ref>-<row number>`, so even a few leaked rows lead back to the
  export. The file name carries the reference.
- **What goes out.** Patient number, name, sex, birth date (and whether estimated), age, language, registration date
  and branch; with "Include mobile numbers" also mobile, whose mobile it is, and locality. Never clinical data,
  allergies, ABHA or health-card numbers. Merged patients and patients whose processing is restricted (9ac) are left
  out. Optionally only the patients registered at one branch.
- **Safe to open.** UTF-8 with a byte-order mark (spreadsheets show Marathi and Hindi), every cell quoted, and a cell
  starting with `=`, `+`, `-`, `@`, tab or carriage return prefixed with `'` so a spreadsheet does not run it (CSV
  injection). Mobiles therefore appear as `'+91…`.

## 9ag. Signup and hospital setup

DEV-020 (classes in 5.25 and 5.26, tables in 7, screens in 10.1 point 33). Done-when: **a new clinic is set up in
under 30 minutes without our help**: the real-stack `qa/e2e/tests/onboarding.spec.ts` signs a clinic up on the public
page, signs its owner in through the real Keycloak (password and the code to the mobile) and completes "Set up your
hospital" to "Ready to see patients", timed; `OnboardingIT` checks the rules.

- **Signup without help.** `/signup` (linked from the sign-in page): the hospital's name and kind, the city, the first
  branch, the owner's name, mobile and login name, and the hospital's **short name** (made from the name, editable;
  3–20 small letters or digits). Every staff login of the hospital is `<short name>.<login name>`, e.g.
  `saiclinic.omkar`, so names never clash between hospitals. The short name never changes.
- **The mobile is the key.** A 6-digit code goes to the owner's mobile like a sign-in code; 5 tries, 15 minutes; at
  most 3 signups per mobile a day. Meanwhile the hospital exists as PENDING with no branch and no login.
- **What signup makes.** The first branch with its patient-number series (`mrn`, `mrn-temp`; prefixes from the short
  name), the owner's Keycloak login (password chosen at signup, the mobile for sign-in codes, role owner, the hospital
  and branch in the token) and `staff_member` row, then the hospital is ACTIVE and a welcome message names the login.
- **Staff logins live in Keycloak.** The backend manages them with the service account of client `amracare-backend`
  (client credentials, roles manage/view/query users and view realm only). `make-realm.py --backend-secret` puts the
  server's secret (vault `vault_keycloak_backend_secret`) in the realm; the backend gets it as
  `AMRACARE_KEYCLOAK_BACKEND_SECRET` with `AMRACARE_KEYCLOAK_ADMIN_URL=http://keycloak:8080`. **A server set up before
  DEV-020** imported its realm already: add the client `amracare-backend` (confidential, service account on, every
  flow off) and its service-account roles in the admin console, with the vault's secret.
- **Set up your hospital** (`/setup`, SETTINGS_MANAGE): progress over six steps (hospital details with every open
  branch's address and phone; departments; doctors; OPD timings; prices; messages) and four optional ones (staff,
  medicines, lab tests, privacy). Hospital and branch details and departments are edited there; the others open
  their screens, with the starter lists for prices, medicines and lab tests one click away.
- **Branches.** A new branch needs a patient-number prefix (1–4 capitals or digits, not used by another branch);
  every owner, and whoever added it, gets it in their login (seen after signing in again). The last open branch
  cannot be closed. GSTIN and the clinical-establishment registration number are kept per branch.
- **Departments** (General Medicine, Paediatrics…); a doctor may belong to one.

## 9ah. Staff management

DEV-021 (classes in 5.25, tables in 7, screen in 10.1 point 34). Done-when: **owner invites, edits and disables
staff; changes audited**: the real-stack `qa/e2e/tests/staff-management.spec.ts` (a clinic of its own; the owner
invites a receptionist, she chooses her password on the link with JavaScript off and signs in through the real
Keycloak, the owner adds billing and turns her off, Keycloak then refuses her, and the history shows it all);
`StaffIT` checks the rules.

- **One login per person**, `<hospital short name>.<login name>`, with their own mobile for sign-in codes. Roles are
  the seven hospital roles; branches are open branches of the hospital; a doctor's login can be linked to their doctor
  record (`doctor.user_id`: their own sessions and queue).
- **Invite.** STAFF_MANAGE (admins and owners) fills in name, mobile, login name, roles, branches and the language of
  the message. The Keycloak login is made **switched off, without a password**; a one-time link (`staff.invite`,
  valid 3 days, only its SHA-256 kept) goes to their mobile. On it they choose their password (plain page, works on
  any phone); that turns the login on. A new link (missed invitation, forgotten password) stops the older ones; the
  person managing staff never sees or sets anyone's password.
- **Change.** Name, mobile, roles, branches and doctor; Keycloak changes in the same transaction. A new mobile moves
  the sign-in codes, so the old number is told (`staff.phone_changed`). Changes reach a signed-in person's token at
  their next sign-in or token refresh (15 minutes at most).
- **Turn off** with a reason: the login is off at once and its sessions end; links stop. **Turn on** again: active if
  they had a password, otherwise back to an invitation.
- **Guards.** Owners alone give, take or change owner and admin logins (an admin is not even offered them). Nobody
  turns off their own login or takes away their own owner role; the hospital always keeps one active owner.
- **Audited** on the staff member (`staff.invited`, `staff.updated` with roles and mobile before and after,
  `staff.disabled` with the reason, `staff.enabled`, `staff.link_sent`, `staff.password_set`); the History button shows
  them with who did each.
- The demo seed records the demo logins (except `demo.platform-ops`) in `staff_member`.

## 9ai. ABHA-ready records and QR self-registration

DEV-024 (classes in 5.27, tables in 7, screens in 10.1 point 35). Done-when: **a patient self-registers by QR on a
basic Android phone in under 2 minutes; ABHA fields stored for later**: the real-stack
`qa/e2e/tests/self-registration.spec.ts` registers on an emulated Galaxy S5 with JavaScript off over slow 3G (every
page within 6 s and under 16 KB), timed under 2 minutes, and finds the ABHA address on the record; `SelfRegIT` checks
the rules.

- **ABHA-ready.** A patient has an ABHA number (14 digits, stored without dashes), an ABHA address (`name@abdm`, or
  `@sbx` for the sandbox) and a status: NONE, SELF_DECLARED (the patient gave it; not checked) or VERIFIED (kept for
  ABDM linking, a later task). Every visit gets a `care_context_id` when it is made (a database default, so the
  insert-only visit is never changed), ready to be linked to ABHA as a care context. `registered_via` says how the record
  began (DESK, WEB_BOOKING, SELF_QR). Exports never include ABHA (9af).
- **The clinic's QR.** Settings → Patient self-registration QR (SETTINGS_MANAGE) makes a link for the working branch
  and shows it once as a QR (drawn in the browser with `qrcode`) with a printable poster in Marathi, Hindi and
  English; the list shows how many registered on each; a link can be stopped.
- **The patient's form** (`/api/r/<code>`): plain HTML like the patient pages (9ad), Marathi first; name, mobile, age,
  sex, language for messages, area, optionally ABHA number and address, and agreement that the hospital keeps the
  details for treatment (the desk gives the privacy notice and records consent, 9ac). A 6-digit code goes to the
  mobile; with it (10 minutes, 5 tries) the patient is registered at the branch, or their existing record (same mobile
  and name) is used, and the number is shown big and sent (`selfreg.done`, like other service messages). Limits: 3
  codes per mobile an hour, 30 per QR in 10 minutes.
- Reception's patient card shows "Registered by the patient, on the QR form" and the ABHA details marked "given by the
  patient, not yet verified".

## 9aj. Wards, beds and the bed board

DEV-050 (classes in 5.28, table in 7, screen in 10.1 point 36). Done-when: **the bed board shows occupied,
discharge-due, cleaning and free beds**: `BedsIT` sets beds into every state and reads them back on the board, by bed
and in the counts; `web/e2e/ward.spec.ts` shows them, and the real-stack `qa/e2e/tests/wards.spec.ts` sets up a ward
and sees its beds free.

- **Bed classes** (General, Semi-private, ICU…) belong to the hospital. Each points at a **Room** charge in the charge
  master (9w), which is its daily rate with GST; changing the charge's price changes the rate for new bill lines only.
- **Wards** belong to a branch (name, floor, kind). **Beds** belong to a ward and a class, with a code unique in the ward
  (`B1`, `ICU-2`); on the web a range like `B1-B10` adds ten. Wards, beds and classes are switched off, never deleted,
  and not while a patient or cleaning is in them.
- **A bed's state:** FREE; OCCUPIED (only an admission puts a patient in a bed, DEV-051; it keeps when and until when
  the patient is expected); CLEANING (after a discharge or transfer); BLOCKED (repair, isolation; with a reason). Nurses
  and admins (BED_MANAGE) mark a cleaned bed free and block or unblock a free bed; nothing else moves by hand.
- **The board** shows each ward's beds and the counts: an occupied bed whose expected discharge is today (IST) or
  earlier is **discharge due**. Everyone who works with patients reads it (PATIENT_READ), as do nurses and admins.

## 9ak. Admissions, bed assignments and transfers

DEV-051 (classes in 5.28, tables in 7.4, screen in 10.1 point 37). Done-when: **EC-32 and EC-33 pass**: `AdmissionsIT`
has two desks give the same bed at the same moment (one gets it, the other "Bed G1 was just given to another patient",
and the database refuses a second open assignment by itself), and a transfer at 14:37:42 that ends the first bed and
starts the next at 14:37; the real-stack `qa/e2e/tests/wards.spec.ts` admits and moves a patient as an invited
receptionist.

- **Admitting.** Reception or a nurse finds the patient, chooses a free bed (only free beds are offered; a bed being
  cleaned cannot be given, EC-35), the treating doctor, the reason and, if known, the expected discharge. The admission
  gets an IP number (`IP/2627/000001`, per branch and financial year). A patient can be admitted in one place at a time.
- **One bed, one patient (EC-32).** The bed row is locked while it is given, and unique indexes allow one open
  assignment per bed and per admission, so a second desk saving the same bed is refused with the bed's name.
- **Transfers (EC-33).** Moving a patient ends the open bed assignment and starts the next at the same minute (times
  are kept to the minute); the old bed goes to cleaning. Each assignment keeps its bed and class, so bed charges
  (DEV-056) are split by the tariff of each bed.
- **Expected discharge** and the treating doctor can be changed by the desk, nurses and doctors (DISCHARGE_SIGN); the
  bed board shows the bed as discharge due from that day. Discharge itself is DEV-059.

## 9al. Housekeeping on bed release

DEV-052 (classes in 5.28, table in 7.4, screen in 10.1 point 36). Done-when: **EC-35 passes**, "a bed released but not
yet cleaned shows cleaning and cannot be assigned until housekeeping marks it ready": `AdmissionsIT` moves a patient
out of G1, sees G1 on the cleaning list waiting 25 minutes, refuses to admit to it, marks it cleaned (40 minutes) and
then admits to it.

- When a patient leaves a bed (a transfer now, a discharge in DEV-059) the bed goes to **cleaning** and a task opens,
  in the same transaction and under the bed's lock.
- **Beds to clean** on Ward & nursing lists the open tasks, longest waiting first (an hour or more is flagged), with why
  (patient moved or discharged). Nurses and admins (BED_MANAGE) mark a bed **cleaned**: the task closes and the bed is
  free. Freeing a cleaning bed from its tile on the board closes its task too, so the two never disagree.
- Today's finished cleanings and the average minutes from release to ready show under the list.

## 9am. Ward medicines and the wristband

DEV-053 (classes in 5.28, tables in 7.4, screen in 10.1 point 37). Done-when: **EC-22 passes**, "patient banner with photo, age and UHID on every clinical screen; scanning the wristband confirms identity for ward medicines". `AdmissionsIT.ec22TheWristbandConfirmsWhoGetsTheMedicine` checks: a doctor orders, the nurse's dose with the right wristband is recorded, another patient's wristband is refused naming both and the refusal stays in the audit log, no scan needs a reason, the same slot cannot be recorded twice, a dose more than an hour early is refused, a note is needed for a held dose, a nurse cannot order and a doctor cannot record.

- The wristband carries `AMRW1:<IP number>` as a QR code and printed text, printed from the chart. A wrong wristband is the one refusal no reason can override: the nurse must find the right patient.
- When the band cannot be scanned (torn, the scanner broken), the nurse types why; the dose shows as given without a scan and the reason is kept.
- Doses are insert-only: a mistake is corrected by the next dose's note, never by changing the row.
- Not yet: the patient's photo on the banner. There is no patient photo yet, so the banner shows the initials; the photo comes with patient photos.

## 9an. Consumables at the bedside

DEV-054 (classes in 5.28 and 5.16, table in 7.4, screen in 10.1 point 37). Done-when: **a scan lowers stock and adds a bill line in one transaction**. `ConsumablesIT` checks: five pairs of gloves come from the older batch first and then the newer, priced from each batch's MRP; refused scans (not enough stock, an unknown barcode, a medicine, nothing chosen, a location being counted) change neither stock nor charges; an undo puts each batch back and reverses its lines, once and only within a day; the app cannot change or delete a line; and 30 scans at once for 20 pairs give exactly 20 charges and 10 refusals, with every bedside movement matched by its line.

- The in-patient running bill is DEV-057. Until then the lines are the patient's in-patient charges, shown on the chart with their total and read by billing; the running bill totals them, and bed charges (DEV-056) are added as lines of their own kind.
- Medicines are never charged this way: they go through a medicine order and the pharmacy (dispensing, Schedule H and H1 rules).
- A mistake after a day is not undone at the ward: billing gives a credit on the bill, as for any final bill.

## 9ao. Ward store par levels and indents

DEV-055 (classes in 5.16, tables in 7.4, screens in 10.1 points 21 and 36). Done-when: **below-par items create an indent automatically**. `IndentsIT` checks: using stock at a ward store so that it falls below its minimum puts the item on an indent in the same request, for what brings it back to par, and further use raises the line on the same indent; a nurse's request by hand joins it; the store gives at most what was asked, the stock moves through the ledger and the indent closes; given short, a new indent is there at once; a par level set when the store is already low raises the indent at once; and 20 uses at once make exactly one indent with one line asking for what is missing.

- Any movement out of a ward store counts: a bedside scan (DEV-054), an issue, an emergency issue, a transfer out, expired stock moved to quarantine, an approved count difference.
- The check runs inside the movement's transaction, so the indent and the stock change commit together or not at all. Lines are added under a shared lock on the indent, so scans at one store never wait for each other; issuing or cancelling holds it exclusively, and a movement during that time skips it rather than wait (waiting could deadlock). Issuing checks every par of the store again before it commits, so nothing is missed.
- A cancelled indent is not raised again until stock next leaves the store. To stop indents for an item, switch its par level off.
- Two movements making the first indent at the same moment use one number each; the second is skipped. Indent numbers may have gaps; they are not tax documents.

## 9ap. Bed days and the bed charge job

DEV-056 (classes in 5.28, tables in 7.4, screens in 10.1 points 14 and 37). Done-when: **EC-36 passes for all three rules** ("admission before midnight, discharge next morning; the bed-day rule is a setting: calendar day, 24-hour cycle or minimum stay; tests cover each"). `BedDaysTest` covers each rule over midnight, the minute a day begins, a month end, a year end, 29 February 2028 against 2027, and IST against UTC, and the dearest bed of each day. `BedChargesIT` admits three patients at 22:30 on 28 February 2028, one under each rule, and checks the days charged at 00:01, at 09:00 the next morning (EC-36: 2, 1 and 1), at 24 hours and a minute, and either side of the minimum, then a move to ICU re-pricing the day.

- A bed day is charged when it begins, so what the patient owes at any moment is what discharging them then would cost. The job runs every 15 minutes; admission and transfer post at once.
- The rule is the branch's setting when the patient is admitted, kept on the admission: changing the setting never re-prices a stay already begun.
- Each day is charged at the dearest bed occupied during it. A move to a dearer bed reverses that day's line and posts it again; nothing is ever changed in place.
- The price is the bed class's charge item price when the day is posted (GST included, as for every charge item).
- The discharge (DEV-059) will post up to the discharge time. Bed days are not undone at the ward; billing gives a credit.

## 9aq. The in-patient running bill, deposits and the family's page

DEV-057 (classes in 5.28, 5.17 and 5.13, tables in 7.4, screens in 10.1 points 14 and 37). Done-when: **the family sees the same total as the desk**. `RunningBillsIT` follows a stay: admitted (day 1, no deposit, no alert), a ₹5,000 deposit, the family's link (only its SHA-256 kept; the page has the initials, no scripts or images, the 9ad headers, under 16 KB), then days 2 to 4 and a second deposit; at every step the page's bed charges, total, deposit paid and deposit left or to pay equal the desk's. The drop below ₹2,000 is recorded and messaged once, the return recorded once. The real-stack `wards.spec.ts` DEV-057 test does the same through the screens and a 360-pixel phone with JavaScript off.

- **One calculation.** `RunningBills.compute` makes the figures; the desk's API, the family's page and the alert all call it. The total is every in-patient charge line so far (bed days as they begin, consumables), reversals included.
- **Deposits are advances.** A deposit is an advance on the patient's account (DEV-042, 9y): cash, card or UPI, with a receipt, under the balance lock. The deposit held is the patient's unspent balance at the branch; nothing here spends it. The final bill (DEV-060) will.
- **The low-deposit alert.** Each branch sets a level (Settings, ₹5,000 until set). Once a deposit has been taken, a stay whose money left falls below the level is low: shown at the desk and on the family's page, and each drop is recorded once and messaged once (service messages: the patient's STOP and consent apply) to each phone with a live family link, else the patient's. The message has no link: the code is kept only as its SHA-256. Before any deposit the desk sees "No deposit taken yet" and no message goes.
- **The family's page.** Sent from the desk to a family member's mobile in their language, by WhatsApp or SMS; when Settings → Messages to patients is "No message", sending is refused (`messages-off`) rather than reported as sent. 30 days, stoppable from the desk; a stay that has ended shows nothing. Never the name: initials and the IP number. It reloads itself every 30 seconds.

## 9ar. In-patient packages and overruns

DEV-058 (classes in 5.28, tables in 7.4, screens in 10.1 points 14 and 37). Done-when: **EC-41 passes** ("package overrun, a stay longer or extra items: items outside the package listed separately as patient payable; the owner can approve absorption"). `PackageSplitTest` covers days beyond the package, a dearer bed, included items, the allowance (a line part covered), the order of use and absorbing. `PackagesIT` follows a stay on a 3-day ₹20,000 package: three days inside it, 6 pairs of gloves (4 included, 2 from the allowance), 3 dressings (₹60 beyond the allowance), a 4th day outside; the owner absorbs the day (billing and admins may not), the package changed later leaves the stay alone, the family's page has the same total, and without the package the bill is every charge again. The real-stack DEV-058 test does it through the screens with a day-care package.

- **A copy of the terms.** Putting a package on a stay copies its price and terms; changing or switching off the package later never changes a stay that has it. One package at a time; putting on another ends the first.
- **What is outside.** Bed days beyond those included, a bed class the package does not name, included items beyond their units and other consumables beyond the allowance. They are listed on the running bill (and the family's page) as the patient's to pay, beside the package price. The running bill's total is the package price and what is outside it.
- **Absorbing.** Only the owner (`PACKAGE_ABSORB`, a new permission held by the owner role alone) approves that the hospital bears a line, with a reason; it is recorded once, never changed. In-patients opens for owners for this.
- The final bill (DEV-060) will print the package as one line and the lines outside it as their own.

## 9as. Discharge: the summary and the four ways a patient leaves

DEV-059 (classes in 5.28, 5.11 and 5.10, tables in 7.4, screens in 10.1 point 37). Done-when: **EC-34 passes** ("discharge against medical advice, absconding, death: separate discharge types with their own documents; death sets the patient deceased, stops all reminders and messages"). `DischargesIT` signs each: against medical advice (a draft, what signing needs, a nurse refused, the stay closed and the bed to cleaning, the declaration naming who took the patient, the witness and the risks, in English and Marathi, a PDF; signed once and never changed), absconding (the report with who noticed and who was informed; no summary), and death (recorded the next morning after midnight's bed day: the patient deceased at the time of death, that bed day reversed, the future appointment cancelled, the family's link stopped, any message for the patient `skipped_deceased`, the cause-of-death sheet for Form 4, and no new admission). The real-stack DEV-059 test signs on screen and prints real PDFs.

- **Versions.** Drafts and the signed summary are versions, never changed (as signed notes, 9m). Signing needs the type's fields and the time; once signed the stay is closed and nothing more is written.
- **Signing discharges.** The bed stay ends at the discharge time, the bed goes to cleaning (DEV-052), bed days are posted up to that time and any posted after it reversed (DEV-056), and the running bill stops. The final bill is DEV-060.
- **The four types and their documents.** NORMAL: the discharge summary. DAMA: the summary (marked "Against medical advice") and the declaration for the patient or relative, a witness and the doctor to sign. ABSCONDED: the report (last seen, noticed by, search made, who was informed; a note to tell the police where the law requires it). DEATH: the death summary and the cause-of-death sheet (I a–c, II, manner) for the doctor's Medical Certificate of Cause of Death (Form 4, Registration of Births and Deaths Act, 1969); the sheet says it is not the certificate. Each prints in English, Marathi or Hindi from `discharge/v1.html`; the template version is recorded at signing so a reprint is the same.
- **A death stops everything for the patient.** `patient.deceased_at`; `Notifications` writes any later message for them as `skipped_deceased` and `Delivery` skips one queued before (sign-in codes, not tied to a patient, still go); future appointments are cancelled without a message; family links stop; the patient cannot be admitted again.

## 9at. The final bill: the payer's share and the patient's

DEV-060 (classes in 5.28, 5.18 and 5.10, tables in 7.4, screens in 10.1 point 37). Done-when: **the split matches the approved pre-authorisation amount** (`FinalBillsIT`, `PayerShareTest`, `FinalBillLinesTest`).

- **Pre-authorisation.** A stay has at most one, with a payer and the policy number. Each answer from the payer is a new insert-only row; an enhancement is a later approval with the new total. The latest answer counts. After the final bill, later answers belong to the claim (later tasks).
- **The final bill is an ordinary bill tied to the stay.** It is made after the discharge is signed (the charges are complete then) from the live stay charges: the package as one line and what lies outside it, or bed days and consumables grouped. Other charges may be added by hand; refreshing replaces only the stay lines, and only when they changed. One bill per stay that is not cancelled; a cancelled one (BILL_CANCEL) lets a new one be made.
- **The split.** The payer pays the payable less the lines marked "patient pays alone" (diet, a phone, items the policy leaves out), down to the rupee, and never more than the approved amount. The patient pays the rest. With no approval (none asked, or rejected) the patient pays it all; while a pre-authorisation waits for an answer the bill cannot be finalised.
- **Finalising.** The screen sends back the payer's share it showed; if the approval or the lines moved since, nothing happens (`split-changed`). Then the bill is numbered (gap-free, as every bill), the payer's share is written once (`bill_payer_share`, insert-only; never changed, as the bill: 9y), and the patient's deposits (their balance) are spent on the patient's share under the balance lock. What is left of the deposits stays on the balance, to be refunded from the account (DEV-042).
- **What the patient owes.** `Allocations.net` takes off the payer's share, so the account, payments, credit notes and refunds see only the patient's part. The payer's part is a receivable for the claim.

## 9au. Reports on the replica

DEV-062 (classes in 5.21, servers in 11a.9). `ReportsDatabase` decides where reports read. With `amracare.reports.db-url` set (production: `AMRACARE_REPORTS_DB_URL`, the replica db-2) it keeps a small read-only pool of its own (5 connections, 3-second connect timeout, not a Spring `DataSource` bean, so Flyway, health and every other read and write see only the primary). Each read is one read-only transaction; it first asks the replica how far behind it is (seconds since the last replayed change, counted only while it has received changes it has not yet applied). More than 5 minutes behind, or not reachable, and the read runs on the primary instead, and the replica is left alone for a minute, so reports stay available and the desk never waits on a dead replica. An error in the query itself is not hidden by a retry on the primary. Without a replica every read is on the primary. Only reads come here: the dashboard's summaries are still refreshed on the primary (DEV-044), and the figures on the replica are those summaries a moment later. Tenant isolation is the same on both (row-level security is in the copied database; `TenantScope` works in a read-only transaction).

## 9av. Payers' plans and patients' coverage

DEV-070 (classes in 5.18, tables in 7.4, screens in 10.1 points 10 and 37). Done-when: **coverage is shown at registration and admission** (`CoveragesIT`, `coverage.spec.ts`, `inpatients.spec.ts`).

- **Plans.** A payer's plan (an insurer's product, a scheme's package list, a company's staff cover) may carry the room rent it pays a day and the share the patient pays. They are shown to the desk; they do not change any bill by themselves (the final bill's split is DEV-060, 9at).
- **Coverage belongs to the patient**, not to a stay: payer, plan if known, the member, policy or card number, whose cover it is (the patient's own, or a spouse's, parent's, child's or someone else's with the holder's name), the dates and the sum insured. The desk adds it when registering or later; it shows on the record and when admitting.
- **Never edited.** A lapsed or wrong cover is ended with a reason (kept and shown on request) and a new one added; the database keeps an ended cover unchanged. Whether a cover is usable is worked out each time against today in India.
- **Merged records.** Records are not moved on a merge, so a merged record's covers show on the record it was merged into; new covers go on the survivor.
- **Pre-authorisation from a cover.** Starting a stay's pre-authorisation, the desk picks one of the patient's current covers; its payer and number are used and the cover is recorded. Another payer can still be typed in.
- **Privacy.** Member and card numbers are not health IDs and are never put in bulk exports.

## 9aw. The pre-authorisation workflow and its papers

DEV-071 (classes in 5.18 and 5.28, tables in 7.4, screens in 10.1 point 37). Done-when: **EC-46 passes**: approved for less than the estimate, the amount is recorded, the bill so far shows what the payer covers and the patient's share, and an enhancement is asked when needed (`PreauthWorkflowIT`, `preauth.spec.ts`, the real-stack DEV-060 test).

- **Papers first.** A hospital lists the papers a pre-authorisation needs, for every payer or for one (Settings); until it adds its own the standard six are used (the signed form, the card, a photo ID, the doctor's notes, the estimate, and supporting reports if any). A stay copies the list when its pre-authorisation starts, so later changes to the list never change a stay's checklist; papers the payer asks for later are added to the stay. The desk ticks each paper ready; the request cannot go until every required paper is.
- **Requests and answers alternate.** The first request carries the estimate. While it waits nothing else goes. The payer's answer answers that request. After an approval, an enhancement asks for a new total above it; after a rejection, a reconsideration asks again. Requests, like answers, are insert-only.
- **Approved for less (EC-46).** The status says "approved for less than asked" with both amounts. The bill so far shows what the payer covers (the approval at most, whole rupees) and the patient's share; deposits and the low-deposit alert are measured against the patient's share. At 90% of the approval the desk is told to ask for an enhancement soon; above it, to ask now or collect the rest. While an enhancement waits the old approval still counts.
- **Not changed afterwards.** After the final bill no paper, request or answer is added; later dealings belong to the claim (DEV-073).
- **Paper copies.** The checklist records that each paper is ready and who ticked it; scanned copies are kept with the claim (DEV-073), not here.

## 9ax. The claim tracker

DEV-073 (classes in 5.18 and 5.28, tables in 7.4, screens in 10.1 point 38). Done-when: **EC-47 to EC-49 pass** (`ClaimTrackerIT`, `ClaimStateTest`, `claims.spec.ts`, the real-stack DEV-060 test):

- **EC-47** an insurer's query with a deadline: the claim shows **Query open**, the query is listed under **Queries to answer** with the days left, and `ClaimReminderJob` sends `claims.query_due` once to the hospital's reminder mobile `remind_days` before the deadline. The message names the payer, the claim number and the date, never the patient. Money cannot be recorded while a query is open.
- **EC-48** a partial settlement with deductions: each deduction is a line with a reason (TDS, non-payable items, room rent limit, co-pay, proportionate, tariff difference, other). TDS counts as received. What is still to come either moves to the patient, which adds a `bill_payer_shortfall` row so the patient's due on the same final bill grows (the bill is not changed, handbook 9y), or is written off. A write-off is asked by one person and approved or refused by another with `CLAIM_WRITE_OFF` (the owner), never the one who asked.
- **EC-49** a rejection keeps its reason code and the payer's words, and **Rejections by payer and reason** counts the claims and amounts per payer and reason between two dates. A rejected claim can be appealed (back to Sent), moved to the patient or written off.

Rules:
- Everything about a claim is insert-only (`claim`, `claim_event`, `claim_deduction`, `claim_document`), with no UPDATE or DELETE grant. The figures and the status are computed from the events (`ClaimState`). Steps on one claim are kept in order by a transaction advisory lock on its id: `FOR UPDATE` needs an UPDATE grant, so it is not used.
- A claim is made only from a final bill with a payer's share, one claim per bill. An enhancement asks for more, but never more than the bill payable; when the payer approves more than its share on the bill, the difference is given back to the patient with a credit note, not by changing the bill.
- Claim papers are kept as `bytea` with their SHA-256, one per `uploadId`. Opening one is audited (`claims.paper_opened`).
- What is approved for the DLT and WhatsApp template `claims.query_due` must match `templates.json`.

## 9ay. Claim receivables by payer and age

DEV-074 (classes in 5.28, screen in 10.1 point 38). Done-when: **totals match claim events** (`ClaimTrackerIT.receivablesByPayerAndAgeMatchTheClaimEvents` sums the event tables in SQL, independently of `ClaimState`, and checks the report's total, the payer rows and the claim list against it on two dates; the real-stack DEV-060 test checks the ₹50 left on its claim).

- The report is computed, never stored: as of a date, every claim made by the end of that day (IST) with only the events that happened by then, through `ClaimState`, the same arithmetic the claim screen shows. A report for an earlier date therefore gives what was owed then, even after later payments.
- What is owed is the claim's outstanding amount: claimed (the last enhancement) less paid, TDS, moved to the patient and approved write-offs. Deductions other than TDS stay owed until moved to the patient or written off, so the clerk sees them.
- Age is counted in days from the first time the claim was sent; claims not yet sent are their own column. Buckets: 0–30, 31–60, 61–90, 91–180, over 180.
- Billing (CLAIM_MANAGE) and people with REPORTS_VIEW see it. It reads the primary database, like the claim screen, so it agrees with the claims to the rupee.

## 9az. Doctors' payout rules and payout lines

DEV-075 (classes in 5.29 and 5.17, tables in 7.4, screens in 10.1 point 39). Done-when: **EC-54 passes** (`PayoutsIT.ec54ARefundAfterTheMonthClosedIsANegativeLineInTheNextMonth`: a doctor's bill is paid in two parts, the owner closes the month at the total he saw, the bill is cancelled and refunded, and the negative lines go in the next month while the closed month's total stays; `PayoutMathTest` checks the arithmetic against hand-made examples; the real-stack DEV-075 test pays a bill in halves and cancels it).

- **Who earns a line:** the billing desk names the doctor on a charge line (**Doctor who earns it**). Lines without a doctor (medicines, in-patient bed days, offline counter bills) earn nobody a payout.
- **Rules are configuration:** a rule is for a doctor or any doctor, and for one charge, a kind of charge or all charges. It pays a percentage of the line before GST, a fixed amount a unit, a fee once per visit (bill), or nothing. The most specific rule in force on the day a bill is finalised applies, and is kept with the line (`payout_basis`), so a later rule never changes a bill already final. A rule starts today or later and replaces the rule of the same scope from its date. A payout is never more than the line before GST.
- **Earned when paid:** payout lines follow the money in the same transaction as the money. The share of a line earned is the share of the bill's payable received: the patient's money on the bill plus the payer's settlement on its claim (TDS counts as received). Part payment pays out in part. A discount credit note after payment moves money back, so the doctor gives back that share. A cancelled bill gives everything back, step by step as its money moves back.
- **Months:** a line goes in the month it happens (India time). The owner closes a month once it is over, at the total he saw (`payout-changed` if it moved). Nothing is written into a closed month (the service and a trigger both refuse), so money that moves later is a line in a later month (EC-54). Statements with TDS on professional fees for visiting consultants come in DEV-076; salaried doctors are paid through payroll.
- Everything is insert-only. Billing knows nothing of payouts: it publishes `BillMoneyChanged`, and `payout` reads bills only through `billing.BillEarnings` and `claims.ClaimTracker.paidByPayer`.

## 9ba. Monthly payout statements with TDS

DEV-076 (classes in 5.29, tables in 7.4, screen in 10.1 point 39). Done-when: **the statement matches a hand-calculated sample** (`StatementMathTest` works five months by hand across the threshold, with a refund month carried forward; `PayoutsIT.dev076StatementsWithTdsMatchAHandCalculation` closes two months for a visiting consultant with a PAN, one without and a salaried doctor, and checks every figure and the printed statement).

- **When:** closing a payout month (9az) writes, in the same transaction, one statement per doctor with payout lines that month. A month closed before DEV-076 gets its statements when first opened. Statements never change.
- **TDS (visiting consultants):** fees for professional services under the Income-tax Act 2025, section 393(1) (Table Sl. 6(iii)(D)(b); earlier section 194J of the 1961 Act): 10%, or 20% when no PAN is given, once the tax year's fees from the hospital pass ₹50,000 (since 1 April 2025). The tax year runs April to March and counts the doctor's statements at every branch, because the hospital deducts the tax. When the threshold is passed, TDS is taken on the whole year's fees, less what was taken before, rounded to the rupee; later refunds do not give TDS back on a statement. The rates and the threshold are the hospital's settings (**TDS on professional fees**), so a change in the law needs no release; check them each April.
- **Salaried doctors** (EMPLOYEE) get a statement of what they earned with no TDS: they are paid, and taxed, through payroll.
- **More given back than earned:** the statement pays nothing and carries the balance (negative) to the doctor's next statement at that branch.
- AmraCare does not file TDS returns or issue Form 16A; the hospital's accountant does, from the statements. The PAN is shown to people with PAYROLL_VIEW or PAYOUT_MANAGE and is not written to the audit log.

## 9bb. Duty roster and shift swaps

DEV-077 (classes in 5.30, tables in 7.4, screen in 10.1 point 40). Done-when: **EC-51 passes** (`ShiftMathTest`; `RosterIT.ec51ANightShiftBelongsToItsStartDateAndSwapsMoveDuties`; the browser and real-stack DEV-077 tests).

- **EC-51:** a duty belongs to the day its shift starts. A shift whose end is at or before its start ends the next day: a 22:00–07:00 night planned for the 5th is listed on the 5th only, and has 120 minutes on the 5th and 420 on the 6th in `minutesByDate`. The split by date is only for allowance rules (night hours, holidays) in payroll; attendance and pay count the duty on its start date. Paid minutes are the duty less its break.
- **Shifts** belong to a branch. A duty copies its shift's times when planned, so changing a shift later moves no planned duty. A shift can be switched off; it is never deleted.
- **No overlap:** a person's duties never overlap (a shift ending at 07:00 and one starting at 07:00 do not). Every change takes a lock per person; a batch of duties is saved all or none.
- **Swaps:** the person on a duty asks a colleague to take it or to exchange it for one of the colleague's duties; the colleague accepts or declines; a planner (ROSTER_MANAGE) who is neither of the two approves or rejects. Approving cancels the duties and writes the new ones (marked as swapped) in one transaction, refusing any overlap. Only duties not yet started can be swapped. A duty is never changed, only cancelled with a reason.
- Everyone on the staff sees the branch's roster (ROSTER_VIEW). Planning, shifts and approvals are for admins and owners (ROSTER_MANAGE).

## 9bc. Attendance from the phone

DEV-078 (classes in 5.30, tables in 7.4, screen in 10.1 point 41). Done-when: **EC-52 passes** (`AttendanceMathTest`; `AttendanceIT.ec52AMissingCheckOutIsFlaggedNextMorningAndASupervisorConfirmsTheHours`; the browser test and the real-stack DEV-077/078 test).

- **On the phone:** staff check in and out in the staff web app on their phone (it is a PWA; the patient app does not carry staff logins). The browser gives the phone's location when the button is pressed, and the camera takes the selfie (`capture="user"`), shrunk to a JPEG of at most 640 pixels before it is sent. There is no tracking: the location is read only at the punch.
- **At the branch:** a punch is refused when the phone is farther from the branch's place than its radius plus the reported accuracy, or when the accuracy is worse than the branch allows. The administrator sets the place by standing at the entrance and using the phone's location. A selfie is asked for when the branch says so (the default).
- **EC-52:** a check-in still open is flagged the next morning: at 08:00 India time on the day after the check-in, or two hours after the duty's expected end if that is later (so a night duty ending at 07:00 is flagged at 09:00, and checking out at 07:05 is normal). Once flagged, the person cannot check out; a supervisor (ROSTER_MANAGE), never for their own day, confirms when they left, with a note. The confirmed minutes are what payroll counts.
- **Night duties (EC-51):** a check-in matches a duty starting within three hours or already running, and the day of attendance is the duty's day.
- **Privacy:** a selfie is personal data under the DPDP Act. It is kept 90 days to settle disputes and then erased (the punch stays). Only supervisors see selfies, and every look is in the audit log. Tell staff in the joining letter or the privacy notice that attendance uses location at the punch and a selfie.
- Punches are never changed or deleted; the same punch sent twice (one `uploadId`) is saved once.

## 9bd. Payroll

DEV-079 (classes in 5.30, tables in 7.4, screen in 10.1 point 42). Done-when: **EC-53 passes; payslips on WhatsApp** (`PayrollMathTest` and `PayrollIT` with figures worked by hand: a nurse joining on 10 March paid 22 of 31 days with PF, ESI and no professional tax, a doctor leaving on 15 March with PF on the ceiling, professional tax and TDS; the owner approving sends one `payroll.payslip` message each; the real-stack DEV-077 test checks the message on WhatsApp).

- **Who:** admins (PAYROLL_VIEW) keep payroll details and salaries and prepare a month. Only the owner (PAYROLL_APPROVE) approves it, changes the rules or discards a draft. Approved payrolls never change; a later correction goes in a later month.
- **EC-53 proration:** a person joining or leaving in the month is paid the days employed (both ends counted), by the days in the month (the default) or by 30 (a setting).
- **Deductions** (each can be switched off for the hospital): employee PF 12% of the basic paid, on at most ₹15,000; employee ESI 0.75% when the full monthly gross is ₹21,000 or less; Maharashtra professional tax (men: nil to ₹7,500, ₹175 to ₹10,000, then ₹200; women: nil to ₹25,000, then ₹200; ₹300 in February); TDS on salary under the new regime projected from the full monthly salary (standard deduction ₹75,000, slabs, rebate to ₹12 lakh with marginal relief, 4% cess). Employees who chose the old regime, or have other income, need the accountant's figure: AmraCare does not take declarations yet. Employer PF and ESI shares, PF and ESI returns, PT returns and Form 130 (earlier Form 16) are the accountant's work from the payroll.
- **Payslips:** approving sends each person `payroll.payslip` (the month and the net pay) to their mobile, and the payslip shows under **My payslips** on the Attendance screen. Register the template with WhatsApp and DLT.
- Salaries are kept as structures from a month (insert-only); the one in force for a month is used. A salary from a month already approved is refused.
- Worked minutes from attendance are shown on each payslip; pay is by days employed, not by hours (overtime and loss of pay come later).

## 9be. Staff licences

DEV-080. Done-when: **EC-55 passes** (`LicenceIT`: a pharmacist's pharmacy council licence ending in 60 days gets the 60-day reminder at once and only once, the 15-day one on the day, and on the day after it ends the pharmacist role is held back everywhere (`/api/me` shows no pharmacist permissions; a nurse in date keeps hers); recording the renewal lifts the hold at once; `licences.spec.ts` in the browser).

- **Which licence each role needs:** nurse → nursing council licence; pharmacist → pharmacy council licence; doctor → medical council registration. Other roles need none. Staff managers (STAFF_MANAGE: admin, owner) record a licence or its renewal on the Staff screen under **Licences** (number, council, valid until; at most ten years ahead). Licences are insert-only: a renewal is a new row and the old one stays on file. Audit `staff.licence_recorded`.
- **Reminders:** `LicenceJob` (every `amracare.staff.licence-check-every`, default an hour) and every recorded licence run `Licences.check`: 60 days or fewer before the end, `staff.licence_due` goes to the person's mobile and the hospital's mobile (dedup `licence:<id>:60`); 15 days or fewer, again (`licence:<id>:15`); after the end, `staff.licence_expired` once (`licence:<id>:expired`). Register both templates with WhatsApp and DLT.
- **The hold:** from the day after `valid_until` (IST) the role is held back in `role_hold`. `identity.SecurityCurrentUserProvider` asks `RoleHolds` (implemented by `staff.Licences`, cached for one minute per user) on every request and takes held roles out of the `CurrentUser`, so every `Access` check, `/api/me` and the menu see the person without that role. Their other roles keep working. A person whose only role is held can still sign in; every screen shows their licence notice (`GET /api/me/licences`). Recording a renewal lifts the hold at once on this server and within a minute on others.
- A licensed role with no licence on file is shown as **Not on file** and is not held back: the hospital records licences as it collects them. Enter them before go-live.
- Changing a person's roles is still Keycloak's (9ah); a hold never changes Keycloak.

## 9bf. Tally export

DEV-082. Done-when: **imports cleanly into a test Tally company**. Checked here by `TallyXmlTest` (well-formed XML, Tally's signs, GST worked by hand) and `TallyIT` (a day's two bills, a discount credit note, cash receipts and a goods receipt become six vouchers that each balance, on ledgers that are all in the masters file, dated right, with no patient names; the same files on a second download; a second export of the period refused). The real-stack DEV-075 test exports from the screen. **The import itself must be tried once in TallyPrime** (a test company, educational mode is enough) before a hospital relies on it: Import, Masters with the masters file, then Import, Transactions with the vouchers file.

- **Who:** TALLY_EXPORT (admin, owner, billing), at the working branch (each branch is its own GST registration). Menu **Tally export**.
- **What goes out**, for a period (at most three months, ending today or earlier, IST) up to the moment of the export:
  - **Sales**: each bill finalised: Dr Patients (payable); Cr income by kind (consultation, procedure, lab, room, other; pharmacy for medicines; in-patient charges) at the taxable value; Cr Output CGST and SGST at half the rate each; the round-off.
  - **Credit Note**: approved bill credit notes (discounts and cancellations; a cancelled bill stays in its sale and the cancellation is its credit note) with their GST by rate (`bill_credit_note_rate`), and pharmacy returns with GST at the item's rate. Dr discounts or pharmacy returns and Output GST, Cr Patients.
  - **Receipt**: cash, card and UPI payments (advances too); Dr Cash, Card collections or UPI collections, Cr Patients. A credit note used to pay is not money and is already in its credit note. Payer settlements: Dr Bank (and TDS receivable for TDS the payer deducted), Cr Patients, dated by the payer's letter.
  - **Payment**: refunds: Dr Patients, Cr Cash or Bank.
  - **Purchase**: goods received, dated by the supplier's invoice, the invoice number as reference: Cr the supplier (a ledger per supplier under Sundry Creditors, with its GSTIN); Dr Purchases at each rate (taxable worked back from the GST-included amount) and Input CGST and SGST, or Input IGST when the supplier's GSTIN is from another state than the branch's; the invoice's round-off.
- **Masters file**: every ledger the vouchers use, under Tally's own groups (Sundry Debtors, Sundry Creditors, Sales Accounts, Purchase Accounts, Duties & Taxes with the GST duty head and rate, Cash-in-Hand, Bank Accounts, Current Assets, Indirect Expenses). Ledger names are the hospital's (**Ledger names in Tally** on the screen); GST and purchase ledgers get the rate added ("Output CGST 6%").
- **No patient data:** all patients post to one Patients ledger; vouchers carry bill, receipt and credit note numbers only. Patient-wise dues stay in AmraCare (receivables, 9ay).
- **Twice by mistake:** an export of a period that overlaps an earlier one is refused (`tally-overlap`) unless **Export again anyway** is ticked; each voucher carries `REMOTEID amracare-<id>`. An export with problems (a voucher that does not balance, a ledger missing, a goods receipt whose lines differ from its total by more than ₹1) is refused (`tally-problems`) and the preview lists them.
- Audit `tally.setting_saved`, `tally.exported`, `tally.downloaded`.
- Not yet: inventory (stock items) in Tally, bill-wise references for debtors, e-invoicing. The accountant reconciles UPI and card collections with the bank.

## 9bg. Patient app records, bills and payment

DEV-090 (app in 10a, store checklist in 10a.3). Done-when: **store-ready build passes the review checklist** (`mobile/src/store.test.ts` checks what the code can show; 10a.3 lists the rest, for the founder). `PatientAppIT`: a patient sees only their own record, what the doctor signed, the prescription PDF, a lab report only after the doctor saw it, their bills, and pays the due by UPI until the webhook marks the bill paid; another number is refused; staff tokens are refused. The real-stack patient test reads each profile's visits and bills through Keycloak and Traefik.

- **Who may see a record:** the verified number's own records and those it holds a consented guardian link for (`PatientRecords.tenantOf`, EC-01, EC-07). Every read applies that record's hospital, so row-level security still holds; `app.patient_phone` is only ever set from the verified token. Another record: `patient-not-found` (422).
- **What the patient sees (module `patientapp`, `/api/patient/records/{patientId}/…`):**
  - **Visits:** each OPD visit (hospital, branch, doctor, time) with the diagnosis of the latest signed note. A visit shows the signed note's complaint, diagnosis, advice (plan) and follow-up; **never the history or examination**, which stay with the doctors. Drafts are never shown.
  - **Prescription:** the version in force, its medicines in plain words, and its PDF (the one already made after signing, in the patient's language when there is one; `pdf-not-ready` until then).
  - **Tests:** waiting; result in with the doctor (no summary, no file); ready once a doctor has reviewed it (summary, out-of-range flag, the doctor's comment, the report file); cancelled. A corrected result needs a new review.
  - **Vitals** taken at that visit.
  - **Bills:** final and cancelled bills (never drafts), lines, payments, and what is due (`billing.PatientAppBills`, the same sums as the desk).
- **Pay by UPI:** `POST …/bills/{id}/upi` starts a UPI order for exactly what is due (`Payments.startUpiFromPatientApp`, the desk's rules: one UPI payment waiting on a bill at a time, never more than due). The app opens the `upi://` link in the phone's UPI app; the bill shows paid when the gateway's webhook or the status job confirms (9x). Created by `patient:<login>`, audited as `billing.upi_started` from `patient-app`. With the pretend gateway (no Cashfree keys yet, DEV-061) the link does not reach a real bank.
- **Files** (`prescription.opened_in_app`, `lab.report_opened_in_app` in the hospital's audit log) are sent with `Cache-Control: no-store`; the app saves them in its cache and opens them with the phone's share sheet.
- **Delete my login (store rule):** Privacy, **Delete my AmraCare login**, asked twice, then the app signs out. `POST /api/patient/account/deletion` writes `patient_login_deletion` (asking again returns the same request). Operations see the list on the Platform operations screen (`/api/platform/login-deletions`, OPS_MANAGE), delete the Keycloak user of that number in the `amracare` realm by hand within 30 days, then **Login deleted: mark done** (audit `patient_login.deleted`). Hospital records stay with each hospital, as the law requires; asking a hospital to erase or correct them is a data-rights request (9ac). The web form for people without the app (`https://amracare.in/delete-login`, required by Google Play) is in 10a.3.

## 9bh. Refills

DEV-091 (module `refill`). Done-when: **request → doctor approval → pharmacy → "ready" works** (`RefillIT`: the patient asks in the app, once; a pharmacist cannot approve; the doctor approves and the patient is messaged; the pharmacy marks it ready (message) and collected; the app's tracker shows each step; a decline needs a reason the patient is told; the patient cancels one while it waits; a prescription changed after the request cannot be approved as asked; a prescription over six months old needs a visit. `refills.spec.ts` in the browser, `records.test.tsx` in the app.)

- **Asking (patient app):** on a visit's prescription, **Ask for a refill**. Only the prescription in force, signed within 180 days; one open refill per prescription (`refill-open`). The number that asked (the patient or a guardian) is kept and gets the messages. The patient can cancel while it waits for a doctor.
- **The doctor** (PRESCRIPTION_WRITE) sees **Refill requests (N)** on the OPD / Doctor desk with the medicines and the patient's note: **Approve refill**, or **Decline** with the reason (5–300 letters; the patient is told). Approving is refused if the prescription was changed after the request (`rx-changed`); decline it and the patient asks again. The patient gets `refill.approved` or `refill.declined`.
- **The pharmacy** (DISPENSE) sees **Refills** on the Pharmacy screen: **Mark ready** (the patient gets `refill.ready` with the branch) and **Collected**. Medicines are given and billed as usual (Dispense prescriptions, Billing); a refill only tracks the request. Register the three templates with WhatsApp and DLT.
- **Steps are events** (like claims): the state is the last event; each step is taken under the refill's advisory lock and only from the state before it (`refill-state`). Audit `refill.requested` (from `patient-app`), `refill.approved`, `refill.declined`, `refill.ready`, `refill.collected`.

## 9bi. Home BP and sugar

DEV-092 (module `homelog`). Done-when: **the doctor sees the trend in the consult screen** (`HomeLogIT`: readings checked on entry, removed ones left out, averages over 7 and 30 days as worked by hand, only staff with PATIENT_READ_CLINICAL; `hometrend.spec.ts` on the OPD / Doctor desk; `homelog.test.tsx` in the app).

- **Patient app:** tile **Home BP & sugar**: BP (upper, lower, pulse) or sugar (mg/dL; fasting, after a meal, any time), measured now; the last 90 days, each marked "higher than usual" or "lower than usual" as a hint; **Take off** for a mistake. Readings older than 30 days or in the future are refused. A guardian logs for a child's record the same way.
- **Doctor:** on the desk, for the patient with the doctor, **Home BP and sugar (from the patient app)**: BP averages over 7 and 30 days with how many were high, the fasting sugar average, a BP chart (upper and lower lines, dashed 140/90) and a sugar chart (dashed 126), each on its own axis, with a tooltip on each point and the readings as a table. Opening it is audited (`home_readings.viewed`). Nothing is shown when there are no readings.
- **Marks** (adult targets, a hint only): BP high at 140/90 or more, low under 90/60; sugar low under 70, high at 126+ fasting or 200+ otherwise. The doctor decides.
- Insert-only; taking a reading off adds a row to `home_reading_removed`.

## 9bj. Who opened my record

DEV-093. Done-when: **EC-09 passes** ("Access log shown in the patient app with role, name and time": `AccessLogIT`: the desk opens a patient's details, the doctor her readings twice and her results; the patient's app lists exactly those, with names from the staff list, roles, branch and time, the two readings opens counted together; another record's opens are not shown; a refused read is not logged; another number is refused; the log cannot be changed. `accesslog.test.tsx` in the app.)

- **What is logged** (in `access_log`, insert-only and tenant-isolated since V2, kept even when the request later fails, `AuditLog.recordRead` or `@ClinicalRead`): opening a patient's details (`details`), a visit and its note (`consultation`), the list of visits (`visits`), a prescription (`prescription`), BP and other readings (`vitals`), test results (`lab-results`), a lab report file (`lab-report`), home BP and sugar (`home-readings`). Each row has the staff login, their roles, the branch and the time. Searching for a patient and the queue lists are not record opens.
- **What the patient sees:** in the app, **Who opened my record**: the last 12 months for the chosen person, newest first, each as name (from the hospital's staff list; "AmraCare support" for support under an owner's grant; "Former staff member" for a login no longer on the list), role, what was opened, branch and time; several opens of the same part by the same person within an hour are one line with "(N times)". A guardian sees it for the child's record.
- If something looks wrong, the patient makes a complaint (Privacy, 9ac); the owner sees every view in the hospital's audit log.

## 9bk. Teleconsultation

DEV-095 (module `telecon`), by the Telemedicine Practice Guidelines 2020 (Board of Governors in supersession of the MCI, part of the Indian Medical Council (Professional Conduct, Etiquette and Ethics) Regulations). Done-when: **consent, identity check and record of call saved** (`TeleconsultIT`: only a listed doctor with a registration number; no start without recorded consent when the doctor starts it; what was checked is required unless the patient is known; caregiver named; the record saved once, by that doctor; implied consent when the patient called in; the rows cannot be changed or deleted; opening it is in the patient's access log; `teleconsult.spec.ts` in the browser).

- **Who:** CONSULT_WRITE, and the login must be a doctor on the hospital's list (the doctor's login, or the staff member's linked doctor) with a medical council registration number on the record; name and registration are copied onto every teleconsultation. Menu **Teleconsultation**.
- **At the start:** the patient (searched), mode (video, phone, chat), who started it (patient, doctor, caregiver, health worker), first consultation or follow-up, how the patient was identified (known to the doctor; name, age and address given; photo ID seen; a caregiver vouches, with the caregiver's name) and what was checked, and consent: implied when the patient started it, otherwise asked, ticked and how it was given (guidelines 3.4, 3.5).
- **At the end:** complaint, what was seen or told, advice (required), outcome (advice given, must be seen in person, sent to emergency, call did not go through), follow-up. Once only.
- **Kept** insert-only, like other medical records (the guidelines ask for the record of the call and the patient's details to be kept); audit `teleconsult.started`, `teleconsult.ended`; reading one is an access-log entry (`teleconsultation`, 9bj).
- **Not yet:** prescribing within a teleconsultation. The guidelines limit which medicines can go by video (List A), by audio or chat for follow-ups (List B), and forbid List C (Schedule X and NDPS) entirely; until those lists are on the formulary, the doctor prescribes at an in-person visit or writes advice only. The call itself runs on the doctor's own phone or video app; AmraCare keeps the record.

## 9bl. Lab analysers

DEV-096 (module `analyser`, bridge in `tools/lab-bridge`). Done-when: **one analyser model sends results end to end**. `AnalyserIT` does it for the **Mindray BC-5150** (haematology, HL7 v2.3.1 ORU^R01): a test is ordered, the admin adds the analyser, the real bridge is started (Python) and the analyser's message is sent to it over MLLP; the bridge posts it, AmraCare answers the ACK (`MSA|AA|<control id>`), the test is RESULTED with the values as its summary, flagged abnormal, with a PDF, and waits for the doctor's review; the same message again makes no second result; a sample id that matches nothing waits on the lab desk and is attached by hand; an unknown key and a switched-off analyser are refused. `AnalyserMessagesTest` reads the Mindray message and an **Erba XL-640** ASTM message (biochemistry); `tools/lab-bridge/test_bridge.py` checks MLLP, ASTM frames with checksums (a bad frame is NAKed and resent) and the spool when AmraCare cannot be reached (CI runs it). **Before go-live**, connect the hospital's own analyser once and compare a run against its printout.

- **Set-up (Lab & investigations, LAB_MANAGE):** **Add an analyser** (name, make and model, HL7 or ASTM). Its key is shown once; AmraCare keeps only the SHA-256 (`lab_analyser_key`, the one table read before the hospital is known). **Switch off** stops its messages at once. The lab PC runs `bridge.py` with that key (tools/lab-bridge/README.md); the analyser's LIS settings point at the lab PC.
- **Sample ids:** each waiting test shows its **Sample id** on the lab desk (the last 10 hex digits of its id, in capitals): write it on the tube and enter it at the analyser. A sample id matches only an open (not cancelled) test at the analyser's branch, and only if exactly one.
- **A message** (`POST /api/lab-bridge/messages`, text, header `X-Analyser-Key`, outside the staff API): kept as received (`lab_analyser_message`), then each specimen: HL7 OBR-3 (or OBR-2) as the sample id and its NM/ST OBX as values (code, value, units, range, flag; LOINC codes shown by the analyser's short name); ASTM O-3 (or O-4) and its R records. A match becomes the test's result through `LabOrders.recordFromAnalyser`: a PDF from template `lab-report/v1` (values, units, ranges, flags, the analyser, "a doctor reviews them before they are shared"), summary like `WBC 7.12 10*3/uL; HGB 10.2 g/dL (L)`, abnormal when any value is flagged H, L or A, uploaded by `analyser:<id>`; a later message for the same test is a correction ("Sent again by the analyser"), and the same message again is saved once (upload id from the control id and sample id). The doctor reviews it like any result, and the patient sees it only after that (9bg).
- **Not matched:** **Results from analysers to attach (N)** on the lab desk (30 days): the sample id sent, the analyser, the values; **Attach** to the test with the right sample id (audit `lab.analyser_attached`).
- **The answer** to the bridge: HL7, an ACK (AA, or AE with the reason) the bridge passes back to the analyser over MLLP; ASTM, `OK` (the bridge has already ACKed each frame). If AmraCare cannot be reached, the bridge keeps the message in its spool folder, sends it again every minute, and (HL7) answers AE so the analyser keeps its copy.

## 10. Staff web app

`web/`, React 19 + TypeScript, built with Vite. Installable (PWA). No router library: four kinds of page and a small `history` hook are enough until real screens arrive.

### 10.1 How it works

1. **Signed out:** our own sign-in page (`/`, or any path the user opened). It works without Keycloak, so Lighthouse can check it. "Sign in" calls `signIn(lang, returnTo)`.
2. **Keycloak:** `oidc-client-ts` sends the browser to the realm's authorize endpoint with `client_id=amracare-web`, `response_type=code`, a PKCE S256 challenge, `ui_locales=<chosen language>` and `state.returnTo` (the page the user wanted). Staff log in with password, then the mobile code (section 8.4).
3. **`/callback`:** `finishSignIn()` swaps the code for tokens (once only, even under React StrictMode), then the app replaces the URL with `returnTo`. `returnPath` only accepts paths inside the app (never `//host`, never another site).
4. **Account:** `setAccessToken(...)`, then `GET /api/me`. 401 → tokens removed, sign-in page with "Your session ended". Any other failure → "Could not load your account" with Try again.
5. **Shell:** header (brand, branch, language, the user's name, Sign out), menu, screen. The menu shows items whose permissions the user has (`menu.ts`); hiding is only convenience, the server checks every call. Opening a screen the user may not use shows "You do not have access to this screen." Unknown paths show Home.
6. **Branch:** chosen from `me.facilities`, remembered per user in `localStorage` (`amracare.branch.<userId>`), and sent on every API call as `X-Facility-Id`; the server reads it with `identity.WorkingBranch` and checks it against the token's `facility_ids`. Switching branch restarts the open screen. The shell sets the branch for API calls while it renders (not in an effect), so a screen's first request after a switch already carries the new branch (fixed in DEV-027; `queue.spec.ts` checks it).
10. **Reception (DEV-022):** `/reception` (`src/reception/Reception.tsx`) is the first real screen: a search box (mobile, number or name in any script); Register new patient with three kinds (with a name, unknown emergency, newborn: the mother is found by search or comes from her record's "Register her newborn"); the live duplicate warning (a red box listing candidates with reasons, an Open button each, and the "I checked" tick that the save needs); one patient's record (details, Edit details or Identify this patient, Register her newborn for women 12 and over); and, for `PATIENT_MERGE`, a "Same person as another record?" panel (pick the other record, give a reason, confirm) or Undo the merge. Errors are translated from the problem `code` (`patients.ts` → `problemText`). Focus moves to the heading of each view; errors take focus.
11. **Guardians (DEV-023):** the registration form shows "Cannot decide for themselves" (with a required reason) and, for a child (by date of birth or age) or such a patient, a Guardian group: name, relation, mobile (empty = the mobile above when it is not the patient's own), how consent was given and the identity tick. For a newborn whose mother is an adult, "The mother as guardian" takes her consent. The record shows "Child: a guardian decides" / "Cannot decide for themselves", a warning when no guardian is linked, and a **Family and guardians** panel: each link with relation (or "Guardian of this person"), number, mobile and tags (Guardian, Can use the app for them, Consent not recorded), Open, Record consent and End this link (with a reason); "Link a family member or guardian" adds one (a registered patient found by search, or name and mobile; the guardian tick only for patients who need one). Edit details also changes capacity.
12. **Doctor schedules (DEV-025):** `/schedules` (`src/schedules/Schedules.tsx`) for `SCHEDULE_READ` or `SCHEDULE_MANAGE`. **OPD sessions**: one day at the working branch (Previous day, Today, Next day, a date box; "All my branches" when the user has several): each session's time ("21:00–01:00 (next day)"), doctor, specialty, room, "18 slots of 10 min", tags On leave / Cancelled / Changed hours / Extra session with the reason, Show slots, Timetable and leave. Managers also get, for today and later, Cancel this session, Change hours for this day and Undo (each asks for a reason). **Doctors**: the list (inactive ones too for managers) and Add a doctor; a doctor's page shows details (Edit details), the **Weekly timetable** (New hours from a date, Stop from a date, Add a weekly session) and **Leave and one-day changes** for the next 90 days (Undo, Add leave for every branch or one, Add an extra session). Errors are translated from the problem `code` (`schedules.ts` → `scheduleProblem`).
13. **Appointments (DEV-026):** `/appointments` (`src/appointments/Appointments.tsx`) for `APPOINTMENT_MANAGE`: a day (Previous day, Today, Next day, a date box) and its sessions as radio buttons (the first open one chosen); the chosen session's slots: Free with Book (find the patient, at the desk or by phone, a note, the message tick "Send the patient a message (AmraCare app first)", off for At the desk and on for By phone since DEV-026A), Booked or Arrived (on time keeps the slot / late joins the walk-in queue) with Patient arrived and Delete appointment (reason required, "Tell the patient", the history line), Held ("Offered to … until …"), Passed; the **Waitlist** (position, status, offer slot and end time; Patient said yes: book, Patient said no, Take off the list) and Add to the waitlist when full; Show deleted appointments. It reloads every 30 s so offers move on screen.
14. **Settings (DEV-026A):** `/settings` (`src/settings/Settings.tsx`) for `SETTINGS_MANAGE` (admin, owner). **Messages to patients**: patients with the app always get messages there, free; the radio group "Patients without the app" chooses No message (free; staff tell the patient), SMS, or WhatsApp, else SMS (each with a cost note); Save changes is enabled only after a change; a note says login codes always go by WhatsApp or SMS. **Waiting-room displays** (DEV-028, `src/settings/Displays.tsx`): create a display link for the branch chosen at the top (name, language on the TV, chime and call out), the new link with Copy link and Open (shown once), the list with branch, language and "Last seen …", and Stop this link (asks "Yes, stop it"). **In-patient bed days** (DEV-056, `src/settings/BedDaySetting.tsx`): the radio group "Count bed days by" (Calendar day, Every 24 hours, 24 hours with a minimum stay; each with an example), **Minimum hours for the last part** (1–23) for the last, a note that patients already admitted keep their rule, **Warn when the deposit left falls below (₹)** (DEV-057), and **Save the bed-day rule**. **In-patient packages** (DEV-058, `src/settings/PackageSetup.tsx`): the list with **Change <package>**, and the form: code, name, price, tax, SAC code, bed days included, other consumables up to, bed classes included (none: any), items included (**Add an item**, units of each), **Save the package**.
15. **OPD queue (DEV-027):** `/queue` (`src/queue/Queue.tsx`) for `QUEUE_MANAGE` (reception, doctor). A day (Previous day, Today, Next day, a date box) and its sessions as radio buttons; on today also last night's session while it is still running (EC-16); the running or first open session is chosen. The session's queue: notices (closed, moved to another doctor, running late), **Now with the doctor** (big token number, name, tag) with Call next, Back: undo last call and Patient not here; **Give a token** (find the patient, Emergency: goes to the front, Send the token message); **Waiting** in order with each token's tag (Emergency, Booked 10:30, Walk-in, "Missed turn, put back"), how many are ahead, and Call now, Move up, Move down, Remove from queue (reason required); **Missed their turn** with Put back in line; **More** (Call token number, Restart token numbers from, Doctor running late with Tell patients, Doctor not available: move patients to another open session today at the branch, with a reason); **Finished** (seen, did not come, removed, moved → new number). It follows the live stream (9j) and also reloads every 30 s; a refusal shows the reason and reloads. Errors come from the problem `code` (`queue.ts` → `queueProblem`). Appointments show "Token N" after check-in.
16. **Waiting-room display (DEV-028):** `/display/<code>` (`src/display/DisplayPage.tsx`, chosen in `main.tsx` before the staff app starts, so no sign-in and no Keycloak): a dark, large board for a TV (9k): hospital and branch, the server's IST clock, a card per doctor (Now, Next, "+N more", late or moved notes), "Start display" for sound and full screen, the flashing card and spoken call for a new token, "Connection lost" when offline, and an explanation for a stopped link. Rules in `src/display/display.ts` (`displayCode`, `newCalls`, `announcement`, `clockText`).
17. **Triage (DEV-029):** `/triage` (`src/clinical/Triage.tsx`) for `VITALS_WRITE`: the day and session picker (`src/queue/DaySessions.tsx`, shared with the queue and the doctor's desk), then the session's patients with token, name, number, age and sex ("54 y, Female (about)", months under 2), where they are (with the doctor, N ahead, missed turn) and the newest reading's flags as chips ("SpO₂ 86 % · Very low"; "All in usual range"; "No vitals yet"). "Record vitals" opens the reading (with "Entered in error") and the form (temperature with °F/°C, pulse, BP upper and lower, SpO₂, breathing, weight, height, blood sugar with Fasting sample, pain, note; each field checked on the screen). Reloads every 20 s.
18. **OPD / Doctor desk (DEV-029):** `/opd` (`src/clinical/DoctorDesk.tsx`) for `CONSULT_WRITE`: the same picker; **With the doctor**: token, name, number, age and sex, allergies (highlighted) or "No known allergies", the visit's reading as a table (measure, value, usual range, level; out-of-range rows marked; temperature in °C and °F), Record vitals and Entered in error (doctors have `VITALS_WRITE`), Earlier readings (last five), Call next (with the queue version); then the waiting line with each patient's flags and "Needs attention" (red edge) for any very low or very high value. Follows the queue's live stream and reloads every 15 s. **DEV-030** (`src/clinical/Notes.tsx`, rules in `notes.ts`): above the picker, **Notes to sign (N)** lists the branch's visits without a signed note (patient, care time, doctor, Draft or Not written) with Open; under the patient with the doctor, **Start consultation**, then the **Visit note**: state pill, "Seen: <care time>" and, once signed, "Signed: <time> by <name>" with "Signed N hours after the visit" when it was 24 hours or more later; the six fields as text boxes, Reason for the change (shown when the server says one is needed, with the reason why), Sign note and Save draft; after signing the note is shown read-only with Amend note, which reopens the fields with Sign amendment and Cancel; **Versions (N)** lists each version with status, time, writer, reason and diagnosis; **Past visits** lists the patient's earlier visits (date, doctor, diagnosis, state) and opens each read-only. **DEV-031** (`src/clinical/Prescription.tsx`, rules in `rx.ts`): under the note, **Prescription** with its state (Draft, Signed, "Signed, changed"); Write prescription opens the editor: **Add medicine** searches the hospital's list (generic, brand or ingredient) and adds a line; each line has Dose (in the medicine's unit), How often (OD … once a week), Days (empty: until told), When (after food, before food, any time), Instructions, Remove. The checks run as the doctor types: the weight used ("12 kg (date)" or "No weight recorded in the last 30 days") and allergies above; under each line red stops and amber warnings in plain words; a stop shows "Reason to override (needed to sign)"; a status line counts the stops still without a reason or says "No safety problems found". Sign prescription and Save draft; signed: a table (medicine, instructions, findings, "Overridden: …", "1 tablet(s) · Three times a day (TDS) · 5 days · After food"), Change prescription → the editor with "Reason for the change (the pharmacy sees it)" and Sign new version; Versions (N). Past visits show their prescription read-only. **DEV-033** (`src/clinical/Lab.tsx`, `lab.ts`): under the prescription, **Investigations**: the visit's orders (when, by whom, Urgent, the note) with each test, its kind and state (Waiting for result, Result ready, Cancelled), "Abnormal", the result's summary, file, size, time and uploader, a correction's reason, who reviewed it, **Open report** (new tab), **Mark reviewed** (with an optional comment), **Cancel test** (with "Why cancel?"), and Earlier results; **Order tests** opens a picker (search by name or code, chosen tests with Remove, Urgent, Note for the lab). Above the desk, **Results to review (N)**: patient, number, test, Abnormal, summary, Open report and Mark reviewed. **DEV-032:** under a signed prescription: PDF language (Patient's language, English, मराठी, हिंदी), **Print or save PDF** (opens the PDF in a new tab), **Send to patient again** (doctors; "Sent. The patient gets a link…"), and **Sent to the patient**: each link with time, version, language, the message's status in words ("not sent: no app…", "delivered"), "automatically" for the send after signing, and until when the link works; it checks every 3 seconds, for up to 30 seconds, until the automatic send for the version in force is listed (the first PDF after a restart can take a while).
21. **Pharmacy & store (DEV-034):** `/pharmacy` (`src/pharmacy/Pharmacy.tsx`, rules in `stock.ts`) for `DISPENSE`, `STOCK_ADJUST`, `DRUG_MANAGE`. **Stock items**: Find a medicine; each item with its packs ("Strip of 10 capsule(s), Box of 100 capsule(s)"), schedule, number of batches and Open: base unit, loose or whole packs only, GST and HSN, **Batches** ("AM2701X · expires 2028-06 · MRP ₹71.50 per Strip · ₹7.15 each", Expired), the **Quantity calculator** (Quantity, Of: base unit or a pack, Price with batch → "= 146 capsule(s) = 1 Box + 4 Strip + 6 capsule(s) · ₹…", and a notice when the item is not sold loose), **Add batch** (batch number, expiry month, MRP checked as rupees, the pack the MRP is printed on, manufacturer; `STOCK_ADJUST` or `DRUG_MANAGE`). With `DRUG_MANAGE`: the GST/HSN note, **Make stock items for all medicines**, **Add an item (not a medicine)** (name, kind, base unit, GST, HSN, first pack, loose allowed), **Add pack**, and **Stock locations at this branch** (add with a kind; switch off and on). DEV-036: an open item with batches also shows **Add opening stock** for `STOCK_ADJUST` (location, batch, units, cost of one unit); **Stock here** lists the balances at a chosen location ("1 Box + 4 Strip + 6 capsule(s)" and the units, Expired) and a row's **Change** opens Take out (`DISPENSE` or `STOCK_ADJUST`), Correct the count (signed, reason required) and Move to another location (`STOCK_ADJUST`), with "Saved. N now here." or the shortage message; **Emergency issues waiting for stock** lists open pending issues. Rules in `stock.ts` (`balanceText`, `changeError`). DEV-035, for `STOCK_ADJUST` (`src/pharmacy/Purchases.tsx`, rules in `purchases.ts`): **Receive goods (supplier invoice)**: supplier, invoice number and date, the location to receive into, the invoice total to check, and lines (Line 1, 2…: find the item and Choose, then pack on the invoice, packs paid for, free packs, rate per pack before GST, discount %, GST % (the item's rate to start), batch number, expiry month, MRP and the pack it is printed on; "Line amount ₹… with GST"; Remove line; Add a line; "Lines add up to ₹…"); Receive into stock → "GRN/… received: ₹…. N labels to print." and **Print N labels**; **Recent goods receipts** (number, supplier, invoice, total, lines, Print labels); **Suppliers** (list, Add supplier with name, GSTIN, mobile). DEV-037 (`src/pharmacy/Dispense.tsx`, rules in `dispense.ts`): for `DISPENSE`, **Dispense prescriptions** first: "Changed after dispensing: check these" (patient, versions, the doctor's reason, Open), Signed on (a day) and the prescriptions (patient, number, doctor, time, Changed after dispensing / Given, Open); an opened prescription ("Dispense for …", the change note, Give from: the dispensing counter first) has a group per line ("1 capsule · three times a day · 5 days", N already given, Give …, Units with what is left to give, Batch: Soonest expiry first or a batch with its stock, a Scan barcode box with Check: "Matches the prescription." or another item and then a reason, "The pharmacy has no stock item…") and Give medicines → "DSP/… given: ₹…" with each batch, expiry and price; **Schedule H1 register** (From, To, Print the H1 register). For `STOCK_ADJUST`: Recall batch in an item's batch list (reason, then Recall …), Move expired stock to quarantine and Ask to write off under Stock here (expired, recalled and quarantine rows show flags and offer only the write-off). **Write-offs** (for `STOCK_ADJUST` or `STOCK_APPROVE`): each request with its status; Approve and Reject for `STOCK_APPROVE`. DEV-038 (`src/pharmacy/Returns.tsx`): **Returns** (`DISPENSE`): Dispensing number and Find; each line "item · batch: N given, M back (unit; whole Strips of 10 only)" with the units to return (checked on the screen: whole packs, not more than left), Reason, Take back and make a credit note → "Credit note CN/…: ₹…" and Print the credit note; a passed window is shown and disables taking back. **Stock counts** (`STOCK_ADJUST` or `STOCK_APPROVE`): Location and Start a count; each count as a group "location · status" with a table (Batch, Counted while counting; Expected, Counted, Difference after), Save counts, Finish counting, Cancel the count, and for `STOCK_APPROVE` Approve and adjust … and Reject. **Pharmacy settings** (`SETTINGS_MANAGE`): Days to return sealed packs and (DEV-039) Days before expiry to warn. DEV-039 (`src/pharmacy/Reorder.tsx`, rules in `reorder.ts`): **Stock alerts** at the top for everyone who reads stock (expired still outside quarantine, at or below the reorder level, expiring within N days with days left; "No alerts…" otherwise); **Reorder list** for `STOCK_ADJUST`: a group per supplier (name and mobile) with each item's units left, level, packs to order, use in 30 days and last rate, and Send to … on WhatsApp (a `wa.me` link with the message), Copy the message, Place a purchase order with …; an open item has **Reorder level at this branch** (Reorder at or below, Order up to, Order in, Save the level). DEV-055: **Ward store indents** (STOCK_ADJUST or DRUG_MANAGE): each line also shows what the store has, with **Give** set to what was asked or what the store has if less; **Issue <number>**, **Cancel <number>** (asks why); **Ward store par levels**: each ward store's items with the minimum, the par, what is usable now (flagged when below) and the supplier, and **Set a par level**.
22. **Billing (DEV-040):** `/billing` (`src/billing/Billing.tsx`, rules in `billing.ts`). For `BILL_CREATE`: **New bill** (find the patient by name, number or mobile, then Bill …); the open bill ("Draft bill" or "Bill B/…", the patient, Draft / Final / Cancelled) has a table of lines (item, qty, rate, discount, GST, amount, Remove on a draft), **GST by rate (prices include GST)** (taxable, CGST, SGST, amount per rate), the totals line "Total ₹… · Round off ₹… · Payable ₹…", **Add to the bill** (Charge, Qty, Discount for `BILL_DISCOUNT`, "This line: ₹…"), **Medicines given and not billed** (tick and Add the ticked medicines), Finalise the bill, Print and Back to bills; for `BILL_CANCEL` on a final bill, Reason to cancel and Cancel bill …. **Recent bills** (number or Draft, patient, payable, status, Open). For `SETTINGS_MANAGE`: **Charges** (each with code, kind, price, tax, SAC and Switch off / Switch on; Add the starter charges; Add a charge with code, name, kind, price with GST, tax and SAC/HSN).
25. **Devices (DEV-046, `src/devices`):** on the home page, **This device** (registered as …, or Device code and **Register this device**); when the hospital requires registered devices, an unregistered browser shows only that. Settings → **Devices** (`DEVICE_MANAGE`): **Staff may use AmraCare only on registered devices**, **Register a new device** (Name, Kind, **Get a code**, the code shown large), and the devices with last use, **Why remove** and **Remove and wipe …**. A removed browser is wiped and signed out with "This device was removed by the hospital…".
26. **Offline counter (DEV-043, `src/offline`):** menu **Offline counter** on a registered device for staff who register patients or make bills. A banner shows the state (**Online. Everything is synced.**, **Offline: n actions waiting to sync**) with **Sync now**. Find or **Register a new patient**; for the chosen patient **Correct details**, **Token** (doctor, **Give a token**) and **OPD bill and cash** (charge, qty, **Add**, totals, cash, **Save bill and print**; then **Print again** and **Send a copy on WhatsApp**). Lists **Waiting to sync** and **Not accepted by the server**. Settings → **Differences from offline counters** for `PATIENT_MERGE`.
27. **Dashboard (DEV-044, `src/reports`):** menu **Dashboard** for `REPORTS_VIEW`. **Period** (Today, Yesterday, Last 7 days, Last 30 days, This month, Last month, Choose dates with From and To), **All my branches** for people with more than one, **Refresh now**; a status line with the dates, branches and "Updated n min ago". Six tiles (**Net billed**, **Net collected**, **New patients**, **OPD tokens** with the change on the period before; **Dues now**, **Advances held**), the **Billed and collected, day by day** bar chart (SVG with a text alternative; no chart library), **Money** (this period and the period before), **OPD** with doctors, and **Day by day** as a table. Money in Indian grouping (`₹1,12,770`).
28a. **Insurance and schemes on a patient (DEV-070, `src/claims/Coverage.tsx`, rules in `coverage.ts`):** in Reception, under Family: each cover in one line (payer · plan · member number · whose · dates · sum insured · room-rent limit · co-pay) with Valid, Not yet valid, Expired or Ended; for PATIENT_REGISTER **Add insurance or a scheme** (payer, plan, member, policy or card number, whose cover and the holder's name, valid from and until, sum insured) and **End the <payer> cover** with a reason; **Show ended covers**. When admitting (In-patients), the same list read-only, or "No insurance or scheme on file: the patient pays." Settings → Payers: **Plans of <payer>** with **Add a plan to <payer>** (name, room rent a day, the patient's share) and turning a plan off or on. Pre-authorisation: **The patient's cover** chooser, with **Another payer…**.
28. **Privacy panel on a patient (DEV-045, `src/privacy/PrivacyPanel.tsx`):** in Reception, under Family. Whether the current notice was given; **Give the notice and record consent** (language, **Print the notice**, who agreed, an unticked box for offers, **Notice given: record consent**); a table of purposes with **Withdraw …** or **Agree to …**; requests with when they are due; **Record a request or complaint** (what, details, who asks with a name for a guardian or nominee, how identity was checked); the grievance officer.
29. **Privacy screen (DEV-045, `src/privacy/PrivacyAdmin.tsx`):** menu **Privacy** for `PRIVACY_MANAGE`. **Data-rights requests and complaints** (only open ones, overdue flagged; each with the identity check, what the person is told, **Done** or **Refuse, with the reason**; **Open the summary to print** for access requests); **Privacy contact and records**; **Privacy notice** in three languages with **Publish as a new version** (blocked while `{…}` remain).
30. **Booking links (DEV-047, `src/settings/BookingLinks.tsx`):** in Settings under Waiting-room displays: **Make a booking link** (where it will be shared), the link shown once with **Copy link** and **Open link**, the list with when each was last opened and **Stop this link**.
31. **AmraCare support access (DEV-048, `src/settings/SupportAccess.tsx`, `src/ops/SupportConsole.tsx`):** owners see it at the end of Settings: **Give support access** (the problem, for how long, what support may see), the code shown once in large letters, the list with who is looking and until when, **What support looked at** (the hospital's log for that access) and **End access**. Support's console is the Platform operations screen (`/ops`): **Open with code**, its open accesses across hospitals, and per hospital the read-only views Set-up and counts, Messages, Recent actions and (if allowed) Find a patient; when the access ends the next view says so and shows nothing. A user with only `OPS_MANAGE` gets no "no branch" warning.
32. **Export patient data (DEV-049, `src/settings/DataExport.tsx`):** owners see it at the end of Settings: first **Mobile for export alerts** (name, mobile, language; **Change** later says both numbers will be told), then **Ask for the export** (which patients: all branches or one; **Include mobile numbers and locality**; why), the ready panel naming the alerted mobile's last digits with **Download the file** (saved through the browser with `apiBlob`, once), and the table of exports with reference, when and by whom, which patients, the reason and what became of the file.
33. **Signup and Set up (DEV-020, `src/signup/SignupPage.tsx`, `src/setup/SetupScreen.tsx`):** `/signup` opens without sign-in (`main.tsx`), linked from the sign-in card: step one (clinic, first branch, owner, short name suggested from the name with `codeFrom` like the server, login name, "You will sign in as …"), step two (the code, the password twice), then the login name and **Sign in now**. The **Set up** menu item (SETTINGS_MANAGE) shows the progress, the hospital form, each branch (one without an address opens by itself; edit, close, reopen), **Add a branch** with its prefix, departments (add, close, reopen) and the next steps with **Add the starter list** and **Open**. The doctor forms in Schedules get a Department list when the hospital has departments.
34. **Staff & roles (DEV-021, `src/staff/StaffScreen.tsx`):** everyone's login with status (active, invited with the link's end, turned off with the reason), roles, branches and doctor; you are marked and cannot turn yourself off. **Invite staff** (full name, their own mobile, login name with "They will sign in as …", roles (owner and admin only for owners), branches, which doctor, the message's language). Per person: **Edit**, **Turn off** (why), **Turn on**, **Send the link again** / **Send a new-password link**, **History**. Rows with panels use `li.stack` so they stack on phones. DEV-080 (`src/staff/Licences.tsx`): **Licences** under the list: each nurse, pharmacist and doctor with the licence, number, valid until and status (In date, Ends in N days, Expired · role paused, Not on file) and **Record** / **Record renewal**; `LicenceNotice` at the top of every screen tells a person their own licence is due or has ended.
37. **In-patients (DEV-051, `src/ipd/InPatients.tsx`, rules in `admissions.ts`):** menu **In-patients** for `PATIENT_REGISTER`, `BED_MANAGE`, `DISCHARGE_SIGN`, `PACKAGE_ABSORB`, `BILL_CREATE` or `CLAIM_MANAGE`. **Admit a patient** (desk and nurses): find the patient, **Admit <name>**, then the bed (free beds only, by ward, with class and daily rate), treating doctor, expected discharge and reason; a refusal shows the server's sentence naming the bed. **Admitted now (n)**: each patient with MRN, IP number, ward, bed and class, doctor, when admitted and the day of stay, expected discharge, reason and the beds so far; **Move <name> to another bed** (new bed, why) and **Change doctor or discharge date for <name>** (also doctors). **Bill so far for <name>** (DEV-057, `src/ipd/RunningBill.tsx`; PATIENT_REGISTER, BILL_CREATE, PAYMENT_COLLECT or BED_MANAGE): bed charges with the days, consumables, total so far, deposit held, deposit left or to pay now, the low-deposit or no-deposit notice and the deposits taken; **Take a deposit** opens the patient's account (DEV-042; PAYMENT_COLLECT); **The family's link**: the links sent (masked mobile, language, who sent it, when it was opened) with **Stop the link to …**, and **Send the link** (mobile, language). Above the list, **Deposits running low** names each stay below the level. **Package** (DEV-058, `src/ipd/StayPackage.tsx`): without one, **Choose a package** and **Put it on the stay** (PATIENT_REGISTER or BILL_CREATE); with one, its price and terms, covered, borne by the hospital, outside the package, and each charge outside it ("the patient pays") with **Absorb <charge>** for the owner (asks why), and **Take <package> off the stay**. With a package the bill's figures show the package and what lies outside it. **Discharge <name>** (DEV-059, `src/ipd/Discharge.tsx`, rules in `discharge.ts`; DISCHARGE_SIGN): "How is the patient leaving?" (Discharged, Against medical advice, Left without discharge, Died), the time in IST (its label follows the type: discharged at, left at, found missing at, time of death), the type's fields with the needed ones marked, a warning for a death of what it stops; **Save draft**; **Sign and discharge** asks to confirm first. Signed: the documents of the type, each to open as a PDF in English, Marathi or Hindi. **Open chart for <name>** (DEV-053, `src/ipd/Chart.tsx`, rules in `round.ts`; PATIENT_READ_CLINICAL): the **patient banner** (initials, name, age and sex, UHID, IP number, ward and bed, doctor, day of stay) and **Print wristband** (QR code and text); **Vitals since admission** with a small line chart for each sign and **Record vitals**; **Medicine round** for a day (earlier and later days): each order with its dose times, overdue and due ones marked; a nurse presses a time, scans the wristband (the cursor is already there) or says why it cannot be scanned, chooses given, held, refused or not available, with a note; a wrong wristband shows the server's sentence naming the other patient and clears the scan. Doctors get **Order a medicine** and **Stop**. **Consumables used** (DEV-054, `src/ipd/Consumables.tsx`, rules in `consumables.ts`; BED_MANAGE): **Take from** (ward stores first), **Scan the barcode** (the cursor goes back there after each scan) and **How many packs**, **Add to patient**; **Choose by hand** lists the consumables usable there with what is left and the price of one. Each scan is one row (time, item, units, amount, who, batches) with **Undo <item>** (asks why) for a day; the consumables total below. **Bed days charged** (DEV-056; BED_MANAGE or BILL_CREATE): each bed day charged now (day, date, bed class, bed, amount) and **All in-patient charges so far**. **Pre-authorisation** (DEV-060, `src/ipd/Preauth.tsx`; on the bill so far and the final bill): the payer, policy number and amount approved now, the payer's answers in order; for CLAIM_MANAGE **Start the pre-authorisation** (payer, policy or card number) and **Record the payer's answer** (approved with the amount in whole rupees, the new total for an enhancement, or rejected; the payer's reference; a note). **Waiting for the final bill (n)** (DEV-060, `src/ipd/FinalBill.tsx`, rules in `finalBill.ts`; BILL_CREATE): discharged stays with **Final bill: <name>**: **Make the final bill** (then **Refresh the stay charges**), the lines with **Patient pays alone** boxes on a draft, **Who pays** (total, <payer> pays, approved, the patient pays, deposit held, still to collect, deposit left to give back), the waiting or rejected notice, **Add a charge**, **Finalise the final bill** and **Print**. Settings → **Payers** (`src/settings/PayerSetup.tsx`): add an insurer, TPA, government scheme or company, turn one off or on. DEV-071: the Pre-authorisation panel shows the status (Papers being gathered, Waiting for the payer, Approved, Approved for less than asked, Rejected), what was asked for and what is approved, **Papers (n required still missing)** with a tick for each and **Add a paper**, the requests and answers in order, **Send the request to the payer** (estimate, reference, note) once every required paper is ticked, then **Record the payer's answer** while it waits, and **Ask for an enhancement** or **Ask again (reconsideration)** afterwards. The bill so far shows **<payer> covers so far**, **Approved** (and what was asked) and **The patient's share so far**, with the near-limit and over-limit notices. Settings → **Papers for pre-authorisation**: the list (for all payers or one, required or if any), **Add the paper**, turning one off or on.
38. **Insurance claims (DEV-073, `src/claims/Claims.tsx`, rules in `claims.ts`):** menu **Insurance claims** for `CLAIM_MANAGE`. **Queries to answer**: each open query with **Due in n days**, **Due today** or **n days late**, the date, payer, claim number, patient and question, and **Open the claim of <name>**. **Final bills to claim**: **Make the claim for <name>**. **Claims**: filter by status (To send, Sent, Query open, Partly settled, Rejected, Closed) and a table with claimed, received and still to come. A claim: its figures (claimed, received, TDS, deducted, moved to patient, written off, still to come), **Record what the payer did** with the forms that fit its state (**Mark sent** with the claim number, **Record a query** with the deadline, **Answer the query**, **Ask for more**, **Record money received** with the UTR and deduction lines, **Record a rejection** with the reason, **Record an appeal**, **Move to the patient**, **Ask to write off**; for `CLAIM_WRITE_OFF` **Decide the write-off**, approve or refuse with a note), **What has happened** in order, and **Claim papers** (PDF, JPEG or PNG up to 10 MB; **Open <paper>**). Below: **Claim receivables** (DEV-074) as of a date: a table by payer with the age columns and a total, the claims with money to come (**Open the claim of <name>**), and **Download CSV** (made in the browser; cells starting with = + - @ are prefixed with ' so a spreadsheet does not run them); **Rejections by payer and reason** for two dates, and **Query deadline reminders** (who, their mobile, language, days before).
39. **Doctor payouts (DEV-075, `src/payout/Payouts.tsx`, rules in `payouts.ts`):** menu **Doctor payouts** for `PAYROLL_VIEW` or `PAYOUT_MANAGE`. **Doctors' payouts by month** (PAYROLL_VIEW): a month (the last twelve, with totals and which are closed), its state (**Open** or **Closed by <name> on <date>**) and total, **Close <month> at <amount>** for owners once the month is over, **Totals by doctor** (lines, earned, given back, net) and **Payout lines** (doctor, bill, charge, what it earns when paid in full, money on the bill of its payable, this line, date; negative lines shaded). **Payout rules** (PAYOUT_MANAGE): each rule with its scope, method, start, **In force** or **Starts later**, and **Add the rule** (doctor or any doctor; all charges, a kind or one charge; a percentage, rupees a unit, rupees a visit or nothing; starts on; note). DEV-076: a closed month shows **Doctors' statements** (doctor and PAN, visiting or salaried, earned, TDS with its rate or "Through payroll", payable and anything carried, the tax year to date, **Print the statement of <name>**). **TDS on professional fees** (PAYOUT_MANAGE): each doctor's engagement (**Visiting consultant** or **Salaried (payroll)**) and PAN with **Save <name>**, and **TDS rates** (with a PAN, without a PAN, the tax year threshold). On **Billing**, adding a charge has **Doctor who earns it**, and the line shows the doctor's name.
40. **Duty roster (DEV-077, `src/roster/Roster.tsx`, rules in `roster.ts`):** menu **Duty roster** for `ROSTER_VIEW`. **Week from <Monday>** with **Previous week**, **This week**, **Next week**; **Duties by person and day** (planners see all staff, others the people on duty and themselves, "(you)"); a duty reads "N 22:00–07:00 (next day)" on the day it starts (EC-51). Opening a duty shows its shift, times and hours, "By date, for allowances" for a night, **Ask for a swap** on one's own future duty (colleague, in exchange for one of their duties or nothing, reason), and for planners **Cancel the duty** with a reason. **Shift swaps**: each with its state; **Accept/Decline the swap with <name>** for the colleague, **Approve/Reject the swap of <a> and <b>** for a planner who is neither, **Withdraw my request** for the asker. For `ROSTER_MANAGE`: **Plan duties** (person, shift, ward or desk, the days of the week shown; past days disabled) and **Shifts** (list with break and hours, switch off and on, **Add the shift** with code, name, start, end, break).
41. **Attendance (DEV-078, `src/attendance/Attendance.tsx`, rules in `attendance.ts`):** menu **Attendance** for `ROSTER_VIEW`. **My attendance**: "You are not checked in." or "In since <time> · <duty>" with its state; **Selfie** (camera, front) and **Check in** / **Check out** (the phone's location is read then; a flagged day shows that the supervisor confirms); **My last 14 days**. For `ROSTER_MANAGE`: **Missing check-outs** (each with **Left at**, starting from the duty's end, **How you know**, **Confirm the hours of <name>**), **The day's attendance** (a date; person, shift, in with the distance, out, worked, state), and **Branch place for attendance** (latitude, longitude, within metres, accuracy needed, the selfie rule, **Use this phone's location**, **Save the place**).
42. **Payroll (DEV-079, `src/payroll/Payroll.tsx`, rules in `payroll.ts`):** menu **Payroll** for `PAYROLL_VIEW`. **Monthly payroll**: a month (last month to start) and **Prepare the payroll**; each run as a region "Payroll for <month>" with its state, totals and rule, who was left out, **Payslips for <month>** (days paid of the divisor, gross, PF, ESI, professional tax, TDS, net) and, for owners on a draft, **Approve <month> and send payslips** and **Discard the draft of <month>**. **Staff and salaries**: each person with joining and leaving days and the salary in force; **Edit <name>** opens **Payroll details** (sex for professional tax, joined on, left on, PAN, UAN) and **New salary** (from the month, basic, HRA, other allowances). **Payroll rules** (owners change them): how a part month is paid and which deductions apply. On **Attendance**, **My payslips** for everyone with approved payslips.
43. **Tally export (DEV-082, `src/tally/Tally.tsx`):** menu **Tally export** for `TALLY_EXPORT`. **Period to export** (From, To; last month to start), **Check the period**: vouchers by type with amounts, the number of ledgers, problems to fix, and earlier exports that overlap with **Export again anyway**; **Export for Tally**; **Exports** with **Masters file** and **Vouchers file** for each (saved through the browser), and how to import them; **Ledger names in Tally** (the company and each ledger, **Save ledger names**).
36. **Ward & nursing (DEV-050, `src/ipd/Ward.tsx`, rules in `beds.ts`):** menu **Ward & nursing** for `BED_MANAGE` or `SETTINGS_MANAGE`. **Beds to clean (n)** (DEV-052): each bed waiting with its ward, minutes waiting (flagged from an hour) and why; **Cleaned: mark free** with BED_MANAGE; today's count and average minutes. **Bed board**: buttons with each state's count (Discharge due, Cleaning, Free, Occupied, Blocked; pressing one shows only those beds), then each ward with a tile per bed: code, class and daily rate, state, expected discharge or the reason it is blocked. With BED_MANAGE: **Cleaned: mark free** on cleaning beds, **Block bed** (asks why) on free beds, **Unblock**. With SETTINGS_MANAGE, **Wards and beds setup**: the bed classes with their rate and **Add bed class** (name and a Room charge), **Add ward** (name, floor, kind), **Add beds** (ward, class, bed numbers such as `B1-B10, ICU-1`). **Ward store indents** (DEV-055, `src/pharmacy/Indents.tsx`, rules in `indents.ts`; nurses with BED_MANAGE and STOCK_READ): each open indent (number, from and to, raised by the par level or by hand) with what is asked and what the ward has now; **Ask the store for more** (ward store, the store sending it or as in the par level, item, how many).
35. **Self-registration QR (DEV-024, `src/settings/SelfRegLinks.tsx`):** in Settings after Booking links: **Make a QR** (where it will be put up), the QR shown once with its address, a poster (Marathi headline, Hindi and English line, the branch) and **Print the poster** (prints the poster alone: `body.printing-poster`), the list with when each was last opened, how many registered, and **Stop this link**. Reception's patient card shows how the record began and the ABHA details.
24. **Patient accounts and approvals (DEV-042, `src/billing/AccountPanel.tsx`):** the patient finder on Billing (for `BILL_CREATE`, `PAYMENT_COLLECT` or `BILL_CANCEL`; titled "Find a patient's account" without `BILL_CREATE`) has **Account: …** beside **Bill …**. The account shows "Balance ₹… · due on open bills ₹…", the open bills, **Pay open bills from the balance**, **Take an advance** (Cash, Card, UPI with the waiting box), for `BILL_CANCEL` **Give back in cash (up to ₹…; a voucher to sign)** and **Give back by bank transfer (someone else approves)** (account holder, account number, IFSC, reason), the bank-transfer refunds with Approve, Reject, Bank reference (UTR) and Mark sent, and the payments and refunds with Print receipt and Print voucher. On the Billing home, **Waiting for approval** lists credit notes and bank transfers to decide, and admins get **Billing settings** (cash refund limit). On a bill's Payments part: "credit notes ₹… · net ₹…", "patient's balance ₹…", **Use balance (₹…)**, the bill's credit notes (Approve ₹… credit, Reject, Print credit note) and **Discount after the bill is final (a credit note someone else approves)**.
23. **Payments (DEV-041):** on a final or cancelled bill, for `PAYMENT_COLLECT` or `BILL_CANCEL`, the **Payments** part of the bill, below its Print and Back buttons so they do not move while it loads (`src/billing/PaymentsPanel.tsx`, rules in `payments.ts`): "Payable ₹… · paid ₹… · due ₹…" and "₹… to give back"; **Take payment (₹… due)** with Cash, Card or UPI, Amount, Cash handed over ("Give back ₹…"), Card machine approval number, Take payment or Show UPI QR; while UPI waits, "Waiting for UPI payment of ₹…", the QR, Open in a UPI app, Check payment, Mark paid (pretend) with the pretend gateway only, Why stop and Stop waiting (the screen checks by itself every 5 seconds); the patient's credit notes with Use …; for `BILL_CANCEL`, Give money back on this bill and Give credit note … back in cash (amount, reason); **Payments and refunds** with Print receipt.
20. **Lab & investigations (DEV-033):** `/lab` (`src/lab/LabDesk.tsx`) for `LAB_RESULT_UPLOAD` (reception, nurses) and `LAB_MANAGE` (admin, owner). **Tests waiting for results (N)**: patient, number, test, Urgent, who ordered and when, the note, and Upload result, which opens the form: Report file (PDF or photo, up to 10 MB; on phones the camera can be used), Summary, Date on the report (today, not later), "The report shows abnormal values"; "Choose the report file." when empty; after saving, "Result saved for … ." For `LAB_MANAGE`: **Test list** with Add a test (code, name, kind, sample), the starter list, a search, and Switch off / Switch on.
19. **Medicines (DEV-031):** `/medicines` (`src/formulary/Medicines.tsx`) for `DRUG_MANAGE` (admin, owner, pharmacist): a note that dose limits are a safety aid to be checked by the hospital's doctors and pharmacist; Add a medicine; Add AmraCare's starter list ("Added N; M were already in the list"); Find a medicine; Show switched-off medicines; each medicine with ingredients, groups, child range and most a day, and Change. The form: generic name, brand, form, strength as printed, unit the dose is written in, mg in one dose unit, ingredients and drug groups (commas), child lowest and highest mg per kg a day (both or neither), most mg a day, and In use (untick to switch off).
7. **Tokens:** kept in `sessionStorage` (gone when the tab closes, never in `localStorage`). Renewed in the background with the refresh token; if renewal fails or the token expires, the user goes back to the sign-in page with "Your session ended".
8. **Sign out:** removes the tokens and calls Keycloak's logout with `id_token_hint` and `post_logout_redirect_uri=<origin>/`, so the Keycloak session also ends (important on shared reception PCs).
9. **Languages:** English, मराठी, हिंदी. Saved in `localStorage` (`amracare.lang`), sets `<html lang>`, and is passed to Keycloak as `ui_locales`.

### 10.2 Files

| File | Purpose |
|---|---|
| `src/main.tsx` | Registers the service worker (`virtual:pwa-register`, updates itself) and mounts `<App/>` |
| `src/App.tsx` | Phases `starting → signedOut / loading → ready / failed`; sign-in page, shell, Reception (keyed by branch) and placeholder screens; focus moves to the screen heading after each navigation; offline banner |
| `src/auth.ts` | `auth()` (the `UserManager`), `signIn`, `finishSignIn`, `returnPath`, `currentUser`, `signOut`, `displayName` |
| `src/menu.ts` | `MENU` (id, path, label key, `anyOf` permissions), `menuFor(permissions)`, `screenFor(path, permissions)` |
| `src/branch.ts` | `pickBranch(userId, branches)` (saved one if still allowed, else the first), `saveBranch` |
| `src/i18n.ts` | All staff-facing words in en / mr / hi; `t(key, lang)`, `LANGS`, `LANG_NAMES`, `savedLang`, `saveLang`. Add every new word in all three languages. |
| `src/reception/Reception.tsx` | The Reception desk (10.1 points 10, 11): views `search`, `register`, `patient`, `edit`; components `PatientSearch` (debounced 300 ms), `PatientList`, `RegisterForm` (duplicate probe debounced 400 ms), `PatientView`, `MergePanel`, `EditForm`; DEV-023 `CapacityFields`, `GuardianFields`, `ConsentFields`, `KinSelect`, `FamilyPanel`, `LinkRow`, `AddLinkForm` |
| `src/appointments/Appointments.tsx` | The Appointments desk (10.1 point 13): `Appointments` (day, sessions), `Book` (one session, 30 s refresh), `SlotRow`, `ApptRow`, `BookForm`, `PickPatient` (uses Reception's exported `PatientSearch`), `WaitRow` |
| `src/appointments/appointments.ts` | `istTime`, `appointmentState` (EC-14 wording), `activeFirst`, `fill`, `appointmentProblem` |
| `src/clinical/Triage.tsx`, `DoctorDesk.tsx`, `VitalsParts.tsx`, `vitals.ts` | DEV-029 triage and doctor's desk (10.1 points 17, 18); parts `FlagChips`, `ReadingTable`, `VitalsEntry`; rules `toRequest` (form → `NewVitals`, °F → °C, limits, BP pair), `fToC`, `cToF`, `abnormal`, `levelClass`, `flagText`, `ageSex`, `tempText`, `vitalsProblem` |
| `src/clinical/Notes.tsx`, `notes.ts` | DEV-030 visit notes (10.1 point 18): `VisitNote` (by token or encounter id; start, draft, sign, amend, versions), `NoteView`, `PastVisits`, `UnsignedNotes`; rules `NOTE_FIELDS`, `emptyNote`, `formOf`, `textOf`, `isBlank`, `sameText`, `stateText`, `isSigned`, `whenText`, `lateText` (EC-21 wording from 24 hours), `visitLine`, `noteProblem` |
| `src/clinical/Prescription.tsx`, `rx.ts` | DEV-031 prescription (10.1 point 18): `RxPanel` (load, editor, live checks, sign, change), `RxTable`, `DrugPicker`; rules `FREQUENCIES`, `freqText`, `TIMINGS`, `timingText`, `unitText`, `newLine`, `linesFrom`, `lineError`, `toInputs`, `issueText`, `isStop`, `unresolved`, `doseLine`, `rxProblem`, `splitList` |
| `src/clinical/Lab.tsx`, `lab.ts` | DEV-033 (10.1 point 18): `LabPanel`, `LabItemRow`, `LabOrderForm`, `LabToReview`; rules `categoryText`, `LAB_CATEGORIES`, `labStatusText`, `fileProblem`, `newUploadId`, `sizeText`, `openResult`, `labProblem` |
| `src/pharmacy/Pharmacy.tsx`, `stock.ts` | DEV-034 (10.1 point 21): `Pharmacy`, `Items`, `ItemDetail`, `Calculator`, `NewItem`, `Locations`; rules `BASE_UNITS`, `baseUnitText`, `partsText`, `conversionText`, `packsText`, `mrpOk`, `stockProblem` |
| `src/lab/LabDesk.tsx` | DEV-033 Lab & investigations (10.1 point 20): `LabDesk`, `Pending`, `UploadForm`, `TestList` |
| `src/formulary/Medicines.tsx` | DEV-031 Medicines screen (10.1 point 19): `Medicines`, `DrugEditor` |
| `src/queue/DaySessions.tsx` | The day and session picker (DEV-029, taken out of the queue screen) |
| `src/display/DisplayPage.tsx`, `src/display/display.ts`, `src/settings/Displays.tsx` | DEV-028 waiting-room display page (10.1 point 16) and its settings section; `main.tsx` picks the display page for `/display/<code>` |
| `src/queue/Queue.tsx`, `src/queue/queue.ts` | DEV-027 OPD queue (10.1 point 15): `Queue`, `SessionQueue`, `WaitingRow`, `GiveToken`, `NumberForm`, `LateForm`, `MoveForm`; rules `queueProblem`, `tokenTag`, `tokenNumber`, `istNow`, and `subscribeQueue` (live stream with reconnect, stops on 401/403). `src/api/client.ts` adds `streamEvents` (fetch-based server-sent events with the token and branch headers) and `sseParser` |
| `src/settings/Settings.tsx` | DEV-026A Settings → Messages to patients (10.1 point 14): `GET`/`PUT /api/settings/notifications` |
| `src/schedules/Schedules.tsx` | Doctor schedules (10.1 point 12): views `day`, `doctors`, `doctor`; `DayView`, `SessionRow`, `DoctorsView`, `DoctorView`, `EditDoctor`, `AddRule`, `RuleRow`, `AddLeave`, `AddExtra`, `ExceptionRow`, and the small `useLoad`, `Field`, `Select`, `MiniForm`, `BranchSelect` |
| `src/schedules/schedules.ts` | `todayIst`, `addDays`, `longDate`, `shortDate`, `weekdayName`, `WEEKDAYS`, `hhmm`, `timeRange` (adds "(next day)"), `datePart`, `hoursError`, `datesError`, `toTime`, `optionalInt`, `scheduleProblem` |
| `src/reception/patients.ts` | Form rules without React: `PatientForm`, `emptyForm`, `formFrom(detail)`, `validMobile`, `localMobile`, `splitAllergies`, `formError` (first missing thing, as an i18n key), `toNewPatient`, `toUpdate`, `duplicateCheckReady`, `ageText`, `sexText`, `reasonText`, `problemText`; DEV-023 `KINS`, `CONSENTS`, `ADULT_AGE`, `formAge`, `formNeedsGuardian`, `guardianFrom` |
| `src/styles.css` | Design system (10.3) |
| `src/api/client.ts` | `apiFetch` (used by the generated client): adds the token, `X-Facility-Id` and Idempotency-Key; `setAccessToken`, `setFacilityId`, `setApiBaseUrl`, `ApiProblem` (section 9e) |
| `src/api/generated/amracare.ts` | **Generated by Orval, never edit.** Types (`MeResponse`, `Branch`, `ProblemDetail`, `PatientSummary`, `PatientDetail`, `NewPatient`…) and functions (`getMe`, `searchPatients`, `registerPatient`, `findPossibleDuplicates`, `getPatient`, `updatePatient`, `mergePatient`, `unmergePatient`) |
| `src/vite-env.d.ts` | Types for `import.meta.env.VITE_OIDC_*` and the PWA module |
| `vite.config.ts` | React; PWA (manifest, Workbox: precache the app's own files, `navigateFallback` to `index.html` except `/api`, `/v3`, `/internal`, **no runtime caching**, so API answers and patient data never go into the browser cache); `/api` proxy to `http://localhost:8080` for `dev` and `preview`; Vitest uses jsdom and skips `e2e/` |
| `index.html` | `lang`, description, theme colour, favicon, Apple touch icon |
| `public/` | `icon-192.png`, `icon-512.png`, `icon-512-maskable.png` (safe zone), `apple-touch-icon.png`, `favicon.svg` |
| `.env.development`, `.env.production`, `.env.e2e`, `.env.example` | `VITE_OIDC_AUTHORITY`, `VITE_OIDC_CLIENT_ID`. Built into the JavaScript, so **never a secret**. Production: `https://login.amracare.in/realms/amracare` (set the real address in DEV-016). |
| `orval.config.ts` | Input `../api/openapi.json`, output `src/api/generated/amracare.ts`, fetch client, mutator `apiFetch` |
| `playwright.config.ts`, `e2e/` | Browser tests (12.3) |
| `lighthouserc.cjs` | Lighthouse on the sign-in page (12.3) |

Commands: `pnpm install`, `pnpm dev` (port 5173), `pnpm test`, `pnpm build` (runs `tsc -b` first), `pnpm build:e2e` (build with `.env.e2e`), `pnpm preview` (port 4173), `pnpm e2e`, `pnpm lighthouse`, `pnpm generate:api`.

Menu (an item shows if the user has **any** of its permissions; chosen so each role sees its own desks: a doctor's `QUEUE_MANAGE` and `STOCK_READ` are used inside OPD, so they do not add Reception or Pharmacy, which the end-to-end test with the real roles checks):

| Item | Path | Permissions |
|---|---|---|
| Appointments | `/appointments` | `APPOINTMENT_MANAGE` |
| Doctor schedules | `/schedules` | `SCHEDULE_READ`, `SCHEDULE_MANAGE` |
| Reception | `/reception` | `PATIENT_REGISTER`, `PATIENT_MERGE` (admins come here to merge duplicates; without `PATIENT_REGISTER` there is no Register button) |
| OPD / Doctor | `/opd` | `CONSULT_WRITE`, `PRESCRIPTION_WRITE` |
| Ward & nursing | `/ward` | `BED_MANAGE`, `VITALS_WRITE` |
| Pharmacy & store | `/pharmacy` | `DISPENSE`, `STOCK_ADJUST`, `DRUG_MANAGE` (DEV-034: admins and owners keep the item master) |
| Medicines (DEV-031) | `/medicines` | `DRUG_MANAGE` |
| Lab & investigations (DEV-033) | `/lab` | `LAB_RESULT_UPLOAD`, `LAB_MANAGE` (doctors order and review on the OPD / Doctor desk) |
| Billing (DEV-040) | `/billing` | `BILL_CREATE`, `PAYMENT_COLLECT`, `BILL_CANCEL` |
| Insurance claims | `/claims` | `CLAIM_MANAGE` |
| Payroll | `/payroll` | `PAYROLL_VIEW` |
| Reports | `/reports` | `REPORTS_VIEW` |
| Audit log | `/audit` | `AUDIT_VIEW` |
| Staff & roles | `/staff` | `STAFF_MANAGE` |
| Platform operations | `/ops` | `OPS_MANAGE` |

### 10.3 Design system (`src/styles.css`)

- Colours as CSS variables: `--navy #1f2b4d` (header, buttons, headings), `--orange #f7941d` (accents and the focus ring only: too light for text on white), `--orange-text #a35400` for orange text, `--ink`, `--muted #4a5468` (7.4:1), `--line`, `--bg`, `--danger`. All text is at least 4.5:1 (WCAG AA).
- Fonts: system fonts with Devanagari first-class (`Noto Sans`, `Noto Sans Devanagari`, `Nirmala UI`, `Mangal`, then `system-ui`). No web font download, so the app starts fast and offline.
- Every button, select and menu link is at least 44 px tall (`--tap`); a browser test checks it.
- Visible focus (`:focus-visible`, 3 px orange), a "Skip to main content" link as the first Tab stop, one `h1` per page, `aria-current="page"` on the menu, `role="alert"` for errors and `role="status"` for progress and offline.
- Inside screens: `h2` per view, `.form` / `.field` / `.choices` (radio and tick boxes ≥ 44 px), `.results` list rows, `.pill` tags, `.dupes` (red warning box), `.facts` (details list), `.panel`, `.success`; buttons inside `.content` are white with a navy border unless `primary`.
- Phones (≤ 760 px): menu becomes a scrolling row under the header; the user's name is kept for screen readers only.

---

## 10a. Patient mobile app

`mobile/`, React Native with Expo SDK 58 (Expo Router), for Android and iOS. App id `in.amracare.patient` on both; URL scheme `in.amracare.patient`. For patients only; staff use the web app (it installs on phones too).

### 10a.1 How it works

1. **Start:** language = saved choice, else the phone's language if en / mr / hi, else English. Then `auth.restore()`: a saved refresh token is swapped for a fresh access token. No token → sign-in screen; Keycloak refuses it (`invalid_grant`) → it is deleted, sign-in screen; no network → offline screen with Try again (the token is kept).
2. **Sign in:** "Sign in with mobile number" opens Keycloak in the phone's browser (expo-auth-session: `AuthRequest` with PKCE S256, `client_id=amracare-patient`, `redirect_uri=in.amracare.patient:/callback`, scopes `openid profile offline_access`, `ui_locales=<language>`). Keycloak's `amracare patient` flow asks for the number, then the code (8.4). The browser returns to the app, which swaps the code (with the PKCE verifier) for tokens. Cancelled or failed logins show a message.
3. **Tokens:** only the refresh token is stored, in the iOS Keychain / Android Keystore (`expo-secure-store`, `AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY`; Android backup excluded). The access token stays in memory and is renewed 30 s before it expires (one renewal even if several calls ask at once). A rotated refresh token replaces the stored one.
4. **Account:** `GET /api/patient/me`. 401 (or a refused renewal) → signed out with "You were signed out". Other failures → offline screen.
5. **Profile picker:** the profiles are the records the verified number may open (DEV-022, DEV-023: own records, and children or patients who cannot decide through a guardian link, tagged "You are the guardian"), each shown with its hospital and patient number, or just the account holder when there are none. If the account has one profile, it opens directly; with several, the picker shows (account holder first, then by name) unless a remembered choice (per account, in secure storage) is still in the list. Home has "Switch person" when there are several.
6. **Home:** greeting, the number written the Indian way (`+91 98000 00002`), a **Messages** button with the number of new ones ("Messages (2 new)", DEV-026A), tiles for Visits, Prescriptions, Bills & receipts, Lab reports (DEV-090, `src/screens/RecordScreens.tsx`: Visits lists the person's visits, Prescriptions and Lab reports the visits that have them; a visit shows the doctor's signed note for the patient, the medicines with **Open the prescription (PDF)**, tests (waiting, with the doctor, ready with **Open the report**) and the visit's readings; Bills & receipts lists bills with what is due, a bill shows its lines and payments and **Pay by UPI ₹…**, which opens the phone's UPI app, then **Check payment**), Privacy (with **Delete my AmraCare login**, DEV-090), language choice, Sign out.
7. **Sign out:** the phone is first signed out of notifications (`POST /api/patient/devices/unregister`, while the access token still works; failures ignored), then the stored token is deleted, then revoked at Keycloak (`/revoke`); if Keycloak cannot be reached the phone is still signed out.
8. **Phone notifications (DEV-026A, `src/push.ts`):** after every successful `/api/patient/me` the app (in the background, never blocking) creates the Android channel `default` ("Hospital messages", high importance), asks for notification permission only while the phone still allows asking, gets the Expo push token (`getExpoPushTokenAsync`, with the EAS `projectId` when one is set in `app.json` `extra.eas.projectId`), sends it with `POST /api/patient/devices` and keeps it in secure storage for sign-out. Any failure (emulator, no permission, offline, no Firebase set-up) is ignored. Messages arriving while the app is open show as a banner (`showWhileOpen()` in `_layout.tsx`); tapping a hospital message (`data.type == "message"`) opens Messages; the app icon badge shows the unread count.
9. **Messages (`src/screens/MessagesScreen.tsx`):** `GET /api/patient/messages`, newest first, each with the hospital, the time in IST and the text in the patient's language; a message with a link (DEV-032 prescription PDFs) has an **Open the document** button that marks it read and opens the link in the phone's browser (`firstLink`); new ones are marked "New" with an orange edge. Tapping a new one marks it read; "Mark all as read" marks the rest; "Back" returns home. Offline shows a notice and Try again. Messages belong to the number, so every profile on it sees the same list.

**Before real Android pushes work** (one-time, free): create an Expo project (`eas init`, which writes `extra.eas.projectId`), create a Firebase project, add an Android app `in.amracare.patient`, put its `google-services.json` in `mobile/` and set `android.googleServicesFile` in `app.json`, and upload the FCM V1 service-account key to the Expo project (`eas credentials`). iOS needs an Apple Developer account and an APNs key in EAS. Until then the app builds and runs normally and messages still appear in Messages, but no notification sounds; the server still marks those messages `sent` to the app, so a hospital that wants certainty for patients whose phones never registered can choose SMS in Settings.

### 10a.2 Files

| File | Purpose |
|---|---|
| `app/_layout.tsx` | Safe-area and session providers, status bar, `Stack` without headers; `WebBrowser.maybeCompleteAuthSession()` |
| `app/index.tsx` | The only real route: shows loading, sign-in, offline, profile picker or home from the session state |
| `app/callback.tsx` | If the system opens `in.amracare.patient:/callback` as a route, go back to `/` (expo-auth-session reads the code itself) |
| `src/config.ts` | `oidcAuthority` (`EXPO_PUBLIC_OIDC_AUTHORITY`), `oidcClientId` `amracare-patient`, `apiUrl` (`EXPO_PUBLIC_API_URL`), `redirectUri`. Defaults point at staging (`login.staging.amracare.in`, `api.staging.amracare.in`), set up in DEV-017. `EXPO_PUBLIC_` values are built into the app, so never secrets (`.env.example`) |
| `src/auth.ts` | `discovery()` (Keycloak endpoints built from the realm URL, no network call), `signIn(lang)`, `restore()`, `accessToken()`, `signOut()`, `isRefused(e)` |
| `src/storage.ts` | The only code that touches secure storage. Keys: `amracare.refresh`, `amracare.lang`, `amracare.profile.<userId>`, `amracare.push` (this phone's push token, DEV-026A) |
| `src/session.tsx` | `SessionProvider` / `useSession()`: states `starting`, `signedOut` (with a notice), `busy`, `offline`, `ready` (me + chosen profile); actions `signIn`, `signOut`, `chooseProfile`, `pickAgain`, `retry`, `setLang` |
| `src/profiles.ts` | `profileToOpen`, `rememberProfile`, `sortProfiles`, `formatPhone`, `profileDetail` ("hospital · number" under a name) |
| `src/i18n.ts` | All words in en / mr / hi; `t`, `LANGS`, `LANG_NAMES`, `deviceLang()`, `isLang` |
| `src/theme.ts`, `src/ui.tsx` | Same brand as the web (10.3): navy, orange accents, muted text 7.4:1; touch targets ≥ 48 dp (`TAP`). Components: `Screen`, `Brand`, `Title` (role header), `Body`, `Notice` (role alert, live region), `Button` (role button, disabled state), `Busy` (role progressbar), `LanguagePicker` (radio group, each name in its own language) |
| `src/screens/` | `SignInScreen`, `OfflineScreen`, `ProfilesScreen`, `HomeScreen` (holds the `home`/`messages` view), `MessagesScreen` (DEV-026A; `when(iso, lang)` formats the time in IST) |
| `src/screens/RecordScreens.tsx`, `src/files.ts` | DEV-090: `VisitsScreen`, `VisitScreen`, `BillsScreen`, `BillScreen`; `openDocument(path, name, type)` downloads with the token into the app's cache and opens the share sheet (`expo-file-system`, `expo-sharing`) |
| `src/store.test.ts` | DEV-090: the store checks the code can show (10a.3) |
| `src/push.ts` | DEV-026A: `registerForPush()` → `registered`, `notAllowed` or `unavailable`; `unregisterForPush()`; `showWhileOpen()`; `onNotificationTap(fn)`; `setAppBadge(n)` |
| `src/api/client.ts` | `apiFetch` for the generated client: fresh token from `auth.accessToken()` (`setTokenSource`), Idempotency-Key on saves, `ApiProblem` |
| `src/api/generated/patient.ts` | **Generated by Orval from `api/openapi-patient.json`, never edit** (`getPatientMe`, `PatientMeResponse`, `Profile`; DEV-026A `registerPatientDevice`, `unregisterPatientDevice`, `getPatientMessages`, `markPatientMessageRead`, `markAllPatientMessagesRead`, `Message`, `Inbox`) |
| `app.json` | Name AmraCare, slug `amracare-patient`, ids, scheme, icons (`assets/icon.png`, Android adaptive icon on navy), portrait, light; plugins: router, secure store (Android backup rules), notifications (DEV-026A: icon colour navy, default channel `default`), localization (en, mr, hi as the app's languages in phone settings) |
| `jest.setup.ts` | In-memory stand-ins for secure storage and the phone language; `expo-device` and `expo-notifications` stand-ins (a phone that allows notifications and gets `ExponentPushToken[test-phone]`) |

### 10a.3 Store review checklist

DEV-090. `mobile/src/store.test.ts` fails if any checkable item slips. Version `1.0.0`, Android `versionCode` 1, iOS `buildNumber` 1: raise both for every upload.

| # | Requirement | How it is met | Checked by |
|---|---|---|---|
| 1 | App works without errors on a release build | `pnpm bundle` builds both platforms' bundles; CI runs tests and type checks | CI, `pnpm bundle` |
| 2 | Icons: 1024 px, iOS without transparency; Android adaptive | `assets/icon.png` RGB 1024², `assets/adaptive-icon.png` 1024² on navy | `store.test.ts` |
| 3 | Only the permissions it uses | notifications; camera, microphone, location, contacts, storage, overlay and phone state blocked (`android.blockedPermissions`) | `store.test.ts` |
| 4 | Health data off cloud backups | `android.allowBackup: false`; token in Keychain/Keystore | `store.test.ts` |
| 5 | Apple privacy manifest | required-reason APIs and collected data (phone number, health, purchase history, device id; no tracking) in `ios.privacyManifests` | `store.test.ts` |
| 6 | Export compliance | `ITSAppUsesNonExemptEncryption: false` (HTTPS only) | `store.test.ts` |
| 7 | Account deletion from inside the app (Apple 5.1.1(v), Google Play) | Privacy → Delete my AmraCare login (9bg) | `privacy.test.tsx`, `PatientAppIT` |
| 8 | Payments | UPI for medical services, which are services used outside the app, so not in-app purchases (Apple 3.1.3(e), Google Play payments policy); no card or bank details in the app | `store.test.ts` |
| 9 | Languages | English, Marathi, Hindi in the app and in phone settings | `i18n.test.ts`, `store.test.ts` |
| 10 | Accessibility | every control labelled for screen readers, touch targets ≥ 48 dp, text contrast ≥ 4.5:1 (10a.2 theme) | screen tests |
| 11 | Medical content | the app shows the hospital's signed records; it does not diagnose or advise on its own | this section |

**For the founder, in the store consoles (not in code):**

1. **Privacy policy page** at `https://amracare.in/privacy` (in `app.json` `extra.privacyPolicyUrl`), and a **login deletion page** at `https://amracare.in/delete-login` (`extra.accountDeletionUrl`) where a person without the app gives their number; operations handle it like the in-app request. Have both texts reviewed by your lawyer.
2. **Google Play:** Data safety form: phone number, health info, purchase history, app activity (messages read), device id for notifications; collected, encrypted in transit, not shared, not sold, deletion on request. Health apps declaration: "Medical records" and "Appointments". Target audience 18+, with guardians opening children's records. Content rating questionnaire. Internal testing track first.
3. **App Store Connect:** App Privacy answers the same as the privacy manifest. A **demo login for the reviewer**: a patient number on staging whose code arrives at a test inbox you can read; put the number and how to get the code in the review notes. Category Medical. iPhone only (`supportsTablet: false`), so no iPad screenshots.
4. **Screenshots:** sign-in, the profile picker, a visit, a prescription, a bill with Pay by UPI, in English and Marathi, from staging with demo data.
5. **Builds:** `eas build --platform all --profile production` (needs the Expo project, 10a.1) and `eas submit`. Android needs the Play signing key that EAS creates; iOS needs an Apple Developer account.
6. **Before real payments:** Cashfree production keys in the vault (DEV-061), and Cashfree's UPI intent enabled for the app's package.

Commands (in `mobile/`): `pnpm install`, `pnpm start` (Expo dev server), `pnpm android` / `pnpm ios` (local native build and run; needs Android Studio or Xcode), `pnpm test`, `pnpm typecheck`, `pnpm bundle` (JavaScript bundles for both platforms into `dist/`), `pnpm generate:api`. The app does not run in Expo Go (custom URL scheme for login); use a development build. `.npmrc` has `node-linker=hoisted`, which React Native needs with pnpm. The generated `android/` and `ios/` folders are not committed (`expo prebuild` makes them).

To try it against a local Keycloak on a phone or emulator, set `EXPO_PUBLIC_OIDC_AUTHORITY` and `EXPO_PUBLIC_API_URL` in `mobile/.env.local` to addresses the phone can reach (the Android emulator sees the PC as `10.0.2.2`), and give the test user a `phone_number`. Keycloak's `sslRequired: external` means a phone on Wi-Fi needs https, so staging (DEV-017) is the practical target.

---

## 11. Local services

`docker compose -f infra/compose.yaml up -d` starts PostgreSQL 18 (runs `db-init.sql` on first start), Keycloak 26.4 (imports the realm), RabbitMQ 4, Valkey 8, SeaweedFS, Gotenberg 8 and WireMock 3.13. PostgreSQL, Keycloak and RabbitMQ are used by the code today (RabbitMQ management UI: http://localhost:15672, guest/guest).

Then: `cd backend && ./gradlew bootRun` (profile `local`, migrations run automatically), and `cd web && pnpm dev`.

`GET http://localhost:8080/actuator/health` returns `{"status":"UP"}` without a token; every other path returns 401 without one.

---

## 11a. Production servers

DEV-016. Two Hostinger KVM VPS in Mumbai with Ubuntu 24.04 (the "lean start" of the architecture: `ops-1` jobs run on app-1, backups go straight off-site). Everything is set up by Ansible from `infra/ansible`; the founder's step-by-step is `docs/RUNBOOK-servers.md`.

### 11a.1 Servers and what runs where

| Server | WireGuard | Runs | Reachable from the internet |
|---|---|---|---|
| app-1 | 10.70.0.1 | Traefik (TLS, Let's Encrypt TLS-ALPN), docker-socket-proxy, web (nginx), backend, Keycloak, RabbitMQ, Gotenberg, Prometheus, Alertmanager, Grafana, node-exporter; restic; holds db-1's disk key | 80 (redirects), 443, 22 (key only, fail2ban) |
| db-1 | 10.70.0.2 | PostgreSQL 18 + pgBackRest (host network, listens on 127.0.0.1 and 10.70.0.2 only), postgres-exporter, node-exporter | 22 only |
| db-2 (DEV-062, when bought) | 10.70.0.3 | The same as db-1, as a streaming replica of the primary (`db_host`): read-only, copies every change within seconds, answers the reports (`AMRACARE_REPORTS_DB_URL`), promoted by `amracare-promote` if the primary is lost (11a.9) | 22 only |

Routes (Traefik, `compose.yaml.j2` labels): `app.<domain>` → web, except `app.<domain>/api/` → backend; `api.<domain>/api/` → backend (patient app); `login.<domain>` → Keycloak, **only** `/realms/amracare/` and `/resources/` (no admin console, no master realm). Never routed: `/internal/**`, actuator (port 8081), API docs. Every HTTPS answer gets HSTS (1 year), `nosniff`, referrer policy (middleware `secure-headers`); TLS 1.2+ with modern ciphers (`modern`); rate limits `api-rate` (50/s, burst 100) and `login-rate` (10/s, burst 30) per client. `login-rate` covers only `/realms/amracare/` (the login pages and token endpoints); the login theme's `/resources/` files go through a second router, `login-static`, with `static-rate` (100/s, burst 300): one sign-in loads dozens of them, and a clinic's staff signing in together share one IP address, so under `login-rate` they were refused with 429.

Admin screens listen on app-1's 127.0.0.1 only and are opened with an SSH tunnel: Keycloak admin 8180 (`KC_HOSTNAME_ADMIN=http://localhost:8180`), Grafana 3000, Prometheus 9090, Alertmanager 9093, RabbitMQ 15672.

Docker networks on app-1: `amracare_edge` (Traefik, web, backend, Keycloak; has internet), `amracare_internal` (no internet: backend, Keycloak, RabbitMQ, Gotenberg; Gotenberg cannot call out, which blocks server-side request forgery from documents), `amracare_monitoring`, `amracare_socket` (Traefik ↔ socket proxy only). The backend reaches db-1 through the host and WireGuard (source address 10.70.0.1).

### 11a.2 Playbooks and roles

| File | Runs on | Does |
|---|---|---|
| `bootstrap.yml` | both, as root, once | Admin user (`admin_user`, default `amracare`) with `admin_ssh_keys`, passwordless sudo |
| `site.yml` | both, as admin | The roles below in this order: common, docker, wireguard (all) → db-1 makes its unlock key → luks_keyholder (app-1) → dbserver (db-1) → appserver (app-1). Repeatable; a second run changes nothing (tested). `--tags deploy -e image_tag=<sha>` only pulls and starts a new version |
| `render-check.yml` | CI machine | Renders every template for an inventory without servers (CI job `infra` validates the results) |
| role `common` | all | Ubuntu 24.04 check, packages, time zone Asia/Kolkata, chrony, unattended security upgrades (no automatic reboot), admin user, sshd drop-in (no root, keys only, `AllowUsers`), ufw (deny in; SSH limited or `ssh_allowed_from`), fail2ban (sshd, ban 1 h), sysctl network and kernel hardening, journald 180 days / 1 GB, `/etc/amracare`, textfile-metrics folder |
| role `docker` | all | Docker CE + compose plugin from Docker's repository; `daemon.json`: `local` logs 20 MB × 5, `live-restore`, `userland-proxy: false` (real client addresses), `no-new-privileges`; registry login (`vault_registry_password`) |
| role `wireguard` | all | Key made on each server, `wg0` with every other server as a peer, ufw opens 51820/udp only to the peers' public addresses |
| role `luks_keyholder` | app-1 | One key per database server, `/etc/amracare/keys/<server>-data.key` (128 hex characters, made once), user `unlock` whose only SSH permission per server (`restrict,from="<its wg address>",command="cat <its key>"`) is printing that server's own key; a server with `/etc/amracare/keys/<server>.fenced` (DEV-062, written by `amracare-use-db`) gets no line, so it stays locked at boot; ufw lets the database servers reach SSH over wg0 |
| role `dbserver` | db-1, db-2 | `unlock_client.yml`: db-1's own SSH key. `luks.yml`: a LUKS2 container file (`luks_size_gb`, AES-XTS 512, Argon2id) formatted and opened with the key read from app-1 (in memory only), ext4, `amracare-unlock.service` (fetches the key over WireGuard at every boot, retries 10 minutes, then fails closed), Docker made to require it. `postgres.yml`: settings, `pg_hba.conf`, roles and databases (`roles.sql.j2`: `amracare_owner`, `amracare_app`, `keycloak`, `postgres_exporter`; passwords from the vault), ufw opens 5432 / 9100 / 9187 on wg0 to app-1 only. `backups.yml`: stanza, `pgbackrest check`, scripts, timers, first full backup. DEV-062: run in two plays, the primary (`db_host`, grouped `db_primary`) before the replicas (`db_replica`). The same `postgresql.conf` everywhere (`max_replication_slots`, `max_slot_wal_keep_size` = `pg_max_slot_wal_keep_gb`, `hot_standby`, `hot_standby_feedback`); a replica's also has `primary_conninfo` and `primary_slot_name` (`db_2`). `pg_hba.conf`: `replication` for `replicator` from the other database servers. On the primary `roles.sql` adds `replicator` (`vault_db_replication_password`) and a slot per replica (dropping one that was lost). A new replica copies the primary with `pg_basebackup` (asserting the password is in the vault) and gets `standby.signal`; a replica waits until `pg_stat_wal_receiver` says streaming. It stops rather than guess: the primary holding a replica's copy (promote first) or a replica holding a primary's database (an old primary; rebuild it). ufw opens 5432 on wg0 between the database servers. Backups only on the primary (`amracare-db-backup` does nothing on a replica); `amracare-promote` on every database server |
| role `appserver` | app-1 | Realm from `make-realm.py`, per-service env files, Traefik rules, Prometheus and alert rules, Alertmanager, Grafana data source, `compose.yaml`, start and health check, ufw 80/443, restic (`restic.yml`, when off-site storage is set). DEV-062: `AMRACARE_REPORTS_DB_URL` (the first replica, empty without one) and `amracare-use-db` |

### 11a.3 Settings and secrets

`inventories/production/hosts.yml` (IPs, `wg_address`), `inventories/production/group_vars/all/main.yml` (domain → `web_host`, `api_host`, `login_host`; `acme_email`, `tls_mode`, `admin_ssh_keys`, `ssh_allowed_from`, `image_registry` `ghcr.io/gauravattal`, `image_tag`, `luks_size_gb`, `offsite_s3_*`, `alert_email_to`, `smtp_*`, `wa_*`). Secrets: `vault.yml` next to it, **encrypted with ansible-vault**; the names are in `vault.example.yml`; `scripts/infra/new-secrets.sh` writes one with random values; `scripts/infra/check-vault.sh` (CI) fails if a committed `vault.yml` other than the test one is not encrypted; `scripts/infra/check-secret-list.sh` (CI) fails if a `vault_` variable the roles use is missing from `new-secrets.sh` or `vault.example.yml`, so a freshly made vault always has every key the first deploy needs. Production's `vault.yml` exists and is encrypted (made 2026-12-25 in the browser with the same keys as `new-secrets.sh`; the format was checked against `ansible-vault`). Its vault password and copies of `vault_pgbackrest_cipher_pass` and `vault_restic_password` are in the owner's password manager, never in CI or chat. The values that come from outside (registry token, off-site S3 keys, SMTP, WhatsApp, Cashfree) are still empty or `not-set`; fill them with `ansible-vault edit` once those accounts exist.

On the servers: `/etc/amracare/env/{backend,keycloak,rabbitmq,grafana}.env` (0600 root), `/srv/amracare/db/pgbackrest.conf` and password files (0400, owned by the container user), `/etc/amracare/restic.env` (0600).

### 11a.4 Images

| Image | Built from | Notes |
|---|---|---|
| `amracare-backend` | `backend/Dockerfile` (needs `./gradlew bootJar` → `build/libs/amracare-backend.jar`) | Spring Boot layers, user 10001, `SPRING_PROFILES_ACTIVE=prod`, `MaxRAMPercentage=70`, health check on 8081 readiness |
| `amracare-keycloak` | `infra/images/keycloak/Dockerfile` (context: repository root; needs `:keycloak-otp:jar`) | OTP extension in `providers/`, `kc.sh build` with Postgres, health and metrics; starts `start --optimized --import-realm` |
| `amracare-postgres` | `infra/images/postgres/Dockerfile` | postgres 18.7 + pgBackRest from the PostgreSQL apt repository |
| `amracare-web` | `web/Dockerfile` (`--build-arg OIDC_AUTHORITY=…`) | Vite build, then nginx-unprivileged on 8080 with `nginx.conf.template`: SPA fallback, `Cache-Control: no-cache` for pages, service worker and manifest, one year for `/assets/`, and the security headers (Content-Security-Policy with `connect-src 'self' ${LOGIN_ORIGIN}`, `nosniff`, referrer, permissions, COOP) |

`infra/scripts/build-images.sh <registry> <tag> <domain> [extra tags]` builds and pushes all four. Workflow `images.yml` does it on every push to main that touches backend, web or the image files: tags `<commit sha>` and `main` on `ghcr.io/gauravattal/amracare-*`.

`infra/keycloak/make-realm.py --web-host app.<domain> --backend-secret <secret>` turns the development realm into the server realm (DEV-020: client `amracare-backend` gets the server's secret, at least 24 characters, and its service account stays; the realm file is then owned by Keycloak's user, mode 0600): `amracare-web` only `https://app.<domain>` (redirects, origins, post-logout), `amracare-patient` only `in.amracare.patient:/callback`, **no users** (the demo user is dropped), `sslRequired: all`, brute-force protection on; refuses if `localhost` remains. Tests: `infra/keycloak/test_make_realm.py`. Keycloak imports it on first start only; later realm changes are made in the admin console (or a future realm-as-code tool).

### 11a.5 Database disk encryption

Hostinger's own backups and snapshots are not encrypted, so the database lives on a LUKS2 volume whose key is never on db-1's disk. The key is on app-1; db-1 reads it over WireGuard at boot through the `unlock` account (forced command, source address pinned, host key pinned in `/etc/amracare/unlock/known_hosts`). A Hostinger copy of db-1 alone, or of app-1 alone, does not expose patient data. Postgres's data folder is `/srv/pgdata/db`, which exists only inside the opened volume, and compose refuses to create it (`create_host_path: false`), so PostgreSQL can never start on an unencrypted empty folder. Save the key off the servers (runbook step 5): if app-1 is lost, db-1 cannot open its disk without it (the off-site backups still restore everything).

### 11a.6 Backups and restore

pgBackRest, every backup and archived WAL encrypted (AES-256, `vault_pgbackrest_cipher_pass`), zstd compressed: repo1 on db-1 (`/srv/pgbackrest`, keeps 2 full sets), repo2 off-site S3 (`/amracare/pgbackrest` in `offsite_s3_bucket`, keeps 35 days). `archive_timeout = 60`, so at most about a minute of changes is at risk. Timers: `amracare-db-backup-full.timer` (Sunday 01:30), `amracare-db-backup-diff.timer` (other days 01:30). `/usr/local/sbin/amracare-db-backup full|diff|incr` backs up to each repository and writes `amracare_db_backup_last_success_timestamp_seconds{repo}` for Prometheus. `/usr/local/sbin/amracare-restore-drill [1|2]` restores the latest backup with WAL into a temporary folder, starts a throw-away PostgreSQL there, checks the databases and Flyway history, deletes it, and writes `amracare_db_restore_drill_last_success_timestamp_seconds`.

restic on app-1 (daily 02:30, `/usr/local/sbin/amracare-file-backup`): `/etc/amracare`, `/srv/amracare`, Grafana and certificate volumes, to `…/amracare/restic` in the same bucket, encrypted with `vault_restic_password`; keeps 35 daily and 12 monthly; checks 1% of the data each time.

### 11a.7 Monitoring and alerts

Prometheus (30 days) scrapes both node-exporters, postgres-exporter, backend (`backend:8081/actuator/prometheus`), Keycloak (`:9000/metrics`), RabbitMQ (`:15692`) and Traefik (`:8082`). Alert rules (`alerts.yml.j2`): TargetDown, DiskAlmostFull (< 15%), DiskWillFillIn24h, MemoryLow (< 10%), DatabaseBackupTooOld (> 36 h) and DatabaseBackupMissing, WalArchivingFailing, DatabaseConnectionsHigh (> 80%), ApiErrorsHigh (> 5% 5xx), CertificateExpiresSoon (< 14 days), MessagesPilingUp (> 1000 ready), FileBackupTooOld. Alertmanager e-mails `alert_email_to` through `smtp_*` (receiver `none` when SMTP is not set). Grafana has Prometheus as its data source; no dashboards are provisioned yet. Because these run on app-1, an outside uptime check is part of the runbook.

DEV-062: **ReplicaBehind** (critical): a replica more than 5 minutes behind for 10 minutes (`pg_replication_lag_seconds`); a stopped replica shows as **TargetDown**.

### 11a.8 Fresh-server test

`.github/workflows/infra-test.yml` (on changes to `infra/**`, the Dockerfiles or `application-prod.yaml`; Wednesdays; by hand). It builds the four images into a local registry, then `infra/test/run.sh`:

1. `infra/test/fresh-servers.sh up`: app-1 (172.30.0.11) and db-1 (172.30.0.12) as privileged systemd containers from `infra/test/vps/Dockerfile` (Ubuntu 24.04, SSH with a root key, like a new VPS), a registry (172.30.0.5:5000) and SeaweedFS with TLS as the off-site S3 (172.30.0.6:8443).
2. `bootstrap.yml` as root, then `site.yml` with `inventories/test` (domain `amracare.test`, `tls_mode: selfsigned`, throw-away secrets in a plain `vault.yml`, 2 GB encrypted disk).
3. Root login refused; `infra/scripts/smoke-test.sh amracare.test 172.30.0.11 --insecure` (web, SPA paths, redirect to HTTPS, HSTS, CSP, manifest, API needs a login on both addresses, `/internal` and `/actuator` unreachable, login discovery with the public issuer, login page, no admin console, no master realm, unknown redirect refused, TLS 1.1 refused, 1.2 accepted).
4. Ports from outside: app-1 only 22, 80, 443; db-1 only 22. WireGuard handshake and app-1 → db-1:5432 through the tunnel.
5. LUKS2 active, `/srv/pgdata` on it, PostgreSQL's data on it, the key not found anywhere on db-1.
6. Backups to both repositories, restic snapshot, restore drill from both.
7. Every Prometheus target up.
8. `docker restart db-1` (a reboot): disk unlocks with the key from app-1, PostgreSQL healthy, backend healthy again, smoke test again.
9. `site.yml` again: `changed=0` on every server.

DEV-062 adds db-2 (172.30.0.13, its LUKS mapping named `amracare-pgdata-2` because the test servers share the runner's `/dev/mapper`): its own encrypted disk and key; `pg_stat_replication` on db-1 shows `db_2 streaming`; a row written on db-1 is on db-2 within 30 seconds; db-2 refuses writes; the backend logs that reports read from db-2; `amracare-db-backup` on db-2 does nothing; `amracare-promote` refuses while db-1 answers; after the db-1 reboot db-2 streams again. Then the **failover drill**: a row written on db-1, PostgreSQL there killed and the server stopped; `amracare-promote` on db-2, `amracare-use-db db-2` on app-1, Keycloak and the smoke test pass; the time from the loss must be under 30 minutes (written to `failover.txt`), the row must be on db-2, db-2 takes writes and makes its own backup. db-1 started again stays locked (fenced: no key, nothing on 5432). Finally db-1 is rebuilt as the replica (`site.yml -e db_host=db-2`): it streams from db-2, has the rows written after the failover, and the app writes to db-2 and reads reports from db-1.

Logs, journal and container logs are uploaded as `fresh-server-test-logs`. Differences from real servers: the test servers share the runner's kernel, so the clock, hostname and kernel sysctl tasks are skipped there (`test_container: true` in the test inventory), Docker inside them uses the classic overlay2 storage (`docker_classic_storage: true`), and certificates are Traefik's own instead of Let's Encrypt.

---

### 11a.9 Database replica and failover

DEV-062 (done-when: the failover drill meets the 30-minute target; handbook 9au for the app side, `docs/RUNBOOK-servers.md` section 11 for the steps). PostgreSQL physical streaming replication over WireGuard, asynchronous (the primary never waits for the replica, so a lost replica never slows the desk), through a replication slot so the primary keeps the WAL a briefly-stopped replica needs (at most 16 GB). The primary is `db_host` in `group_vars/all/main.yml`; every other server in the `db` group is a replica. Failover is by hand, in two commands, because only a person can be sure the old primary is really gone: `amracare-promote` on the replica (refuses while the primary answers, unless `--force`; `pg_promote`; stanza on its own repository, `pgbackrest check`, a full backup in the background) and `amracare-use-db <server>` on app-1 (the app and Keycloak pointed at it and restarted, health awaited, every other database server fenced). Then `db_host` is changed and committed. A fenced old primary never unlocks its disk at boot, so it can never come back as a second primary; it is rebuilt as a replica by deleting its encrypted container, lifting the fence and running `site.yml`. Targets: back within 30 minutes, at most 5 minutes of data lost (in practice the seconds of replication lag). The Fresh server test runs the whole drill (11a.8).

## 12. Testing

### 12.1 Java tests (`./gradlew build` runs them all)

| Test | Covers |
|---|---|
| `ModuleStructureTest` | Module boundaries and no cycles (DEV-004) |
| `shared.MoneyTest` | GST half-up rounding, exact split, 3-decimal refusal, Indian grouping, overflow |
| `shared.IdsAndClockTest` | UUIDv7 version, variant, time and ordering; IST date and financial year at the 31 March boundary |
| `identity.AccessTest` | 27-row role matrix (allowed and denied), branch the user is not in, roles adding up, platform checks, no role has everything |
| `identity.TokenClaimsTest` | Valid token; hyphenated role names; missing or bad tenant; no facility; no or unknown role |
| `identity.PatientClaimsTest` | Patient token read (phone normalised, name trimmed, name optional); refused: staff client, no `azp`, no patient role, no or bad phone; staff side refuses patient-app tokens |
| `identity.PatientMeEndpointIT` | `/api/patient/me` returns user, phone, name and the one `self` profile when the number has no hospital record; a staff token gets 401 there and a patient token gets 401 at `/api/me`; 401 without a token |
| `audit.ClinicalReadAspectTest` | Opening a chart writes exactly one access row with the right fields; failed read not logged; no user refused; method without `@PatientId` refused |
| `audit.AuditLogTest` | Actor and sorted roles recorded; refused without user; `recordSystem` actor name |
| `api.ProblemHandlerTest` | 403 / 401 / 422 / 400 / 404 / 500 bodies, codes, `permission` and `fields`; 500 hides internals; request id kept when safe, replaced when not, echoed in the body |
| `numbering.DocumentNumberTest` | Format, financial-year boundary, the longest number is a valid 16-character GST number, bad parts refused |
| `api.IdempotencyIT` | Real HTTP through every filter: double tap saves once and replays the same answer; different body refused; `@Idempotent` needs a key; bad key refused; failed try can be retried; second tap while saving gets 409; keys are per user |
| `shared.IndianMobileTest` | Formats staff type, landlines and junk refused, masking |
| `notification.TemplateCatalogTest` | **DEV-011 done-when:** the token message renders exactly in English, Marathi and Hindi; every template has all three in the right script; marketing says how to STOP; bad parameters refused; queue throttle settings |
| `notification.MetaWhatsAppGatewayTest` | Cloud API request shape (URL, token, template, language, parameter order) against a stand-in server; 131026 and 132001 fall back; other 4xx rejected; 429 and 5xx throw; webhook signatures |
| `notification.NotificationsIT` | Real database, fake gateways, real webhook HTTP: Marathi token message by WhatsApp; no-WhatsApp number gets a Hindi SMS (EC-63); later WhatsApp failure falls back to SMS; **STOP blocks marketing on every channel, OTP still sent, service moves to SMS, START undoes it (EC-64)**; Marathi STOP word by SMS; one queue message per 10 minutes (EC-65); dedup key; statuses only move forward; webhook signature, secret and handshake; bad input refused |
| `documents.DocumentsTest` (DEV-032 part) | Layout v2 in Marathi prints hospital, branch and city, registration number, both times, the revision banner and reason, dose in ml, frequency and timing words, "until told", the override with its reason, weight and °F, SpO₂, the e-signature and number; "any time" is not printed; English wording; a baby's age in months with "~", escaped names, no banner or vitals when absent |
| `documents.DocumentsTest` | Every label in en / mr / hi (and Devanagari titles); the Marathi prescription HTML contains every piece of data; only 0-9 digits; patient text escaped; empty sections left out; at least one medicine required. Writes `build/preview/prescription-{en,mr,hi}.html` for a browser check |
| `documents.GotenbergClientTest` | Multipart sent to Gotenberg (index.html, fonts, A5 paper, printBackground); a non-PDF answer is refused |
| `documents.PrescriptionPdfIT` | **Needs Docker or `AMRACARE_TEST_GOTENBERG_URL`; DEV-012 and DEV-032.** Layout v2 (`SamplePrescription.marathiV2`) must match `approved/prescription-v2-mr.png` the same way, and v1 and v2 fit one page in English and Hindi. Real Gotenberg: Marathi prescription is one A5 page and matches the approved image; English and Hindi also fit one page |
| `api.OpenApiSpecIT` | Writes `api/openapi.json` and `api/openapi-patient.json` from the running app; the staff file has `/api/me` and no patient paths, the patient file has `/api/patient/me` and no staff paths; neither has anything internal (webhooks, `/internal`, `/api/ops`, `localhost`) |
| `identity.MeEndpointIT` | `/api/me` returns the user, hospital, branch ids with their names, roles and permissions; 401 without a token |
| `notification.OtpDeliveryIT` | Patient code in Marathi under the platform tenant; staff code under their hospital; wrong or missing secret 401; bad input 400; sixth code in an hour 429 |
| `keycloak-otp: OtpChallengeTest` | Right / wrong / spaced codes; 10-minute expiry; 5 wrong tries lock; resend after 30 s and at most 3 sends; session-note round trip; phone rules |
| `keycloak-otp: KeycloakLoginIT` | **Needs Docker.** Real Keycloak 26.4.7 with the extension and the real realm file, a stand-in backend, logins driven like a browser with PKCE: staff password + Marathi code (wrong code shows the Marathi error, then the right one gives a token carrying `tenant_id`, `facility_ids` and the role); patient by phone + code with the mobile app's own redirect `in.amracare.patient:/callback` and `offline_access`, giving a token with `azp` `amracare-patient`, the patient role, `phone_number` and no `tenant_id`; unknown and malformed numbers refused without sending; resend too soon refused; five wrong codes end the attempt |
| `messaging.MessagingIT` | **Needs RabbitMQ too.** 30 events each handled once and the outbox fully completed; a stopped consumer catches up on 20 queued events with no repeats; a duplicate delivery is handled once; a failing message goes to the dead-letter queue and is handled after replay |
| `numbering.NumberSeriesIT` | 100 parallel bills get exactly 1 to 100; a rolled-back bill gives its number back; new financial year restarts at 1; offline counter series; every `UserError` rule; another hospital can't use this hospital's series |
| `patient.PatientNameKeyIT` | `amracare_name_key`: 12 name pairs (Devanagari ↔ English letters, usual spelling variants, word order) give the same key; different names stay apart; empty and odd input |
| `opd.SessionCalendarTest` | DEV-025 rules without a database: weekly sessions and slots (18 of 10 min in 10:00–13:00), validity dates and a withdrawn rule, EC-16 night clinic ending the next day with 24 slots and nothing on its next day, leave at every branch or one (another doctor's leave changes nothing), cancel / change (hours, slots, room kept) / extra on their day only, leave beats a change, weekly overlap across branches, at the edge, across midnight and Sunday→Monday, not across ended dates |
| `opd.AppointmentsIT` | **DEV-026 done-when**, with `TestClock`: booking rules (a desk booking queues no message and a phone booking does (DEV-026A), slot taken, already booked, not a slot, unknown session, counts and states, patient's list, nurse 403 / doctor 201 / pharmacist cannot read, past slot), **two desks booking one slot at once** (one 201, one `slot-taken`), closed session (leave) refused with its reason; **delete** needs a reason, leaves the list, frees the slot, stays with its reason, tells the patient once, not when unticked, audited; **EC-14** not on another day, 15 minutes after is on time (BOOKED), 15 min 1 s is late (WALK_IN), early is on time, already arrived; **EC-15** waitlist only when full, already waiting / already booked refused, a cancellation offers the slot to the first (held, message, others refused `slot-held`), after 10 minutes the job passes it to the next, the expired one cannot accept, the next accepts (source WAITLIST), decline leaves the slot free when nobody waits, timers done; no offers for past slots, removal with a reason moves others up |
| `opd.SchedulesIT` | **DEV-025 done-when (leave and session changes reflected in slots)**, real HTTP: doctors (reception and nurse read, pharmacist cannot, reception cannot add, blank name 400, stale version, inactive hidden and refused a timetable); weekly sessions with slots seen by reception, no overlap at another branch, all branches or one, a one-branch admin refused the other branch, past dates refused, 1–31 days; EC-16 night clinic; new hours from a date keep earlier weeks, stop from a date; leave at both branches marks sessions on leave without slots and answers sessions affected, overlapping leave and extra sessions in leave refused, undo brings them back, leave at one branch; cancel, already changed, no session that day, undo, changed hours with 4 slots that day only, extra session at the other branch, overlap with changed hours refused, reception cannot cancel; audit rows |
| `patient.GuardianLinksIT` | **DEV-023 done-when (EC-07, proxy access limited to linked people)**: a child carrying the mother's phone is flagged and hidden from the app; a guardian link without consent still hides it; consent needs the identity check; then the app shows the child as `GUARDIAN`, the mother's record shows the link turned round, `whoDecides` names the guardian; only the linked guardian's phone sees a child (not the phone on the record, not a family link, not anyone else); ending the link ends access and keeps history; guardian refused for an adult who decides, to a child, twice, to itself, without a person, consent on a family link; 18 today is adult, one day short a child; a patient who cannot decide needs a note, registers with a guardian, is hidden from her own phone until capacity returns, then the guardian loses access; newborn linked to the mother, consent then access; a child mother is family only; nurse reads but cannot link |
| `patient.PatientRegistrationIT` | **DEV-022 done-when (EC-01 to EC-06)**, real HTTP: number from the branch series, cleaning (phone, locality, allergies); bad input (`name-required`, `birth-required`, `phone-invalid`, future birth date 400, no sex 400); permissions (nurse may search, not register; pharmacist may not register; patient token 401) and branch header (`branch-not-allowed`); EC-01 family of three on one phone found by phone, and listed with the hospital in `/api/patient/me`, another phone sees only itself; EC-02 Marathi and misspelt names flagged with reasons, refused without `confirmedNew`, different sex or far ages not flagged, registered after confirming; search in either script, word order, part of a name; merge by admin only, hidden from search, still openable, not into itself, unmerge, audit rows; EC-03 no phone; EC-04 unknown with temporary number, no phone taken, age required, two unknowns not duplicates, identified with `PUT`, stale version refused, `patient.identified` audited; EC-05 estimated birth year; EC-06 "Baby of", mother's phone as `PARENT`, unknown mother refused, named later; another hospital sees none |
| `clinical.VitalRangesTest` | DEV-029 ranges without a database: a healthy adult has no flags (fixed order); adult fever, fast pulse, breathing, pressure, low SpO₂ and pain; very high temperature and pressure, very low SpO₂, sugar and temperature; a pulse of 150 normal for a baby, high at 4, very high for an adult; breathing 45 normal at 6 months, very high at 8; a 4-year-old's low pressure, no high-pressure or BMI flags for children; BMI cut-offs; fasting sugar; unknown age uses adult ranges |
| `clinical.PrescriptionChecksTest` | DEV-031 checks without a database: EC-17 class and ingredient stops (allergy text with words around it, Indian spellings, brand name, "sulpha drugs", acetaminophen), no cross-group or part-word match; EC-18 a 12 kg child's amoxicillin syrup in range, above (1500 > 1080 mg, stop), below (warning), SOS not flagged low, weight missing, adults need no weight, units without mg, a 70 kg 17-year-old stopped by the daily most, weekly doses; EC-20 duplicate in the list and from another doctor; spelling normalisation |
| `pharmacy.PackMathTest` | **DEV-034 done-when** without a database: packs to base units and back (146 → box, strips, loose; empty; overflow), loose only where allowed, unit price rounded down (₹35/10 = ₹3.50; ₹100/15 = ₹6.66), whole packs at exactly MRP, never above it; DEV-035 `withinMrp` (₹100 for 15: 15 at ₹100.00 yes, ₹100.01 no; 14 at ₹93.24 yes, ₹93.25 no) |
| `billing.BillMathTest` | **DEV-040, EC-44/EC-45**: ₹118 at 18% = 100 + 9 + 9; ₹10.01 at 5%; exempt; an odd paisa of GST goes to CGST; round-off 49 down, 50 up; a three-rate bill; bad lines refused; **property test**: 2,000 random bills of 1 to 200 lines with random prices, quantities, discounts and rates: every line's parts add up, CGST and SGST differ by at most a paisa, the taxable is within half a paisa of exact, the summary adds up to the total, the payable is whole rupees |
| `devices.DevicesIT` | **DEV-046.** Reception cannot make codes; a wrong code refused; a code typed in lower case with a space registers the device (credential `<id>.<secret>`); used again refused; requests with it pass and the admin sees the last use; a wrong secret → `device-unknown`; reception cannot remove; the admin removes it → the very next GET and POST answer 403 `device-revoked`, `/me` says wipe, the wipe is reported and listed; removing again refused; the same person without the device still works. Codes expire after 10 minutes. Requiring devices: reception without one → `device-not-registered`, `/api/me` still works, `/me` says NONE and required, registering with a new code lets work go on |
| `sync.SyncIT` | **DEV-043.** EC-56/EC-60: a counter's state (series code, year, last numbers); an out-of-order command waits; register, token and cash bill apply in order with `B<code>/2627/000001` and `R<code>/2627/000001`, token 1 and the bill paid; the same batch again returns the same results and does nothing twice; a used `seq` refused; a rejected command lets the next through; no device → 403; a nurse's batch stops without using its `seq`. EC-57: two counters change one patient: fields merged, a both-sides change listed for the admin (reception refused), settled with the counter's value; an offline duplicate listed and noted. EC-58: a removed device's batch → 403 `device-revoked` |
| `reporting.DashboardIT` | **DEV-044.** Bills, cash, card, a discount approved by someone else, a cancelled and refunded bill, an unpaid bill, an advance and tokens of every status across an Indian midnight at two branches; the owner's figures for those days; then every figure against the reference SQL report (`src/test/resources/reporting`), per day, totals, the period before, doctors, dues and advances, for one branch and both, over two days and a year. Reception, billing and doctors refused; default 30 days; too long and reversed dates refused; Refresh now at most every 30 seconds. Each hospital's summary holds only its own branches; the scheduled job refreshes every hospital |
| `privacy.PrivacyIT` | **DEV-045.** Settings (reception refused, bad phone and under 3 years refused); the notice filled in three languages, `{…}` left refused, a new version; the page in Marathi. Desk consent: notice not given, a guardian must be named, care recorded, no yes no offers (an offer is skipped, a service message goes), a yes lets offers through, withdrawal stops service messages, care cannot be withdrawn here, a nurse refused, the ledger cannot be changed by the app role. Requests due in 90 days, overdue as negative days, not answered without an identity check, the summary page (escaped), answered once; a correction refused with a reason. Erasure: contact details gone, consents withdrawn, records kept 8 years, app access ended. The patient app: the notice in her language, withdrawal and a complaint from the app with the verified phone, other phones and staff tokens refused |
| `opd.PatientWebIT` | **DEV-047.** The token message's link: Marathi by default, "you are next", the page under 8 KB with no script and no name, strict headers; patients ahead and nobody with the doctor in English; after a call "your turn" and "next" in Hindi; done stops refreshing; bad, made-up and expired codes are 404. Booking: links only for `SETTINGS_MANAGE`; the page under 16 KB; sessions, times, the form; a bad mobile keeps the form; the code; a wrong code; booked (source WEB, audited as `system:web-booking`, the patient told); the code cannot be used twice; the same person again is matched and refused as already booked; 3 codes an hour. A slot taken before the code is entered: refused, nobody registered, the slot no longer offered; five wrong codes; an expired code; a stopped link is 404 |
| `supportaccess.SupportIT` | **DEV-048, EC-68**, real HTTP. Support without a grant refused; admins cannot grant; 5 hours refused; a 4-hour grant's code shown once (only its SHA-256 stored) and never in the list; a second open grant refused; a wrong code refused, the right one typed loosely binds the grant to Olga; Pete can neither claim it nor see it; the overview shows only Hospital A; recent actions carry no names or details; patient lookup refused under SYSTEM; the owner sees each view (`support:olga`, role `platform-ops`) newest first, who holds it and when it was last used; ending it stops the next view and the claim. A PATIENTS grant: a lookup by name with demographics only, the words searched shown to the owner; after 61 minutes it has ended by itself. The app role cannot lengthen or delete a grant |
| `dataexport.ExportIT` | **DEV-049, EC-69**, real HTTP. Admins and reception refused; no export before the alert mobile; a bad mobile refused; no alert when it is first set; blank and short reasons refused; a branch the owner does not work at refused; an export with mobiles: 15 minutes, the alert queued as a required message naming the hospital, the person, what and the reference; another owner cannot download; the file: `text/csv`, the name, `no-store`, the three watermark lines, the header, every row ending `<ref>-<n>`, the mobile as `'+91…`, no allergies or ABHA; listed as downloaded with its rows and the file's SHA-256; a second download refused; both steps in the audit log with the reason. Moving the alert tells both numbers; a one-branch export without mobiles (alert in Marathi naming the branch) expires after 16 minutes; the fourth in 24 hours refused, allowed the next day. The app role cannot change or delete an export |
| `dataexport.ExportCsvTest` | DEV-049. Formula-like cells prefixed with `'`, plain ones untouched; every cell quoted and quotes doubled; what the alert says in three languages; references from the safe alphabet |
| `onboarding.OnboardingIT` | **DEV-020**, real HTTP, no sign-in for signup. Bad mobile, short name and login name refused; signup saves the hospital PENDING and sends the code in Marathi as an otp message; a taken short name refused; a wrong code counted though refused; a weak password refused with nothing made; then the branch, series SAI1/TSA1, the owner's staff row and login (fake directory: enabled, password, hospital, branch, mobile, owner), the welcome message and audit; finishing twice refused. As the new owner (tokens `name.role~<tenant>~<branch>`): reception refused; 0 of 6; hospital and branch details (bad GSTIN, last branch refused); a department (no duplicate in another case); a doctor in it, another hospital's department refused; the checklist; a second branch (prefix in use refused, SAI2, the owner's login gets it, duplicate name refused); patients registered at both branches with their prefixes; Hospital A sees none of it. Codes: four wrong then locked; expiry after 16 minutes; 3 signups a mobile a day; an unknown signup |
| `staff.StaffIT` | **DEV-021**, real HTTP, a hospital made by signup. Reception refused; the owner listed as me; an invitation (bad login name, another hospital's branch refused): INVITED, the login off without a password, the link to her mobile; a taken login name; the link's page (Marathi, no script, CSP), passwords that differ or are short refused in her language, then her password: login on, ACTIVE, link spent; a stale version refused; roles, a second branch and a new mobile (the old one told); a short reason refused; turned off (login off, no new link), on again; the history in order with who. Admins cannot invite owners or admins or turn off an owner; nobody turns off themselves or drops their own owner role; the last active owner kept; a doctor link only with the doctor role and only once; an invitation turned off and on stays off; a new link stops the old; links end after 3 days; Hospital A sees none |
| `selfreg.SelfRegIT` | **DEV-024**, real HTTP. Reception cannot make a QR; the form in Marathi (English on request) with no script or image, under 16 KB, strict CSP; agreement required (answers kept); a short ABHA number refused; the code as an otp message; a wrong code refused in Marathi; registered: the number on the page and in `selfreg.done`, the record SELF_QR at the branch with the ABHA number and address normalised and SELF_DECLARED, the audit, the desk's view; confirming twice; the same person again (another case) finds the same record and keeps its ABHA. Expiry after 11 minutes back to the form; 3 codes an hour per mobile; a stopped or unknown link is 404 |
| `billing.AccountsIT` | **DEV-042, EC-39/40/42/43**, real HTTP. A ₹1,000 cash advance (receipt says advance; a doctor 403) settles a ₹370 and a ₹300 bill (₹330 left; settling again refused); a third bill: ₹100 cash and ₹150 from the balance (more than due and more than the balance refused), then the rest without an amount; a UPI advance waits, blocks a cash advance, then adds to the balance. Four desks spend one ₹300 balance on four bills at once: exactly one succeeds. A ₹37 credit note on a paid ₹370 bill: too big refused, the asker and reception cannot approve, the owner can; numbered; net ₹333, ₹37 to the balance; the bill unchanged; printed with GST by rate and listed on the bill's print; a second one rejected; the database keeps the amount. Cancelling a paid ₹300 bill: the waiting discount rejected, a ₹300 CANCEL note, the number kept, ₹300 to the balance; reception cannot refund, the admin refunds it in cash with a signed voucher. The cash limit at ₹100: ₹500 cash refused, ₹100 cash fine; a bank request with a bad account refused (400), held from the balance, cannot be marked sent before approval or approved by the asker; the owner approves, the admin marks it sent with a UTR (numbered BANK_TRANSFER refund); a second request rejected frees the money |
| `billing.PaymentsIT` | **DEV-041, EC-37/EC-38** with the pretend gateway, real HTTP: on a ₹370 bill ₹100 cash (a receipt number), ₹300 refused as more than due, a card without its approval number refused, ₹50 by card, a doctor 403; UPI ₹120 waits with no number and blocks cash and a second UPI (`upi-pending`); "check" says waiting, then paid at the bank → check makes the receipt; the webhook then twice (and once forged → 401) changes nothing; an unknown order → 200; a second UPI with no webhook is found by the status job after a minute (not before); stopping one the patient has paid returns it PAID; one stopped, cash taken, then paid late by webhook → ₹20 to give back, more cash refused; refunds 403 for reception, too much refused, ₹20 given back with a number; the receipt page; the database refuses changing an amount. Credit notes: ₹140 and ₹50 notes listed; ₹140 pays a ₹300 bill, used twice refused; ₹50 back in cash (₹60 refused); another patient's note refused; after cancelling, no payment, ₹200 to give back and refunded |
| `billing.CashfreeGatewayTest` | DEV-041 without the network (a recorded pretend Cashfree): the order body and headers (app id, secret, API version, amount, phone without +91, notify URL), the QR from the session; status: a SUCCESS among failed attempts → PAID with id and paise, only failed attempts and an active order → PENDING, an expired order → FAILED, an unknown order → PENDING; cancelling survives a server error; webhook signatures only with the right secret and timestamp |
| `billing.BillingIT` | **DEV-040 done-when**: starter charges (twice adds none), a GST 5% charge, a duplicate name, reception 403, a code change refused; a draft for a new patient (empty finalise refused); consultation (exempt), 7 copies at 18% (₹59.32 + 5.34 + 5.34), a file folder at 12% (₹26.79 + 1.61 + 1.60), 3 × ₹99.99 less ₹0.50 at 5% (reception's discount 403, a discount above the line and a stale version refused); summary per rate, total ₹699.47, round-off −0.47, payable ₹699.00; a dispensed medicine at 12% (₹156.25 taxable), on one bill only, no longer unbilled; a line taken off; finalised with a number of ≤ 16 characters, payable ₹844.00, no more changes; the next bill takes the next number; the printed bill; cancel 403 for billing, done by the admin keeping the number and freeing the medicine; a doctor 403; the database refuses changing a line's amount |
| `pharmacy.ReorderingIT` | **DEV-039 done-when**: an item with an expired batch (10), a batch expiring this month (30), a later one (20), 1 box (100) from a supplier at ₹500 and 10 issued; levels refused when the target is below the level or for a nurse; level 200 / 400 in boxes: usable 140 (the expired 10 left out), 3 boxes, 10 used in 30 days, last ₹500.00, grouped under the supplier with its mobile; alerts for a nurse: low, the batch 21 days from expiry, the expired one outside quarantine, not the later one; 14 alert days drop the 21-day batch, 3 days refused; above the level the item leaves the list; 0 switches the level off |
| `pharmacy.ReturnsCountsIT` | **DEV-038 done-when**: 25 capsules dispensed (₹175: 2 strips + 5 loose); returnable by number (until 2027-03-17, strips of 10); 5 refused as not sealed, 30 as too many; 20 back → `CN/…` ₹140.00, 20 more in the same batch, one `RETURN` movement; then 10 refused (5 loose left); the credit note page; the window set to 2 days by the admin (pharmacist 403), a later return refused; a nurse 403 (EC-28). A count freezes the location (issue, receive and a transfer in refused; another location carries on), a second count refused, blind lines, a found batch added, finishing incomplete refused, a stale version refused, differences −2, 0, +10 after submitting, still frozen, the pharmacist cannot approve, the admin approves (balances 48, 30, 10; two count adjustments), the location is free, deciding again refused; a rejected count changes nothing; a cancelled one frees the location; a nurse 403 (EC-29). 20 parallel issues around a count's start: the count's expected total equals the balance afterwards |
| `pharmacy.DispensingIT` | **DEV-037 done-when**: amoxicillin made Schedule H1; the doctor signs 1 capsule TDS × 5 days and paracetamol SOS; the queue shows the patient, the stock item, 15 suggested and none for SOS; a nurse 403; refused: no version (`rx-changed`), an H1 item without a prescription, a recalled batch after its stock went to quarantine (EC-24), a second recall, another medicine without a reason or with other ingredients; 15 capsules = 10 from the soonest batch at ₹70 + 5 loose at ₹7.50 (EC-25), paracetamol ₹18, total ₹125.50; a same-ingredient brand given with a reason; the doctor's revision raises an alert with the reason, the old version is refused, the queue shows it changed with 15 given, dispensing the new one closes the alert; the H1 register (owner) has the three amoxicillin lines with the doctor's name and registration number, prints as HTML, reception 403; UPDATE refused. Second test: a pack-only item refuses 7 and prices 10 at ₹50; next month the old batch is refused, moved to quarantine, never given or moved out of it; a write-off waits, the pharmacist cannot approve, the admin approves (one `WRITE_OFF` movement), deciding twice refused, the owner rejects another, asking for more than is there refused |
| `pharmacy.PurchasesIT` | **DEV-035 done-when**: a supplier (duplicate name and bad GSTIN refused); an order for 5 boxes; GRN 1 against it: 3 boxes paid + 1 free at ₹500, 10% off, 12% GST = ₹1,512.00, 400 tablets, unit cost ₹3.78, paid units at ₹5.04 and free ones at ₹0 in the ledger (EC-26), average ₹3.78, order part received; GRN 2 another batch at MRP ₹80 (invoice total within ₹1): average ₹4.52, each batch keeps its MRP (EC-27); the rest of the order into the same batch (reused, order received, average ₹4.594286); refused: another MRP or expiry for a known batch, cost above MRP, the same invoice again (any case), a wrong total, a received order, an expired batch, a future invoice date, a nurse; nothing refused came in; cancel rules; labels (EC-31): 4 labels, escaped item name, "Exp 06/2028", "MRP ₹70.00 per Strip"; GRN UPDATE refused in the database |
| `pharmacy.StockLedgerIT` | **DEV-036 done-when**: 50 parallel issues of one strip from a batch of 10 strips → exactly 10 succeed, 40 `stock-insufficient`, balance 0; 50 parallel issues of 3 across two batches (60 units) → 20 succeed; 50 parallel emergency issues of 2 with 30 in stock → 70 units pending, then a receipt of 50 settles 25 issues oldest first; corrections (never below zero, zero refused), transfers (both movements, shortage refused), soonest expiry first, an expired batch neither issued nor moved and not offered, nurses and doctors cannot issue or adjust, gloves sold in packs of 5 refuse 7; after each: ledger sum = balances and no negative balance; the database refuses UPDATE of a movement and a negative balance |
| `pharmacy.StockItemsIT` | **DEV-034 done-when** through the API: items made from the medicine list (capsule, strip and box, HSN 3004); 3 boxes = 300, 4 strips = 40, 146 = 1 box + 4 strips + 6; a batch (upper-cased number, last day of the month, unit price ₹7.15) prices 13 capsules at ₹92.95 and 2 strips at ₹143.00; duplicate, expired and malformed batches refused; a syrup is bottles only; gloves (pair, pack of 5, box of 100): 7 not whole, 215 = 2 boxes + 3 packs; barcode lookup and 404. The master: doctor 403, pharmacist sets a schedule, base unit fixed, stale version refused, a medicine needs a medicine, duplicate pack refused, new pack sorted, last pack kept; locations added by admins, duplicate name refused, switched off, read by nurses; reception 403; batch, base unit and pack DELETE/UPDATE refused in the database |
| `clinical.LabOrdersIT` | **DEV-033 done-when**, real HTTP with multipart uploads: nurse cannot order; a test twice refused; an urgent order of three tests (orderer's name), the same test again refused; reception sees the waiting tests urgent first; a text file, a bad upload id and the pharmacist are refused; a PDF result (name cleaned, abnormal, report date) marks the test resulted; the same upload id again returns the same result; a JPEG photo by the nurse; a future report date refused; a second upload needs a correction reason and keeps the first; the doctor's review list (abnormal first), reviewing the replaced result refused, nurse cannot review, review with comment, twice refused, gone from the list; the nurse opens the file (PDF bytes), reception cannot; cancelling a resulted test refused, cancelling a waiting one with a reason, then uploading to it refused; the visit and the patient's results; reception cannot read them; audit entries; UPDATE and DELETE refused. The test list: doctor cannot add, admin adds (code in capitals), owner's duplicate refused, the code cannot change, switching off, an off test cannot be ordered, a file over 10 MB is refused, reception reads the list, the pharmacist cannot |
| `clinical.PrescriptionDocumentsIT` | **DEV-032 done-when**, real HTTP, `TestClock`, Gotenberg replaced by a Mockito stand-in: after signing, the Marathi-speaking patient gets `rx.ready` in Marathi with a link; the sheet carries name, sex, the doctor's qualification and registration, signer, diagnosis and follow-up from the note, pulse and weight, token, care time, the medicine without strength and form, the override; the link opens without sign-in (PDF, `no-store`), wrong and malformed codes 404, opening audited; a change sends `rx.updated` with version 2 and the reason, the first link still opens version 1; print in English (made once per version), nurse prints, `lang=fr` 400, reception 403; send again (by the doctor, in Marathi), the list (dev, system, system), nurse cannot send; 31 days later the link is 404; UPDATE and DELETE refused. A patient without a phone: no prescription / not signed refused, the PDF is made in Hindi, `no-phone`, no message, printing works |
| `clinical.PrescriptionsIT` | **DEV-031 done-when**, real HTTP, starter list, `TestClock`, an event recorder: **EC-17** penicillin allergy → amoxicillin stop in the check, signing refused, a draft kept, signed with an override (stored with the issue, the other line's needless reason dropped, default route), the audit lists the override; nurse 403 to write, reads; pharmacist reads; reception neither reads nor searches; **EC-18** a 3-year-old: weight missing, then the nurse's 12 kg: above range (1500/1080), below range, in range, the weight kept on the version, a month later missing again; **EC-19** after signing: draft, no reason, unchanged and stale refused, a revision is version 2 (REVISED) with version 1 unchanged, events (1, revision false) and (2, true), UPDATE and DELETE refused on all three tables, audit signed then revised; **EC-20** another doctor's paracetamol two days later → DUPLICATE_ACTIVE naming the medicine and doctor, in-list duplicate, warnings do not block signing, gone once the courses ended; **medicine list** doctor 403 to add, pharmacist adds (lower-cased ingredients and groups, label), duplicate refused, half child range refused, stale version refused, admin switches off, hidden from search unless asked, cannot be prescribed, no DELETE, the starter list adds nothing twice |
| `clinical.EncountersIT` | **DEV-030 done-when**, real HTTP, `TestClock`: a nurse cannot start a visit, the doctor can; starting again gives the same visit and care time; empty note refused; draft (writer's name from the token), stale base version refused, nurse cannot sign; signing; after signing a draft is refused, an amendment without a reason is refused, an identical one is refused, with a reason it is version 3 (AMENDED) and version 2's text is kept; the nurse reads, reception 403; by token; the triage line shows AMENDED; the app role's UPDATE and DELETE on both tables fail with permission denied; audit `encounter.started, note.saved, note.signed, note.amended`. **EC-21**: a draft at 10:05, 23 hours later no reason needed, 25 hours later signing without a reason refused, with one signed: care and signing times 25 hours apart on the visit and in the patient's visit list; the unsigned list has it before and not after; a nurse cannot see the unsigned list |
| `clinical.VitalsIT` | **DEV-029 done-when**, real HTTP, `TestClock`: the nurse records fever, fast pulse, high pressure, low SpO₂ and a BMI of 29 (flags, worst level, age in months, estimated age), a doctor records too; the doctor's triage view shows each token with sex, age and the newest reading (HIGH, CRITICAL_LOW), the nurse sees it too; reception and pharmacy get 403; entered in error needs a reason, cannot be done twice, hides the reading, a new one shows, the history keeps both; the assessment is stored and three audit entries exist; refusals: empty, half a blood pressure, upper below lower, 98.6 as °C (400), SpO₂ 101 (400), another patient's token; a reading without a token still shows for the visit |
| `opd.DisplayIT` | **DEV-028**: reception cannot create a display (403), the admin can; the code (43 characters) appears only in the create answer; the board is `no-store`, in the display's language, hides a session more than an hour before it starts, then shows now serving 1 and next [2, 3] with the room, a call time, and no names or phone numbers; the evening session is not shown yet; last seen is recorded; reception cannot stop a link, the admin can, and the board is 404 at once; malformed and unknown codes are 404 and say nothing |
| `opd.QueueIT` | **DEV-027 done-when**, real HTTP, `TestClock`: EC-10 20 tokens from two desks at once get 1–20, a second live token refused, nurse 403 and pharmacist 403; reception's controls: forward, back (nothing to undo; undo returns the called patient to the front), jump (not waiting, not found), restart numbering (used number refused, used numbers skipped), a stale version refused (`queue-changed`), move up/down, remove with reason, every action audited; EC-12 emergencies at the front in order, one emergency tells nobody, two tell those moved by two once, turn-near only on reaching 2 ahead and never for tokens near on arrival; EC-13 put back after the next three, missed again skipped, put back, no-show after the session; EC-14 on-time booked by slot time, late as walk-in, token number on the appointment; EC-16 night clinic: not yet open at 17:00, tokens before and after midnight in the session of the day it starts, ended at 01:00; EC-11 late tells waiting and booked once, move to another doctor (same session refused, nurse 403): tokens in order with new numbers, appointment to the next free slot, the one without a slot on the waitlist, each patient told exactly once, the moved queue takes no tokens; live stream: first event then the change arrives, 403 without permission; a session on leave takes no tokens; **EC-65 (DEV-028)**: two emergencies at 10:00 tell the six pushed back once, two more at 10:03 tell nobody, a token reaching 1 ahead at 10:05 waits, the next change at 10:11 sends its near message (once), and every phone's queue messages are at least 10 minutes apart |
| `notification.ExpoPushGatewayTest` | DEV-026A: one Expo call for all pushes (URL, bearer, title, data) against a stand-in server; `ok`, `DeviceNotRegistered` and other errors mapped; Expo down throws; nothing to send calls nothing |
| `notification.AppNotificationsIT` | **DEV-026A**, real HTTP and database, fake gateways: with the app a message goes only to the app (inbox in the patient's language, push titled with the hospital, nothing by WhatsApp or SMS even when the hospital pays), unread count and mark read; a number sees only its own messages, someone else's is 404, a staff token is 401, the app role cannot change a message's text; without the app `NONE` skips (`skipped_no_app`), `SMS` sends SMS only, `WHATSAPP_SMS` sends WhatsApp; login codes ignore the app and the setting; `required` goes to the app and WhatsApp; an uninstalled app (`DeviceNotRegistered`) and sign-out turn the device off, and another number cannot sign it out; bad token or platform refused; only admin and owner read and change the setting, a bad value is 400 |
| `AppStartupIT` | Starts the whole app on PostgreSQL 18 and checks migrations and grants (6 tables visible to the app role) |

Total today: 132 Java tests that run anywhere, plus 180 `*IT` tests that need Docker or outside services (173 a database, 4 of those also RabbitMQ; 3 Gotenberg; 4 Keycloak), plus 128 web unit tests, 94 browser tests run at two screen sizes (section 12.3), 54 mobile tests (12.4) and 26 end-to-end tests against the whole system (12.5). All run in CI (`./gradlew build` runs the backend and `keycloak-otp` projects).

**Where the `*IT` tests get their database and RabbitMQ** (`src/test/java/in/amracare/support/`):

| Class | Gives |
|---|---|
| `DatabaseIT` | Base class. PostgreSQL from `AMRACARE_TEST_JDBC_URL` if set (must have `db-init.sql` applied, and be fresh, because tests insert fixed rows), otherwise one shared `postgres:18` container. Subclasses carry `@EnabledIf("in.amracare.support.DatabaseIT#available")`, so they are skipped where neither exists. |
| `RabbitIT` | Extends `DatabaseIT`. RabbitMQ from `AMRACARE_TEST_RABBIT_HOST` (5672, guest/guest) or a shared `rabbitmq:4-management` container; switches listeners and queue declaration on. Use `@EnabledIf("in.amracare.support.RabbitIT#available")`. |
| `TestData` | Fixed hospitals A and B with branches; `ensureSeeded()` inserts them once per database as the owner. |
| `TestTokens` | `@TestConfiguration` replacing Keycloak: bearer token `<user>.<role>` (e.g. `rita.reception`) for hospital A, branch A; a user named `two-…` (e.g. `two-ajay.admin`) has both of hospital A's branches (`FACILITY_A`, `FACILITY_A2`, "Second", DEV-025). Bearer tokens may not contain `:`. `<user>.patient` is a patient-app token with phone `+919800000002`, or, for a user `p` + ten digits (`p9800022001.patient`), that number. |

`src/test/resources/application.properties` turns RabbitMQ listeners and queue declaration off for every test; `RabbitIT` turns them back on.

Running the database tests without Docker:
```bash
# a fresh PostgreSQL on 5432 with a postgres superuser, then:
psql -h localhost -U postgres -f infra/db-init.sql
cd backend && AMRACARE_TEST_JDBC_URL=jdbc:postgresql://localhost:5432/amracare ./gradlew test
```

### 12.2 Database checks (`backend/src/test/sql/run_rls_check.sh`)

Runs against a real PostgreSQL with a superuser in `PGUSER` (and `PGHOST`, `PGPORT`, `PGPASSWORD`). It creates the roles, applies every migration in version order, seeds two hospitals (`rls_seed.sql`) and checks:
- each hospital sees only its own patients; no tenant set sees nothing; a cross-tenant insert is refused; the app cannot delete patients (`rls_check.sql`);
- later tenant tables (`notification_message`, `idempotency_key`, `number_series_config`) are isolated too (`tenant_tables_check.sql`);
- stock (DEV-034, in `run_rls_check.sh`): locations, items, packs and batches seen only by their hospital; no DELETE; a batch's MRP, an item's base unit and a pack's size cannot change; an item can be switched off;
- lab (DEV-033, in `run_rls_check.sh`): the five lab tables seen only by their hospital; no DELETE on any; no UPDATE of orders, results or reviews; a test's code and an ordered test's name cannot change; a test can be switched off;
- prescription PDFs and links (DEV-032, in `run_rls_check.sh`): seen only by their hospital; `app.rx_code` with a link's hash shows that link and its one PDF, another hash or none shows nothing; no UPDATE or DELETE; a link holder cannot add links;
- medicines and prescriptions (DEV-031, in `run_rls_check.sh`): all four tables seen only by their hospital; a drug can be switched off but not moved to another hospital or deleted; prescriptions, versions and items cannot be changed or deleted;
- encounters and note versions (DEV-030, in `run_rls_check.sh`): seen only by their hospital; a visit cannot be written for another hospital; the app role cannot UPDATE or DELETE either table (a signed note and the care time never change); an empty version is refused;
- vitals (DEV-029, in `run_rls_check.sh`): seen only by their hospital; a value cannot be changed, only the "entered in error" columns; the app role cannot delete a reading;
- waiting-room displays (DEV-028, in `run_rls_check.sh`): `queue_display` is seen by its hospital, by the exact link hash and by nothing else (another hospital, a wrong hash, no setting); the link cannot rename the display; the app role cannot delete one;
- the token queue (DEV-027, `queue_check.sql`): `queue_session` and `queue_token` are seen only by their hospital, a token number cannot be given twice in a session, the app role cannot delete a token, and another hospital cannot change the counter;
- the app inbox (DEV-026A, `app_message_check.sql`): `app_message` is seen by its hospital and by its own verified phone only, only that phone can mark it read, a phone can neither change a message's text nor add one; `notification_setting` is tenant-isolated; the app role cannot delete `patient_device` rows;
- doctor schedules and appointments (DEV-025, DEV-026, `schedule_check.sql`): `doctor`, `schedule_rule`, `schedule_exception`, `appointment`, `waitlist_entry` are seen only by their hospital, the app role cannot delete a timetable row or an appointment, and hospital B cannot add a doctor to hospital A;
- guardian access (DEV-023, `guardian_check.sql`): a child's record carrying the parent's phone is not read by that phone; a consented, identity-checked guardian link's phone reads exactly that child, its hospital and its link, and cannot change the link; an unconsented guardian link and a family link open nothing;
- the patient-app phone policies (DEV-022, `patient_phone_check.sql`): a verified number reads exactly its own records in both hospitals and both hospital rows, cannot update them, an empty number sees nothing, and it cannot insert;
- support access (DEV-048, in `run_rls_check.sh`): `support_grant` is seen by its hospital, by the exact code hash, by the engineer it is bound to, and by nothing else; another hospital sees none; more than 72 hours is refused; reason, scope, code, end and hospital cannot change; no DELETE; an engineer alone cannot change a grant;
- self-registration (DEV-024, in `run_rls_check.sh`): a QR link is found by its own code alone and by nothing else without a hospital; another hospital sees no links or requests; a code alone cannot stop a link; code and branch cannot change; ABHA number and address formats and the NONE status are enforced; every visit gets a care-context id by default; no DELETE;
- staff invitations (DEV-021, in `run_rls_check.sh`): an invitation is found by its own code alone and by nothing else without a hospital; another hospital sees none; more than 72 hours is refused; code, staff member and expiry cannot change; a code alone cannot spend one; a login cannot be turned off without a reason; no DELETE;
- onboarding (DEV-020, in `run_rls_check.sh`): a hospital is inserted only under its own id and its short name can neither change nor be shared; departments, staff records and signups are seen only by their hospital; a staff record carries only the seven hospital roles; signup limits are seen and written only for the mobile being checked; no DELETE on any;
- bulk exports (DEV-049, in `run_rls_check.sh`): `export_setting` and `data_export` are seen only by their hospital and with no hospital set by nothing; an export open more than 15 minutes or with a reason under 10 letters is refused; reason, alert mobile, expiry, reference, contact choice and asker cannot change; a download is recorded only with its rows and hash together; no DELETE on either;
- audit rows land in a monthly partition; at least 4 partitions exist; `UPDATE`, `DELETE` and `TRUNCATE` on the audit tables are refused for the app **and** the owner; the app cannot read a partition directly; nothing is visible without a tenant (`audit_check.sql`).

Prints `ok  ...` per group; exits non-zero with `FAIL: ...` on the first problem.

Without Docker, run it on a throwaway local PostgreSQL (16 works):
```bash
initdb -D /tmp/pg -A trust && pg_ctl -D /tmp/pg -o "-p 5499 -k /tmp" start
PGHOST=/tmp PGPORT=5499 PGUSER=postgres backend/src/test/sql/run_rls_check.sh
```

### 12.3 Web tests

**Unit tests** (`pnpm test`, Vitest with jsdom, files beside the code):

| File | Checks |
|---|---|
| `i18n.test.ts` | Every key has a word in en, mr and hi; mr and hi are in Devanagari (except the brand); the saved language defaults to English and ignores unknown values |
| `menu.test.ts` | Menu by permission (reception, doctor, admin with Reception for merging, Doctor schedules for readers and managers only, pharmacy, platform operations), order kept, unique paths, `screenFor` for allowed, refused and unknown paths |
| `branch.test.ts` | First branch by default, choice kept per user, a branch the user lost is ignored |
| `auth.test.ts` | `returnPath` never leaves the app (`https://…`, `//…`, `javascript:`, `/callback`); `displayName` |
| `api/client.test.ts` | Token header, `ApiProblem`, Idempotency-Key, `X-Facility-Id` |
| `appointments/appointments.test.ts` | India's time for offers, EC-14 wording (on time keeps the slot, late joins the walk-ins), waitlist order, placeholders, translated errors |
| `schedules/schedules.test.ts` | India's date at 01:30 IST, calendar days across month and year ends, weekday and date names in English and Marathi, "21:00–01:00 (next day)", form checks (times, same times, minutes 3–120, dates), translated errors |
| `reception/patients.test.ts` (DEV-023 part) | Age from birth date or age box (18 today is adult), who gets the guardian section (not unknown patients), the guardian sent with the registration (the mobile above used when empty), newborn mother as guardian only with consent and only when adult, capacity note, guardian mobile and identity tick checked, guardian errors translated |
| `reception/patients.test.ts` | Mobile number spellings, first missing field, EC-03 no phone, EC-04 unknown (only sex and age sent), EC-05 age only, EC-06 mother needed, allergies cleaned, relation only with a phone, edit round trip (identify starts with an empty name), when the duplicate check runs, translated error texts |

**Browser tests** (`pnpm build:e2e && pnpm e2e`, Playwright on Chromium, projects `desktop` and `phone` (Pixel 7)). The app is built with `.env.e2e`, whose login server `http://kc.test` does not exist: `e2e/fake-keycloak.ts` answers it inside the browser (discovery, authorize → `/callback`, token with a **real PKCE check**, logout) and answers `/api/me`. No Keycloak or backend needed.

| File | Checks |
|---|---|
| `e2e/login.spec.ts` | Sign-in page passes axe in en, mr and hi and keeps the language; reception logs in (authorize has `client_id`, `code`, S256, `ui_locales`, `redirect_uri`), sees Home, Reception, Billing only, opens Billing (heading focused, `aria-current`), Back works, no token in `localStorage`; branch kept after reload; a deep link survives login and a refused screen says so; Marathi login → Hindi in the app; sign out calls Keycloak logout with `id_token_hint` and clears the tab; 401 → "session ended"; 503 → Try again works; first Tab reaches the skip link; every control ≥ 44 px |
| `e2e/reception.spec.ts` (DEV-023 part) | EC-07: a child without a guardian flagged in search and on the record; linking the father (search, relation, consent, identity tick required) shows "Can use the app for them" and the exact request; the father's record shows "Guardian of this person"; no guardian tick for an adult who decides; registering a child shows the Guardian group, sends the guardian, consent recorded later, link ended with a reason; an adult marked as unable to decide needs a reason, then shows the tag and the warning. axe on the link form and the form with a guardian |
| `e2e/reception.spec.ts` | Against `e2e/fake-patients.ts` (an in-memory `/api/patients`): EC-01 family by phone, estimated age shown, `X-Facility-Id` sent, record opens with focus on its heading, search kept; EC-02 Marathi spelling warns (region, reasons), save refused until ticked, Open goes to the match; confirmed registration sends the right body and an Idempotency-Key; EC-03/05 no phone and age only; EC-04 unknown then identified; EC-06 newborn from the mother's record; Marathi form passes axe; admin merges and undoes (no Register button). axe on results, record, warning and merged pages |
| `e2e/devices.spec.ts` | DEV-046. The admin gets a code (name needed; request body), axe, removes a device (reason needed) and requires registered devices. A desk registers its browser (bad shape and wrong code refused; lower case with a space accepted), the credential is stored and sent as `X-Device`, axe. A registered browser told to wipe at its 30-second check deletes localStorage and its IndexedDB database, reports it and shows the removed notice. Required devices: an unregistered browser sees only the registration, axe |
| `e2e/offline.spec.ts` | DEV-043. With the network cut: register (name and age needed), a token, a bill of ₹370 with the device's numbers printed at once and a WhatsApp link, a detail correction; axe; nothing is sent and the stored work is not readable. Back online: four commands sent in order with the right bill, receipt, tax rates and changed field, and no labels. A refused command is listed and the rest go through. A supervisor settles a difference, axe. `src/offline/offline.test.ts` and `queue.test.ts` cover the bill maths, numbers, expiry and the encrypted queue |
| `e2e/dashboard.spec.ts` | DEV-044. The owner opens Dashboard: default last 30 days at the working branch; tiles with Indian money, change on the period before (up, down, same, nothing to compare), dues and advances; updated time and branch; the chart's text alternative; Money and OPD tables; the day-by-day table; axe. Last 7 days, All my branches, Choose dates (reversed dates refused), Refresh now; axe. Reception has no Dashboard. `src/reports/dashboard.test.ts`: periods from today in India, exact rupees and Indian grouping, change, minutes ago, bar heights |
| `e2e/privacy.spec.ts` | DEV-045. The desk: notice not given, her language chosen, offers unticked, print, axe, consent recorded, service messages withdrawn, an erasure request by a named guardian. The Privacy screen: overdue flagged, the app's identity check carried over, no answer without an identity check or a 10-letter response, the summary opened, axe; settings with a normalised mobile; the notice blocked while `{…}` remain, then published in three languages, axe. Reception has no Privacy screen. `src/privacy/privacy.test.ts`: due wording, placeholders, mobile numbers. Mobile `src/screens/privacy.test.tsx`: the notice, stopping messages, a request with its due date |
| `e2e/booking-links.spec.ts` | DEV-047. Settings → Booking links: name needed, the link shown once and copied, axe, last opened, stopped |
| `e2e/support.spec.ts` | DEV-048. Owner: what support looked at last time (with the words searched), the problem needed, an 8-hour PATIENTS grant, the code shown once, no second grant while one is open, axe, ended. Support: a wrong code, the right one typed loosely, the read-only views, no patient lookup under SYSTEM, axe, message failures, and "approval has ended" once the owner ends it |
| `e2e/export.spec.ts` | DEV-049. Owner: no export form before the alert mobile; name and mobile checked; saved in Marathi; the reason needed; one branch with mobiles; the ready panel names the alerted digits; axe; the file downloaded with its name and watermark; the list shows it downloaded. An admin sees no export panel |
| `e2e/signup.spec.ts` | DEV-020. From the sign-in card to /signup; every field needed; the short name suggested; axe; a taken short name; the request; the code page with the mobile's end; passwords must match; a wrong code; done with the login name and Sign in; axe. The page in Marathi, axe |
| `e2e/setup.spec.ts` | DEV-020. The owner's Set up: progress, short name, hospital saved, the branch without an address open, bad GSTIN, saved, progress; a new branch (prefix in use, then SAI2, "after signing in again"); a department; the starter prices; axe; Open goes to Schedules |
| `e2e/staff.spec.ts` | DEV-021. The owner: no Turn off for yourself; the invitation's checks; "They will sign in as"; the owner role offered; axe; the request; invited with the link's end; Edit (billing, a second branch, the version); Turn off (reason needed); turned off, Turn on offered; the history; axe. An admin: no owner or admin roles, no Turn off for an owner |
| `e2e/selfreg.spec.ts` | DEV-024. The name needed; the request; the QR shown once as an SVG image with its address and the Marathi poster; axe; printing called once; registrations counted; stopping a link |
| `e2e/accounts.spec.ts` | DEV-042. The desk takes a ₹1,000 advance (axe) and pays a new ₹300 bill with "Use balance". A discount after posting needs a reason and shows as waiting with no Approve for the asker. The owner approves a waiting credit note from Waiting for approval (axe) and the bill shows credit notes, net and the patient's balance. The admin (finder without Bill buttons): a ₹300 cash refund with voucher printed; a bank transfer with a bad account refused, then asked (request body checked, money held); approves the owner's request and marks it sent with a UTR (axe); changes the cash limit |
| `e2e/payments.spec.ts` | DEV-041. The desk takes ₹100 cash from ₹500 ("Give back ₹400.00", receipt), a card (approval number needed; request body), then UPI: waiting, nothing else to take, axe, "Check payment" says still waiting, the pretend gateway pays and the screen finds it by itself, receipt printed. A credit note used; UPI stopped (reason needed) and shown Stopped; the pretend gateway's Mark paid. The admin cannot take payments, cancels a paid bill, gives back ₹200 (₹250 refused) and a credit note's ₹30, axe |
| `e2e/billing.spec.ts` | DEV-040. The billing desk finds Sunita, starts a bill, adds the consultation and 7 copies less ₹0.53 ("This line: ₹69.47"; request body), sees the 18% row (58.87 / 5.30 / 5.30 / 69.47) and "Total ₹369.47 · Round off ₹-0.47 · Payable ₹369.00", adds a medicine at 12% (4 summary rows), axe, takes the consultation off, finalises ("Bill B/…", Final, no more add or remove), prints, and sees it under Recent bills. The admin adds a charge (request body; listed with code, kind, price and tax; axe) and cancels a final bill (a reason is needed) |
| `e2e/pharmacy.spec.ts` (DEV-039 part) | No alerts and nothing to order at first; a level with order-up-to equal to it refused, then 100 / 300 in boxes saved (request body); the alert "0 capsule(s) left (level 100)"; the supplier's group with "order 3 Box … last ₹500.00 a Box"; the WhatsApp link to 919822000000 with the message; axe; Place a purchase order (request body) → "Purchase order PO/… placed" |
| `e2e/pharmacy.spec.ts` (DEV-038 part) | The pharmacist finds DSP/26-27/000009, 5 refused on the screen as not sealed, 20 taken back (request body) with "Credit note CN/26-27/000001: ₹140.00." and Print the credit note; then a blind count of the main store (no Expected column), 48 entered, finished, waiting with 50 / 48 / −2 and no Approve; axe. The admin approves a submitted count (request body) and sets the return window to 3 days; axe |
| `e2e/pharmacy.spec.ts` (DEV-037 part) | The pharmacist sees the change alert, adds a batch and 30 capsules, opens the prescription (change note, counter chosen first, then the main store), line "1 capsule · three times a day · 5 days" with 15 to give and the batch with "3 Strip", gives (request body) and sees "DSP/… given: ₹105.00" with batch and expiry; prints the H1 register; asks for a write-off (listed as waiting, no Approve); recalls the batch ("Recalled. 15 units moved to quarantine.", nothing left here); axe. The admin (`STOCK_APPROVE`) has no dispensing desk and approves a write-off (request body); axe |
| `e2e/pharmacy.spec.ts` (DEV-035 part) | A supplier with a bad GSTIN refused, then added (GSTIN upper-cased, request body); a GRN line found by search with the box chosen and the item's GST filled in; 3 boxes + 1 free at ₹500, 10% off, 12% → "Line amount ₹1512.00", "Lines add up to ₹1512.00"; a line without a batch refused; received (request body) with "4 labels to print", listed under Recent goods receipts; Print labels opens the labels page; the same invoice again refused; axe on the form |
| `e2e/pharmacy.spec.ts` (DEV-036 part) | Opening stock of 146 (request body), shown as 1 box + 4 strips + 6; taking out 200 refused with the shortage message, 46 taken; a correction needs a reason (−3 → 9 strips + 7); a move of 20 to the counter (request body) shows there; the pending emergency issue listed; axe on the stock list |
| `e2e/pharmacy.spec.ts` | DEV-034, against `e2e/fake-stock.ts`: the pharmacist's calculator (1 box = 100; 146 = 1 box + 4 strips + 6), a bad MRP refused on the screen, a batch added (request body), 13 capsules priced ₹92.95 with the batch, a new pack listed; the admin makes items for all medicines, a syrup is whole bottles only, adds a consumable, adds a ward location and switches the store off |
| `e2e/lab.spec.ts` | DEV-033, against `e2e/fake-lab.ts`: the doctor orders CBC and NS1 (urgent, note; request body), cancels one with a reason, opens and reviews an abnormal result from Results to review; the lab desk (reception) sees two waiting tests urgent first, a missing file is refused on the screen, a PDF upload with summary and abnormal (multipart, upload id, parameters) removes it from the list; the admin adds the starter list, adds a test, switches one off, and sees no upload list |
| `e2e/rx.spec.ts` | DEV-032: the automatic send listed ("version 1 · मराठी · not sent: no app… · automatically"), the PDF in English opens in a new tab with the token sent, send again shows the message and a second row. DEV-031, against `e2e/fake-rx.ts`: the doctor writes a prescription, the allergy stop shows with the weight used, signing refused until a reason is given, a second medicine, signed table with "Overridden" and dose lines, a change needs a reason and becomes "Signed, changed" with two versions (request bodies checked); EC-20 duplicate warning, removed, "No safety problems found", draft; the pharmacist's Medicines screen: starter list, add (half child range refused), switch off and show switched-off |
| `e2e/notes.spec.ts` | DEV-030, against `e2e/fake-notes.ts` (with the clinical and schedules fakes): Start consultation, draft, sign (read-only, signing time), amend without a reason refused, with one "Signed, amended" and three versions; request bodies carry base versions 0, 1, 2; a past visit opens read-only. EC-21: "Notes to sign (1)" lists yesterday's draft, the late-reason hint shows, signing with a reason empties the list |
| `e2e/triage.spec.ts` | DEV-029, against `e2e/fake-clinical.ts`: the nurse's menu; triage shows age and sex (months for a baby, "about"), flag chips; half a blood pressure refused on the screen; 102 °F sent as 38.9 °C with the token; the new flags at once; entered in error with a reason. The doctor's desk: allergies, no vitals yet, earlier readings, "Needs attention" for a very low SpO₂, record vitals, Call next with the queue version. axe on the form and the desk |
| `e2e/display.spec.ts` | DEV-028 TV page with no sign-in (no Authorization header sent): Marathi board, numbers, "+6 more", late note, server clock; Start display, then a new call flashes the card and is spoken in Marathi (speech stand-in); a stopped link explains itself; axe |
| `e2e/queue.spec.ts` | DEV-027, against `e2e/fake-queue.ts` (with the schedules and patients fakes): an emergency token goes first (request body), call next, undo, "Patient not here" puts back, remove needs a reason; call by number (bad number refused), restart numbering (used number refused, then 100), doctor late (banner, request); another desk's change arrives through the event stream; a stale press shows the refusal; Marathi page passes axe; after a branch switch the first request carries the new branch. axe on the token form and the More section |
| `e2e/settings.spec.ts` (DEV-028 part) | create a display link (name required, language, request body), the link shown once with Copy link, "Not opened yet", Stop this link with confirmation; axe |
| `e2e/appointments.spec.ts` | Against `e2e/fake-appointments.ts` (with the schedules and patients fakes): book 10:10 by phone (patient required, request body), patient arrived on time; delete needs a reason, unticked message, the slot frees, the deleted list shows the reason; EC-15 a held slot "Offered to … until …", the waitlist offer accepted, a patient added to a full session; Hindi page passes axe. axe on the booking form, the session, the waitlist |
| `e2e/schedules.spec.ts` | Against `e2e/fake-schedules.ts`: reception sees the day's three sessions (on leave with reason, night clinic "(next day)" with 24 slots), no change buttons, Show slots lists 18, Next day asks for one day with `X-Facility-Id`; an admin cancels a session (reason required, request body), adds a doctor, opens a doctor (focus on the heading), adds leave ("Sessions affected: 2") and a weekly night session (times sent as `HH:mm:00`); Marathi page passes axe. axe on the day, the doctor page |
| `e2e/pwa.spec.ts` | In a normal (not private) Chromium profile: the service worker controls the page, `Page.getAppManifest` has no errors, **`Page.getInstallabilityErrors` is empty** (Chrome's own install check), icons 192 / 512 / maskable load; offline reload still opens the sign-in page with the offline notice; no `/api/` answer in any cache |
| `e2e/a11y.ts` | `expectAccessible(page)`: axe-core with tags wcag2a, wcag2aa, wcag21a, wcag21aa, wcag22aa, best-practice. Any violation fails. |

**Lighthouse** (`pnpm lighthouse`, needs `pnpm build:e2e` first and Chrome): sign-in page, desktop preset. Fails below accessibility 0.95 or best practices 0.9; warns below performance 0.8. Today all three score 1.0. Lighthouse 12 removed the PWA category, which is why installability is checked by `pwa.spec.ts` instead.

On this build machine Playwright cannot download browsers; use the ones present: `PLAYWRIGHT_BROWSERS_PATH=/opt/pw-browsers pnpm e2e` and `CHROME_PATH=/usr/bin/google-chrome pnpm lighthouse`. Playwright stays at 1.63.0 to match those browsers (Chromium 1243); update both together.

### 12.4 Mobile tests

`pnpm test` in `mobile/` (jest-expo, React Native Testing Library; tests beside the code):

| File | Checks |
|---|---|
| `src/i18n.test.ts` | Every key in en, mr and hi; mr and hi in Devanagari; phone language used when it is ours |
| `src/auth.test.ts` | Sign in sends PKCE, the patient client, the app's redirect, `offline_access` and `ui_locales`, and stores only the refresh token; cancelled and failed logins store nothing; restore: nothing saved, renewal with rotation, refused token deleted, no network keeps it; one renewal for concurrent calls near expiry; refused renewal signs out; sign out revokes, and still signs out when Keycloak is unreachable |
| `src/profiles.test.ts` | Only profile opens directly; several → picker; remembered per account; a gone profile is ignored; order; Indian number format; "hospital · number" line |
| `src/session.test.tsx` | Whole session with login and API stubbed: saved login → home; several people → picker → choice kept; 401 → signed out with a reason; offline → retry; chosen language goes to Keycloak and is kept |
| `src/screens/screens.test.tsx` | Screens by role and label (what screen readers announce): sign-in button and language radios, notices as alerts, progress, all-Marathi screen; picker order and labels, nameless profile, EC-01 family records with hospital and number; EC-07 "You are the guardian"; home greeting, number, tiles, switch person only with several, sign out; offline retry |
| `src/api/client.test.ts` | API address and token, `ApiProblem`, Idempotency-Key |

Not covered yet: running the app on an emulator end to end (Maestro, against staging in DEV-017).

### 12.5 Synthetic data and the CI test environment (DEV-017)

**Generator** (module `devdata`, package `in.amracare.devdata`, off unless `amracare.seed.enabled=true`):

| Class | What it does |
|---|---|
| `SyntheticPeople` | `generate(count, seed, today)`: the same people for the same seed; a bigger count only adds people at the end. Families: single adult 45%, couple 20%, parents with 1–3 children 30% (children share a parent's phone), elders without a phone 5%; 1% "Unknown male/female, about NN" emergency patients without name or phone. Communities (`NamePools`): Marathi 60%, Hindi-speaking 20%, Muslim 20%; 30% of names written in Devanagari; preferred language `mr` / `hi`; allergies at real-world rates (penicillin 4%, NSAIDs 2%…). Phones are made-up `+91 70000 xxxxx` numbers, unique per family. |
| `NamePools` | Common given names and surnames of the three communities, each in English letters and Devanagari |
| `DemoHospital` | Fixed ids: tenant `0193b7a0-0000-7000-8000-0000000d0001` "Shree Sai Hospital (demo)", branches "Main hospital, Rajapeth" (`…0d00f1`, 60 beds) and "Badnera clinic" (`…0d00f2`); series `mrn` / `mrn-temp` with prefixes `SSH1` / `TMP1` at the main branch and `SSH2` / `TMP2` at Badnera (`SERIES`), `LOCALITIES` (Amravati areas and villages); staff roles and their phones `+917000100001…8` (the 8th, `demo.platform-ops`, is an AmraCare support engineer: DEV-048) |
| `Seeder` | `seed()`: refuses unless WhatsApp and SMS are `fake`; the tenant row as the owner role (Flyway credentials; the app role may not insert tenants), branches, MRN series (kept if it exists), then patients in batches of 500 with real MRNs from `NumberSeries` (adds only what is missing, so it can be run again); Keycloak (if `amracare.seed.keycloak.url`): `demo.<role>` for reception, doctor, nurse, pharmacist, billing, admin, owner (both branches, password `amracare.seed.staff-password`) and `patient.<number>` patient-app logins for 5 adults whose number nobody else shares; optional JSON export (`amracare.seed.export-path`) of every person and the logins |
| `SeedRunner` | With `amracare.seed.run=true`: seeds, then exits (0 or 1). Locally: `./gradlew bootRun --args='--amracare.seed.run=true --server.port=0'` |
| `KeycloakAdmin` | Admin REST: master-realm token (`admin-cli`), find-or-create user with attributes, password and realm role |

Since DEV-031 the seed adds the starter medicine list (41 medicines) once, since DEV-033 the starter lab test list (32 tests), since DEV-034 one stock item per medicine and a store and a dispensing counter at each branch, and since DEV-035 two made-up suppliers (Amravati Medical Agencies with a GSTIN, Vidarbha Pharma Distributors). Since DEV-026 the seed books every third slot of the open sessions in the next three days for adult patients with a phone (no messages sent; skipped when any appointment exists). Since DEV-025 the seed adds five demo doctors with a weekly timetable at both branches (`DemoHospital.DOCTORS`: general medicine, paediatrics, gynaecology, orthopaedics and a night clinic 21:00–01:00) and three days of leave for Dr. Sneha Kale starting a week after the seed day; skipped when the hospital already has doctors. Since DEV-023 the seed also gives every child with a phone a guardian link (relation by the parent's sex, consent `SIGNED_FORM`, identity checked) to the adult who owns that number, in plain SQL that is safe to run again and works on older seeded databases. Since DEV-022 the seed writes the patient columns too: sex, birth date (for about one adult in seven only the age, stored as an estimated 1 January), phone relation (the first adult on a number `SELF`, other adults `SPOUSE`, children `PARENT`), preferred language, locality (by family) and the unknown flag (unknown patients get `TMP1` numbers). All seeded patients are registered at the main branch.

Tests: `SyntheticPeopleTest` (counts, same output for the same seed, valid phones, families never share across, minors always share an adult's phone, mix of communities, scripts, unknown patients, elders, allergies, made-up block only), `SeederIT` (300 patients, branches, unique MRNs starting `SSH1/…/000001`, Devanagari names, a second run adds nothing, another hospital sees none of them; refuses with real messaging).

**Test-only endpoint**: `notification.TestMessagesController`, `GET /api/test/messages?to=+91…` with header `X-Internal-Secret` → what the fake WhatsApp, SMS and (DEV-026A) push gateways were asked to send to that number, newest first (`channel` `whatsapp`, `sms` or `push`, `template`, `params`, `text`; a push's text is "title: body"). Exists only when `amracare.test-endpoints.enabled=true` (profile `ci`); answers 404 without the right secret.

**Environment** (`infra/ci-env`): `compose.yaml` runs the four images being tested (`IMAGE_REGISTRY`/`IMAGE_TAG`, default `localhost/…:ci`) with RabbitMQ 4.4.2 and Gotenberg 8.40.0 behind Traefik with the **same route labels and `traefik-dynamic.yml.j2` rules as production**, Keycloak in production mode with the realm from `make-realm.py`, the backend with profiles `prod,ci`, and throw-away secrets. Differences from the servers: one Docker network instead of WireGuard, Traefik's own certificate, backend ports 18080/18081 on 127.0.0.1 for the tests. `run.sh`: `hosts` (adds `app.`, `api.`, `login.<DOMAIN>` → 127.0.0.1 to `/etc/hosts`), `up`, `seed` (one-off backend container with `AMRACARE_SEED_RUN=true`, then checks 5,000 patients), `check` (`infra/scripts/smoke-test.sh` exactly as for the servers), `test`, `logs`, `down`, `all`. `DOMAIN` defaults to `amracare.in`, so the web image tested is the very one published.

**End-to-end tests** (`qa/e2e`, Playwright 1.63, own `package.json`; written from the requirements, independent of the code under test):

| File | Checks |
|---|---|
| `tests/staff.spec.ts` | Reception signs in through the real Keycloak (password, then the WhatsApp code read from `/api/test/messages`), sees Home, Reception, Billing, both seeded branches and its name; `/api/me` with the real token returns the demo hospital, role and branch names; sign out ends the Keycloak session (password asked again). Doctor sees Home and OPD only. Owner sees Reports, Audit log, Staff & roles. A wrong password never reaches the code step. A deep link (`/pharmacy`) survives the login. |
| `tests/patient.spec.ts` | The patient app's login over HTTP exactly as `mobile/src/auth.ts` does it (PKCE, `in.amracare.patient:/callback`, `offline_access`, `ui_locales`): mobile number, WhatsApp code, 302 to the app with the state, code exchange, `/api/patient/me` (phone; every seeded record on the number as a profile with the demo hospital and an `SSH1` number, adults as `SELF`, children as `GUARDIAN` through the seed's links, DEV-022/023), DEV-026A with the real token: registers a push token (204), reads Messages (`messages`, `unread`), marks all read (unread 0), signs the phone out (204), and is refused at `/api/settings/notifications` (401); a patient token refused at `/api/me`, refresh works, revoke ends it. A request without a code challenge is refused. |
| `tests/reception.spec.ts` | DEV-022 and DEV-023 with the real backend and database: the seed's largest family found by its mobile (EC-01); a Marathi name registered, found again typed in English letters, and a misspelt second registration warned and refused (EC-02, with EC-05 age only); an unknown emergency patient gets a `TMP` number (EC-04); a child registered with her mother present, consent and identity check, shows "Can use the app for them" and no warning (EC-07). The tests share one sign-in (`describe` serial, `beforeAll`), because each number gets at most 5 login codes an hour and `staff.spec.ts` signs in as reception too. Staff sign-ins of the same user are serialised across workers with a lock directory (`env.ts` → `withPhoneLock`), so two logins never read each other's code |
| `tests/appointments.spec.ts` | DEV-026 with the real backend: the owner first sets Settings → Messages to patients to "WhatsApp, else SMS" (DEV-026A; the default sends nothing to patients without the app; skipped if a re-run on the same stack set it already) and signs out; the doctor's login (so reception stays under its 5 login codes an hour) books a demo patient (not a patient-app login) by phone into Dr. Anjali Deshmukh's Monday session a week or more ahead, the booked WhatsApp arrives at the fake gateway; deleting with a reason removes it from the list, shows it under deleted appointments, and sends the cancelled message. `env.ts` `codes()` now reads only login-code messages; `messagesTo()` lists all |
| `tests/staff.spec.ts` (DEV-034 part) | The pharmacist opens Amoxicillin 500 mg capsule from the seeded item master: 146 capsules = 1 box + 4 strips + 6, 3 boxes = 300 |
| `tests/staff.spec.ts` (DEV-040 part) | Reception bills a seeded patient on the real backend: consultation and 7 copies, the 18% row 59.32 / 5.34 / 5.34 / 70.00, payable ₹370.00, finalised with a number from the real series |
| `tests/devices.spec.ts` | DEV-046 on the real stack: the admin gets a code, registers this browser with it, removes it, and within a minute the browser is wiped and signed out |
| `tests/offline.spec.ts` | DEV-043 on the real stack: the admin gives a code, reception registers its browser, goes offline, registers a patient and makes a cash bill with the counter's own number, and on reconnecting both sync and the patient is found on the server |
| `tests/staff.spec.ts` (DEV-044 test) | The owner opens Dashboard on the real stack, last 7 days at both branches, Refresh now ("Updated just now"), six tiles, at least the 5000 seeded patients as new patients, the day-by-day table |
| `tests/privacy.spec.ts` | DEV-045, the request workflow demo: the admin sets the privacy contact and publishes the notice; reception gives it to a seeded patient, records consent, withdraws messages and records an access request due in 90 days; the admin cannot answer without an identity check, then does |
| `tests/patient-web.spec.ts` | DEV-047 done-when: the owner makes a booking link in Settings; an emulated basic Android phone with JavaScript off over slowed 3G books (each page under 6 s and 16 KB, strict CSP), with the code from the fake WhatsApp; the desk sees source WEB; the doctor gives a token; its message's link opens the status page with the number and never the name |
| `tests/owner-security.spec.ts` | One owner sign-in for both. DEV-048 done-when (EC-68): the owner gives a 1-hour code in Settings; `demo.platform-ops` enters it on the Platform operations screen and opens the views; the owner sees who is looking and each view in the hospital's log, ends the access, and support's next view is refused. DEV-049 done-when (EC-69): the owner sets the alert mobile, asks for an export with a reason; the alert reaches that mobile's (fake) WhatsApp naming the reference; the downloaded file carries the hospital, the reason and the reference on top and `<ref>-<n>` on every row; it is listed with its row count |
| `tests/onboarding.spec.ts` | DEV-020 done-when: a clinic signs up on /signup with the code from its fake WhatsApp, the welcome names the login, the owner signs in through the real Keycloak (service account made the login), and Set up goes 0 → 6 of 6 (hospital and branch details, a department, starter prices, a doctor in the department with a weekly OPD, messages by SMS): "Ready to see patients" in well under 30 minutes |
| `tests/staff-management.spec.ts` | DEV-021 done-when: a clinic made through the signup API; its owner invites a receptionist on Staff & roles; her link opened with JavaScript off, password chosen; she signs in through the real Keycloak and sees Reception; the owner adds billing and turns her off; Keycloak says her account is disabled; the history shows every step and who did it |
| `tests/self-registration.spec.ts` | DEV-024 done-when: a clinic made through the signup API (the demo logins' sign-in codes are near their hourly limit); its owner chooses WhatsApp-then-SMS messages and makes a QR in Settings; a Galaxy S5 with JavaScript off over 3G opens the form, gives an ABHA address, confirms with the code from its fake WhatsApp, and is registered in under 2 minutes; the number also reaches the mobile; the record is SELF_QR with the ABHA address, SELF_DECLARED |
| `tests/staff.spec.ts` (DEV-042 part) | On the real stack reception opens the patient's account, takes a ₹500 advance (a real receipt number) and sees the balance rise by ₹500 |
| `tests/staff.spec.ts` (DEV-041 part) | On the real stack (pretend gateway) reception takes ₹70 cash from ₹100 (change ₹30, a receipt number from the real series) and ₹300 by UPI, marked paid at the pretend gateway and found by the screen: due ₹0.00 |
| `tests/staff.spec.ts` (DEV-039 part) | On the real backend a high reorder level puts Amoxicillin on the alerts and on the reorder list under the seeded supplier of its goods receipt, with a WhatsApp link to that supplier's mobile |
| `tests/staff.spec.ts` (DEV-038 part) | The pharmacist counts the dispensing counter on the real backend (zeros), finishes, sees it waiting for approval and cancels it |
| `tests/staff.spec.ts` (DEV-037 part) | The pharmacist's dispensing desk is shown and the Schedule H1 register page opens from the real backend |
| `tests/staff.spec.ts` (DEV-035 part) | The pharmacist receives 1 box + 1 free box of Amoxicillin into the same batch from the seeded supplier (₹400 + 5% GST = ₹420.00), sees 3 boxes under Stock here, and the labels page has 2 labels with "Batch … · Exp 12/2030" |
| `tests/staff.spec.ts` (DEV-036 part) | The pharmacist adds a batch and 146 capsules of opening stock on the real backend, sees 1 box + 4 strips + 6 under Stock here, is refused 147, takes out 46 and sees 100 left |
| `tests/queue.spec.ts` | DEV-027 with the real backend: the admin adds a new doctor and a one-off session covering the current time (API, with the admin's token) and signs out; the doctor opens OPD queue, gives two demo patients tokens, calls the first; another desk calls the next through the API and the screen shows it within 10 s (server-sent events through Traefik); "Patient not here" puts the patient back in line, and Back undoes to the first patient. DEV-028: the admin also creates a display link; a fresh browser with no sign-in shows token 1 with the doctor and 2 next, and no patient names. DEV-029: on OPD / Doctor the doctor records 102 °F, SpO₂ 88 and pulse 80: the table shows 38.9 °C (102.0 °F) High, SpO₂ Very low, Pulse Normal. DEV-030: Start consultation, draft, sign (read-only), Amend note without a reason refused, with one "Signed, amended" and three versions, the first signed text kept. DEV-031: from the seeded medicine list, Paracetamol 650 mg 2 tablets QID is stopped (5200 mg a day, highest 4000), 1 tablet TDS signs, a change to 3 days with a reason becomes "Signed, changed". DEV-032: version 2 shows as sent automatically, and Print or save PDF returns a real PDF from Gotenberg (more than 10 kB, starts with %PDF-). DEV-033: the doctor orders a CBC (waiting for result), a PDF result is uploaded through Traefik as multipart, and after a reload it is in Results to review with its summary and is marked reviewed. `env.ts` `staffToken()` reads the signed-in user's token |
| `tests/schedules.spec.ts` | DEV-025 with the real backend and database: reception sees the demo timetable on next Monday (10:00–13:00 with 18 slots, the night clinic "(next day)") and Dr. Sneha Kale on leave on the seeded days; an admin adds a day's leave for Dr. Rahul Wankhade ("Sessions affected: 1") and the session shows on leave without slots at once |
| `tests/seed.spec.ts` | The export: 5,000 people, 2 branches, the 7 staff logins, families sharing phones, minors, unknown patients, Devanagari names, made-up numbers only |

Run locally: build the images (`PUSH=0 infra/scripts/build-images.sh localhost ci amracare.in` after `./gradlew bootJar :keycloak-otp:jar`), `cd qa/e2e && pnpm install`, then `infra/ci-env/run.sh all` (uses sudo once for `/etc/hosts`). Behind a proxy, unset `HTTPS_PROXY` for the browser.

---

## 13. CI pipeline

`.github/workflows/ci.yml`, on every push to `main` and every pull request. `main` should be protected so these must pass before merging.

| Job | Runs | Fails when |
|---|---|---|
| `backend` | Java 25 (Temurin), `./gradlew build`: the backend and the `keycloak-otp` extension, all their tests; then checks `api/openapi.json` is unchanged | Compile error, test failure, module boundary broken, app does not start, API description not committed |
| `web` | Node 22, pnpm 10: install (frozen lockfile), `pnpm generate:api` + check unchanged, `pnpm test`, `pnpm build`, `pnpm audit --audit-level=critical`, then `playwright install --with-deps chromium`, `pnpm build:e2e && pnpm e2e`, `pnpm lighthouse` | Generated client out of date, test or type error, a critical vulnerability, a browser test (including any axe accessibility problem or Chrome installability error), or Lighthouse accessibility < 0.95 / best practices < 0.9 |
| `api-contract` | Go 1.24, oasdiff 1.45.0: self-test (a removed field must be caught), then `scripts/api-breaking-check.sh` for `api/openapi.json` and `api/openapi-patient.json` against the base branch or previous commit | A breaking API change without approval |
| `infra` | Python 3.13: `scripts/infra/check-vault.sh`, `scripts/infra/check-secret-list.sh`, realm generator tests, shellcheck, `ansible-lint` (production profile), playbook syntax for both inventories, `render-check.yml` for both inventories (production with the `vault.example.yml` values, since CI never has the vault password) then `docker compose config`, `promtool check rules`, `amtool check-config` | An unencrypted production vault, a secret the roles use that `new-secrets.sh` does not write, a lint or syntax error, a template that does not render, or an invalid compose, alert or Alertmanager file |
| `mobile` | Node 22, pnpm 10 in `mobile/`: install, `pnpm generate:api` + check unchanged, `pnpm typecheck`, `pnpm test`, `pnpm bundle` (Android and iOS JavaScript bundles), `expo install --check`, `pnpm audit --audit-level=critical` | Generated client out of date, type or test error, a bundle does not build, a library version Expo 58 does not expect, or a critical vulnerability |
| `database` | PostgreSQL 18 service, `run_rls_check.sh` | Any tenant isolation or audit check fails |
| `dependencies` | Pull requests only: `dependency-review-action`, `fail-on-severity: critical` | A new dependency with a critical vulnerability |

**`images.yml`, "Images and end-to-end"** (DEV-016/017): on every push to main, every pull request and by hand (20-minute limit; the target is under 15): jars → the four images, built but not pushed → `infra/ci-env/run.sh` up, seed, smoke, end-to-end (12.5) → only on main and only if everything passed, `infra/scripts/push-images.sh` publishes `ghcr.io/gauravattal/amracare-*:<sha>` and `:main`. So a server can only deploy images that passed the end-to-end tests. Repository variable `AMRACARE_DOMAIN` sets the addresses (default `amracare.in`). On failure the Playwright report, traces and container logs are uploaded as `e2e-reports`.

**`infra-test.yml`** (DEV-016): the fresh-server test of section 11a.8; about 25 minutes.

**`mobile-native.yml`** (separate workflow, DEV-015): native builds of the patient app.

| Job | Runs when | Does |
|---|---|---|
| `android` | Push to `main` touching `mobile/**`, `api/openapi-patient.json` or the workflow; Mondays 02:17 UTC; by hand | JDK 17, `expo prebuild --platform android`, `./gradlew assembleRelease` (arm64-v8a and x86_64, debug-signed); uploads the APK as `amracare-patient-android` (14 days) |
| `ios` | 1st of each month and by hand only. One build takes about 30 minutes (24 of them `xcodebuild`), which GitHub bills as about 300 minutes for a private repository (macOS at 10x). Mac runners can queue for a long time when GitHub is short of them; a job not picked up in time shows as cancelled, so just run it again | `macos-26` (Xcode 26 / Swift 6.2: Expo 58's Swift packages do not build with the Swift 6.1 of `macos-15`), `expo prebuild --platform ios` (CocoaPods), `xcodebuild` Release for the simulator without signing; uploads `amracare-patient-ios-simulator` |

Run it by hand: GitHub → Actions → Mobile native builds → Run workflow (tick or untick iOS), or `gh workflow run mobile-native.yml`.

Test reports are uploaded as an artifact when the backend job fails. The rendered sample PDFs and page images are uploaded on every run as `document-samples`. The Playwright report, failure screenshots and traces, and the Lighthouse report are uploaded as `web-browser-reports`.

---

## 14. Coding rules

1. **Tenant first.** Every tenant table has `tenant_id`, `FORCE ROW LEVEL SECURITY` and the `tenant_isolation` policy. The tenant comes from the token, never from a request body or URL.
2. **Permissions in one place.** `Access.require(user, Permission.X, facilityId)` at the start of every service method that acts for a user, with the branch from `WorkingBranch.current(user)` for staff requests. No `if (role == ...)` elsewhere.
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
13. **API contract**: after changing an `/api` endpoint, commit the regenerated `api/openapi.json` and `web/src/api/generated`; never remove or rename a field the apps use without an approved breaking change (9e).
14. **Commits**: one task per commit where possible, message starts with the task id (`DEV-009: ...`). Update `README.md` status and this handbook in the same commit.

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

(Since DEV-022 patients are registered only through `PatientRegistry`; the example above shows the shape of any service method.)

### 15.3 A new permission or role

1. Add it to `Permission` / `Role` and give it to the right roles.
2. Add allowed **and** denied rows to `AccessTest`.
3. For a new role: add it to `realm.roles` in `amracare-realm.json`.
4. Update the matrix in 8.3 (it is generated from `Role.java`; regenerate rather than hand-edit).

### 15.4 A saving endpoint

Mark it `@Idempotent`, call `Access.require` first, do the work in one `@Transactional` service method, audit it, and publish any event in the same transaction. Give it an `operationId` (`@Operation`), use records with `@NotNull` on required fields, then regenerate `api/openapi.json` and the web client (9e).

### 15.5 A new event or consumer

Follow 9a: a record implementing `IntegrationEvent`, `@Externalized` if RabbitMQ consumers need it, a `ConsumerQueue` bean and a `@RabbitListener` that starts with `Inbox.firstTime`. List real events and consumers in 9a.

### 15.6 A new setting or environment variable

Add it to `application.yaml` (shared) or the profile file; for `prod`, read it from `${AMRACARE_...}` with no default and add it to table 6.2.

### 15.7 A new module

Create `in/amracare/<name>/package-info.java` with `@org.springframework.modulith.ApplicationModule`, add it to table 4.2, and keep `ModuleStructureTest` green.

### 15.8 A new staff web screen

Reception (`web/src/reception/`) is the model: rules in a plain `.ts` file with unit tests, the screen in a `.tsx`, an in-memory fake of its endpoints in `web/e2e/`.

1. If it needs a new menu item, add it to `MENU` in `web/src/menu.ts` with the permissions that open it, and to the table in 10.2; add a `menu.test.ts` case.
2. Put every word in `web/src/i18n.ts` in English, Marathi and Hindi.
3. Call the API only through the generated client (`src/api/generated`), never `fetch` directly, so the token, branch and Idempotency-Key are always sent.
4. Use the CSS variables and classes of 10.3; keep controls ≥ 44 px and give each screen one `h1`.
5. Add a browser test in `web/e2e/` that opens the screen and calls `expectAccessible`; extend `fake-keycloak.ts` or add a `page.route` for the new endpoints.

### 15.9 A patient-app endpoint or screen

1. Put the endpoint under `/api/patient/**` and read the caller with `PatientClaims.toPatient(...)` (never `TokenClaims`). A patient may only see records of the profiles in their `/api/patient/me` list: check on the server that the record id is in `PatientRecords.forVerifiedPhone(phone)`. `/api/patient/**` ignores `Idempotency-Key` (no hospital to keep keys under), so make each such POST safe to repeat (DEV-026A: register is an upsert, mark read is idempotent). To tell a patient something, never push directly: call `Notifications.send(...)` and let `Delivery` choose the app or the hospital's paid channel (9c).
2. Regenerate both API descriptions (backend tests), then `pnpm generate:api` in `mobile`.
3. Words in `mobile/src/i18n.ts` in en, mr and hi; UI from `src/ui.tsx` (roles and labels for screen readers, ≥ 48 dp targets); call the API only through the generated client.
4. Tests: an `*IT` for the endpoint (patient token `"<user>.patient"` from `TestTokens`, plus a staff token that must be refused) and a screen test in `mobile/src/screens/`.

### 15.10 A server setting, secret or new service

1. Settings go in `inventories/*/group_vars/all/main.yml` (both production and test) with a default in the role's `defaults/main.yml`; secrets go in `vault.example.yml` (name only), the test `vault.yml` (throw-away value), `scripts/infra/new-secrets.sh`, and the production vault (`ansible-vault edit`).
2. A new container: add it to the role's `compose.yaml.j2` with a pinned tag, the `x-defaults` block, the smallest set of networks, no public port (admin screens on `127.0.0.1` only), and a Prometheus job if it has metrics. A new public route needs a Traefik rule that matches only the paths it must serve, and a line in `infra/scripts/smoke-test.sh`.
3. A new backend environment variable: `application-prod.yaml`, `templates/env/backend.env.j2`, table 6.2.
4. Run `ansible-lint` and `render-check.yml` (section 13, job `infra`), then let the fresh-server test pass; it fails if a second run changes anything, so every task must be idempotent.
5. Update section 11a and, if the founder has to do something, `docs/RUNBOOK-servers.md`.

---

## 16. Task status and known gaps

### 16.1 Done

| Task | What exists |
|---|---|
| DEV-001 | Repository, Gradle 9.9.3 wrapper, pnpm web app |
| DEV-002 | CI pipeline (section 13) |
| DEV-003 | `infra/compose.yaml` |
| DEV-004 | Modules + boundary test |
| DEV-005 | Shared kernel |
| DEV-006 | Tenancy tables, row-level security, `TenantScope` |
| DEV-007 | Roles, permissions, token reading, security config, Keycloak realm file |
| DEV-008 | Audit tables, partitions, append-only triggers, `AuditLog`, `@ClinicalRead` |
| DEV-009 | Number series (`numbering` module, V3) |
| DEV-010 | Outbox (Modulith, V5), RabbitMQ exchanges and queues, retry, dead letters, inbox, replay API |
| DEV-005 (rest) | Idempotency keys (V4, `IdempotencyFilter`, `@Idempotent`) |
| DEV-013 | API contract: springdoc (`/api/me`, real error schema), `api/openapi.json`, Orval client with `apiFetch`, oasdiff breaking-change check with self-test |
| (extra) | Mobile OTP login: Keycloak extension, realm flows and patient client, `/internal/notifications/otp`, platform tenant (V7) |
| DEV-012 | Documents: Thymeleaf templates, en / mr / hi labels, embedded Noto fonts, Gotenberg; Marathi prescription v1 with approved-sample check |
| DEV-011 | Notifications: templates en / mr / hi, Meta WhatsApp + fake gateways, SMS fallback, STOP, throttling, webhooks (V6) |
| (extra) | `api` module: request ids and RFC 9457 errors |
| DEV-017 | CI test environment from the production images (`infra/ci-env`), synthetic demo hospital with 5,000 patients and demo logins (`devdata`), CI-only message endpoint, end-to-end tests (`qa/e2e`) that gate image publishing; web menu: each role sees only its own desks |
| DEV-016 | Servers: Ansible (`bootstrap.yml`, `site.yml`, roles common, docker, wireguard, luks_keyholder, dbserver, appserver), production images and `images.yml`, server realm generator, LUKS2 database disk unlocked over WireGuard, pgBackRest local + off-site, restic, restore drill, Prometheus + alerts + Alertmanager + Grafana, Traefik TLS with security headers and CSP, fresh-server test in CI, runbook |
| DEV-015 | Patient mobile app (Expo 58): Keycloak OTP login with PKCE and offline token, refresh token in Keychain / Keystore, profile picker, en / mr / hi, home placeholders; backend patient tokens (`PatientClaims`) and `GET /api/patient/me`, patient API description; mobile CI job; Android and iOS builds (`mobile-native.yml`) |
| DEV-046 | Devices (section 9z): V29 (`device`, `device_code`, `device_setting`), the `devices` module (`Devices`, `DeviceCheck` on every staff request, `DeviceController`), `DEVICE_MANAGE` for admin and owner, `shared.Refused` (403); the web sends `X-Device`, checks every 30 seconds and wipes local storage, IndexedDB and caches when removed; This device and Settings → Devices |
| DEV-043 | Offline counters (section 9aa): V30 (`device.number`, `device.last_seq`, `sync_command`, `sync_conflict`), the `sync` module (`Sync`, `SyncController`), a bill and receipt series per device, field-level merge with conflicts for supervisors; the web keeps work encrypted in IndexedDB, prints offline bills at once and syncs in order every 30 seconds; Offline counter screen and Settings → Differences from offline counters |
| DEV-044 | Owner dashboard (section 9ab): V31 (`dash_day`, `dash_doctor_day`, `dash_now`, `dash_tenant`), the `reporting` module (`Dashboard`, `DashboardRefresher` every 5 minutes, `DashboardController`), a reference SQL report the figures are tested against; the Dashboard screen with periods, all branches, tiles with the change on the period before, a day-by-day chart and tables |
| DEV-045 | Privacy under the DPDP Act (section 9ac): V32 (`privacy_setting`, `privacy_notice`, `consent_event`, `data_request`, patient erasure columns), the `privacy` module, `PRIVACY_MANAGE`; notice in three languages from AmraCare's template; consent ledger honoured when messages are sent; requests due in 90 days, answered only after an identity check; erasure that keeps what the law needs; desk panel, Privacy screen and patient-app screen; `docs/legal/dpdp-checklist.md` |
| DEV-047 | Patient web pages (section 9ad): V33 (`token_link`, `booking_link`, `web_booking`, source WEB), `TokenLinks`, `BookingLinks`, `PatientWeb`, plain-HTML pages without JavaScript; token messages carry the live status link (`opd.token_live`); public booking confirmed by a code to the mobile (`booking.code`); `AuditLog.asSystem`; Settings → Booking links |
| DEV-048 | AmraCare support access (section 9ae): V34 (`support_grant`), the `supportaccess` module, `SUPPORT_GRANT` (owners); a time-limited one-time code from the owner, bound to one engineer; read-only console views, each written to the hospital's audit log (`AuditLog.recordSupport`) and shown to the owner; Settings → AmraCare support access and the Platform operations console; demo login `demo.platform-ops` |
| DEV-049 | Bulk export of patient data (section 9af): V35 (`export_setting`, `data_export`), the `dataexport` module, `DATA_EXPORT` (owners); an alert mobile whose change tells both numbers; a reason every time; the required alert `security.bulk_export` queued with the export; a CSV built on download, once, within 15 minutes, by the asker, watermarked on top and on every row, safe against CSV injection, its SHA-256 and rows recorded; Settings → Export patient data |
| DEV-020 | Signup and hospital setup (section 9ag): V36, the `staff` module (`StaffDirectory` on Keycloak's admin API as the `amracare-backend` service account; `StaffMembers`), the `onboarding` module (`Signup`, `Setup`); public `/signup` with the code to the owner's mobile; Set up with the checklist, hospital and branch details, branches with their patient-number series, departments; doctors' departments; realm client and secret through `make-realm.py`, CI and Ansible |
| DEV-021 | Staff management (section 9ah): V37 (`staff_invite`, reasons, `joined_at`), `Staff`, `StaffJoin` and the link's page, `Access.managesOwnersAndAdmins`; invitations by a one-time link to the person's mobile; changes, turning off and on, new links; owners alone manage owners and admins; the last owner kept; doctors linked to their login; history from the audit log; the Staff & roles screen; demo staff recorded |
| DEV-024 | ABHA-ready records and QR self-registration (section 9ai): V38 (ABHA number, address and status, how the record began, a care-context id on every visit, QR links and requests), the `selfreg` module with its plain pages, `PatientRegistry.selfDeclared`; Settings → Patient self-registration QR with a printable poster; ABHA on the reception card |
| DEV-042 | Advances, allocations, credit notes and refund approvals (section 9y): V28 (`payment_allocation`, `bill_credit_note` and its GST rates, `refund_request`, `billing_setting`; payments and refunds know the patient); `Allocations`, `CreditNotes`, `Refunds`, patient accounts and advances in `Payments`; bills cancelled only through a CANCEL credit note; `BillMath.creditSplit`; patient account, approvals and billing settings on the Billing screen |
| DEV-041 | Payments, receipts and refunds (section 9x): Cashfree chosen; V27 (`payment`, `payment_ref`, `refund`), `Payments` (cash, card with approval number, UPI through the gateway, credit notes, cash refunds; gap-free receipt and refund numbers), `PaymentGateway` with `FakePaymentGateway` and `CashfreeGateway`, signed webhook, `PaymentStatusJob` (EC-37, EC-38), receipts; the Payments part of the bill; payment settings in the vault and environment. Sandbox run waits for Test mode keys |
| DEV-040 | Charge master and OPD bills (section 9w): V26 (`charge_item`, `bill`, `bill_line`), `BillMath` (line GST from prices that include it, one round-off, summary per rate; property tests), `ChargeMaster` (starter list), `Bills` (drafts with charges and dispensed medicines, discounts, gap-free numbers when finalised, cancelling), `BillFinalised`, `pharmacy.DispensedForBilling`; the Billing screen |
| DEV-039 | Reorder list and stock alerts (section 9v): V25 (`stock_reorder_level`, `expiry_alert_days`), `Reordering` (levels, the reorder list by last supplier with packs to order, alerts for low, expiring and expired stock); Stock alerts, Reorder list with a WhatsApp message and a purchase order, and reorder levels on the Pharmacy & store screen |
| DEV-038 | Returns and stock counts (section 9u): V24, `Returns` (sealed packs within the hospital's window back into their batch, credit note never above what was charged; EC-28), `StockCounts` (a count freezes the location through the ledger's location lock, blind counting, differences approved by `STOCK_APPROVE` as adjustments; EC-29), the return window setting; Returns, Stock counts and Pharmacy settings on the Pharmacy & store screen |
| DEV-037 | Dispensing, recalls, quarantine and write-offs (section 9t): V23, `Dispensing` (the day's prescriptions in their newest version, soonest expiry or a scanned batch, prices from the batch MRP (EC-25), scheduled items only against a prescription, substitutes with a reason and the same ingredients, EC-19 alerts from `PrescriptionSigned`, the Schedule H1 register to print, recalls and expired stock to quarantine, write-offs approved by `STOCK_APPROVE` (EC-24)), `clinical.RxForDispensing`, ledger refuses recalled and quarantine stock; dispensing desk, recall, quarantine and write-offs on the Pharmacy & store screen |
| DEV-035 | Purchases and goods receipt (section 9s): V22 (`supplier`, `purchase_order`, `purchase_order_line`, `grn`, `grn_line`, `stock_item_cost`), `Purchases` (suppliers, orders, GRN with batches, free goods at zero cost and moving average cost (EC-26), one MRP per batch and cost never above MRP (EC-27), printable labels (EC-31)), `NumberSeries.ensure`; Receive goods, Recent goods receipts and Suppliers on the Pharmacy & store screen; seeded suppliers |
| DEV-036 | Stock ledger and balances (section 9r): V21 (`stock_balance`, `stock_movement`, `stock_pending_issue`), `StockLedger` with row locks (EC-23), never negative (EC-30), soonest expiry first, emergency issues pending until the next receipt; `/api/stock/*`; Stock here, opening stock and pending issues on the Pharmacy & store screen; 50-parallel tests |
| DEV-034 | Pharmacy item master (section 9q): `pharmacy` module, V20 (`stock_location`, `stock_item`, `stock_pack`, `stock_batch`), `PackMath` (strip and loose units, prices never above MRP), `StockItems` and `/api/stock-*` (items from medicines, packs, batches, barcode, conversion, locations); web Pharmacy & store screen with the quantity calculator; admins see Pharmacy & store |
| DEV-033 | Lab tests and investigations (section 9p): V19 (`lab_test`, `lab_order`, `lab_order_item`, `lab_result`, `lab_result_review`), permissions `LAB_ORDER` (doctor), `LAB_RESULT_UPLOAD` (reception, nurse), `LAB_MANAGE` (admin, owner), `LabCatalogue` with a 32-test starter list, `LabOrders` (order, cancel, multipart upload of PDF or photo with upload ids and corrections, review), `/api/lab-*`; web Investigations on the desk, Results to review, Lab & investigations screen |
| DEV-032 | Prescription PDF and links to the patient (section 9o): layout v2 (`RxSheet`, approved-image check), V18 (`prescription_document`, `prescription_link`), `PrescriptionDocuments` (after signing: PDF in the patient's language and `rx.ready`/`rx.updated` with a 30-day secret link, app first), `/api/rx/{code}`, print and send again, `AMRACARE_PUBLIC_URL`; web print/send/sent list; patient app "Open the document" |
| DEV-031 | Medicine list and prescriptions (section 9n): new `formulary` module (`Formulary`, `/api/drugs`, 41-medicine starter list, permission `DRUG_MANAGE` for admin, owner, pharmacist), V17 (`drug`, `prescription`, `prescription_version`, `prescription_item`), `PrescriptionChecks` (EC-17 allergy and group stops, EC-18 child dose by weight and daily most, EC-20 duplicates), `Prescriptions` and `/api/encounters/{id}/prescription`, `PrescriptionSigned` event (EC-19); web prescription editor on the doctor's desk and Medicines screen |
| DEV-030 | Visits and clinical notes (section 9m): V16 (`encounter`, `clinical_note_version`, insert-only), `Encounters`, `/api/encounters/**`, `/api/patients/{id}/encounters`; drafts, signing, amendments with a reason, EC-21 late-signing reason and both times shown; `identity.StaffNames`; triage lines carry the note state; web visit note, past visits and Notes to sign on the OPD / Doctor desk |
| DEV-029 | Triage vitals (section 9l): new `clinical` module, V15 `vitals`, `VitalRanges` (age bands, Indian BMI cut-offs), `Vitals`, `/api/triage`, `/api/vitals`, `/api/patients/{id}/vitals`; doctors get `VITALS_WRITE`; web Triage screen and the OPD / Doctor desk with flags; `PatientRegistry.clinicalFacts`, `TokenQueue.lineup`; test connections no longer leak |
| DEV-028 | Queue messages and waiting-room displays: EC-65 (`opd.queue_position` joins `opd.turn_near` in one 10-minute limit; held-back messages are weighed again, so "turn near" is late at worst; throttling on the application clock); V14 `queue_display`, `Displays`, `/api/displays`, public `/api/display/{code}` board (numbers only), TV page `/display/<code>` with chime and spoken calls in en/mr/hi, Settings → Waiting-room displays |
| DEV-027 | OPD token queue (section 9j): V13 (`queue_session`, `queue_token`), `TokenQueue`, `QueueEvents` (server-sent events), `/api/queue/**`, check-in gives tokens; reception's controls (forward, back, jump to a number, restart numbering, move, remove), emergencies (EC-12), missed turns (EC-13), doctor late or absent (EC-11), night clinic (EC-16), unique numbers (EC-10); web OPD queue screen with live updates; five new message templates; date validation uses India's date |
| DEV-026A | Messages to patients in the app first (section 9c): V12 (`patient_device`, `app_message`, `notification_setting`; channel `app`, status `skipped_no_app`), `PatientDevices`, `AppInbox`, `NotificationSettings`, `PushGateway` (Expo, fake), `/api/patient/devices`, `/api/patient/messages`, `/api/settings/notifications`, permission `SETTINGS_MANAGE`; desk bookings send no message by default; patient app registers for push and has a Messages screen; web Settings screen; idempotency keys ignored on `/api/patient/**` |
| DEV-026 | Appointments and the waitlist (section 9i): V11 (`appointment`, `waitlist_entry`, `waitlist_offer_timer`), `Appointments`, `OfferTimer`, `/api/session-book`, `/api/appointments`, `/api/waitlist`, permission `APPOINTMENT_MANAGE`; booking safe against two desks, delete = cancel with a reason kept in history, EC-14 arrival grace, EC-15 timed offers one at a time; three new message templates; web Appointments desk; seed appointments |
| DEV-025 | Doctor schedules (section 9h): V10 (`doctor`, `schedule_rule`, `schedule_exception`), `opd` module (`SessionCalendar`, `Schedules`, `/api/doctors`, `/api/schedule-rules`, `/api/sessions`…), permissions `SCHEDULE_READ` and `SCHEDULE_MANAGE`; weekly timetable per branch, leave, one-day cancel / change / extra, sessions and slots worked out on every read (EC-16 night clinics); web Doctor schedules screen; seed doctors |
| DEV-023 | Guardians and family links (section 9g): V9 (`patient_link`, `lacks_capacity`, phone policies narrowed to people who decide for themselves plus consented guardian links), `PatientLinks` and `/api/patients/{id}/links`, guardian and capacity at registration and edit, the newborn's mother linked; patient app shows children only to linked guardians (EC-07); Reception family and guardians panel; mobile "You are the guardian"; seed links children to the phone's owner |
| DEV-022 | Patients (section 9f): V8 (`pg_trgm`, `amracare_name_key`, new columns, phone policies), `patient` module (`PatientRegistry`, `/api/patients`, `PatientRecords`), `WorkingBranch` (`X-Facility-Id` read and checked), `PATIENT_MERGE` for admins; registration with duplicate warning, search in English letters and Devanagari, unknown and newborn patients, age-only birth dates, identify, reversible merge (EC-01 to EC-06); `/api/patient/me` lists the family's records across hospitals; web Reception desk; mobile picker shows hospital and number; seed writes the new columns and both branches' series |
| DEV-014 | Staff web shell: Keycloak login (code + PKCE, refresh, logout), menu from `/api/me` (now with branch names), branch switch, en / mr / hi, design system, installable app with offline start; unit, browser (axe) and Lighthouse checks |

### 16.2 Next, in order

Next is DEV-061 once the Cashfree Test mode keys arrive; then the later tables (DEV-050 on). Each with end-to-end tests added to `qa/e2e`. When the founder's Cashfree Test mode keys arrive, run DEV-041 against the sandbox (16.3). DEV-020 (tenant onboarding) must set up the `mrn` and `mrn-temp` series for every branch.

### 16.3 Known gaps (each needs a task)

| Gap | Effect today | Planned fix |
|---|---|---|
| Patient pages (DEV-047): the new WhatsApp templates `amracare_token_live` and `amracare_booking_code` need Meta approval and DLT registration | Until approved, those messages go by SMS or not at all | Submit them with the others before go-live |
| Patient pages (DEV-047): booking codes are kept readable in the message's parameters, like login codes | Anyone who can read the message table could see a code for its 10 minutes | Keep OTP parameters only until sent, then blank them |
| Patient pages (DEV-047): patients cannot cancel or change a web booking on the page; an arrival at the desk sends no status link | They call the hospital; the desk can send the token message | A cancel link in the booking message; an option to send the link at check-in |
| Patient pages (DEV-047): no QR code to print for the booking link; limits are per mobile and per link, not per network address | Posters need a QR made elsewhere; a determined abuser could use many numbers | A printable poster with a QR; a per-address limit at Traefik |
| Bulk export (DEV-049): the WhatsApp templates `amracare_security_bulk_export` and `amracare_security_export_alert_changed` need Meta approval and DLT registration | Until approved the alert goes by SMS only where DLT allows, and by the app if the owner has it |
| Bulk export (DEV-049): only the patient list can be exported; the file is a plain CSV, not encrypted | Visits, bills and stock exports need a task each; a password-protected file would need the owner to share the password separately |
| Bulk export (DEV-049) and support access (DEV-048): only the hospital's own alert mobile and log see them; AmraCare is not told | A platform-wide alert on unusual exports needs a task |
| Signup (DEV-020): the WhatsApp templates `amracare_signup_code` and `amracare_signup_welcome` need Meta approval and DLT registration | Until then the signup code goes by SMS only where DLT allows |
| Signup (DEV-020): limits are per mobile only; hospitals left PENDING are never cleaned up | A per-address limit at Traefik and a nightly clean-up of PENDING hospitals older than a day need a task |
| Setup (DEV-020): branch address, phone, GSTIN and registration number are stored but not yet printed on prescriptions and bills | The print templates take them in a later task |
| Setup (DEV-020): a new branch reaches existing logins only after they sign in again | Said on the screen |
| Staff (DEV-021): the WhatsApp templates `amracare_staff_invite` and `amracare_staff_phone_changed` need Meta approval and DLT registration | Until then invitations go by SMS only where DLT allows; a manager can send a new link |
| Staff (DEV-021): a changed role or branch reaches a signed-in person at their next token refresh (at most 15 minutes); turning off ends sessions at once | Accepted |
| Self-registration (DEV-024): the WhatsApp templates `amracare_selfreg_code` and `amracare_selfreg_done` need Meta approval and DLT registration | Until then codes go by SMS only where DLT allows; patients can register at the desk |
| ABHA (DEV-024): numbers and addresses are stored as the patient gives them; nothing is verified with ABDM, no ABHA is created and no care context is linked yet | ABDM integration (HIP/HIU, consent manager) is a later task; the fields and care-context ids are ready for it |
| Self-registration (DEV-024): the desk still gives the privacy notice and records consent when the patient arrives | Said on the form |
| Privacy (DEV-045): records past `erase_after` are not erased automatically | The hospital must erase them by hand | A nightly job that erases (or anonymises) records once their legal period has passed |
| Privacy (DEV-045): no breach runbook or breach notice to the Board and patients (Rule 7: 72 hours) | Handled outside the app | A breach runbook and a screen to list affected patients and send the notices |
| Privacy (DEV-045): offers sent without a patient (a phone list) are not consent-checked | Only patient-linked messages honour consent | Send offers only to patients, never to bare numbers |
| Privacy (DEV-045): Marathi and Hindi notice texts are a draft | They must be checked by a fluent reader and a lawyer before publishing | Hospital review; AmraCare to have its template reviewed once |
| Dashboard days older than 3 days are not recomputed (DEV-044) | A token marked no-show, or a patient merged, more than 3 days later leaves that old day's figure as it was | A nightly full rebuild, or recomputing the days touched by each change |
| No dashboard for pharmacy stock, IPD, claims or payroll yet (DEV-044) | The owner sees OPD, billing and collections only | Add figures as those modules arrive; stock value and expiring stock first |
| The dashboard reads the main database (DEV-044) | Fine at clinic size; the summaries are small | Move reports to the replica (db-2) in Phase 2, as the architecture doc plans |
| Offline counters (DEV-043): no alert when a device has been offline over 24 hours | Nobody is told that a counter has work waiting | A message to the owner when a device's last use is over 24 hours old and its queue is not empty |
| Offline work older than 72 hours is not sent (DEV-043) | It is shown as expired on the counter and must be entered again online | A supervisor review screen that can still send it |
| An offline device's sign-in is not ended remotely (DEV-043) | A removed device that never comes online keeps its encrypted work until its token is useless | Remote sign-out in Keycloak when a device is removed |
| No cleanup jobs for technical tables | `idempotency_key`, completed `event_publication` rows, `processed_message` and `notification_ref` grow forever | Owner-role jobs: keys after 48 h, events and inbox after 30 days |
| Vital ranges are AmraCare's defaults (DEV-029) | Flags are a screening aid; a hospital cannot change them yet | Per-hospital ranges in Settings, reviewed by its doctors |
| Prescription checks cover allergy, child dose by weight, daily most and duplicates only (DEV-031) | No drug–drug interactions, per-dose limits, kidney, liver or pregnancy rules | An interaction table and more rules, reviewed by doctors |
| Starter medicine limits are AmraCare's defaults (DEV-031) | A wrong limit gives a wrong stop or misses one | Each hospital reviews its list before go-live; a licensed drug database later |
| Stock alerts are not pushed to staff (DEV-039) | They show on the Pharmacy & store screen when opened | A daily WhatsApp or app message to the pharmacist once staff notifications exist |
| The bill does not print the hospital's GSTIN or IGST (DEV-040) | Fine for exempt healthcare bills; taxable sales across states need IGST | A hospital GSTIN setting and the place-of-supply rule, confirmed by the hospital's accountant |
| Lab orders and consultations are not added to bills automatically (DEV-040) | The billing desk adds them from the charge master | Add a visit's consultation and ordered tests to the draft in one press |
| DEV-041 not yet run against Cashfree's sandbox | EC-37 and EC-38 pass against the pretend gateway and a recorded Cashfree; the real sandbox is untried | With Test mode keys (only in the test vault or a local environment variable, never in chat or git): set `AMRACARE_PAYMENTS_PROVIDER=cashfree`, the sandbox URL and keys, a public `notify-url`, pay a QR with Cashfree's test UPI ids, and repeat the `PaymentsIT` cases by hand |
| Refunds go back in cash or by a bank transfer the hospital makes itself (DEV-042) | Money paid by UPI or card is not returned through the gateway; the app records the transfer's UTR | Refunds through Cashfree's refund API, recorded against the payment |
| Card payments are typed in from the hospital's card machine (DEV-041) | The approval number is checked by the cashier, not by the app | Cashfree card links or a connected POS terminal |
| No day-end cash count (DEV-041) | Cash taken is in receipts and the audit log; nobody closes the drawer in the app | A shift close: expected cash by user and method against counted cash |
| A batch found during a count is added through the API only (DEV-038) | The screen counts the listed batches | An "Add a batch found" field on the count |
| Counter sales without a prescription have no screen (DEV-037) | `POST /api/dispensations` without a prescription works for unscheduled items; the screen dispenses prescriptions only | A counter-sale form with billing (DEV-040) |
| Dispensations are not billed yet (DEV-037) | The price is recorded per line; nothing is charged | Billing (DEV-040) turns a dispensation into bill lines |
| Purchase orders have no screen (DEV-035) | Orders are placed and cancelled through the API; GRNs on the screen are entered without an order | An orders list and form, with receiving against an order |
| Purchase cost includes GST (DEV-035) | Right when input credit cannot be claimed; overstated otherwise | A hospital setting, confirmed by its accountant |
| No ward screen for emergency issues (DEV-036) | Nurses use the API (`POST /api/stock/emergency-issue`) only through tests; the pharmacist sees what waits | A ward stock screen with the IPD work |
| No movement history on screen (DEV-036) | `GET /api/stock/movements` exists; the screen shows balances only | A per-item history view with DEV-038 stock counts |
| Item master GST and HSN are defaults (DEV-034) | Wrong tax on bills if not checked | The accountant checks each item before billing goes live (DEV-040) |
| Patients are not told when a lab result is ready (DEV-033) | Staff tell them, or the next visit shows it | A message after the doctor's review, and results in the patient app |
| No lab technician role (DEV-033) | Reception and nurses upload results | A `lab` role and sample tracking when hospitals with their own lab join |
| Prescription PDFs are stored in the database (DEV-032) | Fine for a few clinics; the database grows by about 60 kB per signed prescription and language | Object storage (S3-compatible) with the hash kept in the database |
| Visit notes are free text only (DEV-030) | No coded diagnoses for reports or claims; no templates | ICD-10 picker and favourites per doctor; templates |
| Visits start only from an OPD token (DEV-030) | A patient seen without a token (ward round, phone advice) has no visit note | IPD and emergency encounters (`kind`), and a patient-page "New visit" |
| Vitals only for patients with a token on screen (DEV-029) | The API takes vitals without a token, but the screens list a session's tokens | Ward vitals charts (IPD) and a patient-page entry |
| Live queue updates reach only screens on the same app server (DEV-027) | With two app servers a change on one shows on the other's screens only at the 30-second reload | Send `QueueEvents` through RabbitMQ (a fanout exchange) or Valkey before scaling out |
| No-shows are marked when a queue is next opened (DEV-027) | A queue nobody opens after the session keeps SKIPPED tokens; reports must treat SKIPPED of past sessions as no-shows | A nightly job with DEV-033 reports |
| Doctor leave added days ahead does not move that day's appointments (DEV-027) | Reception uses "move patients" on the day, or cancels them one by one | Bulk reschedule when leave is added (EC-11, later task) |
| No live position in the patient app (DEV-027; the waiting-room display came in DEV-028) | Patients away from the waiting room rely on messages | An app view of "my token" |
| The display board is open to anyone holding the link (DEV-028) | It shows token numbers, doctors and rooms only; a leaked link is stopped in Settings | Per-request rate limit on `/api/display/*` at Traefik |
| Spoken calls depend on the TV's browser voices (DEV-028) | A TV without a Marathi or Hindi voice may read with another voice or not speak; the chime and the flash still work | Recorded audio for numbers |
| Jobs assume one app server | `OutboxRetryJob` would run on every server | ShedLock (lock table) before scaling out |
| Fixed by DEV-020 for patient numbers: signup and Set up → Add a branch configure `mrn` and `mrn-temp`; other series are made on first use. Was: no admin endpoint for `NumberSeries.configure` | Series are set up from code or SQL; a branch without `mrn` / `mrn-temp` cannot register patients (`series-not-set-up`) | Tenant onboarding (DEV-020) and the admin screens |
| Real phone notifications need Firebase and APNs credentials (DEV-026A) | Without them the app shows messages only when opened; no notification sounds, but the server counts them as sent to the app | One-time set-up in handbook 10a.1 before the app goes to patients |
| App messages are trusted to the app once a device is registered (DEV-026A) | A patient who turned notifications off still has messages only in the app | Later: per-message read receipts, and an SMS for important unread messages after a delay if the hospital wants it |
| No monthly partition job | After 3 months audit rows go to the default partition (still safe) | Scheduled job calling `ensure_audit_partitions` as owner |
| Admins and owners: authenticator app | Everyone uses the mobile code | Add Keycloak's TOTP (authenticator app) for admin and owner, as the architecture asks |
| Patient endpoints per profile | `/api/patient/me` lists every record on the verified number (DEV-022), but no patient endpoint reads a record yet | Each `/api/patient/**` endpoint that opens a record must check the id is one of `PatientRecords.forVerifiedPhone(phone)` (15.9) |
| Merged records in other modules | Merging only marks the record; no module keeps patient ids yet | OPD, billing and others resolve ids with `PatientRegistry.survivor` and show the history of merged records too (9f) |
| Name key covers Devanagari and English letters only | Urdu-script names are not matched across scripts | Add the script to `amracare_name_key` in a new migration if hospitals need it |
| Fixed by DEV-021: a doctor's login is linked when they are invited or changed on Staff & roles. Was: doctors without staff logins | `doctor.user_id` is not filled yet, so a doctor's own "my sessions" view waits | Staff management (DEV-021) links each doctor to their login |
| Leave and booked patients | Leave and changes say how many sessions they affect; booked patients are not yet moved or told | Bulk reschedule and one message each (EC-11), with the queue work |
| Waitlist replies by WhatsApp | The patient calls; the desk presses yes or no | Read the patient's WhatsApp reply (`InboundReplies`) to accept or decline an offer |
| Patients booking in the app | Only staff book | A patient-app booking screen using the same `Appointments` rules |
| Offer job on several servers | `OfferTimer` runs on each app server | Add ShedLock before running more than one (as `OutboxRetryJob`) |
| Guardian consent wording | The app records how consent was given, not the signed form or its text | Consent module and notice texts per language (DEV-045); scan of the signed form with documents |
| Links and merges | Links stay on a merged record | Show links of merged records on the survivor (with `PatientRegistry.survivor`) when OPD starts using them |
| Patient self-registration | Patients need an account made by reception | With the patient module |
| No real SMS provider | SMS goes to `FakeSmsGateway` even in `prod` | Choose a DLT-registered provider; register sender id, entity id and every template; add its gateway |
| WhatsApp templates not yet approved | Meta must approve each `whatsappName` in en / mr / hi before real sends | Submit in WhatsApp Manager once the business is verified |
| Only the prescription template exists | Bills, receipts and discharge summaries have no PDF yet | Add each template (with labels and an approved sample) together with its module |
| PDFs are not stored | `Documents` returns bytes only | Store in SeaweedFS (S3) with the hash and version, with the OPD and billing modules |
| Gotenberg tag differs by place | Servers run `8.40.0`; local compose and the tests follow `8`, so a Chromium update could shift pixels between test and production | Pin `8.40.0` in `infra/compose.yaml` and the tests too |
| Marketing consent not checked | `send` trusts the caller | Patient module stores consent; marketing sends check it |
| Keycloak login pages in Marathi and Hindi | `ui_locales=mr` / `hi` is sent, but Keycloak has no Marathi or Hindi wording, so its pages show English | AmraCare login theme with `messages_mr.properties` and `messages_hi.properties` |
| Phone menu | On phones the web menu is a scrolling row with no hint that more items exist | Revisit with real screens |
| Mobile app not run end to end | The patient login is tested end to end over HTTP (`qa/e2e/tests/patient.spec.ts`) and the app's code with stubs, but not the app itself on a phone or emulator | Maestro tests on an Android emulator against the CI environment |
| Store releases | CI makes unsigned test builds only | Play Console and App Store accounts, signing keys (EAS or our own keystore), store listings in en / mr / hi, privacy labels |
| Push notifications | None in the app | Later; WhatsApp and SMS carry messages today |
| Patient app screens | Visits, prescriptions, bills and reports are placeholders | With the OPD, pharmacy and billing modules (patient endpoints under `/api/patient/**`) |
| Not yet run on real servers | The scripts are proven on stand-in servers in CI; Let's Encrypt, Hostinger's network and alert e-mail are only exercised on the real servers | First run by the founder (runbook); then keep the fresh-server test green |
| Deploys stop the app briefly | `--tags deploy` recreates the backend container (about 30 s of 502s); the architecture asks for side-by-side start and switch | Blue-green release with Traefik weights, in the release task |
| Realm changes after the first start | Keycloak imports the realm file only once; later changes in `amracare-realm.json` do not reach the servers | Realm-as-code (e.g. keycloak-config-cli) run by `site.yml` |
| No Grafana dashboards | Metrics are collected and alerted on, but only Grafana's explore view shows them | Provision dashboards for servers, PostgreSQL, backend and Traefik |
| Monitoring lives on app-1 | If app-1 is down, nothing on it can alert | Outside uptime check (runbook step 5); later ops-1 |
| 401 without a token has an empty body | Spring Security's default answer (`WWW-Authenticate: Bearer`), not RFC 9457 JSON like other errors | Problem-JSON authentication entry point |
| Keycloak 26.4.7 | 26.8 is out | Upgrade the extension and image together, with the Keycloak tests |
| No medicines in the seed | QA-002 asks for batches near expiry | With the pharmacy module |
| No staging server | Lean start: the CI environment stands in; the mobile app's default addresses (`login.staging…`) point at nothing yet | A staging server from about 20 clinics (architecture); until then the app is built against production |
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
