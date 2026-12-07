package press.mizhifei.dentist.appointment.client;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * clinic-service's holiday status for one date, used by both closure endpoints.
 * {@code closed} blocks every booking; otherwise non-null special hours limit
 * bookings to {@code openTime}–{@code closeTime}.
 */
public record ClinicClosureResponse(
        LocalDate date,
        @JsonDeserialize(using = ClosedFlagDeserializer.class) boolean closed,
        LocalTime openTime,
        LocalTime closeTime,
        String reason) {

    /** Do not let a malformed wire value be coerced to an open day. */
    static final class ClosedFlagDeserializer extends ValueDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) {
            return parser.getBooleanValue();
        }
    }

    public boolean hasSpecialHours() {
        return !closed && openTime != null && closeTime != null;
    }

    /** Whether a booking from {@code start} to {@code end} fits the clinic's hours that day. */
    public boolean allows(LocalTime start, LocalTime end) {
        if (closed) {
            return false;
        }
        return !hasSpecialHours() || (!start.isBefore(openTime) && !end.isAfter(closeTime));
    }

    /** Why a booking on {@code day} was refused; use when {@link #allows} is false. */
    public String violationMessage(LocalDate day) {
        String suffix = reason == null ? "" : " (" + reason + ")";
        return closed
                ? "The clinic is closed on " + day + suffix
                : "On " + day + " the clinic is only open " + openTime + "–" + closeTime + suffix;
    }
}
