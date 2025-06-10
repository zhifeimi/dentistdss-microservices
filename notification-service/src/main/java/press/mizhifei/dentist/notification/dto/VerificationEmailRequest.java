package press.mizhifei.dentist.notification.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class VerificationEmailRequest {
    private String to;
    private String verificationValue;
    private String type; // "token" or "code"
}
