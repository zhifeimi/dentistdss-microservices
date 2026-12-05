package press.mizhifei.dentist.appointment.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import press.mizhifei.dentist.appointment.dto.ApiResponse;
import press.mizhifei.dentist.appointment.dto.BlockAvailabilityRequest;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityRequest;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityResponse;
import press.mizhifei.dentist.appointment.security.AppointmentActor;
import press.mizhifei.dentist.appointment.service.DentistAvailabilityService;

import java.time.LocalDate;
import java.util.List;

/**
 * REST endpoints for managing dentist availability slots.
 */
@RestController
@RequestMapping("/appointment/availability")
@RequiredArgsConstructor
public class DentistAvailabilityController {

    private final DentistAvailabilityService availabilityService;

    @GetMapping("/dentist/{dentistId}")
    @PreAuthorize("hasAnyRole('DENTIST', 'RECEPTIONIST', 'CLINIC_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<ApiResponse<List<DentistAvailabilityResponse>>> listAvailability(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Long dentistId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        List<DentistAvailabilityResponse> slots = availabilityService.list(
                dentistId,
                startDate,
                endDate,
                AppointmentActor.from(jwt));
        return ResponseEntity.ok(ApiResponse.success(slots));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('DENTIST', 'CLINIC_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<ApiResponse<List<DentistAvailabilityResponse>>> createAvailability(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody DentistAvailabilityRequest request) {
        List<DentistAvailabilityResponse> created = availabilityService.create(
                request,
                AppointmentActor.from(jwt));
        return ResponseEntity.ok(ApiResponse.success(created));
    }

    @PutMapping("/{id}/block")
    @PreAuthorize("hasAnyRole('DENTIST', 'CLINIC_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<ApiResponse<DentistAvailabilityResponse>> blockAvailability(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Integer id,
            @Valid @RequestBody BlockAvailabilityRequest request) {
        DentistAvailabilityResponse response = availabilityService.block(
                id,
                request.reason(),
                AppointmentActor.from(jwt));
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @PutMapping("/{id}/unblock")
    @PreAuthorize("hasAnyRole('DENTIST', 'CLINIC_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<ApiResponse<DentistAvailabilityResponse>> unblockAvailability(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Integer id) {
        DentistAvailabilityResponse response = availabilityService.unblock(
                id,
                AppointmentActor.from(jwt));
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('DENTIST', 'CLINIC_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<ApiResponse<Void>> deleteAvailability(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Integer id) {
        availabilityService.delete(id, AppointmentActor.from(jwt));
        return ResponseEntity.ok(ApiResponse.success(null));
    }
}
