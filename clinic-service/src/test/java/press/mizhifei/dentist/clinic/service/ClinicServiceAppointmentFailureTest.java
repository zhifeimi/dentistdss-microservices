package press.mizhifei.dentist.clinic.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import feign.Contract;
import feign.Feign;
import feign.FeignException;
import feign.Request;
import feign.Response;
import feign.codec.Decoder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.cloud.openfeign.FeignClientsConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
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
import java.util.Map;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
        service = clinicService(patientServiceClient);
        when(clinicRepository.findById(42L))
                .thenReturn(Optional.of(new Clinic()));
    }

    private ClinicService clinicService(PatientServiceClient patientClient) {
        return new ClinicService(
                clinicRepository,
                appointmentServiceClient,
                patientClient,
                mock(UserProfileServiceClient.class),
                mock(ClinicOperatingHoursRepository.class),
                mock(ClinicSlugService.class));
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
        String upstreamMessage = "synthetic upstream envelope message";
        when(appointmentServiceClient.getClinicPatientIds(42L))
                .thenReturn(ApiResponse.error(upstreamMessage));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service.getClinicPatientsSortedByAppointments(42L));
        assertFalse(failure.getMessage().contains(upstreamMessage));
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
    void logsFailedNextAppointmentLookupWithoutLoggingResponseBody() {
        givenPatients(1L);
        String upstreamBody = "synthetic upstream response body";
        Request request = Request.create(Request.HttpMethod.GET, "http://appointment.invalid/next-upcoming",
                Map.of(), null, UTF_8, null);
        FeignException failure = FeignException.errorStatus("getNextUpcomingAppointment",
                Response.builder().request(request).status(500).body(upstreamBody, UTF_8).build());
        when(appointmentServiceClient.getNextUpcomingAppointment(eq(1L), eq(42L), any(), any()))
                .thenThrow(failure);
        Logger logger = (Logger) LoggerFactory.getLogger(ClinicService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertSame(failure, assertThrows(FeignException.class,
                    () -> service.getClinicPatientsSortedByAppointments(42L)));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertTrue(appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                        .anyMatch(message -> message.contains("next appointment lookup")
                                && message.contains("clinic 42") && message.contains("status=500")
                                && message.contains("InternalServerError")),
                "Expected the failed lookup, clinic, upstream status and exception class in the log");
        assertTrue(appender.list.stream().noneMatch(event -> event.getThrowableProxy() != null
                        || event.getFormattedMessage().contains(upstreamBody)),
                "Do not log downstream response bodies or Feign exceptions that may contain them");
    }

    @Test
    void decodesPatientEnvelopeAndKeepsExistingPatientWhenAnotherReturns404() {
        givenAppointmentLookups(2L, 1L);
        String declaredPath = PatientServiceClient.class.getAnnotation(FeignClient.class).path();
        try (var context = new AnnotationConfigApplicationContext(FeignClientsConfiguration.class)) {
            PatientServiceClient wireClient = Feign.builder()
                    .contract(context.getBean(Contract.class))
                    .decoder(context.getBean(Decoder.class))
                    .client((request, options) -> {
                        boolean found = switch (request.url()) {
                            case "http://user-profile.invalid/patient/1" -> true;
                            case "http://user-profile.invalid/patient/2" -> false;
                            default -> throw new AssertionError("Unexpected request URL: " + request.url());
                        };
                        return Response.builder().request(request).status(found ? 200 : 404)
                                .headers(Map.of("Content-Type", List.of("application/json")))
                                .body(found ? """
                                        {"success":true,"dataObject":{"id":1,"firstName":"Pat","lastName":"Example"}}
                                        """ : """
                                        {"success":false,"message":"Patient not found"}
                                        """, UTF_8)
                                .build();
                    })
                    .target(PatientServiceClient.class, "http://user-profile.invalid" + declaredPath);

            List<PatientWithAppointmentResponse> patients =
                    clinicService(wireClient).getClinicPatientsSortedByAppointments(42L);

            assertEquals(List.of(1L), patients.stream().map(PatientWithAppointmentResponse::getId).toList());
            assertEquals("Pat Example", patients.getFirst().getName());
        }
    }

    @Test
    void failsWhenPatientServiceReportsFailureEvenWithPatientData() {
        givenPatients(1L);
        when(patientServiceClient.getPatientById(1L)).thenReturn(ApiResponse.<PatientResponse>builder()
                .success(false)
                .dataObject(PatientResponse.builder().id(1L).build())
                .build());

        assertThrows(IllegalStateException.class, () -> service.getClinicPatientsSortedByAppointments(42L));
    }

    @Test
    void failsOnOtherPatientServiceErrors() {
        givenPatients(1L);
        FeignException exception = feignFailure(500);
        when(patientServiceClient.getPatientById(1L))
                .thenThrow(exception);

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> service.getClinicPatientsSortedByAppointments(42L));
        assertSame(exception, thrown.getCause());
    }

    private void givenPatients(Long... ids) {
        givenAppointmentLookups(ids);
        for (Long id : ids) {
            when(patientServiceClient.getPatientById(id))
                    .thenReturn(ApiResponse.success(PatientResponse.builder()
                            .id(id).firstName("P").lastName(id.toString()).build()));
        }
    }

    private void givenAppointmentLookups(Long... ids) {
        when(appointmentServiceClient.getClinicPatientIds(42L))
                .thenReturn(ApiResponse.success(List.of(ids)));
        for (Long id : ids) {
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
