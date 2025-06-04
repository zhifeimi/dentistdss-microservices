package press.mizhifei.dentist.clinic.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import press.mizhifei.dentist.clinic.dto.UserDetailsResponse;
import press.mizhifei.dentist.clinic.dto.UserResponse;

import java.util.List;

@FeignClient(name = "auth-service", path = "/auth")
public interface AuthServiceClient {

    @GetMapping("/user/{id}/name")
    String getUserFullName(@PathVariable("id") Long userId);

    @GetMapping("/user/email/{email}/details")
    UserDetailsResponse getUserDetailsByEmail(@PathVariable("email") String email);

    @GetMapping("/user/clinic/{clinicId}/dentists")
    List<UserResponse> getClinicDentists(@PathVariable("clinicId") Long clinicId);
}