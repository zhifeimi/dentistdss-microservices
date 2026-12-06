# Follow-ups: sender address, closure range, tests, Schedule e2e

Date: 2026-12-06. Follows PRs #86 (backend) and #56 (PWA). Spans
`dentistdss-microservices` (branch `feat/open-items`) and `dentistdss-pwa`
(branch `test/schedule-e2e`).

## Intent

Close the four items left open after restoring dentist availability. Mail must never use a hard-coded sender (user requirement). Creating long weekly schedules should not hold the dentist's schedule lock across dozens of calls. The new endpoints get the tests they're missing, and the Schedule page gets an automated user-flow check.

## Decisions (user)

| Item | Decision | Alternatives rejected |
|---|---|---|
| Sender address | Always the SMTP account `MAIL_USERNAME` from Vault, via `app.email.from-email`; no literal fallback anywhere; startup fails if blank/invalid | Separate `MAIL_FROM` + display name: unnecessary, since the login account is the sender |
| Schedule lock | (b) New clinic-service range endpoint, called once **before** taking the lock | (a) Per-date calls moved before the lock: still ~53 calls a year |
| Missing tests | Add them; no design choice | — |
| Schedule e2e | (a) Mocked Playwright spec, run locally; CI unchanged | (b) Playwright in CI: separate follow-up after the existing suite has been run once. (c) Manual only |

## Design

### 1. Sender address (notification-service)
- `EmailService` (and any other mail sender in the service) gets its From address from `app.email.from-email`, which every profile already binds to `${MAIL_USERNAME}`. All sending paths use one resolver: plain, HTML, notification-template, verification, approval and processing-reminder emails.
- Remove `dentistdss@gmail.com` and `noreply@dentistdss.com` and any other literal sender.
- Bind and validate at startup (`@ConfigurationProperties` + `@Validated`, `@NotBlank @Email`). A blank or invalid value stops the service with an error naming `app.email.from-email` / `MAIL_USERNAME`.
- Tests: each sending path uses the configured address; context startup fails when the value is blank. Existing Spring test contexts must set a test address so they keep starting.

### 2. Closure range (clinic-service + appointment-service)
- clinic-service: `GET /clinic/{clinicId}/holidays/closures?from=yyyy-MM-dd&to=yyyy-MM-dd`, `@PreAuthorize("isAuthenticated()")` like `/closure`.
  - Returns `ApiResponse<List<ClinicClosureResponse>>`, only for dates that are closed or have special hours, ascending.
  - Per-date results come from the existing `ClinicClosureResponse.of(holidays, date)` over one `findByClinicIdOrderByHolidayDateAsc` load, so the range result always equals what `/closure` gives for each date.
  - `to < from` or a span over 366 days → 400.
- appointment-service `DentistAvailabilityService.create`:
  - Make one range call over the request's dates **before** `acquireDentistScheduleLock`.
  - Dates missing from the result are open with normal hours.
  - Feign failure or a null body → `AppointmentDependencyUnavailableException` (503), as now.
  - Behaviour is unchanged otherwise: a single date on a closure is refused, weekly requests skip closures, overlaps are checked under the lock.
- Booking's per-date `/closure` use stays as it is.
- Deploy clinic-service first; appointment-service then depends on the new endpoint.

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
