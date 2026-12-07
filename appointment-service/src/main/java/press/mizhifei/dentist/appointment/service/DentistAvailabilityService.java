package press.mizhifei.dentist.appointment.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import press.mizhifei.dentist.appointment.client.ClinicClosureResponse;
import press.mizhifei.dentist.appointment.client.ClinicDentistResponse;
import press.mizhifei.dentist.appointment.client.ClinicServiceClient;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityRequest;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityResponse;
import press.mizhifei.dentist.appointment.exception.AppointmentConflictException;
import press.mizhifei.dentist.appointment.exception.AppointmentDependencyUnavailableException;
import press.mizhifei.dentist.appointment.exception.AppointmentNotFoundException;
import press.mizhifei.dentist.appointment.exception.InvalidAppointmentRequestException;
import press.mizhifei.dentist.appointment.model.AppointmentStatus;
import press.mizhifei.dentist.appointment.model.DentistAvailability;
import press.mizhifei.dentist.appointment.repository.AppointmentRepository;
import press.mizhifei.dentist.appointment.repository.DentistAvailabilityRepository;
import press.mizhifei.dentist.appointment.security.AppointmentActor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.BooleanNode;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Manages dentist availability windows (creation, listing, blocking, and deletion).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DentistAvailabilityService {

    private static final long MAX_LIST_SPAN_DAYS = 366;
    private static final int DEFAULT_RECURRING_MONTHS = 3;
    private static final int MAX_RECURRING_YEARS = 1;
    private static final List<AppointmentStatus> NON_BLOCKING_STATUSES_FOR_DELETE = List.of(
            AppointmentStatus.CANCELLED,
            AppointmentStatus.COMPLETED,
            AppointmentStatus.NO_SHOW);

    private final DentistAvailabilityRepository availabilityRepository;
    private final AppointmentRepository appointmentRepository;
    private final ClinicServiceClient clinicServiceClient;
    private final Clock clock;
    private final JsonMapper jsonMapper;

    @Transactional(readOnly = true)
    public List<DentistAvailabilityResponse> list(
            Long dentistId,
            LocalDate startDate,
            LocalDate endDate,
            AppointmentActor actor) {
        boolean systemAdmin = actor.isSystemAdmin();
        Long scopedClinicId = null;
        if (!systemAdmin) {
            if (actor.isClinicStaff()) {
                scopedClinicId = actor.requiredClinicId();
            } else if (actor.isDentist()) {
                if (!Objects.equals(dentistId, actor.userId())) {
                    throw new AccessDeniedException("Dentists may only view their own availability");
                }
                scopedClinicId = actor.requiredClinicId();
            } else {
                throw new AccessDeniedException("Availability access is denied");
            }
        }
        if (endDate.isBefore(startDate)) {
            throw new InvalidAppointmentRequestException(
                    "End date must not be before start date");
        }
        if (ChronoUnit.DAYS.between(startDate, endDate) > MAX_LIST_SPAN_DAYS) {
            throw new InvalidAppointmentRequestException(
                    "Date range must not exceed 366 days");
        }

        List<DentistAvailability> slots = systemAdmin
                ? availabilityRepository.findByDentistIdAndAvailableDateBetween(
                        dentistId, startDate, endDate)
                : availabilityRepository.findByDentistIdAndClinicIdAndAvailableDateBetween(
                        dentistId, scopedClinicId, startDate, endDate);
        return slots.stream()
                .sorted(Comparator.comparing(DentistAvailability::getAvailableDate)
                        .thenComparing(DentistAvailability::getStartTime))
                .map(DentistAvailabilityResponse::from)
                .toList();
    }

    @Transactional
    public List<DentistAvailabilityResponse> create(
            DentistAvailabilityRequest request,
            AppointmentActor actor) {
        requireWriteRole(actor);
        authorizeWriteScope(
                request.dentistId(),
                request.clinicId(),
                actor);

        if (!request.endTime().isAfter(request.startTime())) {
            throw new InvalidAppointmentRequestException("End time must be after start time");
        }
        boolean recurring = Boolean.TRUE.equals(request.isRecurring());
        List<LocalDate> targetDates = resolveTargetDates(request, recurring);

        verifyDentistMembershipForCreate(request.dentistId(), request.clinicId(), actor);

        appointmentRepository.acquireDentistScheduleLock(request.dentistId());
        Map<LocalDate, ClinicClosureResponse> closuresByDate = fetchClosuresByDate(request.clinicId(), targetDates);

        List<DentistAvailability> toSave = new ArrayList<>();
        for (LocalDate date : targetDates) {
            ClinicClosureResponse closure = closuresByDate.get(date);
            if (closure != null && !closure.allows(request.startTime(), request.endTime())) {
                if (recurring) {
                    continue;
                }
                throw new InvalidAppointmentRequestException(closure.violationMessage(date));
            }
            ensureNoOverlap(request.dentistId(), date, request.startTime(), request.endTime());
            toSave.add(DentistAvailability.builder()
                    .dentistId(request.dentistId())
                    .clinicId(request.clinicId())
                    .availableDate(date)
                    .startTime(request.startTime())
                    .endTime(request.endTime())
                    .isBlocked(false)
                    .build());
        }

        if (toSave.isEmpty()) {
            throw new InvalidAppointmentRequestException("No bookable dates in range");
        }

        List<DentistAvailability> saved = availabilityRepository.saveAll(toSave);
        log.info(
                "Created {} availability slot(s) for dentist {} at clinic {} by user {}",
                saved.size(),
                request.dentistId(),
                request.clinicId(),
                actor.userId());
        return saved.stream()
                .map(DentistAvailabilityResponse::from)
                .toList();
    }

    @Transactional
    public DentistAvailabilityResponse block(
            Integer id,
            String reason,
            AppointmentActor actor) {
        DentistAvailability slot = loadAuthorizedSlotForWrite(id, actor);
        slot.setIsBlocked(true);
        slot.setBlockReason(reason);
        DentistAvailability saved = availabilityRepository.save(slot);
        log.info("Blocked availability slot {} by user {}", id, actor.userId());
        return DentistAvailabilityResponse.from(saved);
    }

    @Transactional
    public DentistAvailabilityResponse unblock(
            Integer id,
            AppointmentActor actor) {
        DentistAvailability slot = loadAuthorizedSlotForWrite(id, actor);
        slot.setIsBlocked(false);
        slot.setBlockReason(null);
        DentistAvailability saved = availabilityRepository.save(slot);
        log.info("Unblocked availability slot {} by user {}", id, actor.userId());
        return DentistAvailabilityResponse.from(saved);
    }

    @Transactional
    public void delete(Integer id, AppointmentActor actor) {
        DentistAvailability slot = loadAuthorizedSlotForWrite(id, actor);
        appointmentRepository.acquireDentistScheduleLock(slot.getDentistId());
        boolean hasActiveAppointment = !appointmentRepository.findConflictingAppointments(
                slot.getDentistId(),
                slot.getAvailableDate(),
                slot.getStartTime(),
                slot.getEndTime(),
                NON_BLOCKING_STATUSES_FOR_DELETE).isEmpty();
        if (hasActiveAppointment) {
            throw new AppointmentConflictException(
                    "Cannot delete availability slot with active appointments");
        }
        availabilityRepository.delete(slot);
        log.info("Deleted availability slot {} by user {}", id, actor.userId());
    }

    private DentistAvailability loadAuthorizedSlotForWrite(
            Integer id,
            AppointmentActor actor) {
        requireWriteRole(actor);
        DentistAvailability slot = availabilityRepository.findById(id)
                .orElseThrow(() -> new AppointmentNotFoundException("Availability slot not found"));
        // Id-based edits/deletes are scoped by the slot's recorded clinic so clinic admins
        // can clean up leftover slots after a dentist leaves the clinic.
        authorizeWriteScope(slot.getDentistId(), slot.getClinicId(), actor);
        return slot;
    }

    private void requireWriteRole(AppointmentActor actor) {
        if (!actor.isSystemAdmin()
                && !actor.isDentist()
                && !actor.isClinicAdministrator()) {
            throw new AccessDeniedException("Availability access is denied");
        }
    }

    /**
     * Checks whether the actor has write scope for (dentistId, clinicId).
     */
    private void authorizeWriteScope(
            Long dentistId,
            Long clinicId,
            AppointmentActor actor) {
        if (actor.isSystemAdmin()) {
            return;
        }
        if (actor.isDentist()
                && Objects.equals(dentistId, actor.userId())
                && Objects.equals(clinicId, actor.requiredClinicId())) {
            return;
        }
        if (actor.isClinicAdministrator()
                && Objects.equals(clinicId, actor.requiredClinicId())) {
            return;
        }
        throw new AccessDeniedException("Availability access is denied");
    }

    private void verifyDentistMembershipForCreate(
            Long dentistId,
            Long clinicId,
            AppointmentActor actor) {
        if (actor.isSystemAdmin()) {
            if (!isDentistInClinic(clinicId, dentistId)) {
                throw new InvalidAppointmentRequestException("Dentist does not belong to clinic");
            }
            return;
        }
        boolean selfDentist = actor.isDentist() && Objects.equals(dentistId, actor.userId());
        if (!selfDentist && actor.isClinicAdministrator() && !isDentistInClinic(clinicId, dentistId)) {
            throw new AccessDeniedException("Dentist does not belong to clinic");
        }
    }

    private Map<LocalDate, ClinicClosureResponse> fetchClosuresByDate(Long clinicId, List<LocalDate> dates) {
        LocalDate from = dates.getFirst();
        LocalDate to = dates.getLast();
        List<ClinicClosureResponse> closures;
        try {
            closures = ClinicServiceCalls.require(
                    () -> clinicServiceClient.getClosures(clinicId, from.toString(), to.toString()));
        } catch (AppointmentDependencyUnavailableException failure) {
            if (failure.getCause() instanceof FeignException http && isUnsupportedClosureRange(http)) {
                return fetchDailyClosures(clinicId, dates);
            }
            throw failure;
        }
        Map<LocalDate, ClinicClosureResponse> byDate = new HashMap<>();
        for (ClinicClosureResponse closure : closures) {
            if (closure == null || closure.date() == null || closure.date().isBefore(from) || closure.date().isAfter(to)
                    || !hasValidClosureHours(closure) || (!closure.closed() && !closure.hasSpecialHours())
                    || byDate.putIfAbsent(closure.date(), closure) != null) {
                throw new AppointmentDependencyUnavailableException();
            }
        }
        return byDate;
    }

    private boolean isUnsupportedClosureRange(FeignException failure) {
        if (failure.status() != 500) {
            return failure.status() == 405;
        }
        // Older clinic MVC advice wrapped the method-not-allowed response in HTTP 500.
        try {
            JsonNode error = jsonMapper.readTree(failure.contentUTF8());
            return error != null && BooleanNode.FALSE.equals(error.path("success"))
                    && "An error occurred: Request method 'GET' is not supported"
                            .equals(error.path("message").stringValue(null));
        } catch (JacksonException ignored) {
            return false;
        }
    }

    private Map<LocalDate, ClinicClosureResponse> fetchDailyClosures(Long clinicId, List<LocalDate> dates) {
        // ponytail: one request per scheduled date on legacy pods; remove when all rollback targets have /closures.
        Map<LocalDate, ClinicClosureResponse> byDate = new HashMap<>();
        for (LocalDate date : dates) {
            ClinicClosureResponse closure = ClinicServiceCalls.require(
                    () -> clinicServiceClient.getClosure(clinicId, date.toString()));
            if (!date.equals(closure.date()) || !hasValidClosureHours(closure)) {
                throw new AppointmentDependencyUnavailableException();
            }
            byDate.put(date, closure);
        }
        return byDate;
    }

    private static boolean hasValidClosureHours(ClinicClosureResponse closure) {
        return (closure.openTime() == null && closure.closeTime() == null)
                || (closure.hasSpecialHours() && closure.openTime().isBefore(closure.closeTime()));
    }

    private boolean isDentistInClinic(Long clinicId, Long dentistId) {
        List<ClinicDentistResponse> dentists = ClinicServiceCalls.require(
                () -> clinicServiceClient.getClinicDentists(clinicId));
        return dentists.stream()
                .anyMatch(dentist -> dentist != null && Objects.equals(dentist.id(), dentistId));
    }

    private List<LocalDate> resolveTargetDates(
            DentistAvailabilityRequest request,
            boolean recurring) {
        LocalDate today = LocalDate.now(clock);
        LocalDate effectiveFrom = request.effectiveFrom() != null
                ? request.effectiveFrom()
                : today;
        if (effectiveFrom.isBefore(today)) {
            throw new InvalidAppointmentRequestException(
                    "Effective from date must not be in the past");
        }
        if (!recurring) {
            return List.of(effectiveFrom);
        }

        Integer dayOfWeek = request.dayOfWeek();
        if (dayOfWeek == null || dayOfWeek < 0 || dayOfWeek > 6) {
            throw new InvalidAppointmentRequestException(
                    "Day of week (0-6) is required for recurring availability");
        }
        LocalDate effectiveUntil = request.effectiveUntil() != null
                ? request.effectiveUntil()
                : effectiveFrom.plusMonths(DEFAULT_RECURRING_MONTHS);
        if (effectiveUntil.isBefore(effectiveFrom)) {
            throw new InvalidAppointmentRequestException(
                    "Effective until date must not be before effective from date");
        }
        if (effectiveUntil.isAfter(effectiveFrom.plusYears(MAX_RECURRING_YEARS))) {
            throw new InvalidAppointmentRequestException(
                    "Recurring availability range must not exceed 1 year");
        }

        DayOfWeek targetDay = dayOfWeek == 0 ? DayOfWeek.SUNDAY : DayOfWeek.of(dayOfWeek);
        List<LocalDate> dates = new ArrayList<>();
        LocalDate current = effectiveFrom.with(TemporalAdjusters.nextOrSame(targetDay));
        while (!current.isAfter(effectiveUntil)) {
            dates.add(current);
            current = current.plusWeeks(1);
        }
        if (dates.isEmpty()) {
            throw new InvalidAppointmentRequestException("No bookable dates in range");
        }
        return dates;
    }

    private void ensureNoOverlap(
            Long dentistId,
            LocalDate date,
            LocalTime startTime,
            LocalTime endTime) {
        List<DentistAvailability> existingSlots = availabilityRepository
                .findByDentistIdAndAvailableDate(dentistId, date);
        boolean overlaps = existingSlots.stream()
                .anyMatch(existing -> existing.getStartTime() != null
                        && existing.getEndTime() != null
                        && existing.getStartTime().isBefore(endTime)
                        && startTime.isBefore(existing.getEndTime()));
        if (overlaps) {
            throw new AppointmentConflictException(
                    "Availability slot overlaps with an existing slot on " + date);
        }
    }
}
