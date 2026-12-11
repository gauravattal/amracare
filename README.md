# AmraCare

Clinic and hospital management system for Amravati. Built from the architecture document
"AmraCare: system architecture and delivery plan".

| Folder | What it is |
|---|---|
| `backend/` | Java 25, Spring Boot 4.2, Spring Modulith modular monolith (Gradle) |
| `web/` | Staff web app: React 19 + TypeScript + Vite, installable PWA (pnpm) |
| `infra/` | Docker Compose for local development (PostgreSQL 18, Keycloak, RabbitMQ, Valkey, SeaweedFS, Gotenberg, WireMock) |

## Start locally

```bash
docker compose -f infra/compose.yaml up -d      # DEV-003
cd backend && ./gradlew bootRun                 # needs JDK 25
cd web && pnpm install && pnpm dev
```

## Progress against the delivery plan

| Task | Status |
|---|---|
| DEV-001 Monorepo | Scaffolded. Web builds; backend build needs Maven Central access |
| DEV-003 Local Compose | Written |
| DEV-004 Module skeletons + ArchUnit | Packages and ArchUnit/Modulith test written |
| DEV-005 Shared kernel | Money, ids, IST clock written with unit tests |
| DEV-006 Tenancy + row-level security | Migration V1 written and tested on PostgreSQL |
| DEV-002, 007 to 017 | Not started |
