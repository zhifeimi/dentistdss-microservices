package press.mizhifei.dentist.auth.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import press.mizhifei.dentist.auth.dto.UserResponse;

import java.util.List;

/**
 * Feign client for user-profile-service
 */
@FeignClient(name = "user-profile-service", path = "/user")
public interface UserProfileServiceClient {
    
    @GetMapping("/{id}/email")
    String getUserEmail(@PathVariable("id") Long userId);
    
    @GetMapping("/{id}/name")
    String getUserFullName(@PathVariable("id") Long userId);
    
    @GetMapping("/clinic/{clinicId}/dentists")
    List<UserResponse> getClinicDentists(@PathVariable("clinicId") Long clinicId);
}
