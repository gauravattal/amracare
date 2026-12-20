# DPDP legal review checklist (DEV-045)

AmraCare's done-when for DEV-045 is "the request workflow demo passes the legal review checklist". This file is that
checklist. Each line maps a duty under India's **Digital Personal Data Protection Act, 2023** (the Act) and the
**DPDP Rules, 2025** (the Rules) to what AmraCare does and the test that shows it. The reviewer ticks the last column.

> **This is not legal advice.** It was prepared by the development team from the published Act and Rules. A lawyer
> must review it, the notice texts (all three languages) and each hospital's settings before go-live. Section C lists
> what only the hospital or its lawyer can decide.

Dates: the Rules were notified on 13–14 November 2025. The Data Protection Board provisions applied at once, consent
managers follow after 12 months, and the main duties of hospitals (notice, consent, rights, security, breach
notification) apply after 18 months, from **13 May 2027**.

Tests named below: `PrivacyIT` (backend, real database), `run_rls_check.sh` (database rules), `e2e/privacy.spec.ts`
(staff screens), `src/screens/privacy.test.tsx` (patient app), `qa/e2e/tests/privacy.spec.ts` (the whole system, the
demo).

## A. The request workflow demo

The demo is `qa/e2e/tests/privacy.spec.ts`, run on the real stack in CI ("Images and end-to-end"):

1. The admin saves the grievance officer, contact, retention periods and service providers, and publishes the notice
   in English, Marathi and Hindi.
2. Reception opens a patient: the notice has not been given. The offers box is unticked. Reception records that the
   notice was given and consent to care.
3. Reception withdraws service messages for the patient; the consent table shows "Withdrawn".
4. Reception records an access request; it shows "Due in 90 days".
5. The admin opens the request, cannot mark it done until the identity check is written, then answers it.

## B. Duty by duty

| # | Duty (where) | What AmraCare does | Shown by | ✓ |
|---|---|---|---|---|
| 1 | Notice before or when asking for consent (s.5(1)) | The desk sees "notice not given" on every patient until consent is recorded against the **current** version; a new version asks again | `PrivacyIT.consentIsRecorded…`, `e2e/privacy.spec.ts` | ☐ |
| 2 | Notice for patients registered before the duties start (s.5(2)) | Same "notice not given" prompt for every existing patient; the patient app shows the notice | `PrivacyIT.thePatientApp…` | ☐ |
| 3 | Notice in English or a scheduled language (s.5(3)) | Published only with all three: English, Marathi, Hindi; printed in the patient's language | `PrivacyIT.theHospitalSetsUp…` | ☐ |
| 4 | Notice on its own, clear, itemised data and purposes, the services (Rule 3(a), (b)) | AmraCare's template: what is collected, each purpose (care, billing, service messages, offers), the services | `NoticeTemplate.java`; lawyer reads it | ☐ |
| 5 | Notice gives how to withdraw, use rights and complain to the Board, with a link (Rule 3(c)) | Template sections 5 and 6: desk and app, 90 days, grievance officer, Data Protection Board; the hospital's website link | `PrivacyIT.theHospitalSetsUp…` | ☐ |
| 6 | Consent free, specific, informed, unambiguous, by clear affirmative action (s.6(1)) | Separate purposes; offers only by an explicit yes, the box is never pre-ticked | `e2e/privacy.spec.ts` (unticked), `PrivacyIT` (no yes, no offers) | ☐ |
| 7 | Withdraw as easily as given (s.6(4)) | One tap at the desk or in the app, per purpose | `e2e/privacy.spec.ts`, `privacy.test.tsx` | ☐ |
| 8 | Stop processing after withdrawal (s.6(6)) | A withdrawn purpose stops messages at the moment of sending (service messages, offers) | `PrivacyIT.consentIsRecorded…` | ☐ |
| 9 | Prove the notice and consent (s.6(10)) | Insert-only consent ledger: purpose, choice, notice version and language, channel, who gave it, who recorded it, when; the app's database role cannot change it | `PrivacyIT` (permission denied), `run_rls_check.sh` | ☐ |
| 10 | Legitimate uses without consent: data given for a purpose; medical emergency (s.7(a), 7(f)) | Service messages go unless withdrawn; the notice says emergency care does not wait for consent | `PrivacyIT`; lawyer confirms the reading | ☐ |
| 11 | Children: verifiable parental consent; no tracking or targeted advertising (s.9, Rule 10, Fourth Schedule) | Guardian links with consent method and ID check (DEV-023); a guardian gives consent here by name; offers to a child need the guardian's yes | `PrivacyIT` (guardian name), DEV-023 tests | ☐ |
| 12 | Summary of data processed and who it was shared with (s.11(1)(a), (b)) | Access request → printable summary: details held, counts of visits, prescriptions, tests, bills, messages; service providers; family links; consents | `PrivacyIT.requestsAreDue…` | ☐ |
| 13 | Correction, completion, updating (s.12(2)) | Correction request; staff correct the record, then answer saying what changed or why not | `PrivacyIT` (refused with reason) | ☐ |
| 14 | Erasure, unless retention is needed by law (s.12(3), s.8(7)) | Erasure removes the mobile number and area, ends app access and family links, withdraws messages and offers; health and billing records are kept until the longer of the hospital's record and bill periods | `PrivacyIT.erasureRemoves…` | ☐ |
| 15 | Grievance redressal (s.13) | Complaints are a request kind, from the desk or the app, with the officer's contact on every screen | `PrivacyIT.thePatientApp…` | ☐ |
| 16 | Nominee (s.14) | Nominee request kind; a nominee can make requests and give consent by name | `PrivacyIT` | ☐ |
| 17 | Answer rights requests and grievances within 90 days (Rule 14(3)) | Due date = received + 90 days; days left on every request; overdue requests flagged on the Privacy screen | `PrivacyIT.requestsAreDue…`, `e2e/privacy.spec.ts` | ☐ |
| 18 | Identify the person before acting (Rule 14) | No request can be answered without a written identity check (database rule); app requests record the verified mobile login | `PrivacyIT`, `run_rls_check.sh` | ☐ |
| 19 | Contact of the person who answers questions (s.8(9), Rule 9) | Grievance officer, mobile and email are required settings, shown on the notice, desk and app | `PrivacyIT.theHospitalSetsUp…` | ☐ |
| 20 | Reasonable security safeguards (s.8(5), Rule 6) | Row-level security per hospital, encrypted backups, audit log, device registration (DEV-046) | `run_rls_check.sh`, earlier DEVs | ☐ |
| 21 | Breach notice to the Board and each affected person (s.8(6), Rule 7: Board report within 72 hours) | Not built in the app: a breach runbook is still to be written | gap, see C | ☐ |
| 22 | Erase when the purpose is over and on schedule (s.8(7), Rule 8) | `erase_after` is set on erasure; the job that erases records after it is **not built yet** | gap, see C | ☐ |

## C. For the hospital and its lawyer

- **Notice texts.** Read all three languages. The Marathi and Hindi texts were drafted by the development team and
  must be checked by a fluent reader. Fill or correct the service providers.
- **Retention.** The defaults are 3 years for medical records (the Indian Medical Council's minimum for indoor
  records) and 8 years for bills (GST: 72 months after the annual return). Many hospitals keep records longer (court
  cases, minors until adulthood, MLC cases); set what your lawyer advises.
- **Legitimate use for service messages.** AmraCare sends appointment, token and report messages unless the patient
  withdraws, relying on s.7(a). Confirm this reading or ask for consent to messages too.
- **Breach runbook** (item 21) and the **erasing job** (item 22) are still to be built; until then the hospital must
  run them by hand.
- **Significant Data Fiduciary.** If the government names a hospital one, extra duties apply (a Data Protection
  Officer, audits, impact assessments); this checklist does not cover them.

## Sources

- The Digital Personal Data Protection Act, 2023.
- The Digital Personal Data Protection Rules, 2025 (notified 13 November 2025), Rules 3, 6–10, 14 and the Fourth Schedule.
- Indian Medical Council (Professional Conduct, Etiquette and Ethics) Regulations, 2002, regulation 1.3.1.
- CGST Act, 2017, section 36.
