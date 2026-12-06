package press.mizhifei.dentist.clinic.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import press.mizhifei.dentist.clinic.client.AppointmentServiceClient;
import press.mizhifei.dentist.clinic.client.UserProfileServiceClient;
import press.mizhifei.dentist.clinic.client.PatientServiceClient;
import press.mizhifei.dentist.clinic.dto.ApiResponse;
import press.mizhifei.dentist.clinic.dto.ClinicResponse;
import press.mizhifei.dentist.clinic.dto.ClinicSearchRequest;
import press.mizhifei.dentist.clinic.dto.ClinicCreateRequest;
import press.mizhifei.dentist.clinic.dto.ClinicUpdateRequest;
import press.mizhifei.dentist.clinic.dto.OperatingHoursDto;
import press.mizhifei.dentist.clinic.dto.PatientResponse;
import press.mizhifei.dentist.clinic.dto.PatientWithAppointmentResponse;
import press.mizhifei.dentist.clinic.dto.UserResponse;
import press.mizhifei.dentist.clinic.directory.ClinicSlugService;
import press.mizhifei.dentist.clinic.directory.PublicClinicDirectoryService;
import press.mizhifei.dentist.clinic.model.Clinic;
import press.mizhifei.dentist.clinic.model.ClinicOperatingHours;
import press.mizhifei.dentist.clinic.repository.ClinicOperatingHoursRepository;
import press.mizhifei.dentist.clinic.repository.ClinicRepository;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 *
 * @author zhifeimi
 * @email zm377@uowmail.edu.au
 * @github https://github.com/zm377
 *
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClinicService {

    private final ClinicRepository clinicRepository;
    private final AppointmentServiceClient appointmentServiceClient;
    private final PatientServiceClient patientServiceClient;
    private final UserProfileServiceClient userProfileServiceClient;
    private final ClinicOperatingHoursRepository operatingHoursRepository;
    private final ClinicSlugService clinicSlugService;

    @Transactional(readOnly = true)
    public List<ClinicResponse> listAllEnabledClinics() {
        List<Clinic> clinics = clinicRepository.findByEnabledTrue();
        return clinics.stream().map(this::convertToDto).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public ClinicResponse getClinicById(Long id) {
        Clinic clinic = clinicRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Clinic not found with id: " + id));
        return convertToDetailDto(clinic);
    }

    @Transactional(readOnly = true)
    public List<ClinicResponse> searchClinics(ClinicSearchRequest request) {
        // Sanitize and validate keywords
        String keywords = request.getKeywords();
        if (!StringUtils.hasText(keywords)) {
            // Return all enabled clinics if no keywords provided
            return listAllEnabledClinics();
        }
        
        // Trim whitespace and limit length as additional safety
        keywords = keywords.trim();
        if (keywords.length() > 100) {
            keywords = keywords.substring(0, 100);
        }
        
        List<Clinic> clinics = clinicRepository.searchClinics(keywords);
        return clinics.stream().map(this::convertToDto).collect(Collectors.toList());
    }

    @Transactional
    public ClinicResponse createClinic(ClinicCreateRequest request) {
        Clinic clinic = Clinic.builder()
                .name(request.getName())
                .address(request.getAddress())
                .city(request.getCity())
                .state(request.getState())
                .zipCode(request.getZipCode())
                .country(request.getCountry())
                .phoneNumber(request.getPhoneNumber())
                .email(request.getEmail())
                .website(request.getWebsite())
                .enabled(false)
                .approved(false)
                .build();
        Clinic saved = clinicRepository.save(clinic);
        return convertToDto(saved);
    }

    @Transactional
    public ClinicResponse updateClinic(Long id, ClinicUpdateRequest request) {
        Clinic clinic = clinicRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("Clinic not found with id: " + id));

        // Update only non-null fields
        if (request.getName() != null) {
            clinic.setName(request.getName());
        }
        if (request.getAddress() != null) {
            clinic.setAddress(request.getAddress());
        }
        if (request.getCity() != null) {
            clinic.setCity(request.getCity());
        }
        if (request.getState() != null) {
            clinic.setState(request.getState());
        }
        if (request.getZipCode() != null) {
            clinic.setZipCode(request.getZipCode());
        }
        if (request.getCountry() != null) {
            clinic.setCountry(request.getCountry());
        }
        if (request.getPhoneNumber() != null) {
            clinic.setPhoneNumber(request.getPhoneNumber());
        }
        if (request.getEmail() != null) {
            clinic.setEmail(request.getEmail());
        }
        if (request.getWebsite() != null) {
            clinic.setWebsite(blankToNull(request.getWebsite()));
        }
        if (request.getDescription() != null) {
            clinic.setDescription(blankToNull(request.getDescription()));
        }
        if (request.getLatitude() != null && request.getLongitude() != null) {
            clinic.setLatitude(request.getLatitude());
            clinic.setLongitude(request.getLongitude());
        }
        if (request.getListedPublicly() != null) {
            clinic.setListedPublicly(request.getListedPublicly());
        }

        LocalDateTime now = LocalDateTime.now();
        // A rename or a move to another suburb changes the public URL; the
        // old slug is kept so the frontend can 301-redirect it.
        if (Boolean.TRUE.equals(clinic.getApproved()) && Boolean.TRUE.equals(clinic.getEnabled())) {
            clinicSlugService.refreshSlug(clinic, now);
        }
        if (request.getOperatingHours() != null
                && replaceOperatingHours(clinic.getId(), request.getOperatingHours())) {
            // Hours live in their own table; keep the clinic's "last modified"
            // (sitemap lastmod, public directory updatedAt) honest.
            clinic.setUpdatedAt(now);
        }

        Clinic saved = clinicRepository.save(clinic);
        log.info("Updated clinic {} with id {}", saved.getName(), id);
        return convertToDetailDto(saved);
    }

    /**
     * Replaces the weekly schedule in place: a day present before and after
     * is updated, a new day inserted, a dropped day deleted — so the
     * (clinic_id, day_of_week) unique constraint never sees two rows for the
     * same day within one flush.
     *
     * @return whether anything changed
     */
    private boolean replaceOperatingHours(Long clinicId, List<OperatingHoursDto> requested) {
        Map<Integer, ClinicOperatingHours> existing = operatingHoursRepository
                .findByClinicIdOrderByDayOfWeekAsc(clinicId).stream()
                .collect(Collectors.toMap(ClinicOperatingHours::getDayOfWeek, Function.identity()));
        boolean changed = false;
        for (OperatingHoursDto day : requested) {
            LocalTime open = LocalTime.parse(day.openTime());
            LocalTime close = LocalTime.parse(day.closeTime());
            ClinicOperatingHours row = existing.remove(day.dayOfWeek());
            if (row == null) {
                operatingHoursRepository.save(ClinicOperatingHours.builder()
                        .clinicId(clinicId)
                        .dayOfWeek(day.dayOfWeek())
                        .openTime(open)
                        .closeTime(close)
                        .isOpen(day.isOpen())
                        .build());
                changed = true;
            } else if (!open.equals(row.getOpenTime()) || !close.equals(row.getCloseTime())
                    || !Objects.equals(day.isOpen(), row.getIsOpen())) {
                row.setOpenTime(open);
                row.setCloseTime(close);
                row.setIsOpen(day.isOpen());
                changed = true;
            }
        }
        if (!existing.isEmpty()) {
            operatingHoursRepository.deleteAll(existing.values());
            changed = true;
        }
        return changed;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Get patients for a clinic sorted by upcoming appointments
     * Primary sort: Patients with upcoming appointments first (sorted by next appointment date/time ascending)
     * Secondary sort: Patients without upcoming appointments last (sorted by last visit date descending)
     */
    @Transactional(readOnly = true)
    public List<PatientWithAppointmentResponse> getClinicPatientsSortedByAppointments(Long clinicId) {
        log.debug("Getting patients for clinic {} sorted by appointments", clinicId);

        // Verify clinic exists
        clinicRepository.findById(clinicId)
                .orElseThrow(() -> new IllegalArgumentException("Clinic not found with id: " + clinicId));

        // Appointment-service failures propagate (the controller maps Feign
        // statuses): an empty list would tell a receptionist the clinic has no
        // patients when the lookup actually failed.
        List<Long> patientIds = requireAppointmentData(clinicId, "clinic patient lookup",
                () -> appointmentServiceClient.getClinicPatientIds(clinicId));
        if (patientIds == null || patientIds.isEmpty()) {
            return new ArrayList<>();
        }
        log.debug("Found {} patients with appointments in clinic {}", patientIds.size(), clinicId);

        // Get patient details from patient service
        List<PatientResponse> patients = new ArrayList<>();
        for (Long patientId : patientIds) {
            try {
                ApiResponse<PatientResponse> response = patientServiceClient.getPatientById(patientId);
                PatientResponse patient = response != null && response.isSuccess() ? response.getDataObject() : null;
                if (patient == null || !patientId.equals(patient.getId())) {
                    throw new IllegalStateException("Invalid patient service response for patient " + patientId);
                }
                patients.add(patient);
            } catch (FeignException.NotFound e) {
                // The appointment can exist without a corresponding patient record.
                log.warn("Patient {} has appointments in clinic {} but no patient record", patientId, clinicId);
            } catch (FeignException e) {
                throw new IllegalStateException("Patient service request failed for patient " + patientId, e);
            }
        }

        LocalDate currentDate = LocalDate.now();
        LocalTime currentTime = LocalTime.now();

        // Build response with appointment information
        List<PatientWithAppointmentResponse> result = new ArrayList<>();
        for (PatientResponse patient : patients) {
            PatientWithAppointmentResponse response = buildPatientWithAppointmentResponse(
                    patient, clinicId, currentDate, currentTime);
            result.add(response);
        }

        // Sort according to requirements
        result.sort(createPatientComparator());

        log.debug("Returning {} patients sorted by appointments for clinic {}", result.size(), clinicId);
        return result;
    }

    /**
     * Get dentists for a clinic
     * No role requirements - public endpoint
     */
    @Transactional(readOnly = true)
    public List<UserResponse> getClinicDentists(Long clinicId) {
        log.debug("Getting dentists for clinic {}", clinicId);

        // Verify clinic exists
        clinicRepository.findById(clinicId)
                .orElseThrow(() -> new IllegalArgumentException("Clinic not found with id: " + clinicId));

        try {
            List<UserResponse> dentists = userProfileServiceClient.getClinicDentists(clinicId);
            log.debug("Found {} dentists for clinic {}", dentists.size(), clinicId);
            return dentists;
        } catch (Exception e) {
            log.error("Failed to fetch dentists for clinic {}: {}", clinicId, e.getMessage());
            throw new IllegalStateException("Failed to fetch dentists for clinic", e);
        }
    }

    private PatientWithAppointmentResponse buildPatientWithAppointmentResponse(
            PatientResponse patient, Long clinicId, LocalDate currentDate, LocalTime currentTime) {

        // A failed lookup must not render as "no previous / no upcoming visit".
        var last = requireAppointmentData(clinicId, "last appointment lookup",
                () -> appointmentServiceClient.getLastCompletedAppointment(patient.getId(), clinicId, currentDate));
        LocalDate lastVisit = last == null || last.isEmpty() ? null : last.get(0).getAppointmentDate();

        var upcoming = requireAppointmentData(clinicId, "next appointment lookup",
                () -> appointmentServiceClient.getNextUpcomingAppointment(
                        patient.getId(), clinicId, currentDate, currentTime));
        LocalDateTime nextAppointment = upcoming == null || upcoming.isEmpty()
                ? null
                : LocalDateTime.of(upcoming.get(0).getAppointmentDate(), upcoming.get(0).getStartTime());

        return PatientWithAppointmentResponse.builder()
                .id(patient.getId())
                .name(patient.getFirstName() + " " + patient.getLastName())
                .phone(patient.getPhoneNumber())
                .email(patient.getEmail())
                .address(patient.getAddress())
                .dateOfBirth(patient.getDateOfBirth())
                .healthHistory(patient.getHealthHistory())
                .lastVisit(lastVisit)
                .nextAppointment(nextAppointment)
                .build();
    }

    private static <T> T requireAppointmentData(Long clinicId, String operation, Supplier<ApiResponse<T>> lookup) {
        ApiResponse<T> response;
        try {
            response = lookup.get();
        } catch (FeignException e) {
            // Feign exception messages can contain the upstream response body.
            log.error("Appointment service {} failed for clinic {} (status={}, error={})",
                    operation, clinicId, e.status(), e.getClass().getSimpleName());
            throw e;
        }
        if (response == null || !response.isSuccess()) {
            throw new IllegalStateException("Appointment service " + operation + " failed: "
                    + (response == null ? "no response" : "unsuccessful response"));
        }
        return response.getDataObject();
    }

    private Comparator<PatientWithAppointmentResponse> createPatientComparator() {
        return (p1, p2) -> {
            // Primary sort: Patients with upcoming appointments first
            boolean p1HasNext = p1.getNextAppointment() != null;
            boolean p2HasNext = p2.getNextAppointment() != null;

            if (p1HasNext && !p2HasNext) {
                return -1; // p1 comes first
            } else if (!p1HasNext && p2HasNext) {
                return 1; // p2 comes first
            } else if (p1HasNext && p2HasNext) {
                // Both have upcoming appointments, sort by next appointment date/time ascending
                return p1.getNextAppointment().compareTo(p2.getNextAppointment());
            } else {
                // Neither has upcoming appointments, sort by last visit date descending
                if (p1.getLastVisit() == null && p2.getLastVisit() == null) {
                    return 0;
                } else if (p1.getLastVisit() == null) {
                    return 1; // p2 comes first
                } else if (p2.getLastVisit() == null) {
                    return -1; // p1 comes first
                } else {
                    return p2.getLastVisit().compareTo(p1.getLastVisit()); // Descending order
                }
            }
        };
    }

    /** {@link #convertToDto} plus the weekly opening hours, for single-clinic responses. */
    private ClinicResponse convertToDetailDto(Clinic clinic) {
        ClinicResponse response = convertToDto(clinic);
        response.setOperatingHours(operatingHoursRepository.findByClinicIdOrderByDayOfWeekAsc(clinic.getId())
                .stream()
                .map(PublicClinicDirectoryService::toDto)
                .toList());
        return response;
    }

    private ClinicResponse convertToDto(Clinic clinic) {
        return ClinicResponse.builder()
                .id(clinic.getId())
                .name(clinic.getName())
                .address(clinic.getAddress())
                .city(clinic.getCity())
                .state(clinic.getState())
                .zipCode(clinic.getZipCode())
                .country(clinic.getCountry())
                .phoneNumber(clinic.getPhoneNumber())
                .email(clinic.getEmail())
                .website(clinic.getWebsite())
                .description(clinic.getDescription())
                .slug(clinic.getSlug())
                .listedPublicly(clinic.getListedPublicly())
                .latitude(clinic.getLatitude())
                .longitude(clinic.getLongitude())
                .build();
    }
}