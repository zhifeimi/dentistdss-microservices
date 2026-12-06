package press.mizhifei.dentist.appointment.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import press.mizhifei.dentist.appointment.config.AppointmentSecurityConfig;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityRequest;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityResponse;
import press.mizhifei.dentist.appointment.exception.AppointmentNotFoundException;
import press.mizhifei.dentist.appointment.exception.GlobalExceptionHandler;
import press.mizhifei.dentist.appointment.exception.InvalidAppointmentRequestException;
import press.mizhifei.dentist.appointment.security.AppointmentActor;
import press.mizhifei.dentist.appointment.service.DentistAvailabilityService;
import press.mizhifei.dentist.security.RedisAccessTokenJwtDecoder;
import press.mizhifei.dentist.security.ServletBearerTokenFailureHandler;
import press.mizhifei.dentist.security.ServletJwtResourceServerCustomizer;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = {
        DentistAvailabilityControllerSecurityTest.TestConfig.class,
        AppointmentSecurityConfig.class
})
@TestPropertySource(properties = "springdoc.api-docs.enabled=false")
class DentistAvailabilityControllerSecurityTest {

    @Autowired
    private WebApplicationContext applicationContext;

    @Autowired
    private DentistAvailabilityService availabilityService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        reset(availabilityService);
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void unauthenticatedRequestIsRejected() throws Exception {
        mockMvc.perform(get("/appointment/availability/dentist/{dentistId}", 15L)
                        .param("startDate", "2026-12-07")
                        .param("endDate", "2026-12-14")
                        .header("X-User-ID", "15")
                        .header("X-User-Roles", "DENTIST")
                        .header("X-Clinic-ID", "7"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(availabilityService);
    }

    @Test
    void patientCannotReadAvailability() throws Exception {
        mockMvc.perform(get("/appointment/availability/dentist/{dentistId}", 15L)
                        .param("startDate", "2026-12-07")
                        .param("endDate", "2026-12-14")
                        .with(patientJwt()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(availabilityService);
    }

    @Test
    void receptionistCanReadAvailability() throws Exception {
        when(availabilityService.list(
                eq(15L),
                eq(LocalDate.of(2026, 12, 7)),
                eq(LocalDate.of(2026, 12, 14)),
                any(AppointmentActor.class)))
                .thenReturn(List.of());

        mockMvc.perform(get("/appointment/availability/dentist/{dentistId}", 15L)
                        .param("startDate", "2026-12-07")
                        .param("endDate", "2026-12-14")
                        .with(receptionistJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(availabilityService).list(
                eq(15L),
                eq(LocalDate.of(2026, 12, 7)),
                eq(LocalDate.of(2026, 12, 14)),
                eq(new AppointmentActor(90L, Set.of("RECEPTIONIST"), 7L)));
    }

    @Test
    void receptionistCannotCreateAvailability() throws Exception {
        mockMvc.perform(post("/appointment/availability")
                        .with(receptionistJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "dentistId": 15,
                                  "clinicId": 7,
                                  "startTime": "09:00:00",
                                  "endTime": "12:00:00",
                                  "isRecurring": false,
                                  "effectiveFrom": "2026-12-07"
                                }
                                """))
                .andExpect(status().isForbidden());

        verifyNoInteractions(availabilityService);
    }

    @Test
    void dentistCreateUsesJwtActor() throws Exception {
        DentistAvailabilityResponse created = new DentistAvailabilityResponse(
                1, 15L, 7L, LocalDate.of(2026, 12, 7), 1, "MONDAY",
                LocalTime.of(9, 0), LocalTime.of(12, 0), false, null, true, false,
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 7));
        when(availabilityService.create(any(DentistAvailabilityRequest.class), any(AppointmentActor.class)))
                .thenReturn(List.of(created));

        mockMvc.perform(post("/appointment/availability")
                        .with(dentistJwt())
                        .header("X-User-ID", "999")
                        .header("X-User-Roles", "SYSTEM_ADMIN")
                        .header("X-Clinic-ID", "999")
                        .contentType(MediaType.APPLICATION_JSON)
                        // The PWA's weekly create body (scheduleApi.createAvailabilitySlot).
                        .content("""
                                {
                                  "dentistId": 15,
                                  "clinicId": 7,
                                  "dayOfWeek": 0,
                                  "startTime": "09:00",
                                  "endTime": "12:00",
                                  "isRecurring": true,
                                  "effectiveFrom": "2026-12-07",
                                  "effectiveUntil": "2027-03-07"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.dataObject[0].id").value(1));

        ArgumentCaptor<DentistAvailabilityRequest> requestCaptor =
                ArgumentCaptor.forClass(DentistAvailabilityRequest.class);
        ArgumentCaptor<AppointmentActor> actorCaptor = ArgumentCaptor.forClass(AppointmentActor.class);
        verify(availabilityService).create(requestCaptor.capture(), actorCaptor.capture());
        assertEquals(
                new DentistAvailabilityRequest(
                        15L, 7L, 0, LocalTime.of(9, 0), LocalTime.of(12, 0), true,
                        LocalDate.of(2026, 12, 7), LocalDate.of(2027, 3, 7)),
                requestCaptor.getValue());
        AppointmentActor actor = actorCaptor.getValue();
        assertEquals(15L, actor.userId());
        assertEquals(7L, actor.clinicId());
        assertEquals(Set.of("DENTIST"), actor.roles());
    }

    @Test
    void blockRequiresReasonBody() throws Exception {
        mockMvc.perform(put("/appointment/availability/{id}/block", 12)
                        .with(dentistJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(availabilityService);
    }

    @Test
    void dentistCanBlockUnblockAndDeleteAvailability() throws Exception {
        DentistAvailabilityResponse blocked = new DentistAvailabilityResponse(
                12, 15L, 7L, LocalDate.of(2026, 12, 7), 1, "MONDAY",
                LocalTime.of(9, 0), LocalTime.of(12, 0), true, "Conference", false, false,
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 7));
        DentistAvailabilityResponse unblocked = new DentistAvailabilityResponse(
                12, 15L, 7L, LocalDate.of(2026, 12, 7), 1, "MONDAY",
                LocalTime.of(9, 0), LocalTime.of(12, 0), false, null, true, false,
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 7));

        when(availabilityService.block(eq(12), eq("Conference"), any(AppointmentActor.class)))
                .thenReturn(blocked);
        when(availabilityService.unblock(eq(12), any(AppointmentActor.class)))
                .thenReturn(unblocked);

        AppointmentActor expectedActor = new AppointmentActor(15L, Set.of("DENTIST"), 7L);

        mockMvc.perform(put("/appointment/availability/{id}/block", 12)
                        .with(dentistJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Conference\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.dataObject.isBlocked").value(true));
        verify(availabilityService).block(12, "Conference", expectedActor);

        mockMvc.perform(put("/appointment/availability/{id}/unblock", 12)
                        .with(dentistJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.dataObject.isBlocked").value(false));
        verify(availabilityService).unblock(12, expectedActor);

        mockMvc.perform(delete("/appointment/availability/{id}", 12)
                        .with(dentistJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(availabilityService).delete(12, expectedActor);
    }

    @Test
    void receptionistCannotDeleteAvailability() throws Exception {
        mockMvc.perform(delete("/appointment/availability/{id}", 12)
                        .with(receptionistJwt()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(availabilityService);
    }

    @ParameterizedTest
    @MethodSource("forbiddenWriteRequests")
    void patientAndReceptionistCannotWrite(
            MockHttpServletRequestBuilder requestBuilder,
            RequestPostProcessor actorJwt) throws Exception {
        mockMvc.perform(requestBuilder.with(actorJwt))
                .andExpect(status().isForbidden());

        verifyNoInteractions(availabilityService);
    }

    @Test
    void createWithMissingTimesReturns400() throws Exception {
        for (String body : List.of(
                """
                        {
                          "dentistId": 15,
                          "clinicId": 7,
                          "isRecurring": false,
                          "effectiveFrom": "2026-12-07"
                        }
                        """,
                """
                        {
                          "dentistId": 15,
                          "clinicId": 7,
                          "startTime": "09:00",
                          "isRecurring": false,
                          "effectiveFrom": "2026-12-07"
                        }
                        """,
                """
                        {
                          "dentistId": 15,
                          "clinicId": 7,
                          "endTime": "12:00",
                          "isRecurring": false,
                          "effectiveFrom": "2026-12-07"
                        }
                        """)) {
            mockMvc.perform(post("/appointment/availability")
                            .with(dentistJwt())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.message").value("Validation failed"));
        }

        verifyNoInteractions(availabilityService);
    }

    @Test
    void createWithEndTimeBeforeStartTimeReturnsBadRequestEnvelope() throws Exception {
        when(availabilityService.create(any(), any()))
                .thenThrow(new InvalidAppointmentRequestException("End time must be after start time"));

        mockMvc.perform(post("/appointment/availability")
                        .with(dentistJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "dentistId": 15,
                                  "clinicId": 7,
                                  "startTime": "12:00",
                                  "endTime": "09:00",
                                  "isRecurring": false,
                                  "effectiveFrom": "2026-12-07"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("End time must be after start time"));

        verify(availabilityService).create(
                eq(new DentistAvailabilityRequest(
                        15L, 7L, null, LocalTime.of(12, 0), LocalTime.of(9, 0), false,
                        LocalDate.of(2026, 12, 7), null)),
                eq(new AppointmentActor(15L, Set.of("DENTIST"), 7L)));
    }

    @Test
    void missingQueryParamReturnsBadRequestEnvelope() throws Exception {
        mockMvc.perform(get("/appointment/availability/dentist/{dentistId}", 15L)
                        .param("endDate", "2026-12-14")
                        .with(dentistJwt()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Invalid request"));

        verifyNoInteractions(availabilityService);
    }

    @Test
    void typeMismatchQueryParamReturnsBadRequestEnvelope() throws Exception {
        mockMvc.perform(get("/appointment/availability/dentist/{dentistId}", 15L)
                        .param("startDate", "not-a-date")
                        .param("endDate", "2026-12-14")
                        .with(dentistJwt()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Invalid request"));

        verifyNoInteractions(availabilityService);
    }

    @Test
    void malformedJsonBodyReturnsBadRequestEnvelope() throws Exception {
        mockMvc.perform(post("/appointment/availability")
                        .with(dentistJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Invalid request"));

        verifyNoInteractions(availabilityService);
    }

    @Test
    void missingSlotReturnsNotFoundWithAvailabilityMessage() throws Exception {
        when(availabilityService.block(eq(404), eq("Leave"), any(AppointmentActor.class)))
                .thenThrow(new AppointmentNotFoundException("Availability slot not found"));

        mockMvc.perform(put("/appointment/availability/{id}/block", 404)
                        .with(dentistJwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Leave\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Availability slot not found"));
    }

    private static Stream<Arguments> forbiddenWriteRequests() {
        List<RequestPostProcessor> forbiddenActors = List.of(patientJwt(), receptionistJwt());
        List<Arguments> cases = new ArrayList<>();
        for (RequestPostProcessor actorJwt : forbiddenActors) {
            cases.add(Arguments.of(
                    post("/appointment/availability")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "dentistId": 15,
                                      "clinicId": 7,
                                      "startTime": "09:00:00",
                                      "endTime": "12:00:00",
                                      "isRecurring": false,
                                      "effectiveFrom": "2026-12-07"
                                    }
                                    """),
                    actorJwt));
            cases.add(Arguments.of(
                    put("/appointment/availability/{id}/block", 12)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Conference\"}"),
                    actorJwt));
            cases.add(Arguments.of(
                    put("/appointment/availability/{id}/unblock", 12),
                    actorJwt));
            cases.add(Arguments.of(
                    delete("/appointment/availability/{id}", 12),
                    actorJwt));
        }
        return cases.stream();
    }

    private static RequestPostProcessor patientJwt() {
        return jwt()
                .jwt(token -> token
                        .subject("42")
                        .claim("roles", List.of("PATIENT")))
                .authorities(new SimpleGrantedAuthority("ROLE_PATIENT"));
    }

    private static RequestPostProcessor receptionistJwt() {
        return jwt()
                .jwt(token -> token
                        .subject("90")
                        .claim("roles", List.of("RECEPTIONIST"))
                        .claim("clinicId", 7L))
                .authorities(new SimpleGrantedAuthority("ROLE_RECEPTIONIST"));
    }

    private static RequestPostProcessor dentistJwt() {
        return jwt()
                .jwt(token -> token
                        .subject("15")
                        .claim("roles", List.of("DENTIST"))
                        .claim("clinicId", 7L))
                .authorities(new SimpleGrantedAuthority("ROLE_DENTIST"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class TestConfig {

        @Bean
        DentistAvailabilityService dentistAvailabilityService() {
            return mock(DentistAvailabilityService.class);
        }

        @Bean
        DentistAvailabilityController dentistAvailabilityController(
                DentistAvailabilityService dentistAvailabilityService) {
            return new DentistAvailabilityController(dentistAvailabilityService);
        }

        @Bean
        GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }

        @Bean
        ServletJwtResourceServerCustomizer servletJwtResourceServerCustomizer() {
            return new ServletJwtResourceServerCustomizer(
                    mock(RedisAccessTokenJwtDecoder.class),
                    new JwtAuthenticationConverter(),
                    new ServletBearerTokenFailureHandler());
        }
    }
}
