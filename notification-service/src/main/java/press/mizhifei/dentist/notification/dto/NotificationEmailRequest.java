package press.mizhifei.dentist.notification.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class NotificationEmailRequest {
    private String to;
    private String templateName;
    private Map<String, String> variables;
}
