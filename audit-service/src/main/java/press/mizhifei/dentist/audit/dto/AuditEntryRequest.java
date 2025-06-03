package press.mizhifei.dentist.audit.dto;

import lombok.*;

import java.util.Map;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AuditEntryRequest {
    private String actor;
    private String action;
    private String target;
    private Map<String, Object> context;
} 