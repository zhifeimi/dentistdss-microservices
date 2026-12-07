# Backend gaps: dentist availability, honest notification channels, AI model

Date: 2026-12-06. Spans `dentistdss-microservices` (this repo) and `dentistdss-pwa`.

## Intent

An audit of the backend against the PWA found features the UI depends on but the
backend no longer provides, plus stubs that misreport success. The goal is to make
the existing UI work end to end and make the backend honest, not to add new product
scope. The user also asked for the GenAI chatbot to run on `k3.1-pro-highspeed`
with maximum reasoning effort in dev and prod.

## Approaches considered

| Option | Trade-off | Decision |
|---|---|---|
| (a) New availability API in appointment-service at `/appointment/availability/**`; update the PWA to call it | Correct ownership and naming; needs a frontend commit | **Chosen by user** |
| (b) Gateway rewrite of `/api/clinic/dentist-availability/**` to appointment-service | Backend-only, but a misleading path that bypasses clinic-service naming | Rejected |
| Integrate an SMS/push provider (e.g. Twilio, Web Push) | Needs accounts, secrets and user decisions on provider | Deferred; make channels honest instead |

## Goals

1. **Dentist availability management** (appointment-service, which already owns the
   `DentistAvailability` entity, repository and DB grants in `V3__service_roles.sql`).
   - `GET  /appointment/availability/dentist/{dentistId}?startDate&endDate` → list
   - `POST /appointment/availability` → list of created slots (one for a single
     date, one per week for a recurring request)
   - `PUT  /appointment/availability/{id}/block` with JSON body `{ "reason": "..." }`
   - `PUT  /appointment/availability/{id}/unblock`
   - `DELETE /appointment/availability/{id}`
   - Request shape matches what the PWA already sends: `dentistId, clinicId,
     dayOfWeek (0=Sun..6=Sat), startTime, endTime, isRecurring, effectiveFrom,
     effectiveUntil`. Response includes `id, dentistId, clinicId, date,
     dayOfWeek, startTime, endTime, isBlocked, blockReason, isActive`, plus the
     legacy `isRecurring/effectiveFrom/effectiveUntil` fields the PWA reads.
   - Authorization (from the gateway-verified JWT via `AppointmentActor`):
     - DENTIST: only their own slots, only in their own clinic.
     - CLINIC_ADMIN: slots of dentists in their own clinic (writes and reads).
     - RECEPTIONIST: read-only for dentists in their own clinic.
     - SYSTEM_ADMIN: any.
     - Patients: no access.
   - Validation: `endTime > startTime`; recurring range ≤ 1 year (default 3 months
     when `effectiveUntil` is missing, matching the deleted implementation); no
     overlap with the dentist's existing slots on the same date (409); dates in the
     past are rejected; single-date requests on a clinic closure are rejected and
     recurring requests skip closure dates.
   - Deleting a slot that has an active (non-cancelled) appointment inside it is
     rejected with 409; blocking is allowed (it only stops new bookings).
2. **Notification channels**: SMS and PUSH are no longer reported as sent.
   Creation of an SMS/PUSH notification is rejected with 400 ("channel not
   configured"), and any already-stored SMS/PUSH notification picked up by the
   scheduler is marked `FAILED`, not `SENT`.
3. **Email recipient fallback**: if the user's email cannot be resolved the
   notification is marked `FAILED`; no mail goes to `user{id}@example.com`. Plain
   emails use the configured from-address instead of a hard-coded one.
4. **GenAI reasoning effort**: `reasoning_effort: max` in every genai-service
   profile and in both Helm environments and Compose. The model name keeps coming
   from `OPENAI_MODEL` in Vault (user decision, 2026-12-06): the user sets
   `k3.1-pro-highspeed` there; the code and chart do not pin or default it.
5. **PWA**: schedule calls move to `/api/appointment/availability/**`; the dentist
   Patient records page calls `/api/clinical-records/note/dentist/{id}`; the
   receptionist Patients page calls `/api/clinic/{clinicId}/patients` (the clinical
   notes clinic endpoint is SYSTEM_ADMIN-only). Dead calls to removed availability
   paths are deleted.

## Non-goals

- Real SMS or push delivery.
- Restoring the other dead PWA calls (`/clinic/services/all`, `/clinic/dentists/all`,
  `/auth/signup/verify`); they have no UI callers.
- Changing slot-checking logic used by booking (`GET /appointment/available-slots`).
- Schema changes; the existing `dentist_availability` table and grants suffice.

## Anti-goals

- Any path where a dentist or admin can read or modify another clinic's schedule.
- Silently marking undelivered notifications as delivered.

## Constraints

- Downstream services trust the gateway-verified JWT; authorization must use
  `AppointmentActor`, never request body IDs alone.
- Separate commits per repository; user-owned uncommitted changes in both repos
  (backend file-mode changes, PWA redesign work) must not be staged.
- Backend quality gate: `./mvnw --batch-mode --no-transfer-progress verify -Pprod`.
  PWA gate: `deno task check`, `deno task test`, `deno task build`.

## Builder's calls (not user decisions)

- **Reasoning config**: a new `OPENAI_REASONING_EFFORT` defaults to `max` (Spring AI
  `spring.ai.openai.chat.reasoning-effort`; the OpenAI SDK passes unknown values
  through). Helm sets it as plain env on genai-service. `OPENAI_MODEL` handling
  (Vault slice, required in Compose/`deploy.sh`, no default) is unchanged.
- Reasoning tokens count toward `max_tokens`, so the default `OPENAI_MAX_TOKENS`
  rises from 4096 to 32768, and the default temperature becomes 1.0 because
  K3.1 reasoning models run at fixed sampling. Both remain env-overridable.
- Verifying that a dentist belongs to the actor's clinic uses the existing
  user-profile/clinic Feign clients in appointment-service.
