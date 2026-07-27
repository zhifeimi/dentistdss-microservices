package press.mizhifei.dentist.clinic.model;

import java.util.Locale;

/**
 * Role enum for clinic service
 */
public enum Role {
    SYSTEM_ADMIN,
    CLINIC_ADMIN, // Dental Clinic Administrator
    DENTIST,
    RECEPTIONIST,
    PATIENT;

    public static Role fromString(String role) {
        if (role == null) {
            throw new IllegalArgumentException("role is required");
        }
        return Role.valueOf(role.toUpperCase(Locale.ROOT));
    }
}
