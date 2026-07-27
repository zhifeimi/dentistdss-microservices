package press.mizhifei.dentist.userprofile.model;

import java.util.Locale;

public enum Role {
    SYSTEM_ADMIN,
    CLINIC_ADMIN, // Dental Clinic Administrator
    DENTIST,
    RECEPTIONIST,
    PATIENT;

    public static Role fromString(String role) {
        return Role.valueOf(role.toUpperCase(Locale.ROOT));
    }
}
