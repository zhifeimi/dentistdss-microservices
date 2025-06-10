package press.mizhifei.dentist.notification.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProcessingReminderEmailRequest {
    private String clinicAdminEmail;
    private String clinicName;
    private String firstName;
    private String lastName;
    private String email;
    private String role;
}
