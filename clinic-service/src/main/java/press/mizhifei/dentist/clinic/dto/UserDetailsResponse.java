package press.mizhifei.dentist.clinic.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserDetailsResponse {
    public Long id;
    public String email;
    public String firstName;
    public String lastName;
    public String fullName;
    public String phone;
    public String address;
    public Set<String> roles;
    public Long clinicId;
    public String clinicName;
    public Boolean enabled;
}
