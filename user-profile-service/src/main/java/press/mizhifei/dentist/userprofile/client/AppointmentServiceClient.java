package press.mizhifei.dentist.userprofile.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import press.mizhifei.dentist.userprofile.dto.ApiResponse;

/**
 * Feign client for appointment-service. The caller's bearer token is relayed
 * by {@link AppointmentServiceFeignConfiguration}, so appointment-service
 * applies its own clinic scoping to the same verified user.
 */
@FeignClient(
        name = "appointment-service",
        path = "/appointment",
        configuration = AppointmentServiceFeignConfiguration.class)
public interface AppointmentServiceClient {

    @GetMapping("/clinic/{clinicId}/patients/{patientId}/exists")
    ApiResponse<Boolean> clinicHasPatient(
            @PathVariable("clinicId") Long clinicId,
            @PathVariable("patientId") Long patientId);
}
