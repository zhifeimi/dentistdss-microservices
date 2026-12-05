package press.mizhifei.dentist.appointment.dto;

import press.mizhifei.dentist.appointment.model.DentistAvailability;

import java.time.LocalDate;
import java.time.LocalTime;

public record DentistAvailabilityResponse(
        Integer id,
        Long dentistId,
        Long clinicId,
        LocalDate date,
        Integer dayOfWeek,
        String dayName,
        LocalTime startTime,
        LocalTime endTime,
        Boolean isBlocked,
        String blockReason,
        Boolean isActive,
        Boolean isRecurring,
        LocalDate effectiveFrom,
        LocalDate effectiveUntil) {

    public static DentistAvailabilityResponse from(DentistAvailability availability) {
        LocalDate date = availability.getAvailableDate();
        boolean blocked = Boolean.TRUE.equals(availability.getIsBlocked());
        return new DentistAvailabilityResponse(
                availability.getId(),
                availability.getDentistId(),
                availability.getClinicId(),
                date,
                date.getDayOfWeek().getValue() % 7,
                date.getDayOfWeek().name(),
                availability.getStartTime(),
                availability.getEndTime(),
                blocked,
                availability.getBlockReason(),
                !blocked,
                false,
                date,
                date);
    }
}
