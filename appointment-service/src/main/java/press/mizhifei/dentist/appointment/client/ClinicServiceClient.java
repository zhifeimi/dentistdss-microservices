package press.mizhifei.dentist.appointment.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import press.mizhifei.dentist.appointment.dto.ApiResponse;

import java.util.List;

/**
 *
 * @author zhifeimi
 * @email zm377@uowmail.edu.au
 * @github https://github.com/zm377
 *
 */
@FeignClient(
        name = "clinic-service",
        path = "/clinic",
        configuration = ClinicServiceFeignConfiguration.class)
public interface ClinicServiceClient {
    
    @GetMapping("/service/{serviceId}")
    ApiResponse<ServiceResponse> getService(@PathVariable("serviceId") Integer serviceId);
    
    @GetMapping("/{clinicId}")
    ApiResponse<ClinicResponse> getClinic(@PathVariable("clinicId") Long clinicId);

    /** Holiday closure for one date; {@code date} is ISO {@code yyyy-MM-dd}. */
    @GetMapping("/{clinicId}/holidays/closure")
    ApiResponse<ClinicClosureResponse> getClosure(
            @PathVariable("clinicId") Long clinicId,
            @RequestParam("date") String date);

    /** Closed or special-hours dates within [{@code from}, {@code to}] inclusive (ISO {@code yyyy-MM-dd}). */
    @GetMapping("/{clinicId}/holidays/closures")
    ApiResponse<List<ClinicClosureResponse>> getClosures(
            @PathVariable("clinicId") Long clinicId,
            @RequestParam("from") String from,
            @RequestParam("to") String to);

    @GetMapping("/{clinicId}/dentists")
    ApiResponse<List<ClinicDentistResponse>> getClinicDentists(
            @PathVariable("clinicId") Long clinicId);
}


