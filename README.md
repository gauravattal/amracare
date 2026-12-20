# AmraCare

**Developers and AI agents: start with [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)**, the full handbook (architecture, classes, configuration, profiles, database, roles, tests, CI).

Clinic and hospital management system for Amravati. Built from the architecture document
"AmraCare: system architecture and delivery plan".

| Folder | What it is |
|---|---|
| `backend/` | Java 25, Spring Boot 4.2, Spring Modulith modular monolith (Gradle) |
| `web/` | Staff web app: React 19 + TypeScript + Vite, installable PWA (pnpm) |
| `mobile/` | Patient app for Android and iOS: React Native with Expo 58 (pnpm) |
| `infra/` | Docker Compose for local development (PostgreSQL 18, Keycloak, RabbitMQ, Valkey, SeaweedFS, Gotenberg, WireMock) |

## Start locally

```bash
(cd backend && ./gradlew :keycloak-otp:jar)      # the login extension Keycloak loads
docker compose -f infra/compose.yaml up -d      # DEV-003
cd backend && ./gradlew bootRun                 # needs JDK 25
cd web && pnpm install && pnpm dev
cd mobile && pnpm install && pnpm android      # patient app; needs Android Studio (handbook 10a)
```

## Progress against the delivery plan

| Task | Status |
|---|---|
| DEV-001 Monorepo | Done. Backend `gradle build` and web `pnpm build` pass |
| DEV-003 Local Compose | Written |
| DEV-004 Module skeletons + boundary test | Done; Spring Modulith verify passes |
| DEV-005 Shared kernel | Money, ids, IST clock written with unit tests |
| DEV-006 Tenancy + row-level security | Migration V1 written and tested on PostgreSQL |
| DEV-002 CI pipeline | GitHub Actions: backend, web, database isolation, dependency review |
| DEV-007 Roles and permissions | Keycloak realm as code, token claims, permission checks for 7 roles (OTP login by SMS comes with DEV-011) |
| DEV-008 Audit trail | audit_event + access_log (monthly partitions, append-only, tenant-isolated), AuditLog API, @ClinicalRead |
| DEV-009 Number series | Gap-free GST-valid numbers per branch, series and financial year |
| (extra) Error format | Request ids and RFC 9457 error responses (`api` module) |
| DEV-005 Idempotency keys | A double tap or retry never saves twice |
| DEV-010 Reliable events | Outbox, RabbitMQ retry, dead letters, duplicate protection, replay API |
| DEV-011 Notifications | WhatsApp + SMS in English, Marathi, Hindi; SMS fallback; STOP; throttling |
| DEV-012 Documents | PDFs through Gotenberg with Marathi/Hindi fonts; Marathi prescription matches its approved sample |
| (extra) Mobile OTP login | Staff: password + code on WhatsApp/SMS; patients: mobile number + code (Keycloak extension) |
| DEV-013 API contract | api/openapi.json from the code, TypeScript client (Orval), CI blocks breaking API changes |
| DEV-014 Staff web shell | Keycloak login (PKCE), menu from /api/me, branch switch, English / मराठी / हिंदी, installable app; browser tests with accessibility checks and Lighthouse |
| DEV-015 Patient mobile app | Expo app: login with mobile number and code, profile picker, English / मराठी / हिंदी, token in the phone's secure storage; Android and iOS builds in CI |
| DEV-016 Servers | Scripts that turn two fresh Hostinger servers into running AmraCare: hardened Ubuntu, private tunnel, encrypted database disk, HTTPS, encrypted backups on the server and off-site, restore drill, monitoring and e-mail alerts. Proven on stand-in servers in CI. Steps: `docs/RUNBOOK-servers.md` |
| DEV-017 Test environment | Every change builds the server images, runs the whole system from them on the CI machine, fills it with a made-up hospital (5,000 patients, demo staff and patient logins) and runs end-to-end tests; images are published only when all pass |
| DEV-022 Patient registration | Reception desk: find a patient by mobile, number or name (English letters or Marathi, misspelt is fine); register with a warning before a duplicate; patients with no phone, unknown emergency patients (temporary number) and newborns ("Baby of" the mother); identify and edit; admins merge duplicates and can undo it; the patient app lists every family member on the same mobile |
| DEV-023 Guardians and family links | Children and patients who cannot decide for themselves get a guardian, who gives consent (how it was given and an ID check are recorded). Only a linked guardian sees them in the patient app, not just whoever's phone is on the record. Family members can be linked, and links end with a reason but stay in the history |
| DEV-025 Doctor schedules | Doctors and their weekly OPD timetable at each branch, leave, and one-day changes (cancel a session, other hours, an extra session). Every screen shows the day's sessions and appointment slots at once, including night clinics past midnight. Admins manage them, everyone else sees them |
| DEV-026 Appointments and waitlist | Reception books patients into a doctor's slots (desk or phone), marks arrival (on time keeps the slot, late joins the walk-ins), and deletes appointments with a reason (gone from the list, kept in the history). Full sessions have a waitlist: a freed slot is offered by WhatsApp/SMS to the first patient for 10 minutes, then the next. Patients get booked and cancelled messages |
| DEV-026A App notifications | Messages to patients (appointments, tokens, bills) go to the AmraCare patient app first, free: a Messages screen plus phone notifications (Expo push). Patients without the app get what the hospital chooses in Settings: nothing (default, staff tell them), SMS, or WhatsApp then SMS. Desk bookings send no message by default. Login codes still go by WhatsApp/SMS. Real Android notifications need a free Firebase project set up once (handbook 10a.1) |
| DEV-027 Token queue | Reception and doctors run each OPD session's queue live on screen: tokens (never the same number twice), emergencies to the front, missed turns put back then no-show, call next or go back, call by token number, restart numbering from any unused number, move up or down, doctor running late (patients told once) or absent (patients and appointments moved to another doctor, each told once). Checked-in appointments get tokens. Night clinics keep their tokens on the day they start. Every action audited |
| DEV-028 Queue messages and waiting-room display | Patients get at most one queue message every 10 minutes (EC-65), and "your turn is near" is never lost, only delayed. A TV in the waiting room shows each doctor's current token and the next ones from a secret link (no sign-in, numbers only, no names), with a chime and a spoken call in English, Marathi or Hindi. Admins create and stop display links in Settings |
| DEV-029 Triage vitals | Nurses (and doctors) record temperature (°F or °C), pulse, blood pressure, SpO₂, breathing, weight, height, blood sugar and pain for each patient in the OPD queue. Each value is checked against the usual range for the patient's age (separate bands for babies and children, Indian BMI cut-offs) and marked high, low, very high or very low. The new OPD / Doctor desk shows the patient with the doctor, their allergies and vitals with flags, earlier readings, and who in the waiting line needs attention. Wrong readings are marked "entered in error", never deleted |
| DEV-030 Visit notes | On the OPD / Doctor desk the doctor starts the consultation and writes the visit note (complaint, history, examination, diagnosis, plan, follow-up), saves drafts and signs it. A signed note can never be changed: corrections are signed amendments with a reason, and every version is kept. Each note shows when the patient was seen and when it was signed; signing more than 24 hours later needs a reason (EC-21). "Notes to sign" lists unsigned visits, and past visits open read-only. Nurses can read notes; reception and pharmacy cannot |
| DEV-031 Prescriptions and medicine list | Doctors write prescriptions under the visit note, picking medicines from the hospital's own list (pharmacists and admins keep it; a 41-medicine starter list is one click). Safety checks run as the doctor types: an allergy to the medicine or its group (penicillin → amoxicillin) and a dose above a child's weight-based range or the daily most are hard stops that need a written reason, which stays on the prescription (EC-17, EC-18); a missing weight, a low child dose and the same medicine twice or from another doctor are warnings (EC-18, EC-20). A signed prescription is locked: changes are new signed versions with a reason, and the pharmacy is told to check again (EC-19) |
| DEV-032 Prescription PDF to the patient | Each signed prescription becomes an A5 PDF in the patient's language (Marathi, Hindi or English) with the doctor's registration number, when the patient was seen and when it was signed, any override and its reason, and a "this replaces the earlier prescription" banner after a change. The patient gets a secret 30-day link in the AmraCare app (or by SMS/WhatsApp if the hospital chose that); staff can print it in any language and send it again, and see whether it was delivered |
| DEV-033 Lab tests and investigations | Doctors order tests (blood, urine, X-ray, ECG…) from the hospital's list on the visit, urgent or routine, with a note for the lab, and can cancel a waiting test with a reason. Reception and nurses see the tests waiting for results and upload each result as a PDF or a phone photo, with a summary and an "abnormal" mark; a second upload is a correction with a reason, and the first stays. Doctors see "Results to review" (abnormal first), open reports and mark them reviewed; every visit and the patient's record show the results. Admins keep the test list (32-test starter list) |
| DEV-034 Pharmacy item master | The pharmacy has an item for every medicine (and can add consumables like gloves and syringes), each counted in one base unit with its packs (strip of 10, box of 100). A quantity in strips, boxes or loose tablets converts exactly (146 capsules = 1 box + 4 strips + 6), syrup bottles are whole only, and batches record the expiry month and the MRP printed on a pack, so a loose tablet is priced at MRP ÷ strip size and a sale never goes above MRP. Each branch has its stock locations (store, counter, ward) |
| DEV-035 Purchases and goods receipt | The pharmacist enters a supplier's invoice line by line: packs paid for and free, rate, discount, GST, and the batch, expiry and MRP printed on the packs. Stock comes in, free packs at no cost, and the item's average cost is recalculated. A batch keeps one MRP, a cost above MRP is refused, the same invoice cannot be entered twice, and our own labels (item, batch, expiry, MRP) print for every pack. Suppliers are kept on the same screen; purchase orders work through the API |
| DEV-036 Stock ledger | Every branch location knows how much of each batch it holds, and every change is written in a permanent ledger. Fifty counters asking for the last strips at the same moment never sell more than is there: the rest are told the stock ran out and can pick another batch. The soonest-expiring stock goes first, expired batches are never given out, and a ward's emergency need beyond stock is flagged and settled from the next stock that arrives. The pharmacy screen shows stock in packs, opening stock, take-outs, corrections and moves |
| DEV-037 Dispensing | The pharmacist sees the day's signed prescriptions with the course worked out, and gives medicines from the soonest-expiring batch or a scanned one. Each line is priced from its batch MRP, with loose tablets prorated and never above MRP. Scheduled medicines are given only against a prescription, a substitute needs a reason and the same ingredients, and a prescription changed after dispensing raises an alert. The Schedule H1 register prints for any dates. Expired and recalled batches are refused and moved to quarantine, and write-offs need an admin's or owner's approval |
| DEV-038 Returns and stock counts | Sealed packs can come back within the hospital's return window (7 days unless changed), only up to what was given, into their original batch, with a credit note that is never more than was charged. Counting a location freezes it so nothing moves in or out; counters don't see the expected numbers, and an admin or owner approves the differences before stock is adjusted |
| DEV-039 Reorder list and stock alerts | The pharmacist sets a reorder level per item at each branch. The pharmacy screen shows what is low, what expires soon and what has expired. The reorder list groups low items by their last supplier, with the packs to order, and opens a ready message in WhatsApp to that supplier or places a purchase order in one press |
| DEV-040 Billing | A charge master with prices that include GST and a tax category per charge, plus a starter list. The billing desk makes a bill for a patient from charges and the medicines given. Each line shows its GST, the bill sums GST per rate, and one round-off makes the payable whole rupees; tests check 2,000 random bills always add up. A finalised bill gets the next number in a gap-free series, and only an admin or owner can cancel it, with a reason |
