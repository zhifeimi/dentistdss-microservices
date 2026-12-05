# Backend Gaps Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Restore dentist availability management, make SMS/PUSH/email notification outcomes honest, set GenAI reasoning effort to `max` (model name stays in Vault), and point the PWA at the right endpoints.

**Architecture:** A new `DentistAvailabilityService` + controller in appointment-service (which already owns the entity, repository and DB grants) exposed at `/appointment/availability/**`, reached through the existing `/api/appointment/**` gateway route. Notification-service rejects unconfigured channels and marks undeliverable notifications `FAILED`. GenAI reasoning effort becomes an env-defaulted Spring AI property and plain Helm env; the model name stays sourced from Vault. The PWA changes only its service-layer paths and mappings.

**Tech Stack:** Java 21, Spring Boot 4.1 (MVC in appointment-service, WebFlux in notification/genai), Spring AI 2.0.2 OpenAI starter, JUnit 5 + Mockito + spring-security-test; React 19 + Vitest under Deno.

**Spec:** `docs/superpowers/specs/2026-12-06-backend-gaps-design.md`

## Global Constraints

- Backend work on branch `feat/backend-gaps` in `dentistdss-microservices/`; PWA work on branch `feat/schedule-endpoints` in `dentistdss-pwa/`.
- Never stage user-owned changes: in the backend, ~130 files have file-mode-only changes plus untracked `.claude/`, `CONTEXT.md`, `docs/adr/`; in the PWA, many redesign files are modified. Always `git add <explicit paths>`; never `git add -A`/`.`/`-u`.
- Authorization uses `AppointmentActor.from(jwt)` only; body `dentistId`/`clinicId` are checked against it, never trusted.
- Reasoning effort exactly `max`. Do NOT change any `OPENAI_MODEL` handling (YAML `${OPENAI_MODEL}` with no default, Vault secret slice, Compose/`deploy.sh` required checks, seed script) — user decision: the model name comes from Vault.
- Backend gate: `./mvnw --batch-mode --no-transfer-progress verify -Pprod`. PWA gate: `deno task check && deno task test && deno task build && test ! -e node_modules`.

## Review Focus

1. CLINIC_ADMIN passing a dentist from another clinic with their own `clinicId` must get 403 (dentist membership check), tested in Task 1.
2. Block/unblock/delete by id of a slot in another clinic must get 403, not 404-leak or success, tested in Task 1.
3. Recurring request whose range contains a clinic closure skips that date instead of failing, tested in Task 1.
4. A stored SMS/PUSH notification processed by the scheduler ends `FAILED` with no `sentAt`, tested in Task 3.
5. Clinic-service outage during create surfaces as 503 (`AppointmentDependencyUnavailableException`), not 500 or silent creation, tested in Task 1.

---

### Task 1: Availability service (appointment-service)

**Files:**
- Create: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/dto/DentistAvailabilityRequest.java`
- Create: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/dto/DentistAvailabilityResponse.java`
- Create: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/dto/BlockAvailabilityRequest.java`
- Create: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/client/ClinicDentistResponse.java`
- Create: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/service/DentistAvailabilityService.java`
- Modify: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/client/ClinicServiceClient.java` (add dentists call)
- Test: `appointment-service/src/test/java/press/mizhifei/dentist/appointment/service/DentistAvailabilityServiceTest.java`

**Interfaces:**
- Produces:
  - `record DentistAvailabilityRequest(@NotNull Long dentistId, @NotNull Long clinicId, Integer dayOfWeek /*0=Sun..6=Sat, required when isRecurring*/, @NotNull LocalTime startTime, @NotNull LocalTime endTime, Boolean isRecurring, LocalDate effectiveFrom, LocalDate effectiveUntil)`
  - `record DentistAvailabilityResponse(Integer id, Long dentistId, Long clinicId, LocalDate date, Integer dayOfWeek, String dayName, LocalTime startTime, LocalTime endTime, Boolean isBlocked, String blockReason, Boolean isActive, Boolean isRecurring, LocalDate effectiveFrom, LocalDate effectiveUntil)` — `effectiveFrom = effectiveUntil = date`, `isRecurring = false`, `isActive = !isBlocked`, `dayOfWeek = date.getDayOfWeek().getValue() % 7`.
  - `record BlockAvailabilityRequest(@NotBlank @Size(max = 255) String reason)`
  - `record ClinicDentistResponse(Long id)` and in `ClinicServiceClient`: `@GetMapping("/{clinicId}/dentists") ApiResponse<List<ClinicDentistResponse>> getClinicDentists(@PathVariable("clinicId") Long clinicId);`
  - `DentistAvailabilityService` methods (all take `AppointmentActor actor` last):
    - `List<DentistAvailabilityResponse> list(Long dentistId, LocalDate startDate, LocalDate endDate, AppointmentActor actor)`
    - `List<DentistAvailabilityResponse> create(DentistAvailabilityRequest request, AppointmentActor actor)`
    - `DentistAvailabilityResponse block(Integer id, String reason, AppointmentActor actor)`
    - `DentistAvailabilityResponse unblock(Integer id, AppointmentActor actor)`
    - `void delete(Integer id, AppointmentActor actor)`

**Rules the tests pin** (constructor deps: `DentistAvailabilityRepository`, `AppointmentRepository`, `ClinicServiceClient`, `Clock`; add a `Clock` bean `Clock.systemDefaultZone()` in a config class if none exists):
- Write access (`create/block/unblock/delete`): SYSTEM_ADMIN any; DENTIST only when `dentistId == actor.userId()` and `clinicId == actor.requiredClinicId()`; CLINIC_ADMIN only when `clinicId == actor.requiredClinicId()` **and** the dentist is in `getClinicDentists(clinicId)`; everyone else `AccessDeniedException`. For id-based ops the slot's stored `dentistId/clinicId` are checked; a missing id → `AppointmentNotFoundException`.
- Read access (`list`): as write, plus RECEPTIONIST for dentists in their clinic. Non-admin reads filter by `actor.requiredClinicId()` via `findByDentistIdAndClinicIdAndAvailableDateBetween`; SYSTEM_ADMIN uses `findByDentistIdAndAvailableDateBetween`. `endDate < startDate` or span > 366 days → `InvalidAppointmentRequestException`.
- `create`: `endTime` must be after `startTime`; `effectiveFrom` defaults to today (from `Clock`) and must not be in the past; non-recurring → one slot on `effectiveFrom`; recurring → `dayOfWeek` required (0–6), dates = each matching weekday from `effectiveFrom` through `effectiveUntil` (default `effectiveFrom + 3 months`), range ≤ 1 year, else `InvalidAppointmentRequestException`. Call `appointmentRepository.acquireDentistScheduleLock(dentistId)` first. For each date: `getClosure(clinicId, date.toString())`; Feign failure / null body → `AppointmentDependencyUnavailableException`; closed or `!closure.allows(start,end)` → skip for recurring, `InvalidAppointmentRequestException` for single. Any overlap with an existing slot from `findByDentistIdAndAvailableDate` (`existing.start < new.end && new.start < existing.end`) → `AppointmentConflictException` and nothing saved. If every recurring date was skipped → `InvalidAppointmentRequestException("No bookable dates in range")`. Save with `saveAll`.
- `block` sets `isBlocked=true, blockReason=reason`; `unblock` clears both.
- `delete`: if `appointmentRepository.findConflictingAppointments(dentistId, date, start, end, List.of(CANCELLED, COMPLETED, NO_SHOW, RESCHEDULED))` is non-empty → `AppointmentConflictException`; otherwise delete.

- [ ] **Step 1: Write failing tests** in `DentistAvailabilityServiceTest` (Mockito, fixed `Clock` at `2026-12-07T09:00` local; Monday). Test names and key assertions:
  - `dentistCreatesSingleSlotForSelf` — request(dentist 7, clinic 3, 2026-12-08, 09:00–12:00, isRecurring false), actor DENTIST(7, clinic 3), open closure → one saved slot with those fields.
  - `recurringCreateSkipsClosedDates` — Mondays 2026-12-07..2026-12-28, closure closed on 2026-12-21 → 3 slots saved, none on 12-21.
  - `rejectsOverlapWithExistingSlot` — existing 10:00–11:00 on the date → `AppointmentConflictException`, `saveAll` never called.
  - `rejectsEndBeforeStart`, `rejectsPastEffectiveFrom`, `rejectsRecurringRangeOverOneYear` → `InvalidAppointmentRequestException`.
  - `dentistCannotCreateForAnotherDentist` → `AccessDeniedException`.
  - `clinicAdminCannotScheduleDentistOutsideClinic` — `getClinicDentists(3)` returns ids [8] only, request dentist 7 → `AccessDeniedException`.
  - `clinicAdminSchedulesOwnClinicDentist` — ids [7] → saved.
  - `receptionistCanListButNotCreate`.
  - `patientCannotList` → `AccessDeniedException`.
  - `blockSlotOfOtherClinicIsDenied` — slot clinic 9, actor CLINIC_ADMIN clinic 3 → `AccessDeniedException`, `save` never called.
  - `blockAndUnblockToggleFields`.
  - `deleteRejectedWhenActiveAppointmentInside` → `AppointmentConflictException`; `deleteRemovesFreeSlot` → `delete` called.
  - `clinicServiceOutageSurfacesAsDependencyUnavailable` — `getClosure` throws `FeignException` → `AppointmentDependencyUnavailableException`.
- [ ] **Step 2: Run** `./mvnw -pl appointment-service -am -Dtest=DentistAvailabilityServiceTest -Dsurefire.failIfNoSpecifiedTests=false test` — expect compilation failure / FAIL.
- [ ] **Step 3: Implement** the DTOs, client addition and service per the rules above.
- [ ] **Step 4: Run** the same command — expect PASS.
- [ ] **Step 5: Commit** `git add <the files above> && git commit -m "feat(appointment): restore dentist availability management service"`

### Task 2: Availability controller (appointment-service)

**Files:**
- Create: `appointment-service/src/main/java/press/mizhifei/dentist/appointment/controller/DentistAvailabilityController.java`
- Test: `appointment-service/src/test/java/press/mizhifei/dentist/appointment/controller/DentistAvailabilityControllerSecurityTest.java` (copy the setup pattern of `AppointmentControllerSecurityTest`: `SpringExtension`, `AppointmentSecurityConfig`, mocked service, `jwt()` post-processor)

**Interfaces:**
- Consumes: `DentistAvailabilityService` from Task 1.
- Produces (base `@RequestMapping("/appointment/availability")`, all return `ResponseEntity<ApiResponse<…>>`):
  - `GET /dentist/{dentistId}?startDate&endDate` (ISO dates) — `@PreAuthorize("hasAnyRole('DENTIST','RECEPTIONIST','CLINIC_ADMIN','SYSTEM_ADMIN')")`
  - `POST ""` with `@Valid DentistAvailabilityRequest` — `hasAnyRole('DENTIST','CLINIC_ADMIN','SYSTEM_ADMIN')`
  - `PUT /{id}/block` with `@Valid BlockAvailabilityRequest` body — same roles
  - `PUT /{id}/unblock` — same roles
  - `DELETE /{id}` — same roles; returns `ApiResponse.successMessage("Availability deleted")` if that factory exists, else `success(null)`.

- [ ] **Step 1: Write failing tests**: `patientCannotReadAvailability` (403, service never called); `receptionistCannotCreateAvailability` (403); `dentistCreateUsesJwtActor` (200; captor shows actor userId/clinic from JWT, not from forged `X-User-ID` headers); `blockRequiresReasonBody` (empty reason → 400); `unauthenticatedRequestIsRejected` (401).
- [ ] **Step 2: Run** `./mvnw -pl appointment-service -am -Dtest=DentistAvailabilityControllerSecurityTest -Dsurefire.failIfNoSpecifiedTests=false test` — FAIL.
- [ ] **Step 3: Implement** the controller.
- [ ] **Step 4: Run** `./mvnw -pl appointment-service -am test` — PASS (whole module).
- [ ] **Step 5: Commit** `feat(appointment): expose dentist availability API`

### Task 3: Honest notification outcomes (notification-service)

**Files:**
- Modify: `notification-service/src/main/java/press/mizhifei/dentist/notification/service/NotificationService.java:44-128`
- Modify: `notification-service/src/main/java/press/mizhifei/dentist/notification/service/EmailService.java:35-70`
- Test: `notification-service/src/test/java/press/mizhifei/dentist/notification/service/NotificationDeliveryTest.java`, `.../service/EmailServiceTest.java`

**Rules:**
- In `createNotification`, after resolving the type (direct or from template): if type is `SMS` or `PUSH` throw `new ResponseStatusException(HttpStatus.BAD_REQUEST, "Notification channel " + type + " is not configured")` before saving. An unknown `type` string also → 400 (catch `IllegalArgumentException` from `valueOf`).
- In `sendNotificationAsync`, `SMS`/`PUSH` → status `FAILED`, `sentAt` stays null, log a warning; no `// TODO` remains.
- `EmailService.sendEmail(Long userId, …)`: if the contact lookup throws or returns blank, throw `EmailSendException("No email address for user " + userId)`; delete the `user{id}@example.com` fallback (the caller already marks `FAILED`). `sendSimpleEmail` uses `fromEmail` (with `noreply@dentistdss.com` only when `fromEmail` is blank), same as HTML.

- [ ] **Step 1: Write failing tests**: `smsNotificationIsRejectedAtCreation` (400 status, repository `save` never called); `templateResolvingToPushIsRejected`; `storedSmsNotificationIsMarkedFailedNotSent` (status FAILED, `sentAt` null); `emailWithoutResolvableAddressIsMarkedFailed` (EmailService throws → FAILED); `EmailServiceTest.missingContactDoesNotSendToFallbackAddress` (`mailSender.send` never called, `EmailSendException` thrown); `EmailServiceTest.plainEmailUsesConfiguredFromAddress` (set field via `ReflectionTestUtils`).
- [ ] **Step 2: Run** `./mvnw -pl notification-service -am -Dtest='NotificationDeliveryTest,EmailServiceTest' -Dsurefire.failIfNoSpecifiedTests=false test` — FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -pl notification-service -am test` — PASS.
- [ ] **Step 5: Commit** `fix(notification): stop reporting undelivered SMS, push and email as sent`

### Task 4: GenAI reasoning effort

**Files:**
- Modify: `genai-service/src/main/resources/application.yml`, `application-docker.yml`, `application-prod.yml` (the `spring.ai.openai.chat` block in each)
- Modify: `deploy/chart/values.yaml` (`services.genai-service.env`), `deploy/.env.example`, `deploy/compose.yml` (genai env), `README.md` (env example block near line 247)
- Test: `genai-service/src/test/java/press/mizhifei/dentist/genai/ModelConfigurationYamlTest.java`

**Values (each profile's `spring.ai.openai.chat` block; leave `model: ${OPENAI_MODEL}` exactly as is):**
```yaml
reasoning-effort: ${OPENAI_REASONING_EFFORT:max}
temperature: ${OPENAI_TEMPERATURE:1.0}
max-tokens: ${OPENAI_MAX_TOKENS:32768}
```
- Helm `services.genai-service.env`: add `OPENAI_REASONING_EFFORT: max` (dev and prod share `values.yaml`). Do not add or move `OPENAI_MODEL`.
- Compose genai env: `OPENAI_REASONING_EFFORT: ${OPENAI_REASONING_EFFORT:-max}`. `.env.example`: add `OPENAI_REASONING_EFFORT=max`. Leave every `OPENAI_MODEL` line untouched.

- [ ] **Step 1: Write failing test** `ModelConfigurationYamlTest` (SnakeYAML, as in `admin-server/.../ConfigurationYamlTest.java`): for each of the three files assert `spring.ai.openai.chat.model == "${OPENAI_MODEL}"` (unchanged), `reasoning-effort == "${OPENAI_REASONING_EFFORT:max}"`, `temperature == "${OPENAI_TEMPERATURE:1.0}"`, `max-tokens == "${OPENAI_MAX_TOKENS:32768}"`; plus `sdkPassesMaxReasoningThrough` — `com.openai.models.ReasoningEffort.of("max").asString()` equals `"max"`.
- [ ] **Step 2: Run** `./mvnw -pl genai-service -am -Dtest=ModelConfigurationYamlTest -Dsurefire.failIfNoSpecifiedTests=false test` — FAIL.
- [ ] **Step 3: Edit** the YAML, chart, compose, scripts and docs.
- [ ] **Step 4: Run** the test (PASS) and:
  `docker compose --env-file deploy/.env.example --file deploy/compose.yml config --quiet`;
  `helm template dentistdss deploy/chart --namespace dev-dentistdss --values deploy/chart/values-dev.yaml | grep -A1 OPENAI_REASONING_EFFORT` and the same for prod (expect `max`); `helm lint` both; `bash -n deploy/scripts/*.sh`.
- [ ] **Step 5: Commit** `feat(genai): run chat with max reasoning effort`

### Task 5: PWA endpoint fixes (`dentistdss-pwa/`)

**Files:**
- Modify: `src/services/clinic.ts:55-205`, `src/hooks/schedule/scheduleApi.ts:44-70`
- Test: `tests/unit/clinicScheduleApi.test.ts` (mock `src/services/config` default export like `tests/unit/clinicAdminApi.test.ts`)

**Changes:**
- Availability calls → `/api/appointment/availability/dentist/{id}` (GET, params), `/api/appointment/availability` (POST, returns `DentistAvailability[]`), `/api/appointment/availability/{id}/block` (PUT `{ reason }`), `/{id}/unblock` (PUT), `/{id}` (DELETE). Delete `getDentistAvailabilityByDate` and the availability `getAvailableSlots` (no callers).
- `createAvailabilitySlot` returns the first created slot (the hook refreshes the list afterwards).
- `getDentistPatientRecords(dentistId)` → `GET /api/clinical-records/note/dentist/{dentistId}`, mapped to `{ id, patientName, lastVisit: (signedAt ?? createdAt)?.slice(0, 10), treatment: treatmentPerformed ?? diagnosis }`.
- `getClinicPatientRecords(clinicId)` → `GET /api/clinic/{clinicId}/patients` (fields already match `PatientsPage`).

- [ ] **Step 1: Write failing tests**: `availability calls target appointment-service` (each method → expected method+URL+body); `createAvailabilitySlot returns first created slot`; `dentist patient records map clinical notes`; `clinic patient records use clinic patients endpoint`.
- [ ] **Step 2: Run** `deno run --allow-read --allow-write --allow-run scripts/deno-tool.ts vitest --run tests/unit/clinicScheduleApi.test.ts` — FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the test (PASS), then `deno task check && deno task test && deno task build && test ! -e node_modules`.
- [ ] **Step 5: Commit** (explicit paths only) `fix(dashboard): call restored availability and clinical-records endpoints`

### Task 6: Whole-branch verification

- [ ] Backend: `./mvnw --batch-mode --no-transfer-progress verify -Pprod` — BUILD SUCCESS.
- [ ] Deployment contracts from `AGENTS.md` (compose config, helm lint/template dev+prod, `bash -n`).
- [ ] PWA gate (Task 5 step 4) green on the final branch.
- [ ] `git status` in both repos shows only the user's pre-existing changes outside the commits.
