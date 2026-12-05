package press.mizhifei.dentist.appointment.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalTime;

public record DentistAvailabilityRequest(
        @NotNull Long dentistId,
        @NotNull Long clinicId,
        Integer dayOfWeek,
        @NotNull LocalTime startTime,
        @NotNull LocalTime endTime,
        Boolean isRecurring,
        LocalDate effectiveFrom,
        LocalDate effectiveUntil) {
}
