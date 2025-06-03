package press.mizhifei.dentist.system.dto;

import lombok.*;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SystemSettingResponse {
    private Long id;
    private String key;
    private String value;
    private String description;
} 