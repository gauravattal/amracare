# Instructions for AI agents

Read `docs/DEVELOPMENT.md` before changing anything. It describes every module, class, table, setting, role and check, and the rules for changing them.

Before you finish a change:
1. `cd backend && ./gradlew build` passes (add `-PjavaVersion=21` if the machine has no JDK 25).
2. `cd web && pnpm test && pnpm build` pass, if you touched `web/`.
3. `backend/src/test/sql/run_rls_check.sh` passes against a real PostgreSQL, if you touched a migration.
4. `docs/DEVELOPMENT.md` and the status table in `README.md` describe the new state (handbook section 15 says what to update).

Never: edit a merged migration, give the app role DELETE, read the tenant from a request body, use double for money, write role checks outside `identity.Access`, or commit secrets.
