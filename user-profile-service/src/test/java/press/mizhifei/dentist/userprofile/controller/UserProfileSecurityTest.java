package press.mizhifei.dentist.userprofile.controller;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import feign.FeignException;
import feign.Request;
import feign.Response;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import press.mizhifei.dentist.security.RedisAccessTokenJwtDecoder;
import press.mizhifei.dentist.security.ServletBearerTokenFailureHandler;
import press.mizhifei.dentist.security.ServletJwtResourceServerCustomizer;
import press.mizhifei.dentist.userprofile.client.AppointmentServiceClient;
import press.mizhifei.dentist.userprofile.config.UserProfileSecurityConfig;
import press.mizhifei.dentist.userprofile.dto.ApiResponse;
import press.mizhifei.dentist.userprofile.dto.UserResponse;
import press.mizhifei.dentist.userprofile.model.Patient;
import press.mizhifei.dentist.userprofile.model.Role;
import press.mizhifei.dentist.userprofile.model.User;
import press.mizhifei.dentist.userprofile.repository.PatientRepository;
import press.mizhifei.dentist.userprofile.service.DentistService;
import press.mizhifei.dentist.userprofile.service.PatientService;
import press.mizhifei.dentist.userprofile.service.UserService;

import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = {
        UserProfileSecurityTest.TestConfig.class,
        UserProfileSecurityConfig.class
})
@TestPropertySource(properties = "springdoc.api-docs.enabled=false")
class UserProfileSecurityTest {

    private static final String AUDIENCE = "user-profile-service";
    private static final String NOTIFICATION_KID = "notification-service-2026-07";
    private static final RSAKey NOTIFICATION_KEY = createKey(NOTIFICATION_KID);
    private static final RSAKey ROGUE_KEY = createKey("rogue-kid");

    @Autowired
    private WebApplicationContext applicationContext;

    @Autowired
    private UserService userService;

    @Autowired
    private PatientRepository patientRepository;

    @Autowired
    private DentistService dentistService;

    @Autowired
    private AppointmentServiceClient appointmentServiceClient;

    private MockMvc mockMvc;

    @DynamicPropertySource
    static void serviceAuthProperties(DynamicPropertyRegistry registry) {
        registry.add("app.security.service-auth.audience", () -> AUDIENCE);
        registry.add("app.security.service-auth.trusted-keys.notification.key-id",
                () -> NOTIFICATION_KID);
        registry.add("app.security.service-auth.trusted-keys.notification.public-key",
                () -> publicKeyPem(NOTIFICATION_KEY));
        registry.add("app.security.service-auth.trusted-keys.notification.subject",
                () -> "notification-service");
        registry.add("app.security.service-auth.trusted-keys.notification.scopes[0]",
                () -> "user:contact:read");
    }

    @BeforeEach
    void setUp() {
        reset(userService, patientRepository, dentistService, appointmentServiceClient);
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    // ---- boundary: forged headers and missing tokens ----

    @Test
    void forgedIdentityHeadersCannotAuthenticateUserRoute() throws Exception {
        mockMvc.perform(get("/user/{id}/details", 42L)
                        .header("X-User-ID", "42")
                        .header("X-User-Roles", "SYSTEM_ADMIN")
                        .header("X-Clinic-ID", "7"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    void patientListRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/patient/list/all"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(patientRepository);
    }

    @Test
    void dentistDirectoryRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/dentist/clinic/{clinicId}", 7L))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(dentistService);
    }

    // ---- role gates ----

    @Test
    void clinicAdminCannotListAllUsers() throws Exception {
        mockMvc.perform(get("/user/list/all").with(clinicAdminJwt(7L)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userService);
    }

    @Test
    void systemAdminListsAllUsers() throws Exception {
        when(userService.listAllUsers()).thenReturn(List.of());

        mockMvc.perform(get("/user/list/all").with(systemAdminJwt()))
                .andExpect(status().isOk());

        verify(userService).listAllUsers();
    }

    @Test
    void clinicAdminListsOwnClinicStaff() throws Exception {
        when(userService.getClinicStaff(7L)).thenReturn(List.of());

        mockMvc.perform(get("/user/clinic/{clinicId}/staff", 7L).with(clinicAdminJwt(7L)))
                .andExpect(status().isOk());

        verify(userService).getClinicStaff(7L);
    }

    @Test
    void clinicAdminCannotListAnotherClinicsStaff() throws Exception {
        mockMvc.perform(get("/user/clinic/{clinicId}/staff", 8L).with(clinicAdminJwt(7L)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userService);
    }

    @Test
    void receptionistCannotListClinicStaff() throws Exception {
        mockMvc.perform(get("/user/clinic/{clinicId}/staff", 7L).with(receptionistJwt(7L)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userService);
    }

    @Test
    void patientCannotLookupDetailsByEmail() throws Exception {
        mockMvc.perform(get("/user/email/{email}/details", "patient@example.test")
                        .with(patientJwt(42L)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userService);
    }

    @Test
    void clinicStaffLookupDetailsByEmailOnlyWithinTheirClinic() throws Exception {
        when(userService.getUserByEmail("own@example.test")).thenReturn(Optional.of(user(43L, 7L)));
        when(userService.getUserByEmail("other@example.test")).thenReturn(Optional.of(user(44L, 8L)));
        when(userService.getUserByEmail("patient@example.test")).thenReturn(Optional.of(user(45L, null)));
        when(userService.getUserByEmail("missing@example.test")).thenReturn(Optional.empty());

        mockMvc.perform(get("/user/email/{email}/details", "own@example.test").with(receptionistJwt(7L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(43));
        String missing = mockMvc.perform(get("/user/email/{email}/details", "missing@example.test")
                        .with(clinicAdminJwt(7L)))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        String otherClinic = mockMvc.perform(get("/user/email/{email}/details", "other@example.test")
                        .with(clinicAdminJwt(7L)))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        assertEquals(missing, otherClinic);
        // a caller without a clinic never matches a user without one
        mockMvc.perform(get("/user/email/{email}/details", "patient@example.test")
                        .with(clinicAdminJwt(null)))
                .andExpect(status().isNotFound());
    }

    @Test
    void systemAdminLooksUpDetailsByEmailInAnyClinic() throws Exception {
        when(userService.getUserByEmail("other@example.test")).thenReturn(Optional.of(user(44L, 8L)));

        mockMvc.perform(get("/user/email/{email}/details", "other@example.test").with(systemAdminJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(44));
    }

    @Test
    void patientCannotRegisterPatients() throws Exception {
        mockMvc.perform(post("/patient/add")
                        .with(patientJwt(42L))
                        .contentType("application/json")
                        .content("{\"firstName\":\"Walk\",\"lastName\":\"In\"}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(patientRepository);
    }

    @Test
    void receptionistRegistersPatients() throws Exception {
        when(patientRepository.save(any(Patient.class)))
                .thenReturn(Patient.builder().id(9L).build());

        mockMvc.perform(post("/patient/add")
                        .with(receptionistJwt(7L))
                        .contentType("application/json")
                        .content("{\"firstName\":\"Walk\",\"lastName\":\"In\"}"))
                .andExpect(status().isOk());

        verify(patientRepository).save(any(Patient.class));
    }

    @Test
    void patientCannotReadPatientRecords() throws Exception {
        mockMvc.perform(get("/patient/{id}", 9L).with(patientJwt(9L)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(patientRepository);
    }

    @Test
    void dentistReadsPatientWithAnAppointmentAtTheirClinic() throws Exception {
        when(appointmentServiceClient.clinicHasPatient(7L, 9L)).thenReturn(ApiResponse.success(true));
        when(patientRepository.findById(9L))
                .thenReturn(Optional.of(Patient.builder().id(9L).build()));

        mockMvc.perform(get("/patient/{id}", 9L).with(dentistJwt(7L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.dataObject.id").value(9));
    }

    @Test
    void staffCannotReadAnotherClinicsPatientAndCannotTellItExists() throws Exception {
        when(appointmentServiceClient.clinicHasPatient(7L, 9L)).thenReturn(ApiResponse.success(false));
        when(appointmentServiceClient.clinicHasPatient(7L, 10L)).thenReturn(ApiResponse.success(true));
        when(patientRepository.findById(10L)).thenReturn(Optional.empty());

        String otherClinic = mockMvc.perform(get("/patient/{id}", 9L).with(receptionistJwt(7L)))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        String missing = mockMvc.perform(get("/patient/{id}", 10L).with(receptionistJwt(7L)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andReturn().getResponse().getContentAsString();

        assertEquals(missing, otherClinic);
        verify(patientRepository, never()).findById(9L);
    }

    @Test
    void systemAdminReadsAnyPatientWithoutAMembershipCheck() throws Exception {
        when(patientRepository.findById(9L))
                .thenReturn(Optional.of(Patient.builder().id(9L).build()));

        mockMvc.perform(get("/patient/{id}", 9L).with(systemAdminJwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dataObject.id").value(9));

        verifyNoInteractions(appointmentServiceClient);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"not-a-number", "0"})
    void staffWithoutAValidClinicGetPatientNotFound(String clinicId) throws Exception {
        mockMvc.perform(get("/patient/{id}", 9L).with(jwt()
                        .jwt(token -> token.subject("55").claims(claims -> {
                            claims.put("roles", List.of("CLINIC_ADMIN"));
                            if (clinicId != null) {
                                claims.put("clinicId", clinicId);
                            }
                        }))
                        .authorities(new SimpleGrantedAuthority("ROLE_CLINIC_ADMIN"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));

        verifyNoInteractions(appointmentServiceClient, patientRepository);
    }

    /**
     * 503 rather than 404: clinic-service skips patients that 404 but fails
     * its clinic patient list on any other status, so an appointment-service
     * outage surfaces as an error instead of silently dropping patients.
     */
    @Test
    void membershipLookupFailureFailsClosedWith503NotThePatient() throws Exception {
        when(appointmentServiceClient.clinicHasPatient(7L, 9L)).thenThrow(feignFailure(503));
        when(appointmentServiceClient.clinicHasPatient(7L, 10L)).thenReturn(ApiResponse.error("failed"));
        when(appointmentServiceClient.clinicHasPatient(7L, 11L)).thenReturn(ApiResponse.success(null));

        for (long id : new long[] {9L, 10L, 11L}) {
            mockMvc.perform(get("/patient/{id}", id).with(receptionistJwt(7L)))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.dataObject").doesNotExist());
        }

        verifyNoInteractions(patientRepository);
    }

    @Test
    void patientLookupDoesNotTreatDatabaseFailureAsMissing() {
        var unavailable = new DataAccessResourceFailureException("Database unavailable");
        when(appointmentServiceClient.clinicHasPatient(7L, 9L)).thenReturn(ApiResponse.success(true));
        when(patientRepository.findById(9L)).thenThrow(unavailable);

        var failure = assertThrows(ServletException.class,
                () -> mockMvc.perform(get("/patient/{id}", 9L).with(receptionistJwt(7L))));
        assertSame(unavailable, failure.getCause());
    }

    // ---- ownership rules ----

    @Test
    void userReadsOwnDetails() throws Exception {
        when(userService.getUserDetails(42L))
                .thenReturn(ApiResponse.success(null));

        mockMvc.perform(get("/user/{id}/details", 42L).with(patientJwt(42L)))
                .andExpect(status().isOk());

        verify(userService).getUserDetails(42L);
    }

    @Test
    void userCannotReadAnotherUsersDetails() throws Exception {
        mockMvc.perform(get("/user/{id}/details", 43L).with(patientJwt(42L)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userService);
    }

    @Test
    void userCannotReadAnotherUsersEmail() throws Exception {
        mockMvc.perform(get("/user/{id}/email", 43L).with(patientJwt(42L)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userService);
    }

    @Test
    void userUpdatesOwnProfile() throws Exception {
        when(userService.updateUserProfile(eq(42L), any()))
                .thenReturn(ApiResponse.success(null));

        mockMvc.perform(put("/user/{userId}", 42L)
                        .with(patientJwt(42L))
                        .contentType("application/json")
                        .content("{\"firstName\":\"Renamed\"}"))
                .andExpect(status().isOk());

        verify(userService).updateUserProfile(eq(42L), any());
    }

    @Test
    void userCannotUpdateAnotherUsersProfile() throws Exception {
        mockMvc.perform(put("/user/{userId}", 43L)
                        .with(patientJwt(42L))
                        .contentType("application/json")
                        .content("{\"firstName\":\"Renamed\"}"))
                .andExpect(status().isForbidden());

        verify(userService, never()).updateUserProfile(any(), any());
    }

    @Test
    void systemAdminUpdatesAnotherUsersProfile() throws Exception {
        when(userService.updateUserProfile(eq(43L), any()))
                .thenReturn(ApiResponse.success(null));

        mockMvc.perform(put("/user/{userId}", 43L)
                        .with(systemAdminJwt())
                        .contentType("application/json")
                        .content("{\"firstName\":\"Renamed\"}"))
                .andExpect(status().isOk());

        verify(userService).updateUserProfile(eq(43L), any());
    }

    // ---- booking-flow reads open to any authenticated user ----

    @Test
    void authenticatedUserReadsDentistDirectoryAndNames() throws Exception {
        when(dentistService.getDentistsByClinic(7L)).thenReturn(List.of());
        when(userService.getUserFullName(84L)).thenReturn("Dr. Smith");
        when(userService.getClinicDentists(7L)).thenReturn(List.of());

        mockMvc.perform(get("/dentist/clinic/{clinicId}", 7L).with(patientJwt(42L)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/user/{id}/name", 84L).with(patientJwt(42L)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/user/clinic/{clinicId}/dentists", 7L).with(patientJwt(42L)))
                .andExpect(status().isOk());
    }

    @Test
    void authenticatedUnknownRouteIsDenied() throws Exception {
        mockMvc.perform(get("/not-a-user-route").with(systemAdminJwt()))
                .andExpect(status().isForbidden());
    }

    // ---- service credentials: contact reads (user:contact:read) ----

    @Test
    void verifiedServiceCredentialReadsUserEmail() throws Exception {
        when(userService.getUserEmail(42L)).thenReturn("patient@example.test");

        mockMvc.perform(get("/user/{id}/email", 42L)
                        .header("X-Service-Authorization",
                                "Bearer " + validContactReadCredential()))
                .andExpect(status().isOk())
                .andExpect(content().string("patient@example.test"));

        verify(userService).getUserEmail(42L);
    }

    @Test
    void verifiedServiceCredentialReadsUserFullName() throws Exception {
        when(userService.getUserFullName(42L)).thenReturn("Pat Ient");

        mockMvc.perform(get("/user/{id}/name", 42L)
                        .header("X-Service-Authorization",
                                "Bearer " + validContactReadCredential()))
                .andExpect(status().isOk())
                .andExpect(content().string("Pat Ient"));

        verify(userService).getUserFullName(42L);
    }

    @Test
    void serviceCredentialIsIgnoredOutsideTheContactReads() throws Exception {
        // /user/list/all is not a contact-read route: the service filter does
        // not match, so the credential is ignored and the request falls
        // through to the user-JWT chain, which rejects it (no Authorization).
        mockMvc.perform(get("/user/list/all")
                        .header("X-Service-Authorization",
                                "Bearer " + validContactReadCredential()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    void serviceCredentialCannotBypassOwnershipOnUserDetails() throws Exception {
        mockMvc.perform(get("/user/{id}/details", 42L)
                        .header("X-Service-Authorization",
                                "Bearer " + validContactReadCredential()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    void rejectsCredentialWithScopeBeyondTheKeysGrant() throws Exception {
        // notification's key is only granted user:contact:read
        mockMvc.perform(get("/user/{id}/email", 42L)
                        .header("X-Service-Authorization", "Bearer " + credential(
                                NOTIFICATION_KEY, NOTIFICATION_KID,
                                "notification-service", "notification:send")))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    void rejectsCredentialForTheWrongAudience() throws Exception {
        mockMvc.perform(get("/user/{id}/email", 42L)
                        .header("X-Service-Authorization", "Bearer " + credential(
                                NOTIFICATION_KEY, NOTIFICATION_KID,
                                "notification-service", "user:contact:read",
                                "audit-service")))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    void rejectsCredentialWithAnUnknownKid() throws Exception {
        mockMvc.perform(get("/user/{id}/email", 42L)
                        .header("X-Service-Authorization", "Bearer " + credential(
                                ROGUE_KEY, "rogue-kid",
                                "notification-service", "user:contact:read")))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    void rejectsCredentialSignedByAnotherKeyUnderATrustedKid() throws Exception {
        // rogue key claims notification's kid: signature fails against the key
        // bound to that kid
        mockMvc.perform(get("/user/{id}/email", 42L)
                        .header("X-Service-Authorization", "Bearer " + credential(
                                ROGUE_KEY, NOTIFICATION_KID,
                                "notification-service", "user:contact:read")))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    @Test
    void rejectsCredentialWithAForgedSubjectUnderItsOwnKid() throws Exception {
        // notification's key cannot impersonate auth-service: subject is bound
        // to the kid
        mockMvc.perform(get("/user/{id}/email", 42L)
                        .header("X-Service-Authorization", "Bearer " + credential(
                                NOTIFICATION_KEY, NOTIFICATION_KID,
                                "auth-service", "user:contact:read")))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userService);
    }

    private static String validContactReadCredential() throws Exception {
        return credential(NOTIFICATION_KEY, NOTIFICATION_KID,
                "notification-service", "user:contact:read");
    }

    private static String credential(RSAKey signingKey, String kid, String subject,
            String scope) throws Exception {
        return credential(signingKey, kid, subject, scope, AUDIENCE);
    }

    private static String credential(RSAKey signingKey, String kid, String subject,
            String scope, String audience) throws Exception {
        Instant now = Instant.now().minusSeconds(1);
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://dentistdss.internal/services")
                .subject(subject)
                .audience(audience)
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(30)))
                .claim("tokenType", "service")
                .claim("scope", scope)
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .type(JOSEObjectType.JWT)
                        .keyID(kid)
                        .build(),
                claims);
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static RSAKey createKey(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (Exception error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    private static String publicKeyPem(RSAKey key) {
        try {
            byte[] encoded = ((RSAPublicKey) key.toRSAPublicKey()).getEncoded();
            return "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, new byte[] {'\n'})
                            .encodeToString(encoded)
                    + "\n-----END PUBLIC KEY-----";
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private static User user(Long id, Long clinicId) {
        return User.builder()
                .id(id)
                .email("user" + id + "@example.test")
                .firstName("First")
                .lastName("Last")
                .clinicId(clinicId)
                .roles(Set.of(Role.RECEPTIONIST))
                .build();
    }

    private static FeignException feignFailure(int status) {
        Request request = Request.create(Request.HttpMethod.GET,
                "http://appointment.invalid/appointment/clinic/7/patients/9/exists",
                Map.of(), null, UTF_8, null);
        return FeignException.errorStatus("clinicHasPatient",
                Response.builder().request(request).status(status).body(new byte[0]).build());
    }

    private RequestPostProcessor patientJwt(Long userId) {
        return jwt()
                .jwt(token -> token
                        .subject(String.valueOf(userId))
                        .claim("roles", List.of("PATIENT")))
                .authorities(new SimpleGrantedAuthority("ROLE_PATIENT"));
    }

    private RequestPostProcessor dentistJwt(Long clinicId) {
        return jwt()
                .jwt(token -> token
                        .subject("84")
                        .claim("roles", List.of("DENTIST"))
                        .claim("clinicId", clinicId))
                .authorities(new SimpleGrantedAuthority("ROLE_DENTIST"));
    }

    private RequestPostProcessor receptionistJwt(Long clinicId) {
        return jwt()
                .jwt(token -> token
                        .subject("66")
                        .claim("roles", List.of("RECEPTIONIST"))
                        .claim("clinicId", clinicId))
                .authorities(new SimpleGrantedAuthority("ROLE_RECEPTIONIST"));
    }

    private RequestPostProcessor clinicAdminJwt(Long clinicId) {
        return jwt()
                .jwt(token -> token
                        .subject("55")
                        .claims(claims -> {
                            claims.put("roles", List.of("CLINIC_ADMIN"));
                            if (clinicId != null) {
                                claims.put("clinicId", clinicId);
                            }
                        }))
                .authorities(new SimpleGrantedAuthority("ROLE_CLINIC_ADMIN"));
    }

    private RequestPostProcessor systemAdminJwt() {
        return jwt()
                .jwt(token -> token
                        .subject("1")
                        .claim("roles", List.of("SYSTEM_ADMIN")))
                .authorities(new SimpleGrantedAuthority("ROLE_SYSTEM_ADMIN"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class TestConfig {

        @Bean
        UserService userService() {
            return mock(UserService.class);
        }

        @Bean
        PatientRepository patientRepository() {
            return mock(PatientRepository.class);
        }

        @Bean
        PatientService patientService(PatientRepository patientRepository) {
            return new PatientService(patientRepository);
        }

        @Bean
        DentistService dentistService() {
            return mock(DentistService.class);
        }

        @Bean
        UserController userController(UserService userService) {
            return new UserController(userService);
        }

        @Bean
        AppointmentServiceClient appointmentServiceClient() {
            return mock(AppointmentServiceClient.class);
        }

        @Bean
        PatientController patientController(PatientService patientService,
                AppointmentServiceClient appointmentServiceClient) {
            return new PatientController(patientService, appointmentServiceClient);
        }

        @Bean
        DentistController dentistController(DentistService dentistService) {
            return new DentistController(dentistService);
        }

        @Bean
        ServletBearerTokenFailureHandler servletBearerTokenFailureHandler() {
            return new ServletBearerTokenFailureHandler();
        }

        @Bean
        ServletJwtResourceServerCustomizer servletJwtResourceServerCustomizer(
                ServletBearerTokenFailureHandler servletBearerTokenFailureHandler) {
            return new ServletJwtResourceServerCustomizer(
                    mock(RedisAccessTokenJwtDecoder.class),
                    new JwtAuthenticationConverter(),
                    servletBearerTokenFailureHandler);
        }
    }
}
