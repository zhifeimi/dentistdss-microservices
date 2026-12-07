# Follow-ups: sender address, closure range, tests, Schedule e2e

Date: 2026-12-06. Follows PRs #86 (backend) and #56 (PWA). Spans
`dentistdss-microservices` (branch `feat/open-items`) and `dentistdss-pwa`
(branch `test/schedule-e2e`).

## Intent

Close the four items left open after restoring dentist availability. Mail must never use a hard-coded sender (user requirement). Creating long weekly schedules should not hold the dentist's schedule lock across dozens of calls. The new endpoints get the tests they're missing, and the Schedule page gets an automated user-flow check.

## Decisions (user)

| Item | Decision | Alternatives rejected |
|---|---|---|
| Sender address | Always the effective SMTP login `spring.mail.username` (`MAIL_USERNAME` by default); no literal fallback; startup fails if blank/invalid | Separate `MAIL_FROM` + display name: unnecessary, since the login account is the sender |
| Schedule lock | One batched lookup **after** acquiring the lock (revised after review); per-date fallback only for legacy clinic builds | Pre-lock snapshot: can be stale before the lock is acquired; repeated per-date calls on current builds: too slow |
| Missing tests | Add them; no design choice | — |
| Schedule e2e | (a) Mocked Playwright spec, run locally; CI unchanged | (b) Playwright in CI: separate follow-up after the existing suite has been run once. (c) Manual only |

## Design

### 1. Sender address (notification-service)
- `EmailService` uses `spring.mail.username` for every From address, so it cannot drift from the SMTP login. In the shipped profiles this comes from `${MAIL_USERNAME}`.
- Remove `dentistdss@gmail.com` and `noreply@dentistdss.com` and any other literal sender.
- Validate the SMTP login with both `@Email` and the mail address parser. Require one bare ASCII mailbox because the shipped config does not enable SMTPUTF8. A blank or invalid value stops the service with an error naming `spring.mail.username` / `MAIL_USERNAME`.
- Tests: each sending path uses the configured address. Startup rejects a malformed login, and a separate From override has no effect.

### 2. Closure range (clinic-service + appointment-service)
- clinic-service: `GET /clinic/{clinicId}/holidays/closures?from=yyyy-MM-dd&to=yyyy-MM-dd`, `@PreAuthorize("isAuthenticated()")` like `/closure`.
  - Returns `ApiResponse<List<ClinicClosureResponse>>`, only for dates that are closed or have special hours, ascending.
  - Per-date results come from the existing `ClinicClosureResponse.of(holidays, date)` over one `findByClinicIdOrderByHolidayDateAsc` load, so the range result always equals what `/closure` gives for each date.
  - Missing or malformed dates, `to < from`, or a span over 366 inclusive days → 400.
- appointment-service `DentistAvailabilityService.create`:
  - After acquiring the dentist schedule lock, fetch closures for the entire range in one call, before checking overlaps and writing slots.
  - A date omitted from a valid response has no holiday override. Reject malformed or duplicate entries as dependency failures, not normal hours.
  - Fall back to authenticated, validated per-date `/closure` reads only if the range route returns method-not-allowed, including the older clinic's 500 wrapper. Other dependency failures return 503; a clinic 404 is reported as an invalid clinic.
  - A single date on a closure is refused, weekly requests skip closures, and overlaps are checked under the lock.
- Booking still uses its existing per-date `/closure` check.
- There is no rollout order requirement between these services for versions that support `/closure`. Both upgrade and rollback may temporarily run a range-capable caller against a clinic pod that serves only `/closure`.

### 3. Missing tests (appointment-service)
- System admin create/block/delete happy paths.
- Clinic admin list and unblock, including unblocking a former dentist's slot.
- Controller 403 for PATIENT and RECEPTIONIST on POST/block/unblock/delete.
- 400 for an invalid POST body (missing times, `endTime` before `startTime` reaching the service).
- Assert the deserialized request fields in the controller test instead of `any()`.

### 4. Schedule e2e (PWA)
- One new spec under `tests/e2e/`, using the existing `support/authenticatedSession.ts` and `page.route` mocks for `/api/appointment/availability/**`.
- Flow, as a DENTIST: load the week; create a weekly slot; block one with a reason; unblock it; delete one. It asserts the exact method/URL/body of each call and what the page shows after each step.
- Runs with `deno task test:e2e` locally. CI is not changed.

## Non-goals
- Display name on the sender; Playwright in CI; changing booking's closure checks; real SMS/push.

## Constraints
- Separate commits/PRs per repo. Backend gate: `./mvnw --batch-mode verify -Pprod`. PWA gate: `deno task check`, `deno task test`, `deno task build`, `test ! -e node_modules`, plus the new spec via Playwright.
- Leave the user's own worktrees (e.g. `.worktrees/hero-slogan`) and main checkouts untouched.

## Builder's calls
- Range endpoint name `closures` (plural of the existing `closure`); returning only affected dates keeps responses small.
- Startup validation rather than per-send checks, so misconfiguration fails the rollout instead of individual emails.
