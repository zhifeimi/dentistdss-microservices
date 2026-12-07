package press.mizhifei.dentist.appointment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BlockAvailabilityRequest(
        @NotBlank @Size(max = 255) String reason) {
}
