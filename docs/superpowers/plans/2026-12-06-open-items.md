# Open Items Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Configured-only mail sender, a batched clinic closure lookup under the schedule lock, the missing availability tests, and a mocked Schedule e2e spec.

**Architecture:** notification-service validates `spring.mail.username` at startup and uses it for every send. clinic-service adds a range variant of its existing closure endpoint, reusing `ClinicClosureResponse.of`. appointment-service fetches the range after acquiring the dentist lock and falls back to the date endpoint only when an older clinic pod does not serve the range route. The PWA gets one Playwright spec that mocks the availability API.

**Tech Stack:** Java 25 / Spring Boot 4.1 (WebFlux in notification-service, MVC elsewhere), OpenFeign, JUnit 5 + Mockito; React 19 + Playwright under Deno.

**Spec:** `docs/superpowers/specs/2026-12-06-open-items-design.md`

## Global Constraints

- Backend worktree `/Users/zhifeimi/Projects/dentistdss/.worktrees/open-items` (branch `feat/open-items`); PWA worktree `/Users/zhifeimi/Projects/dentistdss/.worktrees/schedule-e2e` (branch `test/schedule-e2e`). Never touch the main checkouts or `.worktrees/hero-slogan`.
- `git add` explicit paths only.
- No literal sender address anywhere in notification-service main code.
- Range endpoint: `GET /clinic/{clinicId}/holidays/closures?from=yyyy-MM-dd&to=yyyy-MM-dd`, `isAuthenticated()`, returns only closed/special-hours dates ascending, 400 when `to < from` or the span (inclusive) exceeds 366 days.
- Backend gate `./mvnw --batch-mode --no-transfer-progress verify -Pprod`; PWA gate `deno task check && deno task test && deno task build < /dev/null && test ! -e node_modules`; Deno only, never npm.

## Review Focus

1. A request range containing no holidays returns `[]`, so appointment-service applies no holiday override. Tested in Task 2 and Task 3.
2. A special-hours (not closed) holiday inside a weekly range: a slot outside the hours is skipped, a slot inside is created, tested in Task 3.
3. Range result for a recurring holiday (annual) matches `/closure` for the same date, tested in Task 2.
4. notification-service test contexts still start (they need a test sender), and a blank sender fails startup, tested in Task 1.
5. The e2e spec fails if the page calls a wrong URL (unmatched `/api/**` calls are rejected), tested in Task 5.

---

### Task 1: Configured sender only (notification-service)

**Files:**
- Create: `notification-service/src/main/java/press/mizhifei/dentist/notification/config/EmailProperties.java`
- Modify: `notification-service/src/main/java/press/mizhifei/dentist/notification/service/EmailService.java` (lines 32-33, 86-90, 178, 232)
- Modify: the `@SpringBootApplication` class to enable `EmailProperties`, remove the separate From property from the application YAMLs, and supply `MAIL_USERNAME=test-sender@example.test` in the existing web test contexts.
- Test: `.../service/EmailServiceTest.java` (update), `.../config/EmailPropertiesValidationTest.java` (new, `ApplicationContextRunner`)

**Interfaces:**
- Produces: `@Validated @ConfigurationProperties("spring.mail") record EmailProperties(@Email String username)`, with additional validation using the mail address parser and ASCII checks. `EmailService` constructor-injects it and every `setFrom` uses `emailProperties.username()`.

- [ ] **Step 1: Write failing tests**
  - `EmailServiceTest`: `everySendPathUsesConfiguredSender` — call `sendEmail(to, s, b, false)`, `sendEmail(to, s, b, true)`, `sendVerificationCode`, `sendProcessingReminderEmail`, `sendSystemAdminApprovalEmail`, `sendNotificationEmail`; capture `SimpleMailMessage`/`MimeMessage` and assert From is `sender@clinic.test` each time.
  - `EmailPropertiesValidationTest`: blank, missing and malformed `spring.mail.username` values fail startup, including values the mail parser rejects; a legacy From override cannot change the sender.
  - Remove/replace tests asserting the `noreply@dentistdss.com` fallback.
- [ ] **Step 2: Run** `./mvnw -pl notification-service -am -Dtest='EmailServiceTest,EmailPropertiesValidationTest' -Dsurefire.failIfNoSpecifiedTests=false test` — FAIL.
- [ ] **Step 3: Implement**; `grep -rnE '@(gmail|dentistdss)\.com|noreply@' notification-service/src/main` must print nothing.
- [ ] **Step 4: Run** `./mvnw -pl notification-service -am test` — PASS.
- [ ] **Step 5: Commit** `fix(notification): send only from the configured SMTP account`

### Task 2: Closure range endpoint (clinic-service)

**Files:**
- Modify: `clinic-service/src/main/java/press/mizhifei/dentist/clinic/controller/HolidayController.java` (next to `closure`, ~line 85)
- Test: `clinic-service/src/test/java/press/mizhifei/dentist/clinic/controller/HolidayControllerTest.java`

**Interfaces:**
- Produces: `GET /clinic/{clinicId}/holidays/closures?from&to` (ISO dates) → `ApiResponse<List<ClinicClosureResponse>>`; each element is `ClinicClosureResponse.of(holidays, date)` for dates where `closed()` or special hours apply; ascending; holidays loaded once via `holidayRepository.findByClinicIdOrderByHolidayDateAsc(clinicId)`. Invalid range → 400 `ApiResponse.error("Invalid date range")`.

- [ ] **Step 1: Write failing tests** (same style as the existing `/closure` tests): `closuresReturnsOnlyAffectedDatesAscending` (affected dates include both bounds; normal days omitted); `closuresMatchesSingleDateClosureForRecurringHoliday`; `closuresEmptyWhenNoHolidays`; 400 for missing, malformed, reversed and oversized ranges; 401 without authentication.
- [ ] **Step 2: Run** `./mvnw -pl clinic-service -am -Dtest=HolidayControllerTest -Dsurefire.failIfNoSpecifiedTests=false test` — FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -pl clinic-service -am test` — PASS.
- [ ] **Step 5: Commit** `feat(clinic): return clinic closures for a date range`

### Task 3: One batched closure lookup under the lock (appointment-service)

**Files:**
- Modify: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/client/ClinicServiceClient.java`
- Modify: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/service/DentistAvailabilityService.java` (`create`, ~lines 105-150)
- Test: `appointment-service/src/test/java/press/mizhifei/dentist/appointment/service/DentistAvailabilityServiceTest.java`

**Interfaces:**
- Consumes: Task 2 endpoint.
- Produces: `@GetMapping("/{clinicId}/holidays/closures") ApiResponse<List<ClinicClosureResponse>> getClosures(@PathVariable("clinicId") Long clinicId, @RequestParam("from") String from, @RequestParam("to") String to);`
- `create`: after validation and membership, acquire the schedule lock and fetch `getClosures(clinicId, first target date, last target date)` once. Reject malformed rows; omitted dates have no holiday override. On an unsupported range route, read and validate each scheduled date via `getClosure` rather than failing a mixed-version rollout.

- [ ] **Step 1: Update/write tests:** Confirm a single range read after locking, fail-closed behavior for malformed data and outages, and per-date fallback only on an unsupported range route. Exercise the authenticated Feign contract and decode full closures and special hours over HTTP.
- [ ] **Step 2: Run** `./mvnw -pl appointment-service -am -Dtest=DentistAvailabilityServiceTest -Dsurefire.failIfNoSpecifiedTests=false test` — FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -pl appointment-service -am test` — PASS.
- [ ] **Step 5: Commit** `fix(appointment): validate closures under the schedule lock`

### Task 4: Missing availability tests (appointment-service, tests only)

**Files:**
- Test: `.../service/DentistAvailabilityServiceTest.java`, `.../controller/DentistAvailabilityControllerSecurityTest.java`

- [ ] **Step 1: Add tests** (production code should need no change; if one fails, stop and report rather than changing behaviour):
  - Service: `systemAdminCreatesBlocksAndDeletes` (member dentist); `clinicAdminListsOwnClinicSlots` (uses `findByDentistIdAndClinicIdAndAvailableDateBetween` with actor clinic); `clinicAdminUnblocksFormerDentistsSlot` (no `getClinicDentists` call).
  - Controller: parameterized `patientAndReceptionistCannotWrite` over POST, PUT block, PUT unblock, DELETE × {PATIENT, RECEPTIONIST} → 403 and service never called; `createWithMissingTimesReturns400`; `dentistCreateUsesJwtActor` asserts the deserialized request (`dentistId`, `clinicId`, `startTime`, `endTime`, `isRecurring`, `effectiveFrom`) via `ArgumentCaptor` instead of `any()`.
- [ ] **Step 2: Run** `./mvnw -pl appointment-service -am test` — PASS.
- [ ] **Step 3: Commit** `test(appointment): cover remaining availability roles and validation`

### Task 5: Schedule e2e spec (PWA)

**Files:**
- Create: `tests/e2e/schedule.spec.ts`
- Read for patterns: `tests/e2e/support/authenticatedSession.ts` (`mockAuthenticatedSession(page, user)`), `tests/e2e/dashboard-roles-fixed.spec.ts`, `src/pages/DashboardPages/Schedule/**`, `src/hooks/useSchedule.ts`, `src/hooks/schedule/scheduleApi.ts`.

**Flow** (DENTIST `{ id: 7, clinicId: 3 }`, an in-memory slot list served by `page.route('**/api/appointment/availability/**')`; any other unmatched `**/api/**` request fails the test):
1. Open `/schedule`; the week loads via `GET /api/appointment/availability/dentist/7?startDate=…&endDate=…`; seeded slot visible.
2. Create a weekly slot through the page's dialog → `POST /api/appointment/availability` body contains `dentistId: 7, clinicId: 3, isRecurring: true`, the chosen times; new slot appears after reload.
3. Block a slot with reason "Staff meeting" → `PUT …/{id}/block` body `{ reason: "Staff meeting" }`; slot shows blocked.
4. Unblock → `PUT …/{id}/unblock`; slot shows available.
5. Delete → `DELETE …/{id}`; slot gone.

- [ ] **Step 1: Write the spec**, using roles/labels/text the page already renders (no new test IDs unless unavoidable; if needed, add minimal `data-testid`s and note them).
- [ ] **Step 2: Run** `deno task test:e2e:install` if browsers are missing, then `deno run --allow-read --allow-write --allow-run scripts/deno-tool.ts playwright test tests/e2e/schedule.spec.ts` (append `< /dev/null` if a permission prompt appears) — PASS. Show it fails when one URL in the route handler is changed (then revert).
- [ ] **Step 3: Run** the PWA gate — PASS.
- [ ] **Step 4: Commit** `test(e2e): cover the dentist schedule flow`

### Task 6: Verify, review, PRs

- [ ] Backend gate on the final branch; PWA gate + the new spec.
- [ ] Whole-branch review; fix wave if needed.
- [ ] Push both branches; open PRs (backend first; PWA PR notes it is test-only and independent).
