package press.mizhifei.dentist.userprofile.controller;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import press.mizhifei.dentist.security.AuthenticatedUser;
import press.mizhifei.dentist.userprofile.client.AppointmentServiceClient;
import press.mizhifei.dentist.userprofile.dto.ApiResponse;
import press.mizhifei.dentist.userprofile.dto.PatientRequest;
import press.mizhifei.dentist.userprofile.dto.PatientResponse;
import press.mizhifei.dentist.userprofile.service.PatientService;

import java.util.List;

/**
 *
 * @author zhifeimi
 * @email zm377@uowmail.edu.au
 * @github https://github.com/zm377
 *
 */
@Slf4j
@RestController
@RequestMapping("/patient")
@RequiredArgsConstructor
public class PatientController {

    private final PatientService patientService;
    private final AppointmentServiceClient appointmentServiceClient;

    @PostMapping("/add")
    @PreAuthorize("hasAnyRole('SYSTEM_ADMIN', 'CLINIC_ADMIN', 'RECEPTIONIST')")
    public ResponseEntity<ApiResponse<PatientResponse>> createPatient(@RequestBody PatientRequest request) {
        PatientResponse patient = patientService.createPatient(request);
        return ResponseEntity.ok(ApiResponse.success(patient));
    }

    /**
     * The system admin may read any patient. Clinic staff may read only
     * patients with at least one appointment (any status) at the clinic in
     * their JWT; anything else answers exactly like a missing patient so ids
     * cannot be probed. The membership check runs before the patient lookup,
     * so a failed check reveals nothing about whether the patient exists.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SYSTEM_ADMIN', 'CLINIC_ADMIN', 'RECEPTIONIST', 'DENTIST')")
    public ResponseEntity<ApiResponse<PatientResponse>> getPatientById(
            @PathVariable Long id,
            Authentication authentication) {
        if (!(authentication instanceof JwtAuthenticationToken jwtToken)) {
            throw new AccessDeniedException("Authenticated principal is not a JWT");
        }
        AuthenticatedUser user;
        try {
            user = AuthenticatedUser.from(jwtToken.getToken());
        } catch (IllegalStateException ex) {
            return patientNotFound();
        }
        if (!user.hasRole("SYSTEM_ADMIN")) {
            Long clinicId = user.clinicId();
            if (clinicId == null || clinicId <= 0) {
                return patientNotFound();
            }
            Boolean clinicHasPatient;
            try {
                ApiResponse<Boolean> membership = appointmentServiceClient.clinicHasPatient(clinicId, id);
                clinicHasPatient = membership != null && membership.isSuccess() ? membership.getDataObject() : null;
            } catch (FeignException ex) {
                log.warn("Patient clinic membership check failed (status={})", ex.status());
                clinicHasPatient = null;
            }
            // Fail closed: only a definite "true" lets staff through. 503 (not
            // 404) so clinic-service fails its patient list instead of
            // silently dropping the patient.
            if (clinicHasPatient == null) {
                return ResponseEntity.status(503)
                        .body(ApiResponse.error("Patient lookup is temporarily unavailable"));
            }
            if (!clinicHasPatient) {
                return patientNotFound();
            }
        }
        return patientService.getPatientById(id)
                .map(patient -> ResponseEntity.ok(ApiResponse.success(patient)))
                .orElseGet(this::patientNotFound);
    }

    @GetMapping("/list/all")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ResponseEntity<ApiResponse<List<PatientResponse>>> listAllPatients() {
        List<PatientResponse> patients = patientService.listAllPatients();
        return ResponseEntity.ok(ApiResponse.success(patients));
    }

    private ResponseEntity<ApiResponse<PatientResponse>> patientNotFound() {
        return ResponseEntity.status(404).body(ApiResponse.error("Patient not found"));
    }
}
