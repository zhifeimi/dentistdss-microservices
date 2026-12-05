package press.mizhifei.dentist.clinic.service;

import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import press.mizhifei.dentist.clinic.client.AppointmentServiceClient;
import press.mizhifei.dentist.clinic.client.PatientServiceClient;
import press.mizhifei.dentist.clinic.client.UserProfileServiceClient;
import press.mizhifei.dentist.clinic.dto.ApiResponse;
import press.mizhifei.dentist.clinic.dto.PatientResponse;
import press.mizhifei.dentist.clinic.dto.PatientWithAppointmentResponse;
import press.mizhifei.dentist.clinic.model.Clinic;
import press.mizhifei.dentist.clinic.directory.ClinicSlugService;
import press.mizhifei.dentist.clinic.repository.ClinicOperatingHoursRepository;
import press.mizhifei.dentist.clinic.repository.ClinicRepository;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClinicServiceAppointmentFailureTest {

    private ClinicRepository clinicRepository;
    private AppointmentServiceClient appointmentServiceClient;
    private PatientServiceClient patientServiceClient;
    private ClinicService service;

    @BeforeEach
    void setUp() {
        clinicRepository = mock(ClinicRepository.class);
        appointmentServiceClient = mock(AppointmentServiceClient.class);
        patientServiceClient = mock(PatientServiceClient.class);
        service = new ClinicService(
                clinicRepository,
                appointmentServiceClient,
                patientServiceClient,
                mock(UserProfileServiceClient.class),
                mock(ClinicOperatingHoursRepository.class),
                mock(ClinicSlugService.class));
        when(clinicRepository.findById(42L))
                .thenReturn(Optional.of(new Clinic()));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500, 503})
    void propagatesAppointmentServiceFailures(int status) {
        FeignException exception = feignFailure(status);
        when(appointmentServiceClient.getClinicPatientIds(42L))
                .thenThrow(exception);

        FeignException thrown = assertThrows(
                FeignException.class,
                () -> service.getClinicPatientsSortedByAppointments(42L));

        assertSame(exception, thrown);
    }

    @Test
    void failsWhenAppointmentServiceReportsFailure() {
        when(appointmentServiceClient.getClinicPatientIds(42L))
                .thenReturn(ApiResponse.error("lookup failed"));

        assertThrows(
                IllegalStateException.class,
                () -> service.getClinicPatientsSortedByAppointments(42L));
    }

    @Test
    void propagatesPerPatientAppointmentLookupFailure() {
        givenPatients(1L);
        FeignException exception = feignFailure(500);
        when(appointmentServiceClient.getLastCompletedAppointment(eq(1L), eq(42L), any()))
                .thenThrow(exception);

        assertSame(exception, assertThrows(
                FeignException.class,
                () -> service.getClinicPatientsSortedByAppointments(42L)));
    }

    @Test
    void leavesOutPatientsWithoutAPatientRecord() {
        givenPatients(1L, 2L);
        when(patientServiceClient.getPatientById(2L))
                .thenThrow(mock(FeignException.NotFound.class));

        List<PatientWithAppointmentResponse> patients =
                service.getClinicPatientsSortedByAppointments(42L);

        assertEquals(List.of(1L), patients.stream().map(PatientWithAppointmentResponse::getId).toList());
    }

    @Test
    void failsOnOtherPatientServiceErrors() {
        givenPatients(1L);
        FeignException exception = feignFailure(500);
        when(patientServiceClient.getPatientById(1L))
                .thenThrow(exception);

        assertThrows(
                IllegalStateException.class,
                () -> service.getClinicPatientsSortedByAppointments(42L));
    }

    private void givenPatients(Long... ids) {
        when(appointmentServiceClient.getClinicPatientIds(42L))
                .thenReturn(ApiResponse.success(List.of(ids)));
        for (Long id : ids) {
            when(patientServiceClient.getPatientById(id))
                    .thenReturn(PatientResponse.builder().id(id).firstName("P").lastName(id.toString()).build());
            when(appointmentServiceClient.getLastCompletedAppointment(eq(id), eq(42L), any()))
                    .thenReturn(ApiResponse.success(List.of()));
            when(appointmentServiceClient.getNextUpcomingAppointment(eq(id), eq(42L), any(), any()))
                    .thenReturn(ApiResponse.success(List.of()));
        }
    }

    private static FeignException feignFailure(int status) {
        FeignException exception = mock(FeignException.class);
        when(exception.status()).thenReturn(status);
        return exception;
    }
}
