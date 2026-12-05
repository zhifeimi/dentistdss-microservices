package press.mizhifei.dentist.appointment.service;

import feign.FeignException;
import press.mizhifei.dentist.appointment.dto.ApiResponse;
import press.mizhifei.dentist.appointment.exception.AppointmentDependencyUnavailableException;
import press.mizhifei.dentist.appointment.exception.InvalidAppointmentRequestException;

import java.util.function.Supplier;

/**
 * Fail-closed clinic-service calls: no usable answer means 503, never a guess.
 * clinic-service answers 404 only for an unknown clinic, which is the caller's error (400).
 */
final class ClinicServiceCalls {

    private ClinicServiceCalls() {
    }

    static <T> T require(Supplier<ApiResponse<T>> call) {
        ApiResponse<T> response;
        try {
            response = call.get();
        } catch (FeignException.NotFound exception) {
            throw new InvalidAppointmentRequestException("Clinic not found");
        } catch (Exception exception) {
            throw new AppointmentDependencyUnavailableException(exception);
        }
        if (response == null || !response.isSuccess() || response.getDataObject() == null) {
            throw new AppointmentDependencyUnavailableException();
        }
        return response.getDataObject();
    }
}
